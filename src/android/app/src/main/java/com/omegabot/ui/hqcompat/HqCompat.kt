package com.omegabot.ui.hqcompat

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ButtonColors
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonElevation
import androidx.compose.material3.CardColors
import androidx.compose.material3.CardElevation
import androidx.compose.material3.ChipColors
import androidx.compose.material3.ChipElevation
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.SelectableChipColors
import androidx.compose.material3.SelectableChipElevation
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.TextFieldColors
import androidx.compose.material3.TextFieldDefaults
import androidx.compose.material3.TopAppBarColors
import androidx.compose.material3.TopAppBarScrollBehavior
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.foundation.layout.WindowInsets
import com.omegabot.ui.Hq
import com.omegabot.ui.HqToggle
import com.omegabot.ui.HqType
import com.omegabot.ui.LocalOmegaSkin
import com.omegabot.ui.hqFill
import com.omegabot.ui.hqFill2

/**
 * [omegabot 1.0.4] HqKit drop-ins for the Material3 controls the legacy (openminis / mibot)
 * page bodies call. Every legacy UI file imports these instead of androidx.compose.material3.*
 * (same names, same parameter lists), so the old bodies render with HqKit visuals:
 *  - buttons: pill shape, accent primary / soft-fill secondary, never a border or elevation;
 *  - Switch → [HqToggle];
 *  - Card → soft group fill, 18dp corners, no border; a card inside a group or another card
 *    becomes a plain block (no nested bordered cards);
 *  - text fields: soft filled field, 12dp corners, no outline;
 *  - dialogs: HQ confirm-dialog surface; chips: HQ chips; top bars: [com.omegabot.ui.HqTopAppBar].
 * Caller-passed colours are honoured only for meaning (error / danger content), never for chrome.
 */

/** True inside an HQ group or card: nested cards drop their own fill. */
val LocalHqNested = compositionLocalOf { false }

private fun Color.isClear() = alpha < 0.05f

// ───────────── buttons ─────────────

@Composable
private fun hqPill(
    onClick: () -> Unit, modifier: Modifier, enabled: Boolean, container: Color, content: Color,
    contentPadding: PaddingValues?, interactionSource: MutableInteractionSource?, body: @Composable RowScope.() -> Unit,
) {
    androidx.compose.material3.Button(
        onClick = onClick,
        modifier = modifier.heightIn(min = 40.dp),
        enabled = enabled,
        shape = RoundedCornerShape(22.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = container, contentColor = content,
            disabledContainerColor = container.copy(alpha = container.alpha * 0.45f), disabledContentColor = content.copy(alpha = 0.45f),
        ),
        elevation = null,
        border = null,
        contentPadding = contentPadding ?: PaddingValues(horizontal = 18.dp, vertical = 8.dp),
        interactionSource = interactionSource,
    ) { ProvideTextStyle(HqType.Row.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)) { body() } }
}

@Composable
fun Button(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors? = null,
    elevation: ButtonElevation? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val s = LocalOmegaSkin.current
    val primary = MaterialTheme.colorScheme.primary
    val c = colors
    val (bg, fg) = when {
        c == null || c.containerColor == primary || c.containerColor.isClear() -> s.accent to s.onAccent
        else -> c.containerColor to c.contentColor // error / danger fills keep their meaning
    }
    hqPill(onClick, modifier, enabled, bg, fg, contentPadding, interactionSource, content)
}

@Composable
fun FilledTonalButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors? = null,
    elevation: ButtonElevation? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) = OutlinedButton(onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, interactionSource, content)

@Composable
fun ElevatedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors? = null,
    elevation: ButtonElevation? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) = OutlinedButton(onClick, modifier, enabled, shape, colors, elevation, border, contentPadding, interactionSource, content)

/** Secondary action: soft fill, ink text (danger content colour kept), no outline. */
@Composable
fun OutlinedButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors? = null,
    elevation: ButtonElevation? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val s = LocalOmegaSkin.current
    val cs = MaterialTheme.colorScheme
    val fg = colors?.contentColor?.takeIf { it == cs.error || it == s.bad } ?: s.ink
    hqPill(onClick, modifier, enabled, hqFill2(s), fg, contentPadding, interactionSource, content)
}

