package com.omegabot.ui

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * [omegabot 1.0.4] Form pieces for the de-Mibot pages (人格 / 技能 / 记忆 / MCP /
 * 外观 / 引擎): filled fields instead of outlined boxes, a segmented control
 * instead of the light-blue pills, the Omega switch, bordered cards, icon
 * tiles, and a richer empty state (mockups 08–12).
 */

/** Card surface used by every 1.0.4 page: skin surface, hairline edge, 20dp radius. */
@Composable
fun OmegaCard(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val s = LocalOmegaSkin.current
    val shape = RoundedCornerShape(OmegaRadius.Card)
    Column(
        modifier.clip(shape).background(if (s.dark) s.surface else Color.White).border(0.8.dp, s.edge.copy(alpha = if (s.dark) 0.9f else 0.6f), shape),
        content = content,
    )
}

/** Hairline between rows inside an [OmegaCard]. */
@Composable
fun OmegaDivider(start: Dp = 0.dp) {
    val s = LocalOmegaSkin.current
    Box(Modifier.padding(start = start).fillMaxWidth().height(0.6.dp).background(s.edge.copy(alpha = 0.8f)))
}

/** Rounded square with a tinted background holding a glyph (list rows, quick grid). */
@Composable
fun OmegaIconTile(glyph: OmegaGlyphDef, tint: Color, modifier: Modifier = Modifier, size: Dp = 44.dp, iconSize: Dp = 22.dp) {
    // [omegabot 1.0.4b] 彩色方块: solid colour tile + white glyph; other styles keep the soft 16% tile.
    if (OmegaIconState.style == OmegaIconStyle.CLASSIC) {
        Box(modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(tint), contentAlignment = Alignment.Center) {
            OmegaTileGlyph(glyph, iconSize, Color.White)
        }
        return
    }
    Box(modifier.size(size).clip(RoundedCornerShape(size * 0.3f)).background(tint.copy(alpha = 0.16f)), contentAlignment = Alignment.Center) {
        OmegaGlyph(glyph, null, tint = tint, size = iconSize)
    }
}

