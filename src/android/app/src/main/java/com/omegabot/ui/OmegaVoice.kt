package com.omegabot.ui

import android.Manifest
import android.app.Activity
import android.app.ActivityManager
import android.app.ActivityOptions
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.speech.SpeechRecognizer
import android.view.Display
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import com.openminis.app.speech.RecognitionError
import com.openminis.app.speech.SpeechRecognitionEngine
import com.openminis.app.speech.SpeechRecognitionManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.Locale
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * [omegabot 1.0.4] Voice input that never fails silently.
 *
 * Chain: system SpeechRecognizer (when the ROM ships one) → the provider's
 * cloud ASR configured in 语音 / 模型 (re-using the audio the system engine
 * retained, or recording afresh) → a clear message saying what is missing.
 * Before recording, Omega takes input focus back from any virtual display
 * (an app the agent opened there can hold the focused display; Android only
 * lets the focused, top app use the mic).
 */
object OmegaVoice {
    enum class Engine(val label: String) { SYSTEM("系统语音识别"), PROVIDER("服务商云端识别") }

    sealed class State {
        data object Idle : State()
        data class Listening(val engine: Engine, val level: Float, val partial: String) : State()
        data class Transcribing(val engine: Engine) : State()
        data class Error(val message: String, val fixPermission: Boolean = false) : State()
    }

    fun hasMic(ctx: Context) = ContextCompat.checkSelfPermission(ctx, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED

    fun systemAvailable(ctx: Context): Boolean = runCatching { SpeechRecognizer.isRecognitionAvailable(ctx) }.getOrDefault(false)

    fun onDeviceAvailable(ctx: Context): Boolean =
        Build.VERSION.SDK_INT >= 31 && runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(ctx) }.getOrDefault(false)

    private fun engines(ctx: Context): Pair<SpeechRecognitionEngine?, SpeechRecognitionEngine?> {
        SpeechRecognitionManager.init(ctx)
        val all = SpeechRecognitionManager.availableEngines()
        return all.firstOrNull { it.id == "system" } to all.firstOrNull { it.id == "provider" }
    }

    fun providerAvailable(ctx: Context): Boolean = runCatching { engines(ctx).second?.isAvailable == true }.getOrDefault(false)

    fun activityOf(ctx: Context): Activity? {
        var c: Context? = ctx
        while (c is ContextWrapper) { if (c is Activity) return c; c = c.baseContext }
        return null
    }

    /** Bring Omega's task to the front of the default display if it lost focus to a virtual display. */
    suspend fun reclaimFocus(ctx: Context): Boolean {
        val act = activityOf(ctx) ?: return false
        if (act.hasWindowFocus()) return true
        runCatching {
            val am = act.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
            val opts = ActivityOptions.makeBasic().setLaunchDisplayId(Display.DEFAULT_DISPLAY)
            am.moveTaskToFront(act.taskId, 0, opts.toBundle())
        }
        repeat(10) { if (act.hasWindowFocus()) return true; delay(100) }
        return act.hasWindowFocus()
    }

    fun errorText(e: RecognitionError, msg: String?): String = when (e) {
        RecognitionError.NO_MATCH -> "没听到说话：请靠近麦克风再说一次"
        RecognitionError.TRANSCRIPTION_FAILED -> "听到了声音，但没识别出文字"
        RecognitionError.NETWORK -> "网络不通，识别服务连不上"
        RecognitionError.PERMISSION_DENIED -> "没有麦克风权限"
        RecognitionError.OEM_NO_SERVICE -> "这台手机没有系统语音识别服务"
        RecognitionError.RECOGNIZER_BUSY -> "系统识别服务正忙"
        RecognitionError.LANGUAGE_UNSUPPORTED -> "系统识别不支持当前语言"
        RecognitionError.AUDIO_ERROR -> "麦克风录音失败"
        RecognitionError.MIC_IN_USE -> "麦克风被其他应用占用（通话、录音或虚拟屏里的应用）"
        RecognitionError.TIMED_OUT -> "识别超时"
        RecognitionError.UNKNOWN -> "识别失败"
    } + (msg?.takeIf { it.isNotBlank() }?.let { "（${it.take(80)}）" } ?: "")

