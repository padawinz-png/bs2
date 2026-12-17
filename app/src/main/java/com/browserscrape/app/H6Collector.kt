package com.browserscrape.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Running list of H6 heading titles. Each "Collect H6" press appends the titles found on the
 * page, in page order, skipping any title already in the list, so re-scraping a page that has
 * loaded more content adds only the new ones at the bottom. Saved between app launches.
 */
class H6Collector(context: Context) {

    data class Item(val title: String, val url: String, val collectedAt: String)

    private val prefs = context.getSharedPreferences("h6_list", Context.MODE_PRIVATE)
    private val _items = mutableListOf<Item>()
    val items: List<Item> get() = _items

    init {
        val arr = JSONArray(prefs.getString(KEY, "[]"))
        for (i in 0 until arr.length()) {
            val o = arr.getJSONObject(i)
            _items += Item(o.optString("title"), o.optString("url"), o.optString("collectedAt"))
        }
    }

    /** Appends titles not already collected. Returns how many were added. */
    fun add(titles: List<String>, url: String, collectedAt: String): Int {
        val seen = _items.mapTo(HashSet()) { it.title }
        var added = 0
        for (t in titles) {
            if (t.isNotBlank() && seen.add(t)) {
                _items += Item(t, url, collectedAt)
                added++
            }
        }
        if (added > 0) save()
        return added
    }

    fun clear() {
        _items.clear()
        save()
    }

    fun display(): String =
        if (_items.isEmpty()) "No H6 titles collected yet.\n\nScrape a page, then tap Collect H6. Scroll or load more in Show page, tap Collect H6 again, and only the new titles are added at the bottom."
        else buildString {
            appendLine("${_items.size} H6 titles")
            appendLine()
            _items.forEachIndexed { i, it -> appendLine("${i + 1}. ${it.title}") }
        }

    fun csv(): String = buildString {
        appendLine("number,title,page_url,collected_at")
        _items.forEachIndexed { i, it ->
            appendLine(listOf((i + 1).toString(), it.title, it.url, it.collectedAt).joinToString(",") { esc(it) })
        }
    }

    private fun save() {
        val arr = JSONArray()
        _items.forEach { arr.put(JSONObject().put("title", it.title).put("url", it.url).put("collectedAt", it.collectedAt)) }
        prefs.edit().putString(KEY, arr.toString()).apply()
    }

    private fun esc(s: String) =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    companion object { private const val KEY = "items" }
}
