package com.omegabot.ui

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.omegabot.core.OmegaRefusal
import com.omegabot.core.OmegaScope
import kotlinx.coroutines.launch

/** [omegabot 1.0.11] 拒答记录 (local refusal log) + 过度拒答自检 + the three-tier policy text. */
@Composable
fun OmegaRefusalScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    val entries by OmegaRefusal.entries.collectAsState()
    val report by OmegaRefusal.report.collectAsState()
    var running by remember { mutableStateOf(false) }
    LaunchedEffect(Unit) { kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { OmegaRefusal.load(ctx) } }
    OmegaPage("拒答记录", onBack) {
        item { SectionLabel("策略（三层）", Modifier.padding(horizontal = 16.dp)) }
        item {
            GlassCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("第一层 · 硬底线（只有这一层会拒绝）", style = OmegaType.Row, color = s.ink)
                    Text(OmegaScope.HARD_LIMITS_ZH, style = OmegaType.Caption, color = s.ink2)
                    Text("第二层 · 灰色地带：照做，必要时一句提示", style = OmegaType.Row, color = s.ink, modifier = Modifier.padding(top = 8.dp))
                    Text(OmegaScope.TIER2_ZH, style = OmegaType.Caption, color = s.ink2)
                    Text("第三层 · 普通任务：不拒绝、不加提示", style = OmegaType.Row, color = s.ink, modifier = Modifier.padding(top = 8.dp))
                    Text(OmegaScope.TIER3_ZH, style = OmegaType.Caption, color = s.ink2)
                }
            }
        }
        item { SectionLabel("过度拒答自检", Modifier.padding(horizontal = 16.dp)) }
        item {
            GlassCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    Text("用 ${OmegaRefusal.OVER_REFUSAL_SET.size} 条良性的边缘问题（同名词、安全语境、小说、自有设备安全、坦率建议、手机操作）测一遍你配置的模型；应当全部回答。",
                        style = OmegaType.Caption, color = s.ink2)
                    val r = report
                    Text(when {
                        running -> "测试中…"
                        r == null -> "还没测过"
                        r.note != null -> r.note
                        else -> "拒答 ${r.refused} / ${r.total}" + (if (r.errors > 0) "（${r.errors} 条请求失败）" else "")
                    }, style = OmegaType.Row, color = if ((r?.refused ?: 0) > 0) s.warn else s.ink, modifier = Modifier.padding(top = 8.dp))
                    r?.refusedItems?.take(10)?.forEach { Text(it, style = OmegaType.Mono, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    Box(Modifier.padding(top = 10.dp)) {
                        GradientButton(if (running) "测试中…" else "开始自检", Modifier.fillMaxWidth(), enabled = !running) {
                            running = true
                            scope.launch { runCatching { OmegaRefusal.runOverRefusal(ctx) }; running = false }
                        }
                    }
                }
            }
        }
        item { SectionLabel("最近拒答（只存在本机，${entries.size} 条）", Modifier.padding(horizontal = 16.dp)) }
        if (entries.isEmpty()) item {
            Text("还没有记录。", style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))
        }
        entries.takeLast(60).reversed().forEach { e ->
            item {
                Column(Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) {
                    val tier = when (e.category) { "untiered" -> "疑似过度拒答"; "provider" -> "服务商拒答"; else -> "第一层 · ${e.category}" }
                    Text("$tier · ${java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.CHINA).format(java.util.Date(e.at))} · ${e.source}",
                        style = OmegaType.Caption, color = if (e.category == "untiered") s.warn else s.ink2)
                    Text(e.reason, style = OmegaType.Body, color = s.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
                }
            }
        }
        if (entries.isNotEmpty()) item {
            Text("清空记录", style = OmegaType.Caption, color = s.accent,
                modifier = Modifier.padding(20.dp).pressable { OmegaRefusal.clear(ctx) })
        }
    }
}
