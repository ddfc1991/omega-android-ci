package com.mibot.cap.phone.setup

import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkRequest
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.Process
import android.provider.Settings
import android.util.Log
import com.mibot.core.adb.AdbConnectPort
import com.mibot.core.adb.AdbConnection
import com.mibot.core.adb.ConnectCandidates
import com.mibot.core.adb.AdbPairing
import com.mibot.core.adb.AdbServiceTypes
import com.mibot.core.adb.AdbTls
import com.mibot.core.adb.LocalPortScan
import com.mibot.core.adb.NioPortScanner
import com.mibot.core.adb.PortCache
import com.mibot.core.shell.BuiltinShellEngine
import com.mibot.core.shell.BuiltinShellPlatform
import com.mibot.core.shell.HelperHandoff
import com.mibot.core.shell.PermissionCommands
import com.mibot.core.shell.RecoveryCapability
import com.mibot.core.shell.RecoveryConsent
import com.mibot.core.shell.WirelessDebuggingAutoOn
import com.mibot.core.shell.ShellCommandRunner
import com.mibot.core.shell.SuAnswer
import com.mibot.core.shell.SuProbe
import com.mibot.cap.phone.shell.HelperHub
import com.mibot.cap.phone.shell.adb.AndroidAdb
import com.mibot.cap.phone.shell.adb.NsdAdbServiceFinder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.net.Inet4Address
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.concurrent.TimeoutException
import java.util.concurrent.atomic.AtomicReference

/**
 * 内置助手的真实现:配对、经本机 adbd 或 su 起助手、看门狗。由 [com.mibot.cap.phone.PhoneServices] 建一份,
 * App 启动时由 [start] 开始看着助手;[hub] 是助手交来 Binder 的落点;[consent] 是用户对那几项能力的选择(「自动打开无线调试」看它)。
 */
class BuiltinShellManager(context: Context, private val hub: HelperHub, private val consent: () -> RecoveryConsent) {
    private val app = context.applicationContext
    private var started = false

    private val _scanningPorts = MutableStateFlow(false)
    /** 正在扫本机找无线调试端口(引导页显示「正在本机查找…」)。 */
    val scanningPorts: StateFlow<Boolean> = _scanningPorts.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 已 root 的手机上「用 root 启动手机助手」「允许 Mika 执行 root 命令」两个开关;变了就让看门狗按新的情况再试。 */
    val root = RootControl(app, scope) { engine.rootChanged() }

    private val platform: AndroidPlatform by lazy {
        AndroidPlatform(
            app, hub, root,
            { lastConnectCandidates = it },
            { _scanningPorts.value = it },
            { lastHelperLaunchStage = it },
        )
    }

    /** 最近一次找连接端口时各来源给了几个候选(诊断信息用);这次进程里还没连过为 null。 */
    @Volatile var lastConnectCandidates: ConnectCandidates? = null
        private set

    /** 最近一次启动助手走到的确定阶段;不包含口令、地址、命令行或异常原文。 */
    @Volatile var lastHelperLaunchStage: String? = null
        private set

    /** 要起助手时替用户打开无线调试:只由 App 自己写系统设置(要起助手时没有别的连接可用)。 */
    val wirelessAutoOn: WirelessDebuggingAutoOn by lazy {
        WirelessDebuggingAutoOn(
            wants = { consent().wants(RecoveryCapability.AutoWirelessDebugging) },
            canWrite = { app.checkSelfPermission(PermissionCommands.WRITE_SECURE_SETTINGS) == PackageManager.PERMISSION_GRANTED },
            read = platform::wirelessDebugging,
            write = { DeveloperSettings.turnOnWirelessDebugging(app.contentResolver) },
        )
    }

    /** 配对客户端 + 看门狗。 */
    val engine: BuiltinShellEngine by lazy {
        BuiltinShellEngine(
            platform, hub.shell, scope, Dispatchers.IO, autoOn = wirelessAutoOn,
        )
    }

