package com.omegabot.voice.audio

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import android.os.Process
import android.util.Log
import kotlin.math.sqrt

/**
 * [omega-voice] 16 kHz mono microphone on its own thread, delivering 32 ms float
 * frames (512 samples = one Silero window).
 *
 * Echo cancellation: with [communication] = true the source is VOICE_COMMUNICATION,
 * which makes the platform enable its AEC/NS chain on the call path, and we also
 * attach [AcousticEchoCanceler] / [NoiseSuppressor] explicitly where the device
 * exposes them. With false we use VOICE_RECOGNITION (no processing, best raw
 * signal for ASR, but no echo removal — barge-in then relies on the wake word).
 */
class MicSource(
    private val communication: Boolean,
    private val onFrame: (frame: FloatArray, rms: Float) -> Unit,
    private val onError: (String) -> Unit,
) {
    companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME = 512
        private const val TAG = "OmegaVoiceMic"
        /** Pre-roll kept so speech that triggered a barge-in / wake is not lost. */
        const val PREROLL_SAMPLES = SAMPLE_RATE // 1.0 s
    }

    @Volatile private var running = false
    private var thread: Thread? = null
    private var record: AudioRecord? = null
    private var aec: AcousticEchoCanceler? = null
    private var ns: NoiseSuppressor? = null

    /** True if the device gave us a hardware/platform echo canceller on this session. */
    @Volatile var echoCancelActive: Boolean = false
        private set

    private val ring = FloatArray(PREROLL_SAMPLES)
    private var ringPos = 0
    private var ringFilled = 0

    /** The last [samples] of audio (at most 1 s), oldest first. Thread-safe snapshot. */
    fun preroll(samples: Int = PREROLL_SAMPLES): FloatArray = synchronized(ring) {
        val n = samples.coerceAtMost(ringFilled)
        val out = FloatArray(n)
        var idx = (ringPos - n + ring.size) % ring.size
        for (i in 0 until n) { out[i] = ring[idx]; idx = (idx + 1) % ring.size }
        out
    }

    @SuppressLint("MissingPermission") // caller checks RECORD_AUDIO; failure is reported via onError
    fun start(): Boolean {
        if (running) return true
        val min = AudioRecord.getMinBufferSize(SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        if (min <= 0) { onError("麦克风不支持 16kHz 录音"); return false }
        val source = if (communication) MediaRecorder.AudioSource.VOICE_COMMUNICATION else MediaRecorder.AudioSource.VOICE_RECOGNITION
        val rec = try {
            AudioRecord(source, SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, maxOf(min, FRAME * 2 * 8))
        } catch (t: Throwable) {
            onError("无法打开麦克风：${t.message}"); return false
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release(); onError("麦克风被占用或没有录音权限"); return false
        }
        if (communication) attachEffects(rec.audioSessionId)
        try { rec.startRecording() } catch (t: Throwable) {
            releaseEffects(); rec.release(); onError("麦克风启动失败：${t.message}"); return false
        }
        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
            releaseEffects(); rec.release(); onError("麦克风正被其他应用使用"); return false
        }
        record = rec
        running = true
        thread = Thread({ loop(rec) }, "omega-voice-mic").apply { start() }
        return true
    }

    private fun attachEffects(session: Int) {
        echoCancelActive = false
        if (AcousticEchoCanceler.isAvailable()) {
            aec = runCatching { AcousticEchoCanceler.create(session)?.also { it.enabled = true } }.getOrNull()
            echoCancelActive = aec?.enabled == true
        }
        if (NoiseSuppressor.isAvailable()) {
            ns = runCatching { NoiseSuppressor.create(session)?.also { it.enabled = true } }.getOrNull()
        }
        // VOICE_COMMUNICATION enables the platform AEC even when the effect API is
        // not exposed; we cannot observe that, so echoCancelActive stays false then
        // and the engine treats barge-in conservatively.
        Log.i(TAG, "AEC effect=${aec != null} active=$echoCancelActive NS=${ns != null}")
    }

    private fun releaseEffects() {
        runCatching { aec?.release() }; aec = null
        runCatching { ns?.release() }; ns = null
    }

    private fun loop(rec: AudioRecord) {
        Process.setThreadPriority(Process.THREAD_PRIORITY_URGENT_AUDIO)
        val pcm = ShortArray(FRAME)
        var n = 0
        while (running) {
            // Android 10+ concurrent capture: a call or a privileged recorder can make the system
            // feed us silence while recording "works". Check every ~2 s and say so instead of
            // listening to nothing until the timeout.
            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q && n++ % 64 == 0 &&
                rec.activeRecordingConfiguration?.isClientSilenced == true
            ) {
                onError("麦克风正被通话或其他应用占用"); running = false; break
            }
            var got = 0
            while (got < FRAME && running) {
                val n = rec.read(pcm, got, FRAME - got)
                if (n < 0) { if (running) onError("麦克风读取失败（$n）"); running = false; break }
                got += n
            }
            if (got < FRAME) break
            val frame = FloatArray(FRAME)
            var sum = 0.0
            for (i in 0 until FRAME) {
                val f = pcm[i] / 32768f
                frame[i] = f
                sum += (f * f).toDouble()
            }
            synchronized(ring) {
                for (f in frame) { ring[ringPos] = f; ringPos = (ringPos + 1) % ring.size }
                ringFilled = (ringFilled + FRAME).coerceAtMost(ring.size)
            }
            onFrame(frame, sqrt(sum / FRAME).toFloat())
        }
    }

    fun stop() {
        running = false
        val r = record; record = null
        runCatching { r?.stop() }
        thread?.let { if (it !== Thread.currentThread()) runCatching { it.join(500) } }
        thread = null
        releaseEffects()
        runCatching { r?.release() }
        synchronized(ring) { ringFilled = 0; ringPos = 0 }
    }
}
