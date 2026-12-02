package com.omegabot.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Process
import android.util.Log
import com.omegabot.voice.audio.AudioRouting
import com.omegabot.voice.audio.MicSource
import com.omegabot.voice.audio.PcmPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.Executors
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.PI
import kotlin.math.log10
import kotlin.math.sin

enum class VoicePhase {
    /** Nothing running. */
    IDLE,
    /** Mic open, waiting for the wake word (always-on service). */
    WAKE,
    /** Listening to the user (VAD + ASR). */
    LISTENING,
    /** Text sent; waiting for the first spoken sentence. Speaking again interrupts. */
    THINKING,
    /** Omega is talking; speaking over it interrupts (barge-in). */
    SPEAKING,
}

data class VoiceTurn(val fromUser: Boolean, val text: String, val interrupted: Boolean = false)

data class VoiceUiState(
    val phase: VoicePhase = VoicePhase.IDLE,
    /** Live partial of what the user is saying right now. */
    val partial: String = "",
    /** Reply text of the current turn as it streams. */
    val reply: String = "",
    val turns: List<VoiceTurn> = emptyList(),
    /** 0..1: mic level while listening, output level while speaking. */
    val level: Float = 0f,
    val error: String? = null,
    /** Non-empty when the conversation cannot start until these are downloaded. */
    val missing: List<ModelSpec> = emptyList(),
    val needsMicPermission: Boolean = false,
    /** Short status while models load (first use takes a moment). */
    val loading: String? = null,
    val echoCancel: Boolean = false,
    val wakeArmed: Boolean = false,
    val brainLabel: String? = null,
    /** [omega 1.0.5] Chinese note for the last turn, e.g. a fallback to the chat model. */
    val brainNotice: String? = null,
    /** Measured synthesis real-time factor on this phone (synth time / audio time), last turn. >1 means gaps. */
    val ttsRtf: Float? = null,
)

/**
 * [omega-voice] The offline voice loop, process-wide (the sheet and the wake-word
 * service drive the same instance).
 *
 *   IDLE ──open sheet──► LISTENING ──VAD end──► THINKING ──1st sentence──► SPEAKING
 *     ▲                     ▲   ▲                  │ user speaks                │ done
 *     │                     │   └──── barge-in ────┴────────────────────────────┤
 *   stop                  wake word                                              ▼
 *     └──────────── WAKE ◄──────────── (wake mode) ◄──────── continuous? LISTENING : WAKE/IDLE
 *
 * Threads: the mic thread only enqueues 32 ms frames; one worker thread runs
 * KWS / VAD / ASR on them in order; synthesis and playback are two coroutines
 * connected by a 2-sentence channel so the next sentence is synthesised while the
 * current one plays; all state changes go through one control dispatcher.
 */
object OmegaVoiceEngine {
    private const val TAG = "OmegaVoice"

    private val _state = MutableStateFlow(VoiceUiState())
    val state: StateFlow<VoiceUiState> = _state.asStateFlow()

    private val control = Executors.newSingleThreadExecutor { r -> Thread(r, "omega-voice-ctl") }.asCoroutineDispatcher()
    private val synthDispatcher = Executors.newSingleThreadExecutor { r -> Thread(r, "omega-voice-tts") }.asCoroutineDispatcher()
    private val scope = CoroutineScope(SupervisorJob() + control)

    /** Integration installs the default brain (see integration/OmegaVoiceBindings.kt). */
    @Volatile var brainFactory: ((Context) -> VoiceBrain)? = null

    // ---- session resources (touched on control or worker thread as documented) ----
    private lateinit var app: Context
    private var settings = VoiceSettings()
    private var mic: MicSource? = null
    private var routing: AudioRouting? = null
    private var brain: VoiceBrain? = null
    private var worker: Thread? = null
    private val frames = LinkedBlockingQueue<FloatArray>(400) // ≈ 12.8 s

    // Models: loaded on the worker / synth threads, released after a quiet period.
    @Volatile private var vadEndpoint: SileroVad? = null
    @Volatile private var vadBarge: SileroVad? = null
    @Volatile private var asr: OmegaAsr? = null
    @Volatile private var tts: OmegaTts? = null
    @Volatile private var kws: WakeWordSpotter? = null
    private var unloadJob: Job? = null

