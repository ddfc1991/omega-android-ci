package com.omegabot.ui

import androidx.compose.ui.graphics.Brush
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
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberSwipeToDismissBoxState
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
import androidx.compose.ui.draw.blur
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.omegabot.core.OmegaActivity
import com.omegabot.core.OmegaControl
import com.omegabot.core.OmegaHandoff
import com.omegabot.core.OmegaPlanner
import com.omegabot.core.OmegaShizuku
import com.omegabot.core.OmegaState
import com.omegabot.core.Plan
import com.omegabot.core.PlanState
import com.omegabot.core.ProactiveEngine
import com.omegabot.core.StepStatus
import com.omegabot.ui.icons.Lx
import com.openminis.app.MinisApp
import com.openminis.app.mibot.queue.TaskRun
import com.openminis.app.mibot.queue.TaskRunQueue
import com.openminis.app.mibot.queue.TaskRunState
import com.openminis.app.ui.navigation.Routes
import dev.chrisbanes.haze.hazeSource
import dev.chrisbanes.haze.rememberHazeState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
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
    const val VOICE = "omega_voice_settings"
    const val SIDEBAR = "omega_sidebar"
    const val ONBOARDING = "omega_onboarding"
    const val APP_ACCESS = "omega_app_access"
    const val ACTIVITY = "omega_activity"
    const val ROUTER = "omega_router"
    const val BAR_STYLE = "omega_bar_style"
    const val APP_PICKER = "omega_app_picker"
    const val USAGE = "omega_usage"
    const val DISPLAYS = "omega_displays"
    const val MEMORY_TOPICS = "omega_memory_topics"
    const val LICENSES = "omega_licenses"
    const val SELFCHECK = com.omegabot.diag.SelfChecks.ROUTE
    const val PENTEST = "omega_pentest"
    const val LIVE = "omega_live?id={id}"
    fun live(id: String? = null) = "omega_live?id=${id.orEmpty()}"
    const val PLAN = "omega_plan?goal={goal}&id={id}"
    fun plan(goal: String? = null, id: String? = null) = "omega_plan?goal=${android.net.Uri.encode(goal.orEmpty())}&id=${id.orEmpty()}"
}

/** The four shell tabs. 多屏 lives in task detail (live view) and 设置, not in the bar. */
object OmegaTab { const val HOME = 0; const val SESSIONS = 1; const val TASKS = 2; const val ME = 3 }

/** Ids hidden while their delete / cancel waits behind an undo toast. */
internal object OmegaPendingRemoval {
    val ids = MutableStateFlow<Set<String>>(emptySet())
    fun hide(id: String) = ids.update { it + id }
    fun hide(all: Collection<String>) = ids.update { it + all }
    fun show(id: String) = ids.update { it - id }
    fun show(all: Collection<String>) = ids.update { it - all.toSet() }
}

internal val appScope = MainScope()

/**
 * [omegabot 1.0.3] Omega shell: four tabs centred on the agent (首页 · 会话 · 任务 · 我),
 * one of five user-selectable bottom bars blurring the page beneath it.
 */
@Composable
fun OmegaShell(nav: NavController) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(OmegaTab.HOME) }
    val reduce = LocalReduceMotion.current
    val haze = rememberHazeState()
    val barStyle by OmegaBarPrefs.style.collectAsState()
    var quick by remember { mutableStateOf(false) }
    BackHandler(enabled = quick) { quick = false }
    BackHandler(enabled = !quick && tab != OmegaTab.HOME) { tab = OmegaTab.HOME }
    LaunchedEffect(Unit) {
        OmegaBarPrefs.load(ctx)
        OmegaPlanner.init(ctx); ProactiveEngine.init(ctx); OmegaActivity.init(ctx)
        if (OmegaOnboarding.shouldShow(ctx)) nav.navigate(OmegaRoutes.ONBOARDING) { launchSingleTop = true }
    }
    // [omega 1.0.5] Load persisted notices for the 首页 card. OmegaIssues.openRoute (a notice
    // button asking for a page) is observed at the NavHost root in AppNavigation, so it also works
    // when a pushed page covers this shell (the shell is not composed then).
    LaunchedEffect(Unit) { com.omegabot.core.OmegaIssues.init(ctx) }
    LaunchedEffect(Unit) { OmegaShellState.requested.collect { req -> if (req != null) { tab = req; OmegaShellState.consume() } } }
    LaunchedEffect(Unit) { OmegaDebug.openQuickPanel.collect { if (it) { OmegaDebug.openQuickPanel.value = false; OmegaBarPrefs.set(ctx, OmegaBarStyle.CAPSULE); quick = true } } }

    val unread by com.openminis.app.service.SessionUnreadStore.ids.collectAsState()
    val plans by OmegaPlanner.plans.collectAsState()
    val handoff by OmegaHandoff.pending.collectAsState()
    val waitingSteps = plans.sumOf { p -> if (p.state == PlanState.RUNNING) p.steps.count { it.status == StepStatus.WAITING } else 0 }
    val bell = waitingSteps + (if (handoff != null) 1 else 0)

    Box(Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize().hazeSource(haze).then(if (quick && !reduce) Modifier.blur(22.dp) else Modifier)) {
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
                modifier = Modifier.fillMaxSize(),
            ) { t ->
                when (t) {
                    OmegaTab.HOME -> HomeTab(nav)
                    OmegaTab.SESSIONS -> OmegaSessionsTab(nav)
                    OmegaTab.TASKS -> TasksTab(nav)
                    else -> MeTab(nav)
                }
            }
        }
        if (quick) {
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f)).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { quick = false })
        }
        // Fade the scrolled content out behind the floating bar and the gesture area, so rows
        // never read through the gap between the bar and the system navigation.
        if (!quick) {
            val bg = LocalOmegaSkin.current.bg
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth()
                    .height(omegaBarReserve(extra = 28.dp))
                    .background(Brush.verticalGradient(0f to bg.copy(alpha = 0f), 0.45f to bg.copy(alpha = 0.82f), 1f to bg.copy(alpha = 0.96f))),
            )
        }
        Column(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(bottom = OmegaBarGap)) {
            AnimatedVisibility(quick, enter = if (reduce) fadeIn(tween(0)) else fadeIn() + slideInVertically { it / 3 }, exit = if (reduce) fadeOut(tween(0)) else fadeOut() + slideOutVertically { it / 3 }) {
                Box(Modifier.padding(bottom = 12.dp)) {
                    OmegaQuickPanel(
                        haze = haze,
                        onNewChat = { nav.navigate(Routes.chat("__new__${java.util.UUID.randomUUID()}")) },
                        onNewPlan = { nav.navigate(OmegaRoutes.plan()) },
                        onOpenApp = { nav.navigate(OmegaRoutes.APP_PICKER) },
                        onVoice = { com.omegabot.voice.ui.OmegaVoiceUi.open() },
                        onDismiss = { quick = false },
                    )
                }
            }
            OmegaBottomBar(
                style = barStyle,
                items = omegaTabItems(sessionsBadge = unread.size, tasksBadge = waitingSteps),
                selected = tab,
                onSelect = { quick = false; tab = it },
                haze = haze,
                onPlus = { quick = !quick },
                bellCount = bell,
                onBell = { nav.navigate(OmegaRoutes.ACTIVITY) },
                extras = listOf(
                    OmegaBarItem("活动", Lx.Activity, Lx.Activity) to { nav.navigate(OmegaRoutes.ACTIVITY) },
                    OmegaBarItem("多屏", Lx.MonitorSmartphone, Lx.MonitorSmartphone) to { nav.navigate(OmegaRoutes.DISPLAYS) },
                    OmegaBarItem("设置", Lx.Settings, Lx.Settings) to { quick = false; tab = OmegaTab.ME },
                ),
            )
        }
    }
}

