package com.openminis.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextDirection
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

// [omegabot 1.0.7] The Minis teal (#528AD2 / #6A94CE …) and iOS neutral grouped palettes were removed;
// see THEME.md for the old → Omega token map.
// [omegabot 1.0.7] Stock Minis teal/iOS schemes retired → Omega (OpenBot 昼 / 夜), opaque canvas.
private val LightColorScheme = com.omegabot.ui.omegaColorScheme(com.omegabot.ui.OmegaSkins.OpenBotDay).copy(
    background = com.omegabot.ui.OmegaSkins.OpenBotDay.bg, surface = com.omegabot.ui.OmegaSkins.OpenBotDay.bg,
)

private val DarkColorScheme = com.omegabot.ui.omegaColorScheme(com.omegabot.ui.OmegaSkins.OpenBot).copy(
    background = com.omegabot.ui.OmegaSkins.OpenBot.bg, surface = com.omegabot.ui.OmegaSkins.OpenBot.bg,
)

// App-wide FAB accent color (warm beige, matching iOS New Chat button).
// Reads from ChatPalette so it follows the in-app theme override (theme_mode pref),
// not android.isSystemInDarkTheme(), which only tracks the system setting.
@Composable
fun minisFabColor(): Color = LocalChatPalette.current.fabAccent

// App-wide shape system — larger corners for a modern, friendly feel
// DropdownMenu uses extraSmall, Dialog uses extraLarge, BottomSheet uses extraLarge
// [omegabot 1.0.3] Same radii as the Omega tokens (com.omegabot.ui.OmegaRadius).
private val MinisShapes = Shapes(
    extraSmall = RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small),  // DropdownMenu, Tooltip, OutlinedTextField default
    small = RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small),       // Chip, TextField
    medium = RoundedCornerShape(com.omegabot.ui.OmegaRadius.Card),       // Card, Snackbar
    large = RoundedCornerShape(com.omegabot.ui.OmegaRadius.Large),       // NavigationDrawer
    extraLarge = RoundedCornerShape(com.omegabot.ui.OmegaRadius.Sheet),  // Dialog, BottomSheet
)

@Composable
fun MinisTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    fontScale: Float = 1f,
    // [fork/mibot-v2] Mibot design system: translucent surfaces over the
    // shared sky backdrop, brick-red accent. False = the stock palette.
    mibot: Boolean = false,
    content: @Composable () -> Unit,
) {
    // [omegabot] Omega skins drive the whole app while the glass/Mibot system is on.
    val omegaCtx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.remember(omegaCtx) { com.omegabot.ui.OmegaPrefs.init(omegaCtx); 0 }
    val omegaSkin by com.omegabot.ui.OmegaPrefs.skin.collectAsState()
    val reduceMotion = androidx.compose.runtime.remember(omegaCtx) { com.omegabot.ui.OmegaPrefs.reduceMotion(omegaCtx) }
    val effectiveDark = if (mibot) omegaSkin.dark else darkTheme
    // [omegabot 1.0.3] One surface colour app-wide: frosted Mibot cards follow the skin.
    if (mibot) {
        com.openminis.app.ui.glass.FrostTokens.skinDarkBase = if (omegaSkin.dark) omegaSkin.surface else null
        com.openminis.app.ui.glass.FrostTokens.skinLightBase = if (!omegaSkin.dark) omegaSkin.surface else null
    }
    val colorScheme = when {
        mibot -> com.omegabot.ui.animatedScheme(com.omegabot.ui.omegaColorScheme(omegaSkin), reduceMotion)
        darkTheme -> DarkColorScheme
        else -> LightColorScheme
    }
    // [omegabot 1.0.4] 外观 › 字体 / 字号: UI font family + size factor, applied app-wide.
    androidx.compose.runtime.remember(omegaCtx) { com.omegabot.ui.OmegaFonts.init(omegaCtx); com.omegabot.ui.OmegaIconPrefs.init(omegaCtx); 0 }
    val omegaFamily = com.omegabot.ui.OmegaFontState.family
    val omegaScale = com.omegabot.ui.OmegaFontState.scale
    val typography = if (mibot) mibotTypography(fontScale, omegaFamily) else scaledTypography(fontScale)
    // [omegabot 1.0.5] 外观 › 聊天颜色: your bubbles in the chosen colour (OpenBot style), white text.
    androidx.compose.runtime.remember(omegaCtx) { com.omegabot.ui.OmegaChatColorPrefs.init(omegaCtx); 0 }
    val omegaBubble = com.omegabot.ui.OmegaChatColorPrefs.color.collectAsState().value.color
    val chatPalette = when {
        // [omegabot 1.0.1] Chat follows the active Omega skin: true-black canvas
        // on dark skins, Paper's warm white, and the skin accent (not a fixed
        // cinnabar/purple) for send, links and highlights.
        // [omegabot 1.0.7] Every chat role derives from the active skin (THEME.md); the user bubble
        // keeps 外观 › 聊天颜色.
        mibot -> com.omegabot.ui.omegaChatPalette(omegaSkin, userBubble = omegaBubble, canvas = com.omegabot.ui.omegaCanvasColor(omegaSkin))
        darkTheme -> DarkChatPalette
        else -> LightChatPalette
    }

    MaterialTheme(
        colorScheme = colorScheme,
        shapes = MinisShapes,
        typography = typography,
    ) {
        // [fork/mibot-v4] Compact everywhere: the system font scale is still
        // honoured, but capped at 1.15x on Mibot screens so very large system
        // settings don't blow every page up to 18-20sp body text.
        val density = androidx.compose.ui.platform.LocalDensity.current
        val sysScale = if (mibot) density.fontScale.coerceAtMost(MIBOT_MAX_FONT_SCALE) else density.fontScale
        val userScale = if (mibot) omegaScale else 1f
        val capped = if (sysScale != density.fontScale || userScale != 1f)
            androidx.compose.ui.unit.Density(density.density, sysScale * userScale) else density
        CompositionLocalProvider(
            LocalChatPalette provides chatPalette,
            LocalMibotActive provides mibot,
            LocalMibotDark provides effectiveDark,
            com.omegabot.ui.LocalOmegaSkin provides omegaSkin,
            com.omegabot.ui.LocalReduceMotion provides reduceMotion,
            androidx.compose.ui.platform.LocalDensity provides capped,
            content = content,
        )
    }
}

