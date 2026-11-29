package com.omegabot.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.Chat
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.ArrowUpward
import androidx.compose.material.icons.outlined.ChevronRight
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.Face
import androidx.compose.material.icons.outlined.FormatListNumbered
import androidx.compose.material.icons.outlined.GridView
import androidx.compose.material.icons.outlined.MoreHoriz
import androidx.compose.material.icons.outlined.PanTool
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.TaskAlt
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.omegabot.core.OmegaControl
import com.omegabot.core.OmegaPlanner
import com.omegabot.core.Plan
import com.omegabot.core.PlanState
import com.omegabot.core.ProactiveEngine
import com.omegabot.core.StepStatus
import com.openminis.app.MinisApp
import com.openminis.app.data.db.ChatSessionEntity
import com.openminis.app.mibot.queue.TaskRun
import com.openminis.app.mibot.queue.TaskRunQueue
import com.openminis.app.mibot.queue.TaskRunState
import com.openminis.app.ui.navigation.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object OmegaRoutes {
    const val HOME = "omega_home"
    const val APPEARANCE = "omega_appearance"
    const val PROACTIVE = "omega_proactive"
    const val CONTROL = "omega_control"
    const val MAGPIE = "omega_magpie"
    const val TASTE = "omega_taste"
    const val SETTINGS = "omega_settings"
    const val ONBOARDING = "omega_onboarding"
    const val APP_ACCESS = "omega_app_access"
    const val PLAN = "omega_plan?goal={goal}&id={id}"
    fun plan(goal: String? = null, id: String? = null) = "omega_plan?goal=${android.net.Uri.encode(goal.orEmpty())}&id=${id.orEmpty()}"
}

private val tabs = listOf(
    OmegaTabItem("伙伴", Icons.Outlined.Face),
    OmegaTabItem("会话", Icons.AutoMirrored.Outlined.Chat),
    OmegaTabItem("多屏", Icons.Outlined.GridView),
    OmegaTabItem("任务", Icons.Outlined.TaskAlt),
    OmegaTabItem("更多", Icons.Outlined.MoreHoriz),
)

/** Ids hidden while their delete / cancel waits behind an undo toast. */
private object OmegaPendingRemoval {
    val ids = MutableStateFlow<Set<String>>(emptySet())
    fun hide(id: String) = ids.update { it + id }
    fun show(id: String) = ids.update { it - id }
}

private val appScope = MainScope()

/**
 * [omegabot] Omega home shell: large-title tab roots and one floating glass
 * 5-tab bar over the real app features. Other screens reach a tab through
 * [navigateToOmegaTab].
 */
