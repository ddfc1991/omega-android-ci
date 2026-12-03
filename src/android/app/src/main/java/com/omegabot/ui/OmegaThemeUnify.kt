package com.omegabot.ui

import androidx.compose.ui.graphics.Color
import com.openminis.app.ui.theme.ChatPalette

/**
 * [omegabot 1.0.7] Theme unification (THEME.md): every chat colour is derived from the active
 * Omega skin. Replaces the Minis (iOS grey/blue/teal) and Mibot (porcelain #F3F0EA / graphite
 * #0E1014 / cinnabar #AE4530 · #E07E66) palettes, which leaked through every role the old
 * `MibotXChatPalette.copy(...)` did not override (tool capsules, sheets, thinking, code, quote bar …).
 */
fun omegaChatPalette(s: OmegaSkin, userBubble: Color = s.accent, canvas: Color = omegaCanvasColor(s)): ChatPalette {
    val d = s.dark
    return ChatPalette(
        isDark = d,
        background = canvas,
        secondaryBg = s.surface,
        inputBg = s.surface2,
        inputIconBg = if (d) s.surface else s.surface2,
        inputIconBorder = if (d) s.edge else Color.Transparent,
        inputBorder = s.edge,
        primaryText = s.ink,
        secondaryText = s.ink2,
        tertiaryText = s.ink2.copy(alpha = 0.62f),
        disabledText = s.ink2.copy(alpha = 0.38f),
        userBubble = userBubble,
        toolBg = s.surface2,
        toolBorder = s.edge,
        toolCapsuleBg = s.surface2,
        separator = s.edge,
        sendButton = s.accent,
        sendButtonDisabled = s.ink2.copy(alpha = 0.30f),
        codeBlockBg = if (d) Color(0xFF0B0B0C) else Color(0xFF17171A),
        codeBlockText = if (d) Color(0xFFE6E6EA) else Color(0xFFF0F0F2),
        inlineCodeBg = s.surface2,
        inlineCodeText = s.accent2,
        link = if (d) s.accent else s.accent,
        blockquoteBar = s.accent.copy(alpha = 0.55f),
        thinking = s.ink2,
        warningBg = s.warn.copy(alpha = 0.10f),
        warningText = s.ink2,
        tableBorder = s.edge,
        inputShadow = if (d) Color(0x66000000) else Color.Transparent,
        toastBg = s.accent.copy(alpha = 0.18f),
        thumbnailBorder = s.edge,
        sheetHeaderBg = s.surface,
        sheetHeaderBorder = s.edge,
        fabAccent = s.accent,
    )
}

/** Window / splash colours (match res/values(-night)/colors.xml omega_window_bg). */
object OmegaWindow {
    fun bg(s: OmegaSkin): Int = android.graphics.Color.argb(
        255, (omegaCanvasColor(s).red * 255).toInt(), (omegaCanvasColor(s).green * 255).toInt(), (omegaCanvasColor(s).blue * 255).toInt(),
    )
}

/** [omegabot 1.0.7] Notification accent (small-icon tint / header) — Omega violet, was system default. */
object OmegaNotif {
    const val ACCENT: Int = 0xFF9B7BEF.toInt()
}
