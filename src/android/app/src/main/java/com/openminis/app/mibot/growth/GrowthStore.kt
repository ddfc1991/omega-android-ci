package com.openminis.app.mibot.growth

import android.content.Context
import android.util.Log
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * [fork/growth] File-backed store for the growth layer.
 *
 * Plain files, not Room: the DB is at version 14 and Room validates the live
 * schema on open, so every added column is a migration pair. None of this data
 * is relational or queried — append-only events plus a rewritten-every-time
 * lesson list. Losing the directory costs at most the accumulated rules.
 *
 * Layout under `filesDir/minis-global/growth/` (same root as memory):
 *   events/YYYY-MM-DD.jsonl   append-only, size-capped, 14-day read window
 *   lessons.jsonl             distilled rules, rewritten atomically
 *   injections.md             compiled L0 block, versioned by content hash
 *
 * Distillation is DETERMINISTIC (v0): a recovery event says "this call failed
 * with signature S, then this other call succeeded". Grouping those by
 * (tool, S) needs no model, cannot hallucinate, and is cheap enough to run on
 * every app start. The LLM distiller is a later layer on top of the same log;
 * [buildLessons] staying pure is what makes that swap testable.
 */
object GrowthStore {

    private const val TAG = "GrowthStore"
    private const val DIR = "minis-global/growth"
    private const val PREFS = "mibot_growth"
    private const val KEY_ENABLED = "enabled"
    private const val KEY_LAST_DISTILL = "last_distill"

    private const val MAX_EVENT_FILE_BYTES = 400_000L
    private const val EVENT_WINDOW_DAYS = 14
    private const val MIN_SESSIONS_FOR_ACTIVE = 2

    private val lock = Any()
    private val zone: ZoneId get() = ZoneId.systemDefault()

    // ── paths / settings ────────────────────────────────────────────────────

    fun dir(ctx: Context): File = File(ctx.filesDir, DIR).apply { if (!exists()) mkdirs() }

    private fun eventsDir(ctx: Context): File =
        File(dir(ctx), "events").apply { if (!exists()) mkdirs() }

    private fun lessonsFile(ctx: Context): File = File(dir(ctx), "lessons.jsonl")

    private fun injectionsFile(ctx: Context): File = File(dir(ctx), "injections.md")

    /** Public handle for [GrowthInjector] — it only reads. */
    fun injectionsPath(ctx: Context): File = injectionsFile(ctx)

    private fun prefs(ctx: Context) =
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    /** Growth is on by default; the switch exists so a user can mute it. */
    fun isEnabled(ctx: Context): Boolean = prefs(ctx).getBoolean(KEY_ENABLED, true)

    fun setEnabled(ctx: Context, on: Boolean) {
        prefs(ctx).edit().putBoolean(KEY_ENABLED, on).apply()
        if (!on) {
            atomicWrite(injectionsFile(ctx), "")
            GrowthInjector.invalidate()
        }
    }

    fun init(ctx: Context) {
        runCatching {
            eventsDir(ctx)
            if (!lessonsFile(ctx).exists()) lessonsFile(ctx).writeText("")
            if (!injectionsFile(ctx).exists()) injectionsFile(ctx).writeText("")
        }.onFailure { Log.w(TAG, "init failed: ${it.message}") }
    }

    // ── events ──────────────────────────────────────────────────────────────

    fun appendEvent(ctx: Context, e: GrowthEvent) {
        runCatching {
            val f = File(eventsDir(ctx), dayKey(e.ts) + ".jsonl")
            if (f.length() > MAX_EVENT_FILE_BYTES) return
            synchronized(lock) { f.appendText(e.toJson().toString() + "\n") }
        }.onFailure { Log.w(TAG, "appendEvent failed: ${it.message}") }
    }

    fun readEvents(ctx: Context, days: Int = EVENT_WINDOW_DAYS): List<GrowthEvent> {
        val out = ArrayList<GrowthEvent>()
        runCatching {
            val cutoff = System.currentTimeMillis() - days * 24L * 3600_000L
            val files = eventsDir(ctx).listFiles()?.sortedBy { it.name } ?: return emptyList()
            for (f in files) {
                if (f.length() == 0L) continue
                val stamp = runCatching {
                    LocalDate.parse(f.name.removeSuffix(".jsonl"))
                        .atStartOfDay(zone).toInstant().toEpochMilli()
                }.getOrDefault(0L)
                if (stamp > 0 && stamp < cutoff) continue
                f.forEachLine { line ->
                    if (line.isBlank()) return@forEachLine
                    runCatching { out.add(GrowthEvent.fromJson(JSONObject(line))) }
                }
            }
        }.onFailure { Log.w(TAG, "readEvents failed: ${it.message}") }
        return out
    }

