package com.omegabot.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.provider.Settings
import com.openminis.app.R
import com.openminis.app.offload.ShizukuManager

/**
 * [omegabot] Foreground service that keeps the proactive perception → decide → act
 * loop alive. Started at app launch and after boot (OmegaBootReceiver).
 */
class OmegaProactiveService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) { stopSelf(); return START_NOT_STICKY }
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Omega 主动引擎", NotificationManager.IMPORTANCE_MIN))
        val open = packageManager.getLaunchIntentForPackage(packageName)?.let { PendingIntent.getActivity(this, 1, it, PendingIntent.FLAG_IMMUTABLE) }
        val stop = PendingIntent.getService(this, 2, Intent(this, OmegaProactiveService::class.java).setAction(ACTION_STOP), PendingIntent.FLAG_IMMUTABLE)
        val n = Notification.Builder(this, CH).setColor(com.omegabot.ui.OmegaNotif.ACCENT)
            .setSmallIcon(R.drawable.ic_notification_omega)
            .setContentTitle("Omega 在感知")
            .setContentText("主动引擎运行中 · 有值得做的事会告诉你")
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "暂停", stop).build())
            .setOngoing(true)
            .build()
        runCatching {
            if (Build.VERSION.SDK_INT >= 34) startForeground(NID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
            else startForeground(NID, n)
        }.onFailure { stopSelf(); return START_NOT_STICKY }
        ProactiveEngine.runLoop(this)
        runCatching { OmegaEngine.init(this) }
        return START_STICKY
    }

    override fun onDestroy() { ProactiveEngine.stopLoop(); super.onDestroy() }

    companion object {
        private const val CH = "omega_engine"
        private const val NID = 0x0E6A
        private const val ACTION_STOP = "omega.stop"

        fun start(ctx: Context) = runCatching {
            val app = ctx.applicationContext
            if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(Intent(app, OmegaProactiveService::class.java)) else app.startService(Intent(app, OmegaProactiveService::class.java))
        }

        fun stop(ctx: Context) = runCatching { ctx.applicationContext.stopService(Intent(ctx.applicationContext, OmegaProactiveService::class.java)) }
    }
}

/**
 * [omegabot] Shizuku is the top privileged tier (no root needed). Grants Omega's
 * own special permissions through the Shizuku shell where Android allows it.
 */
object OmegaShizuku {
    data class Grant(val name: String, val ok: Boolean, val detail: String)

    fun ready(): Boolean = runCatching { ShizukuManager.isReady() }.getOrDefault(false)

    private fun sh(cmd: String): Pair<Boolean, String> = runCatching {
        val r = ShizukuManager.runProcess(arrayOf("sh", "-c", cmd), timeoutMs = 8_000L)
        (r.exitCode == 0) to (r.stdout + r.stderr).trim().take(200)
    }.getOrElse { false to (it.message ?: "error") }

    /** Self-grant: usage stats, notification listener, a11y, battery whitelist, secure settings, overlay. */
    fun grantAll(ctx: Context): List<Grant> {
        if (!ready()) return listOf(Grant("Shizuku", false, "Shizuku 未就绪：请先在 Shizuku 中授权 Omega"))
        val pkg = ctx.packageName
        val nls = "$pkg/com.openminis.app.offload.MinisNotificationListenerService"
        val out = mutableListOf<Grant>()
        fun g(name: String, cmd: String) { val (ok, d) = sh(cmd); out += Grant(name, ok, d) }
        g("使用情况访问", "appops set $pkg GET_USAGE_STATS allow")
        g("WRITE_SECURE_SETTINGS", "pm grant $pkg android.permission.WRITE_SECURE_SETTINGS")
        g("通知读取", "cmd notification allow_listener $nls")
        g("电池优化豁免", "dumpsys deviceidle whitelist +$pkg")
        g("悬浮窗", "appops set $pkg SYSTEM_ALERT_WINDOW allow")
        g("后台运行", "appops set $pkg RUN_ANY_IN_BACKGROUND allow")
        g("通知权限", "pm grant $pkg android.permission.POST_NOTIFICATIONS")
        g("日历", "pm grant $pkg android.permission.READ_CALENDAR")
        // Accessibility: append our service to the enabled list (needs WRITE_SECURE_SETTINGS, run as shell).
        val a11y = runCatching {
            val svc = ctx.packageManager.getPackageInfo(pkg, android.content.pm.PackageManager.GET_SERVICES).services
                ?.firstOrNull { it.permission == "android.permission.BIND_ACCESSIBILITY_SERVICE" }?.name
            svc?.let { "$pkg/$it" }
        }.getOrNull()
        if (a11y != null) {
            val cur = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            if (!cur.contains(a11y)) {
                val next = if (cur.isBlank()) a11y else "$cur:$a11y"
                g("无障碍服务", "settings put secure enabled_accessibility_services '$next' && settings put secure accessibility_enabled 1")
            } else out += Grant("无障碍服务", true, "已开启")
        }
        return out
    }

    fun batteryExempt(ctx: Context): Boolean = runCatching { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }.getOrDefault(false)

    fun requestBatteryExemption(ctx: Context) = runCatching {
        ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
