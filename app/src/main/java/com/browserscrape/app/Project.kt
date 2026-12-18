package com.browserscrape.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

/**
 * Per-site settings. Stored as JSON so new fields can be added later without losing old projects:
 * unknown keys are ignored and missing keys fall back to defaults.
 */
/** A part of a site whose images are never loaded into the Images tab, picked with the pick tool. */
data class BlockedArea(val selector: String, val label: String)

data class Project(
    val id: String = UUID.randomUUID().toString(),
    val name: String,
    val baseUrl: String = "",
    val blockedImages: Set<String> = emptySet(),
    val blockedAreas: List<BlockedArea> = emptyList(),
    /** Words matched against tag, id, class and name of an image's surrounding elements. */
    val filterWords: List<String> = emptyList(),
    /** Video file names containing any of these (case ignored, * = anything) are hidden in the Video tab. */
    val videoNameFilters: List<String> = emptyList(),
    /** Every Load fills both the Images and the Video list, whichever tab is open. */
    val loadImagesAndVideos: Boolean = false,
    /** Show sites as on a computer (desktop user agent). null = automatic: on for TikTok, which pushes phones to its app. */
    val desktopSite: Boolean? = null,
    /** Class names saved with the pick tool's "Folder name" button, e.g. "post-title text-lg". */
    val folderNameClasses: List<String> = emptyList(),
    /** Which of those sets the folder name automatically on each load, or null for none. */
    val folderNameClass: String? = null,
    /** Which saved class sets are used to read the username, in order of priority (several can be on). */
    val activeFolderClasses: List<String> = listOfNotNull(folderNameClass),
    val minBytes: Long = 0,
    /** Images narrower or lower than these (in pixels) are hidden; 0 = no minimum. */
    val minWidth: Int = 0,
    val minHeight: Int = 0,
    /** A folder picked with the system folder picker (content:// tree URI), or null for Downloads/BrowserScrape/<name>. */
    val downloadFolderUri: String? = null,
    val downloadFolderLabel: String? = null,
) {
    fun toJson(): JSONObject = JSONObject()
        .put("id", id)
        .put("name", name)
        .put("baseUrl", baseUrl)
        .put("blockedImages", JSONArray(blockedImages.toList()))
        .put("filterWords", JSONArray(filterWords))
        .put("videoNameFilters", JSONArray(videoNameFilters))
        .put("loadImagesAndVideos", loadImagesAndVideos)
        .put("desktopSite", desktopSite ?: JSONObject.NULL)
        .put("folderNameClasses", JSONArray(folderNameClasses))
        .put("folderNameClass", activeFolderClasses.firstOrNull() ?: JSONObject.NULL)
        .put("activeFolderClasses", JSONArray(activeFolderClasses))
        .put("blockedAreas", JSONArray().apply {
            blockedAreas.forEach { put(JSONObject().put("selector", it.selector).put("label", it.label)) }
        })
        .put("minBytes", minBytes)
        .put("minWidth", minWidth)
        .put("minHeight", minHeight)
        .put("downloadFolderUri", downloadFolderUri ?: JSONObject.NULL)
        .put("downloadFolderLabel", downloadFolderLabel ?: JSONObject.NULL)

    /** Folder name used under Downloads/BrowserScrape when no custom folder is chosen. */
    val defaultFolderName: String get() = name.replace(Regex("[^A-Za-z0-9 ._-]"), "_").trim().ifEmpty { "Project" }

    /** True when the project's site is Instagram: only then are the Instagram features on. */
    val isInstagram: Boolean
        get() = isInstagramUrl(baseUrl)

    /** True when the project's site is X (x.com or twitter.com): its Video tab is the X video list. */
    val useDesktopSite: Boolean get() = desktopSite ?: isTikTok

    val isTikTok: Boolean
        get() = hostOf(baseUrl).let { h -> h == "tiktok.com" || h.endsWith(".tiktok.com") }

    val isX: Boolean
        get() = hostOf(baseUrl).let { h -> listOf("x.com", "twitter.com").any { h == it || h.endsWith(".$it") } }

    val folderDescription: String
        get() = downloadFolderLabel ?: "Downloads/BrowserScrape/$defaultFolderName"

    /**
     * Where downloads go, as folders under the storage root: the project's chosen folder, or
     * Downloads/BrowserScrape. Users' files go to Users/<name>/images|videos (shared by every project
     * using that root); files without a username go to the project's own images|videos folder.
     */
    val rootDescription: String
        get() = downloadFolderLabel ?: "Downloads/BrowserScrape"

    fun userPath(user: String, kind: String): List<String> = listOf(USERS_FOLDER, user, kind)

    fun ownPath(kind: String): List<String> = if (downloadFolderUri != null) listOf(kind) else listOf(defaultFolderName, kind)

    /** Where a user's files went before 0.41.0: <project folder>/<name>/images|videos. */
    fun legacyUserPath(user: String, kind: String): List<String> =
        if (downloadFolderUri != null) listOf(user, kind) else listOf(defaultFolderName, user, kind)

    fun userFolderDescription(user: String): String = "$rootDescription/$USERS_FOLDER/$user"

    companion object {
        const val USERS_FOLDER = "Users"

        fun fromJson(o: JSONObject) = Project(
            id = o.optString("id").ifEmpty { UUID.randomUUID().toString() },
            name = o.optString("name").ifEmpty { "Project" },
            baseUrl = o.optString("baseUrl"),
            blockedImages = o.optJSONArray("blockedImages")?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() } ?: emptySet(),
            blockedAreas = o.optJSONArray("blockedAreas")?.let { a ->
                (0 until a.length()).map { a.getJSONObject(it) }.map { BlockedArea(it.optString("selector"), it.optString("label")) }
                    .filter { it.selector.isNotBlank() }
            } ?: emptyList(),
            folderNameClasses = o.optJSONArray("folderNameClasses")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            folderNameClass = o.optString("folderNameClass").takeIf { it.isNotEmpty() && it != "null" },
            activeFolderClasses = o.optJSONArray("activeFolderClasses")?.let { a -> (0 until a.length()).map { a.getString(it) } }
                ?: listOfNotNull(o.optString("folderNameClass").takeIf { it.isNotEmpty() && it != "null" }),
            filterWords = o.optJSONArray("filterWords")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            loadImagesAndVideos = o.optBoolean("loadImagesAndVideos"),
            desktopSite = if (o.has("desktopSite") && !o.isNull("desktopSite")) o.optBoolean("desktopSite") else null,
            videoNameFilters = o.optJSONArray("videoNameFilters")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList(),
            minBytes = o.optLong("minBytes"),
            minWidth = if (o.has("minWidth")) o.optInt("minWidth") else legacyMinSize(o).first,
            minHeight = if (o.has("minHeight")) o.optInt("minHeight") else legacyMinSize(o).second,
            downloadFolderUri = o.optString("downloadFolderUri").takeIf { it.isNotEmpty() && it != "null" },
            downloadFolderLabel = o.optString("downloadFolderLabel").takeIf { it.isNotEmpty() && it != "null" },
        )

        /** Makes text safe to use as a folder name. */
        fun safeFolder(name: String): String =
            name.replace(Regex("[\\\\/:*?\"<>|\\p{Cntrl}]"), "_").replace(Regex("\\s+"), " ").trim().take(80).trim('.', ' ')

        fun hostOf(url: String): String {
            if (url.isBlank()) return ""
            val u = url.trim().lowercase().let { if ("://" in it) it else "https://$it" }
            return runCatching { java.net.URI(u).host }.getOrNull().orEmpty()
        }

        fun isInstagramUrl(url: String): Boolean {
            val host = hostOf(url)
            return host == "instagram.com" || host.endsWith(".instagram.com")
        }

        /** File name of a video address, without the query, e.g. "clip_720p.mp4". */
        fun fileNameOf(url: String): String =
            url.substringBefore('#').substringBefore('?').trimEnd('/').substringAfterLast('/')

        /** True when [fileName] contains [filter] (case ignored). A * in the filter matches anything. */
        fun videoNameMatches(fileName: String, filter: String): Boolean {
            val f = filter.trim()
            if (f.isEmpty()) return false
            val pattern = f.split('*').joinToString(".*") { Regex.escape(it) }
            return Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(fileName)
        }

        /** Splits "sidebar, ad*\nfooter" into words. */
        fun parseWords(text: String): List<String> =
            text.split(',', '\n', ';').map { it.trim().replace(Regex("\\s+"), " ") }.filter { it.isNotEmpty() }.distinct()

        /**
         * Converts the old single resolution minimum (total pixels, typed as "800x600" or "480000")
         * into a width and height: "800x600" becomes 800 and 600; a plain pixel count becomes a square
         * of the same area (480000 → 693 × 693).
         */
        fun legacyMinSize(o: JSONObject): Pair<Int, Int> {
            val parts = o.optString("minResolutionText").trim().lowercase().split('x', '×', '*').map { it.trim() }
            if (parts.size == 2) {
                val w = parts[0].toIntOrNull(); val h = parts[1].toIntOrNull()
                if (w != null && h != null) return w to h
            }
            val px = o.optLong("minPixels")
            if (px <= 0) return 0 to 0
            val side = Math.ceil(Math.sqrt(px.toDouble())).toInt()
            return side to side
        }

        /** Parses "800x600", "800×600", "800 x 600" or a plain pixel count. Returns null if unreadable, 0 if empty. */
        fun parsePixels(text: String): Long? {
            val t = text.trim().lowercase()
            if (t.isEmpty()) return 0
            val parts = t.split('x', '×', '*').map { it.trim() }
            return when (parts.size) {
                1 -> parts[0].toLongOrNull()
                2 -> { val w = parts[0].toLongOrNull(); val h = parts[1].toLongOrNull(); if (w != null && h != null) w * h else null }
                else -> null
            }
        }
    }
}