/** Large title for a tab root. No subtitle: the title says it. */
@Composable
fun OmegaTabHeader(title: String, actions: @Composable () -> Unit = {}) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = Hq.Page, end = Hq.Gutter, top = 10.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(title, style = HqType.Large, color = s.ink, modifier = Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
    }
}

// ───────────────────────── 首页 ─────────────────────────

/** One item of the home status ring: real state, tap to fix. */
private data class RingItem(val label: String, val value: String, val progress: Float, val color: Color, val icon: ImageVector, val fix: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun HomeTab(nav: NavController) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val sugs by ProactiveEngine.suggestions.collectAsState()
    val plans by OmegaPlanner.plans.collectAsState()
    val stopped by OmegaControl.stopped.collectAsState()
    val handoff by OmegaHandoff.pending.collectAsState()
    val processing by com.openminis.app.service.SessionActivityTracker.processingSessions.collectAsState()
    val queue = remember { TaskRunQueue.get(ctx) }
    val runs by queue.runs.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) { while (true) { delay(3000); tick++ } }
    val (stateText, stateLevel) = remember(tick, plans, stopped, handoff, processing) { OmegaState.label(ctx) }
    val running = plans.filter { it.state == PlanState.RUNNING }
    val orb = when (stateLevel) { 1 -> OrbState.ACTING; 2 -> OrbState.THINKING; else -> OrbState.IDLE }
    var input by rememberSaveable { mutableStateOf("") }
    var planMode by rememberSaveable { mutableStateOf(false) }
    var inbox by remember { mutableStateOf(false) }
    val fresh = sugs.filter { it.status == "new" }
    val issues by com.omegabot.core.OmegaIssues.active.collectAsState()
    val submit = {
        val text = input.trim()
        if (text.isNotEmpty()) {
            haptics.confirm(); input = ""
            if (planMode) nav.navigate(OmegaRoutes.plan(goal = text)) else com.openminis.app.mibot.feed.openChatWithDraft(nav, text)
        }
    }
    val ring = rememberStatusRing(nav, tick)
    val app = ctx.applicationContext as? MinisApp
    val sessionTitles by produceState(emptyMap<String, String>(), processing) {
        value = withContext(Dispatchers.IO) { processing.associateWith { id -> runCatching { app?.chatRepositoryOrNull?.getSession(id)?.title }.getOrNull().orEmpty() } }
    }
    val activeRuns = runs.filter { it.state == TaskRunState.RUNNING || it.state == TaskRunState.HELD }
    val recentFlow = remember(app) { app?.chatRepositoryOrNull?.dao?.observeSessionsSorted() ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
    val allSessions by recentFlow.collectAsState(initial = null as List<com.openminis.app.data.db.ChatSessionEntity>?)
    val hiddenIds by OmegaPendingRemoval.ids.collectAsState()
    val archivedIds by OmegaSessionArchive.ids.collectAsState()
    val recent = allSessions?.filter { se ->
        !se.isChild && se.id !in hiddenIds && se.id !in archivedIds && se.id !in processing && !isInternal(se) && planIdOf(se) == null
    }?.sortedByDescending { it.updatedAt }?.take(5)

    LazyColumn(Modifier.fillMaxSize().imePadding(), contentPadding = PaddingValues(bottom = omegaBarReserve())) {
        item {
            OmegaTabHeader("Omega") {
                if (stopped || running.isNotEmpty() || processing.isNotEmpty()) {
                    HqCircle(Lx.Hand, if (stopped) "恢复" else "紧急停止", tint = if (stopped) s.warn else s.bad) {
                        haptics.long()
                        if (stopped) { OmegaControl.resume(ctx); OmegaToast.show("已恢复", OmegaToastData.Tone.OK) }
                        else { OmegaControl.emergencyStop(ctx); OmegaToast.show("已紧急停止所有任务", OmegaToastData.Tone.BAD) }
                    }
                }
                HqCircle(Lx.Activity, "活动", badge = fresh.size) { nav.navigate(OmegaRoutes.ACTIVITY) }
            }
        }
        item {
            Row(Modifier.fillMaxWidth().padding(horizontal = Hq.Page, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                OmegaOrb(orb, size = 64.dp, crisp = true)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    HqStateLine(stateText, when (stateLevel) { 1 -> s.accent2; 2 -> s.warn; 3 -> s.bad; else -> s.ok }, pulse = stateLevel in 1..2)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        val autonomy by OmegaControl.autonomyFlow.collectAsState()
                        QuietChip("自治 · ${listOf("建议", "半自动", "全自动")[autonomy.coerceIn(0, 2)]}") { nav.navigate(OmegaRoutes.CONTROL) }
                        if (fresh.isNotEmpty()) QuietChip("${fresh.size} 条提醒", accent = true) { inbox = true }
                    }
                }
            }
        }
        // [omega 1.0.5] Background failures (magpie, DSH, 沙箱, 模型刷新, 更新…): one notice each,
        // concrete Chinese reason + fix buttons. Never silent.
        itemsIndexed(issues, key = { _, i -> "iss" + i.key }) { _, i -> Box(Modifier.animateItem()) { OmegaIssueCard(i) } }
        // Status ring: model, phone channel, accessibility, proactive engine, today's usage.
        item {
            // [omega 1.0.5] Five rings no longer squeeze into the card width: each gets a fixed 84 dp
            // column (labels wrap to a second line instead of "127/127 …"), and the row scrolls
            // sideways with end padding so the last ring never touches the card edge.
            Box(Modifier.padding(horizontal = Hq.Gutter, vertical = 8.dp).fillMaxWidth().clip(Hq.CardShape).background(hqFill(s))) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(vertical = 14.dp, horizontal = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    ring.forEach { r ->
                        Column(Modifier.width(84.dp).clip(RoundedCornerShape(14.dp)).pressable(onClick = r.fix).padding(vertical = 4.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            HqRing(r.progress, r.color, size = 46.dp) { Icon(r.icon, null, tint = r.color, modifier = Modifier.size(18.dp)) }
                            Spacer(Modifier.height(6.dp))
                            Text(r.label, style = HqType.Caption.copy(fontWeight = FontWeight.Medium), color = s.ink, maxLines = 1, softWrap = false)
                            Text(r.value, style = HqType.Caption, color = s.ink2, maxLines = 2, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        }
        // Live task cards.
        if (handoff != null) item {
            LiveCard(title = "需要你来验证", sub = "${handoff!!.app} · ${handoff!!.kind.label}", stateColor = s.warn, state = "等待你处理", onClick = { OmegaHandoffUi.open.value = true })
        }
        if (running.isNotEmpty() || processing.isNotEmpty() || activeRuns.isNotEmpty()) item { HqSection("进行中") }
        itemsIndexed(running, key = { _, p -> "lp" + p.id }) { i, p -> Box(Modifier.animateItem().staggerIn(i)) { PlanLiveCard(p) { nav.navigate(OmegaRoutes.live(p.id)) } } }
        itemsIndexed(processing.toList(), key = { _, id -> "ls$id" }) { _, id ->
            val tool by com.openminis.app.service.SessionActivityTracker.currentToolStatus.collectAsState()
            LiveCard(
                title = sessionTitles[id]?.takeIf { it.isNotBlank() } ?: "会话进行中", sub = tool.ifBlank { "思考中" },
                stateColor = s.accent2, state = "执行中", onClick = { nav.navigate(Routes.chat(id)) },
            )
        }
        itemsIndexed(activeRuns.filter { r -> running.none { "计划·" in r.goal } }, key = { _, r -> "lr" + r.id }) { _, r ->
            LiveCard(title = r.goal, sub = runStateLabel(r.state), stateColor = if (r.state == TaskRunState.HELD) s.warn else s.accent2, state = runStateLabel(r.state), onClick = { nav.navigate(OmegaRoutes.live()) })
        }
        if (running.isEmpty() && processing.isEmpty() && activeRuns.isEmpty() && handoff == null) item {
            Text("没有进行中的任务。说一件事，Omega 会在这里实时显示进度。", style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 10.dp))
        }
        // One input: text, plan-mode toggle, send.
        item {
            Spacer(Modifier.height(8.dp))
            Row(
                Modifier.padding(horizontal = Hq.Gutter).fillMaxWidth().clip(RoundedCornerShape(26.dp)).background(hqFill(s))
                    .padding(start = 18.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = input, onValueChange = { input = it },
                    textStyle = HqType.Body.copy(color = s.ink), cursorBrush = SolidColor(s.accent2), maxLines = 5,
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send), keyboardActions = KeyboardActions(onSend = { submit() }),
                    modifier = Modifier.weight(1f).padding(vertical = 10.dp),
                    decorationBox = { inner ->
                        if (input.isEmpty()) Text(if (planMode) "说一个目标，我先给你计划…" else "让 Omega 做点什么…", style = HqType.Body, color = s.ink2)
                        inner()
                    },
                )
                Box(
                    Modifier.size(38.dp).clip(CircleShape).background(if (planMode) s.accent.copy(alpha = 0.22f) else Color.Transparent)
                        .pressable { planMode = !planMode; OmegaToast.show(if (planMode) "计划模式：先拆步骤，确认后执行" else "对话模式") },
                    contentAlignment = Alignment.Center,
                ) { Icon(Lx.ListTodo, "计划模式", tint = if (planMode) s.accent2 else s.ink2, modifier = Modifier.size(20.dp)) }
                Spacer(Modifier.width(4.dp))
                val can = input.isNotBlank()
                // [omega-voice] Empty input: the mic (on-device voice); typed text: send.
                if (!can) com.omegabot.voice.ui.OmegaVoiceMicButton()
                else Box(
                    Modifier.size(40.dp).clip(CircleShape).background(s.accent).pressable { submit() },
                    contentAlignment = Alignment.Center,
                ) { Icon(Lx.ArrowUp, "发送", tint = s.onAccent, modifier = Modifier.size(20.dp)) }
            }
            AnimatedVisibility(planMode, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                Text("计划模式", style = HqType.Caption, color = s.accent2, modifier = Modifier.padding(start = 36.dp, top = 8.dp))
            }
        }
        // [omega 1.0.5] Recent conversations (real sessions from the chat database, same filter as
        // 会话 → 全部), so the lower half of 首页 is not empty; an honest empty state otherwise.
        item { Spacer(Modifier.height(12.dp)); HqSection("最近会话") }
        val recentList = recent
        if (recentList == null) item { Spacer(Modifier.height(1.dp)) }
        else if (recentList.isEmpty()) item {
            Text("还没有会话。在上面说一件事，或点底栏的 + 开始。", style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 10.dp))
        } else {
            itemsIndexed(recentList, key = { _, se -> "rc" + se.id }) { _, se ->
                TaskRowCard(onClick = { nav.navigate(Routes.chat(se.id)) }) {
                    Column(Modifier.weight(1f)) {
                        Text(se.title?.takeIf { it.isNotBlank() } ?: "新会话", style = HqType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        se.lastMessage?.takeIf { it.isNotBlank() }?.let { Text(it.replace('\n', ' '), style = HqType.Sub, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    }
                    Spacer(Modifier.width(8.dp))
                    Text(relTime(se.updatedAt), style = HqType.Caption, color = s.ink2)
                }
            }
            item {
                Text("查看全部会话", style = HqType.Sub, color = s.accent2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 12.dp).clip(RoundedCornerShape(8.dp)).pressable { OmegaShellState.request(OmegaTab.SESSIONS) })
            }
        }
    }

    if (inbox) {
        HqSheet(onDismiss = { inbox = false }, title = "提醒") {
            if (fresh.isEmpty()) Text("都处理完了。", style = HqType.Body, color = s.ink2, modifier = Modifier.padding(24.dp))
            fresh.forEach { sug ->
                Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 12.dp).animateContentSize()) {
                    Row(verticalAlignment = Alignment.Top) {
                        Text(sug.text, style = HqType.Body, color = s.ink, modifier = Modifier.weight(1f))
                        Icon(Lx.Close, "划掉", tint = s.ink2, modifier = Modifier.size(22.dp).pressable { ProactiveEngine.dismiss(ctx, sug.id); OmegaToast.show("已划掉，下次少提") })
                    }
                    if (sug.actions.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            sug.actions.take(3).forEachIndexed { ai, a ->
                                HqButton(a.label, kind = if (ai == 0) HqButtonKind.PRIMARY else HqButtonKind.SECONDARY) { haptics.confirm(); ProactiveEngine.accept(ctx, sug.id, ai) }
                            }
                        }
                    }
                }
            }
        }
    }
}

