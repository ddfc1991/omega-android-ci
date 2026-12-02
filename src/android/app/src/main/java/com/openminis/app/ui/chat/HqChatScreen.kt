package com.openminis.app.ui.chat

import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.clearAndSetSemantics
import android.content.pm.PackageManager
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.*
import androidx.compose.animation.core.*
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.viewmodel.compose.viewModel
import com.omegabot.core.OmegaHandoff
import com.omegabot.core.OmegaRouter
import com.omegabot.ui.*
import com.omegabot.ui.icons.Lx
import com.openminis.app.data.repository.ChatRepository
import com.openminis.app.data.repository.MemoryRepository
import com.openminis.app.data.repository.ProviderRepository
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.ui.browser.BrowserSheet
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** Chats rendering inline approvals; the app-root approval host stays quiet while > 0. */
object HqInlineApprovals { val active = kotlinx.coroutines.flow.MutableStateFlow(0) }

/**
 * [omegabot 1.0.3] Native Hermes-HQ chat, bound to the real [ChatViewModel]:
 * glass pill top bar (back · pebble + title · ⋯), assistant replies as soft cards
 * with markdown + code blocks (header + copy) + time, user bubbles in the skin
 * accent, tool calls folded into one activity line per reply (×N for repeats,
 * tap to expand, tap a step for the detail sheet), inline approval cards, and a
 * floating composer (+ attach · ≡ commands · model pill · mic · voice/send/stop).
 * Replaces mibot's ChatScreen chrome (drawer header, "Free AI ▾" title, glass
 * tab bar, composer, tool pills, scroll FABs) for every chat route.
 */