@Composable
fun OmegaShell(nav: NavController) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val reduce = LocalReduceMotion.current
    BackHandler(enabled = tab != 0) { tab = 0 }
    LaunchedEffect(Unit) {
        OmegaPlanner.init(ctx); ProactiveEngine.init(ctx)
        if (OmegaOnboarding.shouldShow(ctx)) nav.navigate(OmegaRoutes.ONBOARDING) { launchSingleTop = true }
    }
    LaunchedEffect(Unit) {
        OmegaShellState.requested.collect { req -> if (req != null) { tab = req; OmegaShellState.consume() } }
    }
    // [omegabot 1.0.3] User-selectable bottom navigation (外观 › 导航栏).
    androidx.compose.runtime.remember(ctx) { OmegaNavPrefs.init(ctx); OmegaPosts.init(ctx); 0 }
    val navStyle by OmegaNavPrefs.style.collectAsState()
    val badges by OmegaNavBadges.counts.collectAsState()
    var postOpen by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = postOpen) { postOpen = false }
    // Badge counts live outside the selected tab: switching pages keeps them.
    val sugsForBadge by ProactiveEngine.suggestions.collectAsState()
    val plansForBadge by OmegaPlanner.plans.collectAsState()
    val runsForBadge by remember { TaskRunQueue.get(ctx) }.runs.collectAsState()
    LaunchedEffect(sugsForBadge) { OmegaNavBadges.set(0, sugsForBadge.count { it.status == "new" }) }
    LaunchedEffect(plansForBadge, runsForBadge) {
        val waiting = plansForBadge.sumOf { p -> p.steps.count { it.status == StepStatus.WAITING || it.status == StepStatus.FAILED } }
        val runs = runsForBadge.count { it.state == TaskRunState.HELD || it.state == TaskRunState.FAILED }
        OmegaNavBadges.set(3, waiting + runs)
    }
    Box(Modifier.fillMaxSize()) {
        OmegaBackdrop()
        AnimatedContent(
            targetState = tab,
            transitionSpec = {
                val dir = if (targetState > initialState) 1 else -1
                if (reduce) fadeIn(tween(0)) togetherWith fadeOut(tween(0))
                else (slideInHorizontally(spring(dampingRatio = 0.86f, stiffness = Spring.StiffnessMediumLow)) { it / 5 * dir } + fadeIn(tween(220)) + scaleIn(initialScale = 0.98f)) togetherWith
                    (slideOutHorizontally(spring(stiffness = Spring.StiffnessMedium)) { -it / 6 * dir } + fadeOut(tween(140)) + scaleOut(targetScale = 0.98f))
            },
            label = "tab",
            // + panel open: blur the page behind it (RenderEffect, API 31+; no-op below).
            modifier = Modifier.fillMaxSize().then(if (postOpen) Modifier.blur(26.dp) else Modifier),
        ) { t ->
            when (t) {
                0 -> HomeTab(nav)
                1 -> SessionsTab(nav)
                2 -> OmegaDisplaysTab(nav)
                3 -> TasksTab(nav)
                else -> MoreTab(nav, navStyle) { tab = it }
            }
        }
        OmegaPostPanel(
            visible = postOpen,
            onDismiss = { postOpen = false },
            onPost = { text ->
                OmegaPosts.post(ctx, text)
                postOpen = false
                tab = 0
                OmegaToast.show("已发布", OmegaToastData.Tone.OK)
            },
        )
        OmegaNavBar(
            style = navStyle, items = tabs, selected = tab, onSelect = { postOpen = false; tab = it }, badges = badges,
            postOpen = postOpen, onPostOpen = { postOpen = it },
            onExtra = { ex ->
                when (ex) {
                    OmegaNavExtra.SETTINGS -> tab = 4
                    OmegaNavExtra.RECORDS -> nav.navigate(com.openminis.app.ui.glass.GlassRoutes.FEED)
                    OmegaNavExtra.FAVORITES -> nav.navigate(com.openminis.app.ui.glass.GlassRoutes.IDEAS)
                }
            },
            modifier = Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = 10.dp),
        )
    }
}

/** Large title for a tab root. No subtitle: the title says it. */
@Composable
fun OmegaTabHeader(title: String, actions: @Composable () -> Unit = {}) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 24.dp, end = 16.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = OmegaType.Hero, color = s.ink, modifier = Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
    }
}

