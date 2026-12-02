package com.omegabot.ui

import android.content.Context
import android.provider.Settings
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [omegabot] Omega skin system — ONE token set per skin. Every Omega surface
 * (shell, tab bar, orb, pebbles, cards) and the Material ColorScheme used by
 * the original screens are derived from these tokens, so swapping a skin is a
 * single value change. Layout/structure follow the Hermes-HQ design
 * (adapted from ddfc1991/miga ui/hq, Apache-2.0).
 */
@Immutable
data class OmegaSkin(
    val id: String,
    val name: String,
    val tagline: String,
    val dark: Boolean,
    val bg: Color,
    val surface: Color,
    val surface2: Color,
    val edge: Color,
    val ink: Color,
    val ink2: Color,
    val ink3: Color,
    val accent: Color,
    val accent2: Color,
    val onAccent: Color,
    val ok: Color = Color(0xFF30D158),
    val warn: Color = Color(0xFFFFB020),
    val bad: Color = Color(0xFFFF453A),
) {
    val glass: Color get() = if (dark) Color.White.copy(alpha = 0.07f) else Color.Black.copy(alpha = 0.045f)
    val glassEdge: Color get() = if (dark) Color.White.copy(alpha = 0.12f) else Color.Black.copy(alpha = 0.08f)
    val accentBrush: Brush get() = Brush.linearGradient(listOf(accent, accent2))
}

