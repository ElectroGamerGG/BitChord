package com.bitchord.lite.model

import java.util.Locale

data class Track(
    val id: Long,
    val title: String,
    val artist: String,
    val albumId: Long,
    val folderPath: String,
    val folderName: String,
    val contentUri: String,
    val durationMs: Long,
    val sizeBytes: Long
) {
    // Pre-computed lowercase strings for zero-allocation instant search on weak CPUs.
    val searchKey: String = (title + " " + artist + " " + folderName).lowercase(Locale.US)
}

data class FolderGroup(
    val path: String,
    val name: String,
    val songCount: Int
) {
    val searchKey: String = (name + " " + path).lowercase(Locale.US)
}

data class Playlist(
    val id: String,
    val name: String,
    val songIds: MutableList<Long>
) {
    val searchKey: String get() = name.lowercase(Locale.US)
}

enum class RepeatMode {
    OFF,
    ALL,
    ONE;

    fun next(): RepeatMode = when (this) {
        OFF -> ALL
        ALL -> ONE
        ONE -> OFF
    }

    companion object {
        fun fromOrdinal(value: Int): RepeatMode {
            val modes = values()
            return if (value in modes.indices) modes[value] else OFF
        }
    }
}

fun formatDuration(durationMs: Long): String {
    if (durationMs <= 0L) return "0:00"
    val totalSeconds = durationMs / 1000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return if (hours > 0L) {
        String.format(Locale.US, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.US, "%d:%02d", minutes, seconds)
    }
}
