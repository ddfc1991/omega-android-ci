package com.omegabot.ui

import android.content.Context
import android.content.Intent
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * [omegabot 1.0.3] Debug-only intent hooks for the CI smoke run. Release builds
 * ignore every extra (the caller passes BuildConfig.DEBUG).
 *
 *   --es omega_route <route>     open a named route (see [routeFor])
 *   --ei omega_tab <0..3>        switch the shell tab
 *   --ei omega_bar <0..4>        set the bottom-bar style (persisted, same as 设置 › 外观)
 *   --ez omega_handoff true      open the verification handoff demo sheet
 *   --ez omega_chat_menu true    open the chat ⋯ sheet on the next chat shown
 *   --ez omega_quick true        open the 悬浮胶囊 quick panel
 *   --ez omega_seed_plans true   seed two finished plans (OmegaPlanner store) with their
 *                                step sessions (tagged omega_plan:<id>) + a repeated
 *                                scheduled job, so 会话's plan-card folding is exercised
 */
object OmegaDebug {
    /** Route the NavHost should open next (consumed once by AppNavigation). */
    val pendingRoute = MutableStateFlow<String?>(null)
    /** One-shot request for HqChatScreen to open its ⋯ sheet. */
    val openChatMenu = MutableStateFlow(false)
    /** One-shot request to open the quick (+) panel of the floating-capsule bar. */
    val openQuickPanel = MutableStateFlow(false)

    fun routeFor(name: String): String = when (name.lowercase()) {
        "home" -> OmegaRoutes.HOME
        "activity", "活动" -> OmegaRoutes.ACTIVITY
        "router", "路由" -> OmegaRoutes.ROUTER
        "control", "权限", "授权" -> OmegaRoutes.CONTROL
        "providers", "服务商" -> com.openminis.app.ui.navigation.Routes.PROVIDER_LIST
        // 设置 lives in the 我 tab (OmegaRoutes.SETTINGS has no destination); handled in [handle].
        "settings", "设置" -> OmegaRoutes.HOME
        "appearance", "外观" -> OmegaRoutes.APPEARANCE
        "bars", "底栏" -> OmegaRoutes.BAR_STYLE
        "apps", "picker" -> OmegaRoutes.APP_PICKER
        "usage", "用量" -> OmegaRoutes.USAGE
        "newchat", "chat" -> com.openminis.app.ui.navigation.Routes.chat("__new__ci")
        else -> name
    }

    fun handle(ctx: Context, intent: Intent?, debug: Boolean) {
        if (intent == null) return
        // Not debug-only: the handoff notification's 去处理 opens the sheet.
        if (intent.getBooleanExtra(com.omegabot.core.OmegaHandoff.EXTRA_HANDOFF, false)) OmegaHandoffUi.open.value = true
        // Not debug-only: tapping the plan progress notification opens that plan's live view.
        intent.getStringExtra(com.omegabot.core.OmegaPlanLive.EXTRA_OPEN_LIVE)?.takeIf { it.isNotBlank() }?.let { pendingRoute.value = OmegaRoutes.live(it) }
        runCatching { com.omegabot.voice.integration.OmegaVoiceBindings.handleIntent(intent) }
        // Not debug-only: the edge sidebar's quick actions.
        intent.getStringExtra(com.omegabot.core.OmegaEdgeSidebar.EXTRA_ACTION)?.let { a ->
            intent.removeExtra(com.omegabot.core.OmegaEdgeSidebar.EXTRA_ACTION)
            when {
                a == "chat" -> pendingRoute.value = com.openminis.app.ui.navigation.Routes.chat("__new__${java.util.UUID.randomUUID()}")
                a == "plan" -> pendingRoute.value = OmegaRoutes.plan()
                a == "voice" -> com.omegabot.voice.ui.OmegaVoiceUi.open()
                a == "displays" -> pendingRoute.value = OmegaRoutes.DISPLAYS
                a.startsWith("live:") -> pendingRoute.value = OmegaRoutes.live(a.removePrefix("live:"))
                else -> pendingRoute.value = OmegaRoutes.HOME
            }
        }
        if (!debug) return
        runCatching {
            if (intent.hasExtra("omega_bar")) OmegaBarPrefs.set(ctx, intent.getIntExtra("omega_bar", 0))
            if (intent.hasExtra("omega_tab")) OmegaShellState.request(intent.getIntExtra("omega_tab", 0))
            intent.getStringExtra("omega_route")?.takeIf { it.isNotBlank() }?.let {
                pendingRoute.value = routeFor(it)
                if (it.lowercase() == "settings" || it == "设置") OmegaShellState.request(3)
            }
            if (intent.getBooleanExtra("omega_chat_menu", false)) openChatMenu.value = true
            if (intent.getBooleanExtra("omega_quick", false)) openQuickPanel.value = true
            if (intent.getBooleanExtra("omega_handoff", false)) com.omegabot.core.OmegaHandoff.demo(ctx)
            if (intent.getBooleanExtra("omega_seed_plans", false)) seedPlans(ctx)
            if (intent.getBooleanExtra("omega_seed_running", false)) seedRunning(ctx)
            if (intent.getBooleanExtra("omega_sidebar", false)) { com.omegabot.core.OmegaEdgeSidebar.setEnabled(ctx, true); com.omegabot.core.OmegaEdgeSidebar.openPanel(ctx) }
            if (intent.getBooleanExtra("omega_sidebar_close", false)) com.omegabot.core.OmegaEdgeSidebar.closePanel()
            if (intent.getBooleanExtra("omega_voice", false)) com.omegabot.voice.ui.OmegaVoiceUi.open()
            if (intent.getBooleanExtra("omega_issue_probe", false)) issueProbe(ctx)
            if (intent.getBooleanExtra("omega_issue_clear", false)) com.omegabot.core.OmegaIssues.clear(ctx, "ci_probe")
        }
    }

