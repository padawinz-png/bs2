package com.browserscrape.app

import android.content.Context
import org.json.JSONObject

/**
 * Pages linked to usernames, kept apart from the Users list so that deleting a user keeps its
 * linked page. Pages are removed only by hand (Linked pages window, or Unlink page).
 * Stored per project: { projectId: { lowercase name: { "name": shown name, "url": address } } }.
 */
object LinkedPages {
    private const val PREFS = "linked_pages"
    private const val MIGRATED = "migrated_from_users"

    data class Link(val projectId: String, val name: String, val url: String)

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun load(c: Context, projectId: String): JSONObject {
        migrate(c)
        return runCatching { JSONObject(prefs(c).getString(projectId, null) ?: "{}") }.getOrDefault(JSONObject())
    }

    private fun store(c: Context, projectId: String, o: JSONObject) {
        prefs(c).edit().apply { if (o.length() == 0) remove(projectId) else putString(projectId, o.toString()) }.apply()
    }

    /** Pages linked before 0.50.0 were saved on the user entry; copy them over once. */
    @Synchronized
    private fun migrate(c: Context) {
        val p = prefs(c)
        if (p.getBoolean(MIGRATED, false)) return
        val counts = c.getSharedPreferences("download_counts", Context.MODE_PRIVATE)
        val edit = p.edit()
        counts.all.forEach { (projectId, raw) ->
            val users = runCatching { JSONObject(raw as String).optJSONObject("users") }.getOrNull() ?: return@forEach
            val out = JSONObject()
            users.keys().forEach { name ->
                val page = users.optJSONObject(name)?.optString("page").orEmpty()
                if (page.isNotBlank()) out.put(name.lowercase(), JSONObject().put("name", name).put("url", page))
            }
            if (out.length() > 0) edit.putString(projectId, out.toString())
        }
        edit.putBoolean(MIGRATED, true).commit()
    }

    fun get(c: Context, projectId: String, name: String): String? =
        load(c, projectId).optJSONObject(name.lowercase())?.optString("url")?.takeIf { it.isNotBlank() }

    @Synchronized
    fun set(c: Context, projectId: String, name: String, url: String?) {
        val o = load(c, projectId)
        if (url.isNullOrBlank()) o.remove(name.lowercase())
        else o.put(name.lowercase(), JSONObject().put("name", name).put("url", url))
        store(c, projectId, o)
    }

    /** Every linked page in a project, by name. */
    fun inProject(c: Context, projectId: String): List<Link> {
        val o = load(c, projectId)
        return o.keys().asSequence().mapNotNull { k ->
            val e = o.optJSONObject(k) ?: return@mapNotNull null
            val url = e.optString("url").takeIf { it.isNotBlank() } ?: return@mapNotNull null
            Link(projectId, e.optString("name").ifBlank { k }, url)
        }.sortedBy { it.name.lowercase() }.toList()
    }

    /** Every linked page in every project. */
    fun all(c: Context): List<Link> {
        migrate(c)
        return prefs(c).all.keys.filter { it != MIGRATED }.flatMap { inProject(c, it) }
    }

    @Synchronized
    fun rename(c: Context, projectId: String, old: String, new: String) {
        val o = load(c, projectId)
        val e = o.optJSONObject(old.lowercase()) ?: return
        o.remove(old.lowercase())
        if (!o.has(new.lowercase())) o.put(new.lowercase(), e.put("name", new))
        store(c, projectId, o)
    }
}
