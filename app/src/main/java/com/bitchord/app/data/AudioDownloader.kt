package com.bitchord.app.data

import android.content.Context
import android.net.Uri
import android.provider.DocumentsContract
import com.bitchord.app.model.ResolvedStream
import com.metrolist.innertubex.sabr.SabrAudioStream
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.runBlocking
import okhttp3.Request
import java.io.OutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Zero-permission audio downloader that saves a resolved stream directly into a user-selected
 * Storage Access Framework (SAF) document Uri (API 23+ compatible).
 *
 * Uses the shared [SharedNetwork.okHttpClient] (consistent headers, cookies, and IPv4 DNS memory),
 * bounded Range chunks for googlevideo.com URLs, and supports InnerTubeX SABR/UMP audio streams.
 */
object AudioDownloader {
    private const val BUFFER_SIZE = 16 * 1024
    private const val CONNECT_TIMEOUT_SEC = 12L
    private const val READ_TIMEOUT_SEC = 25L
    private val INVALID_FILENAME_CHARS = Regex("""[\\/:*?"<>|\x00-\x1F]+""")
    private val CONTENT_RANGE_TOTAL_REGEX = Regex("""bytes\s+\d+-\d+/(\d+)""")
    private val MULTI_SPACE = Regex("""\s+""")

    fun isHlsStream(stream: ResolvedStream): Boolean {
        if (stream.isHls) return true
        val mime = stream.mimeType?.lowercase(Locale.ROOT).orEmpty()
        return mime.contains("mpegurl") || stream.url.contains(".m3u8", ignoreCase = true)
    }

    fun extensionAndMimeFor(stream: ResolvedStream): Pair<String, String> {
        if (stream.isYouTubeEmbed || stream.url.startsWith("youtube-embed://")) {
            throw IllegalStateException("This track is playing in compatibility mode — enable JioSaavn or another source to download")
        }
        if (isHlsStream(stream)) {
            throw IllegalStateException("HLS stream cannot be saved as a single file — try JioSaavn or another source")
        }
        val mime = stream.mimeType?.substringBefore(';')?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val path = stream.url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return when {
            mime == "audio/flac" || path.endsWith(".flac") -> "flac" to "audio/flac"
            mime == "audio/mpeg" || mime == "audio/mp3" || path.endsWith(".mp3") -> "mp3" to "audio/mpeg"
            mime == "audio/opus" || path.endsWith(".opus") -> "opus" to "audio/opus"
            mime == "audio/ogg" || path.endsWith(".ogg") -> "ogg" to "audio/ogg"
            mime == "audio/webm" || path.endsWith(".webm") -> "webm" to "audio/webm"
            mime == "audio/wav" || mime == "audio/x-wav" || path.endsWith(".wav") -> "wav" to "audio/wav"
            mime == "audio/aac" || path.endsWith(".aac") -> "aac" to "audio/aac"
            mime == "video/mp4" -> "mp4" to "video/mp4"
            mime == "audio/mp4" || mime == "audio/m4a" || mime == "audio/x-m4a" ||
                path.endsWith(".m4a") || path.endsWith(".mp4") -> "m4a" to "audio/mp4"
            else -> "m4a" to "audio/mp4"
        }
    }

    fun sanitizeFileName(title: String, artist: String, ext: String): String {
        val cleanExt = ext.trim().trimStart('.').ifBlank { "m4a" }.lowercase(Locale.ROOT)
        val cleanArtist = artist.trim().takeIf {
            it.isNotEmpty() && !it.equals("Unknown artist", ignoreCase = true) && !it.equals("YouTube Music", ignoreCase = true)
        }
        val rawBase = if (cleanArtist != null) "$cleanArtist - ${title.trim()}" else title.trim()
        val stripped = INVALID_FILENAME_CHARS.replace(rawBase, " ")
        val collapsed = MULTI_SPACE.replace(stripped, " ").trim().trimEnd('.', ' ')
        val bounded = collapsed.take(96).trimEnd('.', ' ').ifBlank { "audio" }
        return "$bounded.$cleanExt"
    }

