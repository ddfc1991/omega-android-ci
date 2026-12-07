package com.omegabot.core

import android.content.Context
import android.net.Uri
import android.util.Log
import com.openminis.app.BuildConfig
import com.openminis.app.browser.BrowserAction
import com.openminis.app.browser.BrowserActionInput
import com.openminis.app.browser.BrowserActionResult
import com.openminis.app.sandbox.NativeOffloadHandler
import com.openminis.app.sandbox.NativeOffloadRequest
import com.openminis.app.sandbox.NativeOffloadResult
import com.openminis.app.sandbox.NativeOffloadServer
import com.openminis.app.sandbox.PRootKernel
import com.openminis.app.sandbox.SessionMounts
import com.openminis.app.sandbox.ShellExecutor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.atomic.AtomicLong

/**
 * [omegabot 1.0.12] Browser bridge + sandbox fixes. One file so the 内视 bundle can ship it whole:
 *  - [OmegaBrowserPrefs]  engine (builtin | mika), developer mode, cookie export opt-in, sandbox proxy switch;
 *  - [OmegaBridge]        instance id, timing, error context (action, selector, url, stack) for every browser call;
 *  - [OmegaBridgeLog]     developer-mode log (filesDir/omega/browser-bridge.log, also `omega log`);
 *  - [OmegaCookieExport]  WebView cookies → /var/minis/offloads/cookies/ (per host, on request, opt-in);
 *  - [OmegaCliExit]       CLI exit-code contract: a JSON envelope with "ok": false never exits 0;
 *  - [OmegaWrappers]      auditable copies + manifest of every /usr/local/bin offload wrapper;
 *  - [OmegaSandboxTools]  IANA TZ + /etc/timezone + /etc/localtime, pip3 / go shims, first-boot tzdata + pip;
 *  - [OmegaCli]           the `omega` umbrella CLI (browser actions, self-check, wrappers, APK, settings).
 */
object OmegaBrowserPrefs {
    const val ENGINE_BUILTIN = "builtin"
    const val ENGINE_MIKA = "mika"
    private const val FILE = "omega_browser_112"

    /** Last value read from disk; hot paths (console messages) read this instead of SharedPreferences. */
    @Volatile var devModeCached: Boolean = false

    private fun sp(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun engine(ctx: Context): String = sp(ctx).getString("engine", ENGINE_BUILTIN)?.takeIf { it == ENGINE_MIKA } ?: ENGINE_BUILTIN
    fun setEngine(ctx: Context, v: String) { sp(ctx).edit().putString("engine", if (v == ENGINE_MIKA) ENGINE_MIKA else ENGINE_BUILTIN).apply() }

    fun devMode(ctx: Context): Boolean = sp(ctx).getBoolean("dev_mode", false).also { devModeCached = it }
    fun setDevMode(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("dev_mode", v).apply(); devModeCached = v }

    /** Off by default: get_cookies export=true only writes files when the user turned this on. */
    fun cookieExport(ctx: Context): Boolean = sp(ctx).getBoolean("cookie_export", false)
    fun setCookieExport(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("cookie_export", v).apply() }

    /** On by default (unchanged behaviour): sandbox processes inherit the Android system HTTP proxy. */
    fun sandboxProxy(ctx: Context): Boolean = sp(ctx).getBoolean("sandbox_proxy", true)
    fun setSandboxProxy(ctx: Context, v: Boolean) { sp(ctx).edit().putBoolean("sandbox_proxy", v).apply() }

    fun json(ctx: Context): JSONObject = JSONObject()
        .put("engine", engine(ctx)).put("dev_mode", devMode(ctx))
        .put("cookie_export", cookieExport(ctx)).put("sandbox_proxy", sandboxProxy(ctx))
}

object OmegaBridgeLog {
    private const val MAX = 1_000_000L
    fun file(ctx: Context) = File(ctx.applicationContext.filesDir, "omega/browser-bridge.log")

    @Synchronized
    fun write(ctx: Context, line: String) {
        Log.d("OmegaBridge", line.take(3000))
        runCatching {
            val f = file(ctx)
            f.parentFile?.mkdirs()
            if (f.length() > MAX) f.renameTo(File(f.parentFile, "browser-bridge.log.1"))
            f.appendText(SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.US).format(Date()) + " " + line.replace('\n', ' ').take(4000) + "\n")
        }
    }

    fun tail(ctx: Context, n: Int): String = runCatching { file(ctx).readLines().takeLast(n).joinToString("\n") }.getOrDefault("")
}

object OmegaBridge {
    private val seq = AtomicLong(0)

    fun newInstanceId(): String =
        "b" + java.lang.Long.toString(System.currentTimeMillis() % 2_176_782_336L, 36) + "-" + seq.incrementAndGet()

    fun describe(input: BrowserActionInput): String = buildString {
        append("action=").append(input.action.value)
        input.selector?.let { append(" selector=").append(it.take(160)) }
        input.url?.let { append(" url=").append(it.take(200)) }
        input.tabId?.let { append(" tab_id=").append(it) }
        if (input.coordinateX != null) append(" xy=").append(input.coordinateX).append(',').append(input.coordinateY)
        input.script?.let { append(" script=").append(it.length).append("ch") }
        if (input.realInput) append(" real_input")
        if (input.readOnly) append(" read_only")
        if (input.settle == false) append(" settle=false")
        if (input.export) append(" export")
    }

