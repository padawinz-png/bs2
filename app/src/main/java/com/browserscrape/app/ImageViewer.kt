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
    /**
     * [onDelete] is called with an image's address when its red thumbs-down is pressed: the image
     * is taken off the list and the next one shows. The green thumbs-up skips to the next image.
     */
    fun show(context: Context, srcs: List<String>, startIndex: Int, referer: String, userAgent: String, onDelete: ((String) -> Unit)? = null) {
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
  function near(c) { for (var k = c - 1; k <= c + 1; k++) { var s = strip.children[k]; if (s) s.firstChild.loading = 'eager'; } }
  window.bsNext = function () {
    var c = current();
    if (c >= imgs.length - 1) return 'end';
    near(c + 1);
    strip.scrollTo({ left: (c + 1) * strip.clientWidth, behavior: 'smooth' });
    return 'ok';
  };
  window.bsRemove = function () {
    if (!imgs.length) return '';
    var c = Math.min(current(), imgs.length - 1), src = imgs[c];
    imgs.splice(c, 1);
    strip.removeChild(strip.children[c]);
    var n = Math.min(c, imgs.length - 1);
    near(n);
    strip.scrollLeft = Math.max(n, 0) * strip.clientWidth;
    update();
    count.style.display = imgs.length < 2 ? 'none' : '';
    return src;
  };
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
        val d = context.resources.displayMetrics.density
        // Green thumbs-up: next image. Red thumbs-down: delete this image from the list, show the next.
        fun thumb(icon: Int, color: Int, desc: String, onClick: () -> Unit) = ImageButton(context).apply {
            setImageResource(icon)
            setColorFilter(color)
            background = android.graphics.drawable.GradientDrawable().apply {
                shape = android.graphics.drawable.GradientDrawable.OVAL
                setColor(Color.argb(170, 0, 0, 0))
                setStroke((2 * d).toInt(), color)
            }
            val pad = (14 * d).toInt()
            setPadding(pad, pad, pad, pad)
            scaleType = android.widget.ImageView.ScaleType.FIT_CENTER
            contentDescription = desc
            setOnClickListener { onClick() }
        }
        val up = thumb(R.drawable.ic_thumb_up, Color.rgb(67, 160, 71), "Keep, next image") {
            web.evaluateJavascript("window.bsNext && bsNext()") { raw ->
                if (raw?.contains("end") == true) {
                    android.widget.Toast.makeText(context, "That was the last image", android.widget.Toast.LENGTH_SHORT).show()
                    dialog.dismiss()
                }
            }
        }
        val down = thumb(R.drawable.ic_thumb_down, Color.rgb(229, 57, 53), "Delete this image") {
            web.evaluateJavascript("window.bsRemove && bsRemove()") { raw ->
                val src = runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
                if (src.isBlank()) return@evaluateJavascript
                onDelete?.invoke(src)
                web.evaluateJavascript("imgs.length") { n -> if ((n?.toIntOrNull() ?: 0) == 0) dialog.dismiss() }
            }
        }
        val root = FrameLayout(context).apply {
            addView(web, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
            val size = (56 * d).toInt()
            addView(close, FrameLayout.LayoutParams(size, size, Gravity.TOP or Gravity.END).apply {
                topMargin = (24 * d).toInt()
            })
            if (onDelete != null) {
                val big = (64 * d).toInt()
                addView(down, FrameLayout.LayoutParams(big, big, Gravity.BOTTOM or Gravity.START).apply {
                    marginStart = (32 * d).toInt(); bottomMargin = (64 * d).toInt()
                })
                addView(up, FrameLayout.LayoutParams(big, big, Gravity.BOTTOM or Gravity.END).apply {
                    marginEnd = (32 * d).toInt(); bottomMargin = (64 * d).toInt()
                })
            }
        }
        dialog.setContentView(root)
        dialog.setOnDismissListener { web.destroy() }
        dialog.show()
    }
}
