package com.omegabot.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Bookmarks
import androidx.compose.material.icons.outlined.DragIndicator
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Notifications
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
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
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [omegabot 1.0.3] Bottom-navigation styles the user picks in 外观 › 导航栏.
 * Every style drives the same five destinations of the Omega shell
 * (0 伙伴 · 1 会话 · 2 多屏 · 3 任务 · 4 更多); styles that have fewer slots
 * reach the rest through 更多 or their own extra entries.
 */
enum class OmegaNavStyle(val id: String, val title: String, val desc: String) {
    GLASS("glass", "玻璃胶囊", "默认：浮动玻璃标签栏，选中项有胶囊高亮"),
    MINIMAL_DARK("minimal_dark", "极简深色", "纯黑圆角底栏，五个等宽入口，任务上有红色角标"),
    FLOATING_CAPSULE("floating_capsule", "悬浮胶囊", "中间黑色圆形 + 号，点开毛玻璃面板快速发布"),
    GROUPED_CAPSULE("grouped_capsule", "分组胶囊", "左边三个入口、右边通知和头像，共享一个选中态"),
    SLIDING_LINE("sliding_line", "滑动指示线", "顶部细线在 320ms 内平滑滑到当前标签"),
    GRADIENT_EXPAND("gradient_expand", "渐变展开", "蓝灰到暖橙渐变底，⋮⋮ 展开设置、记录、收藏"),
    ;

    companion object {
        fun byId(id: String?): OmegaNavStyle = entries.firstOrNull { it.id == id } ?: GLASS
    }
}

/** Persisted nav style. */
object OmegaNavPrefs {
    private val _style = MutableStateFlow(OmegaNavStyle.GLASS)
    val style: StateFlow<OmegaNavStyle> = _style.asStateFlow()
    @Volatile private var loaded = false

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        _style.value = OmegaNavStyle.byId(OmegaPrefs.p(ctx).getString("nav_style", null))
    }

    fun set(ctx: Context, style: OmegaNavStyle) {
        OmegaPrefs.p(ctx).edit().putString("nav_style", style.id).apply()
        _style.value = style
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

/** The text last posted from the floating-capsule + panel (shown on 伙伴). */
object OmegaPosts {
    private val _last = MutableStateFlow<String?>(null)
    val last: StateFlow<String?> = _last.asStateFlow()
    @Volatile private var loaded = false
    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        _last.value = OmegaPrefs.p(ctx).getString("last_post", null)
    }
    fun post(ctx: Context, text: String) {
        OmegaPrefs.p(ctx).edit().putString("last_post", text).apply()
        _last.value = text
    }
    fun clear(ctx: Context) {
        OmegaPrefs.p(ctx).edit().remove("last_post").apply()
        _last.value = null
    }
}

/** Extra destinations of the gradient style's ⋮⋮ menu. */
enum class OmegaNavExtra(val label: String, val icon: ImageVector) {
    SETTINGS("设置", Icons.Outlined.Settings),
    RECORDS("记录", Icons.Outlined.History),
    FAVORITES("收藏", Icons.Outlined.Bookmarks),
}

private fun badgeText(n: Int) = if (n > 99) "99+" else n.toString()

@Composable
private fun Badge(n: Int, modifier: Modifier = Modifier) {
    if (n <= 0) return
    Box(
        modifier.widthIn(min = 16.dp).height(16.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFFFF3B30)).padding(horizontal = 4.dp),
        contentAlignment = Alignment.Center,
    ) { Text(badgeText(n), color = Color.White, fontSize = 10.sp, fontWeight = FontWeight.Bold, lineHeight = 12.sp) }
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
    onExtra: (OmegaNavExtra) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (style) {
        OmegaNavStyle.GLASS -> OmegaTabBar(items, selected, onSelect, modifier)
        OmegaNavStyle.MINIMAL_DARK -> MinimalDarkBar(items, selected, onSelect, badges, modifier)
        OmegaNavStyle.FLOATING_CAPSULE -> FloatingCapsuleBar(items, selected, onSelect, badges, postOpen, onPostOpen, modifier)
        OmegaNavStyle.GROUPED_CAPSULE -> GroupedCapsuleBar(items, selected, onSelect, badges, modifier)
        OmegaNavStyle.SLIDING_LINE -> SlidingLineBar(items, selected, onSelect, badges, modifier)
        OmegaNavStyle.GRADIENT_EXPAND -> GradientExpandBar(items, selected, onSelect, badges, onExtra, modifier)
    }
}

