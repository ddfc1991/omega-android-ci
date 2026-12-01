package com.omegabot.ui

import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.snap
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.omegabot.ui.icons.Lx
import com.omegabot.ui.icons.LxDuo
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.HazeStyle
import dev.chrisbanes.haze.HazeTint
import dev.chrisbanes.haze.hazeEffect

/**
 * [omegabot 1.0.3] The five bottom-bar styles (设置 › 外观 › 底栏样式). All read the
 * active skin, blur what scrolls beneath them (Haze, API 31+; flat fill below),
 * keep the springs and haptics, and drop to instant changes with reduce-motion.
 */
data class OmegaBarItem(val label: String, val icon: ImageVector, val iconSelected: ImageVector, val badge: Int = 0)

/** Height of every bar style (the pill itself, without the gap or the system inset). */
val OmegaBarHeight: Dp = 62.dp
val OmegaBarGap: Dp = 10.dp

/** Bottom padding a scrolling list needs so the bar never covers its last row. */
@Composable
fun omegaBarReserve(extra: Dp = 12.dp): Dp =
    OmegaBarHeight + OmegaBarGap + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() + extra

/** Stronger blur than mibot's 28dp bar: 40dp with a light skin tint. */
@Composable
private fun Modifier.barGlass(haze: HazeState?, shape: Shape, tint: Color, border: Boolean = true): Modifier {
    val s = LocalOmegaSkin.current
    var m = this.shadow(14.dp, shape, clip = false, ambientColor = Color.Black.copy(alpha = 0.35f), spotColor = Color.Black.copy(alpha = 0.35f)).clip(shape)
    m = if (haze != null && Build.VERSION.SDK_INT >= 31) {
        m.hazeEffect(state = haze, style = HazeStyle(
            backgroundColor = s.bg,
            tints = listOf(HazeTint(tint.copy(alpha = 0.62f))),
            blurRadius = 40.dp,
            noiseFactor = 0.03f,
            fallbackTint = HazeTint(tint.copy(alpha = 0.94f)),
        ))
    } else m.background(tint.copy(alpha = 0.95f))
    if (border) m = m.border(0.8.dp, Brush.verticalGradient(listOf(Color.White.copy(alpha = if (s.dark) 0.16f else 0.7f), s.glassEdge)), shape)
    return m
}

@Composable
private fun TabIcon(item: OmegaBarItem, selected: Boolean, tint: Color, size: Dp = 22.dp) {
    val reduce = LocalReduceMotion.current
    val pop by animateFloatAsState(if (selected) 1f else 0f, if (reduce) snap() else spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMediumLow), label = "pop")
    Box {
        Icon(
            if (selected) item.iconSelected else item.icon, null, tint = tint,
            modifier = Modifier.size(size).graphicsLayer { val sc = 1f + 0.10f * pop; scaleX = sc; scaleY = sc; translationY = -2f * pop },
        )
        if (item.badge > 0) HqBadge(item.badge, Modifier.align(Alignment.TopEnd).offset(x = 9.dp, y = (-5).dp))
    }
}

private fun Modifier.tabSemantics(label: String, selected: Boolean): Modifier = semantics(mergeDescendants = true) {
    contentDescription = label; this.selected = selected
}

/**
 * Dispatches to the chosen style. [onPlus] is the 悬浮胶囊 centre button,
 * [onBell] the 分组胶囊 bell (notifications = 活动), [extras] the ⋯ items of 渐变展开.
 */
@Composable
fun OmegaBottomBar(
    style: OmegaBarStyle,
    items: List<OmegaBarItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    haze: HazeState? = null,
    onPlus: () -> Unit = {},
    bellCount: Int = 0,
    onBell: () -> Unit = {},
    extras: List<Pair<OmegaBarItem, () -> Unit>> = emptyList(),
) {
    Box(modifier.fillMaxWidth().padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
        when (style) {
            OmegaBarStyle.MINIMAL -> MinimalBar(items, selected, onSelect)
            OmegaBarStyle.CAPSULE -> CapsuleBar(items, selected, onSelect, haze, onPlus)
            OmegaBarStyle.SPLIT -> SplitBar(items, selected, onSelect, haze, bellCount, onBell)
            OmegaBarStyle.LINE -> LineBar(items, selected, onSelect, haze)
            OmegaBarStyle.EXPAND -> ExpandBar(items, selected, onSelect, haze, extras)
        }
    }
}

