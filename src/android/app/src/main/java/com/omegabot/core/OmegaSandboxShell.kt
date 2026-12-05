package com.omegabot.core

import android.content.Context
import com.openminis.app.mibot.sandbox.LinuxDistros
import com.openminis.app.sandbox.PRootKernel
import com.openminis.app.sandbox.RootfsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.withContext
import java.io.BufferedWriter
import java.io.OutputStreamWriter

/**
 * [omegabot 1.0.10] Which distro the 沙箱 page (and plugins that ask for "selected") use.
 * Own prefs file `omega_sandbox`; the AI shell keeps the built-in Alpine sandbox.
 */
object OmegaDistroPrefs {
    private const val FILE = "omega_sandbox"
    private const val KEY = "selected_distro"
    val ids = listOf("alpine", "debian", "ubuntu")
    private val _selected = MutableStateFlow("alpine")
    val selected: StateFlow<String> get() = _selected

    fun init(ctx: Context): String {
        val v = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).getString(KEY, "alpine") ?: "alpine"
        _selected.value = if (v in ids) v else "alpine"
        return _selected.value
    }

    fun select(ctx: Context, id: String) {
        if (id !in ids) return
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE).edit().putString(KEY, id).apply()
        _selected.value = id
    }

    fun label(id: String): String = when (id) {
        "alpine" -> "Alpine（内置）"
        else -> LinuxDistros.find(id)?.name ?: id
    }

    /** True when [id] can run commands now. */
    fun installed(ctx: Context, id: String): Boolean =
        if (id == "alpine") RootfsManager.getInstance(ctx.applicationContext).isInstalled else LinuxDistros.installed(ctx, id)
}

/**
 * [omegabot 1.0.10] A plain (no pty) shell session in one distro for the 沙箱 page:
 * commands go to the shell's stdin, merged stdout/stderr stream back as lines. After every
 * command a marker line reports the exit code and working directory. 停止 kills the session
 * (there is no terminal to send Ctrl-C to); a new one starts in /root.
 */
class OmegaShellSession(val distro: String) {
    private val _lines = MutableStateFlow<List<String>>(emptyList())
    val lines: StateFlow<List<String>> get() = _lines
    private val _cwd = MutableStateFlow("/root")
    val cwd: StateFlow<String> get() = _cwd
    private val _busy = MutableStateFlow(false)
    /** A command is running (no marker yet). */
    val busy: StateFlow<Boolean> get() = _busy
    private val _alive = MutableStateFlow(false)
    val alive: StateFlow<Boolean> get() = _alive

    private var proc: Process? = null
    private var writer: BufferedWriter? = null
    private val done = ArrayList<String>()
    private val partial = StringBuilder()
    private val lock = Any()

    private fun publish() {
        val snap = synchronized(lock) { if (partial.isNotEmpty()) done + partial.toString() else ArrayList(done) }
        _lines.value = snap
    }

    fun append(line: String) {
        synchronized(lock) {
            done.add(line)
            while (done.size > MAX_LINES) done.removeAt(0)
        }
        publish()
    }

    fun clear() { synchronized(lock) { done.clear(); partial.setLength(0) }; publish() }

