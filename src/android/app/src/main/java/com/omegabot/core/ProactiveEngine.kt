package com.omegabot.core

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.BroadcastReceiver
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.BatteryManager
import android.os.Build
import android.provider.CalendarContract
import android.service.notification.StatusBarNotification
import com.openminis.app.R
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.UUID

data class Signal(val kind: String, val text: String, val high: Boolean = false, val at: Long = System.currentTimeMillis())

data class SuggestAction(val label: String, val prompt: String)

data class Suggestion(
    val id: String = UUID.randomUUID().toString().take(10),
    val text: String,
    val actions: List<SuggestAction> = emptyList(),
    val planGoal: String? = null,
    val payment: Boolean = false,
    val at: Long = System.currentTimeMillis(),
    val status: String = "new", // new | accepted | dismissed | acted
)

data class ProactiveLogEntry(val at: Long, val kind: String, val text: String)

/**
 * [omegabot] The proactive engine: perception → decide → act.
 *
 * Signals (notifications, foreground app, time, battery/network, clipboard,
 * calendar, scheduled tasks) become events; they are batched and debounced
 * (default every 10 min, immediately for verification codes / payment
 * notices) and sent with GLOBAL.md memory + recent outcomes to the model
 * (magpie/default provider). The model answers ignore | suggest | act.
 * suggest → 「我注意到…」 card on Home + notification with buttons;
 * act → through the planner, gated by the autonomy dial and the payment toggle.
 * Accept/dismiss outcomes are written back to the daily memory log.
 */
object ProactiveEngine {
    private const val CH = "omega_proactive"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val mutex = Mutex()
    private val events = ArrayDeque<Signal>()
    private var lastDecideAt = 0L
    private var lastForeground: String? = null
    private var lastBattery = -1
    private var lastNet: String? = null
    private var loopJob: Job? = null
    private var immediateJob: Job? = null

    private val _suggestions = MutableStateFlow<List<Suggestion>>(emptyList())
    val suggestions: StateFlow<List<Suggestion>> = _suggestions.asStateFlow()
    private val _log = MutableStateFlow<List<ProactiveLogEntry>>(emptyList())
    val log: StateFlow<List<ProactiveLogEntry>> = _log.asStateFlow()
    private val _status = MutableStateFlow("待机")
    val status: StateFlow<String> = _status.asStateFlow()

    // ───────── settings ─────────
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("omega_proactive", Context.MODE_PRIVATE)
    fun enabled(ctx: Context) = p(ctx).getBoolean("enabled", true)
    fun setEnabled(ctx: Context, on: Boolean) { p(ctx).edit().putBoolean("enabled", on).apply(); if (on) OmegaProactiveService.start(ctx) else OmegaProactiveService.stop(ctx) }
    val SIGNALS = listOf("notification" to "通知", "app" to "前台应用", "time" to "时间与日程", "device" to "电量与网络", "clipboard" to "剪贴板", "calendar" to "日历", "tasks" to "定时任务与记忆")
    fun signalOn(ctx: Context, k: String) = p(ctx).getBoolean("sig_$k", true)
    fun setSignal(ctx: Context, k: String, on: Boolean) = p(ctx).edit().putBoolean("sig_$k", on).apply()
    fun intervalMin(ctx: Context) = p(ctx).getInt("interval", 10)
    fun setInterval(ctx: Context, m: Int) = p(ctx).edit().putInt("interval", m.coerceIn(5, 60)).apply()
    fun quietStart(ctx: Context) = p(ctx).getInt("quiet_s", 23)
    fun quietEnd(ctx: Context) = p(ctx).getInt("quiet_e", 7)
    fun setQuiet(ctx: Context, s: Int, e: Int) = p(ctx).edit().putInt("quiet_s", s).putInt("quiet_e", e).apply()
    private fun inQuiet(ctx: Context): Boolean {
        val h = Calendar.getInstance().get(Calendar.HOUR_OF_DAY); val s = quietStart(ctx); val e = quietEnd(ctx)
        return if (s == e) false else if (s < e) h in s until e else h >= s || h < e
    }

