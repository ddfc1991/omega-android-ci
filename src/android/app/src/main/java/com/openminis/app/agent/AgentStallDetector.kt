package com.openminis.app.agent

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import kotlin.math.roundToLong

/**
 * [omegabot 1.0.2] Stall / loop breaker for one agent run.
 *
 * Why this exists next to [ToolLoopDetector]: that detector only ever *warns*
 * for ordinary tools (critical only for poll tools or after 30 identical
 * args+results in its 30-call window) and matches exact hashes. A phone /
 * browser run that retries "Try navigating to article again" gets slightly
 * different arguments (coordinates, a url fragment) and a result with a fresh
 * timestamp each time, so no hash ever repeats and the warnings a weak model
 * ignores are all it gets: the user saw 68 identical cards and burnt tokens.
 *
 * There is still no step limit. This only reacts to *no progress*:
 *  - the same action = same tool and near-identical arguments (numbers
 *    bucketed, digits and case folded, `tool_title` ignored) or the same
 *    normalized `tool_title`;
 *  - no state change = the normalized result (digits / timestamps folded) is
 *    the same as last time, or both calls failed.
 * [repeatThreshold] such calls in a row → [Verdict.REPLAN] the first time
 * (the caller tells the model to change approach), [Verdict.STOP] if it stalls
 * again in the same run. The same action [hardRepeatThreshold] times in a row
 * counts as a stall even when the result text keeps changing (a screenshot or
 * page dump that differs only in noise).
 *
 * Not thread-safe: the agent loop calls it once per finished tool, in
 * tool_use order, from one coroutine.
 */
class AgentStallDetector(
    private val repeatThreshold: Int = 3,
    private val hardRepeatThreshold: Int = 8,
    /** Distinct, progressing calls after which an earlier re-plan is forgiven. */
    private val forgiveAfter: Int = 8,
) {
    enum class Verdict { NONE, REPLAN, STOP }

    data class Outcome(
        val verdict: Verdict,
        val toolName: String = "",
        val title: String = "",
        val repeats: Int = 0,
        val lastResult: String = "",
    )

    private data class Obs(val name: String, val args: String, val title: String, val result: String, val failed: Boolean)

    private var last: Obs? = null
    private var stallRun = 0
    private var actionRun = 0
    private var progressRun = 0
    var replans = 0
        private set

    fun reset() {
        last = null; stallRun = 0; actionRun = 0; progressRun = 0; replans = 0
    }

    fun observe(toolName: String, args: JSONObject?, title: String?, result: String, failed: Boolean): Outcome {
        val o = Obs(
            name = toolName,
            args = sha(stable(args?.let { stripCosmetic(it) })),
            title = normTitle(title ?: args?.optString("tool_title").orEmpty()),
            result = sha(normResult(result)),
            failed = failed,
        )
        val prev = last
        last = o
        val sameAction = prev != null && prev.name == o.name &&
            (prev.args == o.args || (o.title.isNotEmpty() && prev.title == o.title))
        if (!sameAction) {
            stallRun = 1; actionRun = 1
            progressRun++
            if (progressRun >= forgiveAfter) replans = 0
            return Outcome(Verdict.NONE)
        }
        progressRun = 0
        actionRun++
        val noChange = prev!!.result == o.result || (prev.failed && o.failed)
        stallRun = if (noChange) stallRun + 1 else 1
        if (stallRun < repeatThreshold && actionRun < hardRepeatThreshold) return Outcome(Verdict.NONE)
        val n = maxOf(stallRun, actionRun)
        val shown = (title ?: args?.optString("tool_title")).orEmpty().ifBlank { toolName }
        // Start counting afresh: after a re-plan the next stall must be earned again.
        stallRun = 0; actionRun = 0; last = null
        return if (replans == 0) {
            replans++
            Outcome(Verdict.REPLAN, toolName, shown, n, result)
        } else {
            Outcome(Verdict.STOP, toolName, shown, n, result)
        }
    }

    companion object {
        private val COSMETIC = setOf("tool_title", "reason", "thought", "explanation", "description")
        private val RETRY_WORDS = Regex("\\b(again|retry|retrying|once more|one more time|re-?try)\\b|再次|重新|再试|重试|再")

        fun replanReminder(o: Outcome): String =
            "<system-reminder>[停滞检测 / stall detected] The last ${o.repeats} calls of `${o.toolName}` " +
                "(\"${o.title.take(80)}\") were essentially the same action and the screen/result did not change. " +
                "Do NOT repeat it. Re-plan now with a clearly different approach (another entry point, search, " +
                "a different app or URL, scrolling, or going back). If no different approach exists, stop calling tools " +
                "and tell the user in Chinese exactly what you are stuck on.</system-reminder>"

        /** What the user reads when the run is stopped: plain Chinese, the action, the reason, what they can do. */
        fun stopMessage(o: Outcome): String {
            val snippet = o.lastResult.lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }
                ?.take(120).orEmpty()
            return buildString {
                append("我先停下了：「").append(o.title.take(60)).append("」连续 ").append(o.repeats)
                append(" 次都没有进展（屏幕和结果没有变化），换了一次思路后又卡在同一步，再试下去只会白白消耗 token。")
                if (snippet.isNotEmpty()) append("\n最后一次的结果：").append(snippet)
                append("\n你可以换个说法告诉我目标，或者手动帮我过了这一步，再让我继续。")
            }
        }

        internal fun normTitle(t: String): String =
            t.lowercase().replace(RETRY_WORDS, " ").replace(Regex("[0-9#]+"), " ")
                .replace(Regex("[\\p{Punct}\\s]+"), " ").trim()

        internal fun normResult(r: String): String =
            r.take(4000).lowercase()
                .replace(Regex("\\d+"), "#")
                .replace(Regex("\\s+"), " ")
                .trim()

        private fun stripCosmetic(o: JSONObject): JSONObject {
            val c = JSONObject()
            val keys = o.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                if (k !in COSMETIC) c.put(k, o.opt(k))
            }
            return c
        }

        /** Sorted-key JSON with numbers bucketed to 48 px and digits folded in strings. */
        internal fun stable(v: Any?): String = buildString { app(v) }

        private fun StringBuilder.app(v: Any?) {
            when (v) {
                null, JSONObject.NULL -> append("null")
                is JSONObject -> {
                    append('{')
                    v.keys().asSequence().toList().sorted().forEachIndexed { i, k ->
                        if (i > 0) append(','); append(k).append(':'); app(v.opt(k))
                    }
                    append('}')
                }
                is JSONArray -> {
                    append('[')
                    for (i in 0 until v.length()) { if (i > 0) append(','); app(v.opt(i)) }
                    append(']')
                }
                is Number -> append((v.toDouble() / 48.0).roundToLong())
                is Boolean -> append(v)
                else -> append(v.toString().lowercase().replace(Regex("\\d+"), "#").replace(Regex("\\s+"), " ").trim())
            }
        }

        private fun sha(s: String): String =
            MessageDigest.getInstance("SHA-256").digest(s.toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it) }
    }
}
