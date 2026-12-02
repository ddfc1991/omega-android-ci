package com.omegabot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * [omegabot 1.0.3] Skin tokens readable from anywhere (also from plain
 * functions that pick a colour, e.g. `when (kind) -> …`). Backed by snapshot
 * state, so a composable that reads one recomposes when the skin changes.
 * Replaces the hard-coded iOS system colours (#007AFF, #34C759, #FF9500,
 * #FF3B30, #8E8E93 …) that used to bypass the skin.
 */
object OmegaTokens {
    internal var current by mutableStateOf(OmegaSkins.OpenBot)

    /** Primary accent (was iOS blue #007AFF). */
    val accent: Color get() = current.accent
    /** Secondary accent (was iOS indigo / purple / teal). */
    val accent2: Color get() = current.accent2
    val onAccent: Color get() = current.onAccent
    /** Success (was #34C759). */
    val ok: Color get() = current.ok
    /** Warning (was #FF9500 / #FFCC00). */
    val warn: Color get() = current.warn
    /** Error / destructive (was #FF3B30). */
    val bad: Color get() = current.bad
    val ink: Color get() = current.ink
    /** Secondary text / muted icon (was #8E8E93). */
    val ink2: Color get() = current.ink2
    val surface: Color get() = current.surface
    val surface2: Color get() = current.surface2
    val edge: Color get() = current.edge
}

/**
 * [omegabot 1.0.3] Drop-in for Material `TopAppBar` / `CenterAlignedTopAppBar`
 * (same parameter names) that draws the Omega bar: centred 18sp bold title,
 * the navigation icon inside a round glass button, actions on the right.
 * `colors` / `scrollBehavior` / `expandedHeight` are accepted for source
 * compatibility and ignored: the bar always follows the skin.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmegaAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    expandedHeight: Dp = 48.dp,
    windowInsets: WindowInsets = TopAppBarDefaults.windowInsets,
    @Suppress("UNUSED_PARAMETER") colors: TopAppBarColors? = null,
    @Suppress("UNUSED_PARAMETER") scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    val s = LocalOmegaSkin.current
    CompositionLocalProvider(LocalContentColor provides s.ink) {
        Box(modifier.fillMaxWidth().windowInsetsPadding(windowInsets).padding(horizontal = 12.dp, vertical = 8.dp).height(48.dp)) {
            // Glass circle behind the navigation icon, only when there is one.
            Box(
                Modifier.align(Alignment.CenterStart).drawBehind {
                    if (size.width > 1f) drawCircle(s.glass, radius = 20.dp.toPx())
                },
                contentAlignment = Alignment.Center,
            ) { navigationIcon() }
            Box(Modifier.align(Alignment.Center).padding(horizontal = 56.dp)) {
                ProvideTextStyle(OmegaType.Row.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold, color = s.ink)) { title() }
            }
            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp), content = actions)
        }
    }
}

