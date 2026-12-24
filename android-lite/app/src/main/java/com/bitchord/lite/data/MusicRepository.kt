package com.bitchord.lite.data

import android.content.ContentUris
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import com.bitchord.lite.R
import com.bitchord.lite.model.FolderGroup
import com.bitchord.lite.model.Track
import java.io.File
import java.util.Locale
import java.util.concurrent.Executors

data class LibrarySnapshot(
    val tracks: List<Track>,
    val folders: List<FolderGroup>,
    val tracksById: Map<Long, Track>
)

object MusicRepository {
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val SUPPORTED_EXTENSIONS = setOf(
        "mp3", "m4a", "aac", "flac", "ogg", "oga", "wav"
    )

    private val SUPPORTED_MIME_TYPES = setOf(
        "audio/mpeg",
        "audio/mp3",
        "audio/mp4",
        "audio/x-m4a",
        "audio/m4a",
        "audio/aac",
        "audio/aac-adts",
        "audio/flac",
        "audio/x-flac",
        "audio/ogg",
        "application/ogg",
        "audio/vorbis",
        "audio/wav",
        "audio/x-wav",
        "audio/wave"
    )

    @Volatile
    var cachedSnapshot: LibrarySnapshot = LibrarySnapshot(emptyList(), emptyList(), emptyMap())
        private set

    fun scanAsync(context: Context, onComplete: (LibrarySnapshot) -> Unit) {
        val appContext = context.applicationContext
        executor.execute {
            val snapshot = scanInternal(appContext)
            cachedSnapshot = snapshot
            mainHandler.post { onComplete(snapshot) }
        }
    }

