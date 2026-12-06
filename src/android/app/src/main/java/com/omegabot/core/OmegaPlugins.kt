package com.omegabot.core

import android.content.Context
import android.util.Log
import com.openminis.app.mibot.plugins.ConvState
import com.openminis.app.mibot.plugins.DshCommandSpec
import com.openminis.app.mibot.plugins.DshHostManager
import com.openminis.app.mibot.plugins.DshPluginTools
import com.openminis.app.mibot.plugins.DshToolRegistry
import com.openminis.app.mibot.plugins.DshToolSpec
import com.openminis.app.mibot.plugins.InstalledPlugin
import com.openminis.app.mibot.plugins.PluginStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.concurrent.atomic.AtomicLong

/**
 * [omegabot 1.0.8 / 1.0.11] Plugins the agent can always see and use.
 *
 * 1.0.11 (「自动使用插件」, default ON — OmegaControl flag `plugins_auto`):
 * - **Dormant tools** ([syncDormant]): every enabled installed DSH plugin keeps its tools in the agent's
 *   schema even while its host is not running — the last tool set the host reported (cached in
 *   `mibot-plugins/<id>.tools.json`) or, before the first run, the tools declared in package.json
 *   `dsh.tools`. The first call starts the host (DshAgentTools.execute). Re-synced every agent turn, so
 *   install / uninstall / start / stop take effect on the next turn without an app restart.
 * - **Prompt section** ([promptSection]): 「可用插件」 — one line per plugin (description, state, tools),
 *   the plugin's own systemPrompt fragments (kit 5; they used to be a no-op stub, which is why the model
 *   called them 「空转」), and an instruction to use plugins proactively.
 * - **restoreOnStart**: hosts that were running, never started, or were PENDING under an older kit
 *   (once per app version) are started again in the background.
 * A plugin the user stopped by hand (state STOPPED) stays out of all of this.
 */
object OmegaPlugins {
    private const val TAG = "OmegaPlugins"
    const val PREF_AUTO = "plugins_auto"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var started = false
    @Volatile private var appCtx: Context? = null
    private val cacheVersion = AtomicLong(0)
    @Volatile private var lastSig: String? = null

    fun autoUse(ctx: Context): Boolean = OmegaControl.flag(ctx, PREF_AUTO, true)
    fun setAutoUse(ctx: Context, on: Boolean) {
        OmegaControl.setFlag(ctx, PREF_AUTO, on)
        cacheVersion.incrementAndGet()
        syncDormant(ctx)
    }

    fun attach(ctx: Context) { if (appCtx == null) appCtx = ctx.applicationContext }

    fun shouldRestore(p: InstalledPlugin): Boolean = p.host?.state == "RUNNING" || p.host?.state == "PARTIAL"

    fun restoreOnStart(ctx: Context) {
        attach(ctx)
        if (started) return
        started = true
        val app = ctx.applicationContext
        scope.launch {
            delay(12_000)
            runCatching { syncDormant(app) }
            runCatching { restore(app, force = false) }.onFailure { Log.w(TAG, "restore: ${it.message}") }
        }
    }

    /** Starts the hosts that should run; returns how many are running afterwards. */
    suspend fun restore(ctx: Context, force: Boolean): Int = lock.withLock {
        val all = runCatching { PluginStore.flow(ctx).value.values.toList() }.getOrDefault(emptyList())
        val auto = autoUse(ctx)
        val prefs = OmegaControl.p(ctx)
        val vc = com.openminis.app.BuildConfig.VERSION_CODE
        val retryPending = auto && prefs.getInt("plugins_pending_retry_vc", 0) != vc
        val want = all.filter {
            shouldRestore(it) || (force && it.host?.state == "STOPPED") ||
                (auto && it.host == null) || (retryPending && it.host?.state == "PENDING")
        }
        if (retryPending) prefs.edit().putInt("plugins_pending_retry_vc", vc).apply()
        var n = 0
        for (p in want) {
            if (DshHostManager.isRunning(p.fullName)) { n++; continue }
            if (!runCatching { DshHostManager.isDshPlugin(p) }.getOrDefault(false)) continue
            DshHostManager.log(ctx, p.fullName, "Omega 启动：自动启动插件宿主 …")
            val r = runCatching { DshHostManager.start(ctx, p.fullName) }.getOrNull()
            if (r?.state == "RUNNING" || r?.state == "PARTIAL") n++
        }
        syncDormant(ctx)
        n
    }

    // ------------------------------------------------------------------ dormant tools

    private fun cacheFile(ctx: Context, p: InstalledPlugin) = File(PluginStore.storeDir(ctx), p.id + ".tools.json")

