package com.omegabot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.omegabot.core.OmegaEngine
import com.openminis.app.ui.navigation.Routes

private data class MeRow(val title: String, val glyph: OmegaGlyphDef, val tint: Color, val sub: String? = null, val trailing: String? = null, val trailingColor: Color? = null, val route: String? = null, val action: (() -> Unit)? = null)

/**
 * [omegabot 1.0.4] 我的 (mockup 05) — replaces 1.0.3's 更多 tab. Profile card,
 * quick grid (人格 / 技能 / 记忆 / MCP), then AI 与模型 · 个性化 · 能力 ·
 * 内容 · 运行环境 · 诊断与日志 · 系统. The list ends with enough bottom
 * padding (nav bar + system bar + margin) that the last groups scroll fully
 * clear of the floating navigation bar (1.0.3 hid 诊断与日志 / 系统 behind it).
 */
@Composable
fun OmegaMeTab(nav: NavController, navBarHeight: Dp) {
    val s = LocalOmegaSkin.current
    val engine by OmegaEngine.state.collectAsState()
    val soul by com.openminis.app.agent.SoulStore.cachedMetadata.collectAsState()
    val autonomyLabel = listOf("手动", "半自动", "全自动")[engine.autonomy.coerceIn(0, 2)]
    val go: (String) -> Unit = { r -> runCatching { nav.navigate(r) } }
    val sysBottom = WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    // [omegabot 1.0.8] 我的 IS the settings page (SETTINGS_IA.md §3): 6 groups, every feature ≤ 2 taps,
    // duplicates merged (权限 ×4 → 权限与自动化; 后台操控与虚拟屏 → 设备; 终端/文件 → 沙箱; 外观 ×3 → 外观).
    val devicesTab: () -> Unit = { OmegaShellState.request(OmegaTabs.DEVICES) }
    val groups: List<Pair<String, List<MeRow>>> = listOf(
        "Omega" to listOf(
            MeRow("审美与表达", OmegaIcons.wand, Color(0xFFA78BFA), route = OmegaRoutes.TASTE),
            MeRow("主动引擎", OmegaIcons.bell, Color(0xFFF472B6), sub = "信号、免打扰、最近主动行为", route = OmegaRoutes.PROACTIVE),
            MeRow("语音", OmegaIcons.mic, Color(0xFFF472B6), sub = "按住说话，转成文字发给 Omega", route = Routes.MIBOT_VOICE),
            MeRow("动态 · 点子 · 群聊", OmegaIcons.history, Color(0xFF8E8E98), route = com.openminis.app.ui.glass.GlassRoutes.FEED),
        ),
        "模型" to listOf(
            MeRow("模型与服务商", OmegaIcons.cpu, Color(0xFF8B7CFF), trailing = if (engine.modelOk) null else "去配置", trailingColor = if (engine.modelOk) null else s.warn, route = Routes.PROVIDER_LIST),
            MeRow("模型组", OmegaIcons.layers, Color(0xFF8B7CFF), sub = "别名、回退、子模型", route = Routes.MODEL_GROUPS),
            MeRow("AI 网关 / API Key", OmegaIcons.key, Color(0xFF22D3EE), route = com.openminis.app.mibot.gateway.GatewayRoutes.GATEWAY),
            MeRow("magpie 网关", OmegaIcons.server, Color(0xFF60A5FA), sub = "本机或 VPS 模型网关", route = OmegaRoutes.MAGPIE),
        ),
        "账号" to listOf(
            MeRow("账号台账", OmegaIcons.key, Color(0xFFFFB020), sub = "网站与应用账号、密钥（加密）", route = com.openminis.app.mibot.vault.VaultRoutes.LIST),
            MeRow("邮箱", OmegaIcons.mail, Color(0xFF60A5FA), sub = "临时邮箱、验证码、AI 邮箱", route = com.openminis.app.mibot.mail.MailRoutes.LEDGER),
        ),
        "能力" to listOf(
            MeRow("插件市场", OmegaIcons.puzzle, Color(0xFF34D399), sub = "DSH 插件：安装、部分可用、已装", route = com.openminis.app.mibot.plugins.PluginRoutes.MARKET),
            MeRow("工具开关", OmegaIcons.box, Color(0xFF8E8E98), sub = "浏览器、提问卡片、委派", route = Routes.AGENT_TOOLS),
            MeRow("伙伴（子智能体）", OmegaIcons.sparkles, Color(0xFF34D399), sub = "可被主 AI 调用", route = Routes.SUB_AGENTS),
            MeRow("定时任务", OmegaIcons.clock, Color(0xFF60A5FA), route = Routes.SCHEDULED_TASKS),
        ),
        "手机与电脑" to listOf(
            MeRow("操控手机 · 虚拟屏", OmegaIcons.devices, Color(0xFF2FB67C), sub = "Agent 用 phone_app 工具打开应用、读屏、点按", action = devicesTab),
            MeRow("权限与自动化", OmegaIcons.shield, Color(0xFF34D399), sub = "自治等级 · 系统授权 · 工具权限 · 应用接入", trailing = autonomyLabel, route = OmegaRoutes.PERMS_HUB),
            MeRow("连接电脑", OmegaIcons.server, Color(0xFF22D3EE), sub = "Tailscale、MCP、SSH（电脑连接服务待启用）", route = OmegaRoutes.PC_LINK),
            MeRow("网络与远程", OmegaIcons.globe, Color(0xFF22D3EE), route = Routes.NETWORK_TAILSCALE),
        ),
        "系统" to listOf(
            MeRow("功能自检", OmegaIcons.pulse, Color(0xFF30D158), sub = "每项能力 通过 / 失败 / 未配置，一键修复", route = OmegaRoutes.SELF_CHECK),
            MeRow("沙箱 · 终端 · 文件", OmegaIcons.terminal, Color(0xFF34D399), route = com.openminis.app.mibot.sandbox.SandboxRoutes.SANDBOX),
            MeRow("外观", OmegaIcons.palette, Color(0xFFFF8A5B), trailing = "皮肤 · 字体 · 导航栏", route = OmegaRoutes.APPEARANCE),
            MeRow("诊断与日志", OmegaIcons.file, Color(0xFFFF6B5A), sub = "健康检查、语音自检、导出诊断包", route = com.openminis.app.mibot.settings.DiagnosticsRoutes.DIAGNOSTICS),
            MeRow("语音自检", OmegaIcons.mic, Color(0xFFF472B6), sub = "麦克风、识别引擎、录音电平", route = OmegaRoutes.VOICE_TEST),
            MeRow("拒答记录", OmegaIcons.file, Color(0xFFFFB020), sub = "三层策略、拒答日志、过度拒答自检", route = OmegaRoutes.REFUSALS),
            MeRow("自定义提示层", OmegaIcons.file, Color(0xFFA78BFA), sub = "正向 / 负向提示，每次对话重新读取，一键撤销", route = OmegaRoutes.SELF_LAYERS),
            MeRow("全部设置", OmegaIcons.settings, Color(0xFF8E8E98), route = Routes.SETTINGS),
            MeRow("新手引导", OmegaIcons.info, Color(0xFF60A5FA), sub = "模型、Shizuku、权限一步步配好", route = OmegaRoutes.ONBOARDING),
            MeRow("关于", OmegaIcons.info, Color(0xFF8E8E98), route = Routes.ABOUT),
        ),
    )

    LazyColumn(
        // statusBarsPadding on the list (not the header item) so scrolled rows clip below the status bar instead of sliding under its icons.
        Modifier.fillMaxSize().statusBarsPadding().testTag("omega_me"),
        contentPadding = PaddingValues(bottom = navBarHeight + sysBottom + 28.dp),
    ) {
        item(key = "hdr") {
            val back = LocalOmegaTabBack.current
            Row(Modifier.fillMaxWidth().padding(start = if (back != null) 14.dp else 22.dp, end = 16.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (back != null) { OmegaRoundButton(OmegaIcons.chevLeft, "返回", onClick = back); Spacer(Modifier.width(12.dp)) }
                Text("我的", style = OmegaType.Hero, color = s.ink, modifier = Modifier.weight(1f))
                Box(Modifier.size(44.dp).clip(CircleShape).background(s.glass).pressable { go(Routes.SETTINGS) }, contentAlignment = Alignment.Center) {
                    OmegaGlyph(OmegaIcons.search, "搜索设置", tint = s.ink, size = 20.dp)
                }
            }
        }
        item(key = "profile") {
            OmegaCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()) {
                Row(Modifier.pressable { go(Routes.SOUL) }.padding(16.dp), verticalAlignment = Alignment.CenterVertically) {
                    OmegaFace(56.dp, Modifier.testTag("omega_me_face"), online = true)
                    Spacer(Modifier.width(14.dp))
                    Column(Modifier.weight(1f)) {
                        Text(soul.name.ifBlank { "Omega" }, style = OmegaType.Row.copy(fontSize = 19.sp), color = s.ink)
                        Text(
                            listOfNotNull(soul.style.takeIf { it.isNotBlank() }, when (soul.lang) { "zh" -> "中文"; "en" -> "English"; else -> "自动语言" }).joinToString(" · "),
                            style = OmegaType.Caption, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        )
                    }
                    if (!engine.modelOk) {
                        Text("模型未配置", style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.warn,
                            modifier = Modifier.clip(RoundedCornerShape(50)).background(s.warn.copy(alpha = 0.16f)).padding(horizontal = 10.dp, vertical = 4.dp))
                    }
                }
            }
        }
        item(key = "quick") {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(
                    Triple("人格", OmegaIcons.sparkles, Color(0xFFA78BFA)) to Routes.SOUL,
                    Triple("技能", OmegaIcons.wand, Color(0xFF22D3EE)) to Routes.SKILLS,
                    Triple("记忆", OmegaIcons.brain, Color(0xFFF472B6)) to Routes.MEMORY,
                    Triple("MCP", OmegaIcons.puzzle, Color(0xFF34D399)) to Routes.MCP,
                ).forEach { (t, route) ->
                    val shape = RoundedCornerShape(OmegaRadius.Card)
                    Column(
                        Modifier.weight(1f).clip(shape).background(if (s.dark) s.surface else Color.White).border(0.8.dp, s.edge, shape)
                            .pressable { go(route) }.padding(vertical = 14.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        OmegaIconTile(t.second, t.third, size = 40.dp, iconSize = 20.dp)
                        Spacer(Modifier.height(8.dp))
                        Text(t.first, style = OmegaType.Body, color = s.ink)
                    }
                }
            }
        }
        groups.forEach { (title, rows) ->
            item(key = "h-$title") { OmegaSectionTitle(title) }
            item(key = "g-$title") {
                OmegaCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                    rows.forEachIndexed { i, r ->
                        if (i > 0) OmegaDivider(start = 74.dp)
                        OmegaListRow(
                            r.title, sub = r.sub, glyph = r.glyph, glyphTint = r.tint, trailing = r.trailing, trailingColor = r.trailingColor,
                            onClick = { r.action?.invoke() ?: r.route?.let(go) },
                        )
                    }
                }
            }
        }
        item(key = "ver") {
            Text(
                "OmegaBot ${runCatching { com.openminis.app.BuildConfig.VERSION_NAME }.getOrDefault("")}",
                style = OmegaType.Caption, color = s.ink2, modifier = Modifier.fillMaxWidth().padding(top = 20.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
        }
    }
}
