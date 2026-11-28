package com.openminis.app.mibot.growth

import android.content.Context
import java.io.File

/**
 * [fork/growth] Renders the learned-rules block for the system prompt.
 *
 * Cache discipline matters here: `ChatViewModel.buildSystemPrompt()` is built
 * around a byte-stable prefix so provider prompt caching keeps hitting. The
 * block is therefore read from the compiled file with an mtime check, and the
 * file itself is only rewritten when the CONTENT changes (the version comment
 * in `injections.md` is a content hash, not a timestamp).
 */
object GrowthInjector {

    @Volatile private var cached: String = ""
    @Volatile private var cachedMtime: Long = -1L

    /** Always-on block (L0). Empty string when growth is off or has no rules. */
    fun l0Block(ctx: Context): String {
        if (!GrowthStore.isEnabled(ctx)) return ""
        return runCatching {
            val f: File = GrowthStore.injectionsPath(ctx)
            if (!f.exists()) return ""
            val m = f.lastModified()
            if (m != cachedMtime) {
                cached = f.readText().trim()
                cachedMtime = m
            }
            // Defensive: never let an oversized or malformed block through.
            if (cached.length > Lesson.MAX_L0_CHARS + 200) cached.take(Lesson.MAX_L0_CHARS + 200) else cached
        }.getOrDefault("")
    }

    /** Called when the user clears the rules; drops the in-memory copy. */
    fun invalidate() {
        cached = ""
        cachedMtime = -1L
    }
}
