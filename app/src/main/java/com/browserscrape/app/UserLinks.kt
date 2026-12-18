package com.browserscrape.app

import android.content.Context
import org.json.JSONObject

/**
 * Usernames connected across projects (e.g. "John1" on one site and "John2" on another), so their
 * downloads land in one folder. Every connected name points to the same home: a project and the
 * username whose folder and file names are used.
 */
object UserLinks {
    private const val PREFS = "user_links"

    data class Home(val projectId: String, val name: String)

    private fun key(projectId: String, name: String) = projectId + "|" + name.lowercase()
    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun parse(s: String?): Home? = s?.let {
        runCatching { JSONObject(it).let { o -> Home(o.getString("project"), o.getString("name")) } }.getOrNull()
    }

    /**
     * The name shown in the app: connected usernames all show as their group's name (the one their
     * files are saved as); each project keeps its own username behind it.
     */
    fun displayName(c: Context, projectId: String, name: String): String = home(c, projectId, name)?.name ?: name

    /** Where this user's files go, or null when it isn't connected. */
    fun home(c: Context, projectId: String, name: String): Home? = parse(prefs(c).getString(key(projectId, name), null))

    /** The other names connected to this one, as (projectId, name) pairs. */
    fun connected(c: Context, projectId: String, name: String): List<Pair<String, String>> {
        val home = home(c, projectId, name) ?: return emptyList()
        val self = key(projectId, name)
        return prefs(c).all.mapNotNull { (k, v) ->
            if (k == self || parse(v as? String) != home) null
            else k.substringBefore('|') to (namesOf(c)[k] ?: k.substringAfter('|'))
        }
    }

    /** Display names as typed (keys are lowercase). */
    private fun namesOf(c: Context): Map<String, String> =
        c.getSharedPreferences(PREFS + "_names", Context.MODE_PRIVATE).all.mapValues { it.value as String }

    /** Connects two users; both, and anything already connected to either, now save to [home]. */
    @Synchronized
    fun connect(c: Context, a: Pair<String, String>, b: Pair<String, String>, home: Home) {
        val old = setOfNotNull(home(c, a.first, a.second), home(c, b.first, b.second))
        val value = JSONObject().put("project", home.projectId).put("name", home.name).toString()
        val edit = prefs(c).edit()
        prefs(c).all.forEach { (k, v) -> if (parse(v as? String) in old) edit.putString(k, value) }
        edit.putString(key(a.first, a.second), value).putString(key(b.first, b.second), value).apply()
        c.getSharedPreferences(PREFS + "_names", Context.MODE_PRIVATE).edit()
            .putString(key(a.first, a.second), a.second).putString(key(b.first, b.second), b.second).apply()
        cleanUp(c)
    }

    /** This user and everyone connected to it, as (projectId, name) pairs. */
    fun group(c: Context, projectId: String, name: String): List<Pair<String, String>> =
        listOf(projectId to name) + connected(c, projectId, name)

    /** Changes which username (and project) a connected group saves as. */
    @Synchronized
    fun setHome(c: Context, projectId: String, name: String, home: Home) {
        val old = home(c, projectId, name) ?: return
        val value = JSONObject().put("project", home.projectId).put("name", home.name).toString()
        val edit = prefs(c).edit()
        prefs(c).all.forEach { (k, v) -> if (parse(v as? String) == old) edit.putString(k, value) }
        edit.apply()
    }

    /** Renames a username: its connection, and any group saving under its name, follow. */
    @Synchronized
    fun rename(c: Context, projectId: String, old: String, new: String) {
        val oldHome = Home(projectId, old)
        val newValue = JSONObject().put("project", projectId).put("name", new).toString()
        val edit = prefs(c).edit()
        prefs(c).all.forEach { (k, v) ->
            val h = parse(v as? String) ?: return@forEach
            if (h.projectId == projectId && h.name.equals(old, ignoreCase = true)) edit.putString(k, newValue)
        }
        val oldKey = key(projectId, old)
        prefs(c).getString(oldKey, null)?.let { v ->
            val h = parse(v)
            val value = if (h != null && h.projectId == oldHome.projectId && h.name.equals(old, ignoreCase = true)) newValue else v
            edit.remove(oldKey).putString(key(projectId, new), value)
        }
        edit.commit()
        val names = c.getSharedPreferences(PREFS + "_names", Context.MODE_PRIVATE)
        names.edit().remove(oldKey).putString(key(projectId, new), new).apply()
    }

    @Synchronized
    fun unlink(c: Context, projectId: String, name: String) {
        prefs(c).edit().remove(key(projectId, name)).apply()
        cleanUp(c)
    }

    /** A home left with only one name is no connection at all. */
    private fun cleanUp(c: Context) {
        val all = prefs(c).all.mapNotNull { (k, v) -> parse(v as? String)?.let { k to it } }
        val counts = all.groupingBy { it.second }.eachCount()
        val edit = prefs(c).edit()
        all.forEach { (k, h) -> if ((counts[h] ?: 0) < 2) edit.remove(k) }
        edit.apply()
    }
}
