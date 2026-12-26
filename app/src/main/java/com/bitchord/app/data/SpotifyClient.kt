package com.bitchord.app.data

import com.bitchord.app.model.SpotifyAccount
import com.bitchord.app.model.SpotifyPlaylistSummary
import com.bitchord.app.model.Track
import com.bitchord.app.model.TrackSource
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder

/**
 * Lightweight Spotify integration ported from official BitChord's SpotifyImporter.kt and
 * SpotifyLibrary.kt using only built-in org.json and HttpHelper (API 21+ safe).
 *
 * - Public playlist import works WITHOUT signing in (reads Spotify's public embed metadata).
 * - Optional sign-in loads your Spotify Liked Songs and playlists via pathfinder/v2/query.
 * - Spotify tracks carry metadata only and play seamlessly through your enabled BitChord addons
 *   (JioSaavn -> Custom Addons -> YouTube Music) using TrackMatcherLite.
 */
object SpotifyClient {

    const val LOGIN_URL = "https://accounts.spotify.com/login?continue=https%3A%2F%2Fopen.spotify.com%2F"
    const val WEB_ORIGIN = "https://open.spotify.com"
    const val LIKED_ID = "liked"
    private const val LIKED_COVER = "https://misc.scdn.co/liked-songs/liked-songs-640.png"

    private const val GQL_V2 = "https://api-partner.spotify.com/pathfinder/v2/query"
    private const val GQL_V1 = "https://api-partner.spotify.com/pathfinder/v1/query"
    private const val LIBRARY_HASH = "973e511ca44261fda7eebac8b653155e7caee3675abb4fb110cc1b8c78b091c3"
    private const val PLAYLIST_V2_HASH = "346811f856fb0b7e4f6c59f8ebea78dd081c6e2fb01b77c954b26259d5fc6763"
    private const val PLAYLIST_V1_HASH = "19ff1327c29e99c208c86d7a9d8f1929cfdf3d3202a0ff4253c821f1901aa94d"
    private const val LIKED_HASH = "087278b20b743578a6262c2b0b4bcd20d879c503cc359a2285baf083ef944240"

    private const val EMBED_TRACK_LIMIT = 100
    private const val WEB_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