    private enum class Mode { OFF, WAKE, LISTEN, MONITOR }
    @Volatile private var mode = Mode.OFF
    @Volatile private var wakeMode = false        // the service owns the session
    @Volatile private var conversation = false    // the sheet (or a wake) started a conversation

    private var turnJob: Job? = null
    @Volatile private var player: PcmPlayer? = null
    private var levelJob: Job? = null

    // ---------------------------------------------------------------- public API

    /** Open the voice sheet: start listening right away. */
    fun startConversation(ctx: Context, brainOverride: VoiceBrain? = null) {
        app = ctx.applicationContext
        scope.launch {
            // A wake word already started a conversation: the sheet just attaches to it.
            if (conversation && mic != null && _state.value.phase != VoicePhase.IDLE) return@launch
            settings = VoiceSettingsStore.current(app)
            _state.update { it.copy(error = null, missing = emptyList(), needsMicPermission = false) }
            if (!preflight(includeWake = false)) return@launch
            brain = brainOverride ?: brainFactory?.invoke(app)
            if (brain == null) { fail("语音没有接到对话管线（集成缺少 brainFactory）"); return@launch }
            brain?.reset()
            conversation = true
            if (!openAudio()) return@launch
            _state.update { it.copy(brainLabel = brain?.label) }
            enterListening(preroll = FloatArray(0))
            // Warm the synthesiser while the user is still talking (first load ≈ 1 s, estimate).
            scope.launch(synthDispatcher) { loadTts() }
        }
    }

    /** Called by [WakeWordService]. Returns false (with state.error set) if it cannot arm. */
    fun startWakeLoop(ctx: Context) {
        app = ctx.applicationContext
        scope.launch {
            settings = VoiceSettingsStore.current(app)
            if (!preflight(includeWake = true)) return@launch
            wakeMode = true
            if (!openAudio()) { wakeMode = false; return@launch }
            if (!conversation) enterWake()
        }
    }

    fun stopWakeLoop() {
        scope.launch {
            wakeMode = false
            _state.update { it.copy(wakeArmed = false) }
            if (!conversation) shutdownSession()
        }
    }

    /** Tap on the orb while Omega talks: stop talking and listen. */
    fun interrupt() {
        scope.launch {
            if (_state.value.phase == VoicePhase.SPEAKING || _state.value.phase == VoicePhase.THINKING) bargeIn(FloatArray(0))
        }
    }

    /** Stop button / sheet closed: end the conversation (the wake loop, if on, keeps running). */
    fun stop() {
        scope.launch {
            conversation = false
            cancelTurn()
            if (wakeMode) enterWake() else shutdownSession()
        }
    }

    fun clearError() = _state.update { it.copy(error = null) }

    /** 试听: speak a sample with the current voice settings (settings screen). Not during a conversation. */
    fun preview(ctx: Context, text: String = "你好，我是 Omega。有什么需要，直接说就好。", onDone: (String?) -> Unit = {}) {
        app = ctx.applicationContext
        scope.launch {
            settings = VoiceSettingsStore.current(app)
            val err: String? = when {
                mic != null -> "对话进行中，先结束再试听"
                !SherpaRuntime.ensureLoaded() -> SherpaRuntime.loadError
                ModelManager.missing(app, ModelCatalog.requiredFor(settings, false).filter { it.kind == ModelKind.TTS || it.kind == ModelKind.VOCODER }).isNotEmpty() -> "合成模型还没下载"
                else -> withContext(synthDispatcher) {
                    val t = loadTts() ?: return@withContext "合成模型加载失败"
                    runCatching {
                        val p = PcmPlayer(t.sampleRate, communication = false)
                        try { t.speak(text, settings.ttsSpeakerId, settings.ttsSpeed) { p.write(it) }; p.drain() } finally { p.release() }
                    }.exceptionOrNull()?.let { "试听失败：${it.message}" }
                }
            }
            onDone(err)
            if (mic == null) scheduleUnload()
        }
    }

    // ---------------------------------------------------------------- control-thread internals

    private fun preflight(includeWake: Boolean): Boolean {
        if (app.checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) {
            _state.update { it.copy(needsMicPermission = true) }
            return false
        }
        if (!SherpaRuntime.ensureLoaded()) { fail(SherpaRuntime.loadError ?: "离线语音组件不可用"); return false }
        val need = ModelCatalog.requiredFor(settings, includeWake)
        val missing = ModelManager.missing(app, need)
        if (missing.isNotEmpty()) {
            _state.update { it.copy(missing = missing, phase = if (wakeMode) it.phase else VoicePhase.IDLE) }
            return false
        }
        return true
    }

