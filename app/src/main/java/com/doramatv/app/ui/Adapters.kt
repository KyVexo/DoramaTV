package com.doramatv.app.ui

import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.ProgressBar
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.doramatv.app.R
import com.doramatv.app.data.EpisodeItem
import com.doramatv.app.data.GenreDef
import com.doramatv.app.data.MediaItem
import com.doramatv.app.data.Prefs
import com.doramatv.app.util.ImageLoader

internal fun applyTvFocusScale(view: View, lowRam: Boolean, scale: Float = 1.045f) {
    view.setOnFocusChangeListener { v, hasFocus ->
        if (lowRam) {
            v.scaleX = 1f
            v.scaleY = 1f
            v.elevation = if (hasFocus) 6f else 0f
        } else {
            val target = if (hasFocus) scale else 1f
            v.animate().scaleX(target).scaleY(target).setDuration(110L).start()
            v.elevation = if (hasFocus) 10f else 0f
        }
    }
}

class PosterAdapter(
    private val imageLoader: ImageLoader,
    private val prefs: Prefs,
    private val fillGridWidth: Boolean = false,
    private val progressMap: Map<String, Int> = emptyMap(),
    private val onClick: (MediaItem) -> Unit
) : RecyclerView.Adapter<PosterAdapter.VH>() {

    private val items = ArrayList<MediaItem>()

    fun submit(list: List<MediaItem>) {
        items.clear()
        items.addAll(list)
        notifyDataSetChanged()
    }

    fun appendItems(more: List<MediaItem>): Int {
        if (more.isEmpty()) return 0
        val existing = items.map { "${it.isMovie}_${it.id}" }.toHashSet()
        val fresh = more.filter { existing.add("${it.isMovie}_${it.id}") }
        if (fresh.isEmpty()) return 0
        val start = items.size
        items.addAll(fresh)
        notifyItemRangeInserted(start, fresh.size)
        return fresh.size
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val surface: View = v.findViewById(R.id.cardSurface)
        val image: ImageView = v.findViewById(R.id.cardImage)
        val badge: TextView = v.findViewById(R.id.cardBadge)
        val title: TextView = v.findViewById(R.id.cardTitle)
        val meta: TextView = v.findViewById(R.id.cardMeta)
        val progress: ProgressBar = v.findViewById(R.id.cardProgress)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_poster, parent, false)
        if (fillGridWidth) {
            val lp = v.layoutParams as RecyclerView.LayoutParams
            lp.width = ViewGroup.LayoutParams.MATCH_PARENT
            lp.marginEnd = (6 * parent.resources.displayMetrics.density).toInt()
            lp.marginStart = (6 * parent.resources.displayMetrics.density).toInt()
            lp.bottomMargin = (14 * parent.resources.displayMetrics.density).toInt()
            v.layoutParams = lp
        }
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.surface.clipToOutline = true
        holder.title.text = item.title
        holder.meta.text = listOfNotNull(
            item.country.takeIf { it.isNotEmpty() },
            item.year.takeIf { it.isNotEmpty() }
        ).joinToString(" · ").ifEmpty { item.kindLabel }

        val badgeText = item.badge ?: if (item.isMovie) "PELÍCULA" else "DORAMA"
        holder.badge.text = badgeText
        holder.badge.visibility = if (badgeText.isNotEmpty()) View.VISIBLE else View.GONE

        val pct = progressMap[item.slug] ?: 0
        if (pct > 0) {
            holder.progress.visibility = View.VISIBLE
            holder.progress.progress = pct
        } else {
            holder.progress.visibility = View.GONE
        }

        imageLoader.load(item.poster.ifEmpty { item.backdrop }, holder.image, 260, 380)
        applyTvFocusScale(holder.surface, prefs.lowRamMode)
        holder.surface.setOnClickListener { onClick(item) }
    }

    override fun getItemCount(): Int = items.size
}

class WideCardAdapter(
    private val imageLoader: ImageLoader,
    private val prefs: Prefs,
    private val progressMap: Map<String, Int> = emptyMap(),
    private val onLongClick: ((MediaItem) -> Unit)? = null,
    private val onClick: (MediaItem) -> Unit
) : RecyclerView.Adapter<WideCardAdapter.VH>() {

    private var items: List<MediaItem> = emptyList()

    fun submit(list: List<MediaItem>) {
        items = list
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val image: ImageView = v.findViewById(R.id.wideImage)
        val badge: TextView = v.findViewById(R.id.wideBadge)
        val title: TextView = v.findViewById(R.id.wideTitle)
        val subtitle: TextView = v.findViewById(R.id.wideSubtitle)
        val progress: ProgressBar = v.findViewById(R.id.wideProgress)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_wide_card, parent, false)
        v.clipToOutline = true
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val item = items[position]
        holder.title.text = item.title
        holder.badge.text = item.badge ?: if (item.isMovie) "PELÍCULA" else "${item.seasonNumber}x${item.episodeNumber}"
        holder.subtitle.text = if (item.isMovie) {
            "Película · ${item.year.ifEmpty { "HD" }}"
        } else {
            "T${item.seasonNumber} · Capítulo ${item.episodeNumber}"
        }
        val pct = progressMap[item.slug] ?: 0
        if (pct > 0) {
            holder.progress.visibility = View.VISIBLE
            holder.progress.progress = pct
        } else {
            holder.progress.visibility = View.GONE
        }
        imageLoader.load(item.backdrop ?: item.poster, holder.image, 440, 250)
        applyTvFocusScale(holder.itemView, prefs.lowRamMode)
        holder.itemView.setOnClickListener { onClick(item) }
        holder.itemView.setOnLongClickListener {
            if (onLongClick != null) {
                onLongClick.invoke(item)
                true
            } else false
        }
    }

    override fun getItemCount(): Int = items.size
}

