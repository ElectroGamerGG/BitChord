package com.bitchord.app.ui.screens

import android.annotation.SuppressLint
import android.net.http.SslError
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.view.View
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.RenderProcessGoneDetail
import android.webkit.SslErrorHandler
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.BackHandler
import androidx.annotation.RequiresApi
import androidx.core.net.toUri
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.bitchord.app.R
import com.bitchord.app.data.SpotifyClient
import org.json.JSONObject

private val SpotifyGreen = Color(0xFF1DB954)

/**
 * Optional Spotify sign-in WebView using software rendering and crash-safe renderer recovery.
 * Captures Spotify's web-player bearer token from the open.spotify.com session once signed in.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun SpotifyLoginScreen(
    onTokenCaptured: (bearerToken: String, clientToken: String?) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)

    var captured by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf("Optional — sign in to load your Spotify library") }
    var rendererFailed by remember { mutableStateOf(false) }
    var attemptKey by remember { mutableIntStateOf(0) }
    var tokenInput by remember { mutableStateOf("") }
    var tokenError by remember { mutableStateOf<String?>(null) }
    val holder = remember { SpotifyWebViewHolder() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val lifecycle = remember(attemptKey) { SpotifyLoginLifecycle() }

    DisposableEffect(lifecycle) {
        onDispose {
            lifecycle.disposed = true
            destroySpotifyWebViewSafely(holder.webView)
            holder.webView = null
        }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(MaterialTheme.colorScheme.background)
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surface)
                .padding(horizontal = 4.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconButton(
                onClick = onClose,
                modifier = Modifier.testTag("spotify_login_close_button"),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = stringResource(R.string.action_close),
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Sign in to Spotify",
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                )
                Text(
                    text = statusText,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        Box(modifier = Modifier.weight(1f).fillMaxWidth()) {
            if (!rendererFailed) {
                key(attemptKey) {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            try {
                                val cm = try {
                                    CookieManager.getInstance()
                                } catch (_: Throwable) {
                                    null
                                }

                                WebView(ctx).apply {
                                    holder.webView = this
                                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                    setBackgroundColor(android.graphics.Color.BLACK)

                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        setRendererPriorityPolicy(WebView.RENDERER_PRIORITY_IMPORTANT, false)
                                    }

                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.setSupportMultipleWindows(false)
                                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                                    settings.mediaPlaybackRequiresUserGesture = true
                                    settings.userAgentString =
                                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Safari/537.36"

                                    if (cm != null) {
                                        try {
                                            cm.setAcceptCookie(true)
                                            cm.setAcceptThirdPartyCookies(this, true)
                                        } catch (_: Throwable) {
                                        }
                                    }

                                    val onVerified: (String, String?) -> Unit = { bearer, clientToken ->
                                        if (!lifecycle.disposed && !captured) {
                                            captured = true
                                            statusText = "Spotify connected!"
                                            onTokenCaptured(bearer, clientToken)
                                        }
                                    }

                                    val onCrash: (WebView?) -> Unit = { failedView ->
                                        destroySpotifyWebViewSafely(failedView)
                                        if (holder.webView === failedView) holder.webView = null
                                        if (!lifecycle.disposed && !captured) {
                                            rendererFailed = true
                                            statusText = "Sign-in browser stopped"
                                        }
                                    }

                                    webViewClient = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        Api26SafeSpotifyWebViewClient(lifecycle, onVerified, onCrash)
                                    } else {
                                        SafeSpotifyWebViewClient(lifecycle, onVerified)
                                    }

                                    loadUrl(SpotifyClient.LOGIN_URL)
                                }
                            } catch (_: Throwable) {
                                mainHandler.post {
                                    if (!lifecycle.disposed && !captured) {
                                        rendererFailed = true
                                        statusText = "Sign-in browser stopped"
                                    }
                                }
                                View(ctx)
                            }
                        },
                    )
                }
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxSize()
                        .verticalScroll(rememberScrollState())
                        .padding(24.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Surface(
                        modifier = Modifier.fillMaxWidth().widthIn(max = 460.dp),
                        shape = RoundedCornerShape(20.dp),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Column(
                            modifier = Modifier.padding(20.dp),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_online),
                                contentDescription = null,
                                tint = SpotifyGreen,
                                modifier = Modifier.size(36.dp),
                            )
                            Text(
                                text = "Spotify browser stopped",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                                color = MaterialTheme.colorScheme.onBackground,
                                textAlign = TextAlign.Center,
                            )
                            Text(
                                text = "The built-in browser couldn't start or stopped unexpectedly. Try again, paste a Spotify access token below, or import any public playlist link without signing in.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                textAlign = TextAlign.Center,
                            )
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                OutlinedButton(
                                    onClick = onClose,
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) {
                                    Text(stringResource(R.string.action_close))
                                }
                                Button(
                                    onClick = {
                                        tokenError = null
                                        rendererFailed = false
                                        statusText = "Optional — sign in to load your Spotify library"
                                        attemptKey += 1
                                    },
                                    colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen),
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                ) {
                                    Text("Try again", color = Color.Black)
                                }
                            }
                            Spacer(Modifier.height(4.dp))
                            OutlinedTextField(
                                value = tokenInput,
                                onValueChange = {
                                    tokenInput = it
                                    tokenError = null
                                },
                                label = { Text("Spotify Bearer token (optional fallback)") },
                                visualTransformation = PasswordVisualTransformation(),
                                isError = tokenError != null,
                                supportingText = tokenError?.let { msg -> { Text(msg) } },
                                maxLines = 3,
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("spotify_token_input"),
                            )
                            Button(
                                onClick = {
                                    val clean = tokenInput.trim().removePrefix("Bearer ").trim()
                                    if (clean.length >= 20) {
                                        captured = true
                                        onTokenCaptured(clean, null)
                                    } else {
                                        tokenError = "Paste a valid Spotify access token."
                                    }
                                },
                                enabled = tokenInput.isNotBlank(),
                                colors = ButtonDefaults.buttonColors(containerColor = SpotifyGreen),
                                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                            ) {
                                Text("Save token", color = Color.Black)
                            }
                        }
                    }
                }
            }

            if (captured) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.6f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = "Spotify connected!",
                        style = MaterialTheme.typography.titleLarge,
                        color = SpotifyGreen,
                    )
                }
            }
        }
    }
}

private class SpotifyLoginLifecycle {
    @Volatile var disposed = false
}

private class SpotifyWebViewHolder {
    var webView: WebView? = null
}

private open class SafeSpotifyWebViewClient(
    private val lifecycle: SpotifyLoginLifecycle,
    private val onVerified: (String, String?) -> Unit,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean {
        val url = request?.url ?: return true
        return !isAllowedSpotifyLoginUrl(url.scheme, url.host)
    }

    @Deprecated("Deprecated in Java")
    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
        val uri = url?.toUri() ?: return true
        return !isAllowedSpotifyLoginUrl(uri.scheme, uri.host)
    }

    override fun onReceivedSslError(view: WebView?, handler: SslErrorHandler?, error: SslError?) {
        handler?.cancel()
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        if (lifecycle.disposed || view == null || url == null) return
        if (url.startsWith(SpotifyClient.WEB_ORIGIN)) {
            val js = "(function(){var el=document.getElementById('session');return el?el.textContent:'';})()"
            try {
                view.evaluateJavascript(js) { rawResult ->
                    if (lifecycle.disposed || rawResult.isNullOrBlank() || rawResult == "null") return@evaluateJavascript
                    try {
                        val unescaped = JSONObject("{\"v\":$rawResult}").optString("v")
                        if (unescaped.isBlank()) return@evaluateJavascript
                        val session = JSONObject(unescaped)
                        val token = session.optString("accessToken")
                        val isAnon = session.optBoolean("isAnonymous", true)
                        if (token.isNotBlank() && !isAnon) {
                            onVerified(token, null)
                        }
                    } catch (_: Throwable) {
                    }
                }
            } catch (_: Throwable) {
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.O)
private class Api26SafeSpotifyWebViewClient(
    lifecycle: SpotifyLoginLifecycle,
    onVerified: (String, String?) -> Unit,
    private val onRendererCrashed: (WebView?) -> Unit,
) : SafeSpotifyWebViewClient(lifecycle, onVerified) {

    override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
        onRendererCrashed(view)
        return true
    }
}

private fun destroySpotifyWebViewSafely(webView: WebView?) {
    if (webView == null) return
    try {
        webView.stopLoading()
        webView.clearHistory()
        webView.loadUrl("about:blank")
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.removeAllViews()
        webView.webViewClient = WebViewClient()
        webView.destroy()
    } catch (_: Throwable) {
    }
}

private fun isAllowedSpotifyLoginUrl(scheme: String?, host: String?): Boolean {
    if (scheme?.lowercase() != "https" || host.isNullOrBlank()) return false
    val h = host.lowercase()
    return h == "accounts.spotify.com" ||
        h == "open.spotify.com" ||
        h.endsWith(".spotify.com") ||
        h.endsWith(".scdn.co") ||
        h == "accounts.google.com" ||
        h.endsWith(".google.com") ||
        h.endsWith(".gstatic.com") ||
        h.endsWith(".googleusercontent.com")
}