    fun init(ctx: Context) {
        if (_suggestions.value.isEmpty()) _suggestions.value = decodeSugs(p(ctx).getString("sugs", null))
        if (_log.value.isEmpty()) _log.value = decodeLog(p(ctx).getString("log", null))
        OmegaIssues.init(ctx)
        OmegaIssues.onRetry(OmegaIssues.KEY_MAGPIE) { c -> scope.launch { decide(c, "手动重试") } }
        OmegaIssues.onRetry(OmegaIssues.KEY_PROACTIVE_MODEL) { c -> scope.launch { decide(c, "手动重试") } }
    }

    /** [omega 1.0.5] While magpie is paused, check /api/hello quietly every 30 min; clear the notice once it answers. */
    @Volatile private var lastMagpieProbe = 0L
    private suspend fun probeMagpie(app: Context) {
        if (!OmegaIssues.isPaused(OmegaIssues.KEY_MAGPIE)) return
        val now = System.currentTimeMillis()
        if (now - lastMagpieProbe < 30 * 60_000L) return
        lastMagpieProbe = now
        if (Magpie.existing(app)?.isEnabled != true) { OmegaIssues.clear(app, OmegaIssues.KEY_MAGPIE); return }
        if (Magpie.hello(Magpie.savedUrl(app), Magpie.savedKey(app)).ok) OmegaIssues.success(app, OmegaIssues.KEY_MAGPIE)
    }

    // ───────── perception ─────────

    fun post(ctx: Context, s: Signal) {
        val app = ctx.applicationContext
        if (!enabled(app) || OmegaControl.stopped.value) return
        synchronized(events) { events.addLast(s); while (events.size > 60) events.removeFirst() }
        if (s.high) {
            immediateJob?.cancel()
            immediateJob = scope.launch { delay(2500); decide(app, reason = "高优先：${s.kind}") }
        }
    }

    private val highRx = Regex("验证码|校验码|动态码|code|付款|支付|扣款|转账|到账|账单|还款|快递|取件|航班|值机|登机|会议|面试", RegexOption.IGNORE_CASE)
    private val payRx = Regex("付款|支付|扣款|转账|账单|还款|pay", RegexOption.IGNORE_CASE)

    fun onNotification(ctx: Context, sbn: StatusBarNotification) {
        val app = ctx.applicationContext
        // [omegabot 1.0.3] Verification codes are offered in the handoff sheet (user confirms the fill).
        runCatching {
            val ex0 = sbn.notification.extras
            if (sbn.packageName != app.packageName) OmegaHandoff.onNotificationText(
                "${ex0.getCharSequence(Notification.EXTRA_TITLE) ?: ""} ${ex0.getCharSequence(Notification.EXTRA_TEXT) ?: ""}")
        }
        if (!signalOn(app, "notification")) return
        if (sbn.packageName == app.packageName || sbn.isOngoing) return
        val ex = sbn.notification.extras
        val title = ex.getCharSequence(Notification.EXTRA_TITLE)?.toString().orEmpty()
        val text = (ex.getCharSequence(Notification.EXTRA_BIG_TEXT) ?: ex.getCharSequence(Notification.EXTRA_TEXT))?.toString().orEmpty()
        if (title.isBlank() && text.isBlank()) return
        val label = runCatching { app.packageManager.getApplicationLabel(app.packageManager.getApplicationInfo(sbn.packageName, 0)).toString() }.getOrDefault(sbn.packageName)
        val body = "$label｜$title：${text.take(160)}"
        post(app, Signal("通知", body, high = highRx.containsMatchIn("$title $text")))
    }