    fun logStart(ctx: Context, id: String, engine: String, input: BrowserActionInput) {
        if (OmegaBrowserPrefs.devMode(ctx)) OmegaBridgeLog.write(ctx, "→ $id engine=$engine ${describe(input)}")
    }

    /** An exception that escaped an engine: a failed result with its type, message and the top of the stack. */
    fun failure(input: BrowserActionInput, e: Throwable): BrowserActionResult {
        val stack = e.stackTrace.take(8).joinToString(" <- ") { "${it.className.substringAfterLast('.')}.${it.methodName}:${it.lineNumber}" }
        val cause = e.cause?.let { " (cause ${it.javaClass.simpleName}: ${it.message})" }.orEmpty()
        return BrowserActionResult(
            text = "Error: ${input.action.value} threw ${e.javaClass.simpleName}: ${e.message}$cause\n[stack] $stack",
            success = false,
        )
    }

    fun decorate(ctx: Context, r: BrowserActionResult, input: BrowserActionInput, id: String, engine: String, ms: Long): BrowserActionResult {
        val sb = StringBuilder(r.text)
        if (!r.success) {
            sb.append("\n[context] ").append(describe(input))
            r.pageURL?.let { sb.append(" page=").append(it.take(200)) }
            r.tabId?.let { sb.append(" tab=").append(it) }
        }
        sb.append("\n[bridge] instance=").append(id).append(" engine=").append(engine).append(" ms=").append(ms)
        if (r.warnings.isNotEmpty()) sb.append(" warnings=").append(r.warnings.size)
        if (OmegaBrowserPrefs.devModeCached) {
            OmegaBridgeLog.write(ctx, "← $id ok=${r.success} ms=$ms warnings=${r.warnings} page=${r.pageURL} text=${r.text.take(600)}")
        }
        Log.i("OmegaBridge", "$id ${input.action.value} ok=${r.success} ${ms}ms engine=$engine")
        return r.copy(text = sb.toString(), instanceId = id)
    }
}

object OmegaCookieExport {
    const val DISABLED_MESSAGE = "get_cookies export=true: exporting browser cookies to the sandbox is off. " +
        "Turn on 功能自检 › 浏览器与沙箱 › 允许导出 Cookie (or run `omega cookie-export on` in the terminal), then retry."

    data class Result(val ok: Boolean, val text: String, val jar: File? = null, val env: File? = null)

    fun offloadsDir(ctx: Context, sessionId: String?): File? =
        sessionId?.let { SessionMounts.sessionDir(ctx.applicationContext.filesDir, it, "offloads") }
            ?: PRootKernel.resolveHostPath("/var/minis/offloads")

    private fun sq(v: String) = "'" + v.replace("'", "'\\''") + "'"

    /**
     * Writes `<host>.cookies.txt` (Netscape, for `curl -b`) and `env_cookies_<host>.sh` (COOKIE_HEADER for
     * `curl -H`) under `/var/minis/offloads/cookies/`. [dirOverride] is for the self-test (a temp dir).
     * CookieManager only reports name=value pairs, so the jar marks every cookie as a session cookie for the host.
     */
    fun export(ctx: Context, sessionId: String?, url: String, cookies: List<Pair<String, String>>, dirOverride: File? = null): Result {
        val host = runCatching { Uri.parse(url).host }.getOrNull()?.takeIf { it.isNotBlank() }
            ?: return Result(false, "cookie export: the page has no host ($url)")
        val dir = dirOverride ?: offloadsDir(ctx, sessionId)?.let { File(it, "cookies") }
            ?: return Result(false, "cookie export: this chat has no /var/minis/offloads folder")
        if (!dir.isDirectory && !dir.mkdirs()) return Result(false, "cookie export: cannot create ${dir.absolutePath}")
        val safe = host.replace(Regex("[^A-Za-z0-9._-]"), "_")
        val secure = if (url.startsWith("https:", ignoreCase = true)) "TRUE" else "FALSE"
        val jar = File(dir, "$safe.cookies.txt")
        val env = File(dir, "env_cookies_$safe.sh")
        val now = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date())
        jar.writeText(buildString {
            append("# Netscape HTTP Cookie File - exported by Omega ").append(BuildConfig.VERSION_NAME).append(" from the in-app browser at ").append(now).append('\n')
            append("# host ").append(host).append(" - use: curl -b ").append(if (dirOverride == null) "/var/minis/offloads/cookies/$safe.cookies.txt" else jar.absolutePath).append(" https://").append(host).append("/\n")
            for ((n, v) in cookies) append(host).append("\tFALSE\t/\t").append(secure).append("\t0\t").append(n).append('\t').append(v).append('\n')
        })
        val header = "Cookie: " + cookies.joinToString("; ") { "${it.first}=${it.second}" }
        val linuxJar = if (dirOverride == null) "/var/minis/offloads/cookies/$safe.cookies.txt" else jar.absolutePath
        val linuxEnv = if (dirOverride == null) "/var/minis/offloads/cookies/env_cookies_$safe.sh" else env.absolutePath
        env.writeText(
            "# cookies for $host exported by Omega at $now (in-app browser session)\n" +
                "export OMEGA_COOKIE_HOST=${sq(host)}\n" +
                "export OMEGA_COOKIE_JAR=${sq(linuxJar)}\n" +
                "export COOKIE_HEADER=${sq(header)}\n",
        )
        runCatching { jar.setReadable(false, false); jar.setReadable(true, true); env.setReadable(false, false); env.setReadable(true, true) }
        val text = buildString {
            append("Exported ").append(cookies.size).append(" cookie(s) for ").append(host)
            append(" (names: ").append(cookies.joinToString(", ") { it.first }.take(300)).append("; values are not shown here)\n")
            append("  jar: ").append(linuxJar).append("   → curl -b ").append(linuxJar).append(" https://").append(host).append("/…\n")
            append("  env: ").append(linuxEnv).append("   → . ").append(linuxEnv).append(" && curl -H \"\$COOKIE_HEADER\" https://").append(host).append("/…")
        }
        return Result(true, text, jar, env)
    }
}

