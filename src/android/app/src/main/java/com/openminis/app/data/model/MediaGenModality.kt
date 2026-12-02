package com.openminis.app.data.model

/**
 * [omegabot 1.0.7] Name-based inference for media GENERATION models.
 *
 * Gateways such as Agnes AI (apihub.agnes-ai.com), UnoRouter, magpie or any
 * OpenAI-compatible relay return bare ids from /v1/models with no modality
 * info, and models.dev does not catalogue most image/video generators. Their
 * outputModalities therefore stayed null → the app read them as plain text
 * chat models: the image tool never routed them to /v1/images/generations,
 * `model_use list --modality image_output` hid them, and the picker gave them
 * no badge (real-phone report: agnes-image-2.1-flash / -2.0-flash, 2026-12-03).
 *
 * Only consulted when the model declares NO modality at all (own list and
 * models.dev both empty) — a catalogued model is never re-classified.
 * Returns (inputs, outputs) or null when the id doesn't look like a generator.
 */
object MediaGenModality {

    private val SPLIT = Regex("[-_/.: ]+")

    /** Whole tokens that mark an image generator. */
    private val IMAGE_TOKENS = setOf(
        "image", "images", "imagen", "dall", "dalle", "flux", "sdxl", "sd3", "sd", "seedream",
        "midjourney", "mj", "kolors", "cogview", "wanx", "recraft", "ideogram", "hidream",
        "jimeng", "txt2img", "t2i", "img2img", "stable", "playground", "nano", "banana",
    )

    /** Substrings that mark an image generator even when glued to other text. */
    private val IMAGE_SUBSTRINGS = listOf(
        "gpt-image", "dall-e", "dalle", "imagen", "stable-diffusion", "seedream", "flux",
        "qwen-image", "hunyuan-image", "-image-", "image-gen", "nano-banana", "cogview", "wanx",
    )

    /** Ids that contain an image token but are image UNDERSTANDING models. */
    private val NOT_GENERATOR = listOf("vision", "-vl", "vl-", "ocr", "embedding", "embed", "caption", "understand")

    private val VIDEO_TOKENS = setOf(
        "video", "videos", "sora", "veo", "veo2", "veo3", "kling", "seedance", "hailuo", "vidu",
        "t2v", "i2v", "runway", "pika", "hunyuanvideo", "cogvideox",
    )

    fun isImageGenerator(id: String, displayName: String = ""): Boolean {
        val hay = "$id $displayName".lowercase()
        if (NOT_GENERATOR.any { hay.contains(it) }) return false
        val tokens = hay.split(SPLIT).filter { it.isNotEmpty() }.toSet()
        // "stable" / "nano" / "sd" / "mj" alone are too generic — need a partner token.
        val strong = tokens.any { it in IMAGE_TOKENS && it !in setOf("stable", "nano", "banana", "sd", "mj", "playground") }
        val pair = ("stable" in tokens && "diffusion" in tokens) || ("nano" in tokens && "banana" in tokens) ||
            ("sd" in tokens && tokens.any { it.startsWith("xl") || it.matches(Regex("\\d+(\\.\\d+)?")) })
        return strong || pair || IMAGE_SUBSTRINGS.any { hay.contains(it) }
    }

    fun isVideoGenerator(id: String, displayName: String = ""): Boolean {
        val hay = "$id $displayName".lowercase()
        if (hay.contains("understand") || hay.contains("-vl")) return false
        val tokens = hay.split(SPLIT).filter { it.isNotEmpty() }.toSet()
        return tokens.any { it in VIDEO_TOKENS } || Regex("wan2\\.?\\d").containsMatchIn(hay)
    }

    /** (inputs, outputs) for an undeclared generator, else null. Video wins over image
     *  for ids like "agnes-video-2.5". Inputs stay text-only so a generator never
     *  joins a Vision Group (hasImageInput) as if it could read images. */
    fun infer(id: String, displayName: String = ""): Pair<List<String>, List<String>>? = when {
        isVideoGenerator(id, displayName) -> listOf("text") to listOf("video")
        isImageGenerator(id, displayName) -> listOf("text") to listOf("image")
        else -> null
    }
}
