package com.omegabot.ui

import android.content.Context
import android.graphics.Typeface
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.text.ExperimentalTextApi
import androidx.compose.ui.text.font.Font
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontVariation
import androidx.compose.ui.text.font.FontWeight
import com.openminis.app.R
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.zip.Inflater

/**
 * [omegabot 1.0.4] UI font + font size (外观 › 字体 / 字号).
 *
 * Fonts are NOT in the APK (each CJK face is 8–26 MB); they are downloaded on
 * demand from the publisher or the upstream open-source repo and kept in
 * filesDir/fonts. JetBrains Mono (code font) is bundled (res/font, 2 files, OFL).
 *
 * Licences (checked 2026-11-30):
 *  - 思源黑体 Noto Sans SC, 霞鹜文楷 LXGW WenKai: SIL Open Font License 1.1.
 *  - HarmonyOS Sans: HarmonyOS Sans Fonts License Agreement (Huawei) — free
 *    commercial use, may be embedded/bundled with software, not redistributed
 *    stand-alone; must be credited in the software.
 *  - MiSans: MiSans 字体知识产权许可协议 (Xiaomi) — free commercial use, may be
 *    embedded, credit required, no stand-alone redistribution.
 *  The two vendor fonts are therefore fetched straight from the vendor's own
 *  download (one file pulled out of the official zip with HTTP Range requests,
 *  ~5–6 MB per weight instead of the 52 MB archive), and credited in 外观.
 */
enum class OmegaUiFont(
    val id: String,
    val title: String,
    val license: String,
    val approxMb: Int,
) {
    SYSTEM("system", "系统默认", "跟随系统", 0),
    HARMONY("harmony", "HarmonyOS Sans", "华为 HarmonyOS Sans 字体许可协议 · 免费商用", 11),
    MISANS("misans", "MiSans", "小米 MiSans 字体知识产权许可协议 · 免费商用", 11),
    NOTO("noto", "思源黑体 Noto Sans SC", "SIL Open Font License 1.1", 17),
    WENKAI("wenkai", "霞鹜文楷 LXGW WenKai", "SIL Open Font License 1.1", 25),
    ;

    companion object { fun byId(id: String?) = entries.firstOrNull { it.id == id } ?: SYSTEM }
}

/** One file to fetch: either a plain URL, or an entry inside a (Range-capable) zip. */
private data class FontSource(val urls: List<String>, val zipEntry: String? = null)

private data class FontFileSpec(val file: String, val weight: FontWeight, val source: FontSource, val variable: Boolean = false)

private val fontSpecs: Map<OmegaUiFont, List<FontFileSpec>> = mapOf(
    OmegaUiFont.HARMONY to listOf(
        FontFileSpec("harmony-regular.ttf", FontWeight.Normal, FontSource(
            listOf("https://developer.huawei.com/images/download/general/HarmonyOS-Sans.zip"),
            zipEntry = "HarmonyOS Sans/HarmonyOS_Sans_SC/HarmonyOS_Sans_SC_Regular.ttf",
        )),
        FontFileSpec("harmony-bold.ttf", FontWeight.Bold, FontSource(
            listOf("https://developer.huawei.com/images/download/general/HarmonyOS-Sans.zip"),
            zipEntry = "HarmonyOS Sans/HarmonyOS_Sans_SC/HarmonyOS_Sans_SC_Bold.ttf",
        )),
    ),
    OmegaUiFont.MISANS to listOf(
        FontFileSpec("misans-regular.ttf", FontWeight.Normal, FontSource(
            listOf("https://cdn.cnbj1.fds.api.mi-img.com/vipmlmodel/font/MiSans/MiSans.zip"),
            zipEntry = "MiSans-Regular.ttf",
        )),
        FontFileSpec("misans-bold.ttf", FontWeight.Bold, FontSource(
            listOf("https://cdn.cnbj1.fds.api.mi-img.com/vipmlmodel/font/MiSans/MiSans.zip"),
            zipEntry = "MiSans-Bold.ttf",
        )),
    ),
    OmegaUiFont.NOTO to listOf(
        FontFileSpec("noto-sc-vf.ttf", FontWeight.Normal, FontSource(listOf(
            "https://cdn.jsdelivr.net/gh/google/fonts@main/ofl/notosanssc/NotoSansSC%5Bwght%5D.ttf",
            "https://fastly.jsdelivr.net/gh/google/fonts@main/ofl/notosanssc/NotoSansSC%5Bwght%5D.ttf",
            "https://raw.githubusercontent.com/google/fonts/main/ofl/notosanssc/NotoSansSC%5Bwght%5D.ttf",
        )), variable = true),
    ),
    OmegaUiFont.WENKAI to listOf(
        FontFileSpec("wenkai-regular.ttf", FontWeight.Normal, FontSource(listOf(
            "https://github.com/lxgw/LxgwWenKai/releases/download/v1.530/LXGWWenKai-Regular.ttf",
            "https://ghfast.top/https://github.com/lxgw/LxgwWenKai/releases/download/v1.530/LXGWWenKai-Regular.ttf",
            "https://gh-proxy.com/https://github.com/lxgw/LxgwWenKai/releases/download/v1.530/LXGWWenKai-Regular.ttf",
        ))),
    ),
)

