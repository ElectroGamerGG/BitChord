package com.bitchord.app.data

import com.bitchord.app.model.AddonConfig
import com.bitchord.app.model.ResolvedStream
import com.bitchord.app.model.Track
import com.bitchord.app.model.TrackSource
import com.bitchord.app.model.YouTubeAccount

/**
 * Source priority resolver with YouTube Music strictly primary and JioSaavn strictly secondary:
 * - YouTube Music tracks ALWAYS try all YouTube clients/formats first, only falling back to
 *   JioSaavn/enabled addons if EVERY YouTube client fails.
 * - Spotify tracks resolve via YouTube Music first, then JioSaavn/other enabled addons.
 * - JioSaavn & custom addon tracks play directly first (passing AddonConfig + custom headers),
 *   falling back seamlessly to YouTube Music (and then JioSaavn) on error/403/404/timeout.
 */
object SourcePriorityResolver {

    fun resolve(
        track: Track,
        addons: List<AddonConfig>,
        ytAccount: YouTubeAccount?,
        allowSecondaryFallback: Boolean,
        skipDirect: Boolean = false,
        forceFreshYouTube: Boolean = false,
    ): ResolvedStream {
        val enabledStreamingAddons = addons.filter {
            it.enabled && it.kind != "SPOTIFY"
        }
        val jioQuality = addons.firstOrNull { it.kind == "JIOSAAVN" }?.qualityKbps ?: 320

        // 1. YouTube Music tracks: ALWAYS try YouTube Music (all backup clients/formats) FIRST.
        // Only fall back to JioSaavn or custom addons if YouTube Music cannot return a playable stream.
        if (track.source == TrackSource.YOUTUBE_MUSIC) {
            val videoId = track.sourceId ?: track.uriString
            val ytError: Throwable? = if (!skipDirect) {
                try {
                    val stream = YouTubeMusicClient.resolveStream(videoId, ytAccount, forceFresh = forceFreshYouTube)
                    return stream.copy(
                        resolvedLabel = stream.resolvedLabel
                            ?: if (ytAccount != null) "YouTube Music" else "YouTube Music (Guest)",
                    )
                } catch (err: Throwable) {
                    err
                }
            } else {
                IllegalStateException("YouTube Music playback error")
            }

            if (allowSecondaryFallback) {
                val fallbacks = buildSecondaryFallbackOrder(enabledStreamingAddons, excludeKind = "YOUTUBE_MUSIC")
                resolveAcrossAddons(track, fallbacks, ytAccount, jioQuality, allowLoose = false)
                    ?.let { return it }
                resolveAcrossAddons(track, fallbacks, ytAccount, jioQuality, allowLoose = true)
                    ?.let { return it }
            }

            throw (ytError ?: IllegalStateException("YouTube Music stream unavailable"))
        }

        // 2. Spotify tracks carry metadata only: try YouTube Music FIRST, then JioSaavn/addons.
        if (track.source == TrackSource.SPOTIFY) {
            tryMatchYouTube(track, ytAccount, allowLoose = true)?.let { return it }
            if (allowSecondaryFallback) {
                val fallbacks = buildSecondaryFallbackOrder(enabledStreamingAddons, excludeKind = "YOUTUBE_MUSIC")
                resolveAcrossAddons(track, fallbacks, ytAccount, jioQuality, allowLoose = true)
                    ?.let { return it }
            }
            throw IllegalStateException("No playable stream found for \"${track.title}\"")
        }

        // 3. Explicit JioSaavn tracks play directly first, falling back to YouTube Music if unavailable.
        if (track.source == TrackSource.JIOSAAVN) {
            if (!skipDirect) {
                try {
                    val direct = JioSaavnClient.resolveStream(track, jioQuality)
                    return direct.copy(resolvedLabel = "JioSaavn · ${jioQuality}kbps")
                } catch (_: Exception) {
                    // Fall through to fallback when enabled
                }
            }
            if (allowSecondaryFallback) {
                tryMatchYouTube(track, ytAccount, allowLoose = false)?.let { return it }
            }
            throw IllegalStateException("JioSaavn stream unavailable for \"${track.title}\"")
        }

        // 4. Custom addon tracks play directly first (with AddonConfig headers & /stream lookup),
        // falling back cleanly to YouTube Music FIRST, and only then JioSaavn / other addons.
        if (track.source == TrackSource.ADDON) {
            val ownerAddon = addons.firstOrNull { it.id == track.sourceId }
            var addonErr: Throwable? = null
            if (!skipDirect) {
                try {
                    val direct = AddonClient.resolveStream(track, ownerAddon)
                    return direct.copy(resolvedLabel = track.sourceLabel.ifBlank { ownerAddon?.name ?: "Addon" })
                } catch (err: Throwable) {
                    addonErr = err
                }
            }
            if (allowSecondaryFallback) {
                tryMatchYouTube(track, ytAccount, allowLoose = false)?.let { return it }
                val others = buildSecondaryFallbackOrder(
                    enabledStreamingAddons.filter { it.id != track.sourceId },
                    excludeKind = "YOUTUBE_MUSIC",
                )
                resolveAcrossAddons(track, others, ytAccount, jioQuality, allowLoose = false)
                    ?.let { return it }
            }
            throw (addonErr ?: IllegalStateException("Addon stream unavailable for \"${track.title}\""))
        }

        return ResolvedStream(url = track.uriString, resolvedLabel = "On Device")
    }

