package com.omegabot.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.launch

/**
 * [omegabot 1.0.3] Human handoff for verification / blocking screens.
 *
 * After each phone action (and before the stall breaker re-plans) the visible
 * window text on every display is scanned for captcha / slider / SMS code /
 * login confirm / 实名 / payment / system permission screens. A hit pauses the
 * agent on the tool call it is in, posts a heads-up notification
 * 「需要你来验证：<应用> · <类型>」 and shows the in-app handoff sheet with a live,
 * touchable mirror of that display. The agent continues only after the user
 * taps 继续 (re-checked) or stops on 取消任务. Image / slider captchas are never
 * solved automatically (standing user rule).
 */
object OmegaHandoff {
    enum class Kind(val label: String) {
        CAPTCHA("图形/滑块验证"), CODE("短信/邮箱验证码"), LOGIN("登录确认"), REALNAME("实名/人脸"),
        PAYMENT("付款确认"), PERMISSION("系统权限弹窗"), CONFIRM("确认弹窗"), DEBUG("演示")
    }

    enum class Outcome { CONTINUE, CANCEL, TIMEOUT }

    data class Request(
        val id: Long = System.nanoTime(),
        val kind: Kind,
        val app: String,
        val pkg: String?,
        val display: Int,
        val evidence: String,
        val sessionId: String? = null,
        val answer: CompletableDeferred<Outcome> = CompletableDeferred(),
    )

    private val _pending = MutableStateFlow<Request?>(null)
    val pending: StateFlow<Request?> = _pending.asStateFlow()
    /** Last 4–8 digit code seen in a notification, offered for one-tap fill. */
    private val _code = MutableStateFlow<Pair<String, Long>?>(null)
    val code: StateFlow<Pair<String, Long>?> = _code.asStateFlow()

    @Volatile private var lastSignature: String? = null
    @Volatile private var lastResolvedAt = 0L
    private const val CH = "omega_handoff"
    private const val NOTIF_ID = 7_103

    // ───────── detection ─────────

    private val rules: List<Pair<Kind, Regex>> = listOf(
        Kind.CAPTCHA to Regex("(拖动滑块|向右滑动|滑动验证|拼图|请完成(安全)?验证|人机验证|安全验证|点击.{0,6}按顺序|图形验证码|captcha|geetest|i'?m not a robot|verify you are human)", RegexOption.IGNORE_CASE),
        Kind.CODE to Regex("(输入(短信)?验证码|短信验证码|邮箱验证码|动态码|校验码|验证码已发送|enter (the )?(verification )?code)", RegexOption.IGNORE_CASE),
        Kind.LOGIN to Regex("(登录确认|确认登录|扫码登录|设备验证|新设备登录|身份验证|two-step|2-step verification)", RegexOption.IGNORE_CASE),
        Kind.REALNAME to Regex("(实名认证|实名验证|人脸识别|刷脸|活体检测)"),
        Kind.PAYMENT to Regex("(输入支付密码|确认付款|确认支付|立即支付|指纹支付|支付密码)"),
    )
    private val permissionPkgs = setOf("com.android.permissioncontroller", "com.google.android.permissioncontroller", "com.android.packageinstaller")

    data class Hit(val kind: Kind, val pkg: String?, val display: Int, val evidence: String)

