package com.openminis.app.ui.glass

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChatBubble
import androidx.compose.material.icons.filled.DynamicFeed
import androidx.compose.material.icons.filled.Lightbulb
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.outlined.ChatBubbleOutline
import androidx.compose.material.icons.outlined.DynamicFeed
import androidx.compose.material.icons.outlined.Lightbulb
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Groups
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.R
import com.omegabot.ui.navigateToOmegaTab
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.TaskAlt
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState

/** Top-level pages reached from the floating tab bar. */
enum class GlassTab(val labelRes: Int, val icon: ImageVector, val selectedIcon: ImageVector) {
    CHATS(R.string.glass_tab_chats, Icons.Outlined.ChatBubbleOutline, Icons.Filled.ChatBubble),
    FEED(R.string.glass_tab_feed, Icons.Outlined.DynamicFeed, Icons.Filled.DynamicFeed),
    IDEAS(R.string.glass_tab_ideas, Icons.Outlined.Lightbulb, Icons.Filled.Lightbulb),
    // [fork/mibot-ui-tabs] Bots moved to Settings; this slot is 群聊 now.
    GROUPS(R.string.glass_tab_groups, Icons.Outlined.Groups, Icons.Filled.Groups),
    SETTINGS(R.string.glass_tab_settings, Icons.Outlined.Settings, Icons.Filled.Settings),
}

/** [fork/mibot-v4] Floating capsule height and its gap to the screen bottom. */
val GlassTabBarCapsule: Dp = 62.dp // [omegabot 1.0.1] matches OmegaTabBar
val GlassTabBarMargin: Dp = 10.dp

/** Space the floating bar takes above the navigation-bar inset. */
val GlassTabBarHeight: Dp = GlassTabBarCapsule + GlassTabBarMargin

/**
 * Bottom space a page under the bar should leave (content padding for lists
 * that scroll beneath the glass, or plain padding for foreign screens).
 */
val LocalGlassBottomInset = compositionLocalOf { 0.dp }

/**
 * [fork/glass-ui] Hosts one tab page: backdrop + page as the Haze source, and
 * the docked glass bar (full width, hairline top border) above it. [scrollUnder] = true lets the page draw
 * beneath the bar (it must honour [LocalGlassBottomInset] as content
 * padding); false pads the page instead, for stock screens with their own
 * bottom FABs.
 */
@Composable
fun GlassTabShell(
    current: GlassTab,
    onSelect: (GlassTab) -> Unit,
    scrollUnder: Boolean,
    // [fork/mibot-v2] The shared backdrop now sits behind the whole NavHost.
    showBackdrop: Boolean = false, // [omegabot 1.0.1] no purple glass backdrop; the NavHost canvas shows through
    content: @Composable BoxScope.() -> Unit,
) {
  GlassStyleTheme {
    val haze = rememberHazeState()
    val style = LocalGlassStyle.current
    GlassSystemBars(lightIcons = style == GlassStyle.DUSK)
    val inset = GlassTabBarHeight
    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().hazeSource(haze)) {
            if (showBackdrop) GlassScreenBackdrop()
            Box(
                Modifier
                    .fillMaxSize()
                    .then(
                        if (scrollUnder) Modifier
                        else Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = inset),
                    ),
            ) {
                val navBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                CompositionLocalProvider(LocalGlassBottomInset provides if (scrollUnder) inset + navBottom else 0.dp) {
                    content()
                }
            }
        }
        // [omegabot 1.0.1] mibot's 5-tab bar is gone: the Omega floating bar
        // (伙伴/会话/多屏/任务/更多) sits here, and a tap returns to the Omega shell
        // on that tab. Pages reached from 更多 highlight 更多.
        OmegaGlassBar(current, Modifier.align(Alignment.BottomCenter))
    }
  }
}

/** Omega tab index a legacy glass page belongs to. */
private fun GlassTab.omegaIndex(): Int = if (this == GlassTab.CHATS) 1 else 4

private val omegaBarItems = listOf(
    com.omegabot.ui.OmegaTabItem("伙伴", Icons.Outlined.Face),
    com.omegabot.ui.OmegaTabItem("会话", Icons.AutoMirrored.Outlined.Chat),
    com.omegabot.ui.OmegaTabItem("多屏", Icons.Outlined.GridView),
    com.omegabot.ui.OmegaTabItem("任务", Icons.Outlined.TaskAlt),
    com.omegabot.ui.OmegaTabItem("更多", Icons.Outlined.MoreHoriz),
)

/** The Omega floating glass bar for pages outside the Omega shell. */
@Composable
private fun OmegaGlassBar(current: GlassTab, modifier: Modifier = Modifier) {
    val nav = com.omegabot.ui.LocalOmegaNav.current
    val selected = current.omegaIndex()
    // Back from a page that is the root of the stack (deep link) lands on the shell, never exits to nothing.
    if (nav != null && nav.previousBackStackEntry == null) {
        androidx.activity.compose.BackHandler { nav.navigateToOmegaTabCompat(selected) }
    }
    com.omegabot.ui.OmegaTabBar(
        items = omegaBarItems,
        selected = selected,
        onSelect = { i -> nav?.navigateToOmegaTabCompat(i) },
        modifier = modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = GlassTabBarMargin),
    )
}

private fun androidx.navigation.NavHostController.navigateToOmegaTabCompat(i: Int) = navigateToOmegaTab(i)

