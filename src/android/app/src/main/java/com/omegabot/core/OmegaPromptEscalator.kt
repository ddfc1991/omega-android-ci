package com.omegabot.core

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.omegabot.diag.OmegaDiagLog
import com.openminis.app.MainActivity
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.config.confirm.ConfigConfirmationGate
import com.openminis.app.mibot.vault.VaultConfirmBus
import com.openminis.app.offload.OffloadPermissionManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.launch

/**
 * [omegabot 1.0.3] 验证弹窗弹到最前端.
 *
 * Every confirmation the agent can block on (tool permission, Android runtime
 * permission, "open settings" gate, vault / plugin confirmation, minis-config
 * change) is a StateFlow whose dialog is hosted at the Compose root of
 * MainActivity. While the app is in front that is enough. While it is NOT
 * (the agent is operating another app, or the screen is off) nothing showed,
 * the request timed out and the task failed "for no reason".
 *
 * When a prompt becomes pending in the background this:
 *  1. brings MainActivity to the front (NEW_TASK | REORDER_TO_FRONT |
 *     SINGLE_TOP) — allowed when the app holds "display over other apps" or
 *     its accessibility service is bound;
 *  2. always posts a high-priority notification with a full-screen intent,
 *     which the system turns into a heads-up banner (or launches the activity
 *     over the lock screen), so the user is reached even when 1. is blocked by
 *     background-activity-start rules;
 *  3. cancels that notification as soon as the prompt is answered or expires.
 */
object OmegaPromptEscalator {
    const val EXTRA_PROMPT = "omega_prompt"
    private const val CHANNEL = "omega_verify"
    private const val NOTIF_ID = 0x0E6A

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    @Volatile private var started = false

    private val _pending = MutableStateFlow<String?>(null)
    /** Human label of the prompt waiting for the user, or null. */
    val pending: StateFlow<String?> = _pending.asStateFlow()

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        ensureChannel(app)
        scope.launch {
            combine(
                OffloadPermissionManager.pendingRequest,
                OffloadPermissionManager.pendingAndroidPermission,
                OffloadPermissionManager.pendingSettingsGate,
                VaultConfirmBus.pending,
                ConfigConfirmationGate.pending,
            ) { tool, android, gate, vault, config ->
                when {
                    tool != null -> "允许 Omega 使用「${tool.toolTitle}」？"
                    android != null -> "Omega 需要一项系统权限"
                    gate != null -> gate.title
                    vault != null -> vault.title
                    config != null -> config.caption?.takeIf { it.isNotBlank() } ?: "确认设置变更"
                    else -> null
                }
            }.distinctUntilChanged().collect { label ->
                _pending.value = label
                if (label == null) {
                    NotificationManagerCompat.from(app).cancel(NOTIF_ID)
                } else if ((app as? MinisApp)?.isAppForeground() != true) {
                    escalate(app, label)
                }
            }
        }
    }

    private fun launchIntent(ctx: Context): Intent = Intent(ctx, MainActivity::class.java).apply {
        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        putExtra(EXTRA_PROMPT, true)
    }

    private fun escalate(ctx: Context, label: String) {
        OmegaDiagLog.init(ctx)
        val canOverlay = Build.VERSION.SDK_INT < Build.VERSION_CODES.M || Settings.canDrawOverlays(ctx)
        runCatching { ctx.startActivity(launchIntent(ctx)) }
            .onFailure { OmegaDiagLog.log("prompt", "bring-to-front failed: ${it.message}") }
        OmegaDiagLog.log("prompt", "escalate '$label' overlay=$canOverlay")
        val pi = PendingIntent.getActivity(
            ctx, NOTIF_ID, launchIntent(ctx),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL).setColor(com.omegabot.ui.OmegaNotif.ACCENT)
            .setSmallIcon(R.drawable.ic_notification_omega)
            .setContentTitle("Omega 需要你确认")
            .setContentText(label)
            .setStyle(NotificationCompat.BigTextStyle().bigText("$label\n点这里回到 Omega 处理，任务正在等你。"))
            .setPriority(NotificationCompat.PRIORITY_MAX)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setAutoCancel(true)
            .setOngoing(true)
            .setContentIntent(pi)
            .setFullScreenIntent(pi, true)
            .build()
        runCatching { NotificationManagerCompat.from(ctx).notify(NOTIF_ID, n) }
            .onFailure { OmegaDiagLog.log("prompt", "notify failed: ${it.message}") }
    }

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        if (nm.getNotificationChannel(CHANNEL) != null) return
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, "需要你确认", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "Omega 执行任务时需要你确认权限或操作"
                lockscreenVisibility = android.app.Notification.VISIBILITY_PUBLIC
                enableVibration(true)
            },
        )
    }
}