// 1 ───────── 极简深色: pure dark rounded bar, icon over label, red count badges ─────────
@Composable
private fun MinimalBar(items: List<OmegaBarItem>, selected: Int, onSelect: (Int) -> Unit) {
    val s = LocalOmegaSkin.current
    val shape = RoundedCornerShape(22.dp)
    val bg = if (s.dark) Color(0xFF070708) else Color(0xFF121214)
    Row(
        Modifier.fillMaxWidth().height(OmegaBarHeight).shadow(16.dp, shape).clip(shape).background(bg)
            .border(0.6.dp, Color.White.copy(alpha = 0.08f), shape).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { i, it ->
            val sel = i == selected
            val col by animateColorAsState(if (sel) Color.White else Color(0xFF8A8A90), label = "m$i")
            Column(
                Modifier.weight(1f).fillMaxHeight().tabSemantics(it.label, sel).pressable { onSelect(i) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                TabIcon(it, sel, col)
                Spacer(Modifier.height(3.dp))
                Text(it.label, style = OmegaType.Tab.copy(fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium), color = col)
            }
        }
    }
}

// 2 ───────── 悬浮胶囊: glass capsule, big centre "+" ─────────
@Composable
private fun CapsuleBar(items: List<OmegaBarItem>, selected: Int, onSelect: (Int) -> Unit, haze: HazeState?, onPlus: () -> Unit) {
    val s = LocalOmegaSkin.current
    val reduce = LocalReduceMotion.current
    val shape = RoundedCornerShape(31.dp)
    val half = (items.size + 1) / 2
    Row(
        Modifier.fillMaxWidth().height(OmegaBarHeight).barGlass(haze, shape, if (s.dark) s.surface2 else Color.White).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        @Composable
        fun tab(i: Int) {
            val it = items[i]
            val sel = i == selected
            val col by animateColorAsState(if (sel) s.ink else s.ink2, label = "c$i")
            Column(
                Modifier.weight(1f).fillMaxHeight().tabSemantics(it.label, sel).pressable { onSelect(i) },
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                TabIcon(it, sel, col)
                Spacer(Modifier.height(2.dp))
                Text(it.label, style = OmegaType.Tab.copy(fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium), color = col)
            }
        }
        for (i in 0 until half) tab(i)
        var pressed by remember { mutableStateOf(false) }
        val rot by animateFloatAsState(if (pressed) 45f else 0f, if (reduce) snap() else spring(dampingRatio = 0.55f), label = "plus")
        Box(Modifier.weight(1f), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(48.dp).shadow(8.dp, CircleShape).clip(CircleShape).background(if (s.dark) Color.White else Color(0xFF111111))
                    .semantics { contentDescription = "快速新建" }
                    .pressable { pressed = !pressed; onPlus() },
                contentAlignment = Alignment.Center,
            ) { Icon(Lx.Plus, null, tint = if (s.dark) Color.Black else Color.White, modifier = Modifier.size(24.dp).graphicsLayer { rotationZ = rot }) }
        }
        for (i in half until items.size) tab(i)
    }
}

