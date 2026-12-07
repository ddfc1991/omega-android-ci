/*
 * 移植自 Harkbox com.hark.multi.Linux（com.harkbox.multi2）
 * 三发行版（Debian 13 / Ubuntu 24.04 / Alpine）一键安装 + PRoot 启动。
 *
 * 还原依据：com.hark.multi.Linux 全部方法 dalvik 字节码（androguard dump）。
 * 功能等价翻译：下载（HTTP+进度）、自包含 POSIX tar 解压（GNU longname/longlink、
 * PAX 扩展头、symlink/hardlink/目录）、发行版初始化（resolv.conf/hosts/group/镜像源/PS1）、
 * 安装编排（busy 标记 + 后台线程 + 多镜像回退）、installed/.ok 状态。
 *
 * [omegabot 1.0.10] Downloads go to a cache file first (HTTP Range resume, sha256 from the
 * mirror's SHA256SUMS / yaml / proot-distro plugin), then extract; mirrors are tried in order and
 * each failure is reported as "host：HTTP 403" etc. UA is a non-browser string (TUNA 403s
 * browser-like UAs). Debian/Ubuntu fall back to proot-distro release assets on GitHub (direct +
 * ghfast.top / gh-proxy.com, sha256-checked), stripped of their top-level directory.
 *
 * 与 Harkbox 的差异（有意的简化/修正）：
 *  - 进度/忙标记与 Harkbox 一致使用进程内 HashMap（Harkbox 并未用 SharedPreferences
 *    持久化 progress/busy；安装完成状态由 <dir>/.ok 文件持久化）。
 *  - Debian rootfs 为 .tar.xz，需 org.tukaani.xz.XZInputStream（Harkbox 用的同款第三方
 *    XZ 解压库）。本文件不引入编译期依赖：用反射加载，缺库时抛出带说明的 IOException。
 *    部署时在 Mibot 的 build.gradle 加入 org.tukaani:xz 即可启用 Debian 安装。
 *  - tar 内 "50 个文件" 下限校验、MB 显示（counting.n >> 20）等与原始逻辑一致。
 */
package com.openminis.app.mibot.sandbox

import android.content.Context
import android.os.Process
import android.system.Os
import android.system.OsConstants
import java.io.BufferedInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.ArrayList
import java.util.HashMap
import java.util.regex.Pattern
import java.util.zip.GZIPInputStream

/**
 * Linux 沙箱发行版安装器（自包含移植，无第三方编译期依赖）。
 *
 * 用法示例：
 * ```
 * LinuxDistros.install(context, "debian") { progress -> ... }   // 0f..1f
 * LinuxDistros.installWithMessage(context, "ubuntu") { msg -> ... } // Harkbox Cb 语义
 * val ok = LinuxDistros.installed(context, "alpine")
 * val proc = LinuxDistros.start(context, "debian", 80, 40)       // 交互式终端
 * ```
 */
object LinuxDistros {

    /** 发行版描述。id 为稳定标识（debian/ubuntu/alpine）。 */
    data class Distro(
        val id: String,
        val name: String,
        val desc: String,
        val size: String,
        val shell: String
    )

    /** 三发行版配置（与 Harkbox <clinit> 完全一致）。 */
    val ALL: List<Distro> = listOf(
        Distro(id = "debian", name = "Debian 13", desc = "最稳，软件最全", size = "约 90 MB", shell = "/bin/bash"),
        Distro(id = "ubuntu", name = "Ubuntu 24.04", desc = "教程最多，最常用", size = "约 30 MB", shell = "/bin/bash"),
        Distro(id = "alpine", name = "Alpine", desc = "极小极快，apk 装软件", size = "约 4 MB", shell = "/bin/sh")
    )

    /** 安装进度/状态消息（进程内）。 */
    private val progress = HashMap<String, String>()

    /** 该发行版是否正在安装。 */
    private val busy = HashMap<String, Boolean>()

    // ---------------------------------------------------------------------
    // 目录与状态
    // ---------------------------------------------------------------------

    /** 根目录：<filesDir>/linux */
    fun base(ctx: Context): File = File(ctx.filesDir, "linux")

    /** 发行版目录：<filesDir>/linux/<id> */
    fun dir(ctx: Context, id: String): File = File(base(ctx), id)

    /** rootfs 目录：<filesDir>/linux/<id>/rootfs */
    fun rootfs(ctx: Context, id: String): File = File(dir(ctx, id), "rootfs")

    /** 按 id 查找发行版。 */
    fun find(id: String): Distro? = ALL.firstOrNull { it.id == id }

    /** 当前进度状态字符串（progress 映射；空串表示空闲）。 */
    fun state(id: String): String = synchronized(progress) { progress[id] ?: "" }

    /** 该发行版是否正在安装。 */
    fun isBusy(id: String): Boolean = synchronized(busy) { busy[id] == true }

    /** 是否已安装完成（由 <dir>/.ok 标记文件判定，持久化）。 */
    fun installed(ctx: Context, id: String): Boolean = File(dir(ctx, id), ".ok").exists()

    private fun set(id: String, msg: String, cb: (String) -> Unit) {
        synchronized(progress) { progress[id] = msg }
        if (id.isNotEmpty()) _live.value = _live.value + (id to msg)
        runCatching { cb(msg) }
    }

    // ---------------------------------------------------------------------
    // 安装编排
    // ---------------------------------------------------------------------

    /**
     * [omegabot 1.0.10] Live install message per distro for Compose ("" = idle / done,
     * "安装失败：…" = failed). Mirrors the in-process [progress] map.
     */
    private val _live = kotlinx.coroutines.flow.MutableStateFlow<Map<String, String>>(emptyMap())
    val live: kotlinx.coroutines.flow.StateFlow<Map<String, String>> get() = _live

    /** [omegabot 1.0.10] Non-browser UA: TUNA answers 403 to browser-looking UAs ("Mozilla/5.0 …"). */
    val USER_AGENT: String = "OmegaBot/" + runCatching { com.openminis.app.BuildConfig.VERSION_NAME }.getOrDefault("1") + " (Linux; Android) proot-rootfs"

    /**
     * 一键安装（任务要求的签名）。progress 为 0f..1f 进度；消息内部转换为进度。
     */
    fun install(ctx: Context, id: String, progress: (Float) -> Unit = {}) {
        installInternal(ctx, id) { msg -> progress(messageToProgress(msg)) }
    }

