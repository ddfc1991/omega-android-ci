package com.omegabot.core

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * [omegabot 1.0.3] One timeline of everything Omega did, and why.
 *
 * Writers: the a11y offload handler (each phone action), the planner (step
 * start / done / fail), the proactive engine (each decision), the router (each
 * model choice / fallback), the handoff flow (verification pauses). The 活动
 * page and the live task view read [events]; [lastAction] drives the tap
 * highlight drawn on live thumbnails.
 */
object OmegaActivity {
    enum class Source(val label: String) { AGENT("Agent"), PLAN("计划"), PROACTIVE("主动"), ROUTER("路由"), HANDOFF("交接"), SYSTEM("系统") }

    data class Event(
        val at: Long,
        val source: Source,
        val title: String,
        val why: String = "",
        val sessionId: String? = null,
        val planId: String? = null,
        val display: Int? = null,
        val ok: Boolean = true,
    )

    /** The last on-screen action, for the overlay highlight on thumbnails. */
    data class Action(
        val at: Long,
        val kind: String,          // tap | input | scroll | gesture | open | key
        val label: String,         // 中文描述
        val x: Int? = null,
        val y: Int? = null,
        val display: Int = 0,
        val screenW: Int = 0,
        val screenH: Int = 0,
    )

    private const val CAP = 400
    private val _events = MutableStateFlow<List<Event>>(emptyList())
    val events: StateFlow<List<Event>> = _events.asStateFlow()
    private val _last = MutableStateFlow<Action?>(null)
    val lastAction: StateFlow<Action?> = _last.asStateFlow()
    @Volatile private var app: Context? = null
    @Volatile private var loaded = false

    fun init(ctx: Context) {
        app = ctx.applicationContext
        if (loaded) return
        loaded = true
        _events.value = runCatching { decode(prefs(ctx).getString("events", null)) }.getOrDefault(emptyList())
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("omega_activity", Context.MODE_PRIVATE)

    fun log(source: Source, title: String, why: String = "", sessionId: String? = null, planId: String? = null, display: Int? = null, ok: Boolean = true) {
        // [omega 1.0.5] Failure rows are always Chinese with a concrete reason: English exception
        // text is translated (OmegaErrors), and a bare「错误」never stands in for the reason.
        val looksLikeError = Regex("Failed|Exception|Error|refused|timed? ?out|HTTP \\d", RegexOption.IGNORE_CASE).containsMatchIn(title) && !Regex("[\\u4e00-\\u9fff]").containsMatchIn(title)
        val t2 = if (!ok && looksLikeError) OmegaErrors.zh(title) else title
        val w2 = when {
            ok -> why
            // Never a bare「失败」: the error text in the title, or say plainly that no cause was given.
            why.isBlank() || why == "错误" || why == "失败" -> if (looksLikeError) OmegaErrors.zh(title) else OmegaErrors.zh("")
            else -> OmegaErrors.zh(why)
        }
        val e = Event(System.currentTimeMillis(), source, t2.take(160), w2.take(200), sessionId, planId, display, ok)
        val prev = _events.value
        // Collapse an identical consecutive entry into the existing one (keeps the list readable).
        val head = prev.firstOrNull()
        _events.value = if (head != null && head.title == e.title && head.source == e.source && e.at - head.at < 15_000) {
            listOf(e) + prev.drop(1)
        } else (listOf(e) + prev).take(CAP)
        persist()
    }

    fun action(a: Action) {
        _last.value = a
        log(Source.AGENT, a.label, why = "第 ${a.display} 块屏".takeIf { a.display > 0 } ?: "主屏", display = a.display)
    }

    fun clear() { _events.value = emptyList(); persist() }
    fun restore(list: List<Event>) { _events.value = list; persist() }

    private var pendingSave = false
    private fun persist() {
        val c = app ?: return
        if (pendingSave) return
        pendingSave = true
        android.os.Handler(android.os.Looper.getMainLooper()).postDelayed({
            pendingSave = false
            runCatching { prefs(c).edit().putString("events", encode(_events.value)).apply() }
        }, 1500)
    }

    private fun encode(list: List<Event>) = JSONArray().apply {
        list.forEach {
            put(JSONObject().put("at", it.at).put("s", it.source.name).put("t", it.title).put("w", it.why)
                .put("sid", it.sessionId).put("pid", it.planId).put("d", it.display ?: -1).put("ok", it.ok))
        }
    }.toString()

    private fun decode(s: String?): List<Event> {
        if (s.isNullOrBlank()) return emptyList()
        val a = JSONArray(s)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Event(
                o.optLong("at"), runCatching { Source.valueOf(o.optString("s")) }.getOrDefault(Source.SYSTEM), o.optString("t"), o.optString("w"),
                o.optString("sid").takeIf { it.isNotEmpty() && it != "null" }, o.optString("pid").takeIf { it.isNotEmpty() && it != "null" },
                o.optInt("d", -1).takeIf { it >= 0 }, o.optBoolean("ok", true),
            )
        }
    }

