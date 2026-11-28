package com.openminis.app.mibot.growth

import org.json.JSONObject

/**
 * [fork/growth] One observed moment worth remembering.
 *
 * Deliberately small: the event log is written on the tool-execution hot path,
 * so an event carries a signature and a short head of the call, never a full
 * transcript. Full context is rebuilt from the session id if ever needed.
 *
 *  - [TYPE_FAILURE]  a tool call returned an error.
 *  - [TYPE_RECOVERY] the SAME tool, later in the same turn window, succeeded —
 *                    the successful call's head is the candidate "fix".
 *
 * A recovery event alone is the unit of evidence: it says "attempt failed with
 * this signature, then this other attempt worked". No model is involved, so a
 * rule distilled from it cannot be hallucinated.
 */
data class GrowthEvent(
    val id: String,
    val type: String,
    val ts: Long,
    val sessionId: String,
    val tool: String,
    /** Normalized error signature (hash-stable, display-safe). */
    val errorSig: String,
    /** What was attempted: command head / path head, already sanitized. */
    val argsHead: String,
    /** Short human-readable error text for the distilled rule. */
    val detail: String = "",
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("type", type)
        put("ts", ts)
        put("session", sessionId)
        put("tool", tool)
        put("sig", errorSig)
        put("args", argsHead)
        put("detail", detail)
    }

    companion object {
        const val TYPE_FAILURE = "failure"
        const val TYPE_RECOVERY = "recovery"

        fun fromJson(o: JSONObject): GrowthEvent = GrowthEvent(
            id = o.optString("id"),
            type = o.optString("type"),
            ts = o.optLong("ts"),
            sessionId = o.optString("session"),
            tool = o.optString("tool"),
            errorSig = o.optString("sig"),
            argsHead = o.optString("args"),
            detail = o.optString("detail"),
        )
    }
}

/**
 * [fork/growth] A distilled, evidence-backed operating rule.
 *
 * Status machine (v0 keeps it minimal — only active/candidate exist):
 *   candidate  collected evidence from ONE session; injected only on a
 *              keyword match for the current task (L2).
 *   active     evidence from >= 2 distinct sessions, or hit-tested; enters the
 *              always-on block (L0), hard-capped at [MAX_L0_CHARS].
 *
 * A rule never rewrites itself or the system prompt — [action] is data that
 * gets rendered into a clearly-labelled block.
 */
data class Lesson(
    val key: String,
    val kind: String,
    val whenCond: String,
    val action: String,
    val why: String,
    val sessionCount: Int,
    val hits: Int,
    val status: String,
    val createdAt: Long,
    val updatedAt: Long,
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("key", key)
        put("kind", kind)
        put("when", whenCond)
        put("action", action)
        put("why", why)
        put("sessions", sessionCount)
        put("hits", hits)
        put("status", status)
        put("created", createdAt)
        put("updated", updatedAt)
    }

    companion object {
        const val KIND_RULE = "rule"
        const val STATUS_ACTIVE = "active"
        const val STATUS_CANDIDATE = "candidate"
        const val STATUS_RETIRED = "retired"

        /** Hard cap on the always-injected block, in characters (not bytes). */
        const val MAX_L0_CHARS = 1200

        /** Max rules carried in the always-on block. */
        const val MAX_L0_RULES = 8

        fun fromJson(o: JSONObject): Lesson = Lesson(
            key = o.optString("key"),
            kind = o.optString("kind", KIND_RULE),
            whenCond = o.optString("when"),
            action = o.optString("action"),
            why = o.optString("why"),
            sessionCount = o.optInt("sessions"),
            hits = o.optInt("hits"),
            status = o.optString("status", STATUS_CANDIDATE),
            createdAt = o.optLong("created"),
            updatedAt = o.optLong("updated"),
        )
    }
}