    /**
     * 一键安装（Harkbox Cb 等价）。onMessage 收到进度文案，
     * 例如 "下载中 45% · 12.3/35.4 MB · mirrors.tuna.tsinghua.edu.cn"。
     */
    fun installWithMessage(ctx: Context, id: String, onMessage: (String) -> Unit = {}) {
        installInternal(ctx, id, onMessage)
    }

    /**
     * [omegabot 1.0.10] Install and wait (plugins that ask for this distro). Returns null on
     * success, else the error text. Joins an install that is already running.
     */
    suspend fun installBlocking(ctx: Context, id: String, onMessage: (String) -> Unit = {}): String? {
        if (installed(ctx, id)) return null
        if (!isBusy(id)) installInternal(ctx, id, onMessage)
        var last = ""
        while (true) {
            kotlinx.coroutines.delay(500)
            val st = state(id)
            if (st != last) { last = st; if (st.isNotEmpty()) onMessage(st) }
            if (!isBusy(id)) break
        }
        return if (installed(ctx, id)) null else state(id).ifBlank { "安装失败" }
    }

    /** 消息 → 0f..1f 进度（粗粒度映射）。 */
    private fun messageToProgress(msg: String): Float = when {
        msg.startsWith("安装失败") -> 0f
        msg.contains('%') -> {
            val p = (msg.substringBefore('%').trim().substringAfterLast(' ').toFloatOrNull() ?: 0f) / 100f
            if (msg.startsWith("解压")) 0.6f + p * 0.38f else p * 0.6f
        }
        msg.contains(" MB") -> 0.5f
        msg.contains("最后设置") -> 0.99f
        msg.isEmpty() -> 1f
        else -> 0f
    }

    /** One download candidate: URL, expected sha256 (null = mirror publishes none), leading path components to drop. */
    data class Candidate(val url: String, val sha256: String?, val strip: Int = 0) {
        val host: String get() = runCatching { URL(url).host }.getOrDefault(url)
    }

    /** A mirror that turns into a [Candidate] list when asked (directory listing / checksum file). */
    class Mirror(val label: String, val resolve: () -> List<Candidate>)

    private class HttpStatus(val code: Int, url: String) : IOException("HTTP $code（${runCatching { URL(url).host }.getOrDefault(url)}）")

    private fun installInternal(ctx: Context, id: String, onMessage: (String) -> Unit) {
        synchronized(busy) {
            if (busy[id] == true) return
            busy[id] = true
        }
        Thread {
            try {
                val app = ctx.applicationContext
                val d = dir(app, id)
                set(id, "正在找下载地址…", onMessage)
                val mirrors = mirrors(id)
                if (mirrors.isEmpty()) throw IOException("未知发行版：$id")
                if (d.exists()) deleteTree(d)
                val root = rootfs(app, id)
                root.mkdirs()
                val errors = ArrayList<String>()
                val tried = HashSet<String>()
                var ok = false
                loop@ for (m in mirrors) {
                    val cands = try {
                        m.resolve()
                    } catch (e: Exception) {
                        errors.add("${m.label}：${e.message ?: e.javaClass.simpleName}")
                        android.util.Log.w(TAG, "mirror ${m.label} unresolved: ${e.message}")
                        continue
                    }
                    if (cands.isEmpty()) { errors.add("${m.label}：没有找到镜像文件"); continue }
                    for (c in cands) {
                        if (!tried.add(c.url)) continue
                        try {
                            val file = fetch(app, id, c, onMessage)
                            set(id, "解压中 0% · ${c.host}", onMessage)
                            extract(file, root, id, c, onMessage)
                            set(id, "正在做最后设置…", onMessage)
                            setup(app, id, root)
                            FileOutputStream(File(d, ".ok")).use { }
                            File(d, ".source").writeText(c.url + "\n")
                            file.delete()
                            set(id, "", onMessage)
                            ok = true
                            break@loop
                        } catch (e: Exception) {
                            val why = e.message ?: e.javaClass.simpleName
                            errors.add("${c.host}：$why")
                            android.util.Log.w(TAG, "candidate ${c.url} failed: $why")
                            // 单个镜像失败：清掉半成品，尝试下一个镜像（已校验的下载缓存保留以便续传）
                            deleteTree(root)
                            root.mkdirs()
                        }
                    }
                }
                if (!ok) throw IOException("所有镜像都失败 —— " + errors.joinToString("；").take(900))
            } catch (e: Exception) {
                set(id, "安装失败：" + (e.message ?: ""), onMessage)
            } finally {
                synchronized(busy) { busy[id] = false }
            }
        }.start()
    }

    /** [omegabot 1.0.10] Delete an installed distro (rootfs + markers); the download cache too. */
    fun remove(ctx: Context, id: String): Boolean {
        if (isBusy(id)) return false
        deleteTree(dir(ctx.applicationContext, id))
        synchronized(progress) { progress.remove(id) }
        _live.value = _live.value - id
        return true
    }

    // ---------------------------------------------------------------------
    // 下载地址（镜像列表，按顺序尝试）
    // ---------------------------------------------------------------------

    private const val TAG = "LinuxDistros"

    /** GitHub proot-distro release assets (termux, v4 format: one top-level dir → strip 1) with published sha256. */
    private const val PD_DEBIAN = "termux/proot-distro/releases/download/v4.26.0/debian-trixie-aarch64-pd-v4.26.0.tar.xz"
    private const val PD_DEBIAN_SHA = "cda75346f2c9e09e8a802665745b5a7e2bd6d8584dbf1c86c8c57ef54c4e2d3c"
    private const val PD_UBUNTU = "termux/proot-distro/releases/download/v4.17.3/ubuntu-noble-aarch64-pd-v4.17.3.tar.xz"
    private const val PD_UBUNTU_SHA = "81ac0fb0d16ded12ab11cede62f67b875ff56f9fa1aa9eb786415c3ec5c477d2"

    /** GitHub download hosts tried in order (direct, then two CN proxies; sha256 guards the proxies). */
    private val GH = listOf("https://github.com/", "https://ghfast.top/https://github.com/", "https://gh-proxy.com/https://github.com/")

    private val LXC = listOf(
        "https://mirrors.tuna.tsinghua.edu.cn/lxc-images",
        "https://mirrors.cernet.edu.cn/lxc-images",
        "https://images.linuxcontainers.org",
    )

