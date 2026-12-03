package com.openminis.app.mibot.plugins

import android.content.Context
import android.util.Log
import com.openminis.app.sandbox.PRootKernel
import com.openminis.app.sandbox.RootfsManager
import com.openminis.app.sandbox.ShellExecutor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** DSH plugins Omega refuses to run (see [DshHostManager] for how the rest run on the real DSH). */
object DshPolicy {
    /** Reason this plugin must not run in Mibot, or null. Pure (unit-testable). */
    fun blockReason(fullName: String, pkgText: String?, patchText: String?): String? {
        val repo = fullName.substringAfter('/').lowercase()
        val pkgName = pkgText?.let { runCatching { JSONObject(it).optString("name") }.getOrNull() }?.lowercase().orEmpty()
        if ("dsh-purge" in repo || pkgName == "dsh-purge" || pkgName.endsWith("/dsh-purge"))
            return "dsh-purge（及其分叉/镜像）是越狱「破甲」插件，并改写 DSH 宿主自身文件，Omega 不运行"
        if (repo == "dsh-market" || pkgName == "dsh-market" || pkgName.endsWith("/dsh-market"))
            return "dsh-market 管理的是 DSH 桌面配置，Omega 有自己的插件市场"
        if (patchText != null) {
            val foreign = DshPatch.analyze(patchText).foreignOverrides
            if (foreign.isNotEmpty()) return "改写 DSH 内部条目（${foreign.take(4).joinToString()}），Omega 不允许插件改写宿主"
        }
        val hay = (pkgText ?: "").lowercase()
        if (listOf("original-fs", "restart-desktop", "asar extract", "\"asar\"").any { it in hay })
            return "会修改 DSH 桌面安装（asar / original-fs / 重启桌面端）"
        return null
    }
}

/** Static reading of a cordis.patch.yml (no YAML library: rows are simple). Pure. */
object DshPatch {
    const val SKILL_FS = "@deepseek-ai/dsh-skill-filesystem"

    data class Info(
        /** Names of inserted rows (plugins to mount). */
        val inserted: List<String>,
        /** Ids of rows that modify entries this patch did not insert. */
        val foreignOverrides: List<String>,
    ) {
        val skillOnly: Boolean get() = inserted.isNotEmpty() && inserted.all { it == SKILL_FS }
    }

    fun analyze(text: String): Info {
        val inserted = mutableListOf<String>()
        val insertedIds = mutableSetOf<String>()
        val topIds = mutableListOf<String>()
        var inInsert = false
        var insertIndent = -1
        for (raw in text.lines()) {
            val line = raw.substringBefore(" #").trimEnd()
            if (line.isBlank() || line.trimStart().startsWith("#")) continue
            val indent = line.length - line.trimStart().length
            val t = line.trim()
            // Top-level row start: "- insert:" or "- id: x"
            if (indent == 0 && t.startsWith("-")) {
                val body = t.removePrefix("-").trim()
                inInsert = body.startsWith("insert:")
                insertIndent = -1
                if (body.startsWith("id:")) topIds += unq(body.removePrefix("id:"))
                continue
            }
            if (indent > 0 && !inInsert && t.startsWith("insert:") && indent <= 2) { inInsert = true; insertIndent = -1; continue }
            if (inInsert) {
                val b = t.removePrefix("-").trim()
                if (t.startsWith("-") && (insertIndent < 0 || indent <= insertIndent)) insertIndent = indent
                if (insertIndent >= 0 && indent <= insertIndent + 2) {
                    if (b.startsWith("name:")) inserted += unq(b.removePrefix("name:"))
                    if (b.startsWith("id:")) insertedIds += unq(b.removePrefix("id:"))
                }
            }
        }
        return Info(inserted, topIds.filter { it !in insertedIds })
    }

    private fun unq(s: String) = s.trim().trim('\'', '"')
}

/** What the host reported for a plugin (persisted on the store record). */
data class HostResult(
    /** RUNNING | SKILLS | CONSENT (waiting for 主人's approval; [missing] = what to approve) | FAILED | BLOCKED | STOPPED */
    val state: String,
    val missing: List<String>,
    val requested: List<String>,
    val error: String?,
    val skills: List<String>,
    val node: String?,
    val at: Long,
    /** npm package name of the plugin inside Omega's DSH profile (null before the first install). */
    val pkg: String? = null,
) {
    fun toJson(): JSONObject = JSONObject().put("state", state).put("missing", JSONArray(missing)).put("requested", JSONArray(requested))
        .put("error", error ?: "").put("skills", JSONArray(skills)).put("node", node ?: "").put("at", at).put("pkg", pkg ?: "")

    companion object {
        fun from(j: JSONObject?): HostResult? = j?.let {
            fun arr(k: String) = it.optJSONArray(k)?.let { a -> List(a.length()) { i -> a.optString(i) } } ?: emptyList()
            HostResult(it.optString("state"), arr("missing"), arr("requested"), it.optString("error").ifBlank { null }, arr("skills"),
                it.optString("node").ifBlank { null }, it.optLong("at"), it.optString("pkg").ifBlank { null })
        }
    }
}

