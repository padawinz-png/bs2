package com.browserscrape.app

import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.ScrollView
import android.widget.TextView
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.browserscrape.app.MenuConfig.Action

/**
 * Settings › Top and bottom menus: add, remove and order the icons of the top menu and the bottom
 * menu, and make dropdown icons that group functions together. Saved as you go.
 */
class MenuEditorActivity : AppCompatActivity() {

    /** A dropdown while editing. */
    private class Group(var name: String, var icon: String, val items: MutableList<Action>)

    /** Each menu is a list of Action (single icon) or Group (dropdown). */
    private val top = mutableListOf<Any>()
    private val bottom = mutableListOf<Any>()
    private lateinit var list: LinearLayout
    private val dp get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(MaterialToolbar(this).apply {
            title = "Top and bottom menus"
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            setNavigationOnClickListener { finish() }
            menu.add("Reset").setShowAsAction(android.view.MenuItem.SHOW_AS_ACTION_ALWAYS)
            setOnMenuItemClickListener {
                MaterialAlertDialogBuilder(this@MenuEditorActivity)
                    .setMessage("Put both menus back to how they came?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Reset") { _, _ -> MenuConfig.reset(this@MenuEditorActivity); loadFrom(MenuConfig.DEFAULT); render() }
                    .show()
                true
            }
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(4), px(8), px(32)) }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        root.padForSystemBars()
        loadFrom(MenuConfig.load(this))
        render()
    }

    private fun loadFrom(m: MenuConfig.Menus) {
        fun conv(l: List<MenuConfig.Entry>) = l.map { e ->
            when (e) {
                is MenuConfig.Entry.Single -> e.action
                is MenuConfig.Entry.Group -> Group(e.name, e.icon, e.items.toMutableList())
            }
        }
        top.clear(); top.addAll(conv(m.top))
        bottom.clear(); bottom.addAll(conv(m.bottom))
    }

    private fun toMenus(): MenuConfig.Menus {
        fun conv(l: List<Any>) = l.mapNotNull { e ->
            when (e) {
                is Action -> MenuConfig.Entry.Single(e)
                is Group -> MenuConfig.Entry.Group(e.name, e.icon, e.items.toList())
                else -> null
            }
        }
        return MenuConfig.Menus(conv(top), conv(bottom))
    }

    /** Saves, tidies (Settings put back if it went missing, empty dropdowns dropped) and redraws. */
    private fun changed() {
        MenuConfig.save(this, toMenus())
        loadFrom(MenuConfig.load(this))
        render()
    }

    private fun groups(): List<Pair<String, Group>> =
        top.filterIsInstance<Group>().map { "top menu" to it } + bottom.filterIsInstance<Group>().map { "bottom menu" to it }

    /** Functions that have their own icon in either menu (at most once each). */
    private fun singles(): Set<Action> = (top + bottom).filterIsInstance<Action>().toSet()

    /** How many places [a] is in (its own icon plus dropdowns). */
    private fun occurrences(a: Action) = (top + bottom).sumOf { if (it is Group) it.items.count { x -> x == a } else if (it == a) 1 else 0 }

    private fun placed(): Set<Action> = (top + bottom).flatMap { if (it is Group) it.items else listOf(it as Action) }.toSet()

    // ---- drawing ----

    private fun color(attr: Int) = MaterialColors.getColor(list, attr)

    private fun iconButton(icon: Int, desc: String, enabled: Boolean = true, onClick: (View) -> Unit) = ImageButton(this).apply {
        setImageResource(icon)
        imageTintList = android.content.res.ColorStateList.valueOf(color(com.google.android.material.R.attr.colorOnSurfaceVariant))
        background = null
        contentDescription = desc
        isEnabled = enabled
        alpha = if (enabled) 1f else 0.3f
        setOnClickListener { onClick(it) }
    }

    private fun row(icon: Int, label: String, indent: Int, vararg actions: View): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        setPadding(px(indent), 0, 0, 0)
        addView(ImageView(this@MenuEditorActivity).apply {
            setImageResource(icon)
            imageTintList = android.content.res.ColorStateList.valueOf(color(com.google.android.material.R.attr.colorPrimary))
        }, LinearLayout.LayoutParams(px(24), px(24)).apply { marginEnd = px(12) })
        addView(TextView(this@MenuEditorActivity).apply {
            text = label
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyLarge)
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        actions.forEach { addView(it, LinearLayout.LayoutParams(px(40), px(44))) }
    }

    private fun heading(text: String, sub: String? = null) {
        list.addView(TextView(this).apply {
            this.text = text
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_TitleMedium)
            setTextColor(color(com.google.android.material.R.attr.colorPrimary))
            setPadding(0, px(18), 0, px(2))
        })
        sub?.let {
            list.addView(TextView(this).apply {
                this.text = it
                setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
                setPadding(0, 0, 0, px(4))
            })
        }
    }

    private fun render() {
        list.removeAllViews()
        list.addView(TextView(this).apply {
            text = "Order the icons with the arrows, move or copy them between the menus and dropdowns with ⇅, and take them off with ✕. A function can have its own icon and also be in dropdowns. Settings can't be taken off its last place, so this screen stays reachable. Changes show when you go back."
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setPadding(0, px(8), 0, 0)
        })
        section("Top menu", "Next to the project button, left to right.", top)
        section("Bottom menu", "Next to the tabs, left to right.", bottom)
        val hidden = Action.entries.filter { it !in placed() }
        heading("Not shown", if (hidden.isEmpty()) "Every function is in a menu." else "Tap + to put one in a menu.")
        hidden.forEach { a ->
            list.addView(row(a.icon, a.label, 0, iconButton(R.drawable.ic_add, "Add ${a.label}") { v -> addMenu(v, a) }))
        }
    }

    private fun section(title: String, sub: String, menu: MutableList<Any>) {
        heading(title, sub)
        if (menu.isEmpty()) list.addView(TextView(this).apply {
            text = "No icons."
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodySmall)
        })
        menu.toList().forEachIndexed { i, e ->
            val up = iconButton(R.drawable.ic_arrow_up, "Move up", i > 0) { swap(menu, i, i - 1) }
            val down = iconButton(R.drawable.ic_arrow_down, "Move down", i < menu.size - 1) { swap(menu, i, i + 1) }
            when (e) {
                is Action -> list.addView(row(e.icon, e.label, 0, up, down,
                    iconButton(R.drawable.ic_swap, "Move ${e.label}") { v -> showChoices(v, destinations(e) { menu.remove(e) }) },
                    iconButton(R.drawable.ic_close, "Take ${e.label} off", e != Action.SETTINGS || occurrences(e) > 1) { menu.remove(e); changed() }))
                is Group -> {
                    list.addView(row(MenuConfig.groupIcon(e.icon), "${e.name}  ▾", 0, up, down,
                        iconButton(R.drawable.ic_edit, "Edit dropdown ${e.name}") { editGroup(e, menu) },
                        iconButton(R.drawable.ic_close, "Delete dropdown ${e.name}") { deleteGroup(e, menu) }))
                    e.items.toList().forEachIndexed { j, a ->
                        list.addView(row(a.icon, a.label, 28,
                            iconButton(R.drawable.ic_arrow_up, "Move up", j > 0) { e.items.add(j - 1, e.items.removeAt(j)); changed() },
                            iconButton(R.drawable.ic_arrow_down, "Move down", j < e.items.size - 1) { e.items.add(j + 1, e.items.removeAt(j)); changed() },
                            iconButton(R.drawable.ic_swap, "Move ${a.label}") { v -> showChoices(v, destinations(a, e) { e.items.remove(a) }) },
                            iconButton(R.drawable.ic_close, "Take ${a.label} out of the dropdown", a != Action.SETTINGS || occurrences(a) > 1) { e.items.remove(a); changed() }))
                    }
                }
            }
        }
        list.addView(LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(MaterialButton(this@MenuEditorActivity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "Add icon"
                setOnClickListener { v -> addIconTo(v, menu) }
            })
            addView(MaterialButton(this@MenuEditorActivity, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
                text = "New dropdown"
                setOnClickListener { editGroup(null, menu) }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginStart = px(8) })
        })
    }

    private fun swap(menu: MutableList<Any>, i: Int, j: Int) {
        if (j !in menu.indices) return
        menu.add(j, menu.removeAt(i))
        changed()
    }

    /**
     * Where a function can go: either menu as its own icon (if it hasn't one yet) or any dropdown
     * that doesn't hold it. [takeOut] removes it from where it is now (a move); null adds a copy.
     * A function can be both an icon of its own and in dropdowns.
     */
    private fun destinations(a: Action, from: Group? = null, takeOut: (() -> Unit)? = null): List<Pair<String, () -> Unit>> {
        val out = mutableListOf<Pair<String, () -> Unit>>()
        val single = a in singles()
        val isSingleHere = takeOut != null && from == null
        if (!single || isSingleHere) {
            if (!(isSingleHere && a in top)) out += "Top menu (own icon)" to { takeOut?.invoke(); top.add(a) }
            if (!(isSingleHere && a in bottom)) out += "Bottom menu (own icon)" to { takeOut?.invoke(); bottom.add(a) }
        }
        groups().forEach { (where, g) ->
            if (a !in g.items) {
                out += "Into dropdown “${g.name}” ($where)" to { takeOut?.invoke(); g.items.add(a) }
                if (takeOut != null) out += "Copy into “${g.name}” ($where), keep here" to { g.items.add(a) }
            }
        }
        if (from != null && single) out += "Out of the dropdown (it has its own icon already)" to { takeOut?.invoke() }
        return out
    }

    private fun showChoices(anchor: View, choices: List<Pair<String, () -> Unit>>) {
        val popup = PopupMenu(this, anchor)
        choices.forEachIndexed { i, (label, _) -> popup.menu.add(0, i, i, label) }
        popup.setOnMenuItemClickListener { choices[it.itemId].second(); changed(); true }
        popup.show()
    }

    private fun addMenu(anchor: View, a: Action) = showChoices(anchor, destinations(a))

    private fun addIconTo(anchor: View, menu: MutableList<Any>) {
        val hidden = Action.entries.filter { it !in singles() }
        if (hidden.isEmpty()) {
            android.widget.Toast.makeText(this, "Every function already has its own icon. Move one with ⇅.", android.widget.Toast.LENGTH_LONG).show()
            return
        }
        val popup = PopupMenu(this, anchor)
        hidden.forEachIndexed { i, a -> popup.menu.add(0, i, i, a.label) }
        popup.setOnMenuItemClickListener { menu.add(hidden[it.itemId]); changed(); true }
        popup.show()
    }

    private fun deleteGroup(g: Group, menu: MutableList<Any>) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete the dropdown “${g.name}”?")
            .setMessage("Its functions that have no icon of their own go back to the menu as their own icons.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                val i = menu.indexOf(g)
                menu.remove(g)
                val own = singles()
                menu.addAll(i.coerceAtLeast(0), g.items.filter { it !in own })
                changed()
            }
            .show()
    }

    /** New dropdown (g == null) or edit one: its name, icon, and which functions it holds. */
    private fun editGroup(g: Group?, menu: MutableList<Any>) {
        val box = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(20), px(8), px(20), 0) }
        val name = EditText(this).apply { hint = "Name"; setSingleLine(); setText(g?.name ?: "") }
        box.addView(name)
        box.addView(TextView(this).apply {
            text = "Icon"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
            setPadding(0, px(12), 0, px(4))
        })
        var icon = g?.icon ?: "more"
        val icons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        MenuConfig.GROUP_ICONS.forEach { (key, res) ->
            icons.addView(ImageButton(this).apply {
                setImageResource(res)
                contentDescription = key
                isSelected = key == icon
                setOnClickListener {
                    icon = key
                    for (k in 0 until icons.childCount) icons.getChildAt(k).isSelected = icons.getChildAt(k) === this
                    refreshIcons(icons)
                }
            }, LinearLayout.LayoutParams(px(44), px(44)))
        }
        refreshIcons(icons)
        box.addView(icons)
        box.addView(TextView(this).apply {
            text = "Functions in it (they also stay where they are now)"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_LabelLarge)
            setPadding(0, px(12), 0, 0)
        })
        val inGroup = g?.items?.toSet().orEmpty()
        val checks = Action.entries.map { a ->
            android.widget.CheckBox(this).apply {
                text = a.label + where(a, g)
                isChecked = a in inGroup
            }.also { box.addView(it) }
        }
        MaterialAlertDialogBuilder(this)
            .setTitle(if (g == null) "New dropdown" else "Edit dropdown")
            .setView(ScrollView(this).apply { addView(box) })
            .setNegativeButton("Cancel", null)
            .setPositiveButton(if (g == null) "Create" else "Save") { _, _ ->
                val chosen = Action.entries.filterIndexed { i, _ -> checks[i].isChecked }
                if (chosen.isEmpty()) {
                    android.widget.Toast.makeText(this, "Tick at least one function", android.widget.Toast.LENGTH_SHORT).show()
                    return@setPositiveButton
                }
                val target = g ?: Group("", icon, mutableListOf()).also { menu.add(it) }
                // Functions are copied in: they keep their own icons and other dropdowns.
                target.items.removeAll { it !in chosen }
                chosen.forEach { if (it !in target.items) target.items.add(it) }
                target.name = name.text.toString().trim().ifEmpty { "Menu" }
                target.icon = icon
                changed()
            }
            .show()
    }

    private fun refreshIcons(p: ViewGroup) {
        for (k in 0 until p.childCount) {
            val v = p.getChildAt(k) as ImageButton
            v.imageTintList = android.content.res.ColorStateList.valueOf(color(
                if (v.isSelected) com.google.android.material.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurfaceVariant))
            v.background = if (v.isSelected) androidx.core.content.ContextCompat.getDrawable(this, R.drawable.bg_icon_chip) else null
        }
    }

    /** Where a function is now, for the dropdown editor's list. */
    private fun where(a: Action, editing: Group?): String {
        if (editing != null && a in editing.items) return ""
        return when {
            a in top -> "  (top menu)"
            a in bottom -> "  (bottom menu)"
            else -> groups().firstOrNull { a in it.second.items }?.let { "  (in “${it.second.name}”)" } ?: "  (not shown)"
        }
    }
}
