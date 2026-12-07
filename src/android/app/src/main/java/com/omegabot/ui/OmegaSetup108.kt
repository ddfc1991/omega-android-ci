package com.omegabot.ui

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.omegabot.core.OmegaControl
import com.omegabot.core.OmegaSelfCheck
import com.omegabot.core.OmegaShizuku
import com.openminis.app.accessibility.MinisAccessibilityService
import com.openminis.app.offload.ShizukuManager
import com.openminis.app.ui.navigation.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/*
 * [omegabot 1.0.8] New pages: 功能自检, 无障碍开启引导, 权限与自动化 (one hub, one autonomy switch),
 * 连接电脑 (explainer; the service itself is not started in 1.0.8).
 */

private fun Context.toast(s: String) = Toast.makeText(this, s, Toast.LENGTH_LONG).show()

/** Opens an OmegaSelfCheck fix target (route / system intent). */
internal fun openSelfCheckRoute(nav: NavController, route: String) {
    if (route == OmegaSelfCheck.ROUTE_DEVICES) {
        OmegaShellState.request(OmegaTabs.DEVICES)
        (nav as? androidx.navigation.NavHostController)?.goOmegaHome() ?: nav.popBackStack()
    } else runCatching { nav.navigate(route) }
}

// ---------------------------------------------------------------------------------------- 功能自检

@Composable
fun OmegaSelfCheckScreen(nav: NavController, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    val report by OmegaSelfCheck.last.collectAsState()
    val running by OmegaSelfCheck.running.collectAsState()
    var busyAction by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { if (OmegaSelfCheck.last.value == null || System.currentTimeMillis() - (OmegaSelfCheck.last.value?.at ?: 0) > 60_000) OmegaSelfCheck.run(ctx) }

    fun fix(item: OmegaSelfCheck.Item) {
        val f = item.fix ?: return
        when {
            f.route != null -> openSelfCheckRoute(nav, f.route)
            f.intent != null -> runCatching { ctx.startActivity(OmegaSelfCheck.systemIntent(ctx, f.intent)) }
                .onFailure { runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }
            f.action != null -> {
                busyAction = item.id
                scope.launch {
                    val msg = OmegaSelfCheck.runAction(ctx, f.action)
                    busyAction = null
                    ctx.toast(msg)
                    // [omegabot 1.0.12] re-run the same (full) check, so the list does not shrink to the quick subset
                    OmegaSelfCheck.run(ctx, deep = true)
                }
            }
        }
    }

    OmegaPageScaffold(title = "功能自检", onBack = onBack, actions = {
        Box(Modifier.size(40.dp).clip(CircleShape).pressable { report?.let { runCatching { ctx.startActivity(OmegaSelfCheck.shareIntent(ctx, it)) } } }, contentAlignment = Alignment.Center) {
            OmegaGlyph(OmegaIcons.upload, "导出报告", tint = s.ink, size = 20.dp)
        }
    }) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 28.dp).testTag("omega_selfcheck")) {
            // Summary card
            OmegaCard(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        val r = report
                        Text(
                            when {
                                running && r == null -> "正在检查…"
                                r == null -> "还没检查"
                                r.fail == 0 && r.unset == 0 -> "全部通过"
                                r.fail == 0 -> "可以用，${r.unset} 项未配置"
                                else -> "${r.fail} 项失败"
                            },
                            style = OmegaType.Row.copy(fontSize = 19.sp), color = if ((r?.fail ?: 0) > 0) s.bad else s.ink,
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            r?.let { "通过 ${it.pass} · 失败 ${it.fail} · 未配置 ${it.unset} · ${if (it.mode == "quick") "快速" else "完整"}" + if (running) " · 重新检查中…" else "" } ?: "检查模型、权限、虚拟屏、沙箱、浏览器桥、插件等每一项能力",
                            style = OmegaType.Caption, color = s.ink2,
                        )
                    }
                    OmegaPillButton(if (running) "检查中…" else "重新检测", glyph = OmegaIcons.refresh, primary = true, enabled = !running) {
                        scope.launch { OmegaSelfCheck.run(ctx) }
                    }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OmegaPillButton("导出报告", Modifier.weight(1f), glyph = OmegaIcons.upload, enabled = report != null) {
                    report?.let { runCatching { ctx.startActivity(OmegaSelfCheck.shareIntent(ctx, it)) } }
                }
                OmegaPillButton("导出 JSON", Modifier.weight(1f), glyph = OmegaIcons.upload, enabled = report != null) {
                    report?.let { runCatching { ctx.startActivity(OmegaSelfCheck.shareJsonIntent(ctx, it)) } }
                }
                OmegaPillButton("无障碍引导", Modifier.weight(1f), glyph = OmegaIcons.shield) { runCatching { nav.navigate(OmegaRoutes.A11Y_GUIDE) } }
            }
            val items = report?.items.orEmpty()
            items.groupBy { it.group }.forEach { (group, rows) ->
                OmegaSectionTitle(group)
                OmegaCard(Modifier.fillMaxWidth()) {
                    rows.forEachIndexed { i, it ->
                        if (i > 0) OmegaDivider(start = 50.dp)
                        SelfCheckRow(it, busy = busyAction == it.id) { fix(it) }
                    }
                }
            }
            if (items.isEmpty() && running) {
                Spacer(Modifier.height(24.dp))
                Text("正在逐项检查（网络和沙箱最多约 45 秒）…", style = OmegaType.Body, color = s.ink2, modifier = Modifier.padding(horizontal = 6.dp))
            }
            // [omegabot 1.0.12] browser bridge / sandbox switches + one-tap installs
            OmegaBridgeSettingsCard()
            Spacer(Modifier.height(14.dp))
            Text("自检只读取状态；「一键修复」会在你点按后才执行（Shizuku 授权、修复沙箱、启动插件、测试生图会生成一张图）。报告也保存在 Android/data/${ctx.packageName}/files/omega-selfcheck.txt 和 .json。",
                style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(horizontal = 6.dp))
        }
    }
}

