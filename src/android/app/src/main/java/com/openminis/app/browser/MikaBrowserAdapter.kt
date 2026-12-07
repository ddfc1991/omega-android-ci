package com.openminis.app.browser

import android.content.Context
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import com.mibot.cap.web.WebHost
import com.mibot.cap.web.WebScreen
import com.mibot.cap.web.WebTabPool
import com.mibot.core.cap.web.EvalJs
import com.mibot.core.cap.web.NavResult
import com.mibot.core.cap.web.PageText
import com.mibot.core.cap.web.WebPoint
import com.mibot.core.cap.web.WebPort
import com.mibot.core.uistate.ActionResult
import com.mibot.core.uistate.ScreenSnapshot
import com.mibot.core.uistate.UiElement
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Bridge from the existing `browser_use` surface ([BrowserActionInput] /
 * [BrowserActionResult]) to the ported Mika browser
 * (`com.mibot.cap.web.WebHost` + `WebTabPool` + `WebScreen`, CDP real input via
 * `Input.dispatchMouseEvent` / `Input.dispatchKeyEvent`).
 *
 * Swap-in point: `ChatViewModel.browserTabPool`. Instead of
 * `BrowserTabPool(context)` keep the pool object but back its per-tab execution
 * with this adapter, or replace the pool field with an instance of this class
 * (it mirrors `BrowserTabPool.execute`'s signature, so callers are unchanged).
 *
 * NOTE (runtime prerequisites, not source blockers):
 *  - The `Application` must implement `com.mibot.cap.web.WebOwner` so
 *    `WebTabPool`'s defaults (`WebOwner.of(context).tabBudget` /
 *    `.webDevtools`) resolve. `WebDevtools` needs a `(String) ->
 *    ParcelFileDescriptor?` relay that opens the `webview_devtools_remote_<pid>`
 *    abstract socket (Mika gets it from its phone hub; Mibot must provide an
 *    equivalent, see the port report §"Runtime wiring").
 *  - `WebHost` needs a private virtual display (no PUBLIC flag). It is created
 *    lazily on the main thread; if `createVirtualDisplay` fails the browser
 *    degrades to a detached WebView (pages may not fully render).
 *
 * This class intentionally keeps the *execution* mapping thin and lets each
 * action delegate to the matching `WebPort` operation. Actions whose Mika
 * counterpart is not yet surfaced return a clear "not yet wired" error instead
 * of silently pretending to succeed.
 */
