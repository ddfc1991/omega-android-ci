package com.omegabot.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.omegabot.core.OmegaEngine
import com.omegabot.core.OmegaPlanner
import com.omegabot.core.PlanState
import com.openminis.app.MinisApp
import com.openminis.app.data.db.ChatSessionEntity
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.random.Random

/*
 * [omegabot 1.0.5] OpenBot-style layer ("融合 OpenBot"): the OmegaBot features stay,
 * the screens take OpenBot's mobile layout — a home with pinned agents, a chat list
 * card and a search/compose pill at the bottom; a chat screen with a back button, a
 * centred agent capsule and coloured user bubbles; a workspace drawer with a plain
 * menu and the account row at the bottom. Everything here is drawn from scratch in
 * Compose from public screenshots (Play listing / openbot.run); no OpenBot code or
 * assets are used (nightly-labs/openbot is PolyForm Noncommercial).
 */

// ───────────────────────── 聊天颜色 (your bubbles) ─────────────────────────

enum class OmegaChatColor(val id: String, val title: String, val color: Color) {
    MAGENTA("magenta", "品红", Color(0xFFCF46BE)),
    LILAC("lilac", "丁香紫", Color(0xFF8A5CE6)),
    BLUE("blue", "海蓝", Color(0xFF3F6FE8)),
    GREEN("green", "青绿", Color(0xFF1F9E6B)),
    ORANGE("orange", "暖橙", Color(0xFFD9692B)),
    GRAPHITE("graphite", "石墨", Color(0xFF3A3A40)),
    ;

    companion object {
        fun byId(id: String?): OmegaChatColor = entries.firstOrNull { it.id == id } ?: MAGENTA
    }
}

/** Persisted chat colour (外观 › 聊天颜色). Read by MinisTheme for the user bubble. */
object OmegaChatColorPrefs {
    private val _color = MutableStateFlow(OmegaChatColor.MAGENTA)
    val color: StateFlow<OmegaChatColor> = _color.asStateFlow()
    @Volatile private var loaded = false
    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        _color.value = OmegaChatColor.byId(OmegaPrefs.p(ctx).getString("chat_color", null))
    }
    fun set(ctx: Context, c: OmegaChatColor) {
        OmegaPrefs.p(ctx).edit().putString("chat_color", c.id).apply()
        _color.value = c
    }
}

// ───────────────────────── 背景场景 (backdrop scenes) ─────────────────────────

enum class OmegaScene(val id: String, val title: String, val desc: String) {
    NONE("none", "无", "纯色背景"),
    DUNES("dunes", "沙丘", "暖色低多边形沙丘，压在画面下方"),
    NIGHT("night", "星夜", "稀疏星点 + 一点蓝紫天光"),
    AURORA("aurora", "极光", "皮肤主色的柔光在顶部流动"),
    ;

    companion object {
        fun byId(id: String?): OmegaScene = entries.firstOrNull { it.id == id } ?: NONE
    }
}

object OmegaScenePrefs {
    private val _scene = MutableStateFlow(OmegaScene.NONE)
    val scene: StateFlow<OmegaScene> = _scene.asStateFlow()
    @Volatile private var loaded = false
    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        _scene.value = OmegaScene.byId(OmegaPrefs.p(ctx).getString("scene", null))
    }
    fun set(ctx: Context, sc: OmegaScene) {
        OmegaPrefs.p(ctx).edit().putString("scene", sc.id).apply()
        _scene.value = sc
    }
}

