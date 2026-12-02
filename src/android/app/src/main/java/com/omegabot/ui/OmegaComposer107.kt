package com.omegabot.ui

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.dp
import com.openminis.app.tools.AgentToolSwitch

/**
 * [omegabot 1.0.7] Single-line composer pill.
 *
 * [inline] = Omega chat: the last child (the button row: mic ↔ send) sits at the END of the
 * same line as the text field, bottom-aligned, so the pill grows only as the text wraps.
 * Every other child (text field / waveform branch) takes the remaining width and stacks.
 * [inline] = false keeps the stock two-row layout (children stacked full width).
 */
@Composable
fun OmegaInlineComposer(inline: Boolean, content: @Composable () -> Unit) {
    Layout(content = content) { ms, c ->
        if (ms.isEmpty()) return@Layout layout(c.minWidth, c.minHeight) {}
        val w = c.maxWidth
        if (!inline || ms.size < 2 || w == Constraints.Infinity) {
            val ps = ms.map { it.measure(c.copy(minHeight = 0)) }
            val h = ps.sumOf { it.height }
            return@Layout layout(w.takeIf { it != Constraints.Infinity } ?: (ps.maxOfOrNull { it.width } ?: 0), h) {
                var y = 0; ps.forEach { it.placeRelative(0, y); y += it.height }
            }
        }
        val btnW = 92.dp.roundToPx().coerceAtMost(w / 2)
        val btn = ms.last().measure(Constraints(minWidth = btnW, maxWidth = btnW))
        val fieldC = Constraints(minWidth = 0, maxWidth = (w - btnW).coerceAtLeast(0))
        val fields = ms.dropLast(1).map { it.measure(fieldC) }
        val fieldsH = fields.sumOf { it.height }
        val h = maxOf(fieldsH, btn.height)
        layout(w, h) {
            var y = (h - fieldsH) / 2
            fields.forEach { it.placeRelative(0, y); y += it.height }
            btn.placeRelative(w - btnW, h - btn.height)
        }
    }
}

/** [omegabot 1.0.7] Pops a control in (0.6→1 scale + fade) the first time it is composed — the mic ↔ send morph. */
fun OmegaPopInModifier(key: Any): Modifier = Modifier.composed {
    val reduce = LocalReduceMotion.current
    val p = remember(key) { Animatable(if (reduce) 1f else 0f) }
    LaunchedEffect(key) { if (!reduce) p.animateTo(1f, spring(dampingRatio = Spring.DampingRatioMediumBouncy, stiffness = Spring.StiffnessMedium)) }
    graphicsLayer { val v = p.value; alpha = v; val sc = 0.6f + 0.4f * v; scaleX = sc; scaleY = sc }
}

/** [omegabot 1.0.7] Round + outside the composer pill (opens the attach / toggles menu). */
@Composable
fun OmegaComposerPlus(modifier: Modifier = Modifier, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Box(
        modifier.size(42.dp).clip(CircleShape).background(s.surface2)
            .border(0.8.dp, s.edge.copy(alpha = 0.7f), CircleShape)
            .pressable(onClick = onClick).testTag("omega_composer_plus"),
        contentAlignment = Alignment.Center,
    ) { OmegaGlyph(OmegaIcons.plus, "添加", tint = s.ink, size = 20.dp) }
}

/** [omegabot 1.0.7] 联网 / 深度思考 as the first two items of the + menu (were icon chips in the card). */
@Composable
fun OmegaComposerMenuToggles(thinkingOn: Boolean, thinkingSupported: Boolean, onThinking: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val hap = LocalHapticFeedback.current
    var web by remember { mutableStateOf(AgentToolSwitch.BROWSER.isEnabled(ctx)) }
    DropdownMenuItem(
        text = { Text(if (web) "联网：已开" else "联网：已关", color = s.ink) },
        leadingIcon = { OmegaGlyph(OmegaIcons.globe, null, tint = if (web) s.accent else s.ink2, size = 18.dp) },
        onClick = {
            web = !web
            hap.performHapticFeedback(if (web) HapticFeedbackType.ToggleOn else HapticFeedbackType.ToggleOff)
            AgentToolSwitch.BROWSER.setEnabled(ctx, web)
            OmegaToast.show(if (web) "联网已开：Omega 可以打开网页查资料" else "联网已关：本轮只用已有知识和本机工具")
        },
        modifier = Modifier.testTag("omega_menu_联网"),
    )
    DropdownMenuItem(
        text = { Text(if (thinkingOn) "深度思考：已开" else "深度思考：已关", color = s.ink) },
        leadingIcon = { OmegaGlyph(OmegaIcons.zap, null, tint = if (thinkingOn) s.accent else s.ink2, size = 18.dp) },
        onClick = {
            if (thinkingSupported) onThinking() else OmegaToast.show("当前模型不支持深度思考，可以在模型选择里换一个推理模型", OmegaToastData.Tone.WARN)
        },
        modifier = Modifier.testTag("omega_menu_深度思考"),
    )
}