    /** Errors where the next engine in the chain is worth a try. */
    private fun fallThrough(e: RecognitionError) = e != RecognitionError.PERMISSION_DENIED && e != RecognitionError.MIC_IN_USE && e != RecognitionError.NO_MATCH

    /**
     * Run the chain once. [onState] gets every transition (main thread from the
     * engines' callbacks); [onText] gets the final text. Returns a stopper.
     */
    fun start(ctx: Context, onState: (State) -> Unit, onText: (String, Engine) -> Unit): () -> Unit {
        val (sys, prov) = engines(ctx)
        val locale = Locale.getDefault()
        var active: SpeechRecognitionEngine? = null
        var done = false
        fun finishErr(m: String) { if (!done) { done = true; onState(State.Error(m)) } }

        fun runProvider(retained: ByteArray?, why: String?) {
            val p = prov
            if (p == null || !p.isAvailable) {
                finishErr(listOfNotNull(why, "也没有配置云端语音识别：到 我的 › 语音 里选一个支持转写的模型").joinToString("；"))
                return
            }
            active = p
            val l = object : SpeechRecognitionEngine.Listener {
                override fun onPartial(text: String) {}
                override fun onFinal(text: String) {
                    if (done) return
                    done = true
                    if (text.isBlank()) onState(State.Error("云端识别没有返回文字")) else { onState(State.Idle); onText(text.trim(), Engine.PROVIDER) }
                }
                override fun onError(error: RecognitionError, message: String?) { finishErr("云端识别：" + errorText(error, message)) }
                override fun onRmsDb(rms: Float) { if (!done && retained == null) onState(State.Listening(Engine.PROVIDER, levelOf(rms), "")) }
                override fun onReadyForSpeech() { if (!done) onState(State.Listening(Engine.PROVIDER, 0f, "")) }
            }
            if (retained != null) { onState(State.Transcribing(Engine.PROVIDER)); p.transcribeRetained(retained, locale, l) }
            else { onState(State.Listening(Engine.PROVIDER, 0f, "")); p.start(locale, l) }
        }

        if (sys != null && sys.isAvailable && systemAvailable(ctx)) {
            active = sys
            var retained: ByteArray? = null
            onState(State.Listening(Engine.SYSTEM, 0f, ""))
            sys.start(locale, object : SpeechRecognitionEngine.Listener {
                var partial = ""
                override fun onPartial(text: String) { partial = text; if (!done) onState(State.Listening(Engine.SYSTEM, 0f, text)) }
                override fun onFinal(text: String) {
                    if (done) return
                    if (text.isBlank()) { if (retained != null) runProvider(retained, null) else finishErr(errorText(RecognitionError.NO_MATCH, null)); return }
                    done = true; onState(State.Idle); onText(text.trim(), Engine.SYSTEM)
                }
                override fun onRetainedAudio(wav: ByteArray) { retained = wav }
                override fun onError(error: RecognitionError, message: String?) {
                    if (done) return
                    if (fallThrough(error)) runProvider(retained, "系统识别：" + errorText(error, message))
                    else finishErr(errorText(error, message))
                }
                override fun onRmsDb(rms: Float) { if (!done) onState(State.Listening(Engine.SYSTEM, levelOf(rms), partial)) }
            })
        } else {
            runProvider(null, "这台手机没有系统语音识别服务")
        }
        return { runCatching { active?.stop() } }
    }

    /** SpeechRecognizer RMS dB (≈ -2..10) → 0..1. */
    private fun levelOf(rmsDb: Float) = ((rmsDb + 2f) / 12f).coerceIn(0f, 1f)

