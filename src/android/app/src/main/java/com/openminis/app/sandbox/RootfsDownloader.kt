package com.openminis.app.sandbox

import android.content.Context
import android.util.Log
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * [omegabot 1.0.3] Network fallback for the Alpine minirootfs when the APK
 * does not bundle `assets/alpine-minirootfs.tar.gz`.
 *
 * - Mirrors are tried in order (CN mirrors first, then the Alpine CDN).
 * - Each mirror gets [ATTEMPTS] tries; a partial `.part` file is resumed with
 *   an HTTP `Range` request, and restarted when the server ignores it.
 * - The archive is verified against the release's published `.sha256`
 *   (fetched from the same mirrors) before it is handed to the extractor; a
 *   mismatch deletes the file and moves on to the next mirror.
 * - A verified archive is kept in `files/rootfs-cache/` so a later reset /
 *   repair does not download it again.
 *
 * Errors are thrown as IOException with Chinese messages that the sandbox
 * screen shows as-is.
 */
object RootfsDownloader {
    private const val TAG = "RootfsDownloader"
    const val ALPINE_BRANCH = "v3.21"
    const val ALPINE_RELEASE = "3.21.3"
    private const val FILE = "alpine-minirootfs-$ALPINE_RELEASE-aarch64.tar.gz"
    private const val ATTEMPTS = 3
    const val CANCELLED = "已取消安装"

    val MIRRORS = listOf(
        "https://mirrors.tuna.tsinghua.edu.cn/alpine",
        "https://mirrors.aliyun.com/alpine",
        "https://mirrors.ustc.edu.cn/alpine",
        "https://dl-cdn.alpinelinux.org/alpine",
    )

    private fun url(mirror: String) = "$mirror/$ALPINE_BRANCH/releases/aarch64/$FILE"

    fun cacheFile(ctx: Context): File = File(ctx.filesDir, "rootfs-cache/$FILE")

    /**
     * Returns a verified archive, downloading it when needed.
     * [progress] receives (0..1 or -1 when the size is unknown, mirror host).
     */
    fun download(ctx: Context, isCancelled: () -> Boolean = { false }, progress: (Float, String) -> Unit): File {
        val target = cacheFile(ctx)
        target.parentFile?.mkdirs()
        val expected = fetchSha256()
        if (target.isFile && target.length() > 0) {
            if (expected == null || sha256(target).equals(expected, ignoreCase = true)) {
                Log.i(TAG, "using cached rootfs ${target.length()} bytes")
                return target
            }
            target.delete()
        }
        val part = File(target.path + ".part")
        val errors = mutableListOf<String>()
        for (mirror in MIRRORS) {
            val host = runCatching { URL(mirror).host }.getOrDefault(mirror)
            for (attempt in 1..ATTEMPTS) {
                if (isCancelled()) throw IOException(CANCELLED)
                try {
                    fetch(url(mirror), part, isCancelled) { f -> progress(f, host) }
                    if (expected != null) {
                        val got = sha256(part)
                        if (!got.equals(expected, ignoreCase = true)) {
                            part.delete()
                            throw IOException("校验失败（sha256 不一致）")
                        }
                    }
                    if (!part.renameTo(target)) { part.copyTo(target, overwrite = true); part.delete() }
                    Log.i(TAG, "downloaded rootfs from $host (${target.length()} bytes, sha256 ${if (expected != null) "ok" else "unchecked"})")
                    return target
                } catch (e: Exception) {
                    Log.w(TAG, "$host attempt $attempt failed: ${e.message}")
                    errors += "$host#$attempt: ${e.javaClass.simpleName} ${e.message.orEmpty()}".take(160)
                    if (e.message == CANCELLED) throw e
                    if (e is IOException && e.message?.contains("校验失败") == true) break
                    Thread.sleep(800L * attempt)
                }
            }
        }
        throw IOException("沙箱系统镜像下载失败，所有镜像都连不上。请检查网络后点“修复沙箱”。\n" + errors.takeLast(4).joinToString("\n"))
    }

    private fun open(url: String, from: Long): HttpURLConnection {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 15_000
        c.readTimeout = 30_000
        c.instanceFollowRedirects = true
        c.setRequestProperty("User-Agent", "OmegaBot-Android")
        if (from > 0) c.setRequestProperty("Range", "bytes=$from-")
        return c
    }

    private fun fetch(url: String, part: File, isCancelled: () -> Boolean, progress: (Float) -> Unit) {
        var from = if (part.isFile) part.length() else 0L
        val c = open(url, from)
        try {
            val code = c.responseCode
            when {
                code == 416 -> { part.delete(); throw IOException("HTTP 416，重新下载") }
                code == 200 && from > 0 -> { from = 0; part.delete() } // server ignored Range
                code != 200 && code != 206 -> throw IOException("HTTP $code")
            }
            val len = c.contentLengthLong
            val total = if (len > 0) from + len else -1L
            RandomAccessFile(part, "rw").use { raf ->
                raf.seek(from)
                c.inputStream.use { input ->
                    val buf = ByteArray(64 * 1024)
                    var done = from
                    var lastPct = -1
                    while (true) {
                        if (isCancelled()) throw IOException(CANCELLED)
                        val n = input.read(buf)
                        if (n < 0) break
                        raf.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; progress(pct / 100f) }
                        } else progress(-1f)
                    }
                    if (total > 0 && done < total) throw IOException("连接中断（$done/$total）")
                }
            }
        } finally {
            c.disconnect()
        }
    }

    /** The release's published sha256, or null when no mirror serves it. */
    private fun fetchSha256(): String? {
        for (mirror in MIRRORS) {
            val text = runCatching {
                val c = open(url(mirror) + ".sha256", 0)
                try { if (c.responseCode == 200) c.inputStream.bufferedReader().readText() else null } finally { c.disconnect() }
            }.getOrNull() ?: continue
            val hex = Regex("[0-9a-fA-F]{64}").find(text)?.value
            if (hex != null) return hex
        }
        return null
    }

    fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = input.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
