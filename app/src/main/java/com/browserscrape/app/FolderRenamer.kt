package com.browserscrape.app

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.media.MediaScannerConnection
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.MediaStore
import androidx.documentfile.provider.DocumentFile
import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.util.concurrent.Executors

/**
 * Moves the downloads of connected usernames into one folder, renamed after the chosen username:
 * <storage root>/Users/<name>/images|videos/<name>N.ext. Old folders (Users/<old name> and, from before
 * 0.41.0, <project folder>/<old name>) are searched too, and removed once empty. Numbers are kept where they are free;
 * a clash gets the next free number. Works with a chosen folder (SAF), Downloads (MediaStore) and,
 * on old Android, plain files. Files the app can't move (e.g. created before a reinstall) are counted as failed.
 */
class FolderRenamer(private val context: Context) {

    /** One username's folder: [projectId] and the username its folder is named after. */
    data class Source(val projectId: String, val name: String)

    /** A request from the project editor, run by the main screen so its progress bar can show it. */
    data class Job(val sources: List<Source>, val home: UserLinks.Home)

    companion object {
        @Volatile var pending: Job? = null
        private val KINDS = listOf("images", "videos")
    }

    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())
    @Volatile private var cancelled = false
    @Volatile var busy = false
        private set

    fun cancel() { cancelled = true }

    fun run(job: Job, listener: ImageDownloader.Listener) {
        busy = true
        cancelled = false
        worker.execute {
            var moved = 0; var failed = 0
            val projects = ProjectStore.all(context).associateBy { it.id }
            val homeProject = projects[job.home.projectId]
            val newPrefix = Project.safeFolder(job.home.name)
            var where = ""
            try {
                if (homeProject == null || newPrefix.isBlank()) error("The chosen username's project no longer exists")
                where = homeProject.userFolderDescription(newPrefix)
                main.post { listener.onProgress(0f, "Looking for files…") }
                // Every file to move, per kind.
                data class Work(val kind: String, val from: Loc, val file: Ref, val prefix: String)
                val work = ArrayList<Work>()
                val targets = HashMap<String, Loc>()
                val searched = LinkedHashSet<String>()
                for (kind in KINDS) {
                    val target = locate(homeProject, homeProject.userPath(newPrefix, kind), create = false)
                    val seen = ArrayList<Loc>()
                    for (s in job.sources.distinctBy { it.projectId + "|" + Project.safeFolder(it.name).lowercase() }) {
                        val p = projects[s.projectId] ?: continue
                        val prefix = Project.safeFolder(s.name)
                        if (prefix.isBlank()) continue
                        for (path in listOf(p.userPath(prefix, kind), p.legacyUserPath(prefix, kind))) {
                            searched += "${p.rootDescription}/${path.dropLast(1).joinToString("/")}"
                            val from = locate(p, path, create = false) ?: continue
                            if (seen.any { it.sameAs(from) }) continue // two projects sharing one Users folder
                            seen += from
                            if (target != null && from.sameAs(target) && prefix.equals(newPrefix, ignoreCase = true)) continue // already right
                            from.files().sortedBy { numberOf(it.name, prefix) ?: Int.MAX_VALUE }.forEach { work += Work(kind, from, it, prefix) }
                        }
                    }
                }
                val total = work.size
                if (total == 0) {
                    // Say where it looked, so a folder under another name or place can be spotted.
                    val msg = "$where. No files were found in: ${searched.joinToString(", ")}"
                    main.post { busy = false; listener.onDone(0, 0, msg, false) }
                    return@execute
                }
                for ((i, w) in work.withIndex()) {
                    if (cancelled) break
                    try {
                        val target = targets.getOrPut(w.kind) { locate(homeProject, homeProject.userPath(newPrefix, w.kind), create = true)!! }
                        val n = numberOf(w.file.name, w.prefix)
                        val ext = w.file.name.substringAfterLast('.', "")
                        var name = if (n != null) "$newPrefix$n.$ext" else w.file.name
                        if (target.names.any { it.equals(name, ignoreCase = true) }) {
                            name = if (n != null) "$newPrefix${ImageDownloader.highestNumber(target.names, newPrefix) + 1}.$ext"
                            else "${ImageDownloader.highestNumber(target.names, newPrefix) + 1}_${w.file.name}"
                        }
                        main.post { listener.onProgress(i.toFloat() / total, "Renaming ${i + 1} of $total: ${w.file.name} → $name") }
                        w.from.moveTo(w.file, target, name)
                        target.names += name
                        numberOf(name, newPrefix)?.let { DownloadCounter.raiseLastNumber(context, homeProject.id, newPrefix, w.kind == "videos", it) }
                        moved++
                    } catch (e: Exception) {
                        failed++
                    }
                }
                // Remove the old images, videos and username folders left empty.
                for (s in job.sources) {
                    val p = projects[s.projectId] ?: continue
                    val prefix = Project.safeFolder(s.name)
                    if (prefix.isBlank()) continue
                    val keep = p.userPath(newPrefix, "").dropLast(1)
                    for (folder in listOf(p.userPath(prefix, "").dropLast(1), p.legacyUserPath(prefix, "").dropLast(1))) {
                        if (p.downloadFolderUri == homeProject.downloadFolderUri && folder.map { it.lowercase() } == keep.map { it.lowercase() }) continue
                        runCatching { removeIfEmpty(p, folder) }
                    }
                }
            } catch (e: Exception) {
                failed++
                where = e.message ?: where
            }
            val wasCancelled = cancelled
            main.post { busy = false; listener.onDone(moved, failed, where, wasCancelled) }
        }
    }

    private fun numberOf(name: String, prefix: String): Int? =
        Regex("^" + Regex.escape(prefix) + "(\\d+)\\.[A-Za-z0-9]+$", RegexOption.IGNORE_CASE).find(name)?.groupValues?.get(1)?.toIntOrNull()

    // ---- Storage ----

    private abstract class Ref(val name: String) {
        abstract fun open(): InputStream
        abstract fun delete()
    }

    private abstract inner class Loc {
        val names = HashSet<String>()
        abstract fun files(): List<Ref>
        abstract fun create(name: String): Pair<OutputStream, () -> Unit>
        abstract fun sameAs(other: Loc): Boolean
        /** Moves [file] (in this folder) into [target] as [name]; copies and deletes when it can't move. */
        open fun moveTo(file: Ref, target: Loc, name: String) {
            val (out, commit) = target.create(name)
            out.use { o -> file.open().use { it.copyTo(o) } }
            commit()
            file.delete()
        }
    }

    /** <project folder>/<path…>; null when it doesn't exist and [create] is false. */
    private fun locate(project: Project, path: List<String>, create: Boolean): Loc? {
        val sub = path.joinToString("/")
        if (project.downloadFolderUri != null) {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(project.downloadFolderUri))
            if (tree == null || !tree.canWrite()) error("Can't write to ${project.folderDescription}")
            var dir: DocumentFile = tree
            for (part in path) {
                dir = subfolder(dir, part) ?: (if (create) dir.createDirectory(part) else null) ?: return null
            }
            return SafLoc(dir).apply { dir.listFiles().mapNotNullTo(names) { it.name } }
        }
        val relative = "BrowserScrape/$sub"
        if (Build.VERSION.SDK_INT >= 29) return MediaLoc("${Environment.DIRECTORY_DOWNLOADS}/$relative/").apply { files().mapTo(names) { it.name } }
        @Suppress("DEPRECATION")
        val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), relative)
        if (!dir.isDirectory) { if (!create) return null; dir.mkdirs() }
        return FileLoc(dir).apply { dir.list()?.let { names += it } }
    }

    /** A folder inside [dir] named [name], whatever its case (older downloads may differ in case from the Users list). */
    private fun subfolder(dir: DocumentFile, name: String): DocumentFile? =
        dir.listFiles().firstOrNull { it.isDirectory && it.name.equals(name, ignoreCase = true) }

    /** Deletes <root>/<userFolder…>/images and /videos if they're empty, then the username folder itself if empty. */
    private fun removeIfEmpty(project: Project, userFolder: List<String>) {
        if (project.downloadFolderUri != null) {
            val tree = DocumentFile.fromTreeUri(context, Uri.parse(project.downloadFolderUri)) ?: return
            var user: DocumentFile = tree
            for (part in userFolder) user = subfolder(user, part) ?: return
            KINDS.forEach { k -> subfolder(user, k)?.takeIf { it.listFiles().isEmpty() }?.delete() }
            if (user.listFiles().isEmpty()) user.delete()
            return
        }
        @Suppress("DEPRECATION")
        val user = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "BrowserScrape/" + userFolder.joinToString("/"))
        // File.delete() only removes a folder when it's empty. On Android 10+ the folder may still hold
        // entries MediaStore is cleaning up, so empty kinds are also checked through MediaStore first.
        for (k in KINDS) {
            val dir = File(user, k)
            if (Build.VERSION.SDK_INT >= 29 && MediaLoc("${Environment.DIRECTORY_DOWNLOADS}/BrowserScrape/${userFolder.joinToString("/")}/$k/").files().isNotEmpty()) continue
            dir.delete()
        }
        user.delete()
    }

    private inner class SafLoc(val dir: DocumentFile) : Loc() {
        inner class SafRef(val doc: DocumentFile) : Ref(doc.name ?: "") {
            override fun open() = context.contentResolver.openInputStream(doc.uri)!!
            override fun delete() { if (!doc.delete()) error("can't delete") }
        }
        override fun files() = dir.listFiles().filter { it.isFile && it.name != null }.map { SafRef(it) }
        override fun create(name: String): Pair<OutputStream, () -> Unit> {
            val doc = dir.createFile("application/octet-stream", name) ?: error("can't create $name")
            return context.contentResolver.openOutputStream(doc.uri)!! to {}
        }
        override fun sameAs(other: Loc) = other is SafLoc && other.dir.uri == dir.uri
        override fun moveTo(file: Ref, target: Loc, name: String) {
            val doc = (file as SafRef).doc
            if (target is SafLoc && Build.VERSION.SDK_INT >= 24) {
                val moved = runCatching {
                    var uri = doc.uri
                    if (target.dir.uri != dir.uri) {
                        uri = DocumentsContract.moveDocument(context.contentResolver, uri, dir.uri, target.dir.uri) ?: error("move failed")
                    }
                    if (name != file.name) DocumentsContract.renameDocument(context.contentResolver, uri, name) ?: error("rename failed")
                }.isSuccess
                if (moved) return
            }
            super.moveTo(file, target, name)
        }
    }

    @androidx.annotation.RequiresApi(29)
    private inner class MediaLoc(val relativePath: String) : Loc() {
        private val collection = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        inner class MediaRef(val uri: Uri, name: String) : Ref(name) {
            override fun open() = context.contentResolver.openInputStream(uri)!!
            override fun delete() { context.contentResolver.delete(uri, null, null) }
        }
        override fun files(): List<Ref> {
            val out = ArrayList<Ref>()
            // LIKE ignores case (and _ or % only widen the match), then the exact path is checked ignoring case.
            context.contentResolver.query(collection,
                arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH),
                "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf(relativePath), null)?.use { c ->
                while (c.moveToNext()) {
                    if (!c.getString(2).orEmpty().equals(relativePath, ignoreCase = true)) continue
                    val name = c.getString(1) ?: continue
                    out += MediaRef(ContentUris.withAppendedId(collection, c.getLong(0)), name)
                }
            }
            return out
        }
        override fun create(name: String): Pair<OutputStream, () -> Unit> {
            val values = ContentValues().apply {
                put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                put(MediaStore.MediaColumns.RELATIVE_PATH, relativePath)
                put(MediaStore.MediaColumns.IS_PENDING, 1)
            }
            val uri = context.contentResolver.insert(collection, values) ?: error("can't create $name")
            return context.contentResolver.openOutputStream(uri)!! to {
                context.contentResolver.update(uri, ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }, null, null)
            }
        }
        override fun sameAs(other: Loc) = other is MediaLoc && other.relativePath.equals(relativePath, ignoreCase = true)
        override fun moveTo(file: Ref, target: Loc, name: String) {
            if (target is MediaLoc) {
                val values = ContentValues().apply {
                    put(MediaStore.MediaColumns.DISPLAY_NAME, name)
                    put(MediaStore.MediaColumns.RELATIVE_PATH, target.relativePath)
                }
                // Only works for files this app saved; others throw and are counted as failed.
                if (context.contentResolver.update((file as MediaRef).uri, values, null, null) > 0) return
                error("can't move ${file.name}")
            }
            super.moveTo(file, target, name)
        }
    }

    private inner class FileLoc(val dir: File) : Loc() {
        inner class FileRef(val file: File) : Ref(file.name) {
            override fun open() = file.inputStream()
            override fun delete() { file.delete() }
        }
        override fun files() = dir.listFiles()?.filter { it.isFile }?.map { FileRef(it) }.orEmpty()
        override fun create(name: String): Pair<OutputStream, () -> Unit> {
            val f = File(dir, name)
            return f.outputStream() to { MediaScannerConnection.scanFile(context, arrayOf(f.absolutePath), null, null) }
        }
        override fun sameAs(other: Loc) = other is FileLoc && other.dir == dir
        override fun moveTo(file: Ref, target: Loc, name: String) {
            val src = (file as FileRef).file
            if (target is FileLoc) {
                val to = File(target.dir, name)
                if (src.renameTo(to)) {
                    MediaScannerConnection.scanFile(context, arrayOf(src.absolutePath, to.absolutePath), null, null)
                    return
                }
            }
            super.moveTo(file, target, name)
        }
    }

    fun shutdown() { cancelled = true; worker.shutdownNow() }
}
