package com.bitchord.app.data

import android.util.Base64
import com.bitchord.app.model.LyricLine
import com.bitchord.app.model.LyricsProviderId
import com.bitchord.app.model.LyricsQuery
import com.bitchord.app.model.LyricsResult
import com.bitchord.app.model.LyricsSyncType
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.Locale
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Modular interface implemented by every lyrics provider in BitChord's priority fallback chain. */
interface LyricsSource {
    val id: LyricsProviderId
    fun fetch(query: LyricsQuery): LyricsResult?
}

/** Thrown when a lyrics provider responds with HTTP 429 so UI can display a rate-limited badge. */
class LyricsRateLimitedException : RuntimeException("Rate limited (HTTP 429)")

internal object LyricsHttp {
    private const val LYRICS_UA = "BitChord/1.11.1 (Android)"

    private val client: OkHttpClient by lazy {
        SharedNetwork.okHttpClient.newBuilder()
            .connectTimeout(4_500L, TimeUnit.MILLISECONDS)
            .readTimeout(5_500L, TimeUnit.MILLISECONDS)
            .callTimeout(6_000L, TimeUnit.MILLISECONDS)
            .build()
    }

    fun getOrNull(url: String, headers: Map<String, String> = emptyMap()): String? {
        if (!HttpHelper.isSafeHttpUrl(url)) return null
        return try {
            val builder = Request.Builder()
                .url(url)
                .header("User-Agent", LYRICS_UA)
                .header("Accept", "*/*")
            headers.forEach { (k, v) -> builder.header(k, v) }
            client.newCall(builder.build()).execute().use { resp ->
                when (resp.code) {
                    in 200..299 -> resp.body.string()
                    429 -> throw LyricsRateLimitedException()
                    401, 403, 404 -> null
                    else -> null
                }
            }
        } catch (rl: LyricsRateLimitedException) {
            throw rl
        } catch (_: Throwable) {
            null
        }
    }

    fun enc(value: String): String = URLEncoder.encode(value, "UTF-8")
}

object LyricsProviders {
    val all: List<LyricsSource> = listOf(
        LrcRedSource(),
        BinimumSource(),
        BetterLyricsSource(),
        LyricsPlusSource(),
        SimpMusicSource(),
        UnisonSource(),
        KuGouSource(),
        LrcLibSource(),
        YouTubeMusicLyricsSource(),
        MegalobizSource(),
        GeniusSource(),
    )

    fun byId(id: LyricsProviderId): LyricsSource =
        all.first { it.id == id }
}

/** Built-in YouTube Music lyrics source backed by InnerTube `next` -> `browse` over SharedNetwork. */
class YouTubeMusicLyricsSource(
    private val accountProvider: () -> com.bitchord.app.model.YouTubeAccount? = { null },
) : LyricsSource {
    override val id = LyricsProviderId.YOUTUBE_MUSIC

    override fun fetch(query: LyricsQuery): LyricsResult? {
        val vid = query.videoId?.trim()?.takeIf { it.length == 11 } ?: return null
        return YouTubeMusicClient.fetchYouTubeLyrics(
            trackId = query.trackId,
            videoId = vid,
            account = accountProvider(),
        )
    }
}

/** 1. lrc.red — ISRC-aware Apple-style word-synced TTML with clickable attribution. */
class LrcRedSource : LyricsSource {
    override val id = LyricsProviderId.LRC_RED

    override fun fetch(query: LyricsQuery): LyricsResult? {
        val directIsrc = query.isrc?.trim()?.takeIf { it.length >= 10 }
        val isrcUrl = if (directIsrc != null) {
            "https://lrc.red/s/${LyricsHttp.enc(directIsrc)}.ttml"
        } else {
            discoverLrcRedUrl(query)
        } ?: return null

        val ttml = LyricsHttp.getOrNull(isrcUrl) ?: return null
        val attributionUrl = isrcUrl.removeSuffix(".ttml")
        return LyricsParser.parseTtml(
            ttmlXml = ttml,
            trackId = query.trackId,
            providerId = id,
            providerLabel = id.displayName,
            sourceUrl = attributionUrl,
        )
    }

