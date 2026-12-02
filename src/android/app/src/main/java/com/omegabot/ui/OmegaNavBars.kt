package com.omegabot.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [omegabot 1.0.4] Bottom-navigation skins the user picks in 外观 › 导航栏.
 * All five drive the same four destinations of the Omega shell
 * (0 对话 · 1 任务 · 2 设备 · 3 我的) and draw the same icon set
 * ([OmegaIcons]: outlined, filled when selected).
 * 1.0.3's 分组胶囊 / 渐变展开 are folded into 渐变胶囊 (their saved ids map to it).
 */
enum class OmegaNavStyle(val id: String, val title: String, val desc: String) {
    /** [omegabot 1.0.5] Default: flush OpenBot-style bar (no float, hairline on top, quiet pill behind the selected icon). */
    OPENBOT("openbot", "OpenBot 平铺", "默认：贴底的平铺底栏，顶部一条细线，选中项图标后有浅色小胶囊"),
    GRADIENT_CAPSULE("gradient_capsule", "渐变胶囊", "蓝灰到暖橙的渐变描边，深色毛玻璃，选中项为浅色实心胶囊"),
    GLASS("glass", "玻璃胶囊", "半透明玻璃标签栏，选中项有胶囊高亮"),
    MINIMAL_DARK("minimal_dark", "极简深色", "纯黑圆角底栏，四个等宽入口，任务上有红色角标"),
    FLOATING_CAPSULE("floating_capsule", "悬浮胶囊", "中间黑色圆形 + 号，点开毛玻璃面板快速发起任务"),
    SLIDING_LINE("sliding_line", "滑动指示线", "顶部细线在 320ms 内平滑滑到当前标签"),
    ;

    companion object {
        fun byId(id: String?): OmegaNavStyle = entries.firstOrNull { it.id == id } ?: OPENBOT
    }
}

/** Persisted nav style. */
object OmegaNavPrefs {
    private val _style = MutableStateFlow(OmegaNavStyle.OPENBOT)
    val style: StateFlow<OmegaNavStyle> = _style.asStateFlow()
    @Volatile private var loaded = false

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = OmegaPrefs.p(ctx)
        // [omegabot 1.0.4] One-time: the approved default is the gradient capsule.
        // Installs on 1.0.3's default (glass) or a removed style move to it once;
        // a skin picked after this sticks.
        // [omegabot 1.0.5] …and installs on the 1.0.4 default (渐变胶囊) move once to the
        // OpenBot flat bar (融合 OpenBot); a style picked after this sticks.
        if (!p.getBoolean("nav_migrated_105", false)) {
            val cur = p.getString("nav_style", null)
            val keep = cur != null && cur != "glass" && cur != OmegaNavStyle.GRADIENT_CAPSULE.id && OmegaNavStyle.entries.any { it.id == cur }
            val next = if (keep) cur!! else OmegaNavStyle.OPENBOT.id
            p.edit().putBoolean("nav_migrated_104", true).putBoolean("nav_migrated_105", true).putString("nav_style", next).apply()
            _style.value = OmegaNavStyle.byId(next)
            return
        }
        _style.value = OmegaNavStyle.byId(p.getString("nav_style", null))
    }

    fun set(ctx: Context, style: OmegaNavStyle) {
        OmegaPrefs.p(ctx).edit().putString("nav_style", style.id).putBoolean("nav_migrated_104", true).putBoolean("nav_migrated_105", true).apply()
        _style.value = style
    }

    /**
     * [omegabot 1.0.6] OpenBot mobile has no bottom tab bar: home = pinned agents + list, everything
     * else is in the sidebar. Off by default; 外观 › 导航栏 › 显示底部标签栏 brings the old bar back
     * (any of the styles above). Read once per process like [style].
     */
    private val _tabBar = MutableStateFlow(false)
    val tabBar: StateFlow<Boolean> = _tabBar.asStateFlow()
    @Volatile private var tabLoaded = false
    fun initTabBar(ctx: Context) {
        if (tabLoaded) return
        tabLoaded = true
        _tabBar.value = OmegaPrefs.p(ctx).getBoolean("tab_bar_106", false)
    }
    fun setTabBar(ctx: Context, on: Boolean) {
        tabLoaded = true
        OmegaPrefs.p(ctx).edit().putBoolean("tab_bar_106", on).apply()
        _tabBar.value = on
    }
}

/**
 * Badge counts per tab, kept independently of which tab is selected (switching
 * pages never clears them; only the underlying data does).
 */
object OmegaNavBadges {
    private val _counts = MutableStateFlow<Map<Int, Int>>(emptyMap())
    val counts: StateFlow<Map<Int, Int>> = _counts.asStateFlow()
    fun set(tab: Int, count: Int) {
        val cur = _counts.value
        if ((cur[tab] ?: 0) == count) return
        _counts.value = if (count <= 0) cur - tab else cur + (tab to count)
    }
}

