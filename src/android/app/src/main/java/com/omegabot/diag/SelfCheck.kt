package com.omegabot.diag

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import android.provider.Settings
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.app.NotificationManagerCompat
import com.omegabot.ui.icons.Lx
import com.openminis.app.BuildConfig
import com.openminis.app.MinisApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * [omega 1.0.5] 一键自检 (我 → 关于 → 一键自检).
 *
 * Every item is a real check run on the phone; nothing is assumed to pass. Each [SelfCheck]
 * returns ✅ [Status.OK], ❌ [Status.FAIL] (with a concrete Chinese reason and, where Omega can
 * help, a 修复 / 去设置 action) or ⚠️ [Status.UNKNOWN] (the check could not decide, or does not
 * apply on this device). To add a check, implement [SelfCheck] and append it to [SelfChecks.all].
 */
enum class CheckStatus { OK, FAIL, UNKNOWN }

/** A button under a result: either an in-app route or something to launch. */
data class CheckAction(val label: String, val route: String? = null, val launch: ((Context) -> Unit)? = null)

data class CheckResult(
    val status: CheckStatus,
    /** One line shown under the title. */
    val summary: String,
    /** Extra lines (per plugin, per provider, …); also written to the report. */
    val details: List<String> = emptyList(),
    val actions: List<CheckAction> = emptyList(),
    val ms: Long = 0,
)

interface SelfCheck {
    val id: String
    val title: String
    val icon: ImageVector
    /** Upper bound for this check; past it the item is reported as ⚠️ 超时. */
    val timeoutMs: Long get() = 20_000
    suspend fun run(ctx: Context): CheckResult
}

private fun ok(s: String, d: List<String> = emptyList()) = CheckResult(CheckStatus.OK, s, d)
private fun fail(s: String, d: List<String> = emptyList(), a: List<CheckAction> = emptyList()) = CheckResult(CheckStatus.FAIL, s, d, a)
private fun unknown(s: String, d: List<String> = emptyList(), a: List<CheckAction> = emptyList()) = CheckResult(CheckStatus.UNKNOWN, s, d, a)
private fun settings(label: String, intent: (Context) -> Intent) = CheckAction(label, launch = { c ->
    runCatching { c.startActivity(intent(c).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        .recoverCatching { c.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:" + c.packageName)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
})
private fun pkgUri(c: Context) = Uri.parse("package:" + c.packageName)
private fun mb(b: Long) = if (b >= 1L shl 30) String.format(Locale.US, "%.1f GB", b / 1073741824.0) else "${b / 1048576} MB"

// ───────────────────────── checks ─────────────────────────

object ShizukuCheck : SelfCheck {
    override val id = "shizuku"; override val title = "Shizuku"; override val icon = Lx.Zap
    private const val PKG = "moe.shizuku.privileged.api"
    override suspend fun run(ctx: Context): CheckResult {
        val installed = runCatching { ctx.packageManager.getPackageInfo(PKG, 0); true }.getOrDefault(false)
        if (!installed) return fail("未安装 Shizuku：虚拟屏和后台操控需要它", a = listOf(CheckAction("去下载", launch = { c ->
            runCatching { c.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://shizuku.rikka.app/download/")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
        })))
        val running = runCatching { rikka.shizuku.Shizuku.pingBinder() }.getOrDefault(false)
        val open = CheckAction("打开 Shizuku", launch = { c -> c.packageManager.getLaunchIntentForPackage(PKG)?.let { c.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } })
        if (!running) return fail("已安装，但 Shizuku 服务没有运行（重启手机后需要重新启动它）", listOf("已安装：是", "运行中：否"), listOf(open))
        val ver = runCatching { rikka.shizuku.Shizuku.getVersion() }.getOrNull()
        val granted = runCatching { rikka.shizuku.Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }.getOrDefault(false)
        if (!granted) return fail("Shizuku 正在运行，但还没有授权给 Omega", listOf("已安装：是", "运行中：是（版本 ${ver ?: "未知"}）", "已授权：否"),
            listOf(CheckAction("修复", launch = { runCatching { rikka.shizuku.Shizuku.requestPermission(5105) } }), open))
        return ok("已安装、运行中、已授权（版本 ${ver ?: "未知"}）")
    }
}

object AccessibilityCheck : SelfCheck {
    override val id = "a11y"; override val title = "无障碍服务"; override val icon = Lx.Accessibility
    override suspend fun run(ctx: Context): CheckResult {
        val flat = runCatching { Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES) }.getOrNull()
            ?: return unknown("读不到系统的无障碍设置")
        val on = flat.split(':').any { it.equals(com.openminis.app.accessibility.MinisAccessibilityService.SERVICE_ID, true) }
        if (on && com.omegabot.core.OmegaA11yButton.omegaOnButton(ctx)) {
            // [omega 1.0.5] The floating 无障碍按钮 (the small dot at the screen edge) carries Omega's service.
            return unknown("已开启 · 系统的无障碍悬浮按钮（屏幕边缘的小圆点）绑定了 Omega", listOf("这个圆点是系统画的，不影响 Omega 工作；点「关闭小圆点」把 Omega 从悬浮按钮里移除"),
                listOf(CheckAction("关闭小圆点", launch = { c -> if (com.omegabot.core.OmegaA11yButton.remove(c) != null) runCatching { c.startActivity(com.omegabot.core.OmegaA11yButton.settingsIntent()) } })))
        }
        return if (on) ok("已开启") else fail("Omega 的无障碍服务没有开启，无法替你点按其他 App", a = listOf(settings("去设置") { Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS) }))
    }
}

object NotificationCheck : SelfCheck {
    override val id = "notif"; override val title = "通知权限"; override val icon = Lx.Bell
    override suspend fun run(ctx: Context): CheckResult {
        val runtime = Build.VERSION.SDK_INT < 33 || ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        val enabled = NotificationManagerCompat.from(ctx).areNotificationsEnabled()
        val go = settings("去设置") { c -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, c.packageName) }
        return when {
            runtime && enabled -> ok("已允许")
            !runtime -> fail("没有授予通知权限，任务完成和后台故障提醒都收不到", a = listOf(go))
            else -> fail("Omega 的通知在系统设置里被关闭了", a = listOf(go))
        }
    }
}

object BatteryCheck : SelfCheck {
    override val id = "battery"; override val title = "电池优化豁免"; override val icon = Lx.BatteryFull
    override suspend fun run(ctx: Context): CheckResult {
        val pm = ctx.getSystemService(PowerManager::class.java) ?: return unknown("读不到电源管理服务")
        return if (pm.isIgnoringBatteryOptimizations(ctx.packageName)) ok("已豁免，后台任务不会被系统暂停")
        else fail("没有豁免电池优化，锁屏后后台任务可能被系统暂停", a = listOf(settings("修复") { c -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, pkgUri(c)) }))
    }
}

