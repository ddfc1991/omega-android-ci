package com.omegabot.ui

import android.graphics.RuntimeShader
import android.os.Build
import androidx.annotation.RequiresApi
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.keyframes
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.ShaderBrush
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

// ───────────────────────── Typography ─────────────────────────

object OmegaType {
    // [omegabot 1.0.4] Getters, not vals: they read OmegaFontState (snapshot
    // state), so picking a UI font in 外观 restyles every Omega screen at once.
    // Size scaling (字号) is applied once through LocalDensity in MinisTheme.
    private val f: FontFamily? get() = OmegaFontState.family
    val Hero: TextStyle get() = TextStyle(fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.Black, letterSpacing = (-0.8).sp, fontFamily = f)
    val Title: TextStyle get() = TextStyle(fontSize = 26.sp, lineHeight = 31.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.5).sp, fontFamily = f)
    val Row: TextStyle get() = TextStyle(fontSize = 16.5.sp, lineHeight = 21.sp, fontWeight = FontWeight.SemiBold, letterSpacing = (-0.1).sp, fontFamily = f)
    val Body: TextStyle get() = TextStyle(fontSize = 15.sp, lineHeight = 21.sp, fontFamily = f)
    val Caption: TextStyle get() = TextStyle(fontSize = 12.5.sp, lineHeight = 17.sp, fontFamily = f)
    val Section: TextStyle get() = TextStyle(fontSize = 12.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, letterSpacing = 1.2.sp, fontFamily = f)
    val Mono: TextStyle get() = TextStyle(fontSize = 11.5.sp, lineHeight = 15.sp, fontFamily = OmegaFontState.code, letterSpacing = 0.2.sp)
    val Tab: TextStyle get() = TextStyle(fontSize = 11.6.sp, lineHeight = 14.sp, fontWeight = FontWeight.SemiBold, fontFamily = f)
}

// ───────────────────────── Backdrop ─────────────────────────

/**
 * [omegabot 1.0.1] Flat page canvas: true black #000 for every dark skin, the
 * skin's warm white for Paper. No tinted gradient behind content.
 */
@Composable
fun OmegaBackdrop(modifier: Modifier = Modifier) {
    val s = animatedSkin(LocalOmegaSkin.current)
    val ctx = androidx.compose.ui.platform.LocalContext.current
    androidx.compose.runtime.remember(ctx) { OmegaScenePrefs.init(ctx); 0 }
    val scene by OmegaScenePrefs.scene.collectAsState()
    Canvas(modifier.fillMaxSize()) { drawRect(omegaCanvasColor(s)); drawOmegaScene(scene, s) }
}

/**
 * The canvas colour pages draw on: #000 on dark skins, skin bg on light ones.
 * [omegabot 1.0.5] The OpenBot skins draw on their own soft near-black / light grey.
 */
fun omegaCanvasColor(s: OmegaSkin): Color = if (s.dark && !s.id.startsWith("openbot")) Color.Black else s.bg

// ───────────────────────── Omega core orb ─────────────────────────

enum class OrbState { IDLE, THINKING, SPEAKING, ACTING }

private const val ORB_AGSL = """
uniform float2 res;
uniform float time;
uniform float energy;
layout(color) uniform half4 c1;
layout(color) uniform half4 c2;
float hash(float2 p){ return fract(sin(dot(p, float2(127.1,311.7)))*43758.5453); }
float noise(float2 p){ float2 i=floor(p); float2 f=fract(p); float2 u=f*f*(3.0-2.0*f);
  return mix(mix(hash(i),hash(i+float2(1,0)),u.x), mix(hash(i+float2(0,1)),hash(i+float2(1,1)),u.x), u.y); }
half4 main(float2 fc){
  float2 uv=(fc - res*0.5)/(res.y*0.5);
  float r=length(uv);
  float ang=atan(uv.y, uv.x);
  float n = noise(uv*2.4 + float2(time*0.35, -time*0.28)) + 0.5*noise(uv*5.0 - time*0.6*energy);
  float edge = 0.86 + 0.06*sin(ang*3.0 + time*1.3*energy) + 0.05*(n-0.7);
  float body = smoothstep(edge, edge-0.06, r);
  float mixv = clamp(0.5 + 0.5*sin(ang + time*0.7*energy + n*2.5), 0.0, 1.0);
  half3 col = mix(c1.rgb, c2.rgb, half(mixv));
  col += half3(0.9)*half(pow(max(0.0, 1.0 - length(uv - float2(-0.28,-0.32))*1.9), 3.0))*0.55;
  float glow = smoothstep(0.99, 0.80, r)*0.30;
  half a = half(max(body, glow*(1.0-body)));
  return half4(col*a, a);
}
"""

