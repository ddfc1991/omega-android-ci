package com.omegabot.core

import android.content.Context
import android.util.Log
import com.openminis.app.browser.BrowserActionInput
import com.openminis.app.browser.BrowserActionResult
import com.openminis.app.browser.BrowserTabPool
import com.openminis.app.browser.MikaBrowserAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket

/**
 * [omegabot 1.0.12] Browser bridge self-test: serves the bundled fixture pages (assets/omega/browser-fixture: a
 * plain page and a uni-app-like SPA with custom tags, a hash router with a delayed render, an open shadow root and
 * a same-origin iframe) from a loopback HTTP server and runs EVERY browser_use action against them through a fresh
 * BrowserTabPool, checking the page state after each one. Used by 功能自检 (full) and the CI smoke (ci_browser_probe).
 * Steps marked optional (native input) are reported but do not fail the run.
 */
object OmegaBrowserSelfTest {
    const val TAG = "OmegaBrowserCI"

    data class Step(val name: String, val ok: Boolean, val detail: String, val required: Boolean = true)

    data class Result(val engine: String, val steps: List<Step>, val ms: Long) {
        val pass get() = steps.count { it.ok }
        val failedRequired get() = steps.filter { !it.ok && it.required }
        val ok get() = failedRequired.isEmpty() && steps.isNotEmpty()
        fun summary(): String = "engine=$engine pass=$pass/${steps.size} requiredFail=${failedRequired.size} ms=$ms" +
            if (failedRequired.isNotEmpty()) " failed=" + failedRequired.joinToString(",") { it.name } else ""
    }

    @Volatile var last: Result? = null
        private set

    private class FixtureServer(private val ctx: Context) {
        val socket = ServerSocket(0, 32, InetAddress.getByName("127.0.0.1"))
        val port: Int get() = socket.localPort
        @Volatile var hits = 0

        init {
            Thread({
                while (!socket.isClosed) {
                    val c = runCatching { socket.accept() }.getOrNull() ?: break
                    Thread({ runCatching { serve(c) } }, "omega-fixture-conn").apply { isDaemon = true }.start()
                }
            }, "omega-fixture").apply { isDaemon = true }.start()
        }

        private fun serve(c: Socket) = c.use { s ->
            s.soTimeout = 10_000
            val inp = BufferedReader(InputStreamReader(s.getInputStream()))
            val line = inp.readLine() ?: return
            while (true) { val h = inp.readLine() ?: break; if (h.isEmpty()) break }
            hits++
            val path = line.split(" ").getOrNull(1)?.substringBefore('?')?.substringBefore('#') ?: "/"
            val name = path.trimStart('/').ifEmpty { "index.html" }
            val bytes = if (name.contains("..")) null else runCatching { ctx.assets.open("omega/browser-fixture/$name").use { it.readBytes() } }.getOrNull()
            val out = s.getOutputStream()
            val type = when {
                name.endsWith(".html") -> "text/html; charset=utf-8"
                name.endsWith(".json") -> "application/json"
                else -> "application/octet-stream"
            }
            val body = bytes ?: "<!doctype html><html><head><title>404</title></head><body>not found: $name</body></html>".toByteArray()
            val head = StringBuilder()
                .append(if (bytes != null) "HTTP/1.1 200 OK\r\n" else "HTTP/1.1 404 Not Found\r\n")
                .append("Content-Type: ").append(if (bytes != null) type else "text/html; charset=utf-8").append("\r\n")
                .append("Content-Length: ").append(body.size).append("\r\n")
                .append("Cache-Control: no-store\r\n")
                .append(if (name == "index.html") "Set-Cookie: omega_fixture=ok123; Path=/\r\n" else "")
                .append("Connection: close\r\n\r\n")
            out.write(head.toString().toByteArray()); out.write(body); out.flush()
        }

        fun close() = runCatching { socket.close() }
    }