    private fun discoverLrcRedUrl(query: LyricsQuery): String? {
        val url = "https://lyrics-api.binimum.org/?title=${LyricsHttp.enc(query.title)}" +
            "&artist=${LyricsHttp.enc(query.artist)}" +
            if (query.durationSec > 0) "&duration=${query.durationSec}" else ""
        val raw = LyricsHttp.getOrNull(url) ?: return null
        val results = runCatching { JSONObject(raw).optJSONArray("results") }.getOrNull() ?: return null
        val best = pickBestBinimumEntry(results, query) ?: return null
        val lyricsUrl = best.optString("lyricsUrl")
        return lyricsUrl.takeIf { it.contains("lrc.red/", ignoreCase = true) }
            ?: best.optString("isrc").takeIf { it.length >= 10 }?.let { "https://lrc.red/s/$it.ttml" }
    }
}

/** 2. BiniLyrics / Binimum — Apple Music-style word-synced TTML index. */
class BinimumSource : LyricsSource {
    override val id = LyricsProviderId.BINIMUM

    override fun fetch(query: LyricsQuery): LyricsResult? {
        val url = "https://lyrics-api.binimum.org/?title=${LyricsHttp.enc(query.title)}" +
            "&artist=${LyricsHttp.enc(query.artist)}" +
            if (query.durationSec > 0) "&duration=${query.durationSec}" else ""
        val raw = LyricsHttp.getOrNull(url) ?: return null
        val results = runCatching { JSONObject(raw).optJSONArray("results") }.getOrNull() ?: return null
        val best = pickBestBinimumEntry(results, query) ?: return null
        val lyricsUrl = best.optString("lyricsUrl").takeIf { it.startsWith("http") } ?: return null
        val body = LyricsHttp.getOrNull(lyricsUrl) ?: return null
        val attributionUrl = lyricsUrl.removeSuffix(".ttml").takeIf { it.contains("lrc.red") }
        return if (body.contains("<tt")) {
            LyricsParser.parseTtml(
                ttmlXml = body,
                trackId = query.trackId,
                providerId = id,
                providerLabel = if (attributionUrl != null) "BiniLyrics · lrc.red" else id.displayName,
                sourceUrl = attributionUrl ?: lyricsUrl,
            )
        } else {
            LyricsParser.parseLrc(
                rawLrc = body,
                trackId = query.trackId,
                providerId = id,
                providerLabel = id.displayName,
                sourceUrl = lyricsUrl,
            )
        }
    }
}

/** 3. BetterLyrics — word-synced TTML/LRC lookup (gracefully skips 401/403/429). */
class BetterLyricsSource : LyricsSource {
    override val id = LyricsProviderId.BETTER_LYRICS

    override fun fetch(query: LyricsQuery): LyricsResult? {
        val durPart = if (query.durationSec > 0) "&d=${query.durationSec}" else ""
        val albumPart = if (query.album.isNotBlank()) "&al=${LyricsHttp.enc(query.album)}" else ""
        val url = "https://api.betterlyrics.org/getLyrics?s=${LyricsHttp.enc(query.title)}" +
            "&a=${LyricsHttp.enc(query.artist)}$durPart$albumPart"
        val raw = LyricsHttp.getOrNull(url) ?: return null
        val obj = runCatching { JSONObject(raw) }.getOrNull() ?: return null
        val ttml = obj.optString("ttml")
        if (ttml.isNotBlank() && ttml.contains("<tt")) {
            LyricsParser.parseTtml(ttml, query.trackId, id, id.displayName)?.let { return it }
        }
        val lrc = obj.optString("lrc").ifBlank { obj.optString("syncedLyrics") }
        if (lrc.isNotBlank()) {
            LyricsParser.parseLrc(lrc, query.trackId, id, id.displayName)?.let { return it }
        }
        return null
    }
}

/** 4. LyricsPlus — word/line-synced lyrics with mirror fallback. */
class LyricsPlusSource : LyricsSource {
    override val id = LyricsProviderId.LYRICS_PLUS

    private val mirrors = listOf(
        "https://lyricsplus.binimum.org/v2/lyrics/get",
        "https://lyrics-plus-backend.vercel.app/v2/lyrics/get",
    )

