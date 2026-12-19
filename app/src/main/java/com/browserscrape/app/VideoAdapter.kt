package com.browserscrape.app

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.util.LruCache
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.Executors

/**
 * Video tab: .mp4 videos collected with Load. Each row shows resolution and file size,
 * measured in the background like the Images tab. Tap a row to play; tick to download.
 */
class VideoAdapter(
    private val userAgent: String,
    private val onPlay: (Video) -> Unit,
    private val onChanged: () -> Unit,
) : RecyclerView.Adapter<VideoAdapter.Holder>() {

    /**
     * [key] identifies the video across quality changes (X videos); selection and folder follow it.
     * [name] is the file name to show and save as; [label] is an extra line such as "@user".
     */
    data class Video(
        val src: String,
        val poster: String,
        val pageWidth: Int = 0,
        val pageHeight: Int = 0,
        val key: String = src,
        val name: String? = null,
        val label: String? = null,
        val durationMs: Long = 0,
    ) {
        val displayName: String get() = name ?: Project.fileNameOf(src).ifEmpty { src }
    }

    enum class Sort(val label: String) {
        PAGE("Page order"),
        SIZE_DESC("File size: largest first"),
        SIZE_ASC("File size: smallest first"),
        RES_DESC("Resolution: largest first"),
        RES_ASC("Resolution: smallest first"),
        LEN_DESC("Length: longest first"),
        LEN_ASC("Length: shortest first"),
    }

    private var sort = Sort.PAGE

    /** Sorts the list; videos not measured yet are measured and go last until their details arrive. */
    fun setSort(s: Sort) {
        sort = s
        if (s != Sort.PAGE) all.forEach { if (it.src !in infos) measure(it.src) }
        refresh()
    }

    private fun sorted(list: List<Video>): List<Video> {
        val key: (Video) -> Long? = when (sort) {
            Sort.PAGE -> return list
            Sort.SIZE_DESC, Sort.SIZE_ASC -> { v -> infos[v.src]?.bytes?.takeIf { it > 0 } }
            Sort.RES_DESC, Sort.RES_ASC -> { v ->
                val i = infos[v.src]
                when {
                    i != null && i.width > 0 -> i.width.toLong() * i.height
                    v.pageWidth > 0 -> v.pageWidth.toLong() * v.pageHeight
                    else -> null
                }
            }
            Sort.LEN_DESC, Sort.LEN_ASC -> { v -> infos[v.src]?.durationMs?.takeIf { it > 0 } ?: v.durationMs.takeIf { it > 0 } }
        }
        val descending = sort in setOf(Sort.SIZE_DESC, Sort.RES_DESC, Sort.LEN_DESC)
        val (known, unknown) = list.partition { key(it) != null }
        val s = known.sortedBy { key(it)!! }
        return (if (descending) s.reversed() else s) + unknown
    }

    private val refreshRunnable = Runnable { refresh() }

    private data class Info(val width: Int, val height: Int, val bytes: Long, val durationMs: Long)

    /** Every collected video; [videos] is what the name filter lets through. */
    private var all: List<Video> = emptyList()
    private var videos: List<Video> = emptyList()
    private var nameFilters: List<String> = emptyList()
    private val selectedSrcs = LinkedHashSet<String>()
    private val folderBySrc = HashMap<String, String>()
    private val infos = HashMap<String, Info>()
    private val inFlight = HashSet<String>()
    /** Thumbnails: the page's poster image, or a frame from about 1 second into the video. */
    private val thumbs = object : LruCache<String, Bitmap>(12 * 1024 * 1024) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val noThumb = HashSet<String>()
    private val pool = Executors.newFixedThreadPool(2)
    private val main by lazy { Handler(Looper.getMainLooper()) }

    /** Page address sent as Referer when measuring. */
    var referer: String = ""

    /** Folder name given to videos collected from now on. */
    var currentFolder: String? = null

    val visible: List<Video> get() = videos
    /** How many collected videos the project's file name filter hides. */
    val hiddenCount: Int get() = all.size - videos.size

    fun setNameFilters(filters: List<String>) {
        if (filters == nameFilters) return
        nameFilters = filters
        refresh()
    }

    private fun refresh() {
        videos = sorted(all.filter { v -> val n = Project.fileNameOf(v.src); nameFilters.none { Project.videoNameMatches(n, it) } })
        val shown = videos.mapTo(HashSet()) { it.key }
        selectedSrcs.retainAll(shown)
        notifyDataSetChanged()
        onChanged()
    }
    val selected: List<Video> get() = videos.filter { it.key in selectedSrcs }
    val allSelected: Boolean get() = videos.isNotEmpty() && videos.all { it.key in selectedSrcs }

    /** Folder for a video, looked up by its address (as the downloader asks). */
    fun folderOf(src: String): String? = folderBySrc[all.firstOrNull { it.src == src }?.key ?: src]

    /** How a username is shown (connected users show their group's name). */
    var displayName: (String) -> String = { it }

    /** Gives these videos [name] as their username/folder, replacing what they had. */
    fun setFolder(list: List<Video>, name: String) {
        list.forEach { folderBySrc[it.key] = name }
        notifyDataSetChanged()
    }

    /** File name to save a video as, or null to use the address's own name. */
    fun nameOf(src: String): String? = all.firstOrNull { it.src == src }?.name

    /** Replaces every video (e.g. to switch X quality), keeping order, selection and folders. */
    fun remap(f: (Video) -> Video) {
        all = all.map(f)
        refresh()
    }

    /** Keeps the videos already listed and adds new ones at the end. Returns how many were new. */
    fun merge(list: List<Video>): Int {
        val known = all.mapTo(HashSet()) { it.key }
        val added = list.filter { known.add(it.key) }
        currentFolder?.let { f -> added.forEach { folderBySrc.putIfAbsent(it.key, f) } }
        all = all + added
        val before = videos.size
        if (sort != Sort.PAGE) added.forEach { measure(it.src) }
        refresh()
        return videos.size - before
    }

    fun clear() {
        all = emptyList()
        videos = emptyList()
        selectedSrcs.clear()
        notifyDataSetChanged()
        onChanged()
    }

    fun selectAll(on: Boolean) {
        if (on) videos.forEach { selectedSrcs += it.key } else selectedSrcs.clear()
        notifyDataSetChanged()
        onChanged()
    }

    fun removeSelected() {
        all = all.filterNot { it.key in selectedSrcs }
        selectedSrcs.clear()
        refresh()
    }

    /**
     * Selection mode: tapping a row (thumbnail included) ticks it instead of playing it; a long
     * press ticks every row between the last tapped one and this one.
     */
    var selectMode = false
        set(v) { field = v; lastTapped = -1; notifyDataSetChanged() }
    private var lastTapped = -1

    fun shutdown() = pool.shutdownNow()

    override fun getItemCount() = videos.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_video, parent, false))

    override fun onBindViewHolder(h: Holder, position: Int) {
        val v = videos[position]
        val uri = Uri.parse(v.src)
        val info = infos[v.src]
        h.name.text = v.displayName
        h.resolution.text = when {
            info != null && info.width > 0 -> "${info.width} × ${info.height}"
            v.pageWidth > 0 -> "${v.pageWidth} × ${v.pageHeight}"
            info == null -> "Loading…"
            else -> "Resolution unknown"
        }
        h.detail.text = listOfNotNull(
            "MP4",
            info?.bytes?.takeIf { it > 0 }?.let(::formatBytes),
            (info?.durationMs?.takeIf { it > 0 } ?: v.durationMs.takeIf { it > 0 })?.let(::formatDuration),
            v.label ?: uri.host,
            folderBySrc[v.key]?.let { "▸ ${displayName(it)}" },
        ).joinToString(" · ")
        h.select.setOnCheckedChangeListener(null)
        h.select.isChecked = v.key in selectedSrcs
        h.select.setOnCheckedChangeListener { _, on ->
            if (on) selectedSrcs += v.key else selectedSrcs -= v.key
            h.itemView.isActivated = on
            lastTapped = h.bindingAdapterPosition
            onChanged()
        }
        h.itemView.isActivated = v.key in selectedSrcs
        if (selectMode) {
            h.itemView.setOnClickListener { h.select.toggle() }
            h.itemView.setOnLongClickListener {
                val pos = h.bindingAdapterPosition
                if (pos < 0) return@setOnLongClickListener true
                val from = if (lastTapped in videos.indices) minOf(lastTapped, pos) else pos
                val to = if (lastTapped in videos.indices) maxOf(lastTapped, pos) else pos
                for (i in from..to) selectedSrcs += videos[i].key
                lastTapped = pos
                notifyItemRangeChanged(from, to - from + 1)
                onChanged()
                true
            }
        } else {
            h.itemView.setOnClickListener { onPlay(v) }
            h.itemView.setOnLongClickListener { h.select.toggle(); true }
        }
        val thumb = thumbs.get(v.src)
        h.thumb.setImageBitmap(thumb)
        h.thumbLabel.text = when {
            thumb != null -> ""
            info == null -> "…"
            else -> "▶"
        }
        // Measure on first view; fetch the thumbnail again if it was evicted from the cache.
        if (info == null) measure(v.src)
        else if (thumb == null && v.src !in noThumb) measure(v.src, thumbOnly = true, poster = v.poster)
    }

    private fun measure(src: String, thumbOnly: Boolean = false, poster: String? = null) {
        if (!inFlight.add(src)) return
        val ref = referer
        val posterUrl = poster ?: all.firstOrNull { it.src == src }?.poster.orEmpty()
        pool.execute {
            val headers = HashMap<String, String>().apply {
                put("User-Agent", userAgent)
                if (ref.isNotEmpty()) put("Referer", ref)
                CookieManager.getInstance().getCookie(src)?.let { put("Cookie", it) }
            }
            var thumb: Bitmap? = posterUrl.takeIf { it.isNotBlank() }?.let { p -> runCatching { fetchPoster(p, headers) }.getOrNull() }
            val bytes = if (thumbOnly) -1L else runCatching { size(src, headers) }.getOrDefault(-1L)
            var w = 0; var h = 0; var dur = 0L
            if (!thumbOnly || thumb == null) runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(src, headers)
                    if (thumb == null) thumb = runCatching {
                        (r.getFrameAtTime(1_000_000, MediaMetadataRetriever.OPTION_CLOSEST_SYNC)
                            ?: r.getFrameAtTime())?.let(::scaleDown)
                    }.getOrNull()
                    w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
                } finally { r.release() }
            }
            main.post {
                inFlight.remove(src)
                if (thumb != null) thumbs.put(src, thumb) else noThumb += src
                if (!thumbOnly) infos[src] = Info(w, h, bytes, dur)
                if (sort != Sort.PAGE) {
                    // Re-sort as measurements arrive, a few times a second at most.
                    main.removeCallbacks(refreshRunnable)
                    main.postDelayed(refreshRunnable, 400)
                } else {
                    val idx = videos.indexOfFirst { it.src == src }
                    if (idx >= 0) notifyItemChanged(idx)
                }
            }
        }
    }

    private fun fetchPoster(url: String, headers: Map<String, String>): Bitmap? {
        val conn = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 15_000; readTimeout = 15_000
            headers.forEach { (k, v) -> if (k != "Cookie") setRequestProperty(k, v) }
            CookieManager.getInstance().getCookie(url)?.let { setRequestProperty("Cookie", it) }
        }
        try {
            if (conn.responseCode !in 200..299) return null
            val data = conn.inputStream.use { it.readBytes() }
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(data, 0, data.size, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= THUMB_PX) sample *= 2
            return BitmapFactory.decodeByteArray(data, 0, data.size, BitmapFactory.Options().apply { inSampleSize = sample })
        } finally { conn.disconnect() }
    }

    private fun scaleDown(b: Bitmap): Bitmap {
        if (b.width <= THUMB_PX) return b
        val s = Bitmap.createScaledBitmap(b, THUMB_PX, (b.height.toLong() * THUMB_PX / b.width).toInt().coerceAtLeast(1), true)
        if (s !== b) b.recycle()
        return s
    }

    /** File size from a HEAD request, or from a one-byte range request if the server won't say. */
    private fun size(src: String, headers: Map<String, String>): Long {
        fun open(method: String) = (URL(src).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 15_000; readTimeout = 15_000
            instanceFollowRedirects = true
            headers.forEach { (k, v) -> setRequestProperty(k, v) }
        }
        val head = open("HEAD")
        try {
            val n = head.getHeaderFieldLong("Content-Length", -1)
            if (head.responseCode in 200..299 && n > 0) return n
        } finally { head.disconnect() }
        val get = open("GET").apply { setRequestProperty("Range", "bytes=0-0") }
        try {
            get.responseCode
            return get.getHeaderField("Content-Range")?.substringAfterLast('/')?.toLongOrNull() ?: -1
        } finally { get.disconnect() }
    }

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val select: CheckBox = v.findViewById(R.id.select)
        val thumb: ImageView = v.findViewById(R.id.thumb)
        val thumbLabel: TextView = v.findViewById(R.id.thumb_label)
        val name: TextView = v.findViewById(R.id.name)
        val resolution: TextView = v.findViewById(R.id.resolution)
        val detail: TextView = v.findViewById(R.id.detail)
    }

    companion object {
        private const val THUMB_PX = 320

        fun formatBytes(n: Long): String = when {
            n >= 1024L * 1024 * 1024 -> String.format("%.2f GB", n / 1073741824.0)
            n >= 1024 * 1024 -> String.format("%.1f MB", n / 1048576.0)
            n >= 1024 -> "${n / 1024} KB"
            else -> "$n B"
        }

        fun formatDuration(ms: Long): String {
            val s = ms / 1000
            return if (s >= 3600) String.format("%d:%02d:%02d", s / 3600, s / 60 % 60, s % 60)
            else String.format("%d:%02d", s / 60, s % 60)
        }
    }
}
