package com.browserscrape.app

import org.json.JSONArray
import org.json.JSONObject

/** Wraps the JSON returned by extract.js and formats it for display and CSV export. */
class ScrapeResult(val json: JSONObject) {

    val url: String get() = json.optString("url")
    val title: String get() = json.optString("title")
    private val links get() = json.optJSONArray("links") ?: JSONArray()
    private val images get() = json.optJSONArray("images") ?: JSONArray()
    private val headings get() = json.optJSONArray("headings") ?: JSONArray()
    private val tables get() = json.optJSONArray("tables") ?: JSONArray()
    private val selected: JSONArray? get() = json.optJSONArray("selected")

    enum class Tab(val label: String) {
        // X_VIDEO and IG_VIDEO are never tabs of their own: the Video tab becomes one of them in
        // X and Instagram projects.
        SUMMARY("Summary"), IMAGES("Images"), VIDEO("Video"), X_VIDEO("X video"), IG_VIDEO("Instagram"), TT_VIDEO("TikTok"), H6_LIST("H6 list"), SELECTED("Selector"), TEXT("Text"),
        LINKS("Links"), HEADINGS("Headings"), TABLES("Tables"), JSON("JSON")
    }

    fun format(tab: Tab): String = when (tab) {
        Tab.SUMMARY -> summary()
        Tab.VIDEO, Tab.X_VIDEO, Tab.IG_VIDEO, Tab.TT_VIDEO -> "" // shown by MainActivity as a list
        Tab.H6_LIST -> "" // shown by MainActivity from H6Collector
        Tab.SELECTED -> selectedText()
        Tab.TEXT -> json.optString("text").ifBlank { "(no text)" } +
            if (json.optBoolean("textTruncated")) "\n\n…(truncated)" else ""
        Tab.LINKS -> list(links) { "${it.optString("text").ifBlank { "(no text)" }}\n  ${it.optString("href")}" }
        Tab.IMAGES -> list(images) { "${it.optString("alt").ifBlank { "(no alt)" }}\n  ${it.optString("src")}" }
        Tab.HEADINGS -> list(headings) { "  ".repeat((it.optInt("level", 1) - 1).coerceAtLeast(0)) + "H${it.optInt("level")} ${it.optString("text")}" }
        Tab.TABLES -> tablesText()
        Tab.JSON -> json.toString(2).let { if (it.length > DISPLAY_LIMIT) it.take(DISPLAY_LIMIT) + "\n…(use Share as JSON for the full file)" else it }
    }

    /** Images inside the elements matched by the CSS selector. */
    fun selectedImages(): List<ImageAdapter.Image> {
        val arr = selected ?: return emptyList()
        return (0 until arr.length()).map { arr.getJSONObject(it).optString("src") }
            .filter { it.isNotBlank() }.distinct().map { ImageAdapter.Image(it, "", 0, 0) }
    }

    fun videoList(): List<VideoAdapter.Video> {
        val arr = json.optJSONArray("videos") ?: return emptyList()
        return (0 until arr.length()).map { arr.getJSONObject(it) }.map { VideoAdapter.Video(it.optString("src"), it.optString("poster"), it.optInt("w"), it.optInt("h")) }
    }

    fun imageList(): List<ImageAdapter.Image> = (0 until images.length()).map {
        val o = images.getJSONObject(it)
        ImageAdapter.Image(o.optString("src"), o.optString("alt"), o.optInt("width"), o.optInt("height"))
    }

    /** H6 heading texts in the order they appear on the page. */
    fun h6Titles(): List<String> = (0 until headings.length())
        .map { headings.getJSONObject(it) }
        .filter { it.optInt("level") == 6 }
        .map { it.optString("text") }

