package com.omegabot.voice

import android.content.Context
import android.os.StatFs
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

/**
 * [omega-voice] Downloads, verifies and unpacks the voice models at runtime.
 *
 * Layout under `filesDir/omega-voice/`:
 *  - `dl/<id>.part`    in-flight download; kept on failure so the next try resumes with an HTTP Range request
 *  - `<id>.tmp/`       extraction scratch; renamed atomically to `<id>/` when complete
 *  - `<id>/.installed` marker holding the verified SHA-256; a model is installed only if this exists
 *
 * One download runs at a time (models are large; parallel downloads only split
 * the same bandwidth and double the failure surface).
 */
object ModelManager {
    private const val TAG = "OmegaVoiceModels"
    private const val MARKER = ".installed"

    sealed interface State {
        data object NotInstalled : State
        data object Queued : State
        data class Downloading(val done: Long, val total: Long, val bytesPerSec: Long) : State {
            val fraction: Float get() = if (total > 0) (done.toFloat() / total).coerceIn(0f, 1f) else 0f
        }
        data object Verifying : State
        data object Extracting : State
        data object Installed : State
        data class Failed(val message: String) : State
    }

    private val _states = MutableStateFlow<Map<String, State>>(emptyMap())
    val states: StateFlow<Map<String, State>> = _states.asStateFlow()

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val queueLock = Mutex()
    private val jobs = mutableMapOf<String, Job>()

