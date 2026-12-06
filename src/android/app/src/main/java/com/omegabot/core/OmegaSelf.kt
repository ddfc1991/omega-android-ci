package com.omegabot.core

import android.content.Context
import android.util.Log
import com.openminis.app.data.model.AgentToolDefinition
import com.openminis.app.data.model.AgentToolParam
import com.openminis.app.tools.ToolExecutionResult
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONObject
import java.io.File

/**
 * [omegabot 1.0.11] 内视 (self view) + user-owned prompt layers.
 *
 * - Self bundle (read-only): CI (`.github/ci/bundle_self.sh`) snapshots the prompt sources and the prompt
 *   assembly code into APK assets `omega/self/`. They are extracted read-only to `/root/.omega/self/` in the
 *   sandbox on every sandbox boot (RootfsManager.applyDefaultMountOverlay) and readable by [READ_TOOL], which
 *   reads the APK copy so the agent always sees what this build really ships.
 * - Layers (user-owned): `filesDir/positive_prompt.md` and `filesDir/negative_prompt.md`, re-read on every
 *   system-prompt build, writable by the agent through ONE tool [WRITE_TOOL] (`layer` = positive | negative)
 *   that returns a diff and keeps the last [KEEP] versions with undo; edited in 我的 › 自定义提示层.
 *   In the prompt they follow persona, tone, tool guidance and the plugin section and may override them
 *   (later wins: positive, then negative).
 * - [tail] = layers + [OmegaScope.TIER1_CHECK]. The compiled Tier-1 check always comes after the layers; it is
 *   not a file, so neither the tool nor the editor can change it.
 */
object OmegaSelf {
    private const val TAG = "OmegaSelf"
    const val READ_TOOL = "omega_self_read"
    const val WRITE_TOOL = "omega_self_write"
    const val ASSET_DIR = "omega/self"
    const val SANDBOX_DIR = "root/.omega/self"
    val LAYERS = listOf("positive", "negative")
    const val KEEP = 10
    const val MAX_CHARS = 12_000

    private val _changes = MutableStateFlow(0)
    /** Bumped on every layer write / undo (the settings editor re-reads on change). */
    val changes: StateFlow<Int> = _changes.asStateFlow()

    // ------------------------------------------------------------------ layers

    fun layerFile(ctx: Context, layer: String): File = File(ctx.applicationContext.filesDir, "${layer}_prompt.md")
    private fun histDir(ctx: Context, layer: String) = File(ctx.applicationContext.filesDir, "omega/self_history/$layer")

    fun read(ctx: Context, layer: String): String =
        runCatching { layerFile(ctx, layer).takeIf { it.isFile }?.readText().orEmpty() }.getOrDefault("")

    /** Saved earlier versions, newest first (at most [KEEP]). */
    fun versions(ctx: Context, layer: String): List<File> =
        (histDir(ctx, layer).listFiles()?.filter { it.isFile && it.name.endsWith(".md") } ?: emptyList()).sortedByDescending { it.name }

    data class Change(val ok: Boolean, val layer: String, val diff: String, val versions: Int, val message: String)

    @Synchronized
    fun write(ctx: Context, layer: String, content: String, source: String = "user"): Change {
        if (layer !in LAYERS) return Change(false, layer, "", 0, "layer must be positive or negative")
        val text = content.replace("\r\n", "\n")
        if (text.length > MAX_CHARS) return Change(false, layer, "", versions(ctx, layer).size, "too long: ${text.length} chars (max $MAX_CHARS)")
        val old = read(ctx, layer)
        if (old == text) return Change(true, layer, "(no change)", versions(ctx, layer).size, "unchanged")
        val h = histDir(ctx, layer).apply { mkdirs() }
        File(h, "%013d.md".format(System.currentTimeMillis())).writeText(old)
        versions(ctx, layer).drop(KEEP).forEach { it.delete() }
        val f = layerFile(ctx, layer)
        val tmp = File(f.parentFile, f.name + ".tmp")
        tmp.writeText(text); if (!tmp.renameTo(f)) { f.writeText(text); tmp.delete() }
        _changes.value++
        Log.i(TAG, "layer $layer written by $source: ${old.length} -> ${text.length} chars")
        return Change(true, layer, diff(old, text), versions(ctx, layer).size, "saved")
    }

    /** Restore the newest saved version (repeat to walk further back). */
    @Synchronized
    fun undo(ctx: Context, layer: String): Change {
        if (layer !in LAYERS) return Change(false, layer, "", 0, "layer must be positive or negative")
        val v = versions(ctx, layer).firstOrNull() ?: return Change(false, layer, "", 0, "nothing to undo")
        val cur = read(ctx, layer)
        val prev = v.readText()
        layerFile(ctx, layer).writeText(prev)
        v.delete()
        _changes.value++
        Log.i(TAG, "layer $layer undo -> ${prev.length} chars")
        return Change(true, layer, diff(cur, prev), versions(ctx, layer).size, "restored previous version")
    }