    private fun summary(): String {
        val meta = json.optJSONObject("meta")
        val desc = meta?.optString("description").orEmpty().ifBlank { meta?.optString("og:description").orEmpty() }
        return buildString {
            appendLine(title.ifBlank { "(untitled)" })
            appendLine(url)
            json.optString("folderName").takeIf { it.isNotBlank() && it != "null" }?.let { appendLine("Username: $it") }
            if (desc.isNotBlank()) appendLine().appendLine(desc)
            appendLine()
            selected?.let { appendLine("Selector matches: ${it.length()}") }
            json.optString("selectorError").takeIf { it.isNotBlank() && it != "null" }?.let { appendLine("Selector error: $it") }
            appendLine("Links: ${links.length()}")
            appendLine("Images: ${images.length()}")
            appendLine("Videos (.mp4): ${json.optJSONArray("videos")?.length() ?: 0}")
            appendLine("Headings: ${headings.length()}")
            appendLine("Tables: ${tables.length()}")
            appendLine("Structured data blocks (JSON-LD): ${json.optJSONArray("jsonLd")?.length() ?: 0}")
            appendLine("Text: ${json.optString("text").length} characters")
            appendLine()
            appendLine("Scraped at ${json.optString("scrapedAt")}")
            appendLine()
            appendLine("Spoofed browser: " + json.optString("spoofBrowser").ifBlank { "off" })
            json.optString("realBrowser").takeIf { it.isNotBlank() }?.let { appendLine("Real browser: $it") }
            val brands = json.optJSONArray("seenBrands")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
                .filterNot { it.startsWith("Not") }
            val seenUa = json.optString("seenUserAgent")
            val seenVersion = Regex("Chrome/([\\d.]+)").find(seenUa)?.groupValues?.get(1)
            appendLine("Website reads: " + listOfNotNull(
                seenVersion?.let { "Chrome $it" + if (seenUa.contains("; wv)")) " (WebView)" else "" },
                brands.takeIf { it.isNotEmpty() }?.joinToString(", ", prefix = "brands: "),
            ).joinToString(" · ").ifBlank { "unknown" })
            if (seenUa.isNotBlank()) appendLine("User agent: $seenUa")
        }
    }

    private fun selectedText(): String {
        json.optString("selectorError").takeIf { it.isNotBlank() && it != "null" }?.let { return "Selector error: $it" }
        val arr = selected ?: return "Type a CSS selector above (for example  .price  or  h2 a) and scrape again to pull just those elements."
        return list(arr) { o ->
            buildString {
                append(o.optString("text").ifBlank { "(no text)" })
                o.optString("href").takeIf { it.isNotBlank() }?.let { append("\n  link: $it") }
                o.optString("src").takeIf { it.isNotBlank() }?.let { append("\n  image: $it") }
            }
        }
    }

    private fun tablesText(): String {
        if (tables.length() == 0) return "(no tables)"
        return buildString {
            for (i in 0 until tables.length()) {
                val t = tables.getJSONObject(i)
                val rows = t.getJSONArray("rows")
                append("Table ${i + 1}")
                t.optString("caption").takeIf { it.isNotBlank() }?.let { append(": $it") }
                appendLine(" (${rows.length()} rows)")
                for (r in 0 until minOf(rows.length(), 200)) {
                    val cells = rows.getJSONArray(r)
                    appendLine((0 until cells.length()).joinToString(" | ") { cells.optString(it) })
                }
                if (rows.length() > 200) appendLine("…")
                appendLine()
            }
        }
    }

    private inline fun list(arr: JSONArray, fmt: (JSONObject) -> String): String {
        if (arr.length() == 0) return "(none found)"
        val shown = minOf(arr.length(), 500)
        return buildString {
            appendLine("${arr.length()} found")
            appendLine()
            for (i in 0 until shown) appendLine(fmt(arr.getJSONObject(i))).appendLine()
            if (arr.length() > shown) appendLine("…and ${arr.length() - shown} more (use Share to export all)")
        }
    }

    // ---- CSV export ----

    fun csvFiles(): Map<String, String> = buildMap {
        put("links.csv", csv(listOf("text", "href"), links) { listOf(it.optString("text"), it.optString("href")) })
        put("images.csv", csv(listOf("alt", "src"), images) { listOf(it.optString("alt"), it.optString("src")) })
        selected?.let { arr ->
            put("selected.csv", csv(listOf("text", "href", "src"), arr) { listOf(it.optString("text"), it.optString("href"), it.optString("src")) })
        }
        for (i in 0 until tables.length()) {
            val rows = tables.getJSONObject(i).getJSONArray("rows")
            put("table_${i + 1}.csv", (0 until rows.length()).joinToString("\n") { r ->
                val cells = rows.getJSONArray(r)
                (0 until cells.length()).joinToString(",") { esc(cells.optString(it)) }
            })
        }
    }

    private inline fun csv(header: List<String>, arr: JSONArray, row: (JSONObject) -> List<String>): String =
        buildString {
            appendLine(header.joinToString(",") { esc(it) })
            for (i in 0 until arr.length()) appendLine(row(arr.getJSONObject(i)).joinToString(",") { esc(it) })
        }

    private fun esc(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

    companion object {
        private const val DISPLAY_LIMIT = 150_000
    }
}
