package com.omegabot.ui

import android.Manifest
import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.omegabot.core.OmegaControl
import com.omegabot.ui.icons.Lx
import com.openminis.app.offload.ShizukuManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * [omegabot 1.0.3] Real, per-item permission granting through Shizuku. Each item
 * runs its own command, then reads the true state back from the system (appops get,
 * checkSelfPermission, Settings.Secure, PowerManager, NotificationManager). A row is
 * ✓ (granted), ✗ with the exact error, or 需手动 with a deep link to the system page.
 */
object OmegaPerms {
    enum class Verdict { UNKNOWN, OK, FAIL, MANUAL }

    data class Item(
        val id: String,
        val title: String,
        val why: String,
        val manualHint: String,
        /** Shell commands (argv, no shell quoting) run through Shizuku, in order. */
        val commands: (Context) -> List<Array<String>>,
        /** Reads the real state. Null = the system offers no way to read it. */
        val check: (Context) -> Boolean?,
        val settings: (Context) -> Intent?,
    )

    data class Result(val verdict: Verdict, val detail: String = "", val raw: String = "")

    private fun pkg(ctx: Context) = ctx.packageName

    private fun appDetails(ctx: Context) = Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${pkg(ctx)}"))

    fun a11yComponent(ctx: Context): String? = runCatching {
        ctx.packageManager.getPackageInfo(pkg(ctx), PackageManager.GET_SERVICES).services
            ?.firstOrNull { it.permission == "android.permission.BIND_ACCESSIBILITY_SERVICE" }?.name?.let { "${pkg(ctx)}/$it" }
    }.getOrNull()

    private fun nlsComponent(ctx: Context) = "${pkg(ctx)}/com.openminis.app.offload.MinisNotificationListenerService"

    private fun opAllowed(ctx: Context, op: String): Boolean = runCatching {
        val ao = ctx.getSystemService(AppOpsManager::class.java)
        val mode = if (Build.VERSION.SDK_INT >= 29) ao.unsafeCheckOpNoThrow(op, android.os.Process.myUid(), pkg(ctx))
        else @Suppress("DEPRECATION") ao.checkOpNoThrow(op, android.os.Process.myUid(), pkg(ctx))
        mode == AppOpsManager.MODE_ALLOWED
    }.getOrDefault(false)

    private fun granted(ctx: Context, perm: String) = ctx.checkSelfPermission(perm) == PackageManager.PERMISSION_GRANTED

    /** `appops get` read-back for ops the SDK cannot query for us. */
    private fun appopsGet(ctx: Context, op: String): Boolean? {
        if (!ShizukuManager.isReady()) return null
        val r = runCatching { ShizukuManager.runProcess(arrayOf("appops", "get", pkg(ctx), op), timeoutMs = 6_000) }.getOrNull() ?: return null
        val out = r.combined.lowercase()
        if (r.exitCode != 0 || out.isBlank()) return null
        return out.contains("allow") && !out.contains("ignore") && !out.contains("deny")
    }

