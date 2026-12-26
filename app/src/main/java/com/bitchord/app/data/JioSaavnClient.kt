package com.bitchord.app.data

import android.util.Base64
import com.bitchord.app.model.ResolvedStream
import com.bitchord.app.model.Track
import com.bitchord.app.model.TrackSource
import org.json.JSONObject
import java.net.URLEncoder
import javax.crypto.Cipher
import javax.crypto.spec.SecretKeySpec

/**
 * Real built-in JioSaavn addon using JioSaavn's public search API and DES-ECB URL decryption.
 * Returns direct AAC/MP4 CDN streams (96 / 160 / 320 kbps) playable natively on Android 5.0-6.0.1+.
 */
object JioSaavnClient {
    private const val API_BASE = "https://www.jiosaavn.com/api.php"
    private const val DES_KEY = "38346591"

    fun searchSongs(query: String, qualityKbps: Int = 320): List<Track> {
        val trimmed = query.trim()
        if (trimmed.isEmpty()) return emptyList()
        val encoded = URLEncoder.encode(trimmed, "UTF-8")
        val url = "$API_BASE?__call=search.getResults&_format=json&_marker=0&api_version=4&ctx=web6dot0&q=$encoded&p=1&n=20"
        val response = JSONObject(
            HttpHelper.get(
                url,
                mapOf(
                    "Referer" to "https://www.jiosaavn.com/",
                    "Accept-Language" to "en-US,en;q=0.9",
                ),
            ),
        )
        val results = response.optJSONArray("results") ?: return emptyList()
        val tracks = mutableListOf<Track>()

        for (i in 0 until results.length()) {
            val item = results.optJSONObject(i) ?: continue
            val id = item.optString("id").takeIf { it.isNotBlank() } ?: continue
            val title = decodeHtml(item.optString("title", "Unknown"))
            val moreInfo = item.optJSONObject("more_info")

            val artist = extractArtists(item, moreInfo).ifBlank { decodeHtml(item.optString("subtitle", "JioSaavn")) }
            val album = decodeHtml(moreInfo?.optString("album").orEmpty().ifBlank { "JioSaavn" })
            val durationSec = moreInfo?.optString("duration")?.toLongOrNull() ?: 0L
            val imageUrl = upgradeArtwork(item.optString("image"))
            val encryptedUrl = moreInfo?.optString("encrypted_media_url").orEmpty()
            val directUrl = if (encryptedUrl.isNotBlank()) {
                decryptMediaUrl(encryptedUrl, qualityKbps)
            } else {
                ""
            }

            tracks.add(
                Track(
                    id = "js_$id",
                    uriString = if (directUrl.isNotBlank()) directUrl else id,
                    title = title,
                    artist = artist,
                    album = album,
                    folder = "JioSaavn",
                    durationMs = durationSec * 1000L,
                    source = TrackSource.JIOSAAVN,
                    sourceId = id,
                    sourceLabel = "JioSaavn · ${qualityKbps}kbps",
                    artworkUrl = imageUrl,
                ),
            )
        }
        return tracks
    }

    fun resolveStream(track: Track, qualityKbps: Int = 320): ResolvedStream {
        // If uriString is already a decrypted CDN URL, verify scheme and return directly
        if (HttpHelper.isSafeHttpUrl(track.uriString)) {
            return ResolvedStream(url = applyQuality(track.uriString, qualityKbps))
        }
        // Otherwise fetch song details to obtain encrypted_media_url
        val id = track.sourceId ?: track.uriString
        val encodedId = URLEncoder.encode(id, "UTF-8")
        val url = "$API_BASE?__call=song.getDetails&_format=json&_marker=0&api_version=4&ctx=web6dot0&pids=$encodedId"
        val json = JSONObject(HttpHelper.get(url, mapOf("Referer" to "https://www.jiosaavn.com/")))
        val songObj = json.optJSONObject("songs")?.optJSONObject(id)
            ?: json.optJSONArray("songs")?.optJSONObject(0)
            ?: json.optJSONObject(id)
            ?: throw IllegalStateException("JioSaavn track details missing")

        val enc = songObj.optJSONObject("more_info")?.optString("encrypted_media_url")
            ?: songObj.optString("encrypted_media_url")
        if (enc.isBlank()) throw IllegalStateException("JioSaavn stream URL unavailable")

        val decrypted = decryptMediaUrl(enc, qualityKbps)
        if (!HttpHelper.isSafeHttpUrl(decrypted)) {
            throw IllegalStateException("Decrypted stream URL invalid")
        }
        return ResolvedStream(url = decrypted)
    }

    private fun decryptMediaUrl(encryptedBase64: String, qualityKbps: Int): String {
        return try {
            // JioSaavn's public API encrypts media URLs with DES/ECB/PKCS5Padding; required to decrypt responses.
            @Suppress("GetInstance")
            val cipher = Cipher.getInstance("DES/ECB/PKCS5Padding")
            val keySpec = SecretKeySpec(DES_KEY.toByteArray(Charsets.UTF_8), "DES")
            cipher.init(Cipher.DECRYPT_MODE, keySpec)
            val encryptedBytes = Base64.decode(encryptedBase64, Base64.DEFAULT)
            val decrypted = String(cipher.doFinal(encryptedBytes), Charsets.UTF_8).trim()
            val https = decrypted.replaceFirst(Regex("^http://"), "https://")
            applyQuality(https, qualityKbps)
        } catch (_: Exception) {
            ""
        }
    }

    private fun applyQuality(url: String, qualityKbps: Int): String {
        val target = when {
            qualityKbps >= 320 -> "_320.mp4"
            qualityKbps >= 160 -> "_160.mp4"
            else -> "_96.mp4"
        }
        return url.replace(Regex("_(96|160|320)\\.mp4$"), target)
    }

    private fun extractArtists(item: JSONObject, moreInfo: JSONObject?): String {
        val primary = moreInfo?.optJSONObject("artistMap")?.optJSONArray("primary_artists")
        if (primary != null && primary.length() > 0) {
            val names = mutableListOf<String>()
            for (i in 0 until primary.length()) {
                val n = primary.optJSONObject(i)?.optString("name")?.trim().orEmpty()
                if (n.isNotEmpty()) names.add(decodeHtml(n))
            }
            if (names.isNotEmpty()) return names.joinToString(", ")
        }
        val subtitle = item.optString("subtitle").trim()
        return if (subtitle.contains(" - ")) decodeHtml(subtitle.substringAfter(" - ")) else decodeHtml(subtitle)
    }

    private fun upgradeArtwork(rawUrl: String): String? {
        if (rawUrl.isBlank()) return null
        val upgraded = rawUrl
            .replaceFirst(Regex("^http://"), "https://")
            .replace("150x150", "500x500")
            .replace("50x50", "500x500")
        return upgraded.takeIf { HttpHelper.isSafeHttpUrl(it) }
    }

    private fun decodeHtml(input: String): String {
        return input
            .replace("&quot;", "\"")
            .replace("&#039;", "'")
            .replace("&apos;", "'")
            .replace("&amp;", "&")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
    }
}