/** Snapshot state read by [OmegaType] and MinisTheme, so a change restyles every screen. */
object OmegaFontState {
    var family: FontFamily? by mutableStateOf(null)
        internal set
    /** User font-size factor (字号), multiplied into the system font scale. */
    var scale: Float by mutableFloatStateOf(0.906f)
        internal set
    val code: FontFamily = FontFamily(
        Font(R.font.jetbrains_mono_regular, FontWeight.Normal),
        Font(R.font.jetbrains_mono_bold, FontWeight.Bold),
    )
}

object OmegaFonts {
    sealed class Status {
        data object Missing : Status()
        data class Downloading(val progress: Float, val note: String) : Status()
        data object Ready : Status()
        data class Failed(val message: String) : Status()
    }

    /**
     * Font-size stops shown under the slider. [omegabot 1.0.4] 标准 is now the
     * smaller 14.5sp body (0.906 x the old 16sp ramp; every title/label scales with it).
     */
    const val STANDARD = 0.906f
    val sizeStops = listOf(0.82f to "小", STANDARD to "标准", 1.0f to "大", 1.12f to "特大")
    /** 1.0.3/early-1.0.4 stops → the stop with the same label (小/标准/大/特大). */
    private val legacyStops = listOf(0.9f to 0.82f, 1.0f to STANDARD, 1.1f to 1.0f, 1.22f to 1.12f)

    private const val PREFS = "omega_fonts"
    private val _selected = MutableStateFlow(OmegaUiFont.SYSTEM)
    val selected: StateFlow<OmegaUiFont> = _selected.asStateFlow()
    private val _status = MutableStateFlow<Map<OmegaUiFont, Status>>(emptyMap())
    val status: StateFlow<Map<OmegaUiFont, Status>> = _status.asStateFlow()
    private val _scale = MutableStateFlow(STANDARD)
    val scale: StateFlow<Float> = _scale.asStateFlow()
    @Volatile private var loaded = false

    private fun dir(ctx: Context) = File(ctx.filesDir, "fonts").apply { mkdirs() }

    fun init(ctx: Context) {
        if (loaded) return
        loaded = true
        val p = ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        // [omegabot 1.0.4] One-time move to the new, smaller ramp: installs that never
        // touched 字号 get the new 标准; a chosen stop keeps its label (大 stays 大).
        if (p.getInt("scale_v", 1) < 2) {
            val next = if (!p.contains("scale")) STANDARD
                else p.getFloat("scale", 1f).let { old -> legacyStops.minBy { kotlin.math.abs(it.first - old) }.second }
            p.edit().putFloat("scale", next).putInt("scale_v", 2).apply()
        }
        _scale.value = p.getFloat("scale", STANDARD).coerceIn(0.8f, 1.3f)
        OmegaFontState.scale = _scale.value
        _status.value = OmegaUiFont.entries.associateWith { if (isReady(ctx, it)) Status.Ready else Status.Missing }
        val sel = OmegaUiFont.byId(p.getString("ui", "system"))
        if (sel == OmegaUiFont.SYSTEM || isReady(ctx, sel)) apply(ctx, sel) else apply(ctx, OmegaUiFont.SYSTEM)
    }

    fun isReady(ctx: Context, f: OmegaUiFont): Boolean =
        f == OmegaUiFont.SYSTEM || fontSpecs[f].orEmpty().all { File(dir(ctx), it.file).let { x -> x.isFile && x.length() > 100_000 } }

