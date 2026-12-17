package com.browserscrape.app

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.View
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
import androidx.recyclerview.widget.LinearLayoutManager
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
    private lateinit var h6Row: View
    private lateinit var imagePanel: View
    private lateinit var imageList: RecyclerView

    private lateinit var scraper: WebScraper
    private lateinit var h6: H6Collector
    private lateinit var imageAdapter: ImageAdapter
    private lateinit var downloader: ImageDownloader
    private lateinit var project: Project
    private lateinit var projectButton: Button
    private lateinit var imageCount: TextView
    private lateinit var selectAllButton: Button
    private lateinit var downloadSelectedButton: Button

    private var result: ScrapeResult? = null
    private var pageVisible = false
    private var collectH6AfterScrape = false
    private var pendingDownload: (() -> Unit)? = null
    private var shownTabs: List<ScrapeResult.Tab> = emptyList()
    private var expanded = false

    private val storagePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { ok ->
        val action = pendingDownload
        pendingDownload = null
        if (ok) action?.invoke() else status.text = "Storage permission is needed to save downloads on this Android version."
    }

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
        h6Row = findViewById(R.id.h6_row)
        imagePanel = findViewById(R.id.image_panel)
        imageList = findViewById(R.id.image_list)

        scraper = WebScraper(webView) { msg -> status.text = msg }
        h6 = H6Collector(this)
        project = ProjectStore.active(this)
        projectButton = findViewById(R.id.btn_project)
        projectButton.setOnClickListener { showProjectMenu(it) }
        setUpImages()
        findViewById<View>(R.id.btn_expand).setOnClickListener { setExpanded(!expanded) }
        webView.webChromeClient = object : android.webkit.WebChromeClient() {
            override fun onReceivedIcon(view: WebView, icon: android.graphics.Bitmap) = saveFavicon(view.url, icon)
        }

        tabs.addOnTabSelectedListener(object : TabLayout.OnTabSelectedListener {
            override fun onTabSelected(tab: TabLayout.Tab) = render()
            override fun onTabUnselected(tab: TabLayout.Tab) = Unit
            override fun onTabReselected(tab: TabLayout.Tab) = Unit
        })

        findViewById<View>(R.id.btn_settings).setOnClickListener {
            startActivity(Intent(this, SettingsActivity::class.java))
        }
        findViewById<Button>(R.id.btn_scrape).setOnClickListener { scrapeInput() }
        urlInput.setOnEditorActionListener { _, id, _ ->
            if (id == EditorInfo.IME_ACTION_GO) { scrapeInput(); true } else false
        }
        findViewById<Button>(R.id.btn_chrome).apply {
            if (BuildConfig.CHROME_TRACKING) setOnClickListener { scrapeChromePage() } else visibility = View.GONE
        }
        rescrapeButton.setOnClickListener { rescrape() }
        togglePageButton.setOnClickListener { setPageVisible(!pageVisible) }
        exportButton.setOnClickListener { showExportMenu(it) }
        setUpH6Buttons()

        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (expanded) setExpanded(false)
                else if ((pageVisible || projectMode) && webView.canGoBack()) webView.goBack()
                else if (pageVisible && !projectMode) setPageVisible(false)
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
        applySettings()
        reloadProject()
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
        imageAdapter.setFilter(ImageAdapter.Filter(project.blockedImages, project.minBytes, project.minPixels))
        if (project.id != previousId) openProjectSite()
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

    /** Full-screen bottom panel: hides everything above the tabs (the page keeps loading in the background). */
    private fun setExpanded(on: Boolean) {
        expanded = on
        findViewById<android.widget.ImageButton>(R.id.btn_expand).apply {
            setImageResource(if (on) R.drawable.ic_expand_more else R.drawable.ic_expand_less)
            contentDescription = if (on) "Exit full screen" else "Expand to full screen"
        }
        if (on) {
            listOf(R.id.project_row, R.id.url_row, R.id.action_row, R.id.selector_layout, R.id.h6_row, R.id.status)
                .forEach { findViewById<View>(it).visibility = View.GONE }
            webView.layoutParams = (webView.layoutParams as LinearLayout.LayoutParams).apply { height = 1 }
            webView.visibility = View.INVISIBLE
        } else {
            findViewById<View>(R.id.project_row).visibility = View.VISIBLE
            applySettings()
            applyProjectMode()
        }
    }

    private fun applyProjectMode() {
        if (expanded) return
        val full = if (projectMode) View.GONE else View.VISIBLE
        findViewById<View>(R.id.url_row).visibility = full
        findViewById<View>(R.id.action_row).visibility = full
        status.visibility = full
        selectorLayout.visibility = if (!projectMode && AppSettings.showSelector(this)) View.VISIBLE else View.GONE
        setPageVisible(projectMode || pageVisible)
    }

    private fun openProjectSite() {
        val url = project.baseUrl
        urlInput.setText(url)
        if (url.isNotBlank()) startScrape(url)
    }

    private fun showProjectMenu(anchor: View) {
        val projects = ProjectStore.all(this)
        val popup = PopupMenu(this, anchor)
        projects.forEachIndexed { i, p ->
            popup.menu.add(0, i, i, if (p.id == project.id) "${p.name}  ✓" else p.name)
                .setIcon(ProjectIcons.drawable(this, p.id, 24))
        }
        if (Build.VERSION.SDK_INT >= 29) popup.setForceShowIcon(true)
        val newId = projects.size
        val editId = projects.size + 1
        popup.menu.add(1, newId, newId, "+  New project…")
        popup.menu.add(1, editId, editId, "✎  Edit “${project.name}”…")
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
        if (expanded) { applyTabs(); return }
        selectorLayout.visibility = if (!projectMode && AppSettings.showSelector(this)) View.VISIBLE else View.GONE
        h6Row.visibility = if (AppSettings.h6Enabled(this)) View.VISIBLE else View.GONE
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
        imageCount = findViewById(R.id.image_count)
        selectAllButton = findViewById(R.id.btn_select_all)
        downloadSelectedButton = findViewById(R.id.btn_download_selected)
        val sortButton = findViewById<Button>(R.id.btn_sort_images)
        findViewById<Button>(R.id.btn_load_images).setOnClickListener {
            if (scraper.currentUrl == null) Toast.makeText(this, "Open a page first", Toast.LENGTH_SHORT).show() else rescrape()
        }
        downloader = ImageDownloader(this, webView.settings.userAgentString)
        imageAdapter = ImageAdapter(
            this, webView.settings.userAgentString,
            onDownload = { downloadImages(listOf(it)) },
            onBlock = { blockImage(it) },
            onChanged = { updateImageHeader() },
        )
        imageList.layoutManager = LinearLayoutManager(this)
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
        selectAllButton.setOnClickListener { imageAdapter.selectAll(!imageAdapter.allVisibleSelected) }
        downloadSelectedButton.setOnClickListener { downloadImages(imageAdapter.selected) }
        findViewById<Button>(R.id.btn_download_all).setOnClickListener {
            val all = imageAdapter.visible
            if (all.isEmpty()) return@setOnClickListener
            MaterialAlertDialogBuilder(this)
                .setMessage("Download all ${all.size} shown images to ${project.folderDescription}?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Download") { _, _ -> downloadImages(all) }
                .show()
        }
    }

    private fun updateImageHeader() {
        imageCount.text = imageAdapter.summary()
        val n = imageAdapter.selected.size
        downloadSelectedButton.isEnabled = n > 0
        downloadSelectedButton.text = if (n > 0) "Download selected ($n)" else "Download selected"
        selectAllButton.text = if (imageAdapter.allVisibleSelected) "Select none" else "Select all"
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
        downloader.download(
            list, project, imageAdapter.referer, imageAdapter::mimeOf,
            onStatus = { status.text = it },
            onDone = { ok, failed ->
                val where = project.folderDescription
                status.text = when {
                    project.downloadFolderUri == null && failed == 0 -> "Downloading $ok image${if (ok == 1) "" else "s"} to $where"
                    failed == 0 -> "Saved $ok image${if (ok == 1) "" else "s"} to $where"
                    else -> "Saved $ok, $failed failed ($where)"
                }
                Toast.makeText(this, status.text, Toast.LENGTH_SHORT).show()
            },
        )
    }

    private fun blockImage(img: ImageAdapter.Image) {
        ProjectStore.block(this, project.id, img.src)
        reloadProject()
        com.google.android.material.snackbar.Snackbar
            .make(imageList, "Image blocked in ${project.name}", com.google.android.material.snackbar.Snackbar.LENGTH_LONG)
            .setAction("Undo") {
                ProjectStore.unblock(this, project.id, listOf(img.src))
                reloadProject()
            }
            .show()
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

    /** Re-scrape the page as it is now and append any new H6 titles to the list. */
    private fun collectH6() {
        if (scraper.currentUrl == null) {
            status.text = "Scrape a page first, then tap Collect H6."
            return
        }
        collectH6AfterScrape = true
        rescrape()
    }

    private fun onScraped(r: Result<JSONObject>) {
        setBusy(false)
        rescrapeButton.isEnabled = true
        val collecting = collectH6AfterScrape
        collectH6AfterScrape = false
        r.onSuccess { json ->
            val res = ScrapeResult(json)
            result = res
            exportButton.isEnabled = true
            imageAdapter.submit(res.imageList(), res.url)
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

    private fun currentTab(): ScrapeResult.Tab? =
        tabs.getTabAt(tabs.selectedTabPosition)?.tag as? ScrapeResult.Tab

    /** Selects [tab] if it is shown; otherwise just refreshes the current one. */
    private fun showTab(tab: ScrapeResult.Tab) {
        val t = (0 until tabs.tabCount).map { tabs.getTabAt(it)!! }.firstOrNull { it.tag == tab }
        if (t == null || t.isSelected) render() else t.select()
    }

    private fun render() {
        val tab = currentTab() ?: ScrapeResult.Tab.SUMMARY
        val showImages = tab == ScrapeResult.Tab.IMAGES && result != null
        imagePanel.visibility = if (showImages) View.VISIBLE else View.GONE
        textScroll.visibility = if (showImages) View.GONE else View.VISIBLE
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

    private fun setPageVisible(visible: Boolean) {
        if (!projectMode) pageVisible = visible
        val density = resources.displayMetrics.density
        webView.layoutParams = (webView.layoutParams as LinearLayout.LayoutParams).apply {
            val share = if (projectMode) 0.55f else 0.45f
            height = if (visible) (resources.displayMetrics.heightPixels * share).toInt() else (1 * density).toInt()
        }
        webView.visibility = if (visible) View.VISIBLE else View.INVISIBLE
        togglePageButton.setText(if (visible) R.string.hide_page else R.string.show_page)
    }

    private fun hideKeyboard() {
        getSystemService(InputMethodManager::class.java)?.hideSoftInputFromWindow(urlInput.windowToken, 0)
    }

    override fun onDestroy() {
        scraper.cancel()
        imageAdapter.shutdown()
        downloader.shutdown()
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SCRAPE_CHROME = "scrape_chrome"
        private val URL_REGEX = Regex("""https?://\S+""")
    }
}