/** Real readings for the home ring; each item opens the page that fixes it. */
@Composable
private fun rememberStatusRing(nav: NavController, tick: Int): List<RingItem> {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val app = ctx.applicationContext as? MinisApp
    val shizuku by com.openminis.app.offload.ShizukuManager.snapshot.collectAsState()
    val tokens by produceState<Long?>(null, tick / 20) {
        value = withContext(Dispatchers.IO) {
            runCatching {
                val dao = app?.chatRepositoryOrNull?.dao ?: return@runCatching null
                com.openminis.app.usage.UsageReportLoader.load(dao, com.openminis.app.usage.UsageQuery(com.openminis.app.usage.UsageRange.TODAY, java.time.ZoneId.systemDefault(), System.currentTimeMillis()), fresh = false).totals.tokens.total
            }.getOrNull()
        }
    }
    val costToday by produceState<com.omegabot.core.OmegaCost.Sum?>(null, tick / 20) {
        value = runCatching { com.omegabot.core.OmegaCost.today(ctx) }.getOrNull()
    }
    val model = remember(tick / 5) {
        runCatching {
            val r = app?.providerRepositoryOrNull
            val entries = r?.allVisibleEntries().orEmpty()
            val healthy = entries.count { com.openminis.app.mibot.gateway.GatewayHealth.isEntryUsable(it.providerInstanceId, it.model.id) }
            entries.size to healthy
        }.getOrDefault(0 to 0)
    }
    val a11y = remember(tick / 2) { PhoneControlStatus.a11yEnabled(ctx) }
    val proactive = remember(tick / 5) { ProactiveEngine.enabled(ctx) }
    val shizukuOk = shizuku.state == com.openminis.app.offload.ShizukuManager.State.READY
    return listOf(
        RingItem("模型", if (model.first == 0) "未配置" else "${model.second}/${model.first} 在线", if (model.first == 0) 0f else model.second / model.first.toFloat(),
            if (model.second > 0) s.ok else s.bad, Lx.Bot) { nav.navigate(Routes.PROVIDER_LIST) },
        RingItem("Shizuku", when (shizuku.state) {
            com.openminis.app.offload.ShizukuManager.State.READY -> "已连接"
            com.openminis.app.offload.ShizukuManager.State.NEED_PERMISSION -> "待授权"
            com.openminis.app.offload.ShizukuManager.State.NOT_RUNNING -> "未运行"
            else -> "未安装"
        }, if (shizukuOk) 1f else 0.15f, if (shizukuOk) s.ok else s.warn, Lx.KeyRound) { nav.navigate(OmegaRoutes.CONTROL) },
        RingItem("无障碍", if (a11y) "已开启" else "未开启", if (a11y) 1f else 0.15f, if (a11y) s.ok else s.warn, Lx.Accessibility) { nav.navigate(OmegaRoutes.CONTROL) },
        RingItem("主动", if (proactive) "运行中" else "已关闭", if (proactive) 1f else 0.15f, if (proactive) s.ok else s.ink2, Lx.Sparkles) { nav.navigate(OmegaRoutes.PROACTIVE) },
        RingItem("今日", (tokens?.let { fmtTokens(it) } ?: "—") + (costToday?.takeIf { it.pricedCalls > 0 }?.let { " · " + it.label() } ?: ""), if ((tokens ?: 0) > 0) 1f else 0f, s.accent2, Lx.ChartBar) { nav.navigate(OmegaRoutes.USAGE) },
    )
}

