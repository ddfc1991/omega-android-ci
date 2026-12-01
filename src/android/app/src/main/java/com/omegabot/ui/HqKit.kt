package com.omegabot.ui

import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omegabot.ui.icons.Lx
import androidx.compose.ui.focus.focusRequester
import androidx.compose.runtime.saveable.rememberSaveable

/**
 * [omegabot 1.0.3] Hermes-HQ component set. ONE set of pieces every page uses:
 * page canvas, glass pill top bar, large tab header, grouped rounded lists,
 * rows with tinted icon tiles, iOS-style toggles, chips, sheets, search field.
 * No borders: depth comes from soft fills only.
 */
object Hq {
    /** Spacing rhythm: 16dp inside groups, 20dp page gutters. */
    val Gutter: Dp = 16.dp
    val Page: Dp = 20.dp
    val GroupShape = RoundedCornerShape(18.dp)
    val CardShape = RoundedCornerShape(22.dp)
    val Toggle = Color(0xFF30D158)
}

/** The page canvas for the active skin: HQ near-black, Mono pure black, Paper warm white. */
fun hqCanvas(s: OmegaSkin): Color = s.bg

/** Group / card fill: a soft raised surface over the canvas. */
fun hqFill(s: OmegaSkin): Color = if (s.dark) s.surface else Color.White
fun hqFill2(s: OmegaSkin): Color = if (s.dark) s.surface2 else s.surface2

/** Typography (big titles lighter than 1.0.2: Bold not Black). */
object HqType {
    val Large = TextStyle(fontSize = 30.sp, lineHeight = 36.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp)
    val Title = TextStyle(fontSize = 20.sp, lineHeight = 26.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.3).sp)
    val Nav = TextStyle(fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.SemiBold)
    val Row = TextStyle(fontSize = 16.sp, lineHeight = 21.sp, fontWeight = FontWeight.Medium)
    val Body = TextStyle(fontSize = 15.sp, lineHeight = 22.sp)
    val Sub = TextStyle(fontSize = 13.sp, lineHeight = 18.sp)
    val Caption = TextStyle(fontSize = 12.sp, lineHeight = 16.sp)
    val Section = TextStyle(fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
    val Mono = TextStyle(fontSize = 12.5.sp, lineHeight = 18.sp, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
}

// ───────────────────────── top bars ─────────────────────────

/** Round glass button (back, ⋯, actions). */
@Composable
fun HqCircle(icon: ImageVector, desc: String?, modifier: Modifier = Modifier, size: Dp = 42.dp, tint: Color? = null, badge: Int = 0, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Box(modifier.size(size)) {
        Box(
            Modifier.fillMaxSize().clip(CircleShape).background(hqFill2(s).copy(alpha = if (s.dark) 0.92f else 1f)).pressable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, desc, tint = tint ?: s.ink, modifier = Modifier.size(size * 0.48f)) }
        if (badge > 0) HqBadge(badge, Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-2).dp))
    }
}

@Composable
fun HqBadge(n: Int, modifier: Modifier = Modifier) {
    Box(modifier.heightIn(min = 16.dp).widthIn(min = 16.dp).clip(CircleShape).background(Color(0xFFFF3B30)).padding(horizontal = 4.dp), contentAlignment = Alignment.Center) {
        Text(if (n > 99) "99+" else "$n", color = Color.White, style = TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, lineHeight = 12.sp))
    }
}

/**
 * HQ pushed-page bar: circular back, a centred glass pill (pebble + title, optional
 * status line under it), circular ⋯ / trailing.
 */