    private fun scanInternal(context: Context): LibrarySnapshot {
        val tracks = ArrayList<Track>(256)
        val folderCounts = HashMap<String, Int>()
        val folderNames = HashMap<String, String>()
        val tracksById = HashMap<Long, Track>(256)

        val unknownArtist = context.getString(R.string.unknown_artist)
        val unknownTitle = context.getString(R.string.unknown_title)
        val unknownFolder = context.getString(R.string.unknown_folder)

        val useRelativePath = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q

        val projection = if (useRelativePath) {
            arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.DISPLAY_NAME,
                MediaStore.Audio.Media.RELATIVE_PATH
            )
        } else {
            arrayOf(
                MediaStore.Audio.Media._ID,
                MediaStore.Audio.Media.TITLE,
                MediaStore.Audio.Media.ARTIST,
                MediaStore.Audio.Media.ALBUM_ID,
                MediaStore.Audio.Media.DURATION,
                MediaStore.Audio.Media.SIZE,
                MediaStore.Audio.Media.MIME_TYPE,
                MediaStore.Audio.Media.DISPLAY_NAME,
                @Suppress("DEPRECATION")
                MediaStore.Audio.Media.DATA
            )
        }

        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} COLLATE NOCASE ASC"

        try {
            context.contentResolver.query(
                MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                projection,
                selection,
                null,
                sortOrder
            )?.use { cursor ->
                val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
                val titleCol = cursor.getColumnIndex(MediaStore.Audio.Media.TITLE)
                val artistCol = cursor.getColumnIndex(MediaStore.Audio.Media.ARTIST)
                val albumIdCol = cursor.getColumnIndex(MediaStore.Audio.Media.ALBUM_ID)
                val durationCol = cursor.getColumnIndex(MediaStore.Audio.Media.DURATION)
                val sizeCol = cursor.getColumnIndex(MediaStore.Audio.Media.SIZE)
                val mimeCol = cursor.getColumnIndex(MediaStore.Audio.Media.MIME_TYPE)
                val displayNameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
                val pathCol = if (useRelativePath) {
                    cursor.getColumnIndex(MediaStore.Audio.Media.RELATIVE_PATH)
                } else {
                    @Suppress("DEPRECATION")
                    cursor.getColumnIndex(MediaStore.Audio.Media.DATA)
                }

                while (cursor.moveToNext()) {
                    val id = cursor.getLong(idCol)
                    val durationMs = if (durationCol >= 0) cursor.getLong(durationCol) else 0L
                    if (durationMs in 1L..2999L) continue

                    val mimeType = if (mimeCol >= 0) {
                        cursor.getString(mimeCol)?.lowercase(Locale.US) ?: ""
                    } else {
                        ""
                    }
                    val displayName = if (displayNameCol >= 0) {
                        cursor.getString(displayNameCol) ?: ""
                    } else {
                        ""
                    }
                    val rawPath = if (pathCol >= 0) cursor.getString(pathCol) ?: "" else ""

                    if (!isSupportedFormat(mimeType, displayName, rawPath)) continue

                    val rawTitle = if (titleCol >= 0) cursor.getString(titleCol)?.trim() else null
                    val title = if (!rawTitle.isNullOrEmpty()) {
                        rawTitle
                    } else {
                        displayName.substringBeforeLast('.').ifEmpty { unknownTitle }
                    }

                    val rawArtist = if (artistCol >= 0) cursor.getString(artistCol)?.trim() else null
                    val artist = if (rawArtist.isNullOrEmpty() || rawArtist == "<unknown>") {
                        unknownArtist
                    } else {
                        rawArtist
                    }

                    val albumId = if (albumIdCol >= 0) cursor.getLong(albumIdCol) else 0L
                    val sizeBytes = if (sizeCol >= 0) cursor.getLong(sizeCol) else 0L

                    val folderPath: String
                    val folderName: String
                    if (useRelativePath) {
                        val cleaned = rawPath.trim().trimEnd('/')
                        folderPath = if (cleaned.isEmpty()) unknownFolder else cleaned
                        folderName = folderPath.substringAfterLast('/').ifEmpty { unknownFolder }
                    } else {
                        val parent = if (rawPath.isNotEmpty()) File(rawPath).parent else null
                        folderPath = if (parent.isNullOrEmpty()) unknownFolder else parent
                        folderName = if (parent.isNullOrEmpty()) {
                            unknownFolder
                        } else {
                            File(parent).name.ifEmpty { parent }
                        }
                    }

                    val contentUri = ContentUris.withAppendedId(
                        MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                        id
                    ).toString()

                    val track = Track(
                        id = id,
                        title = title,
                        artist = artist,
                        albumId = albumId,
                        folderPath = folderPath,
                        folderName = folderName,
                        contentUri = contentUri,
                        durationMs = durationMs,
                        sizeBytes = sizeBytes
                    )

                    tracks.add(track)
                    tracksById[id] = track
                    folderCounts[folderPath] = (folderCounts[folderPath] ?: 0) + 1
                    folderNames[folderPath] = folderName
                }
            }
        } catch (_: SecurityException) {
            return LibrarySnapshot(emptyList(), emptyList(), emptyMap())
        } catch (_: Exception) {
            return LibrarySnapshot(emptyList(), emptyList(), emptyMap())
        }

        val folders = folderCounts.entries.map { (path, count) ->
            FolderGroup(
                path = path,
                name = folderNames[path] ?: unknownFolder,
                songCount = count
            )
        }.sortedBy { it.name.lowercase(Locale.US) }

        return LibrarySnapshot(tracks, folders, tracksById)
    }

    private fun isSupportedFormat(mimeType: String, displayName: String, rawPath: String): Boolean {
        if (mimeType in SUPPORTED_MIME_TYPES) return true
        val nameExt = displayName.substringAfterLast('.', "").lowercase(Locale.US)
        if (nameExt in SUPPORTED_EXTENSIONS) return true
        val pathExt = rawPath.substringAfterLast('.', "").lowercase(Locale.US)
        if (pathExt in SUPPORTED_EXTENSIONS) return true
        // Accept generic audio MIME types if extension wasn't populated on older ROMs.
        return mimeType.startsWith("audio/")
    }

    fun filterTracks(tracks: List<Track>, query: String): List<Track> {
        val needle = query.trim().lowercase(Locale.US)
        if (needle.isEmpty()) return tracks
        return tracks.filter { it.searchKey.contains(needle) }
    }

    fun filterFolders(folders: List<FolderGroup>, query: String): List<FolderGroup> {
        val needle = query.trim().lowercase(Locale.US)
        if (needle.isEmpty()) return folders
        return folders.filter { it.searchKey.contains(needle) }
    }
}