fun fmtTokens(n: Long): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0)
    n >= 1_000 -> "%.1fk".format(n / 1_000.0)
    else -> "$n"
} + " token"

@Composable
private fun LiveCard(title: String, sub: String, stateColor: Color, state: String, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(
        Modifier.padding(horizontal = Hq.Gutter, vertical = 4.dp).fillMaxWidth().clip(Hq.CardShape).background(hqFill(s)).pressable(onClick = onClick).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PebbleFace("Omega", size = 36.dp, state = if (stateColor == s.warn) PebbleState.WAITING else PebbleState.WORKING, color = s.accent2)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = HqType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = HqType.Sub, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Spacer(Modifier.width(8.dp))
        Text(state, style = HqType.Caption.copy(fontWeight = FontWeight.SemiBold), color = stateColor,
            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(stateColor.copy(alpha = 0.14f)).padding(horizontal = 8.dp, vertical = 3.dp))
    }
}

/** A running plan: current step, x/y progress and the live virtual-display thumbnail. */
@Composable
private fun PlanLiveCard(p: Plan, onClick: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val done = p.steps.count { it.status == StepStatus.DONE || it.status == StepStatus.SKIPPED }
    val cur = p.steps.firstOrNull { it.status == StepStatus.RUNNING } ?: p.steps.firstOrNull { it.status == StepStatus.WAITING }
    val waiting = cur?.status == StepStatus.WAITING
    val app = ctx.applicationContext as? MinisApp
    val screens = app?.vdManager?.screens?.value.orEmpty()
    val screen = cur?.let { st -> screens.firstOrNull { it.ordinal == st.display } }
    val frame = screen?.frames?.collectAsState()?.value
    Column(
        Modifier.padding(horizontal = Hq.Gutter, vertical = 4.dp).fillMaxWidth().clip(Hq.CardShape).background(hqFill(s)).pressable(onClick = onClick).padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(p.goal, style = HqType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    (cur?.let { (if (waiting) "等待你确认 · " else "正在：") + it.title } ?: "准备下一步") + " · $done/${p.steps.size} 步",
                    style = HqType.Sub, color = if (waiting) s.warn else s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            if (frame != null) {
                Spacer(Modifier.width(10.dp))
                Image(frame.asImageBitmap(), "虚拟屏画面", Modifier.width(44.dp).aspectRatio(9f / 19.5f).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Crop)
            }
        }
        Spacer(Modifier.height(10.dp))
        Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(s.ink2.copy(alpha = 0.18f))) {
            Box(Modifier.fillMaxWidth(if (p.steps.isEmpty()) 0f else done / p.steps.size.toFloat()).height(4.dp).clip(RoundedCornerShape(2.dp)).background(if (waiting) s.warn else s.accent2))
        }
    }
}

