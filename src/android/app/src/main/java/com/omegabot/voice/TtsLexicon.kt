package com.omegabot.voice

/**
 * [omega-voice] Brand-name pronunciation fixes applied before TTS. sherpa-onnx exposes no
 * per-word pronunciation hook for MeloTTS beyond its bundled lexicon.txt, so we rewrite the
 * text: English names the models misread ("Claude" read as "cloud") become a Chinese
 * transliteration or spelled-out letters. Whole-word, case-insensitive; runs locally.
 */
object TtsLexicon {
    private val entries: List<Pair<Regex, String>> = listOf(
        "ChatGPT" to "Chat G P T",
        "OpenAI" to "Open A I",
        "Claude" to "克劳德",
        "Gemini" to "杰米奈",
        "DeepSeek" to "深度求索",
        "Qwen" to "通义千问",
        "GPT" to "G P T",
        "LLM" to "L L M",
        "API" to "A P I",
        "iOS" to "i O S",
        "OmegaBot" to "Omega Bot",
    ).map { (k, v) -> Regex("(?i)(?<![A-Za-z])" + Regex.escape(k) + "(?![A-Za-z])") to v }

    fun normalize(text: String): String {
        var out = text
        for ((re, v) in entries) out = re.replace(out, Regex.escapeReplacement(v))
        return out
    }
}
