package com.bitchord.app.data

import com.bitchord.app.model.AddonConfig
import com.bitchord.app.model.ResolvedStream
import com.bitchord.app.model.Track
import com.bitchord.app.model.TrackSource
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.net.URLEncoder

/**
 * Full-featured HTTP JSON addon client supporting:
 * - Root addon URLs (auto-appends /manifest.json) and direct /manifest.json URLs
 * - Graceful manifest parsing (id, name, version, resources, endpoints, headers)
 * - Search, catalog browsing, and lazy /stream/{id} endpoint resolution
 * - Stream probing (Range: bytes=0-1023) with custom headers before playback
 * Strictly data-only (JSON over HTTP/HTTPS); never downloads or executes external code.
 */
object AddonClient {

    data class ManifestLoadResult(
        val config: AddonConfig,
        val statusMessage: String,
    )

    // Test hooks (defaults use real network via HttpHelper)
    @Volatile internal var httpGetFn: (url: String, headers: Map<String, String>) -> String = { url, headers ->
        HttpHelper.get(url, headers, connectTimeoutMs = 8_000, readTimeoutMs = 10_000)
    }

    @Volatile internal var probeFn: (url: String, headers: Map<String, String>) -> StreamProbeResult = { url, headers ->
        HttpHelper.probeStream(url, headers, allowVideoMp4 = false)
    }

