package com.openminis.app.ui.components

import com.openminis.app.ui.glass.frosted
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.foundation.background
import androidx.compose.ui.draw.clip
import androidx.compose.ui.unit.dp
import com.openminis.app.i18n.uppercaseForDisplay

/**
 * iOS Settings-style "inset grouped" section. Renders an uppercase
 * teal header above a 16dp rounded surface card containing the
 * caller's [content] rows. Pair with [SettingsRowDivider] between
 * rows so the dividers stop short of the card's curved edges.
 *
 * Apply this to any settings detail screen that wants the
 * SF-Symbols Settings.app look — initially adopted by
 * RootfsManagementScreen (T168).
 */
@Composable
fun SettingsSection(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    // [omegabot 1.0.4] HqKit section + soft group (no frost, no border).
    val skin = com.omegabot.ui.LocalOmegaSkin.current
    Column(modifier = modifier.fillMaxWidth()) {
        com.omegabot.ui.HqSection(title)
        Column(
            Modifier.padding(horizontal = com.omegabot.ui.Hq.Gutter).fillMaxWidth()
                .clip(com.omegabot.ui.Hq.GroupShape).background(com.omegabot.ui.hqFill(skin)),
        ) {
            androidx.compose.runtime.CompositionLocalProvider(com.omegabot.ui.hqcompat.LocalHqNested provides true) { content() }
        }
        Spacer(modifier = Modifier.height(8.dp))
    }
}

/**
 * Thin divider for rows inside a [SettingsSection]. Pads in 16dp on
 * either side so the line stops short of the rounded card edge,
 * matching iOS Settings' inset divider style.
 */
@Composable
fun SettingsRowDivider(modifier: Modifier = Modifier) {
    com.omegabot.ui.HqDivider()
}
