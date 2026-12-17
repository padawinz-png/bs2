package com.browserscrape.app

import android.webkit.WebView
import androidx.webkit.UserAgentMetadata
import androidx.webkit.WebSettingsCompat
import androidx.webkit.WebViewFeature

/**
 * Makes the in-app browser identify as regular Google Chrome for Android instead of an app WebView:
 * the user agent string and the client-hint brands sites read from navigator.userAgentData.
 */
object BrowserSpoof {
    /** Current stable Chrome for Android (159.0.8154.107, released Dec 15 2026). */
    const val CHROME_MAJOR = "159"
    const val CHROME_FULL = "159.0.8154.107"
    const val NAME = "Google Chrome $CHROME_FULL (Android)"

    /** Chrome's reduced user agent: Android version and device are frozen, minor version zeroed. */
    const val USER_AGENT =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/$CHROME_MAJOR.0.0.0 Mobile Safari/537.36"

    fun apply(webView: WebView) {
        webView.settings.userAgentString = USER_AGENT
        if (WebViewFeature.isFeatureSupported(WebViewFeature.USER_AGENT_METADATA)) {
            val brands = listOf(
                UserAgentMetadata.BrandVersion.Builder().setBrand("Google Chrome").setMajorVersion(CHROME_MAJOR).setFullVersion(CHROME_FULL).build(),
                UserAgentMetadata.BrandVersion.Builder().setBrand("Chromium").setMajorVersion(CHROME_MAJOR).setFullVersion(CHROME_FULL).build(),
                UserAgentMetadata.BrandVersion.Builder().setBrand("Not_A Brand").setMajorVersion("24").setFullVersion("24.0.0.0").build(),
            )
            val metadata = UserAgentMetadata.Builder()
                .setBrandVersionList(brands)
                .setFullVersion(CHROME_FULL)
                .setPlatform("Android")
                .setMobile(true)
                .build()
            runCatching { WebSettingsCompat.setUserAgentMetadata(webView.settings, metadata) }
        }
    }

    /** The real engine, e.g. "Android System WebView 159.0.8154.107". */
    fun realBrowser(webView: WebView): String {
        val pkg = WebView.getCurrentWebViewPackage() ?: return "Android WebView"
        val ctx = webView.context
        val name = runCatching { ctx.packageManager.getApplicationLabel(pkg.applicationInfo!!).toString() }.getOrNull() ?: pkg.packageName
        return "$name ${pkg.versionName}"
    }
}
