package com.browserscrape.app

import android.annotation.SuppressLint
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import org.json.JSONObject

/**
 * Loads a page in a WebView (so JavaScript-rendered content is included),
 * waits for it to settle, then runs assets/extract.js and returns the result.
 */
@SuppressLint("SetJavaScriptEnabled")
class WebScraper(private val webView: WebView, private val onProgress: (String) -> Unit) {

    private val handler = Handler(Looper.getMainLooper())
    private val script: String = webView.context.assets.open("extract.js").bufferedReader().use { it.readText() }
    private var callback: ((Result<JSONObject>) -> Unit)? = null
    private var selector: String? = null

    /** (hosts, script) run as a page on those hosts starts loading, when the WebView can't add document-start scripts. */
    val pageStartScripts = mutableListOf<Pair<List<String>, String>>()

    private val extractRunnable = Runnable { extract() }
    private val timeoutRunnable = Runnable {
        onProgress("Page is still loading after ${TIMEOUT_MS / 1000}s; scraping what has loaded…")
        extract()
    }

    init {
        webView.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
        }
        CookieManager.getInstance().setAcceptCookie(true)
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true)
        webView.webViewClient = object : WebViewClient() {
            override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
                val host = android.net.Uri.parse(url).host.orEmpty()
                pageStartScripts.forEach { (hosts, js) ->
                    if (hosts.any { host == it || host.endsWith(".$it") }) view.evaluateJavascript(js, null)
                }
                if (callback != null) onProgress("Loading $url")
            }

            override fun onPageFinished(view: WebView, url: String) {
                onPageLoaded?.invoke()
                if (callback == null) return
                onProgress("Loaded, letting scripts finish…")
                // onPageFinished can fire several times (redirects, frames): debounce.
                handler.removeCallbacks(extractRunnable)
                handler.postDelayed(extractRunnable, SETTLE_MS)
            }

            /**
             * Sites like TikTok send taps to their app (intent:// or tiktok:// / snssdk… links), which a
             * WebView can't open and shows as ERR_UNKNOWN_URL_SCHEME. Those are dropped so the page stays,
             * or replaced by the web address the link offers as a fallback.
             */
            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
                val url = request.url
                val scheme = url.scheme?.lowercase().orEmpty()
                if (scheme in WEB_SCHEMES) return false
                val fallback = if (scheme == "intent") runCatching {
                    android.content.Intent.parseUri(url.toString(), android.content.Intent.URI_INTENT_SCHEME)
                        .getStringExtra("browser_fallback_url")
                }.getOrNull()?.takeIf { it.startsWith("http://") || it.startsWith("https://") } else null
                if (fallback != null && request.isForMainFrame) view.loadUrl(fallback)
                else if (request.hasGesture()) onProgress("Skipped a link to an app ($scheme:) and stayed on the page")
                return true
            }

            override fun onReceivedError(view: WebView, request: WebResourceRequest, error: WebResourceError) {
                if (request.isForMainFrame && callback != null) {
                    finish(Result.failure(Exception("Could not load page: ${error.description}")))
                }
            }
        }
    }

    val currentUrl: String? get() = webView.url

    /** Selectors of page areas whose images are left out (the active project's blocked areas). */
    var blockedAreas: List<String> = emptyList()

    /** The active project's filter words: images inside elements named like these are left out. */
    var filterWords: List<String> = emptyList()

    /** Class names whose element's text becomes the folder name (the project's chosen folder class), or null. */
    var folderClasses: List<String> = emptyList()
    /** Instagram features (Instagram tab, story photos in Images) only in Instagram projects. */
    var instagram: Boolean = false

    /** Called whenever a page in the WebView finishes loading (used to re-arm pick mode). */
    var onPageLoaded: (() -> Unit)? = null

    /** Load [url] and scrape it once it has finished loading. */
    fun load(url: String, selector: String?, cb: (Result<JSONObject>) -> Unit) {
        cancel()
        this.selector = selector
        callback = cb
        handler.postDelayed(timeoutRunnable, TIMEOUT_MS)
        webView.loadUrl(url)
    }

    /** Scrape whatever the WebView is showing right now (after the user scrolled, signed in, etc.). */
    fun scrapeCurrent(selector: String?, cb: (Result<JSONObject>) -> Unit) {
        cancel()
        this.selector = selector
        callback = cb
        extract()
    }

    fun cancel() {
        handler.removeCallbacks(extractRunnable)
        handler.removeCallbacks(timeoutRunnable)
        callback = null
    }

    private fun extract() {
        handler.removeCallbacks(extractRunnable)
        handler.removeCallbacks(timeoutRunnable)
        if (callback == null) return
        onProgress("Extracting data…")
        val selectorLiteral = selector?.takeIf { it.isNotBlank() }?.let { JSONObject.quote(it) } ?: "null"
        val areas = org.json.JSONArray(blockedAreas).toString()
        webView.evaluateJavascript(script.replace("__SELECTOR__", selectorLiteral).replace("__BLOCKED_AREAS__", areas)
            .replace("__FILTER_WORDS__", org.json.JSONArray(filterWords).toString())
            .replace("__FOLDER_CLASS__", if (folderClasses.isEmpty()) "null" else org.json.JSONArray(folderClasses).toString())
            .replace("__INSTAGRAM__", instagram.toString())) { raw ->
            val result = runCatching {
                if (raw == null || raw == "null") error("The page returned no data")
                JSONObject(raw)
            }
            finish(result)
        }
    }

    private fun finish(result: Result<JSONObject>) {
        val cb = callback ?: return
        cancel()
        cb(result)
    }

    companion object {
        private val WEB_SCHEMES = setOf("http", "https", "about", "data", "blob", "javascript")
        private const val SETTLE_MS = 1500L
        private const val TIMEOUT_MS = 30_000L
    }
}
