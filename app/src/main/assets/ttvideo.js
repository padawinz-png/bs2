// BrowserScrape: TikTok video finder. Runs before the page's own scripts.
// TikTok's web data for each post ("itemStruct" / item_list entries) lists the real .mp4 files
// (video.playAddr and video.bitrateInfo[].PlayAddr.UrlList). This listens to TikTok's API responses
// and reads the JSON built into the page, keeping every video in window.__bsTT.
// list() only returns videos showing on screen (or linked from visible thumbnails), never ads.
(function () {
  if (window.__bsTT) return;
  var map = {}, order = [], MAX = 3000;

  function str(x) { return x == null ? '' : String(x); }

  function urlsOf(a) {
    if (!a) return [];
    if (typeof a === 'string') return [a];
    var list = a.UrlList || a.url_list || a.urlList;
    return Array.isArray(list) ? list.filter(function (u) { return typeof u === 'string' && u; }) : [];
  }

  function variantsOf(v) {
    var out = [], seen = {};
    function push(url, bitrate, w, h) {
      if (!url || seen[url] || !/^https?:/.test(url)) return;
      seen[url] = 1;
      out.push({ url: url, bitrate: bitrate || (w || 0) * (h || 0), w: w || 0, h: h || 0 });
    }
    var info = v.bitrateInfo || v.bitrate_info;
    if (Array.isArray(info)) info.forEach(function (b) {
      if (!b) return;
      var pa = b.PlayAddr || b.play_addr || {};
      var u = urlsOf(pa)[0];
      push(u, b.Bitrate || b.bit_rate || 0, pa.Width || pa.width || v.width, pa.Height || pa.height || v.height);
    });
    urlsOf(v.playAddr || v.play_addr).forEach(function (u, i) { if (i === 0) push(u, (v.bitrate || 1), v.width, v.height); });
    // The download address has TikTok's watermark: only used when nothing else is there.
    if (!out.length) urlsOf(v.downloadAddr || v.download_addr).forEach(function (u, i) { if (i === 0) push(u, 1, v.width, v.height); });
    return out;
  }

  function add(o) {
    var v = o.video;
    var id = str(o.id || o.aweme_id);
    if (!id || !v || typeof v !== 'object') return;
    var vs = variantsOf(v);
    if (!vs.length) return;
    var a = o.author;
    var user = typeof a === 'string' ? a : str(a && (a.uniqueId || a.unique_id));
    if (!map[id]) { if (order.length >= MAX) return; order.push(id); }
    var thumb = urlsOf(v.cover)[0] || urlsOf(v.originCover || v.origin_cover)[0] || urlsOf(v.dynamicCover)[0] || '';
    map[id] = {
      id: id,
      user: user,
      tweetId: id,
      n: 1,
      url: user ? 'https://www.tiktok.com/@' + user + '/video/' + id : '',
      thumb: thumb,
      w: v.width || vs[0].w,
      h: v.height || vs[0].h,
      durationMs: Math.round((v.duration || 0) * 1000),
      type: 'video',
      ad: !!(o.isAd || o.is_ads || o.adAuthorization),
      variants: vs
    };
  }

  function scan(root) {
    var stack = [root], seen = 0;
    while (stack.length && seen < 800000) {
      var o = stack.pop(); seen++;
      if (!o || typeof o !== 'object') continue;
      if (Array.isArray(o)) { for (var i = o.length - 1; i >= 0; i--) if (o[i] && typeof o[i] === 'object') stack.push(o[i]); continue; }
      if ((o.id || o.aweme_id) && o.video && typeof o.video === 'object') { try { add(o); } catch (e) {} }
      for (var k in o) { var x = o[k]; if (x && typeof x === 'object' && k !== 'video') stack.push(x); }
    }
  }

  var API = /\/api\/|\/aweme\//;

  try {
    var open = XMLHttpRequest.prototype.open, send = XMLHttpRequest.prototype.send;
    XMLHttpRequest.prototype.open = function (method, url) { this.__bsTtUrl = String(url || ''); return open.apply(this, arguments); };
    XMLHttpRequest.prototype.send = function () {
      var x = this;
      if (API.test(x.__bsTtUrl || '')) x.addEventListener('load', function () {
        try {
          var d = null;
          if (x.responseType === '' || x.responseType === 'text') d = JSON.parse(x.responseText);
          else if (x.responseType === 'json') d = x.response;
          if (d) scan(d);
        } catch (e) {}
      });
      return send.apply(this, arguments);
    };
  } catch (e) {}

  try {
    var f = window.fetch;
    if (f) window.fetch = function (input) {
      var p = f.apply(this, arguments);
      try {
        var u = typeof input === 'string' ? input : (input && input.url) || '';
        if (API.test(u)) p.then(function (r) { r.clone().json().then(scan, function () {}); }, function () {});
      } catch (e) {}
      return p;
    };
  } catch (e) {}

  // Data TikTok builds into the page (the opened video, the first page of a feed or profile).
  function scanPage() {
    ['__UNIVERSAL_DATA_FOR_REHYDRATION__', 'SIGI_STATE', '__NEXT_DATA__'].forEach(function (id) {
      var s = document.getElementById(id);
      if (s && s.textContent) { try { scan(JSON.parse(s.textContent)); } catch (e) {} }
    });
    try { if (window.SIGI_STATE) scan(window.SIGI_STATE); } catch (e) {}
  }

  function onScreen(el, min) {
    var r = el.getBoundingClientRect();
    if (r.width < 2 || r.height < 2) return false;
    var vw = window.innerWidth || document.documentElement.clientWidth;
    var vh = window.innerHeight || document.documentElement.clientHeight;
    var visW = Math.min(r.right, vw) - Math.max(r.left, 0);
    var visH = Math.min(r.bottom, vh) - Math.max(r.top, 0);
    if (visW <= 0 || visH <= 0) return false;
    return (visW * visH) / (r.width * r.height) >= min;
  }

  function idsIn(text, out) {
    var re = /\/video\/(\d{8,})/g, m;
    while ((m = re.exec(text || ''))) out[m[1]] = 1;
  }

  function pathOf(u) { try { return new URL(u, location.href).pathname; } catch (e) { return ''; } }

  // Ids of posts showing now: the opened video's address, links on visible elements (feed items,
  // profile and search thumbnails), and visible players whose file matches a known video.
  function onPage() {
    var ids = {}, paths = {};
    idsIn(location.pathname, ids);
    document.querySelectorAll('a[href*="/video/"]').forEach(function (a) { if (onScreen(a, 0.5)) idsIn(a.getAttribute('href'), ids); });
    document.querySelectorAll('video').forEach(function (v) {
      if (!onScreen(v, 0.5)) return;
      var src = v.currentSrc || v.src || (v.querySelector('source') || {}).src || '';
      if (src && !/^blob:/.test(src)) paths[pathOf(src)] = 1;
      // The post around the player: an id in a nearby link or attribute.
      var el = v;
      for (var i = 0; i < 8 && el; i++, el = el.parentElement) {
        var a = el.querySelector && el.querySelector('a[href*="/video/"]');
        if (a) { idsIn(a.getAttribute('href'), ids); break; }
        var idAttr = el.getAttribute && (el.getAttribute('data-e2e-id') || el.id || '');
        var m = /(\d{15,})/.exec(idAttr);
        if (m) { ids[m[1]] = 1; break; }
      }
    });
    return { ids: ids, paths: paths };
  }

  window.__bsTT = {
    scan: scan,
    list: function () {
      scanPage();
      var page = onPage();
      return order.map(function (k) { return map[k]; }).filter(function (v) {
        if (v.ad) return false;
        if (page.ids[v.id]) return true;
        return v.variants.some(function (x) { return page.paths[pathOf(x.url)]; });
      });
    }
  };
})();
