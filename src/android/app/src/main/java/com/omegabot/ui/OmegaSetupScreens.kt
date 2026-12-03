package com.omegabot.ui

import android.content.Context
import android.content.Intent
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.openminis.app.MinisApp
import com.openminis.app.mibot.settings.MibotSettingsActions
import com.openminis.app.offload.OffloadPermissionManager
import com.openminis.app.offload.ShizukuManager
import com.openminis.app.ui.navigation.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

// ───────────────────────── phone-control readiness ─────────────────────────

/** What phone control needs, read from the real system state. */
data class PhoneControlStatus(
    val a11y: Boolean,
    val shizuku: Boolean,
    val helper: Boolean,
    val agentAllowed: Boolean,
) {
    val ready: Boolean get() = a11y && (shizuku || helper) && agentAllowed
    /** "无障碍 / Shizuku" style list of what is still missing. */
    val missing: List<String> get() = buildList {
        if (!a11y) add("无障碍")
        if (!shizuku && !helper) add("Shizuku")
        if (!agentAllowed) add("Agent 权限")
    }

    companion object {
        fun a11yEnabled(ctx: Context): Boolean {
            if (com.openminis.app.accessibility.MinisAccessibilityService.getInstance() != null) return true
            val expected = "${ctx.packageName}/${com.openminis.app.accessibility.MinisAccessibilityService::class.java.name}"
            val list = runCatching { Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) }.getOrNull().orEmpty()
            return list.split(':').any { it.equals(expected, ignoreCase = true) }
        }

        fun agentAllowed(): Boolean = runCatching {
            listOf("a11y_cli", "shizuku_cli").all { OffloadPermissionManager.getLevel(it) == OffloadPermissionManager.PermissionLevel.BYPASS }
        }.getOrDefault(false)

        fun read(ctx: Context): PhoneControlStatus {
            val app = ctx.applicationContext as? MinisApp
            val helper = runCatching { app?.vdManager?.shellAvailable() == true }.getOrDefault(false)
            return PhoneControlStatus(
                a11y = a11yEnabled(ctx),
                shizuku = runCatching { ShizukuManager.isReady() }.getOrDefault(false),
                helper = helper,
                agentAllowed = agentAllowed(),
            )
        }

        /** Max permission, as the user asked: every agent tool allowed, settings tool on. */
        fun allowAll() {
            runCatching {
                OffloadPermissionManager.toolRegistry.forEach { OffloadPermissionManager.setLevel(it.toolName, OffloadPermissionManager.PermissionLevel.BYPASS) }
                com.openminis.app.config.MinisConfigPermissionStore.setEnabled(true)
            }
        }

        fun openAccessibility(ctx: Context) {
            runCatching { ctx.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        }
    }
}

/** Live [PhoneControlStatus], re-read every second (coming back from system settings updates it). */
@Composable
fun rememberPhoneControlStatus(): PhoneControlStatus {
    val ctx = LocalContext.current
    val st by produceState(PhoneControlStatus(a11y = false, shizuku = false, helper = false, agentAllowed = false)) {
        while (true) {
            value = withContext(Dispatchers.IO) { PhoneControlStatus.read(ctx) }
            delay(1000)
        }
    }
    return st
}

/**
 * The one status card on top of the permissions page: ready / what is missing,
 * each missing piece a one-tap fix.
 */
