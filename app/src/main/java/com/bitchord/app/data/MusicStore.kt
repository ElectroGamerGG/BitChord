package com.bitchord.app.data

import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.OpenableColumns
import androidx.core.content.edit
import com.bitchord.app.model.AddonConfig
import com.bitchord.app.model.LyricsProviderConfig
import com.bitchord.app.model.LyricsProviderId
import com.bitchord.app.model.LyricsSettings
import com.bitchord.app.model.Playlist
import com.bitchord.app.model.RepeatMode
import com.bitchord.app.model.SpotifyAccount
import com.bitchord.app.model.Track
import com.bitchord.app.model.TrackSource
import com.bitchord.app.model.YouTubeAccount
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Atomic JSON file storage for imported/saved tracks, playlists, addons, and YouTube Music session.
 * Uses only built-in org.json (no extra serialization library overhead).
 */
class MusicStore(private val context: Context) {
    private val libraryFile = File(context.filesDir, "library.json")
    private val playlistsFile = File(context.filesDir, "playlists.json")
    private val addonsFile = File(context.filesDir, "addons.json")
    private val prefs = context.getSharedPreferences("bitchord_player_prefs", Context.MODE_PRIVATE)

    companion object {
        fun defaultAddons(): List<AddonConfig> = listOf(
            AddonConfig(
                id = "builtin_ytmusic",
                name = "YouTube Music",
                url = "https://music.youtube.com",
                enabled = true,
                isBuiltIn = true,
                kind = "YOUTUBE_MUSIC",
                qualityKbps = 256,
                note = "Lossy (AAC 128/256k · Opus 160k) · Full catalogue — no login required",
            ),
            AddonConfig(
                id = "builtin_jiosaavn",
                name = "JioSaavn",
                url = "https://www.jiosaavn.com/api.php",
                enabled = true,
                isBuiltIn = true,
                kind = "JIOSAAVN",
                qualityKbps = 320,
                note = "Secondary fallback addon (AAC 96/160/320 kbps)",
            ),
            AddonConfig(
                id = "builtin_spotify",
                name = "Spotify",
                url = "https://open.spotify.com",
                enabled = true,
                isBuiltIn = true,
                kind = "SPOTIFY",
                qualityKbps = 320,
                note = "Import public playlists or sign in — plays via YouTube Music first",
            ),
        )
    }

