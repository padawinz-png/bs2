package com.browserscrape.app

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import android.webkit.URLUtil
import androidx.documentfile.provider.DocumentFile
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicInteger

/**
 * Saves images for a project. With no folder chosen, Android's download manager saves them to
 * Downloads/BrowserScrape/<project>. With a chosen folder, the app downloads and writes them there itself.
 */
class ImageDownloader(private val context: Context, private val userAgent: String) {

    private val pool = Executors.newFixedThreadPool(3)
    private val main = Handler(Looper.getMainLooper())

    /** [onStatus] gets progress lines; [onDone] gets (saved, failed). */
    fun download(
        images: List<ImageAdapter.Image>,
        project: Project,
        referer: String,
        mimeOf: (String) -> String?,
        folderOf: (String) -> String?,
        onStatus: (String) -> Unit,
        onDone: (Int, Int) -> Unit,
        nameOf: (String) -> String? = { null },
    ) {
        if (images.isEmpty()) return
        val folderUri = project.downloadFolderUri
        if (folderUri == null) {
            var failed = 0
            images.forEach { img ->
                runCatching { enqueue(img, project, referer, mimeOf(img.src), folderOf(img.src), nameOf(img.src)) }.onFailure { failed++ }
            }
            onDone(images.size - failed, failed)
            return
        }
        val tree = DocumentFile.fromTreeUri(context, Uri.parse(folderUri))
        if (tree == null || !tree.canWrite()) {
            onStatus("Can't write to ${project.folderDescription}. Choose the folder again in the project settings.")
            onDone(0, images.size)
            return
        }
        // Create each subfolder once, up front, so parallel saves don't make duplicates.
        val subdirs = HashMap<String, DocumentFile>()
        images.mapNotNull { folderOf(it.src)?.let(Project::safeFolder)?.takeIf { f -> f.isNotEmpty() } }.distinct().forEach { name ->
            (tree.findFile(name)?.takeIf { it.isDirectory } ?: tree.createDirectory(name))?.let { subdirs[name] = it }
        }
        val saved = AtomicInteger(); val failed = AtomicInteger(); val total = images.size
        onStatus("Saving 0 of $total to ${project.folderDescription}…")
        images.forEach { img ->
            pool.execute {
                val dir = folderOf(img.src)?.let(Project::safeFolder)?.let { subdirs[it] } ?: tree
                val ok = runCatching { saveToTree(dir, img, referer, mimeOf(img.src), nameOf(img.src)) }.isSuccess
                if (ok) saved.incrementAndGet() else failed.incrementAndGet()
                val done = saved.get() + failed.get()
                main.post {
                    if (done < total) onStatus("Saving $done of $total to ${project.folderDescription}…")
                    else onDone(saved.get(), failed.get())
                }
            }
        }
    }

    private fun enqueue(img: ImageAdapter.Image, project: Project, referer: String, mime: String?, folder: String?, chosenName: String?) {
        val name = chosenName ?: fileName(img.src, mime)
        val sub = folder?.let(Project::safeFolder)?.takeIf { it.isNotEmpty() }?.let { "$it/" }.orEmpty()
        val req = DownloadManager.Request(Uri.parse(img.src))
            .setTitle(name)
            .setDescription("BrowserScrape · ${project.name}")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "BrowserScrape/${project.defaultFolderName}/$sub$name")
            .addRequestHeader("User-Agent", userAgent)
        if (referer.isNotEmpty()) req.addRequestHeader("Referer", referer)
        CookieManager.getInstance().getCookie(img.src)?.let { req.addRequestHeader("Cookie", it) }
        context.getSystemService(DownloadManager::class.java).enqueue(req)
    }

    private fun saveToTree(tree: DocumentFile, img: ImageAdapter.Image, referer: String, knownMime: String?, chosenName: String?) {
        val conn = (URL(img.src).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            setRequestProperty("User-Agent", userAgent)
            if (referer.isNotEmpty()) setRequestProperty("Referer", referer)
            CookieManager.getInstance().getCookie(img.src)?.let { setRequestProperty("Cookie", it) }
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            val mime = conn.contentType?.substringBefore(';')?.trim() ?: knownMime ?: "image/*"
            val name = chosenName ?: fileName(img.src, mime)
            val file = tree.createFile(mime, name.substringBeforeLast('.')) ?: error("could not create file")
            context.contentResolver.openOutputStream(file.uri)!!.use { out -> conn.inputStream.use { it.copyTo(out) } }
        } finally {
            conn.disconnect()
        }
    }

    private fun fileName(src: String, mime: String?): String {
        var name = URLUtil.guessFileName(src, null, mime)
        val ext = mime?.let { MimeTypeMap.getSingleton().getExtensionFromMimeType(it) }
        if (ext != null && name.endsWith(".bin")) name = name.removeSuffix(".bin") + ".$ext"
        return name
    }

    fun shutdown() = pool.shutdownNow()
}