    val items: List<Item> = listOf(
        Item("usage", "使用情况访问", "看你常用哪些应用、现在开着什么，用来主动提醒", "在列表里找到 Omega，打开「允许访问使用记录」",
            { c -> listOf(arrayOf("appops", "set", pkg(c), "GET_USAGE_STATS", "allow")) },
            { c -> opAllowed(c, AppOpsManager.OPSTR_GET_USAGE_STATS) },
            { Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS) }),
        Item("secure", "修改系统设置（安全）", "开无障碍、切换输入法等需要它；只能用 Shizuku 授予", "这一项系统没有开关页，只能通过 Shizuku 授予",
            { c -> listOf(arrayOf("pm", "grant", pkg(c), Manifest.permission.WRITE_SECURE_SETTINGS)) },
            { c -> granted(c, Manifest.permission.WRITE_SECURE_SETTINGS) },
            { null }),
        Item("a11y", "无障碍服务", "让 Omega 看懂屏幕并替你点按（追加到已开启列表，不会关掉别的）", "在「已下载的应用」里打开 Omega",
            { c ->
                val comp = a11yComponent(c) ?: return@Item emptyList()
                val cur = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                val list = cur.split(':').filter { it.isNotBlank() }
                val next = if (list.any { it.equals(comp, true) }) cur else (list + comp).joinToString(":")
                listOf(arrayOf("settings", "put", "secure", "enabled_accessibility_services", next), arrayOf("settings", "put", "secure", "accessibility_enabled", "1"))
            },
            { c ->
                val comp = a11yComponent(c)
                val cur = Settings.Secure.getString(c.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
                comp != null && cur.split(':').any { it.equals(comp, true) || it.endsWith(comp.substringAfter('/')) } &&
                    Settings.Secure.getInt(c.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 0) == 1
            },
            { Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS) }),
        Item("nls", "通知读取", "读到验证码短信和各应用通知，用来主动提醒、一键填验证码", "找到 Omega，允许读取通知",
            { c -> listOf(arrayOf("cmd", "notification", "allow_listener", nlsComponent(c))) },
            { c ->
                if (Build.VERSION.SDK_INT >= 27) runCatching {
                    c.getSystemService(android.app.NotificationManager::class.java).isNotificationListenerAccessGranted(ComponentName.unflattenFromString(nlsComponent(c))!!)
                }.getOrDefault(false)
                else Settings.Secure.getString(c.contentResolver, "enabled_notification_listeners").orEmpty().contains(pkg(c))
            },
            { Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) }),
        Item("battery", "电池优化豁免", "后台跑任务时不被系统省电杀掉", "选「不优化」或「允许后台运行」",
            { c -> listOf(arrayOf("dumpsys", "deviceidle", "whitelist", "+${pkg(c)}")) },
            { c -> runCatching { c.getSystemService(PowerManager::class.java).isIgnoringBatteryOptimizations(pkg(c)) }.getOrDefault(false) },
            { c -> Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${pkg(c)}")) }),
        Item("overlay", "悬浮窗", "在其他应用上显示进度和验证提醒，并能从后台把确认弹窗带到前台", "打开「允许显示在其他应用上层」",
            { c -> listOf(arrayOf("appops", "set", pkg(c), "SYSTEM_ALERT_WINDOW", "allow")) },
            { c -> Settings.canDrawOverlays(c) || opAllowed(c, AppOpsManager.OPSTR_SYSTEM_ALERT_WINDOW) },
            { c -> Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${pkg(c)}")) }),
        Item("bg", "后台运行", "允许在后台继续执行任务", "在应用信息 › 电池 里选「允许后台运行」",
            { c -> listOf(arrayOf("appops", "set", pkg(c), "RUN_ANY_IN_BACKGROUND", "allow"), arrayOf("appops", "set", pkg(c), "RUN_IN_BACKGROUND", "allow")) },
            { c -> appopsGet(c, "RUN_ANY_IN_BACKGROUND") ?: if (Build.VERSION.SDK_INT >= 28) runCatching { !c.getSystemService(android.app.ActivityManager::class.java).isBackgroundRestricted }.getOrNull() else null },
            { c -> appDetails(c) }),
        Item("notif", "发送通知", "任务进度、需要你确认、验证提醒都靠通知", "打开 Omega 的通知",
            { c ->
                buildList {
                    if (Build.VERSION.SDK_INT >= 33) add(arrayOf("pm", "grant", pkg(c), Manifest.permission.POST_NOTIFICATIONS))
                    add(arrayOf("appops", "set", pkg(c), "POST_NOTIFICATION", "allow"))
                }
            },
            { c -> androidx.core.app.NotificationManagerCompat.from(c).areNotificationsEnabled() && (Build.VERSION.SDK_INT < 33 || granted(c, Manifest.permission.POST_NOTIFICATIONS)) },
            { c -> Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, pkg(c)) }),
        Item("calendar", "日历", "读写日程，用来提醒和帮你安排时间", "在应用信息 › 权限 里允许日历",
            { c -> listOf(arrayOf("pm", "grant", pkg(c), Manifest.permission.READ_CALENDAR), arrayOf("pm", "grant", pkg(c), Manifest.permission.WRITE_CALENDAR)) },
            { c -> granted(c, Manifest.permission.READ_CALENDAR) && granted(c, Manifest.permission.WRITE_CALENDAR) },
            { c -> appDetails(c) }),
    )

    /** ColorOS / realme / OnePlus keep their own 自启动 and 后台 switches outside Android's API. */
    fun isColorOs(): Boolean = Build.MANUFACTURER.lowercase().let { it.contains("oppo") || it.contains("realme") || it.contains("oneplus") } ||
        runCatching { Class.forName("android.os.SystemProperties").getMethod("get", String::class.java).invoke(null, "ro.build.version.opporom") as String }.getOrDefault("").isNotBlank()

    private fun firstResolvable(ctx: Context, comps: List<Pair<String, String>>): Intent? = comps.map { (p, c) -> Intent().setComponent(ComponentName(p, c)) }
        .firstOrNull { runCatching { it.resolveActivity(ctx.packageManager) != null }.getOrDefault(false) }

    fun colorOsAutostart(ctx: Context): Intent = firstResolvable(ctx, listOf(
        "com.oplus.safecenter" to "com.oplus.safecenter.startupapp.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.startupapp.StartupAppListActivity",
        "com.coloros.safecenter" to "com.coloros.safecenter.permission.startup.StartupAppListActivity",
        "com.oppo.safe" to "com.oppo.safe.permission.startup.StartupAppListActivity",
    )) ?: appDetails(ctx)

    fun colorOsBackground(ctx: Context): Intent = firstResolvable(ctx, listOf(
        "com.oplus.battery" to "com.oplus.powermanager.fuelgaue.PowerControlActivity",
        "com.coloros.oppoguardelf" to "com.coloros.powermanager.fuelgaue.PowerUsageModelActivity",
        "com.coloros.oppoguardelf" to "com.coloros.powermanager.fuelgaue.PowerConsumptionActivity",
    )) ?: appDetails(ctx)

    fun read(ctx: Context, item: Item): Result = when (runCatching { item.check(ctx) }.getOrNull()) {
        true -> Result(Verdict.OK, "已授予")
        false -> Result(Verdict.UNKNOWN, "未授予")
        null -> Result(Verdict.MANUAL, "系统不提供读取方式，请到系统页确认")
    }

    /** Run one item's commands through Shizuku, then read the real state back. */
    fun grant(ctx: Context, item: Item): Result {
        if (!ShizukuManager.isReady()) return Result(Verdict.MANUAL, "Shizuku 未连接，需要你在系统页手动打开")
        val raw = StringBuilder()
        var err: String? = null
        val cmds = runCatching { item.commands(ctx) }.getOrDefault(emptyList())
        if (cmds.isEmpty()) return Result(Verdict.FAIL, "找不到 Omega 的服务组件")
        for (argv in cmds) {
            val r = runCatching { ShizukuManager.runProcess(argv, timeoutMs = 10_000) }.getOrElse { ShizukuManager.ProcessResult(1, "", it.message ?: it.javaClass.simpleName) }
            raw.append("$ ").append(argv.joinToString(" ")).append('\n')
            if (r.stdout.isNotBlank()) raw.append(r.stdout.trim()).append('\n')
            if (r.stderr.isNotBlank()) raw.append(r.stderr.trim()).append('\n')
            raw.append("（退出码 ${r.exitCode}）\n")
            if (r.exitCode != 0 && err == null) err = (r.stderr.ifBlank { r.stdout }).lines().firstOrNull { it.isNotBlank() }?.trim()?.take(140) ?: "退出码 ${r.exitCode}"
        }
        // Accessibility fallback: with WRITE_SECURE_SETTINGS the app can write the value itself.
        if (item.id == "a11y" && item.check(ctx) != true && granted(ctx, Manifest.permission.WRITE_SECURE_SETTINGS)) runCatching {
            val comp = a11yComponent(ctx)!!
            val cur = Settings.Secure.getString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
            if (!cur.split(':').any { it.equals(comp, true) }) Settings.Secure.putString(ctx.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES, (cur.split(':').filter { it.isNotBlank() } + comp).joinToString(":"))
            Settings.Secure.putInt(ctx.contentResolver, Settings.Secure.ACCESSIBILITY_ENABLED, 1)
            raw.append("（已用 WRITE_SECURE_SETTINGS 直接写入）\n")
        }
        Thread.sleep(250)
        return when (runCatching { item.check(ctx) }.getOrNull()) {
            true -> Result(Verdict.OK, "已授予", raw.toString())
            null -> Result(if (err == null) Verdict.MANUAL else Verdict.FAIL, err ?: "命令已执行，但系统不提供读取方式，请到系统页确认", raw.toString())
            false -> Result(if (err != null) Verdict.FAIL else Verdict.MANUAL, err ?: "命令执行了，但系统仍显示未授予（这台手机可能拦截了），需要手动打开", raw.toString())
        }
    }
}

/**
 * 控制与授权: autonomy, confirmations, caps, and the real per-item permission runner
 * (progress per row, ✓ / ✗ exact error / 需手动 + deep link, raw output folded away,
 * ColorOS 自启动 / 后台 links, re-read every time the page comes back to the front).
 */
@Composable
fun OmegaControlScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val scope = rememberCoroutineScope()
    val autonomy by OmegaControl.autonomyFlow.collectAsState()
    val shizuku by ShizukuManager.snapshot.collectAsState()
    var tick by remember { mutableIntStateOf(0) }
    val results = remember { mutableStateMapOf<String, OmegaPerms.Result>() }
    var running by remember { mutableStateOf<String?>(null) }
    var batch by remember { mutableStateOf(false) }
    val refresh: () -> Unit = {
        scope.launch {
            val fresh = withContext(Dispatchers.IO) { OmegaPerms.items.associate { it.id to OmegaPerms.read(ctx, it) } }
            // keep the last error text for items still not granted
            fresh.forEach { (id, r) -> val prev = results[id]; results[id] = if (r.verdict != OmegaPerms.Verdict.OK && prev?.verdict == OmegaPerms.Verdict.FAIL) prev.copy() else if (r.verdict == OmegaPerms.Verdict.OK) r.copy(raw = prev?.raw.orEmpty()) else r.copy(raw = prev?.raw.orEmpty()) }
        }
    }
    // Refresh on resume (the user may come back from a system page).
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = androidx.lifecycle.LifecycleEventObserver { _, e -> if (e == androidx.lifecycle.Lifecycle.Event.ON_RESUME) { runCatching { ShizukuManager.refresh() }; refresh() } }
        owner.lifecycle.addObserver(obs)
        onDispose { owner.lifecycle.removeObserver(obs) }
    }
    LaunchedEffect(shizuku.state) { refresh() }
    val grantOne: (OmegaPerms.Item) -> Unit = { item ->
        scope.launch {
            running = item.id
            val r = withContext(Dispatchers.IO) { OmegaPerms.grant(ctx, item) }
            results[item.id] = r
            running = null
            if (r.verdict == OmegaPerms.Verdict.OK) haptics.confirm() else haptics.reject()
        }
    }
    val grantAll: () -> Unit = {
        scope.launch {
            batch = true
            for (item in OmegaPerms.items) {
                if (results[item.id]?.verdict == OmegaPerms.Verdict.OK) continue
                running = item.id
                results[item.id] = withContext(Dispatchers.IO) { OmegaPerms.grant(ctx, item) }
            }
            running = null; batch = false
            val ok = OmegaPerms.items.count { results[it.id]?.verdict == OmegaPerms.Verdict.OK }
            OmegaToast.show("$ok/${OmegaPerms.items.size} 项已授予", if (ok == OmegaPerms.items.size) OmegaToastData.Tone.OK else OmegaToastData.Tone.WARN)
        }
    }
    val okCount = OmegaPerms.items.count { results[it.id]?.verdict == OmegaPerms.Verdict.OK }

    HqPage("控制与授权", onBack) {
        item { HqSection("自治等级") }
        item { AutonomyDial(autonomy, { OmegaControl.setAutonomy(ctx, it) }, Modifier.padding(horizontal = Hq.Gutter).fillMaxWidth()) }
        item {
            Text("建议：只提醒 · 半自动：点一下再执行 · 全自动：直接执行（付款仍按下方开关确认）。",
                style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 8.dp))
        }
        item { HqSection("权限 · $okCount/${OmegaPerms.items.size} 已授予") }
        item {
            HqGroup {
                // Shizuku channel state comes first: everything below runs through it.
                val (stTitle, stSub, stColor) = when (shizuku.state) {
                    ShizukuManager.State.READY -> Triple("Shizuku 已连接", "下面每一项都会通过 Shizuku 单独执行，并读回真实结果", s.ok)
                    ShizukuManager.State.NEED_PERMISSION -> Triple("Shizuku 等你授权", "点右边，在弹出的 Shizuku 窗口里允许 Omega", s.warn)
                    ShizukuManager.State.NOT_RUNNING -> Triple("Shizuku 没有运行", "打开 Shizuku，用无线调试启动服务后回到这里", s.warn)
                    ShizukuManager.State.NOT_INSTALLED -> Triple("没有安装 Shizuku", "没有 Shizuku 时，下面每一项都可以点进系统页手动打开", s.warn)
                }
                HqRow(stTitle, stSub, icon = Lx.KeyRound, tint = HqTint.Rust, trailing = {
                    when (shizuku.state) {
                        ShizukuManager.State.READY -> Icon(Lx.CircleCheck, null, tint = stColor, modifier = Modifier.size(20.dp))
                        ShizukuManager.State.NEED_PERMISSION -> HqButton("授权", kind = HqButtonKind.SECONDARY) { OmegaForeground.expectSystemDialog(ctx, "Shizuku 授权"); ShizukuManager.requestPermission() }
                        ShizukuManager.State.NOT_RUNNING -> HqButton("打开", kind = HqButtonKind.SECONDARY) { ShizukuManager.openShizukuApp(ctx) }
                        ShizukuManager.State.NOT_INSTALLED -> HqButton("安装", kind = HqButtonKind.SECONDARY) { ShizukuManager.openInstallPage(ctx) }
                    }
                })
                OmegaPerms.items.forEachIndexed { i, item -> PermRow(item, results[item.id], running == item.id, divider = i < OmegaPerms.items.lastIndex, onGrant = { grantOne(item) }) }
            }
        }
        item {
            Row(Modifier.padding(horizontal = Hq.Gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HqButton(if (batch) "正在一项项授权…" else "一项项全部授权", Modifier.weight(1f), icon = Lx.ShieldCheck, enabled = !batch && shizuku.state == ShizukuManager.State.READY) { grantAll() }
                HqButton("重新检查", kind = HqButtonKind.SECONDARY, icon = Lx.Refresh) { refresh() }
            }
        }
        if (OmegaPerms.isColorOs()) {
            item { HqSection("ColorOS 自启动与后台") }
            item {
                HqGroup {
                    HqRow("自启动", "系统自己的开关，Android 接口读不到它的状态。请在列表里打开 Omega", icon = Lx.Zap, tint = HqTint.Amber, value = "需手动") {
                        runCatching { ctx.startActivity(OmegaPerms.colorOsAutostart(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                    HqRow("后台耗电管理", "选「允许完全后台行为」，否则锁屏后任务会被暂停", icon = Lx.BatteryFull, tint = HqTint.Green, value = "需手动", divider = false) {
                        runCatching { ctx.startActivity(OmegaPerms.colorOsBackground(ctx).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    }
                }
            }
        }
        item { HqSection("确认") }
        item {
            androidx.compose.runtime.key(tick) {
                HqGroup {
                    HqRow("付款前确认", "默认开启，付款永远由你决定", toggle = OmegaControl.confirmPayments(ctx), onToggle = { OmegaControl.setFlag(ctx, "confirm_pay", it); tick++ })
                    HqRow("对外发消息前确认", "发消息、发邮件、发帖之前先问你", toggle = OmegaControl.confirmMessages(ctx), onToggle = { OmegaControl.setFlag(ctx, "confirm_msg", it); tick++ })
                    HqRow("其他敏感操作前确认", "删除等不可撤回的操作", toggle = OmegaControl.confirmOther(ctx), onToggle = { OmegaControl.setFlag(ctx, "confirm_other", it); tick++ })
                    HqRow("失败时自动重新规划", "某一步失败后，自动调整剩下的步骤一次", toggle = OmegaControl.flag(ctx, "auto_replan", true), onToggle = { OmegaControl.setFlag(ctx, "auto_replan", it); tick++ }, divider = false)
                }
            }
        }
        item {
            HqAdvanced("高级 · 上限") {
                androidx.compose.runtime.key(tick) {
                    HqGroup {
                        listOf("parallel" to "并行虚拟屏数", "steps" to "单任务步数", "minutes" to "单任务时长（分钟）").forEachIndexed { i, (k, l) ->
                            val v = OmegaControl.cap(ctx, k)
                            HqRow(l, "0 = 不限", value = if (v == 0) "不限" else "$v", divider = i < 2, trailing = {
                                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    HqCircle(Lx.KeyboardArrowDown, "减少", size = 32.dp) { OmegaControl.setCap(ctx, k, v - 1); tick++ }
                                    HqCircle(Lx.KeyboardArrowUp, "增加", size = 32.dp) { OmegaControl.setCap(ctx, k, v + 1); tick++ }
                                }
                            })
                        }
                    }
                }
            }
        }
        item { Text("图片和滑块验证码始终交给你处理，Omega 不会尝试破解。", style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 12.dp)) }
        item {
            Box(Modifier.padding(horizontal = Hq.Gutter)) {
                HqButton("紧急停止所有任务", Modifier.fillMaxWidth(), kind = HqButtonKind.DANGER, icon = Lx.Hand) { haptics.long(); OmegaControl.emergencyStop(ctx); OmegaToast.show("已紧急停止所有任务", OmegaToastData.Tone.BAD) }
            }
        }
    }
}

@Composable
private fun PermRow(item: OmegaPerms.Item, r: OmegaPerms.Result?, busy: Boolean, divider: Boolean, onGrant: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    var rawOpen by remember { mutableStateOf(false) }
    Column {
        Row(Modifier.fillMaxWidth().padding(horizontal = Hq.Gutter, vertical = 11.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                when {
                    busy -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp, color = s.accent2)
                    r?.verdict == OmegaPerms.Verdict.OK -> HqIconTile(Lx.Check, s.ok)
                    r?.verdict == OmegaPerms.Verdict.FAIL -> HqIconTile(Lx.X, s.bad)
                    r?.verdict == OmegaPerms.Verdict.MANUAL -> HqIconTile(Lx.Hand, s.warn)
                    else -> HqIconTile(Lx.CircleDashed, HqTint.Gray)
                }
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(item.title, style = HqType.Row, color = s.ink)
                Text(item.why, style = HqType.Sub, color = s.ink2)
                val line = when {
                    busy -> "正在授权…" to s.accent2
                    r == null -> "正在读取…" to s.ink2
                    r.verdict == OmegaPerms.Verdict.OK -> "✓ 已授予" to s.ok
                    r.verdict == OmegaPerms.Verdict.FAIL -> "✗ ${r.detail}" to s.bad
                    r.verdict == OmegaPerms.Verdict.MANUAL -> "需手动：${item.manualHint}" to s.warn
                    else -> "未授予" to s.ink2
                }
                Text(line.first, style = HqType.Caption.copy(fontWeight = FontWeight.Medium), color = line.second, modifier = Modifier.padding(top = 3.dp))
                if (!r?.raw.isNullOrBlank()) {
                    Text(if (rawOpen) "收起原始输出" else "查看原始输出", style = HqType.Caption, color = s.accent2, modifier = Modifier.padding(top = 4.dp).clickable { rawOpen = !rawOpen })
                    AnimatedVisibility(rawOpen, enter = expandVertically() + fadeIn(), exit = shrinkVertically() + fadeOut()) {
                        Text(r!!.raw.trim(), style = HqType.Mono.copy(color = s.ink2), modifier = Modifier.padding(top = 6.dp).fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(hqFill2(s)).horizontalScroll(rememberScrollState()).padding(10.dp))
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            if (r?.verdict != OmegaPerms.Verdict.OK && !busy) {
                Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (ShizukuManager.isReady() && item.commands(ctx).isNotEmpty()) HqButton("授权", kind = HqButtonKind.SECONDARY, onClick = onGrant)
                    val intent = item.settings(ctx)
                    if (intent != null) Text("系统页 ›", style = HqType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.accent2, modifier = Modifier.clickable {
                        OmegaForeground.expectSystemDialog(ctx, item.title)
                        runCatching { ctx.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }.onFailure {
                            runCatching { ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        }
                    }.padding(vertical = 4.dp))
                }
            }
        }
        if (divider) HqDivider(Hq.Gutter + 42.dp)
    }
}

/**
 * [omegabot 1.0.3] System dialogs Omega itself triggers (runtime permission, Shizuku
 * consent, accessibility / settings pages) must show on the MAIN display in front of
 * Omega, never behind it or on a virtual display. Launches go to display 0 explicitly,
 * and when Omega is in the background it is brought to the front first.
 */
object OmegaForeground {
    @Volatile var lastReason: String? = null

    fun expectSystemDialog(ctx: Context, reason: String) {
        lastReason = reason
        com.omegabot.core.OmegaActivity.log(com.omegabot.core.OmegaActivity.Source.SYSTEM, "打开系统窗口：$reason", why = "Omega 自己请求的系统权限/设置")
    }

    fun mainDisplayOptions(): android.os.Bundle? = runCatching {
        android.app.ActivityOptions.makeBasic().setLaunchDisplayId(android.view.Display.DEFAULT_DISPLAY).toBundle()
    }.getOrNull()

    /** Bring Omega's own activity to the front of the main display. */
    fun bringToFront(ctx: Context, reason: String) {
        lastReason = reason
        val i = Intent(ctx, com.openminis.app.MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or Intent.FLAG_ACTIVITY_SINGLE_TOP)
        runCatching { ctx.startActivity(i, mainDisplayOptions()) }
    }
}

/**
 * App-root host: a runtime-permission request from an agent tool while no chat is
 * open (or while Omega is behind another app) is brought to the main display and
 * launched from here, so the system dialog is always in front of Omega.
 */
@Composable
fun OmegaSystemDialogHost() {
    val ctx = LocalContext.current
    val pending by com.openminis.app.offload.OffloadPermissionManager.pendingAndroidPermission.collectAsState()
    val inlineChats by com.openminis.app.ui.chat.HqInlineApprovals.active.collectAsState()
    val ref = remember { mutableStateOf<Array<String>>(emptyArray()) }
    val launcher = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestMultiplePermissions()) { _ ->
        val perms = ref.value
        com.openminis.app.offload.OffloadPermissionManager.respondToAndroidPermission(perms.isNotEmpty() && perms.any { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED })
    }
    val owner = androidx.compose.ui.platform.LocalLifecycleOwner.current
    LaunchedEffect(pending) {
        // Omega behind another app (or on a locked/other display): bring it to the main display first.
        if (pending != null && !owner.lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) OmegaForeground.bringToFront(ctx, "系统权限")
    }
    LaunchedEffect(pending, inlineChats) {
        val req = pending ?: return@LaunchedEffect
        if (inlineChats > 0) return@LaunchedEffect // an open chat handles it inline
        val perms = req.permissions.toTypedArray()
        if (perms.isNotEmpty() && perms.any { ctx.checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED }) {
            com.openminis.app.offload.OffloadPermissionManager.respondToAndroidPermission(true); return@LaunchedEffect
        }
        OmegaForeground.bringToFront(ctx, "系统权限")
        OmegaForeground.expectSystemDialog(ctx, "系统权限：" + perms.joinToString("、") { it.substringAfterLast('.') })
        ref.value = perms
        runCatching { launcher.launch(perms) }.onFailure { com.openminis.app.offload.OffloadPermissionManager.respondToAndroidPermission(false) }
    }
}