@Composable
private fun SelfCheckRow(item: OmegaSelfCheck.Item, busy: Boolean, onFix: () -> Unit) {
    val s = LocalOmegaSkin.current
    val color = when (item.status) {
        OmegaSelfCheck.Status.PASS -> s.ok
        OmegaSelfCheck.Status.FAIL -> s.bad
        OmegaSelfCheck.Status.UNSET -> s.warn
        OmegaSelfCheck.Status.INFO -> s.ink2
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(24.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
            OmegaGlyph(
                when (item.status) { OmegaSelfCheck.Status.PASS -> OmegaIcons.check; OmegaSelfCheck.Status.INFO -> OmegaIcons.info; else -> OmegaIcons.alert },
                null, tint = color, size = 14.dp,
            )
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(item.title, style = OmegaType.Row.copy(fontSize = 15.5.sp), color = s.ink, modifier = Modifier.weight(1f, fill = false))
                Spacer(Modifier.width(6.dp))
                Text(item.status.zh, style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = color,
                    modifier = Modifier.clip(RoundedCornerShape(50)).background(color.copy(alpha = 0.14f)).padding(horizontal = 7.dp, vertical = 1.dp))
            }
            Text(item.detail, style = OmegaType.Caption, color = s.ink2)
        }
        item.fix?.let { f ->
            Spacer(Modifier.width(8.dp))
            OmegaPillButton(if (busy) "处理中…" else f.label, primary = item.status == OmegaSelfCheck.Status.FAIL, enabled = !busy, onClick = onFix)
        }
    }
}

// ---------------------------------------------------------------------------------------- 无障碍开启引导

