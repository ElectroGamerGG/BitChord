package com.bitchord.app.ui.components

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.LongState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.bitchord.app.R
import com.bitchord.app.model.LyricLine
import com.bitchord.app.model.LyricSyllable
import com.bitchord.app.model.LyricsAttemptStatus
import com.bitchord.app.model.LyricsProviderId
import com.bitchord.app.model.LyricsResult
import com.bitchord.app.model.LyricsSettings
import com.bitchord.app.model.LyricsSyncType
import com.bitchord.app.model.LyricsUiState
import com.bitchord.app.ui.theme.BitChordRed
import kotlinx.coroutines.delay

/** Computes the active line index for [positionMs] shifted by [offsetMs]. */
fun findActiveLyricIndex(lines: List<LyricLine>, positionMs: Long, offsetMs: Int): Int {
    if (lines.isEmpty()) return -1
    val effective = positionMs + offsetMs
    var active = -1
    for (i in lines.indices) {
        if (lines[i].startMs <= effective) active = i else break
    }
    return active
}

/**
 * Compact 2-line Apple Music-style synced lyrics preview strip for the Now Playing artwork view.
 */
@Composable
fun LyricsPreviewStrip(
    lyricsState: LyricsUiState,
    positionMs: Long,
    offsetMs: Int,
    onOpenLyrics: () -> Unit,
    modifier: Modifier = Modifier,
    settings: LyricsSettings = LyricsSettings(),
) {
    val content: Pair<String, String?> = when (lyricsState) {
        is LyricsUiState.Loaded -> {
            val res = lyricsState.result
            if (res.lines.isEmpty()) {
                null
            } else if (!res.isSynced) {
                val first = res.lines.firstOrNull()?.text.orEmpty()
                val second = res.lines.getOrNull(1)?.text
                first to second
            } else {
                val idx = findActiveLyricIndex(res.lines, positionMs, offsetMs).coerceAtLeast(0)
                val curr = res.lines[idx]
                val currText = if (lyricsState.showingTranslation && !curr.translation.isNullOrBlank()) {
                    curr.translation
                } else {
                    curr.text
                }
                val next = res.lines.getOrNull(idx + 1)
                val nextText = next?.let {
                    if (lyricsState.showingTranslation && !it.translation.isNullOrBlank()) it.translation else it.text
                }
                currText to nextText
            }
        }
        is LyricsUiState.Loading -> "Loading lyrics…" to null
        is LyricsUiState.Instrumental -> "Instrumental track" to null
        else -> null
    } ?: return

    val previewShadow = if (settings.fontShadow) {
        Shadow(color = Color.Black.copy(alpha = 0.85f), offset = Offset(1.5f, 2f), blurRadius = 5f)
    } else null
    val previewDecoration = if (settings.fontUnderline) TextDecoration.Underline else TextDecoration.None
    val previewStyle = if (settings.fontItalic) FontStyle.Italic else FontStyle.Normal

    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(Color.White.copy(alpha = 0.06f))
            .border(0.5.dp, Color.White.copy(alpha = 0.12f), RoundedCornerShape(14.dp))
            .clickable(onClick = onOpenLyrics)
            .padding(horizontal = 14.dp, vertical = 10.dp)
            .testTag("lyrics_preview_strip"),
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = content.first,
            style = MaterialTheme.typography.titleSmall.copy(
                fontWeight = if (settings.fontBold) FontWeight.ExtraBold else FontWeight.SemiBold,
                fontStyle = previewStyle,
                textDecoration = previewDecoration,
                shadow = previewShadow,
            ),
            color = Color.White,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        content.second?.let { sub ->
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall.copy(
                    fontWeight = if (settings.fontBold) FontWeight.Bold else FontWeight.Normal,
                    fontStyle = previewStyle,
                    textDecoration = previewDecoration,
                    shadow = previewShadow,
                ),
                color = Color.White.copy(alpha = 0.55f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/**
 * Full Apple Music-style synced Lyrics panel with word/syllable sweep highlight,
 * duet alignment, background vocals, RTL support, manual-scroll pause, tap-to-seek,
 * source attribution link, and on-demand Translate toggle.
 */
@Composable
fun LyricsView(
    lyricsState: LyricsUiState,
    positionMs: Long,
    offsetMs: Int,
    onSeek: (Long) -> Unit,
    onRetry: () -> Unit,
    onToggleTranslation: () -> Unit,
    modifier: Modifier = Modifier,
    settings: LyricsSettings = LyricsSettings(),
    isPlaying: Boolean = true,
    selectedProvider: LyricsProviderId? = null,
    providerStatuses: Map<LyricsProviderId, LyricsAttemptStatus> = emptyMap(),
    onSelectProvider: (LyricsProviderId?) -> Unit = {},
    onManageSources: () -> Unit = {},
) {
    // Keep the screen awake while the full Lyrics tab is active and resumed.
    val hostView = LocalView.current
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(hostView, lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> hostView.keepScreenOn = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> hostView.keepScreenOn = false
                else -> Unit
            }
        }
        hostView.keepScreenOn = lifecycleOwner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(observer)
            hostView.keepScreenOn = false
        }
    }

    var pickerOpen by remember { mutableStateOf(false) }
    BackHandler(enabled = pickerOpen) { pickerOpen = false }

    if (lyricsState is LyricsUiState.Disabled) return

    val activeLoaded = lyricsState as? LyricsUiState.Loaded
    val pillLabel = when {
        selectedProvider != null -> selectedProvider.displayName
        activeLoaded != null -> activeLoaded.result.providerLabel
        else -> "Auto"
    }

    Box(modifier = modifier.fillMaxSize()) {
        Column(modifier = Modifier.fillMaxSize()) {
            // Always-visible compact controls row so users can switch providers across every state.
            LyricsTopControlsRow(
                loaded = activeLoaded,
                offsetMs = offsetMs,
                providerPillLabel = pillLabel,
                isManualProvider = selectedProvider != null,
                onOpenPicker = { pickerOpen = true },
                onToggleTranslation = onToggleTranslation,
            )

            when (lyricsState) {
                is LyricsUiState.Disabled -> Unit
                is LyricsUiState.Idle, is LyricsUiState.Loading -> {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxWidth(),
                        contentAlignment = Alignment.Center,
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            CircularProgressIndicator(color = BitChordRed, strokeWidth = 3.dp)
                            val loadingMsg = if (selectedProvider != null) {
                                "Loading from ${selectedProvider.displayName}…"
                            } else {
                                "Finding synced lyrics…"
                            }
                            Text(
                                text = loadingMsg,
                                style = MaterialTheme.typography.bodyMedium,
                                color = Color.White.copy(alpha = 0.72f),
                            )
                        }
                    }
                }
                is LyricsUiState.Instrumental -> {
                    CenteredLyricsNotice(
                        title = "Instrumental track",
                        subtitle = "No sung lyrics · Source: ${lyricsState.providerLabel}",
                        primaryLabel = "Choose Provider",
                        onPrimary = { pickerOpen = true },
                        secondaryLabel = if (selectedProvider != null) "Switch to Auto" else null,
                        onSecondary = if (selectedProvider != null) ({ onSelectProvider(null) }) else null,
                        tertiaryLabel = "Retry",
                        onTertiary = onRetry,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
                is LyricsUiState.NotFound -> {
                    val subtitle = lyricsState.message ?: if (lyricsState.providerId != null) {
                        "No lyrics found on ${lyricsState.providerId.displayName}."
                    } else {
                        "None of your enabled lyrics providers matched this track."
                    }
                    CenteredLyricsNotice(
                        title = "No lyrics found",
                        subtitle = subtitle,
                        primaryLabel = "Choose Provider",
                        onPrimary = { pickerOpen = true },
                        secondaryLabel = if (selectedProvider != null) "Switch to Auto" else null,
                        onSecondary = if (selectedProvider != null) ({ onSelectProvider(null) }) else null,
                        tertiaryLabel = "Retry",
                        onTertiary = onRetry,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
                is LyricsUiState.Error -> {
                    CenteredLyricsNotice(
                        title = if (lyricsState.rateLimited) "Provider rate-limited" else "Lyrics unavailable",
                        subtitle = lyricsState.message,
                        primaryLabel = "Choose Provider",
                        onPrimary = { pickerOpen = true },
                        secondaryLabel = if (selectedProvider != null) "Switch to Auto" else null,
                        onSecondary = if (selectedProvider != null) ({ onSelectProvider(null) }) else null,
                        tertiaryLabel = "Retry",
                        onTertiary = onRetry,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
                is LyricsUiState.Loaded -> {
                    LoadedLyricsBody(
                        state = lyricsState,
                        positionMs = positionMs,
                        isPlaying = isPlaying,
                        offsetMs = offsetMs,
                        settings = settings,
                        onSeek = onSeek,
                        onRetry = onRetry,
                        modifier = Modifier.weight(1f).fillMaxWidth(),
                    )
                }
            }
        }

        // In-tree animated Lyrics Provider bottom sheet modal (keeps keepScreenOn active & blocks pass-through touches).
        LyricsProviderPickerSheet(
            visible = pickerOpen,
            settings = settings,
            selectedProvider = selectedProvider,
            activeResultProviderId = activeLoaded?.result?.providerId,
            providerStatuses = providerStatuses,
            onDismiss = { pickerOpen = false },
            onSelectProvider = { id ->
                pickerOpen = false
                onSelectProvider(id)
            },
            onRetry = {
                pickerOpen = false
                onRetry()
            },
            onManageSources = {
                pickerOpen = false
                onManageSources()
            },
        )
    }
}

@Composable
private fun LyricsTopControlsRow(
    loaded: LyricsUiState.Loaded?,
    offsetMs: Int,
    providerPillLabel: String,
    isManualProvider: Boolean,
    onOpenPicker: () -> Unit,
    onToggleTranslation: () -> Unit,
) {
    Column(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (loaded != null) {
                val result = loaded.result
                val syncBadge = when (result.syncType) {
                    LyricsSyncType.WORD_SYNCED -> "WORD SYNC"
                    LyricsSyncType.LINE_SYNCED -> "LINE SYNC"
                    LyricsSyncType.PLAIN -> "PLAIN"
                    LyricsSyncType.INSTRUMENTAL -> "INST"
                }
                Text(
                    text = syncBadge,
                    style = MaterialTheme.typography.labelSmall.copy(
                        letterSpacing = 0.6.sp,
                        fontWeight = FontWeight.Bold,
                    ),
                    color = if (result.isSynced) BitChordRed else Color.White.copy(alpha = 0.68f),
                    maxLines = 1,
                    softWrap = false,
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(Color.White.copy(alpha = 0.08f))
                        .padding(horizontal = 7.dp, vertical = 4.dp),
                )
                if (offsetMs != 0 && result.isSynced) {
                    val sign = if (offsetMs > 0) "+" else ""
                    Text(
                        text = "${sign}${offsetMs}ms",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White.copy(alpha = 0.65f),
                        maxLines = 1,
                        softWrap = false,
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(Color.White.copy(alpha = 0.06f))
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                    )
                }
            }

            Spacer(Modifier.weight(1f))

            // Provider selector pill — always visible, truncates cleanly on narrow phones.
            Box(
                modifier = Modifier
                    .weight(1f, fill = false)
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(10.dp))
                    .clickable(onClick = onOpenPicker)
                    .testTag("lyrics_provider_button"),
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (isManualProvider) BitChordRed.copy(alpha = 0.22f)
                            else Color.White.copy(alpha = 0.09f),
                        )
                        .border(
                            0.5.dp,
                            if (isManualProvider) BitChordRed.copy(alpha = 0.58f)
                            else Color.White.copy(alpha = 0.16f),
                            RoundedCornerShape(10.dp),
                        )
                        .padding(start = 10.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = providerPillLabel,
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = if (isManualProvider) BitChordRed else Color.White,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        softWrap = false,
                    )
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_down),
                        contentDescription = "Choose lyrics provider",
                        tint = if (isManualProvider) BitChordRed else Color.White.copy(alpha = 0.78f),
                        modifier = Modifier.size(14.dp),
                    )
                }
            }

            if (loaded != null) {
                Box(
                    modifier = Modifier
                        .minimumInteractiveComponentSize()
                        .clip(RoundedCornerShape(10.dp))
                        .clickable(enabled = !loaded.translating, onClick = onToggleTranslation)
                        .testTag("lyrics_translate_button"),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(10.dp))
                            .background(
                                if (loaded.showingTranslation) BitChordRed.copy(alpha = 0.25f)
                                else Color.White.copy(alpha = 0.08f),
                            )
                            .border(
                                0.5.dp,
                                if (loaded.showingTranslation) BitChordRed.copy(alpha = 0.6f)
                                else Color.White.copy(alpha = 0.14f),
                                RoundedCornerShape(10.dp),
                            )
                            .padding(horizontal = 10.dp, vertical = 6.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        if (loaded.translating) {
                            CircularProgressIndicator(
                                color = Color.White,
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(14.dp),
                            )
                        } else {
                            Text(
                                text = if (loaded.showingTranslation) "Original" else "Translate",
                                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = if (loaded.showingTranslation) BitChordRed else Color.White,
                                maxLines = 1,
                                softWrap = false,
                            )
                        }
                    }
                }
            }
        }

        loaded?.translateError?.let { err ->
            Text(
                text = err,
                style = MaterialTheme.typography.labelSmall,
                color = BitChordRed,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
    }
}

