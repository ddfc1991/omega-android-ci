package com.omegabot.ui

import androidx.compose.animation.togetherWith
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.omegabot.core.OmegaEngine
import com.openminis.app.MinisApp
import com.openminis.app.tools.AgentToolSwitch
import com.openminis.app.ui.navigation.Routes
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Calendar
import java.util.UUID

/** What the chat's top bar needs to show the model selector. */
data class OmegaChatModelInfo(val label: String, val noModel: Boolean, val openPicker: () -> Unit)

/**
 * [omegabot 1.0.4] Hooks that turn the stock ChatScreen into the Omega 对话
 * tab (mockups 01 / 02): the Omega top bar replaces the app bar, the greeting
 * and suggestion cards fill an empty chat, a compact activity pill sits above
 * the composer, and the composer clears the floating nav bar.
 */
@Stable
class OmegaChatHooks(
    val topBar: @Composable (OmegaChatModelInfo) -> Unit,
    val emptyState: @Composable (fill: (String) -> Unit) -> Unit,
    val aboveComposer: @Composable () -> Unit,
    val bottomInset: Dp,
    val onCurrentSession: (String) -> Unit,
)

/**
 * Which conversation the 对话 tab shows. Process-wide, so switching tabs or
 * opening a page on top keeps the conversation in place. A fresh tab opens on
 * a new draft ("__new__…"); the drawer and the engine sheet open sessions here.
 */
object OmegaHomeChat {
    private fun draft() = "__new__" + UUID.randomUUID()
    private val _sessionId = MutableStateFlow(draft())
    val sessionId: StateFlow<String> = _sessionId.asStateFlow()
    private val _realId = MutableStateFlow<String?>(null)
    /** The persisted id of the shown chat (a draft gets one on its first message). */
    val realId: StateFlow<String?> = _realId.asStateFlow()
    private val _prefill = MutableStateFlow<String?>(null)
    val prefill: StateFlow<String?> = _prefill.asStateFlow()

    private val _inChat = MutableStateFlow(false)
    /** [omegabot 1.0.5] true = the chat is on screen; false = the OpenBot-style home list. */
    val inChat: StateFlow<Boolean> = _inChat.asStateFlow()

    fun open(id: String) { _sessionId.value = id; _realId.value = id; _inChat.value = true }
    fun newChat(prefillText: String? = null) { _sessionId.value = draft(); _realId.value = null; _prefill.value = prefillText; _inChat.value = true }
    /** Back to the home list; the next chat starts as a fresh draft unless one is opened. */
    fun showHome() { _inChat.value = false; _sessionId.value = draft(); _realId.value = null }
    fun onCurrent(id: String) { if (!id.startsWith("__new__") && _realId.value != id) _realId.value = id }
    fun consumePrefill(): String? = _prefill.value.also { _prefill.value = null }
    /** A deleted session must not stay on screen (or be re-opened by a stale id). */
    fun onDeleted(ids: Collection<String>) { if (_realId.value in ids || _sessionId.value in ids) newChat() }
}

private fun greeting(): String = when (Calendar.getInstance().get(Calendar.HOUR_OF_DAY)) {
    in 5..10 -> "早上好"
    in 11..12 -> "中午好"
    in 13..17 -> "下午好"
    else -> "晚上好"
}