    /** Chinese label for an a11y offload sub-command (used by the handler and the FGS notification). */
    fun describeA11y(sub: String, verb: String?, target: String?): String = when (sub) {
        "tap" -> when (verb) {
            "text", "by-text" -> "点击「${target.orEmpty().take(16)}」"
            "id", "by-id" -> "点击控件 ${target.orEmpty().substringAfterLast('/').take(20)}"
            "xy", "at" -> "点击坐标 (${target.orEmpty()})"
            else -> "点击"
        }
        "input" -> if (verb == "clear") "清空输入框" else "输入文字"
        "scroll" -> when (verb) {
            "up", "backward" -> "向上滚动"; "down", "forward" -> "向下滚动"
            "to-text" -> "滚动到「${target.orEmpty().take(12)}」"; else -> "滚动"
        }
        "gesture" -> "手势${verb?.let { " $it" }.orEmpty()}"
        "ui" -> when (verb) { "screenshot" -> "截屏查看"; "find" -> "查找「${target.orEmpty().take(12)}」"; else -> "读取界面" }
        "wait" -> "等待界面变化"
        "dialog" -> "处理弹窗"
        else -> "操作手机"
    }
}

/**
 * [omegabot 1.0.3] The one explicit state line Omega shows everywhere (no silent states).
 */
object OmegaState {
    fun label(ctx: Context): Pair<String, Int> {
        // 0 = idle (grey), 1 = working (accent), 2 = waiting on user (amber), 3 = stopped/error (red)
        if (OmegaControl.stopped.value) return "已紧急停止" to 3
        OmegaHandoff.pending.value?.let { return "等待你验证 · ${it.kind.label}" to 2 }
        val plans = OmegaPlanner.plans.value
        if (plans.any { p -> p.state == PlanState.RUNNING && p.steps.any { it.status == StepStatus.WAITING } }) return "等待你确认计划步骤" to 2
        val vault = runCatching { com.openminis.app.mibot.vault.VaultConfirmBus.pending.value }.getOrNull()
        if (vault != null) return "等待你确认：${vault.title.take(14)}" to 2
        val processing = runCatching { com.openminis.app.service.SessionActivityTracker.processingSessions.value }.getOrDefault(emptySet())
        val running = plans.firstOrNull { it.state == PlanState.RUNNING }
        val step = running?.steps?.firstOrNull { it.status == StepStatus.RUNNING }
        if (step != null) return "执行中 · ${step.title.take(18)}" to 1
        if (processing.isNotEmpty()) {
            val tool = runCatching { com.openminis.app.service.SessionActivityTracker.currentToolStatus.value }.getOrDefault("")
            return (if (tool.isBlank()) "思考中" else "执行中 · ${tool.take(20)}") to 1
        }
        if (!online(ctx)) return "等待网络" to 2
        return "空闲 · 随时待命" to 0
    }

    fun online(ctx: Context): Boolean = runCatching {
        val cm = ctx.getSystemService(android.net.ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork)
        caps?.hasCapability(android.net.NetworkCapabilities.NET_CAPABILITY_INTERNET) == true
    }.getOrDefault(true)
}
