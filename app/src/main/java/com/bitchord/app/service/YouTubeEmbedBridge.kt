package com.bitchord.app.service

import android.annotation.SuppressLint
import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.View
import android.webkit.ConsoleMessage
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.FrameLayout
import com.bitchord.app.data.SharedNetwork
import com.metrolist.innertubex.InnerTubeLogLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.lang.ref.WeakReference
import java.net.URLEncoder
import java.util.Locale

/**
 * Zero-login audio playback bridge backed by YouTube's official IFrame Embed Player.
 * Used strictly as a YouTube fallback when raw `/youtubei/v1/player` requests are bot-blocked
 * (`LOGIN_REQUIRED`) on datacenter/cloud IPs so tracks still play from YouTube with seek, pause,
 * duration, and auto-next — with no sign-in prompts.
 *
 * Key WebView compatibility guarantees:
 * - Uses the app's own HTTPS origin (`https://<packageName>/`) with `strict-origin-when-cross-origin`
 *   meta + iframe `referrerpolicy` to prevent YouTube Error 153 ("Video player configuration error").
 * - Enables third-party cookies on the embed WebView so YouTube's iframe session works properly.
 * - Keeps Chromium's real Android WebView user-agent (no desktop UA/Client-Hint mismatch).
 * - Automatically retries via `youtube-nocookie.com` if `youtube.com` embed fails or times out.
 * - Hosted in a non-interactive >=200dp container so YouTube's minimum iframe size check passes.
 */
object YouTubeEmbedBridge {
    private const val TAG = "BitChordEmbed"
    internal const val ATTEMPT_TIMEOUT_MS = 5_000L
    private const val DEFAULT_HOST_ORIGIN = "https://www.bitchord.app"
    private const val MAX_ATTEMPTS = 2

    interface Listener {
        fun onReady()
        fun onPlayingChanged(playing: Boolean)
        fun onProgress(positionMs: Long, durationMs: Long)
        fun onEnded()
        fun onError(code: Int, message: String)
    }

    private data class PendingLoad(
        val videoId: String,
        val callback: Listener,
    )

    private val mainHandler = Handler(Looper.getMainLooper())
    private val _hostRequested = MutableStateFlow(false)
    val hostRequested: StateFlow<Boolean> = _hostRequested.asStateFlow()
    private var webViewRef: WeakReference<WebView>? = null
    @Volatile private var hostOrigin: String = DEFAULT_HOST_ORIGIN
    @Volatile private var listener: Listener? = null
    @Volatile private var pendingLoad: PendingLoad? = null
    @Volatile private var activeVideoId: String? = null
    @Volatile private var activeAttempt: Int = 0
    @Volatile private var activePlaying: Boolean = false
    @Volatile private var activePositionMs: Long = 0L
    @Volatile private var activeDurationMs: Long = 0L
    @Volatile private var activeSessionId: Long = 0L
    @Volatile private var rendererUnavailableUntilMs: Long = 0L
    @Volatile private var hasReportedPlayingForSession: Boolean = false

    private var readyTimeoutRunnable: Runnable? = null

    fun isAvailable(): Boolean =
        System.currentTimeMillis() >= rendererUnavailableUntilMs && webViewRef?.get() != null

    fun isPlaying(): Boolean = activePlaying

    fun currentPositionMs(): Long = activePositionMs

    fun durationMs(): Long = activeDurationMs

    fun attachWebView(webView: WebView) {
        mainHandler.post {
            hostOrigin = resolveHostOrigin(webView.context.packageName)
            configureWebView(webView)
            webViewRef = WeakReference(webView)
            pendingLoad?.let { queued ->
                pendingLoad = null
                startLoadAttempt(webView, queued.videoId, queued.callback, attempt = 0)
            }
        }
    }

    fun detachWebView(webView: WebView) {
        mainHandler.post {
            if (webViewRef?.get() === webView) {
                webViewRef = null
            }
            runCatching {
                webView.stopLoading()
                webView.loadUrl("about:blank")
                webView.destroy()
            }
        }
    }

