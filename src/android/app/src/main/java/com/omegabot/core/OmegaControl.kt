package com.omegabot.core

import android.content.Context
import com.openminis.app.mibot.settings.Automation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.io.File

/**
 * [omegabot] Global control settings. Defaults follow the user's
 * "系统和全局不要限制": highest tier, 全自动, no caps (caps are optional and
 * default off), payment confirmation ON, other confirmations OFF.
 * Captchas are always handed to the user — never solved.
 */
object OmegaControl {
    const val AUTONOMY_SUGGEST = 0
    const val AUTONOMY_SEMI = 1
    const val AUTONOMY_FULL = 2

    fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("omega_control", Context.MODE_PRIVATE)

    private val _autonomy = MutableStateFlow(AUTONOMY_FULL)
    val autonomyFlow: StateFlow<Int> = _autonomy.asStateFlow()

    fun init(ctx: Context) {
        _autonomy.value = p(ctx).getInt("autonomy", AUTONOMY_FULL)
        // Keep the original automation level in step (全自动 ↔ max).
        if (!Automation.isChosen(ctx)) Automation.set(ctx, _autonomy.value == AUTONOMY_FULL)
    }

    fun autonomy(ctx: Context): Int = p(ctx).getInt("autonomy", AUTONOMY_FULL)
    fun setAutonomy(ctx: Context, level: Int) {
        p(ctx).edit().putInt("autonomy", level).apply()
        _autonomy.value = level
        runCatching { Automation.set(ctx, level == AUTONOMY_FULL) }
    }

    fun confirmPayments(ctx: Context) = p(ctx).getBoolean("confirm_pay", true)
    fun confirmMessages(ctx: Context) = p(ctx).getBoolean("confirm_msg", false)
    fun confirmOther(ctx: Context) = p(ctx).getBoolean("confirm_other", false)
    fun setFlag(ctx: Context, key: String, v: Boolean) = p(ctx).edit().putBoolean(key, v).apply()
    fun flag(ctx: Context, key: String, def: Boolean) = p(ctx).getBoolean(key, def)

    /** Optional caps, 0 = unlimited (default). */
    fun cap(ctx: Context, key: String): Int = p(ctx).getInt("cap_$key", 0)
    fun setCap(ctx: Context, key: String, v: Int) = p(ctx).edit().putInt("cap_$key", v.coerceAtLeast(0)).apply()

    fun proactiveModel(ctx: Context): String? = p(ctx).getString("proactive_model", null)
    fun setProactiveModel(ctx: Context, id: String?) = p(ctx).edit().putString("proactive_model", id).apply()

    /** [omega 1.0.4] The planner's own model (计划 drafting / replanning); null = same as the proactive engine. */
    fun plannerModel(ctx: Context): String? = p(ctx).getString("planner_model", null)
    fun setPlannerModel(ctx: Context, id: String?) = p(ctx).edit().putString("planner_model", id).apply()

    /** [omega 1.0.4] Models pinned on the 网关 page. */
    fun pinnedModels(ctx: Context): Set<String> = p(ctx).getStringSet("pinned_models", emptySet()).orEmpty()
    fun setPinned(ctx: Context, id: String, pinned: Boolean) {
        val cur = pinnedModels(ctx).toMutableSet(); if (pinned) cur += id else cur -= id
        p(ctx).edit().putStringSet("pinned_models", cur).apply()
    }

    // ── global emergency stop ──
    private val _stopped = MutableStateFlow(false)
    val stopped: StateFlow<Boolean> = _stopped.asStateFlow()

    /** One tap: cancel every queued/running Omega task and pause the proactive loop. */
    fun emergencyStop(ctx: Context) {
        _stopped.value = true
        runCatching {
            val q = com.openminis.app.mibot.queue.TaskRunQueue.get(ctx)
            q.queue().forEach { q.cancel(it.id) }
            q.current()?.let { q.cancel(it.id) }
        }
        OmegaPlanner.cancelAll()
        ProactiveEngine.pause(ctx, reason = "紧急停止")
    }

    fun resume(ctx: Context) { _stopped.value = false; ProactiveEngine.resume(ctx) }
}

/** 审美与表达 (TASTE.md): shipped in assets, user-editable copy in filesDir. */
object OmegaTaste {
    private const val ASSET = "omega/TASTE.md"
    private fun file(ctx: Context) = File(ctx.filesDir, "omega/TASTE.md")

    fun default(ctx: Context): String = runCatching { ctx.assets.open(ASSET).bufferedReader().use { it.readText() } }.getOrDefault("")
    fun load(ctx: Context): String = runCatching { file(ctx).takeIf { it.exists() }?.readText() }.getOrNull() ?: default(ctx)
    fun save(ctx: Context, text: String) { file(ctx).parentFile?.mkdirs(); file(ctx).writeText(text) }
    fun reset(ctx: Context) { file(ctx).delete() }
    fun enabled(ctx: Context) = OmegaControl.p(ctx).getBoolean("taste_on", true)

    /** System-prompt block (stored separately from SOUL, so the 1600-char SOUL cap does not apply). */
    fun promptBlock(ctx: Context): String {
        if (!enabled(ctx)) return ""
        val t = load(ctx).trim()
        if (t.isEmpty()) return ""
        return "\n\nTaste & expression guide (Omega 审美与表达 — follow it for voice, for any UI/cards/summaries you generate, and for when to proactively interrupt; the user's latest message wins on conflict; the 对照示例 are few-shot examples of good vs bad):\n$t\n"
    }

    /** Only the 说话 + 主动 sections (+ examples) for the proactive engine / planner. */
    fun voiceAndProactive(ctx: Context): String {
        val t = load(ctx)
        val keep = listOf("说话", "主动", "对照", "示例")
        val parts = t.split(Regex("(?m)^## ")).filter { sec -> keep.any { sec.startsWith(it) || sec.lineSequence().firstOrNull()?.contains(it) == true } }
        return if (parts.isEmpty()) t.take(1800) else parts.joinToString("\n## ", prefix = "## ")
    }
}