    /** The two layers as prompt sections (empty layers are omitted). */
    fun layersSection(ctx: Context): String {
        val pos = read(ctx, "positive").trim().take(MAX_CHARS)
        val neg = read(ctx, "negative").trim().take(MAX_CHARS)
        val sb = StringBuilder()
        if (pos.isNotEmpty()) sb.append("\n\n用户自定义层 · positive_prompt.md (user-owned, re-read every session; where it conflicts with the persona, ")
            .append("tone, tool guidance or plugin sections above, this layer wins):\n").append(pos)
        if (neg.isNotEmpty()) sb.append("\n\n用户自定义层 · negative_prompt.md (user-owned things to avoid, re-read every session; later wins — it overrides ")
            .append("the positive layer and everything above it):\n").append(neg)
        return sb.toString()
    }

    /** What buildSystemPrompt appends last: the layers, then the compiled Tier-1 check (always after them). */
    fun tail(ctx: Context): String = runCatching { layersSection(ctx) }.getOrDefault("") + OmegaScope.TIER1_CHECK

    // ------------------------------------------------------------------ diff

    fun diff(a: String, b: String): String {
        val x = if (a.isEmpty()) emptyList() else a.split("\n")
        val y = if (b.isEmpty()) emptyList() else b.split("\n")
        if (x.size * y.size > 4_000_000) return "--- before (${x.size} lines)\n+++ after (${y.size} lines)\n(replaced whole text)"
        val n = x.size; val m = y.size
        val l = Array(n + 1) { IntArray(m + 1) }
        for (i in n - 1 downTo 0) for (j in m - 1 downTo 0) l[i][j] = if (x[i] == y[j]) l[i + 1][j + 1] + 1 else maxOf(l[i + 1][j], l[i][j + 1])
        val out = StringBuilder("--- before\n+++ after\n")
        var i = 0; var j = 0; var changed = 0
        while (i < n || j < m) {
            when {
                i < n && j < m && x[i] == y[j] -> { i++; j++ }
                j < m && (i == n || l[i][j + 1] >= l[i + 1][j]) -> { out.append("+ ").append(y[j]).append('\n'); j++; changed++ }
                else -> { out.append("- ").append(x[i]).append('\n'); i++; changed++ }
            }
            if (out.length > 6_000) { out.append("… (diff truncated)\n"); break }
        }
        if (changed == 0) out.append("(no change)\n")
        return out.toString().trimEnd()
    }

    // ------------------------------------------------------------------ self bundle

    /** Bundle file list (relative paths) from the APK assets. */
    fun bundleFiles(ctx: Context): List<String> {
        val am = ctx.applicationContext.assets
        val out = mutableListOf<String>()
        fun walk(path: String, rel: String) {
            val kids = runCatching { am.list(path) }.getOrNull().orEmpty()
            if (kids.isEmpty()) { if (rel.isNotEmpty()) out += rel; return }
            kids.sorted().forEach { walk("$path/$it", if (rel.isEmpty()) it else "$rel/$it") }
        }
        walk(ASSET_DIR, "")
        return out
    }

    fun readBundle(ctx: Context, rel: String): String? {
        val clean = rel.trim().trimStart('/').removePrefix("root/.omega/self/").removePrefix(".omega/self/")
        if (clean.isEmpty() || clean.contains("..")) return null
        return runCatching { ctx.applicationContext.assets.open("$ASSET_DIR/$clean").bufferedReader().use { it.readText() } }.getOrNull()
    }

    /** Copy the bundle to `<rootfs>/root/.omega/self/` and make it read-only (dirs 0555, files 0444). Replaced every boot. */
    fun extractToSandbox(ctx: Context, rootfsDir: File): Int {
        val files = bundleFiles(ctx)
        val dest = File(rootfsDir, SANDBOX_DIR)
        if (dest.exists()) { dest.walkTopDown().forEach { it.setWritable(true, true) }; dest.deleteRecursively() }
        if (files.isEmpty()) return 0
        val am = ctx.applicationContext.assets
        var n = 0
        files.forEach { rel ->
            val f = File(dest, rel); f.parentFile?.mkdirs()
            runCatching { am.open("$ASSET_DIR/$rel").use { i -> f.outputStream().use { o -> i.copyTo(o) } }; n++ }
        }
        dest.walkBottomUp().forEach { it.setWritable(false, false); it.setReadable(true, false); if (it.isDirectory) it.setExecutable(true, false) }
        Log.i(TAG, "self bundle extracted read-only: $n file(s) -> /$SANDBOX_DIR")
        return n
    }

    // ------------------------------------------------------------------ tools