class EpisodeAdapter(
    private val imageLoader: ImageLoader,
    private val prefs: Prefs,
    private val seriesSlug: String,
    private val onLongClick: ((EpisodeItem) -> Unit)? = null,
    private val onClick: (EpisodeItem) -> Unit
) : RecyclerView.Adapter<EpisodeAdapter.VH>() {

    private var items: List<EpisodeItem> = emptyList()

    fun submit(list: List<EpisodeItem>) {
        items = list
        notifyDataSetChanged()
    }

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val still: ImageView = v.findViewById(R.id.epStill)
        val title: TextView = v.findViewById(R.id.epTitle)
        val code: TextView = v.findViewById(R.id.epCode)
        val watchedBadge: TextView = v.findViewById(R.id.epWatchedBadge)
        val progress: ProgressBar = v.findViewById(R.id.epProgress)
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_episode, parent, false)
        v.clipToOutline = true
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val ep = items[position]
        holder.title.text = "Capítulo ${ep.episodeNumber}"
        holder.code.text = "${ep.seasonNumber}x${ep.episodeNumber}"
        val state = prefs.getEpisodeProgress(seriesSlug, ep.seasonNumber, ep.episodeNumber)
        if (state?.watched == true) {
            holder.watchedBadge.visibility = View.VISIBLE
            holder.progress.visibility = View.GONE
        } else if (state != null && state.percent > 2) {
            holder.watchedBadge.visibility = View.GONE
            holder.progress.visibility = View.VISIBLE
            holder.progress.progress = state.percent
        } else {
            holder.watchedBadge.visibility = View.GONE
            holder.progress.visibility = View.GONE
        }
        imageLoader.load(ep.stillUrl, holder.still, 400, 225)
        applyTvFocusScale(holder.itemView, prefs.lowRamMode, 1.035f)
        holder.itemView.setOnClickListener { onClick(ep) }
        holder.itemView.setOnLongClickListener {
            if (onLongClick != null) {
                onLongClick.invoke(ep)
                notifyItemChanged(holder.bindingAdapterPosition)
                true
            } else false
        }
    }

    override fun getItemCount(): Int = items.size
}

class GenreAdapter(
    private val genres: List<GenreDef>,
    private val imageLoader: ImageLoader,
    private val prefs: Prefs,
    private var coverUrls: Map<String, String> = emptyMap(),
    private val onClick: (GenreDef) -> Unit
) : RecyclerView.Adapter<GenreAdapter.VH>() {

    class VH(v: View) : RecyclerView.ViewHolder(v) {
        val card: View = v.findViewById(R.id.genreCard)
        val image: ImageView = v.findViewById(R.id.genreImage)
        val overlay: View = v.findViewById(R.id.genreOverlay)
        val title: TextView = v.findViewById(R.id.genreTitle)
    }

    fun updateCovers(newCovers: Map<String, String>) {
        val prev = coverUrls
        coverUrls = newCovers
        genres.forEachIndexed { idx, g ->
            if (prev[g.slug] != newCovers[g.slug]) {
                notifyItemChanged(idx, PAYLOAD_COVER)
            }
        }
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_genre, parent, false)
        v.clipToOutline = true
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int, payloads: MutableList<Any>) {
        if (payloads.contains(PAYLOAD_COVER)) {
            val g = genres[position]
            val coverUrl = coverUrls[g.slug]
            if (!coverUrl.isNullOrEmpty()) {
                imageLoader.load(coverUrl, holder.image, reqWidth = 360, reqHeight = 200)
            }
            return
        }
        super.onBindViewHolder(holder, position, payloads)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val g = genres[position]
        val coverUrl = coverUrls[g.slug]

        val fallbackGrad = GradientDrawable(
            GradientDrawable.Orientation.TL_BR,
            intArrayOf(g.startColor, g.endColor)
        )
        holder.image.setImageDrawable(fallbackGrad)
        if (!coverUrl.isNullOrEmpty()) {
            imageLoader.load(coverUrl, holder.image, reqWidth = 360, reqHeight = 200)
        }

        val tintedStart = Color.argb(96, Color.red(g.startColor), Color.green(g.startColor), Color.blue(g.startColor))
        val darkBottom = Color.argb(225, 7, 7, 13)
        holder.overlay.background = GradientDrawable(
            GradientDrawable.Orientation.TOP_BOTTOM,
            intArrayOf(tintedStart, darkBottom)
        )

        holder.title.text = g.name
        applyTvFocusScale(holder.card, prefs.lowRamMode)
        holder.card.setOnClickListener { onClick(g) }
    }

    override fun getItemCount(): Int = genres.size

    companion object {
        private const val PAYLOAD_COVER = "cover"
    }
}

class KeyboardAdapter(
    private val keys: List<String>,
    private val prefs: Prefs,
    private val onKey: (String) -> Unit
) : RecyclerView.Adapter<KeyboardAdapter.VH>() {

    class VH(val text: TextView) : RecyclerView.ViewHolder(text)

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): VH {
        val v = LayoutInflater.from(parent.context).inflate(R.layout.item_key, parent, false) as TextView
        return VH(v)
    }

    override fun onBindViewHolder(holder: VH, position: Int) {
        val k = keys[position]
        holder.text.text = k
        applyTvFocusScale(holder.text, prefs.lowRamMode, 1.06f)
        holder.text.setOnClickListener { onKey(k) }
    }

    override fun getItemCount(): Int = keys.size
}