object OverlayCheck : SelfCheck {
    override val id = "overlay"; override val title = "悬浮窗权限"; override val icon = Lx.Layers
    override suspend fun run(ctx: Context): CheckResult =
        if (Settings.canDrawOverlays(ctx)) ok("已允许")
        else fail("没有悬浮窗权限，侧边栏和任务进度气泡无法显示", a = listOf(settings("去设置") { c -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, pkgUri(c)) }))
}

/** Linux sandbox: rootfs on disk, then a real `echo ok` through proot with a 10 s limit. */
object SandboxCheck : SelfCheck {
    override val id = "sandbox"; override val title = "Linux 沙箱"; override val icon = Lx.Box
    override val timeoutMs = 60_000L
    private val SIGNALS = mapOf(4 to "SIGILL", 6 to "SIGABRT", 7 to "SIGBUS", 9 to "SIGKILL", 11 to "SIGSEGV", 15 to "SIGTERM", 31 to "SIGSYS")
    override suspend fun run(ctx: Context): CheckResult {
        val go = CheckAction("去设置", route = com.openminis.app.mibot.sandbox.SandboxRoutes.SANDBOX)
        val rf = com.openminis.app.sandbox.RootfsManager.getInstance(ctx)
        if (!rf.isInstalled) return fail("Linux 环境的系统镜像还没有安装", a = listOf(go))
        val boot = runCatching { if (!com.openminis.app.sandbox.PRootKernel.isBooted) com.openminis.app.sandbox.PRootKernel.boot(ctx) }
        if (boot.isFailure) return fail("沙箱启动失败：" + (boot.exceptionOrNull()?.message ?: "未知错误").take(200), a = listOf(go))
        val t0 = System.currentTimeMillis()
        val r = com.openminis.app.sandbox.ShellExecutor.execute(ctx, "echo ok", 10_000)
        val ms = System.currentTimeMillis() - t0
        val out = r.output.trim()
        if (r.exitCode == 0 && out.lines().any { it.trim() == "ok" }) return ok("系统镜像已安装，proot 执行 echo ok 正常（$ms ms）")
        val why = when {
            r.exitCode == 124 -> "proot 执行 echo ok 超过 10 秒没有返回"
            r.exitCode > 128 -> "proot 被信号 ${r.exitCode - 128}（${SIGNALS[r.exitCode - 128] ?: "未知信号"}）终止"
            r.exitCode < 0 -> "proot 无法启动"
            else -> "proot 执行 echo ok 失败，退出码 ${r.exitCode}"
        }
        val abort = out.lines().filter { Regex("(?i)abort|signal|sigsegv|sigsys|check failed|ndk_translation|fatal|seccomp").containsMatchIn(it) }.takeLast(5)
        return fail(why, listOf("退出码：${r.exitCode}", "耗时：$ms ms") + abort.map { "输出：" + it.take(200) } + (if (abort.isEmpty() && out.isNotEmpty()) listOf("输出末尾：" + out.takeLast(300)) else emptyList()), listOf(go))
    }
}

