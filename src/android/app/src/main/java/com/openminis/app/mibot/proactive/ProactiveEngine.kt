package com.openminis.app.mibot.proactive

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.db.ChatSessionEntity
import com.openminis.app.logging.AppLogger
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.time.LocalDate
import java.time.LocalTime

/**
 * [fork/proactive-engine] The "comes to you" layer.
 *
 * Three ideas, deliberately small:
 *
 *  1. ONE home for proactive speech: a fixed session [ASSISTANT_SESSION_ID]
 *     ("Mibot 助手"). Everything Mibot says unprompted lands there as an
 *     ordinary assistant message — the user replies in place and it becomes a
 *     normal chat. No separate notification centre to build or maintain.
 *
 *  2. The BRAIN is the model itself, not heuristics. A built-in interval
 *     task ([REFLECT_TASK_ID]) fires every [DEFAULT_INTERVAL_SEC]; the
 *     reflection runs in a HIDDEN child session with full tools (memory,
 *     calendar, battery) and answers with a single JSON line. Only
 *     {"speak":true} reaches the user. The user sees/tunes the cadence in the
 *     ordinary scheduled-tasks UI — disable it there and this layer is off.
 *
 *  3. Hard budget even at max proactivity: quiet hours 00:00-07:00, at most
 *     [DAILY_BUDGET] deliveries a day, and an identical text is never
 *     delivered twice within 24h. The caps live here (not in the prompt)
 *     because prompts drift; counters do not.
 */
object ProactiveEngine {

    const val ASSISTANT_SESSION_ID = "mibot-assistant"
    const val REFLECT_TASK_ID = "mibot-proactive-reflect"

    private const val TAG = "ProactiveEngine"
    private const val PREFS = "mibot_proactive"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_INTERVAL = "interval_sec"
    private const val KEY_LAST_REFLECT = "last_reflect_at"
    private const val KEY_DAY = "day_key"
    private const val KEY_DELIVERED = "delivered_today"
    private const val KEY_HASHES = "delivered_hashes"

    private const val DEFAULT_INTERVAL_SEC = 2L * 3600L
    private const val QUIET_START_HOUR = 0
    private const val QUIET_END_HOUR = 7
    private const val DAILY_BUDGET = 8
    private const val DEDUPE_WINDOW_MS = 24L * 3600_000L
    private const val REFLECT_TIMEOUT_MS = 240_000L