@Composable
fun HqChatScreen(
    sessionId: String,
    chatRepository: ChatRepository,
    providerRepository: ProviderRepository,
    memoryRepository: MemoryRepository?,
    skillRepository: com.openminis.app.data.repository.SkillRepository?,
    mcpRepository: com.openminis.app.data.repository.MCPRepository?,
    onBack: () -> Unit,
    onNewChat: () -> Unit,
    onOpenRoute: (String) -> Unit,
    onOpenTerminalWithCommand: (String) -> Unit,
    onOpenAgentTranscript: (String) -> Unit,
    onBrowseChatFiles: () -> Unit,
) {
    val context = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val focus = LocalFocusManager.current
    val viewModel: ChatViewModel = viewModel(
        viewModelStoreOwner = ChatViewModelStore.ownerFor(sessionId),
        factory = ChatViewModel.factory(
            sessionId = sessionId, chatRepository = chatRepository, providerRepository = providerRepository,
            appContext = context.applicationContext, memoryRepository = memoryRepository,
            skillRepository = skillRepository, mcpRepository = mcpRepository,
        ),
    )
    // Being read while in the foreground (unread dot).
    val lifecycleOwner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(viewModel, lifecycleOwner) {
        val token = Any()
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e ->
            when (e) {
                androidx.lifecycle.Lifecycle.Event.ON_RESUME -> com.openminis.app.service.SessionUnreadStore.startViewing(token) { viewModel.currentSessionId }
                androidx.lifecycle.Lifecycle.Event.ON_PAUSE -> com.openminis.app.service.SessionUnreadStore.stopViewing(token)
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs); com.openminis.app.service.SessionUnreadStore.stopViewing(token) }
    }
    DisposableEffect(Unit) { HqInlineApprovals.active.value++; onDispose { HqInlineApprovals.active.value-- } }
    LaunchedEffect(Unit) { OmegaRouter.init(context) }

    val messages by viewModel.uiMessages.collectAsState()
    val isStreaming by viewModel.isStreaming.collectAsState()
    val inputText by viewModel.inputText.collectAsState()
    val attachments by viewModel.attachments.collectAsState()
    val modelName by viewModel.modelName.collectAsState()
    val selectedGroupId by viewModel.selectedGroupId.collectAsState()
    val sessionTitle by viewModel.sessionTitle.collectAsState()
    val error by viewModel.error.collectAsState()
    val hasOlder by viewModel.hasOlderMessages.collectAsState()
    val showBrowser by viewModel.showBrowserSheet.collectAsState()
    val showMemory by viewModel.showMemorySheet.collectAsState()
    val memoryRecords by viewModel.memoryToolRecords.collectAsState()
    val contextUsage by viewModel.contextUsage.collectAsState()
    val fallbackTrigger by viewModel.fallbackTrigger.collectAsState()
    val vaultReq by com.openminis.app.mibot.vault.VaultConfirmBus.pending.collectAsState()
    val handoff by OmegaHandoff.pending.collectAsState()
    val toolStatus by com.openminis.app.service.SessionActivityTracker.currentToolStatus.collectAsState()
    val auto = selectedGroupId == OmegaRouter.AUTO_GROUP_ID

    var sheet by remember { mutableStateOf<String?>(null) } // menu | attach | commands | model | usage
    var detail by remember { mutableStateOf<Pair<List<AssistantBlock>, Int>?>(null) }
    var confirmClear by remember { mutableStateOf(false) }
    var sendAt by remember { mutableStateOf(0L) }
    // CI (debug builds only): OmegaDebug can ask the chat to open its ⋯ sheet.
    LaunchedEffect(Unit) { com.omegabot.ui.OmegaDebug.openChatMenu.collect { if (it) { com.omegabot.ui.OmegaDebug.openChatMenu.value = false; kotlinx.coroutines.delay(600); sheet = "menu" } } }

    // Errors surface as an HQ toast, never a silent state.
    LaunchedEffect(error) { error?.let { OmegaToast.show(it.take(120), OmegaToastData.Tone.BAD) } }
    // Router: fallback + latency bookkeeping.
    val fbBase = remember(viewModel) { viewModel.fallbackTrigger.value }
    LaunchedEffect(fallbackTrigger) { if (fallbackTrigger > fbBase) OmegaRouter.noteFallback(context, viewModel.currentSessionId, viewModel.modelName.value, viewModel.lastFallbackReason) }
    LaunchedEffect(isStreaming) { if (!isStreaming && sendAt > 0) { OmegaRouter.noteLatency(context, viewModel.currentSessionId, System.currentTimeMillis() - sendAt); sendAt = 0 } }

    // Android permissions requested by agent tools (location, calendar …).
    val permRef = remember { mutableStateOf<Array<String>>(emptyArray()) }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        val perms = permRef.value
        OffloadPermissionManager.respondToAndroidPermission(perms.isNotEmpty() && perms.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED })
    }
    val pendingPerm by OffloadPermissionManager.pendingAndroidPermission.collectAsState()
    LaunchedEffect(pendingPerm) {
        val req = pendingPerm ?: return@LaunchedEffect
        val perms = req.permissions.toTypedArray()
        if (perms.isNotEmpty() && perms.any { ContextCompat.checkSelfPermission(context, it) == PackageManager.PERMISSION_GRANTED }) {
            OffloadPermissionManager.respondToAndroidPermission(true); return@LaunchedEffect
        }
        permRef.value = perms; permLauncher.launch(perms)
    }
    // Move-to transfer drain.
    LaunchedEffect(sessionId) {
        val t = ChatViewModelStore.consumePendingTransfer(sessionId) ?: return@LaunchedEffect
        viewModel.clearAttachments()
        if (t.inputText.isNotEmpty()) viewModel.setInputText(t.inputText)
        t.attachments.forEach { viewModel.addAttachment(it) }
    }

    // Attachments.
    val media = rememberLauncherForActivityResult(ActivityResultContracts.PickMultipleVisualMedia(50)) { uris ->
        uris.forEach { uri ->
            val mime = context.contentResolver.getType(uri) ?: "image/jpeg"
            val video = mime.startsWith("video/")
            viewModel.addAttachment(InputAttachment(fileName = getFileName(context, uri) ?: if (video) "video.mp4" else "image.jpg", uri = uri, mimeType = mime,
                kind = if (video) InputAttachment.Kind.DOCUMENT else InputAttachment.Kind.IMAGE))
        }
    }
    val files = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris ->
        uris.take(50).forEach { uri ->
            val mime = context.contentResolver.getType(uri) ?: "application/octet-stream"
            viewModel.addAttachment(InputAttachment(fileName = getFileName(context, uri) ?: "file", uri = uri, mimeType = mime,
                kind = if (mime.startsWith("image/")) InputAttachment.Kind.IMAGE else InputAttachment.Kind.DOCUMENT))
        }
    }
    var camUri by rememberSaveable { mutableStateOf<Uri?>(null) }
    var camPath by rememberSaveable { mutableStateOf<String?>(null) }
    val camera = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        com.openminis.app.service.SessionActivityTracker.setCameraSuppressActive(false)
        val uri = camUri; val f = camPath?.let { java.io.File(it) }
        camUri = null; camPath = null
        if (uri != null && f != null && f.exists() && f.length() > 0) viewModel.addAttachment(InputAttachment(fileName = f.name, uri = uri, mimeType = "image/jpeg", kind = InputAttachment.Kind.IMAGE))
        else f?.delete()
    }
    val launchCamera = {
        val (uri, f) = createCameraOutputUri(context)
        camUri = uri; camPath = f.absolutePath
        com.openminis.app.service.SessionActivityTracker.setCameraSuppressActive(true)
        runCatching {
            camera.launch(android.content.Intent(android.provider.MediaStore.ACTION_IMAGE_CAPTURE).putExtra(android.provider.MediaStore.EXTRA_OUTPUT, uri)
                .addFlags(android.content.Intent.FLAG_GRANT_WRITE_URI_PERMISSION or android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION))
        }.onFailure { com.openminis.app.service.SessionActivityTracker.setCameraSuppressActive(false) }
        Unit
    }
    val camPerm = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { if (it) launchCamera() }

    // Send: slash commands run locally; 自动 routing picks the model for this request first.
    val send: (String) -> Unit = send@{ raw ->
        val text = raw.trim()
        if (text.isEmpty() && attachments.isEmpty()) return@send
        haptics.confirm()
        if (viewModel.tryExecuteInputAsSlashCommand(text)) { viewModel.setInputText(""); return@send }
        if (auto && !isStreaming) runCatching {
            val (type, why) = OmegaRouter.classify(context, text, attachments.any { it.isImage }, contextUsage?.usedTokens ?: 0)
            OmegaRouter.pick(context, type)?.let { (entry, pickWhy) ->
                viewModel.selectGroupEntry(OmegaRouter.AUTO_GROUP_ID, entry.id)
                OmegaRouter.record(context, OmegaRouter.Decision(System.currentTimeMillis(), viewModel.currentSessionId, text.take(200), type, entry.id, entry.model.displayName, "$why，$pickWhy"))
            }
        }
        viewModel.endSlashSessionForSend()
        viewModel.setInputText("")
        focus.clearFocus()
        sendAt = System.currentTimeMillis()
        viewModel.sendMessage(text)
    }

    Box(Modifier.fillMaxSize().background(hqCanvas(s)).imePadding()) {
        Column(Modifier.fillMaxSize()) {
            val waiting = handoff != null || vaultReq != null
            HqTopBar(
                title = sessionTitle.takeIf { it.isNotBlank() && it != ChatViewModel.UNTITLED_SESSION_TITLE } ?: "新会话",
                onBack = onBack,
                pebble = "Omega", pebbleColor = s.accent2,
                pebbleState = when { waiting -> PebbleState.WAITING; isStreaming -> PebbleState.WORKING; else -> PebbleState.OFF },
                status = when {
                    handoff != null -> "等待你验证 · ${handoff!!.kind.label}"
                    vaultReq != null -> "等待你确认"
                    isStreaming -> if (toolStatus.isNotBlank()) "执行中 · ${toolStatus.take(18)}" else "思考中…"
                    else -> null
                },
                statusColor = if (waiting) s.warn else s.accent2,
                onMore = { sheet = "menu" },
            )
            val list = rememberLazyListState()
            val reversed = remember(messages) { messages.filterNot { it.isInternalBridge }.asReversed() }
            LaunchedEffect(list, hasOlder) {
                snapshotFlow { list.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last ->
                    if (hasOlder && last >= reversed.size - 2) viewModel.loadOlderMessages()
                }
            }
            LaunchedEffect(messages.size) { if (list.firstVisibleItemIndex <= 2) list.animateScrollToItem(0) }
            Box(Modifier.weight(1f).fillMaxWidth()) {
                if (messages.isEmpty()) {
                    HqChatEmpty(modelName, auto) { viewModel.setInputText(it) }
                } else {
                    LazyColumn(
                        state = list, reverseLayout = true, modifier = Modifier.fillMaxSize(),
                        contentPadding = PaddingValues(start = 14.dp, end = 14.dp, top = 8.dp, bottom = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp, Alignment.Bottom),
                    ) {
                        items(reversed, key = { it.id }) { m ->
                            val idx = messages.indexOfFirst { it.id == m.id }
                            val prevUser = if (m.role == "assistant") messages.subList(0, idx.coerceAtLeast(0)).lastOrNull { it.role == "user" } else null
                            Box(Modifier.animateItem()) {
                                if (m.role == "user") HqUserBubble(m)
                                else HqAssistantBlock(
                                    m, routed = prevUser?.let { OmegaRouter.decisionFor(viewModel.currentSessionId, it.content) },
                                    onOpenDetail = { blocks, i -> detail = blocks to i },
                                )
                            }
                        }
                    }
                }
            }
            // Inline approval (vault / tool permission) – approval.webp.
            vaultReq?.let { r ->
                HqApprovalCard(
                    title = r.title, body = r.message, danger = r.danger, offerAlways = r.offerAlways,
                    onReject = { haptics.reject(); r.answer.complete(false) },
                    onAlways = { r.alwaysPicked = true; r.answer.complete(true) },
                    onAllow = { haptics.confirm(); r.answer.complete(true) },
                )
            }
            if (handoff != null) {
                HqBanner("需要你来验证：${handoff!!.app} · ${handoff!!.kind.label}", "去处理") { com.omegabot.ui.OmegaHandoffUi.open.value = true }
            }
            HqComposer(
                text = inputText, onText = { viewModel.setInputText(it); viewModel.updateSlashMenuState(it) },
                attachments = attachments, onRemoveAttachment = { viewModel.removeAttachment(it) },
                streaming = isStreaming, modelLabel = if (auto) "自动 · $modelName" else modelName.ifBlank { "选择模型" },
                onAttach = { sheet = "attach" }, onCommands = { sheet = "commands" }, onModel = { sheet = "model" },
                onSend = { send(inputText) }, onStop = { haptics.reject(); viewModel.stopByUser() },
                onVoice = { onOpenRoute(com.openminis.app.ui.navigation.Routes.MIBOT_VOICE) },
            )
        }
    }

    // ───────── sheets ─────────
    when (sheet) {
        "menu" -> HqSheet(onDismiss = { sheet = null }) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HqActionTile(Lx.ContentCopy, "复制全文", Modifier.weight(1f)) {
                    val txt = messages.joinToString("\n\n") { (if (it.role == "user") "我：" else "Omega：") + it.content }
                    (context.getSystemService(android.content.ClipboardManager::class.java)).setPrimaryClip(android.content.ClipData.newPlainText("chat", txt))
                    OmegaToast.show("已复制整段对话", OmegaToastData.Tone.OK); sheet = null
                }
                HqActionTile(Lx.Share, "分享", Modifier.weight(1f)) {
                    val txt = messages.joinToString("\n\n") { (if (it.role == "user") "我：" else "Omega：") + it.content }
                    runCatching { context.startActivity(android.content.Intent.createChooser(android.content.Intent(android.content.Intent.ACTION_SEND).setType("text/plain").putExtra(android.content.Intent.EXTRA_TEXT, txt), "分享对话")) }
                    sheet = null
                }
                HqActionTile(Lx.AddComment, "新会话", Modifier.weight(1f)) { sheet = null; onNewChat() }
            }
            Spacer(Modifier.height(6.dp))
            HqMenuRow(Lx.Waypoints, "模型", value = if (auto) "自动 · $modelName" else modelName) { sheet = "model" }
            HqMenuRow(Lx.Memory, "本会话记忆", "这次对话读写了哪些记忆") { sheet = null; viewModel.toggleMemorySheet() }
            HqMenuRow(Lx.Language, "看它在浏览的网页", "实时查看 Agent 打开的网页") { sheet = null; viewModel.toggleBrowserSheet() }
            HqMenuRow(Lx.BarChart, "用量", contextUsage?.let { "上下文 ${it.usedTokens / 1000}k / ${it.windowTokens / 1000}k" }) { sheet = "usage" }
            HqMenuRow(Lx.Compress, "压缩上下文", "对话太长时把早期内容浓缩成摘要") { sheet = null; viewModel.runCompactNow() }
            HqMenuRow(Lx.Folder, "本会话文件", "附件与 Agent 生成的文件") { sheet = null; onBrowseChatFiles() }
            HqMenuRow(Lx.Activity, "活动记录", "Omega 做过的每一步和原因") { sheet = null; onOpenRoute(com.omegabot.ui.OmegaRoutes.ACTIVITY) }
            HqMenuRow(Lx.DeleteSweep, "清空会话", danger = true) { sheet = null; confirmClear = true }
        }
        "attach" -> HqSheet(onDismiss = { sheet = null }, title = "添加内容") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HqActionTile(Lx.CameraAlt, "拍照", Modifier.weight(1f)) {
                    sheet = null
                    if (ContextCompat.checkSelfPermission(context, android.Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) launchCamera()
                    else camPerm.launch(android.Manifest.permission.CAMERA)
                }
                HqActionTile(Lx.PhotoLibrary, "相册", Modifier.weight(1f)) { sheet = null; media.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageAndVideo)) }
                HqActionTile(Lx.InsertDriveFile, "文件", Modifier.weight(1f)) { sheet = null; files.launch(arrayOf("*/*")) }
                HqActionTile(Lx.Mic, "语音", Modifier.weight(1f)) { sheet = null; onOpenRoute(com.openminis.app.ui.navigation.Routes.MIBOT_VOICE) }
            }
            Spacer(Modifier.height(10.dp))
            var link by remember { mutableStateOf("") }
            Row(Modifier.padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.weight(1f)) { HqSearchField(link, { link = it }, "粘贴链接…") }
                Spacer(Modifier.width(8.dp))
                HqButton("加入", enabled = link.isNotBlank()) { viewModel.setInputText((inputText + " " + link.trim()).trim()); link = ""; sheet = null }
            }
        }
        "commands" -> HqSheet(onDismiss = { sheet = null; viewModel.setInputText(viewModel.dismissSlashMenu(inputText)) }, title = "命令") {
            var q by remember { mutableStateOf("") }
            Box(Modifier.padding(horizontal = 16.dp)) { HqSearchField(q, { q = it }, "搜索命令") }
            val cmds = remember(q) { runCatching { viewModel.filteredSlashCommands() }.getOrDefault(emptyList()).filter { q.isBlank() || it.title.contains(q, true) || it.subtitle.contains(q, true) } }
            Spacer(Modifier.height(8.dp))
            LazyColumn(Modifier.heightIn(max = 460.dp)) {
                items(cmds, key = { it.id }) { c ->
                    HqMenuRow(c.icon, "/" + c.title, c.subtitle.ifBlank { null }) {
                        sheet = null
                        viewModel.setInputText(viewModel.executeSlashCommand(c, inputText))
                    }
                }
                if (cmds.isEmpty()) item { Text("没有匹配的命令", style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(20.dp)) }
            }
        }
        "model" -> HqModelSheet(
            providerRepository = providerRepository, viewModel = viewModel, auto = auto,
            onDismiss = { sheet = null }, onRoutes = { sheet = null; onOpenRoute(com.omegabot.ui.OmegaRoutes.ROUTER) },
        )
        "usage" -> HqSheet(onDismiss = { sheet = null }, title = "用量") {
            val u = contextUsage
            val sum = remember(messages) {
                messages.mapNotNull { it.tokenUsage }.fold(IntArray(3)) { a, t -> a[0] += t.inputTokens; a[1] += t.outputTokens; a[2] += t.cacheReadTokens; a }
            }
            HqGroup {
                HqRow("上下文", value = u?.let { "${it.usedTokens / 1000}k / ${it.windowTokens / 1000}k（${(it.fraction * 100).toInt()}%）" } ?: "未知", chevron = false)
                HqRow("本会话输入", value = "${sum[0]} token", chevron = false)
                HqRow("本会话输出", value = "${sum[1]} token", chevron = false)
                HqRow("缓存命中", value = "${sum[2]} token", chevron = false, divider = false)
            }
            Text("费用按服务商价格计算，可在 设置 › 用量 查看每天、每个模型的图表。", style = HqType.Caption, color = s.ink2, modifier = Modifier.padding(20.dp))
        }
    }
    detail?.let { (blocks, i) ->
        HqToolDetailSheet(blocks, i, onDismiss = { detail = null }, onTerminal = onOpenTerminalWithCommand, onTranscript = onOpenAgentTranscript)
    }
    if (confirmClear) HqConfirm("清空这段会话？", "消息会被删除，记忆和文件不受影响。", "清空", onDismiss = { confirmClear = false }) {
        confirmClear = false; viewModel.clearChat(); OmegaToast.show("已清空", OmegaToastData.Tone.OK)
    }
    if (showBrowser) BrowserSheet(tabPool = viewModel.browserTabPool, onDismiss = { viewModel.dismissBrowserSheet() })
    if (showMemory && memoryRepository != null) SessionMemorySheet(
        memoryRepository = memoryRepository, toolRecords = memoryRecords, onDismiss = { viewModel.dismissMemorySheet() },
        onRevokeRecord = { viewModel.revokeMemoryRecord(it) }, onSaveRecord = { r, c -> viewModel.replaceMemoryRecord(r, c) },
    )
}