/** Saves projects and remembers which one is active. There is always at least one project. */
object ProjectStore {
    private const val PREFS = "projects"
    private const val KEY_LIST = "list"
    private const val KEY_ACTIVE = "active"

    private fun prefs(c: Context) = c.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    fun all(c: Context): List<Project> {
        val arr = JSONArray(prefs(c).getString(KEY_LIST, "[]"))
        val list = (0 until arr.length()).map { Project.fromJson(arr.getJSONObject(it)) }
        if (list.isNotEmpty()) return list
        val first = Project(name = "Default")
        saveAll(c, listOf(first))
        setActive(c, first.id)
        return listOf(first)
    }

    fun get(c: Context, id: String): Project? = all(c).firstOrNull { it.id == id }

    fun active(c: Context): Project {
        val list = all(c)
        val id = prefs(c).getString(KEY_ACTIVE, null)
        return list.firstOrNull { it.id == id } ?: list.first()
    }

    fun setActive(c: Context, id: String) = prefs(c).edit().putString(KEY_ACTIVE, id).apply()

    /** Adds or replaces a project (matched by id). */
    fun save(c: Context, project: Project) {
        val list = all(c).toMutableList()
        val i = list.indexOfFirst { it.id == project.id }
        if (i >= 0) list[i] = project else list += project
        saveAll(c, list)
    }

