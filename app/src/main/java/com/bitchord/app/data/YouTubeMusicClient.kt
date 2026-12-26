package com.bitchord.app.data

import com.bitchord.app.model.LyricLine
import com.bitchord.app.model.LyricsProviderId
import com.bitchord.app.model.LyricsResult
import com.bitchord.app.model.LyricsSyncType
import com.bitchord.app.model.ResolvedStream
import com.bitchord.app.model.SearchSuggestions
import com.bitchord.app.model.Track
import com.bitchord.app.model.YouTubeAccount
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.ExtractedStream
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.StreamResolveException
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.models.YouTubeClient
import io.ktor.client.HttpClient
import io.ktor.client.statement.bodyAsText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONObject
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Production YouTube Music playback & catalog client rebuilt on **InnerTubeX v0.14.0 + QuackJS**,
 * matching BitChord v1.11.1 architecture:
 *
 * - Single shared [SharedNetwork.okHttpClient] / [SharedNetwork.ktorHttpClient] for extraction,
 *   SABR/UMP streaming, and ExoPlayer playback.
 * - Supports both direct audio streams AND SABR/UMP seekable segmented audio streams.
 * - Preloads/compiles YouTube player JS cipher code off the main thread via QuackJS.
 * - Validates stream expiration (`expiresAt` & `expire=`) before caching or handing to ExoPlayer.
 * - Prefers authenticated Google session first when signed in (no Premium required); zero-setup
 *   anonymous playback works immediately out of the box.
 * - Hedged racing (~2.5s timeout) across multiple YouTube strategies before ever giving up to
 *   secondary JioSaavn fallback.
 * - Never hardcodes `TV_EMBED`; logs exact redacted client names & playability reasons.
 */
object YouTubeMusicClient {
    private const val TAG = "BitChordYT"
    const val LOGIN_URL =
        "https://accounts.google.com/ServiceLogin?service=youtube&continue=https%3A%2F%2Fmusic.youtube.com%2F"
    const val MUSIC_ORIGIN = "https://music.youtube.com"
    private const val SONGS_SEARCH_PARAMS = "EgWKAQIIAWoKEAMQBBAJEAoQBQ%3D%3D"
    private const val EXPIRY_SAFETY_MARGIN_SEC = 120L
    private const val DEFAULT_CACHE_TTL_SEC = 20 * 60L
    private const val SEARCH_403_COOLDOWN_MS = 5 * 60_000L
    internal const val DEFAULT_HEDGE_DELAY_MS = 2_500L
    internal const val DEFAULT_RESOLVE_TIMEOUT_MS = 6_000L
    private const val DESKTOP_WEB_USER_AGENT =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    private val SAPISID_NAMES = listOf("SAPISID", "__Secure-3PAPISID", "__Secure-1PAPISID")
    private val EXPIRE_PARAM_REGEX = Regex("""(?:[?&])expire=(\d+)""")
    private val CLIENT_PARAM_REGEX = Regex("""(?:[?&])c=([^&]+)""")

    private val prewarmScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prewarmStarted = AtomicBoolean(false)

    private val streamCache = ConcurrentHashMap<String, CachedStream>()
    private val searchApiCooldownUntilMs = ConcurrentHashMap<String, Long>()

    @Volatile internal var hedgeDelayMs: Long = DEFAULT_HEDGE_DELAY_MS
    @Volatile internal var resolveTimeoutMs: Long = DEFAULT_RESOLVE_TIMEOUT_MS

    private data class CachedStream(
        val stream: ResolvedStream,
        val expiresAtEpochSec: Long,
    )

    internal enum class ResolveLane(val label: String) {
        PRIMARY_AUTOPICK("INNERTUBEX_PRIMARY"),
        SECONDARY_DIRECT("INNERTUBEX_DIRECT_BACKUP"),
        GUEST_FALLBACK("INNERTUBEX_GUEST"),
        PROBE_FALLBACK("INNERTUBEX_PROBE_FALLBACK"),
        IPV4_RETRY("INNERTUBEX_IPV4"),
    }

    // PO-token-free PROBE_ONLY clients in InnerTubeX PlaybackClientCatalog (never hardcodes TV_EMBED).
    private val probeOnlyClientIds = listOf(
        "ANDROID_VR_1_43_32",
        "ANDROID_VR_NO_AUTH",
        "TVHTML5_DOWNGRADED",
        "IOS_MUSIC",
        "WEB_EMBEDDED_PLAYER",
    )

    data class YouTubeResolveTrace(
        val stream: ResolvedStream?,
        val triedStrategies: List<String>,
        val errors: List<String>,
    )

    /** Encapsulates an InnerTubeX pipeline bound to a specific Ktor client (dual-stack vs IPv4). */
    private class ExtractorStack(httpClient: HttpClient) {
        val innerTube = InnerTube(
            httpClient = httpClient,
            logger = SharedNetwork.innerTubeLogger,
        )
        val configStore = RemotePlayerConfigStore(
            httpClient = httpClient,
            repository = PlayerConfigRepository.disabled(),
            logger = SharedNetwork.innerTubeLogger,
        )
        val cipherService = YouTubeCipherService(
            httpClient = httpClient,
            remotePlayerConfigStore = configStore,
            logger = SharedNetwork.innerTubeLogger,
        )
        val configParser = YtConfigParserImpl(
            httpClient = httpClient,
            innerTube = innerTube,
            remotePlayerConfigStore = configStore,
            logger = SharedNetwork.innerTubeLogger,
            cipherService = cipherService,
        )
        val extractor = InnerTubeExtractor(
            configParser = configParser,
            cipherService = cipherService,
            innerTube = innerTube,
            tokenProvider = PoTokenHookManager.asTokenProvider(),
            logger = SharedNetwork.innerTubeLogger,
        )
    }

    private val defaultStack: ExtractorStack by lazy { ExtractorStack(SharedNetwork.ktorHttpClient) }
    private val ipv4Stack: ExtractorStack by lazy { ExtractorStack(SharedNetwork.ipv4KtorHttpClient) }

    // Test hooks (defaults use real InnerTubeX pipeline)
    @Volatile internal var laneResolverFn: (
        suspend (
            lane: ResolveLane,
            videoId: String,
            account: YouTubeAccount?,
            excludeClients: Set<String>,
        ) -> Result<ResolvedStream>
    ) = { lane, videoId, account, excludeClients ->
        executeInnerTubeXLane(lane, videoId, account, excludeClients)
    }

    /** Checks whether YouTube's official embed player marks [videoId] playable with zero sign-in. */
    @Volatile internal var embedPlayableCheckFn: (videoId: String) -> Boolean = { videoId ->
        checkEmbedPlayable(videoId)
    }

    @Volatile internal var allowEmbedFallback: Boolean = true

    @Volatile internal var browseApiFn: (
        account: YouTubeAccount?,
        browseId: String,
    ) -> JSONObject = { account, browseId ->
        runBlocking(Dispatchers.IO) {
            val stack = currentStack()
            applySession(stack.innerTube, account)
            val response = stack.innerTube.browse(
                client = YouTubeClient.WEB_REMIX,
                browseId = browseId,
                params = null,
                continuation = null,
                setLogin = account != null && hasAuthCookie(account.cookie),
            )
            parseInnerTubeJson(response.status.value, response.bodyAsText(), "browse")
        }
    }

