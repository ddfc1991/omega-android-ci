package com.omegabot.core

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.FallbackStrategy
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.model.ModelGroup
import com.openminis.app.data.model.RoutingStrategy
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.mibot.gateway.GatewayHealth
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * [omegabot 1.0.3] Smart model routing on top of what mibot already had.
 *
 * Existing (kept): model groups with fallback / load-balance strategy, the
 * group fallback chain inside the agent loop (next member on error), and
 * GatewayHealth (per-account cooldown after 429 / network errors, dead on
 * 401/403, latency from probes). Group fallback already skips accounts that
 * GatewayHealth marks unusable.
 *
 * New here: an 「Omega 自动」 group whose member order is the editable fallback
 * order, plus a per-request classifier (vision / long context / quick / strong /
 * chat) that picks the starting member for each send. A model the user picks by
 * hand is pinned: auto routing stops for that chat until they pick 自动 again.
 * Every decision is recorded with its reason for the UI and the 活动 timeline.
 */
object OmegaRouter {
    const val AUTO_GROUP_ID = "omega-auto"
    const val AUTO_GROUP_NAME = "Omega 自动"

    enum class TaskType(val label: String, val hint: String) {
        VISION("看图 / 看屏幕", "带图片或要理解屏幕 → 能看图的模型"),
        LONG("长上下文", "对话很长或贴了大段内容 → 上下文最大的模型"),
        STRONG("复杂规划 / 编程", "写代码、做计划、排查问题 → 最强的模型"),
        QUICK("快速 / 分类", "主动引擎的判断、短问题 → 便宜又快的模型"),
        CHAT("日常对话", "其他情况 → 质量相近时选更便宜的"),
    }

    data class Decision(
        val at: Long,
        val sessionId: String,
        val userText: String,
        val type: TaskType,
        val entryId: String,
        val model: String,
        val reason: String,
        var fellBackTo: String? = null,
        var latencyMs: Long? = null,
    )