    /**
     * Creates a non-touch-intercepting container hosting the hidden embed WebView.
     * Sized >= 220dp by the caller so YouTube's IFrame Player satisfies its 200x200px minimum.
     */
    @SuppressLint("SetJavaScriptEnabled")
    fun createHostContainer(context: Context): FrameLayout {
        hostOrigin = resolveHostOrigin(context.packageName)
        val container = object : FrameLayout(context) {
            override fun dispatchTouchEvent(ev: MotionEvent?): Boolean = false
            override fun onInterceptTouchEvent(ev: MotionEvent?): Boolean = true
            override fun onTouchEvent(event: MotionEvent?): Boolean = false
        }.apply {
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        }
        val webView = WebView(context).apply {
            alpha = 0.01f
            isClickable = false
            isFocusable = false
            isFocusableInTouchMode = false
            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            // Software layer avoids Chromium GPU rendernode crashes on headless emulators.
            setLayerType(View.LAYER_TYPE_SOFTWARE, null)
            configureWebView(this)
            webViewRef = WeakReference(this)
        }
        container.addView(
            webView,
            FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT,
            ),
        )
        pendingLoad?.let { queued ->
            pendingLoad = null
            mainHandler.post {
                startLoadAttempt(webView, queued.videoId, queued.callback, attempt = 0)
            }
        }
        return container
    }

    @SuppressLint("SetJavaScriptEnabled")
    private fun configureWebView(wv: WebView) {
        runCatching {
            val cm = CookieManager.getInstance()
            cm.setAcceptCookie(true)
            cm.setAcceptThirdPartyCookies(wv, true)
        }
        wv.settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            databaseEnabled = false
            allowFileAccess = false
            allowContentAccess = false
            javaScriptCanOpenWindowsAutomatically = false
            setSupportMultipleWindows(false)
            mediaPlaybackRequiresUserGesture = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            cacheMode = WebSettings.LOAD_DEFAULT
        }
        wv.webChromeClient = object : WebChromeClient() {
            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                val msg = consoleMessage?.message().orEmpty()
                if (consoleMessage?.messageLevel() == ConsoleMessage.MessageLevel.ERROR && msg.isNotBlank()) {
                    SharedNetwork.logSafe(
                        InnerTubeLogLevel.WARN,
                        TAG,
                        "Embed console error: ${SharedNetwork.redactForLog(msg.take(180))}",
                    )
                }
                return true
            }
        }
        wv.webViewClient = object : WebViewClient() {
            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
                val host = request?.url?.host?.lowercase(Locale.ROOT).orEmpty()
                return !host.endsWith("youtube.com") &&
                    !host.endsWith("youtube-nocookie.com") &&
                    !host.endsWith("googlevideo.com") &&
                    !host.endsWith("ytimg.com") &&
                    !host.endsWith("google.com") &&
                    !host.endsWith("gstatic.com")
            }

            override fun onReceivedError(
                view: WebView?,
                request: WebResourceRequest?,
                error: WebResourceError?,
            ) {
                if (request?.isForMainFrame == true) {
                    val code = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) error?.errorCode ?: -1 else -1
                    SharedNetwork.logSafe(
                        InnerTubeLogLevel.WARN,
                        TAG,
                        "Embed main-frame error code=$code",
                    )
                }
            }

            override fun onReceivedHttpError(
                view: WebView?,
                request: WebResourceRequest?,
                errorResponse: WebResourceResponse?,
            ) {
                val host = request?.url?.host?.lowercase(Locale.ROOT).orEmpty()
                if (host.contains("youtube") && (errorResponse?.statusCode ?: 200) >= 400) {
                    SharedNetwork.logSafe(
                        InnerTubeLogLevel.WARN,
                        TAG,
                        "Embed HTTP ${errorResponse?.statusCode} host=$host",
                    )
                }
            }

            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                val crashed = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    detail?.didCrash() == true
                } else {
                    true
                }
                rendererUnavailableUntilMs = System.currentTimeMillis() + 5 * 60_000L
                SharedNetwork.logSafe(
                    InnerTubeLogLevel.WARN,
                    TAG,
                    "Embed WebView renderer gone (crashed=$crashed); falling back cleanly",
                )
                val cb = listener
                stop()
                webViewRef = null
                _hostRequested.value = false
                runCatching { view?.destroy() }
                cb?.onError(-1, formatErrorMessage(-1))
                return true
            }
        }
        runCatching { wv.removeJavascriptInterface("BitChordEmbed") }
        wv.addJavascriptInterface(JsBridge(), "BitChordEmbed")
    }

    fun loadAndPlay(videoId: String, callback: Listener) {
        mainHandler.post {
            if (System.currentTimeMillis() < rendererUnavailableUntilMs) {
                callback.onError(-3, formatErrorMessage(-3))
                return@post
            }
            val wv = webViewRef?.get()
            if (wv == null) {
                // Lazily trigger Compose to mount the hidden embed host WebView only when needed
                _hostRequested.value = true
                pendingLoad = PendingLoad(videoId, callback)
                mainHandler.postDelayed(
                    {
                        val pending = pendingLoad
                        if (pending != null && pending.videoId == videoId && pending.callback === callback) {
                            val lateWv = webViewRef?.get()
                            pendingLoad = null
                            if (lateWv != null) {
                                startLoadAttempt(lateWv, pending.videoId, pending.callback, attempt = 0)
                            } else {
                                callback.onError(-3, formatErrorMessage(-3))
                            }
                        }
                    },
                    3_000L,
                )
                return@post
            }
            pendingLoad = null
            startLoadAttempt(wv, videoId, callback, attempt = 0)
        }
    }

    private fun startLoadAttempt(
        wv: WebView,
        videoId: String,
        callback: Listener,
        attempt: Int,
    ) {
        cancelTimeout()
        val session = ++activeSessionId
        activeVideoId = videoId
        activeAttempt = attempt
        activePlaying = false
        activePositionMs = 0L
        activeDurationMs = 0L
        hasReportedPlayingForSession = false
        listener = callback

        val safeId = videoId.replace(Regex("[^A-Za-z0-9_-]"), "")
        val useNoCookie = attempt == 1
        val origin = hostOrigin
        val html = buildEmbedHtml(
            videoId = safeId,
            session = session,
            origin = origin,
            useNoCookie = useNoCookie,
        )
        val mode = if (useNoCookie) "youtube-nocookie" else "youtube"
        SharedNetwork.logSafe(
            InnerTubeLogLevel.INFO,
            TAG,
            "Loading YouTube embed player ($mode) for id=$safeId",
        )
        wv.loadDataWithBaseURL(
            "$origin/",
            html,
            "text/html",
            "UTF-8",
            null,
        )

        val timeoutTask = Runnable {
            if (activeSessionId == session && !hasReportedPlayingForSession) {
                SharedNetwork.logSafe(
                    InnerTubeLogLevel.WARN,
                    TAG,
                    "Embed playback timed out ($mode) for id=$safeId",
                )
                handleAttemptFailure(session, -2, "embed_timeout")
            }
        }
        readyTimeoutRunnable = timeoutTask
        mainHandler.postDelayed(timeoutTask, ATTEMPT_TIMEOUT_MS)
    }

    private fun handleAttemptFailure(session: Long, code: Int, fallbackTag: String) {
        if (session != activeSessionId) return
        cancelTimeout()
        activePlaying = false
        val videoId = activeVideoId
        val cb = listener
        val nextAttempt = activeAttempt + 1
        val wv = webViewRef?.get()
        val shouldRetryNoCookie = code == 153
        if (wv != null &&
            videoId != null &&
            cb != null &&
            shouldRetryNoCookie &&
            nextAttempt < MAX_ATTEMPTS &&
            System.currentTimeMillis() >= rendererUnavailableUntilMs
        ) {
            SharedNetwork.logSafe(
                InnerTubeLogLevel.INFO,
                TAG,
                "Retrying YouTube embed via nocookie domain after $fallbackTag (code=$code)",
            )
            startLoadAttempt(wv, videoId, cb, attempt = nextAttempt)
            return
        }
        cb?.onError(code, formatErrorMessage(code))
    }

    fun play() {
        mainHandler.post {
            webViewRef?.get()?.evaluateJavascript("window.__bcPlay && window.__bcPlay();", null)
        }
    }

    fun pause() {
        mainHandler.post {
            activePlaying = false
            webViewRef?.get()?.evaluateJavascript("window.__bcPause && window.__bcPause();", null)
        }
    }

    fun seekTo(positionMs: Long) {
        val sec = (positionMs.coerceAtLeast(0L) / 1000.0)
        mainHandler.post {
            activePositionMs = positionMs.coerceAtLeast(0L)
            webViewRef?.get()?.evaluateJavascript("window.__bcSeek && window.__bcSeek($sec);", null)
        }
    }

    fun stop() {
        mainHandler.post {
            cancelTimeout()
            pendingLoad = null
            activeSessionId++
            activeVideoId = null
            activeAttempt = 0
            activePlaying = false
            activePositionMs = 0L
            activeDurationMs = 0L
            hasReportedPlayingForSession = false
            listener = null
            webViewRef?.get()?.let { wv ->
                runCatching {
                    wv.evaluateJavascript("window.__bcStop && window.__bcStop();", null)
                    wv.loadUrl("about:blank")
                }
            }
        }
    }

    private fun cancelTimeout() {
        readyTimeoutRunnable?.let { mainHandler.removeCallbacks(it) }
        readyTimeoutRunnable = null
    }

    internal fun resolveHostOrigin(packageName: String?): String {
        val cleaned = packageName?.trim()?.lowercase(Locale.ROOT)
            ?.replace(Regex("[^a-z0-9._-]"), "")
            .orEmpty()
        return if (cleaned.contains('.') && !cleaned.startsWith(".") && !cleaned.endsWith(".")) {
            "https://$cleaned"
        } else {
            DEFAULT_HOST_ORIGIN
        }
    }

    internal fun formatErrorMessage(code: Int): String = when (code) {
        153 -> "YouTube player configuration rejected (error 153)"
        101, 150, 152 -> "YouTube blocked embedded playback for this track (error $code)"
        100 -> "YouTube track not found or removed"
        2 -> "Invalid YouTube track ID"
        5 -> "YouTube HTML5 playback error on this device"
        -1 -> "Embedded player renderer stopped unexpectedly"
        -2 -> "YouTube embed playback timed out"
        -3 -> "Embedded player WebView unavailable"
        -4 -> "YouTube autoplay blocked in embedded player"
        -5 -> "YouTube embed player API failed to load"
        else -> "YouTube playback error ($code)"
    }

    private class JsBridge {
        @JavascriptInterface
        fun onReady(session: Long) {
            mainHandler.post {
                if (session != activeSessionId) return@post
                listener?.onReady()
            }
        }

        @JavascriptInterface
        fun onStateChange(session: Long, state: Int) {
            mainHandler.post {
                if (session != activeSessionId) return@post
                when (state) {
                    1 -> { // PLAYING
                        cancelTimeout()
                        hasReportedPlayingForSession = true
                        activePlaying = true
                        listener?.onPlayingChanged(true)
                    }
                    2 -> { // PAUSED
                        if (hasReportedPlayingForSession) {
                            activePlaying = false
                            listener?.onPlayingChanged(false)
                        }
                    }
                    0 -> { // ENDED
                        activePlaying = false
                        listener?.onEnded()
                    }
                    3, -1, 5 -> { // BUFFERING / UNSTARTED / CUED
                        // Wait for PLAYING or timeout/error
                    }
                }
            }
        }

        @JavascriptInterface
        fun onProgress(session: Long, posMs: Long, durMs: Long) {
            mainHandler.post {
                if (session != activeSessionId) return@post
                if (posMs >= 0L) activePositionMs = posMs
                if (durMs > 0L) activeDurationMs = durMs
                listener?.onProgress(activePositionMs, activeDurationMs)
            }
        }

        @JavascriptInterface
        fun onError(session: Long, code: Int) {
            mainHandler.post {
                if (session != activeSessionId) return@post
                SharedNetwork.logSafe(InnerTubeLogLevel.WARN, TAG, "Embed player error code=$code")
                handleAttemptFailure(session, code, "embed_error_$code")
            }
        }
    }

    internal fun buildEmbedHtml(
        videoId: String,
        session: Long,
        origin: String = DEFAULT_HOST_ORIGIN,
        useNoCookie: Boolean = false,
    ): String {
        val embedHost = if (useNoCookie) "https://www.youtube-nocookie.com" else "https://www.youtube.com"
        val encodedOrigin = URLEncoder.encode(origin, "UTF-8")
        val embedUrl = "$embedHost/embed/$videoId" +
            "?enablejsapi=1&autoplay=1&playsinline=1&controls=0&rel=0" +
            "&modestbranding=1&origin=$encodedOrigin&widget_referrer=$encodedOrigin"

        return """
            <!doctype html>
            <html>
            <head>
              <meta charset="utf-8">
              <meta name="viewport" content="width=device-width,initial-scale=1">
              <meta name="referrer" content="strict-origin-when-cross-origin">
              <style>html,body,iframe{margin:0;padding:0;width:100%;height:100%;border:0;background:#000;overflow:hidden;}</style>
            </head>
            <body>
              <iframe
                id="yt_iframe"
                width="100%"
                height="100%"
                src="$embedUrl"
                title="YouTube audio player"
                frameborder="0"
                referrerpolicy="strict-origin-when-cross-origin"
                allow="autoplay; encrypted-media; picture-in-picture"
                allowfullscreen></iframe>
              <script src="https://www.youtube.com/iframe_api" onerror="window.BitChordEmbed && window.BitChordEmbed.onError($session, -5);"></script>
              <script>
                var player = null;
                var timer = null;
                var kickTimer = null;
                var apiTimer = null;
                var started = false;
                var apiReady = false;
                var SID = $session;
                function startPoll() {
                  if (timer) return;
                  timer = setInterval(function() {
                    try {
                      if (!player || typeof player.getCurrentTime !== 'function') return;
                      var pos = Math.round((player.getCurrentTime() || 0) * 1000);
                      var dur = Math.round((player.getDuration() || 0) * 1000);
                      window.BitChordEmbed && window.BitChordEmbed.onProgress(SID, pos, dur);
                    } catch (e) {}
                  }, 500);
                }
                function stopPoll() {
                  if (timer) { clearInterval(timer); timer = null; }
                }
                function kickPlay(target) {
                  try {
                    if (!target) return;
                    if (typeof target.unMute === 'function') target.unMute();
                    if (typeof target.setVolume === 'function') target.setVolume(100);
                    if (typeof target.playVideo === 'function') target.playVideo();
                  } catch (e) {}
                }
                apiTimer = setTimeout(function() {
                  if (!apiReady) {
                    window.BitChordEmbed && window.BitChordEmbed.onError(SID, -5);
                  }
                }, 3200);
                window.onYouTubeIframeAPIReady = function() {
                  apiReady = true;
                  if (apiTimer) { clearTimeout(apiTimer); apiTimer = null; }
                  try {
                    player = new YT.Player('yt_iframe', {
                      events: {
                        onReady: function(e) {
                          window.BitChordEmbed && window.BitChordEmbed.onReady(SID);
                          kickPlay(e.target);
                          startPoll();
                          if (kickTimer) clearTimeout(kickTimer);
                          kickTimer = setTimeout(function() {
                            if (!started && player) kickPlay(player);
                          }, 700);
                        },
                        onStateChange: function(e) {
                          if (e.data === 1) started = true;
                          window.BitChordEmbed && window.BitChordEmbed.onStateChange(SID, e.data);
                          if (e.data === 1) startPoll();
                          else if (e.data === 0 || e.data === 2) stopPoll();
                        },
                        onAutoplayBlocked: function() {
                          stopPoll();
                          window.BitChordEmbed && window.BitChordEmbed.onError(SID, -4);
                        },
                        onError: function(e) {
                          stopPoll();
                          window.BitChordEmbed && window.BitChordEmbed.onError(SID, e.data || -1);
                        }
                      }
                    });
                  } catch (err) {
                    window.BitChordEmbed && window.BitChordEmbed.onError(SID, -5);
                  }
                };
                window.__bcPlay = function() { kickPlay(player); };
                window.__bcPause = function() { try { player && player.pauseVideo(); } catch (e) {} };
                window.__bcSeek = function(sec) { try { player && player.seekTo(sec, true); } catch (e) {} };
                window.__bcStop = function() {
                  stopPoll();
                  if (kickTimer) { clearTimeout(kickTimer); kickTimer = null; }
                  if (apiTimer) { clearTimeout(apiTimer); apiTimer = null; }
                  try { player && player.stopVideo(); } catch (e) {}
                };
              </script>
            </body>
            </html>
        """.trimIndent()
    }
}
