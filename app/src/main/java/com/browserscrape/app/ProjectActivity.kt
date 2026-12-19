package com.browserscrape.app

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.TextView
import android.widget.Toast
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.documentfile.provider.DocumentFile
import com.google.android.material.appbar.MaterialToolbar
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.textfield.TextInputEditText
import com.google.android.material.textfield.TextInputLayout

/** Edits one project: name, base URL, image filters, blocked images and download folder. Saves on leaving. */
class ProjectActivity : AppCompatActivity() {

    private lateinit var project: Project
    private lateinit var name: TextInputEditText
    private lateinit var baseUrl: TextInputEditText
    private lateinit var minKb: TextInputEditText
    private lateinit var minWidth: TextInputEditText
    private lateinit var minHeight: TextInputEditText
    private lateinit var filterInput: TextInputEditText
    private lateinit var filterChips: com.google.android.material.chip.ChipGroup
    private lateinit var blockedCount: TextView
    private lateinit var blockedAreasCount: TextView
    private lateinit var folder: TextView
    private var deleted = false

    private val pickFolder = registerForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri == null) return@registerForActivityResult
        contentResolver.takePersistableUriPermission(
            uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )
        val label = DocumentFile.fromTreeUri(this, uri)?.name ?: uri.lastPathSegment ?: "Chosen folder"
        val pretty = uri.lastPathSegment?.substringAfter(':')?.takeIf { it.isNotBlank() } ?: label
        project = project.copy(downloadFolderUri = uri.toString(), downloadFolderLabel = pretty)
        showFolder()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_project)
        findViewById<View>(R.id.root).padForSystemBars()

        val id = intent.getStringExtra(EXTRA_ID)
        project = id?.let { ProjectStore.get(this, it) } ?: run { finish(); return }

        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            setNavigationOnClickListener { finish() }
        }
        name = findViewById(R.id.name)
        baseUrl = findViewById(R.id.base_url)
        minKb = findViewById(R.id.min_kb)
        minWidth = findViewById(R.id.min_width)
        minHeight = findViewById(R.id.min_height)
        filterInput = findViewById(R.id.filter_input)
        filterChips = findViewById(R.id.filter_chips)
        blockedCount = findViewById(R.id.blocked_count)
        blockedAreasCount = findViewById(R.id.blocked_areas_count)
        folder = findViewById(R.id.folder)

        name.setText(project.name)
        baseUrl.setText(project.baseUrl)
        if (project.minBytes > 0) minKb.setText((project.minBytes / 1024).toString())
        if (project.minWidth > 0) minWidth.setText(project.minWidth.toString())
        if (project.minHeight > 0) minHeight.setText(project.minHeight.toString())
        showFilters()
        showVideoFilters()
        setUpTabs()
        findViewById<android.widget.TextView>(R.id.download_counts).text = DownloadCounter.summary(this, project.id)
        findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.desktop_site).apply {
            isChecked = project.useDesktopSite
            setOnCheckedChangeListener { _, on -> project = project.copy(desktopSite = on) }
        }
        findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.load_both).apply {
            isChecked = project.loadImagesAndVideos
            setOnCheckedChangeListener { _, on -> project = project.copy(loadImagesAndVideos = on) }
        }
        findViewById<Button>(R.id.btn_add_video_filter).setOnClickListener { addVideoFilter() }
        findViewById<android.widget.EditText>(R.id.video_filter_input).setOnEditorActionListener { _, id, _ ->
            if (id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { addVideoFilter(); true } else false
        }
        showFolderClasses()
        findViewById<Button>(R.id.btn_add_filter).setOnClickListener { addFilter() }
        filterInput.setOnEditorActionListener { _, id, _ ->
            if (id == android.view.inputmethod.EditorInfo.IME_ACTION_DONE) { addFilter(); true } else false
        }
        showBlocked()
        showFolder()

        findViewById<Button>(R.id.btn_manage_blocked).setOnClickListener { manageBlocked() }
        findViewById<Button>(R.id.btn_manage_areas).setOnClickListener { manageAreas() }
        findViewById<Button>(R.id.btn_choose_folder).setOnClickListener { pickFolder.launch(null) }
        findViewById<Button>(R.id.btn_default_folder).setOnClickListener {
            project = project.copy(downloadFolderUri = null, downloadFolderLabel = null)
            showFolder()
        }
        findViewById<Button>(R.id.btn_delete).setOnClickListener {
            MaterialAlertDialogBuilder(this)
                .setMessage("Delete the project “${project.name}”? Its filters and blocked images are removed. Downloaded files stay.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Delete") { _, _ ->
                    deleted = true
                    ProjectStore.delete(this, project.id)
                    finish()
                }
                .show()
        }
    }

    /** Adds what's typed (commas split it into several entries) and clears the field. */
    private fun addFilter() {
        val words = Project.parseWords(filterInput.text.toString())
        if (words.isEmpty()) return
        project = project.copy(filterWords = (project.filterWords + words).distinct())
        filterInput.setText("")
        showFilters()
    }

    /** Two tabs: Settings (the project's settings) and Users (usernames with downloads). */
    private fun setUpTabs() {
        val tabs = findViewById<com.google.android.material.tabs.TabLayout>(R.id.project_tabs)
        tabs.addTab(tabs.newTab().setText("Settings"))
        tabs.addTab(tabs.newTab().setText("Users"))
        tabs.addOnTabSelectedListener(object : com.google.android.material.tabs.TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: com.google.android.material.tabs.TabLayout.Tab) {
                val users = tab.position == 1
                findViewById<View>(R.id.settings_page).visibility = if (users) View.GONE else View.VISIBLE
                findViewById<View>(R.id.users_page).visibility = if (users) View.VISIBLE else View.GONE
                if (users) showUsers()
            }
            override fun onTabUnselected(tab: com.google.android.material.tabs.TabLayout.Tab) {}
            override fun onTabReselected(tab: com.google.android.material.tabs.TabLayout.Tab) {}
        })
        if (intent.getStringExtra(EXTRA_TAB) == TAB_USERS) tabs.getTabAt(1)?.select()
    }

    override fun onResume() {
        super.onResume()
        if (findViewById<View>(R.id.users_page).visibility == View.VISIBLE) showUsers()
    }

    private fun showUsers() {
        val list = findViewById<android.widget.LinearLayout>(R.id.users_list)
        list.removeAllViews()
        val users = DownloadCounter.users(this, project.id, project.defaultFolderName)
        val dp = resources.displayMetrics.density
        fun line(text: String, appearance: Int, top: Int = 0) = android.widget.TextView(this).apply {
            this.text = text
            setTextAppearance(appearance)
            setPadding(0, (top * dp).toInt(), 0, 0)
        }
        if (users.isEmpty()) {
            list.addView(line("No usernames yet. Usernames show up here once images or videos tagged with them are downloaded, or when you save one with “Add username” in the pick tool.",
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium))
            return
        }
        list.addView(line("${users.size} user${if (users.size == 1) "" else "s"}",
            com.google.android.material.R.style.TextAppearance_Material3_LabelLarge))
        val fmt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
        val projects = ProjectStore.all(this).associateBy { it.id }
        users.forEach { u ->
            list.addView(line(UserLinks.displayName(this, project.id, u.name), com.google.android.material.R.style.TextAppearance_Material3_TitleMedium, top = 12))
            // Download counts are kept for numbering files but not shown here; only when it was last used.
            u.lastAt.takeIf { it > 0 }?.let {
                list.addView(line("${if (u.hasFiles) "Last download" else "Added"} ${fmt.format(java.util.Date(it))}",
                    com.google.android.material.R.style.TextAppearance_Material3_BodySmall))
            }
            val home = UserLinks.home(this, project.id, u.name)
            if (home != null) {
                // The other projects' own usernames stay hidden: only where they are.
                val others = UserLinks.connected(this, project.id, u.name).map { (pid, _) -> projects[pid]?.name ?: "deleted project" }.distinct()
                list.addView(line("Connected with ${others.joinToString(", ")}",
                    com.google.android.material.R.style.TextAppearance_Material3_BodySmall))
            }
            u.page?.let { list.addView(line("Linked page: $it", com.google.android.material.R.style.TextAppearance_Material3_BodySmall)) }
            val row = com.google.android.material.chip.ChipGroup(this)
            fun button(text: String, onClick: () -> Unit) = com.google.android.material.button.MaterialButton(
                this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle
            ).apply {
                this.text = text
                setOnClickListener { onClick() }
                layoutParams = android.view.ViewGroup.MarginLayoutParams(
                    android.view.ViewGroup.LayoutParams.WRAP_CONTENT, android.view.ViewGroup.LayoutParams.WRAP_CONTENT
                )
            }
            u.page?.let { url ->
                row.addView(button("Open") {
                    save()
                    ProjectStore.setActive(this, project.id)
                    PendingPage.url = url
                    finish()
                })
                row.addView(button("Unlink page") {
                    DownloadCounter.setPage(this, project.id, u.name, null)
                    showUsers()
                })
            }
            row.addView(button("Rename") { renameUser(u) })
            row.addView(button("Connect") { connectUser(u) })
            if (home != null) row.addView(button("Folder name") { chooseFolderName(u) })
            if (home != null) row.addView(button("Disconnect") {
                UserLinks.unlink(this, project.id, u.name)
                showUsers()
            })
            row.addView(button("Delete") { deleteUser(u) })
            list.addView(row)
        }
    }

    /**
     * Renames a username. Its counts, linked page and connections follow; if its files are saved
     * under its own name, the main screen then moves them to Users/<new name> and renames them.
     */
    private fun renameUser(u: DownloadCounter.User) {
        // A connected user's shown name is its group's name, which belongs to one of the usernames (the home).
        val home = UserLinks.home(this, project.id, u.name)
        val targetProject = home?.let { ProjectStore.get(this, it.projectId) } ?: project
        val target = home?.let { h -> DownloadCounter.users(this, h.projectId, targetProject.defaultFolderName).firstOrNull { it.name.equals(h.name, ignoreCase = true) } }
            ?: if (home != null) DownloadCounter.User(home.name, 0, 0, 0) else u
        val input = android.widget.EditText(this).apply { setSingleLine(); setText(target.name); selectAll() }
        val pad = (20 * resources.displayMetrics.density).toInt()
        val box = android.widget.FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        MaterialAlertDialogBuilder(this)
            .setTitle("Rename ${target.name}")
            .setMessage((if (home != null) "This is the shared name of its connected users. " else "") +
                "Files saved under this name are moved to ${targetProject.rootDescription}/${Project.USERS_FOLDER}/<new name> and renamed to match.")
            .setView(box)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Rename") { _, _ ->
                val new = Project.safeFolder(input.text.toString().replace(Regex("\\s+"), " ").trim().take(100)).trim()
                if (new.isBlank() || new == target.name) return@setPositiveButton
                DownloadCounter.renameUser(this, targetProject.id, target.name, new)
                UserLinks.rename(this, targetProject.id, target.name, new)
                if (target.hasFiles || target.images < 0) {
                    save()
                    FolderRenamer.pending = FolderRenamer.Job(listOf(FolderRenamer.Source(targetProject.id, target.name)), UserLinks.Home(targetProject.id, new))
                    Toast.makeText(this, "Renamed to $new. Moving its files…", Toast.LENGTH_SHORT).show()
                    finish()
                } else showUsers()
            }
            .show()
    }

    private fun deleteUser(u: DownloadCounter.User) {
        MaterialAlertDialogBuilder(this)
            .setTitle("Delete ${UserLinks.displayName(this, project.id, u.name)}?")
            .setMessage("Removes this username from this project's list and any connections. Files already downloaded and its linked page are kept (delete linked pages in the users window, Linked pages tab).")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Delete") { _, _ ->
                DownloadCounter.deleteUser(this, project.id, u.name)
                showUsers()
            }
            .show()
    }

    /** Pick a username from any project to connect with [u], so both save to one folder. */
    private fun connectUser(u: DownloadCounter.User) {
        data class Choice(val project: Project, val user: DownloadCounter.User)
        val choices = ProjectStore.all(this).flatMap { p ->
            DownloadCounter.users(this, p.id, p.defaultFolderName).map { Choice(p, it) }
        }.filterNot { it.project.id == project.id && it.user.name.equals(u.name, ignoreCase = true) }
        if (choices.isEmpty()) {
            Toast.makeText(this, "There are no other usernames to connect with yet", Toast.LENGTH_LONG).show()
            return
        }
        val group = UserLinks.group(this, project.id, u.name).map { (pid, n) -> pid + "|" + n.lowercase() }.toSet()
        fun inGroup(c: Choice) = (c.project.id + "|" + c.user.name.lowercase()) in group
        // Users already connected together are one row: "shared name — project1, project2".
        val rows = choices.groupBy { c ->
            UserLinks.home(this, c.project.id, c.user.name)?.let { "home|${it.projectId}|${it.name.lowercase()}" }
                ?: "user|${c.project.id}|${c.user.name.lowercase()}"
        }.values.toList()
        // This user's own group first, marked; picking any other row adds that whole group to this one.
        val sorted = rows.sortedWith(compareByDescending<List<Choice>> { r -> r.any(::inGroup) }
            .thenBy { r -> UserLinks.displayName(this, r[0].project.id, r[0].user.name).lowercase() })
        val labels = sorted.map { r ->
            val mine = r.any(::inGroup)
            "${if (mine) "✓ " else ""}${UserLinks.displayName(this, r[0].project.id, r[0].user.name)} — " +
                r.map { it.project.name }.distinct().joinToString(", ") + if (mine) " (connected)" else ""
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle(if (group.size > 1) "Add to ${UserLinks.displayName(this, project.id, u.name)}'s connections" else "Connect ${u.name} with…")
            .setItems(labels) { _, i ->
                val r = sorted[i]
                if (r.any(::inGroup)) Toast.makeText(this, "Already connected", Toast.LENGTH_SHORT).show()
                else connectTo(u, r[0].project, r[0].user)
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /**
     * Choose which connected username is used for folders and file names. The files are then moved
     * and renamed on the main screen, with the progress bar at the top.
     */
    private fun chooseFolderName(u: DownloadCounter.User) {
        val home = UserLinks.home(this, project.id, u.name) ?: return
        val projects = ProjectStore.all(this).associateBy { it.id }
        val members = UserLinks.group(this, project.id, u.name)
        fun isHome(m: Pair<String, String>) = m.first == home.projectId && m.second.equals(home.name, ignoreCase = true)
        val labels = members.map { m ->
            "${if (isHome(m)) "✓ " else ""}${m.second} — ${projects[m.first]?.name ?: "deleted project"}${if (isHome(m)) " (current)" else ""}"
        }.toTypedArray()
        MaterialAlertDialogBuilder(this)
            .setTitle("Folder and file name for ${u.name}'s connections")
            .setItems(labels) { _, i ->
                val m = members[i]
                val newHome = UserLinks.Home(m.first, m.second)
                val target = projects[m.first]?.userFolderDescription(Project.safeFolder(m.second)) ?: "?"
                MaterialAlertDialogBuilder(this)
                    .setTitle("Use “${m.second}”?")
                    .setMessage("The folders of all ${members.size} connected usernames are moved to $target, their files renamed to ${Project.safeFolder(m.second)}1, ${Project.safeFolder(m.second)}2, … (numbers are kept where possible), and the old folders deleted once empty. New downloads go there too. Progress shows at the top of the main screen.")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Rename") { _, _ ->
                        UserLinks.setHome(this, project.id, u.name, newHome)
                        FolderRenamer.pending = FolderRenamer.Job(
                            members.map { FolderRenamer.Source(it.first, it.second) } + FolderRenamer.Source(home.projectId, home.name),
                            newHome,
                        )
                        finish()
                    }
                    .show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun connectTo(u: DownloadCounter.User, otherProject: Project, other: DownloadCounter.User) {
        val a = project.id to u.name
        val b = otherProject.id to other.name
        // Where each one saves today: its existing connection's folder, or its own.
        val homeA = UserLinks.home(this, a.first, a.second) ?: UserLinks.Home(a.first, a.second)
        val homeB = UserLinks.home(this, b.first, b.second) ?: UserLinks.Home(b.first, b.second)
        if (homeA == homeB) {
            Toast.makeText(this, "${u.name} and ${other.name} are already connected", Toast.LENGTH_LONG).show()
            return
        }
        val projects = ProjectStore.all(this).associateBy { it.id }
        fun hasFiles(h: UserLinks.Home): Boolean {
            val p = projects[h.projectId] ?: return false
            return DownloadCounter.users(this, p.id, p.defaultFolderName).any { it.name.equals(h.name, ignoreCase = true) && it.hasFiles }
        }
        fun label(h: UserLinks.Home) = "${h.name} (${projects[h.projectId]?.name ?: "deleted project"})"
        fun finish(home: UserLinks.Home) {
            UserLinks.connect(this, a, b, home)
            Toast.makeText(this, "Connected. Both now save as ${label(home)}", Toast.LENGTH_LONG).show()
            showUsers()
        }
        val filesA = hasFiles(homeA); val filesB = hasFiles(homeB)
        when {
            filesA && !filesB -> finish(homeA)
            filesB && !filesA -> finish(homeB)
            else -> {
                val options = listOf(homeA, homeB)
                MaterialAlertDialogBuilder(this)
                    .setTitle(if (filesA) "Both already have folders. Which one should both use?" else "Which name should be used for folders and files?")
                    .setItems(options.map(::label).toTypedArray()) { _, i -> finish(options[i]) }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
        }
    }

    private fun addVideoFilter() {
        val input = findViewById<android.widget.EditText>(R.id.video_filter_input)
        val words = Project.parseWords(input.text.toString())
        if (words.isEmpty()) return
        project = project.copy(videoNameFilters = (project.videoNameFilters + words).distinct())
        input.setText("")
        showVideoFilters()
    }

    private fun showVideoFilters() {
        val group = findViewById<com.google.android.material.chip.ChipGroup>(R.id.video_filter_chips)
        group.removeAllViews()
        project.videoNameFilters.forEach { word ->
            group.addView(com.google.android.material.chip.Chip(this).apply {
                text = word
                isCloseIconVisible = true
                setOnCloseIconClickListener {
                    project = project.copy(videoNameFilters = project.videoNameFilters - word)
                    showVideoFilters()
                }
            })
        }
    }

    private fun showFolderClasses() {
        val group = findViewById<com.google.android.material.chip.ChipGroup>(R.id.folder_class_chips)
        group.removeAllViews()
        // Several can be on: the app tries them in this order and uses the first one found on screen.
        project.folderNameClasses.forEach { cls ->
            group.addView(com.google.android.material.chip.Chip(this).apply {
                text = cls
                isCheckable = true
                isChecked = cls in project.activeFolderClasses
                isCloseIconVisible = true
                setOnClickListener {
                    val on = cls !in project.activeFolderClasses
                    val active = if (on) project.folderNameClasses.filter { it in project.activeFolderClasses || it == cls }
                        else project.activeFolderClasses - cls
                    project = project.copy(activeFolderClasses = active, folderNameClass = active.firstOrNull())
                    showFolderClasses()
                }
                setOnCloseIconClickListener {
                    val active = project.activeFolderClasses - cls
                    project = project.copy(folderNameClasses = project.folderNameClasses - cls, activeFolderClasses = active, folderNameClass = active.firstOrNull())
                    showFolderClasses()
                }
            })
        }
    }

    private fun showFilters() {
        filterChips.removeAllViews()
        project.filterWords.forEach { word ->
            filterChips.addView(com.google.android.material.chip.Chip(this).apply {
                text = word
                isCloseIconVisible = true
                setOnCloseIconClickListener {
                    project = project.copy(filterWords = project.filterWords - word)
                    showFilters()
                }
            })
        }
    }

    private fun showBlocked() {
        val n = project.blockedImages.size
        blockedCount.text = if (n == 0) "No blocked images" else "$n blocked image${if (n == 1) "" else "s"}"
        val a = project.blockedAreas.size
        blockedAreasCount.text = if (a == 0) "No blocked areas (block one with the pick tool)" else "$a blocked area${if (a == 1) "" else "s"}"
    }

    private fun manageAreas() {
        val areas = project.blockedAreas
        if (areas.isEmpty()) {
            Toast.makeText(this, "Pick an element on the page and tap Block area", Toast.LENGTH_SHORT).show()
            return
        }
        val checked = BooleanArray(areas.size)
        MaterialAlertDialogBuilder(this)
            .setTitle("Tick areas to unblock")
            .setMultiChoiceItems(areas.map { it.label.ifBlank { it.selector } }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setNeutralButton("Unblock all") { _, _ -> project = project.copy(blockedAreas = emptyList()); showBlocked() }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Unblock") { _, _ ->
                project = project.copy(blockedAreas = areas.filterIndexed { i, _ -> !checked[i] })
                showBlocked()
            }
            .show()
    }

    private fun showFolder() {
        folder.text = "Users: ${project.rootDescription}/${Project.USERS_FOLDER}/<username>/images|videos\n" +
            "No username: ${project.folderDescription}/images|videos"
    }

    private fun manageBlocked() {
        val items = project.blockedImages.toList()
        if (items.isEmpty()) {
            Toast.makeText(this, "Block images from the Images tab", Toast.LENGTH_SHORT).show()
            return
        }
        val checked = BooleanArray(items.size)
        MaterialAlertDialogBuilder(this)
            .setTitle("Tick images to unblock")
            .setMultiChoiceItems(items.map { it.substringAfterLast('/').take(60).ifEmpty { it } }.toTypedArray(), checked) { _, i, on -> checked[i] = on }
            .setNeutralButton("Unblock all") { _, _ -> project = project.copy(blockedImages = emptySet()); showBlocked() }
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Unblock") { _, _ ->
                project = project.copy(blockedImages = project.blockedImages - items.filterIndexed { i, _ -> checked[i] }.toSet())
                showBlocked()
            }
            .show()
    }

    override fun onPause() {
        super.onPause()
        if (!deleted) save()
    }

    private fun save() {
        val url = baseUrl.text.toString().trim().let { if (it.isEmpty() || it.startsWith("http")) it else CurrentPage.normalize(it) ?: it }
        project = project.copy(
            name = name.text.toString().trim().ifEmpty { project.name },
            baseUrl = url,
            minBytes = (minKb.text.toString().trim().toLongOrNull() ?: 0) * 1024,
            minWidth = minWidth.text.toString().trim().toIntOrNull()?.coerceAtLeast(0) ?: 0,
            minHeight = minHeight.text.toString().trim().toIntOrNull()?.coerceAtLeast(0) ?: 0,
        )
        ProjectStore.save(this, project)
    }

    companion object {
        const val EXTRA_ID = "project_id"
        const val EXTRA_TAB = "tab"
        const val TAB_USERS = "users"
    }
}