    /**
     * Debug-only: a REAL failed background request (GET to a closed local port) reported through
     * the same OmegaIssues path the services use, so CI can see the 首页 notice, its Chinese
     * reason, its buttons and the 活动 row.
     */
    private fun issueProbe(ctx: Context) {
        val app = ctx.applicationContext
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            val url = "http://127.0.0.1:9/v1/models"
            val err = runCatching {
                okhttp3.OkHttpClient.Builder().connectTimeout(3, java.util.concurrent.TimeUnit.SECONDS).build()
                    .newCall(okhttp3.Request.Builder().url(url).build()).execute().use { r -> if (!r.isSuccessful) "HTTP ${r.code}" else null }
            }.fold({ it }, { com.omegabot.core.OmegaErrors.zh(it) }) ?: return@launch
            val I = com.omegabot.core.OmegaIssues
            I.onRetry("ci_probe") { c -> issueProbe(c) }
            I.failure(app, "ci_probe", "CI 探测：后台请求失败", com.omegabot.core.OmegaErrors.zh(err),
                listOf(com.omegabot.core.OmegaIssues.Fix("重试", "retry"), com.omegabot.core.OmegaIssues.Fix("服务商", "open:" + com.openminis.app.ui.navigation.Routes.PROVIDER_LIST)), after = 1)
        }
    }

    /**
     * Debug-only: a RUNNING plan (state only, no executor job) so the plan progress notification
     * (Live Update / ongoing) and the live view can be checked. Its step 2 is running.
     */
    private fun seedRunning(ctx: Context) {
        val app = ctx.applicationContext
        com.omegabot.core.OmegaPlanner.init(app)
        if (com.omegabot.core.OmegaPlanner.plans.value.any { it.note == "ci-running" }) return
        val id = java.util.UUID.randomUUID().toString()
        com.omegabot.core.OmegaPlanner.upsert(app, com.omegabot.core.Plan(id = id, goal = "比较三家外卖的满减", state = com.omegabot.core.PlanState.RUNNING,
            note = "ci-running", steps = listOf(
                com.omegabot.core.PlanStep(title = "打开美团看满减", status = com.omegabot.core.StepStatus.DONE, approved = true, result = "满 40 减 12"),
                com.omegabot.core.PlanStep(title = "打开饿了么看满减", status = com.omegabot.core.StepStatus.RUNNING, approved = true),
                com.omegabot.core.PlanStep(title = "汇总成一张表"),
            )))
    }

    /** Debug-only: real Plan objects through OmegaPlanner.upsert + real session rows in Room. */
    private fun seedPlans(ctx: Context) {
        val app = ctx.applicationContext as? com.openminis.app.MinisApp ?: return
        val dao = app.chatRepositoryOrNull?.dao ?: return
        kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.IO).launch {
            runCatching {
                if (com.omegabot.core.OmegaPlanner.plans.value.any { it.note == "ci-seed" }) return@launch
                val now = System.currentTimeMillis()
                suspend fun step(planId: String, title: String, ok: Boolean, result: String, at: Long): com.omegabot.core.PlanStep {
                    val sid = java.util.UUID.randomUUID().toString()
                    dao.insertSession(com.openminis.app.data.db.ChatSessionEntity(
                        id = sid, title = "计划·$title", modelId = "ci", createdAt = at, updatedAt = at,
                        lastMessage = result, source = "omega_plan:$planId"))
                    return com.omegabot.core.PlanStep(title = title, status = if (ok) com.omegabot.core.StepStatus.DONE else com.omegabot.core.StepStatus.FAILED,
                        approved = true, result = result, sessionId = sid)
                }
                val p1 = java.util.UUID.randomUUID().toString()
                com.omegabot.core.OmegaPlanner.upsert(app, com.omegabot.core.Plan(id = p1, goal = "整理本周的快递和账单", state = com.omegabot.core.PlanState.DONE,
                    createdAt = now - 40 * 60_000, note = "ci-seed", steps = listOf(
                        step(p1, "查看淘宝待收货", true, "3 个包裹在途，周四前送达", now - 38 * 60_000),
                        step(p1, "汇总本月信用卡账单", true, "两张卡合计 4,213.60 元，22 日到期", now - 35 * 60_000),
                        step(p1, "写一条备忘", true, "已写入备忘录「本周待办」", now - 33 * 60_000),
                    )))
                val p2 = java.util.UUID.randomUUID().toString()
                com.omegabot.core.OmegaPlanner.upsert(app, com.omegabot.core.Plan(id = p2, goal = "订周六晚上两人的餐厅", state = com.omegabot.core.PlanState.FAILED,
                    createdAt = now - 3 * 3600_000, note = "ci-seed", steps = listOf(
                        step(p2, "在大众点评搜附近评分 4.5 以上的店", true, "找到 6 家", now - 3 * 3600_000 + 60_000),
                        step(p2, "预订 19:00 两人位", false, "需要登录大众点评，已交给你处理", now - 3 * 3600_000 + 120_000),
                    )))
                repeat(3) { k ->
                    val at = now - (k + 1) * 3600_000L
                    dao.insertSession(com.openminis.app.data.db.ChatSessionEntity(
                        id = java.util.UUID.randomUUID().toString(), title = "每小时检查快递", modelId = "ci",
                        createdAt = at, updatedAt = at, lastMessage = "没有新的物流变化", source = "scheduled"))
                }
            }.onFailure { android.util.Log.w("OmegaDebug", "seedPlans failed", it) }
        }
    }
}

