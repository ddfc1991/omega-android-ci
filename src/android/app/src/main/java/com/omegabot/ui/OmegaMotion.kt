package com.omegabot.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.material3.ColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import kotlinx.coroutines.delay

/** Color tween for a skin switch (crossfade of every role). */
@Composable
fun animatedScheme(target: ColorScheme, reduceMotion: Boolean): ColorScheme {
    val spec = tween<Color>(if (reduceMotion) 0 else 520, easing = FastOutSlowInEasing)
    return target.copy(
        primary = ac(target.primary, spec, "p"),
        onPrimary = ac(target.onPrimary, spec, "op"),
        primaryContainer = ac(target.primaryContainer, spec, "pc"),
        secondary = ac(target.secondary, spec, "s"),
        secondaryContainer = ac(target.secondaryContainer, spec, "sc"),
        tertiary = ac(target.tertiary, spec, "t"),
        onBackground = ac(target.onBackground, spec, "ob"),
        surface = ac(target.surface, spec, "su"),
        onSurface = ac(target.onSurface, spec, "os"),
        surfaceVariant = ac(target.surfaceVariant, spec, "sv"),
        onSurfaceVariant = ac(target.onSurfaceVariant, spec, "osv"),
        surfaceContainer = ac(target.surfaceContainer, spec, "scn"),
        surfaceContainerHigh = ac(target.surfaceContainerHigh, spec, "sch"),
        outlineVariant = ac(target.outlineVariant, spec, "ov"),
    )
}

/** Animated copy of a skin so Omega surfaces tween on switch too. */
@Composable
fun animatedSkin(s: OmegaSkin): OmegaSkin {
    val reduce = LocalReduceMotion.current
    val spec = tween<Color>(if (reduce) 0 else 520, easing = FastOutSlowInEasing)
    return s.copy(
        bg = ac(s.bg, spec, "bg"), surface = ac(s.surface, spec, "su"), surface2 = ac(s.surface2, spec, "su2"), edge = ac(s.edge, spec, "e"),
        ink = ac(s.ink, spec, "i"), ink2 = ac(s.ink2, spec, "i2"), ink3 = ac(s.ink3, spec, "i3"),
        accent = ac(s.accent, spec, "a"), accent2 = ac(s.accent2, spec, "a2"), onAccent = ac(s.onAccent, spec, "oa"),
    )
}

/** Spring press-scale + light haptic on tap. */
fun Modifier.pressable(enabled: Boolean = true, haptic: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val scale by animateFloatAsState(
        if (pressed && !reduce) 0.95f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow), label = "press",
    )
    val h = LocalHapticFeedback.current
    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(interactionSource = interaction, indication = null, enabled = enabled) {
            if (haptic) h.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        }
}

/** List item stagger-in: fades + rises in, delayed by its index. */
fun Modifier.staggerIn(index: Int, key: Any? = Unit): Modifier = composed {
    val reduce = LocalReduceMotion.current
    var shown by remember(key) { mutableStateOf(reduce) }
    LaunchedEffect(key) {
        if (!shown) { delay((index.coerceAtMost(12) * 38L)); shown = true }
    }
    val p by animateFloatAsState(
        if (shown) 1f else 0f,
        spring(dampingRatio = 0.82f, stiffness = Spring.StiffnessLow), label = "stagger",
    )
    this.graphicsLayer {
        alpha = p
        translationY = (1f - p) * 36f
        val sc = 0.96f + 0.04f * p
        scaleX = sc; scaleY = sc
    }
}

@Composable
private fun ac(c: Color, spec: androidx.compose.animation.core.AnimationSpec<Color>, label: String): Color =
    animateColorAsState(c, spec, label = label).value
