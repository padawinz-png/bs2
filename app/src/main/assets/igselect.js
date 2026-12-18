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
        }, true);
        a.appendChild(box);
      }
      box.setAttribute('data-code', code);
      style(box, window.__bsIgSel.indexOf(code) >= 0);
    });
  }

  var pending = false;
  function schedule() {
    if (pending) return;
    pending = true;
    requestAnimationFrame(function () { pending = false; addBoxes(); });
  }
  window.__bsIgSelRefresh = addBoxes;
  window.__bsIgSelClear = function () { window.__bsIgSel = []; addBoxes(); };
  new MutationObserver(schedule).observe(document.documentElement, { childList: true, subtree: true });
  addBoxes();
})();
