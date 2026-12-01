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
    CHATS(R.string.glass_tab_chats, com.omegabot.ui.icons.Lx.ChatBubbleOutline, com.omegabot.ui.icons.Lx.ChatBubble),
    FEED(R.string.glass_tab_feed, com.omegabot.ui.icons.Lx.DynamicFeed, com.omegabot.ui.icons.Lx.DynamicFeed),
    IDEAS(R.string.glass_tab_ideas, com.omegabot.ui.icons.Lx.Lightbulb, com.omegabot.ui.icons.Lx.Lightbulb),
    // [fork/mibot-ui-tabs] Bots moved to Settings; this slot is 群聊 now.
    GROUPS(R.string.glass_tab_groups, com.omegabot.ui.icons.Lx.Groups, com.omegabot.ui.icons.Lx.Groups),
    SETTINGS(R.string.glass_tab_settings, com.omegabot.ui.icons.Lx.Settings, com.omegabot.ui.icons.Lx.Settings),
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