/** DSH host: a real boot of the plugin profile (omega-dsh.mjs probe), every plugin with its state. */
object DshCheck : SelfCheck {
    override val id = "dsh"; override val title = "DSH 插件宿主"; override val icon = Lx.Puzzle
    override val timeoutMs = 200_000L
    override suspend fun run(ctx: Context): CheckResult {
        val host = com.openminis.app.mibot.plugins.DshHostManager
        if (!host.runtimeReady(ctx)) return unknown("还没有安装 DSH 运行环境（安装第一个 DSH 插件时会自动安装），跳过")
        val t0 = System.currentTimeMillis()
        val r = host.debugOp(ctx, listOf("probe", "--timeout", "150000"), 180_000)
        val ms = System.currentTimeMillis() - t0
        if (!r.optBoolean("ok")) return fail("DSH 没有启动：" + r.optString("error").ifBlank { "无结果" }.take(300))
        val plugins = r.optJSONArray("plugins") ?: JSONArray()
        val lines = (0 until plugins.length()).map { i ->
            val p = plugins.getJSONObject(i)
            val rows = p.optJSONArray("rows") ?: JSONArray()
            val states = (0 until rows.length()).joinToString("、") { rows.getJSONObject(it).optString("state") }.ifBlank { "无条目" }
            val tools = p.optJSONArray("tools")?.length() ?: 0
            "${p.optString("pkg")}：${if (p.optBoolean("ok")) "ACTIVE" else "FAILED"}（$states，工具 $tools 个）" +
                (if (!p.optBoolean("ok")) " — " + p.optString("error").take(240) else "")
        }
        val bad = (0 until plugins.length()).count { !plugins.getJSONObject(it).optBoolean("ok") }
        val head = "DSH ${r.optString("dsh")} · Node ${r.optString("node")} 已启动（${ms / 1000} 秒），${plugins.length()} 个插件"
        return if (bad == 0) ok(head + if (plugins.length() == 0) "（尚未安装插件）" else "全部正常", lines)
        else fail("$head，其中 $bad 个没有启动", lines, listOf(CheckAction("去设置", route = "mibot_plugins")))
    }
}

