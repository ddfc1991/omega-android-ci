package com.omegabot.core

import android.Manifest
import android.app.AlarmManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import com.openminis.app.MinisApp
import com.openminis.app.accessibility.MinisAccessibilityService
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.data.model.ProviderType
import com.openminis.app.offload.ShizukuManager
import com.openminis.app.tools.ToolExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [omegabot 1.0.8] 功能自检 — one probe per capability, shared by the Settings screen
 * ([com.omegabot.ui.OmegaSelfCheckScreen]) and the agent tool `self_check`.
 *
 * Each row is 通过 / 失败 / 未配置 (+ 提示 for informational rows) with a fix: a route inside
 * Omega (去设置), a system settings intent, or an in-app action (一键修复: Shizuku grant,
 * sandbox repair, start a plugin host…). [report] renders a plain-text report the user can
 * export / share.
 */
object OmegaSelfCheck {
    enum class Status(val zh: String) { PASS("通过"), FAIL("失败"), UNSET("未配置"), INFO("提示") }

    /** route = Omega nav route; intent = system settings action; action = one of [ACTIONS]. */
    data class Fix(val label: String, val route: String? = null, val intent: String? = null, val action: String? = null)

    data class Item(
        val id: String,
        val group: String,
        val title: String,
        val status: Status,
        val detail: String,
        val fix: Fix? = null,
        val ms: Long = 0,
    )

    /**
     * [omegabot 1.0.12] [mode] is "full" or "quick". Quick is a strict subset of full: the same item ids with the
     * same title, status and wording; full only ADDS the probing items (network reach, sandbox commands, virtual
     * display creation, browser bridge test, cookie export test). Item order is fixed.
     */
    data class Report(val items: List<Item>, val at: Long, val mode: String = "full") {
        val pass get() = items.count { it.status == Status.PASS }
        val fail get() = items.count { it.status == Status.FAIL }
        val unset get() = items.count { it.status == Status.UNSET }
    }

    const val TOOL = "self_check"
    const val ACT_SHIZUKU_GRANT = "shizuku_grant"
    const val ACT_SANDBOX_REPAIR = "sandbox_repair"
    const val ACT_PLUGINS_START = "plugins_start"
    const val ACT_IMAGE_TEST = "image_test"
    const val ACT_BATTERY = "battery"
    const val ACT_INSTALL_PIP = "install_pip"
    const val ACT_INSTALL_GO = "install_go"
    const val ACT_INSTALL_TZDATA = "install_tzdata"
    const val ACT_BROWSER_TEST = "browser_test"
    const val ACT_START_HELPER = "start_helper"

    private val _last = MutableStateFlow<Report?>(null)
    val last: StateFlow<Report?> = _last.asStateFlow()
    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    // ------------------------------------------------------------------ run

    suspend fun run(ctx: Context, deep: Boolean = true): Report = withContext(Dispatchers.IO) {
        val app = ctx.applicationContext
        _running.value = true
        try {
            val items = coroutineScope {
                listOf(
                    async { timed { models(app, deep) } },
                    async { timed { listOf(imageModel(app)) } },
                    async { timed { permissions(app) } },
                    async { timed { virtualDisplay(app, deep) } },
                    async { timed { sandbox(app, deep) } },
                    async { timed { sandboxTools(app, deep) } },
                    async { timed { browser(app, deep) } },
                    async { timed { mcp(app, deep) } },
                    async { timed { plugins(app, deep) } },
                    async { timed { listOf(vault(app)) } },
                    async { timed { scheduling(app) } },
                    async { timed { listOf(pcLink(app)) } },
                    async { timed { listOf(storage(app)) } },
                    async { timed { listOf(refusals(app)) } },
                ).awaitAll().flatten()
            }
            Report(items, System.currentTimeMillis(), if (deep) "full" else "quick").also { _last.value = it; runCatching { save(app, it) } }
        } finally {
            _running.value = false
        }
    }

    private inline fun timed(block: () -> List<Item>): List<Item> {
        val t0 = System.currentTimeMillis()
        val r = runCatching(block).getOrElse { listOf(Item("error", "内部", "自检出错", Status.FAIL, "${it.javaClass.simpleName}: ${it.message}")) }
        val dt = System.currentTimeMillis() - t0
        return r.map { if (it.ms == 0L) it.copy(ms = dt) else it }
    }

    private fun mapp(ctx: Context) = ctx.applicationContext as? MinisApp

    // ------------------------------------------------------------------ models

