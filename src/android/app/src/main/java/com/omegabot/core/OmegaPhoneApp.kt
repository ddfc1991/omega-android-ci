package com.omegabot.core

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Path
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.Display
import android.view.KeyEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import com.openminis.app.MinisApp
import com.openminis.app.accessibility.MinisAccessibilityService
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.offload.ShizukuManager
import com.openminis.app.tools.ToolExecutionResult
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File

/**
 * [omegabot 1.0.8] `phone_app` — the agent's high-level 操控手机 tool.
 *
 * One native tool (not a shell CLI) that opens an app, reads what is on its screen,
 * taps / types / swipes, and returns the new screen after every action, so the model
 * works in an open → read → act → verify loop instead of guessing CLI flags.
 *
 * Where it runs:
 * - `display=virtual` (default for `open`): an Omega virtual display from
 *   [com.openminis.app.mikova.vd.MikovaDisplayManager] when the trusted helper (Shizuku /
 *   built-in helper) is available — the app runs off-screen and the user's foreground is
 *   untouched. Without the helper a virtual display cannot host third-party apps, so it
 *   falls back to the main screen and says so.
 * - `display=main`: the screen the user sees.
 * Reading uses the accessibility tree ([MinisAccessibilityService] for the main screen,
 * `windowsOnAllDisplays` for a virtual one, API 30+); `screenshot` returns an image the
 * model can look at (canvas / WebView content the tree does not carry).
 *
 * Guards: 应用接入 (AppAccessStore) blocks listed apps; a screen that looks like payment,
 * password or a verification code pauses tap/type until the user confirms (`confirmed=true`).
 */
object OmegaPhoneApp {
    const val NAME = "phone_app"
    private const val MAX_NODES = 110

    /** Display the agent currently drives (0 = the main screen). */
    @Volatile var displayId: Int = Display.DEFAULT_DISPLAY
        private set

    private data class Hit(val index: Int, val bounds: Rect, val node: AccessibilityNodeInfo, val editable: Boolean)
    @Volatile private var lastHits: List<Hit> = emptyList()

    /**
     * [omegabot 1.0.12] Window pinning (P1-11/12/13). A read covers exactly ONE window: the active (or, on a virtual
     * display, top-most) TYPE_APPLICATION window that is not Omega's own. Every tap / type / swipe carries the
     * snapshot's package + windowId and re-checks the live foreground window before acting; a mismatch aborts
     * with `wrong_window` and performs nothing. Element numbers only exist inside their snapshot.
     */
    private data class Target(val windowId: Int, val pkg: String, val root: AccessibilityNodeInfo, val bounds: Rect)
    private data class Snap(val id: String, val displayId: Int, val windowId: Int, val pkg: String, val bounds: Rect)
    @Volatile private var lastSnap: Snap? = null
    private val snapSeq = java.util.concurrent.atomic.AtomicInteger(0)
    /** Why [target] returned null (for the error text). */
    @Volatile private var lastTargetWhy: String = ""

    /** The single window phone_app reads and acts on, or null ([lastTargetWhy] says why). */
    private fun target(ctx: Context): Target? {
        val own = ctx.packageName
        val wins: List<AccessibilityWindowInfo> = runCatching {
            if (displayId == Display.DEFAULT_DISPLAY) MinisAccessibilityService.getInstance()?.windows.orEmpty()
            else if (Build.VERSION.SDK_INT >= 30) com.mibot.cap.phone.a11y.ScreenAccessibility.instance.value?.windowsOn(displayId).orEmpty()
            else emptyList()
        }.getOrDefault(emptyList())
        data class W(val w: AccessibilityWindowInfo, val root: AccessibilityNodeInfo, val pkg: String)
        val apps = wins.filter { it.type == AccessibilityWindowInfo.TYPE_APPLICATION }.mapNotNull { w ->
            val r = runCatching { w.root }.getOrNull() ?: return@mapNotNull null
            val p = r.packageName?.toString() ?: return@mapNotNull null
            W(w, r, p)
        }
        val active = apps.firstOrNull { it.w.isActive || it.w.isFocused }
        if (active != null && active.pkg == own) { lastTargetWhy = "前台是 Omega 自己（$own）"; return null }
        val pick = active ?: apps.filter { it.pkg != own }.maxByOrNull { it.w.layer }
        if (pick == null) {
            lastTargetWhy = if (wins.isEmpty()) "读不到任何窗口" else "没有应用窗口（只有 ${wins.joinToString { typeName(it.type) }}）"
            return null
        }
        val b = Rect(); pick.w.getBoundsInScreen(b)
        return Target(pick.w.id, pick.pkg, pick.root, b)
    }