class MikaBrowserAdapter(
    context: Context,
    /** Task id the pool tracks tabs under; defaults to "mika". */
    private val taskId: String = "mika",
    /** Optional pre-built screen (tests / shared stack). Lazy when null. */
    private val screenOverride: WebPort? = null,
    private val screenBuilder: (() -> WebPort)? = null,
) {
    private val appContext = context.applicationContext

    @Volatile private var screen: WebPort? = screenOverride
    private val building = AtomicBoolean(false)

    /** Build (or reuse) the Mika web stack on the main thread. */
    private suspend fun ensureScreen(): WebPort {
        screen?.let { return it }
        return withContext(Dispatchers.Main) {
            if (building.compareAndSet(false, true)) {
                try {
                    screen = screenBuilder?.invoke() ?: defaultStack()
                } finally {
                    building.set(false)
                }
            }
            screen ?: error("Omega browser stack not built")
        }
    }

    /** Default stack: one host on the device's primary display metrics. */
    private fun defaultStack(): WebPort {
        val dm = Resources.getSystem().displayMetrics
        val host = WebHost(appContext, dm.widthPixels, dm.heightPixels, dm.densityDpi)
        val pool = WebTabPool(appContext, host)
        return WebScreen(pool, taskId, host, clock = System::currentTimeMillis)
    }

    /**
     * Mirrors [BrowserTabPool.execute] so it can drop into the same call site.
     * `singleTab` / `owner` are accepted for signature compatibility; the Mika
     * stack does its own tab budgeting and the per-owner split is not modelled
     * here (single shared task id).
     */
    suspend fun execute(
        input: BrowserActionInput,
        singleTab: Boolean = false,
        owner: String? = null,
    ): BrowserActionResult {
        val port = try {
            ensureScreen()
        } catch (e: Throwable) {
            return BrowserActionResult.error("Omega browser unavailable: ${e.message ?: e.javaClass.simpleName}")
        }
        return dispatch(port, input)
    }

    private suspend fun dispatch(port: WebPort, input: BrowserActionInput): BrowserActionResult =
        when (input.action) {
            BrowserAction.NAVIGATE -> navigate(port, input)
            BrowserAction.GET_TEXT -> getText(port)
            BrowserAction.GET_READABLE -> getReadable(port)
            BrowserAction.GET_PAGE_INFO -> getPageInfo(port)
            BrowserAction.CLICK -> click(port, input)
            BrowserAction.TYPE -> type(port, input)
            BrowserAction.SCROLL -> scroll(port, input)
            BrowserAction.HOVER -> hover(port, input)
            BrowserAction.EXECUTE_JS -> executeJs(port, input)
            BrowserAction.SCREENSHOT -> screenshot(port)
            BrowserAction.NEW_TAB -> newTab(port, input)
            BrowserAction.CLOSE_TAB -> closeTab(port, input)
            BrowserAction.LIST_TABS -> listTabs(port)
            BrowserAction.FIND_ELEMENTS -> findElements(port, input)
            BrowserAction.GET_BACKBONE -> getBackbone(port, input)
            // [omegabot 1.0.12] The seven actions 1.0.11 answered with "not wired in this bridge yet".
            BrowserAction.SET_USER_AGENT -> setUserAgent(port, input)
            BrowserAction.SET_VIEWPORT -> setViewport(port, input)
            BrowserAction.GET_COOKIES -> getCookies(port, input)
            BrowserAction.SET_COOKIES -> setCookies(port, input)
            BrowserAction.FETCH -> fetch(port, input)
            BrowserAction.SCROLL_AND_COLLECT -> scrollAndCollect(port, input)
            BrowserAction.WAIT_FOR_DOM_STABLE -> waitForDomStable(port, input)
        }

    // ---------- [omegabot 1.0.12] main-world JS + the formerly pending actions ----------

    /** Runs an async function body in the page's main world (real globals); falls back to the port's evaluate. */
    private suspend fun mainJs(port: WebPort, body: String, timeoutMs: Long = 15_000L): EvalJs =
        (port as? com.mibot.cap.web.WebScreen)?.evaluateMain(body, timeoutMs) ?: port.evaluate(body, timeoutMs)

    private fun okText(r: EvalJs): String? = (r as? EvalJs.Ok)?.json

    private suspend fun currentUrl(port: WebPort): String? =
        runCatching { port.tabs().firstOrNull { it.current }?.url }.getOrNull()?.takeIf { it.isNotBlank() }

    private fun looksCss(sel: String) = sel.startsWith("#") || sel.startsWith(".") || sel.startsWith("[") ||
        sel.startsWith("text=") || sel.startsWith("xpath=") || sel.startsWith("//") || sel.contains(Regex("[#.\\[>:=]"))

    /** Centre of [selector] in view pixels (deep query: shadow roots + same-origin iframes), or null. */
    private suspend fun cssCenter(port: WebPort, selector: String): Pair<Int, Int>? {
        val js = BrowserUseJS.DEEP_QUERY_JS + "\nvar el = __oq(" + org.json.JSONObject.quote(selector) + ");" +
            "if (!el) return null; try { el.scrollIntoView({block:'center'}); } catch (e) {}" +
            "var r = el.getBoundingClientRect(); return {x: r.left + r.width / 2, y: r.top + r.height / 2, iw: window.innerWidth};"
        val o = okText(mainJs(port, js))?.let { runCatching { org.json.JSONObject(it) }.getOrNull() } ?: return null
        val snap = port.snapshot()
        val iw = o.optDouble("iw", 0.0)
        val scale = if (iw > 0 && snap.width > 0) snap.width / iw else 1.0
        return (o.optDouble("x") * scale).toInt() to (o.optDouble("y") * scale).toInt()
    }

    private suspend fun setUserAgent(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val p = input.userAgent ?: return BrowserActionResult.error("set_user_agent needs user_agent desktop_chrome or mobile_chrome")
        val r = try { port.setSiteMode(mobile = p != UserAgentProfile.DESKTOP_CHROME) } catch (e: UnsupportedOperationException) {
            return BrowserActionResult.error("set_user_agent: ${e.message}")
        } ?: return BrowserActionResult.error("set_user_agent: no page is open")
        return BrowserActionResult(text = "Switched ${r.host} to ${if (r.mobile) "mobile" else "desktop"} rendering" + if (r.reloaded) " (reloaded)" else "")
    }

    private suspend fun setViewport(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val w = input.viewportWidth
        val js = if (input.reset || w == null) "var m=document.querySelector('meta[name=viewport]');if(m)m.setAttribute('content','width=device-width,initial-scale=1');return window.innerWidth;"
            else "var m=document.querySelector('meta[name=viewport]');if(!m){m=document.createElement('meta');m.name='viewport';document.head.appendChild(m);}m.setAttribute('content','width=$w');return window.innerWidth;"
        val r = mainJs(port, js)
        return when (r) {
            is EvalJs.Ok -> BrowserActionResult(text = "Viewport set through the page's meta viewport (CSS width now ${r.json}; the Mika engine cannot resize its host view)")
            is EvalJs.Failed -> BrowserActionResult.error("set_viewport: ${r.error}: ${r.message}")
        }
    }

    private suspend fun getCookies(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val url = currentUrl(port) ?: return BrowserActionResult.error("get_cookies: no page is loaded (navigate first)")
        val raw = runCatching { android.webkit.CookieManager.getInstance().getCookie(url) }.getOrNull().orEmpty()
        val pairs = raw.split(";").map { it.trim() }.filter { it.contains('=') }.map { it.substringBefore('=') to it.substringAfter('=') }
        val kw = input.keywords
        val filtered = if (kw.isNullOrEmpty()) pairs else pairs.filter { (n, _) -> kw.any { k -> if (input.fuzzy) n.contains(k, true) else n.equals(k, true) } }
        if (input.export) {
            if (!com.omegabot.core.OmegaBrowserPrefs.cookieExport(appContext)) return BrowserActionResult.error(com.omegabot.core.OmegaCookieExport.DISABLED_MESSAGE)
            val ex = com.omegabot.core.OmegaCookieExport.export(appContext, null, url, filtered)
            return if (ex.ok) BrowserActionResult(text = ex.text, pageURL = url) else BrowserActionResult.error(ex.text)
        }
        return BrowserActionResult(text = "Cookies for $url (${filtered.size} of ${pairs.size}):\n" + filtered.joinToString("\n") { "  ${it.first} = ${it.second.take(80)}" }, pageURL = url)
    }

    private suspend fun setCookies(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val url = currentUrl(port) ?: return BrowserActionResult.error("set_cookies: no page is loaded (navigate first)")
        val list = input.cookies ?: return BrowserActionResult.error("set_cookies needs a cookies array")
        val cm = android.webkit.CookieManager.getInstance()
        var n = 0
        for (c in list) {
            val name = c["name"]?.toString() ?: continue
            val value = c["value"]?.toString() ?: ""
            val path = c["path"]?.toString() ?: "/"
            val sb = StringBuilder("$name=$value; Path=$path")
            c["domain"]?.toString()?.let { sb.append("; Domain=").append(it) }
            if (c["secure"] == true) sb.append("; Secure")
            if (c["http_only"] == true || c["httpOnly"] == true) sb.append("; HttpOnly")
            withContext(Dispatchers.Main) { cm.setCookie(url, sb.toString()) }
            n++
        }
        withContext(Dispatchers.Main) { cm.flush() }
        return BrowserActionResult(text = "Set $n cookie(s) for $url", pageURL = url)
    }

    private suspend fun fetch(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val url = input.url ?: return BrowserActionResult.error("fetch needs a url")
        val r = mainJs(port, "return await " + BrowserUseJS.fetch(url) + ";", 60_000L)
        val raw = okText(r) ?: return BrowserActionResult.error("fetch: " + (r as EvalJs.Failed).let { "${it.error}: ${it.message}" })
        val outer = runCatching { org.json.JSONTokener(raw).nextValue() }.getOrNull()
        val json = when (outer) { is String -> runCatching { org.json.JSONObject(outer) }.getOrNull(); is org.json.JSONObject -> outer; else -> null }
            ?: return BrowserActionResult.error("fetch: unreadable result")
        if (json.has("error")) return BrowserActionResult.error("Fetch failed: ${json.optString("error")}")
        val data = json.optString("base64").takeIf { it.isNotEmpty() }?.let { runCatching { Base64.decode(it, Base64.DEFAULT) }.getOrNull() }
            ?: json.optString("text").takeIf { it.isNotEmpty() }?.toByteArray()
            ?: return BrowserActionResult.error("Fetch returned no body (status=${json.optInt("status")})")
        val name = "fetch_${System.currentTimeMillis()}.bin"
        return BrowserActionResult(
            text = "Fetched ${json.optString("url", url)}\n  Status: ${json.optInt("status")}\n  Content-Type: ${json.optString("contentType")}\n  Size: ${data.size} bytes\n  Filename: $name",
            fetchedFileData = data, fetchedFileName = name,
        )
    }

    private suspend fun scrollAndCollect(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val sel = input.itemSelector ?: return BrowserActionResult.error("scroll_and_collect requires item_selector")
        val n = (input.scrollCount ?: 5).coerceIn(1, 20)
        val seen = LinkedHashSet<String>()
        val q = org.json.JSONObject.quote(sel)
        repeat(n) {
            okText(mainJs(port, "return Array.prototype.map.call(document.querySelectorAll($q), function(e){return (e.innerText||e.textContent||'').trim();}).filter(Boolean);"))
                ?.let { runCatching { org.json.JSONArray(it) }.getOrNull() }
                ?.let { a -> for (i in 0 until a.length()) seen.add(a.optString(i)) }
            mainJs(port, "window.scrollBy(0, window.innerHeight); return 1;")
            delay(400)
        }
        val kw = input.keywords
        val items = if (kw.isNullOrEmpty()) seen.toList() else seen.filter { t -> kw.any { t.contains(it, true) } }
        return BrowserActionResult(text = "scroll_and_collect: $n scrolls, selector='$sel'\n  matched: ${items.size} / ${seen.size} total\n" +
            items.mapIndexed { i, t -> "  [${i + 1}] ${t.take(160)}" }.joinToString("\n"))
    }

    private suspend fun waitForDomStable(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val budget = ((input.timeoutMs ?: 10) * 1000L).coerceIn(1_000L, 60_000L)
        val end = System.currentTimeMillis() + budget
        var last: String? = null
        var same = 0
        while (System.currentTimeMillis() < end) {
            val v = okText(mainJs(port, "return document.getElementsByTagName('*').length + ':' + ((document.body && document.body.innerText) || '').length;"))
            if (v != null && v == last) { if (++same >= 2) return BrowserActionResult(text = "DOM stable ($v)") } else same = 0
            last = v
            delay(300)
        }
        return BrowserActionResult(text = "[warning] DOM did not stabilize within ${budget}ms", warnings = listOf("DOM not stable"))
    }

    // ---------- navigation ----------

    private suspend fun navigate(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val url = input.url ?: return BrowserActionResult.error("navigate needs a url")
        // [omegabot 1.0.12] A post-load step that throws is a warning when the page is there, not a total failure.
        val r: NavResult = try {
            port.navigate(url, newTab = false)
        } catch (e: kotlin.coroutines.cancellation.CancellationException) {
            throw e
        } catch (e: Exception) {
            val now = currentUrl(port)
            if (now != null && now != "about:blank") {
                val title = runCatching { port.tabs().firstOrNull { it.current }?.title }.getOrNull().orEmpty()
                return BrowserActionResult(
                    text = "Loaded: $now\n  Title: $title\n[warning] a post-load step failed: ${e.javaClass.simpleName}: ${e.message}",
                    pageURL = now, warnings = listOf("post-load step failed: ${e.message}"),
                )
            }
            throw e
        }
        val detail = buildString {
            append(if (r.loaded) "Loaded" else "Navigating")
            append(": ${r.tab.url}")
            r.httpStatus?.let { append(" (HTTP $it)") }
            r.netError?.let { append(" netError=$it") }
            r.upgradedFrom?.let { append(" upgraded from $it") }
            r.download?.let { append(" download=${it.file}") }
            r.settled?.let { append(" settled=$it") }
        }
        return BrowserActionResult(text = detail, success = r.loaded || r.httpStatus != null, pageURL = r.tab.url)
    }

    private suspend fun getText(port: WebPort): BrowserActionResult {
        val snap = port.snapshot()
        val text = snap.elements.joinToString("\n") { e ->
            if (e.name.isBlank()) e.role else "${e.role}: ${e.name}"
        }.ifBlank { "(no text)" }
        return BrowserActionResult(text = text.take(MAX_TEXT), pageURL = snap.web?.url)
    }

    private suspend fun getReadable(port: WebPort): BrowserActionResult {
        val page: PageText = port.readPage(MAX_TEXT, 0)
        val body = page.text.ifBlank { "(empty page)" }
        return BrowserActionResult(
            text = body,
            pageURL = page.url,
        )
    }

    private suspend fun getPageInfo(port: WebPort): BrowserActionResult {
        val snap = port.snapshot()
        val url = snap.web?.url ?: ""
        val title = snap.web?.title ?: ""
        val w = snap.width
        val h = snap.height
        val elems = snap.elements.size
        return BrowserActionResult(
            text = "URL: $url\nTitle: $title\nViewport: ${w}x$h\nElements: $elems",
            pageURL = url,
        )
    }

    // ---------- interaction ----------

    private suspend fun click(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        // Prefer a snapshot-ref click when the model supplied a selector: resolve
        // the first matching element to a ref, else fall back to coordinates.
        if (input.selector != null) {
            val snap = port.snapshot()
            val el = snap.elements.firstOrNull { it.name == input.selector || it.role == input.selector || it.ref == input.selector }
            if (el != null) {
                val r = port.tapRef(el.ref, snap.snapshotId)
                return resultOf(r, "click '${el.name.ifBlank { el.role }}'")
            }
            // [omegabot 1.0.12] CSS / text= / xpath= selectors (deep: shadow roots, same-origin iframes)
            if (looksCss(input.selector)) {
                val c = cssCenter(port, input.selector) ?: return BrowserActionResult.error("Element not found: ${input.selector}")
                return resultOf(port.tapXY(c.first, c.second), "click ${input.selector}")
            }
        }
        val x = input.coordinateX ?: return BrowserActionResult.error("click needs a selector or coordinate_x/y")
        val y = input.coordinateY ?: return BrowserActionResult.error("click needs a coordinate_y")
        val r = port.tapXY(x, y)
        return resultOf(r, "click @($x,$y)")
    }

    private suspend fun type(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val text = input.text ?: return BrowserActionResult.error("type needs text")
        val snap = port.snapshot()
        val el = input.selector?.let { s -> snap.elements.firstOrNull { it.name == s || it.role == s || it.ref == s } }
        val r = if (el != null) {
            port.typeText(el.ref, snap.snapshotId, text)
        } else if (input.selector != null && looksCss(input.selector)) {
            // [omegabot 1.0.12] focus the CSS-selected field with a tap, then type into the focused field
            val c = cssCenter(port, input.selector) ?: return BrowserActionResult.error("Element not found: ${input.selector}")
            port.tapXY(c.first, c.second)
            port.typeText(null, null, text)
        } else {
            port.typeText(null, null, text)
        }
        return resultOf(r, "type '${text.take(40)}'")
    }

    private suspend fun scroll(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val down = input.direction != ScrollDirection.UP
        val snap = port.snapshot()
        val el = input.selector?.let { s -> snap.elements.firstOrNull { it.name == s || it.role == s } }
        val r = if (el != null) port.scroll(el.ref, snap.snapshotId, down)
        else port.scroll(null, null, down)
        return resultOf(r, "scroll ${if (down) "down" else "up"}")
    }

    private suspend fun hover(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val x = input.coordinateX ?: return BrowserActionResult.error("hover needs coordinate_x/y")
        val y = input.coordinateY ?: return BrowserActionResult.error("hover needs coordinate_y")
        val r = port.hover(WebPoint.Xy(x, y))
        return resultOf(r, "hover @($x,$y)")
    }

    private suspend fun executeJs(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val script = input.script ?: return BrowserActionResult.error("execute_js needs a script")
        // [omegabot 1.0.12] Main world with the real globals (the read-script sandbox hid navigator / globalThis /
        // Event and refused document.createEvent). read_only only blocks submit / window.open / link navigation.
        val body = if (input.readOnly) BrowserUseJS.readOnlyWrap(script) else script
        val r: EvalJs = mainJs(port, body, (input.timeoutMs?.toLong()?.times(1000L)) ?: 30_000L)
        return when (r) {
            is EvalJs.Ok -> BrowserActionResult(text = r.json.take(MAX_TEXT))
            is EvalJs.Failed -> BrowserActionResult.error("${r.error}: ${r.message}")
        }
    }

    private suspend fun screenshot(port: WebPort): BrowserActionResult {
        val png = port.screenshotPng()
            ?: return BrowserActionResult.error("no frame available (host may be detached)")
        val bmp = BitmapFactory.decodeByteArray(png, 0, png.size)
            ?: return BrowserActionResult.error("could not decode frame")
        val jpg = toJpeg(bmp)
        return BrowserActionResult(
            text = "Screenshot captured (${bmp.width}x${bmp.height})",
            base64Image = Base64.encodeToString(jpg, Base64.NO_WRAP),
        )
    }

    // ---------- tabs ----------

    private suspend fun newTab(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val url = input.url
        val r: NavResult = port.navigate(url ?: "about:blank", newTab = true)
        return BrowserActionResult(
            text = "New tab ${r.tab.tabId}: ${r.tab.url}",
            pageURL = r.tab.url,
        )
    }

    private suspend fun closeTab(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val tabId = input.tabId?.toString() ?: return BrowserActionResult.error("close_tab needs tab_id")
        val ok = port.closeTab(tabId)
        return BrowserActionResult(text = if (ok) "Closed tab $tabId" else "No such tab $tabId", success = ok)
    }

    private suspend fun listTabs(port: WebPort): BrowserActionResult {
        val tabs = port.tabs()
        if (tabs.isEmpty()) return BrowserActionResult(text = "(no tabs)")
        val text = tabs.joinToString("\n") { t ->
            val cur = if (t.current) "*" else " "
            "$cur${t.tabId}  ${t.title.ifBlank { t.url }}"
        }
        return BrowserActionResult(text = text)
    }

    // ---------- reads ----------

    private suspend fun findElements(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val sel = input.selector ?: ""
        if (sel.isNotBlank() && looksCss(sel)) {
            val js = BrowserUseJS.DEEP_QUERY_JS + "\nvar els = __oqa(" + org.json.JSONObject.quote(sel) + ", 50);" +
                "return {count: els.length, items: els.map(function(e){var r=e.getBoundingClientRect();return e.tagName.toLowerCase()+(e.id?'#'+e.id:'')+' \"'+((e.innerText||e.value||'')+'').trim().slice(0,80)+'\" @('+Math.round(r.left)+','+Math.round(r.top)+')';})};"
            val o = okText(mainJs(port, js))?.let { runCatching { org.json.JSONObject(it) }.getOrNull() }
            if (o != null) {
                val items = o.optJSONArray("items")
                return BrowserActionResult(text = "Found ${o.optInt("count")} element(s) for $sel:\n" +
                    (0 until (items?.length() ?: 0)).joinToString("\n") { "  [$it] " + items!!.optString(it) }, pageURL = currentUrl(port))
            }
        }
        val snap = port.snapshot()
        val matched = snap.elements.filter { e ->
            sel.isBlank() || e.name.contains(sel, true) || e.role.contains(sel, true)
        }
        if (matched.isEmpty()) return BrowserActionResult(text = "(no elements match '$sel')")
        val text = matched.take(50).joinToString("\n") { e ->
            "ref=${e.ref} role=${e.role} name=${e.name} @(${e.centerX},${e.centerY})"
        }
        return BrowserActionResult(text = text, pageURL = snap.web?.url)
    }

    private suspend fun getBackbone(port: WebPort, input: BrowserActionInput): BrowserActionResult {
        val snap = port.snapshot()
        val maxDepth = input.maxDepth ?: 5
        val sb = StringBuilder()
        fun walk(e: UiElement, depth: Int) {
            if (depth > maxDepth) return
            sb.append("  ".repeat(depth)).append(e.role).append(' ')
                .append(e.name.take(60)).append(" @").append(e.ref).append('\n')
        }
        snap.elements.take(200).forEach { walk(it, 0) }
        return BrowserActionResult(text = sb.toString().ifBlank { "(empty)" }, pageURL = snap.web?.url)
    }

    // ---------- helpers ----------

    private fun resultOf(r: ActionResult, label: String): BrowserActionResult = when (r) {
        is ActionResult.Ok -> BrowserActionResult(text = "$label: ok", success = true)
        is ActionResult.Failed ->
            BrowserActionResult.error("$label failed: ${r.reason}${r.hint?.let { " ($it)" } ?: ""}")
    }

    private fun toJpeg(bitmap: Bitmap): ByteArray {
        val out = ByteArrayOutputStream()
        bitmap.compress(Bitmap.CompressFormat.JPEG, 80, out)
        return out.toByteArray()
    }

    private companion object {
        const val MAX_TEXT = 20_000
    }
}
