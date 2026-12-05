package com.omegabot.ui

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavHostController
import com.omegabot.feed.FeedItemEntity
import com.omegabot.feed.FeedRepo
import com.omegabot.feed.FeedSourceEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * [omegabot 1.0.10] 动态: personalised feed (see [FeedRepo]). Infinite list of cards,
 * pull to refresh, reader with 问 Omega, 调整兴趣 and 来源 sheets.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OmegaFeedScreen(nav: NavHostController, onBack: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    val refreshing by FeedRepo.refreshing.collectAsState()
    val version by FeedRepo.version.collectAsState()
    val lastResult by FeedRepo.lastResult.collectAsState()
    var seed by remember { mutableLongStateOf(System.currentTimeMillis()) }
    var list by remember { mutableStateOf<List<FeedRepo.Ranked>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }
    var hasInterests by remember { mutableStateOf(false) }
    var shown by remember { mutableIntStateOf(20) }
    var openItem by remember { mutableStateOf<FeedItemEntity?>(null) }
    var interestsOpen by remember { mutableStateOf(false) }
    var sourcesOpen by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val soul by com.openminis.app.agent.SoulStore.cachedMetadata.collectAsState()
    val omegaName = soul.name.ifBlank { "Omega" }

    fun refresh() {
        scope.launch {
            runCatching { FeedRepo.refresh(ctx) }.onFailure { OmegaToast.show("刷新失败：${it.message}", OmegaToastData.Tone.BAD) }
            seed = System.currentTimeMillis(); shown = 20
            listState.scrollToItem(0)
        }
    }

    LaunchedEffect(Unit) {
        FeedRepo.ensureSeeded(ctx)
        FeedRepo.schedule(ctx)
        val empty = runCatching { kotlinx.coroutines.withContext(Dispatchers.IO) { FeedRepo.dao(ctx).count() } }.getOrDefault(0) == 0
        val stale = (lastResult == null)
        if (empty || stale) refresh()
    }
    // Re-rank on refresh / 换一批 (seed) and while the list is still empty (first items arriving).
    LaunchedEffect(seed, if (list.isEmpty()) version else -1L) {
        list = FeedRepo.ranked(ctx, seed)
        hasInterests = FeedRepo.topInterests(ctx, 1).isNotEmpty()
        loaded = true
    }
    val nearEnd by remember { derivedStateOf { (listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0) >= shown - 4 } }
    LaunchedEffect(nearEnd, list.size) { if (nearEnd && shown < list.size) shown = (shown + 20).coerceAtMost(list.size) }

    fun replace(item: FeedItemEntity) { list = list.map { if (it.item.id == item.id) it.copy(item = item) else it } }

    Box(Modifier.fillMaxSize().testTag("omega_feed")) {
        OmegaBackdrop()
        Column(Modifier.fillMaxSize()) {
            OmegaBar("动态", onBack) {
                OmegaRoundButton(OmegaIcons.sparkles, "调整兴趣", Modifier.testTag("omega_feed_interests")) { interestsOpen = true }
                OmegaRoundButton(OmegaIcons.globe, "来源", Modifier.testTag("omega_feed_sources")) { sourcesOpen = true }
            }
            if (refreshing && list.isNotEmpty()) LinearProgressIndicator(Modifier.fillMaxWidth().height(2.dp), color = s.accent, trackColor = Color.Transparent)
            PullToRefreshBox(isRefreshing = refreshing && list.isEmpty().not(), onRefresh = { refresh() }, modifier = Modifier.weight(1f).fillMaxWidth()) {
                LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(top = 4.dp, bottom = 40.dp)) {
                    if (list.isEmpty()) item(key = "empty") {
                        Box(Modifier.padding(16.dp)) {
                            if (!loaded || refreshing) Column(Modifier.fillMaxWidth()) { repeat(4) { OmegaSkeletonRow() } }
                            else OmegaRichEmpty(
                                OmegaIcons.globe, "还没有内容",
                                lastResult?.failed?.takeIf { it.isNotEmpty() }?.let { "订阅源暂时连不上（${it.size} 个）。下拉重试，或在「来源」里换一个。" }
                                    ?: "下拉刷新，从你订阅的 RSS 源拉取资讯。",
                                primary = "刷新", onPrimary = { refresh() }, secondary = "来源", secondaryGlyph = OmegaIcons.globe, onSecondary = { sourcesOpen = true },
                            )
                        }
                    }
                    itemsIndexed(list.take(shown), key = { _, r -> r.item.id }) { idx, r ->
                        FeedCard(
                            r, showExplore = hasInterests,
                            modifier = Modifier.animateItem().then(if (idx < 6) Modifier.staggerIn(idx, "feed" + r.item.id) else Modifier),
                            onOpen = {
                                openItem = r.item
                                scope.launch { FeedRepo.onOpen(ctx, r.item) }
                                replace(r.item.copy(opened = true))
                            },
                            onLike = {
                                val v = !r.item.liked
                                scope.launch { FeedRepo.onLike(ctx, r.item, v) }
                                replace(r.item.copy(liked = v))
                            },
                            onHide = {
                                val it0 = r.item
                                list = list.filterNot { it.item.id == it0.id }
                                scope.launch { FeedRepo.onHide(ctx, it0) }
                                OmegaToast.show(OmegaToastData("已减少这类内容", actionLabel = "撤销", tone = OmegaToastData.Tone.OK, onAction = {
                                    MainScope().launch { FeedRepo.onUnhide(ctx, it0) }
                                }))
                            },
                        )
                    }
                    if (list.isNotEmpty() && shown >= list.size) item(key = "end") {
                        Column(Modifier.fillMaxWidth().padding(24.dp), horizontalAlignment = Alignment.CenterHorizontally) {
                            Text("这一批看完了", style = OmegaType.Body, color = s.ink2)
                            Spacer(Modifier.height(10.dp))
                            OmegaPillButton("换一批", glyph = OmegaIcons.refresh, primary = true) { refresh() }
                        }
                    }
                }
            }
        }
        openItem?.let { item ->
            FeedReader(
                item, omegaName,
                onClose = { openItem = null },
                onChanged = { replace(it); openItem = it },
                onAsk = { text ->
                    openItem = null
                    OmegaHomeChat.newChat(prefillText = text)
                    nav.navigateToOmegaTab(OmegaTabs.CHAT)
                },
                onHide = {
                    list = list.filterNot { it.item.id == item.id }
                    openItem = null
                    MainScope().launch { FeedRepo.onHide(ctx, item) }
                    OmegaToast.show("已减少这类内容", OmegaToastData.Tone.OK)
                },
            )
        }
        if (interestsOpen) FeedInterestsSheet(onDismiss = { interestsOpen = false }, onReset = { seed = System.currentTimeMillis() })
        if (sourcesOpen) FeedSourcesSheet(onDismiss = { sourcesOpen = false; seed = System.currentTimeMillis() }, onRefresh = { refresh() })
    }
}

