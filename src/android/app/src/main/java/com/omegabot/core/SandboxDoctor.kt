package com.omegabot.core

import android.content.Context
import com.omegabot.diag.OmegaDiagLog
import com.openminis.app.sandbox.ExecutionCoordinator
import com.openminis.app.sandbox.PRootKernel
import com.openminis.app.sandbox.RootfsManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/**
 * [omegabot 1.0.3] Sandbox health check, auto-reconnect and one-tap repair.
 *
 * - [check] runs every step a shell command needs (proot + loaders in
 *   nativeLibraryDir, rootfs installed, kernel booted, `echo` round trip)
 *   and reports each one in plain Chinese.
 * - [startWatchdog] re-checks every few minutes while the app is in the
 *   foreground or an agent run is in progress; a dead shell is restarted
 *   (re-boot + fresh shells) up to [MAX_AUTO_RESTARTS] times in a row, then
 *   it stops trying and leaves the 修复沙箱 button to the user.
 * - [repair] = 重新安装/修复沙箱: kill every shell, optionally wipe and
 *   reinstall the rootfs (keeping /root), boot again, verify.
 */
object SandboxDoctor {
    data class Step(val label: String, val ok: Boolean, val detail: String = "")
    data class Report(val healthy: Boolean, val steps: List<Step>, val at: Long = System.currentTimeMillis()) {
        val summary: String get() = if (healthy) "沙箱正常" else (steps.firstOrNull { !it.ok }?.let { "${it.label}：${it.detail}" } ?: "沙箱异常")
    }

    private const val PROBE_SESSION = "__omega_sandbox_doctor__"
    private const val MARK = "__omega_sandbox_ok__"
    private const val MAX_AUTO_RESTARTS = 3
    private const val INTERVAL_MS = 4 * 60_000L

    private val _report = MutableStateFlow<Report?>(null)
    val report: StateFlow<Report?> = _report.asStateFlow()
    private val _busy = MutableStateFlow<String?>(null)
    /** Non-null while a check / repair runs: what it is doing now. */
    val busy: StateFlow<String?> = _busy.asStateFlow()

    private val lock = Mutex()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var watchdog: Job? = null
    @Volatile private var autoRestarts = 0

    suspend fun check(ctx: Context): Report = lock.withLock { checkLocked(ctx.applicationContext) }

    private suspend fun checkLocked(ctx: Context): Report {
        _busy.value = "检查中…"
        try {
            val mgr = RootfsManager.getInstance(ctx)
            val lib = File(ctx.applicationInfo.nativeLibraryDir)
            val steps = mutableListOf<Step>()
            val proot = File(lib, "libproot.so")
            steps += Step("PRoot 核心", proot.exists() && proot.canExecute(), if (proot.exists()) "" else "安装包缺少 libproot.so，请安装 1.0.3+ 的 APK")
            val loader = File(lib, "libproot-loader.so")
            steps += Step("PRoot 加载器", loader.exists(), if (loader.exists()) "" else "安装包缺少 libproot-loader.so")
            steps += Step("系统镜像", mgr.isInstalled, if (mgr.isInstalled) "" else "未安装，点“修复沙箱”会自动下载安装")
            if (steps.all { it.ok }) {
                val booted = runCatching { if (!PRootKernel.isBooted) PRootKernel.boot(ctx); true }
                steps += Step("启动内核", booted.isSuccess, booted.exceptionOrNull()?.message.orEmpty().take(200))
                if (booted.isSuccess) {
                    val r = withTimeoutOrNull(25_000) {
                        runCatching { ExecutionCoordinator.execute(PROBE_SESSION, "echo $MARK", timeout = 20_000L) }.getOrNull()
                    }
                    val ok = r != null && r.output.contains(MARK)
                    steps += Step("命令往返", ok, if (ok) "${r!!.durationMs} ms" else (r?.output?.take(200) ?: "20 秒无响应"))
                }
            }
            val rep = Report(steps.all { it.ok }, steps)
            _report.value = rep
            OmegaDiagLog.init(ctx)
            OmegaDiagLog.log("sandbox", "check: " + steps.joinToString(" · ") { "${it.label}=${if (it.ok) "ok" else "FAIL(${it.detail})"}" })
            return rep
        } finally {
            _busy.value = null
        }
    }

    /** Kill every shell and boot again (no reinstall). */
    private suspend fun restartLocked(ctx: Context) {
        _busy.value = "重新连接沙箱…"
        runCatching { ExecutionCoordinator.sessionDidTerminate(PROBE_SESSION) }
        runCatching { ExecutionCoordinator.stopCurrentCommand(null) }
        PRootKernel.markNeedsReboot()
        runCatching { PRootKernel.boot(ctx) }
    }

    /**
     * 修复沙箱. [reinstall] wipes the rootfs (keeping /root) and installs it
     * again — downloading it when the APK carries none.
     */
    fun repair(ctx: Context, reinstall: Boolean, done: (Report) -> Unit = {}) {
        val app = ctx.applicationContext
        scope.launch {
            val rep = lock.withLock {
                try {
                    restartLocked(app)
                    if (reinstall) {
                        _busy.value = "重新安装系统镜像…"
                        runCatching { RootfsManager.getInstance(app).reset(keepUserData = true) }
                            .onFailure { OmegaDiagLog.log("sandbox", "reinstall failed: ${it.message}") }
                        PRootKernel.markNeedsReboot()
                    } else if (!RootfsManager.getInstance(app).isInstalled) {
                        _busy.value = "安装系统镜像…"
                        runCatching { RootfsManager.getInstance(app).installIfNeeded() }
                    }
                    autoRestarts = 0
                    checkLocked(app)
                } finally {
                    _busy.value = null
                }
            }
            kotlinx.coroutines.withContext(Dispatchers.Main) { done(rep) }
        }
    }

    /**
     * First run: install the rootfs in the background shortly after launch so
     * the user sees the progress banner (and the first command does not wait
     * on it). No-op when already installed or an install is running.
     */
    fun prewarm(ctx: Context, delayMs: Long = 6_000) {
        val app = ctx.applicationContext
        scope.launch {
            delay(delayMs)
            val mgr = RootfsManager.getInstance(app)
            if (mgr.isInstalled) return@launch
            val st = mgr.installState.value
            if (st !is com.openminis.app.sandbox.RootfsInstallState.Idle) return@launch
            lock.withLock {
                runCatching { mgr.installIfNeeded() }
                    .onFailure { OmegaDiagLog.log("sandbox", "first-run install failed: ${it.message}") }
            }
        }
    }

    /** Background health loop. Safe to call more than once. */
    fun startWatchdog(ctx: Context, shouldRun: () -> Boolean) {
        if (watchdog?.isActive == true) return
        val app = ctx.applicationContext
        watchdog = scope.launch {
            delay(45_000) // let the first boot / first turn go first
            while (isActive) {
                if (shouldRun() && RootfsManager.getInstance(app).isInstalled && PRootKernel.isBooted) {
                    val rep = runCatching { check(app) }.getOrNull()
                    if (rep != null && !rep.healthy && autoRestarts < MAX_AUTO_RESTARTS) {
                        autoRestarts++
                        OmegaDiagLog.log("sandbox", "watchdog: unhealthy (${rep.summary}), auto restart #$autoRestarts")
                        lock.withLock { restartLocked(app); checkLocked(app) }.let { if (it.healthy) autoRestarts = 0 }
                    } else if (rep?.healthy == true) {
                        autoRestarts = 0
                    }
                }
                delay(INTERVAL_MS)
            }
        }
    }
}
