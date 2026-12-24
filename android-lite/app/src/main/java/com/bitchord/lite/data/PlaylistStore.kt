package com.bitchord.lite.data

import android.content.Context
import com.bitchord.lite.model.Playlist
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID
import java.util.concurrent.Executors

/**
 * Stores custom playlists in a compact JSON file inside app-private storage using org.json only.
 */
object PlaylistStore {
    private const val FILE_NAME = "playlists.json"
    private val ioExecutor = Executors.newSingleThreadExecutor()
    private val lock = Any()

    @Volatile
    private var loaded = false
    private val playlists = ArrayList<Playlist>()

    private fun storeFile(context: Context): File {
        return File(context.applicationContext.filesDir, FILE_NAME)
    }

    fun getPlaylists(context: Context): List<Playlist> {
        synchronized(lock) {
            if (!loaded) {
                loadLocked(context.applicationContext)
                loaded = true
            }
            return playlists.map { it.copy(songIds = ArrayList(it.songIds)) }
        }
    }

    fun createPlaylist(context: Context, name: String): Playlist {
        val trimmed = name.trim()
        val playlist = Playlist(
            id = UUID.randomUUID().toString(),
            name = trimmed,
            songIds = ArrayList()
        )
        synchronized(lock) {
            ensureLoadedLocked(context.applicationContext)
            playlists.add(playlist)
            scheduleSaveLocked(context.applicationContext)
        }
        return playlist
    }

    fun renamePlaylist(context: Context, playlistId: String, newName: String): Boolean {
        val trimmed = newName.trim()
        if (trimmed.isEmpty()) return false
        synchronized(lock) {
            ensureLoadedLocked(context.applicationContext)
            val index = playlists.indexOfFirst { it.id == playlistId }
            if (index < 0) return false
            val current = playlists[index]
            playlists[index] = current.copy(name = trimmed)
            scheduleSaveLocked(context.applicationContext)
            return true
        }
    }

    fun deletePlaylist(context: Context, playlistId: String): Boolean {
        synchronized(lock) {
            ensureLoadedLocked(context.applicationContext)
            val removed = playlists.removeAll { it.id == playlistId }
            if (removed) {
                scheduleSaveLocked(context.applicationContext)
            }
            return removed
        }
    }

    fun addTrack(context: Context, playlistId: String, trackId: Long): Boolean {
        synchronized(lock) {
            ensureLoadedLocked(context.applicationContext)
            val playlist = playlists.firstOrNull { it.id == playlistId } ?: return false
            if (playlist.songIds.contains(trackId)) return false
            playlist.songIds.add(trackId)
            scheduleSaveLocked(context.applicationContext)
            return true
        }
    }

    fun removeTrack(context: Context, playlistId: String, trackId: Long): Boolean {
        synchronized(lock) {
            ensureLoadedLocked(context.applicationContext)
            val playlist = playlists.firstOrNull { it.id == playlistId } ?: return false
            val removed = playlist.songIds.remove(trackId)
            if (removed) {
                scheduleSaveLocked(context.applicationContext)
            }
            return removed
        }
    }

    private fun ensureLoadedLocked(appContext: Context) {
        if (!loaded) {
            loadLocked(appContext)
            loaded = true
        }
    }

    private fun loadLocked(appContext: Context) {
        playlists.clear()
        val file = storeFile(appContext)
        if (!file.exists()) return
        try {
            val text = file.readText(Charsets.UTF_8)
            if (text.isBlank()) return
            val array = JSONArray(text)
            for (i in 0 until array.length()) {
                val obj = array.optJSONObject(i) ?: continue
                val id = obj.optString("id", "").ifEmpty { UUID.randomUUID().toString() }
                val name = obj.optString("name", "").trim()
                if (name.isEmpty()) continue
                val idsArray = obj.optJSONArray("songIds")
                val songIds = ArrayList<Long>()
                if (idsArray != null) {
                    for (j in 0 until idsArray.length()) {
                        songIds.add(idsArray.optLong(j))
                    }
                }
                playlists.add(Playlist(id = id, name = name, songIds = songIds))
            }
        } catch (_: Exception) {
            // Corrupt JSON falls back cleanly to an empty playlist list without crashing.
            playlists.clear()
        }
    }

    private fun scheduleSaveLocked(appContext: Context) {
        val snapshot = JSONArray()
        for (playlist in playlists) {
            val obj = JSONObject()
            obj.put("id", playlist.id)
            obj.put("name", playlist.name)
            val ids = JSONArray()
            for (songId in playlist.songIds) {
                ids.put(songId)
            }
            obj.put("songIds", ids)
            snapshot.put(obj)
        }
        val payload = snapshot.toString()
        ioExecutor.execute {
            writeAtomically(storeFile(appContext), payload)
        }
    }

    private fun writeAtomically(target: File, payload: String) {
        val temp = File(target.parentFile, "${target.name}.tmp")
        try {
            temp.writeText(payload, Charsets.UTF_8)
            if (target.exists() && !temp.renameTo(target)) {
                target.writeText(payload, Charsets.UTF_8)
                temp.delete()
            } else if (!target.exists()) {
                temp.renameTo(target)
            }
        } catch (_: Exception) {
            try {
                temp.delete()
            } catch (_: Exception) {
                // Ignored
            }
        }
    }
}