/** The 45-entry npm `dsh-mobile-plugin-catalog` (CC0): extra evidence for 手机能用. */
object DshMobileCatalog {
    private val state = MutableStateFlow<Set<String>>(emptySet())
    val entries: StateFlow<Set<String>> get() = state
    /** "owner/name" (lowercase) → (DSH install spec, npm package or null), from plugins[].install / .npm. */
    @Volatile var specs: Map<String, Pair<String, String?>> = emptyMap()
        private set
    @Volatile private var loading = false

    fun contains(fullName: String) = fullName.lowercase() in state.value

    suspend fun ensure(ctx: Context) = withContext(Dispatchers.IO) {
        if (state.value.isNotEmpty() || loading) return@withContext
        loading = true
        try {
            val f = File(PluginStore.storeDir(ctx), "mobile-catalog.json")
            val fresh = f.exists() && System.currentTimeMillis() - f.lastModified() < 24 * 3600_000L
            val text = (if (fresh) f.readText() else null) ?: listOf(
                "https://registry.npmmirror.com/dsh-mobile-plugin-catalog/latest/files/plugins.json",
                "https://cdn.jsdelivr.net/npm/dsh-mobile-plugin-catalog/plugins.json",
                "https://unpkg.com/dsh-mobile-plugin-catalog/plugins.json",
            ).firstNotNullOfOrNull { u -> runCatching { get(u) }.getOrNull()?.takeIf { it.trimStart().startsWith("{") } }
                ?.also { runCatching { f.writeText(it) } }
            ?: f.takeIf { it.exists() }?.readText()
            if (text != null) { specs = parseSpecs(text); state.value = parse(text) }
        } finally { loading = false }
    }

    /** plugins[].{owner,name} or plugins[].url → "owner/name" (lowercase). Pure. */
    fun parse(text: String): Set<String> = runCatching {
        val a = JSONObject(text).optJSONArray("plugins") ?: JSONArray()
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val owner = o.optString("owner"); val name = o.optString("name")
            if (owner.isNotBlank() && name.isNotBlank()) "$owner/$name".lowercase()
            else o.optString("url").removePrefix("https://github.com/").trim('/').lowercase().takeIf { it.count { c -> c == '/' } == 1 }
        }.toSet()
    }.getOrDefault(emptySet())

    /** plugins[].install ("dsh plugin --profile web add <spec>") → spec. Pure. */
    fun parseSpecs(text: String): Map<String, Pair<String, String?>> = runCatching {
        val a = JSONObject(text).optJSONArray("plugins") ?: JSONArray()
        (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val key = "${o.optString("owner")}/${o.optString("name")}".lowercase()
            val spec = o.optString("install").substringAfter(" add ", "").trim().ifBlank { return@mapNotNull null }
            key to (spec to o.optString("npm").ifBlank { null })
        }.toMap()
    }.getOrDefault(emptyMap())

    private fun get(u: String): String {
        val c = (URL(u).openConnection() as HttpURLConnection).apply {
            connectTimeout = 8_000; readTimeout = 15_000; instanceFollowRedirects = true
            setRequestProperty("User-Agent", "Mibot-Android")
        }
        try {
            if (c.responseCode !in 200..299) throw java.io.IOException("HTTP ${c.responseCode}")
            return c.inputStream.bufferedReader().use { it.readText() }
        } finally { c.disconnect() }
    }
}

/**
 * [omega 1.0.5] DSH plugin host on the REAL DeepSeek Harness (@deepseek-ai/dsh, MIT).
 *
 *  - Runtime: assets/omega/dsh/{setup.sh,omega-dsh.mjs} are copied to [RT_IN] in the Alpine 3.23
 *    sandbox; setup.sh installs Alpine's Node 24 + npm + git and @deepseek-ai/dsh [DSH_VERSION].
 *  - Plugins are installed with DSH's own plugin manager into one profile ([PROFILE]):
 *    `omega-dsh.mjs add <spec>`. Build scripts / version exemptions are never applied silently:
 *    the first attempt runs without `--consent`; what DSH refuses comes back as state CONSENT
 *    and the plugin page asks 主人, whose 「允许并安装」 re-runs the add with `--consent`.
 *  - One `omega-dsh.mjs serve` process boots the profile (DSH's own runProfile) and serves the
 *    DSH web UI on 127.0.0.1:[PORT]; its `status` reports each plugin's loader fibers and the
 *    tools each plugin registered, which are mirrored into [DshToolRegistry] for the agent.
 *  - 停止 removes the plugin from the DSH profile (its files stay installed in Omega);
 *    启动 adds it again.
 */
object DshHostManager {
    private const val TAG = "DshHost"
    const val DSH_VERSION = "0.2.2-rc.5"
    const val PROFILE = "omega"
    const val PORT = 18790
    private const val RT_ASSET = "omega/dsh"
    const val RT_IN = "/root/.omega/dsh"
    private const val REGISTRY = "https://registry.npmmirror.com"
    /** Log key for the shared DSH process. */
    const val SERVER_LOG = "DSH"