    /**
     * 恢复和授权开关用:助手在就经它跑(电脑经 USB 起的助手没有配对的连接也能用);
     * 不在才每条命令单独连一次已配对的 adbd,跑完就断。
     */
    val commandRunner = ShellCommandRunner { command ->
        withContext(Dispatchers.IO) {
            hub.shell.value?.let { it.runCommand(command)?.getString("output").orEmpty() }
                ?: platform.connect().use { it.exec(command).readText() }
        }
    }

    /** 「用电脑启动」的脚本:跟着助手在不在重写。 */
    val usbScript = UsbStartScript(app, hub)

    /**
     * [omegabot 1.0.2] Outcome of one Shizuku launch attempt. [reason] is a short
     * Chinese sentence for the UI (empty when [ok]); [stage] is the last step
     * reached, also written to the 诊断日志.
     */
    data class HelperLaunchResult(val ok: Boolean, val reason: String, val stage: String)

    /** Kept for existing callers: true when the helper handed its binder over. */
    suspend fun launchHelperViaShizuku(): Boolean = launchHelperViaShizukuDetailed().ok

    /**
     * [omegabot 1.0.2] Start the built-in helper as the shell user (uid 2000) through
     * Shizuku: `sh -c 'id -u; read n; (echo $n | CLASSPATH=<apk> setsid app_process
     * /system/bin --nice-name=<pkg>:helper com.mibot.shell.HelperMain <pkg> <uid> <pin> &); read _'`.
     * The one-time nonce is written to stdin only after the shell printed 2000; the
     * helper then calls our `<pkg>.helper` provider and [hub] gets its binder.
     *
     * Always returns within [deadlineMs] (+~3 s for the failure probe): every
     * blocking Shizuku/binder/pipe call runs on its own daemon thread, so a call
     * that never returns cannot pin the caller (runInterruptible cannot interrupt
     * a binder transaction or a pipe read). On a handoff timeout a second
     * short-lived Shizuku process probes why: SELinux mode, whether the APK is
     * readable by shell, and whether the entry class loads in app_process
     * (a ClassNotFoundException was the 1.0.1 root cause).
     */
    suspend fun launchHelperViaShizukuDetailed(deadlineMs: Long = 8_000L): HelperLaunchResult = withContext(Dispatchers.IO) {
        val diag = com.omegabot.diag.OmegaDiagLog
        diag.init(app)
        if (hub.shell.value != null) return@withContext HelperLaunchResult(true, "", "already_running")
        val t0 = android.os.SystemClock.elapsedRealtime()
        fun left() = deadlineMs - (android.os.SystemClock.elapsedRealtime() - t0)
        fun fail(stage: String, reason: String, extra: String = ""): HelperLaunchResult {
            lastHelperLaunchStage = "shizuku_$stage"
            diag.log("helper", "FAIL stage=$stage reason=$reason ${extra.take(1500)}".trim())
            return HelperLaunchResult(false, reason, stage)
        }
        diag.log("helper", "launch via Shizuku: sdk=${Build.VERSION.SDK_INT} appUid=${Process.myUid()} apk=${app.applicationInfo.sourceDir}")
        val ping = runCatching { rikka.shizuku.Shizuku.pingBinder() }.getOrDefault(false)
        if (!ping) return@withContext fail("no_binder", "Shizuku 没有在运行：打开 Shizuku 应用，用无线调试重新启动它")
        val perm = runCatching { rikka.shizuku.Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        if (!perm) return@withContext fail("no_permission", "Omega 还没有获得 Shizuku 授权")
        val serverUid = runCatching { rikka.shizuku.Shizuku.getUid() }.getOrDefault(-1)
        val serverVer = runCatching { rikka.shizuku.Shizuku.getVersion() }.getOrDefault(-1)
        diag.log("helper", "shizuku server uid=$serverUid version=$serverVer")
        if (serverUid == 0) {
            // Root-mode Shizuku: its processes are uid 0 and the helper handoff only accepts
            // uid 2000. Drop to shell with su when the device has it.
            diag.log("helper", "Shizuku runs as root; will wrap the launch in su 2000")
        } else if (serverUid != -1 && serverUid != HelperHandoff.SHELL_UID) {
            return@withContext fail("server_uid", "Shizuku 以 uid $serverUid 运行，手机助手需要 adb（shell，uid 2000）模式的 Shizuku")
        }
        val pin = runCatching { ownCertPin(app) }.getOrElse { return@withContext fail("cert", "读不到 Omega 自己的签名证书：${it.message}") }
        val inner = HelperHandoff.rootCommand(app.applicationInfo.sourceDir, app.packageName, Process.myUid(), pin)
        val command = if (serverUid == 0) "su 2000 -c " + shQuote(inner) else inner
        lastHelperLaunchStage = "shizuku_spawning"
        val p = onDaemon(2_500L) { shizukuNewProcess(arrayOf("sh", "-c", command)) }
            .getOrElse { return@withContext fail("spawn", "Shizuku 没能启动进程（${it.javaClass.simpleName}：${it.message ?: "超时"}）。请把 Shizuku 更新到 13 以上") }
        val before = hub.shell.value
        var stdin: java.io.OutputStream? = null
        try {
            lastHelperLaunchStage = "shizuku_reading_uid"
            val uid = onDaemon(minOf(4_000L, left().coerceAtLeast(500))) { RootShell.readUid(p, 3_800L) }.getOrNull()
            diag.log("helper", "shell uid read: $uid (${android.os.SystemClock.elapsedRealtime() - t0} ms)")
            if (uid == null) {
                val err = onDaemon(800L) { p.errorStream.bufferedReader().readText() }.getOrNull().orEmpty()
                return@withContext fail("uid_timeout", if (serverUid == 0) "Shizuku 是 root 模式，但 su 2000 没有响应" else "Shizuku 起的 shell 没有回应（4 秒内没读到 uid）", err)
            }
            if (uid != HelperHandoff.SHELL_UID) {
                return@withContext fail("wrong_uid", "Shizuku 的进程身份是 uid $uid，手机助手只接受 shell（uid 2000）。请用无线调试（adb）方式启动 Shizuku")
            }
            lastHelperLaunchStage = "shizuku_writing_nonce"
            // ONE stream object: every Process.getOutputStream() on a Shizuku process is a fresh
            // binder call and a fresh fd; writing to one and closing another (1.0.1) left the
            // pipe open forever.
            val nonceLine = HelperHandoff.stdinLine(hub.issueLaunchNonce())
            onDaemon(1_500L) { val o = p.outputStream; o.write(nonceLine); o.flush(); stdin = o }
                .getOrElse { return@withContext fail("nonce", "没能把启动口令交给助手：${it.message}") }
            lastHelperLaunchStage = "shizuku_waiting_handoff"
            val wait = left().coerceAtLeast(1_000L)
            val got = withTimeoutOrNull(wait) { hub.shell.first { s -> s != null && s !== before } } != null
            diag.log("helper", "handoff ${if (got) "received" else "timeout"} after ${android.os.SystemClock.elapsedRealtime() - t0} ms, lastRejection=${hub.lastHandoffRejection}")
            if (got) {
                lastHelperLaunchStage = "shizuku_handoff_received"
                return@withContext HelperLaunchResult(true, "", "handoff_received")
            }
            val rejected = hub.lastHandoffRejection
            if (rejected != null) return@withContext fail("rejected", "助手启动了，但交接被拒绝（$rejected）。重开 Omega 后再试一次")
            val probe = probeHelperFailure(serverUid == 0)
            return@withContext fail("handoff_timeout", probe.first, probe.second)
        } finally {
            val o = stdin
            onDaemon(1_000L) { runCatching { o?.close() }; runCatching { p.waitFor(300, TimeUnit.MILLISECONDS) }; Unit }
        }
    }

    /** Why did the helper not hand off? Runs one bounded Shizuku process and classifies its output. */
    private fun probeHelperFailure(viaSu: Boolean): Pair<String, String> {
        val apk = app.applicationInfo.sourceDir
        val script = "echo selinux=\$(getenforce 2>&1); id; ls -l ${shQuote(apk)} 2>&1; " +
            "CLASSPATH=${shQuote(apk)} app_process /system/bin ${HelperHandoff.HELPER_CLASS} </dev/null 2>&1 | head -n 12; echo exit=\$?"
        val cmd = if (viaSu) "su 2000 -c " + shQuote(script) else script
        val out = runCatching {
            onDaemon(3_000L) {
                val p = shizukuNewProcess(arrayOf("sh", "-c", cmd))
                val text = p.inputStream.bufferedReader().readText()
                runCatching { p.waitFor(200, TimeUnit.MILLISECONDS) }
                text
            }.getOrThrow()
        }.getOrElse { "probe failed: ${it.javaClass.simpleName} ${it.message}" }
        com.omegabot.diag.OmegaDiagLog.log("helper", "probe output:\n$out")
        val reason = when {
            out.contains("ClassNotFoundException") || out.contains("NoClassDefFoundError") ->
                "手机助手的入口类加载失败（ClassNotFound）。这是安装包问题，请更新 Omega"
            out.contains("No such file") || (out.contains("Permission denied") && out.contains(apk)) ->
                "shell 读不到 Omega 的安装包（${apk.substringAfterLast('/')}），请重新安装 Omega 后再试"
            out.contains("avc:") || out.contains("Permission denied") ->
                "系统 SELinux 拦下了手机助手（${out.lineSequence().firstOrNull { it.startsWith("selinux=") }?.removePrefix("selinux=") ?: "未知模式"}）"
            out.startsWith("probe failed") -> "手机助手 10 秒内没有回连，诊断进程也没能运行"
            else -> "手机助手 10 秒内没有回连 Omega。可在 设置 → 诊断日志 导出详情"
        }
        return reason to out
    }

    /** Shizuku.newProcess is private in API 13; it is the documented-but-hidden way to spawn as the Shizuku uid. */
    private fun shizukuNewProcess(cmd: Array<String>): java.lang.Process {
        val m = rikka.shizuku.Shizuku::class.java.getDeclaredMethod(
            "newProcess", Array<String>::class.java, Array<String>::class.java, String::class.java,
        )
        m.isAccessible = true
        return m.invoke(null, cmd, null, null) as? java.lang.Process
            ?: throw IllegalStateException("newProcess returned null")
    }

    /** Run [block] on its own daemon thread and give up after [timeoutMs] (the thread may linger; we do not wait for it). */
    private fun <T> onDaemon(timeoutMs: Long, block: () -> T): Result<T> = runCatching {
        try {
            RootShell.onThread(block).get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (e: ExecutionException) {
            val c = e.cause
            throw if (c is java.lang.reflect.InvocationTargetException) (c.targetException ?: c) else (c ?: e)
        }
    }

    private fun shQuote(s: String) = "'" + s.replace("'", "'\\''") + "'"

    /** 有人要用助手却没有:看门狗起一个(配对过才行),脚本也备好给电脑用。 */
    fun need() {
        engine.need()
        usbScript.refresh()
    }

    /** 用户在引导页填了无线调试的端口:下一次连接带上它(只用这一次,连上了就记作缓存),然后重试。 */
    suspend fun connectWithPort(port: Int) {
        platform.manualPort.set(port)
        engine.retry()
    }

    @Synchronized
    fun start() {
        if (started || Build.VERSION.SDK_INT < MIN_SDK) return
        started = true
        usbScript.start()
        root.refresh()
        val e = engine
        // 无线调试一打开就试着连回去;关掉时状态马上变成「无线调试已关」
        app.contentResolver.registerContentObserver(
            DeveloperSettings.wirelessDebuggingUri, false,
            object : ContentObserver(Handler(Looper.getMainLooper())) {
                override fun onChange(selfChange: Boolean) = e.wirelessDebuggingChanged()
            },
        )
        // 卡在「没有 Wi-Fi」或无线调试关着时,一连上任意 Wi-Fi(不用能上网)就再试
        runCatching {
            app.getSystemService(ConnectivityManager::class.java).registerNetworkCallback(
                NetworkRequest.Builder().addTransportType(NetworkCapabilities.TRANSPORT_WIFI)
                    .removeCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build(),
                object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) = e.wifiAvailable()
                },
            )
        }
        e.start()
    }

