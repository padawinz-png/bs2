package com.browserscrape.app

import android.content.Intent
import android.os.Bundle
import android.provider.Settings
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.preference.CheckBoxPreference
import androidx.preference.Preference
import androidx.preference.PreferenceCategory
import androidx.preference.PreferenceFragmentCompat
import com.google.android.material.appbar.MaterialToolbar

class SettingsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_settings)
        findViewById<android.view.View>(R.id.root).padForSystemBars()
        findViewById<MaterialToolbar>(R.id.toolbar).apply {
            setNavigationIcon(androidx.appcompat.R.drawable.abc_ic_ab_back_material)
            setNavigationOnClickListener { finish() }
        }
        if (savedInstanceState == null) {
            supportFragmentManager.beginTransaction().replace(R.id.settings_container, SettingsFragment()).commit()
        }
    }

    class SettingsFragment : PreferenceFragmentCompat() {

        override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
            setPreferencesFromResource(R.xml.preferences, rootKey)

            val tabsCategory = findPreference<PreferenceCategory>("tabs_category")!!
            ScrapeResult.Tab.entries.filter { it != ScrapeResult.Tab.X_VIDEO && it != ScrapeResult.Tab.IG_VIDEO }.forEach { tab ->
                val box = CheckBoxPreference(requireContext()).apply {
                    key = AppSettings.tabKey(tab)
                    title = tab.label
                    setDefaultValue(true)
                    isIconSpaceReserved = false
                }
                tabsCategory.addPreference(box)
                when (tab) {
                    ScrapeResult.Tab.H6_LIST -> box.dependency = AppSettings.H6_ENABLED
                    ScrapeResult.Tab.SELECTED -> box.dependency = AppSettings.SHOW_SELECTOR
                    else -> Unit
                }
            }

            if (!BuildConfig.CHROME_TRACKING) {
                findPreference<PreferenceCategory>("chrome_category")?.let { preferenceScreen.removePreference(it) }
            } else {
                findPreference<Preference>("chrome_tracking")?.setOnPreferenceClickListener {
                    startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    true
                }
            }

            findPreference<Preference>("clear_cache")?.setOnPreferenceClickListener { pref ->
                val before = cacheBytes()
                // Page cache (images, scripts) and the app's temporary files: exports and update downloads.
                android.webkit.WebView(requireContext()).apply { clearCache(true); destroy() }
                requireContext().cacheDir.listFiles()?.forEach { it.deleteRecursively() }
                requireContext().codeCacheDir.listFiles()?.forEach { it.deleteRecursively() }
                val freed = (before - cacheBytes()).coerceAtLeast(0)
                android.widget.Toast.makeText(requireContext(), "Cleared ${formatSize(freed)}", android.widget.Toast.LENGTH_SHORT).show()
                showCacheSize(pref)
                true
            }

            findPreference<Preference>("check_updates")?.apply {
                summary = "Installed version ${BuildConfig.VERSION_NAME}" +
                    if (BuildConfig.CHROME_TRACKING) " (full)" else " (lite)"
                setOnPreferenceClickListener {
                    Updater.check(requireActivity(), manual = true)
                    true
                }
            }
        }

        private fun cacheBytes(): Long {
            val c = requireContext()
            return listOf(c.cacheDir, c.codeCacheDir).sumOf { dir -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
        }

        private fun formatSize(bytes: Long) = when {
            bytes >= 1024L * 1024 -> String.format("%.1f MB", bytes / 1048576.0)
            bytes >= 1024 -> "${bytes / 1024} KB"
            else -> "$bytes B"
        }

        private fun showCacheSize(pref: Preference) {
            pref.summary = "Using ${formatSize(cacheBytes())}. Removes cached pages and temporary files. Keeps your projects, sign-ins and downloaded images."
        }

        override fun onResume() {
            super.onResume()
            findPreference<Preference>("clear_cache")?.let(::showCacheSize)
            findPreference<Preference>("chrome_tracking")?.summary =
                if (ChromeWatcherService.isEnabled(requireContext())) "On. Tap to change in Accessibility settings."
                else "Off. Tap to turn on in Accessibility settings, so “Use Chrome page” and the Quick Settings tile work."
        }
    }
}