/** One list row: icon tile, title + subtitle, trailing text, chevron. */
@Composable
fun OmegaListRow(
    title: String,
    modifier: Modifier = Modifier,
    sub: String? = null,
    glyph: OmegaGlyphDef? = null,
    glyphTint: Color? = null,
    trailing: String? = null,
    trailingColor: Color? = null,
    chevron: Boolean = true,
    danger: Boolean = false,
    end: (@Composable RowScope.() -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val s = LocalOmegaSkin.current
    Row(
        modifier.fillMaxWidth().then(if (onClick != null) Modifier.pressable(onClick = onClick) else Modifier)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (glyph != null) { OmegaIconTile(glyph, glyphTint ?: s.accent); Spacer(Modifier.width(14.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = OmegaType.Row, color = if (danger) s.bad else s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub != null) Text(sub, style = OmegaType.Caption, color = s.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        if (trailing != null) { Spacer(Modifier.width(8.dp)); Text(trailing, style = OmegaType.Caption.copy(fontWeight = FontWeight.Medium), color = trailingColor ?: s.ink2, maxLines = 1) }
        if (end != null) { Spacer(Modifier.width(8.dp)); end() }
        if (chevron && onClick != null && end == null) { Spacer(Modifier.width(6.dp)); OmegaGlyph(OmegaIcons.chevRight, null, tint = s.ink2, size = 18.dp) }
    }
}

/** Section caption above a card (「AI 与模型」). */
@Composable
fun OmegaSectionTitle(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    val s = LocalOmegaSkin.current
    Row(modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.ink2, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) Text(action, style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.accent, modifier = Modifier.pressable(onClick = onAction))
    }
}

/**
 * Segmented control (手动 / 半自动 / 全自动, 自动 / 中文 / English, 编辑 / 预览):
 * a filled track with a raised pill that slides to the selected option.
 */
@Composable
fun OmegaSegmented(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    glyphs: List<OmegaGlyphDef?>? = null,
    height: Dp = 44.dp,
    badges: List<Int>? = null,
) {
    val s = LocalOmegaSkin.current
    val reduce = LocalReduceMotion.current
    val track = if (s.dark) s.surface2 else Color.Black.copy(alpha = 0.05f)
    val pill = if (s.dark) s.edge.copy(alpha = 0.95f) else Color.White
    val shape = RoundedCornerShape(OmegaRadius.Small)
    BoxWithConstraints(modifier.fillMaxWidth().height(height).clip(shape).background(track).border(0.6.dp, s.edge.copy(alpha = 0.7f), shape).padding(4.dp)) {
        val n = options.size.coerceAtLeast(1)
        val seg = maxWidth / n
        val x by animateDpAsState(seg * selected.coerceIn(0, n - 1), if (reduce) tween(0) else spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow), label = "segX")
        Box(Modifier.offset(x = x).width(seg).fillMaxHeight().clip(RoundedCornerShape(OmegaRadius.Small - 4.dp)).background(pill))
        Row(Modifier.fillMaxSize()) {
            options.forEachIndexed { i, label ->
                val sel = i == selected
                val col by animateColorAsState(if (sel) s.ink else s.ink2, tween(200), label = "segC$i")
                Row(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(OmegaRadius.Small - 4.dp)).pressable { onSelect(i) },
                    horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                ) {
                    glyphs?.getOrNull(i)?.let { OmegaGlyph(it, null, tint = col, size = 16.dp); Spacer(Modifier.width(6.dp)) }
                    Text(label, style = OmegaType.Body.copy(fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal), color = col, maxLines = 1)
                    val b = badges?.getOrNull(i) ?: 0
                    if (b > 0) {
                        Spacer(Modifier.width(6.dp))
                        Text(b.toString(), style = OmegaType.Caption, color = s.ink2, modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(s.glass).padding(horizontal = 6.dp))
                    }
                }
            }
        }
    }
}

/** The Omega switch: skin accent track when on, quiet track when off. */
@Composable
fun OmegaSwitch(checked: Boolean, onCheckedChange: (Boolean) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true) {
    val s = LocalOmegaSkin.current
    // [omegabot 1.0.7] Toggle haptic (ToggleOn / ToggleOff) on every Omega switch.
    val h = androidx.compose.ui.platform.LocalHapticFeedback.current
    Switch(
        checked = checked, modifier = modifier, enabled = enabled,
        onCheckedChange = { v ->
            h.performHapticFeedback(if (v) androidx.compose.ui.hapticfeedback.HapticFeedbackType.ToggleOn else androidx.compose.ui.hapticfeedback.HapticFeedbackType.ToggleOff)
            onCheckedChange(v)
        },
        colors = SwitchDefaults.colors(
            checkedTrackColor = s.accent, checkedThumbColor = s.onAccent, checkedBorderColor = Color.Transparent,
            uncheckedTrackColor = if (s.dark) s.surface2 else Color.Black.copy(alpha = 0.08f), uncheckedThumbColor = s.ink2,
            uncheckedBorderColor = s.edge,
        ),
    )
}

/** Filled text field with its label inside the box (mockup 08). */
@Composable
fun OmegaFilledField(
    label: String,
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String? = null,
    singleLine: Boolean = true,
    minLines: Int = 1,
    maxLines: Int = if (singleLine) 1 else 8,
    textStyle: TextStyle = OmegaType.Body,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
) {
    val s = LocalOmegaSkin.current
    val shape = RoundedCornerShape(OmegaRadius.Small)
    Column(
        modifier.fillMaxWidth().clip(shape).background(if (s.dark) s.surface2 else Color.Black.copy(alpha = 0.04f))
            .border(0.6.dp, s.edge.copy(alpha = 0.7f), shape).padding(horizontal = 14.dp, vertical = 10.dp),
    ) {
        Text(label, style = OmegaType.Caption, color = s.ink2)
        Spacer(Modifier.height(2.dp))
        BasicTextField(
            value = value, onValueChange = onValueChange, singleLine = singleLine, minLines = minLines, maxLines = maxLines,
            textStyle = textStyle.copy(color = s.ink), cursorBrush = SolidColor(s.accent), keyboardOptions = keyboardOptions,
            modifier = Modifier.fillMaxWidth(),
            decorationBox = { inner ->
                Box {
                    if (value.isEmpty() && placeholder != null) Text(placeholder, style = textStyle, color = s.ink2.copy(alpha = 0.7f))
                    inner()
                }
            },
        )
    }
}

/** Small pill button; [primary] = accent fill, otherwise a quiet outlined pill. */
@Composable
fun OmegaPillButton(text: String, modifier: Modifier = Modifier, glyph: OmegaGlyphDef? = null, primary: Boolean = false, danger: Boolean = false, enabled: Boolean = true, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    val shape = RoundedCornerShape(50)
    val fg = when { primary -> s.onAccent; danger -> s.bad; else -> s.ink }
    Row(
        modifier.clip(shape)
            .then(if (primary) Modifier.background(s.accentBrush) else Modifier.background(if (danger) s.bad.copy(alpha = 0.12f) else s.glass).border(0.8.dp, if (danger) s.bad.copy(alpha = 0.5f) else s.edge, shape))
            .graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .pressable(enabled = enabled, onClick = onClick).padding(horizontal = 16.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (glyph != null) { OmegaGlyph(glyph, null, tint = fg, size = 17.dp); Spacer(Modifier.width(6.dp)) }
        Text(text, style = OmegaType.Body.copy(fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1)
    }
}

/** Richer empty state: glowing icon tile, title, body, primary + secondary action (mockup 11). */
@Composable
fun OmegaRichEmpty(
    glyph: OmegaGlyphDef,
    title: String,
    body: String,
    modifier: Modifier = Modifier,
    primary: String? = null,
    onPrimary: (() -> Unit)? = null,
    secondary: String? = null,
    secondaryGlyph: OmegaGlyphDef? = null,
    onSecondary: (() -> Unit)? = null,
) {
    val s = LocalOmegaSkin.current
    OmegaCard(modifier.fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(
                Modifier.size(64.dp).clip(RoundedCornerShape(20.dp))
                    .background(Brush.linearGradient(listOf(s.accent.copy(alpha = 0.30f), s.accent2.copy(alpha = 0.18f))))
                    .border(1.dp, s.accent.copy(alpha = 0.45f), RoundedCornerShape(20.dp)),
                contentAlignment = Alignment.Center,
            ) { OmegaGlyph(glyph, null, tint = s.ink, size = 28.dp) }
            Spacer(Modifier.height(14.dp))
            Text(title, style = OmegaType.Row.copy(fontWeight = FontWeight.Bold), color = s.ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text(body, style = OmegaType.Body, color = s.ink2, textAlign = TextAlign.Center)
            if ((primary != null && onPrimary != null) || (secondary != null && onSecondary != null)) {
                Spacer(Modifier.height(16.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    if (primary != null && onPrimary != null) OmegaPillButton(primary, glyph = OmegaIcons.plus, primary = true, onClick = onPrimary)
                    if (secondary != null && onSecondary != null) OmegaPillButton(secondary, glyph = secondaryGlyph, onClick = onSecondary)
                }
            }
        }
    }
}

/** Plain centred page header with back chevron (pushed pages in the 1.0.4 style). */
@Composable
fun OmegaPageScaffold(
    title: String,
    onBack: () -> Unit,
    actions: @Composable RowScope.() -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Box(Modifier.fillMaxSize()) {
        OmegaBackdrop()
        Column(Modifier.fillMaxSize()) {
            OmegaBar(title, onBack, actions = actions)
            content()
        }
    }
}
