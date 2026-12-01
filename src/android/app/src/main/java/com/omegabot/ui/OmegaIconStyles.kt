package com.omegabot.ui

import android.content.Context
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.Dp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * [omegabot 1.0.4] 我的 › 外观 › 图标风格. Every [OmegaGlyph] in the app draws
 * in the chosen style; the glyph data lives in the generated [OmegaIconData]
 * (official SVGs of each set, only the glyphs the app uses).
 */
enum class OmegaIconStyle(val id: String, val title: String, val desc: String, val credit: String) {
    OMEGA("omega", "Omega 签名", "双色调 · 1.6 线 + 25% 柔和填充，选中为导航渐变", "OmegaBot 原创"),
    LUCIDE("lucide", "细线", "1.25 极细线，永不填充，选中只变色", "lucide-static · ISC"),
    TABLER("tabler", "粗线", "2.3 粗线 · 圆头圆角", "@tabler/icons · MIT"),
    PHOSPHOR("phosphor", "双色", "Phosphor Duotone · 主题色填充层 + 线条", "@phosphor-icons/core · MIT"),
    MATERIAL("material", "实心", "Material Symbols Rounded · 全部实心", "@material-symbols/svg-300 · Apache-2.0"),
    CLASSIC("classic", "彩色方块", "白色图标 + 各自彩色圆角方块（类 iOS 设置）", "OmegaBot 原创");

    companion object {
        fun byId(id: String?): OmegaIconStyle = entries.firstOrNull { it.id == id } ?: OMEGA
    }
}

/** Snapshot state read by [OmegaGlyph] so a change restyles every screen at once. */
object OmegaIconState {
    var style: OmegaIconStyle by mutableStateOf(OmegaIconStyle.OMEGA)
        internal set
}

object OmegaIconPrefs {
    private const val KEY = "icon_style"
    private val _style = MutableStateFlow(OmegaIconStyle.OMEGA)
    val style: StateFlow<OmegaIconStyle> = _style.asStateFlow()
    @Volatile private var loaded = false

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        val s = OmegaIconStyle.byId(OmegaPrefs.p(ctx).getString(KEY, null))
        _style.value = s; OmegaIconState.style = s
    }

    fun set(ctx: Context, s: OmegaIconStyle) {
        OmegaPrefs.p(ctx).edit().putString(KEY, s.id).apply()
        _style.value = s; OmegaIconState.style = s
    }
}

/** The Omega navigation gradient (selected Omega 签名 icons). */
val OmegaNavGradient = listOf(Color(0xFF8AA4FF), Color(0xFFB58CFF), Color(0xFFF0A070))

@Immutable
class OLayer(val kind: Int, val d: String, val width: Float) {
    companion object { const val STROKE = 0; const val FILL = 1; const val DUO = 2; const val DOT = 3; const val INNER = 4; const val ACCENT = 5 }
}

@Immutable
class OGlyph(val minX: Float, val minY: Float, val box: Float, val layers: List<OLayer>) {
    internal val paths: List<Path> by lazy { layers.map { PathParser().parsePathString(it.d).toPath() } }
}

@Immutable
class OPair(val normal: OGlyph, val selected: OGlyph?)

@Composable
internal fun OmegaStyledGlyph(pair: OPair, style: OmegaIconStyle, selected: Boolean, tint: Color, size: Dp, modifier: Modifier, cutColor: Color = Color.Transparent) {
    val g = if (selected) pair.selected ?: pair.normal else pair.normal
    val gradient = selected && style == OmegaIconStyle.OMEGA
    // [omegabot 1.0.4b] 双色: Phosphor duotone layer in the theme accent (the nav gradient when the skin accent is grey).
    val acc = LocalOmegaSkin.current.accent
    val accGrey = run { val mx = maxOf(acc.red, acc.green, acc.blue); val mn = minOf(acc.red, acc.green, acc.blue); mx - mn < 0.18f }
    val duoAlpha = if (selected) 0.45f else 0.28f
    Canvas(modifier.size(size)) {
        val k = this.size.minDimension / g.box
        val paths = g.paths
        scale(k, k, pivot = Offset.Zero) {
            translate(-g.minX, -g.minY) {
                val brush = if (gradient) Brush.linearGradient(OmegaNavGradient, start = Offset(g.minX + 2f, g.minY + 2f), end = Offset(g.minX + g.box - 2f, g.minY + g.box - 2f)) else null
                g.layers.forEachIndexed { i, l ->
                    val p = paths[i]
                    val stroke = Stroke(width = l.width, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    when (l.kind) {
                        OLayer.STROKE -> if (brush != null) drawPath(p, brush, style = stroke) else drawPath(p, tint, style = stroke)
                        OLayer.ACCENT -> if (accGrey) drawPath(p, Brush.linearGradient(OmegaNavGradient, start = Offset(g.minX, g.minY), end = Offset(g.minX + g.box, g.minY + g.box)), alpha = duoAlpha, style = Fill)
                            else drawPath(p, acc.copy(alpha = duoAlpha), style = Fill)
                        OLayer.FILL, OLayer.DOT -> if (brush != null) drawPath(p, brush, style = Fill) else drawPath(p, tint, style = Fill)
                        // Selected Omega 签名: the duotone shape turns solid gradient and inner details cut out.
                        OLayer.INNER -> if (brush != null) drawPath(p, if (cutColor.alpha > 0f) cutColor else Color.White, style = stroke) else drawPath(p, tint, style = stroke)
                        OLayer.DUO -> {
                            if (brush != null) { drawPath(p, brush, style = Fill); drawPath(p, brush, style = stroke) }
                            else { drawPath(p, tint.copy(alpha = tint.alpha * 0.25f), style = Fill); drawPath(p, tint, style = stroke) }
                        }
                    }
                }
            }
        }
    }
}