/** Each enabled model provider: one real minimal text request through the app's own Quick Test path. */
object ProvidersCheck : SelfCheck {
    override val id = "providers"; override val title = "模型服务商"; override val icon = Lx.KeyRound
    override val timeoutMs = 120_000L
    override suspend fun run(ctx: Context): CheckResult = coroutineScope {
        val app = ctx.applicationContext as? MinisApp ?: return@coroutineScope unknown("应用尚未完成初始化")
        val repo = app.providerRepositoryOrNull ?: return@coroutineScope unknown("服务商配置尚未加载")
        repo.ensureConfigLoaded()
        val cfg = repo.config.value
        val go = CheckAction("去设置", route = com.openminis.app.ui.navigation.Routes.PROVIDER_LIST)
        val insts = cfg.instances.filter { it.isEnabled && !com.omegabot.core.Magpie.isMagpie(it) }
        if (insts.isEmpty()) return@coroutineScope fail("还没有可用的模型服务商", a = listOf(go))
        val jobs = insts.map { inst ->
            async(Dispatchers.IO) {
                val entry = cfg.modelEntries.firstOrNull { it.providerInstanceId == inst.id && !it.isHidden && !it.isUnavailableFromProvider &&
                    com.openminis.app.ui.components.QuickTestKind.TEXT in com.openminis.app.ui.components.applicableKinds(it) }
                    ?: return@async Triple(inst.label, false, "没有可测试的文本模型")
                val t0 = System.currentTimeMillis()
                val st = withTimeoutOrNull(45_000) {
                    runCatching { com.openminis.app.ui.components.performTest(com.openminis.app.ui.components.QuickTestKind.TEXT, entry, repo, ctx) }
                        .getOrElse { com.openminis.app.ui.components.QuickTestState.Failure(it.message ?: it.javaClass.simpleName) }
                }
                val ms = System.currentTimeMillis() - t0
                when (st) {
                    null -> Triple(inst.label, false, "${entry.model.id}：45 秒没有响应")
                    is com.openminis.app.ui.components.QuickTestState.TextReply -> Triple(inst.label, true, "${entry.model.id}：$ms ms")
                    is com.openminis.app.ui.components.QuickTestState.Failure -> Triple(inst.label, false, "${entry.model.id}：" + st.message.take(200))
                    else -> Triple(inst.label, false, "${entry.model.id}：未得到文本回复")
                }
            }
        }
        val res = jobs.map { it.await() }
        val lines = res.map { (l, good, d) -> "${if (good) "✅" else "❌"} $l — $d" }
        val bad = res.count { !it.second }
        if (bad == 0) ok("${res.size} 个服务商都能正常回复", lines) else fail("${res.size} 个服务商中有 $bad 个请求失败", lines, listOf(go))
    }
}

object MagpieCheck : SelfCheck {
    override val id = "magpie"; override val title = "magpie 网关"; override val icon = Lx.Waypoints
    override val timeoutMs = 40_000L
    override suspend fun run(ctx: Context): CheckResult {
        val inst = com.omegabot.core.Magpie.existing(ctx)
        if (inst == null || !inst.isEnabled) return unknown("没有启用 magpie 网关，跳过")
        val url = inst.effectiveBaseURL ?: com.omegabot.core.Magpie.DEFAULT_URL
        val key = runCatching { (ctx.applicationContext as MinisApp).providerRepository.loadApiKey(inst.id) }.getOrNull()
        val go = CheckAction("去设置", route = com.omegabot.ui.OmegaRoutes.MAGPIE)
        val hello = com.omegabot.core.Magpie.hello(url, key)
        if (!hello.ok) return fail("连不上网关：" + (hello.error ?: "无响应"), listOf("地址：$url"), listOf(go))
        val repo = (ctx.applicationContext as MinisApp).providerRepository
        val model = repo.config.value.modelEntries.firstOrNull { it.providerInstanceId == inst.id && !it.isHidden }?.model?.id
            ?: return ok("网关在线（版本 ${hello.version ?: "未知"}），未配置模型，跳过测速", listOf("地址：$url"))
        val p = com.omegabot.core.Magpie.ping(url, key, model)
        return p.fold({ ok("网关在线（版本 ${hello.version ?: "未知"}），$model 往返 $it ms", listOf("地址：$url")) },
            { fail("网关在线，但 $model 请求失败：" + (it.message ?: "未知错误").take(200), listOf("地址：$url"), listOf(go)) })
    }
}

