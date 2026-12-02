package com.omegabot.core

import android.content.Context
import com.openminis.app.MinisApp
import com.openminis.app.usage.ModelKey
import com.openminis.app.usage.StoredUsageJson
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONObject
import java.time.Instant
import java.time.ZoneId

/**
 * [omegabot 1.0.4] Real cost, never invented.
 *
 * Prices come from exactly two places:
 *  1. the gateway / provider itself: magpie's (and OpenRouter-style) `GET /v1/models` lists
 *     `pricing` per model as USD per token (`prompt`, `completion`, `input_cache_read`,
 *     `input_cache_write`); an unpriced model has no `pricing` and stays unpriced;
 *  2. a price the user types for a model in 路由 › 高级 (per million tokens, 元 or 美元).
 * The user's price wins. Cost = the real token counts stored on each message × that price.
 * A model with no known price is never counted as free: totals say how many calls were unpriced.
 */
object OmegaCost {
    enum class Cur(val sign: String, val label: String) { CNY("¥", "元"), USD("$", "美元") }

    /** Price per million tokens. */
    data class Price(
        val input: Double,
        val output: Double,
        val cacheRead: Double? = null,
        val cacheWrite: Double? = null,
        val cur: Cur = Cur.USD,
        /** "你设置的" or the gateway / provider label it was read from. */
        val source: String,
    ) {
        fun cost(input: Long, cacheRead: Long, cacheWrite: Long, output: Long): Double =
            (input * this.input + cacheRead * (this.cacheRead ?: this.input) + cacheWrite * (this.cacheWrite ?: this.input) + output * this.output) / 1_000_000.0

        fun toJson() = JSONObject().put("in", input).put("out", output).put("cur", cur.name).put("src", source)
            .apply { cacheRead?.let { put("cr", it) }; cacheWrite?.let { put("cw", it) } }

        companion object {
            fun fromJson(o: JSONObject) = Price(
                o.optDouble("in"), o.optDouble("out"),
                o.optDouble("cr").takeIf { !it.isNaN() }, o.optDouble("cw").takeIf { !it.isNaN() },
                runCatching { Cur.valueOf(o.optString("cur", "USD")) }.getOrDefault(Cur.USD), o.optString("src"),
            )
        }
    }

    private const val PREFS = "omega_prices"
    /** Bumped whenever prices change, so screens recompute. */
    val version = MutableStateFlow(0)
    @Volatile private var user: Map<String, Price> = emptyMap()
    @Volatile private var fetched: Map<String, Price> = emptyMap()
    @Volatile private var loaded = false
    @Volatile var lastFetchNote: String? = null; private set

