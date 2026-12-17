package com.browserscrape.app

import android.app.Activity
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.widget.Toast
import com.google.android.material.dialog.MaterialAlertDialogBuilder
import com.google.android.material.progressindicator.LinearProgressIndicator
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * In-app updates from the GitHub Releases of BuildConfig.UPDATE_REPO.
 * Each release is tagged with the version (e.g. v0.6.0) and carries BrowserScrape-full.apk and BrowserScrape-lite.apk.
 */
object Updater {

    data class Release(val version: String, val notes: String, val apkUrl: String)

    private val assetName get() = if (BuildConfig.CHROME_TRACKING) "BrowserScrape-full.apk" else "BrowserScrape-lite.apk"
    private val main = Handler(Looper.getMainLooper())

    /** Checks for a newer version. [manual] = the user tapped the button, so also report "up to date" and errors. */
    fun check(activity: Activity, manual: Boolean) {
        if (manual) Toast.makeText(activity, "Checking for updates…", Toast.LENGTH_SHORT).show()
        Thread {
            val result = runCatching { latestRelease() }
            main.post {
                if (activity.isFinishing || activity.isDestroyed) return@post
                result.onSuccess { release ->
                    when {
                        release != null && isNewer(release.version, BuildConfig.VERSION_NAME) -> offer(activity, release)
                        manual -> Toast.makeText(activity, "You have the latest version (${BuildConfig.VERSION_NAME})", Toast.LENGTH_LONG).show()
                    }
                }.onFailure { e ->
                    if (manual) MaterialAlertDialogBuilder(activity)
                        .setTitle("Couldn't check for updates")
                        .setMessage(e.message ?: e.toString())
                        .setPositiveButton("OK", null).show()
                }
            }
        }.start()
    }

    private fun latestRelease(): Release? {
        val conn = (URL("https://api.github.com/repos/${BuildConfig.UPDATE_REPO}/releases/latest").openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 15_000
            setRequestProperty("Accept", "application/vnd.github+json")
        }
        try {
            when (conn.responseCode) {
                200 -> Unit
                404 -> error("No releases have been published yet.")
                403, 429 -> error("GitHub is limiting requests right now. Try again in a while.")
                else -> error("GitHub answered ${conn.responseCode}.")
            }
            val json = JSONObject(conn.inputStream.bufferedReader().use { it.readText() })
            val assets = json.optJSONArray("assets") ?: return null
            val apk = (0 until assets.length()).map { assets.getJSONObject(it) }
                .firstOrNull { it.optString("name") == assetName } ?: return null
            return Release(
                version = json.optString("tag_name").removePrefix("v"),
                notes = json.optString("body"),
                apkUrl = apk.getString("browser_download_url"),
            )
        } finally {
            conn.disconnect()
        }
    }

    /** Compares dotted version numbers, e.g. 0.10.0 > 0.9.2. */
    fun isNewer(remote: String, local: String): Boolean {
        val a = remote.split('.').map { it.toIntOrNull() ?: 0 }
        val b = local.split('.').map { it.toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(a.size, b.size)) {
            val x = a.getOrElse(i) { 0 }; val y = b.getOrElse(i) { 0 }
            if (x != y) return x > y
        }
        return false
    }

    private fun offer(activity: Activity, release: Release) {
        MaterialAlertDialogBuilder(activity)
            .setTitle("Update to ${release.version}?")
            .setMessage(buildString {
                append("You have ${BuildConfig.VERSION_NAME}.")
                if (release.notes.isNotBlank()) append("\n\n").append(release.notes.take(1500))
            })
            .setNegativeButton("Later", null)
            .setPositiveButton("Update") { _, _ -> startUpdate(activity, release) }
            .show()
    }

    private fun startUpdate(activity: Activity, release: Release) {
        if (!activity.packageManager.canRequestPackageInstalls()) {
            MaterialAlertDialogBuilder(activity)
                .setTitle("Allow updates")
                .setMessage("To install updates, allow BrowserScrape to install apps on the next screen, then come back and tap Update again.")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Open settings") { _, _ ->
                    activity.startActivity(
                        Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, Uri.parse("package:${activity.packageName}"))
                    )
                }
                .show()
            return
        }
        val bar = LinearProgressIndicator(activity).apply {
            max = 100
            isIndeterminate = true
            setPadding(48, 24, 48, 0)
        }
        val dialog = MaterialAlertDialogBuilder(activity)
            .setTitle("Downloading ${release.version}…")
            .setView(bar)
            .setCancelable(false)
            .show()
        Thread {
            val file = runCatching {
                download(activity, release.apkUrl) { pct ->
                    main.post { bar.isIndeterminate = false; bar.setProgressCompat(pct, true) }
                }
            }
            main.post {
                dialog.dismiss()
                file.onSuccess { install(activity, it) }
                    .onFailure { Toast.makeText(activity, "Download failed: ${it.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun download(context: Context, url: String, progress: (Int) -> Unit): File {
        val dir = File(context.cacheDir, "updates").apply { deleteRecursively(); mkdirs() }
        val out = File(dir, "update.apk")
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
        }
        try {
            if (conn.responseCode != 200) error("server answered ${conn.responseCode}")
            val total = conn.contentLengthLong
            conn.inputStream.use { input ->
                out.outputStream().use { output ->
                    val buf = ByteArray(64 * 1024)
                    var done = 0L
                    var lastPct = -1
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        output.write(buf, 0, n)
                        done += n
                        if (total > 0) {
                            val pct = (done * 100 / total).toInt()
                            if (pct != lastPct) { lastPct = pct; progress(pct) }
                        }
                    }
                }
            }
        } finally {
            conn.disconnect()
        }
        return out
    }

    /** Hands the APK to Android's package installer, which asks the user to confirm. */
    private fun install(context: Context, apk: File) {
        try {
            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
            if (Build.VERSION.SDK_INT >= 31) {
                params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
            val sessionId = installer.createSession(params)
            installer.openSession(sessionId).use { session ->
                session.openWrite("update.apk", 0, apk.length()).use { out ->
                    apk.inputStream().use { it.copyTo(out) }
                    session.fsync(out)
                }
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                    (if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0)
                val pi = PendingIntent.getBroadcast(
                    context, sessionId, Intent(context, UpdateInstallReceiver::class.java), flags
                )
                session.commit(pi.intentSender)
            }
        } catch (e: Exception) {
            Toast.makeText(context, "Install failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}

/** Receives the package installer's answer: shows its confirm screen, or reports a failure. */
class UpdateInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                else intent.getParcelableExtra(Intent.EXTRA_INTENT)
                confirm?.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)?.let(context::startActivity)
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // the app restarts as the new version
            else -> {
                val msg = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE) ?: "unknown error"
                Toast.makeText(context, "Update not installed: $msg", Toast.LENGTH_LONG).show()
            }
        }
    }
}
