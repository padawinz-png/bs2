// BrowserScrape: X (x.com / twitter.com) video finder. Runs before the page's own scripts.
// X plays videos as streams (blob: addresses), so the page has no .mp4 links. But the data X
// loads for each post lists real .mp4 files in several qualities ("video_info.variants").
// This listens to those responses and keeps every video it sees in window.__bsX.
// X also loads data for posts you never see (prefetched timeline pages, recommendations, ads),
// so list() only returns videos whose player is on the page right now, and never ads.
(function () {
  if (window.__bsX) return;
  var map = {}, order = [], MAX = 3000;

  function add(m, isAd) {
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
      ad: !!isAd || !!(map[key] && map[key].ad),
      variants: vs
    };
  }

  // Walks any JSON without recursion (X responses are deeply nested).
  // Anything under an object with promotedMetadata is an ad.
  function scan(root) {
    var stack = [root], ads = [false], seen = 0;
    while (stack.length && seen < 500000) {
      var o = stack.pop(), ad = ads.pop(); seen++;
      if (!o || typeof o !== 'object') continue;
      if (Array.isArray(o)) {
        // Pushed last-to-first so items come out in page order.
        for (var i = o.length - 1; i >= 0; i--) if (o[i] && typeof o[i] === 'object') { stack.push(o[i]); ads.push(ad); }
        continue;
      }
      if (o.promotedMetadata || o.promoted_metadata) ad = true;
      if (o.video_info) { try { add(o, ad); } catch (e) {} }
      for (var k in o) {
        if (k === 'video_info') continue;
        var v = o[k];
        if (v && typeof v === 'object') { stack.push(v); ads.push(ad); }
      }
    }
  }

  // "https://pbs.twimg.com/ext_tw_video_thumb/1/pu/img/a.jpg?name=small" -> "pbs.twimg.com/ext_tw_video_thumb/1/pu/img/a"
  function thumbKey(u) {
    if (!u) return '';
    return String(u).replace(/^https?:\/\//, '').split(/[?#]/)[0].replace(/\.[a-z0-9]+$/i, '');
  }

  // True when at least part of the element is inside the visible screen area. X keeps a few
  // posts above and below the screen rendered, so "in the page" isn't enough.
  function onScreen(el) {
    var r = el.getBoundingClientRect();
    var vh = window.innerHeight || document.documentElement.clientHeight;
    var vw = window.innerWidth || document.documentElement.clientWidth;
    if (r.width <= 0 || r.height <= 0) return false;
    // At least half of the player must be visible: a video peeking in at the top or bottom edge
    // (or scrolled under the site's top bar) doesn't count.
    var visW = Math.min(r.right, vw) - Math.max(r.left, 0);
    var visH = Math.min(r.bottom, vh) - Math.max(r.top, 0);
    if (visW <= 0 || visH <= 0) return false;
    return (visW * visH) / (r.width * r.height) >= 0.5;
  }

  // Video players visible on screen now, identified by their poster image (each X video has its
  // own). A player without a poster falls back to its own post's id (the post's time link, not
  // links to quoted posts or threads).
  function onPage() {
    var posters = {}, posts = {};
    document.querySelectorAll('video').forEach(function (v) {
      if (!onScreen(v)) return;
      var p = thumbKey(v.getAttribute('poster'));
      if (p) { posters[p] = 1; return; }
      var art = v.closest('article') || v.closest('[data-testid="tweet"]');
      var t = art && art.querySelector('a[href*="/status/"] time');
      var a = t && t.closest('a');
      var m = a && /\/status\/(\d+)/.exec(a.getAttribute('href') || '');
      if (m) posts[m[1]] = 1;
      else {
        // A post opened on its own page has no time link on the main post: use the address.
        var here = /\/status\/(\d+)/.exec(location.pathname);
        if (here) posts[here[1]] = 1;
      }
    });
    return { posters: posters, posts: posts };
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
      var page = onPage();
      return order.map(function (k) { return map[k]; }).filter(function (v) {
        if (v.ad) return false;
        return page.posters[thumbKey(v.thumb)] || (v.tweetId && page.posts[v.tweetId]);
      });
    }
  };
})();
