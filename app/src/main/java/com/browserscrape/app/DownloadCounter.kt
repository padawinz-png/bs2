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

    private fun store(c: Context, projectId: String, o: JSONObject) =
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(projectId, o.toString()).apply()

    /** The users object, keyed by name; finds an existing entry whatever its case. */
    private fun userEntry(o: JSONObject, name: String, create: Boolean): JSONObject? {
        val users = o.optJSONObject("users") ?: if (create) JSONObject().also { o.put("users", it) } else return null
        users.keys().forEach { k -> if (k.equals(name, ignoreCase = true)) return users.optJSONObject(k) }
        return if (create) JSONObject().also { users.put(name, it) } else null
    }

    /**
     * Records one saved file. [user] gets the count in this project (null when the file was named after
     * the project). The file number is kept under [numberProjectId]/[prefix], which differ from this
     * project and username when the user is connected to one in another project.
     */
    @Synchronized
    fun record(c: Context, projectId: String, user: String?, video: Boolean, number: Int, prefix: String, numberProjectId: String = projectId) {
        val o = load(c, projectId)
        val total = if (video) "videos" else "images"
        o.put(total, o.optInt(total) + 1)
        if (user != null) {
            val u = userEntry(o, user, create = true)!!
            u.put(total, u.optInt(total) + 1)
            u.put("lastAt", System.currentTimeMillis())
        }
        val n = if (numberProjectId == projectId) o else load(c, numberProjectId)
        val last = n.optJSONObject("last") ?: JSONObject().also { n.put("last", it) }
        last.put(key(prefix, video), maxOf(number, last.optInt(key(prefix, video))))
        store(c, projectId, o)
        if (n !== o) store(c, numberProjectId, n)
    }

    /** Makes sure numbering for [prefix] goes on above [number] (after files were renamed into it). */
    @Synchronized
    fun raiseLastNumber(c: Context, projectId: String, prefix: String, video: Boolean, number: Int) {
        val o = load(c, projectId)
        val last = o.optJSONObject("last") ?: JSONObject().also { o.put("last", it) }
        last.put(key(prefix, video), maxOf(number, last.optInt(key(prefix, video))))
        store(c, projectId, o)
    }

    /** Saves a username in the project without any downloads. Returns false if it was already there. */
    @Synchronized
    fun addUser(c: Context, projectId: String, name: String): Boolean {
        val o = load(c, projectId)
        if (userEntry(o, name, create = false) != null ||
            o.optJSONObject("last")?.keys()?.asSequence()?.any { it.substringBeforeLast('|') == name.lowercase() } == true) return false
        userEntry(o, name, create = true)!!.put("addedAt", System.currentTimeMillis())
        store(c, projectId, o)
        return true
    }

    /**
     * Links a page address to a username (added to the project if it isn't there yet), for quick access.
     * The link is kept in [LinkedPages], so it stays when the user is deleted.
     */
    @Synchronized
    fun setPage(c: Context, projectId: String, name: String, url: String?) {
        if (!url.isNullOrBlank()) {
            val o = load(c, projectId)
            if (userEntry(o, name, create = false) == null) {
                userEntry(o, name, create = true)!!.put("addedAt", System.currentTimeMillis())
                store(c, projectId, o)
            }
        }
        LinkedPages.set(c, projectId, name, url)
    }

    /**
     * Renames a username in the project: its counts, linked page and file numbering move to [new]
     * (added to an existing [new] entry if there is one).
     */
    @Synchronized
    fun renameUser(c: Context, projectId: String, old: String, new: String) {
        val o = load(c, projectId)
        val users = o.optJSONObject("users") ?: JSONObject().also { o.put("users", it) }
        val oldKey = users.keys().asSequence().firstOrNull { it.equals(old, ignoreCase = true) }
        val from = oldKey?.let { users.optJSONObject(it) } ?: JSONObject().put("addedAt", System.currentTimeMillis())
        oldKey?.let { users.remove(it) }
        val existing = users.keys().asSequence().firstOrNull { it.equals(new, ignoreCase = true) }
        val into = existing?.let { users.optJSONObject(it).also { users.remove(existing) } } ?: JSONObject()
        listOf("images", "videos").forEach { k -> into.put(k, into.optInt(k) + from.optInt(k)) }
        listOf("lastAt", "addedAt").forEach { k -> maxOf(into.optLong(k), from.optLong(k)).takeIf { it > 0 }?.let { into.put(k, it) } }
        users.put(new, into)
        o.optJSONObject("last")?.let { last ->
            for (kind in listOf("images", "videos")) {
                val ok = old.lowercase() + "|" + kind
                if (!last.has(ok)) continue
                val nk = new.lowercase() + "|" + kind
                last.put(nk, maxOf(last.optInt(nk), last.optInt(ok)))
                last.remove(ok)
            }
        }
        store(c, projectId, o)
        LinkedPages.rename(c, projectId, old, new)
    }

    /** Removes a username from the project's list (its files and linked page are left alone). */
    @Synchronized
    fun deleteUser(c: Context, projectId: String, name: String) {
        val o = load(c, projectId)
        o.optJSONObject("users")?.let { users ->
            users.keys().asSequence().toList().filter { it.equals(name, ignoreCase = true) }.forEach { users.remove(it) }
        }
        o.optJSONObject("last")?.let { last ->
            last.keys().asSequence().toList().filter { it.substringBeforeLast('|') == name.lowercase() }.forEach { last.remove(it) }
        }
        store(c, projectId, o)
        UserLinks.unlink(c, projectId, name)
    }

    /** [images] is -1 for names downloaded before counts were kept. [lastAt] is when it was added if nothing was downloaded. */
    data class User(val name: String, val images: Int, val videos: Int, val lastAt: Long, val page: String? = null) {
        val hasFiles get() = images != 0 || videos != 0
    }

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
                out[name.lowercase()] = User(name, u.optInt("images"), u.optInt("videos"), u.optLong("lastAt").takeIf { it > 0 } ?: u.optLong("addedAt"),
                    LinkedPages.get(c, projectId, name))
            }
        }
        o.optJSONObject("last")?.keys()?.forEach { key ->
            val name = key.substringBeforeLast('|')
            if (name.isBlank() || name == projectFolderName.lowercase() || name in out) return@forEach
            out[name] = User(name, -1, -1, 0, LinkedPages.get(c, projectId, name))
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

/** A linked page chosen with Open in the project editor's Users tab, opened by the main screen when it comes back. */
object PendingPage {
    @Volatile var url: String? = null
}