    private fun buildSecondaryFallbackOrder(
        enabledStreamingAddons: List<AddonConfig>,
        excludeKind: String,
    ): List<AddonConfig> {
        val others = enabledStreamingAddons.filter { it.kind != excludeKind }
        // Ensure JioSaavn is strictly secondary behind YouTube Music
        val jio = others.firstOrNull { it.kind == "JIOSAAVN" }
        val custom = others.filter { it.kind != "JIOSAAVN" }
        return buildList {
            if (jio != null) add(jio)
            addAll(custom)
        }
    }

    private fun resolveAcrossAddons(
        target: Track,
        candidatesOrder: List<AddonConfig>,
        ytAccount: YouTubeAccount?,
        jioQuality: Int,
        allowLoose: Boolean,
    ): ResolvedStream? {
        val queries = TrackMatcherLite.queries(target.title, target.artist)
        if (queries.isEmpty()) return null

        for (addon in candidatesOrder) {
            try {
                when (addon.kind) {
                    "JIOSAAVN" -> {
                        val match = searchAndMatch(queries, target, allowLoose) { q ->
                            JioSaavnClient.searchSongs(q, addon.qualityKbps)
                        } ?: continue
                        val stream = JioSaavnClient.resolveStream(match, addon.qualityKbps)
                        return stream.copy(
                            resolvedLabel = "Fallback: JioSaavn · ${addon.qualityKbps}kbps",
                            winningClient = "JioSaavn",
                        )
                    }
                    "YOUTUBE_MUSIC" -> {
                        val match = searchAndMatch(queries, target, allowLoose) { q ->
                            YouTubeMusicClient.searchSongs(q, ytAccount)
                        } ?: continue
                        val videoId = match.sourceId ?: match.uriString
                        val stream = YouTubeMusicClient.resolveStream(videoId, ytAccount)
                        return stream.copy(
                            resolvedLabel = if (ytAccount != null) "YouTube Music" else "YouTube Music (Guest)",
                        )
                    }
                    "CUSTOM" -> {
                        val match = searchAndMatch(queries, target, allowLoose) { q ->
                            AddonClient.search(addon, q)
                        } ?: continue
                        val stream = AddonClient.resolveStream(match, addon)
                        return stream.copy(
                            resolvedLabel = "Fallback: ${addon.name}",
                            winningClient = addon.name,
                        )
                    }
                }
            } catch (_: Exception) {
                // Continue to next enabled fallback source
            }
        }
        return null
    }

    private fun tryMatchYouTube(
        target: Track,
        ytAccount: YouTubeAccount?,
        allowLoose: Boolean,
    ): ResolvedStream? {
        val queries = TrackMatcherLite.queries(target.title, target.artist)
        if (queries.isEmpty()) return null
        return try {
            val match = searchAndMatch(queries, target, allowLoose) { q ->
                YouTubeMusicClient.searchSongs(q, ytAccount)
            } ?: return null
            val videoId = match.sourceId ?: match.uriString
            YouTubeMusicClient.resolveStream(videoId, ytAccount)
                .copy(resolvedLabel = if (ytAccount != null) "YouTube Music" else "YouTube Music (Guest)")
        } catch (_: Exception) {
            null
        }
    }

    private inline fun searchAndMatch(
        queries: List<String>,
        target: Track,
        allowLoose: Boolean,
        searchCall: (String) -> List<Track>,
    ): Track? {
        for (q in queries) {
            val results = try {
                searchCall(q)
            } catch (_: Exception) {
                emptyList()
            }
            val matched = TrackMatcherLite.best(results, target, allowLooseFallback = allowLoose)
            if (matched != null) return matched
        }
        return null
    }
}
