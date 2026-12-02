package com.omegabot.voice

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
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
    /** [omega 1.0.5] Chinese note about the last turn (e.g. a fallback to another model), or null. */
    val notice: String? get() = null
    fun reply(userText: String): Flow<String>
    /** Forget context (a new voice session starts). */
    fun reset() {}
}

/** An OpenAI-compatible endpoint (magpie, OpenAI, OpenRouter, …). Same shape as com.omegabot.core.OmegaLlm.Endpoint. */
data class VoiceEndpoint(val baseV1: String, val key: String, val model: String, val label: String) {
    /** "deepseek-chat（DeepSeek）" — what the voice header shows. */
    val display: String get() = if (label.isBlank() || label.equals(model, true)) model else "$model（$label）"
}

/**
 * [omega 1.0.5] Streams `/chat/completions` (`stream: true`) from the first reachable endpoint of
 * [resolve]'s ordered list (the integration puts the text-chat model first and never magpie by
 * default). When a candidate cannot be reached before any text arrived, the next one is tried and
 * [notice] says so in Chinese. Keeps a short rolling history so follow-ups work.
 */
class OpenAiCompatBrain(
    private val resolve: suspend () -> List<VoiceEndpoint>,
    private val describe: () -> String? = { null },
    private val systemPrompt: String = DEFAULT_SYSTEM_PROMPT,
    private val maxHistory: Int = 12,
) : VoiceBrain {

    @Volatile private var lastUsed: VoiceEndpoint? = null
    @Volatile private var lastNotice: String? = null
    override val label: String get() = lastUsed?.display ?: describe() ?: "未配置模型"
    override val notice: String? get() = lastNotice

    private val history = ArrayList<Pair<String, String>>() // role, content

    override fun reset() = synchronized(history) { history.clear() }

    override fun reply(userText: String): Flow<String> = flow {
        lastNotice = null
        val candidates = resolve()
        if (candidates.isEmpty()) throw VoiceBrainException("没有可用的对话模型。请在「我 → 服务商」添加一个能用的模型（并在文字对话里用过一次），语音会自动用同一个模型。")
        val messages = JSONArray().put(JSONObject().put("role", "system").put("content", systemPrompt))
        synchronized(history) {
            history.takeLast(maxHistory).forEach { (r, c) -> messages.put(JSONObject().put("role", r).put("content", c)) }
        }
        messages.put(JSONObject().put("role", "user").put("content", userText))
        val skipped = ArrayList<String>()
        val answer = StringBuilder()
        var lastError: String? = null
        var served = false
        try {
            for (ep in candidates) {
                val body = JSONObject().put("model", ep.model).put("stream", true).put("temperature", 0.5).put("messages", messages)
                val req = Request.Builder()
                    .url(ep.baseV1.trimEnd('/') + "/chat/completions")
                    .header("Authorization", "Bearer ${ep.key}")
                    .header("Accept", "text/event-stream")
                    .post(body.toString().toRequestBody("application/json".toMediaType()))
                    .build()
                val call = http.newCall(req)
                val job = currentCoroutineContext()[Job]
                val handle = job?.invokeOnCompletion { call.cancel() }
                try {
                    val r = try { call.execute() } catch (e: IOException) {
                        if (call.isCanceled()) throw CancellationException("barge-in")
                        lastError = "连不上 ${ep.display}：${zhNet(e, ep.baseV1)}"
                        skipped += ep.display; continue
                    }
                    r.use {
                        if (!r.isSuccessful) {
                            lastError = "${ep.display} 返回错误：${zhHttp(r.code)}"
                            skipped += ep.display; return@use
                        }
                        if (skipped.isNotEmpty()) lastNotice = "${skipped.joinToString("、")} 连不上，这次改用 ${ep.display} 回答"
                        lastUsed = ep; served = true
                        val src = r.body?.source() ?: throw VoiceBrainException("${ep.display} 返回了空内容，请稍后再试或在「我 → 服务商」换一个模型")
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
                                if (delta.isNotEmpty()) { answer.append(delta); emit(delta) }
                            }
                        } catch (e: IOException) {
                            if (call.isCanceled()) throw CancellationException("barge-in")
                            throw VoiceBrainException("回复中断：${zhNet(e, ep.baseV1)}。再说一次即可重试")
                        }
                    }
                    if (served) return@flow
                } finally { handle?.dispose() }
            }
            throw VoiceBrainException((lastError ?: "所有模型都连不上") + "。请在「我 → 服务商」检查这个模型，或在文字对话里换一个能用的模型，语音会跟着用。")
        } finally {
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
            OkHttpClient.Builder().connectTimeout(8, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
        }

        fun zhNet(e: Throwable, base: String): String {
            val hp = Regex("""https?://([^/]+)""").find(base)?.groupValues?.get(1) ?: base
            return when (e) {
                is java.net.ConnectException -> "$hp 拒绝连接（那边的服务没有运行）"
                is java.net.SocketTimeoutException -> "连接 $hp 超时（网络慢或服务没响应）"
                is java.net.UnknownHostException -> "无法解析 $hp（检查网络或地址）"
                is javax.net.ssl.SSLException -> "和 $hp 建立安全连接失败（证书或代理问题）"
                else -> "网络错误（${e.javaClass.simpleName}）"
            }
        }

        fun zhHttp(code: Int): String = when (code) {
            401 -> "密钥无效或已过期（HTTP 401）"
            403 -> "没有权限使用这个模型（HTTP 403）"
            404 -> "地址或模型不存在（HTTP 404）"
            429 -> "请求太频繁或额度用完（HTTP 429）"
            in 500..599 -> "服务端出错（HTTP $code）"
            else -> "HTTP $code"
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
