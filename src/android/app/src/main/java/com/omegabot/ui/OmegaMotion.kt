package com.omegabot.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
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
import androidx.compose.ui.unit.dp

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

/**
 * Spring press-scale + ripple + light haptic on tap.
 * [omegabot 1.0.7] Ripple added (was indication = null): every card, row, pinned agent and
 * round button now shows a bounded ripple inside its clip plus the 0.96 spring scale.
 * Scale is skipped when the system "remove animations" setting is on (LocalReduceMotion).
 */
fun Modifier.pressable(enabled: Boolean = true, haptic: Boolean = true, onClick: () -> Unit): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val scale by animateFloatAsState(
        if (pressed && !reduce) 0.96f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow), label = "press",
    )
    val h = LocalHapticFeedback.current
    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clickable(interactionSource = interaction, indication = androidx.compose.material3.ripple(), enabled = enabled) {
            if (haptic) h.performHapticFeedback(HapticFeedbackType.TextHandleMove)
            onClick()
        }
}

/** [omegabot 1.0.7] [pressable] with a long-press (LongPress haptic) — rows with a menu. */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
fun Modifier.pressableLong(onLongClick: () -> Unit, onClick: () -> Unit): Modifier = composed {
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val reduce = LocalReduceMotion.current
    val scale by animateFloatAsState(
        if (pressed && !reduce) 0.975f else 1f,
        spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMediumLow), label = "pressL",
    )
    val h = LocalHapticFeedback.current
    this
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .combinedClickable(
            interactionSource = interaction, indication = androidx.compose.material3.ripple(),
            onLongClick = { h.performHapticFeedback(HapticFeedbackType.LongPress); onLongClick() },
            onClick = { h.performHapticFeedback(HapticFeedbackType.TextHandleMove); onClick() },
        )
}

/** [omegabot 1.0.7] Moving highlight for skeletons and the "正在思考" label; static when motion is reduced. */
@Composable
fun rememberShimmerBrush(base: Color, highlight: Color, widthPx: Float = 600f): androidx.compose.ui.graphics.Brush {
    val reduce = LocalReduceMotion.current
    if (reduce) return androidx.compose.ui.graphics.SolidColor(base)
    val t = androidx.compose.animation.core.rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(
        initialValue = -widthPx, targetValue = widthPx * 2,
        animationSpec = androidx.compose.animation.core.infiniteRepeatable(tween(1300, easing = androidx.compose.animation.core.LinearEasing)),
        label = "shimmerX",
    )
    return androidx.compose.ui.graphics.Brush.linearGradient(
        colors = listOf(base, highlight, base),
        start = androidx.compose.ui.geometry.Offset(x, 0f),
        end = androidx.compose.ui.geometry.Offset(x + widthPx, 0f),
    )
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

/**
 * [omegabot 1.0.7] New-message enter animation (rise 14dp + fade + 0.98→1 scale).
 * Rows composed during the first 700 ms after a chat opens are the history being
 * loaded — those are remembered but never animated; later rows (a sent message, a new
 * reply) animate once. Off when the system "remove animations" setting is on.
 */
object OmegaEnterMemo {
    internal val seen = java.util.Collections.synchronizedSet(HashSet<String>())
    @Volatile internal var armedAt = 0L
    fun arm() { armedAt = android.os.SystemClock.uptimeMillis() + 700 }
}

fun Modifier.omegaMessageEnter(key: String): Modifier = composed {
    val reduce = LocalReduceMotion.current
    val animate = remember(key) {
        val fresh = OmegaEnterMemo.seen.add(key)
        fresh && !reduce && android.os.SystemClock.uptimeMillis() > OmegaEnterMemo.armedAt
    }
    if (!animate) return@composed this
    val p = remember(key) { androidx.compose.animation.core.Animatable(0f) }
    LaunchedEffect(key) { p.animateTo(1f, spring(dampingRatio = 0.85f, stiffness = Spring.StiffnessMediumLow)) }
    this.graphicsLayer {
        val v = p.value
        alpha = v
        translationY = (1f - v) * 14.dp.toPx()
        val sc = 0.98f + 0.02f * v
        scaleX = sc; scaleY = sc
    }
}
