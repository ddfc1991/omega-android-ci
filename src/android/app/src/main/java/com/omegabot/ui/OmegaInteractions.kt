package com.omegabot.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** One action revealed behind a swiped row. */
data class OmegaSwipeAction(val label: String, val glyph: OmegaGlyphDef, val color: Color, val onClick: () -> Unit)

/**
 * [omegabot 1.0.7] Swipe a list row: right reveals [start] (置顶), left reveals [end]
 * (归档 · 删除). The row snaps open at 30 % of the action width with a tick haptic, tap an
 * action to run it; a long fling past the whole width runs the first end action directly.
 * Plain pointer drags (no anchoredDraggable) so it builds on any foundation version.
 */
@Composable
fun OmegaSwipeRow(
    start: List<OmegaSwipeAction>,
    end: List<OmegaSwipeAction>,
    modifier: Modifier = Modifier,
    hint: Boolean = false,
    content: @Composable () -> Unit,
) {
    val density = LocalDensity.current
    val actW = with(density) { 78.dp.toPx() }
    val maxRight = actW * start.size
    val maxLeft = actW * end.size
    val off = remember { Animatable(0f) }
    val scope = rememberCoroutineScope()
    val haptic = LocalHapticFeedback.current
    val reduce = LocalReduceMotion.current
    val springSpec = spring<Float>(dampingRatio = Spring.DampingRatioLowBouncy, stiffness = Spring.StiffnessMediumLow)
    fun close() = scope.launch { if (reduce) off.snapTo(0f) else off.animateTo(0f, springSpec) }
    // [omegabot 1.0.7] Swipe affordance: the first home row nudges left once per install so the
    // 归档 · 删除 actions peek out, then springs back. Skipped when animations are off.
    val hintCtx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.LaunchedEffect(hint, reduce) {
        if (!hint || reduce || maxLeft == 0f || !OmegaUxHints.shouldShow(hintCtx, OmegaUxHints.SWIPE_ROW)) return@LaunchedEffect
        kotlinx.coroutines.delay(1100)
        if (off.value != 0f) return@LaunchedEffect
        OmegaUxHints.markShown(hintCtx, OmegaUxHints.SWIPE_ROW)
        off.animateTo(-actW * 0.6f, androidx.compose.animation.core.tween(320, easing = androidx.compose.animation.core.FastOutSlowInEasing))
        kotlinx.coroutines.delay(420)
        off.animateTo(0f, springSpec)
    }

    Box(modifier.fillMaxWidth()) {
        // Actions underneath.
        // Only the side being revealed is drawn, so a row at rest stays transparent over the backdrop.
        val v = off.value
        if (v != 0f) Row(Modifier.matchParentSize()) {
            if (v > 0f) Row(Modifier.fillMaxHeight()) {
                start.forEach { a -> SwipeActionCell(a, actW) { close(); a.onClick() } }
            }
            Spacer(Modifier.weight(1f))
            if (v < 0f) Row(Modifier.fillMaxHeight()) {
                end.forEach { a -> SwipeActionCell(a, actW) { close(); a.onClick() } }
            }
        }
        val bg = LocalOmegaSkin.current.bg
        Box(
            Modifier
                .offset { IntOffset(off.value.roundToInt(), 0) }
                .then(if (v != 0f) Modifier.background(bg) else Modifier)
                .pointerInput(start.size, end.size) {
                    var crossed = false
                    detectHorizontalDragGestures(
                        onDragStart = { crossed = false },
                        onDragEnd = {
                            val v = off.value
                            val target = when {
                                v > maxRight * 0.3f -> maxRight
                                v < -maxLeft * 0.3f -> -maxLeft
                                else -> 0f
                            }
                            scope.launch { if (reduce) off.snapTo(target) else off.animateTo(target, springSpec) }
                        },
                        onDragCancel = { close() },
                    ) { change, dx ->
                        change.consume()
                        val next = (off.value + dx).coerceIn(-maxLeft * 1.15f, maxRight * 1.15f)
                        val past = next > maxRight * 0.3f || next < -maxLeft * 0.3f
                        if (past && !crossed) { haptic.performHapticFeedback(HapticFeedbackType.TextHandleMove); crossed = true }
                        if (!past) crossed = false
                        scope.launch { off.snapTo(next) }
                    }
                },
        ) { content() }
    }
}

@Composable
private fun SwipeActionCell(a: OmegaSwipeAction, widthPx: Float, onClick: () -> Unit) {
    val w = with(LocalDensity.current) { widthPx.toDp() }
    Column(
        Modifier.width(w).fillMaxHeight().background(a.color).pressable(onClick = onClick).testTag("omega_swipe_" + a.label),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        OmegaGlyph(a.glyph, null, tint = Color.White, size = 20.dp)
        Spacer(Modifier.height(4.dp))
        Text(a.label, color = Color.White, fontSize = 12.sp, fontWeight = FontWeight.Medium)
    }
}

