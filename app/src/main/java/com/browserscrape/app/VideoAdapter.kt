package com.browserscrape.app

import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.widget.CheckBox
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

    data class Video(val src: String, val poster: String, val pageWidth: Int = 0, val pageHeight: Int = 0)

    private data class Info(val width: Int, val height: Int, val bytes: Long, val durationMs: Long)

    /** Every collected video; [videos] is what the name filter lets through. */
    private var all: List<Video> = emptyList()
    private var videos: List<Video> = emptyList()
    private var nameFilters: List<String> = emptyList()
    private val selectedSrcs = LinkedHashSet<String>()
    private val folderBySrc = HashMap<String, String>()
    private val infos = HashMap<String, Info>()
    private val inFlight = HashSet<String>()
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
        videos = all.filter { v -> val n = Project.fileNameOf(v.src); nameFilters.none { Project.videoNameMatches(n, it) } }
        val shown = videos.mapTo(HashSet()) { it.src }
        selectedSrcs.retainAll(shown)
        notifyDataSetChanged()
        onChanged()
    }
    val selected: List<Video> get() = videos.filter { it.src in selectedSrcs }
    val allSelected: Boolean get() = videos.isNotEmpty() && videos.all { it.src in selectedSrcs }

    fun folderOf(src: String): String? = folderBySrc[src]

    /** Keeps the videos already listed and adds new ones at the end. Returns how many were new. */
    fun merge(list: List<Video>): Int {
        val known = all.mapTo(HashSet()) { it.src }
        val added = list.filter { known.add(it.src) }
        currentFolder?.let { f -> added.forEach { folderBySrc.putIfAbsent(it.src, f) } }
        all = all + added
        val before = videos.size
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
        if (on) videos.forEach { selectedSrcs += it.src } else selectedSrcs.clear()
        notifyDataSetChanged()
        onChanged()
    }

    fun removeSelected() {
        all = all.filterNot { it.src in selectedSrcs }
        selectedSrcs.clear()
        refresh()
    }

    fun shutdown() = pool.shutdownNow()

    override fun getItemCount() = videos.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_video, parent, false))

    override fun onBindViewHolder(h: Holder, position: Int) {
        val v = videos[position]
        val uri = Uri.parse(v.src)
        val info = infos[v.src]
        h.name.text = Project.fileNameOf(v.src).ifEmpty { v.src }
        h.resolution.text = when {
            info != null && info.width > 0 -> "${info.width} × ${info.height}"
            v.pageWidth > 0 -> "${v.pageWidth} × ${v.pageHeight}"
            info == null -> "Loading…"
            else -> "Resolution unknown"
        }
        h.detail.text = listOfNotNull(
            "MP4",
            info?.bytes?.takeIf { it > 0 }?.let(::formatBytes),
            info?.durationMs?.takeIf { it > 0 }?.let(::formatDuration),
            uri.host,
            folderBySrc[v.src]?.let { "▸ $it" },
        ).joinToString(" · ")
        h.select.setOnCheckedChangeListener(null)
        h.select.isChecked = v.src in selectedSrcs
        h.select.setOnCheckedChangeListener { _, on ->
            if (on) selectedSrcs += v.src else selectedSrcs -= v.src
            onChanged()
        }
        h.itemView.setOnClickListener { onPlay(v) }
        if (info == null) measure(v.src)
    }

    private fun measure(src: String) {
        if (!inFlight.add(src)) return
        val ref = referer
        pool.execute {
            val headers = HashMap<String, String>().apply {
                put("User-Agent", userAgent)
                if (ref.isNotEmpty()) put("Referer", ref)
                CookieManager.getInstance().getCookie(src)?.let { put("Cookie", it) }
            }
            val bytes = runCatching { size(src, headers) }.getOrDefault(-1L)
            var w = 0; var h = 0; var dur = 0L
            runCatching {
                val r = MediaMetadataRetriever()
                try {
                    r.setDataSource(src, headers)
                    w = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
                    h = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
                    dur = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
                    val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
                    if (rot == 90 || rot == 270) { val t = w; w = h; h = t }
                } finally { r.release() }
            }
            main.post {
                inFlight.remove(src)
                infos[src] = Info(w, h, bytes, dur)
                val idx = videos.indexOfFirst { it.src == src }
                if (idx >= 0) notifyItemChanged(idx)
            }
        }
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
        val name: TextView = v.findViewById(R.id.name)
        val resolution: TextView = v.findViewById(R.id.resolution)
        val detail: TextView = v.findViewById(R.id.detail)
    }

    companion object {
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
