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
    private lateinit var minRes: TextInputEditText
    private lateinit var filterInput: TextInputEditText
    private lateinit var filterChips: com.google.android.material.chip.ChipGroup
    private lateinit var minResLayout: TextInputLayout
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
        minRes = findViewById(R.id.min_res)
        filterInput = findViewById(R.id.filter_input)
        filterChips = findViewById(R.id.filter_chips)
        minResLayout = findViewById(R.id.min_res_layout)
        blockedCount = findViewById(R.id.blocked_count)
        blockedAreasCount = findViewById(R.id.blocked_areas_count)
        folder = findViewById(R.id.folder)

        name.setText(project.name)
        baseUrl.setText(project.baseUrl)
        if (project.minBytes > 0) minKb.setText((project.minBytes / 1024).toString())
        minRes.setText(project.minResolutionText)
        showFilters()
        showVideoFilters()
        setUpTabs()
        findViewById<android.widget.TextView>(R.id.download_counts).text = DownloadCounter.summary(this, project.id)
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
            list.addView(line("No downloads with a username yet. Usernames show up here once images or videos tagged with them are downloaded.",
                com.google.android.material.R.style.TextAppearance_Material3_BodyMedium))
            return
        }
        list.addView(line("${users.size} user${if (users.size == 1) "" else "s"} with downloads",
            com.google.android.material.R.style.TextAppearance_Material3_LabelLarge))
        val fmt = java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
        users.forEach { u ->
            list.addView(line(u.name, com.google.android.material.R.style.TextAppearance_Material3_TitleMedium, top = 12))
            val detail = if (u.images < 0) "Downloaded before counts were kept"
                else listOfNotNull(
                    "${u.images} image${if (u.images == 1) "" else "s"}",
                    "${u.videos} video${if (u.videos == 1) "" else "s"}",
                    u.lastAt.takeIf { it > 0 }?.let { "last ${fmt.format(java.util.Date(it))}" },
                ).joinToString(" · ")
            list.addView(line(detail, com.google.android.material.R.style.TextAppearance_Material3_BodySmall))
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
        folder.text = project.folderDescription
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
        val pixels = Project.parsePixels(minRes.text.toString())
        minResLayout.error = if (pixels == null) "Use a form like 800x600 or a number of pixels" else null
        val url = baseUrl.text.toString().trim().let { if (it.isEmpty() || it.startsWith("http")) it else CurrentPage.normalize(it) ?: it }
        project = project.copy(
            name = name.text.toString().trim().ifEmpty { project.name },
            baseUrl = url,
            minBytes = (minKb.text.toString().trim().toLongOrNull() ?: 0) * 1024,
            minPixels = pixels ?: project.minPixels,
            minResolutionText = if (pixels != null) minRes.text.toString().trim() else project.minResolutionText,
        )
        ProjectStore.save(this, project)
    }

    companion object {
        const val EXTRA_ID = "project_id"
    }
}