// ───────────────────────── empty state ─────────────────────────

@Composable
private fun HqChatEmpty(model: String, auto: Boolean, onPick: (String) -> Unit) {
    val s = LocalOmegaSkin.current
    Column(Modifier.fillMaxSize().padding(horizontal = 28.dp), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
        PebbleFace("Omega", size = 64.dp, color = s.accent2)
        Spacer(Modifier.height(14.dp))
        Text("有什么要我做的？", style = HqType.Title, color = s.ink)
        Spacer(Modifier.height(4.dp))
        Text(if (model.isBlank()) "还没有可用的模型：点下方模型按钮添加一个服务商。" else if (auto) "自动路由：按任务挑模型" else "当前模型：$model", style = HqType.Sub, color = s.ink2)
        Spacer(Modifier.height(22.dp))
        listOf("帮我整理今天的待办", "在虚拟屏打开微信看看新消息", "把这段英文翻成中文").forEach { t ->
            Text(t, style = HqType.Sub, color = s.ink, modifier = Modifier.padding(vertical = 4.dp).clip(RoundedCornerShape(16.dp)).background(hqFill(s)).pressable { onPick(t) }.padding(horizontal = 14.dp, vertical = 9.dp))
        }
    }
}

// ───────────────────────── messages ─────────────────────────

