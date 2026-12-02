package com.omegabot.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/**
 * [omegabot 1.0.4] 外观 (mockup 12): 皮肤 tiles, UI font (downloaded on demand),
 * 图标风格 (6 sets, live preview), code font, 字号 slider, 导航栏 skins. Everything persists and applies at once.
 */
@Composable
fun OmegaAppearancePage(onBack: () -> Unit, onMore: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    remember(ctx) { OmegaFonts.init(ctx); OmegaNavPrefs.init(ctx); 0 }
    val curSkin by OmegaPrefs.skin.collectAsState()
    val selFont by OmegaFonts.selected.collectAsState()
    val status by OmegaFonts.status.collectAsState()
    val scale by OmegaFonts.scale.collectAsState()
    val curNav by OmegaNavPrefs.style.collectAsState()
    remember(ctx) { OmegaIconPrefs.init(ctx); 0 }
    val curIcons by OmegaIconPrefs.style.collectAsState()
    remember(ctx) { OmegaChatColorPrefs.init(ctx); OmegaScenePrefs.init(ctx); 0 }
    val curChat by OmegaChatColorPrefs.color.collectAsState()
    val curScene by OmegaScenePrefs.scene.collectAsState()
    // CI gallery: open scrolled to a section (debug extra ci_appearance_anchor=icons|size|nav).
    val scroll = rememberScrollState()
    val anchors = remember { mutableMapOf<String, Int>() }
    val anchor by OmegaShellDebug.appearanceAnchor.collectAsState()
    LaunchedEffect(anchor) {
        val a = anchor ?: return@LaunchedEffect
        kotlinx.coroutines.delay(700)
        anchors[a]?.let { scroll.scrollTo(it) }
        OmegaShellDebug.appearanceAnchor.value = null
    }

    OmegaPageScaffold(title = "外观", onBack = onBack) {
        Column(Modifier.fillMaxSize().verticalScroll(scroll).navigationBarsPadding().padding(bottom = 28.dp)) {
            // ── 皮肤 ──
            OmegaSectionTitle("皮肤")
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OmegaSkins.all.forEach { sk ->
                    val sel = sk.id == curSkin.id
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.pressable { OmegaPrefs.setSkin(ctx, sk) }) {
                        Box(
                            Modifier.size(width = 76.dp, height = 78.dp).clip(RoundedCornerShape(18.dp))
                                .border(if (sel) 2.dp else 0.dp, if (sel) s.accent else Color.Transparent, RoundedCornerShape(18.dp))
                                .padding(if (sel) 4.dp else 0.dp).clip(RoundedCornerShape(15.dp)).background(sk.bg)
                                .border(0.8.dp, sk.edge, RoundedCornerShape(15.dp)).padding(10.dp),
                        ) {
                            Box(Modifier.align(Alignment.TopStart).size(width = 24.dp, height = 6.dp).clip(RoundedCornerShape(3.dp)).background(sk.ink2.copy(alpha = 0.6f)))
                            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp)).background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(sk.accent, sk.accent2))))
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(sk.name, style = OmegaType.Caption.copy(fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal), color = if (sel) s.ink else s.ink2)
                    }
                }
            }

            // ── [1.0.5] 聊天颜色 (your bubbles, OpenBot-style) ──
            OmegaSectionTitle("聊天颜色", Modifier.onGloballyPositioned { anchors["chat"] = it.positionInParent().y.toInt() })
            OmegaCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                Column(Modifier.padding(14.dp)) {
                    // Live preview: one Omega line + one of your bubbles.
                    Text("Omega：周报已经整理好了，要我再改得正式一点吗？", style = OmegaType.Body, color = s.ink,
                        modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(s.surface2).padding(horizontal = 14.dp, vertical = 10.dp))
                    Spacer(Modifier.height(8.dp))
                    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
                        Text("好，再正式一点", style = OmegaType.Body, color = Color.White,
                            modifier = Modifier.clip(RoundedCornerShape(18.dp)).background(curChat.color).padding(horizontal = 14.dp, vertical = 10.dp))
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        OmegaChatColor.entries.forEach { c ->
                            val sel = c == curChat
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.pressable { OmegaChatColorPrefs.set(ctx, c) }) {
                                Box(
                                    Modifier.size(38.dp).clip(CircleShape).border(if (sel) 2.dp else 0.dp, if (sel) s.ink else Color.Transparent, CircleShape)
                                        .padding(if (sel) 4.dp else 0.dp).clip(CircleShape).background(c.color),
                                )
                                Spacer(Modifier.height(4.dp))
                                Text(c.title, style = OmegaType.Caption, color = if (sel) s.ink else s.ink2)
                            }
                        }
                    }
                }
            }

            // ── [1.0.5] 背景场景 ──
            OmegaSectionTitle("背景场景")
            Row(Modifier.horizontalScroll(rememberScrollState()).padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                OmegaScene.entries.forEach { sc ->
                    val sel = sc == curScene
                    Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.pressable { OmegaScenePrefs.set(ctx, sc) }) {
                        Box(
                            Modifier.size(width = 84.dp, height = 112.dp).clip(RoundedCornerShape(18.dp))
                                .border(if (sel) 2.dp else 0.8.dp, if (sel) s.accent else s.edge, RoundedCornerShape(18.dp)).padding(if (sel) 3.dp else 0.dp)
                                .clip(RoundedCornerShape(15.dp)),
                        ) {
                            androidx.compose.foundation.Canvas(Modifier.fillMaxSize()) { drawRect(omegaCanvasColor(s)); drawOmegaScene(sc, s) }
                        }
                        Spacer(Modifier.height(6.dp))
                        Text(sc.title, style = OmegaType.Caption.copy(fontWeight = if (sel) FontWeight.SemiBold else FontWeight.Normal), color = if (sel) s.ink else s.ink2)
                    }
                }
            }
            Text(curScene.desc, style = OmegaType.Caption, color = s.ink2, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp))

            // ── 图标风格 ──
            OmegaSectionTitle("图标风格", Modifier.onGloballyPositioned { anchors["icons"] = it.positionInParent().y.toInt() })
            IconStylePreview(curIcons)
            Spacer(Modifier.height(10.dp))
            Column(Modifier.padding(horizontal = 16.dp).testTag("omega_icon_styles"), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OmegaIconStyle.entries.forEach { st ->
                    val sel = st == curIcons
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(OmegaRadius.Card))
                            .background(if (s.dark) s.surface else Color.White)
                            .border(if (sel) 2.dp else 0.8.dp, if (sel) s.accent else s.edge, RoundedCornerShape(OmegaRadius.Card))
                            .pressable { OmegaIconPrefs.set(ctx, st); OmegaToast.show("已切换为「${st.title}」图标", OmegaToastData.Tone.OK) }
                            .padding(horizontal = 14.dp, vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(st.title, style = OmegaType.Row, color = s.ink)
                                if (st == OmegaIconStyle.OMEGA) { Spacer(Modifier.width(6.dp)); FontTag("默认", s.accent) }
                            }
                            Text(st.desc, style = OmegaType.Caption, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Spacer(Modifier.height(8.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                                PREVIEW_NAV.forEachIndexed { i, g -> OmegaGlyph(g, null, tint = s.ink, size = 22.dp, filled = i == 0, style = st, cutColor = if (s.dark) s.surface else Color.White) }
                                Box(Modifier.width(0.8.dp).height(18.dp).background(s.edge))
                                PREVIEW_COMMON.take(5).forEach { g -> OmegaGlyph(g, null, tint = s.ink2, size = 20.dp, style = st) }
                            }
                        }
                        Spacer(Modifier.width(10.dp))
                        Radio(sel)
                    }
                }
            }
            Text(
                "图标取自各自的官方开源包，仅打包应用用到的图标（许可见 THIRD_PARTY_LICENSES）。Omega 签名与彩色方块为 OmegaBot 原创。",
                style = OmegaType.Caption.copy(lineHeight = 18.sp), color = s.ink2, modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
            )

            // ── 字体 ──
            OmegaSectionTitle("字体")
            OmegaCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth().testTag("omega_font_list")) {
                OmegaUiFont.entries.forEachIndexed { i, f ->
                    if (i > 0) OmegaDivider()
                    val st = status[f] ?: OmegaFonts.Status.Missing
                    val ready = f == OmegaUiFont.SYSTEM || st is OmegaFonts.Status.Ready
                    val fam = remember(f, ready) { if (ready) OmegaFonts.familyFor(ctx, f) else null }
                    val onTap: () -> Unit = {
                        when {
                            ready -> OmegaFonts.apply(ctx, f)
                            st is OmegaFonts.Status.Downloading -> Unit
                            else -> scope.launch {
                                val err = OmegaFonts.download(ctx, f)
                                if (err == null) OmegaToast.show("已切换为 ${f.title}", OmegaToastData.Tone.OK)
                                else OmegaToast.show("${f.title} $err", OmegaToastData.Tone.BAD)
                            }
                        }
                    }
                    Row(Modifier.fillMaxWidth().pressable(onClick = onTap).padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Text(f.title, style = OmegaType.Caption, color = s.ink2)
                                Spacer(Modifier.width(6.dp))
                                when {
                                    f == OmegaUiFont.SYSTEM -> FontTag("跟随系统", s.ink2)
                                    st is OmegaFonts.Status.Downloading -> FontTag("下载中 ${(st.progress * 100).toInt()}%", s.accent)
                                    st is OmegaFonts.Status.Failed -> FontTag("下载失败 · 点按重试", s.bad)
                                    !ready -> FontTag("约 ${f.approxMb} MB · 点按下载", s.ink2)
                                }
                            }
                            Spacer(Modifier.height(2.dp))
                            Text(
                                "今天帮我整理日程 · Omega Aa 123",
                                style = androidx.compose.ui.text.TextStyle(fontSize = 19.sp, lineHeight = 26.sp, fontFamily = fam),
                                color = if (ready) s.ink else s.ink2.copy(alpha = 0.6f), maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                            if (st is OmegaFonts.Status.Failed) Text(st.message, style = OmegaType.Caption, color = s.bad, maxLines = 2)
                            if (f != OmegaUiFont.SYSTEM) Text(f.license, style = OmegaType.Caption.copy(fontSize = 11.sp), color = s.ink2.copy(alpha = 0.8f))
                        }
                        Spacer(Modifier.width(10.dp))
                        if (st is OmegaFonts.Status.Downloading) {
                            CircularProgressIndicator(progress = { st.progress }, modifier = Modifier.size(24.dp), color = s.accent, strokeWidth = 2.5.dp, trackColor = s.edge)
                        } else if (!ready) {
                            OmegaGlyph(OmegaIcons.download, "下载 ${f.title}", tint = s.ink2, size = 22.dp)
                        } else Radio(f == selFont)
                    }
                }
            }
            Text(
                "字体按需从官方或开源仓库下载，不打进安装包。HarmonyOS Sans © 华为终端有限公司，MiSans © 小米科技，按各自许可协议免费商用；思源黑体、霞鹜文楷采用 SIL OFL 1.1。",
                style = OmegaType.Caption.copy(lineHeight = 18.sp), color = s.ink2, modifier = Modifier.padding(horizontal = 22.dp, vertical = 8.dp),
            )

            // ── 代码字体 ──
            OmegaSectionTitle("代码字体")
            OmegaCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("JetBrains Mono", style = OmegaType.Caption, color = s.ink2, modifier = Modifier.weight(1f))
                        FontTag("内置 · OFL", s.ok)
                    }
                    Spacer(Modifier.height(4.dp))
                    val code = buildAnnotatedString {
                        withStyle(SpanStyle(color = Color(0xFF8B7CFF))) { append("fun ") }
                        withStyle(SpanStyle(color = Color(0xFF60A5FA))) { append("main") }
                        withStyle(SpanStyle(color = s.ink)) { append("() = println(") }
                        withStyle(SpanStyle(color = Color(0xFF34D399))) { append("\"Hello, Omega\"") }
                        withStyle(SpanStyle(color = s.ink)) { append(")") }
                    }
                    Text(code, style = androidx.compose.ui.text.TextStyle(fontFamily = OmegaFontState.code, fontSize = 17.sp, lineHeight = 24.sp))
                    Text("用于代码块、终端与诊断日志", style = OmegaType.Caption, color = s.ink2)
                }
            }

            // ── 字号 ──
            OmegaSectionTitle("字号", Modifier.onGloballyPositioned { anchors["size"] = it.positionInParent().y.toInt() })
            OmegaCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth().testTag("omega_font_size")) {
                // [omegabot 1.0.4] The slider moves by stop index (the stops are not evenly spaced),
                // and each label sits exactly under its stop.
                val stops = OmegaFonts.sizeStops
                val curIdx = stops.indices.minBy { kotlin.math.abs(stops[it].first - scale) }
                var drag by remember(curIdx) { mutableFloatStateOf(curIdx.toFloat()) }
                Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("A", style = androidx.compose.ui.text.TextStyle(fontSize = 14.sp), color = s.ink2)
                        Column(Modifier.weight(1f).padding(horizontal = 10.dp)) {
                            Slider(
                                value = drag, onValueChange = { drag = it },
                                onValueChangeFinished = {
                                    val i = drag.roundToInt().coerceIn(0, stops.lastIndex)
                                    drag = i.toFloat(); OmegaFonts.setScale(ctx, stops[i].first)
                                },
                                valueRange = 0f..stops.lastIndex.toFloat(), steps = stops.size - 2,
                                modifier = Modifier.fillMaxWidth(),
                                colors = SliderDefaults.colors(thumbColor = Color.White, activeTrackColor = s.accent, inactiveTrackColor = s.edge),
                            )
                            Box(Modifier.fillMaxWidth().height(20.dp)) {
                                stops.forEachIndexed { i, (_, label) ->
                                    val on = i == curIdx
                                    Text(
                                        label, style = OmegaType.Caption.copy(fontWeight = if (on) FontWeight.SemiBold else FontWeight.Normal),
                                        color = if (on) s.ink else s.ink2,
                                        modifier = Modifier.align(androidx.compose.ui.BiasAlignment(-1f + 2f * i / stops.lastIndex, 0f)),
                                    )
                                }
                            }
                        }
                        Text("A", style = androidx.compose.ui.text.TextStyle(fontSize = 24.sp), color = s.ink)
                    }
                    Spacer(Modifier.height(8.dp))
                    Text("Omega：好的，直接说重点——这份周报有三处可以删。", style = OmegaType.Body, color = s.ink2)
                }
            }

            // ── 导航栏 ──
            OmegaSectionTitle("导航栏", Modifier.onGloballyPositioned { anchors["nav"] = it.positionInParent().y.toInt() })
            // [omegabot 1.0.6] OpenBot layout: no tab bar by default (任务 · 设备 · 我的 live in the sidebar).
            val tabBarOn by OmegaNavPrefs.tabBar.collectAsState()
            OmegaCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("显示底部标签栏", style = OmegaType.Row, color = s.ink)
                        Text(if (tabBarOn) "首页底部显示 对话 · 任务 · 设备 · 我的，样式见下" else "关闭（OpenBot 布局）：任务、设备、我的都在左上角侧边栏里", style = OmegaType.Caption, color = s.ink2)
                    }
                    OmegaSwitch(tabBarOn, { OmegaNavPrefs.setTabBar(ctx, it) })
                }
            }
            Spacer(Modifier.height(10.dp))
            Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OmegaNavStyle.entries.forEach { st ->
                    val sel = st == curNav
                    val pick = { OmegaNavPrefs.set(ctx, st); OmegaToast.show("已切换为「${st.title}」导航栏", OmegaToastData.Tone.OK) }
                    Column(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(OmegaRadius.Card))
                            .background(if (s.dark) s.surface else Color.White)
                            .border(if (sel) 2.dp else 0.8.dp, if (sel) s.accent else s.edge, RoundedCornerShape(OmegaRadius.Card))
                            .pressable(onClick = pick).padding(12.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(st.title, style = OmegaType.Row, color = s.ink)
                                Text(st.desc, style = OmegaType.Caption, color = s.ink2)
                            }
                            Radio(sel)
                        }
                        Spacer(Modifier.height(8.dp))
                        Box(Modifier.fillMaxWidth()) {
                            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(OmegaRadius.Small)).background(s.ink2.copy(alpha = 0.16f))) { OmegaNavStylePreview(st) }
                            Box(Modifier.matchParentSize().pressable(onClick = pick))
                        }
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            OmegaCard(Modifier.padding(horizontal = 16.dp).fillMaxWidth()) {
                OmegaListRow("背景照片与更多外观", glyph = OmegaIcons.image, glyphTint = s.ink2, onClick = onMore)
            }
        }
    }
}