/** [fork/mibot-v4] Upper bound for the system font scale on Mibot screens. */
const val MIBOT_MAX_FONT_SCALE = 1.15f

/** [fork/mibot-v2] True while the Mibot design system (shared backdrop) is active. */
val LocalMibotActive = androidx.compose.runtime.staticCompositionLocalOf { false }

/** [fork/mibot-v2] Whether the app is currently rendering its dark variant. */
val LocalMibotDark = androidx.compose.runtime.staticCompositionLocalOf { false }

// [fork/mibot-v5] Mibot palettes — refined, restrained system.
// Dark = neutral cool graphite (#0E1014 base, layered glass at 6–10 % white);
// light = warm porcelain. ONE accent (deep cinnabar), used sparingly; every
// other role is neutral. Contrast (WCAG AA, checked on the frosted card fill):
//   light accent #AE4530 on card 5.5, white on accent 5.7, on tonal 4.8
//   dark  accent #E07E66 on glass 5.5, #1A0F0B on accent 6.6
//   onSurfaceVariant: light #5C606A 6.1, dark #9EA3AD 6.2
// `background` stays transparent so every stock Scaffold shows the shared
// backdrop; cards/sheets are frosted and dialogs stay opaque.
// [omegabot 1.0.7] Values now = Omega OpenBot 昼/夜 tokens (name kept: call sites).
object MibotPalette {
    val AccentLight = Color(0xFF7C4DDB)
    val AccentDark = Color(0xFFC9A8F5)
    val InkLight = Color(0xFF121214)
    val InkMutedLight = Color(0xFF6C6C72)
    val InkDark = Color(0xFFF5F5F6)
    val InkMutedDark = Color(0xFF9D9DA3)
    val Porcelain = Color(0xFFF4F4F6)
    val Graphite = Color(0xFF121212)
    // Muted semantic colours (text-safe on the card fill in each theme).
    val SuccessLight = Color(0xFF1F9E57)
    val WarnLight = Color(0xFFB7791F)
    val ErrorLight = Color(0xFFD7372B)
    val SuccessDark = Color(0xFF30D158)
    val WarnDark = Color(0xFFFFB020)
    val ErrorDark = Color(0xFFFF453A)
}

// [omegabot 1.0.7] Mibot porcelain / cinnabar scheme retired → Omega.
val MibotLightColorScheme = com.omegabot.ui.omegaColorScheme(com.omegabot.ui.OmegaSkins.OpenBotDay)

// [omegabot 1.0.7] Mibot graphite / cinnabar scheme retired → Omega.
val MibotDarkColorScheme = com.omegabot.ui.omegaColorScheme(com.omegabot.ui.OmegaSkins.OpenBot)

/**
 * [T-multi-select-share] Re-themes a subtree light or dark regardless of the app's
 * own appearance, keeping the app's typography (font scale) and shapes. The chat
 * export uses it so a dark app can share a light page and the other way round:
 * every chat row reads its colours from MaterialTheme / LocalChatPalette.
 */
