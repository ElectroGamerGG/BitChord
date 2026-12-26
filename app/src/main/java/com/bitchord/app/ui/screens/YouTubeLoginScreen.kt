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
import com.bitchord.app.data.YouTubeMusicClient
import com.bitchord.app.ui.theme.BitChordRed

/**
 * In-app YouTube Music sign-in WebView matching official BitChord's cookie auth flow.
 * Captures the session cookie once Google redirects back to music.youtube.com with SAPISID.
 * Restricts navigation to Google/YouTube HTTPS domains, disables local file/content access,
 * forces software rendering to avoid missing GPU rendernode failures, and handles renderer
 * process crashes cleanly without terminating the host app.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun YouTubeLoginScreen(
    onCookieCaptured: (String) -> Unit,
    onClose: () -> Unit,
) {
    BackHandler(onBack = onClose)

    val defaultSubtitle = stringResource(R.string.yt_login_subtitle)
    val verifiedSubtitle = stringResource(R.string.yt_login_verified)
    val errorSubtitle = stringResource(R.string.yt_login_error_title)
    val invalidCookieMessage = stringResource(R.string.yt_login_cookie_invalid)

    var captured by remember { mutableStateOf(false) }
    var statusText by remember { mutableStateOf(defaultSubtitle) }
    var rendererFailed by remember { mutableStateOf(false) }
    var attemptKey by remember { mutableIntStateOf(0) }
    var cookieInput by remember { mutableStateOf("") }
    var cookieError by remember { mutableStateOf<String?>(null) }
    val webViewHolder = remember { WebViewHolder() }
    val mainHandler = remember { Handler(Looper.getMainLooper()) }
    val lifecycle = remember(attemptKey) { LoginLifecycle() }

    DisposableEffect(lifecycle) {
        onDispose {
            lifecycle.disposed = true
            destroyWebViewSafely(webViewHolder.webView)
            webViewHolder.webView = null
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
                modifier = Modifier.testTag("yt_login_close_button"),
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
                    text = stringResource(R.string.yt_login_title),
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
                                val cookieManager = try {
                                    CookieManager.getInstance()
                                } catch (_: Throwable) {
                                    null
                                }

                                WebView(ctx).apply {
                                    webViewHolder.webView = this
                                    // Software layer avoids Chromium GPU rendernode failures
                                    // on headless emulators and older Android 5.0-6.0.1 GPUs.
                                    setLayerType(View.LAYER_TYPE_SOFTWARE, null)
                                    setBackgroundColor(android.graphics.Color.BLACK)

                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        setRendererPriorityPolicy(
                                            WebView.RENDERER_PRIORITY_IMPORTANT,
                                            false,
                                        )
                                    }

                                    settings.javaScriptEnabled = true
                                    settings.domStorageEnabled = true
                                    settings.allowFileAccess = false
                                    settings.allowContentAccess = false
                                    settings.setSupportMultipleWindows(false)
                                    settings.cacheMode = WebSettings.LOAD_DEFAULT
                                    settings.mediaPlaybackRequiresUserGesture = true
                                    settings.userAgentString =
                                        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

                                    if (cookieManager != null) {
                                        try {
                                            cookieManager.setAcceptCookie(true)
                                            cookieManager.setAcceptThirdPartyCookies(this, true)
                                        } catch (_: Throwable) {
                                        }
                                    }

                                    val onVerified: (String) -> Unit = { cookie ->
                                        if (!lifecycle.disposed && !captured) {
                                            captured = true
                                            statusText = verifiedSubtitle
                                            onCookieCaptured(cookie)
                                        }
                                    }

                                    val onCrash: (WebView?) -> Unit = { failedView ->
                                        destroyWebViewSafely(failedView)
                                        if (webViewHolder.webView === failedView) {
                                            webViewHolder.webView = null
                                        }
                                        if (!lifecycle.disposed && !captured) {
                                            rendererFailed = true
                                            statusText = errorSubtitle
                                        }
                                    }

                                    val client = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                                        Api26SafeLoginWebViewClient(
                                            lifecycle = lifecycle,
                                            cookieManager = cookieManager,
                                            onVerified = onVerified,
                                            onRendererCrashed = onCrash,
                                        )
                                    } else {
                                        SafeLoginWebViewClient(
                                            lifecycle = lifecycle,
                                            cookieManager = cookieManager,
                                            onVerified = onVerified,
                                        )
                                    }
                                    webViewClient = client

                                    loadUrl(YouTubeMusicClient.LOGIN_URL)
                                }
                            } catch (_: Throwable) {
                                mainHandler.post {
                                    if (!lifecycle.disposed && !captured) {
                                        rendererFailed = true
                                        statusText = errorSubtitle
                                    }
                                }
                                View(ctx)
                            }
                        },
                    )
                }
            } else {
                LoginRecoveryCard(
                    cookieInput = cookieInput,
                    cookieError = cookieError,
                    onCookieInputChange = {
                        cookieInput = it
                        cookieError = null
                    },
                    onRetry = {
                        cookieError = null
                        rendererFailed = false
                        statusText = defaultSubtitle
                        attemptKey += 1
                    },
                    onSaveCookie = {
                        val trimmed = cookieInput.trim()
                        if (YouTubeMusicClient.hasAuthCookie(trimmed)) {
                            captured = true
                            statusText = verifiedSubtitle
                            cookieError = null
                            onCookieCaptured(trimmed)
                        } else {
                            cookieError = invalidCookieMessage
                        }
                    },
                    onClose = onClose,
                )
            }

            if (captured) {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(Color.Black.copy(alpha = 0.6f)),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = stringResource(R.string.yt_login_signed_in),
                        style = MaterialTheme.typography.titleLarge,
                        color = BitChordRed,
                    )
                }
            }
        }
    }
}

@Composable
private fun LoginRecoveryCard(
    cookieInput: String,
    cookieError: String?,
    onCookieInputChange: (String) -> Unit,
    onRetry: () -> Unit,
    onSaveCookie: () -> Unit,
    onClose: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 460.dp),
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
                    tint = BitChordRed,
                    modifier = Modifier.size(36.dp),
                )
                Text(
                    text = stringResource(R.string.yt_login_error_title),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                    color = MaterialTheme.colorScheme.onBackground,
                    textAlign = TextAlign.Center,
                )
                Text(
                    text = stringResource(R.string.yt_login_error_body),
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
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("yt_login_error_close_button"),
                    ) {
                        Text(stringResource(R.string.action_close))
                    }
                    Button(
                        onClick = onRetry,
                        colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 48.dp)
                            .testTag("yt_login_retry_button"),
                    ) {
                        Text(stringResource(R.string.yt_login_retry), color = Color.White)
                    }
                }

                Spacer(Modifier.height(4.dp))

                OutlinedTextField(
                    value = cookieInput,
                    onValueChange = onCookieInputChange,
                    label = { Text(stringResource(R.string.yt_login_cookie_label)) },
                    placeholder = { Text(stringResource(R.string.yt_login_cookie_hint)) },
                    visualTransformation = PasswordVisualTransformation(),
                    isError = cookieError != null,
                    supportingText = cookieError?.let { msg -> { Text(msg) } },
                    maxLines = 3,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("yt_login_cookie_input"),
                )
                Button(
                    onClick = onSaveCookie,
                    enabled = cookieInput.isNotBlank(),
                    colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("yt_login_save_cookie_button"),
                ) {
                    Text(stringResource(R.string.yt_login_cookie_save), color = Color.White)
                }
            }
        }
    }
}

private class LoginLifecycle {
    @Volatile
    var disposed: Boolean = false
}

private class WebViewHolder {
    var webView: WebView? = null
}

private open class SafeLoginWebViewClient(
    private val lifecycle: LoginLifecycle,
    private val cookieManager: CookieManager?,
    private val onVerified: (String) -> Unit,
) : WebViewClient() {

    override fun shouldOverrideUrlLoading(
        view: WebView?,
        request: WebResourceRequest?,
    ): Boolean {
        val url = request?.url ?: return true
        return !isAllowedLoginUrl(url.scheme, url.host)
    }

    @Deprecated("Deprecated in Java")
    override fun shouldOverrideUrlLoading(view: WebView?, url: String?): Boolean {
        val uri = url?.toUri() ?: return true
        return !isAllowedLoginUrl(uri.scheme, uri.host)
    }

    override fun onReceivedSslError(
        view: WebView?,
        handler: SslErrorHandler?,
        error: SslError?,
    ) {
        // Never bypass TLS certificate errors during sign-in.
        handler?.cancel()
    }

    override fun onPageFinished(view: WebView?, url: String?) {
        super.onPageFinished(view, url)
        if (lifecycle.disposed || url == null || cookieManager == null) return
        if (url.startsWith(YouTubeMusicClient.MUSIC_ORIGIN)) {
            val cookie = try {
                cookieManager.getCookie(YouTubeMusicClient.MUSIC_ORIGIN)
            } catch (_: Throwable) {
                null
            }
            if (cookie != null && YouTubeMusicClient.hasAuthCookie(cookie)) {
                try {
                    cookieManager.flush()
                } catch (_: Throwable) {
                }
                onVerified(cookie)
            }
        }
    }
}

@RequiresApi(Build.VERSION_CODES.O)
private class Api26SafeLoginWebViewClient(
    lifecycle: LoginLifecycle,
    cookieManager: CookieManager?,
    onVerified: (String) -> Unit,
    private val onRendererCrashed: (WebView?) -> Unit,
) : SafeLoginWebViewClient(lifecycle, cookieManager, onVerified) {

    override fun onRenderProcessGone(
        view: WebView?,
        detail: RenderProcessGoneDetail?,
    ): Boolean {
        // Return true so Chromium does not terminate the host app process.
        onRendererCrashed(view)
        return true
    }
}

private fun destroyWebViewSafely(webView: WebView?) {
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

private fun isAllowedLoginUrl(scheme: String?, host: String?): Boolean {
    if (scheme?.lowercase() != "https" || host.isNullOrBlank()) return false
    val h = host.lowercase()
    return h == "accounts.google.com" ||
        h.endsWith(".google.com") ||
        h == "music.youtube.com" ||
        h.endsWith(".youtube.com") ||
        h.endsWith(".googleapis.com") ||
        h.endsWith(".gstatic.com") ||
        h.endsWith(".googleusercontent.com")
}