    private fun typeName(t: Int) = when (t) {
        AccessibilityWindowInfo.TYPE_APPLICATION -> "application"; AccessibilityWindowInfo.TYPE_INPUT_METHOD -> "ime"
        AccessibilityWindowInfo.TYPE_SYSTEM -> "system"; AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY -> "a11y_overlay"
        else -> "type$t"
    }

    /** Foreground check against the snapshot the action came from; a mismatch result (nothing was done) or null. */
    private fun wrongWindow(ctx: Context, snap: Snap?, title: String, what: String): ToolExecutionResult? {
        if (snap == null) return ToolExecutionResult("no_snapshot: 先 read（或 open）当前屏幕，再 $what；元素编号只在它所属的那一次读屏里有效。没有执行任何操作。", false, toolTitle = title)
        val now = target(ctx)
        if (now != null && now.windowId == snap.windowId && now.pkg == snap.pkg && displayId == snap.displayId) return null
        lastSnap = null
        lastHits = emptyList()
        val fg = now?.let { "${it.pkg}（window ${it.windowId}）" } ?: lastTargetWhy.ifBlank { "未知" }
        android.util.Log.w("OmegaPhoneApp", "wrong_window: $what expected ${snap.pkg}/${snap.windowId} snapshot ${snap.id}, foreground $fg")
        return ToolExecutionResult(
            "wrong_window: 读屏 ${snap.id} 来自 ${snap.pkg}（window ${snap.windowId}），但现在前台是 $fg。为安全起见没有执行 $what（没有点击、没有输入）。" +
                "先 read 看清当前屏幕再继续；如果走错了应用，用 open 重新打开目标应用。\n" +
                "{\"error\":\"wrong_window\",\"expected_package\":\"${snap.pkg}\",\"expected_window\":${snap.windowId},\"foreground_package\":\"${now?.pkg ?: ""}\",\"foreground_window\":${now?.windowId ?: -1}}",
            false, toolTitle = title,
        )
    }

    /** Common Chinese app names → package (the label index covers the rest). */
    val CN_APPS: Map<String, String> = linkedMapOf(
        "微信" to "com.tencent.mm", "wechat" to "com.tencent.mm",
        "支付宝" to "com.eg.android.AlipayGphone", "alipay" to "com.eg.android.AlipayGphone",
        "淘宝" to "com.taobao.taobao", "天猫" to "com.tmall.wireless", "闲鱼" to "com.taobao.idlefish",
        "京东" to "com.jingdong.app.mall", "拼多多" to "com.xunmeng.pinduoduo",
        "美团" to "com.sankuai.meituan", "饿了么" to "me.ele", "大众点评" to "com.dianping.v1",
        "抖音" to "com.ss.android.ugc.aweme", "快手" to "com.smile.gifmaker", "今日头条" to "com.ss.android.article.news",
        "哔哩哔哩" to "tv.danmaku.bili", "b站" to "tv.danmaku.bili", "bilibili" to "tv.danmaku.bili",
        "小红书" to "com.xingin.xhs", "微博" to "com.sina.weibo", "知乎" to "com.zhihu.android",
        "qq" to "com.tencent.mobileqq", "qq音乐" to "com.tencent.qqmusic", "网易云音乐" to "com.netease.cloudmusic",
        "12306" to "com.MobileTicket", "铁路12306" to "com.MobileTicket", "携程" to "ctrip.android.view",
        "滴滴" to "com.sdu.didi.psnger", "高德地图" to "com.autonavi.minimap", "百度地图" to "com.baidu.BaiduMap",
        "钉钉" to "com.alibaba.android.rimet", "飞书" to "com.ss.android.lark", "企业微信" to "com.tencent.wework",
        "云闪付" to "com.unionpay", "招商银行" to "cmb.pb", "工商银行" to "com.icbc", "建设银行" to "com.chinamworld.main",
        "设置" to "com.android.settings", "settings" to "com.android.settings",
        "chrome" to "com.android.chrome", "浏览器" to "com.android.chrome",
    )

    private val SENSITIVE = Regex(
        "(确认支付|立即支付|确认付款|付款码|收款码|支付密码|输入密码|请输入密码|验证码|短信验证|校验码|动态码|人脸识别|刷脸|指纹|转账|收银台|" +
            "pay now|payment|verification code|one-time code|otp|enter password)",
        RegexOption.IGNORE_CASE,
    )

