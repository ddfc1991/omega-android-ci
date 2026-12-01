package com.omegabot.ui

import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.omegabot.core.OmegaPlanner
import com.omegabot.core.Plan
import com.omegabot.core.PlanState
import com.omegabot.core.StepStatus
import com.omegabot.ui.icons.Lx
import com.openminis.app.MinisApp
import com.openminis.app.data.db.ChatSessionEntity
import com.openminis.app.ui.navigation.Routes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

/** Sessions the user archived (kept, hidden from the list). */
object OmegaSessionArchive {
    private const val P = "omega_sessions"
    val ids = MutableStateFlow<Set<String>>(emptySet())
    @Volatile private var loaded = false
    fun load(ctx: Context) {
        if (loaded) return
        loaded = true
        ids.value = ctx.applicationContext.getSharedPreferences(P, Context.MODE_PRIVATE).getStringSet("archived", emptySet()).orEmpty()
    }
    fun set(ctx: Context, id: String, archived: Boolean) {
        val next = if (archived) ids.value + id else ids.value - id
        ids.value = next
        ctx.applicationContext.getSharedPreferences(P, Context.MODE_PRIVATE).edit().putStringSet("archived", next).apply()
    }
}

/**
 * Which list a session belongs to. Plan-step runs are tagged `omega_plan:<id>` by
 * ScheduledAgentRunner; 1.0.2 created them untagged with a 「计划·」 title, which is
 * why every step used to appear as its own top-level chat.
 */
internal fun planIdOf(se: ChatSessionEntity): String? = se.source?.takeIf { it.startsWith("omega_plan:") }?.removePrefix("omega_plan:")
internal fun isInternal(se: ChatSessionEntity): Boolean =
    se.source == "scheduled" || planIdOf(se) != null || (se.title?.startsWith("计划·") == true)

/** The bot that owns a session: its pebble colour is fixed per bot, never per title. */
internal fun botOf(se: ChatSessionEntity): String = when {
    planIdOf(se) != null || se.title?.startsWith("计划·") == true -> "计划"
    se.source == "scheduled" -> "定时"
    se.source == "omega_proactive" -> "主动"
    else -> "Omega"
}