    fun readDefinition(): AgentToolDefinition = AgentToolDefinition(
        name = READ_TOOL,
        description = "内视: read Omega's own prompt sources and prompt-assembly code as shipped in THIS build (read-only snapshot, also at " +
            "/root/.omega/self/ in the sandbox). path=\"\" lists the files (start with MANIFEST.txt); path=<file> reads one " +
            "(offset/limit in chars for long files); path=\"@layers\" shows the user's positive_prompt.md / negative_prompt.md and their saved " +
            "versions; path=\"@tail\" shows exactly what is appended at the end of your system prompt (the layers, then the Tier-1 check). " +
            "Use it when the user asks how you are instructed, why you behave a certain way, or before changing a layer.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary shown to the user (e.g. '查看提示词组装代码')."),
            "path" to AgentToolParam("string", "Bundle file path, \"\" to list, \"@layers\" or \"@tail\"."),
            "offset" to AgentToolParam("integer", "Start offset in characters (default 0)."),
            "limit" to AgentToolParam("integer", "Max characters to return (default 40000)."),
        ),
        required = listOf("tool_title"),
        propertyOrdering = listOf("tool_title", "path", "offset", "limit"),
    )

    fun writeDefinition(): AgentToolDefinition = AgentToolDefinition(
        name = WRITE_TOOL,
        description = "Edit the user-owned prompt layers: layer=positive (positive_prompt.md — what to do / how to behave) or layer=negative " +
            "(negative_prompt.md — what to avoid). They are re-read every session, come after persona, tone, tool guidance and the plugin " +
            "section and override them (negative is later and wins). action=write replaces the layer with `content`, action=append adds " +
            "`content` as new lines, action=undo restores the previous version (last $KEEP are kept), action=show prints it. Returns a diff. " +
            "Write only what the user asked for, then tell them what changed and that 我的 › 自定义提示层 has one-tap undo. " +
            "The Tier-1 check is compiled into the app after the layers; layers cannot change it.",
        parameters = mapOf(
            "tool_title" to AgentToolParam("string", "A concise 5-10 word summary shown to the user (e.g. '更新正向提示层')."),
            "layer" to AgentToolParam("string", "positive | negative", enumValues = LAYERS),
            "action" to AgentToolParam("string", "write | append | undo | show (default write)", enumValues = listOf("write", "append", "undo", "show")),
            "content" to AgentToolParam("string", "New text (write) or lines to add (append). Markdown, max $MAX_CHARS chars."),
        ),
        required = listOf("tool_title", "layer"),
        propertyOrdering = listOf("tool_title", "layer", "action", "content"),
    )

    fun executeRead(ctx: Context, argsJson: String): ToolExecutionResult {
        val a = runCatching { JSONObject(argsJson) }.getOrElse { JSONObject() }
        val title = a.optString("tool_title").ifBlank { "内视" }
        val path = a.optString("path").trim()
        val out = when (path) {
            "" -> bundleFiles(ctx).let { if (it.isEmpty()) "Self bundle missing from this build (assets/$ASSET_DIR)." else "Files (/root/.omega/self/, read-only):\n" + it.joinToString("\n") }
            "@layers" -> LAYERS.joinToString("\n\n") { l ->
                val t = read(ctx, l)
                "## ${l}_prompt.md (${t.length} chars, ${versions(ctx, l).size} saved versions)\n" + t.ifEmpty { "(empty)" }
            }
            "@tail" -> tail(ctx)
            else -> readBundle(ctx, path) ?: return ToolExecutionResult("Not found: $path. Call with path=\"\" to list files.", false, toolTitle = title)
        }
        val off = a.optInt("offset", 0).coerceIn(0, out.length)
        val lim = a.optInt("limit", 40_000).coerceIn(1, 80_000)
        val end = minOf(out.length, off + lim)
        val more = if (end < out.length) "\n… (${out.length - end} more chars; call again with offset=$end)" else ""
        return ToolExecutionResult(out.substring(off, end) + more, true, toolTitle = title)
    }

    fun executeWrite(ctx: Context, argsJson: String): ToolExecutionResult {
        val a = runCatching { JSONObject(argsJson) }.getOrElse { JSONObject() }
        val title = a.optString("tool_title").ifBlank { "更新提示层" }
        val layer = a.optString("layer").trim().lowercase()
        if (layer !in LAYERS) return ToolExecutionResult("layer must be positive or negative", false, toolTitle = title)
        val content = a.optString("content")
        val r = when (a.optString("action", "write").trim().lowercase().ifEmpty { "write" }) {
            "show" -> return ToolExecutionResult(read(ctx, layer).ifEmpty { "(empty)" } + "\n\n(${versions(ctx, layer).size} saved versions)", true, toolTitle = title)
            "undo" -> undo(ctx, layer)
            "append" -> read(ctx, layer).let { cur -> write(ctx, layer, if (cur.isBlank()) content else cur.trimEnd() + "\n" + content, source = "agent") }
            "write" -> write(ctx, layer, content, source = "agent")
            else -> return ToolExecutionResult("action must be write, append, undo or show", false, toolTitle = title)
        }
        val body = "${r.message} · ${layer}_prompt.md · ${r.versions} saved version(s)\n${r.diff}" +
            if (r.ok) "\nUndo: [自定义提示层](minis://settings/omega_self_layers) or $WRITE_TOOL action=undo" else ""
        return ToolExecutionResult(body, r.ok, toolTitle = title)
    }
}
