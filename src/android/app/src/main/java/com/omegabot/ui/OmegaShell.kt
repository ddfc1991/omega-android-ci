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
import androidx.compose.runtime.CompositionLocalProvider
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
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.foundation.border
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
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import com.omegabot.core.OmegaEngine
import kotlinx.coroutines.flow.first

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
    /** [omegabot 1.0.4] 诊断 › 语音自检. */
    const val VOICE_TEST = "omega_voice_test"
    /** [omegabot 1.0.8] 功能自检, 无障碍开启引导, 权限与自动化 hub, 连接电脑. */
    const val SELF_CHECK = "omega_self_check"
    const val A11Y_GUIDE = "omega_a11y_guide"
    const val PERMS_HUB = "omega_perms_hub"
    const val PC_LINK = "omega_pc_link"
    /** [omegabot 1.0.4] The stock pages behind the restyled 人格 / 技能 / 记忆 / MCP (高级). */
    const val LEGACY_SOUL = "omega_legacy_soul"
    const val LEGACY_SKILLS = "omega_legacy_skills"
    const val LEGACY_MEMORY = "omega_legacy_memory"
    const val LEGACY_MCP = "omega_legacy_mcp"
    /** [omegabot 1.0.10] 动态 feed and the 沙箱 page (home tiles). */
    const val FEED = "omega_feed"
    const val SANDBOX_PAGE = "omega_sandbox_page"
    /** [omegabot 1.0.11] 拒答记录 + 过度拒答自检. */
    const val REFUSALS = "omega_refusals"
    /** [omegabot 1.0.11] 自定义提示层 (positive / negative prompt layers, one-tap undo). */
    const val SELF_LAYERS = "omega_self_layers"
    const val PLAN = "omega_plan?goal={goal}&id={id}"
    fun plan(goal: String? = null, id: String? = null) = "omega_plan?goal=${android.net.Uri.encode(goal.orEmpty())}&id=${id.orEmpty()}"
}

/** Ids hidden while their delete / cancel waits behind an undo toast. */
private object OmegaPendingRemoval {
    val ids = MutableStateFlow<Set<String>>(emptySet())
    fun hide(id: String) = ids.update { it + id }
    fun show(id: String) = ids.update { it - id }
}

/**
 * [omegabot 1.0.6] Back to the home for 任务 / 设备 / 我的 when there is no tab bar
 * (OpenBot layout: they open from the sidebar). Null while the tab bar is shown.
 */
val LocalOmegaTabBack = androidx.compose.runtime.staticCompositionLocalOf<(() -> Unit)?> { null }

/** Height the floating nav bar takes above the system bar (content pads by this). */
val OmegaNavBarHeight = 86.dp

/** CI / debug: open the drawer (and optionally a row's menu) or the engine sheet on launch. */
object OmegaShellDebug {
    val openDrawer = MutableStateFlow(false)
    val openEngine = MutableStateFlow(false)
    val menuForFirstRow = MutableStateFlow(false)
    /** Navigate to this route once the shell is up (CI gallery). */
    val route = MutableStateFlow<String?>(null)
    /** 外观 opens scrolled to this section (icons | size | nav | chat). */
    val appearanceAnchor = MutableStateFlow<String?>(null)
    /** [omegabot 1.0.5] Open the newest chat (CI gallery: the OpenBot-style chat screen). */
    val openChat = MutableStateFlow(false)
}