internal fun badgeText(n: Int) = if (n > 99) "99+" else n.toString()

/** Red numeric badge (99+ cap); draws nothing for 0. */
@Composable
fun OmegaBadge(n: Int, modifier: Modifier = Modifier) {
    if (n <= 0) return
    Box(
        modifier.widthIn(min = 16.dp).height(16.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFFF3B30)).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) { Text(badgeText(n), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, lineHeight = 12.sp, maxLines = 1) }
}

@Composable
private fun Modifier.tap(onClick: () -> Unit): Modifier =
    this.clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick)

/**
 * The bottom bar for [style]. [onPostOpen] / [postOpen] belong to the
 * floating-capsule style's + panel (the shell blurs its content while open).
 */
@Composable
fun OmegaNavBar(
    style: OmegaNavStyle,
    items: List<OmegaTabItem>,
    selected: Int,
    onSelect: (Int) -> Unit,
    badges: Map<Int, Int>,
    postOpen: Boolean,
    onPostOpen: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    preview: Boolean = false,
) {
    when (style) {
        OmegaNavStyle.OPENBOT -> OpenBotFlatBar(items, selected, onSelect, badges, modifier, insets = !preview)
        OmegaNavStyle.GRADIENT_CAPSULE -> GradientCapsuleBar(items, selected, onSelect, badges, modifier)
        OmegaNavStyle.GLASS -> Box(modifier.testTag("omega_nav_glass")) { OmegaTabBar(items, selected, onSelect) }
        OmegaNavStyle.MINIMAL_DARK -> MinimalDarkBar(items, selected, onSelect, badges, modifier)
        OmegaNavStyle.FLOATING_CAPSULE -> FloatingCapsuleBar(items, selected, onSelect, badges, postOpen, onPostOpen, modifier)
        OmegaNavStyle.SLIDING_LINE -> SlidingLineBar(items, selected, onSelect, badges, modifier)
    }
}

// ───────── 0. OpenBot 平铺 (1.0.5 default) ─────────

@Composable
private fun OpenBotFlatBar(items: List<OmegaTabItem>, selected: Int, onSelect: (Int) -> Unit, badges: Map<Int, Int>, modifier: Modifier, insets: Boolean) {
    val s = LocalOmegaSkin.current
    val bg = omegaCanvasColor(s)
    val pill = if (s.dark) s.surface2 else s.surface2
    Column(modifier.fillMaxWidth().background(bg).testTag("omega_nav_openbot")) {
        Box(Modifier.fillMaxWidth().height(0.6.dp).background(s.edge.copy(alpha = 0.8f)))
        Row(Modifier.fillMaxWidth().height(62.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, it ->
                val sel = i == selected
                val col by animateColorAsState(if (sel) s.ink else s.ink2, tween(200), label = "ob$i")
                val pw by animateDpAsState(if (sel) 54.dp else 30.dp, tween(220), label = "obw$i")
                Column(Modifier.weight(1f).fillMaxHeight().tap { onSelect(i) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box(contentAlignment = Alignment.Center) {
                        Box(Modifier.width(pw).height(30.dp).clip(RoundedCornerShape(15.dp)).background(if (sel) pill else Color.Transparent))
                        OmegaGlyph(it.glyph, it.label, tint = col, filled = sel, cutColor = pill, size = 22.dp)
                        OmegaBadge(badges[i] ?: 0, Modifier.align(Alignment.TopEnd).offset(x = 6.dp, y = (-4).dp))
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(it.label, style = OmegaType.Tab, color = col, maxLines = 1)
                }
            }
        }
        if (insets) Spacer(Modifier.navigationBarsPadding())
    }
}

// ───────── 1. 渐变胶囊 (default, mockup 06 variant B: icon + small label) ─────────

private val capsuleBorder = Brush.horizontalGradient(listOf(Color(0xFF7D8BA8), Color(0xFFA9A3A6), Color(0xFFE59A62)))
private val capsuleFill = Brush.horizontalGradient(listOf(Color(0xFF1B1F27), Color(0xFF25252A), Color(0xFF3A2A21)))
private val capsulePill = Color(0xFFECECEE)

@Composable
private fun GradientCapsuleBar(items: List<OmegaTabItem>, selected: Int, onSelect: (Int) -> Unit, badges: Map<Int, Int>, modifier: Modifier) {
    val reduce = LocalReduceMotion.current
    val shape = RoundedCornerShape(34.dp)
    Box(
        modifier.fillMaxWidth().padding(horizontal = 16.dp).height(66.dp).shadow(14.dp, shape, clip = false)
            .clip(shape).background(capsuleBorder).padding(2.dp).clip(shape).background(capsuleFill)
            .testTag("omega_nav_gradient_capsule"),
    ) {
        BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 8.dp, vertical = 6.dp)) {
            val seg = maxWidth / items.size
            val pillW = seg - 10.dp
            val x by animateDpAsState(
                seg * selected + 5.dp,
                if (reduce) tween(0) else spring(dampingRatio = 0.78f, stiffness = Spring.StiffnessMediumLow),
                label = "gcPill",
            )
            Box(Modifier.offset(x = x).width(pillW).fillMaxHeight().clip(RoundedCornerShape(28.dp)).background(capsulePill))
            Row(Modifier.fillMaxSize()) {
                items.forEachIndexed { i, it ->
                    val sel = i == selected
                    val col by animateColorAsState(if (sel) Color(0xFF111114) else Color.White.copy(alpha = 0.62f), tween(220), label = "gc$i")
                    Column(
                        Modifier.weight(1f).fillMaxHeight().tap { onSelect(i) },
                        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                    ) {
                        Box {
                            OmegaGlyph(it.glyph, it.label, tint = col, filled = sel, cutColor = capsulePill, size = 22.dp)
                            OmegaBadge(badges[i] ?: 0, Modifier.align(Alignment.TopEnd).offset(x = 11.dp, y = (-6).dp))
                        }
                        Spacer(Modifier.height(3.dp))
                        Text(it.label, style = OmegaType.Tab, color = col, maxLines = 1)
                    }
                }
            }
        }
    }
}

