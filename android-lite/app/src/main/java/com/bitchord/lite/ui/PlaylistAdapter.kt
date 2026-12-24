package com.bitchord.lite.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bitchord.lite.R
import com.bitchord.lite.model.Playlist

class PlaylistAdapter(
    private val onPlaylistClick: (Playlist) -> Unit,
    private val onPlaylistMore: (Playlist) -> Unit
) : RecyclerView.Adapter<PlaylistAdapter.ViewHolder>() {

    private var items: List<Playlist> = emptyList()

    fun submitList(playlists: List<Playlist>) {
        items = playlists
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_playlist, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val playlist = items[position]
        val context = holder.itemView.context

        holder.tvName.text = playlist.name
        val count = playlist.songIds.size
        holder.tvCount.text = if (count == 1) {
            context.getString(R.string.song_count_one)
        } else {
            context.getString(R.string.song_count_many, count)
        }

        holder.itemView.setOnClickListener {
            onPlaylistClick(playlist)
        }
        holder.itemView.setOnLongClickListener {
            onPlaylistMore(playlist)
            true
        }
        holder.btnMore.setOnClickListener {
            onPlaylistMore(playlist)
        }
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvName: TextView = view.findViewById(R.id.tvPlaylistName)
        val tvCount: TextView = view.findViewById(R.id.tvPlaylistCount)
        val btnMore: ImageButton = view.findViewById(R.id.btnPlaylistMore)
    }
}
