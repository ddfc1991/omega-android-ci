package com.omegabot.core

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import com.openminis.app.MinisApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

/**
 * [omega 1.0.5] Background failures are told to 主人, never piled up silently.
 *
 * Rule (主人, 2026-12-02): any background job or service that fails (magpie, DSH host, proot
 * sandbox, model refresh, updates, the proactive engine) raises ONE Chinese notice — a card at the
 * top of 首页 plus a system notification — with the concrete reason and a fix button. Repeated
 * identical failures are merged: nothing is shown for the first [THRESHOLD]-1, then the job is
 * paused (callers check [isPaused] and stop retrying) and a single notice appears. 活动 gets one
 * row when the notice is raised, not one row per attempt. [success] clears it.
 */
object OmegaIssues {
    const val KEY_MAGPIE = "magpie"
    const val KEY_PROACTIVE_MODEL = "proactive_model"
    const val KEY_SANDBOX = "sandbox"
    const val KEY_UPDATE = "update"
    const val KEY_DSH = "dsh"
    const val THRESHOLD = 3

    /** op: retry | disable_magpie | open:<route> */
    data class Fix(val label: String, val op: String)
    data class Issue(val key: String, val title: String, val reason: String, val since: Long, val count: Int, val fixes: List<Fix>)

    private val _active = MutableStateFlow<List<Issue>>(emptyList())
    val active: StateFlow<List<Issue>> = _active.asStateFlow()
    private val streak = HashMap<String, Pair<String, Int>>()
    private val retryHandlers = HashMap<String, (Context) -> Unit>()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    @Volatile private var loaded = false
    /** Navigation request from a notice button (OmegaShell observes it). */
    val openRoute = MutableStateFlow<String?>(null)

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("omega_issues", Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        _active.value = runCatching {
            val a = JSONArray(prefs(ctx).getString("active", "[]"))
            (0 until a.length()).map { i ->
                val o = a.getJSONObject(i)
                val f = o.optJSONArray("fixes") ?: JSONArray()
                Issue(o.getString("key"), o.getString("title"), o.getString("reason"), o.getLong("since"), o.optInt("count"),
                    (0 until f.length()).map { Fix(f.getJSONObject(it).getString("l"), f.getJSONObject(it).getString("op")) })
            }
        }.getOrDefault(emptyList())
    }

    private fun persist(ctx: Context) {
        prefs(ctx).edit().putString("active", JSONArray().apply {
            _active.value.forEach { i ->
                put(JSONObject().put("key", i.key).put("title", i.title).put("reason", i.reason).put("since", i.since).put("count", i.count)
                    .put("fixes", JSONArray().apply { i.fixes.forEach { put(JSONObject().put("l", it.label).put("op", it.op)) } }))
            }
        }.toString()).apply()
    }

    fun isPaused(key: String): Boolean = _active.value.any { it.key == key }

    /** What 重试 does for [key] (besides clearing the notice). */
    fun onRetry(key: String, handler: (Context) -> Unit) { synchronized(retryHandlers) { retryHandlers[key] = handler } }

    /**
     * One failed attempt of a background job. [reason] must be concrete Chinese (see [OmegaErrors]).
     * Returns true when the job is now paused and must stop retrying on its own.
     * [after] = how many identical consecutive failures raise the notice (1 for one-shot events).
     */
    fun failure(ctx: Context, key: String, title: String, reason: String, fixes: List<Fix>, after: Int = THRESHOLD): Boolean {
        val app = ctx.applicationContext
        init(app)
        if (isPaused(key)) {
            _active.value = _active.value.map { if (it.key == key) it.copy(count = it.count + 1) else it }
            persist(app); return true
        }
        val n = synchronized(streak) {
            val prev = streak[key]
            val c = if (prev != null && prev.first == reason) prev.second + 1 else 1
            streak[key] = reason to c; c
        }
        if (n < after) return false
        val issue = Issue(key, title, reason, System.currentTimeMillis(), n, fixes)
        _active.value = listOf(issue) + _active.value.filter { it.key != key }
        persist(app)
        runCatching { OmegaActivity.log(OmegaActivity.Source.SYSTEM, title, why = "$reason（连续 $n 次，已暂停自动重试）", ok = false) }
        notify(app, issue)
        return true
    }

    /** The job worked: forget the streak and take the notice down. */
    fun success(ctx: Context, key: String) {
        synchronized(streak) { streak.remove(key) }
        if (!isPaused(key)) return
        clear(ctx, key)
    }

    fun clear(ctx: Context, key: String) {
        val app = ctx.applicationContext
        synchronized(streak) { streak.remove(key) }
        _active.value = _active.value.filter { it.key != key }
        persist(app)
        runCatching { app.getSystemService(NotificationManager::class.java).cancel(nid(key)) }
    }

