package com.bitchord.app.data

import android.content.Context
import android.content.SharedPreferences
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.util.Log
import androidx.core.content.edit
import com.metrolist.innertubex.InnerTubeLogEvent
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.InnerTubeLogger
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import okhttp3.Cache
import okhttp3.Dns
import okhttp3.OkHttpClient
import java.io.File
import java.net.Inet4Address
import java.net.InetAddress
import java.net.URI
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Single shared network stack for the entire app:
 * - Shared [OkHttpClient] backing InnerTubeX ([ktorHttpClient]), JioSaavn, Addons, Spotify,
 *   ArtworkLoader, AudioDownloader, and ExoPlayer's `OkHttpDataSource` so headers, cookies,
 *   redirects, proxy settings, and DNS/IP behavior match between extraction and playback.
 * - Per-network IPv4-only DNS fallback memory for YouTube hosts (remembered across restarts).
 * - Strict log redaction ensuring raw signed URLs, cookies, SAPISID, and PO-tokens never leak.
 */
object SharedNetwork {
    private const val TAG = "BitChordNet"
    private const val PREFS_NAME = "bitchord_network_prefs"
    private const val KEY_IPV4_SIGNATURES = "yt_ipv4_network_sigs"

    @Volatile private var appContext: Context? = null
    @Volatile private var prefs: SharedPreferences? = null
    private val ipv4ForcedSignatures = ConcurrentHashMap.newKeySet<String>()
    private val threadForceIpv4 = ThreadLocal<Boolean>()

    /** Recent redacted diagnostic log ring-buffer (for diagnostics/tests). */
    private val recentLogs = java.util.concurrent.ConcurrentLinkedDeque<String>()
    private const val MAX_RECENT_LOGS = 80

    fun init(context: Context) {
        val app = context.applicationContext ?: context
        if (appContext != null) return
        synchronized(this) {
            if (appContext != null) return
            appContext = app
            val sp = app.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            prefs = sp
            sp.getStringSet(KEY_IPV4_SIGNATURES, emptySet())
                ?.filter { it.isNotBlank() }
                ?.let { ipv4ForcedSignatures.addAll(it) }
        }
    }

    /** Optional hook allowing callers/tests to supply a custom network signature resolver. */
    @Volatile internal var networkSignatureProvider: () -> String = { computeDeviceNetworkSignature() }

    /** Optional hook allowing tests to override DNS resolution without touching the network. */
    @Volatile internal var systemDnsLookup: (hostname: String) -> List<InetAddress> = { hostname ->
        Dns.SYSTEM.lookup(hostname)
    }

