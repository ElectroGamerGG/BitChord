package com.bitchord.app.model

enum class LyricsProviderId(
    val displayName: String,
    val baseUrl: String,
    val description: String,
) {
    LRC_RED("lrc.red", "https://lrc.red", "ISRC-aware word-synced TTML"),
    BINIMUM("BiniLyrics", "https://lyrics-api.binimum.org", "Apple Music-style word-synced TTML"),
    BETTER_LYRICS("BetterLyrics", "https://api.betterlyrics.org", "TTML / LRC synced lyrics"),
    LYRICS_PLUS("LyricsPlus", "https://lyricsplus.binimum.org", "Word/line-synced lyrics with mirrors"),
    SIMP_MUSIC("SimpMusic", "https://api-lyrics.simpmusic.org", "Video ID & metadata lyrics lookup"),
    UNISON("Unison", "https://unison.betterlyrics.org", "Community TTML / LRC with attribution"),
    KUGOU("KuGou", "https://mobileservice.kugou.com", "Search + base64 LRC decode"),
    LRCLIB("LRCLIB", "https://lrclib.net", "Synced, plain & instrumental database"),
    YOUTUBE_MUSIC("YouTube Music", "https://music.youtube.com", "Official YouTube Music lyrics"),
    MEGALOBIZ("Megalobiz", "https://www.megalobiz.com", "Community LRC fallback"),
    GENIUS("Genius", "https://genius.com", "Plain-text fallback"),
}

enum class LyricsAttemptStatus(val label: String) {
    WORD_SYNCED("Word Sync"),
    LINE_SYNCED("Line Sync"),
    PLAIN("Plain"),
    INSTRUMENTAL("Instrumental"),
    NO_MATCH("No match"),
    RATE_LIMITED("Rate-limited"),
    ERROR("Error"),
}

data class LyricsProviderConfig(
    val id: LyricsProviderId,
    val enabled: Boolean = true,
)

data class LyricsSettings(
    val enabled: Boolean = true,
    val showPreview: Boolean = true,
    val offsetMs: Int = 0,
    val fontBold: Boolean = false,
    val fontItalic: Boolean = false,
    val fontUnderline: Boolean = false,
    val fontShadow: Boolean = false,
    val providers: List<LyricsProviderConfig> = defaultProviders(),
) {
    companion object {
        fun defaultProviders(): List<LyricsProviderConfig> =
            LyricsProviderId.entries.map { LyricsProviderConfig(it, enabled = true) }
    }
}

enum class LyricsSyncType {
    WORD_SYNCED,
    LINE_SYNCED,
    PLAIN,
    INSTRUMENTAL,
}

data class LyricSyllable(
    val text: String,
    val startMs: Long,
    val endMs: Long,
)

data class LyricLine(
    val text: String,
    val startMs: Long = 0L,
    val endMs: Long = 0L,
    val syllables: List<LyricSyllable> = emptyList(),
    val isBackground: Boolean = false,
    val agent: String? = null,
    val isRtl: Boolean = false,
    val translation: String? = null,
)

data class LyricsQuery(
    val trackId: String,
    val title: String,
    val artist: String,
    val album: String = "",
    val durationSec: Int = 0,
    val videoId: String? = null,
    val isrc: String? = null,
)

data class LyricsResult(
    val trackId: String,
    val syncType: LyricsSyncType,
    val lines: List<LyricLine>,
    val providerId: LyricsProviderId,
    val providerLabel: String,
    val sourceUrl: String? = null,
    val submitter: String? = null,
    val isInstrumental: Boolean = false,
    val isRtl: Boolean = false,
) {
    val isSynced: Boolean
        get() = syncType == LyricsSyncType.WORD_SYNCED || syncType == LyricsSyncType.LINE_SYNCED
}

sealed class LyricsUiState {
    data object Disabled : LyricsUiState()
    data object Idle : LyricsUiState()
    data object Loading : LyricsUiState()
    data class Loaded(
        val result: LyricsResult,
        val showingTranslation: Boolean = false,
        val translating: Boolean = false,
        val translateError: String? = null,
    ) : LyricsUiState()
    data class Instrumental(val providerLabel: String) : LyricsUiState()
    data class NotFound(
        val providerId: LyricsProviderId? = null,
        val message: String? = null,
    ) : LyricsUiState()
    data class Error(
        val message: String,
        val providerId: LyricsProviderId? = null,
        val rateLimited: Boolean = false,
    ) : LyricsUiState()
}
