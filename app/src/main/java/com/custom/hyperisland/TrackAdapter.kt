package com.custom.hyperisland

import android.graphics.Color
import android.graphics.Outline
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.ViewOutlineProvider
import android.widget.Button
import android.widget.CheckBox
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class TrackAdapter(
    private val onTrackClick: (position: Int, track: AudioTrack) -> Unit,
    private val onMenuClick: (track: AudioTrack) -> Unit,
    private val onSelectionChanged: (selectedTracks: List<AudioTrack>) -> Unit
) : RecyclerView.Adapter<TrackAdapter.TrackViewHolder>() {

    private val adapterScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var tracks: List<AudioTrack> = emptyList()
    private var activeTrackId: String? = null
    private var endPaddingPx: Int = 0

    fun setEndPaddingPx(px: Int) {
        if (endPaddingPx != px) {
            endPaddingPx = px
            notifyDataSetChanged()
        }
    }

    private var isMultiSelectMode: Boolean = false
    private val selectedTracksOrder = mutableListOf<AudioTrack>()

    fun submitList(newTracks: List<AudioTrack>) {
        tracks = newTracks
        notifyDataSetChanged()
    }

    fun exitMultiSelect() {
        if (!isMultiSelectMode && selectedTracksOrder.isEmpty()) return
        isMultiSelectMode = false
        selectedTracksOrder.clear()
        onSelectionChanged(emptyList())
        notifyDataSetChanged()
    }

    private fun toggleSelection(track: AudioTrack) {
        val existingIdx = selectedTracksOrder.indexOfFirst { it.id == track.id }
        if (existingIdx >= 0) {
            selectedTracksOrder.removeAt(existingIdx)
        } else {
            selectedTracksOrder.add(track)
        }
        if (selectedTracksOrder.isEmpty()) {
            isMultiSelectMode = false
        }
        onSelectionChanged(selectedTracksOrder.toList())
        notifyDataSetChanged()
    }

    fun setActiveTrackId(mediaId: String?) {
        if (activeTrackId == mediaId) return
        activeTrackId = mediaId
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): TrackViewHolder {
        val ctx = parent.context
        val density = ctx.resources.displayMetrics.density
        fun dp(v: Int) = (v * density).toInt()

        val row = LinearLayout(ctx).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = RecyclerView.LayoutParams(
                RecyclerView.LayoutParams.MATCH_PARENT,
                RecyclerView.LayoutParams.WRAP_CONTENT
            ).apply {
                bottomMargin = dp(6)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#16161A"))
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
        }

        val cbSelect = CheckBox(ctx).apply {
            visibility = View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(6)
            }
        }

        val ivArt = ImageView(ctx).apply {
            scaleType = ImageView.ScaleType.CENTER_CROP
            layoutParams = LinearLayout.LayoutParams(dp(44), dp(44)).apply {
                marginEnd = dp(12)
            }
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(8).toFloat()
                setColor(Color.parseColor("#222228"))
            }
            outlineProvider = object : ViewOutlineProvider() {
                override fun getOutline(view: View, outline: Outline) {
                    outline.setRoundRect(0, 0, view.width, view.height, dp(8).toFloat())
                }
            }
            clipToOutline = true
        }

        val textCol = LinearLayout(ctx).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }

        val tvTitle = TextView(ctx).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }

        val tvSub = TextView(ctx).apply {
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(2), 0, 0)
        }

        val tvNowPlaying = TextView(ctx).apply {
            text = "♪ Now Playing"
            setTextColor(Color.parseColor("#D63649"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            visibility = View.GONE
            setPadding(0, dp(2), 0, 0)
        }

        textCol.addView(tvTitle)
        textCol.addView(tvSub)
        textCol.addView(tvNowPlaying)

        val btnMenu = Button(ctx).apply {
            text = "⋮"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#222228"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply {
                marginStart = dp(8)
            }
            setPadding(0, 0, 0, 0)
        }

        row.addView(cbSelect)
        row.addView(ivArt)
        row.addView(textCol)
        row.addView(btnMenu)

        return TrackViewHolder(row, cbSelect, ivArt, tvTitle, tvSub, tvNowPlaying, btnMenu)
    }

    override fun onBindViewHolder(holder: TrackViewHolder, position: Int) {
        val track = tracks[position]
        val isActive = track.id.toString() == activeTrackId
        val isSelected = selectedTracksOrder.any { it.id == track.id }
        val density = holder.itemView.resources.displayMetrics.density

        holder.itemView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * density
            setColor(Color.parseColor(if (isActive) "#2A1419" else "#16161A"))
            if (isActive) {
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#D63649"))
            }
        }
        holder.itemView.setPadding(
            holder.itemView.paddingLeft,
            holder.itemView.paddingTop,
            endPaddingPx.coerceAtLeast((10 * density).toInt()),
            holder.itemView.paddingBottom
        )

        holder.tvTitle.text = track.title
        holder.tvTitle.setTextColor(
            if (isActive) Color.parseColor("#D63649") else Color.WHITE
        )
        holder.tvNowPlaying.visibility = if (isActive) View.VISIBLE else View.GONE
        holder.tvSub.text = "${track.artist}  •  ${LocalMusicRepository.formatDuration(track.durationMs)}"

        // Async cached thumbnail loading
        holder.thumbJob?.cancel()
        holder.ivArt.tag = track.id
        val cached = ThumbnailCache.getCached(track.id)
        if (cached != null) {
            holder.ivArt.scaleType = ImageView.ScaleType.CENTER_CROP
            holder.ivArt.setPadding(0, 0, 0, 0)
            holder.ivArt.colorFilter = null
            holder.ivArt.setImageBitmap(cached)
        } else {
            val pad = (10 * density).toInt()
            holder.ivArt.scaleType = ImageView.ScaleType.CENTER_INSIDE
            holder.ivArt.setPadding(pad, pad, pad, pad)
            holder.ivArt.setImageResource(R.drawable.ic_music_note)
            holder.ivArt.setColorFilter(Color.parseColor("#6B7280"))
            val ctx = holder.itemView.context
            holder.thumbJob = adapterScope.launch {
                val bmp = ThumbnailCache.loadThumbnail(ctx, track.id, track.albumArtUri, track.contentUri)
                if (bmp != null && holder.ivArt.tag == track.id && holder.bindingAdapterPosition == position) {
                    holder.ivArt.scaleType = ImageView.ScaleType.CENTER_CROP
                    holder.ivArt.setPadding(0, 0, 0, 0)
                    holder.ivArt.colorFilter = null
                    holder.ivArt.setImageBitmap(bmp)
                }
            }
        }

        holder.cbSelect.visibility = if (isMultiSelectMode) View.VISIBLE else View.GONE
        holder.cbSelect.setOnCheckedChangeListener(null)
        holder.cbSelect.isChecked = isSelected
        holder.cbSelect.setOnCheckedChangeListener { _, _ -> toggleSelection(track) }

        holder.btnMenu.visibility = if (isMultiSelectMode) View.GONE else View.VISIBLE

        holder.itemView.setOnClickListener {
            if (isMultiSelectMode) {
                toggleSelection(track)
            } else {
                onTrackClick(position, track)
            }
        }
        holder.itemView.setOnLongClickListener {
            if (!isMultiSelectMode) {
                isMultiSelectMode = true
                toggleSelection(track)
                true
            } else {
                false
            }
        }
        holder.btnMenu.setOnClickListener { onMenuClick(track) }
    }

    override fun getItemCount(): Int = tracks.size

    class TrackViewHolder(
        itemView: LinearLayout,
        val cbSelect: CheckBox,
        val ivArt: ImageView,
        val tvTitle: TextView,
        val tvSub: TextView,
        val tvNowPlaying: TextView,
        val btnMenu: Button,
        var thumbJob: Job? = null
    ) : RecyclerView.ViewHolder(itemView)
}
