package com.bitchord.app.data

import android.content.Context
import com.bitchord.app.model.LyricLine
import com.bitchord.app.model.LyricSyllable
import com.bitchord.app.model.LyricsProviderId
import com.bitchord.app.model.LyricsQuery
import com.bitchord.app.model.LyricsResult
import com.bitchord.app.model.LyricsSettings
import com.bitchord.app.model.LyricsSyncType
import com.bitchord.app.model.Track
import com.bitchord.app.model.TrackSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

sealed class SingleProviderFetchResult {
    data class Success(val result: LyricsResult, val fromCache: Boolean) : SingleProviderFetchResult()
    data class Empty(val providerId: LyricsProviderId) : SingleProviderFetchResult()
    data class RateLimited(val providerId: LyricsProviderId) : SingleProviderFetchResult()
    data class Failed(val providerId: LyricsProviderId, val message: String) : SingleProviderFetchResult()
}

/**
 * Coordinates BitChord's priority-ordered lyrics lookup with:
 * - Strict master-toggle gating (zero network calls when disabled)
 * - Track metadata normalization before querying providers
 * - Bounded per-provider execution & instant cancellation on song switch
 * - Word-synced > line-synced > plain priority refinement
 * - Atomic per-track disk cache (up to 120 tracks) + bounded (trackId, providerId) LRU (40 entries).
 */
