package com.omegabot.ui

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.omegabot.core.OmegaHandoff
import com.omegabot.ui.icons.Lx
import com.openminis.app.MinisApp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Whether the full handoff sheet is open (the chat banner and notification open it). */
object OmegaHandoffUi { val open = kotlinx.coroutines.flow.MutableStateFlow(false) }

/**
 * [omegabot 1.0.3] App-root host for the human-handoff flow. Opens automatically
 * when a verification screen pauses the agent: a full-screen HQ sheet with the live
 * virtual display (tap / swipe pass through, back key, text field that types into
 * it, a detected SMS/email code to fill after you confirm), plus 我处理好了·继续 and
 * 取消任务. A blocker on the main display shows the same controls without a mirror.
 */
@Composable
fun OmegaHandoffHost() {
    val req by OmegaHandoff.pending.collectAsState()
    val open by OmegaHandoffUi.open.collectAsState()
    LaunchedEffect(req?.id) { if (req != null) OmegaHandoffUi.open.value = true }
    val r = req
    if (r == null || !open) return
    Dialog(onDismissRequest = { OmegaHandoffUi.open.value = false }, properties = DialogProperties(usePlatformDefaultWidth = false, decorFitsSystemWindows = false)) {
        HandoffSheet(r)
    }
}

@Composable
private fun HandoffSheet(r: OmegaHandoff.Request) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val haptics = rememberOmegaHaptics()
    val scope = rememberCoroutineScope()
    val app = ctx.applicationContext as? MinisApp
    val screen = app?.let { a -> a.vdManager.screens.value.firstOrNull { it.displayId == r.display } }
    val frame by (screen?.frames ?: kotlinx.coroutines.flow.MutableStateFlow<Bitmap?>(null)).collectAsState()
    val code by OmegaHandoff.code.collectAsState()
    var typed by remember { mutableStateOf("") }
    var box by remember { mutableStateOf(IntSize.Zero) }
    val ctl = app?.vdController
    fun map(o: Offset): Pair<Float, Float>? {
        val sc = screen ?: return null
        if (box.width == 0 || box.height == 0) return null
        // the mirror is drawn with ContentScale.Fit inside [box]
        val scale = minOf(box.width.toFloat() / sc.width, box.height.toFloat() / sc.height)
        val w = sc.width * scale; val h = sc.height * scale
        val ox = (box.width - w) / 2f; val oy = (box.height - h) / 2f
        val x = (o.x - ox) / scale; val y = (o.y - oy) / scale
        if (x < 0 || y < 0 || x > sc.width || y > sc.height) return null
        return x to y
    }
    fun typeText(t: String) {
        if (t.isBlank()) return
        scope.launch(Dispatchers.IO) {
            val esc = t.replace("\\", "\\\\").replace(" ", "%s").replace("'", "\\'").replace("\"", "\\\"")
            val ok = ctl?.runShell(r.display, "input -d ${r.display} text '$esc'") == 0
            withContext(Dispatchers.Main) { OmegaToast.show(if (ok) "已输入" else "输入失败，请直接点画面里的输入框", if (ok) OmegaToastData.Tone.OK else OmegaToastData.Tone.WARN) }
        }
    }
    Column(Modifier.fillMaxSize().background(hqCanvas(s)).systemBarsPadding().imePadding()) {
        HqTopBar(
            title = "需要你来验证", onBack = null,
            leading = { HqCircle(Lx.ChevronLeft, "收起") { OmegaHandoffUi.open.value = false } },
            status = "${r.app} · ${r.kind.label}", statusColor = s.warn,
        )
        Text(
            when (r.kind) {
                OmegaHandoff.Kind.CAPTCHA -> "Omega 不会替你破解验证码。请在下面的画面里完成验证，再点「继续」。"
                OmegaHandoff.Kind.CODE -> "填好验证码后点「继续」。收到短信验证码时，下面会出现一键填入。"
                OmegaHandoff.Kind.PERMISSION -> "系统在请求权限。确认（或拒绝）后点「继续」。"
                OmegaHandoff.Kind.PAYMENT -> "这是付款确认。只有你能决定是否付款。"
                else -> "这一步需要你本人处理。处理完点「继续」，Omega 会重新查看屏幕后接着做。"
            },
            style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
        )
        Box(
            Modifier.weight(1f).fillMaxWidth().padding(horizontal = 16.dp, vertical = 6.dp).clip(RoundedCornerShape(22.dp)).background(Color.Black)
                .onSizeChanged { box = it }
                .pointerInput(screen?.displayId) {
                    detectTapGestures { o -> map(o)?.let { (x, y) -> haptics.confirm(); scope.launch { ctl?.tap(r.display, x, y) } } }
                }
                .pointerInput(screen?.displayId, "drag") {
                    var start: Offset? = null; var end: Offset? = null
                    detectDragGestures(
                        onDragStart = { start = it; end = it },
                        onDrag = { ch, d -> end = (end ?: ch.position) + d },
                        onDragEnd = {
                            val a = start?.let { map(it) }; val b = end?.let { map(it) }
                            if (a != null && b != null) scope.launch { ctl?.swipe(r.display, a.first, a.second, b.first, b.second, 350) }
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            val f = frame
            when {
                f != null -> Image(f.asImageBitmap(), "虚拟屏实时画面（可直接点按、滑动）", Modifier.fillMaxSize(), contentScale = ContentScale.Fit)
                r.display == 0 -> Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.padding(24.dp)) {
                    Icon(Lx.Smartphone, null, tint = Color.White.copy(alpha = 0.8f), modifier = Modifier.size(40.dp))
                    Spacer(Modifier.height(10.dp))
                    Text("验证在主屏的「${r.app}」里。切过去完成后回到这里点继续。", style = HqType.Body, color = Color.White.copy(alpha = 0.85f))
                    Spacer(Modifier.height(12.dp))
                    r.pkg?.let { pkg -> HqButton("打开 ${r.app}", kind = HqButtonKind.SECONDARY) { ctx.packageManager.getLaunchIntentForPackage(pkg)?.let { ctx.startActivity(it.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK)) } } }
                }
                else -> Text("正在连接虚拟屏画面…", style = HqType.Sub, color = Color.White.copy(alpha = 0.7f))
            }
        }
        if (r.display != 0) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                HqCircle(Lx.ArrowBack, "返回键", size = 40.dp) { scope.launch(Dispatchers.IO) { ctl?.key(r.display, android.view.KeyEvent.KEYCODE_BACK) } }
                Box(Modifier.weight(1f)) { HqSearchField(typed, { typed = it }, "在这里输入，发到虚拟屏") }
                HqCircle(Lx.Send, "输入", size = 40.dp) { typeText(typed); typed = "" }
            }
        }
        val fresh = code?.takeIf { System.currentTimeMillis() - it.second < 5 * 60_000 }?.first
        if (fresh != null && r.display != 0) {
            Row(Modifier.padding(horizontal = 16.dp, vertical = 4.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(hqFill(s)).padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                Icon(Lx.Key, null, tint = s.accent2, modifier = Modifier.size(18.dp)); Spacer(Modifier.width(8.dp))
                Text("收到验证码 $fresh", style = HqType.Row, color = s.ink, modifier = Modifier.weight(1f))
                HqButton("填入", kind = HqButtonKind.SECONDARY) { typeText(fresh) }
            }
        }
        Row(Modifier.fillMaxWidth().padding(16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            HqButton("取消任务", Modifier.weight(1f), kind = HqButtonKind.DANGER) { haptics.reject(); OmegaHandoff.answer(OmegaHandoff.Outcome.CANCEL); OmegaHandoffUi.open.value = false }
            HqButton("我处理好了 · 继续", Modifier.weight(1.6f)) { haptics.confirm(); OmegaHandoff.answer(OmegaHandoff.Outcome.CONTINUE); OmegaHandoffUi.open.value = false }
        }
    }
}

/** App-root approval host (HQ card in a sheet) for approvals raised outside a chat. */
@Composable
fun OmegaApprovalHost() {
    val req by com.openminis.app.mibot.vault.VaultConfirmBus.pending.collectAsState()
    val inline by com.openminis.app.ui.chat.HqInlineApprovals.active.collectAsState()
    val r = req ?: return
    if (inline > 0) return // the open chat shows it inline
    HqSheet(onDismiss = { r.answer.complete(false) }) {
        com.openminis.app.ui.chat.HqApprovalCard(
            title = r.title, body = r.message, danger = r.danger, offerAlways = r.offerAlways,
            onReject = { r.answer.complete(false) }, onAlways = { r.alwaysPicked = true; r.answer.complete(true) }, onAllow = { r.answer.complete(true) },
        )
    }
}
