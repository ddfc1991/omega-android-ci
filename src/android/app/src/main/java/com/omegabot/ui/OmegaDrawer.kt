package com.omegabot.ui

import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.openminis.app.MinisApp
import com.openminis.app.data.db.ChatSessionEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

// ───────────────────────── session meta (archive) ─────────────────────────

/**
 * [omegabot 1.0.4] Archive state of chat sessions, persisted next to the
 * session database (prefs file `omega_session_meta`, keyed by session id).
 * A sidecar instead of a new Room column: no schema migration on update.
 * Archived sessions keep their rows and messages, so a deep link or a
 * notification that opens one still works; they only leave the drawer's
 * main list. Deleting a session also drops its id here.
 */
object OmegaSessionMeta {
    private const val FILE = "omega_session_meta"
    private val _archived = MutableStateFlow<Set<String>>(emptySet())
    val archived: StateFlow<Set<String>> = _archived.asStateFlow()
    @Volatile private var loaded = false

    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        _archived.value = runCatching {
            val a = JSONArray(p(ctx).getString("archived", "[]"))
            (0 until a.length()).map { a.getString(it) }.toSet()
        }.getOrDefault(emptySet())
    }

    fun isArchived(id: String) = id in _archived.value

    fun setArchived(ctx: Context, ids: Collection<String>, archived: Boolean) {
        init(ctx)
        val next = if (archived) _archived.value + ids else _archived.value - ids.toSet()
        _archived.value = next
        p(ctx).edit().putString("archived", JSONArray(next.toList()).toString()).apply()
    }

    fun forget(ctx: Context, ids: Collection<String>) = setArchived(ctx, ids, false)
}

/** Latest display titles by session id (filled by the drawer's list). */
object OmegaSessionTitles {
    private val map = MutableStateFlow<Map<String, String>>(emptyMap())
    fun update(m: Map<String, String>) { map.value = m }
    fun titleFor(id: String): String = map.value[id] ?: "后台会话"
}

/**
 * Local fallback title: the key phrase of a message, without filler
 * ("帮我/请/一下/能不能…") or punctuation, ≤14 CJK chars or ≤5 words.
 * Used when the model cannot title a session (no model / offline) and as
 * the drawer's display title for a session still called "New Chat".
 */
object OmegaTitleKeywords {
    private val fillers = listOf(
        "请问", "请你", "请", "帮我", "帮忙", "麻烦", "能不能", "可不可以", "可以", "一下", "我想要", "我想", "我要", "你能", "你可以", "你",
        "给我", "怎么样", "好吗", "吗", "呢", "吧", "呀", "啊", "嗯", "哦", "那个", "这个", "一个",
    )
    private val enFillers = setOf("please", "can", "could", "you", "help", "me", "i", "want", "to", "the", "a", "an", "would", "like", "pls", "hey", "hi")

    fun extract(raw: String?): String? {
        var t = raw ?: return null
        val tag = t.indexOf("<user-attached-files>")
        if (tag >= 0) t = t.substring(0, tag)
        t = t.replace(Regex("https?://\\S+"), " ").replace(Regex("[`*#>\\[\\]()_~|]"), " ").replace(Regex("\\s+"), " ").trim()
        if (t.isEmpty()) return null
        // First clause only.
        t = t.split(Regex("[。！？!?；;\\n]")).firstOrNull { it.isNotBlank() }?.trim() ?: t
        val cjk = t.count { it.code in 0x4E00..0x9FFF }
        return if (cjk >= 2) {
            var c = t
            fillers.forEach { f -> c = c.replace(f, "") }
            c = c.replace(Regex("^[，,、：:\\s]+|[，,、：:\\s]+$"), "").replace(Regex("[，,、]+"), " ").trim()
            if (c.length < 2) c = t
            if (c.length > 14) c.take(14).trimEnd() + "…" else c
        } else {
            val words = t.split(' ').filter { it.isNotBlank() && it.lowercase().trim(',', '.', ':') !in enFillers }
            val pick = (if (words.isEmpty()) t.split(' ') else words).take(5).joinToString(" ").trim(',', '.', ':', ' ')
            pick.replaceFirstChar { it.uppercase() }.take(40).ifBlank { null }
        }
    }
}

// ───────────────────────── kinds & filters ─────────────────────────

enum class SessionKind { CHAT, SCHEDULED, AUTO }

/** Which drawer group a session belongs to (by its source and how it was started). */
fun sessionKind(se: ChatSessionEntity): SessionKind {
    val src = se.source.orEmpty()
    val title = se.title.orEmpty()
    return when {
        src == "omega_auto" || src == "proactive" || src == "notification" || src == "debug" -> SessionKind.AUTO
        src == "scheduled" && (title.startsWith("计划·") || title.startsWith("主动")) -> SessionKind.AUTO
        src == "scheduled" -> SessionKind.SCHEDULED
        else -> SessionKind.CHAT
    }
}

