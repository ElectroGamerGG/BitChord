package com.bitchord.app.model

import androidx.compose.runtime.Immutable
import com.metrolist.innertubex.sabr.SabrBootstrap
import java.util.Locale

enum class LibraryTab { ONLINE, SONGS, PLAYLISTS }

enum class RepeatMode { OFF, ALL, ONE }

enum class TrackSource { LOCAL, YOUTUBE_MUSIC, JIOSAAVN, SPOTIFY, ADDON }

enum class OnlineFilter { ALL, JIOSAAVN, YOUTUBE_MUSIC, SPOTIFY, ADDONS }

@Immutable
data class Track(
    val id: String,
    val uriString: String,
    val title: String,
    val artist: String,
    val album: String,
    val folder: String,
    val durationMs: Long,
    val source: TrackSource = TrackSource.LOCAL,
    val sourceId: String? = null,
    val sourceLabel: String = "On Device",
    val artworkUrl: String? = null,
    val addedAt: Long = System.currentTimeMillis(),
    val streamHeaders: Map<String, String> = emptyMap(),
    val addonStreamId: String? = null,
) {
    val durationText: String get() = formatDuration(durationMs)
    val isRemote: Boolean get() = source != TrackSource.LOCAL
}

data class ResolvedStream(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val resolvedLabel: String? = null,
    val winningClient: String? = null,
    val profileId: String? = null,
    val itag: Int? = null,
    val mimeType: String? = null,
    val bitrateKbps: Int? = null,
    val expiresAtEpochSec: Long? = null,
    val sabrBootstrap: SabrBootstrap? = null,
    val useRangeChunks: Boolean = false,
    val rangeChunkSizeBytes: Long = 0L,
    val requireBoundedRange: Boolean = false,
    val isHls: Boolean = false,
    val isYouTubeEmbed: Boolean = false,
    val diagnostics: List<String> = emptyList(),
) {
    val isSabr: Boolean get() = sabrBootstrap != null
}

@Immutable
data class FolderGroup(
    val name: String,
    val tracks: List<Track>,
)

@Immutable
data class Playlist(
    val id: String,
    val name: String,
    val trackIds: List<String>,
    val isRemoteYouTube: Boolean = false,
    val isRemoteSpotify: Boolean = false,
    val createdAt: Long = System.currentTimeMillis(),
)

@Immutable
data class SearchSuggestions(
    val queries: List<String> = emptyList(),
    val tracks: List<Track> = emptyList(),
)

@Immutable
data class YouTubeAccount(
    val cookie: String,
    val displayName: String,
    val handle: String,
    val dataSyncId: String? = null,
)

@Immutable
data class SpotifyAccount(
    val bearerToken: String,
    val clientToken: String? = null,
    val displayName: String = "Spotify Account",
    val handle: String = "Signed in",
)

@Immutable
data class SpotifyPlaylistSummary(
    val id: String,
    val name: String,
    val owner: String?,
    val imageUrl: String?,
)

@Immutable
data class AddonConfig(
    val id: String,
    val name: String,
    val url: String,
    val enabled: Boolean = true,
    val isBuiltIn: Boolean = false,
    val kind: String = "CUSTOM", // "YOUTUBE_MUSIC" | "JIOSAAVN" | "SPOTIFY" | "CUSTOM"
    val qualityKbps: Int = 320,
    val note: String = "",
    val version: String = "",
    val resources: List<String> = emptyList(),
    val searchEndpoint: String? = null,
    val streamEndpoint: String? = null,
    val catalogEndpoint: String? = null,
    val headers: Map<String, String> = emptyMap(),
    val bitchordAuth: Boolean = false,
)

@Immutable
data class PlaybackSnapshot(
    val queue: List<Track> = emptyList(),
    val queueIndex: Int = -1,
    val isPlaying: Boolean = false,
    val isPreparing: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val shuffle: Boolean = false,
    val repeatMode: RepeatMode = RepeatMode.OFF,
    val resolvedSourceBadge: String? = null,
    val errorMessage: String? = null,
) {
    val currentTrack: Track? get() = queue.getOrNull(queueIndex)
}

fun formatDuration(ms: Long): String {
    val totalSec = (ms / 1000L).coerceAtLeast(0L)
    val hours = totalSec / 3600L
    val minutes = (totalSec % 3600L) / 60L
    val seconds = totalSec % 60L
    return if (hours > 0L) {
        String.format(Locale.ROOT, "%d:%02d:%02d", hours, minutes, seconds)
    } else {
        String.format(Locale.ROOT, "%d:%02d", minutes, seconds)
    }
}
