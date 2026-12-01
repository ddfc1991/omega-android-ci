package com.omegabot.voice

import com.k2fsa.sherpa.onnx.FeatureConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineSenseVoiceModelConfig
import com.k2fsa.sherpa.onnx.OnlineModelConfig
import com.k2fsa.sherpa.onnx.OnlineRecognizer
import com.k2fsa.sherpa.onnx.OnlineRecognizerConfig
import com.k2fsa.sherpa.onnx.OnlineStream
import com.k2fsa.sherpa.onnx.OnlineZipformer2CtcModelConfig
import java.io.File

/**
 * [omega-voice] Speech recognition for one utterance at a time. The engine owns
 * endpointing (Silero VAD); the recogniser only turns audio into text.
 *
 * Called from the engine's single worker thread only — implementations are not
 * thread-safe and need not be.
 */
interface OmegaAsr {
    /** Start a new utterance; [preroll] is audio from just before speech was detected. */
    fun begin(preroll: FloatArray)
    /** Feed 16 kHz mono audio. Returns updated partial text, or null if unchanged / not computed this time. */
    fun accept(frame: FloatArray, idle: Boolean): String?
    /** The utterance is over: return the final text (may be empty). */
    fun end(): String
    fun release()

    companion object {
        const val SAMPLE_RATE = 16_000

        fun create(spec: ModelSpec, dir: File): OmegaAsr = when (spec.id) {
            ModelCatalog.ASR_STREAMING_CTC.id -> StreamingCtcAsr(dir)
            else -> SenseVoiceAsr(dir)
        }
    }
}

/**
 * SenseVoice Small (non-streaming, ~70 ms per 10 s of audio on a desktop CPU per
 * its authors; we estimate 150-400 ms on a mid-range phone). Live partials come
 * from re-decoding the growing utterance every ~0.6 s while the worker is idle;
 * the final text is one decode of the whole utterance (punctuated, ITN on).
 */
class SenseVoiceAsr(dir: File) : OmegaAsr {
    private val recognizer = OfflineRecognizer(
        config = OfflineRecognizerConfig().apply {
            featConfig = FeatureConfig().apply { sampleRate = OmegaAsr.SAMPLE_RATE; featureDim = 80 }
            modelConfig = OfflineModelConfig().apply {
                senseVoice = OfflineSenseVoiceModelConfig().apply {
                    model = File(dir, "model.int8.onnx").absolutePath
                    language = "auto"
                    useInverseTextNormalization = true
                }
                tokens = File(dir, "tokens.txt").absolutePath
                numThreads = SherpaRuntime.threads
                provider = "cpu"
            }
            decodingMethod = "greedy_search"
        },
    )

    private var buf = FloatArray(OmegaAsr.SAMPLE_RATE * 8)
    private var len = 0
    private var lastPartialAt = 0
    private var lastPartial = ""

    override fun begin(preroll: FloatArray) {
        len = 0; lastPartialAt = 0; lastPartial = ""
        append(preroll)
    }

    override fun accept(frame: FloatArray, idle: Boolean): String? {
        append(frame)
        // Re-decode for a live partial only when the worker has no backlog, at most every
        // 0.6 s of new audio, and while the utterance is short enough to stay cheap (≤12 s).
        if (!idle || len - lastPartialAt < OmegaAsr.SAMPLE_RATE * 6 / 10 || len > OmegaAsr.SAMPLE_RATE * 12) return null
        lastPartialAt = len
        val text = decode(buf, len)
        if (text == lastPartial) return null
        lastPartial = text
        return text
    }

    override fun end(): String {
        val text = if (len < OmegaAsr.SAMPLE_RATE / 5) "" else decode(buf, len)
        len = 0
        return text
    }

    private fun decode(samples: FloatArray, n: Int): String {
        val stream = recognizer.createStream()
        try {
            stream.acceptWaveform(if (n == samples.size) samples else samples.copyOf(n), OmegaAsr.SAMPLE_RATE)
            recognizer.decode(stream)
            return cleanup(recognizer.getResult(stream).text)
        } finally {
            stream.release()
        }
    }

    private fun append(x: FloatArray) {
        if (len + x.size > buf.size) buf = buf.copyOf(maxOf(buf.size * 2, len + x.size))
        System.arraycopy(x, 0, buf, len, x.size)
        len += x.size
    }

    override fun release() = recognizer.release()
}

/**
 * Streaming Zipformer CTC (21 MB). True streaming partials, no punctuation.
 */
class StreamingCtcAsr(dir: File) : OmegaAsr {
    private val recognizer = OnlineRecognizer(
        config = OnlineRecognizerConfig().apply {
            featConfig = FeatureConfig().apply { sampleRate = OmegaAsr.SAMPLE_RATE; featureDim = 80 }
            modelConfig = OnlineModelConfig().apply {
                zipformer2Ctc = OnlineZipformer2CtcModelConfig().apply { model = File(dir, "model.int8.onnx").absolutePath }
                tokens = File(dir, "tokens.txt").absolutePath
                numThreads = SherpaRuntime.threads
                provider = "cpu"
            }
            enableEndpoint = false // the engine's VAD decides when a turn ends
            decodingMethod = "greedy_search"
        },
    )
    private var stream: OnlineStream? = null
    private var lastPartial = ""

    override fun begin(preroll: FloatArray) {
        stream?.release()
        stream = recognizer.createStream().also { if (preroll.isNotEmpty()) it.acceptWaveform(preroll, OmegaAsr.SAMPLE_RATE) }
        lastPartial = ""
    }

    override fun accept(frame: FloatArray, idle: Boolean): String? {
        val s = stream ?: return null
        s.acceptWaveform(frame, OmegaAsr.SAMPLE_RATE)
        while (recognizer.isReady(s)) recognizer.decode(s)
        val text = cleanup(recognizer.getResult(s).text)
        if (text == lastPartial) return null
        lastPartial = text
        return text
    }

    override fun end(): String {
        val s = stream ?: return ""
        s.acceptWaveform(FloatArray(OmegaAsr.SAMPLE_RATE * 3 / 10), OmegaAsr.SAMPLE_RATE) // tail padding flushes the last chunk
        s.inputFinished()
        while (recognizer.isReady(s)) recognizer.decode(s)
        val text = cleanup(recognizer.getResult(s).text)
        s.release()
        stream = null
        return text
    }

    override fun release() {
        stream?.release(); stream = null
        recognizer.release()
    }
}

/** SenseVoice can emit tags like <|zh|> when special tokens leak; strip them and stray spaces between Han characters. */
internal fun cleanup(raw: String): String =
    raw.replace(Regex("<\\|[^|]*\\|>"), "")
        .replace(Regex("(?<=[\\u4e00-\\u9fff])\\s+(?=[\\u4e00-\\u9fff])"), "")
        .trim()
