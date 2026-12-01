package com.omegabot.voice

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [omega-voice] User-facing voice settings, persisted in their own
 * SharedPreferences file (`omega_voice`) so the module never touches the
 * app's other preference stores.
 */
data class VoiceSettings(
    /** Catalog id of the ASR model (see [ModelCatalog]). */
    val asrModelId: String = ModelCatalog.ASR_SENSEVOICE.id,
    /** Catalog id of the TTS model. */
    val ttsModelId: String = ModelCatalog.TTS_MELO_ZH_EN.id,
    /** Kokoro speaker id (3..57 are the Chinese female voices of v1.1-zh). Ignored for matcha. */
    val ttsSpeakerId: Int = ModelCatalog.KOKORO_DEFAULT_SPEAKER,
    /** 0.5..2.0; 1.0 is the model's natural pace. */
    val ttsSpeed: Float = 1.0f,
    /** Always-on wake word foreground service. Off by default: it costs battery and shows a notification. */
    val wakeEnabled: Boolean = false,
    /**
     * What the user sees and says. Chinese characters and English words, e.g. 「你好 Omega」.
     * The default phrase is matched as 你好欧米茄 / 你好欧米伽 / 你好 Omega (see WakePhraseTokenizer.DEFAULT_LINES).
     */
    val wakePhrase: String = DEFAULT_WAKE_PHRASE,
    /**
     * Optional raw KWS token line ("n ǐ h ǎo OW0 M EH1 G AH0"). When set it wins over
     * [wakePhrase] tokenisation; for devices below Android 10 (no ICU transliterator)
     * or for heteronyms the converter gets wrong.
     */
    val wakeTokensOverride: String = "",
    /** KWS trigger threshold; lower = more sensitive (more false wakes). */
    val wakeThreshold: Float = 0.25f,
    /** Let the user interrupt Omega while it speaks. */
    val bargeIn: Boolean = true,
    /** Use the call audio path (MODE_IN_COMMUNICATION + VOICE_COMMUNICATION) so the platform AEC has a reference. */
    val communicationAudio: Boolean = true,
    /** After Omega finishes speaking, keep listening for a follow-up without a wake word. */
    val continuousConversation: Boolean = true,
    /** Optional download mirror prefix, e.g. "https://ghfast.top/". Empty = GitHub directly. */
    val mirrorPrefix: String = "",
) {
    companion object {
        const val DEFAULT_WAKE_PHRASE = "你好 Omega"
    }
}

object VoiceSettingsStore {
    private const val FILE = "omega_voice"
    private val state = MutableStateFlow(VoiceSettings())
    val settings: StateFlow<VoiceSettings> = state.asStateFlow()
    @Volatile private var loaded = false

    fun init(ctx: Context) {
        if (loaded) return
        synchronized(this) {
            if (loaded) return
            state.value = read(prefs(ctx))
            loaded = true
        }
    }

    fun current(ctx: Context): VoiceSettings { init(ctx); return state.value }

    fun update(ctx: Context, change: (VoiceSettings) -> VoiceSettings) {
        init(ctx)
        val next = change(state.value)
        write(prefs(ctx), next)
        state.value = next
    }

    private fun prefs(ctx: Context): SharedPreferences =
        ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    private fun read(p: SharedPreferences): VoiceSettings {
        val d = VoiceSettings()
        return VoiceSettings(
            asrModelId = p.getString("asr", d.asrModelId) ?: d.asrModelId,
            ttsModelId = p.getString("tts", d.ttsModelId) ?: d.ttsModelId,
            ttsSpeakerId = p.getInt("tts_sid", d.ttsSpeakerId),
            ttsSpeed = p.getFloat("tts_speed", d.ttsSpeed),
            wakeEnabled = p.getBoolean("wake", d.wakeEnabled),
            wakePhrase = p.getString("wake_phrase", d.wakePhrase) ?: d.wakePhrase,
            wakeTokensOverride = p.getString("wake_tokens", d.wakeTokensOverride) ?: "",
            wakeThreshold = p.getFloat("wake_threshold", d.wakeThreshold),
            bargeIn = p.getBoolean("barge_in", d.bargeIn),
            communicationAudio = p.getBoolean("comm_audio", d.communicationAudio),
            continuousConversation = p.getBoolean("continuous", d.continuousConversation),
            mirrorPrefix = p.getString("mirror", d.mirrorPrefix) ?: "",
        )
    }

    private fun write(p: SharedPreferences, s: VoiceSettings) {
        p.edit()
            .putString("asr", s.asrModelId)
            .putString("tts", s.ttsModelId)
            .putInt("tts_sid", s.ttsSpeakerId)
            .putFloat("tts_speed", s.ttsSpeed)
            .putBoolean("wake", s.wakeEnabled)
            .putString("wake_phrase", s.wakePhrase)
            .putString("wake_tokens", s.wakeTokensOverride)
            .putFloat("wake_threshold", s.wakeThreshold)
            .putBoolean("barge_in", s.bargeIn)
            .putBoolean("comm_audio", s.communicationAudio)
            .putBoolean("continuous", s.continuousConversation)
            .putString("mirror", s.mirrorPrefix)
            .apply()
    }
}