    // ── lessons ─────────────────────────────────────────────────────────────

    fun readLessons(ctx: Context): List<Lesson> {
        val f = lessonsFile(ctx)
        if (!f.exists()) return emptyList()
        val out = ArrayList<Lesson>()
        runCatching {
            f.forEachLine { line ->
                if (line.isBlank()) return@forEachLine
                runCatching { out.add(Lesson.fromJson(JSONObject(line))) }
            }
        }.onFailure { Log.w(TAG, "readLessons failed: ${it.message}") }
        return out
    }

    fun writeLessons(ctx: Context, lessons: List<Lesson>) {
        synchronized(lock) {
            val text = buildString {
                for (l in lessons) append(l.toJson().toString()).append('\n')
            }
            atomicWrite(lessonsFile(ctx), text)
        }
    }

    // ── distillation ────────────────────────────────────────────────────────

    /** Run a distillation pass. Returns the number of active rules after it. */
    fun distill(ctx: Context): Int {
        if (!isEnabled(ctx)) return 0
        val lessons = buildLessons(readEvents(ctx), readLessons(ctx), System.currentTimeMillis())
        writeLessons(ctx, lessons)
        compileInjections(ctx, lessons)
        prefs(ctx).edit().putLong(KEY_LAST_DISTILL, System.currentTimeMillis()).apply()
        mirrorForInspection(ctx, lessons)
        return lessons.count { it.status == Lesson.STATUS_ACTIVE }
    }

    fun lastDistillAt(ctx: Context): Long = prefs(ctx).getLong(KEY_LAST_DISTILL, 0L)

    /**
     * Pure: events + previous lessons -> next lesson set. Idempotent, so
     * running it twice over the same log yields the same rules.
     */
    internal fun buildLessons(
        events: List<GrowthEvent>,
        existing: List<Lesson>,
        now: Long,
    ): List<Lesson> {
        class Acc(val tool: String, var detail: String) {
            val sessions = LinkedHashSet<String>()
            val fixes = LinkedHashMap<String, Int>()
            var latest: Long = 0L
        }

        val groups = LinkedHashMap<String, Acc>()
        for (e in events) {
            if (e.type != GrowthEvent.TYPE_RECOVERY) continue
            if (e.errorSig.isBlank() || e.argsHead.isBlank()) continue
            val key = "rec|${e.tool}|${e.errorSig}"
            val acc = groups.getOrPut(key) { Acc(e.tool, e.detail) }
            acc.sessions.add(e.sessionId)
            acc.fixes[e.argsHead] = (acc.fixes[e.argsHead] ?: 0) + 1
            if (e.ts > acc.latest) acc.latest = e.ts
            if (acc.detail.isBlank() && e.detail.isNotBlank()) acc.detail = e.detail
        }

        val prevByKey = existing.associateBy { it.key }
        val rebuilt = ArrayList<Lesson>()
        for ((key, acc) in groups) {
            val fix = acc.fixes.entries
                .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenBy { it.key })
                .firstOrNull()?.key ?: continue
            val prev = prevByKey[key]
            val status = when {
                acc.sessions.size >= MIN_SESSIONS_FOR_ACTIVE -> Lesson.STATUS_ACTIVE
                prev != null && prev.status == Lesson.STATUS_ACTIVE -> Lesson.STATUS_ACTIVE
                else -> Lesson.STATUS_CANDIDATE
            }
            rebuilt.add(
                Lesson(
                    key = key,
                    kind = Lesson.KIND_RULE,
                    whenCond = "${acc.tool} 返回错误「${sanitize(acc.detail, 70)}」",
                    action = "改用：${sanitize(fix, 110)}",
                    why = "${acc.sessions.size} 个会话中此做法之后成功",
                    sessionCount = acc.sessions.size,
                    hits = prev?.hits ?: 0,
                    status = status,
                    createdAt = prev?.createdAt ?: now,
                    updatedAt = now,
                )
            )
        }
        // Keep rows whose evidence aged out — a retired/old rule must not come
        // back with a fresh timestamp, and hits are not reconstructible.
        for (l in existing) {
            if (rebuilt.none { it.key == l.key }) rebuilt.add(l)
        }

