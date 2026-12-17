package com.browserscrape.app

import android.accessibilityservice.AccessibilityService
import android.content.Context
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent

/**
 * Optional accessibility service. It only listens to Chrome (see accessibility_config.xml)
 * and only reads the address bar, so the app always knows which page is open.
 */
class ChromeWatcherService : AccessibilityService() {

    override fun onAccessibilityEvent(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString() ?: return
        if (pkg !in CHROME_PACKAGES) return
        val root = rootInActiveWindow ?: return
        val bar = root.findAccessibilityNodeInfosByViewId("$pkg:id/url_bar").firstOrNull() ?: return
        if (bar.isFocused) return // the user is typing; not a loaded page yet
        val url = bar.text?.toString()?.let(CurrentPage::normalize) ?: return
        if (url != lastUrl) {
            lastUrl = url
            CurrentPage.save(this, url)
        }
    }

    override fun onInterrupt() = Unit

    private var lastUrl: String? = null

    companion object {
        val CHROME_PACKAGES = setOf(
            "com.android.chrome", "com.chrome.beta", "com.chrome.dev", "com.chrome.canary"
        )

        fun isEnabled(context: Context): Boolean {
            val enabled = Settings.Secure.getString(
                context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabled.split(':').any {
                it.equals("${context.packageName}/${ChromeWatcherService::class.java.name}", true) ||
                    it.equals("${context.packageName}/.ChromeWatcherService", true)
            }
        }
    }
}