// ───────────────────────── 伙伴 (home) ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeTab(nav: NavController) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val status by ProactiveEngine.status.collectAsState()
    val sugs by ProactiveEngine.suggestions.collectAsState()
    val plans by OmegaPlanner.plans.collectAsState()
    val autonomy by OmegaControl.autonomyFlow.collectAsState()
    val stopped by OmegaControl.stopped.collectAsState()
    val running = plans.firstOrNull { it.state == PlanState.RUNNING }
    val runningStep = running?.steps?.firstOrNull { it.status == StepStatus.RUNNING }
    val orb = when {
        runningStep != null -> OrbState.ACTING
        status.startsWith("思考") || status.startsWith("执行") -> OrbState.THINKING
        else -> OrbState.IDLE
    }
    var input by rememberSaveable { mutableStateOf("") }
    var planMode by rememberSaveable { mutableStateOf(false) }
    var inbox by remember { mutableStateOf(false) }
    val fresh = sugs.filter { it.status == "new" }
    val submit = {
        val text = input.trim()
        if (text.isNotEmpty()) {
            haptics.confirm()
            input = ""
            if (planMode) nav.navigate(OmegaRoutes.plan(goal = text))
            else com.openminis.app.mibot.feed.openChatWithDraft(nav, text)
        }
    }

    Column(Modifier.fillMaxSize().imePadding().verticalScroll(rememberScrollState()).padding(bottom = 110.dp)) {
        OmegaTabHeader("Omega") {
            if (stopped || running != null) {
                GlassCircleButton(Icons.Outlined.PanTool, if (stopped) "恢复" else "紧急停止", tint = if (stopped) s.warn else s.bad) {
                    haptics.long()
                    if (stopped) { OmegaControl.resume(ctx); OmegaToast.show("已恢复", OmegaToastData.Tone.OK) }
                    else { OmegaControl.emergencyStop(ctx); OmegaToast.show("已紧急停止所有任务", OmegaToastData.Tone.BAD) }
                }
            }
            GlassCircleButton(Icons.Outlined.Settings, "设置") { nav.navigate(Routes.SETTINGS) }
        }
        Spacer(Modifier.height(36.dp))
        Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { OmegaOrb(orb, size = 104.dp) }
        Spacer(Modifier.height(28.dp))
        // One quiet status line under the orb.
        Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            LiveDot(
                when { stopped -> s.bad; orb != OrbState.IDLE -> s.accent2; else -> s.ink2 },
                pulse = orb != OrbState.IDLE, size = 7.dp,
            )
            Spacer(Modifier.width(8.dp))
            Text(
                when {
                    stopped -> "已紧急停止"
                    runningStep != null -> "${running.goal.take(12)} › ${runningStep.title.take(16)}"
                    else -> status
                },
                style = OmegaType.Caption, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            QuietChip("自治 · ${listOf("建议", "半自动", "全自动")[autonomy.coerceIn(0, 2)]}") { nav.navigate(OmegaRoutes.CONTROL) }
            if (fresh.isNotEmpty()) {
                Spacer(Modifier.width(8.dp))
                QuietChip("${fresh.size} 条提醒", accent = true) { inbox = true }
            }
        }
        Spacer(Modifier.height(40.dp))
        // One input: text, plan-mode toggle, send.
        Row(
            Modifier.padding(horizontal = 20.dp).fillMaxWidth().clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Sheet))
                .background(if (s.dark) s.surface.copy(alpha = 0.9f) else Color.White)
                .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BasicTextField(
                value = input, onValueChange = { input = it },
                textStyle = OmegaType.Body.copy(color = s.ink), cursorBrush = SolidColor(s.accent),
                maxLines = 5,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { submit() }),
                modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                decorationBox = { inner ->
                    if (input.isEmpty()) Text(if (planMode) "说一个目标，我先给你计划…" else "让 Omega 做点什么…", style = OmegaType.Body, color = s.ink2)
                    inner()
                },
            )
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(if (planMode) s.accent.copy(alpha = 0.18f) else Color.Transparent)
                    .pressable { planMode = !planMode; OmegaToast.show(if (planMode) "计划模式：先拆步骤，确认后执行" else "对话模式") },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.FormatListNumbered, "计划模式", tint = if (planMode) s.accent else s.ink2, modifier = Modifier.size(20.dp)) }
            Spacer(Modifier.width(4.dp))
            val can = input.isNotBlank()
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(if (can) s.accentBrush else SolidColor(s.glass)).pressable(enabled = can) { submit() },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Outlined.ArrowUpward, "发送", tint = if (can) s.onAccent else s.ink2, modifier = Modifier.size(20.dp)) }
        }
        AnimatedVisibility(planMode, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
            Text("计划模式", style = OmegaType.Caption, color = s.accent, modifier = Modifier.padding(start = 40.dp, top = 8.dp))
        }
        // [omegabot 1.0.3] Text posted from the floating-capsule + panel.
        val posted by OmegaPosts.last.collectAsState()
        posted?.let { text ->
            Spacer(Modifier.height(20.dp))
            GlassCard(Modifier.padding(horizontal = 20.dp).fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text("刚发布", style = OmegaType.Section, color = s.ink2)
                    Spacer(Modifier.height(6.dp))
                    Text(text, style = OmegaType.Body, color = s.ink, maxLines = 6, overflow = TextOverflow.Ellipsis)
                    Spacer(Modifier.height(12.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        QuietChip("开新会话", accent = true) { OmegaPosts.clear(ctx); com.openminis.app.mibot.feed.openChatWithDraft(nav, text) }
                        QuietChip("做成计划") { OmegaPosts.clear(ctx); nav.navigate(OmegaRoutes.plan(goal = text)) }
                        QuietChip("清除") { OmegaPosts.clear(ctx) }
                    }
                }
            }
        }
    }

    if (inbox) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        ModalBottomSheet(onDismissRequest = { inbox = false }, sheetState = sheet, containerColor = if (s.dark) s.surface else Color.White) {
            Column(Modifier.fillMaxWidth().padding(bottom = 24.dp)) {
                Text("提醒", style = OmegaType.Title, color = s.ink, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
                if (fresh.isEmpty()) {
                    Text("都处理完了。", style = OmegaType.Body, color = s.ink2, modifier = Modifier.padding(24.dp))
                }
                fresh.forEach { sug ->
                    Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).animateContentSize()) {
                        Row(verticalAlignment = Alignment.Top) {
                            Text(sug.text, style = OmegaType.Body, color = s.ink, modifier = Modifier.weight(1f))
                            Icon(Icons.Outlined.Close, "划掉", tint = s.ink2, modifier = Modifier.size(22.dp).pressable {
                                ProactiveEngine.dismiss(ctx, sug.id); OmegaToast.show("已划掉，下次少提")
                            })
                        }
                        if (sug.actions.isNotEmpty()) {
                            Spacer(Modifier.height(10.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                sug.actions.take(3).forEachIndexed { ai, a ->
                                    Text(a.label, style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = if (ai == 0) s.onAccent else s.ink,
                                        modifier = Modifier.clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).background(if (ai == 0) s.accentBrush else SolidColor(s.glass))
                                            .pressable { haptics.confirm(); ProactiveEngine.accept(ctx, sug.id, ai) }.padding(horizontal = 14.dp, vertical = 7.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QuietChip(text: String, accent: Boolean = false, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Text(
        text, style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = if (accent) s.accent else s.ink2,
        modifier = Modifier.clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).background(s.glass).pressable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

// ───────────────────────── swipe row ─────────────────────────

private data class SwipeAct(val label: String, val icon: ImageVector, val color: Color, val run: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun SwipeRow(start: SwipeAct?, end: SwipeAct?, content: @Composable () -> Unit) {
    val haptics = rememberOmegaHaptics()
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { v ->
        when (v) {
            SwipeToDismissBoxValue.StartToEnd -> start?.let { haptics.confirm(); it.run() }
            SwipeToDismissBoxValue.EndToStart -> end?.let { haptics.confirm(); it.run() }
            else -> Unit
        }
        false // always settle back; the list itself reflects the action
    })
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = start != null,
        enableDismissFromEndToStart = end != null,
        backgroundContent = {
            val act = when (state.dismissDirection) {
                SwipeToDismissBoxValue.StartToEnd -> start
                SwipeToDismissBoxValue.EndToStart -> end
                else -> null
            }
            if (act != null) {
                val alignStart = state.dismissDirection == SwipeToDismissBoxValue.StartToEnd
                Row(
                    Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Card)).background(act.color.copy(alpha = 0.22f)).padding(horizontal = 20.dp),
                    horizontalArrangement = if (alignStart) Arrangement.Start else Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(act.icon, null, tint = act.color, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(act.label, style = OmegaType.Row, color = act.color)
                }
            }
        },
    ) { content() }
}

// ───────────────────────── 会话 ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun SessionsTab(nav: NavController) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val app = ctx.applicationContext as? MinisApp
    val repo = remember { app?.chatRepositoryOrNull }
    var refreshKey by remember { mutableIntStateOf(0) }
    var refreshing by remember { mutableStateOf(false) }
    val flow = remember(refreshKey) { repo?.dao?.observeSessionsSorted() ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
    val loaded by flow.collectAsState(initial = null as List<ChatSessionEntity>?)
    val hidden by OmegaPendingRemoval.ids.collectAsState()
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }
    LaunchedEffect(refreshKey) { if (refreshing) { delay(450); refreshing = false } }
    val newChat = { nav.navigate(Routes.chat("__new__${java.util.UUID.randomUUID()}")) }

    Column(Modifier.fillMaxSize()) {
        OmegaTabHeader("会话") { GlassCircleButton(Icons.Outlined.Add, "新会话") { haptics.confirm(); newChat() } }
        PullToRefreshBox(isRefreshing = refreshing, onRefresh = { refreshing = true; refreshKey++ }, modifier = Modifier.fillMaxSize()) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = 120.dp)) {
                val list = loaded
                if (list == null) {
                    items(5) { SkeletonRow(Modifier.padding(vertical = 4.dp)) }
                    return@LazyColumn
                }
                val visible = list.filter { !it.isChild && it.id !in hidden }.take(300)
                if (visible.isEmpty()) {
                    item {
                        OmegaEmptyState(
                            title = "还没有会话",
                            body = "和 Omega 说第一句话，会话会出现在这里。",
                            action = "新会话",
                            onAction = newChat,
                        )
                    }
                }
                itemsIndexed(visible, key = { _, it -> it.id }) { i, se ->
                    val title = se.title?.takeIf { it.isNotBlank() } ?: "新会话"
                    val pinned = se.pinnedAt != null
                    var menu by remember { mutableStateOf(false) }
                    val togglePin = {
                        appScope.launch(Dispatchers.IO) { repo?.dao?.updatePinnedAt(se.id, if (pinned) null else System.currentTimeMillis()) }
                        OmegaToast.show(if (pinned) "已取消置顶" else "已置顶", OmegaToastData.Tone.OK)
                    }
                    val delete = {
                        OmegaPendingRemoval.hide(se.id)
                        OmegaToast.undo(
                            "已删除「${title.take(14)}」",
                            undo = { OmegaPendingRemoval.show(se.id) },
                            commit = {
                                appScope.launch {
                                    if (repo != null) runCatching { com.openminis.app.data.session.SessionDeleter.deleteTree(ctx.applicationContext, repo, se.id, "omega-swipe") }
                                    OmegaPendingRemoval.show(se.id)
                                }
                            },
                        )
                    }
                    Box(Modifier.animateItem().staggerIn(i)) {
                        SwipeRow(
                            start = SwipeAct(if (pinned) "取消置顶" else "置顶", Icons.Outlined.PushPin, s.accent, togglePin),
                            end = SwipeAct("删除", Icons.Outlined.Delete, s.bad, delete),
                        ) {
                            Row(
                                Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().omegaShared("session-${se.id}")
                                    .clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Card)).background(if (s.dark) s.surface.copy(alpha = 0.86f) else Color.White.copy(alpha = 0.92f))
                                    .combinedClickable(
                                        interactionSource = remember { MutableInteractionSource() }, indication = null,
                                        onClick = { nav.navigate(Routes.chat(se.id)) },
                                        onLongClick = { haptics.long(); menu = true },
                                    )
                                    .padding(14.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                PebbleFace(title, size = 38.dp, state = PebbleState.OFF)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Row(verticalAlignment = Alignment.CenterVertically) {
                                        if (pinned) { Icon(Icons.Outlined.PushPin, "已置顶", tint = s.accent, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
                                        Text(title, style = OmegaType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                    se.lastMessage?.takeIf { it.isNotBlank() }?.let {
                                        Text(it.replace('\n', ' '), style = OmegaType.Caption, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    }
                                }
                                Spacer(Modifier.width(8.dp))
                                Text(fmt.format(Date(se.updatedAt)), style = OmegaType.Caption, color = s.ink2)
                            }
                        }
                        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                            DropdownMenuItem(text = { Text("打开") }, onClick = { menu = false; nav.navigate(Routes.chat(se.id)) })
                            DropdownMenuItem(text = { Text(if (pinned) "取消置顶" else "置顶") }, onClick = { menu = false; togglePin() })
                            DropdownMenuItem(text = { Text("删除", color = s.bad) }, onClick = { menu = false; delete() })
                        }
                    }
                }
            }
        }
    }
}

// ───────────────────────── 任务 ─────────────────────────

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)
@Composable
private fun TasksTab(nav: NavController) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val plans by OmegaPlanner.plans.collectAsState()
    val queue = remember { TaskRunQueue.get(ctx) }
    val runs by queue.runs.collectAsState()
    val hidden by OmegaPendingRemoval.ids.collectAsState()
    var refreshing by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val steps = remember(plans) { OmegaPlanner.queuedSteps() }
    val active = runs.filter { it.state != TaskRunState.DONE && it.id !in hidden }
        .sortedWith(compareBy({ it.state != TaskRunState.RUNNING }, { -it.priority }, { it.createdAt }))
    val recent = plans.filter { it.state != PlanState.RUNNING && it.state != PlanState.DRAFT && it.id !in hidden }.take(20)
    val newPlan = { nav.navigate(OmegaRoutes.plan()) }

    Column(Modifier.fillMaxSize()) {
        OmegaTabHeader("任务") { GlassCircleButton(Icons.Outlined.Add, "新计划") { haptics.confirm(); newPlan() } }
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refreshing = true; scope.launch { queue.prune(); delay(400); refreshing = false } },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = 120.dp)) {
                if (steps.isEmpty() && active.isEmpty() && recent.isEmpty()) {
                    item {
                        OmegaEmptyState(
                            title = "没有任务",
                            body = "说一个目标，Omega 先拆成步骤给你看，确认后再执行。",
                            action = "新计划",
                            onAction = newPlan,
                        )
                    }
                }
                if (steps.isNotEmpty()) item { SectionLabel("计划队列", Modifier.padding(horizontal = 20.dp)) }
                itemsIndexed(steps, key = { _, it -> "q" + it.first.id + it.second.id }) { i, (plan, st) ->
                    Box(Modifier.animateItem().staggerIn(i)) {
                        SwipeRow(
                            start = if (st.status == StepStatus.FAILED) SwipeAct("重试", Icons.Outlined.Refresh, s.accent) {
                                OmegaPlanner.retry(ctx, plan.id, st.id); OmegaToast.show("已重试「${st.title.take(12)}」", OmegaToastData.Tone.OK)
                            } else null,
                            end = if (plan.state == PlanState.RUNNING) SwipeAct("停止计划", Icons.Outlined.Close, s.bad) {
                                OmegaPlanner.cancel(ctx, plan.id); OmegaToast.show("已停止「${plan.goal.take(12)}」", OmegaToastData.Tone.WARN)
                            } else null,
                        ) {
                            TaskRowCard(onClick = { nav.navigate(OmegaRoutes.plan(id = plan.id)) }) {
                                StatusDot(st.status)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(st.title, style = OmegaType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(plan.goal, style = OmegaType.Caption, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text("屏 ${st.display}", style = OmegaType.Caption, color = s.ink2)
                            }
                        }
                    }
                }
                if (active.isNotEmpty()) item { SectionLabel("执行队列", Modifier.padding(horizontal = 20.dp)) }
                itemsIndexed(active, key = { _, it -> "r" + it.id }) { i, r ->
                    Box(Modifier.animateItem().staggerIn(i)) {
                        SwipeRow(
                            start = null,
                            end = SwipeAct("取消", Icons.Outlined.Close, s.bad) {
                                OmegaPendingRemoval.hide(r.id)
                                OmegaToast.undo("已取消「${r.goal.take(12)}」", undo = { OmegaPendingRemoval.show(r.id) }, commit = { queue.cancel(r.id); OmegaPendingRemoval.show(r.id) })
                            },
                        ) {
                            TaskRowCard(onClick = null) {
                                StatusDot(runStepStatus(r))
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(r.goal, style = OmegaType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(runStateLabel(r.state), style = OmegaType.Caption, color = s.ink2)
                                }
                            }
                        }
                    }
                }
                if (recent.isNotEmpty()) item { SectionLabel("最近计划", Modifier.padding(horizontal = 20.dp)) }
                itemsIndexed(recent, key = { _, it -> "p" + it.id }) { i, p ->
                    Box(Modifier.animateItem().staggerIn(i)) {
                        SwipeRow(
                            start = if (p.state == PlanState.FAILED) SwipeAct("重试", Icons.Outlined.Refresh, s.accent) { retryPlan(ctx, p) } else null,
                            end = SwipeAct("删除", Icons.Outlined.Delete, s.bad) {
                                OmegaPendingRemoval.hide(p.id)
                                OmegaToast.undo("已删除计划", undo = { OmegaPendingRemoval.show(p.id) }, commit = { OmegaPlanner.delete(ctx, p.id); OmegaPendingRemoval.show(p.id) })
                            },
                        ) {
                            TaskRowCard(onClick = { nav.navigate(OmegaRoutes.plan(id = p.id)) }, modifier = Modifier.omegaShared("plan-${p.id}")) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.goal, style = OmegaType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${planStateLabel(p.state)} · ${p.steps.size} 步", style = OmegaType.Caption, color = if (p.state == PlanState.FAILED) s.bad else s.ink2)
                                }
                                Icon(Icons.Outlined.ChevronRight, null, tint = s.ink2)
                            }
                        }
                    }
                }
            }
        }
    }
}