    fun delete(c: Context, id: String) {
        ProjectIcons.delete(c, id)
        val remaining = all(c).filterNot { it.id == id }
        saveAll(c, remaining)
        if (prefs(c).getString(KEY_ACTIVE, null) == id) prefs(c).edit().remove(KEY_ACTIVE).apply()
        all(c) // recreates "Default" if that was the last one
    }

    fun block(c: Context, id: String, src: String) = block(c, id, listOf(src))
    fun block(c: Context, id: String, srcs: Collection<String>) = get(c, id)?.let { save(c, it.copy(blockedImages = it.blockedImages + srcs)) }
    /**
     * One-time additions to named projects that were asked for in chat, applied once each on the user's phone.
     * Each entry: (marker key, project name, filter entry).
     */
    private val seededFilters = listOf(Triple("seed_scor_object_cover_v1", "Scor", "object-cover size-full"))

    fun applySeeds(c: Context) {
        val p = prefs(c)
        for ((key, projectName, entry) in seededFilters) {
            if (p.getBoolean(key, false)) continue
            val project = all(c).firstOrNull { it.name.trim().equals(projectName, ignoreCase = true) } ?: continue
            if (entry !in project.filterWords) save(c, project.copy(filterWords = project.filterWords + entry))
            p.edit().putBoolean(key, true).apply()
        }
    }

    /** Saves class names for reading the username; each newly picked one is switched on too. */
    fun addFolderClass(c: Context, id: String, classes: String) = get(c, id)?.let { p ->
        val list = if (classes in p.folderNameClasses) p.folderNameClasses else p.folderNameClasses + classes
        val active = if (classes in p.activeFolderClasses) p.activeFolderClasses else p.activeFolderClasses + classes
        save(c, p.copy(folderNameClasses = list, activeFolderClasses = active))
    }

    fun blockArea(c: Context, id: String, area: BlockedArea) = get(c, id)?.let { p ->
        if (p.blockedAreas.none { it.selector == area.selector }) save(c, p.copy(blockedAreas = p.blockedAreas + area))
    }
    fun unblock(c: Context, id: String, srcs: Collection<String>) = get(c, id)?.let { save(c, it.copy(blockedImages = it.blockedImages - srcs.toSet())) }

    private fun saveAll(c: Context, list: List<Project>) {
        val arr = JSONArray()
        list.forEach { arr.put(it.toJson()) }
        prefs(c).edit().putString(KEY_LIST, arr.toString()).apply()
    }
}