/** Local voice: the selected ASR/TTS model files on disk, then each actually loaded once. */
object VoiceCheck : SelfCheck {
    override val id = "voice"; override val title = "本机语音"; override val icon = Lx.Mic
    override val timeoutMs = 60_000L
    override suspend fun run(ctx: Context): CheckResult = withContext(Dispatchers.Default) {
        val s = com.omegabot.voice.VoiceSettingsStore.current(ctx)
        val asr = com.omegabot.voice.ModelCatalog.byId(s.asrModelId) ?: com.omegabot.voice.ModelCatalog.ASR_SENSEVOICE
        val tts = com.omegabot.voice.ModelCatalog.byId(s.ttsModelId) ?: com.omegabot.voice.ModelCatalog.TTS_MELO_ZH_EN
        val go = CheckAction("去设置", route = com.omegabot.ui.OmegaRoutes.VOICE)
        val need = listOf(asr, tts) + tts.requires.mapNotNull { com.omegabot.voice.ModelCatalog.byId(it) }
        val missing = com.omegabot.voice.ModelManager.missing(ctx, need)
        if (missing.isNotEmpty()) return@withContext fail("模型文件不全：" + missing.joinToString("、") { it.title } + " 未下载", a = listOf(go))
        if (!com.omegabot.voice.SherpaRuntime.ensureLoaded()) return@withContext unknown(com.omegabot.voice.SherpaRuntime.loadError ?: "离线语音组件不可用")
        val lines = mutableListOf<String>()
        val a = runCatching { val t0 = System.currentTimeMillis(); com.omegabot.voice.OmegaAsr.create(asr, com.omegabot.voice.ModelManager.dir(ctx, asr)).release(); System.currentTimeMillis() - t0 }
        lines += "识别 ${asr.title}：" + a.fold({ "可加载（$it ms）" }, { "加载失败：" + (it.message ?: it.javaClass.simpleName).take(160) })
        val t = runCatching {
            val t0 = System.currentTimeMillis()
            val voc = if (tts.requires.isNotEmpty()) com.omegabot.voice.ModelManager.file(ctx, com.omegabot.voice.ModelCatalog.VOCODER_VOCOS_22K) else null
            com.omegabot.voice.OmegaTts.create(tts, com.omegabot.voice.ModelManager.dir(ctx, tts), voc).release(); System.currentTimeMillis() - t0
        }
        lines += "合成 ${tts.title}：" + t.fold({ "可加载（$it ms）" }, { "加载失败：" + (it.message ?: it.javaClass.simpleName).take(160) })
        if (a.isSuccess && t.isSuccess) ok("识别和合成模型都在，并能加载", lines) else fail("模型文件在，但加载失败", lines, listOf(go))
    }
}

object NetworkCheck : SelfCheck {
    override val id = "network"; override val title = "网络"; override val icon = Lx.Wifi
    override suspend fun run(ctx: Context): CheckResult = withContext(Dispatchers.IO) {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val caps = cm?.activeNetwork?.let { cm.getNetworkCapabilities(it) }
            ?: return@withContext fail("当前没有连接任何网络", a = listOf(settings("去设置") { Intent(Settings.ACTION_WIRELESS_SETTINGS) }))
        val kind = when {
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "移动数据"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "VPN"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "有线"
            else -> "其他"
        }
        val validated = caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)
        val client = okhttp3.OkHttpClient.Builder().connectTimeout(6, TimeUnit.SECONDS).readTimeout(6, TimeUnit.SECONDS).build()
        val probes = listOf("https://www.baidu.com/", "https://www.cloudflare.com/cdn-cgi/trace").map { u ->
            val t0 = System.currentTimeMillis()
            u to runCatching { client.newCall(okhttp3.Request.Builder().url(u).head().build()).execute().use { it.code } }
                .fold({ "HTTP $it，${System.currentTimeMillis() - t0} ms" }, { "失败：" + (it.message ?: it.javaClass.simpleName).take(120) })
        }
        val lines = listOf("类型：$kind", "系统判定可上网：" + if (validated) "是" else "否") + probes.map { (u, r) -> "${Uri.parse(u).host}：$r" }
        if (probes.any { it.second.startsWith("HTTP") }) ok("$kind 已连接，外网可达", lines) else fail("$kind 已连接，但访问外网失败", lines)
    }
}