    private fun prefs(ctx: Context) = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = prefs(ctx)
        user = readMap(p.getString("user", null))
        fetched = readMap(p.getString("fetched", null))
        lastFetchNote = p.getString("fetch_note", null)
    }

    private fun readMap(s: String?): Map<String, Price> = runCatching {
        val o = JSONObject(s ?: return emptyMap())
        o.keys().asSequence().associateWith { Price.fromJson(o.getJSONObject(it)) }
    }.getOrDefault(emptyMap())

    private fun writeMap(m: Map<String, Price>): String = JSONObject().apply { m.forEach { (k, v) -> put(k, v.toJson()) } }.toString()

    fun userPrices(ctx: Context): Map<String, Price> { init(ctx); return user }
    fun fetchedPrices(ctx: Context): Map<String, Price> { init(ctx); return fetched }

    fun setUserPrice(ctx: Context, modelId: String, price: Price?) {
        init(ctx)
        user = if (price == null) user - modelId else user + (modelId to price.copy(source = "你设置的"))
        prefs(ctx).edit().putString("user", writeMap(user)).apply()
        version.value++
    }

    private fun bare(id: String) = id.trim().substringAfterLast('/')

    /** The price for a model id as stored on a message (exact, then without provider prefix, then merged key). */
    fun priceFor(ctx: Context, modelId: String?): Price? {
        if (modelId.isNullOrBlank()) return null
        init(ctx)
        fun look(m: Map<String, Price>): Price? = m[modelId] ?: m[bare(modelId)]
            ?: m.entries.firstOrNull { bare(it.key) == bare(modelId) }?.value
            ?: m.entries.firstOrNull { ModelKey.merged(it.key) == ModelKey.merged(modelId) }?.value
        return look(user) ?: look(fetched)
    }

    /**
     * Read `pricing` from every enabled OpenAI-compatible provider's `/v1/models` (magpie first).
     * Returns how many models got a price. Never fabricates one: absent `pricing` = unpriced.
     */
    suspend fun refresh(ctx: Context): Int = withContext(Dispatchers.IO) {
        init(ctx)
        val repo = (ctx.applicationContext as? MinisApp)?.providerRepositoryOrNull ?: return@withContext 0
        val out = HashMap<String, Price>()
        val notes = mutableListOf<String>()
        for (inst in repo.config.value.instances.filter { it.isEnabled }) {
            if (Magpie.isMagpie(inst) && OmegaIssues.isPaused(OmegaIssues.KEY_MAGPIE)) continue // [omega 1.0.5] gateway known down
            val base = runCatching { OmegaLlm.baseV1(inst) }.getOrNull() ?: continue
            val key = runCatching { repo.loadApiKey(inst.id) }.getOrNull().orEmpty().ifEmpty { if (Magpie.isMagpie(inst)) "magpie" else "" }
            val got = runCatching {
                val req = Request.Builder().url(base.trimEnd('/') + "/models").apply { if (key.isNotEmpty()) header("Authorization", "Bearer $key") }.build()
                OmegaLlm.http.newCall(req).execute().use { r ->
                    if (!r.isSuccessful) return@use 0
                    val arr = JSONObject(r.body?.string().orEmpty()).optJSONArray("data") ?: return@use 0
                    var n = 0
                    for (i in 0 until arr.length()) {
                        val m = arr.optJSONObject(i) ?: continue
                        val id = m.optString("id").takeIf { it.isNotBlank() } ?: continue
                        val pr = m.optJSONObject("pricing") ?: continue
                        fun perM(k: String): Double? = pr.optString(k, "").toDoubleOrNull()?.takeIf { it >= 0 }?.let { it * 1_000_000.0 }
                        val inP = perM("prompt") ?: continue
                        val outP = perM("completion") ?: continue
                        out[id] = Price(inP, outP, perM("input_cache_read"), perM("input_cache_write"), Cur.USD, inst.label.ifBlank { "服务商" })
                        n++
                    }
                    n
                }
            }.getOrDefault(0)
            if (got > 0) notes += "${inst.label} $got 个"
        }
        fetched = out
        lastFetchNote = if (notes.isEmpty()) "服务商没有返回价格" else "已读取价格：" + notes.joinToString("、")
        prefs(ctx).edit().putString("fetched", writeMap(out)).putString("fetch_note", lastFetchNote).putLong("fetched_at", System.currentTimeMillis()).apply()
        version.value++
        out.size
    }

    // ───────── cost over real usage rows ─────────

    data class Sum(val byCur: Map<Cur, Double>, val pricedCalls: Int, val unpricedCalls: Int, val unpricedModels: Set<String>) {
        val any: Boolean get() = byCur.values.any { it > 0.0 } || pricedCalls > 0
        fun label(): String = if (byCur.isEmpty()) "—" else byCur.entries.joinToString(" + ") { (c, v) -> c.sign + fmt(v) }
    }

    fun fmt(v: Double): String = when {
        v == 0.0 -> "0"
        v < 0.01 -> "%.4f".format(v)
        v < 1 -> "%.3f".format(v)
        v < 100 -> "%.2f".format(v)
        else -> "%.0f".format(v)
    }

    data class Bucketed(val total: Sum, val perBucket: List<Pair<Long, Map<Cur, Double>>>, val perModel: Map<String, Sum>)

    /**
     * Cost of every message with stored usage since [sinceMs], from the same table the usage page
     * reads. [bucketMs] splits it for charts (hour or day buckets in [zone]).
     */
    suspend fun compute(ctx: Context, sinceMs: Long, hourly: Boolean = false, zone: ZoneId = ZoneId.systemDefault()): Bucketed? = withContext(Dispatchers.Default) {
        init(ctx)
        val dao = (ctx.applicationContext as? MinisApp)?.chatRepositoryOrNull?.dao ?: return@withContext null
        val rows = runCatching { dao.usageRowsSince(sinceMs) }.getOrNull() ?: return@withContext null
        val tot = HashMap<Cur, Double>()
        val buckets = sortedMapOf<Long, HashMap<Cur, Double>>()
        val models = HashMap<String, Triple<HashMap<Cur, Double>, IntArray, IntArray>>()
        var priced = 0; var unpriced = 0
        val unpricedModels = HashSet<String>()
        for (r in rows) {
            val u = (StoredUsageJson.parse(r.tokenUsage) as? com.openminis.app.usage.StoredUsageParse.Valid)?.usage?.takeIf { !it.copied } ?: continue
            val model = r.modelId?.takeIf { it.isNotBlank() } ?: r.sessionModelId ?: "?"
            val m = models.getOrPut(model) { Triple(HashMap(), IntArray(1), IntArray(1)) }
            val price = priceFor(ctx, model)
            if (price == null) { unpriced++; unpricedModels += model; m.third[0]++; continue }
            val c = price.cost(u.input, u.cacheRead, u.cacheWrite, u.output)
            priced++; m.second[0]++
            tot.merge(price.cur, c, Double::plus); m.first.merge(price.cur, c, Double::plus)
            val z = Instant.ofEpochMilli(r.createdAt).atZone(zone)
            val start = (if (hourly) z.withMinute(0).withSecond(0).withNano(0) else z.toLocalDate().atStartOfDay(zone)).toInstant().toEpochMilli()
            buckets.getOrPut(start) { HashMap() }.merge(price.cur, c, Double::plus)
        }
        Bucketed(
            Sum(tot, priced, unpriced, unpricedModels),
            buckets.map { (k, v) -> k to v.toMap() },
            models.mapValues { (k, v) -> Sum(v.first, v.second[0], v.third[0], if (v.third[0] > 0) setOf(k) else emptySet()) },
        )
    }

    /** Today's cost (local midnight on), for the home status ring. */
    suspend fun today(ctx: Context): Sum? {
        val start = java.time.LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant().toEpochMilli()
        return compute(ctx, start)?.total
    }

    /** Cost of one session's messages (live view). */
    suspend fun forSession(ctx: Context, sessionIds: Collection<String>, sinceMs: Long): Sum? = withContext(Dispatchers.Default) {
        init(ctx)
        val dao = (ctx.applicationContext as? MinisApp)?.chatRepositoryOrNull?.dao ?: return@withContext null
        val rows = runCatching { dao.usageRowsSince(sinceMs) }.getOrNull() ?: return@withContext null
        val tot = HashMap<Cur, Double>(); var p = 0; var up = 0; val um = HashSet<String>()
        for (r in rows) {
            if (r.sessionId !in sessionIds) continue
            val u = (StoredUsageJson.parse(r.tokenUsage) as? com.openminis.app.usage.StoredUsageParse.Valid)?.usage?.takeIf { !it.copied } ?: continue
            val model = r.modelId?.takeIf { it.isNotBlank() } ?: r.sessionModelId ?: "?"
            val price = priceFor(ctx, model) ?: run { up++; um += model; null } ?: continue
            p++; tot.merge(price.cur, price.cost(u.input, u.cacheRead, u.cacheWrite, u.output), Double::plus)
        }
        Sum(tot, p, up, um)
    }
}
