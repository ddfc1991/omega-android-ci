function (bridgeName, secret) {
  // [omegabot 1.0.12] Page script for the Mika browser engine (com.mibot.cap.web.PageScript).
  // 1.0.11 and earlier shipped WITHOUT this asset: PageScript.source threw FileNotFoundException on the first
  // read of the page, so snapshot / click / type / find_elements all failed on the Mika engine.
  // Contract (see PageScript.kt): one non-enumerable function window[bridgeName](key) that returns the API only for
  // the right secret. Every method returns plain JSON data; async work stores its result under a token for take().
  // Runs with the page's real globals (no whitelist sandbox).
  'use strict';
  var W = window, D = document;
  try { if (Object.prototype.hasOwnProperty.call(W, bridgeName)) return; } catch (e) {}
  var maps = {};          // snapshot key -> [elements]
  var mapOrder = [];
  var results = {};       // token -> result
  var blobs = {};         // token -> {mime, b64, at}
  var lazy = {};          // token -> {x, y}
  var lastDownload = {};  // url -> download name (recorded on click)
  var mut = 0;
  try {
    new MutationObserver(function (list) { mut += list.length; })
      .observe(D, { subtree: true, childList: true, attributes: true, characterData: true });
  } catch (e) {}
  try {
    D.addEventListener('click', function (ev) {
      var a = ev.target && ev.target.closest && ev.target.closest('a[download]');
      if (a && a.href) lastDownload[a.href] = a.getAttribute('download') || '';
    }, true);
  } catch (e) {}

  var SECRET_AC = ['current-password', 'new-password', 'cc-number', 'cc-csc', 'cc-exp', 'cc-exp-month', 'cc-exp-year', 'one-time-code'];
  function isSecret(el) {
    if (!el || el.tagName !== 'INPUT') return false;
    var t = (el.type || '').toLowerCase();
    if (t === 'password' || t === 'hidden') return true;
    var ac = (el.getAttribute('autocomplete') || '').toLowerCase();
    return SECRET_AC.indexOf(ac) >= 0;
  }
  function roots() {
    var out = [D], i = 0;
    while (i < out.length && out.length < 60) {
      var r = out[i++], all;
      try { all = r.querySelectorAll('*'); } catch (e) { continue; }
      for (var k = 0; k < all.length && k < 20000; k++) {
        var e = all[k];
        if (e.shadowRoot) out.push(e.shadowRoot);
        if (e.tagName === 'IFRAME' || e.tagName === 'FRAME') {
          try { var cd = e.contentDocument; if (cd && cd.documentElement) out.push(cd); } catch (x) {}
        }
      }
    }
    return out;
  }
  function frameOffset(el) {
    var x = 0, y = 0, doc = el.ownerDocument, guard = 0;
    while (doc && doc !== D && guard++ < 10) {
      var fe = doc.defaultView && doc.defaultView.frameElement;
      if (!fe) break;
      var r = fe.getBoundingClientRect();
      x += r.left; y += r.top; doc = fe.ownerDocument;
    }
    return [x, y];
  }
  function rectOf(el) {
    var r = el.getBoundingClientRect(), o = frameOffset(el);
    return { left: r.left + o[0], top: r.top + o[1], width: r.width, height: r.height };
  }
  function visible(el, r) {
    if (r.width < 1 || r.height < 1) return false;
    if (r.top > W.innerHeight || r.left > W.innerWidth || r.top + r.height < 0 || r.left + r.width < 0) return false;
    try {
      var st = (el.ownerDocument.defaultView || W).getComputedStyle(el);
      if (st.visibility === 'hidden' || st.display === 'none' || Number(st.opacity) === 0) return false;
    } catch (e) {}
    return true;
  }
  var CLICK_TAGS = { A: 1, BUTTON: 1, SELECT: 1, SUMMARY: 1, LABEL: 1, OPTION: 1, 'UNI-BUTTON': 1 };
  function roleOf(el) {
    var ar = el.getAttribute && el.getAttribute('role');
    if (ar) return ar;
    var t = el.tagName;
    if (t === 'A') return 'link';
    if (t === 'BUTTON' || t === 'UNI-BUTTON') return 'button';
    if (t === 'INPUT') {
      var ty = (el.type || 'text').toLowerCase();
      if (ty === 'file') return 'file';
      if (ty === 'checkbox') return 'checkbox';
      if (ty === 'radio') return 'radio';
      if (ty === 'submit' || ty === 'button' || ty === 'reset') return 'button';
      return 'textbox';
    }
    if (t === 'TEXTAREA') return 'textbox';
    if (t === 'SELECT') return 'combobox';
    if (t === 'IMG') return 'image';
    if (/^H[1-6]$/.test(t)) return 'heading';
    if (el.isContentEditable) return 'textbox';
    return 'text';
  }
  function clickable(el) {
    if (CLICK_TAGS[el.tagName]) return true;
    if (el.tagName === 'INPUT') return true;
    if (el.onclick || (el.getAttribute && (el.getAttribute('onclick') || el.getAttribute('role') === 'button' || el.getAttribute('tabindex') === '0'))) return true;
    try { if ((el.ownerDocument.defaultView || W).getComputedStyle(el).cursor === 'pointer') return true; } catch (e) {}
    return false;
  }
  function editable(el) {
    if (el.tagName === 'TEXTAREA') return !el.disabled && !el.readOnly;
    if (el.tagName === 'INPUT') {
      var ty = (el.type || 'text').toLowerCase();
      return ['text', 'search', 'email', 'url', 'tel', 'password', 'number', ''].indexOf(ty) >= 0 && !el.disabled && !el.readOnly;
    }
    return !!el.isContentEditable;
  }
  function scrollable(el) {
    try {
      var st = (el.ownerDocument.defaultView || W).getComputedStyle(el);
      return (st.overflowY === 'auto' || st.overflowY === 'scroll') && el.scrollHeight > el.clientHeight + 5;
    } catch (e) { return false; }
  }
  function ownText(el) {
    var s = '';
    for (var c = el.firstChild; c; c = c.nextSibling) if (c.nodeType === 3) s += c.nodeValue;
    return s.replace(/\s+/g, ' ').trim();
  }
  function nameOf(el, role) {
    if (isSecret(el)) return el.getAttribute('aria-label') || el.placeholder || el.name || '';
    var n = el.getAttribute && (el.getAttribute('aria-label') || el.getAttribute('title'));
    if (n) return n.trim().slice(0, 120);
    if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA') return (el.value || el.placeholder || el.name || '').slice(0, 120);
    if (el.tagName === 'IMG') return (el.alt || '').slice(0, 120);
    if (role === 'text') return ownText(el).slice(0, 160);
    return ((el.innerText || el.textContent || '') + '').replace(/\s+/g, ' ').trim().slice(0, 120);
  }
  function tree(key) {
    var els = [], nodes = [], rs = roots(), trunc = false, active = D.activeElement;
    for (var i = 0; i < rs.length; i++) {
      var all;
      try { all = rs[i].querySelectorAll('*'); } catch (e) { continue; }
      for (var k = 0; k < all.length; k++) {
        var el = all[k];
        var tn = el.tagName;
        if (tn === 'SCRIPT' || tn === 'STYLE' || tn === 'NOSCRIPT' || tn === 'HEAD' || tn === 'META' || tn === 'LINK' || tn === 'HTML' || tn === 'BODY') continue;
        var role = roleOf(el), c = clickable(el), e = editable(el), s = scrollable(el);
        if (role === 'text' && !c && !e && !s && !ownText(el)) continue;
        var r = rectOf(el);
        if (!visible(el, r)) continue;
        if (els.length >= 400) { trunc = true; break; }
        var o = { r: role, n: nameOf(el, role), x: Math.round(r.left), y: Math.round(r.top), w: Math.round(r.width), h: Math.round(r.height) };
        if (el.id) o.id = el.id;
        if (c) o.c = 1; if (e) o.e = 1; if (s) o.s = 1;
        if (el === active) o.f = 1;
        if (isSecret(el)) o.pw = 1;
        if (el.placeholder) o.ph = el.placeholder;
        if ((el.type || '').toLowerCase() === 'search' || el.getAttribute('role') === 'searchbox') o.sr = 1;
        els.push(o); nodes.push(el);
      }
      if (trunc) break;
    }
    if (key) {
      maps[key] = nodes;
      mapOrder = mapOrder.filter(function (k) { return k !== key; }); mapOrder.push(key);
      while (mapOrder.length > 6) delete maps[mapOrder.shift()];
    }
    maps.__last = nodes;
    return { els: els, vw: W.innerWidth, vh: W.innerHeight, dpr: W.devicePixelRatio || 1, trunc: trunc, mut: mut };
  }
  function node(ref, key) {
    var list = maps[key || '__last'] || maps.__last || [];
    var n = parseInt(String(ref).replace(/^@?e?/, ''), 10);
    if (!(n >= 1)) return null;
    var el = list[n - 1];
    if (!el || !el.isConnected) return null;
    return el;
  }
  function center(el) {
    var r = rectOf(el);
    var l = Math.max(0, r.left), t = Math.max(0, r.top);
    var rr = Math.min(W.innerWidth, r.left + r.width), b = Math.min(W.innerHeight, r.top + r.height);
    if (rr <= l || b <= t) return null;
    return [Math.round((l + rr) / 2), Math.round((t + b) / 2)];
  }
  function hash(s) { var h = 0; for (var i = 0; i < s.length; i++) h = (h * 31 + s.charCodeAt(i)) | 0; return h; }
  function bodyText() { return ((D.body && D.body.innerText) || '') + ''; }
  function readAll(max, offset) {
    var text = bodyText().replace(/[ \t]+/g, ' ').replace(/\n{3,}/g, '\n\n').trim();
    var start = Math.min(offset, text.length), end = Math.min(text.length, start + max);
    var links = [], imgs = [];
    var as = D.querySelectorAll('a[href]');
    for (var i = 0; i < as.length && links.length < 200; i++) links.push({ text: (as[i].innerText || '').trim().slice(0, 120), url: as[i].href });
    var im = D.querySelectorAll('img[src]');
    for (var j = 0; j < im.length && imgs.length < 100; j++) imgs.push({ alt: im[j].alt || '', url: im[j].src });
    var o = { ok: true, url: location.href, title: D.title, text: text.slice(start, end), links: links, images: imgs, truncated: end < text.length };
    if (end < text.length) o.nextOffset = end;
    return o;
  }
  function scrollDown(screens, done) {
    var n = 0;
    (function step() {
      if (n++ >= screens) { done(); return; }
      W.scrollBy(0, W.innerHeight);
      setTimeout(step, 250);
    })();
  }
  var api = {
    tree: function (key) { return tree(key); },
    refNodes: function (key) { return maps[key || '__last'] || maps.__last || null; },
    facts: function () {
      var pw = !!D.querySelector('input[type=password]');
      var frames = [];
      var fs = D.querySelectorAll('iframe[src],frame[src]');
      for (var i = 0; i < fs.length; i++) {
        try { if (!fs[i].contentDocument) frames.push(fs[i].src); } catch (e) { frames.push(fs[i].src); }
      }
      return { password: pw, frames: frames };
    },
    mutationCount: function () { return mut; },
    centerOf: function (ref, key) {
      var el = node(ref, key); if (!el) return null;
      try { el.scrollIntoView({ block: 'center', inline: 'center' }); } catch (e) {}
      return center(el);
    },
    hitTest: function (ref, key) {
      var el = node(ref, key); if (!el) return { k: 'gone' };
      var c = center(el); if (!c) return { k: 'offscreen' };
      var top = D.elementFromPoint(c[0], c[1]);
      if (!top) return { k: 'offscreen' };
      if (top === el || el.contains(top) || top.contains(el) || (top.shadowRoot && top.contains(el)) || top.tagName === 'IFRAME') return { k: 'hit', x: c[0], y: c[1] };
      var host = el.getRootNode && el.getRootNode().host;
      if (host && (host === top || host.contains(top))) return { k: 'hit', x: c[0], y: c[1] };
      return { k: 'obscured', by: nameOf(top, roleOf(top)) || top.tagName.toLowerCase() };
    },
    startBlob: function (token, url, maxBytes) {
      fetch(url).then(function (r) { return r.blob(); }).then(function (b) {
        if (b.size > maxBytes) { results[token] = { ok: false, error: 'too_large' }; return; }
        // length = base64 characters (BlobChunks counts characters, not bytes)
        var fr = new FileReader();
        fr.onload = function () {
          var s = String(fr.result), i = s.indexOf(',');
          var b64 = i >= 0 ? s.slice(i + 1) : '';
          blobs[token] = { b64: b64, at: Date.now() };
          results[token] = { ok: true, mime: b.type || '', length: b64.length };
        };
        fr.onerror = function () { results[token] = { ok: false, error: 'unreadable' }; };
        fr.readAsDataURL(b);
      }).catch(function (e) { results[token] = { ok: false, error: 'unreadable', message: String(e) }; });
      return true;
    },
    blobChunk: function (token, received) {
      var b = blobs[token]; if (!b) return '';
      // received = base64 characters already taken; chunks stay under BlobChunks.CHUNK (1 MiB characters)
      return b.b64.slice(received, received + 262144);
    },
    blobDone: function (token) { delete blobs[token]; delete results[token]; return true; },
    downloadName: function (url) {
      if (Object.prototype.hasOwnProperty.call(lastDownload, url)) return lastDownload[url] || null;
      var as = D.querySelectorAll('a[download]');
      for (var i = 0; i < as.length; i++) if (as[i].href === url) return as[i].getAttribute('download') || null;
      return null;
    },
    navStatus: function () {
      try { var n = performance.getEntriesByType('navigation')[0]; return (n && n.responseStatus) || null; } catch (e) { return null; }
    },
    isActive: function (ref, key) {
      var el = node(ref, key); if (!el) return false;
      var a = D.activeElement;
      while (a && a.shadowRoot && a.shadowRoot.activeElement) a = a.shadowRoot.activeElement;
      return !!a && (a === el || el.contains(a));
    },
    fieldValue: function (ref, key) {
      var el = ref == null ? D.activeElement : node(ref, key);
      if (!el) return { k: 'none' };
      if (isSecret(el)) return { k: 'password', len: (el.value || '').length };
      if (el.tagName === 'INPUT' || el.tagName === 'TEXTAREA' || el.tagName === 'SELECT') return { k: 'text', v: String(el.value || '') };
      if (el.isContentEditable) return { k: 'text', v: (el.innerText || '') + '' };
      return { k: 'none' };
    },
    startRead: function (token, max, offset, scroll) {
      var x = W.scrollX, y = W.scrollY;
      if (scroll && offset === 0) {
        scrollDown(5, function () { results[token] = readAll(max, offset); W.scrollTo(x, y); });
      } else {
        results[token] = readAll(max, offset);
      }
      return true;
    },
    startDigest: function (token, opts) {
      // The structured digest (PageDigest) is not implemented by this page script; PageScript.digest() treats an
      // error object as "not available" and the caller falls back to the plain read.
      results[token] = { error: 'digest_unavailable' };
      return true;
    },
    contentSample: function () { var t = bodyText(); return [t.length, hash(t.slice(0, 4000))]; },
    startLazy: function (token) {
      lazy[token] = { x: W.scrollX, y: W.scrollY };
      scrollDown(5, function () { results[token] = true; });
      return true;
    },
    endLazy: function (token) { var p = lazy[token]; if (p) W.scrollTo(p.x, p.y); delete lazy[token]; delete results[token]; return true; },
    scrollState: function (ref, key) {
      if (ref == null) return [Math.round(W.scrollX), Math.round(W.scrollY)];
      var el = node(ref, key); if (!el) return null;
      return [Math.round(el.scrollLeft), Math.round(el.scrollTop)];
    },
    take: function (token) {
      if (!Object.prototype.hasOwnProperty.call(results, token)) return null;
      var r = results[token];
      if (!blobs[token]) delete results[token];
      return r;
    },
    discard: function (token) { delete results[token]; delete blobs[token]; delete lazy[token]; return true; }
  };
  var gate = function (k) { return k === secret ? api : null; };
  try { Object.defineProperty(W, bridgeName, { value: gate, enumerable: false, configurable: true, writable: false }); }
  catch (e) { W[bridgeName] = gate; }
}