@Composable
fun OmegaA11yGuideScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    var running by remember { mutableStateOf(MinisAccessibilityService.getInstance() != null) }
    var result by remember { mutableStateOf<String?>(null) }
    val shizuku by ShizukuManager.snapshot.collectAsState()
    LaunchedEffect(Unit) { while (true) { running = MinisAccessibilityService.getInstance() != null; delay(1500) } }

    OmegaPageScaffold(title = "开启无障碍", onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 28.dp).testTag("omega_a11y_guide")) {
            OmegaCard(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(40.dp).clip(CircleShape).background((if (running) s.ok else s.warn).copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                        OmegaGlyph(if (running) OmegaIcons.check else OmegaIcons.shield, null, tint = if (running) s.ok else s.warn, size = 22.dp)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(if (running) "无障碍已开启" else "无障碍未开启", style = OmegaType.Row.copy(fontSize = 18.sp), color = s.ink)
                        Text(if (running) "Omega 可以读屏、点按、输入（操控手机）" else "开启后 Omega 才能替你操作其他应用", style = OmegaType.Caption, color = s.ink2)
                    }
                }
            }
            OmegaSectionTitle("方法一 · 用 Shizuku 一键开启（推荐）")
            OmegaCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Text(
                        if (ShizukuManager.isReady()) "Shizuku 已就绪：点下面的按钮，Omega 会通过 Shizuku 把自己加入系统无障碍列表，同时授予通知读取、悬浮窗、电池豁免等权限，不用进系统设置，也不受「受限设置」影响。"
                        else "Shizuku 状态：${shizuku.state.name}。先在 Shizuku 里启动服务并授权 Omega（新手引导里有步骤），再回来点一键开启。",
                        style = OmegaType.Body, color = s.ink,
                    )
                    Spacer(Modifier.height(10.dp))
                    OmegaPillButton("用 Shizuku 一键开启", glyph = OmegaIcons.zap, primary = true, enabled = ShizukuManager.isReady()) {
                        scope.launch {
                            val g = withContext(Dispatchers.IO) { OmegaShizuku.grantAll(ctx) }
                            result = g.joinToString("\n") { "${if (it.ok) "✓" else "✗"} ${it.name}" + if (!it.ok && it.detail.isNotBlank()) "：${it.detail}" else "" }
                            delay(1500); running = MinisAccessibilityService.getInstance() != null
                        }
                    }
                    result?.let { Spacer(Modifier.height(8.dp)); Text(it, style = OmegaType.Caption, color = s.ink2) }
                }
            }
            OmegaSectionTitle("方法二 · 手动开启（侧载安装先放行「受限设置」）")
            OmegaCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    GuideStep(1, "打开 Omega 的「应用信息」", "Android 13+ 对不是从应用商店安装的应用会挡住无障碍开关，显示「受限设置」。", mock = listOf("应用信息", "OmegaBot", "⋮  允许受限设置")) {
                        runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                    GuideStep(2, "点右上角 ⋮ →「允许受限设置」", "realme / OPPO（ColorOS）也可能叫「允许受限制的设置」。没有这一项说明不需要，直接下一步。验证身份后返回。", mock = listOf("⋮", "允许受限设置", "已允许")) {}
                    GuideStep(3, "打开 无障碍 › 已下载的应用 › Omega", "把开关打开，确认弹窗选「允许」。", mock = listOf("无障碍", "已下载的应用", "Omega  ●")) {
                        runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                    GuideStep(4, "回到 Omega", "这一页顶部会变成「无障碍已开启」。如果开关打开了但仍显示未开启：关掉再打开一次，或重启手机。", mock = null) {}
                }
            }
            Spacer(Modifier.height(12.dp))
            Text("无障碍只用于你让 Omega 做的操作：读屏、点按、输入、截图。遇到支付、密码、验证码页面，Omega 会自动暂停等你确认。",
                style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(horizontal = 6.dp))
        }
    }
}

