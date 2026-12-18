// BrowserScrape: finds a "Load" / "Load more" style button that is visible on screen and clicks it.
// Returns the button's text, or "" if there is none.
(function () {
  var RE = /^\s*(load|load more|load more\b.*|show more|see more|view more|more results|load next.*)\s*$/i;
  var vh = window.innerHeight || document.documentElement.clientHeight;
  var vw = window.innerWidth || document.documentElement.clientWidth;
  var els = document.querySelectorAll('button, a, [role="button"], input[type="button"], input[type="submit"]');
  for (var i = 0; i < els.length; i++) {
    var el = els[i];
    var text = (el.innerText || el.value || el.getAttribute('aria-label') || el.getAttribute('title') || '').replace(/\s+/g, ' ').trim();
    if (!text || text.length > 40 || !RE.test(text)) continue;
    if (el.disabled || el.getAttribute('aria-disabled') === 'true') continue;
    var r = el.getBoundingClientRect();
    if (r.width <= 0 || r.height <= 0 || r.bottom <= 0 || r.top >= vh || r.right <= 0 || r.left >= vw) continue;
    var st = window.getComputedStyle(el);
    if (st.visibility === 'hidden' || st.display === 'none' || st.pointerEvents === 'none') continue;
    el.click();
    return text;
  }
  return '';
})();
