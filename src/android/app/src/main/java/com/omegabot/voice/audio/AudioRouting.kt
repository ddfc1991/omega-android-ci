package com.omegabot.voice.audio

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build

/**
 * [omega-voice] Audio session for a conversation.
 *
 * Communication mode (default): MODE_IN_COMMUNICATION so the TTS output goes
 * through the call path, where the platform echo canceller has the far-end
 * reference — this is what lets the mic stay open while Omega talks (barge-in).
 * The call path defaults to the earpiece, so we route to the loudspeaker unless
 * a wired / Bluetooth headset is connected. Needs MODIFY_AUDIO_SETTINGS.
 *
 * Media mode: no mode change, assistant usage; quieter phones, no AEC reference.
 */
class AudioRouting(ctx: Context, private val communication: Boolean) {
    private val am = ctx.applicationContext.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var previousMode = AudioManager.MODE_NORMAL
    private var focus: AudioFocusRequest? = null
    @Suppress("DEPRECATION") private var previousSpeaker = false
    private var active = false

    fun begin() {
        if (active) return
        active = true
        val attrs = AudioAttributes.Builder()
            .setUsage(if (communication) AudioAttributes.USAGE_VOICE_COMMUNICATION else AudioAttributes.USAGE_ASSISTANT)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        focus = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_EXCLUSIVE)
            .setAudioAttributes(attrs)
            .setOnAudioFocusChangeListener { }
            .build()
            .also { am.requestAudioFocus(it) }
        if (!communication) return
        previousMode = am.mode
        runCatching { am.mode = AudioManager.MODE_IN_COMMUNICATION }
        if (hasHeadset()) return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            am.availableCommunicationDevices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                ?.let { runCatching { am.setCommunicationDevice(it) } }
        } else {
            @Suppress("DEPRECATION")
            run { previousSpeaker = am.isSpeakerphoneOn; am.isSpeakerphoneOn = true }
        }
    }

    fun end() {
        if (!active) return
        active = false
        if (communication) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) runCatching { am.clearCommunicationDevice() }
            else @Suppress("DEPRECATION") runCatching { am.isSpeakerphoneOn = previousSpeaker }
            runCatching { am.mode = previousMode }
        }
        focus?.let { runCatching { am.abandonAudioFocusRequest(it) } }
        focus = null
    }

    private fun hasHeadset(): Boolean = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).any {
        it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET || it.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
            it.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
    }
}
