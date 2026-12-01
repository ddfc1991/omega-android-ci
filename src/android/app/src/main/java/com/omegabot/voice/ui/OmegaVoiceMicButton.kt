package com.omegabot.voice.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Mic
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.omegabot.ui.LocalOmegaSkin
import com.omegabot.ui.pressable
import com.omegabot.voice.OmegaVoiceEngine
import com.omegabot.voice.VoicePhase

/**
 * Mic button for the Omega home input row (sits between the plan-mode toggle
 * and send). Tinted with the accent while a voice session or the wake word is live.
 */
@Composable
fun OmegaVoiceMicButton(modifier: Modifier = Modifier, onClick: () -> Unit = { OmegaVoiceUi.open() }) {
    val s = LocalOmegaSkin.current
    val st by OmegaVoiceEngine.state.collectAsState()
    val live = st.phase != VoicePhase.IDLE
    Box(
        modifier.size(38.dp).clip(CircleShape).background(if (live) s.accent.copy(alpha = 0.18f) else Color.Transparent).pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(com.omegabot.ui.icons.Lx.Mic, "语音", tint = if (live) s.accent else s.ink2, modifier = Modifier.size(20.dp))
    }
}