    fun loadTracks(): List<Track> {
        if (!libraryFile.exists()) return emptyList()
        return try {
            val array = JSONArray(libraryFile.readText(Charsets.UTF_8))
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val uri = obj.optString("uri")
                    if (id.isEmpty() || uri.isEmpty()) continue
                    val src = try {
                        TrackSource.valueOf(obj.optString("source", TrackSource.LOCAL.name))
                    } catch (_: Exception) {
                        TrackSource.LOCAL
                    }
                    add(
                        Track(
                            id = id,
                            uriString = uri,
                            title = obj.optString("title", "Unknown Track"),
                            artist = obj.optString("artist", "Unknown Artist"),
                            album = obj.optString("album", "Music"),
                            folder = obj.optString("folder", "Device Music"),
                            durationMs = obj.optLong("durationMs", 0L),
                            source = src,
                            sourceId = obj.optString("sourceId").takeIf { it.isNotBlank() },
                            sourceLabel = obj.optString("sourceLabel", "On Device"),
                            artworkUrl = obj.optString("artworkUrl").takeIf { it.isNotBlank() },
                            addedAt = obj.optLong("addedAt", System.currentTimeMillis()),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun saveTracks(tracks: List<Track>) {
        val array = JSONArray()
        tracks.forEach { t ->
            array.put(
                JSONObject().apply {
                    put("id", t.id)
                    put("uri", t.uriString)
                    put("title", t.title)
                    put("artist", t.artist)
                    put("album", t.album)
                    put("folder", t.folder)
                    put("durationMs", t.durationMs)
                    put("source", t.source.name)
                    put("sourceId", t.sourceId ?: "")
                    put("sourceLabel", t.sourceLabel)
                    put("artworkUrl", t.artworkUrl ?: "")
                    put("addedAt", t.addedAt)
                },
            )
        }
        writeAtomically(libraryFile, array.toString())
    }

    fun loadPlaylists(): List<Playlist> {
        if (!playlistsFile.exists()) return emptyList()
        return try {
            val array = JSONArray(playlistsFile.readText(Charsets.UTF_8))
            buildList(array.length()) {
                for (i in 0 until array.length()) {
                    val obj = array.optJSONObject(i) ?: continue
                    val id = obj.optString("id")
                    val name = obj.optString("name")
                    if (id.isEmpty() || name.isEmpty()) continue
                    val idsJson = obj.optJSONArray("trackIds") ?: JSONArray()
                    val ids = buildList(idsJson.length()) {
                        for (j in 0 until idsJson.length()) {
                            val tid = idsJson.optString(j)
                            if (tid.isNotEmpty()) add(tid)
                        }
                    }
                    add(
                        Playlist(
                            id = id,
                            name = name,
                            trackIds = ids,
                            isRemoteYouTube = obj.optBoolean("isRemoteYouTube", false),
                            isRemoteSpotify = obj.optBoolean("isRemoteSpotify", false),
                            createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                        ),
                    )
                }
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun savePlaylists(playlists: List<Playlist>) {
        val array = JSONArray()
        playlists.forEach { p ->
            val ids = JSONArray()
            p.trackIds.forEach { ids.put(it) }
            array.put(
                JSONObject().apply {
                    put("id", p.id)
                    put("name", p.name)
                    put("trackIds", ids)
                    put("isRemoteYouTube", p.isRemoteYouTube)
                    put("isRemoteSpotify", p.isRemoteSpotify)
                    put("createdAt", p.createdAt)
                },
            )
        }
        writeAtomically(playlistsFile, array.toString())
    }

    fun loadAddons(): List<AddonConfig> {
        val rawText = readAddonsFileWithBackup() ?: return defaultAddons()
        return try {
            val array = JSONArray(rawText)
            val loaded = buildList(array.length()) {
                for (i in 0 until array.length()) {
                    try {
                        val obj = array.optJSONObject(i) ?: continue
                        val id = obj.optString("id").trim()
                        val name = obj.optString("name").trim()
                        val url = obj.optString("url").trim()
                        if (id.isEmpty() || name.isEmpty() || url.isEmpty()) continue

                        val resArray = obj.optJSONArray("resources")
                        val resources = if (resArray != null) {
                            buildList(resArray.length()) {
                                for (r in 0 until resArray.length()) {
                                    resArray.optString(r).trim().takeIf { it.isNotEmpty() }?.let { add(it) }
                                }
                            }
                        } else {
                            emptyList()
                        }

                        val headersObj = obj.optJSONObject("headers")
                        val headers = if (headersObj != null) {
                            buildMap<String, String> {
                                val keys = headersObj.keys()
                                while (keys.hasNext()) {
                                    val k = keys.next()
                                    val v = headersObj.optString(k)
                                    if (k.isNotBlank() && v.isNotBlank()) put(k, v)
                                }
                            }
                        } else {
                            emptyMap()
                        }

                        add(
                            AddonConfig(
                                id = id,
                                name = name,
                                url = url,
                                enabled = obj.optBoolean("enabled", true),
                                isBuiltIn = obj.optBoolean("isBuiltIn", false),
                                kind = obj.optString("kind", "CUSTOM"),
                                qualityKbps = obj.optInt("qualityKbps", 320),
                                note = obj.optString("note", ""),
                                version = obj.optString("version", ""),
                                resources = resources,
                                searchEndpoint = obj.optString("searchEndpoint").takeIf { it.isNotBlank() },
                                streamEndpoint = obj.optString("streamEndpoint").takeIf { it.isNotBlank() },
                                catalogEndpoint = obj.optString("catalogEndpoint").takeIf { it.isNotBlank() },
                                headers = headers,
                                bitchordAuth = obj.optBoolean("bitchordAuth", false),
                            ),
                        )
                    } catch (_: Exception) {
                        // Skip only the single malformed item; never drop other installed addons
                    }
                }
            }
            // Ensure built-in YouTube Music, JioSaavn & Spotify always exist while preserving user order
            val existingIds = loaded.map { it.id }.toSet()
            val missingDefaults = defaultAddons().filter { it.id !in existingIds }
            var merged = loaded + missingDefaults

            // One-time priority migration: ensure YouTube Music is #1 primary and JioSaavn is #2 fallback
            if (prefs.getInt("addons_order_version", 0) < 3) {
                val yt = merged.firstOrNull { it.kind == "YOUTUBE_MUSIC" }
                val js = merged.firstOrNull { it.kind == "JIOSAAVN" }
                val rest = merged.filter { it.kind != "YOUTUBE_MUSIC" && it.kind != "JIOSAAVN" }
                merged = buildList {
                    yt?.let {
                        add(
                            it.copy(
                                enabled = true,
                                qualityKbps = 256,
                                note = "Lossy (AAC 128/256k · Opus 160k) · Full catalogue — no login required",
                            ),
                        )
                    }
                    js?.let { add(it.copy(note = "Secondary fallback addon (AAC 96/160/320 kbps)")) }
                    addAll(rest)
                }
                saveAddons(merged)
                prefs.edit { putInt("addons_order_version", 3) }
            }
            merged
        } catch (_: Exception) {
            defaultAddons()
        }
    }

    private fun readAddonsFileWithBackup(): String? {
        val backupFile = File(context.filesDir, "addons.json.bak")
        if (addonsFile.exists()) {
            val text = runCatching { addonsFile.readText(Charsets.UTF_8) }.getOrNull()
            if (!text.isNullOrBlank()) {
                val valid = runCatching { JSONArray(text) }.isSuccess
                if (valid) return text
            }
        }
        if (backupFile.exists()) {
            val backupText = runCatching { backupFile.readText(Charsets.UTF_8) }.getOrNull()
            if (!backupText.isNullOrBlank() && runCatching { JSONArray(backupText) }.isSuccess) {
                return backupText
            }
        }
        return null
    }

    fun saveAddons(addons: List<AddonConfig>) {
        val array = JSONArray()
        addons.forEach { a ->
            val resArr = JSONArray().apply { a.resources.forEach { put(it) } }
            val headersObj = JSONObject().apply { a.headers.forEach { (k, v) -> put(k, v) } }
            array.put(
                JSONObject().apply {
                    put("id", a.id)
                    put("name", a.name)
                    put("url", a.url)
                    put("enabled", a.enabled)
                    put("isBuiltIn", a.isBuiltIn)
                    put("kind", a.kind)
                    put("qualityKbps", a.qualityKbps)
                    put("note", a.note)
                    put("version", a.version)
                    put("resources", resArr)
                    put("searchEndpoint", a.searchEndpoint ?: "")
                    put("streamEndpoint", a.streamEndpoint ?: "")
                    put("catalogEndpoint", a.catalogEndpoint ?: "")
                    put("headers", headersObj)
                    put("bitchordAuth", a.bitchordAuth)
                },
            )
        }
        val payload = array.toString()
        if (addonsFile.exists()) {
            runCatching {
                val backupFile = File(context.filesDir, "addons.json.bak")
                val existing = addonsFile.readText(Charsets.UTF_8)
                if (existing.isNotBlank() && runCatching { JSONArray(existing) }.isSuccess) {
                    writeAtomically(backupFile, existing)
                }
            }
        }
        writeAtomically(addonsFile, payload)
    }

    fun loadYouTubeAccount(): YouTubeAccount? {
        val cookie = prefs.getString("yt_cookie", null)?.takeIf { it.isNotBlank() } ?: return null
        if (!YouTubeMusicClient.hasAuthCookie(cookie)) return null
        return YouTubeAccount(
            cookie = cookie,
            displayName = prefs.getString("yt_name", "YouTube Music Account") ?: "YouTube Music Account",
            handle = prefs.getString("yt_handle", "Signed in") ?: "Signed in",
            dataSyncId = prefs.getString("yt_datasync", null),
        )
    }

    fun saveYouTubeAccount(account: YouTubeAccount?) {
        prefs.edit {
            if (account == null) {
                remove("yt_cookie")
                    .remove("yt_name")
                    .remove("yt_handle")
                    .remove("yt_datasync")
            } else {
                putString("yt_cookie", account.cookie)
                    .putString("yt_name", account.displayName)
                    .putString("yt_handle", account.handle)
                    .putString("yt_datasync", account.dataSyncId)
            }
        }
    }

    fun loadSpotifyAccount(): SpotifyAccount? {
        val bearer = prefs.getString("sp_bearer", null)?.takeIf { it.isNotBlank() } ?: return null
        return SpotifyAccount(
            bearerToken = bearer,
            clientToken = prefs.getString("sp_client_token", null)?.takeIf { it.isNotBlank() },
            displayName = prefs.getString("sp_name", "Spotify Account") ?: "Spotify Account",
            handle = prefs.getString("sp_handle", "Signed in") ?: "Signed in",
        )
    }

    fun saveSpotifyAccount(account: SpotifyAccount?) {
        prefs.edit {
            if (account == null) {
                remove("sp_bearer")
                    .remove("sp_client_token")
                    .remove("sp_name")
                    .remove("sp_handle")
            } else {
                putString("sp_bearer", account.bearerToken)
                    .putString("sp_client_token", account.clientToken)
                    .putString("sp_name", account.displayName)
                    .putString("sp_handle", account.handle)
            }
        }
    }

    fun loadPreferAddonsForPlayback(): Boolean = prefs.getBoolean("prefer_addons_playback", true)
    fun savePreferAddonsForPlayback(enabled: Boolean) {
        prefs.edit { putBoolean("prefer_addons_playback", enabled) }
    }

    fun loadLyricsSettings(): LyricsSettings {
        val enabled = prefs.getBoolean("lyrics_enabled", true)
        val showPreview = prefs.getBoolean("lyrics_show_preview", true)
        val offsetMs = prefs.getInt("lyrics_offset_ms", 0).coerceIn(-5000, 5000)
        val fontBold = prefs.getBoolean("lyrics_font_bold", false)
        val fontItalic = prefs.getBoolean("lyrics_font_italic", false)
        val fontUnderline = prefs.getBoolean("lyrics_font_underline", false)
        val fontShadow = prefs.getBoolean("lyrics_font_shadow", false)
        val rawProviders = prefs.getString("lyrics_providers_json", null)
        val parsed = if (!rawProviders.isNullOrBlank()) {
            runCatching {
                val arr = JSONArray(rawProviders)
                buildList {
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = runCatching { LyricsProviderId.valueOf(obj.optString("id")) }.getOrNull() ?: continue
                        add(LyricsProviderConfig(id = id, enabled = obj.optBoolean("enabled", true)))
                    }
                }
            }.getOrDefault(emptyList())
        } else {
            emptyList()
        }
        // Always include every known provider (preserving saved order & flags)
        val seen = parsed.map { it.id }.toHashSet()
        val complete = parsed + LyricsProviderId.entries
            .filter { it !in seen }
            .map { LyricsProviderConfig(it, enabled = true) }
        return LyricsSettings(
            enabled = enabled,
            showPreview = showPreview,
            offsetMs = offsetMs,
            fontBold = fontBold,
            fontItalic = fontItalic,
            fontUnderline = fontUnderline,
            fontShadow = fontShadow,
            providers = complete,
        )
    }

    fun saveLyricsSettings(settings: LyricsSettings) {
        val arr = JSONArray()
        settings.providers.forEach { cfg ->
            arr.put(JSONObject().put("id", cfg.id.name).put("enabled", cfg.enabled))
        }
        prefs.edit {
            putBoolean("lyrics_enabled", settings.enabled)
                .putBoolean("lyrics_show_preview", settings.showPreview)
                .putInt("lyrics_offset_ms", settings.offsetMs.coerceIn(-5000, 5000))
                .putBoolean("lyrics_font_bold", settings.fontBold)
                .putBoolean("lyrics_font_italic", settings.fontItalic)
                .putBoolean("lyrics_font_underline", settings.fontUnderline)
                .putBoolean("lyrics_font_shadow", settings.fontShadow)
                .putString("lyrics_providers_json", arr.toString())
        }
    }

    fun loadShuffle(): Boolean = prefs.getBoolean("shuffle", false)
    fun saveShuffle(enabled: Boolean) {
        prefs.edit { putBoolean("shuffle", enabled) }
    }

    fun loadRepeatMode(): RepeatMode {
        val raw = prefs.getString("repeat_mode", RepeatMode.OFF.name) ?: RepeatMode.OFF.name
        return try {
            RepeatMode.valueOf(raw)
        } catch (_: Exception) {
            RepeatMode.OFF
        }
    }

    fun saveRepeatMode(mode: RepeatMode) {
        prefs.edit { putString("repeat_mode", mode.name) }
    }

    fun loadLastTrackId(): String? = prefs.getString("last_track_id", null)
    fun saveLastTrackId(id: String?) {
        prefs.edit { putString("last_track_id", id) }
    }

    fun readTrackFromUri(uri: Uri, takePersistablePermission: Boolean = true): Track {
        if (takePersistablePermission) {
            try {
                context.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION,
                )
            } catch (_: Exception) {
            }
        }

        var displayName = uri.lastPathSegment?.substringAfterLast('/') ?: "Audio Track"
        try {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val colIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (colIdx >= 0) {
                        val fetched = cursor.getString(colIdx)
                        if (!fetched.isNullOrBlank()) displayName = fetched
                    }
                }
            }
        } catch (_: Exception) {
        }

        val fallbackTitle = displayName.substringBeforeLast('.').ifBlank { displayName }
        var title = fallbackTitle
        var artist = "Unknown Artist"
        var album = "Device Music"
        var durationMs = 0L
        var retriever: MediaMetadataRetriever? = null
        try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(context, uri)
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)
                ?.trim()?.takeIf { it.isNotEmpty() }?.let { title = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST)
                ?.trim()?.takeIf { it.isNotEmpty() }?.let { artist = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ALBUM)
                ?.trim()?.takeIf { it.isNotEmpty() }?.let { album = it }
            retriever.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)
                ?.toLongOrNull()?.let { durationMs = it.coerceAtLeast(0L) }
        } catch (_: Exception) {
        } finally {
            try {
                retriever?.release()
            } catch (_: Exception) {
            }
        }

        val folder = deriveFolderName(uri, album)
        val uriString = uri.toString()
        val id = Integer.toHexString(uriString.hashCode()) + "_" + Math.abs(uriString.length)

        return Track(
            id = id,
            uriString = uriString,
            title = title,
            artist = artist,
            album = album,
            folder = folder,
            durationMs = durationMs,
            source = TrackSource.LOCAL,
            sourceLabel = "On Device",
        )
    }

    private fun deriveFolderName(uri: Uri, fallbackAlbum: String): String {
        val rawPath = uri.path ?: return fallbackAlbum
        val decoded = Uri.decode(rawPath)
        val cleaned = decoded.substringAfterLast(':')
        val segments = cleaned.split('/').filter { it.isNotBlank() }
        return if (segments.size >= 2) {
            segments[segments.size - 2]
        } else {
            fallbackAlbum
        }
    }

    private fun writeAtomically(file: File, content: String) {
        try {
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(content, Charsets.UTF_8)
            if (!tmp.renameTo(file)) {
                file.writeText(content, Charsets.UTF_8)
                tmp.delete()
            }
        } catch (_: Exception) {
        }
    }
}
