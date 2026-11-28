package com.openminis.app.mibot.proactive

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.openminis.app.R
import com.openminis.app.logging.AppLogger

/**
 * [fork/proactive-engine] Tray notifications for proactive deliveries.
 *
 * Separate channel from BackgroundTaskNotifier's task-completion channel on
 * purpose: the user tunes "Mibot speaks up" independently of "your task
 * finished". Both deep-link the same way — the notification is only ever a
 * shortcut into the assistant chat, never the message itself.
 */
object ProactiveNotifier {

    private const val TAG = "ProactiveNotifier"
    private const val CHANNEL_ID = "mibot_proactive"
    private const val NOTIF_ID = 0x4D42 // "MB"

    private fun ensureChannel(ctx: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            nm.createNotificationChannel(
                NotificationChannel(
                    CHANNEL_ID,
                    "Mibot 主动提醒",
                    NotificationManager.IMPORTANCE_DEFAULT,
                ).apply { description = "Mibot 主动发起的提醒与发现" }
            )
        }
    }

    /**
     * Post a tray notification for [text]. priority >= 3 bumps the channel
     * importance is NOT dynamic (channels are immutable), so priority only
     * affects the per-notification flag, not the channel.
     */
    fun post(ctx: Context, text: String, priority: Int) {
        runCatching {
            val nm = NotificationManagerCompat.from(ctx)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && !nm.areNotificationsEnabled()) {
                return
            }
            ensureChannel(ctx)
            val deepLink = Uri.parse("minis://session/${ProactiveEngine.ASSISTANT_SESSION_ID}")
            val intent = Intent(Intent.ACTION_VIEW, deepLink).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP)
            }
            val pi = PendingIntent.getActivity(
                ctx, NOTIF_ID, intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
            val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
                .setSmallIcon(R.mipmap.ic_launcher)
                .setContentTitle("Mibot 助手")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText(text))
                .setContentIntent(pi)
                .setAutoCancel(true)
                .setPriority(
                    if (priority >= 3) NotificationCompat.PRIORITY_HIGH
                    else NotificationCompat.PRIORITY_DEFAULT
                )
                .setCategory(NotificationCompat.CATEGORY_MESSAGE)
                .build()
            nm.notify("proactive", NOTIF_ID, n)
        }.onFailure { AppLogger.warning(TAG, "post failed: ${it.message}") }
    }
}