private val timeFmt = SimpleDateFormat("HH:mm", Locale.CHINA)

@Composable
private fun HqUserBubble(m: ChatMessage) {
    val s = LocalOmegaSkin.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.End) {
        if (m.attachmentNames.isNotEmpty() || m.imageUris.isNotEmpty()) {
            Row(Modifier.padding(bottom = 4.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                m.attachmentNames.take(4).forEach { n ->
                    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(hqFill(s)).padding(horizontal = 10.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Lx.Paperclip, null, tint = s.ink2, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp))
                        Text(n.take(18), style = HqType.Caption, color = s.ink)
                    }
                }
            }
        }
        if (m.content.isNotBlank()) {
            SelectionContainer {
                Text(
                    m.content, style = HqType.Body, color = s.onAccent,
                    modifier = Modifier.widthIn(max = 300.dp).clip(RoundedCornerShape(20.dp, 20.dp, 6.dp, 20.dp)).background(s.accent).padding(horizontal = 14.dp, vertical = 10.dp),
                )
            }
        }
        if (m.isQueued) Text("排队中 · 当前任务结束后发送", style = HqType.Caption, color = s.warn, modifier = Modifier.padding(top = 3.dp, end = 4.dp))
    }
}

/** One activity entry: consecutive identical calls folded into one with ×N. */
private data class Act(val block: AssistantBlock, val index: Int, val count: Int)

