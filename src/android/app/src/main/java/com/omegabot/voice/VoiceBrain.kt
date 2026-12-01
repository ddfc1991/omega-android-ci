package com.omegabot.voice

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.transformWhile
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * [omega-voice] Where recognised text goes and where the reply comes from.
 * [reply] streams text deltas; cancelling the collector aborts the request
 * (barge-in does exactly that).
 */
interface VoiceBrain {
    val label: String
    fun reply(userText: String): Flow<String>
    /** Forget context (a new voice session starts). */
    fun reset() {}
}

/** An OpenAI-compatible endpoint (magpie, OpenAI, OpenRouter, …). Same shape as com.omegabot.core.OmegaLlm.Endpoint. */
data class VoiceEndpoint(val baseV1: String, val key: String, val model: String, val label: String)

/**
 * Streams `/chat/completions` with `stream: true` from whatever endpoint the app
 * resolves (the integration passes OmegaLlm.endpoint, which prefers magpie).
 * Keeps a short rolling history so follow-ups ("再说一遍", "那明天呢") work.
 */
class OpenAiCompatBrain(
    private val resolve: suspend () -> VoiceEndpoint?,
    private val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    private val maxHistory: Int = 12,
) : VoiceBrain {

    override val label: String = "OpenAI 兼容"

    private val history = ArrayList<Pair<String, String>>() // role, content

    override fun reset() = synchronized(history) { history.clear() }

    override fun reply(userText: String): Flow<String> = callbackFlow {
        val ep = resolve() ?: throw VoiceBrainException("没有可用的模型：请先在「magpie 网关」或「模型服务」里配置一个")
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", systemPrompt))
        synchronized(history) {
            history.takeLast(maxHistory).forEach { (r, c) -> messages.put(JSONObject().put("role", r).put("content", c)) }
        }
        messages.put(JSONObject().put("role", "user").put("content", userText))
        val body = JSONObject()
            .put("model", ep.model)
            .put("stream", true)
            .put("temperature", 0.5)
            .put("messages", messages)
        val req = Request.Builder()
            .url(ep.baseV1.trimEnd('/') + "/chat/completions")
            .header("Authorization", "Bearer ${ep.key}")
            .header("Accept", "text/event-stream")
            .post(body.toString().toRequestBody("application/json".toMediaType()))
            .build()
        val answer = StringBuilder()
        val call = http.newCall(req)
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, e: IOException) {
                if (!call.isCanceled()) close(VoiceBrainException("连不上 ${ep.label}：${e.message ?: "网络错误"}"))
            }

            override fun onResponse(call: Call, response: Response) {
                response.use { r ->
                    if (!r.isSuccessful) {
                        val err = r.body?.string().orEmpty().take(200)
                        close(VoiceBrainException("${ep.label} 返回 HTTP ${r.code}${if (err.isNotBlank()) "：$err" else ""}"))
                        return
                    }
                    val src = r.body?.source() ?: run { close(VoiceBrainException("${ep.label} 返回空内容")); return }
                    try {
                        while (!src.exhausted()) {
                            val line = src.readUtf8Line() ?: break
                            if (!line.startsWith("data:")) continue
                            val data = line.removePrefix("data:").trim()
                            if (data == "[DONE]") break
                            val delta = runCatching {
                                JSONObject(data).optJSONArray("choices")?.optJSONObject(0)
                                    ?.optJSONObject("delta")?.optString("content", "").orEmpty()
                            }.getOrDefault("")
                            if (delta.isNotEmpty()) { answer.append(delta); trySend(delta) }
                        }
                        close()
                    } catch (e: IOException) {
                        if (!call.isCanceled()) close(VoiceBrainException("回复中断：${e.message}")) else close()
                    }
                }
            }
        })
        awaitClose {
            call.cancel()
            // Keep what was actually produced, so a barge-in follow-up has context.
            if (answer.isNotEmpty()) synchronized(history) {
                history += "user" to userText
                history += "assistant" to answer.toString()
                while (history.size > maxHistory) history.removeAt(0)
            }
        }
    }.flowOn(Dispatchers.IO)

    companion object {
        val http: OkHttpClient by lazy {
            OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
        }

        const val DEFAULT_SYSTEM_PROMPT =
            "你是 Omega，正在用语音和用户对话。你的回答会被直接朗读出来，所以：" +
                "用简体中文口语；先给答案，一般一到三句话；不要用 Markdown、列表、表格、代码块或表情；" +
                "数字和单位写成能直接读出来的形式；不知道就直说不知道，不编造。"
    }
}

class VoiceBrainException(message: String) : Exception(message)

/** Snapshot of the newest assistant message in the app's chat pipeline. */
data class AssistantSnapshot(val id: String, val text: String, val done: Boolean, val error: String? = null)

/**
 * Adapter for the app's full agent/chat pipeline (ChatViewModel): tools, memory,
 * soul and the chosen provider all apply. The integration supplies:
 *  - [submit]: hand the text to the chat (e.g. `vm.sendMessage(text)`)
 *  - [latest]: a flow of the newest assistant message, or null if none
 *  - [stop]:   stop the running turn (e.g. `vm.stopByUser()`)
 * Deltas are derived by diffing successive snapshots of the new message.
 */
class ChatPipelineBrain(
    override val label: String,
    private val submit: (String) -> Unit,
    private val latest: Flow<AssistantSnapshot?>,
    private val currentId: () -> String?,
    private val stop: () -> Unit,
) : VoiceBrain {
    override fun reply(userText: String): Flow<String> = flow {
        val before = currentId()
        submit(userText)
        var sent = 0
        var finished = false
        try {
            emitAll(
                latest.filterNotNull().transformWhile { snap ->
                    if (snap.id == before) return@transformWhile true
                    snap.error?.let { throw VoiceBrainException(it) }
                    // Only append-only growth is spoken; a rewritten prefix (rare) is skipped, not re-read.
                    if (snap.text.length > sent) { emit(snap.text.substring(sent)); sent = snap.text.length }
                    if (snap.done) { finished = true; false } else true
                },
            )
        } finally {
            if (!finished) stop()
        }
    }
}

/** Waits until the given flow yields a non-null value; small helper for integration code. */
suspend fun <T> Flow<T?>.awaitValue(): T = filterNotNull().first()