/** The 对话 tab: the real chat (messages stream in place) inside the Omega frame. */
@Composable
fun OmegaChatHomeTab(nav: NavController, bottomInset: Dp, onOpenDrawer: () -> Unit, onOpenEngine: () -> Unit, onTab: (Int) -> Unit = {}) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as? MinisApp
    val chatRepo = app?.chatRepositoryOrNull
    val provRepo = app?.providerRepositoryOrNull
    val sid0 by OmegaHomeChat.sessionId.collectAsState()
    val inChat by OmegaHomeChat.inChat.collectAsState()
    // [omegabot 1.0.7] Home ⇄ chat is a shared-axis X transition. The chat that is leaving keeps
    // its own session id while it slides out (showHome() already swapped in a fresh draft id).
    val lastSid = remember { androidx.compose.runtime.mutableStateOf(sid0) }
    if (inChat && lastSid.value != sid0) lastSid.value = sid0
    val reduce = LocalReduceMotion.current
    androidx.compose.animation.AnimatedContent(
        targetState = inChat,
        transitionSpec = {
            if (reduce) androidx.compose.animation.EnterTransition.None togetherWith androidx.compose.animation.ExitTransition.None
            else if (targetState) (androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(300)) { it / 8 } +
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 60))) togetherWith
                (androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(240)) { -it / 16 } +
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)))
            else (androidx.compose.animation.slideInHorizontally(androidx.compose.animation.core.tween(300)) { -it / 16 } +
                androidx.compose.animation.fadeIn(androidx.compose.animation.core.tween(220, delayMillis = 60))) togetherWith
                (androidx.compose.animation.slideOutHorizontally(androidx.compose.animation.core.tween(240)) { it / 8 } +
                    androidx.compose.animation.fadeOut(androidx.compose.animation.core.tween(140)))
        },
        label = "omegaHomeChat",
    ) { chat ->
        if (!chat) OmegaAgentHome(nav, bottomInset = bottomInset, onOpenDrawer = onOpenDrawer, onOpenEngine = onOpenEngine, onTab = onTab)
        else OmegaChatContent(nav, lastSid.value, onOpenDrawer, onOpenEngine)
    }
}

@Composable
private fun OmegaChatContent(nav: NavController, sid: String, onOpenDrawer: () -> Unit, onOpenEngine: () -> Unit) {
    remember(sid) { OmegaEnterMemo.arm(); 0 }
    val ctx = LocalContext.current
    val app = ctx.applicationContext as? MinisApp
    val chatRepo = app?.chatRepositoryOrNull
    val provRepo = app?.providerRepositoryOrNull
    // [omegabot 1.0.5] Inside a chat the shell hides the tab bar, so the composer sits on the system bar.
    val hooks = remember {
        OmegaChatHooks(
            topBar = { info -> OmegaChatTopBarOB(info, onBack = { OmegaHomeChat.showHome() }, onOpenEngine = onOpenEngine, onNewChat = { OmegaHomeChat.newChat() }, onConfigure = { nav.navigate(Routes.PROVIDER_LIST) }) },
            emptyState = { fill -> OmegaChatEmptyState(fill) },
            aboveComposer = { OmegaActivityPill(onOpenEngine) },
            bottomInset = 0.dp,
            onCurrentSession = { OmegaHomeChat.onCurrent(it) },
        )
    }
    if (chatRepo == null || provRepo == null) {
        Column(Modifier.fillMaxSize()) {
            OmegaChatTopBar(OmegaChatModelInfo("…", noModel = false, openPicker = {}), onOpenDrawer, onOpenEngine, {}, {})
            Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
                Text("正在启动…", style = OmegaType.Body, color = LocalOmegaSkin.current.ink2)
            }
        }
        return
    }
    key(sid) {
        com.openminis.app.ui.chat.ChatScreen(
            sessionId = sid,
            chatRepository = chatRepo,
            providerRepository = provRepo,
            memoryRepository = runCatching { app.memoryRepository }.getOrNull(),
            skillRepository = runCatching { app.skillRepository }.getOrNull(),
            mcpRepository = runCatching { app.mcpRepository }.getOrNull(),
            onBack = { OmegaHomeChat.showHome() },
            onOpenDrawer = onOpenDrawer,
            onNewChat = { OmegaHomeChat.newChat() },
            onOpenTerminal = { nav.navigate(Routes.terminal(sessionId = OmegaHomeChat.realId.value)) },
            onOpenTerminalWithCommand = { cmd -> nav.navigate(Routes.terminal(initCommand = cmd, sessionId = OmegaHomeChat.realId.value)) },
            onOpenAgentTranscript = { child -> nav.navigate(Routes.agentTranscript(child)) },
            onMoveToSession = { target -> OmegaHomeChat.open(target) },
            onBrowseChatFiles = { OmegaHomeChat.realId.value?.let { nav.navigate(Routes.chatFiles(it)) } },
            onBrowseChatFolder = { path -> OmegaHomeChat.realId.value?.let { nav.navigate(Routes.chatFiles(it, path)) } },
            onPreviewAttachment = { item ->
                com.openminis.app.ui.navigation.FilePreviewHolder.currentItem = item
                com.openminis.app.ui.navigation.FilePreviewHolder.currentSessionId = OmegaHomeChat.realId.value ?: sid
                nav.navigate(Routes.FILE_PREVIEW)
            },
            onModelGroupsClick = { nav.navigate(Routes.MODEL_GROUPS) },
            onEditProviderClick = { id -> nav.navigate(Routes.providerDetail(id)) },
            omegaHooks = hooks,
        )
    }
}

