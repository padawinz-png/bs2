package com.browserscrape.app

import android.content.Context

/** Remembers the last page seen in Chrome's address bar (written by [ChromeWatcherService]). */
object CurrentPage {
    private const val PREFS = "current_page"
    private const val KEY_URL = "url"
    private const val KEY_TIME = "time"

    fun save(context: Context, url: String) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(KEY_URL, url)
            .putLong(KEY_TIME, System.currentTimeMillis())
            .apply()
    }

    fun url(context: Context): String? =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY_URL, null)

    /**
     * Chrome's address bar often hides the scheme ("example.com/page").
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