// ───────── a. 极简深色导航 ─────────

@Composable
private fun MinimalDarkBar(items: List<OmegaTabItem>, selected: Int, onSelect: (Int) -> Unit, badges: Map<Int, Int>, modifier: Modifier) {
    val shape = RoundedCornerShape(24.dp)
    Row(
        modifier.fillMaxWidth().padding(horizontal = 14.dp).height(64.dp).shadow(12.dp, shape).clip(shape).background(Color.Black).testTag("omega_nav_minimal_dark"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        items.forEachIndexed { i, it ->
            val sel = i == selected
            val col by animateColorAsState(if (sel) Color.White else Color(0xFF8E8E93), label = "md$i")
            Column(Modifier.weight(1f).fillMaxHeight().tap { onSelect(i) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                Box {
                    Icon(it.icon, it.label, tint = col, modifier = Modifier.size(24.dp))
                    Badge(badges[i] ?: 0, Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-6).dp))
                }
                Spacer(Modifier.height(3.dp))
                Text(it.label, style = OmegaType.Tab, color = col)
            }
        }
    }
}

// ───────── b. 悬浮胶囊导航 ─────────

@Composable
private fun FloatingCapsuleBar(
    items: List<OmegaTabItem>, selected: Int, onSelect: (Int) -> Unit, badges: Map<Int, Int>,
    postOpen: Boolean, onPostOpen: (Boolean) -> Unit, modifier: Modifier,
) {
    // Five positions: 伙伴 · 会话 · [+] · 任务 · 更多 (多屏 lives in 更多).
    val slots = listOf(0, 1, -1, 3, 4)
    val shape = RoundedCornerShape(32.dp)
    Box(modifier.fillMaxWidth().padding(horizontal = 18.dp).height(76.dp).testTag("omega_nav_floating_capsule"), contentAlignment = Alignment.BottomCenter) {
        Row(
            Modifier.fillMaxWidth().height(62.dp).shadow(14.dp, shape).clip(shape).background(Color(0xFFF4F4F6)),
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
                            Icon(it.icon, it.label, tint = col, modifier = Modifier.size(23.dp))
                            Badge(badges[idx] ?: 0, Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-6).dp))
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
        ) { Icon(Icons.Outlined.Add, if (postOpen) "收起" else "发布", tint = Color.White, modifier = Modifier.size(28.dp)) }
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
                Text("发布给 Omega", style = OmegaType.Row, color = Color(0xFF111111))
                Spacer(Modifier.height(10.dp))
                BasicTextField(
                    value = text, onValueChange = { text = it },
                    textStyle = OmegaType.Body.copy(color = Color(0xFF111111)), cursorBrush = SolidColor(Color(0xFF111111)),
                    minLines = 3, maxLines = 6,
                    modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(Color.White.copy(alpha = 0.7f)).padding(12.dp),
                    decorationBox = { inner ->
                        if (text.isEmpty()) Text("写点什么，发布后会开一个新会话交给 Omega…", style = OmegaType.Body, color = Color(0xFF8E8E93))
                        inner()
                    },
                )
                Spacer(Modifier.height(12.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
                    Text("取消", style = OmegaType.Row, color = Color(0xFF6E6E73), modifier = Modifier.clip(RoundedCornerShape(14.dp)).tap(onDismiss).padding(horizontal = 14.dp, vertical = 8.dp))
                    Spacer(Modifier.width(6.dp))
                    val can = text.isNotBlank()
                    Text(
                        "发布", style = OmegaType.Row.copy(fontWeight = FontWeight.Bold), color = Color.White,
                        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(if (can) Color(0xFF111111) else Color(0xFFBDBDC2))
                            .tap { if (can) { val t = text.trim(); text = ""; onPost(t) } }.padding(horizontal = 18.dp, vertical = 8.dp),
                    )
                }
            }
        }
    }
}

// ───────── c. 分组式胶囊导航 ─────────