    @Volatile internal var searchApiFn: (
        account: YouTubeAccount?,
        query: String,
        params: String?,
    ) -> JSONObject = { account, query, params ->
        runBlocking(Dispatchers.IO) {
            val stack = currentStack()
            applySession(stack.innerTube, account)
            val response = stack.innerTube.search(
                client = YouTubeClient.WEB_REMIX,
                query = query,
                params = params,
                continuation = null,
                setLogin = account != null && hasAuthCookie(account.cookie),
            )
            parseInnerTubeJson(response.status.value, response.bodyAsText(), "search")
        }
    }

    @Volatile internal var searchSuggestionsApiFn: (
        account: YouTubeAccount?,
        query: String,
    ) -> JSONObject = { account, query ->
        fetchRawSearchSuggestions(account, query)
    }

    @Volatile internal var suggestQueriesFallbackFn: (query: String) -> List<String> = { query ->
        fetchSuggestQueriesFallback(query)
    }

    @Volatile internal var lyricsNextApiFn: (
        account: YouTubeAccount?,
        videoId: String,
    ) -> JSONObject = { account, videoId ->
        postWebRemixJson(
            endpoint = "next",
            payload = JSONObject().put("videoId", videoId),
            account = account,
        )
    }

    @Volatile internal var lyricsBrowseApiFn: (
        account: YouTubeAccount?,
        browseId: String,
    ) -> JSONObject = { account, browseId ->
        postWebRemixJson(
            endpoint = "browse",
            payload = JSONObject().put("browseId", browseId),
            account = account,
        )
    }

    @Volatile internal var webMusicSearchFn: (query: String, account: YouTubeAccount?) -> List<Track> =
        { query, account -> fetchWebMusicSearch(query, account) }

    @Volatile internal var webYouTubeSearchFn: (query: String) -> List<Track> =
        { query -> fetchWebYouTubeSearch(query) }

    @Volatile internal var webHomeBrowseFn: (account: YouTubeAccount?) -> List<Track> =
        { account -> fetchWebHomeFeed(account) }

    private fun parseInnerTubeJson(statusCode: Int, body: String, endpoint: String): JSONObject {
        val trimmed = body.trimStart()
        if (statusCode >= 400 || !trimmed.startsWith("{")) {
            throw IllegalStateException("HTTP $statusCode from YouTube $endpoint")
        }
        return JSONObject(trimmed)
    }

    private fun isSearchApiCoolingDown(): Boolean {
        val sig = SharedNetwork.currentNetworkSignature()
        val until = searchApiCooldownUntilMs[sig] ?: return false
        return System.currentTimeMillis() < until
    }

    private fun markSearchApiCooldown(reason: String) {
        val sig = SharedNetwork.currentNetworkSignature()
        searchApiCooldownUntilMs[sig] = System.currentTimeMillis() + SEARCH_403_COOLDOWN_MS
        SharedNetwork.logSafe(
            InnerTubeLogLevel.WARN,
            TAG,
            "YouTube /search API blocked ($reason); using music.youtube.com/search fallback for 5m",
        )
    }

    internal fun clearSearchCooldownForTest() {
        searchApiCooldownUntilMs.clear()
    }

    private fun currentStack(): ExtractorStack =
        if (SharedNetwork.shouldForceIpv4ForCurrentNetwork()) ipv4Stack else defaultStack

    /**
     * Preloads InnerTubeX extraction state and compiles YouTube player JS cipher code off the
     * main thread via QuackJS so tapping the first track starts playing immediately.
     */
    fun prewarmAsync(account: YouTubeAccount? = null) {
        if (!prewarmStarted.compareAndSet(false, true)) return
        prewarmScope.launch {
            runCatching {
                val stack = currentStack()
                applySession(stack.innerTube, account)
                stack.extractor.prewarm()
                SharedNetwork.logSafe(InnerTubeLogLevel.INFO, TAG, "InnerTubeX + QuackJS prewarm complete")
            }.onFailure { err ->
                SharedNetwork.logSafe(
                    InnerTubeLogLevel.WARN,
                    TAG,
                    "InnerTubeX prewarm skipped: ${SharedNetwork.redactForLog(err.message)}",
                )
            }
        }
    }

    fun hasAuthCookie(cookieHeader: String?): Boolean {
        if (cookieHeader.isNullOrBlank()) return false
        return sapisidFrom(cookieHeader) != null
    }

    fun normalizeDataSyncId(raw: String?): String? {
        val value = raw?.takeIf { it.isNotBlank() } ?: return null
        if (!value.contains("||")) return value
        return value.substringAfter("||").takeIf { it.isNotBlank() }
            ?: value.substringBefore("||").takeIf { it.isNotBlank() }
    }

    private fun sapisidFrom(cookieHeader: String): String? {
        val jar = cookieHeader.split(';')
            .mapNotNull { entry ->
                val name = entry.substringBefore('=').trim()
                val value = entry.substringAfter('=', "").trim()
                if (name.isEmpty() || value.isEmpty()) null else name to value
            }
            .toMap()
        return SAPISID_NAMES.firstNotNullOfOrNull { jar[it] }
    }

    private fun applySession(innerTube: InnerTube, account: YouTubeAccount?) {
        if (account != null && hasAuthCookie(account.cookie)) {
            innerTube.cookie = account.cookie
            innerTube.dataSyncId = normalizeDataSyncId(account.dataSyncId)
            innerTube.useLoginForBrowse = true
        } else {
            innerTube.cookie = null
            innerTube.dataSyncId = null
            innerTube.useLoginForBrowse = false
        }
    }

    fun clearStreamCache() {
        streamCache.clear()
    }

    fun onSessionChanged() {
        streamCache.clear()
        searchApiCooldownUntilMs.clear()
        applySession(defaultStack.innerTube, null)
        applySession(ipv4Stack.innerTube, null)
        prewarmStarted.set(false)
    }

    fun evictCachedStream(videoId: String) {
        val clean = videoId.trim()
        streamCache.remove(clean)
    }

    fun isStreamExpired(
        stream: ResolvedStream,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    ): Boolean {
        stream.expiresAtEpochSec?.let { exp ->
            if (nowEpochSec + EXPIRY_SAFETY_MARGIN_SEC >= exp) return true
        }
        return if (stream.url.isNotBlank()) isStreamUrlExpired(stream.url, nowEpochSec) else false
    }

    internal fun isStreamUrlExpired(
        url: String,
        nowEpochSec: Long = System.currentTimeMillis() / 1000L,
    ): Boolean {
        val expire = extractExpireEpochSec(url) ?: return false
        return nowEpochSec + EXPIRY_SAFETY_MARGIN_SEC >= expire
    }