    fun openAppSettings(ctx: Context) {
        runCatching {
            ctx.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", ctx.packageName, null)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        }
    }

    const val VIRTUAL_DISPLAY_AUDIO_NOTE =
        "虚拟屏里的应用没有独立的声音输出：它们的声音和主屏混在手机扬声器里，不能单独静音或录下来。" +
            "虚拟屏里的应用占用麦克风（通话、录音）时，语音输入会提示“麦克风被占用”。"
}

/** Mic state holder for a composer: permission flow + chain + focus reclaim. */
@Stable
class OmegaMicController internal constructor() {
    var state: OmegaVoice.State by mutableStateOf(OmegaVoice.State.Idle)
        internal set
    internal var stopper: (() -> Unit)? = null
    internal var toggle: () -> Unit = {}
    val listening get() = state is OmegaVoice.State.Listening || state is OmegaVoice.State.Transcribing
    fun press() = toggle()
    fun dismissError() { if (state is OmegaVoice.State.Error) state = OmegaVoice.State.Idle }
}

@Composable
fun rememberOmegaMic(onText: (String) -> Unit): OmegaMicController {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = remember { OmegaMicController() }
    fun begin() {
        scope.launch {
            OmegaVoice.reclaimFocus(ctx)
            c.stopper = OmegaVoice.start(ctx, onState = { c.state = it }, onText = { t, _ -> onText(t) })
        }
    }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        if (ok) begin() else {
            val act = OmegaVoice.activityOf(ctx)
            val permanently = act != null && !act.shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)
            c.state = OmegaVoice.State.Error(
                if (permanently) "麦克风权限已被关闭：到系统设置 › 应用 › Omega › 权限 里打开" else "需要麦克风权限才能语音输入",
                fixPermission = permanently,
            )
        }
    }
    c.toggle = {
        when {
            c.listening -> { c.stopper?.invoke() }
            !OmegaVoice.hasMic(ctx) -> launcher.launch(Manifest.permission.RECORD_AUDIO)
            else -> begin()
        }
    }
    DisposableEffect(Unit) { onDispose { c.stopper?.invoke() } }
    return c
}

/** Round mic button with a live level ring. */
@Composable
fun OmegaMicButton(c: OmegaMicController, modifier: Modifier = Modifier, size: androidx.compose.ui.unit.Dp = 40.dp) {
    val s = LocalOmegaSkin.current
    val st = c.state
    val lvl by animateFloatAsState((st as? OmegaVoice.State.Listening)?.level ?: 0f, tween(120), label = "micLvl")
    val on = c.listening
    Box(
        modifier.size(size).clip(CircleShape)
            .background(if (on) s.bad.copy(alpha = 0.18f + 0.25f * lvl) else s.glass)
            .border(if (on) (1.5f + 3f * lvl).dp else 0.8.dp, if (on) s.bad else s.edge, CircleShape)
            .pressable(onClick = { c.press() }).testTag("omega_mic"),
        contentAlignment = Alignment.Center,
    ) {
        OmegaGlyph(if (on) OmegaIcons.stop else OmegaIcons.mic, if (on) "停止录音" else "语音输入", tint = if (on) s.bad else s.ink, size = size * 0.5f)
    }
}

/** One-line status under a composer: listening / transcribing / error (never silent). */
@Composable
fun OmegaMicStatus(c: OmegaMicController, modifier: Modifier = Modifier, onOpenTest: (() -> Unit)? = null) {
    val s = LocalOmegaSkin.current
    val ctx = LocalContext.current
    when (val st = c.state) {
        is OmegaVoice.State.Listening -> Text(
            if (st.partial.isNotBlank()) st.partial else "正在听（${st.engine.label}）… 再点一次结束",
            style = OmegaType.Caption, color = s.ink2, modifier = modifier, maxLines = 2,
        )
        is OmegaVoice.State.Transcribing -> Text("正在转写（${st.engine.label}）…", style = OmegaType.Caption, color = s.ink2, modifier = modifier)
        is OmegaVoice.State.Error -> Row(modifier, verticalAlignment = Alignment.CenterVertically) {
            Text(st.message, style = OmegaType.Caption, color = s.bad, modifier = Modifier.weight(1f), maxLines = 3)
            if (st.fixPermission) Text("去设置", style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.accent, modifier = Modifier.padding(start = 8.dp).pressable { OmegaVoice.openAppSettings(ctx) })
            else if (onOpenTest != null) Text("语音自检", style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.accent, modifier = Modifier.padding(start = 8.dp).pressable(onClick = onOpenTest))
            Text("知道了", style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(start = 10.dp).pressable { c.dismissError() })
        }
        OmegaVoice.State.Idle -> Unit
    }
}