private enum class DrawerFilter(val label: String) { ALL("全部"), CHAT("对话"), SCHEDULED("定时任务"), AUTO("自动") }

fun displayTitle(se: ChatSessionEntity): String {
    val t = se.title?.trim().orEmpty()
    if (t.isNotEmpty() && t != "New Chat" && t != "新会话") return t
    return OmegaTitleKeywords.extract(se.lastMessage) ?: "新对话"
}

private val appScope = MainScope()

private fun dayBucket(ts: Long): String {
    val c = Calendar.getInstance()
    c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
    val today = c.timeInMillis
    return when {
        ts >= today -> "今天"
        ts >= today - 86_400_000L -> "昨天"
        ts >= today - 7 * 86_400_000L -> "近 7 天"
        else -> "更早"
    }
}

// ───────────────────────── drawer ─────────────────────────

/**
 * [omegabot 1.0.4] Session drawer of the 对话 tab (mockup 04): search, 新对话,
 * 技能与智能体, filter chips (全部 / 对话 / 定时任务 / 自动), 置顶, chats by
 * day, automated runs collapsed into one folder per source (定时任务 — one
 * row per task with its run count and latest run, expandable; 自动执行 —
 * planner / proactive / notification runs), and 「已归档」 at the bottom.
 * Rows: swipe left → 归档 (gray) · 删除 (red); long-press → 置顶 / 重命名 /
 * 归档 / 删除 / 多选; multi-select → 批量归档 / 批量删除. Delete confirms,
 * then offers 撤销 for a few seconds.
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun OmegaDrawer(
    visible: Boolean,
    onClose: () -> Unit,
    currentId: String?,
    onOpen: (String) -> Unit,
    onNewChat: () -> Unit,
    onSkills: () -> Unit,
    onSettings: () -> Unit,
    demoMenuFor: String? = null,
    onHome: () -> Unit = {},
    onTab: (Int) -> Unit = {},
    onRoute: (String) -> Unit = {},
    width: androidx.compose.ui.unit.Dp? = null,
) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    remember(ctx) { OmegaSessionMeta.init(ctx); 0 }
    val app = ctx.applicationContext as? MinisApp
    val repo = remember { app?.chatRepositoryOrNull }
    val flow = remember { repo?.dao?.observeSessionsSorted() ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
    val all by flow.collectAsState(initial = emptyList())
    val archived by OmegaSessionMeta.archived.collectAsState()
    val unread by com.openminis.app.service.SessionUnreadStore.ids.collectAsState()
    var hidden by remember { mutableStateOf(setOf<String>()) }
    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable { mutableStateOf(DrawerFilter.ALL) }
    var showArchived by rememberSaveable { mutableStateOf(false) }
    var selecting by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf(setOf<String>()) }
    var openRow by remember { mutableStateOf<String?>(null) }
    var expanded by rememberSaveable { mutableStateOf(setOf<String>()) }
    var renaming by remember { mutableStateOf<ChatSessionEntity?>(null) }
    var confirmDelete by remember { mutableStateOf<List<String>?>(null) }
    var searching by rememberSaveable { mutableStateOf(false) }
    // [omegabot 1.0.6] OpenBot drawer: a clean menu first; the full session list (filters, folders,
    // swipe / long-press actions, 已归档) is one tap away under 全部对话.
    var sessionsPage by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(demoMenuFor) { if (demoMenuFor != null) sessionsPage = true }
    val fmt = remember { SimpleDateFormat("MM-dd HH:mm", Locale.CHINA) }
    val hm = remember { SimpleDateFormat("HH:mm", Locale.CHINA) }

    LaunchedEffect(all) { OmegaSessionTitles.update(all.associate { it.id to displayTitle(it) }) }
    LaunchedEffect(visible) { if (!visible) { selecting = false; selected = emptySet(); openRow = null } }
    BackHandler(enabled = visible) {
        when {
            selecting -> { selecting = false; selected = emptySet() }
            showArchived -> showArchived = false
            sessionsPage -> { sessionsPage = false; searching = false; query = "" }
            else -> onClose()
        }
    }

    fun archive(ids: List<String>, on: Boolean) {
        OmegaSessionMeta.setArchived(ctx, ids, on)
        selecting = false; selected = emptySet(); openRow = null
        val n = ids.size
        OmegaToast.show(OmegaToastData(
            if (on) (if (n == 1) "已归档" else "已归档 $n 个会话") else (if (n == 1) "已恢复" else "已恢复 $n 个会话"),
            actionLabel = "撤销", onAction = { OmegaSessionMeta.setArchived(ctx, ids, !on) }, tone = OmegaToastData.Tone.OK,
        ))
    }
    fun deleteNow(ids: List<String>) {
        hidden = hidden + ids
        selecting = false; selected = emptySet(); openRow = null
        OmegaToast.undo(
            if (ids.size == 1) "已删除「${OmegaSessionTitles.titleFor(ids[0]).take(14)}」" else "已删除 ${ids.size} 个会话",
            undo = { hidden = hidden - ids.toSet() },
            commit = {
                appScope.launch {
                    if (repo != null) ids.forEach { id ->
                        runCatching { com.openminis.app.data.session.SessionDeleter.deleteTree(ctx.applicationContext, repo, id, "omega-drawer") }
                    }
                    OmegaSessionMeta.forget(ctx, ids)
                    OmegaHomeChat.onDeleted(ids)
                    hidden = hidden - ids.toSet()
                }
            },
        )
    }
    fun togglePin(se: ChatSessionEntity) {
        val pinned = se.pinnedAt != null
        appScope.launch(Dispatchers.IO) { repo?.dao?.updatePinnedAt(se.id, if (pinned) null else System.currentTimeMillis()) }
        OmegaToast.show(if (pinned) "已取消置顶" else "已置顶", OmegaToastData.Tone.OK)
    }

    Box(Modifier.fillMaxSize()) {
        AnimatedVisibility(visible, enter = fadeIn(tween(200)), exit = fadeOut(tween(180))) {
            // The home slides right as a rounded card (OmegaShell), so the scrim stays light.
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = if (width != null) 0.22f else 0.55f)).clickable(interactionSource = remember { MutableInteractionSource() }, indication = null, onClick = onClose))
        }
        AnimatedVisibility(
            visible,
            enter = slideInHorizontally(tween(260)) { -it },
            exit = slideOutHorizontally(tween(220)) { -it },
        ) {
            BoxWithConstraints(Modifier.fillMaxHeight()) {
                val w = width ?: (maxWidth * 0.82f).coerceAtMost(360.dp)
                Column(
                    Modifier.width(w).fillMaxHeight().background(if (s.dark) omegaCanvasColor(s).let { if (it == Color.Black) Color(0xFF111114) else it } else s.surface)
                        .statusBarsPadding().navigationBarsPadding().testTag("omega_drawer"),
                ) {
                    // [omegabot 1.0.6] OpenBot workspace header: 52dp tile (face + online dot) · name 24sp bold ▾ · "本地 · N 个会话".
                    val soulH by com.openminis.app.agent.SoulStore.cachedMetadata.collectAsState()
                    val engineH by com.omegabot.core.OmegaEngine.state.collectAsState()
                    if (!sessionsPage) {
                        Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 12.dp, top = 16.dp, bottom = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(54.dp)) {
                                Box(Modifier.size(52.dp).clip(RoundedCornerShape(16.dp)).background(Brush.verticalGradient(listOf(Color(0xFF3A3A40), Color(0xFF26262B)))), contentAlignment = Alignment.Center) { OmegaFace(36.dp) }
                                Box(Modifier.align(Alignment.BottomEnd).size(16.dp).clip(CircleShape).background(omegaCanvasColor(s).let { if (it == Color.Black) Color(0xFF111114) else it }).padding(3.dp).clip(CircleShape).background(if (engineH.modelOk) s.ok else s.warn))
                            }
                            Spacer(Modifier.width(14.dp))
                            Column(Modifier.weight(1f).clip(RoundedCornerShape(12.dp)).pressable { onRoute(com.openminis.app.ui.navigation.Routes.SOUL); onClose() }) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(soulH.name.ifBlank { "Omega" }, style = OmegaType.Title.copy(fontSize = 25.sp, lineHeight = 29.sp, fontWeight = FontWeight.Bold), color = s.ink, maxLines = 1)
                                    Spacer(Modifier.width(4.dp))
                                    OmegaGlyph(OmegaIcons.chevDown, "人格", tint = s.ink2, size = 18.dp)
                                }
                                Text("本地 · ${all.count { !it.isChild }} 个会话", style = OmegaType.Caption.copy(fontSize = 13.5.sp), color = s.ink2, maxLines = 1)
                            }
                        }
                        Spacer(Modifier.height(6.dp))
                        val unreadChats = all.count { !it.isChild && it.id in unread && it.id !in archived }
                        // [omegabot 1.0.8] Drawer = 新对话 + the conversation list (SETTINGS_IA §3). 任务 / 设备 / 外观 /
                        // 记忆 / MCP moved to 我的 (6 groups) and the home's pinned agents; nothing is lost, the menu is short.
                        DrawerMenuItem(OmegaIcons.newChat, "新对话", tag = "omega_drawer_new") { onNewChat(); onClose() }
                        DrawerMenuItem(OmegaIcons.chat, "全部对话", badge = unreadChats, tag = "omega_drawer_all") { sessionsPage = true }
                        val recent = all.filter { !it.isChild && it.id !in archived && it.id !in hidden }.take(14)
                        if (recent.isNotEmpty()) Text("最近", style = OmegaType.Section, color = s.ink2, modifier = Modifier.padding(start = 22.dp, top = 14.dp, bottom = 4.dp))
                        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).testTag("omega_drawer_recent")) {
                            recent.forEach { se ->
                                val cur = se.id == currentId
                                Row(
                                    Modifier.padding(horizontal = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp))
                                        .background(if (cur) s.surface2 else Color.Transparent)
                                        .pressable { onOpen(se.id); onClose() }.padding(horizontal = 14.dp, vertical = 11.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(displayTitle(se), style = OmegaType.Body.copy(fontSize = 15.5.sp), color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                                    if (se.id in unread) { Spacer(Modifier.width(8.dp)); Box(Modifier.size(8.dp).clip(CircleShape).background(s.accent)) }
                                }
                            }
                        }
                        Text(
                            if (engineH.modelOk) "引擎 ${engineH.status.label} · 本地运行" else "模型未配置 · 在「我的」里添加",
                            style = OmegaType.Caption.copy(fontSize = 13.sp), color = s.ink2,
                            modifier = Modifier.padding(start = 20.dp, bottom = 6.dp),
                        )
                    } else {
                    Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 10.dp, top = 10.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(44.dp).clip(CircleShape).pressable { sessionsPage = false; searching = false; query = "" }, contentAlignment = Alignment.Center) {
                            OmegaGlyph(OmegaIcons.chevLeft, "返回", tint = s.ink, size = 22.dp)
                        }
                        Text("全部对话", style = OmegaType.Title.copy(fontSize = 21.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold), color = s.ink, modifier = Modifier.weight(1f))
                        Box(Modifier.size(42.dp).clip(CircleShape).background(if (searching) s.surface2 else Color.Transparent).pressable { searching = !searching; if (!searching) query = "" }, contentAlignment = Alignment.Center) {
                            OmegaGlyph(OmegaIcons.search, "搜索会话", tint = s.ink, size = 20.dp)
                        }
                    }
                    if (searching || query.isNotEmpty()) Row(
                        Modifier.padding(start = 14.dp, end = 14.dp, top = 4.dp).fillMaxWidth().height(46.dp).clip(RoundedCornerShape(23.dp))
                            .background(if (s.dark) s.surface2 else Color.Black.copy(alpha = 0.05f)).border(0.6.dp, s.edge, RoundedCornerShape(23.dp))
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        OmegaGlyph(OmegaIcons.search, null, tint = s.ink2, size = 18.dp)
                        Spacer(Modifier.width(10.dp))
                        BasicTextField(
                            value = query, onValueChange = { query = it }, singleLine = true,
                            textStyle = OmegaType.Body.copy(color = s.ink), cursorBrush = SolidColor(s.accent),
                            modifier = Modifier.weight(1f),
                            decorationBox = { inner -> Box { if (query.isEmpty()) Text("搜索会话", style = OmegaType.Body, color = s.ink2); inner() } },
                        )
                        if (query.isNotEmpty()) OmegaGlyph(OmegaIcons.x, "清除", tint = s.ink2, size = 18.dp, modifier = Modifier.pressable { query = "" })
                    }
                    if (selecting) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("已选 ${selected.size}", style = OmegaType.Row, color = s.ink, modifier = Modifier.weight(1f))
                            OmegaPillButton(if (showArchived) "恢复" else "归档", enabled = selected.isNotEmpty()) { archive(selected.toList(), !showArchived) }
                            Spacer(Modifier.width(8.dp))
                            OmegaPillButton("删除", danger = true, enabled = selected.isNotEmpty()) { confirmDelete = selected.toList() }
                            Spacer(Modifier.width(8.dp))
                            Text("取消", style = OmegaType.Body, color = s.ink2, modifier = Modifier.pressable { selecting = false; selected = emptySet() })
                        }
                    } else if (showArchived) {
                        Row(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Box(Modifier.size(40.dp).clip(CircleShape).pressable { showArchived = false }, contentAlignment = Alignment.Center) { OmegaGlyph(OmegaIcons.chevLeft, "返回", tint = s.ink, size = 20.dp) }
                            Text("已归档", style = OmegaType.Row, color = s.ink)
                        }
                    } else {
                        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DrawerFilter.entries.forEach { f ->
                                val sel = f == filter
                                Text(
                                    f.label, style = OmegaType.Caption.copy(fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal),
                                    color = if (sel) s.onAccent else s.ink2,
                                    modifier = Modifier.clip(RoundedCornerShape(50)).background(if (sel) s.accent else s.glass)
                                        .pressable { filter = f }.padding(horizontal = 12.dp, vertical = 6.dp),
                                )
                            }
                        }
                    }

                    // Data
                    val q = query.trim()
                    val base = all.filter { !it.isChild && it.id !in hidden && (q.isEmpty() || displayTitle(it).contains(q, true) || it.lastMessage.orEmpty().contains(q, true)) }
                    val live = base.filter { it.id !in archived }
                    val arch = base.filter { it.id in archived }

                    LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
                        @Composable
                        fun row(se: ChatSessionEntity, indent: Boolean = false, sub: String? = null) {
                            SessionRow(
                                se = se, title = displayTitle(se), sub = sub, indent = indent,
                                current = se.id == currentId, unread = se.id in unread,
                                selecting = selecting, isSelected = se.id in selected,
                                open = openRow == se.id, archivedView = showArchived,
                                forceMenu = demoMenuFor == se.id,
                                onOpenChange = { o -> openRow = if (o) se.id else if (openRow == se.id) null else openRow },
                                onClick = {
                                    if (selecting) selected = if (se.id in selected) selected - se.id else selected + se.id
                                    else { onOpen(se.id); onClose() }
                                },
                                onPin = { togglePin(se) },
                                onRename = { renaming = se },
                                onArchive = { archive(listOf(se.id), !showArchived) },
                                onDelete = { confirmDelete = listOf(se.id) },
                                onSelect = { haptics.long(); selecting = true; selected = setOf(se.id) },
                            )
                        }
                        if (showArchived) {
                            if (arch.isEmpty()) item { Text("没有已归档的会话", style = OmegaType.Body, color = s.ink2, modifier = Modifier.padding(20.dp)) }
                            items(arch, key = { "a" + it.id }) { se -> row(se, sub = fmt.format(Date(se.updatedAt))) }
                            return@LazyColumn
                        }
                        val chats = live.filter { sessionKind(it) == SessionKind.CHAT }
                        val sched = live.filter { sessionKind(it) == SessionKind.SCHEDULED }
                        val auto = live.filter { sessionKind(it) == SessionKind.AUTO }
                        val showChats = filter == DrawerFilter.ALL || filter == DrawerFilter.CHAT
                        val showSched = filter == DrawerFilter.ALL || filter == DrawerFilter.SCHEDULED
                        val showAuto = filter == DrawerFilter.ALL || filter == DrawerFilter.AUTO

                        if (showChats) {
                            val pinned = chats.filter { it.pinnedAt != null }.sortedByDescending { it.pinnedAt }
                            if (pinned.isNotEmpty()) {
                                item(key = "h-pin") { GroupLabel("置顶") }
                                items(pinned, key = { "p" + it.id }) { se -> row(se) }
                            }
                        }
                        // Automated runs: one folder per source, one row per scheduled task.
                        if (showSched && sched.isNotEmpty()) {
                            val byTask = sched.groupBy { it.title?.trim().orEmpty().ifEmpty { "定时任务" } }.toList().sortedByDescending { (_, l) -> l.maxOf { it.updatedAt } }
                            val open = filter == DrawerFilter.SCHEDULED || "sched" in expanded
                            item(key = "f-sched") {
                                FolderRow(OmegaIcons.clock, "定时任务", "${byTask.size} 个任务 · ${sched.size} 次运行 · 最近 ${hm.format(Date(sched.maxOf { it.updatedAt }))}", open,
                                    unread = sched.count { it.id in unread }) { expanded = if ("sched" in expanded) expanded - "sched" else expanded + "sched" }
                            }
                            if (open) byTask.forEach { (task, runs) ->
                                val latest = runs.maxByOrNull { it.updatedAt }!!
                                val key = "t:$task"
                                val tOpen = key in expanded
                                item(key = "ft-$task") {
                                    TaskFolderRow(task, "${runs.size} 次 · 最近 ${fmt.format(Date(latest.updatedAt))}", tOpen, runs.count { it.id in unread },
                                        onOpenLatest = { onOpen(latest.id); onClose() },
                                        onToggle = { expanded = if (tOpen) expanded - key else expanded + key })
                                }
                                if (tOpen) items(runs.sortedByDescending { it.updatedAt }, key = { "r" + it.id }) { se -> row(se, indent = true, sub = fmt.format(Date(se.updatedAt))) }
                            }
                        }
                        if (showAuto && auto.isNotEmpty()) {
                            val open = filter == DrawerFilter.AUTO || "auto" in expanded
                            item(key = "f-auto") {
                                FolderRow(OmegaIcons.zap, "自动执行", "${auto.size} 次 · 主动引擎 / 计划 / 通知触发 · 最近 ${hm.format(Date(auto.maxOf { it.updatedAt }))}", open,
                                    unread = auto.count { it.id in unread }) { expanded = if ("auto" in expanded) expanded - "auto" else expanded + "auto" }
                            }
                            if (open) items(auto.sortedByDescending { it.updatedAt }.take(200), key = { "u" + it.id }) { se -> row(se, indent = true, sub = fmt.format(Date(se.updatedAt))) }
                        }
                        if (showChats) {
                            val rest = chats.filter { it.pinnedAt == null }.sortedByDescending { it.updatedAt }.take(400)
                            rest.groupBy { dayBucket(it.updatedAt) }.forEach { (bucket, list) ->
                                item(key = "h-$bucket") { GroupLabel(bucket) }
                                items(list, key = { "c" + it.id }) { se -> row(se) }
                            }
                            if (chats.isEmpty() && q.isEmpty()) item { OmegaIllustratedEmpty(title = "还没有对话", body = "说第一句话，会话会出现在这里。", cta = "新对话", onCta = { onNewChat(); onClose() }, badge = OmegaIcons.newChat) } // [1.0.7]
                        }
                        if (q.isNotEmpty() && live.isEmpty()) item { Text("没有找到「$q」", style = OmegaType.Body, color = s.ink2, modifier = Modifier.padding(20.dp)) }
                        item(key = "archived-entry") {
                            Spacer(Modifier.height(8.dp))
                            Row(
                                Modifier.fillMaxWidth().pressable { showArchived = true; openRow = null }.padding(horizontal = 20.dp, vertical = 12.dp).testTag("omega_drawer_archived"),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                OmegaGlyph(OmegaIcons.box, null, tint = s.ink2, size = 18.dp)
                                Spacer(Modifier.width(12.dp))
                                Text("已归档", style = OmegaType.Body, color = s.ink2, modifier = Modifier.weight(1f))
                                Text(arch.size.toString(), style = OmegaType.Caption, color = s.ink2)
                                Spacer(Modifier.width(6.dp))
                                OmegaGlyph(OmegaIcons.chevRight, null, tint = s.ink2, size = 16.dp)
                            }
                        }
                    }
                    } // sessionsPage
                    // Footer
                    Box(Modifier.padding(horizontal = 18.dp).fillMaxWidth().height(0.6.dp).background(s.edge.copy(alpha = 0.6f)))
                    // [omegabot 1.0.6] Account row (OpenBot): round avatar · 我的 (bold) · 账号、模型、保险库与设置 · ›.
                    Row(Modifier.fillMaxWidth().pressable { onSettings(); onClose() }.padding(horizontal = 16.dp, vertical = 14.dp).testTag("omega_drawer_me"), verticalAlignment = Alignment.CenterVertically) {
                        Box(Modifier.size(42.dp).clip(CircleShape).background(s.surface2), contentAlignment = Alignment.Center) { OmegaFace(30.dp) }
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("我的", style = OmegaType.Row.copy(fontWeight = FontWeight.Bold), color = s.ink)
                            Text("账号、模型、保险库与设置", style = OmegaType.Caption, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        OmegaGlyph(OmegaIcons.chevRight, "设置", tint = s.ink2, size = 18.dp)
                    }
                }
            }
        }
    }

    renaming?.let { se ->
        var text by remember(se.id) { mutableStateOf(displayTitle(se)) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            containerColor = if (s.dark) s.surface2 else Color.White,
            title = { Text("重命名", color = s.ink) },
            text = { OmegaFilledField("标题", text, { text = it }) },
            confirmButton = {
                TextButton(onClick = {
                    val t = text.trim()
                    renaming = null
                    if (t.isNotEmpty()) appScope.launch(Dispatchers.IO) { repo?.updateSessionTitle(se.id, t) }
                }) { Text("保存", color = s.accent) }
            },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text("取消", color = s.ink2) } },
        )
    }
    confirmDelete?.let { ids ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            containerColor = if (s.dark) s.surface2 else Color.White,
            title = { Text(if (ids.size == 1) "删除这个会话？" else "删除 ${ids.size} 个会话？", color = s.ink) },
            text = { Text("消息和附件会一起删除。几秒内可以撤销。", color = s.ink2) },
            confirmButton = { TextButton(onClick = { confirmDelete = null; deleteNow(ids) }) { Text("删除", color = s.bad) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("取消", color = s.ink2) } },
        )
    }
}

/** OpenBot drawer row: 22dp line glyph · 17sp label, ~48dp tall, no tile, optional count. */
@Composable
private fun DrawerMenuItem(glyph: OmegaGlyphDef, title: String, badge: Int = 0, tag: String? = null, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(
        Modifier.padding(horizontal = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).pressable(onClick = onClick)
            .then(if (tag != null) Modifier.testTag(tag) else Modifier).padding(horizontal = 14.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        OmegaGlyph(glyph, null, tint = s.ink, size = 22.dp)
        Spacer(Modifier.width(18.dp))
        Text(title, style = OmegaType.Row.copy(fontSize = 17.sp, lineHeight = 22.sp, fontWeight = FontWeight.Normal), color = s.ink, modifier = Modifier.weight(1f))
        if (badge > 0) OmegaBadge(badge)
    }
}

@Composable
private fun DrawerAction(glyph: OmegaGlyphDef, title: String, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().pressable(onClick = onClick).padding(horizontal = 14.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(s.glass), contentAlignment = Alignment.Center) { OmegaGlyph(glyph, null, tint = s.ink, size = 20.dp) }
        Spacer(Modifier.width(14.dp))
        Text(title, style = OmegaType.Row, color = s.ink)
    }
}

