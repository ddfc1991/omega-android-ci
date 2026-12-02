package com.omegabot.ui

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.layout.size
import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * [omegabot 1.0.4] The 「经典」 Omega icon set (see [OmegaIconStyle] for the others): 24-unit grid, 1.75 stroke, round
 * caps and joins (Lucide-style, same geometry as the approved mockups).
 * Every icon has an outlined form; the four navigation icons also have a
 * filled form for the selected state:
 *  - [PartKind.S] outer shape: stroked when outlined, filled when selected;
 *  - [PartKind.D] inner detail: tint when outlined, cut out (drawn in the
 *    surface colour behind the icon) when filled;
 *  - [PartKind.O] detail that sits OUTSIDE the shape (the monitor stand of
 *    设备): always tint, so it stays legible when filled (1.0.4 fix — the
 *    1.0.3 mock drew it in the background colour and it vanished);
 *  - [PartKind.P] an overlapping second shape (设备's phone): filled with a
 *    surface-coloured ring that separates it from the monitor.
 */
enum class PartKind { S, D, O, P }

@Immutable
data class GlyphPart(val kind: PartKind, val d: String, val strokeWidth: Float? = null)

@Immutable
data class OmegaGlyphDef(val name: String, val parts: List<GlyphPart>) {
    internal val paths: List<Path> by lazy { parts.map { PathParser().parsePathString(it.d).toPath() } }
    val hasFilled: Boolean get() = parts.any { it.kind == PartKind.S }

    /** Outlined [ImageVector] for places that take a Material icon (Icon(), GlassCircleButton). */
    val vector: ImageVector by lazy {
        val b = ImageVector.Builder(name = "omega_$name", defaultWidth = 24.dp, defaultHeight = 24.dp, viewportWidth = 24f, viewportHeight = 24f)
        parts.forEach { p ->
            b.addPath(
                pathData = PathParser().parsePathString(p.d).toNodes(),
                fill = null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = p.strokeWidth ?: OMEGA_STROKE,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        b.build()
    }
}

const val OMEGA_STROKE = 1.75f

/**
 * Draws [icon] at [size]. [filled] switches the navigation icons to their
 * solid form; [cutColor] is the colour directly behind the icon (the
 * selected pill), used for cut-out details.
 */
@Composable
fun OmegaGlyph(
    icon: OmegaGlyphDef,
    contentDescription: String?,
    modifier: Modifier = Modifier,
    size: Dp = 24.dp,
    tint: Color = LocalContentColor.current,
    filled: Boolean = false,
    cutColor: Color = Color.Transparent,
    style: OmegaIconStyle? = null,
    bare: Boolean = false,
) {
    val sem = if (contentDescription != null) Modifier.semantics { this.contentDescription = contentDescription } else Modifier
    // [omegabot 1.0.4] 外观 › 图标风格: draw the chosen set (classic = the geometry below).
    val st = style ?: OmegaIconState.style
    // [omegabot 1.0.4b] 彩色方块: white glyph on its own coloured rounded tile (nav, lists, toolbar).
    if (st == OmegaIconStyle.CLASSIC && !bare && size >= 18.dp && icon.name !in OmegaTileStyle.plain) {
        val dim = icon.name in OmegaTileStyle.nav && !filled
        val bg = OmegaTileStyle.colorFor(icon.name)
        Box(
            modifier.then(sem).size(size).clip(RoundedCornerShape(size * 0.28f)).background(if (dim) bg.copy(alpha = 0.45f) else bg),
            contentAlignment = Alignment.Center,
        ) { OmegaTileGlyph(icon, size * 0.64f, Color.White.copy(alpha = if (dim) 0.8f else 1f)) }
        return
    }
    val pair = if (st == OmegaIconStyle.CLASSIC) null else OmegaIconData.forStyle(st)?.get(icon.name)
    if (pair != null) OmegaStyledGlyph(pair, st, filled, tint, size, modifier.then(sem), cutColor)
    else OmegaClassicGlyph(icon, sem, modifier, size, tint, filled, cutColor)
}

@Composable
private fun OmegaClassicGlyph(icon: OmegaGlyphDef, sem: Modifier, modifier: Modifier, size: Dp, tint: Color, filled: Boolean, cutColor: Color) {
    val paths = remember(icon) { icon.paths }
    Canvas(modifier.then(sem).size(size)) {
        val k = this.size.minDimension / 24f
        scale(k, k, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            val fill = filled && icon.hasFilled
            icon.parts.forEachIndexed { i, p ->
                val path = paths[i]
                val sw = p.strokeWidth ?: OMEGA_STROKE
                val stroke = Stroke(width = sw, cap = StrokeCap.Round, join = StrokeJoin.Round)
                when {
                    !fill -> drawPath(path, tint, style = stroke)
                    p.kind == PartKind.S -> { drawPath(path, tint, style = Fill); drawPath(path, tint, style = stroke) }
                    p.kind == PartKind.D -> drawPath(path, if (cutColor.alpha > 0f) cutColor else Color.Black, style = stroke)
                    p.kind == PartKind.O -> drawPath(path, tint, style = stroke)
                    p.kind == PartKind.P -> {
                        if (cutColor.alpha > 0f) drawPath(path, cutColor, style = Stroke(width = 2.6f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                        drawPath(path, tint, style = Fill); drawPath(path, tint, style = stroke)
                    }
                }
            }
        }
    }
}

/** [omegabot 1.0.4b] 彩色方块 style: per-glyph tile colours (我 page palette) and glyphs that stay bare. */
object OmegaTileStyle {
    val green = Color(0xFF34C759); val amber = Color(0xFFFF9F0A); val teal = Color(0xFF30B0C7)
    val blue = Color(0xFF0A84FF); val orange = Color(0xFFFF6B35); val slate = Color(0xFF7C8796)
    val violet = Color(0xFF8B7CFF); val pink = Color(0xFFFF4F8B)
    /** Controls and tiny affordances: a tile would read as a button inside a button. */
    val plain = setOf("chev_down", "chev_right", "chev_left", "x", "check", "more", "arrow_up", "plus", "stop", "pause", "mic")
    val nav = setOf("chat", "tasks", "devices", "me")
    private val map = mapOf(
        "chat" to blue, "tasks" to green, "devices" to teal, "me" to orange,
        "menu" to slate, "new_chat" to blue, "search" to slate, "settings" to slate, "palette" to orange, "type" to violet,
        "box" to amber, "server" to teal, "pulse" to pink, "sparkles" to amber, "brain" to pink, "puzzle" to green,
        "plug" to teal, "file" to slate, "trash" to Color(0xFFFF453A), "image" to blue, "globe" to blue, "zap" to amber,
        "bell" to pink, "shield" to green, "clock" to blue, "eye" to teal, "pen" to orange, "download" to blue,
        "cpu" to violet, "folder" to amber, "history" to slate, "pin" to orange, "key" to amber, "terminal" to slate,
        "code" to slate, "github" to slate, "database" to teal, "calendar" to orange, "mail" to blue, "languages" to violet,
        "wand" to violet, "layers" to teal, "smartphone" to teal, "refresh" to green, "info" to blue, "alert" to amber,
        "star" to amber, "bookmark" to orange, "paperclip" to slate,
    )
    fun colorFor(name: String): Color = map[name] ?: slate
}

/** White classic geometry inside a tile, slightly heavier so it holds up at 64%. */
@Composable
internal fun OmegaTileGlyph(icon: OmegaGlyphDef, size: Dp, tint: Color) {
    val paths = remember(icon) { icon.paths }
    Canvas(Modifier.size(size)) {
        val k = this.size.minDimension / 24f
        scale(k, k, pivot = androidx.compose.ui.geometry.Offset.Zero) {
            icon.parts.forEachIndexed { i, p ->
                drawPath(paths[i], tint, style = Stroke(width = (p.strokeWidth ?: OMEGA_STROKE) * 1.25f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }
        }
    }
}

object OmegaIcons {
    val menu = OmegaGlyphDef("menu", listOf(
        GlyphPart(PartKind.D, "M4 7h16M4 12h16M4 17h10"),
    ))
    /** [omegabot 1.0.5] OpenBot-style sidebar toggle (panel with a left rail). Classic geometry in every style. */
    val sidebar = OmegaGlyphDef("sidebar", listOf(
        GlyphPart(PartKind.D, "M6.5 4.5H17.5A3 3 0 0 1 20.5 7.5V16.5A3 3 0 0 1 17.5 19.5H6.5A3 3 0 0 1 3.5 16.5V7.5A3 3 0 0 1 6.5 4.5Z"),
        GlyphPart(PartKind.D, "M9.5 4.5V19.5"),
    ))
    val chevDown = OmegaGlyphDef("chev_down", listOf(
        GlyphPart(PartKind.D, "m6 9 6 6 6-6"),
    ))
    val chevRight = OmegaGlyphDef("chev_right", listOf(
        GlyphPart(PartKind.D, "m9 6 6 6-6 6"),
    ))
    val chevLeft = OmegaGlyphDef("chev_left", listOf(
        GlyphPart(PartKind.D, "m15 6-6 6 6 6"),
    ))
    val newChat = OmegaGlyphDef("new_chat", listOf(
        GlyphPart(PartKind.D, "M12 4H6a2 2 0 0 0-2 2v12a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2v-6"),
        GlyphPart(PartKind.D, "M18.4 3.6a2 2 0 0 1 2.9 2.9L13 14.8l-3.8 1 1-3.8z"),
    ))
    val plus = OmegaGlyphDef("plus", listOf(
        GlyphPart(PartKind.D, "M12 5v14M5 12h14"),
    ))
    val mic = OmegaGlyphDef("mic", listOf(
        GlyphPart(PartKind.D, "M12 3H12A3 3 0 0 1 15 6V11A3 3 0 0 1 12 14H12A3 3 0 0 1 9 11V6A3 3 0 0 1 12 3Z"),
        GlyphPart(PartKind.D, "M5 11a7 7 0 0 0 14 0M12 18v3"),
    ))
    val arrowUp = OmegaGlyphDef("arrow_up", listOf(
        GlyphPart(PartKind.D, "M12 19V5M6 11l6-6 6 6"),
    ))
    val paperclip = OmegaGlyphDef("paperclip", listOf(
        GlyphPart(PartKind.D, "m20.5 11.5-8.6 8.6a5 5 0 0 1-7-7l8.6-8.6a3.3 3.3 0 0 1 4.7 4.7l-8.6 8.6a1.7 1.7 0 0 1-2.4-2.4l8-8"),
    ))
    val chat = OmegaGlyphDef("chat", listOf(
        GlyphPart(PartKind.S, "M20 12a8 8 0 0 1-11.6 7.1L4 20l.9-4.4A8 8 0 1 1 20 12z"),
        GlyphPart(PartKind.D, "M8.5 12h.01M12 12h.01M15.5 12h.01", 2.4f),
    ))
    val tasks = OmegaGlyphDef("tasks", listOf(
        GlyphPart(PartKind.S, "M8.5 3.5H15.5A5 5 0 0 1 20.5 8.5V15.5A5 5 0 0 1 15.5 20.5H8.5A5 5 0 0 1 3.5 15.5V8.5A5 5 0 0 1 8.5 3.5Z"),
        GlyphPart(PartKind.D, "m8 12.2 2.8 2.8L16.2 9.5"),
    ))
    val devices = OmegaGlyphDef("devices", listOf(
        GlyphPart(PartKind.S, "M4.5 4H14.5A2 2 0 0 1 16.5 6V12.5A2 2 0 0 1 14.5 14.5H4.5A2 2 0 0 1 2.5 12.5V6A2 2 0 0 1 4.5 4Z"),
        GlyphPart(PartKind.O, "M6 18.5h6M9.5 14.5v4"),
        GlyphPart(PartKind.P, "M17.1 9H19.9A1.6 1.6 0 0 1 21.5 10.6V18.4A1.6 1.6 0 0 1 19.9 20H17.1A1.6 1.6 0 0 1 15.5 18.4V10.6A1.6 1.6 0 0 1 17.1 9Z"),
    ))
    val me = OmegaGlyphDef("me", listOf(
        GlyphPart(PartKind.S, "M8 8.2A4 4 0 1 0 16 8.2A4 4 0 1 0 8 8.2Z"),
        GlyphPart(PartKind.S, "M4.5 20.2a7.5 7.5 0 0 1 15 0z"),
    ))
    val settings = OmegaGlyphDef("settings", listOf(
        GlyphPart(PartKind.D, "M12.2 2.5h-.4a1.9 1.9 0 0 0-1.9 1.9v.2a1.9 1.9 0 0 1-1 1.6l-.4.2a1.9 1.9 0 0 1-1.9 0l-.1-.1a1.9 1.9 0 0 0-2.6.7l-.2.4a1.9 1.9 0 0 0 .7 2.6l.1.1a1.9 1.9 0 0 1 1 1.6v.5a1.9 1.9 0 0 1-1 1.6l-.1.1a1.9 1.9 0 0 0-.7 2.6l.2.4a1.9 1.9 0 0 0 2.6.7l.1-.1a1.9 1.9 0 0 1 1.9 0l.4.2a1.9 1.9 0 0 1 1 1.6v.2a1.9 1.9 0 0 0 1.9 1.9h.4a1.9 1.9 0 0 0 1.9-1.9v-.2a1.9 1.9 0 0 1 1-1.6l.4-.2a1.9 1.9 0 0 1 1.9 0l.1.1a1.9 1.9 0 0 0 2.6-.7l.2-.4a1.9 1.9 0 0 0-.7-2.6l-.1-.1a1.9 1.9 0 0 1-1-1.6v-.5a1.9 1.9 0 0 1 1-1.6l.1-.1a1.9 1.9 0 0 0 .7-2.6l-.2-.4a1.9 1.9 0 0 0-2.6-.7l-.1.1a1.9 1.9 0 0 1-1.9 0l-.4-.2a1.9 1.9 0 0 1-1-1.6v-.2a1.9 1.9 0 0 0-1.9-1.9z"),
        GlyphPart(PartKind.D, "M9 12A3 3 0 1 0 15 12A3 3 0 1 0 9 12Z"),
    ))
    val palette = OmegaGlyphDef("palette", listOf(
        GlyphPart(PartKind.D, "M12 21a9 9 0 1 1 9-9c0 2.5-2 3.5-4 3.5h-1.6a1.6 1.6 0 0 0-1.2 2.7c.6.7.3 2.8-2.2 2.8z"),
        GlyphPart(PartKind.D, "M6.5 11A1 1 0 1 0 8.5 11A1 1 0 1 0 6.5 11Z"),
        GlyphPart(PartKind.D, "M9.5 7A1 1 0 1 0 11.5 7A1 1 0 1 0 9.5 7Z"),
        GlyphPart(PartKind.D, "M14.5 7.5A1 1 0 1 0 16.5 7.5A1 1 0 1 0 14.5 7.5Z"),
    ))
    val type = OmegaGlyphDef("type", listOf(
        GlyphPart(PartKind.D, "M4 7V5h16v2M9 19h6M12 5v14"),
    ))
    val box = OmegaGlyphDef("box", listOf(
        GlyphPart(PartKind.D, "M21 8 12 3 3 8v8l9 5 9-5z"),
        GlyphPart(PartKind.D, "m3 8 9 5 9-5M12 13v8"),
    ))
    val server = OmegaGlyphDef("server", listOf(
        GlyphPart(PartKind.D, "M5 3.5H19A2 2 0 0 1 21 5.5V8.5A2 2 0 0 1 19 10.5H5A2 2 0 0 1 3 8.5V5.5A2 2 0 0 1 5 3.5Z"),
        GlyphPart(PartKind.D, "M5 13.5H19A2 2 0 0 1 21 15.5V18.5A2 2 0 0 1 19 20.5H5A2 2 0 0 1 3 18.5V15.5A2 2 0 0 1 5 13.5Z"),
        GlyphPart(PartKind.D, "M7 7h.01M7 17h.01", 2.4f),
    ))
    val pulse = OmegaGlyphDef("pulse", listOf(
        GlyphPart(PartKind.D, "M3 12h4l2.5-6 5 12 2.5-6h4"),
    ))
    val search = OmegaGlyphDef("search", listOf(
        GlyphPart(PartKind.D, "M4 11A7 7 0 1 0 18 11A7 7 0 1 0 4 11Z"),
        GlyphPart(PartKind.D, "m20 20-3.5-3.5"),
    ))
    val sparkles = OmegaGlyphDef("sparkles", listOf(
        GlyphPart(PartKind.D, "M10 3.5 11.6 8a2 2 0 0 0 1.3 1.3l4.5 1.6-4.5 1.6a2 2 0 0 0-1.3 1.3L10 18.4l-1.6-4.6a2 2 0 0 0-1.3-1.3l-4.5-1.6 4.5-1.6A2 2 0 0 0 8.4 8z"),
        GlyphPart(PartKind.D, "M18.5 3v4M16.5 5h4M19 17v3M17.5 18.5h3"),
    ))
    val brain = OmegaGlyphDef("brain", listOf(
        GlyphPart(PartKind.D, "M9.5 3.5a3 3 0 0 0-3 3 3 3 0 0 0-2 5 3 3 0 0 0 1.5 5 3 3 0 0 0 3.5 3.5 2.5 2.5 0 0 0 2.5-2.5v-11.5a2.5 2.5 0 0 0-2.5-2.5z"),
        GlyphPart(PartKind.D, "M14.5 3.5a3 3 0 0 1 3 3 3 3 0 0 1 2 5 3 3 0 0 1-1.5 5 3 3 0 0 1-3.5 3.5 2.5 2.5 0 0 1-2.5-2.5"),
    ))
    val puzzle = OmegaGlyphDef("puzzle", listOf(
        GlyphPart(PartKind.D, "M14 4.5a2 2 0 1 0-4 0V6H6.5A1.5 1.5 0 0 0 5 7.5V11h1.5a2 2 0 1 1 0 4H5v3.5A1.5 1.5 0 0 0 6.5 20H10v-1.5a2 2 0 1 1 4 0V20h3.5a1.5 1.5 0 0 0 1.5-1.5V15h-1.5a2 2 0 1 1 0-4H19V7.5A1.5 1.5 0 0 0 17.5 6H14z"),
    ))
    val plug = OmegaGlyphDef("plug", listOf(
        GlyphPart(PartKind.D, "M9 3v4M15 3v4M6.5 7h11v3a5.5 5.5 0 0 1-11 0zM12 15.5V21"),
    ))
    val file = OmegaGlyphDef("file", listOf(
        GlyphPart(PartKind.D, "M14 3H7a2 2 0 0 0-2 2v14a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8z"),
        GlyphPart(PartKind.D, "M14 3v5h5M9 13h6M9 17h4"),
    ))
    val trash = OmegaGlyphDef("trash", listOf(
        GlyphPart(PartKind.D, "M4 7h16M10 11v6M14 11v6M6 7l1 12a2 2 0 0 0 2 2h6a2 2 0 0 0 2-2l1-12M9 7V4h6v3"),
    ))
    val x = OmegaGlyphDef("x", listOf(
        GlyphPart(PartKind.D, "M6 6l12 12M18 6 6 18"),
    ))
    val stop = OmegaGlyphDef("stop", listOf(
        GlyphPart(PartKind.D, "M8.5 6H15.5A2.5 2.5 0 0 1 18 8.5V15.5A2.5 2.5 0 0 1 15.5 18H8.5A2.5 2.5 0 0 1 6 15.5V8.5A2.5 2.5 0 0 1 8.5 6Z"),
    ))
    val pause = OmegaGlyphDef("pause", listOf(
        GlyphPart(PartKind.D, "M9 5v14M15 5v14"),
    ))
    val image = OmegaGlyphDef("image", listOf(
        GlyphPart(PartKind.D, "M6 4H18A3 3 0 0 1 21 7V17A3 3 0 0 1 18 20H6A3 3 0 0 1 3 17V7A3 3 0 0 1 6 4Z"),
        GlyphPart(PartKind.D, "M7.2 10A1.8 1.8 0 1 0 10.8 10A1.8 1.8 0 1 0 7.2 10Z"),
        GlyphPart(PartKind.D, "m21 16-5-5-9 9"),
    ))
    val globe = OmegaGlyphDef("globe", listOf(
        GlyphPart(PartKind.D, "M3 12A9 9 0 1 0 21 12A9 9 0 1 0 3 12Z"),
        GlyphPart(PartKind.D, "M3 12h18M12 3a14 14 0 0 1 0 18M12 3a14 14 0 0 0 0 18"),
    ))
    val zap = OmegaGlyphDef("zap", listOf(
        GlyphPart(PartKind.D, "M13 2.5 4 14h7l-1 7.5L19 10h-7z"),
    ))
    val bell = OmegaGlyphDef("bell", listOf(
        GlyphPart(PartKind.D, "M6 9a6 6 0 0 1 12 0c0 6 2.5 7.5 2.5 7.5h-17S6 15 6 9M10 20a2.2 2.2 0 0 0 4 0"),
    ))
    val shield = OmegaGlyphDef("shield", listOf(
        GlyphPart(PartKind.D, "M12 21s7.5-3.5 7.5-9.5V5.5L12 3 4.5 5.5v6C4.5 17.5 12 21 12 21z"),
        GlyphPart(PartKind.D, "m9 12 2 2 4-4"),
    ))
    val clock = OmegaGlyphDef("clock", listOf(
        GlyphPart(PartKind.D, "M3 12A9 9 0 1 0 21 12A9 9 0 1 0 3 12Z"),
        GlyphPart(PartKind.D, "M12 7v5l3 2"),
    ))
    val eye = OmegaGlyphDef("eye", listOf(
        GlyphPart(PartKind.D, "M2.5 12S6 5.5 12 5.5 21.5 12 21.5 12 18 18.5 12 18.5 2.5 12 2.5 12z"),
        GlyphPart(PartKind.D, "M9 12A3 3 0 1 0 15 12A3 3 0 1 0 9 12Z"),
    ))
    val pen = OmegaGlyphDef("pen", listOf(
        GlyphPart(PartKind.D, "M16.5 3.5a2.1 2.1 0 0 1 3 3L8 18l-4 1 1-4z"),
    ))
    val download = OmegaGlyphDef("download", listOf(
        GlyphPart(PartKind.D, "M12 4v11M7 10.5l5 5 5-5M5 20h14"),
    ))
    val upload = OmegaGlyphDef("upload", listOf(
        GlyphPart(PartKind.D, "M12 20V9M7 13.5l5-5 5 5M5 4h14"),
    ))
    val cpu = OmegaGlyphDef("cpu", listOf(
        GlyphPart(PartKind.D, "M7.5 5H16.5A2.5 2.5 0 0 1 19 7.5V16.5A2.5 2.5 0 0 1 16.5 19H7.5A2.5 2.5 0 0 1 5 16.5V7.5A2.5 2.5 0 0 1 7.5 5Z"),
        GlyphPart(PartKind.D, "M10 9H14A1 1 0 0 1 15 10V14A1 1 0 0 1 14 15H10A1 1 0 0 1 9 14V10A1 1 0 0 1 10 9Z"),
        GlyphPart(PartKind.D, "M9 2.5V5M15 2.5V5M9 19v2.5M15 19v2.5M2.5 9H5M2.5 15H5M19 9h2.5M19 15h2.5"),
    ))
    val folder = OmegaGlyphDef("folder", listOf(
        GlyphPart(PartKind.D, "M3.5 7a2 2 0 0 1 2-2h4l2 2.5h7a2 2 0 0 1 2 2V17a2 2 0 0 1-2 2h-13a2 2 0 0 1-2-2z"),
    ))
    val history = OmegaGlyphDef("history", listOf(
        GlyphPart(PartKind.D, "M3.5 12a8.5 8.5 0 1 0 2.5-6L3.5 8.5"),
        GlyphPart(PartKind.D, "M3.5 4v4.5H8M12 8v4.5l3 1.8"),
    ))
    val pin = OmegaGlyphDef("pin", listOf(
        GlyphPart(PartKind.D, "M9 3.5h6l-1 5 3.5 3.5v1.5h-11V12L10 8.5zM12 13.5V21"),
    ))
    val check = OmegaGlyphDef("check", listOf(
        GlyphPart(PartKind.D, "m5 12.5 4.5 4.5L19 7.5"),
    ))
    val loader = OmegaGlyphDef("loader", listOf(
        GlyphPart(PartKind.D, "M12 3a9 9 0 1 0 9 9"),
    ))
    val circle = OmegaGlyphDef("circle", listOf(
        GlyphPart(PartKind.D, "M3.5 12A8.5 8.5 0 1 0 20.5 12A8.5 8.5 0 1 0 3.5 12Z"),
    ))
    val more = OmegaGlyphDef("more", listOf(
        GlyphPart(PartKind.D, "M5 12h.01M12 12h.01M19 12h.01", 3f),
    ))
    val sort = OmegaGlyphDef("sort", listOf(
        GlyphPart(PartKind.D, "M4 7h16M7 12h10M10 17h4"),
    ))
    val key = OmegaGlyphDef("key", listOf(
        GlyphPart(PartKind.D, "M3.5 15A4.5 4.5 0 1 0 12.5 15A4.5 4.5 0 1 0 3.5 15Z"),
        GlyphPart(PartKind.D, "m11.2 11.8 8.3-8.3M16.5 6.5l2.5 2.5M14 9l2 2"),
    ))
    val terminal = OmegaGlyphDef("terminal", listOf(
        GlyphPart(PartKind.D, "M6 4H18A3 3 0 0 1 21 7V17A3 3 0 0 1 18 20H6A3 3 0 0 1 3 17V7A3 3 0 0 1 6 4Z"),
        GlyphPart(PartKind.D, "m7.5 9.5 3 2.5-3 2.5M13 15h3.5"),
    ))
    val code = OmegaGlyphDef("code", listOf(
        GlyphPart(PartKind.D, "m8 7-5 5 5 5M16 7l5 5-5 5"),
    ))
    val github = OmegaGlyphDef("github", listOf(
        GlyphPart(PartKind.D, "M9 19c-4.5 1.4-4.5-2.5-6.5-3m13 5v-3.5a3 3 0 0 0-.9-2.4c3-.3 6.1-1.5 6.1-6.6a5.2 5.2 0 0 0-1.4-3.6 4.8 4.8 0 0 0-.1-3.6s-1.1-.3-3.7 1.4a12.6 12.6 0 0 0-6.6 0C6.3 1.9 5.2 2.2 5.2 2.2a4.8 4.8 0 0 0-.1 3.6 5.2 5.2 0 0 0-1.4 3.6c0 5.1 3.1 6.3 6.1 6.6a3 3 0 0 0-.9 2.4V21"),
    ))
    val database = OmegaGlyphDef("database", listOf(
        GlyphPart(PartKind.D, "M4.5 5.5A7.5 2.8 0 1 0 19.5 5.5A7.5 2.8 0 1 0 4.5 5.5Z"),
        GlyphPart(PartKind.D, "M4.5 5.5v13c0 1.5 3.4 2.8 7.5 2.8s7.5-1.3 7.5-2.8v-13M4.5 12c0 1.5 3.4 2.8 7.5 2.8s7.5-1.3 7.5-2.8"),
    ))
    val calendar = OmegaGlyphDef("calendar", listOf(
        GlyphPart(PartKind.D, "M6.5 5H17.5A3 3 0 0 1 20.5 8V17.5A3 3 0 0 1 17.5 20.5H6.5A3 3 0 0 1 3.5 17.5V8A3 3 0 0 1 6.5 5Z"),
        GlyphPart(PartKind.D, "M8 3v4M16 3v4M3.5 10h17"),
    ))
    val mail = OmegaGlyphDef("mail", listOf(
        GlyphPart(PartKind.D, "M6 5H18A3 3 0 0 1 21 8V16A3 3 0 0 1 18 19H6A3 3 0 0 1 3 16V8A3 3 0 0 1 6 5Z"),
        GlyphPart(PartKind.D, "m3.5 7 8.5 6 8.5-6"),
    ))
    val languages = OmegaGlyphDef("languages", listOf(
        GlyphPart(PartKind.D, "M4 5h9M8.5 3v2M6 5c.5 3 3 6 6 7.5M11 5c-.5 3-3 6.5-6.5 8M13 21l4-10 4 10M14.4 17.5h5.2"),
    ))
    val wand = OmegaGlyphDef("wand", listOf(
        GlyphPart(PartKind.D, "m15 4 1 2 2 1-2 1-1 2-1-2-2-1 2-1zM4 20l10-10"),
    ))
    val layers = OmegaGlyphDef("layers", listOf(
        GlyphPart(PartKind.D, "m12 3 9 5-9 5-9-5z"),
        GlyphPart(PartKind.D, "m3 13 9 5 9-5"),
    ))
    val smartphone = OmegaGlyphDef("smartphone", listOf(
        GlyphPart(PartKind.D, "M9 2.5H15A2.5 2.5 0 0 1 17.5 5V19A2.5 2.5 0 0 1 15 21.5H9A2.5 2.5 0 0 1 6.5 19V5A2.5 2.5 0 0 1 9 2.5Z"),
        GlyphPart(PartKind.D, "M11 18h2"),
    ))
    val refresh = OmegaGlyphDef("refresh", listOf(
        GlyphPart(PartKind.D, "M20 11a8 8 0 0 0-14.6-4.5L3.5 9M3.5 4v5h5M4 13a8 8 0 0 0 14.6 4.5l1.9-2.5M20.5 20v-5h-5"),
    ))
    val info = OmegaGlyphDef("info", listOf(
        GlyphPart(PartKind.D, "M3 12A9 9 0 1 0 21 12A9 9 0 1 0 3 12Z"),
        GlyphPart(PartKind.D, "M12 11v5M12 8h.01", 2.2f),
    ))
    val alert = OmegaGlyphDef("alert", listOf(
        GlyphPart(PartKind.D, "M12 3.5 2.5 20h19z"),
        GlyphPart(PartKind.D, "M12 10v4.5M12 17.5h.01", 2.2f),
    ))
    val star = OmegaGlyphDef("star", listOf(
        GlyphPart(PartKind.D, "m12 3 2.7 5.6 6.1.9-4.4 4.3 1 6.1L12 17l-5.4 2.9 1-6.1-4.4-4.3 6.1-.9z"),
    ))
    val bookmark = OmegaGlyphDef("bookmark", listOf(
        GlyphPart(PartKind.D, "M6.5 3.5h11v17L12 16.5l-5.5 4z"),
    ))

}
