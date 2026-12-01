package com.omegabot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.drawBehind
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
    // [omegabot 1.0.4] Same geometry as HqTopBar: 42dp back circle, centred glass pill title.
    CompositionLocalProvider(LocalContentColor provides s.ink) {
        Box(modifier.fillMaxWidth().background(s.bg).statusBarsPadding().padding(horizontal = Hq.Gutter, vertical = 6.dp).height(46.dp)) {
            val circle = hqFill2(s).copy(alpha = if (s.dark) 0.92f else 1f)
            // The back circle is drawn only when the caller actually put something in the slot.
            androidx.compose.ui.layout.Layout(
                content = { navigationIcon() },
                modifier = Modifier.align(Alignment.CenterStart).drawBehind { if (size.width > 0f) drawCircle(circle) },
            ) { ms, _ ->
                val ps = ms.map { it.measure(androidx.compose.ui.unit.Constraints()) }
                if (ps.isEmpty() || ps.all { it.width == 0 }) layout(0, 0) {}
                else { val d = 42.dp.roundToPx(); layout(d, d) { ps.forEach { it.place((d - it.width) / 2, (d - it.height) / 2) } } }
            }
            Box(
                Modifier.align(Alignment.Center).padding(horizontal = 56.dp).clip(androidx.compose.foundation.shape.RoundedCornerShape(23.dp))
                    .background(hqFill2(s).copy(alpha = if (s.dark) 0.92f else 1f)).padding(horizontal = 16.dp, vertical = 6.dp),
            ) { ProvideTextStyle(HqType.Nav.copy(color = s.ink)) { title() } }
            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) { actions() }
        }
    }
}