// ───────────────────────── 诊断 › 语音自检 ─────────────────────────

@Composable
fun OmegaVoiceTestScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    var perm by remember { mutableStateOf(OmegaVoice.hasMic(ctx)) }
    val sysOk = remember { OmegaVoice.systemAvailable(ctx) }
    val onDevice = remember { OmegaVoice.onDeviceAvailable(ctx) }
    var provOk by remember { mutableStateOf<Boolean?>(null) }
    LaunchedEffect(Unit) { provOk = withContext(Dispatchers.Default) { OmegaVoice.providerAvailable(ctx) } }
    val levels = remember { mutableStateListOf<Float>() }
    var meterJob by remember { mutableStateOf<Job?>(null) }
    var meterResult by remember { mutableStateOf<String?>(null) }
    var meterBad by remember { mutableStateOf(false) }
    var peakDb by remember { mutableFloatStateOf(-90f) }
    var asrResult by remember { mutableStateOf<String?>(null) }
    val mic = rememberOmegaMic { t -> asrResult = "识别结果：$t" }
    val permLauncher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { perm = it }

    fun startMeter() {
        meterJob?.cancel()
        levels.clear(); meterResult = null; meterBad = false; peakDb = -90f
        meterJob = scope.launch {
            OmegaVoice.reclaimFocus(ctx)
            val res = withContext(Dispatchers.IO) {
                runCatching {
                    val rate = 16_000
                    val minBuf = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
                    if (minBuf <= 0) error("设备不支持 16 kHz 单声道录音")
                    @Suppress("MissingPermission")
                    val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT, max(minBuf, rate / 5 * 2))
                    if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); error("麦克风初始化失败（可能被其他应用占用）") }
                    val buf = ShortArray(rate / 20) // 50 ms
                    var voiced = 0; var frames = 0; var peak = -90f; var zeroReads = 0
                    try {
                        rec.startRecording()
                        if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) error("无法开始录音（麦克风被占用？）")
                        val end = System.currentTimeMillis() + 5_000
                        while (isActive && System.currentTimeMillis() < end) {
                            val n = rec.read(buf, 0, buf.size)
                            if (n <= 0) { zeroReads++; if (zeroReads > 20) error("读不到麦克风数据（代码 $n）"); continue }
                            var sum = 0.0
                            for (i in 0 until n) { val v = buf[i].toDouble(); sum += v * v }
                            val rms = sqrt(sum / n)
                            val db = if (rms < 1) -90f else (20 * log10(rms / 32768.0)).toFloat()
                            frames++; if (db > -45f) voiced++
                            if (db > peak) peak = db
                            val p = peak
                            withContext(Dispatchers.Main) { levels.add(((db + 70f) / 60f).coerceIn(0f, 1f)); if (levels.size > 100) levels.removeAt(0); peakDb = p }
                        }
                    } finally { runCatching { rec.stop() }; rec.release() }
                    Triple(frames, voiced, peak)
                }
            }
            res.onSuccess { (frames, voiced, peak) ->
                when {
                    frames == 0 -> { meterBad = true; meterResult = "没有收到任何音频帧" }
                    peak < -60f -> { meterBad = true; meterResult = "5 秒内几乎没有声音（峰值 ${peak.toInt()} dBFS）：麦克风可能被静音、被占用，或这是没有麦克风的模拟器" }
                    voiced == 0 -> { meterBad = true; meterResult = "只录到很小的声音（峰值 ${peak.toInt()} dBFS）：请靠近麦克风大声一点" }
                    else -> meterResult = "麦克风正常：峰值 ${peak.toInt()} dBFS，有声片段 ${voiced * 50} ms"
                }
            }.onFailure { meterBad = true; meterResult = it.message ?: "录音失败" }
        }
    }

    OmegaPageScaffold(title = "语音自检", onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = 28.dp)) {
            OmegaSectionTitle("检查项")
            OmegaCard(Modifier.fillMaxWidth().testTag("omega_voice_checks")) {
                CheckRow("麦克风权限", if (perm) "已授权" else "未授权", perm, action = if (perm) null else "授权") { permLauncher.launch(Manifest.permission.RECORD_AUDIO) }
                OmegaDivider()
                CheckRow("系统语音识别", if (sysOk) (if (onDevice) "可用 · 支持离线识别" else "可用") else "这台手机没有（会改用云端识别）", sysOk)
                OmegaDivider()
                CheckRow("云端语音识别", when (provOk) { null -> "检查中…"; true -> "已配置"; false -> "未配置：到 我的 › 语音 选择转写模型" }, provOk == true)
                OmegaDivider()
                CheckRow("识别顺序", "系统识别 → 云端识别 → 明确报错", true)
            }
            OmegaSectionTitle("录音电平（5 秒）")
            OmegaCard(Modifier.fillMaxWidth().testTag("omega_voice_meter")) {
                Column(Modifier.padding(16.dp)) {
                    Row(Modifier.fillMaxWidth().height(64.dp), horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.Bottom) {
                        val shown = levels.takeLast(60)
                        repeat(60) { i ->
                            val v = shown.getOrNull(i - (60 - shown.size)) ?: 0f
                            Box(Modifier.weight(1f).fillMaxHeight(0.06f + 0.94f * v).clip(RoundedCornerShape(2.dp)).background(if (v > 0.42f) s.ok else s.ink2.copy(alpha = 0.35f)))
                        }
                    }
                    Spacer(Modifier.height(8.dp))
                    Text(
                        meterResult ?: if (meterJob?.isActive == true) "录音中… 请说几句话（峰值 ${peakDb.toInt()} dBFS）" else "点“开始”后说几句话，检查麦克风是否有声音。",
                        style = OmegaType.Caption, color = if (meterBad) s.bad else s.ink2,
                    )
                    Spacer(Modifier.height(10.dp))
                    OmegaPillButton(if (meterJob?.isActive == true) "录音中…" else "开始", glyph = OmegaIcons.mic, primary = true, enabled = perm && meterJob?.isActive != true) { startMeter() }
                }
            }
            OmegaSectionTitle("试一次识别")
            OmegaCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        OmegaMicButton(mic, size = 48.dp)
                        Spacer(Modifier.width(12.dp))
                        Text(if (mic.listening) "再点一次结束" else "点麦克风，说一句话", style = OmegaType.Body, color = s.ink)
                    }
                    Spacer(Modifier.height(8.dp))
                    OmegaMicStatus(mic)
                    asrResult?.let { Text(it, style = OmegaType.Body, color = s.ok) }
                }
            }
            OmegaSectionTitle("关于虚拟屏")
            OmegaCard(Modifier.fillMaxWidth()) {
                Text(OmegaVoice.VIRTUAL_DISPLAY_AUDIO_NOTE, style = OmegaType.Caption.copy(lineHeight = 18.sp), color = s.ink2, modifier = Modifier.padding(16.dp))
            }
        }
    }
}


@Composable
private fun CheckRow(title: String, detail: String, ok: Boolean, action: String? = null, onAction: () -> Unit = {}) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(22.dp).clip(CircleShape).background((if (ok) s.ok else s.warn).copy(alpha = 0.2f)), contentAlignment = Alignment.Center) {
            OmegaGlyph(if (ok) OmegaIcons.check else OmegaIcons.alert, null, tint = if (ok) s.ok else s.warn, size = 14.dp)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = OmegaType.Row, color = s.ink)
            Text(detail, style = OmegaType.Caption, color = s.ink2)
        }
        if (action != null) OmegaPillButton(action, primary = true, onClick = onAction)
    }
}
