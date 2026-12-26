package com.bitchord.app.data

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import androidx.core.net.toUri
import android.util.LruCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * Low-RAM artwork loader supporting both embedded local audio art and remote HTTPS thumbnails.
 * Uses RGB_565 decoding and a strict 4 MB LRU cache for Android 5.0-6.0.1+ devices.
 */
object ArtworkLoader {
    private const val MAX_CACHE_BYTES = 4 * 1024 * 1024
    private const val MAX_FAILED_KEYS = 200
    private val failedKeys = LinkedHashSet<String>()

    private val cache = object : LruCache<String, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    private fun bucketFor(targetPx: Int): Int = if (targetPx <= 160) 160 else 512

    private fun cacheKey(base: String, targetPx: Int): String = "$base#${bucketFor(targetPx)}"

    private fun markFailed(base: String) {
        synchronized(failedKeys) {
            failedKeys.remove(base)
            failedKeys.add(base)
            while (failedKeys.size > MAX_FAILED_KEYS) {
                val it = failedKeys.iterator()
                if (it.hasNext()) {
                    it.next()
                    it.remove()
                }
            }
        }
    }

    fun getCached(key: String?, targetPx: Int = 256): Bitmap? {
        if (key.isNullOrBlank()) return null
        val exact = cache.get(cacheKey(key, targetPx))
        if (exact != null) return exact
        return if (bucketFor(targetPx) == 160) cache.get(cacheKey(key, 512)) else null
    }

    fun clearMemoryCache() {
        cache.evictAll()
        synchronized(failedKeys) { failedKeys.clear() }
    }

    suspend fun load(
        context: Context,
        localUriString: String?,
        artworkUrl: String? = null,
        targetPx: Int = 256,
    ): Bitmap? {
        val baseKey = if (!artworkUrl.isNullOrBlank()) artworkUrl else localUriString
        if (baseKey.isNullOrBlank()) return null
        val key = cacheKey(baseKey, targetPx)

        getCached(baseKey, targetPx)?.let { return it }
        synchronized(failedKeys) {
            if (baseKey in failedKeys) return null
        }

        return withContext(Dispatchers.IO) {
            getCached(baseKey, targetPx)?.let { return@withContext it }
            val bytes = if (!artworkUrl.isNullOrBlank() && HttpHelper.isSafeHttpUrl(artworkUrl)) {
                downloadImageBytes(artworkUrl)
            } else if (!localUriString.isNullOrBlank()) {
                extractEmbeddedBytes(context, localUriString)
            } else {
                null
            }

            if (bytes == null || bytes.isEmpty()) {
                markFailed(baseKey)
                return@withContext null
            }

            val bmp = decodeScaledRgb565(bytes, bucketFor(targetPx))
            if (bmp != null) {
                cache.put(key, bmp)
            } else {
                markFailed(baseKey)
            }
            bmp
        }
    }

    private fun extractEmbeddedBytes(context: Context, uriString: String): ByteArray? {
        var retriever: MediaMetadataRetriever? = null
        return try {
            retriever = MediaMetadataRetriever()
            retriever.setDataSource(context, uriString.toUri())
            retriever.embeddedPicture
        } catch (_: Exception) {
            null
        } finally {
            try {
                retriever?.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun downloadImageBytes(url: String): ByteArray? = HttpHelper.getBytes(url)

    private fun decodeScaledRgb565(bytes: ByteArray, targetPx: Int): Bitmap? {
        return try {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            var sampleSize = 1
            while (bounds.outWidth / sampleSize > targetPx * 2 ||
                bounds.outHeight / sampleSize > targetPx * 2
            ) {
                sampleSize *= 2
            }
            val opts = BitmapFactory.Options().apply {
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, opts)
        } catch (_: Exception) {
            null
        }
    }
}
