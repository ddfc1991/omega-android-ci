package com.omegabot.voice

import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsMatchaModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsVitsModelConfig
import java.io.File

/**
 * [omega-voice] Offline TTS (sherpa-onnx). MeloTTS zh_en by default (MIT); Kokoro v1.1-zh and
 * Matcha zh-baker (non-commercial) as options. Text passes [TtsLexicon] first. Synthesis streams: [speak] hands audio chunks to
 * [sink] as they are produced, and stops as soon as [sink] returns false — that
 * is how barge-in aborts synthesis mid-sentence instead of waiting for it.
 *
 * sherpa-onnx ≥ 2.0 no longer uses espeak-ng data for these models; text goes
 * through the lexicons plus the zh number/date/phone FSTs.
 */
class OmegaTts private constructor(private val tts: OfflineTts, private val isKokoro: Boolean) {

    val sampleRate: Int get() = tts.sampleRate()
    val numSpeakers: Int get() = tts.numSpeakers()

    /** Blocking; call off the main thread. Returns false if [sink] stopped it. */
    fun speak(text: String, speakerId: Int, speed: Float, sink: (FloatArray) -> Boolean): Boolean {
        var keepGoing = true
        val sid = if (isKokoro) speakerId.coerceIn(0, (numSpeakers - 1).coerceAtLeast(0)) else 0
        tts.generateWithCallback(TtsLexicon.normalize(text), sid, speed.coerceIn(0.5f, 2.0f)) { chunk ->
            keepGoing = keepGoing && sink(chunk)
            if (keepGoing) 1 else 0
        }
        return keepGoing
    }

    fun release() = tts.release()

    companion object {
        fun create(spec: ModelSpec, dir: File, vocoder: File?): OmegaTts {
            fun p(name: String) = File(dir, name).absolutePath
            val kokoro = spec.id == ModelCatalog.TTS_KOKORO.id
            val melo = spec.id == ModelCatalog.TTS_MELO_ZH_EN.id
            val model = OfflineTtsModelConfig().apply {
                if (melo) {
                    vits = OfflineTtsVitsModelConfig().apply {
                        this.model = p("model.onnx")
                        lexicon = p("lexicon.txt")
                        tokens = p("tokens.txt")
                        dictDir = p("dict")
                    }
                } else if (kokoro) {
                    this.kokoro = OfflineTtsKokoroModelConfig().apply {
                        this.model = p("model.int8.onnx")
                        voices = p("voices.bin")
                        tokens = p("tokens.txt")
                        lexicon = "${p("lexicon-us-en.txt")},${p("lexicon-zh.txt")}"
                    }
                } else {
                    matcha = OfflineTtsMatchaModelConfig().apply {
                        acousticModel = p("model-steps-3.onnx")
                        this.vocoder = vocoder?.absolutePath ?: error("Matcha 需要声码器")
                        tokens = p("tokens.txt")
                        lexicon = p("lexicon.txt")
                    }
                }
                numThreads = SherpaRuntime.threads
                debug = false
                provider = "cpu"
            }
            val rules = when {
                kokoro -> listOf("phone-zh.fst", "date-zh.fst", "number-zh.fst")
                melo -> listOf("date.fst", "phone.fst", "number.fst", "new_heteronym.fst")
                else -> listOf("phone.fst", "date.fst", "number.fst")
            }
            val config = OfflineTtsConfig(
                model = model,
                ruleFsts = rules.map { p(it) }.filter { File(it).isFile }.joinToString(","),
                maxNumSentences = 1,
            )
            return OmegaTts(OfflineTts(config = config), kokoro)
        }
    }
}
