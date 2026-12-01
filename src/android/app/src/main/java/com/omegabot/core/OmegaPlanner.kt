package com.omegabot.core

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.mibot.queue.TaskKind
import com.openminis.app.mibot.queue.TaskRunQueue
import com.openminis.app.scheduled.ScheduledAgentRunner
import com.openminis.app.scheduled.ScheduledRepeatMode
import com.openminis.app.scheduled.ScheduledTask
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

enum class StepStatus { PENDING, WAITING, RUNNING, DONE, FAILED, SKIPPED }
enum class PlanState { DRAFT, RUNNING, DONE, FAILED, CANCELLED }

data class PlanStep(
    val id: String = UUID.randomUUID().toString().take(8),
    val title: String,
    val detail: String = "",
    val deps: List<String> = emptyList(),
    val estimateMin: Int = 5,
    val display: Int = 0,
    val needsApproval: Boolean = false,
    val priority: Int = 0,
    val deadline: Long? = null,
    val status: StepStatus = StepStatus.PENDING,
    val approved: Boolean = false,
    val result: String? = null,
    val sessionId: String? = null,
)

data class Plan(
    val id: String = UUID.randomUUID().toString(),
    val goal: String,
    val steps: List<PlanStep>,
    val state: PlanState = PlanState.DRAFT,
    val createdAt: Long = System.currentTimeMillis(),
    val diff: String? = null,
    val source: String = "chat",
    val note: String? = null,
)

/**
 * [omegabot] Plan mode (对话 / 计划). The model drafts a structured checklist;
 * nothing runs until 「开始执行」. Steps are ordered by dependencies (Kahn
 * topological sort, ties by priority desc → deadline asc → original order),
 * independent steps run in parallel on separate virtual displays through the
 * app's own agent loop (ScheduledAgentRunner, a fresh session per step), a
 * failed step triggers one automatic replan whose diff is shown.
 */