private fun foldActs(blocks: List<AssistantBlock>): List<Act> {
    val out = mutableListOf<Act>()
    blocks.forEachIndexed { i, b ->
        val last = out.lastOrNull()
        if (last != null && last.block.toolName == b.toolName && last.block.toolTitle == b.toolTitle && b.toolTitle.isNotEmpty()) out[out.lastIndex] = last.copy(block = b, index = i, count = last.count + 1)
        else out += Act(b, i, 1)
    }
    return out
}

internal fun toolVerb(name: String): Pair<String, String> = when {
    name == "shell_execute" -> "运行" to "个命令"
    name == "file_read" || name == "read_image" -> "查看" to "个文件"
    name == "file_write" || name == "file_edit" -> "修改" to "个文件"
    name == "browser_use" -> "浏览" to "次网页"
    name == "web_search" -> "搜索" to "次"
    name.startsWith("memory") -> "读写" to "次记忆"
    name == "delegate_task" || name.contains("subagent") -> "委派" to "个伙伴"
    name.contains("a11y") || name.contains("phone") || name.contains("screen") -> "操作" to "次手机"
    else -> "调用" to "次工具"
}

internal fun actSummary(blocks: List<AssistantBlock>): String {
    val groups = blocks.groupBy { toolVerb(it.toolName) }
    return groups.entries.joinToString("，") { (k, v) -> "${k.first} ${v.size} ${k.second}" }
}

@Composable
private fun HqAssistantBlock(m: ChatMessage, routed: OmegaRouter.Decision?, onOpenDetail: (List<AssistantBlock>, Int) -> Unit) {
    val s = LocalOmegaSkin.current
    val tools = m.toolBlocks.filter { it.kind == "tool_use" && it.toolName != com.openminis.app.agent.userask.UserAskPromptText.TOOL_NAME }
    val asks = m.toolBlocks.filter { it.kind == "tool_use" && it.toolName == com.openminis.app.agent.userask.UserAskPromptText.TOOL_NAME }
    val thinking = m.toolBlocks.filter { it.kind == "thinking" && it.content.isNotBlank() }
    Column(Modifier.fillMaxWidth()) {
        if (tools.isNotEmpty() || thinking.isNotEmpty()) HqActivityLine(tools, thinking, live = m.isStreaming, routed = routed, onOpenDetail = onOpenDetail)
        else if (routed != null && !m.isStreaming) RoutedLine(routed)
        asks.forEach { b -> UserAskBlock(b) { Text("提问：${b.toolTitle}", style = HqType.Sub, color = s.ink2) } }
        val text = m.content.trim()
        if (text.isNotEmpty()) {
            Spacer(Modifier.height(6.dp))
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(hqFill(s)).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 8.dp)) {
                HqMarkdown(text)
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.End) {
                    val t = m.completedAt
                    Text(if (m.isStreaming) "输入中…" else t?.let { timeFmt.format(Date(it)) } ?: "", style = HqType.Caption, color = s.ink2)
                }
            }
        } else if (m.isAwaitingModelResponse || (m.isStreaming && tools.isEmpty())) {
            ThinkingDots()
        }
        m.error?.let {
            Text("出错：${it.take(200)}", style = HqType.Sub, color = s.bad, modifier = Modifier.padding(top = 6.dp).clip(RoundedCornerShape(14.dp)).background(s.bad.copy(alpha = 0.12f)).padding(12.dp))
        }
    }
}

