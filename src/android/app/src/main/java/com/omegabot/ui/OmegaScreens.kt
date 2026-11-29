package com.omegabot.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Delete
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omegabot.core.Magpie
import com.omegabot.core.OmegaControl
import com.omegabot.core.OmegaPlanner
import com.omegabot.core.OmegaShizuku
import com.omegabot.core.OmegaTaste
import com.omegabot.core.PlanState
import com.omegabot.core.PlanStep
import com.omegabot.core.ProactiveEngine
import com.omegabot.core.StepStatus
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [omegabot 1.0.1] The one header for every pushed Omega page: round back button
 * on the left, title centred, optional trailing action. Tab roots use the large
 * title instead (see OmegaShell); never both on one page.
 */
@Composable
fun OmegaTopBar(title: String, onBack: () -> Unit, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    OmegaBar(title, onBack, modifier) { if (trailing != null) trailing() }
}

/**
 * [omegabot 1.0.3] THE top bar of every pushed page in the app — Omega pages,
 * Mibot pages (MibotTopBar) and settings pages (SettingsScaffold) all draw
 * this: round glass back button, centred 18sp bold title, trailing actions.
 */
@Composable
fun OmegaBar(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    actions: @Composable androidx.compose.foundation.layout.RowScope.() -> Unit = {},
) {
    val s = LocalOmegaSkin.current
    Box(modifier.fillMaxWidth().statusBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp).height(48.dp)) {
        if (onBack != null) {
            GlassCircleButton(Icons.AutoMirrored.Outlined.ArrowBack, "返回", modifier = Modifier.align(Alignment.CenterStart), onClick = onBack)
        }
        Text(title, style = OmegaType.Row.copy(fontSize = 18.sp, fontWeight = FontWeight.Bold), color = s.ink,
            maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.align(Alignment.Center).padding(horizontal = 56.dp))
        Row(Modifier.align(Alignment.CenterEnd), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp), content = actions)
    }
}

@Composable
fun OmegaPage(title: String, onBack: () -> Unit, trailing: (@Composable () -> Unit)? = null, content: androidx.compose.foundation.lazy.LazyListScope.() -> Unit) {
    Box(Modifier.fillMaxSize()) {
        OmegaBackdrop()
        Column(Modifier.fillMaxSize()) {
            OmegaTopBar(title, onBack, trailing = trailing)
            LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(top = 4.dp, bottom = 48.dp)) {
                content()
            }
        }
    }
}

@Composable
private fun ToggleRow(title: String, sub: String?, value: Boolean, onChange: (Boolean) -> Unit) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(title, style = OmegaType.Row, color = s.ink)
            if (sub != null) Text(sub, style = OmegaType.Caption, color = s.ink2)
        }
        Switch(value, onChange, colors = SwitchDefaults.colors(checkedTrackColor = s.accent, checkedThumbColor = s.onAccent))
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.card(content: @Composable () -> Unit) {
    item { GlassCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()) { Column(Modifier.padding(vertical = 6.dp)) { content() } } }
}

// ───────────────────────── 外观 ─────────────────────────