    private class AndroidPlatform(
        private val app: Context,
        private val hub: HelperHub,
        private val root: RootControl,
        private val candidates: (ConnectCandidates) -> Unit,
        private val scanning: (Boolean) -> Unit,
        private val launchStage: (String) -> Unit,
    ) : BuiltinShellPlatform {
        /** 用户填的端口,下一次连接取走。 */
        val manualPort = AtomicReference<Int?>(null)
        private val scan = LocalPortScan(NioPortScanner(), ::localHosts, { LocalPortScan.parseRange(portRangeText()) })
        private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        private val finder = NsdAdbServiceFinder(app)
        private val portCache = object : PortCache {
            override fun load() = prefs.getInt("port", 0).takeIf { it > 0 }
            override fun save(port: Int) { prefs.edit().putInt("port", port).apply() }
        }

        override fun paired() = Build.VERSION.SDK_INT >= MIN_SDK && prefs.getBoolean("paired", false)

        override fun setPaired(paired: Boolean) {
            prefs.edit().putBoolean("paired", paired).apply()
        }

        override fun rootStart() = root.rootStart()

        override fun setRootAnswer(answer: SuAnswer?) = root.setStartAnswer(answer)

        override fun requestRootStart(): Boolean {
            root.requestStart()
            return true
        }

        /**
         * 经 su 以 shell 身份起同一个助手:`su 2000 -c '<id -u; 和无线调试同样的命令>'`。先读到 2000(su 答应了、也切到了 shell)
         * 才把口令写进标准输入;交接核对和无线调试起的完全一样(shell 身份、APK、口令、签名指纹)。
         * 交接到了(或超时)再关标准输入,sh 读到结尾就退出;助手在 setsid 另起的会话里,不受影响。
         */
        override suspend fun launchHelperAsRoot(): SuAnswer? {
            val su = RootShell.su() ?: return null.also { root.suGone() }
            val command = HelperHandoff.rootCommand(app.applicationInfo.sourceDir, app.packageName, Process.myUid(), ownCertPin(app))
            val p = RootShell.start(SuProbe.shellArgs(su, command))
            val before = hub.shell.value
            try {
                val uid = try {
                    runInterruptible { RootShell.readUid(p, ROOT_ASK_MS) }
                } catch (e: TimeoutException) {
                    return SuAnswer.NoAnswer
                } catch (e: ExecutionException) {
                    return SuAnswer.Denied
                }
                when (uid) {
                    null -> return SuAnswer.Denied
                    HelperHandoff.SHELL_UID -> Unit
                    else -> return SuAnswer.WrongUid
                }
                p.outputStream.apply {
                    write(HelperHandoff.stdinLine(hub.issueLaunchNonce()))
                    flush()
                }
                withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { s -> s != null && s !== before } }
                return SuAnswer.Granted
            } finally {
                runCatching { p.outputStream.close() }
                if (!p.waitFor(2, TimeUnit.SECONDS)) p.destroy()
            }
        }