object UpdateCheck : SelfCheck {
    override val id = "update"; override val title = "更新检查"; override val icon = Lx.SystemUpdate
    override suspend fun run(ctx: Context): CheckResult {
        return when (val r = com.openminis.app.data.UpdateChecker.check(ctx, "selfcheck")) {
            is com.openminis.app.data.UpdateChecker.CheckResult.UpdateAvailable -> ok("可以连上更新源，有新版本 ${r.versionName}")
            com.openminis.app.data.UpdateChecker.CheckResult.UpToDate -> ok("可以连上更新源，已是最新版本")
            com.openminis.app.data.UpdateChecker.CheckResult.NoReleaseAvailable -> ok("可以连上更新源，暂无发布版本")
            is com.openminis.app.data.UpdateChecker.CheckResult.NoApkAsset -> ok("可以连上更新源（${r.tagName} 没有附带安装包）")
            com.openminis.app.data.UpdateChecker.CheckResult.Forbidden -> fail("更新源拒绝访问（GitHub 返回 403/451，常见于限流或网络限制）")
            com.openminis.app.data.UpdateChecker.CheckResult.NetworkUnreachable -> fail("连不上更新源（DNS 或连接超时）")
            is com.openminis.app.data.UpdateChecker.CheckResult.Error -> fail("检查更新出错：" + r.message.take(200))
        }
    }
}

object StorageCheck : SelfCheck {
    override val id = "storage"; override val title = "存储空间"; override val icon = Lx.HardDrive
    private const val MIN = 1L shl 30
    override suspend fun run(ctx: Context): CheckResult {
        val st = runCatching { StatFs(ctx.filesDir.path) }.getOrNull() ?: return unknown("读不到存储信息")
        val free = st.availableBytes; val total = st.totalBytes
        val line = "可用 ${mb(free)} / 共 ${mb(total)}"
        return if (free >= MIN) ok(line) else fail("可用空间不足 1 GB（$line），沙箱和模型下载可能失败", a = listOf(CheckAction("去清理", route = com.openminis.app.ui.navigation.Routes.BACKUP)))
    }
}

object DeviceCheck : SelfCheck {
    override val id = "device"; override val title = "应用与设备"; override val icon = Lx.Smartphone
    private fun prop(k: String): String? = runCatching {
        Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, k) as String
    }.getOrNull()?.takeIf { it.isNotBlank() }
    fun rom(): String = listOf("ro.build.version.oplusrom" to "ColorOS", "ro.build.version.opporom" to "ColorOS", "ro.build.version.realmeui" to "realme UI")
        .firstNotNullOfOrNull { (k, n) -> prop(k)?.let { "$n $it" } } ?: Build.DISPLAY
    override suspend fun run(ctx: Context): CheckResult {
        val lines = listOf(
            "Omega：${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）",
            "设备：${Build.MANUFACTURER} ${Build.MODEL}（${Build.DEVICE}）",
            "系统：Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）· ${rom()}",
            "ABI：${Build.SUPPORTED_ABIS.joinToString(", ")}",
        )
        return ok("Omega ${BuildConfig.VERSION_NAME} · ${Build.MODEL} · Android ${Build.VERSION.RELEASE}", lines)
    }
}

/** The app's own error log (last 200 [ERROR] lines) and its newest crash report. */
object LogsCheck : SelfCheck {
    override val id = "logs"; override val title = "错误日志与崩溃"; override val icon = Lx.BugReport
    private const val WEEK = 7L * 24 * 3600 * 1000
    fun errorLines(): List<String> {
        val L = com.openminis.app.logging.AppLogger
        val files = L.listLogFileMetas("minis-", 3).reversed()
        return files.flatMap { f -> (L.readLog(f.name) ?: "").lines().filter { "[ERROR]" in it } }.takeLast(200)
    }
    fun latestCrash(): Pair<com.openminis.app.logging.AppLogger.LogFileMeta, String>? {
        val L = com.openminis.app.logging.AppLogger
        val c = (L.listLogFileMetas("crash-", 1) + L.listLogFileMetas("native-crash-", 1)).maxByOrNull { it.lastModified } ?: return null
        return c to (L.readLog(c.name) ?: "").take(6000)
    }
    override suspend fun run(ctx: Context): CheckResult = withContext(Dispatchers.IO) {
        val errs = errorLines()
        val crash = latestCrash()
        val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
        val lines = listOf("最近错误日志：${errs.size} 行（导出报告时附上最后 200 行）") +
            (crash?.let { listOf("最近一次崩溃：${fmt.format(Date(it.first.lastModified))}（${it.first.name}）") } ?: listOf("没有崩溃记录"))
        val recent = crash != null && System.currentTimeMillis() - crash.first.lastModified < WEEK
        if (recent) fail("最近 7 天内崩溃过一次（${fmt.format(Date(crash!!.first.lastModified))}），导出报告可附上详情", lines)
        else ok(if (errs.isEmpty()) "没有错误记录" else "最近记录了 ${errs.size} 行错误，近 7 天没有崩溃", lines)
    }
}

