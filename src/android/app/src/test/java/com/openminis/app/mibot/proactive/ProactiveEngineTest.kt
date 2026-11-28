package com.openminis.app.mibot.proactive

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * [fork/proactive-engine] Pins the verdict parser: the ONE place a model's
 * free-form output can reach the user. Tolerance for prose around the JSON
 * (models add it no matter what the prompt says) and hard rejection of
 * anything that is not a verdict — a parse failure must mean silence, never
 * a leaked JSON blob in the user's chat.
 */
class ProactiveEngineTest {

    private fun parse(raw: String) = ProactiveEngine.parseDecision(raw)

    @Test
    fun `clean speak verdict parses`() {
        val d = parse("""{"speak":true,"priority":2,"text":"CI 绿了"}""")
        assertTrue(d != null && d.speak)
        assertEquals("CI 绿了", d?.text)
        assertEquals(2, d?.priority)
    }

    @Test
    fun `silent verdict parses as not speak`() {
        val d = parse("""{"speak":false,"priority":0,"text":""}""")
        assertTrue(d != null && !d.speak)
    }

    @Test
    fun `prose around the json is tolerated`() {
        val d = parse("好的，我来检查一下……\n{\"speak\":true,\"priority\":1,\"text\":\"你昨天说的任务完成了\"}\n完毕")
        assertTrue(d != null && d.speak)
        assertEquals("你昨天说的任务完成了", d?.text)
    }

    @Test
    fun `no json means silence`() {
        assertNull(parse("没有值得说的事"))
        assertNull(parse(""))
    }

    @Test
    fun `malformed json means silence`() {
        assertNull(parse("""{"speak":true,"text":"unterminated"""))
    }

    @Test
    fun `missing fields get safe defaults`() {
        val d = parse("""{"speak":true}""")
        assertTrue(d != null && d.speak)
        assertEquals("", d?.text)
        assertEquals(1, d?.priority)
    }

    @Test
    fun `priority is clamped`() {
        assertEquals(3, parse("""{"speak":true,"priority":9,"text":"x"}""")?.priority)
        assertEquals(0, parse("""{"speak":true,"priority":-2,"text":"x"}""")?.priority)
    }

    @Test
    fun `speak without speak flag is silent`() {
        val d = parse("""{"text":"x"}""")
        assertTrue(d != null)
        assertFalse(d!!.speak)
    }
}