    override fun fetch(query: LyricsQuery): LyricsResult? {
        val qs = buildString {
            append("?title=").append(LyricsHttp.enc(query.title))
            append("&artist=").append(LyricsHttp.enc(query.artist))
            if (query.durationSec > 0) append("&duration=").append(query.durationSec)
            if (query.album.isNotBlank()) append("&album=").append(LyricsHttp.enc(query.album))
        }
        for (base in mirrors) {
            val raw = LyricsHttp.getOrNull("$base$qs") ?: continue
            LyricsParser.parseLyricsPlusJson(raw, query.trackId, id, id.displayName)?.let { return it }
        }
        return null
    }
}

/** 5. SimpMusic — videoId lookup with metadata search fallback. */
class SimpMusicSource : LyricsSource {
    override val id = LyricsProviderId.SIMP_MUSIC

    override fun fetch(query: LyricsQuery): LyricsResult? {
        val vid = query.videoId?.takeIf { it.isNotBlank() }
        if (vid != null) {
            LyricsHttp.getOrNull("https://api-lyrics.simpmusic.org/v1/${LyricsHttp.enc(vid)}")?.let { raw ->
                parsePayload(raw, query)?.let { return it }
            }
        }
        val searchQ = listOf(query.title, query.artist).filter { it.isNotBlank() }.joinToString(" ")
        if (searchQ.isNotBlank()) {
            LyricsHttp.getOrNull("https://api-lyrics.simpmusic.org/v1/search?q=${LyricsHttp.enc(searchQ)}")?.let { raw ->
                parsePayload(raw, query)?.let { return it }
            }
        }
        return null
    }

    private fun parsePayload(raw: String, query: LyricsQuery): LyricsResult? {
        val trimmed = raw.trim()
        val obj = if (trimmed.startsWith("[")) {
            val arr = runCatching { JSONArray(trimmed) }.getOrNull() ?: return null
            if (arr.length() == 0) return null else arr.optJSONObject(0)
        } else {
            val root = runCatching { JSONObject(trimmed) }.getOrNull() ?: return null
            val data = root.opt("data")
            when (data) {
                is JSONArray -> data.optJSONObject(0)
                is JSONObject -> data
                else -> root
            }
        } ?: return null

        val synced = obj.optString("syncedLyrics").ifBlank { obj.optString("lrc") }
        if (synced.isNotBlank()) {
            LyricsParser.parseLrc(synced, query.trackId, id, id.displayName)?.let { return it }
        }
        val rich = obj.optString("richSyncLyrics")
        if (rich.isNotBlank()) {
            LyricsParser.parseLrc(rich, query.trackId, id, id.displayName)?.let { return it }
        }
        val plain = obj.optString("plainLyrics").ifBlank { obj.optString("lyrics") }
        return if (plain.isNotBlank()) {
            LyricsParser.parsePlainText(plain, query.trackId, id, id.displayName)
        } else {
            null
        }
    }
}

/** 6. Unison — community TTML/LRC lookup by videoId / metadata; preserves submitter attribution. */
class UnisonSource : LyricsSource {
    override val id = LyricsProviderId.UNISON

    override fun fetch(query: LyricsQuery): LyricsResult? {
        val candidates = buildList {
            query.videoId?.takeIf { it.isNotBlank() }?.let { vid ->
                add("https://unison.betterlyrics.org/api/lyrics?videoId=${LyricsHttp.enc(vid)}")
            }
            add(
                "https://unison.betterlyrics.org/api/lyrics?title=${LyricsHttp.enc(query.title)}" +
                    "&artist=${LyricsHttp.enc(query.artist)}" +
                    if (query.durationSec > 0) "&duration=${query.durationSec}" else "",
            )
        }
        for (url in candidates) {
            val raw = LyricsHttp.getOrNull(url, mapOf("Accept" to "application/json")) ?: continue
            val trimmed = raw.trim()
            if (!trimmed.startsWith("{")) continue // Ignore SPA HTML shell
            val obj = runCatching { JSONObject(trimmed) }.getOrNull() ?: continue
            val submitter = obj.optString("submitter")
                .ifBlank { obj.optString("contributor") }
                .ifBlank { obj.optString("author") }
                .takeIf { it.isNotBlank() }
            val sourceUrl = obj.optString("sourceUrl").takeIf { it.startsWith("http") }
            val ttml = obj.optString("ttml")
            if (ttml.isNotBlank() && ttml.contains("<tt")) {
                LyricsParser.parseTtml(ttml, query.trackId, id, id.displayName, sourceUrl, submitter)?.let { return it }
            }
            val lrc = obj.optString("lrc").ifBlank { obj.optString("syncedLyrics") }
            if (lrc.isNotBlank()) {
                LyricsParser.parseLrc(lrc, query.trackId, id, id.displayName, sourceUrl, submitter)?.let { return it }
            }
        }
        return null
    }
}

