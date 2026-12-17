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

    private var result: ScrapeResult? = null
    private var pageVisible = false
    private var collectH6AfterScrape = false
    private var pendingDownload: (() -> Unit)? = null
    private var shownTabs: List<ScrapeResult.Tab> = emptyList()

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
        setUpImages()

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
                if (pageVisible && webView.canGoBack()) webView.goBack()
                else if (pageVisible) setPageVisible(false)
                else { isEnabled = false; onBackPressedDispatcher.onBackPressed() }
            }
        })

        if (savedInstanceState == null) {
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
    }

    /** Re-reads Settings: which tabs, the selector field and the H6 buttons are shown. */
    private fun applySettings() {
        selectorLayout.visibility = if (AppSettings.showSelector(this)) View.VISIBLE else View.GONE
        h6Row.visibility = if (AppSettings.h6Enabled(this)) View.VISIBLE else View.GONE

        val wanted = AppSettings.visibleTabs(this)
        if (wanted == shownTabs) return
        val current = currentTab()
        shownTabs = wanted
        tabs.removeAllTabs()
        wanted.forEach { tabs.addTab(tabs.newTab().setText(it.label).setTag(it), false) }
        showTab(if (current != null && current in wanted) current else wanted.first())
    }

    private fun setUpImages() {
        val imageCount = findViewById<TextView>(R.id.image_count)
        val sortButton = findViewById<Button>(R.id.btn_sort_images)
        imageAdapter = ImageAdapter(
            this, webView.settings.userAgentString,
            beforeDownload = { action ->
                val needsPermission = Build.VERSION.SDK_INT < 29 &&
                    checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED
                if (needsPermission) {
                    pendingDownload = action
                    storagePermission.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
                } else action()
            },
            onProgress = { imageCount.text = it },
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
        val showImages = tab == ScrapeResult.Tab.IMAGES && result != null && imageAdapter.itemCount > 0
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
        if (!AppSettings.showSelector(this)) null
        else selectorInput.text?.toString()?.trim()?.takeIf { it.isNotEmpty() }

    private fun setBusy(busy: Boolean) {
        progress.visibility = if (busy) View.VISIBLE else View.INVISIBLE
    }

    private fun setPageVisible(visible: Boolean) {
        pageVisible = visible
        val density = resources.displayMetrics.density
        webView.layoutParams = (webView.layoutParams as LinearLayout.LayoutParams).apply {
            height = if (visible) (resources.displayMetrics.heightPixels * 0.45f).toInt() else (1 * density).toInt()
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
        super.onDestroy()
    }

    companion object {
        const val EXTRA_SCRAPE_CHROME = "scrape_chrome"
        private val URL_REGEX = Regex("""https?://\S+""")
    }
}
