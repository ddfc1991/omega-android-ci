package com.omegabot.voice

import android.os.Build
import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.KeywordSpotter
import com.k2fsa.sherpa.onnx.KeywordSpotterConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig
import java.io.File

/**
 * [omega-voice] Turns a wake phrase into the token lines the zh-en keyword
 * spotter expects: pinyin initials + tone-marked finals for Han characters,
 * ARPAbet phones (from the model's own en.phone) for English words.
 *
 *   你好欧米茄  →  "n ǐ h ǎo ōu m ǐ q ié @你好欧米茄"
 *
 * The default 「你好 Omega」 is a set of variants ([DEFAULT_LINES]): Chinese
 * speakers say Omega as 欧米茄 / 欧米伽, and in host tests (sherpa-onnx 2.0.3,
 * synthetic Matcha + Kokoro voices) only the pinyin variants fired; the English
 * ARPAbet line never did. A shorter keyword that is a prefix of a longer one
 * (e.g. 你好) fires first and masks it, so variants share no short prefix.
 *
 * Pinyin comes from android.icu.text.Transliterator("Han-Latin"), which exists
 * from Android 10 (API 29). Below that only the default phrase (precomputed) or a
 * raw token override works; the settings screen says so.
 */
class WakePhraseTokenizer(private val modelDir: File) {

    /** [lines] empty = unusable; problems may hold warnings even when usable. */
    data class Result(val lines: List<String>, val problems: List<String>)

    private val tokens: Set<String> by lazy {
        File(modelDir, "tokens.txt").readLines().mapNotNull { it.trim().split(Regex("\\s+")).firstOrNull()?.takeIf { t -> t.isNotEmpty() } }.toSet()
    }

    fun tokenize(phrase: String, override: String = ""): Result {
        val label = phrase.trim().replace(Regex("\\s+"), "_").ifEmpty { "wake" }
        if (override.isNotBlank()) {
            val parts = override.trim().split(Regex("\\s+"))
            val bad = parts.filterNot { it in tokens }
            return if (bad.isEmpty()) Result(listOf("${parts.joinToString(" ")} @$label"), emptyList())
            else Result(emptyList(), listOf("模型不认识这些音素：${bad.joinToString(" ")}"))
        }
        if (phrase.trim() == VoiceSettings.DEFAULT_WAKE_PHRASE) return Result(DEFAULT_LINES.map { "$it @$label" }, emptyList())

        val out = ArrayList<String>()
        val problems = ArrayList<String>()
        val runs = Regex("[\\u3400-\\u9fff]+|[A-Za-z']+").findAll(phrase).map { it.value }.toList()
        if (runs.isEmpty()) return Result(emptyList(), listOf("唤醒词需要包含汉字或英文单词"))
        val english = runs.filter { it.first().isLetter() && it.first().code < 128 }.map { it.uppercase() }.toSet()
        val phones = if (english.isEmpty()) emptyMap() else lookupEnglish(english)
        for (run in runs) {
            if (run.first().code < 128) {
                val p = phones[run.uppercase()]
                if (p == null) problems += "「$run」不在英文发音词典里" else out += p
            } else {
                if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
                    return Result(emptyList(), listOf("自定义中文唤醒词需要 Android 10 以上；可以手动填写音素"))
                }
                for (ch in run) {
                    val syl = hanToPinyin(ch.toString())
                    if (syl.isEmpty()) { problems += "「$ch」无法转成拼音"; continue }
                    out += splitSyllable(syl)
                }
            }
        }
        val unknown = out.filterNot { it in tokens }.distinct()
        if (unknown.isNotEmpty()) problems += "模型不认识这些音素：${unknown.joinToString(" ")}"
        val syllables = runs.sumOf { if (it.first().code < 128) 2 else it.length }
        if (syllables < 3) problems += "唤醒词太短，容易误唤醒，建议 3~6 个字"
        if (english.isNotEmpty()) problems += "英文唤醒词识别率未经验证，建议改用中文读法"
        val blocking = problems.filterNot { it.startsWith("唤醒词太短") || it.startsWith("英文唤醒词") }
        return if (blocking.isNotEmpty()) Result(emptyList(), problems)
        else Result(listOf("${out.joinToString(" ")} @$label"), problems)
    }

    private fun hanToPinyin(s: String): String =
        java.text.Normalizer.normalize(
            android.icu.text.Transliterator.getInstance("Han-Latin").transliterate(s).trim().lowercase(),
            java.text.Normalizer.Form.NFC, // tokens.txt uses precomposed tone marks (ǎ, ǜ)
        )

    private fun splitSyllable(s: String): List<String> {
        val init = INITIALS.firstOrNull { s.startsWith(it) && s.length > it.length }
        return if (init == null) listOf(s) else listOf(init, s.substring(init.length))
    }

    /** Scan en.phone (3.3 MB, "WORD PH PH PH" per line) for just the words we need. */
    private fun lookupEnglish(words: Set<String>): Map<String, List<String>> {
        val f = File(modelDir, "en.phone")
        if (!f.isFile) return emptyMap()
        val found = HashMap<String, List<String>>()
        f.bufferedReader().useLines { lines ->
            for (line in lines) {
                val sp = line.indexOf(' ')
                if (sp <= 0) continue
                val w = line.substring(0, sp)
                if (w in words && w !in found) {
                    found[w] = line.substring(sp + 1).trim().split(Regex("\\s+"))
                    if (found.size == words.size) break
                }
            }
        }
        return found
    }

    companion object {
        /**
         * 「你好 Omega」: 欧米茄 / 欧米伽 (gā, jiā) readings plus the English one. Every token is in
         * the zh-en 3M tokens.txt; OMEGA = OW0 M EH1 G AH0 from its en.phone.
         */
        val DEFAULT_LINES = listOf(
            "n ǐ h ǎo ōu m ǐ q ié",
            "n ǐ h ǎo ōu m ǐ g ā",
            "n ǐ h ǎo ōu m ǐ j iā",
            "n ǐ h ǎo OW0 M EH1 G AH0",
        )
        private val INITIALS = listOf("zh", "ch", "sh", "b", "p", "m", "f", "d", "t", "n", "l", "g", "k", "h", "j", "q", "x", "r", "z", "c", "s", "y", "w")
    }
}

