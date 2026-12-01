package com.omegabot.voice

import com.k2fsa.sherpa.onnx.SileroVadModelConfig
import com.k2fsa.sherpa.onnx.Vad
import com.k2fsa.sherpa.onnx.VadModelConfig

/**
 * [omega-voice] Silero VAD (sherpa-onnx). Feed 512-sample frames at 16 kHz.
 *
 * Two instances are used by the engine:
 *  - endpointing while LISTENING (threshold 0.5, 0.7 s trailing silence ends the turn)
 *  - barge-in detection while SPEAKING (stricter: 0.6 and ≥0.3 s of speech), so
 *    residual echo that slips past AEC does not cut Omega off.
 */
class SileroVad(modelPath: String, threshold: Float, minSilenceSec: Float, minSpeechSec: Float, maxSpeechSec: Float = 20f) {
    private val vad: Vad = Vad(
        config = VadModelConfig().apply {
            sileroVadModelConfig = SileroVadModelConfig().apply {
                model = modelPath
                this.threshold = threshold
                minSilenceDuration = minSilenceSec
                minSpeechDuration = minSpeechSec
                maxSpeechDuration = maxSpeechSec
                windowSize = 512
            }
            sampleRate = 16_000
            numThreads = 1
            provider = "cpu"
        },
    )

    /** Feed one frame; returns whether speech is currently active. */
    fun accept(frame: FloatArray): Boolean {
        vad.acceptWaveform(frame)
        return vad.isSpeechDetected()
    }

    /** Completed speech segments since the last call (each segment = one utterance). */
    fun drainSegments(): List<FloatArray> {
        val out = ArrayList<FloatArray>(1)
        while (!vad.empty()) {
            out += vad.front().samples
            vad.pop()
        }
        return out
    }

    /** Close the current segment (e.g. user pressed stop) so it can be drained. */
    fun flush() = vad.flush()

    fun reset() { vad.reset(); vad.clear() }

    fun release() = vad.release()

    companion object {
        fun endpointing(path: String) = SileroVad(path, threshold = 0.5f, minSilenceSec = 0.7f, minSpeechSec = 0.25f)
        fun bargeIn(path: String) = SileroVad(path, threshold = 0.6f, minSilenceSec = 0.3f, minSpeechSec = 0.3f)
    }
}
