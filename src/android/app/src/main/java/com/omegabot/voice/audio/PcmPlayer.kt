package com.omegabot.voice.audio

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import java.util.ArrayDeque
import kotlin.math.sqrt

/**
 * [omega-voice] Streaming float PCM player for TTS output.
 *
 * - [write] blocks while the track buffer is full, which naturally paces the
 *   synthesis callback to real time and keeps memory flat.
 * - [stopNow] pauses + flushes: audio stops within one buffer (~20-40 ms),
 *   which is what makes barge-in feel immediate.
 * - [level] reports the RMS of the chunk that is audible right now (by
 *   playback head), so the orb pulses with what you hear, not what was queued.
 */
class PcmPlayer(private val sampleRate: Int, communication: Boolean) {
    private val track: AudioTrack
    @Volatile private var framesWritten = 0L
    @Volatile private var stopped = false
    private val levels = ArrayDeque<Pair<Long, Float>>() // (end frame, rms)

    init {
        val attrs = AudioAttributes.Builder()
            .setUsage(if (communication) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val fmt = AudioFormat.Builder()
            .setEncoding(AudioFormat.ENCODING_PCM_FLOAT)
            .setSampleRate(sampleRate)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()
        val min = AudioTrack.getMinBufferSize(sampleRate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        track = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(fmt)
            .setBufferSizeInBytes(maxOf(min, sampleRate / 5 * 4)) // ≥200 ms
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        track.play()
    }

    /** Blocking write. Returns false once [stopNow] was called. */
    fun write(samples: FloatArray): Boolean {
        if (stopped || samples.isEmpty()) return !stopped
        var sum = 0.0
        for (s in samples) sum += (s * s).toDouble()
        synchronized(levels) {
            levels.addLast((framesWritten + samples.size) to sqrt(sum / samples.size).toFloat())
            while (levels.size > 256) levels.removeFirst()
        }
        var off = 0
        while (off < samples.size && !stopped) {
            val n = track.write(samples, off, samples.size - off, AudioTrack.WRITE_BLOCKING)
            if (n <= 0) return false
            off += n
        }
        framesWritten += off
        return !stopped
    }

    /** Current output level 0..1 (approximate RMS ×4, clamped) of the audible chunk. */
    fun level(): Float {
        val head = playbackFrames()
        synchronized(levels) {
            while (levels.isNotEmpty() && levels.first().first < head) levels.removeFirst()
            val rms = levels.firstOrNull()?.second ?: 0f
            return (rms * 4f).coerceIn(0f, 1f)
        }
    }

    private fun playbackFrames(): Long = track.playbackHeadPosition.toLong() and 0xFFFFFFFFL

    /** Wait until everything written has been played (or [stopNow]). */
    fun drain(timeoutMs: Long = 30_000) {
        val deadline = System.currentTimeMillis() + timeoutMs
        while (!stopped && playbackFrames() < framesWritten && System.currentTimeMillis() < deadline) {
            Thread.sleep(15)
        }
    }

    val isStopped: Boolean get() = stopped

    fun stopNow() {
        if (stopped) return
        stopped = true
        runCatching { track.pause() }
        runCatching { track.flush() }
        // stop() after flush: nothing left to play, and it unblocks a writer
        // thread parked in a WRITE_BLOCKING write on the paused track.
        runCatching { track.stop() }
    }

    fun release() {
        stopNow()
        runCatching { track.stop() }
        runCatching { track.release() }
    }
}
