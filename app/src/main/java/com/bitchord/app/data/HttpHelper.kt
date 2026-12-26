package com.bitchord.app.data

import okhttp3.MediaType.Companion.toMediaType
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.net.URI
import java.util.Locale
import java.util.concurrent.TimeUnit

data class StreamProbeResult(
    val ok: Boolean,
    val statusCode: Int,
    val contentType: String? = null,
    val bytesRead: Int = 0,
    val error: String? = null,
)

/**
 * Shared HTTP utility strictly backed by [SharedNetwork.okHttpClient] so JioSaavn, Addons,
 * Spotify, ArtworkLoader, AudioDownloader, InnerTubeX, and ExoPlayer share one connection pool,
 * cookie/header behavior, proxy config, and per-network IPv4 DNS fallback memory.
 */
object HttpHelper {
    const val DEFAULT_USER_AGENT =
        "Mozilla/5.0 (Linux; Android 10; K) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/128.0.0.0 Mobile Safari/537.36"

    private const val CONNECT_TIMEOUT_MS = 10_000
    private const val READ_TIMEOUT_MS = 15_000
    private val JSON_MEDIA_TYPE = "application/json; charset=UTF-8".toMediaType()

    fun isSafeHttpUrl(rawUrl: String?): Boolean {
        val trimmed = rawUrl?.trim() ?: return false
        return try {
            val uri = URI(trimmed)
            val scheme = uri.scheme?.lowercase(Locale.ROOT)
            (scheme == "https" || scheme == "http") && !uri.host.isNullOrBlank()
        } catch (_: Exception) {
            false
        }
    }

    fun isYouTubeHost(url: String): Boolean = SharedNetwork.isYouTubeUrl(url)

    fun get(
        url: String,
        headers: Map<String, String> = emptyMap(),
        forceIpv4: Boolean = false,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): String {
        require(isSafeHttpUrl(url)) { "Invalid URL scheme. Only http:// and https:// are allowed." }
        val request = buildRequest(url, headers, defaultAccept = "application/json, text/plain, */*")
            .get()
            .build()
        return executeText(request, forceIpv4, connectTimeoutMs, readTimeoutMs)
    }