@Composable
fun HqTopBar(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    pebble: String? = null,
    pebbleColor: Color? = null,
    pebbleState: PebbleState = PebbleState.OFF,
    status: String? = null,
    statusColor: Color? = null,
    onTitleClick: (() -> Unit)? = null,
    onMore: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
) {
    val s = LocalOmegaSkin.current
    Column(modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = Hq.Gutter, vertical = 6.dp)) {
        Box(Modifier.fillMaxWidth().height(46.dp)) {
            Row(Modifier.align(Alignment.CenterStart), verticalAlignment = Alignment.CenterVertically) {
                when {
                    leading != null -> leading()
                    onBack != null -> HqCircle(Lx.ChevronLeft, "返回", onClick = onBack)
                }
            }
            Row(
                Modifier.align(Alignment.Center).padding(horizontal = 56.dp).clip(RoundedCornerShape(23.dp))
                    .background(hqFill2(s).copy(alpha = if (s.dark) 0.92f else 1f))
                    .then(if (onTitleClick != null) Modifier.pressable(onClick = onTitleClick) else Modifier)
                    .padding(start = if (pebble != null) 6.dp else 16.dp, end = 16.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (pebble != null) { PebbleFace(pebble, size = 28.dp, state = pebbleState, color = pebbleColor); Spacer(Modifier.width(8.dp)) }
                Text(title, style = HqType.Nav, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.align(Alignment.CenterEnd), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                trailing?.invoke(this)
                if (onMore != null) HqCircle(Lx.MoreHoriz, "更多", onClick = onMore)
            }
        }
        if (status != null) {
            Text(
                status, style = HqType.Caption.copy(fontWeight = FontWeight.Medium), color = statusColor ?: s.warn,
                modifier = Modifier.align(Alignment.CenterHorizontally).padding(top = 4.dp).clip(RoundedCornerShape(10.dp))
                    .background((statusColor ?: s.warn).copy(alpha = 0.14f)).padding(horizontal = 10.dp, vertical = 2.dp),
            )
        }
    }
}

/** Tab-root header: large left title + one glass pill of action icons. */
@Composable
fun HqLargeHeader(title: String, modifier: Modifier = Modifier, actions: List<Pair<ImageVector, () -> Unit>> = emptyList(), descs: List<String> = emptyList()) {
    val s = LocalOmegaSkin.current
    Row(modifier.fillMaxWidth().statusBarsPadding().padding(start = Hq.Page, end = Hq.Gutter, top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = HqType.Large, color = s.ink, modifier = Modifier.weight(1f), maxLines = 1)
        if (actions.isNotEmpty()) {
            Row(
                Modifier.clip(RoundedCornerShape(22.dp)).background(hqFill2(s).copy(alpha = if (s.dark) 0.92f else 1f)).padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                actions.forEachIndexed { i, (ic, f) ->
                    Box(Modifier.size(42.dp).clip(CircleShape).pressable(onClick = f), contentAlignment = Alignment.Center) {
                        Icon(ic, descs.getOrNull(i), tint = s.ink, modifier = Modifier.size(21.dp))
                    }
                }
            }
        }
    }
}

// ───────────────────────── page scaffold ─────────────────────────

/** Pushed page: canvas + HQ top bar + lazy content with consistent gutters. */
@Composable
fun HqPage(
    title: String,
    onBack: (() -> Unit)?,
    onMore: (() -> Unit)? = null,
    trailing: (@Composable RowScope.() -> Unit)? = null,
    bottomInset: Dp = 40.dp,
    content: LazyListScope.() -> Unit,
) {
    val s = LocalOmegaSkin.current
    Box(Modifier.fillMaxSize().background(hqCanvas(s))) {
        Column(Modifier.fillMaxSize()) {
            HqTopBar(title, onBack, onMore = onMore, trailing = trailing)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 6.dp, bottom = bottomInset + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding())) { content() }
        }
    }
}

// ───────────────────────── groups & rows ─────────────────────────

@Composable
fun HqSection(text: String, modifier: Modifier = Modifier, action: String? = null, onAction: (() -> Unit)? = null) {
    val s = LocalOmegaSkin.current
    Row(modifier.fillMaxWidth().padding(start = Hq.Page + 4.dp, end = Hq.Page, top = 18.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(text, style = HqType.Section, color = s.ink2, modifier = Modifier.weight(1f))
        if (action != null && onAction != null) Text(action, style = HqType.Sub.copy(fontWeight = FontWeight.Medium), color = s.accent2, modifier = Modifier.pressable(onClick = onAction))
    }
}

/** Rounded grouped list, separators inset past the icon tile. */
@Composable
fun HqGroup(modifier: Modifier = Modifier, content: @Composable ColumnScope.() -> Unit) {
    val s = LocalOmegaSkin.current
    Column(modifier.padding(horizontal = Hq.Gutter).fillMaxWidth().clip(Hq.GroupShape).background(hqFill(s))) {
        CompositionLocalProvider(com.omegabot.ui.hqcompat.LocalHqNested provides true) { content() }
    }
}

/** Muted category tints for icon tiles (not rainbow). */
object HqTint {
    val Slate = Color(0xFF6B7A8F); val Blue = Color(0xFF4F7BD9); val Teal = Color(0xFF3E9A8F); val Green = Color(0xFF4E9A62)
    val Amber = Color(0xFFC08A3E); val Rust = Color(0xFFB8644A); val Plum = Color(0xFF8A6BB0); val Rose = Color(0xFFB0606F); val Gray = Color(0xFF7D8088)
}

@Composable
fun HqIconTile(icon: ImageVector, tint: Color, size: Dp = 30.dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * 0.28f)).background(tint.copy(alpha = 0.92f)), contentAlignment = Alignment.Center) {
        Icon(icon, null, tint = Color.White, modifier = Modifier.size(size * 0.58f))
    }
}