    fun normalizeBaseUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        return when {
            trimmed.endsWith("/manifest.json", ignoreCase = true) -> trimmed.substringBeforeLast('/')
            trimmed.contains("{query}") -> trimmed.substringBefore("?").substringBeforeLast('/').ifBlank { trimmed }
            trimmed.endsWith(".json", ignoreCase = true) -> trimmed.substringBeforeLast('/')
            else -> trimmed
        }
    }

    fun normalizeManifestUrl(rawUrl: String): String {
        val trimmed = rawUrl.trim().trimEnd('/')
        return when {
            trimmed.contains("{query}") -> trimmed
            trimmed.endsWith("/manifest.json", ignoreCase = true) -> trimmed
            trimmed.endsWith(".json", ignoreCase = true) -> trimmed
            else -> "$trimmed/manifest.json"
        }
    }

    /**
     * Fetches and validates an addon manifest from either a root URL or a direct /manifest.json URL.
     * Tolerates missing optional fields while throwing clear, user-readable errors on bad URLs,
     * HTTP failures, or invalid JSON.
     */
    fun installFromUrl(optionalName: String, rawUrl: String): ManifestLoadResult {
        val cleanedUrl = rawUrl.trim()
        if (!HttpHelper.isSafeHttpUrl(cleanedUrl)) {
            throw IllegalArgumentException("URL must start with https:// or http://")
        }
        val manualName = optionalName.trim()

        // Explicit {query} search template URL
        if (cleanedUrl.contains("{query}")) {
            val host = runCatching { URI(cleanedUrl).host }.getOrNull() ?: "Custom Addon"
            val name = manualName.ifBlank { host }
            val cfg = AddonConfig(
                id = "custom_${System.currentTimeMillis()}",
                name = name,
                url = cleanedUrl,
                enabled = true,
                isBuiltIn = false,
                kind = "CUSTOM",
                note = "Search template addon",
                resources = listOf("search"),
                searchEndpoint = cleanedUrl,
            )
            return ManifestLoadResult(cfg, "Installed \"$name\" (search template)")
        }

        val manifestUrl = normalizeManifestUrl(cleanedUrl)
        val baseUrl = normalizeBaseUrl(cleanedUrl)
        val manifestBody = try {
            httpGetFn(manifestUrl, emptyMap())
        } catch (manifestErr: Exception) {
            // If user provided a non-manifest root URL that returns valid JSON (e.g. direct API), probe it
            if (!cleanedUrl.trimEnd('/').endsWith("/manifest.json", ignoreCase = true)) {
                try {
                    val rootBody = httpGetFn(cleanedUrl.trimEnd('/'), emptyMap())
                    val trimmedRoot = rootBody.trim()
                    if (trimmedRoot.startsWith("{") || trimmedRoot.startsWith("[")) {
                        val host = runCatching { URI(baseUrl).host }.getOrNull() ?: "Custom Addon"
                        val name = manualName.ifBlank { host }
                        val cfg = AddonConfig(
                            id = "custom_${System.currentTimeMillis()}",
                            name = name,
                            url = baseUrl,
                            enabled = true,
                            isBuiltIn = false,
                            kind = "CUSTOM",
                            note = baseUrl,
                            resources = listOf("search", "stream"),
                        )
                        return ManifestLoadResult(cfg, "Connected (valid JSON API)")
                    }
                } catch (_: Exception) {
                    // Fall through to throw the clearest manifest error
                }
            }
            throw IllegalStateException("Could not reach addon (${SharedNetwork.redactForLog(manifestErr.message ?: "network error")})")
        }

        val json = try {
            JSONObject(manifestBody.trim())
        } catch (_: Exception) {
            throw IllegalStateException("Addon returned invalid JSON manifest")
        }

        val hostFallback = runCatching { URI(baseUrl).host }.getOrNull() ?: "Custom Addon"
        val id = json.optString("id").trim().ifBlank {
            "custom_${System.currentTimeMillis()}"
        }.let { raw ->
            if (raw.startsWith("builtin_")) "custom_$raw" else raw
        }
        val name = manualName.ifBlank {
            json.optString("name").trim().ifBlank { hostFallback }
        }
        val version = json.optString("version").trim()
        val description = json.optString("description").trim()
        val resources = parseResources(json)
        val headers = parseHeadersMap(json.optJSONObject("headers"))

        val endpointsObj = json.optJSONObject("endpoints")
        val searchEndpoint = (
            json.optString("searchUrl").ifBlank { null }
                ?: json.optString("search").takeIf { it.contains("/") || it.contains("{query}") }
                ?: endpointsObj?.optString("search")?.takeIf { it.isNotBlank() }
            )?.let { resolveEndpointUrl(baseUrl, it) }
        val streamEndpoint = (
            json.optString("streamUrl").ifBlank { null }
                ?: json.optString("stream").takeIf { it.contains("/") || it.contains("{id}") }
                ?: endpointsObj?.optString("stream")?.takeIf { it.isNotBlank() }
            )?.let { resolveEndpointUrl(baseUrl, it) }
        val catalogEndpoint = (
            json.optString("catalogUrl").ifBlank { null }
                ?: json.optString("catalog").takeIf { it.contains("/") }
                ?: endpointsObj?.optString("catalog")?.takeIf { it.isNotBlank() }
            )?.let { resolveEndpointUrl(baseUrl, it) }

        val bitchordAuth = json.optBoolean("bitchordAuth", false)
        val resSummary = if (resources.isNotEmpty()) resources.joinToString(", ") else "search, stream"
        val versionTag = if (version.isNotBlank()) "v$version · " else ""
        val verificationNote = if (bitchordAuth) "" else " · Unverified"
        val note = description.ifBlank { "$versionTag$baseUrl" }

        val config = AddonConfig(
            id = id,
            name = name,
            url = baseUrl,
            enabled = true,
            isBuiltIn = false,
            kind = "CUSTOM",
            note = note,
            version = version,
            resources = resources.ifEmpty { listOf("search", "stream") },
            searchEndpoint = searchEndpoint,
            streamEndpoint = streamEndpoint,
            catalogEndpoint = catalogEndpoint,
            headers = headers,
            bitchordAuth = bitchordAuth,
        )
        return ManifestLoadResult(config, "Connected · ${versionTag}$resSummary$verificationNote")
    }

    /**
     * Re-validates and updates an existing custom addon's name/URL while preserving its [AddonConfig.id]
     * and [AddonConfig.enabled] toggle state. Throws clear inline errors without modifying other addons.
     */
    fun editFromUrl(existing: AddonConfig, newName: String, newUrl: String): ManifestLoadResult {
        val loaded = installFromUrl(newName, newUrl)
        val merged = loaded.config.copy(
            id = existing.id,
            enabled = existing.enabled,
            name = newName.trim().ifBlank { loaded.config.name },
        )
        return ManifestLoadResult(merged, loaded.statusMessage)
    }

    fun testConnection(addon: AddonConfig): String {
        val rawUrl = addon.url.trim()
        if (!HttpHelper.isSafeHttpUrl(rawUrl)) {
            throw IllegalArgumentException("URL must start with https:// or http://")
        }
        if (rawUrl.contains("{query}")) {
            val probeUrl = rawUrl.replace("{query}", "test")
            val body = httpGetFn(probeUrl, addon.headers).trim()
            return if (body.startsWith("{") || body.startsWith("[")) {
                "Connected (valid JSON)"
            } else {
                throw IllegalStateException("Endpoint did not return JSON")
            }
        }
        val manifestUrl = normalizeManifestUrl(rawUrl)
        val body = try {
            httpGetFn(manifestUrl, addon.headers).trim()
        } catch (_: Exception) {
            httpGetFn(normalizeBaseUrl(rawUrl), addon.headers).trim()
        }
        if (body.startsWith("{")) {
            val obj = runCatching { JSONObject(body) }.getOrNull()
            if (obj != null) {
                val version = obj.optString("version").trim()
                val resources = parseResources(obj)
                val vStr = if (version.isNotBlank()) "v$version" else ""
                val rStr = if (resources.isNotEmpty()) resources.joinToString(", ") else ""
                val detail = listOf(vStr, rStr).filter { it.isNotBlank() }.joinToString(" · ")
                return if (detail.isNotBlank()) "Connected ($detail)" else "Connected (valid JSON)"
            }
        }
        return if (body.startsWith("[")) {
            "Connected (valid JSON)"
        } else {
            throw IllegalStateException("Addon returned invalid JSON")
        }
    }

    fun fetchCatalog(addon: AddonConfig): List<Track> {
        val rawUrl = addon.url.trim()
        if (!HttpHelper.isSafeHttpUrl(rawUrl) || rawUrl.contains("{query}")) return emptyList()
        val base = normalizeBaseUrl(rawUrl)
        val origin = originUrl(base)
        val candidates = buildList {
            addon.catalogEndpoint?.takeIf { it.isNotBlank() }?.let { ep ->
                add(ep)
                originFallbackUrl(base, origin, ep)?.let { add(it) }
            }
            add("$base/catalog")
            add("$base/catalog/music/top.json")
            add("$base/tracks")
            add("$base/api/trending")
            add("$base/trending")
            if (origin != null && origin != base) {
                add("$origin/catalog")
            }
        }.distinct()

        for (endpoint in candidates) {
            try {
                val text = httpGetFn(endpoint, addon.headers)
                val parsed = parseTracks(text, addon)
                if (parsed.isNotEmpty()) return parsed
            } catch (_: Exception) {
            }
        }
        return emptyList()
    }

    fun search(addon: AddonConfig, query: String): List<Track> {
        val cleanQuery = query.trim()
        if (cleanQuery.isEmpty()) return emptyList()
        val encoded = URLEncoder.encode(cleanQuery, "UTF-8")
        val rawUrl = addon.url.trim()
        if (!HttpHelper.isSafeHttpUrl(rawUrl)) return emptyList()

        val searchEndpoints = buildSearchUrls(addon, encoded)
        var lastError: Exception? = null
        for (endpoint in searchEndpoints) {
            try {
                val text = httpGetFn(endpoint, addon.headers)
                val parsed = parseTracks(text, addon)
                if (parsed.isNotEmpty()) return parsed
            } catch (e: Exception) {
                lastError = e
            }
        }
        if (lastError != null && searchEndpoints.size == 1) {
            throw lastError
        }
        return emptyList()
    }

    /**
     * Resolves an addon track to a verified playable HTTP(S) audio URL with required headers.
     * Supports both inline stream URLs and lazy /stream/{id} endpoints (including Stremio-style
     * `streams` arrays and `behaviorHints.proxyHeaders`). Probes with Range: bytes=0-1023 so broken
     * addon streams fail fast and fall back cleanly to YouTube Music.
     */
    fun resolveStream(track: Track, addon: AddonConfig? = null): ResolvedStream {
        val baseHeaders = buildMap<String, String> {
            addon?.headers?.let { putAll(it) }
            putAll(track.streamHeaders)
        }

        // Case 1: Track already holds a direct HTTP(S) audio stream URL
        if (HttpHelper.isSafeHttpUrl(track.uriString)) {
            val probe = probeFn(track.uriString, baseHeaders)
            if (!probe.ok) {
                throw IllegalStateException("Addon stream unavailable (${probe.error ?: "HTTP ${probe.statusCode}"})")
            }
            return ResolvedStream(
                url = track.uriString,
                headers = baseHeaders,
                resolvedLabel = track.sourceLabel.ifBlank { addon?.name ?: "Addon" },
                winningClient = addon?.name ?: "Addon",
                mimeType = probe.contentType,
            )
        }

        // Case 2: Lazy stream lookup via addon's /stream endpoint
        val streamId = track.addonStreamId?.takeIf { it.isNotBlank() }
            ?: track.uriString.substringAfterLast('/').takeIf { it.isNotBlank() }
            ?: throw IllegalStateException("Addon track has no stream URL or track ID")

        if (addon == null || !HttpHelper.isSafeHttpUrl(addon.url)) {
            throw IllegalStateException("Addon configuration missing for \"${track.title}\"")
        }

        val encodedId = URLEncoder.encode(streamId, "UTF-8")
        val base = normalizeBaseUrl(addon.url)
        val origin = originUrl(base)
        val endpoints = buildList {
            addon.streamEndpoint?.takeIf { it.isNotBlank() }?.let { tmpl ->
                val primary = if (tmpl.contains("{id}")) tmpl.replace("{id}", encodedId)
                else "${tmpl.trimEnd('/')}/$encodedId"
                add(primary)
                originFallbackUrl(base, origin, primary)?.let { add(it) }
            }
            add("$base/stream/$encodedId")
            add("$base/stream/music/$encodedId.json")
            add("$base/stream/track/$encodedId.json")
            add("$base/api/songs/$encodedId")
            add("$base/tracks/$encodedId/stream")
            if (origin != null && origin != base) {
                add("$origin/stream/$encodedId")
            }
        }.distinct()

        var lastError = "no playable stream returned"
        for (endpoint in endpoints) {
            try {
                val jsonText = httpGetFn(endpoint, addon.headers)
                val extracted = extractResolvedStream(jsonText, baseHeaders)
                if (extracted != null) {
                    val probe = probeFn(extracted.url, extracted.headers)
                    if (probe.ok) {
                        return extracted.copy(
                            resolvedLabel = addon.name,
                            winningClient = addon.name,
                            mimeType = probe.contentType ?: extracted.mimeType,
                        )
                    }
                    lastError = probe.error ?: "HTTP ${probe.statusCode}"
                }
            } catch (e: Exception) {
                lastError = e.message ?: "request failed"
            }
        }
        throw IllegalStateException("${addon.name} stream failed ($lastError)")
    }

    private fun buildSearchUrls(addon: AddonConfig, encodedQuery: String): List<String> {
        val rawUrl = addon.url.trim()
        if (rawUrl.contains("{query}")) {
            return listOf(rawUrl.replace("{query}", encodedQuery))
        }
        val base = normalizeBaseUrl(rawUrl)
        val origin = originUrl(base)
        return buildList {
            addon.searchEndpoint?.takeIf { it.isNotBlank() }?.let { tmpl ->
                val primary = if (tmpl.contains("{query}")) {
                    tmpl.replace("{query}", encodedQuery)
                } else {
                    val sep = if (tmpl.contains('?')) '&' else '?'
                    "$tmpl${sep}q=$encodedQuery"
                }
                add(primary)
                originFallbackUrl(base, origin, primary)?.let { add(it) }
            }
            add("$base/search?q=$encodedQuery")
            add("$base/api/search/songs?query=$encodedQuery")
            add("$base/search/songs?query=$encodedQuery")
            add("$base/api/search?q=$encodedQuery")
            add("$base/search/tracks?q=$encodedQuery")
            add("$base/catalog/music/top/search=$encodedQuery.json")
            add("$base/tracks?q=$encodedQuery")
            add("$base/songs?query=$encodedQuery")
            if (origin != null && origin != base) {
                add("$origin/search?q=$encodedQuery")
            }
        }.distinct()
    }

    private fun originUrl(baseUrl: String): String? {
        return runCatching {
            val uri = URI(baseUrl)
            val portPart = if (uri.port > 0) ":${uri.port}" else ""
            if (uri.scheme != null && uri.host != null) "${uri.scheme}://${uri.host}$portPart" else null
        }.getOrNull()
    }

    private fun originFallbackUrl(baseUrl: String, origin: String?, resolved: String): String? {
        if (origin == null || origin == baseUrl.trimEnd('/')) return null
        val prefix = baseUrl.trimEnd('/')
        return if (resolved.startsWith("$prefix/")) {
            "$origin${resolved.removePrefix(prefix)}"
        } else {
            null
        }
    }

    private fun resolveEndpointUrl(baseUrl: String, endpoint: String): String {
        val clean = endpoint.trim()
        return if (HttpHelper.isSafeHttpUrl(clean)) {
            clean
        } else {
            val path = if (clean.startsWith("/")) clean else "/$clean"
            "${baseUrl.trimEnd('/')}$path"
        }
    }

    private fun parseResources(json: JSONObject): List<String> {
        val arr = json.optJSONArray("resources") ?: return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            val entry = arr.opt(i)
            when (entry) {
                is String -> if (entry.isNotBlank()) out.add(entry.trim().lowercase())
                is JSONObject -> entry.optString("name").trim().lowercase().takeIf { it.isNotBlank() }?.let { out.add(it) }
            }
        }
        return out.distinct()
    }

    private fun parseHeadersMap(obj: JSONObject?): Map<String, String> {
        if (obj == null) return emptyMap()
        val map = mutableMapOf<String, String>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val k = keys.next()
            val v = obj.optString(k)
            if (k.isNotBlank() && v.isNotBlank()) map[k] = v
        }
        return map
    }

    internal fun extractResolvedStream(rawJson: String, defaultHeaders: Map<String, String>): ResolvedStream? {
        val obj = runCatching { JSONObject(rawJson.trim()) }.getOrNull() ?: return null

        // Direct top-level stream object
        extractStreamUrl(obj)?.let { url ->
            val headers = defaultHeaders + parseHeadersMap(obj.optJSONObject("headers"))
            return ResolvedStream(url = url, headers = headers, mimeType = obj.optString("mimeType").takeIf { it.isNotBlank() })
        }

        // Stremio-style `streams` array with optional behaviorHints.proxyHeaders.request
        obj.optJSONArray("streams")?.let { streams ->
            for (i in 0 until streams.length()) {
                val entry = streams.optJSONObject(i) ?: continue
                val url = extractStreamUrl(entry) ?: continue
                val proxyHeaders = entry.optJSONObject("behaviorHints")
                    ?.optJSONObject("proxyHeaders")
                    ?.optJSONObject("request")
                val headers = defaultHeaders + parseHeadersMap(entry.optJSONObject("headers")) + parseHeadersMap(proxyHeaders)
                return ResolvedStream(url = url, headers = headers, mimeType = entry.optString("mimeType").takeIf { it.isNotBlank() })
            }
        }

        // Nested `data` object or array (e.g. JioSaavn community APIs)
        obj.optJSONObject("data")?.let { dataObj ->
            extractStreamUrl(dataObj)?.let { url ->
                return ResolvedStream(url = url, headers = defaultHeaders + parseHeadersMap(dataObj.optJSONObject("headers")))
            }
        }
        obj.optJSONArray("data")?.optJSONObject(0)?.let { first ->
            extractStreamUrl(first)?.let { url ->
                return ResolvedStream(url = url, headers = defaultHeaders + parseHeadersMap(first.optJSONObject("headers")))
            }
        }
        return null
    }

    internal fun parseTracks(rawJson: String, addon: AddonConfig): List<Track> {
        val array = extractResultsArray(rawJson) ?: return emptyList()
        val out = mutableListOf<Track>()

        for (i in 0 until array.length()) {
            val item = array.optJSONObject(i) ?: continue
            val title = item.optString("title")
                .ifBlank { item.optString("name") }
                .takeIf { it.isNotBlank() } ?: continue

            val inlineStreamUrl = extractStreamUrl(item)
            val rawId = item.optString("id").trim()
                .ifBlank { inlineStreamUrl?.let { Integer.toHexString(it.hashCode()) }.orEmpty() }
            if (inlineStreamUrl == null && rawId.isBlank()) continue

            val uriString = inlineStreamUrl ?: "addon://${addon.id}/$rawId"
            val artist = extractArtist(item, addon.name)
            val album = extractAlbum(item, addon.name)
            val durationMs = extractDurationMs(item)
            val artUrl = extractImageUrl(item)
            val itemHeaders = parseHeadersMap(item.optJSONObject("headers"))

            out.add(
                Track(
                    id = "addon_${addon.id}_$rawId",
                    uriString = uriString,
                    title = title,
                    artist = artist,
                    album = album,
                    folder = addon.name,
                    durationMs = durationMs,
                    source = TrackSource.ADDON,
                    sourceId = addon.id,
                    sourceLabel = addon.name,
                    artworkUrl = artUrl,
                    streamHeaders = itemHeaders,
                    addonStreamId = rawId.takeIf { it.isNotBlank() },
                ),
            )
            if (out.size >= 30) break
        }
        return out
    }

    private fun extractResultsArray(rawJson: String): JSONArray? {
        val trimmed = rawJson.trim()
        if (trimmed.startsWith("[")) return JSONArray(trimmed)
        val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
        obj.optJSONArray("results")?.let { return it }
        obj.optJSONArray("songs")?.let { return it }
        obj.optJSONArray("tracks")?.let { return it }
        obj.optJSONArray("metas")?.let { return it }
        obj.optJSONObject("data")?.optJSONArray("results")?.let { return it }
        obj.optJSONObject("data")?.optJSONArray("songs")?.let { return it }
        obj.optJSONObject("data")?.optJSONArray("tracks")?.let { return it }
        obj.optJSONArray("data")?.let { return it }
        return null
    }

    private fun extractStreamUrl(item: JSONObject): String? {
        listOf("streamUrl", "stream_url", "audioUrl", "audio_url", "mediaUrl", "url").forEach { key ->
            val v = item.optString(key)
            if (HttpHelper.isSafeHttpUrl(v)) return v
        }
        val downloads = item.optJSONArray("downloadUrl")
        if (downloads != null && downloads.length() > 0) {
            for (i in downloads.length() - 1 downTo 0) {
                val entry = downloads.optJSONObject(i) ?: continue
                val url = entry.optString("url").ifBlank { entry.optString("link") }
                if (HttpHelper.isSafeHttpUrl(url)) return url
            }
        }
        return null
    }

    private fun extractArtist(item: JSONObject, fallback: String): String {
        val direct = item.optString("artist")
        if (direct.isNotBlank()) return direct
        val primary = item.optString("primaryArtists")
        if (primary.isNotBlank()) return primary
        val subtitle = item.optString("subtitle")
        if (subtitle.isNotBlank()) return subtitle
        val artistsObj = item.optJSONObject("artists")?.optJSONArray("primary")
        if (artistsObj != null && artistsObj.length() > 0) {
            val names = mutableListOf<String>()
            for (i in 0 until artistsObj.length()) {
                artistsObj.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let { names.add(it) }
            }
            if (names.isNotEmpty()) return names.joinToString(", ")
        }
        val artistsArr = item.optJSONArray("artists")
        if (artistsArr != null && artistsArr.length() > 0) {
            val names = mutableListOf<String>()
            for (i in 0 until artistsArr.length()) {
                val el = artistsArr.opt(i)
                when (el) {
                    is String -> if (el.isNotBlank()) names.add(el)
                    is JSONObject -> el.optString("name").takeIf { it.isNotBlank() }?.let { names.add(it) }
                }
            }
            if (names.isNotEmpty()) return names.joinToString(", ")
        }
        return fallback
    }

    private fun extractAlbum(item: JSONObject, fallback: String): String {
        val str = item.optString("album")
        if (str.isNotBlank() && item.opt("album") is String) return str
        item.optJSONObject("album")?.optString("name")?.takeIf { it.isNotBlank() }?.let { return it }
        return fallback
    }

    private fun extractDurationMs(item: JSONObject): Long {
        val durMs = item.optLong("durationMs", -1L)
        if (durMs > 0L) return durMs
        val raw = item.opt("duration")
        if (raw is Number) {
            val v = raw.toDouble()
            return if (v > 10_000.0) v.toLong() else (v * 1000.0).toLong()
        }
        val str = item.optString("duration").trim()
        if (str.contains(':')) {
            val parts = str.split(':').mapNotNull { it.toLongOrNull() }
            return when (parts.size) {
                2 -> (parts[0] * 60L + parts[1]) * 1000L
                3 -> (parts[0] * 3600L + parts[1] * 60L + parts[2]) * 1000L
                else -> 0L
            }
        }
        val num = str.toLongOrNull() ?: return 0L
        return if (num > 10_000L) num else num * 1000L
    }

    private fun extractImageUrl(item: JSONObject): String? {
        listOf("artworkUrl", "artwork", "thumbnail", "poster", "image").forEach { key ->
            val v = item.opt(key)
            if (v is String && HttpHelper.isSafeHttpUrl(v)) return v
            if (v is JSONArray && v.length() > 0) {
                val last = v.optJSONObject(v.length() - 1)
                val url = last?.optString("url")?.ifBlank { last.optString("link") }.orEmpty()
                if (HttpHelper.isSafeHttpUrl(url)) return url
            }
        }
        return null
    }
}