private fun retryPlan(ctx: android.content.Context, p: Plan) {
    val failed = p.steps.filter { it.status == StepStatus.FAILED }
    if (failed.isEmpty()) { OmegaPlanner.start(ctx, p.id) } else failed.forEach { OmegaPlanner.retry(ctx, p.id, it.id) }
    OmegaToast.show("已重试「${p.goal.take(12)}」", OmegaToastData.Tone.OK)
}

@Composable
private fun TaskRowCard(onClick: (() -> Unit)?, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val s = LocalOmegaSkin.current
    Row(
        Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().then(modifier).clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Card))
            .background(if (s.dark) s.surface.copy(alpha = 0.86f) else Color.White.copy(alpha = 0.92f))
            .then(if (onClick != null) Modifier.pressable(onClick = onClick) else Modifier)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

private fun runStepStatus(r: TaskRun): StepStatus = when (r.state) {
    TaskRunState.RUNNING -> StepStatus.RUNNING
    TaskRunState.HELD -> StepStatus.WAITING
    TaskRunState.FAILED -> StepStatus.FAILED
    else -> StepStatus.PENDING
}

private fun runStateLabel(st: TaskRunState): String = when (st) {
    TaskRunState.RUNNING -> "执行中"
    TaskRunState.HELD -> "暂停 · 等你"
    TaskRunState.FAILED -> "失败"
    TaskRunState.DONE -> "完成"
    else -> "排队中"
}