@Composable
internal fun QuietChip(text: String, accent: Boolean = false, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Text(
        text, style = HqType.Caption.copy(fontWeight = FontWeight.SemiBold), color = if (accent) s.accent2 else s.ink2,
        modifier = Modifier.clip(RoundedCornerShape(14.dp)).background(hqFill2(s)).pressable(onClick = onClick).padding(horizontal = 12.dp, vertical = 6.dp),
    )
}

// ───────────────────────── swipe row ─────────────────────────

internal data class SwipeAct(val label: String, val icon: ImageVector, val color: Color, val run: () -> Unit)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun SwipeRow(start: SwipeAct?, end: SwipeAct?, content: @Composable () -> Unit) {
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
                    Modifier.fillMaxSize().padding(horizontal = 16.dp, vertical = 4.dp).clip(RoundedCornerShape(20.dp)).background(act.color.copy(alpha = 0.22f)).padding(horizontal = 20.dp),
                    horizontalArrangement = if (alignStart) Arrangement.Start else Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(act.icon, null, tint = act.color, modifier = Modifier.size(20.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(act.label, style = HqType.Row, color = act.color)
                }
            }
        },
    ) { content() }
}

// ───────────────────────── 任务（伙伴 / 任务） ─────────────────────────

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
    val scheduled by produceState(emptyList<com.openminis.app.scheduled.ScheduledTask>(), refreshing) {
        value = withContext(Dispatchers.IO) {
            runCatching { com.openminis.app.scheduled.ScheduledTaskStore(ctx).all() }.getOrDefault(emptyList())
                .filter { it.enabled && !it.id.startsWith("omegaplan~") }
        }
    }
    val upcoming = remember(scheduled) { scheduled.mapNotNull { t -> runCatching { t.nextTriggerMs() }.getOrNull()?.let { t to it } }.sortedBy { it.second }.take(8) }
    val hm = remember { SimpleDateFormat("M月d日 HH:mm", Locale.CHINA) }

    Column(Modifier.fillMaxSize()) {
        OmegaTabHeader("任务") {
            HqCircle(Lx.MonitorSmartphone, "多屏") { nav.navigate(OmegaRoutes.DISPLAYS) }
            HqCircle(Lx.Plus, "新计划") { haptics.confirm(); newPlan() }
        }
        PullToRefreshBox(
            isRefreshing = refreshing,
            onRefresh = { refreshing = true; scope.launch { queue.prune(); delay(400); refreshing = false } },
            modifier = Modifier.fillMaxSize(),
        ) {
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = omegaBarReserve())) {
                // 伙伴: sub-agents the main AI can call.
                item {
                    HqGroup {
                        HqRow("伙伴", "子智能体，主 AI 可以把活分给它们", icon = Lx.Bot, tint = HqTint.Plum) { nav.navigate(Routes.SUB_AGENTS) }
                        HqRow("定时任务", if (scheduled.isEmpty()) "还没有定时任务" else "${scheduled.size} 个已开启", icon = Lx.Clock, tint = HqTint.Amber) { nav.navigate(Routes.SCHEDULED_TASKS) }
                        HqRow("多屏", "后台虚拟屏，任务在这里跑，不占主屏", icon = Lx.MonitorSmartphone, tint = HqTint.Teal, divider = false) { nav.navigate(OmegaRoutes.DISPLAYS) }
                    }
                }
                if (steps.isEmpty() && active.isEmpty() && recent.isEmpty()) {
                    item {
                        OmegaEmptyState(title = "没有计划", body = "说一个目标，Omega 先拆成步骤给你看，确认后再执行。", action = "新计划", onAction = newPlan)
                    }
                }
                if (steps.isNotEmpty()) item { HqSection("计划队列") }
                itemsIndexed(steps, key = { _, it -> "q" + it.first.id + it.second.id }) { i, (plan, st) ->
                    Box(Modifier.animateItem().staggerIn(i)) {
                        SwipeRow(
                            start = if (st.status == StepStatus.FAILED) SwipeAct("重试", Lx.Refresh, s.accent2) {
                                OmegaPlanner.retry(ctx, plan.id, st.id); OmegaToast.show("已重试「${st.title.take(12)}」", OmegaToastData.Tone.OK)
                            } else null,
                            end = if (plan.state == PlanState.RUNNING) SwipeAct("停止计划", Lx.Close, s.bad) {
                                OmegaPlanner.cancel(ctx, plan.id); OmegaToast.show("已停止「${plan.goal.take(12)}」", OmegaToastData.Tone.WARN)
                            } else null,
                        ) {
                            TaskRowCard(onClick = { nav.navigate(if (plan.state == PlanState.RUNNING) OmegaRoutes.live(plan.id) else OmegaRoutes.plan(id = plan.id)) }) {
                                StatusDot(st.status)
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(st.title, style = HqType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(plan.goal, style = HqType.Sub, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                                Text(stepStatusLabel(st.status) + " · 屏 ${st.display}", style = HqType.Caption, color = if (st.status == StepStatus.WAITING) s.warn else s.ink2)
                            }
                        }
                    }
                }
                if (active.isNotEmpty()) item { HqSection("执行队列") }
                itemsIndexed(active, key = { _, it -> "r" + it.id }) { i, r ->
                    Box(Modifier.animateItem().staggerIn(i)) {
                        SwipeRow(
                            start = null,
                            end = SwipeAct("取消", Lx.Close, s.bad) {
                                OmegaPendingRemoval.hide(r.id)
                                OmegaToast.undo("已取消「${r.goal.take(12)}」", undo = { OmegaPendingRemoval.show(r.id) }, commit = { queue.cancel(r.id); OmegaPendingRemoval.show(r.id) })
                            },
                        ) {
                            TaskRowCard(onClick = { nav.navigate(OmegaRoutes.live()) }) {
                                StatusDot(runStepStatus(r))
                                Spacer(Modifier.width(12.dp))
                                Column(Modifier.weight(1f)) {
                                    Text(r.goal, style = HqType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text(runStateLabel(r.state), style = HqType.Sub, color = s.ink2)
                                }
                            }
                        }
                    }
                }
                if (upcoming.isNotEmpty()) {
                    item { HqSection("接下来", action = "全部", onAction = { nav.navigate(Routes.SCHEDULED_TASKS) }) }
                    item {
                        // Scheduled-task timeline: next fire times, real from the scheduler store.
                        Column(Modifier.padding(horizontal = Hq.Gutter).fillMaxWidth().clip(Hq.GroupShape).background(hqFill(s)).padding(vertical = 8.dp)) {
                            upcoming.forEachIndexed { i, (t, at) ->
                                Row(Modifier.fillMaxWidth().clickable { nav.navigate(Routes.SCHEDULED_TASKS) }.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                                    Column(Modifier.width(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                                        Box(Modifier.width(1.5.dp).height(12.dp).background(if (i == 0) Color.Transparent else s.edge))
                                        Box(Modifier.size(9.dp).clip(CircleShape).background(if (i == 0) s.accent2 else s.ink2.copy(alpha = 0.6f)))
                                        Box(Modifier.width(1.5.dp).height(28.dp).background(if (i == upcoming.lastIndex) Color.Transparent else s.edge))
                                    }
                                    Spacer(Modifier.width(10.dp))
                                    Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                        Text(t.label.ifBlank { t.prompt.take(24) }, style = HqType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        Text(hm.format(Date(at)) + " · " + relTime(at), style = HqType.Sub, color = s.ink2)
                                    }
                                }
                            }
                        }
                    }
                }
                if (recent.isNotEmpty()) item { HqSection("最近计划") }
                itemsIndexed(recent, key = { _, it -> "p" + it.id }) { i, p ->
                    Box(Modifier.animateItem().staggerIn(i)) {
                        SwipeRow(
                            start = if (p.state == PlanState.FAILED) SwipeAct("重试", Lx.Refresh, s.accent2) { retryPlan(ctx, p) } else null,
                            end = SwipeAct("删除", Lx.Trash, s.bad) {
                                OmegaPendingRemoval.hide(p.id)
                                OmegaToast.undo("已删除计划", undo = { OmegaPendingRemoval.show(p.id) }, commit = { OmegaPlanner.delete(ctx, p.id); OmegaPendingRemoval.show(p.id) })
                            },
                        ) {
                            TaskRowCard(onClick = { nav.navigate(OmegaRoutes.plan(id = p.id)) }, modifier = Modifier.omegaShared("plan-${p.id}")) {
                                Column(Modifier.weight(1f)) {
                                    Text(p.goal, style = HqType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${planStateLabel(p.state)} · ${p.steps.size} 步", style = HqType.Sub, color = if (p.state == PlanState.FAILED) s.bad else s.ink2)
                                }
                                Icon(Lx.ChevronRight, null, tint = s.ink2)
                            }
                        }
                    }
                }
            }
        }
    }
}

fun relTime(at: Long, now: Long = System.currentTimeMillis()): String {
    val d = at - now
    val m = kotlin.math.abs(d) / 60_000
    val txt = when { m < 1 -> "现在"; m < 60 -> "$m 分钟"; m < 60 * 24 -> "${m / 60} 小时"; else -> "${m / 60 / 24} 天" }
    return if (m < 1) txt else if (d > 0) "$txt 后" else "$txt 前"
}

fun stepStatusLabel(st: StepStatus): String = when (st) {
    StepStatus.RUNNING -> "执行中"; StepStatus.WAITING -> "等待你确认"; StepStatus.DONE -> "完成"
    StepStatus.FAILED -> "失败"; StepStatus.SKIPPED -> "跳过"; StepStatus.PENDING -> "排队中"
}

internal fun retryPlan(ctx: android.content.Context, p: Plan) {
    val failed = p.steps.filter { it.status == StepStatus.FAILED }
    if (failed.isEmpty()) { OmegaPlanner.start(ctx, p.id) } else failed.forEach { OmegaPlanner.retry(ctx, p.id, it.id) }
    OmegaToast.show("已重试「${p.goal.take(12)}」", OmegaToastData.Tone.OK)
}

@Composable
internal fun TaskRowCard(onClick: (() -> Unit)?, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit) {
    val s = LocalOmegaSkin.current
    Row(
        Modifier.padding(horizontal = Hq.Gutter, vertical = 4.dp).fillMaxWidth().then(modifier).clip(RoundedCornerShape(20.dp))
            .background(hqFill(s))
            .then(if (onClick != null) Modifier.pressable(onClick = onClick) else Modifier)
            .padding(14.dp),
        verticalAlignment = Alignment.CenterVertically,
        content = content,
    )
}

internal fun runStepStatus(r: TaskRun): StepStatus = when (r.state) {
    TaskRunState.RUNNING -> StepStatus.RUNNING
    TaskRunState.HELD -> StepStatus.WAITING
    TaskRunState.FAILED -> StepStatus.FAILED
    else -> StepStatus.PENDING
}

internal fun runStateLabel(st: TaskRunState): String = when (st) {
    TaskRunState.RUNNING -> "执行中"
    TaskRunState.HELD -> "已暂停 · 等你"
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

// ───────────────────────── 我 ─────────────────────────

@Composable
private fun MeTab(nav: NavController) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val autonomy by OmegaControl.autonomyFlow.collectAsState()
    val skin by OmegaPrefs.skin.collectAsState()
    val bar by OmegaBarPrefs.style.collectAsState()
    val providers = remember { runCatching { (ctx.applicationContext as? MinisApp)?.providerRepositoryOrNull?.instances?.size ?: 0 }.getOrDefault(0) }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = omegaBarReserve())) {
        item { OmegaTabHeader("我") }
        item {
            Row(Modifier.padding(horizontal = Hq.Gutter, vertical = 4.dp).fillMaxWidth().clip(Hq.CardShape).background(hqFill(s)).pressable { nav.navigate(Routes.SOUL) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                PebbleFace("Omega", size = 52.dp, color = s.accent2)
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text("Omega", style = HqType.Title, color = s.ink)
                    Text("人格、说话方式与记忆", style = HqType.Sub, color = s.ink2)
                }
                Icon(Lx.ChevronRight, null, tint = s.ink2)
            }
        }
        item { HqSection("Omega") }
        item {
            HqGroup {
                HqRow("控制与授权", "自治等级、确认开关、Shizuku 一项项授权", icon = Lx.ShieldCheck, tint = HqTint.Green, value = listOf("建议", "半自动", "全自动")[autonomy.coerceIn(0, 2)]) { nav.navigate(OmegaRoutes.CONTROL) }
                HqRow("主动引擎", "什么时候主动提醒你、替你做事", icon = Lx.Sparkles, tint = HqTint.Amber) { nav.navigate(OmegaRoutes.PROACTIVE) }
                HqRow("活动", "Omega 做过的每一步和原因", icon = Lx.Activity, tint = HqTint.Teal) { nav.navigate(OmegaRoutes.ACTIVITY) }
                HqRow("路由", "按任务自动挑模型、出错自动换", icon = Lx.Route, tint = HqTint.Blue) { nav.navigate(OmegaRoutes.ROUTER) }
                HqRow("用量", "每天、每个模型用了多少", icon = Lx.ChartBar, tint = HqTint.Slate, divider = false) { nav.navigate(OmegaRoutes.USAGE) }
            }
        }
        item { HqSection("模型") }
        item {
            HqGroup {
                HqRow("服务商", "API Key、一键登录", icon = Lx.KeyRound, tint = HqTint.Rust, value = "$providers 个") { nav.navigate(Routes.PROVIDER_LIST) }
                HqRow("magpie 网关", "本机或 VPS 模型网关", icon = Lx.Waypoints, tint = HqTint.Blue) { nav.navigate(OmegaRoutes.MAGPIE) }
                HqRow("AI 网关", "账号池健康与修复", icon = Lx.Network, tint = HqTint.Teal) { nav.navigate(com.openminis.app.mibot.gateway.GatewayRoutes.GATEWAY) }
                HqRow("模型组", "别名、出错时换哪个、轮流用", icon = Lx.Layers, tint = HqTint.Blue, divider = false) { nav.navigate(Routes.MODEL_GROUPS) }
            }
        }
        item { HqSection("能力") }
        item {
            HqGroup {
                HqRow("记忆", "Omega 记住的事，按主题", icon = Lx.Brain, tint = HqTint.Plum) { nav.navigate(OmegaRoutes.MEMORY_TOPICS) }
                HqRow("技能", "教 Omega 做特定的事", icon = Lx.Zap, tint = HqTint.Amber) { nav.navigate(Routes.SKILLS) }
                HqRow("工具服务器（MCP）", "接入外部工具", icon = Lx.Plug, tint = HqTint.Slate) { nav.navigate(Routes.MCP) }
                HqRow("工具开关", "浏览器、提问卡片等内置工具", icon = Lx.Wrench, tint = HqTint.Slate) { nav.navigate(Routes.AGENT_TOOLS) }
                HqRow("伙伴", "子智能体，主 AI 可以把活分给它们", icon = Lx.Bot, tint = HqTint.Plum) { nav.navigate(com.openminis.app.ui.glass.GlassRoutes.BOTS) }
                HqRow("插件", "给 Omega 加新能力", icon = Lx.Puzzle, tint = HqTint.Plum) { nav.navigate(com.openminis.app.mibot.plugins.PluginRoutes.MARKET) }
                HqRow("应用接入", "哪些应用允许 Agent 操作", icon = Lx.Apps, tint = HqTint.Green) { nav.navigate(OmegaRoutes.APP_ACCESS) }
                HqRow("多屏", "后台虚拟屏", icon = Lx.MonitorSmartphone, tint = HqTint.Teal, divider = false) { nav.navigate(OmegaRoutes.DISPLAYS) }
            }
        }
        item { HqSection("语音") }
        item {
            HqGroup {
                HqRow("语音", "本机离线识别和朗读，唤醒词「你好 Omega」", icon = Lx.Mic, tint = HqTint.Rose, divider = false) { nav.navigate(OmegaRoutes.VOICE) }
            }
        }
        item { HqSection("账号") }
        item {
            HqGroup {
                HqRow("账号台账", "AI 服务的登录与密钥", icon = Lx.Wallet, tint = HqTint.Rust) { nav.navigate(com.openminis.app.mibot.vault.VaultRoutes.LIST) }
                HqRow("邮箱台账", "临时邮箱与验证码", icon = Lx.Mail, tint = HqTint.Blue) { com.openminis.app.mibot.mail.MailRoutes.pendingTab = "全部"; nav.navigate(com.openminis.app.mibot.mail.MailRoutes.LEDGER) }
                HqRow("AI 邮箱", "能发信的邮箱与发信记录", icon = Lx.Mail, tint = HqTint.Teal, divider = false) { com.openminis.app.mibot.mail.MailRoutes.pendingTab = "AI 邮箱"; nav.navigate(com.openminis.app.mibot.mail.MailRoutes.LEDGER) }
            }
        }
        item { HqSection("手机") }
        item {
            HqGroup {
                HqRow("权限一览", "已授予什么、各自用来做什么", icon = Lx.ShieldCheck, tint = HqTint.Green) { nav.navigate(com.openminis.app.mibot.settings.CapRoutes.PAGE) }
                val pentest by com.omegabot.core.PentestScope.state.collectAsState()
                HqRow("授权渗透", "登记目标和授权编号后，安全工具只对该目标开放", icon = Lx.Crosshair, tint = HqTint.Rust,
                    value = if (pentest != null) "进行中" else "未开启") { nav.navigate(OmegaRoutes.PENTEST) }
                HqRow("后台运行", "电池优化与自启动，防止任务被系统暂停", icon = Lx.BatteryFull, tint = HqTint.Amber) { nav.navigate(Routes.BACKGROUND) }
                HqRow("侧边栏", "从屏幕边缘拉出快捷操作", icon = Lx.PanelBottom, tint = HqTint.Slate, divider = false) { nav.navigate(OmegaRoutes.SIDEBAR) }
            }
        }
        item { HqSection("外观") }
        item {
            HqGroup {
                HqRow("皮肤", null, icon = Lx.Palette, tint = HqTint.Rose, value = skin.name) { nav.navigate(OmegaRoutes.APPEARANCE) }
                HqRow("底栏样式", null, icon = Lx.PanelBottom, tint = HqTint.Slate, value = bar.label) { nav.navigate(OmegaRoutes.BAR_STYLE) }
                HqRow("字体、语言与显示", "字号、界面语言、显示密度", icon = Lx.TextFields, tint = HqTint.Slate) { nav.navigate(Routes.APPEARANCE) }
                HqRow("审美与表达", "Omega 的品味准则", icon = Lx.Brush, tint = HqTint.Plum, divider = false) { nav.navigate(OmegaRoutes.TASTE) }
            }
        }
        item { HqSection("诊断与关于") }
        item {
            HqGroup {
                HqRow("诊断", "日志、自检与上报", icon = Lx.Troubleshoot, tint = HqTint.Slate) { nav.navigate(com.openminis.app.mibot.settings.DiagnosticsRoutes.DIAGNOSTICS) }
                HqRow("导出启动记录", "手机助手等的启动日志，发给开发者排查", icon = Lx.Feedback, tint = HqTint.Slate) {
                    if (!com.omegabot.diag.OmegaDiagLog.export(ctx)) OmegaToast.show("导出失败", OmegaToastData.Tone.BAD)
                }
                HqRow("反馈问题", null, icon = Lx.Feedback, tint = HqTint.Gray) { com.openminis.app.ui.glass.ForkBugReport.open(ctx) }
                HqRow("新手引导", "模型、Shizuku、权限一步步配好", icon = Lx.Footprints, tint = HqTint.Green) { nav.navigate(OmegaRoutes.ONBOARDING) }
                HqRow("关于 Omega", "版本与更新", icon = Lx.Info, tint = HqTint.Gray) { nav.navigate(Routes.ABOUT) }
                HqRow("开源许可", "第三方组件与模型的许可和署名", icon = Lx.Book, tint = HqTint.Gray, divider = false) { nav.navigate(OmegaRoutes.LICENSES) }
            }
        }
        item {
            HqAdvanced("高级 · 运行环境与网络") {
                HqGroup {
                    HqRow("沙箱与运行环境", "Omega 自带的 Linux 环境：装软件、跑脚本、出问题时重置", icon = Lx.Box, tint = HqTint.Slate) { nav.navigate(com.openminis.app.mibot.sandbox.SandboxRoutes.SANDBOX) }
                    HqRow("终端", "直接在 Linux 环境里输入命令", icon = Lx.SquareTerminal, tint = HqTint.Slate) { nav.navigate(Routes.terminal()) }
                    HqRow("文件", "浏览 Linux 环境里的文件", icon = Lx.Folder, tint = HqTint.Slate) { com.openminis.app.ui.navigation.openRootfsFiles(ctx, nav) }
                    HqRow("网络路由", "哪些请求走代理、哪些直连", icon = Lx.Globe, tint = HqTint.Blue) { nav.navigate(Routes.NETWORK) }
                    HqRow("Tailscale", "把手机接入你自己的私有网络，远程访问电脑或服务器", icon = Lx.Globe, tint = HqTint.Blue) { nav.navigate(Routes.NETWORK_TAILSCALE) }
                    HqRow("代理", "给模型请求和网页设置代理", icon = Lx.Globe, tint = HqTint.Blue) { nav.navigate(Routes.NETWORK_PROXIES) }
                    HqRow("存储与备份", "导出、恢复对话和设置；清理空间", icon = Lx.HardDrive, tint = HqTint.Slate, divider = false) { nav.navigate(Routes.BACKUP) }
                }
            }
        }
    }
}

