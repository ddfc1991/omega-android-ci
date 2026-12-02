package com.omegabot.voice.ui

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omegabot.ui.GlassCircleButton
import com.omegabot.ui.GradientButton
import com.omegabot.ui.LocalOmegaSkin
import com.omegabot.ui.LocalReduceMotion
import com.omegabot.ui.OmegaOrb
import com.omegabot.ui.OmegaSkin
import com.omegabot.ui.OmegaType
import com.omegabot.ui.OrbState
import com.omegabot.ui.pressable
import com.omegabot.voice.ModelManager
import com.omegabot.voice.ModelSpec
import com.omegabot.voice.OmegaVoiceEngine
import com.omegabot.voice.VoiceBrain
import com.omegabot.voice.VoicePhase
import com.omegabot.voice.VoiceTurn
import com.omegabot.voice.VoiceUiState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Whether the full-screen voice sheet is showing. Opened by the mic button, 更多 › 语音, or a wake word. */
object OmegaVoiceUi {
    private val _visible = MutableStateFlow(false)
    val visible: StateFlow<Boolean> = _visible.asStateFlow()
    fun open() { _visible.value = true }
    fun close() { _visible.value = false }
}

/**
 * Put once at the app root (next to OmegaToastHost). Draws the sheet above
 * everything while [OmegaVoiceUi.visible].
 */
@Composable
fun OmegaVoiceHost(onOpenSettings: () -> Unit, brain: VoiceBrain? = null) {
    val visible by OmegaVoiceUi.visible.collectAsState()
    AnimatedVisibility(visible, enter = fadeIn(), exit = fadeOut()) {
        OmegaVoiceSheet(
            onClose = { OmegaVoiceUi.close() },
            onOpenSettings = { OmegaVoiceUi.close(); onOpenSettings() },
            brain = brain,
        )
    }
}

/** Dark variant of the current skin: the sheet is always pure black, and the orb must stay visible on it. */
@Composable
internal fun voiceSkin(): OmegaSkin {
    val s = LocalOmegaSkin.current
    return if (s.dark) s.copy(bg = Color.Black) else s.copy(
        dark = true, bg = Color.Black, surface = Color(0xFF111113), surface2 = Color(0xFF18181B), edge = Color(0xFF27272A),
        ink = Color(0xFFF5F5F7), ink2 = Color(0xFF8E8E93), ink3 = Color(0xFFC7C7CC),
        accent = s.accent2, accent2 = s.accent2.copy(alpha = 0.7f), onAccent = Color.White,
    )
}

/**
 * Full-screen voice conversation: black canvas, the Omega orb reacting to the
 * live audio level, the live transcript, and a stop button. Everything shown is
 * real engine state — no placeholder content.
 */
@Composable
fun OmegaVoiceSheet(onClose: () -> Unit, onOpenSettings: () -> Unit, brain: VoiceBrain? = null) {
    val ctx = LocalContext.current
    val skin = voiceSkin()
    val st by OmegaVoiceEngine.state.collectAsState()
    var permissionDenied by remember { mutableStateOf(false) }

    val askMic = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        permissionDenied = !ok
        if (ok) OmegaVoiceEngine.startConversation(ctx, brain)
    }
    LaunchedEffect(Unit) {
        if (ctx.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            OmegaVoiceEngine.startConversation(ctx, brain)
        } else askMic.launch(Manifest.permission.RECORD_AUDIO)
    }
    DisposableEffect(Unit) { onDispose { OmegaVoiceEngine.stop() } }
    BackHandler { onClose() }

    CompositionLocalProvider(LocalOmegaSkin provides skin) {
        Box(Modifier.fillMaxSize().background(Color.Black).statusBarsPadding().navigationBarsPadding()) {
            Column(Modifier.fillMaxSize()) {
                TopRow(st, onClose, onOpenSettings)
                when {
                    permissionDenied || st.needsMicPermission -> MicPermissionState(
                        onRequest = { askMic.launch(Manifest.permission.RECORD_AUDIO) },
                        onOpenSettings = {
                            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        },
                    )
                    st.missing.isNotEmpty() -> MissingModelsState(st.missing, onReady = { OmegaVoiceEngine.startConversation(ctx, brain) })
                    else -> Conversation(st, onRetry = { OmegaVoiceEngine.clearError(); OmegaVoiceEngine.startConversation(ctx, brain) }, onStop = onClose)
                }
            }
        }
    }
}

@Composable
private fun TopRow(st: VoiceUiState, onClose: () -> Unit, onOpenSettings: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        GlassCircleButton(Icons.Outlined.Close, "关闭", onClick = onClose)
        Spacer(Modifier.weight(1f))
        val tag = when {
            st.brainLabel != null && st.echoCancel -> "${st.brainLabel} · 回声消除"
            st.brainLabel != null -> st.brainLabel
            else -> "离线语音"
        }
        Text(tag, style = OmegaType.Caption, color = s.ink2, maxLines = 1)
        Spacer(Modifier.weight(1f))
        GlassCircleButton(Icons.Outlined.Settings, "语音设置", onClick = onOpenSettings)
    }
}