    /** Scan the visible windows (all displays on API 30+). Cheap: text only, capped node count. */
    fun scan(): Hit? {
        val svc = com.openminis.app.accessibility.MinisAccessibilityService.getInstance() ?: return null
        val windows = mutableListOf<Pair<Int, AccessibilityWindowInfo>>()
        runCatching {
            if (Build.VERSION.SDK_INT >= 30) {
                val all = svc.windowsOnAllDisplays
                for (i in 0 until all.size()) { val d = all.keyAt(i); all.valueAt(i).forEach { windows += d to it } }
            } else svc.windows.forEach { windows += 0 to it }
        }
        val roots = windows.mapNotNull { (d, w) -> w.root?.let { Triple(d, it, w.type) } }
            .ifEmpty { listOfNotNull(svc.rootInActiveWindow?.let { Triple(0, it, AccessibilityWindowInfo.TYPE_APPLICATION) }) }
        for ((display, root, type) in roots) {
            val pkg = root.packageName?.toString()
            if (pkg == svc.packageName) continue
            if (pkg != null && pkg in permissionPkgs) return Hit(Kind.PERMISSION, pkg, display, "系统权限弹窗")
            val text = StringBuilder()
            collect(root, text, intArrayOf(0))
            val t = text.toString()
            for ((kind, rx) in rules) {
                val m = rx.find(t) ?: continue
                if (kind == Kind.PAYMENT && OmegaControl.confirmPayments(svc).not()) continue
                return Hit(kind, pkg, display, m.value)
            }
            if (type == AccessibilityWindowInfo.TYPE_SYSTEM && Regex("(允许|拒绝|始终允许)").findAll(t).count() >= 2) return Hit(Kind.PERMISSION, pkg, display, "系统弹窗")
        }
        return null
    }

    private fun collect(n: AccessibilityNodeInfo?, sb: StringBuilder, count: IntArray) {
        if (n == null || count[0] > 600 || sb.length > 6000) return
        count[0]++
        n.text?.let { sb.append(it).append(' ') }
        n.contentDescription?.let { sb.append(it).append(' ') }
        n.viewIdResourceName?.let { if (it.contains("captcha", true) || it.contains("verify", true) || it.contains("slider", true)) sb.append(" captcha ") }
        for (i in 0 until n.childCount) collect(runCatching { n.getChild(i) }.getOrNull(), sb, count)
    }

