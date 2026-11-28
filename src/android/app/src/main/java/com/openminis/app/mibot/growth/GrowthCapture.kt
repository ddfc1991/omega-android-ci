package com.openminis.app.mibot.growth

import android.content.Context
import android.util.Log
import com.openminis.app.tools.ToolExecutionResult
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.UUID

/**
 * [fork/growth] Capture hook, called from the tool-execution wrapper.
 *
 * The whole point is that this is CODE, not a prompt instruction: models skip
 * "remember to write it down" the moment a task gets long, which is exactly
 * when the interesting failures happen. This hook sees every tool result
 * regardless of what the model decides to say about it.
 *
 * v0 evidence model:
 *   failure  -> remember (session, tool, signature) for a short window
 *   success  -> if a same-tool failure is pending, emit a recovery event whose
 *               args head is the successful call. That pair is the whole
 *               dataset the deterministic distiller needs.
 *
 * Writing happens off the hot path on an IO scope; a failure here must never
 * affect a tool result, so everything is wrapped.
 */
object GrowthCapture {

    private const val TAG = "GrowthCapture"
    private const val PENDING_TTL_MS = 15 * 60 * 1000L
    private const val MIN_ERROR_LEN = 6

    private data class Pending(
        val tool: String,
        val sig: String,
        val detail: String,
        val ts: Long,
    )

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val pending = java.util.concurrent.ConcurrentHashMap<String, Pending>()

    /** Entry point: one call per tool result, from ChatViewModel.executeTool. */
    fun onToolResult(
        ctx: Context,
        sessionId: String,
        tool: String,
        argsJson: String,
        result: ToolExecutionResult,
    ) {
        runCatching {
            if (!GrowthStore.isEnabled(ctx)) return
            val head = argsHead(argsJson)
            if (result.success) {
                onSuccess(ctx, sessionId, tool, head)
            } else {
                onFailure(ctx, sessionId, tool, head, result.output)
            }
        }.onFailure { Log.w(TAG, "capture failed: ${it.message}") }
    }

    private fun onFailure(
        ctx: Context,
        sessionId: String,
        tool: String,
        head: String,
        rawError: String,
    ) {
        val text = rawError.trim()
        if (text.length < MIN_ERROR_LEN) return
        if (isNonErrorPayload(text)) return
        val sig = signature(text)
        val detail = sanitize(text, 140)
        val now = System.currentTimeMillis()

        // Same signature already pending for this session: don't count the
        // same failure twice (retries of the identical call are noise).
        val prev = pending[sessionId]
        if (prev != null && prev.tool == tool && prev.sig == sig &&
            now - prev.ts < PENDING_TTL_MS
        ) return

        pending[sessionId] = Pending(tool = tool, sig = sig, detail = detail, ts = now)
        val event = GrowthEvent(
            id = newId(now),
            type = GrowthEvent.TYPE_FAILURE,
            ts = now,
            sessionId = sessionId,
            tool = tool,
            errorSig = sig,
            argsHead = head,
            detail = detail,
        )
        scope.launch { GrowthStore.appendEvent(ctx.applicationContext, event) }
    }

    private fun onSuccess(ctx: Context, sessionId: String, tool: String, head: String) {
        val p = pending[sessionId] ?: return
        if (p.tool != tool) return
        if (System.currentTimeMillis() - p.ts > PENDING_TTL_MS) {
            pending.remove(sessionId)
            return
        }
        pending.remove(sessionId)
        val now = System.currentTimeMillis()
        val event = GrowthEvent(
            id = newId(now),
            type = GrowthEvent.TYPE_RECOVERY,
            ts = now,
            sessionId = sessionId,
            tool = tool,
            errorSig = p.sig,
            argsHead = head,
            detail = p.detail,
        )
        scope.launch { GrowthStore.appendEvent(ctx.applicationContext, event) }
    }

    /**
     * Normalize an error into a stable signature: strip ids, numbers, paths and
     * whitespace so "File not found: /tmp/a1b2" and "... /data/x" collapse.
     */
    fun signature(raw: String): String {
        var s = raw.lowercase()
        s = s.replace(Regex("[0-9a-f]{8,}"), "<hex>")
        s = s.replace(Regex("\\d+"), "<n>")
        s = s.replace(Regex("/[^\\s:,'\"]+"), "<path>")
        s = s.replace(Regex("\\s+"), " ")
        s = s.trim().take(160)
        return Integer.toHexString(s.hashCode())
    }

    /** Pull the most informative head out of a tool's arguments. */
    private fun argsHead(argsJson: String): String {
        return runCatching {
            val o = JSONObject(argsJson)
            val keys = listOf("command", "path", "url", "text", "query", "name")
            for (k in keys) {
                val v = o.optString(k, "")
                if (v.isNotBlank()) return sanitize(v, 110)
            }
            sanitize(o.toString(), 110)
        }.getOrDefault(sanitize(argsJson, 110))
    }

    private fun sanitize(s: String, max: Int): String {
        val flat = s.replace(Regex("\\s+"), " ").trim()
        return if (flat.length <= max) flat else flat.take(max) + "…"
    }

    /**
     * Some tools report success=false for a NEGATIVE RESULT rather than a
     * failure ("no matches", "0 results"). Those carry no fix and would poison
     * the signature space.
     */
    private fun isNonErrorPayload(text: String): Boolean {
        val t = text.lowercase()
        return t.contains("no matches") || t.contains("0 results") ||
            t.contains("not found: no such") || t.startsWith("no files")
    }

    private fun newId(ts: Long): String = "evt_${ts}_${UUID.randomUUID().toString().take(6)}"
}
