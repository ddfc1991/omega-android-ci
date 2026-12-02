package com.openminis.app.ui.chat

import com.openminis.app.R

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.NoteAdd
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.Brush
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.EditNote
import androidx.compose.material.icons.filled.Groups
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.Language
import androidx.compose.material.icons.filled.Psychology
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Terminal
import androidx.compose.ui.graphics.Color

// [T-android-split-chat] Pure tool-label / duration / timestamp formatting
// helpers extracted verbatim from ChatScreen.kt. `internal` so the rest of the
// chat package (still in ChatScreen.kt) can call them across the file boundary.
// No logic change — code moved as-is.

internal val stepTimestampFormatter: java.text.SimpleDateFormat =
    java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US)

internal fun formatStepTimestamp(epochMs: Long): String =
    stepTimestampFormatter.format(java.util.Date(epochMs))

// [T-step-timestamp v2 aa8b1128] Short "elapsed-or-final duration"
// label for the tool detail header. Cross-platform format contract:
//   < 60s   → "3s"
//   < 1h    → "2m30s" (drops the seconds suffix when seconds == 0)
//   ≥ 1h    → "1h12m"
// When `stillRunning` is true the result is suffixed "…" so the
// header reads "12s…" while the tool is in flight.
// Negative / non-positive values clamp to 0.
internal fun formatStepDuration(seconds: Long, stillRunning: Boolean): String {
    val safe = seconds.coerceAtLeast(0L)
    val base = when {
        safe < 60L -> "${safe}s"
        safe < 3600L -> {
            val m = safe / 60L
            val s = safe % 60L
            if (s == 0L) "${m}m" else "${m}m${s}s"
        }
        else -> {
            val h = safe / 3600L
            val m = (safe % 3600L) / 60L
            if (m == 0L) "${h}h" else "${h}h${m}m"
        }
    }
    return if (stillRunning) "$base…" else base
}

// Helper: tool accent color
internal fun toolAccentColor(toolName: String): Color = when (toolName) {
    "shell_execute" -> com.omegabot.ui.OmegaTokens.ok
    "file_read" -> com.omegabot.ui.OmegaTokens.accent2
    "file_write" -> com.omegabot.ui.OmegaTokens.accent
    "file_edit" -> com.omegabot.ui.OmegaTokens.warn
    "browser_use" -> com.omegabot.ui.OmegaTokens.accent
    "read_image" -> com.omegabot.ui.OmegaTokens.accent2
    "image_generate" -> com.omegabot.ui.OmegaTokens.accent
    "memory_write", "memory_get" -> Color(0xFFFF2D55)
    "web_search" -> com.omegabot.ui.OmegaTokens.accent2    // iOS: .cyan for search
    // [T-sub-agents-v1] Current name + the pre-rename one still in shipped transcripts.
    "subagent_task", "delegate_task", "agent_status" -> HelperAccentStatic  // iOS: HelperAccent.color (electric violet)
    else -> com.omegabot.ui.OmegaTokens.ink2
}

// Helper: tool icon (iOS: distinct SF Symbols per tool type)
internal fun toolIconFor(toolName: String) = when (toolName) {
    "shell_execute" -> Icons.Default.Terminal
    "file_read" -> Icons.Default.Description         // iOS: doc.text
    "file_write" -> Icons.AutoMirrored.Filled.NoteAdd   // iOS: doc.text.fill (filled variant)
    "file_edit" -> Icons.Default.EditNote             // iOS: square.and.pencil
    "browser_use" -> Icons.Default.Language            // iOS: globe
    "read_image" -> Icons.Default.Image                // iOS: photo
    "image_generate" -> Icons.Default.Brush
    "memory_write", "memory_get" -> Icons.Default.Psychology // iOS: brain.head.profile
    "web_search" -> Icons.Default.Search               // iOS: magnifyingglass
    "subagent_task", "delegate_task", "agent_status" -> Icons.Default.Groups  // iOS: person.2.wave.2
    else -> Icons.Default.Build
}

// [T-android-overlay-two-row] View-layer twin of [toolIconFor], for callers
// that build a classic View hierarchy instead of Compose (the floating-window
// capsule in ToolOverlayController). An ImageVector cannot be handed to an
// ImageView, so the same vocabulary has to exist a second time as drawable
// resources — but it lives HERE, beside the Compose map, so the two are edited
// together and cannot silently diverge. Adding a tool means adding it to both.
@androidx.annotation.DrawableRes
internal fun toolIconResFor(toolName: String?): Int = when (toolName) {
    "shell_execute" -> R.drawable.ic_tool_terminal
    "file_read" -> R.drawable.ic_tool_description
    "file_write" -> R.drawable.ic_tool_note_add
    "file_edit" -> R.drawable.ic_tool_edit_note
    "browser_use" -> R.drawable.ic_tool_globe
    "read_image", "image_generate" -> R.drawable.ic_tool_image
    "memory_write", "memory_get" -> R.drawable.ic_tool_psychology
    "web_search" -> R.drawable.ic_tool_search
    "subagent_task", "delegate_task", "agent_status" -> R.drawable.ic_tool_groups
    else -> R.drawable.ic_tool_build
}

