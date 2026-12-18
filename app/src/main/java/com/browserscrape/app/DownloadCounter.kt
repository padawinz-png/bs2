package com.browserscrape.app

import android.content.Context
import org.json.JSONObject

/**
 * In-app count of downloads per project: total images and videos, and the last number used for
 * each model name and kind, so numbering keeps going even if files were moved or deleted.
 */
object DownloadCounter {
    private const val PREFS = "download_counts"

    private fun load(c: Context, projectId: String): JSONObject =
        runCatching { JSONObject(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(projectId, null) ?: "{}") }
            .getOrDefault(JSONObject())

    @Synchronized
    fun lastNumber(c: Context, projectId: String, model: String, video: Boolean): Int =
        load(c, projectId).optJSONObject("last")?.optInt(key(model, video)) ?: 0

    /** Records one saved file. */
    @Synchronized
    fun record(c: Context, projectId: String, model: String, video: Boolean, number: Int) {
        val o = load(c, projectId)
        val total = if (video) "videos" else "images"
        o.put(total, o.optInt(total) + 1)
        val last = o.optJSONObject("last") ?: JSONObject().also { o.put("last", it) }
        last.put(key(model, video), maxOf(number, last.optInt(key(model, video))))
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(projectId, o.toString()).apply()
    }

    fun summary(c: Context, projectId: String): String {
        val o = load(c, projectId)
        val i = o.optInt("images"); val v = o.optInt("videos")
        return "Downloaded with this project: $i image${if (i == 1) "" else "s"}, $v video${if (v == 1) "" else "s"}"
    }

    private fun key(model: String, video: Boolean) = model.lowercase() + "|" + if (video) "videos" else "images"
}
