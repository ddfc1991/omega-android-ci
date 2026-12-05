package com.omegabot.feed

import android.content.Context
import android.util.Log
import android.util.Xml
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.xmlpull.v1.XmlPullParser
import java.io.ByteArrayInputStream
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern
import kotlin.math.exp
import kotlin.math.ln
import kotlin.random.Random

/**
 * [omegabot 1.0.10] 动态 — an on-device, personalised ("information cocoon") feed.
 *
 * Sources: RSS / Atom ([FeedSources]) plus whatever the user adds. Items are tagged with a
 * keyword vocabulary, stored in [FeedDb], ranked by learned interest weights (tag + source,
 * plus a prior read from the user's chats / memory), freshness decay and light exploration
 * (~12 % of slots go to items outside the cocoon), with title-level dedupe. Signals: open,
 * dwell, like, 不感兴趣, share. Nothing leaves the phone except feed fetches and (optional)
 * one summary request per item to the user's own configured model.
 */
object FeedRepo {
    private const val TAG = "OmegaFeed"
    private const val PREFS = "omega_feed"
    const val UA = "OmegaBot/1.0.10 (Android; RSS reader)"
    const val EXPLORE_RATE = 0.12
    private const val W_MIN = -3.0
    private const val W_MAX = 5.0

    data class Ranked(val item: FeedItemEntity, val score: Double, val explore: Boolean)
    data class Interest(val id: String, val label: String, val weight: Double, val kind: String)
    data class RefreshResult(val added: Int, val sources: Int, val failed: List<String>)

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS)
            .callTimeout(25, TimeUnit.SECONDS).followRedirects(true).build()
    }
    private val refreshLock = Mutex()
    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> get() = _refreshing
    /** Bumped whenever stored items or weights change (UI re-ranks). */
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> get() = _version
    private val _lastResult = MutableStateFlow<RefreshResult?>(null)
    val lastResult: StateFlow<RefreshResult?> get() = _lastResult

    fun dao(ctx: Context) = FeedDb.get(ctx).dao()
    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // ───────────── settings ─────────────
    fun aiSummaries(ctx: Context) = prefs(ctx).getBoolean("ai_summary", true)
    fun setAiSummaries(ctx: Context, v: Boolean) = prefs(ctx).edit().putBoolean("ai_summary", v).apply()
    fun bgEnabled(ctx: Context) = prefs(ctx).getBoolean("bg_enabled", true)
    fun bgWifiOnly(ctx: Context) = prefs(ctx).getBoolean("bg_wifi_only", true)
    fun setBackground(ctx: Context, enabled: Boolean, wifiOnly: Boolean) {
        prefs(ctx).edit().putBoolean("bg_enabled", enabled).putBoolean("bg_wifi_only", wifiOnly).apply()
        schedule(ctx)
    }

    /** Insert built-in sources the db does not have yet (keeps the user's on/off choices). */
    suspend fun ensureSeeded(ctx: Context) = withContext(Dispatchers.IO) {
        dao(ctx).insertSourcesIgnore(FeedSources.entities())
    }

    // ───────────── background refresh ─────────────
    class RefreshWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
        override suspend fun doWork(): Result {
            if (!FeedRepo.bgEnabled(applicationContext)) return Result.success()
            return try {
                FeedRepo.refresh(applicationContext, background = true)
                Result.success()
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                Result.retry()
            }
        }
    }

    /** Every 3 h, battery not low, Wi-Fi only unless the user allows mobile data. */
    fun schedule(ctx: Context) {
        val wm = runCatching { WorkManager.getInstance(ctx.applicationContext) }.getOrNull() ?: return
        if (!bgEnabled(ctx)) { wm.cancelUniqueWork("omega_feed_refresh"); return }
        val c = Constraints.Builder()
            .setRequiredNetworkType(if (bgWifiOnly(ctx)) NetworkType.UNMETERED else NetworkType.CONNECTED)
            .setRequiresBatteryNotLow(true)
            .build()
        val req = PeriodicWorkRequestBuilder<RefreshWorker>(3, TimeUnit.HOURS).setConstraints(c).build()
        runCatching { wm.enqueueUniquePeriodicWork("omega_feed_refresh", ExistingPeriodicWorkPolicy.UPDATE, req) }
    }

    // ───────────── fetch + parse ─────────────
    suspend fun refresh(ctx: Context, background: Boolean = false): RefreshResult = refreshLock.withLock {
        _refreshing.value = true
        try {
            withContext(Dispatchers.IO) {
                ensureSeeded(ctx)
                val d = dao(ctx)
                val srcs = d.sources().filter { it.enabled }
                val gate = Semaphore(5)
                val failed = java.util.Collections.synchronizedList(ArrayList<String>())
                val added = coroutineScope {
                    srcs.map { src ->
                        async {
                            gate.withPermit {
                                val (items, okUrl, err) = fetchSource(src)
                                if (items.isEmpty()) {
                                    failed.add("${src.name}：${err ?: "没有条目"}")
                                    d.upsertSource(src.copy(lastFetch = System.currentTimeMillis(), lastError = err ?: "没有条目"))
                                    0
                                } else {
                                    val ids = d.insertItems(items)
                                    d.upsertSource(src.copy(lastFetch = System.currentTimeMillis(), lastError = null, lastOkUrl = okUrl, lastCount = items.size))
                                    ids.count { it != -1L }
                                }
                            }
                        }
                    }.awaitAll().sum()
                }
                d.prune(System.currentTimeMillis() - 10L * 86_400_000L)
                runCatching { inferTopics(ctx) }.onFailure { Log.w(TAG, "topics: ${it.message}") }
                _version.value = _version.value + 1
                if (aiSummaries(ctx)) runCatching { summarizeTop(ctx, if (background) 4 else 6) }
                RefreshResult(added, srcs.size, failed.toList()).also { _lastResult.value = it; Log.i(TAG, "refresh: +$added from ${srcs.size} sources, failed ${failed.size}") }
            }
        } finally {
            _refreshing.value = false
        }
    }

    private data class Fetched(val items: List<FeedItemEntity>, val okUrl: String?, val error: String?)

    private fun fetchSource(src: FeedSourceEntity): Fetched {
        val errs = ArrayList<String>()
        for (u in src.urls.lines().map { it.trim() }.filter { it.isNotEmpty() }) {
            try {
                val bytes = get(u)
                val items = parse(bytes, src)
                if (items.isNotEmpty()) return Fetched(items, u, null)
                errs.add("${host(u)} 无条目")
            } catch (e: Exception) {
                errs.add("${host(u)} ${e.message ?: e.javaClass.simpleName}")
            }
        }
        return Fetched(emptyList(), null, errs.joinToString("；").take(240))
    }

    private fun host(u: String) = runCatching { java.net.URL(u).host }.getOrDefault(u)

    private fun get(url: String): ByteArray {
        val req = Request.Builder().url(url).header("User-Agent", UA)
            .header("Accept", "application/rss+xml, application/atom+xml, application/xml;q=0.9, text/xml;q=0.8, */*;q=0.5").build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw java.io.IOException("HTTP ${r.code}")
            val body = r.body ?: throw java.io.IOException("空响应")
            val bytes = body.byteStream().use { ins ->
                val out = java.io.ByteArrayOutputStream()
                val buf = ByteArray(16384)
                while (true) { val n = ins.read(buf); if (n < 0) break; out.write(buf, 0, n); if (out.size() > 4_000_000) break }
                out.toByteArray()
            }
            return bytes
        }
    }

    private class Raw {
        var title = ""; var link = ""; var desc = ""; var content = ""; var date = ""; var guid = ""; var image: String? = null
        val cats = ArrayList<String>()
    }

    /** RSS 2.0 / RSS 1.0 (RDF) / Atom. Keeps whatever parsed before an error. */
    fun parse(bytes: ByteArray, src: FeedSourceEntity, now: Long = System.currentTimeMillis()): List<FeedItemEntity> {
        val raws = ArrayList<Raw>()
        val p = Xml.newPullParser()
        runCatching { p.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false) }
        runCatching { p.setFeature("http://xmlpull.org/v1/doc/features.html#relaxed", true) }
        var cur: Raw? = null
        try {
            p.setInput(ByteArrayInputStream(bytes), null)
            var ev = p.eventType
            while (ev != XmlPullParser.END_DOCUMENT) {
                if (ev == XmlPullParser.START_TAG) {
                    val name = p.name.lowercase(Locale.ROOT)
                    val r = cur
                    if (name == "item" || name == "entry") cur = Raw()
                    else if (r != null) {
                        when (name) {
                            "title" -> if (r.title.isEmpty()) r.title = inner(p)
                            "link" -> {
                                val href = p.getAttributeValue(null, "href")
                                val rel = p.getAttributeValue(null, "rel")
                                val type = p.getAttributeValue(null, "type").orEmpty()
                                if (href != null) {
                                    if ((rel == null || rel == "alternate") && r.link.isEmpty()) r.link = href
                                    else if (rel == "enclosure" && type.startsWith("image") && r.image == null) r.image = href
                                } else if (r.link.isEmpty()) r.link = inner(p).trim()
                            }
                            "description", "summary" -> if (r.desc.isEmpty()) r.desc = inner(p)
                            "content:encoded", "content" -> if (r.content.isEmpty()) r.content = inner(p)
                            "pubdate", "published", "dc:date", "updated" -> if (r.date.isEmpty()) r.date = inner(p).trim()
                            "guid", "id" -> if (r.guid.isEmpty()) r.guid = inner(p).trim()
                            "category" -> { val t = p.getAttributeValue(null, "term") ?: inner(p); if (t.isNotBlank()) r.cats.add(t.trim()) }
                            "enclosure", "media:content", "media:thumbnail" -> {
                                val u = p.getAttributeValue(null, "url")
                                val type = p.getAttributeValue(null, "type").orEmpty()
                                val medium = p.getAttributeValue(null, "medium").orEmpty()
                                if (u != null && r.image == null && (name == "media:thumbnail" || type.startsWith("image") || medium == "image" ||
                                        Regex("\\.(jpe?g|png|webp|gif)(\\?|$)", RegexOption.IGNORE_CASE).containsMatchIn(u))) r.image = u
                            }
                        }
                    }
                } else if (ev == XmlPullParser.END_TAG) {
                    val name = p.name.lowercase(Locale.ROOT)
                    if ((name == "item" || name == "entry") && cur != null) { raws.add(cur!!); cur = null }
                }
                ev = p.next()
            }
        } catch (e: Exception) {
            Log.w(TAG, "parse ${src.id}: ${e.message} (kept ${raws.size})")
        }
        return raws.asSequence().filter { it.title.isNotBlank() && (it.link.isNotBlank() || it.guid.isNotBlank()) }.take(40).map { r ->
            val title = clean(r.title).take(200)
            val body = clean(r.content.ifBlank { r.desc })
            val desc = clean(r.desc.ifBlank { r.content }).let { if (it == title) "" else it }
            val link = r.link.ifBlank { r.guid }.trim()
            val img = (r.image ?: firstImg(r.content) ?: firstImg(r.desc))?.let { fixUrl(it, link) }
            val pub = parseDate(r.date)?.coerceAtMost(now) ?: now
            val tags = tag(title, desc, r.cats, src.tags.split(',').map { it.trim() }.filter { it.isNotEmpty() })
            FeedItemEntity(
                id = sha1(link.ifBlank { src.id + title }), sourceId = src.id, sourceName = src.name,
                title = title, link = link, summary = desc.take(400), content = body.take(4000), image = img,
                published = pub, fetched = now, tags = tags.joinToString(","), titleKey = titleKey(title),
            )
        }.toList()
    }

    /** Text of the current element including nested markup (Atom xhtml content), as a string. */
    private fun inner(p: XmlPullParser): String {
        val depth = p.depth
        val sb = StringBuilder()
        while (true) {
            val ev = p.next()
            when {
                ev == XmlPullParser.TEXT -> sb.append(p.text)
                ev == XmlPullParser.START_TAG -> sb.append('<').append(p.name).append('>')
                ev == XmlPullParser.END_TAG && p.depth == depth -> break
                ev == XmlPullParser.END_TAG -> sb.append("</").append(p.name).append('>')
                ev == XmlPullParser.END_DOCUMENT -> break
            }
        }
        return sb.toString()
    }

    private val imgRe = Pattern.compile("<img[^>]+src\\s*=\\s*[\"']([^\"']+)[\"']", Pattern.CASE_INSENSITIVE)
    private fun firstImg(html: String): String? = imgRe.matcher(html).let { if (it.find()) it.group(1) else null }
    private fun fixUrl(u: String, base: String): String? {
        val t = u.trim().replace("&amp;", "&")
        return when {
            t.startsWith("https://") -> t
            t.startsWith("http://") -> "https://" + t.removePrefix("http://")
            t.startsWith("//") -> "https:$t"
            t.startsWith("/") -> runCatching { java.net.URL(java.net.URL(base), t).toString().replaceFirst("http://", "https://") }.getOrNull()
            else -> null
        }
    }

    /** HTML → plain text (entities decoded, whitespace collapsed). */
    fun clean(html: String): String {
        if (html.isBlank()) return ""
        var s = html.take(30_000)
        s = s.replace(Regex("(?is)<(script|style)[^>]*>.*?</\\1>"), " ")
        s = s.replace(Regex("(?i)<br\\s*/?>|</p>|</div>|</li>|</h[1-6]>"), "\n")
        s = s.replace(Regex("<[^>]+>"), " ")
        s = runCatching { androidx.core.text.HtmlCompat.fromHtml(s.replace("\n", "<br>"), androidx.core.text.HtmlCompat.FROM_HTML_MODE_LEGACY).toString() }.getOrDefault(s)
        s = s.replace('\uFFFC', ' ').replace('\u00A0', ' ')
        s = s.replace(Regex("[ \\t\\x0B\\f\\r]+"), " ").replace(Regex(" *\\n[ \\n]*"), "\n").trim()
        return s
    }

    private val dateFormats = listOf(
        "EEE, dd MMM yyyy HH:mm:ss Z", "EEE, dd MMM yyyy HH:mm:ss zzz", "EEE, d MMM yyyy HH:mm:ss Z", "dd MMM yyyy HH:mm:ss Z",
        "EEE, dd MMM yyyy HH:mm Z", "yyyy-MM-dd'T'HH:mm:ss.SSSXXX", "yyyy-MM-dd'T'HH:mm:ssXXX", "yyyy-MM-dd'T'HH:mm:ss'Z'",
        "yyyy-MM-dd HH:mm:ss Z", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd",
    )

    fun parseDate(s: String): Long? {
        val t = s.trim()
        if (t.isEmpty()) return null
        for (f in dateFormats) {
            val df = SimpleDateFormat(f, Locale.US)
            df.isLenient = false
            if (f.endsWith("'Z'") || !(f.contains('Z') || f.contains('X') || f.contains('z'))) df.timeZone = TimeZone.getTimeZone(if (f.endsWith("'Z'")) "UTC" else "Asia/Shanghai")
            val r = runCatching { df.parse(t)?.time }.getOrNull()
            if (r != null) return r
        }
        return null
    }

    private fun sha1(s: String): String = MessageDigest.getInstance("SHA-1").digest(s.toByteArray()).joinToString("") { "%02x".format(it) }.take(24)

    fun titleKey(t: String): String = t.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }.take(40)

    // ───────────── tagging ─────────────
    private val patterns: Map<String, List<Pattern>> by lazy {
        FeedSources.vocab.mapValues { (_, kws) ->
            kws.map { k ->
                if (k.all { it.code < 128 }) Pattern.compile("(?<![a-z0-9])" + Pattern.quote(k) + "(?![a-z0-9])")
                else Pattern.compile(Pattern.quote(k))
            }
        }
    }

    /** Tag → hit count in [text] (lower-cased). */
    fun hits(text: String): Map<String, Int> {
        val low = text.lowercase(Locale.ROOT)
        val out = HashMap<String, Int>()
        for ((tag, ps) in patterns) {
            var n = 0
            for (p in ps) { val m = p.matcher(low); while (m.find()) n++ }
            if (n > 0) out[tag] = n
        }
        return out
    }

    fun tag(title: String, desc: String, cats: List<String>, fallback: List<String>): List<String> {
        val score = HashMap<String, Int>()
        hits(title).forEach { (k, v) -> score[k] = (score[k] ?: 0) + v * 2 }
        hits(desc.take(600) + " " + cats.joinToString(" ")).forEach { (k, v) -> score[k] = (score[k] ?: 0) + v }
        val top = score.entries.sortedByDescending { it.value }.take(3).map { it.key }
        return top.ifEmpty { fallback.take(2).ifEmpty { listOf("综合") } }
    }

    // ───────────── interests ─────────────
    private suspend fun weights(ctx: Context): MutableMap<String, FeedInterestEntity> =
        dao(ctx).interests().associateBy { it.id }.toMutableMap()

    private fun decayed(e: FeedInterestEntity?, now: Long): Double {
        if (e == null) return 0.0
        if (e.id.startsWith("c:")) return e.weight
        val days = ((now - e.updated).coerceAtLeast(0L)) / 86_400_000.0
        return e.weight * Math.pow(0.985, days)
    }

    private suspend fun bump(ctx: Context, deltas: Map<String, Double>) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val w = weights(ctx)
        val up = deltas.map { (k, dv) -> FeedInterestEntity(k, (decayed(w[k], now) + dv).coerceIn(W_MIN, W_MAX), now) }
        dao(ctx).upsertInterests(up)
        _version.value = _version.value + 1
    }

    private fun deltasFor(item: FeedItemEntity, tagD: Double, srcD: Double): Map<String, Double> {
        val m = HashMap<String, Double>()
        item.tags.split(',').filter { it.isNotBlank() }.forEach { m["t:$it"] = tagD }
        m["s:${item.sourceId}"] = srcD
        return m
    }

    suspend fun onOpen(ctx: Context, item: FeedItemEntity) {
        withContext(Dispatchers.IO) { dao(ctx).item(item.id)?.let { dao(ctx).updateItem(it.copy(opened = true)) } }
        bump(ctx, deltasFor(item, 0.3, 0.15))
    }

    suspend fun onDwell(ctx: Context, item: FeedItemEntity, ms: Long) {
        withContext(Dispatchers.IO) { dao(ctx).item(item.id)?.let { dao(ctx).updateItem(it.copy(dwellMs = it.dwellMs + ms)) } }
        val d = when {
            ms < 4_000 -> -0.12
            else -> (ms / 30_000.0).coerceAtMost(1.0) * 0.45
        }
        bump(ctx, deltasFor(item, d, d / 2))
    }

    suspend fun onLike(ctx: Context, item: FeedItemEntity, liked: Boolean) {
        withContext(Dispatchers.IO) { dao(ctx).item(item.id)?.let { dao(ctx).updateItem(it.copy(liked = liked)) } }
        bump(ctx, deltasFor(item, if (liked) 0.8 else -0.8, if (liked) 0.4 else -0.4))
    }

    suspend fun onHide(ctx: Context, item: FeedItemEntity) {
        withContext(Dispatchers.IO) { dao(ctx).item(item.id)?.let { dao(ctx).updateItem(it.copy(hidden = true)) } }
        bump(ctx, deltasFor(item, -1.0, -0.6))
    }

    suspend fun onUnhide(ctx: Context, item: FeedItemEntity) {
        withContext(Dispatchers.IO) { dao(ctx).item(item.id)?.let { dao(ctx).updateItem(it.copy(hidden = false)) } }
        bump(ctx, deltasFor(item, 1.0, 0.6))
    }

    suspend fun onShare(ctx: Context, item: FeedItemEntity) {
        withContext(Dispatchers.IO) { dao(ctx).item(item.id)?.let { dao(ctx).updateItem(it.copy(shared = true)) } }
        bump(ctx, deltasFor(item, 0.6, 0.3))
    }

    /** 调整兴趣 › 重置: forget learned weights (the chat prior is re-read on the next refresh). */
    suspend fun resetInterests(ctx: Context) = withContext(Dispatchers.IO) {
        dao(ctx).clearInterests()
        dao(ctx).clearSignals()
        prefs(ctx).edit().remove("topics_at").apply()
        _version.value = _version.value + 1
    }

    /** [id] "tag:<t>" clears both the learned weight and the chat prior of a topic; "s:<id>" a source. */
    suspend fun removeInterest(ctx: Context, id: String) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val ids = if (id.startsWith("tag:")) id.removePrefix("tag:").let { listOf("t:$it", "c:$it") } else listOf(id)
        dao(ctx).upsertInterests(ids.map { FeedInterestEntity(it, 0.0, now) })
        _version.value = _version.value + 1
    }

    /** Strongest interests first, one row per topic (learned + from chats merged) and per source, for 调整兴趣. */
    suspend fun topInterests(ctx: Context, n: Int = 14): List<Interest> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val names = dao(ctx).sources().associate { it.id to it.name }
        val all = dao(ctx).interests()
        val topics = all.filter { it.id.startsWith("t:") || it.id.startsWith("c:") }.groupBy { it.id.substring(2) }.map { (tag, es) ->
            val learned = es.filter { it.id.startsWith("t:") }.sumOf { decayed(it, now) }
            val prior = es.filter { it.id.startsWith("c:") }.sumOf { decayed(it, now) }
            val kind = when {
                kotlin.math.abs(prior) >= 0.05 && kotlin.math.abs(learned) >= 0.05 -> "话题 · 含对话"
                kotlin.math.abs(prior) >= 0.05 -> "来自对话"
                else -> "话题"
            }
            Interest("tag:$tag", tag, learned + prior, kind)
        }
        val srcs = all.filter { it.id.startsWith("s:") }.map { e ->
            Interest(e.id, names[e.id.removePrefix("s:")] ?: e.id.removePrefix("s:"), decayed(e, now), "来源")
        }
        (topics + srcs).filter { kotlin.math.abs(it.weight) >= 0.05 }.sortedByDescending { it.weight }.take(n)
    }

    /**
     * Prior from the user's own words: recent chat titles / last messages and the memory file,
     * counted against the tag vocabulary. At most every 12 h; stored as "c:<tag>".
     */
    suspend fun inferTopics(ctx: Context, force: Boolean = false) = withContext(Dispatchers.IO) {
        val at = prefs(ctx).getLong("topics_at", 0L)
        if (!force && System.currentTimeMillis() - at < 12 * 3_600_000L) return@withContext
        val app = ctx.applicationContext as? com.openminis.app.MinisApp ?: return@withContext
        val sb = StringBuilder()
        runCatching {
            app.chatRepositoryOrNull?.dao?.listSessions().orEmpty().sortedByDescending { it.updatedAt }.take(60).forEach {
                sb.append(it.title.orEmpty()).append(' ').append(it.lastMessage.orEmpty().take(300)).append('\n')
            }
        }
        runCatching { sb.append(app.memoryRepository.loadGlobalMd().take(20_000)) }
        val h = hits(sb.toString())
        val now = System.currentTimeMillis()
        dao(ctx).clearInterestsWithPrefix("c:")
        dao(ctx).upsertInterests(h.entries.sortedByDescending { it.value }.take(8).map { (tag, n) ->
            FeedInterestEntity("c:$tag", (0.35 * ln(1.0 + n)).coerceAtMost(1.5), now)
        })
        prefs(ctx).edit().putLong("topics_at", now).apply()
    }

    // ───────────── ranking ─────────────
    /**
     * Rank stored items: score = freshness · exp(0.55·tag + 0.35·source) · (seen ? 0.3 : 1) ·
     * (image ? 1.1 : 1). About [EXPLORE_RATE] of slots take an item outside the cocoon (tag
     * interest < 0.25); dedupe by normalised title and title bigram overlap; at most two in a
     * row from one source. [seed] keeps the order stable between refreshes.
     */
    suspend fun ranked(ctx: Context, seed: Long, limit: Int = 400): List<Ranked> = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        val w = weights(ctx)
        fun wt(k: String) = decayed(w[k], now)
        val items = dao(ctx).recent(now - 10L * 86_400_000L, 1500)
        val scored = items.map { x ->
            val tw = x.tags.split(',').filter { t -> t.isNotBlank() }.map { t -> wt("t:$t") + wt("c:$t") }
            val tagScore = if (tw.isEmpty()) 0.0 else (tw.maxOrNull() ?: 0.0) * 0.6 + tw.average() * 0.4
            val sw = wt("s:${x.sourceId}")
            val ageH = ((now - x.published).coerceAtLeast(0L)) / 3_600_000.0
            val fresh = exp(-ageH / 20.0)
            val sc = fresh * exp(0.55 * tagScore + 0.35 * sw) * (if (x.opened) 0.3 else 1.0) * (if (x.image != null) 1.1 else 1.0)
            S(x, sc, tagScore)
        }
        val main = scored.sortedByDescending { it.score }.toMutableList()
        val rnd = Random(seed)
        val explore = scored.filter { it.tagScore < 0.25 && !it.i.opened }
            .sortedByDescending { it.i.published }.take(80).shuffled(rnd).toMutableList()
        val out = ArrayList<Ranked>()
        val keys = HashSet<String>()
        val recentGrams = ArrayDeque<Set<String>>()
        val deferred = ArrayList<S>()
        fun dup(s: S): Boolean {
            if (s.i.titleKey.length >= 6 && s.i.titleKey in keys) return true
            val g = grams(s.i.title)
            return recentGrams.any { jaccard(it, g) >= 0.55 }
        }
        fun take(s: S, ex: Boolean) {
            out.add(Ranked(s.i, s.score, ex)); keys.add(s.i.titleKey)
            recentGrams.addLast(grams(s.i.title)); if (recentGrams.size > 80) recentGrams.removeFirst()
        }
        while (out.size < limit && (main.isNotEmpty() || deferred.isNotEmpty())) {
            if (out.size >= 2 && explore.isNotEmpty() && rnd.nextDouble() < EXPLORE_RATE) {
                while (explore.isNotEmpty()) {
                    val e = explore.removeAt(0)
                    if (out.any { it.item.id == e.i.id } || dup(e)) continue
                    take(e, true); main.removeAll { it.i.id == e.i.id }; break
                }
                continue
            }
            val pool: MutableList<S> = if (deferred.isNotEmpty() && (main.isEmpty() || deferred.first().score >= main.first().score * 0.6)) deferred else main
            val s = pool.removeAt(0)
            if (out.any { it.item.id == s.i.id } || dup(s)) continue
            val lastTwo = out.takeLast(2)
            if (pool === main && main.isNotEmpty() && lastTwo.size == 2 && lastTwo.all { it.item.sourceId == s.i.sourceId }) {
                deferred.add(s); continue
            }
            take(s, false)
        }
        out
    }

    private data class S(val i: FeedItemEntity, val score: Double, val tagScore: Double)

    private fun grams(t: String): Set<String> {
        val k = t.lowercase(Locale.ROOT).filter { it.isLetterOrDigit() }
        if (k.length < 2) return setOf(k)
        return (0 until k.length - 1).map { k.substring(it, it + 2) }.toSet()
    }

    private fun jaccard(a: Set<String>, b: Set<String>): Double {
        if (a.isEmpty() || b.isEmpty()) return 0.0
        val inter = a.count { it in b }
        return inter.toDouble() / (a.size + b.size - inter)
    }

    // ───────────── summaries ─────────────
    fun modelAvailable(ctx: Context): Boolean = runCatching { com.omegabot.core.OmegaLlm.endpoint(ctx) != null }.getOrDefault(false)

    /** One 1–2 sentence summary through the user's configured model; null if none / failed. */
    suspend fun summarize(ctx: Context, item: FeedItemEntity): String? {
        item.aiSummary?.let { return it }
        if (!aiSummaries(ctx) || !modelAvailable(ctx)) return null
        val text = withTimeoutOrNull(30_000) {
            runCatching {
                com.omegabot.core.OmegaLlm.complete(
                    ctx,
                    system = "你是资讯编辑。用简体中文写 1 到 2 句、不超过 70 字的客观摘要，只输出摘要本身，不要引号或前缀。",
                    user = "标题：${item.title}\n来源：${item.sourceName}\n正文：${item.content.ifBlank { item.summary }.take(2500)}",
                    json = false, maxTokens = 180,
                ).trim().trim('"', '“', '”')
            }.getOrNull()
        }?.takeIf { it.isNotBlank() }?.take(240) ?: return null
        withContext(Dispatchers.IO) { dao(ctx).setSummary(item.id, text) }
        _version.value = _version.value + 1
        return text
    }

    private suspend fun summarizeTop(ctx: Context, n: Int) {
        if (!modelAvailable(ctx)) return
        ranked(ctx, seed = 0L, limit = n * 2).map { it.item }.filter { it.aiSummary == null }.take(n).forEach { summarize(ctx, it) }
    }

    // ───────────── sources ─────────────
    /** Add a feed after checking it parses; returns null on success or the reason. */
    suspend fun addSource(ctx: Context, url: String, name: String?): String? = withContext(Dispatchers.IO) {
        val u = url.trim().let { if (it.startsWith("http://") || it.startsWith("https://")) it else "https://$it" }
        val id = "u" + sha1(u).take(10)
        val probe = FeedSourceEntity(id, name?.trim()?.ifBlank { null } ?: host(u), u, true, false, "")
        val f = fetchSource(probe)
        if (f.items.isEmpty()) return@withContext "没读到条目：${f.error ?: "不是 RSS / Atom"}"
        val first = runCatching { titleOf(get(u)) }.getOrNull()
        val src = probe.copy(name = name?.trim()?.ifBlank { null } ?: first ?: host(u), lastFetch = System.currentTimeMillis(), lastOkUrl = u, lastCount = f.items.size)
        dao(ctx).upsertSource(src)
        dao(ctx).insertItems(f.items.map { it.copy(sourceName = src.name) })
        _version.value = _version.value + 1
        null
    }

    private fun titleOf(bytes: ByteArray): String? {
        val m = Pattern.compile("<title[^>]*>(?:<!\\[CDATA\\[)?([^<\\]]{1,60})").matcher(String(bytes.copyOf(minOf(bytes.size, 8000)), Charsets.UTF_8))
        return if (m.find()) m.group(1).trim().ifBlank { null } else null
    }

    suspend fun setEnabled(ctx: Context, src: FeedSourceEntity, on: Boolean) = withContext(Dispatchers.IO) {
        dao(ctx).upsertSource(src.copy(enabled = on))
        if (!on) dao(ctx).deleteItemsOf(src.id)
        _version.value = _version.value + 1
    }

    suspend fun removeSource(ctx: Context, src: FeedSourceEntity) = withContext(Dispatchers.IO) {
        if (src.builtin) dao(ctx).upsertSource(src.copy(enabled = false)) else dao(ctx).deleteSource(src.id)
        dao(ctx).deleteItemsOf(src.id)
        _version.value = _version.value + 1
    }

    /** Debug/CI: a few local items so the page can be screenshotted without network. */
    suspend fun seedDemo(ctx: Context) = withContext(Dispatchers.IO) {
        ensureSeeded(ctx)
        val now = System.currentTimeMillis()
        val demo = listOf(
            Triple("ithome", "IT之家", "国产大模型推理成本再降一半，端侧智能体开始进入手机系统"),
            Triple("sspai", "少数派", "用 Android 自动化把每天的重复操作交给手机：一份上手清单"),
            Triple("hn", "Hacker News", "Show HN: A tiny Linux sandbox that runs on any Android phone"),
            Triple("solidot", "Solidot", "天文学家发现迄今最远的星系团，宇宙早期结构比预想更早形成"),
            Triple("36kr", "36氪快讯", "某新能源车企发布 2026 年三季度财报，营收同比增长 38%"),
            Triple("leiphone", "雷峰网", "英伟达新一代 GPU 发布：面向推理的显存带宽翻倍"),
            Triple("bbczh", "BBC 中文", "联合国气候大会闭幕，各国就减排时间表达成新共识"),
            Triple("ruanyf", "阮一峰的网络日志", "科技爱好者周刊：开源项目怎样找到第一批用户"),
        )
        dao(ctx).insertItems(demo.mapIndexed { i, (sid, sname, t) ->
            val desc = "这是一条用于界面检查的示例资讯：$t。正式使用时内容来自 RSS 源，摘要由你配置的模型生成。"
            FeedItemEntity("demo$i", sid, sname, t, "https://example.com/omega-demo/$i", desc, desc, null, null,
                now - i * 47L * 60_000L, now, tag(t, desc, emptyList(), listOf("综合")).joinToString(","), titleKey(t))
        })
        _version.value = _version.value + 1
    }
}