/** Bottom-bar style, user-selectable under 设置 › 外观 › 底栏样式. */
enum class OmegaBarStyle(val label: String, val desc: String) {
    MINIMAL("极简深色", "图标在上、文字在下，未读用红点"),
    CAPSULE("悬浮胶囊", "中间一个大「+」，快速新建"),
    SPLIT("分组胶囊", "左边标签，右边通知和头像"),
    LINE("滑动指示线", "选中项下方一条会滑动的线"),
    EXPAND("渐变展开", "只有图标，「⋯」原地展开更多"),
}

object OmegaBarPrefs {
    private const val P = "omega_ui"
    private const val K = "bar_style"
    /** Default: 悬浮胶囊 — closest to HQ's floating glass tab pill. */
    val DEFAULT = OmegaBarStyle.CAPSULE
    val style = MutableStateFlow(DEFAULT)
    @Volatile private var loaded = false

    fun load(ctx: Context): OmegaBarStyle {
        if (!loaded) {
            loaded = true
            val i = ctx.applicationContext.getSharedPreferences(P, Context.MODE_PRIVATE).getInt(K, DEFAULT.ordinal)
            style.value = OmegaBarStyle.entries.getOrElse(i) { DEFAULT }
        }
        return style.value
    }

    fun set(ctx: Context, i: Int) = set(ctx, OmegaBarStyle.entries.getOrElse(i.coerceIn(0, OmegaBarStyle.entries.lastIndex)) { DEFAULT })

    fun set(ctx: Context, st: OmegaBarStyle) {
        loaded = true
        style.value = st
        ctx.applicationContext.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putInt(K, st.ordinal).apply()
    }
}
