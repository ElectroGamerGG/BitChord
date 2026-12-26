package com.bitchord.app.data

import com.bitchord.app.model.LyricLine
import com.bitchord.app.model.LyricSyllable
import com.bitchord.app.model.LyricsProviderId
import com.bitchord.app.model.LyricsResult
import com.bitchord.app.model.LyricsSyncType
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.StringReader
import java.util.Locale

/**
 * Official BitChord-compatible lyrics metadata normalizer & multi-format parser supporting:
 * - Apple Music / lrc.red / BetterLyrics word-synced TTML (with duet agents & x-bg vocals)
 * - LyricsPlus v2 word/line-synced JSON
 * - Extended LRC (with inline `<mm:ss.xx>` word tags, `V1:`/`V2:` duet stripping & background vocals)
 * - Plain text fallback with automatic RTL detection and escaped-punctuation decoding.
 */
object LyricsParser {

    private val BRACKET_NOISE_REGEX = Regex(
        """\s*[\(\[\{]\s*(?:official\s*(?:music\s*)?(?:video|audio|lyric(?:s)?\s*video)|lyric(?:s)?|visualizer|audio|hd|4k|hq|explicit|clean|remaster(?:ed)?(?:\s+\d{4})?|full\s*(?:song|audio|video)|mv|m/v|music\s*video|video\s*official)\s*[\)\]\}]""",
        RegexOption.IGNORE_CASE,
    )
    private val FEAT_REGEX = Regex("""\s*[\(\[]?\s*(?:ft\.?|feat\.?|featuring)\s+[^)\]]*[\)\]]?""", RegexOption.IGNORE_CASE)
    private val TOPIC_SUFFIX_REGEX = Regex("""\s*-\s*topic\s*$""", RegexOption.IGNORE_CASE)
    private val VEVO_SUFFIX_REGEX = Regex("""\s*vevo\s*$""", RegexOption.IGNORE_CASE)
    private val MULTI_SPACE_REGEX = Regex("""\s+""")

    private val LRC_TIME_TAG = Regex("""\[(\d{1,2}):(\d{2})(?:[\.:](\d{1,3}))?\]""")
    private val INLINE_WORD_TAG = Regex("""<(\d{1,2}):(\d{2})(?:[\.:](\d{1,3}))?>""")
    private val DUET_PREFIX_REGEX = Regex("""^(?:v[12]|voice\s*[12]|[12])\s*:\s*""", RegexOption.IGNORE_CASE)
    private val BG_PREFIX_REGEX = Regex("""^(?:bg|backing)\s*:\s*""", RegexOption.IGNORE_CASE)
    private val LRC_META_REGEX = Regex("""^\[(?:ar|ti|al|au|by|length|offset|re|ve|id|hash|sign|qq|total):.*\]$""", RegexOption.IGNORE_CASE)
    private val RTL_CHAR_REGEX = Regex("""[\u0590-\u08FF\uFB1D-\uFDFF\uFE70-\uFEFC]""")

    fun normalizeTrackTitle(raw: String): String {
        var s = decodeEntities(raw)
        // Remove artist prefix if formatted as "Artist - Title" only when obvious? Keep caller simple:
        s = BRACKET_NOISE_REGEX.replace(s, "")
        s = FEAT_REGEX.replace(s, "")
        s = MULTI_SPACE_REGEX.replace(s, " ").trim()
        return s.trim('-', ' ', '·')
    }

    fun normalizeArtistName(raw: String): String {
        var s = decodeEntities(raw)
        s = TOPIC_SUFFIX_REGEX.replace(s, "")
        s = VEVO_SUFFIX_REGEX.replace(s, "")
        s = FEAT_REGEX.replace(s, "")
        s = MULTI_SPACE_REGEX.replace(s, " ").trim()
        return s.trim('-', ' ', ',')
    }

    fun detectRtl(text: String): Boolean = RTL_CHAR_REGEX.containsMatchIn(text)

