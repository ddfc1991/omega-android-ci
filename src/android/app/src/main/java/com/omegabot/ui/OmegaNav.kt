package com.omegabot.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.AnimatedVisibilityScope
import androidx.compose.animation.ExperimentalSharedTransitionApi
import androidx.compose.animation.SharedTransitionScope
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.composed
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// ───────────────────────── Navigation into the Omega shell ─────────────────────────

/** Tab the Omega shell should switch to next time it is shown (consumed once). */
object OmegaShellState {
    private val _requested = MutableStateFlow<Int?>(null)
    val requested: StateFlow<Int?> = _requested.asStateFlow()
    fun request(tab: Int) { _requested.value = tab.coerceIn(0, OmegaTabs.items.lastIndex) }
    fun consume(): Int? = _requested.value.also { _requested.value = null }
}

/** The app's NavHostController for screens that only need to reach the Omega shell. */
val LocalOmegaNav = staticCompositionLocalOf<NavHostController?> { null }

private fun NavHostController.hasHome(): Boolean =
    runCatching { getBackStackEntry(OmegaRoutes.HOME); true }.getOrDefault(false)

/**
 * Return to the Omega shell: pop down to it when it is on the back stack,
 * otherwise (the stack started on a deep link) replace the whole stack with it.
 */
fun NavHostController.goOmegaHome() {
    if (currentDestination?.route == OmegaRoutes.HOME) return
    if (hasHome()) {
        popBackStack(OmegaRoutes.HOME, inclusive = false)
    } else {
        navigate(OmegaRoutes.HOME) {
            popUpTo(graph.id) { inclusive = true }
            launchSingleTop = true
        }
    }
}

/**
 * [omegabot 1.0.4] The shell's four bottom destinations. 伙伴 is no longer a
 * tab (it lives in 我的 › 伙伴), 会话 is the 对话 tab's drawer, 更多 merged
 * into 我的. Use these constants, never raw indices.
 */
object OmegaTabs {
    const val CHAT = 0
    const val TASKS = 1
    const val DEVICES = 2
    const val ME = 3
    val items: List<OmegaTabItem> = listOf(
        OmegaTabItem("对话", OmegaIcons.chat),
        OmegaTabItem("任务", OmegaIcons.tasks),
        OmegaTabItem("设备", OmegaIcons.devices),
        OmegaTabItem("我的", OmegaIcons.me),
    )
}

/** Open the Omega shell on [tab] (see [OmegaTabs]). */
fun NavHostController.navigateToOmegaTab(tab: Int) {
    OmegaShellState.request(tab)
    goOmegaHome()
}

// ───────────────────────── Shared element (container transform) ─────────────────────────

@OptIn(ExperimentalSharedTransitionApi::class)
val LocalOmegaSharedScope = staticCompositionLocalOf<SharedTransitionScope?> { null }
val LocalOmegaNavScope = compositionLocalOf<AnimatedVisibilityScope?> { null }

/**
 * Container transform between a list card and the detail page it opens: both
 * sides use the same [key]. No-op when reduce-motion is on or outside the
 * NavHost's shared-transition layout.
 */
@OptIn(ExperimentalSharedTransitionApi::class)
fun Modifier.omegaShared(key: String): Modifier = composed {
    val st = LocalOmegaSharedScope.current
    val av = LocalOmegaNavScope.current
    if (st == null || av == null || LocalReduceMotion.current) {
        Modifier
    } else {
        with(st) { Modifier.sharedBounds(rememberSharedContentState(key), av) }
    }
}

// ───────────────────────── Skeleton / shimmer ─────────────────────────

/** Soft shimmer sweep for skeleton placeholders; static under reduce-motion. */
fun Modifier.omegaShimmer(shape: RoundedCornerShape = RoundedCornerShape(10.dp)): Modifier = composed {
    val s = LocalOmegaSkin.current
    val reduce = LocalReduceMotion.current
    val base = if (s.dark) Color.White.copy(alpha = 0.06f) else Color.Black.copy(alpha = 0.06f)
    val hi = if (s.dark) Color.White.copy(alpha = 0.14f) else Color.Black.copy(alpha = 0.11f)
    if (reduce) {
        this.clip(shape).background(base)
    } else {
        val t = rememberInfiniteTransition(label = "shimmer")
        val x by t.animateFloat(-1f, 2f, infiniteRepeatable(tween(1300, easing = LinearEasing), RepeatMode.Restart), label = "sx")
        this.clip(shape).background(
            Brush.linearGradient(listOf(base, hi, base), start = Offset(x * 600f - 300f, 0f), end = Offset(x * 600f + 300f, 0f)),
        )
    }
}

/** One skeleton list row (avatar + two lines) shown while a list loads. */
@Composable
fun SkeletonRow(modifier: Modifier = Modifier) {
    Row(modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(38.dp).omegaShimmer(RoundedCornerShape(19.dp)))
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Box(Modifier.fillMaxWidth(0.55f).height(14.dp).omegaShimmer())
            Spacer(Modifier.height(8.dp))
            Box(Modifier.fillMaxWidth(0.85f).height(11.dp).omegaShimmer())
        }
    }
}

// ───────────────────────── Empty state ─────────────────────────

