package com.omegabot.core

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.data.model.ProviderCredential
import com.openminis.app.data.model.ProviderInstance
import com.openminis.app.data.model.ProviderType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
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
        }.getOrElse { Hello(false, null, null, it.message ?: it.javaClass.simpleName) }
    }

    suspend fun models(url: String, key: String?): List<String> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder().url(root(url) + "/v1/models").apply { if (!key.isNullOrBlank()) header("Authorization", "Bearer $key") }.build()
            OmegaLlm.http.newCall(req).execute().use { r ->
                val j = JSONObject(r.body?.string().orEmpty())
                val arr = j.optJSONArray("data") ?: return@use emptyList()
                (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("id")?.takeIf { s -> s.isNotEmpty() } }
            }
        }.getOrDefault(emptyList())
    }

    fun existing(ctx: Context): ProviderInstance? =
        (ctx.applicationContext as? MinisApp)?.providerRepositoryOrNull?.config?.value?.instances?.firstOrNull { isMagpie(it) }

    /** Create or update the magpie provider instance and pull its model list. */
    suspend fun save(ctx: Context, url: String, key: String?): Result<ProviderInstance> = withContext(Dispatchers.IO) {
        runCatching {
            val repo = (ctx.applicationContext as MinisApp).providerRepository
            val base = root(url)
            val prev = existing(ctx)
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
