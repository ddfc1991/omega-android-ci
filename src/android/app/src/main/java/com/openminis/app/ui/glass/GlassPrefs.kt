package com.openminis.app.ui.glass

import android.content.Context
import android.content.SharedPreferences
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What is painted behind the glass surfaces. */
enum class BackdropMode { AMBIENT, PHOTO, PLAIN }

/** Visual direction of the glass UI: A = dark dusk glass (default), B = warm-white minimal. */
enum class GlassStyle { DUSK, WARM }

data class GlassSettings(
    /** Master switch: off restores the stock layout exactly. */
    val enabled: Boolean = true,
    val mode: BackdropMode = BackdropMode.AMBIENT,
    /** Absolute path of the app-private copy of the chosen photo, if any. */
    val photoPath: String? = null,
    /** 0..1, how strongly the backdrop is dimmed behind ordinary screens. */
    val dim: Float = 0.55f,
    val style: GlassStyle = GlassStyle.DUSK,
    /** [fork/mibot-v2] ARGB for BackdropMode.PLAIN; 0 = the theme's default sky base. */
    val solidColor: Int = 0,
    /** [fork/mibot-v3] Draw the drifting cloud layer over the user's photo too. */
    val fogOverPhoto: Boolean = false,
    /** [fork/mibot-v5] 动态背景: 开 / 降低动态 / 关. */
    val motion: BackdropMotion = BackdropMotion.FULL,
)

/**
 * [fork/glass-ui] Persistent settings for the glass UI. Backed by its own
 * SharedPreferences file and mirrored into a StateFlow so every screen
 * re-renders when the user changes the backdrop.
 */
object GlassPrefs {
    private const val FILE = "glass_ui"
    private const val K_ENABLED = "enabled"
    private const val K_MODE = "backdrop_mode"
    private const val K_PHOTO = "photo_path"
    private const val K_DIM = "dim"
    private const val K_STYLE = "style"
    private const val K_SOLID = "solid_color"
    private const val K_FOG_PHOTO = "fog_over_photo"
    private const val K_MOTION = "backdrop_motion"

    private val state = MutableStateFlow(GlassSettings())
    @Volatile private var loaded = false

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    fun flow(context: Context): StateFlow<GlassSettings> {
        if (!loaded) synchronized(this) {
            if (!loaded) {
                val p = prefs(context)
                state.value = GlassSettings(
                    // [omegabot 1.0.3] The Omega design system is always on: the
                    // old "off = stock layout" switch mixed two UIs (teal stock
                    // screens next to Omega ones). A stored `false` is ignored.
                    enabled = true,
                    mode = runCatching { BackdropMode.valueOf(p.getString(K_MODE, null) ?: "") }
                        .getOrDefault(BackdropMode.AMBIENT),
                    photoPath = p.getString(K_PHOTO, null)?.takeIf { java.io.File(it).exists() },
                    dim = p.getFloat(K_DIM, 0.55f).coerceIn(0f, 0.9f),
                    style = runCatching { GlassStyle.valueOf(p.getString(K_STYLE, null) ?: "") }
                        .getOrDefault(GlassStyle.DUSK),
                    solidColor = p.getInt(K_SOLID, 0),
                    fogOverPhoto = p.getBoolean(K_FOG_PHOTO, false),
                    motion = runCatching { BackdropMotion.valueOf(p.getString(K_MOTION, null) ?: "") }
                        .getOrDefault(BackdropMotion.FULL),
                )
                loaded = true
            }
        }
        return state.asStateFlow()
    }

    fun update(context: Context, transform: (GlassSettings) -> GlassSettings) {
        flow(context)
        val next = transform(state.value).copy(enabled = true)
        state.value = next
        prefs(context).edit()
            .putBoolean(K_ENABLED, next.enabled)
            .putString(K_MODE, next.mode.name)
            .putString(K_PHOTO, next.photoPath)
            .putFloat(K_DIM, next.dim)
            .putString(K_STYLE, next.style.name)
            .putInt(K_SOLID, next.solidColor)
            .putBoolean(K_FOG_PHOTO, next.fogOverPhoto)
            .putString(K_MOTION, next.motion.name)
            .apply()
    }
}
