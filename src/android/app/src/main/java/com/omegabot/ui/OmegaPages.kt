package com.omegabot.ui

import android.content.Context
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.omegabot.core.OmegaActivity
import com.omegabot.core.OmegaControl
import com.omegabot.core.OmegaPlanner
import com.omegabot.core.OmegaRouter
import com.omegabot.core.OmegaState
import com.omegabot.core.PlanState
import com.omegabot.core.StepStatus
import com.omegabot.ui.icons.Lx
import com.openminis.app.MinisApp
import com.openminis.app.ui.navigation.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

// ═════════════════════════ 活动 ═════════════════════════

private fun sourceIcon(src: OmegaActivity.Source) = when (src) {
    OmegaActivity.Source.AGENT -> Lx.MousePointerClick to HqTint.Blue
    OmegaActivity.Source.PLAN -> Lx.ListTodo to HqTint.Teal
    OmegaActivity.Source.PROACTIVE -> Lx.Sparkles to HqTint.Amber
    OmegaActivity.Source.ROUTER -> Lx.Route to HqTint.Plum
    OmegaActivity.Source.HANDOFF -> Lx.Hand to HqTint.Rust
    OmegaActivity.Source.SYSTEM -> Lx.Info to HqTint.Gray
}

/** 活动: every action Omega took and why, newest first, filterable by source / failures. */
@Composable
fun OmegaActivityScreen(nav: NavController, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    LaunchedEffect(Unit) { OmegaActivity.init(ctx) }
    val events by OmegaActivity.events.collectAsState()
    var filter by rememberSaveable { mutableStateOf<String?>(null) }
    var failedOnly by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    val list = events.filter { (filter == null || it.source.name == filter) && (!failedOnly || !it.ok) }
    val day = remember { SimpleDateFormat("M月d日 EEEE", Locale.CHINA) }
    val hm = remember { SimpleDateFormat("HH:mm:ss", Locale.CHINA) }
    HqPage("活动", onBack, trailing = { if (events.isNotEmpty()) HqCircle(Lx.Trash, "清空活动") { confirm = true } }) {
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Hq.Gutter, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HqChip("全部", filter == null && !failedOnly) { filter = null; failedOnly = false }
                OmegaActivity.Source.entries.forEach { src ->
                    val n = events.count { it.source == src }
                    if (n > 0) HqChip(if (src == OmegaActivity.Source.AGENT) "操作手机" else src.label, filter == src.name, count = n) { filter = if (filter == src.name) null else src.name }
                }
                HqChip("只看失败", failedOnly, count = events.count { !it.ok }.takeIf { it > 0 }) { failedOnly = !failedOnly }
            }
        }
        item { HqStateLine(OmegaState.label(ctx).first, s.accent2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 4.dp)) }
        if (list.isEmpty()) item {
            OmegaEmptyState(
                title = if (events.isEmpty()) "还没有活动" else "没有符合筛选的活动",
                body = if (events.isEmpty()) "Omega 操作手机、执行计划、主动提醒、切换模型时，每一步和原因都会记在这里。" else "换个筛选条件看看。",
                action = null,
            )
        }
        var lastDay = ""
        list.groupBy { day.format(Date(it.at)) }.forEach { (d, evs) ->
            item(key = "d$d") { HqSection(d) }
            item(key = "g$d${evs.size}") {
                HqGroup {
                    evs.forEachIndexed { i, e ->
                        val (ic, tint) = sourceIcon(e.source)
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = e.sessionId != null || e.planId != null) {
                                when {
                                    e.sessionId != null -> nav.navigate(Routes.chat(e.sessionId))
                                    e.planId != null -> nav.navigate(OmegaRoutes.plan(id = e.planId))
                                }
                            }.padding(horizontal = Hq.Gutter, vertical = 10.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            HqIconTile(ic, if (e.ok) tint else s.bad, size = 28.dp)
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(e.title, style = HqType.Row.copy(fontSize = HqType.Body.fontSize), color = if (e.ok) s.ink else s.bad, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (e.why.isNotBlank()) Text("原因：${e.why}", style = HqType.Sub, color = s.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (e.display != null && e.display > 0) Text("虚拟屏 ${e.display}", style = HqType.Caption, color = s.ink2)
                            }
                            Spacer(Modifier.width(8.dp))
                            Text(hm.format(Date(e.at)), style = HqType.Caption, color = s.ink2)
                        }
                        if (i < evs.lastIndex) HqDivider(Hq.Gutter + 40.dp)
                    }
                }
            }
        }
    }
    if (confirm) HqConfirm("清空活动记录？", "只清空这份时间线，不影响会话和计划。", "清空", onDismiss = { confirm = false }) {
        confirm = false
        val backup = events
        OmegaActivity.clear()
        OmegaToast.undo("已清空活动记录", undo = { OmegaActivity.restore(backup) }, commit = {})
    }
}

// ═════════════════════════ 实时任务 ═════════════════════════

/** Token totals for a set of sessions (real usage rows). */
private suspend fun tokensFor(ctx: Context, sessionIds: Set<String>, since: Long): Pair<Long, String?> {
    if (sessionIds.isEmpty()) return 0L to null
    val dao = (ctx.applicationContext as? MinisApp)?.chatRepositoryOrNull?.dao ?: return 0L to null
    val rows = runCatching { dao.usageRowsSince(since) }.getOrDefault(emptyList()).filter { it.sessionId in sessionIds }
    var total = 0L
    rows.forEach { r -> (com.openminis.app.usage.StoredUsageJson.parse(r.tokenUsage) as? com.openminis.app.usage.StoredUsageParse.Valid)?.let { total += it.usage.total } }
    val model = rows.maxByOrNull { it.createdAt }?.let { it.modelDisplayName ?: it.modelId }
    return total to model
}