private sealed class Row0 {
    abstract val key: String
    data class PlanCard(val plan: Plan) : Row0() { override val key = "p" + plan.id }
    data class Session(val se: ChatSessionEntity, val folded: List<ChatSessionEntity>) : Row0() { override val key = "s" + se.id }
    data class Header(val title: String) : Row0() { override val key = "h$title" }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
fun OmegaSessionsTab(nav: NavController) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val app = ctx.applicationContext as? MinisApp
    val repo = remember { app?.chatRepositoryOrNull }
    LaunchedEffect(Unit) { OmegaSessionArchive.load(ctx) }
    var refreshKey by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    val flow = remember(refreshKey) { repo?.dao?.observeSessionsSorted() ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
    val loaded by flow.collectAsState(initial = null as List<ChatSessionEntity>?)
    val plans by OmegaPlanner.plans.collectAsState()
    val hidden by OmegaPendingRemoval.ids.collectAsState()
    val archived by OmegaSessionArchive.ids.collectAsState()
    val processing by com.openminis.app.service.SessionActivityTracker.processingSessions.collectAsState()
    val unread by com.openminis.app.service.SessionUnreadStore.ids.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var showInternal by rememberSaveable { mutableStateOf(false) }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var confirmBatch by remember { mutableStateOf(false) }
    LaunchedEffect(refreshKey) { if (refreshing) { delay(450); refreshing = false } }
    val newChat = { nav.navigate(Routes.chat("__new__${java.util.UUID.randomUUID()}")) }

    val all = loaded
    val q = query.trim()
    val match: (String?) -> Boolean = { t -> q.isEmpty() || t?.contains(q, ignoreCase = true) == true }
    val visibleSessions = all.orEmpty().filter { se ->
        !se.isChild && se.id !in hidden && (se.id in archived) == showArchived &&
            (showInternal || !isInternal(se)) && planIdOf(se) == null && // plan steps live inside their plan card
            (match(se.title) || match(se.lastMessage))
    }
    val internalCount = all.orEmpty().count { !it.isChild && isInternal(it) && planIdOf(it) == null && it.title?.startsWith("计划·") != true }
    val visiblePlans = if (showArchived) emptyList() else plans.filter { p -> p.id !in hidden && p.state != PlanState.DRAFT && (match(p.goal) || p.steps.any { match(it.title) }) }
    val rows = remember(visibleSessions, visiblePlans, processing) { buildRows(visibleSessions, visiblePlans, processing) }

    fun deleteIds(ids: Collection<String>, label: String) {
        val list = ids.toList()
        OmegaPendingRemoval.hide(list)
        OmegaToast.undo(label, undo = { OmegaPendingRemoval.show(list) }, commit = {
            appScope.launch {
                list.forEach { id ->
                    if (plans.any { it.id == id }) OmegaPlanner.delete(ctx, id)
                    else if (repo != null) runCatching { com.openminis.app.data.session.SessionDeleter.deleteTree(ctx.applicationContext, repo, id, "omega-batch") }
                }
                OmegaPendingRemoval.show(list)
            }
        })
    }

    Column(Modifier.fillMaxSize()) {
        if (selecting) {
            HqTopBar(
                "已选 ${selected.size} 项", onBack = null,
                leading = { HqCircle(Lx.Close, "退出选择") { selecting = false; selected = emptySet() } },
                trailing = {
                    HqCircle(Lx.Archive, "归档") {
                        val ids = selected; ids.forEach { OmegaSessionArchive.set(ctx, it, !showArchived) }
                        OmegaToast.undo(if (showArchived) "已取消归档 ${ids.size} 项" else "已归档 ${ids.size} 项", undo = { ids.forEach { OmegaSessionArchive.set(ctx, it, showArchived) } }, commit = {})
                        selecting = false; selected = emptySet()
                    }
                    HqCircle(Lx.Trash, "删除", tint = s.bad) { if (selected.isNotEmpty()) confirmBatch = true }
                },
            )
        } else {
            OmegaTabHeader("会话") {
                HqCircle(Lx.ListTodo, "批量选择") { haptics.long(); selecting = true }
                HqCircle(Lx.Plus, "新会话") { haptics.confirm(); newChat() }
            }
        }
        Box(Modifier.padding(horizontal = Hq.Gutter, vertical = 4.dp)) { HqSearchField(query, { query = it }, "搜索会话和计划") }
        Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Hq.Gutter, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            HqChip("全部", selected = !showInternal && !showArchived) { showInternal = false; showArchived = false }
            HqChip("内部运行", selected = showInternal, count = internalCount.takeIf { it > 0 }) { showInternal = !showInternal; if (showInternal) showArchived = false }
            HqChip("已归档", selected = showArchived, count = archived.size.takeIf { it > 0 }) { showArchived = !showArchived; if (showArchived) showInternal = false }
        }
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refreshing = true; refreshKey++ }, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 2.dp, bottom = omegaBarReserve())) {
                if (all == null) { item { HqSkeletonList(6) }; return@LazyColumn }
                if (rows.isEmpty()) {
                    item {
                        when {
                            q.isNotEmpty() -> OmegaEmptyState(title = "没有找到「$q」", body = "换个关键词，或清空搜索看全部会话。", action = "清空搜索", onAction = { query = "" })
                            showArchived -> OmegaEmptyState(title = "没有归档的会话", body = "在会话上向左滑可以归档，归档的会话保留在这里。", action = null)
                            else -> OmegaEmptyState(title = "还没有会话", body = "和 Omega 说第一句话，或给它一个计划，都会出现在这里。", action = "新会话", onAction = newChat)
                        }
                    }
                }
                items(rows, key = { it.key }) { r ->
                    when (r) {
                        is Row0.Header -> HqSection(r.title)
                        is Row0.PlanCard -> Box(Modifier.animateItem()) {
                            SwipeRow(
                                start = null,
                                end = SwipeAct("删除", Lx.Trash, s.bad) { deleteIds(listOf(r.plan.id), "已删除计划「${r.plan.goal.take(12)}」") },
                            ) {
                                PlanSessionCard(
                                    r.plan, selecting, r.plan.id in selected,
                                    onToggleSelect = { selected = if (r.plan.id in selected) selected - r.plan.id else selected + r.plan.id },
                                    onOpenStep = { sid -> nav.navigate(Routes.chat(sid)) },
                                    onOpenPlan = { nav.navigate(if (r.plan.state == PlanState.RUNNING) OmegaRoutes.live(r.plan.id) else OmegaRoutes.plan(id = r.plan.id)) },
                                    onLongPress = { haptics.long(); selecting = true; selected = selected + r.plan.id },
                                )
                            }
                        }
                        is Row0.Session -> Box(Modifier.animateItem()) {
                            val se = r.se
                            val title = se.title?.takeIf { it.isNotBlank() } ?: "新会话"
                            val pinned = se.pinnedAt != null
                            SwipeRow(
                                start = SwipeAct(if (pinned) "取消置顶" else "置顶", Lx.Pin, s.accent2) {
                                    appScope.launch(kotlinx.coroutines.Dispatchers.IO) { repo?.dao?.updatePinnedAt(se.id, if (pinned) null else System.currentTimeMillis()) }
                                    OmegaToast.show(if (pinned) "已取消置顶" else "已置顶", OmegaToastData.Tone.OK)
                                },
                                end = SwipeAct(if (showArchived) "取消归档" else "归档", Lx.Archive, s.warn) {
                                    val ids = listOf(se.id) + r.folded.map { it.id }
                                    ids.forEach { OmegaSessionArchive.set(ctx, it, !showArchived) }
                                    OmegaToast.undo(if (showArchived) "已取消归档「${title.take(12)}」" else "已归档「${title.take(12)}」", undo = { ids.forEach { OmegaSessionArchive.set(ctx, it, showArchived) } }, commit = {})
                                },
                            ) {
                                SessionRow(
                                    se, title, r.folded, live = se.id in processing, unread = se.id in unread,
                                    selecting = selecting, isSelected = se.id in selected,
                                    onClick = {
                                        if (selecting) selected = if (se.id in selected) selected - se.id else selected + se.id
                                        else nav.navigate(Routes.chat(se.id))
                                    },
                                    onLongPress = { haptics.long(); selecting = true; selected = selected + se.id },
                                    onOpen = { id -> nav.navigate(Routes.chat(id)) },
                                )
                            }
                        }
                    }
                }
                if (!selecting && showInternal && internalCount > 0) item {
                    Box(Modifier.padding(horizontal = Hq.Gutter, vertical = 12.dp)) {
                        HqButton("清理全部内部运行（$internalCount）", Modifier.fillMaxWidth(), kind = HqButtonKind.DANGER, icon = Lx.DeleteSweep) {
                            selected = all.orEmpty().filter { !it.isChild && isInternal(it) && planIdOf(it) == null }.map { it.id }.toSet()
                            confirmBatch = true
                        }
                    }
                }
            }
        }
    }
    if (confirmBatch) HqConfirm("删除 ${selected.size} 项？", "会话的消息会被删除，记忆和文件不受影响。删除后 5 秒内可以撤销。", "删除", onDismiss = { confirmBatch = false }) {
        confirmBatch = false
        deleteIds(selected, "已删除 ${selected.size} 项")
        selecting = false; selected = emptySet()
    }
}