/**
 * Exit-code contract of every offload CLI (omega-*, minis-*, android-*, vault …), documented in
 * /etc/omega/wrappers.json and `omega help`: 0 = ok, 1 = runtime error (any "ok": false), 2 = bad arguments,
 * 4 = not found, 69 = unavailable, 77 = permission denied / turned off, 124 = timeout, 127 = unknown command.
 * Handlers that already return non-zero keep their code; one that printed an "ok": false envelope with exit 0
 * is remapped here, by error.code.
 */
object OmegaCliExit {
    val CODES: List<Pair<Int, String>> = listOf(
        0 to "ok", 1 to "runtime error (JSON envelope with \"ok\": false)", 2 to "invalid arguments / usage",
        4 to "not found", 69 to "unavailable (service, engine or offload not reachable)",
        77 to "permission denied or turned off in Settings", 124 to "timed out", 127 to "unknown command",
    )

    fun codeFor(code: String?): Int = when (code?.lowercase()?.trim()) {
        "invalid_args", "invalid_arguments", "invalid_argument", "bad_request", "usage", "missing_argument" -> 2
        "not_found", "no_such_tab", "no_such_file", "unknown_id" -> 4
        "unavailable", "not_available", "devtools_unavailable", "service_unavailable", "offline" -> 69
        "permission_denied", "denied", "forbidden", "tool_disabled", "disabled", "not_allowed", "permission" -> 77
        "timeout", "timed_out" -> 124
        else -> 1
    }

    fun apply(name: String, r: NativeOffloadResult): NativeOffloadResult {
        if (r.exitCode != 0) return r
        val t = r.output.trim()
        if (t.length < 8 || t.length > 4_000_000 || !t.startsWith("{") || !t.endsWith("}")) return r
        if (!t.contains("\"ok\"")) return r
        val o = runCatching { JSONObject(t) }.getOrNull() ?: return r
        if (!o.has("ok") || o.optBoolean("ok", true)) return r
        val code = o.optJSONObject("error")?.optString("code")?.takeIf { it.isNotBlank() } ?: o.optString("code")
        val exit = codeFor(code)
        Log.i("OmegaCliExit", "$name printed ok:false (code=$code) with exit 0 → exit $exit")
        return NativeOffloadResult(exit, r.output)
    }

    fun json(): JSONArray = JSONArray().also { a -> CODES.forEach { (c, d) -> a.put(JSONObject().put("exit", c).put("meaning", d)) } }
}

object OmegaWrappers {
    fun dir(ctx: Context) = File(ctx.applicationContext.filesDir, "omega/wrappers")
    const val ROOTFS_MANIFEST = "etc/omega/wrappers.json"