// ───────────────────────── runner, report, export ─────────────────────────

object SelfChecks {
    /** Order on screen. Append new checks here. */
    val all: List<SelfCheck> = listOf(
        DeviceCheck, ShizukuCheck, AccessibilityCheck, NotificationCheck, BatteryCheck, OverlayCheck,
        SandboxCheck, DshCheck, ProvidersCheck, MagpieCheck, VoiceCheck, NetworkCheck, UpdateCheck, StorageCheck, LogsCheck,
    )
    const val ISSUE_KEY = "selfcheck"
    const val ROUTE = "omega_selfcheck"

    data class Run(val running: Boolean = false, val startedAt: Long = 0, val finishedAt: Long = 0, val results: Map<String, CheckResult> = emptyMap())
    private val _state = MutableStateFlow(Run())
    val state: StateFlow<Run> = _state.asStateFlow()
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.Default)

    fun start(ctx: Context) {
        if (_state.value.running) return
        val app = ctx.applicationContext
        _state.value = Run(running = true, startedAt = System.currentTimeMillis())
        scope.launch {
            suspend fun one(c: SelfCheck) {
                val t0 = System.currentTimeMillis()
                val r = runCatching { withTimeoutOrNull(c.timeoutMs) { c.run(app) } ?: unknown("检查超时（超过 ${c.timeoutMs / 1000} 秒）") }
                    .getOrElse { unknown("检查本身出错：" + (it.message ?: it.javaClass.simpleName).take(200)) }
                _state.update { it.copy(results = it.results + (c.id to r.copy(ms = System.currentTimeMillis() - t0))) }
            }
            coroutineScope {
                // The sandbox and DSH both drive the one proot shell: run them one after the other.
                launch { one(SandboxCheck); one(DshCheck) }
                all.filter { it !== SandboxCheck && it !== DshCheck }.forEach { c -> launch { one(c) } }
            }
            _state.update { it.copy(running = false, finishedAt = System.currentTimeMillis()) }
            publish(app)
        }
    }

    /** 首页 card when the last run found problems; cleared when a run is clean. */
    private fun publish(ctx: Context) {
        val res = _state.value.results
        val bad = all.filter { res[it.id]?.status == CheckStatus.FAIL }
        ctx.getSharedPreferences("omega_selfcheck", Context.MODE_PRIVATE).edit().putLong("last", System.currentTimeMillis()).putInt("fail", bad.size).apply()
        if (bad.isEmpty()) { com.omegabot.core.OmegaIssues.clear(ctx, ISSUE_KEY); return }
        com.omegabot.core.OmegaIssues.clear(ctx, ISSUE_KEY)
        com.omegabot.core.OmegaIssues.failure(ctx, ISSUE_KEY, "一键自检发现 ${bad.size} 项异常",
            bad.take(3).joinToString("；") { "${it.title}：${res[it.id]?.summary}" }.take(300),
            listOf(com.omegabot.core.OmegaIssues.Fix("查看自检", "open:$ROUTE")), after = 1)
    }

    fun mark(s: CheckStatus) = when (s) { CheckStatus.OK -> "✅ 正常"; CheckStatus.FAIL -> "❌ 异常"; CheckStatus.UNKNOWN -> "⚠️ 未知" }

    fun report(ctx: Context): String {
        val st = _state.value
        val fmt = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.CHINA)
        val md = StringBuilder()
        md.append("# Omega 自检报告\n\n")
        md.append("- 时间：").append(fmt.format(Date(if (st.finishedAt > 0) st.finishedAt else System.currentTimeMillis()))).append('\n')
        md.append("- Omega：${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}）\n")
        md.append("- 设备：${Build.MANUFACTURER} ${Build.MODEL} · Android ${Build.VERSION.RELEASE}（API ${Build.VERSION.SDK_INT}）· ${DeviceCheck.rom()} · ${Build.SUPPORTED_ABIS.joinToString(", ")}\n")
        val counts = CheckStatus.values().associateWith { s -> st.results.values.count { it.status == s } }
        md.append("- 结果：正常 ${counts[CheckStatus.OK]} · 异常 ${counts[CheckStatus.FAIL]} · 未知 ${counts[CheckStatus.UNKNOWN]}\n\n")
        md.append("## 检查项\n\n")
        for (c in all) {
            val r = st.results[c.id]
            md.append("### ${c.title} — ${r?.let { mark(it.status) } ?: "未运行"}\n\n")
            if (r != null) {
                md.append(r.summary).append("（${r.ms} ms）\n")
                r.details.forEach { md.append("- ").append(it).append('\n') }
                md.append('\n')
            }
        }
        md.append("## 最近错误日志（最后 200 行）\n\n```\n")
        md.append(runCatching { LogsCheck.errorLines() }.getOrDefault(emptyList()).joinToString("\n").ifBlank { "（无）" }).append("\n```\n\n")
        md.append("## 最近一次崩溃\n\n```\n")
        md.append(runCatching { LogsCheck.latestCrash()?.let { it.first.name + "\n" + it.second } }.getOrNull() ?: "（无）").append("\n```\n")
        return Redact.text(md.toString())
    }

    /** Writes the report to 下载 (Download/) and opens the share sheet. Returns the shown file name, or null. */
    fun export(ctx: Context): String? = runCatching {
        val name = "Omega-自检-" + SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date()) + ".md"
        val text = report(ctx)
        val uri: Uri = if (Build.VERSION.SDK_INT >= 29) {
            val values = android.content.ContentValues().apply {
                put(android.provider.MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(android.provider.MediaStore.MediaColumns.MIME_TYPE, "text/markdown")
                put(android.provider.MediaStore.MediaColumns.RELATIVE_PATH, android.os.Environment.DIRECTORY_DOWNLOADS)
            }
            val u = ctx.contentResolver.insert(android.provider.MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("无法在下载目录创建文件")
            ctx.contentResolver.openOutputStream(u)?.use { it.write(text.toByteArray()) } ?: error("无法写入下载目录")
            u
        } else {
            // API 26–28: app-private Download/ dir, shared through the app FileProvider (logs/ root).
            val f = File(File(ctx.filesDir, "logs").apply { mkdirs() }, name)
            f.writeText(text)
            androidx.core.content.FileProvider.getUriForFile(ctx, ctx.packageName + ".fileprovider", f)
        }
        val send = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, "Omega 自检报告")
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        ctx.startActivity(Intent.createChooser(send, "发送自检报告").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        name
    }.getOrElse { com.openminis.app.logging.AppLogger.error("SelfCheck", "export failed: ${it.message}"); null }
}