/** 进行中 (running plans + chats working now) · 今天 · 更早; repeats of the same title fold into one row. */
private fun buildRows(sessions: List<ChatSessionEntity>, plans: List<Plan>, processing: Set<String>): List<Row0> {
    val startOfDay = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0); set(Calendar.SECOND, 0); set(Calendar.MILLISECOND, 0) }.timeInMillis
    data class E(val at: Long, val live: Boolean, val row: Row0)
    val entries = mutableListOf<E>()
    plans.forEach { p ->
        val at = maxOf(p.createdAt, p.steps.maxOfOrNull { 0L } ?: 0L)
        entries += E(at, p.state == PlanState.RUNNING, Row0.PlanCard(p))
    }
    // Fold consecutive sessions with the same title (e.g. one scheduled job firing every hour).
    val sorted = sessions.sortedWith(compareByDescending<ChatSessionEntity> { it.pinnedAt != null }.thenByDescending { it.updatedAt })
    var i = 0
    while (i < sorted.size) {
        val head = sorted[i]
        val same = mutableListOf<ChatSessionEntity>()
        var j = i + 1
        val t = head.title?.trim().orEmpty()
        while (j < sorted.size && t.isNotEmpty() && t != "新会话" && sorted[j].title?.trim() == t && sorted[j].pinnedAt == null && head.pinnedAt == null && sorted[j].id !in processing) { same += sorted[j]; j++ }
        entries += E(if (head.pinnedAt != null) Long.MAX_VALUE else head.updatedAt, head.id in processing, Row0.Session(head, same))
        i = j
    }
    val live = entries.filter { it.live }
    val rest = entries.filterNot { it.live }.sortedByDescending { it.at }
    val today = rest.filter { it.at >= startOfDay }
    val older = rest.filter { it.at < startOfDay }
    val out = mutableListOf<Row0>()
    if (live.isNotEmpty()) { out += Row0.Header("进行中"); out += live.map { it.row } }
    if (today.isNotEmpty()) { out += Row0.Header("今天"); out += today.map { it.row } }
    if (older.isNotEmpty()) { out += Row0.Header("更早"); out += older.map { it.row } }
    return out
}