@Composable
fun PhoneControlCard(nav: NavController?, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val st = rememberPhoneControlStatus()
    val scope = rememberCoroutineScope()
    GlassCard(modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth().animateContentSize()) {
        Column(Modifier.padding(18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                LiveDot(if (st.ready) s.ok else s.warn, pulse = !st.ready, size = 8.dp)
                Spacer(Modifier.width(10.dp))
                Text(
                    if (st.ready) "手机控制：已就绪" else "手机控制：未就绪 · 还差 ${st.missing.joinToString(" / ")}",
                    style = OmegaType.Row, color = s.ink,
                )
            }
            if (!st.ready) {
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (!st.a11y) FixChip("开启无障碍") { PhoneControlStatus.openAccessibility(ctx) }
                    if (!st.shizuku && !st.helper) FixChip("授权 Shizuku") {
                        if (ShizukuManager.snapshot.value.state == ShizukuManager.State.NEED_PERMISSION) ShizukuManager.requestPermission()
                        else nav?.navigate(Routes.SHIZUKU)
                    }
                    if (!st.agentAllowed) FixChip("全部允许") {
                        PhoneControlStatus.allowAll()
                        OmegaToast.show("Agent 权限已全部允许", OmegaToastData.Tone.OK)
                    }
                }
            }
            if (st.shizuku && !st.helper) {
                val hs by OmegaHelperLauncher.state.collectAsState()
                Spacer(Modifier.height(10.dp))
                Text(
                    when (hs) {
                        OmegaHelperLauncher.State.Starting -> "正在启动手机助手…"
                        is OmegaHelperLauncher.State.Failed -> "重试启动手机助手 ›"
                        else -> "启动手机助手（虚拟屏运行其他应用需要它） ›"
                    },
                    style = OmegaType.Caption, color = s.accent,
                    modifier = Modifier.pressable {
                        OmegaHelperLauncher.start(ctx) { r ->
                            if (r == OmegaHelperLauncher.State.Ok) OmegaToast.show("手机助手已启动", OmegaToastData.Tone.OK)
                        }
                    },
                )
                (hs as? OmegaHelperLauncher.State.Failed)?.let {
                    Spacer(Modifier.height(6.dp))
                    Text("没能启动：${it.reason}", style = OmegaType.Caption, color = s.bad)
                }
            }
        }
    }
}

@Composable
private fun FixChip(text: String, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Text(text, style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = s.onAccent,
        modifier = Modifier.clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).background(s.accentBrush).pressable(onClick = onClick).padding(horizontal = 12.dp, vertical = 7.dp))
}

// ───────────────────────── phone helper launcher ─────────────────────────

/**
 * [omegabot 1.0.2] One shared, app-scoped launcher for the phone helper so the
 * onboarding step, the 权限 card and the 多屏 tab show the same state, a
 * started launch survives leaving the screen, and nothing can spin forever:
 * the attempt is capped at 15 s here on top of the manager's own ~10 s deadline.
 */
object OmegaHelperLauncher {
    sealed class State {
        object Idle : State()
        object Starting : State()
        object Ok : State()
        data class Failed(val reason: String) : State()
    }
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Main)
    private val _state = kotlinx.coroutines.flow.MutableStateFlow<State>(State.Idle)
    val state: kotlinx.coroutines.flow.StateFlow<State> = _state

    /** Start (or join) a launch; [done] gets the final state on the main thread. */
    fun start(ctx: Context, done: (State) -> Unit = {}) {
        if (_state.value == State.Starting) return
        _state.value = State.Starting
        val app = ctx.applicationContext
        com.omegabot.diag.OmegaDiagLog.init(app)
        scope.launch {
            val r = try {
                kotlinx.coroutines.withTimeout(15_000L) {
                    com.mibot.cap.phone.PhoneServices.of(app).shellManager.launchHelperViaShizukuDetailed()
                }
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                com.mibot.cap.phone.setup.BuiltinShellManager.HelperLaunchResult(false, "15 秒内没有完成，已放弃这次启动。可在 设置 → 诊断日志 导出详情", "ui_timeout")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (t: Throwable) {
                com.mibot.cap.phone.setup.BuiltinShellManager.HelperLaunchResult(false, "启动出错：${t.javaClass.simpleName} ${t.message.orEmpty()}".trim(), "exception")
            }
            if (!r.ok) com.omegabot.diag.OmegaDiagLog.log("helper-ui", "result stage=${r.stage} reason=${r.reason}")
            val st = if (r.ok) State.Ok else State.Failed(r.reason)
            _state.value = st
            done(st)
        }
    }

    fun clear() { if (_state.value != State.Starting) _state.value = State.Idle }
}

// ───────────────────────── first-run onboarding ─────────────────────────

