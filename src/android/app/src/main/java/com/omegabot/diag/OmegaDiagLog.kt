package com.omegabot.diag

import android.content.Context
import android.content.Intent
import android.os.Build
import android.util.Log
import androidx.core.content.FileProvider
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [omegabot 1.0.2] Plain-text diagnostic log the user can export from
 * 设置 → 诊断日志. Written to filesDir/logs/omega-diag.log (the `logs/` root is
 * already exposed by the app FileProvider). Holds launch stages, uids, SELinux
 * mode and probe output for the phone helper; never passwords, nonces or keys.
 * Rotates at 512 KB (one previous file kept).
 */
object OmegaDiagLog {
    private const val TAG = "OmegaDiag"
    private const val MAX = 512 * 1024L
    @Volatile private var dir: File? = null
    private val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss.SSS", Locale.US)

    fun init(ctx: Context) {
        if (dir != null) return
        dir = File(ctx.applicationContext.filesDir, "logs").apply { mkdirs() }
    }

    fun file(ctx: Context): File { init(ctx); return File(dir, "omega-diag.log") }

    @Volatile private var crashHook = false

    /**
     * [omegabot 1.0.3] Chained uncaught-exception hook: writes the stack trace to
     * logs/crash-omega-<time>.log (picked up by the diagnostic zip), then hands
     * the crash to whatever handler was installed before (ACRA / system).
     */
    fun installCrashHandler(ctx: Context) {
        if (crashHook) return
        crashHook = true
        init(ctx)
        val prev = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            runCatching {
                val d = dir
                if (d != null) {
                    val sw = java.io.StringWriter(); e.printStackTrace(java.io.PrintWriter(sw))
                    File(d, "crash-omega-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".log")
                        .writeText("thread=${t.name}\n${Build.MANUFACTURER} ${Build.MODEL} SDK ${Build.VERSION.SDK_INT}\n\n$sw")
                }
            }
            prev?.uncaughtException(t, e)
        }
    }

    @Synchronized
    fun log(area: String, msg: String) {
        Log.i(TAG, "[$area] $msg")
        val d = dir ?: return
        runCatching {
            val f = File(d, "omega-diag.log")
            if (f.length() > MAX) { File(d, "omega-diag.1.log").delete(); f.renameTo(File(d, "omega-diag.1.log")) }
            f.appendText("${fmt.format(Date())} [$area] ${msg.replace("\n", "\n    ")}\n")
        }
    }

    /**
     * [omegabot 1.0.3] One-tap diagnostic bundle: a zip with
     *  - README.txt (app version, device, ROM, sandbox state + doctor report),
     *  - every file under filesDir/logs (AppLogger daily logs, ACRA / native
     *    crash reports crash-*.log, this Omega diag log),
     *  - logcat.txt: the last ~3000 lines of this app's own logcat,
     * shared through the system share sheet. Runs off the main thread; returns
     * false only when it could not even start.
     */
    fun export(ctx: Context): Boolean {
        init(ctx)
        val d = dir ?: return false
        val app = ctx.applicationContext
        Thread {
            val result = runCatching {
                val out = File(d, "omega-diagnostics.zip")
                out.delete()
                val pi = runCatching { app.packageManager.getPackageInfo(app.packageName, 0) }.getOrNull()
                val readme = buildString {
                    append("Omega 诊断包\n")
                    append("生成时间 ").append(fmt.format(Date())).append("\n")
                    append("app ").append(pi?.versionName).append(" (").append(pi?.let { androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it) }).append(")\n")
                    append("device ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                    append(" · Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
                    append("abi ").append(Build.SUPPORTED_ABIS.joinToString()).append("\n")
                    append("rom ").append(Build.DISPLAY).append("\n\n")
                    append("── 沙箱 ──\n")
                    runCatching {
                        val mgr = com.openminis.app.sandbox.RootfsManager.getInstance(app)
                        append("rootfs installed=").append(mgr.isInstalled).append(" state=").append(mgr.installState.value).append("\n")
                        append("proot=").append(File(app.applicationInfo.nativeLibraryDir, "libproot.so").exists())
                        append(" loader=").append(File(app.applicationInfo.nativeLibraryDir, "libproot-loader.so").exists())
                        append(" booted=").append(com.openminis.app.sandbox.PRootKernel.isBooted).append("\n")
                    }
                    val rep = com.omegabot.core.SandboxDoctor.report.value
                    if (rep == null) append("体检：本次运行还没做过（设置 › 沙箱 › 重新连接 可触发）\n")
                    else rep.steps.forEach { append(if (it.ok) "  ✓ " else "  ✗ ").append(it.label).append(' ').append(it.detail).append("\n") }
                    append("\n文件：logs/ 下全部日志与崩溃报告（crash-*.log）、logcat.txt（本应用最近日志）。不含密码、密钥或聊天内容。\n")
                }
                val logcat = runCatching {
                    val p = Runtime.getRuntime().exec(arrayOf("logcat", "-d", "-v", "time", "-t", "3000", "--pid", android.os.Process.myPid().toString()))
                    val text = p.inputStream.bufferedReader().readText()
                    p.waitFor(); text
                }.getOrElse { "logcat 读取失败：${it.message}" }
                java.util.zip.ZipOutputStream(out.outputStream().buffered()).use { zip ->
                    fun put(name: String, bytes: ByteArray) {
                        zip.putNextEntry(java.util.zip.ZipEntry(name)); zip.write(bytes); zip.closeEntry()
                    }
                    put("README.txt", readme.toByteArray())
                    put("logcat.txt", logcat.toByteArray())
                    d.listFiles()?.filter { it.isFile && it.name != out.name && !it.name.endsWith(".zip") && it.length() < 8L * 1024 * 1024 }
                        ?.sortedBy { it.name }?.forEach { f -> runCatching { put("logs/" + f.name, f.readBytes()) } }
                }
                out
            }
            android.os.Handler(android.os.Looper.getMainLooper()).post {
                result.onSuccess { out ->
                    runCatching {
                        val uri = FileProvider.getUriForFile(app, app.packageName + ".fileprovider", out)
                        val send = Intent(Intent.ACTION_SEND).apply {
                            type = "application/zip"
                            putExtra(Intent.EXTRA_STREAM, uri)
                            putExtra(Intent.EXTRA_SUBJECT, "Omega 诊断包")
                            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                        }
                        app.startActivity(Intent.createChooser(send, "导出诊断包").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                    }.onFailure { Log.w(TAG, "share failed", it); com.omegabot.ui.OmegaToast.show("分享失败：${it.message}") }
                }.onFailure {
                    Log.w(TAG, "export failed", it)
                    com.omegabot.ui.OmegaToast.show("导出失败：${it.message}")
                }
            }
        }.apply { name = "omega-diag-export" }.start()
        return true
    }
}
