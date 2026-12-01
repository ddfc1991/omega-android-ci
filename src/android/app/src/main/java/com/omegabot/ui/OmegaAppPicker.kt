package com.omegabot.ui

import android.app.usage.UsageStatsManager
import android.content.Context
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Apps the user opened from Omega (count + last time), for 最近常用 ordering. */
object OmegaAppHistory {
    private fun p(ctx: Context) = ctx.applicationContext.getSharedPreferences("omega_apps", Context.MODE_PRIVATE)
    fun record(ctx: Context, pkg: String) {
        val e = p(ctx)
        e.edit().putInt("n_$pkg", e.getInt("n_$pkg", 0) + 1).putLong("t_$pkg", System.currentTimeMillis()).apply()
    }
    fun score(ctx: Context, pkg: String): Pair<Int, Long> = p(ctx).getInt("n_$pkg", 0) to p(ctx).getLong("t_$pkg", 0L)
}

/** First letter for the A–Z index: Latin initial, or the pinyin initial of a Chinese label. */
private val hanLatin by lazy { if (Build.VERSION.SDK_INT >= 29) runCatching { android.icu.text.Transliterator.getInstance("Han-Latin; Latin-ASCII") }.getOrNull() else null }
fun indexLetter(label: String): Char {
    val c = label.trim().firstOrNull() ?: return '#'
    if (c.isLetter() && c.code < 128) return c.uppercaseChar()
    val latin = runCatching { hanLatin?.transliterate(c.toString()) }.getOrNull()?.firstOrNull { it.isLetter() }
    return latin?.uppercaseChar()?.takeIf { it in 'A'..'Z' } ?: '#'
}

private fun pinyin(label: String): String = runCatching { hanLatin?.transliterate(label) }.getOrNull()?.lowercase()?.replace(" ", "").orEmpty()

private data class PickerApp(val app: LaunchableApp, val letter: Char, val py: String, val recentRank: Int)

/**
 * App picker for 虚拟屏开应用: search at the top (name, package or pinyin), 最近常用
 * first (apps opened from Omega, then this phone's usage stats when allowed), an A–Z /
 * pinyin index, compact HQ rows. Only launchable apps are listed. The sheet stops short
 * of the top of the screen so the page's main button stays visible.
 */