/** Ghost action: accent text, no fill. */
@Composable
fun TextButton(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: ButtonColors? = null,
    elevation: ButtonElevation? = null,
    border: BorderStroke? = null,
    contentPadding: PaddingValues? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable RowScope.() -> Unit,
) {
    val s = LocalOmegaSkin.current
    val cs = MaterialTheme.colorScheme
    val passed = colors?.contentColor
    val fg = when {
        passed == null || passed == cs.primary || passed.isClear() -> s.accent2
        else -> passed
    }
    androidx.compose.material3.TextButton(
        onClick = onClick, modifier = modifier, enabled = enabled, shape = RoundedCornerShape(22.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = fg, disabledContentColor = fg.copy(alpha = 0.4f)),
        contentPadding = contentPadding ?: ButtonDefaults.TextButtonContentPadding, interactionSource = interactionSource,
    ) { ProvideTextStyle(HqType.Row.copy(fontSize = 15.sp, fontWeight = FontWeight.SemiBold)) { content() } }
}

// ───────────── switch ─────────────

@Composable
fun Switch(
    checked: Boolean,
    onCheckedChange: ((Boolean) -> Unit)?,
    modifier: Modifier = Modifier,
    thumbContent: (@Composable () -> Unit)? = null,
    enabled: Boolean = true,
    colors: SwitchColors? = null,
    interactionSource: MutableInteractionSource? = null,
) {
    androidx.compose.foundation.layout.Box(modifier) { HqToggle(checked, onCheckedChange, enabled) }
}

// ───────────── cards ─────────────

@Composable
private fun hqCardBody(
    modifier: Modifier, onClick: (() -> Unit)?, enabled: Boolean, colors: CardColors?, content: @Composable ColumnScope.() -> Unit,
) {
    val s = LocalOmegaSkin.current
    val cs = MaterialTheme.colorScheme
    val nested = LocalHqNested.current
    val passed = colors?.containerColor
    // A meaningful fill (error / accent container) stays; surface roles become the HQ fill.
    val meaningful = passed != null && (passed == cs.errorContainer || passed == cs.primaryContainer || passed == cs.tertiaryContainer)
    val bg = when {
        meaningful -> passed!!
        nested -> hqFill2(s)
        else -> hqFill(s)
    }
    val fg = colors?.contentColor?.takeIf { meaningful } ?: s.ink
    CompositionLocalProvider(LocalHqNested provides true, LocalContentColor provides fg) {
        Column(
            modifier.clip(if (nested) RoundedCornerShape(14.dp) else Hq.GroupShape).background(bg)
                .then(if (onClick != null) Modifier.clickable(enabled = enabled, onClick = onClick) else Modifier),
            content = content,
        )
    }
}

@Composable
fun Card(
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    colors: CardColors? = null,
    elevation: CardElevation? = null,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) = hqCardBody(modifier, null, true, colors, content)

@Composable
fun Card(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: CardColors? = null,
    elevation: CardElevation? = null,
    border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable ColumnScope.() -> Unit,
) = hqCardBody(modifier, onClick, enabled, colors, content)

@Composable
fun OutlinedCard(
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    colors: CardColors? = null,
    elevation: CardElevation? = null,
    border: BorderStroke? = null,
    content: @Composable ColumnScope.() -> Unit,
) = hqCardBody(modifier, null, true, colors, content)

@Composable
fun OutlinedCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: CardColors? = null,
    elevation: CardElevation? = null,
    border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable ColumnScope.() -> Unit,
) = hqCardBody(modifier, onClick, enabled, colors, content)

@Composable
fun ElevatedCard(
    modifier: Modifier = Modifier,
    shape: Shape? = null,
    colors: CardColors? = null,
    elevation: CardElevation? = null,
    content: @Composable ColumnScope.() -> Unit,
) = hqCardBody(modifier, null, true, colors, content)

@Composable
fun ElevatedCard(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    shape: Shape? = null,
    colors: CardColors? = null,
    elevation: CardElevation? = null,
    interactionSource: MutableInteractionSource? = null,
    content: @Composable ColumnScope.() -> Unit,
) = hqCardBody(modifier, onClick, enabled, colors, content)

// ───────────── text fields ─────────────