    private fun sha(s: String): String =
        MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }

    fun handlerClass(name: String): String = NativeOffloadServer.handlerFor(name)?.javaClass?.name ?: "?"

    /**
     * Writes the exact wrapper scripts (as installed in /usr/local/bin) to filesDir/omega/wrappers/ plus
     * MANIFEST.json there and in the rootfs (/etc/omega/wrappers.json), so `cat` of a wrapper, the manifest and
     * the app's own copy agree and can be audited. [shims] are the shell scripts the app installs itself
     * (pip3 / go …), listed with their own sha256.
     */
    fun publish(ctx: Context, rootfsDir: File, names: Collection<String>, content: (String) -> String, shims: Map<String, String>) {
        runCatching {
            val d = dir(ctx).apply { mkdirs() }
            val arr = JSONArray()
            for (n in names.sorted()) {
                val c = content(n)
                File(d, n).writeText(c)
                arr.put(
                    JSONObject().put("name", n).put("path", "/usr/local/bin/$n").put("kind", "native_offload")
                        .put("handler", handlerClass(n)).put("sha256", sha(c)),
                )
            }
            for ((n, c) in shims.toSortedMap()) {
                File(d, n).writeText(c)
                arr.put(JSONObject().put("name", n).put("path", "/usr/local/bin/$n").put("kind", "shell_shim").put("sha256", sha(c)))
            }
            val m = JSONObject()
                .put("app", "OmegaBot ${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
                .put("generated", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US).format(Date()))
                .put(
                    "mechanism",
                    "native_offload wrappers are executed in-app: PRoot's native_offload extension intercepts execve() of " +
                        "/usr/local/bin/<name>, sends argv/env/cwd to the Omega app over the abstract socket @${NativeOffloadServer.socketName}, " +
                        "runs the handler class listed here and prints its output. The script body on disk only runs when " +
                        "that service is unreachable (it then explains why and exits 69). shell_shim entries are ordinary scripts.",
                )
                .put("app_copy", d.absolutePath)
                .put("sources", "/root/.omega/self (内视 bundle: browser/, sandbox/, offload/)")
                .put("exit_codes", OmegaCliExit.json())
                .put(
                    "proxy_env",
                    "http(s)_proxy / HTTP(S)_PROXY / no_proxy are copied from the Android system proxy " +
                        "(ConnectivityManager.getDefaultProxy, e.g. a VPN / proxy app on 127.0.0.1) into every sandbox process; " +
                        "switch it off in 功能自检 › 浏览器与沙箱 or with `omega proxy off`. OMEGA_PROXY_SOURCE says which applies.",
                )
                .put("wrappers", arr)
            File(d, "MANIFEST.json").writeText(m.toString(2))
            File(rootfsDir, ROOTFS_MANIFEST).also { it.parentFile?.mkdirs() }.writeText(m.toString(2))
        }.onFailure { Log.w("OmegaWrappers", "publish: ${it.message}") }
    }

    fun manifest(ctx: Context): String? = runCatching { File(dir(ctx), "MANIFEST.json").readText() }.getOrNull()
}

object OmegaSandboxTools {
    private const val TAG = "OmegaSandboxTools"
    private const val PREFS = "omega_sandbox_112"
    const val SHIM_MARK = "# omega-shim 1.0.12"

    fun zone(): String = TimeZone.getDefault().id

    /**
     * Writes /etc/timezone (IANA name) and, when tzdata is installed, /etc/localtime; returns the IANA name to use
     * as TZ, or null when /usr/share/zoneinfo has no file for it yet (the caller keeps the POSIX fallback and the
     * first-boot bootstrap installs tzdata).
     */
    fun applyTimezone(rootfsDir: File): String? {
        val z = zone()
        return runCatching {
            File(rootfsDir, "etc").mkdirs()
            File(rootfsDir, "etc/timezone").writeText(z + "\n")
            val zi = File(rootfsDir, "usr/share/zoneinfo/$z")
            if (!zi.isFile || z.contains("..")) return@runCatching null
            val lt = File(rootfsDir, "etc/localtime")
            if (lt.exists() || java.nio.file.Files.isSymbolicLink(lt.toPath())) java.nio.file.Files.delete(lt.toPath())
            zi.copyTo(lt, overwrite = true)
            z
        }.onFailure { Log.w(TAG, "timezone: ${it.message}") }.getOrNull()
    }

    private fun installCmd(alpine: String, debian: String) =
        "if command -v apk >/dev/null 2>&1; then apk add --no-cache $alpine; " +
            "elif command -v apt-get >/dev/null 2>&1; then (apt-get update -qq && DEBIAN_FRONTEND=noninteractive apt-get install -y -qq $debian); " +
            "else echo 'no package manager (apk / apt-get)'; false; fi"

    /** Shell shims written to /usr/local/bin (only where no other file of that name exists). */
    fun shims(): Map<String, String> {
        fun shim(name: String, real: List<String>, what: String, alpine: String, debian: String, pre: String = ""): String = buildString {
            append("#!/bin/sh\n").append(SHIM_MARK).append("\n")
            append("# ").append(name).append(": runs the real ").append(what).append("; on first use installs it (")
            append(alpine).append(" on Alpine, ").append(debian).append(" on Debian/Ubuntu). Replace this file to opt out.\n")
            append("for p in ").append(real.joinToString(" ")).append("; do [ -x \"\$p\" ] && exec \"\$p\" \"\$@\"; done\n")
            append(pre)
            append("echo \"").append(name).append(": first use - installing ").append(what).append(" …\" >&2\n")
            append("( ").append(installCmd(alpine, debian)).append(" ) >&2 || { echo \"").append(name)
            append(": install failed (network? try: ").append("apk add ").append(alpine).append(")\" >&2; exit 69; }\n")
            append("for p in ").append(real.joinToString(" ")).append("; do [ -x \"\$p\" ] && exec \"\$p\" \"\$@\"; done\n")
            append("echo \"").append(name).append(": still not found after the install\" >&2; exit 127\n")
        }
        val py = "command -v python3 >/dev/null 2>&1 || { echo \"pip: python3 is not installed (apk add python3)\" >&2; exit 127; }\n"
        return mapOf(
            "pip3" to shim("pip3", listOf("/usr/bin/pip3", "/usr/bin/pip"), "pip (py3-pip)", "py3-pip", "python3-pip", py),
            "pip" to shim("pip", listOf("/usr/bin/pip", "/usr/bin/pip3"), "pip (py3-pip)", "py3-pip", "python3-pip", py),
            "go" to shim("go", listOf("/usr/bin/go", "/usr/lib/go/bin/go", "/usr/local/go/bin/go"), "Go toolchain", "go", "golang-go"),
            "gofmt" to shim("gofmt", listOf("/usr/bin/gofmt", "/usr/lib/go/bin/gofmt", "/usr/local/go/bin/gofmt"), "Go toolchain", "go", "golang-go"),
        )
    }

