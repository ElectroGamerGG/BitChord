package com.bitchord.app.data

import com.bitchord.app.model.Track
import java.text.Normalizer
import java.util.Locale
import kotlin.math.abs

/**
 * Lightweight port of official BitChord's TrackMatcher.kt.
 * Matches a recording across catalogues (Spotify, YouTube Music, JioSaavn, custom addons)
 * using cleaned title words, preserved version tags (remix/live/acoustic/slowed/etc.),
 * shared artist credit, and duration tolerance.
 */
object TrackMatcherLite {

    private val BRACKET_CONTENT = Regex("""[\(\[\{]([^\)\]\}]*)[\)\]\}]""")
    private val FEAT_SUFFIX = Regex("""\s+(?:feat\.?|ft\.?|featuring)\s+.*$""", RegexOption.IGNORE_CASE)
    private val NON_ALNUM = Regex("""[^\p{L}\p{N}\s]+""")
    private val MULTI_SPACE = Regex("""\s+""")
    private val VERSION_TOKENS = setOf(
        "remix", "live", "acoustic", "unplugged", "instrumental", "karaoke",
        "cover", "slowed", "reverb", "sped", "nightcore", "lofi", "edit",
        "extended", "mashup", "reprise", "demo", "radio", "orchestral",
    )
    private val NOISE_WORDS = setOf(
        "official", "audio", "video", "lyric", "lyrics", "visualizer",
        "hd", "4k", "full", "song", "music", "from", "the", "motion", "picture",
    )

    data class TitleParts(
        val words: Set<String>,
        val versions: Set<String>,
        val cleaned: String,
    )

    /**
     * Generates clean search queries (best first) so catalogues that drop film/parenthetical
     * noise still find the exact track.
     */
    fun queries(title: String, artist: String): List<String> {
        val cleanTitle = cleanTitleText(title)
        if (cleanTitle.isBlank()) return emptyList()
        val primaryArtist = primaryArtist(artist)
        return buildList {
            if (primaryArtist.isNotBlank()) add("$cleanTitle $primaryArtist")
            add(cleanTitle)
        }.distinct()
    }

    /**
     * Returns the best matching candidate for [target], or null when no candidate meets
     * minimum recording-identity criteria.
     */
    fun best(candidates: List<Track>, target: Track, allowLooseFallback: Boolean = false): Track? {
        if (candidates.isEmpty()) return null
        val targetParts = parseTitle(target.title)
        val targetArtists = artistTokens(target.artist)
        val targetSec = (target.durationMs / 1000L).toInt().takeIf { it > 0 }

        var bestTrack: Track? = null
        var bestScore = Int.MIN_VALUE

        for (candidate in candidates) {
            val score = scoreCandidate(candidate, targetParts, targetArtists, targetSec)
            if (score > bestScore) {
                bestScore = score
                bestTrack = candidate
            }
        }

        return when {
            bestScore >= 60 -> bestTrack
            allowLooseFallback && bestScore >= 25 -> bestTrack
            else -> null
        }
    }

    private fun scoreCandidate(
        candidate: Track,
        targetParts: TitleParts,
        targetArtists: Set<String>,
        targetSec: Int?,
    ): Int {
        val candParts = parseTitle(candidate.title)
        if (targetParts.words.isEmpty() || candParts.words.isEmpty()) return -100

        // Version tags (remix/live/acoustic/slowed/etc.) must match in both directions
        if (targetParts.versions != candParts.versions) return -80

        val sharedWords = targetParts.words.intersect(candParts.words).size
        val unionWords = targetParts.words.union(candParts.words).size
        val titleJaccard = if (unionWords > 0) sharedWords.toDouble() / unionWords else 0.0
        if (titleJaccard < 0.5) return -60

        var score = (titleJaccard * 70).toInt()
        if (targetParts.words == candParts.words) score += 20

        // Artist overlap check
        val candArtists = artistTokens(candidate.artist)
        if (targetArtists.isNotEmpty() && candArtists.isNotEmpty()) {
            val hasSharedArtist = targetArtists.any { ta ->
                candArtists.any { ca -> ca == ta || ca.contains(ta) || ta.contains(ca) }
            }
            if (hasSharedArtist) {
                score += 30
            } else {
                // Penalize conflicting artists unless the title is very specific and exact
                score -= 45
            }
        }

        // Duration tolerance (±12 seconds strong match; >35 seconds likely wrong cut/loop)
        val candSec = (candidate.durationMs / 1000L).toInt().takeIf { it > 0 }
        if (targetSec != null && candSec != null) {
            val diff = abs(targetSec - candSec)
            score += when {
                diff <= 3 -> 25
                diff <= 8 -> 18
                diff <= 15 -> 8
                diff <= 25 -> -15
                else -> -55
            }
        }

        return score
    }

    private fun parseTitle(raw: String): TitleParts {
        val normalized = normalize(raw)
        val versions = mutableSetOf<String>()

        BRACKET_CONTENT.findAll(normalized).forEach { match ->
            tokenize(match.groupValues[1]).forEach { token ->
                if (token in VERSION_TOKENS) versions.add(token)
            }
        }

        val withoutBrackets = BRACKET_CONTENT.replace(normalized, " ")
        val withoutFeat = FEAT_SUFFIX.replace(withoutBrackets, " ")
        val cleanTokens = tokenize(withoutFeat)
            .filter { it !in NOISE_WORDS }
            .toMutableSet()

        tokenize(withoutFeat).forEach { token ->
            if (token in VERSION_TOKENS) versions.add(token)
        }

        // Keep version tokens separate from base title words
        val baseWords = cleanTokens.filter { it !in VERSION_TOKENS }.toSet()
        val finalWords = if (baseWords.isNotEmpty()) baseWords else cleanTokens

        return TitleParts(
            words = finalWords,
            versions = versions,
            cleaned = finalWords.joinToString(" "),
        )
    }

    private fun cleanTitleText(raw: String): String {
        val stripped = FEAT_SUFFIX.replace(BRACKET_CONTENT.replace(raw, " "), " ")
        return MULTI_SPACE.replace(stripped.replace(" - ", " ").trim(), " ").trim()
    }

    private fun primaryArtist(raw: String): String {
        return raw.split(',', '&', ';', '/')
            .map { it.trim() }
            .firstOrNull { it.isNotEmpty() && !it.equals("Various Artists", ignoreCase = true) }
            .orEmpty()
    }

    private val CHANNEL_SUFFIX = Regex("""(?:\s*-\s*topic|\s+topic|\s+official(?:\s+channel|\s+music)?|vevo)$""", RegexOption.IGNORE_CASE)

    private fun artistTokens(raw: String): Set<String> {
        return raw.split(',', '&', ';', '/', '|')
            .map { part ->
                val cleaned = CHANNEL_SUFFIX.replace(normalize(part).trim(), "").trim()
                MULTI_SPACE.replace(cleaned.replace(NON_ALNUM, " ").trim(), " ")
            }
            .filter { it.length >= 2 }
            .toSet()
    }

    private fun tokenize(input: String): List<String> {
        return NON_ALNUM.replace(input, " ")
            .split(MULTI_SPACE)
            .map { it.trim() }
            .filter { it.isNotEmpty() }
    }

    private fun normalize(input: String): String {
        val decomposed = Normalizer.normalize(input, Normalizer.Form.NFD)
        return decomposed.replace(Regex("""\p{InCombiningDiacriticalMarks}+"""), "")
            .lowercase(Locale.ROOT)
    }
}