// ───────── 3. 极简深色导航 ─────────

@Composable
private fun MinimalDarkBar(items: List<OmegaTabItem>, selected: Int, onSelect: (Int) -> Unit, badges: Map<Int, Int>, modifier: Modifier) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier.fillMaxWidth().padding(horizontal = 14.dp).height(64.dp).shadow(12.dp, shape).clip(shape).background(Color.Black)
            .border(0.6.dp, Color.White.copy(alpha = 0.10f), shape).testTag("omega_nav_minimal_dark"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { i, it ->
            val sel = i == selected
            val col by animateColorAsState(if (sel) Color.White else Color(0xFF8E8E93), label = "md$i")
            Column(Modifier.weight(1f).fillMaxHeight().tap { onSelect(i) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box {
                    OmegaGlyph(it.glyph, it.label, tint = col, filled = sel, cutColor = Color.Black, size = 24.dp)
                    OmegaBadge(badges[i] ?: 0, Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-6).dp))
                }
                Spacer(Modifier.height(3.dp))
                Text(it.label, style = OmegaType.Tab, color = col)
            }
        }
    }
}

// ───────── 4. 悬浮胶囊导航 + 发布 ─────────

@Composable
private fun FloatingCapsuleBar(
    items: List<OmegaTabItem>, selected: Int, onSelect: (Int) -> Unit, badges: Map<Int, Int>,
    postOpen: Boolean, onPostOpen: (Boolean) -> Unit, modifier: Modifier,
) {
    // Five positions: 对话 · 任务 · [+] · 设备 · 我的.
    val slots = items.indices.toMutableList<Int>().also { it.add(minOf(2, it.size), -1) }
    val shape = RoundedCornerShape(32.dp)
    val bg = Color(0xFFF4F4F6)
    Box(modifier.fillMaxWidth().padding(horizontal = 18.dp).height(76.dp).testTag("omega_nav_floating_capsule"), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier.fillMaxWidth().height(62.dp).shadow(14.dp, shape).clip(shape).background(bg),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            slots.forEach { idx ->
                if (idx < 0) {
                    Spacer(Modifier.weight(1f))
                } else {
                    val it = items[idx]
                    val sel = idx == selected
                    val col by animateColorAsState(if (sel) Color(0xFF111111) else Color(0xFF9A9AA0), label = "fc$idx")
                    Column(Modifier.weight(1f).fillMaxHeight().tap { onSelect(idx) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                        Box {
                            OmegaGlyph(it.glyph, it.label, tint = col, filled = sel, cutColor = bg, size = 23.dp)
                            OmegaBadge(badges[idx] ?: 0, Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-6).dp))
                        }
                        Spacer(Modifier.height(2.dp))
                        Text(it.label, style = OmegaType.Tab, color = col)
                    }
                }
            }
        }
        // Enlarged black circular + button, raised above the capsule.
        Box(
            Modifier.align(Alignment.TopCenter).size(58.dp).shadow(10.dp, CircleShape).clip(CircleShape).background(Color(0xFF111111))
                .tap { onPostOpen(!postOpen) }.testTag("omega_nav_plus"),
            contentAlignment = Alignment.Center,
        ) { OmegaGlyph(if (postOpen) OmegaIcons.x else OmegaIcons.plus, if (postOpen) "收起" else "发起任务", tint = Color.White, size = 28.dp) }
    }
}

