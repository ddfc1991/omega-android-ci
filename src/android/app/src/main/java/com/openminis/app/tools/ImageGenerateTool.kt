package com.openminis.app.tools

import android.content.Context
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.data.model.ModelEntry
import com.openminis.app.data.repository.ProviderRepository
import org.json.JSONObject

/**
 * [omegabot 1.0.7] `image_generate` — first-class image generation tool.
 *
 * Before 1.0.7 the only way to make an image was a 4-step shell dance
 * (`minis-model-use list` → write JSON → `run` → paste markdown) against a model
 * list that was empty by default, so on a real phone the assistant answered with
 * instructions ("open Minis → Settings → Model Groups…", invented model names,
 * "use this Midjourney prompt yourself") instead of an image.
 *
 * This tool picks the user's own image model (saved 生图模型 pref → otherwise the best
 * added image generator, e.g. agnes-image-2.1-flash), calls it through the same
 * ModelUseOffloadHandler path (Images API, Agnes quirks, b64/url decoding, session
 * attachments dir) and returns ready markdown. With no image model it returns an
 * actionable message carrying a [去配置](minis://settings/providers) link.
 */
object ImageGenerateTool {
    const val NAME = "image_generate"
    const val PREFS = "omega_ui"
    const val PREF_KEY = "image_model_entry"
    const val SETTINGS_LINK = "minis://settings/providers"

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Generate an image from a text prompt (optionally from reference images) with the user's own image model, and get back markdown that shows it in the chat. " +
            "Call this IMMEDIATELY whenever the user asks to draw / paint / generate / design a picture, poster, avatar, wallpaper, logo, illustration (画/生成/做一张图/海报/头像/壁纸). " +
            "Do NOT ask the user to choose a model, do NOT tell them to generate it in another app, and do NOT invent model names — the tool picks the right model itself. " +
            "After it succeeds, put the returned `markdown` line in your reply verbatim. If it reports no image model, relay its message including the 去配置 link.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary shown to the user, in the user's language (e.g. '生成橘猫插画')."),
            "prompt" to AgentToolParam("string", "Detailed image prompt: subject, scene, style, lighting, composition. Write it in the language the image model handles best (English is safe); keep any text that must appear in the image verbatim."),
            "size" to AgentToolParam("string", "Optional. '1024x1024' style pixels, or a tier like '1K'/'2K' for models that use tiers. Omit for the model default."),
            "ratio" to AgentToolParam("string", "Optional aspect ratio such as '1:1', '3:4', '16:9', '9:16'."),
            "n" to AgentToolParam("integer", "Optional number of images (1-4, default 1)."),
            "reference_images" to AgentToolParam("string", "Optional. Comma-separated /var/minis/... paths or minis:// URLs of images to edit or use as references."),
            "model" to AgentToolParam("string", "Optional. Only when the user explicitly names one of THEIR image models; otherwise omit."),
        ),
        required = listOf("tool_title", "prompt"),
        propertyOrdering = listOf("tool_title", "prompt", "size", "ratio", "n", "reference_images", "model"),
    )

    fun preferredEntryId(ctx: Context): String? =
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(PREF_KEY, null)

    fun setPreferredEntryId(ctx: Context, id: String?) {
        ctx.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(PREF_KEY, id).apply()
    }

    /** Short line for the system prompt so the model never guesses names. */
    fun promptLine(ctx: Context, repo: ProviderRepository): String {
        val list = runCatching { repo.imageGenerationEntries(preferredEntryId(ctx)) }.getOrDefault(emptyList())
        return if (list.isEmpty()) "none configured (image_generate will return a 去配置 link)"
        else list.take(6).joinToString(", ") { it.model.id }
    }

    fun noModelMessage(): String =
        "NO_IMAGE_MODEL: 用户还没有可用的生图模型。请用中文告诉用户：在 OmegaBot「我的 › 模型与服务商」添加一个支持生图的服务商并加入它的生图模型" +
            "（例如 Agnes AI 的 agnes-image-2.1-flash，或 OpenAI 兼容服务的 gpt-image-1 / dall-e-3 / flux 等），添加后直接再说一次即可，" +
            "并附上这个可点的链接：[去配置]($SETTINGS_LINK)。不要编造模型名，不要让用户去别的 App 生成。"

    fun execute(
        ctx: Context,
        repo: ProviderRepository,
        sessionId: String?,
        argsJson: String,
    ): ToolExecutionResult {
        val args = runCatching { JSONObject(argsJson) }.getOrElse { JSONObject() }
        val title = args.optString("tool_title", "生成图片").ifBlank { "生成图片" }
        val prompt = args.optString("prompt", "").trim()
        if (prompt.isEmpty()) return ToolExecutionResult("Error: 'prompt' is required", false, toolTitle = title)

        val candidates = repo.imageGenerationEntries(preferredEntryId(ctx))
        val wanted = args.optString("model", "").trim()
        val entry: ModelEntry = (if (wanted.isNotEmpty()) candidates.firstOrNull {
            it.model.id.equals(wanted, true) || it.model.displayName.equals(wanted, true)
        } else null) ?: candidates.firstOrNull()
            ?: return ToolExecutionResult(noModelMessage(), false, toolTitle = title)

        val input = JSONObject().put("prompt", prompt)
        args.optString("size", "").takeIf { it.isNotBlank() }?.let { input.put("size", it) }
        args.optString("ratio", "").takeIf { it.isNotBlank() }?.let { input.put("ratio", it) }
        val n = args.optInt("n", 1).coerceIn(1, 4)
        if (n > 1) input.put("n", n)
        val refs = args.optString("reference_images", "").split(',').map { it.trim() }.filter { it.isNotEmpty() }
        if (refs.isNotEmpty()) {
            val content = org.json.JSONArray().put(JSONObject().put("type", "text").put("text", prompt))
            refs.forEach { r -> content.put(JSONObject().put("type", "image_url").put("image_url", JSONObject().put("url", r))) }
            input.put("messages", org.json.JSONArray().put(JSONObject().put("role", "user").put("content", content)))
        }

        val handler = com.openminis.app.sandbox.offload.ModelUseOffloadHandler(ctx, repo)
        val res = handler.runForTool(sessionId, entry.id, null, input.toString())
        val out = runCatching { JSONObject(res.output.trim()) }.getOrNull()
        val label = repo.instance(entry.providerInstanceId)?.label.orEmpty()
        if (res.exitCode != 0 || out == null || !out.has("markdown")) {
            val msg = out?.optString("message")?.ifBlank { null } ?: res.output.take(1500)
            return ToolExecutionResult(
                "IMAGE_FAILED model=${entry.model.id} provider=$label\n$msg\n" +
                    "Tell the user in Chinese that generation failed and the reason above (e.g. key invalid, quota, content policy, network). " +
                    "If it looks like a configuration problem, add the link [检查模型与服务商]($SETTINGS_LINK). Do not claim an image exists.",
                false, toolTitle = title,
            )
        }
        val md = out.optString("markdown")
        val firstPath = out.optJSONArray("media_files")?.optJSONObject(0)?.optString("path")
        val hostFile = firstPath?.let { p ->
            sessionId?.let { java.io.File(ctx.filesDir, "minis-sessions/$it/" + p.removePrefix("/var/minis/")) }
        }?.takeIf { it.isFile }
        return ToolExecutionResult(
            "OK model=${entry.model.id} provider=$label\nmarkdown:\n$md\n" +
                "Put the markdown line above in your reply exactly as-is so the user sees the image, then one short sentence. " +
                (out.optString("text").takeIf { it.isNotBlank() }?.let { "Revised prompt: $it" } ?: ""),
            true,
            toolTitle = title,
            imageFilePath = hostFile?.absolutePath,
            imageLinuxPath = firstPath,
        )
    }
}
