package com.omegabot.voice.ui

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.omegabot.ui.GradientButton
import com.omegabot.ui.LocalOmegaSkin
import com.omegabot.ui.OmegaType
import com.omegabot.ui.SectionLabel
import com.omegabot.ui.pressable
import com.omegabot.voice.ModelCatalog
import com.omegabot.voice.ModelKind
import com.omegabot.voice.ModelManager
import com.omegabot.voice.ModelSpec
import com.omegabot.voice.OmegaVoiceEngine
import com.omegabot.voice.SherpaRuntime
import com.omegabot.voice.VoiceSettings
import com.omegabot.voice.VoiceSettingsStore
import com.omegabot.voice.WakePhraseTokenizer
import com.omegabot.voice.WakeWordService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * 更多 › 语音: models (download / progress / delete), voice, wake word
 * (always-on switch), barge-in and echo cancellation. Simplified Chinese only.
 */
@Composable
fun OmegaVoiceSettingsScreen(onBack: () -> Unit, onOpenVoice: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    LaunchedEffect(Unit) { VoiceSettingsStore.init(ctx); ModelManager.refresh(ctx) }
    val settings by VoiceSettingsStore.settings.collectAsState()
    val states by ModelManager.states.collectAsState()
    val engine by OmegaVoiceEngine.state.collectAsState()
    var previewMsg by remember { mutableStateOf<String?>(null) }
    var previewing by remember { mutableStateOf(false) }
    val nativeOk = remember { SherpaRuntime.ensureLoaded() }

    fun update(change: (VoiceSettings) -> VoiceSettings) {
        VoiceSettingsStore.update(ctx, change)
        OmegaVoiceEngine.invalidateModels()
    }

    val required = ModelCatalog.requiredFor(settings)
    val missing = required.filter { states[it.id] != ModelManager.State.Installed && !ModelManager.isInstalled(ctx, it) }

    com.omegabot.ui.HqPage("语音", onBack) {
        if (!nativeOk) item {
            Note(SherpaRuntime.loadError ?: "离线语音组件不可用", s.bad)
        }

        // ── Ready / download all ──
        item {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 8.dp)) {
                if (missing.isEmpty()) {
                    Text("离线语音已就绪", style = OmegaType.Row, color = s.ink)
                    Text("识别、朗读、唤醒都在本机完成，只有识别出的文字会发给模型。", style = OmegaType.Caption, color = s.ink2)
                    Spacer(Modifier.height(14.dp))
                    com.omegabot.ui.HqButton("开始语音对话", Modifier.fillMaxWidth(), icon = com.omegabot.ui.icons.Lx.Mic, onClick = onOpenVoice)
                } else {
                    val mb = ModelManager.bytesToDownload(ctx, missing) / 1_048_576
                    Text("还需下载 $mb MB", style = OmegaType.Row, color = s.ink)
                    Text("模型不打包进安装包，按需下载；断网后可继续下载。", style = OmegaType.Caption, color = s.ink2)
                    Spacer(Modifier.height(14.dp))
                    com.omegabot.ui.HqButton("下载所需模型（$mb MB）", Modifier.fillMaxWidth()) { ModelManager.enqueue(ctx, missing) }
                }
            }
        }

        // ── Recognition ──
        item { com.omegabot.ui.HqSection("识别") }
        item {
            Group {
                listOf(ModelCatalog.ASR_SENSEVOICE, ModelCatalog.ASR_STREAMING_CTC).forEach { spec ->
                    ChoiceModelRow(spec, selected = settings.asrModelId == spec.id, state = states[spec.id] ?: ModelManager.state(ctx, spec)) {
                        update { it.copy(asrModelId = spec.id) }
                    }
                }
            }
        }

        // ── Voice ──
        item { com.omegabot.ui.HqSection("声音") }
        item {
            Group {
                listOf(ModelCatalog.TTS_MELO_ZH_EN, ModelCatalog.TTS_MATCHA_BAKER, ModelCatalog.TTS_KOKORO).forEach { spec ->
                    ChoiceModelRow(spec, selected = settings.ttsModelId == spec.id, state = states[spec.id] ?: ModelManager.state(ctx, spec)) {
                        update { it.copy(ttsModelId = spec.id) }
                    }
                }
                if (settings.ttsModelId == ModelCatalog.TTS_MATCHA_BAKER.id) {
                    Note("Matcha 的训练数据（标贝）只允许非商业用途；个人使用没问题，商用请换 MeloTTS。", s.warn)
                    val voc = ModelCatalog.VOCODER_VOCOS_22K
                    RowPad { ModelProgressRow(voc, states[voc.id] ?: ModelManager.state(ctx, voc)) { ModelAction(voc, states[voc.id] ?: ModelManager.state(ctx, voc)) } }
                }
                val rtf = engine.ttsRtf
                if (rtf != null && rtf > 0.6f && settings.ttsModelId == ModelCatalog.TTS_KOKORO.id) {
                    Note("这台手机上 Kokoro 合成偏慢（实时率 ${"%.2f".format(rtf)}），回答会有停顿；建议换 MeloTTS 或 Matcha。", s.warn)
                }
                if (settings.ttsModelId == ModelCatalog.TTS_KOKORO.id) {
                    val range = ModelCatalog.KOKORO_FEMALE_ZH
                    val idx = (settings.ttsSpeakerId - range.first).coerceIn(0, range.last - range.first)
                    RowPad {
                        Text("音色：女声 ${idx + 1} / ${range.last - range.first + 1}", style = OmegaType.Row, color = s.ink)
                        Slider(
                            value = idx.toFloat(),
                            onValueChange = { v -> update { it.copy(ttsSpeakerId = range.first + v.toInt()) } },
                            valueRange = 0f..(range.last - range.first).toFloat(),
                            steps = range.last - range.first - 1,
                            colors = sliderColors(),
                        )
                    }
                }
                RowPad {
                    Text("语速 ${"%.1f".format(settings.ttsSpeed)}×", style = OmegaType.Row, color = s.ink)
                    Slider(
                        value = settings.ttsSpeed,
                        onValueChange = { v -> update { it.copy(ttsSpeed = (v * 10).toInt() / 10f) } },
                        valueRange = 0.7f..1.5f,
                        colors = sliderColors(),
                    )
                }
                RowPad {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(if (previewing) "正在试听…" else "试听", style = OmegaType.Row, color = if (previewing) s.ink2 else s.accent,
                            modifier = Modifier.pressable(enabled = !previewing) {
                                previewing = true; previewMsg = null
                                OmegaVoiceEngine.preview(ctx) { err -> previewMsg = err; previewing = false }
                            }.padding(vertical = 4.dp))
                        previewMsg?.let { Spacer(Modifier.width(12.dp)); Text(it, style = OmegaType.Caption, color = s.bad) }
                    }
                }
            }
        }

        // ── Wake word ──
        item { com.omegabot.ui.HqSection("唤醒词") }
        item {
            Group {
                val kws = ModelCatalog.KWS_ZH_EN
                val kwsState = states[kws.id] ?: ModelManager.state(ctx, kws)
                SwitchRow(
                    title = "常驻唤醒",
                    sub = if (settings.wakeEnabled) "已开启：通知栏常驻，会多耗一些电" else "说唤醒词直接开始对话；关闭后只能手动打开",
                    checked = settings.wakeEnabled,
                ) { on ->
                    if (on && kwsState != ModelManager.State.Installed) {
                        ModelManager.enqueue(ctx, listOf(kws))
                    }
                    update { it.copy(wakeEnabled = on) }
                    if (on) WakeWordService.start(ctx) else WakeWordService.stop(ctx)
                }
                WakeWordService.lastStartError?.let { if (settings.wakeEnabled) Note(it, s.warn) }
                RowPad { ModelProgressRow(kws, kwsState) { ModelAction(kws, kwsState) } }
                RowPad {
                    Text("唤醒词", style = OmegaType.Caption, color = s.ink2)
                    Spacer(Modifier.height(4.dp))
                    var phrase by remember(settings.wakePhrase) { mutableStateOf(settings.wakePhrase) }
                    InputField(phrase, { phrase = it }) { update { s2 -> s2.copy(wakePhrase = phrase.trim().ifEmpty { VoiceSettings.DEFAULT_WAKE_PHRASE }) } }
                    WakeCheck(phrase, settings.wakeTokensOverride, kwsState == ModelManager.State.Installed)
                }
                RowPad {
                    Text("灵敏度", style = OmegaType.Row, color = s.ink)
                    // Lower threshold = more sensitive. Slider shows sensitivity left→right.
                    Slider(
                        value = 0.5f - settings.wakeThreshold,
                        onValueChange = { v -> update { it.copy(wakeThreshold = (0.5f - v).coerceIn(0.1f, 0.4f)) } },
                        valueRange = 0.1f..0.4f,
                        colors = sliderColors(),
                    )
                    Text("越灵敏越容易误唤醒", style = OmegaType.Caption, color = s.ink2)
                }
                if (!Settings.canDrawOverlays(ctx)) {
                    RowPad {
                        Text("唤醒后直接弹出语音页 ›", style = OmegaType.Row, color = s.accent, modifier = Modifier.pressable {
                            ctx.startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:${ctx.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                        })
                        Text("需要「显示在其他应用上层」权限；不开也能对话，结果显示在通知里。", style = OmegaType.Caption, color = s.ink2)
                    }
                }
            }
        }

        // ── Conversation ──
        item { com.omegabot.ui.HqSection("对话") }
        item {
            Group {
                SwitchRow("说话打断", "Omega 说话时你开口，它会停下来听", settings.bargeIn) { on -> update { it.copy(bargeIn = on) } }
                SwitchRow(
                    "通话模式（回声消除）",
                    if (engine.echoCancel) "本机支持硬件回声消除" else "用通话声道播放，系统才能消掉 Omega 自己的声音；关闭后说话打断只认唤醒词",
                    settings.communicationAudio,
                ) { on -> update { it.copy(communicationAudio = on) } }
                SwitchRow("连续对话", "回答完继续听，不用再唤醒", settings.continuousConversation) { on -> update { it.copy(continuousConversation = on) } }
            }
        }

        // ── Advanced: download source + licences ──
        item { com.omegabot.ui.HqAdvanced {
            com.omegabot.ui.HqSection("下载")
            Group {
                RowPad {
                    Text("下载加速前缀（可选）", style = OmegaType.Caption, color = s.ink2)
                    Spacer(Modifier.height(4.dp))
                    var mirror by remember(settings.mirrorPrefix) { mutableStateOf(settings.mirrorPrefix) }
                    InputField(mirror, { mirror = it }, placeholder = "留空则直连 GitHub") { update { s2 -> s2.copy(mirrorPrefix = mirror.trim()) } }
                    Text("文件下载后都会校验 SHA-256，镜像改不了内容。", style = OmegaType.Caption, color = s.ink2)
                }
                val used = remember(states) { ModelManager.installedBytes(ctx) / 1_048_576 }
                RowPad { Text("已占用 $used MB", style = OmegaType.Caption, color = s.ink2) }
            }
            com.omegabot.ui.HqSection("模型许可与署名")
            Group {
                ModelCatalog.all.forEach { spec ->
                    RowPad {
                        Text(spec.title, style = OmegaType.Row, color = s.ink)
                        Text(spec.license, style = OmegaType.Caption, color = s.ink2)
                    }
                }
                RowPad { Text("推理引擎 sherpa-onnx v2.0.3（Apache-2.0）。语音识别使用阿里巴巴达摩院 FunAudioLLM 的 SenseVoice Small 模型（FunASR Model License 1.1）。", style = OmegaType.Caption, color = s.ink2) }
            }
        } }
    }
}

