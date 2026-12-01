package com.omegabot.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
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
import com.omegabot.core.Magpie
import com.omegabot.core.OmegaControl
import com.omegabot.core.OmegaCost
import com.omegabot.core.OmegaRouter
import com.omegabot.ui.icons.Lx
import com.openminis.app.MinisApp
import com.openminis.app.mibot.gateway.GatewayHealth
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId

/**
 * [omega 1.0.4] magpie 网关. Status header, folded connection settings, models grouped by
 * provider prefix with search + filter chips, and a per-model sheet (ping, defaults, pin,
 * route fallback). Every number on this page comes from the gateway (`/api/hello`,
 * `/v1/models`, `/v1/magpie/usage`), from GatewayHealth, or from Omega's own usage rows.
 * Nothing is filled in when a source does not say it.
 */

private enum class MagpiePhase { IDLE, LOADING, OK, ERROR }

private data class LocalUse(val todayCalls: Int, val todayCost: String?, val used30d: Boolean)

@Composable
fun OmegaMagpieScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()

    var saved by remember { mutableStateOf(Magpie.existing(ctx) != null) }
    var url by remember { mutableStateOf(Magpie.savedUrl(ctx)) }
    var savedKey by remember { mutableStateOf(Magpie.savedKey(ctx)) }
    var keyInput by remember { mutableStateOf("") }
    var phase by remember { mutableStateOf(MagpiePhase.IDLE) }
    var error by remember { mutableStateOf<String?>(null) }
    var hello by remember { mutableStateOf<Magpie.Hello?>(null) }
    var helloMs by remember { mutableStateOf<Long?>(null) }
    var lastCheck by remember { mutableStateOf<Long?>(null) }
    var models by remember { mutableStateOf<List<Magpie.ModelInfo>>(emptyList()) }
    var gwUsage by remember { mutableStateOf<Magpie.UsageToday?>(null) }
    var gwUsageNote by remember { mutableStateOf<String?>(null) }
    var local by remember { mutableStateOf<Map<String, LocalUse>>(emptyMap()) }
    var saveNote by remember { mutableStateOf<String?>(null) }
    var query by remember { mutableStateOf("") }
    var filter by remember { mutableStateOf("全部") }
    var pinned by remember { mutableStateOf(OmegaControl.pinnedModels(ctx)) }
    var proactive by remember { mutableStateOf(OmegaControl.proactiveModel(ctx)) }
    var planner by remember { mutableStateOf(OmegaControl.plannerModel(ctx)) }
    val open = remember { mutableStateMapOf<String, Boolean>() }
    val pings = remember { mutableStateMapOf<String, String>() }
    var detail by remember { mutableStateOf<Magpie.ModelInfo?>(null) }

    fun key(): String? = keyInput.takeIf { it.isNotBlank() } ?: savedKey

    fun load() {
        phase = MagpiePhase.LOADING; error = null
        scope.launch {
            val t0 = System.nanoTime()
            val h = Magpie.hello(url, key())
            helloMs = (System.nanoTime() - t0) / 1_000_000
            hello = h; lastCheck = System.currentTimeMillis()
            if (!h.ok) { phase = MagpiePhase.ERROR; error = h.error ?: "连接失败"; return@launch }
            val list = Magpie.models(url, key())
            if (list.error != null) { phase = MagpiePhase.ERROR; error = "读取模型失败：${list.error}"; return@launch }
            models = list.models
            val (u, note) = Magpie.usageToday(url, key())
            gwUsage = u; gwUsageNote = note
            local = runCatching { localUse(ctx) }.getOrDefault(emptyMap())
            phase = MagpiePhase.OK
        }
    }

    LaunchedEffect(Unit) { if (saved) load() }

    val inst = remember(saved, phase) { Magpie.existing(ctx) }
    val health = inst?.let { GatewayHealth.state(it.id) }

    fun usageFor(m: Magpie.ModelInfo): Pair<Magpie.ModelUsage?, LocalUse?> {
        val bare = m.id.substringAfterLast('/')
        val g = gwUsage?.byModel?.let { it[m.id] ?: it[bare] }
        val l = local[m.id] ?: local[bare]
        return g to l
    }

    val filtered = models.filter { m ->
        val q = query.trim()
        (q.isEmpty() || m.id.contains(q, true) || m.cleanName.contains(q, true) || (m.label?.contains(q, true) == true)) &&
            when (filter) {
                "免费" -> m.free
                "已用过" -> usageFor(m).let { (g, l) -> (g?.calls ?: 0) > 0 || l?.used30d == true }
                "已钉住" -> m.id in pinned
                else -> true
            }
    }
    val groups = filtered.groupBy { it.group }.toList()
        .sortedWith(compareByDescending<Pair<String, List<Magpie.ModelInfo>>> { (_, l) -> l.any { it.id in pinned } }.thenByDescending { it.second.size })

    HqPage("magpie 网关", onBack, trailing = {
        if (saved || phase != MagpiePhase.IDLE) HqCircle(Lx.Refresh, "重新检测", size = 38.dp) { load() }
    }) {
        // ── status header ──
        item {
            HqGroup(Modifier.padding(top = 4.dp)) {
                Column(Modifier.padding(horizontal = Hq.Gutter, vertical = 14.dp)) {
                    val (dot, line) = when (phase) {
                        MagpiePhase.OK -> s.ok to "已连接"
                        MagpiePhase.LOADING -> s.warn to "检测中…"
                        MagpiePhase.ERROR -> s.bad to "连不上网关"
                        MagpiePhase.IDLE -> s.ink3 to if (saved) "未检测" else "还没连接"
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        LiveDot(dot, pulse = phase == MagpiePhase.LOADING, size = 9.dp)
                        Spacer(Modifier.width(8.dp))
                        Text(line, style = HqType.Row, color = s.ink, modifier = Modifier.weight(1f))
                        if (health?.dead == true) Tag("已停用", s.bad)
                        else if (health != null && health.cooldownUntil > System.currentTimeMillis()) Tag("冷却中", s.warn)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth()) {
                        Stat("版本", hello?.takeIf { it.ok }?.version ?: "—", Modifier.weight(1f))
                        Stat("模型", if (phase == MagpiePhase.OK) "${models.size}" else "—", Modifier.weight(1f))
                        Stat("延迟", helloMs?.takeIf { hello?.ok == true }?.let { "$it ms" } ?: "—", Modifier.weight(1f))
                        Stat("上次检测", lastCheck?.let { clock(it) } ?: "—", Modifier.weight(1f))
                    }
                    if (phase == MagpiePhase.OK) {
                        Spacer(Modifier.height(10.dp))
                        val u = gwUsage
                        Text(
                            if (u != null) "今日经网关 ${u.calls} 次 · $${OmegaCost.fmt(u.costUsd)}" + (u.avgTtftMs?.let { " · 平均首字 $it ms" } ?: "")
                            else "今日用量：${gwUsageNote ?: "网关没有返回"}",
                            style = HqType.Caption, color = s.ink2,
                        )
                    }
                    if (phase == MagpiePhase.ERROR && error != null) {
                        Spacer(Modifier.height(8.dp))
                        Text(error!!, style = HqType.Caption, color = s.bad)
                    }
                }
            }
        }

        // ── connection ──
        if (saved) {
            item {
                HqAdvanced("连接设置") {
                    HqGroup {
                        HqRow("地址", value = url, icon = Lx.Link, tint = HqTint.Blue, chevron = false)
                        HqRow("密钥", value = Magpie.mask(savedKey), icon = Lx.KeyRound, tint = HqTint.Amber, chevron = false, divider = false)
                    }
                    Spacer(Modifier.height(10.dp))
                    HqGroup {
                        HqField("网关地址", url, { url = it }, mono = true)
                        HqField("新密钥（留空不改）", keyInput, { keyInput = it }, mono = true)
                        Row(Modifier.padding(horizontal = Hq.Gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            HqButton("保存", Modifier.weight(1f), enabled = phase != MagpiePhase.LOADING) {
                                scope.launch {
                                    saveNote = Magpie.save(ctx, url, key()).fold({ "已保存" }, { "保存失败：${it.message}" })
                                    savedKey = Magpie.savedKey(ctx); keyInput = ""; load()
                                }
                            }
                        }
                        saveNote?.let { Text(it, style = HqType.Caption, color = s.ink2, modifier = Modifier.padding(start = Hq.Gutter, bottom = 10.dp)) }
                    }
                }
            }
        } else {
            item { HqSection("连接") }
            item {
                HqGroup {
                    HqField("网关地址", url, { url = it }, hint = "手机上用 Termux 运行时保持默认；也可以填 VPS 地址", mono = true)
                    HqField("密钥（可选）", keyInput, { keyInput = it }, mono = true)
                    Row(Modifier.padding(horizontal = Hq.Gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HqButton("仅检测", Modifier.weight(1f), kind = HqButtonKind.SECONDARY, enabled = phase != MagpiePhase.LOADING) { load() }
                        HqButton("连接并保存", Modifier.weight(1f), enabled = phase != MagpiePhase.LOADING) {
                            scope.launch {
                                val h = Magpie.hello(url, key())
                                if (!h.ok) { hello = h; phase = MagpiePhase.ERROR; error = h.error ?: "连接失败"; lastCheck = System.currentTimeMillis(); return@launch }
                                saveNote = Magpie.save(ctx, url, key()).fold({ null }, { "保存失败：${it.message}" })
                                saved = Magpie.existing(ctx) != null; savedKey = Magpie.savedKey(ctx); keyInput = ""
                                load()
                            }
                        }
                    }
                    saveNote?.let { Text(it, style = HqType.Caption, color = s.bad, modifier = Modifier.padding(start = Hq.Gutter, bottom = 10.dp)) }
                }
            }
        }

        // ── models ──
        when (phase) {
            MagpiePhase.LOADING -> item { Column(Modifier.padding(top = 12.dp)) { HqSkeletonList(5) } }
            MagpiePhase.ERROR -> item {
                OmegaEmptyState("没连上 magpie", "主人，检查网关是否在运行、地址和密钥是否正确。", action = "重试", onAction = { load() })
            }
            MagpiePhase.IDLE -> if (saved) item { HqSkeletonList(3) } else item {
                Text("magpie 是开源的模型网关（github.com/yetone/magpie），把多个账号汇成一个地址。连上后这里会列出它的模型。",
                    style = HqType.Caption, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 14.dp))
            }
            MagpiePhase.OK -> {
                if (models.isEmpty()) item {
                    OmegaEmptyState("网关里还没有模型", "主人，先在 magpie 里添加账号或服务商，再回来刷新。", action = "刷新", onAction = { load() })
                } else {
                    item {
                        Column(Modifier.padding(top = 14.dp)) {
                            HqSearchField(query, { query = it }, "搜索模型", Modifier.padding(horizontal = Hq.Gutter).fillMaxWidth())
                            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = Hq.Gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf("全部", "免费", "已用过", "已钉住").forEach { c ->
                                    val n = when (c) {
                                        "免费" -> models.count { it.free }
                                        "已用过" -> models.count { m -> usageFor(m).let { (g, l) -> (g?.calls ?: 0) > 0 || l?.used30d == true } }
                                        "已钉住" -> models.count { it.id in pinned }
                                        else -> models.size
                                    }
                                    HqChip(c, filter == c, count = n) { filter = c }
                                }
                            }
                        }
                    }
                    if (groups.isEmpty()) item {
                        Text(if (query.isNotBlank()) "没有匹配「$query」的模型" else "这个筛选下没有模型",
                            style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 18.dp))
                    }
                    groups.forEachIndexed { gi, (g, list) ->
                        item(key = "g_$g") {
                            val expanded = query.isNotBlank() || filter != "全部" || (open[g] ?: (gi == 0 || groups.size <= 2))
                            Column(Modifier.padding(bottom = 10.dp)) {
                                Row(
                                    Modifier.fillMaxWidth().clickable { open[g] = !expanded }.padding(horizontal = Hq.Page + 4.dp, vertical = 10.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(g, style = HqType.Section, color = s.ink, modifier = Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("${list.size}", style = HqType.Sub, color = s.ink2)
                                    Spacer(Modifier.width(6.dp))
                                    Icon(Lx.ExpandMore, if (expanded) "收起" else "展开", tint = s.ink2, modifier = Modifier.size(18.dp).graphicsLayer { rotationZ = if (expanded) 180f else 0f })
                                }
                                if (expanded) HqGroup {
                                    val sorted = list.sortedWith(compareByDescending<Magpie.ModelInfo> { it.id in pinned }.thenBy { it.cleanName.lowercase() })
                                    sorted.forEachIndexed { i, m ->
                                        val (gu, lu) = usageFor(m)
                                        val usable = inst?.let { runCatching { GatewayHealth.isEntryUsable(it.id, m.id) }.getOrDefault(true) } ?: true
                                        ModelRow(
                                            m, pinned = m.id in pinned, usable = usable,
                                            role = when { m.id == proactive && m.id == planner -> "主动 · 规划"; m.id == proactive -> "主动"; m.id == planner -> "规划"; else -> null },
                                            meta = metaLine(m, gu, lu, pings[m.id]),
                                            divider = i < sorted.lastIndex,
                                        ) { detail = m }
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    detail?.let { m ->
        val entry = inst?.let { i -> runCatching { (ctx.applicationContext as MinisApp).providerRepository.entriesFor(i.id).firstOrNull { it.baseModel.id == m.id } }.getOrNull() }
        var inRoute by remember(m.id) { mutableStateOf(entry != null && OmegaRouter.members(ctx).any { it.id == entry.id }) }
        var pinging by remember(m.id) { mutableStateOf(false) }
        val (gu, lu) = usageFor(m)
        HqSheet(onDismiss = { detail = null }, title = m.cleanName) {
            Row(Modifier.padding(horizontal = Hq.Page, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(m.id, style = HqType.Mono, color = s.ink2, modifier = Modifier.weight(1f))
                Icon(Lx.Copy, "复制 ID", tint = s.ink2, modifier = Modifier.size(18.dp).clickable {
                    (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager)?.setPrimaryClip(ClipData.newPlainText("model", m.id))
                })
            }
            Spacer(Modifier.height(8.dp))
            HqGroup {
                HqRow("服务商", value = m.group, chevron = false)
                HqRow("上下文", value = m.contextLength?.let { ctxLabel(it) } ?: "网关没有给出", chevron = false)
                HqRow("价格", value = priceLabel(m) ?: "网关没有给出", chevron = false)
                HqRow("今日", value = todayLabel(gu, lu, withTtft = false) ?: "还没用过", chevron = false)
                gu?.avgTtftMs?.let { HqRow("平均首字", value = "$it ms", chevron = false) }
                HqRow("测速", value = pings[m.id] ?: if (pinging) "测速中…" else "未测", chevron = false, divider = false, trailing = {
                    HqButton(if (pinging) "测速中" else "开始测速", kind = HqButtonKind.SECONDARY, enabled = !pinging) {
                        pinging = true
                        scope.launch {
                            pings[m.id] = Magpie.ping(url, key(), m.id).fold({ "往返 $it ms" }, { "失败：${it.message?.take(40)}" })
                            pinging = false
                        }
                    }
                })
            }
            HqSection("用法")
            HqGroup {
                HqRow("设为主动引擎默认", icon = Lx.Zap, tint = HqTint.Amber, toggle = proactive == m.id, onToggle = { on ->
                    OmegaControl.setProactiveModel(ctx, if (on) m.id else null); proactive = OmegaControl.proactiveModel(ctx)
                })
                HqRow("设为规划器默认", icon = Lx.ListTodo, tint = HqTint.Plum, toggle = planner == m.id, onToggle = { on ->
                    OmegaControl.setPlannerModel(ctx, if (on) m.id else null); planner = OmegaControl.plannerModel(ctx)
                })
                HqRow("钉住", icon = Lx.Pin, tint = HqTint.Rust, toggle = m.id in pinned, onToggle = { on ->
                    OmegaControl.setPinned(ctx, m.id, on); pinned = OmegaControl.pinnedModels(ctx)
                })
                HqRow(
                    "加入路由回退", sub = if (entry == null) "先保存网关，模型同步后可用" else null,
                    icon = Lx.Route, tint = HqTint.Teal, divider = false,
                    toggle = inRoute, onToggle = if (entry == null) null else { on ->
                        OmegaRouter.ensureAutoGroup(ctx); OmegaRouter.setIncluded(ctx, entry.id, on)
                        inRoute = OmegaRouter.members(ctx).any { it.id == entry.id }
                    },
                )
            }
        }
    }
}

@Composable
private fun Stat(label: String, value: String, modifier: Modifier = Modifier) {
    val s = LocalOmegaSkin.current
    Column(modifier) {
        Text(value, style = HqType.Row.copy(fontWeight = FontWeight.SemiBold), color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(label, style = HqType.Caption, color = s.ink2)
    }
}

@Composable
private fun Tag(text: String, color: Color) {
    Text(text, style = HqType.Caption.copy(fontWeight = FontWeight.SemiBold), color = color, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(color.copy(alpha = 0.14f)).padding(horizontal = 7.dp, vertical = 2.dp))
}

@Composable
private fun ModelRow(m: Magpie.ModelInfo, pinned: Boolean, usable: Boolean, role: String?, meta: String, divider: Boolean, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Column {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(onClick = onClick).padding(horizontal = Hq.Gutter, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            LiveDot(if (usable) s.ok else s.bad, pulse = false, size = 7.dp)
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (pinned) { Icon(Lx.Pin, "已钉住", tint = s.accent2, modifier = Modifier.size(14.dp)); Spacer(Modifier.width(4.dp)) }
                    Text(m.cleanName, style = HqType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(6.dp))
                    tagOf(m)?.let { (t, c) -> Tag(t, c(s)) }
                }
                if (meta.isNotEmpty()) Text(meta, style = HqType.Caption, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
            }
            if (role != null) { Spacer(Modifier.width(6.dp)); Tag(role, s.accent2) }
            Spacer(Modifier.width(4.dp))
            Icon(Lx.ChevronRight, null, tint = s.ink2.copy(alpha = 0.7f), modifier = Modifier.size(18.dp))
        }
        if (divider) HqDivider(start = Hq.Gutter + 17.dp)
    }
}

private fun tagOf(m: Magpie.ModelInfo): Pair<String, (OmegaSkin) -> Color>? = when {
    m.free -> "免费" to { s: OmegaSkin -> s.ok }
    m.reasoning -> "推理" to { _: OmegaSkin -> HqTint.Plum }
    m.vision -> "识图" to { _: OmegaSkin -> HqTint.Teal }
    else -> null
}

private fun priceLabel(m: Magpie.ModelInfo): String? {
    if (!m.priced) return null
    if (m.free) return "免费"
    return "$${OmegaCost.fmt(m.promptPerM!!)} / $${OmegaCost.fmt(m.completionPerM!!)} 每百万"
}

private fun ctxLabel(n: Int): String = when {
    n >= 1_000_000 -> "%.1fM".format(n / 1_000_000.0).replace(".0M", "M")
    n >= 1000 -> "${n / 1000}K"
    else -> "$n"
}

private fun todayLabel(g: Magpie.ModelUsage?, l: LocalUse?, withTtft: Boolean = true): String? = when {
    g != null && g.calls > 0 -> "${g.calls} 次 · $${OmegaCost.fmt(g.costUsd)}" + (g.avgTtftMs?.takeIf { withTtft }?.let { " · 首字 $it ms" } ?: "")
    l != null && l.todayCalls > 0 -> "${l.todayCalls} 次" + (l.todayCost?.let { " · $it" } ?: "")
    else -> null
}

private fun metaLine(m: Magpie.ModelInfo, g: Magpie.ModelUsage?, l: LocalUse?, ping: String?): String =
    listOfNotNull(
        priceLabel(m)?.takeIf { !m.free },
        m.contextLength?.let { ctxLabel(it) },
        todayLabel(g, l)?.let { "今日 $it" },
        ping,
    ).joinToString(" · ")

private fun clock(ms: Long): String = java.text.SimpleDateFormat("HH:mm", java.util.Locale.CHINA).format(java.util.Date(ms))

/** Omega's own usage rows: today's calls/cost per model and whether a model was used in 30 days. */
private suspend fun localUse(ctx: Context): Map<String, LocalUse> {
    val zone = ZoneId.systemDefault()
    val today = LocalDate.now().atStartOfDay(zone).toInstant().toEpochMilli()
    val month = System.currentTimeMillis() - 30L * 24 * 3600 * 1000
    val t = OmegaCost.compute(ctx, today)?.perModel.orEmpty()
    val m = OmegaCost.compute(ctx, month)?.perModel.orEmpty()
    val keys = t.keys + m.keys
    return keys.associateWith { k ->
        val d = t[k]
        LocalUse(
            todayCalls = (d?.pricedCalls ?: 0) + (d?.unpricedCalls ?: 0),
            todayCost = d?.takeIf { it.any }?.label(),
            used30d = m[k]?.let { it.pricedCalls + it.unpricedCalls > 0 } == true,
        )
    }
}