@Composable
fun OmegaAppearanceScreen(onBack: () -> Unit, onMore: () -> Unit) {
    val ctx = LocalContext.current
    val cur by com.omegabot.ui.OmegaPrefs.skin.collectAsState()
    val s = LocalOmegaSkin.current
    OmegaPage("外观", onBack) {
        item {
            // animated live preview of the current skin
            GlassCard(Modifier.padding(16.dp).fillMaxWidth().animateContentSize()) {
                Column(Modifier.padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                    OmegaOrb(OrbState.IDLE, size = 84.dp)
                    Spacer(Modifier.height(10.dp))
                    Text(cur.name, style = OmegaType.Title, color = s.ink)
                    Text(cur.tagline, style = OmegaType.Caption, color = s.ink2)
                }
            }
        }
        item { SectionLabel("皮肤", Modifier.padding(horizontal = 16.dp)) }
        itemsIndexed(OmegaSkins.all, key = { _, k -> k.id }) { i, sk ->
            val sel = sk.id == cur.id
            val scale by animateFloatAsState(if (sel) 1f else 0.985f, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow), label = "sk")
            Row(
                Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().staggerIn(i).graphicsLayer { scaleX = scale; scaleY = scale }
                    .clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Card)).background(sk.bg).border(if (sel) 2.dp else 0.8.dp, if (sel) sk.accent else sk.edge, RoundedCornerShape(com.omegabot.ui.OmegaRadius.Card))
                    .pressable { com.omegabot.ui.OmegaPrefs.setSkin(ctx, sk) }.padding(14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(42.dp).clip(CircleShape).background(Brush.linearGradient(listOf(sk.accent, sk.accent2))))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(sk.name, style = OmegaType.Row, color = sk.ink)
                    Text(sk.tagline, style = OmegaType.Caption, color = sk.ink2)
                }
                Box(Modifier.size(14.dp).clip(CircleShape).background(sk.surface2))
                Spacer(Modifier.width(4.dp))
                Box(Modifier.size(14.dp).clip(CircleShape).background(sk.ink2))
                if (sel) { Spacer(Modifier.width(8.dp)); Text("使用中", style = OmegaType.Mono, color = sk.accent) }
            }
        }
        // [omegabot 1.0.3] 导航栏样式 (persisted; applied to the home shell at once).
        item(key = "navh") { SectionLabel("导航栏", Modifier.padding(horizontal = 16.dp)) }
        item(key = "navlist") {
            androidx.compose.runtime.remember(ctx) { OmegaNavPrefs.init(ctx); 0 }
            val curNav by OmegaNavPrefs.style.collectAsState()
            Column {
                OmegaNavStyle.entries.forEach { st ->
                    val sel = st == curNav
                    Column(
                        Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth()
                            .clip(RoundedCornerShape(OmegaRadius.Card))
                            .background(if (s.dark) s.surface else androidx.compose.ui.graphics.Color.White)
                            .border(if (sel) 2.dp else 0.8.dp, if (sel) s.accent else s.edge, RoundedCornerShape(OmegaRadius.Card))
                            .pressable { OmegaNavPrefs.set(ctx, st); OmegaToast.show("已切换为「${st.title}」导航栏", OmegaToastData.Tone.OK) }
                            .padding(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(st.title, style = OmegaType.Row, color = s.ink)
                                Text(st.desc, style = OmegaType.Caption, color = s.ink2)
                            }
                            if (sel) Text("使用中", style = OmegaType.Mono, color = s.accent)
                        }
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.fillMaxWidth()) {
                            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(OmegaRadius.Small)).background(s.ink2.copy(alpha = 0.16f))) {
                                OmegaNavStylePreview(st)
                            }
                            // Tap anywhere on the card (the preview's own buttons are inert here).
                            Box(Modifier.matchParentSize().pressable { OmegaNavPrefs.set(ctx, st); OmegaToast.show("已切换为「${st.title}」导航栏", OmegaToastData.Tone.OK) })
                        }
                    }
                }
            }
        }
        item { Text("背景照片与更多外观 ›", style = OmegaType.Caption, color = s.accent, modifier = Modifier.padding(20.dp).pressable(onClick = onMore)) }
    }
}

// ───────────────────────── 主动引擎 ─────────────────────────

