package com.omegabot.ui

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.Apps
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.PhoneAndroid
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.navigation.NavController
import com.openminis.app.MinisApp
import com.openminis.app.mikova.vd.VdBackend
import com.openminis.app.mikova.vd.VdScreen
import com.openminis.app.offload.ShizukuManager
import com.openminis.app.ui.navigation.Routes
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One launchable app for the picker. */
data class LaunchableApp(val pkg: String, val label: String)

/** Installed apps with a launcher entry, sorted by label; our own package excluded. */
fun loadLaunchableApps(ctx: Context): List<LaunchableApp> {
    val pm = ctx.packageManager
    val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
    return runCatching { pm.queryIntentActivities(intent, 0) }.getOrDefault(emptyList())
        .mapNotNull { ri ->
            val pkg = ri.activityInfo?.packageName ?: return@mapNotNull null
            if (pkg == ctx.packageName) return@mapNotNull null
            LaunchableApp(pkg, runCatching { ri.loadLabel(pm).toString() }.getOrDefault(pkg))
        }
        .distinctBy { it.pkg }
        .sortedBy { it.label.lowercase() }
}

/** App icon, loaded off the main thread. */
@Composable
fun AppIcon(pkg: String, size: Int = 40) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val icon by produceState<ImageBitmap?>(null, pkg) {
        value = withContext(Dispatchers.IO) {
            runCatching { ctx.packageManager.getApplicationIcon(pkg).toBitmap(size * 3, size * 3).asImageBitmap() }.getOrNull()
        }
    }
    val bmp = icon
    if (bmp != null) Image(bmp, null, Modifier.size(size.dp).clip(RoundedCornerShape((size / 4).dp)))
    else Box(Modifier.size(size.dp).omegaShimmer(RoundedCornerShape((size / 4).dp)))
}