    private fun openAudio(): Boolean {
        unloadJob?.cancel(); unloadJob = null
        if (mic != null) return true
        routing = AudioRouting(app, settings.communicationAudio).also { it.begin() }
        frames.clear()
        val m = MicSource(
            communication = settings.communicationAudio,
            onFrame = { f, rms -> onMicFrame(f, rms) },
            onError = { msg -> scope.launch { fail(msg); shutdownSession() } },
        )
        if (!m.start()) { routing?.end(); routing = null; return false }
        mic = m
        kwsUsable = ModelManager.isInstalled(app, ModelCatalog.KWS_ZH_EN)
        _state.update { it.copy(echoCancel = m.echoCancelActive) }
        worker = Thread({ workerLoop() }, "omega-voice-worker").apply { start() }
        return true
    }

    private fun enterWake() {
        mode = Mode.WAKE
        _state.update { it.copy(phase = VoicePhase.WAKE, partial = "", wakeArmed = true, level = 0f) }
    }

    private fun enterListening(preroll: FloatArray) {
        pendingPreroll = preroll
        listenStartedAt = System.currentTimeMillis()
        mode = Mode.LISTEN
        _state.update { it.copy(phase = VoicePhase.LISTENING, partial = "", reply = "") }
    }

    private suspend fun onUtterance(text: String) {
        if (text.isBlank()) { afterTurn(); return }
        mode = Mode.MONITOR // keep watching the mic for barge-in while we think / talk
        _state.update { it.copy(phase = VoicePhase.THINKING, partial = "", reply = "", error = null, brainNotice = null, turns = (it.turns + VoiceTurn(true, text)).takeLast(40)) }
        val b = brain ?: brainFactory?.invoke(app)?.also { brain = it } ?: run { fail("语音没有接到对话管线"); return }
        turnJob = scope.launch { runTurn(b, text) }
    }

