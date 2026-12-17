package com.browserscrape.app

import android.app.DownloadManager
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.widget.Button
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.recyclerview.widget.RecyclerView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/** Images tab: thumbnail, real resolution, file size/type, and a Download button per image. */
class ImageAdapter(
    private val context: Context,
    private val userAgent: String,
    private val beforeDownload: (() -> Unit) -> Unit,
) : RecyclerView.Adapter<ImageAdapter.Holder>() {

    data class Image(val src: String, val alt: String, val pageWidth: Int, val pageHeight: Int)

    /** What we learn by fetching the image ourselves. */
    private data class Info(val thumb: Bitmap?, val width: Int, val height: Int, val bytes: Int, val mime: String?, val error: String?)

    private var images: List<Image> = emptyList()
    private var referer: String = ""
    private val infos = HashMap<String, Info>()
    private val thumbs = object : LruCache<String, Bitmap>(24 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val inFlight = HashSet<String>()
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val thumbPx = (88 * context.resources.displayMetrics.density).toInt()

    fun submit(list: List<Image>, pageUrl: String) {
        images = list
        referer = pageUrl
        notifyDataSetChanged()
    }

    override fun getItemCount() = images.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_image, parent, false))

    override fun onBindViewHolder(h: Holder, position: Int) {
        val img = images[position]
        h.itemView.tag = img.src
        h.alt.text = img.alt.ifBlank { "(no alt text)" }
        h.alt.visibility = View.VISIBLE
        h.src.text = img.src
        h.download.setOnClickListener { beforeDownload { download(img) } }

        val info = infos[img.src]
        val bmp = thumbs.get(img.src)
        h.thumb.setImageBitmap(bmp)
        h.thumbLabel.text = when {
            bmp != null -> ""
            info?.error != null -> "No preview"
            info != null -> (info.mime?.substringAfter('/')?.uppercase() ?: "?")
            else -> "…"
        }
        h.resolution.text = resolutionText(img, info)
        h.details.text = detailsText(info)

        // Fetch on first view, or again if the thumbnail was evicted from the memory cache.
        if (info == null || (bmp == null && info.error == null && info.width > 0)) load(img.src)
    }

    private fun resolutionText(img: Image, info: Info?): String = when {
        info != null && info.width > 0 -> "${info.width} × ${info.height}"
        img.pageWidth > 0 -> "${img.pageWidth} × ${img.pageHeight}"
        info == null -> "Loading…"
        else -> "Resolution unknown"
    }

    private fun detailsText(info: Info?): String = when {
        info == null -> ""
        info.error != null -> info.error
        else -> listOfNotNull(
            info.mime?.substringAfter('/')?.uppercase(),
            info.bytes.takeIf { it > 0 }?.let(::formatBytes)
        ).joinToString(" · ")
    }

    private fun load(src: String) {
        if (!inFlight.add(src)) return
        pool.execute {
            val info = fetch(src)
            main.post {
                inFlight.remove(src)
                info.thumb?.let { thumbs.put(src, it) }
                infos[src] = info.copy(thumb = null) // the bitmap lives in the LRU cache only
                val idx = images.indexOfFirst { it.src == src }
                if (idx >= 0) notifyItemChanged(idx)
            }
        }
    }

    /** Downloads the image (max 20 MB), reads its true size, and decodes a small thumbnail. */
    private fun fetch(src: String): Info = try {
        val conn = (URL(src).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000
            readTimeout = 20_000
            setRequestProperty("User-Agent", userAgent)
            if (referer.isNotEmpty()) setRequestProperty("Referer", referer)
            CookieManager.getInstance().getCookie(src)?.let { setRequestProperty("Cookie", it) }
        }
        val mime = conn.contentType?.substringBefore(';')?.trim()
        val bytes = conn.inputStream.use { input ->
            val out = java.io.ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                out.write(buf, 0, n)
                if (out.size() > MAX_BYTES) error("Too large to preview")
            }
            out.toByteArray()
        }
        conn.disconnect()
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0) {
            Info(null, 0, 0, bytes.size, mime, if (mime?.contains("svg") == true) "SVG · ${formatBytes(bytes.size)}" else "Can't preview this format")
        } else {
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= thumbPx && bounds.outHeight / (sample * 2) >= thumbPx) sample *= 2
            val thumb = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            Info(thumb, bounds.outWidth, bounds.outHeight, bytes.size, mime ?: bounds.outMimeType, null)
        }
    } catch (e: Exception) {
        Info(null, 0, 0, 0, null, e.message?.take(80) ?: "Failed to load")
    }

    private fun download(img: Image) {
        val name = URLUtil.guessFileName(img.src, null, infos[img.src]?.mime)
        val req = DownloadManager.Request(Uri.parse(img.src))
            .setTitle(name)
            .setDescription("BrowserScrape")
            .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
            .setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, "BrowserScrape/$name")
            .addRequestHeader("User-Agent", userAgent)
        if (referer.isNotEmpty()) req.addRequestHeader("Referer", referer)
        CookieManager.getInstance().getCookie(img.src)?.let { req.addRequestHeader("Cookie", it) }
        try {
            context.getSystemService(DownloadManager::class.java).enqueue(req)
            Toast.makeText(context, "Downloading to Downloads/BrowserScrape/$name", Toast.LENGTH_SHORT).show()
        } catch (e: Exception) {
            Toast.makeText(context, "Download failed: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun shutdown() = pool.shutdownNow()

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val thumb: ImageView = v.findViewById(R.id.thumb)
        val thumbLabel: TextView = v.findViewById(R.id.thumb_label)
        val resolution: TextView = v.findViewById(R.id.resolution)
        val details: TextView = v.findViewById(R.id.details)
        val alt: TextView = v.findViewById(R.id.alt)
        val src: TextView = v.findViewById(R.id.src)
        val download: Button = v.findViewById(R.id.download)
    }

    companion object {
        private const val MAX_BYTES = 20 * 1024 * 1024

        fun formatBytes(n: Int): String = when {
            n >= 1024 * 1024 -> String.format("%.1f MB", n / 1048576.0)
            n >= 1024 -> "${n / 1024} KB"
            else -> "$n B"
        }
    }
}