@Composable
fun OmegaProactiveScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    var on by remember { mutableStateOf(ProactiveEngine.enabled(ctx)) }
    var tick by remember { mutableStateOf(0) }
    val log by ProactiveEngine.log.collectAsState()
    val status by ProactiveEngine.status.collectAsState()
    LaunchedEffect(Unit) { ProactiveEngine.init(ctx) }
    OmegaPage("主动引擎", onBack) {
        item { ThoughtStream(status, Modifier.padding(horizontal = 16.dp).fillMaxWidth(), active = status.startsWith("思考") || status.startsWith("执行")) }
        card {
            ToggleRow("主动模式", "感知 → 判断 → 行动，常驻前台服务", on) { on = it; ProactiveEngine.setEnabled(ctx, it) }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("立即思考一次", style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = s.onAccent,
                    modifier = Modifier.clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).background(s.accentBrush).pressable { scope.launch { ProactiveEngine.decide(ctx, "手动") } }.padding(horizontal = 14.dp, vertical = 8.dp))
                Text(if (OmegaShizuku.batteryExempt(ctx)) "已豁免电池优化" else "申请电池优化豁免", style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = s.ink,
                    modifier = Modifier.clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).background(s.glass).pressable { OmegaShizuku.requestBatteryExemption(ctx) }.padding(horizontal = 14.dp, vertical = 8.dp))
            }
        }
        item { SectionLabel("感知信号", Modifier.padding(horizontal = 16.dp)) }
        card {
            key(tick) {
                ProactiveEngine.SIGNALS.forEach { (k, label) ->
                    ToggleRow(label, null, ProactiveEngine.signalOn(ctx, k)) { ProactiveEngine.setSignal(ctx, k, it); tick++ }
                }
            }
        }
        item { SectionLabel("节奏", Modifier.padding(horizontal = 16.dp)) }
        card {
            key(tick) {
                StepperRow("思考间隔", "${ProactiveEngine.intervalMin(ctx)} 分钟（高优先信号立即）", { ProactiveEngine.setInterval(ctx, ProactiveEngine.intervalMin(ctx) - 5); tick++ }) { ProactiveEngine.setInterval(ctx, ProactiveEngine.intervalMin(ctx) + 5); tick++ }
                StepperRow("免打扰开始", "%02d:00".format(ProactiveEngine.quietStart(ctx)), { ProactiveEngine.setQuiet(ctx, (ProactiveEngine.quietStart(ctx) + 23) % 24, ProactiveEngine.quietEnd(ctx)); tick++ }) { ProactiveEngine.setQuiet(ctx, (ProactiveEngine.quietStart(ctx) + 1) % 24, ProactiveEngine.quietEnd(ctx)); tick++ }
                StepperRow("免打扰结束", "%02d:00".format(ProactiveEngine.quietEnd(ctx)), { ProactiveEngine.setQuiet(ctx, ProactiveEngine.quietStart(ctx), (ProactiveEngine.quietEnd(ctx) + 23) % 24); tick++ }) { ProactiveEngine.setQuiet(ctx, ProactiveEngine.quietStart(ctx), (ProactiveEngine.quietEnd(ctx) + 1) % 24); tick++ }
            }
        }
        item { SectionLabel("最近主动行为", Modifier.padding(horizontal = 16.dp)) }
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
        if (log.isEmpty()) item { Text("还没有记录。", style = OmegaType.Body, color = s.ink2, modifier = Modifier.padding(20.dp)) }
        itemsIndexed(log.take(60), key = { i, e -> "${e.at}-$i" }) { _, e ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp)) {
                Text(fmt.format(Date(e.at)), style = OmegaType.Mono, color = s.ink2)
                Spacer(Modifier.width(8.dp))
                Text(e.kind, style = OmegaType.Mono, color = s.accent2)
                Spacer(Modifier.width(8.dp))
                Text(e.text, style = OmegaType.Caption, color = s.ink3)
            }
        }
    }
}

@Composable
private fun key(k: Any, content: @Composable () -> Unit) = androidx.compose.runtime.key(k) { content() }

@Composable
private fun StepperRow(title: String, value: String, onMinus: () -> Unit, onPlus: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) { Text(title, style = OmegaType.Row, color = s.ink); Text(value, style = OmegaType.Mono, color = s.ink2) }
        Text("−", style = OmegaType.Title, color = s.ink, modifier = Modifier.pressable(onClick = onMinus).padding(horizontal = 12.dp))
        Text("+", style = OmegaType.Title, color = s.ink, modifier = Modifier.pressable(onClick = onPlus).padding(horizontal = 12.dp))
    }
}

// ───────────────────────── 控制与授权 ─────────────────────────