private fun elapsed(ms: Long): String {
    val sec = (ms / 1000).coerceAtLeast(0)
    return if (sec < 3600) "%d:%02d".format(sec / 60, sec % 60) else "%d:%02d:%02d".format(sec / 3600, sec / 60 % 60, sec % 60)
}

/**
 * Live task view: the current step in Chinese, the plan checklist, the virtual-display
 * thumbnail refreshed after each action with the last tap highlighted, elapsed time,
 * model and tokens. Always one explicit state (等待你确认 / 等待网络 / 已暂停 …).
 */
@Composable
fun OmegaLiveScreen(nav: NavController, planId: String?, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val plans by OmegaPlanner.plans.collectAsState()
    val stopped by OmegaControl.stopped.collectAsState()
    val last by OmegaActivity.lastAction.collectAsState()
    val events by OmegaActivity.events.collectAsState()
    val plan = planId?.takeIf { it.isNotBlank() }?.let { id -> plans.firstOrNull { it.id == id } } ?: plans.firstOrNull { it.state == PlanState.RUNNING }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) { while (true) { delay(1000); now = System.currentTimeMillis() } }
    val app = ctx.applicationContext as? MinisApp
    val screens = app?.vdManager?.screens?.value.orEmpty()
    var confirmStop by remember { mutableStateOf(false) }

    if (plan == null) {
        HqPage("实时任务", onBack) {
            item { OmegaEmptyState(title = "没有进行中的计划", body = "开始一个计划后，这里会实时显示当前步骤、虚拟屏画面和用量。", action = "新计划", onAction = { nav.navigate(OmegaRoutes.plan()) }) }
            if (screens.isNotEmpty()) {
                item { HqSection("虚拟屏") }
                items(screens, key = { it.displayId }) { sc ->
                    val f by sc.frames.collectAsState()
                    Row(Modifier.padding(horizontal = Hq.Gutter, vertical = 4.dp).fillMaxWidth().clip(Hq.CardShape).background(hqFill(s)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        val bmp = f
                        if (bmp != null) Image(bmp.asImageBitmap(), null, Modifier.width(54.dp).aspectRatio(sc.width.toFloat() / sc.height.coerceAtLeast(1)).clip(RoundedCornerShape(8.dp)))
                        Spacer(Modifier.width(12.dp))
                        Text("屏 ${sc.ordinal} · ${sc.taskName}", style = HqType.Row, color = s.ink)
                    }
                }
            }
        }
        return
    }
    val cur = plan.steps.firstOrNull { it.status == StepStatus.RUNNING } ?: plan.steps.firstOrNull { it.status == StepStatus.WAITING }
    val done = plan.steps.count { it.status == StepStatus.DONE || it.status == StepStatus.SKIPPED }
    val startedAt = events.filter { it.planId == plan.id && it.title.startsWith("开始：") }.minOfOrNull { it.at } ?: plan.createdAt
    val endedAt = if (plan.state == PlanState.RUNNING) now else (events.filter { it.planId == plan.id }.maxOfOrNull { it.at } ?: now)
    val online = remember(now / 5000) { OmegaState.online(ctx) }
    val (stateText, stateColor) = when {
        stopped -> "已暂停 · 你按了紧急停止" to s.bad
        cur?.status == StepStatus.WAITING -> "等待你确认：${cur.title}" to s.warn
        plan.state == PlanState.RUNNING && !online -> "等待网络" to s.warn
        plan.state == PlanState.RUNNING && cur != null -> "执行中" to s.accent2
        plan.state == PlanState.RUNNING -> "准备下一步" to s.accent2
        plan.state == PlanState.DONE -> "已完成" to s.ok
        plan.state == PlanState.FAILED -> "失败 · ${plan.note ?: "有步骤没有成功"}" to s.bad
        plan.state == PlanState.CANCELLED -> "已停止" to s.ink2
        else -> "草稿 · 还没开始" to s.ink2
    }
    val stepSessions = remember(plans, now / 5000) { plan.steps.mapNotNull { it.sessionId }.toSet() }
    val sessionsOfPlan by produceState(emptySet<String>(), now / 5000) {
        value = withContext(Dispatchers.IO) {
            runCatching { app?.chatRepositoryOrNull?.dao?.listSessions().orEmpty().filter { it.source == "omega_plan:${plan.id}" }.map { it.id }.toSet() }.getOrDefault(emptySet())
        }
    }
    val usage by produceState(0L to (null as String?), now / 5000, sessionsOfPlan) { value = withContext(Dispatchers.IO) { tokensFor(ctx, stepSessions + sessionsOfPlan, plan.createdAt - 60_000) } }
    val pv by com.omegabot.core.OmegaCost.version.collectAsState()
    val planCost by produceState<com.omegabot.core.OmegaCost.Sum?>(null, now / 5000, sessionsOfPlan, pv) {
        value = com.omegabot.core.OmegaCost.forSession(ctx, stepSessions + sessionsOfPlan, plan.createdAt - 60_000)
    }
    val screen = cur?.let { st -> screens.firstOrNull { it.ordinal == st.display } } ?: screens.firstOrNull()
    val frame = screen?.frames?.collectAsState()?.value

    HqPage(plan.goal.take(16), onBack, trailing = {
        if (plan.state == PlanState.RUNNING) HqCircle(Lx.Stop, "停止计划", tint = s.bad) { confirmStop = true }
    }) {
        item {
            Column(Modifier.padding(horizontal = Hq.Gutter, vertical = 4.dp).fillMaxWidth().clip(Hq.CardShape).background(hqFill(s)).padding(16.dp)) {
                HqStateLine(stateText, stateColor, pulse = plan.state == PlanState.RUNNING)
                Spacer(Modifier.height(8.dp))
                Text(cur?.title ?: plan.goal, style = HqType.Title, color = s.ink)
                if (!cur?.detail.isNullOrBlank()) Text(cur!!.detail, style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(top = 2.dp))
                Spacer(Modifier.height(12.dp))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    LiveStat("用时", elapsed(endedAt - startedAt))
                    LiveStat("进度", "$done/${plan.steps.size}")
                    LiveStat("用量", if (usage.first > 0) fmtTokens(usage.first) else "—")
                    LiveStat("花费", planCost?.takeIf { it.pricedCalls > 0 }?.label() ?: "—")
                }
                Spacer(Modifier.height(8.dp))
                val pc = planCost
                val costNote = when {
                    pc == null || (pc.pricedCalls == 0 && pc.unpricedCalls == 0) -> "还没有调用"
                    pc.pricedCalls == 0 -> "这个模型没有价格（路由 › 高级 可填写）"
                    pc.unpricedCalls > 0 -> "${pc.unpricedCalls} 次调用没有价格，未计入"
                    else -> "按真实 token 数计算"
                }
                Text("模型：${usage.second ?: "尚未回复"} · 花费：$costNote", style = HqType.Caption, color = s.ink2)
            }
        }
        item { HqSection(if (screen != null) "虚拟屏 ${screen.ordinal} · 实时画面" else "虚拟屏") }
        item {
            if (screen == null || frame == null) {
                Text(if (screens.isEmpty()) "这一步还没有用到虚拟屏，或手机助手没有启动（设置 › 多屏）。" else "等待第一帧画面…", style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 6.dp))
            } else {
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    BoxWithConstraints(Modifier.widthIn(max = 240.dp).fillMaxWidth(0.62f).aspectRatio(screen.width.toFloat() / screen.height.coerceAtLeast(1)).clip(RoundedCornerShape(18.dp)).background(Color.Black)) {
                        Image(frame.asImageBitmap(), "虚拟屏画面", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                        val a = last
                        if (a != null && a.x != null && a.y != null && a.display == screen.displayId && now - a.at < 8_000) {
                            val sw = (a.screenW.takeIf { it > 0 } ?: screen.width).toFloat(); val sh = (a.screenH.takeIf { it > 0 } ?: screen.height).toFloat()
                            val px = maxWidth * (a.x / sw); val py = maxHeight * (a.y / sh)
                            Box(Modifier.offset(x = px - 14.dp, y = py - 14.dp).size(28.dp).clip(CircleShape).background(s.accent2.copy(alpha = 0.35f)))
                            Box(Modifier.offset(x = px - 5.dp, y = py - 5.dp).size(10.dp).clip(CircleShape).background(s.accent2))
                        }
                    }
                }
                last?.takeIf { now - it.at < 60_000 }?.let { Text("上一步：${it.label} · ${relTime(it.at, now)}", style = HqType.Caption, color = s.ink2, modifier = Modifier.fillMaxWidth().padding(top = 8.dp), textAlign = androidx.compose.ui.text.style.TextAlign.Center) }
            }
        }
        item { HqSection("计划清单") }
        item {
            HqGroup {
                plan.steps.forEachIndexed { i, st ->
                    Row(Modifier.fillMaxWidth().clickable(enabled = st.sessionId != null) { st.sessionId?.let { nav.navigate(Routes.chat(it)) } }.padding(horizontal = Hq.Gutter, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        StatusDot(st.status)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text(st.title, style = HqType.Row, color = if (st.status == StepStatus.DONE) s.ink2 else s.ink)
                            st.result?.takeIf { it.isNotBlank() && st.status != StepStatus.RUNNING }?.let { Text(it.take(80), style = HqType.Sub, color = s.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                        }
                        Text(stepStatusLabel(st.status), style = HqType.Caption, color = when (st.status) { StepStatus.WAITING -> s.warn; StepStatus.FAILED -> s.bad; StepStatus.RUNNING -> s.accent2; else -> s.ink2 })
                    }
                    if (st.status == StepStatus.WAITING) {
                        Row(Modifier.padding(start = 40.dp, end = Hq.Gutter, bottom = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            HqButton("允许这一步") { haptics.confirm(); OmegaPlanner.approve(ctx, plan.id, st.id) }
                        }
                    }
                    if (i < plan.steps.lastIndex) HqDivider(Hq.Gutter + 21.dp)
                }
            }
        }
        if (plan.diff != null) item { Text(plan.diff, style = HqType.Mono.copy(color = s.ink2), modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 10.dp)) }
        if (plan.state == PlanState.FAILED) item {
            Box(Modifier.padding(Hq.Gutter)) { HqButton("重试失败的步骤", Modifier.fillMaxWidth(), icon = Lx.Refresh) { retryPlan(ctx, plan) } }
        }
    }
    if (confirmStop) HqConfirm("停止这个计划？", "正在进行的步骤会被中止，已完成的步骤保留。", "停止", onDismiss = { confirmStop = false }) {
        confirmStop = false; OmegaPlanner.cancel(ctx, plan.id); OmegaToast.show("已停止「${plan.goal.take(12)}」", OmegaToastData.Tone.WARN)
    }
}