@Composable
private fun RoutedLine(d: OmegaRouter.Decision) {
    val s = LocalOmegaSkin.current
    Row(Modifier.padding(start = 4.dp, bottom = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Icon(Lx.Route, null, tint = s.ink2, modifier = Modifier.size(13.dp)); Spacer(Modifier.width(5.dp))
        Text("由 ${d.fellBackTo ?: d.model} 回答（原因：${d.type.label}，${d.reason}${if (d.fellBackTo != null) "；${d.model} 出错已回退" else ""}）",
            style = HqType.Caption, color = s.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ThinkingDots() {
    val s = LocalOmegaSkin.current
    val reduce = LocalReduceMotion.current
    val t = rememberInfiniteTransition(label = "think")
    val a by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(if (reduce) 1 else 700), RepeatMode.Reverse), label = "a")
    Text("思考中…", style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(start = 6.dp, top = 6.dp).graphicsLayer { alpha = if (reduce) 1f else a })
}

/** 「运行 2 个命令，查看 1 个文件 ›」 — tap to expand; each step opens tool-detail. */
@Composable
private fun HqActivityLine(tools: List<AssistantBlock>, thinking: List<AssistantBlock>, live: Boolean, routed: OmegaRouter.Decision?, onOpenDetail: (List<AssistantBlock>, Int) -> Unit) {
    val s = LocalOmegaSkin.current
    var open by remember { mutableStateOf(false) }
    val running = tools.lastOrNull()?.toolStatus.let { it == ToolBlockStatus.RUNNING || it == ToolBlockStatus.STREAMING || it == ToolBlockStatus.PENDING }
    val failed = tools.count { it.toolStatus == ToolBlockStatus.FAILED || it.toolStatus == ToolBlockStatus.TIMEOUT }
    val rot by animateFloatAsState(if (open) 90f else 0f, label = "rot")
    Column(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).clickable { open = !open }.padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (live && running) LiveDot(s.accent2, size = 6.dp) else Icon(Lx.Terminal, null, tint = s.ink2, modifier = Modifier.size(15.dp))
            Spacer(Modifier.width(7.dp))
            val head = buildString {
                if (tools.isNotEmpty()) append(actSummary(tools))
                if (thinking.isNotEmpty()) { if (isNotEmpty()) append("，"); append("思考了 ${thinking.size} 段") }
                if (failed > 0) append("（$failed 步失败）")
                if (live && running) { tools.lastOrNull()?.toolTitle?.takeIf { it.isNotBlank() }?.let { append(" · 正在：").append(it.take(24)) } }
            }
            Text(head, style = HqType.Sub, color = if (failed > 0) s.warn else s.ink2, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
            Icon(Lx.ChevronRight, null, tint = s.ink2, modifier = Modifier.size(15.dp).graphicsLayer { rotationZ = rot })
        }
        if (routed != null && !live) RoutedLine(routed)
        AnimatedVisibility(open, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
            Column(Modifier.fillMaxWidth().padding(top = 2.dp).clip(RoundedCornerShape(16.dp)).background(hqFill(s).copy(alpha = 0.7f))) {
                thinking.forEach { b ->
                    Text("思考：" + b.content.take(400), style = HqType.Caption, color = s.ink2, modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
                    HqDivider(12.dp)
                }
                val acts = foldActs(tools)
                acts.forEachIndexed { k, a ->
                    val b = a.block
                    Row(Modifier.fillMaxWidth().clickable { onOpenDetail(tools, a.index) }.padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        val dot = when (b.toolStatus) {
                            ToolBlockStatus.SUCCESS -> s.ok; ToolBlockStatus.FAILED, ToolBlockStatus.TIMEOUT -> s.bad
                            ToolBlockStatus.CANCELLED -> s.ink2; else -> s.accent2
                        }
                        LiveDot(dot, pulse = b.toolStatus == ToolBlockStatus.RUNNING, size = 6.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(b.toolTitle.ifBlank { toolTitleLabel(b.toolName) }, style = HqType.Sub, color = s.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (a.count > 1) Text("×${a.count}", style = HqType.Caption.copy(fontWeight = FontWeight.Bold), color = s.warn, modifier = Modifier.padding(horizontal = 6.dp))
                        if (b.durationMs > 0) Text("${"%.1f".format(b.durationMs / 1000.0)}s", style = HqType.Caption, color = s.ink2)
                    }
                    if (k < acts.lastIndex) HqDivider(12.dp)
                }
            }
        }
    }
}

// ───────────────────────── markdown with HQ code blocks ─────────────────────────

private val fence = Regex("```([^\\n`]*)\\n([\\s\\S]*?)(```|$)")

@Composable
internal fun HqMarkdown(text: String) {
    val s = LocalOmegaSkin.current
    val parts = remember(text) {
        val out = mutableListOf<Triple<Boolean, String, String>>() // isCode, lang, body
        var i = 0
        fence.findAll(text).forEach { m ->
            if (m.range.first > i) out += Triple(false, "", text.substring(i, m.range.first))
            out += Triple(true, m.groupValues[1].trim(), m.groupValues[2].trimEnd())
            i = m.range.last + 1
        }
        if (i < text.length) out += Triple(false, "", text.substring(i))
        out.filter { it.third.isNotBlank() }
    }
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        parts.forEach { (code, lang, body) ->
            if (code) HqCodeBlock(lang, body)
            else SelectionContainer { com.openminis.app.ui.markdown.MarkdownText(body.trim(), color = s.ink, style = HqType.Body.copy(color = s.ink)) }
        }
    }
}

@Composable
private fun HqCodeBlock(lang: String, body: String) {
    val s = LocalOmegaSkin.current
    val clip = LocalClipboardManager.current
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(hqFill2(s))) {
        Row(Modifier.fillMaxWidth().padding(start = 12.dp, end = 6.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(lang.ifBlank { "代码" }.replaceFirstChar { it.uppercase() }, style = HqType.Caption.copy(fontWeight = FontWeight.Medium), color = s.ink2, modifier = Modifier.weight(1f))
            Box(Modifier.size(32.dp).clip(CircleShape).clickable { clip.setText(AnnotatedString(body)); OmegaToast.show("已复制", OmegaToastData.Tone.OK) }, contentAlignment = Alignment.Center) {
                Icon(Lx.ContentCopy, "复制", tint = s.ink2, modifier = Modifier.size(16.dp))
            }
        }
        SelectionContainer {
            Text(body, style = HqType.Mono.copy(color = s.ink), modifier = Modifier.horizontalScroll(rememberScrollState()).padding(start = 12.dp, end = 12.dp, bottom = 12.dp, top = 2.dp))
        }
    }
}

// ───────────────────────── approval card (approval.webp) ─────────────────────────

@Composable
internal fun HqApprovalCard(title: String, body: String, danger: Boolean, offerAlways: Boolean, onReject: () -> Unit, onAlways: () -> Unit, onAllow: () -> Unit) {
    val s = LocalOmegaSkin.current
    var more by remember { mutableStateOf(false) }
    Column(Modifier.padding(horizontal = 14.dp, vertical = 6.dp).fillMaxWidth().clip(RoundedCornerShape(22.dp)).background(hqFill(s)).padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(22.dp).clip(RoundedCornerShape(6.dp)).background(if (danger) s.bad else s.accent), contentAlignment = Alignment.Center) {
                Icon(Lx.ShieldCheck, null, tint = Color.White, modifier = Modifier.size(14.dp))
            }
            Spacer(Modifier.width(8.dp))
            Text("需要你批准", style = HqType.Row.copy(fontWeight = FontWeight.SemiBold), color = s.ink, modifier = Modifier.weight(1f))
            Text("2 分钟内有效", style = HqType.Caption, color = s.ink2)
        }
        Spacer(Modifier.height(8.dp))
        Text(title, style = HqType.Sub.copy(fontWeight = FontWeight.Medium), color = s.ink)
        Spacer(Modifier.height(6.dp))
        Text(body, style = HqType.Mono.copy(color = s.ink), maxLines = 6, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(hqFill2(s)).padding(10.dp))
        Spacer(Modifier.height(10.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            HqButton("拒绝", kind = HqButtonKind.GHOST, onClick = onReject)
            if (offerAlways) HqButton("始终允许", kind = HqButtonKind.SECONDARY, onClick = onAlways)
            HqButton(if (danger) "仍然执行" else "允许", kind = if (danger) HqButtonKind.DANGER else HqButtonKind.PRIMARY, onClick = onAllow)
        }
    }
}

@Composable
private fun HqBanner(text: String, action: String, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(Modifier.padding(horizontal = 14.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(s.warn.copy(alpha = 0.16f)).pressable(onClick = onClick).padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Icon(Lx.Hand, null, tint = s.warn, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
        Text(text, style = HqType.Sub.copy(fontWeight = FontWeight.Medium), color = s.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(action, style = HqType.Sub.copy(fontWeight = FontWeight.Bold), color = s.warn)
    }
}

// ───────────────────────── composer ─────────────────────────

@Composable
private fun HqComposer(
    text: String, onText: (String) -> Unit,
    attachments: List<InputAttachment>, onRemoveAttachment: (String) -> Unit,
    streaming: Boolean, modelLabel: String,
    onAttach: () -> Unit, onCommands: () -> Unit, onModel: () -> Unit,
    onSend: () -> Unit, onStop: () -> Unit, onVoice: () -> Unit,
) {
    val s = LocalOmegaSkin.current
    Column(
        Modifier.navigationBarsPadding().padding(start = 12.dp, end = 12.dp, bottom = 8.dp, top = 4.dp).fillMaxWidth()
            .clip(RoundedCornerShape(26.dp)).background(hqFill(s)).padding(start = 8.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
    ) {
        if (attachments.isNotEmpty()) {
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(start = 6.dp, bottom = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                attachments.forEach { a ->
                    Row(Modifier.clip(RoundedCornerShape(12.dp)).background(hqFill2(s)).padding(start = 10.dp, end = 4.dp, top = 4.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(if (a.isImage) Lx.Image else Lx.InsertDriveFile, null, tint = s.ink2, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp))
                        Text(a.fileName.take(16), style = HqType.Caption, color = s.ink)
                        Box(Modifier.size(24.dp).clip(CircleShape).clickable { onRemoveAttachment(a.id) }, contentAlignment = Alignment.Center) { Icon(Lx.Close, "移除", tint = s.ink2, modifier = Modifier.size(13.dp)) }
                    }
                }
            }
        }
        Box(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp)) {
            // The placeholder is drawn under the field, so accessibility (and uiautomator) only see the
            // field: give it the hint as its description while it is empty, and hide the painted copy.
            if (text.isEmpty()) Text("给 Omega 发消息", style = HqType.Body, color = s.ink2, modifier = Modifier.clearAndSetSemantics { })
            BasicTextField(
                text, onText, textStyle = HqType.Body.copy(color = s.ink), cursorBrush = SolidColor(s.accent2), maxLines = 6,
                modifier = Modifier.fillMaxWidth().semantics { if (text.isEmpty()) contentDescription = "给 Omega 发消息" },
            )
        }
        Spacer(Modifier.height(6.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            ComposerIcon(Lx.Add, "添加", onAttach)
            Spacer(Modifier.width(6.dp))
            ComposerIcon(Lx.Menu, "命令", onCommands)
            Spacer(Modifier.width(8.dp))
            Text(
                modelLabel, style = HqType.Sub.copy(fontWeight = FontWeight.Medium), color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f, fill = false).widthIn(max = 180.dp).clip(RoundedCornerShape(16.dp)).background(hqFill2(s)).pressable(onClick = onModel).padding(horizontal = 14.dp, vertical = 8.dp),
            )
            Spacer(Modifier.weight(1f))
            ComposerIcon(Lx.Mic, "语音输入", onVoice)
            Spacer(Modifier.width(6.dp))
            val canSend = text.isNotBlank() || attachments.isNotEmpty()
            val (icon, desc, bg) = when {
                canSend -> Triple(Lx.ArrowUpward, "发送", s.accent)
                streaming -> Triple(Lx.Stop, "停止", s.ink)
                else -> Triple(Lx.GraphicEq, "语音对话", s.accent)
            }
            Box(
                Modifier.size(38.dp).clip(CircleShape).background(bg).pressable { if (canSend) onSend() else if (streaming) onStop() else onVoice() },
                contentAlignment = Alignment.Center,
            ) { Icon(icon, desc, tint = if (bg == s.ink) s.bg else s.onAccent, modifier = Modifier.size(18.dp)) }
        }
    }
}

@Composable
private fun ComposerIcon(icon: androidx.compose.ui.graphics.vector.ImageVector, desc: String, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Box(Modifier.size(36.dp).clip(CircleShape).background(hqFill2(s)).pressable(onClick = onClick), contentAlignment = Alignment.Center) {
        Icon(icon, desc, tint = s.ink, modifier = Modifier.size(18.dp))
    }
}

// ───────────────────────── model sheet ─────────────────────────

@Composable
private fun HqModelSheet(providerRepository: ProviderRepository, viewModel: ChatViewModel, auto: Boolean, onDismiss: () -> Unit, onRoutes: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val config by providerRepository.config.collectAsState()
    val active by viewModel.activeEntryId.collectAsState()
    val selectedGroup by viewModel.selectedGroupId.collectAsState()
    HqSheet(onDismiss = onDismiss, title = "模型", trailing = { Text("路由", style = HqType.Sub.copy(fontWeight = FontWeight.SemiBold), color = s.accent2, modifier = Modifier.pressable(onClick = onRoutes).padding(8.dp)) }) {
        LazyColumn(Modifier.heightIn(max = 560.dp)) {
            item {
                HqGroup {
                    HqRow("自动（推荐）", "按任务挑模型：看图、长文、编程、快问各用合适的；出错自动换下一个", icon = Lx.AutoAwesome, tint = HqTint.Blue,
                        trailing = { if (auto) Icon(Lx.Check, null, tint = s.accent2) }, divider = false) {
                        val g = OmegaRouter.ensureAutoGroup(ctx)
                        if (g == null) OmegaToast.show("还没有可用的模型，先添加一个服务商", OmegaToastData.Tone.WARN)
                        else { viewModel.selectGroup(g.id); OmegaToast.show("已切到自动路由", OmegaToastData.Tone.OK); onDismiss() }
                    }
                }
            }
            val groups = config.modelGroups.filter { it.id != OmegaRouter.AUTO_GROUP_ID }
            if (groups.isNotEmpty()) {
                item { HqSection("模型组") }
                item {
                    HqGroup {
                        groups.forEachIndexed { i, g ->
                            HqRow(g.name, "${g.memberEntryIds.size} 个模型 · 出错按顺序回退", icon = Lx.Layers, tint = HqTint.Teal, divider = i < groups.lastIndex,
                                trailing = { if (selectedGroup == g.id) Icon(Lx.Check, null, tint = s.accent2) }) { viewModel.selectGroup(g.id); onDismiss() }
                        }
                    }
                }
            }
            val byInst = config.modelEntries.filter { !it.isHidden }.groupBy { it.providerInstanceId }
            byInst.forEach { (instId, entries) ->
                val inst = config.instances.firstOrNull { it.id == instId } ?: return@forEach
                if (!inst.isEnabled) return@forEach
                val ok = runCatching { com.openminis.app.mibot.gateway.GatewayHealth.isUsable(instId) }.getOrDefault(true)
                item(key = "h$instId") { HqSection(inst.label.ifBlank { inst.providerType.name } + if (ok) "" else " · 冷却中") }
                item(key = "g$instId") {
                    HqGroup {
                        entries.forEachIndexed { i, e ->
                            HqRow(e.model.displayName, listOfNotNull(e.model.contextWindow?.let { "${it / 1000}k 上下文" }, if (OmegaRouter.vision(e)) "能看图" else null).joinToString(" · ").ifBlank { null },
                                divider = i < entries.lastIndex,
                                trailing = { if (!auto && selectedGroup == null && active == e.id) Icon(Lx.Check, null, tint = s.accent2) }) {
                                // A model picked by hand is pinned: auto routing stops for this chat.
                                viewModel.selectEntry(e.id); OmegaToast.show("已固定为 ${e.model.displayName}", OmegaToastData.Tone.OK); onDismiss()
                            }
                        }
                    }
                }
            }
            if (byInst.isEmpty()) item { OmegaEmptyState("还没有模型", "到 设置 › 服务商 添加一个，或连接 magpie 网关。", null) }
        }
    }
}

// ───────────────────────── tool detail (tool-detail.webp) ─────────────────────────

@Composable
private fun HqToolDetailSheet(blocks: List<AssistantBlock>, start: Int, onDismiss: () -> Unit, onTerminal: (String) -> Unit, onTranscript: (String) -> Unit) {
    val s = LocalOmegaSkin.current
    val clip = LocalClipboardManager.current
    var idx by remember { mutableStateOf(start.coerceIn(0, (blocks.size - 1).coerceAtLeast(0))) }
    val b = blocks.getOrNull(idx) ?: return onDismiss()
    val cmd = remember(b.toolArgs) { runCatching { extractShellCommand(org.json.JSONObject(b.toolArgs), b) }.getOrNull()?.takeIf { it.isNotBlank() } ?: b.toolArgs }
    HqSheet(onDismiss = onDismiss, title = toolTitleLabel(b.toolName).ifBlank { b.toolName }, trailing = {
        if (b.toolName == "shell_execute") Text("终端", style = HqType.Sub.copy(fontWeight = FontWeight.SemiBold), color = s.accent2, modifier = Modifier.pressable { onTerminal(cmd); onDismiss() }.padding(8.dp))
    }) {
        Column(Modifier.padding(horizontal = 16.dp).heightIn(max = 600.dp).verticalScroll(rememberScrollState())) {
            Text(b.toolTitle.ifBlank { toolTitleLabel(b.toolName) }, style = HqType.Row.copy(fontWeight = FontWeight.SemiBold), color = s.ink)
            Text(when (b.toolStatus) { ToolBlockStatus.SUCCESS -> "成功"; ToolBlockStatus.FAILED -> "失败"; ToolBlockStatus.TIMEOUT -> "超时"; ToolBlockStatus.CANCELLED -> "已取消"; else -> "进行中" } +
                if (b.durationMs > 0) " · ${"%.1f".format(b.durationMs / 1000.0)} 秒" else "", style = HqType.Caption, color = s.ink2)
            Spacer(Modifier.height(10.dp))
            Text("参数", style = HqType.Caption.copy(fontWeight = FontWeight.Medium), color = s.ink2)
            Spacer(Modifier.height(4.dp))
            SelectionContainer { Text(cmd.take(4000), style = HqType.Mono.copy(color = s.ink), modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(hqFill2(s)).padding(12.dp)) }
            Spacer(Modifier.height(10.dp))
            Text("输出", style = HqType.Caption.copy(fontWeight = FontWeight.Medium), color = s.ink2)
            Spacer(Modifier.height(4.dp))
            SelectionContainer { Text(b.content.ifBlank { "（暂无输出）" }.take(12000), style = HqType.Mono.copy(color = s.ink), modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(hqFill2(s)).padding(12.dp)) }
            b.imageFilePath?.let { p ->
                Spacer(Modifier.height(10.dp))
                val bmp = remember(p) { runCatching { android.graphics.BitmapFactory.decodeFile(p)?.asImageBitmap() }.getOrNull() }
                if (bmp != null) Image(bmp, "截图", Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)))
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                HqButton("复制", kind = HqButtonKind.SECONDARY, icon = Lx.ContentCopy) { clip.setText(AnnotatedString(b.content.ifBlank { cmd })); OmegaToast.show("已复制", OmegaToastData.Tone.OK) }
                com.openminis.app.agent.jobs.HelperRunner.childSessionIdFrom(b.content)?.let { child -> HqButton("看伙伴的对话", kind = HqButtonKind.SECONDARY) { onTranscript(child); onDismiss() } }
                Spacer(Modifier.weight(1f))
                if (blocks.size > 1) {
                    Text("${idx + 1}/${blocks.size}", style = HqType.Caption, color = s.ink2)
                    HqCircle(Lx.ChevronLeft, "上一步", size = 34.dp) { if (idx > 0) idx-- }
                    HqCircle(Lx.ChevronRight, "下一步", size = 34.dp) { if (idx < blocks.lastIndex) idx++ }
                }
            }
        }
    }
}

