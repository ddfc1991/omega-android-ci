package com.openminis.app.mibot.phone

import android.content.Context
import android.graphics.Bitmap
import android.hardware.display.DisplayManager
import android.view.KeyEvent
import com.openminis.app.accessibility.MinisAccessibilityService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream

/**
 * [fork/mibot-multiscreen] Additive multi-screen pool for background control.
 *
 * Deliberately SEPARATE from [VdController]'s single-display machinery: the
 * primary vd_create/vd_launch_app/... tools are untouched, and the pool is a
 * second-class citizen you opt into with vd_screen_create. Each pool screen is
 * a full [AgentDisplay] with its own displayId, ImageReader, frame stream and
 * input routing — this is the real thing, not a placeholder abstraction.
 *
 * Limit: MAX_SCREENS total agent displays (the primary one counts if it is
 * up). Virtual displays are a scarce system resource; more than a few on a
 * phone degrades the ROM. Pool screens all belong to the same helper.
 */
object VdScreenPool {

    const val MAX_SCREENS = 5

    // displayId -> screen. The primary VdController screen is NOT stored here;
    // its displayId is tracked so the pool never collides with it.
    private val screens = LinkedHashMap<Int, AgentDisplay>()
    private var active: Int = -1
    private var primaryId: Int = -1

    private val _ids = MutableStateFlow<List<Int>>(emptyList())
    /** displayIds in creation order, pool screens only. */
    val ids: StateFlow<List<Int>> = _ids.asStateFlow()

    private val _activeId = MutableStateFlow<Int>(-1)
    val activeId: StateFlow<Int> = _activeId.asStateFlow()

    private fun refresh() {
        val l = screens.keys.toList()
        _ids.value = l
        _activeId.value = active
        if (active == -1 && l.isNotEmpty()) active = l.first()
    }

    /** Record the primary display's id so the pool avoids reusing it. */
    fun notePrimary(displayId: Int) {
        if (displayId == -1) { primaryId = -1; return }
        if (primaryId == -1) primaryId = displayId
    }

    fun count(): Int = screens.size

    fun isFull(primaryUp: Boolean): Boolean =
        screens.size + (if (primaryUp) 1 else 0) >= MAX_SCREENS

    fun hasScreen(displayId: Int): Boolean = screens.containsKey(displayId)

    /** True when [displayId] is the pool screen that vd_tap/vd_screenshot/... should target. */
    fun isActivePool(displayId: Int): Boolean = displayId == active && screens.containsKey(displayId)

    private fun requireShell(context: Context): IMibotShell? = VdController.helper(context)

    /**
     * Create a new pool screen. Returns a human-readable status, or throws
     * [IllegalStateException] with a reason the tool can surface.
     */
    suspend fun create(context: Context): String = withContext(Dispatchers.Default) {
        val app = context.applicationContext
        if (screens.size >= MAX_SCREENS) return@withContext "no more screens: pool is full ($MAX_SCREENS)"
        val primaryUp = VdController.current().mode == VdController.Mode.HELPER
        if (primaryUp) notePrimary(VdController.current().displayId)
        if (isFull(primaryUp)) return@withContext "no more screens: at capacity ($MAX_SCREENS total, primary uses 1)"
        val shell = requireShell(context) ?: return@withContext "helper not connected — run vd_create first"
        val (w, h, dpi) = VdController.displaySpec(app)
        val dmgr = app.getSystemService(DisplayManager::class.java)
            ?: return@withContext "display service unavailable"
        runCatching {
            val d = AgentDisplay(shell, w, h, dpi, dmgr)
            screens[d.displayId] = d
            active = d.displayId
            refresh()
            "screen ${d.displayId} created (${d.width}x${d.height}@$dpi); now active — use vd_screen_select $d.displayId or vd_screen_launch to put an app on it"
        }.getOrElse {
            VdController.log("vd_screen_create failed: ${it.message}")
            "vd_screen_create failed: ${it.message}"
        }
    }

    /** List pool screens as a compact text table. */
    fun list(context: Context): String {
        if (screens.isEmpty()) return "no pool screens yet — call vd_screen_create (the pool is separate from the primary vd_create display)"
        val sb = StringBuilder()
        for ((id, d) in screens) {
            val tag = if (id == active) " *" else ""
            sb.append("screen ").append(id).append(tag)
                .append(" ").append(d.width).append('x').append(d.height)
                .append("  top=").append(topActivity(context, id) ?: "?").append('\n')
        }
        sb.append("active: ").append(if (active == -1) "-" else active.toString())
        sb.append("  (pool screens don't use the primary display's vd_* tools)")
        return sb.toString()
    }

    fun select(displayId: Int): String {
        if (!screens.containsKey(displayId)) return "no pool screen $displayId (list: ${screens.keys.joinToString()})"
        active = displayId
        refresh()
        return "selected pool screen $displayId"
    }

    /** Close a pool screen, freeing its display + frame reader. */
    fun close(displayId: Int): String {
        val d = screens.remove(displayId) ?: return "no pool screen $displayId"
        runCatching { d.release() }
        if (active == displayId) active = -1
        refresh()
        return "closed pool screen $displayId"
    }