@Composable
private fun LiveStat(label: String, value: String) {
    val s = LocalOmegaSkin.current
    Column(Modifier.clip(RoundedCornerShape(14.dp)).background(hqFill2(s)).padding(horizontal = 12.dp, vertical = 8.dp)) {
        Text(value, style = HqType.Row.copy(fontWeight = FontWeight.SemiBold), color = s.ink)
        Text(label, style = HqType.Caption, color = s.ink2)
    }
}

// ═════════════════════════ 路由 ═════════════════════════

/**
 * 路由: rules per task type, the editable fallback order with health and latency,
 * recent failures, and a request → rule → model flow view of the latest decisions.
 */
@Composable
fun OmegaRouterScreen(nav: NavController, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    LaunchedEffect(Unit) { OmegaRouter.init(ctx); withContext(Dispatchers.IO) { OmegaRouter.ensureAutoGroup(ctx) } }
    val decisions by OmegaRouter.decisions.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    val members = remember(tick) { OmegaRouter.members(ctx) }
    val all = remember(tick) { OmegaRouter.allTextEntries(ctx) }
    var ruleFor by remember { mutableStateOf<OmegaRouter.TaskType?>(null) }
    var priceFor by remember { mutableStateOf<Pair<String, String>?>(null) }
    LaunchedEffect(Unit) { com.omegabot.core.OmegaCost.init(ctx) }
    val hm = remember { SimpleDateFormat("HH:mm", Locale.CHINA) }
    val latencyByModel = decisions.filter { it.latencyMs != null }.groupBy { it.fellBackTo ?: it.model }.mapValues { (_, v) -> v.mapNotNull { it.latencyMs }.average().toLong() }
    val failures = decisions.filter { it.fellBackTo != null }.take(6)
    HqPage("路由", onBack) {
        item {
            Text("选「自动」后，每条消息先判断是什么任务，再按下面的规则挑模型；模型出错或被限流时，按回退顺序换下一个。",
                style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 6.dp))
        }
        // Flow view of the latest decision.
        decisions.firstOrNull()?.let { d ->
            item { HqSection("最近一次") }
            item {
                Column(Modifier.padding(horizontal = Hq.Gutter).fillMaxWidth().clip(Hq.CardShape).background(hqFill(s)).padding(14.dp)) {
                    FlowStep(Lx.MessageCircle, "请求", "「${d.userText.take(40)}」")
                    FlowArrow()
                    FlowStep(Lx.Filter, "规则", "${d.type.label}：${d.reason}")
                    FlowArrow()
                    FlowStep(Lx.Bot, "模型", (d.fellBackTo ?: d.model) + (if (d.fellBackTo != null) "（${d.model} 出错后回退）" else "") + (d.latencyMs?.let { " · ${it} ms" } ?: ""))
                }
            }
        }
        item { HqSection("规则") }
        item {
            HqGroup {
                OmegaRouter.TaskType.entries.forEachIndexed { i, t ->
                    val pinned = OmegaRouter.ruleEntry(ctx, t)?.let { id -> all.firstOrNull { it.id == id }?.model?.displayName }
                    HqRow(t.label, t.hint, icon = when (t) {
                        OmegaRouter.TaskType.VISION -> Lx.ScanEye; OmegaRouter.TaskType.LONG -> Lx.Article
                        OmegaRouter.TaskType.STRONG -> Lx.Code; OmegaRouter.TaskType.QUICK -> Lx.Zap; OmegaRouter.TaskType.CHAT -> Lx.MessageCircle
                    }, tint = HqTint.Blue, value = pinned ?: "自动", divider = i < OmegaRouter.TaskType.entries.lastIndex) { ruleFor = t; tick++ }
                }
            }
        }
        item { HqSection("回退顺序（从上到下）") }
        if (members.isEmpty()) item { OmegaEmptyState("还没有可用的模型", "先在 服务商 里添加一个，自动路由才能挑选。", "去添加", onAction = { nav.navigate(Routes.PROVIDER_LIST) }) }
        else item {
            HqGroup {
                members.forEachIndexed { i, e ->
                    val ok = OmegaRouter.healthy(e)
                    Row(Modifier.fillMaxWidth().padding(start = Hq.Gutter, end = 6.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}", style = HqType.Mono, color = s.ink2, modifier = Modifier.width(22.dp))
                        Column(Modifier.weight(1f)) {
                            Text(e.model.displayName, style = HqType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val bits = listOfNotNull(
                                if (ok) "可用" else "冷却中/不可用",
                                latencyByModel[e.model.displayName]?.let { "平均 ${it} ms" },
                                e.model.contextWindow?.let { "${it / 1000}k" },
                                if (OmegaRouter.vision(e)) "看图" else null,
                            )
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                LiveDot(if (ok) s.ok else s.bad, pulse = false, size = 6.dp); Spacer(Modifier.width(5.dp))
                                Text(bits.joinToString(" · "), style = HqType.Sub, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                        HqCircle(Lx.KeyboardArrowUp, "上移", size = 34.dp) { OmegaRouter.move(ctx, e.id, -1); tick++ }
                        Spacer(Modifier.width(4.dp))
                        HqCircle(Lx.KeyboardArrowDown, "下移", size = 34.dp) { OmegaRouter.move(ctx, e.id, 1); tick++ }
                        Spacer(Modifier.width(4.dp))
                        HqCircle(Lx.Close, "移出自动路由", size = 34.dp) {
                            OmegaRouter.setIncluded(ctx, e.id, false); tick++
                            OmegaToast.undo("已移出「${e.model.displayName}」", undo = { OmegaRouter.setIncluded(ctx, e.id, true); tick++ }, commit = {})
                        }
                    }
                    if (i < members.lastIndex) HqDivider(Hq.Gutter + 22.dp)
                }
            }
        }
        val excluded = all.filter { a -> members.none { it.id == a.id } }
        if (excluded.isNotEmpty()) {
            item { HqSection("未加入自动路由") }
            item {
                HqGroup {
                    excluded.forEachIndexed { i, e ->
                        HqRow(e.model.displayName, null, value = "加入", divider = i < excluded.lastIndex) { OmegaRouter.setIncluded(ctx, e.id, true); tick++ }
                    }
                }
            }
        }
        item { HqSection("最近失败") }
        item {
            if (failures.isEmpty()) Text("最近没有模型出错。", style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp))
            else HqGroup {
                failures.forEachIndexed { i, d -> HqRow("${d.model} → ${d.fellBackTo}", "「${d.userText.take(24)}」", icon = Lx.TriangleAlert, tint = HqTint.Rust, value = hm.format(Date(d.at)), chevron = false, divider = i < failures.lastIndex) }
            }
        }
        item {
            HqAdvanced {
                HqGroup {
                    HqRow("质量相近时选更便宜的", "日常对话里，能力差不多的模型优先用便宜的", toggle = OmegaRouter.preferCheap(ctx), onToggle = { OmegaRouter.setPreferCheap(ctx, it); tick++ })
                    HqRow("长上下文阈值", "上下文超过这个长度就换上下文最大的模型", value = "${OmegaRouter.longThreshold(ctx) / 1000}k token", divider = false) {
                        val cur = OmegaRouter.longThreshold(ctx)
                        OmegaRouter.setLongThreshold(ctx, if (cur >= 128_000) 32_000 else cur * 2); tick++
                    }
                }
                HqSection("模型价格")
                Text("用来算真实花费：每条消息记下的 token 数 × 这里的单价。网关或服务商公开了价格就直接读；没有的，在这里按「每百万 token」填。没价格的模型不算钱，也不会当成免费。",
                    style = HqType.Caption, color = s.ink2, modifier = Modifier.padding(start = Hq.Page + 4.dp, end = Hq.Page, bottom = 8.dp))
                val pv by com.omegabot.core.OmegaCost.version.collectAsState()
                var fetching by remember { mutableStateOf(false) }
                val scope = rememberCoroutineScope()
                HqGroup {
                    HqRow("从网关读取价格", remember(pv) { com.omegabot.core.OmegaCost.lastFetchNote } ?: "读 magpie 等服务商 /v1/models 里的价格字段",
                        icon = Lx.Waypoints, tint = HqTint.Blue, value = if (fetching) "读取中…" else null, divider = all.isNotEmpty()) {
                        if (!fetching) { fetching = true; scope.launch { val n = com.omegabot.core.OmegaCost.refresh(ctx); fetching = false
                            OmegaToast.show(if (n > 0) "读到 $n 个模型的价格" else "服务商没有返回价格，可以手动填写", if (n > 0) OmegaToastData.Tone.OK else OmegaToastData.Tone.NEUTRAL) } }
                    }
                    all.forEachIndexed { i, e ->
                        val pr = remember(pv, e.id) { com.omegabot.core.OmegaCost.priceFor(ctx, e.model.id) }
                        HqRow(e.model.displayName, pr?.let { "来源：${it.source}" }, value = pr?.let { "${it.cur.sign}${com.omegabot.core.OmegaCost.fmt(it.input)} / ${it.cur.sign}${com.omegabot.core.OmegaCost.fmt(it.output)}" } ?: "未设置",
                            divider = i < all.lastIndex) { priceFor = e.model.id to e.model.displayName }
                    }
                }
            }
        }
    }
    priceFor?.let { (id, name) -> OmegaPriceSheet(id, name) { priceFor = null } }
    ruleFor?.let { t ->
        HqSheet(onDismiss = { ruleFor = null }, title = t.label) {
            Text(t.hint, style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page, vertical = 4.dp))
            LazyColumn(Modifier.heightIn(max = 480.dp)) {
                item {
                    HqGroup {
                        HqRow("自动", "按上面的说明挑选", trailing = { if (OmegaRouter.ruleEntry(ctx, t) == null) Icon(Lx.Check, null, tint = s.accent2) }) { OmegaRouter.setRuleEntry(ctx, t, null); ruleFor = null; tick++ }
                        members.forEachIndexed { i, e ->
                            HqRow(e.model.displayName, null, divider = i < members.lastIndex, trailing = { if (OmegaRouter.ruleEntry(ctx, t) == e.id) Icon(Lx.Check, null, tint = s.accent2) }) {
                                OmegaRouter.setRuleEntry(ctx, t, e.id); ruleFor = null; tick++
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun FlowStep(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, text: String) {
    val s = LocalOmegaSkin.current
    Row(verticalAlignment = Alignment.CenterVertically) {
        HqIconTile(icon, HqTint.Blue, size = 28.dp)
        Spacer(Modifier.width(10.dp))
        Column {
            Text(label, style = HqType.Caption.copy(fontWeight = FontWeight.Medium), color = s.ink2)
            Text(text, style = HqType.Sub, color = s.ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

@Composable
private fun FlowArrow() {
    val s = LocalOmegaSkin.current
    Box(Modifier.padding(start = 13.dp, top = 2.dp, bottom = 2.dp).width(2.dp).height(14.dp).background(s.edge))
}

// ═════════════════════════ 底栏样式 ═════════════════════════

/** 设置 › 外观 › 底栏样式: five tappable live previews, applied instantly. */
@Composable
fun OmegaBarStyleScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val cur by OmegaBarPrefs.style.collectAsState()
    LaunchedEffect(Unit) { OmegaBarPrefs.load(ctx) }
    var previewTab by remember { mutableIntStateOf(0) }
    HqPage("底栏样式", onBack) {
        item { Text("点一下就换，立刻生效。每种都跟随当前皮肤，系统开了「减少动态」时动画会变成直接切换。", style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 6.dp)) }
        OmegaBarStyle.entries.forEach { st ->
            item(key = st.name) {
                val sel = st == cur
                Column(
                    Modifier.padding(horizontal = Hq.Gutter, vertical = 6.dp).fillMaxWidth().clip(Hq.CardShape)
                        .background(if (sel) s.accent.copy(alpha = 0.16f) else hqFill(s)).clickable { haptics.confirm(); OmegaBarPrefs.set(ctx, st) }.padding(vertical = 14.dp),
                ) {
                    Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(st.label + if (st == OmegaBarPrefs.DEFAULT) "（默认）" else "", style = HqType.Row, color = s.ink)
                            Text(st.desc, style = HqType.Sub, color = s.ink2)
                        }
                        if (sel) Text("使用中", style = HqType.Caption.copy(fontWeight = FontWeight.Bold), color = s.accent2)
                    }
                    Spacer(Modifier.height(12.dp))
                    // Live, interactive preview of the real bar.
                    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(s.bg).padding(vertical = 14.dp)) {
                        OmegaBottomBar(st, omegaTabItems(sessionsBadge = 0), previewTab, { previewTab = it; OmegaBarPrefs.set(ctx, st) }, onPlus = { OmegaBarPrefs.set(ctx, st) })
                    }
                }
            }
        }
    }
}

// ═════════════════════════ 用量 ═════════════════════════

/** Usage charts by day and by model, from the real per-message usage rows. */
@Composable
fun OmegaUsageScreen(nav: NavController, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    var range by rememberSaveable { mutableStateOf(com.openminis.app.usage.UsageRange.LAST_7_DAYS) }
    val report by produceState<com.openminis.app.usage.UsageReport?>(null, range) {
        value = null
        value = withContext(Dispatchers.IO) {
            runCatching {
                val dao = (ctx.applicationContext as MinisApp).chatRepositoryOrNull!!.dao
                com.openminis.app.usage.UsageReportLoader.load(dao, com.openminis.app.usage.UsageQuery(range, java.time.ZoneId.systemDefault(), System.currentTimeMillis(), groupBy = com.openminis.app.usage.UsageGroupBy.MODEL))
            }.getOrNull()
        }
    }
    val pv by com.omegabot.core.OmegaCost.version.collectAsState()
    val cost by produceState<com.omegabot.core.OmegaCost.Bucketed?>(null, range, pv) {
        val since = com.openminis.app.usage.UsageReportLoader.sinceMs(com.openminis.app.usage.UsageQuery(range, java.time.ZoneId.systemDefault(), System.currentTimeMillis()))
        value = com.omegabot.core.OmegaCost.compute(ctx, since, hourly = range == com.openminis.app.usage.UsageRange.TODAY)
    }
    HqPage("用量", onBack, trailing = { HqCircle(Lx.Settings, "详细统计") { nav.navigate(Routes.USAGE_STATS) } }) {
        item {
            Row(Modifier.padding(horizontal = Hq.Gutter, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf(com.openminis.app.usage.UsageRange.TODAY to "今天", com.openminis.app.usage.UsageRange.LAST_7_DAYS to "7 天", com.openminis.app.usage.UsageRange.LAST_30_DAYS to "30 天").forEach { (r, l) ->
                    HqChip(l, range == r) { range = r }
                }
            }
        }
        val r = report
        if (r == null) { item { HqSkeletonList(4) }; return@HqPage }
        if (r.totals.tokens.total == 0L) { item { OmegaEmptyState("这段时间没有用量", "和 Omega 对话或执行任务后，每天、每个模型用了多少 token 会显示在这里。", null) }; return@HqPage }
        item {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Hq.Gutter, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                LiveStat("合计", fmtTokens(r.totals.tokens.total))
                LiveStat("输入", fmtTokens(r.totals.tokens.inputInclCache))
                LiveStat("输出", fmtTokens(r.totals.tokens.output))
                LiveStat("花费", cost?.total?.takeIf { it.pricedCalls > 0 }?.label() ?: "—")
            }
        }
        item {
            val c = cost?.total
            val note = when {
                c == null -> "正在计算花费…"
                c.pricedCalls == 0 -> "还没有模型价格，所以不显示花费。去 路由 › 高级 › 模型价格 读取网关价格或自己填写。"
                c.unpricedCalls > 0 -> "花费按 token 数 × 单价计算；有 ${c.unpricedCalls} 次调用（${c.unpricedModels.take(3).joinToString("、")}${if (c.unpricedModels.size > 3) " 等" else ""}）没有价格，没算进去。"
                else -> "花费按每次调用的真实 token 数 × 单价计算。"
            }
            Text(note, style = HqType.Caption, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 4.dp)
                .then(if (c != null && (c.pricedCalls == 0 || c.unpricedCalls > 0)) Modifier.pressable { nav.navigate(OmegaRoutes.ROUTER) } else Modifier))
        }
        item { HqSection("按${if (range == com.openminis.app.usage.UsageRange.TODAY) "小时" else "天"}") }
        item {
            val series = r.series
            val max = (series.maxOfOrNull { it.tokens.total } ?: 1L).coerceAtLeast(1L)
            val bar = s.accent2
            Column(Modifier.padding(horizontal = Hq.Gutter).fillMaxWidth().clip(Hq.CardShape).background(hqFill(s)).padding(14.dp)) {
                Canvas(Modifier.fillMaxWidth().height(140.dp)) {
                    val n = series.size.coerceAtLeast(1)
                    val gap = 4.dp.toPx()
                    val w = (size.width - gap * (n - 1)) / n
                    series.forEachIndexed { i, b ->
                        val h = size.height * (b.tokens.total.toFloat() / max)
                        drawRoundRect(bar, topLeft = Offset(i * (w + gap), size.height - h), size = androidx.compose.ui.geometry.Size(w, h.coerceAtLeast(if (b.tokens.total > 0) 2f else 0f)),
                            cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 3, w / 3))
                    }
                }
                val fmt = SimpleDateFormat(if (range == com.openminis.app.usage.UsageRange.TODAY) "HH:00" else "M/d", Locale.CHINA)
                Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    series.firstOrNull()?.let { Text(fmt.format(Date(it.startMs)), style = HqType.Caption, color = s.ink2) }
                    Text("峰值 ${fmtTokens(max)}", style = HqType.Caption, color = s.ink2)
                    series.lastOrNull()?.let { Text(fmt.format(Date(it.startMs)), style = HqType.Caption, color = s.ink2) }
                }
            }
        }
        cost?.takeIf { it.total.pricedCalls > 0 }?.let { cb ->
            val cur = cb.total.byCur.maxByOrNull { it.value }?.key ?: com.omegabot.core.OmegaCost.Cur.USD
            item { HqSection("花费（${cur.label}）") }
            item {
                val pts = cb.perBucket.map { it.first to (it.second[cur] ?: 0.0) }
                val max = (pts.maxOfOrNull { it.second } ?: 0.0).coerceAtLeast(1e-9)
                val bar = s.ok
                Column(Modifier.padding(horizontal = Hq.Gutter).fillMaxWidth().clip(Hq.CardShape).background(hqFill(s)).padding(14.dp)) {
                    Canvas(Modifier.fillMaxWidth().height(110.dp)) {
                        val n = pts.size.coerceAtLeast(1)
                        val gap = 4.dp.toPx()
                        val w = ((size.width - gap * (n - 1)) / n).coerceAtMost(28.dp.toPx())
                        pts.forEachIndexed { i, (_, v) ->
                            val h = size.height * (v / max).toFloat()
                            drawRoundRect(bar, topLeft = Offset(i * (w + gap), size.height - h), size = androidx.compose.ui.geometry.Size(w, h.coerceAtLeast(if (v > 0) 2f else 0f)),
                                cornerRadius = androidx.compose.ui.geometry.CornerRadius(w / 3, w / 3))
                        }
                    }
                    val fmt = SimpleDateFormat(if (range == com.openminis.app.usage.UsageRange.TODAY) "HH:00" else "M/d", Locale.CHINA)
                    Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        pts.firstOrNull()?.let { Text(fmt.format(Date(it.first)), style = HqType.Caption, color = s.ink2) }
                        Text("最高 ${cur.sign}${com.omegabot.core.OmegaCost.fmt(max)}", style = HqType.Caption, color = s.ink2)
                        pts.lastOrNull()?.let { Text(fmt.format(Date(it.first)), style = HqType.Caption, color = s.ink2) }
                    }
                }
            }
        }
        item { HqSection("按模型") }
        item {
            val groups = r.groups.sortedByDescending { it.tokens.total }.take(10)
            val total = r.totals.tokens.total.coerceAtLeast(1L)
            HqGroup {
                groups.forEachIndexed { i, g ->
                    Column(Modifier.padding(horizontal = Hq.Gutter, vertical = 10.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(g.label ?: g.key.ifBlank { "未知模型" }, style = HqType.Row, color = s.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val gc = cost?.perModel?.let { pm -> (g.rawIds.ifEmpty { listOf(g.key) }).mapNotNull { pm[it] } }
                            val money = gc?.flatMap { it.byCur.entries }?.groupBy({ it.key }, { it.value })?.mapValues { it.value.sum() }
                            val moneyLabel = money?.takeIf { it.isNotEmpty() }?.entries?.joinToString(" + ") { (c, v) -> c.sign + com.omegabot.core.OmegaCost.fmt(v) }
                            Text(fmtTokens(g.tokens.total) + (moneyLabel?.let { " · $it" } ?: ""), style = HqType.Sub, color = s.ink2)
                        }
                        Spacer(Modifier.height(6.dp))
                        Box(Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp)).background(s.ink2.copy(alpha = 0.15f))) {
                            Box(Modifier.fillMaxWidth(g.tokens.total.toFloat() / total).fillMaxHeight().clip(RoundedCornerShape(3.dp)).background(s.accent2))
                        }
                    }
                    if (i < groups.lastIndex) HqDivider()
                }
            }
        }
    }
}

// ═════════════════════════ 记忆（主题卡片） ═════════════════════════

/** Memory as topic cards: GLOBAL.md split at its headings, plus the recent daily logs. */
@Composable
fun OmegaMemoryTopicsScreen(nav: NavController, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val data by produceState<Pair<List<Pair<String, String>>, List<com.openminis.app.data.repository.MemoryRepository.MemoryFileInfo>>?>(null) {
        value = withContext(Dispatchers.IO) {
            val repo = (ctx.applicationContext as? MinisApp)?.let { a -> runCatching { a.memoryRepository }.getOrNull() }
            val md = runCatching { repo?.loadGlobalMd().orEmpty() }.getOrDefault("")
            val topics = mutableListOf<Pair<String, String>>()
            var title = "总览"; val body = StringBuilder()
            md.lines().forEach { line ->
                val h = Regex("^#{1,3}\\s+(.+)").find(line)
                if (h != null) {
                    if (body.isNotBlank()) topics += title to body.toString().trim()
                    title = h.groupValues[1].trim(); body.clear()
                } else body.appendLine(line)
            }
            if (body.isNotBlank()) topics += title to body.toString().trim()
            val daily = runCatching { repo?.listAllFiles().orEmpty().filter { !it.isGlobal }.take(7) }.getOrDefault(emptyList())
            topics to daily
        }
    }
    HqPage("记忆", onBack, trailing = { HqCircle(Lx.Edit, "管理记忆文件") { nav.navigate(Routes.MEMORY) } }) {
        val d = data
        if (d == null) { item { HqSkeletonList(4) }; return@HqPage }
        if (d.first.isEmpty() && d.second.isEmpty()) {
            item { OmegaEmptyState("还没有记忆", "对 Omega 说「记住……」，或在对话里它会自己记下重要的事。", "管理记忆文件", onAction = { nav.navigate(Routes.MEMORY) }) }
            return@HqPage
        }
        if (d.first.isNotEmpty()) item { HqSection("主题") }
        items(d.first, key = { "t" + it.first + it.second.length }) { (t, b) ->
            var open by remember { mutableStateOf(false) }
            Column(Modifier.padding(horizontal = Hq.Gutter, vertical = 4.dp).fillMaxWidth().clip(Hq.CardShape).background(hqFill(s)).clickable { open = !open }.padding(16.dp).animateContentSize()) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    HqIconTile(Lx.Brain, HqTint.Plum, size = 26.dp)
                    Spacer(Modifier.width(10.dp))
                    Text(t, style = HqType.Row.copy(fontWeight = FontWeight.SemiBold), color = s.ink, modifier = Modifier.weight(1f))
                    Text("${b.lines().count { it.isNotBlank() }} 条", style = HqType.Caption, color = s.ink2)
                }
                Spacer(Modifier.height(8.dp))
                Text(b, style = HqType.Sub, color = s.ink2, maxLines = if (open) 40 else 3, overflow = TextOverflow.Ellipsis)
            }
        }
        if (d.second.isNotEmpty()) {
            item { HqSection("最近每天的记录") }
            item {
                HqGroup {
                    d.second.forEachIndexed { i, f -> HqRow(f.name.removeSuffix(".md"), f.preview.ifBlank { null }, icon = Lx.Calendar, tint = HqTint.Slate, value = f.fileSize, divider = i < d.second.lastIndex) { nav.navigate(Routes.MEMORY) } }
                }
            }
        }
    }
}