@RequiresApi(Build.VERSION_CODES.TIRAMISU)
private class OrbShader { val shader = RuntimeShader(ORB_AGSL) }

/**
 * The living Omega core: breathing when idle, swirling while thinking,
 * pulsing with [level] (0..1) while speaking. AGSL noise on API 33+,
 * layered rotating gradients below.
 */
@Composable
fun OmegaOrb(
    state: OrbState,
    modifier: Modifier = Modifier,
    size: Dp = 120.dp,
    level: Float = 0f,
    // [omegabot 1.0.4] Mini engine orb: tint by engine state instead of the skin accent,
    // and a slower / faster breathing period (idle vs running).
    tintA: Color? = null,
    tintB: Color? = null,
    breatheMs: Int = 2600,
) {
    val skin = animatedSkin(LocalOmegaSkin.current)
    val ta by animateColorAsState(tintA ?: skin.accent, tween(400), label = "orbA")
    val tb by animateColorAsState(tintB ?: skin.accent2, tween(400), label = "orbB")
    val s = skin.copy(accent = ta, accent2 = tb)
    val reduce = LocalReduceMotion.current
    val t = rememberInfiniteTransition(label = "orb")
    val time by t.animateFloat(0f, 1000f, infiniteRepeatable(tween(if (reduce) 1_000_000_000 else 1_000_000, easing = LinearEasing)), label = "time")
    val breathe by t.animateFloat(0.94f, 1.04f, infiniteRepeatable(tween(breatheMs.coerceAtLeast(400), easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "breathe")
    val energyTarget = when (state) { OrbState.IDLE -> 0.6f; OrbState.THINKING -> 2.4f; OrbState.SPEAKING -> 1.4f; OrbState.ACTING -> 1.8f }
    val energy by animateFloatAsState(energyTarget, spring(stiffness = Spring.StiffnessVeryLow), label = "energy")
    val pulse by animateFloatAsState(if (state == OrbState.SPEAKING) 1f + level.coerceIn(0f, 1f) * 0.12f else 1f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium), label = "pulse")
    // [omegabot 1.0.1] Thinking/acting reaction: the orb swells with a soft spring when the agent starts working.
    val react by animateFloatAsState(
        if (!reduce && (state == OrbState.THINKING || state == OrbState.ACTING)) 1.07f else 1f,
        spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessLow), label = "react",
    )
    val scale = (if (reduce) 1f else if (state == OrbState.IDLE) breathe else 1f) * pulse * react
    val sec = time
    Box(modifier.size(size).graphicsLayer { scaleX = scale; scaleY = scale }, contentAlignment = Alignment.Center) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val sh = remember { runCatching { OrbShader() }.getOrNull() }
            if (sh != null) {
                Canvas(Modifier.fillMaxSize()) {
                    sh.shader.setFloatUniform("res", this.size.width, this.size.height)
                    sh.shader.setFloatUniform("time", sec)
                    sh.shader.setFloatUniform("energy", energy)
                    sh.shader.setColorUniform("c1", android.graphics.Color.valueOf(s.accent.red, s.accent.green, s.accent.blue).toArgb())
                    sh.shader.setColorUniform("c2", android.graphics.Color.valueOf(s.accent2.red, s.accent2.green, s.accent2.blue).toArgb())
                    drawRect(ShaderBrush(sh.shader))
                }
                return@Box
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val r = this.size.minDimension / 2f
            val c = center
            drawCircle(Brush.radialGradient(listOf(s.accent.copy(alpha = 0.30f), Color.Transparent), c, r), r, c)
            rotate(sec * 40f * energy) {
                drawCircle(Brush.sweepGradient(listOf(s.accent, s.accent2, s.accent, s.accent2.copy(alpha = 0.8f), s.accent), c), r * 0.86f, c)
            }
            val off = Offset(cos(sec * energy) * r * 0.18f, sin(sec * 1.3f * energy) * r * 0.18f)
            drawCircle(Brush.radialGradient(listOf(Color.White.copy(alpha = 0.55f), Color.Transparent), c + off - Offset(r * 0.25f, r * 0.3f), r * 0.6f), r * 0.6f, c + off - Offset(r * 0.25f, r * 0.3f))
        }
    }
}

// ───────────────────────── Pebble faces ─────────────────────────

enum class PebbleState { IDLE, WORKING, WAITING, ERROR, OFF }