/** One numbered step with a tiny drawn "phone screen" illustration of what the user will see. */
@Composable
private fun GuideStep(n: Int, title: String, body: String, mock: List<String>?, onOpen: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(verticalAlignment = Alignment.Top) {
        Box(Modifier.size(26.dp).clip(CircleShape).background(s.accent), contentAlignment = Alignment.Center) {
            Text("$n", style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = s.onAccent)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = OmegaType.Row.copy(fontSize = 15.5.sp), color = s.ink)
            Text(body, style = OmegaType.Caption, color = s.ink2)
            if (mock != null) {
                Spacer(Modifier.height(8.dp))
                Column(
                    Modifier.width(190.dp).clip(RoundedCornerShape(14.dp)).background(if (s.dark) Color(0xFF1C1C20) else Color(0xFFF2F2F5))
                        .border(1.dp, s.edge, RoundedCornerShape(14.dp)).padding(10.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(Modifier.width(44.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(s.ink2.copy(alpha = 0.4f)).align(Alignment.CenterHorizontally))
                    mock.forEachIndexed { i, line ->
                        val hl = i == mock.lastIndex
                        Text(line, style = OmegaType.Caption.copy(fontWeight = if (hl) FontWeight.Bold else FontWeight.Normal), color = if (hl) s.accent else s.ink,
                            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (hl) s.accent.copy(alpha = 0.14f) else Color.Transparent).padding(horizontal = 8.dp, vertical = 4.dp))
                    }
                }
                Spacer(Modifier.height(6.dp))
                OmegaPillButton("去打开", glyph = OmegaIcons.chevRight, onClick = onOpen)
            }
        }
    }
}

// ---------------------------------------------------------------------------------------- 权限与自动化

@Composable
fun OmegaPermissionsHubScreen(nav: NavController, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val autonomy by OmegaControl.autonomyFlow.collectAsState()
    val a11y = MinisAccessibilityService.getInstance() != null
    OmegaPageScaffold(title = "权限与自动化", onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 28.dp).testTag("omega_perms_hub")) {
            OmegaSectionTitle("自治等级（唯一开关）")
            OmegaCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(12.dp)) {
                    val levels = listOf(
                        Triple(OmegaControl.AUTONOMY_SUGGEST, "手动", "只建议，每一步都等你确认"),
                        Triple(OmegaControl.AUTONOMY_SEMI, "半自动", "常规操作直接做，发送 / 付款前确认"),
                        Triple(OmegaControl.AUTONOMY_FULL, "全自动", "放手去做（含自动化最高档：AI 邮箱自动发送、验证码自动填写）；付款仍会暂停确认"),
                    )
                    levels.forEach { (lv, name, sub) ->
                        val sel = autonomy == lv
                        Row(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(if (sel) s.accent.copy(alpha = 0.14f) else Color.Transparent)
                                .pressable { OmegaControl.setAutonomy(ctx, lv) }.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Box(Modifier.size(18.dp).clip(CircleShape).border(2.dp, if (sel) s.accent else s.ink2, CircleShape).padding(4.dp).clip(CircleShape).background(if (sel) s.accent else Color.Transparent))
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                Text(name, style = OmegaType.Row.copy(fontSize = 15.5.sp), color = s.ink)
                                Text(sub, style = OmegaType.Caption, color = s.ink2)
                            }
                        }
                    }
                }
            }
            OmegaSectionTitle("系统授权")
            OmegaCard(Modifier.fillMaxWidth()) {
                HubRow("无障碍（操控手机）", if (a11y) "已开启" else "未开启 · 一键开启 / 受限设置指引", if (a11y) s.ok else s.warn) { runCatching { nav.navigate(OmegaRoutes.A11Y_GUIDE) } }
                OmegaDivider(start = 16.dp)
                HubRow("全部授权状态", "通知、悬浮窗、电池、Shizuku、精确闹钟 → 功能自检", null) { runCatching { nav.navigate(OmegaRoutes.SELF_CHECK) } }
                OmegaDivider(start = 16.dp)
                HubRow("已授予清单", "这台手机上 Omega 能用什么、用来做什么", null) { runCatching { nav.navigate(com.openminis.app.mibot.settings.CapRoutes.PAGE) } }
            }
            OmegaSectionTitle("Agent 能做什么")
            OmegaCard(Modifier.fillMaxWidth()) {
                HubRow("工具权限", "每个手机能力：允许 / 询问 / 禁止", null) { runCatching { nav.navigate(Routes.PERMISSIONS) } }
                OmegaDivider(start = 16.dp)
                HubRow("应用接入", "哪些应用允许 Omega 操作（读屏、点按都会检查）", null) { runCatching { nav.navigate(OmegaRoutes.APP_ACCESS) } }
                OmegaDivider(start = 16.dp)
                HubRow("确认与上限、紧急停止", "付款 / 发消息确认、每日上限", null) { runCatching { nav.navigate(OmegaRoutes.CONTROL) } }
                OmegaDivider(start = 16.dp)
                // [omegabot 1.0.11] 自动使用插件 (default ON).
                var pluginsAuto by remember { mutableStateOf(com.omegabot.core.OmegaPlugins.autoUse(ctx)) }
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 11.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("自动使用插件", style = OmegaType.Row.copy(fontSize = 15.5.sp), color = s.ink)
                        Text("已安装插件的工具始终交给 AI，需要时自动启动宿主", style = OmegaType.Caption, color = s.ink2)
                    }
                    OmegaSwitch(pluginsAuto, { v -> pluginsAuto = v; com.omegabot.core.OmegaPlugins.setAutoUse(ctx, v) })
                }
            }
        }
    }
}