/** One list row: tile, title + plain-Chinese subtitle, value, chevron / toggle / custom trailing. */
@Composable
fun HqRow(
    title: String,
    sub: String? = null,
    icon: ImageVector? = null,
    tint: Color = HqTint.Slate,
    value: String? = null,
    danger: Boolean = false,
    chevron: Boolean = true,
    divider: Boolean = true,
    toggle: Boolean? = null,
    onToggle: ((Boolean) -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: (() -> Unit)? = null,
) {
    val s = LocalOmegaSkin.current
    val click: (() -> Unit)? = onClick ?: if (toggle != null && onToggle != null) ({ onToggle(!toggle) }) else null
    Column {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 52.dp).then(if (click != null) Modifier.clickable(onClick = click) else Modifier)
                .padding(horizontal = Hq.Gutter, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) { HqIconTile(icon, if (danger) s.bad else tint); Spacer(Modifier.width(12.dp)) }
            Column(Modifier.weight(1f)) {
                Text(title, style = HqType.Row, color = if (danger) s.bad else s.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!sub.isNullOrBlank()) Text(sub, style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(top = 1.dp))
            }
            if (value != null) { Spacer(Modifier.width(8.dp)); Text(value, style = HqType.Sub, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 160.dp)) }
            when {
                toggle != null -> { Spacer(Modifier.width(10.dp)); HqToggle(toggle, onToggle) }
                trailing != null -> { Spacer(Modifier.width(8.dp)); trailing() }
                chevron && click != null && !danger -> { Spacer(Modifier.width(4.dp)); Icon(Lx.ChevronRight, null, tint = s.ink2.copy(alpha = 0.7f), modifier = Modifier.size(18.dp)) }
            }
        }
        if (divider) HqDivider(start = if (icon != null) Hq.Gutter + 42.dp else Hq.Gutter)
    }
}

@Composable
fun HqDivider(start: Dp = Hq.Gutter) {
    val s = LocalOmegaSkin.current
    Box(Modifier.padding(start = start).fillMaxWidth().height(0.5.dp).background(s.edge.copy(alpha = if (s.dark) 0.55f else 0.8f)))
}

/** iOS-style switch: green track, white knob, spring knob travel. */
@Composable
fun HqToggle(checked: Boolean, onChange: ((Boolean) -> Unit)?, enabled: Boolean = true) {
    val s = LocalOmegaSkin.current
    val reduce = LocalReduceMotion.current
    val haptics = rememberOmegaHaptics()
    val x by animateDpAsState(if (checked) 20.dp else 0.dp, if (reduce) snap() else spring(dampingRatio = 0.7f, stiffness = 700f), label = "knob")
    val track by animateColorAsState(if (checked) Hq.Toggle else (if (s.dark) Color(0xFF3A3D44) else Color(0xFFE3E3E8)), label = "track")
    Box(
        Modifier.size(51.dp, 31.dp).graphicsLayer { alpha = if (enabled) 1f else 0.4f }.clip(RoundedCornerShape(16.dp)).background(track)
            .then(if (onChange != null && enabled) Modifier.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { haptics.confirm(); onChange(!checked) } else Modifier)
            .padding(2.dp),
    ) {
        Box(Modifier.offset(x = x).size(27.dp).shadow(2.dp, CircleShape).clip(CircleShape).background(Color.White))
    }
}

// ───────────────────────── chips, buttons, fields ─────────────────────────