    data class Live(
        val phase: Phase,
        val progress: String? = null,
        val commands: List<String> = emptyList(),
        /** What 主人 has to approve before the install can continue (phase CONSENT). */
        val consent: List<String> = emptyList(),
    )
    enum class Phase { IDLE, PREPARING, CONSENT, RUNNING, PENDING, FAILED, BLOCKED }

    private val _live = MutableStateFlow<Map<String, Live>>(emptyMap())
    val live: StateFlow<Map<String, Live>> get() = _live
    private val _logs = MutableStateFlow<Map<String, List<String>>>(emptyMap())
    val logs: StateFlow<Map<String, List<String>>> get() = _logs
    private val _webUrl = MutableStateFlow<String?>(null)
    /** DSH web UI address (with its access token) while the DSH process runs. */
    val webUrl: StateFlow<String?> get() = _webUrl

    @Volatile private var server: DshHostBridge? = null
    @Volatile private var runtimeVersion: String? = null
    private val runtimeLock = Mutex()
    private val serverLock = Mutex()
    private val opLock = Mutex()

    private fun setLive(fullName: String, l: Live) { _live.value = _live.value + (fullName to l) }

    fun log(ctx: Context, fullName: String, line: String) {
        val ts = java.text.SimpleDateFormat("HH:mm:ss", java.util.Locale.US).format(java.util.Date())
        val l = "$ts $line"
        _logs.value = _logs.value + (fullName to ((_logs.value[fullName] ?: loadLog(ctx, fullName)) + l).takeLast(400))
        runCatching { logFile(ctx, fullName).appendText(l + "\n") }
    }

    fun logLines(ctx: Context, fullName: String): List<String> = _logs.value[fullName] ?: loadLog(ctx, fullName)

    private fun logFile(ctx: Context, fullName: String) = File(PluginStore.storeDir(ctx), fullName.replace('/', '_').replace('#', '_').lowercase() + ".host.log")
    private fun loadLog(ctx: Context, fullName: String): List<String> = runCatching {
        val f = logFile(ctx, fullName)
        if (f.length() > 256_000) { val keep = f.readLines().takeLast(400); f.writeText(keep.joinToString("\n", postfix = "\n")); keep }
        else f.readLines().takeLast(400)
    }.getOrDefault(emptyList())

    fun clearLog(ctx: Context, fullName: String) { _logs.value = _logs.value + (fullName to emptyList()); runCatching { logFile(ctx, fullName).delete() } }

    fun isRunning(fullName: String) = server?.isAlive == true && _live.value[fullName]?.phase == Phase.RUNNING

    // ------------------------------------------------------------ static facts of an installed plugin

    data class Local(val pkg: JSONObject?, val pkgText: String?, val patchText: String?, val patch: DshPatch.Info?)

    fun readLocal(p: InstalledPlugin): Local {
        val dir = File(p.dir)
        val pkgText = File(dir, "package.json").takeIf { it.isFile }?.readText()
        val pkg = pkgText?.let { runCatching { JSONObject(it) }.getOrNull() }
        val rel = pkg?.optJSONObject("dsh")?.optJSONObject("bundle")?.optString("patch")?.ifBlank { null }
        val patchText = rel?.let { File(dir, it.removePrefix("./")).takeIf { f -> f.isFile && f.canonicalPath.startsWith(dir.canonicalPath) }?.readText() }
        return Local(pkg, pkgText, patchText, patchText?.let { DshPatch.analyze(it) })
    }

    fun isDshPlugin(p: InstalledPlugin): Boolean = readLocal(p).pkg?.has("dsh") == true

    /**
     * DSH install spec for a plugin: the mobile catalog's own `install` line when listed, else the
     * GitHub source (`owner/repo#sub/dir` → `github:owner/repo#path:/sub/dir`). Pure apart from the catalog cache.
     */
    fun specFor(fullName: String): Pair<String, String?> {
        DshMobileCatalog.specs[fullName.lowercase()]?.let { return it }
        val repo = fullName.substringBefore('#')
        val sub = fullName.substringAfter('#', "").trim('/')
        return (if (sub.isEmpty()) "github:$repo" else "github:$repo#path:/$sub") to null
    }

    // ------------------------------------------------------------ start / stop