    val dns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = systemDnsLookup(hostname)
            val forceV4 = threadForceIpv4.get() == true || shouldForceIpv4ForCurrentNetwork()
            if (forceV4 && isYouTubeHostName(hostname)) {
                val v4 = all.filterIsInstance<Inet4Address>()
                if (v4.isNotEmpty()) return v4
            }
            return all
        }
    }

    val ipv4OnlyDns: Dns = object : Dns {
        override fun lookup(hostname: String): List<InetAddress> {
            val all = systemDnsLookup(hostname)
            val v4 = all.filterIsInstance<Inet4Address>()
            return if (v4.isNotEmpty()) v4 else all
        }
    }

    /**
     * Shared OkHttpClient used by InnerTubeX, JioSaavn, Addons, Spotify, ArtworkLoader,
     * AudioDownloader, and ExoPlayer's OkHttpDataSource.
     */
    private const val HTTP_CACHE_SIZE_BYTES = 10L * 1024L * 1024L

    val okHttpClient: OkHttpClient by lazy {
        val builder = OkHttpClient.Builder()
            .dns(dns)
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .retryOnConnectionFailure(true)
        appContext?.let { ctx ->
            runCatching { Cache(File(ctx.cacheDir, "http_cache"), HTTP_CACHE_SIZE_BYTES) }
                .getOrNull()
                ?.let { builder.cache(it) }
        }
        builder.build()
    }

    /** Derived client sharing the same connection pool & dispatcher while forcing IPv4 DNS. */
    val ipv4OkHttpClient: OkHttpClient by lazy {
        okHttpClient.newBuilder()
            .dns(ipv4OnlyDns)
            .build()
    }

    /** Single shared Ktor HttpClient(OkHttp) wrapping [okHttpClient] for InnerTubeX & SABR. */
    val ktorHttpClient: HttpClient by lazy {
        HttpClient(OkHttp) {
            expectSuccess = false
            engine {
                preconfigured = okHttpClient
            }
        }
    }

    /** Derived Ktor client for explicit IPv4-only YouTube extraction retries. */
    val ipv4KtorHttpClient: HttpClient by lazy {
        HttpClient(OkHttp) {
            expectSuccess = false
            engine {
                preconfigured = ipv4OkHttpClient
            }
        }
    }

    fun isYouTubeHostName(rawHost: String): Boolean {
        val host = rawHost.trim().lowercase(Locale.ROOT)
        return host == "googlevideo.com" || host.endsWith(".googlevideo.com") ||
            host == "youtube.com" || host.endsWith(".youtube.com") ||
            host == "youtubei.googleapis.com" || host.endsWith(".youtubei.googleapis.com") ||
            host == "youtube-nocookie.com" || host.endsWith(".youtube-nocookie.com") ||
            host == "youtu.be" || host.endsWith(".youtu.be")
    }

    fun isYouTubeUrl(url: String): Boolean {
        val host = runCatching { URI(url).host.orEmpty() }.getOrDefault("")
        return host.isNotEmpty() && isYouTubeHostName(host)
    }

    fun currentNetworkSignature(): String = runCatching { networkSignatureProvider() }.getOrDefault("default")

    fun shouldForceIpv4ForCurrentNetwork(): Boolean {
        val sig = currentNetworkSignature()
        return sig in ipv4ForcedSignatures
    }

    fun isIpv4ForcedForSignature(signature: String): Boolean = signature in ipv4ForcedSignatures

    /** Remember the active network signature as requiring IPv4-only DNS for YouTube hosts. */
    fun markCurrentNetworkIpv4Only(reason: String = "http_403") {
        val sig = currentNetworkSignature()
        if (ipv4ForcedSignatures.add(sig)) {
            prefs?.edit {
                putStringSet(KEY_IPV4_SIGNATURES, HashSet(ipv4ForcedSignatures))
            }
            logSafe(
                level = InnerTubeLogLevel.WARN,
                tag = TAG,
                message = "Enabled IPv4-only DNS fallback for network=$sig reason=${redactForLog(reason)}",
            )
        }
    }

    fun <T> withForceIpv4(force: Boolean, block: () -> T): T {
        val prev = threadForceIpv4.get()
        threadForceIpv4.set(force)
        return try {
            block()
        } finally {
            threadForceIpv4.set(prev)
        }
    }

    private fun computeDeviceNetworkSignature(): String {
        val ctx = appContext ?: return "default"
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return "default"
        return try {
            val active = cm.activeNetwork ?: return "offline"
            val caps = cm.getNetworkCapabilities(active)
            val transport = when {
                caps == null -> "net"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) -> "wifi"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "cell"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "eth"
                caps.hasTransport(NetworkCapabilities.TRANSPORT_VPN) -> "vpn"
                else -> "other"
            }
            val linkProps = cm.getLinkProperties(active)
            val iface = linkProps?.interfaceName?.takeIf { it.isNotBlank() } ?: "if0"
            val dnsPart = linkProps?.dnsServers?.firstOrNull()?.hostAddress?.take(18) ?: "nodns"
            val netId = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) active.toString() else "legacy"
            "$transport:$iface:$dnsPart:$netId"
        } catch (_: Exception) {
            "default"
        }
    }

    // Strict redaction for signed stream URLs, cookies, SAPISID, Authorization, and PO-tokens.
    private val SIGNED_URL_REGEX = Regex(
        """(https?://(?:[A-Za-z0-9-]+\.)?(?:googlevideo\.com|youtube\.com|youtubei\.googleapis\.com)/[^\s"'<>?]*)\?[^\s"'<>]+""",
        RegexOption.IGNORE_CASE,
    )
    private val SENSITIVE_HEADER_VALUE_REGEX = Regex(
        """(?i)\b(cookie|set-cookie|authorization|x-goog-visitor-id)\s*[:=]\s*[^\r\n,;]+""",
    )
    private val SENSITIVE_TOKEN_PAIR_REGEX = Regex(
        """(?i)\b(SAPISIDHASH|SAPISID|__Secure-[13]PAPISID|__Secure-[13]PSID(?:TS)?|SID|HSID|SSID|APISID|po_?token|playerRequestToken|streamingDataToken|visitorData|sig|signature|lsig|pot|n)\s*[:=]\s*["']?[^"'\s&,;}\)]+["']?""",
    )

    fun redactForLog(raw: String?): String {
        if (raw.isNullOrEmpty()) return ""
        var out = SIGNED_URL_REGEX.replace(raw) { match -> "${match.groupValues[1]}?[REDACTED]" }
        out = SENSITIVE_HEADER_VALUE_REGEX.replace(out) { match -> "${match.groupValues[1]}=[REDACTED]" }
        out = SENSITIVE_TOKEN_PAIR_REGEX.replace(out) { match -> "${match.groupValues[1]}=[REDACTED]" }
        return out
    }

    val innerTubeLogger: InnerTubeLogger = object : InnerTubeLogger {
        override fun log(event: InnerTubeLogEvent) {
            val safeMsg = redactForLog(event.message)
            val safeDetails = if (event.details.isEmpty()) {
                ""
            } else {
                event.details.entries.joinToString(", ") { (k, v) ->
                    val lk = k.lowercase(Locale.ROOT)
                    if (lk.contains("url") || lk.contains("cookie") || lk.contains("token") ||
                        lk.contains("auth") || lk.contains("sapisid") || lk.contains("visitor")
                    ) {
                        "$k=[REDACTED]"
                    } else {
                        "$k=${redactForLog(v)}"
                    }
                }
            }
            val line = buildString {
                append('[')
                append(event.tag)
                append("] ")
                if (!event.mediaId.isNullOrBlank()) {
                    append("id=").append(event.mediaId).append(' ')
                }
                append(safeMsg)
                if (safeDetails.isNotEmpty()) {
                    append(" {").append(safeDetails).append('}')
                }
            }
            logSafe(event.level, TAG, line)
        }
    }

    fun logSafe(level: InnerTubeLogLevel, tag: String, message: String) {
        val redacted = redactForLog(message)
        recentLogs.addLast("${level.name}: [$tag] $redacted")
        while (recentLogs.size > MAX_RECENT_LOGS) {
            recentLogs.pollFirst()
        }
        try {
            when (level) {
                InnerTubeLogLevel.ERROR -> Log.e(tag, redacted)
                InnerTubeLogLevel.WARN -> Log.w(tag, redacted)
                InnerTubeLogLevel.INFO -> Log.i(tag, redacted)
                InnerTubeLogLevel.DEBUG -> Log.d(tag, redacted)
            }
        } catch (_: Throwable) {
            // Safe on local JVM unit tests where android.util.Log is unmocked
        }
    }

    internal fun getRecentLogsForTest(): List<String> = recentLogs.toList()

    internal fun clearStateForTest() {
        ipv4ForcedSignatures.clear()
        recentLogs.clear()
        prefs?.edit { remove(KEY_IPV4_SIGNATURES) }
        networkSignatureProvider = { computeDeviceNetworkSignature() }
        systemDnsLookup = { hostname -> Dns.SYSTEM.lookup(hostname) }
    }
}