@Composable
fun MinisAppearance(darkTheme: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme,
        shapes = MaterialTheme.shapes,
        typography = MaterialTheme.typography,
    ) {
        CompositionLocalProvider(
            LocalChatPalette provides if (darkTheme) DarkChatPalette else LightChatPalette,
            content = content,
        )
    }
}

private fun TextStyle.scale(factor: Float): TextStyle =
    if (factor == 1f) this else copy(fontSize = fontSize * factor)

/**
 * [T-fa-locale] Each paragraph takes its direction from its own text, but
 * stays left-aligned.
 *
 * The app keeps a left-to-right layout in every language (LocaleWrap.forceLtr),
 * and under an LTR layout Compose otherwise lays every paragraph out LTR too.
 * Persian text that mixes in Latin words ("کلیدهای API و ورود با OAuth") then
 * comes out in left-to-right word order, which a Persian reader reads
 * scrambled. Content direction fixes the word order; Left (not Start, which
 * would follow an RTL paragraph to the right edge) keeps every label where it
 * sits today. For left-to-right text both are what it already had.
 */
private fun TextStyle.bidi(): TextStyle =
    copy(textDirection = TextDirection.Content, textAlign = TextAlign.Left)

/**
 * [fork/mibot-v3] Compact Mibot type scale (see MibotType): body 14–14.5sp,
 * secondary 12–12.5sp, titles 15–18sp, headlines 20–24sp. One family (system
 * sans → Roboto / Noto Sans CJK SC), weights 400/500/600. The user's font-size
 * setting still scales it.
 */
private fun mibotTypography(factor: Float, family: androidx.compose.ui.text.font.FontFamily? = null): Typography {
    val base = Typography()
    fun TextStyle.m(size: Float, line: Float, weight: androidx.compose.ui.text.font.FontWeight) = copy(
        fontFamily = family ?: androidx.compose.ui.text.font.FontFamily.Default,
        fontSize = size.sp, lineHeight = line.sp, fontWeight = weight, letterSpacing = 0.sp,
    ).scale(factor).bidi()
    val n = androidx.compose.ui.text.font.FontWeight.Normal
    val md = androidx.compose.ui.text.font.FontWeight.Medium
    val sb = androidx.compose.ui.text.font.FontWeight.SemiBold
    return Typography(
        displayLarge = base.displayLarge.m(34f, 40f, n),
        displayMedium = base.displayMedium.m(30f, 36f, n),
        displaySmall = base.displaySmall.m(26f, 32f, n),
        headlineLarge = base.headlineLarge.m(24f, 30f, sb),
        headlineMedium = base.headlineMedium.m(22f, 28f, sb),
        headlineSmall = base.headlineSmall.m(20f, 26f, sb),
        titleLarge = base.titleLarge.m(17f, 23f, sb),
        titleMedium = base.titleMedium.m(14.5f, 20f, md),
        titleSmall = base.titleSmall.m(13.5f, 19f, md),
        bodyLarge = base.bodyLarge.m(14f, 20f, n),
        bodyMedium = base.bodyMedium.m(14f, 20f, n),
        bodySmall = base.bodySmall.m(12f, 17f, n),
        labelLarge = base.labelLarge.m(13.5f, 18f, md),
        labelMedium = base.labelMedium.m(12f, 16f, md),
        labelSmall = base.labelSmall.m(11f, 15f, md),
    )
}

private fun scaledTypography(factor: Float): Typography {
    val base = Typography()
    return Typography(
        displayLarge = base.displayLarge.scale(factor).bidi(),
        displayMedium = base.displayMedium.scale(factor).bidi(),
        displaySmall = base.displaySmall.scale(factor).bidi(),
        headlineLarge = base.headlineLarge.scale(factor).bidi(),
        headlineMedium = base.headlineMedium.scale(factor).bidi(),
        headlineSmall = base.headlineSmall.scale(factor).bidi(),
        titleLarge = base.titleLarge.scale(factor).bidi(),
        titleMedium = base.titleMedium.scale(factor).bidi(),
        titleSmall = base.titleSmall.scale(factor).bidi(),
        bodyLarge = base.bodyLarge.scale(factor).bidi(),
        bodyMedium = base.bodyMedium.scale(factor).bidi(),
        bodySmall = base.bodySmall.scale(factor).bidi(),
        labelLarge = base.labelLarge.scale(factor).bidi(),
        labelMedium = base.labelMedium.scale(factor).bidi(),
        labelSmall = base.labelSmall.scale(factor).bidi(),
    )
}