internal fun feedAgo(ms: Long): String {
    val d = System.currentTimeMillis() - ms
    return when {
        d < 60_000 -> "刚刚"
        d < 3_600_000 -> "${d / 60_000} 分钟前"
        d < 86_400_000 -> "${d / 3_600_000} 小时前"
        else -> SimpleDateFormat("M月d日", Locale.CHINA).format(Date(ms))
    }
}

@Composable
private fun FeedTag(text: String, highlight: Boolean = false) {
    val s = LocalOmegaSkin.current
    Text(
        text, style = OmegaType.Caption.copy(fontSize = 11.5.sp), color = if (highlight) s.accent else s.ink2, maxLines = 1,
        modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(if (highlight) s.accent.copy(alpha = 0.14f) else s.glass).padding(horizontal = 7.dp, vertical = 2.dp),
    )
}

@Composable
private fun FeedCard(r: FeedRepo.Ranked, showExplore: Boolean, modifier: Modifier, onOpen: () -> Unit, onLike: () -> Unit, onHide: () -> Unit) {
    val s = LocalOmegaSkin.current
    val it = r.item
    OmegaCard(modifier.padding(horizontal = 14.dp, vertical = 5.dp).fillMaxWidth()) {
        Column(Modifier.fillMaxWidth().pressable(onClick = onOpen).padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(it.sourceName, style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                Text(" · " + feedAgo(it.published), style = OmegaType.Caption, color = s.ink2, maxLines = 1)
                Spacer(Modifier.weight(1f))
                if (r.explore && showExplore) FeedTag("换换口味", highlight = true)
            }
            Spacer(Modifier.height(6.dp))
            Row {
                Column(Modifier.weight(1f)) {
                    Text(it.title, style = OmegaType.Row.copy(fontSize = 16.sp, lineHeight = 22.sp), color = if (it.opened) s.ink.copy(alpha = 0.62f) else s.ink, maxLines = 3, overflow = TextOverflow.Ellipsis)
                    val line = it.aiSummary ?: it.summary
                    if (line.isNotBlank()) {
                        Spacer(Modifier.height(4.dp))
                        Text(line.replace('\n', ' '), style = OmegaType.Body.copy(fontSize = 13.5.sp, lineHeight = 19.sp), color = s.ink2, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (it.image != null) {
                    Spacer(Modifier.width(12.dp))
                    coil.compose.AsyncImage(
                        model = it.image, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.size(84.dp).clip(RoundedCornerShape(12.dp)).background(s.glass),
                    )
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                it.tags.split(',').filter { t -> t.isNotBlank() }.take(3).forEach { t -> FeedTag(t) }
                if (it.aiSummary != null) FeedTag("AI 摘要")
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(17.dp)).pressable(onClick = onLike), contentAlignment = Alignment.Center) {
                    OmegaGlyph(OmegaIcons.star, if (it.liked) "取消喜欢" else "喜欢", tint = if (it.liked) Color(0xFFFFB020) else s.ink2, size = 18.dp, filled = it.liked, bare = true)
                }
                Box(Modifier.size(34.dp).clip(RoundedCornerShape(17.dp)).pressable(onClick = onHide), contentAlignment = Alignment.Center) {
                    OmegaGlyph(OmegaIcons.x, "不感兴趣", tint = s.ink2, size = 18.dp, bare = true)
                }
            }
        }
    }
}

@Composable
private fun FeedReader(
    item0: FeedItemEntity,
    omegaName: String,
    onClose: () -> Unit,
    onChanged: (FeedItemEntity) -> Unit,
    onAsk: (String) -> Unit,
    onHide: () -> Unit,
) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    var item by remember(item0.id) { mutableStateOf(item0) }
    var summarizing by remember(item0.id) { mutableStateOf(false) }
    BackHandler { onClose() }
    DisposableEffect(item0.id) {
        val t0 = System.currentTimeMillis()
        onDispose { val ms = System.currentTimeMillis() - t0; MainScope().launch { FeedRepo.onDwell(ctx.applicationContext, item0, ms) } }
    }
    LaunchedEffect(item0.id) {
        if (item.aiSummary == null && FeedRepo.aiSummaries(ctx) && FeedRepo.modelAvailable(ctx)) {
            summarizing = true
            FeedRepo.summarize(ctx, item)?.let { item = item.copy(aiSummary = it); onChanged(item) }
            summarizing = false
        }
    }
    Box(Modifier.fillMaxSize().background(omegaCanvasColor(s)).testTag("omega_feed_reader")) {
        Column(Modifier.fillMaxSize()) {
            OmegaBar(item.sourceName, onClose)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(horizontal = 20.dp)) {
                Text(item.title, style = OmegaType.Title.copy(fontSize = 22.sp, lineHeight = 29.sp), color = s.ink)
                Spacer(Modifier.height(6.dp))
                Text("${item.sourceName} · ${feedAgo(item.published)}", style = OmegaType.Caption, color = s.ink2)
                if (item.image != null) {
                    Spacer(Modifier.height(14.dp))
                    coil.compose.AsyncImage(
                        model = item.image, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(16.dp)).background(s.glass),
                    )
                }
                Spacer(Modifier.height(14.dp))
                OmegaCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(14.dp)) {
                        Text(if (item.aiSummary != null) "AI 摘要" else "摘要", style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.accent)
                        Spacer(Modifier.height(4.dp))
                        Text(
                            when {
                                item.aiSummary != null -> item.aiSummary!!
                                summarizing -> "正在用你的模型生成摘要…"
                                else -> item.summary.ifBlank { "这篇没有摘要。" }.take(240)
                            },
                            style = OmegaType.Body, color = s.ink,
                        )
                    }
                }
                Spacer(Modifier.height(14.dp))
                SelectionContainer { Text(item.content.ifBlank { item.summary }, style = OmegaType.Body.copy(lineHeight = 24.sp), color = s.ink.copy(alpha = 0.9f)) }
                Spacer(Modifier.height(12.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) { item.tags.split(',').filter { it.isNotBlank() }.forEach { FeedTag(it) } }
                Spacer(Modifier.height(24.dp))
            }
            Row(
                Modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OmegaPillButton("问 $omegaName", glyph = OmegaIcons.chat, primary = true, modifier = Modifier.testTag("omega_feed_ask")) {
                    val sum = item.aiSummary ?: item.summary.take(300)
                    onAsk("帮我看看这篇文章：\n《${item.title}》（${item.sourceName}）\n${item.link}\n\n摘要：$sum\n\n我的问题：")
                }
                OmegaPillButton("原文", glyph = OmegaIcons.globe) {
                    runCatching { ctx.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(item.link)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                        .onFailure { OmegaToast.show("打不开链接") }
                }
                Spacer(Modifier.weight(1f))
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).pressable {
                    val v = !item.liked; item = item.copy(liked = v); onChanged(item)
                    MainScope().launch { FeedRepo.onLike(ctx, item0, v) }
                }, contentAlignment = Alignment.Center) {
                    OmegaGlyph(OmegaIcons.star, if (item.liked) "取消喜欢" else "喜欢", tint = if (item.liked) Color(0xFFFFB020) else s.ink2, size = 20.dp, filled = item.liked, bare = true)
                }
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).pressable {
                    MainScope().launch { FeedRepo.onShare(ctx, item0) }
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, "${item.title}\n${item.link}")
                    runCatching { ctx.startActivity(Intent.createChooser(send, "分享").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                }, contentAlignment = Alignment.Center) {
                    OmegaGlyph(OmegaIcons.upload, "分享", tint = s.ink2, size = 20.dp, bare = true)
                }
                Box(Modifier.size(40.dp).clip(RoundedCornerShape(20.dp)).pressable(onClick = onHide), contentAlignment = Alignment.Center) {
                    OmegaGlyph(OmegaIcons.x, "不感兴趣", tint = s.ink2, size = 20.dp, bare = true)
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedInterestsSheet(onDismiss: () -> Unit, onReset: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    val version by FeedRepo.version.collectAsState()
    var rows by remember { mutableStateOf<List<FeedRepo.Interest>>(emptyList()) }
    LaunchedEffect(version) { rows = FeedRepo.topInterests(ctx) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = if (s.dark) s.surface else Color.White, modifier = Modifier.testTag("omega_feed_interest_sheet")) {
        OmegaSheetSystemBars(if (s.dark) s.surface else Color.White, s.dark)
        Column(Modifier.fillMaxWidth().heightIn(max = 680.dp).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text("调整兴趣", style = OmegaType.Row.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold), color = s.ink)
            Spacer(Modifier.height(4.dp))
            Text("在手机上根据你点开、停留、喜欢和「不感兴趣」学习；对话和记忆里常聊的话题也会加一点权重。约 12% 的位置留给圈外内容，免得越推越窄。",
                style = OmegaType.Caption, color = s.ink2)
            Spacer(Modifier.height(14.dp))
            if (rows.isEmpty()) Text("还没学到偏好。多看几篇、点点喜欢就有了。", style = OmegaType.Body, color = s.ink2, modifier = Modifier.padding(vertical = 12.dp))
            val maxW = (rows.maxOfOrNull { kotlin.math.abs(it.weight) } ?: 1.0).coerceAtLeast(0.5)
            rows.forEach { r ->
                Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.width(118.dp)) {
                        Text(r.label, style = OmegaType.Body.copy(fontWeight = FontWeight.SemiBold), color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(r.kind, style = OmegaType.Caption, color = s.ink2)
                    }
                    Box(Modifier.weight(1f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(s.glass)) {
                        val f = (kotlin.math.abs(r.weight) / maxW).toFloat().coerceIn(0.03f, 1f)
                        Box(Modifier.fillMaxWidth(f).height(8.dp).clip(RoundedCornerShape(4.dp)).background(if (r.weight >= 0) s.accent else s.bad))
                    }
                    Spacer(Modifier.width(8.dp))
                    Box(Modifier.size(32.dp).clip(RoundedCornerShape(16.dp)).pressable { scope.launch { FeedRepo.removeInterest(ctx, r.id) } }, contentAlignment = Alignment.Center) {
                        OmegaGlyph(OmegaIcons.x, "移除 ${r.label}", tint = s.ink2, size = 16.dp, bare = true)
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
            OmegaPillButton("重置兴趣", glyph = OmegaIcons.refresh, danger = true) {
                scope.launch { FeedRepo.resetInterests(ctx); onReset(); OmegaToast.show("已重置，推荐会重新学习", OmegaToastData.Tone.OK) }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun FeedSourcesSheet(onDismiss: () -> Unit, onRefresh: () -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    val flow = remember { FeedRepo.dao(ctx).observeSources() }
    val sources by flow.collectAsState(initial = emptyList<FeedSourceEntity>())
    var url by remember { mutableStateOf("") }
    var adding by remember { mutableStateOf(false) }
    var addErr by remember { mutableStateOf<String?>(null) }
    var ai by remember { mutableStateOf(FeedRepo.aiSummaries(ctx)) }
    var bg by remember { mutableStateOf(FeedRepo.bgEnabled(ctx)) }
    var wifi by remember { mutableStateOf(FeedRepo.bgWifiOnly(ctx)) }
    val model = remember { FeedRepo.modelAvailable(ctx) }
    val sheet = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheet, containerColor = if (s.dark) s.surface else Color.White, modifier = Modifier.testTag("omega_feed_source_sheet")) {
        OmegaSheetSystemBars(if (s.dark) s.surface else Color.White, s.dark)
        Column(Modifier.fillMaxWidth().heightIn(max = 760.dp).verticalScroll(rememberScrollState()).padding(horizontal = 18.dp).navigationBarsPadding().padding(bottom = 16.dp)) {
            Text("来源与设置", style = OmegaType.Row.copy(fontSize = 19.sp, fontWeight = FontWeight.Bold), color = s.ink)
            Spacer(Modifier.height(12.dp))
            OmegaFilledField("添加 RSS / Atom 地址", url, { url = it; addErr = null }, placeholder = "https://example.com/feed")
            Spacer(Modifier.height(8.dp))
            Row(verticalAlignment = Alignment.CenterVertically) {
                OmegaPillButton(if (adding) "检查中…" else "添加", glyph = OmegaIcons.plus, primary = true, enabled = url.isNotBlank() && !adding) {
                    adding = true
                    scope.launch {
                        val err = FeedRepo.addSource(ctx, url, null)
                        adding = false
                        if (err == null) { url = ""; OmegaToast.show("已添加", OmegaToastData.Tone.OK) } else addErr = err
                    }
                }
                Spacer(Modifier.width(10.dp))
                OmegaPillButton("立即刷新", glyph = OmegaIcons.refresh) { onRefresh() }
            }
            addErr?.let { Text(it, style = OmegaType.Caption, color = s.bad, modifier = Modifier.padding(top = 6.dp)) }
            Spacer(Modifier.height(14.dp))
            OmegaCard(Modifier.fillMaxWidth()) {
                OmegaListRow("AI 摘要", sub = if (model) "用你配置的模型给每条写 1–2 句摘要" else "还没有可用模型，暂用 RSS 自带描述", chevron = false,
                    end = { OmegaSwitch(ai, { ai = it; FeedRepo.setAiSummaries(ctx, it) }) })
                OmegaDivider(16.dp)
                OmegaListRow("后台刷新", sub = "约每 3 小时，电量低时不刷新", chevron = false,
                    end = { OmegaSwitch(bg, { bg = it; FeedRepo.setBackground(ctx, it, wifi) }) })
                OmegaDivider(16.dp)
                OmegaListRow("仅 Wi-Fi 下后台刷新", sub = "不用移动数据", chevron = false,
                    end = { OmegaSwitch(wifi, { wifi = it; FeedRepo.setBackground(ctx, bg, it) }, enabled = bg) })
            }
            Spacer(Modifier.height(14.dp))
            Text("订阅源", style = OmegaType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.ink2)
            Spacer(Modifier.height(6.dp))
            OmegaCard(Modifier.fillMaxWidth()) {
                sources.forEachIndexed { i, src ->
                    val sub = when {
                        !src.enabled -> "已关闭"
                        src.lastError != null -> "出错：" + src.lastError
                        src.lastFetch > 0 -> "${src.lastCount} 条 · ${feedAgo(src.lastFetch)}"
                        else -> "还没刷新"
                    }
                    OmegaListRow(src.name, sub = sub, chevron = false, end = {
                        if (!src.builtin) Box(Modifier.size(34.dp).clip(RoundedCornerShape(17.dp)).pressable { scope.launch { FeedRepo.removeSource(ctx, src) } }, contentAlignment = Alignment.Center) {
                            OmegaGlyph(OmegaIcons.trash, "删除 ${src.name}", tint = s.bad, size = 17.dp, bare = true)
                        }
                        OmegaSwitch(src.enabled, { v -> scope.launch { FeedRepo.setEnabled(ctx, src, v) } })
                    })
                    if (i < sources.lastIndex) OmegaDivider(16.dp)
                }
            }
        }
    }
}