    private fun appLabel(ctx: Context, pkg: String?): String = pkg?.let {
        runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(it, 0)).toString() }.getOrDefault(it)
    } ?: "当前应用"

    /**
     * Called after each phone action on the agent's worker thread. Returns null when
     * nothing blocks, else a note for the tool result after the user handled it.
     */
    suspend fun afterAction(ctx: Context, sessionId: String?): String? {
        val hit = runCatching { scan() }.getOrNull() ?: return null
        return handle(ctx, hit, sessionId)
    }

    /** Stall breaker hook: re-check for a blocker before the model is told to re-plan. */
    suspend fun beforeReplan(ctx: Context, sessionId: String?): String? = afterAction(ctx, sessionId)

    private suspend fun handle(ctx: Context, hit: Hit, sessionId: String?): String? {
        val sig = "${hit.kind}|${hit.pkg}|${hit.display}|${hit.evidence}"
        // After the user said 继续 on the same screen, don't nag again for 45 s.
        if (sig == lastSignature && System.currentTimeMillis() - lastResolvedAt < 45_000) return null
        val app = appLabel(ctx, hit.pkg)
        val req = Request(kind = hit.kind, app = app, pkg = hit.pkg, display = hit.display, evidence = hit.evidence, sessionId = sessionId)
        val outcome = request(ctx, req)
        lastSignature = sig; lastResolvedAt = System.currentTimeMillis()
        return when (outcome) {
            Outcome.CONTINUE -> "[Omega] 屏幕上出现了「${hit.kind.label}」（$app），已暂停并交给用户处理；用户已处理完毕并点了继续。请重新查看当前界面再继续，不要尝试自己破解验证码。"
            Outcome.CANCEL -> "[Omega] 屏幕上出现了「${hit.kind.label}」（$app），用户选择取消任务。立即停止，不要再操作，简短说明停在了哪一步。"
            Outcome.TIMEOUT -> "[Omega] 屏幕上出现了「${hit.kind.label}」（$app），等待用户处理超时（10 分钟）。停止当前任务并告诉用户需要他来验证。"
        }
    }

    /** Pause until the user answers (10 min cap). One request at a time. */
    suspend fun request(ctx: Context, req: Request): Outcome {
        val app = ctx.applicationContext
        _pending.value?.let { if (!it.answer.isCompleted) it.answer.complete(Outcome.CANCEL) }
        _pending.value = req
        OmegaActivity.log(OmegaActivity.Source.HANDOFF, "需要你来验证：${req.app} · ${req.kind.label}", why = "检测到「${req.evidence.take(30)}」", sessionId = req.sessionId, display = req.display, ok = false)
        notify(app, req)
        val out = withTimeoutOrNull(10 * 60_000L) { req.answer.await() } ?: Outcome.TIMEOUT
        if (_pending.value?.id == req.id) _pending.value = null
        cancelNotification(app)
        OmegaActivity.log(OmegaActivity.Source.HANDOFF, when (out) { Outcome.CONTINUE -> "你已处理验证，继续执行"; Outcome.CANCEL -> "你取消了任务"; Outcome.TIMEOUT -> "验证等待超时" }, why = "${req.app} · ${req.kind.label}", sessionId = req.sessionId, ok = out == Outcome.CONTINUE)
        if (out == Outcome.CANCEL) runCatching { com.openminis.app.service.SessionActivityTracker.stopAllByUser() }
        return out
    }

    fun answer(outcome: Outcome) { _pending.value?.answer?.complete(outcome) }

    /** Debug / CI: show the sheet without a real blocker. */
    fun demo(ctx: Context) {
        val req = Request(kind = Kind.DEBUG, app = "演示", pkg = null, display = 0, evidence = "调试入口")
        kotlinx.coroutines.MainScope().launch { runCatching { request(ctx, req) } }
    }

    // ───────── codes from notifications ─────────

    private val codeRx = Regex("(?<![0-9])([0-9]{4,8})(?![0-9])")
    private val codeHint = Regex("(验证码|校验码|动态码|code|驗證碼)", RegexOption.IGNORE_CASE)

    fun onNotificationText(text: String) {
        if (!codeHint.containsMatchIn(text)) return
        val m = codeRx.find(text) ?: return
        _code.value = m.groupValues[1] to System.currentTimeMillis()
    }

    fun freshCode(): String? = _code.value?.takeIf { System.currentTimeMillis() - it.second < 5 * 60_000 }?.first

    // ───────── notification ─────────

    private fun notify(ctx: Context, req: Request) = runCatching {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(NotificationChannel(CH, "需要你来处理", NotificationManager.IMPORTANCE_HIGH).apply {
                description = "验证码、登录确认等必须由你亲自完成的步骤"
            })
        }
        val open = Intent(ctx, com.openminis.app.MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(EXTRA_HANDOFF, true)
        val pi = PendingIntent.getActivity(ctx, NOTIF_ID, open, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        val b = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH) else @Suppress("DEPRECATION") Notification.Builder(ctx))
            .setSmallIcon(com.openminis.app.R.drawable.ic_notification_question)
            .setContentTitle("需要你来验证：${req.app} · ${req.kind.label}")
            .setContentText("Omega 已暂停，处理好后点「继续」。")
            .setCategory(Notification.CATEGORY_CALL)
            .setOngoing(true)
            .setAutoCancel(false)
            .setContentIntent(pi)
            .setFullScreenIntent(pi, false)
            .addAction(Notification.Action.Builder(null, "去处理", pi).build())
        @Suppress("DEPRECATION") b.setPriority(Notification.PRIORITY_MAX)
        if (Build.VERSION.SDK_INT >= 36) runCatching {
            Notification.Builder::class.java.getMethod("setRequestPromotedOngoing", Boolean::class.javaPrimitiveType).invoke(b, true)
            Notification.Builder::class.java.getMethod("setShortCriticalText", String::class.java).invoke(b, "去验证")
        }
        nm.notify(NOTIF_ID, b.build())
    }

    private fun cancelNotification(ctx: Context) = runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(NOTIF_ID) }

    const val EXTRA_HANDOFF = "omega_handoff"
}
