package com.omegabot.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.compose.runtime.DisposableEffect
import com.omegabot.core.OmegaEdgeSidebar
import com.omegabot.ui.icons.Lx

/**
 * [omegabot 1.0.4] 侧边栏 settings: the edge sidebar switch with a real overlay-permission check
 * and a link to the system page, which side it sits on, and the tool-status capsule switch
 * (what it is and why it shows text like 「侧边栏缺少…」).
 */
@Composable
fun OmegaSidebarScreen(onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    LaunchedEffect(Unit) { OmegaEdgeSidebar.load(ctx) }
    var resumeTick by remember { mutableIntStateOf(0) }
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val obs = LifecycleEventObserver { _, e -> if (e == Lifecycle.Event.ON_RESUME) { resumeTick++; OmegaEdgeSidebar.apply(ctx) } }
        owner.lifecycle.addObserver(obs); onDispose { owner.lifecycle.removeObserver(obs) }
    }
    val on by OmegaEdgeSidebar.enabledFlow.collectAsState()
    val right by OmegaEdgeSidebar.rightSideFlow.collectAsState()
    val problem by OmegaEdgeSidebar.problem.collectAsState()
    val perm = remember(resumeTick) { OmegaEdgeSidebar.permissionOk(ctx) }
    val app = ctx.applicationContext as? com.openminis.app.MinisApp
    val capsuleFlow = remember { runCatching { app?.backgroundSettingsRepository?.backgroundOverlayEnabled }.getOrNull() }
    val capsule = capsuleFlow?.collectAsState()?.value ?: false

    HqPage("侧边栏", onBack) {
        item {
            Text("在屏幕边缘放一条细把手。在任何应用里点它或从边缘往里滑，就会拉出 Omega 的快捷操作：新会话、新计划、语音、多屏，以及正在执行的计划（可以直接停止）。",
                style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = Hq.Page + 4.dp, vertical = 6.dp))
        }
        item { HqSection("权限") }
        item {
            HqGroup {
                HqRow(
                    "显示在其他应用上层", if (perm) "已授予" else "未授予：侧边栏和工具状态胶囊都需要它",
                    icon = Lx.ShieldCheck, tint = if (perm) HqTint.Green else HqTint.Rust,
                    value = if (perm) null else "去开启", divider = false,
                ) { runCatching { ctx.startActivity(OmegaEdgeSidebar.permissionIntent(ctx)) } }
            }
        }
        item { HqSection("侧边栏") }
        item {
            HqGroup {
                HqRow("开启侧边栏", problem ?: if (on) "把手在屏幕${if (right) "右" else "左"}侧" else "关闭时不会在其他应用上显示任何东西",
                    icon = Lx.PanelBottom, tint = HqTint.Slate, toggle = on, onToggle = { v ->
                        if (v && !perm) runCatching { ctx.startActivity(OmegaEdgeSidebar.permissionIntent(ctx)) }
                        OmegaEdgeSidebar.setEnabled(ctx, v)
                    })
                Row(Modifier.fillMaxWidth().padding(horizontal = Hq.Gutter, vertical = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HqChip("左侧", !right) { OmegaEdgeSidebar.setRightSide(ctx, false) }
                    HqChip("右侧", right) { OmegaEdgeSidebar.setRightSide(ctx, true) }
                }
                HqDivider()
                HqRow("现在打开看看", if (perm) "直接拉出侧边栏面板" else "需要先授予上面的权限", icon = Lx.Sparkles, tint = HqTint.Amber, divider = false) {
                    if (perm) OmegaEdgeSidebar.openPanel(ctx) else runCatching { ctx.startActivity(OmegaEdgeSidebar.permissionIntent(ctx)) }
                }
            }
        }
        item { HqSection("工具状态胶囊") }
        item {
            HqGroup {
                HqRow("后台运行时显示工具状态", "Omega 在后台执行任务时，屏幕上的小胶囊显示它正在用的工具：第一行是模型给这一步起的标题（比如「侧边栏缺少…」就是一条编程任务的标题），第二行是进度。Omega 在前台时不显示。",
                    icon = Lx.Activity, tint = HqTint.Teal, toggle = capsule, divider = false,
                    onToggle = { v -> runCatching { app?.backgroundSettingsRepository?.setBackgroundOverlayEnabled(v) } })
            }
        }
    }
}
