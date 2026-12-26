package com.bitchord.app.service

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.BaseDataSource
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import com.bitchord.app.data.SharedNetwork
import com.metrolist.innertubex.InnerTubeLogLevel
import com.metrolist.innertubex.sabr.SabrAudioStream
import com.metrolist.innertubex.sabr.SabrBootstrap
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.IOException

/**
 * Media3 [DataSource] streaming YouTube SABR/UMP segmented audio via InnerTubeX's [SabrAudioStream]
 * over the app's shared Ktor/OkHttpClient.
 *
 * Uses a synchronized chunk buffer so playback starts as soon as the first segment arrives
 * AND ExoPlayer seeks work smoothly across the downloaded track range on Android 6.0.1+.
 */
@OptIn(UnstableApi::class)
class SabrDataSource(
    private val bootstrap: SabrBootstrap,
    private val buffer: SabrTrackBuffer,
) : BaseDataSource(/* isNetwork = */ true) {

    class Factory(
        private val bootstrap: SabrBootstrap,
    ) : DataSource.Factory {
        private val sharedBuffer = SabrTrackBuffer(bootstrap)

        override fun createDataSource(): DataSource = SabrDataSource(bootstrap, sharedBuffer)

        fun release() {
            sharedBuffer.cancelAndClear()
        }
    }

    private var uri: Uri? = null
    private var readPosition: Long = 0L
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()
    private var opened = false

    override fun open(dataSpec: DataSpec): Long {
        uri = dataSpec.uri
        transferInitializing(dataSpec)
        buffer.ensureStarted()

        readPosition = dataSpec.position.coerceAtLeast(0L)
        val total = buffer.knownLength()
        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            total != C.LENGTH_UNSET.toLong() -> (total - readPosition).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }
        opened = true
        transferStarted(dataSpec)
        return bytesRemaining
    }

    override fun read(target: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val maxRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            minOf(length.toLong(), bytesRemaining).toInt()
        }
        val read = buffer.readAt(readPosition, target, offset, maxRead)
        if (read == C.RESULT_END_OF_INPUT) return C.RESULT_END_OF_INPUT
        readPosition += read
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= read
        }
        bytesTransferred(read)
        return read
    }

    override fun getUri(): Uri? = uri

    override fun close() {
        uri = null
        if (opened) {
            opened = false
            transferEnded()
        }
    }
}

/**
 * Coordinates one background [SabrAudioStream] download per active track so multiple ExoPlayer
 * open()/seek() calls reuse already-fetched bytes cleanly without restarting the UMP stream.
 */
@OptIn(UnstableApi::class)
class SabrTrackBuffer(
    private val bootstrap: SabrBootstrap,
) {
    private val lock = Object()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var producerJob: Job? = null
    private var chunks = mutableListOf<ByteArray>()
    private var totalBufferedBytes: Long = 0L
    private var completed = false
    private var cancelled = false
    private var failure: Throwable? = null
    private val expectedLength: Long = bootstrap.contentLengthBytes?.takeIf { it > 0L } ?: C.LENGTH_UNSET.toLong()

    fun knownLength(): Long = synchronized(lock) {
        when {
            completed -> totalBufferedBytes
            expectedLength > 0L -> expectedLength
            else -> C.LENGTH_UNSET.toLong()
        }
    }

    fun ensureStarted() {
        synchronized(lock) {
            if (producerJob != null || cancelled || completed) return
            producerJob = scope.launch {
                try {
                    val stream = SabrAudioStream(
                        httpClient = SharedNetwork.ktorHttpClient,
                        bootstrap = bootstrap,
                        logger = SharedNetwork.innerTubeLogger,
                    )
                    stream.chunks().collect { chunk ->
                        val bytes = chunk.data
                        if (bytes.isEmpty()) return@collect
                        synchronized(lock) {
                            if (cancelled) throw CancellationException("SABR buffer released")
                            chunks.add(bytes)
                            totalBufferedBytes += bytes.size
                            lock.notifyAll()
                        }
                    }
                    synchronized(lock) {
                        completed = true
                        lock.notifyAll()
                    }
                } catch (_: CancellationException) {
                    synchronized(lock) {
                        completed = true
                        lock.notifyAll()
                    }
                } catch (err: Throwable) {
                    SharedNetwork.logSafe(
                        InnerTubeLogLevel.WARN,
                        "BitChordSABR",
                        "SABR stream error: ${SharedNetwork.redactForLog(err.message)}",
                    )
                    synchronized(lock) {
                        failure = err
                        completed = true
                        lock.notifyAll()
                    }
                }
            }
        }
    }

    fun readAt(position: Long, dest: ByteArray, destOffset: Int, maxLength: Int): Int {
        synchronized(lock) {
            while (position >= totalBufferedBytes && !completed && !cancelled && failure == null) {
                try {
                    lock.wait(250L)
                } catch (_: InterruptedException) {
                    Thread.currentThread().interrupt()
                    return C.RESULT_END_OF_INPUT
                }
            }
            if (cancelled) return C.RESULT_END_OF_INPUT
            if (position >= totalBufferedBytes) {
                failure?.let { throw IOException("SABR stream failed: ${SharedNetwork.redactForLog(it.message)}", it) }
                return C.RESULT_END_OF_INPUT
            }

            var cursor = 0L
            var copied = 0
            for (chunk in chunks) {
                val chunkEnd = cursor + chunk.size
                if (position + copied < chunkEnd) {
                    val insideOffset = (position + copied - cursor).toInt()
                    val available = chunk.size - insideOffset
                    val toCopy = minOf(available, maxLength - copied)
                    System.arraycopy(chunk, insideOffset, dest, destOffset + copied, toCopy)
                    copied += toCopy
                    if (copied >= maxLength) break
                }
                cursor = chunkEnd
            }
            return if (copied > 0) copied else C.RESULT_END_OF_INPUT
        }
    }

    fun cancelAndClear() {
        synchronized(lock) {
            cancelled = true
            producerJob?.cancel()
            producerJob = null
            chunks.clear()
            totalBufferedBytes = 0L
            lock.notifyAll()
        }
    }
}