@Composable
private fun GroupedCapsuleBar(items: List<OmegaTabItem>, selected: Int, onSelect: (Int) -> Unit, badges: Map<Int, Int>, modifier: Modifier) {
    val bar = Color(0xFF1C1C1E).copy(alpha = 0.78f)
    val shape = RoundedCornerShape(30.dp)
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp).height(60.dp).testTag("omega_nav_grouped_capsule"), verticalAlignment = Alignment.CenterVertically) {
        // Left group: 伙伴 · 会话 · 多屏
        Row(Modifier.fillMaxHeight().shadow(10.dp, shape).clip(shape).background(bar).border(0.6.dp, Color.White.copy(alpha = 0.10f), shape).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            listOf(0, 1, 2).forEach { i -> GroupIcon(items[i], i == selected, badges[i] ?: 0) { onSelect(i) } }
        }
        Spacer(Modifier.weight(1f)) // blank gap in the middle
        // Right group: 通知 (任务) · 头像 (更多)
        Row(Modifier.fillMaxHeight().shadow(10.dp, shape).clip(shape).background(bar).border(0.6.dp, Color.White.copy(alpha = 0.10f), shape).padding(horizontal = 6.dp),
            verticalAlignment = Alignment.CenterVertically) {
            GroupIcon(OmegaTabItem("任务通知", Icons.Outlined.Notifications), selected == 3, badges[3] ?: 0) { onSelect(3) }
            val selAvatar = selected == 4
            Box(Modifier.size(48.dp).tap { onSelect(4) }, contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(36.dp).clip(CircleShape)
                        .then(if (selAvatar) Modifier.border(2.dp, Color.White, CircleShape).padding(3.dp) else Modifier)
                        .clip(CircleShape).background(Brush.linearGradient(listOf(Color(0xFF8E8E93), Color(0xFF3A3A3C)))),
                    contentAlignment = Alignment.Center,
                ) { Text("Ω", color = Color.White, fontWeight = FontWeight.Bold, fontSize = 15.sp) }
            }
        }
    }
}

@Composable
private fun GroupIcon(item: OmegaTabItem, sel: Boolean, badge: Int, onClick: () -> Unit) {
    val col by animateColorAsState(if (sel) Color.White else Color(0xFF8E8E93), label = "gi")
    Box(Modifier.size(48.dp).tap(onClick), contentAlignment = Alignment.Center) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(if (sel) Color.White.copy(alpha = 0.14f) else Color.Transparent), contentAlignment = Alignment.Center) {
            Icon(item.icon, item.label, tint = col, modifier = Modifier.size(23.dp))
        }
        Badge(badge, Modifier.align(Alignment.TopEnd).offset(x = (-2).dp, y = 4.dp))
    }
}

// ───────── d. 极简滑动指示线导航 ─────────

@Composable
private fun SlidingLineBar(items: List<OmegaTabItem>, selected: Int, onSelect: (Int) -> Unit, badges: Map<Int, Int>, modifier: Modifier) {
    val shape = RoundedCornerShape(22.dp)
    val ink = Color(0xFF1C1C1E)
    BoxWithConstraints(
        modifier.fillMaxWidth().padding(horizontal = 14.dp).height(64.dp).shadow(10.dp, shape).clip(shape).background(Color(0xFFFAFAFA)).testTag("omega_nav_sliding_line"),
    ) {
        val seg = maxWidth / items.size
        val lineW = seg * 0.42f
        val x by animateDpAsState(seg * selected + (seg - lineW) / 2, tween(320, easing = FastOutSlowInEasing), label = "line")
        Box(Modifier.offset(x = x).width(lineW).height(2.5.dp).clip(RoundedCornerShape(2.dp)).background(ink))
        Row(Modifier.fillMaxSize(), verticalAlignment = Alignment.CenterVertically) {
            items.forEachIndexed { i, it ->
                val sel = i == selected
                val col by animateColorAsState(if (sel) ink else Color(0xFF9A9AA0), tween(320), label = "sl$i")
                Column(Modifier.weight(1f).fillMaxHeight().tap { onSelect(i) }, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                    Box {
                        Icon(it.icon, it.label, tint = col, modifier = Modifier.size(23.dp))
                        Badge(badges[i] ?: 0, Modifier.align(Alignment.TopEnd).offset(x = 10.dp, y = (-6).dp))
                    }
                    Spacer(Modifier.height(3.dp))
                    Text(it.label, style = OmegaType.Tab, color = col)
                }
            }
        }
    }
}

