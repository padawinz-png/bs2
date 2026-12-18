package com.browserscrape.app

import org.json.JSONArray

/** A video from an X post, with the .mp4 files X offers for it (one per quality). */
data class XVideo(
    val id: String,
    val user: String,
    val tweetId: String,
    val n: Int,
    val postUrl: String,
    val thumb: String,
    val width: Int,
    val height: Int,
    val durationMs: Long,
    val isGif: Boolean,
    val variants: List<Variant>,
) {
    data class Variant(val url: String, val bitrate: Int, val width: Int, val height: Int) {
        /** The shorter side, e.g. 720 for 1280×720 or 720×1280. */
        val p: Int get() = minOf(width, height)
    }

    enum class Quality(val label: String, val maxP: Int) {
        BEST("Best", Int.MAX_VALUE),
        P1080("1080p max", 1080),
        P720("720p max", 720),
        P480("480p max", 480),
        SMALLEST("Smallest", 0),
    }

    /** The file to download for [q]: the best one within the limit, or the smallest if none fits. */
    fun pick(q: Quality): Variant {
        val byQuality = variants.sortedWith(compareBy<Variant>({ it.bitrate }, { it.p }))
        if (q == Quality.SMALLEST) return byQuality.first()
        return byQuality.lastOrNull { it.p == 0 || it.p <= q.maxP } ?: byQuality.first()
    }

    /** e.g. "nasa_1868012345678901234_1_720p.mp4". */
    fun fileName(v: Variant): String {
        val base = listOf(user.ifBlank { "x" }, tweetId.ifBlank { id }, n.toString()).joinToString("_")
        val quality = if (v.p > 0) "_${v.p}p" else ""
        return Project.safeFolder(base + quality).ifBlank { "x_video" } + ".mp4"
    }

    fun toVideo(q: Quality): VideoAdapter.Video {
        val v = pick(q)
        return VideoAdapter.Video(
            src = v.url,
            poster = thumb,
            pageWidth = v.width.takeIf { it > 0 } ?: width,
            pageHeight = v.height.takeIf { it > 0 } ?: height,
            key = id,
            name = fileName(v),
            label = listOfNotNull(user.takeIf { it.isNotBlank() }?.let { "@$it" }, "GIF".takeIf { isGif }).joinToString(" · ").ifBlank { null },
        )
    }

    companion object {
        fun parse(arr: JSONArray?): List<XVideo> {
            if (arr == null) return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val o = arr.optJSONObject(i) ?: return@mapNotNull null
                val vs = o.optJSONArray("variants") ?: return@mapNotNull null
                val variants = (0 until vs.length()).mapNotNull { j ->
                    vs.optJSONObject(j)?.let { Variant(it.optString("url"), it.optInt("bitrate"), it.optInt("w"), it.optInt("h")) }
                }.filter { it.url.isNotBlank() }
                if (variants.isEmpty()) return@mapNotNull null
                XVideo(
                    id = o.optString("id"),
                    user = o.optString("user"),
                    tweetId = o.optString("tweetId"),
                    n = o.optInt("n", 1),
                    postUrl = o.optString("url"),
                    thumb = o.optString("thumb"),
                    width = o.optInt("w"),
                    height = o.optInt("h"),
                    durationMs = o.optLong("durationMs"),
                    isGif = o.optString("type") == "animated_gif",
                    variants = variants,
                )
            }
        }
    }
}