    /**
     * [omegabot 1.0.10] Mirrors for a distro, in the order they are tried. Each resolves lazily
     * (one mirror's 403/404 never stops the rest — before 1.0.10 the first failing directory
     * listing aborted the whole install with "HTTP 403").
     */
    fun mirrors(id: String): List<Mirror> = when (id) {
        "alpine" -> listOf(
            "https://mirrors.tuna.tsinghua.edu.cn/alpine",
            "https://mirrors.ustc.edu.cn/alpine",
            "https://dl-cdn.alpinelinux.org/alpine",
        ).map { p ->
            Mirror(hostOf(p)) {
                val base = "$p/latest-stable/releases/aarch64/"
                val yaml = get(base + "latest-releases.yaml")
                val m = Pattern.compile("file:\\s*(alpine-minirootfs-[0-9.]+-aarch64\\.tar\\.gz)[\\s\\S]*?sha256:\\s*([0-9a-f]{64})").matcher(yaml)
                if (m.find()) listOf(Candidate(base + m.group(1), m.group(2)))
                else listOfNotNull(last(yaml, "alpine-minirootfs-[0-9.]+-aarch64\\.tar\\.gz")?.let { Candidate(base + it, null) })
            }
        }
        "debian" -> LXC.map { lxcMirror(it, "debian/trixie") } + GH.map { g -> Mirror(hostOf(g)) { listOf(Candidate(g + PD_DEBIAN, PD_DEBIAN_SHA, 1)) } }
        "ubuntu" -> listOf(
            "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-cdimage",
            "https://mirrors.aliyun.com/ubuntu-cdimage",
            "https://mirrors.ustc.edu.cn/ubuntu-cdimage",
            "https://cdimage.ubuntu.com",
        ).map { p ->
            Mirror(hostOf(p)) {
                val base = "$p/ubuntu-base/releases/24.04/release/"
                val sums = get(base + "SHA256SUMS")
                val m = Pattern.compile("([0-9a-f]{64})\\s+\\*?(ubuntu-base-24\\.04(?:\\.([0-9]+))?-base-arm64\\.tar\\.gz)").matcher(sums)
                var best: Candidate? = null; var bestPt = -1
                while (m.find()) {
                    val pt = m.group(3)?.toIntOrNull() ?: 0
                    if (pt > bestPt) { bestPt = pt; best = Candidate(base + m.group(2), m.group(1)) }
                }
                listOfNotNull(best)
            }
        } + LXC.map { lxcMirror(it, "ubuntu/noble") } + GH.map { g -> Mirror(hostOf(g)) { listOf(Candidate(g + PD_UBUNTU, PD_UBUNTU_SHA, 1)) } }
        else -> emptyList()
    }

    /**
     * LXC image server: newest build directories first (a mirror can list today's directory before
     * its files have synced — TUNA did on 2026-12-06), each taken only when its SHA256SUMS exists.
     */
    private fun lxcMirror(prefix: String, path: String) = Mirror(hostOf(prefix)) {
        val dirUrl = "$prefix/images/$path/arm64/default/"
        val listing = get(dirUrl)
        val m = Pattern.compile("20[0-9]{6}_[0-9]{2}(?::|%3A|%3a)[0-9]{2}").matcher(listing)
        val stamps = java.util.TreeSet<String>()
        while (m.find()) stamps.add(m.group().replace("%3A", ":").replace("%3a", ":"))
        val out = ArrayList<Candidate>()
        for (st in stamps.descendingSet().take(3)) {
            val sums = try { get("$dirUrl$st/SHA256SUMS") } catch (e: Exception) { continue }
            val h = Pattern.compile("([0-9a-f]{64})\\s+\\*?rootfs\\.tar\\.xz").matcher(sums)
            if (h.find()) out.add(Candidate("$dirUrl$st/rootfs.tar.xz", h.group(1)))
        }
        if (out.isEmpty()) throw IOException("没有完整的镜像目录")
        out
    }

    private fun hostOf(u: String): String = runCatching { URL(u).host }.getOrDefault(u)

    /** Legacy flat URL list (first candidate of each mirror). Network calls; never throws. */
    fun urls(id: String): List<String> = mirrors(id).mapNotNull { m -> runCatching { m.resolve().firstOrNull()?.url }.getOrNull() }

    /**
     * 取 text 中正则 regex 的"最大"匹配（字典序最大 = 最新版本/时间戳）。
     * 等价 Harkbox Linux.last()。
     */
    private fun last(text: String, regex: String): String? {
        val m = Pattern.compile(regex).matcher(text)
        var best: String? = null
        while (m.find()) {
            val g = m.group()
            if (best == null || g.compareTo(best) > 0) best = g
        }
        return best
    }

    private fun open(url: String, connectMs: Int = 10000, readMs: Int = 20000): HttpURLConnection {
        val conn = URL(url).openConnection() as HttpURLConnection
        conn.setRequestProperty("User-Agent", USER_AGENT)
        conn.setRequestProperty("Accept-Encoding", "identity")
        conn.connectTimeout = connectMs
        conn.readTimeout = readMs
        conn.instanceFollowRedirects = true
        return conn
    }

    /** GET 并返回 UTF-8 文本（跟随重定向；非 200 抛 HttpStatus）。 */
    private fun get(url: String): String {
        val conn = open(url)
        try {
            val code = conn.responseCode
            if (code != 200) throw HttpStatus(code, url)
            return conn.inputStream.use { String(it.readBytes(), Charsets.UTF_8) }
        } finally { conn.disconnect() }
    }

    /**
     * [omegabot 1.0.10] Self-check: resolve every mirror and probe the first byte of each
     * candidate. One line per mirror: "host 206 url" or "host ERR why". Network; call off main.
     */
    fun probe(id: String): List<String> = mirrors(id).map { m ->
        try {
            val c = m.resolve().firstOrNull() ?: return@map "${m.label} ERR 没有候选"
            val conn = open(c.url)
            conn.setRequestProperty("Range", "bytes=0-0")
            val code = try { conn.responseCode } finally { conn.disconnect() }
            "${m.label} $code ${c.url}" + if (c.sha256 != null) " sha256=${c.sha256.take(12)}…" else ""
        } catch (e: Exception) {
            "${m.label} ERR ${e.message ?: e.javaClass.simpleName}"
        }
    }