    /** Start the shell; returns null or a reason. */
    suspend fun start(ctx: Context): String? = withContext(Dispatchers.IO) {
        if (_alive.value) return@withContext null
        val app = ctx.applicationContext
        val pb = try {
            if (distro == "alpine") {
                val rf = RootfsManager.getInstance(app)
                if (!rf.isInstalled) return@withContext "内置 Alpine 沙箱还没装好"
                if (!PRootKernel.isBooted) PRootKernel.boot(app)
                ProcessBuilder(PRootKernel.buildProotCommand("cd /root 2>/dev/null; exec /bin/sh 2>&1")).also { pb ->
                    val env = pb.environment()
                    env["PROOT_TMP_DIR"] = PRootKernel.getProotTmpDir(app).absolutePath
                    if (PRootKernel.nativeLibDir.isNotEmpty()) env["LD_LIBRARY_PATH"] = PRootKernel.nativeLibDir
                    if (PRootKernel.prootLoaderPath.isNotEmpty()) env["PROOT_LOADER"] = PRootKernel.prootLoaderPath
                    if (PRootKernel.prootLoader32Path.isNotEmpty()) env["PROOT_LOADER_32"] = PRootKernel.prootLoader32Path
                    for ((k, v) in PRootKernel.customEnvironment) env[k] = v
                    env.putAll(com.openminis.app.network.NetworkShellEnvironment.proxyVariables())
                }
            } else {
                if (!LinuxDistros.installed(app, distro)) return@withContext "${LinuxDistros.find(distro)?.name ?: distro} 还没安装"
                val sh = LinuxDistros.find(distro)?.shell ?: "/bin/sh"
                LinuxDistros.builder(app, distro, 0, 0, "cd /root 2>/dev/null; exec $sh 2>&1")
            }
        } catch (e: Exception) {
            return@withContext "无法启动：${e.message ?: e.javaClass.simpleName}"
        }
        pb.redirectErrorStream(true)
        val p = try { pb.start() } catch (e: Exception) { return@withContext "无法启动：${e.message}" }
        proc = p
        writer = BufferedWriter(OutputStreamWriter(p.outputStream, Charsets.UTF_8))
        _alive.value = true
        _cwd.value = "/root"
        Thread({ pump(p) }, "omega-shell-$distro").apply { isDaemon = true }.start()
        append("── ${OmegaDistroPrefs.label(distro)} · 会话已开始 ──")
        null
    }

    private fun pump(p: Process) {
        try {
            val r = p.inputStream.bufferedReader(Charsets.UTF_8)
            val buf = CharArray(4096)
            var esc = false
            while (true) {
                val n = r.read(buf)
                if (n < 0) break
                synchronized(lock) {
                    for (i in 0 until n) {
                        val c = buf[i]
                        if (esc) { if (c.isLetter() || c == '~') esc = false; continue }
                        when (c) {
                            '\u001B' -> esc = true
                            '\n' -> { commit(partial.toString()); partial.setLength(0) }
                            '\r' -> { if (i + 1 < n && buf[i + 1] == '\n') Unit else partial.setLength(0) }
                            '\u0007', '\b' -> Unit
                            else -> partial.append(c)
                        }
                    }
                    while (done.size > MAX_LINES) done.removeAt(0)
                }
                publish()
            }
        } catch (_: Exception) {
        } finally {
            val code = runCatching { p.waitFor() }.getOrDefault(-1)
            if (proc === p) {
                _alive.value = false; _busy.value = false
                append("── 会话已结束（$code）──")
            }
        }
    }

    /** Under [lock]. */
    private fun commit(line: String) {
        val at = line.indexOf(MARK)
        if (at < 0) { done.add(line); return }
        if (at > 0) done.add(line.substring(0, at))
        val rest = line.substring(at + MARK.length).split(' ', limit = 2)
        val code = rest.getOrNull(0)?.toIntOrNull() ?: 0
        rest.getOrNull(1)?.takeIf { it.isNotBlank() }?.let { _cwd.value = it }
        if (code != 0) done.add("（退出码 $code）")
        _busy.value = false
    }

    fun prompt(): String = "root@$distro:${_cwd.value}#"

    /** Send one command line. */
    fun send(cmd: String): Boolean {
        val w = writer ?: return false
        if (!_alive.value) return false
        append("${prompt()} $cmd")
        _busy.value = true
        return runCatching {
            w.write(cmd); w.write("\n")
            w.write("printf '%s%s %s\\n' '$MARK' \"\$?\" \"\$PWD\"\n")
            w.flush()
            true
        }.getOrElse { _busy.value = false; append("（写入失败：${it.message}）"); false }
    }

    fun stop() {
        val p = proc ?: return
        proc = null
        runCatching { writer?.close() }
        writer = null
        runCatching { p.destroy() }
        Thread { runCatching { if (!p.waitFor(800, java.util.concurrent.TimeUnit.MILLISECONDS)) p.destroyForcibly() } }.start()
        _alive.value = false; _busy.value = false
        append("── 会话已停止 ──")
    }

    companion object {
        const val MAX_LINES = 1500
        const val MARK = "__OMEGA_DONE__"
    }
}
