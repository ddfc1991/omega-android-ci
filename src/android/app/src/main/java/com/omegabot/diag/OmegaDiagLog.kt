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

    /** Share the log (with a device header) through the system share sheet. Returns false when there is nothing to share. */
    fun export(ctx: Context): Boolean {
        init(ctx)
        val d = dir ?: return false
        return runCatching {
            val out = File(d, "omega-diag-export.txt")
            val pi = runCatching { ctx.packageManager.getPackageInfo(ctx.packageName, 0) }.getOrNull()
            val header = buildString {
                append("Omega 诊断日志\n")
                append("app ").append(pi?.versionName).append(" (").append(pi?.let { androidx.core.content.pm.PackageInfoCompat.getLongVersionCode(it) }).append(")\n")
                append("device ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL)
                append(" · Android ").append(Build.VERSION.RELEASE).append(" (SDK ").append(Build.VERSION.SDK_INT).append(")\n")
                append("rom ").append(Build.DISPLAY).append("\n\n")
            }
            val prev = File(d, "omega-diag.1.log").takeIf { it.exists() }?.readText().orEmpty()
            val cur = File(d, "omega-diag.log").takeIf { it.exists() }?.readText().orEmpty()
            out.writeText(header + prev + cur.ifEmpty { "(还没有记录。先在引导页点一次「一键启动」再导出。)\n" })
            val uri = FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", out)
            val send = Intent(Intent.ACTION_SEND).apply {
                type = "text/plain"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "Omega 诊断日志")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            ctx.startActivity(Intent.createChooser(send, "导出诊断日志").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        }.getOrElse { Log.w(TAG, "export failed", it); false }
    }
}