@Composable
private fun WakeCheck(phrase: String, override: String, modelReady: Boolean) {
    val s = LocalOmegaSkin.current
    val ctx = LocalContext.current
    if (!modelReady) { Text("下载唤醒词模型后可检查这个唤醒词", style = OmegaType.Caption, color = s.ink2); return }
    var result by remember { mutableStateOf<WakePhraseTokenizer.Result?>(null) }
    LaunchedEffect(phrase, override) {
        result = withContext(Dispatchers.IO) {
            runCatching { WakePhraseTokenizer(ModelManager.dir(ctx, ModelCatalog.KWS_ZH_EN)).tokenize(phrase, override) }.getOrNull()
        }
    }
    val r = result ?: return
    r.lines.forEach { Text("音素：${it.substringBefore(" @")}", style = OmegaType.Mono, color = s.ink2) }
    if (phrase.trim() == VoiceSettings.DEFAULT_WAKE_PHRASE) Text("说「你好 Omega」或「你好欧米茄」都可以", style = OmegaType.Caption, color = s.ink2)
    r.problems.forEach { Text(it, style = OmegaType.Caption, color = if (r.lines.isEmpty()) s.bad else s.warn) }
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q && phrase.trim() != VoiceSettings.DEFAULT_WAKE_PHRASE) {
        Text("这台设备低于 Android 10，自定义中文唤醒词需要手动填写音素。", style = OmegaType.Caption, color = s.warn)
    }
}