    // ---------------------------------------------------------------------
    // 下载（可续传）+ 校验 + 解压
    // ---------------------------------------------------------------------

    private fun cacheFile(ctx: Context, id: String, c: Candidate): File {
        val key = c.sha256 ?: Integer.toHexString(c.url.hashCode())
        return File(File(base(ctx), "cache"), "$id-$key.part").apply { parentFile?.mkdirs() }
    }

    /**
     * Download [c] into the cache with HTTP Range resume (3 attempts, a verified file is reused —
     * the same image on two LXC mirrors shares one cache file), then check sha256.
     */
    private fun fetch(ctx: Context, id: String, c: Candidate, cb: (String) -> Unit): File {
        val dest = cacheFile(ctx, id, c)
        val host = c.host
        var attempt = 0
        while (true) {
            val have = if (dest.exists()) dest.length() else 0L
            val conn = open(c.url, 15000, 30000)
            if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
            try {
                val code = conn.responseCode
                if (code == 416 && have > 0) { conn.disconnect(); break } // already complete
                if (code != 200 && code != 206) throw HttpStatus(code, c.url)
                val append = code == 206 && have > 0
                val total = if (code == 206) {
                    conn.getHeaderField("Content-Range")?.substringAfterLast('/')?.trim()?.toLongOrNull() ?: -1L
                } else conn.contentLengthLong
                if (total > 0) {
                    val free = runCatching { android.os.StatFs(base(ctx).apply { mkdirs() }.path).availableBytes }.getOrDefault(Long.MAX_VALUE)
                    if (free < total * 4) throw IOException("手机空间不足（需要约 ${(total * 4) shr 20} MB，剩 ${free shr 20} MB）")
                }
                var done = if (append) have else 0L
                FileOutputStream(dest, append).use { out ->
                    conn.inputStream.use { ins ->
                        val buf = ByteArray(65536)
                        var lastUpdate = 0L
                        while (true) {
                            val n = ins.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            done += n
                            val now = System.currentTimeMillis()
                            if (now - lastUpdate >= 400) {
                                lastUpdate = now
                                val mb = String.format(java.util.Locale.US, "%.1f", done / 1048576.0)
                                set(id, if (total > 0) "下载中 ${done * 100 / total}% · $mb/${String.format(java.util.Locale.US, "%.1f", total / 1048576.0)} MB · $host"
                                        else "下载中 $mb MB · $host", cb)
                            }
                        }
                    }
                }
                if (total > 0 && dest.length() < total) throw java.io.EOFException("下载中断（${dest.length()}/$total）")
                break
            } catch (e: HttpStatus) {
                throw e
            } catch (e: IOException) {
                if (e.message?.startsWith("手机空间不足") == true) throw e
                attempt++
                if (attempt >= 3) throw IOException("下载失败（重试 3 次）：${e.message}")
                set(id, "网络中断，正在续传（第 ${attempt + 1} 次）· $host", cb)
                Thread.sleep(1500L * attempt)
            } finally {
                conn.disconnect()
            }
        }
        if (c.sha256 != null) {
            set(id, "正在校验 sha256 · $host", cb)
            val got = sha256(dest)
            if (!got.equals(c.sha256, ignoreCase = true)) {
                dest.delete()
                throw IOException("sha256 校验失败（期望 ${c.sha256.take(12)}…，实际 ${got.take(12)}…）")
            }
        }
        return dest
    }