@Composable
fun HqChip(text: String, selected: Boolean, modifier: Modifier = Modifier, leading: (@Composable () -> Unit)? = null, count: Int? = null, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    val bg by animateColorAsState(if (selected) s.accent else hqFill2(s), label = "chip")
    val fg = if (selected) s.onAccent else s.ink
    Row(
        modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(bg).pressable(onClick = onClick).padding(start = if (leading != null) 5.dp else 14.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (leading != null) { leading(); Spacer(Modifier.width(6.dp)) }
        Text(text, style = HqType.Sub.copy(fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1)
        if (count != null) { Spacer(Modifier.width(5.dp)); Text("$count", style = HqType.Caption, color = fg.copy(alpha = 0.7f)) }
    }
}

enum class HqButtonKind { PRIMARY, SECONDARY, DANGER, GHOST }

@Composable
fun HqButton(text: String, modifier: Modifier = Modifier, kind: HqButtonKind = HqButtonKind.PRIMARY, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    val (bg, fg) = when (kind) {
        HqButtonKind.PRIMARY -> s.accent to s.onAccent
        HqButtonKind.SECONDARY -> hqFill2(s) to s.ink
        HqButtonKind.DANGER -> s.bad.copy(alpha = 0.16f) to s.bad
        HqButtonKind.GHOST -> Color.Transparent to s.accent2
    }
    Row(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(bg).graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .pressable(enabled = enabled, onClick = onClick).padding(horizontal = 18.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        if (icon != null) { Icon(icon, null, tint = fg, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(7.dp)) }
        Text(text, style = HqType.Row.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold), color = fg, maxLines = 1)
    }
}

@Composable
fun HqSearchField(value: String, onChange: (String) -> Unit, placeholder: String, modifier: Modifier = Modifier, autoFocus: Boolean = false) {
    val s = LocalOmegaSkin.current
    val fr = remember { androidx.compose.ui.focus.FocusRequester() }
    LaunchedEffect(autoFocus) { if (autoFocus) runCatching { fr.requestFocus() } }
    Row(
        modifier.height(42.dp).clip(RoundedCornerShape(21.dp)).background(hqFill2(s)).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Lx.Search, null, tint = s.ink2, modifier = Modifier.size(18.dp))
        Spacer(Modifier.width(8.dp))
        Box(Modifier.weight(1f)) {
            if (value.isEmpty()) Text(placeholder, style = HqType.Body, color = s.ink2)
            BasicTextField(value, onChange, singleLine = true, textStyle = HqType.Body.copy(color = s.ink), cursorBrush = SolidColor(s.accent2), modifier = Modifier.fillMaxWidth().focusRequester(fr))
        }
        if (value.isNotEmpty()) Icon(Lx.Close, "清除", tint = s.ink2, modifier = Modifier.size(18.dp).clickable { onChange("") })
    }
}

/** A text field in a group (label above, soft fill). */
@Composable
fun HqField(label: String, value: String, onChange: (String) -> Unit, hint: String? = null, mono: Boolean = false, singleLine: Boolean = true) {
    val s = LocalOmegaSkin.current
    Column(Modifier.padding(horizontal = Hq.Gutter, vertical = 8.dp)) {
        Text(label, style = HqType.Caption.copy(fontWeight = FontWeight.Medium), color = s.ink2)
        Spacer(Modifier.height(6.dp))
        BasicTextField(
            value, onChange, singleLine = singleLine,
            textStyle = (if (mono) HqType.Mono.copy(fontSize = 14.sp) else HqType.Body).copy(color = s.ink), cursorBrush = SolidColor(s.accent2),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(hqFill2(s)).padding(12.dp),
        )
        if (hint != null) Text(hint, style = HqType.Caption, color = s.ink2, modifier = Modifier.padding(top = 4.dp))
    }
}

/** Collapsible 高级 section: advanced options stay out of the way until asked for. */
@Composable
fun HqAdvanced(title: String = "高级", content: @Composable ColumnScope.() -> Unit) {
    val s = LocalOmegaSkin.current
    var open by rememberSaveable { mutableStateOf(false) }
    val rot by animateFloatAsState(if (open) 180f else 0f, label = "adv")
    Column {
        Row(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = Hq.Page + 4.dp, vertical = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(title, style = HqType.Section, color = s.ink2, modifier = Modifier.weight(1f))
            Icon(Lx.ExpandMore, null, tint = s.ink2, modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = rot })
        }
        AnimatedVisibility(open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) { Column(content = content) }
    }
}