object OmegaSkins {
    /**
     * [omegabot 1.0.2] True black with a single neutral (white) accent: the
     * default. Before 1.0.2 the default was [Aurora], whose accent is electric
     * purple (0xFF7C5CFF), which is why the selected tab pill, the progress bar
     * and the onboarding dot all read purple on a "black" phone.
     */
    val Mono = OmegaSkin(
        id = "mono", name = "纯黑", tagline = "纯黑 · 一点白", dark = true,
        bg = Color(0xFF000000), surface = Color(0xFF111113), surface2 = Color(0xFF18181B), edge = Color(0xFF27272A),
        ink = Color(0xFFF5F5F7), ink2 = Color(0xFF8E8E93), ink3 = Color(0xFFC7C7CC),
        accent = Color(0xFFF5F5F7), accent2 = Color(0xFFA1A1AA), onAccent = Color(0xFF0A0A0A),
    )
    val Aurora = OmegaSkin(
        id = "aurora", name = "极光", tagline = "黑底 · 电紫到青", dark = true,
        bg = Color(0xFF000000), surface = Color(0xFF111114), surface2 = Color(0xFF17171C), edge = Color(0xFF26262E),
        ink = Color(0xFFF5F5F7), ink2 = Color(0xFF8E8E98), ink3 = Color(0xFFC9C9D1),
        accent = Color(0xFF7C5CFF), accent2 = Color(0xFF22D3EE), onAccent = Color.White,
    )
    val ObsidianGold = OmegaSkin(
        id = "obsidian", name = "曜石金", tagline = "曜石黑 · 香槟金", dark = true,
        bg = Color(0xFF050505), surface = Color(0xFF121110), surface2 = Color(0xFF191714), edge = Color(0xFF2A2621),
        ink = Color(0xFFF3EFE7), ink2 = Color(0xFF948C7E), ink3 = Color(0xFFCFC6B6),
        accent = Color(0xFFC9A86A), accent2 = Color(0xFFE8D3A2), onAccent = Color(0xFF1A1408),
    )
    val Midnight = OmegaSkin(
        id = "midnight", name = "午夜蓝", tagline = "深海军蓝 · 冰蓝", dark = true,
        bg = Color(0xFF0B1020), surface = Color(0xFF121A2E), surface2 = Color(0xFF172038), edge = Color(0xFF243052),
        ink = Color(0xFFEAF0FF), ink2 = Color(0xFF8592B3), ink3 = Color(0xFFC3CCE4),
        accent = Color(0xFF8FC8FF), accent2 = Color(0xFFB8E6FF), onAccent = Color(0xFF07142A),
    )
    val Jade = OmegaSkin(
        id = "jade", name = "墨玉", tagline = "炭灰 · 玉绿", dark = true,
        bg = Color(0xFF0E1110), surface = Color(0xFF161A18), surface2 = Color(0xFF1C211F), edge = Color(0xFF2A302D),
        ink = Color(0xFFEDF3F0), ink2 = Color(0xFF8A9690), ink3 = Color(0xFFC6D1CB),
        accent = Color(0xFF3FB68B), accent2 = Color(0xFF8ED9B9), onAccent = Color(0xFF04140D),
    )
    val Paper = OmegaSkin(
        id = "paper", name = "纸白", tagline = "象牙白 · 墨黑 · 一点朱", dark = false,
        bg = Color(0xFFF7F4EE), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFF0ECE4), edge = Color(0xFFE2DDD2),
        ink = Color(0xFF141414), ink2 = Color(0xFF6E6A63), ink3 = Color(0xFF3A3834),
        accent = Color(0xFF141414), accent2 = Color(0xFFC8442F), onAccent = Color.White,
        ok = Color(0xFF2E8B57), warn = Color(0xFFB7791F), bad = Color(0xFFC8442F),
    )
    val Ember = OmegaSkin(
        id = "ember", name = "赤陶", tagline = "暖黑 · 赤陶橙", dark = true,
        bg = Color(0xFF120D0B), surface = Color(0xFF1B1411), surface2 = Color(0xFF221915), edge = Color(0xFF33261F),
        ink = Color(0xFFF6EDE7), ink2 = Color(0xFF9D8B80), ink3 = Color(0xFFD8C7BC),
        accent = Color(0xFFE07A4F), accent2 = Color(0xFFF2B48C), onAccent = Color(0xFF1E0D05),
    )

    /**
     * [omegabot 1.0.5] OpenBot look (融合 OpenBot): soft near-black (#121212) canvas with
     * lifted grey cards, white type and a lilac accent; and its light twin. The default.
     */
    val OpenBot = OmegaSkin(
        id = "openbot", name = "OpenBot 夜", tagline = "柔黑 · 灰卡片 · 丁香紫", dark = true,
        bg = Color(0xFF121212), surface = Color(0xFF1B1B1C), surface2 = Color(0xFF242426), edge = Color(0xFF303033),
        ink = Color(0xFFF5F5F6), ink2 = Color(0xFF9D9DA3), ink3 = Color(0xFFD2D2D6),
        accent = Color(0xFFC9A8F5), accent2 = Color(0xFF9B7BEF), onAccent = Color(0xFF1A1024),
    )
    val OpenBotDay = OmegaSkin(
        id = "openbot_light", name = "OpenBot 昼", tagline = "浅灰底 · 白卡片 · 紫", dark = false,
        bg = Color(0xFFF4F4F6), surface = Color(0xFFFFFFFF), surface2 = Color(0xFFEAEAED), edge = Color(0xFFDADADF),
        ink = Color(0xFF121214), ink2 = Color(0xFF6C6C72), ink3 = Color(0xFF3A3A3E),
        accent = Color(0xFF7C4DDB), accent2 = Color(0xFFB08AF0), onAccent = Color.White,
        ok = Color(0xFF1F9E57), warn = Color(0xFFB7791F), bad = Color(0xFFD7372B),
    )

    val all: List<OmegaSkin> = listOf(OpenBot, OpenBotDay, Mono, Aurora, ObsidianGold, Midnight, Jade, Paper, Ember)
    fun byId(id: String?): OmegaSkin = all.firstOrNull { it.id == id } ?: OpenBot
}

/** Persisted skin + Omega UI prefs. */
object OmegaPrefs {
    private const val FILE = "omega_ui"
    private val _skin = object {
        var value: OmegaSkin
            get() = flow.value
            set(v) { flow.value = v; runCatching { OmegaTokens.current = v } }
        val flow = MutableStateFlow(OmegaSkins.OpenBot)
    }
    val skin: StateFlow<OmegaSkin> = _skin.flow.asStateFlow()
    @Volatile private var loaded = false

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        val prefs = p(ctx)
        // [omegabot 1.0.2] One-time: installs that never picked a skin, or sat on the
        // old default Aurora (purple accent), move to Mono, the true-black default.
        // Picking Aurora again in 外观 after this sticks.
        // [omegabot 1.0.5] One-time: installs on the old defaults (none / Aurora / Mono 纯黑)
        // move to the OpenBot look the user asked for (融合 OpenBot). Any skin picked in
        // 外观 after this sticks, Mono included.
        if (!prefs.getBoolean("skin_migrated_105", false)) {
            val cur = prefs.getString("skin", null)
            val next = if (cur == null || cur == "aurora" || cur == "mono") "openbot" else cur
            prefs.edit().putBoolean("skin_migrated_102", true).putBoolean("skin_migrated_105", true).putString("skin", next).apply()
            _skin.value = OmegaSkins.byId(next)
            return
        }
        _skin.value = OmegaSkins.byId(prefs.getString("skin", "openbot"))
    }

    fun setSkin(ctx: Context, skin: OmegaSkin) {
        p(ctx).edit().putString("skin", skin.id).putBoolean("skin_migrated_105", true).apply()
        _skin.value = skin
    }

    fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    /** System "remove animations" (animator scale 0) → reduce motion. */
    fun reduceMotion(ctx: Context): Boolean = runCatching {
        Settings.Global.getFloat(ctx.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
    }.getOrDefault(false)
}

