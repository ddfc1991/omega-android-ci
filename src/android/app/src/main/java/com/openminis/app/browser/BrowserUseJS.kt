package com.openminis.app.browser

/**
 * Injectable JavaScript for browser_use actions.
 * Each function returns a self-executing IIFE that JSON.stringify()s the result.
 * Ported 1:1 from iOS BrowserUseJavaScript.swift.
 */
object BrowserUseJS {

    // BEGIN BrowserReadGuard
    /**
     * [T-android-js-error-detail] Wraps an action script (an IIFE expression
     * returning a JSON string) so it never fails silently. Android's
     * `WebView.evaluateJavascript` swallows a thrown exception and hands the
     * callback a bare `null`, so an unguarded `document.body.innerText` on a
     * document without a body - mid-navigation, or not HTML at all (SVG, XML,
     * an image) - reached the tool as the success text "null" with no reason.
     *
     * - no body yet (or still loading with an empty body) → a JSON `error`
     *   saying so and what to do; with `requiresBody = false` the script runs
     *   anyway (get_page_info must work exactly then, and the write actions
     *   only want the try/catch);
     * - anything thrown → `{error: "Script threw: <name>: <message>"}`.
     * The wrapped script's own return value passes through unchanged, so a
     * successful result is byte-identical to the unwrapped one. Same wording
     * as iOS `BrowserUseJS.guardedRead` (BrowserUseJavaScript.swift).
     */
    fun guardedRead(iife: String, requiresBody: Boolean = true): String = """
(function() {
${if (requiresBody) BODY_CHECK_JS else ""}
$DEEP_QUERY_JS
    try {
        return $iife;
    } catch (e) {
        return JSON.stringify({error: 'Script threw: ' + ((e && e.name) || 'Error') + ': ' + ((e && e.message) || String(e))});
    }
})()
""".trim()

    /** Returns early with a JSON error when the page has no usable body. */
    const val BODY_CHECK_JS = """
    var __b = document.body;
    if (!__b || (document.readyState === 'loading' && !__b.firstElementChild && !(__b.textContent || '').trim())) {
        var __rs = document.readyState, __u = String(location.href).substring(0, 200);
        if (__rs === 'loading' || !__b && __rs !== 'complete') {
            return JSON.stringify({error: 'The page has no body yet (readyState=' + __rs + ', url=' + __u + '). Wait for it to finish loading - e.g. call wait_for_dom_stable or get_page_info first - then retry.'});
        }
        return JSON.stringify({error: 'This document has no <body> (readyState=' + __rs + ', contentType=' + (document.contentType || '?') + ', url=' + __u + ') - it is not an HTML page (e.g. SVG, XML or an image). Use execute_js with document.documentElement instead.'});
    }"""

    /**
     * JS expression describing a caught exception `e` as
     * "Script threw: <name>: <message>" - the read guard's wording, also used
     * by execute_js's wrapper so a user script's throw keeps its type.
     */
    const val SCRIPT_THREW_JS =
        "'Script threw: ' + ((e && e.name) || 'Error') + ': ' + ((e && e.message) || String(e))"

    /**
     * Compiles an execute_js [script] as an async function body WITHOUT
     * running it, and returns the SyntaxError text ("SyntaxError: …") or ''
     * when it compiles. Used only after the wrapped script failed to run:
     * WebView reports a parse failure as a bare null, with no message.
     * Pages whose Content-Security-Policy forbids eval answer with an
     * EvalError instead, which [BrowserJSResult.syntaxErrorMessage] turns
     * into the generic text.
     */
    fun syntaxCheck(script: String): String = """
(function() {
    try {
        new (Object.getPrototypeOf(async function() {}).constructor)(${org.json.JSONObject.quote(script)});
        return '';
    } catch (e) {
        return ((e && e.name) || 'Error') + ': ' + ((e && e.message) || String(e));
    }
})()
""".trim()
    // END BrowserReadGuard

    /** Safely escape a string for embedding in JavaScript source (single-quoted). */
    fun jsQuote(s: String): String = buildString {
        for (ch in s) {
            when (ch) {
                '\\' -> append("\\\\")
                '\'' -> append("\\'")
                '"' -> append("\\\"")
                '\n' -> append("\\n")
                '\r' -> append("\\r")
                '\t' -> append("\\t")
                else -> append(ch)
            }
        }
    }