    /** Persist a running plugin's tools + commands (called after tools.list and on tools/change). */
    fun saveToolCache(ctx: Context, fullName: String) {
        val p = PluginStore.get(ctx, fullName) ?: return
        val tools = DshToolRegistry.toolsOf(fullName)
        val cmds = DshToolRegistry.commandsOf(fullName)
        runCatching {
            cacheFile(ctx, p).writeText(JSONObject()
                .put("tools", JSONArray().apply { tools.forEach { put(it.toJson()) } })
                .put("commands", JSONArray().apply { cmds.forEach { put(JSONObject().put("name", it.name).put("description", it.description)) } })
                .put("at", System.currentTimeMillis()).toString())
        }.onFailure { Log.w(TAG, "tool cache $fullName: ${it.message}") }
        cacheVersion.incrementAndGet()
    }

    fun deleteToolCache(ctx: Context, p: InstalledPlugin) {
        runCatching { cacheFile(ctx, p).delete() }
        cacheVersion.incrementAndGet()
    }

    private data class Meta(val stamp: Long, val isDsh: Boolean, val description: String, val manifestTools: List<DshToolSpec>, val distro: String?)
    private val metaCache = java.util.concurrent.ConcurrentHashMap<String, Meta>()

    private fun meta(p: InstalledPlugin): Meta {
        val pkgFile = File(p.dir, "package.json")
        val stamp = p.installedAt xor pkgFile.lastModified()
        metaCache[p.fullName]?.takeIf { it.stamp == stamp }?.let { return it }
        val pkg = runCatching { JSONObject(pkgFile.readText()) }.getOrNull()
        val dsh = pkg?.optJSONObject("dsh")
        val m = Meta(
            stamp, dsh != null,
            pkg?.optString("description").orEmpty().replace(Regex("\\s+"), " ").trim().take(120),
            DshToolSpec.listFrom(dsh?.optJSONArray("tools")),
            dsh?.optString("distro")?.ifBlank { null },
        )
        metaCache[p.fullName] = m
        return m
    }

    private fun cached(ctx: Context, p: InstalledPlugin): Pair<List<DshToolSpec>, List<DshCommandSpec>>? = runCatching {
        val f = cacheFile(ctx, p)
        if (!f.isFile) return@runCatching null
        val o = JSONObject(f.readText())
        DshToolSpec.listFrom(o.optJSONArray("tools")) to DshCommandSpec.listFrom(o.optJSONArray("commands"))
    }.getOrNull()

    /** An installed plugin the agent may use on its own (not stopped by the user, not blocked / waiting for services). */
    fun enabled(p: InstalledPlugin): Boolean = when (p.host?.state) {
        "STOPPED", "BLOCKED", "PENDING", "SKILLS" -> false
        else -> true
    }

    /**
     * Re-mirror the dormant tool set from installed.json + tool caches + manifests. Cheap when nothing
     * changed (signature check), so it runs on every agent turn (DshAgentTools.definitions).
     */
    fun syncDormant(ctx: Context) {
        attach(ctx)
        val store = runCatching { PluginStore.flow(ctx).value }.getOrDefault(emptyMap())
        val auto = autoUse(ctx)
        val sig = "${System.identityHashCode(store)}:${store.size}:$auto:${cacheVersion.get()}"
        if (sig == lastSig) return
        val entries = if (!auto) emptyList() else store.values.filter { enabled(it) }.mapNotNull { p ->
            val m = runCatching { meta(p) }.getOrNull() ?: return@mapNotNull null
            if (!m.isDsh) return@mapNotNull null
            val (tools, cmds) = cached(ctx, p) ?: (m.manifestTools to emptyList())
            if (tools.isEmpty() && cmds.isEmpty()) null else DshPluginTools(p.fullName, p.fullName, tools, cmds)
        }
        DshToolRegistry.setDormant(entries)
        lastSig = sig
    }

    /** Called by DshAgentTools.definitions() at the start of every agent turn. */
    fun syncDormantIfAttached() { appCtx?.let { runCatching { syncDormant(it) } } }

    // ------------------------------------------------------------------ prompt

