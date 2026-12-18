package com.browserscrape.app

import android.content.Context
import android.content.SharedPreferences
import android.view.View
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import androidx.preference.PreferenceManager

/** User choices from the Settings screen. */
object AppSettings {
    const val SHOW_SELECTOR = "show_selector"
    const val H6_ENABLED = "h6_enabled"
    const val AUTO_CHECK_UPDATES = "auto_check_updates"
    private const val LAST_UPDATE_CHECK = "last_update_check"

    fun prefs(context: Context): SharedPreferences = PreferenceManager.getDefaultSharedPreferences(context)

    fun showSelector(context: Context) = prefs(context).getBoolean(SHOW_SELECTOR, true)
    /** Wait between the autoswiper's swipe and its Load, in milliseconds. */
    fun autoswipeDelayMs(context: Context): Long =
        prefs(context).getString("autoswipe_delay", "1500")?.toLongOrNull() ?: 1500L
    /** Swipes in a row with no change before the autoswiper stops by itself; 0 = never. */
    fun autoswipeStopAfter(context: Context): Int =
        prefs(context).getString("autoswipe_stop_after", "5")?.toIntOrNull() ?: 5
    /** Default list order for Images and video lists: a Sort name, e.g. SIZE_DESC. */
    fun defaultSort(context: Context): String = prefs(context).getString("default_sort", "SIZE_DESC") ?: "SIZE_DESC"
    /** Autoswiper swipes up/down instead of left/right. */
    fun autoswipeVertical(context: Context) = prefs(context).getString("autoswipe_axis", "horizontal") == "vertical"
    fun spoofChrome(context: Context) = prefs(context).getBoolean("spoof_chrome", true)
    fun h6Enabled(context: Context) = prefs(context).getBoolean(H6_ENABLED, true)

    fun tabKey(tab: ScrapeResult.Tab) = "tab_${tab.name}"

    /** Tabs ticked in Settings, minus those whose feature is switched off. Never empty. */
    fun visibleTabs(context: Context): List<ScrapeResult.Tab> {
        val p = prefs(context)
        return ScrapeResult.Tab.entries.filter { tab ->
            tab != ScrapeResult.Tab.X_VIDEO && tab != ScrapeResult.Tab.IG_VIDEO &&
                p.getBoolean(tabKey(tab), true) &&
                (tab != ScrapeResult.Tab.H6_LIST || h6Enabled(context)) &&
                (tab != ScrapeResult.Tab.SELECTED || showSelector(context))
        }.ifEmpty { listOf(ScrapeResult.Tab.SUMMARY) }
    }

    /** True when the automatic update check is on and hasn't run in the last day. */
    fun autoUpdateCheckDue(context: Context): Boolean {
        val p = prefs(context)
        if (!p.getBoolean(AUTO_CHECK_UPDATES, true)) return false
        val now = System.currentTimeMillis()
        if (now - p.getLong(LAST_UPDATE_CHECK, 0) < 24 * 60 * 60 * 1000L) return false
        p.edit().putLong(LAST_UPDATE_CHECK, now).apply()
        return true
    }
}

/** Pads a screen's root view so content stays clear of the status bar, navigation bar and keyboard. */
fun View.padForSystemBars() {
    val l = paddingLeft; val t = paddingTop; val r = paddingRight; val b = paddingBottom
    ViewCompat.setOnApplyWindowInsetsListener(this) { v, insets ->
        val bars = insets.getInsets(
            WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout() or WindowInsetsCompat.Type.ime()
        )
        v.setPadding(l + bars.left, t + bars.top, r + bars.right, b + bars.bottom)
        insets
    }
}
