package com.openminis.app.ui.settings

import com.openminis.app.ui.glass.frosted
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.LocalMinimumInteractiveComponentSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import com.omegabot.ui.hqcompat.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import com.omegabot.ui.hqcompat.CenterAlignedTopAppBar
import com.omegabot.ui.hqcompat.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.i18n.uppercaseForDisplay

/**
 * Shared primitives for settings pages. Grouped-card layout (iOS inset-grouped style).
 *
 * Structure:
 *   SettingsScaffold(title, actions?) {
 *     SettingsSection(header?, footer?) { SettingsRow/SwitchRow/ValueRow(...) ... }
 *     SettingsSection(...) { ... }
 *   }
 */

// ─── Scaffold ──────────────────────────────────────────────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScaffold(
    title: String,
    // [T-android-settings-ui-md3] #11 onBack is nullable so an EDIT screen can
    // suppress the back arrow and use an explicit Cancel/Save action pair instead
    // (a back arrow + a "Cancel" action that both pop the screen is redundant and
    // semantically muddy). Non-edit screens keep passing a non-null onBack and get
    // the usual back arrow — unchanged.
    onBack: (() -> Unit)? = null,
    actions: @Composable (() -> Unit)? = null,
    // [T-android-modeldetail-savecancel-ios-parity] Optional custom
    // navigation slot — e.g. a leading Cancel text action on modal-style
    // edit screens. When null, the slot falls back to the back arrow iff
    // onBack is set, so every existing caller renders unchanged.
    navigation: @Composable (() -> Unit)? = null,
    // [T-android-modeldetail-savecancel-ios-parity] Center the title
    // (CenterAlignedTopAppBar) for iOS-modal-style edit screens. Default
    // keeps the start-aligned TopAppBar.
    centerTitle: Boolean = false,
    floatingActionButton: @Composable (() -> Unit)? = null,
    scrollable: Boolean = true,
    // [T-android-storage-usage-cache] Optional bottom action bar (e.g. a
    // selection mode's actions). Null keeps every existing caller unchanged.
    bottomBar: @Composable (() -> Unit)? = null,
    content: @Composable ColumnScope.() -> Unit,
) {
    // [omegabot 1.0.4] One HQ bar for every legacy page: back circle + centred glass pill title.
    val skin = com.omegabot.ui.LocalOmegaSkin.current
    Scaffold(
        topBar = {
            com.omegabot.ui.HqTopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    when {
                        navigation != null -> navigation()
                        onBack != null -> IconButton(onClick = onBack) {
                            Icon(com.omegabot.ui.icons.Lx.ChevronLeft, contentDescription = "返回", tint = skin.ink)
                        }
                    }
                },
                actions = { actions?.invoke() },
            )
        },
        floatingActionButton = { floatingActionButton?.invoke() },
        bottomBar = { bottomBar?.invoke() },
        containerColor = skin.bg,
    ) { padding ->
        val baseMod = Modifier
            .fillMaxSize()
            .padding(padding)
            .imePadding()
        Column(
            modifier = if (scrollable) baseMod.verticalScroll(rememberScrollState()).padding(bottom = 24.dp) else baseMod,
            content = content,
        )
    }
}

// ─── Switch ────────────────────────────────────────────────────────────────────

/** [omegabot 1.0.4] HqKit toggle (green track, white knob). Signature kept for every caller. */
@Composable
fun SettingsSwitch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    colors: androidx.compose.material3.SwitchColors? = null,
) {
    Box(modifier) { com.omegabot.ui.HqToggle(checked, onCheckedChange, enabled) }
}

// ─── Section ───────────────────────────────────────────────────────────────────

/** HqKit grouped section: section label, soft rounded group, optional plain caption below. */
@Composable
fun SettingsSection(
    header: String? = null,
    footer: String? = null,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val skin = com.omegabot.ui.LocalOmegaSkin.current
    Column(modifier = modifier.fillMaxWidth().padding(top = if (header == null) 14.dp else 0.dp)) {
        if (header != null) com.omegabot.ui.HqSection(header)
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = com.omegabot.ui.Hq.Gutter)
                .clip(com.omegabot.ui.Hq.GroupShape)
                .background(com.omegabot.ui.hqFill(skin)),
        ) {
            CompositionLocalProvider(com.omegabot.ui.hqcompat.LocalHqNested provides true) { content() }
        }
        if (footer != null) {
            Text(
                text = footer,
                style = com.omegabot.ui.HqType.Caption,
                color = skin.ink2,
                modifier = Modifier.padding(start = com.omegabot.ui.Hq.Page + 4.dp, end = com.omegabot.ui.Hq.Page, top = 8.dp, bottom = 4.dp),
            )
        }
    }
}

// ─── Row primitives ────────────────────────────────────────────────────────────