    fun getBytes(
        url: String,
        headers: Map<String, String> = emptyMap(),
        forceIpv4: Boolean = false,
        connectTimeoutMs: Int = 8_000,
        readTimeoutMs: Int = 10_000,
    ): ByteArray? {
        if (!isSafeHttpUrl(url)) return null
        val request = buildRequest(url, headers, defaultAccept = "*/*")
            .get()
            .build()
        return try {
            val client = clientFor(forceIpv4, connectTimeoutMs, readTimeoutMs)
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                response.body.bytes()
            }
        } catch (_: Exception) {
            null
        }
    }

    fun postJson(
        url: String,
        jsonBody: String,
        headers: Map<String, String> = emptyMap(),
        forceIpv4: Boolean = false,
        connectTimeoutMs: Int = CONNECT_TIMEOUT_MS,
        readTimeoutMs: Int = READ_TIMEOUT_MS,
    ): String {
        require(isSafeHttpUrl(url)) { "Invalid URL scheme. Only http:// and https:// are allowed." }
        val body = jsonBody.toRequestBody(JSON_MEDIA_TYPE)
        val request = buildRequest(url, headers, defaultAccept = "application/json")
            .post(body)
            .build()
        return executeText(request, forceIpv4, connectTimeoutMs, readTimeoutMs)
    }

    /**
     * Lightweight byte-range GET (`Range: bytes=0-1023`) verifying a candidate audio stream
     * returns HTTP 200/206 with playable audio content type and non-zero bytes.
     */
    fun probeStream(
        url: String,
        headers: Map<String, String> = emptyMap(),
        allowVideoMp4: Boolean = false,
        forceIpv4: Boolean = false,
    ): StreamProbeResult {
        if (!isSafeHttpUrl(url)) {
            return StreamProbeResult(ok = false, statusCode = 0, error = "Invalid stream URL")
        }
        return try {
            val reqBuilder = Request.Builder()
                .url(url)
                .header("Accept", "*/*")
                .header("Range", "bytes=0-1023")
            if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
                reqBuilder.header("User-Agent", DEFAULT_USER_AGENT)
            }
            headers.forEach { (k, v) -> reqBuilder.header(k, v) }

            val client = clientFor(forceIpv4, connectTimeoutMs = 6_000, readTimeoutMs = 6_000)
            client.newCall(reqBuilder.get().build()).execute().use { response ->
                val code = response.code
                val contentType = response.header("Content-Type")?.lowercase(Locale.ROOT)?.trim()
                if (code != 200 && code != 206) {
                    if (code == 403 && isYouTubeHost(url) && !forceIpv4) {
                        SharedNetwork.markCurrentNetworkIpv4Only("probe_http_403")
                    }
                    return StreamProbeResult(
                        ok = false,
                        statusCode = code,
                        contentType = contentType,
                        error = "HTTP $code",
                    )
                }
                if (!isAcceptableAudioContentType(contentType, url, allowVideoMp4)) {
                    return StreamProbeResult(
                        ok = false,
                        statusCode = code,
                        contentType = contentType,
                        error = "Unexpected content-type: ${contentType ?: "unknown"}",
                    )
                }
                val buf = ByteArray(1024)
                val bytes = response.body.byteStream().use { input ->
                    var total = 0
                    while (total < buf.size) {
                        val read = input.read(buf, total, buf.size - total)
                        if (read <= 0) break
                        total += read
                        if (total >= 16) break
                    }
                    total
                }
                if (bytes > 0) {
                    StreamProbeResult(ok = true, statusCode = code, contentType = contentType, bytesRead = bytes)
                } else {
                    StreamProbeResult(
                        ok = false,
                        statusCode = code,
                        contentType = contentType,
                        bytesRead = 0,
                        error = "Empty stream body",
                    )
                }
            }
        } catch (e: Exception) {
            StreamProbeResult(
                ok = false,
                statusCode = 0,
                error = SharedNetwork.redactForLog(e.message ?: e.javaClass.simpleName),
            )
        }
    }

    private fun buildRequest(
        url: String,
        headers: Map<String, String>,
        defaultAccept: String,
    ): Request.Builder {
        val builder = Request.Builder().url(url)
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            builder.header("User-Agent", DEFAULT_USER_AGENT)
        }
        if (headers.keys.none { it.equals("Accept", ignoreCase = true) }) {
            builder.header("Accept", defaultAccept)
        }
        headers.forEach { (k, v) -> builder.header(k, v) }
        return builder
    }

    private fun executeText(
        request: Request,
        forceIpv4: Boolean,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ): String {
        val client = clientFor(forceIpv4, connectTimeoutMs, readTimeoutMs)
        client.newCall(request).execute().use { response ->
            val body = response.body.string()
            if (!response.isSuccessful) {
                throw IllegalStateException("HTTP ${response.code}")
            }
            return body
        }
    }

    private fun clientFor(
        forceIpv4: Boolean,
        connectTimeoutMs: Int,
        readTimeoutMs: Int,
    ) = (if (forceIpv4) SharedNetwork.ipv4OkHttpClient else SharedNetwork.okHttpClient).let { base ->
        if (connectTimeoutMs == CONNECT_TIMEOUT_MS && readTimeoutMs == READ_TIMEOUT_MS) {
            base
        } else {
            base.newBuilder()
                .connectTimeout(connectTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .readTimeout(readTimeoutMs.toLong(), TimeUnit.MILLISECONDS)
                .build()
        }
    }

    private fun isAcceptableAudioContentType(
        contentType: String?,
        url: String,
        allowVideoMp4: Boolean,
    ): Boolean {
        if (contentType.isNullOrBlank()) return true
        if (contentType.startsWith("audio/")) return true
        if (contentType.contains("mpegurl") || contentType.contains("vnd.apple.mpegurl")) return true
        if (contentType.startsWith("application/octet-stream") || contentType.startsWith("binary/octet-stream")) {
            return true
        }
        if (allowVideoMp4 && (contentType.startsWith("video/mp4") || contentType.startsWith("video/webm"))) {
            return true
        }
        if (url.contains(".m3u8", ignoreCase = true) && !contentType.startsWith("text/html")) {
            return true
        }
        if (contentType.startsWith("text/html") || contentType.startsWith("application/json")) {
            return false
        }
        return false
    }
}
