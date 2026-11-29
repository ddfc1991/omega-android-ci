package com.omegabot.core

import com.openminis.app.service.SessionActivityTracker
import com.openminis.app.service.ToolOutcome
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/**
 * [omegabot 1.0.3] Recent agent steps (tool calls) for the 正在做什么 panel.
 * Fed by [SessionActivityTracker.toolEventListener]: one entry per tool call,
 * closed with its outcome. Keeps the last [MAX] steps in memory only.
 */
object OmegaActivityFeed {
    enum class State { RUNNING, OK, FAILED, CANCELLED }

    data class Step(
        val id: Long,
        val sessionId: String?,
        val tool: String,
        val title: String?,
        val startedAt: Long,
        val endedAt: Long? = null,
        val state: State = State.RUNNING,
    )

    private const val MAX = 40
    private val _steps = MutableStateFlow<List<Step>>(emptyList())
    val steps: StateFlow<List<Step>> = _steps.asStateFlow()
    @Volatile private var started = false
    private var seq = 0L

    fun start() {
        if (started) return
        started = true
        SessionActivityTracker.toolEventListener = { sid, tool, title, outcome -> onEvent(sid, tool, title, outcome) }
    }

    @Synchronized
    private fun onEvent(sid: String?, tool: String, title: String?, outcome: ToolOutcome?) {
        val now = System.currentTimeMillis()
        _steps.update { list ->
            if (outcome == null) {
                val last = list.lastOrNull()
                if (last != null && last.state == State.RUNNING && last.tool == tool && last.sessionId == sid && (title == null || last.title == title)) {
                    list // a status refresh of the same call
                } else {
                    (list + Step(++seq, sid, tool, title, now)).takeLast(MAX)
                }
            } else {
                val idx = list.indexOfLast { it.state == State.RUNNING && it.tool == tool }
                val st = when (outcome) {
                    ToolOutcome.Error, ToolOutcome.Timeout -> State.FAILED
                    ToolOutcome.Cancelled -> State.CANCELLED
                    else -> State.OK
                }
                if (idx < 0) list else list.toMutableList().also { it[idx] = it[idx].copy(endedAt = now, state = st) }
            }
        }
    }

    /** Close every open step (the run was stopped). */
    fun closeAll(state: State = State.CANCELLED) {
        val now = System.currentTimeMillis()
        _steps.update { l -> l.map { if (it.state == State.RUNNING) it.copy(endedAt = now, state = state) else it } }
    }

    fun clear() { _steps.value = emptyList() }

    private val _demo = MutableStateFlow(false)
    /** Debug/CI only: the panel shows a sample run so it can be screenshotted. */
    val demo: StateFlow<Boolean> = _demo.asStateFlow()

    fun setDemo(on: Boolean) {
        _demo.value = on
        if (on) {
            val now = System.currentTimeMillis()
            _steps.value = listOf(
                Step(++seq, null, "web_search", "搜索 杭州 明天 天气", now - 42_000, now - 37_000, State.OK),
                Step(++seq, null, "browser_use", "打开 天气网 页面", now - 36_000, now - 20_000, State.OK),
                Step(++seq, null, "file_write", null, now - 19_000, now - 18_000, State.FAILED),
                Step(++seq, null, "shell_execute", "python3 summarize.py", now - 12_000),
            )
        }
    }
}