object OmegaPlanner {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _plans = MutableStateFlow<List<Plan>>(emptyList())
    val plans: StateFlow<List<Plan>> = _plans.asStateFlow()
    private val jobs = HashMap<String, Job>()
    private var loaded = false

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        _plans.value = runCatching { decodeAll(prefs(ctx).getString("plans", null)) }.getOrDefault(emptyList())
            .map { p -> if (p.state == PlanState.RUNNING) p.copy(state = PlanState.FAILED, note = "应用重启中断，可重试", steps = p.steps.map { if (it.status == StepStatus.RUNNING) it.copy(status = StepStatus.FAILED, result = "中断") else it }) else p }
    }

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences("omega_plans", Context.MODE_PRIVATE)

    fun get(id: String): Plan? = _plans.value.firstOrNull { it.id == id }

    fun upsert(ctx: Context, plan: Plan) {
        val list = _plans.value.filterNot { it.id == plan.id }
        _plans.value = (listOf(plan) + list).take(40)
        prefs(ctx).edit().putString("plans", encodeAll(_plans.value)).apply()
    }

    private fun update(ctx: Context, id: String, f: (Plan) -> Plan) { get(id)?.let { upsert(ctx, f(it)) } }
    private fun updateStep(ctx: Context, planId: String, stepId: String, f: (PlanStep) -> PlanStep) =
        update(ctx, planId) { p -> p.copy(steps = p.steps.map { if (it.id == stepId) f(it) else it }) }

    fun delete(ctx: Context, id: String) { jobs.remove(id)?.cancel(); _plans.value = _plans.value.filterNot { it.id == id }; prefs(ctx).edit().putString("plans", encodeAll(_plans.value)).apply() }

    // ───────── ordering ─────────

    fun topoOrder(steps: List<PlanStep>): List<PlanStep> {
        val ids = steps.map { it.id }.toSet()
        val indeg = steps.associate { s -> s.id to s.deps.count { it in ids } }.toMutableMap()
        val idx = steps.withIndex().associate { it.value.id to it.index }
        val cmp = compareByDescending<PlanStep> { it.priority }.thenBy { it.deadline ?: Long.MAX_VALUE }.thenBy { idx[it.id] ?: 0 }
        val ready = steps.filter { indeg[it.id] == 0 }.sortedWith(cmp).toMutableList()
        val out = mutableListOf<PlanStep>()
        while (ready.isNotEmpty()) {
            val s = ready.removeAt(0); out += s
            steps.filter { s.id in it.deps }.forEach { n ->
                indeg[n.id] = (indeg[n.id] ?: 1) - 1
                if (indeg[n.id] == 0) { ready += n; ready.sortWith(cmp) }
            }
        }
        // cycle fallback: append the rest in priority order
        return out + steps.filter { it !in out }.sortedWith(cmp)
    }

    /** Assign virtual displays: steps that can run at the same time get different displays. */
    private fun assignDisplays(steps: List<PlanStep>): List<PlanStep> {
        val level = HashMap<String, Int>()
        val ordered = topoOrder(steps)
        ordered.forEach { s -> level[s.id] = (s.deps.mapNotNull { level[it] }.maxOrNull() ?: -1) + 1 }
        val counters = HashMap<Int, Int>()
        val disp = ordered.associate { s -> val l = level[s.id] ?: 0; val n = counters.getOrDefault(l, 0); counters[l] = n + 1; s.id to n + 1 }
        return ordered.map { if (it.display <= 0) it.copy(display = disp[it.id] ?: 1) else it }
    }

    // ───────── drafting ─────────

    private fun systemPrompt(ctx: Context) = """
你是 Omega 的规划器。把用户目标拆成可执行步骤，只输出 JSON，不要任何解释：
{"steps":[{"id":"s1","title":"动词开头的短句","detail":"怎么做/在哪个 App","deps":["前置步骤id"],"estimate_min":5,"display":1,"needs_approval":false,"priority":0,"deadline":null}]}
规则：步骤 2-8 个；能并行的不要互相依赖，并分配不同 display（1,2,3…）；涉及付款、对外发消息、删除数据的步骤 needs_approval=true；priority 越大越先做；deadline 用毫秒时间戳或 null。
${OmegaTaste.voiceAndProactive(ctx).take(1500)}
""".trimIndent()

    suspend fun draft(ctx: Context, goal: String, source: String = "chat"): Plan {
        val steps = runCatching {
            val reply = OmegaLlm.complete(ctx, systemPrompt(ctx), model = OmegaControl.plannerModel(ctx), user = "目标：$goal\n当前时间：${java.text.SimpleDateFormat("yyyy-MM-dd HH:mm EEE", java.util.Locale.CHINA).format(java.util.Date())}")
            parseSteps(OmegaLlm.parseJson(reply))
        }.getOrElse { emptyList() }
        val final = if (steps.isEmpty()) listOf(PlanStep(id = "s1", title = goal.take(60), detail = goal, display = 1)) else steps
        val plan = Plan(goal = goal, steps = assignDisplays(final), source = source, note = if (steps.isEmpty()) "模型不可用，已生成单步计划" else null)
        upsert(ctx, plan)
        return plan
    }

    private fun parseSteps(j: JSONObject?): List<PlanStep> {
        val arr = j?.optJSONArray("steps") ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val title = o.optString("title").trim().ifEmpty { return@mapNotNull null }
            PlanStep(
                id = o.optString("id").ifEmpty { "s${i + 1}" },
                title = title,
                detail = o.optString("detail"),
                deps = o.optJSONArray("deps")?.let { d -> (0 until d.length()).map { d.optString(it) } } ?: emptyList(),
                estimateMin = o.optInt("estimate_min", 5),
                display = o.optInt("display", 0),
                needsApproval = o.optBoolean("needs_approval", false),
                priority = o.optInt("priority", 0),
                deadline = o.optLong("deadline", 0L).takeIf { it > 0 },
            )
        }
    }

    // ───────── editing (from the plan card) ─────────

    fun editSteps(ctx: Context, planId: String, steps: List<PlanStep>) = update(ctx, planId) { it.copy(steps = steps) }
    fun approve(ctx: Context, planId: String, stepId: String) { updateStep(ctx, planId, stepId) { it.copy(approved = true, status = if (it.status == StepStatus.WAITING) StepStatus.PENDING else it.status) }; start(ctx, planId) }
    fun retry(ctx: Context, planId: String, stepId: String) { updateStep(ctx, planId, stepId) { it.copy(status = StepStatus.PENDING, result = null) }; start(ctx, planId) }
    fun cancel(ctx: Context, planId: String) { jobs.remove(planId)?.cancel(); update(ctx, planId) { it.copy(state = PlanState.CANCELLED) } }
    fun cancelAll() { jobs.values.forEach { it.cancel() }; jobs.clear() }

    // ───────── execution ─────────

    private fun needsGate(ctx: Context, s: PlanStep): Boolean {
        if (s.approved || !s.needsApproval) return false
        val t = (s.title + " " + s.detail)
        val pay = Regex("付款|支付|购买|下单|转账|充值|pay|checkout|purchase", RegexOption.IGNORE_CASE).containsMatchIn(t)
        val msg = Regex("发送|回复|发消息|邮件|发帖|send|reply|post", RegexOption.IGNORE_CASE).containsMatchIn(t)
        return (pay && OmegaControl.confirmPayments(ctx)) || (msg && OmegaControl.confirmMessages(ctx)) ||
            (!pay && !msg && OmegaControl.confirmOther(ctx))
    }

    fun start(ctx: Context, planId: String) {
        val app = ctx.applicationContext
        if (jobs[planId]?.isActive == true) return
        if (OmegaControl.stopped.value) return
        update(app, planId) { it.copy(state = PlanState.RUNNING, steps = topoOrder(it.steps)) }
        jobs[planId] = scope.launch {
            var replans = 0
            while (true) {
                val plan = get(planId) ?: break
                if (plan.state == PlanState.CANCELLED) break
                val done = plan.steps.filter { it.status == StepStatus.DONE || it.status == StepStatus.SKIPPED }.map { it.id }.toSet()
                val ready = plan.steps.filter { it.status == StepStatus.PENDING && it.deps.all { d -> d in done || plan.steps.none { s -> s.id == d } } }
                if (ready.isEmpty()) {
                    val failed = plan.steps.firstOrNull { it.status == StepStatus.FAILED }
                    val waiting = plan.steps.any { it.status == StepStatus.WAITING }
                    if (failed != null && replans < 1 && OmegaControl.flag(app, "auto_replan", true)) {
                        replans++
                        replan(app, planId, "步骤「${failed.title}」失败：${failed.result.orEmpty().take(200)}")
                        continue
                    }
                    val allDone = plan.steps.all { it.status == StepStatus.DONE || it.status == StepStatus.SKIPPED }
                    update(app, planId) { it.copy(state = when { allDone -> PlanState.DONE; waiting -> PlanState.RUNNING; else -> PlanState.FAILED }) }
                    break
                }
                val gated = ready.filter { needsGate(app, it) }
                gated.forEach { s -> updateStep(app, planId, s.id) { it.copy(status = StepStatus.WAITING) } }
                val runnable = ready - gated.toSet()
                if (runnable.isEmpty()) continue
                val cap = OmegaControl.cap(app, "parallel").takeIf { it > 0 } ?: runnable.size
                runnable.take(cap).map { s -> async { runStep(app, planId, s) } }.awaitAll()
            }
            jobs.remove(planId)
        }
    }

    private suspend fun runStep(ctx: Context, planId: String, s: PlanStep) {
        val plan = get(planId) ?: return
        updateStep(ctx, planId, s.id) { it.copy(status = StepStatus.RUNNING) }
        OmegaActivity.log(OmegaActivity.Source.PLAN, "开始：${s.title}", why = "计划「${plan.goal.take(20)}」", planId = planId, display = s.display)
        val q = TaskRunQueue.get(ctx)
        val run = q.enqueue("计划·${s.title}", TaskKind.TOOL, priority = s.priority)
        val prior = plan.steps.filter { it.id in s.deps }.joinToString("\n") { "- ${it.title}：${it.result.orEmpty().take(300)}" }
        val prompt = buildString {
            append("你在执行计划「${plan.goal}」中的一步：${s.title}\n")
            if (s.detail.isNotBlank()) append("细节：${s.detail}\n")
            if (prior.isNotBlank()) append("前置步骤结果：\n$prior\n")
            append("需要操作手机时，在后台虚拟屏 #${s.display} 上进行（不要占用用户的主屏）。遇到图片/滑块验证码，交给用户处理。")
            append("完成后用一句话汇报结果；失败就说明原因。")
        }
        val app = ctx.applicationContext as? MinisApp
        val sid = runCatching {
            if (app == null) null else ScheduledAgentRunner.run(
                app, ScheduledTask(id = "omegaplan~$planId~${s.id}", label = "计划·${s.title}".take(40), timeOfDayHour = 0, timeOfDayMinute = 0, repeatMode = ScheduledRepeatMode.ONCE, prompt = prompt),
                waitForCompletion = true,
            )
        }.getOrNull()
        val result = sid?.let { id -> runCatching { app?.chatRepository?.getSession(id)?.lastMessage }.getOrNull() }
        val ok = sid != null
        q.complete(run.id, failed = !ok)
        updateStep(ctx, planId, s.id) { it.copy(status = if (ok) StepStatus.DONE else StepStatus.FAILED, result = result ?: if (ok) "完成" else "未能启动（检查模型配置）", sessionId = sid) }
        OmegaActivity.log(OmegaActivity.Source.PLAN, (if (ok) "完成：" else "失败：") + s.title, why = result?.take(80) ?: "计划「${plan.goal.take(20)}」", sessionId = sid, planId = planId, display = s.display, ok = ok)
    }

    suspend fun replan(ctx: Context, planId: String, reason: String) {
        val plan = get(planId) ?: return
        val state = JSONArray().apply { plan.steps.forEach { put(JSONObject().put("id", it.id).put("title", it.title).put("status", it.status.name).put("result", it.result ?: "")) } }
        val reply = runCatching {
            OmegaLlm.complete(ctx, systemPrompt(ctx) + "\n这是重新规划：保留已完成步骤(原样输出其 id/title)，只调整未完成部分。", model = OmegaControl.plannerModel(ctx), user = "目标：${plan.goal}\n原因：$reason\n当前步骤：$state")
        }.getOrNull() ?: return
        val newSteps = parseSteps(OmegaLlm.parseJson(reply)).takeIf { it.isNotEmpty() } ?: return
        val doneById = plan.steps.filter { it.status == StepStatus.DONE }.associateBy { it.id }
        val merged = newSteps.map { n -> doneById[n.id] ?: n }
        val oldTitles = plan.steps.map { it.title }.toSet(); val newTitles = merged.map { it.title }.toSet()
        val diff = buildString {
            (newTitles - oldTitles).forEach { append("+ $it\n") }
            (oldTitles - newTitles).forEach { append("− $it\n") }
        }.trim().ifEmpty { "顺序已调整" }
        update(ctx, planId) { it.copy(steps = assignDisplays(merged), diff = "重新规划（$reason）\n$diff") }
    }

    // ───────── queue auto-sort (Tasks tab) ─────────

    /** Cross-plan sort for the 任务 tab: running first, then priority, deadline, dependency depth. */
    fun queuedSteps(): List<Pair<Plan, PlanStep>> = _plans.value.filter { it.state == PlanState.RUNNING || it.state == PlanState.DRAFT }
        .flatMap { p -> topoOrder(p.steps).withIndex().map { (i, s) -> Triple(p, s, i) } }
        .filter { it.second.status != StepStatus.DONE && it.second.status != StepStatus.SKIPPED }
        .sortedWith(compareBy<Triple<Plan, PlanStep, Int>> { if (it.second.status == StepStatus.RUNNING) 0 else if (it.second.status == StepStatus.WAITING) 1 else 2 }
            .thenByDescending { it.second.priority }.thenBy { it.second.deadline ?: Long.MAX_VALUE }.thenBy { it.third })
        .map { it.first to it.second }

    // ───────── persistence ─────────

    private fun encodeAll(list: List<Plan>): String = JSONArray().apply {
        list.forEach { p ->
            put(JSONObject().put("id", p.id).put("goal", p.goal).put("state", p.state.name).put("createdAt", p.createdAt).put("diff", p.diff ?: "").put("source", p.source).put("note", p.note ?: "")
                .put("steps", JSONArray().apply {
                    p.steps.forEach { s ->
                        put(JSONObject().put("id", s.id).put("title", s.title).put("detail", s.detail).put("deps", JSONArray(s.deps)).put("est", s.estimateMin)
                            .put("display", s.display).put("appr", s.needsApproval).put("prio", s.priority).put("deadline", s.deadline ?: 0L)
                            .put("status", s.status.name).put("approved", s.approved).put("result", s.result ?: "").put("sid", s.sessionId ?: ""))
                    }
                }))
        }
    }.toString()

    private fun decodeAll(s: String?): List<Plan> {
        if (s.isNullOrBlank()) return emptyList()
        val arr = JSONArray(s)
        return (0 until arr.length()).map { i ->
            val o = arr.getJSONObject(i)
            val st = o.getJSONArray("steps")
            Plan(
                id = o.getString("id"), goal = o.getString("goal"), state = PlanState.valueOf(o.optString("state", "DRAFT")), createdAt = o.optLong("createdAt"),
                diff = o.optString("diff").ifEmpty { null }, source = o.optString("source", "chat"), note = o.optString("note").ifEmpty { null },
                steps = (0 until st.length()).map { k ->
                    val x = st.getJSONObject(k)
                    PlanStep(
                        id = x.getString("id"), title = x.getString("title"), detail = x.optString("detail"),
                        deps = x.optJSONArray("deps")?.let { d -> (0 until d.length()).map { d.getString(it) } } ?: emptyList(),
                        estimateMin = x.optInt("est", 5), display = x.optInt("display"), needsApproval = x.optBoolean("appr"), priority = x.optInt("prio"),
                        deadline = x.optLong("deadline").takeIf { it > 0 }, status = StepStatus.valueOf(x.optString("status", "PENDING")),
                        approved = x.optBoolean("approved"), result = x.optString("result").ifEmpty { null }, sessionId = x.optString("sid").ifEmpty { null },
                    )
                },
            )
        }
    }
}