    /** A notice button (from 首页 or the notification). */
    fun act(ctx: Context, key: String, op: String) {
        val app = ctx.applicationContext
        init(app)
        when {
            op == "retry" -> {
                clear(app, key)
                val h = synchronized(retryHandlers) { retryHandlers[key] }
                if (h != null) scope.launch { runCatching { h(app) } }
            }
            op == "disable_magpie" -> {
                runCatching {
                    val repo = (app as MinisApp).providerRepository
                    Magpie.existing(app)?.let { inst -> inst.isEnabled = false; repo.updateInstance(inst) }
                }
                clear(app, key)
                OmegaActivity.log(OmegaActivity.Source.SYSTEM, "已关闭 magpie 提供商", why = "你在提醒里点了「关闭此提供商」；需要时可在「我 → magpie 网关」重新连接")
            }
            op.startsWith("open:") -> {
                openRoute.value = op.removePrefix("open:")
                runCatching { app.packageManager.getLaunchIntentForPackage(app.packageName)?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let { app.startActivity(it) } }
            }
        }
    }

    private fun nid(key: String) = 0x0E6A0000 + (key.hashCode() and 0xFFFF)
    private const val CH = "omega_issues"

    private fun notify(ctx: Context, i: Issue) = runCatching {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26 && nm.getNotificationChannel(CH) == null) {
            nm.createNotificationChannel(NotificationChannel(CH, "后台故障提醒", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "后台任务或服务连续失败时提醒你，并给出修复按钮"
            })
        }
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let {
            PendingIntent.getActivity(ctx, nid(i.key), it, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        }
        val b = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(ctx, CH) else @Suppress("DEPRECATION") Notification.Builder(ctx))
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle(i.title)
            .setContentText(i.reason)
            .setStyle(Notification.BigTextStyle().bigText(i.reason))
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
        open?.let { b.setContentIntent(it) }
        i.fixes.take(3).forEachIndexed { idx, f ->
            val pi = PendingIntent.getBroadcast(ctx, nid(i.key) + idx + 1,
                Intent(ctx, OmegaIssueReceiver::class.java).putExtra("key", i.key).putExtra("op", f.op),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            b.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, f.label, pi).build())
        }
        nm.notify(nid(i.key), b.build())
    }
}

/** Notification buttons of [OmegaIssues]. */
class OmegaIssueReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val key = intent.getStringExtra("key") ?: return
        OmegaIssues.act(context, key, intent.getStringExtra("op") ?: return)
    }
}

/**
 * [omega 1.0.5] Concrete Chinese reasons for errors shown to 主人 (活动, notices, voice). Never a
 * bare English exception message, never just「错误」.
 */
object OmegaErrors {
    private val cjk = Regex("[\\u4e00-\\u9fff]")
    private val connectTo = Regex("""Failed to connect to /?([\w.\-\[\]:]+?):(\d+)""")
    private val httpCode = Regex("""HTTP (\d{3})""")

    fun http(code: Int): String = when (code) {
        401 -> "密钥无效或已过期（HTTP 401），请在「我 → 服务商」更新密钥"
        403 -> "没有权限使用这个模型（HTTP 403）"
        404 -> "地址或模型不存在（HTTP 404），请检查服务商地址和模型名"
        429 -> "请求太频繁或额度用完（HTTP 429）"
        in 500..599 -> "服务端出错（HTTP $code），稍后会自动恢复"
        else -> "服务返回 HTTP $code"
    }

    fun zh(t: Throwable): String = when (t) {
        is java.net.ConnectException -> zh(t.message ?: "Connection refused")
        is java.net.SocketTimeoutException -> "连接超时（网络慢，或对方服务没有响应）"
        is java.net.UnknownHostException -> "无法解析域名${t.message?.let { "「$it」" } ?: ""}（检查网络或地址）"
        is javax.net.ssl.SSLException -> "安全连接（TLS/证书）失败，可能是代理或证书问题"
        else -> zh(t.message ?: t.javaClass.simpleName)
    }

    fun zh(msg: String): String {
        val m = msg.trim()
        connectTo.find(m)?.let { return "连不上 ${it.groupValues[1]}:${it.groupValues[2]}（那边的服务没有运行，或拒绝了连接）" }
        if (m.contains("Connection refused", true)) return "连接被拒绝（对方服务没有运行）"
        if (m.contains("timeout", true) || m.contains("timed out", true)) return "连接超时（网络慢，或对方服务没有响应）"
        if (m.contains("Unable to resolve host", true)) return "无法解析域名（检查网络或地址）"
        if (m.contains("SSL", false) || m.contains("certificate", true)) return "安全连接（TLS/证书）失败，可能是代理或证书问题"
        httpCode.find(m)?.let { if (!cjk.containsMatchIn(m)) return http(it.groupValues[1].toInt()) }
        if (m.isEmpty() || m == "错误") return "未知原因（没有拿到错误详情）"
        return if (cjk.containsMatchIn(m)) m else "出错了，原始信息：$m"
    }

    /** "127.0.0.1:3425" from "http://127.0.0.1:3425/v1". */
    fun hostPort(url: String): String = Regex("""https?://([^/]+)""").find(url)?.groupValues?.get(1) ?: url
}