/** Honest empty state: what is missing, and one clear next step. */
@Composable
fun OmegaEmptyState(
    title: String,
    body: String,
    action: String? = null,
    modifier: Modifier = Modifier,
    secondary: String? = null,
    onSecondary: (() -> Unit)? = null,
    onAction: (() -> Unit)? = null,
) {
    val s = LocalOmegaSkin.current
    Column(modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 28.dp), horizontalAlignment = Alignment.Start) {
        PebbleFace("Ω", size = 44.dp, state = PebbleState.OFF, color = s.accent)
        Spacer(Modifier.height(14.dp))
        Text(title, style = OmegaType.Title, color = s.ink)
        Spacer(Modifier.height(6.dp))
        Text(body, style = OmegaType.Body, color = s.ink2)
        if (action != null && onAction != null) {
            Spacer(Modifier.height(16.dp))
            GradientButton(action, Modifier.fillMaxWidth(), onClick = onAction)
        }
        if (secondary != null && onSecondary != null) {
            Spacer(Modifier.height(4.dp))
            Text(secondary, style = OmegaType.Row, color = s.accent, modifier = Modifier.pressable(onClick = onSecondary).padding(vertical = 10.dp))
        }
    }
}

// ───────────────────────── Toasts / snackbars ─────────────────────────

data class OmegaToastData(
    val message: String,
    val actionLabel: String? = null,
    val onAction: (() -> Unit)? = null,
    /** Runs when the toast leaves without its action (timeout or replaced). */
    val onTimeout: (() -> Unit)? = null,
    val tone: Tone = Tone.NEUTRAL,
    val id: Long = System.nanoTime(),
) {
    enum class Tone { NEUTRAL, OK, WARN, BAD }
}

/** App-wide Omega toast bus. One toast at a time; a new one commits the old one. */
object OmegaToast {
    private val _current = MutableStateFlow<OmegaToastData?>(null)
    val current: StateFlow<OmegaToastData?> = _current.asStateFlow()

    fun show(data: OmegaToastData) {
        val prev = _current.value
        _current.value = data
        prev?.onTimeout?.invoke()
    }

    fun show(message: String, tone: OmegaToastData.Tone = OmegaToastData.Tone.NEUTRAL) = show(OmegaToastData(message, tone = tone))

    /** Undo pattern: [commit] runs when the toast times out; [undo] when the user taps 撤销. */
    fun undo(message: String, undo: () -> Unit, commit: () -> Unit) =
        show(OmegaToastData(message, actionLabel = "撤销", onAction = undo, onTimeout = commit))

    internal fun dismiss(id: Long, actionTaken: Boolean) {
        val cur = _current.value ?: return
        if (cur.id != id) return
        _current.value = null
        if (actionTaken) cur.onAction?.invoke() else cur.onTimeout?.invoke()
    }
}

/** Floating glass toast at the bottom of the screen. Place once, at the app root. */
@Composable
fun OmegaToastHost(modifier: Modifier = Modifier, bottomPadding: Dp = 84.dp) {
    val data by OmegaToast.current.collectAsState()
    val reduce = LocalReduceMotion.current
    val haptic = LocalHapticFeedback.current
    val s = LocalOmegaSkin.current
    LaunchedEffect(data?.id) {
        val d = data ?: return@LaunchedEffect
        delay(if (d.actionLabel != null) 4500 else 2600)
        OmegaToast.dismiss(d.id, actionTaken = false)
    }
    Box(modifier.fillMaxSize().navigationBarsPadding().padding(bottom = bottomPadding), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            visible = data != null,
            enter = if (reduce) fadeIn(tween(0)) else slideInVertically(spring(dampingRatio = 0.72f, stiffness = 500f)) { it } + fadeIn(),
            exit = if (reduce) fadeOut(tween(0)) else slideOutVertically(tween(180)) { it / 2 } + fadeOut(tween(180)),
        ) {
            val d = data ?: return@AnimatedVisibility
            val dot = when (d.tone) {
                OmegaToastData.Tone.OK -> s.ok
                OmegaToastData.Tone.WARN -> s.warn
                OmegaToastData.Tone.BAD -> s.bad
                OmegaToastData.Tone.NEUTRAL -> s.accent
            }
            val shape = RoundedCornerShape(com.omegabot.ui.OmegaRadius.Card)
            Row(
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(shape)
                    .background(if (s.dark) s.surface2.copy(alpha = 0.96f) else Color.White.copy(alpha = 0.97f))
                    .border(0.8.dp, s.glassEdge, shape).padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Box(Modifier.size(8.dp).clip(CircleShape).background(dot))
                Text(d.message, style = OmegaType.Body, color = s.ink, modifier = Modifier.weight(1f))
                if (d.actionLabel != null) {
                    Text(
                        d.actionLabel, style = OmegaType.Row.copy(fontWeight = FontWeight.Bold), color = s.accent,
                        modifier = Modifier.clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).pressable {
                            haptic.performHapticFeedback(HapticFeedbackType.Confirm)
                            OmegaToast.dismiss(d.id, actionTaken = true)
                        }.padding(horizontal = 12.dp, vertical = 6.dp),
                    )
                }
            }
        }
    }
}

/** Remembered haptic helper for key actions (confirm / reject / long-press). */
class OmegaHaptics(private val h: androidx.compose.ui.hapticfeedback.HapticFeedback) {
    fun confirm() = h.performHapticFeedback(HapticFeedbackType.Confirm)
    fun reject() = h.performHapticFeedback(HapticFeedbackType.Reject)
    fun long() = h.performHapticFeedback(HapticFeedbackType.LongPress)
}

@Composable
fun rememberOmegaHaptics(): OmegaHaptics {
    val h = LocalHapticFeedback.current
    return remember(h) { OmegaHaptics(h) }
}