    private val _decisions = MutableStateFlow<List<Decision>>(emptyList())
    val decisions: StateFlow<List<Decision>> = _decisions.asStateFlow()
    @Volatile private var loaded = false

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("omega_router", Context.MODE_PRIVATE)
    private fun repo(ctx: Context): ProviderRepository? = (ctx.applicationContext as? MinisApp)?.providerRepositoryOrNull

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        _decisions.value = runCatching { decode(p(ctx).getString("decisions", null)) }.getOrDefault(emptyList())
    }

    // ───────── settings ─────────

    /** Per task type: a pinned entry id, or null = choose automatically. */
    fun ruleEntry(ctx: Context, t: TaskType): String? = p(ctx).getString("rule_${t.name}", null)?.takeIf { it.isNotEmpty() }
    fun setRuleEntry(ctx: Context, t: TaskType, entryId: String?) { p(ctx).edit().putString("rule_${t.name}", entryId.orEmpty()).apply() }
    fun longThreshold(ctx: Context): Int = p(ctx).getInt("long_tokens", 48_000)
    fun setLongThreshold(ctx: Context, v: Int) = p(ctx).edit().putInt("long_tokens", v.coerceIn(8_000, 400_000)).apply()
    fun preferCheap(ctx: Context): Boolean = p(ctx).getBoolean("prefer_cheap", true)
    fun setPreferCheap(ctx: Context, v: Boolean) = p(ctx).edit().putBoolean("prefer_cheap", v).apply()

    // ───────── the auto group ─────────

    private fun textCapable(e: ModelEntry): Boolean {
        val out = e.model.outputModalities?.map { it.lowercase() }
        return out == null || out.isEmpty() || "text" in out
    }

    fun autoGroup(ctx: Context): ModelGroup? = repo(ctx)?.group(AUTO_GROUP_ID)

    /** Create the 「Omega 自动」 group on first use; add newly configured models at the end. */
    fun ensureAutoGroup(ctx: Context): ModelGroup? {
        val r = repo(ctx) ?: return null
        val entries = runCatching { r.allVisibleEntries() }.getOrDefault(emptyList()).filter(::textCapable)
        if (entries.isEmpty()) return null
        val excluded = p(ctx).getStringSet("excluded", emptySet()).orEmpty()
        val existing = r.group(AUTO_GROUP_ID)
        if (existing == null) {
            val ordered = entries.sortedByDescending { strength(it) }.map { it.id }.filterNot { it in excluded }
            runCatching {
                r.addGroup(ModelGroup(id = AUTO_GROUP_ID, name = AUTO_GROUP_NAME, memberEntryIds = ordered.toMutableList(),
                    strategy = RoutingStrategy.fallback, fallbackStrategy = FallbackStrategy.always))
            }
            return r.group(AUTO_GROUP_ID)
        }
        val missing = entries.map { it.id }.filter { it !in existing.memberEntryIds && it !in excluded }
        if (missing.isNotEmpty()) {
            val g = existing.copy(memberEntryIds = (existing.memberEntryIds + missing).toMutableList())
            runCatching { r.updateGroup(g) }
        }
        return r.group(AUTO_GROUP_ID)
    }

    /** Fallback order editing (the 路由 page). */
    fun move(ctx: Context, entryId: String, delta: Int) {
        val r = repo(ctx) ?: return
        val g = r.group(AUTO_GROUP_ID) ?: return
        val list = g.memberEntryIds.toMutableList()
        val i = list.indexOf(entryId); if (i < 0) return
        val j = (i + delta).coerceIn(0, list.lastIndex)
        list.removeAt(i); list.add(j, entryId)
        runCatching { r.updateGroup(g.copy(memberEntryIds = list)) }
    }

    fun setIncluded(ctx: Context, entryId: String, included: Boolean) {
        val r = repo(ctx) ?: return
        val g = r.group(AUTO_GROUP_ID) ?: return
        val ex = p(ctx).getStringSet("excluded", emptySet()).orEmpty().toMutableSet()
        val list = g.memberEntryIds.toMutableList()
        if (included) { ex.remove(entryId); if (entryId !in list) list.add(entryId) } else { ex.add(entryId); list.remove(entryId) }
        p(ctx).edit().putStringSet("excluded", ex).apply()
        runCatching { r.updateGroup(g.copy(memberEntryIds = list)) }
    }

    fun members(ctx: Context): List<ModelEntry> {
        val r = repo(ctx) ?: return emptyList()
        val g = r.group(AUTO_GROUP_ID) ?: return emptyList()
        val all = runCatching { r.allVisibleEntries() }.getOrDefault(emptyList()).associateBy { it.id }
        return g.memberEntryIds.mapNotNull { all[it] }
    }

    fun allTextEntries(ctx: Context): List<ModelEntry> = repo(ctx)?.let { r -> runCatching { r.allVisibleEntries() }.getOrDefault(emptyList()).filter(::textCapable) }.orEmpty()

    // ───────── capability heuristics ─────────

    fun vision(e: ModelEntry): Boolean {
        val inm = e.model.inputModalities?.map { it.lowercase() }
        if (inm != null && inm.isNotEmpty()) return "image" in inm
        val id = e.model.id.lowercase()
        return listOf("vision", "-vl", "vl-", "gpt-4o", "gpt-4.1", "gpt-5", "claude", "gemini", "qwen-vl", "glm-4v", "glm-4.5v", "kimi-vl", "pixtral", "llava", "omni").any { it in id }
    }

    private val strongRx = Regex("(opus|gpt-5(?!.*(mini|nano))|o3|o4(?!-mini)|sonnet|gemini-[0-9.]+-pro|deepseek-(r1|reasoner|v3\\.[1-9]|v4)|kimi-k2|qwen3-(max|coder|235b)|glm-4\\.[5-9]|grok-[3-9])", RegexOption.IGNORE_CASE)
    private val cheapRx = Regex("(mini|nano|flash|lite|haiku|small|turbo|air|8b|7b|3b|1\\.5b|free)", RegexOption.IGNORE_CASE)

    fun strength(e: ModelEntry): Int {
        val id = e.model.id + " " + e.model.displayName
        var s = 50
        if (strongRx.containsMatchIn(id)) s += 30
        if (cheapRx.containsMatchIn(id)) s -= 20
        if (e.model.supportsReasoning == true) s += 8
        s += ((e.model.contextWindow ?: 32_000) / 64_000).coerceAtMost(8)
        return s
    }

    fun cheap(e: ModelEntry): Int = if (cheapRx.containsMatchIn(e.model.id + " " + e.model.displayName)) 2 else if (strongRx.containsMatchIn(e.model.id)) 0 else 1

    fun healthy(e: ModelEntry): Boolean = runCatching { GatewayHealth.isEntryUsable(e.providerInstanceId, e.model.id) }.getOrDefault(true)

    // ───────── classify + pick ─────────

    private val strongWords = Regex("(代码|编程|写个|脚本|函数|报错|bug|debug|重构|算法|架构|规划|计划|方案|分析|推理|证明|implement|refactor|code|plan|sql|正则|编译)", RegexOption.IGNORE_CASE)
    private val visionWords = Regex("(截图|屏幕|图片|照片|看看这|这张图|识别图|看图|screenshot|image)", RegexOption.IGNORE_CASE)

    fun classify(ctx: Context, text: String, hasImage: Boolean, contextTokens: Int): Pair<TaskType, String> = when {
        hasImage -> TaskType.VISION to "带了图片"
        visionWords.containsMatchIn(text) -> TaskType.VISION to "提到了截图/屏幕"
        contextTokens >= longThreshold(ctx) -> TaskType.LONG to "上下文约 ${contextTokens / 1000}k token"
        text.length > 12_000 -> TaskType.LONG to "这条消息很长（${text.length} 字）"
        strongWords.containsMatchIn(text) -> TaskType.STRONG to "像是编程/规划类任务"
        text.length < 24 -> TaskType.QUICK to "短问题"
        else -> TaskType.CHAT to "日常对话"
    }

    /** Pick the starting member for [type]. Unhealthy members (cooldown / dead key) are skipped. */
    fun pick(ctx: Context, type: TaskType): Pair<ModelEntry, String>? {
        val members = members(ctx).ifEmpty { ensureAutoGroup(ctx); members(ctx) }
        if (members.isEmpty()) return null
        val healthyMembers = members.filter(::healthy).ifEmpty { members }
        ruleEntry(ctx, type)?.let { pinned -> healthyMembers.firstOrNull { it.id == pinned }?.let { return it to "规则指定" } }
        val order = members.withIndex().associate { it.value.id to it.index }
        val cheapFirst = preferCheap(ctx)
        val chosen = when (type) {
            TaskType.VISION -> healthyMembers.filter(::vision).maxWithOrNull(compareBy<ModelEntry>({ strength(it) }, { -order[it.id]!! }))?.let { it to "能看图" }
            TaskType.LONG -> healthyMembers.maxWithOrNull(compareBy<ModelEntry>({ it.model.contextWindow ?: 0 }, { -order[it.id]!! }))?.let { it to "上下文 ${(it.model.contextWindow ?: 0) / 1000}k 最大" }
            TaskType.STRONG -> healthyMembers.maxWithOrNull(compareBy<ModelEntry>({ strength(it) }, { -order[it.id]!! }))?.let { it to "能力最强" }
            TaskType.QUICK -> healthyMembers.maxWithOrNull(compareBy<ModelEntry>({ cheap(it) }, { -order[it.id]!! }))?.let { it to "便宜又快" }
            TaskType.CHAT -> {
                val top = healthyMembers.maxOf { strength(it) }
                val tier = healthyMembers.filter { strength(it) >= top - 10 }
                (if (cheapFirst) tier.maxWithOrNull(compareBy<ModelEntry>({ cheap(it) }, { -order[it.id]!! })) else tier.minByOrNull { order[it.id]!! })
                    ?.let { it to if (cheapFirst && tier.size > 1) "质量相近，选更便宜的" else "回退顺序第一" }
            }
        }
        return chosen ?: (healthyMembers.first() to "回退顺序第一")
    }

    fun record(ctx: Context, d: Decision) {
        _decisions.value = (listOf(d) + _decisions.value).take(120)
        save(ctx)
        OmegaActivity.log(OmegaActivity.Source.ROUTER, "由 ${d.model} 回答", why = "${d.type.label}：${d.reason}", sessionId = d.sessionId)
    }

    fun noteFallback(ctx: Context, sessionId: String, toModel: String, reason: String = "") {
        val d = _decisions.value.firstOrNull { it.sessionId == sessionId } ?: return
        d.fellBackTo = toModel
        _decisions.value = _decisions.value.toList()
        save(ctx)
        OmegaActivity.log(OmegaActivity.Source.ROUTER, "${d.model} 出错，已切到 $toModel", why = if (reason.isBlank()) "自动回退（模型没有返回具体错误）" else "自动回退：" + OmegaErrors.zh(reason), sessionId = sessionId, ok = false)
    }

    fun noteLatency(ctx: Context, sessionId: String, ms: Long) {
        val d = _decisions.value.firstOrNull { it.sessionId == sessionId && it.latencyMs == null } ?: return
        d.latencyMs = ms
        save(ctx)
    }

    /** Decision for the assistant reply that answered [userText] in [sessionId], if it was routed. */
    fun decisionFor(sessionId: String, userText: String): Decision? =
        _decisions.value.firstOrNull { it.sessionId == sessionId && it.userText == userText.take(200) }

    /** Endpoint for the proactive engine: cheapest healthy OpenAI-compatible model when auto routing has members. */
    fun quickEntry(ctx: Context): ModelEntry? = runCatching { pick(ctx, TaskType.QUICK)?.first }.getOrNull()

    private fun save(ctx: Context) = runCatching { p(ctx).edit().putString("decisions", encode(_decisions.value)).apply() }

    private fun encode(l: List<Decision>) = JSONArray().apply {
        l.forEach { put(JSONObject().put("at", it.at).put("sid", it.sessionId).put("u", it.userText).put("t", it.type.name).put("e", it.entryId).put("m", it.model).put("r", it.reason).put("fb", it.fellBackTo).put("lat", it.latencyMs)) }
    }.toString()

    private fun decode(s: String?): List<Decision> {
        if (s.isNullOrBlank()) return emptyList()
        val a = JSONArray(s)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            Decision(o.optLong("at"), o.optString("sid"), o.optString("u"), runCatching { TaskType.valueOf(o.optString("t")) }.getOrDefault(TaskType.CHAT),
                o.optString("e"), o.optString("m"), o.optString("r"), o.optString("fb").takeIf { it.isNotEmpty() && it != "null" },
                o.optLong("lat", -1).takeIf { it >= 0 })
        }
    }
}