    /**
     * [omegabot 1.0.12] Element lookup used by every selector action (click, type, hover, get_text, scroll,
     * find_elements). `__oq(sel)` = first match, `__oqa(sel, limit)` = all matches. Order: the plain
     * document.querySelector first; when nothing matches it also searches open shadow roots and same-origin
     * iframes (uni-app / web-component / embedded pages). Besides CSS it accepts `text=<visible text>` (deepest
     * element containing the text) and `xpath=<expr>` / `//expr`. An invalid CSS selector still throws its
     * SyntaxError, which the read guard reports with the selector.
     */
    const val DEEP_QUERY_JS = """
    var __oroots = function() {
        var out = [document], i = 0;
        while (i < out.length && out.length < 60) {
            var r = out[i++], all;
            try { all = r.querySelectorAll('*'); } catch (e) { continue; }
            for (var k = 0; k < all.length && k < 20000; k++) {
                var e2 = all[k];
                if (e2.shadowRoot) out.push(e2.shadowRoot);
                if (e2.tagName === 'IFRAME' || e2.tagName === 'FRAME') {
                    try { var cd = e2.contentDocument; if (cd && cd.documentElement) out.push(cd); } catch (x) {}
                }
            }
        }
        return out;
    };
    var __oqa = function(sel, limit) {
        limit = limit || 500;
        var out = [], m, rs, j, i;
        var push = function(list) { for (var q = 0; q < list.length && out.length < limit; q++) if (out.indexOf(list[q]) < 0) out.push(list[q]); };
        if ((m = /^text=([\s\S]*)$/.exec(sel))) {
            var needle = m[1].replace(/^["']|["']$/g, '').trim();
            rs = __oroots();
            for (j = 0; j < rs.length; j++) {
                var all = rs[j].querySelectorAll('*'), hits = [];
                for (i = 0; i < all.length; i++) {
                    var tn = all[i].tagName;
                    if (tn === 'SCRIPT' || tn === 'STYLE' || tn === 'HTML' || tn === 'BODY' || tn === 'HEAD') continue;
                    var t = ((all[i].innerText || all[i].textContent || '') + '').trim();
                    if (t && t.indexOf(needle) >= 0) hits.push(all[i]);
                }
                hits = hits.filter(function(h) { return !hits.some(function(o) { return o !== h && h.contains(o); }); });
                push(hits);
            }
            return out;
        }
        if (/^xpath=/.test(sel) || /^\/\//.test(sel)) {
            var xp = sel.replace(/^xpath=/, '');
            rs = __oroots();
            for (j = 0; j < rs.length; j++) {
                var d = rs[j];
                if (!d.evaluate) continue;
                var res = d.evaluate(xp, d, null, 7, null);
                var arr = [];
                for (i = 0; i < res.snapshotLength; i++) arr.push(res.snapshotItem(i));
                push(arr);
            }
            return out;
        }
        try { push(document.querySelectorAll(sel)); } catch (e) { throw e; }
        if (out.length === 0 || limit > 1) {
            rs = __oroots();
            for (j = 1; j < rs.length && out.length < limit; j++) { try { push(rs[j].querySelectorAll(sel)); } catch (e) {} }
        }
        return out;
    };
    var __oq = function(sel) {
        if (!/^(text=|xpath=|\/\/)/.test(sel)) { var f = document.querySelector(sel); if (f) return f; }
        var a = __oqa(sel, 1); return a[0] || null;
    };
    var __oclick = function(el) {
        var W = (el.ownerDocument && el.ownerDocument.defaultView) || window;
        try { var r0 = el.getBoundingClientRect(); if (r0.bottom < 0 || r0.top > W.innerHeight || r0.right < 0 || r0.left > W.innerWidth) el.scrollIntoView({block: 'center', inline: 'center'}); } catch (e) {}
        var r = el.getBoundingClientRect(), cx = r.left + r.width / 2, cy = r.top + r.height / 2;
        var o = {bubbles: true, cancelable: true, composed: true, view: W, clientX: cx, clientY: cy, button: 0};
        var P = function(t) { try { el.dispatchEvent(new W.PointerEvent(t, Object.assign({pointerId: 1, pointerType: 'touch', isPrimary: true}, o))); } catch (e) {} };
        var M = function(t) { try { el.dispatchEvent(new W.MouseEvent(t, o)); } catch (e) {} };
        var T = function(t) {
            try {
                var tc = new W.Touch({identifier: 1, target: el, clientX: cx, clientY: cy});
                var ev = new W.TouchEvent(t, {bubbles: true, cancelable: true, composed: true, touches: t === 'touchend' ? [] : [tc], targetTouches: t === 'touchend' ? [] : [tc], changedTouches: [tc]});
                el.dispatchEvent(ev); return ev;
            } catch (e) { return null; }
        };
        P('pointerover'); M('mouseover'); P('pointerdown'); T('touchstart'); M('mousedown');
        try { if (el.focus) el.focus({preventScroll: true}); } catch (e) {}
        P('pointerup'); var te = T('touchend'); M('mouseup');
        // A framework that cancels touchend (FastClick, some uni-app builds) synthesises its own click: do not fire a second one.
        var synthesised = !!(te && te.defaultPrevented);
        if (!synthesised) el.click();
        M('mouseout');
        return {x: Math.round(cx), y: Math.round(cy), synthesised: synthesised};
    };"""