/** Top bar: drawer · "Omega · <model> ▾" · engine orb · new chat. */
@Composable
fun OmegaChatTopBar(info: OmegaChatModelInfo, onOpenDrawer: () -> Unit, onOpenEngine: () -> Unit, onNewChat: () -> Unit, onConfigure: () -> Unit) {
    val s = LocalOmegaSkin.current
    val engine by OmegaEngine.state.collectAsState()
    Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().height(56.dp).padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(44.dp).clip(CircleShape).pressable(onClick = onOpenDrawer).testTag("omega_open_drawer"), contentAlignment = Alignment.Center) {
                OmegaGlyph(OmegaIcons.menu, "会话列表", tint = s.ink, size = 24.dp)
            }
            Row(
                Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).pressable(onClick = info.openPicker).padding(horizontal = 8.dp, vertical = 6.dp),
                horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Omega", style = OmegaType.Row.copy(fontSize = 18.sp), color = s.ink, maxLines = 1)
                Text(" · ", style = OmegaType.Row.copy(fontSize = 18.sp), color = s.ink2)
                Text(
                    if (info.noModel) "未配置模型" else info.label, style = OmegaType.Row.copy(fontSize = 17.sp, fontWeight = FontWeight.Medium), color = s.ink2,
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                )
                Spacer(Modifier.width(4.dp))
                OmegaGlyph(OmegaIcons.chevDown, "选择模型", tint = s.ink2, size = 18.dp)
            }
            OmegaEngineOrb(engine, onClick = onOpenEngine)
            Box(Modifier.size(44.dp).clip(CircleShape).pressable(onClick = onNewChat), contentAlignment = Alignment.Center) {
                OmegaGlyph(OmegaIcons.newChat, "新对话", tint = s.ink, size = 24.dp)
            }
        }
        if (info.noModel || !engine.modelOk) {
            OmegaModelBanner(onConfigure = onConfigure, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        }
    }
}

private data class Suggestion(val glyph: OmegaGlyphDef, val title: String, val sub: String, val prompt: String)

private val suggestions = listOf(
    Suggestion(OmegaIcons.pen, "帮我写一段", "周报 / 邮件 / 文案", "帮我写一段"),
    Suggestion(OmegaIcons.globe, "搜一搜最新", "新闻、价格、攻略", "帮我搜一搜最新的"),
    Suggestion(OmegaIcons.terminal, "在沙箱里跑代码", "Python / Shell", "在沙箱里用 Python 帮我"),
    Suggestion(OmegaIcons.devices, "操控我的设备", "打开应用、读屏、点按", "帮我打开设置，看看手机还剩多少存储空间"),
)