/** 7. KuGou — search + krcs search + base64 LRC decode. */
class KuGouSource : LyricsSource {
    override val id = LyricsProviderId.KUGOU

    override fun fetch(query: LyricsQuery): LyricsResult? {
        val keyword = listOf(query.artist, query.title).filter { it.isNotBlank() }.joinToString(" ")
        if (keyword.isBlank()) return null
        val searchRaw = LyricsHttp.getOrNull(
            "https://mobileservice.kugou.com/api/v3/search/song?format=json&keyword=${LyricsHttp.enc(keyword)}&page=1&pagesize=5",
        ) ?: return null
        val infoArr = runCatching {
            JSONObject(searchRaw).optJSONObject("data")?.optJSONArray("info")
        }.getOrNull() ?: return null
        if (infoArr.length() == 0) return null

        val targetDur = query.durationSec
        var bestSong: JSONObject? = null
        var bestDiff = Int.MAX_VALUE
        for (i in 0 until infoArr.length()) {
            val item = infoArr.optJSONObject(i) ?: continue
            val d = item.optInt("duration", 0)
            val diff = if (targetDur > 0 && d > 0) abs(targetDur - d) else 0
            if (diff < bestDiff) {
                bestDiff = diff
                bestSong = item
            }
        }
        val song = bestSong ?: return null
        val hash = song.optString("hash").takeIf { it.isNotBlank() } ?: return null
        val durMs = (song.optInt("duration", query.durationSec) * 1000).coerceAtLeast(0)

        val candRaw = LyricsHttp.getOrNull(
            "https://krcs.kugou.com/search?ver=1&man=yes&client=mobi&keyword=${LyricsHttp.enc(keyword)}&duration=$durMs&hash=${LyricsHttp.enc(hash)}",
        ) ?: return null
        val candidates = runCatching { JSONObject(candRaw).optJSONArray("candidates") }.getOrNull() ?: return null
        if (candidates.length() == 0) return null
        val cand = candidates.optJSONObject(0) ?: return null
        val cid = cand.optString("id")
        val accessKey = cand.optString("accesskey")
        if (cid.isBlank() || accessKey.isBlank()) return null

        val dlRaw = LyricsHttp.getOrNull(
            "https://krcs.kugou.com/download?ver=1&client=pc&id=${LyricsHttp.enc(cid)}&accesskey=${LyricsHttp.enc(accessKey)}&fmt=lrc&charset=utf8",
        ) ?: return null
        val b64 = runCatching { JSONObject(dlRaw).optString("content") }.getOrNull()?.takeIf { it.isNotBlank() } ?: return null
        val decoded = runCatching {
            String(Base64.decode(b64, Base64.DEFAULT), Charsets.UTF_8)
        }.getOrNull() ?: return null
        return LyricsParser.parseLrc(decoded, query.trackId, id, id.displayName)
    }
}

/** 8. LRCLIB — `/api/get` with `/api/search` fallback; supports synced, plain & instrumental. */
class LrcLibSource : LyricsSource {
    override val id = LyricsProviderId.LRCLIB

