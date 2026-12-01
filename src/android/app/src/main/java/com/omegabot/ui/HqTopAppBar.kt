package com.omegabot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * [omegabot 1.0.3] Drop-in for Material3 `TopAppBar(...)` on legacy deep pages: same
 * parameter names, HQ look (round soft back button, centred title, soft action
 * circles, skin canvas). Colours / scroll behaviour passed by old call sites are
 * accepted and ignored so every page reads the active Omega skin.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HqTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    expandedHeight: Dp = 46.dp,
    windowInsets: WindowInsets? = null,
    colors: TopAppBarColors? = null,
    scrollBehavior: TopAppBarScrollBehavior? = null,
) {
    val s = LocalOmegaSkin.current
    CompositionLocalProvider(LocalContentColor provides s.ink) {
        Box(modifier.fillMaxWidth().background(s.bg).statusBarsPadding().padding(horizontal = Hq.Gutter, vertical = 6.dp).height(46.dp)) {
            Box(Modifier.align(Alignment.CenterStart).clip(CircleShape).background(hqFill2(s))) { navigationIcon() }
            Box(Modifier.align(Alignment.Center).padding(horizontal = 60.dp)) { ProvideTextStyle(HqType.Nav.copy(color = s.ink)) { title() } }
            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) { actions() }
        }
    }
}
