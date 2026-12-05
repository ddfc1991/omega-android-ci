package com.omegabot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.omegabot.core.OmegaDistroPrefs
import com.omegabot.core.OmegaShellSession
import com.omegabot.core.SandboxDoctor
import com.openminis.app.mibot.sandbox.LinuxDistros
import com.openminis.app.sandbox.RootfsInstallState
import com.openminis.app.sandbox.RootfsManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [omegabot 1.0.10] 沙箱 (home tile): pick a distro (Alpine built-in · Debian 13 · Ubuntu 24.04),
 * install / reset it with progress, and type commands in a terminal-style session running in
 * that rootfs under PRoot. The full settings page (DNS, mounts, mirrors…) is behind ⚙.
 */
@Composable
fun OmegaSandboxPage(nav: NavHostController, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    remember(ctx) { OmegaDistroPrefs.init(ctx); 0 }
    val sel by OmegaDistroPrefs.selected.collectAsState()
    val live by LinuxDistros.live.collectAsState()
    val mgr = remember { RootfsManager.getInstance(ctx.applicationContext) }
    val alpineState by mgr.installState.collectAsState()
    val doctorBusy by SandboxDoctor.busy.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    val installed = remember(sel, live, alpineState, tick) { OmegaDistroPrefs.installed(ctx, sel) }
    val busy = if (sel == "alpine") (alpineState is RootfsInstallState.Downloading || alpineState is RootfsInstallState.Extracting ||
        alpineState is RootfsInstallState.Preparing || alpineState is RootfsInstallState.Finalizing || doctorBusy != null) else LinuxDistros.isBusy(sel) || (live[sel]?.let { it.isNotEmpty() && !it.startsWith("安装失败") } ?: false)
    val msg: String = if (sel == "alpine") (doctorBusy ?: if (alpineState is RootfsInstallState.Installed || installed) "已安装 · 内置在 App 里，AI 的命令也在这里跑" else sandboxInstallStep(alpineState).first)
        else live[sel].orEmpty().ifEmpty { if (installed) "已安装" else "未安装 · ${LinuxDistros.find(sel)?.size ?: ""}" }
    val failed = msg.startsWith("安装失败") || alpineState is RootfsInstallState.Failed && sel == "alpine"
    var checkOut by remember { mutableStateOf<String?>(null) }
    var checking by remember { mutableStateOf(false) }

    // One session per distro; replaced when the distro changes or the page closes.
    var session by remember { mutableStateOf<OmegaShellSession?>(null) }
    var startErr by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(sel, installed) {
        session?.stop(); session = null; startErr = null
        if (installed) {
            val ss = OmegaShellSession(sel)
            startErr = ss.start(ctx)
            session = ss
        }
    }
    DisposableEffect(Unit) { onDispose { session?.stop() } }
    val noLines = remember { kotlinx.coroutines.flow.MutableStateFlow(emptyList<String>()) }
    val noFlag = remember { kotlinx.coroutines.flow.MutableStateFlow(false) }
    val noCwd = remember { kotlinx.coroutines.flow.MutableStateFlow("/root") }
    val lines by (session?.lines ?: noLines).collectAsState()
    val alive by (session?.alive ?: noFlag).collectAsState()
    val running by (session?.busy ?: noFlag).collectAsState()
    val cwd by (session?.cwd ?: noCwd).collectAsState()
    val termState = rememberLazyListState()
    LaunchedEffect(lines.size) { if (lines.isNotEmpty()) termState.scrollToItem(lines.lastIndex) }
    var input by remember { mutableStateOf("") }

    fun install(reset: Boolean) {
        if (sel == "alpine") {
            SandboxDoctor.repair(ctx, reinstall = true) { r -> OmegaToast.show(if (r.healthy) "沙箱已修复" else r.summary, if (r.healthy) OmegaToastData.Tone.OK else OmegaToastData.Tone.BAD); tick++ }
            return
        }
        session?.stop(); session = null
        if (reset) LinuxDistros.remove(ctx, sel)
        LinuxDistros.installWithMessage(ctx, sel) { tick++ }
        tick++
    }
    fun send() {
        val t = input.trim(); if (t.isEmpty()) return
        val ss = session ?: return
        if (t == "clear") { ss.clear(); input = ""; return }
        if (ss.send(t)) input = ""
    }

    OmegaPageScaffold(title = "沙箱", onBack = onBack, actions = {
        OmegaRoundButton(OmegaIcons.settings, "沙箱设置", Modifier.testTag("omega_sandbox_settings")) {
            nav.navigate(com.openminis.app.mibot.sandbox.SandboxRoutes.SANDBOX)
        }
    }) {
        Column(Modifier.fillMaxSize().imePadding().testTag("omega_sandbox_page")) {
            Column(Modifier.padding(horizontal = 16.dp)) {
                OmegaSegmented(
                    listOf("Alpine", "Debian 13", "Ubuntu 24.04"),
                    OmegaDistroPrefs.ids.indexOf(sel).coerceAtLeast(0),
                    { i -> OmegaDistroPrefs.select(ctx, OmegaDistroPrefs.ids[i]); checkOut = null },
                    modifier = Modifier.testTag("omega_sandbox_distro"),
                )
                Spacer(Modifier.height(10.dp))
                OmegaCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            LiveDot(when { failed -> s.bad; busy -> s.warn; installed -> s.ok; else -> s.ink2 }, pulse = busy, size = 9.dp)
                            Spacer(Modifier.width(8.dp))
                            Text(OmegaDistroPrefs.label(sel), style = OmegaType.Row, color = s.ink, modifier = Modifier.weight(1f))
                            Text(when { failed -> "出错"; busy -> "进行中"; installed -> if (alive) "运行中" else "已安装"; else -> "未安装" },
                                style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = when { failed -> s.bad; busy -> s.warn; installed -> s.ok; else -> s.ink2 })
                        }
                        Spacer(Modifier.height(4.dp))
                        SelectionContainer { Text(msg, style = OmegaType.Caption, color = if (failed) s.bad else s.ink2, maxLines = if (failed) 12 else 3) }
                        if (busy) {
                            Spacer(Modifier.height(8.dp))
                            val pct = Regex("(\\d+)%").find(msg)?.groupValues?.get(1)?.toFloatOrNull()?.div(100f)
                            val mod = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
                            if (pct != null) LinearProgressIndicator(progress = { pct }, modifier = mod, color = s.accent, trackColor = s.glass)
                            else LinearProgressIndicator(modifier = mod, color = s.accent, trackColor = s.glass)
                        }
                        Spacer(Modifier.height(10.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            if (!installed && !busy) OmegaPillButton(if (failed) "重试安装" else "安装", glyph = OmegaIcons.download, primary = true, modifier = Modifier.testTag("omega_sandbox_install_btn")) { install(false) }
                            if (installed && !busy) OmegaPillButton("自检", glyph = OmegaIcons.pulse) {
                                checking = true; checkOut = null
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) {
                                        if (sel == "alpine") runCatching { SandboxDoctor.check(ctx).let { rep -> rep.healthy to rep.steps.joinToString("\n") { st -> (if (st.ok) "✓ " else "✗ ") + st.label + (if (st.detail.isNotBlank()) "：" + st.detail else "") } } }.getOrElse { false to (it.message ?: "失败") }
                                        else LinuxDistros.selfCheck(ctx, sel)
                                    }
                                    checking = false
                                    checkOut = (if (r.first) "自检通过\n" else "自检未通过\n") + r.second
                                }
                            }
                            if (installed && !busy) OmegaPillButton(if (sel == "alpine") "修复 / 重装" else "重置", glyph = OmegaIcons.refresh, danger = true) { install(true) }
                            if (installed && !busy && sel != "alpine") OmegaPillButton("删除", glyph = OmegaIcons.trash, danger = true) {
                                session?.stop(); session = null; LinuxDistros.remove(ctx, sel); tick++
                                OmegaToast.show("已删除 ${OmegaDistroPrefs.label(sel)}", OmegaToastData.Tone.OK)
                            }
                            if (sel != "alpine" && !busy) OmegaPillButton("测镜像", glyph = OmegaIcons.globe) {
                                checking = true; checkOut = null
                                scope.launch {
                                    val r = withContext(Dispatchers.IO) { LinuxDistros.probe(sel) }
                                    checking = false
                                    checkOut = "镜像（按顺序尝试）：\n" + r.joinToString("\n")
                                }
                            }
                        }
                        if (checking) Text("检查中…", style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(top = 8.dp))
                        checkOut?.let { SelectionContainer { Text(it, style = OmegaType.Mono, color = s.ink, modifier = Modifier.padding(top = 8.dp)) } }
                    }
                }
                Spacer(Modifier.height(10.dp))
            }
            // Terminal
            Box(
                Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp).clip(RoundedCornerShape(16.dp))
                    .background(Color(0xFF0C0E12)).testTag("omega_sandbox_terminal"),
            ) {
                if (!installed || session == null) {
                    Text(
                        startErr ?: if (busy) "安装完成后这里就能输入命令。" else "先安装 ${OmegaDistroPrefs.label(sel)}，然后在这里运行命令和脚本。",
                        style = OmegaType.Mono.copy(fontSize = 13.sp, lineHeight = 18.sp), color = Color(0xFF9AA4B2), modifier = Modifier.padding(14.dp),
                    )
                } else {
                    SelectionContainer {
                        LazyColumn(Modifier.fillMaxSize(), state = termState, contentPadding = PaddingValues(12.dp)) {
                            itemsIndexed(lines) { _, l ->
                                Text(l, style = OmegaType.Mono.copy(fontSize = 12.5.sp, lineHeight = 17.sp),
                                    color = if (l.startsWith("root@")) Color(0xFF7EE787) else if (l.startsWith("──") || l.startsWith("（")) Color(0xFF8B949E) else Color(0xFFE6EDF3))
                            }
                        }
                    }
                }
            }
            // Quick commands + input
            Column(Modifier.navigationBarsPadding().padding(horizontal = 16.dp, vertical = 8.dp)) {
                val quick = if (sel == "alpine") listOf("uname -a", "cat /etc/os-release", "apk update", "python3 --version", "ls -la")
                    else listOf("uname -a", "cat /etc/os-release", "apt update", "apt install -y python3", "ls -la")
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    quick.forEach { q ->
                        Text(q, style = OmegaType.Mono.copy(fontSize = 12.sp), color = s.ink2,
                            modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(s.glass).pressable(enabled = alive) { input = q; send() }.padding(horizontal = 10.dp, vertical = 6.dp))
                    }
                    Text("清屏", style = OmegaType.Caption, color = s.ink2,
                        modifier = Modifier.clip(RoundedCornerShape(10.dp)).background(s.glass).pressable { session?.clear() }.padding(horizontal = 10.dp, vertical = 6.dp))
                }
                Spacer(Modifier.height(8.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Row(
                        Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(24.dp)).background(s.surface2).padding(start = 14.dp, end = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(if (cwd == "/root") "~#" else "${cwd.substringAfterLast('/').ifEmpty { "/" }}#", style = OmegaType.Mono.copy(fontSize = 13.sp), color = s.accent)
                        Spacer(Modifier.width(8.dp))
                        BasicTextField(
                            value = input, onValueChange = { input = it }, singleLine = true, enabled = alive,
                            textStyle = OmegaType.Mono.copy(fontSize = 14.sp, color = s.ink), cursorBrush = SolidColor(s.accent),
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                            keyboardActions = KeyboardActions(onSend = { send() }),
                            modifier = Modifier.weight(1f).testTag("omega_sandbox_input"),
                            decorationBox = { inner -> Box { if (input.isEmpty()) Text(if (alive) "输入命令，回车运行" else "会话未运行", style = OmegaType.Mono.copy(fontSize = 14.sp), color = s.ink2); inner() } },
                        )
                    }
                    Spacer(Modifier.width(8.dp))
                    if (running) {
                        Box(Modifier.size(48.dp).clip(CircleShape).background(s.bad.copy(alpha = 0.16f)).pressable {
                            session?.stop(); scope.launch { val ss = OmegaShellSession(sel); startErr = ss.start(ctx); session = ss }
                        }, contentAlignment = Alignment.Center) { OmegaGlyph(OmegaIcons.stop, "停止并重开会话", tint = s.bad, size = 20.dp) }
                    } else {
                        Box(Modifier.size(48.dp).clip(CircleShape).background(if (alive) s.accent else s.surface2).pressable(enabled = alive) { send() }, contentAlignment = Alignment.Center) {
                            OmegaGlyph(OmegaIcons.arrowUp, "运行", tint = if (alive) s.onAccent else s.ink2, size = 20.dp)
                        }
                    }
                }
            }
        }
    }
}
