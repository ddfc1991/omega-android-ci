package com.omegabot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.omegabot.core.OmegaActivityFeed
import com.omegabot.core.OmegaControl
import com.omegabot.core.OmegaEngine
import com.omegabot.core.OmegaPlanner
import com.omegabot.core.PlanState
import com.omegabot.core.ProactiveEngine
import com.omegabot.core.StepStatus
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Orb tint pair for an engine status: 待机 gray · 运行 green · 全自动 purple · 模型不可用 orange. */
fun engineTint(st: OmegaEngine.Status): Pair<Color, Color> = when (st) {
    OmegaEngine.Status.IDLE -> Color(0xFFB4B4BC) to Color(0xFF5E5E66)
    OmegaEngine.Status.RUNNING -> Color(0xFF4ADE80) to Color(0xFF0EA371)
    OmegaEngine.Status.FULL_AUTO -> Color(0xFFB9A6FF) to Color(0xFF6D4CFF)
    OmegaEngine.Status.UNAVAILABLE -> Color(0xFFFFC14D) to Color(0xFFFF8A3D)
}

/**
 * [omegabot 1.0.4] The engine in the top bar: a mini version of the home orb
 * (same [OmegaOrb] drawing — AGSL blob on API 33+, layered gradients below),
 * tinted by status. Idle it breathes slowly; running it swirls faster
 * (OrbState.ACTING). Reduce-motion keeps it still. A red count badge shows
 * unread engine results (99+ cap, hidden at 0).
 */
@Composable
fun OmegaEngineOrb(snapshot: OmegaEngine.Snapshot, onClick: () -> Unit, modifier: Modifier = Modifier, orbSize: Dp = 24.dp) {
    val (a, b) = engineTint(snapshot.status)
    val running = snapshot.status == OmegaEngine.Status.RUNNING
    val desc = "Omega 引擎 · ${snapshot.status.label}" + if (snapshot.unread > 0) " · ${badgeText(snapshot.unread)} 条未读" else ""
    Box(
        modifier.size(44.dp).clip(CircleShape).pressable(onClick = onClick).semantics { contentDescription = desc }.testTag("omega_engine_orb"),
        contentAlignment = Alignment.Center,
    ) {
        OmegaOrb(
            state = if (running) OrbState.ACTING else OrbState.IDLE,
            size = orbSize, tintA = a, tintB = b,
            breatheMs = if (running) 1100 else 3800,
        )
        OmegaBadge(snapshot.unread, Modifier.align(Alignment.TopEnd).offset(x = (-2).dp, y = 4.dp))
    }
}

private fun mins(since: Long?, now: Long): String {
    if (since == null) return ""
    val m = ((now - since) / 60_000).coerceAtLeast(0)
    return if (m < 1) "刚刚开始" else if (m < 60) "后台运行 $m 分钟" else "后台运行 ${m / 60} 小时 ${m % 60} 分"
}

