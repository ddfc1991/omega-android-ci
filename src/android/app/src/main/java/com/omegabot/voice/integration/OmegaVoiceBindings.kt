package com.omegabot.voice.integration

import android.content.Context
import android.content.Intent
import com.omegabot.core.OmegaLlm
import com.omegabot.voice.OmegaVoiceEngine
import com.omegabot.voice.OpenAiCompatBrain
import com.omegabot.voice.VoiceEndpoint
import com.omegabot.voice.VoiceSettingsStore
import com.omegabot.voice.WakeWordService
import com.omegabot.voice.ui.OmegaVoiceUi

/**
 * [omega-voice] The only file that knows about the rest of the app.
 *
 *  - [install]: call once from MinisApp.onCreate (or MainActivity.onCreate).
 *    Routes recognised text to the app's OpenAI-compatible endpoint resolution
 *    (OmegaLlm.endpoint: magpie first, then any enabled OpenAI-compatible
 *    provider with a key) and streams the reply.
 *  - [handleIntent]: call from MainActivity.onCreate and onNewIntent, so the
 *    wake-word notification / overlay launch opens the voice sheet.
 *  - [onResume]: call from MainActivity.onResume, re-arms the wake word after a
 *    reboot (a microphone FGS may only start while the app is in the foreground).
 */
object OmegaVoiceBindings {
    fun install(app: Context) {
        val ctx = app.applicationContext
        VoiceSettingsStore.init(ctx)
        WakeWordService.ensureChannel(ctx)
        OmegaVoiceEngine.brainFactory = { c ->
            OpenAiCompatBrain(resolve = {
                OmegaLlm.endpoint(c)?.let { VoiceEndpoint(it.baseV1, it.key, it.model, it.label) }
            })
        }
    }

    fun handleIntent(intent: Intent?) {
        if (intent?.getBooleanExtra(WakeWordService.EXTRA_OPEN_VOICE, false) == true) {
            intent.removeExtra(WakeWordService.EXTRA_OPEN_VOICE)
            OmegaVoiceUi.open()
        }
    }

    fun onResume(ctx: Context) = WakeWordService.resumeIfEnabled(ctx)
}