    /** [omegabot 1.0.12] CSS-pixel centre of the element (scrolled into view) + innerWidth, for native touch input. */
    fun centerOf(selector: String): String = guardedRead("""
        (function() {
            var el = __oq('${jsQuote(selector)}');
            if (!el) return JSON.stringify({error: 'Element not found: ${jsQuote(selector)}'});
            try { el.scrollIntoView({block: 'center', inline: 'center'}); } catch (e) {}
            var r = el.getBoundingClientRect(), ox = 0, oy = 0, d = el.ownerDocument, g = 0;
            while (d && d !== document && g++ < 10) { var fe = d.defaultView && d.defaultView.frameElement; if (!fe) break; var fr = fe.getBoundingClientRect(); ox += fr.left; oy += fr.top; d = fe.ownerDocument; }
            return JSON.stringify({x: r.left + r.width / 2 + ox, y: r.top + r.height / 2 + oy, iw: window.innerWidth, tag: el.tagName});
        })()
    """.trimIndent(), requiresBody = false)


    /** [omegabot 1.0.12] One settle sample: url | element count | text length | readyState. */
    const val SETTLE_SAMPLE_JS =
        "(function(){try{return location.href+'|'+document.getElementsByTagName('*').length+'|'+" +
            "((document.body&&document.body.innerText)||'').length+'|'+document.readyState;}catch(e){return 'x';}})()"

    /** [omegabot 1.0.12] Value of the focused field (through shadow roots and same-origin iframes). */
    const val ACTIVE_VALUE_JS =
        "(function(){try{var a=document.activeElement,g=0;while(a&&g++<10){if(a.shadowRoot&&a.shadowRoot.activeElement){a=a.shadowRoot.activeElement;continue;}" +
            "if(a.tagName==='IFRAME'){try{a=a.contentDocument.activeElement;continue;}catch(e){break;}}break;}" +
            "if(!a)return '';return String(a.value!==undefined?a.value:(a.innerText||''));}catch(e){return '';}})()"

    /**
     * [omegabot 1.0.12] read_only execute_js: the page keeps its real globals and the script may construct and
     * dispatch events (document.createEvent, new MouseEvent, el.click() on non-links); only side effects that leave
     * the page are blocked - form.submit / requestSubmit, submit events, window.open, link-following clicks (and,
     * natively, every main-frame navigation). What was blocked is reported back.
     */
    fun readOnlyWrap(script: String): String = READ_ONLY_PRELUDE +
        "\ntry { return await (async function(){\n" + script + "\n})(); } finally { __roRestore(); }"

    const val READ_ONLY_PRELUDE = """
var __roB = window.__omegaRoBlocked = [];
var __roFP = HTMLFormElement.prototype, __roSub = __roFP.submit, __roReq = __roFP.requestSubmit, __roOpen = window.open;
__roFP.submit = function() { __roB.push('form.submit(' + (this.action || '') + ')'); };
if (__roReq) __roFP.requestSubmit = function() { __roB.push('form.requestSubmit(' + (this.action || '') + ')'); };
window.open = function(u) { __roB.push('window.open(' + u + ')'); return null; };
var __roOnSubmit = function(e) { e.preventDefault(); __roB.push('submit event'); };
var __roOnClick = function(e) {
    var a = e.target && e.target.closest && e.target.closest('a[href]');
    if (a) { var h = a.getAttribute('href') || ''; if (h && h.charAt(0) !== '#' && h.indexOf('javascript:') !== 0) { e.preventDefault(); __roB.push('link ' + a.href); } }
};
document.addEventListener('submit', __roOnSubmit, true);
document.addEventListener('click', __roOnClick, true);
var __roRestore = function() {
    __roFP.submit = __roSub; if (__roReq) __roFP.requestSubmit = __roReq; window.open = __roOpen;
    document.removeEventListener('submit', __roOnSubmit, true); document.removeEventListener('click', __roOnClick, true);
};"""

    const val READ_ONLY_TAKE_JS =
        "(function(){var b=window.__omegaRoBlocked||[];try{delete window.__omegaRoBlocked;}catch(e){}return JSON.stringify(b);})()"

    // -- Click --

    fun click(selector: String): String = guardedRead("""
        (function() {
            var el = __oq('${jsQuote(selector)}');
            if (!el) return JSON.stringify({error: 'Element not found: ${jsQuote(selector)}'});
            if (el.disabled) return JSON.stringify({error: 'Element is disabled', tag: el.tagName});
            var p = __oclick(el);
            return JSON.stringify({clicked: true, tag: el.tagName, x: p.x, y: p.y, method: p.synthesised ? 'touch(framework click)' : 'dispatch', text: (el.innerText || '').substring(0, 100)});
        })()
    """.trimIndent(), requiresBody = false)

    fun clickCoordinate(x: Int, y: Int): String = guardedRead("""
        (function() {
            var el = document.elementFromPoint($x, $y);
            if (!el) return JSON.stringify({error: 'No element at ($x, $y)'});
            if (el.disabled) return JSON.stringify({error: 'Element is disabled', tag: el.tagName, x: $x, y: $y});
            __oclick(el);
            return JSON.stringify({clicked: true, tag: el.tagName, x: $x, y: $y, text: (el.innerText || '').substring(0, 100)});
        })()
    """.trimIndent(), requiresBody = false)