/** Greeting + four suggestion cards (an empty chat). A tap fills the composer. */
@Composable
fun OmegaChatEmptyState(fill: (String) -> Unit) {
    val s = LocalOmegaSkin.current
    val pending by OmegaHomeChat.prefill.collectAsState()
    LaunchedEffect(pending) { OmegaHomeChat.consumePrefill()?.let(fill) }
    Box(Modifier.fillMaxSize().testTag("omega_home_empty"), contentAlignment = Alignment.Center) {
        Column(
            Modifier.widthIn(max = 520.dp).fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            OmegaFace(64.dp)
            Spacer(Modifier.height(18.dp))
            Text(greeting(), style = OmegaType.Hero.copy(fontSize = 30.sp, lineHeight = 36.sp), color = s.ink, textAlign = TextAlign.Center)
            Spacer(Modifier.height(6.dp))
            Text("今天想让 Omega 帮你做点什么？", style = OmegaType.Body, color = s.ink2, textAlign = TextAlign.Center)
            Spacer(Modifier.height(26.dp))
            suggestions.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { sg ->
                        val shape = RoundedCornerShape(OmegaRadius.Card)
                        Row(
                            Modifier.weight(1f).clip(shape).background(if (s.dark) s.surface2 else Color.White)
                                .pressable { fill(sg.prompt) }.padding(horizontal = 14.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.Top,
                        ) {
                            OmegaGlyph(sg.glyph, null, tint = s.ink2, size = 20.dp)
                            Spacer(Modifier.width(10.dp))
                            Column {
                                Text(sg.title, style = OmegaType.Body.copy(fontWeight = FontWeight.SemiBold), color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(sg.sub, style = OmegaType.Caption, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
        }
    }
}

/** 联网 / 深度思考 chips of the Omega composer. */
@Composable
fun OmegaComposerChips(thinkingOn: Boolean, thinkingSupported: Boolean, onThinking: () -> Unit) {
    val ctx = LocalContext.current
    var web by remember { mutableStateOf(AgentToolSwitch.BROWSER.isEnabled(ctx)) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Spacer(Modifier.width(0.dp))
        val hap = androidx.compose.ui.platform.LocalHapticFeedback.current
        ComposerChip("联网", OmegaIcons.globe, on = web) {
            web = !web
            hap.performHapticFeedback(if (web) androidx.compose.ui.hapticfeedback.HapticFeedbackType.ToggleOn else androidx.compose.ui.hapticfeedback.HapticFeedbackType.ToggleOff)
            AgentToolSwitch.BROWSER.setEnabled(ctx, web)
            OmegaToast.show(if (web) "联网已开：Omega 可以打开网页查资料" else "联网已关：本轮只用已有知识和本机工具")
        }
        ComposerChip("深度思考", OmegaIcons.zap, on = thinkingOn) {
            if (thinkingSupported) onThinking() else OmegaToast.show("当前模型不支持深度思考，可以在模型选择里换一个推理模型", OmegaToastData.Tone.WARN)
        }
    }
}

/** [omegabot 1.0.6] Icon-only round toggle (OpenBot composer has no text chips); the label is the a11y name. */
@Composable
private fun ComposerChip(label: String, glyph: OmegaGlyphDef, on: Boolean, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Box(
        Modifier.size(36.dp).clip(CircleShape)
            .background(if (on) s.accent.copy(alpha = 0.18f) else Color.Transparent)
            .border(0.8.dp, if (on) s.accent.copy(alpha = 0.55f) else s.edge.copy(alpha = 0.8f), CircleShape)
            .pressable(onClick = onClick).testTag("omega_chip_" + label),
        contentAlignment = Alignment.Center,
    ) {
        OmegaGlyph(glyph, label + if (on) "（已开）" else "（已关）", tint = if (on) s.accent else s.ink2, size = 18.dp)
    }
}

/** Compact background-activity pill above the composer; tap opens the engine sheet. */
@Composable
fun OmegaActivityPill(onOpenEngine: () -> Unit) {
    val s = LocalOmegaSkin.current
    val engine by OmegaEngine.state.collectAsState()
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(engine.running) { while (engine.running) { now = System.currentTimeMillis(); delay(1000) } }
    val text = when {
        engine.running -> "Omega 正在${engine.doing?.let { " · $it" } ?: "工作"}"
        engine.unread > 0 -> "${badgeText(engine.unread)} 条后台结果"
        else -> return
    }
    Row(Modifier.fillMaxWidth().padding(bottom = 8.dp), horizontalArrangement = Arrangement.Center) {
        Row(
            Modifier.widthIn(max = 340.dp).clip(RoundedCornerShape(50)).background(if (s.dark) s.surface2 else Color.White)
                .border(0.8.dp, s.edge, RoundedCornerShape(50)).pressable(onClick = onOpenEngine)
                .padding(horizontal = 14.dp, vertical = 7.dp).testTag("omega_activity_pill"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LiveDot(if (engine.running) engineTint(OmegaEngine.Status.RUNNING).first else s.accent, pulse = engine.running, size = 7.dp)
            Spacer(Modifier.width(6.dp))
            Text(text, style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            engine.runningSince?.takeIf { engine.running }?.let { since ->
                val sec = ((now - since) / 1000).coerceAtLeast(0)
                Spacer(Modifier.width(8.dp))
                Text("%d:%02d".format(sec / 60, sec % 60), style = OmegaType.Mono, color = s.ink2)
            }
            Spacer(Modifier.width(4.dp))
            OmegaGlyph(OmegaIcons.chevRight, null, tint = s.ink2, size = 14.dp)
        }
    }
}