@Composable
private fun GroupLabel(text: String) {
    val s = LocalOmegaSkin.current
    Text(text, style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(start = 20.dp, top = 14.dp, bottom = 4.dp))
}

@Composable
private fun FolderRow(glyph: OmegaGlyphDef, title: String, sub: String, open: Boolean, unread: Int, onToggle: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(
        Modifier.padding(horizontal = 8.dp, vertical = 2.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).pressable(onClick = onToggle).padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(32.dp).clip(RoundedCornerShape(10.dp)).background(s.accent.copy(alpha = 0.14f)), contentAlignment = Alignment.Center) { OmegaGlyph(glyph, null, tint = s.accent, size = 18.dp) }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = OmegaType.Row, color = s.ink)
            Text(sub, style = OmegaType.Caption, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        OmegaBadge(unread)
        Spacer(Modifier.width(6.dp))
        OmegaGlyph(if (open) OmegaIcons.chevDown else OmegaIcons.chevRight, if (open) "收起" else "展开", tint = s.ink2, size = 18.dp)
    }
}

@Composable
private fun TaskFolderRow(task: String, sub: String, open: Boolean, unread: Int, onOpenLatest: () -> Unit, onToggle: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(Modifier.padding(start = 28.dp, end = 8.dp).fillMaxWidth().clip(RoundedCornerShape(12.dp)).pressable(onClick = onOpenLatest).padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(task, style = OmegaType.Body.copy(fontWeight = FontWeight.SemiBold), color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, style = OmegaType.Caption, color = s.ink2, maxLines = 1)
        }
        OmegaBadge(unread)
        Box(Modifier.size(36.dp).clip(CircleShape).pressable(onClick = onToggle), contentAlignment = Alignment.Center) {
            OmegaGlyph(if (open) OmegaIcons.chevDown else OmegaIcons.chevRight, if (open) "收起运行记录" else "展开运行记录", tint = s.ink2, size = 16.dp)
        }
    }
}

