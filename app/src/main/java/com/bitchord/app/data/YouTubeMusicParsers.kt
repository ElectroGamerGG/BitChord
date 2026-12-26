package com.bitchord.app.data

import com.bitchord.app.model.SearchSuggestions
import com.bitchord.app.model.Track
import com.bitchord.app.model.TrackSource
import org.json.JSONArray
import org.json.JSONObject

/**
 * Pure JSON response parsers for YouTube Music browse, search, search suggestions,
 * and account menu responses returned by InnerTubeX.
 */
internal object YouTubeMusicParsers {
    private val DURATION_REGEX = Regex("^\\d+:\\d{2}(:\\d{2})?$")

    /** Parses `music/get_search_suggestions` response into query strings and song preview rows. */
    fun parseSearchSuggestions(root: JSONObject, sourceLabel: String = "YouTube Music"): SearchSuggestions {
        val queries = LinkedHashSet<String>()
        val suggestionRenderers = mutableListOf<JSONObject>()
        collectObjects(root, "searchSuggestionRenderer", suggestionRenderers)
        for (item in suggestionRenderers) {
            val fromEndpoint = item.optJSONObject("navigationEndpoint")
                ?.optJSONObject("searchEndpoint")
                ?.optString("query")
                ?.trim()
            val fromText = extractText(item.optJSONObject("suggestion"))?.trim()
            val chosen = fromEndpoint?.takeIf { it.isNotBlank() } ?: fromText?.takeIf { it.isNotBlank() }
            if (chosen != null) queries.add(chosen)
            if (queries.size >= 8) break
        }
        val tracks = parseMusicResponsiveItems(root, sourceLabel).take(6)
        return SearchSuggestions(
            queries = queries.toList(),
            tracks = tracks,
        )
    }

    fun parseMusicResponsiveItems(root: JSONObject, sourceLabel: String): List<Track> {
        val renderers = mutableListOf<JSONObject>()
        collectObjects(root, "musicResponsiveListItemRenderer", renderers)
        val results = mutableListOf<Track>()
        val seenIds = mutableSetOf<String>()

        for (item in renderers) {
            val videoId = findVideoId(item) ?: continue
            if (videoId.length < 6 || !seenIds.add(videoId)) continue

            val flexCols = item.optJSONArray("flexColumns") ?: continue
            val title = flexCols.optJSONObject(0)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
                ?.let { extractText(it) }
                ?.takeIf { it.isNotBlank() } ?: continue

            val metaParts = mutableListOf<String>()
            val secondCol = flexCols.optJSONObject(1)
                ?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")
                ?.optJSONObject("text")
                ?.optJSONArray("runs")
            if (secondCol != null) {
                for (j in 0 until secondCol.length()) {
                    val txt = secondCol.optJSONObject(j)?.optString("text")?.trim().orEmpty()
                    if (txt.isNotEmpty() && txt != "•" && txt != "·" && txt != "Song" && txt != "Video") {
                        metaParts.add(txt)
                    }
                }
            }

            val durationText = metaParts.lastOrNull { it.matches(DURATION_REGEX) }
            val durationMs = durationText?.let { parseDurationMs(it) } ?: 0L
            val artist = metaParts.firstOrNull { it != durationText } ?: "YouTube Music"
            val album = metaParts.firstOrNull { it != artist && it != durationText } ?: "YouTube Music"

            val thumbArr = item.optJSONObject("thumbnail")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
            val artUrl = thumbArr?.optJSONObject(thumbArr.length() - 1)?.optString("url")
                ?.takeIf { HttpHelper.isSafeHttpUrl(it) }

            results.add(
                Track(
                    id = "yt_$videoId",
                    uriString = videoId,
                    title = title,
                    artist = artist,
                    album = album,
                    folder = sourceLabel,
                    durationMs = durationMs,
                    source = TrackSource.YOUTUBE_MUSIC,
                    sourceId = videoId,
                    sourceLabel = sourceLabel,
                    artworkUrl = artUrl,
                ),
            )
            if (results.size >= 30) break
        }
        return results
    }