        override fun usbStarted() = prefs.getBoolean("usbStarted", false)

        override fun setUsbStarted(on: Boolean) {
            prefs.edit().putBoolean("usbStarted", on).apply()
        }

        // 这一项没写过时读出 null:看不清就不拦着
        override fun wirelessDebugging(): Boolean? =
            Settings.Global.getString(app.contentResolver, DeveloperSettings.ADB_WIFI_ENABLED)?.let { it == "1" }

        override fun wifiConnected(): Boolean = runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            cm.allNetworks.any { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
        }.getOrDefault(true)

        override suspend fun findPairingPort(timeoutMs: Long): Int? =
            finder.findPorts(AdbServiceTypes.PAIRING, timeoutMs).firstOrNull()
                .also { Log.i(PAIRING_TAG, if (it != null) "found the pairing window on port $it" else "no pairing window within $timeoutMs ms") }

        override fun pair(port: Int, code: String) {
            AdbPairing(AndroidAdb.tls(AndroidAdb.pairingIdentity(app))).pair(LOCALHOST, port, code)
        }

        override suspend fun launchHelper() {
            launchStage("preparing")
            val tls = AndroidAdb.tls(AndroidAdb.identity(app))
            // 助手每次交接前都核对 Mika 的签名
            val command = HelperHandoff.command(app.applicationInfo.sourceDir, app.packageName, Process.myUid(), ownCertPin(app))
            launchStage("adb_connecting")
            val connection = connect(tls)
            launchStage("adb_connected")
            // 流开着 sh 就一直等;交接到了(或超时)再关,交接结果仍由引擎从 HelperHub 判断
            val before = hub.shell.value
            connection.use {
                val stream = it.exec(command)
                launchStage("exec_opened")
                stream.write(HelperHandoff.stdinLine(hub.issueLaunchNonce()))
                launchStage("launch_nonce_written")
                val handedOff = withTimeoutOrNull(HANDOFF_WAIT_MS) { hub.shell.first { s -> s != null && s !== before } }
                launchStage(if (handedOff != null) "handoff_received" else "handoff_timeout")
            }
        }