    fun installShims(binDir: File): Int {
        var n = 0
        for ((name, body) in shims()) runCatching {
            val f = File(binDir, name)
            val ours = !f.exists() || runCatching { f.readText().contains(SHIM_MARK) }.getOrDefault(false)
            if (ours && (!f.exists() || f.readText() != body)) {
                f.writeText(body); f.setExecutable(true, false); n++
            }
        }
        return n
    }

    /**
     * First boot (per app version, at most 3 tries): install tzdata when the zone file is missing and py3-pip when
     * python3 is present without pip, in the background. Network failures retry on the next boot.
     */
    fun scheduleBootstrap(ctx: Context) {
        val app = ctx.applicationContext
        val sp = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val key = "bootstrap_${BuildConfig.VERSION_CODE}"
        if (sp.getBoolean("$key.done", false)) return
        val tries = sp.getInt("$key.tries", 0)
        if (tries >= 3) return
        sp.edit().putInt("$key.tries", tries + 1).apply()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            delay(15_000)
            val r = runCatching { ShellExecutor.execute(app, bootstrapScript(), 420_000L) }.getOrNull()
            val out = r?.output.orEmpty()
            Log.i(TAG, "bootstrap exit=${r?.exitCode} ${out.lines().filter { it.startsWith("OMEGA_") }.joinToString(" ")}")
            if (out.contains("OMEGA_TZ_OK")) runCatching { PRootKernel.updateTimezone() }
            if (out.contains("OMEGA_TZ_OK") && (out.contains("OMEGA_PIP_OK") || out.contains("OMEGA_NO_PYTHON"))) {
                sp.edit().putBoolean("$key.done", true).apply()
            }
        }
    }

    fun bootstrapScript(): String {
        val z = zone().replace("'", "")
        return "Z='$z'\n" +
            "if [ ! -e \"/usr/share/zoneinfo/\$Z\" ]; then ( ${installCmd("tzdata", "tzdata")} ) >/dev/null 2>&1; fi\n" +
            "if command -v python3 >/dev/null 2>&1; then [ -x /usr/bin/pip3 ] || ( ${installCmd("py3-pip", "python3-pip")} ) >/dev/null 2>&1; else echo OMEGA_NO_PYTHON; fi\n" +
            "[ -e \"/usr/share/zoneinfo/\$Z\" ] && echo OMEGA_TZ_OK\n" +
            "[ -x /usr/bin/pip3 ] && echo OMEGA_PIP_OK\n" +
            "true\n"
    }

    /** One-tap installs from 功能自检: "pip" | "go" | "tzdata". Returns a line for a toast. */
    suspend fun install(ctx: Context, what: String): String {
        val (alpine, debian, check) = when (what) {
            "pip" -> Triple("py3-pip", "python3-pip", "pip3 --version")
            "go" -> Triple("go", "golang-go", "go version")
            else -> Triple("tzdata", "tzdata", "ls /usr/share/zoneinfo/${zone()}")
        }
        if (!PRootKernel.isBooted) runCatching { PRootKernel.boot(ctx.applicationContext) }
        val r = runCatching { ShellExecutor.execute(ctx.applicationContext, "( ${installCmd(alpine, debian)} ) 2>&1 | tail -n 3; $check 2>&1 | head -n 1", 600_000L) }
            .getOrElse { return "安装失败：${it.message}" }
        if (what == "tzdata") runCatching { PRootKernel.updateTimezone() }
        return (if (r.exitCode == 0) "已安装：" else "安装失败（退出码 ${r.exitCode}）：") + r.output.trim().lines().lastOrNull().orEmpty().take(120)
    }

    /** `KEY=VALUE` lines of the sandbox facts self-check and `omega env` report (one shell round trip). */
    suspend fun probe(ctx: Context): Map<String, String>? {
        if (!PRootKernel.isBooted) return null
        val r = runCatching {
            ShellExecutor.execute(
                ctx.applicationContext,
                "echo TZ=\$TZ; echo ETC_TZ=\$(cat /etc/timezone 2>/dev/null); echo LOCALTIME=\$([ -s /etc/localtime ] && echo yes || echo no); " +
                    "echo DATE=\$(date '+%Y-%m-%d %H:%M %Z'); echo PY=\$(python3 --version 2>&1 | head -n1); " +
                    "echo PIP=\$([ -x /usr/bin/pip3 ] && /usr/bin/pip3 --version 2>&1 | cut -c1-40 || echo missing); " +
                    "echo PIPSHIM=\$(grep -q 'omega-shim' /usr/local/bin/pip3 2>/dev/null && echo yes || echo no); " +
                    "echo GO=\$([ -x /usr/bin/go ] && /usr/bin/go version 2>&1 | cut -c1-40 || echo missing); " +
                    "echo GOPATH=\$GOPATH; echo PATHGO=\$(echo \$PATH | grep -q /root/go/bin && echo yes || echo no); " +
                    "echo PROXY=\${http_proxy:-none}; echo PROXY_SRC=\$OMEGA_PROXY_SOURCE; " +
                    "echo WRAP=\$([ -s /etc/omega/wrappers.json ] && echo yes || echo no); " +
                    "echo STUB=\$(head -n 2 /usr/local/bin/omega-browser-use 2>/dev/null | tail -n 1 | cut -c1-40)",
                60_000L,
            )
        }.getOrNull() ?: return null
        return r.output.lines().mapNotNull { l -> l.indexOf('=').takeIf { it > 0 }?.let { l.substring(0, it).trim() to l.substring(it + 1).trim() } }.toMap()
    }
}