    /** Compose family for [f] (null = system default). Also used for the per-font preview row. */
    @OptIn(ExperimentalTextApi::class)
    fun familyFor(ctx: Context, f: OmegaUiFont): FontFamily? {
        if (f == OmegaUiFont.SYSTEM || !isReady(ctx, f)) return null
        return runCatching {
            val specs = fontSpecs[f].orEmpty()
            val fonts = specs.flatMap { sp ->
                val file = File(dir(ctx), sp.file)
                if (sp.variable) listOf(
                    Font(file, FontWeight.Normal, variationSettings = FontVariation.Settings(FontVariation.weight(400))),
                    Font(file, FontWeight.Medium, variationSettings = FontVariation.Settings(FontVariation.weight(500))),
                    Font(file, FontWeight.SemiBold, variationSettings = FontVariation.Settings(FontVariation.weight(600))),
                    Font(file, FontWeight.Bold, variationSettings = FontVariation.Settings(FontVariation.weight(700))),
                    Font(file, FontWeight.Black, variationSettings = FontVariation.Settings(FontVariation.weight(900))),
                ) else listOf(Font(file, sp.weight))
            }
            FontFamily(fonts)
        }.getOrNull()
    }

    fun apply(ctx: Context, f: OmegaUiFont) {
        _selected.value = f
        OmegaFontState.family = familyFor(ctx, f)
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString("ui", f.id).apply()
    }

    fun setScale(ctx: Context, v: Float) {
        val c = v.coerceIn(0.8f, 1.3f)
        _scale.value = c
        OmegaFontState.scale = c
        ctx.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putFloat("scale", c).putInt("scale_v", 2).apply()
    }

    fun delete(ctx: Context, f: OmegaUiFont) {
        if (_selected.value == f) apply(ctx, OmegaUiFont.SYSTEM)
        fontSpecs[f].orEmpty().forEach { File(dir(ctx), it.file).delete() }
        _status.update { it + (f to Status.Missing) }
    }

    private fun setStatus(f: OmegaUiFont, s: Status) = _status.update { it + (f to s) }

    /**
     * Download [f] (every weight), trying each mirror in turn, then select it.
     * Returns null on success, else a user-facing error. Never silent.
     */
    suspend fun download(ctx: Context, f: OmegaUiFont): String? = withContext(Dispatchers.IO) {
        val specs = fontSpecs[f] ?: return@withContext null
        if (_status.value[f] is Status.Downloading) return@withContext null
        setStatus(f, Status.Downloading(0f, "准备下载"))
        val total = specs.size
        for ((i, sp) in specs.withIndex()) {
            val out = File(dir(ctx), sp.file)
            if (out.isFile && out.length() > 100_000) continue
            var lastErr = "没有可用的下载地址"
            var ok = false
            for (url in sp.source.urls) {
                val host = runCatching { URL(url).host }.getOrDefault(url)
                val part = File(out.parentFile, out.name + ".part")
                val r = runCatching {
                    val onProg: (Float) -> Unit = { p -> setStatus(f, Status.Downloading((i + p) / total, "${i + 1}/$total · $host")) }
                    if (sp.source.zipEntry != null) fetchZipEntry(url, sp.source.zipEntry, part, onProg)
                    else fetchPlain(url, part, onProg)
                    verifyFont(part)
                    if (!part.renameTo(out)) { part.copyTo(out, overwrite = true); part.delete() }
                }
                if (r.isSuccess) { ok = true; break }
                part.delete()
                lastErr = "$host：${r.exceptionOrNull()?.message ?: r.exceptionOrNull()?.javaClass?.simpleName}"
            }
            if (!ok) {
                val msg = "下载失败（$lastErr）"
                setStatus(f, Status.Failed(msg))
                return@withContext msg
            }
        }
        setStatus(f, Status.Ready)
        withContext(Dispatchers.Main) { apply(ctx, f) }
        null
    }