/**
 * [fork/mibot-ui-tabs] The chat screen as the 对话 tab: the chat keeps its own
 * theme and background; only the floating bar is added under it. The bar
 * steps aside while the keyboard is up so the composer sits on the IME.
 */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun GlassChatTabFrame(
    onSelect: (GlassTab) -> Unit,
    content: @Composable () -> Unit,
) {
    val imeVisible = WindowInsets.isImeVisible
    val haze = rememberHazeState()
    Box(Modifier.fillMaxSize()) {
        Box(
            Modifier
                .fillMaxSize()
                .hazeSource(haze)
                .then(
                    if (imeVisible) Modifier
                    else Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = GlassTabBarHeight),
                ),
        ) { content() }
        if (!imeVisible) {
            OmegaGlassBar(GlassTab.CHATS, Modifier.align(Alignment.BottomCenter))
        }
    }
}

/** Status/navigation bar icon colour while a glass page is showing; restored after. */
@Composable
private fun GlassSystemBars(lightIcons: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    if (view.isInEditMode) return
    // [fork/mibot-v5] Restore to the APP theme on dispose, not to the value
    // captured on entry: tab shells overlap during navigation, so the captured
    // value could be a stale pre-theme default (white icons on the light sidebar).
    val appDark = com.openminis.app.ui.theme.LocalMibotDark.current
    androidx.compose.runtime.DisposableEffect(lightIcons, appDark) {
        val window = (view.context as? android.app.Activity)?.window
        val ctl = window?.let { androidx.core.view.WindowCompat.getInsetsController(it, view) }
        ctl?.isAppearanceLightStatusBars = !lightIcons
        ctl?.isAppearanceLightNavigationBars = !lightIcons
        onDispose {
            ctl?.isAppearanceLightStatusBars = !appDark
            ctl?.isAppearanceLightNavigationBars = !appDark
        }
    }
}

/** The user's backdrop, dimmed toward the theme background for legibility. */
@Composable
fun GlassScreenBackdrop() {
    val context = androidx.compose.ui.platform.LocalContext.current
    val settings by remember(context) { GlassPrefs.flow(context) }.collectAsState()
    Box(Modifier.fillMaxSize()) {
        GlassBackdrop(settings = settings)
        if (settings.mode != BackdropMode.PLAIN) {
            Box(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background.copy(alpha = settings.dim)))
        }
    }
}

/** [fork/mibot-v4] Refined line glyph for each tab. */
private fun GlassTab.glyph(): com.openminis.app.mibot.design.LineGlyph = with(com.openminis.app.mibot.design.LineIcons) {
    when (this@glyph) {
        GlassTab.CHATS -> MessageCircle
        GlassTab.FEED -> Newspaper
        GlassTab.IDEAS -> Lightbulb
        GlassTab.GROUPS -> Users
        GlassTab.SETTINGS -> Settings
    }
}

/**
 * [fork/mibot-v4] Floating frosted-glass tab bar: a rounded capsule inset
 * from the screen edges that really blurs the page scrolling beneath it
 * (Haze RenderEffect on API 31+; translucent tinted scrim + hairline on 30),
 * a top highlight rim, line icons (duotone + brick-red when selected).
 */
@Composable
private fun GlassTabBar(
    current: GlassTab,
    onSelect: (GlassTab) -> Unit,
    style: GlassStyle,
    haze: dev.chrisbanes.haze.HazeState,
    modifier: Modifier = Modifier,
) {
    val selectedColor = MaterialTheme.colorScheme.primary
    val idleColor = MaterialTheme.colorScheme.onSurfaceVariant
    val dark = style == GlassStyle.DUSK
    val shape = RoundedCornerShape(com.omegabot.ui.OmegaRadius.Large)
    val rim = Brush.verticalGradient(
        listOf(
            Color.White.copy(alpha = if (dark) 0.22f else 0.85f),
            GlassStyles.hairline(style),
        ),
    )
    Box(
        modifier
            .fillMaxWidth()
            .windowInsetsPadding(WindowInsets.navigationBars)
            .padding(start = 12.dp, end = 12.dp, bottom = GlassTabBarMargin),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(GlassTabBarCapsule)
                // [fork/frost] Shared frosted surface: blur of the page beneath,
                // 0.62/0.72 scrim (0.88 flat below API 31), rim + soft shadow.
                .frosted(shape, FrostLevel.Bar, border = false, elevation = 8.dp, haze = haze)
                .border(1.dp, rim, shape),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            GlassTab.entries.forEach { tab ->
                val selected = tab == current
                val label = stringResource(tab.labelRes)
                val color by animateColorAsState(if (selected) selectedColor else idleColor, label = "tabColor")
                Column(
                    Modifier
                        .weight(1f)
                        .fillMaxHeight()
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            role = Role.Tab,
                        ) { onSelect(tab) }
                        .semantics {
                            this.selected = selected
                            contentDescription = label
                        },
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center,
                ) {
                    Box(
                        Modifier
                            .size(width = 48.dp, height = 28.dp)
                            .clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small))
                            .background(if (selected) selectedColor.copy(alpha = if (dark) 0.20f else 0.12f) else Color.Transparent),
                        contentAlignment = Alignment.Center,
                    ) {
                        com.openminis.app.mibot.design.Glyph(
                            tab.glyph(),
                            size = 22.dp,
                            tint = color,
                            duotone = selected,
                        )
                    }
                    Text(
                        label,
                        fontSize = 11.sp,
                        lineHeight = 13.sp,
                        maxLines = 1,
                        color = color,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }
    }
}