    // -- Type --

    fun type(selector: String, text: String): String = guardedRead("""
        (function() {
            var el = __oq('${jsQuote(selector)}');
            if (!el) return JSON.stringify({error: 'Element not found: ${jsQuote(selector)}'});
            if (el.tagName !== 'INPUT' && el.tagName !== 'TEXTAREA' && !el.isContentEditable && el.querySelector) {
                // uni-input / custom wrappers: type into the real field inside
                var inner = el.querySelector('input,textarea,[contenteditable=""],[contenteditable="true"]');
                if (inner) el = inner;
            }
            var D = el.ownerDocument || document;
            el.focus();
            // [omegabot 1.0.12] Prefer the editing command: it produces the same beforeinput/input events as a
            // keyboard (React / Vue / uni-app see a real edit). Fall back to the value setter + events.
            var viaExec = false;
            try {
                if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA') { if (el.select) el.select(); }
                else if (el.isContentEditable) { var rg = D.createRange(); rg.selectNodeContents(el); var sl = D.getSelection(); sl.removeAllRanges(); sl.addRange(rg); }
                viaExec = D.execCommand('insertText', false, '${jsQuote(text)}') &&
                    (((el.tagName === 'INPUT' || el.tagName === 'TEXTAREA') ? el.value : (el.innerText || '')) === '${jsQuote(text)}');
            } catch (e) { viaExec = false; }
            if (viaExec) {
                el.dispatchEvent(new Event('change', {bubbles: true}));
                return JSON.stringify({typed: true, selector: '${jsQuote(selector)}', length: '${jsQuote(text)}'.length, method: 'insertText'});
            }
            if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA') {
                var nativeSetter = Object.getOwnPropertyDescriptor(
                    el.tagName === 'TEXTAREA' ? HTMLTextAreaElement.prototype : HTMLInputElement.prototype, 'value'
                );
                if (nativeSetter && nativeSetter.set) {
                    nativeSetter.set.call(el, '${jsQuote(text)}');
                } else {
                    el.value = '${jsQuote(text)}';
                }
            } else {
                el.innerText = '${jsQuote(text)}';
            }
            var chars = '${jsQuote(text)}';
            for (var i = 0; i < chars.length; i++) {
                var c = chars[i];
                el.dispatchEvent(new KeyboardEvent('keydown', {key: c, bubbles: true}));
                el.dispatchEvent(new KeyboardEvent('keypress', {key: c, bubbles: true}));
                el.dispatchEvent(new InputEvent('input', {data: c, inputType: 'insertText', bubbles: true}));
                el.dispatchEvent(new KeyboardEvent('keyup', {key: c, bubbles: true}));
            }
            el.dispatchEvent(new Event('change', {bubbles: true}));
            try {
                if (window.angular) {
                    var ngEl = window.angular.element(el);
                    var scope = ngEl.scope() || (ngEl.injector && ngEl.injector().get('${'$'}rootScope'));
                    if (scope && !scope.${'$'}${'$'}phase) scope.${'$'}apply();
                }
            } catch(e) {}
            try {
                if (el.__vue__) el.__vue__.${'$'}forceUpdate();
                if (el._vei || el.__vueParentComponent) el.dispatchEvent(new Event('input', {bubbles: true}));
            } catch(e) {}
            if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.isContentEditable) {
                el.dispatchEvent(new FocusEvent('blur', {bubbles: true, relatedTarget: null}));
                el.dispatchEvent(new FocusEvent('focusout', {bubbles: true, relatedTarget: null}));
            }
            return JSON.stringify({typed: true, selector: '${jsQuote(selector)}', length: chars.length, method: 'setter'});
        })()
    """.trimIndent(), requiresBody = false)

    // -- Get Text --

    fun getText(selector: String?): String {
        if (selector != null) {
            val sel = jsQuote(selector)
            return guardedRead("""
                (function() {
                    var el = __oq('$sel');
                    if (!el) return JSON.stringify({error: 'Element not found: $sel'});
                    var innerTextVal = el.innerText || '';
                    var textContentVal = el.textContent || '';
                    var text = innerTextVal.substring(0, 10000);
                    return JSON.stringify({text: text, length: text.length});
                })()
            """.trimIndent())
        }
        return guardedRead("""
            (function() {
                var innerTextVal = document.body.innerText || '';
                var text = innerTextVal.substring(0, 10000);
                return JSON.stringify({text: text, length: text.length, url: location.href, title: document.title});
            })()
        """.trimIndent())
    }

    // -- Get Readable --

