package com.browserscrape.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.content.FileProvider
import java.io.File

/** Writes export files into the cache and opens the Android share sheet. */
object Exporter {

    fun shareJson(context: Context, result: ScrapeResult) {
        val dir = freshDir(context)
        val file = File(dir, "${slug(result)}.json").apply { writeText(result.json.toString(2)) }
        share(context, listOf(file), "application/json", result.title)
    }

    fun shareCsv(context: Context, result: ScrapeResult) {
        val dir = freshDir(context)
        val prefix = slug(result)
        val files = result.csvFiles().map { (name, body) -> File(dir, "${prefix}_$name").apply { writeText(body) } }
        share(context, files, "text/csv", result.title)
    }

    fun copy(context: Context, label: String, text: String) {
        val cm = context.getSystemService(ClipboardManager::class.java)
        cm.setPrimaryClip(ClipData.newPlainText(label, text))
    }

    private fun share(context: Context, files: List<File>, mime: String, subject: String) {
        val authority = "${context.packageName}.fileprovider"
        val uris = ArrayList<Uri>(files.map { FileProvider.getUriForFile(context, authority, it) })
        val intent = if (uris.size == 1) {
            Intent(Intent.ACTION_SEND).putExtra(Intent.EXTRA_STREAM, uris[0])
        } else {
            Intent(Intent.ACTION_SEND_MULTIPLE).putParcelableArrayListExtra(Intent.EXTRA_STREAM, uris)
        }.apply {
            type = mime
            putExtra(Intent.EXTRA_SUBJECT, subject)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(Intent.createChooser(intent, "Export scraped data"))
    }

    private fun freshDir(context: Context): File =
        File(context.cacheDir, "exports").apply { deleteRecursively(); mkdirs() }

    private fun slug(result: ScrapeResult): String =
        (Uri.parse(result.url).host ?: "page").replace(Regex("[^A-Za-z0-9.-]"), "_") + "_" + System.currentTimeMillis() / 1000
}
