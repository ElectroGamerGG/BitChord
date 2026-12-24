package com.bitchord.lite.ui

import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import androidx.recyclerview.widget.RecyclerView
import com.bitchord.lite.R
import com.bitchord.lite.data.AppPrefs
import com.bitchord.lite.model.FolderGroup

class FolderAdapter(
    private val onFolderClick: (FolderGroup) -> Unit
) : RecyclerView.Adapter<FolderAdapter.ViewHolder>() {

    private var items: List<FolderGroup> = emptyList()

    fun submitList(folders: List<FolderGroup>) {
        items = folders
        notifyDataSetChanged()
    }

    override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
        val view = LayoutInflater.from(parent.context)
            .inflate(R.layout.item_folder, parent, false)
        return ViewHolder(view)
    }

    override fun onBindViewHolder(holder: ViewHolder, position: Int) {
        val folder = items[position]
        val context = holder.itemView.context

        holder.tvName.text = folder.name
        val countLabel = if (folder.songCount == 1) {
            context.getString(R.string.song_count_one)
        } else {
            context.getString(R.string.song_count_many, folder.songCount)
        }
        holder.tvMeta.text = if (AppPrefs.isShowFolderPaths(context)) {
            "$countLabel  ·  ${folder.path}"
        } else {
            countLabel
        }

        holder.itemView.setOnClickListener {
            onFolderClick(folder)
        }
    }

    override fun getItemCount(): Int = items.size

    class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
        val tvName: TextView = view.findViewById(R.id.tvFolderName)
        val tvMeta: TextView = view.findViewById(R.id.tvFolderMeta)
    }
}