private val dayFmt = SimpleDateFormat("M月d日", Locale.CHINA)
private val hmFmt = SimpleDateFormat("HH:mm", Locale.CHINA)
private fun whenLabel(at: Long): String {
    val startOfDay = Calendar.getInstance().apply { set(Calendar.HOUR_OF_DAY, 0); set(Calendar.MINUTE, 0) }.timeInMillis
    return if (at >= startOfDay) hmFmt.format(Date(at)) else dayFmt.format(Date(at))
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    se: ChatSessionEntity, title: String, folded: List<ChatSessionEntity>, live: Boolean, unread: Boolean,
    selecting: Boolean, isSelected: Boolean, onClick: () -> Unit, onLongPress: () -> Unit, onOpen: (String) -> Unit,
) {
    val s = LocalOmegaSkin.current
    var open by remember { mutableStateOf(false) }
    val bot = botOf(se)
    Column(
        Modifier.padding(horizontal = Hq.Gutter, vertical = 3.dp).fillMaxWidth().omegaShared("session-${se.id}")
            .clip(RoundedCornerShape(16.dp)).background(if (isSelected) s.accent.copy(alpha = 0.18f) else Color.Transparent).animateContentSize(),
    ) {
        Row(
            Modifier.fillMaxWidth().combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClick, onLongClick = onLongPress).padding(horizontal = 6.dp, vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) { SelectDot(isSelected); Spacer(Modifier.width(10.dp)) }
            PebbleFace(bot, size = 30.dp, state = if (live) PebbleState.WORKING else PebbleState.OFF, color = if (bot == "Omega") s.accent2 else null)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (se.pinnedAt != null) { Icon(Lx.Pin, "已置顶", tint = s.accent2, modifier = Modifier.size(13.dp)); Spacer(Modifier.width(4.dp)) }
                    Text(title, style = HqType.Row.copy(fontWeight = if (unread) FontWeight.SemiBold else FontWeight.Medium), color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (folded.isNotEmpty()) {
                        Spacer(Modifier.width(6.dp))
                        Text("×${folded.size + 1}", style = HqType.Caption.copy(fontWeight = FontWeight.Bold), color = s.ink2,
                            modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(hqFill2(s)).pressable { open = !open }.padding(horizontal = 6.dp, vertical = 1.dp))
                    }
                }
                val sub = if (live) "正在进行…" else se.lastMessage?.replace('\n', ' ')?.takeIf { it.isNotBlank() }
                if (sub != null) Text(sub, style = HqType.Sub, color = if (live) s.accent2 else s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Spacer(Modifier.width(8.dp))
            Column(horizontalAlignment = Alignment.End) {
                Text(whenLabel(se.updatedAt), style = HqType.Caption, color = s.ink2)
                if (unread) { Spacer(Modifier.height(4.dp)); Box(Modifier.size(8.dp).clip(CircleShape).background(s.accent2)) }
            }
        }
        AnimatedVisibility(open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.padding(start = 64.dp, end = 14.dp, bottom = 10.dp)) {
                folded.forEach { f ->
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).pressable { onOpen(f.id) }.padding(vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(f.lastMessage?.replace('\n', ' ')?.takeIf { it.isNotBlank() } ?: "（无内容）", style = HqType.Sub, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(whenLabel(f.updatedAt), style = HqType.Caption, color = s.ink2)
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectDot(on: Boolean) {
    val s = LocalOmegaSkin.current
    Box(Modifier.size(22.dp).clip(CircleShape).background(if (on) s.accent else hqFill2(s)), contentAlignment = Alignment.Center) {
        if (on) Icon(Lx.Check, null, tint = s.onAccent, modifier = Modifier.size(14.dp))
    }
}

/** One card per plan: 「… · 5/9 步」, tap to expand its steps; a step with a session opens it. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlanSessionCard(
    p: Plan, selecting: Boolean, isSelected: Boolean, onToggleSelect: () -> Unit,
    onOpenStep: (String) -> Unit, onOpenPlan: () -> Unit, onLongPress: () -> Unit,
) {
    val s = LocalOmegaSkin.current
    var open by rememberSaveable(p.id) { mutableStateOf(p.state == PlanState.RUNNING) }
    val done = p.steps.count { it.status == StepStatus.DONE || it.status == StepStatus.SKIPPED }
    val rot by animateFloatAsState(if (open) 90f else 0f, label = "pc")
    val stateColor = when (p.state) { PlanState.RUNNING -> s.accent2; PlanState.DONE -> s.ok; PlanState.FAILED -> s.bad; else -> s.ink2 }
    Column(
        Modifier.padding(horizontal = Hq.Gutter, vertical = 3.dp).fillMaxWidth().omegaShared("plan-${p.id}").clip(RoundedCornerShape(20.dp))
            .background(if (isSelected) s.accent.copy(alpha = 0.18f) else hqFill(s)).animateContentSize(),
    ) {
        Row(
            Modifier.fillMaxWidth().combinedClickable(interactionSource = remember { MutableInteractionSource() }, indication = null,
                onClick = { if (selecting) onToggleSelect() else open = !open }, onLongClick = onLongPress).padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) { SelectDot(isSelected); Spacer(Modifier.width(10.dp)) }
            PebbleFace("计划", size = 38.dp, state = if (p.state == PlanState.RUNNING) PebbleState.WORKING else PebbleState.OFF)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(p.goal, style = HqType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${planStateLabel(p.state)} · $done/${p.steps.size} 步", style = HqType.Sub, color = stateColor)
            }
            Icon(Lx.ChevronRight, if (open) "收起步骤" else "展开步骤", tint = s.ink2, modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = rot })
        }
        AnimatedVisibility(open && !selecting, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.padding(start = 26.dp, end = 14.dp, bottom = 10.dp)) {
                p.steps.forEach { st ->
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).pressable(enabled = st.sessionId != null) { st.sessionId?.let(onOpenStep) }.padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        StatusDot(st.status)
                        Spacer(Modifier.width(10.dp))
                        Text(st.title, style = HqType.Sub, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                        Text(stepStatusLabel(st.status), style = HqType.Caption, color = if (st.status == StepStatus.WAITING) s.warn else s.ink2)
                        if (st.sessionId != null) Icon(Lx.ChevronRight, "打开这一步的对话", tint = s.ink2, modifier = Modifier.size(14.dp))
                    }
                }
                Text(if (p.state == PlanState.RUNNING) "看实时画面 ›" else "计划详情 ›", style = HqType.Sub.copy(fontWeight = FontWeight.Medium), color = s.accent2,
                    modifier = Modifier.padding(top = 4.dp).pressable(onClick = onOpenPlan).padding(vertical = 4.dp))
            }
        }
    }
}