    fun decodeEntities(input: String): String {
        var s = input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#039;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .replace("\\\"", "\"")
            .replace("\\'", "'")
            .replace("\\n", "\n")
            .replace("\\r", "")
        // Numeric HTML entities (&#8217; / &#x2019;)
        s = Regex("""&#(\d+);""").replace(s) { m ->
            m.groupValues[1].toIntOrNull()?.toChar()?.toString() ?: m.value
        }
        s = Regex("""&#x([0-9a-fA-F]+);""").replace(s) { m ->
            m.groupValues[1].toIntOrNull(16)?.toChar()?.toString() ?: m.value
        }
        return s
    }

    /** Parses Apple Music / lrc.red / BetterLyrics TTML into word-synced or line-synced [LyricsResult]. */
    fun parseTtml(
        ttmlXml: String,
        trackId: String,
        providerId: LyricsProviderId,
        providerLabel: String,
        sourceUrl: String? = null,
        submitter: String? = null,
    ): LyricsResult? {
        if (ttmlXml.isBlank() || !ttmlXml.contains("<tt")) return null
        val lines = mutableListOf<LyricLine>()
        var hasWordTimings = false
        var rootRtl = false

        runCatching {
            val factory = XmlPullParserFactory.newInstance().apply {
                isNamespaceAware = false
            }
            val parser = factory.newPullParser()
            parser.setInput(StringReader(ttmlXml))

            var inP = false
            var pBegin = 0L
            var pEnd = 0L
            var pAgent: String? = null
            var pIsBg = false
            val pText = StringBuilder()
            val pSyllables = mutableListOf<LyricSyllable>()

            var inSpan = false
            var spanDepth = 0
            var spanBegin = 0L
            var spanEnd = 0L
            var spanIsBg = false
            val bgText = StringBuilder()
            val bgSyllables = mutableListOf<LyricSyllable>()
            val pendingBgLines = mutableListOf<LyricLine>()
            val spanText = StringBuilder()

            var event = parser.eventType
            while (event != XmlPullParser.END_DOCUMENT) {
                when (event) {
                    XmlPullParser.START_TAG -> {
                        val tag = parser.name.lowercase(Locale.ROOT)
                        when {
                            tag == "tt" || tag.endsWith(":tt") -> {
                                val lang = attrAny(parser, "xml:lang", "lang").orEmpty().lowercase(Locale.ROOT)
                                val dir = attrAny(parser, "direction", "dir").orEmpty().lowercase(Locale.ROOT)
                                if (dir == "rtl" || lang.startsWith("ar") || lang.startsWith("he") || lang.startsWith("fa") || lang.startsWith("ur")) {
                                    rootRtl = true
                                }
                            }
                            tag == "p" || tag.endsWith(":p") -> {
                                inP = true
                                pBegin = parseTimestampMs(attrAny(parser, "begin")) ?: 0L
                                pEnd = parseTimestampMs(attrAny(parser, "end")) ?: (pBegin + 4_000L)
                                pAgent = attrAny(parser, "ttm:agent", "agent")
                                val role = attrAny(parser, "ttm:role", "role").orEmpty()
                                pIsBg = role.contains("x-bg", ignoreCase = true)
                                pText.setLength(0)
                                pSyllables.clear()
                                pendingBgLines.clear()
                            }
                            inP && (tag == "span" || tag.endsWith(":span")) -> {
                                val role = attrAny(parser, "ttm:role", "role").orEmpty()
                                if (role.contains("x-bg", ignoreCase = true) && !spanIsBg) {
                                    spanIsBg = true
                                    bgText.setLength(0)
                                    bgSyllables.clear()
                                }
                                spanDepth++
                                inSpan = true
                                spanBegin = parseTimestampMs(attrAny(parser, "begin")) ?: pBegin
                                spanEnd = parseTimestampMs(attrAny(parser, "end")) ?: pEnd
                                spanText.setLength(0)
                            }
                        }
                    }
                    XmlPullParser.TEXT -> {
                        val rawText = parser.text.orEmpty()
                        if (inP && rawText.isNotEmpty()) {
                            if (inSpan) {
                                spanText.append(rawText)
                            } else if (spanIsBg) {
                                bgText.append(rawText)
                                if (rawText.any { it.isWhitespace() } && bgSyllables.isNotEmpty()) {
                                    val last = bgSyllables.last()
                                    if (!last.text.endsWith(" ")) {
                                        bgSyllables[bgSyllables.lastIndex] = last.copy(text = "${last.text} ")
                                    }
                                }
                            } else {
                                pText.append(rawText)
                                if (rawText.any { it.isWhitespace() } && pSyllables.isNotEmpty()) {
                                    val last = pSyllables.last()
                                    if (!last.text.endsWith(" ")) {
                                        pSyllables[pSyllables.lastIndex] = last.copy(text = "${last.text} ")
                                    }
                                }
                            }
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        val tag = parser.name.lowercase(Locale.ROOT)
                        when {
                            inP && inSpan && (tag == "span" || tag.endsWith(":span")) -> {
                                val chunk = decodeEntities(spanText.toString())
                                spanText.setLength(0)
                                if (chunk.isNotEmpty()) {
                                    val syl = LyricSyllable(chunk, spanBegin, maxOf(spanBegin, spanEnd))
                                    if (spanEnd > spanBegin) hasWordTimings = true
                                    if (spanIsBg) {
                                        bgSyllables.add(syl)
                                        bgText.append(chunk)
                                    } else {
                                        pSyllables.add(syl)
                                        pText.append(chunk)
                                    }
                                }
                                spanDepth = (spanDepth - 1).coerceAtLeast(0)
                                if (spanDepth == 0) {
                                    inSpan = false
                                    if (spanIsBg) {
                                        val cleanBg = bgText.toString().trim()
                                        if (cleanBg.isNotEmpty()) {
                                            val bgStart = bgSyllables.minOfOrNull { it.startMs } ?: pBegin
                                            val bgEnd = bgSyllables.maxOfOrNull { it.endMs } ?: pEnd
                                            val spacedBg = normalizeWordSpacing(bgSyllables, cleanBg)
                                            pendingBgLines.add(
                                                LyricLine(
                                                    text = spacedBg.second,
                                                    startMs = bgStart,
                                                    endMs = maxOf(bgStart, bgEnd),
                                                    syllables = spacedBg.first,
                                                    isBackground = true,
                                                    agent = pAgent,
                                                    isRtl = rootRtl || detectRtl(spacedBg.second),
                                                ),
                                            )
                                        }
                                        spanIsBg = false
                                        bgText.setLength(0)
                                        bgSyllables.clear()
                                    }
                                }
                            }
                            inP && (tag == "p" || tag.endsWith(":p")) -> {
                                inP = false
                                spanIsBg = false
                                inSpan = false
                                spanDepth = 0
                                val cleanLine = decodeEntities(pText.toString())
                                    .replace(Regex("[\\r\\n]+"), " ")
                                    .replace(MULTI_SPACE_REGEX, " ")
                                    .trim()
                                if (cleanLine.isNotEmpty()) {
                                    val start = pSyllables.minOfOrNull { it.startMs } ?: pBegin
                                    val end = maxOf(start, pSyllables.maxOfOrNull { it.endMs } ?: pEnd)
                                    val spaced = normalizeWordSpacing(pSyllables, cleanLine)
                                    lines.add(
                                        LyricLine(
                                            text = spaced.second,
                                            startMs = start,
                                            endMs = end,
                                            syllables = spaced.first,
                                            isBackground = pIsBg,
                                            agent = pAgent,
                                            isRtl = rootRtl || detectRtl(spaced.second),
                                        ),
                                    )
                                }
                                lines.addAll(pendingBgLines)
                                pendingBgLines.clear()
                            }
                        }
                    }
                }
                event = parser.next()
            }
        }

        if (lines.isEmpty()) return null
        val sorted = lines.sortedWith(compareBy<LyricLine> { it.startMs }.thenBy { if (it.isBackground) 1 else 0 })
        val normalized = fillMissingEndTimes(sorted)
        val syncType = if (hasWordTimings && normalized.any { it.syllables.size > 1 }) {
            LyricsSyncType.WORD_SYNCED
        } else {
            LyricsSyncType.LINE_SYNCED
        }
        return LyricsResult(
            trackId = trackId,
            syncType = syncType,
            lines = normalized,
            providerId = providerId,
            providerLabel = providerLabel,
            sourceUrl = sourceUrl,
            submitter = submitter,
            isRtl = rootRtl || normalized.any { it.isRtl },
        )
    }

    /** Parses LyricsPlus v2 JSON (`lyrics[]` with optional `syllabus[]` word timings). */
    fun parseLyricsPlusJson(
        rawJson: String,
        trackId: String,
        providerId: LyricsProviderId = LyricsProviderId.LYRICS_PLUS,
        providerLabel: String = providerId.displayName,
    ): LyricsResult? {
        val obj = runCatching { JSONObject(rawJson) }.getOrNull() ?: return null
        val arr = obj.optJSONArray("lyrics") ?: return null
        val meta = obj.optJSONObject("metadata")
        val sourceUrl = meta?.optString("sourceUrl")?.takeIf { it.startsWith("http") }
        val lang = meta?.optString("language").orEmpty().lowercase(Locale.ROOT)
        val metaRtl = lang.startsWith("ar") || lang.startsWith("he") || lang.startsWith("fa") || lang.startsWith("ur")
        val type = obj.optString("type").lowercase(Locale.ROOT)

        val lines = mutableListOf<LyricLine>()
        var hasWord = type == "word"
        for (i in 0 until arr.length()) {
            val item = arr.optJSONObject(i) ?: continue
            val text = decodeEntities(item.optString("text")).trim()
            if (text.isEmpty()) continue
            val startMs = item.optLong("time", 0L).coerceAtLeast(0L)
            val durMs = item.optLong("duration", 0L).coerceAtLeast(0L)
            val endMs = if (durMs > 0L) startMs + durMs else startMs + 4_000L
            val element = item.optJSONObject("element")
            val agent = element?.optString("singer")?.takeIf { it.isNotBlank() }
                ?: element?.optString("agent")?.takeIf { it.isNotBlank() }
            val isBg = item.optBoolean("isBackground", false) ||
                element?.optBoolean("isBackground", false) == true

            val sylArr = item.optJSONArray("syllabus")
            val syllables = mutableListOf<LyricSyllable>()
            if (sylArr != null && sylArr.length() > 0) {
                for (j in 0 until sylArr.length()) {
                    val sObj = sylArr.optJSONObject(j) ?: continue
                    val sText = decodeEntities(sObj.optString("text"))
                    if (sText.isEmpty()) continue
                    val sStart = sObj.optLong("time", startMs).coerceAtLeast(0L)
                    val sDur = sObj.optLong("duration", 0L).coerceAtLeast(0L)
                    syllables.add(LyricSyllable(sText, sStart, sStart + sDur))
                }
                if (syllables.size > 1) hasWord = true
            }
            val spaced = normalizeWordSpacing(syllables, text)
            lines.add(
                LyricLine(
                    text = spaced.second,
                    startMs = startMs,
                    endMs = endMs,
                    syllables = spaced.first,
                    isBackground = isBg,
                    agent = agent,
                    isRtl = metaRtl || detectRtl(spaced.second),
                ),
            )
        }
        if (lines.isEmpty()) return null
        val normalized = fillMissingEndTimes(lines.sortedBy { it.startMs })
        return LyricsResult(
            trackId = trackId,
            syncType = if (hasWord && normalized.any { it.syllables.size > 1 }) LyricsSyncType.WORD_SYNCED else LyricsSyncType.LINE_SYNCED,
            lines = normalized,
            providerId = providerId,
            providerLabel = providerLabel,
            sourceUrl = sourceUrl,
            isRtl = metaRtl || normalized.any { it.isRtl },
        )
    }

    /** Parses LRC (including extended inline word tags, duet `V1:`/`V2:` stripping, and background vocals). */
    fun parseLrc(
        rawLrc: String,
        trackId: String,
        providerId: LyricsProviderId,
        providerLabel: String,
        sourceUrl: String? = null,
        submitter: String? = null,
    ): LyricsResult? {
        if (rawLrc.isBlank()) return null
        val cleanedRaw = rawLrc.removePrefix("\uFEFF")
        val parsed = mutableListOf<LyricLine>()
        var hasWord = false

        for (rawLine in cleanedRaw.lines()) {
            val trimmed = rawLine.trim()
            if (trimmed.isEmpty() || LRC_META_REGEX.matches(trimmed)) continue

            val timestamps = LRC_TIME_TAG.findAll(trimmed).mapNotNull { match ->
                val min = match.groupValues[1].toLongOrNull() ?: return@mapNotNull null
                val sec = match.groupValues[2].toLongOrNull() ?: return@mapNotNull null
                val fracRaw = match.groupValues[3]
                val ms = when (fracRaw.length) {
                    0 -> 0L
                    1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
                    2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
                    else -> fracRaw.take(3).toLongOrNull() ?: 0L
                }
                (min * 60_000L) + (sec * 1_000L) + ms
            }.toList()

            if (timestamps.isEmpty()) continue
            var content = decodeEntities(LRC_TIME_TAG.replace(trimmed, "")).trim()
            if (content.isEmpty()) continue

            // Extract inline word-sync timestamps `<mm:ss.xx>` if present
            val inlineMatches = INLINE_WORD_TAG.findAll(content).toList()
            val syllables = if (inlineMatches.isNotEmpty()) {
                hasWord = true
                buildSyllablesFromInlineTags(content, inlineMatches, timestamps.first())
            } else {
                emptyList()
            }
            content = INLINE_WORD_TAG.replace(content, "").trim()

            // Strip duet prefixes (V1:, V2:, Voice 1:, 1:, 2:) while preserving agent ID
            var agent: String? = null
            DUET_PREFIX_REGEX.find(content)?.let { m ->
                val rawAgent = m.value.trim().trimEnd(':').lowercase(Locale.ROOT)
                agent = if (rawAgent.contains("2")) "v2" else "v1"
                content = content.substring(m.range.last + 1).trim()
            }

            // Detect background vocals (`bg:` prefix or whole-line `(backing vocal)`)
            var isBg = false
            BG_PREFIX_REGEX.find(content)?.let { m ->
                isBg = true
                content = content.substring(m.range.last + 1).trim()
            }
            if (!isBg && content.startsWith("(") && content.endsWith(")") && content.length > 2) {
                isBg = true
                content = content.substring(1, content.length - 1).trim()
            }
            if (content.isEmpty()) continue

            for (ts in timestamps) {
                val rawSyls = if (timestamps.size == 1) syllables else emptyList()
                val spaced = if (rawSyls.size > 1) normalizeWordSpacing(rawSyls, content) else (rawSyls to content)
                parsed.add(
                    LyricLine(
                        text = spaced.second,
                        startMs = ts,
                        endMs = ts + 4_000L,
                        syllables = spaced.first,
                        isBackground = isBg,
                        agent = agent,
                        isRtl = detectRtl(spaced.second),
                    ),
                )
            }
        }

        if (parsed.isEmpty()) return null
        val sorted = fillMissingEndTimes(parsed.sortedBy { it.startMs })
        return LyricsResult(
            trackId = trackId,
            syncType = if (hasWord && sorted.any { it.syllables.size > 1 }) LyricsSyncType.WORD_SYNCED else LyricsSyncType.LINE_SYNCED,
            lines = sorted,
            providerId = providerId,
            providerLabel = providerLabel,
            sourceUrl = sourceUrl,
            submitter = submitter,
            isRtl = sorted.any { it.isRtl },
        )
    }

    fun parsePlainText(
        plain: String,
        trackId: String,
        providerId: LyricsProviderId,
        providerLabel: String,
        sourceUrl: String? = null,
    ): LyricsResult? {
        val lines = decodeEntities(plain)
            .lines()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .map { text ->
                LyricLine(
                    text = text,
                    isRtl = detectRtl(text),
                )
            }
        if (lines.isEmpty()) return null
        return LyricsResult(
            trackId = trackId,
            syncType = LyricsSyncType.PLAIN,
            lines = lines,
            providerId = providerId,
            providerLabel = providerLabel,
            sourceUrl = sourceUrl,
            isRtl = lines.any { it.isRtl },
        )
    }

    private fun buildSyllablesFromInlineTags(
        content: String,
        matches: List<MatchResult>,
        defaultStartMs: Long,
    ): List<LyricSyllable> {
        val out = mutableListOf<LyricSyllable>()
        var cursor = 0
        var currentStart = defaultStartMs
        for (match in matches) {
            val tagMs = parseInlineTagMs(match)
            val piece = content.substring(cursor, match.range.first)
            if (piece.isNotEmpty()) {
                out.add(LyricSyllable(piece, currentStart, maxOf(currentStart, tagMs)))
            }
            currentStart = tagMs
            cursor = match.range.last + 1
        }
        val tail = content.substring(cursor)
        if (tail.isNotEmpty()) {
            out.add(LyricSyllable(tail, currentStart, currentStart + 800L))
        }
        return out
    }

    private fun parseInlineTagMs(match: MatchResult): Long {
        val min = match.groupValues[1].toLongOrNull() ?: 0L
        val sec = match.groupValues[2].toLongOrNull() ?: 0L
        val fracRaw = match.groupValues[3]
        val ms = when (fracRaw.length) {
            0 -> 0L
            1 -> (fracRaw.toLongOrNull() ?: 0L) * 100L
            2 -> (fracRaw.toLongOrNull() ?: 0L) * 10L
            else -> fracRaw.take(3).toLongOrNull() ?: 0L
        }
        return (min * 60_000L) + (sec * 1_000L) + ms
    }

    internal fun parseTimestampMs(raw: String?): Long? {
        if (raw.isNullOrBlank()) return null
        val value = raw.trim().lowercase(Locale.ROOT)
        if (value.endsWith("ms")) return value.removeSuffix("ms").toDoubleOrNull()?.toLong()
        if (value.endsWith("s")) return value.removeSuffix("s").toDoubleOrNull()?.times(1000.0)?.toLong()
        val parts = value.split(':')
        return when (parts.size) {
            3 -> {
                val h = parts[0].toLongOrNull() ?: return null
                val m = parts[1].toLongOrNull() ?: return null
                val s = parts[2].toDoubleOrNull() ?: return null
                h * 3_600_000L + m * 60_000L + (s * 1000.0).toLong()
            }
            2 -> {
                val m = parts[0].toLongOrNull() ?: return null
                val s = parts[1].toDoubleOrNull() ?: return null
                m * 60_000L + (s * 1000.0).toLong()
            }
            1 -> value.toDoubleOrNull()?.times(1000.0)?.toLong()
            else -> null
        }
    }

    private fun fillMissingEndTimes(sorted: List<LyricLine>): List<LyricLine> {
        return sorted.mapIndexed { idx, line ->
            val next = sorted.getOrNull(idx + 1)
            val end = if (line.endMs > line.startMs) {
                if (next != null && !line.isBackground && !next.isBackground && next.startMs > line.startMs && line.endMs - line.startMs > 12_000L) {
                    next.startMs
                } else {
                    line.endMs
                }
            } else {
                next?.startMs?.takeIf { it > line.startMs } ?: (line.startMs + 4_000L)
            }
            line.copy(endMs = end)
        }
    }

    /**
     * Preserves original inter-span whitespace and repairs missing spaces between adjacent
     * word tokens for space-delimited scripts (Latin, Cyrillic, Greek, Arabic, etc.), while
     * keeping CJK/non-space-delimited scripts, contractions, and leading punctuation tight.
     */
    internal fun normalizeWordSpacing(
        rawSyllables: List<LyricSyllable>,
        referenceLineText: String,
    ): Pair<List<LyricSyllable>, String> {
        if (rawSyllables.isEmpty()) return emptyList<LyricSyllable>() to referenceLineText.trim()
        val cleaned = rawSyllables.map { it.copy(text = it.text.replace(Regex("[\\r\\n]+"), " ")) }
            .filter { it.text.isNotEmpty() }
        if (cleaned.size <= 1) {
            return cleaned to referenceLineText.ifBlank { cleaned.joinToString("") { it.text }.trim() }
        }

        val combined = cleaned.joinToString("") { it.text }
        val ref = referenceLineText.trim()
        val anySylHasSpace = cleaned.any { s -> s.text.any { it.isWhitespace() } }
        val isNonSpaceScript = isPrimarilyNonSpaceDelimited(ref.ifBlank { combined })

        if (isNonSpaceScript) {
            return cleaned to ref.ifBlank { combined.trim() }
        }

        val out = cleaned.toMutableList()
        if (ref.any { it.isWhitespace() }) {
            // Reconstruct exact spaces from referenceLineText wherever syllables dropped them.
            var cursor = 0
            for (i in 0 until out.size - 1) {
                val cur = out[i]
                val next = out[i + 1]
                val token = cur.text.trim()
                if (token.isNotEmpty()) {
                    val foundAt = ref.indexOf(token, startIndex = cursor)
                    if (foundAt >= 0) {
                        cursor = foundAt + token.length
                        val nextStartsSpace = next.text.first().isWhitespace()
                        val curEndsSpace = cur.text.last().isWhitespace()
                        val refHasSpaceAfter = cursor < ref.length && ref[cursor].isWhitespace()
                        if (refHasSpaceAfter && !curEndsSpace && !nextStartsSpace) {
                            out[i] = cur.copy(text = "${cur.text} ")
                        }
                    }
                }
            }
        } else if (!anySylHasSpace) {
            // Source spans AND line text dropped all spaces between separate words.
            for (i in 0 until out.size - 1) {
                val cur = out[i]
                val next = out[i + 1]
                if (shouldInsertSpaceBetween(cur.text, next.text)) {
                    out[i] = cur.copy(text = "${cur.text} ")
                }
            }
        }

        // Guard against leading/trailing duplicate spaces while keeping word boundaries intact.
        val finalLine = if (ref.any { it.isWhitespace() }) {
            ref
        } else {
            out.joinToString("") { it.text }.replace(MULTI_SPACE_REGEX, " ").trim()
        }
        return out to finalLine
    }

    private fun shouldInsertSpaceBetween(left: String, right: String): Boolean {
        val l = left.trimEnd()
        val r = right.trimStart()
        if (l.isEmpty() || r.isEmpty()) return false
        val lc = l.last()
        val rc = r.first()
        // Never break opening/closing brackets, hyphens, apostrophes, or trailing punctuation
        if (rc in charArrayOf('\'', '’', ',', '.', '!', '?', ';', ':', ')', ']', '}', '-')) return false
        if (lc in charArrayOf('(', '[', '{', '-', '\'', '’')) return false
        if (isNonSpaceChar(lc) || isNonSpaceChar(rc)) return false
        return true
    }

    private fun isPrimarilyNonSpaceDelimited(text: String): Boolean {
        var letters = 0
        var nonSpaceLetters = 0
        for (ch in text) {
            if (ch.isLetter()) {
                letters++
                if (isNonSpaceChar(ch)) nonSpaceLetters++
            }
        }
        return letters > 0 && nonSpaceLetters * 2 >= letters
    }

    private fun isNonSpaceChar(ch: Char): Boolean {
        val block = Character.UnicodeBlock.of(ch)
        return block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS ||
            block == Character.UnicodeBlock.CJK_UNIFIED_IDEOGRAPHS_EXTENSION_A ||
            block == Character.UnicodeBlock.CJK_COMPATIBILITY_IDEOGRAPHS ||
            block == Character.UnicodeBlock.HIRAGANA ||
            block == Character.UnicodeBlock.KATAKANA ||
            block == Character.UnicodeBlock.BOPOMOFO ||
            block == Character.UnicodeBlock.THAI ||
            block == Character.UnicodeBlock.LAO ||
            block == Character.UnicodeBlock.KHMER ||
            block == Character.UnicodeBlock.MYANMAR ||
            block == Character.UnicodeBlock.HANGUL_SYLLABLES ||
            block == Character.UnicodeBlock.HANGUL_JAMO
    }

    private fun attrAny(parser: XmlPullParser, vararg names: String): String? {
        for (name in names) {
            parser.getAttributeValue(null, name)?.let { return it }
        }
        return null
    }
}
