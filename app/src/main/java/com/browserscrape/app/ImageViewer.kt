package com.browserscrape.app

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.graphics.Color
import android.text.Html
import android.view.Gravity
import android.view.ViewGroup
import android.webkit.WebView
import android.widget.FrameLayout
import android.widget.ImageButton

/**
 * Full-size image in a full-screen dialog. Uses a WebView so every format the page uses
 * (GIF, WebP, SVG…) works, pinch-to-zoom is built in, and the site's cookies and referer are sent.
 */
object ImageViewer {
    @SuppressLint("SetJavaScriptEnabled")
    fun show(context: Context, src: String, referer: String) {
        val dialog = Dialog(context, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val web = WebView(context).apply {
            setBackgroundColor(Color.BLACK)
            settings.builtInZoomControls = true
            settings.displayZoomControls = false
            settings.loadWithOverviewMode = true
            settings.useWideViewPort = true
        }
        val safeSrc = Html.escapeHtml(src)
        val html = """<!DOCTYPE html><html><head>
            <meta name="viewport" content="width=device-width, initial-scale=1, minimum-scale=1, maximum-scale=10, user-scalable=yes">
            <style>html,body{margin:0;height:100%;background:#000;display:flex;align-items:center;justify-content:center}
            img{max-width:100%;max-height:100%;object-fit:contain}</style></head>
            <body><img src="$safeSrc"></body></html>"""
        // The page URL as base, so the image request carries the same referer the site expects.
        web.loadDataWithBaseURL(referer.ifBlank { src }, html, "text/html", "utf-8", null)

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