@Composable
private fun LoadedLyricsBody(
    state: LyricsUiState.Loaded,
    positionMs: Long,
    isPlaying: Boolean,
    offsetMs: Int,
    settings: LyricsSettings,
    onSeek: (Long) -> Unit,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val result = state.result
    // Interpolated playback clock read exclusively inside drawWithContent for 60/120fps
    // word sweeps without recomposing any lyric row. Key by providerId too so switching sources resets cleanly.
    val livePosMs = remember(result.trackId, result.providerId) { mutableLongStateOf(positionMs) }
    var anchorPosMs by remember(result.trackId, result.providerId) { mutableLongStateOf(positionMs) }
    var anchorNanos by remember(result.trackId, result.providerId) { mutableLongStateOf(System.nanoTime()) }
    var activeIdx by remember(result.trackId, result.providerId) {
        mutableIntStateOf(
            if (result.isSynced) findActiveLyricIndex(result.lines, positionMs, offsetMs) else -1,
        )
    }

    // Frame-paced clock runs only while actively playing word-synced lyrics.
    LaunchedEffect(result.trackId, result.providerId, result.syncType, isPlaying) {
        if (isPlaying && result.syncType == LyricsSyncType.WORD_SYNCED) {
            while (true) {
                withFrameNanos {
                    val elapsedMs = ((System.nanoTime() - anchorNanos) / 1_000_000L).coerceAtLeast(0L)
                    livePosMs.longValue = anchorPosMs + elapsedMs
                }
            }
        }
    }

    // Sync anchor and schedule exact active-line wake-up on the next line boundary.
    LaunchedEffect(result, positionMs, offsetMs, isPlaying) {
        anchorPosMs = positionMs
        anchorNanos = System.nanoTime()
        livePosMs.longValue = positionMs
        if (!result.isSynced) {
            activeIdx = -1
            return@LaunchedEffect
        }
        var current = findActiveLyricIndex(result.lines, positionMs, offsetMs)
        activeIdx = current
        if (!isPlaying) return@LaunchedEffect
        while (true) {
            val nextIdx = current + 1
            if (nextIdx !in result.lines.indices) break
            val elapsedMs = ((System.nanoTime() - anchorNanos) / 1_000_000L).coerceAtLeast(0L)
            val nowEffective = anchorPosMs + elapsedMs + offsetMs
            val waitMs = result.lines[nextIdx].startMs - nowEffective
            if (waitMs > 0L) {
                delay(waitMs.coerceAtMost(60_000L))
            }
            val nowAfter = anchorPosMs + ((System.nanoTime() - anchorNanos) / 1_000_000L).coerceAtLeast(0L)
            current = findActiveLyricIndex(result.lines, nowAfter, offsetMs)
            activeIdx = current
        }
    }

    val listState = rememberLazyListState()
    var lastUserScrollMs by remember { mutableLongStateOf(0L) }
    var isProgrammaticScroll by remember { mutableStateOf(false) }

    LaunchedEffect(listState.isScrollInProgress) {
        if (listState.isScrollInProgress && !isProgrammaticScroll) {
            lastUserScrollMs = System.currentTimeMillis()
        }
    }

    // Smoothly center the active line (~38% down the viewport) with FastOutSlowInEasing.
    LaunchedEffect(activeIdx, result.trackId, result.providerId) {
        if (!result.isSynced || activeIdx < 0) return@LaunchedEffect
        val sinceUser = System.currentTimeMillis() - lastUserScrollMs
        if (sinceUser < 4_000L) {
            delay(4_100L - sinceUser)
            if (listState.isScrollInProgress) return@LaunchedEffect
        }
        val layoutInfo = listState.layoutInfo
        val viewportHeight = layoutInfo.viewportEndOffset - layoutInfo.viewportStartOffset
        val targetAnchor = (viewportHeight * 0.36f).toInt()
        val visible = layoutInfo.visibleItemsInfo.firstOrNull { it.index == activeIdx }
        isProgrammaticScroll = true
        try {
            if (visible != null) {
                val delta = (visible.offset - layoutInfo.viewportStartOffset) - targetAnchor
                if (kotlin.math.abs(delta) > 6) {
                    listState.animateScrollBy(
                        value = delta.toFloat(),
                        animationSpec = tween(durationMillis = 480, easing = FastOutSlowInEasing),
                    )
                }
            } else {
                listState.animateScrollToItem(
                    index = activeIdx,
                    scrollOffset = -targetAnchor,
                )
            }
        } finally {
            isProgrammaticScroll = false
        }
    }

    val uriHandler = LocalUriHandler.current

    Box(modifier = modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier
                .fillMaxSize()
                .testTag("lyrics_list"),
            contentPadding = PaddingValues(top = 24.dp, bottom = 72.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            itemsIndexed(
                items = result.lines,
                key = { idx, line -> "${result.trackId}_${result.providerId}_${idx}_${line.startMs}" },
            ) { idx, line ->
                    val isActive = result.isSynced && idx == activeIdx
                    val isPast = result.isSynced && activeIdx >= 0 && idx < activeIdx
                    LyricLineItem(
                        line = line,
                        livePosMs = livePosMs,
                        offsetMs = offsetMs,
                        isSynced = result.isSynced,
                        isActive = isActive,
                        isPast = isPast,
                        showingTranslation = state.showingTranslation,
                        settings = settings,
                        onClick = if (result.isSynced) {
                            {
                                val seekTarget = (line.startMs - offsetMs).coerceAtLeast(0L)
                                onSeek(seekTarget)
                            }
                        } else null,
                    )
                }

                item(key = "lyrics_credit_footer") {
                    LyricsAttributionFooter(
                        result = result,
                        onOpenUrl = { url -> runCatching { uriHandler.openUri(url) } },
                        onRetry = onRetry,
                    )
                }
            }

        // Soft top/bottom fade masks for Apple Music-style depth
        Box(
            modifier = Modifier
                .align(Alignment.TopCenter)
                .fillMaxWidth()
                .height(22.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color(0xFF140B0D), Color.Transparent),
                    ),
                ),
        )
        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(28.dp)
                .background(
                    Brush.verticalGradient(
                        listOf(Color.Transparent, Color(0xFF040405)),
                    ),
                ),
        )
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LyricLineItem(
    line: LyricLine,
    livePosMs: LongState,
    offsetMs: Int,
    isSynced: Boolean,
    isActive: Boolean,
    isPast: Boolean,
    showingTranslation: Boolean,
    settings: LyricsSettings,
    onClick: (() -> Unit)?,
) {
    val isSecondVoice = line.agent?.lowercase()?.contains("2") == true
    val alignEnd = isSecondVoice || line.isRtl
    val horizontalAlign = if (alignEnd) Alignment.End else Alignment.Start
    val textAlign = if (alignEnd) TextAlign.End else TextAlign.Start
    val layoutDir = if (line.isRtl) LayoutDirection.Rtl else LayoutDirection.Ltr
    val density = LocalDensity.current
    val shiftPx = remember(density) { with(density) { 4.dp.toPx() } }
    val sweepFeatherPx = remember(density) { with(density) { 14.dp.toPx() } }

    // GPU-only animations inside graphicsLayer — zero layout/measure thrash per frame.
    val animScale by animateFloatAsState(
        targetValue = when {
            !isSynced -> 1f
            isActive -> 1.04f
            else -> 0.97f
        },
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "lyricScale",
    )
    val animAlpha by animateFloatAsState(
        targetValue = when {
            !isSynced -> 0.88f
            isActive -> 1f
            isPast -> 0.30f
            else -> 0.40f
        },
        animationSpec = tween(durationMillis = 320, easing = FastOutSlowInEasing),
        label = "lyricAlpha",
    )
    val animShiftY by animateFloatAsState(
        targetValue = when {
            !isSynced || isActive -> 0f
            isPast -> -shiftPx
            else -> shiftPx
        },
        animationSpec = tween(durationMillis = 340, easing = FastOutSlowInEasing),
        label = "lyricShift",
    )

    val fontSize = when {
        line.isBackground -> 16.sp
        isSynced -> 22.sp
        else -> 18.sp
    }
    val lineFontStyle = if (line.isBackground || settings.fontItalic) FontStyle.Italic else FontStyle.Normal
    val lineDecoration = if (settings.fontUnderline) TextDecoration.Underline else TextDecoration.None
    val lineShadow = remember(settings.fontShadow) {
        if (settings.fontShadow) {
            Shadow(
                color = Color.Black.copy(alpha = 0.9f),
                offset = Offset(1.5f, 2.5f),
                blurRadius = 6f,
            )
        } else {
            null
        }
    }
    val activeWeight = if (settings.fontBold) FontWeight.ExtraBold else FontWeight.SemiBold
    val inactiveWeight = when {
        settings.fontBold -> FontWeight.Bold
        isActive || !isSynced -> FontWeight.SemiBold
        else -> FontWeight.Medium
    }

    CompositionLocalProvider(LocalLayoutDirection provides layoutDir) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(10.dp))
                .let { mod -> if (onClick != null) mod.clickable(onClick = onClick) else mod }
                .padding(horizontal = 4.dp, vertical = 4.dp)
                .padding(
                    start = if (line.isBackground && !alignEnd) 18.dp else 0.dp,
                    end = if (line.isBackground && alignEnd) 18.dp else 0.dp,
                )
                .graphicsLayer {
                    scaleX = animScale
                    scaleY = animScale
                    alpha = animAlpha
                    translationY = animShiftY
                    transformOrigin = if (alignEnd) TransformOrigin(1f, 0.5f) else TransformOrigin(0f, 0.5f)
                },
            horizontalAlignment = horizontalAlign,
        ) {
            if (isActive && line.syllables.size > 1) {
                // Each FlowRow item is strictly one complete word so wrapping never splits mid-word.
                val wordGroups = remember(line.syllables) { groupSyllablesIntoWords(line.syllables) }
                val wordStyle = remember(fontSize, activeWeight, lineFontStyle, lineDecoration, lineShadow, textAlign) {
                    TextStyle(
                        fontSize = fontSize,
                        lineHeight = (fontSize.value + 7).sp,
                        fontWeight = activeWeight,
                        fontStyle = lineFontStyle,
                        textDecoration = lineDecoration,
                        shadow = lineShadow,
                        color = Color.White,
                        textAlign = textAlign,
                    )
                }
                FlowRow(
                    horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Start,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    wordGroups.forEach { word ->
                        val wordText = remember(word) {
                            buildString {
                                word.syllables.forEachIndexed { idx, syl ->
                                    append(if (idx == word.syllables.lastIndex) syl.text.trimEnd() else syl.text)
                                }
                                if (word.trailingSpace) append(" ")
                            }
                        }
                        val wordTiming = remember(word) {
                            val totalChars = word.syllables.sumOf { it.text.trim().length }.coerceAtLeast(1)
                            var accChars = 0
                            word.syllables.map { syl ->
                                val len = syl.text.trim().length
                                val fracStart = accChars.toFloat() / totalChars.toFloat()
                                accChars += len
                                val fracEnd = accChars.toFloat() / totalChars.toFloat()
                                Triple(syl.startMs, syl.endMs, fracStart to fracEnd)
                            }
                        }
                        val dimColor = Color.White.copy(alpha = 0.38f)
                        Text(
                            text = wordText,
                            style = wordStyle,
                            softWrap = false,
                            modifier = Modifier
                                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
                                .drawWithContent {
                                    drawContent()
                                    val nowMs = livePosMs.longValue + offsetMs
                                    val firstStart = wordTiming.first().first
                                    val lastEnd = wordTiming.last().second
                                    val progress = when {
                                        nowMs <= firstStart -> 0f
                                        nowMs >= lastEnd -> 1f
                                        else -> {
                                            var p = 0f
                                            for ((sMs, eMs, range) in wordTiming) {
                                                if (nowMs >= eMs) {
                                                    p = range.second
                                                } else if (nowMs > sMs && eMs > sMs) {
                                                    val local = ((nowMs - sMs).toFloat() / (eMs - sMs).toFloat()).coerceIn(0f, 1f)
                                                    p = range.first + (range.second - range.first) * local
                                                    break
                                                } else {
                                                    p = range.first
                                                    break
                                                }
                                            }
                                            p.coerceIn(0f, 1f)
                                        }
                                    }
                                    if (progress <= 0f) {
                                        drawRect(color = dimColor, blendMode = BlendMode.DstIn)
                                    } else if (progress < 1f) {
                                        val sweepX = size.width * progress
                                        val maxW = size.width.coerceAtLeast(1f)
                                        val maskBrush = if (line.isRtl) {
                                            val rightEdge = size.width - sweepX
                                            val sx = (rightEdge - sweepFeatherPx).coerceIn(0f, maxW - 1f)
                                            val ex = (rightEdge + sweepFeatherPx).coerceIn(sx + 1f, maxW)
                                            Brush.horizontalGradient(
                                                colors = listOf(dimColor, Color.White),
                                                startX = sx,
                                                endX = ex,
                                            )
                                        } else {
                                            val sx = (sweepX - sweepFeatherPx).coerceIn(0f, maxW - 1f)
                                            val ex = (sweepX + sweepFeatherPx).coerceIn(sx + 1f, maxW)
                                            Brush.horizontalGradient(
                                                colors = listOf(Color.White, dimColor),
                                                startX = sx,
                                                endX = ex,
                                            )
                                        }
                                        drawRect(brush = maskBrush, blendMode = BlendMode.DstIn)
                                    }
                                },
                        )
                    }
                }
            } else {
                Text(
                    text = line.text,
                    style = TextStyle(
                        fontSize = fontSize,
                        lineHeight = (fontSize.value + 7).sp,
                        fontWeight = inactiveWeight,
                        fontStyle = lineFontStyle,
                        textDecoration = lineDecoration,
                        shadow = lineShadow,
                        color = Color.White,
                        textAlign = textAlign,
                    ),
                    modifier = Modifier.fillMaxWidth(),
                )
            }

            if (showingTranslation && !line.translation.isNullOrBlank()) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = line.translation,
                    style = MaterialTheme.typography.bodyMedium.copy(
                        fontStyle = lineFontStyle,
                        shadow = lineShadow,
                    ),
                    color = if (isActive) BitChordRed.copy(alpha = 0.94f) else Color.White.copy(alpha = 0.72f),
                    textAlign = textAlign,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }
    }
}

