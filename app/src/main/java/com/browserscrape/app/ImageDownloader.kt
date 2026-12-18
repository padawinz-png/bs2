package com.browserscrape.app

import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.webkit.CookieManager
import android.webkit.MimeTypeMap
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Saves images and videos for a project, one file at a time:
 * 1. download to a temporary file, 2. strip metadata ([MetadataStripper]), 3. save it as
 * "<username><n>.<type>" in <project folder>/<username>/images (or /videos).
 *
 * The username is the one assigned when the item was loaded. Without one, files go straight into
 * <project folder>/images|videos, named after the project. The number is one more than the highest
 * of: the files already in that folder, and the app's own count ([DownloadCounter]).
 *
 * The project folder is the one chosen in the project, or Downloads/BrowserScrape/<project>.
 * A username connected to another one ([UserLinks]) saves into that one's project and username folder.
 */
class ImageDownloader(private val context: Context, private val userAgent: String) {

    data class Item(val src: String, val folderName: String?)

    interface Listener {
        /** [fraction] 0..1 over the whole batch; [text] says which step is running. */
        fun onProgress(fraction: Float, text: String)
        fun onDone(saved: Int, failed: Int, where: String, cancelled: Boolean)
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var cancelled = false
    @Volatile var busy = false
        private set

    fun cancel() { cancelled = true }

    fun download(items: List<Item>, project: Project, referer: String, video: Boolean, listener: Listener) {
        if (items.isEmpty()) return
        busy = true
        cancelled = false
        worker.execute {
            val kind = if (video) "videos" else "images"
            var saved = 0; var failed = 0
            val total = items.size
            fun progress(i: Int, step: Int, within: Float, text: String) {
                val f = ((i * 3 + step) + within.coerceIn(0f, 1f)) / (total * 3f)
                main.post { listener.onProgress(f, text) }
            }
            val folders = HashMap<String, Dest>()
            val counters = HashMap<String, Int>()
            var lastWhere = project.folderDescription
            val tmpDir = File(context.cacheDir, "downloads").apply { mkdirs() }
            for ((i, item) in items.withIndex()) {
                if (cancelled) break
                val n = i + 1
                val tmp = File(tmpDir, "dl_$i.tmp")
                try {
                    // 1. Download
                    progress(i, 0, 0f, "Downloading $n of $total")
                    val mime = fetch(item.src, referer, tmp) { got, size ->
                        val pct = if (size > 0) (got * 100 / size).toInt() else -1
                        progress(i, 0, if (size > 0) got.toFloat() / size else 0f,
                            "Downloading $n of $total" + (if (pct >= 0) " · $pct%" else " · ${got / 1024} KB"))
                    }
                    if (cancelled) break
                    // 2. Strip metadata
                    progress(i, 1, 0f, "Removing metadata $n of $total")
                    MetadataStripper.strip(tmp)
                    // 3. Name and save
                    val ext = extensionFor(mime, item.src, tmp, video)
                    val user = item.folderName?.let(Project::safeFolder)?.takeIf { it.isNotBlank() }
                    // A user connected to another project's username saves into that one's folder.
                    val home = user?.let { UserLinks.home(context, project.id, it) }
                    val homeProject = home?.let { h -> if (h.projectId == project.id) project else ProjectStore.get(context, h.projectId) } ?: project
                    val model = home?.let { Project.safeFolder(it.name).takeIf(String::isNotBlank) } ?: user
                    val path = if (model != null) homeProject.userPath(model, kind) else homeProject.ownPath(kind)
                    val dest = folders.getOrPut(homeProject.id + "/" + path.joinToString("/")) { destination(homeProject, path) }
                    val prefix = model ?: project.defaultFolderName
                    val key = homeProject.id + "/" + path.joinToString("/") + "|" + prefix
                    val next = counters.getOrPut(key) {
                        maxOf(highestNumber(dest.names, prefix), DownloadCounter.lastNumber(context, homeProject.id, prefix, video))
                    } + 1
                    counters[key] = next
                    val name = "$prefix$next.$ext"
                    progress(i, 2, 0f, "Saving $n of $total as $name")
                    dest.save(name, mimeFor(ext, mime), tmp)
                    dest.names += name
                    DownloadCounter.record(context, project.id, user, video, next, prefix, homeProject.id)
                    lastWhere = dest.description
                    saved++
                } catch (e: Exception) {
                    failed++
                } finally {
                    tmp.delete()
                }
                progress(i, 3, 0f, "Saved $saved of $total")
            }
            val wasCancelled = cancelled
            main.post {
                busy = false
                listener.onDone(saved, failed, if (folders.size <= 1) lastWhere else project.rootDescription, wasCancelled)
            }
        }
    }

    /** Downloads [src] to [to]. Returns the server's content type, if any. */
    private fun fetch(src: String, referer: String, to: File, onBytes: (Long, Long) -> Unit): String? {
        val conn = (URL(src).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 30_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", userAgent)
            if (referer.isNotEmpty()) setRequestProperty("Referer", referer)
            CookieManager.getInstance().getCookie(src)?.let { setRequestProperty("Cookie", it) }
        }
        try {
            if (conn.responseCode !in 200..299) error("HTTP ${conn.responseCode}")
            val size = conn.contentLengthLong
            conn.inputStream.use { input -> copy(input, to, size, onBytes) }
            return conn.contentType?.substringBefore(';')?.trim()?.lowercase()
        } finally {
            conn.disconnect()
        }
    }