    fun getReadable(): String = guardedRead("""
        (function() {
            var candidateSelectors = [
                'article', '[role="main"]', 'main', '.post-content',
                '.article-body', '.entry-content', '#content', '.content'
            ];
            var el = null;
            var matchedSelector = null;
            for (var i = 0; i < candidateSelectors.length; i++) {
                var found = document.querySelector(candidateSelectors[i]);
                if (found && window.getComputedStyle(found).display !== 'none' && (found.innerText || '').length > 0) {
                    el = found; matchedSelector = candidateSelectors[i]; break;
                }
            }
            if (!el) { el = document.body; matchedSelector = 'document.body (fallback)'; }
            var title = document.title || '';
            var innerTextVal = el.innerText || '';
            var text = innerTextVal.replace(/\s+/g, ' ').trim().substring(0, 15000);
            return JSON.stringify({title: title, text: text, length: text.length, source: matchedSelector});
        })()
    """.trimIndent())

    // -- Scroll --

    fun scroll(direction: ScrollDirection, amount: Int, selector: String?): String {
        val pixels = if (direction == ScrollDirection.DOWN) amount else -amount
        val dir = direction.value
        val selectorJS = if (selector != null) "'${jsQuote(selector)}'" else "null"
        return guardedRead("""
            (function() {
                var targetSelector = $selectorJS;
                var target = null;
                var scrolledElement = 'window';
                if (targetSelector) {
                    target = __oq(targetSelector);
                    if (!target) return JSON.stringify({error: 'Element not found: ' + targetSelector});
                } else {
                    var beforeY = window.scrollY;
                    window.scrollBy(0, $pixels);
                    if (window.scrollY !== beforeY) {
                        var sh = document.documentElement.scrollHeight || document.body.scrollHeight;
                        return JSON.stringify({scrolled: true, element: 'window', direction: '$dir', amount: $amount, scrollY: window.scrollY, scrollHeight: sh, viewportHeight: window.innerHeight});
                    }
                    var best = null;
                    var bestArea = 0;
                    function walk(el, depth) {
                        if (depth > 10) return;
                        var children = el.children;
                        for (var i = 0; i < children.length; i++) {
                            var child = children[i];
                            var st = window.getComputedStyle(child);
                            var oy = st.overflowY;
                            if ((oy === 'auto' || oy === 'scroll') && child.scrollHeight > child.clientHeight + 5) {
                                var area = child.clientWidth * child.clientHeight;
                                if (area > bestArea) { best = child; bestArea = area; }
                            }
                            walk(child, depth + 1);
                        }
                    }
                    walk(document.body, 0);
                    if (best) { target = best; scrolledElement = best.tagName.toLowerCase(); }
                    else {
                        document.documentElement.scrollTop += $pixels;
                        return JSON.stringify({scrolled: true, element: 'document.documentElement', direction: '$dir', amount: $amount, scrollY: document.documentElement.scrollTop});
                    }
                }
                if (target) {
                    target.scrollBy(0, $pixels);
                    return JSON.stringify({scrolled: true, element: scrolledElement, direction: '$dir', amount: $amount, scrollTop: target.scrollTop, scrollHeight: target.scrollHeight, clientHeight: target.clientHeight});
                }
                return JSON.stringify({scrolled: false, error: 'No scrollable target found'});
            })()
        """.trimIndent(), requiresBody = false)
    }

    // -- Hover --

    fun hover(selector: String): String = guardedRead("""
        (function() {
            var el = __oq('${jsQuote(selector)}');
            if (!el) return JSON.stringify({error: 'Element not found: ${jsQuote(selector)}'});
            try { el.dispatchEvent(new PointerEvent('pointerover', {bubbles: true, pointerType: 'mouse'})); } catch (e) {}
            el.dispatchEvent(new MouseEvent('mouseenter', {bubbles: true}));
            el.dispatchEvent(new MouseEvent('mouseover', {bubbles: true}));
            return JSON.stringify({hovered: true, tag: el.tagName, text: (el.innerText || '').substring(0, 100)});
        })()
    """.trimIndent(), requiresBody = false)

    // -- Find Elements --

    fun findElements(selector: String): String = guardedRead("""
        (function() {
            var els = __oqa('${jsQuote(selector)}', 500);
            var results = [];
            var limit = Math.min(els.length, 20);
            var scrollX = window.scrollX || window.pageXOffset || 0;
            var scrollY = window.scrollY || window.pageYOffset || 0;
            for (var i = 0; i < limit; i++) {
                var el = els[i];
                var rect = el.getBoundingClientRect();
                results.push({
                    index: i, tag: el.tagName, id: el.id || null,
                    className: el.className || null,
                    text: (el.innerText || '').substring(0, 80),
                    href: el.href || null,
                    rect: {x: Math.round(rect.x), y: Math.round(rect.y), width: Math.round(rect.width), height: Math.round(rect.height), pageX: Math.round(rect.x + scrollX), pageY: Math.round(rect.y + scrollY), visible: rect.width > 0 && rect.height > 0 && rect.top < window.innerHeight && rect.bottom > 0}
                });
            }
            return JSON.stringify({count: els.length, shown: limit, elements: results});
        })()
    """.trimIndent(), requiresBody = false)

    // -- Get Page Info --

