package com.bitchord.app.data

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.extraction.PoTokenResult
import com.metrolist.innertubex.extraction.TokenProviderCapabilities
import com.metrolist.innertubex.extraction.potoken.parseAttestationChallengeData
import com.metrolist.innertubex.extraction.potoken.parseAttestationInterpreterUrl
import com.metrolist.innertubex.extraction.potoken.parseIntegrityTokenData
import com.metrolist.innertubex.extraction.potoken.parseWebPageAttestationContext
import com.metrolist.innertubex.extraction.potoken.requireTrustedAttestationInterpreterUrl
import com.metrolist.innertubex.extraction.potoken.stringToU8
import com.metrolist.innertubex.extraction.potoken.u8ToBase64
import com.metrolist.innertubex.extraction.strategy.PoTokenProviderKind
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.Locale

/**
 * Lazy on-device Android WebView PO-token provider implementing `WEBPAGE_ATTESTATION` and
 * `WEB_BOTGUARD` using InnerTubeX's own challenge/integrity parsers and our shared
 * [SharedNetwork.okHttpClient].
 *
 * - Zero startup cost: no [WebView] is allocated until InnerTubeX actually requests a PO token.
 * - Safe on emulators/headless renderers/API 23: catches init failures and renderer crashes,
 *   enters a cooldown window, and degrades gracefully to `null` (so untokenized / PROBE_ONLY
 *   YouTube clients and secondary JioSaavn fallback continue seamlessly).
 * - Never logs raw tokens, cookies, SAPISID, or signed URLs.
 */
class WebViewPoTokenProvider(context: Context) : PoTokenProviderHook {
    private val appContext: Context = context.applicationContext ?: context
    private val mainHandler = Handler(Looper.getMainLooper())
    private val mutex = Mutex()

    @Volatile private var webView: WebView? = null
    @Volatile private var unavailableUntilMs: Long = 0L
    @Volatile private var cachedSession: CachedTokenSession? = null

    private data class CachedTokenSession(
        val visitorData: String,
        val cookieHash: Int,
        val playerRequestToken: String,
        val streamingDataToken: String,
        val expiresAtMs: Long,
    )

    override val capabilities: TokenProviderCapabilities
        get() = if (System.currentTimeMillis() < unavailableUntilMs) {
            TokenProviderCapabilities()
        } else {
            TokenProviderCapabilities(
                providers = setOf(
                    PoTokenProviderKind.WEBPAGE_ATTESTATION,
                    PoTokenProviderKind.WEB_BOTGUARD,
                ),
                usesWebView = true,
            )
        }

    override suspend fun fetchPoToken(
        videoId: String,
        visitorData: String,
        cookie: String?,
    ): PoTokenResult? = mutex.withLock {
        val now = System.currentTimeMillis()
        if (now < unavailableUntilMs) return null

        val cookieHash = cookie?.hashCode() ?: 0
        cachedSession?.let { cached ->
            if (now < cached.expiresAtMs &&
                cached.visitorData == visitorData &&
                cached.cookieHash == cookieHash &&
                (!cached.streamingDataToken.isNullOrBlank() || !cached.playerRequestToken.isNullOrBlank())
            ) {
                return PoTokenResult(
                    playerRequestToken = cached.playerRequestToken,
                    streamingDataToken = cached.streamingDataToken,
                    visitorData = cached.visitorData,
                )
            }
        }

        return try {
            val result = withTimeoutOrNull(TOKEN_TIMEOUT_MS) {
                generateViaWebView(videoId, visitorData, cookie)
            }
            if (result == null) {
                SharedNetwork.logSafe(
                    InnerTubeLogLevel.WARN,
                    TAG,
                    "PO-token generation returned null or timed out; falling back cleanly",
                )
            }
            result
        } catch (err: Throwable) {
            unavailableUntilMs = System.currentTimeMillis() + FAILURE_COOLDOWN_MS
            SharedNetwork.logSafe(
                InnerTubeLogLevel.WARN,
                TAG,
                "PO-token WebView disabled temporarily: ${SharedNetwork.redactForLog(err.message ?: err.javaClass.simpleName)}",
            )
            destroyWebView()
            null
        }
    }

    override suspend fun invalidate() = mutex.withLock {
        cachedSession = null
    }

    override suspend fun close() = mutex.withLock {
        cachedSession = null
        destroyWebView()
    }