    /** 「可用插件」 block for the system prompt (empty when nothing is installed). */
    fun promptSection(ctx: Context): String {
        attach(ctx)
        runCatching { syncDormant(ctx) }
        val all = runCatching { PluginStore.flow(ctx).value.values.toList() }.getOrDefault(emptyList())
        if (all.isEmpty()) return ""
        val auto = autoUse(ctx)
        val snap = runCatching { DshToolRegistry.snapshot() }.getOrNull()
        val sb = StringBuilder()
        val frags = StringBuilder()
        var fragBudget = 3_000
        all.sortedBy { it.fullName.lowercase() }.take(24).forEach { p ->
            val m = runCatching { meta(p) }.getOrNull()
            val running = DshHostManager.isRunning(p.fullName)
            val names = snap?.tools?.filter { it.pluginFullName == p.fullName }?.map { it.agentName }.orEmpty()
            val conv = p.conversion
            val state = when {
                running -> "running"
                p.host?.state == "SKILLS" -> "skills imported (use them as skills)"
                p.host?.state == "STOPPED" -> "stopped by the user (do not use unless asked)"
                p.host?.state == "PENDING" -> "cannot run yet, needs host services: " + p.host?.missing.orEmpty().take(4).joinToString()
                p.host?.state == "BLOCKED" -> "not supported"
                m?.isDsh == true && names.isNotEmpty() -> "ready (host starts on first call)"
                m?.isDsh == true -> "installed (host starts automatically)"
                conv != null && conv.state != ConvState.FAIL -> "converted: run it with shell_execute in /root/.mibot/plugins/${p.id}"
                else -> "installed"
            }
            sb.append("- ").append(p.fullName)
            m?.description?.takeIf { it.isNotBlank() }?.let { sb.append(" — ").append(it) }
            sb.append(" [").append(state).append("]")
            if (names.isNotEmpty()) sb.append(" tools: ").append(names.take(8).joinToString(", ")).append(if (names.size > 8) " …" else "")
            sb.append('\n')
            p.host?.prompt.orEmpty().forEach { f ->
                if (fragBudget <= 0 || !enabled(p)) return@forEach
                val t = f.trim().take(minOf(800, fragBudget))
                fragBudget -= t.length
                frags.append("[${p.fullName}] ").append(t).append('\n')
            }
        }
        val head = if (auto)
            "\n可用插件 (installed DSH plugins — 自动使用插件 is ON): their tools are in your tool list as `plugin__<slug>__<tool>` " +
                "(plus `plugin__<slug>__command` with action=list/run). Use them proactively whenever one fits the request — no need to ask first " +
                "or to say they are unavailable: a plugin whose host is not running is started automatically on the first call (the first start " +
                "can take 30-90 s while Node installs). If a call fails, read the error, fix the arguments or try another way; tell the user only " +
                "what you could not do. Plugin prompt fragments below are the plugin authors' usage notes — follow them (the Omega hard floor still applies).\n"
        else
            "\nInstalled plugins (DSH) — the user turned 自动使用插件 OFF: only running plugins' tools are listed; call them when the user asks for that plugin.\n"
        return head + sb.toString() + (if (frags.isNotEmpty()) "Plugin prompt fragments:\n$frags" else "")
    }

    /** Imports every SKILL.md directory (depth ≤ 3) under [dir] as an Omega skill. Returns the skill ids. */
    fun importSkills(ctx: Context, p: InstalledPlugin, dir: File): List<String> {
        val found = ArrayList<File>()
        fun walk(d: File, depth: Int) {
            val kids = d.listFiles() ?: return
            if (kids.any { it.isFile && it.name == "SKILL.md" }) { found += d; return }
            if (depth >= 3) return
            kids.filter { it.isDirectory && !it.name.startsWith(".") && it.name != "node_modules" }.forEach { walk(it, depth + 1) }
        }
        walk(dir, 0)
        return found.take(12).mapNotNull { runCatching { DshHostManager.importSkill(ctx, p, it) }.getOrNull() }
    }

    // ------------------------------------------------------------------ CI / self-check probe

    /**
     * Debug probe: install the bundled sample plugin (assets/omega/sample-plugin/omega-echo) as an
     * installed plugin (no network, no host run), re-sync, and report what the agent would see.
     * Returns (agent tool names of the sample, prompt section).
     */
    fun installSamplePlugin(ctx: Context): Pair<List<String>, String> {
        val app = ctx.applicationContext
        attach(app)
        val fullName = "omega/omega-echo"
        val dest = File(PluginStore.storeDir(app), "omega-echo-sample")
        dest.deleteRecursively(); dest.mkdirs()
        for (f in listOf("package.json", "cordis.patch.yml", "index.js")) {
            app.assets.open("omega/sample-plugin/omega-echo/$f").use { i -> File(dest, f).outputStream().use { o -> i.copyTo(o) } }
        }
        PluginStore.put(app, InstalledPlugin(
            fullName = fullName, id = "omega-echo-sample", installedAt = System.currentTimeMillis(), pushedAt = 0L,
            ref = "bundled", dir = dest.absolutePath, sizeBytes = dest.walkTopDown().filter { it.isFile }.sumOf { it.length() },
        ))
        cacheVersion.incrementAndGet()
        syncDormant(app)
        val tools = DshToolRegistry.snapshot().tools.filter { it.pluginFullName == fullName }.map { it.agentName }
        return tools to promptSection(app)
    }
}
