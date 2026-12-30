// Runs before the camera page's own code, only inside the Android app. It gives the page what a WebView lacks: sharing files, saving to Downloads, clipboard, keeping the screen on.
(function () {
  var B = window.GWNative, N = navigator; if (!B || window.top !== window) return;
  var n = 0, W = {}, line = Promise.resolve(), PART = 768 * 1024;
  B.onmessage = function (e) { var m = JSON.parse(e.data), w = W[m.id]; if (!w) return; delete W[m.id]; if (m.ok) w[0](m); else { var x = new Error(m.error || 'failed'); w[1](x); } };
  function call(o) { return new Promise(function (ok, no) { o.id = ++n; W[o.id] = [ok, no]; B.postMessage(JSON.stringify(o)); }); }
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
  function files(o) { return o && o.files ? [].slice.call(o.files) : []; }
  def(N, 'canShare', function (o) { return !!o && (files(o).length > 0 || !!(o.text || o.url || o.title)); });
  def(N, 'share', function (o) {
    o = o || {}; return files(o).reduce(function (p, f) { return p.then(function (L) { return hand(f, f.name).then(function (k) { return L.concat(k); }); }); }, Promise.resolve([]))
      .then(function (L) { return call({ do: 'share', files: L, text: [o.text, o.url].filter(Boolean).join('\n'), title: o.title || '' }); }).then(function () { });
  });
  var click = HTMLAnchorElement.prototype.click;
  HTMLAnchorElement.prototype.click = function () {
    if (!this.hasAttribute('download') || !/^blob:/.test(this.href)) return click.call(this);
    var name = this.download || 'photo.jpg';
    fetch(this.href).then(function (r) { return r.blob(); }).then(function (b) { return hand(b, name); }).then(function (f) { return call({ do: 'save', f: f }); }).catch(function () { call({ do: 'say', text: 'Could not save. Is the phone full?' }); });
  };
  var clip = { writeText: function (t) { return call({ do: 'copy', text: String(t) }).then(function () { }); } };
  if (N.clipboard) def(N.clipboard, 'writeText', clip.writeText); else def(N, 'clipboard', clip);
  if (!N.wakeLock) def(N, 'wakeLock', { request: function () { return call({ do: 'awake', on: true }).then(function () { return { release: function () { return call({ do: 'awake', on: false }).then(function () { }); }, addEventListener: function () { } }; }); } });
  // the page then knows that it is an installed app: no "Install as app", the right help texts
  def(N, 'standalone', true);
  // the browser's own location button does not work here; the page's own button does
  try { delete window.HTMLGeolocationElement; } catch (e) { }
})();