/**
 * The frosted panel the + button opens. The shell blurs its own content
 * behind it (RenderEffect blur 26dp on API 31+); below 31 a stronger
 * translucent scrim stands in for the blur.
 */
@Composable
fun OmegaPostPanel(visible: Boolean, onDismiss: () -> Unit, onPost: (String) -> Unit) {
    AnimatedVisibility(visible, enter = fadeIn(tween(180)), exit = fadeOut(tween(160))) {
        val blurOk = android.os.Build.VERSION.SDK_INT >= 31
        Box(
            Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (blurOk) 0.10f else 0.45f)).tap(onDismiss),
            contentAlignment = Alignment.BottomCenter,
        ) {
            var text by rememberSaveable { mutableStateOf("") }
            val shape = RoundedCornerShape(28.dp)
            Column(
                Modifier.imePadding().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, bottom = 100.dp).fillMaxWidth()
                    .clip(shape).background(Color.White.copy(alpha = if (blurOk) 0.72f else 0.94f))
                    .border(1.dp, Color.White.copy(alpha = 0.85f), shape)
                    .tap { /* swallow */ }
                    .padding(18.dp)
                    .testTag("omega_post_panel"),
            ) {
                Text("交给 Omega", style = OmegaType.Row, color = Color(0xFF111111))
                Spacer(Modifier.height(10.dp))
                BasicTextField(
                    value = text, onValueChange = { text = it },
                    textStyle = OmegaType.Body.copy(color = Color(0xFF111111)), cursorBrush = SolidColor(Color(0xFF111111)),
                    minLines = 3, maxLines = 6,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.7f)).padding(12.dp),
                    decorationBox = { inner ->
                        if (text.isEmpty()) Text("写一个任务，会在对话里交给 Omega…", style = OmegaType.Body, color = Color(0xFF8E8E93))
                        inner()
                    },
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    Text("取消", style = OmegaType.Row, color = Color(0xFF6E6E73), modifier = Modifier.clip(RoundedCornerShape(14.dp)).tap(onDismiss).padding(horizontal = 14.dp, vertical = 8.dp))
                    Spacer(Modifier.width(6.dp))
                    val can = text.isNotBlank()
                    Text(
                        "发起", style = OmegaType.Row.copy(fontWeight = FontWeight.Bold), color = Color.White,
                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(if (can) Color(0xFF111111) else Color(0xFFBDBDC2))
                            .tap { if (can) { val t = text.trim(); text = ""; onPost(t) } }.padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

// ───────── 5. 极简滑动指示线导航 ─────────

@Composable
private fun SlidingLineBar(items: List<OmegaTabItem>, selected: Int, onSelect: (Int) -> Unit, badges: Map<Int, Int>, modifier: Modifier) {
    val s = LocalOmegaSkin.current
    val shape = RoundedCornerShape(22.dp)
    val bg = if (s.dark) Color(0xFF0C0C0E) else Color(0xFFFAFAFA)
    val ink = if (s.dark) Color.White else Color(0xFF1C1C1E)
    BoxWithConstraints(
        modifier.fillMaxWidth().padding(horizontal = 14.dp).height(64.dp).shadow(10.dp, shape).clip(shape).background(bg)
            .border(0.6.dp, s.glassEdge, shape).testTag("omega_nav_sliding_line"),
    ) {
        val seg = maxWidth / items.size
        val lineW = seg * 0.42f
        val x by animateDpAsState(seg * selected + (seg - lineW) / 2, tween(320, easing = FastOutSlowInEasing), label = "line")
        Box(Modifier.offset(x = x).width(lineW).height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(s.accent))
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, it ->
                val sel = i == selected
                val col by animateColorAsState(if (sel) ink else Color(0xFF9A9AA0), tween(320), label = "sl$i")
                Column(Modifier.weight(1f).fillMaxHeight().tap { onSelect(i) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box {
                        OmegaGlyph(it.glyph, it.label, tint = col, filled = sel, cutColor = bg, size = 23.dp)
                        OmegaBadge(badges[i] ?: 0, Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-6).dp))
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(it.label, style = OmegaType.Tab, color = col)
                }
            }
        }
    }
}

/** Small static preview of a style for the picker in 外观. */
@Composable
fun OmegaNavStylePreview(style: OmegaNavStyle, modifier: Modifier = Modifier) {
    Box(modifier.fillMaxWidth().height(84.dp), contentAlignment = Alignment.Center) {
        OmegaNavBar(style, OmegaTabs.items, 0, {}, mapOf(OmegaTabs.TASKS to 3), false, {}, Modifier, preview = true)
    }
}