/**
 * [omegabot 1.0.1] 多屏 tab, native (no nested mibot page / second header).
 * Real backend: [com.openminis.app.mikova.vd.MikovaDisplayManager]. Trusted
 * virtual displays that can host third-party apps need the built-in helper
 * running as the shell user; with Shizuku granted Omega starts it in one tap
 * ([com.mibot.cap.phone.setup.BuiltinShellManager.launchHelperViaShizuku]).
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmegaDisplaysTab(nav: NavController) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val scope = rememberCoroutineScope()
    val app = ctx.applicationContext as? MinisApp
    if (app == null) {
        Column(Modifier.fillMaxSize()) { OmegaTabHeader("设备") }
        return
    }
    val manager = app.vdManager
    val controller = app.vdController
    val screens by manager.screens
    val maxScreens = remember { manager.maxScreens() }
    val shizuku by ShizukuManager.snapshot.collectAsState()
    var shellUp by remember { mutableStateOf(false) }
    var picker by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(Unit) {
        while (true) {
            shellUp = withContext(Dispatchers.IO) { runCatching { manager.shellAvailable() }.getOrDefault(false) }
            delay(1500)
        }
    }
    val helperState by OmegaHelperLauncher.state.collectAsState()
    val starting = helperState == OmegaHelperLauncher.State.Starting
    val startHelper: () -> Unit = {
        OmegaHelperLauncher.start(ctx) { r ->
            scope.launch {
                shellUp = withContext(Dispatchers.IO) { runCatching { manager.shellAvailable() }.getOrDefault(false) }
                if (r == OmegaHelperLauncher.State.Ok) { haptics.confirm(); OmegaToast.show("手机助手已启动，虚拟屏可以运行其他应用了", OmegaToastData.Tone.OK) }
                else { haptics.reject(); OmegaToast.show("没能启动手机助手：${(r as? OmegaHelperLauncher.State.Failed)?.reason.orEmpty()}", OmegaToastData.Tone.BAD) }
            }
        }
    }
    // Shizuku granted but helper not running yet: start it automatically once
    // (only from Idle, so a failure is shown instead of being retried in a loop).
    LaunchedEffect(shizuku.state) {
        if (shizuku.state == ShizukuManager.State.READY && !shellUp && helperState == OmegaHelperLauncher.State.Idle) { delay(600); if (!shellUp) startHelper() }
    }

    fun openApp(a: LaunchableApp) {
        scope.launch {
            val target = screens.firstOrNull { it.displayId == expanded } ?: screens.firstOrNull()
                ?: runCatching { manager.create(a.label) }.getOrElse { e ->
                    OmegaToast.show(e.message ?: "建屏失败", OmegaToastData.Tone.BAD); return@launch
                }
            manager.rename(target.displayId, a.label)
            expanded = target.displayId
            val code = controller.startApp(target.displayId, a.pkg)
            when (code) {
                0 -> { haptics.confirm(); OmegaToast.show("已在屏 ${target.ordinal} 打开 ${a.label}", OmegaToastData.Tone.OK) }
                1 -> OmegaToast.show("你正在主屏用 ${a.label}，没有抢过来", OmegaToastData.Tone.WARN)
                2 -> OmegaToast.show("${a.label} 没有可启动的入口", OmegaToastData.Tone.WARN)
                else -> OmegaToast.show("打开失败（代码 $code）", OmegaToastData.Tone.BAD)
            }
        }
    }

    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = 120.dp)) {
        item {
            OmegaTabHeader("设备") {
                if (shellUp) GlassCircleButton(Icons.Outlined.Add, "新建虚拟屏") {
                    runCatching { manager.create("屏 ${screens.size + 1}") }
                        .onSuccess { haptics.confirm(); expanded = it.displayId }
                        .onFailure { OmegaToast.show(it.message ?: "建屏失败", OmegaToastData.Tone.BAD) }
                }
            }
        }
        // [omegabot 1.0.4] Command box: type or say what Omega should do on the screens.
        item(key = "cmd") { DeviceCommandBox(onOpenVoiceTest = { nav.navigate(OmegaRoutes.VOICE_TEST) }) }
        // One clear state at the top.
        item {
            if (shellUp) {
                Row(Modifier.padding(horizontal = 24.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    LiveDot(s.ok, pulse = false, size = 7.dp)
                    Spacer(Modifier.width(8.dp))
                    Text("已就绪 · ${screens.size} / $maxScreens 块屏", style = OmegaType.Caption, color = s.ink2)
                }
            } else {
                val needGrant = shizuku.state != ShizukuManager.State.READY
                GlassCard(Modifier.padding(horizontal = 16.dp, vertical = 8.dp).fillMaxWidth()) {
                    Column(Modifier.padding(18.dp)) {
                        Text(
                            if (needGrant) "需要 Shizuku 授权才能在虚拟屏运行其他应用" else "Shizuku 已授权，还需启动手机助手",
                            style = OmegaType.Row, color = s.ink,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            when (shizuku.state) {
                                ShizukuManager.State.NOT_INSTALLED -> "先安装 Shizuku，并用无线调试启动它。"
                                ShizukuManager.State.NOT_RUNNING -> "打开 Shizuku，用无线调试启动服务后回到这里。"
                                ShizukuManager.State.NEED_PERMISSION -> "点授权，在弹窗里允许 Omega。"
                                ShizukuManager.State.READY -> "手机助手以系统 shell 身份运行，用来建可信虚拟屏。"
                            },
                            style = OmegaType.Caption, color = s.ink2,
                        )
                        Spacer(Modifier.height(14.dp))
                        if (starting) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(18.dp), color = s.accent, strokeWidth = 2.dp)
                                Spacer(Modifier.width(10.dp))
                                Text("正在启动手机助手…", style = OmegaType.Caption, color = s.ink2)
                            }
                        } else {
                            (helperState as? OmegaHelperLauncher.State.Failed)?.let {
                                Text("没能启动：${it.reason}", style = OmegaType.Caption, color = s.bad)
                                Spacer(Modifier.height(10.dp))
                            }
                            GradientButton(if (needGrant) "授权" else if (helperState is OmegaHelperLauncher.State.Failed) "重试" else "启动手机助手", Modifier.fillMaxWidth()) {
                                when (shizuku.state) {
                                    ShizukuManager.State.NEED_PERMISSION -> ShizukuManager.requestPermission()
                                    ShizukuManager.State.READY -> startHelper()
                                    else -> nav.navigate(Routes.SHIZUKU)
                                }
                            }
                        }
                    }
                }
            }
        }
        if (shellUp) {
            item {
                Box(Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
                    GradientButton("在虚拟屏打开应用", Modifier.fillMaxWidth(), Icons.Outlined.Apps) { picker = true }
                }
            }
        }
        if (screens.isNotEmpty()) item { SectionLabel("虚拟屏", Modifier.padding(horizontal = 20.dp)) }
        items(screens, key = { it.displayId }) { sc ->
            ScreenCard(
                sc,
                expanded = expanded == sc.displayId,
                onToggle = { expanded = if (expanded == sc.displayId) null else sc.displayId },
                onTap = { x, y -> scope.launch { controller.tap(sc.displayId, x, y) } },
                onBack = { controller.key(sc.displayId, android.view.KeyEvent.KEYCODE_BACK) },
                onClose = {
                    manager.close(sc.displayId)
                    if (expanded == sc.displayId) expanded = null
                    OmegaToast.show("已关闭「${sc.taskName}」")
                },
            )
        }
        if (screens.isEmpty() && shellUp) {
            item {
                // [omegabot 1.0.7] Illustrated empty state + CTA.
                OmegaIllustratedEmpty(
                    title = "还没有虚拟屏",
                    body = "在虚拟屏里打开的应用在后台运行，不占你的主屏。最多 $maxScreens 块。",
                    cta = "选一个应用打开",
                    onCta = { picker = true },
                    badge = OmegaIcons.smartphone,
                    faceShape = OmegaBlobShape.SQUIRCLE,
                    faceColor = androidx.compose.ui.graphics.Color(0xFF2FB67C),
                )
            }
        }
    }

    if (picker) {
        val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
        val apps by produceState<List<LaunchableApp>?>(null) { value = withContext(Dispatchers.IO) { loadLaunchableApps(ctx) } }
        ModalBottomSheet(onDismissRequest = { picker = false }, sheetState = sheet, containerColor = if (s.dark) s.surface else Color.White) {
            Text("选择应用", style = OmegaType.Title, color = s.ink, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
            val list = apps
            LazyColumn(Modifier.fillMaxWidth().height(520.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
                if (list == null) items(8) { SkeletonRow() }
                else items(list, key = { it.pkg }) { a ->
                    Row(
                        Modifier.fillMaxWidth().pressable { picker = false; openApp(a) }.padding(horizontal = 24.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        AppIcon(a.pkg)
                        Spacer(Modifier.width(14.dp))
                        Text(a.label, style = OmegaType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
            }
        }
    }
}

@Composable
private fun ScreenCard(
    sc: VdScreen,
    expanded: Boolean,
    onToggle: () -> Unit,
    onTap: (Float, Float) -> Unit,
    onBack: () -> Unit,
    onClose: () -> Unit,
) {
    val s = LocalOmegaSkin.current
    val frame by sc.frames.collectAsState()
    GlassCard(Modifier.padding(horizontal = 16.dp, vertical = 5.dp).fillMaxWidth().animateContentSize(), onClick = onToggle) {
        Column(Modifier.padding(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Preview(frame, Modifier.width(54.dp).aspectRatio(sc.width.toFloat() / sc.height.toFloat()))
                Spacer(Modifier.width(14.dp))
                Column(Modifier.weight(1f)) {
                    Text(sc.taskName, style = OmegaType.Row, color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(if (sc.backend == VdBackend.SHELL) "屏 ${sc.ordinal} · 可运行任何应用" else "屏 ${sc.ordinal} · 仅本应用内容", style = OmegaType.Caption, color = s.ink2)
                }
                Box(Modifier.size(36.dp).clip(CircleShape).background(s.glass).pressable(onClick = onClose), contentAlignment = Alignment.Center) {
                    Icon(Icons.Outlined.Close, "关闭这块屏", tint = s.ink2, modifier = Modifier.size(18.dp))
                }
            }
            if (expanded) {
                Spacer(Modifier.height(12.dp))
                // Large live preview; a tap is injected at the same spot on the virtual display.
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    Preview(
                        frame,
                        Modifier.height(380.dp).aspectRatio(sc.width.toFloat() / sc.height.toFloat())
                            .pointerInput(sc.displayId) {
                                detectTapGestures { o ->
                                    onTap(o.x / size.width * sc.width, o.y / size.height * sc.height)
                                }
                            },
                    )
                }
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        Modifier.clip(RoundedCornerShape(com.omegabot.ui.OmegaRadius.Small)).background(s.glass).pressable(onClick = onBack).padding(horizontal = 14.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, null, tint = s.ink, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("返回键", style = OmegaType.Caption.copy(fontWeight = FontWeight.Bold), color = s.ink)
                    }
                    Text("点画面即在虚拟屏上点击", style = OmegaType.Caption, color = s.ink2, modifier = Modifier.align(Alignment.CenterVertically))
                }
            }
        }
    }
}

@Composable
private fun Preview(frame: Bitmap?, modifier: Modifier) {
    val s = LocalOmegaSkin.current
    Box(modifier.clip(RoundedCornerShape(10.dp)).background(if (s.dark) Color(0xFF0C0C0E) else s.surface2), contentAlignment = Alignment.Center) {
        if (frame != null && !frame.isRecycled) {
            Image(frame.asImageBitmap(), "虚拟屏画面", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
        } else {
            Icon(Icons.Outlined.PhoneAndroid, null, tint = s.ink2, modifier = Modifier.size(20.dp))
        }
    }
}


/** [omegabot 1.0.4] 设备 command box: text + mic (voice input chain) → a new 对话 prefilled. */
@Composable
private fun DeviceCommandBox(onOpenVoiceTest: () -> Unit) {
    val s = LocalOmegaSkin.current
    var text by remember { mutableStateOf("") }
    val mic = rememberOmegaMic { t -> text = if (text.isBlank()) t else "$text $t" }
    val send = {
        val t = text.trim()
        if (t.isNotEmpty()) {
            OmegaHomeChat.newChat(prefillText = t)
            OmegaShellState.request(OmegaTabs.CHAT)
            OmegaToast.show("已放进对话框，确认后发送", OmegaToastData.Tone.OK)
            text = ""
        }
    }
    OmegaCard(Modifier.padding(horizontal = 16.dp, vertical = 6.dp).fillMaxWidth().testTag("omega_device_command")) {
        Row(Modifier.fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 8.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            androidx.compose.foundation.text.BasicTextField(
                value = text, onValueChange = { text = it }, maxLines = 4,
                textStyle = OmegaType.Body.copy(color = s.ink), cursorBrush = androidx.compose.ui.graphics.SolidColor(s.accent),
                modifier = Modifier.weight(1f).padding(vertical = 8.dp),
                decorationBox = { inner ->
                    Box { if (text.isEmpty()) Text("让 Omega 在虚拟屏上做点什么…", style = OmegaType.Body, color = s.ink2.copy(alpha = 0.75f)); inner() }
                },
            )
            Spacer(Modifier.width(6.dp))
            OmegaMicButton(mic)
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier.size(40.dp).clip(CircleShape).background(if (text.isBlank()) s.glass else s.accent).pressable(enabled = text.isNotBlank(), onClick = send),
                contentAlignment = Alignment.Center,
            ) { OmegaGlyph(OmegaIcons.arrowUp, "发送", tint = if (text.isBlank()) s.ink2 else s.onAccent, size = 20.dp) }
        }
        if (mic.state !is OmegaVoice.State.Idle) {
            OmegaMicStatus(mic, Modifier.padding(start = 16.dp, end = 16.dp, bottom = 10.dp), onOpenTest = onOpenVoiceTest)
        }
    }
}