@Composable
private fun Conversation(st: VoiceUiState, onRetry: () -> Unit, onStop: () -> Unit) {
    val s = LocalOmegaSkin.current
    Column(Modifier.fillMaxSize()) {
        Spacer(Modifier.height(24.dp))
        // Orb: listening pulses with your voice, speaking with Omega's.
        val orbState = when (st.phase) {
            VoicePhase.LISTENING, VoicePhase.SPEAKING -> OrbState.SPEAKING
            VoicePhase.THINKING -> OrbState.THINKING
            else -> OrbState.IDLE
        }
        Box(Modifier.fillMaxWidth().height(240.dp), contentAlignment = Alignment.Center) {
            LevelHalo(st.level, active = st.phase == VoicePhase.LISTENING || st.phase == VoicePhase.SPEAKING)
            OmegaOrb(
                orbState,
                modifier = Modifier
                    .semantics { contentDescription = if (st.phase == VoicePhase.SPEAKING) "点一下打断" else "Omega" }
                    .pressable(enabled = st.phase == VoicePhase.SPEAKING || st.phase == VoicePhase.THINKING) { OmegaVoiceEngine.interrupt() },
                size = 168.dp,
                level = st.level,
            )
        }
        Text(
            statusLine(st),
            style = OmegaType.Body,
            color = if (st.error != null) s.bad else s.ink2,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp),
            maxLines = 3,
            textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        )
        st.brainNotice?.let {
            Text(it, style = OmegaType.Caption, color = s.warn, modifier = Modifier.fillMaxWidth().padding(horizontal = 32.dp, vertical = 4.dp), maxLines = 2, textAlign = androidx.compose.ui.text.style.TextAlign.Center)
        }
        if (st.error != null && st.phase == VoicePhase.IDLE) {
            Spacer(Modifier.height(14.dp))
            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                GradientButton("再说一次", modifier = Modifier.width(160.dp), onClick = onRetry)
            }
        }
        Spacer(Modifier.height(20.dp))
        Transcript(st, Modifier.weight(1f))
        StopButton(onStop)
        Spacer(Modifier.height(20.dp))
    }
}

private fun statusLine(st: VoiceUiState): String = when {
    st.error != null -> st.error
    st.loading != null -> "正在加载${st.loading}…"
    else -> when (st.phase) {
        VoicePhase.IDLE -> if (st.turns.isEmpty()) "准备中…" else "已结束，点「再说一次」继续"
        VoicePhase.WAKE -> "等你说唤醒词"
        VoicePhase.LISTENING -> if (st.partial.isEmpty()) "在听，说吧" else "在听…"
        VoicePhase.THINKING -> "在想…"
        VoicePhase.SPEAKING -> "说话或点光球可以打断"
    }
}

@Composable
private fun LevelHalo(level: Float, active: Boolean) {
    val s = LocalOmegaSkin.current
    val reduce = LocalReduceMotion.current
    val target = if (active && !reduce) level else 0f
    val v by animateFloatAsState(target, spring(dampingRatio = 0.6f, stiffness = Spring.StiffnessMediumLow), label = "halo")
    Canvas(Modifier.size(240.dp)) {
        val base = size.minDimension / 2f * 0.74f
        drawCircle(s.accent.copy(alpha = 0.10f + 0.20f * v), radius = base * (1f + 0.28f * v))
        drawCircle(s.accent.copy(alpha = 0.05f + 0.10f * v), radius = base * (1f + 0.5f * v))
    }
}

@Composable
private fun Transcript(st: VoiceUiState, modifier: Modifier) {
    val s = LocalOmegaSkin.current
    val list = rememberLazyListState()
    val rows: List<VoiceTurn> = buildList {
        addAll(st.turns.takeLast(12))
        if (st.partial.isNotEmpty()) add(VoiceTurn(true, st.partial))
        if (st.reply.isNotEmpty()) add(VoiceTurn(false, st.reply))
    }
    LaunchedEffect(rows.size, st.partial, st.reply.length) { if (rows.isNotEmpty()) list.animateScrollToItem(rows.lastIndex) }
    if (rows.isEmpty()) { Spacer(modifier); return }
    LazyColumn(modifier.fillMaxWidth().padding(horizontal = 24.dp), state = list, verticalArrangement = Arrangement.spacedBy(14.dp)) {
        itemsIndexed(rows) { i, t ->
            val live = i == rows.lastIndex && (st.partial.isNotEmpty() || st.reply.isNotEmpty())
            Column(Modifier.fillMaxWidth()) {
                Text(if (t.fromUser) "你" else "Omega", style = OmegaType.Section, color = s.ink2)
                Spacer(Modifier.height(4.dp))
                Text(
                    t.text + if (t.interrupted) "（被打断）" else "",
                    style = if (t.fromUser) OmegaType.Body.copy(fontSize = 17.sp) else OmegaType.Body.copy(fontSize = 19.sp, fontWeight = FontWeight.Medium, lineHeight = 27.sp),
                    color = when { t.fromUser && live -> s.ink2; t.fromUser -> s.ink3; else -> s.ink },
                    overflow = TextOverflow.Clip,
                )
            }
        }
    }
}

