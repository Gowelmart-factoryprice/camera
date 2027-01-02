// Runs before the camera page's own code, only inside the Android app. It gives the page what a WebView lacks: sharing files, saving to Downloads, clipboard, keeping the screen on.
(function () {
  var B = window.GWNative, N = navigator, SITE = window.GWTEAM === 's', UP = null;
  // the main site shows its pages in a frame while it is in full screen: the frame uses the first page's way to the app
  if (window.top !== window) { try { UP = SITE && window.top.GWBR; } catch (e) { } if (!UP) return; } else if (!B) return;
  var n = 0, W = {}, line = Promise.resolve(), PART = 768 * 1024;
  if (!UP) B.onmessage = function (e) { var m = JSON.parse(e.data), w = W[m.id]; if (m.eye) return seen(m); if (!w) return; delete W[m.id]; if (m.ok) w[0](m); else { var x = new Error(m.error || 'failed'); w[1](x); } };
  function call(o) { return new Promise(function (ok, no) { o.id = ++n; W[o.id] = [ok, no]; B.postMessage(JSON.stringify(o)); }); }
  // Scan QC: what the phone's own camera tells. c = the codes of one picture, l = lines of printed text, s = how the camera is
  function seen(m) { if (m.c) { if (window.GWCodesOn) window.GWCodesOn(m.eye, m.c, m.i); } else if ('l' in m) { if (window.GWTextOn) window.GWTextOn(m.eye, m.l, m.i); } else if (window.GWCamState) { var s = m.s, k = m.eye; delete m.s; delete m.eye; window.GWCamState(k, s, m); } }
  function def(o, k, v) { try { Object.defineProperty(o, k, { value: v, configurable: true, writable: true }); } catch (e) { } }
  function b64(b) { return new Promise(function (ok, no) { var r = new FileReader(); r.onload = function () { ok(String(r.result).split(',')[1] || ''); }; r.onerror = function () { no(r.error); }; r.readAsDataURL(b); }); }
  // a file goes over in pieces, one file at a time, so a long video never fills the memory
  function hand(blob, name) {
    var go = function () {
      return call({ do: 'new', name: name }).then(function (m) {
        var f = m.f, at = 0; return (function next() {
          if (at >= blob.size) return f; var p = blob.slice(at, at + PART); at += PART;
          return b64(p).then(function (d) { return call({ do: 'part', f: f, d: d }); }).then(next);
        })();
      });
    };
    var r = line.then(go); line = r.catch(function () { }); return r;
  }
  if (UP) { call = UP.call; hand = UP.hand; } else if (SITE) window.GWBR = { call: call, hand: hand };
  function files(o) { return o && o.files ? [].slice.call(o.files) : []; }
  def(N, 'canShare', function (o) { return !!o && (files(o).length > 0 || !!(o.text || o.url || o.title)); });
  def(N, 'share', function (o) {
    o = o || {}; return files(o).reduce(function (p, f) { return p.then(function (L) { return hand(f, f.name).then(function (k) { return L.concat(k); }); }); }, Promise.resolve([]))
      .then(function (L) { return call({ do: 'share', files: L, text: [o.text, o.url].filter(Boolean).join('\n'), title: o.title || '' }); }).then(function () { });
  });
  var click = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (!keep(this)) return click.call(this);
  };
  function keep(a) {
    if (!a.hasAttribute('download') || !(SITE ? /^(blob:|data:|https:\/\/gowelmart-factoryprice\.github\.io\/)/ : /^blob:/).test(a.href)) return false;
    var name = a.download || (SITE && a.href.split(/[?#]/)[0].split('/').pop()) || 'photo.jpg';
    fetch(a.href).then(function (r) { return r.blob(); }).then(function (b) { return hand(b, name); }).then(function (f) { return call({ do: 'save', f: f }); }).catch(function () { call({ do: 'say', text: 'Could not save. Is the phone full?' }); });
    return true;
  }
  var clip = { writeText: function (t) { return call({ do: 'copy', text: String(t) }).then(function () { }); } };
  if (N.clipboard) def(N.clipboard, 'writeText', clip.writeText); else def(N, 'clipboard', clip);
  if (!N.wakeLock) def(N, 'wakeLock', { request: function () { return call({ do: 'awake', on: true }).then(function () { return { release: function () { return call({ do: 'awake', on: false }).then(function () { }); }, addEventListener: function () { } }; }); } });
  // the page then knows that it is an installed app: no "Install as app", the right help texts
  def(N, 'standalone', true);
  // light or dark, chosen on the page: the phone's bars take its colour
  if (window.GWTEAM) {
  var bar = '', look = function () {
    var m = document.querySelector('meta[name=theme-color]'), c = m && m.content || document.body && getComputedStyle(document.body).backgroundColor || '', p = c.match(/^rgb\((\d+), (\d+), (\d+)\)$/);
    if (p) c = '#' + p.slice(1).map(function (x) { return ('0' + (+x).toString(16)).slice(-2); }).join(''); if (/^#[0-9a-f]{6}$/i.test(c) && c !== bar) { bar = c; call({ do: 'bar', c: c }); }
  };
  if (!UP) document.addEventListener('DOMContentLoaded', function () { look(); new MutationObserver(function () { setTimeout(look, 0); }).observe(document.documentElement, { attributes: true, attributeFilter: ['data-theme'] }); });
  }
  if (SITE) {
    // a link that is tapped, and scripts that send the tap themselves
    document.addEventListener('click', function (e) { var a = e.target && e.target.closest && e.target.closest('a[download]'); if (a && !e.defaultPrevented && keep(a)) e.preventDefault(); });
    // the menu then offers "Reload page" in place of "Install as app"
    var mm = window.matchMedia; window.matchMedia = function (q) { return mm.call(window, /^\s*\(display-mode:\s*standalone\)\s*$/.test(q) ? 'all' : q); };
    // there are no tabs: a page of this site opens here, another one outside, and an empty window (the printed order) goes to the phone's print window
    window.open = function (u) {
      if (u) { var a = document.createElement('a'); a.href = u; click.call(a); return window; }
      var t = '', w = { closed: false, focus: function () { }, blur: function () { }, close: function () { w.closed = true; }, print: function () { call({ do: 'print', html: t, title: (t.match(/<title>([^<]*)/) || [])[1] || 'GoWelMart' }); } };
      w.document = { write: function (s) { t += s; }, writeln: function (s) { t += s + '\n'; }, open: function () { t = ''; }, close: function () { }, title: '' }; return w;
    };
    window.print = function () { call({ do: 'print', title: document.title }); };
  } else if (window.GWTEAM) {
    // Scan QC with the phone's own camera, drawn on top of the page in the given rectangle (Eye.java). id = a number of the page, one camera at a time
    if (window.GWEYE) {
      var eye = function (id, w, o) { o = o || {}; o.do = 'eye'; o.n = id; o.go = w; call(o).catch(function () { }); }, last = 0;
      var at = function (x, y, w, h, o) { o = o || {}; return { x: x, y: y, w: w, h: h, vw: window.innerWidth, r: +o.r || 0, light: !!o.light, shape: !!o.shape, saver: o.saver == null ? undefined : !!o.saver, line: o.line == null || isNaN(+o.line) ? undefined : +o.line }; };
      window.GWScanCamApp = {
        v: function () { return 2; },
        looks: 1,      // open and place take a sixth value: { r: round corners, light: the app's own light button, shape: a button that answers with the state 'shape' }
        open: function (id, x, y, w, h, o) { last = id; eye(id, 'open', at(x, y, w, h, o)); },
        place: function (id, x, y, w, h, o) { eye(id, 'place', at(x, y, w, h, o)); },
        read: function (id) { eye(id, 'text'); },
        light: function (on) { eye(last, 'light', { on: !!on }); },
        saver: function (on) { eye(last, 'saver', { on: !!on }); },      // since 1.6: fewer looks when nothing changes, pause after a minute without a box; states 'pause' and 'go'
        done: function (on) { eye(last, 'done', { on: !!on }); },      // since 1.7: false = something of this box is missing, no rest; true = all is read
        line: function (y, a, b) { eye(last, 'line', { y: y == null || isNaN(+y) ? -1 : +y, x1: +a || 0, x2: b == null || isNaN(+b) ? 1 : +b }); },      // since 1.8: barcode only, a red line at y (0 to 1 of the picture's height), -1 = off; state 'line' { y, end } when a finger moves it. Since 1.9 also where it begins and ends, 0 to 1 of the width
        mark: function (c, ms) { eye(last, 'mark', { c: c, ms: ms || 600 }); },
        close: function (id) { eye(id, 'close'); }
      };
    }
    // the page asks first whether the location is allowed
    if (!N.permissions) def(N, 'permissions', {});
    var query = N.permissions.query && N.permissions.query.bind(N.permissions);
    def(N.permissions, 'query', function (o) { if (!o || o.name !== 'geolocation') return query ? query(o) : Promise.reject(new TypeError('unknown')); return call({ do: 'place' }).then(function (m) { return { state: m.state, onchange: null }; }); });
    // the Sheet's answers: a link that has stopped, or one of the other team, is told to the app, which asks for the right one
    var get = window.fetch, told = 0, tell = function (w) { if (!told) { told = 1; call({ do: 'link', why: w }).catch(function () { }); } };
    window.fetch = function (u) {
      var p = get.apply(this, arguments); if (!/^https:\/\/script\.google\.com\/macros\/s\/[\w-]+\/exec\?p=1$/.test(String(u && u.url || u))) return p;
      return p.then(function (r) { r.clone().json().then(function (j) { if (!j) return; if (!j.ok) { if (j.error === 'bad link') tell('bad'); else if (j.error === 'not approved') tell('device'); } else if ((j.side === 'p' || j.side === 'q') && j.side !== window.GWTEAM) tell('team'); }).catch(function () { }); return r; });
    };
    // photos shared to the app: put where the page's own service worker puts them, then the page is opened the way it does it
    window.GWShared = function (L) {
      var at = location.href.split(/[?#]/)[0];
      L.reduce(function (p, f, k) {
        return p.then(function (A) {
          var P = [], n = 0; return (function next() { if (n >= f.s) return A.concat(new Blob(P, { type: /\.png$/i.test(f.n) ? 'image/png' : 'image/jpeg' })); return call({ do: 'give', k: k, at: n }).then(function (m) { var s = atob(m.d), b = new Uint8Array(s.length); for (var i = 0; i < b.length; i++) b[i] = s.charCodeAt(i); n += b.length; P.push(b); return next(); }); })();
        });
      }, Promise.resolve([])).then(function (A) {
        return caches.delete('gwq-shared').then(function () { return caches.open('gwq-shared'); }).then(function (c) { return Promise.all(A.map(function (b, i) { return c.put(at + 'shared-' + i, new Response(b, { headers: { 'Content-Type': b.type, 'x-name': encodeURIComponent(L[i].n), 'x-time': String(L[i].t) } })); })); });
      }).then(function () { location.replace(at + '?shared=1' + location.hash); }, function () { location.replace(at + '?shared=0' + location.hash); });
    };
  }
  // the browser's own location button does not work here; the page's own button does
  try { delete window.HTMLGeolocationElement; } catch (e) { }
})();