    private fun copy(input: InputStream, to: File, size: Long, onBytes: (Long, Long) -> Unit) {
        val buf = ByteArray(64 * 1024)
        var got = 0L
        var lastReport = 0L
        to.outputStream().use { out ->
            while (true) {
                if (cancelled) error("cancelled")
                val r = input.read(buf)
                if (r < 0) break
                out.write(buf, 0, r)
                got += r
                if (got - lastReport > 256 * 1024) { lastReport = got; onBytes(got, size) }
            }
        }
        onBytes(got, size)
    }

    // ---- Names ----

    private fun extensionFor(mime: String?, src: String, file: File, video: Boolean): String {
        val head = ByteArray(16)
        val n = file.inputStream().use { it.read(head) }
        when (MetadataStripper.detect(head.copyOf(maxOf(n, 0)))) {
            MetadataStripper.Kind.JPEG -> return "jpg"
            MetadataStripper.Kind.PNG -> return "png"
            MetadataStripper.Kind.WEBP -> return "webp"
            MetadataStripper.Kind.GIF -> return "gif"
            MetadataStripper.Kind.MP4 -> if (!src.substringBefore('?').lowercase().endsWith(".mov")) return "mp4"
            else -> {}
        }
        val fromMime = mime?.let {
            when (it) {
                "image/jpeg", "image/jpg" -> "jpg"
                "image/svg+xml" -> "svg"
                "video/quicktime" -> "mov"
                else -> MimeTypeMap.getSingleton().getExtensionFromMimeType(it)
            }
        }
        if (!fromMime.isNullOrBlank() && fromMime != "bin") return fromMime
        val fromUrl = Project.fileNameOf(src).substringAfterLast('.', "").lowercase().takeIf { it.length in 2..5 && it.all(Char::isLetterOrDigit) }
        return fromUrl ?: if (video) "mp4" else "jpg"
    }

    private fun mimeFor(ext: String, serverMime: String?): String =
        MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: serverMime ?: "application/octet-stream"

    // ---- Where files go ----

    private abstract class Dest(val description: String) {
        /** File names already in the folder (to number on from the highest). */
        val names = HashSet<String>()
        abstract fun save(name: String, mime: String, file: File)
    }

    /** The folder <storage root>/<path…> (see [Project.userPath]), created if needed. */
    private fun destination(project: Project, path: List<String>): Dest {
        val sub = path.joinToString("/")
        val tree = project.downloadFolderUri?.let { DocumentFile.fromTreeUri(context, Uri.parse(it)) }
        if (project.downloadFolderUri != null) {
            if (tree == null || !tree.canWrite()) error("Can't write to ${project.folderDescription}. Choose the folder again in the project settings.")
            var dir: DocumentFile = tree
            for (part in path) {
                dir = dir.listFiles().firstOrNull { it.isDirectory && it.name.equals(part, ignoreCase = true) }
                    ?: dir.createDirectory(part) ?: error("Can't create the $part folder")
            }
            return object : Dest("${project.rootDescription}/$sub") {
                override fun save(name: String, mime: String, file: File) {
                    // octet-stream keeps the exact name (no extension added by the folder's app).
                    val doc = dir.createFile("application/octet-stream", name) ?: error("could not create file")
                    context.contentResolver.openOutputStream(doc.uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                }
            }.apply { dir.listFiles().mapNotNullTo(names) { it.name } }
        }
        val relative = "BrowserScrape/$sub"
        if (Build.VERSION.SDK_INT >= 29) {
            val path = "${Environment.DIRECTORY_DOWNLOADS}/$relative/"
            val resolver = context.contentResolver
            val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
            return object : Dest("Downloads/$relative") {
                override fun save(name: String, mime: String, file: File) {
                    val values = ContentValues().apply {
                        put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                        put(MediaStore.MediaColumns.MIME_TYPE, mime)
                        put(MediaStore.MediaColumns.RELATIVE_PATH, path)
                        put(MediaStore.MediaColumns.IS_PENDING, 1)
                    }
                    val uri = resolver.insert(collection, values) ?: error("could not create file")
                    try {
                        resolver.openOutputStream(uri)!!.use { out -> file.inputStream().use { it.copyTo(out) } }
                        resolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
                    } catch (e: Exception) {
                        resolver.delete(uri, null, null)
                        throw e
                    }
                }
            }.apply {
                runCatching {
                    resolver.query(collection, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME),
                        "${MediaStore.MediaColumns.RELATIVE_PATH} = ?", arrayOf(path), null)?.use { c ->
                        while (c.moveToNext()) c.getString(0)?.let { names += it }
                    }
                }
            }
        }
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), relative).apply { mkdirs() }
        return object : Dest("Downloads/$relative") {
            override fun save(name: String, mime: String, file: File) {
                val target = File(dir, name)
                file.inputStream().use { input -> target.outputStream().use { input.copyTo(it) } }
                MediaScannerConnection.scanFile(context, arrayOf(target.absolutePath), arrayOf(mime), null)
            }
        }.apply { dir.list()?.let { names += it } }
    }

    fun shutdown() { cancelled = true; worker.shutdownNow() }

    companion object {
        /** Highest n among names like "<prefix><n>.<ext>" (case ignored); 0 if none. */
        fun highestNumber(names: Collection<String>, prefix: String): Int {
            val re = Regex("^" + Regex.escape(prefix) + "(\\d+)\\.[A-Za-z0-9]+$", RegexOption.IGNORE_CASE)
            return names.maxOfOrNull { re.find(it)?.groupValues?.get(1)?.toIntOrNull() ?: 0 } ?: 0
        }
    }
}