@Composable
private fun hqFieldColors(): TextFieldColors {
    val s = LocalOmegaSkin.current
    val fill = hqFill2(s)
    return TextFieldDefaults.colors(
        focusedContainerColor = fill, unfocusedContainerColor = fill, disabledContainerColor = fill.copy(alpha = 0.6f), errorContainerColor = fill,
        focusedIndicatorColor = Color.Transparent, unfocusedIndicatorColor = Color.Transparent, disabledIndicatorColor = Color.Transparent,
        errorIndicatorColor = s.bad,
        focusedTextColor = s.ink, unfocusedTextColor = s.ink, disabledTextColor = s.ink2,
        focusedLabelColor = s.accent2, unfocusedLabelColor = s.ink2, cursorColor = s.accent2,
        focusedPlaceholderColor = s.ink2, unfocusedPlaceholderColor = s.ink2,
        focusedSupportingTextColor = s.ink2, unfocusedSupportingTextColor = s.ink2, errorSupportingTextColor = s.bad,
        focusedLeadingIconColor = s.ink2, unfocusedLeadingIconColor = s.ink2, focusedTrailingIconColor = s.ink2, unfocusedTrailingIconColor = s.ink2,
    )
}

private val FieldShape = RoundedCornerShape(12.dp)

@Composable
fun OutlinedTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle? = null,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    prefix: @Composable (() -> Unit)? = null,
    suffix: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape? = null,
    colors: TextFieldColors? = null,
) = androidx.compose.material3.TextField(
    value, onValueChange, modifier, enabled, readOnly, textStyle ?: HqType.Body, label, placeholder, leadingIcon, trailingIcon,
    prefix, suffix, supportingText, isError, visualTransformation, keyboardOptions, keyboardActions, singleLine, maxLines, minLines,
    interactionSource, FieldShape, hqFieldColors(),
)

@Composable
fun OutlinedTextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle? = null,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    prefix: @Composable (() -> Unit)? = null,
    suffix: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape? = null,
    colors: TextFieldColors? = null,
) = androidx.compose.material3.TextField(
    value, onValueChange, modifier, enabled, readOnly, textStyle ?: HqType.Body, label, placeholder, leadingIcon, trailingIcon,
    prefix, suffix, supportingText, isError, visualTransformation, keyboardOptions, keyboardActions, singleLine, maxLines, minLines,
    interactionSource, FieldShape, hqFieldColors(),
)

@Composable
fun TextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle? = null,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    prefix: @Composable (() -> Unit)? = null,
    suffix: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape? = null,
    colors: TextFieldColors? = null,
) = OutlinedTextField(value, onValueChange, modifier, enabled, readOnly, textStyle, label, placeholder, leadingIcon, trailingIcon, prefix, suffix,
    supportingText, isError, visualTransformation, keyboardOptions, keyboardActions, singleLine, maxLines, minLines, interactionSource, shape, colors)

@Composable
fun TextField(
    value: TextFieldValue,
    onValueChange: (TextFieldValue) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    readOnly: Boolean = false,
    textStyle: TextStyle? = null,
    label: @Composable (() -> Unit)? = null,
    placeholder: @Composable (() -> Unit)? = null,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    prefix: @Composable (() -> Unit)? = null,
    suffix: @Composable (() -> Unit)? = null,
    supportingText: @Composable (() -> Unit)? = null,
    isError: Boolean = false,
    visualTransformation: VisualTransformation = VisualTransformation.None,
    keyboardOptions: KeyboardOptions = KeyboardOptions.Default,
    keyboardActions: KeyboardActions = KeyboardActions.Default,
    singleLine: Boolean = false,
    maxLines: Int = if (singleLine) 1 else Int.MAX_VALUE,
    minLines: Int = 1,
    interactionSource: MutableInteractionSource? = null,
    shape: Shape? = null,
    colors: TextFieldColors? = null,
) = OutlinedTextField(value, onValueChange, modifier, enabled, readOnly, textStyle, label, placeholder, leadingIcon, trailingIcon, prefix, suffix,
    supportingText, isError, visualTransformation, keyboardOptions, keyboardActions, singleLine, maxLines, minLines, interactionSource, shape, colors)

// ───────────── dialogs ─────────────