internal data class WordGroup(
    val syllables: List<LyricSyllable>,
    val trailingSpace: Boolean,
)

internal fun groupSyllablesIntoWords(
    syllables: List<LyricSyllable>,
): List<WordGroup> {
    val groups = mutableListOf<WordGroup>()
    var current = mutableListOf<LyricSyllable>()
    for ((idx, syl) in syllables.withIndex()) {
        val startsWithSpace = syl.text.firstOrNull()?.isWhitespace() == true
        if (startsWithSpace && current.isNotEmpty()) {
            groups.add(WordGroup(current.toList(), trailingSpace = true))
            current = mutableListOf()
        }
        val cleaned = if (startsWithSpace) syl.copy(text = syl.text.trimStart()) else syl
        if (cleaned.text.isNotEmpty()) {
            current.add(cleaned)
        }
        val endsWithSpace = cleaned.text.lastOrNull()?.isWhitespace() == true
        val isLast = idx == syllables.lastIndex
        if (endsWithSpace && current.isNotEmpty()) {
            groups.add(WordGroup(current.toList(), trailingSpace = !isLast))
            current = mutableListOf()
        }
    }
    if (current.isNotEmpty()) {
        groups.add(WordGroup(current.toList(), trailingSpace = false))
    }
    return groups
}