@Composable
fun StatusDot(st: StepStatus) {
    val s = LocalOmegaSkin.current
    when (st) {
        StepStatus.RUNNING -> LiveDot(s.accent2, size = 9.dp)
        StepStatus.WAITING -> LiveDot(s.warn, size = 9.dp)
        StepStatus.DONE -> LiveDot(s.ok, pulse = false, size = 9.dp)
        StepStatus.FAILED -> LiveDot(s.bad, pulse = false, size = 9.dp)
        else -> LiveDot(s.ink2, pulse = false, size = 9.dp)
    }
}

// ───────────────────────── 更多 ─────────────────────────

private data class MoreItem(val title: String, val sub: String?, val route: String)

@Composable
private fun MoreTab(nav: NavController, navStyle: OmegaNavStyle = OmegaNavStyle.GLASS, onTab: (Int) -> Unit = {}) {
    val groups = listOf(
        "Omega" to listOf(
            MoreItem("伙伴", "子智能体，可被主 AI 调用", Routes.SUB_AGENTS),
            MoreItem("主动引擎", "信号、免打扰、最近主动行为", OmegaRoutes.PROACTIVE),
            MoreItem("控制与授权", "自治等级、确认开关、上限", OmegaRoutes.CONTROL),
            MoreItem("外观与皮肤", null, OmegaRoutes.APPEARANCE),
            MoreItem("审美与表达", "Omega 的品味准则", OmegaRoutes.TASTE),
        ),
        "内容" to listOf(
            MoreItem("动态", "应用里发生的事", com.openminis.app.ui.glass.GlassRoutes.FEED),
            MoreItem("点子", "随手记下的想法", com.openminis.app.ui.glass.GlassRoutes.IDEAS),
            MoreItem("群聊", "多个伙伴一起讨论", com.openminis.app.ui.glass.GlassRoutes.GROUPS),
            MoreItem("语音", "按住说话，转成文字发给 Omega", Routes.MIBOT_VOICE),
        ),
        "模型" to listOf(
            MoreItem("magpie 网关", "本机或 VPS 模型网关", OmegaRoutes.MAGPIE),
            MoreItem("AI 网关", "账号池健康与修复", com.openminis.app.mibot.gateway.GatewayRoutes.GATEWAY),
            MoreItem("模型服务", "直连服务商", Routes.PROVIDER_LIST),
        ),
        "能力" to listOf(
            MoreItem("人格", null, Routes.SOUL),
            MoreItem("技能", null, Routes.SKILLS),
            MoreItem("记忆", null, Routes.MEMORY),
            MoreItem("定时任务", null, Routes.SCHEDULED_TASKS),
            MoreItem("工具服务器（MCP）", null, Routes.MCP),
            MoreItem("应用接入", "哪些应用允许 Agent 操作", OmegaRoutes.APP_ACCESS),
            MoreItem("权限", "手机控制、隐私数据", Routes.PERMISSIONS),
        ),
        "其他" to listOf(
            MoreItem("全部设置", null, Routes.SETTINGS),
            MoreItem("新手引导", "模型、Shizuku、权限一步步配好", OmegaRoutes.ONBOARDING),
        ),
    )
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
        item { OmegaTabHeader("更多") }
        // The floating-capsule bar has no 多屏 slot: reach it from here.
        if (navStyle == OmegaNavStyle.FLOATING_CAPSULE) {
            item(key = "hnav") { SectionLabel("导航", Modifier.padding(horizontal = 20.dp)) }
            item(key = "gnav") { OmegaRowGroup(listOf(OmegaRowSpec("多屏", "并行操作多个应用的虚拟屏") { onTab(2) })) }
        }
        groups.forEach { (g, items) ->
            item(key = "h$g") { SectionLabel(g, Modifier.padding(horizontal = 20.dp)) }
            item(key = "g$g") { OmegaRowGroup(items.map { OmegaRowSpec(it.title, it.sub) { nav.navigate(it.route) } }) }
        }
    }
}