/**
 * The `omega` umbrella CLI (an offload handler like the others). `omega help` lists the subcommands;
 * `omega browser <action> …` is exactly `omega-browser-use <action> …` (same options, same JSON envelope).
 */
class OmegaCli(private val app: Context) : NativeOffloadHandler {
    override fun handle(request: NativeOffloadRequest): NativeOffloadResult {
        val a = request.argv.drop(1)
        val sub = a.firstOrNull() ?: "help"
        val rest = a.drop(1)
        return try {
            when (sub) {
                "help", "-h", "--help" -> NativeOffloadResult(0, HELP)
                "browser", "b" -> {
                    val h = NativeOffloadServer.handlerFor("minis-browser-use")
                        ?: return err("browser", "unavailable", "the browser CLI is not registered", 69)
                    h.handle(request.copy(argv = listOf("omega-browser-use") + rest))
                }
                "actions" -> ok("actions", JSONObject().put("engine", OmegaBrowserPrefs.engine(app)).put("actions", JSONArray(BrowserAction.allValues)))
                "cookies" -> {
                    val h = NativeOffloadServer.handlerFor("minis-browser-use") ?: return err("cookies", "unavailable", "browser CLI missing", 69)
                    val extra = rest.toMutableList()
                    h.handle(request.copy(argv = listOf("omega-browser-use", "get_cookies", "--export") + extra))
                }
                "selfcheck", "self-check" -> {
                    val full = "--full" in rest
                    val r = runBlocking { withTimeoutOrNull(120_000) { OmegaSelfCheck.run(app, deep = full) } }
                        ?: return err("selfcheck", "timeout", "self-check did not finish in 120 s", 124)
                    if ("--json" in rest) NativeOffloadResult(0, OmegaSelfCheck.reportJson(r).toString(2) + "\n")
                    else NativeOffloadResult(0, OmegaSelfCheck.report(r))
                }
                "wrappers" -> NativeOffloadResult(0, (OmegaWrappers.manifest(app) ?: "{}") + "\n")
                "apk" -> apk("--copy" in rest)
                "sources" -> ok("sources", JSONObject()
                    .put("self_bundle", "/root/.omega/self")
                    .put("browser_bridge", JSONArray(listOf(
                        "browser/BrowserTabPool.kt", "browser/BrowserUseManager.kt", "browser/BrowserUseJS.kt",
                        "browser/MikaBrowserAdapter.kt", "browser/BrowserActionInput.kt", "browser/OmegaBridge112.kt",
                        "browser/OmegaBrowserSelfTest.kt", "browser/page.js", "browser/fixture/index.html", "browser/fixture/spa.html",
                    )))
                    .put("apk", app.applicationInfo.sourceDir))
                "log" -> NativeOffloadResult(0, OmegaBridgeLog.tail(app, rest.firstOrNull()?.toIntOrNull() ?: 80) + "\n")
                "dev" -> toggle("dev", rest) { OmegaBrowserPrefs.setDevMode(app, it) }
                "cookie-export" -> toggle("cookie-export", rest) { OmegaBrowserPrefs.setCookieExport(app, it) }
                "proxy" -> toggle("proxy", rest) { OmegaBrowserPrefs.setSandboxProxy(app, it); PRootKernel.updateProxy(app) }
                "engine" -> {
                    val v = rest.firstOrNull() ?: return ok("engine", OmegaBrowserPrefs.json(app))
                    if (v != OmegaBrowserPrefs.ENGINE_BUILTIN && v != OmegaBrowserPrefs.ENGINE_MIKA) return err("engine", "invalid_args", "engine is builtin or mika", 2)
                    OmegaBrowserPrefs.setEngine(app, v)
                    ok("engine", OmegaBrowserPrefs.json(app))
                }
                "settings", "env" -> ok(sub, OmegaBrowserPrefs.json(app)
                    .put("tz", OmegaSandboxTools.zone())
                    .put("proxy_source", if (OmegaBrowserPrefs.sandboxProxy(app)) "android-system-proxy" else "disabled")
                    .put("wrappers_manifest", "/etc/omega/wrappers.json"))
                else -> err(sub, "invalid_args", "unknown subcommand '$sub' (omega help)", 2)
            }
        } catch (e: Exception) {
            err(sub, "internal_error", "${e.javaClass.simpleName}: ${e.message}", 1)
        }
    }