/** Blurred quick panel opened by the capsule's "+" (shown by the shell above the bar). */
@Composable
fun OmegaQuickPanel(
    haze: HazeState?,
    onNewChat: () -> Unit,
    onNewPlan: () -> Unit,
    onOpenApp: () -> Unit,
    onVoice: (() -> Unit)?,
    onDismiss: () -> Unit,
) {
    val s = LocalOmegaSkin.current
    val shape = RoundedCornerShape(28.dp)
    Column(Modifier.padding(horizontal = 14.dp).fillMaxWidth().barGlass(haze, shape, if (s.dark) s.surface else Color.White).padding(10.dp)) {
        Text("快速新建", style = HqType.Section, color = s.ink2, modifier = Modifier.padding(start = 10.dp, top = 4.dp, bottom = 8.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HqActionTile(Lx.AddComment, "新会话", Modifier.weight(1f)) { onDismiss(); onNewChat() }
            HqActionTile(Lx.ListTodo, "新计划", Modifier.weight(1f)) { onDismiss(); onNewPlan() }
            HqActionTile(Lx.MonitorSmartphone, "虚拟屏开应用", Modifier.weight(1f)) { onDismiss(); onOpenApp() }
            if (onVoice != null) HqActionTile(Lx.Mic, "语音", Modifier.weight(1f)) { onDismiss(); onVoice() }
        }
    }
}

// 3 ───────── 分组胶囊: tabs left, notifications + avatar right, one shared selection ─────────
@Composable
private fun SplitBar(items: List<OmegaBarItem>, selected: Int, onSelect: (Int) -> Unit, haze: HazeState?, bellCount: Int, onBell: () -> Unit) {
    val s = LocalOmegaSkin.current
    val reduce = LocalReduceMotion.current
    val left = items.dropLast(1)
    val meIndex = items.lastIndex
    val glassTint = if (s.dark) Color(0xFF15171B) else Color.White
    Row(Modifier.fillMaxWidth().height(OmegaBarHeight), verticalAlignment = Alignment.CenterVertically) {
        BoxWithConstraints(Modifier.weight(1f).fillMaxHeight().barGlass(haze, RoundedCornerShape(31.dp), glassTint).padding(5.dp)) {
            val seg = maxWidth / left.size
            val x by animateDpAsState(seg * selected.coerceAtMost(left.lastIndex), if (reduce) snap() else spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow), label = "split")
            if (selected < left.size) {
                Box(Modifier.offset(x = x).width(seg).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(s.ink.copy(alpha = if (s.dark) 0.14f else 0.08f)))
            }
            Row(Modifier.fillMaxSize()) {
                left.forEachIndexed { i, it ->
                    val sel = i == selected
                    val col by animateColorAsState(if (sel) s.ink else s.ink2, label = "s$i")
                    Column(
                        Modifier.weight(1f).fillMaxHeight().tabSemantics(it.label, sel).pressable { onSelect(i) },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        TabIcon(it, sel, col, 21.dp)
                        Spacer(Modifier.height(2.dp))
                        Text(it.label, style = OmegaType.Tab.copy(fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium), color = col)
                    }
                }
            }
        }
        Spacer(Modifier.width(10.dp))
        Row(
            Modifier.fillMaxHeight().barGlass(haze, RoundedCornerShape(31.dp), glassTint).padding(horizontal = 7.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Box(Modifier.size(44.dp).clip(CircleShape).background(s.ink.copy(alpha = 0.08f)).semantics { contentDescription = "活动" }.pressable(onClick = onBell), contentAlignment = Alignment.Center) {
                Icon(Lx.Bell, null, tint = s.ink, modifier = Modifier.size(20.dp))
                if (bellCount > 0) HqBadge(bellCount, Modifier.align(Alignment.TopEnd).offset(x = 2.dp, y = 2.dp))
            }
            val sel = selected == meIndex
            val ring by animateDpAsState(if (sel) 2.dp else 0.dp, label = "ring")
            Box(
                Modifier.size(44.dp).clip(CircleShape).border(ring, Color.White, CircleShape).padding(3.dp)
                    .tabSemantics(items[meIndex].label, sel).pressable { onSelect(meIndex) },
                contentAlignment = Alignment.Center,
            ) { PebbleFace("Omega", size = 34.dp, state = PebbleState.OFF, color = s.accent2) }
        }
    }
}

// 4 ───────── 滑动指示线: equal slots, one thin line that slides over 320 ms ─────────
@Composable
private fun LineBar(items: List<OmegaBarItem>, selected: Int, onSelect: (Int) -> Unit, haze: HazeState?) {
    val s = LocalOmegaSkin.current
    val reduce = LocalReduceMotion.current
    val shape = RoundedCornerShape(26.dp)
    BoxWithConstraints(Modifier.fillMaxWidth().height(OmegaBarHeight).barGlass(haze, shape, if (s.dark) s.surface2 else Color.White).padding(horizontal = 6.dp)) {
        val seg = maxWidth / items.size
        val lineW = 26.dp
        val x by animateDpAsState(seg * selected + (seg - lineW) / 2, if (reduce) snap() else tween(320, easing = FastOutSlowInEasing), label = "line")
        Box(Modifier.offset(x = x).width(lineW).height(3.dp).clip(RoundedCornerShape(2.dp)).background(s.ink))
        Row(Modifier.fillMaxSize()) {
            items.forEachIndexed { i, it ->
                val sel = i == selected
                val col by animateColorAsState(if (sel) s.ink else s.ink2, if (reduce) snap() else tween(320), label = "l$i")
                Column(
                    Modifier.weight(1f).fillMaxHeight().tabSemantics(it.label, sel).pressable { onSelect(i) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    TabIcon(it, sel, col, 21.dp)
                    Spacer(Modifier.height(3.dp))
                    Text(it.label, style = OmegaType.Tab.copy(fontWeight = if (sel) FontWeight.Bold else FontWeight.Medium), color = col)
                }
            }
        }
    }
}

// 5 ───────── 渐变展开: icons only, "⋯" expands extra entries inline ─────────
@Composable
private fun ExpandBar(items: List<OmegaBarItem>, selected: Int, onSelect: (Int) -> Unit, haze: HazeState?, extras: List<Pair<OmegaBarItem, () -> Unit>>) {
    val s = LocalOmegaSkin.current
    val reduce = LocalReduceMotion.current
    var open by remember { mutableStateOf(false) }
    val shape = RoundedCornerShape(31.dp)
    Row(
        Modifier.height(OmegaBarHeight).barGlass(haze, shape, if (s.dark) Color(0xFF101216) else Color(0xFF1C1D22))
            .border(0.8.dp, Brush.horizontalGradient(listOf(s.accent2.copy(alpha = 0.45f), Color(0xFFE59A62).copy(alpha = 0.45f))), shape)
            .animateContentSize(if (reduce) snap() else spring(dampingRatio = 0.8f, stiffness = Spring.StiffnessMediumLow))
            .padding(horizontal = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        items.forEachIndexed { i, it ->
            val sel = i == selected
            val bg by animateColorAsState(if (sel) Color.White.copy(alpha = 0.16f) else Color.Transparent, label = "e$i")
            Box(Modifier.size(48.dp).clip(CircleShape).background(bg).tabSemantics(it.label, sel).pressable { onSelect(i) }, contentAlignment = Alignment.Center) {
                TabIcon(it, sel, if (sel) Color.White else Color(0xFFA6A8AE), 22.dp)
            }
        }
        AnimatedVisibility(open, enter = if (reduce) fadeIn(snap()) else expandHorizontally() + fadeIn(), exit = if (reduce) fadeOut(snap()) else shrinkHorizontally() + fadeOut()) {
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Box(Modifier.padding(horizontal = 2.dp).width(1.dp).height(26.dp).background(Color.White.copy(alpha = 0.18f)).align(Alignment.CenterVertically))
                extras.forEach { (it, run) ->
                    Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = it.label }.pressable { open = false; run() }, contentAlignment = Alignment.Center) {
                        Icon(it.icon, null, tint = Color(0xFFE9C8A8), modifier = Modifier.size(21.dp))
                    }
                }
            }
        }
        val rot by animateFloatAsState(if (open) 90f else 0f, if (reduce) snap() else spring(dampingRatio = 0.6f), label = "dots")
        Box(Modifier.size(48.dp).clip(CircleShape).semantics { contentDescription = if (open) "收起" else "更多入口" }.pressable { open = !open }, contentAlignment = Alignment.Center) {
            Icon(if (open) Lx.Close else Lx.Ellipsis, null, tint = Color(0xFFA6A8AE), modifier = Modifier.size(22.dp).graphicsLayer { rotationZ = rot })
        }
    }
}

/** The shell's four tabs (labels and icons shared by every style and by the previews). */
fun omegaTabItems(sessionsBadge: Int = 0, tasksBadge: Int = 0): List<OmegaBarItem> = listOf(
    OmegaBarItem("首页", Lx.House, LxDuo.House),
    OmegaBarItem("会话", Lx.MessageCircle, LxDuo.MessageCircle, sessionsBadge),
    OmegaBarItem("任务", Lx.ListTodo, LxDuo.ListTodo, tasksBadge),
    OmegaBarItem("我", Lx.User, LxDuo.User),
)
