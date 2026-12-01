package com.omegabot.core

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

/**
 * [omegabot] Small OpenAI-compatible client used by the proactive engine and
 * the planner. Prefers the magpie gateway instance, then any enabled
 * OpenAI-compatible provider that has a key. Full agent runs still go through
 * the app's own agent loop (ScheduledAgentRunner).
 */
object OmegaLlm {
    data class Endpoint(val baseV1: String, val key: String, val model: String, val label: String)

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(15, TimeUnit.SECONDS).readTimeout(120, TimeUnit.SECONDS).build()
    }

    private val compatTypes = setOf(ProviderType.openAI, ProviderType.openRouter, ProviderType.xAI, ProviderType.kimiCode, ProviderType.openAIResponses)

    fun baseV1(inst: ProviderInstance): String? {
        val custom = inst.customBaseURL?.trim()?.trimEnd('/')?.takeIf { it.isNotEmpty() }
        if (custom != null) return if (inst.appendV1Suffix && !custom.endsWith("/v1")) "$custom/v1" else custom
        return when (inst.providerType) {
            ProviderType.openAI, ProviderType.openAIResponses -> "https://api.openai.com/v1"
            ProviderType.openRouter -> "https://openrouter.ai/api/v1"
            ProviderType.xAI -> "https://api.x.ai/v1"
            ProviderType.kimiCode -> "https://api.kimi.com/coding/v1"
            else -> null
        }
    }

    fun endpoint(ctx: Context, prefer: String? = null): Endpoint? {
        val app = ctx.applicationContext as? MinisApp ?: return null
        val repo = app.providerRepositoryOrNull ?: return null
        // [omega 1.0.4] An explicit model (the planner's own default) wins when some enabled
        // OpenAI-compatible instance still lists it; otherwise fall through to the usual choice.
        if (prefer != null) runCatching {
            val inst = repo.config.value.instances.filter { it.isEnabled && it.providerType in compatTypes }
                .sortedBy { if (Magpie.isMagpie(it)) 0 else 1 }
                .firstOrNull { i -> repo.entriesFor(i.id).any { it.baseModel.id == prefer } }
            if (inst != null) {
                val base = baseV1(inst)
                val key = runCatching { repo.loadApiKey(inst.id) }.getOrNull().orEmpty()
                if (base != null && (key.isNotEmpty() || Magpie.isMagpie(inst))) return Endpoint(base, key.ifEmpty { "magpie" }, prefer, inst.label)
            }
        }
        // [omegabot 1.0.3] Router: the proactive engine uses the cheap / fast model of the auto group
        // (unless the user pinned a proactive model in 主动引擎).
        if (OmegaControl.proactiveModel(ctx) == null) runCatching {
            val e = OmegaRouter.quickEntry(ctx)
            val inst = e?.let { repo.instance(it.providerInstanceId) }
            if (e != null && inst != null && inst.isEnabled && inst.providerType in compatTypes) {
                val base = baseV1(inst)
                val key = runCatching { repo.loadApiKey(inst.id) }.getOrNull().orEmpty()
                if (base != null && (key.isNotEmpty() || Magpie.isMagpie(inst))) return Endpoint(base, key.ifEmpty { "magpie" }, e.model.id, inst.label)
            }
        }
        val insts = repo.config.value.instances.filter { it.isEnabled && it.providerType in compatTypes }
        val ordered = insts.sortedBy { if (Magpie.isMagpie(it)) 0 else 1 }
        for (inst in ordered) {
            val base = baseV1(inst) ?: continue
            val key = runCatching { repo.loadApiKey(inst.id) }.getOrNull().orEmpty()
            if (key.isEmpty() && !Magpie.isMagpie(inst)) continue
            val model = OmegaControl.proactiveModel(ctx)?.takeIf { m -> repo.entriesFor(inst.id).any { it.baseModel.id == m } }
                ?: repo.firstModelId(inst.id) ?: continue
            return Endpoint(base, key.ifEmpty { "magpie" }, model, inst.label)
        }
        return null
    }

    /** One chat completion; returns the assistant text. */
    suspend fun complete(ctx: Context, system: String, user: String, json: Boolean = true, maxTokens: Int = 1200, model: String? = null): String = withContext(Dispatchers.IO) {
        val ep = endpoint(ctx, model) ?: throw IllegalStateException("没有可用的模型：请在 AI 网关添加 magpie 或一个 OpenAI 兼容服务")
        val body = JSONObject()
            .put("model", ep.model)
            .put("temperature", 0.3)
            .put("max_tokens", maxTokens)
            .put("messages", JSONArray().put(JSONObject().put("role", "system").put("content", system)).put(JSONObject().put("role", "user").put("content", user)))
        if (json) body.put("response_format", JSONObject().put("type", "json_object"))
        fun call(b: JSONObject): okhttp3.Response = http.newCall(
            Request.Builder().url(ep.baseV1 + "/chat/completions")
                .header("Authorization", "Bearer ${ep.key}")
                .post(b.toString().toRequestBody("application/json".toMediaType())).build()
        ).execute()
        var r = call(body)
        if (!r.isSuccessful && json && r.code == 400) { r.close(); body.remove("response_format"); r = call(body) }
        r.use {
            val txt = it.body?.string().orEmpty()
            if (!it.isSuccessful) throw IllegalStateException("HTTP ${it.code}: ${txt.take(200)}")
            JSONObject(txt).getJSONArray("choices").getJSONObject(0).getJSONObject("message").optString("content")
        }
    }

    /** Extract the first JSON object from a model reply. */
    fun parseJson(s: String): JSONObject? {
        val start = s.indexOf('{'); val end = s.lastIndexOf('}')
        if (start < 0 || end <= start) return null
        return runCatching { JSONObject(s.substring(start, end + 1)) }.getOrNull()
    }
}