private val pebblePalette = listOf(
    Color(0xFFFF9F43), Color(0xFFFF6B5A), Color(0xFFA78BFA), Color(0xFF60A5FA), Color(0xFF34D399),
    Color(0xFFFACC15), Color(0xFF22D3EE), Color(0xFFF472B6), Color(0xFFA3E635),
)

fun pebbleColor(name: String): Color = pebblePalette[(name.hashCode() and Int.MAX_VALUE) % pebblePalette.size]

/**
 * HQ pebble blob face (shape adapted from ddfc1991/miga Pebble.kt, Apache-2.0)
 * with idle breathing + blinking, a wobble while working, and a state dot.
 */
@Composable
fun PebbleFace(name: String, modifier: Modifier = Modifier, size: Dp = 46.dp, state: PebbleState = PebbleState.IDLE, color: Color? = null) {
    val s = LocalOmegaSkin.current
    val reduce = LocalReduceMotion.current
    val c = color ?: pebbleColor(name)
    val t = rememberInfiniteTransition(label = "pebble")
    val phase = remember(name) { ((name.hashCode() and 0xFFFF) % 1000) }
    val breathe by t.animateFloat(0f, 1f, infiniteRepeatable(tween(2400 + phase, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "b")
    val blink by t.animateFloat(1f, 1f, infiniteRepeatable(keyframes {
        durationMillis = 4200 + phase * 2
        1f at 0; 1f at 3900; 0.1f at 3990; 1f at 4100
    }), label = "blink")
    val wobble by t.animateFloat(-1f, 1f, infiniteRepeatable(tween(260, easing = LinearEasing), RepeatMode.Reverse), label = "w")
    val working = state == PebbleState.WORKING && !reduce
    Box(modifier.size(size)) {
        Canvas(Modifier.fillMaxSize().graphicsLayer {
            val sy = if (reduce) 1f else 1f + 0.035f * breathe
            scaleY = sy; scaleX = 2f - sy
            rotationZ = if (working) wobble * 4f else 0f
            translationY = if (working) -kotlin.math.abs(wobble) * 2f else 0f
        }) {
            val w = this.size.width; val h = this.size.height * 0.86f; val top = this.size.height * 0.07f
            val body = Path().apply {
                moveTo(0f, top + h * 0.5f)
                cubicTo(0f, top + h * 0.18f, w * 0.18f, top, w * 0.5f, top)
                cubicTo(w * 0.82f, top, w, top + h * 0.18f, w, top + h * 0.5f)
                cubicTo(w, top + h * 0.82f, w * 0.82f, top + h, w * 0.5f, top + h)
                cubicTo(w * 0.18f, top + h, 0f, top + h * 0.82f, 0f, top + h * 0.5f)
                close()
            }
            drawPath(body, Brush.verticalGradient(listOf(c, c.copy(red = c.red * 0.82f, green = c.green * 0.82f, blue = c.blue * 0.82f)), top, top + h))
            val eye = Color.Black.copy(alpha = 0.6f)
            val ew = w * 0.10f; val eh = h * 0.17f * (if (reduce) 1f else blink); val ey = top + h * 0.33f + (h * 0.17f - eh) / 2f
            val gap = w * 0.11f
            val look = if (working) wobble * w * 0.02f else 0f
            drawOval(eye, Offset(w * 0.5f - gap - ew + look, ey), Size(ew, eh))
            drawOval(eye, Offset(w * 0.5f + gap + look, ey), Size(ew, eh))
        }
        if (state != PebbleState.OFF) {
            val dot = when (state) { PebbleState.WORKING -> s.accent2; PebbleState.WAITING -> s.warn; PebbleState.ERROR -> s.bad; else -> s.ok }
            LiveDot(dot, Modifier.align(Alignment.BottomEnd).offset(x = 1.dp, y = 1.dp), pulse = state == PebbleState.WORKING || state == PebbleState.WAITING, ring = s.bg)
        }
    }
}

/**
 * [omegabot 1.0.4b] The Omega face — the soft grey pebble from the HQ 「我」 page
 * (PebbleFace in Mono accent2 #A1A1AA, two dark oval eyes, no mouth). Replaces every Ω.
 * [online] adds the green status dot at the bottom-right.
 */
val OmegaFaceGrey = Color(0xFFA1A1AA)

@Composable
fun OmegaFace(size: Dp, modifier: Modifier = Modifier, online: Boolean = false) {
    PebbleFace("Omega", modifier, size = size, state = if (online) PebbleState.IDLE else PebbleState.OFF, color = OmegaFaceGrey)
}

@Composable
fun LiveDot(color: Color, modifier: Modifier = Modifier, pulse: Boolean = true, size: Dp = 10.dp, ring: Color = Color.Transparent) {
    val reduce = LocalReduceMotion.current
    val t = rememberInfiniteTransition(label = "dot")
    val p by t.animateFloat(0f, 1f, infiniteRepeatable(tween(1400, easing = LinearEasing)), label = "p")
    Box(modifier.size(size + 6.dp), contentAlignment = Alignment.Center) {
        if (pulse && !reduce) Box(Modifier.size(size).graphicsLayer { scaleX = 1f + p * 1.3f; scaleY = 1f + p * 1.3f; alpha = (1f - p) * 0.6f }.background(color, CircleShape))
        Box(Modifier.size(size).border(2.dp, ring, CircleShape).padding(1.dp).background(color, CircleShape))
    }
}

// ───────────────────────── Glass pieces ─────────────────────────

@Composable
fun GlassCircleButton(icon: ImageVector, contentDescription: String?, modifier: Modifier = Modifier, size: Dp = 40.dp, tint: Color? = null, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Box(
        modifier.size(size).clip(CircleShape).background(s.glass).border(0.8.dp, s.glassEdge, CircleShape).pressable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, contentDescription, tint = tint ?: s.ink, modifier = Modifier.size(size * 0.48f)) }
}

@Composable
fun GlassCard(modifier: Modifier = Modifier, shape: RoundedCornerShape = RoundedCornerShape(20.dp), onClick: (() -> Unit)? = null, content: @Composable () -> Unit) {
    val s = LocalOmegaSkin.current
    Box(
        // [omegabot 1.0.1] Borderless soft surface: fewer lines, one radius (20dp) everywhere.
        modifier.clip(shape).background(if (s.dark) s.surface.copy(alpha = 0.86f) else Color.White.copy(alpha = 0.92f))
            .then(if (onClick != null) Modifier.pressable(onClick = onClick) else Modifier),
    ) { content() }
}

/** Primary button with a slowly flowing accent gradient. */
@Composable
fun GradientButton(text: String, modifier: Modifier = Modifier, icon: ImageVector? = null, enabled: Boolean = true, onClick: () -> Unit) {
    val s = animatedSkin(LocalOmegaSkin.current)
    val reduce = LocalReduceMotion.current
    val t = rememberInfiniteTransition(label = "gb")
    val shift by t.animateFloat(0f, 1f, infiniteRepeatable(tween(if (reduce) 1 else 3600, easing = LinearEasing), RepeatMode.Reverse), label = "shift")
    BoxWithConstraints(modifier.height(48.dp).clip(RoundedCornerShape(24.dp)).graphicsLayer { alpha = if (enabled) 1f else 0.45f }) {
        val w = constraints.maxWidth.toFloat().coerceAtLeast(1f)
        Box(
            Modifier.fillMaxSize().background(Brush.linearGradient(listOf(s.accent, s.accent2, s.accent), Offset(-w + 2 * w * shift, 0f), Offset(w * 2 * shift + w, 0f)))
                .pressable(enabled = enabled, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (icon != null) { Icon(icon, null, tint = s.onAccent, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp)) }
                Text(text, color = s.onAccent, style = OmegaType.Row.copy(fontSize = 15.sp))
            }
        }
    }
}