    /** Close every pool screen. */
    fun closeAll() {
        screens.values.forEach { runCatching { it.release() } }
        screens.clear()
        active = -1
        refresh()
    }

    // ── per-screen operations (routed by displayId) ─────────────────────────

    private fun requireScreen(displayId: Int): AgentDisplay =
        screens[displayId] ?: throw IllegalStateException("no pool screen $displayId — call vd_screen_create")

    suspend fun launch(context: Context, displayId: Int, packageName: String): String = withContext(Dispatchers.IO) {
        val d = requireScreen(displayId)
        val shell = requireShell(context) ?: return@withContext "helper not connected"
        val r = shell.startApp(displayId, packageName)
        when (r) {
            ShellService.START_OK -> "started $packageName on pool screen $displayId"
            ShellService.START_IN_USE_ON_MAIN -> "not started: $packageName is open on the user's screen (never take over main)"
            ShellService.START_NOT_FOUND -> "no launcher activity for $packageName (not installed?)"
            ShellService.START_IN_USE_BY_OTHER -> "already on another agent display"
            else -> "start failed ($r)"
        }
    }

    suspend fun screenshot(displayId: Int, maxSide: Int = 1280): ByteArray? = withContext(Dispatchers.Default) {
        val d = requireScreen(displayId)
        var bmp = d.latestFrameBitmap()
        var tries = 0
        while (bmp == null && tries++ < 10) { delay(150); bmp = d.latestFrameBitmap() }
        bmp ?: return@withContext null
        try {
            val scale = ShotScale.scale(bmp.width, bmp.height, maxSide)
            val (sw, sh) = ShotScale.size(bmp.width, bmp.height, scale)
            val scaled = if (scale < 1f) Bitmap.createScaledBitmap(bmp, sw, sh, true) else bmp
            val out = ByteArrayOutputStream()
            scaled.compress(Bitmap.CompressFormat.JPEG, 80, out)
            if (scaled !== bmp) scaled.recycle()
            out.toByteArray()
        } finally {
            bmp.recycle()
        }
    }

    suspend fun tap(context: Context, displayId: Int, x: Int, y: Int): String = withContext(Dispatchers.IO) {
        val d = requireScreen(displayId)
        if (x < 0 || y < 0 || x >= d.width || y >= d.height) return@withContext "tap failed: ($x,$y) outside screen $displayId (${d.width}x${d.height})"
        val shell = requireShell(context)
        val ok = shell?.injectTap(displayId, x, y) == true
        if (ok) "tapped ($x,$y) on screen $displayId via shell" else "tap failed (no working input path)"
    }

    suspend fun key(context: Context, displayId: Int, name: String): String = withContext(Dispatchers.IO) {
        val d = requireScreen(displayId)
        val code = VdController.KEYS[name.uppercase().removePrefix("KEYCODE_")] ?: name.toIntOrNull()
            ?: return@withContext "unknown key '$name'"
        val shell = requireShell(context)
        val ok = shell?.injectKey(displayId, code) == true
        if (ok) "pressed $name on screen $displayId" else "key failed"
    }

    fun topActivity(context: Context, displayId: Int): String? {
        val d = screens[displayId] ?: return null
        return runCatching { requireShell(context)?.topActivity(displayId) }.getOrNull()
    }

    /** Accessibility tree for a pool screen (works when the primary uses a11y on main). */
    fun uiDump(context: Context, displayId: Int, maxNodes: Int = 200): String {
        val d = screens[displayId] ?: return "no pool screen $displayId"
        val svc = MinisAccessibilityService.getInstance()
            ?: return "Accessibility is off, so the UI tree can't be read on pool screens either. Use vd_screen_screenshot."
        VdA11y.ensureFlags(svc)
        val roots = VdA11y.roots(displayId)
        if (roots.isEmpty()) return "No windows on pool screen $displayId yet."
        val sb = StringBuilder("pool screen $displayId ${d.width}x${d.height}; top=${topActivity(context, displayId) ?: "?"}\n")
        var n = 0
        val r = android.graphics.Rect()
        fun walk(node: android.view.accessibility.AccessibilityNodeInfo, depth: Int) {
            if (n >= maxNodes) return
            val text = node.text?.toString()?.take(60)
            val desc = node.contentDescription?.toString()?.take(60)
            val interesting = !text.isNullOrBlank() || !desc.isNullOrBlank() || node.isClickable || node.isEditable || node.isScrollable
            if (interesting && node.isVisibleToUser) {
                node.getBoundsInScreen(r)
                n++
                sb.append("  ".repeat(depth.coerceAtMost(8)))
                sb.append("[${r.centerX()},${r.centerY()}] ")
                sb.append(node.className?.toString()?.substringAfterLast('.') ?: "View")
                if (!text.isNullOrBlank()) sb.append(" \"").append(if (node.isPassword) "••••" else text).append('"')
                if (!desc.isNullOrBlank()) sb.append(" desc=\"").append(desc).append('"')
                if (node.isClickable) sb.append(" click")
                if (node.isEditable) sb.append(" edit")
                if (node.isScrollable) sb.append(" scroll")
                sb.append('\n')
            }
            for (i in 0 until node.childCount) node.getChild(i)?.let { walk(it, depth + 1) }
        }
        roots.forEach { walk(it, 0) }
        return sb.toString()
    }
}