    private fun open(url: String, range: String? = null): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000; c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "Mozilla/5.0 (Linux; Android) OmegaBot")
        if (range != null) c.setRequestProperty("Range", "bytes=$range")
        return c
    }

    private fun fetchPlain(url: String, out: File, onProgress: (Float) -> Unit) {
        val c = open(url)
        try {
            if (c.responseCode !in 200..299) error("HTTP ${c.responseCode}")
            val len = c.contentLengthLong
            var done = 0L
            c.inputStream.use { inp ->
                out.outputStream().use { o ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        o.write(buf, 0, n); done += n
                        if (len > 0) onProgress((done.toFloat() / len).coerceIn(0f, 1f))
                    }
                }
            }
            if (len > 0 && done != len) error("连接中断（$done/$len）")
        } finally { c.disconnect() }
    }

    private fun rangeBytes(url: String, range: String): ByteArray {
        val c = open(url, range)
        try {
            if (c.responseCode != 206) error("服务器不支持分段下载（HTTP ${c.responseCode}）")
            return c.inputStream.use { it.readBytes() }
        } finally { c.disconnect() }
    }

    private fun u16(b: ByteArray, o: Int) = (b[o].toInt() and 0xff) or ((b[o + 1].toInt() and 0xff) shl 8)
    private fun u32(b: ByteArray, o: Int) = (u16(b, o).toLong()) or (u16(b, o + 2).toLong() shl 16)

    /** Pull one entry out of a remote zip: tail → central directory → local header → inflate. */
    private fun fetchZipEntry(url: String, entrySuffix: String, out: File, onProgress: (Float) -> Unit) {
        val tail = rangeBytes(url, "-65536")
        var e = -1
        for (i in tail.size - 22 downTo 0) {
            if (tail[i] == 0x50.toByte() && tail[i + 1] == 0x4b.toByte() && tail[i + 2] == 0x05.toByte() && tail[i + 3] == 0x06.toByte()) { e = i; break }
        }
        if (e < 0) error("压缩包目录未找到")
        val cdSize = u32(tail, e + 12); val cdOff = u32(tail, e + 16)
        val cd = rangeBytes(url, "$cdOff-${cdOff + cdSize - 1}")
        var p = 0
        var found: Triple<Long, Long, Int>? = null // localOffset, compSize, method
        while (p + 46 <= cd.size && u32(cd, p) == 0x02014b50L) {
            val method = u16(cd, p + 10); val comp = u32(cd, p + 20)
            val nl = u16(cd, p + 28); val el = u16(cd, p + 30); val cl = u16(cd, p + 32)
            val lo = u32(cd, p + 42)
            val name = String(cd, p + 46, nl, Charsets.UTF_8)
            if (!name.startsWith("__MACOSX") && name.endsWith(entrySuffix)) { found = Triple(lo, comp, method); break }
            p += 46 + nl + el + cl
        }
        val (lo, comp, method) = found ?: error("压缩包里没有 $entrySuffix")
        val head = rangeBytes(url, "$lo-${lo + 29}")
        val dataStart = lo + 30 + u16(head, 26) + u16(head, 28)
        val c = open(url, "$dataStart-${dataStart + comp - 1}")
        try {
            if (c.responseCode != 206) error("服务器不支持分段下载（HTTP ${c.responseCode}）")
            val inf = Inflater(true)
            var read = 0L
            c.inputStream.use { inp ->
                RandomAccessFile(out, "rw").use { raf ->
                    raf.setLength(0)
                    val buf = ByteArray(64 * 1024); val ob = ByteArray(128 * 1024)
                    while (true) {
                        val n = inp.read(buf); if (n < 0) break
                        read += n
                        if (method == 0) raf.write(buf, 0, n) else {
                            inf.setInput(buf, 0, n)
                            while (!inf.needsInput() && !inf.finished()) {
                                val k = inf.inflate(ob); if (k == 0 && inf.needsDictionary()) error("压缩格式不支持")
                                raf.write(ob, 0, k)
                            }
                        }
                        onProgress((read.toFloat() / comp).coerceIn(0f, 1f))
                    }
                }
            }
            inf.end()
            if (read != comp) error("连接中断（$read/$comp）")
        } finally { c.disconnect() }
    }

    private fun verifyFont(f: File) {
        if (f.length() < 100_000) error("文件太小（${f.length()} B）")
        val magic = f.inputStream().use { val b = ByteArray(4); it.read(b); b }
        val ok = (magic[0] == 0.toByte() && magic[1] == 1.toByte() && magic[2] == 0.toByte() && magic[3] == 0.toByte()) ||
            String(magic, Charsets.US_ASCII) in setOf("OTTO", "true", "ttcf")
        if (!ok) error("不是有效的字体文件")
        runCatching { Typeface.createFromFile(f) }.getOrElse { error("系统无法加载这个字体") }
    }
}