    /** The single instruction the interval task runs. Keep it single-purpose. */
    const val REFLECT_PROMPT = """[mibot-proactive-reflect] 这是一次定时主动反思，不是用户消息。安静完成，不要向用户汇报过程。

可以调用工具：memory_get 查近期记忆与待办；shell_execute 跑 `android-calendar list` 看今明日程、`android-device battery` 看电量。

按优先级检查：
1. 用户最近明确交代过、到现在还没完成的事
2. 已完成的后台任务里，用户还不知道的重要结果
3. 24 小时内临近的日程、或值得主动提醒的环境信号
4. 记忆里反复出现、用户可能想固化的需求
5. 没什么值得说的——这是常态，不要硬找

然后只输出一行 JSON，前后不要有任何其他文字：
{"speak":true,"priority":2,"text":"主动对用户说的话，简短、可行动，像助手主动开口，不超过120字"}
或
{"speak":false,"priority":0,"text":""}

规则：宁缺毋滥；不寒暄、不复述过程；不说「检查完毕」这类话；发现值得长期记住的事项用 memory_write 记下，但说与不说仍按上面的 JSON 决定。"""

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    // ── settings ────────────────────────────────────────────────────────────

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, true)

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, on).apply()
    }

    fun intervalSec(ctx: Context): Long =
        prefs(ctx).getLong(KEY_INTERVAL, DEFAULT_INTERVAL_SEC).coerceAtLeast(600L)

    // ── bootstrap ───────────────────────────────────────────────────────────

    /**
     * Called from MinisApp.onCreate. Idempotent and cheap: the session and the
     * interval task are created once, then every launch is a no-op. The very
     * first install additionally runs ONE reflection a few minutes in, so the
     * feature is observable immediately instead of after a full interval.
     */
    fun bootstrap(app: MinisApp) {
        scope.launch {
            runCatching {
                if (!isEnabled(app)) return@runCatching
                ensureAssistantSession(app)
                ensureReflectTask(app)
                if (prefs(app).getLong(KEY_LAST_REFLECT, 0L) == 0L) {
                    delay(180_000L)
                    runReflection(app)
                }
            }.onFailure { AppLogger.warning(TAG, "bootstrap failed: ${it.message}") }
        }
    }

    // ── the assistant session ───────────────────────────────────────────────

    /**
     * Create "Mibot 助手" on first use. Bound to the user's default primary
     * group (same seed logic as scheduled NewSession tasks) so replies resolve
     * a model the user already has. Returns false only when no provider is
     * configured at all — in that case the whole layer stays dormant and a
     * later launch retries.
     */
    suspend fun ensureAssistantSession(app: MinisApp): Boolean {
        val repo = app.chatRepository
        if (repo.getSession(ASSISTANT_SESSION_ID) != null) return true
        val groupId = app.providerRepository.defaultPrimaryGroupId
        val entry = groupId
            ?.let { app.providerRepository.group(it) }
            ?.let { app.providerRepository.availableMemberEntries(it).firstOrNull() }
            ?: app.providerRepository.allVisibleEntries().firstOrNull()
        val seedModelId = entry?.baseModel?.id ?: return false
        val now = System.currentTimeMillis()
        repo.dao.insertSession(
            ChatSessionEntity(
                id = ASSISTANT_SESSION_ID,
                title = "Mibot 助手",
                modelId = seedModelId,
                createdAt = now,
                updatedAt = now,
            )
        )
        runCatching { repo.dao.updateSource(ASSISTANT_SESSION_ID, "proactive") }
        if (groupId != null) {
            repo.updateSessionBinding(
                ASSISTANT_SESSION_ID,
                """{"type":"group","groupId":"$groupId"}""",
                seedModelId,
            )
        }
        AppLogger.info(TAG, "assistant session created")
        return true
    }

    // ── the interval task ───────────────────────────────────────────────────

    /**
     * The reflection cadence is an ORDINARY scheduled task (fixed id), so the
     * existing scheduled-tasks UI is the settings surface: edit the interval,
     * disable it, see run records. We never recreate it — a user delete or
     * disable is permanent until they re-enable there.
     */
    fun ensureReflectTask(app: MinisApp) {
        runCatching {
            val mgr = com.openminis.app.scheduled.ScheduledTaskManager(app)
            if (mgr.get(REFLECT_TASK_ID) != null) return
            mgr.create(
                com.openminis.app.scheduled.ScheduledTask(
                    id = REFLECT_TASK_ID,
                    label = "Mibot 主动反思",
                    timeOfDayHour = 0,
                    timeOfDayMinute = 0,
                    repeatMode = com.openminis.app.scheduled.ScheduledRepeatMode.ONCE,
                    prompt = REFLECT_PROMPT,
                    targetMode = com.openminis.app.scheduled.ScheduledTargetMode.NewSession,
                    triggerKind = com.openminis.app.scheduled.ScheduledTriggerKind.INTERVAL,
                    intervalSec = intervalSec(app),
                    maxFires = null,
                )
            )
            AppLogger.info(TAG, "reflection task armed (${intervalSec(app)}s)")
        }.onFailure { AppLogger.warning(TAG, "ensureReflectTask failed: ${it.message}") }
    }

    /** Entry point from ScheduledAgentRunner for the built-in task id. */
    fun onReflectTaskFired(app: MinisApp) {
        if (!isEnabled(app)) return
        scope.launch { runReflection(app) }
    }

    // ── reflection ──────────────────────────────────────────────────────────

    /**
     * One reflection: run [REFLECT_PROMPT] in a hidden child of the assistant
     * session, parse the one-line JSON verdict, deliver if it says speak.
     * Child sessions keep the transcript out of the visible chat AND skip the
     * background-completion notification (the notifier drops child sessions),
     * so a "nothing to say" run costs one model call and zero user attention.
     */
    private suspend fun runReflection(app: MinisApp) {
        if (!isEnabled(app)) return
        if (isQuietNow()) {
            AppLogger.info(TAG, "reflection skipped (quiet hours)")
            return
        }
        val p = prefs(app)
        val now = System.currentTimeMillis()
        if (now - p.getLong(KEY_LAST_REFLECT, 0L) < intervalSec(app) * 1000L / 2) return
        if (deliveredToday(app) >= DAILY_BUDGET) {
            AppLogger.info(TAG, "reflection skipped (daily budget spent)")
            return
        }
        p.edit().putLong(KEY_LAST_REFLECT, now).apply()
        if (!ensureAssistantSession(app)) return

        val parent = app.chatRepository.getSession(ASSISTANT_SESSION_ID) ?: return
        val resolution = com.openminis.app.agent.jobs.ModelTierResolver.resolve(
            tier = com.openminis.app.agent.jobs.HelperModelTier.PRIMARY,
            repo = app.providerRepository,
            parentBindingJson = parent.modelBinding,
            parentModelId = parent.modelId,
            parentActiveEntryId = null,
        ) ?: run {
            AppLogger.warning(TAG, "reflection skipped (no model)")
            return
        }
        val child = app.chatRepository.createSession(
            modelId = resolution.seedModelId,
            title = "主动反思",
            memoryEnabled = false,
            parentSessionId = ASSISTANT_SESSION_ID,
            parentToolUseId = null,
        )
        runCatching { app.chatRepository.dao.updateSource(child.id, "proactive") }
        resolution.bindingJson?.let {
            app.chatRepository.updateSessionBinding(child.id, it, resolution.seedModelId)
        }

        val result = com.openminis.app.debug.HeadlessChatRunner.prompt(
            context = app,
            sessionId = child.id,
            text = REFLECT_PROMPT,
            attachments = emptyList(),
            wait = true,
            timeoutMs = REFLECT_TIMEOUT_MS,
        )
        val raw = result.responseText?.trim().orEmpty()
        if (raw.isEmpty()) {
            AppLogger.info(TAG, "reflection produced nothing (${result.status})")
            return
        }
        val decision = parseDecision(raw)
        if (decision == null) {
            AppLogger.warning(TAG, "reflection verdict unparseable: ${raw.take(120)}")
            return
        }
        if (decision.speak && decision.text.isNotBlank()) {
            deliver(app, decision.text.take(400), decision.priority)
        } else {
            AppLogger.info(TAG, "reflection: nothing worth saying")
        }
    }

    internal data class Decision(val speak: Boolean, val text: String, val priority: Int)

    internal fun parseDecision(raw: String): Decision? = runCatching {
        val start = raw.indexOf('{')
        val end = raw.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        val o = JSONObject(raw.substring(start, end + 1))
        Decision(
            speak = o.optBoolean("speak", false),
            text = o.optString("text", ""),
            priority = o.optInt("priority", 1).coerceIn(0, 3),
        )
    }.getOrNull()

    // ── delivery ────────────────────────────────────────────────────────────

    /**
     * Put a proactive message in the assistant session: row + unread dot +
     * tray notification. Also the public entry for future sources (calendar
     * watcher, environment signals) — every path shares the same budget and
     * dedupe, so new sources cannot accidentally out-shout the user.
     */
    suspend fun deliver(app: MinisApp, text: String, priority: Int = 2) {
        if (!isEnabled(app) || !ensureAssistantSession(app)) return
        val p = prefs(app)
        val now = System.currentTimeMillis()

        // 24h verbatim dedupe.
        val hash = Integer.toHexString(text.hashCode())
        val kept = readHashes(p).filter { now - it.first < DEDUPE_WINDOW_MS }.toMutableList()
        if (kept.any { it.second == hash }) {
            AppLogger.info(TAG, "delivery skipped (duplicate within 24h)")
            return
        }
        if (deliveredToday(app) >= DAILY_BUDGET) {
            AppLogger.info(TAG, "delivery skipped (daily budget spent)")
            return
        }
        kept.add(now to hash)
        writeHashes(p, kept)
        bumpDelivered(p)

        app.chatRepository.appendMessage(
            ASSISTANT_SESSION_ID,
            "assistant",
            """[{"type":"text","value":${JSONObject.quote(text)}}]""",
        )
        SessionReadState.markUnread(app, ASSISTANT_SESSION_ID)
        ProactiveNotifier.post(app, text, priority)
        AppLogger.info(TAG, "delivered (priority=$priority): ${text.take(80)}")
    }

    // ── budget / dedupe bookkeeping ─────────────────────────────────────────

    private fun dayKey(): String = LocalDate.now().toString()

    private fun deliveredToday(app: MinisApp): Int {
        val p = prefs(app)
        if (p.getString(KEY_DAY, "") != dayKey()) return 0
        return p.getInt(KEY_DELIVERED, 0)
    }

    private fun bumpDelivered(p: android.content.SharedPreferences) {
        val day = dayKey()
        val same = p.getString(KEY_DAY, "") == day
        p.edit()
            .putString(KEY_DAY, day)
            .putInt(KEY_DELIVERED, (if (same) p.getInt(KEY_DELIVERED, 0) else 0) + 1)
            .apply()
    }

    private fun readHashes(p: android.content.SharedPreferences): List<Pair<Long, String>> =
        p.getString(KEY_HASHES, "").orEmpty().split(',')
            .filter { it.contains(':') }
            .mapNotNull {
                val idx = it.indexOf(':')
                val ts = it.substring(0, idx).toLongOrNull() ?: return@mapNotNull null
                ts to it.substring(idx + 1)
            }

    private fun writeHashes(p: android.content.SharedPreferences, list: List<Pair<Long, String>>) {
        p.edit().putString(KEY_HASHES, list.takeLast(40).joinToString(",") { "${it.first}:${it.second}" }).apply()
    }

    private fun isQuietNow(): Boolean {
        val h = LocalTime.now().hour
        return h >= QUIET_START_HOUR && h < QUIET_END_HOUR
    }
}