@Composable
private fun ChoiceModelRow(spec: ModelSpec, selected: Boolean, state: ModelManager.State, onSelect: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().pressable(onClick = onSelect).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.weight(1f)) { ModelProgressRow(spec, state) }
        if (selected) { Spacer(Modifier.width(8.dp)); androidx.compose.material3.Icon(com.omegabot.ui.icons.Lx.Check, "已选", tint = s.accent2, modifier = Modifier.size(20.dp)) }
        Spacer(Modifier.width(10.dp))
        ModelAction(spec, state)
    }
}

@Composable
private fun ModelAction(spec: ModelSpec, state: ModelManager.State) {
    val s = LocalOmegaSkin.current
    val ctx = LocalContext.current
    val (label, color, action) = when (state) {
        ModelManager.State.Installed -> Triple("删除", s.ink2, { ModelManager.delete(ctx, spec); OmegaVoiceEngine.invalidateModels() })
        is ModelManager.State.Failed -> Triple("重试", s.accent, { ModelManager.enqueue(ctx, listOf(spec)) })
        ModelManager.State.NotInstalled -> Triple("下载", s.accent, { ModelManager.enqueue(ctx, listOf(spec)) })
        ModelManager.State.Queued, is ModelManager.State.Downloading -> Triple("取消", s.ink2, { ModelManager.cancel(spec.id) })
        else -> Triple("", s.ink2, {})
    }
    if (label.isNotEmpty()) Text(label, style = OmegaType.Caption, color = color, modifier = Modifier.pressable(onClick = action).padding(6.dp))
}

