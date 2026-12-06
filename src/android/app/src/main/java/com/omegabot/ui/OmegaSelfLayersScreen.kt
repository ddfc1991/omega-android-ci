package com.omegabot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.omegabot.core.OmegaSelf

/**
 * [omegabot 1.0.11] 我的 › 自定义提示层: edit the user-owned positive_prompt.md / negative_prompt.md
 * (re-read every session; may override persona, tone, tool guidance and plugin sections), with one-tap undo
 * (last [OmegaSelf.KEEP] versions). The Tier-1 check is compiled in after the layers and is not shown as editable.
 */
@Composable
fun OmegaSelfLayersScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val changes by OmegaSelf.changes.collectAsState()
    var layer by remember { mutableStateOf("positive") }
    var text by remember { mutableStateOf("") }
    var saved by remember { mutableStateOf("") }
    var versions by remember { mutableIntStateOf(0) }
    var status by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(layer, changes) {
        val t = OmegaSelf.read(ctx, layer)
        saved = t; text = t; versions = OmegaSelf.versions(ctx, layer).size
    }
    OmegaPage("自定义提示层", onBack) {
        item {
            Text(
                "这两层由你拥有，每次对话都会重新读取，可以覆盖人格、语气、工具指引和插件说明（负向层在最后，优先级最高）。" +
                    "Agent 也能通过 omega_self_write 修改它们，每次修改都会保留旧版本，可在这里一键撤销。第一层硬底线检查编译在应用里，始终排在这两层之后，不可修改。",
                style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp),
            )
        }
        item {
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                listOf("positive" to "正向提示", "negative" to "负向提示").forEach { (id, label) ->
                    val on = id == layer
                    Text(label, style = OmegaType.Row, color = if (on) s.onAccent else s.ink,
                        modifier = Modifier.clip(RoundedCornerShape(16.dp)).background(if (on) s.accent else s.glass)
                            .pressable { layer = id; status = null }.padding(horizontal = 14.dp, vertical = 8.dp).testTag("omega_layer_$id"))
                }
            }
        }
        item {
            GlassCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text(if (layer == "positive") "positive_prompt.md · 希望 Omega 怎么做" else "negative_prompt.md · 希望 Omega 避免什么",
                        style = OmegaType.Caption, color = s.ink2)
                    Box(Modifier.padding(top = 8.dp).fillMaxWidth().heightIn(min = 180.dp).clip(RoundedCornerShape(12.dp)).background(s.surface2).padding(10.dp)) {
                        BasicTextField(
                            value = text, onValueChange = { if (it.length <= OmegaSelf.MAX_CHARS) text = it },
                            textStyle = OmegaType.Mono.copy(fontSize = 14.sp, color = s.ink), cursorBrush = SolidColor(s.accent),
                            modifier = Modifier.fillMaxWidth().testTag("omega_layer_editor"),
                            decorationBox = { inner -> Box { if (text.isEmpty()) Text("（空）每行一条，例如：回答尽量简短。", style = OmegaType.Mono.copy(fontSize = 14.sp), color = s.ink2); inner() } },
                        )
                    }
                    Text("${text.length} / ${OmegaSelf.MAX_CHARS} 字 · 已保存 $versions 个旧版本", style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(top = 6.dp))
                    status?.let { Text(it, style = OmegaType.Mono, color = s.ink2, maxLines = 12, modifier = Modifier.padding(top = 6.dp)) }
                    Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        GradientButton("保存", Modifier.weight(1f), enabled = text != saved) {
                            val r = OmegaSelf.write(ctx, layer, text, source = "user")
                            status = if (r.ok) "已保存\n" + r.diff.lines().drop(2).take(10).joinToString("\n") else r.message
                        }
                        Box(Modifier.weight(1f).clip(RoundedCornerShape(24.dp)).background(s.glass)
                            .pressable(enabled = versions > 0) {
                                val r = OmegaSelf.undo(ctx, layer)
                                status = if (r.ok) "已撤销到上一个版本" else "没有可撤销的版本"
                            }.padding(vertical = 14.dp).testTag("omega_layer_undo"),
                            contentAlignment = androidx.compose.ui.Alignment.Center) {
                            Text("撤销上一次", style = OmegaType.Row, color = if (versions > 0) s.ink else s.ink2)
                        }
                    }
                }
            }
        }
    }
}