    // [T-android-js-error-detail] Must work on a page without a body: the
    // no-body error of the other read actions points the model here.
    fun getPageInfo(): String = guardedRead("""
        (function() {
            return JSON.stringify({
                url: window.location.href,
                title: document.title,
                scrollY: window.scrollY,
                scrollHeight: document.body ? document.body.scrollHeight : (document.documentElement ? document.documentElement.scrollHeight : 0),
                viewportWidth: window.innerWidth,
                viewportHeight: window.innerHeight,
                readyState: document.readyState,
                forms: document.forms.length,
                links: document.links.length,
                images: document.images.length
            });
        })()
    """.trimIndent(), requiresBody = false)

    // -- Get Backbone --

    fun getBackbone(maxDepth: Int): String = guardedRead("""
        (function() {
            var MAX_DEPTH = $maxDepth;
            var MERGE_THRESHOLD = 10;
            var MIN_SIZE = 8;
            function isVisible(el) {
                if (!el.getBoundingClientRect) return false;
                var st = window.getComputedStyle(el);
                if (st.display === 'none' || st.visibility === 'hidden' || st.opacity === '0') return false;
                var r = el.getBoundingClientRect();
                return r.width >= MIN_SIZE && r.height >= MIN_SIZE;
            }
            var SEMANTIC_TAGS = new Set(['IMG','SVG','VIDEO','CANVAS','INPUT','TEXTAREA','BUTTON','A','SELECT','IFRAME']);
            var SKIP_TAGS = new Set(['SCRIPT','STYLE','NOSCRIPT','BR','HR','META','LINK','TEMPLATE']);
            function isLeaf(el) {
                if (SKIP_TAGS.has(el.tagName)) return false;
                if (SEMANTIC_TAGS.has(el.tagName)) return true;
                var children = el.children;
                for (var i = 0; i < children.length; i++) {
                    if (!SKIP_TAGS.has(children[i].tagName) && isVisible(children[i])) return false;
                }
                return true;
            }
            function rectsClose(a, b) {
                return Math.abs(a.left - b.left) <= MERGE_THRESHOLD && Math.abs(a.top - b.top) <= MERGE_THRESHOLD &&
                       Math.abs(a.right - b.right) <= MERGE_THRESHOLD && Math.abs(a.bottom - b.bottom) <= MERGE_THRESHOLD;
            }
            function shortSelector(el) {
                if (el.id) return '#' + el.id;
                var path = [];
                var cur = el;
                while (cur && cur !== document.body && cur !== document.documentElement) {
                    if (cur.id) { path.unshift('#' + cur.id); break; }
                    var seg = cur.tagName.toLowerCase();
                    var parent = cur.parentElement;
                    if (parent) {
                        var siblings = parent.children;
                        var sameTag = 0, idx = 0;
                        for (var i = 0; i < siblings.length; i++) {
                            if (siblings[i].tagName === cur.tagName) { sameTag++; if (siblings[i] === cur) idx = sameTag; }
                        }
                        if (sameTag > 1) seg += ':nth-of-type(' + idx + ')';
                    }
                    path.unshift(seg);
                    cur = parent;
                }
                if (path.length > 3 && path[0].charAt(0) === '#') path = [path[0]].concat(path.slice(-2));
                else if (path.length > 2) path = path.slice(-2);
                return path.join(' > ');
            }
            function getText(el) { return ((el.innerText || el.textContent || '').trim()).substring(0, 120); }
            function hasMeaningfulContent(el, rect) {
                if (rect.width < 12 || rect.height < 12) return false;
                if (getText(el).length > 1) return true;
                if (['INPUT','TEXTAREA','SELECT','BUTTON'].indexOf(el.tagName) >= 0) return true;
                if (el.tagName === 'IMG' && rect.width >= 24 && rect.height >= 24) return true;
                if (['VIDEO','CANVAS','IFRAME'].indexOf(el.tagName) >= 0) return true;
                if (el.tagName === 'A' && el.href && el.href.indexOf('javascript:') !== 0) return true;
                return false;
            }
            var allEls = document.body.querySelectorAll('*');
            var leaves = [];
            for (var i = 0; i < allEls.length; i++) {
                var el = allEls[i];
                if (isVisible(el) && isLeaf(el)) {
                    var r = el.getBoundingClientRect();
                    if (hasMeaningfulContent(el, r)) leaves.push(el);
                }
            }
            var seen = new Set();
            var representatives = [];
            var mergedCount = 0;
            for (var i = 0; i < leaves.length; i++) {
                var rep = leaves[i];
                var cur = rep.parentElement;
                while (cur && cur !== document.body && cur !== document.documentElement) {
                    if (!isVisible(cur)) break;
                    if (rectsClose(rep.getBoundingClientRect(), cur.getBoundingClientRect())) { rep = cur; mergedCount++; }
                    else break;
                    cur = cur.parentElement;
                }
                if (!seen.has(rep)) { seen.add(rep); representatives.push(rep); }
            }
            var ancestorMap = new Map();
            for (var i = 0; i < representatives.length; i++) {
                var cur = representatives[i].parentElement;
                var depth = 0;
                while (cur && cur !== document.body && cur !== document.documentElement && depth < 6) {
                    if (!ancestorMap.has(cur)) ancestorMap.set(cur, 0);
                    ancestorMap.set(cur, ancestorMap.get(cur) + 1);
                    cur = cur.parentElement; depth++;
                }
            }
            var groupNodes = [];
            ancestorMap.forEach(function(count, el) {
                if (count >= 2 && !seen.has(el) && isVisible(el)) { seen.add(el); groupNodes.push(el); }
            });
            var allReps = representatives.concat(groupNodes);
            var nodes = allReps.map(function(el) {
                var r = el.getBoundingClientRect();
                var info = {el: el, tag: el.tagName, rect: {x: Math.round(r.x), y: Math.round(r.y), w: Math.round(r.width), h: Math.round(r.height)}, area: r.width * r.height, children: [], isGroup: groupNodes.indexOf(el) >= 0};
                if (el.id) info.id = el.id;
                var cn = el.className && typeof el.className === 'string' ? el.className.trim().split(/\s+/).slice(0, 2).join(' ') : '';
                if (cn) info.className = cn;
                info.selector = shortSelector(el);
                if (!info.isGroup) { var txt = getText(el); if (txt) info.text = txt; }
                if (el.tagName === 'IMG') { info.src = (el.src || '').substring(0, 120); info.imgSize = el.naturalWidth + 'x' + el.naturalHeight; }
                if (el.tagName === 'A' && el.href && el.href.indexOf('javascript:') !== 0) {
                    try { var u = new URL(el.href); info.href = u.pathname + (u.search ? u.search.substring(0, 40) : ''); } catch(e) { info.href = el.href.substring(0, 80); }
                }
                // [T-android-browser-password-redact] A password field's value is
                // redacted at capture, so the plaintext never enters the node tree
                // (and never reaches the model). Whether it is filled is still
                // reported: the agent needs that to drive a login form. iOS parity
                // (BrowserUseJavaScript.swift).
                if (['INPUT','TEXTAREA','SELECT'].indexOf(el.tagName) >= 0) { info.inputType = el.type || null; if (el.value) info.value = (el.type === 'password') ? '[redacted]' : el.value.substring(0, 60); if (el.placeholder) info.placeholder = el.placeholder.substring(0, 60); }
                var role = el.getAttribute('role'); if (role) info.role = role;
                return info;
            });
            nodes.sort(function(a, b) { return b.area - a.area; });
            function domContains(a, b) { return a.el.contains(b.el); }
            var roots = [];
            for (var i = 0; i < nodes.length; i++) {
                var node = nodes[i]; var bestParent = null; var bestArea = Infinity;
                for (var j = 0; j < i; j++) {
                    if (nodes[j].el !== node.el && domContains(nodes[j], node) && nodes[j].area < bestArea) { bestParent = nodes[j]; bestArea = nodes[j].area; }
                }
                if (bestParent) bestParent.children.push(node); else roots.push(node);
            }
            function prune(node) {
                for (var i = 0; i < node.children.length; i++) prune(node.children[i]);
                if (node.isGroup && node.children.length === 1 && !node.text) {
                    var child = node.children[0];
                    node.children = child.children;
                    if (child.text && !node.text) node.text = child.text;
                    if (child.href && !node.href) node.href = child.href;
                    if (child.src) { node.src = child.src; node.imgSize = child.imgSize; }
                    if (!node.id && child.id) node.id = child.id;
                    node.tag = child.tag; node.selector = child.selector; node.isGroup = false;
                }
                node.children = node.children.filter(function(c) { return !(c.isGroup && c.children.length === 0 && !c.text); });
            }
            for (var i = 0; i < roots.length; i++) prune(roots[i]);
            roots = roots.filter(function(r) { return !(r.isGroup && r.children.length === 0 && !r.text); });
            function trimDepth(node, depth) { if (depth >= MAX_DEPTH) { node.children = []; return; } for (var i = 0; i < node.children.length; i++) trimDepth(node.children[i], depth + 1); }
            for (var i = 0; i < roots.length; i++) trimDepth(roots[i], 1);
            var totalNodes = 0, maxD = 0;
            var sX = window.scrollX || window.pageXOffset || 0;
            var sY = window.scrollY || window.pageYOffset || 0;
            function ser(node, depth) {
                totalNodes++; if (depth > maxD) maxD = depth;
                var o = {tag: node.tag};
                if (node.id) o.id = node.id;
                if (node.className) o.cls = node.className;
                o.sel = node.selector;
                if (node.role) o.role = node.role;
                if (node.text) o.text = node.text;
                if (node.href) o.href = node.href;
                if (node.src) o.img = node.imgSize + ' ' + node.src;
                if (node.inputType !== undefined) o.input = node.inputType + (node.value ? ' val=' + node.value : '') + (node.placeholder ? ' ph=' + node.placeholder : '');
                o.rect = node.rect.x + ',' + node.rect.y + ' ' + node.rect.w + 'x' + node.rect.h;
                o.pageXY = (node.rect.x + sX) + ',' + (node.rect.y + sY);
                if (node.children.length > 0) o.children = node.children.map(function(c) { return ser(c, depth + 1); });
                return o;
            }
            var tree = roots.map(function(r) { return ser(r, 1); });
            return JSON.stringify({backbone: tree, nodeCount: totalNodes, depth: maxD, merged: mergedCount});
        })()
    """.trimIndent())