    /** One reply: stream text → sentences → synth (ahead) → play. */
    private suspend fun runTurn(b: VoiceBrain, text: String) {
        val sentences = Channel<String>(Channel.UNLIMITED)
        val audio = Channel<FloatArray>(2)
        val engineTts = withContext(synthDispatcher) { loadTts() } ?: return
        val p = PcmPlayer(engineTts.sampleRate, settings.communicationAudio)
        player = p
        val replyText = StringBuilder()
        val synth = scope.launch(synthDispatcher) {
            for (s in sentences) {
                val chunks = ArrayList<FloatArray>()
                val t0 = System.nanoTime()
                val ok = engineTts.speak(s, settings.ttsSpeakerId, settings.ttsSpeed) { c -> chunks += c.copyOf(); !p.isStopped }
                if (!ok) break
                val samples = chunks.sumOf { it.size }
                if (samples > engineTts.sampleRate / 2) {
                    val rtf = ((System.nanoTime() - t0) / 1e9 / (samples.toDouble() / engineTts.sampleRate)).toFloat()
                    _state.update { it.copy(ttsRtf = rtf) }
                }
                for (c in chunks) audio.send(c)
                audio.send(SENTENCE_GAP)
            }
            audio.close()
        }
        val play = scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            Process.setThreadPriority(Process.THREAD_PRIORITY_AUDIO)
            var first = true
            for (c in audio) {
                if (first) { first = false; scope.launch { if (_state.value.phase == VoicePhase.THINKING) startSpeakingUi() } }
                if (c !== SENTENCE_GAP && !p.write(c)) break
                if (c === SENTENCE_GAP) p.write(FloatArray(engineTts.sampleRate / 8)) // 125 ms pause between sentences
            }
            p.drain()
        }
        try {
            val chunker = SpeechChunker()
            b.reply(text).collect { delta ->
                replyText.append(delta)
                _state.update { it.copy(reply = replyText.toString()) }
                chunker.push(delta).forEach { sentences.send(it) }
            }
            chunker.flush().forEach { sentences.send(it) }
            _state.update { it.copy(brainLabel = b.label, brainNotice = b.notice) }
            sentences.close()
            synth.join(); play.join()
            if (replyText.isBlank()) _state.update { it.copy(error = "模型没有返回内容") }
            finishTurn(replyText.toString(), interrupted = false)
            afterTurn()
        } catch (c: kotlinx.coroutines.CancellationException) {
            sentences.close(); p.stopNow(); synth.cancel(); play.cancel()
            finishTurn(replyText.toString(), interrupted = true)
            throw c
        } catch (t: Throwable) {
            sentences.close(); p.stopNow(); synth.cancel(); play.cancel()
            finishTurn(replyText.toString(), interrupted = replyText.isNotEmpty())
            _state.update { it.copy(brainLabel = b.label, brainNotice = b.notice) }
            fail(t.message ?: "回复失败，再说一次即可重试")
            afterTurn(error = true)
        } finally {
            levelJob?.cancel(); levelJob = null
            p.release()
            if (player === p) player = null
        }
    }

    private fun startSpeakingUi() {
        _state.update { it.copy(phase = VoicePhase.SPEAKING) }
        levelJob?.cancel()
        levelJob = scope.launch {
            while (isActive) { player?.let { pl -> _state.update { it.copy(level = pl.level()) } }; delay(50) }
        }
    }

    private fun finishTurn(text: String, interrupted: Boolean) {
        if (text.isBlank()) return
        _state.update { it.copy(turns = (it.turns + VoiceTurn(false, text, interrupted)).takeLast(40), reply = "") }
    }

    private fun afterTurn(error: Boolean = false) {
        turnJob = null
        when {
            conversation && settings.continuousConversation && !error -> enterListening(FloatArray(0))
            wakeMode -> { conversation = false; enterWake() }
            else -> { conversation = false; shutdownSession(keepState = true) }
        }
    }

    private suspend fun cancelTurn() {
        player?.stopNow()
        val j = turnJob
        turnJob = null
        j?.cancelAndJoin()
        levelJob?.cancel(); levelJob = null
    }

    private suspend fun bargeIn(preroll: FloatArray) {
        cancelTurn()
        enterListening(preroll)
    }

    private fun fail(msg: String) {
        Log.w(TAG, msg)
        _state.update { it.copy(error = msg) }
    }

    private fun shutdownSession(keepState: Boolean = false) {
        mode = Mode.OFF
        mic?.stop(); mic = null
        worker?.interrupt(); worker = null
        routing?.end(); routing = null
        frames.clear()
        _state.update { it.copy(phase = VoicePhase.IDLE, partial = "", level = 0f, wakeArmed = false, loading = null) }
        if (!keepState) _state.update { it.copy(reply = "") }
        scheduleUnload()
    }

    /** Free the big models (ASR ≈ 250 MB, TTS ≈ 150 MB RSS, estimates) after 2 idle minutes. */
    private fun scheduleUnload() {
        unloadJob?.cancel()
        unloadJob = scope.launch {
            delay(120_000)
            if (mic != null) return@launch
            withContext(synthDispatcher) { tts?.release(); tts = null }
            asr?.release(); asr = null
            vadEndpoint?.release(); vadEndpoint = null
            vadBarge?.release(); vadBarge = null
            kws?.release(); kws = null
        }
    }

    // ---------------------------------------------------------------- audio / worker thread

    private fun onMicFrame(frame: FloatArray, rms: Float) {
        if (mode == Mode.OFF) return
        if (!frames.offer(frame)) { frames.poll(); frames.offer(frame) } // never block the mic thread
        if (mode == Mode.LISTEN || mode == Mode.WAKE) {
            val lvl = ((20f * log10(rms.coerceAtLeast(1e-5f)) + 55f) / 40f).coerceIn(0f, 1f)
            levelTick(lvl)
        }
    }

    private var lastLevelAt = 0L
    private fun levelTick(level: Float) {
        val now = System.nanoTime()
        if (now - lastLevelAt < 50_000_000L) return
        lastLevelAt = now
        _state.update { it.copy(level = level) }
    }

    // Worker-thread state.
    @Volatile private var pendingPreroll: FloatArray? = null
    @Volatile private var listenStartedAt = 0L
    private val recent = FrameRing(seconds = 0.6f)

    private fun workerLoop() {
        var speechOn = false
        var silentFrames = 0
        var lastMode = Mode.OFF
        try {
            while (!Thread.currentThread().isInterrupted) {
                val f = frames.poll(200, TimeUnit.MILLISECONDS)
                val m = mode
                if (m != lastMode) { onModeChange(lastMode, m); speechOn = false; lastMode = m }
                if (f == null) { if (m == Mode.LISTEN) checkListenTimeout(speechOn); continue }
                recent.push(f)
                when (m) {
                    Mode.OFF -> Unit
                    Mode.WAKE -> {
                        val k = ensureKws() ?: continue
                        if (k.accept(f) != null) {
                            playEarcon()
                            scope.launch { conversation = true; brain = brain ?: brainFactory?.invoke(app); brain?.reset(); enterListening(FloatArray(0)) }
                            mode = Mode.LISTEN; lastMode = Mode.LISTEN; onModeChange(Mode.WAKE, Mode.LISTEN)
                        }
                    }
                    Mode.LISTEN -> {
                        val vad = ensureEndpointVad() ?: continue
                        val a = ensureAsr() ?: continue
                        pendingPreroll?.let { pre -> pendingPreroll = null; if (pre.isNotEmpty()) { a.begin(pre); speechOn = true } }
                        val speaking = vad.accept(f)
                        if (speaking && !speechOn) { speechOn = true; silentFrames = 0; a.begin(recent.snapshot()) }
                        else if (speechOn) {
                            a.accept(f, idle = frames.isEmpty())?.let { p -> _state.update { it.copy(partial = p) } }
                        }
                        silentFrames = if (speaking) 0 else silentFrames + 1
                        // Safety net: after a barge-in the endpoint VAD may never have seen the onset,
                        // so it would never close a segment; 1.2 s of silence ends the turn anyway.
                        val forcedEnd = speechOn && silentFrames > 37
                        if ((vad.drainSegments().isNotEmpty() || forcedEnd) && speechOn) {
                            speechOn = false
                            val text = a.end()
                            mode = Mode.MONITOR; lastMode = Mode.MONITOR; onModeChange(Mode.LISTEN, Mode.MONITOR)
                            scope.launch { onUtterance(text) }
                        } else if (!speechOn) checkListenTimeout(false)
                    }
                    Mode.MONITOR -> {
                        // Barge-in: wake word always; VAD only when echo cancellation is plausible.
                        val k = if (settings.wakeEnabled && kwsUsable) ensureKws() else null
                        val byWake = k?.accept(f) != null
                        val byVoice = settings.bargeIn && settings.communicationAudio && (ensureBargeVad()?.accept(f) == true)
                        if ((byWake || byVoice) && (_state.value.phase == VoicePhase.SPEAKING || _state.value.phase == VoicePhase.THINKING)) {
                            mode = Mode.LISTEN; lastMode = Mode.LISTEN; onModeChange(Mode.MONITOR, Mode.LISTEN)
                            if (byVoice && !byWake) {
                                // The user is already talking: start the utterance here with the pre-roll,
                                // so the words that triggered the barge-in are recognised too.
                                ensureAsr()?.let { a -> a.begin(recent.snapshot()); speechOn = true; silentFrames = 0 }
                            }
                            scope.launch { bargeIn(FloatArray(0)) }
                        }
                    }
                }
            }
        } catch (_: InterruptedException) {
        } catch (t: Throwable) {
            Log.e(TAG, "worker crashed", t)
            scope.launch { fail("语音引擎出错：${t.message ?: t.javaClass.simpleName}"); conversation = false; shutdownSession() }
        }
    }

    private fun onModeChange(from: Mode, to: Mode) {
        if (to == Mode.LISTEN) vadEndpoint?.reset()
        if (to == Mode.MONITOR) vadBarge?.reset()
    }

    private fun checkListenTimeout(speechOn: Boolean) {
        if (speechOn || pendingPreroll != null) return
        if (System.currentTimeMillis() - listenStartedAt < 8_000) return
        listenStartedAt = Long.MAX_VALUE / 2
        scope.launch {
            if (mode != Mode.LISTEN) return@launch
            conversation = false
            if (wakeMode) enterWake() else shutdownSession(keepState = true)
        }
    }

    // Lazy model loading on the thread that uses them; the UI shows "loading" meanwhile.
    private fun <T> loading(label: String, block: () -> T): T? {
        _state.update { it.copy(loading = label) }
        return try { block() } catch (t: Throwable) {
            Log.e(TAG, "load $label failed", t)
            scope.launch { fail("$label 加载失败：${t.message ?: t.javaClass.simpleName}"); conversation = false; shutdownSession() }
            null
        } finally { _state.update { it.copy(loading = null) } }
    }

    private fun vadPath() = ModelManager.file(app, ModelCatalog.VAD_SILERO).absolutePath
    private fun ensureEndpointVad() = vadEndpoint ?: loading("语音检测") { SileroVad.endpointing(vadPath()) }?.also { vadEndpoint = it }
    private fun ensureBargeVad() = vadBarge ?: loading("语音检测") { SileroVad.bargeIn(vadPath()) }?.also { vadBarge = it }
    private fun ensureAsr(): OmegaAsr? = asr ?: run {
        val spec = ModelCatalog.byId(settings.asrModelId) ?: ModelCatalog.ASR_SENSEVOICE
        loading("识别模型") { OmegaAsr.create(spec, ModelManager.dir(app, spec)) }?.also { asr = it }
    }
    @Volatile private var kwsUsable = false
    private fun ensureKws(): WakeWordSpotter? = kws ?: run {
        if (!kwsUsable) return null
        val dir = ModelManager.dir(app, ModelCatalog.KWS_ZH_EN)
        val r = WakePhraseTokenizer(dir).tokenize(settings.wakePhrase, settings.wakeTokensOverride)
        val lines = r.lines.takeIf { it.isNotEmpty() } ?: run {
            kwsUsable = false // don't retry (and re-report) on every frame
            scope.launch { fail("唤醒词不可用：${r.problems.joinToString("；")}"); if (wakeMode && !conversation) { wakeMode = false; shutdownSession(keepState = true) } }
            return null
        }
        loading("唤醒词模型") { WakeWordSpotter(dir, lines, settings.wakeThreshold) }?.also { kws = it }
    }
    /** Called on the synth thread. */
    private fun loadTts(): OmegaTts? = tts ?: run {
        val spec = ModelCatalog.byId(settings.ttsModelId) ?: ModelCatalog.TTS_MELO_ZH_EN
        val voc = if (spec.requires.isNotEmpty()) ModelManager.file(app, ModelCatalog.VOCODER_VOCOS_22K) else null
        loading("合成模型") { OmegaTts.create(spec, ModelManager.dir(app, spec), voc) }?.also { tts = it }
    }

    /** Settings changed (wake phrase, models…): drop cached models so the next use reloads them. */
    fun invalidateModels() {
        scope.launch {
            settings = VoiceSettingsStore.current(if (::app.isInitialized) app else return@launch)
            kws?.release(); kws = null
            kwsUsable = ModelManager.isInstalled(app, ModelCatalog.KWS_ZH_EN)
            if (mic == null) {
                withContext(synthDispatcher) { tts?.release(); tts = null }
                asr?.release(); asr = null
            }
        }
    }

    /** Short two-tone cue after the wake word, so the user knows to speak. */
    private fun playEarcon() {
        val sr = 16_000
        val n = sr * 18 / 100
        val tone = FloatArray(n) { i ->
            val t = i.toFloat() / sr
            val f = if (i < n / 2) 660f else 990f
            val env = minOf(1f, i / 160f, (n - i) / 160f)
            0.25f * env * sin(2 * PI.toFloat() * f * t)
        }
        runCatching { PcmPlayer(sr, settings.communicationAudio).apply { write(tone); drain(1_000); release() } }
    }

    private val SENTENCE_GAP = FloatArray(0)
}

/** Last N seconds of 16 kHz frames processed by the worker (pre-roll for ASR). */
private class FrameRing(seconds: Float) {
    private val cap = (16_000 * seconds).toInt()
    private val buf = FloatArray(cap)
    private var pos = 0
    private var filled = 0
    fun push(f: FloatArray) {
        for (x in f) { buf[pos] = x; pos = (pos + 1) % cap }
        filled = (filled + f.size).coerceAtMost(cap)
    }
    fun snapshot(): FloatArray {
        val out = FloatArray(filled)
        var idx = (pos - filled + cap) % cap
        for (i in 0 until filled) { out[i] = buf[idx]; idx = (idx + 1) % cap }
        return out
    }
}
