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
        val n = Notification.Builder(this, CH)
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

    fun batteryExempt(ctx: Context): Boolean = runCatching { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }.getOrDefault(false)

    fun requestBatteryExemption(ctx: Context) = runCatching {
        ctx.startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }
}
