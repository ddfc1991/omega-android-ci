package com.omegabot.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * [omegabot 1.0.4] Plan progress as a persistent notification: 「第 x/y 步 · 当前步骤」, a
 * determinate progress bar and a 停止 button. On Android 16+ it asks to be a promoted
 * Live Update (setRequestPromotedOngoing + Notification.ProgressStyle, all by reflection so the
 * app still builds against older SDK stubs and runs on older phones); ColorOS maps promoted
 * notifications to 流体云. Older Android gets the same content as an ongoing notification.
 * One notification per running plan; it goes away when the plan ends.
 */
object OmegaPlanLive {
    private const val CH = "omega_plan_live"
    private const val BASE_ID = 0x0E6A100
    const val ACTION_STOP = "com.omegabot.app.PLAN_STOP"
    const val EXTRA_PLAN = "plan_id"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var started = false
    private val shown = HashSet<String>()

    /** Debug/CI: what the last build produced (title, text, promoted?), so smoke tests can assert it. */
    @Volatile var lastPosted: String? = null; private set

    fun start(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        OmegaPlanner.init(app)
        scope.launch {
            OmegaPlanner.plans.map { ps -> ps.filter { it.state == PlanState.RUNNING }.map { p -> Triple(p.id, p, p.steps.map { it.status }) } }
                .distinctUntilChanged()
                .collect { running -> sync(app, running.map { it.second }) }
        }
    }

    private fun idFor(planId: String) = BASE_ID + (planId.hashCode() and 0xFFFF)

    @Synchronized
    private fun sync(ctx: Context, running: List<Plan>) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val ids = running.map { it.id }.toSet()
        (shown - ids).forEach { runCatching { nm.cancel(idFor(it)) } }
        shown.retainAll(ids)
        running.forEach { p -> runCatching { nm.notify(idFor(p.id), build(ctx, p)); shown += p.id } }
    }

    /** 「第 2/5 步 · 打开淘宝待收货」 for a plan, used by the notification and the live page. */
    fun progressLine(p: Plan): Pair<String, String> {
        val total = p.steps.size.coerceAtLeast(1)
        val cur = p.steps.firstOrNull { it.status == StepStatus.RUNNING || it.status == StepStatus.WAITING }
        val done = p.steps.count { it.status == StepStatus.DONE }
        val idx = (if (cur != null) p.steps.indexOf(cur) + 1 else (done + 1)).coerceIn(1, total)
        val what = when {
            cur?.status == StepStatus.WAITING -> "等你确认：${cur.title}"
            cur != null -> cur.title
            else -> "准备下一步"
        }
        return "第 $idx/$total 步" to what
    }

    private fun build(ctx: Context, p: Plan): Notification {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(NotificationChannel(CH, "计划进度", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "正在执行的计划：第几步、在做什么，可以直接停止"
                setSound(null, null); enableVibration(false)
            })
        }
        val (stepNo, what) = progressLine(p)
        val total = p.steps.size.coerceAtLeast(1)
        val done = p.steps.count { it.status == StepStatus.DONE }
        val open = Intent(Intent.ACTION_VIEW, android.net.Uri.parse("omega://live/${p.id}"), ctx, com.openminis.app.MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_OPEN_LIVE, p.id)
        val openPi = PendingIntent.getActivity(ctx, idFor(p.id), open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val stop = Intent(ctx, StopReceiver::class.java).setAction(ACTION_STOP).putExtra(EXTRA_PLAN, p.id)
        val stopPi = PendingIntent.getBroadcast(ctx, idFor(p.id), stop, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH) else @Suppress("DEPRECATION") Notification.Builder(ctx))
            .setSmallIcon(com.openminis.app.R.drawable.ic_notification_question)
            .setContentTitle(p.goal.take(40))
            .setContentText("$stepNo · $what")
            .setSubText("计划")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setShowWhen(true).setWhen(p.createdAt).setUsesChronometer(true)
            .setCategory(Notification.CATEGORY_PROGRESS)
            .setContentIntent(openPi)
            .setProgress(total, done, false)
            .addAction(Notification.Action.Builder(null, "停止", stopPi).build())
        var promoted = false
        if (Build.VERSION.SDK_INT >= 36) runCatching {
            // Notification.ProgressStyle (API 36): one segment per step, progress = steps done.
            val styleCls = Class.forName("android.app.Notification\$ProgressStyle")
            val segCls = Class.forName("android.app.Notification\$ProgressStyle\$Segment")
            val style = styleCls.getConstructor().newInstance()
            val segs = java.util.ArrayList<Any>()
            repeat(total) { segs += segCls.getConstructor(Int::class.javaPrimitiveType).newInstance(1) }
            styleCls.getMethod("setProgressSegments", java.util.List::class.java).invoke(style, segs)
            styleCls.getMethod("setProgress", Int::class.javaPrimitiveType).invoke(style, done)
            Notification.Builder::class.java.getMethod("setStyle", Notification.Style::class.java).invoke(b, style)
        }
        if (Build.VERSION.SDK_INT >= 36) runCatching {
            Notification.Builder::class.java.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType).invoke(b, true)
            Notification.Builder::class.java.getMethod("setShortCriticalText", String::class.java).invoke(b, "$done/$total")
            promoted = true
        }
        lastPosted = "${p.goal} | $stepNo · $what | promoted=$promoted"
        return b.build()
    }

    const val EXTRA_OPEN_LIVE = "omega_open_live"

    class StopReceiver : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_STOP) return
            val id = intent.getStringExtra(EXTRA_PLAN) ?: return
            OmegaPlanner.init(context.applicationContext)
            OmegaPlanner.cancel(context.applicationContext, id)
        }
    }
}
