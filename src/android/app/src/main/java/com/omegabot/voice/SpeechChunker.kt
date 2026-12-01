package com.omegabot.voice

/**
 * [omega-voice] Turns a streamed LLM reply into speakable sentences.
 *
 * - Cuts at sentence ends (。！？!?；; newline, "…", ". "), so the first sentence can
 *   be spoken while the model is still writing the rest.
 * - The very first chunk may also cut at a comma once it has ≥ 8 characters, to
 *   get the first audio out sooner. Long run-on text is cut at a comma after ~40
 *   characters, or hard at 120.
 * - Markdown is spoken as plain text: ``` fenced blocks are skipped (announced
 *   once as 「代码已省略。」), links keep their text, bare URLs become 「链接」,
 *   emphasis / heading / list markers and emoji are removed.
 */
class SpeechChunker {
    private val raw = StringBuilder()    // unprocessed input (may end in a partial ``` marker)
    private val speak = StringBuilder()  // speakable text not yet cut into sentences
    private var inFence = false
    private var fenceAnnounced = false
    private var emitted = 0

    /** Feed a delta; returns the sentences that are complete now (possibly none). */
    fun push(delta: String): List<String> {
        raw.append(delta)
        val out = ArrayList<String>()
        scan(out, final = false)
        cut(out, final = false)
        return out
    }

    /** End of reply: everything left. */
    fun flush(): List<String> {
        val out = ArrayList<String>()
        scan(out, final = true)
        cut(out, final = true)
        return out
    }

    private fun scan(out: MutableList<String>, final: Boolean) {
        while (true) {
            val idx = raw.indexOf("```")
            if (inFence) {
                if (idx < 0) {
                    // Discard code, but keep up to two trailing backticks that may start the closing fence.
                    val keep = if (final) 0 else trailingTicks()
                    raw.delete(0, raw.length - keep)
                    return
                }
                raw.delete(0, idx + 3)
                inFence = false
                continue
            }
            if (idx >= 0) {
                speak.append(raw, 0, idx)
                raw.delete(0, idx + 3)
                cut(out, final = true) // what preceded the code is a complete thought
                if (!fenceAnnounced) { out += "代码已省略。"; fenceAnnounced = true; emitted++ }
                inFence = true
                continue
            }
            val keep = if (final) 0 else trailingTicks()
            speak.append(raw, 0, raw.length - keep)
            raw.delete(0, raw.length - keep)
            return
        }
    }

    private fun trailingTicks(): Int {
        var n = 0
        while (n < 2 && n < raw.length && raw[raw.length - 1 - n] == '`') n++
        return n
    }

    private fun cut(out: MutableList<String>, final: Boolean) {
        while (true) {
            val s = speak.toString()
            val at = findCut(s) ?: break
            val sentence = speakable(s.substring(0, at))
            speak.delete(0, at)
            if (sentence.isNotBlank()) { out += sentence; emitted++ }
        }
        if (final) {
            val rest = speakable(speak.toString())
            speak.setLength(0)
            if (rest.isNotBlank()) { out += rest; emitted++ }
        }
    }

    private fun findCut(s: String): Int? {
        if (s.isEmpty()) return null
        for (i in s.indices) {
            val c = s[i]
            if (c in HARD_STOPS) return i + 1
            if (c == '.' && i + 1 < s.length && s[i + 1] == ' ' && i > 0 && !s[i - 1].isDigit()) return i + 1
        }
        for (i in s.indices) {
            if (s[i] !in SOFT_STOPS) continue
            if (emitted == 0 && i >= 8) return i + 1
            if (i >= 40) return i + 1
        }
        if (s.length > 120) return 120
        return null
    }

    companion object {
        private const val HARD_STOPS = "。！？!?；;\n…"
        private const val SOFT_STOPS = "，,、：:"
        private val LINK = Regex("\\[([^\\]]*)]\\([^)]*\\)")
        private val URL = Regex("https?://\\S+")
        private val LIST = Regex("(?m)^\\s*([-+•]|\\d+[.)])\\s+")
        private val MARKS = Regex("[*_#>`~|]+")
        private val EMOJI = Regex("[\\x{1F000}-\\x{1FAFF}\\x{2600}-\\x{27BF}\\x{FE0F}]")
        private val SPACES = Regex("\\s+")

        fun speakable(raw: String): String = raw
            .replace(LINK, "$1")
            .replace(URL, "链接")
            .replace(LIST, "")
            .replace(MARKS, "")
            .replace(EMOJI, "")
            .replace(SPACES, " ")
            .trim()
    }
}
