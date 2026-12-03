package com.omegabot.ui

import androidx.compose.foundation.background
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.omegabot.core.OmegaIssues
import com.omegabot.ui.icons.Lx

/**
 * [omega 1.0.5] 首页 notice for one active [OmegaIssues.Issue]: what broke, the concrete Chinese
 * reason, how many times, and its fix buttons (重试 / 关闭此提供商 / open a page). The ✕ only hides
 * the notice; the job stays paused until 重试 or a later success.
 */
@Composable
fun OmegaIssueCard(issue: OmegaIssues.Issue, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    Column(
        modifier.padding(horizontal = Hq.Gutter, vertical = 6.dp).fillMaxWidth().clip(Hq.CardShape)
            .background(s.bad.copy(alpha = if (s.dark) 0.14f else 0.08f)).padding(start = 16.dp, end = 10.dp, top = 14.dp, bottom = 12.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            Icon(Lx.TriangleAlert, null, tint = s.bad, modifier = Modifier.padding(top = 2.dp).size(18.dp))
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(issue.title, style = HqType.Row.copy(fontWeight = FontWeight.SemiBold), color = s.ink)
                Spacer(Modifier.height(4.dp))
                Text("原因：" + issue.reason, style = HqType.Sub, color = s.ink)
                Spacer(Modifier.height(2.dp))
                Text(
                    (relTime(issue.since).let { if (it == "现在") "刚刚出现" else "$it 开始出现" }) + (if (issue.count > 1) " · 已失败 ${issue.count} 次" else "") + " · 已暂停自动重试",
                    style = HqType.Caption, color = s.ink2,
                )
            }
            Icon(Lx.Close, "关闭提醒", tint = s.ink2, modifier = Modifier.size(30.dp).clip(Hq.CardShape).pressable { OmegaIssues.clear(ctx, issue.key) }.padding(6.dp))
        }
        if (issue.fixes.isNotEmpty()) {
            Spacer(Modifier.height(10.dp))
            Row(Modifier.padding(start = 28.dp).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                issue.fixes.take(3).forEachIndexed { i, f ->
                    HqButton(f.label, kind = if (i == 0) HqButtonKind.PRIMARY else HqButtonKind.SECONDARY) { OmegaIssues.act(ctx, issue.key, f.op) }
                }
            }
        }
    }
}