    // -- Fetch (async IIFE) --

    fun fetch(url: String): String {
        val escaped = url.replace("\\", "\\\\").replace("\"", "\\\"").replace("\n", "\\n")
        return """
            (async function() {
                try {
                    const resp = await fetch("$escaped");
                    const buf = await resp.arrayBuffer();
                    const bytes = new Uint8Array(buf);
                    let binary = '';
                    for (let i = 0; i < bytes.length; i++) binary += String.fromCharCode(bytes[i]);
                    const b64 = btoa(binary);
                    return JSON.stringify({
                        base64: b64,
                        contentType: resp.headers.get('content-type') || '',
                        contentDisposition: resp.headers.get('content-disposition') || '',
                        status: resp.status,
                        url: resp.url,
                        size: bytes.length
                    });
                } catch(e) {
                    return JSON.stringify({error: e.message});
                }
            })()
        """.trimIndent()
    }
}

// BEGIN BrowserJSResult
/**
 * [T-android-js-error-detail] One reading of a `WebView.evaluateJavascript`
 * result for the action scripts in [BrowserUseJS], which always return a
 * JSON string. Android hands the callback a bare `null` both when the script
 * evaluated to null/undefined and when it THREW - the exception never
 * reaches Kotlin - so for these scripts `null` means "failed, reason
 * unknown". It used to be reported as the success text "null" (get_text,
 * get_readable, get_page_info, scroll) or as org.json's misleading
 * "Value null ... cannot be converted to JSONObject" (get_backbone).
 *
 * Only for scripts that must return. execute_js does not come through here:
 * a user script may legitimately return null, and its value arrives over the
 * `__minis__` bridge, not this callback.
 */