/** One grouped list row (title, optional plain-Chinese subtitle, chevron, tinted icon tile). */
data class OmegaRowSpec(
    val title: String, val sub: String? = null, val trailing: String? = null, val danger: Boolean = false,
    val icon: ImageVector? = null, val tint: Color = HqTint.Slate, val onClick: () -> Unit,
)

/** Borderless HQ group of rows: the one list style every Omega page uses. */
@Composable
fun OmegaRowGroup(rows: List<OmegaRowSpec>, modifier: Modifier = Modifier) {
    HqGroup(modifier) {
        rows.forEachIndexed { i, r ->
            HqRow(r.title, r.sub, icon = r.icon ?: omegaAutoIcon(r.title), tint = if (r.icon != null) r.tint else omegaAutoTint(r.title), value = r.trailing, danger = r.danger, divider = i < rows.lastIndex, onClick = r.onClick)
        }
    }
}

/** Icon for a settings row by its title, so every OmegaRowGroup gets a tile without per-call wiring. */
fun omegaAutoIcon(title: String): ImageVector = when {
    "服务商" in title -> Lx.KeyRound
    "magpie" in title || "网关" in title -> Lx.Waypoints
    "模型组" in title -> Lx.Layers
    "自治" in title || "授权" in title || "权限" in title -> Lx.ShieldCheck
    "账号" in title -> Lx.Wallet
    "邮箱" in title -> Lx.Mail
    "伙伴" in title || "子代理" in title -> Lx.Bot
    "人格" in title -> Lx.Face
    "技能" in title -> Lx.Zap
    "记忆" in title -> Lx.Brain
    "MCP" in title -> Lx.Plug
    "工具" in title -> Lx.Wrench
    "定时" in title -> Lx.Clock
    "插件" in title -> Lx.Puzzle
    "虚拟屏" in title || "多屏" in title -> Lx.MonitorSmartphone
    "后台" in title -> Lx.BatteryFull
    "沙箱" in title || "运行环境" in title -> Lx.Box
    "终端" in title -> Lx.SquareTerminal
    "文件" in title -> Lx.Folder
    "网络" in title || "Tailscale" in title || "代理" in title -> Lx.Globe
    "备份" in title || "存储" in title -> Lx.HardDrive
    "背景" in title || "主题" in title || "外观" in title -> Lx.Palette
    "字体" in title || "语言" in title -> Lx.TextFields
    "诊断" in title -> Lx.Troubleshoot
    "反馈" in title -> Lx.Feedback
    "关于" in title -> Lx.Info
    "动态" in title -> Lx.DynamicFeed
    "点子" in title -> Lx.Lightbulb
    "群聊" in title -> Lx.Users
    "语音" in title -> Lx.Mic
    "引导" in title -> Lx.Footprints
    "设置" in title -> Lx.Settings
    else -> Lx.Circle
}

fun omegaAutoTint(title: String): Color = when (omegaAutoIcon(title)) {
    Lx.KeyRound, Lx.Wallet -> HqTint.Rust
    Lx.Waypoints, Lx.Globe, Lx.Layers -> HqTint.Blue
    Lx.ShieldCheck, Lx.Footprints -> HqTint.Green
    Lx.Bot, Lx.Brain, Lx.Puzzle -> HqTint.Plum
    Lx.Zap, Lx.Clock, Lx.Lightbulb -> HqTint.Amber
    Lx.MonitorSmartphone, Lx.DynamicFeed -> HqTint.Teal
    Lx.Palette -> HqTint.Rose
    else -> HqTint.Slate
}