/** Status dot + one-line explicit state (never a silent state). */
@Composable
fun HqStateLine(text: String, color: Color, pulse: Boolean = false, modifier: Modifier = Modifier) {
    val s = LocalOmegaSkin.current
    Row(modifier, verticalAlignment = Alignment.CenterVertically) {
        LiveDot(color, pulse = pulse, size = 7.dp)
        Spacer(Modifier.width(6.dp))
        Text(text, style = HqType.Sub, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

// ───────────────────────── sheets ─────────────────────────

/** HQ bottom sheet: rounded 28dp, soft surface, close circle + centred title. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HqSheet(
    onDismiss: () -> Unit,
    title: String? = null,
    trailing: (@Composable () -> Unit)? = null,
    skipPartial: Boolean = true,
    content: @Composable ColumnScope.() -> Unit,
) {
    val s = LocalOmegaSkin.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = skipPartial)
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = state,
        containerColor = if (s.dark) s.surface else Color.White,
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp),
        dragHandle = { Box(Modifier.padding(top = 8.dp).size(36.dp, 4.dp).clip(CircleShape).background(s.ink2.copy(alpha = 0.35f))) },
        scrimColor = Color.Black.copy(alpha = 0.45f),
    ) {
        if (title != null) {
            Box(Modifier.fillMaxWidth().padding(horizontal = Hq.Gutter, vertical = 8.dp).height(44.dp)) {
                HqCircle(Lx.Close, "关闭", Modifier.align(Alignment.CenterStart), size = 38.dp, onClick = onDismiss)
                Text(title, style = HqType.Nav, color = s.ink, modifier = Modifier.align(Alignment.Center))
                if (trailing != null) Box(Modifier.align(Alignment.CenterEnd)) { trailing() }
            }
        }
        Column(Modifier.fillMaxWidth().navigationBarsPadding().padding(bottom = 12.dp), content = content)
    }
}

/** Sheet menu row (chat ⋯ menu, attach, commands). */
@Composable
fun HqMenuRow(icon: ImageVector, title: String, sub: String? = null, value: String? = null, danger: Boolean = false, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Hq.Page, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(icon, null, tint = if (danger) s.bad else s.ink, modifier = Modifier.size(21.dp))
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = HqType.Row, color = if (danger) s.bad else s.ink)
            if (sub != null) Text(sub, style = HqType.Sub, color = s.ink2)
        }
        if (value != null) Text(value, style = HqType.Sub, color = s.ink2)
    }
}

/** Big square action tile used in sheets (attach: 相机 / 文件 / 相册 / 语音). */
@Composable
fun HqActionTile(icon: ImageVector, label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Column(
        modifier.height(78.dp).clip(RoundedCornerShape(18.dp)).background(hqFill2(s)).graphicsLayer { alpha = if (enabled) 1f else 0.4f }
            .pressable(enabled = enabled, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, tint = s.ink, modifier = Modifier.size(22.dp))
        Spacer(Modifier.height(6.dp))
        Text(label, style = HqType.Caption.copy(fontWeight = FontWeight.Medium), color = s.ink)
    }
}

/** Confirm dialog in HQ style (destructive actions still get an undo toast after). */
@Composable
fun HqConfirm(title: String, body: String, confirm: String, danger: Boolean = true, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val s = LocalOmegaSkin.current
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = if (s.dark) s.surface else Color.White,
        shape = RoundedCornerShape(24.dp),
        title = { Text(title, style = HqType.Title, color = s.ink) },
        text = { Text(body, style = HqType.Body, color = s.ink2) },
        confirmButton = { HqButton(confirm, kind = if (danger) HqButtonKind.DANGER else HqButtonKind.PRIMARY) { onConfirm() } },
        dismissButton = { HqButton("取消", kind = HqButtonKind.SECONDARY, onClick = onDismiss) },
    )
}

/** Thin progress ring used by the home dashboard. */
@Composable
fun HqRing(progress: Float, color: Color, size: Dp = 44.dp, stroke: Dp = 4.dp, content: @Composable BoxScope.() -> Unit = {}) {
    val s = LocalOmegaSkin.current
    val p by animateFloatAsState(progress.coerceIn(0f, 1f), spring(stiffness = Spring.StiffnessLow), label = "ring")
    Box(Modifier.size(size), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val w = stroke.toPx()
            drawArc(s.ink2.copy(alpha = 0.18f), 0f, 360f, false, style = androidx.compose.ui.graphics.drawscope.Stroke(w),
                topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2), size = androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w))
            drawArc(color, -90f, 360f * p, false, style = androidx.compose.ui.graphics.drawscope.Stroke(w, cap = androidx.compose.ui.graphics.StrokeCap.Round),
                topLeft = androidx.compose.ui.geometry.Offset(w / 2, w / 2), size = androidx.compose.ui.geometry.Size(this.size.width - w, this.size.height - w))
        }
        content()
    }
}

/** Skeleton block for loading states. */
@Composable
fun HqSkeletonList(rows: Int = 5) {
    Column { repeat(rows) { SkeletonRow(Modifier.padding(vertical = 4.dp)) } }
}