    override fun fetch(query: LyricsQuery): LyricsResult? {
        val getUrl = buildString {
            append("https://lrclib.net/api/get?track_name=").append(LyricsHttp.enc(query.title))
            append("&artist_name=").append(LyricsHttp.enc(query.artist))
            if (query.album.isNotBlank()) append("&album_name=").append(LyricsHttp.enc(query.album))
            if (query.durationSec > 0) append("&duration=").append(query.durationSec)
        }
        LyricsHttp.getOrNull(getUrl)?.let { raw ->
            runCatching { JSONObject(raw) }.getOrNull()?.let { obj ->
                parseEntry(obj, query)?.let { return it }
            }
        }

        // Fallback search for duration/album mismatches
        val searchUrl = "https://lrclib.net/api/search?track_name=${LyricsHttp.enc(query.title)}" +
            "&artist_name=${LyricsHttp.enc(query.artist)}"
        val arrRaw = LyricsHttp.getOrNull(searchUrl) ?: return null
        val arr = runCatching { JSONArray(arrRaw) }.getOrNull() ?: return null
        var bestPlain: LyricsResult? = null
        var bestSynced: JSONObject? = null
        var bestDiff = Int.MAX_VALUE
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            if (item.optString("syncedLyrics").isNotBlank()) {
                val dur = item.optDouble("duration", 0.0).toInt()
                val diff = if (query.durationSec > 0 && dur > 0) abs(query.durationSec - dur) else 0
                if (diff < bestDiff) {
                    bestDiff = diff
                    bestSynced = item
                }
            } else if (bestPlain == null) {
                bestPlain = parseEntry(item, query)
            }
        }
        return bestSynced?.let { parseEntry(it, query) } ?: bestPlain
    }

    private fun parseEntry(obj: JSONObject, query: LyricsQuery): LyricsResult? {
        if (obj.optBoolean("instrumental", false)) {
            return LyricsResult(
                trackId = query.trackId,
                syncType = LyricsSyncType.INSTRUMENTAL,
                lines = emptyList(),
                providerId = id,
                providerLabel = id.displayName,
                isInstrumental = true,
            )
        }
        val synced = obj.optString("syncedLyrics")
        if (synced.isNotBlank() && synced != "null") {
            LyricsParser.parseLrc(synced, query.trackId, id, id.displayName)?.let { return it }
        }
        val plain = obj.optString("plainLyrics")
        if (plain.isNotBlank() && plain != "null") {
            return LyricsParser.parsePlainText(plain, query.trackId, id, id.displayName)
        }
        return null
    }
}

/** 9. Megalobiz — lower-priority community LRC fallback (fails fast if blocked). */
class MegalobizSource : LyricsSource {
    override val id = LyricsProviderId.MEGALOBIZ

    override fun fetch(query: LyricsQuery): LyricsResult? {
        val q = listOf(query.artist, query.title).filter { it.isNotBlank() }.joinToString(" ")
        if (q.isBlank()) return null
        val html = LyricsHttp.getOrNull("https://www.megalobiz.com/search/all?qry=${LyricsHttp.enc(q)}") ?: return null
        val href = Regex("""href="(/lrc/maker/[^"]+)"""").find(html)?.groupValues?.getOrNull(1) ?: return null
        val page = LyricsHttp.getOrNull("https://www.megalobiz.com$href") ?: return null
        val rawBlock = Regex("""<span id="lrc_\d+_lyrics"[^>]*>([\s\S]*?)</span>""")
            .find(page)?.groupValues?.getOrNull(1) ?: return null
        val cleaned = rawBlock.replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
            .replace(Regex("""<[^>]+>"""), "")
        return LyricsParser.parseLrc(
            rawLrc = LyricsParser.decodeEntities(cleaned),
            trackId = query.trackId,
            providerId = id,
            providerLabel = id.displayName,
            sourceUrl = "https://www.megalobiz.com$href",
        )
    }
}

/** 10. Genius — plain-text fallback when no synced lyrics match (fails fast if blocked). */
class GeniusSource : LyricsSource {
    override val id = LyricsProviderId.GENIUS