@Composable
private fun SwitchRow(title: String, sub: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    com.omegabot.ui.HqRow(title, sub, toggle = checked, onToggle = onChange, divider = false)
}

@Composable
private fun InputField(value: String, onChange: (String) -> Unit, placeholder: String = "", onCommit: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(s.surface2).padding(horizontal = 12.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicTextField(
            value, onChange, singleLine = true,
            textStyle = OmegaType.Body.copy(color = s.ink), cursorBrush = SolidColor(s.accent),
            modifier = Modifier.weight(1f),
            decorationBox = { inner -> if (value.isEmpty() && placeholder.isNotEmpty()) Text(placeholder, style = OmegaType.Body, color = s.ink2); inner() },
        )
        Text("保存", style = OmegaType.Caption, color = s.accent, modifier = Modifier.pressable(onClick = onCommit).padding(start = 10.dp))
    }
}

@Composable
private fun Group(content: @Composable ColumnScope.() -> Unit) = com.omegabot.ui.HqGroup(content = content)

@Composable
private fun RowPad(content: @Composable ColumnScope.() -> Unit) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp), content = content)
}

@Composable
private fun Note(text: String, color: Color) {
    Text(text, style = OmegaType.Caption, color = color, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
}

@Composable
private fun sliderColors() = LocalOmegaSkin.current.let { s ->
    SliderDefaults.colors(thumbColor = s.accent, activeTrackColor = s.accent, inactiveTrackColor = s.edge, activeTickColor = Color.Transparent, inactiveTickColor = Color.Transparent)
}