    fun parseMusicTwoRowItems(root: JSONObject, sourceLabel: String): List<Track> {
        val renderers = mutableListOf<JSONObject>()
        collectObjects(root, "musicTwoRowItemRenderer", renderers)
        val out = mutableListOf<Track>()
        val seen = mutableSetOf<String>()
        for (item in renderers) {
            val videoId = item.optJSONObject("navigationEndpoint")
                ?.optJSONObject("watchEndpoint")
                ?.optString("videoId")
                ?.takeIf { it.length >= 6 } ?: continue
            if (!seen.add(videoId)) continue
            val title = extractText(item.optJSONObject("title"))?.takeIf { it.isNotBlank() } ?: continue
            val subtitleRuns = item.optJSONObject("subtitle")?.optJSONArray("runs")
            val artistParts = mutableListOf<String>()
            if (subtitleRuns != null) {
                for (i in 0 until subtitleRuns.length()) {
                    val txt = subtitleRuns.optJSONObject(i)?.optString("text")?.trim().orEmpty()
                    if (txt.isEmpty() || txt == "•" || txt == "·" || txt == "Song" || txt == "Video" ||
                        txt.contains("views", ignoreCase = true)
                    ) continue
                    artistParts.add(txt)
                }
            }
            val artist = artistParts.firstOrNull() ?: "YouTube Music"
            val thumbArr = item.optJSONObject("thumbnailRenderer")
                ?.optJSONObject("musicThumbnailRenderer")
                ?.optJSONObject("thumbnail")
                ?.optJSONArray("thumbnails")
            val artUrl = thumbArr?.optJSONObject(thumbArr.length() - 1)?.optString("url")
                ?.takeIf { HttpHelper.isSafeHttpUrl(it) }
            out.add(
                Track(
                    id = "yt_$videoId",
                    uriString = videoId,
                    title = title,
                    artist = artist,
                    album = sourceLabel,
                    folder = sourceLabel,
                    durationMs = 0L,
                    source = TrackSource.YOUTUBE_MUSIC,
                    sourceId = videoId,
                    sourceLabel = sourceLabel,
                    artworkUrl = artUrl,
                ),
            )
            if (out.size >= 30) break
        }
        return out
    }

    /** Parses desktop `youtube.com/results` `ytInitialData` `videoRenderer` items into [Track]s. */
    fun parseWebVideoRenderers(root: JSONObject, sourceLabel: String = "YouTube Music"): List<Track> {
        val renderers = mutableListOf<JSONObject>()
        collectObjects(root, "videoRenderer", renderers)
        val out = mutableListOf<Track>()
        val seen = mutableSetOf<String>()
        for (item in renderers) {
            val videoId = item.optString("videoId").takeIf { it.length == 11 } ?: continue
            if (!seen.add(videoId)) continue
            val title = extractText(item.optJSONObject("title"))?.takeIf { it.isNotBlank() } ?: continue
            val artist = extractText(item.optJSONObject("ownerText"))
                ?: extractText(item.optJSONObject("longBylineText"))
                ?: extractText(item.optJSONObject("shortBylineText"))
                ?: "YouTube Music"
            val durationText = extractText(item.optJSONObject("lengthText"))?.trim()
            val durationMs = durationText?.let { parseDurationMs(it) } ?: 0L
            val thumbs = item.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
            val artUrl = thumbs?.optJSONObject(thumbs.length() - 1)?.optString("url")
                ?.takeIf { HttpHelper.isSafeHttpUrl(it) }
            out.add(
                Track(
                    id = "yt_$videoId",
                    uriString = videoId,
                    title = title,
                    artist = artist,
                    album = sourceLabel,
                    folder = sourceLabel,
                    durationMs = durationMs,
                    source = TrackSource.YOUTUBE_MUSIC,
                    sourceId = videoId,
                    sourceLabel = sourceLabel,
                    artworkUrl = artUrl,
                ),
            )
            if (out.size >= 30) break
        }
        return out
    }

    private val INITIAL_DATA_PUSH_REGEX = Regex("""initialData\.push\(\{(?:[^{}]|\{[^{}]*\})*?data:\s*'((?:\\.|[^'\\])*)'\}\s*\)""")
    private val YT_INITIAL_DATA_REGEX = Regex("""(?:var\s+ytInitialData|window\["ytInitialData"\])\s*=\s*(\{.*?\});\s*</script>""", RegexOption.DOT_MATCHES_ALL)

    /**
     * Extracts decoded JSON payloads embedded in `music.youtube.com` HTML pages
     * (`initialData.push({..., data: '...'})`), returning valid [JSONObject] payloads.
     */
    fun extractInitialDataJsonObjects(html: String): List<JSONObject> {
        if (html.isBlank()) return emptyList()
        val out = mutableListOf<JSONObject>()
        INITIAL_DATA_PUSH_REGEX.findAll(html).forEach { match ->
            val raw = match.groupValues.getOrNull(1) ?: return@forEach
            val decoded = unescapeJsSingleQuoted(raw)
            runCatching { JSONObject(decoded) }.getOrNull()?.let { out.add(it) }
        }
        return out
    }