class LyricsRepository(
    context: Context,
    private val providers: List<LyricsSource> = LyricsProviders.all,
) {
    private val cacheFile = File(context.filesDir, "lyrics_cache.json")
    private val memoryCache = LinkedHashMap<String, LyricsResult>(32, 0.75f, true)
    private val providerCache = LinkedHashMap<String, LyricsResult>(24, 0.75f, true)
    private var cacheLoaded = false

    fun clearCache() {
        synchronized(memoryCache) {
            memoryCache.clear()
            providerCache.clear()
            runCatching { if (cacheFile.exists()) cacheFile.delete() }
        }
    }

    fun getCached(trackId: String): LyricsResult? {
        synchronized(memoryCache) {
            ensureCacheLoadedLocked()
            return memoryCache[trackId]
        }
    }

    fun getCachedForProvider(trackId: String, providerId: LyricsProviderId): LyricsResult? {
        synchronized(memoryCache) {
            val direct = providerCache[providerCacheKey(trackId, providerId)]
            if (direct != null) return direct
            ensureCacheLoadedLocked()
            val winner = memoryCache[trackId]
            return if (winner != null && winner.providerId == providerId) winner else null
        }
    }

    private fun saveProviderCached(trackId: String, result: LyricsResult) {
        synchronized(memoryCache) {
            providerCache[providerCacheKey(trackId, result.providerId)] = result
            while (providerCache.size > MAX_PROVIDER_CACHE_ENTRIES) {
                val oldestKey = providerCache.entries.firstOrNull()?.key ?: break
                providerCache.remove(oldestKey)
            }
        }
    }

    private fun providerCacheKey(trackId: String, providerId: LyricsProviderId): String =
        "$trackId::${providerId.name}"

    suspend fun fetchFromProvider(
        track: Track,
        providerId: LyricsProviderId,
        forceRefresh: Boolean = false,
    ): SingleProviderFetchResult {
        if (!forceRefresh) {
            getCachedForProvider(track.id, providerId)?.let {
                return SingleProviderFetchResult.Success(it, fromCache = true)
            }
        }
        val source = providers.firstOrNull { it.id == providerId }
            ?: return SingleProviderFetchResult.Empty(providerId)
        val query = buildQuery(track)
        if (providerId == LyricsProviderId.YOUTUBE_MUSIC && query.videoId.isNullOrBlank()) {
            return SingleProviderFetchResult.Empty(providerId)
        }
        currentCoroutineContext().ensureActive()
        return try {
            val fetched = source.fetch(query)
            if (fetched == null) {
                SingleProviderFetchResult.Empty(providerId)
            } else {
                saveProviderCached(track.id, fetched)
                SingleProviderFetchResult.Success(fetched, fromCache = false)
            }
        } catch (ce: CancellationException) {
            throw ce
        } catch (_: LyricsRateLimitedException) {
            SingleProviderFetchResult.RateLimited(providerId)
        } catch (t: Throwable) {
            SingleProviderFetchResult.Failed(providerId, t.message ?: "Request failed")
        }
    }

    suspend fun fetchLyrics(
        track: Track,
        settings: LyricsSettings,
        forceRefresh: Boolean = false,
        onAttemptStatus: ((LyricsProviderId, com.bitchord.app.model.LyricsAttemptStatus) -> Unit)? = null,
    ): LyricsResult? {
        if (!settings.enabled) return null

        if (!forceRefresh) {
            getCached(track.id)?.let { cached ->
                saveProviderCached(track.id, cached)
                onAttemptStatus?.invoke(cached.providerId, statusForResult(cached))
                return cached
            }
        }

        val query = buildQuery(track)
        val enabledOrdered = settings.providers
            .filter { it.enabled }
            .mapNotNull { cfg -> providers.firstOrNull { it.id == cfg.id } }
        if (enabledOrdered.isEmpty()) return null

        var bestLineSynced: LyricsResult? = null
        var bestPlain: LyricsResult? = null
        var instrumentalHit: LyricsResult? = null

        for (source in enabledOrdered) {
            currentCoroutineContext().ensureActive()
            var failureReported = false
            val candidate = try {
                source.fetch(query)
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: LyricsRateLimitedException) {
                failureReported = true
                onAttemptStatus?.invoke(source.id, com.bitchord.app.model.LyricsAttemptStatus.RATE_LIMITED)
                null
            } catch (_: Throwable) {
                failureReported = true
                onAttemptStatus?.invoke(source.id, com.bitchord.app.model.LyricsAttemptStatus.ERROR)
                null
            }
            if (candidate == null) {
                if (!failureReported) {
                    onAttemptStatus?.invoke(source.id, com.bitchord.app.model.LyricsAttemptStatus.NO_MATCH)
                }
                continue
            }

            saveProviderCached(track.id, candidate)
            onAttemptStatus?.invoke(source.id, statusForResult(candidate))

            when (candidate.syncType) {
                LyricsSyncType.WORD_SYNCED -> {
                    saveCached(track.id, candidate)
                    return candidate
                }
                LyricsSyncType.LINE_SYNCED -> {
                    if (bestLineSynced == null) bestLineSynced = candidate
                }
                LyricsSyncType.PLAIN -> {
                    if (bestPlain == null) bestPlain = candidate
                }
                LyricsSyncType.INSTRUMENTAL -> {
                    if (instrumentalHit == null) instrumentalHit = candidate
                }
            }

            // If we already have line-synced lyrics from a high-priority provider,
            // keep looking briefly only through remaining word-synced-capable sources (top 4).
            if (bestLineSynced != null && source.id !in WORD_SYNC_CAPABLE_IDS) {
                break
            }
        }

        val winner = bestLineSynced ?: instrumentalHit ?: bestPlain
        if (winner != null) {
            saveCached(track.id, winner)
        }
        return winner
    }

    private fun buildQuery(track: Track): LyricsQuery {
        val cleanTitle = LyricsParser.normalizeTrackTitle(track.title)
        val cleanArtist = LyricsParser.normalizeArtistName(track.artist)
        val videoId = if (track.source == TrackSource.YOUTUBE_MUSIC) {
            (track.sourceId ?: track.uriString).takeIf { it.length == 11 }
        } else {
            null
        }
        return LyricsQuery(
            trackId = track.id,
            title = cleanTitle.ifBlank { track.title.trim() },
            artist = cleanArtist.ifBlank { track.artist.trim() },
            album = track.album.takeIf { !it.equals("YouTube Music", ignoreCase = true) && !it.equals("Music", ignoreCase = true) }.orEmpty(),
            durationSec = (track.durationMs / 1000L).toInt().coerceAtLeast(0),
            videoId = videoId,
        )
    }

    private fun saveCached(trackId: String, result: LyricsResult) {
        synchronized(memoryCache) {
            ensureCacheLoadedLocked()
            memoryCache[trackId] = result
            while (memoryCache.size > MAX_CACHE_ENTRIES) {
                val oldestKey = memoryCache.entries.firstOrNull()?.key ?: break
                memoryCache.remove(oldestKey)
            }
            persistCacheLocked()
        }
    }

    private fun ensureCacheLoadedLocked() {
        if (cacheLoaded) return
        cacheLoaded = true
        if (!cacheFile.exists()) return
        runCatching {
            val root = JSONObject(cacheFile.readText(Charsets.UTF_8))
            val keys = root.keys()
            while (keys.hasNext()) {
                val key = keys.next()
                val obj = root.optJSONObject(key) ?: continue
                deserializeResult(key, obj)?.let { memoryCache[key] = it }
            }
        }
    }

    private fun persistCacheLocked() {
        runCatching {
            val root = JSONObject()
            memoryCache.forEach { (k, v) ->
                root.put(k, serializeResult(v))
            }
            val tmp = File(cacheFile.parentFile, "${cacheFile.name}.tmp")
            tmp.writeText(root.toString(), Charsets.UTF_8)
            tmp.renameTo(cacheFile)
        }
    }

    private fun serializeResult(r: LyricsResult): JSONObject {
        val linesArr = JSONArray()
        r.lines.forEach { line ->
            val sylArr = JSONArray()
            line.syllables.forEach { s ->
                sylArr.put(
                    JSONObject()
                        .put("t", s.text)
                        .put("s", s.startMs)
                        .put("e", s.endMs),
                )
            }
            linesArr.put(
                JSONObject()
                    .put("t", line.text)
                    .put("s", line.startMs)
                    .put("e", line.endMs)
                    .put("bg", line.isBackground)
                    .put("ag", line.agent ?: "")
                    .put("rtl", line.isRtl)
                    .put("sy", sylArr),
            )
        }
        return JSONObject()
            .put("sync", r.syncType.name)
            .put("pid", r.providerId.name)
            .put("label", r.providerLabel)
            .put("url", r.sourceUrl ?: "")
            .put("sub", r.submitter ?: "")
            .put("inst", r.isInstrumental)
            .put("rtl", r.isRtl)
            .put("lines", linesArr)
    }

    private fun deserializeResult(trackId: String, obj: JSONObject): LyricsResult? {
        val syncType = runCatching { LyricsSyncType.valueOf(obj.optString("sync")) }.getOrNull() ?: return null
        val pid = runCatching { LyricsProviderId.valueOf(obj.optString("pid")) }.getOrNull() ?: return null
        val linesArr = obj.optJSONArray("lines") ?: JSONArray()
        val lines = buildList(linesArr.length()) {
            for (i in 0 until linesArr.length()) {
                val lo = linesArr.optJSONObject(i) ?: continue
                val syArr = lo.optJSONArray("sy") ?: JSONArray()
                val syList = buildList(syArr.length()) {
                    for (j in 0 until syArr.length()) {
                        val so = syArr.optJSONObject(j) ?: continue
                        add(LyricSyllable(so.optString("t"), so.optLong("s"), so.optLong("e")))
                    }
                }
                add(
                    LyricLine(
                        text = lo.optString("t"),
                        startMs = lo.optLong("s"),
                        endMs = lo.optLong("e"),
                        syllables = syList,
                        isBackground = lo.optBoolean("bg", false),
                        agent = lo.optString("ag").takeIf { it.isNotBlank() },
                        isRtl = lo.optBoolean("rtl", false),
                    ),
                )
            }
        }
        return LyricsResult(
            trackId = trackId,
            syncType = syncType,
            lines = lines,
            providerId = pid,
            providerLabel = obj.optString("label", pid.displayName),
            sourceUrl = obj.optString("url").takeIf { it.isNotBlank() },
            submitter = obj.optString("sub").takeIf { it.isNotBlank() },
            isInstrumental = obj.optBoolean("inst", false),
            isRtl = obj.optBoolean("rtl", false),
        )
    }

    private fun statusForResult(result: LyricsResult): com.bitchord.app.model.LyricsAttemptStatus {
        if (result.isInstrumental) return com.bitchord.app.model.LyricsAttemptStatus.INSTRUMENTAL
        return when (result.syncType) {
            LyricsSyncType.WORD_SYNCED -> com.bitchord.app.model.LyricsAttemptStatus.WORD_SYNCED
            LyricsSyncType.LINE_SYNCED -> com.bitchord.app.model.LyricsAttemptStatus.LINE_SYNCED
            LyricsSyncType.PLAIN -> com.bitchord.app.model.LyricsAttemptStatus.PLAIN
            LyricsSyncType.INSTRUMENTAL -> com.bitchord.app.model.LyricsAttemptStatus.INSTRUMENTAL
        }
    }

    companion object {
        private const val MAX_CACHE_ENTRIES = 120
        private const val MAX_PROVIDER_CACHE_ENTRIES = 40
        private val WORD_SYNC_CAPABLE_IDS = setOf(
            LyricsProviderId.LRC_RED,
            LyricsProviderId.BINIMUM,
            LyricsProviderId.BETTER_LYRICS,
            LyricsProviderId.LYRICS_PLUS,
            LyricsProviderId.UNISON,
        )
    }
}
