// BrowserScrape: Instagram video finder. Runs before the page's own scripts.
// Instagram plays videos as streams (blob: addresses), but the data it loads for each post or
// reel lists real .mp4 files ("video_versions", or "video_url" in older data). This listens to
// those responses and to the JSON embedded in the page, and keeps every video in window.__bsIG.
// list() only returns videos whose post is on the page right now, and never ads.
(function () {
  if (window.__bsIG) return;
  var map = {}, order = [], MAX = 3000;

  function variantsOf(o) {
    var out = [], seen = {};
    function push(url, w, h) {
      if (!url || seen[url]) return;
      seen[url] = 1;
      out.push({ url: url, bitrate: (w || 0) * (h || 0), w: w || 0, h: h || 0 });
    }
    if (Array.isArray(o.video_versions)) o.video_versions.forEach(function (v) { if (v) push(v.url, v.width, v.height); });
    if (o.video_url) push(o.video_url, o.dimensions && o.dimensions.width, o.dimensions && o.dimensions.height);
    return out;
  }

  function add(o, ctx) {
    var vs = variantsOf(o);
    if (!vs.length) return;
    var key = String(o.pk || o.id || o.code || o.shortcode || vs[0].url);
    var thumb = '';
    try { thumb = o.image_versions2.candidates[0].url; } catch (e) {}
    thumb = thumb || o.display_url || o.thumbnail_src || '';
    var user = (o.user && o.user.username) || (o.owner && o.owner.username) || ctx.user || '';
    var code = o.code || o.shortcode || ctx.code || '';
    if (!map[key]) { if (order.length >= MAX) return; order.push(key); }
    var old = map[key] || {};
    map[key] = {
      id: key,
      user: user || old.user || '',
      tweetId: code || old.tweetId || '',
      n: ctx.n || old.n || 1,
      url: code ? 'https://www.instagram.com/p/' + code + '/' : '',
      thumb: thumb || old.thumb || '',
      w: o.original_width || (o.dimensions && o.dimensions.width) || vs[0].w,
      h: o.original_height || (o.dimensions && o.dimensions.height) || vs[0].h,
      durationMs: Math.round((o.video_duration || 0) * 1000),
      type: 'video',
      ad: !!ctx.ad || !!old.ad,
      parent: ctx.code || '',
      variants: vs
    };
  }

  // Walks any JSON without recursion. ctx carries the post's user, code and ad flag down to
  // carousel items, which don't repeat them.
  function scan(root) {
    var stack = [root], ctxs = [{}], seen = 0;
    while (stack.length && seen < 800000) {
      var o = stack.pop(), ctx = ctxs.pop(); seen++;
      if (!o || typeof o !== 'object') continue;
      if (Array.isArray(o)) {
        // Pushed last-to-first so items come out in page order.
        for (var i = o.length - 1; i >= 0; i--) if (o[i] && typeof o[i] === 'object') { stack.push(o[i]); ctxs.push(ctx); }
        continue;
      }
      var c = ctx;
      var isAd = !!(o.ad_id || o.injected || o.is_ad);
      var u = (o.user && o.user.username) || (o.owner && o.owner.username);
      var code = o.code || o.shortcode;
      if (isAd || u || code) c = { user: u || ctx.user, code: code || ctx.code, ad: ctx.ad || isAd, n: ctx.n };
      if (o.video_versions || (o.video_url && o.is_video !== false)) { try { add(o, c); } catch (e) {} }
      for (var k in o) {
        var v = o[k];
        if (!v || typeof v !== 'object' || k === 'video_versions') continue;
        if ((k === 'carousel_media' || k === 'edge_sidecar_to_children') && Array.isArray(v)) {
          for (var j = v.length - 1; j >= 0; j--) {
            stack.push(v[j]);
            ctxs.push({ user: c.user, code: c.code, ad: c.ad, n: j + 1 });
          }
          continue;
        }
        stack.push(v); ctxs.push(c);
      }
    }
  }

  var API = /graphql|\/api\/v1\/|\/ajax\/|query/;

  try {
    var open = XMLHttpRequest.prototype.open, send = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open = function (method, url) {
      this.__bsIgUrl = String(url || '');
      return open.apply(this, arguments);
    };
    XMLHttpRequest.prototype.send = function () {
      var x = this;
      if (API.test(x.__bsIgUrl || '')) {
        x.addEventListener('load', function () {
          try {
            var d = null;
            if (x.responseType === '' || x.responseType === 'text') {
              var t = x.responseText.replace(/^for \(;;\);/, '');
              // Some endpoints send several JSON objects, one per line.
              t.split('\n').forEach(function (line) { line = line.trim(); if (line[0] === '{') { try { scan(JSON.parse(line)); } catch (e) {} } });
            } else if (x.responseType === 'json') d = x.response;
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
          if (API.test(u)) p.then(function (r) {
            r.clone().text().then(function (t) {
              t.replace(/^for \(;;\);/, '').split('\n').forEach(function (line) { line = line.trim(); if (line[0] === '{') { try { scan(JSON.parse(line)); } catch (e) {} } });
            }, function () {});
          }, function () {});
        } catch (e) {}
        return p;
      };
    }
  } catch (e) {}

  // Data Instagram puts straight into the page as JSON script tags.
  var scannedScripts = typeof WeakSet !== 'undefined' ? new WeakSet() : null;
  function scanEmbedded() {
    document.querySelectorAll('script[type="application/json"], script[type="application/ld+json"]').forEach(function (s) {
      if (scannedScripts) { if (scannedScripts.has(s)) return; scannedScripts.add(s); }
      var t = s.textContent || '';
      if (t.indexOf('video_versions') < 0 && t.indexOf('video_url') < 0) return;
      try { scan(JSON.parse(t)); } catch (e) {}
    });
  }

  function codeOf(href) {
    var m = /\/(?:p|reel|reels|tv)\/([A-Za-z0-9_-]+)/.exec(href || '');
    return m ? m[1] : '';
  }

  // True when at least part of the element is inside the visible screen area.
  function onScreen(el) {
    var r = el.getBoundingClientRect();
    var vh = window.innerHeight || document.documentElement.clientHeight;
    var vw = window.innerWidth || document.documentElement.clientWidth;
    return r.width > 0 && r.height > 0 && r.bottom > 0 && r.top < vh && r.right > 0 && r.left < vw;
  }

  // Post codes of posts that have a video player visible on screen now.
  function onPage() {
    var codes = {};
    var vids = Array.prototype.filter.call(document.querySelectorAll('video'), onScreen);
    vids.forEach(function (v) {
      var el = v;
      for (var depth = 0; el && depth < 25; depth++, el = el.parentElement) {
        var links = el.querySelectorAll ? el.querySelectorAll('a[href*="/p/"], a[href*="/reel/"], a[href*="/tv/"]') : [];
        if (links.length) { links.forEach(function (a) { var c = codeOf(a.getAttribute('href')); if (c) codes[c] = 1; }); break; }
        if (el.tagName === 'ARTICLE') break;
      }
    });
    // A post or reel opened on its own page: its code is in the address.
    var here = codeOf(location.pathname);
    if (here && vids.length) codes[here] = 1;
    return codes;
  }

  window.__bsIG = {
    scan: scan,
    list: function () {
      scanEmbedded();
      var codes = onPage();
      return order.map(function (k) { return map[k]; }).filter(function (v) {
        if (v.ad) return false;
        return (v.tweetId && codes[v.tweetId]) || (v.parent && codes[v.parent]);
      });
    }
  };
})();