    private fun toggle(name: String, rest: List<String>, set: (Boolean) -> Unit): NativeOffloadResult {
        val v = when (rest.firstOrNull()) { "on", "true", "1" -> true; "off", "false", "0" -> false; null -> null; else -> return err(name, "invalid_args", "use: omega $name on|off", 2) }
        if (v != null) set(v)
        return ok(name, OmegaBrowserPrefs.json(app))
    }

    private fun apk(copy: Boolean): NativeOffloadResult {
        val src = File(app.applicationInfo.sourceDir)
        val o = JSONObject().put("path_on_device", src.absolutePath).put("bytes", src.length())
            .put("version", "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})")
        if (copy) {
            val dest = PRootKernel.resolveHostPath("/root/.omega/OmegaBot.apk") ?: return err("apk", "unavailable", "sandbox not booted", 69)
            dest.parentFile?.mkdirs()
            src.copyTo(dest, overwrite = true)
            o.put("copied_to", "/root/.omega/OmegaBot.apk")
            o.put("sha256", MessageDigest.getInstance("SHA-256").let { md -> dest.inputStream().use { s -> val b = ByteArray(1 shl 16); while (true) { val n = s.read(b); if (n < 0) break; md.update(b, 0, n) } }; md.digest().joinToString("") { "%02x".format(it) } })
        }
        return ok("apk", o)
    }

    private fun ok(action: String, data: JSONObject) = NativeOffloadResult(0, JSONObject().put("ok", true).put("tool", "omega").put("action", action).put("data", data).toString(2) + "\n")
    private fun err(action: String, code: String, msg: String, exit: Int) = NativeOffloadResult(
        exit, JSONObject().put("ok", false).put("tool", "omega").put("action", action)
            .put("error", JSONObject().put("code", code).put("message", msg)).toString(2) + "\n",
    )

    companion object {
        val HELP = """
omega - Omega app CLI (served in-app through native offload)

USAGE:
  omega browser <action> [options]   the in-app browser; same as omega-browser-use (omega browser --help)
  omega actions                      browser actions and the engine in use
  omega cookies [--keywords k]       export the current page's cookies to /var/minis/offloads/cookies/ (needs cookie-export on)
  omega selfcheck [--full] [--json]  功能自检 (quick by default; --full adds network / sandbox / browser probes)
  omega wrappers                     manifest of /usr/local/bin wrappers (also /etc/omega/wrappers.json)
  omega apk [--copy]                 path, size and version of the installed APK; --copy puts it at /root/.omega/OmegaBot.apk
  omega sources                      where the browser-bridge sources are (/root/.omega/self)
  omega log [n]                      last n lines of the browser bridge log (developer mode)
  omega dev on|off                   developer mode: verbose browser bridge logs
  omega engine [builtin|mika]        browser engine (mika = experimental CDP engine)
  omega cookie-export on|off         allow get_cookies export=true to write cookie files for the sandbox
  omega proxy on|off                 pass the Android system proxy into sandbox processes
  omega env                          current settings, TZ and proxy source

EXIT CODES (all omega-* / minis-* / android-* CLIs):
  0 ok · 1 error ("ok": false) · 2 bad arguments · 4 not found · 69 unavailable · 77 permission denied / turned off
  124 timeout · 127 unknown command
""".trimStart()
    }
}

/**
 * [omegabot 1.0.12] CI probe for the sandbox fixes (logs `OmegaSandboxCI` PASS / FAIL / WARN lines and DONE):
 * exit-code mapping, self-documenting wrappers + manifest, IANA TZ / /etc/timezone, pip + pip3 both resolving,
 * a real `pip3 install` of a tiny package, the MCP installer's ensure_pip, and the go shim. Network-dependent steps
 * only WARN when the sandbox has no network (or the emulator cannot run the arm64 sandbox at all).
 */
object OmegaSandboxCi {
    private const val TAG = "OmegaSandboxCI"