    private suspend fun generateViaWebView(
        videoId: String,
        visitorData: String,
        cookie: String?,
    ): PoTokenResult? = withContext(Dispatchers.IO) {
        val headers = buildMap {
            put("User-Agent", WEB_USER_AGENT)
            put("Accept-Language", "en-US,en;q=0.9")
            if (visitorData.isNotBlank()) put("X-Goog-Visitor-Id", visitorData)
            if (!cookie.isNullOrBlank()) put("Cookie", cookie)
        }

        // 1. Fetch lightweight YouTube embed page (10x smaller & rarely redirected) for BotGuard attestation context
        val embedHtml = fetchString(
            url = "https://www.youtube.com/embed/$videoId?enablejsapi=1&playsinline=1",
            headers = headers + mapOf("Referer" to "https://music.youtube.com/"),
        )
        val attestationCtx = embedHtml?.let { runCatching { parseWebPageAttestationContext(it) }.getOrNull() }
            ?: fetchString(
                url = "https://www.youtube.com/watch?v=$videoId",
                headers = headers,
            )?.let { runCatching { parseWebPageAttestationContext(it) }.getOrNull() }
            ?: return@withContext null

        // 2. Request BotGuard challenge from /youtubei/v1/att/get using the shared OkHttpClient
        val attPayload = JSONObject().apply {
            put(
                "context",
                JSONObject().put(
                    "client",
                    JSONObject()
                        .put("clientName", "WEB")
                        .put("clientVersion", WEB_CLIENT_VERSION)
                        .put("hl", "en")
                        .put("gl", "US")
                        .apply { if (visitorData.isNotBlank()) put("visitorData", visitorData) },
                ),
            )
            put("engagementType", "ENGAGEMENT_TYPE_UNBOUND")
            put("ids", org.json.JSONArray().put(JSONObject().put("encryptedVideoId", videoId)))
            put("webAttestationChallenge", attestationCtx.challenge)
        }.toString()

        val rawAttestation = postJson(
            url = "https://www.youtube.com/youtubei/v1/att/get?prettyPrint=false",
            jsonBody = attPayload,
            headers = headers + mapOf("Origin" to "https://www.youtube.com", "Referer" to "https://www.youtube.com/"),
        ) ?: return@withContext null

        val interpreterUrlRaw = runCatching { parseAttestationInterpreterUrl(rawAttestation) }.getOrNull()
            ?: return@withContext null
        val trustedInterpreterUrl = runCatching { requireTrustedAttestationInterpreterUrl(interpreterUrlRaw) }.getOrNull()
            ?: return@withContext null
        val interpreterJs = fetchString(trustedInterpreterUrl, mapOf("User-Agent" to WEB_USER_AGENT))
            ?: return@withContext null
        val challengeDataJson = runCatching { parseAttestationChallengeData(rawAttestation, interpreterJs) }.getOrNull()
            ?: return@withContext null

        // 3. Execute BotGuard challenge in sandboxed off-screen WebView
        val wv = ensureWebView() ?: return@withContext null
        val snapshotResult = evaluateJs(
            wv,
            """
            (function() {
              try {
                var d = $challengeDataJson;
                var script = d.interpreterJavascript || '';
                if (!script) return '';
                (0, eval)(script);
                var bg = window[d.globalName];
                if (!bg || typeof bg.a !== 'function') return '';
                return 'OK:' + (typeof d.program === 'string' ? d.program.length : 0);
              } catch (e) {
                return 'ERR';
              }
            })();
            """.trimIndent(),
        )
        if (snapshotResult == null || !snapshotResult.startsWith("OK:")) {
            return@withContext null
        }

        // 4. Request integrity token and bind PO tokens using InnerTubeX's helpers
        val integrityRaw = postJson(
            url = "https://jnn-pa.googleapis.com/\$rpc/google.internal.waa.v1.Waa/Create",
            jsonBody = "[\"$BOTGUARD_REQUEST_KEY\", \"${attestationCtx.eventId}\"]",
            headers = mapOf(
                "Content-Type" to "application/json+protobuf",
                "Origin" to "https://www.youtube.com",
                "Referer" to "https://www.youtube.com/",
                "User-Agent" to WEB_USER_AGENT,
            ),
        ) ?: return@withContext null

        val integrityData = runCatching { parseIntegrityTokenData(integrityRaw) }.getOrNull()
            ?: return@withContext null

        val identifierSource = visitorData.ifBlank { videoId }
        val u8Identifier = runCatching { stringToU8(identifierSource) }.getOrNull() ?: return@withContext null
        val mintedToken = evaluateJs(
            wv,
            """
            (function() {
              try {
                var fn = (0, eval)(${JSONObject.quote(integrityData.tokenJavaScript)});
                if (typeof fn !== 'function') return '';
                var out = fn($u8Identifier);
                return out ? String(out) : '';
              } catch (e) {
                return '';
              }
            })();
            """.trimIndent(),
        ) ?: return@withContext null

        val cleanToken = mintedToken.trim('"')
        val poToken = if (cleanToken.isNotBlank() && !cleanToken.startsWith("null")) {
            runCatching {
                if (cleanToken.startsWith("[")) u8ToBase64(cleanToken) else cleanToken
            }.getOrNull()
        } else {
            null
        } ?: return@withContext null

        val ttlMs = (integrityData.lifetimeSeconds * 1000L - TOKEN_SAFETY_BUFFER_MS)
            .coerceIn(60_000L, MAX_CACHE_TTL_MS)
        cachedSession = CachedTokenSession(
            visitorData = visitorData,
            cookieHash = cookie?.hashCode() ?: 0,
            playerRequestToken = poToken,
            streamingDataToken = poToken,
            expiresAtMs = System.currentTimeMillis() + ttlMs,
        )
        PoTokenResult(
            playerRequestToken = poToken,
            streamingDataToken = poToken,
            visitorData = visitorData,
        )
    }

