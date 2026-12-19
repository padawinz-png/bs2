package com.browserscrape.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
import android.view.ViewGroup
import android.view.inputmethod.EditorInfo
import android.view.inputmethod.InputMethodManager
import android.webkit.WebView
import android.widget.Button
import android.widget.LinearLayout
import android.widget.PopupMenu
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.recyclerview.widget.RecyclerView
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import com.google.android.material.tabs.TabLayout
import com.google.android.material.textfield.TextInputEditText
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class MainActivity : AppCompatActivity() {

    private lateinit var urlInput: TextInputEditText
    private lateinit var selectorInput: TextInputEditText
    private lateinit var selectorLayout: View
    private lateinit var webView: WebView
    private lateinit var status: TextView
    private lateinit var resultText: TextView
    private lateinit var textScroll: View
    private lateinit var tabs: TabLayout
    private lateinit var progress: LinearProgressIndicator
    private lateinit var rescrapeButton: Button
    private lateinit var togglePageButton: Button
    private lateinit var exportButton: Button
    private lateinit var imagePanel: View
    private lateinit var h6Row: View
    private lateinit var h6: H6Collector
    private lateinit var imageList: RecyclerView

    private lateinit var scraper: WebScraper
    private lateinit var imageAdapter: ImageAdapter
    private lateinit var videoTab: VideoTab
    private val videoAdapter: VideoAdapter get() = videoTab.adapter
    private lateinit var downloader: ImageDownloader
    private val renamer by lazy { FolderRenamer(this) }
    private lateinit var project: Project
    private lateinit var projectButton: Button
    private lateinit var selectAllButton: com.google.android.material.button.MaterialButton
    private lateinit var downloadSelectedButton: Button
    private lateinit var imageSortButton: Button
    /** The default sort from Settings that was last applied, so a change there is picked up. */
    private var appliedDefaultSort: String? = null

    private var result: ScrapeResult? = null
    /** The page view is always shown (Default project included). */
    private var pageVisible = true
    private var pendingDownload: (() -> Unit)? = null
    private var shownTabs: List<ScrapeResult.Tab> = emptyList()
    private var panel = Panel.NORMAL
    private var mergeImagesOnNextResult = false
    private var collectH6AfterScrape = false
    private var pickMode = false
    private var picked: JSONObject? = null
    private var addSimilarImagesOnNextResult = false
    /** Folder name for images loaded from now on: set with the pick tool, or found on the page by the project's folder class. */
    private var currentFolderName: String? = null

    // Autoswiper: swipe the page, wait, Load, repeat.
    private val autoHandler = android.os.Handler(android.os.Looper.getMainLooper())
    /** Separate from autoHandler so stopping never cuts a swipe in half (the page would see a finger left down). */
    private val swipeHandler = android.os.Handler(android.os.Looper.getMainLooper())
    private var autoRunning = false
    private var autoNext = true
    /** The autoswiper's choices from its start prompt. */
    private var autoVertical = false
    private var autoDelayMs = 1500L
    private var autoLoadBetween = true
    private var autoLoadPending = false
    /** What the last autoswiper Load saw, and how many Loads in a row saw the same thing. */
    private var autoLastFingerprint: Int? = null
    private var autoUnchanged = 0
    /** "Load more" clicks in a row that brought nothing new (vertical autoswiper). */
    private var autoLoadMoreClicks = 0
    private val autoClicker by lazy {
        AutoClicker(this, webView, onStateChanged = { refreshMenuStates() }) { done ->
            // "Load after every click": the same as the Load button, then tell the clicker it's done.
            if (scraper.currentUrl == null) { done(); return@AutoClicker }
            autoClickLoadDone = done
            mergeImagesOnNextResult = true
            setBusy(true)
            scraper.scrapeCurrent(selector(), ::onScraped)
        }
    }
    /** The autoclicker's Load waiting for its result. */
    private var autoClickLoadDone: (() -> Unit)? = null
    private val loadMoreScript by lazy { assets.open("loadmore.js").bufferedReader().use { it.readText() } }
    private val igSelectScript by lazy { assets.open("igselect.js").bufferedReader().use { it.readText() } }
    private val pickScript by lazy { assets.open("pick.js").bufferedReader().use { it.readText() } }

    private val saveH6File = registerForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { uri ->
        if (uri == null) return@registerForActivityResult
        runCatching {
            contentResolver.openOutputStream(uri)!!.bufferedWriter().use { it.write(h6.csv()) }
        }.onSuccess {
            Toast.makeText(this, "Saved ${h6.items.size} H6 titles", Toast.LENGTH_SHORT).show()
        }.onFailure {
            status.text = "Could not save file: ${it.message}"
        }
    }

    private val storagePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val action = pendingDownload
        pendingDownload = null
        if (ok) action?.invoke() else status.text = "Storage permission is needed to save downloads on this Android version."
    }


    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)
        findViewById<View>(R.id.root).padForSystemBars()

        urlInput = findViewById(R.id.url_input)
        selectorInput = findViewById(R.id.selector_input)
        selectorLayout = findViewById(R.id.selector_layout)
        webView = findViewById(R.id.web_view)
        status = findViewById(R.id.status)
        resultText = findViewById(R.id.result_text)
        textScroll = findViewById(R.id.text_scroll)
        tabs = findViewById(R.id.tabs)
        progress = findViewById(R.id.progress)
        rescrapeButton = findViewById(R.id.btn_rescrape)
        togglePageButton = findViewById(R.id.btn_toggle_page)
        exportButton = findViewById(R.id.btn_export)
        imagePanel = findViewById(R.id.image_panel)
        h6Row = findViewById(R.id.h6_row)
        imageList = findViewById(R.id.image_list)

        // A fresh start of the app opens the Default project.
        if (savedInstanceState == null) ProjectStore.all(this).firstOrNull { it.name.equals("Default", ignoreCase = true) }
            ?.let { ProjectStore.setActive(this, it.id) }
        BrowserSpoof.configure(webView, AppSettings.spoofChrome(this), ProjectStore.active(this).useDesktopSite)
        scraper = WebScraper(webView) { msg -> status.text = msg }
        installSocialVideoFinders()
        h6 = H6Collector(this)
        ProjectStore.applySeeds(this)
        project = ProjectStore.active(this)
        projectButton = findViewById(R.id.btn_project)
        projectButton.setOnClickListener { showProjectMenu(it) }
        setUpImages()
        setUpVideos()
        setUpPicker()
        findViewById<View>(R.id.btn_tab_load).setOnClickListener { loadImages() }
        tabs.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitTabRow() }
        tabs.getChildAt(0)?.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> fitTabRow() }
        findViewById<View>(R.id.btn_cancel_download).setOnClickListener { downloader.cancel(); renamer.cancel() }
        buildMenus()
        webView.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onReceivedIcon(view: WebView, icon: android.graphics.Bitmap) = saveFavicon(view.url, icon)
        }

        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = render()
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })

        findViewById<Button>(R.id.btn_scrape).setOnClickListener { scrapeInput() }
        urlInput.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_GO) { scrapeInput(); true } else false
        }
        findViewById<Button>(R.id.btn_chrome).apply {
            if (BuildConfig.CHROME_TRACKING) setOnClickListener { scrapeChromePage() } else visibility = View.GONE
        }
        rescrapeButton.setOnClickListener { rescrape() }
        togglePageButton.visibility = View.GONE
        exportButton.setOnClickListener { showExportMenu(it) }
        setUpH6Buttons()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (pickMode) setPickMode(false)
                else if (panel != Panel.NORMAL) setPanel(Panel.NORMAL)
                else if ((pageVisible || projectMode) && webView.canGoBack()) webView.goBack()
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })

        if (savedInstanceState == null) {
            val shared = intent?.action == Intent.ACTION_SEND || intent?.getBooleanExtra(EXTRA_SCRAPE_CHROME, false) == true
            if (!shared) openProjectSite()
            handleIntent(intent)
            if (AppSettings.autoUpdateCheckDue(this)) Updater.check(this, manual = false)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (MenuConfig.load(this) != builtMenus) buildMenus()
        applySettings()
        reloadProject()
        runPendingRename()
        PendingPage.url?.let { url -> PendingPage.url = null; urlInput.setText(url); startScrape(url) }
    }

    // ---- Top and bottom menus (customized in Settings › Top and bottom menus) ----

    /** The menus as last built, so a change in the editor is picked up on return. */
    private var builtMenus: MenuConfig.Menus? = null

    private fun menuButtonId(a: MenuConfig.Action) = when (a) {
        MenuConfig.Action.REFRESH -> R.id.btn_refresh
        MenuConfig.Action.ALL_USERS -> R.id.btn_all_users
        MenuConfig.Action.LINK -> R.id.btn_link_page
        MenuConfig.Action.PICK -> R.id.btn_pick
        MenuConfig.Action.SETTINGS -> R.id.btn_settings
        MenuConfig.Action.AUTOSWIPE -> R.id.btn_autoswipe
        MenuConfig.Action.AUTOCLICK -> R.id.btn_autoclick
        MenuConfig.Action.COLLAPSE -> R.id.btn_collapse
        MenuConfig.Action.EXPAND -> R.id.btn_expand
        MenuConfig.Action.FULLSCREEN -> R.id.btn_fullscreen
        MenuConfig.Action.MENU_EDITOR -> R.id.btn_menu_editor
    }

    /** Fills the top and bottom menus with their icons and dropdowns. */
    private fun buildMenus() {
        val menus = MenuConfig.load(this)
        builtMenus = menus
        val dp = resources.displayMetrics.density
        fun fill(container: LinearLayout, entries: List<MenuConfig.Entry>, width: Int) {
            container.removeAllViews()
            entries.forEach { e ->
                val b = android.widget.ImageButton(this).apply {
                    background = android.util.TypedValue().let { tv ->
                        theme.resolveAttribute(android.R.attr.selectableItemBackgroundBorderless, tv, true)
                        androidx.core.content.ContextCompat.getDrawable(this@MainActivity, tv.resourceId)
                    }
                    imageTintList = android.content.res.ColorStateList.valueOf(
                        com.google.android.material.color.MaterialColors.getColor(container, com.google.android.material.R.attr.colorOnSurfaceVariant))
                }
                when (e) {
                    is MenuConfig.Entry.Single -> {
                        b.id = menuButtonId(e.action)
                        b.setImageResource(e.action.icon)
                        b.contentDescription = e.action.label
                        if (Build.VERSION.SDK_INT >= 26) b.tooltipText = e.action.label
                        b.setOnClickListener { runMenuAction(e.action, it) }
                    }
                    is MenuConfig.Entry.Group -> {
                        b.setImageResource(MenuConfig.groupIcon(e.icon))
                        b.contentDescription = e.name
                        if (Build.VERSION.SDK_INT >= 26) b.tooltipText = e.name
                        b.setOnClickListener { showMenuGroup(e, it) }
                    }
                }
                container.addView(b, LinearLayout.LayoutParams((width * dp).toInt(), (48 * dp).toInt()))
            }
        }
        fill(findViewById(R.id.top_menu), menus.top, 44)
        fill(findViewById(R.id.bottom_menu), menus.bottom, 42)
        refreshMenuStates()
        fitTabRow()
    }

    /** Highlights and icons that show state: panel size, pick mode, autoswiper, autoclicker, downloads. */
    private fun refreshMenuStates() {
        val p = panel
        fun tint(id: Int, active: Boolean) {
            findViewById<android.widget.ImageButton?>(id)?.imageTintList = android.content.res.ColorStateList.valueOf(
                com.google.android.material.color.MaterialColors.getColor(webView,
                    if (active) com.google.android.material.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
        tint(R.id.btn_collapse, p == Panel.MIN)
        tint(R.id.btn_expand, p == Panel.TALL)
        tint(R.id.btn_fullscreen, p == Panel.FULL)
        findViewById<android.widget.ImageButton?>(R.id.btn_fullscreen)?.setImageResource(if (p == Panel.FULL) R.drawable.ic_fullscreen_down else R.drawable.ic_fullscreen_up)
        tint(R.id.btn_pick, pickMode)
        tint(R.id.btn_autoswipe, autoRunning)
        findViewById<android.widget.ImageButton?>(R.id.btn_autoswipe)?.setImageResource(if (autoRunning) R.drawable.ic_stop else R.drawable.ic_autoswipe)
        tint(R.id.btn_autoclick, autoClicker.active)
        findViewById<android.widget.ImageButton?>(R.id.btn_autoclick)?.setImageResource(if (autoClicker.active) R.drawable.ic_stop else R.drawable.ic_autoclick)
        findViewById<View?>(R.id.btn_refresh)?.visibility = if (findViewById<View>(R.id.download_bar).visibility == View.VISIBLE) View.GONE else View.VISIBLE
    }

    /** A dropdown icon: lists its functions (with their current state) and runs the one picked. */
    private fun showMenuGroup(g: MenuConfig.Entry.Group, anchor: View) {
        val popup = PopupMenu(this, anchor)
        g.items.forEachIndexed { i, a ->
            val label = when (a) {
                MenuConfig.Action.AUTOSWIPE -> if (autoRunning) "Stop the autoswiper" else a.label
                MenuConfig.Action.AUTOCLICK -> if (autoClicker.active) "Stop the autoclicker" else a.label
                MenuConfig.Action.PICK -> if (pickMode) "Leave the pick tool" else a.label
                MenuConfig.Action.COLLAPSE -> if (panel == Panel.MIN) "Normal bottom panel" else a.label
                MenuConfig.Action.EXPAND -> if (panel == Panel.TALL) "Normal bottom panel" else a.label
                MenuConfig.Action.FULLSCREEN -> if (panel == Panel.FULL) "Exit full screen" else a.label
                else -> a.label
            }
            popup.menu.add(0, i, i, label).setIcon(a.icon)
        }
        if (Build.VERSION.SDK_INT >= 29) popup.setForceShowIcon(true)
        popup.setOnMenuItemClickListener { runMenuAction(g.items[it.itemId], anchor); true }
        popup.show()
    }

    private fun runMenuAction(a: MenuConfig.Action, anchor: View) {
        when (a) {
            MenuConfig.Action.REFRESH -> {
                if (scraper.currentUrl == null && webView.url.isNullOrBlank()) return
                if (autoRunning) setAutoswipe(false)
                webView.reload()
            }
            MenuConfig.Action.ALL_USERS -> showAllUsers()
            MenuConfig.Action.LINK -> showLinkMenu(anchor)
            MenuConfig.Action.PICK -> setPickMode(!pickMode)
            MenuConfig.Action.SETTINGS -> startActivity(Intent(this, SettingsActivity::class.java))
            MenuConfig.Action.AUTOSWIPE -> if (autoRunning) setAutoswipe(false) else showAutoswipePrompt()
            MenuConfig.Action.AUTOCLICK -> if (autoClicker.active) autoClicker.reset() else autoClicker.showSettings()
            MenuConfig.Action.COLLAPSE -> setPanel(if (panel == Panel.MIN) Panel.NORMAL else Panel.MIN)
            MenuConfig.Action.EXPAND -> setPanel(if (panel == Panel.TALL) Panel.NORMAL else Panel.TALL)
            MenuConfig.Action.FULLSCREEN -> setPanel(if (panel == Panel.FULL) Panel.NORMAL else Panel.FULL)
            MenuConfig.Action.MENU_EDITOR -> startActivity(Intent(this, MenuEditorActivity::class.java))
        }
    }

    // ---- Linked pages ----

    /** The users icon: opens the users window (all users, their settings and linked pages). */
    private fun showAllUsers(tab: String? = null) {
        startActivity(Intent(this, UsersActivity::class.java)
            .putExtra(UsersActivity.EXTRA_CURRENT_URL, webView.url)
            .putExtra(UsersActivity.EXTRA_TAB, tab))
    }

    /**
     * The link icon: link the open page to a username in the project, open a page linked before, or
     * manage (delete) linked pages. Pages stay linked when their user is deleted.
     */
    private fun showLinkMenu(anchor: View) {
        val linked = LinkedPages.inProject(this, project.id)
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, -1, 0, "Link this page to a username…").isEnabled = !webView.url.isNullOrBlank()
        linked.forEachIndexed { i, l -> popup.menu.add(1, i, i + 1, "↗  ${UserLinks.displayName(this, project.id, l.name)}") }
        if (linked.isEmpty()) popup.menu.add(1, -2, 1, "No linked pages yet").isEnabled = false
        popup.menu.add(2, -3, linked.size + 2, "⚙  Manage linked pages…")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                -1 -> linkPageToUser()
                -3 -> showAllUsers(UsersActivity.TAB_LINKS)
                in linked.indices -> linked[item.itemId].url.let { url -> urlInput.setText(url); startScrape(url) }
            }
            true
        }
        popup.show()
    }

    /**
     * Picks a username from the project's Users list (or a new one) for [count] ticked items; they're
     * then downloaded into that user's folder and named after it.
     */
    private fun chooseUsername(kind: String, count: Int, onChosen: (String) -> Unit) {
        val users = shownUsers()
        val labels = (listOf("+  New username…") + users.map { it.first }).toTypedArray()
        val what = "$count $kind${if (count == 1) "" else "s"}"
        fun done(name: String) {
            onChosen(name)
            Toast.makeText(this, "$what will be saved as ${UserLinks.displayName(this, project.id, name)}", Toast.LENGTH_SHORT).show()
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Username for $what")
            .setItems(labels) { _, which ->
                if (which > 0) { done(users[which - 1].second.name); return@setItems }
                val input = android.widget.EditText(this).apply { hint = "Username"; setSingleLine() }
                val pad = (20 * resources.displayMetrics.density).toInt()
                val box = android.widget.FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
                MaterialAlertDialogBuilder(this)
                    .setTitle("New username")
                    .setView(box)
                    .setPositiveButton("OK") { _, _ ->
                        val name = Project.safeFolder(input.text.toString().replace(Regex("\\s+"), " ").trim().take(100)).trim()
                        if (name.isNotBlank()) { DownloadCounter.addUser(this, project.id, name); done(name) }
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** The project's users as (shown name, user), connected ones once under their group's name. */
    private fun shownUsers(): List<Pair<String, DownloadCounter.User>> =
        DownloadCounter.users(this, project.id, project.defaultFolderName)
            .map { UserLinks.displayName(this, project.id, it.name) to it }
            .distinctBy { it.first.lowercase() }
            .sortedBy { it.first.lowercase() }

    private fun linkPageToUser() {
        val url = webView.url?.takeIf { it.isNotBlank() } ?: return
        val users = shownUsers()
        val labels = (listOf("+  New username…") + users.map { (shown, u) -> if (u.page != null) "$shown  🔗" else shown }).toTypedArray()
        fun link(name: String) {
            DownloadCounter.setPage(this, project.id, name, url)
            Toast.makeText(this, "Linked this page to ${UserLinks.displayName(this, project.id, name)}. Open it from the link icon.", Toast.LENGTH_LONG).show()
        }
        MaterialAlertDialogBuilder(this)
            .setTitle("Link this page to…")
            .setItems(labels) { _, which ->
                if (which > 0) { link(users[which - 1].second.name); return@setItems }
                val input = android.widget.EditText(this).apply {
                    hint = "Username"
                    setSingleLine()
                    setText(currentFolderName.orEmpty())
                    selectAll()
                }
                val pad = (20 * resources.displayMetrics.density).toInt()
                val box = android.widget.FrameLayout(this).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
                MaterialAlertDialogBuilder(this)
                    .setTitle("New username")
                    .setView(box)
                    .setPositiveButton("Link") { _, _ ->
                        val name = Project.safeFolder(input.text.toString().replace(Regex("\\s+"), " ").trim().take(100)).trim()
                        if (name.isNotBlank()) link(name)
                    }
                    .setNegativeButton("Cancel", null)
                    .show()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    /** Moves and renames connected users' folders chosen in the project editor, with the top progress bar. */
    private fun runPendingRename() {
        val job = FolderRenamer.pending ?: return
        if (downloader.busy || renamer.busy) return // picked up when the running job ends
        FolderRenamer.pending = null
        if (autoRunning) setAutoswipe(false)
        showDownloadBar(true)
        val bar = findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(R.id.download_progress)
        bar.setProgressCompat(0, false)
        findViewById<TextView>(R.id.download_text).text = "Renaming…"
        renamer.run(job, object : ImageDownloader.Listener {
            override fun onProgress(fraction: Float, text: String) {
                bar.setProgressCompat((fraction * 1000).toInt(), true)
                findViewById<TextView>(R.id.download_text).text = text
            }

            override fun onDone(saved: Int, failed: Int, where: String, cancelled: Boolean) {
                showDownloadBar(false)
                val s = if (saved == 1) "" else "s"
                status.text = when {
                    cancelled -> "Renaming stopped: moved $saved file$s to $where"
                    saved == 0 && failed == 0 -> "Nothing to rename. New downloads go to $where"
                    failed == 0 -> "Renamed $saved file$s into $where"
                    else -> "Renamed $saved file$s, $failed couldn't be moved ($where)"
                }
                // A dialog when nothing moved, so the folders it looked in can be read.
                if (saved == 0 && !cancelled) MaterialAlertDialogBuilder(this@MainActivity)
                    .setTitle(if (failed == 0) "Nothing to rename" else "Couldn't rename")
                    .setMessage(status.text)
                    .setPositiveButton("OK", null)
                    .show()
                else Toast.makeText(this@MainActivity, status.text, Toast.LENGTH_LONG).show()
                runPendingRename()
            }
        })
    }

    // ---- Projects ----

    /** Picks up changes made in the project editor (or a deleted project). */
    private fun reloadProject() {
        val previousId = project.id
        project = ProjectStore.active(this)
        projectButton.text = "▾  ${project.name}"
        (projectButton as com.google.android.material.button.MaterialButton).apply {
            icon = ProjectIcons.drawable(this@MainActivity, project.id)
            iconTint = null
        }
        applyProjectMode()
        val shown: (String) -> String = { UserLinks.displayName(this, project.id, it) }
        listOf(videoAdapter, xVideos.tab.adapter, igVideos.tab.adapter, ttVideos.tab.adapter).forEach { it.displayName = shown; it.notifyDataSetChanged() }
        imageAdapter.displayName = shown
        imageAdapter.notifyDataSetChanged()
        // Desktop site (on by default for TikTok): reload the open page if the switch changed.
        if (BrowserSpoof.configure(webView, AppSettings.spoofChrome(this), project.useDesktopSite) &&
            project.id == previousId && !webView.url.isNullOrBlank()) webView.reload()
        imageAdapter.setFilter(ImageAdapter.Filter(project.blockedImages, project.minBytes, project.minWidth, project.minHeight))
        scraper.blockedAreas = project.blockedAreas.map { it.selector }
        scraper.filterWords = project.filterWords
        videoAdapter.setNameFilters(project.videoNameFilters)
        scraper.folderClasses = project.activeFolderClasses
        scraper.instagram = project.isInstagram
        if (project.isInstagram && Project.isInstagramUrl(webView.url.orEmpty())) webView.evaluateJavascript(igSelectScript, null)
        applyTabs()
        render() // the Video tab's list depends on the project (X, Instagram or plain)
        if (project.id != previousId) {
            if (autoRunning) setAutoswipe(false)
            if (autoClicker.active) autoClicker.close()
            setFolderName(null)
            videoAdapter.clear()
            xVideos.clear()
            igVideos.clear()
            ttVideos.clear()
            openProjectSite()
        }
    }

    /** A project with a base URL gets a compact layout: no URL bar, action buttons or status line, and a large page view. */
    private val projectMode get() = project.baseUrl.isNotBlank()

    /** Saves the favicon when the page belongs to the active project's site. */
    private fun saveFavicon(pageUrl: String?, icon: android.graphics.Bitmap) {
        if (!projectMode || pageUrl == null) return
        val siteHost = android.net.Uri.parse(project.baseUrl).host?.removePrefix("www.") ?: return
        val pageHost = android.net.Uri.parse(pageUrl).host?.removePrefix("www.") ?: return
        if (pageHost != siteHost && !pageHost.endsWith(".$siteHost")) return
        val hadIcon = (projectButton as com.google.android.material.button.MaterialButton).icon != null
        ProjectIcons.save(this, project.id, icon)
        if (!hadIcon) reloadProject()
    }

    /** How much room the bottom panel (tabs and results) gets. */
    private enum class Panel { MIN, NORMAL, TALL, FULL }

    /** Rotation keeps this activity (and its page) alive; just re-split the screen for the new size. */
    override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {
        super.onConfigurationChanged(newConfig)
        webView.post { layoutPanels(); webView.requestLayout(); webView.invalidate() }
    }

    private fun setPanel(p: Panel) {
        panel = p
        if (p == Panel.FULL && pickMode) setPickMode(false)
        // The active size's arrow is highlighted; tapping it again goes back to the normal split.
        fun tint(id: Int, active: Boolean) {
            findViewById<android.widget.ImageButton?>(id)?.imageTintList = android.content.res.ColorStateList.valueOf(
                com.google.android.material.color.MaterialColors.getColor(
                    webView, if (active) com.google.android.material.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurfaceVariant
                )
            )
        }
        tint(R.id.btn_collapse, p == Panel.MIN)
        findViewById<View>(R.id.btn_tab_load).visibility = if (p == Panel.MIN) View.VISIBLE else View.GONE
        fitTabRow()
        tint(R.id.btn_expand, p == Panel.TALL)
        tint(R.id.btn_fullscreen, p == Panel.FULL)
        findViewById<android.widget.ImageButton?>(R.id.btn_fullscreen)?.apply {
            setImageResource(if (p == Panel.FULL) R.drawable.ic_fullscreen_down else R.drawable.ic_fullscreen_up)
            contentDescription = if (p == Panel.FULL) "Exit full screen" else "Full screen"
        }
        if (p == Panel.FULL) {
            listOf(R.id.project_row, R.id.url_row, R.id.action_row, R.id.selector_layout, R.id.h6_row, R.id.status)
                .forEach { findViewById<View>(it).visibility = View.GONE }
            layoutPanels()
        } else {
            findViewById<View>(R.id.project_row).visibility = View.VISIBLE
            applySettings()
            applyProjectMode()
        }
    }

    /**
     * With the Load button showing in the tab row, the tabs take only the width they need so the
     * button sits right after the last tab; if they don't all fit, the tabs scroll and Load stays
     * at the end of the space they get.
     */
    private fun fitTabRow() {
        val load = findViewById<View>(R.id.btn_tab_load)
        val spacer = findViewById<View>(R.id.tab_row_spacer)
        val tabParams = tabs.layoutParams as LinearLayout.LayoutParams
        val spacerParams = spacer.layoutParams as LinearLayout.LayoutParams
        var width = 0
        var tight = false
        val strip = tabs.getChildAt(0)
        val row = tabs.parent as ViewGroup
        if (load.visibility == View.VISIBLE && strip != null && row.width > 0) {
            var others = 0
            for (i in 0 until row.childCount) {
                val c = row.getChildAt(i)
                if (c === tabs || c === spacer || c.visibility == View.GONE) continue
                val lp = c.layoutParams as ViewGroup.MarginLayoutParams
                others += c.width + lp.leftMargin + lp.rightMargin
            }
            val room = row.width - row.paddingLeft - row.paddingRight - others
            if (strip.width in 1..room) { width = strip.width; tight = true }
        }
        val tabWeight = if (tight) 0f else 1f
        val spacerWeight = if (tight) 1f else 0f
        if (tabParams.width == width && tabParams.weight == tabWeight && spacerParams.weight == spacerWeight) return
        tabParams.width = width; tabParams.weight = tabWeight
        spacerParams.weight = spacerWeight
        tabs.post { tabs.layoutParams = tabParams; spacer.layoutParams = spacerParams }
    }

    /**
     * Splits the screen between the page view and the bottom panel.
     * MIN: only the tab row below the page. NORMAL: large page view.
     * TALL: bottom panel just tall enough for two rows of images. FULL: bottom panel only.
     */
    private fun layoutPanels() {
        val bottom = findViewById<View>(R.id.bottom_panel)
        val pageShown = panel != Panel.FULL && (projectMode || pageVisible || panel == Panel.MIN)
        val webParams = webView.layoutParams as LinearLayout.LayoutParams
        val bottomParams = bottom.layoutParams as LinearLayout.LayoutParams
        when {
            !pageShown -> {
                webParams.height = 1; webParams.weight = 0f
                bottomParams.height = 0; bottomParams.weight = 1f
            }
            panel == Panel.MIN -> {
                webParams.height = 0; webParams.weight = 1f
                bottomParams.height = 0; bottomParams.weight = 0f
            }
            panel == Panel.TALL -> {
                webParams.height = 0; webParams.weight = 1f
                bottomParams.height = twoImageRowsHeight(); bottomParams.weight = 0f
            }
            else -> {
                val share = if (projectMode) 0.55f else 0.45f
                webParams.height = (resources.displayMetrics.heightPixels * share).toInt(); webParams.weight = 0f
                bottomParams.height = 0; bottomParams.weight = 1f
            }
        }
        webView.layoutParams = webParams
        bottom.layoutParams = bottomParams
        bottom.visibility = if (panel == Panel.MIN && pageShown) View.GONE else View.VISIBLE
        webView.visibility = if (pageShown) View.VISIBLE else View.INVISIBLE
    }

    /** Height of the Images tab's header plus two image rows (measured if rows exist). */
    private fun twoImageRowsHeight(): Int {
        val density = resources.displayMetrics.density
        val row = imageList.getChildAt(0)?.height?.takeIf { it > 0 } ?: (110 * density).toInt()
        val header = (imagePanel as android.view.ViewGroup).let { panel ->
            (0 until panel.childCount).map { panel.getChildAt(it) }.filter { it !== imageList }.sumOf { it.height.takeIf { h -> h > 0 } ?: (48 * density).toInt() }
        }
        return header + row * 2 + (8 * density).toInt()
    }

    private fun applyProjectMode() {
        if (panel == Panel.FULL) return
        val full = if (projectMode) View.GONE else View.VISIBLE
        findViewById<View>(R.id.url_row).visibility = full
        // The menu under the address bar was removed on request.
        findViewById<View>(R.id.action_row).visibility = View.GONE
        status.visibility = full
        selectorLayout.visibility = if (!projectMode && AppSettings.showSelector(this)) View.VISIBLE else View.GONE
        layoutPanels()
        togglePageButton.setText(if (pageVisible) R.string.hide_page else R.string.show_page)
    }

    private fun openProjectSite() {
        val url = project.baseUrl
        urlInput.setText(url)
        if (url.isNotBlank()) startScrape(url)
    }

    private fun showProjectMenu(anchor: View) {
        val projects = ProjectStore.all(this)
        val popup = PopupMenu(this, anchor)
        val newId = projects.size
        val editId = projects.size + 1
        popup.menu.add(0, newId, 0, "+  New project…")
        popup.menu.add(0, editId, 1, "✎  Edit “${project.name}”…")
        projects.forEachIndexed { i, p ->
            popup.menu.add(1, i, i + 2, if (p.id == project.id) "${p.name}  ✓" else p.name)
                .setIcon(ProjectIcons.drawable(this, p.id, 24))
        }
        if (Build.VERSION.SDK_INT >= 29) popup.setForceShowIcon(true)
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                newId -> showNewProjectDialog()
                editId -> editProject()
                else -> switchProject(projects[item.itemId])
            }
            true
        }
        popup.show()
    }

    private fun switchProject(p: Project) {
        if (p.id == project.id) return
        ProjectStore.setActive(this, p.id)
        reloadProject()
    }

    private fun editProject() {
        startActivity(Intent(this, ProjectActivity::class.java).putExtra(ProjectActivity.EXTRA_ID, project.id))
    }

    private fun showNewProjectDialog() {
        val view = layoutInflater.inflate(R.layout.dialog_new_project, null)
        val nameField = view.findViewById<TextInputEditText>(R.id.project_name)
        val urlField = view.findViewById<TextInputEditText>(R.id.project_url)
        val dialog = MaterialAlertDialogBuilder(this)
            .setTitle("New project")
            .setView(view)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Create", null)
            .show()
        dialog.getButton(android.content.DialogInterface.BUTTON_POSITIVE).setOnClickListener {
            val name = nameField.text.toString().trim()
            val raw = urlField.text.toString().trim()
            val url = if (raw.startsWith("http://") || raw.startsWith("https://")) raw else CurrentPage.normalize(raw)
            when {
                name.isEmpty() -> nameField.error = "Give the project a name"
                url == null -> urlField.error = "Enter a web address, e.g. https://example.com"
                else -> {
                    val p = Project(name = name, baseUrl = url)
                    ProjectStore.save(this, p)
                    dialog.dismiss()
                    switchProject(p)
                }
            }
        }
    }

    /** Re-reads Settings: which tabs, the selector field and the H6 buttons are shown. */
    private fun applySettings() {
        applyDefaultSort()
        if (panel == Panel.FULL) { applyTabs(); return }
        h6Row.visibility = if (AppSettings.h6Enabled(this)) View.VISIBLE else View.GONE
        selectorLayout.visibility = if (!projectMode && AppSettings.showSelector(this)) View.VISIBLE else View.GONE
        applyTabs()
    }

    private fun applyTabs() {
        val wanted = AppSettings.visibleTabs(this)
        if (wanted == shownTabs) return
        val current = currentTab()
        shownTabs = wanted
        tabs.removeAllTabs()
        wanted.forEach { tabs.addTab(tabs.newTab().setText(it.label).setTag(it), false) }
        showTab(if (current != null && current in wanted) current else wanted.first())
    }

    private fun setUpImages() {
        selectAllButton = findViewById(R.id.btn_select_all)
        downloadSelectedButton = findViewById(R.id.btn_download_selected)
        val sortButton = findViewById<Button>(R.id.btn_sort_images)
        imageSortButton = sortButton
        findViewById<Button>(R.id.btn_load_images).setOnClickListener { loadImages() }
        downloader = ImageDownloader(this, webView.settings.userAgentString)
        imageAdapter = ImageAdapter(
            this, webView.settings.userAgentString,
            onOpen = { img ->
                val shown = imageAdapter.visible
                ImageViewer.show(this, shown.map { it.src }, shown.indexOf(img).coerceAtLeast(0), imageAdapter.referer, webView.settings.userAgentString,
                    onDelete = { src -> imageAdapter.remove(src) })
            },
            onChanged = { updateImageHeader() },
        )
        // Grid: as many ~120dp columns as fit, at least 3.
        val columns = maxOf(3, (resources.displayMetrics.widthPixels / resources.displayMetrics.density / 120).toInt())
        imageList.layoutManager = androidx.recyclerview.widget.GridLayoutManager(this, columns)
        imageList.adapter = imageAdapter
        sortButton.setOnClickListener { anchor ->
            val popup = PopupMenu(this, anchor)
            ImageAdapter.Sort.entries.forEachIndexed { i, s -> popup.menu.add(0, i, i, s.label) }
            popup.setOnMenuItemClickListener { item ->
                val chosen = ImageAdapter.Sort.entries[item.itemId]
                imageAdapter.setSort(chosen)
                sortButton.text = "Sort: ${chosen.label}"
                imageList.scrollToPosition(0)
                true
            }
            popup.show()
        }
        findViewById<Button>(R.id.btn_clear_images).setOnClickListener { imageAdapter.clear() }
        selectAllButton.setOnClickListener { imageAdapter.selectAll(!imageAdapter.allVisibleSelected) }
        findViewById<View>(R.id.btn_select_mode).setOnClickListener { setSelectMode(!selectMode) }
        downloadSelectedButton.setOnClickListener { downloadImages(imageAdapter.selected) }
        findViewById<Button>(R.id.btn_remove_selected).setOnClickListener { imageAdapter.removeSelected() }
        findViewById<Button>(R.id.btn_user_selected).setOnClickListener {
            val list = imageAdapter.selected
            if (list.isNotEmpty()) chooseUsername("image", list.size) { imageAdapter.setFolder(list, it) }
        }
        findViewById<Button>(R.id.btn_block_selected).setOnClickListener {
            val srcs = imageAdapter.selected.map { it.src }
            if (srcs.isEmpty()) return@setOnClickListener
            // Saved in the project: these images never show in the Images tab again until unblocked
            // under Projects › Blocked images › Manage.
            ProjectStore.block(this, project.id, srcs)
            imageAdapter.selectAll(false)
            reloadProject()
            Toast.makeText(this, "Blocked ${srcs.size} image${if (srcs.size == 1) "" else "s"} in ${project.name}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun setUpVideos() {
        videoTab = VideoTab(findViewById(R.id.video_panel), "video",
            "Press Load to collect the .mp4 videos on this page. Videos are added below the ones already listed.")
        xVideos = SocialVideos(
            VideoTab(findViewById(R.id.x_video_panel), "X video",
                "Open x.com, scroll until the videos you want are on screen, then press Load. Only videos showing on the page are added (ads are skipped), each with its real .mp4 file. Pick the quality with the Quality button."),
            "X", "xvideos", "No X videos on screen. Scroll until a video is showing, then Load.")
        igVideos = SocialVideos(
            VideoTab(findViewById(R.id.ig_video_panel), "Instagram video",
                "Open instagram.com (log in if needed), scroll until the posts or reels you want are on screen, then press Load. Only videos showing on the page are added (ads are skipped), each with its real .mp4 file. Pick the quality with the Quality button."),
            "Instagram", "igvideos", "No Instagram videos on screen. Scroll until a video is showing (or open the post), then Load.")
        ttVideos = SocialVideos(
            VideoTab(findViewById(R.id.tt_video_panel), "TikTok video",
                "Open tiktok.com (log in if needed), scroll until the videos you want are on screen (or open a profile's grid), then press Load. Only videos showing on the page are added (ads are skipped), each with its real .mp4 file. Pick the quality with the Quality button."),
            "TikTok", "ttvideos", "No TikTok videos on screen. Scroll until a video is showing (or open it), then Load.")
    }

    /**
     * Puts the X and Instagram video finders on their sites before the sites' own scripts run, so
     * they see the post data that lists each video's .mp4 files. Older WebViews get them when a page
     * starts loading.
     */
    private fun installSocialVideoFinders() {
        val finders = listOf(
            "xvideo.js" to listOf("x.com", "twitter.com"),
            "igvideo.js" to listOf("instagram.com"),
            "ttvideo.js" to listOf("tiktok.com"),
        )
        val canAddEarly = androidx.webkit.WebViewFeature.isFeatureSupported(androidx.webkit.WebViewFeature.DOCUMENT_START_SCRIPT)
        finders.forEach { (file, hosts) ->
            val script = assets.open(file).bufferedReader().use { it.readText() }
            val origins = hosts.flatMap { listOf("https://$it", "https://*.$it") }.toSet()
            val added = canAddEarly && runCatching { androidx.webkit.WebViewCompat.addDocumentStartJavaScript(webView, script, origins) }.isSuccess
            if (!added) scraper.pageStartScripts += hosts to script
        }
    }

    private lateinit var xVideos: SocialVideos
    private lateinit var igVideos: SocialVideos
    private lateinit var ttVideos: SocialVideos

    /** An X or Instagram video tab: the videos seen so far (by id) and the chosen quality. */
    private inner class SocialVideos(val tab: VideoTab, val site: String, val jsonKey: String, val emptyStatus: String) {
        val seen = LinkedHashMap<String, XVideo>()
        var quality = XVideo.Quality.BEST

        init {
            tab.panel.findViewById<Button>(R.id.btn_quality).apply {
                visibility = View.VISIBLE
                setOnClickListener { anchor ->
                    val popup = PopupMenu(this@MainActivity, anchor)
                    XVideo.Quality.entries.forEachIndexed { i, q -> popup.menu.add(0, i, i, q.label) }
                    popup.setOnMenuItemClickListener { item ->
                        quality = XVideo.Quality.entries[item.itemId]
                        text = "Quality: ${quality.label}"
                        tab.adapter.remap { v -> seen[v.key]?.toVideo(quality) ?: v }
                        true
                    }
                    popup.show()
                }
            }
        }

        fun load(res: ScrapeResult) {
            val found = XVideo.parse(res.json.optJSONArray(jsonKey))
            found.forEach { seen[it.id] = it }
            tab.adapter.referer = res.url
            tab.adapter.currentFolder = currentFolderName
            val added = tab.adapter.merge(found.map { it.toVideo(quality) })
            status.text = if (found.isEmpty()) emptyStatus else "Found ${found.size} $site videos, $added new"
        }

        fun clear() {
            tab.adapter.clear()
            seen.clear()
        }
    }

    /** A video list tab (Video, X video): its own Load, Clear, Sort, select and download buttons. */
    private inner class VideoTab(val panel: View, val noun: String, emptyText: String) {
        val adapter: VideoAdapter = VideoAdapter(
            webView.settings.userAgentString,
            onPlay = { v -> VideoPlayer.show(this@MainActivity, v.src, referer(), webView.settings.userAgentString) },
            onChanged = { updateHeader() },
        )
        private val list = panel.findViewById<androidx.recyclerview.widget.RecyclerView>(R.id.video_list)
        private fun button(id: Int) = panel.findViewById<Button>(id)

        init {
            panel.findViewById<TextView>(R.id.video_empty).text = emptyText
            list.layoutManager = androidx.recyclerview.widget.LinearLayoutManager(this@MainActivity)
            list.adapter = adapter
            button(R.id.btn_load_videos).setOnClickListener { loadImages() }
            button(R.id.btn_clear_videos).setOnClickListener { adapter.clear() }
            applySort(AppSettings.defaultSort(this@MainActivity))
            button(R.id.btn_sort_videos).setOnClickListener { anchor ->
                val popup = PopupMenu(this@MainActivity, anchor)
                VideoAdapter.Sort.entries.forEachIndexed { i, s -> popup.menu.add(0, i, i, s.label) }
                popup.setOnMenuItemClickListener { item ->
                    val chosen = VideoAdapter.Sort.entries[item.itemId]
                    adapter.setSort(chosen)
                    (anchor as Button).text = "Sort: ${chosen.label}"
                    list.scrollToPosition(0)
                    true
                }
                popup.show()
            }
            button(R.id.btn_select_all_videos).setOnClickListener { adapter.selectAll(!adapter.allSelected) }
            button(R.id.btn_select_mode_videos).setOnClickListener { setSelectMode(!selectMode) }
            button(R.id.btn_download_selected_videos).setOnClickListener { download(adapter.selected) }
            button(R.id.btn_remove_selected_videos).setOnClickListener { adapter.removeSelected() }
            button(R.id.btn_user_selected_videos).setOnClickListener {
                val list = adapter.selected
                if (list.isNotEmpty()) chooseUsername("video", list.size) { adapter.setFolder(list, it) }
            }
            updateHeader()
        }

        /** Applies a sort by name (from Settings); names the Video list doesn't have mean page order. */
        fun applySort(name: String) {
            val s = VideoAdapter.Sort.entries.firstOrNull { it.name == name } ?: VideoAdapter.Sort.PAGE
            adapter.setSort(s)
            button(R.id.btn_sort_videos).text = "Sort: ${s.label}"
        }

        fun referer(): String = adapter.referer.ifBlank { imageAdapter.referer.ifBlank { scraper.currentUrl.orEmpty() } }

        fun updateHeader() {
            val n = adapter.selected.size
            val total = adapter.itemCount
            val hidden = adapter.hiddenCount
            panel.findViewById<TextView>(R.id.video_count).text = listOfNotNull(
                "$total".takeIf { total > 0 || hidden > 0 },
                "$hidden filtered".takeIf { hidden > 0 },
            ).joinToString(" · ")
            panel.findViewById<View>(R.id.video_empty).visibility = if (total == 0 && hidden == 0) View.VISIBLE else View.GONE
            setSelectAllIcon(button(R.id.btn_select_all_videos) as com.google.android.material.button.MaterialButton, adapter.allSelected)
            button(R.id.btn_download_selected_videos).isEnabled = n > 0
            button(R.id.btn_remove_selected_videos).isEnabled = n > 0
            button(R.id.btn_user_selected_videos).isEnabled = n > 0
            panel.findViewById<TextView>(R.id.video_selected_count).text = if (n > 0) "$n selected" else ""
        }

        fun download(list: List<VideoAdapter.Video>) {
            if (list.isEmpty()) return
            val needsPermission = project.downloadFolderUri == null && Build.VERSION.SDK_INT < 29 &&
                checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
            if (needsPermission) {
                pendingDownload = { download(list) }
                storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                return
            }
            startDownload(list.map { ImageDownloader.Item(it.src, adapter.folderOf(it.src)) }, referer(), video = true)
        }
    }

    /** Scrapes the page as it is now, keeping the images already listed and adding new ones below. */
    private fun loadImages() {
        if (scraper.currentUrl == null) { Toast.makeText(this, "Open a page first", Toast.LENGTH_SHORT).show(); return }
        // Instagram, Images tab: with posts ticked on the profile grid, Load adds only those posts.
        if (project.isInstagram && effectiveTab() == ScrapeResult.Tab.IMAGES) {
            webView.evaluateJavascript("(window.__bsIgSel||[]).length") { raw ->
                if ((raw?.toIntOrNull() ?: 0) > 0) loadSelectedPosts()
                else { mergeImagesOnNextResult = true; rescrape() }
            }
            return
        }
        mergeImagesOnNextResult = true; rescrape()
    }

    /** Selection mode (Images and every video list): taps tick items instead of opening them. */
    private var selectMode = false

    private fun setSelectMode(on: Boolean) {
        selectMode = on
        imageAdapter.selectMode = on
        val buttons = mutableListOf(findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_select_mode))
        listOf(videoTab, xVideos.tab, igVideos.tab, ttVideos.tab).forEach { t ->
            t.adapter.selectMode = on
            buttons += t.panel.findViewById<com.google.android.material.button.MaterialButton>(R.id.btn_select_mode_videos)
        }
        val fg = com.google.android.material.color.MaterialColors.getColor(webView,
            if (on) com.google.android.material.R.attr.colorOnPrimary else com.google.android.material.R.attr.colorOnSurfaceVariant)
        val bg = if (on) com.google.android.material.color.MaterialColors.getColor(webView, com.google.android.material.R.attr.colorPrimary) else android.graphics.Color.TRANSPARENT
        buttons.forEach { b ->
            b.iconTint = android.content.res.ColorStateList.valueOf(fg)
            b.backgroundTintList = android.content.res.ColorStateList.valueOf(bg)
            b.contentDescription = if (on) "Selection mode on: tap to turn off" else "Selection mode"
        }
        Toast.makeText(this, if (on) "Selection mode on: tap thumbnails to tick them, long-press to tick a range" else "Selection mode off: tap to preview", Toast.LENGTH_SHORT).show()
    }

    private fun setSelectAllIcon(b: com.google.android.material.button.MaterialButton, allSelected: Boolean) {
        b.setIconResource(if (allSelected) R.drawable.ic_deselect else R.drawable.ic_select_all)
        val label = if (allSelected) "Select none" else "Select all"
        b.contentDescription = label
        if (Build.VERSION.SDK_INT >= 26) b.tooltipText = label
    }

    /** Applies the default list order from Settings to Images and every video list when it changes. */
    private fun applyDefaultSort() {
        val name = AppSettings.defaultSort(this)
        if (name == appliedDefaultSort) return
        appliedDefaultSort = name
        val s = ImageAdapter.Sort.entries.firstOrNull { it.name == name } ?: ImageAdapter.Sort.PAGE
        imageAdapter.setSort(s)
        imageSortButton.text = "Sort: ${s.label}"
        listOf(videoTab, xVideos.tab, igVideos.tab, ttVideos.tab).forEach { it.applySort(name) }
    }

    /**
     * Instagram projects: adds every image of the posts ticked on the profile grid to the Images
     * tab, tagged with the post owner's username, then clears the ticks.
     */
    private fun loadSelectedPosts() {
        status.text = "Loading the selected posts…"
        // Async in the page (it may have to fetch posts Instagram hasn't loaded); the answer comes back through BSIg.
        webView.evaluateJavascript(
            "(function(){var s=(window.__bsIgSel||[]).slice();" +
                "if(!s.length){BSIg.onPostImages(JSON.stringify({sel:[]}));return;}" +
                "if(!window.__bsIG){BSIg.onPostImages(JSON.stringify({sel:s,r:{images:[],missing:s}}));return;}" +
                "window.__bsIG.postImagesAsync(s,function(r){BSIg.onPostImages(JSON.stringify({sel:s,r:r}));});})()",
            null,
        )
    }

    /** Receives the images of the ticked Instagram posts (called by igvideo.js on a background thread). */
    private inner class IgBridge {
        @android.webkit.JavascriptInterface
        fun onPostImages(json: String) {
            runOnUiThread { runCatching { onPostImages(JSONObject(json)) } }
        }
    }

    private fun onPostImages(o: JSONObject) {
        val sel = o.optJSONArray("sel")?.length() ?: 0
        if (sel == 0) {
            status.text = ""
            Toast.makeText(this, "Tick posts on the profile grid first (the box in each post's corner)", Toast.LENGTH_LONG).show()
            return
        }
        val r = o.optJSONObject("r") ?: JSONObject()
        val arr = r.optJSONArray("images") ?: org.json.JSONArray()
        val images = (0 until arr.length()).map { arr.getJSONObject(it) }
        images.forEach { img -> img.optString("user").takeIf { it.isNotBlank() }?.let { imageAdapter.tagFolder(img.optString("src"), it) } }
        val before = imageAdapter.itemCount
        imageAdapter.add(images.map { ImageAdapter.Image(it.optString("src"), "@" + it.optString("user"), it.optInt("width"), it.optInt("height")) })
        val shown = imageAdapter.itemCount - before
        val missing = r.optJSONArray("missing")?.length() ?: 0
        webView.evaluateJavascript("window.__bsIgSelClear&&window.__bsIgSelClear()", null)
        val loaded = sel - missing
        status.text = "Added ${images.size} images from $loaded post${if (loaded == 1) "" else "s"}" +
            (if (shown < images.size) " (${images.size - shown} already listed or hidden by the project's size, resolution or block settings)" else "") +
            (if (missing > 0) ". $missing post${if (missing == 1) "" else "s"} couldn't be loaded." else "")
        Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
        showTab(ScrapeResult.Tab.IMAGES)
    }

    private fun updateImageHeader() {
        val n = imageAdapter.selected.size
        downloadSelectedButton.isEnabled = n > 0
        findViewById<View>(R.id.btn_remove_selected).isEnabled = n > 0
        findViewById<View>(R.id.btn_user_selected).isEnabled = n > 0
        findViewById<View>(R.id.btn_block_selected).isEnabled = n > 0
        setSelectAllIcon(selectAllButton, imageAdapter.allVisibleSelected)
        findViewById<TextView>(R.id.image_selected_count).text = if (n > 0) "$n selected" else ""
    }

    private fun downloadImages(list: List<ImageAdapter.Image>) {
        if (list.isEmpty()) return
        val needsPermission = project.downloadFolderUri == null && Build.VERSION.SDK_INT < 29 &&
            checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
        if (needsPermission) {
            pendingDownload = { downloadImages(list) }
            storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            return
        }
        startDownload(list.map { ImageDownloader.Item(it.src, imageAdapter.folderOf(it.src)) }, imageAdapter.referer, video = false)
    }

    /**
     * Runs a download batch with a progress bar in the top row, in place of the refresh
     * button (which come back when it's done). Tap ✕ to cancel.
     */
    private fun startDownload(items: List<ImageDownloader.Item>, referer: String, video: Boolean) {
        if (items.isEmpty()) return
        if (downloader.busy || renamer.busy) {
            Toast.makeText(this, if (renamer.busy) "Wait until renaming is done" else "A download is already running", Toast.LENGTH_SHORT).show()
            return
        }
        if (autoRunning) setAutoswipe(false)
        showDownloadBar(true)
        val bar = findViewById<com.google.android.material.progressindicator.LinearProgressIndicator>(R.id.download_progress)
        val text = findViewById<TextView>(R.id.download_text)
        bar.setProgressCompat(0, false)
        text.text = "Starting…"
        val noun = if (video) "video" else "image"
        downloader.download(items, project, referer, video, object : ImageDownloader.Listener {
            override fun onProgress(fraction: Float, text: String) {
                bar.setProgressCompat((fraction * 1000).toInt(), true)
                findViewById<TextView>(R.id.download_text).text = text
            }

            override fun onDone(saved: Int, failed: Int, where: String, cancelled: Boolean) {
                showDownloadBar(false)
                val s = if (saved == 1) "" else "s"
                status.text = when {
                    cancelled -> "Download stopped: saved $saved $noun$s to $where"
                    failed == 0 -> "Saved $saved $noun$s to $where"
                    else -> "Saved $saved, $failed failed ($where)"
                }
                Toast.makeText(this@MainActivity, status.text, Toast.LENGTH_SHORT).show()
                runPendingRename()
            }
        })
    }

    private fun showDownloadBar(on: Boolean) {
        findViewById<View>(R.id.download_bar).visibility = if (on) View.VISIBLE else View.GONE
        findViewById<View?>(R.id.btn_refresh)?.visibility = if (on) View.GONE else View.VISIBLE
    }

    // ---- Pick tool ----

    /** Receives what the user tapped in pick mode (called by pick.js on a background thread). */
    private inner class PickBridge {
        @android.webkit.JavascriptInterface
        fun onPick(json: String) {
            runOnUiThread { runCatching { onPicked(JSONObject(json)) } }
        }
    }

    @android.annotation.SuppressLint("JavascriptInterface")
    private fun setUpPicker() {
        // Must be registered before the first page loads, or the page can't see it.
        webView.addJavascriptInterface(PickBridge(), "BSPick")
        webView.addJavascriptInterface(IgBridge(), "BSIg")
        scraper.onPageLoaded = {
            if (pickMode) webView.evaluateJavascript(pickScript, null)
            if (project.isInstagram) webView.evaluateJavascript(igSelectScript, null)
        }
        findViewById<Button>(R.id.pick_done).setOnClickListener { setPickMode(false) }
        findViewById<Button>(R.id.pick_parent).setOnClickListener {
            webView.evaluateJavascript("window.__bsPick && __bsPick.parent()", null)
        }
        findViewById<Button>(R.id.pick_folder).setOnClickListener {
            val p = picked ?: return@setOnClickListener
            val name = p.optString("text").replace(Regex("\\s+"), " ").trim().take(100)
            if (name.isBlank()) return@setOnClickListener
            setFolderName(name)
            imageAdapter.tagUntaggedWithCurrentFolder()
            val classes = p.optJSONObject("attributes")?.optString("class").orEmpty().trim().replace(Regex("\\s+"), " ")
            if (classes.isNotEmpty()) {
                ProjectStore.addFolderClass(this, project.id, classes)
                reloadProject()
            }
            findViewById<TextView>(R.id.pick_info).text = "Username: $name" +
                if (classes.isNotEmpty()) "\nSaved class “$classes” to ${project.name}." else ""
        }
        findViewById<Button>(R.id.pick_add_username).setOnClickListener {
            val p = picked ?: return@setOnClickListener
            val name = Project.safeFolder(p.optString("text").replace(Regex("\\s+"), " ").trim().take(100)).trim()
            if (name.isBlank()) return@setOnClickListener
            val added = DownloadCounter.addUser(this, project.id, name)
            val msg = if (added) "Added username “$name” to ${project.name}" else "“$name” is already in ${project.name}"
            findViewById<TextView>(R.id.pick_info).text = msg
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.pick_check).setOnClickListener { picked?.let(::showElementDetails) }
        findViewById<Button>(R.id.pick_block_area).setOnClickListener {
            val p = picked ?: return@setOnClickListener
            val selector = p.optString("selector").takeIf { it.isNotBlank() } ?: return@setOnClickListener
            val text = p.optString("text").take(40)
            val label = "<${p.optString("tag")}>" + (if (text.isNotBlank()) " “$text”" else "") + " · ${android.net.Uri.parse(webView.url ?: "").host.orEmpty()}"
            ProjectStore.blockArea(this, project.id, BlockedArea(selector, label))
            reloadProject()
            val inside = p.optJSONArray("imagesInside")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            val removed = imageAdapter.removeSrcs(inside)
            findViewById<TextView>(R.id.pick_info).text =
                "Area blocked in ${project.name}. Its images won't be loaded" + if (removed > 0) " ($removed removed from the list)." else "."
            findViewById<Button>(R.id.pick_block_area).isEnabled = false
        }
        findViewById<Button>(R.id.pick_copy).setOnClickListener {
            val text = picked?.optString("text").orEmpty()
            if (text.isNotBlank()) {
                Exporter.copy(this, "Picked text", text)
                Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
            }
        }
        findViewById<Button>(R.id.pick_add_image).setOnClickListener {
            val img = picked?.optJSONObject("image") ?: return@setOnClickListener
            imageAdapter.add(listOf(ImageAdapter.Image(img.optString("src"), img.optString("alt"), img.optInt("w"), img.optInt("h"))))
            showTab(ScrapeResult.Tab.IMAGES)
            Toast.makeText(this, "Added to Images", Toast.LENGTH_SHORT).show()
        }
        findViewById<Button>(R.id.pick_similar).setOnClickListener {
            val similar = picked?.optString("similar").orEmpty()
            if (similar.isBlank()) return@setOnClickListener
            addSimilarImagesOnNextResult = true
            mergeImagesOnNextResult = true
            setBusy(true)
            scraper.scrapeCurrent(similar, ::onScraped)
        }
    }

    private fun setPickMode(on: Boolean) {
        if (on && scraper.currentUrl == null) {
            Toast.makeText(this, "Open a page first", Toast.LENGTH_SHORT).show()
            return
        }
        pickMode = on
        picked = null
        findViewById<View>(R.id.pick_bar).visibility = if (on) View.VISIBLE else View.GONE
        findViewById<android.widget.ImageButton?>(R.id.btn_pick)?.imageTintList = android.content.res.ColorStateList.valueOf(
            com.google.android.material.color.MaterialColors.getColor(
                webView, if (on) com.google.android.material.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurfaceVariant
            )
        )
        if (on) {
            if (panel == Panel.FULL) setPanel(Panel.NORMAL)
            if (!projectMode && !pageVisible) setPageVisible(true)
            findViewById<TextView>(R.id.pick_info).text = "Tap something on the page to select it."
            listOf(R.id.pick_parent, R.id.pick_add_image, R.id.pick_similar, R.id.pick_folder, R.id.pick_add_username, R.id.pick_check, R.id.pick_block_area, R.id.pick_copy)
                .forEach { findViewById<Button>(it).isEnabled = false }
            webView.evaluateJavascript(pickScript, null)
        } else {
            webView.evaluateJavascript("window.__bsPick && __bsPick.disable()", null)
        }
    }

    private fun onPicked(json: JSONObject) {
        if (!pickMode) return
        picked = json
        val img = json.optJSONObject("image")
        val count = json.optInt("similarCount")
        val text = json.optString("text")
        findViewById<TextView>(R.id.pick_info).text = buildString {
            append("<${json.optString("tag")}>")
            if (img != null) append(" · image" + if (img.optInt("w") > 0) " ${img.optInt("w")}×${img.optInt("h")}" else "")
            if (count > 1) append(" · $count similar")
            if (text.isNotBlank()) append(" · “").append(text.take(120)).append("”")
        }
        findViewById<Button>(R.id.pick_parent).isEnabled = true
        findViewById<Button>(R.id.pick_add_image).isEnabled = img != null && img.optString("src").isNotBlank()
        findViewById<Button>(R.id.pick_similar).apply {
            isEnabled = count > 0
            this.text = if (count > 1) "Similar ($count)" else "Similar"
        }
        findViewById<Button>(R.id.pick_copy).isEnabled = text.isNotBlank()
        findViewById<Button>(R.id.pick_block_area).isEnabled = json.optString("selector").isNotBlank()
        findViewById<Button>(R.id.pick_check).isEnabled = true
        findViewById<Button>(R.id.pick_folder).isEnabled = text.isNotBlank()
        findViewById<Button>(R.id.pick_add_username).isEnabled = text.isNotBlank()
        if (checkDialog != null) updateCheck(json)
    }

    private var checkDialog: androidx.appcompat.app.AlertDialog? = null
    private var checkText: TextView? = null
    private var checkChildButton: Button? = null

    /** Element type and class names of the picked element, as shown in the Check window. */
    private fun checkSummary(p: JSONObject): String {
        val classes = p.optJSONObject("attributes")?.optString("class").orEmpty()
            .split(Regex("\\s+")).filter { it.isNotBlank() }
        return buildString {
            appendLine("Element: ${p.optString("tag")}")
            append("Class: ")
            append(if (classes.isEmpty()) "(none)" else classes.joinToString("\n       "))
        }
    }

    /** "Check": shows the picked element's type and class names; the arrows step to its parent or child. */
    private fun showElementDetails(p: JSONObject) {
        val density = resources.displayMetrics.density
        val text = TextView(this).apply {
            setTextIsSelectable(true)
            textSize = 16f
        }
        val parentButton = Button(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            this.text = "◀  Parent"
            setOnClickListener { webView.evaluateJavascript("window.__bsPick && __bsPick.parent()", null) }
        }
        val childButton = Button(this, null, com.google.android.material.R.attr.materialButtonOutlinedStyle).apply {
            this.text = "Child  ▶"
            setOnClickListener { webView.evaluateJavascript("window.__bsPick && __bsPick.child()", null) }
        }
        val arrows = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(parentButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f))
            addView(childButton, LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = (8 * density).toInt()
            })
        }
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val pad = (20 * density).toInt()
            setPadding(pad, pad / 2, pad, 0)
            addView(text)
            addView(arrows, LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT).apply {
                topMargin = (16 * density).toInt()
            })
        }
        checkText = text
        checkChildButton = childButton
        updateCheck(p)
        checkDialog = MaterialAlertDialogBuilder(this)
            .setTitle("Check")
            .setView(content)
            .setNeutralButton("Copy") { _, _ -> Exporter.copy(this, "Element", checkText?.text?.toString().orEmpty()) }
            .setPositiveButton("Close", null)
            .setOnDismissListener { checkDialog = null; checkText = null; checkChildButton = null }
            .show()
    }

    private fun updateCheck(p: JSONObject) {
        checkText?.text = checkSummary(p)
        checkChildButton?.isEnabled = p.optInt("children") > 0
    }

    private fun setUpH6Buttons() {
        findViewById<Button>(R.id.btn_collect_h6).setOnClickListener { collectH6() }
        findViewById<Button>(R.id.btn_export_h6).setOnClickListener {
            if (h6.items.isEmpty()) status.text = "No H6 titles to export yet."
            else saveH6File.launch("h6-titles-${SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US).format(Date())}.csv")
        }
        findViewById<Button>(R.id.btn_clear_h6).setOnClickListener {
            if (h6.items.isEmpty()) return@setOnClickListener
            MaterialAlertDialogBuilder(this)
                .setMessage("Clear all ${h6.items.size} collected H6 titles?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Clear") { _, _ -> h6.clear(); render() }
                .show()
        }
    }

    /** Re-scrape the page as it is now and append any new H6 titles to the list. */
    private fun collectH6() {
        if (scraper.currentUrl == null) {
            Toast.makeText(this, "Open a page first, then tap Collect H6", Toast.LENGTH_SHORT).show()
            return
        }
        collectH6AfterScrape = true
        rescrape()
    }

    private fun showExportMenu(anchor: View) {
        val r = result ?: return
        val popup = PopupMenu(this, anchor)
        popup.menu.add(0, 0, 0, "Share as JSON")
        popup.menu.add(0, 1, 1, "Share as CSV")
        popup.menu.add(0, 2, 2, "Copy this tab")
        popup.setOnMenuItemClickListener { item ->
            when (item.itemId) {
                0 -> Exporter.shareJson(this, r)
                1 -> Exporter.shareCsv(this, r)
                2 -> {
                    Exporter.copy(this, r.title, resultText.text.toString())
                    Toast.makeText(this, "Copied", Toast.LENGTH_SHORT).show()
                }
            }
            true
        }
        popup.show()
    }

    private fun handleIntent(intent: Intent?) {
        when {
            intent == null -> Unit
            intent.action == Intent.ACTION_SEND -> {
                val shared = intent.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
                val url = URL_REGEX.find(shared)?.value
                if (url != null) {
                    urlInput.setText(url)
                    startScrape(url)
                } else {
                    status.text = "No link found in what was shared."
                }
            }
            intent.getBooleanExtra(EXTRA_SCRAPE_CHROME, false) -> scrapeChromePage()
        }
    }

    private fun scrapeInput() {
        val raw = urlInput.text?.toString().orEmpty().trim()
        val url = when {
            raw.isEmpty() -> null
            raw.startsWith("http://") || raw.startsWith("https://") -> raw
            else -> CurrentPage.normalize(raw)
        }
        if (url == null) {
            status.text = "Enter a web address, e.g. https://example.com"
            return
        }
        startScrape(url)
    }

    private fun scrapeChromePage() {
        val url = CurrentPage.url(this)
        when {
            url != null -> { urlInput.setText(url); startScrape(url) }
            !ChromeWatcherService.isEnabled(this) ->
                status.text = "Chrome tracking is off. Turn it on in Settings, or use Share › BrowserScrape from Chrome."
            else -> status.text = "Open a page in Chrome first, then come back (or use the Quick Settings tile)."
        }
    }

    private fun startScrape(url: String) {
        hideKeyboard()
        setBusy(true)
        status.text = "Loading $url"
        scraper.load(url, selector(), ::onScraped)
    }

    private fun rescrape() {
        setBusy(true)
        scraper.scrapeCurrent(selector(), ::onScraped)
    }


    private fun onScraped(r: Result<JSONObject>) {
        setBusy(false)
        autoClickLoadDone?.let { done -> autoClickLoadDone = null; webView.post(done) }
        rescrapeButton.isEnabled = true
        val merging = mergeImagesOnNextResult
        val collecting = collectH6AfterScrape
        collectH6AfterScrape = false
        val addSimilar = addSimilarImagesOnNextResult
        addSimilarImagesOnNextResult = false
        mergeImagesOnNextResult = false
        val autoLoad = autoLoadPending
        if (autoLoadPending) {
            autoLoadPending = false
            if (autoRunning) autoHandler.postDelayed(::autoStep, 300)
        }
        if (autoLoad && autoRunning) autoCheckChanged(r.getOrNull())
        r.onSuccess { json ->
            json.put("realBrowser", BrowserSpoof.realBrowser(webView))
            if (project.useDesktopSite) json.put("spoofBrowser", "Google Chrome ${BrowserSpoof.CHROME_FULL} (Windows, desktop site)")
            else if (AppSettings.spoofChrome(this)) json.put("spoofBrowser", BrowserSpoof.NAME)
            // The project's folder class found a name on this page: use it for images loaded now.
            json.optString("folderName").takeIf { it.isNotBlank() && it != "null" }?.let { currentFolderName = it }
            imageAdapter.currentFolder = currentFolderName
            videoAdapter.currentFolder = currentFolderName
            json.put("folderName", currentFolderName ?: JSONObject.NULL)
            val res = ScrapeResult(json)
            result = res
            exportButton.isEnabled = true
            val effective = effectiveTab()
            if (merging && AppSettings.loadBoth(this) && !addSimilar) {
                // Project setting: every Load fills both the Images and the Video list.
                val before = imageAdapter.itemCount
                imageAdapter.merge(res.imageList(), res.url)
                val newImages = (imageAdapter.itemCount - before).coerceAtLeast(0)
                loadProjectVideos(res)
                status.text = "$newImages new images · ${status.text}"
                render()
                return@onSuccess
            }
            if (merging && effective == ScrapeResult.Tab.VIDEO) {
                // Load on the Video tab collects videos only; the Images tab keeps its list.
                loadProjectVideos(res)
                render()
                return@onSuccess
            }
            val social = when (effective) {
                ScrapeResult.Tab.X_VIDEO -> xVideos
                ScrapeResult.Tab.IG_VIDEO -> igVideos
                ScrapeResult.Tab.TT_VIDEO -> ttVideos
                else -> null
            }
            if (merging && social != null) {
                social.load(res)
                render()
                return@onSuccess
            }
            if (merging) imageAdapter.merge(res.imageList(), res.url)
            else imageAdapter.submit(res.imageList(), res.url)
            if (addSimilar) {
                val imgs = res.selectedImages()
                imageAdapter.add(imgs)
                val n = json.optJSONArray("selected")?.length() ?: 0
                Toast.makeText(this, "Found $n similar" + if (imgs.isNotEmpty()) ", ${imgs.size} images added" else "", Toast.LENGTH_SHORT).show()
                showTab(if (imgs.isNotEmpty()) ScrapeResult.Tab.IMAGES else ScrapeResult.Tab.SELECTED)
                return@onSuccess
            }
            if (collecting) {
                val found = res.h6Titles()
                val added = h6.add(found, res.url, json.optString("scrapedAt"))
                status.text = "Found ${found.size} H6 titles, added $added new (${h6.items.size} total)."
                showTab(ScrapeResult.Tab.H6_LIST)
                return@onSuccess
            }
            status.text = "Scraped: ${res.title.ifBlank { res.url }}"
            val hasSelector = !json.isNull("selected") || json.optString("selectorError").let { it.isNotBlank() && it != "null" }
            showTab(if (hasSelector) ScrapeResult.Tab.SELECTED else currentTab() ?: ScrapeResult.Tab.SUMMARY)
        }.onFailure { e ->
            status.text = e.message ?: "Scrape failed"
            if (projectMode) Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
        }
    }

    /** Adds the page's videos to this project's video list: X, Instagram or plain .mp4. */
    private fun loadProjectVideos(res: ScrapeResult) {
        when {
            project.isX -> xVideos.load(res)
            project.isInstagram -> igVideos.load(res)
            project.isTikTok -> ttVideos.load(res)
            else -> {
                videoAdapter.referer = res.url
                val added = videoAdapter.merge(res.videoList())
                status.text = "Found ${res.videoList().size} videos, $added new"
            }
        }
    }

    // ---- Autoswiper ----

    private fun showAutoswipePrompt() {
        if (scraper.currentUrl == null) {
            Toast.makeText(this, "Open a page first", Toast.LENGTH_SHORT).show()
            return
        }
        val view = layoutInflater.inflate(R.layout.dialog_autoswipe, null)
        val horizontal = view.findViewById<android.widget.RadioGroup>(R.id.auto_direction)
        val vertical = view.findViewById<android.widget.RadioGroup>(R.id.auto_direction_v)
        // Two rows of radio buttons act as one group.
        horizontal.setOnCheckedChangeListener { _, id -> if (id != -1) vertical.clearCheck() }
        vertical.setOnCheckedChangeListener { _, id -> if (id != -1) horizontal.clearCheck() }
        val forward = AppSettings.autoswipeForward(this)
        if (AppSettings.autoswipeVertical(this)) vertical.check(if (forward) R.id.auto_down else R.id.auto_up)
        else horizontal.check(if (forward) R.id.auto_right else R.id.auto_left)
        val labels = resources.getStringArray(R.array.autoswipe_delay_labels)
        val values = resources.getStringArray(R.array.autoswipe_delay_values).map { it.toLong() }
        val speed = view.findViewById<android.widget.Spinner>(R.id.auto_speed)
        speed.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, labels)
        speed.setSelection(values.indexOf(AppSettings.autoswipeDelayMs(this)).coerceAtLeast(0))
        val stopValues = resources.getStringArray(R.array.autoswipe_stop_values).map { it.toInt() }
        val stop = view.findViewById<android.widget.Spinner>(R.id.auto_stop)
        stop.adapter = android.widget.ArrayAdapter(this, android.R.layout.simple_spinner_dropdown_item, resources.getStringArray(R.array.autoswipe_stop_labels))
        stop.setSelection(stopValues.indexOf(AppSettings.autoswipeStopAfter(this)).coerceAtLeast(0))
        val load = view.findViewById<com.google.android.material.materialswitch.MaterialSwitch>(R.id.auto_load)
        load.isChecked = AppSettings.autoswipeLoad(this)
        MaterialAlertDialogBuilder(this)
            .setTitle("Autoswiper")
            .setView(view)
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Start") { _, _ ->
                val v = vertical.checkedRadioButtonId != -1
                val fwd = if (v) vertical.checkedRadioButtonId == R.id.auto_down else horizontal.checkedRadioButtonId != R.id.auto_left
                val delay = values.getOrElse(speed.selectedItemPosition) { 1500L }
                AppSettings.saveAutoswipe(this, v, fwd, delay, load.isChecked, stopValues.getOrElse(stop.selectedItemPosition) { 5 })
                autoVertical = v; autoNext = fwd; autoDelayMs = delay; autoLoadBetween = load.isChecked
                setAutoswipe(true)
            }
            .show()
    }

    private fun setAutoswipe(on: Boolean) {
        if (on && scraper.currentUrl == null) {
            Toast.makeText(this, "Open a page first", Toast.LENGTH_SHORT).show()
            return
        }
        autoRunning = on
        autoHandler.removeCallbacksAndMessages(null)
        autoLastFingerprint = null
        autoUnchanged = 0
        autoLoadMoreClicks = 0
        if (!on) autoLoadPending = false
        findViewById<android.widget.ImageButton?>(R.id.btn_autoswipe)?.apply {
            setImageResource(if (on) R.drawable.ic_stop else R.drawable.ic_autoswipe)
            contentDescription = if (on) "Stop the autoswiper" else "Autoswiper"
            imageTintList = android.content.res.ColorStateList.valueOf(com.google.android.material.color.MaterialColors.getColor(
                this, if (on) com.google.android.material.R.attr.colorPrimary else com.google.android.material.R.attr.colorOnSurfaceVariant))
        }
        if (on) {
            if (pickMode) setPickMode(false)
            if (panel == Panel.FULL) setPanel(Panel.NORMAL)
            if (!projectMode && !pageVisible) setPageVisible(true)
            webView.post(::autoStep)
        }
    }

    /**
     * Counts autoswiper Loads in a row where the page looked the same (same address, folder name,
     * images and videos) and stops after the number set in Settings. A failed Load counts as unchanged.
     */
    private fun autoCheckChanged(json: JSONObject?) {
        val fp = json?.let { j ->
            fun srcs(key: String) = j.optJSONArray(key)?.let { a -> (0 until a.length()).map { a.optJSONObject(it)?.optString("src") } }
            listOf(j.optString("url"), j.optString("folderName"), srcs("images"), srcs("videos")).hashCode()
        }
        autoCheckFingerprint(fp)
    }

    /** [fp] is a summary of what the page shows now, or null if it couldn't be read (counts as unchanged). */
    private fun autoCheckFingerprint(fp: Int?) {
        if (fp != null && fp != autoLastFingerprint) {
            autoUnchanged = 0
            autoLoadMoreClicks = 0
            autoLastFingerprint = fp
            return
        }
        autoUnchanged++
        val limit = AppSettings.autoswipeStopAfter(this)
        if (limit !in 1..autoUnchanged) return
        fun stop() {
            setAutoswipe(false)
            status.text = "Autoswiper stopped: nothing changed after $limit swipe${if (limit == 1) "" else "s"}"
            Toast.makeText(this, status.text, Toast.LENGTH_LONG).show()
        }
        // Up/down: the end of a list often has a "Load more" button. Click it and try again,
        // at most a few times in a row if clicking it doesn't bring anything new.
        if (!autoVertical || autoLoadMoreClicks >= MAX_LOAD_MORE_CLICKS) { stop(); return }
        autoHandler.removeCallbacksAndMessages(null) // hold the next round until we know
        webView.evaluateJavascript(loadMoreScript) { raw ->
            val clicked = runCatching { org.json.JSONTokener(raw).nextValue() as? String }.getOrNull().orEmpty()
            if (!autoRunning) return@evaluateJavascript
            if (clicked.isBlank()) { stop(); return@evaluateJavascript }
            autoLoadMoreClicks++
            autoUnchanged = 0
            status.text = "Autoswiper: clicked “$clicked”, trying again"
            autoHandler.postDelayed(::autoStep, autoDelayMs + 1000)
        }
    }

    /**
     * One round: swipe, wait the chosen time, then Load (the next round starts when Load finishes).
     * Without loading, it checks whether the page moved and goes again.
     */
    private fun autoStep() {
        if (!autoRunning) return
        swipePage(autoNext)
        autoHandler.postDelayed({
            if (!autoRunning) return@postDelayed
            if (!autoLoadBetween) {
                webView.evaluateJavascript(PAGE_FINGERPRINT_JS) { raw ->
                    if (!autoRunning) return@evaluateJavascript
                    autoHandler.postDelayed(::autoStep, 50)
                    autoCheckFingerprint(raw?.takeIf { it != "null" }?.hashCode())
                }
                return@postDelayed
            }
            autoLoadPending = true
            mergeImagesOnNextResult = true
            setBusy(true)
            scraper.scrapeCurrent(selector(), ::onScraped)
        }, SWIPE_MS + autoDelayMs)
    }

    /** A real finger swipe across the middle of the page, so the site's own swipe handling runs. */
    private fun swipePage(next: Boolean) {
        val w = webView.width.toFloat(); val h = webView.height.toFloat()
        if (w < 50 || h < 50) return
        // Vertical (Settings): "next" is a finger swipe up, which moves to the content below.
        val vertical = autoVertical
        val size = if (vertical) h else w
        val fromX = if (next) size * 0.85f else size * 0.15f
        val toX = if (next) size * 0.15f else size * 0.85f
        val down = android.os.SystemClock.uptimeMillis()
        fun send(action: Int, pos: Float) {
            val x = if (vertical) w / 2 else pos
            val y = if (vertical) pos else h / 2
            val ev = android.view.MotionEvent.obtain(down, android.os.SystemClock.uptimeMillis(), action, x, y, 0)
            ev.source = android.view.InputDevice.SOURCE_TOUCHSCREEN
            webView.dispatchTouchEvent(ev)
            ev.recycle()
        }
        send(android.view.MotionEvent.ACTION_DOWN, fromX)
        val steps = 12
        for (i in 1..steps) {
            swipeHandler.postDelayed({
                val x = fromX + (toX - fromX) * i / steps
                send(android.view.MotionEvent.ACTION_MOVE, x)
                if (i == steps) send(android.view.MotionEvent.ACTION_UP, x)
            }, SWIPE_MS * i / steps)
        }
    }

    private fun setFolderName(name: String?) {
        currentFolderName = name
        imageAdapter.currentFolder = name
        videoAdapter.currentFolder = name
        xVideos.tab.adapter.currentFolder = name
        igVideos.tab.adapter.currentFolder = name
        ttVideos.tab.adapter.currentFolder = name
        result?.json?.put("folderName", name ?: JSONObject.NULL)
        if (currentTab() == ScrapeResult.Tab.SUMMARY) render()
    }


    /**
     * The tab's real content: in an X project the Video tab is the X video list, in an Instagram
     * project the Instagram video list.
     */
    private fun effectiveTab(): ScrapeResult.Tab? = currentTab().let { t ->
        when {
            t != ScrapeResult.Tab.VIDEO -> t
            project.isX -> ScrapeResult.Tab.X_VIDEO
            project.isInstagram -> ScrapeResult.Tab.IG_VIDEO
            project.isTikTok -> ScrapeResult.Tab.TT_VIDEO
            else -> t
        }
    }

    private fun currentTab(): ScrapeResult.Tab? =
        tabs.getTabAt(tabs.selectedTabPosition)?.tag as? ScrapeResult.Tab

    /** Selects [tab] if it is shown; otherwise just refreshes the current one. */
    private fun showTab(tab: ScrapeResult.Tab) {
        val t = (0 until tabs.tabCount).map { tabs.getTabAt(it)!! }.firstOrNull { it.tag == tab }
        if (t == null || t.isSelected) render() else t.select()
    }

    private fun render() {
        val tab = effectiveTab() ?: ScrapeResult.Tab.SUMMARY
        val showImages = tab == ScrapeResult.Tab.IMAGES && (result != null || imageAdapter.itemCount > 0)
        val showVideos = tab == ScrapeResult.Tab.VIDEO || tab == ScrapeResult.Tab.X_VIDEO || tab == ScrapeResult.Tab.IG_VIDEO || tab == ScrapeResult.Tab.TT_VIDEO
        imagePanel.visibility = if (showImages) View.VISIBLE else View.GONE
        videoTab.panel.visibility = if (tab == ScrapeResult.Tab.VIDEO) View.VISIBLE else View.GONE
        xVideos.tab.panel.visibility = if (tab == ScrapeResult.Tab.X_VIDEO) View.VISIBLE else View.GONE
        igVideos.tab.panel.visibility = if (tab == ScrapeResult.Tab.IG_VIDEO) View.VISIBLE else View.GONE
        ttVideos.tab.panel.visibility = if (tab == ScrapeResult.Tab.TT_VIDEO) View.VISIBLE else View.GONE
        textScroll.visibility = if (showImages || showVideos) View.GONE else View.VISIBLE
        if (showVideos) return
        if (tab == ScrapeResult.Tab.H6_LIST) {
            resultText.text = h6.display()
            return
        }
        val r = result ?: run { resultText.setText(R.string.empty_state); return }
        resultText.text = r.format(tab)
    }

    private fun selector(): String? =
        if (projectMode || !AppSettings.showSelector(this)) null
        else selectorInput.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.INVISIBLE
    }

    private fun setPageVisible(@Suppress("UNUSED_PARAMETER") visible: Boolean) {
        pageVisible = true // always shown
        layoutPanels()
        togglePageButton.setText(R.string.hide_page)
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(urlInput.windowToken, 0)
    }

    override fun onPause() {
        super.onPause()
        if (autoRunning) setAutoswipe(false)
        if (autoClicker.state == AutoClicker.State.STOP) autoClicker.stop()
    }

    override fun onDestroy() {
        scraper.cancel()
        imageAdapter.shutdown()
        videoAdapter.shutdown()
        xVideos.tab.adapter.shutdown()
        igVideos.tab.adapter.shutdown()
        ttVideos.tab.adapter.shutdown()
        downloader.shutdown()
        renamer.shutdown()
        super.onDestroy()
    }

    companion object {
        private const val MAX_LOAD_MORE_CLICKS = 3
        const val EXTRA_SCRAPE_CHROME = "scrape_chrome"
        private const val SWIPE_MS = 280L
        /** What the page shows, for the autoswiper without loading: address, scroll position and images on screen. */
        private const val PAGE_FINGERPRINT_JS = "(function(){var e=document.scrollingElement||document.body;" +
            "var s=[];for(var i=0;i<document.images.length&&s.length<40;i++){var m=document.images[i],r=m.getBoundingClientRect();" +
            "if(r.bottom>0&&r.right>0&&r.top<innerHeight&&r.left<innerWidth&&r.width>40)s.push(m.currentSrc||m.src);}" +
            "return JSON.stringify([location.href,scrollX,scrollY,e?e.scrollHeight:0,s]);})()"
        private val URL_REGEX = Regex("""https?://\S+""")
    }
}