@Composable
private fun HubRow(title: String, sub: String, dot: Color?, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().pressable(onClick = onClick).padding(horizontal = 16.dp, vertical = 13.dp), verticalAlignment = Alignment.CenterVertically) {
        if (dot != null) { Box(Modifier.size(8.dp).clip(CircleShape).background(dot)); Spacer(Modifier.width(10.dp)) }
        Column(Modifier.weight(1f)) {
            Text(title, style = OmegaType.Row.copy(fontSize = 15.5.sp), color = s.ink)
            Text(sub, style = OmegaType.Caption, color = s.ink2)
        }
        OmegaGlyph(OmegaIcons.chevRight, null, tint = s.ink2, size = 18.dp)
    }
}

// ---------------------------------------------------------------------------------------- 连接电脑

@Composable
fun OmegaPcLinkScreen(nav: NavController, onBack: () -> Unit) {
    val s = LocalOmegaSkin.current
    OmegaPageScaffold(title = "连接电脑", onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 28.dp).testTag("omega_pc_link")) {
            OmegaCard(Modifier.fillMaxWidth().padding(top = 6.dp)) {
                Column(Modifier.padding(16.dp)) {
                    Text("电脑连接服务：未启用", style = OmegaType.Row.copy(fontSize = 17.sp), color = s.warn)
                    Spacer(Modifier.height(4.dp))
                    Text("Omega 里已经有一套电脑连接实现（本地任务 API + MCP 服务端，支持 USB 端口转发和局域网），但 1.0.8 还没有把它打开，也没有扫码配对。下一版会在这里加开关、二维码和电脑端 `npx omega-pc`。",
                        style = OmegaType.Caption, color = s.ink2)
                }
            }
            OmegaSectionTitle("现在就能用的方式")
            OmegaCard(Modifier.fillMaxWidth()) {
                HubRow("Tailscale（同一网络 / 远程）", "手机和电脑登录同一个 tailnet，沙箱里直接 ssh / curl 电脑", null) { runCatching { nav.navigate(Routes.NETWORK_TAILSCALE) } }
                OmegaDivider(start = 16.dp)
                HubRow("MCP：连电脑上的工具服务", "电脑跑 HTTP MCP 服务，手机添加地址后 Agent 可调用", null) { runCatching { nav.navigate(Routes.MCP) } }
                OmegaDivider(start = 16.dp)
                HubRow("magpie 网关", "电脑或 VPS 上的模型网关地址", null) { runCatching { nav.navigate(OmegaRoutes.MAGPIE) } }
                OmegaDivider(start = 16.dp)
                HubRow("终端（ssh 到电脑）", "沙箱里 apk add openssh 后 ssh user@电脑", null) { runCatching { nav.navigate(Routes.terminal()) } }
            }
        }
    }
}