    @SuppressLint("SetJavaScriptEnabled")
    private suspend fun ensureWebView(): WebView? {
        webView?.let { return it }
        val deferred = CompletableDeferred<WebView?>()
        mainHandler.post {
            try {
                val created = WebView(appContext).apply {
                    setLayerType(android.view.View.LAYER_TYPE_SOFTWARE, null)
                    settings.apply {
                        javaScriptEnabled = true
                        domStorageEnabled = true
                        databaseEnabled = false
                        allowFileAccess = false
                        allowContentAccess = false
                        javaScriptCanOpenWindowsAutomatically = false
                        setSupportMultipleWindows(false)
                        mediaPlaybackRequiresUserGesture = true
                        cacheMode = WebSettings.LOAD_NO_CACHE
                        userAgentString = WEB_USER_AGENT
                    }
                    webViewClient = object : WebViewClient() {
                        override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                            val host = request?.url?.host?.lowercase(Locale.ROOT).orEmpty()
                            return !host.endsWith("youtube.com") && !host.endsWith("googleapis.com")
                        }

                        override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                            val crashed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                detail?.didCrash() == true
                            } else {
                                true
                            }
                            unavailableUntilMs = System.currentTimeMillis() + FAILURE_COOLDOWN_MS
                            SharedNetwork.logSafe(
                                InnerTubeLogLevel.WARN,
                                TAG,
                                "PO-token WebView renderer gone (crashed=$crashed); pausing provider",
                            )
                            webView = null
                            runCatching { view?.destroy() }
                            return true
                        }
                    }
                    loadDataWithBaseURL("https://www.youtube.com/", "<!doctype html><html></html>", "text/html", "UTF-8", null)
                }
                webView = created
                deferred.complete(created)
            } catch (err: Throwable) {
                unavailableUntilMs = System.currentTimeMillis() + FAILURE_COOLDOWN_MS
                SharedNetwork.logSafe(
                    InnerTubeLogLevel.WARN,
                    TAG,
                    "PO-token WebView unavailable on this device: ${SharedNetwork.redactForLog(err.message ?: err.javaClass.simpleName)}",
                )
                deferred.complete(null)
            }
        }
        return deferred.await()
    }

    private suspend fun evaluateJs(wv: WebView, script: String): String? {
        val deferred = CompletableDeferred<String?>()
        mainHandler.post {
            try {
                wv.evaluateJavascript(script) { value ->
                    deferred.complete(value?.takeIf { it != "null" && it != "undefined" })
                }
            } catch (_: Throwable) {
                deferred.complete(null)
            }
        }
        return withTimeoutOrNull(JS_EVAL_TIMEOUT_MS) { deferred.await() }
    }

    private fun destroyWebView() {
        val current = webView ?: return
        webView = null
        mainHandler.post {
            runCatching {
                current.stopLoading()
                current.destroy()
            }
        }
    }

    private fun fetchString(url: String, headers: Map<String, String>): String? {
        return runCatching {
            val builder = Request.Builder().url(url).get()
            headers.forEach { (k, v) -> builder.header(k, v) }
            SharedNetwork.okHttpClient.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body.string()
            }
        }.getOrNull()
    }

    private fun postJson(url: String, jsonBody: String, headers: Map<String, String>): String? {
        return runCatching {
            val mediaType = (headers["Content-Type"] ?: "application/json").toMediaType()
            val builder = Request.Builder().url(url).post(jsonBody.toRequestBody(mediaType))
            headers.forEach { (k, v) ->
                if (!k.equals("Content-Type", ignoreCase = true)) builder.header(k, v)
            }
            SharedNetwork.okHttpClient.newCall(builder.build()).execute().use { resp ->
                if (!resp.isSuccessful) null else resp.body.string()
            }
        }.getOrNull()
    }

    companion object {
        private const val TAG = "BitChordPoToken"
        private const val WEB_CLIENT_VERSION = "2.20260114.00.00"
        private const val WEB_USER_AGENT =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
        private const val BOTGUARD_REQUEST_KEY = "O43z0dpjhgX20SCx4KAo"
        private const val TOKEN_TIMEOUT_MS = 10_000L
        private const val JS_EVAL_TIMEOUT_MS = 4_000L
        private const val FAILURE_COOLDOWN_MS = 10 * 60_000L
        private const val TOKEN_SAFETY_BUFFER_MS = 120_000L
        private const val MAX_CACHE_TTL_MS = 30 * 60_000L

        @Volatile private var installed = false

        fun installIfNeeded(context: Context) {
            if (installed || PoTokenHookManager.isRegistered()) return
            synchronized(this) {
                if (installed || PoTokenHookManager.isRegistered()) return
                installed = true
                PoTokenHookManager.register(WebViewPoTokenProvider(context))
            }
        }
    }
}