    fun downloadToUri(
        context: Context,
        stream: ResolvedStream,
        destinationUri: Uri,
        onProgress: (Int) -> Unit = {},
    ): Long {
        if (stream.sabrBootstrap == null && !HttpHelper.isSafeHttpUrl(stream.url)) {
            throw IllegalStateException("Invalid download URL")
        }
        if (isHlsStream(stream)) {
            throw IllegalStateException("HLS stream cannot be saved as a single file — try JioSaavn or another source")
        }

        val outStream = context.contentResolver.openOutputStream(destinationUri, "w")
            ?: throw IllegalStateException("Could not open selected file for writing")

        return try {
            outStream.use { out ->
                val totalWritten = downloadToOutputStream(
                    stream = stream,
                    outputStream = out,
                    chunkBytesOverride = null,
                    onProgress = onProgress,
                )
                if (totalWritten <= 0L) {
                    throw IllegalStateException("Downloaded file was empty")
                }
                totalWritten
            }
        } catch (err: Throwable) {
            try {
                DocumentsContract.deleteDocument(context.contentResolver, destinationUri)
            } catch (_: Exception) {
                // Best-effort cleanup if provider supports deletion
            }
            throw err
        }
    }

    /**
     * Streams bytes from [stream] into [outputStream], using bounded Range chunks for
     * googlevideo.com URLs, [SabrAudioStream] for SABR/UMP streams, or direct GET otherwise.
     */
    internal fun downloadToOutputStream(
        stream: ResolvedStream,
        outputStream: OutputStream,
        chunkBytesOverride: Long? = null,
        onProgress: (Int) -> Unit = {},
    ): Long {
        stream.sabrBootstrap?.let { bootstrap ->
            if (stream.url.isBlank() || chunkBytesOverride == null) {
                return downloadSabr(stream, bootstrap, outputStream, onProgress)
            }
        }
        if (!HttpHelper.isSafeHttpUrl(stream.url)) {
            throw IllegalStateException("Invalid download URL")
        }
        val headers = YouTubeMusicClient.headersForStreamUrl(stream.url, stream.headers)
        val chunkBytes = chunkBytesOverride ?: when {
            stream.rangeChunkSizeBytes > 0L -> stream.rangeChunkSizeBytes
            stream.useRangeChunks || stream.requireBoundedRange -> YouTubeMusicClient.rangeChunkBytesFor(stream.url).takeIf { it > 0L } ?: (512L * 1024L)
            else -> YouTubeMusicClient.rangeChunkBytesFor(stream.url)
        }
        onProgress(0)
        return if (chunkBytes > 0L) {
            downloadChunked(stream.url, headers, chunkBytes, outputStream, onProgress)
        } else {
            downloadDirect(stream.url, headers, outputStream, onProgress)
        }
    }