    /** Called when Omega comes to the foreground (clipboard is only readable then). */
    fun onAppForeground(ctx: Context) {
        val app = ctx.applicationContext
        if (!signalOn(app, "clipboard")) return
        runCatching {
            val cm = app.getSystemService(ClipboardManager::class.java)
            val clip = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(app)?.toString()?.trim().orEmpty()
            if (clip.length in 4..2000 && clip != p(app).getString("last_clip", null)) {
                p(app).edit().putString("last_clip", clip).apply()
                post(app, Signal("剪贴板", clip.take(300)))
            }
        }
    }

    private fun sample(ctx: Context) {
        if (signalOn(ctx, "app")) foregroundApp(ctx)?.let { pkg ->
            if (pkg != lastForeground && pkg != ctx.packageName) {
                lastForeground = pkg
                val label = runCatching { ctx.packageManager.getApplicationLabel(ctx.packageManager.getApplicationInfo(pkg, 0)).toString() }.getOrDefault(pkg)
                post(ctx, Signal("前台应用", "用户打开了 $label"))
            }
        }
        if (signalOn(ctx, "device")) {
            val bi = ctx.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
            val lvl = bi?.let { it.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) * 100 / it.getIntExtra(BatteryManager.EXTRA_SCALE, 100).coerceAtLeast(1) } ?: -1
            val charging = (bi?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) ?: 0) != 0
            if (lvl >= 0 && lastBattery >= 0 && ((lvl <= 20 && lastBattery > 20) || (lvl <= 10 && lastBattery > 10)) && !charging)
                post(ctx, Signal("电量", "电量 $lvl%，未充电", high = lvl <= 10))
            lastBattery = lvl
            val net = netKind(ctx)
            if (lastNet != null && net != lastNet) post(ctx, Signal("网络", "网络从 $lastNet 变为 $net"))
            lastNet = net
        }
    }

    private fun netKind(ctx: Context): String = runCatching {
        val cm = ctx.getSystemService(ConnectivityManager::class.java)
        val c = cm.getNetworkCapabilities(cm.activeNetwork) ?: return "离线"
        when { c.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "Wi-Fi"; c.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "蜂窝"; else -> "其他" }
    }.getOrDefault("未知")

    /** Foreground app via UsageStats (permission granted through Shizuku appops if available). */
    private fun foregroundApp(ctx: Context): String? = runCatching {
        val usm = ctx.getSystemService(UsageStatsManager::class.java)
        val now = System.currentTimeMillis()
        val ev = usm.queryEvents(now - 90_000, now)
        var last: String? = null
        val e = UsageEvents.Event()
        while (ev.hasNextEvent()) { ev.getNextEvent(e); if (e.eventType == UsageEvents.Event.ACTIVITY_RESUMED) last = e.packageName }
        last
    }.getOrNull()

    private fun calendarContext(ctx: Context): String {
        if (!signalOn(ctx, "calendar") || ctx.checkSelfPermission(Manifest.permission.READ_CALENDAR) != PackageManager.PERMISSION_GRANTED) return ""
        return runCatching {
            val now = System.currentTimeMillis()
            val uri = CalendarContract.Instances.CONTENT_URI.buildUpon().also { android.content.ContentUris.appendId(it, now); android.content.ContentUris.appendId(it, now + 24 * 3600_000L) }.build()
            val fmt = SimpleDateFormat("MM-dd HH:mm", Locale.CHINA)
            ctx.contentResolver.query(uri, arrayOf(CalendarContract.Instances.TITLE, CalendarContract.Instances.BEGIN), null, null, CalendarContract.Instances.BEGIN + " ASC")?.use { c ->
                buildString { while (c.moveToNext() && length < 800) append("- ${fmt.format(Date(c.getLong(1)))} ${c.getString(0)}\n") }
            }.orEmpty()
        }.getOrDefault("")
    }

    private fun tasksContext(ctx: Context): String {
        if (!signalOn(ctx, "tasks")) return ""
        return runCatching {
            com.openminis.app.scheduled.ScheduledTaskManager(ctx).list().filter { it.enabled }.take(8)
                .joinToString("\n") { "- ${"%02d:%02d".format(it.timeOfDayHour, it.timeOfDayMinute)} ${it.label}" }
        }.getOrDefault("")
    }

    private fun memDir(ctx: Context) = File(ctx.filesDir, "minis-global/memory")
    private fun memoryContext(ctx: Context): String = runCatching { File(memDir(ctx), "GLOBAL.md").takeIf { it.exists() }?.readText()?.take(2500) }.getOrNull().orEmpty()

    // ───────── decide ─────────

    private fun systemPrompt(ctx: Context) = """
你是 Omega，一个运行在用户安卓手机上的主动型 AI。你会收到最近的手机信号（通知、前台应用、时间、电量网络、剪贴板、日历、定时任务）和用户记忆。
判断现在是否值得主动做点什么，只输出 JSON：
{"decision":"ignore|suggest|act","text":"给用户看的一句话，以「我注意到」开头，具体、带上下文","actions":[{"label":"≤6字按钮","prompt":"点按后交给 Omega 执行的完整指令"}],"plan_goal":"act 时要完成的目标","payment":false,"reason":"内部原因"}
原则：只在真正有用时打扰（时间敏感、能省一步、必须用户决定）；一次只提一件最重要的事；与用户之前划掉的同类提醒，选 ignore；验证码只在用户正在等时提醒；涉及付款 payment=true；不确定就 ignore。图片/滑块验证码永远交给用户。
${OmegaTaste.voiceAndProactive(ctx).take(1800)}
""".trimIndent()

    suspend fun decide(ctx: Context, reason: String = "定时") = mutex.withLock {
        val app = ctx.applicationContext
        if (!enabled(app) || OmegaControl.stopped.value) return@withLock
        if (reason == "定时" && OmegaIssues.isPaused(OmegaIssues.KEY_PROACTIVE_MODEL)) { _status.value = "已暂停：模型连续失败，见首页提醒"; return@withLock }
        if (reason == "定时" && OmegaIssues.isPaused(OmegaIssues.KEY_MAGPIE) && OmegaLlm.endpoint(app) == null) { _status.value = "已暂停：magpie 网关连不上，见首页提醒"; return@withLock }
        val batch = synchronized(events) { events.toList().also { events.clear() } }
        lastDecideAt = System.currentTimeMillis()
        val quiet = inQuiet(app)
        val considered = if (quiet) batch.filter { it.high } else batch
        if (considered.isEmpty() && reason == "定时" && !shouldTimeTick(app)) { _status.value = "待机 · 无新信号"; return@withLock }
        _status.value = "思考中 · ${considered.size} 个信号"
        val fmt = SimpleDateFormat("HH:mm", Locale.CHINA)
        val user = buildString {
            append("现在：${SimpleDateFormat("yyyy-MM-dd EEE HH:mm", Locale.CHINA).format(Date())}（${if (quiet) "免打扰时段" else "正常时段"}）\n")
            append("触发：$reason\n\n最近信号：\n")
            if (considered.isEmpty()) append("（无，仅时间节点）\n")
            considered.takeLast(30).forEach { append("- ${fmt.format(Date(it.at))} [${it.kind}] ${it.text}\n") }
            calendarContext(app).takeIf { it.isNotBlank() }?.let { append("\n未来 24 小时日程：\n$it") }
            tasksContext(app).takeIf { it.isNotBlank() }?.let { append("\n定时任务：\n$it\n") }
            memoryContext(app).takeIf { it.isNotBlank() }?.let { append("\n用户记忆(GLOBAL.md)：\n$it\n") }
            val outcomes = _suggestions.value.filter { it.status != "new" }.take(8)
            if (outcomes.isNotEmpty()) { append("\n最近主动提醒的结果：\n"); outcomes.forEach { append("- ${it.status}: ${it.text.take(60)}\n") } }
        }
        // [omega 1.0.5] Model failures are merged: after 3 identical ones the engine pauses and raises
        // one Chinese notice (首页 + system notification) instead of logging a row every 10 minutes.
        val ep = OmegaLlm.endpoint(app)
        val viaMagpie = ep != null && ep.label.startsWith(Magpie.LABEL, true)
        val reply = runCatching { OmegaLlm.complete(app, systemPrompt(app), user, maxTokens = 700) }.getOrElse { e ->
            val why = OmegaErrors.zh(e)
            _status.value = "模型不可用：$why"
            _log.value = (listOf(ProactiveLogEntry(System.currentTimeMillis(), "模型调用失败", why.take(200))) + _log.value).take(80)
            val unreachable = e is java.io.IOException
            if (viaMagpie && unreachable) {
                val hp = OmegaErrors.hostPort(ep!!.baseV1)
                OmegaIssues.failure(app, OmegaIssues.KEY_MAGPIE, "magpie 网关（$hp）连不上，已暂停",
                    "$why。手机上没运行 magpie 的话可以在模型设置里关掉它",
                    listOf(OmegaIssues.Fix("重试", "retry"), OmegaIssues.Fix("关闭此提供商", "disable_magpie")))
            } else {
                OmegaIssues.failure(app, OmegaIssues.KEY_PROACTIVE_MODEL, "主动引擎调用模型失败，已暂停",
                    "${ep?.let { "${it.model}（${it.label}）" } ?: "模型"}：$why",
                    listOf(OmegaIssues.Fix("重试", "retry"), OmegaIssues.Fix("模型设置", "open:" + com.openminis.app.ui.navigation.Routes.PROVIDER_LIST)))
            }
            return@withLock
        }
        OmegaIssues.success(app, if (viaMagpie) OmegaIssues.KEY_MAGPIE else OmegaIssues.KEY_PROACTIVE_MODEL)
        val j = OmegaLlm.parseJson(reply) ?: run { addLog(app, "模型输出无法解析", "模型没有按要求返回 JSON，这次跳过"); return@withLock }
        val decision = j.optString("decision", "ignore")
        val text = j.optString("text").trim()
        val actions = j.optJSONArray("actions")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) }.map { SuggestAction(it.optString("label").take(8), it.optString("prompt")) }.filter { it.label.isNotBlank() && it.prompt.isNotBlank() } } ?: emptyList()
        val goal = j.optString("plan_goal").trim().ifEmpty { null }
        val payment = j.optBoolean("payment", false) || payRx.containsMatchIn(goal.orEmpty())
        when {
            decision == "ignore" || text.isEmpty() -> { addLog(app, "忽略", j.optString("reason").ifEmpty { "无需打扰" }); _status.value = "待机" }
            decision == "act" && goal != null -> act(app, Suggestion(text = text, actions = actions, planGoal = goal, payment = payment), quiet)
            else -> suggest(app, Suggestion(text = text, actions = actions, planGoal = goal, payment = payment), quiet)
        }
    }

    private fun shouldTimeTick(ctx: Context): Boolean {
        // A light "time & schedule" heartbeat roughly every 2 hours even with no events.
        if (!signalOn(ctx, "time")) return false
        val last = p(ctx).getLong("last_tick", 0L)
        if (System.currentTimeMillis() - last < 2 * 3600_000L) return false
        p(ctx).edit().putLong("last_tick", System.currentTimeMillis()).apply()
        return true
    }

    private fun act(ctx: Context, s: Suggestion, quiet: Boolean) {
        val level = OmegaControl.autonomy(ctx)
        val gated = s.payment && OmegaControl.confirmPayments(ctx)
        if (level == OmegaControl.AUTONOMY_FULL && !gated) {
            val sug = s.copy(status = "acted")
            addSuggestion(ctx, sug)
            addLog(ctx, "执行", s.planGoal ?: s.text)
            scope.launch {
                val plan = OmegaPlanner.draft(ctx, s.planGoal ?: s.text, source = "proactive")
                OmegaPlanner.start(ctx, plan.id)
            }
            notify(ctx, sug, quiet, acting = true)
            _status.value = "执行中 · ${s.planGoal}"
        } else {
            // 建议 = suggestion only; 半自动 (or payment gate) = act after a tap.
            val withRun = if (level >= OmegaControl.AUTONOMY_SEMI || gated) s.copy(actions = listOf(SuggestAction("执行", "__plan__")) + s.actions) else s
            suggest(ctx, withRun, quiet)
        }
    }

    private fun suggest(ctx: Context, s: Suggestion, quiet: Boolean) {
        addSuggestion(ctx, s)
        addLog(ctx, "建议", s.text)
        notify(ctx, s, quiet, acting = false)
        _status.value = "待机"
    }

    // ───────── outcomes ─────────

    fun accept(ctx: Context, id: String, actionIndex: Int = 0): SuggestAction? {
        val s = _suggestions.value.firstOrNull { it.id == id } ?: return null
        val action = s.actions.getOrNull(actionIndex)
        setStatus(ctx, id, "accepted")
        addLog(ctx, "采纳", s.text)
        writeOutcome(ctx, "采纳", s.text)
        if (action?.prompt == "__plan__" || (action == null && s.planGoal != null)) {
            scope.launch { val plan = OmegaPlanner.draft(ctx, s.planGoal ?: s.text, source = "proactive"); OmegaPlanner.start(ctx, plan.id) }
            return null
        }
        if (action != null) scope.launch {
            val plan = OmegaPlanner.draft(ctx, action.prompt, source = "proactive"); OmegaPlanner.start(ctx, plan.id)
        }
        return action
    }

    fun dismiss(ctx: Context, id: String) {
        val s = _suggestions.value.firstOrNull { it.id == id } ?: return
        setStatus(ctx, id, "dismissed")
        addLog(ctx, "划掉", s.text)
        writeOutcome(ctx, "划掉", s.text)
    }

    private fun writeOutcome(ctx: Context, what: String, text: String) = runCatching {
        val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
        val f = File(memDir(ctx), "$day.md"); f.parentFile?.mkdirs()
        f.appendText("\n- ${SimpleDateFormat("HH:mm", Locale.CHINA).format(Date())} [Omega 主动] 用户$what：${text.take(120)}\n")
    }

    private fun setStatus(ctx: Context, id: String, st: String) {
        _suggestions.value = _suggestions.value.map { if (it.id == id) it.copy(status = st) else it }
        persist(ctx)
        runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(id.hashCode()) }
    }

    private fun addSuggestion(ctx: Context, s: Suggestion) { _suggestions.value = (listOf(s) + _suggestions.value).take(30); persist(ctx) }
    private fun addLog(ctx: Context, kind: String, text: String) {
        runCatching { OmegaActivity.log(OmegaActivity.Source.PROACTIVE, text.take(120), why = kind, ok = kind != "错误" && !kind.contains("失败") && !kind.contains("无法")) }
        _log.value = (listOf(ProactiveLogEntry(System.currentTimeMillis(), kind, text.take(200))) + _log.value).take(80)
        p(ctx).edit().putString("log", JSONArray().apply { _log.value.forEach { put(JSONObject().put("at", it.at).put("k", it.kind).put("t", it.text)) } }.toString()).apply()
    }

    private fun persist(ctx: Context) {
        p(ctx).edit().putString("sugs", JSONArray().apply {
            _suggestions.value.forEach { s ->
                put(JSONObject().put("id", s.id).put("text", s.text).put("goal", s.planGoal ?: "").put("pay", s.payment).put("at", s.at).put("st", s.status)
                    .put("actions", JSONArray().apply { s.actions.forEach { put(JSONObject().put("l", it.label).put("p", it.prompt)) } }))
            }
        }.toString()).apply()
    }

    private fun decodeSugs(s: String?): List<Suggestion> = runCatching {
        val a = JSONArray(s ?: return emptyList())
        (0 until a.length()).map { i ->
            val o = a.getJSONObject(i)
            val acts = o.optJSONArray("actions")
            Suggestion(o.getString("id"), o.getString("text"), acts?.let { x -> (0 until x.length()).map { SuggestAction(x.getJSONObject(it).getString("l"), x.getJSONObject(it).getString("p")) } } ?: emptyList(),
                o.optString("goal").ifEmpty { null }, o.optBoolean("pay"), o.optLong("at"), o.optString("st", "new"))
        }
    }.getOrDefault(emptyList())

    private fun decodeLog(s: String?): List<ProactiveLogEntry> = runCatching {
        val a = JSONArray(s ?: return emptyList())
        (0 until a.length()).map { val o = a.getJSONObject(it); ProactiveLogEntry(o.getLong("at"), o.getString("k"), o.getString("t")) }
    }.getOrDefault(emptyList())

    // ───────── notification ─────────

    private fun notify(ctx: Context, s: Suggestion, quiet: Boolean, acting: Boolean) {
        if (Build.VERSION.SDK_INT >= 33 && ctx.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CH, "Omega 主动提醒", if (quiet) NotificationManager.IMPORTANCE_LOW else NotificationManager.IMPORTANCE_DEFAULT))
        val open = ctx.packageManager.getLaunchIntentForPackage(ctx.packageName)?.let { PendingIntent.getActivity(ctx, 0, it, PendingIntent.FLAG_IMMUTABLE) }
        val b = Notification.Builder(ctx, CH)
            .setSmallIcon(R.drawable.ic_notification_omega)
            .setContentTitle(if (acting) "Omega 正在处理" else "Omega")
            .setContentText(s.text)
            .setStyle(Notification.BigTextStyle().bigText(s.text))
            .setAutoCancel(true)
            .setContentIntent(open)
        if (!acting) {
            s.actions.take(2).forEachIndexed { i, a ->
                b.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, a.label, ProactiveReceiver.pi(ctx, s.id, "accept", i)).build())
            }
            b.addAction(Notification.Action.Builder(null as android.graphics.drawable.Icon?, "划掉", ProactiveReceiver.pi(ctx, s.id, "dismiss", 0)).build())
        }
        if (Build.VERSION.SDK_INT >= 36 && !acting) runCatching { b.setShortCriticalText("Omega") }
        runCatching { nm.notify(s.id.hashCode(), b.build()) }
    }

    // ───────── loop (driven by OmegaProactiveService) ─────────

    fun runLoop(ctx: Context) {
        val app = ctx.applicationContext
        if (loopJob?.isActive == true) return
        init(app)
        loopJob = scope.launch {
            while (isActive) {
                runCatching { sample(app) }
                runCatching { probeMagpie(app) }
                val due = System.currentTimeMillis() - lastDecideAt >= intervalMin(app) * 60_000L
                if (due && !OmegaControl.stopped.value) runCatching { decide(app) }
                delay(60_000)
            }
        }
    }

    fun stopLoop() { loopJob?.cancel(); loopJob = null }
    fun pause(ctx: Context, reason: String) { stopLoop(); _status.value = "已暂停（$reason）"; addLog(ctx.applicationContext, "暂停", reason) }
    fun resume(ctx: Context) { if (enabled(ctx)) OmegaProactiveService.start(ctx) }
}

/** Notification button handler (accept / dismiss). */
class ProactiveReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getStringExtra("id") ?: return
        ProactiveEngine.init(context)
        when (intent.getStringExtra("op")) {
            "accept" -> ProactiveEngine.accept(context, id, intent.getIntExtra("idx", 0))
            "dismiss" -> ProactiveEngine.dismiss(context, id)
        }
    }

    companion object {
        fun pi(ctx: Context, id: String, op: String, idx: Int): PendingIntent = PendingIntent.getBroadcast(
            ctx, (id + op + idx).hashCode(),
            Intent(ctx, ProactiveReceiver::class.java).putExtra("id", id).putExtra("op", op).putExtra("idx", idx),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

/** Starts the proactive service after boot / app update. */
class OmegaBootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (ProactiveEngine.enabled(context)) OmegaProactiveService.start(context)
    }
}
