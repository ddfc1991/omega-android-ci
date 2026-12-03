package com.omegabot.core

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import com.openminis.app.MinisApp
import com.openminis.app.R
import com.openminis.app.mibot.queue.TaskRunQueue
import com.openminis.app.mibot.queue.TaskRunState
import com.openminis.app.service.SessionActivityTracker
import com.openminis.app.service.SessionUnreadStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.merge
import kotlinx.coroutines.launch
import java.util.Calendar

/**
 * [omegabot 1.0.4] The engine as one value for the UI: the top-bar orb colour,
 * the engine sheet (手动 / 半自动 / 全自动, stats, activity) and the ongoing
 * "Omega 正在执行" notification all read [state].
 *
 * Status priority: 模型不可用 (orange) > 运行 (green) > 全自动 (purple) > 待机 (gray).
 * [Snapshot.unread] = unseen results: sessions with an unread dot
 * ([SessionUnreadStore], set when a background turn finishes off-screen)
 * plus proactive suggestions not handled yet.
 */
object OmegaEngine {
    enum class Status(val label: String) { IDLE("待机"), RUNNING("运行"), FULL_AUTO("全自动"), UNAVAILABLE("模型不可用") }

    data class Snapshot(
        val status: Status = Status.IDLE,
        val autonomy: Int = OmegaControl.AUTONOMY_FULL,
        val running: Boolean = false,
        val paused: Boolean = false,
        val modelOk: Boolean = true,
        val todayActions: Int = 0,
        val pending: Int = 0,
        val runningSince: Long? = null,
        val unread: Int = 0,
        val doing: String? = null,
        val task: String? = null,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _state = MutableStateFlow(Snapshot())
    val state: StateFlow<Snapshot> = _state.asStateFlow()

    /** CI / debug: force a status and unread count for screenshots (null = live). */
    private val _demo = MutableStateFlow<Pair<Status, Int>?>(null)
    /** [omegabot 1.0.7] Pull-to-refresh: re-read model availability, counts and unread. */
    fun refresh() { app?.let { recompute(it) } }
    fun setDemo(status: Status?, unread: Int = 0) { _demo.value = status?.let { it to unread }; app?.let { recompute(it) } }

    @Volatile private var started = false
    @Volatile private var app: Context? = null
    private var runningSince: Long? = null

    @OptIn(FlowPreview::class)
    fun init(ctx: Context) {
        val a = ctx.applicationContext
        app = a
        if (started) return
        started = true
        runCatching { OmegaControl.init(a) }
        runCatching { OmegaPlanner.init(a) }
        runCatching { ProactiveEngine.init(a) }
        OmegaActivityFeed.start()
        val triggers = buildList<kotlinx.coroutines.flow.Flow<Unit>> {
            add(ProactiveEngine.suggestions.map { })
            add(ProactiveEngine.status.map { })
            add(OmegaPlanner.plans.map { })
            add(OmegaControl.autonomyFlow.map { })
            add(OmegaControl.stopped.map { })
            add(SessionActivityTracker.processingSessions.map { })
            add(SessionActivityTracker.isToolRunning.map { })
            add(SessionActivityTracker.isThinking.map { })
            add(SessionUnreadStore.ids.map { })
            add(OmegaActivityFeed.steps.map { })
            add(_demo.map { })
            runCatching { add(TaskRunQueue.get(a).runs.map { }) }
            (a as? MinisApp)?.providerRepositoryOrNull?.let { add(it.config.map { }) }
        }
        scope.launch {
            merge(*triggers.toTypedArray()).debounce(150).collect { recompute(a) }
        }
        recompute(a)
    }

    private fun modelAvailable(ctx: Context): Boolean {
        val repo = (ctx.applicationContext as? MinisApp)?.providerRepositoryOrNull ?: return false
        return runCatching { repo.allVisibleEntries().isNotEmpty() }.getOrDefault(false)
    }

    private fun startOfToday(): Long = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0)
    }.timeInMillis

    @Synchronized
    private fun recompute(ctx: Context) {
        val plans = OmegaPlanner.plans.value
        val runs = runCatching { TaskRunQueue.get(ctx).runs.value }.getOrDefault(emptyList())
        val runningPlan = plans.firstOrNull { it.state == PlanState.RUNNING }
        val runningStep = runningPlan?.steps?.firstOrNull { it.status == StepStatus.RUNNING }
        val toolRunning = SessionActivityTracker.isToolRunning.value
        val thinking = SessionActivityTracker.isThinking.value
        val processing = SessionActivityTracker.processingSessions.value.isNotEmpty()
        val queueRunning = runs.any { it.state == TaskRunState.RUNNING }
        val stopped = OmegaControl.stopped.value
        val running = !stopped && (runningPlan != null || queueRunning || toolRunning || thinking || processing)
        val modelOk = modelAvailable(ctx)
        val autonomy = OmegaControl.autonomyFlow.value
        val paused = stopped || ProactiveEngine.status.value.startsWith("已暂停")
        if (running && runningSince == null) runningSince = System.currentTimeMillis()
        if (!running) runningSince = null
        val today = startOfToday()
        val actions = OmegaActivityFeed.steps.value.count { it.startedAt >= today } +
            ProactiveEngine.log.value.count { it.at >= today && it.kind != "暂停" }
        val pending = plans.sumOf { p -> p.steps.count { it.status == StepStatus.WAITING } } + runs.count { it.state == TaskRunState.HELD }
        val unread = SessionUnreadStore.ids.value.size + ProactiveEngine.suggestions.value.count { it.status == "new" }
        var status = when {
            !modelOk -> Status.UNAVAILABLE
            running -> Status.RUNNING
            autonomy == OmegaControl.AUTONOMY_FULL && !paused && ProactiveEngine.enabled(ctx) -> Status.FULL_AUTO
            else -> Status.IDLE
        }
        var unreadOut = unread
        _demo.value?.let { (st, n) -> status = st; unreadOut = n }
        val doing = when {
            toolRunning -> SessionActivityTracker.currentToolName.value?.let { com.openminis.app.ui.chat.friendlyToolTitleFor(it) } ?: "执行工具"
            thinking -> "思考中"
            runningStep != null -> runningStep.title
            processing -> "回复中"
            queueRunning -> runs.firstOrNull { it.state == TaskRunState.RUNNING }?.goal
            else -> null
        }
        val snap = Snapshot(
            status = status, autonomy = autonomy, running = running, paused = paused, modelOk = modelOk,
            todayActions = actions, pending = pending, runningSince = runningSince, unread = unreadOut,
            doing = doing, task = runningPlan?.goal,
        )
        val prev = _state.value
        _state.value = snap
        if (prev.running != snap.running || prev.doing != snap.doing || prev.task != snap.task) updateNotification(ctx, snap, background = runningPlan != null || queueRunning)
    }

    // ───────── ongoing notification while running ─────────

    private const val CH = "omega_engine_run"
    private const val NID = 0x0E6B

    /**
     * Ongoing "Omega 正在执行" notification with 停止. Shown for background work
     * (a plan step or a queued task) and for any run while the app is not in
     * the foreground; a chat reply streaming on screen does not raise it.
     */
    private fun updateNotification(ctx: Context, s: Snapshot, background: Boolean) {
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        val foreground = runCatching {
            androidx.lifecycle.ProcessLifecycleOwner.get().lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.STARTED)
        }.getOrDefault(true)
        if (!s.running || (!background && foreground)) { runCatching { nm.cancel(NID) }; return }
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        runCatching { nm.createNotificationChannel(NotificationChannel(CH, "Omega 正在执行", NotificationManager.IMPORTANCE_LOW)) }
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let { PendingIntent.getActivity(ctx, 3, it, PendingIntent.FLAG_IMMUTABLE) }
        val n = Notification.Builder(ctx, CH).setColor(com.omegabot.ui.OmegaNotif.ACCENT)
            .setSmallIcon(R.drawable.ic_notification_omega)
            .setContentTitle(s.task?.let { "Omega 正在执行：${it.take(24)}" } ?: "Omega 正在执行")
            .setContentText(s.doing ?: "后台任务进行中")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(s.runningSince != null)
            .setWhen(s.runningSince ?: System.currentTimeMillis())
            .setContentIntent(open)
            .addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "停止", ProactiveReceiver.pi(ctx, "engine", "stop", 0)).build())
            .build()
        runCatching { nm.notify(NID, n) }
    }

    /** 停止: every running chat turn, plan and queued task. */
    fun stopAll(ctx: Context) {
        runCatching { SessionActivityTracker.stopAllByUser() }
        OmegaPlanner.cancelAll()
        OmegaActivityFeed.closeAll()
        runCatching {
            val q = TaskRunQueue.get(ctx)
            q.queue().forEach { q.cancel(it.id) }
            q.current()?.let { q.cancel(it.id) }
        }
        runCatching { ctx.getSystemService(NotificationManager::class.java)?.cancel(NID) }
    }

    /** 暂停 / 继续 the proactive loop (does not cancel a run in progress). */
    fun togglePause(ctx: Context) {
        val s = _state.value
        if (s.paused) OmegaControl.resume(ctx) else ProactiveEngine.pause(ctx, reason = "手动暂停")
        recompute(ctx.applicationContext)
    }

    /** Mark every unread result as read (the sheet's 全部已读). */
    fun markAllRead() {
        SessionUnreadStore.ids.value.toList().forEach { SessionUnreadStore.markRead(it) }
    }
}
