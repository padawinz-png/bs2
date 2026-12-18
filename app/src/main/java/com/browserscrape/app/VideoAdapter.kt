package com.browserscrape.app

import android.net.Uri
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.CheckBox
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

/** Video tab: .mp4 videos collected with Load. Tap a row to play; tick to download. */
class VideoAdapter(
    private val onPlay: (Video) -> Unit,
    private val onChanged: () -> Unit,
) : RecyclerView.Adapter<VideoAdapter.Holder>() {

    data class Video(val src: String, val poster: String)

    private var videos: List<Video> = emptyList()
    private val selectedSrcs = LinkedHashSet<String>()
    private val folderBySrc = HashMap<String, String>()

    /** Folder name given to videos collected from now on. */
    var currentFolder: String? = null

    val visible: List<Video> get() = videos
    val selected: List<Video> get() = videos.filter { it.src in selectedSrcs }
    val allSelected: Boolean get() = videos.isNotEmpty() && videos.all { it.src in selectedSrcs }

    fun folderOf(src: String): String? = folderBySrc[src]

    /** Keeps the videos already listed and adds new ones at the end. Returns how many were new. */
    fun merge(list: List<Video>): Int {
        val known = videos.mapTo(HashSet()) { it.src }
        val added = list.filter { known.add(it.src) }
        currentFolder?.let { f -> added.forEach { folderBySrc.putIfAbsent(it.src, f) } }
        videos = videos + added
        notifyDataSetChanged()
        onChanged()
        return added.size
    }

    fun clear() {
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
        videos = videos.filterNot { it.src in selectedSrcs }
        selectedSrcs.clear()
        notifyDataSetChanged()
        onChanged()
    }

    override fun getItemCount() = videos.size

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int) =
        Holder(LayoutInflater.from(parent.context).inflate(R.layout.item_video, parent, false))

    override fun onBindViewHolder(h: Holder, position: Int) {
        val v = videos[position]
        val uri = Uri.parse(v.src)
        h.name.text = uri.lastPathSegment ?: v.src
        h.detail.text = listOfNotNull(uri.host, folderBySrc[v.src]?.let { "▸ $it" }).joinToString("  ")
        h.select.setOnCheckedChangeListener(null)
        h.select.isChecked = v.src in selectedSrcs
        h.select.setOnCheckedChangeListener { _, on ->
            if (on) selectedSrcs += v.src else selectedSrcs -= v.src
            onChanged()
        }
        h.itemView.setOnClickListener { onPlay(v) }
    }

    class Holder(v: View) : RecyclerView.ViewHolder(v) {
        val select: CheckBox = v.findViewById(R.id.select)
        val name: TextView = v.findViewById(R.id.name)
        val detail: TextView = v.findViewById(R.id.detail)
    }
}