    private fun downloadSabr(
        stream: ResolvedStream,
        bootstrap: com.metrolist.innertubex.sabr.SabrBootstrap,
        outputStream: OutputStream,
        onProgress: (Int) -> Unit,
    ): Long {
        onProgress(0)
        val expected = bootstrap.contentLengthBytes ?: 0L
        var written = 0L
        var lastPct = -1
        val sabrStream = SabrAudioStream(
            httpClient = SharedNetwork.ktorHttpClient,
            bootstrap = bootstrap,
            logger = SharedNetwork.innerTubeLogger,
        )
        runBlocking {
            sabrStream.bytes().collect { chunk ->
                if (chunk.isNotEmpty()) {
                    outputStream.write(chunk)
                    written += chunk.size
                    if (expected > 0L) {
                        val pct = ((written * 100L) / expected).toInt().coerceIn(0, 100)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                }
            }
        }
        outputStream.flush()
        onProgress(100)
        return written
    }

    private val downloadClient by lazy {
        SharedNetwork.okHttpClient.newBuilder()
            .connectTimeout(CONNECT_TIMEOUT_SEC, TimeUnit.SECONDS)
            .readTimeout(READ_TIMEOUT_SEC, TimeUnit.SECONDS)
            .build()
    }

    private fun buildRequest(
        url: String,
        headers: Map<String, String>,
        rangeHeader: String? = null,
    ): Request {
        val builder = Request.Builder()
            .url(url)
            .header("Accept", "*/*")
        if (headers.keys.none { it.equals("User-Agent", ignoreCase = true) }) {
            builder.header("User-Agent", HttpHelper.DEFAULT_USER_AGENT)
        }
        headers.forEach { (k, v) -> builder.header(k, v) }
        if (rangeHeader != null) {
            builder.header("Range", rangeHeader)
        }
        return builder.get().build()
    }

    private fun downloadDirect(
        url: String,
        headers: Map<String, String>,
        outputStream: OutputStream,
        onProgress: (Int) -> Unit,
    ): Long {
        downloadClient.newCall(buildRequest(url, headers)).execute().use { response ->
            val code = response.code
            if (code != 200 && code != 206) {
                throw IllegalStateException("Download failed (HTTP $code)")
            }
            val totalExpected = response.body.contentLength().takeIf { it > 0L } ?: -1L
            val buf = ByteArray(BUFFER_SIZE)
            var written = 0L
            var lastPct = -1
            response.body.byteStream().use { input ->
                while (true) {
                    val read = input.read(buf)
                    if (read <= 0) break
                    outputStream.write(buf, 0, read)
                    written += read
                    if (totalExpected > 0L) {
                        val pct = ((written * 100L) / totalExpected).toInt().coerceIn(0, 100)
                        if (pct != lastPct) {
                            lastPct = pct
                            onProgress(pct)
                        }
                    }
                }
            }
            outputStream.flush()
            onProgress(100)
            return written
        }
    }

    private fun downloadChunked(
        url: String,
        headers: Map<String, String>,
        chunkBytes: Long,
        outputStream: OutputStream,
        onProgress: (Int) -> Unit,
    ): Long {
        var start = 0L
        var totalSize = -1L
        var written = 0L
        var lastPct = -1
        val buf = ByteArray(BUFFER_SIZE)

        while (true) {
            val end = if (totalSize > 0L) {
                minOf(start + chunkBytes - 1L, totalSize - 1L)
            } else {
                start + chunkBytes - 1L
            }
            var chunkRead = 0L
            var serverSentFullBody = false
            downloadClient.newCall(buildRequest(url, headers, "bytes=$start-$end")).execute().use { response ->
                val code = response.code
                if (code == 416 && written > 0L) {
                    serverSentFullBody = true
                } else if (code != 200 && code != 206) {
                    if (code == 403 && SharedNetwork.isYouTubeUrl(url)) {
                        SharedNetwork.markCurrentNetworkIpv4Only("download_http_403")
                    }
                    throw IllegalStateException("Download failed (HTTP $code)")
                } else {
                    if (code == 200) {
                        serverSentFullBody = true
                        if (totalSize <= 0L) totalSize = response.body.contentLength()
                    } else {
                        val rangeHeader = response.header("Content-Range")
                        if (totalSize <= 0L && rangeHeader != null) {
                            CONTENT_RANGE_TOTAL_REGEX.find(rangeHeader)
                                ?.groupValues?.getOrNull(1)
                                ?.toLongOrNull()
                                ?.let { totalSize = it }
                        }
                    }
                    response.body.byteStream().use { input ->
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            outputStream.write(buf, 0, read)
                            chunkRead += read
                            written += read
                            if (totalSize > 0L) {
                                val pct = ((written * 100L) / totalSize).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                    }
                }
            }

            if (serverSentFullBody || chunkRead == 0L) break
            start += chunkRead
            if (totalSize > 0L && start >= totalSize) break
        }

        outputStream.flush()
        onProgress(100)
        return written
    }
}