    /** Host work outlives the plugin page (leaving the page must not cancel a start). */
    private val scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + Dispatchers.IO)

    /** [consent] = 主人 tapped 「允许并安装」 for what the last attempt listed. */
    fun launchStart(ctx: Context, fullName: String, restart: Boolean = false, consent: Boolean = false) {
        if (_live.value[fullName]?.phase == Phase.PREPARING) return
        setLive(fullName, Live(Phase.PREPARING, "准备中…"))
        val app = ctx.applicationContext
        scope.launch { start(app, fullName, consent = consent, reboot = restart) }
    }

    fun launchStop(ctx: Context, fullName: String) { val app = ctx.applicationContext; scope.launch { stop(app, fullName) } }

    /** Never throws. */
    suspend fun start(ctx: Context, fullName: String, consent: Boolean = false, reboot: Boolean = false): HostResult? = try {
        opLock.withLock { startInner(ctx, fullName, consent, reboot) }.also { if (it == null) setLive(fullName, Live(Phase.IDLE)) }
    } catch (e: kotlinx.coroutines.CancellationException) {
        throw e
    } catch (e: Throwable) {
        Log.w(TAG, "start $fullName", e)
        fail(ctx, fullName, "宿主异常：${e.javaClass.simpleName}: ${e.message}")
    }

    private suspend fun startInner(ctx: Context, fullName: String, consent: Boolean, reboot: Boolean): HostResult? = withContext(Dispatchers.IO) {
        val p = PluginStore.get(ctx, fullName) ?: return@withContext null
        if (isRunning(fullName) && !reboot) return@withContext p.host
        val local = readLocal(p)
        DshPolicy.blockReason(fullName, local.pkgText, local.patchText)?.let { why ->
            log(ctx, fullName, "不支持：$why")
            return@withContext finish(ctx, fullName, HostResult("BLOCKED", emptyList(), emptyList(), why, emptyList(), null, now()))
        }
        val pkg = local.pkg
            ?: return@withContext finish(ctx, fullName, HostResult("FAILED", emptyList(), emptyList(), "缺少 package.json（不是 DSH 插件）", emptyList(), null, now()))
        if (pkg.optJSONObject("dsh") == null)
            return@withContext finish(ctx, fullName, HostResult("FAILED", emptyList(), emptyList(), "package.json 没有 dsh 清单，不是 DSH 插件", emptyList(), null, now()))

        fun prog(s: String) { setLive(fullName, Live(Phase.PREPARING, s)); log(ctx, fullName, s) }
        val node = ensureRuntime(ctx) { prog(it) } ?: return@withContext fail(ctx, fullName, runtimeError ?: "DSH 运行环境安装失败")

        // Install into the DSH profile with DSH's own plugin manager (unless already there).
        var dshPkg = p.host?.pkg?.takeIf { it in profileDeps(ctx) }
        if (dshPkg == null) {
            DshMobileCatalog.ensure(ctx)
            val (spec, catalogNpm) = specFor(fullName)
            val npmName = catalogNpm ?: pkg.optString("name").takeIf { it.isNotBlank() && !pkg.optBoolean("private") }
            prog("用 DSH 插件管理器安装 $spec …")
            val args = mutableListOf("add", spec, "--registry", REGISTRY)
            if (npmName != null && spec.startsWith("github:")) args += listOf("--npm-name", npmName)
            if (consent) args += "--consent"
            val r = dshOp(ctx, fullName, args, 1_200_000)
            r.optJSONArray("notes").strings().forEach { log(ctx, fullName, it) }
            r.optJSONArray("applied")?.let { a -> for (i in 0 until a.length()) log(ctx, fullName, "已按 主人 的授权放行：" + a.optJSONObject(i)?.optString("text")) }
            if (!r.optBoolean("ok")) {
                val needs = r.optJSONArray("consent")?.let { a -> List(a.length()) { a.optJSONObject(it)?.optString("text").orEmpty() } }?.filter { it.isNotBlank() }.orEmpty()
                if (needs.isNotEmpty() && !consent) {
                    log(ctx, fullName, "需要 主人 授权：" + needs.joinToString("；"))
                    val h = HostResult("CONSENT", needs, emptyList(), "安装需要授权", emptyList(), node, now())
                    PluginStore.update(ctx, fullName) { it.copy(host = h, status = PluginStatus.IDLE, note = null) }
                    setLive(fullName, Live(Phase.CONSENT, consent = needs))
                    return@withContext h
                }
                return@withContext fail(ctx, fullName, "DSH 安装失败：" + (r.optString("error").ifBlank { "未知错误（见日志）" }))
            }
            dshPkg = r.optString("pkg").ifBlank { null } ?: return@withContext fail(ctx, fullName, "DSH 安装完成但没有找到插件包名")
            log(ctx, fullName, "已装入 DSH 配置 $PROFILE：$dshPkg（${r.optString("spec")}）")
            PluginStore.update(ctx, fullName) { it.copy(host = (it.host ?: HostResult("STOPPED", emptyList(), emptyList(), null, emptyList(), node, now())).copy(pkg = dshPkg)) }
        }

        prog("启动 DSH（Node $node）并加载插件 …")
        val st = restartServer(ctx) ?: return@withContext fail(ctx, fullName, serverError ?: "DSH 没有返回状态")
        val mine = st.optJSONArray("plugins").objects().firstOrNull { it.optString("pkg") == dshPkg }
        if (st.optString("phase") == "failed") return@withContext fail(ctx, fullName, st.optString("error").ifBlank { "DSH 启动失败" })
        if (mine == null) return@withContext fail(ctx, fullName, "DSH 插件管理器没有列出 $dshPkg")
        val tools = mine.optJSONArray("tools").strings()
        if (!mine.optBoolean("ok")) {
            DshToolRegistry.clear(fullName)
            return@withContext finish(ctx, fullName, HostResult("FAILED", emptyList(), tools, mine.optString("error").ifBlank { "加载失败（见日志）" }, emptyList(), node, now(), dshPkg))
        }
        // Skill-only plugins: DSH mounts them itself; they are also imported as Omega skills.
        val imported = mutableListOf<String>()
        if (local.patch?.skillOnly == true) {
            File(p.dir).walkTopDown().maxDepth(5).onEnter { it.name != "node_modules" && !it.name.startsWith(".") }
                .filter { it.isFile && it.name == "SKILL.md" }.forEach { md -> importSkill(ctx, p, md.parentFile!!)?.let { imported += it } }
            if (imported.isNotEmpty()) log(ctx, fullName, "已导入技能：${imported.joinToString()}")
        }
        log(ctx, fullName, "DSH 报告：已加载（${mine.optJSONArray("rows")?.length() ?: 0} 个条目 ACTIVE）" + if (tools.isNotEmpty()) " · 工具 ${tools.joinToString()}" else "")
        finish(ctx, fullName, HostResult(if (imported.isNotEmpty() && tools.isEmpty()) "SKILLS" else "RUNNING", emptyList(), tools, null, imported, node, now(), dshPkg))
    }

    /** D2: run one plugin tool inside DSH. Returns `{ok, output (≤ 64 KB), truncated?, timeout?}`. */
    suspend fun executeTool(fullName: String, tool: String, args: JSONObject, callId: String?, timeoutMs: Long = 60_000): JSONObject {
        val b = server?.takeIf { it.isAlive } ?: throw IllegalStateException("DSH 未运行")
        val params = JSONObject().put("name", tool).put("args", args).put("timeoutMs", timeoutMs)
        if (callId != null) params.put("callId", callId)
        return b.request("tools.execute", params, timeoutMs + 5_000) as? JSONObject
            ?: JSONObject().put("ok", false).put("output", "DSH 没有返回结果")
    }

    /** DSH plugin commands live in the DSH web UI (slash commands of its chat); Omega does not proxy them. */
    suspend fun runCommand(fullName: String, name: String, args: JSONObject = JSONObject()): String =
        throw IllegalStateException("DSH 插件命令请在「打开 DSH 界面」里使用")

    suspend fun stop(ctx: Context, fullName: String) = withContext(Dispatchers.IO) {
        opLock.withLock {
            DshToolRegistry.clear(fullName)
            val p = PluginStore.get(ctx, fullName)
            val pkg = p?.host?.pkg
            if (pkg != null && runtimeReady(ctx)) {
                val r = dshOp(ctx, fullName, listOf("remove", pkg), 300_000)
                log(ctx, fullName, if (r.optBoolean("ok")) "已从 DSH 配置移除 $pkg" else "从 DSH 移除失败：${r.optString("error")}")
            }
            val skills = p?.host?.skills.orEmpty()
            skills.forEach { id -> runCatching { skillRepo(ctx)?.setEnabled(id, false) } }
            if (skills.isNotEmpty()) log(ctx, fullName, "已停用技能：${skills.joinToString()}")
            setLive(fullName, Live(Phase.IDLE))
            PluginStore.update(ctx, fullName) { cur ->
                cur.copy(status = PluginStatus.IDLE, note = null, host = cur.host?.copy(state = "STOPPED", pkg = null))
            }
            // Reload DSH for whatever is still installed (or stop it when nothing is left running).
            if (pkg != null) { if (_live.value.values.any { it.phase == Phase.RUNNING }) restartServer(ctx) else stopServer() }
            log(ctx, fullName, "已停止")
        }
        com.openminis.app.mibot.feed.Feed.pluginEvent(ctx, fullName, "stopped")
    }

    /** Uninstall hook: remove from DSH, delete imported skills. */
    suspend fun forget(ctx: Context, fullName: String) = withContext(Dispatchers.IO) {
        val p = PluginStore.get(ctx, fullName) ?: return@withContext
        if (p.host?.pkg != null) runCatching { stop(ctx, fullName) }
        DshToolRegistry.clear(fullName)
        p.host?.skills.orEmpty().forEach { id -> runCatching { skillRepo(ctx)?.delete(id) } }
        _live.value = _live.value - fullName
        clearLog(ctx, fullName)
    }

    private fun finish(ctx: Context, fullName: String, r: HostResult): HostResult {
        val phase = when (r.state) {
            "RUNNING", "SKILLS" -> Phase.RUNNING
            "PENDING" -> Phase.PENDING
            "CONSENT" -> Phase.CONSENT
            "BLOCKED" -> Phase.BLOCKED
            else -> Phase.FAILED
        }
        setLive(fullName, Live(phase, consent = if (phase == Phase.CONSENT) r.missing else emptyList()))
        PluginStore.update(ctx, fullName) {
            it.copy(host = r.copy(pkg = r.pkg ?: it.host?.pkg), status = if (phase == Phase.RUNNING) PluginStatus.RUNNING else PluginStatus.IDLE,
                note = if (r.state == "SKILLS") "运行中 · 已导入 ${r.skills.size} 个技能" else null)
        }
        com.openminis.app.mibot.feed.Feed.pluginHostState(ctx, fullName, r.state, r.error)
        if (phase == Phase.FAILED) raiseIssue(ctx, fullName, "插件「${fullName.substringAfterLast('/')}」启动失败", r.error)
        else if (phase == Phase.RUNNING) com.omegabot.core.OmegaIssues.success(ctx, issueKey(fullName))
        return r
    }

    private fun issueKey(fullName: String) = com.omegabot.core.OmegaIssues.KEY_DSH + ":" + fullName.lowercase()

    /**
     * [omega 1.0.5] A DSH failure is told to 主人 at once (首页 notice + system notification) with
     * the concrete Chinese cause and 重试 / 打开插件 buttons. Sandbox (proot/rootfs) causes go
     * under the 沙箱 key so they point at the sandbox page instead.
     */
    private fun raiseIssue(ctx: Context, fullName: String, title: String, error: String?) {
        val I = com.omegabot.core.OmegaIssues
        val reason = com.omegabot.core.OmegaErrors.zh(error?.lines()?.firstOrNull { it.isNotBlank() }?.take(200) ?: "")
        val app = ctx.applicationContext
        if (error?.startsWith("Linux 沙箱不可用") == true) {
            I.onRetry(I.KEY_SANDBOX) { c -> launchStart(c, fullName, restart = true) }
            I.failure(app, I.KEY_SANDBOX, "Linux 沙箱（proot）启动失败", reason, listOf(
                com.omegabot.core.OmegaIssues.Fix("重试", "retry"),
                com.omegabot.core.OmegaIssues.Fix("沙箱与运行环境", "open:" + com.openminis.app.mibot.sandbox.SandboxRoutes.SANDBOX),
            ), after = 1)
            return
        }
        val key = issueKey(fullName)
        I.onRetry(key) { c -> launchStart(c, fullName, restart = true) }
        I.failure(app, key, title, reason, listOf(
            com.omegabot.core.OmegaIssues.Fix("重试", "retry"),
            com.omegabot.core.OmegaIssues.Fix("打开插件", "open:" + PluginRoutes.detail(fullName)),
        ), after = 1)
    }

    private fun fail(ctx: Context, fullName: String, why: String): HostResult {
        log(ctx, fullName, "失败：$why")
        return finish(ctx, fullName, HostResult("FAILED", emptyList(), emptyList(), why, emptyList(), runtimeVersion, now(),
            PluginStore.get(ctx, fullName)?.host?.pkg))
    }

    // ------------------------------------------------------------ runtime (Node 24 + DSH)

    @Volatile var runtimeError: String? = null
        private set

    internal fun runtimeReady(ctx: Context): Boolean = runCatching {
        File(RootfsManager.getInstance(ctx).rootfsDir, "${RT_IN.removePrefix("/")}/node_modules/@deepseek-ai/dsh/package.json").isFile
    }.getOrDefault(false)

    /** Boots the sandbox, refreshes the host scripts and runs setup.sh. Returns the Node version or null ([runtimeError]). */
    suspend fun ensureRuntime(ctx: Context, progress: (String) -> Unit): String? = runtimeLock.withLock {
        runtimeError = null
        progress("检查 Linux 沙箱 …")
        val rf = RootfsManager.getInstance(ctx)
        runCatching {
            if (!rf.isInstalled) { progress("首次使用：解压内置 Alpine 3.23 沙箱 …"); rf.installIfNeeded() }
            rf.installProotIfNeeded()
            if (!PRootKernel.isBooted) PRootKernel.boot(ctx)
        }.onFailure { runtimeError = "Linux 沙箱不可用：${it.message}"; return null }
        runCatching {
            val dest = File(rf.rootfsDir, RT_IN.removePrefix("/")).apply { mkdirs() }
            for (n in ctx.assets.list(RT_ASSET).orEmpty()) ctx.assets.open("$RT_ASSET/$n").use { i -> File(dest, n).outputStream().use { o -> i.copyTo(o) } }
        }.onFailure { runtimeError = "DSH 宿主脚本复制失败：${it.message}"; return null }
        runtimeVersion?.takeIf { runtimeReady(ctx) }?.let { return it }
        var ok: String? = null
        var bad: String? = null
        val r = ShellExecutor.execute(ctx, "sh $RT_IN/setup.sh $RT_IN $DSH_VERSION $REGISTRY 2>&1", 1_800_000) { line ->
            val l = line.trim()
            when {
                l.startsWith("PROGRESS ") -> progress(l.removePrefix("PROGRESS "))
                l.startsWith("SETUP_OK ") -> ok = l.removePrefix("SETUP_OK ")
                l.startsWith("SETUP_FAIL ") -> bad = l.removePrefix("SETUP_FAIL ")
                l.isNotEmpty() -> Log.d(TAG, "setup: $l")
            }
        }
        if (ok == null) {
            ok = Regex("""SETUP_OK (\S+) (\S+)""").find(r.output)?.groupValues?.let { "${it[1]} ${it[2]}" }
            bad = bad ?: Regex("""SETUP_FAIL (.+)""").find(r.output)?.groupValues?.get(1)
        }
        val o = ok ?: run { runtimeError = bad ?: ("DSH 运行环境安装失败（退出码 ${r.exitCode}）：" + r.output.trim().takeLast(200)); return null }
        runtimeVersion = o.substringBefore(' ').removePrefix("v")
        progress("DSH 运行环境就绪：Node ${runtimeVersion} · DSH ${o.substringAfter(' ')}")
        runtimeVersion
    }

    private fun envPrefix() = "cd $RT_IN && export HOME=/root OMEGA_DSH_ROOT=$RT_IN OMEGA_DSH_PROFILE=$PROFILE LANG=C.UTF-8 NODE_OPTIONS=--max-old-space-size=1536 &&"

    /** One `omega-dsh.mjs` op; returns its `OMEGA_DSH {json}` result (or `{ok:false,error}`). */
    private suspend fun dshOp(ctx: Context, fullName: String, args: List<String>, timeoutMs: Long): JSONObject {
        var res: JSONObject? = null
        val r = ShellExecutor.execute(ctx, "${envPrefix()} node omega-dsh.mjs ${args.joinToString(" ") { shq(it) }} 2>&1", timeoutMs) { line ->
            val l = line.trim()
            if (l.startsWith("OMEGA_DSH ")) res = runCatching { JSONObject(l.removePrefix("OMEGA_DSH ")) }.getOrNull()
            else if (l.isNotEmpty()) log(ctx, fullName, l.take(400))
        }
        if (res == null) res = r.output.lines().lastOrNull { it.startsWith("OMEGA_DSH ") }?.let { runCatching { JSONObject(it.removePrefix("OMEGA_DSH ")) }.getOrNull() }
        return res ?: JSONObject().put("ok", false).put("error", "omega-dsh 没有结果（退出码 ${r.exitCode}）：" + r.output.trim().takeLast(300))
    }

    /** DEBUG (debug.dsh.exec): one raw omega-dsh.mjs op, logged under [SERVER_LOG]. */
    suspend fun debugOp(ctx: Context, args: List<String>, timeoutMs: Long): JSONObject = opLock.withLock { dshOp(ctx, SERVER_LOG, args, timeoutMs) }

    private fun profileDeps(ctx: Context): Set<String> = runCatching {
        val f = File(RootfsManager.getInstance(ctx).rootfsDir, "root/.dsh/profiles/$PROFILE/package.json")
        JSONObject(f.readText()).optJSONObject("dependencies")?.keys()?.asSequence()?.toSet().orEmpty()
    }.getOrDefault(emptySet())

    // ------------------------------------------------------------ the DSH process

    @Volatile private var serverError: String? = null

    private suspend fun stopServer() = serverLock.withLock {
        runCatching { server?.stop() }
        server = null
        _webUrl.value = null
    }

    /** (Re)boots DSH on the profile and waits for its first status. Returns the status or null ([serverError]). */
    private suspend fun restartServer(ctx: Context): JSONObject? = serverLock.withLock {
        serverError = null
        runCatching { server?.stop() }
        server = null
        _webUrl.value = null
        val latch = kotlinx.coroutines.CompletableDeferred<JSONObject>()
        val urlRe = Regex("""https?://127\.0\.0\.1:\d+/\S*token=[\w\-]+""")
        val b = runCatching {
            DshHostBridge.spawn(ctx, "${envPrefix()} exec node omega-dsh.mjs serve --port $PORT",
                onNotify = { m, params ->
                    when (m) {
                        "hello" -> log(ctx, SERVER_LOG, "DSH ${params?.optString("dsh")} · Node ${params?.optString("node")} · 配置 ${params?.optString("profile")}")
                        "status" -> if (params != null) { applyStatus(ctx, params); latch.complete(params) }
                        else -> Unit
                    }
                },
                onLog = { line ->
                    urlRe.find(line)?.let { _webUrl.value = it.value }
                    log(ctx, SERVER_LOG, line.take(400))
                },
                onExit = { code ->
                    log(ctx, SERVER_LOG, "DSH 进程退出（$code）")
                    latch.completeExceptionally(IllegalStateException("DSH 进程退出（$code）"))
                    if (server?.isAlive != true) {
                        _webUrl.value = null
                        val wasRunning = _live.value.filterValues { it.phase == Phase.RUNNING }.keys
                        wasRunning.forEach { fn ->
                            DshToolRegistry.clear(fn)
                            setLive(fn, Live(if (code == 0) Phase.IDLE else Phase.FAILED))
                        }
                        // [omega 1.0.5] A crash of the shared DSH process is a background failure.
                        if (code != 0 && wasRunning.isNotEmpty()) {
                            val I = com.omegabot.core.OmegaIssues
                            val tail = logLines(ctx, SERVER_LOG).takeLast(6).lastOrNull { l -> Regex("(?i)error|fail|killed|signal|ENOMEM|错误|失败").containsMatchIn(l) }
                            val first = wasRunning.first()
                            I.onRetry(I.KEY_DSH) { c -> wasRunning.forEach { fn -> launchStart(c, fn, restart = true) } }
                            I.failure(ctx.applicationContext, I.KEY_DSH, "DSH 插件宿主意外退出",
                                "DSH 进程退出（退出码 $code）" + (tail?.let { "：" + com.omegabot.core.OmegaErrors.zh(it.substringAfter(' ').take(160)) } ?: "，" + (if (code == 137 || code == 9) "多半是内存不够被系统杀掉" else "没有留下错误信息")) +
                                    "；受影响的插件：" + wasRunning.joinToString("、") { it.substringAfterLast('/') },
                                listOf(com.omegabot.core.OmegaIssues.Fix("重试", "retry"), com.omegabot.core.OmegaIssues.Fix("打开插件", "open:" + PluginRoutes.detail(first))), after = 1)
                        }
                    }
                })
        }.getOrElse { serverError = "无法启动 DSH：${it.message}"; return null }
        server = b
        runCatching { kotlinx.coroutines.withTimeout(300_000) { latch.await() } }.getOrElse {
            serverError = "DSH 未返回状态：${it.message}"
            runCatching { b.stop() }; server = null
            return null
        }.also { if (it.optString("phase") == "loaded") seedTools(ctx, b) }
    }

    /** Update every installed plugin from one DSH status (a restart re-loads them all). */
    private fun applyStatus(ctx: Context, st: JSONObject) {
        val byPkg = st.optJSONArray("plugins").objects().associateBy { it.optString("pkg") }
        PluginStore.flow(ctx).value.values.forEach { p ->
            val pkg = p.host?.pkg ?: return@forEach
            val s = byPkg[pkg] ?: return@forEach
            val cur = _live.value[p.fullName]?.phase
            if (cur == Phase.PREPARING) return@forEach // its own start reports it
            setLive(p.fullName, Live(if (s.optBoolean("ok")) Phase.RUNNING else Phase.FAILED))
        }
    }

    /** Mirror each running plugin's DSH tools into the agent's registry. */
    private suspend fun seedTools(ctx: Context, b: DshHostBridge) {
        val all = runCatching { b.request("tools.list", timeoutMs = 15_000) as? JSONArray }.getOrNull() ?: return
        val byPkg = all.objects().groupBy { it.optString("pkg") }
        PluginStore.flow(ctx).value.values.forEach { p ->
            val pkg = p.host?.pkg ?: return@forEach
            val specs = byPkg[pkg].orEmpty().mapNotNull { DshToolSpec.fromJson(it) }
            if (specs.isEmpty()) DshToolRegistry.clear(p.fullName) else DshToolRegistry.updateTools(p.fullName, specs)
        }
    }

    // ------------------------------------------------------------ skills

    private fun skillRepo(ctx: Context) = runCatching { (ctx.applicationContext as com.openminis.app.MinisApp).skillRepository }.getOrNull()

    /** Import one SKILL.md directory as an Omega skill (+ its sibling files). Returns the skill id. */
    fun importSkill(ctx: Context, p: InstalledPlugin, dir: File): String? {
        val repo = skillRepo(ctx) ?: return null
        val md = File(dir, "SKILL.md").takeIf { it.isFile }?.readText() ?: return null
        val skill = runCatching { repo.importFromContent(md, com.openminis.app.data.repository.SkillRepository.ImportSource.URL, "https://github.com/${p.fullName}") }
            .onFailure { Log.w(TAG, "skill import: ${it.message}") }.getOrNull() ?: return null
        var budget = 20L * 1024 * 1024
        dir.walkTopDown().onEnter { it == dir || (!it.name.startsWith(".") && it.name != "node_modules") }.forEach { f ->
            if (!f.isFile || f.name == "SKILL.md" || f.name.startsWith(".")) return@forEach
            if (f.length() > 2 * 1024 * 1024 || f.length() > budget) return@forEach
            val rel = f.relativeTo(dir).path
            if (rel.contains("..")) return@forEach
            runCatching {
                val out = File(repo.skillFileHostPath(skill.id, rel))
                out.parentFile?.mkdirs(); f.copyTo(out, overwrite = true); budget -= f.length()
            }
        }
        runCatching { repo.setEnabled(skill.id, true) }
        return skill.id
    }

    private fun JSONArray?.strings(): List<String> = this?.let { a -> List(a.length()) { a.optString(it) } }?.filter { it.isNotBlank() } ?: emptyList()
    private fun JSONArray?.objects(): List<JSONObject> = this?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it) } } ?: emptyList()
    private fun shq(s: String) = "'" + s.replace("'", "'\\''") + "'"
    private fun now() = System.currentTimeMillis()
}
