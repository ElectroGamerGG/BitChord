package com.bitchord.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.bitchord.app.data.AddonClient
import com.bitchord.app.data.AudioDownloader
import com.bitchord.app.data.HttpHelper
import com.bitchord.app.data.LyricsParser
import com.bitchord.app.data.LyricsRepository
import com.bitchord.app.data.LyricsSource
import com.bitchord.app.data.MusicStore
import com.bitchord.app.data.PoTokenHookManager
import com.bitchord.app.data.PoTokenProviderHook
import com.bitchord.app.data.SharedNetwork
import com.bitchord.app.data.SourcePriorityResolver
import com.bitchord.app.data.TrackMatcherLite
import com.bitchord.app.data.YouTubeMusicClient
import com.bitchord.app.data.YouTubeMusicParsers
import com.bitchord.app.model.LyricLine
import com.bitchord.app.model.LyricSyllable
import com.bitchord.app.model.LyricsProviderConfig
import com.bitchord.app.model.LyricsProviderId
import com.bitchord.app.model.LyricsQuery
import com.bitchord.app.model.LyricsResult
import com.bitchord.app.model.LyricsSettings
import com.bitchord.app.model.LyricsSyncType
import com.bitchord.app.model.ResolvedStream
import com.bitchord.app.model.Track
import com.bitchord.app.model.TrackSource
import com.bitchord.app.ui.components.groupSyllablesIntoWords
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.StreamAttemptDiagnostic
import com.metrolist.innertubex.extraction.StreamDiagnostics
import com.metrolist.innertubex.extraction.StreamResolveException
import com.sun.net.httpserver.HttpServer
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayOutputStream
import java.io.File
import java.net.Inet4Address
import java.net.Inet6Address
import java.net.InetAddress
import java.net.InetSocketAddress

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BitChordEndToEndTest {

    private lateinit var context: Context
    private lateinit var server: HttpServer
    private lateinit var baseUrl: String
    private var lastStreamHeaderSeen: String? = null
    private var lastRangeHeaderSeen: String? = null

    @Before
    fun setUp() {
        context = ApplicationProvider.getApplicationContext()
        SharedNetwork.init(context)
        SharedNetwork.clearStateForTest()
        YouTubeMusicClient.clearStreamCache()
        YouTubeMusicClient.hedgeDelayMs = 150L
        PoTokenHookManager.register(null)
        resetHooks()

        server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        val port = server.address.port
        baseUrl = "http://127.0.0.1:$port"

        // Verified addon (bitchordAuth: true)
        server.createContext("/manifest.json") { ex ->
            val manifest = JSONObject().apply {
                put("id", "com.test.musicaddon")
                put("name", "Test FLAC Addon")
                put("version", "1.2.3")
                put("description", "Local end-to-end test addon")
                put("bitchordAuth", true)
                put("resources", JSONArray(listOf("search", "stream", "catalog")))
                put("headers", JSONObject().put("X-Addon-Auth", "token-123"))
                put(
                    "endpoints",
                    JSONObject()
                        .put("search", "/api/v1/search?q={query}")
                        .put("stream", "/api/v1/stream/{id}")
                        .put("catalog", "/api/v1/catalog"),
                )
            }.toString().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, manifest.size.toLong())
            ex.responseBody.use { it.write(manifest) }
        }

        // Plain third-party addon WITHOUT bitchordAuth (must remain visible & usable as Unverified!)
        server.createContext("/plain/manifest.json") { ex ->
            val manifest = JSONObject().apply {
                put("id", "com.thirdparty.plain")
                put("name", "Plain Community Addon")
                put("version", "0.9.0")
                put("description", "No bitchordAuth field")
                put("resources", JSONArray(listOf("search", "stream")))
                put(
                    "endpoints",
                    JSONObject()
                        .put("search", "/api/v1/search?q={query}")
                        .put("stream", "/api/v1/stream/{id}"),
                )
            }.toString().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, manifest.size.toLong())
            ex.responseBody.use { it.write(manifest) }
        }

        server.createContext("/api/v1/catalog") { ex ->
            val tracks = JSONObject().put(
                "tracks",
                JSONArray().put(
                    JSONObject()
                        .put("id", "cat_1")
                        .put("title", "Starlight Echo")
                        .put("artist", "Nova Band")
                        .put("album", "Midnight")
                        .put("duration", 205)
                        .put("artworkUrl", "$baseUrl/art.jpg"),
                ),
            ).toString().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, tracks.size.toLong())
            ex.responseBody.use { it.write(tracks) }
        }

        server.createContext("/api/v1/search") { ex ->
            val query = ex.requestURI.rawQuery.orEmpty()
            val body = JSONObject().put(
                "results",
                JSONArray().put(
                    JSONObject()
                        .put("id", "trk_42")
                        .put("title", "Blinding Lights")
                        .put("artists", JSONArray().put("The Weeknd"))
                        .put("album", "After Hours")
                        .put("duration", "3:20")
                        .put("artwork", "$baseUrl/cover.png"),
                ).put(
                    JSONObject()
                        .put("id", "trk_broken")
                        .put("title", "Broken Stream Track")
                        .put("artist", "Test Artist")
                        .put("durationMs", 180_000L),
                ),
            ).toString().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
            assertTrue("Expected query param in search request: $query", query.contains("q="))
        }

        server.createContext("/api/v1/stream/trk_42") { ex ->
            lastStreamHeaderSeen = ex.requestHeaders.getFirst("X-Addon-Auth")
            val body = JSONObject().put(
                "streams",
                JSONArray().put(
                    JSONObject()
                        .put("url", "$baseUrl/audio/trk_42.m4a")
                        .put("mimeType", "audio/mp4")
                        .put(
                            "behaviorHints",
                            JSONObject().put(
                                "proxyHeaders",
                                JSONObject().put(
                                    "request",
                                    JSONObject().put("Referer", "$baseUrl/player"),
                                ),
                            ),
                        ),
                ),
            ).toString().toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }

        server.createContext("/api/v1/stream/trk_broken") { ex ->
            val err = """{"error":"not found"}""".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "application/json")
            ex.sendResponseHeaders(404, err.size.toLong())
            ex.responseBody.use { it.write(err) }
        }

        server.createContext("/audio/trk_42.m4a") { ex ->
            lastRangeHeaderSeen = ex.requestHeaders.getFirst("Range")
            val fakeAudio = ByteArray(1024) { 0x1A }
            ex.responseHeaders.add("Content-Type", "audio/mp4")
            ex.responseHeaders.add("Accept-Ranges", "bytes")
            ex.sendResponseHeaders(206, fakeAudio.size.toLong())
            ex.responseBody.use { it.write(fakeAudio) }
        }

        server.createContext("/bad_json") { ex ->
            val body = "<html>not json</html>".toByteArray(Charsets.UTF_8)
            ex.responseHeaders.add("Content-Type", "text/html")
            ex.sendResponseHeaders(200, body.size.toLong())
            ex.responseBody.use { it.write(body) }
        }

        server.createContext("/audio/chunked.m4a") { ex ->
            val fullPayload = ByteArray(10_000) { idx -> ((idx * 31) and 0xFF).toByte() }
            val range = ex.requestHeaders.getFirst("Range")
            val match = Regex("""bytes=(\d+)-(\d+)""").find(range.orEmpty())
            if (match != null) {
                val start = match.groupValues[1].toInt().coerceIn(0, fullPayload.size)
                val end = match.groupValues[2].toInt().coerceIn(start, fullPayload.lastIndex)
                val slice = fullPayload.copyOfRange(start, end + 1)
                ex.responseHeaders.add("Content-Type", "audio/mp4")
                ex.responseHeaders.add("Content-Range", "bytes $start-$end/${fullPayload.size}")
                ex.sendResponseHeaders(206, slice.size.toLong())
                ex.responseBody.use { it.write(slice) }
            } else {
                ex.responseHeaders.add("Content-Type", "audio/mp4")
                ex.sendResponseHeaders(200, fullPayload.size.toLong())
                ex.responseBody.use { it.write(fullPayload) }
            }
        }

        server.start()
    }

    @After
    fun tearDown() {
        resetHooks()
        SharedNetwork.clearStateForTest()
        PoTokenHookManager.register(null)
        server.stop(0)
    }

    private fun resetHooks() {
        AddonClient.httpGetFn = { url, headers ->
            HttpHelper.get(url, headers, connectTimeoutMs = 8_000, readTimeoutMs = 10_000)
        }
        AddonClient.probeFn = { url, headers ->
            HttpHelper.probeStream(url, headers, allowVideoMp4 = false)
        }
        YouTubeMusicClient.hedgeDelayMs = 150L
        YouTubeMusicClient.resolveTimeoutMs = YouTubeMusicClient.DEFAULT_RESOLVE_TIMEOUT_MS
        YouTubeMusicClient.allowEmbedFallback = true
        YouTubeMusicClient.embedPlayableCheckFn = { false }
        YouTubeMusicClient.alternateSearchFn = { _, _, _, _ -> emptyList() }
        YouTubeMusicClient.clearSearchCooldownForTest()
        YouTubeMusicClient.webMusicSearchFn = { _, _ -> emptyList() }
        YouTubeMusicClient.webYouTubeSearchFn = { emptyList() }
        YouTubeMusicClient.webHomeBrowseFn = { emptyList() }
    }

    @Test
    fun `cold start defaults place YouTube Music first and JioSaavn second`() {
        File(context.filesDir, "addons.json").delete()
        File(context.filesDir, "addons.json.bak").delete()
        val store = MusicStore(context)
        val defaults = store.loadAddons()
        assertEquals("YOUTUBE_MUSIC", defaults[0].kind)
        assertTrue(defaults[0].enabled)
        assertEquals("JIOSAAVN", defaults[1].kind)
        assertEquals("SPOTIFY", defaults[2].kind)
    }

    @Test
    fun `hedged racing advances to secondary YouTube lane when primary stalls or fails with 403`() {
        val futureExpire = (System.currentTimeMillis() / 1000L) + 3600L
        val calls = mutableListOf<String>()

        YouTubeMusicClient.laneResolverFn = { lane, _, _, _ ->
            synchronized(calls) { calls.add(lane.label) }
            when (lane) {
                YouTubeMusicClient.ResolveLane.PRIMARY_AUTOPICK -> {
                    delay(800L) // Stall well past hedgeDelayMs (150ms)
                    Result.failure(IllegalStateException("stalled"))
                }
                YouTubeMusicClient.ResolveLane.SECONDARY_DIRECT -> {
                    Result.success(
                        ResolvedStream(
                            url = "https://rr2.googlevideo.com/videoplayback?itag=140&expire=$futureExpire",
                            winningClient = "IOS",
                            profileId = "ios_default",
                            itag = 140,
                            mimeType = "audio/mp4",
                            bitrateKbps = 128,
                            expiresAtEpochSec = futureExpire,
                        ),
                    )
                }
                else -> Result.failure(IllegalStateException("unexpected lane $lane"))
            }
        }

        val trace = YouTubeMusicClient.resolveStreamWithTrace("4NRXx6U8ABQ", null, forceFresh = true)
        assertNotNull("Backup YouTube lane should win when primary stalls", trace.stream)
        assertEquals("IOS", trace.stream?.winningClient)
        assertTrue(trace.triedStrategies.contains("INNERTUBEX_PRIMARY"))
        assertTrue(trace.triedStrategies.contains("INNERTUBEX_DIRECT_BACKUP"))
    }

    @Test
    fun `primary 403 preserves exact InnerTubeX diagnostics, triggers IPv4 DNS memory and retries YouTube IPv4`() {
        SharedNetwork.networkSignatureProvider = { "wifi:wlan0:8.8.8.8:42" }
        val futureExpire = (System.currentTimeMillis() / 1000L) + 3600L

        YouTubeMusicClient.laneResolverFn = { lane, _, _, _ ->
            when (lane) {
                YouTubeMusicClient.ResolveLane.PRIMARY_AUTOPICK -> Result.failure(
                    StreamResolveException(
                        reason = StreamResolveException.Reason.NO_PLAYABLE_STREAM,
                        message = "All clients failed",
                        cause = null,
                        diagnostics = StreamDiagnostics(
                            attempts = listOf(
                                StreamAttemptDiagnostic("ANDROID_VR", "vr_1_65", "ua", "HTTP 403 Forbidden"),
                            ),
                            usedAuthenticatedWatchPage = false,
                        ),
                    ),
                )
                YouTubeMusicClient.ResolveLane.SECONDARY_DIRECT -> Result.failure(
                    StreamResolveException(
                        reason = StreamResolveException.Reason.UNAVAILABLE,
                        message = "unplayable",
                        cause = null,
                        diagnostics = StreamDiagnostics(
                            attempts = listOf(
                                StreamAttemptDiagnostic("WEB_REMIX", "web_remix", "ua", "LOGIN_REQUIRED: Sign in"),
                            ),
                            usedAuthenticatedWatchPage = false,
                        ),
                    ),
                )
                YouTubeMusicClient.ResolveLane.IPV4_RETRY -> Result.success(
                    ResolvedStream(
                        url = "https://rr3.googlevideo.com/videoplayback?itag=251&expire=$futureExpire",
                        winningClient = "VISIONOS",
                        profileId = "visionos",
                        itag = 251,
                        mimeType = "audio/webm; codecs=\"opus\"",
                        bitrateKbps = 160,
                        expiresAtEpochSec = futureExpire,
                    ),
                )
                else -> Result.failure(IllegalStateException("unexpected"))
            }
        }

        val trace = YouTubeMusicClient.resolveStreamWithTrace("dQw4w9WgXcQ", null, forceFresh = true)
        assertNotNull("IPv4 YouTube retry should succeed before leaving YouTube", trace.stream)
        assertEquals("VISIONOS", trace.stream?.winningClient)
        assertTrue("Network must be remembered as IPv4-only after 403", SharedNetwork.isIpv4ForcedForSignature("wifi:wlan0:8.8.8.8:42"))
        assertTrue(trace.errors.any { it.contains("ANDROID_VR(vr_1_65): HTTP 403 Forbidden") })
        assertTrue(trace.errors.any { it.contains("WEB_REMIX(web_remix): LOGIN_REQUIRED") })
        assertFalse("Must never blame TV_EMBED", trace.errors.any { it.contains("TV_EMBED") })
    }

    @Test
    fun `SharedNetwork DNS forces IPv4 only for YouTube hosts on remembered networks`() {
        val v6 = Inet6Address.getByName("2607:f8b0:4005:805::200e")
        val v4 = Inet4Address.getByName("142.250.189.206")
        SharedNetwork.systemDnsLookup = { listOf(v6, v4) }
        SharedNetwork.networkSignatureProvider = { "cell:rmnet0:1.1.1.1:7" }

        // Before 403: dual-stack preserved
        assertEquals(listOf(v6, v4), SharedNetwork.dns.lookup("rr1.googlevideo.com"))

        // After 403: YouTube hosts forced to IPv4, non-YouTube stays dual-stack
        SharedNetwork.markCurrentNetworkIpv4Only("test_403")
        assertEquals(listOf(v4), SharedNetwork.dns.lookup("rr1.googlevideo.com"))
        assertEquals(listOf(v4), SharedNetwork.dns.lookup("music.youtube.com"))
        assertEquals(listOf(v6, v4), SharedNetwork.dns.lookup("www.jiosaavn.com"))
    }

    @Test
    fun `strict log redaction strips signed URLs, cookies, SAPISID, and PO tokens`() {
        val raw = "Failed GET https://rr1---sn-abc.googlevideo.com/videoplayback?expire=179999&sig=SECRET&pot=MY_POTOKEN " +
            "Cookie: SAPISID=abc123; __Secure-3PAPISID=xyz789; Authorization=SAPISIDHASH 123_deadbeef " +
            "poToken=PO_VAL_99 visitorData=CgVISITOR123"
        val redacted = SharedNetwork.redactForLog(raw)
        assertFalse("Signed query must be redacted: $redacted", redacted.contains("SECRET"))
        assertFalse("PO token query must be redacted: $redacted", redacted.contains("MY_POTOKEN"))
        assertFalse("SAPISID must be redacted: $redacted", redacted.contains("abc123"))
        assertFalse("3PAPISID must be redacted: $redacted", redacted.contains("xyz789"))
        assertFalse("SAPISIDHASH must be redacted: $redacted", redacted.contains("deadbeef"))
        assertFalse("poToken must be redacted: $redacted", redacted.contains("PO_VAL_99"))
        assertFalse("visitorData must be redacted: $redacted", redacted.contains("CgVISITOR123"))
        assertTrue(redacted.contains("[REDACTED]"))

        SharedNetwork.logSafe(InnerTubeLogLevel.WARN, "Test", raw)
        val logged = SharedNetwork.getRecentLogsForTest().last()
        assertFalse(logged.contains("SECRET"))
        assertFalse(logged.contains("abc123"))
    }

    @Test
    fun `expired stream URL and expiresAtEpochSec are rejected and never cached`() {
        val expiredUrl = "https://rr1.googlevideo.com/videoplayback?itag=140&expire=${(System.currentTimeMillis() / 1000L) + 30L}"
        val validUrl = "https://rr1.googlevideo.com/videoplayback?itag=140&expire=${(System.currentTimeMillis() / 1000L) + 3600L}"
        assertTrue(YouTubeMusicClient.isStreamExpired(ResolvedStream(url = expiredUrl)))
        assertFalse(YouTubeMusicClient.isStreamExpired(ResolvedStream(url = validUrl)))
        assertTrue(
            YouTubeMusicClient.isStreamExpired(
                ResolvedStream(
                    url = validUrl,
                    expiresAtEpochSec = (System.currentTimeMillis() / 1000L) + 10L,
                ),
            ),
        )
    }

    @Test
    fun `PoTokenHookManager bridges cleanly to InnerTubeX TokenProvider`() = runBlocking {
        val provider = PoTokenHookManager.asTokenProvider()
        assertNull(provider.getPoToken("vid1", "visitor", null))

        PoTokenHookManager.register(
            object : PoTokenProviderHook {
                override suspend fun fetchPoToken(videoId: String, visitorData: String, cookie: String?): PoTokenResult {
                    return PoTokenResult("req_$videoId", "stream_$videoId", "visitor_$videoId")
                }
            },
        )
        val result = provider.getPoToken("vid1", "visitor", null)
        assertNotNull(result)
        assertEquals("req_vid1", result?.playerRequestToken)
        assertEquals("stream_vid1", result?.streamingDataToken)
        assertEquals("visitor_vid1", result?.visitorData)

        // WebViewPoTokenProvider must declare WEBPAGE_ATTESTATION & WEB_BOTGUARD so InnerTubeX unlocks WEB_REMIX/SABR/TVHTML5_SIMPLY
        val webViewProvider = com.bitchord.app.data.WebViewPoTokenProvider(context)
        PoTokenHookManager.register(webViewProvider)
        val caps = provider.capabilities
        assertTrue(caps.usesWebView)
        assertTrue(caps.providers.contains(com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind.WEBPAGE_ATTESTATION))
        assertTrue(caps.providers.contains(com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind.WEB_BOTGUARD))
    }

    @Test
    fun `LOGIN_REQUIRED ranks playability ahead of selection skips, avoids wasted IPv4 retry, and logs at WARN`() {
        SharedNetwork.networkSignatureProvider = { "wifi:login_only_test:1" }
        YouTubeMusicClient.laneResolverFn = { lane, _, _, _ ->
            if (lane == YouTubeMusicClient.ResolveLane.IPV4_RETRY) {
                fail("Should not trigger IPv4 DNS retry on explicit HTTP 200 LOGIN_REQUIRED")
            }
            Result.failure(
                StreamResolveException(
                    reason = StreamResolveException.Reason.NO_PLAYABLE_STREAM,
                    message = "All clients failed",
                    cause = null,
                    diagnostics = StreamDiagnostics(
                        attempts = listOf(
                            StreamAttemptDiagnostic("WEB_REMIX", "WEB_REMIX", "ua", "selection:GVS PO-token provider unavailable"),
                            StreamAttemptDiagnostic("VISIONOS", null, "ua", "playability:LOGIN_REQUIRED"),
                        ),
                        usedAuthenticatedWatchPage = false,
                    ),
                ),
            )
        }

        val trace = YouTubeMusicClient.resolveStreamWithTrace("zoQlNQ7jBdo", null, forceFresh = true)
        assertNull(trace.stream)
        assertFalse(SharedNetwork.isIpv4ForcedForSignature("wifi:login_only_test:1"))
        assertTrue("playability error must be ranked first: ${trace.errors}", trace.errors.first().contains("playability:LOGIN_REQUIRED"))
        val lastLog = SharedNetwork.getRecentLogsForTest().last()
        assertTrue("Expected WARN level instead of ERROR spam: $lastLog", lastLog.startsWith("WARN:"))
    }

    @Test
    fun `bot-blocked direct YouTube lanes fall back seamlessly to zero-login YouTube embed player`() {
        YouTubeMusicClient.allowEmbedFallback = true
        YouTubeMusicClient.embedPlayableCheckFn = { id -> id == "E8gmARGvPlI" }
        YouTubeMusicClient.laneResolverFn = { _, _, _, _ ->
            Result.failure(
                StreamResolveException(
                    reason = StreamResolveException.Reason.NO_PLAYABLE_STREAM,
                    message = "All clients failed",
                    cause = null,
                    diagnostics = StreamDiagnostics(
                        attempts = listOf(
                            StreamAttemptDiagnostic("WEB_REMIX", null, "ua", "playability:LOGIN_REQUIRED"),
                        ),
                        usedAuthenticatedWatchPage = false,
                    ),
                ),
            )
        }

        val trace = YouTubeMusicClient.resolveStreamWithTrace("E8gmARGvPlI", null, forceFresh = true)
        val stream = trace.stream
        assertNotNull("Expected zero-login YouTube embed stream", stream)
        stream!!
        assertTrue(stream.isYouTubeEmbed)
        assertEquals("youtube-embed://E8gmARGvPlI", stream.url)
        assertEquals("YOUTUBE_EMBED", stream.winningClient)
        assertTrue(trace.triedStrategies.contains("YOUTUBE_EMBED"))

        try {
            AudioDownloader.extensionAndMimeFor(stream)
            fail("Expected AudioDownloader to reject embed pseudo-URL")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("compatibility"))
        }
    }

    @Test
    fun `YouTubeEmbedBridge emits Error 153 safe referrer, app origin, explicit iframe and nocookie retry`() {
        val origin = com.bitchord.app.service.YouTubeEmbedBridge.resolveHostOrigin("com.aistudio.bitchord.test")
        assertEquals("https://com.aistudio.bitchord.test", origin)
        assertEquals(
            "https://www.bitchord.app",
            com.bitchord.app.service.YouTubeEmbedBridge.resolveHostOrigin("invalid"),
        )

        val primaryHtml = com.bitchord.app.service.YouTubeEmbedBridge.buildEmbedHtml(
            videoId = "cfhwSpSDA9c",
            session = 42L,
            origin = origin,
            useNoCookie = false,
        )
        assertTrue(primaryHtml.contains("<meta name=\"referrer\" content=\"strict-origin-when-cross-origin\">"))
        assertTrue(primaryHtml.contains("referrerpolicy=\"strict-origin-when-cross-origin\""))
        assertTrue(primaryHtml.contains("allow=\"autoplay; encrypted-media"))
        assertTrue(primaryHtml.contains("https://www.youtube.com/embed/cfhwSpSDA9c"))
        assertTrue(primaryHtml.contains("origin=https%3A%2F%2Fcom.aistudio.bitchord.test"))
        assertFalse(primaryHtml.contains("origin=https%3A%2F%2Fwww.youtube.com"))

        val retryHtml = com.bitchord.app.service.YouTubeEmbedBridge.buildEmbedHtml(
            videoId = "cfhwSpSDA9c",
            session = 43L,
            origin = origin,
            useNoCookie = true,
        )
        assertTrue(retryHtml.contains("https://www.youtube-nocookie.com/embed/cfhwSpSDA9c"))

        assertTrue(com.bitchord.app.service.YouTubeEmbedBridge.formatErrorMessage(153).contains("153"))
        assertTrue(com.bitchord.app.service.YouTubeEmbedBridge.formatErrorMessage(-2).contains("timed out"))
        assertTrue(com.bitchord.app.service.YouTubeEmbedBridge.formatErrorMessage(150).contains("150"))
        assertTrue(com.bitchord.app.service.YouTubeEmbedBridge.formatErrorMessage(-4).contains("autoplay"))
        assertTrue(com.bitchord.app.service.YouTubeEmbedBridge.formatErrorMessage(-5).contains("API failed"))
        assertTrue(
            "Embed timeout should be <= 6s so fallback executes promptly",
            com.bitchord.app.service.YouTubeEmbedBridge.ATTEMPT_TIMEOUT_MS <= 6_000L,
        )
        assertTrue(primaryHtml.contains("onAutoplayBlocked"))
        assertTrue(primaryHtml.contains("onerror="))
        assertTrue(primaryHtml.contains("autoplay=1&playsinline=1"))
    }

    @Test
    fun `plain addon without bitchordAuth installs as Unverified, persists, searches, edits safely and plays`() {
        // 1. Plain addon without bitchordAuth MUST NOT be hidden or rejected
        val plainLoaded = AddonClient.installFromUrl("", "$baseUrl/plain/manifest.json")
        assertEquals("Plain Community Addon", plainLoaded.config.name)
        assertFalse("Missing bitchordAuth must mark addon Unverified (bitchordAuth=false)", plainLoaded.config.bitchordAuth)
        assertTrue("Status message should note Unverified", plainLoaded.statusMessage.contains("Unverified"))

        // 2. Verified addon with bitchordAuth: true
        val verifiedLoaded = AddonClient.installFromUrl("", baseUrl)
        assertTrue(verifiedLoaded.config.bitchordAuth)

        // 3. Persist both & confirm malformed sibling never wipes valid addons
        val store = MusicStore(context)
        store.saveAddons(store.loadAddons() + plainLoaded.config + verifiedLoaded.config)
        val file = File(context.filesDir, "addons.json")
        val arr = JSONArray(file.readText(Charsets.UTF_8))
        arr.put(JSONObject().put("corrupt", true))
        file.writeText(arr.toString(), Charsets.UTF_8)

        val reloaded = store.loadAddons()
        val foundPlain = reloaded.firstOrNull { it.id == "com.thirdparty.plain" }
        val foundVerified = reloaded.firstOrNull { it.id == "com.test.musicaddon" }
        assertNotNull("Unverified addon must persist across reload", foundPlain)
        assertFalse(foundPlain!!.bitchordAuth)
        assertNotNull("Verified addon must persist across reload", foundVerified)
        assertTrue(foundVerified!!.bitchordAuth)

        // 4. Safe edit updates name/URL while keeping id & enabled state, and bad edit throws without wiping
        val edited = AddonClient.editFromUrl(foundPlain, "Renamed Plain", "$baseUrl/plain/manifest.json").config
        assertEquals(foundPlain.id, edited.id)
        assertEquals("Renamed Plain", edited.name)
        assertEquals(foundPlain.enabled, edited.enabled)
        try {
            AddonClient.editFromUrl(foundPlain, "Broken", "$baseUrl/bad_json")
            fail("Expected invalid JSON error on bad edit URL")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("JSON") || e.message.orEmpty().contains("reach"))
        }

        // 5. Search & play through the unverified addon end-to-end
        val results = AddonClient.search(foundPlain, "Blinding Lights")
        assertEquals(2, results.size)
        val resolved = AddonClient.resolveStream(results[0], foundPlain)
        assertEquals("$baseUrl/audio/trk_42.m4a", resolved.url)
        assertEquals("bytes=0-1023", lastRangeHeaderSeen)
    }

    @Test
    fun `broken addon stream falls back seamlessly to YouTube Music`() {
        val addon = AddonClient.installFromUrl("", baseUrl).config
        val brokenTrack = AddonClient.search(addon, "Broken")[1]

        try {
            AddonClient.resolveStream(brokenTrack, addon)
            fail("Expected 404 failure from broken addon stream")
        } catch (e: IllegalStateException) {
            assertTrue("Expected 404 in error, got: ${e.message}", e.message.orEmpty().contains("404"))
        }

        val futureExpire = (System.currentTimeMillis() / 1000L) + 3600L
        YouTubeMusicClient.laneResolverFn = { _, _, _, _ ->
            Result.success(
                ResolvedStream(
                    url = "https://rr1.googlevideo.com/ok?itag=140&expire=$futureExpire",
                    winningClient = "ANDROID_VR",
                    itag = 140,
                    mimeType = "audio/mp4",
                    expiresAtEpochSec = futureExpire,
                ),
            )
        }
        val ytTrack = Track(
            id = "yt_4NRXx6U8ABQ",
            uriString = "4NRXx6U8ABQ",
            title = "Blinding Lights",
            artist = "The Weeknd",
            album = "After Hours",
            folder = "YouTube Music",
            durationMs = 200_000L,
            source = TrackSource.YOUTUBE_MUSIC,
            sourceId = "4NRXx6U8ABQ",
            sourceLabel = "YouTube Music",
        )
        val resolved = SourcePriorityResolver.resolve(
            track = ytTrack,
            addons = MusicStore.defaultAddons() + addon,
            ytAccount = null,
            allowSecondaryFallback = true,
            forceFreshYouTube = true,
        )
        assertEquals("ANDROID_VR", resolved.winningClient)
        assertEquals(140, resolved.itag)
    }

    @Test
    fun `full catalogue search, home feed, and live search suggestions work via InnerTubeX hooks`() {
        val calls = mutableListOf<String>()
        YouTubeMusicClient.searchApiFn = { _, _, params ->
            calls.add(if (params != null) "SONGS" else "FULL_CATALOG")
            if (params != null) {
                JSONObject().put(
                    "contents",
                    JSONObject().put(
                        "item",
                        JSONObject().put(
                            "musicResponsiveListItemRenderer",
                            JSONObject()
                                .put("playlistItemData", JSONObject().put("videoId", "vidSong1"))
                                .put(
                                    "flexColumns",
                                    JSONArray()
                                        .put(JSONObject().put("musicResponsiveListItemFlexColumnRenderer", JSONObject().put("text", JSONObject().put("simpleText", "Official Song"))))
                                        .put(JSONObject().put("musicResponsiveListItemFlexColumnRenderer", JSONObject().put("text", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Artist A")))))),
                                ),
                        ),
                    ),
                )
            } else {
                JSONObject().put(
                    "contents",
                    JSONObject().put(
                        "items",
                        JSONArray()
                            .put(
                                JSONObject().put(
                                    "musicResponsiveListItemRenderer",
                                    JSONObject()
                                        .put("playlistItemData", JSONObject().put("videoId", "vidSong1"))
                                        .put(
                                            "flexColumns",
                                            JSONArray()
                                                .put(JSONObject().put("musicResponsiveListItemFlexColumnRenderer", JSONObject().put("text", JSONObject().put("simpleText", "Official Song"))))
                                                .put(JSONObject().put("musicResponsiveListItemFlexColumnRenderer", JSONObject().put("text", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Artist A")))))),
                                        ),
                                ),
                            )
                            .put(
                                JSONObject().put(
                                    "musicResponsiveListItemRenderer",
                                    JSONObject()
                                        .put("playlistItemData", JSONObject().put("videoId", "vidLive2"))
                                        .put(
                                            "flexColumns",
                                            JSONArray()
                                                .put(JSONObject().put("musicResponsiveListItemFlexColumnRenderer", JSONObject().put("text", JSONObject().put("simpleText", "Live Acoustic Cut"))))
                                                .put(JSONObject().put("musicResponsiveListItemFlexColumnRenderer", JSONObject().put("text", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Artist A")))))),
                                        ),
                                ),
                            ),
                    ),
                )
            }
        }
        YouTubeMusicClient.browseApiFn = { _, browseId ->
            assertEquals("FEmusic_home", browseId)
            JSONObject().put(
                "card",
                JSONObject().put(
                    "musicTwoRowItemRenderer",
                    JSONObject()
                        .put("title", JSONObject().put("simpleText", "Home Pick"))
                        .put("subtitle", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Home Artist"))))
                        .put("navigationEndpoint", JSONObject().put("watchEndpoint", JSONObject().put("videoId", "vidHome1"))),
                ),
            )
        }
        YouTubeMusicClient.searchSuggestionsApiFn = { _, _ ->
            JSONObject().put(
                "contents",
                JSONArray().put(
                    JSONObject().put(
                        "searchSuggestionsSectionRenderer",
                        JSONObject().put(
                            "contents",
                            JSONArray()
                                .put(
                                    JSONObject().put(
                                        "searchSuggestionRenderer",
                                        JSONObject().put(
                                            "suggestion",
                                            JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "unstoppable sia"))),
                                        ),
                                    ),
                                )
                                .put(
                                    JSONObject().put(
                                        "musicResponsiveListItemRenderer",
                                        JSONObject()
                                            .put("playlistItemData", JSONObject().put("videoId", "cxjvTXo9WWM"))
                                            .put(
                                                "flexColumns",
                                                JSONArray()
                                                    .put(JSONObject().put("musicResponsiveListItemFlexColumnRenderer", JSONObject().put("text", JSONObject().put("simpleText", "Unstoppable"))))
                                                    .put(JSONObject().put("musicResponsiveListItemFlexColumnRenderer", JSONObject().put("text", JSONObject().put("runs", JSONArray().put(JSONObject().put("text", "Sia")))))),
                                            ),
                                    ),
                                ),
                        ),
                    ),
                ),
            )
        }
        YouTubeMusicClient.suggestQueriesFallbackFn = { listOf("fallback query") }

        val searchTracks = YouTubeMusicClient.searchSongs("test", null, includeFullCatalog = true)
        assertEquals(listOf("SONGS", "FULL_CATALOG"), calls)
        assertEquals(listOf("yt_vidSong1", "yt_vidLive2"), searchTracks.map { it.id })

        val homeTracks = YouTubeMusicClient.fetchHomeFeed(null)
        assertEquals("Home Pick", homeTracks[0].title)

        val suggestions = YouTubeMusicClient.fetchSearchSuggestions("unstop", null)
        assertEquals(listOf("unstoppable sia"), suggestions.queries)
        assertEquals(listOf("yt_cxjvTXo9WWM"), suggestions.tracks.map { it.id })
        assertEquals("Unstoppable", suggestions.tracks[0].title)

        // Fallback query suggestions when InnerTube endpoint fails
        YouTubeMusicClient.searchSuggestionsApiFn = { _, _ -> throw IllegalStateException("offline") }
        val fallback = YouTubeMusicClient.fetchSearchSuggestions("unstop", null)
        assertEquals(listOf("fallback query"), fallback.queries)
        assertTrue(fallback.tracks.isEmpty())
    }

    @Test
    fun `AudioDownloader sanitizes filenames, rejects HLS, and downloads chunked Range stream via shared OkHttpClient`() {
        assertEquals(
            "The Weeknd - Blinding Lights.m4a",
            AudioDownloader.sanitizeFileName("Blinding Lights", "The Weeknd", "m4a"),
        )
        assertEquals(
            "Song Name.mp3",
            AudioDownloader.sanitizeFileName("Song/Name:*?\"<>|", "YouTube Music", ".mp3"),
        )
        try {
            AudioDownloader.extensionAndMimeFor(
                ResolvedStream(url = "https://cdn.example/master.m3u8", mimeType = "application/vnd.apple.mpegurl"),
            )
            fail("Expected HLS rejection")
        } catch (e: IllegalStateException) {
            assertTrue(e.message.orEmpty().contains("HLS"))
        }

        val out = ByteArrayOutputStream()
        val progressValues = mutableListOf<Int>()
        val written = AudioDownloader.downloadToOutputStream(
            stream = ResolvedStream(url = "$baseUrl/audio/chunked.m4a", mimeType = "audio/mp4"),
            outputStream = out,
            chunkBytesOverride = 3_000L,
            onProgress = { progressValues.add(it) },
        )
        assertEquals(10_000L, written)
        val expected = ByteArray(10_000) { idx -> ((idx * 31) and 0xFF).toByte() }
        assertTrue(out.toByteArray().contentEquals(expected))
        assertEquals(0, progressValues.first())
        assertEquals(100, progressValues.last())
    }

    @Test
    fun `TrackMatcherLite matches YouTube Topic suffix to JioSaavn fallback`() {
        val ytTopic = Track(
            id = "yt_1",
            uriString = "1",
            title = "Blinding Lights (Official Audio)",
            artist = "The Weeknd - Topic",
            album = "After Hours",
            folder = "YouTube Music",
            durationMs = 200_000L,
            source = TrackSource.YOUTUBE_MUSIC,
            sourceId = "1",
            sourceLabel = "YouTube Music",
        )
        val jioCand = Track(
            id = "jio_1",
            uriString = "j1",
            title = "Blinding Lights",
            artist = "The Weeknd",
            album = "After Hours",
            folder = "JioSaavn",
            durationMs = 202_000L,
            source = TrackSource.JIOSAAVN,
            sourceId = "j1",
            sourceLabel = "JioSaavn",
        )
        val matched = TrackMatcherLite.best(listOf(jioCand), ytTopic, allowLooseFallback = false)
        assertEquals("jio_1", matched?.id)
    }

    @Test
    fun `ProGuard rules preserve InnerTubeX, QuackJS, Ktor, OkHttp, and Media3`() {
        val proguard = File("proguard-rules.pro").takeIf { it.exists() }
            ?: File("app/proguard-rules.pro")
        assertTrue("proguard-rules.pro must exist", proguard.exists())
        val content = proguard.readText(Charsets.UTF_8)
        assertTrue(content.contains("com.metrolist.innertubex.**"))
        assertTrue(content.contains("meow.nyx.quackjs.**"))
        assertTrue(content.contains("io.ktor.**"))
        assertTrue(content.contains("okhttp3.**"))
        assertTrue(content.contains("androidx.media3.**"))
    }

    @Test
    fun `YouTubeMusicClient findAlternateVideoIds excludes failed IDs, deduplicates, and caps results`() {
        YouTubeMusicClient.alternateSearchFn = { title, artist, excludeIds, _ ->
            assertEquals("Hello", title)
            assertEquals("Adele", artist)
            assertTrue(excludeIds.contains("YQHsXMglC9A"))
            listOf("YQHsXMglC9A", "8fIUkINS1uo", "4qNRgzHTQsk", "8fIUkINS1uo", "3t969cfCn7Q", "T1tl66trXTQ", "")
        }
        val alternates = YouTubeMusicClient.findAlternateVideoIds(
            title = "Hello",
            artist = "Adele",
            excludeIds = setOf("YQHsXMglC9A"),
            maxResults = 3,
        )
        assertEquals(listOf("8fIUkINS1uo", "4qNRgzHTQsk", "3t969cfCn7Q"), alternates)
    }

    @Test
    fun `LyricsParser normalizes metadata, decodes entities, detects RTL, and parses TTML, LyricsPlus, LRC, and plain`() {
        assertEquals("Hello", LyricsParser.normalizeTrackTitle("Hello (Official Music Video)"))
        assertEquals("Blinding Lights", LyricsParser.normalizeTrackTitle("Blinding Lights (feat. Guest) [Remastered 2020]"))
        assertEquals("Adele", LyricsParser.normalizeArtistName("Adele - Topic"))
        assertEquals("The Weeknd", LyricsParser.normalizeArtistName("The WeekndVEVO"))
        assertEquals("It's \"me\" & you", LyricsParser.decodeEntities("It&#39;s &quot;me&quot; &amp; you"))
        assertTrue(LyricsParser.detectRtl("مرحبا بالعالم"))
        assertFalse(LyricsParser.detectRtl("Hello from the other side"))

        val ttml = """
            <tt xml:lang="en">
              <body><div>
                <p begin="00:00:01.000" end="00:00:04.000" ttm:agent="v1">
                  <span begin="00:00:01.000" end="00:00:02.000">Hel</span><span begin="00:00:02.000" end="00:00:03.000">lo </span>
                  <span ttm:role="x-bg"><span begin="00:00:03.000" end="00:00:04.000">(ooh)</span></span>
                </p>
              </div></body>
            </tt>
        """.trimIndent()
        val ttmlResult = LyricsParser.parseTtml(
            ttmlXml = ttml,
            trackId = "t1",
            providerId = LyricsProviderId.LRC_RED,
            providerLabel = "lrc.red",
            sourceUrl = "https://lrc.red/s/GBBKS1500214.ttml",
        )
        assertNotNull(ttmlResult)
        assertEquals(LyricsSyncType.WORD_SYNCED, ttmlResult!!.syncType)
        assertEquals("https://lrc.red/s/GBBKS1500214.ttml", ttmlResult.sourceUrl)
        assertEquals("v1", ttmlResult.lines[0].agent)
        assertEquals("Hello", ttmlResult.lines[0].text)
        assertTrue(ttmlResult.lines[0].syllables.size >= 2)
        assertTrue("Expected x-bg line parsed", ttmlResult.lines.any { it.isBackground && it.text.contains("ooh") })

        val plusJson = """
            {
              "type": "word",
              "metadata": { "sourceUrl": "https://lrc.red/s/GBBKS1500214" },
              "lyrics": [
                {
                  "time": 1000,
                  "duration": 3000,
                  "text": "Hello it's me",
                  "element": { "singer": "v2" },
                  "syllabus": [
                    { "time": 1000, "duration": 900, "text": "Hello " },
                    { "time": 1900, "duration": 1000, "text": "it's " },
                    { "time": 2900, "duration": 1100, "text": "me" }
                  ]
                }
              ]
            }
        """.trimIndent()
        val plusResult = LyricsParser.parseLyricsPlusJson(plusJson, "t1")
        assertNotNull(plusResult)
        assertEquals(LyricsSyncType.WORD_SYNCED, plusResult!!.syncType)
        assertEquals("https://lrc.red/s/GBBKS1500214", plusResult.sourceUrl)
        assertEquals("v2", plusResult.lines[0].agent)
        assertEquals(3, plusResult.lines[0].syllables.size)

        val lrc = """
            [ti:Hello]
            [00:01.00]V1: Hello <00:01.50>from <00:02.00>me
            [00:04.00]V2: (echo back)
            [00:06.00]bg: softly now
        """.trimIndent()
        val lrcResult = LyricsParser.parseLrc(lrc, "t1", LyricsProviderId.LRCLIB, "LRCLIB")
        assertNotNull(lrcResult)
        assertEquals(LyricsSyncType.WORD_SYNCED, lrcResult!!.syncType)
        assertEquals("v1", lrcResult.lines[0].agent)
        assertEquals("Hello from me", lrcResult.lines[0].text)
        assertFalse(lrcResult.lines[0].text.contains("V1:"))
        assertEquals("v2", lrcResult.lines[1].agent)
        assertTrue(lrcResult.lines[1].isBackground)
        assertEquals("echo back", lrcResult.lines[1].text)
        assertTrue(lrcResult.lines[2].isBackground)
        assertEquals("softly now", lrcResult.lines[2].text)

        val plain = LyricsParser.parsePlainText("Line one\n\nLine &amp; two", "t1", LyricsProviderId.GENIUS, "Genius")
        assertNotNull(plain)
        assertEquals(LyricsSyncType.PLAIN, plain!!.syncType)
        assertEquals(listOf("Line one", "Line & two"), plain.lines.map { it.text })
    }

    @Test
    fun `LyricsRepository respects master toggle off, prefers word-sync over line-sync, caches, and supports forceRefresh`() = runBlocking {
        val calls = mutableListOf<LyricsProviderId>()
        val fakeProviders = listOf(
            object : LyricsSource {
                override val id = LyricsProviderId.LRC_RED
                override fun fetch(query: LyricsQuery): LyricsResult? {
                    calls.add(id)
                    return LyricsResult(
                        trackId = query.trackId,
                        syncType = LyricsSyncType.LINE_SYNCED,
                        lines = listOf(LyricLine("Line version", 1000L, 3000L)),
                        providerId = id,
                        providerLabel = id.displayName,
                    )
                }
            },
            object : LyricsSource {
                override val id = LyricsProviderId.BETTER_LYRICS
                override fun fetch(query: LyricsQuery): LyricsResult? {
                    calls.add(id)
                    return LyricsResult(
                        trackId = query.trackId,
                        syncType = LyricsSyncType.WORD_SYNCED,
                        lines = listOf(LyricLine("Word version", 1000L, 3000L)),
                        providerId = id,
                        providerLabel = id.displayName,
                    )
                }
            },
        )
        val repo = LyricsRepository(context, fakeProviders)
        repo.clearCache()
        val track = Track(
            id = "yt_YQHsXMglC9A",
            uriString = "YQHsXMglC9A",
            title = "Hello (Official Music Video)",
            artist = "Adele - Topic",
            album = "25",
            folder = "YouTube Music",
            durationMs = 295_000L,
            source = TrackSource.YOUTUBE_MUSIC,
            sourceId = "YQHsXMglC9A",
            sourceLabel = "YouTube Music",
        )

        // Master toggle OFF must make ZERO provider calls
        val disabledResult = repo.fetchLyrics(track, LyricsSettings(enabled = false))
        assertNull(disabledResult)
        assertTrue("Expected zero provider calls when disabled", calls.isEmpty())

        // Enabled: upgrades line-synced hit to word-synced hit
        val settings = LyricsSettings(
            enabled = true,
            providers = listOf(
                LyricsProviderConfig(LyricsProviderId.LRC_RED, enabled = true),
                LyricsProviderConfig(LyricsProviderId.BETTER_LYRICS, enabled = true),
            ),
        )
        val result = repo.fetchLyrics(track, settings)
        assertNotNull(result)
        assertEquals(LyricsSyncType.WORD_SYNCED, result!!.syncType)
        assertEquals(LyricsProviderId.BETTER_LYRICS, result.providerId)
        assertEquals(listOf(LyricsProviderId.LRC_RED, LyricsProviderId.BETTER_LYRICS), calls)

        // Second call hits cache with zero extra calls
        calls.clear()
        val cached = repo.fetchLyrics(track, settings)
        assertEquals(LyricsProviderId.BETTER_LYRICS, cached?.providerId)
        assertTrue("Expected cache hit", calls.isEmpty())

        // forceRefresh bypasses cache
        val refreshed = repo.fetchLyrics(track, settings, forceRefresh = true)
        assertEquals(LyricsProviderId.BETTER_LYRICS, refreshed?.providerId)
        assertEquals(listOf(LyricsProviderId.LRC_RED, LyricsProviderId.BETTER_LYRICS), calls)
    }

    @Test
    fun `MusicStore persists all 11 lyrics providers including YouTube Music, order, wide offset, font styles, preview, and master toggle`() {
        val store = MusicStore(context)
        val customOrder = LyricsProviderId.entries.reversed().map { id ->
            LyricsProviderConfig(id = id, enabled = id != LyricsProviderId.GENIUS)
        }
        val expected = LyricsSettings(
            enabled = false,
            showPreview = false,
            offsetMs = -3250,
            fontBold = true,
            fontItalic = true,
            fontUnderline = true,
            fontShadow = true,
            providers = customOrder,
        )
        store.saveLyricsSettings(expected)

        val reloaded = MusicStore(context).loadLyricsSettings()
        assertFalse(reloaded.enabled)
        assertFalse(reloaded.showPreview)
        assertEquals(-3250, reloaded.offsetMs)
        assertTrue(reloaded.fontBold)
        assertTrue(reloaded.fontItalic)
        assertTrue(reloaded.fontUnderline)
        assertTrue(reloaded.fontShadow)
        assertEquals(11, reloaded.providers.size)
        assertEquals(LyricsProviderId.GENIUS, reloaded.providers.first().id)
        assertFalse(reloaded.providers.first().enabled)
        assertTrue(reloaded.providers.any { it.id == LyricsProviderId.YOUTUBE_MUSIC && it.enabled })
        assertEquals(LyricsProviderId.LRC_RED, reloaded.providers.last().id)
        assertTrue(reloaded.providers.last().enabled)

        // Verify numeric offset clamp (-5000..5000)
        store.saveLyricsSettings(reloaded.copy(offsetMs = 9999))
        assertEquals(5000, MusicStore(context).loadLyricsSettings().offsetMs)
        store.saveLyricsSettings(reloaded.copy(offsetMs = -9999))
        assertEquals(-5000, MusicStore(context).loadLyricsSettings().offsetMs)
    }

    @Test
    fun `LyricsParser preserves inter-span spaces, fixes missing Latin spaces, keeps CJK tight, and groups words cleanly`() {
        // 1) Missing spaces between Latin word tokens (no spaces in source OR line)
        val gluedLatin = listOf(
            LyricSyllable("Not", 0, 200),
            LyricSyllable("the", 200, 400),
            LyricSyllable("same", 400, 600),
            LyricSyllable("don", 600, 800),
            LyricSyllable("'t", 800, 900),
            LyricSyllable("go", 900, 1100),
            LyricSyllable(",", 1100, 1150),
            LyricSyllable("please", 1150, 1400),
        )
        val (fixedSyls, fixedLine) = LyricsParser.normalizeWordSpacing(gluedLatin, "")
        assertEquals("Not the same don't go, please", fixedLine)
        val groups = groupSyllablesIntoWords(fixedSyls)
        assertTrue(groups.all { it.syllables.isNotEmpty() })
        val reconstructed = groups.joinToString("") { wg ->
            wg.syllables.joinToString("") { it.text }.trimEnd() + if (wg.trailingSpace) " " else ""
        }
        assertEquals("Not the same don't go, please", reconstructed)

        // 2) TTML inter-span whitespace preserved between sibling <span> tags
        val spacedTtml = """
            <tt xml:lang="en"><body><div>
              <p begin="00:00:01.000" end="00:00:04.000">
                <span begin="00:00:01.000" end="00:00:01.500">Not</span> <span begin="00:00:01.500" end="00:00:02.000">the</span> <span begin="00:00:02.000" end="00:00:03.000">same</span>
              </p>
            </div></body></tt>
        """.trimIndent()
        val parsed = LyricsParser.parseTtml(spacedTtml, "t1", LyricsProviderId.LRC_RED, "lrc.red")
        assertNotNull(parsed)
        assertEquals("Not the same", parsed!!.lines[0].text)
        val ttmlWords = groupSyllablesIntoWords(parsed.lines[0].syllables)
        assertEquals(3, ttmlWords.size)
        assertEquals("Not", ttmlWords[0].syllables.joinToString("") { it.text }.trim())
        assertTrue(ttmlWords[0].trailingSpace)

        // 3) CJK tokens stay unspaced
        val cjk = listOf(
            LyricSyllable("今日", 0, 300),
            LyricSyllable("も", 300, 500),
            LyricSyllable("ありがとう", 500, 1000),
        )
        val (_, cjkLine) = LyricsParser.normalizeWordSpacing(cjk, "今日もありがとう")
        assertEquals("今日もありがとう", cjkLine)

        // 4) Mid-word syllables stay grouped inside a single WordGroup (never split mid-word on wrap)
        val midWord = listOf(
            LyricSyllable("Hel", 0, 200),
            LyricSyllable("lo ", 200, 400),
            LyricSyllable("world", 400, 800),
        )
        val wordGroups = groupSyllablesIntoWords(midWord)
        assertEquals(2, wordGroups.size)
        assertEquals(2, wordGroups[0].syllables.size)
        assertTrue(wordGroups[0].trailingSpace)
        assertEquals("world", wordGroups[1].syllables[0].text)
        assertFalse(wordGroups[1].trailingSpace)
    }

    @Test
    fun `YouTubeMusicClient search falls back to web music search on HTTP 403 and caches short cooldown`() {
        var apiCalls = 0
        var webCalls = 0
        YouTubeMusicClient.searchApiFn = { _, _, _ ->
            apiCalls++
            throw IllegalStateException("HTTP 403 from YouTube search")
        }
        YouTubeMusicClient.webMusicSearchFn = { query, _ ->
            webCalls++
            listOf(
                Track(
                    id = "yt_8fIUkINS1uo",
                    uriString = "8fIUkINS1uo",
                    title = "Hello ($query)",
                    artist = "Adele",
                    album = "YouTube Music",
                    folder = "YouTube Music",
                    durationMs = 290_000L,
                    source = TrackSource.YOUTUBE_MUSIC,
                    sourceId = "8fIUkINS1uo",
                    sourceLabel = "YouTube Music",
                ),
            )
        }

        val first = YouTubeMusicClient.searchSongs("hello adele", null)
        assertEquals(1, first.size)
        assertEquals("yt_8fIUkINS1uo", first[0].id)
        assertEquals("Should stop calling blocked search API after first 403", 1, apiCalls)
        assertEquals(1, webCalls)

        // Subsequent search while cooling down skips straight to fast web fallback
        val second = YouTubeMusicClient.searchSongs("blinding lights", null)
        assertEquals(1, second.size)
        assertEquals("Cooldown must bypass blocked POST /search API", 1, apiCalls)
        assertEquals(2, webCalls)
    }

    @Test
    fun `YouTubeMusicParsers decodes initialData push JSON and desktop ytInitialData videoRenderers`() {
        val innerJson = """{"item":{"musicResponsiveListItemRenderer":{"playlistItemData":{"videoId":"T1tl66trXTQ"},"flexColumns":[{"musicResponsiveListItemFlexColumnRenderer":{"text":{"simpleText":"Hello & Goodbye"}}},{"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Adele"},{"text":" • "},{"text":"4:56"}]}}}]}}}"""
        val escaped = innerJson.replace("\"", "\\x22").replace("&", "\\u0026")
        val musicHtml = "<script>initialData.push({path: '/youtubei/v1/search', params: {}, data: '$escaped'});</script>"
        val parsedPushes = YouTubeMusicParsers.extractInitialDataJsonObjects(musicHtml)
        assertEquals(1, parsedPushes.size)
        val musicTracks = YouTubeMusicParsers.parseMusicResponsiveItems(parsedPushes[0], "YouTube Music")
        assertEquals(1, musicTracks.size)
        assertEquals("yt_T1tl66trXTQ", musicTracks[0].id)
        assertEquals("Hello & Goodbye", musicTracks[0].title)
        assertEquals("Adele", musicTracks[0].artist)
        assertEquals(296_000L, musicTracks[0].durationMs)

        val ytHtml = """
            <script>var ytInitialData = {"contents":{"videoRenderer":{"videoId":"8fIUkINS1uo","title":{"runs":[{"text":"Adele - Hello (Lyrics)"}]},"ownerText":{"runs":[{"text":"Rare Vibes"}]},"lengthText":{"simpleText":"4:50"},"thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/8fIUkINS1uo/hq720.jpg"}]}}}};</script>
        """.trimIndent()
        val ytJson = YouTubeMusicParsers.extractYtInitialData(ytHtml)
        assertNotNull(ytJson)
        val webTracks = YouTubeMusicParsers.parseWebVideoRenderers(ytJson!!, "YouTube Music")
        assertEquals(1, webTracks.size)
        assertEquals("yt_8fIUkINS1uo", webTracks[0].id)
        assertEquals("Rare Vibes", webTracks[0].artist)
        assertEquals(290_000L, webTracks[0].durationMs)
    }

    @Test
    fun `YouTube resolveTimeoutMs bounds stalled lanes, allowEmbed=false blocks embed loop, and simulated timeout falls back`() {
        YouTubeMusicClient.resolveTimeoutMs = 250L
        YouTubeMusicClient.allowEmbedFallback = true
        YouTubeMusicClient.embedPlayableCheckFn = { true }
        YouTubeMusicClient.laneResolverFn = { _, _, _, _ ->
            delay(2_000L)
            Result.failure(IllegalStateException("late"))
        }

        val start = System.currentTimeMillis()
        val timeoutTrace = YouTubeMusicClient.resolveStreamWithTrace("kXYiU_JCYtU", null, forceFresh = true)
        val elapsed = System.currentTimeMillis() - start
        assertNull(timeoutTrace.stream)
        assertTrue("Expected timeout to finish quickly (<1.5s), took ${elapsed}ms", elapsed < 1_500L)
        assertTrue(timeoutTrace.triedStrategies.contains("INNERTUBEX_TIMEOUT"))

        // allowEmbed = false must never return a youtube-embed:// stream even when bot-blocked
        YouTubeMusicClient.resolveTimeoutMs = 2_000L
        YouTubeMusicClient.laneResolverFn = { _, _, _, _ ->
            Result.failure(
                StreamResolveException(
                    reason = StreamResolveException.Reason.NO_PLAYABLE_STREAM,
                    message = "LOGIN_REQUIRED",
                    cause = null,
                    diagnostics = StreamDiagnostics(
                        attempts = listOf(StreamAttemptDiagnostic("WEB_REMIX", null, "ua", "playability:LOGIN_REQUIRED")),
                        usedAuthenticatedWatchPage = false,
                    ),
                ),
            )
        }
        val noEmbedTrace = YouTubeMusicClient.resolveStreamWithTrace("E8gmARGvPlI", null, forceFresh = true, allowEmbed = false)
        assertNull("allowEmbed=false must skip embed fallback", noEmbedTrace.stream)

        // Verify simulated YouTube timeout automatically falls back to enabled secondary addon
        val addon = AddonClient.installFromUrl("", baseUrl).config
        val ytTrack = Track(
            id = "yt_4NRXx6U8ABQ",
            uriString = "4NRXx6U8ABQ",
            title = "Blinding Lights",
            artist = "The Weeknd",
            album = "After Hours",
            folder = "YouTube Music",
            durationMs = 200_000L,
            source = TrackSource.YOUTUBE_MUSIC,
            sourceId = "4NRXx6U8ABQ",
            sourceLabel = "YouTube Music",
        )
        YouTubeMusicClient.resolveTimeoutMs = 150L
        YouTubeMusicClient.laneResolverFn = { _, _, _, _ ->
            delay(2_000L)
            Result.failure(IllegalStateException("timeout"))
        }
        val fallback = SourcePriorityResolver.resolve(
            track = ytTrack,
            addons = listOf(MusicStore.defaultAddons().first(), addon),
            ytAccount = null,
            allowSecondaryFallback = true,
            forceFreshYouTube = true,
        )
        assertEquals("$baseUrl/audio/trk_42.m4a", fallback.url)
        assertTrue(fallback.resolvedLabel.orEmpty().contains("Fallback:"))
    }

    @Test
    fun `TrackMatcherLite matches Bollywood tracks Chammak Challo and Badtameez Dil for JioSaavn fallback`() {
        val chammakYt = Track(
            id = "yt_cc",
            uriString = "cc",
            title = "Chammak Challo",
            artist = "Vishal-Shekhar",
            album = "YouTube Music",
            folder = "YouTube Music",
            durationMs = 228_000L,
            source = TrackSource.YOUTUBE_MUSIC,
            sourceId = "cc",
            sourceLabel = "YouTube Music",
        )
        val chammakJio = listOf(
            Track("js_Fy1Afntv", "Fy1Afntv", "Chammak Challo", "Vishal & Shekhar", "Ra.One", "JioSaavn", 208_000L, TrackSource.JIOSAAVN, "Fy1Afntv", "JioSaavn"),
            Track("js_9rRvFL3r", "9rRvFL3r", "Chammak Challo (From \"Ra-One\")", "Vishal Dadlani", "Ra.One", "JioSaavn", 227_000L, TrackSource.JIOSAAVN, "9rRvFL3r", "JioSaavn"),
        )
        assertEquals("js_Fy1Afntv", TrackMatcherLite.best(chammakJio, chammakYt)?.id)

        val badtameezYt = Track(
            id = "yt_bd",
            uriString = "bd",
            title = "Badtameez Dil",
            artist = "Pritam",
            album = "YouTube Music",
            folder = "YouTube Music",
            durationMs = 253_000L,
            source = TrackSource.YOUTUBE_MUSIC,
            sourceId = "bd",
            sourceLabel = "YouTube Music",
        )
        val badtameezJio = listOf(
            Track("js_NLVt_02H", "NLVt_02H", "Badtameez Dil", "Pritam", "Yeh Jawaani Hai Deewani", "JioSaavn", 253_000L, TrackSource.JIOSAAVN, "NLVt_02H", "JioSaavn"),
        )
        assertEquals("js_NLVt_02H", TrackMatcherLite.best(badtameezJio, badtameezYt)?.id)
    }

    @Test
    fun `YouTubeMusicClient extracts lyrics browseId and parses plain footer credit and timed lyrics`() {
        val nextJson = JSONObject().put(
            "contents",
            JSONObject().put(
                "singleColumnMusicWatchNextResultsRenderer",
                JSONObject().put(
                    "tabbedRenderer",
                    JSONObject().put(
                        "watchNextTabbedResultsRenderer",
                        JSONObject().put(
                            "tabs",
                            JSONArray()
                                .put(JSONObject().put("tabRenderer", JSONObject().put("title", "Up next")))
                                .put(
                                    JSONObject().put(
                                        "tabRenderer",
                                        JSONObject()
                                            .put("title", "Lyrics")
                                            .put(
                                                "endpoint",
                                                JSONObject().put(
                                                    "browseEndpoint",
                                                    JSONObject().put("browseId", "MPLYt_xkICrYMzvKJ"),
                                                ),
                                            ),
                                    ),
                                ),
                        ),
                    ),
                ),
            ),
        )
        assertEquals("MPLYt_xkICrYMzvKJ", YouTubeMusicClient.extractLyricsBrowseId(nextJson))

        // Plain description shelf with Source footer credit
        val plainBrowse = JSONObject().put(
            "contents",
            JSONObject().put(
                "sectionListRenderer",
                JSONObject().put(
                    "contents",
                    JSONArray().put(
                        JSONObject().put(
                            "musicDescriptionShelfRenderer",
                            JSONObject()
                                .put(
                                    "description",
                                    JSONObject().put(
                                        "runs",
                                        JSONArray().put(JSONObject().put("text", "I'm a Porsche with no brakes\nI'm invincible")),
                                    ),
                                )
                                .put(
                                    "footer",
                                    JSONObject().put(
                                        "runs",
                                        JSONArray().put(JSONObject().put("text", "Source: Musixmatch")),
                                    ),
                                ),
                        ),
                    ),
                ),
            ),
        )
        val plainResult = YouTubeMusicClient.parseYouTubeLyricsBrowse(
            browseJson = plainBrowse,
            trackId = "yt_cxjvTXo9WWM",
            sourceUrl = "https://music.youtube.com/watch?v=cxjvTXo9WWM",
        )
        assertNotNull(plainResult)
        assertEquals(LyricsProviderId.YOUTUBE_MUSIC, plainResult!!.providerId)
        assertEquals(LyricsSyncType.PLAIN, plainResult.syncType)
        assertEquals("Musixmatch", plainResult.submitter)
        assertEquals(listOf("I'm a Porsche with no brakes", "I'm invincible"), plainResult.lines.map { it.text })

        // Timed lyrics model -> LINE_SYNCED
        val timedBrowse = JSONObject().put(
            "timedLyricsModel",
            JSONObject().put(
                "lyricsData",
                JSONObject()
                    .put("sourceMessage", "Source: LyricFind")
                    .put(
                        "timedLyricsData",
                        JSONArray().put(
                            JSONObject()
                                .put("lyricLine", "Hello from the other side")
                                .put(
                                    "cueRange",
                                    JSONObject()
                                        .put("startTimeMilliseconds", "1200")
                                        .put("endTimeMilliseconds", "4800"),
                                ),
                        ),
                    ),
            ),
        )
        val timedResult = YouTubeMusicClient.parseYouTubeLyricsBrowse(
            browseJson = timedBrowse,
            trackId = "yt_YQHsXMglC9A",
            sourceUrl = "https://music.youtube.com/watch?v=YQHsXMglC9A",
        )
        assertNotNull(timedResult)
        assertEquals(LyricsSyncType.LINE_SYNCED, timedResult!!.syncType)
        assertEquals("LyricFind", timedResult.submitter)
        assertEquals(1200L, timedResult.lines[0].startMs)
        assertEquals(4800L, timedResult.lines[0].endMs)
    }

    @Test
    fun `YouTubeMusicLyricsSource fails fast with zero network calls when videoId is missing`() {
        var nextCalls = 0
        YouTubeMusicClient.lyricsNextApiFn = { _, _ ->
            nextCalls++
            throw AssertionError("Should not call InnerTube next without a valid 11-char videoId")
        }
        val source = com.bitchord.app.data.YouTubeMusicLyricsSource()
        assertNull(source.fetch(LyricsQuery(trackId = "local_1", title = "Song", artist = "Artist", videoId = null)))
        assertNull(source.fetch(LyricsQuery(trackId = "jio_1", title = "Song", artist = "Artist", videoId = "short")))
        assertEquals(0, nextCalls)
    }

    @Test
    fun `LyricsRepository fetchFromProvider caches per provider, surfaces 429 rate-limit, and reports Auto attempt statuses`() = runBlocking {
        val callCounts = mutableMapOf<LyricsProviderId, Int>()
        val providers = listOf(
            object : LyricsSource {
                override val id = LyricsProviderId.LRCLIB
                override fun fetch(query: LyricsQuery): LyricsResult? {
                    callCounts[id] = (callCounts[id] ?: 0) + 1
                    return null
                }
            },
            object : LyricsSource {
                override val id = LyricsProviderId.GENIUS
                override fun fetch(query: LyricsQuery): LyricsResult? {
                    callCounts[id] = (callCounts[id] ?: 0) + 1
                    throw com.bitchord.app.data.LyricsRateLimitedException()
                }
            },
            object : LyricsSource {
                override val id = LyricsProviderId.YOUTUBE_MUSIC
                override fun fetch(query: LyricsQuery): LyricsResult? {
                    callCounts[id] = (callCounts[id] ?: 0) + 1
                    return LyricsResult(
                        trackId = query.trackId,
                        syncType = LyricsSyncType.PLAIN,
                        lines = listOf(LyricLine("YT lyric line")),
                        providerId = id,
                        providerLabel = id.displayName,
                        submitter = "Musixmatch",
                    )
                }
            },
        )
        val repo = LyricsRepository(context, providers)
        repo.clearCache()
        val ytTrack = Track(
            id = "yt_cxjvTXo9WWM",
            uriString = "cxjvTXo9WWM",
            title = "Unstoppable",
            artist = "Sia",
            album = "This Is Acting",
            folder = "YouTube Music",
            durationMs = 217_000L,
            source = TrackSource.YOUTUBE_MUSIC,
            sourceId = "cxjvTXo9WWM",
            sourceLabel = "YouTube Music",
        )

        // Auto reports attempted provider statuses cleanly
        val statuses = mutableMapOf<LyricsProviderId, com.bitchord.app.model.LyricsAttemptStatus>()
        val autoResult = repo.fetchLyrics(
            track = ytTrack,
            settings = LyricsSettings(
                enabled = true,
                providers = listOf(
                    LyricsProviderConfig(LyricsProviderId.LRCLIB, true),
                    LyricsProviderConfig(LyricsProviderId.GENIUS, true),
                    LyricsProviderConfig(LyricsProviderId.YOUTUBE_MUSIC, true),
                ),
            ),
            onAttemptStatus = { pid, st -> statuses[pid] = st },
        )
        assertEquals(LyricsProviderId.YOUTUBE_MUSIC, autoResult?.providerId)
        assertEquals(com.bitchord.app.model.LyricsAttemptStatus.NO_MATCH, statuses[LyricsProviderId.LRCLIB])
        assertEquals(com.bitchord.app.model.LyricsAttemptStatus.RATE_LIMITED, statuses[LyricsProviderId.GENIUS])
        assertEquals(com.bitchord.app.model.LyricsAttemptStatus.PLAIN, statuses[LyricsProviderId.YOUTUBE_MUSIC])

        // Switching back to YOUTUBE_MUSIC hits per-provider LRU cache with zero extra calls
        val ytCallsBefore = callCounts[LyricsProviderId.YOUTUBE_MUSIC] ?: 0
        val cachedFetch = repo.fetchFromProvider(ytTrack, LyricsProviderId.YOUTUBE_MUSIC)
        assertTrue(cachedFetch is com.bitchord.app.data.SingleProviderFetchResult.Success)
        assertTrue((cachedFetch as com.bitchord.app.data.SingleProviderFetchResult.Success).fromCache)
        assertEquals(ytCallsBefore, callCounts[LyricsProviderId.YOUTUBE_MUSIC] ?: 0)

        // Explicit fetch on LRCLIB -> Empty; on GENIUS -> RateLimited
        val emptyFetch = repo.fetchFromProvider(ytTrack, LyricsProviderId.LRCLIB)
        assertTrue(emptyFetch is com.bitchord.app.data.SingleProviderFetchResult.Empty)

        val rlFetch = repo.fetchFromProvider(ytTrack, LyricsProviderId.GENIUS)
        assertTrue(rlFetch is com.bitchord.app.data.SingleProviderFetchResult.RateLimited)
    }
}