/**
 * [omegabot 1.0.3] The one corner-radius scale. Omega components, the Mibot
 * design tokens (MibotRadius) and the Material shapes (MinisTheme) all read it.
 */
object OmegaRadius {
    val Chip: androidx.compose.ui.unit.Dp = 10.dp
    val Small: androidx.compose.ui.unit.Dp = 14.dp
    val Card: androidx.compose.ui.unit.Dp = 20.dp
    val Large: androidx.compose.ui.unit.Dp = 24.dp
    val Sheet: androidx.compose.ui.unit.Dp = 28.dp
    val Bar: androidx.compose.ui.unit.Dp = 30.dp
}

val LocalOmegaSkin = staticCompositionLocalOf { OmegaSkins.OpenBot }
val LocalReduceMotion = staticCompositionLocalOf { false }

/** Material scheme for the original screens, derived from the skin tokens. */
fun omegaColorScheme(s: OmegaSkin): ColorScheme = if (s.dark) darkColorScheme(
    primary = s.accent, onPrimary = s.onAccent,
    primaryContainer = s.accent.copy(alpha = 0.22f).compositeOn(s.surface), onPrimaryContainer = s.ink,
    secondary = s.accent2, onSecondary = s.onAccent,
    secondaryContainer = s.surface2, onSecondaryContainer = s.ink,
    tertiary = s.accent2, onTertiary = s.onAccent,
    tertiaryContainer = s.surface2, onTertiaryContainer = s.ink,
    background = Color.Transparent, onBackground = s.ink,
    surface = s.surface.copy(alpha = 0.92f), onSurface = s.ink,
    surfaceVariant = s.surface2, onSurfaceVariant = s.ink2,
    surfaceContainerLowest = s.bg, surfaceContainerLow = s.surface,
    surfaceContainer = s.surface, surfaceContainerHigh = s.surface2, surfaceContainerHighest = s.edge,
    outline = s.ink2, outlineVariant = s.edge,
    inverseSurface = s.ink, inverseOnSurface = s.bg,
    error = s.bad,
) else lightColorScheme(
    primary = s.accent, onPrimary = s.onAccent,
    primaryContainer = s.accent2.copy(alpha = 0.14f).compositeOn(s.surface), onPrimaryContainer = s.ink,
    secondary = s.accent2, onSecondary = Color.White,
    secondaryContainer = s.surface2, onSecondaryContainer = s.ink,
    tertiary = s.accent2, onTertiary = Color.White,
    tertiaryContainer = s.surface2, onTertiaryContainer = s.ink,
    background = Color.Transparent, onBackground = s.ink,
    surface = s.surface.copy(alpha = 0.94f), onSurface = s.ink,
    surfaceVariant = s.surface2, onSurfaceVariant = s.ink2,
    surfaceContainerLowest = s.surface, surfaceContainerLow = s.surface,
    surfaceContainer = s.surface2, surfaceContainerHigh = s.surface2, surfaceContainerHighest = s.edge,
    outline = s.ink2, outlineVariant = s.edge,
    inverseSurface = s.ink, inverseOnSurface = s.bg,
    error = s.bad,
)

private fun Color.compositeOn(bg: Color): Color {
    val a = alpha
    return Color(
        red = red * a + bg.red * (1 - a),
        green = green * a + bg.green * (1 - a),
        blue = blue * a + bg.blue * (1 - a),
        alpha = 1f,
    )
}

@Composable
fun omegaSkin(): OmegaSkin = LocalOmegaSkin.current