/** Paints [scene] over the canvas colour (already drawn). Static: no animation, cheap to redraw. */
fun DrawScope.drawOmegaScene(scene: OmegaScene, s: OmegaSkin) {
    val w = size.width; val h = size.height
    when (scene) {
        OmegaScene.NONE -> Unit
        OmegaScene.DUNES -> {
            // Layered low-poly ridges, darker toward the front, faded into the canvas at the top.
            val base = if (s.dark) 0.22f else 0.42f
            val layers = listOf(
                Triple(0.62f, Color(0xFFB98F7A), 0.75f),
                Triple(0.72f, Color(0xFF9C7462), 0.85f),
                Triple(0.83f, Color(0xFF7A5747), 0.95f),
            )
            val rnd = Random(7)
            layers.forEachIndexed { li, (top, col, a) ->
                val p = Path()
                p.moveTo(0f, h)
                val n = 7 + li * 2
                for (i in 0..n) {
                    val x = w * i / n
                    val y = h * top + (rnd.nextFloat() - 0.5f) * h * 0.07f
                    p.lineTo(x, y)
                }
                p.lineTo(w, h); p.close()
                drawPath(p, Brush.verticalGradient(listOf(col.copy(alpha = base * a), col.copy(alpha = base * a * 0.55f)), h * top - h * 0.05f, h))
                // facets: a few lighter triangles on each ridge
                for (i in 0 until n step 2) {
                    val x0 = w * i / n; val x1 = w * (i + 1) / n
                    val t = Path().apply { moveTo(x0, h * (top + 0.03f)); lineTo(x1, h * (top - 0.01f)); lineTo((x0 + x1) / 2f, h * (top + 0.09f)); close() }
                    drawPath(t, Color.White.copy(alpha = base * 0.10f))
                }
            }
            drawRect(Brush.verticalGradient(listOf(Color.Transparent, omegaCanvasColor(s).copy(alpha = 0.35f)), h * 0.85f, h))
        }
        OmegaScene.NIGHT -> {
            drawRect(Brush.verticalGradient(listOf(Color(0xFF1B1E3A).copy(alpha = if (s.dark) 0.55f else 0.25f), Color.Transparent), 0f, h * 0.7f))
            val rnd = Random(11)
            repeat(90) {
                val x = rnd.nextFloat() * w; val y = rnd.nextFloat() * h * 0.75f
                val r = (0.6f + rnd.nextFloat() * 1.6f) * density
                drawCircle((if (s.dark) Color.White else Color(0xFF3A3F6B)).copy(alpha = 0.15f + rnd.nextFloat() * 0.45f), r, Offset(x, y))
            }
        }
        OmegaScene.AURORA -> {
            drawCircle(Brush.radialGradient(listOf(s.accent.copy(alpha = 0.30f), Color.Transparent), Offset(w * 0.25f, h * 0.08f), w * 0.75f), w * 0.75f, Offset(w * 0.25f, h * 0.08f))
            drawCircle(Brush.radialGradient(listOf(Color(0xFF2DD4BF).copy(alpha = 0.18f), Color.Transparent), Offset(w * 0.85f, h * 0.18f), w * 0.6f), w * 0.6f, Offset(w * 0.85f, h * 0.18f))
        }
    }
}

// ───────────────────────── agent faces ─────────────────────────

/** Body shapes for the pinned "agents" (Omega's own pebble stays [OmegaFace]). */
enum class OmegaBlobShape { CLOUD, SQUIRCLE, TRIANGLE, PILL }

