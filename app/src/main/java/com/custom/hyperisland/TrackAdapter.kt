package com.custom.hyperisland

import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView

class TrackAdapter(
    private val onTrackClick: (position: Int, track: AudioTrack) -> Unit,
    private val onActionClick: (track: AudioTrack) -> Unit
) : RecyclerView.Adapter<TrackAdapter.TrackViewHolder>() {

    private var tracks: List<AudioTrack> = emptyList()
    private var activeTrackId: String? = null
    private var actionLabel: String = "+"

    fun submitList(newTracks: List<AudioTrack>, actionButtonText: String = "+") {
        tracks = newTracks
        actionLabel = actionButtonText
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

        textCol.addView(tvTitle)
        textCol.addView(tvSub)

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

        row.addView(textCol)
        row.addView(btnAction)

        return TrackViewHolder(row, tvTitle, tvSub, btnAction)
    }

    override fun onBindViewHolder(holder: TrackViewHolder, position: Int) {
        val track = tracks[position]
        val isActive = track.id.toString() == activeTrackId

        holder.tvTitle.text = track.title
        holder.tvTitle.setTextColor(
            if (isActive) Color.parseColor("#38BDF8") else Color.WHITE
        )
        holder.tvSub.text = "${track.artist}  •  ${LocalMusicRepository.formatDuration(track.durationMs)}"
        holder.btnAction.text = actionLabel

        holder.itemView.setOnClickListener { onTrackClick(position, track) }
        holder.btnAction.setOnClickListener { onActionClick(track) }
    }

    override fun getItemCount(): Int = tracks.size

    class TrackViewHolder(
        itemView: LinearLayout,
        val tvTitle: TextView,
        val tvSub: TextView,
        val btnAction: Button
    ) : RecyclerView.ViewHolder(itemView)
}