// ───────── e. 渐变展开式导航 ─────────

@Composable
private fun GradientExpandBar(
    items: List<OmegaTabItem>, selected: Int, onSelect: (Int) -> Unit, badges: Map<Int, Int>,
    onExtra: (OmegaNavExtra) -> Unit, modifier: Modifier,
) {
    // Expanded (menu open) and selected (current tab) are separate states.
    var expanded by rememberSaveable { mutableStateOf(false) }
    val band = RoundedCornerShape(32.dp)
    val shape = RoundedCornerShape(26.dp)
    Column(
        modifier.fillMaxWidth().padding(horizontal = 12.dp).clip(band)
            .background(Brush.linearGradient(listOf(Color(0xFF5E6E86), Color(0xFF8C8FA0), Color(0xFFE79A5E))))
            .padding(8.dp).testTag("omega_nav_gradient_expand"),
    ) {
        AnimatedVisibility(expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OmegaNavExtra.entries.forEach { ex ->
                    Row(
                        Modifier.weight(1f).height(44.dp).clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.40f))
                            .border(0.7.dp, Color.White.copy(alpha = 0.22f), RoundedCornerShape(16.dp))
                            .tap { expanded = false; onExtra(ex) },
                        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(ex.icon, null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(ex.label, style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = Color.White)
                    }
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().height(58.dp).clip(shape).background(Color(0xFF15161A).copy(alpha = 0.62f))
                .border(0.8.dp, Color.White.copy(alpha = 0.24f), shape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            (0..3).forEach { i ->
                val it = items[i]
                val sel = i == selected
                val col by animateColorAsState(if (sel) Color.White else Color.White.copy(alpha = 0.55f), label = "ge$i")
                Box(Modifier.weight(1f).fillMaxHeight().tap { expanded = false; onSelect(i) }, contentAlignment = Alignment.Center) {
                    Box(Modifier.size(42.dp).clip(CircleShape).background(if (sel) Color.White.copy(alpha = 0.16f) else Color.Transparent), contentAlignment = Alignment.Center) {
                        Icon(it.icon, it.label, tint = col, modifier = Modifier.size(24.dp))
                    }
                    Badge(badges[i] ?: 0, Modifier.align(Alignment.TopCenter).offset(x = 14.dp, y = 6.dp))
                }
            }
            val moreSel = selected == 4
            Box(Modifier.weight(1f).fillMaxHeight().tap { expanded = !expanded }, contentAlignment = Alignment.Center) {
                Box(
                    Modifier.size(42.dp).clip(CircleShape).background(if (expanded || moreSel) Color.White.copy(alpha = 0.16f) else Color.Transparent),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(Icons.Outlined.DragIndicator, if (expanded) "收起更多" else "展开更多",
                        tint = if (expanded || moreSel) Color.White else Color.White.copy(alpha = 0.55f), modifier = Modifier.size(24.dp))
                }
            }
        }
    }
}

/** Small static preview of a style for the picker in 外观. */
@Composable
fun OmegaNavStylePreview(style: OmegaNavStyle, modifier: Modifier = Modifier) {
    val sample = listOf(
        OmegaTabItem("伙伴", Icons.Outlined.Settings), OmegaTabItem("会话", Icons.Outlined.History),
        OmegaTabItem("多屏", Icons.Outlined.Bookmarks), OmegaTabItem("任务", Icons.Outlined.Notifications),
        OmegaTabItem("更多", Icons.Outlined.DragIndicator),
    )
    Box(modifier.fillMaxWidth().height(if (style == OmegaNavStyle.GRADIENT_EXPAND) 84.dp else 80.dp), contentAlignment = Alignment.Center) {
        when (style) {
            OmegaNavStyle.FLOATING_CAPSULE -> FloatingCapsuleBar(sample, 0, {}, mapOf(3 to 2), false, {}, Modifier)
            else -> OmegaNavBar(style, sample, 0, {}, mapOf(3 to 2), false, {}, {}, Modifier)
        }
    }
}