/** Streaming keyword spotter. Feed 16 kHz frames; [accept] returns the keyword label when it fires. */
class WakeWordSpotter(modelDir: File, keywordLines: List<String>, threshold: Float) {
    private val kws: KeywordSpotter
    private val stream: OnlineStream

    init {
        // The native side validates keywordsFile, so the line is also written to disk.
        val kwFile = File(modelDir.parentFile, "omega-keywords.txt").apply { writeText(keywordLines.joinToString("\n", postfix = "\n")) }
        fun p(n: String) = File(modelDir, n).absolutePath
        kws = KeywordSpotter(
            config = KeywordSpotterConfig().apply {
                featConfig = FeatureConfig().apply { sampleRate = 16_000; featureDim = 80 }
                modelConfig = OnlineModelConfig().apply {
                    transducer = OnlineTransducerModelConfig().apply {
                        encoder = p("encoder-epoch-13-avg-2-chunk-16-left-64.int8.onnx")
                        decoder = p("decoder-epoch-13-avg-2-chunk-16-left-64.onnx")
                        joiner = p("joiner-epoch-13-avg-2-chunk-16-left-64.int8.onnx")
                    }
                    tokens = p("tokens.txt")
                    modelType = "zipformer2"
                    numThreads = 1
                    provider = "cpu"
                }
                maxActivePaths = 4
                keywordsFile = kwFile.absolutePath
                keywordsScore = 1.5f
                keywordsThreshold = threshold
                numTrailingBlanks = 1
            },
        )
        stream = kws.createStream(keywordLines.joinToString("/")) // sherpa separates keywords with '/' 
    }

    fun accept(frame: FloatArray): String? {
        stream.acceptWaveform(frame, 16_000)
        while (kws.isReady(stream)) {
            kws.decode(stream)
            val hit = kws.getResult(stream).keyword
            if (hit.isNotEmpty()) {
                kws.reset(stream) // required after a detection, or it keeps firing
                return hit
            }
        }
        return null
    }

    fun release() {
        stream.release()
        kws.release()
    }
}