@Composable
fun OmegaControlScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    val autonomy by OmegaControl.autonomyFlow.collectAsState()
    var tick by remember { mutableStateOf(0) }
    var grants by remember { mutableStateOf<List<OmegaShizuku.Grant>>(emptyList()) }
    OmegaPage("控制与授权", onBack) {
        item { SectionLabel("自治等级", Modifier.padding(horizontal = 16.dp)) }
        item { AutonomyDial(autonomy, { OmegaControl.setAutonomy(ctx, it) }, Modifier.padding(horizontal = 16.dp).fillMaxWidth()) }
        item {
            Text("建议：只提醒 · 半自动：点一下再执行 · 全自动：直接执行（付款确认仍按下方开关）。全自动同时把原有自动化等级设为「最高」。",
                style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
        }
        item { SectionLabel("确认", Modifier.padding(horizontal = 16.dp)) }
        card {
            key(tick) {
                ToggleRow("付款前确认", "默认开启", OmegaControl.confirmPayments(ctx)) { OmegaControl.setFlag(ctx, "confirm_pay", it); tick++ }
                ToggleRow("对外发消息前确认", "默认关闭", OmegaControl.confirmMessages(ctx)) { OmegaControl.setFlag(ctx, "confirm_msg", it); tick++ }
                ToggleRow("其他敏感操作前确认", "删除等，默认关闭", OmegaControl.confirmOther(ctx)) { OmegaControl.setFlag(ctx, "confirm_other", it); tick++ }
                ToggleRow("失败时自动重新规划", null, OmegaControl.flag(ctx, "auto_replan", true)) { OmegaControl.setFlag(ctx, "auto_replan", it); tick++ }
            }
        }
        item { SectionLabel("上限（0 = 不限，默认不限）", Modifier.padding(horizontal = 16.dp)) }
        card {
            key(tick) {
                listOf("parallel" to "并行虚拟屏数", "steps" to "单任务步数", "minutes" to "单任务时长(分)").forEach { (k, l) ->
                    val v = OmegaControl.cap(ctx, k)
                    StepperRow(l, if (v == 0) "不限" else "$v", { OmegaControl.setCap(ctx, k, v - 1); tick++ }) { OmegaControl.setCap(ctx, k, v + 1); tick++ }
                }
            }
        }
        item { SectionLabel("Shizuku（最高权限通道，无需 root）", Modifier.padding(horizontal = 16.dp)) }
        card {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                LiveDot(if (OmegaShizuku.ready()) s.ok else s.warn, pulse = !OmegaShizuku.ready(), size = 9.dp)
                Spacer(Modifier.width(8.dp))
                Text(if (OmegaShizuku.ready()) "Shizuku 已连接" else "Shizuku 未连接：请安装并在 Shizuku 中授权 Omega", style = OmegaType.Body, color = s.ink, modifier = Modifier.weight(1f))
            }
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("一键授予全部权限", style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = s.onAccent,
                    modifier = Modifier.clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).background(s.accentBrush).pressable {
                        runCatching { com.openminis.app.offload.ShizukuManager.requestPermission() }
                        scope.launch(kotlinx.coroutines.Dispatchers.IO) { grants = OmegaShizuku.grantAll(ctx) }
                    }.padding(horizontal = 14.dp, vertical = 8.dp))
            }
            grants.forEach { g ->
                Row(Modifier.padding(horizontal = 16.dp, vertical = 3.dp)) {
                    Text(if (g.ok) "✓" else "×", style = OmegaType.Mono, color = if (g.ok) s.ok else s.bad)
                    Spacer(Modifier.width(8.dp))
                    Text(g.name, style = OmegaType.Caption, color = s.ink, modifier = Modifier.weight(1f))
                    Text(g.detail.take(40), style = OmegaType.Mono, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        item { Text("图片/滑块验证码始终交给你处理，Omega 不会尝试破解。", style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(20.dp)) }
        item {
            Box(Modifier.padding(horizontal = 16.dp)) {
                GradientButton("紧急停止所有任务", Modifier.fillMaxWidth()) { OmegaControl.emergencyStop(ctx) }
            }
        }
    }
}

// ───────────────────────── magpie ─────────────────────────

@Composable
fun OmegaMagpieScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    var url by remember { mutableStateOf(Magpie.savedUrl(ctx)) }
    var key by remember { mutableStateOf("") }
    var hello by remember { mutableStateOf<Magpie.Hello?>(null) }
    var models by remember { mutableStateOf<List<String>>(emptyList()) }
    var busy by remember { mutableStateOf(false) }
    var saved by remember { mutableStateOf<String?>(null) }
    OmegaPage("magpie 网关", onBack) {
        item {
            Text("magpie（github.com/yetone/magpie）是本地/VPS 模型网关，兼容 OpenAI / Anthropic / Gemini 协议。手机上用 Termux 运行时保持默认地址；也可以填 VPS 地址。",
                style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        }
        card {
            Field("网关地址", url) { url = it }
            Field("API Key（可选）", key) { key = it }
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(if (busy) "检测中…" else "检测连接", style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = s.ink,
                    modifier = Modifier.clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).background(s.glass).pressable(enabled = !busy) {
                        busy = true
                        scope.launch { hello = Magpie.hello(url, key); models = if (hello?.ok == true) Magpie.models(url, key) else emptyList(); busy = false }
                    }.padding(horizontal = 14.dp, vertical = 8.dp))
                Text("保存为模型服务", style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = s.onAccent,
                    modifier = Modifier.clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).background(s.accentBrush).pressable(enabled = !busy) {
                        busy = true
                        scope.launch { saved = Magpie.save(ctx, url, key).fold({ "已保存：${it.label}（OpenAI 兼容）" }, { "保存失败：${it.message}" }); busy = false }
                    }.padding(horizontal = 14.dp, vertical = 8.dp))
            }
            hello?.let { h ->
                Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    LiveDot(if (h.ok) s.ok else s.bad, pulse = false, size = 9.dp)
                    Spacer(Modifier.width(8.dp))
                    Text(if (h.ok) "magpie ${h.version.orEmpty()} 已连接 · ${models.size} 个模型" else (h.error ?: "连接失败"), style = OmegaType.Body, color = s.ink)
                }
            }
            saved?.let { Text(it, style = OmegaType.Caption, color = s.accent2, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) }
        }
        if (models.isNotEmpty()) {
            item { SectionLabel("模型（主动引擎/规划器默认用第一个）", Modifier.padding(horizontal = 16.dp)) }
            itemsIndexed(models, key = { _, m -> m }) { i, m ->
                val sel = OmegaControl.proactiveModel(ctx) == m
                Row(Modifier.fillMaxWidth().staggerIn(i).pressable { OmegaControl.p(ctx).edit().putString("proactive_model", m).apply(); models = models.toList() }.padding(horizontal = 20.dp, vertical = 9.dp)) {
                    Text(m, style = OmegaType.Mono, color = if (sel) s.accent else s.ink3, modifier = Modifier.weight(1f))
                    if (sel) Text("主动引擎", style = OmegaType.Mono, color = s.accent)
                }
            }
        }
    }
}