        suspend fun connect(tls: AdbTls = AndroidAdb.tls(AndroidAdb.identity(app))): AdbConnection =
            AdbConnectPort(
                ::tlsPort, finder, portCache, report = candidates, scan = scan, manual = { manualPort.getAndSet(null) }, scanning = scanning,
            ).connect { host, port -> AdbConnection.open(host, port, tls) }

        /** 扫端口时只扫本机自己:127.0.0.1 和 Wi-Fi 上的 IPv4 地址。 */
        private fun localHosts(): List<String> = listOf(LOCALHOST) + runCatching {
            val cm = app.getSystemService(ConnectivityManager::class.java)
            @Suppress("DEPRECATION")
            cm.allNetworks.filter { cm.getNetworkCapabilities(it)?.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) == true }
                .flatMap { cm.getLinkProperties(it)?.linkAddresses.orEmpty() }
                .mapNotNull { (it.address as? Inet4Address)?.hostAddress }
        }.getOrDefault(emptyList())

        /** 系统分配临时端口的范围;有的系统不让 App 读,读不到就扫默认的一段。 */
        private fun portRangeText(): String? = runCatching { File(PORT_RANGE_FILE).readText() }.getOrNull()

        override fun stopHelper() {
            // destroy 会让助手进程当场退出,这一调用多半以 DeadObjectException 结束
            runCatching { hub.shell.value?.destroy() }
        }

        override fun forget() {
            root.turnOffStart()
            hub.forget()
            AndroidAdb.forget(app)
            prefs.edit().remove("port").apply()
        }

        @SuppressLint("PrivateApi")
        private fun tlsPort(): Int? = runCatching {
            Class.forName("android.os.SystemProperties").getMethod("get", String::class.java)
                .invoke(null, TLS_PORT_PROPERTY) as String?
        }.getOrNull()?.trim()?.toIntOrNull()
    }

    companion object {
        /** 内置助手从安卓 12 起启用;旧系统使用不带较新屏幕标志的兼容路径。 */
        const val MIN_SDK = Build.VERSION_CODES.S
        private const val PREFS = "builtin_shell"
        /** 和配对其余几处(PairingCoordinator、PairingCodeReader)用同一个,按它一条命令就能看完配对经过。 */
        private const val PAIRING_TAG = "MikaPairing"
        /** 安卓原版 adbd 把无线调试的连接端口写在这个系统属性里;读不到时靠缓存、mDNS、扫本机端口和用户填的端口。 */
        private const val TLS_PORT_PROPERTY = "service.adb.tls.port"
        private const val LOCALHOST = AdbConnectPort.LOCALHOST
        private const val PORT_RANGE_FILE = "/proc/sys/net/ipv4/ip_local_port_range"
        private const val HANDOFF_WAIT_MS = 15_000L
        /** 看门狗经 su 起助手时等 su 回话(授权过的马上回;要弹授权框时给用户一点时间)。 */
        private const val ROOT_ASK_MS = 45_000L
    }
}