/** One grouped list row (title, optional plain-Chinese subtitle, chevron). */
data class OmegaRowSpec(val title: String, val sub: String? = null, val trailing: String? = null, val danger: Boolean = false, val onClick: () -> Unit)

/** Borderless group of rows with hairline separators: the one list style every Omega page uses. */
@Composable
fun OmegaRowGroup(rows: List<OmegaRowSpec>, modifier: Modifier = Modifier) {
    val s = LocalOmegaSkin.current
    Column(
        modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Card))
            .background(if (s.dark) s.surface.copy(alpha = 0.86f) else Color.White.copy(alpha = 0.92f)),
    ) {
        rows.forEachIndexed { i, r ->
            Row(Modifier.fillMaxWidth().pressable(onClick = r.onClick).padding(horizontal = 18.dp, vertical = 15.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(r.title, style = OmegaType.Row, color = if (r.danger) s.bad else s.ink)
                    if (r.sub != null) Text(r.sub, style = OmegaType.Caption, color = s.ink2)
                }
                if (r.trailing != null) { Text(r.trailing, style = OmegaType.Caption, color = s.ink2, textAlign = TextAlign.End); Spacer(Modifier.width(6.dp)) }
                if (!r.danger) Icon(Icons.Outlined.ChevronRight, null, tint = s.ink2)
            }
            if (i < rows.lastIndex) Box(Modifier.padding(start = 18.dp).fillMaxWidth().height(0.5.dp).background(s.edge.copy(alpha = 0.6f)))
        }
    }
}