    suspend fun run(ctx: Context) {
        val app = ctx.applicationContext
        fun log(level: String, m: String) = Log.i(TAG, "$level $m")
        try {
            // 1) exit-code contract (pure JVM)
            val m1 = OmegaCliExit.apply("t", NativeOffloadResult(0, "{\"ok\":false,\"error\":{\"code\":\"invalid_args\",\"message\":\"x\"}}"))
            val m2 = OmegaCliExit.apply("t", NativeOffloadResult(0, "{\"ok\":false,\"error\":{\"code\":\"internal_error\"}}"))
            val m3 = OmegaCliExit.apply("t", NativeOffloadResult(0, "{\"ok\":true,\"data\":{}}"))
            log(if (m1.exitCode == 2 && m2.exitCode == 1 && m3.exitCode == 0) "PASS" else "FAIL", "exit-code mapping ok:false→${m1.exitCode}/${m2.exitCode}, ok:true→${m3.exitCode}")
            if (!PRootKernel.isBooted) runCatching { PRootKernel.boot(app) }.onFailure { log("WARN", "sandbox boot: ${it.message}") }
            if (!PRootKernel.isBooted) { log("WARN", "sandbox not booted on this emulator; shell checks skipped"); return }
            val root = com.openminis.app.sandbox.RootfsManager.getInstance(app).rootfsDir
            val stub = runCatching { File(root, "usr/local/bin/omega-browser-use").readText() }.getOrDefault("")
            log(if (stub.contains("Omega CLI wrapper: omega-browser-use") && stub.contains("BrowserUseOffloadHandler")) "PASS" else "FAIL",
                "on-disk wrapper documents its in-app handler: ${stub.lines().getOrNull(5)?.trim()?.take(120)}")
            val man = runCatching { File(root, OmegaWrappers.ROOTFS_MANIFEST).readText() }.getOrDefault("")
            val appCopy = OmegaWrappers.manifest(app).orEmpty()
            log(if (man.contains("\"omega-browser-use\"") && man == appCopy) "PASS" else "FAIL", "wrapper manifest in rootfs == app copy (${man.length} chars)")
            val tz = runCatching { File(root, "etc/timezone").readText().trim() }.getOrDefault("")
            log(if (tz == OmegaSandboxTools.zone()) "PASS" else "FAIL", "/etc/timezone=$tz (device ${OmegaSandboxTools.zone()})")

            val alive = runCatching { ShellExecutor.execute(app, "echo OMEGA_ALIVE", 60_000L) }.getOrNull()
            if (alive == null || !alive.output.contains("OMEGA_ALIVE")) {
                log("WARN", "sandbox cannot run commands here (exit ${alive?.exitCode}): ${alive?.output?.take(160)}"); return
            }
            suspend fun sh(cmd: String, t: Long = 120_000L) = runCatching { ShellExecutor.execute(app, cmd, t) }.getOrNull()
            val env = sh("echo TZ=\$TZ; echo GOPATH=\$GOPATH; echo PATH=\$PATH; echo PROXY_SRC=\$OMEGA_PROXY_SOURCE")?.output.orEmpty()
            log("INFO", "env " + env.replace('\n', ' ').take(400))
            val cli = sh("omega engine bogus >/dev/null 2>&1; echo BADARG=\$?; omega help >/dev/null 2>&1; echo HELP=\$?; " +
                "omega-browser-use get_cookies --export >/dev/null 2>&1; echo EXPORT_OFF=\$?; omega-browser-use bogus_action >/dev/null 2>&1; echo BADACTION=\$?")?.output.orEmpty()
            val okCli = cli.contains("BADARG=2") && cli.contains("HELP=0") && !cli.contains("EXPORT_OFF=0") && !cli.contains("BADACTION=0")
            log(if (okCli) "PASS" else "FAIL", "CLI exit codes: " + cli.replace('\n', ' ').take(200))
            val net = sh("(wget -q -T 15 -O /dev/null https://pypi.org/simple/six/ || wget -q -T 15 -O /dev/null https://pypi.tuna.tsinghua.edu.cn/simple/six/) && echo NET_OK", 60_000L)?.output.orEmpty().contains("NET_OK")
            if (!net) { log("WARN", "sandbox has no network to PyPI; pip install checks skipped"); return }
            val py = sh("command -v python3 >/dev/null || apk add --no-cache python3 >/dev/null 2>&1 || (apt-get update -qq && apt-get install -y -qq python3) >/dev/null 2>&1; python3 --version", 400_000L)?.output.orEmpty()
            log("INFO", "python: ${py.trim().take(80)}")
            // the MCP installer path (utils/deps.py): ensure_pip must make both names resolve
            val ens = sh("cd /usr/local/lib/minis-mcp-cli && python3 -c \"from utils import deps; print('ENSURE_PIP', deps.ensure_pip())\"; " +
                "command -v pip >/dev/null && echo HAS_PIP; command -v pip3 >/dev/null && echo HAS_PIP3", 400_000L)?.output.orEmpty()
            log(if (ens.contains("ENSURE_PIP None") && ens.contains("HAS_PIP\n") && ens.contains("HAS_PIP3")) "PASS" else "FAIL", "MCP deps.ensure_pip + pip/pip3 on PATH: " + ens.replace('\n', ' ').take(240))
            val inst = sh("pip3 install --quiet --no-cache-dir six 2>&1 | tail -n 3; python3 -c \"import six; print('PIP_INSTALL_OK', six.__version__)\"; " +
                "cd /usr/local/lib/minis-mcp-cli && python3 -c \"from utils import deps; print('MCP_PIP_INSTALL', deps.pip_install('wheel'))\"", 400_000L)?.output.orEmpty()
            log(if (inst.contains("PIP_INSTALL_OK") && inst.contains("MCP_PIP_INSTALL None")) "PASS" else "FAIL", "pip install in the sandbox: " + inst.replace('\n', ' ').take(240))
            val shim = sh("head -n 2 /usr/local/bin/go | tail -n 1")?.output.orEmpty()
            log(if (shim.contains("omega-shim")) "PASS" else "FAIL", "go shim installed (${shim.trim()})")
        } catch (t: Throwable) {
            log("FAIL", "probe crashed: ${t.javaClass.simpleName}: ${t.message}")
        } finally {
            Log.i(TAG, "DONE")
        }
    }
}
