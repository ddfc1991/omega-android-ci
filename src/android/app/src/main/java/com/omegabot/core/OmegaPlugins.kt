package com.omegabot.core

import android.content.Context
import android.util.Log
import com.openminis.app.mibot.plugins.DshHostManager
import com.openminis.app.mibot.plugins.DshToolRegistry
import com.openminis.app.mibot.plugins.InstalledPlugin
import com.openminis.app.mibot.plugins.PluginStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * [omegabot 1.0.8] Plugins the agent can always see.
 *
 * - [restoreOnStart]: on app start (after the sandbox had time to come up) the DSH host of
 *   every plugin that was running when the app last died is started again, one at a time,
 *   so its `plugin__*` tools are back in the agent's schema without a visit to the plugin page.
 *   A plugin the user stopped by hand (state STOPPED) stays stopped.
 * - [promptSection]: one line per installed plugin for the system prompt.
 * - [importSkills]: any SKILL.md in a freshly installed repo becomes an Omega skill at install
 *   time (no host run needed — Claude/Codex-style skill repos work right away).
 */
object OmegaPlugins {
    private const val TAG = "OmegaPlugins"
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val lock = Mutex()
    @Volatile private var started = false

    fun shouldRestore(p: InstalledPlugin): Boolean = p.host?.state == "RUNNING" || p.host?.state == "PARTIAL"

    fun restoreOnStart(ctx: Context) {
        if (started) return
        started = true
        val app = ctx.applicationContext
        scope.launch {
            delay(12_000)
            runCatching { restore(app, force = false) }.onFailure { Log.w(TAG, "restore: ${it.message}") }
        }
    }

    /** Starts the hosts that should run; returns how many are running afterwards. */
    suspend fun restore(ctx: Context, force: Boolean): Int = lock.withLock {
        val all = runCatching { PluginStore.flow(ctx).value.values.toList() }.getOrDefault(emptyList())
        val want = all.filter { shouldRestore(it) || (force && it.host?.state == "STOPPED") }
        var n = 0
        for (p in want) {
            if (DshHostManager.isRunning(p.fullName)) { n++; continue }
            if (!runCatching { DshHostManager.isDshPlugin(p) }.getOrDefault(false)) continue
            DshHostManager.log(ctx, p.fullName, "Omega 启动：自动恢复插件宿主 …")
            val r = runCatching { DshHostManager.start(ctx, p.fullName) }.getOrNull()
            if (r?.state == "RUNNING" || r?.state == "PARTIAL") n++
        }
        n
    }

    /** "Installed plugins" block for the system prompt (empty when none). */
    fun promptSection(ctx: Context): String {
        val all = runCatching { PluginStore.flow(ctx).value.values.toList() }.getOrDefault(emptyList())
        if (all.isEmpty()) return ""
        val lines = all.take(20).map { p ->
            val running = DshHostManager.isRunning(p.fullName)
            val tools = runCatching { DshToolRegistry.toolsOf(p.fullName).size }.getOrDefault(0)
            val state = when {
                running -> "running" + (if (p.host?.state == "PARTIAL") " (partial: desktop UI panels not shown)" else "")
                p.host?.state == "SKILLS" -> "imported as skills"
                p.host?.state == "PENDING" -> "waiting for host services: " + p.host?.missing.orEmpty().take(4).joinToString()
                else -> "stopped"
            }
            "- ${p.fullName}: $state" + if (tools > 0) ", $tools tools" else ""
        }
        return "\nInstalled plugins (DSH): their tools appear as `plugin__<slug>__<tool>` while running; `plugin__<slug>__command` with action=list lists commands. " +
            "A stopped plugin is started automatically when you call one of its tools.\n" + lines.joinToString("\n")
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
}