    /** Extracts `ytInitialData` JSON object from a desktop `youtube.com/results` HTML page. */
    fun extractYtInitialData(html: String): JSONObject? {
        if (html.isBlank()) return null
        val match = YT_INITIAL_DATA_REGEX.find(html) ?: return null
        return runCatching { JSONObject(match.groupValues[1]) }.getOrNull()
    }

    internal fun unescapeJsSingleQuoted(input: String): String {
        val sb = StringBuilder(input.length)
        var i = 0
        val n = input.length
        while (i < n) {
            val c = input[i]
            if (c == '\\' && i + 1 < n) {
                when (val nxt = input[i + 1]) {
                    'x' -> {
                        if (i + 3 < n) {
                            val code = input.substring(i + 2, i + 4).toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 4
                                continue
                            }
                        }
                        sb.append(nxt)
                        i += 2
                    }
                    'u' -> {
                        if (i + 5 < n) {
                            val code = input.substring(i + 2, i + 6).toIntOrNull(16)
                            if (code != null) {
                                sb.append(code.toChar())
                                i += 6
                                continue
                            }
                        }
                        sb.append(nxt)
                        i += 2
                    }
                    'n' -> { sb.append('\n'); i += 2 }
                    'r' -> { sb.append('\r'); i += 2 }
                    't' -> { sb.append('\t'); i += 2 }
                    'b' -> { sb.append('\b'); i += 2 }
                    'f' -> { sb.append('\u000C'); i += 2 }
                    else -> { sb.append(nxt); i += 2 }
                }
            } else {
                sb.append(c)
                i += 1
            }
        }
        return sb.toString()
    }

    fun extractAccountHeader(response: JSONObject): Pair<String, String> {
        var name = "YouTube Music Account"
        var handle = "Signed in"
        val header = findObject(response, "activeAccountHeaderRenderer")
        if (header != null) {
            extractText(header.optJSONObject("accountName"))?.let { name = it }
            extractText(header.optJSONObject("email"))?.let { handle = it }
                ?: extractText(header.optJSONObject("channelHandle"))?.let { handle = it }
        }
        return name to handle
    }

    private fun parseDurationMs(text: String): Long {
        val parts = text.split(':').mapNotNull { it.toLongOrNull() }
        return when (parts.size) {
            2 -> (parts[0] * 60L + parts[1]) * 1000L
            3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L
            else -> 0L
        }
    }

    private fun extractText(obj: JSONObject?): String? {
        if (obj == null) return null
        val simple = obj.optString("simpleText")
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return null
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            sb.append(runs.optJSONObject(i)?.optString("text").orEmpty())
        }
        return sb.toString().takeIf { it.isNotBlank() }
    }

    private fun findVideoId(obj: JSONObject): String? {
        obj.optJSONObject("playlistItemData")?.optString("videoId")?.takeIf { it.isNotBlank() }?.let { return it }
        obj.optJSONObject("overlay")
            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("musicPlayButtonRenderer")
            ?.optJSONObject("playNavigationEndpoint")
            ?.optJSONObject("watchEndpoint")
            ?.optString("videoId")
            ?.takeIf { it.isNotBlank() }?.let { return it }
        return findString(obj, "videoId")
    }

    private fun findObject(node: Any?, key: String): JSONObject? {
        when (node) {
            is JSONObject -> {
                if (node.has(key)) node.optJSONObject(key)?.let { return it }
                val iter = node.keys()
                while (iter.hasNext()) {
                    val found = findObject(node.opt(iter.next()), key)
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findObject(node.opt(i), key)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun findString(node: Any?, key: String): String? {
        when (node) {
            is JSONObject -> {
                val direct = node.optString(key)
                if (direct.isNotBlank() && node.opt(key) is String) return direct
                val iter = node.keys()
                while (iter.hasNext()) {
                    val found = findString(node.opt(iter.next()), key)
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findString(node.opt(i), key)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    private fun collectObjects(node: Any?, key: String, out: MutableList<JSONObject>) {
        when (node) {
            is JSONObject -> {
                if (node.has(key)) {
                    node.optJSONObject(key)?.let { out.add(it) }
                }
                val iter = node.keys()
                while (iter.hasNext()) {
                    collectObjects(node.opt(iter.next()), key, out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    collectObjects(node.opt(i), key, out)
                }
            }
        }
    }
}