private val PREVIEW_NAV get() = listOf(OmegaIcons.chat, OmegaIcons.tasks, OmegaIcons.devices, OmegaIcons.me)
private val PREVIEW_COMMON get() = listOf(OmegaIcons.search, OmegaIcons.mic, OmegaIcons.settings, OmegaIcons.globe, OmegaIcons.bell, OmegaIcons.file, OmegaIcons.trash, OmegaIcons.plus)

/** Live preview of the current icon style: the gradient-capsule nav (对话 selected) + a row of common icons. */
@Composable
private fun IconStylePreview(style: OmegaIconStyle) {
    val s = LocalOmegaSkin.current
    val labels = listOf("对话", "任务", "设备", "我的")
    Column(
        Modifier.padding(horizontal = 16.dp).fillMaxWidth().clip(RoundedCornerShape(OmegaRadius.Card))
            .background(s.ink2.copy(alpha = 0.14f)).padding(12.dp).testTag("omega_icon_preview"),
    ) {
        val shape = RoundedCornerShape(30.dp)
        Row(
            Modifier.fillMaxWidth().height(58.dp).clip(shape)
                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF7D8BA8), Color(0xFFA9A3A6), Color(0xFFE59A62))))
                .padding(2.dp).clip(shape)
                .background(androidx.compose.ui.graphics.Brush.horizontalGradient(listOf(Color(0xFF1B1F27), Color(0xFF25252A), Color(0xFF3A2A21))))
                .padding(horizontal = 6.dp, vertical = 5.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PREVIEW_NAV.forEachIndexed { i, g ->
                val sel = i == 0
                val col = if (sel) Color(0xFF111114) else Color.White.copy(alpha = 0.62f)
                Column(
                    Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(24.dp)).background(if (sel) Color(0xFFECECEE) else Color.Transparent),
                    horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
                ) {
                    OmegaGlyph(g, null, tint = col, filled = sel, cutColor = Color(0xFFECECEE), size = 22.dp, style = style)
                    Spacer(Modifier.height(2.dp))
                    Text(labels[i], style = OmegaType.Tab, color = col, maxLines = 1)
                }
            }
        }
        Spacer(Modifier.height(12.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly) {
            PREVIEW_COMMON.forEach { g -> OmegaGlyph(g, null, tint = s.ink, size = 22.dp, style = style) }
        }
    }
}

@Composable
private fun FontTag(text: String, color: Color) {
    Text(
        text, style = OmegaType.Caption.copy(fontSize = 11.sp, fontWeight = FontWeight.Medium), color = color,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(color.copy(alpha = 0.12f)).padding(horizontal = 7.dp, vertical = 1.dp),
    )
}

@Composable
private fun Radio(on: Boolean) {
    val s = LocalOmegaSkin.current
    Box(
        Modifier.size(24.dp).clip(CircleShape).border(2.dp, if (on) s.accent else s.ink2.copy(alpha = 0.6f), CircleShape),
        contentAlignment = Alignment.Center,
    ) { if (on) Box(Modifier.size(12.dp).clip(CircleShape).background(s.accent)) }
}
