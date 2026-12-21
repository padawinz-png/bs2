// BrowserScrape: select boxes on the posts of an Instagram profile grid (Instagram projects only).
// Selected post codes are kept in window.__bsIgSel, in the order they were ticked.
(function () {
  if (window.__bsIgSelOn) { window.__bsIgSelRefresh && window.__bsIgSelRefresh(); return; }
  window.__bsIgSelOn = true;
  window.__bsIgSel = window.__bsIgSel || [];
  var NOT_PROFILE = /^\/(p|reel|reels|tv|stories|explore|direct|accounts|about|legal|emails|challenge)(\/|$)/;

  function codeOf(href) {
    var m = /\/(?:p|reel|tv)\/([A-Za-z0-9_-]+)/.exec(href || '');
    return m ? m[1] : '';
  }

  function style(box, on) {
    box.textContent = on ? '\u2713' : '';
    box.style.background = on ? '#1877F2' : 'rgba(0,0,0,0.25)';
    box.style.borderColor = on ? '#1877F2' : '#fff';
  }

  // Where the post's picture can actually be seen on its right: the grid's last column can run past
  // the screen or a clipping container, which hid a box pinned to the link's right edge.
  function place(box, a) {
    var r = a.getBoundingClientRect();
    if (!r.width) return;
    var right = Math.min(r.right, document.documentElement.clientWidth || window.innerWidth);
    var img = a.querySelector('img');
    if (img) { var ir = img.getBoundingClientRect(); if (ir.width && ir.right > r.left + 30) right = Math.min(right, ir.right); }
    for (var el = a.parentElement; el && el !== document.body; el = el.parentElement) {
      var cs = getComputedStyle(el);
      if (cs.overflowX !== 'visible' || cs.overflow !== 'visible') {
        var er = el.getBoundingClientRect();
        if (er.width) right = Math.min(right, er.right);
      }
    }
    var left = Math.max(6, Math.round(right - r.left - 30));
    if (box.style.left !== left + 'px') { box.style.left = left + 'px'; box.style.right = 'auto'; }
  }

  function onProfile() { return location.pathname.length > 1 && !NOT_PROFILE.test(location.pathname); }

  function addBoxes() {
    var profile = onProfile();
    document.querySelectorAll('a[href*="/p/"], a[href*="/reel/"]').forEach(function (a) {
      var box = a.querySelector(':scope > .bs-ig-sel');
      if (!profile || !a.querySelector('img')) { if (box) box.remove(); return; }
      var code = codeOf(a.getAttribute('href'));
      if (!code) return;
      if (!box) {
        if (getComputedStyle(a).position === 'static') a.style.position = 'relative';
        box = document.createElement('div');
        box.className = 'bs-ig-sel';
        box.style.cssText = 'position:absolute;top:6px;right:6px;width:24px;height:24px;box-sizing:border-box;border-radius:3px;' +
          'border:2px solid #fff;color:#fff;font:bold 16px/20px sans-serif;text-align:center;z-index:9999;' +
          'box-shadow:0 0 0 1px #000;cursor:pointer;';
        box.addEventListener('click', function (e) {
          e.preventDefault(); e.stopPropagation();
          var c = box.getAttribute('data-code');
          var i = window.__bsIgSel.indexOf(c);
          if (i >= 0) window.__bsIgSel.splice(i, 1); else window.__bsIgSel.push(c);
          style(box, i < 0);
          allButton();
        }, true);
        a.appendChild(box);
      }
      box.setAttribute('data-code', code);
      place(box, a);
      style(box, window.__bsIgSel.indexOf(code) >= 0);
    });
    allButton();
  }

  // A "Select all" button on profile pages: ticks every post loaded on the grid; tapped again, clears.
  function allButton() {
    var btn = document.getElementById('bs-ig-selall');
    if (!onProfile()) { if (btn) btn.remove(); return; }
    if (!btn) {
      btn = document.createElement('div');
      btn.id = 'bs-ig-selall';
      btn.style.cssText = 'position:fixed;left:10px;bottom:70px;z-index:2147483647;padding:8px 12px;border-radius:18px;' +
        'background:#1877F2;color:#fff;font:bold 14px sans-serif;box-shadow:0 1px 4px rgba(0,0,0,.4);cursor:pointer;';
      btn.addEventListener('click', function (e) {
        e.preventDefault(); e.stopPropagation();
        var codes = [];
        document.querySelectorAll('.bs-ig-sel').forEach(function (b) { var c = b.getAttribute('data-code'); if (c && codes.indexOf(c) < 0) codes.push(c); });
        var all = codes.length && codes.every(function (c) { return window.__bsIgSel.indexOf(c) >= 0; });
        if (all) window.__bsIgSel = window.__bsIgSel.filter(function (c) { return codes.indexOf(c) < 0; });
        else codes.forEach(function (c) { if (window.__bsIgSel.indexOf(c) < 0) window.__bsIgSel.push(c); });
        addBoxes();
      }, true);
      document.body && document.body.appendChild(btn);
    }
    var n = window.__bsIgSel.length;
    btn.textContent = n ? 'Select all (' + n + ' ticked)' : 'Select all';
  }

  var pending = false;
  function schedule() {
    if (pending) return;
    pending = true;
    requestAnimationFrame(function () { pending = false; addBoxes(); });
  }
  window.__bsIgSelRefresh = addBoxes;
  window.__bsIgSelClear = function () { window.__bsIgSel = []; addBoxes(); };
  window.addEventListener('resize', schedule);
  new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
  addBoxes();
})();
