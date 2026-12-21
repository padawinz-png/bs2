package com.browserscrape.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.os.Handler
import android.os.Looper
import android.util.LruCache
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
 * Images tab: thumbnail, real resolution, file type and size, a checkbox for bulk download,
 * and Download / Block buttons. Hides blocked images and those below the project's minimums.
 */
class ImageAdapter(
    context: Context,
    private val userAgent: String,
    private val onOpen: (Image) -> Unit,
    /** Called when the header text or the selection changes. */
    private val onChanged: () -> Unit,
) : RecyclerView.Adapter<ImageAdapter.Holder>() {

    data class Image(val src: String, val alt: String, val pageWidth: Int, val pageHeight: Int)

    /** Which images to hide: the project's blocked list and minimums (0 = no minimum). */
    data class Filter(val blocked: Set<String> = emptySet(), val minBytes: Long = 0, val minWidth: Int = 0, val minHeight: Int = 0)

    enum class Sort(val label: String) {
        PAGE("Page order"),
        SIZE_DESC("File size: largest first"),
        SIZE_ASC("File size: smallest first"),
        RES_DESC("Resolution: largest first"),
        RES_ASC("Resolution: smallest first"),
    }

    /** What we learn by fetching the image ourselves. */
    private data class Info(val width: Int, val height: Int, val bytes: Int, val mime: String?, val error: String?)

    var sort: Sort = Sort.PAGE
        private set
    var filter = Filter()
        private set
    var referer: String = ""
        private set

    private var pageOrder: List<Image> = emptyList()
    private var images: List<Image> = emptyList()
    private val selectedSrcs = LinkedHashSet<String>()
    /** Images taken off the list with Remove; Load doesn't bring them back until Clear or a new page. */
    private val removedSrcs = HashSet<String>()
    /** Folder name each image got when it was first loaded. Kept for the session, so reloads don't change it. */
    private val folderBySrc = HashMap<String, String>()

    /** Folder name given to images loaded from now on (null = none yet). */
    var currentFolder: String? = null

    fun folderOf(src: String): String? = folderBySrc[src]

    /** How a username is shown (connected users show their group's name). */
    var displayName: (String) -> String = { it }

    /** Gives one image a username/folder of its own (e.g. the owner of an Instagram post), unless it has one. */
    fun tagFolder(src: String, name: String) { folderBySrc.putIfAbsent(src, name) }

    /** Gives these images [name] as their username/folder, replacing what they had. */
    fun setFolder(list: List<Image>, name: String) {
        list.forEach { folderBySrc[it.src] = name }
        notifyDataSetChanged()
    }

    private fun tagFolders(list: List<Image>) {
        val f = currentFolder ?: return
        list.forEach { if (it.src !in folderBySrc) folderBySrc[it.src] = f }
    }

    /** Gives the current folder name to listed images that don't have one yet. */
    fun tagUntaggedWithCurrentFolder() {
        tagFolders(pageOrder)
        notifyDataSetChanged()
    }
    private val infos = HashMap<String, Info>()
    // An eighth of the app's memory (at least 32 MB), so a screenful of thumbnails is never evicted while it's
    // on screen, which made them blank out and load again (flicker).
    private val thumbs = object : LruCache<String, Bitmap>(maxOf(32L * 1024 * 1024, Runtime.getRuntime().maxMemory() / 8).toInt()) {
        override fun sizeOf(key: String, value: Bitmap) = value.byteCount
    }
    private val inFlight = HashSet<String>()
    private val pool = Executors.newFixedThreadPool(4)
    private val main = Handler(Looper.getMainLooper())
    private val thumbPx = (140 * context.resources.displayMetrics.density).toInt()
    private val refreshRunnable = Runnable { refresh() }

    init {
        // Stable ids let the grid keep each cell (and its picture) in place when the list is refreshed.
        setHasStableIds(true)
    }

    private val ids = HashMap<String, Long>()
    override fun getItemId(position: Int): Long = ids.getOrPut(images[position].src) { ids.size.toLong() }

    /** The images currently shown, in display order. */
    val visible: List<Image> get() = images
    val selected: List<Image> get() = images.filter { it.src in selectedSrcs }

    fun submit(list: List<Image>, pageUrl: String) {
        removedSrcs.clear()
        tagFolders(list)
        pageOrder = list
        referer = pageUrl
        selectedSrcs.retainAll(list.map { it.src }.toSet())
        refresh()
    }

    /** Keeps the images already listed and adds any new ones at the end (for pages that load more as you scroll). */
    fun merge(list: List<Image>, pageUrl: String) {
        val known = pageOrder.mapTo(HashSet()) { it.src }
        val added = list.filter { it.src !in removedSrcs && known.add(it.src) }
        tagFolders(added)
        pageOrder = pageOrder + added
        referer = pageUrl
        refresh()
    }

    /** Adds images (e.g. picked from the page) after the ones already listed. */
    fun add(list: List<Image>) {
        val known = pageOrder.mapTo(HashSet()) { it.src }
        list.forEach { removedSrcs -= it.src }
        val added = list.filter { known.add(it.src) }
        tagFolders(added)
        pageOrder = pageOrder + added
        refresh()
    }

    /** Takes these images off the list (used when an area is blocked). Returns how many were listed. */
    fun removeSrcs(srcs: Collection<String>): Int {
        val gone = srcs.toSet()
        val n = pageOrder.count { it.src in gone }
        selectedSrcs -= gone
        pageOrder = pageOrder.filterNot { it.src in gone }
        refresh()
        return n
    }

    /** Takes one image off the list, like Remove selected (from the preview's thumbs-down). */
    fun remove(src: String) {
        removedSrcs += src
        selectedSrcs -= src
        pageOrder = pageOrder.filterNot { it.src == src }
        refresh()
    }

    /**
     * Selection mode: a tap anywhere on a thumbnail ticks or unticks it instead of opening the
     * preview; a long press ticks everything between the last tapped thumbnail and this one.
     */
    var selectMode = false
        set(v) { field = v; lastTapped = -1; notifyDataSetChanged() }
    private var lastTapped = -1

    private fun toggle(src: String, position: Int) {
        if (!selectedSrcs.remove(src)) selectedSrcs += src
        lastTapped = position
        notifyItemChanged(position)
        onChanged()
    }

    private fun selectRange(position: Int) {
        val from = if (lastTapped in images.indices) minOf(lastTapped, position) else position
        val to = if (lastTapped in images.indices) maxOf(lastTapped, position) else position
        for (i in from..to) selectedSrcs += images[i].src
        lastTapped = position
        notifyItemRangeChanged(from, to - from + 1)
        onChanged()
    }

    /** Takes the ticked images off the list (not permanent, unlike Block). */
    fun removeSelected() {
        val gone = selected.map { it.src }.toSet()
        removedSrcs += gone
        selectedSrcs.clear()
        pageOrder = pageOrder.filterNot { it.src in gone }
        refresh()
    }

    /** Empties the list. The next Load starts fresh with whatever the page shows. */
    fun clear() {
        pageOrder = emptyList()
        removedSrcs.clear()
        selectedSrcs.clear()
        refresh()
    }

    fun setFilter(f: Filter) {
        filter = f
        refresh()
    }

    fun setSort(newSort: Sort) {
        sort = newSort
        refresh()
    }

    fun mimeOf(src: String): String? = infos[src]?.mime

    fun selectAll(on: Boolean) {
        if (on) images.forEach { selectedSrcs += it.src } else selectedSrcs.clear()
        notifyDataSetChanged()
        onChanged()
    }

    val allVisibleSelected: Boolean get() = images.isNotEmpty() && images.all { it.src in selectedSrcs }

    private val needsMeasuring get() = sort != Sort.PAGE || filter.minBytes > 0 || filter.minWidth > 0 || filter.minHeight > 0

    /** Re-applies filter and sort. Measures every image first when sorting or size/resolution minimums need it. */
    private fun refresh() {
        main.removeCallbacks(refreshRunnable)
        if (needsMeasuring) pageOrder.forEach { if (it.src !in infos) load(it.src) }
        val shown = pageOrder.filter(::passes)
        images = when (sort) {
            Sort.PAGE -> shown
            Sort.SIZE_DESC -> sortBy(shown, descending = true, key = ::bytes)
            Sort.SIZE_ASC -> sortBy(shown, descending = false, key = ::bytes)
            Sort.RES_DESC -> sortBy(shown, descending = true, key = ::pixels)
            Sort.RES_ASC -> sortBy(shown, descending = false, key = ::pixels)
        }
        notifyDataSetChanged()
        onChanged()
    }

    private fun passes(img: Image): Boolean {
        if (img.src in filter.blocked) return false
        if (filter.minBytes > 0) bytes(img)?.let { if (it < filter.minBytes) return false }
        if (filter.minWidth > 0 || filter.minHeight > 0) size(img)?.let { (w, h) -> if (w < filter.minWidth || h < filter.minHeight) return false }
        return true
    }

    /** Images whose value isn't known (yet) always go last, in page order. */
    private fun sortBy(list: List<Image>, descending: Boolean, key: (Image) -> Long?): List<Image> {
        val (known, unknown) = list.partition { key(it) != null }
        val sorted = known.sortedBy { key(it)!! }
        return (if (descending) sorted.reversed() else sorted) + unknown
    }

    private fun bytes(img: Image): Long? = infos[img.src]?.bytes?.takeIf { it > 0 }?.toLong()

    private fun size(img: Image): Pair<Int, Int>? {
        val info = infos[img.src]
        return when {
            info != null && info.width > 0 -> info.width to info.height
            img.pageWidth > 0 -> img.pageWidth to img.pageHeight
            else -> null
        }
    }

    private fun pixels(img: Image): Long? {
        val info = infos[img.src]
        return when {
            info != null && info.width > 0 -> info.width.toLong() * info.height
            img.pageWidth > 0 -> img.pageWidth.toLong() * img.pageHeight
            else -> null
        }
    }

    /** Header line, e.g. "40 shown · 12 hidden by filters · 3 blocked · measuring 20 of 55…" */
    fun summary(): String {
        val blocked = pageOrder.count { it.src in filter.blocked }
        val hiddenByMin = pageOrder.size - blocked - images.size
        val measured = pageOrder.count { it.src in infos }
        return buildList {
            add("${images.size} shown")
            if (hiddenByMin > 0) add("$hiddenByMin below minimum")
            if (blocked > 0) add("$blocked blocked")
            if (needsMeasuring && measured < pageOrder.size) add("measuring $measured of ${pageOrder.size}…")
        }.joinToString(" · ")
    }

    override fun getItemCount() = images.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_image, parent, false))

    override fun onBindViewHolder(h: Holder, position: Int) {
        val img = images[position]

        h.select.setOnCheckedChangeListener(null)
        h.select.isChecked = img.src in selectedSrcs
        h.overlay.visibility = if (img.src in selectedSrcs) View.VISIBLE else View.GONE
        h.select.setOnCheckedChangeListener { _, on ->
            if (on) selectedSrcs += img.src else selectedSrcs -= img.src
            h.overlay.visibility = if (on) View.VISIBLE else View.GONE
            lastTapped = h.bindingAdapterPosition
            onChanged()
        }
        if (selectMode) {
            // The whole cell is the tick box.
            val tap = View.OnClickListener { h.bindingAdapterPosition.takeIf { it >= 0 }?.let { toggle(img.src, it) } }
            val hold = View.OnLongClickListener { h.bindingAdapterPosition.takeIf { it >= 0 }?.let(::selectRange); true }
            h.thumb.setOnClickListener(tap); h.itemView.setOnClickListener(tap)
            h.thumb.setOnLongClickListener(hold); h.itemView.setOnLongClickListener(hold)
        } else {
            h.thumb.setOnClickListener { onOpen(img) }
            h.thumb.setOnLongClickListener { h.select.toggle(); true }
            h.itemView.setOnClickListener(null); h.itemView.isClickable = false
            h.itemView.setOnLongClickListener(null); h.itemView.isLongClickable = false
        }

        val info = infos[img.src]
        val bmp = thumbs.get(img.src)
        // Setting the same picture again is skipped, so a rebind doesn't redraw it.
        if (h.shownSrc != img.src || h.shownBmp !== bmp) {
            h.thumb.setImageBitmap(bmp)
            h.shownSrc = img.src
            h.shownBmp = bmp
        }
        h.thumbLabel.text = when {
            bmp != null -> ""
            info?.error != null -> "No preview"
            info != null -> (info.mime?.substringAfter('/')?.uppercase() ?: "?")
            else -> "…"
        }
        h.resolution.text = when {
            info != null && info.width > 0 -> "${info.width} × ${info.height}"
            img.pageWidth > 0 -> "${img.pageWidth} × ${img.pageHeight}"
            info == null -> "Loading…"
            else -> "Resolution unknown"
        }
        val folder = folderBySrc[img.src]
        h.folder.text = folder?.let { "▸ ${displayName(it)}" }.orEmpty()
        h.folder.visibility = if (folder != null) View.VISIBLE else View.GONE
        h.details.text = when {
            info == null -> ""
            info.error != null -> info.error
            else -> listOfNotNull(
                info.mime?.substringAfter('/')?.uppercase(),
                info.bytes.takeIf { it > 0 }?.let(::formatBytes)
            ).joinToString(" · ")
        }

        // Fetch on first view, or again if the thumbnail was evicted from the memory cache.
        if (info == null || (bmp == null && info.error == null && info.width > 0)) load(img.src)
    }

    private fun load(src: String) {
        if (!inFlight.add(src)) return
        pool.execute {
            val (info, thumb) = fetch(src)
            main.post {
                inFlight.remove(src)
                thumb?.let { thumbs.put(src, it) }
                infos[src] = info
                if (needsMeasuring) {
                    // Re-filter and re-sort as measurements arrive, a few times a second at most.
                    main.removeCallbacks(refreshRunnable)
                    main.postDelayed(refreshRunnable, 400)
                } else {
                    val idx = images.indexOfFirst { it.src == src }
                    if (idx >= 0) notifyItemChanged(idx)
                }
                onChanged()
            }
        }
    }

    /** Downloads the image (max 20 MB), reads its true size, and decodes a small thumbnail. */
    private fun fetch(src: String): Pair<Info, Bitmap?> = try {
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
            Info(0, 0, bytes.size, mime, if (mime?.contains("svg") == true) "SVG · ${formatBytes(bytes.size)}" else "Can't preview this format") to null
        } else {
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= thumbPx && bounds.outHeight / (sample * 2) >= thumbPx) sample *= 2
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
            // Scale down to thumbnail size so many more fit in the memory cache.
            val thumb = decoded?.let { b ->
                val scale = thumbPx.toFloat() / minOf(b.width, b.height)
                if (scale >= 1f) b else Bitmap.createScaledBitmap(b, maxOf(1, (b.width * scale).toInt()), maxOf(1, (b.height * scale).toInt()), true)
                    .also { if (it !== b) b.recycle() }
            }
            Info(bounds.outWidth, bounds.outHeight, bytes.size, mime ?: bounds.outMimeType, null) to thumb
        }
    } catch (e: Exception) {
        Info(0, 0, 0, null, e.message?.take(80) ?: "Failed to load") to null
    }

    fun shutdown() = pool.shutdownNow()

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val select: CheckBox = v.findViewById(R.id.select)
        val thumb: ImageView = v.findViewById(R.id.thumb)
        val thumbLabel: TextView = v.findViewById(R.id.thumb_label)
        val resolution: TextView = v.findViewById(R.id.resolution)
        val details: TextView = v.findViewById(R.id.details)
        val folder: TextView = v.findViewById(R.id.folder)
        val overlay: View = v.findViewById(R.id.sel_overlay)
        var shownSrc: String? = null
        var shownBmp: Bitmap? = null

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
