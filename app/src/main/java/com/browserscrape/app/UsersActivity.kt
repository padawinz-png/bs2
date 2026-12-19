package com.browserscrape.app

import android.content.Intent
import android.os.Bundle
import android.text.Editable
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.button.MaterialButton
import com.google.android.material.color.MaterialColors
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.tabs.TabLayout

/**
 * The users window (people icon): every username of every project, connected usernames once under
 * their shared name, with their projects, settings, linked pages and Delete. A second tab lists every
 * linked page, including pages of deleted users, so they can be opened or deleted by hand.
 */
class UsersActivity : AppCompatActivity() {

    private lateinit var list: LinearLayout
    private lateinit var tabs: TabLayout
    private lateinit var search: EditText
    private val dp get() = resources.displayMetrics.density
    private fun px(v: Int) = (v * dp).toInt()
    /** The page open on the main screen, offered as "Link the open page". */
    private val currentUrl: String? get() = intent.getStringExtra(EXTRA_CURRENT_URL)?.takeIf { it.isNotBlank() }
    private val expanded = HashSet<String>()

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        val root = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; id = R.id.root }
        val toolbar = MaterialToolbar(this).apply {
            title = "Users"
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            setNavigationOnClickListener { finish() }
        }
        root.addView(toolbar)
        tabs = TabLayout(this)
        tabs.addTab(tabs.newTab().setText("Users"))
        tabs.addTab(tabs.newTab().setText("Linked pages"))
        root.addView(tabs)
        search = EditText(this).apply {
            hint = "Search"
            setSingleLine()
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) {}
                override fun afterTextChanged(s: Editable?) = show()
            })
        }
        root.addView(search, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            marginStart = px(16); marginEnd = px(16)
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(16), px(4), px(16), px(24)) }
        root.addView(ScrollView(this).apply { addView(list) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f))
        setContentView(root)
        root.padForSystemBars()
        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = show()
            override fun onTabUnselected(tab: TabLayout.Tab) {}
            override fun onTabReselected(tab: TabLayout.Tab) {}
        })
        if (intent.getStringExtra(EXTRA_TAB) == TAB_LINKS) tabs.getTabAt(1)?.select()
    }

    override fun onResume() {
        super.onResume()
        show()
    }

    private fun show() {
        list.removeAllViews()
        if (tabs.selectedTabPosition == 1) showLinks() else showUsers()
    }

    private val query get() = search.text.toString().trim().lowercase()

    // ---- small view helpers ----

    private fun text(s: String, appearance: Int, top: Int = 0) = TextView(this).apply {
        text = s
        setTextAppearance(appearance)
        setPadding(0, px(top), 0, 0)
    }

    private fun button(label: String, onClick: () -> Unit) = MaterialButton(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
        text = label
        setOnClickListener { onClick() }
    }

    private fun buttons(vararg b: View?) = com.google.android.material.chip.ChipGroup(this).apply { b.filterNotNull().forEach { addView(it) } }

    private fun linkRow(label: String, url: String, onDelete: () -> Unit, open: () -> Unit) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
        val t = TextView(this@UsersActivity).apply {
            text = "↗  $label\n$url"
            setTextAppearance(com.google.android.material.R.style.TextAppearance_Material3_BodyMedium)
            setTextColor(MaterialColors.getColor(list, com.google.android.material.R.attr.colorPrimary))
            maxLines = 3
            ellipsize = android.text.TextUtils.TruncateAt.END
            setPadding(0, px(6), 0, px(6))
            setOnClickListener { open() }
        }
        addView(t, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        addView(android.widget.ImageButton(this@UsersActivity).apply {
            setImageResource(R.drawable.ic_delete)
            imageTintList = android.content.res.ColorStateList.valueOf(MaterialColors.getColor(list, com.google.android.material.R.attr.colorOnSurfaceVariant))
            background = null
            contentDescription = "Delete this linked page"
            setOnClickListener { onDelete() }
        }, LinearLayout.LayoutParams(px(44), px(44)))
    }

    /** Back to the main screen, switched to [projectId] (if it still exists), opening [url]. */
    private fun openPage(projectId: String, url: String) {
        if (ProjectStore.get(this, projectId) != null) ProjectStore.setActive(this, projectId)
        PendingPage.url = url
        finish()
    }

    private fun confirmDeleteLink(l: LinkedPages.Link) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete this linked page?")
            .setMessage("${l.name}\n${l.url}")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ -> LinkedPages.set(this, l.projectId, l.name, null); show() }
            .show()
    }

    // ---- Users tab ----

    private data class Member(val project: Project, val user: DownloadCounter.User)

    private fun showUsers() {
        val projects = ProjectStore.all(this)
        val groups = LinkedHashMap<String, MutableList<Member>>()
        val titles = HashMap<String, String>()
        projects.forEach { p ->
            DownloadCounter.users(this, p.id, p.defaultFolderName).forEach { u ->
                val home = UserLinks.home(this, p.id, u.name)
                val key = if (home != null) "home|${home.projectId}|${home.name.lowercase()}" else "user|${p.id}|${u.name.lowercase()}"
                groups.getOrPut(key) { mutableListOf() } += Member(p, u)
                titles[key] = home?.name ?: u.name
            }
        }
        val q = query
        val shown = groups.entries.filter { (k, m) -> q.isEmpty() || titles[k].orEmpty().lowercase().contains(q) || m.any { it.user.name.lowercase().contains(q) } }
            .sortedBy { titles[it.key].orEmpty().lowercase() }
        list.addView(text("${groups.size} user${if (groups.size == 1) "" else "s"}" + if (q.isNotEmpty()) " · ${shown.size} found" else "",
            com.google.android.material.R.style.TextAppearance_Material3_LabelLarge, top = 4))
        if (groups.isEmpty()) list.addView(text("No usernames yet. They show up once you download images or videos tagged with one, or save one with Add username in the pick tool.",
            com.google.android.material.R.style.TextAppearance_Material3_BodyMedium, top = 8))
        val fmt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
        shown.forEach { (key, members) -> addUserCard(key, titles[key].orEmpty(), members, fmt) }
    }

    private fun addUserCard(key: String, title: String, members: List<Member>, fmt: java.text.DateFormat) {
        val links = members.mapNotNull { m -> m.user.page?.let { m to it } }
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, px(10), 0, px(6))
        }
        val texts = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        texts.addView(text(title + if (links.isNotEmpty()) "  🔗 ${links.size}" else "", com.google.android.material.R.style.TextAppearance_Material3_TitleMedium))
        texts.addView(text(members.map { it.project.name }.distinct().joinToString(", "), com.google.android.material.R.style.TextAppearance_Material3_BodySmall))
        header.addView(texts, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val arrow = ImageView(this).apply {
            imageTintList = android.content.res.ColorStateList.valueOf(MaterialColors.getColor(list, com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
        header.addView(arrow, LinearLayout.LayoutParams(px(40), px(40)))
        val body = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL; setPadding(px(12), 0, 0, px(8)) }
        fun setOpen(open: Boolean) {
            body.visibility = if (open) View.VISIBLE else View.GONE
            arrow.setImageResource(if (open) R.drawable.ic_expand_less else R.drawable.ic_expand_more)
            if (open) expanded += key else expanded -= key
        }
        setOpen(key in expanded)
        header.setOnClickListener { setOpen(body.visibility != View.VISIBLE) }

        members.forEach { m ->
            body.addView(text("${m.project.name}: ${m.user.name}", com.google.android.material.R.style.TextAppearance_Material3_LabelLarge, top = 6))
            m.user.lastAt.takeIf { it > 0 }?.let {
                body.addView(text("${if (m.user.hasFiles) "Last download" else "Added"} ${fmt.format(java.util.Date(it))}",
                    com.google.android.material.R.style.TextAppearance_Material3_BodySmall))
            }
            m.user.page?.let { url ->
                body.addView(linkRow("Linked page", url, onDelete = { confirmDeleteLink(LinkedPages.Link(m.project.id, m.user.name, url)) }) { openPage(m.project.id, url) })
            }
            body.addView(buttons(
                button("Settings") {
                    startActivity(Intent(this, ProjectActivity::class.java)
                        .putExtra(ProjectActivity.EXTRA_ID, m.project.id)
                        .putExtra(ProjectActivity.EXTRA_TAB, ProjectActivity.TAB_USERS))
                },
                currentUrl?.let { url ->
                    button(if (m.user.page == null) "Link the open page" else "Link the open page instead") {
                        DownloadCounter.setPage(this, m.project.id, m.user.name, url)
                        Toast.makeText(this, "Linked to ${m.user.name}", Toast.LENGTH_SHORT).show()
                        show()
                    }
                },
            ))
        }
        val home = UserLinks.home(this, members[0].project.id, members[0].user.name)
        if (home != null) body.addView(text("Connected: files are saved as ${home.name}", com.google.android.material.R.style.TextAppearance_Material3_BodySmall, top = 6))
        body.addView(buttons(button(if (members.size > 1) "Delete all ${members.size}" else "Delete user") {
            MaterialAlertDialogBuilder(this)
                .setTitle("Delete $title?")
                .setMessage("Removes " + (if (members.size > 1) "these ${members.size} usernames from their projects' lists" else "this username from ${members[0].project.name}'s list") +
                    " and any connections. Downloaded files and linked pages are kept (delete linked pages under the Linked pages tab).")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ ->
                    members.forEach { DownloadCounter.deleteUser(this, it.project.id, it.user.name) }
                    show()
                }
                .show()
        }))
        list.addView(header)
        list.addView(body)
        list.addView(View(this).apply { setBackgroundColor(0x22888888) }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, px(1)))
    }

    // ---- Linked pages tab ----

    private fun showLinks() {
        val projects = ProjectStore.all(this).associateBy { it.id }
        val q = query
        val all = LinkedPages.all(this)
        val links = all.filter { q.isEmpty() || it.name.lowercase().contains(q) || it.url.lowercase().contains(q) }
        list.addView(text("${all.size} linked page${if (all.size == 1) "" else "s"}" + if (q.isNotEmpty()) " · ${links.size} found" else "",
            com.google.android.material.R.style.TextAppearance_Material3_LabelLarge, top = 4))
        list.addView(text("Pages stay linked when their user is deleted. Delete them here with the bin icon.",
            com.google.android.material.R.style.TextAppearance_Material3_BodySmall, top = 2))
        if (all.isEmpty()) list.addView(text("No linked pages. Link one with the link icon while the page is open.",
            com.google.android.material.R.style.TextAppearance_Material3_BodyMedium, top = 8))
        fun userExists(l: LinkedPages.Link): Boolean {
            val p = projects[l.projectId] ?: return false
            return DownloadCounter.users(this, p.id, p.defaultFolderName).any { it.name.equals(l.name, ignoreCase = true) }
        }
        val orphans = all.filterNot(::userExists)
        if (orphans.isNotEmpty()) list.addView(buttons(button("Delete ${orphans.size} page${if (orphans.size == 1) "" else "s"} of deleted users") {
            MaterialAlertDialogBuilder(this)
                .setMessage("Delete the ${orphans.size} linked page${if (orphans.size == 1) "" else "s"} whose user was deleted?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ -> orphans.forEach { LinkedPages.set(this, it.projectId, it.name, null) }; show() }
                .show()
        }))
        links.groupBy { it.projectId }.entries.sortedBy { projects[it.key]?.name?.lowercase() ?: "~" }.forEach { (pid, ls) ->
            list.addView(text(projects[pid]?.name ?: "Deleted project", com.google.android.material.R.style.TextAppearance_Material3_TitleMedium, top = 14))
            ls.forEach { l ->
                val label = UserLinks.displayName(this, l.projectId, l.name) + if (userExists(l)) "" else "  (user deleted)"
                list.addView(linkRow(label, l.url, onDelete = { confirmDeleteLink(l) }) { openPage(l.projectId, l.url) })
            }
        }
    }

    companion object {
        const val EXTRA_TAB = "tab"
        const val EXTRA_CURRENT_URL = "current_url"
        const val TAB_LINKS = "links"
    }
}
