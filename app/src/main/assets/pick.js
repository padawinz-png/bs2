// Pick mode: tapping the page highlights an element instead of following links, and reports it to the app.
(function () {
  if (window.__bsPick) { window.__bsPick.enable(); return; }
  var box = document.createElement('div');
  box.style.cssText = 'position:absolute;pointer-events:none;z-index:2147483647;border:2px solid #1F6FEB;' +
    'background:rgba(31,111,235,0.18);border-radius:3px;box-shadow:0 0 0 1px #fff;display:none;';
  document.documentElement.appendChild(box);
  var current = null, on = false;
  // Elements we stepped up from with parent(), so child() can walk back down the same path.
  var trail = [];

  function clean(s) { return (s || '').replace(/\s+/g, ' ').trim(); }
  function abs(u) { try { return new URL(u, location.href).href; } catch (e) { return u || ''; } }
  function esc(s) { return window.CSS && CSS.escape ? CSS.escape(s) : s.replace(/[^a-zA-Z0-9_-]/g, '\\$&'); }
  function classes(el) {
    return Array.prototype.slice.call(el.classList || []).filter(function (c) { return !/^\d/.test(c) && c.length < 40; }).slice(0, 2);
  }
  function part(el) { return el.tagName.toLowerCase() + classes(el).map(function (c) { return '.' + esc(c); }).join(''); }

  // A selector for exactly this element.
  function uniqueSelector(el) {
    var parts = [];
    while (el && el.nodeType === 1 && el !== document.documentElement) {
      if (el.id && document.querySelectorAll('#' + esc(el.id)).length === 1) { parts.unshift('#' + esc(el.id)); break; }
      var p = part(el), parent = el.parentElement;
      if (parent) {
        var same = Array.prototype.filter.call(parent.children, function (c) { return c.tagName === el.tagName; });
        if (same.length > 1) p += ':nth-of-type(' + (same.indexOf(el) + 1) + ')';
      }
      parts.unshift(p);
      if (parts.length >= 5) break;
      el = parent;
    }
    return parts.join(' > ');
  }

  // A selector for elements like this one (same tag and classes, under the same kind of parent).
  function similarSelector(el) {
    var own = part(el), parent = el.parentElement;
    if (parent && parent !== document.body && classes(parent).length) return part(parent) + ' > ' + own;
    return own;
  }

  function imageOf(el) {
    var img = el.tagName === 'IMG' ? el : el.querySelector && el.querySelector('img');
    if (img) return { src: abs(img.currentSrc || img.src || img.getAttribute('data-src')), alt: clean(img.alt), w: img.naturalWidth || 0, h: img.naturalHeight || 0 };
    var bg = getComputedStyle(el).backgroundImage;
    var m = bg && bg.match(/url\(["']?(.*?)["']?\)/);
    return m ? { src: abs(m[1]), alt: '', w: 0, h: 0 } : null;
  }

  function show(el) {
    var r = el.getBoundingClientRect();
    box.style.left = (r.left + window.scrollX) + 'px';
    box.style.top = (r.top + window.scrollY) + 'px';
    box.style.width = r.width + 'px';
    box.style.height = r.height + 'px';
    box.style.display = 'block';
  }

  function report(el) {
    current = el;
    show(el);
    var similar = similarSelector(el), count = 0;
    try { count = document.querySelectorAll(similar).length; } catch (e) {}
    var link = el.closest('a[href]');
    BSPick.onPick(JSON.stringify({
      tag: el.tagName.toLowerCase(),
      selector: uniqueSelector(el),
      similar: similar,
      similarCount: count,
      text: clean(el.innerText || el.textContent).slice(0, 500),
      href: link ? link.href : '',
      image: imageOf(el),
      attributes: Array.prototype.reduce.call(el.attributes, function (o, a) { o[a.name] = a.value.slice(0, 1000); return o; }, {}),
      size: Math.round(el.getBoundingClientRect().width) + ' × ' + Math.round(el.getBoundingClientRect().height),
      children: el.children.length,
      imagesInside: Array.prototype.slice.call(el.tagName === 'IMG' ? [el] : el.querySelectorAll('img'), 0, 500)
        .map(function (i) { return abs(i.currentSrc || i.src || i.getAttribute('data-src')); })
    }));
  }

  function onTap(e) {
    if (!on) return;
    trail = [];
    e.preventDefault(); e.stopPropagation(); e.stopImmediatePropagation();
    var target = e.target;
    // Prefer an image under the finger even when a transparent overlay covers it.
    if (target.tagName !== 'IMG' && document.elementsFromPoint) {
      var under = document.elementsFromPoint(e.clientX, e.clientY);
      for (var i = 0; i < under.length; i++) {
        if (under[i].tagName === 'IMG') { target = under[i]; break; }
      }
    }
    report(target);
  }
  ['click', 'auxclick', 'submit'].forEach(function (t) { document.addEventListener(t, onTap, true); });

  window.__bsPick = {
    enable: function () { on = true; },
    disable: function () { on = false; current = null; box.style.display = 'none'; },
    parent: function () {
      if (current && current.parentElement && current.parentElement !== document.documentElement) {
        trail.push(current);
        report(current.parentElement);
      }
    },
    child: function () {
      if (!current) return;
      var back = trail.pop();
      if (back && current.contains(back)) { report(back); return; }
      trail = [];
      if (current.firstElementChild) report(current.firstElementChild);
    }
  };
  window.__bsPick.enable();
})();