object OmegaOnboarding {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("omega_ui", Context.MODE_PRIVATE)
    fun done(ctx: Context): Boolean = p(ctx).getBoolean("onboarded", false)
    fun markDone(ctx: Context) = p(ctx).edit().putBoolean("onboarded", true).apply()

    /** First run only, and only when something is actually missing. */
    fun shouldShow(ctx: Context): Boolean {
        if (done(ctx)) return false
        val app = ctx.applicationContext as? MinisApp ?: return false
        val hasProvider = runCatching { app.providerRepositoryOrNull?.instances?.isNotEmpty() == true }.getOrDefault(false)
        val st = PhoneControlStatus(PhoneControlStatus.a11yEnabled(ctx), runCatching { ShizukuManager.isReady() }.getOrDefault(false), false, PhoneControlStatus.agentAllowed())
        return !hasProvider || !st.ready
    }
}

private data class OnbStep(val title: String, val body: String, val done: Boolean, val actions: List<Pair<String, () -> Unit>>, val error: String? = null)

/**
 * [omegabot 1.0.1] Omega first-run setup (replaces mibot's 3 numbered cards):
 * model → Shizuku → phone helper → accessibility → agent permissions, each
 * step read live from the real system state, with a progress bar.
 */
@Composable
fun OmegaOnboardingScreen(nav: NavController) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val reduce = LocalReduceMotion.current
    val haptics = rememberOmegaHaptics()
    val scope = rememberCoroutineScope()
    val app = ctx.applicationContext as? MinisApp
    val st = rememberPhoneControlStatus()
    val shizuku by ShizukuManager.snapshot.collectAsState()
    val hasProvider by produceState(false) {
        while (true) { value = runCatching { app?.providerRepositoryOrNull?.instances?.isNotEmpty() == true }.getOrDefault(false); delay(1000) }
    }
    val helperState by OmegaHelperLauncher.state.collectAsState()
    // Any step can be opened by tapping its title (e.g. retry the helper while step 1 is still open).
    var expandedStep by remember { mutableStateOf<Int?>(null) }
    val finish = {
        OmegaOnboarding.markDone(ctx)
        haptics.confirm()
        if (!nav.popBackStack()) nav.navigate(OmegaRoutes.HOME)
    }
    val steps = listOf(
        OnbStep("连接一个模型", "Omega 需要一个模型来思考。可以直连服务商，或用本机 / VPS 上的 magpie 网关。", hasProvider,
            listOf("添加服务商" to { nav.navigate(Routes.ADD_PROVIDER) }, "连接 magpie" to { nav.navigate(OmegaRoutes.MAGPIE) })),
        OnbStep("授权 Shizuku", "Shizuku 给 Omega 系统级能力，不需要 root。用无线调试启动 Shizuku，再允许 Omega。", st.shizuku || st.helper,
            listOf((if (shizuku.state == ShizukuManager.State.NEED_PERMISSION) "授权" else "去设置 Shizuku") to {
                if (shizuku.state == ShizukuManager.State.NEED_PERMISSION) { ShizukuManager.requestPermission(); Unit } else nav.navigate(Routes.SHIZUKU)
            })),
        OnbStep("启动手机助手", "手机助手以系统 shell 身份常驻，用来建虚拟屏、在后台运行其他应用。", st.helper,
            listOf((when (helperState) {
                OmegaHelperLauncher.State.Starting -> "启动中…"
                is OmegaHelperLauncher.State.Failed -> "重试"
                else -> "一键启动"
            }) to {
                if (helperState != OmegaHelperLauncher.State.Starting) {
                    if (!st.shizuku) OmegaToast.show("先完成上一步：授权 Shizuku", OmegaToastData.Tone.WARN)
                    OmegaHelperLauncher.start(ctx) { r ->
                        if (r == OmegaHelperLauncher.State.Ok) OmegaToast.show("手机助手已启动", OmegaToastData.Tone.OK)
                    }
                }
            }) + (if (helperState is OmegaHelperLauncher.State.Failed) listOf("导出诊断日志" to {
                if (!com.omegabot.diag.OmegaDiagLog.export(ctx)) OmegaToast.show("导出失败", OmegaToastData.Tone.BAD)
            }) else emptyList()),
            error = (helperState as? OmegaHelperLauncher.State.Failed)?.reason?.let { "没能启动：$it" }),
        OnbStep("开启无障碍", "让 Omega 看懂屏幕、点击和输入。系统设置里找到 Omega，打开开关。", st.a11y,
            listOf("打开系统设置" to { PhoneControlStatus.openAccessibility(ctx) })),
        OnbStep("允许 Agent 操作", "按你的偏好默认最大权限：屏幕操作、系统命令、隐私数据都直接允许，随时可在「权限」里改。", st.agentAllowed,
            listOf("全部允许" to { PhoneControlStatus.allowAll(); OmegaToast.show("已全部允许", OmegaToastData.Tone.OK) })),
    )
    val doneCount = steps.count { it.done }
    val progress by animateFloatAsState(doneCount / steps.size.toFloat(), if (reduce) tween<Float>(0) else spring<Float>(dampingRatio = 0.8f, stiffness = 120f), label = "onb")
    val current = steps.indexOfFirst { !it.done }

    OmegaPage("开始使用", onBack = { finish() }, trailing = {
        Text("跳过", style = OmegaType.Row, color = s.ink2, modifier = Modifier.pressable { finish() }.padding(8.dp))
    }) {
        item {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp, bottom = 12.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                OmegaOrb(if (doneCount == steps.size) OrbState.SPEAKING else OrbState.IDLE, size = 88.dp, level = 0.4f)
                Spacer(Modifier.height(18.dp))
                Text(if (doneCount == steps.size) "都配好了" else "几步配好 Omega", style = OmegaType.Title, color = s.ink)
                Spacer(Modifier.height(14.dp))
                Box(Modifier.padding(horizontal = 40.dp).fillMaxWidth().height(6.dp).clip(RoundedCornerShape(3.dp)).background(s.glass)) {
                    Box(Modifier.fillMaxWidth(progress).height(6.dp).clip(RoundedCornerShape(3.dp)).background(s.accentBrush))
                }
                Spacer(Modifier.height(6.dp))
                Text("$doneCount / ${steps.size}", style = OmegaType.Caption, color = s.ink2)
            }
        }
        items(steps.size) { i ->
            val step = steps[i]
            val open = i == (expandedStep ?: current)
            GlassCard(Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().animateContentSize()) {
                Column(Modifier.padding(16.dp)) {
                    Row(Modifier.pressable(haptic = false) { expandedStep = if (open) -1 else i }, verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.size(26.dp).clip(CircleShape).background(if (step.done) s.ok.copy(alpha = 0.2f) else if (open) s.accent.copy(alpha = 0.2f) else s.glass),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (step.done) Icon(Icons.Outlined.Check, "已完成", tint = s.ok, modifier = Modifier.size(16.dp))
                            else Box(Modifier.size(8.dp).clip(CircleShape).background(if (open) s.accent else s.ink2))
                        }
                        Spacer(Modifier.width(12.dp))
                        Text(step.title, style = OmegaType.Row, color = if (step.done) s.ink2 else s.ink, modifier = Modifier.weight(1f))
                        if (step.done) Text("已完成", style = OmegaType.Caption, color = s.ok)
                    }
                    AnimatedVisibility(open, enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically()) {
                        Column(Modifier.padding(start = 38.dp, top = 8.dp)) {
                            Text(step.body, style = OmegaType.Body, color = s.ink2)
                            step.error?.let {
                                Spacer(Modifier.height(8.dp))
                                Text(it, style = OmegaType.Body, color = s.bad)
                            }
                            Spacer(Modifier.height(12.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                step.actions.forEachIndexed { ai, (label, run) ->
                                    Text(label, style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = if (ai == 0) s.onAccent else s.ink,
                                        modifier = Modifier.clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).background(if (ai == 0) s.accentBrush else androidx.compose.ui.graphics.SolidColor(s.glass))
                                            .pressable { run() }.padding(horizontal = 14.dp, vertical = 9.dp))
                                }
                            }
                        }
                    }
                }
            }
        }
        item {
            Box(Modifier.padding(horizontal = 16.dp, vertical = 20.dp)) {
                GradientButton(if (doneCount == steps.size) "进入 Omega" else "先用着，稍后再配", Modifier.fillMaxWidth()) { finish() }
            }
        }
    }
}

