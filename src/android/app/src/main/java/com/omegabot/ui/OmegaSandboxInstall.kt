package com.omegabot.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.omegabot.core.SandboxDoctor
import com.openminis.app.sandbox.RootfsInstallState
import com.openminis.app.sandbox.RootfsManager

/** Chinese step text + 0..1 progress (null = indeterminate) for an install state. */
fun sandboxInstallStep(st: RootfsInstallState): Pair<String, Float?> = when (st) {
    is RootfsInstallState.Preparing -> "第 1 步 / 3 · 准备安装…" to null
    is RootfsInstallState.Downloading ->
        (if (st.progress >= 0f) "第 1 步 / 3 · 下载系统镜像 ${(st.progress * 100).toInt()}%（${st.source}）" else "第 1 步 / 3 · 下载系统镜像（${st.source}）…") to st.progress.takeIf { it >= 0f }
    is RootfsInstallState.Extracting -> "第 2 步 / 3 · 解压系统镜像 ${(st.progress * 100).toInt()}%" to st.progress
    is RootfsInstallState.Finalizing -> "第 3 步 / 3 · 配置沙箱…" to 1f
    is RootfsInstallState.Installed -> "沙箱已就绪" to 1f
    is RootfsInstallState.Failed -> st.error to null
    else -> "沙箱未安装" to null
}

/**
 * [omegabot 1.0.3] Install progress with 取消 / 重试. Used on the 沙箱 page and
 * in the app-wide banner shown while the first-run install is in progress.
 */
@Composable
fun SandboxInstallProgress(state: RootfsInstallState, modifier: Modifier = Modifier, onClose: (() -> Unit)? = null) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val busy by SandboxDoctor.busy.collectAsState()
    val (text, frac) = sandboxInstallStep(state)
    val running = state is RootfsInstallState.Preparing || state is RootfsInstallState.Downloading ||
        state is RootfsInstallState.Extracting || state is RootfsInstallState.Finalizing
    Column(modifier) {
        Text(if (state is RootfsInstallState.Failed) "沙箱安装失败" else "正在安装沙箱", style = OmegaType.Row, color = if (state is RootfsInstallState.Failed) s.bad else s.ink)
        Spacer(Modifier.height(4.dp))
        Text(text, style = OmegaType.Caption, color = if (state is RootfsInstallState.Failed) s.bad else s.ink2)
        if (running) {
            Spacer(Modifier.height(8.dp))
            val mod = Modifier.fillMaxWidth().height(5.dp).clip(RoundedCornerShape(3.dp))
            if (frac != null) LinearProgressIndicator(progress = { frac }, modifier = mod, color = s.accent, trackColor = s.glass)
            else LinearProgressIndicator(modifier = mod, color = s.accent, trackColor = s.glass)
        }
        Spacer(Modifier.height(10.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (running && state !is RootfsInstallState.Finalizing) {
                Text("取消", style = OmegaType.Row, color = s.bad,
                    modifier = Modifier.clip(RoundedCornerShape(OmegaRadius.Small)).background(s.bad.copy(alpha = 0.12f))
                        .pressable { RootfsManager.getInstance(ctx).cancelInstall() }.padding(horizontal = 16.dp, vertical = 7.dp))
            }
            if (state is RootfsInstallState.Failed && busy == null) {
                Text("重试", style = OmegaType.Row.copy(fontWeight = FontWeight.Bold), color = s.onAccent,
                    modifier = Modifier.clip(RoundedCornerShape(OmegaRadius.Small)).background(s.accent)
                        .pressable { SandboxDoctor.repair(ctx, reinstall = false) { OmegaToast.show(it.summary) } }.padding(horizontal = 16.dp, vertical = 7.dp))
            }
            if (onClose != null && !running) {
                Text("关闭", style = OmegaType.Row, color = s.ink2,
                    modifier = Modifier.clip(RoundedCornerShape(OmegaRadius.Small)).background(s.glass)
                        .pressable(onClick = onClose).padding(horizontal = 16.dp, vertical = 7.dp))
            }
        }
    }
}

/** App-wide floating card while the sandbox installs (or just failed). */
@Composable
fun OmegaSandboxInstallBanner() {
    val ctx = LocalContext.current
    val mgr = remember { RootfsManager.getInstance(ctx.applicationContext) }
    val state by mgr.installState.collectAsState()
    var dismissedFail by remember { mutableStateOf<RootfsInstallState?>(null) }
    val running = state is RootfsInstallState.Preparing || state is RootfsInstallState.Downloading ||
        state is RootfsInstallState.Extracting || state is RootfsInstallState.Finalizing
    val show = running || (state is RootfsInstallState.Failed && dismissedFail !== state)
    LaunchedEffect(running) { if (running) dismissedFail = null }
    val s = LocalOmegaSkin.current
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
        AnimatedVisibility(
            show,
            enter = slideInVertically(tween(240)) { it } + fadeIn(),
            exit = slideOutVertically(tween(200)) { it } + fadeOut(),
            modifier = Modifier.navigationBarsPadding().padding(bottom = 96.dp),
        ) {
            val shape = RoundedCornerShape(OmegaRadius.Card)
            SandboxInstallProgress(
                state,
                Modifier.padding(horizontal = 16.dp).fillMaxWidth().shadow(10.dp, shape).clip(shape)
                    .background(if (s.dark) s.surface2.copy(alpha = 0.98f) else Color.White)
                    .border(0.8.dp, s.glassEdge, shape).padding(16.dp).testTag("omega_sandbox_install"),
                onClose = { dismissedFail = state },
            )
        }
    }
}