object BrowserJSResult {

    /** The tool-facing error for a must-return script that produced nothing. */
    const val NO_RESULT_ERROR =
        "JavaScript error: the page script stopped without returning a result. " +
            "Android WebView does not report the exception, so the reason is unknown - " +
            "often the page was mid-navigation or is not an HTML page. Call get_page_info, then retry."

    /**
     * Decodes the raw callback value: a JSON string literal is unquoted, any
     * other JSON value (number, object) is returned as written, and JS
     * null/undefined - or a thrown exception - is `null`.
     */
    fun decode(callbackValue: String?): String? {
        if (callbackValue == null || callbackValue == "null") return null
        if (callbackValue.length >= 2 && callbackValue.startsWith("\"") && callbackValue.endsWith("\"")) {
            return try {
                org.json.JSONObject("{\"v\":$callbackValue}").getString("v")
            } catch (_: Exception) {
                callbackValue
            }
        }
        return callbackValue
    }

    sealed interface Outcome {
        /** The script produced nothing: it threw, or did not parse. */
        data object NoResult : Outcome
        /** The script returned `{error: …}`. */
        data class ScriptError(val message: String) : Outcome
        data class Json(val json: org.json.JSONObject) : Outcome
        /** Not a JSON object; passed through as text, as before. */
        data class Text(val text: String) : Outcome
    }

    fun classify(decoded: String?): Outcome {
        if (decoded == null) return Outcome.NoResult
        val json = try { org.json.JSONObject(decoded) } catch (_: Exception) { null }
            ?: return Outcome.Text(decoded)
        return if (json.has("error")) Outcome.ScriptError(json.getString("error")) else Outcome.Json(json)
    }

    /**
     * execute_js's error when its wrapped script never ran. [detail] is the
     * [BrowserUseJS.syntaxCheck] result:
     * - "SyntaxError: …" → shown as is;
     * - '' (it compiles on its own) → not a plain syntax error: the page
     *   navigated away during injection, or the script breaks out of the
     *   async wrapper (e.g. a stray `})`);
     * - anything else (CSP refused the check with an EvalError, or the check
     *   itself failed) → the generic text.
     */
    fun syntaxErrorMessage(detail: String?): String = when {
        detail != null && detail.startsWith("SyntaxError") ->
            "JavaScript error: the script does not parse, so it never ran - $detail"
        detail == "" ->
            "JavaScript error: the script did not run. It compiles on its own, so either the page navigated " +
                "away while it was injected, or the script breaks out of execute_js's async wrapper " +
                "(e.g. a stray `})`). Retry, or simplify the script."
        else ->
            "JavaScript error: the script does not parse, so it never ran (a syntax error; this page " +
                "does not report the details). Check for unbalanced braces, parentheses or quotes."
    }
}
// END BrowserJSResult