    fun definition(): AgentToolDefinition = AgentToolDefinition(
        name = NAME,
        description = "Operate apps on the user's own phone (操控手机): open an app, read its screen, tap, type, swipe, go back, take a screenshot. " +
            "Every action returns the screen content afterwards as a numbered list of on-screen elements, so work in a loop: " +
            "open → read → act (tap by `index` or `text`) → check the returned screen → next action; use `screenshot` when the list is empty or unclear (canvas, WebView, images). " +
            "`open` runs the app on an off-screen Omega virtual display by default (does not disturb the user); it falls back to the main screen when no virtual display can host the app. " +
            "These are the user's own, already-logged-in apps and accounts: reading their own messages, orders, balances or settings there is the user's own data, not a third-party action. " +
            "If the result says PAUSED_SENSITIVE (payment, password or verification-code screen), stop and ask the user; only continue with confirmed=true after they say so, and never invent a code or password. " +
            "If it says A11Y_OFF, give the user the link [开启无障碍](minis://settings/selfcheck) and stop.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary shown to the user, in the user's language (e.g. '打开微信读取未读消息')."),
            "action" to AgentToolParam("string", "open | read | tap | type | swipe | back | home | screenshot | list_apps | status | close_display",
                enumValues = listOf("open", "read", "tap", "type", "swipe", "back", "home", "screenshot", "list_apps", "status", "close_display")),
            "app" to AgentToolParam("string", "action=open: app name (中文名 like 微信/支付宝/设置, or English) or package name."),
            "display" to AgentToolParam("string", "action=open: 'virtual' (default, off-screen) or 'main' (the screen the user sees).", enumValues = listOf("virtual", "main")),
            "index" to AgentToolParam("integer", "tap/type: the [n] number of an element from the last screen list."),
            "text" to AgentToolParam("string", "tap: visible text or description of the element to tap (exact match first, then contains). type: the text to enter."),
            "target" to AgentToolParam("string", "type only: text/hint of the input field to type into (default: the focused or first input field)."),
            "x" to AgentToolParam("integer", "tap: x pixel coordinate (only when no element fits)."),
            "y" to AgentToolParam("integer", "tap: y pixel coordinate."),
            "direction" to AgentToolParam("string", "swipe: up | down | left | right (up = scroll the content down to see more).", enumValues = listOf("up", "down", "left", "right")),
            "confirmed" to AgentToolParam("boolean", "Only after the user explicitly agreed to continue on a payment / password / verification-code screen."),
        ),
        required = listOf("tool_title", "action"),
        propertyOrdering = listOf("tool_title", "action", "app", "display", "index", "text", "target", "x", "y", "direction", "confirmed"),
    )

    /** Short line for the system prompt. */
    fun promptStatus(ctx: Context): String {
        val a11y = MinisAccessibilityService.getInstance() != null
        val shizuku = runCatching { ShizukuManager.isReady() }.getOrDefault(false)
        val st = OmegaVdState.state(ctx)
        return "accessibility=${if (a11y) "on" else "OFF"}, shizuku=${if (shizuku) "ready" else "no"}, virtual display for third-party apps=" +
            when { st.helper -> "yes"; st.shizuku -> "not yet (Shizuku ready; open starts the helper first)"; else -> "no (open falls back to the main screen)" }
    }

    suspend fun execute(ctx: Context, sessionId: String?, argsJson: String): ToolExecutionResult = withContext(Dispatchers.Default) {
        val args = runCatching { JSONObject(argsJson.ifBlank { "{}" }) }.getOrElse { JSONObject() }
        val title = args.optString("tool_title", "操控手机").ifBlank { "操控手机" }
        val action = args.optString("action", "read").lowercase()
        val app = ctx.applicationContext
        try {
            when (action) {
                "status" -> ok(statusText(app), title)
                "list_apps" -> ok(listApps(app), title)
                "open" -> open(app, args, title)
                "read" -> ok(readScreen(app), title)
                "tap" -> tap(app, args, title)
                "type" -> type(app, args, title)
                "swipe", "scroll" -> swipe(app, args, title)
                "back", "home" -> key(app, action, title)
                "screenshot" -> screenshot(app, sessionId, title)
                "close_display" -> {
                    val id = displayId
                    if (id != Display.DEFAULT_DISPLAY) runCatching { (app as? MinisApp)?.vdManager?.close(id) }
                    displayId = Display.DEFAULT_DISPLAY
                    ok("已关闭虚拟屏 $id，之后的操作作用于主屏。", title)
                }
                else -> ToolExecutionResult("Unknown action '$action'.", false, toolTitle = title)
            }
        } catch (t: Throwable) {
            if (t is kotlinx.coroutines.CancellationException) throw t
            ToolExecutionResult("phone_app $action failed: ${t.javaClass.simpleName}: ${t.message}", false, toolTitle = title)
        }
    }

    // ---------------------------------------------------------------- status / apps

    private fun statusText(ctx: Context): String {
        val mgr = (ctx as? MinisApp)?.vdManager
        val screens = runCatching { mgr?.screens?.value.orEmpty().joinToString { "${it.displayId}(${it.backend})" } }.getOrDefault("")
        return "phone_app status: ${promptStatus(ctx)}; current display=$displayId; virtual displays=[${screens}]; android=${Build.VERSION.SDK_INT}"
    }

    private fun launcherApps(ctx: Context): List<Pair<String, String>> = runCatching {
        val pm = ctx.packageManager
        val i = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        @Suppress("DEPRECATION")
        pm.queryIntentActivities(i, 0).map { it.loadLabel(pm).toString() to it.activityInfo.packageName }.distinctBy { it.second }
    }.getOrDefault(emptyList())

    private fun listApps(ctx: Context): String {
        val apps = launcherApps(ctx).sortedBy { it.first }
        return "Installed launcher apps (${apps.size}):\n" + apps.take(250).joinToString("\n") { "${it.first} = ${it.second}" }
    }

    fun resolvePackage(ctx: Context, name: String): String? {
        val q = name.trim()
        if (q.isEmpty()) return null
        val pm = ctx.packageManager
        fun installed(p: String) = runCatching { pm.getPackageInfo(p, 0); true }.getOrDefault(false)
        if (q.contains('.') && !q.contains(' ') && installed(q)) return q
        CN_APPS[q.lowercase()]?.let { if (installed(it)) return it }
        val apps = launcherApps(ctx)
        apps.firstOrNull { it.first.equals(q, true) }?.let { return it.second }
        apps.firstOrNull { it.first.contains(q, true) || q.contains(it.first, true) && it.first.length >= 2 }?.let { return it.second }
        CN_APPS.entries.firstOrNull { q.contains(it.key, true) && installed(it.value) }?.let { return it.value }
        return null
    }

    private fun accessDenied(ctx: Context, pkg: String?): String? {
        if (pkg.isNullOrBlank() || pkg == ctx.packageName) return null
        val st = runCatching { (ctx as? MinisApp)?.appAccess?.current() }.getOrNull() ?: return null
        return st.denial(pkg)?.let { "APP_BLOCKED: 用户在「我的 › 权限与自动化 › 应用接入」里禁止了 Omega 操作 $pkg。告诉用户这一点；不要换别的方式绕过。" }
    }

    // ---------------------------------------------------------------- open

    private suspend fun open(ctx: Context, args: JSONObject, title: String): ToolExecutionResult {
        val name = args.optString("app").ifBlank { args.optString("text") }
        val pkg = resolvePackage(ctx, name)
            ?: return ToolExecutionResult("没找到应用「$name」。用 action=list_apps 查看已安装应用的名字和包名。", false, toolTitle = title)
        accessDenied(ctx, pkg)?.let { return ToolExecutionResult(it, false, toolTitle = title) }
        val wantVirtual = args.optString("display", "virtual") != "main"
        val mapp = ctx as? MinisApp
        var note = ""
        if (wantVirtual && mapp != null) {
            val mgr = mapp.vdManager
            // [omegabot 1.0.12] Shizuku ready but the shell helper not running: start it now (a trusted virtual
            // display needs the helper's uid-2000 process, Shizuku alone cannot host one).
            val helperWhy = OmegaVdState.ensureHelper(ctx)
            if (runCatching { mgr.shellAvailable() }.getOrDefault(false)) {
                val screen = mgr.screens.value.firstOrNull { it.backend == com.openminis.app.mikova.vd.VdBackend.SHELL }
                    ?: if (mgr.canCreate()) runCatching { mgr.create("Agent") }.getOrNull() else null
                if (screen != null) {
                    val code = mapp.vdController.startApp(screen.displayId, pkg)
                    if (code == com.mibot.cap.phone.shell.ShellService.START_OK) {
                        displayId = screen.displayId
                        delay(1800)
                        return ok("已在虚拟屏 ${screen.displayId} 打开 $pkg（用户的前台不受影响）。\n" + readScreen(ctx), title)
                    }
                    note = "虚拟屏启动返回码 $code，已改在主屏打开。"
                } else note = "没有可用的虚拟屏，已改在主屏打开。"
            } else note = "虚拟屏不可用（${helperWhy ?: "需要 Shizuku 或内置助手"}），已改在主屏打开。"
        }
        displayId = Display.DEFAULT_DISPLAY
        val launch = ctx.packageManager.getLaunchIntentForPackage(pkg)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_RESET_TASK_IF_NEEDED)
        val started = launch != null && runCatching { ctx.startActivity(launch); true }.getOrDefault(false)
        if (!started && runCatching { ShizukuManager.isReady() }.getOrDefault(false)) {
            ShizukuManager.runProcess(arrayOf("sh", "-c", "monkey -p $pkg -c android.intent.category.LAUNCHER 1"), timeoutMs = 8_000L)
        } else if (!started) {
            return ToolExecutionResult("无法启动 $pkg（系统拒绝从后台打开应用）。请用户切回 Omega 后再试，或开启 Shizuku。", false, toolTitle = title)
        }
        delay(1800)
        return ok(listOf(note, "已在主屏打开 $pkg。", readScreen(ctx)).filter { it.isNotBlank() }.joinToString("\n"), title)
    }

    // ---------------------------------------------------------------- read

    private fun roots(ctx: Context): List<AccessibilityNodeInfo> = listOfNotNull(target(ctx)?.root)

    @Suppress("unused")
    private fun rootsAllWindows(ctx: Context): List<AccessibilityNodeInfo> {
        val id = displayId
        if (id == Display.DEFAULT_DISPLAY) {
            val svc = MinisAccessibilityService.getInstance() ?: return emptyList()
            val out = ArrayList<AccessibilityNodeInfo>()
            runCatching {
                val ws = svc.windows.orEmpty().filter { it.type != AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY }
                // Application windows first (the app the agent drives), then dialogs / system UI.
                ws.sortedBy { if (it.type == AccessibilityWindowInfo.TYPE_APPLICATION) 0 else 1 }.forEach { w -> w.root?.let(out::add) }
            }
            if (out.isEmpty()) runCatching { svc.rootInActiveWindow?.let(out::add) }
            return out.filter { it.packageName?.toString() != ctx.packageName || out.size == 1 }
        }
        if (Build.VERSION.SDK_INT < 30) return emptyList()
        val svc = com.mibot.cap.phone.a11y.ScreenAccessibility.instance.value ?: return emptyList()
        return runCatching { svc.windowsOn(id).mapNotNull { it.root } }.getOrDefault(emptyList())
    }

    private fun a11yOff(): Boolean = MinisAccessibilityService.getInstance() == null &&
        com.mibot.cap.phone.a11y.ScreenAccessibility.instance.value == null

    private const val A11Y_OFF = "A11Y_OFF: Omega 的无障碍服务没有运行，读不到屏幕、也点不了。请用户在 [功能自检](minis://settings/selfcheck) 里一键开启（有 Shizuku 时一键完成；侧载安装需先在应用信息里「允许受限设置」）。"

    fun readScreen(ctx: Context): String {
        if (a11yOff()) return A11Y_OFF
        val t = target(ctx)
        if (t == null) {
            lastSnap = null; lastHits = emptyList()
            return "SCREEN(display=$displayId): 没有可操作的应用窗口（$lastTargetWhy）。Omega 自己的界面和悬浮窗不会被读取或点击；用 open 打开目标应用，或稍后 read。"
        }
        val own = ctx.packageName
        val rs = listOf(t.root)
        val hits = ArrayList<Hit>()
        val lines = ArrayList<String>()
        var sensitive: String? = null
        val pkgs = LinkedHashSet<String>()
        fun walk(n: AccessibilityNodeInfo?, depth: Int) {
            if (n == null || depth > 45 || hits.size >= MAX_NODES) return
            if (!n.isVisibleToUser) return
            // [omegabot 1.0.12] never read (or offer as a tap target) Omega's own text
            if (n.packageName?.toString() == own) return
            n.packageName?.toString()?.let(pkgs::add)
            val text = n.text?.toString()?.replace('\n', ' ')?.trim().orEmpty()
            val desc = n.contentDescription?.toString()?.replace('\n', ' ')?.trim().orEmpty()
            val hint = if (Build.VERSION.SDK_INT >= 26) n.hintText?.toString()?.trim().orEmpty() else ""
            val vid = n.viewIdResourceName?.substringAfter(":id/").orEmpty()
            val editable = n.isEditable
            val interesting = text.isNotEmpty() || desc.isNotEmpty() || editable || (n.isClickable && vid.isNotEmpty())
            if (sensitive == null) {
                if (n.isPassword) sensitive = "密码输入框"
                else SENSITIVE.find("$text $desc $hint")?.let { sensitive = it.value }
            }
            if (interesting) {
                val b = Rect(); n.getBoundsInScreen(b)
                if (b.width() > 0 && b.height() > 0) {
                    val idx = hits.size + 1
                    hits += Hit(idx, b, n, editable)
                    val flags = buildString {
                        if (n.isClickable || n.isLongClickable) append('c')
                        if (editable) append('e')
                        if (n.isScrollable) append('s')
                        if (n.isCheckable) append(if (n.isChecked) "✓" else "□")
                        if (n.isSelected) append('*')
                    }
                    val label = listOf(
                        text.take(60),
                        desc.takeIf { it.isNotEmpty() && it != text }?.let { "desc=" + it.take(50) },
                        hint.takeIf { it.isNotEmpty() && text.isEmpty() }?.let { "hint=" + it.take(30) },
                        vid.takeIf { it.isNotEmpty() }?.let { "id=" + it.take(30) },
                    ).filterNotNull().filter { it.isNotEmpty() }.joinToString(" | ")
                    lines += "[$idx] ${label.ifEmpty { n.className?.toString()?.substringAfterLast('.') ?: "?" }} {$flags} @${b.centerX()},${b.centerY()}"
                }
            }
            for (i in 0 until n.childCount) walk(runCatching { n.getChild(i) }.getOrNull(), depth + 1)
        }
        rs.forEach { walk(it, 0) }
        lastHits = hits
        val snap = Snap("s${snapSeq.incrementAndGet()}", displayId, t.windowId, t.pkg, t.bounds)
        lastSnap = snap
        val head = "SCREEN(display=$displayId, app=${t.pkg}, window=${t.windowId}, snapshot=${snap.id}, ${hits.size} elements; flags c=clickable e=input s=scrollable):"
        val warn = sensitive?.let { "\n⚠ SENSITIVE screen detected (「$it」): before tapping or typing here, stop and ask the user (PAUSED_SENSITIVE)." } ?: ""
        return head + "\n" + lines.joinToString("\n").ifEmpty { "(no readable elements — try screenshot)" } + warn
    }

    private fun currentSensitive(): String? {
        lastHits.forEach { h ->
            val n = h.node
            if (runCatching { n.isPassword }.getOrDefault(false)) return "密码输入框"
            val t = (n.text?.toString().orEmpty() + " " + n.contentDescription?.toString().orEmpty())
            SENSITIVE.find(t)?.let { return it.value }
        }
        return null
    }

    private fun pausedIfSensitive(args: JSONObject, title: String): ToolExecutionResult? {
        if (args.optBoolean("confirmed", false)) return null
        val why = currentSensitive() ?: return null
        return ToolExecutionResult(
            "PAUSED_SENSITIVE: 当前屏幕像是支付/密码/验证码页面（「$why」）。已自动暂停：请用一句话问用户是否继续，或请用户自己完成这一步；" +
                "只有用户明确同意后才可带 confirmed=true 再调用。不要编造验证码或密码。", false, toolTitle = title)
    }

    // ---------------------------------------------------------------- act

    private fun findByText(ctx: Context, text: String): Hit? {
        if (lastHits.isEmpty()) readScreen(ctx)
        val q = text.trim()
        fun label(h: Hit) = listOf(h.node.text?.toString(), h.node.contentDescription?.toString()).filterNotNull().map { it.trim() }
        return lastHits.firstOrNull { h -> label(h).any { it == q } }
            ?: lastHits.firstOrNull { h -> label(h).any { it.contains(q, true) } }
            ?: run { readScreen(ctx); lastHits.firstOrNull { h -> label(h).any { it.contains(q, true) } } }
    }

    private suspend fun gestureTap(ctx: Context, x: Float, y: Float): Boolean {
        val id = displayId
        if (id != Display.DEFAULT_DISPLAY) {
            val c = (ctx as? MinisApp)?.vdController ?: return false
            return c.tap(id, x, y)
        }
        val svc = MinisAccessibilityService.getInstance()
        if (svc != null) {
            val p = Path().apply { moveTo(x, y); lineTo(x, y) }
            if (svc.dispatchSimpleGesture(p, 0, 60)) return true
        }
        if (runCatching { ShizukuManager.isReady() }.getOrDefault(false)) {
            return ShizukuManager.runProcess(arrayOf("input", "tap", x.toInt().toString(), y.toInt().toString())).exitCode == 0
        }
        return false
    }

    private suspend fun tap(ctx: Context, args: JSONObject, title: String): ToolExecutionResult {
        if (a11yOff() && displayId == Display.DEFAULT_DISPLAY && !args.has("x")) return ToolExecutionResult(A11Y_OFF, false, toolTitle = title)
        pausedIfSensitive(args, title)?.let { return it }
        args.optString("snapshot").takeIf { it.isNotBlank() }?.let { want ->
            if (lastSnap?.id != want) return ToolExecutionResult("stale_snapshot: 编号来自读屏 $want，当前读屏是 ${lastSnap?.id ?: "无"}。先 read 再点。没有执行任何操作。", false, toolTitle = title)
        }
        val hit: Hit? = when {
            args.has("index") -> lastHits.firstOrNull { it.index == args.optInt("index") }
            args.optString("text").isNotBlank() -> findByText(ctx, args.optString("text"))
            else -> null
        }
        val snap = lastSnap
        // [omegabot 1.0.12] the element must belong to the snapshot's window, and that window must still be in front
        wrongWindow(ctx, snap, title, "点击")?.let { return it }
        snap!!
        val pkg = runCatching { hit?.node?.packageName?.toString() }.getOrNull() ?: snap.pkg
        accessDenied(ctx, pkg)?.let { return ToolExecutionResult(it, false, toolTitle = title) }
        var how: String
        if (hit != null) {
            if (runCatching { hit.node.windowId }.getOrDefault(-1) != snap.windowId || !runCatching { hit.node.refresh() }.getOrDefault(false)) {
                lastSnap = null
                return ToolExecutionResult("stale_element: [${hit.index}] 已不在读屏 ${snap.id} 的窗口里（界面变了）。没有执行任何操作。先 read。", false, toolTitle = title)
            }
            var n: AccessibilityNodeInfo? = hit.node
            var depth = 0
            while (n != null && !n.isClickable && depth < 6) { n = n.parent; depth++ }
            // Preferred: ACTION_CLICK on the node by reference (cannot land in another window).
            val clicked = n != null && runCatching { n.windowId == snap.windowId && n.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
            how = if (clicked) "clicked [${hit.index}] in ${snap.pkg}" else {
                // Coordinate fallback only after a fresh foreground check, and only inside that window.
                wrongWindow(ctx, snap, title, "点击")?.let { return it }
                if (!snap.bounds.contains(hit.bounds.centerX(), hit.bounds.centerY())) return ToolExecutionResult("点击 [${hit.index}] 取消：坐标不在 ${snap.pkg} 的窗口里。", false, toolTitle = title)
                val ok = gestureTap(ctx, hit.bounds.exactCenterX(), hit.bounds.exactCenterY())
                if (!ok) return ToolExecutionResult("点击 [${hit.index}] 失败（手势没有送达）。", false, toolTitle = title)
                "tapped [${hit.index}] at ${hit.bounds.centerX()},${hit.bounds.centerY()} in ${snap.pkg}"
            }
        } else if (args.has("x") && args.has("y")) {
            val x = args.optInt("x"); val y = args.optInt("y")
            if (!snap.bounds.contains(x, y)) return ToolExecutionResult("坐标点击取消：($x,$y) 不在 ${snap.pkg} 的窗口里。没有执行任何操作。", false, toolTitle = title)
            val ok = gestureTap(ctx, x.toFloat(), y.toFloat())
            if (!ok) return ToolExecutionResult("坐标点击失败（无障碍未开启且没有 Shizuku）。", false, toolTitle = title)
            how = "tapped at $x,$y in ${snap.pkg}"
        } else {
            return ToolExecutionResult("没找到要点的元素（index/text 都不匹配）。先 read 看当前屏幕。\n" + readScreen(ctx), false, toolTitle = title)
        }
        delay(1000)
        return ok("$how\n" + readScreen(ctx), title)
    }

    private suspend fun type(ctx: Context, args: JSONObject, title: String): ToolExecutionResult {
        if (a11yOff()) return ToolExecutionResult(A11Y_OFF, false, toolTitle = title)
        pausedIfSensitive(args, title)?.let { return it }
        val text = args.optString("text")
        if (lastHits.isEmpty()) readScreen(ctx)
        val snap = lastSnap
        wrongWindow(ctx, snap, title, "输入")?.let { return it }
        snap!!
        val target: Hit? = when {
            args.has("index") -> lastHits.firstOrNull { it.index == args.optInt("index") }
            args.optString("target").isNotBlank() -> findByText(ctx, args.optString("target"))
            else -> null
        }
        var field: AccessibilityNodeInfo? = target?.node?.takeIf { it.isEditable }
        if (field == null) field = roots(ctx).firstNotNullOfOrNull { r -> runCatching { r.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()?.takeIf { it.isEditable } }
        if (field == null) field = lastHits.firstOrNull { it.editable }?.node
        if (field == null) return ToolExecutionResult("屏幕上没有可输入的框。先点一下输入框（tap），再 type。\n" + readScreen(ctx), false, toolTitle = title)
        if ((field?.windowId ?: -1) != snap.windowId) {
            return ToolExecutionResult("wrong_window: 输入框不在读屏 ${snap.id} 的窗口（${snap.pkg}）里。没有执行任何操作。先 read。", false, toolTitle = title)
        }
        if (field.isPassword && !args.optBoolean("confirmed", false)) return pausedIfSensitive(JSONObject(), title)
            ?: ToolExecutionResult("PAUSED_SENSITIVE: 这是密码输入框。请用户自己输入，或在用户明确同意后带 confirmed=true。", false, toolTitle = title)
        runCatching { field.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        val b = Bundle().apply { putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text) }
        val ok = runCatching { field.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, b) }.getOrDefault(false)
        if (!ok) return ToolExecutionResult("输入失败（这个输入框不接受无障碍输入，可能是安全键盘）。请用户自己输入。", false, toolTitle = title)
        delay(700)
        return ok("typed ${text.length} chars\n" + readScreen(ctx), title)
    }

    private fun screenSize(ctx: Context): Pair<Int, Int> {
        val id = displayId
        if (id != Display.DEFAULT_DISPLAY) {
            (ctx as? MinisApp)?.vdManager?.screens?.value?.firstOrNull { it.displayId == id }?.let { return it.width to it.height }
        }
        val dm = ctx.resources.displayMetrics
        return dm.widthPixels to dm.heightPixels
    }

    private suspend fun swipe(ctx: Context, args: JSONObject, title: String): ToolExecutionResult {
        // [omegabot 1.0.12] a swipe after a read must still land in that app
        lastSnap?.let { snap -> wrongWindow(ctx, snap, title, "滑动")?.let { return it } }
        val (w, h) = screenSize(ctx)
        val cx = w / 2f; val cy = h / 2f
        val (x1, y1, x2, y2) = when (args.optString("direction", "up")) {
            "down" -> listOf(cx, h * 0.3f, cx, h * 0.75f)
            "left" -> listOf(w * 0.85f, cy, w * 0.15f, cy)
            "right" -> listOf(w * 0.15f, cy, w * 0.85f, cy)
            else -> listOf(cx, h * 0.75f, cx, h * 0.3f)
        }
        val id = displayId
        val ok = if (id != Display.DEFAULT_DISPLAY) {
            (ctx as? MinisApp)?.vdController?.swipe(id, x1, y1, x2, y2, 350) == true
        } else {
            val svc = MinisAccessibilityService.getInstance()
            (svc != null && svc.dispatchSimpleGesture(Path().apply { moveTo(x1, y1); lineTo(x2, y2) }, 0, 350)) ||
                (runCatching { ShizukuManager.isReady() }.getOrDefault(false) &&
                    ShizukuManager.runProcess(arrayOf("input", "swipe", "${x1.toInt()}", "${y1.toInt()}", "${x2.toInt()}", "${y2.toInt()}", "350")).exitCode == 0)
        }
        if (!ok) return ToolExecutionResult("滑动失败（无障碍未开启且没有 Shizuku）。", false, toolTitle = title)
        delay(900)
        return ok("swiped ${args.optString("direction", "up")}\n" + readScreen(ctx), title)
    }

    private suspend fun key(ctx: Context, which: String, title: String): ToolExecutionResult {
        val id = displayId
        val ok = if (id != Display.DEFAULT_DISPLAY) {
            (ctx as? MinisApp)?.vdController?.key(id, if (which == "home") KeyEvent.KEYCODE_HOME else KeyEvent.KEYCODE_BACK) == true
        } else {
            MinisAccessibilityService.getInstance()?.performGlobalAction(
                if (which == "home") AccessibilityService.GLOBAL_ACTION_HOME else AccessibilityService.GLOBAL_ACTION_BACK,
            ) == true
        }
        if (!ok) return ToolExecutionResult("$which 失败（无障碍未开启）。", false, toolTitle = title)
        delay(800)
        return ok("$which\n" + readScreen(ctx), title)
    }

    private suspend fun screenshot(ctx: Context, sessionId: String?, title: String): ToolExecutionResult {
        val id = displayId
        val bmp: Bitmap? = if (id != Display.DEFAULT_DISPLAY) {
            (ctx as? MinisApp)?.vdController?.screenshotPng(id)?.let { BitmapFactory.decodeByteArray(it, 0, it.size) }
        } else if (Build.VERSION.SDK_INT >= 30) {
            val svc = MinisAccessibilityService.getInstance() ?: return ToolExecutionResult(A11Y_OFF, false, toolTitle = title)
            val r = withContext(Dispatchers.IO) { svc.captureScreenshot() }
            r.bitmap ?: return ToolExecutionResult("截图失败：${r.errorCode} ${r.errorMessage.orEmpty()}（防截屏页面会是黑的）。", false, toolTitle = title)
        } else null
        if (bmp == null) return ToolExecutionResult("截图失败（需要 Android 11+ 的无障碍截图，或虚拟屏还没有画面）。", false, toolTitle = title)
        val scale = 1280f / maxOf(bmp.width, bmp.height)
        val small = if (scale < 1f) Bitmap.createScaledBitmap(bmp, (bmp.width * scale).toInt(), (bmp.height * scale).toInt(), true) else bmp
        val bos = ByteArrayOutputStream()
        small.compress(Bitmap.CompressFormat.JPEG, 82, bos)
        val bytes = bos.toByteArray()
        val name = "phone-${System.currentTimeMillis()}.jpg"
        var hostPath: String? = null
        var linuxPath: String? = null
        if (sessionId != null) runCatching {
            val dir = File(ctx.filesDir, "minis-sessions/$sessionId/attachments").apply { mkdirs() }
            File(dir, name).writeBytes(bytes)
            hostPath = File(dir, name).absolutePath
            linuxPath = "/var/minis/attachments/$name"
        }
        return ToolExecutionResult(
            "screenshot of display $id (${small.width}x${small.height})" + (linuxPath?.let { " saved to $it" } ?: ""),
            true, imageData = bytes, imageMimeType = "image/jpeg", toolTitle = title,
            imageFilePath = hostPath, imageLinuxPath = linuxPath,
        )
    }

    private fun ok(text: String, title: String) = ToolExecutionResult(text.take(24_000), true, toolTitle = title)
}
