package com.bitchord.lite.data

import android.content.ContentUris
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.LruCache
import android.util.Size
import android.view.View
import android.widget.ImageView
import com.bitchord.lite.R
import com.bitchord.lite.model.Track
import java.util.concurrent.Executors

/**
 * Opt-in album art loader capped at 4 MB using RGB_565 downsampled bitmaps off the main thread.
 * Completely idle when disabled in Settings to keep RAM low on 512 MB devices.
 */
object ArtworkLoader {
    private const val MAX_CACHE_BYTES = 4 * 1024 * 1024 // 4 MB strict ceiling
    private const val THUMB_PX = 96
    private const val PLAYER_PX = 256

    private val albumArtBaseUri: Uri = Uri.parse("content://media/external/audio/albumart")
    private val executor = Executors.newSingleThreadExecutor()
    private val mainHandler = Handler(Looper.getMainLooper())

    private val cache = object : LruCache<Long, Bitmap>(MAX_CACHE_BYTES) {
        override fun sizeOf(key: Long, value: Bitmap): Int {
            return value.allocationByteCount
        }
    }

    fun clear() {
        cache.evictAll()
    }

    fun loadThumbnail(context: Context, imageView: ImageView, track: Track) {
        loadInternal(context, imageView, track, isLarge = false)
    }

    fun loadPlayerArt(context: Context, imageView: ImageView, track: Track) {
        loadInternal(context, imageView, track, isLarge = true)
    }

    private fun loadInternal(context: Context, imageView: ImageView, track: Track, isLarge: Boolean) {
        if (!AppPrefs.isAlbumArtEnabled(context)) {
            imageView.setImageDrawable(null)
            imageView.tag = null
            imageView.visibility = View.GONE
            return
        }

        imageView.visibility = View.VISIBLE
        val key = cacheKey(track.albumId, track.id, isLarge)
        imageView.tag = key

        val cached = cache.get(key)
        if (cached != null && !cached.isRecycled) {
            imageView.setImageBitmap(cached)
            return
        }

        imageView.setImageResource(R.drawable.bg_art_placeholder)

        val appContext = context.applicationContext
        val targetPx = if (isLarge) PLAYER_PX else THUMB_PX
        val albumId = track.albumId
        val contentUri = track.contentUri

        executor.execute {
            val bitmap = decodeArt(appContext, albumId, contentUri, targetPx)
            if (bitmap != null) {
                cache.put(key, bitmap)
            }
            mainHandler.post {
                if (imageView.tag == key && AppPrefs.isAlbumArtEnabled(appContext)) {
                    if (bitmap != null && !bitmap.isRecycled) {
                        imageView.setImageBitmap(bitmap)
                    } else {
                        imageView.setImageResource(R.drawable.bg_art_placeholder)
                    }
                }
            }
        }
    }

    private fun cacheKey(albumId: Long, trackId: Long, isLarge: Boolean): Long {
        val base = if (albumId > 0L) albumId else -trackId
        return (base shl 1) or (if (isLarge) 1L else 0L)
    }

    private fun decodeArt(
        context: Context,
        albumId: Long,
        contentUri: String,
        targetPx: Int
    ): Bitmap? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            try {
                val thumb = context.contentResolver.loadThumbnail(
                    Uri.parse(contentUri),
                    Size(targetPx, targetPx),
                    null
                )
                return ensureCompactConfig(thumb, targetPx)
            } catch (_: Throwable) {
                // Fall through to legacy album art URI lookup.
            }
        }

        if (albumId <= 0L) return null
        val uri = ContentUris.withAppendedId(albumArtBaseUri, albumId)

        return try {
            val bounds = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, bounds)
            }
            if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null

            val options = BitmapFactory.Options().apply {
                inSampleSize = calculateInSampleSize(bounds.outWidth, bounds.outHeight, targetPx)
                inPreferredConfig = Bitmap.Config.RGB_565
            }
            context.contentResolver.openInputStream(uri)?.use { stream ->
                BitmapFactory.decodeStream(stream, null, options)
            }
        } catch (_: OutOfMemoryError) {
            cache.evictAll()
            null
        } catch (_: Throwable) {
            null
        }
    }

    private fun ensureCompactConfig(source: Bitmap, targetPx: Int): Bitmap {
        var working = source
        if (source.width > targetPx * 2 || source.height > targetPx * 2) {
            val scale = targetPx.toFloat() / maxOf(source.width, source.height).toFloat()
            val w = (source.width * scale).toInt().coerceAtLeast(1)
            val h = (source.height * scale).toInt().coerceAtLeast(1)
            val scaled = Bitmap.createScaledBitmap(source, w, h, true)
            if (scaled !== source) {
                source.recycle()
                working = scaled
            }
        }
        return if (working.config != Bitmap.Config.RGB_565) {
            val converted = working.copy(Bitmap.Config.RGB_565, false)
            if (converted != null) {
                working.recycle()
                converted
            } else {
                working
            }
        } else {
            working
        }
    }

    private fun calculateInSampleSize(width: Int, height: Int, reqSize: Int): Int {
        var inSampleSize = 1
        val maxDim = maxOf(width, height)
        while ((maxDim / inSampleSize) >= reqSize * 2) {
            inSampleSize *= 2
        }
        return inSampleSize
    }
}
