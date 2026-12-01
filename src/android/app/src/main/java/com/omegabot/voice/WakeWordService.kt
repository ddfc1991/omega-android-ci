package com.omegabot.voice

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * [omega-voice] Optional always-on wake word. A `microphone` foreground service
 * keeps the KWS loop alive with a persistent notification that has a 关闭 action.
 *
 * Platform rules this respects:
 *  - Android 14+: a microphone FGS may only be started while the app is in the
 *    foreground (while-in-use permission). So it starts from the settings toggle /
 *    app launch, never from BOOT_COMPLETED; after a reboot it resumes the next
 *    time the user opens Omega (see [resumeIfEnabled]).
 *  - Android 12+: starting an FGS from the background throws; caught and shown.
 *  - Opening the voice sheet from the background needs "显示在其他应用上层"
 *    (SYSTEM_ALERT_WINDOW, already declared by the app). Without it the
 *    conversation still runs headless and the notification shows it.
 */
class WakeWordService : Service() {

    private var scope: CoroutineScope? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            VoiceSettingsStore.update(this) { it.copy(wakeEnabled = false) }
            shutdown()
            return START_NOT_STICKY
        }
        ensureChannel(this)
        val phrase = VoiceSettingsStore.current(this).wakePhrase
        try {
            ServiceCompat.startForeground(
                this, NOTIFICATION_ID, build("说「$phrase」唤醒 Omega", null),
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else 0,
            )
        } catch (t: Throwable) {
            // ForegroundServiceStartNotAllowedException / SecurityException (mic while-in-use)
            Log.w(TAG, "cannot start microphone FGS", t)
            lastStartError = "唤醒词需要在 Omega 打开时开启"
            stopSelf()
            return START_NOT_STICKY
        }
        lastStartError = null
        if (scope == null) {
            val s = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
            scope = s
            OmegaVoiceEngine.startWakeLoop(this)
            s.launch {
                var prev: VoicePhase? = null
                OmegaVoiceEngine.state.map { Triple(it.phase, it.missing.isNotEmpty(), it.error) }.distinctUntilChanged().collect { (phase, missing, error) ->
                    if (missing) { lastStartError = "唤醒词模型还没下载"; shutdown(); return@collect }
                    if (phase == VoicePhase.IDLE && prev != null && !OmegaVoiceEngine.state.value.wakeArmed) {
                        lastStartError = error; shutdown(); return@collect
                    }
                    if (prev == VoicePhase.WAKE && phase == VoicePhase.LISTENING) bringUpSheet()
                    notify(
                        when (phase) {
                            VoicePhase.WAKE -> "说「$phrase」唤醒 Omega"
                            VoicePhase.LISTENING -> "正在听…"
                            VoicePhase.THINKING -> "正在想…"
                            VoicePhase.SPEAKING -> "正在回答，说话可以打断"
                            VoicePhase.IDLE -> "唤醒词已暂停"
                        },
                        error,
                    )
                    prev = phase
                }
            }
        }
        return START_STICKY
    }

    private fun bringUpSheet() {
        if (!Settings.canDrawOverlays(this)) return // headless conversation; the notification carries it
        openAppIntent(this)?.let { runCatching { startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
    }

    private fun notify(text: String, error: String?) {
        getSystemService(NotificationManager::class.java)?.notify(NOTIFICATION_ID, build(text, error))
    }

    private fun build(text: String, error: String?): Notification {
        val open = openAppIntent(this)?.let { PendingIntent.getActivity(this, 1, it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT) }
        val stop = PendingIntent.getService(
            this, 2, Intent(this, WakeWordService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Omega 语音唤醒")
            .setContentText(error ?: text)
            .setOngoing(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .apply { if (open != null) setContentIntent(open) }
            .addAction(0, "关闭", stop)
            .build()
    }

    private fun shutdown() {
        OmegaVoiceEngine.stopWakeLoop()
        scope?.cancel(); scope = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        scope?.let { OmegaVoiceEngine.stopWakeLoop(); it.cancel() }
        scope = null
        super.onDestroy()
    }

    companion object {
        private const val TAG = "OmegaWake"
        private const val CHANNEL_ID = "omega_voice_wake"
        private const val NOTIFICATION_ID = 0x0E6A
        private const val ACTION_STOP = "com.omegabot.voice.WAKE_STOP"
        /** Launcher intent extra the app's activity reads to open the voice sheet. */
        const val EXTRA_OPEN_VOICE = "omega_voice_open"

        /** Why the last start attempt failed (shown under the toggle), or null. */
        @Volatile var lastStartError: String? = null
            private set

        fun start(ctx: Context) {
            try {
                ContextCompat.startForegroundService(ctx, Intent(ctx, WakeWordService::class.java))
            } catch (t: Throwable) {
                lastStartError = "唤醒词需要在 Omega 打开时开启"
                Log.w(TAG, "startForegroundService failed", t)
            }
        }

        fun stop(ctx: Context) {
            ctx.startService(Intent(ctx, WakeWordService::class.java).setAction(ACTION_STOP))
        }

        /** Call from the activity's onResume: re-arms the wake word after a reboot / process death. */
        fun resumeIfEnabled(ctx: Context) {
            val s = VoiceSettingsStore.current(ctx)
            if (s.wakeEnabled && ModelManager.isInstalled(ctx, ModelCatalog.KWS_ZH_EN) && !OmegaVoiceEngine.state.value.wakeArmed) start(ctx)
        }

        fun openAppIntent(ctx: Context): Intent? =
            ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.putExtra(EXTRA_OPEN_VOICE, true)

        fun ensureChannel(ctx: Context) {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    NotificationChannel(CHANNEL_ID, "语音唤醒", NotificationManager.IMPORTANCE_LOW).apply {
                        description = "常驻监听唤醒词时显示"
                        setShowBadge(false)
                    },
                )
            }
        }
    }
}