@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    shape: Shape? = null,
    containerColor: Color? = null,
    iconContentColor: Color? = null,
    titleContentColor: Color? = null,
    textContentColor: Color? = null,
    tonalElevation: Dp = 0.dp,
    properties: DialogProperties = DialogProperties(),
) {
    val s = LocalOmegaSkin.current
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = confirmButton,
        modifier = modifier,
        dismissButton = dismissButton,
        icon = icon,
        title = title?.let { t -> { ProvideTextStyle(HqType.Title) { t() } } },
        text = text?.let { t -> { ProvideTextStyle(HqType.Body) { t() } } },
        shape = RoundedCornerShape(24.dp),
        containerColor = if (s.dark) s.surface else Color.White,
        iconContentColor = s.accent2,
        titleContentColor = s.ink,
        textContentColor = s.ink2,
        tonalElevation = 0.dp,
        properties = properties,
    )
}

// ───────────── chips ─────────────

@Composable
private fun hqChipBody(
    selected: Boolean, onClick: () -> Unit, enabled: Boolean, modifier: Modifier,
    leadingIcon: @Composable (() -> Unit)?, trailingIcon: @Composable (() -> Unit)?, label: @Composable () -> Unit,
) {
    val s = LocalOmegaSkin.current
    val bg = if (selected) s.accent else hqFill2(s)
    val fg = if (selected) s.onAccent else s.ink
    Row(
        modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(bg).graphicsLayer { alpha = if (enabled) 1f else 0.45f }
            .clickable(enabled = enabled, onClick = onClick).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.Center,
    ) {
        CompositionLocalProvider(LocalContentColor provides fg) {
            if (leadingIcon != null) { leadingIcon(); Spacer(Modifier.width(6.dp)) }
            ProvideTextStyle(HqType.Sub.copy(fontWeight = FontWeight.SemiBold, color = fg)) { label() }
            if (trailingIcon != null) { Spacer(Modifier.width(6.dp)); trailingIcon() }
        }
    }
}

@Composable
fun FilterChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    shape: Shape? = null,
    colors: SelectableChipColors? = null,
    elevation: SelectableChipElevation? = null,
    border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null,
) = hqChipBody(selected, onClick, enabled, modifier, leadingIcon, trailingIcon, label)

@Composable
fun InputChip(
    selected: Boolean,
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    avatar: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    shape: Shape? = null,
    colors: SelectableChipColors? = null,
    elevation: SelectableChipElevation? = null,
    border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null,
) = hqChipBody(selected, onClick, enabled, modifier, leadingIcon ?: avatar, trailingIcon, label)

@Composable
fun AssistChip(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    leadingIcon: @Composable (() -> Unit)? = null,
    trailingIcon: @Composable (() -> Unit)? = null,
    shape: Shape? = null,
    colors: ChipColors? = null,
    elevation: ChipElevation? = null,
    border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null,
) = hqChipBody(false, onClick, enabled, modifier, leadingIcon, trailingIcon, label)

@Composable
fun SuggestionChip(
    onClick: () -> Unit,
    label: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    icon: @Composable (() -> Unit)? = null,
    shape: Shape? = null,
    colors: ChipColors? = null,
    elevation: ChipElevation? = null,
    border: BorderStroke? = null,
    interactionSource: MutableInteractionSource? = null,
) = hqChipBody(false, onClick, enabled, modifier, icon, null, label)

// ───────────── top bars ─────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    expandedHeight: Dp = 46.dp,
    windowInsets: WindowInsets? = null,
    colors: TopAppBarColors? = null,
    scrollBehavior: TopAppBarScrollBehavior? = null,
) = com.omegabot.ui.HqTopAppBar(title, modifier, navigationIcon, actions, expandedHeight, windowInsets, colors, scrollBehavior)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CenterAlignedTopAppBar(
    title: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    navigationIcon: @Composable () -> Unit = {},
    actions: @Composable RowScope.() -> Unit = {},
    expandedHeight: Dp = 46.dp,
    windowInsets: WindowInsets? = null,
    colors: TopAppBarColors? = null,
    scrollBehavior: TopAppBarScrollBehavior? = null,
) = com.omegabot.ui.HqTopAppBar(title, modifier, navigationIcon, actions, expandedHeight, windowInsets, colors, scrollBehavior)