    private fun defaultBase(t: ProviderType): String? = when (t) {
        ProviderType.anthropic -> "https://api.anthropic.com"
        ProviderType.gemini -> "https://generativelanguage.googleapis.com"
        ProviderType.openAI -> "https://api.openai.com"
        ProviderType.openRouter -> "https://openrouter.ai/api"
        ProviderType.xAI -> "https://api.x.ai"
        ProviderType.kimiCode -> "https://api.kimi.com/coding"
        ProviderType.githubCopilot -> "https://api.githubcopilot.com"
        else -> null
    }

    /** Any HTTP answer (even 401/404) = the host is reachable; only a connection error fails. */
    fun reach(url: String, timeoutMs: Int = 6_000): Pair<Boolean, String> = runCatching {
        val c = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = timeoutMs; readTimeout = timeoutMs; requestMethod = "GET"; instanceFollowRedirects = false
            setRequestProperty("User-Agent", "OmegaBot-SelfCheck")
        }
        try { val code = c.responseCode; true to "HTTP $code" } finally { c.disconnect() }
    }.getOrElse { false to "${it.javaClass.simpleName}: ${it.message ?: ""}".take(140) }

    private fun models(ctx: Context, deep: Boolean): List<Item> {
        val repo = mapp(ctx)?.providerRepositoryOrNull
            ?: return listOf(Item("models", "模型", "模型服务商", Status.FAIL, "应用仍在初始化（安全模式？）", Fix("去设置", route = ROUTE_PROVIDERS)))
        val list = runCatching { repo.instances.filter { it.isEnabled } }.getOrDefault(emptyList())
        if (list.isEmpty()) return listOf(Item("models", "模型", "模型服务商", Status.UNSET, "还没有添加任何服务商", Fix("去添加", route = ROUTE_PROVIDERS)))
        // [omegabot 1.0.12] The summary row is identical in both modes; full adds one reachability row per provider.
        val summary = Item("models", "模型", "模型服务商", Status.PASS, "已启用 ${list.size} 个：${list.joinToString { it.label }.take(80)}", Fix("管理", route = ROUTE_PROVIDERS))
        if (!deep) return listOf(summary)
        return listOf(summary) + list.take(6).map { inst ->
            val base = inst.customBaseURL?.takeIf { it.isNotBlank() } ?: defaultBase(inst.providerType)
            if (base == null) Item("model:${inst.id}", "模型", inst.label, Status.INFO, "${inst.providerType.displayName}：无法确定地址，跳过连通性测试", Fix("查看", route = ROUTE_PROVIDERS))
            else {
                val (ok, why) = reach(base)
                Item("model:${inst.id}", "模型", inst.label, if (ok) Status.PASS else Status.FAIL,
                    (if (ok) "可连接（$why）" else "连不上：$why") + " · " + base.take(60), Fix(if (ok) "管理" else "去设置", route = ROUTE_PROVIDERS))
            }
        }
    }

    private fun imageModel(ctx: Context): Item {
        val repo = mapp(ctx)?.providerRepositoryOrNull ?: return Item("image", "模型", "生图模型", Status.FAIL, "应用仍在初始化")
        val list = runCatching { repo.imageGenerationEntries(com.openminis.app.tools.ImageGenerateTool.preferredEntryId(ctx)) }.getOrDefault(emptyList())
        return if (list.isEmpty()) Item("image", "模型", "生图模型", Status.UNSET, "没有可用的生图模型（如 agnes-image-2.1-flash、gpt-image-1）", Fix("去添加", route = ROUTE_PROVIDERS))
        else Item("image", "模型", "生图模型", Status.PASS, "可用：${list.take(3).joinToString { it.model.id }}（点「测试」生成一张小图）", Fix("测试生图", action = ACT_IMAGE_TEST))
    }

    /** Real generation call with the user's own image model (costs one image). */
    suspend fun imageTest(ctx: Context): Pair<Boolean, String> = withContext(Dispatchers.IO) {
        val repo = mapp(ctx)?.providerRepositoryOrNull ?: return@withContext false to "应用仍在初始化"
        val args = JSONObject().put("tool_title", "自检生图").put("prompt", "a small orange cat icon, flat style, white background").put("size", "1K")
        val r = withTimeoutOrNull(120_000) { com.openminis.app.tools.ImageGenerateTool.execute(ctx, repo, null, args.toString()) }
            ?: return@withContext false to "超时（120 秒）"
        r.success to r.output.lineSequence().first().take(200)
    }

    // ------------------------------------------------------------------ permissions

    private fun permissions(ctx: Context): List<Item> {
        val out = mutableListOf<Item>()
        val a11y = MinisAccessibilityService.getInstance() != null
        val a11yListed = runCatching { Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty().contains(ctx.packageName) }.getOrDefault(false)
        out += Item("a11y", "权限", "无障碍服务", if (a11y) Status.PASS else Status.FAIL,
            when {
                a11y -> "运行中：Agent 可以读屏、点击、输入（phone_app 工具）"
                a11yListed -> "已在系统里打开但没有连上：关掉再打开一次，或重启手机"
                else -> "未开启：Agent 读不到屏幕、点不了。侧载安装的包需要先「允许受限设置」"
            },
            Fix(if (ShizukuManager.isReady()) "一键开启" else "开启引导", route = com.omegabot.ui.OmegaRoutes.A11Y_GUIDE))
        val nls = runCatching { NotificationManagerCompat.getEnabledListenerPackages(ctx).contains(ctx.packageName) }.getOrDefault(false)
        out += Item("notif_listener", "权限", "通知读取", if (nls) Status.PASS else Status.UNSET, if (nls) "已授权" else "未授权：Agent 不能读状态栏通知",
            Fix("去设置", intent = "android.settings.ACTION_NOTIFICATION_LISTENER_SETTINGS"))
        val post = Build.VERSION.SDK_INT < 33 || ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        out += Item("post_notif", "权限", "发送通知", if (post) Status.PASS else Status.FAIL, if (post) "已允许" else "未允许：确认请求和后台结果收不到", Fix("去设置", intent = Settings.ACTION_APP_NOTIFICATION_SETTINGS))
        val overlay = Settings.canDrawOverlays(ctx)
        out += Item("overlay", "权限", "悬浮窗", if (overlay) Status.PASS else Status.UNSET, if (overlay) "已允许" else "未允许：后台操控时看不到进度胶囊",
            Fix("去设置", intent = Settings.ACTION_MANAGE_OVERLAY_PERMISSION))
        val battery = runCatching { ctx.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(ctx.packageName) }.getOrDefault(false)
        out += Item("battery", "权限", "电池优化豁免", if (battery) Status.PASS else Status.UNSET, if (battery) "已豁免" else "未豁免：长任务和定时任务可能被系统暂停",
            Fix("一键修复", action = ACT_BATTERY))
        out += Item("projection", "权限", "屏幕录制（MediaProjection）", Status.INFO,
            if (Build.VERSION.SDK_INT >= 30) "Omega 不需要：截图走无障碍（Android 11+）或虚拟屏自身画面" else "Android 10 及以下截图需要 Shizuku（screencap）")
        val shizuku = runCatching { ShizukuManager.snapshot.value.state.name }.getOrDefault("?")
        val ready = runCatching { ShizukuManager.isReady() }.getOrDefault(false)
        out += Item("shizuku", "权限", "Shizuku", if (ready) Status.PASS else Status.UNSET,
            if (ready) "已就绪：可一键开启无障碍" + (if (OmegaVdState.state(ctx).helper) "；内置助手已连接，可在虚拟屏运行其他应用" else "；内置助手未启动（见「虚拟屏」一项）") else "状态 $shizuku：不是必需，但有它才能一键授权和用虚拟屏",
            if (ready) Fix("一键授权全部", action = ACT_SHIZUKU_GRANT) else Fix("去设置", route = com.omegabot.ui.OmegaRoutes.ONBOARDING))
        return out
    }

    // ------------------------------------------------------------------ virtual display

    /**
     * [omegabot 1.0.12] "vd" = what kind of virtual display Omega can use (same wording in both modes); full adds
     * "vd_create", a real create + close. Without Shizuku / the helper only an app-private display
     * (OWN_CONTENT_ONLY) is possible: it can show Omega's own content (the browser's GPU capture) but not other apps.
     */
    private fun virtualDisplay(ctx: Context, deep: Boolean): List<Item> {
        val mgr = mapp(ctx)?.vdManager ?: return listOf(Item("vd", "手机", "虚拟屏", Status.FAIL, "应用未初始化"))
        // [omegabot 1.0.12] One state for 虚拟屏 / Shizuku / phone_app (OmegaVdState): Shizuku ready + helper not
        // running is reported as such, with a one-tap start, instead of "ready" here and "only in-process" there.
        val st = OmegaVdState.state(ctx)
        val kind = when {
            st.helper -> Item("vd", "手机", "虚拟屏", Status.PASS, st.line, Fix("查看", route = ROUTE_DEVICES))
            st.shizuku -> Item("vd", "手机", "虚拟屏", Status.FAIL, st.line, Fix("启动助手", action = ACT_START_HELPER))
            else -> Item("vd", "手机", "虚拟屏", Status.UNSET, st.line, Fix("去设置", route = com.omegabot.ui.OmegaRoutes.ONBOARDING))
        }
        if (!deep) return listOf(kind)
        val existing = mgr.screens.value.size
        if (!mgr.canCreate()) return listOf(kind, Item("vd_create", "手机", "虚拟屏 · 创建测试", Status.INFO, "已有 $existing 块（已达上限），跳过创建测试", Fix("查看", route = ROUTE_DEVICES)))
        val r = runCatching { val sc = mgr.create("自检"); val d = "${sc.width}×${sc.height} · ${sc.backend}"; mgr.close(sc.displayId); d }
        return listOf(kind, r.fold(
            { d -> Item("vd_create", "手机", "虚拟屏 · 创建测试", Status.PASS, "创建并关闭成功（$d）", Fix("查看", route = ROUTE_DEVICES)) },
            { Item("vd_create", "手机", "虚拟屏 · 创建测试", Status.FAIL, "创建失败：${it.javaClass.simpleName}: ${it.message}".take(160), Fix("查看", route = ROUTE_DEVICES)) },
        ))
    }

    // ------------------------------------------------------------------ sandbox / terminal

    private suspend fun sandbox(ctx: Context, deep: Boolean): List<Item> {
        val lib = File(ctx.applicationInfo.nativeLibraryDir, "libproot.so")
        // [omegabot 1.0.12] Payload row in both modes (own id); full adds the doctor run ("sandbox", "terminal").
        val payload = Item("sandbox_payload", "运行环境", "沙箱组件", if (lib.exists()) Status.PASS else Status.FAIL, if (lib.exists()) "libproot.so 已安装" else "缺少 libproot.so")
        if (!deep) return listOf(payload)
        val rep = withTimeoutOrNull(45_000) { SandboxDoctor.check(ctx) }
        val sb = if (rep == null) Item("sandbox", "运行环境", "沙箱（PRoot）", Status.FAIL, "45 秒没有完成检查", Fix("修复沙箱", action = ACT_SANDBOX_REPAIR))
        else Item("sandbox", "运行环境", "沙箱（PRoot）", if (rep.healthy) Status.PASS else Status.FAIL,
            if (rep.healthy) rep.steps.joinToString(" · ") { it.label + (if (it.detail.isNotBlank()) "(${it.detail})" else "") }.take(160) else rep.summary,
            if (rep.healthy) Fix("打开", route = com.openminis.app.mibot.sandbox.SandboxRoutes.SANDBOX) else Fix("修复沙箱", action = ACT_SANDBOX_REPAIR))
        val term = Item("terminal", "运行环境", "终端", if (rep?.healthy == true) Status.PASS else Status.FAIL,
            if (rep?.healthy == true) "沙箱可用，终端可以打开" else "依赖沙箱：先修复沙箱", Fix("打开终端", route = com.openminis.app.ui.navigation.Routes.terminal()))
        return listOf(payload, sb, term)
    }

    // ------------------------------------------------------------------ [1.0.12] sandbox tools / browser bridge

    private suspend fun sandboxTools(ctx: Context, deep: Boolean): List<Item> {
        val out = mutableListOf<Item>()
        val manifest = OmegaWrappers.manifest(ctx)
        val n = manifest?.let { runCatching { JSONObject(it).optJSONArray("wrappers")?.length() ?: 0 }.getOrDefault(0) } ?: 0
        out += Item("wrappers", "运行环境", "命令行包装", if (n > 0) Status.PASS else Status.UNSET,
            if (n > 0) "$n 个（清单 /etc/omega/wrappers.json；非 0 退出码表示失败）" else "还没生成（沙箱启动后生成）")
        val proxyOn = OmegaBrowserPrefs.sandboxProxy(ctx)
        out += Item("sandbox_proxy", "运行环境", "沙箱代理", Status.INFO,
            if (proxyOn) "开：沙箱继承 Android 系统代理（http_proxy 来自 ConnectivityManager）" else "关：沙箱直连，不用系统代理")
        if (!deep) return out
        val p = withTimeoutOrNull(60_000) { OmegaSandboxTools.probe(ctx) }
        if (p == null) {
            out += Item("sandbox_env", "运行环境", "沙箱环境", Status.FAIL, "沙箱没有启动，无法检查时区 / pip / Go", Fix("修复沙箱", action = ACT_SANDBOX_REPAIR))
            return out
        }
        val zone = OmegaSandboxTools.zone()
        val tzOk = p["TZ"] == zone && p["ETC_TZ"] == zone && p["LOCALTIME"] == "yes"
        out += Item("sandbox_tz", "运行环境", "沙箱时区", if (tzOk) Status.PASS else Status.FAIL,
            "TZ=${p["TZ"]} · /etc/timezone=${p["ETC_TZ"]?.ifBlank { "无" }} · /etc/localtime ${if (p["LOCALTIME"] == "yes") "有" else "无"} · ${p["DATE"]}",
            if (tzOk) null else Fix("安装 tzdata", action = ACT_INSTALL_TZDATA))
        val pipOk = p["PIP"]?.startsWith("pip") == true
        out += Item("sandbox_pip", "运行环境", "pip3", if (pipOk) Status.PASS else Status.UNSET,
            if (pipOk) "${p["PIP"]}（${p["PY"]}）" else "未安装（${p["PY"]?.ifBlank { "无 python3" }}）；第一次运行 pip3 时自动安装，或点「安装」",
            if (pipOk) null else Fix("安装", action = ACT_INSTALL_PIP))
        val goOk = p["GO"]?.startsWith("go version") == true
        out += Item("sandbox_go", "运行环境", "Go", if (goOk) Status.PASS else Status.INFO,
            (if (goOk) p["GO"].orEmpty() else "未安装：第一次运行 go 时自动安装，或点「安装」") + " · GOPATH=${p["GOPATH"]} · PATH 含 /root/go/bin：${if (p["PATHGO"] == "yes") "是" else "否"}",
            if (goOk) null else Fix("安装", action = ACT_INSTALL_GO))
        return out
    }

    private suspend fun browser(ctx: Context, deep: Boolean): List<Item> {
        val engine = OmegaBrowserPrefs.engine(ctx)
        val out = mutableListOf(
            Item("browser_engine", "能力", "浏览器引擎", Status.PASS,
                (if (engine == OmegaBrowserPrefs.ENGINE_MIKA) "Mika CDP（实验）" else "内置 WebView（全部 22 个动作）") +
                    " · 开发者模式 ${if (OmegaBrowserPrefs.devMode(ctx)) "开" else "关"} · 导出 Cookie ${if (OmegaBrowserPrefs.cookieExport(ctx)) "开" else "关"}"),
        )
        if (!deep) return out
        val r = withTimeoutOrNull(240_000) { OmegaBrowserSelfTest.run(ctx, engine) }
        if (r == null) {
            out += Item("browser_bridge", "能力", "浏览器桥 · 动作自检", Status.FAIL, "240 秒内没有完成", Fix("重新测试", action = ACT_BROWSER_TEST))
            return out
        }
        val cookieSteps = r.steps.filter { it.name.startsWith("cookie_export") || it.name == "get_cookies" }
        val bridgeSteps = r.steps - cookieSteps.toSet()
        val bad = bridgeSteps.filter { !it.ok && it.required }
        val optionalBad = bridgeSteps.filter { !it.ok && !it.required }
        out += Item("browser_bridge", "能力", "浏览器桥 · 动作自检", if (bad.isEmpty()) Status.PASS else Status.FAIL,
            "本地测试页 ${bridgeSteps.count { it.ok }}/${bridgeSteps.size} 项通过" +
                (if (bad.isNotEmpty()) "；失败：" + bad.joinToString("、") { it.name } else "") +
                (if (optionalBad.isNotEmpty()) "；可选未通过：" + optionalBad.joinToString("、") { it.name } else ""),
            Fix("重新测试", action = ACT_BROWSER_TEST))
        val cBad = cookieSteps.filter { !it.ok && it.required }
        out += Item("cookie_offload", "能力", "Cookie 导出到沙箱", if (cBad.isEmpty()) Status.PASS else Status.FAIL,
            if (cBad.isEmpty()) "读取与导出实测通过（cookies.txt + COOKIE_HEADER）；导出开关：${if (OmegaBrowserPrefs.cookieExport(ctx)) "开" else "关（可选，默认关）"}"
            else "失败：" + cBad.joinToString("；") { "${it.name}: ${it.detail}" }.take(160))
        return out
    }

    // ------------------------------------------------------------------ MCP / plugins

    private fun mcp(ctx: Context, deep: Boolean): List<Item> {
        val repo = runCatching { mapp(ctx)?.mcpRepository }.getOrNull() ?: return listOf(Item("mcp", "能力", "MCP 服务器", Status.FAIL, "应用未初始化"))
        val servers = runCatching { repo.servers.value.filter { it.enabled } }.getOrDefault(emptyList())
        if (servers.isEmpty()) return listOf(Item("mcp", "能力", "MCP 服务器", Status.UNSET, "没有配置（可选）", Fix("去添加", route = com.openminis.app.ui.navigation.Routes.MCP)))
        val http = servers.filter { !it.url.isNullOrBlank() }
        // [omegabot 1.0.12] Summary identical in both modes; full adds the reachability row.
        val summary = Item("mcp", "能力", "MCP 服务器", Status.PASS, "${servers.size} 个已启用（HTTP ${http.size} 个，stdio ${servers.size - http.size} 个在沙箱里启动）",
            Fix("管理", route = com.openminis.app.ui.navigation.Routes.MCP))
        if (!deep || http.isEmpty()) return listOf(summary)
        val bad = http.take(5).mapNotNull { s -> reach(s.url!!).let { (ok, why) -> if (ok) null else "${s.id}：$why" } }
        return listOf(summary, Item("mcp_reach", "能力", "MCP 服务器 · 连通性", if (bad.isEmpty()) Status.PASS else Status.FAIL,
            if (bad.isEmpty()) "HTTP ${http.size.coerceAtMost(5)} 个都可连接" else "连不上：" + bad.joinToString("；").take(160),
            Fix("管理", route = com.openminis.app.ui.navigation.Routes.MCP)))
    }

    private fun plugins(ctx: Context, deep: Boolean): List<Item> {
        val out = mutableListOf<Item>()
        if (deep) {
            val (ok, why) = reach("https://api.skillhub.cn/api/v1/plugins?page=1&page_size=1&scope=verified")
            out += Item("market", "能力", "插件市场", if (ok && why.startsWith("HTTP 2")) Status.PASS else Status.FAIL,
                if (ok) "SkillHub 可连接（$why）" else "连不上 SkillHub：$why", Fix("打开市场", route = com.openminis.app.mibot.plugins.PluginRoutes.MARKET))
        }
        val installed = runCatching { com.openminis.app.mibot.plugins.PluginStore.flow(ctx).value.values.toList() }.getOrDefault(emptyList())
        if (installed.isEmpty()) {
            out += Item("plugins", "能力", "已装插件", Status.UNSET, "还没有安装插件（可选）", Fix("打开市场", route = com.openminis.app.mibot.plugins.PluginRoutes.MARKET))
        } else {
            val running = installed.count { com.openminis.app.mibot.plugins.DshHostManager.isRunning(it.fullName) }
            val wantRun = installed.filter { OmegaPlugins.shouldRestore(it) }
            val down = wantRun.filter { !com.openminis.app.mibot.plugins.DshHostManager.isRunning(it.fullName) }
            out += Item("plugins", "能力", "已装插件", if (down.isEmpty()) Status.PASS else Status.FAIL,
                "已装 ${installed.size} 个，运行中 $running 个" + (if (down.isNotEmpty()) "；未加载：${down.joinToString { it.fullName.substringAfter('/') }}".take(120) else ""),
                if (down.isNotEmpty()) Fix("一键启动", action = ACT_PLUGINS_START) else Fix("查看", route = com.openminis.app.mibot.plugins.PluginRoutes.MARKET))
        }
        return out
    }

    // ------------------------------------------------------------------ vault / scheduling / pc / storage

    private fun vault(ctx: Context): Item {
        val n = runCatching { com.openminis.app.mibot.vault.VaultStore.entries(ctx).value.size }.getOrElse { -1 }
        return when {
            n < 0 -> Item("vault", "账号", "账号台账 / 连接", Status.FAIL, "读取失败", Fix("打开", route = com.openminis.app.mibot.vault.VaultRoutes.LIST))
            n == 0 -> Item("vault", "账号", "账号台账 / 连接", Status.UNSET, "还没有保存账号（可选）", Fix("去添加", route = com.openminis.app.mibot.vault.VaultRoutes.LIST))
            else -> Item("vault", "账号", "账号台账 / 连接", Status.PASS, "已保存 $n 个账号（密钥加密存储，Agent 只用占位符）", Fix("打开", route = com.openminis.app.mibot.vault.VaultRoutes.LIST))
        }
    }

    private fun scheduling(ctx: Context): List<Item> {
        val am = ctx.getSystemService(AlarmManager::class.java)
        val exact = Build.VERSION.SDK_INT < 31 || runCatching { am.canScheduleExactAlarms() }.getOrDefault(false)
        return listOf(Item("alarms", "系统", "定时任务 / 精确闹钟", if (exact) Status.PASS else Status.FAIL,
            if (exact) "可以按时触发定时任务" else "精确闹钟权限被关闭：定时任务可能延迟",
            if (exact) Fix("查看定时任务", route = com.openminis.app.ui.navigation.Routes.SCHEDULED_TASKS) else Fix("去设置", intent = "android.settings.REQUEST_SCHEDULE_EXACT_ALARM")))
    }

    /** [omegabot 1.0.11] Refusal log: Tier 1 refusals are expected; untiered ones are suspected over-refusals. */
    private fun refusals(ctx: Context): Item {
        val all = OmegaRefusal.load(ctx)
        val untiered = all.count { it.category == "untiered" }
        val last = OmegaRefusal.report.value
        val tail = last?.let { if (it.note != null) "；过度拒答自检：${it.note}" else "；过度拒答自检 ${it.refused}/${it.total}" }.orEmpty()
        return Item("refusals", "系统", "拒答记录", if (untiered == 0 && (last?.refused ?: 0) == 0) Status.PASS else Status.FAIL,
            "共 ${all.size} 条，第一层 ${all.count { it.category in OmegaScope.TIER1_CATEGORIES }} 条，疑似过度拒答 $untiered 条$tail",
            Fix("查看", route = com.omegabot.ui.OmegaRoutes.REFUSALS))
    }

    private fun pcLink(ctx: Context): Item = Item("pc", "手机与电脑", "连接电脑", Status.UNSET,
        "电脑连接服务还没启用（1.0.8 只有说明页）；现在可用 Tailscale + SSH / MCP", Fix("查看方式", route = com.omegabot.ui.OmegaRoutes.PC_LINK))

    private fun storage(ctx: Context): Item {
        val st = StatFs(ctx.filesDir.absolutePath)
        val free = st.availableBytes
        val gb = free / 1_073_741_824.0
        return Item("storage", "系统", "存储空间", if (gb >= 1.0) Status.PASS else Status.FAIL,
            "可用 ${"%.1f".format(gb)} GB" + if (gb < 1.0) "：低于 1 GB，沙箱和插件可能装不下" else "",
            Fix("查看", route = com.openminis.app.ui.navigation.Routes.STORAGE))
    }

    // ------------------------------------------------------------------ fixes

    /** Runs an in-app one-tap fix; returns a line for a toast. */
    suspend fun runAction(ctx: Context, action: String): String = withContext(Dispatchers.IO) {
        val app = ctx.applicationContext
        when (action) {
            ACT_SHIZUKU_GRANT -> OmegaShizuku.grantAll(app).joinToString("；") { "${it.name}${if (it.ok) "✓" else "✗"}" }
            ACT_BATTERY -> { OmegaShizuku.requestBatteryExemption(app); "已打开电池优化设置" }
            ACT_SANDBOX_REPAIR -> { SandboxDoctor.repair(app, reinstall = false); "正在修复沙箱（在后台进行）" }
            ACT_PLUGINS_START -> "已启动 ${OmegaPlugins.restore(app, force = true)} 个插件宿主"
            ACT_IMAGE_TEST -> imageTest(app).let { (ok, why) -> (if (ok) "生图成功：" else "生图失败：") + why }
            ACT_INSTALL_PIP -> OmegaSandboxTools.install(app, "pip")
            ACT_INSTALL_GO -> OmegaSandboxTools.install(app, "go")
            ACT_INSTALL_TZDATA -> OmegaSandboxTools.install(app, "tzdata")
            ACT_START_HELPER -> OmegaVdState.ensureHelper(app)?.let { "没有启动：$it" } ?: "内置助手已连接，虚拟屏可以运行其他应用"
            ACT_BROWSER_TEST -> OmegaBrowserSelfTest.run(app, OmegaBrowserPrefs.engine(app)).summary()
            else -> "未知操作"
        }
    }

    fun systemIntent(ctx: Context, action: String): Intent {
        val i = Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        when (action) {
            Settings.ACTION_MANAGE_OVERLAY_PERMISSION, "android.settings.REQUEST_SCHEDULE_EXACT_ALARM" -> i.data = Uri.parse("package:${ctx.packageName}")
            Settings.ACTION_APP_NOTIFICATION_SETTINGS -> i.putExtra(Settings.EXTRA_APP_PACKAGE, ctx.packageName)
        }
        return i
    }

    // ------------------------------------------------------------------ report

    fun report(r: Report): String {
        val sb = StringBuilder()
        val df = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
        sb.append("OmegaBot 功能自检 · ").append(df.format(Date(r.at))).append(" · 模式 ").append(if (r.mode == "quick") "快速" else "完整").append('\n')
        sb.append("版本 ").append(com.openminis.app.BuildConfig.VERSION_NAME).append(" (").append(com.openminis.app.BuildConfig.VERSION_CODE).append(") · Android ")
            .append(Build.VERSION.RELEASE).append(" (API ").append(Build.VERSION.SDK_INT).append(") · ").append(Build.MANUFACTURER).append(' ').append(Build.MODEL).append('\n')
        sb.append("通过 ").append(r.pass).append(" · 失败 ").append(r.fail).append(" · 未配置 ").append(r.unset).append("\n\n")
        r.items.groupBy { it.group }.forEach { (g, list) ->
            sb.append("【").append(g).append("】\n")
            list.forEach { sb.append("  [").append(it.status.zh).append("] ").append(it.title).append("：").append(it.detail).append('\n') }
        }
        return sb.toString()
    }

    /** [omegabot 1.0.12] Machine-readable report (same items, same order; no timings, so two runs compare equal). */
    fun reportJson(r: Report): JSONObject {
        val df = SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssXXX", Locale.US)
        val items = org.json.JSONArray()
        r.items.forEach { i ->
            items.put(JSONObject().put("id", i.id).put("group", i.group).put("title", i.title).put("status", i.status.name.lowercase())
                .put("status_zh", i.status.zh).put("detail", i.detail).put("fix", i.fix?.label ?: JSONObject.NULL))
        }
        return JSONObject()
            .put("app", "OmegaBot").put("version", com.openminis.app.BuildConfig.VERSION_NAME).put("version_code", com.openminis.app.BuildConfig.VERSION_CODE)
            .put("android", "${Build.VERSION.RELEASE} (API ${Build.VERSION.SDK_INT})").put("device", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("mode", r.mode).put("at", df.format(Date(r.at)))
            .put("summary", JSONObject().put("pass", r.pass).put("fail", r.fail).put("unset", r.unset).put("info", r.items.count { it.status == Status.INFO }).put("total", r.items.size))
            .put("items", items)
    }

    private fun save(ctx: Context, r: Report): File {
        val dir = ctx.getExternalFilesDir(null) ?: ctx.filesDir
        val f = File(dir, "omega-selfcheck.txt")
        f.writeText(report(r))
        File(dir, "omega-selfcheck.json").writeText(reportJson(r).toString(2))
        return f
    }

    fun shareJsonIntent(ctx: Context, r: Report): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("application/json")
                .putExtra(Intent.EXTRA_SUBJECT, "OmegaBot 功能自检 (JSON)")
                .putExtra(Intent.EXTRA_TEXT, reportJson(r).toString(2)),
            "导出自检报告（JSON）",
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    fun shareIntent(ctx: Context, r: Report): Intent =
        Intent.createChooser(
            Intent(Intent.ACTION_SEND).setType("text/plain")
                .putExtra(Intent.EXTRA_SUBJECT, "OmegaBot 功能自检")
                .putExtra(Intent.EXTRA_TEXT, report(r)),
            "导出自检报告",
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)

    // ------------------------------------------------------------------ agent tool

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = TOOL,
        description = "Run Omega's 功能自检 (self-test): probes model providers, image model, accessibility / notification / overlay / battery permissions, " +
            "Shizuku, virtual display, sandbox + terminal, MCP servers, plugin market + installed plugins, account vault, scheduled-task alarms, PC link and storage. " +
            "Returns each item as 通过/失败/未配置 with what to do. Use it when the user asks what works, why something fails, or before a phone-control task that keeps failing. " +
            "Point the user at [功能自检](minis://settings/selfcheck) for one-tap fixes.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary shown to the user (e.g. '检查 Omega 各项功能')."),
            "quick" to AgentToolParam("boolean", "true = skip network, sandbox and browser probes (a few ms instead of up to a few minutes). Quick output is a strict subset of the full one: same item ids and wording."),
            "format" to AgentToolParam("string", "text (default) or json (machine-readable: version, mode, timestamp, items with id/status/detail).", enumValues = listOf("text", "json")),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "quick", "format"),
    )

    suspend fun execute(ctx: Context, argsJson: String): ToolExecutionResult {
        val args = runCatching { JSONObject(argsJson) }.getOrElse { JSONObject() }
        val title = args.optString("tool_title", "功能自检").ifBlank { "功能自检" }
        val r = run(ctx, deep = !args.optBoolean("quick", false))
        if (args.optString("format") == "json") return ToolExecutionResult(reportJson(r).toString(2), true, toolTitle = title)
        return ToolExecutionResult(report(r) + "\nOne-tap fixes: [功能自检](minis://settings/selfcheck)", true, toolTitle = title)
    }

    private const val ROUTE_PROVIDERS = com.openminis.app.ui.navigation.Routes.PROVIDER_LIST
    /** Pseudo-route: the screen switches the shell to the 设备 tab. */
    const val ROUTE_DEVICES = "omega_devices_tab"
}