@Composable
fun SectionLabel(text: String, modifier: Modifier = Modifier) {
    Text(text.uppercase(), style = OmegaType.Section, color = LocalOmegaSkin.current.ink2, modifier = modifier.padding(start = 4.dp, top = 18.dp, bottom = 8.dp))
}

/** Slim live "思考流" line: plan › step › tool with a shimmer sweep. */
@Composable
fun ThoughtStream(text: String, modifier: Modifier = Modifier, active: Boolean = true) {
    val s = LocalOmegaSkin.current
    val reduce = LocalReduceMotion.current
    val t = rememberInfiniteTransition(label = "shimmer")
    val x by t.animateFloat(-0.4f, 1.4f, infiniteRepeatable(tween(1800, easing = LinearEasing)), label = "x")
    Row(
        modifier.clip(RoundedCornerShape(14.dp)).background(s.glass).border(0.8.dp, s.glassEdge, RoundedCornerShape(14.dp))
            .drawBehind {
                if (active && !reduce) drawRect(Brush.horizontalGradient(listOf(Color.Transparent, s.accent2.copy(alpha = 0.18f), Color.Transparent), size.width * (x - 0.25f), size.width * (x + 0.25f)))
            }
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LiveDot(if (active) s.accent2 else s.ink2, pulse = active, size = 7.dp)
        Spacer(Modifier.width(6.dp))
        Text("思考流", style = OmegaType.Mono, color = s.accent2)
        Spacer(Modifier.width(8.dp))
        Text(text, style = OmegaType.Mono, color = s.ink3, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** Segmented 建议 / 半自动 / 全自动 dial with a spring-sliding thumb. */
@Composable
fun AutonomyDial(level: Int, onChange: (Int) -> Unit, modifier: Modifier = Modifier, compact: Boolean = false) {
    val s = animatedSkin(LocalOmegaSkin.current)
    val labels = listOf("建议", "半自动", "全自动")
    BoxWithConstraints(modifier.height(if (compact) 32.dp else 40.dp).clip(RoundedCornerShape(20.dp)).background(s.glass).border(0.8.dp, s.glassEdge, RoundedCornerShape(20.dp)).padding(3.dp)) {
        val seg = maxWidth / 3
        val x by animateDpAsState(seg * level, spring(dampingRatio = 0.72f, stiffness = Spring.StiffnessMediumLow), label = "thumb")
        Box(Modifier.offset(x = x).width(seg).fillMaxHeight().clip(RoundedCornerShape(17.dp)).background(s.accentBrush))
        Row(Modifier.fillMaxSize()) {
            labels.forEachIndexed { i, l ->
                val col by animateColorAsState(if (i == level) s.onAccent else s.ink2, label = "c$i")
                Box(Modifier.weight(1f).fillMaxHeight().pressable { onChange(i) }, contentAlignment = Alignment.Center) {
                    Text(l, color = col, style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold))
                }
            }
        }
    }
}


// ───────────────────────── Floating glass tab bar ─────────────────────────

/** [omegabot 1.0.4] Tab = label + glyph from the unified icon set (outlined / filled when selected). */
data class OmegaTabItem(val label: String, val glyph: OmegaGlyphDef)

/** Floating glass 5-tab bar with a spring-sliding glass indicator. */
@Composable
fun OmegaTabBar(items: List<OmegaTabItem>, selected: Int, onSelect: (Int) -> Unit, modifier: Modifier = Modifier) {
    val s = animatedSkin(LocalOmegaSkin.current)
    val shape = RoundedCornerShape(30.dp)
    BoxWithConstraints(
        modifier.fillMaxWidth().padding(horizontal = 14.dp).height(62.dp).clip(shape)
            .background(if (s.dark) s.surface.copy(alpha = 0.82f) else Color.White.copy(alpha = 0.86f))
            .border(0.8.dp, s.glassEdge, shape).padding(5.dp),
    ) {
        val seg = maxWidth / items.size
        val x by animateDpAsState(seg * selected, spring(dampingRatio = 0.68f, stiffness = Spring.StiffnessMediumLow), label = "ind")
        Box(Modifier.offset(x = x).width(seg).fillMaxHeight().clip(RoundedCornerShape(26.dp)).background(s.accent.copy(alpha = if (s.dark) 0.20f else 0.10f)).border(0.8.dp, s.accent.copy(alpha = 0.35f), RoundedCornerShape(26.dp)))
        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.SpaceEvenly) {
            items.forEachIndexed { i, it ->
                val sel = i == selected
                val col by animateColorAsState(if (sel) (if (s.dark) s.ink else s.accent) else s.ink2, label = "tc$i")
                val lift by animateFloatAsState(if (sel) 1f else 0f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium), label = "lift$i")
                Column(
                    Modifier.weight(1f).fillMaxHeight().pressable { onSelect(i) },
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    OmegaGlyph(it.glyph, it.label, tint = col, filled = sel, cutColor = if (s.dark) s.surface else Color.White, size = 22.dp, modifier = Modifier.graphicsLayer { translationY = -lift * 2f; val sc = 1f + 0.08f * lift; scaleX = sc; scaleY = sc })
                    Spacer(Modifier.height(2.dp))
                    Text(it.label, style = OmegaType.Tab, color = col)
                }
            }
        }
    }
}

/** Small mono telemetry chip (tokens / latency / fps). */
@Composable
fun TelemetryChip(text: String, modifier: Modifier = Modifier) {
    val s = LocalOmegaSkin.current
    Text(text, style = OmegaType.Mono, color = s.ink2, modifier = modifier.clip(RoundedCornerShape(8.dp)).background(s.glass).padding(horizontal = 7.dp, vertical = 3.dp))
}

@Suppress("unused")
private val TAU = (2 * PI).toFloat()
