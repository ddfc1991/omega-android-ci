package com.openminis.app.ui.glass

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext

/**
 * [fork/glass-ui] Colour scheme for glass-hosted screens (tab pages, the chat
 * list, the sidebar). Derived from the app's own scheme with the surface and
 * text roles replaced, so Material 3 components keep working unchanged.
 * Screens outside the glass shell (an open chat, sub-settings pages) keep the
 * user's normal theme.
 */
object GlassPalette {
    // A: dark dusk glass
    // [fork/mibot-v2] "Dusk" now means the night variant of the unified
    // Mibot design system, "Warm" the light cloud-sky variant.
    val DuskBackground = Color(0xFF121212)
    val DuskSurface = Color(0xFF1B1B1C)
    val DuskOn = Color(0xFFF5F5F6)
    val DuskOnMuted = Color(0xFF9D9DA3)
    val DuskAccent = Color(0xFFC9A8F5)
    val DuskTint = Color(0xFF161617)

    // B: warm-white minimal
    val WarmBackground = Color(0xFFF4F4F6)
    val WarmSurface = Color(0xFFFFFFFF)
    val WarmOn = Color(0xFF121214)
    val WarmOnMuted = Color(0xFF6C6C72)
    val WarmAccent = Color(0xFF7C4DDB)
    val WarmTint = Color(0xFFF8F8FA)

    fun scheme(base: ColorScheme, style: GlassStyle): ColorScheme = when (style) {
        GlassStyle.DUSK -> base.copy(
            primary = DuskAccent, onPrimary = Color(0xFF1A1024),
            primaryContainer = Color(0xFF3A3346), onPrimaryContainer = DuskOn,
            secondaryContainer = Color(0xFF242426), onSecondaryContainer = DuskOn,
            background = DuskBackground, onBackground = DuskOn,
            surface = DuskSurface, onSurface = DuskOn,
            surfaceVariant = Color(0xFF242426), onSurfaceVariant = DuskOnMuted,
            surfaceContainerLowest = Color(0xFF121212), surfaceContainerLow = Color(0xFF1B1B1C),
            surfaceContainer = Color(0xFF1B1B1C), surfaceContainerHigh = Color(0xFF242426),
            surfaceContainerHighest = Color(0xFF303033),
            outline = Color(0xFF9D9DA3), outlineVariant = Color(0xFF303033),
            inverseSurface = DuskOn, inverseOnSurface = DuskBackground,
        )
        GlassStyle.WARM -> base.copy(
            primary = WarmAccent, onPrimary = Color.White,
            primaryContainer = Color(0xFFEFE8FB), onPrimaryContainer = WarmOn,
            secondaryContainer = Color(0xFFEAEAED), onSecondaryContainer = WarmOn,
            background = WarmBackground, onBackground = WarmOn,
            surface = WarmSurface, onSurface = WarmOn,
            surfaceVariant = Color(0xFFEAEAED), onSurfaceVariant = WarmOnMuted,
            surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFFFFFFF),
            surfaceContainer = Color(0xFFEAEAED), surfaceContainerHigh = Color(0xFFEAEAED),
            surfaceContainerHighest = Color(0xFFDADADF),
            outline = Color(0xFF6C6C72), outlineVariant = Color(0xFFDADADF),
            inverseSurface = WarmOn, inverseOnSurface = WarmBackground,
        )
    }
}

val LocalGlassStyle = staticCompositionLocalOf { GlassStyle.DUSK }

@Composable
fun currentGlassSettings(): GlassSettings {
    val context = LocalContext.current
    val s by remember(context) { GlassPrefs.flow(context) }.collectAsState()
    return s
}

/**
 * [fork/mibot-v2] Glass pages now share the app-wide Mibot scheme (one design
 * system); this only publishes which variant is active for the few glass
 * components that pick hairlines/tints by it. With the Mibot theme off it
 * still applies the old glass palette.
 */
@Composable
fun GlassStyleTheme(content: @Composable () -> Unit) {
    if (com.openminis.app.ui.theme.LocalMibotActive.current) {
        val style = if (com.openminis.app.ui.theme.LocalMibotDark.current) GlassStyle.DUSK else GlassStyle.WARM
        CompositionLocalProvider(LocalGlassStyle provides style) { content() }
        return
    }
    val style = currentGlassSettings().style
    val scheme = GlassPalette.scheme(MaterialTheme.colorScheme, style)
    CompositionLocalProvider(LocalGlassStyle provides style) {
        MaterialTheme(colorScheme = scheme, typography = MaterialTheme.typography, shapes = MaterialTheme.shapes) {
            content()
        }
    }
}
