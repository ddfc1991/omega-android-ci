package com.openminis.app.mibot.growth

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [fork/growth] Pins the deterministic distillation contract.
 *
 * The rules that matter here:
 *  • one session of evidence is a candidate, NOT an always-on rule;
 *  • two distinct sessions promote it to active;
 *  • a pass is idempotent (stable output for a stable log);
 *  • the always-on block stays inside the character/rule budget;
 *  • the rendered block is a content-hash version, not a timestamp — otherwise
 *    it would break the prompt-cache-friendly prefix on every request.
 */
class GrowthStoreTest {

    private val t0 = 1_700_000_000_000L

    private fun recovery(
        id: String,
        session: String,
        sig: String = "abc12345",
        fix: String = "rg --hidden dummy",
        tool: String = "shell_execute",
        detail: String = "command not found",
        ts: Long = t0,
    ) = GrowthEvent(
        id = id,
        type = GrowthEvent.TYPE_RECOVERY,
        ts = ts,
        sessionId = session,
        tool = tool,
        errorSig = sig,
        argsHead = fix,
        detail = detail,
    )

    @Test
    fun `single session is a candidate and never enters the prompt block`() {
        val lessons = GrowthStore.buildLessons(
            listOf(recovery("e1", session = "s1")), emptyList(), t0,
        )
        assertEquals(1, lessons.size)
        assertEquals(Lesson.STATUS_CANDIDATE, lessons[0].status)
        assertEquals("", GrowthStore.render(lessons))
    }

    @Test
    fun `two sessions promote to active and render`() {
        val lessons = GrowthStore.buildLessons(
            listOf(
                recovery("e1", session = "s1"),
                recovery("e2", session = "s2"),
            ),
            emptyList(),
            t0,
        )
        assertEquals(Lesson.STATUS_ACTIVE, lessons[0].status)
        assertEquals(2, lessons[0].sessionCount)
        val block = GrowthStore.render(lessons)
        assertTrue(block.contains("改用"))
        assertTrue(block.contains("growth:v"))
        assertTrue(block.contains("rg --hidden dummy"))
    }

    @Test
    fun `the same log twice produces the same lessons`() {
        val events = listOf(
            recovery("e1", "s1"), recovery("e2", "s2"),
            recovery("e3", "s2", sig = "def99999", fix = "apk add ripgrep"),
        )
        val first = GrowthStore.buildLessons(events, emptyList(), t0)
        val second = GrowthStore.buildLessons(events, first, t0 + 1000)
        assertEquals(first.map { it.key }, second.map { it.key })
        assertEquals(first.map { it.status }, second.map { it.status })
        assertEquals(first.map { it.action }, second.map { it.action })
        // createdAt is preserved across passes; only updatedAt moves.
        assertEquals(first.map { it.createdAt }, second.map { it.createdAt })
    }

    @Test
    fun `most frequent fix wins when a signature has several`() {
        val events = listOf(
            recovery("e1", "s1", fix = "fix-A"),
            recovery("e2", "s2", fix = "fix-A"),
            recovery("e3", "s3", fix = "fix-B"),
        )
        val lessons = GrowthStore.buildLessons(events, emptyList(), t0)
        assertTrue(lessons[0].action.contains("fix-A"))
    }

    @Test
    fun `malformed recovery events are ignored`() {
        val events = listOf(
            recovery("e1", "s1", sig = ""),
            recovery("e2", "s2", fix = ""),
            GrowthEvent("e3", GrowthEvent.TYPE_FAILURE, t0, "s3", "shell_execute", "x", "y", "z"),
        )
        assertTrue(GrowthStore.buildLessons(events, emptyList(), t0).isEmpty())
    }

    @Test
    fun `always-on block respects the rule and character budget`() {
        val events = (1..40).map { i ->
            recovery(
                id = "e$i",
                session = "s$i",
                sig = "sig$i",
                fix = "fix-number-$i " + "x".repeat(60),
            )
        }
        val lessons = GrowthStore.buildLessons(events, emptyList(), t0)
        val active = lessons.filter { it.status == Lesson.STATUS_ACTIVE }
        assertTrue(active.size <= Lesson.MAX_L0_RULES)
        assertTrue(active.sumOf { it.whenCond.length + it.action.length + 6 } <= Lesson.MAX_L0_CHARS)
        // Everything not promoted is still present as a candidate.
        assertEquals(40, lessons.size)
    }

    @Test
    fun `error signatures collapse ids numbers and paths`() {
        val a = GrowthCapture.signature("File not found: /tmp/a1b2c3d4 (code 2)")
        val b = GrowthCapture.signature("File not found: /data/xyz (code 9)")
        assertEquals(a, b)
        assertFalse(a.isBlank())
    }
}
