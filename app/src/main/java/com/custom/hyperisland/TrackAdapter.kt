package com.custom.hyperisland

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class TrackAdapter(
    private val onTrackClick: (position: Int, track: AudioTrack) -> Unit,
    private val onActionClick: (track: AudioTrack) -> Unit,
    private val onMenuClick: (track: AudioTrack) -> Unit,
    private val onSelectionChanged: (selectedTracks: List<AudioTrack>) -> Unit
) : RecyclerView.Adapter<TrackAdapter.TrackViewHolder>() {

    private var tracks: List<AudioTrack> = emptyList()
    private var activeTrackId: String? = null
    private var actionLabel: String = "+"
    private var endPaddingPx: Int = 0

    fun setEndPaddingPx(px: Int) {
        if (endPaddingPx != px) {
            endPaddingPx = px
            notifyDataSetChanged()
        }
    }
    private var isMultiSelectMode: Boolean = false
    private val selectedTracksOrder = mutableListOf<AudioTrack>()

    fun submitList(newTracks: List<AudioTrack>, actionButtonText: String = "+") {
        tracks = newTracks
        actionLabel = actionButtonText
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
                setColor(Color.parseColor("#1B1E26"))
            }
            setPadding(dp(14), dp(10), dp(10), dp(10))
        }

        val cbSelect = CheckBox(ctx).apply {
            visibility = android.view.View.GONE
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply {
                marginEnd = dp(6)
            }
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
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            typeface = Typeface.DEFAULT_BOLD
            visibility = android.view.View.GONE
            setPadding(0, dp(2), 0, 0)
        }

        textCol.addView(tvTitle)
        textCol.addView(tvSub)
        textCol.addView(tvNowPlaying)

        val btnAction = Button(ctx).apply {
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#2A2F3D"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(36)).apply {
                marginStart = dp(8)
            }
            setPadding(0, 0, 0, 0)
        }

        val btnMenu = Button(ctx).apply {
            text = "⋮"
            isAllCaps = false
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            typeface = Typeface.DEFAULT_BOLD
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(10).toFloat()
                setColor(Color.parseColor("#2A2F3D"))
            }
            layoutParams = LinearLayout.LayoutParams(dp(34), dp(36)).apply {
                marginStart = dp(6)
            }
            setPadding(0, 0, 0, 0)
        }

        row.addView(cbSelect)
        row.addView(textCol)
        row.addView(btnAction)
        row.addView(btnMenu)

        return TrackViewHolder(row, cbSelect, tvTitle, tvSub, tvNowPlaying, btnAction, btnMenu)
    }

    override fun onBindViewHolder(holder: TrackViewHolder, position: Int) {
        val track = tracks[position]
        val isActive = track.id.toString() == activeTrackId
        val isSelected = selectedTracksOrder.any { it.id == track.id }
        val density = holder.itemView.resources.displayMetrics.density

        holder.itemView.background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = 14f * density
            setColor(Color.parseColor(if (isActive) "#1A2838" else "#1B1E26"))
            if (isActive) {
                setStroke((1f * density).toInt().coerceAtLeast(1), Color.parseColor("#38BDF8"))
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
            if (isActive) Color.parseColor("#38BDF8") else Color.WHITE
        )
        holder.tvNowPlaying.visibility = if (isActive) android.view.View.VISIBLE else android.view.View.GONE
        holder.tvSub.text = "${track.artist}  •  ${LocalMusicRepository.formatDuration(track.durationMs)}"
        holder.btnAction.text = actionLabel

        holder.cbSelect.visibility = if (isMultiSelectMode) android.view.View.VISIBLE else android.view.View.GONE
        holder.cbSelect.setOnCheckedChangeListener(null)
        holder.cbSelect.isChecked = isSelected
        holder.cbSelect.setOnCheckedChangeListener { _, _ -> toggleSelection(track) }

        holder.btnAction.visibility = if (isMultiSelectMode) android.view.View.GONE else android.view.View.VISIBLE
        holder.btnMenu.visibility = if (isMultiSelectMode) android.view.View.GONE else android.view.View.VISIBLE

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
        holder.btnAction.setOnClickListener { onActionClick(track) }
        holder.btnMenu.setOnClickListener { onMenuClick(track) }
    }

    override fun getItemCount(): Int = tracks.size

    class TrackViewHolder(
        itemView: LinearLayout,
        val cbSelect: CheckBox,
        val tvTitle: TextView,
        val tvSub: TextView,
        val tvNowPlaying: TextView,
        val btnAction: Button,
        val btnMenu: Button
    ) : RecyclerView.ViewHolder(itemView)
}