@Composable
fun OmegaAppPickerSheet(onDismiss: () -> Unit, onPick: (LaunchableApp) -> Unit) {
    val ctx = LocalContext.current
    val s = LocalOmegaSkin.current
    val scope = rememberCoroutineScope()
    var query by remember { mutableStateOf("") }
    val all by produceState<List<PickerApp>?>(null) {
        value = withContext(Dispatchers.IO) {
            val apps = loadLaunchableApps(ctx)
            val usage: Map<String, Long> = runCatching {
                val um = ctx.getSystemService(UsageStatsManager::class.java)
                val now = System.currentTimeMillis()
                um.queryUsageStats(UsageStatsManager.INTERVAL_BEST, now - 7L * 24 * 3600_000, now).groupBy { it.packageName }.mapValues { (_, v) -> v.sumOf { it.totalTimeInForeground } }
            }.getOrDefault(emptyMap())
            val ranked = apps.map { a ->
                val (n, t) = OmegaAppHistory.score(ctx, a.pkg)
                a to (n * 1_000_000_000L + t / 1000 + (usage[a.pkg] ?: 0L) / 1000)
            }.filter { it.second > 0 }.sortedByDescending { it.second }.take(8).mapIndexed { i, p -> p.first.pkg to i }.toMap()
            apps.map { PickerApp(it, indexLetter(it.label), pinyin(it.label), ranked[it.pkg] ?: -1) }
        }
    }
    val screenH = LocalConfiguration.current.screenHeightDp.dp
    HqSheet(onDismiss = onDismiss, title = "选择应用") {
        Box(Modifier.padding(horizontal = Hq.Gutter, vertical = 4.dp)) { HqSearchField(query, { query = it }, "搜索应用（名称、拼音或包名）") }
        val list = all
        if (list == null) { Box(Modifier.height(screenH * 0.5f)) { HqSkeletonList(7) }; return@HqSheet }
        val q = query.trim().lowercase()
        val filtered = if (q.isEmpty()) list else list.filter { it.app.label.lowercase().contains(q) || it.app.pkg.lowercase().contains(q) || it.py.contains(q) }
        val recent = if (q.isEmpty()) filtered.filter { it.recentRank >= 0 }.sortedBy { it.recentRank } else emptyList()
        val byLetter = filtered.sortedWith(compareBy<PickerApp>({ if (it.letter == '#') 1 else 0 }, { it.letter }, { it.py.ifEmpty { it.app.label.lowercase() } })).groupBy { it.letter }
        val state = rememberLazyListState()
        // index → list position
        val headerPos = remember(byLetter, recent) {
            val m = LinkedHashMap<Char, Int>(); var pos = if (recent.isNotEmpty()) recent.size + 1 else 0
            byLetter.forEach { (l, apps) -> m[l] = pos; pos += 1 + apps.size }
            m
        }
        Row(Modifier.fillMaxWidth().height(screenH * 0.62f)) {
            LazyColumn(state = state, modifier = Modifier.weight(1f).fillMaxHeight(), contentPadding = PaddingValues(bottom = 12.dp)) {
                if (filtered.isEmpty()) item { Text("没有找到「$query」。只列出能打开的应用。", style = HqType.Sub, color = s.ink2, modifier = Modifier.padding(24.dp)) }
                if (recent.isNotEmpty()) {
                    item(key = "hr") { HqSection("最近常用") }
                    items(recent, key = { "r" + it.app.pkg }) { a -> AppRow(a.app) { OmegaAppHistory.record(ctx, a.app.pkg); onPick(a.app) } }
                }
                byLetter.forEach { (l, apps) ->
                    item(key = "h$l") { Text(l.toString(), style = HqType.Caption.copy(fontWeight = FontWeight.Bold), color = s.ink2, modifier = Modifier.padding(start = Hq.Page + 4.dp, top = 10.dp, bottom = 2.dp)) }
                    items(apps, key = { "a" + it.app.pkg }) { a -> AppRow(a.app) { OmegaAppHistory.record(ctx, a.app.pkg); onPick(a.app) } }
                }
            }
            if (q.isEmpty() && headerPos.size > 3) {
                // A–Z rail: tap or drag to jump.
                BoxWithConstraints(Modifier.width(26.dp).fillMaxHeight().padding(vertical = 8.dp)) {
                    val letters = headerPos.keys.toList()
                    val per = maxHeight / letters.size
                    Column(Modifier.fillMaxHeight().pointerInput(letters) {
                        awaitPointerEventScope {
                            while (true) {
                                val e = awaitPointerEvent()
                                val y = e.changes.firstOrNull()?.position?.y ?: continue
                                val i = (y / size.height * letters.size).toInt().coerceIn(0, letters.lastIndex)
                                headerPos[letters[i]]?.let { scope.launch { state.scrollToItem(it) } }
                            }
                        }
                    }, horizontalAlignment = Alignment.CenterHorizontally) {
                        letters.forEach { l -> Text(l.toString(), style = HqType.Caption.copy(fontWeight = FontWeight.SemiBold), color = s.accent2, textAlign = TextAlign.Center, modifier = Modifier.height(per)) }
                    }
                }
            }
        }
    }
}

@Composable
private fun AppRow(a: LaunchableApp, onClick: () -> Unit) {
    val s = LocalOmegaSkin.current
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = Hq.Page, vertical = 7.dp), verticalAlignment = Alignment.CenterVertically) {
        AppIcon(a.pkg, size = 34)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(a.label, style = HqType.Row.copy(fontSize = HqType.Body.fontSize), color = s.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(a.pkg, style = HqType.Caption, color = s.ink2, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
