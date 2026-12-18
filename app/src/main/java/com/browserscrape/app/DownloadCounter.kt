package com.browserscrape.app

import android.content.Context
import org.json.JSONObject

/**
 * In-app count of downloads per project: total images and videos, and the last number used for
 * each username and kind, so numbering keeps going even if files were moved or deleted.
 */
object DownloadCounter {
    private const val PREFS = "download_counts"

    private fun load(c: Context, projectId: String): JSONObject =
        runCatching { JSONObject(c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(projectId, null) ?: "{}") }
            .getOrDefault(JSONObject())

    @Synchronized
    fun lastNumber(c: Context, projectId: String, model: String, video: Boolean): Int =
        load(c, projectId).optJSONObject("last")?.optInt(key(model, video)) ?: 0

    /** Records one saved file. [isUser] is false when the name is the project's (no username). */
    @Synchronized
    fun record(c: Context, projectId: String, model: String, video: Boolean, number: Int, isUser: Boolean = true) {
        val o = load(c, projectId)
        val total = if (video) "videos" else "images"
        o.put(total, o.optInt(total) + 1)
        if (isUser) {
            val users = o.optJSONObject("users") ?: JSONObject().also { o.put("users", it) }
            val u = users.optJSONObject(model) ?: JSONObject().also { users.put(model, it) }
            u.put(total, u.optInt(total) + 1)
            u.put("lastAt", System.currentTimeMillis())
        }
        val last = o.optJSONObject("last") ?: JSONObject().also { o.put("last", it) }
        last.put(key(model, video), maxOf(number, last.optInt(key(model, video))))
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(projectId, o.toString()).apply()
    }

    data class User(val name: String, val images: Int, val videos: Int, val lastAt: Long)

    /**
     * Usernames that have had images or videos downloaded in this project, most recent first.
     * Names from before this list existed (only their last file number is known) come last with no counts.
     */
    fun users(c: Context, projectId: String, projectFolderName: String): List<User> {
        val o = load(c, projectId)
        val out = LinkedHashMap<String, User>()
        o.optJSONObject("users")?.let { users ->
            users.keys().forEach { name ->
                val u = users.optJSONObject(name) ?: return@forEach
                out[name.lowercase()] = User(name, u.optInt("images"), u.optInt("videos"), u.optLong("lastAt"))
            }
        }
        o.optJSONObject("last")?.keys()?.forEach { key ->
            val name = key.substringBeforeLast('|')
            if (name.isBlank() || name == projectFolderName.lowercase() || name in out) return@forEach
            out[name] = User(name, -1, -1, 0)
        }
        return out.values.sortedByDescending { it.lastAt }
    }

    fun summary(c: Context, projectId: String): String {
        val o = load(c, projectId)
        val i = o.optInt("images"); val v = o.optInt("videos")
        return "Downloaded with this project: $i image${if (i == 1) "" else "s"}, $v video${if (v == 1) "" else "s"}"
    }

    private fun key(model: String, video: Boolean) = model.lowercase() + "|" + if (video) "videos" else "images"
}