/** HqKit row: tinted icon tile, title + plain subtitle, trailing slot, chevron, inset divider. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun SettingsRow(
    title: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconColor: Color = MaterialTheme.colorScheme.primary,
    onClick: (() -> Unit)? = null,
    showChevron: Boolean = onClick != null,
    showDivider: Boolean = true,
    titleColor: Color = MaterialTheme.colorScheme.onSurface,
    trailing: (@Composable () -> Unit)? = null,
    minHeight: Dp = 56.dp,
    onLongClick: (() -> Unit)? = null,
) {
    val skin = com.omegabot.ui.LocalOmegaSkin.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = minOf(minHeight, 52.dp))
                .then(
                    when {
                        onClick != null && onLongClick != null -> Modifier.combinedClickable(onClick = onClick, onLongClick = onLongClick)
                        onClick != null -> Modifier.clickable(onClick = onClick)
                        else -> Modifier
                    },
                )
                .padding(horizontal = com.omegabot.ui.Hq.Gutter, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) {
                // Theme primary/brand colours map to a muted HQ tint; explicit category colours are kept muted.
                val tint = if (iconColor == MaterialTheme.colorScheme.primary) com.omegabot.ui.omegaAutoTint(title) else iconColor
                com.omegabot.ui.HqIconTile(icon, tint)
                Spacer(Modifier.width(12.dp))
            }
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                Text(
                    text = title,
                    style = com.omegabot.ui.HqType.Row,
                    color = if (titleColor == MaterialTheme.colorScheme.onSurface) skin.ink else titleColor,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
                if (subtitle != null) {
                    Text(subtitle, style = com.omegabot.ui.HqType.Sub, color = skin.ink2, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
            if (trailing != null) {
                Spacer(Modifier.width(8.dp))
                CompositionLocalProvider(androidx.compose.material3.LocalContentColor provides skin.ink2) { trailing() }
            }
            if (showChevron) {
                Spacer(Modifier.width(4.dp))
                Icon(com.omegabot.ui.icons.Lx.ChevronRight, contentDescription = null, tint = skin.ink2.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
            }
        }
        if (showDivider) com.omegabot.ui.HqDivider(start = if (icon != null) com.omegabot.ui.Hq.Gutter + 42.dp else com.omegabot.ui.Hq.Gutter)
    }
}

/** Title + HQ toggle row. */
@Composable
fun SettingsSwitchRow(
    title: String,
    subtitle: String? = null,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    icon: ImageVector? = null,
    iconColor: Color = MaterialTheme.colorScheme.primary,
    enabled: Boolean = true,
    showDivider: Boolean = true,
) {
    SettingsRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        iconColor = iconColor,
        onClick = if (enabled) ({ onCheckedChange(!checked) }) else null,
        showChevron = false,
        showDivider = showDivider,
        trailing = { SettingsSwitch(checked = checked, onCheckedChange = onCheckedChange, enabled = enabled) },
    )
}

/** Title + right-aligned value text (tap opens picker/detail). */
@Composable
fun SettingsValueRow(
    title: String,
    value: String,
    subtitle: String? = null,
    icon: ImageVector? = null,
    iconColor: Color = MaterialTheme.colorScheme.primary,
    valueColor: Color = MaterialTheme.colorScheme.onSurfaceVariant,
    onClick: (() -> Unit)? = null,
    showDivider: Boolean = true,
) {
    SettingsRow(
        title = title,
        subtitle = subtitle,
        icon = icon,
        iconColor = iconColor,
        onClick = onClick,
        showChevron = onClick != null,
        showDivider = showDivider,
        trailing = {
            Text(
                value,
                style = com.omegabot.ui.HqType.Sub,
                color = if (valueColor == MaterialTheme.colorScheme.onSurfaceVariant) com.omegabot.ui.LocalOmegaSkin.current.ink2 else valueColor,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.widthIn(max = 170.dp),
            )
        },
    )
}

/** Single-choice row: accent check on the selected one. */
@Composable
fun SettingsChoiceRow(
    title: String,
    selected: Boolean,
    onSelect: () -> Unit,
    leading: (@Composable () -> Unit)? = null,
    showDivider: Boolean = true,
) {
    val skin = com.omegabot.ui.LocalOmegaSkin.current
    Column {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .clickable(onClick = onSelect)
                .padding(horizontal = com.omegabot.ui.Hq.Gutter, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (leading != null) {
                leading()
                Spacer(Modifier.width(12.dp))
            }
            Text(title, style = com.omegabot.ui.HqType.Row, color = skin.ink, modifier = Modifier.weight(1f))
            if (selected) {
                Icon(com.omegabot.ui.icons.Lx.Check, contentDescription = "已选", tint = skin.accent2, modifier = Modifier.size(20.dp))
            }
        }
        if (showDivider) com.omegabot.ui.HqDivider()
    }
}

/** Container for non-row content inside a group (sliders, pickers, custom content). */
@Composable
fun SettingsCardBlock(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier
            .padding(horizontal = com.omegabot.ui.Hq.Gutter, vertical = 12.dp)
            .fillMaxWidth(),
        content = content,
    )
}