/** A soft blob with two dark oval eyes, in the PebbleFace family. Static (list rows stay cheap). */
@Composable
fun OmegaBlobFace(shape: OmegaBlobShape, color: Color, size: Dp, modifier: Modifier = Modifier, badge: Int = 0) {
    val s = LocalOmegaSkin.current
    Box(modifier.size(size)) {
        Canvas(Modifier.fillMaxSize()) {
            val w = this.size.width; val h = this.size.height
            val body = Path()
            var eyeY = h * 0.42f
            when (shape) {
                OmegaBlobShape.SQUIRCLE -> {
                    val r = w * 0.30f
                    body.addRoundRect(androidx.compose.ui.geometry.RoundRect(w * 0.04f, h * 0.08f, w * 0.96f, h * 0.92f, androidx.compose.ui.geometry.CornerRadius(r, r)))
                }
                OmegaBlobShape.TRIANGLE -> {
                    body.moveTo(w * 0.5f, h * 0.06f)
                    body.cubicTo(w * 0.58f, h * 0.06f, w * 0.98f, h * 0.70f, w * 0.97f, h * 0.82f)
                    body.cubicTo(w * 0.96f, h * 0.94f, w * 0.04f, h * 0.94f, w * 0.03f, h * 0.82f)
                    body.cubicTo(w * 0.02f, h * 0.70f, w * 0.42f, h * 0.06f, w * 0.5f, h * 0.06f)
                    body.close(); eyeY = h * 0.56f
                }
                OmegaBlobShape.CLOUD -> {
                    body.moveTo(w * 0.16f, h * 0.80f)
                    body.cubicTo(w * 0.00f, h * 0.80f, w * 0.00f, h * 0.52f, w * 0.17f, h * 0.50f)
                    body.cubicTo(w * 0.14f, h * 0.26f, w * 0.40f, h * 0.14f, w * 0.52f, h * 0.30f)
                    body.cubicTo(w * 0.62f, h * 0.12f, w * 0.92f, h * 0.20f, w * 0.86f, h * 0.46f)
                    body.cubicTo(w * 1.02f, h * 0.50f, w * 1.00f, h * 0.80f, w * 0.84f, h * 0.80f)
                    body.close(); eyeY = h * 0.46f
                }
                OmegaBlobShape.PILL -> {
                    body.addRoundRect(androidx.compose.ui.geometry.RoundRect(w * 0.02f, h * 0.22f, w * 0.98f, h * 0.78f, androidx.compose.ui.geometry.CornerRadius(h * 0.28f, h * 0.28f)))
                    eyeY = h * 0.40f
                }
            }
            drawPath(body, Brush.verticalGradient(listOf(lighten(color, 0.12f), color, darken(color, 0.80f)), 0f, h))
            val ew = w * 0.10f; val eh = h * 0.15f; val gap = w * 0.06f
            val eye = Color.Black.copy(alpha = 0.62f)
            drawOval(eye, Offset(w * 0.5f - gap - ew, eyeY), Size(ew, eh))
            drawOval(eye, Offset(w * 0.5f + gap, eyeY), Size(ew, eh))
        }
        if (badge > 0) {
            Box(
                Modifier.align(Alignment.BottomEnd).offset(x = 3.dp, y = 3.dp).size(18.dp).clip(CircleShape).background(s.bg).padding(2.dp)
                    .clip(CircleShape).background(Color(0xFF4A2A63)),
                contentAlignment = Alignment.Center,
            ) { Text(badgeText(badge), color = Color.White, fontSize = 9.sp, fontWeight = FontWeight.Bold, lineHeight = 10.sp, maxLines = 1) }
        }
    }
}

private fun lighten(c: Color, f: Float) = Color(c.red + (1 - c.red) * f, c.green + (1 - c.green) * f, c.blue + (1 - c.blue) * f, c.alpha)
private fun darken(c: Color, f: Float) = Color(c.red * f, c.green * f, c.blue * f, c.alpha)

// ───────────────────────── small pieces ─────────────────────────