@Composable
private fun Field(label: String, value: String, onChange: (String) -> Unit) {
    val s = LocalOmegaSkin.current
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
        Text(label, style = OmegaType.Caption, color = s.ink2)
        Spacer(Modifier.height(4.dp))
        BasicTextField(value, onChange, singleLine = true, textStyle = OmegaType.Mono.copy(color = s.ink, fontSize = 14.sp), cursorBrush = SolidColor(s.accent),
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).background(s.glass).padding(12.dp))
    }
}

// ───────────────────────── 审美与表达 ─────────────────────────

@Composable
fun OmegaTasteScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    var text by remember { mutableStateOf(OmegaTaste.load(ctx)) }
    var on by remember { mutableStateOf(OmegaTaste.enabled(ctx)) }
    var msg by remember { mutableStateOf<String?>(null) }
    OmegaPage("审美与表达", onBack) {
        card { ToggleRow("注入到对话 / 规划 / 主动引擎", "独立于 SOUL 存放，不占 1600 字上限", on) { on = it; OmegaControl.setFlag(ctx, "taste_on", it) } }
        item {
            GlassCard(Modifier.padding(16.dp).fillMaxWidth()) {
                BasicTextField(text, { text = it }, textStyle = OmegaType.Body.copy(color = s.ink, fontSize = 14.sp), cursorBrush = SolidColor(s.accent),
                    modifier = Modifier.fillMaxWidth().heightIn(min = 320.dp).padding(14.dp))
            }
        }
        item {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) { GradientButton("保存", Modifier.fillMaxWidth()) { OmegaTaste.save(ctx, text); msg = "已保存 · ${text.length} 字" } }
                Text("恢复默认", style = OmegaType.Row, color = s.ink2, modifier = Modifier.align(Alignment.CenterVertically).pressable { OmegaTaste.reset(ctx); text = OmegaTaste.load(ctx); msg = "已恢复默认" }.padding(12.dp))
            }
        }
        msg?.let { m -> item { Text(m, style = OmegaType.Mono, color = s.accent2, modifier = Modifier.padding(20.dp)) } }
    }
}