/** [omegabot 1.0.7] Loading placeholder shaped like a home list row (avatar + two lines), shimmering. */
@Composable
fun OmegaSkeletonRow(modifier: Modifier = Modifier) {
    val s = LocalOmegaSkin.current
    val brush = rememberShimmerBrush(s.surface2, s.surface2.copy(alpha = 0.45f).compositeOver(s.ink.copy(alpha = 0.10f)))
    Row(modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 12.dp).testTag("omega_skeleton"), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(52.dp).clip(CircleShape).background(brush))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth(0.55f).height(14.dp).clip(RoundedCornerShape(7.dp)).background(brush))
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(0.85f).height(12.dp).clip(RoundedCornerShape(6.dp)).background(brush))
        }
    }
}

private fun Color.compositeOver(other: Color): Color {
    val a = alpha + other.alpha * (1 - alpha)
    if (a == 0f) return Color.Transparent
    return Color(
        (red * alpha + other.red * other.alpha * (1 - alpha)) / a,
        (green * alpha + other.green * other.alpha * (1 - alpha)) / a,
        (blue * alpha + other.blue * other.alpha * (1 - alpha)) / a, a,
    )
}

/**
 * [omegabot 1.0.7] Empty state: a drawn illustration (plush face on soft rings with a
 * floating badge glyph), a title, one helpful line and a primary CTA.
 */
@Composable
fun OmegaIllustratedEmpty(
    title: String,
    body: String,
    cta: String,
    onCta: () -> Unit,
    badge: OmegaGlyphDef,
    faceShape: OmegaBlobShape = OmegaBlobShape.PEBBLE,
    faceColor: Color = OmegaFaceGrey,
    modifier: Modifier = Modifier,
    secondary: String? = null,
    onSecondary: (() -> Unit)? = null,
) {
    val s = LocalOmegaSkin.current
    Column(modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 20.dp).testTag("omega_empty_state"), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(180.dp), contentAlignment = Alignment.Center) {
            val ring = s.accent
            Canvas(Modifier.matchParentSize()) {
                val c = Offset(size.width / 2, size.height / 2)
                drawCircle(Brush.radialGradient(listOf(ring.copy(alpha = 0.22f), Color.Transparent), c, size.minDimension / 2), size.minDimension / 2, c)
                drawCircle(ring.copy(alpha = 0.18f), size.minDimension * 0.36f, c, style = Stroke(1.2.dp.toPx()))
                drawCircle(ring.copy(alpha = 0.10f), size.minDimension * 0.47f, c, style = Stroke(1.dp.toPx()))
                drawCircle(ring.copy(alpha = 0.55f), 3.dp.toPx(), Offset(size.width * 0.18f, size.height * 0.32f))
                drawCircle(ring.copy(alpha = 0.35f), 2.dp.toPx(), Offset(size.width * 0.84f, size.height * 0.70f))
            }
            OmegaBlobFace(faceShape, faceColor, 84.dp)
            Box(
                Modifier.align(Alignment.TopEnd).padding(top = 30.dp, end = 30.dp).size(40.dp).clip(CircleShape).background(s.surface2),
                contentAlignment = Alignment.Center,
            ) { OmegaGlyph(badge, null, tint = s.accent, size = 20.dp) }
        }
        Spacer(Modifier.height(8.dp))
        Text(title, style = OmegaType.Body.copy(fontSize = 18.sp, fontWeight = FontWeight.SemiBold), color = s.ink, textAlign = TextAlign.Center)
        Spacer(Modifier.height(6.dp))
        Text(body, style = OmegaType.Body.copy(fontSize = 14.sp, lineHeight = 20.sp), color = s.ink2, textAlign = TextAlign.Center)
        Spacer(Modifier.height(18.dp))
        Text(
            cta, color = s.onAccent, style = OmegaType.Body.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold),
            modifier = Modifier.clip(RoundedCornerShape(50)).background(s.accent).pressable(onClick = onCta)
                .padding(horizontal = 26.dp, vertical = 12.dp).testTag("omega_empty_cta"),
        )
        if (secondary != null && onSecondary != null) {
            Spacer(Modifier.height(10.dp))
            Text(secondary, color = s.ink2, style = OmegaType.Body.copy(fontSize = 14.sp),
                modifier = Modifier.clip(RoundedCornerShape(50)).pressable(onClick = onSecondary).padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }
}