/**
 * Engine bottom sheet (mockup 03): status header, 手动 / 半自动 / 全自动,
 * stats, an OPAQUE 正在做什么 panel on the skin surface colour, unread
 * results, 暂停 / 停止, and the colour legend.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmegaEngineSheet(onDismiss: () -> Unit, onOpenSession: (String) -> Unit, onConfigureModel: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val snap by OmegaEngine.state.collectAsState()
    val steps by OmegaActivityFeed.steps.collectAsState()
    val plans by OmegaPlanner.plans.collectAsState()
    val sugs by ProactiveEngine.suggestions.collectAsState()
    val unreadIds by com.openminis.app.service.SessionUnreadStore.ids.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { now = System.currentTimeMillis(); delay(15_000) } }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val fmt = remember { SimpleDateFormat("HH:mm", Locale.CHINA) }
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = sheet,
        containerColor = if (s.dark) s.surface else Color.White,
        modifier = Modifier.testTag("omega_engine_sheet"),
    ) {
        OmegaSheetSystemBars(if (s.dark) s.surface else Color.White, s.dark)
        Column(Modifier.fillMaxWidth().heightIn(max = 760.dp).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            // Header
            Row(verticalAlignment = Alignment.CenterVertically) {
                val (a, b) = engineTint(snap.status)
                OmegaOrb(if (snap.running) OrbState.ACTING else OrbState.IDLE, size = 52.dp, tintA = a, tintB = b, breatheMs = if (snap.running) 1100 else 3800)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Omega 引擎", style = OmegaType.Title.copy(fontSize = OmegaType.Row.fontSize * 1.25f), color = s.ink)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.clip(RoundedCornerShape(50)).background(a.copy(alpha = 0.18f)).padding(horizontal = 10.dp, vertical = 3.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(8.dp).clip(CircleShape).background(a))
                            Spacer(Modifier.width(6.dp))
                            Text(if (snap.paused && snap.status != OmegaEngine.Status.UNAVAILABLE) "已暂停" else snap.status.label, style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.ink)
                        }
                        Spacer(Modifier.width(8.dp))
                        Text(if (snap.running) mins(snap.runningSince, now) else listOf("手动", "半自动", "全自动")[snap.autonomy.coerceIn(0, 2)] + "模式", style = OmegaType.Caption, color = s.ink2)
                    }
                }
                Box(Modifier.size(40.dp).clip(CircleShape).background(s.glass).pressable(onClick = onDismiss), contentAlignment = Alignment.Center) {
                    OmegaGlyph(OmegaIcons.x, "关闭", tint = s.ink, size = 20.dp)
                }
            }
            if (!snap.modelOk) {
                Spacer(Modifier.height(14.dp))
                OmegaModelBanner(onConfigure = { onDismiss(); onConfigureModel() })
            }
            Spacer(Modifier.height(16.dp))
            OmegaSegmented(
                listOf("手动", "半自动", "全自动"), snap.autonomy.coerceIn(0, 2),
                onSelect = { haptics.confirm(); OmegaControl.setAutonomy(ctx, it) },
                glyphs = listOf(null, null, OmegaIcons.zap), height = 48.dp,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                when (snap.autonomy) {
                    OmegaControl.AUTONOMY_SUGGEST -> "手动：Omega 只在你开口时做事，主动发现的事情只给建议，不会自己执行。"
                    OmegaControl.AUTONOMY_SEMI -> "半自动：Omega 先拆好步骤给你看，你确认后再执行；低风险的小事会直接做。"
                    else -> "全自动：Omega 会主动执行任务，敏感操作（付款、发消息、删除）仍会先问你。运行时显示常驻通知。"
                },
                style = OmegaType.Body, color = s.ink2,
            )
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatTile("模型", if (snap.modelOk) "可用" else "不可用", Modifier.weight(1f), dot = if (snap.modelOk) s.ok else s.warn)
                StatTile("今日动作", snap.todayActions.toString(), Modifier.weight(1f))
                StatTile("待确认", snap.pending.toString(), Modifier.weight(1f), valueColor = if (snap.pending > 0) s.warn else null)
            }
            Spacer(Modifier.height(14.dp))
            // 正在做什么 — opaque panel on the skin surface colour.
            val plan = plans.firstOrNull { it.state == PlanState.RUNNING }
            val shape = RoundedCornerShape(OmegaRadius.Card)
            Column(
                Modifier.fillMaxWidth().clip(shape).background(if (s.dark) s.surface2 else Color(0xFFF4F4F6)).border(0.8.dp, s.edge, shape).padding(16.dp)
                    .testTag("omega_engine_activity"),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (snap.running) CircularProgressIndicator(Modifier.size(18.dp), color = s.accent, strokeWidth = 2.dp)
                    else OmegaGlyph(OmegaIcons.pulse, null, tint = s.ink2, size = 18.dp)
                    Spacer(Modifier.width(10.dp))
                    Text("正在做什么", style = OmegaType.Row, color = s.ink, modifier = Modifier.weight(1f))
                    if (plan != null) {
                        val done = plan.steps.count { it.status == StepStatus.DONE || it.status == StepStatus.SKIPPED }
                        Text("${plan.goal.take(8)} · $done/${plan.steps.size}", style = OmegaType.Caption, color = s.ink2, maxLines = 1)
                    }
                }
                val recent = steps.takeLast(6)
                if (recent.isEmpty() && !snap.running) {
                    Spacer(Modifier.height(10.dp))
                    Text("现在没有在做的事。交给 Omega 的任务和主动执行的动作会显示在这里。", style = OmegaType.Body, color = s.ink2)
                }
                recent.forEach { st ->
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.Top) {
                        StepMark(st.state)
                        Spacer(Modifier.width(12.dp))
                        Text(omegaStepLabel(st.tool, st.title), style = OmegaType.Body, color = if (st.state == OmegaActivityFeed.State.RUNNING) s.ink else s.ink, modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.width(8.dp))
                        Text(if (st.state == OmegaActivityFeed.State.RUNNING) "进行中" else fmt.format(Date(st.startedAt)), style = OmegaType.Caption, color = s.ink2)
                    }
                }
                snap.doing?.takeIf { snap.running && recent.none { it.state == OmegaActivityFeed.State.RUNNING } }?.let { d ->
                    Spacer(Modifier.height(10.dp))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        StepMark(OmegaActivityFeed.State.RUNNING)
                        Spacer(Modifier.width(12.dp))
                        Text(d, style = OmegaType.Body, color = s.ink, modifier = Modifier.weight(1f))
                        Text("进行中", style = OmegaType.Caption, color = s.ink2)
                    }
                }
            }
            // Unread results (the badge on the orb).
            val fresh = sugs.filter { it.status == "new" }
            if (unreadIds.isNotEmpty() || fresh.isNotEmpty()) {
                Spacer(Modifier.height(14.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("未读结果", style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.ink2, modifier = Modifier.weight(1f))
                    if (unreadIds.isNotEmpty()) Text("全部已读", style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.accent, modifier = Modifier.pressable { OmegaEngine.markAllRead() })
                }
                Spacer(Modifier.height(6.dp))
                OmegaCard(Modifier.fillMaxWidth()) {
                    unreadIds.take(5).forEachIndexed { i, id ->
                        if (i > 0) OmegaDivider(16.dp)
                        OmegaListRow(OmegaSessionTitles.titleFor(id), sub = "后台完成 · 点开查看", glyph = OmegaIcons.chat, glyphTint = s.accent, onClick = { onDismiss(); onOpenSession(id) })
                    }
                    fresh.take(5).forEachIndexed { i, sug ->
                        if (i > 0 || unreadIds.isNotEmpty()) OmegaDivider(16.dp)
                        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                            Text(sug.text, style = OmegaType.Body, color = s.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                sug.actions.take(2).forEachIndexed { ai, a ->
                                    OmegaPillButton(a.label, primary = ai == 0) { haptics.confirm(); ProactiveEngine.accept(ctx, sug.id, ai) }
                                }
                                OmegaPillButton("划掉") { ProactiveEngine.dismiss(ctx, sug.id) }
                            }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                BigAction(if (snap.paused) "继续" else "暂停", if (snap.paused) OmegaIcons.zap else OmegaIcons.pause, Modifier.weight(1f)) {
                    haptics.confirm(); OmegaEngine.togglePause(ctx)
                    OmegaToast.show(if (snap.paused) "已继续" else "已暂停主动引擎", OmegaToastData.Tone.OK)
                }
                BigAction("停止", OmegaIcons.stop, Modifier.weight(1f), danger = true) {
                    haptics.long(); OmegaEngine.stopAll(ctx)
                    OmegaToast.show("已停止所有正在执行的任务", OmegaToastData.Tone.WARN)
                }
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
                OmegaEngine.Status.entries.forEach { st ->
                    Box(Modifier.size(9.dp).clip(CircleShape).background(engineTint(st).first))
                    Spacer(Modifier.width(5.dp))
                    Text(st.label, style = OmegaType.Caption, color = s.ink2)
                    Spacer(Modifier.width(12.dp))
                }
            }
        }
    }
}

@Composable
private fun StepMark(st: OmegaActivityFeed.State) {
    val s = LocalOmegaSkin.current
    when (st) {
        OmegaActivityFeed.State.RUNNING -> CircularProgressIndicator(Modifier.size(22.dp), color = s.accent, strokeWidth = 2.dp)
        OmegaActivityFeed.State.OK -> Box(Modifier.size(22.dp).clip(CircleShape).background(s.ok.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) { OmegaGlyph(OmegaIcons.check, null, tint = s.ok, size = 14.dp) }
        OmegaActivityFeed.State.FAILED -> Box(Modifier.size(22.dp).clip(CircleShape).background(s.bad.copy(alpha = 0.2f)), contentAlignment = Alignment.Center) { OmegaGlyph(OmegaIcons.x, null, tint = s.bad, size = 14.dp) }
        OmegaActivityFeed.State.CANCELLED -> Box(Modifier.size(22.dp).clip(CircleShape).border(1.dp, s.ink2, CircleShape))
    }
}

@Composable
private fun StatTile(label: String, value: String, modifier: Modifier, dot: Color? = null, valueColor: Color? = null) {
    val s = LocalOmegaSkin.current
    val shape = RoundedCornerShape(OmegaRadius.Small)
    Column(modifier.clip(shape).background(if (s.dark) s.surface2 else Color(0xFFF4F4F6)).border(0.6.dp, s.edge, shape).padding(horizontal = 12.dp, vertical = 10.dp)) {
        Text(label, style = OmegaType.Caption, color = s.ink2)
        Spacer(Modifier.height(2.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (dot != null) { Box(Modifier.size(8.dp).clip(CircleShape).background(dot)); Spacer(Modifier.width(6.dp)) }
            Text(value, style = OmegaType.Row.copy(fontWeight = FontWeight.Bold), color = valueColor ?: s.ink)
        }
    }
}

@Composable
private fun BigAction(text: String, glyph: OmegaGlyphDef, modifier: Modifier, danger: Boolean = false, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    val shape = RoundedCornerShape(OmegaRadius.Small)
    Row(
        modifier.height(52.dp).clip(shape).background(if (danger) s.bad.copy(alpha = 0.14f) else s.glass)
            .border(0.8.dp, if (danger) s.bad.copy(alpha = 0.5f) else s.edge, shape).pressable(onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        OmegaGlyph(glyph, null, tint = if (danger) s.bad else s.ink, size = 18.dp)
        Spacer(Modifier.width(8.dp))
        Text(text, style = OmegaType.Row, color = if (danger) s.bad else s.ink)
    }
}

/** 模型不可用 banner with the 去配置 CTA (mockup 01). */
@Composable
fun OmegaModelBanner(onConfigure: () -> Unit, modifier: Modifier = Modifier) {
    val s = LocalOmegaSkin.current
    val shape = RoundedCornerShape(OmegaRadius.Card)
    Row(
        modifier.fillMaxWidth().clip(shape).background(s.warn.copy(alpha = 0.10f)).border(1.dp, s.warn.copy(alpha = 0.45f), shape)
            .padding(horizontal = 14.dp, vertical = 12.dp).testTag("omega_model_banner"),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(s.warn.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            OmegaGlyph(OmegaIcons.alert, null, tint = s.warn, size = 22.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text("模型不可用", style = OmegaType.Row, color = s.ink)
            Text("添加一个服务商或 API Key 即可开始", style = OmegaType.Caption, color = s.ink2)
        }
        Spacer(Modifier.width(8.dp))
        Text(
            "去配置", style = OmegaType.Body.copy(fontWeight = FontWeight.Bold), color = Color(0xFF1A1206),
            modifier = Modifier.clip(RoundedCornerShape(50)).background(s.warn).pressable(onClick = onConfigure).padding(horizontal = 16.dp, vertical = 9.dp),
        )
    }
}


/**
 * [omegabot 1.0.4] A ModalBottomSheet is its own window: without this its
 * navigation bar keeps the light system scrim (a grey strip under a dark sheet).
 * Paint it the sheet colour and pick matching icons.
 */
@Composable
fun OmegaSheetSystemBars(color: Color, dark: Boolean) {
    val view = androidx.compose.ui.platform.LocalView.current
    androidx.compose.runtime.SideEffect {
        var p: Any? = view
        while (p != null && p !is androidx.compose.ui.window.DialogWindowProvider) p = (p as? android.view.View)?.parent ?: (p as? android.view.ViewParent)?.parent
        val w = (p as? androidx.compose.ui.window.DialogWindowProvider)?.window ?: return@SideEffect
        runCatching {
            if (android.os.Build.VERSION.SDK_INT >= 29) w.isNavigationBarContrastEnforced = false
            @Suppress("DEPRECATION")
            w.navigationBarColor = color.toArgb()
            androidx.core.view.WindowCompat.getInsetsController(w, view).isAppearanceLightNavigationBars = !dark
        }
    }
}