// ───────────────────────── settings (Omega styled) ─────────────────────────

/**
 * [omegabot 1.0.1] Replaces mibot's 4-column icon grid: big title is the page
 * header, then grouped borderless rows. Every real entry of the old page is here.
 */
@Composable
fun OmegaSettingsScreen(a: MibotSettingsActions, onBack: () -> Unit, onControl: () -> Unit, onMagpie: () -> Unit, onRoute: (String) -> Unit = {}) {
    val ctx = LocalContext.current
    val app = ctx.applicationContext as? MinisApp
    val providers = remember { runCatching { app?.providerRepositoryOrNull?.instances?.size ?: 0 }.getOrDefault(0) }
    val autonomy by com.omegabot.core.OmegaControl.autonomyFlow.collectAsState()
    val modules = remember { runCatching { com.openminis.app.mibot.module.ModuleRegistry.all().filter { it.showInGrid } }.getOrDefault(emptyList()) }
    // [omegabot 1.0.8] Same 6 groups as 我的 (SETTINGS_IA.md §3). Duplicates merged: 权限 / 权限与自动化 / 自治等级 /
    // 应用接入 → one 权限与自动化 hub; 后台操控与虚拟屏 → 设备 tab only; 终端 / 文件 live inside 沙箱; 外观 = one Omega page.
    val groups: List<Pair<String, List<OmegaRowSpec>>> = listOf(
        "Omega" to listOf(
            OmegaRowSpec("人格", onClick = a.soul),
            OmegaRowSpec("记忆", onClick = a.memory),
        ),
        "模型" to listOf(
            OmegaRowSpec("服务商", "API Key、一键登录、免费可用", trailing = "$providers 个", onClick = a.providers),
            OmegaRowSpec("magpie 网关", "本机或 VPS 模型网关", onClick = onMagpie),
            OmegaRowSpec("AI 网关", "账号池、故障切换、健康检查", onClick = a.gateway),
            OmegaRowSpec("模型组", "别名、回退与负载均衡", onClick = a.modelGroups),
        ),
        "账号" to listOf(
            OmegaRowSpec("账号台账", "AI 服务、登录与密钥", onClick = a.vault),
            OmegaRowSpec("邮箱", "临时邮箱、验证码与 AI 邮箱", onClick = a.mail),
        ),
        "能力" to (listOf(
            OmegaRowSpec("技能", onClick = a.skills),
            OmegaRowSpec("插件市场", "已装插件与 DSH 插件广场", onClick = a.plugins),
            OmegaRowSpec("工具服务器（MCP）", onClick = a.mcp),
            OmegaRowSpec("工具开关", "浏览器、提问卡片等", onClick = a.tools),
            OmegaRowSpec("伙伴与子代理", onClick = a.bots),
            OmegaRowSpec("定时任务", onClick = a.scheduled),
        ) + modules.map { m -> OmegaRowSpec(m.name, onClick = { a.module(m.id) }) }),
        "手机与电脑" to listOf(
            OmegaRowSpec("权限与自动化", "自治等级 · 系统授权 · 工具权限 · 应用接入", trailing = listOf("手动", "半自动", "全自动")[autonomy.coerceIn(0, 2)], onClick = { onRoute(OmegaRoutes.PERMS_HUB) }),
            OmegaRowSpec("权限", "手机控制、隐私数据（工具级 允许/询问/禁止）", onClick = a.permissions),
            OmegaRowSpec("后台运行", "电池优化与自启动", onClick = a.background),
            OmegaRowSpec("连接电脑", "USB、Wi-Fi / Tailscale、MCP", onClick = { onRoute(OmegaRoutes.PC_LINK) }),
            OmegaRowSpec("网络", "路由、Tailscale、代理", onClick = a.network),
        ),
        "系统" to listOf(
            OmegaRowSpec("功能自检", "每项能力 通过 / 失败 / 未配置，一键修复", onClick = { onRoute(OmegaRoutes.SELF_CHECK) }),
            OmegaRowSpec("沙箱 · 终端 · 文件", "Linux 环境、终端、文件、重置", onClick = a.sandbox),
            OmegaRowSpec("外观", "皮肤、字体、导航栏、背景", onClick = { onRoute(OmegaRoutes.APPEARANCE) }),
            OmegaRowSpec("存储与备份", onClick = a.backup),
        ),
        "诊断与关于" to listOf(
            OmegaRowSpec("诊断", "日志、测试与上报", onClick = a.diagnostics),
            OmegaRowSpec("诊断日志", "一键导出 zip：崩溃、日志、logcat 与沙箱体检", onClick = {
                if (com.omegabot.diag.OmegaDiagLog.export(ctx)) OmegaToast.show("正在打包诊断日志…") else OmegaToast.show("导出失败", OmegaToastData.Tone.BAD)
            }),
            OmegaRowSpec("反馈问题", onClick = a.reportBug),
            OmegaRowSpec("关于 Omega", "版本、更新与开源许可", onClick = a.about),
        ),
    )
    OmegaPage("设置", onBack) {
        groups.forEach { (g, rows) ->
            item(key = "h$g") { SectionLabel(g, Modifier.padding(horizontal = 20.dp)) }
            item(key = "g$g") { OmegaRowGroup(rows) }
        }
    }
}

