// BrowserScrape: X (x.com / twitter.com) video finder. Runs before the page's own scripts.
// X plays videos as streams (blob: addresses), so the page has no .mp4 links. But the data X
// loads for each post lists real .mp4 files in several qualities ("video_info.variants").
// This listens to those responses and keeps every video it sees in window.__bsX.
(function () {
  if (window.__bsX) return;
  var map = {}, order = [], MAX = 3000;

  function add(m) {
    var vi = m.video_info;
    if (!vi || !vi.variants || !vi.variants.length) return;
    var key = m.media_key || m.id_str;
    if (!key) return;
    var vs = [];
    vi.variants.forEach(function (v) {
      if (!v || !v.url || v.content_type !== 'video/mp4') return;
      var r = /\/(\d+)x(\d+)\//.exec(v.url);
      vs.push({ url: v.url, bitrate: v.bitrate || 0, w: r ? +r[1] : 0, h: r ? +r[2] : 0 });
    });
    if (!vs.length) return;
    var eu = m.expanded_url || '';
    var mm = /\/([^\/?#]+)\/status\/(\d+)(?:\/(?:video|photo)\/(\d+))?/.exec(eu);
    var oi = m.original_info || {};
    if (!map[key]) { if (order.length >= MAX) return; order.push(key); }
    map[key] = {
      id: key,
      user: mm ? mm[1] : '',
      tweetId: mm ? mm[2] : '',
      n: mm && mm[3] ? +mm[3] : 1,
      url: eu,
      thumb: m.media_url_https || '',
      w: oi.width || 0,
      h: oi.height || 0,
      durationMs: vi.duration_millis || 0,
      type: m.type || 'video',
      variants: vs
    };
  }

  // Walks any JSON without recursion (X responses are deeply nested).
  function scan(root) {
    var stack = [root], seen = 0;
    while (stack.length && seen < 500000) {
      var o = stack.pop(); seen++;
      if (!o || typeof o !== 'object') continue;
      if (Array.isArray(o)) { for (var i = 0; i < o.length; i++) if (o[i] && typeof o[i] === 'object') stack.push(o[i]); continue; }
      if (o.video_info) { try { add(o); } catch (e) {} }
      for (var k in o) {
        if (k === 'video_info') continue;
        var v = o[k];
        if (v && typeof v === 'object') stack.push(v);
      }
    }
  }

  var API = /graphql|\/i\/api\/|\/1\.1\/|\/2\/timeline|api\.(x|twitter)\.com/;

  try {
    var open = XMLHttpRequest.prototype.open, send = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open = function (method, url) {
      this.__bsUrl = String(url || '');
      return open.apply(this, arguments);
    };
    XMLHttpRequest.prototype.send = function () {
      var x = this;
      if (API.test(x.__bsUrl || '')) {
        x.addEventListener('load', function () {
          try {
            var d = null;
            if (x.responseType === '' || x.responseType === 'text') d = JSON.parse(x.responseText);
            else if (x.responseType === 'json') d = x.response;
            if (d) scan(d);
          } catch (e) {}
        });
      }
      return send.apply(this, arguments);
    };
  } catch (e) {}

  try {
    var f = window.fetch;
    if (f) {
      window.fetch = function (input) {
        var p = f.apply(this, arguments);
        try {
          var u = typeof input === 'string' ? input : (input && input.url) || '';
          if (API.test(u)) p.then(function (r) { r.clone().json().then(scan, function () {}); }, function () {});
        } catch (e) {}
        return p;
      };
    }
  } catch (e) {}

  window.__bsX = {
    scan: scan,
    list: function () {
      try { if (window.__INITIAL_STATE__) scan(window.__INITIAL_STATE__); } catch (e) {}
      return order.map(function (k) { return map[k]; });
    }
  };
})();
