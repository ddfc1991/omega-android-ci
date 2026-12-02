package com.omegabot.core

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.UUID

/**
 * [omegabot] magpie model gateway (github.com/yetone/magpie, MIT).
 * A local/VPS gateway that speaks OpenAI Chat Completions / Responses,
 * Anthropic Messages and Gemini. Default http://127.0.0.1:3425/v1 (e.g. in
 * Termux on the phone). Detected via GET /api/hello → {"name":"magpie",...};
 * models from GET /v1/models; used as an OpenAI-compatible provider.
 */
object Magpie {
    const val DEFAULT_URL = "http://127.0.0.1:3425/v1"
    const val LABEL = "magpie"

    data class Hello(val ok: Boolean, val version: String?, val raw: String?, val error: String?)

    fun isMagpie(inst: ProviderInstance): Boolean = inst.label.equals(LABEL, true) || inst.label.startsWith("magpie", true)

    /** "http://host:3425/v1" → "http://host:3425" */
    fun root(url: String): String = url.trim().trimEnd('/').removeSuffix("/v1").trimEnd('/')

    suspend fun hello(url: String, key: String?): Hello = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(root(url) + "/api/hello").apply { if (!key.isNullOrBlank()) header("Authorization", "Bearer $key") }.build()
            OmegaLlm.http.newCall(req).execute().use { r ->
                val body = r.body?.string().orEmpty()
                val j = runCatching { JSONObject(body) }.getOrNull()
                if (r.isSuccessful && j?.optString("name")?.equals("magpie", true) == true) Hello(true, j.optString("version").ifEmpty { null }, body.take(300), null)
                else Hello(false, null, body.take(300), "HTTP ${r.code}：不是 magpie 网关")
            }
        }.getOrElse { Hello(false, null, null, OmegaErrors.zh(it)) }
    }

    /**
     * One model as magpie's `/v1/models` row gives it (gateway.go modelObject + modelRows):
     * `owned_by`, `display_name`, `magpie_label`, `context_length`, `reasoning`,
     * `modalities.input`, and `pricing` (USD per token, OpenRouter style) — pricing is only
     * told to this computer or a shared gateway key, so it is often absent. Absent = null,
     * never guessed.
     */
    data class ModelInfo(
        val id: String,
        val owner: String?,
        val displayName: String?,
        val label: String?,
        val contextLength: Int?,
        /** USD per 1M tokens. */
        val promptPerM: Double?,
        val completionPerM: Double?,
        val reasoning: Boolean,
        val vision: Boolean,
    ) {
        /** The provider prefix of a "provider/model" id, else owned_by. */
        val group: String get() = id.substringBefore('/', "").ifEmpty { owner.orEmpty() }.ifEmpty { "其他" }
        val cleanName: String get() = (displayName?.takeIf { it.isNotBlank() } ?: id.substringAfterLast('/')).removeSuffix(":free")
        val priced: Boolean get() = promptPerM != null && completionPerM != null
        val free: Boolean get() = id.endsWith(":free", true) || (priced && promptPerM == 0.0 && completionPerM == 0.0)
    }

    data class ModelList(val models: List<ModelInfo>, val latencyMs: Long, val error: String?)

    suspend fun models(url: String, key: String?): ModelList = withContext(Dispatchers.IO) {
        val t0 = System.nanoTime()
        runCatching {
            val req = Request.Builder().url(root(url) + "/v1/models").apply { if (!key.isNullOrBlank()) header("Authorization", "Bearer $key") }.build()
            OmegaLlm.http.newCall(req).execute().use { r ->
                val ms = (System.nanoTime() - t0) / 1_000_000
                val body = r.body?.string().orEmpty()
                if (!r.isSuccessful) return@use ModelList(emptyList(), ms, if (r.code == 401 || r.code == 403) "HTTP ${r.code}：密钥不对或没有权限" else "HTTP ${r.code}")
                val arr = JSONObject(body).optJSONArray("data") ?: return@use ModelList(emptyList(), ms, null)
                val out = (0 until arr.length()).mapNotNull { i ->
                    val m = arr.optJSONObject(i) ?: return@mapNotNull null
                    val id = m.optString("id").takeIf { it.isNotEmpty() } ?: return@mapNotNull null
                    val pr = m.optJSONObject("pricing")
                    fun perM(k: String): Double? = pr?.optString(k, "")?.toDoubleOrNull()?.takeIf { it >= 0 }?.let { it * 1_000_000.0 }
                    val ctxLen = listOf("context_length", "context_window", "max_input_tokens").firstNotNullOfOrNull { k -> m.optInt(k, 0).takeIf { it > 0 } }
                    val inputs = m.optJSONObject("modalities")?.optJSONArray("input")
                    val vision = inputs != null && (0 until inputs.length()).any { inputs.optString(it).equals("image", true) }
                    ModelInfo(
                        id = id,
                        owner = m.optString("owned_by").ifEmpty { null },
                        displayName = m.optString("display_name").ifEmpty { null },
                        label = m.optString("magpie_label").ifEmpty { null },
                        contextLength = ctxLen,
                        promptPerM = perM("prompt"),
                        completionPerM = perM("completion"),
                        reasoning = m.optBoolean("reasoning", false),
                        vision = vision,
                    )
                }
                ModelList(out, ms, null)
            }
        }.getOrElse { ModelList(emptyList(), (System.nanoTime() - t0) / 1_000_000, it.message ?: it.javaClass.simpleName) }
    }

    /** Today's per-model usage as magpie itself counted it: GET /v1/magpie/usage?period=today. */
    data class ModelUsage(val calls: Int, val errors: Int, val costUsd: Double, val tokens: Long, val avgTtftMs: Long?)
    data class UsageToday(val calls: Int, val costUsd: Double, val avgTtftMs: Long?, val byModel: Map<String, ModelUsage>)

    /**
     * Read-only; magpie answers it only to this computer or a key it is shared with (403 otherwise,
     * gateway/usage_api.go). Returns null data + a plain reason when it is not readable.
     */
    suspend fun usageToday(url: String, key: String?): Pair<UsageToday?, String?> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(root(url) + "/v1/magpie/usage?period=today").apply { if (!key.isNullOrBlank()) header("Authorization", "Bearer $key") }.build()
            OmegaLlm.http.newCall(req).execute().use { r ->
                if (r.code == 403) return@use null to "网关只把用量告诉本机或共享密钥"
                if (r.code == 404) return@use null to "这个版本的网关没有用量接口"
                if (!r.isSuccessful) return@use null to "用量读取失败：HTTP ${r.code}"
                val j = JSONObject(r.body?.string().orEmpty())
                fun ttft(o: JSONObject): Long? { val n = o.optInt("timed", 0); val t = o.optLong("ttft_ms", 0); return if (n > 0 && t > 0) t / n else null }
                val by = HashMap<String, ModelUsage>()
                val arr = j.optJSONArray("models")
                for (i in 0 until (arr?.length() ?: 0)) {
                    val o = arr!!.optJSONObject(i) ?: continue
                    val u = ModelUsage(o.optInt("calls"), o.optInt("errors"), o.optDouble("cost", 0.0),
                        o.optLong("input") + o.optLong("output"), ttft(o))
                    val prov = o.optString("provider"); val model = o.optString("model"); val id = o.optString("id")
                    listOf(id, model, if (prov.isNotEmpty() && model.isNotEmpty()) "$prov/$model" else "").filter { it.isNotEmpty() }.distinct().forEach { k ->
                        by.merge(k, u) { a, b -> ModelUsage(a.calls + b.calls, a.errors + b.errors, a.costUsd + b.costUsd, a.tokens + b.tokens, a.avgTtftMs ?: b.avgTtftMs) }
                    }
                }
                UsageToday(j.optInt("calls"), j.optDouble("cost", 0.0), ttft(j), by) to null
            }
        }.getOrElse { null to (it.message ?: it.javaClass.simpleName) }
    }

    /** A real one-token chat completion through the gateway; returns the round-trip in ms. */
    suspend fun ping(url: String, key: String?, model: String): Result<Long> = withContext(Dispatchers.IO) {
        runCatching {
            val body = JSONObject().put("model", model).put("max_tokens", 1).put("stream", false)
                .put("messages", org.json.JSONArray().put(JSONObject().put("role", "user").put("content", "ping")))
            val req = Request.Builder().url(root(url) + "/v1/chat/completions")
                .header("Authorization", "Bearer ${key?.takeIf { it.isNotBlank() } ?: "magpie"}")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            val t0 = System.nanoTime()
            OmegaLlm.http.newCall(req).execute().use { r ->
                val ms = (System.nanoTime() - t0) / 1_000_000
                if (!r.isSuccessful) error("HTTP ${r.code}：" + r.body?.string().orEmpty().take(120))
                ms
            }
        }
    }

    fun savedKey(ctx: Context): String? = existing(ctx)?.let { inst ->
        runCatching { (ctx.applicationContext as MinisApp).providerRepository.loadApiKey(inst.id) }.getOrNull()?.takeIf { it.isNotBlank() && it != "magpie" }
    }

    fun mask(key: String?): String = when {
        key.isNullOrBlank() -> "未设置"
        key.length <= 8 -> "••••"
        else -> key.take(3) + "••••" + key.takeLast(4)
    }

    fun existing(ctx: Context): ProviderInstance? =
        (ctx.applicationContext as? MinisApp)?.providerRepositoryOrNull?.config?.value?.instances?.firstOrNull { isMagpie(it) }

    /** Create or update the magpie provider instance and pull its model list. */
    suspend fun save(ctx: Context, url: String, key: String?): Result<ProviderInstance> = withContext(Dispatchers.IO) {
        runCatching {
            val repo = (ctx.applicationContext as MinisApp).providerRepository
            val base = root(url)
            val prev = existing(ctx)
            // [omega 1.0.5] magpie is only ever added as a provider after its /api/hello answers.
            if (prev == null) {
                val h = hello(url, key)
                if (!h.ok) throw IllegalStateException("magpie 网关没有响应（${h.error?.let { OmegaErrors.zh(it) } ?: "未知原因"}），没有添加。先在手机（Termux）或 VPS 上启动 magpie 再连接")
            }
            val inst = if (prev != null) {
                prev.customBaseURL = base; prev.appendV1Suffix = true; prev.isEnabled = true
                repo.updateInstance(prev); prev
            } else {
                ProviderInstance(
                    id = UUID.randomUUID().toString(), label = LABEL, providerType = ProviderType.openAI,
                    credentialType = ProviderCredential.apiKey, customBaseURL = base, appendV1Suffix = true,
                ).also { repo.addInstance(it) }
            }
            repo.saveApiKey(inst.id, key?.takeIf { it.isNotBlank() } ?: "magpie")
            OmegaControl.p(ctx).edit().putString("magpie_url", url.trim()).apply()
            runCatching { repo.refreshModels(inst, forceRefresh = true) }
            inst
        }
    }

    fun savedUrl(ctx: Context): String = OmegaControl.p(ctx).getString("magpie_url", null) ?: existing(ctx)?.customBaseURL?.let { "$it/v1" } ?: DEFAULT_URL
}
