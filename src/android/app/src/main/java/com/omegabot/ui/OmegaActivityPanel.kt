package com.omegabot.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavHostController
import androidx.navigation.compose.currentBackStackEntryAsState
import com.omegabot.core.OmegaActivityFeed
import com.omegabot.core.OmegaPlanner
import com.omegabot.core.PlanState
import com.omegabot.core.StepStatus
import com.openminis.app.service.SessionActivityTracker
import com.openminis.app.ui.navigation.Routes
import kotlinx.coroutines.delay

/** Chinese label of a tool step ("执行命令"), with the model's own title when it has one. */
internal fun omegaStepLabel(tool: String, title: String?): String {
    val base = com.openminis.app.ui.chat.friendlyToolTitleFor(tool)
    val t = title?.trim().orEmpty()
    return when {
        t.isEmpty() -> base
        t.any { it.code in 0x4E00..0x9FFF } -> t
        else -> "$base · $t"
    }
}

private fun fmtDur(ms: Long): String {
    val s = (ms / 1000).coerceAtLeast(0)
    return if (s < 60) "${s} 秒" else "${s / 60} 分 ${s % 60} 秒"
}

/**
 * [omegabot 1.0.3] 正在做什么 — live activity panel over the home shell and
 * the chat screen. Collapsed it is a small floating capsule (what Omega is
 * doing now + elapsed time); tapped it expands into a card with the current
 * task, the current step, plan progress, the recent steps (Chinese labels,
 * outcome, duration) and 停止 / 打开会话. Hidden when nothing runs.
 */