    private fun sha256(f: File): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        FileInputStream(f).use { ins ->
            val buf = ByteArray(65536)
            while (true) { val n = ins.read(buf); if (n <= 0) break; md.update(buf, 0, n) }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    /** Extract a downloaded archive (xz or gzip by magic bytes) into [root]. */
    private fun extract(file: File, root: File, id: String, c: Candidate, cb: (String) -> Unit) {
        val total = file.length()
        val counting = Counting(BufferedInputStream(FileInputStream(file), 65536))
        val stream = openDecompressor(counting, file)
        try {
            untar(BufferedInputStream(stream, 65536), root, id, cb, counting, total, c.host, c.strip)
        } finally {
            runCatching { stream.close() }
        }
    }

    /**
     * HTTP 下载并解压到 file（rootfs 目录）。保留旧签名：先下载到缓存再解压。
     */
    fun download(url: String, file: File, id: String, cb: (String) -> Unit = {}) {
        val tmp = File(file.parentFile ?: file, ".dl-${Integer.toHexString(url.hashCode())}.part")
        val conn = open(url, 15000, 30000)
        try {
            if (conn.responseCode != 200) throw HttpStatus(conn.responseCode, url)
            FileOutputStream(tmp).use { o -> conn.inputStream.use { it.copyTo(o, 65536) } }
        } finally { conn.disconnect() }
        try { extract(tmp, file, id, Candidate(url, null), cb) } finally { tmp.delete() }
    }

    /**
     * 便捷下载：解压到 file，进度 0f..1f（不绑定发行版 id/状态）。
     * 完整安装请用 [install]。
     */
    fun download(url: String, file: File, progress: (Float) -> Unit = {}) {
        download(url, file, "", { msg -> progress(messageToProgress(msg)) })
    }

    /** xz (FD 37 7A 58 5A 00) → org.tukaani.xz; gzip (1F 8B) → GZIPInputStream; else plain tar. */
    private fun openDecompressor(raw: InputStream, file: File): InputStream {
        val head = ByteArray(6)
        FileInputStream(file).use { it.read(head) }
        val xz = (head[0].toInt() and 0xff) == 0xFD && head[1] == '7'.code.toByte() && head[2] == 'z'.code.toByte()
        val gz = (head[0].toInt() and 0xff) == 0x1F && (head[1].toInt() and 0xff) == 0x8B
        if (gz) return GZIPInputStream(raw, 65536)
        if (!xz) return raw
        return try {
            val cls = Class.forName("org.tukaani.xz.XZInputStream")
            cls.getConstructor(InputStream::class.java).newInstance(raw) as InputStream
        } catch (e: Exception) {
            throw IOException("需要 XZ 解压库 org.tukaani.xz：${e.message}")
        }
    }

    /** 自包含 POSIX tar 解压（等价 Harkbox untar()，含 GNU 'L'/'K'、PAX 'x'、硬/软链接、目录延迟 chmod）。 */
    private fun untar(
        input: InputStream,
        dir: File,
        id: String,
        cb: (String) -> Unit,
        counting: Counting,
        total: Long,
        host: String,
        strip: Int = 0
    ) {
        val header = ByteArray(512)
        val links = ArrayList<Array<String>>()   // 硬链接 [安全目标, 安全路径]
        val dirs = ArrayList<Array<Any>>()        // 目录 [File, mode]
        var count = 0
        var lastUpdate = 0L
        var linkname = ""    // 头 linkname
        var longname = ""    // GNU 'L'
        var longlink = ""    // GNU 'K'
        var paxPath: String? = null
        var paxLink: String? = null
        var paxSize: Long? = null

        while (true) {
            readFully(input, header, 512)
            if (header[0].toInt() == 0) break   // 归档结束（连续零块）

            var hName = str(header, 0, 100)
            val mode = octal(header, 100, 8).toInt()
            val size = paxSize?.takeIf { header[156].toInt().toChar() !in charArrayOf('x', 'g', 'L', 'K') } ?: octal(header, 124, 12)
            val typeflag = header[156].toInt().toChar()
            linkname = str(header, 157, 100)
            if (str(header, 257, 5) == "ustar") {
                val prefix = str(header, 345, 155)
                if (prefix.isNotEmpty()) hName = "$prefix/$hName"
            }

            when (typeflag) {
                'L' -> { // GNU long name
                    longname = str(readData(input, size), 0, size.toInt())
                    continue
                }
                'K' -> { // GNU long link
                    longlink = str(readData(input, size), 0, size.toInt())
                    continue
                }
                'x' -> { // PAX 扩展头：解析 path/linkpath
                    parsePax(readData(input, size)) { k, v ->
                        if (k == "path") paxPath = v
                        if (k == "linkpath") paxLink = v
                        if (k == "size") paxSize = v.trim().toLongOrNull()
                    }
                    continue
                }
                'g' -> { // PAX 全局头：跳过
                    skip(input, roundUp(size))
                    continue
                }
            }

            val entryName = paxPath ?: if (longname.isNotEmpty()) longname else hName
            val entryLink = paxLink ?: if (longlink.isNotEmpty()) longlink else linkname
            paxPath = null; paxLink = null; paxSize = null; longname = ""; longlink = ""

            // [omegabot 1.0.10] proot-distro tarballs wrap the rootfs in one top-level directory.
            val safePath = stripped(safe(entryName), strip)
            val f = if (safePath == null) null else File(dir, safePath)
            if (f != null) f.parentFile?.mkdirs()

            when (typeflag) {
                '5' -> { // 目录
                    if (f != null) {
                        f.mkdirs()
                        dirs.add(arrayOf(f, mode))
                    }
                    skip(input, roundUp(size))
                }
                '2' -> { // 符号链接
                    if (f != null) {
                        rm(f)
                        Os.symlink(entryLink, f.path)
                    }
                    skip(input, roundUp(size))
                }
                '1' -> { // 硬链接：延迟到末尾统一处理
                    val target = stripped(safe(entryLink), strip)
                    if (safePath != null && target != null) links.add(arrayOf(target, safePath))
                    skip(input, roundUp(size))
                }
                '0', '\u0000', '7' -> { // 普通文件
                    if (f == null) {
                        skip(input, roundUp(size))
                    } else {
                        rm(f)
                        val out = FileOutputStream(f)
                        var remaining = size
                        val buf = ByteArray(65536)
                        while (remaining > 0) {
                            val n = input.read(buf, 0, minOf(65536L, remaining).toInt())
                            if (n < 0) throw IOException("文件不完整")
                            out.write(buf, 0, n)
                            remaining -= n
                        }
                        out.close()
                        Os.chmod(f.path, (mode and 0x1FF) or 0x180) // (mode & 0o777) | 0o600
                        skip(input, pad(size))
                    }
                }
                else -> skip(input, roundUp(size)) // 其他类型（char/block/fifo 等）跳过
            }

            count++
            val now = System.currentTimeMillis()
            if (now - lastUpdate >= 400) {
                val prog = if (total > 0) "${counting.n * 100 / total}%" else "${counting.n shr 20} MB"
                set(id, "解压中 $prog · $count 个文件 · $host", cb)
                lastUpdate = now
            }
        }

        // 处理延迟的硬链接：优先 link，失败则复制内容并继承源模式
        for (link in links) {
            val src = File(dir, link[0])
            val dst = File(dir, link[1])
            try {
                rm(dst)
                Os.link(src.path, dst.path)
            } catch (e: Exception) {
                rm(dst)
                FileInputStream(src).use { ins ->
                    FileOutputStream(dst).use { outs ->
                        val buf = ByteArray(65536)
                        while (true) {
                            val n = ins.read(buf)
                            if (n <= 0) break
                            outs.write(buf, 0, n)
                        }
                    }
                }
                Os.chmod(dst.path, Os.stat(src.path).st_mode and 0x1FF)
            }
        }
        // 目录权限延迟设置：mode & 0o777 | 0o700
        for (d in dirs) {
            val f = d[0] as File
            val m = d[1] as Int
            Os.chmod(f.path, (m and 0x1FF) or 0x1C0)
        }
        if (count < 50) throw IOException("下载的文件不对（只有 $count 个）")
    }

    /**
     * 便捷解压：把 tar 流解压到 dir（无进度上报，无 id/状态绑定）。
     * 完整安装请用 [install]。
     */
    fun untar(input: InputStream, dir: File) {
        untar(input, dir, "", {}, Counting(input), -1L, "")
    }

    /** Drop [n] leading components ("debian-trixie-aarch64/usr/bin" → "usr/bin"); null when nothing is left. */
    private fun stripped(path: String?, n: Int): String? {
        if (path == null || n <= 0) return path
        val parts = path.split('/')
        if (parts.size <= n) return null
        return parts.drop(n).joinToString("/").ifEmpty { null }
    }

    /** PAX 记录解析："LEN key=value\n" 序列。 */
    private fun parsePax(data: ByteArray, on: (String, String) -> Unit) {
        val s = String(data, Charsets.UTF_8)
        var i = 0
        while (i < s.length) {
            var j = i
            while (j < s.length && s[j] != ' ') j++
            if (j >= s.length) break
            val len = s.substring(i, j).toIntOrNull() ?: break
            val end = minOf(i + len, s.length)
            val record = s.substring(j + 1, end).trimEnd('\n', '\r')
            val eq = record.indexOf('=')
            if (eq > 0) on(record.substring(0, eq), record.substring(eq + 1))
            if (end <= i) break
            i = end
        }
    }

    private fun roundUp(size: Long): Long = (size + 511) / 512 * 512

    private fun pad(size: Long): Long = (512 - size % 512) % 512

    /** 过滤/规范化归档路径；不安全（..、空、.）返回 null。 */
    private fun safe(name: String): String? {
        var s = name
        if (s.startsWith("./")) s = s.substring(2)
        if (s.startsWith("/")) s = s.substring(1)
        if (s == ".") return null
        if (s.isEmpty()) return null
        if (s.split("/").any { it == ".." }) return null
        if (s.endsWith("/")) s = s.substring(0, s.length - 1)
        return s
    }

    // ---------------------------------------------------------------------
    // 发行版初始化（首启修复）
    // ---------------------------------------------------------------------

    /** apt mirrors probed in order at first boot; the first that answers wins. */
    private val DEBIAN_APT = listOf(
        "https://mirrors.aliyun.com" to "https://mirrors.aliyun.com",
        "https://mirrors.tuna.tsinghua.edu.cn" to "https://mirrors.tuna.tsinghua.edu.cn",
        "https://mirrors.ustc.edu.cn" to "https://mirrors.ustc.edu.cn",
        "http://deb.debian.org" to "http://security.debian.org",
    )
    private val UBUNTU_APT = listOf(
        "https://mirrors.aliyun.com/ubuntu-ports",
        "https://mirrors.tuna.tsinghua.edu.cn/ubuntu-ports",
        "https://mirrors.ustc.edu.cn/ubuntu-ports",
        "http://ports.ubuntu.com/ubuntu-ports",
    )

    private fun reachable(url: String): Boolean = try {
        val c = open(url, 6000, 8000)
        c.setRequestProperty("Range", "bytes=0-0")
        try { c.responseCode in 200..299 } finally { c.disconnect() }
    } catch (e: Exception) { false }

    private fun codename(dir: File, fallback: String): String =
        read(File(dir, "etc/os-release"))?.lineSequence()?.firstOrNull { it.startsWith("VERSION_CODENAME=") }
            ?.substringAfter('=')?.trim('"', ' ')?.ifBlank { null } ?: fallback

    /** 解压完成后初始化 rootfs：DNS、hosts、tmp/root 权限、group 补充、可达的 apt 镜像源、PS1 欢迎。 */
    private fun setup(ctx: Context, id: String, dir: File) {
        write(File(dir, "etc/resolv.conf"), "nameserver 223.5.5.5\nnameserver 119.29.29.29\nnameserver 8.8.8.8\n")
        write(File(dir, "etc/hosts"), "127.0.0.1 localhost\n::1 localhost ip6-localhost\n")
        val tmp = File(dir, "tmp")
        tmp.mkdirs()
        Os.chmod(tmp.path, 0x3FF) // 0o1777
        File(dir, "root").mkdirs()
        File(dir, "dev/shm").mkdirs()

        // 把 app 的 supplementary groups / uid 写进 etc/group，避免 rootfs 内权限问题
        val status = read(File("/proc/self/status"))
        val groupFile = File(dir, "etc/group")
        val group = read(groupFile)
        if (status != null && group != null) {
            val m = Pattern.compile("Groups:\\s*([0-9 ]*)").matcher(status)
            if (m.find()) {
                val sb = StringBuilder()
                for (gid in m.group(1).trim().split(Regex("\\s+"))) {
                    if (gid.isEmpty()) continue
                    if (!group.contains(":$gid:")) {
                        sb.append("aid_").append(gid).append(":x:").append(gid).append(":root\n")
                    }
                }
                val uid = Process.myUid().toString()
                if (!group.contains(":$uid:")) {
                    sb.append("aid_app:x:").append(uid).append(":root\n")
                }
                if (sb.isNotEmpty()) {
                    val sep = if (group.endsWith("\n")) "" else "\n"
                    write(groupFile, group + sep + sb.toString())
                }
            }
        }

        when (id) {
            "alpine" -> {
                val repo = File(dir, "etc/apk/repositories")
                val pick = listOf("https://mirrors.tuna.tsinghua.edu.cn", "https://mirrors.ustc.edu.cn")
                    .firstOrNull { reachable("$it/alpine/latest-stable/main/aarch64/APKINDEX.tar.gz") }
                if (pick != null) replaceIn(repo, "https://dl-cdn.alpinelinux.org", pick)
            }
            "debian" -> {
                aptCommon(dir)
                val suite = codename(dir, "trixie")
                val (m, sec) = DEBIAN_APT.firstOrNull { reachable("${it.first}/debian/dists/$suite/Release") } ?: DEBIAN_APT.last()
                val comps = "main contrib non-free non-free-firmware"
                val key = "/usr/share/keyrings/debian-archive-keyring.gpg"
                write(File(dir, "etc/apt/sources.list.d/debian.sources"),
                    "Types: deb\nURIs: $m/debian\nSuites: $suite $suite-updates\nComponents: $comps\nSigned-By: $key\n\n" +
                    "Types: deb\nURIs: $sec/debian-security\nSuites: $suite-security\nComponents: $comps\nSigned-By: $key\n")
                write(File(dir, "etc/apt/sources.list"), "# OmegaBot: see sources.list.d/debian.sources\n")
            }
            "ubuntu" -> {
                aptCommon(dir)
                val suite = codename(dir, "noble")
                val m = UBUNTU_APT.firstOrNull { reachable("$it/dists/$suite/Release") } ?: UBUNTU_APT.last()
                write(File(dir, "etc/apt/sources.list.d/ubuntu.sources"),
                    "Types: deb\nURIs: $m\nSuites: $suite $suite-updates $suite-backports $suite-security\n" +
                    "Components: main restricted universe multiverse\nSigned-By: /usr/share/keyrings/ubuntu-archive-keyring.gpg\n")
                write(File(dir, "etc/apt/sources.list"), "# OmegaBot: see sources.list.d/ubuntu.sources\n")
            }
        }

        val profile = buildString {
            append("export TERM=dumb\n")
            append("export LANG=C.UTF-8\n")
            append("export PS1='\\u@").append(id).append(":\\w\\$ '\n")
        }
        rm(File(dir, "etc/profile.d/hark.sh"))
        write(File(dir, "etc/profile.d/omega.sh"), profile + omegaEnv112(dir))
        // [omegabot 1.0.12] pip / pip3 / go shims (install on first use) in every distro, like the Alpine sandbox.
        runCatching { com.omegabot.core.OmegaSandboxTools.installShims(File(dir, "usr/local/bin").apply { mkdirs() }) }
    }

    /** [omegabot 1.0.12] IANA TZ (+ /etc/timezone, /etc/localtime when tzdata is there) and Go paths for a distro shell. */
    private fun omegaEnv112(dir: File): String = buildString {
        val z = com.omegabot.core.OmegaSandboxTools.applyTimezone(dir)
        if (z != null) append("export TZ='").append(z).append("'\n")
        append("export GOPATH=/root/go\n")
        append("case \":${'$'}PATH:\" in *:/root/go/bin:*) ;; *) export PATH=\"${'$'}PATH:/root/go/bin:/usr/local/go/bin:/usr/lib/go/bin\" ;; esac\n")
        append("export PIP_BREAK_SYSTEM_PACKAGES=1\n")
    }

    /** apt under PRoot: no _apt sandbox user, retries, no recommends, no interactive dpkg prompts. */
    private fun aptCommon(dir: File) {
        write(File(dir, "etc/apt/apt.conf.d/01-proot"),
            "APT::Sandbox::User \"root\";\nAcquire::Retries \"3\";\nAPT::Install-Recommends \"false\";\nDpkg::Options { \"--force-confdef\"; \"--force-confold\"; };\n")
        File(dir, "var/lib/dpkg/updates").mkdirs()
        File(dir, "var/cache/apt/archives/partial").mkdirs()
        // termux/lxc images may ship a docker-clean hook that fails under PRoot
        rm(File(dir, "etc/apt/apt.conf.d/docker-clean"))
    }

    // ---------------------------------------------------------------------
    // 命令执行（插件 / 沙箱页）
    // ---------------------------------------------------------------------

    /**
     * [omegabot 1.0.10] Run [cmd] (`/bin/sh -lc`) in distro [id]; returns exit code + merged output
     * (≤ 256 KB kept). Blocking; call off the main thread. Exit 124 = timeout.
     */
    private val refreshed112 = java.util.Collections.synchronizedSet(HashSet<String>())

    fun exec(ctx: Context, id: String, cmd: String, timeoutMs: Long = 60_000): Pair<Int, String> {
        if (!installed(ctx, id)) return 127 to "${find(id)?.name ?: id} 还没安装"
        // [omegabot 1.0.12] distros installed by an earlier build get the pip / go shims too (idempotent)
        if (refreshed112.add(id)) runCatching { com.omegabot.core.OmegaSandboxTools.installShims(File(rootfs(ctx, id), "usr/local/bin").apply { mkdirs() }) }
        val p = builder(ctx.applicationContext, id, 0, 0, cmd).start()
        runCatching { p.outputStream.close() }
        val out = StringBuilder()
        val reader = Thread {
            runCatching {
                p.inputStream.bufferedReader(Charsets.UTF_8).use { r ->
                    val buf = CharArray(8192)
                    while (true) {
                        val n = r.read(buf); if (n < 0) break
                        synchronized(out) { if (out.length < 262_144) out.append(buf, 0, minOf(n, 262_144 - out.length)) }
                    }
                }
            }
        }.apply { isDaemon = true; start() }
        val done = p.waitFor(timeoutMs, java.util.concurrent.TimeUnit.MILLISECONDS)
        if (!done) { p.destroyForcibly(); reader.join(1000); return 124 to synchronized(out) { out.toString() } + "\n（超时）" }
        reader.join(2000)
        return p.exitValue() to synchronized(out) { out.toString() }
    }

    /** [omegabot 1.0.10] Quick health check inside the distro (os-release, arch, package manager, DNS). */
    fun selfCheck(ctx: Context, id: String): Pair<Boolean, String> {
        val (code, out) = exec(ctx, id,
            "head -n 2 /etc/os-release; echo \"arch: \$(uname -m)\"; " +
            "(command -v apt-get >/dev/null && apt-get --version | head -n 1) || (command -v apk >/dev/null && apk --version); " +
            "(getent hosts mirrors.aliyun.com || nslookup mirrors.aliyun.com 2>/dev/null | tail -n 2) | head -n 1; echo OMEGA_OK", 45_000)
        return (code == 0 && out.contains("OMEGA_OK")) to out.replace("OMEGA_OK", "").trim()
    }

    // ---------------------------------------------------------------------
    // PRoot 启动（等价 Harkbox builder()/start()）
    // ---------------------------------------------------------------------

    /**
     * 构造 PRoot 启动命令。
     * @param rows 终端行数（仅 cmd==null 交互式使用）
     * @param cols 终端列数
     * @param cmd  非空表示执行该命令（/bin/sh -lc cmd）；null 表示启动交互式登录 shell。
     */
    fun builder(ctx: Context, id: String, rows: Int, cols: Int, cmd: String?): ProcessBuilder {
        val distro = find(id) ?: throw IllegalArgumentException("未知发行版：$id")
        val nativeLibDir = ctx.applicationInfo.nativeLibraryDir
        val tmp = File(base(ctx), "tmp")
        tmp.mkdirs()
        val root = rootfs(ctx, id)
        val cmdList = ArrayList<String>()

        if (cmd == null) {
            // 交互式终端：需要 pty + proot
            cmdList.add("$nativeLibDir/libpty.so")
            cmdList.add(rows.toString())
            cmdList.add(cols.toString())
            cmdList.add("$nativeLibDir/libproot.so")
        }
        cmdList.add("--kill-on-exit")
        cmdList.add("--link2symlink")
        cmdList.add("-0")
        cmdList.add("-r")
        cmdList.add(root.path)
        cmdList.add("-b"); cmdList.add("/dev")
        cmdList.add("-b"); cmdList.add("/proc")
        cmdList.add("-b"); cmdList.add("/sys")
        cmdList.add("-b"); cmdList.add("/dev/urandom:/dev/random")
        cmdList.add("-b"); cmdList.add("/proc/self/fd:/dev/fd")
        cmdList.add("-b"); cmdList.add("${tmp.path}:/dev/shm")
        if (File("/storage/emulated/0").exists()) {
            cmdList.add("-b"); cmdList.add("/storage/emulated/0:/sdcard")
        }
        cmdList.add("-w"); cmdList.add("/root")
        cmdList.add("/usr/bin/env")
        cmdList.add("-i")
        cmdList.add("HOME=/root")
        cmdList.add("USER=root")
        cmdList.add("TERM=dumb")
        cmdList.add("LANG=C.UTF-8")
        cmdList.add("TMPDIR=/tmp")
        cmdList.add("PATH=/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin")
        if (cmd == null) {
            cmdList.add(distro.shell)
            cmdList.add("-l")
        } else {
            cmdList.add("/bin/sh")
            cmdList.add("-lc")
            cmdList.add(cmd)
        }

        val pb = ProcessBuilder(cmdList)
        pb.redirectErrorStream(true)
        val env = pb.environment()
        env["PROOT_LOADER"] = "$nativeLibDir/libproot-loader.so"
        env["PROOT_LOADER_32"] = "$nativeLibDir/libproot-loader32.so"
        env["PROOT_TMP_DIR"] = tmp.path
        env["LD_LIBRARY_PATH"] = nativeLibDir
        pb.directory(dir(ctx, id))
        return pb
    }

    /** 启动交互式终端（cmd=null → 登录 shell）。 */
    fun start(ctx: Context, id: String, rows: Int, cols: Int): java.lang.Process =
        builder(ctx, id, rows, cols, null).start()

    // ---------------------------------------------------------------------
    // tar 自包含辅助（等价 Harkbox octal/str/readFully/skip/readData）
    // ---------------------------------------------------------------------

    /** 解析 tar 数字字段：优先 base-256，其次 8 进制字符串（跳过前导空格/NUL）。 */
    private fun octal(b: ByteArray, off: Int, len: Int): Long {
        if (off < 0 || off >= b.size || len <= 0) return 0L
        if ((b[off].toInt() and 0x80) != 0) {
            // base-256 编码（GNU 大文件）：忽略首字节符号位，剩余按大端读取
            var r = 0L
            var i = 1
            while (i < len && off + i < b.size) {
                r = (r shl 8) or (b[off + i].toLong() and 0xff)
                i++
            }
            return r
        }
        val end = minOf(off + len, b.size)
        var i = off
        while (i < end && ((b[i].toInt() and 0xff) == 0x20 || (b[i].toInt() and 0xff) == 0)) i++
        var r = 0L
        while (i < end) {
            val c = b[i].toInt() and 0xff
            if (c < 0x30 || c > 0x37) break
            r = r * 8 + (c - 0x30)
            i++
        }
        return r
    }

    /** 从 off 起读 C 字符串（到 NUL 或 end 为止）。 */
    private fun str(b: ByteArray, off: Int, len: Int): String {
        if (off < 0 || off >= b.size) return ""
        val end = minOf(off + len, b.size)
        var i = off
        while (i < end && b[i].toInt() != 0) i++
        return String(b, off, i - off, Charsets.UTF_8)
    }

    /** 完整读取 len 字节，不足抛 IOException("文件不完整")。 */
    private fun readFully(input: InputStream, b: ByteArray, len: Int) {
        var off = 0
        while (off < len) {
            val r = input.read(b, off, len - off)
            if (r < 0) throw IOException("文件不完整")
            off += r
        }
    }

    /** 精确跳过 n 字节，不足抛 IOException("文件不完整")。 */
    private fun skip(input: InputStream, n: Long) {
        var left = n
        val buf = ByteArray(8192)
        while (left > 0) {
            val r = input.read(buf, 0, minOf(8192L, left).toInt())
            if (r < 0) throw IOException("文件不完整")
            left -= r
        }
    }

    /** 读取 size 字节的数据块 + 512 对齐填充。 */
    private fun readData(input: InputStream, size: Long): ByteArray {
        val b = ByteArray(size.toInt())
        readFully(input, b, b.size)
        skip(input, pad(size))
        return b
    }

    /** 统计读取字节数的流（等价 Harkbox Counting）。 */
    private class Counting(input: InputStream) : FilterInputStream(input) {
        var n: Long = 0
            private set
        override fun read(): Int {
            val r = super.read()
            if (r > 0) n += 1
            return r
        }
        override fun read(b: ByteArray, off: Int, len: Int): Int {
            val r = super.read(b, off, len)
            if (r > 0) n += r
            return r
        }
    }

    // ---------------------------------------------------------------------
    // 文件操作（等价 Harkbox rm/deleteTree/write/read/replaceIn）
    // ---------------------------------------------------------------------

    /** 删除文件/目录；不存在或失败回退 file.delete()。 */
    private fun rm(file: File) {
        try {
            val st = Os.lstat(file.path)
            if (OsConstants.S_ISDIR(st.st_mode)) deleteTree(file)
            else Os.remove(file.path)
        } catch (e: Exception) {
            file.delete()
        }
    }

    /** 递归删除（先 chmod 0o700 防只读目录）。 */
    private fun deleteTree(file: File) {
        try {
            val st = Os.lstat(file.path)
            if (OsConstants.S_ISDIR(st.st_mode)) {
                Os.chmod(file.path, 0x1C0) // 0o700 防只读目录
                file.list()?.forEach { deleteTree(File(file, it)) }
                Os.remove(file.path)
            } else {
                file.delete()
            }
        } catch (e: Exception) {
            file.delete()
        }
    }

    /** 覆盖写文本（先 rm，确保父目录存在，UTF-8）。 */
    private fun write(file: File, text: String) {
        rm(file)
        file.parentFile?.mkdirs()
        FileOutputStream(file).use { it.write(text.toByteArray(Charsets.UTF_8)) }
    }

    /** 读文件为 UTF-8；失败返回 null。 */
    private fun read(file: File): String? {
        return try {
            FileInputStream(file).use { ins ->
                val baos = ByteArrayOutputStream()
                val buf = ByteArray(8192)
                while (true) {
                    val r = ins.read(buf)
                    if (r <= 0) break
                    baos.write(buf, 0, r)
                }
                baos.toString("UTF-8")
            }
        } catch (e: Exception) {
            null
        }
    }

    /** 若文件存在且包含 from，则把 from 替换为 to 后写回。 */
    private fun replaceIn(file: File, from: String, to: String) {
        val s = read(file) ?: return
        if (!s.contains(from)) return
        write(file, s.replace(from, to))
    }
}