// ═════════════════════════ 开源许可 ═════════════════════════

@Composable
fun OmegaLicensesScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val text by produceState("") { value = withContext(Dispatchers.IO) { runCatching { ctx.assets.open("THIRD_PARTY_LICENSES").bufferedReader().use { it.readText() } }.getOrDefault("") } }
    HqPage("开源许可", onBack) {
        item { Text("Omega 用到的第三方组件和它们的许可。", style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 6.dp)) }
        item {
            Text(text.ifBlank { "（许可文件缺失）" }, style = HqType.Mono.copy(color = s.ink), modifier = Modifier.padding(horizontal = Hq.Gutter).fillMaxWidth().clip(Hq.CardShape).background(hqFill(s)).padding(14.dp))
        }
    }
}


/** [omegabot 1.0.4] Per-model price, typed by the user (per million tokens). */
@Composable
fun OmegaPriceSheet(modelId: String, name: String, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val mine = remember { com.omegabot.core.OmegaCost.userPrices(ctx)[modelId] }
    val fetched = remember { com.omegabot.core.OmegaCost.priceFor(ctx, modelId)?.takeIf { mine == null } }
    var cur by remember { mutableStateOf(mine?.cur ?: com.omegabot.core.OmegaCost.Cur.CNY) }
    fun d(v: Double?) = v?.let { com.omegabot.core.OmegaCost.fmt(it) }.orEmpty()
    var inP by remember { mutableStateOf(d(mine?.input)) }
    var outP by remember { mutableStateOf(d(mine?.output)) }
    var crP by remember { mutableStateOf(d(mine?.cacheRead)) }
    HqSheet(onDismiss = onDismiss, title = name) {
        if (fetched != null) Text("现在用的是 ${fetched.source} 公开的价格（${fetched.cur.sign}${d(fetched.input)} 输入 / ${fetched.cur.sign}${d(fetched.output)} 输出，每百万 token）。在下面填写会覆盖它。",
            style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page, vertical = 4.dp))
        Row(Modifier.padding(horizontal = Hq.Page, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            com.omegabot.core.OmegaCost.Cur.entries.forEach { c -> HqChip(c.label, cur == c) { cur = c } }
        }
        HqField("输入，每百万 token", inP, { inP = it.filter { ch -> ch.isDigit() || ch == '.' } })
        HqField("输出，每百万 token", outP, { outP = it.filter { ch -> ch.isDigit() || ch == '.' } })
        HqField("缓存命中的输入（可不填，不填按输入价算）", crP, { crP = it.filter { ch -> ch.isDigit() || ch == '.' } })
        val inV = inP.toDoubleOrNull(); val outV = outP.toDoubleOrNull()
        Row(Modifier.fillMaxWidth().padding(horizontal = Hq.Page, vertical = 12.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            if (mine != null) HqButton("清除", Modifier.weight(1f), kind = HqButtonKind.DANGER) {
                com.omegabot.core.OmegaCost.setUserPrice(ctx, modelId, null)
                OmegaToast.undo("已清除「$name」的价格", undo = { com.omegabot.core.OmegaCost.setUserPrice(ctx, modelId, mine) }, commit = {})
                onDismiss()
            }
            HqButton("保存", Modifier.weight(1f), enabled = inV != null && outV != null) {
                com.omegabot.core.OmegaCost.setUserPrice(ctx, modelId, com.omegabot.core.OmegaCost.Price(inV!!, outV!!, crP.toDoubleOrNull(), null, cur, "你设置的"))
                OmegaToast.show("已保存", OmegaToastData.Tone.OK); onDismiss()
            }
        }
    }
}
