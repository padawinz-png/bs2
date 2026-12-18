// Runs inside the loaded page and returns a plain object (serialized to JSON by WebView).
// The two placeholders at the bottom are replaced: the CSS selector (a JSON string or null), and the
// project's blocked areas (a JSON array of selectors whose images are left out), and the project's filter
// words (images inside an element whose tag, id, class or name matches one are left out).
// A fourth placeholder holds the project's folder-name classes (e.g. "post-title text-lg") or null:
// the text of the first element with all those classes is returned as folderName.
(function (selector, blockedAreas, filterWords, folderClass) {
  var MAX_ITEMS = 2000, MAX_TEXT = 200000;
  function clean(s) { return (s || '').replace(/\s+/g, ' ').trim(); }
  function abs(u) { try { return new URL(u, location.href).href; } catch (e) { return u || ''; } }
  var blockedEls = [];
  (blockedAreas || []).forEach(function (s) {
    try { document.querySelectorAll(s).forEach(function (el) { blockedEls.push(el); }); } catch (e) {}
  });
  // Filter words: "sidebar" matches a whole name or a whole part of one (main-sidebar, sidebar_left);
  // a * matches anything, so "ad*" also catches "ads" and "advert", "*banner*" anything containing banner.
  // An entry with spaces, like "object-cover size-full", needs every part to match the same element.
  function termTest(w) {
    var re = new RegExp('^' + w.replace(/[.+?^${}()|[\]\\]/g, '\\$&').replace(/\*/g, '.*') + '$');
    return function (s) { return re.test(s); };
  }
  var wordTests = (filterWords || []).map(function (w) {
    var terms = String(w).trim().toLowerCase().split(/\s+/).filter(Boolean).map(termTest);
    if (!terms.length) return null;
    return function (names) {
      return terms.every(function (t) { return names.some(t); });
    };
  }).filter(Boolean);
  function namesOf(el) {
    var cls = typeof el.className === 'string' ? el.className : (el.getAttribute && el.getAttribute('class')) || '';
    var vals = [el.tagName.toLowerCase(), el.id || '', el.getAttribute('name') || ''].concat(cls.split(/\s+/));
    var out = [];
    vals.forEach(function (v) {
      v = v.toLowerCase(); if (!v) return;
      out.push(v);
      v.split(/[^a-z0-9]+/).forEach(function (t) { if (t && t !== v) out.push(t); });
    });
    return out;
  }
  function matchesWords(el) {
    if (!wordTests.length) return false;
    for (var e = el; e && e.nodeType === 1; e = e.parentElement) {
      var names = namesOf(e);
      for (var i = 0; i < wordTests.length; i++) if (wordTests[i](names)) return true;
    }
    return false;
  }
  function inBlockedArea(el) {
    for (var i = 0; i < blockedEls.length; i++) if (blockedEls[i].contains(el)) return true;
    return matchesWords(el);
  }

  var meta = {};
  document.querySelectorAll('meta[name], meta[property]').forEach(function (m) {
    var k = m.getAttribute('name') || m.getAttribute('property');
    var c = m.getAttribute('content');
    if (k && c) meta[k] = c;
  });

  var headings = [];
  document.querySelectorAll('h1, h2, h3, h4, h5, h6').forEach(function (h) {
    var t = clean(h.innerText);
    if (t && headings.length < MAX_ITEMS) headings.push({ level: +h.tagName.charAt(1), text: t });
  });

  var links = [], seenLinks = {};
  document.querySelectorAll('a[href]').forEach(function (a) {
    var href = a.href;
    if (!href || href.indexOf('javascript:') === 0 || seenLinks[href] || links.length >= MAX_ITEMS) return;
    seenLinks[href] = 1;
    links.push({ text: clean(a.innerText) || clean(a.getAttribute('aria-label') || a.title), href: href });
  });

  var images = [], seenImgs = {};
  document.querySelectorAll('img').forEach(function (img) {
    var src = img.currentSrc || img.src || img.getAttribute('data-src') || '';
    if (!src || src.indexOf('data:') === 0 || seenImgs[src] || images.length >= MAX_ITEMS || inBlockedArea(img)) return;
    seenImgs[src] = 1;
    images.push({ src: abs(src), alt: clean(img.alt), width: img.naturalWidth || 0, height: img.naturalHeight || 0 });
  });
  // Instagram story or highlight open: add all of its photos at full size, not just the one showing.
  try {
    if (__INSTAGRAM__ && window.__bsIG && window.__bsIG.storyImages) window.__bsIG.storyImages().forEach(function (p) {
      if (!p.src || seenImgs[p.src] || images.length >= MAX_ITEMS) return;
      seenImgs[p.src] = 1;
      images.push({ src: p.src, alt: p.user ? '@' + p.user : '', width: p.width || 0, height: p.height || 0 });
    });
  } catch (e) {}

  // .mp4 videos: <video> and <source> tags, links, data attributes, and files the page has fetched.
  // Streams (blob: URLs) can't be saved, so they are skipped.
  var videos = [], seenVideos = {};
  function addVideo(u, poster, w, h) {
    if (!u) return;
    u = abs(u);
    if (u.indexOf('blob:') === 0 || u.indexOf('data:') === 0 || !/\.mp4([?#]|$)/i.test(u)) return;
    if (seenVideos[u] || videos.length >= MAX_ITEMS) return;
    seenVideos[u] = 1;
    videos.push({ src: u, poster: poster ? abs(poster) : '', w: w || 0, h: h || 0 });
  }
  function blockVideo(u) { if (u) seenVideos[abs(u)] = 1; } // inside a blocked area: never list it
  document.querySelectorAll('video').forEach(function (v) {
    if (inBlockedArea(v)) {
      blockVideo(v.currentSrc || v.getAttribute('src'));
      v.querySelectorAll('source').forEach(function (s) { blockVideo(s.getAttribute('src')); });
      return;
    }
    addVideo(v.currentSrc || v.getAttribute('src'), v.poster, v.videoWidth, v.videoHeight);
    v.querySelectorAll('source').forEach(function (s) { addVideo(s.getAttribute('src'), v.poster, v.videoWidth, v.videoHeight); });
  });
  document.querySelectorAll('a[href]').forEach(function (a) { if (inBlockedArea(a)) blockVideo(a.href); else addVideo(a.href, ''); });
  document.querySelectorAll('[data-src], [data-video], [data-url], [data-mp4]').forEach(function (el) {
    if (inBlockedArea(el)) return;
    ['data-src', 'data-video', 'data-url', 'data-mp4'].forEach(function (k) { addVideo(el.getAttribute(k), ''); });
  });
  try { performance.getEntriesByType('resource').forEach(function (e) { addVideo(e.name, ''); }); } catch (e) {}

  var tables = [];
  document.querySelectorAll('table').forEach(function (table, i) {
    if (i >= 50) return;
    var rows = [];
    table.querySelectorAll('tr').forEach(function (tr) {
      var cells = [];
      tr.querySelectorAll('th, td').forEach(function (c) { cells.push(clean(c.innerText)); });
      if (cells.length) rows.push(cells);
    });
    if (rows.length) {
      var cap = table.querySelector('caption');
      tables.push({ caption: cap ? clean(cap.innerText) : '', rows: rows });
    }
  });

  var jsonLd = [];
  document.querySelectorAll('script[type="application/ld+json"]').forEach(function (s) {
    try { jsonLd.push(JSON.parse(s.textContent)); } catch (e) {}
  });

  var selected = null, selectorError = null;
  if (selector) {
    try {
      selected = [];
      document.querySelectorAll(selector).forEach(function (el) {
        if (selected.length >= MAX_ITEMS) return;
        var link = el.closest('a[href]') || el.querySelector('a[href]');
        var img = el.tagName === 'IMG' ? el : el.querySelector('img');
        if (img && inBlockedArea(img)) img = null;
        selected.push({
          text: clean(el.innerText || el.textContent),
          href: link ? link.href : '',
          src: img ? abs(img.currentSrc || img.src) : ''
        });
      });
    } catch (e) { selectorError = String(e.message || e); selected = null; }
  }

  // Username: the project can have several class sets (sites put it in different places). The
  // first set, in the project's order, with an element on screen wins; if none is on screen, the
  // first set with any element at all.
  var folderName = null;
  if (folderClass) {
    var sets = Array.isArray(folderClass) ? folderClass : [folderClass];
    var vh = window.innerHeight || document.documentElement.clientHeight;
    var firstAny = null;
    for (var si = 0; si < sets.length && !folderName; si++) {
      try {
        var fsel = String(sets[si]).trim().split(/\s+/).map(function (c) { return '.' + (window.CSS && CSS.escape ? CSS.escape(c) : c); }).join('');
        var fels = document.querySelectorAll(fsel);
        for (var fi = 0; fi < fels.length; fi++) {
          var ft = clean(fels[fi].innerText || fels[fi].textContent).slice(0, 100);
          if (!ft) continue;
          var fr = fels[fi].getBoundingClientRect();
          if (fr.width > 0 && fr.height > 0 && fr.bottom > 0 && fr.top < vh) { folderName = ft; break; }
          if (firstAny === null) firstAny = ft;
        }
      } catch (e) {}
    }
    if (!folderName) folderName = firstAny;
  }

  var text = document.body ? document.body.innerText : '';
  return {
    url: location.href,
    title: document.title,
    lang: document.documentElement.lang || '',
    scrapedAt: new Date().toISOString(),
    meta: meta,
    headings: headings,
    links: links,
    images: images,
    videos: videos,
    igvideos: (function () { try { return (__INSTAGRAM__ && window.__bsIG && window.__bsIG.list()) || []; } catch (e) { return []; } })(),
    ttvideos: (function () { try { return (window.__bsTT && window.__bsTT.list()) || []; } catch (e) { return []; } })(),
    xvideos: (function () { try { return (window.__bsX && window.__bsX.list()) || []; } catch (e) { return []; } })(),
    tables: tables,
    jsonLd: jsonLd,
    selector: selector,
    selected: selected,
    selectorError: selectorError,
    folderName: folderName,
    seenUserAgent: navigator.userAgent,
    seenBrands: (navigator.userAgentData && navigator.userAgentData.brands || []).map(function (b) { return b.brand + ' ' + b.version; }),
    text: text.length > MAX_TEXT ? text.slice(0, MAX_TEXT) : text,
    textTruncated: text.length > MAX_TEXT
  };
})(__SELECTOR__, __BLOCKED_AREAS__, __FILTER_WORDS__, __FOLDER_CLASS__);