    suspend fun run(ctx: Context, engine: String = OmegaBrowserPrefs.ENGINE_BUILTIN): Result {
        val app = ctx.applicationContext
        val t0 = System.currentTimeMillis()
        val steps = mutableListOf<Step>()
        val server = runCatching { FixtureServer(app) }.getOrElse {
            return Result(engine, listOf(Step("fixture_server", false, "${it.javaClass.simpleName}: ${it.message}")), 0).also { r -> last = r }
        }
        val base = "http://127.0.0.1:${server.port}"
        val pool = withContext(Dispatchers.Main) {
            BrowserTabPool(app, if (engine == OmegaBrowserPrefs.ENGINE_MIKA) MikaBrowserAdapter(app, taskId = "omega-selftest") else null, engineOverride = engine)
        }
        val required = engine == OmegaBrowserPrefs.ENGINE_BUILTIN
        var missingId = 0

        suspend fun act(action: String, vararg kv: Pair<String, Any>): BrowserActionResult {
            val o = JSONObject().put("action", action)
            for ((k, v) in kv) o.put(k, v)
            val input = BrowserActionInput.parse(o.toString()) ?: return BrowserActionResult.error("bad input $o")
            val r = withTimeoutOrNull(60_000) { pool.execute(input, singleTab = true) } ?: BrowserActionResult.error("$action timed out (60 s)")
            if (r.instanceId == null) missingId++
            return r
        }
        fun body(r: BrowserActionResult) = r.text.substringBefore("\n[bridge]")
        suspend fun js(script: String): String = body(act("execute_js", "script" to script)).trim()
        fun step(name: String, ok: Boolean, detail: String, req: Boolean = required) {
            val s = Step(name, ok, detail.replace('\n', ' ').take(300), req)
            steps += s
            Log.i(TAG, "STEP ${if (ok) "ok" else if (req) "FAIL" else "warn"} [$engine] $name: ${s.detail}")
        }
        suspend fun check(name: String, req: Boolean = required, block: suspend () -> Pair<Boolean, String>) {
            val (ok, d) = try { block() } catch (e: Exception) { false to "${e.javaClass.simpleName}: ${e.message}" }
            step(name, ok, d, req)
        }

        try {
            check("navigate") { val r = act("navigate", "url" to "$base/index.html"); (r.success && body(r).contains("Omega Fixture")) to body(r) }
            check("get_page_info") { val r = act("get_page_info"); (r.success && body(r).contains("index.html")) to body(r) }
            check("find_elements") { val r = act("find_elements", "selector" to "#btn"); (r.success && body(r).contains("btn")) to body(r) }
            check("click") { val r = act("click", "selector" to "#btn"); val v = js("return document.getElementById('out').textContent"); (r.success && v.contains("clicked:1")) to "out=$v · ${body(r)}" }
            check("type") { val r = act("type", "selector" to "#name", "text" to "Omega 你好"); val v = js("return document.getElementById('echo').textContent"); (r.success && v.contains("Omega 你好")) to "echo=$v · ${body(r)}" }
            check("hover") { val r = act("hover", "selector" to "#hov"); val v = js("return document.getElementById('hov').dataset.h || ''"); (r.success && v.contains("1")) to "h=$v" }
            check("scroll") { val r = act("scroll", "direction" to "down", "amount" to 400); r.success to body(r) }
            check("get_text") { val r = act("get_text"); (r.success && body(r).contains("fixture-text-marker")) to body(r).take(120) }
            check("get_readable") { val r = act("get_readable"); (r.success && body(r).contains("fixture-text-marker")) to body(r).take(120) }
            check("get_backbone") { val r = act("get_backbone", "max_depth" to 4); (r.success && body(r).isNotBlank()) to body(r).take(120) }
            check("execute_js_globals") {
                val v = js("return [typeof navigator, typeof globalThis, typeof Event, typeof document.createEvent('MouseEvents'), typeof window].join(',')")
                v.contains("object,object,function,object,object") to v
            }
            check("execute_js_read_only") {
                val r = act(
                    "execute_js", "read_only" to true,
                    "script" to "var e = document.createEvent('MouseEvents'); e.initEvent('click', true, true); document.getElementById('btn').dispatchEvent(e); " +
                        "document.getElementById('f').submit(); return document.getElementById('out').textContent",
                )
                delay(500)
                val path = js("return location.pathname")
                (r.success && body(r).contains("clicked:2") && body(r).contains("form.submit") && path.contains("/index.html")) to "path=$path · ${body(r)}"
            }
            check("wait_for_dom_stable") { val r = act("wait_for_dom_stable", "timeout" to 5); r.success to body(r) }
            check("scroll_and_collect") { val r = act("scroll_and_collect", "item_selector" to ".item", "scroll_count" to 2); (r.success && body(r).contains("item-1")) to body(r).take(120) }
            check("screenshot") { val r = act("screenshot"); (r.success && (r.base64Image != null || r.imageFilePath != null)) to body(r).take(120) }
            check("get_cookies") { val r = act("get_cookies"); (r.success && body(r).contains("omega_fixture")) to body(r).take(160) }
            check("set_cookies") {
                val r = act("set_cookies", "cookies" to JSONArray().put(JSONObject().put("name", "omega_set").put("value", "v1")))
                val g = act("get_cookies", "keywords" to JSONArray().put("omega_set"))
                (r.success && body(g).contains("omega_set")) to body(g).take(160)
            }
            check("cookie_export_gate") {
                val r = act("get_cookies", "export" to true)
                val on = OmegaBrowserPrefs.cookieExport(app)
                (if (on) r.success && body(r).contains("Exported") else !r.success && body(r).contains("off")) to "setting=${if (on) "on" else "off"} · ${body(r).take(160)}"
            }
            check("cookie_export_files") {
                val dir = File(app.cacheDir, "omega-selftest-cookies").apply { deleteRecursively(); mkdirs() }
                val raw = withContext(Dispatchers.Main) { android.webkit.CookieManager.getInstance().getCookie("$base/index.html") }.orEmpty()
                val pairs = raw.split(";").map { it.trim() }.filter { it.contains('=') }.map { it.substringBefore('=') to it.substringAfter('=') }
                val ex = OmegaCookieExport.export(app, null, "$base/index.html", pairs, dirOverride = dir)
                val jar = ex.jar?.takeIf { it.isFile }?.readText().orEmpty()
                val env = ex.env?.takeIf { it.isFile }?.readText().orEmpty()
                dir.deleteRecursively()
                (ex.ok && jar.contains("omega_fixture\tok123") && env.contains("COOKIE_HEADER=")) to "jar ${jar.lines().count { it.isNotBlank() && !it.startsWith("#") }} line(s), env ${env.length} chars"
            }
            check("fetch") { val r = act("fetch", "url" to "$base/data.json"); (r.success && r.fetchedFileData?.toString(Charsets.UTF_8)?.contains("fixture") == true) to body(r).take(120) }
            check("set_user_agent") {
                val r = act("set_user_agent", "user_agent" to "desktop_chrome")
                delay(1500)
                val ua = js("return navigator.userAgent")
                val back = act("set_user_agent", "user_agent" to "mobile_chrome")
                delay(1200)
                (r.success && back.success && ua.contains("X11")) to "desktop ua=${ua.take(60)}"
            }
            check("set_viewport") {
                val r = act("set_viewport", "viewport_width" to 1024, "viewport_height" to 700)
                delay(600)
                val w = js("return window.innerWidth").filter { it.isDigit() }.toIntOrNull() ?: -1
                act("set_viewport", "reset" to true)
                (r.success && w in 900..1100) to "innerWidth=$w · ${body(r).take(100)}"
            }
            check("tabs") {
                val n = act("new_tab", "url" to "$base/index.html")
                val l = act("list_tabs")
                val id = n.tabId ?: Regex("""(?i)tab[^0-9]{0,12}(\d+)""").find(body(n))?.groupValues?.get(1)?.toIntOrNull()
                val c = if (id != null) act("close_tab", "tab_id" to id) else BrowserActionResult.error("no tab id in: ${body(n)}")
                (n.success && l.success && c.success) to "new=${body(n).take(60)} close=${body(c).take(60)}"
            }
            check("navigate_http_404_is_warning") {
                val r = act("navigate", "url" to "$base/missing.html")
                (r.success && body(r).contains("HTTP 404")) to body(r).take(200)
            }
            var throwsText = ""
            check("navigate_page_error_is_success") {
                val r = act("navigate", "url" to "$base/throws.html")
                throwsText = r.text
                (r.success && r.pageURL?.contains("throws.html") == true) to body(r).take(240)
            }
            step("navigate_page_error_reported", throwsText.contains("page script error"), throwsText.substringAfter("[warning]", "no warning line").take(200), req = false)
            check("navigate_net_error_has_context") {
                val r = act("navigate", "url" to "http://127.0.0.1:1/")
                (!r.success && r.text.contains("[context]") && r.text.contains("action=navigate")) to r.text.take(240)
            }
            check("error_context_selector") {
                act("navigate", "url" to "$base/index.html")
                val r = act("click", "selector" to "#definitely-missing")
                (!r.success && r.text.contains("selector=#definitely-missing") && r.text.contains("instance=")) to r.text.take(240)
            }
            // uni-app-like SPA
            check("spa_navigate") { val r = act("navigate", "url" to "$base/spa.html"); delay(300); val v = js("return document.querySelector('uni-button#go') ? 'yes' : 'no'"); (r.success && v.contains("yes")) to "uni-button=$v" }
            check("spa_type_uni_input") { val r = act("type", "selector" to "#kwbox", "text" to "uni"); val v = js("return document.getElementById('kwout').textContent"); (r.success && v.contains("uni")) to "kwout=$v" }
            check("spa_shadow_dom_find") { val r = act("find_elements", "selector" to "#shadow-btn"); (r.success && body(r).contains("shadow")) to body(r).take(140) }
            check("spa_shadow_dom_click") { val r = act("click", "selector" to "#shadow-btn"); val v = js("return document.getElementById('shout').textContent"); (r.success && v.contains("shadow-clicked")) to "shout=$v" }
            check("spa_iframe_click") { delay(300); val r = act("click", "selector" to "#frame-btn"); val v = js("return document.getElementById('frout').textContent"); (r.success && v.contains("frame-clicked")) to "frout=$v" }
            check("spa_route_change_settle") {
                val r = act("click", "selector" to "text=进入详情")
                val v = js("return location.hash + ' ' + ((document.getElementById('dt') || {}).textContent || '')")
                (r.success && v.contains("#/detail") && v.contains("详情页")) to "after click: $v · ${body(r).lines().lastOrNull().orEmpty().take(100)}"
            }
            // Native (real) input: best effort - an off-screen WebView may not take touch / key events.
            check("real_input_click", req = false) {
                act("navigate", "url" to "$base/index.html")
                val r = act("click", "selector" to "#btn", "real_input" to true)
                val v = js("return document.getElementById('out').textContent")
                (r.success && v.contains("trusted")) to "out=$v · ${body(r).take(120)}"
            }
            check("real_input_type", req = false) {
                val r = act("type", "selector" to "#name", "text" to "abc", "real_input" to true)
                val v = js("return document.getElementById('echo').textContent")
                (r.success && v.contains("abc")) to "echo=$v · ${body(r).take(120)}"
            }
            step("instance_ids", missingId == 0, if (missingId == 0) "every result carried an instanceId" else "$missingId result(s) without instanceId")
            val shot = com.openminis.app.browser.HeadlessRenderHost.disabled
            step("screenshot_path", true, if (shot == null) "GPU capture through a private virtual display available (falls back to software draw per frame)" else "GPU virtual-display capture disabled: $shot — screenshots use the software draw", req = false)
        } finally {
            runCatching { withContext(Dispatchers.Main) { pool.destroyAllTabs() } }
            server.close()
        }
        val r = Result(engine, steps, System.currentTimeMillis() - t0)
        last = r
        Log.i(TAG, "SUMMARY ${r.summary()}")
        return r
    }
}