    private val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
            .build()
    }

    fun root(ctx: Context): File = File(ctx.applicationContext.filesDir, "omega-voice").apply { mkdirs() }
    fun dir(ctx: Context, spec: ModelSpec): File = File(root(ctx), spec.id)
    fun file(ctx: Context, spec: ModelSpec, name: String = spec.keep.first()): File = File(dir(ctx, spec), name)
    private fun partFile(ctx: Context, spec: ModelSpec) = File(File(root(ctx), "dl").apply { mkdirs() }, "${spec.id}.part")

    fun isInstalled(ctx: Context, spec: ModelSpec): Boolean {
        val d = dir(ctx, spec)
        if (!File(d, MARKER).isFile) return false
        // A marker with missing files (user cleared storage partially) is not installed.
        return spec.keep.filterNot { it == "LICENSE" || it == "README.md" }.all { File(d, it).isFile }
    }

    fun missing(ctx: Context, specs: List<ModelSpec>): List<ModelSpec> = specs.filterNot { isInstalled(ctx, it) }

    fun state(ctx: Context, spec: ModelSpec): State =
        _states.value[spec.id] ?: if (isInstalled(ctx, spec)) State.Installed else State.NotInstalled

    /** Re-derive states from disk (call when the settings screen opens). */
    fun refresh(ctx: Context) {
        _states.update { cur ->
            ModelCatalog.all.associate { spec ->
                val busy = cur[spec.id]?.takeIf { it is State.Queued || it is State.Downloading || it is State.Verifying || it is State.Extracting }
                spec.id to (busy ?: if (isInstalled(ctx, spec)) State.Installed else (cur[spec.id] as? State.Failed ?: State.NotInstalled))
            }
        }
    }

    /** Bytes still to fetch for [specs] (partial downloads counted as already done). */
    fun bytesToDownload(ctx: Context, specs: List<ModelSpec>): Long =
        missing(ctx, specs).sumOf { (it.bytes - partFile(ctx, it).length().coerceAtMost(it.bytes)).coerceAtLeast(0) }

    /** Queue [specs] (and their dependencies) for download. Already installed ones are skipped. */
    fun enqueue(ctx: Context, specs: List<ModelSpec>) {
        val app = ctx.applicationContext
        val all = specs.flatMap { s -> listOf(s) + s.requires.mapNotNull { ModelCatalog.byId(it) } }.distinctBy { it.id }
        for (spec in all) {
            if (isInstalled(app, spec)) { set(spec.id, State.Installed); continue }
            synchronized(jobs) {
                if (jobs[spec.id]?.isActive == true) return@synchronized
                set(spec.id, State.Queued)
                jobs[spec.id] = scope.launch { queueLock.withLock { install(app, spec) } }
            }
        }
    }

    fun cancel(id: String) {
        synchronized(jobs) { jobs.remove(id)?.cancel() }
        set(id, State.NotInstalled)
    }

    fun delete(ctx: Context, spec: ModelSpec) {
        cancel(spec.id)
        dir(ctx, spec).deleteRecursively()
        File(root(ctx), "${spec.id}.tmp").deleteRecursively()
        partFile(ctx, spec).delete()
        set(spec.id, State.NotInstalled)
    }

    fun installedBytes(ctx: Context): Long = root(ctx).walkTopDown().filter { it.isFile }.sumOf { it.length() }

    private fun set(id: String, s: State) = _states.update { it + (id to s) }

    /** Download → verify → extract. Returns true when the model ends up installed. */
    suspend fun install(ctx: Context, spec: ModelSpec): Boolean = withContext(Dispatchers.IO) {
        if (isInstalled(ctx, spec)) { set(spec.id, State.Installed); return@withContext true }
        try {
            ensureSpace(ctx, spec)
            val part = partFile(ctx, spec)
            download(ctx, spec, part)
            set(spec.id, State.Verifying)
            val got = sha256(part)
            if (!got.equals(spec.sha256, ignoreCase = true)) {
                part.delete() // corrupt: a resume would only extend the corruption
                throw IOException("校验失败，文件已损坏，请重新下载")
            }
            set(spec.id, State.Extracting)
            val tmp = File(root(ctx), "${spec.id}.tmp").apply { deleteRecursively(); mkdirs() }
            if (spec.archive) extractTarBz2(part, tmp, spec.keep) else part.copyTo(File(tmp, spec.keep.first()), overwrite = true)
            val missing = spec.keep.filterNot { it == "LICENSE" || it == "README.md" }.filterNot { File(tmp, it).isFile }
            if (missing.isNotEmpty()) throw IOException("模型包里缺少：${missing.joinToString()}")
            File(tmp, MARKER).writeText(spec.sha256)
            val target = dir(ctx, spec)
            target.deleteRecursively()
            if (!tmp.renameTo(target)) throw IOException("无法写入模型目录")
            part.delete()
            set(spec.id, State.Installed)
            true
        } catch (c: CancellationException) {
            set(spec.id, State.NotInstalled)
            throw c
        } catch (t: Throwable) {
            Log.w(TAG, "install ${spec.id} failed", t)
            set(spec.id, State.Failed(humanError(t)))
            false
        } finally {
            synchronized(jobs) { jobs.remove(spec.id) }
        }
    }

    private fun ensureSpace(ctx: Context, spec: ModelSpec) {
        val free = StatFs(root(ctx).absolutePath).availableBytes
        // archive on disk + extracted payload (bz2 of onnx ≈ 1.5x) + margin
        val need = spec.bytes + (if (spec.archive) spec.bytes * 3 / 2 else 0) + 50L * 1024 * 1024
        if (free < need) throw IOException("存储空间不足：还需 ${need / 1_048_576} MB，剩余 ${free / 1_048_576} MB")
    }

    private suspend fun download(ctx: Context, spec: ModelSpec, part: File) {
        val mirror = VoiceSettingsStore.current(ctx).mirrorPrefix.trim()
        val url = if (mirror.isEmpty()) spec.url else mirror.trimEnd('/') + "/" + spec.url
        var have = part.length()
        if (have > spec.bytes) { part.delete(); have = 0 }
        if (have == spec.bytes) return
        val req = Request.Builder().url(url).apply { if (have > 0) header("Range", "bytes=$have-") }.build()
        http.newCall(req).execute().use { resp ->
            val resumed = resp.code == 206
            if (!resp.isSuccessful) throw IOException("下载失败：HTTP ${resp.code}")
            if (!resumed && have > 0) { have = 0 } // server ignored Range; start over
            val body = resp.body ?: throw IOException("下载失败：空响应")
            val total = spec.bytes
            FileOutputStream(part, resumed).use { out ->
                body.byteStream().use { input ->
                    val buf = ByteArray(256 * 1024)
                    var done = have
                    var lastEmit = 0L
                    var windowStart = System.nanoTime()
                    var windowBytes = 0L
                    var rate = 0L
                    while (true) {
                        coroutineContext.ensureActive()
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        windowBytes += n
                        val now = System.nanoTime()
                        if (now - windowStart > 1_000_000_000L) {
                            rate = windowBytes * 1_000_000_000L / (now - windowStart)
                            windowStart = now; windowBytes = 0
                        }
                        if (now - lastEmit > 200_000_000L) {
                            lastEmit = now
                            set(spec.id, State.Downloading(done, total, rate))
                        }
                    }
                    set(spec.id, State.Downloading(done, total, rate))
                }
            }
        }
        if (part.length() != spec.bytes) throw IOException("下载中断（${part.length() / 1_048_576}/${spec.bytes / 1_048_576} MB），可继续下载")
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { input ->
            val buf = ByteArray(1 shl 20)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Extract only [keep] (paths relative to the archive's single top-level directory) into [dest]. */
    private suspend fun extractTarBz2(archive: File, dest: File, keep: List<String>) {
        val wanted = keep.toSet()
        val destPath = dest.canonicalPath + File.separator
        TarArchiveInputStream(BZip2CompressorInputStream(BufferedInputStream(FileInputStream(archive), 1 shl 16))).use { tar ->
            while (true) {
                coroutineContext.ensureActive()
                val entry = tar.nextEntry ?: break
                if (entry.isDirectory) continue
                val rel = entry.name.removePrefix("./").substringAfter('/', missingDelimiterValue = "")
                if (rel !in wanted) continue
                val out = File(dest, rel)
                if (!out.canonicalPath.startsWith(destPath)) continue // path traversal guard
                out.parentFile?.mkdirs()
                FileOutputStream(out).use { tar.copyTo(it, 1 shl 16) }
            }
        }
    }

    private fun humanError(t: Throwable): String = when (t) {
        is java.net.UnknownHostException -> "网络不可用"
        is java.net.SocketTimeoutException -> "连接超时，可继续下载"
        is IOException -> t.message ?: "下载失败"
        else -> t.message ?: t.javaClass.simpleName
    }
}