    private fun extractExpireEpochSec(url: String): Long? {
        EXPIRE_PARAM_REGEX.find(url)?.groupValues?.getOrNull(1)?.toLongOrNull()?.let { return it }
        return try {
            val query = URI(url).rawQuery ?: return null
            query.split('&')
                .firstOrNull { it.startsWith("expire=") }
                ?.substringAfter("expire=")
                ?.toLongOrNull()
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Preserves winning client headers when ExoPlayer or AudioDownloader requests a googlevideo URL.
     */
    fun headersForStreamUrl(url: String, fallbackHeaders: Map<String, String> = emptyMap()): Map<String, String> {
        if (!HttpHelper.isYouTubeHost(url)) return fallbackHeaders
        if (fallbackHeaders.isNotEmpty() && fallbackHeaders.keys.any { it.equals("User-Agent", ignoreCase = true) }) {
            return fallbackHeaders
        }
        return buildMap {
            putAll(fallbackHeaders)
            putIfAbsentCompat("Accept", "*/*")
            putIfAbsentCompat("User-Agent", HttpHelper.DEFAULT_USER_AGENT)
        }
    }

    private fun MutableMap<String, String>.putIfAbsentCompat(key: String, value: String) {
        if (keys.none { it.equals(key, ignoreCase = true) }) put(key, value)
    }

    fun rangeChunkBytesFor(url: String): Long {
        if (!HttpHelper.isYouTubeHost(url)) return 0L
        val clientParam = CLIENT_PARAM_REGEX.find(url)?.groupValues?.getOrNull(1)?.uppercase(Locale.ROOT)
        return when (clientParam) {
            "ANDROID_VR", "TVHTML5_SIMPLY" -> 512L * 1024L
            else -> 1024L * 1024L
        }
    }

    fun formatLossyLabel(
        itag: Int,
        mimeType: String,
        bitrateKbps: Int?,
        isSabr: Boolean = false,
        clientName: String? = null,
    ): String {
        val codec = when {
            itag in listOf(139, 140, 141) || mimeType.contains("mp4", ignoreCase = true) -> "AAC"
            itag in listOf(249, 250, 251) || mimeType.contains("opus", ignoreCase = true) || mimeType.contains("webm", ignoreCase = true) -> "Opus"
            mimeType.contains("mpegurl", ignoreCase = true) -> "HLS"
            else -> "Audio"
        }
        val mode = if (isSabr) " SABR" else ""
        val rate = if (bitrateKbps != null && bitrateKbps > 0) " ${bitrateKbps}k" else ""
        val clientSuffix = clientName?.takeIf { it.isNotBlank() }?.let { " · $it" }.orEmpty()
        return "YouTube Music · $codec$rate$mode$clientSuffix"
    }

    // Catalog, Search, Suggestions, Likes & Account Info via InnerTubeX

    fun fetchAccountInfo(cookie: String): YouTubeAccount {
        return runBlocking(Dispatchers.IO) {
            val stack = currentStack()
            stack.innerTube.cookie = cookie
            stack.innerTube.useLoginForBrowse = true
            val response = stack.innerTube.accountMenu(YouTubeClient.WEB_REMIX)
            val json = parseInnerTubeJson(response.status.value, response.bodyAsText(), "accountMenu")
            val (name, handle) = YouTubeMusicParsers.extractAccountHeader(json)
            YouTubeAccount(
                cookie = cookie,
                displayName = name,
                handle = handle,
            )
        }
    }

    fun searchSongs(query: String, account: YouTubeAccount?, includeFullCatalog: Boolean = true): List<Track> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val results = linkedMapOf<String, Track>()
        val signedIn = account != null && hasAuthCookie(account.cookie)
        var searchApiBlocked = !signedIn && isSearchApiCoolingDown()

        if (!searchApiBlocked) {
            runCatching {
                val json = searchApiFn(account, trimmed, SONGS_SEARCH_PARAMS)
                YouTubeMusicParsers.parseMusicResponsiveItems(json, "YouTube Music").forEach {
                    if (!results.containsKey(it.id)) results[it.id] = it
                }
            }.onFailure { err ->
                val msg = SharedNetwork.redactForLog(err.message ?: err.javaClass.simpleName)
                if (msg.contains("403") || msg.contains("timeout", ignoreCase = true)) {
                    searchApiBlocked = true
                    if (!signedIn) markSearchApiCooldown(msg)
                } else {
                    SharedNetwork.logSafe(InnerTubeLogLevel.WARN, TAG, "YouTube songs search failed: $msg")
                }
            }
        }

        if (!searchApiBlocked && includeFullCatalog && results.size < 12) {
            runCatching {
                val json = searchApiFn(account, trimmed, null)
                YouTubeMusicParsers.parseMusicResponsiveItems(json, "YouTube Music").forEach {
                    if (!results.containsKey(it.id)) results[it.id] = it
                }
            }.onFailure { err ->
                val msg = SharedNetwork.redactForLog(err.message ?: err.javaClass.simpleName)
                if (msg.contains("403") || msg.contains("timeout", ignoreCase = true)) {
                    searchApiBlocked = true
                    if (!signedIn) markSearchApiCooldown(msg)
                } else {
                    SharedNetwork.logSafe(InnerTubeLogLevel.WARN, TAG, "YouTube catalog search failed: $msg")
                }
            }
        }

        // Fast resilient fallback when POST /youtubei/v1/search is 403/CAPTCHA-blocked (e.g. cloud IPs)
        if (results.isEmpty()) {
            runCatching {
                webMusicSearchFn(trimmed, account).forEach {
                    if (!results.containsKey(it.id)) results[it.id] = it
                }
            }.onFailure { err ->
                SharedNetwork.logSafe(
                    InnerTubeLogLevel.WARN,
                    TAG,
                    "music.youtube.com web search fallback failed: ${SharedNetwork.redactForLog(err.message)}",
                )
            }
        }

        if (results.isEmpty()) {
            runCatching {
                webYouTubeSearchFn(trimmed).forEach {
                    if (!results.containsKey(it.id)) results[it.id] = it
                }
            }.onFailure { err ->
                SharedNetwork.logSafe(
                    InnerTubeLogLevel.WARN,
                    TAG,
                    "youtube.com web search fallback failed: ${SharedNetwork.redactForLog(err.message)}",
                )
            }
        }

        return results.values.take(35)
    }

    fun fetchHomeFeed(account: YouTubeAccount?): List<Track> {
        val merged = linkedMapOf<String, Track>()
        runCatching {
            val json = browseApiFn(account, "FEmusic_home")
            YouTubeMusicParsers.parseMusicResponsiveItems(json, "YouTube Music").forEach {
                if (!merged.containsKey(it.id)) merged[it.id] = it
            }
            YouTubeMusicParsers.parseMusicTwoRowItems(json, "YouTube Music").forEach {
                if (!merged.containsKey(it.id)) merged[it.id] = it
            }
        }.onFailure { err ->
            SharedNetwork.logSafe(
                InnerTubeLogLevel.WARN,
                TAG,
                "YouTube browse failed: ${SharedNetwork.redactForLog(err.message)}",
            )
        }
        if (merged.isEmpty()) {
            runCatching {
                webHomeBrowseFn(account).forEach {
                    if (!merged.containsKey(it.id)) merged[it.id] = it
                }
            }
        }
        return merged.values.take(35)
    }

    private fun webHeaders(account: YouTubeAccount?, referer: String = "$MUSIC_ORIGIN/"): Map<String, String> =
        buildMap {
            put("User-Agent", DESKTOP_WEB_USER_AGENT)
            put("Accept", "text/html,application/xhtml+xml,application/xml;q=0.9,*/*;q=0.8")
            put("Accept-Language", "en-US,en;q=0.9")
            put("Referer", referer)
            if (account != null && hasAuthCookie(account.cookie)) {
                put("Cookie", account.cookie)
            }
        }

    private fun fetchWebMusicSearch(query: String, account: YouTubeAccount?): List<Track> {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val html = HttpHelper.get(
            url = "$MUSIC_ORIGIN/search?q=$encoded",
            headers = webHeaders(account),
            connectTimeoutMs = 6_000,
            readTimeoutMs = 8_000,
        )
        val merged = linkedMapOf<String, Track>()
        YouTubeMusicParsers.extractInitialDataJsonObjects(html).forEach { json ->
            YouTubeMusicParsers.parseMusicResponsiveItems(json, "YouTube Music").forEach {
                if (!merged.containsKey(it.id)) merged[it.id] = it
            }
            YouTubeMusicParsers.parseMusicTwoRowItems(json, "YouTube Music").forEach {
                if (!merged.containsKey(it.id)) merged[it.id] = it
            }
        }
        return merged.values.take(35)
    }

    private fun fetchWebHomeFeed(account: YouTubeAccount?): List<Track> {
        val html = HttpHelper.get(
            url = "$MUSIC_ORIGIN/",
            headers = webHeaders(account),
            connectTimeoutMs = 6_000,
            readTimeoutMs = 8_000,
        )
        val merged = linkedMapOf<String, Track>()
        YouTubeMusicParsers.extractInitialDataJsonObjects(html).forEach { json ->
            YouTubeMusicParsers.parseMusicResponsiveItems(json, "YouTube Music").forEach {
                if (!merged.containsKey(it.id)) merged[it.id] = it
            }
            YouTubeMusicParsers.parseMusicTwoRowItems(json, "YouTube Music").forEach {
                if (!merged.containsKey(it.id)) merged[it.id] = it
            }
        }
        return merged.values.take(35)
    }

    private fun fetchWebYouTubeSearch(query: String): List<Track> {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val html = HttpHelper.get(
            url = "https://www.youtube.com/results?search_query=$encoded",
            headers = webHeaders(null, referer = "https://www.youtube.com/"),
            connectTimeoutMs = 6_000,
            readTimeoutMs = 8_000,
        )
        val json = YouTubeMusicParsers.extractYtInitialData(html) ?: return emptyList()
        return YouTubeMusicParsers.parseWebVideoRenderers(json, "YouTube Music")
    }

    /**
     * Fetches live YouTube Music autocomplete query suggestions AND top matching song previews
     * using `music/get_search_suggestions`, with `suggestqueries-clients6.youtube.com` query fallback.
     */
    fun fetchSearchSuggestions(query: String, account: YouTubeAccount?): SearchSuggestions {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return SearchSuggestions()
        val parsed = runCatching {
            val json = searchSuggestionsApiFn(account, trimmed)
            YouTubeMusicParsers.parseSearchSuggestions(json, sourceLabel = "YouTube Music")
        }.getOrElse { err ->
            SharedNetwork.logSafe(
                InnerTubeLogLevel.WARN,
                TAG,
                "YouTube search suggestions failed: ${SharedNetwork.redactForLog(err.message)}",
            )
            SearchSuggestions()
        }
        if (parsed.queries.isNotEmpty() || parsed.tracks.isNotEmpty()) {
            return parsed
        }
        val fallbackQueries = runCatching { suggestQueriesFallbackFn(trimmed) }
            .getOrDefault(emptyList())
            .take(8)
        return SearchSuggestions(queries = fallbackQueries, tracks = emptyList())
    }

    private fun fetchRawSearchSuggestions(account: YouTubeAccount?, query: String): JSONObject {
        val body = JSONObject().apply {
            put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject()
                        .put("clientName", "WEB_REMIX")
                        .put("clientVersion", "1.20261213.16.00")
                        .put("hl", "en")
                        .put("gl", "US"),
                ),
            )
            put("input", query)
        }
        val headers = buildMap {
            put("Origin", MUSIC_ORIGIN)
            put("Referer", "$MUSIC_ORIGIN/")
            put("User-Agent", DESKTOP_WEB_USER_AGENT)
            put("Content-Type", "application/json")
            put("X-YouTube-Client-Name", "67")
            put("X-YouTube-Client-Version", "1.20261213.16.00")
            if (account != null && hasAuthCookie(account.cookie)) {
                put("Cookie", account.cookie)
            }
        }
        val raw = HttpHelper.postJson(
            url = "$MUSIC_ORIGIN/youtubei/v1/music/get_search_suggestions?prettyPrint=false",
            jsonBody = body.toString(),
            headers = headers,
            connectTimeoutMs = 4_000,
            readTimeoutMs = 5_000,
        )
        return JSONObject(raw)
    }

    private fun postWebRemixJson(
        endpoint: String,
        payload: JSONObject,
        account: YouTubeAccount?,
    ): JSONObject {
        val body = payload.put(
            "context",
            JSONObject().put(
                "client",
                JSONObject()
                    .put("clientName", "WEB_REMIX")
                    .put("clientVersion", "1.20261213.16.00")
                    .put("hl", "en")
                    .put("gl", "US"),
            ),
        )
        val headers = buildMap {
            put("Origin", MUSIC_ORIGIN)
            put("Referer", "$MUSIC_ORIGIN/")
            put("User-Agent", DESKTOP_WEB_USER_AGENT)
            put("Content-Type", "application/json")
            put("X-YouTube-Client-Name", "67")
            put("X-YouTube-Client-Version", "1.20261213.16.00")
            if (account != null && hasAuthCookie(account.cookie)) {
                put("Cookie", account.cookie)
            }
        }
        val raw = HttpHelper.postJson(
            url = "$MUSIC_ORIGIN/youtubei/v1/$endpoint?prettyPrint=false",
            jsonBody = body.toString(),
            headers = headers,
            connectTimeoutMs = 4_500,
            readTimeoutMs = 6_000,
        )
        return JSONObject(raw)
    }

    /**
     * Fetches official lyrics for [videoId] using YouTube Music's InnerTube `next` -> `browse`
     * flow over the shared OkHttpClient. Returns timed `LINE_SYNCED` lyrics when available or
     * plain-text lyrics with source attribution footer preserved.
     */
    internal fun fetchYouTubeLyrics(
        trackId: String,
        videoId: String,
        account: YouTubeAccount? = null,
    ): LyricsResult? {
        if (videoId.length != 11) return null
        val nextJson = try {
            lyricsNextApiFn(account, videoId)
        } catch (e: Exception) {
            if (e.message?.contains("429") == true) throw LyricsRateLimitedException()
            return null
        }
        val browseId = extractLyricsBrowseId(nextJson) ?: return null
        val browseJson = try {
            lyricsBrowseApiFn(account, browseId)
        } catch (e: Exception) {
            if (e.message?.contains("429") == true) throw LyricsRateLimitedException()
            return null
        }
        return parseYouTubeLyricsBrowse(
            browseJson = browseJson,
            trackId = trackId,
            sourceUrl = "$MUSIC_ORIGIN/watch?v=$videoId",
        )
    }

    internal fun extractLyricsBrowseId(nextJson: JSONObject): String? {
        val tabs = nextJson
            .optJSONObject("contents")
            ?.optJSONObject("singleColumnMusicWatchNextResultsRenderer")
            ?.optJSONObject("tabbedRenderer")
            ?.optJSONObject("watchNextTabbedResultsRenderer")
            ?.optJSONArray("tabs") ?: return null
        for (i in 0 until tabs.length()) {
            val tr = tabs.optJSONObject(i)?.optJSONObject("tabRenderer") ?: continue
            val browseId = tr
                .optJSONObject("endpoint")
                ?.optJSONObject("browseEndpoint")
                ?.optString("browseId")
                .orEmpty()
                .trim()
            val title = tr.optString("title").trim()
            if (browseId.isNotEmpty() && (browseId.startsWith("MPLYt") || title.equals("Lyrics", ignoreCase = true))) {
                return browseId
            }
        }
        return null
    }

    internal fun parseYouTubeLyricsBrowse(
        browseJson: JSONObject,
        trackId: String,
        sourceUrl: String? = null,
    ): LyricsResult? {
        // 1. Timed lyrics model (when returned by YouTube Music) -> LINE_SYNCED
        val timedModel = browseJson.findNestedObjectByKey("timedLyricsModel")
        val timedData = timedModel?.optJSONObject("lyricsData")
        val timedArr = timedData?.optJSONArray("timedLyricsData")
        if (timedArr != null && timedArr.length() > 0) {
            val lines = buildList {
                for (i in 0 until timedArr.length()) {
                    val item = timedArr.optJSONObject(i) ?: continue
                    val text = item.optString("lyricLine").trim()
                    if (text.isEmpty()) continue
                    val cue = item.optJSONObject("cueRange")
                    val startMs = cue?.optString("startTimeMilliseconds")?.toLongOrNull()
                        ?: cue?.optLong("startTimeMilliseconds", 0L) ?: 0L
                    val endMs = cue?.optString("endTimeMilliseconds")?.toLongOrNull()
                        ?: cue?.optLong("endTimeMilliseconds", startMs + 3000L) ?: (startMs + 3000L)
                    add(
                        LyricLine(
                            text = text,
                            startMs = startMs.coerceAtLeast(0L),
                            endMs = endMs.coerceAtLeast(startMs),
                            isRtl = LyricsParser.detectRtl(text),
                        ),
                    )
                }
            }
            if (lines.isNotEmpty()) {
                val credit = timedData.optString("sourceMessage")
                    .removePrefix("Source:")
                    .trim()
                    .takeIf { it.isNotBlank() }
                return LyricsResult(
                    trackId = trackId,
                    syncType = LyricsSyncType.LINE_SYNCED,
                    lines = lines,
                    providerId = LyricsProviderId.YOUTUBE_MUSIC,
                    providerLabel = LyricsProviderId.YOUTUBE_MUSIC.displayName,
                    sourceUrl = sourceUrl,
                    submitter = credit,
                    isRtl = lines.any { it.isRtl },
                )
            }
        }

        // 2. Standard musicDescriptionShelfRenderer -> PLAIN text with source footer
        val shelf = browseJson
            .optJSONObject("contents")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
            ?.let { arr ->
                (0 until arr.length())
                    .asSequence()
                    .mapNotNull { arr.optJSONObject(it)?.optJSONObject("musicDescriptionShelfRenderer") }
                    .firstOrNull()
            } ?: browseJson.findNestedObjectByKey("musicDescriptionShelfRenderer") ?: return null

        val descText = shelf.optJSONObject("description")?.joinRunsText().orEmpty().trim()
        if (descText.isEmpty()) return null
        val footerCredit = shelf.optJSONObject("footer")?.joinRunsText()
            ?.removePrefix("Source:")
            ?.trim()
            ?.takeIf { it.isNotBlank() }
        return LyricsParser.parsePlainText(
            plain = descText,
            trackId = trackId,
            providerId = LyricsProviderId.YOUTUBE_MUSIC,
            providerLabel = LyricsProviderId.YOUTUBE_MUSIC.displayName,
            sourceUrl = sourceUrl,
        )?.copy(submitter = footerCredit)
    }

    private fun JSONObject.joinRunsText(): String {
        val runs = optJSONArray("runs")
        if (runs != null) {
            return buildString {
                for (i in 0 until runs.length()) {
                    append(runs.optJSONObject(i)?.optString("text").orEmpty())
                }
            }
        }
        return optString("simpleText")
    }

    private fun JSONObject.findNestedObjectByKey(targetKey: String): JSONObject? {
        if (has(targetKey)) optJSONObject(targetKey)?.let { return it }
        val keys = keys()
        while (keys.hasNext()) {
            val k = keys.next()
            when (val child = opt(k)) {
                is JSONObject -> child.findNestedObjectByKey(targetKey)?.let { return it }
                is org.json.JSONArray -> {
                    for (i in 0 until child.length()) {
                        (child.opt(i) as? JSONObject)?.findNestedObjectByKey(targetKey)?.let { return it }
                    }
                }
            }
        }
        return null
    }

    private fun fetchSuggestQueriesFallback(query: String): List<String> {
        val encoded = java.net.URLEncoder.encode(query, "UTF-8")
        val raw = HttpHelper.get(
            url = "https://suggestqueries-clients6.youtube.com/complete/search?client=firefox&ds=yt&q=$encoded",
            headers = mapOf("User-Agent" to DESKTOP_WEB_USER_AGENT),
            connectTimeoutMs = 3_500,
            readTimeoutMs = 4_500,
        )
        val arr = org.json.JSONArray(raw)
        val suggestions = arr.optJSONArray(1) ?: return emptyList()
        return buildList {
            for (i in 0 until suggestions.length()) {
                val s = suggestions.optString(i).trim()
                if (s.isNotEmpty()) add(s)
            }
        }
    }

    fun fetchLikedSongs(account: YouTubeAccount): List<Track> {
        val json = browseApiFn(account, "VLLM")
        return YouTubeMusicParsers.parseMusicResponsiveItems(json, "YT Music Likes")
    }

    // Stream resolution with hedged racing, expiration check, IPv4 DNS fallback & redacted diagnostics

    fun resolveStream(
        videoId: String,
        account: YouTubeAccount?,
        forceFresh: Boolean = false,
        allowEmbed: Boolean = true,
    ): ResolvedStream {
        val trace = resolveStreamWithTrace(videoId, account, forceFresh = forceFresh, allowEmbed = allowEmbed)
        if (trace.stream != null) return trace.stream
        throw IllegalStateException(formatFailureMessage(trace.errors))
    }

    fun resolveStreamWithTrace(
        videoId: String,
        account: YouTubeAccount?,
        forceFresh: Boolean = false,
        allowEmbed: Boolean = true,
    ): YouTubeResolveTrace {
        val cleanId = videoId.trim()
        if (cleanId.isEmpty()) {
            return YouTubeResolveTrace(null, emptyList(), listOf("Empty YouTube video ID"))
        }

        val nowSec = System.currentTimeMillis() / 1000L
        if (!forceFresh) {
            val cached = streamCache[cleanId]
            if (cached != null && nowSec < cached.expiresAtEpochSec && !isStreamExpired(cached.stream, nowSec)) {
                return YouTubeResolveTrace(
                    stream = cached.stream,
                    triedStrategies = listOf("CACHE"),
                    errors = emptyList(),
                )
            } else if (cached != null) {
                streamCache.remove(cleanId)
            }
        } else {
            streamCache.remove(cleanId)
        }

        return runBlocking(Dispatchers.IO) {
            val bounded = withTimeoutOrNull(resolveTimeoutMs) {
                resolveWithHedgedRacing(cleanId, account, allowEmbed = allowEmbed)
            }
            bounded ?: YouTubeResolveTrace(
                stream = null,
                triedStrategies = listOf("INNERTUBEX_TIMEOUT"),
                errors = listOf("YouTube native stream resolution timed out after ${resolveTimeoutMs / 1000L}s"),
            )
        }
    }

    /**
     * BitChord-style hedged racing across multiple YouTube Music strategies:
     * - Starts `PRIMARY_AUTOPICK` immediately.
     * - If it fails OR stalls past [hedgeDelayMs] (~2.5s), launches backup YouTube lanes
     *   (`SECONDARY_DIRECT`, and `GUEST_FALLBACK` when signed in) BEFORE leaving YouTube.
     * - If any lane sees HTTP 403/refusal on dual-stack, marks current network IPv4-only and
     *   tries `IPV4_RETRY` before giving up to secondary JioSaavn fallback.
     */
    private suspend fun resolveWithHedgedRacing(
        videoId: String,
        account: YouTubeAccount?,
        allowEmbed: Boolean,
    ): YouTubeResolveTrace = withContext(Dispatchers.IO) {
        val tried = mutableListOf<String>()
        val errors = mutableListOf<String>()
        val excludedClients = mutableSetOf<String>()
        val signedIn = account != null && hasAuthCookie(account.cookie)

        val backupLanes = buildList {
            add(ResolveLane.SECONDARY_DIRECT)
            if (signedIn) add(ResolveLane.GUEST_FALLBACK)
        }

        val primaryResult = CompletableDeferred<Result<ResolvedStream>>()
        tried.add(ResolveLane.PRIMARY_AUTOPICK.label)
        val primaryJob = launch {
            val res = runCatching {
                laneResolverFn(ResolveLane.PRIMARY_AUTOPICK, videoId, account, excludedClients.toSet())
            }.getOrElse { Result.failure(it) }
            primaryResult.complete(res)
        }

        val timerHit = CompletableDeferred<Unit>()
        val timerJob = launch {
            delay(hedgeDelayMs)
            timerHit.complete(Unit)
        }

        val winnerOrNull: ResolvedStream? = select {
            primaryResult.onAwait { res ->
                timerJob.cancel()
                val stream = res.getOrNull()
                if (stream != null && !isStreamExpired(stream)) {
                    stream
                } else {
                    res.exceptionOrNull()?.let { recordFailure(ResolveLane.PRIMARY_AUTOPICK, it, errors, excludedClients) }
                        ?: errors.add("${ResolveLane.PRIMARY_AUTOPICK.label}: returned expired stream")
                    null
                }
            }
            timerHit.onAwait {
                null
            }
        }

        if (winnerOrNull != null) {
            cacheStream(videoId, winnerOrNull)
            return@withContext YouTubeResolveTrace(winnerOrNull, tried, errors)
        }

        // Hedge: primary either failed fast or stalled past hedgeDelayMs.
        // Race backup YouTube lanes alongside the still-running primary (if active).
        val activeJobs = mutableListOf(primaryJob)
        val resultsChannel = kotlinx.coroutines.channels.Channel<Pair<ResolveLane, Result<ResolvedStream>>>(
            capacity = backupLanes.size + 1,
        )

        var saw403 = errors.any { it.contains("403") }
        try {
            var pendingCount = 0
            if (!primaryResult.isCompleted) {
                pendingCount++
                val forwardJob = launch {
                    val res = primaryResult.await()
                    resultsChannel.trySend(ResolveLane.PRIMARY_AUTOPICK to res)
                }
                activeJobs.add(forwardJob)
            }

            for (lane in backupLanes) {
                tried.add(lane.label)
                pendingCount++
                val job = launch {
                    val res = runCatching {
                        laneResolverFn(lane, videoId, if (lane == ResolveLane.GUEST_FALLBACK) null else account, excludedClients.toSet())
                    }.getOrElse { Result.failure(it) }
                    resultsChannel.trySend(lane to res)
                }
                activeJobs.add(job)
            }

            repeat(pendingCount) {
                val (lane, res) = resultsChannel.receive()
                val candidate = res.getOrNull()
                if (candidate != null && !isStreamExpired(candidate)) {
                    cacheStream(videoId, candidate)
                    return@withContext YouTubeResolveTrace(candidate, tried, errors)
                }
                val exc = res.exceptionOrNull()
                if (exc != null) {
                    if (exc.message?.contains("403") == true) saw403 = true
                    recordFailure(lane, exc, errors, excludedClients)
                } else if (candidate != null) {
                    errors.add("${lane.label}: returned expired stream")
                }
            }
        } finally {
            activeJobs.forEach { it.cancel() }
            resultsChannel.close()
        }

        // Before leaving YouTube, explicitly try InnerTubeX's PO-token-free PROBE_ONLY clients.
        val alreadyBotBlockedAll = errors.isNotEmpty() &&
            errors.any { it.contains("not a bot", ignoreCase = true) }
        if (!alreadyBotBlockedAll) {
            tried.add(ResolveLane.PROBE_FALLBACK.label)
            val probeRes = runCatching {
                laneResolverFn(ResolveLane.PROBE_FALLBACK, videoId, account, excludedClients.toSet())
            }.getOrElse { Result.failure(it) }
            val probeStream = probeRes.getOrNull()
            if (probeStream != null && !isStreamExpired(probeStream)) {
                cacheStream(videoId, probeStream)
                return@withContext YouTubeResolveTrace(probeStream, tried, errors)
            }
            probeRes.exceptionOrNull()?.let { exc ->
                if (isNetworkOr403Refusal(exc.message)) saw403 = true
                recordFailure(ResolveLane.PROBE_FALLBACK, exc, errors, excludedClients)
            }
        }

        val sawRefusalInErrors = saw403 || errors.any { isNetworkOr403Refusal(it) }
        // Final YouTube-only attempt: force IPv4 DNS only when we actually hit HTTP 403 / network refusal.
        if (sawRefusalInErrors) {
            SharedNetwork.markCurrentNetworkIpv4Only("innertubex_http_403")
            tried.add(ResolveLane.IPV4_RETRY.label)
            val v4Res = runCatching {
                laneResolverFn(ResolveLane.IPV4_RETRY, videoId, account, excludedClients.toSet())
            }.getOrElse { Result.failure(it) }
            val v4Stream = v4Res.getOrNull()
            if (v4Stream != null && !isStreamExpired(v4Stream)) {
                cacheStream(videoId, v4Stream)
                return@withContext YouTubeResolveTrace(v4Stream, tried, errors)
            }
            v4Res.exceptionOrNull()?.let { recordFailure(ResolveLane.IPV4_RETRY, it, errors, excludedClients) }
        }

        val prioritizedErrors = prioritizeDiagnostics(errors)
        val botBlocked = prioritizedErrors.any {
            it.contains("not a bot", ignoreCase = true) || it.contains("LOGIN_REQUIRED", ignoreCase = true)
        }
        // When raw /youtubei/v1/player is bot-blocked on this network (e.g. cloud emulator IP),
        // seamlessly play the real YouTube track via YouTube's official zero-login embed player
        // BEFORE ever falling back to JioSaavn.
        if (allowEmbed && allowEmbedFallback && botBlocked && runCatching { embedPlayableCheckFn(videoId) }.getOrDefault(false)) {
            val embedStream = ResolvedStream(
                url = "youtube-embed://$videoId",
                resolvedLabel = "YouTube Music",
                winningClient = "YOUTUBE_EMBED",
                isYouTubeEmbed = true,
            )
            tried.add("YOUTUBE_EMBED")
            SharedNetwork.logSafe(
                InnerTubeLogLevel.INFO,
                TAG,
                "Using zero-login YouTube embed player for id=$videoId after bot-check on direct API",
            )
            return@withContext YouTubeResolveTrace(embedStream, tried, prioritizedErrors)
        }

        val finalTrace = YouTubeResolveTrace(null, tried, prioritizedErrors)
        val summary = prioritizedErrors.take(6).joinToString(" | ")
        SharedNetwork.logSafe(
            InnerTubeLogLevel.WARN,
            TAG,
            "YouTube lanes unavailable for id=$videoId (falling back if enabled): $summary",
        )
        finalTrace
    }

    fun checkEmbedPlayable(videoId: String): Boolean {
        return runCatching {
            val html = HttpHelper.get(
                url = "https://www.youtube.com/embed/$videoId?enablejsapi=1&playsinline=1",
                headers = mapOf("Referer" to "$MUSIC_ORIGIN/"),
                connectTimeoutMs = 6_000,
                readTimeoutMs = 8_000,
            )
            val m = Regex(""""embedded_player_response":"((?:\\.|[^"\\])*)"""").find(html)
            if (m != null) {
                val unescaped = m.groupValues[1]
                    .replace("\\\"", "\"")
                    .replace("\\\\", "\\")
                val obj = JSONObject(unescaped)
                val status = obj.optJSONObject("previewPlayabilityStatus")
                if (status != null) {
                    return@runCatching status.optString("status") == "OK" &&
                        status.optBoolean("playableInEmbed", false)
                }
            }
            html.contains("\"playableInEmbed\":true")
        }.getOrDefault(false)
    }

    /** Test hook for alternate YouTube video discovery when a track returns Error 150/101/153. */
    @Volatile internal var alternateSearchFn: (
        title: String,
        artist: String,
        excludeIds: Set<String>,
        account: YouTubeAccount?,
    ) -> List<String> = { title, artist, excludeIds, account ->
        searchAlternateYouTubeIds(title, artist, excludeIds, account)
    }

    /**
     * Finds alternate YouTube uploads (Topic/Audio/Lyrics) for the same song when the primary
     * video ID blocks embedding (Error 150/101/153) or returns an error. Excludes [excludeIds]
     * and strictly filters out karaoke/cover/remix/live versions unless present in [title].
     */
    fun findAlternateVideoIds(
        title: String,
        artist: String,
        excludeIds: Set<String>,
        account: YouTubeAccount? = null,
        maxResults: Int = 3,
    ): List<String> {
        return runCatching {
            alternateSearchFn(title, artist, excludeIds, account)
                .filter { it.isNotBlank() && it !in excludeIds }
                .distinct()
                .take(maxResults)
        }.getOrDefault(emptyList())
    }

    private fun searchAlternateYouTubeIds(
        title: String,
        artist: String,
        excludeIds: Set<String>,
        account: YouTubeAccount?,
    ): List<String> {
        val cleanTitle = LyricsParser.normalizeTrackTitle(title)
        val cleanArtist = LyricsParser.normalizeArtistName(artist)
        if (cleanTitle.isBlank()) return emptyList()
        val primaryArtist = cleanArtist.split(',', '&', ';', '/').firstOrNull()?.trim().orEmpty()
        val artistLower = primaryArtist.lowercase(Locale.ROOT)

        val bannedWords = listOf("karaoke", "cover", "instrumental", "remix", "slowed", "reverb", "nightcore", "sped up", "parody", "tutorial", "piano", "guitar")
            .filter { !title.lowercase(Locale.ROOT).contains(it) }

        val candidates = linkedMapOf<String, Int>() // videoId -> priority score (higher is better)

        fun scoreAndAdd(videoId: String, candTitle: String, candAuthor: String) {
            if (videoId.length != 11 || videoId in excludeIds || candidates.containsKey(videoId)) return
            val combined = "$candTitle $candAuthor".lowercase(Locale.ROOT)
            if (bannedWords.any { combined.contains(it) }) return
            val titleTokens = cleanTitle.lowercase(Locale.ROOT).split(Regex("\\s+")).filter { it.length >= 2 }
            if (titleTokens.isNotEmpty() && titleTokens.any { !combined.contains(it) }) return
            if (artistLower.length >= 2 && !combined.contains(artistLower)) return

            val score = when {
                combined.contains("official audio") || combined.contains("audio") -> 40
                candAuthor.lowercase(Locale.ROOT).contains("topic") -> 35
                combined.contains("lyric") -> 30
                !combined.contains("official music video") && !combined.contains("official video") -> 25
                else -> 10
            }
            candidates[videoId] = score
        }

        // 1. Try YouTube Music search (InnerTubeX first, fast web fallback if 403)
        runCatching {
            val query = listOf(cleanTitle, primaryArtist, "audio").filter { it.isNotBlank() }.joinToString(" ")
            val results = searchSongs(query, account, includeFullCatalog = false)
            for (t in results) {
                val vid = t.sourceId ?: t.uriString
                scoreAndAdd(vid, t.title, t.artist)
            }
        }

        // 2. Fast fallback: desktop YouTube web results for non-Vevo audio/lyrics uploads
        if (candidates.size < 3) {
            val webQuery = java.net.URLEncoder.encode(
                listOf(cleanTitle, primaryArtist, "lyrics").filter { it.isNotBlank() }.joinToString(" "),
                "UTF-8",
            )
            runCatching {
                val html = HttpHelper.get(
                    url = "https://www.youtube.com/results?search_query=$webQuery",
                    headers = webHeaders(null, referer = "https://www.youtube.com/"),
                    connectTimeoutMs = 5_000,
                    readTimeoutMs = 6_000,
                )
                YouTubeMusicParsers.extractYtInitialData(html)?.let { json ->
                    YouTubeMusicParsers.parseWebVideoRenderers(json, "YouTube Music").forEach { t ->
                        scoreAndAdd(t.sourceId ?: t.uriString, t.title, t.artist)
                    }
                }
                val regex = Regex(""""videoId":"([A-Za-z0-9_-]{11})".{0,280}?"title":\{"runs":\[\{"text":"((?:\\.|[^"\\])*)"""")
                regex.findAll(html).forEach { m ->
                    val vid = m.groupValues[1]
                    val rawTitle = m.groupValues[2]
                        .replace("\\u0026", "&")
                        .replace("\\\"", "\"")
                    scoreAndAdd(vid, rawTitle, "")
                }
                if (candidates.size < 3) {
                    // Bare videoId scan as last resort (verify via oEmbed title check)
                    val ids = Regex(""""videoId":"([A-Za-z0-9_-]{11})"""").findAll(html)
                        .map { it.groupValues[1] }
                        .distinct()
                        .filter { it !in excludeIds && !candidates.containsKey(it) }
                        .take(6)
                        .toList()
                    for (vid in ids) {
                        runCatching {
                            val oembed = HttpHelper.get(
                                url = "https://www.youtube.com/oembed?url=https://www.youtube.com/watch?v=$vid&format=json",
                                connectTimeoutMs = 3_000,
                                readTimeoutMs = 4_000,
                            )
                            val obj = JSONObject(oembed)
                            scoreAndAdd(vid, obj.optString("title"), obj.optString("author_name"))
                        }
                        if (candidates.size >= 3) break
                    }
                }
            }
        }

        // Prefer non-official-music-video audio/lyrics uploads first when recovering from Error 150
        return candidates.entries
            .sortedByDescending { it.value }
            .map { it.key }
    }

    private fun isNetworkOr403Refusal(text: String?): Boolean {
        if (text.isNullOrBlank()) return false
        return text.contains("403") ||
            text.contains("refused", ignoreCase = true) ||
            text.contains("timeout", ignoreCase = true) ||
            text.contains("Socket", ignoreCase = true) ||
            text.contains("SSL", ignoreCase = true) ||
            text.contains("UnknownHost", ignoreCase = true)
    }

    /** Deduplicates repeated diagnostics and ranks real playability/HTTP failures ahead of selection skips. */
    private fun prioritizeDiagnostics(rawErrors: List<String>): List<String> {
        val unique = rawErrors
            .map { SharedNetwork.redactForLog(it).trim() }
            .filter { it.isNotEmpty() }
            .distinct()
        return unique.sortedBy { entry ->
            when {
                entry.contains("playability:", ignoreCase = true) -> 0
                entry.contains("HTTP ", ignoreCase = true) || entry.contains("403") -> 1
                entry.contains("selection:", ignoreCase = true) -> 3
                else -> 2
            }
        }
    }

    private fun recordFailure(
        lane: ResolveLane,
        err: Throwable,
        errors: MutableList<String>,
        excludedClients: MutableSet<String>,
    ) {
        if (err is StreamResolveException) {
            val diagList = err.diagnostics?.attempts.orEmpty()
            if (diagList.isNotEmpty()) {
                diagList.forEach { d ->
                    val safeOutcome = SharedNetwork.redactForLog(d.outcome)
                    errors.add("${d.clientName}(${d.profileId}): $safeOutcome")
                    if (safeOutcome.contains("403") || safeOutcome.contains("UNPLAYABLE", ignoreCase = true)) {
                        d.profileId?.let { excludedClients.add(it) }
                    }
                }
            } else {
                errors.add("${lane.label}[${err.reason}]: ${SharedNetwork.redactForLog(err.message.orEmpty())}")
            }
        } else {
            errors.add("${lane.label}: ${SharedNetwork.redactForLog(err.message ?: err.javaClass.simpleName)}")
        }
    }

    private suspend fun executeInnerTubeXLane(
        lane: ResolveLane,
        videoId: String,
        account: YouTubeAccount?,
        excludeClients: Set<String>,
    ): Result<ResolvedStream> {
        return runCatching {
            val useIpv4 = lane == ResolveLane.IPV4_RETRY || SharedNetwork.shouldForceIpv4ForCurrentNetwork()
            val stack = if (useIpv4) ipv4Stack else defaultStack
            applySession(stack.innerTube, if (lane == ResolveLane.GUEST_FALLBACK) null else account)

            if (lane == ResolveLane.PROBE_FALLBACK) {
                var lastErr: Throwable? = null
                for (clientId in probeOnlyClientIds) {
                    if (clientId in excludeClients) continue
                    val overrideHints = ContentHints(
                        playbackClientOverrideId = clientId,
                        sabrFirst = false,
                    ).withStreamCapabilities(
                        allowHls = true,
                        allowSabr = true,
                        allowBoundedRange = true,
                        allowProgressive = true,
                        allowWebmVideo = false,
                    )
                    val attempt = runCatching {
                        stack.extractor.extract(
                            videoId,
                            overrideHints,
                            excludeClients,
                            AudioQuality.HIGH,
                        ) ?: throw IllegalStateException("$clientId: no playable stream")
                    }
                    attempt.getOrNull()?.let { return@runCatching mapExtractedStream(it, lane) }
                    lastErr = attempt.exceptionOrNull()
                }
                throw (lastErr ?: IllegalStateException("${lane.label}: no PROBE_ONLY YouTube client succeeded"))
            }

            val hints = when (lane) {
                ResolveLane.PRIMARY_AUTOPICK -> ContentHints(sabrFirst = false).withStreamCapabilities(
                    allowHls = true,
                    allowSabr = true,
                    allowBoundedRange = true,
                    allowProgressive = true,
                    allowWebmVideo = false,
                )
                ResolveLane.SECONDARY_DIRECT -> ContentHints(sabrFirst = false).withStreamCapabilities(
                    allowHls = true,
                    allowSabr = false,
                    allowBoundedRange = true,
                    allowProgressive = true,
                    allowWebmVideo = false,
                )
                ResolveLane.GUEST_FALLBACK -> ContentHints(sabrFirst = true).withStreamCapabilities(
                    allowHls = true,
                    allowSabr = true,
                    allowBoundedRange = true,
                    allowProgressive = true,
                    allowWebmVideo = false,
                )
                ResolveLane.IPV4_RETRY, ResolveLane.PROBE_FALLBACK -> ContentHints(sabrFirst = false).withStreamCapabilities(
                    allowHls = true,
                    allowSabr = true,
                    allowBoundedRange = true,
                    allowProgressive = true,
                    allowWebmVideo = false,
                )
            }

            val extracted = stack.extractor.extract(
                videoId,
                hints,
                excludeClients,
                AudioQuality.HIGH,
            ) ?: throw IllegalStateException("${lane.label}: InnerTubeX returned no playable stream")
            mapExtractedStream(extracted, lane)
        }
    }

    private fun mapExtractedStream(extracted: ExtractedStream, lane: ResolveLane): ResolvedStream {
        val nowSec = System.currentTimeMillis() / 1000L
        val url = extracted.audioUrl.orEmpty()
        val mime = extracted.mimeType.orEmpty()
        val expSec = extracted.expiresAt?.epochSeconds
            ?: url.takeIf { it.isNotBlank() }?.let { extractExpireEpochSec(it) }
        if (expSec != null && nowSec + EXPIRY_SAFETY_MARGIN_SEC >= expSec) {
            throw IllegalStateException("${extracted.clientName}: extracted stream already expired")
        }

        val hasSabr = extracted.sabrBootstrap != null
        val isHls = mime.contains("mpegurl", ignoreCase = true) ||
            url.contains(".m3u8", ignoreCase = true)
        if (!hasSabr && url.isBlank()) {
            throw IllegalStateException("${extracted.clientName}: no playable audio URL or SABR stream")
        }

        val bitrateKbps = extracted.bitrate?.let { if (it >= 16_000) it / 1000 else it }
        val diagSummary = extracted.streamDiagnostics?.attempts?.map { d ->
            "${d.clientName}(${d.profileId}): ${SharedNetwork.redactForLog(d.outcome)}"
        }.orEmpty()

        SharedNetwork.logSafe(
            InnerTubeLogLevel.INFO,
            TAG,
            "Resolved id=${extracted.videoId} via ${extracted.clientName}(${extracted.profileId}) " +
                "lane=${lane.label} itag=${extracted.itag} sabr=$hasSabr hls=$isHls",
        )

        return ResolvedStream(
            url = url,
            headers = extracted.headers,
            resolvedLabel = formatLossyLabel(
                itag = extracted.itag,
                mimeType = mime,
                bitrateKbps = bitrateKbps,
                isSabr = hasSabr,
                clientName = extracted.clientName,
            ),
            winningClient = extracted.clientName,
            profileId = extracted.profileId,
            itag = extracted.itag,
            mimeType = extracted.mimeType,
            bitrateKbps = bitrateKbps,
            expiresAtEpochSec = expSec,
            sabrBootstrap = extracted.sabrBootstrap,
            useRangeChunks = extracted.useRangeChunks,
            rangeChunkSizeBytes = extracted.rangeChunkSizeBytes,
            requireBoundedRange = extracted.requireBoundedRange,
            isHls = isHls,
            diagnostics = diagSummary,
        )
    }

    private fun cacheStream(videoId: String, stream: ResolvedStream) {
        val nowSec = System.currentTimeMillis() / 1000L
        val rawExpire = stream.expiresAtEpochSec
            ?: stream.url.takeIf { it.isNotBlank() }?.let { extractExpireEpochSec(it) }
        val effectiveExpiry = rawExpire?.let { it - EXPIRY_SAFETY_MARGIN_SEC }
            ?: (nowSec + DEFAULT_CACHE_TTL_SEC)
        if (effectiveExpiry > nowSec) {
            streamCache[videoId] = CachedStream(stream, effectiveExpiry)
        }
    }

    private fun formatFailureMessage(errors: List<String>): String {
        if (errors.isEmpty()) return "YouTube Music stream unavailable"
        return "YouTube Music stream unavailable — trying another track"
    }
}
