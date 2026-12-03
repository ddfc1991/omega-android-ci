package com.omegabot.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
import com.omegabot.diag.CheckResult
import com.omegabot.diag.CheckStatus
import com.omegabot.diag.SelfCheck
import com.omegabot.diag.SelfChecks
import com.omegabot.ui.icons.Lx
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/** [omega 1.0.5] 一键自检 page: every [SelfChecks.all] item with its real result, fix buttons, 导出报告. */
@Composable
fun OmegaSelfCheckScreen(nav: NavController, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val st by SelfChecks.state.collectAsState()
    // One tap from 关于 is the whole action: a page opened with no result starts the run itself.
    LaunchedEffect(Unit) { if (!st.running && st.results.isEmpty()) SelfChecks.start(ctx) }
    val done = st.results.size
    val total = SelfChecks.all.size
    val fails = st.results.values.count { it.status == CheckStatus.FAIL }
    val unknowns = st.results.values.count { it.status == CheckStatus.UNKNOWN }
    val oks = st.results.values.count { it.status == CheckStatus.OK }

    HqPage("一键自检", onBack) {
        item {
            val line = when {
                st.running -> "正在检查（$done / $total）…"
                st.finishedAt > 0 -> "检查于 " + SimpleDateFormat("HH:mm:ss", Locale.CHINA).format(Date(st.finishedAt)) + " · 正常 $oks · 异常 $fails · 未知 $unknowns"
                else -> "尚未检查"
            }
            Column(Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 6.dp)) {
                HqStateLine(line, if (st.running) s.accent else if (fails > 0) s.bad else if (st.finishedAt > 0) s.ok else s.ink2, pulse = st.running)
                Spacer(Modifier.height(4.dp))
                Text("所有项目都在这台手机上实际检查，不做假设。异常项下方有修复入口。", style = HqType.Caption, color = s.ink2)
            }
        }
        item {
            Row(Modifier.padding(horizontal = Hq.Page, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                HqButton(if (st.finishedAt > 0) "重新检查" else "开始自检", icon = Lx.RotateCcw, enabled = !st.running) { SelfChecks.start(ctx) }
                HqButton("导出报告", kind = HqButtonKind.SECONDARY, icon = Lx.Share, enabled = !st.running && done > 0) {
                    val name = SelfChecks.export(ctx)
                    if (name != null) OmegaToast.show("已保存到「下载」：$name") else OmegaToast.show("导出失败", OmegaToastData.Tone.BAD)
                }
            }
        }
        item { HqSection("检查项") }
        item {
            HqGroup {
                SelfChecks.all.forEachIndexed { i, c -> SelfCheckRow(c, st.results[c.id], st.running, divider = i < SelfChecks.all.lastIndex) { a ->
                    when {
                        a.route != null -> runCatching { nav.navigate(a.route) }
                        a.launch != null -> runCatching { a.launch.invoke(ctx) }
                    }
                } }
            }
        }
    }
}

@Composable
private fun SelfCheckRow(c: SelfCheck, r: CheckResult?, running: Boolean, divider: Boolean, onAction: (com.omegabot.diag.CheckAction) -> Unit) {
    val s = LocalOmegaSkin.current
    val (label, color, icon) = when (r?.status) {
        CheckStatus.OK -> Triple("✅ 正常", s.ok, Lx.CircleCheck)
        CheckStatus.FAIL -> Triple("❌ 异常", s.bad, Lx.CircleX)
        CheckStatus.UNKNOWN -> Triple("⚠️ 未知", s.warn, Lx.HelpOutline)
        null -> Triple(if (running) "检查中…" else "未检查", s.ink2, Lx.LoaderCircle)
    }
    Column(Modifier.semantics { contentDescription = "自检项 ${c.title} $label" }) {
        Row(Modifier.fillMaxWidth().padding(horizontal = Hq.Gutter, vertical = 12.dp), verticalAlignment = Alignment.Top) {
            HqIconTile(c.icon, tintFor(r?.status, s.ink2, s))
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(c.title, style = HqType.Row.copy(fontWeight = FontWeight.SemiBold), color = s.ink, modifier = Modifier.weight(1f))
                    Text(label, style = HqType.Sub, color = color)
                }
                if (r != null) {
                    Spacer(Modifier.height(2.dp))
                    Text(r.summary, style = HqType.Sub, color = if (r.status == CheckStatus.FAIL) s.ink else s.ink2)
                    r.details.take(12).forEach { Text(it, style = HqType.Caption, color = s.ink2, modifier = Modifier.padding(top = 2.dp)) }
                    if (r.actions.isNotEmpty() && r.status != CheckStatus.OK) {
                        Spacer(Modifier.height(8.dp))
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            r.actions.forEachIndexed { i, a -> HqButton(a.label, kind = if (i == 0) HqButtonKind.PRIMARY else HqButtonKind.SECONDARY) { onAction(a) } }
                        }
                    }
                }
            }
            Spacer(Modifier.width(8.dp))
            Icon(icon, null, tint = color, modifier = Modifier.padding(top = 2.dp).size(18.dp))
        }
        if (divider) HqDivider(start = Hq.Gutter + 42.dp)
    }
}

private fun tintFor(st: CheckStatus?, idle: Color, s: OmegaSkin): Color = when (st) {
    CheckStatus.OK -> HqTint.Green
    CheckStatus.FAIL -> s.bad
    CheckStatus.UNKNOWN -> HqTint.Amber
    null -> HqTint.Slate
}