// ───────────────────────── app access ─────────────────────────

/**
 * [omegabot 1.0.1] 应用接入, real: which installed apps the agent may operate
 * (file-backed [com.mibot.settings.AppAccessStore]; no record = allowed).
 */
@Composable
fun OmegaAppAccessScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val store = remember { runCatching { (ctx.applicationContext as? com.mibot.MikaHost)?.appAccess }.getOrNull() }
    val apps by produceState<List<LaunchableApp>?>(null) { value = withContext(Dispatchers.IO) { loadLaunchableApps(ctx) } }
    if (store == null) {
        OmegaPage("应用接入", onBack) {
            item { OmegaEmptyState("应用接入不可用", "这台设备上没有加载应用权限存储。", null) }
        }
        return
    }
    val state by store.state.collectAsState()
    OmegaPage("应用接入", onBack) {
        item {
            Text("关掉的应用，Agent 不会打开、读取或操作。默认全部允许。", style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(horizontal = 24.dp, vertical = 6.dp))
        }
        if (!state.available) {
            item {
                OmegaEmptyState("权限记录损坏", "应用权限文件读不出来。重置后全部恢复为允许。", "重置", onAction = { store.reset() })
            }
            return@OmegaPage
        }
        if (state.blocked.isNotEmpty()) {
            item {
                Text("全部允许（${state.blocked.size} 个已关闭）", style = OmegaType.Row, color = s.accent,
                    modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp).pressable { store.allowAll(); OmegaToast.show("已全部允许", OmegaToastData.Tone.OK) })
            }
        }
        val list = apps
        if (list == null) {
            items(8) { SkeletonRow() }
        } else {
            items(list, key = { it.pkg }) { a ->
                val allowed = a.pkg !in state.blocked
                Row(Modifier.fillMaxWidth().padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    AppIcon(a.pkg, 36)
                    Spacer(Modifier.width(14.dp))
                    Text(a.label, style = OmegaType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
                    Switch(
                        allowed,
                        { on -> runCatching { store.setBlocked(a.pkg, !on) } },
                        colors = SwitchDefaults.colors(checkedTrackColor = s.accent, checkedThumbColor = s.onAccent, uncheckedTrackColor = Color.Transparent),
                    )
                }
            }
        }
    }
}