/** One session row with swipe-left actions (归档 gray · 删除 red) and the long-press menu. */
@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun SessionRow(
    se: ChatSessionEntity,
    title: String,
    sub: String?,
    indent: Boolean,
    current: Boolean,
    unread: Boolean,
    selecting: Boolean,
    isSelected: Boolean,
    open: Boolean,
    archivedView: Boolean,
    forceMenu: Boolean,
    onOpenChange: (Boolean) -> Unit,
    onClick: () -> Unit,
    onPin: () -> Unit,
    onRename: () -> Unit,
    onArchive: () -> Unit,
    onDelete: () -> Unit,
    onSelect: () -> Unit,
) {
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val density = LocalDensity.current
    val revealPx = with(density) { 148.dp.toPx() }
    val offset = remember(se.id) { Animatable(0f) }
    val scope = rememberCoroutineScope()
    var menu by remember { mutableStateOf(false) }
    LaunchedEffect(forceMenu) { if (forceMenu) menu = true }
    LaunchedEffect(open) {
        when {
            !open && offset.value != 0f -> offset.animateTo(0f, tween(180))
            open && offset.value == 0f -> offset.animateTo(-revealPx, tween(180))
            else -> Unit
        }
    }
    val drag = rememberDraggableState { d -> scope.launch { offset.snapTo((offset.value + d).coerceIn(-revealPx, 0f)) } }
    // [omegabot 1.0.6] 全部对话 rows follow the home list anatomy: per-chat face · title + time · grey last-message line.
    val face = !indent && !selecting
    val line2 = sub ?: if (!indent) se.lastMessage?.replace('\n', ' ')?.replace("**", "")?.replace("`", "")?.trim()?.takeIf { it.isNotEmpty() } else null
    val hm = remember { SimpleDateFormat("HH:mm", Locale.CHINA) }
    val md = remember { SimpleDateFormat("M月d日", Locale.CHINA) }
    Box(Modifier.fillMaxWidth().padding(start = if (indent) 20.dp else 0.dp).height(if (!indent) 64.dp else if (line2 != null) 58.dp else 48.dp)) {
        // Actions behind the row (only while it is swiped: the row itself is transparent at rest).
        if (offset.value != 0f || open) Row(Modifier.matchParentSize().padding(end = 8.dp), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.width(70.dp).fillMaxHeight().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(Color(0xFF6B6B73))
                    .pressable { onOpenChange(false); onArchive() }.testTag("omega_swipe_archive"),
                contentAlignment = Alignment.Center,
            ) { Text(if (archivedView) "恢复" else "归档", style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = Color.White) }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.width(70.dp).fillMaxHeight().padding(vertical = 4.dp).clip(RoundedCornerShape(12.dp)).background(s.bad)
                    .pressable { onOpenChange(false); onDelete() }.testTag("omega_swipe_delete"),
                contentAlignment = Alignment.Center,
            ) { Text("删除", style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = Color.White) }
        }
        Row(
            Modifier.matchParentSize().offset { IntOffset(offset.value.roundToInt(), 0) }
                .padding(horizontal = 8.dp, vertical = 2.dp).clip(RoundedCornerShape(12.dp))
                .background(
                    when {
                        isSelected -> s.accent.copy(alpha = 0.18f)
                        current -> if (s.dark) s.surface2 else Color.Black.copy(alpha = 0.06f)
                        offset.value != 0f -> if (s.dark) Color(0xFF111114) else s.surface
                        else -> Color.Transparent
                    },
                )
                .draggable(
                    state = drag, orientation = Orientation.Horizontal, enabled = !selecting,
                    onDragStopped = { v ->
                        val openIt = offset.value < -revealPx * 0.4f || v < -1200f
                        offset.animateTo(if (openIt) -revealPx else 0f, tween(180))
                        onOpenChange(openIt)
                    },
                )
                .combinedClickable(
                    interactionSource = remember { MutableInteractionSource() }, indication = null,
                    onClick = { if (offset.value != 0f) onOpenChange(false) else onClick() },
                    onLongClick = { if (!selecting) { haptics.long(); menu = true } },
                )
                .padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (selecting) {
                Box(
                    Modifier.size(20.dp).clip(CircleShape).then(if (isSelected) Modifier.background(s.accent) else Modifier.border(1.4.dp, s.ink2, CircleShape)),
                    contentAlignment = Alignment.Center,
                ) { if (isSelected) OmegaGlyph(OmegaIcons.check, null, tint = s.onAccent, size = 14.dp) }
                Spacer(Modifier.width(10.dp))
            }
            if (se.pinnedAt != null && !indent) { OmegaGlyph(OmegaIcons.pin, "已置顶", tint = s.ink2, size = 15.dp); Spacer(Modifier.width(8.dp)) }
            if (face) { OmegaThreadFace(se.id, 40.dp, unread = unread); Spacer(Modifier.width(12.dp)) }
            else if (unread) { Box(Modifier.size(7.dp).clip(CircleShape).background(s.accent)); Spacer(Modifier.width(8.dp)) }
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        title, style = OmegaType.Body.copy(fontSize = OmegaType.Body.fontSize * 1.04f, fontWeight = if (!indent) FontWeight.SemiBold else OmegaType.Body.fontWeight),
                        color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f),
                    )
                    if (!indent && sub == null) {
                        Spacer(Modifier.width(8.dp))
                        Text(shortTime(se.updatedAt, hm, md), style = OmegaType.Caption, color = s.ink2, maxLines = 1)
                    }
                }
                if (line2 != null) Text(line2, style = OmegaType.Caption, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, modifier = Modifier.testTag("omega_session_menu")) {
            if (!archivedView) DropdownMenuItem(text = { Text(if (se.pinnedAt != null) "取消置顶" else "置顶") }, leadingIcon = { OmegaGlyph(OmegaIcons.pin, null, size = 18.dp) }, onClick = { menu = false; onPin() })
            DropdownMenuItem(text = { Text("重命名") }, leadingIcon = { OmegaGlyph(OmegaIcons.pen, null, size = 18.dp) }, onClick = { menu = false; onRename() })
            DropdownMenuItem(text = { Text(if (archivedView) "恢复" else "归档") }, leadingIcon = { OmegaGlyph(OmegaIcons.box, null, size = 18.dp) }, onClick = { menu = false; onArchive() })
            DropdownMenuItem(text = { Text("多选") }, leadingIcon = { OmegaGlyph(OmegaIcons.check, null, size = 18.dp) }, onClick = { menu = false; onSelect() })
            DropdownMenuItem(text = { Text("删除", color = s.bad) }, leadingIcon = { OmegaGlyph(OmegaIcons.trash, null, tint = s.bad, size = 18.dp) }, onClick = { menu = false; onDelete() })
        }
    }
}