    private val PLAYLIST_ID_REGEX = Regex("""[A-Za-z0-9]{22}""")
    private val NEXT_DATA_REGEX =
        Regex("""<script id="__NEXT_DATA__" type="application/json">(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)

    fun extractPlaylistId(input: String): String? {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return null
        if (trimmed.startsWith("spotify:playlist:")) {
            val id = trimmed.removePrefix("spotify:playlist:").substringBefore("?").substringBefore("/")
            return id.takeIf { PLAYLIST_ID_REGEX.matches(it) }
        }
        val uri = runCatching { URI(trimmed) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase()
        if (scheme != "http" && scheme != "https") return null
        val host = uri.host?.lowercase().orEmpty()
        if (host != "spotify.com" && !host.endsWith(".spotify.com")) return null
        val segments = uri.path.orEmpty().split('/').filter { it.isNotEmpty() }
        val idx = segments.indexOf("playlist")
        if (idx == -1 || idx + 1 >= segments.size) return null
        return segments[idx + 1].takeIf { PLAYLIST_ID_REGEX.matches(it) }
    }

    /**
     * Imports a public Spotify playlist with zero login required via Spotify's embed endpoint.
     * Automatically pages past 100 tracks using the embed session token when available.
     */
    fun fetchPublicPlaylist(playlistId: String): Pair<String, List<Track>> {
        val url = "https://open.spotify.com/embed/playlist/$playlistId"
        val html = HttpHelper.get(url, mapOf("User-Agent" to WEB_UA))
        val match = NEXT_DATA_REGEX.find(html)
            ?: throw IllegalStateException("Could not read Spotify playlist. Make sure it is public.")

        val root = JSONObject(match.groupValues[1])
        val pageProps = root.optJSONObject("props")?.optJSONObject("pageProps")
        val state = pageProps?.optJSONObject("state")
        val entity = state?.optJSONObject("data")?.optJSONObject("entity")
            ?: pageProps?.optJSONObject("entity")
            ?: throw IllegalStateException("Spotify playlist is private or unavailable.")

        val playlistTitle = entity.optString("name")
            .ifBlank { entity.optString("title") }
            .ifBlank { "Spotify Playlist" }
        val coverUrl = extractEmbedCover(entity)

        val trackList = entity.optJSONArray("trackList") ?: entity.optJSONArray("tracks") ?: JSONArray()
        val tracks = mutableListOf<Track>()

        for (i in 0 until trackList.length()) {
            val obj = trackList.optJSONObject(i) ?: continue
            val title = obj.optString("title").ifBlank { obj.optString("name") }.trim()
            if (title.isEmpty()) continue
            val artist = obj.optString("subtitle").ifBlank {
                val artistsArr = obj.optJSONArray("artists")
                if (artistsArr != null) {
                    buildList {
                        for (j in 0 until artistsArr.length()) {
                            artistsArr.optJSONObject(j)?.optString("name")?.takeIf { it.isNotBlank() }?.let { add(it) }
                        }
                    }.joinToString(", ")
                } else {
                    ""
                }
            }.trim().ifBlank { "Spotify" }
            val uriRaw = obj.optString("uri")
            val id = uriRaw.substringAfterLast(':').ifBlank { "${playlistId}_$i" }
            val durationMs = obj.optLong("duration", 0L).coerceAtLeast(0L)

            tracks.add(
                Track(
                    id = "sp_$id",
                    uriString = "spotify:track:$id",
                    title = title,
                    artist = artist,
                    album = playlistTitle,
                    folder = "Spotify",
                    durationMs = durationMs,
                    source = TrackSource.SPOTIFY,
                    sourceId = id,
                    sourceLabel = "Spotify",
                    artworkUrl = coverUrl,
                ),
            )
        }

        if (tracks.isEmpty()) {
            throw IllegalStateException("No tracks found in this Spotify playlist.")
        }

        // Paginate past 100 tracks using the anonymous session token embedded in __NEXT_DATA__
        if (tracks.size >= EMBED_TRACK_LIMIT) {
            val anonToken = state?.optJSONObject("settings")
                ?.optJSONObject("session")
                ?.optString("accessToken")
                ?.takeIf { it.isNotBlank() }
            if (anonToken != null) {
                runCatching {
                    fetchRemainingEmbedTracks(playlistId, anonToken, tracks.size, playlistTitle, coverUrl)
                }.getOrNull()?.let { extra ->
                    tracks.addAll(extra)
                }
            }
        }

        return playlistTitle to tracks
    }

    /**
     * Searches tracks using Spotify's signed-in web player token (when signed in) via pathfinder.
     */
    fun searchTracks(query: String, account: SpotifyAccount): List<Track> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val url = "https://api.spotify.com/v1/search?q=$encoded&type=track&limit=20"
        val body = HttpHelper.get(
            url,
            mapOf(
                "Authorization" to "Bearer ${account.bearerToken}",
                "Accept" to "application/json",
                "User-Agent" to WEB_UA,
            ),
        )
        val items = JSONObject(body).optJSONObject("tracks")?.optJSONArray("items") ?: return emptyList()
        val out = mutableListOf<Track>()
        for (i in 0 until items.length()) {
            val obj = items.optJSONObject(i) ?: continue
            val id = obj.optString("id").takeIf { it.isNotBlank() } ?: continue
            val title = obj.optString("name").takeIf { it.isNotBlank() } ?: continue
            val artistsArr = obj.optJSONArray("artists")
            val artist = buildList {
                if (artistsArr != null) {
                    for (j in 0 until artistsArr.length()) {
                        artistsArr.optJSONObject(j)?.optString("name")?.takeIf { it.isNotBlank() }?.let { add(it) }
                    }
                }
            }.joinToString(", ").ifBlank { "Spotify" }
            val albumObj = obj.optJSONObject("album")
            val album = albumObj?.optString("name").orEmpty().ifBlank { "Spotify" }
            val imageUrl = albumObj?.optJSONArray("images")?.optJSONObject(0)?.optString("url")
                ?.takeIf { HttpHelper.isSafeHttpUrl(it) }
            val durationMs = obj.optLong("duration_ms", 0L).coerceAtLeast(0L)

            out.add(
                Track(
                    id = "sp_$id",
                    uriString = "spotify:track:$id",
                    title = title,
                    artist = artist,
                    album = album,
                    folder = "Spotify",
                    durationMs = durationMs,
                    source = TrackSource.SPOTIFY,
                    sourceId = id,
                    sourceLabel = "Spotify",
                    artworkUrl = imageUrl,
                ),
            )
        }
        return out
    }

    /**
     * Loads the signed-in user's Spotify playlists (always placing Liked Songs first).
     */
    fun fetchLibraryPlaylists(account: SpotifyAccount): List<SpotifyPlaylistSummary> {
        val headers = authHeaders(account)
        val collected = mutableListOf<SpotifyPlaylistSummary>()
        var offset = 0
        while (offset < 500) {
            val variables = JSONObject().apply {
                put("filters", JSONArray().put("Playlists"))
                put("order", JSONObject.NULL)
                put("textFilter", "")
                put(
                    "features",
                    JSONArray()
                        .put("LIKED_SONGS")
                        .put("YOUR_EPISODES_V2")
                        .put("PRERELEASES")
                        .put("EVENTS"),
                )
                put("limit", 50)
                put("offset", offset)
                put("flatten", true)
                put("expandedFolders", JSONArray())
                put("folderUri", JSONObject.NULL)
                put("includeFoldersWhenFlattening", false)
            }
            val root = gqlPost("libraryV3", LIBRARY_HASH, variables, headers)
            val library = root.optJSONObject("data")?.optJSONObject("me")?.optJSONObject("libraryV3")
                ?: throw IllegalStateException("Spotify library response was empty")
            val rawItems = library.optJSONArray("items") ?: JSONArray()
            for (i in 0 until rawItems.length()) {
                val wrapper = rawItems.optJSONObject(i)?.optJSONObject("item") ?: continue
                val typeName = wrapper.optString("__typename")
                if (!typeName.contains("Playlist", ignoreCase = true)) continue
                val data = wrapper.optJSONObject("data") ?: continue
                if (data.optString("__typename") != "Playlist") continue
                val uri = wrapper.optString("_uri").takeIf { it.isNotBlank() } ?: continue
                val name = data.optString("name").takeIf { it.isNotBlank() } ?: continue
                collected.add(
                    SpotifyPlaylistSummary(
                        id = uri.substringAfterLast(':'),
                        name = name,
                        owner = data.optJSONObject("ownerV2")?.optJSONObject("data")?.optString("name"),
                        imageUrl = largestSource(data.optJSONObject("images")),
                    ),
                )
            }
            val total = library.optInt("totalCount", rawItems.length())
            offset += rawItems.length()
            if (rawItems.length() == 0 || offset >= total) break
        }
        return listOf(
            SpotifyPlaylistSummary(
                id = LIKED_ID,
                name = "Liked Songs",
                owner = "Spotify",
                imageUrl = LIKED_COVER,
            ),
        ) + collected
    }

    /**
     * Loads tracks from a signed-in Spotify playlist (or [LIKED_ID]).
     */
    fun fetchPlaylistTracks(account: SpotifyAccount, playlistId: String): List<Track> {
        val headers = authHeaders(account)
        val collected = mutableListOf<Track>()
        var offset = 0
        while (offset < 500) {
            val (items, total, rawCount) = if (playlistId == LIKED_ID) {
                val variables = JSONObject().apply {
                    put("offset", offset)
                    put("limit", 100)
                }
                parseLikedPage(gqlPost("fetchLibraryTracks", LIKED_HASH, variables, headers))
            } else {
                val variables = JSONObject().apply {
                    put("uri", "spotify:playlist:$playlistId")
                    put("offset", offset)
                    put("limit", 100)
                    put("enableWatchFeedEntrypoint", false)
                }
                parseTrackPage(gqlPost("fetchPlaylist", PLAYLIST_V2_HASH, variables, headers))
            }
            collected.addAll(items)
            offset += rawCount
            if (rawCount == 0 || offset >= total) break
        }
        return collected
    }

    fun fetchAccountProfile(bearerToken: String, clientToken: String?): SpotifyAccount {
        return try {
            val body = HttpHelper.get(
                "https://api.spotify.com/v1/me",
                mapOf(
                    "Authorization" to "Bearer $bearerToken",
                    "Accept" to "application/json",
                    "User-Agent" to WEB_UA,
                ),
            )
            val obj = JSONObject(body)
            val name = obj.optString("display_name").ifBlank { obj.optString("id") }.ifBlank { "Spotify Account" }
            val handle = obj.optString("email").ifBlank { obj.optString("id") }.ifBlank { "Signed in" }
            SpotifyAccount(
                bearerToken = bearerToken,
                clientToken = clientToken,
                displayName = name,
                handle = handle,
            )
        } catch (_: Exception) {
            SpotifyAccount(bearerToken = bearerToken, clientToken = clientToken)
        }
    }

    private fun fetchRemainingEmbedTracks(
        playlistId: String,
        token: String,
        start: Int,
        playlistTitle: String,
        coverUrl: String?,
    ): List<Track> {
        val out = mutableListOf<Track>()
        var offset = start
        while (offset < 400) {
            val variables = URLEncoder.encode(
                """{"uri":"spotify:playlist:$playlistId","offset":$offset,"limit":100,"enableWatchFeedEntrypoint":false}""",
                "UTF-8",
            )
            val extensions = URLEncoder.encode(
                """{"persistedQuery":{"version":1,"sha256Hash":"$PLAYLIST_V1_HASH"}}""",
                "UTF-8",
            )
            val url = "$GQL_V1?operationName=fetchPlaylist&variables=$variables&extensions=$extensions"
            val body = HttpHelper.get(
                url,
                mapOf(
                    "User-Agent" to WEB_UA,
                    "Authorization" to "Bearer $token",
                    "App-platform" to "WebPlayer",
                    "Accept" to "application/json",
                ),
            )
            val content = JSONObject(body).optJSONObject("data")
                ?.optJSONObject("playlistV2")
                ?.optJSONObject("content") ?: break
            val items = content.optJSONArray("items") ?: break
            for (i in 0 until items.length()) {
                val data = items.optJSONObject(i)?.optJSONObject("itemV2")?.optJSONObject("data") ?: continue
                val title = data.optString("name").trim()
                if (title.isEmpty()) continue
                val uri = data.optString("uri").ifBlank { data.optString("_uri") }
                val id = uri.substringAfterLast(':').ifBlank { "${playlistId}_${offset + i}" }
                val artist = extractGqlArtists(data)
                val album = data.optJSONObject("albumOfTrack")?.optString("name").orEmpty().ifBlank { playlistTitle }
                val durationMs = data.optJSONObject("duration")?.optLong("totalMilliseconds", 0L) ?: 0L
                val art = lastSourceUrl(data.optJSONObject("albumOfTrack")?.optJSONObject("coverArt")?.optJSONArray("sources"))
                    ?: coverUrl

                out.add(
                    Track(
                        id = "sp_$id",
                        uriString = "spotify:track:$id",
                        title = title,
                        artist = artist,
                        album = album,
                        folder = "Spotify",
                        durationMs = durationMs,
                        source = TrackSource.SPOTIFY,
                        sourceId = id,
                        sourceLabel = "Spotify",
                        artworkUrl = art,
                    ),
                )
            }
            val total = content.optInt("totalCount", 0)
            offset += items.length()
            if (items.length() == 0 || offset >= total) break
        }
        return out
    }

    private fun authHeaders(account: SpotifyAccount): Map<String, String> = buildMap {
        put("Authorization", "Bearer ${account.bearerToken}")
        put("Accept", "application/json")
        put("app-platform", "WebPlayer")
        put("Origin", WEB_ORIGIN)
        put("Referer", "$WEB_ORIGIN/")
        put("User-Agent", WEB_UA)
        account.clientToken?.let { put("Client-Token", it) }
    }

    private fun gqlPost(
        operation: String,
        hash: String,
        variables: JSONObject,
        headers: Map<String, String>,
    ): JSONObject {
        val payload = JSONObject().apply {
            put("variables", variables)
            put("operationName", operation)
            put(
                "extensions",
                JSONObject().put(
                    "persistedQuery",
                    JSONObject().put("version", 1).put("sha256Hash", hash),
                ),
            )
        }.toString()
        val text = HttpHelper.postJson(GQL_V2, payload, headers)
        val root = JSONObject(text)
        val err = root.optJSONArray("errors")?.optJSONObject(0)?.optString("message")
        if (!err.isNullOrBlank()) throw IllegalStateException(err)
        return root
    }

    private fun parseTrackPage(root: JSONObject): Triple<List<Track>, Int, Int> {
        val content = root.optJSONObject("data")?.optJSONObject("playlistV2")?.optJSONObject("content")
            ?: throw IllegalStateException("Spotify playlist response was empty")
        val rawItems = content.optJSONArray("items") ?: JSONArray()
        val out = mutableListOf<Track>()
        for (i in 0 until rawItems.length()) {
            val data = rawItems.optJSONObject(i)?.optJSONObject("itemV2")?.optJSONObject("data") ?: continue
            val title = data.optString("name").trim()
            if (title.isEmpty()) continue
            val uri = data.optString("uri").ifBlank { data.optString("_uri") }
            if (uri.isBlank()) continue
            val id = uri.substringAfterLast(':')
            val albumObj = data.optJSONObject("albumOfTrack")
            out.add(
                Track(
                    id = "sp_$id",
                    uriString = "spotify:track:$id",
                    title = title,
                    artist = extractGqlArtists(data),
                    album = albumObj?.optString("name").orEmpty().ifBlank { "Spotify" },
                    folder = "Spotify",
                    durationMs = data.optJSONObject("duration")?.optLong("totalMilliseconds", 0L) ?: 0L,
                    source = TrackSource.SPOTIFY,
                    sourceId = id,
                    sourceLabel = "Spotify",
                    artworkUrl = lastSourceUrl(albumObj?.optJSONObject("coverArt")?.optJSONArray("sources")),
                ),
            )
        }
        return Triple(out, content.optInt("totalCount", rawItems.length()), rawItems.length())
    }

    private fun parseLikedPage(root: JSONObject): Triple<List<Track>, Int, Int> {
        val tracks = root.optJSONObject("data")?.optJSONObject("me")?.optJSONObject("library")?.optJSONObject("tracks")
            ?: throw IllegalStateException("Spotify liked songs response was empty")
        val rawItems = tracks.optJSONArray("items") ?: JSONArray()
        val out = mutableListOf<Track>()
        for (i in 0 until rawItems.length()) {
            val wrapper = rawItems.optJSONObject(i)?.optJSONObject("track") ?: continue
            val data = wrapper.optJSONObject("data") ?: continue
            val title = data.optString("name").trim()
            if (title.isEmpty()) continue
            val uri = wrapper.optString("_uri").ifBlank { data.optString("uri") }
            if (uri.isBlank()) continue
            val id = uri.substringAfterLast(':')
            val albumObj = data.optJSONObject("albumOfTrack")
            val durationObj = data.optJSONObject("trackDuration") ?: data.optJSONObject("duration")
            out.add(
                Track(
                    id = "sp_$id",
                    uriString = "spotify:track:$id",
                    title = title,
                    artist = extractGqlArtists(data),
                    album = albumObj?.optString("name").orEmpty().ifBlank { "Spotify" },
                    folder = "Spotify Likes",
                    durationMs = durationObj?.optLong("totalMilliseconds", 0L) ?: 0L,
                    source = TrackSource.SPOTIFY,
                    sourceId = id,
                    sourceLabel = "Spotify",
                    artworkUrl = lastSourceUrl(albumObj?.optJSONObject("coverArt")?.optJSONArray("sources")),
                ),
            )
        }
        return Triple(out, tracks.optInt("totalCount", rawItems.length()), rawItems.length())
    }

    private fun extractGqlArtists(data: JSONObject): String {
        val items = data.optJSONObject("artists")?.optJSONArray("items") ?: return "Spotify"
        val names = mutableListOf<String>()
        for (i in 0 until items.length()) {
            items.optJSONObject(i)?.optJSONObject("profile")?.optString("name")
                ?.takeIf { it.isNotBlank() }?.let { names.add(it) }
        }
        return names.joinToString(", ").ifBlank { "Spotify" }
    }

    private fun extractEmbedCover(entity: JSONObject): String? {
        val visual = entity.optJSONObject("visualIdentity")?.optJSONArray("image")
        if (visual != null && visual.length() > 0) {
            val url = visual.optJSONObject(0)?.optString("url")
            if (HttpHelper.isSafeHttpUrl(url)) return url
        }
        val cover = entity.optJSONObject("coverArt")?.optJSONArray("sources")
        return lastSourceUrl(cover)
    }

    private fun largestSource(images: JSONObject?): String? {
        val sources = images?.optJSONArray("items")?.optJSONObject(0)?.optJSONArray("sources") ?: return null
        var bestUrl: String? = null
        var bestWidth = -1
        for (i in 0 until sources.length()) {
            val s = sources.optJSONObject(i) ?: continue
            val url = s.optString("url").takeIf { HttpHelper.isSafeHttpUrl(it) } ?: continue
            val w = s.optInt("width", 0)
            if (w >= bestWidth) {
                bestWidth = w
                bestUrl = url
            }
        }
        return bestUrl
    }

    private fun lastSourceUrl(sources: JSONArray?): String? {
        if (sources == null || sources.length() == 0) return null
        for (i in sources.length() - 1 downTo 0) {
            val url = sources.optJSONObject(i)?.optString("url")
            if (HttpHelper.isSafeHttpUrl(url)) return url
        }
        return null
    }
}