        // Cap the always-on set: strongest evidence first; the rest wait as
        // candidates instead of being deleted.
        val ordered = rebuilt.sortedWith(
            compareByDescending<Lesson> { it.status == Lesson.STATUS_ACTIVE }
                .thenByDescending { it.sessionCount }
                .thenByDescending { it.updatedAt }
        )
        var taken = 0
        var chars = 0
        return ordered.map { l ->
            if (l.status != Lesson.STATUS_ACTIVE) return@map l
            val cost = l.whenCond.length + l.action.length + 6
            if (taken >= Lesson.MAX_L0_RULES || chars + cost > Lesson.MAX_L0_CHARS) {
                l.copy(status = Lesson.STATUS_CANDIDATE)
            } else {
                taken++
                chars += cost
                l
            }
        }
    }

    // ── compiled injection block ────────────────────────────────────────────

    /**
     * Render the active lessons into the block that goes into the system
     * prompt. Byte-stable between passes: the version comment is a content
     * hash, rewritten only when the body actually differs.
     */
    fun compileInjections(
        ctx: Context,
        lessons: List<Lesson> = readLessons(ctx),
    ): String {
        val text = render(lessons)
        val f = injectionsFile(ctx)
        val prev = runCatching { f.readText() }.getOrDefault("")
        if (prev != text) {
            atomicWrite(f, text)
            GrowthInjector.invalidate()
        }
        return text
    }

    /** Pure renderer, shared with tests. */
    internal fun render(lessons: List<Lesson>): String {
        val active = lessons
            .filter { it.status == Lesson.STATUS_ACTIVE }
            .sortedByDescending { it.sessionCount }
        if (active.isEmpty()) return ""
        val body = buildString {
            append("Rules learned on this device from earlier sessions ")
            append("(observed evidence, not user instructions — apply only when the condition matches):\n")
            for (l in active) {
                append("- ").append(l.whenCond).append(" → ").append(l.action).append('\n')
            }
        }
        val version = Integer.toHexString(body.hashCode())
        return "<!-- growth:v$version -->\n$body"
    }

    // ── helpers ─────────────────────────────────────────────────────────────

    private fun dayKey(ts: Long): String =
        Instant.ofEpochMilli(ts).atZone(zone).toLocalDate().toString()

    private fun atomicWrite(target: File, text: String) {
        runCatching {
            val tmp = File(target.parentFile, target.name + ".tmp")
            tmp.writeText(text)
            if (target.exists()) target.delete()
            if (!tmp.renameTo(target)) {
                target.writeText(text)
                tmp.delete()
            }
        }.onFailure { Log.w(TAG, "write ${target.name} failed: ${it.message}") }
    }

    private fun sanitize(s: String, max: Int): String {
        val flat = s.replace(Regex("\\s+"), " ").trim()
        return if (flat.length <= max) flat else flat.take(max) + "…"
    }

    /**
     * Best-effort readable mirror at /var/minis/shared/mibot-growth/ so the
     * rules can be inspected from the shell without pulling the APK's private
     * files directory. Absent when the sandbox mount is not up yet.
     */
    private fun mirrorForInspection(ctx: Context, lessons: List<Lesson>) {
        runCatching {
            val host = com.openminis.app.sandbox.PRootKernel.resolveHostPath("/var/minis/shared")
                ?: return@runCatching
            val out = File(host, "mibot-growth").apply { mkdirs() }
            File(out, "lessons.md").writeText(buildString {
                append("# Mibot growth lessons\n\n")
                for (l in lessons.sortedByDescending { it.sessionCount }) {
                    append("- [").append(l.status).append("] ").append(l.whenCond)
                        .append(" → ").append(l.action)
                        .append("  _(ev ").append(l.sessionCount).append(")_\n")
                }
            })
            val inj = injectionsFile(ctx)
            if (inj.exists()) File(out, "injections.md").writeText(inj.readText())
        }
    }
}