/** Removes API keys, tokens, phone numbers and e-mail addresses from text leaving the device. */
object Redact {
    private val rules: List<Pair<Regex, String>> = listOf(
        Regex("eyJ[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}\\.[A-Za-z0-9_-]{8,}") to "[已隐藏令牌]",
        Regex("(?i)(bearer\\s+)[A-Za-z0-9._~+/=-]{8,}") to "$1[已隐藏令牌]",
        Regex("(?i)((?:api[_-]?key|access[_-]?key|secret|token|password|passwd|authorization|x-api-key|key)[\"']?\\s*[:=]\\s*[\"']?)[^\\s\"'&,;]{4,}") to "$1[已隐藏]",
        Regex("(?i)([?&](?:key|token|access_token|api_key|sig|signature|auth)=)[^&\\s]+") to "$1[已隐藏]",
        Regex("\\b(?:sk|rk|pk|ak|xai|gsk|ghp|gho|github_pat|hf)[-_][A-Za-z0-9_-]{12,}") to "[已隐藏密钥]",
        Regex("[A-Za-z0-9._%+-]+@[A-Za-z0-9-]+(?:\\.[A-Za-z0-9-]+)+") to "[已隐藏邮箱]",
        Regex("(?<!\\d)(?:\\+?86[- ]?)?1[3-9]\\d{9}(?!\\d)") to "[已隐藏手机号]",
        Regex("(?<![\\w\\d])\\+\\d{1,3}[- ]?\\d{6,14}(?!\\d)") to "[已隐藏手机号]",
        Regex("\\b[A-Za-z0-9_-]{40,}\\b") to "[已隐藏令牌]",
    )
    fun text(s: String): String = rules.fold(s) { acc, (rx, rep) -> rx.replace(acc, rep) }
}
