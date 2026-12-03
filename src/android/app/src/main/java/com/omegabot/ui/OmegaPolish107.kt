package com.omegabot.ui

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/** [omegabot 1.0.7] One-time UX hints (stored in their own prefs file, not in any existing key). */
object OmegaUxHints {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("omega_ux_hints", Context.MODE_PRIVATE)
    fun shouldShow(ctx: Context, key: String): Boolean = !p(ctx).getBoolean(key, false)
    fun markShown(ctx: Context, key: String) = p(ctx).edit().putBoolean(key, true).apply()
    const val SWIPE_ROW = "swipe_row_hint"
}

/**
 * [omegabot 1.0.7] Snackbar in the Omega toast look (rounded card, skin surface, tone dot,
 * accent action with a confirm haptic) — replaces the stock Material snackbar in chat.
 */
@Composable
fun OmegaSnackbar(data: SnackbarData) {
    val s = LocalOmegaSkin.current
    val haptic = LocalHapticFeedback.current
    val shape = RoundedCornerShape(OmegaRadius.Card)
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().clip(shape)
            .background(if (s.dark) s.surface2.copy(alpha = 0.97f) else Color.White.copy(alpha = 0.98f))
            .border(0.8.dp, s.glassEdge, shape)
            .padding(start = 16.dp, end = 8.dp, top = 12.dp, bottom = 12.dp)
            .testTag("omega_snackbar"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(Modifier.size(8.dp).clip(CircleShape).background(s.accent))
        Text(data.visuals.message, style = OmegaType.Body, color = s.ink, modifier = Modifier.weight(1f))
        val label = data.visuals.actionLabel
        if (label != null) {
            Text(
                label, style = OmegaType.Row.copy(fontWeight = FontWeight.Bold), color = s.accent,
                modifier = Modifier.clip(RoundedCornerShape(OmegaRadius.Small)).pressable(haptic = false) {
                    haptic.performHapticFeedback(HapticFeedbackType.Confirm); data.performAction()
                }.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        } else if (data.visuals.withDismissAction) {
            Text(
                "关闭", style = OmegaType.Row, color = s.ink2,
                modifier = Modifier.clip(RoundedCornerShape(OmegaRadius.Small)).pressable { data.dismiss() }.padding(horizontal = 12.dp, vertical = 6.dp),
            )
        }
    }
}

/**
 * [omegabot 1.0.7] Chat-open skeleton: three shimmering bubbles (reply · user · reply) shown
 * while a session's history loads, instead of a bare "…". Static when motion is reduced.
 */
@Composable
fun OmegaChatSkeleton(modifier: Modifier = Modifier) {
    val s = LocalOmegaSkin.current
    val base = if (s.dark) s.surface2 else Color.Black.copy(alpha = 0.06f)
    val brush = rememberShimmerBrush(base, if (s.dark) s.surface2.copy(alpha = 0.55f) else Color.Black.copy(alpha = 0.03f))
    Column(modifier.fillMaxWidth().padding(horizontal = 16.dp).testTag("omega_chat_skeleton"), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(20.dp).clip(CircleShape).background(brush))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.fillMaxWidth(0.72f).height(64.dp).clip(RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)).background(brush))
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            Box(Modifier.fillMaxWidth(0.46f).height(40.dp).clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)).background(brush))
        }
        Row(verticalAlignment = Alignment.Top) {
            Box(Modifier.size(20.dp).clip(CircleShape).background(brush))
            Spacer(Modifier.width(8.dp))
            Box(Modifier.fillMaxWidth(0.58f).height(44.dp).clip(RoundedCornerShape(20.dp, 20.dp, 20.dp, 6.dp)).background(brush))
        }
    }
}