// [T-android-overlay-two-row] View-layer twin of [toolAccentColor]. Same
// literals, as a packed ARGB Int rather than a Compose Color.
@androidx.annotation.ColorInt
internal fun toolAccentColorInt(toolName: String?): Int = when (toolName) {
    "shell_execute" -> 0xFF34C759.toInt()
    "file_read" -> 0xFF32ADE6.toInt()
    "file_write" -> 0xFF007AFF.toInt()
    "file_edit" -> 0xFFFF9500.toInt()
    "browser_use" -> 0xFF007AFF.toInt()
    "read_image", "image_generate" -> 0xFFAF52DE.toInt()
    "memory_write", "memory_get" -> 0xFFFF2D55.toInt()
    "web_search" -> 0xFF32ADE6.toInt()
    "subagent_task", "delegate_task", "agent_status" -> 0xFFAF52DE.toInt()
    else -> 0xFF8E8E93.toInt()
}

/**
 * [T-android-overlay-two-row] Humanized fallback title for a tool call whose
 * model-supplied `tool_title` has not arrived (or was never sent).
 *
 * This mirrors ChatViewModel.friendlyToolTitle, which is what the chat stream's
 * tool pill shows in the same situation. Kept as a separate copy rather than
 * hoisting that private member, because ChatViewModel is a very large file that
 * several sessions edit concurrently; the vocabulary here is small and stable.
 */
internal fun friendlyToolTitleFor(toolName: String?): String = when (toolName) {
    // [omegabot 1.0.2] App-side fallback labels are Chinese. A model-supplied
    // `tool_title` (e.g. "Try navigating to article again") is shown as the
    // model wrote it; only these fallbacks come from our code.
    null, "" -> "Omega"
    "shell_execute" -> "执行命令"
    "file_read" -> "读取文件"
    "file_write" -> "写入文件"
    "file_edit" -> "编辑文件"
    "browser_use" -> "浏览网页"
    "read_image" -> "查看图片"
    "image_generate" -> "生成图片"
    "memory_write" -> "写入记忆"
    "memory_get" -> "读取记忆"
    "web_search" -> "搜索网页"
    "user_ask" -> "向你提问"
    "subagent_task", "delegate_task" -> "委派给伙伴"
    "agent_status" -> "查看伙伴进度"
    else -> "调用 $toolName"
}

// Helper: tool display name for "Omega 正在使用 X"
internal fun toolDisplayName(toolName: String): String = when (toolName) {
    "shell_execute" -> "终端"
    "file_read" -> "文件读取"
    "file_write" -> "文件写入"
    "file_edit" -> "文件编辑"
    "browser_use" -> "浏览器"
    "read_image" -> "图片查看"
    "image_generate" -> "生图"
    "memory_write" -> "记忆"
    "memory_get" -> "记忆"
    "web_search" -> "搜索"
    "subagent_task", "delegate_task", "agent_status" -> "伙伴"
    else -> toolName
}

/**
 * Full "Omega 正在…" label shown in the tool detail sheet's bottom bar.
 */
internal fun toolTitleLabel(toolName: String): String = when (toolName) {
    "shell_execute" -> "Omega 正在使用终端"
    "file_read" -> "Omega 正在读取文件"
    "file_write" -> "Omega 正在使用编辑器"
    "file_edit" -> "Omega 正在编辑文件"
    "browser_use" -> "Omega 正在使用浏览器"
    "read_image" -> "Omega 正在查看图片"
    "image_generate" -> "Omega 正在生成图片"
    "memory_write", "memory_get" -> "Omega 正在使用记忆"
    "web_search" -> "Omega 正在搜索"
    "subagent_task", "delegate_task", "agent_status" -> "Omega 正在调用伙伴"
    else -> "Omega 正在使用 ${toolDisplayName(toolName)}"
}

// Helper: format duration (iOS: < 1s → "0.1s", < 60s → "45s", >= 60s → "2m 10s")
internal fun formatToolDuration(ms: Long): String {
    val seconds = ms / 1000.0
    return when {
        seconds < 1 -> String.format("%.1fs", seconds)
        seconds < 60 -> String.format("%.0fs", seconds)
        else -> {
            val m = (seconds / 60).toInt()
            val s = (seconds % 60).toInt()
            "${m}m ${s}s"
        }
    }
}