// ───────────────────────── 计划 ─────────────────────────

@Composable
fun OmegaPlanScreen(goal: String?, planId: String?, onBack: () -> Unit, onOpenSession: (String) -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    val plans by OmegaPlanner.plans.collectAsState()
    var id by remember { mutableStateOf(planId?.takeIf { it.isNotBlank() }) }
    var drafting by remember { mutableStateOf(false) }
    var goalText by remember { mutableStateOf(goal.orEmpty()) }
    LaunchedEffect(Unit) {
        OmegaPlanner.init(ctx)
        if (id == null && !goal.isNullOrBlank()) { drafting = true; id = OmegaPlanner.draft(ctx, goal).id; drafting = false }
    }
    val plan = plans.firstOrNull { it.id == id }
    val edit = remember(plan?.id, plan?.state) { mutableStateListOf<PlanStep>().apply { plan?.steps?.let { addAll(it) } } }
    val live = plan?.steps ?: emptyList()
    val editing = plan?.state == PlanState.DRAFT
    OmegaPage("计划", onBack) {
        if (plan == null) {
            item {
                GlassCard(Modifier.padding(16.dp).fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        if (drafting) { ThoughtStream("正在拆解目标…", Modifier.fillMaxWidth()); return@Column }
                        Field("目标", goalText) { goalText = it }
                        Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                            GradientButton("生成计划", Modifier.fillMaxWidth(), enabled = goalText.isNotBlank()) {
                                drafting = true; scope.launch { id = OmegaPlanner.draft(ctx, goalText.trim()).id; drafting = false }
                            }
                        }
                    }
                }
            }
            return@OmegaPage
        }
        item {
            Column(Modifier.padding(horizontal = 20.dp, vertical = 4.dp)) {
                Text(plan.goal, style = OmegaType.Title, color = s.ink)
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.padding(top = 6.dp)) {
                    TelemetryChip(planStateLabel(plan.state))
                    TelemetryChip("${live.size} 步")
                    TelemetryChip("约 ${live.sumOf { it.estimateMin }} 分钟")
                    TelemetryChip("${live.map { it.display }.distinct().size} 块屏")
                }
                plan.note?.let { Text(it, style = OmegaType.Caption, color = s.warn, modifier = Modifier.padding(top = 6.dp)) }
            }
        }
        plan.diff?.let { d ->
            item { GlassCard(Modifier.padding(16.dp).fillMaxWidth()) { Text(d, style = OmegaType.Mono, color = s.ink3, modifier = Modifier.padding(14.dp)) } }
        }
        val list = if (editing) edit.toList() else live
        itemsIndexed(list, key = { _, st -> st.id }) { i, st ->
            GlassCard(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().staggerIn(i).animateContentSize()) {
                Column(Modifier.padding(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("${i + 1}", style = OmegaType.Mono, color = s.ink2, modifier = Modifier.width(20.dp))
                        StatusDot(st.status)
                        Spacer(Modifier.width(8.dp))
                        if (editing) {
                            BasicTextField(st.title, { v -> edit[i] = st.copy(title = v) }, textStyle = OmegaType.Row.copy(color = s.ink), cursorBrush = SolidColor(s.accent), modifier = Modifier.weight(1f))
                            Icon(Icons.Outlined.KeyboardArrowUp, "上移", tint = s.ink2, modifier = Modifier.size(24.dp).pressable { if (i > 0) { val t = edit[i]; edit[i] = edit[i - 1]; edit[i - 1] = t } })
                            Icon(Icons.Outlined.KeyboardArrowDown, "下移", tint = s.ink2, modifier = Modifier.size(24.dp).pressable { if (i < edit.lastIndex) { val t = edit[i]; edit[i] = edit[i + 1]; edit[i + 1] = t } })
                            Icon(Icons.Outlined.Delete, "删除", tint = s.bad, modifier = Modifier.size(22.dp).pressable { edit.removeAt(i) })
                        } else {
                            Text(st.title, style = OmegaType.Row, color = s.ink, modifier = Modifier.weight(1f))
                            if (st.status == StepStatus.FAILED) Icon(Icons.Outlined.Refresh, "重试", tint = s.accent, modifier = Modifier.size(22.dp).pressable { OmegaPlanner.retry(ctx, plan.id, st.id) })
                        }
                    }
                    Row(Modifier.padding(start = 28.dp, top = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        TelemetryChip("屏#${st.display}")
                        TelemetryChip("${st.estimateMin}m")
                        if (st.priority != 0) TelemetryChip("P${st.priority}")
                        if (st.deps.isNotEmpty()) TelemetryChip("依赖 ${st.deps.joinToString(",")}")
                        if (st.needsApproval) TelemetryChip("需批准")
                    }
                    if (st.status == StepStatus.WAITING) {
                        Text("批准执行", style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = s.onAccent,
                            modifier = Modifier.padding(start = 28.dp, top = 8.dp).clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).background(s.accentBrush).pressable { OmegaPlanner.approve(ctx, plan.id, st.id) }.padding(horizontal = 12.dp, vertical = 6.dp))
                    }
                    st.result?.let { r ->
                        Text(r.take(240), style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(start = 28.dp, top = 6.dp).then(if (st.sessionId != null) Modifier.pressable { onOpenSession(st.sessionId) } else Modifier))
                    }
                }
            }
        }
        if (editing) {
            item {
                Text("+ 添加步骤", style = OmegaType.Row, color = s.accent, modifier = Modifier.padding(20.dp).pressable { edit.add(PlanStep(title = "新步骤", display = 1)) })
            }
            item {
                Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.weight(1f)) {
                        GradientButton("开始执行", Modifier.fillMaxWidth()) {
                            OmegaPlanner.editSteps(ctx, plan.id, edit.toList()); OmegaPlanner.start(ctx, plan.id)
                        }
                    }
                    Text("修改", style = OmegaType.Row, color = s.ink, modifier = Modifier.align(Alignment.CenterVertically).clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Large)).background(s.glass)
                        .pressable { scope.launch { OmegaPlanner.editSteps(ctx, plan.id, edit.toList()); OmegaPlanner.replan(ctx, plan.id, "用户要求修改") } }.padding(horizontal = 20.dp, vertical = 13.dp))
                }
            }
        } else if (plan.state == PlanState.RUNNING) {
            item { Box(Modifier.padding(16.dp)) { GradientButton("停止计划", Modifier.fillMaxWidth()) { OmegaPlanner.cancel(ctx, plan.id) } } }
        }
    }
}


/** Plan state in plain Chinese (no raw enum names on screen). */
fun planStateLabel(st: PlanState): String = when (st) {
    PlanState.DRAFT -> "待确认"
    PlanState.RUNNING -> "执行中"
    PlanState.DONE -> "已完成"
    PlanState.FAILED -> "失败"
    PlanState.CANCELLED -> "已停止"
}