/** Round, quiet top-bar button (OpenBot style): 44dp, surface2 fill, 22dp glyph. */
@Composable
fun OmegaRoundButton(glyph: OmegaGlyphDef, contentDescription: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Box(
        modifier.size(44.dp).clip(CircleShape).background(if (s.dark) s.surface2 else s.surface2).pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { OmegaGlyph(glyph, contentDescription, tint = s.ink, size = 21.dp) }
}

@Composable
private fun SectionHeader(title: String, count: Int, open: Boolean, onToggle: () -> Unit, onMore: (() -> Unit)?) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().padding(start = 18.dp, end = 10.dp, top = 14.dp, bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Row(Modifier.clip(RoundedCornerShape(10.dp)).pressable(onClick = onToggle).padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            OmegaGlyph(OmegaIcons.folder, null, tint = s.ink2, size = 17.dp)
            Spacer(Modifier.width(8.dp))
            Text(title, style = OmegaType.Body, color = s.ink2)
            Spacer(Modifier.width(4.dp))
            OmegaGlyph(if (open) OmegaIcons.chevDown else OmegaIcons.chevRight, if (open) "收起" else "展开", tint = s.ink2, size = 15.dp)
            if (count > 0) {
                Spacer(Modifier.width(8.dp))
                Box(Modifier.widthIn(min = 20.dp).height(20.dp).clip(RoundedCornerShape(10.dp)).background(Color(0xFF1E7BF2)).padding(horizontal = 5.dp), contentAlignment = Alignment.Center) {
                    Text(badgeText(count), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, lineHeight = 12.sp, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.weight(1f))
        if (onMore != null) Box(Modifier.size(36.dp).clip(CircleShape).pressable(onClick = onMore), contentAlignment = Alignment.Center) {
            OmegaGlyph(OmegaIcons.more, "查看全部", tint = s.ink2, size = 18.dp)
        }
    }
}

private fun shortTime(ts: Long, hm: SimpleDateFormat, md: SimpleDateFormat): String {
    val c = Calendar.getInstance()
    c.set(Calendar.HOUR_OF_DAY, 0); c.set(Calendar.MINUTE, 0); c.set(Calendar.SECOND, 0); c.set(Calendar.MILLISECOND, 0)
    return if (ts >= c.timeInMillis) hm.format(Date(ts)) else md.format(Date(ts))
}

/** One list row: avatar · bold title + time · two grey lines (OpenBot chat-list rhythm). */
@Composable
private fun ListRowOB(avatar: @Composable () -> Unit, title: String, time: String, line1: String?, line2: String?, unread: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val s = LocalOmegaSkin.current
    Row(
        modifier.fillMaxWidth().pressable(onClick = onClick).padding(horizontal = 18.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(52.dp), contentAlignment = Alignment.Center) { avatar() }
        Spacer(Modifier.width(14.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (unread) { Box(Modifier.size(8.dp).clip(CircleShape).background(Color(0xFF1E7BF2))); Spacer(Modifier.width(6.dp)) }
                Text(title, style = OmegaType.Row.copy(fontSize = 16.sp, fontWeight = FontWeight.Bold), color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                Spacer(Modifier.width(8.dp))
                Text(time, style = OmegaType.Caption, color = s.ink2, maxLines = 1)
            }
            if (!line1.isNullOrBlank()) Text(line1, style = OmegaType.Body.copy(fontSize = 13.5.sp, lineHeight = 18.sp), color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (!line2.isNullOrBlank()) Text(line2, style = OmegaType.Body.copy(fontSize = 14.sp, lineHeight = 19.sp), color = s.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private data class PinnedAgent(val name: String, val sub: String, val face: @Composable () -> Unit, val onClick: () -> Unit)

// ───────────────────────── home ─────────────────────────

/**
 * [omegabot 1.0.5] The 对话 tab's home, OpenBot layout: round sidebar / more buttons,
 * a row of pinned agents (Omega · 规划 · 设备 · 沙箱), the 对话 list and the 任务 list
 * under folder headers, and a pill at the bottom that searches the list while you type
 * and starts a new chat with the text on 发送.
 */
@OptIn(ExperimentalFoundationApi::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
fun OmegaAgentHome(
    nav: NavController,
    bottomInset: Dp,
    onOpenDrawer: () -> Unit,
    onOpenEngine: () -> Unit,
    onTab: (Int) -> Unit,
) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val engine by OmegaEngine.state.collectAsState()
    val app = ctx.applicationContext as? MinisApp
    val flow = remember { app?.chatRepositoryOrNull?.dao?.observeSessionsSorted() ?: kotlinx.coroutines.flow.flowOf(emptyList()) }
    val all by flow.collectAsState(initial = emptyList())
    remember(ctx) { OmegaSessionMeta.init(ctx); 0 }
    val archived by OmegaSessionMeta.archived.collectAsState()
    val unread by com.openminis.app.service.SessionUnreadStore.ids.collectAsState()
    val plans by OmegaPlanner.plans.collectAsState()
    var query by rememberSaveable { mutableStateOf("") }
    var chatsOpen by rememberSaveable { mutableStateOf(true) }
    var tasksOpen by rememberSaveable { mutableStateOf(true) }
    var menu by remember { mutableStateOf(false) }
    val hm = remember { SimpleDateFormat("HH:mm", Locale.CHINA) }
    val md = remember { SimpleDateFormat("M月d日", Locale.CHINA) }
    val soul by com.openminis.app.agent.SoulStore.cachedMetadata.collectAsState()
    val omegaName = soul.name.ifBlank { "Omega" }

    val q = query.trim()
    val chats = all.filter { !it.isChild && it.id !in archived && sessionKind(it) == SessionKind.CHAT }
        .filter { q.isEmpty() || displayTitle(it).contains(q, true) || it.lastMessage.orEmpty().contains(q, true) }
        .sortedWith(compareByDescending<ChatSessionEntity> { it.pinnedAt ?: 0L }.thenByDescending { it.updatedAt })
        .take(60)
    val auto = all.filter { !it.isChild && it.id !in archived && sessionKind(it) != SessionKind.CHAT }
    val tasks = plans.filter { q.isEmpty() || it.goal.contains(q, true) }.take(6)

    val pinned = listOf(
        PinnedAgent(omegaName, "陪你聊、帮你做", { OmegaFace(54.dp, online = engine.modelOk) }) { OmegaHomeChat.newChat() },
        PinnedAgent("规划", "拆步骤再执行", { OmegaBlobFace(OmegaBlobShape.CLOUD, Color(0xFF6D7CF5), 56.dp) }) { nav.navigate(OmegaRoutes.plan()) },
        PinnedAgent("设备", "操控手机屏幕", { OmegaBlobFace(OmegaBlobShape.SQUIRCLE, Color(0xFF2FB67C), 54.dp) }) { onTab(OmegaTabs.DEVICES) },
        PinnedAgent("沙箱", "跑代码和脚本", { OmegaBlobFace(OmegaBlobShape.TRIANGLE, Color(0xFFF08A2C), 56.dp) }) { OmegaHomeChat.newChat(prefillText = "在沙箱里用 Python 帮我") },
    )

    Column(Modifier.fillMaxSize().testTag("omega_agent_home")) {
        Row(Modifier.fillMaxWidth().statusBarsPadding().height(60.dp).padding(horizontal = 14.dp), verticalAlignment = Alignment.CenterVertically) {
            OmegaRoundButton(OmegaIcons.sidebar, "会话列表", Modifier.testTag("omega_open_drawer"), onClick = onOpenDrawer)
            Spacer(Modifier.weight(1f))
            OmegaEngineOrb(engine, onClick = onOpenEngine)
            Spacer(Modifier.width(8.dp))
            Box {
                OmegaRoundButton(OmegaIcons.more, "更多选项") { menu = true }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }, containerColor = if (s.dark) s.surface2 else Color.White) {
                    DropdownMenuItem(text = { Text("新对话", color = s.ink) }, onClick = { menu = false; OmegaHomeChat.newChat() })
                    DropdownMenuItem(text = { Text("新计划", color = s.ink) }, onClick = { menu = false; nav.navigate(OmegaRoutes.plan()) })
                    DropdownMenuItem(text = { Text("Omega 引擎", color = s.ink) }, onClick = { menu = false; onOpenEngine() })
                    DropdownMenuItem(text = { Text("外观", color = s.ink) }, onClick = { menu = false; nav.navigate(OmegaRoutes.APPEARANCE) })
                }
            }
        }
        if (!engine.modelOk) OmegaModelBanner(onConfigure = { nav.navigate(com.openminis.app.ui.navigation.Routes.PROVIDER_LIST) }, modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp))

        LazyColumn(Modifier.weight(1f).fillMaxWidth(), contentPadding = PaddingValues(bottom = 12.dp)) {
            item(key = "pinned") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 10.dp), horizontalArrangement = Arrangement.SpaceEvenly) {
                    pinned.forEach { a ->
                        Column(
                            Modifier.weight(1f).clip(RoundedCornerShape(18.dp)).pressable(onClick = a.onClick).padding(vertical = 6.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                        ) {
                            Box(Modifier.size(62.dp), contentAlignment = Alignment.Center) { a.face() }
                            Spacer(Modifier.height(6.dp))
                            Text(a.name, style = OmegaType.Body.copy(fontSize = 14.5.sp, fontWeight = FontWeight.Medium), color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(a.sub, style = OmegaType.Caption.copy(fontSize = 11.5.sp), color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
            item(key = "h-chats") { SectionHeader("对话", chats.count { it.id in unread }, chatsOpen, { chatsOpen = !chatsOpen }, onMore = onOpenDrawer) }
            if (chatsOpen) {
                if (chats.isEmpty()) item(key = "chats-empty") {
                    Text(
                        if (q.isEmpty()) "还没有对话。在下面说第一句话，或点上面的 $omegaName。" else "没有找到「$q」",
                        style = OmegaType.Body, color = s.ink2, modifier = Modifier.padding(horizontal = 22.dp, vertical = 12.dp),
                    )
                }
                items(chats, key = { "c" + it.id }) { se ->
                    ListRowOB(
                        avatar = { OmegaFace(46.dp) },
                        title = displayTitle(se),
                        time = shortTime(se.updatedAt, hm, md),
                        line1 = if (se.pinnedAt != null) "已置顶 · $omegaName" else omegaName,
                        line2 = se.lastMessage?.replace('\n', ' ')?.take(120),
                        unread = se.id in unread,
                        onClick = { OmegaHomeChat.open(se.id) },
                        modifier = Modifier.animateItem(),
                    )
                }
            }
            item(key = "h-tasks") { SectionHeader("任务", tasks.count { it.state == PlanState.FAILED }, tasksOpen, { tasksOpen = !tasksOpen }, onMore = { onTab(OmegaTabs.TASKS) }) }
            if (tasksOpen) {
                if (tasks.isEmpty() && auto.isEmpty()) item(key = "tasks-empty") {
                    ListRowOB(
                        avatar = { TaskTile(OmegaIcons.plus, s.accent) },
                        title = "新计划", time = "", line1 = "说一个目标，Omega 先拆成步骤给你看", line2 = null, unread = false,
                        onClick = { nav.navigate(OmegaRoutes.plan()) },
                    )
                }
                items(tasks, key = { "p" + it.id }) { p ->
                    val tint = when (p.state) { PlanState.RUNNING -> s.ok; PlanState.FAILED -> s.bad; PlanState.DONE -> Color(0xFF1E7BF2); else -> s.ink2 }
                    ListRowOB(
                        avatar = { TaskTile(OmegaIcons.tasks, tint) },
                        title = p.goal, time = shortTime(p.createdAt, hm, md),
                        line1 = "${planStateLabel(p.state)} · ${p.steps.size} 步",
                        line2 = p.steps.firstOrNull { it.status == com.omegabot.core.StepStatus.RUNNING || it.status == com.omegabot.core.StepStatus.WAITING }?.title,
                        unread = false,
                        onClick = { nav.navigate(OmegaRoutes.plan(id = p.id)) },
                        modifier = Modifier.animateItem(),
                    )
                }
                if (auto.isNotEmpty()) item(key = "auto") {
                    val latest = auto.maxBy { it.updatedAt }
                    ListRowOB(
                        avatar = { TaskTile(OmegaIcons.zap, Color(0xFFB58CFF)) },
                        title = "自动执行与定时任务", time = shortTime(latest.updatedAt, hm, md),
                        line1 = "${auto.size} 次运行 · 主动引擎 / 计划 / 定时", line2 = displayTitle(latest),
                        unread = auto.any { it.id in unread },
                        onClick = onOpenDrawer,
                    )
                }
            }
        }

        // Search / compose pill.
        val send = { val t = query.trim(); if (t.isNotEmpty()) { query = ""; OmegaHomeChat.newChat(prefillText = t) } }
        // The tab bar sits on the system bar (and hides while typing), so clear both.
        val imeOpen = androidx.compose.foundation.layout.WindowInsets.isImeVisible
        Row(
            Modifier.imePadding().navigationBarsPadding().padding(start = 16.dp, end = 16.dp, top = 6.dp, bottom = (if (imeOpen) 0.dp else bottomInset - 14.dp) + 6.dp).fillMaxWidth().height(52.dp)
                .clip(RoundedCornerShape(26.dp)).background(s.surface2).border(0.6.dp, s.edge.copy(alpha = 0.7f), RoundedCornerShape(26.dp))
                .padding(start = 16.dp, end = 6.dp).testTag("omega_home_pill"),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OmegaGlyph(OmegaIcons.search, null, tint = s.ink2, size = 19.dp)
            Spacer(Modifier.width(10.dp))
            BasicTextField(
                value = query, onValueChange = { query = it }, singleLine = true,
                textStyle = OmegaType.Body.copy(color = s.ink), cursorBrush = SolidColor(s.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier.weight(1f),
                decorationBox = { inner -> Box { if (query.isEmpty()) Text("发消息给 $omegaName，或搜索对话", style = OmegaType.Body, color = s.ink2, maxLines = 1); inner() } },
            )
            if (query.isNotBlank()) {
                Box(Modifier.size(40.dp).clip(CircleShape).background(s.accent).pressable { send() }, contentAlignment = Alignment.Center) {
                    OmegaGlyph(OmegaIcons.arrowUp, "发送", tint = s.onAccent, size = 20.dp)
                }
            } else {
                Box(Modifier.size(40.dp).clip(CircleShape).pressable { OmegaHomeChat.newChat() }, contentAlignment = Alignment.Center) {
                    OmegaGlyph(OmegaIcons.newChat, "新对话", tint = s.ink2, size = 20.dp)
                }
            }
        }
    }
}

@Composable
private fun TaskTile(glyph: OmegaGlyphDef, tint: Color) {
    val s = LocalOmegaSkin.current
    Box(Modifier.size(48.dp).clip(RoundedCornerShape(14.dp)).background(tint.copy(alpha = if (s.dark) 0.18f else 0.14f)), contentAlignment = Alignment.Center) {
        OmegaGlyph(glyph, null, tint = tint, size = 24.dp)
    }
}

// ───────────────────────── chat top bar ─────────────────────────

/** Chat top bar, OpenBot layout: back · centred capsule (face, name, model ▾) · engine orb · new chat. */
@Composable
fun OmegaChatTopBarOB(info: OmegaChatModelInfo, onBack: () -> Unit, onOpenEngine: () -> Unit, onNewChat: () -> Unit, onConfigure: () -> Unit) {
    val s = LocalOmegaSkin.current
    val engine by OmegaEngine.state.collectAsState()
    val soul by com.openminis.app.agent.SoulStore.cachedMetadata.collectAsState()
    Column(Modifier.fillMaxWidth().statusBarsPadding()) {
        Box(Modifier.fillMaxWidth().height(60.dp).padding(horizontal = 14.dp)) {
            OmegaRoundButton(OmegaIcons.chevLeft, "返回", Modifier.align(Alignment.CenterStart).testTag("omega_chat_back"), onClick = onBack)
            Row(
                Modifier.align(Alignment.Center).widthIn(max = 220.dp).clip(RoundedCornerShape(24.dp)).background(s.surface2)
                    .pressable(onClick = info.openPicker).padding(start = 6.dp, end = 14.dp, top = 5.dp, bottom = 5.dp).testTag("omega_chat_capsule"),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OmegaFace(30.dp, online = !info.noModel && engine.modelOk)
                Spacer(Modifier.width(8.dp))
                Column {
                    Text(soul.name.ifBlank { "Omega" }, style = OmegaType.Row.copy(fontSize = 15.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold), color = s.ink, maxLines = 1)
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            if (info.noModel) "未配置模型" else info.label, style = OmegaType.Caption.copy(lineHeight = 15.sp), color = s.ink2,
                            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false),
                        )
                        OmegaGlyph(OmegaIcons.chevDown, "选择模型", tint = s.ink2, size = 13.dp)
                    }
                }
            }
            Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically) {
                OmegaEngineOrb(engine, onClick = onOpenEngine)
                Spacer(Modifier.width(6.dp))
                OmegaRoundButton(OmegaIcons.newChat, "新对话", onClick = onNewChat)
            }
        }
        if (info.noModel || !engine.modelOk) {
            OmegaModelBanner(onConfigure = onConfigure, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
        }
    }
}
