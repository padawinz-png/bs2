package com.browserscrape.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * Which icons the top menu (next to the project button) and the bottom menu (next to the tabs)
 * show, in what order, and custom dropdown icons that group several functions under one icon.
 * A function has at most one icon of its own but can also be in any number of dropdowns. Settings
 * can be moved but never removed, so this screen can always be reached.
 */
object MenuConfig {
    private const val KEY = "menu_config"

    enum class Action(val label: String, val icon: Int) {
        REFRESH("Refresh", R.drawable.ic_refresh),
        ALL_USERS("Users", R.drawable.ic_group),
        LINK("Linked pages", R.drawable.ic_link),
        PICK("Pick tool", R.drawable.ic_pick),
        SETTINGS("Settings", R.drawable.ic_settings),
        AUTOSWIPE("Autoswiper", R.drawable.ic_autoswipe),
        AUTOCLICK("Autoclicker", R.drawable.ic_autoclick),
        COLLAPSE("Show only the tabs", R.drawable.ic_expand_more),
        EXPAND("Taller bottom panel", R.drawable.ic_expand_less),
        FULLSCREEN("Full screen", R.drawable.ic_fullscreen_up),
        MENU_EDITOR("Edit menus", R.drawable.ic_tune),
    }

    /** Icons a dropdown can have. */
    val GROUP_ICONS = listOf(
        "more" to R.drawable.ic_more_vert,
        "menu" to R.drawable.ic_menu,
        "folder" to R.drawable.ic_folder,
        "star" to R.drawable.ic_star,
        "bolt" to R.drawable.ic_bolt,
        "tune" to R.drawable.ic_tune,
    )

    fun groupIcon(key: String): Int = GROUP_ICONS.firstOrNull { it.first == key }?.second ?: R.drawable.ic_more_vert

    sealed class Entry {
        data class Single(val action: Action) : Entry()
        data class Group(val name: String, val icon: String, val items: List<Action>) : Entry()
    }

    data class Menus(val top: List<Entry>, val bottom: List<Entry>) {
        fun placed(): Set<Action> = (top + bottom).flatMap {
            when (it) { is Entry.Single -> listOf(it.action); is Entry.Group -> it.items }
        }.toSet()
        fun unplaced(): List<Action> = Action.entries.filter { it !in placed() }
    }

    val DEFAULT = Menus(
        top = listOf(Action.REFRESH, Action.ALL_USERS, Action.LINK, Action.PICK, Action.SETTINGS).map { Entry.Single(it) },
        bottom = listOf(Action.AUTOSWIPE, Action.AUTOCLICK, Action.COLLAPSE, Action.EXPAND, Action.FULLSCREEN).map { Entry.Single(it) },
    )

    fun load(c: Context): Menus {
        val raw = AppSettings.prefs(c).getString(KEY, null) ?: return DEFAULT
        return runCatching {
            val o = JSONObject(raw)
            fixUp(Menus(parse(o.optJSONArray("top")), parse(o.optJSONArray("bottom"))))
        }.getOrDefault(DEFAULT)
    }

    fun save(c: Context, m: Menus) {
        val fixed = fixUp(m)
        AppSettings.prefs(c).edit().putString(KEY, JSONObject().put("top", toJson(fixed.top)).put("bottom", toJson(fixed.bottom)).toString()).apply()
    }

    fun reset(c: Context) = AppSettings.prefs(c).edit().remove(KEY).apply()

    /**
     * At most one own icon per function (across both menus), no function twice in one dropdown,
     * no empty dropdowns, and Settings always somewhere (added to the top menu if missing).
     * A function may have its own icon and also be in dropdowns.
     */
    fun fixUp(m: Menus): Menus {
        val singles = HashSet<Action>()
        fun clean(list: List<Entry>): List<Entry> = list.mapNotNull { e ->
            when (e) {
                is Entry.Single -> if (singles.add(e.action)) e else null
                is Entry.Group -> e.copy(items = e.items.distinct()).takeIf { it.items.isNotEmpty() }
            }
        }
        val top = clean(m.top)
        val bottom = clean(m.bottom)
        val menus = Menus(top, bottom)
        return if (Action.SETTINGS in menus.placed()) menus else Menus(top + Entry.Single(Action.SETTINGS), bottom)
    }

    private fun parse(a: JSONArray?): List<Entry> {
        if (a == null) return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            when (val v = a.get(i)) {
                is String -> action(v)?.let { Entry.Single(it) }
                is JSONObject -> {
                    val items = v.optJSONArray("items")?.let { arr -> (0 until arr.length()).mapNotNull { action(arr.optString(it)) } }.orEmpty()
                    Entry.Group(v.optString("name").ifBlank { "Menu" }, v.optString("icon", "more"), items)
                }
                else -> null
            }
        }
    }

    private fun action(name: String) = Action.entries.firstOrNull { it.name == name }

    private fun toJson(list: List<Entry>) = JSONArray().apply {
        list.forEach { e ->
            when (e) {
                is Entry.Single -> put(e.action.name)
                is Entry.Group -> put(JSONObject().put("name", e.name).put("icon", e.icon).put("items", JSONArray(e.items.map { it.name })))
            }
        }
    }
}