@Composable
private fun StopButton(onStop: () -> Unit) {
    val s = LocalOmegaSkin.current
    Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(
            Modifier.size(68.dp).clip(CircleShape).background(s.glass).border(1.dp, s.glassEdge, CircleShape)
                .semantics { contentDescription = "停止" }
                .pressable(onClick = onStop),
            contentAlignment = Alignment.Center,
        ) {
            Box(Modifier.size(22.dp).clip(RoundedCornerShape(5.dp)).background(s.bad))
        }
        Spacer(Modifier.height(6.dp))
        Text("停止", style = OmegaType.Caption, color = s.ink2)
    }
}

@Composable
private fun MicPermissionState(onRequest: () -> Unit, onOpenSettings: () -> Unit) {
    val s = LocalOmegaSkin.current
    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 48.dp)) {
        Text("需要麦克风权限", style = OmegaType.Title, color = s.ink)
        Spacer(Modifier.height(8.dp))
        Text("语音只在本机识别，不会上传录音。只有识别出的文字会发给你配置的模型。", style = OmegaType.Body, color = s.ink2)
        Spacer(Modifier.height(24.dp))
        GradientButton("允许麦克风", modifier = Modifier.fillMaxWidth(), onClick = onRequest)
        Spacer(Modifier.height(14.dp))
        Text("在系统设置里打开 ›", style = OmegaType.Caption, color = s.accent, modifier = Modifier.pressable(onClick = onOpenSettings).padding(vertical = 6.dp))
    }
}

@Composable
private fun MissingModelsState(missing: List<ModelSpec>, onReady: () -> Unit) {
    val s = LocalOmegaSkin.current
    val ctx = LocalContext.current
    val states by ModelManager.states.collectAsState()
    val allDone = missing.all { states[it.id] is ModelManager.State.Installed }
    LaunchedEffect(allDone) { if (allDone) onReady() }
    val busy = missing.any { val x = states[it.id]; x is ModelManager.State.Queued || x is ModelManager.State.Downloading || x is ModelManager.State.Verifying || x is ModelManager.State.Extracting }
    val totalMb = missing.sumOf { it.bytes } / 1_048_576
    Column(Modifier.fillMaxWidth().padding(horizontal = 28.dp, vertical = 40.dp)) {
        Text("模型未下载", style = OmegaType.Title, color = s.ink)
        Spacer(Modifier.height(8.dp))
        Text("离线语音需要先下载 $totalMb MB 模型，之后识别和朗读都在本机完成。建议连 Wi-Fi。", style = OmegaType.Body, color = s.ink2)
        Spacer(Modifier.height(20.dp))
        missing.forEach { spec -> ModelProgressRow(spec, states[spec.id] ?: ModelManager.State.NotInstalled); Spacer(Modifier.height(12.dp)) }
        Spacer(Modifier.height(12.dp))
        if (!busy) GradientButton(if (missing.any { states[it.id] is ModelManager.State.Failed }) "继续下载" else "下载", modifier = Modifier.fillMaxWidth()) {
            ModelManager.enqueue(ctx, missing)
        }
    }
}

/** One model with its live state; shared by the sheet and the settings screen. */
@Composable
internal fun ModelProgressRow(spec: ModelSpec, state: ModelManager.State, trailing: (@Composable () -> Unit)? = null) {
    val s = LocalOmegaSkin.current
    Column(Modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(spec.title, style = OmegaType.Row, color = s.ink)
                Text("${spec.subtitle} · ${spec.bytes / 1_048_576} MB", style = OmegaType.Caption, color = s.ink2)
            }
            Text(stateLabel(state), style = OmegaType.Caption, color = stateColor(state, s))
            if (trailing != null) { Spacer(Modifier.width(10.dp)); trailing() }
        }
        if (state is ModelManager.State.Downloading) {
            Spacer(Modifier.height(6.dp))
            ProgressBar(state.fraction)
        }
    }
}

internal fun stateLabel(st: ModelManager.State): String = when (st) {
    ModelManager.State.NotInstalled -> "未下载"
    ModelManager.State.Queued -> "排队中"
    is ModelManager.State.Downloading -> {
        val pct = (st.fraction * 100).toInt()
        val speed = if (st.bytesPerSec > 0) " · ${"%.1f".format(st.bytesPerSec / 1_048_576.0)} MB/s" else ""
        "$pct%$speed"
    }
    ModelManager.State.Verifying -> "校验中"
    ModelManager.State.Extracting -> "解压中"
    ModelManager.State.Installed -> "已就绪"
    is ModelManager.State.Failed -> st.message
}

internal fun stateColor(st: ModelManager.State, s: OmegaSkin): Color = when (st) {
    ModelManager.State.Installed -> s.ok
    is ModelManager.State.Failed -> s.bad
    ModelManager.State.NotInstalled -> s.ink2
    else -> s.warn
}

@Composable
internal fun ProgressBar(fraction: Float) {
    val s = LocalOmegaSkin.current
    Box(Modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(s.edge)) {
        Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).clip(RoundedCornerShape(2.dp)).background(s.accent))
    }
}
