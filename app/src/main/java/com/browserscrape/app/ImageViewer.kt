package com.browserscrape.app

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageButton
import org.json.JSONArray

/**
 * Full-size images in a full-screen dialog: swipe left or right for the next or previous image,
 * pinch to zoom. Uses a WebView so every format works (GIF, WebP, SVG…) and the site's cookies
 * and referer are sent.
 */
object ImageViewer {
    @SuppressLint("SetJavaScriptEnabled")
    fun show(context: Context, srcs: List<String>, startIndex: Int, referer: String, userAgent: String) {
        if (srcs.isEmpty()) return
        val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val web = WebView(context).apply {
            setBackgroundColor(Color.BLACK)
            settings.javaScriptEnabled = true
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.userAgentString = userAgent
        }
        // JSON inside <script>: escape "</" so an image URL can't end the script early.
        val list = JSONArray(srcs).toString().replace("</", "<\\/")
        val start = startIndex.coerceIn(0, srcs.size - 1)
        val html = """<!DOCTYPE html><html><head>
<meta name="viewport" content="width=device-width, initial-scale=1, minimum-scale=1, maximum-scale=8, user-scalable=yes">
<style>
  html, body { margin: 0; height: 100%; background: #000; overflow: hidden; }
  #strip { display: flex; height: 100%; overflow-x: auto; overflow-y: hidden; scroll-snap-type: x mandatory; scrollbar-width: none; }
  #strip::-webkit-scrollbar { display: none; }
  .slide { flex: 0 0 100vw; height: 100%; scroll-snap-align: center; scroll-snap-stop: always;
           display: flex; align-items: center; justify-content: center; }
  .slide img { max-width: 100%; max-height: 100%; object-fit: contain; }
  #count { position: fixed; left: 50%; bottom: 24px; transform: translateX(-50%); color: #fff; font: 14px sans-serif;
           background: rgba(0,0,0,.5); padding: 4px 12px; border-radius: 12px; }
</style></head><body>
<div id="strip"></div><div id="count"></div>
<script>
  var imgs = $list, start = $start, strip = document.getElementById('strip'), count = document.getElementById('count');
  imgs.forEach(function (src, i) {
    var d = document.createElement('div'); d.className = 'slide';
    var im = document.createElement('img'); im.decoding = 'async';
    // Load the start image and its neighbours now, the rest as they come close.
    im.loading = Math.abs(i - start) <= 1 ? 'eager' : 'lazy';
    im.src = src; d.appendChild(im); strip.appendChild(d);
  });
  function current() { return Math.round(strip.scrollLeft / strip.clientWidth); }
  function update() { count.textContent = (current() + 1) + ' / ' + imgs.length; }
  strip.addEventListener('scroll', update, { passive: true });
  window.addEventListener('resize', function () { strip.scrollLeft = start * strip.clientWidth; });
  requestAnimationFrame(function () { strip.scrollLeft = start * strip.clientWidth; update(); });
  if (imgs.length < 2) count.style.display = 'none';
</script></body></html>"""
        // The page URL as base, so image requests carry the referer the site expects.
        web.loadDataWithBaseURL(referer.ifBlank { srcs[start] }, html, "text/html", "utf-8", null)

        val close = ImageButton(context).apply {
            setImageResource(R.drawable.ic_close)
            setColorFilter(Color.WHITE)
            setBackgroundColor(Color.TRANSPARENT)
            contentDescription = "Close"
            setOnClickListener { dialog.dismiss() }
        }
        val root = FrameLayout(context).apply {
            addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val size = (56 * context.resources.displayMetrics.density).toInt()
            addView(close, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END).apply {
                topMargin = (24 * context.resources.displayMetrics.density).toInt()
            })
        }
        dialog.setContentView(root)
        dialog.setOnDismissListener { web.destroy() }
        dialog.show()
    }
}