@Composable
fun OmegaActivityPanelHost(nav: NavHostController) {
    val entry by nav.currentBackStackEntryAsState()
    val route = entry?.destination?.route
    // [omegabot 1.0.4] The 对话 tab has its own compact pill + the engine sheet.
    if (route != Routes.CHAT) return

    val processing by SessionActivityTracker.processingSessions.collectAsState()
    val thinking by SessionActivityTracker.isThinking.collectAsState()
    val toolRunning by SessionActivityTracker.isToolRunning.collectAsState()
    val toolName by SessionActivityTracker.currentToolName.collectAsState()
    val toolTitle by SessionActivityTracker.currentToolTitle.collectAsState()
    val sessionId by SessionActivityTracker.currentSessionId.collectAsState()
    val tasks by SessionActivityTracker.overlayTasks.collectAsState()
    val steps by OmegaActivityFeed.steps.collectAsState()
    val plans by OmegaPlanner.plans.collectAsState()
    val plan = plans.firstOrNull { it.state == PlanState.RUNNING }

    val demo by OmegaActivityFeed.demo.collectAsState()
    val active = processing.isNotEmpty() || toolRunning || thinking || plan != null || demo
    var expanded by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(demo) { if (demo) expanded = true }
    var startedAt by remember { mutableLongStateOf(0L) }
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(active) {
        if (active) {
            startedAt = steps.lastOrNull { it.state == OmegaActivityFeed.State.RUNNING }?.startedAt ?: System.currentTimeMillis()
            while (true) { now = System.currentTimeMillis(); delay(1000) }
        } else {
            expanded = false
        }
    }
    // In a chat, show only that chat's run.
    val chatId = entry?.arguments?.getString("sessionId")
    if (route == Routes.CHAT && chatId != null && processing.isNotEmpty() && chatId !in processing && plan == null) return

    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val runningStep = plan?.steps?.firstOrNull { it.status == StepStatus.RUNNING }
    val doing = when {
        toolRunning && toolName != null -> omegaStepLabel(toolName!!, toolTitle)
        thinking -> "思考中…"
        runningStep != null -> runningStep.title
        processing.isNotEmpty() -> "回复中…"
        plan != null -> "等待下一步"
        demo -> "执行命令 · python3 summarize.py"
        else -> "空闲"
    }
    val task = (if (demo) "整理明天的天气并写成简报" else null) ?: plan?.goal ?: tasks.lastOrNull { it.sessionId == sessionId || it.sessionId in processing }?.title?.takeIf { it.isNotBlank() } ?: "当前任务"

    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.TopCenter) {
        AnimatedVisibility(
            visible = active,
            enter = slideInVertically(tween(260)) { -it } + fadeIn(tween(200)),
            exit = slideOutVertically(tween(200)) { -it } + fadeOut(tween(160)),
            modifier = Modifier.statusBarsPadding().padding(top = 60.dp),
        ) {
            val shape = RoundedCornerShape(if (expanded) OmegaRadius.Card else OmegaRadius.Bar)
            Column(
                Modifier
                    .padding(horizontal = 16.dp)
                    .then(if (expanded) Modifier.fillMaxWidth() else Modifier.widthIn(max = 340.dp))
                    .shadow(10.dp, shape, clip = false)
                    .clip(shape)
                    .background(if (s.dark) s.surface2 else Color.White)
                    .border(0.8.dp, s.glassEdge, shape)
                    .animateContentSize()
                    .testTag("omega_activity_panel"),
            ) {
                Row(
                    Modifier.pressable { expanded = !expanded }.padding(start = 14.dp, end = 10.dp, top = 9.dp, bottom = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LiveDot(if (toolRunning) s.accent2 else s.accent, size = 8.dp)
                    Spacer(Modifier.width(9.dp))
                    Text("Omega 正在", style = OmegaType.Caption, color = s.ink2)
                    Spacer(Modifier.width(5.dp))
                    Text(doing, style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.ink,
                        maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = expanded))
                    Spacer(Modifier.width(8.dp))
                    Text(fmtDur(now - startedAt), style = OmegaType.Mono, color = s.ink2)
                    Icon(if (expanded) Icons.Outlined.KeyboardArrowUp else Icons.Outlined.KeyboardArrowDown, if (expanded) "收起" else "展开",
                        tint = s.ink2, modifier = Modifier.size(20.dp))
                }
                AnimatedVisibility(expanded, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 14.dp)) {
                        Text("当前任务", style = OmegaType.Section, color = s.ink2)
                        Text(task, style = OmegaType.Row, color = s.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        Spacer(Modifier.height(8.dp))
                        Text("当前步骤", style = OmegaType.Section, color = s.ink2)
                        Text(doing, style = OmegaType.Body, color = s.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                        if (plan != null && plan.steps.isNotEmpty()) {
                            val done = plan.steps.count { it.status == StepStatus.DONE || it.status == StepStatus.SKIPPED }
                            Spacer(Modifier.height(8.dp))
                            Text("进度 $done / ${plan.steps.size}", style = OmegaType.Caption, color = s.ink2)
                            Spacer(Modifier.height(4.dp))
                            LinearProgressIndicator(
                                progress = { done.toFloat() / plan.steps.size },
                                modifier = Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)),
                                color = s.accent, trackColor = s.glass,
                            )
                        }
                        val recent = steps.filter { route != Routes.CHAT || chatId == null || it.sessionId == null || it.sessionId == chatId }.takeLast(8).asReversed()
                        if (recent.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Text("最近步骤", style = OmegaType.Section, color = s.ink2)
                            Column(Modifier.heightIn(max = 220.dp).verticalScroll(rememberScrollState())) {
                                recent.forEach { st ->
                                    Row(Modifier.padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                                        val dot = when (st.state) {
                                            OmegaActivityFeed.State.RUNNING -> s.accent2
                                            OmegaActivityFeed.State.OK -> s.ok
                                            OmegaActivityFeed.State.FAILED -> s.bad
                                            OmegaActivityFeed.State.CANCELLED -> s.warn
                                        }
                                        LiveDot(dot, pulse = st.state == OmegaActivityFeed.State.RUNNING, size = 7.dp)
                                        Spacer(Modifier.width(10.dp))
                                        Text(omegaStepLabel(st.tool, st.title), style = OmegaType.Caption, color = s.ink,
                                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                        Spacer(Modifier.width(8.dp))
                                        Text(
                                            when (st.state) {
                                                OmegaActivityFeed.State.RUNNING -> "进行中"
                                                OmegaActivityFeed.State.OK -> fmtDur((st.endedAt ?: now) - st.startedAt)
                                                OmegaActivityFeed.State.FAILED -> "失败"
                                                OmegaActivityFeed.State.CANCELLED -> "已停止"
                                            },
                                            style = OmegaType.Mono, color = s.ink2,
                                        )
                                    }
                                }
                            }
                        }
                        Spacer(Modifier.height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Text(
                                "停止", style = OmegaType.Row.copy(fontWeight = FontWeight.Bold), color = s.bad,
                                modifier = Modifier.clip(RoundedCornerShape(OmegaRadius.Small)).background(s.bad.copy(alpha = 0.12f))
                                    .pressable {
                                        haptics.long()
                                        SessionActivityTracker.stopAllByUser()
                                        OmegaPlanner.cancelAll()
                                        OmegaActivityFeed.closeAll()
                                        OmegaToast.show("已停止", OmegaToastData.Tone.WARN)
                                    }.padding(horizontal = 18.dp, vertical = 8.dp),
                            )
                            val sid = sessionId
                            if (sid != null && route != Routes.CHAT) {
                                Text(
                                    "打开会话", style = OmegaType.Row, color = s.ink,
                                    modifier = Modifier.clip(RoundedCornerShape(OmegaRadius.Small)).background(s.glass)
                                        .pressable { expanded = false; nav.navigate(Routes.chat(sid)) }.padding(horizontal = 18.dp, vertical = 8.dp),
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}
