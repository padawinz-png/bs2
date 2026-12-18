// BrowserScrape: Instagram video finder. Runs before the page's own scripts.
// Instagram plays videos as streams (blob: addresses), but the data it loads for each post or
// reel lists real .mp4 files ("video_versions", or "video_url" in older data). This listens to
// those responses and to the JSON embedded in the page, and keeps every video in window.__bsIG.
// list() only returns videos whose post is on the page right now, and never ads. In the story
// viewer it returns the story shown in the address, or every video of the open highlight.
(function () {
  if (window.__bsIG) return;
  var map = {}, order = [], MAX = 3000;
  // Photo items of stories and highlights (for the Images tab), by item id.
  var photos = {}, photoOrder = [];
  // Photos of posts, by post code: [{src, width, height, n}] in carousel order (for "Post load").
  var postPhotos = {}, postUsers = {};

  function bestCandidate(o) {
    var cands = o.image_versions2 && o.image_versions2.candidates;
    var best = null;
    if (Array.isArray(cands)) cands.forEach(function (c) {
      if (c && c.url && (!best || (c.width || 0) * (c.height || 0) > (best.width || 0) * (best.height || 0))) best = c;
    });
    if (!best && o.display_url) best = { url: o.display_url, width: o.dimensions && o.dimensions.width, height: o.dimensions && o.dimensions.height };
    return best;
  }

  function addPostPhoto(o, ctx) {
    var code = ctx.code;
    if (!code) return;
    var best = bestCandidate(o);
    if (!best) return;
    var list = postPhotos[code] || (postPhotos[code] = []);
    var n = ctx.n || 1;
    for (var i = 0; i < list.length; i++) if (list[i].n === n || list[i].src === best.url) { list[i] = { src: best.url, width: best.width || 0, height: best.height || 0, n: n }; return; }
    list.push({ src: best.url, width: best.width || 0, height: best.height || 0, n: n });
    list.sort(function (a, b) { return a.n - b.n; });
    if (ctx.user) postUsers[code] = ctx.user;
  }

  function addPhoto(o, ctx) {
    var cands = o.image_versions2 && o.image_versions2.candidates;
    if (!Array.isArray(cands) || !cands.length) return;
    var best = null;
    cands.forEach(function (c) { if (c && c.url && (!best || (c.width || 0) * (c.height || 0) > (best.width || 0) * (best.height || 0))) best = c; });
    if (!best) return;
    var pk = String(o.pk || String(o.id || '').split('_')[0] || best.url);
    if (!photos[pk]) { if (photoOrder.length >= MAX) return; photoOrder.push(pk); }
    photos[pk] = {
      src: best.url, width: best.width || o.original_width || 0, height: best.height || o.original_height || 0,
      pk: pk, reel: ctx.reel, user: (o.user && o.user.username) || ctx.user || '', ad: !!ctx.ad
    };
  }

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
    var pk = String(o.pk || String(o.id || '').split('_')[0] || '');
    var key = String(o.pk || o.id || o.code || o.shortcode || vs[0].url);
    var story = !!ctx.reel;
    var reel = ctx.reel || '';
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
      // Used in the file name: the post code, or story_<id> / highlight_<id>_<id> for stories.
      tweetId: story ? (reel.indexOf('highlight:') === 0 ? 'highlight_' + reel.slice(10) + '_' + pk : 'story_' + pk) : (code || old.tweetId || ''),
      code: story ? '' : code,
      pk: pk,
      reel: reel,
      n: ctx.n || old.n || 1,
      url: code ? 'https://www.instagram.com/p/' + code + '/' : '',
      thumb: thumb || old.thumb || '',
      w: o.original_width || (o.dimensions && o.dimensions.width) || vs[0].w,
      h: o.original_height || (o.dimensions && o.dimensions.height) || vs[0].h,
      durationMs: Math.round((o.video_duration || 0) * 1000),
      type: 'video',
      ad: !!ctx.ad || !!old.ad,
      parent: story ? '' : (ctx.code || ''),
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
      // A story reel (someone's stories, or a highlight with id "highlight:123").
      var isReel = !!(o.reel_type || (typeof o.id === 'string' && o.id.indexOf('highlight:') === 0) ||
        (Array.isArray(o.items) && (o.expiring_at || o.latest_reel_media || o.media_count) && (o.user || o.owner)));
      if (isAd || u || code || isReel) c = {
        user: u || ctx.user, code: isReel ? '' : (code || ctx.code), ad: ctx.ad || isAd, n: ctx.n,
        reel: isReel ? String(o.id || (o.user && o.user.pk) || 'story') : ctx.reel
      };
      if (o.video_versions || (o.video_url && o.is_video !== false)) { try { add(o, c); } catch (e) {} }
      else if (c.reel && o.image_versions2 && (o.pk || o.id)) { try { addPhoto(o, c); } catch (e) {} }
      // A post photo: a single-image post, or one image of a carousel (the carousel's own cover is skipped).
      else if (!c.reel && c.code && (o.image_versions2 || o.display_url) && !o.carousel_media && !o.edge_sidecar_to_children &&
               (o.code || o.shortcode || c.n)) { try { addPostPhoto(o, c); } catch (e) {} }
      for (var k in o) {
        var v = o[k];
        if (!v || typeof v !== 'object' || k === 'video_versions') continue;
        if ((k === 'carousel_media' || k === 'edge_sidecar_to_children') && Array.isArray(v)) {
          for (var j = v.length - 1; j >= 0; j--) {
            stack.push(v[j]);
            ctxs.push({ user: c.user, code: c.code, ad: c.ad, n: j + 1, reel: c.reel });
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
      if (t.indexOf('video_versions') < 0 && t.indexOf('video_url') < 0 && t.indexOf('image_versions2') < 0 && t.indexOf('display_url') < 0) return;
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
    if (r.width <= 0 || r.height <= 0) return false;
    // At least half of the player must be visible: a video peeking in at the top or bottom edge
    // (or scrolled under the site's top bar) doesn't count.
    var visW = Math.min(r.right, vw) - Math.max(r.left, 0);
    var visH = Math.min(r.bottom, vh) - Math.max(r.top, 0);
    if (visW <= 0 || visH <= 0) return false;
    return (visW * visH) / (r.width * r.height) >= 0.5;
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

  // The story viewer: /stories/<user>/<story id>/ or /stories/highlights/<highlight id>/.
  function storyPage() {
    var m = /^\/stories\/highlights\/(\d+)/.exec(location.pathname);
    if (m) return { highlight: 'highlight:' + m[1] };
    m = /^\/stories\/([^\/]+)\/?(\d+)?/.exec(location.pathname);
    if (m) return { user: m[1], pk: m[2] || '' };
    return null;
  }

  function inStory(sp, v) {
    if (!v.reel || v.ad) return false;
    if (sp.highlight) return v.reel === sp.highlight;
    if (sp.pk) return v.pk === sp.pk;
    return v.user === sp.user && v.reel.indexOf('highlight:') !== 0;
  }

  // Post code (shortcode) -> numeric media id: the code is the id written in base 64.
  function codeToId(code) {
    var A = 'ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_';
    var id = BigInt(0), b = BigInt(64);
    code = String(code).slice(0, 11);
    for (var i = 0; i < code.length; i++) {
      var v = A.indexOf(code[i]);
      if (v < 0) return '';
      id = id * b + BigInt(v);
    }
    return id.toString();
  }

  function scanText(t) {
    t = String(t || '').replace(/^for \(;;\);/, '');
    try { scan(JSON.parse(t)); return; } catch (e) {}
    t.split('\n').forEach(function (line) { line = line.trim(); if (line[0] === '{') { try { scan(JSON.parse(line)); } catch (e) {} } });
  }

  function fetchPost(code) {
    var have = function () { return postPhotos[code] && postPhotos[code].length; };
    var id = codeToId(code);
    var api = id ? fetch('/api/v1/media/' + id + '/info/', {
      credentials: 'include',
      headers: { 'X-IG-App-ID': '936619743392459', 'X-Requested-With': 'XMLHttpRequest' }
    }).then(function (r) { return r.text(); }).then(scanText) : Promise.resolve();
    return api.catch(function () {}).then(function () {
      if (have()) return;
      // The post's own page has its data in JSON script tags.
      return fetch('/p/' + code + '/', { credentials: 'include' }).then(function (r) { return r.text(); }).then(function (html) {
        var doc = new DOMParser().parseFromString(html, 'text/html');
        doc.querySelectorAll('script[type="application/json"]').forEach(function (s) {
          var t = s.textContent || '';
          if (t.indexOf('image_versions2') >= 0 || t.indexOf('display_url') >= 0) { try { scan(JSON.parse(t)); } catch (e) {} }
        });
      });
    }).catch(function () {});
  }

  window.__bsIG = {
    scan: scan,
    // Like postImages, but first fetches the data of posts Instagram hasn't loaded yet (by asking
    // Instagram's own web API for that post, then the post's page), then calls cb(result).
    postImagesAsync: function (codes, cb) {
      var self = this;
      scanEmbedded();
      var missing = (codes || []).filter(function (c) { return !(postPhotos[c] && postPhotos[c].length); });
      var left = missing.length;
      if (!left) { cb(self.postImages(codes)); return; }
      var done = function () { if (--left === 0) cb(self.postImages(codes)); };
      missing.forEach(function (code) {
        fetchPost(code).then(done, done);
      });
    },
    // All photos of the given posts (by code), in order, for the Images tab's "Post load".
    postImages: function (codes) {
      scanEmbedded();
      var out = [], missing = [];
      (codes || []).forEach(function (code) {
        var list = postPhotos[code];
        if (!list || !list.length) { missing.push(code); return; }
        list.forEach(function (p) { out.push({ src: p.src, width: p.width, height: p.height, user: postUsers[code] || '', code: code, n: p.n }); });
      });
      return { images: out, missing: missing };
    },
    // Photos of the open story or highlight, full size, for the Images tab.
    storyImages: function () {
      scanEmbedded();
      var sp = storyPage();
      if (!sp) return [];
      return photoOrder.map(function (k) { return photos[k]; }).filter(function (p) { return inStory(sp, p); });
    },
    list: function () {
      scanEmbedded();
      var all = order.map(function (k) { return map[k]; }).filter(function (v) { return !v.ad; });
      var sp = storyPage();
      if (sp) {
        return all.filter(function (v) { return inStory(sp, v); });
      }
      var codes = onPage();
      return order.map(function (k) { return map[k]; }).filter(function (v) {
        if (v.ad) return false;
        return (v.code && codes[v.code]) || (v.parent && codes[v.parent]);
      });
    }
  };
})();