    override fun fetch(query: LyricsQuery): LyricsResult? {
        val q = listOf(query.title, query.artist).filter { it.isNotBlank() }.joinToString(" ")
        if (q.isBlank()) return null
        val raw = LyricsHttp.getOrNull("https://genius.com/api/search/multi?q=${LyricsHttp.enc(q)}") ?: return null
        val sections = runCatching {
            JSONObject(raw).optJSONObject("response")?.optJSONArray("sections")
        }.getOrNull() ?: return null
        var songUrl: String? = null
        for (i in 0 until sections.length()) {
            val sec = sections.optJSONObject(i) ?: continue
            if (sec.optString("type") != "song") continue
            val hits = sec.optJSONArray("hits") ?: continue
            if (hits.length() > 0) {
                songUrl = hits.optJSONObject(0)?.optJSONObject("result")?.optString("url")
                    ?.takeIf { it.startsWith("https://genius.com/") }
                break
            }
        }
        val page = songUrl?.let { LyricsHttp.getOrNull(it) } ?: return null
        val containers = Regex("""data-lyrics-container="true"[^>]*>([\s\S]*?)</div>""")
            .findAll(page)
            .map { match ->
                match.groupValues[1]
                    .replace(Regex("""<br\s*/?>""", RegexOption.IGNORE_CASE), "\n")
                    .replace(Regex("""<[^>]+>"""), "")
            }
            .joinToString("\n")
        val cleaned = LyricsParser.decodeEntities(containers).trim()
        return if (cleaned.isNotBlank()) {
            LyricsParser.parsePlainText(cleaned, query.trackId, id, id.displayName, sourceUrl = songUrl)
        } else {
            null
        }
    }
}

/** Lightweight on-demand line translator preserving original timestamps and lines. */
object LyricsTranslator {
    fun translateLines(lines: List<LyricLine>, targetLang: String = Locale.getDefault().language.ifBlank { "en" }): List<LyricLine>? {
        if (lines.isEmpty()) return lines
        val joined = lines.joinToString("\n") { it.text }
        val url = "https://translate.googleapis.com/translate_a/single?client=gtx&sl=auto&tl=" +
            "${LyricsHttp.enc(targetLang)}&dt=t&q=${LyricsHttp.enc(joined)}"
        val raw = LyricsHttp.getOrNull(url) ?: return null
        return runCatching {
            val root = JSONArray(raw)
            val segments = root.optJSONArray(0) ?: return null
            val translatedFull = buildString {
                for (i in 0 until segments.length()) {
                    val seg = segments.optJSONArray(i) ?: continue
                    append(seg.optString(0))
                }
            }
            val translatedLines = translatedFull.lines()
            if (translatedLines.size != lines.size) {
                lines.mapIndexed { idx, line ->
                    val t = translatedLines.getOrNull(idx)?.trim()
                    line.copy(translation = t?.takeIf { it.isNotBlank() && !it.equals(line.text, ignoreCase = true) })
                }
            } else {
                lines.mapIndexed { idx, line ->
                    val t = translatedLines[idx].trim()
                    line.copy(translation = t.takeIf { it.isNotBlank() && !it.equals(line.text, ignoreCase = true) })
                }
            }
        }.getOrNull()
    }
}

private fun pickBestBinimumEntry(results: JSONArray, query: LyricsQuery): JSONObject? {
    val normTitle = LyricsParser.normalizeTrackTitle(query.title).lowercase(Locale.ROOT)
    val normArtist = LyricsParser.normalizeArtistName(query.artist).lowercase(Locale.ROOT)
    var best: JSONObject? = null
    var bestScore = Int.MIN_VALUE
    for (i in 0 until results.length()) {
        val item = results.optJSONObject(i) ?: continue
        val t = item.optString("track_name").lowercase(Locale.ROOT)
        val a = item.optString("artist_name").lowercase(Locale.ROOT)
        val d = item.optInt("duration", 0)
        var score = 0
        if (t == normTitle) score += 50 else if (normTitle.isNotBlank() && (t.contains(normTitle) || normTitle.contains(t))) score += 25
        if (normArtist.isNotBlank() && (a.contains(normArtist) || normArtist.contains(a))) score += 40
        if (item.optString("timing_type").equals("word", ignoreCase = true)) score += 15
        if (query.durationSec > 0 && d > 0) {
            val diff = abs(query.durationSec - d)
            score += when {
                diff <= 3 -> 20
                diff <= 8 -> 10
                diff <= 15 -> 0
                else -> -30
            }
        }
        if (score > bestScore) {
            bestScore = score
            best = item
        }
    }
    return best
}