@Composable
private fun LyricsAttributionFooter(
    result: LyricsResult,
    onOpenUrl: (String) -> Unit,
    onRetry: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 18.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        val creditText = buildString {
            append("Lyrics by ").append(result.providerLabel)
            result.submitter?.let { credit ->
                if (result.providerId == LyricsProviderId.YOUTUBE_MUSIC) {
                    append(" · Source: ").append(credit)
                } else {
                    append(" · Submitted by ").append(credit)
                }
            }
        }
        val clickableUrl = result.sourceUrl?.takeIf { it.startsWith("https://") }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = creditText,
                style = MaterialTheme.typography.labelSmall.copy(
                    textDecoration = if (clickableUrl != null) TextDecoration.Underline else TextDecoration.None,
                ),
                color = if (clickableUrl != null) Color.White.copy(alpha = 0.78f) else Color.White.copy(alpha = 0.52f),
                modifier = if (clickableUrl != null) {
                    Modifier
                        .clickable { onOpenUrl(clickableUrl) }
                        .padding(vertical = 4.dp)
                } else {
                    Modifier.padding(vertical = 4.dp)
                },
            )
            Text(
                text = "Refresh",
                style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                color = BitChordRed,
                modifier = Modifier
                    .clickable(onClick = onRetry)
                    .padding(vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun LyricsProviderPickerSheet(
    visible: Boolean,
    settings: LyricsSettings,
    selectedProvider: LyricsProviderId?,
    activeResultProviderId: LyricsProviderId?,
    providerStatuses: Map<LyricsProviderId, LyricsAttemptStatus>,
    onDismiss: () -> Unit,
    onSelectProvider: (LyricsProviderId?) -> Unit,
    onRetry: () -> Unit,
    onManageSources: () -> Unit,
) {
    AnimatedVisibility(
        visible = visible,
        enter = fadeIn(tween(180)),
        exit = fadeOut(tween(150)),
        modifier = Modifier.fillMaxSize(),
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color.Black.copy(alpha = 0.62f))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = onDismiss,
                ),
            contentAlignment = Alignment.BottomCenter,
        ) {
            AnimatedVisibility(
                visible = visible,
                enter = slideInVertically(tween(220, easing = FastOutSlowInEasing)) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(180, easing = FastOutSlowInEasing)) { it } + fadeOut(tween(140)),
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp))
                        .background(Color(0xFF161618))
                        .border(
                            width = 0.8.dp,
                            color = Color.White.copy(alpha = 0.12f),
                            shape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp),
                        )
                        .clickable(
                            interactionSource = remember { MutableInteractionSource() },
                            indication = null,
                            onClick = {},
                        )
                        .padding(top = 10.dp, bottom = 14.dp)
                        .testTag("lyrics_provider_sheet"),
                ) {
                    // Subtle handle bar
                    Box(
                        modifier = Modifier
                            .align(Alignment.CenterHorizontally)
                            .size(width = 36.dp, height = 4.dp)
                            .clip(CircleShape)
                            .background(Color.White.copy(alpha = 0.24f)),
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(start = 18.dp, end = 6.dp, top = 8.dp, bottom = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Lyrics Provider",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                            color = Color.White,
                            modifier = Modifier.weight(1f),
                        )
                        TextButton(
                            onClick = onRetry,
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("lyrics_picker_retry_button"),
                        ) {
                            Text("Retry", color = BitChordRed, fontWeight = FontWeight.SemiBold)
                        }
                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.testTag("lyrics_picker_close_button"),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = "Close provider picker",
                                tint = Color.White.copy(alpha = 0.78f),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    }

                    // Auto (Priority Order)
                    val isAutoSelected = selectedProvider == null
                    val autoSubtitle = if (isAutoSelected && activeResultProviderId != null) {
                        "Using ${activeResultProviderId.displayName} · Tries enabled sources in order"
                    } else {
                        "Tries enabled sources in priority order"
                    }
                    LyricsProviderRow(
                        title = "Auto (Priority Order)",
                        subtitle = autoSubtitle,
                        status = null,
                        selected = isAutoSelected,
                        onClick = { onSelectProvider(null) },
                        testTag = "lyrics_provider_option_auto",
                    )

                    HorizontalDivider(
                        color = Color.White.copy(alpha = 0.08f),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
                    )

                    val enabledProviders = settings.providers.filter { it.enabled }
                    if (enabledProviders.isEmpty()) {
                        Text(
                            text = "All lyrics providers are disabled. Tap Manage Sources to enable one.",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.6f),
                            modifier = Modifier.padding(horizontal = 18.dp, vertical = 14.dp),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp),
                            contentPadding = PaddingValues(vertical = 2.dp),
                        ) {
                            items(
                                items = enabledProviders,
                                key = { it.id.name },
                            ) { cfg ->
                                val status = providerStatuses[cfg.id]
                                val isRowSelected = selectedProvider == cfg.id
                                val isActiveInAuto = isAutoSelected && activeResultProviderId == cfg.id
                                LyricsProviderRow(
                                    title = cfg.id.displayName,
                                    subtitle = cfg.id.description,
                                    status = status,
                                    selected = isRowSelected,
                                    activeInAuto = isActiveInAuto,
                                    onClick = { onSelectProvider(cfg.id) },
                                    testTag = "lyrics_provider_option_${cfg.id.name.lowercase()}",
                                )
                            }
                        }
                    }

                    HorizontalDivider(
                        color = Color.White.copy(alpha = 0.08f),
                        modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
                    )

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp),
                    ) {
                        OutlinedButton(
                            onClick = onManageSources,
                            shape = RoundedCornerShape(12.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("lyrics_manage_sources_button"),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_settings),
                                contentDescription = null,
                                tint = Color.White.copy(alpha = 0.85f),
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = "Manage Sources",
                                color = Color.White,
                                style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun LyricsProviderRow(
    title: String,
    subtitle: String,
    status: LyricsAttemptStatus?,
    selected: Boolean,
    activeInAuto: Boolean = false,
    onClick: () -> Unit,
    testTag: String,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .background(
                when {
                    selected -> BitChordRed.copy(alpha = 0.14f)
                    activeInAuto -> Color.White.copy(alpha = 0.05f)
                    else -> Color.Transparent
                },
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 8.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            modifier = Modifier
                .size(10.dp)
                .clip(CircleShape)
                .background(
                    when {
                        selected -> BitChordRed
                        activeInAuto -> BitChordRed.copy(alpha = 0.65f)
                        else -> Color.White.copy(alpha = 0.18f)
                    },
                ),
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = title,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontWeight = if (selected || activeInAuto) FontWeight.Bold else FontWeight.Medium,
                ),
                color = if (selected) BitChordRed else Color.White,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = Color.White.copy(alpha = 0.54f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        status?.let { st ->
            val (badgeBg, badgeFg) = when (st) {
                LyricsAttemptStatus.WORD_SYNCED, LyricsAttemptStatus.LINE_SYNCED ->
                    BitChordRed.copy(alpha = 0.2f) to BitChordRed
                LyricsAttemptStatus.PLAIN, LyricsAttemptStatus.INSTRUMENTAL ->
                    Color.White.copy(alpha = 0.12f) to Color.White.copy(alpha = 0.85f)
                LyricsAttemptStatus.NO_MATCH ->
                    Color.White.copy(alpha = 0.07f) to Color.White.copy(alpha = 0.48f)
                LyricsAttemptStatus.RATE_LIMITED ->
                    Color(0x33F59E0B) to Color(0xFFFBBF24)
                LyricsAttemptStatus.ERROR ->
                    Color(0x33EF4444) to Color(0xFFF87171)
            }
            Text(
                text = st.label,
                style = MaterialTheme.typography.labelSmall.copy(
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                ),
                color = badgeFg,
                maxLines = 1,
                softWrap = false,
                modifier = Modifier
                    .clip(RoundedCornerShape(6.dp))
                    .background(badgeBg)
                    .padding(horizontal = 7.dp, vertical = 3.dp),
            )
        }
    }
}

@Composable
private fun CenteredLyricsNotice(
    title: String,
    subtitle: String,
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String? = null,
    onSecondary: (() -> Unit)? = null,
    tertiaryLabel: String? = null,
    onTertiary: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier.fillMaxSize(),
        contentAlignment = Alignment.Center,
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.padding(horizontal = 24.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_music_note),
                contentDescription = null,
                tint = Color.White.copy(alpha = 0.45f),
                modifier = Modifier.size(36.dp),
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.Bold),
                color = Color.White,
                textAlign = TextAlign.Center,
            )
            Text(
                text = subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.62f),
                textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(4.dp))
            Row(
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Button(
                    onClick = onPrimary,
                    colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(primaryLabel, color = Color.White, maxLines = 1)
                }
                if (secondaryLabel != null && onSecondary != null) {
                    OutlinedButton(
                        onClick = onSecondary,
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Text(secondaryLabel, color = Color.White, maxLines = 1)
                    }
                }
            }
            if (tertiaryLabel != null && onTertiary != null) {
                TextButton(
                    onClick = onTertiary,
                    modifier = Modifier.heightIn(min = 48.dp),
                ) {
                    Text(tertiaryLabel, color = BitChordRed)
                }
            }
        }
    }
}
