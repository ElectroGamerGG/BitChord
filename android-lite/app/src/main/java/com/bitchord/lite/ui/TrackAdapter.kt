package com.bitchord.lite.ui

import android.content.Context
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.RecyclerView
import com.bitchord.lite.R
import com.bitchord.lite.data.AppPrefs
import com.bitchord.lite.data.ArtworkLoader
import com.bitchord.lite.model.Track
import com.bitchord.lite.model.formatDuration

class TrackAdapter(
    private val onTrackClick: (List<Track>, Int) -> Unit,
    private val onTrackMore: (Track) -> Unit
) : RecyclerView.Adapter<TrackAdapter.ViewHolder>() {

    private var items: List<Track> = emptyList()
    private var currentTrackId: Long = -1L

    fun submitList(tracks: List<Track>) {
        items = tracks
        notifyDataSetChanged()
    }

    fun setCurrentTrackId(trackId: Long) {
        if (currentTrackId == trackId) return
        currentTrackId = trackId
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_track, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val track = items[position]
        val context: Context = holder.itemView.context
        val isCurrent = track.id == currentTrackId

        holder.tvTitle.text = track.title
        holder.tvTitle.setTextColor(
            ContextCompat.getColor(
                context,
                if (isCurrent) R.color.accent_red else R.color.text_primary
            )
        )
        holder.tvSubtitle.text = "${track.artist}  ·  ${formatDuration(track.durationMs)}"

        if (AppPrefs.isAlbumArtEnabled(context)) {
            ArtworkLoader.loadThumbnail(context, holder.ivThumb, track)
        } else {
            holder.ivThumb.setImageDrawable(null)
            holder.ivThumb.tag = null
            holder.ivThumb.visibility = View.GONE
        }

        holder.itemView.setOnClickListener {
            val adapterPos = holder.bindingAdapterPosition
            if (adapterPos != RecyclerView.NO_POSITION) {
                onTrackClick(items, adapterPos)
            }
        }
        holder.itemView.setOnLongClickListener {
            onTrackMore(track)
            true
        }
        holder.btnMore.setOnClickListener {
            onTrackMore(track)
        }
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val ivThumb: ImageView = view.findViewById(R.id.ivThumb)
        val tvTitle: TextView = view.findViewById(R.id.tvTrackTitle)
        val tvSubtitle: TextView = view.findViewById(R.id.tvTrackSubtitle)
        val btnMore: ImageButton = view.findViewById(R.id.btnTrackMore)
    }
}