/**
 * [omegabot 1.0.4] Omega home shell: four bottom destinations
 * (对话 · 任务 · 设备 · 我的, see [OmegaTabs]) under one floating bar in the
 * user's chosen skin. 对话 is the real chat (drawer + model selector +
 * engine orb); the session drawer and the engine sheet overlay everything,
 * nav bar included. Other screens reach a tab through [navigateToOmegaTab].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun OmegaShell(nav: NavController) {
    val ctx = LocalContext.current
    var tab by rememberSaveable { mutableIntStateOf(OmegaTabs.CHAT) }
    val reduce = LocalReduceMotion.current
    var drawer by rememberSaveable { mutableStateOf(false) }
    var engineSheet by rememberSaveable { mutableStateOf(false) }
    var postOpen by rememberSaveable { mutableStateOf(false) }
    BackHandler(enabled = tab != OmegaTabs.CHAT && !drawer) { tab = OmegaTabs.CHAT }
    BackHandler(enabled = postOpen) { postOpen = false }
    // [omegabot 1.0.5] 对话 = home list ⇄ chat (OpenBot layout); back from a chat returns to the list.
    val inChat by OmegaHomeChat.inChat.collectAsState()
    BackHandler(enabled = tab == OmegaTabs.CHAT && inChat && !drawer && !engineSheet) { OmegaHomeChat.showHome() }
    val dbgChat by OmegaShellDebug.openChat.collectAsState()
    LaunchedEffect(dbgChat) {
        if (!dbgChat) return@LaunchedEffect
        val app = ctx.applicationContext as? MinisApp
        val id = runCatching { app?.chatRepositoryOrNull?.dao?.observeSessionsSorted()?.first()?.firstOrNull { !it.isChild && sessionKind(it) == SessionKind.CHAT }?.id }.getOrNull()
        tab = OmegaTabs.CHAT
        if (id != null) OmegaHomeChat.open(id) else OmegaHomeChat.newChat()
        OmegaShellDebug.openChat.value = false
    }
    LaunchedEffect(Unit) {
        OmegaPlanner.init(ctx); ProactiveEngine.init(ctx); OmegaEngine.init(ctx)
        if (OmegaOnboarding.shouldShow(ctx)) nav.navigate(OmegaRoutes.ONBOARDING) { launchSingleTop = true }
    }
    LaunchedEffect(Unit) {
        OmegaShellState.requested.collect { req -> if (req != null) { tab = req; OmegaShellState.consume() } }
    }
    val dbgDrawer by OmegaShellDebug.openDrawer.collectAsState()
    val dbgEngine by OmegaShellDebug.openEngine.collectAsState()
    LaunchedEffect(dbgDrawer) { if (dbgDrawer) { tab = OmegaTabs.CHAT; drawer = true; OmegaShellDebug.openDrawer.value = false } }
    val dbgRoute by OmegaShellDebug.route.collectAsState()
    LaunchedEffect(dbgRoute) {
        val r = dbgRoute ?: return@LaunchedEffect
        // Navigate BEFORE clearing: clearing changes this effect's key and would cancel the delay.
        kotlinx.coroutines.delay(600)
        runCatching { nav.navigate(r) { launchSingleTop = true } }
        OmegaShellDebug.route.value = null
    }
    LaunchedEffect(dbgEngine) { if (dbgEngine) { tab = OmegaTabs.CHAT; engineSheet = true; OmegaShellDebug.openEngine.value = false } }
    androidx.compose.runtime.remember(ctx) { OmegaNavPrefs.init(ctx); OmegaNavPrefs.initTabBar(ctx); OmegaSessionMeta.init(ctx); 0 }
    val navStyle by OmegaNavPrefs.style.collectAsState()
    // [omegabot 1.0.6] OpenBot layout: no bottom tab bar unless 外观 turns it back on.
    val tabBar by OmegaNavPrefs.tabBar.collectAsState()
    val barInset = if (tabBar) OmegaNavBarHeight else 0.dp
    val badges by OmegaNavBadges.counts.collectAsState()
    val plansForBadge by OmegaPlanner.plans.collectAsState()
    val runsForBadge by remember { TaskRunQueue.get(ctx) }.runs.collectAsState()
    LaunchedEffect(plansForBadge, runsForBadge) {
        val waiting = plansForBadge.sumOf { p -> p.steps.count { it.status == StepStatus.WAITING || it.status == StepStatus.FAILED } }
        val runs = runsForBadge.count { it.state == TaskRunState.HELD || it.state == TaskRunState.FAILED }
        OmegaNavBadges.set(OmegaTabs.TASKS, waiting + runs)
    }
    val realId by OmegaHomeChat.realId.collectAsState()
    val homeSid by OmegaHomeChat.sessionId.collectAsState()
    val imeOpen = WindowInsets.isImeVisible
    val menuDemo by OmegaShellDebug.menuForFirstRow.collectAsState()
    var firstRowId by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(menuDemo) {
        if (menuDemo) {
            val app = ctx.applicationContext as? MinisApp
            firstRowId = runCatching { app?.chatRepositoryOrNull?.dao?.observeSessionsSorted()?.first()?.firstOrNull { !it.isChild && sessionKind(it) == SessionKind.CHAT }?.id }.getOrNull()
        } else firstRowId = null
    }

    val skin = LocalOmegaSkin.current
    val drawerP by androidx.compose.animation.core.animateFloatAsState(
        if (drawer) 1f else 0f, if (reduce) tween(0) else tween(if (drawer) 260 else 220), label = "drawerPush",
    )
    androidx.compose.foundation.layout.BoxWithConstraints(Modifier.fillMaxSize().background(omegaCanvasColor(skin).let { if (it == Color.Black) Color(0xFF0B0B0D) else it })) {
    // [omegabot 1.0.6] OpenBot drawer: the page slides right as a rounded card next to the menu.
    val drawerW = (maxWidth * 0.84f).coerceAtMost(360.dp)
    val density = androidx.compose.ui.platform.LocalDensity.current
    val drawerWpx = with(density) { drawerW.toPx() }
    val cardR = with(density) { 30.dp.toPx() }
    Box(
        Modifier.fillMaxSize().graphicsLayer {
            translationX = drawerWpx * drawerP
            if (drawerP > 0f) { shape = RoundedCornerShape((cardR * drawerP).coerceAtLeast(0f)); clip = true }
        }.then(if (drawerP > 0f) Modifier.border((0.8f * drawerP).dp, skin.edge.copy(alpha = 0.9f), RoundedCornerShape(30.dp * drawerP)) else Modifier),
    ) {
    CompositionLocalProvider(LocalOmegaTabBack provides (if (tabBar) null else ({ tab = OmegaTabs.CHAT }))) {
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
                OmegaTabs.CHAT -> OmegaChatHomeTab(nav, bottomInset = barInset, onOpenDrawer = { drawer = true }, onOpenEngine = { engineSheet = true }, onTab = { tab = it })
                OmegaTabs.TASKS -> TasksTab(nav)
                OmegaTabs.DEVICES -> OmegaDisplaysTab(nav)
                else -> OmegaMeTab(nav, barInset)
            }
        }
    }
        OmegaPostPanel(
            visible = postOpen,
            onDismiss = { postOpen = false },
            onPost = { text ->
                postOpen = false
                tab = OmegaTabs.CHAT
                OmegaHomeChat.newChat(prefillText = text)
                OmegaToast.show("已放进对话框，确认后发送", OmegaToastData.Tone.OK)
            },
        )
        AnimatedVisibility(
            // [omegabot 1.0.5] No tab bar inside a chat (OpenBot chat screen: back button + composer).
            visible = tabBar && !imeOpen && !(tab == OmegaTabs.CHAT && inChat),
            enter = fadeIn(tween(160)), exit = fadeOut(tween(100)),
            modifier = Modifier.align(Alignment.BottomCenter),
        ) {
            OmegaNavBar(
                style = navStyle, items = OmegaTabs.items, selected = tab, onSelect = { postOpen = false; tab = it }, badges = badges,
                postOpen = postOpen, onPostOpen = { postOpen = it },
                modifier = if (navStyle == OmegaNavStyle.OPENBOT) Modifier else Modifier.navigationBarsPadding().padding(bottom = 10.dp),
            )
        }
    } // page card
        OmegaDrawer(
            visible = drawer,
            onClose = { drawer = false },
            currentId = realId ?: homeSid,
            onOpen = { id -> tab = OmegaTabs.CHAT; OmegaHomeChat.open(id) },
            onNewChat = { tab = OmegaTabs.CHAT; OmegaHomeChat.newChat() },
            onSkills = { nav.navigate(Routes.SKILLS) },
            onSettings = { tab = OmegaTabs.ME },
            onHome = { tab = OmegaTabs.CHAT; OmegaHomeChat.showHome() },
            onTab = { tab = it },
            onRoute = { r -> runCatching { nav.navigate(r) { launchSingleTop = true } } },
            demoMenuFor = firstRowId,
            width = drawerW,
        )
    }
    if (engineSheet) {
        OmegaEngineSheet(
            onDismiss = { engineSheet = false },
            onOpenSession = { id -> tab = OmegaTabs.CHAT; OmegaHomeChat.open(id) },
            onConfigureModel = { nav.navigate(Routes.PROVIDER_LIST) },
        )
    }
}

/** Large title for a tab root. No subtitle: the title says it. */
@Composable
fun OmegaTabHeader(title: String, actions: @Composable () -> Unit = {}) {
    val s = LocalOmegaSkin.current
    val back = LocalOmegaTabBack.current
    Row(Modifier.fillMaxWidth().statusBarsPadding().padding(start = if (back != null) 14.dp else 24.dp, end = 16.dp, top = 14.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        if (back != null) { OmegaRoundButton(OmegaIcons.chevLeft, "返回", onClick = back); Spacer(Modifier.width(12.dp)) }
        Text(title, style = OmegaType.Hero, color = s.ink, modifier = Modifier.weight(1f))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) { actions() }
    }
}

private val appScope = MainScope()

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
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = OmegaNavBarHeight + 60.dp)) {
                if (steps.isEmpty() && active.isEmpty() && recent.isEmpty()) {
                    item {
                        // [omegabot 1.0.7] Illustrated empty state + CTA.
                        OmegaIllustratedEmpty(
                            title = "还没有任务",
                            body = "说一个目标，Omega 先拆成步骤给你看，确认后再执行。也可以在对话里说「每天早上 8 点提醒我…」建定时任务。",
                            cta = "新建计划",
                            onCta = newPlan,
                            badge = OmegaIcons.tasks,
                            faceShape = OmegaBlobShape.CLOUD,
                            faceColor = androidx.compose.ui.graphics.Color(0xFF6D7CF5),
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
