package com.browserscrape.app

import android.content.Context

/** Turns a typed address into a full URL. */
object CurrentPage {
    /**
     * Typed addresses often leave out the scheme ("example.com/page").
     * Returns a full URL, or null when the text looks like a search query rather than an address.
     */
    fun normalize(raw: String): String? {
        val text = raw.trim()
        if (text.isEmpty() || text.contains(' ')) return null
        if (text.startsWith("http://") || text.startsWith("https://")) return text
        if (text.startsWith("chrome://") || text.startsWith("about:")) return null
        if (!text.contains('.')) return null
        return "https://$text"
    }
}
