package com.bitchord.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.gestures.scrollBy
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.zIndex
import com.bitchord.app.R
import com.bitchord.app.model.LyricsAttemptStatus
import com.bitchord.app.model.LyricsProviderId
import com.bitchord.app.model.LyricsSettings
import com.bitchord.app.model.LyricsUiState
import com.bitchord.app.model.PlaybackSnapshot
import com.bitchord.app.model.Playlist
import com.bitchord.app.model.RepeatMode
import com.bitchord.app.model.Track
import com.bitchord.app.model.formatDuration
import com.bitchord.app.ui.components.LyricsPreviewStrip
import com.bitchord.app.ui.components.LyricsView
import com.bitchord.app.ui.components.TrackArtwork
import com.bitchord.app.ui.theme.BitChordRed
import com.bitchord.app.ui.theme.MonoFontFamily

private enum class PlayerPanel { ARTWORK, LYRICS, QUEUE }

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun PlayerSheet(
    playback: PlaybackSnapshot,
    playlists: List<Playlist> = emptyList(),
    lyricsSettings: LyricsSettings = LyricsSettings(),
    lyricsState: LyricsUiState = LyricsUiState.Idle,
    selectedLyricsProvider: LyricsProviderId? = null,
    lyricsProviderStatuses: Map<LyricsProviderId, LyricsAttemptStatus> = emptyMap(),
    isDownloading: Boolean = false,
    downloadProgress: Int = 0,
    onDownload: (() -> Unit)? = null,
    onDownloadTrack: (Track) -> Unit = {},
    onPlayNext: (Track) -> Unit = {},
    onAddTrackToPlaylist: (String, Track) -> Unit = { _, _ -> },
    onCreatePlaylistAndAdd: (String, Track) -> Unit = { _, _ -> },
    onRetryLyrics: () -> Unit = {},
    onToggleLyricsTranslation: () -> Unit = {},
    onSelectLyricsProvider: (LyricsProviderId?) -> Unit = {},
    onOpenLyricsSourcesSettings: () -> Unit = {},
    onClose: () -> Unit,
    onTogglePlay: () -> Unit,
    onPrev: () -> Unit,
    onNext: () -> Unit,
    onSeek: (Long) -> Unit,
    onToggleShuffle: () -> Unit,
    onCycleRepeat: () -> Unit,
    onPlayQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onClearUpcoming: () -> Unit,
) {
    var activePanel by remember { mutableStateOf(PlayerPanel.ARTWORK) }
    val shownPanel = if (!lyricsSettings.enabled && activePanel == PlayerPanel.LYRICS) {
        PlayerPanel.ARTWORK
    } else {
        activePanel
    }
    var addToPlaylistTarget by remember { mutableStateOf<Track?>(null) }
    var queueOptionsTarget by remember { mutableStateOf<Pair<Int, Track>?>(null) }

    BackHandler {
        if (shownPanel != PlayerPanel.ARTWORK) activePanel = PlayerPanel.ARTWORK else onClose()
    }

    val track = playback.currentTrack ?: return
    val artScale by animateFloatAsState(
        targetValue = if (playback.isPlaying) 1f else 0.92f,
        animationSpec = tween(220),
        label = "playerArtScale",
    )

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(
                Brush.verticalGradient(
                    colors = listOf(
                        Color(0xFF1A0D10),
                        Color(0xFF0B0B0D),
                        Color(0xFF000000),
                    ),
                ),
            )
            // Consume all taps so nothing bleeds through to the Home screen behind Now Playing.
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = {},
            )
            .windowInsetsPadding(WindowInsets.statusBars)
            .windowInsetsPadding(WindowInsets.navigationBars)
            .testTag("now_playing_sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .widthIn(max = 560.dp)
                .align(Alignment.Center)
                .padding(horizontal = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            // Consistent top header across Now Playing, Lyrics, and Queue:
            // Close | Title | Add to Playlist | Download | Queue (QueueMusic)
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(top = 6.dp, bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier.testTag("player_close_button"),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_chevron_down),
                        contentDescription = stringResource(R.string.action_close),
                        tint = Color.White,
                        modifier = Modifier.size(30.dp),
                    )
                }

                Text(
                    text = when (shownPanel) {
                        PlayerPanel.QUEUE -> "UP NEXT"
                        PlayerPanel.LYRICS -> "LYRICS"
                        PlayerPanel.ARTWORK -> "NOW PLAYING"
                    },
                    style = MaterialTheme.typography.labelSmall.copy(
                        letterSpacing = 1.4.sp,
                        fontWeight = FontWeight.SemiBold,
                    ),
                    color = Color.White.copy(alpha = 0.7f),
                )

                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(
                        onClick = { addToPlaylistTarget = track },
                        modifier = Modifier.testTag("player_add_to_playlist_button"),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_playlist_add),
                            contentDescription = stringResource(R.string.action_add_to_playlist),
                            tint = Color.White,
                            modifier = Modifier.size(23.dp),
                        )
                    }

                    if (onDownload != null) {
                        IconButton(
                            onClick = onDownload,
                            enabled = !isDownloading,
                            modifier = Modifier.testTag("player_download_button"),
                        ) {
                            if (isDownloading) {
                                CircularProgressIndicator(
                                    progress = { (downloadProgress.coerceIn(0, 100)) / 100f },
                                    color = BitChordRed,
                                    strokeWidth = 2.5.dp,
                                    modifier = Modifier.size(22.dp),
                                )
                            } else {
                                Icon(
                                    painter = painterResource(R.drawable.ic_download),
                                    contentDescription = stringResource(R.string.action_download),
                                    tint = Color.White,
                                    modifier = Modifier.size(22.dp),
                                )
                            }
                        }
                    }

                    IconButton(
                        onClick = {
                            activePanel = if (shownPanel == PlayerPanel.QUEUE) {
                                PlayerPanel.ARTWORK
                            } else {
                                PlayerPanel.QUEUE
                            }
                        },
                        modifier = Modifier.testTag("player_queue_toggle_button"),
                    ) {
                        Icon(
                            painter = painterResource(if (shownPanel == PlayerPanel.QUEUE) R.drawable.ic_music_note else R.drawable.ic_queue),
                            contentDescription = stringResource(R.string.action_queue),
                            tint = if (shownPanel == PlayerPanel.QUEUE) BitChordRed else Color.White,
                            modifier = Modifier.size(23.dp),
                        )
                    }
                }
            }

            AnimatedContent(
                targetState = shownPanel,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                label = "playerBodySwitch",
            ) { panel ->
                when (panel) {
                    PlayerPanel.LYRICS -> {
                        LyricsView(
                            lyricsState = lyricsState,
                            positionMs = playback.positionMs,
                            isPlaying = playback.isPlaying,
                            offsetMs = lyricsSettings.offsetMs,
                            settings = lyricsSettings,
                            selectedProvider = selectedLyricsProvider,
                            providerStatuses = lyricsProviderStatuses,
                            onSeek = onSeek,
                            onRetry = onRetryLyrics,
                            onToggleTranslation = onToggleLyricsTranslation,
                            onSelectProvider = onSelectLyricsProvider,
                            onManageSources = onOpenLyricsSourcesSettings,
                            modifier = Modifier.fillMaxSize(),
                        )
                    }
                    PlayerPanel.ARTWORK -> {
                        Column(
                            modifier = Modifier.fillMaxSize(),
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.SpaceEvenly,
                        ) {
                            TrackArtwork(
                                uriString = if (track.isRemote) null else track.uriString,
                                artworkUrl = track.artworkUrl,
                                contentDescription = track.title,
                                shape = RoundedCornerShape(22.dp),
                                iconSize = 68.dp,
                                targetPx = 512,
                                modifier = Modifier
                                    .fillMaxWidth(if (lyricsSettings.enabled && lyricsSettings.showPreview) 0.76f else 0.84f)
                                    .widthIn(max = if (lyricsSettings.enabled && lyricsSettings.showPreview) 288.dp else 320.dp)
                                    .aspectRatio(1f)
                                    .scale(artScale),
                            )

                            Column(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalAlignment = Alignment.Start,
                            ) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.headlineSmall,
                                    color = Color.White,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Spacer(Modifier.height(4.dp))
                                val shownSource = playback.resolvedSourceBadge ?: track.sourceLabel
                                Text(
                                    text = "${track.artist} · $shownSource",
                                    style = MaterialTheme.typography.bodyLarge,
                                    color = Color.White.copy(alpha = 0.68f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }

                            if (lyricsSettings.enabled && lyricsSettings.showPreview) {
                                LyricsPreviewStrip(
                                    lyricsState = lyricsState,
                                    positionMs = playback.positionMs,
                                    offsetMs = lyricsSettings.offsetMs,
                                    settings = lyricsSettings,
                                    onOpenLyrics = { activePanel = PlayerPanel.LYRICS },
                                )
                            } else if (lyricsSettings.enabled) {
                                // Subtle text pill keeping full Lyrics reachable when preview strip is hidden
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.Start,
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .heightIn(min = 48.dp)
                                            .clip(RoundedCornerShape(20.dp))
                                            .background(Color.White.copy(alpha = 0.08f))
                                            .border(0.5.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(20.dp))
                                            .clickable { activePanel = PlayerPanel.LYRICS }
                                            .padding(horizontal = 16.dp),
                                        contentAlignment = Alignment.Center,
                                    ) {
                                        Text(
                                            text = "View Lyrics",
                                            style = MaterialTheme.typography.labelLarge.copy(fontWeight = FontWeight.SemiBold),
                                            color = Color.White.copy(alpha = 0.88f),
                                        )
                                    }
                                }
                            }

                            // Seek slider
                            val duration = maxOf(1L, playback.durationMs)
                            var dragging by remember { mutableStateOf(false) }
                            var dragMs by remember { mutableLongStateOf(0L) }
                            val shownPos = if (dragging) dragMs else playback.positionMs.coerceIn(0L, duration)

                            Column(modifier = Modifier.fillMaxWidth()) {
                                Slider(
                                    value = shownPos.toFloat(),
                                    onValueChange = {
                                        dragging = true
                                        dragMs = it.toLong()
                                    },
                                    onValueChangeFinished = {
                                        dragging = false
                                        onSeek(dragMs)
                                    },
                                    valueRange = 0f..duration.toFloat(),
                                    colors = SliderDefaults.colors(
                                        thumbColor = Color.White,
                                        activeTrackColor = BitChordRed,
                                        inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                                    ),
                                    modifier = Modifier.testTag("player_seek_slider"),
                                )
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        text = formatDuration(shownPos),
                                        fontFamily = MonoFontFamily,
                                        fontSize = 11.sp,
                                        color = Color.White.copy(alpha = 0.68f),
                                    )
                                    Text(
                                        text = formatDuration(playback.durationMs),
                                        fontFamily = MonoFontFamily,
                                        fontSize = 11.sp,
                                        color = Color.White.copy(alpha = 0.68f),
                                    )
                                }
                            }

                            // Transport controls
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(bottom = 16.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceEvenly,
                            ) {
                                IconButton(
                                    onClick = onToggleShuffle,
                                    modifier = Modifier.testTag("player_shuffle_button"),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_shuffle),
                                        contentDescription = stringResource(R.string.action_shuffle),
                                        tint = if (playback.shuffle) BitChordRed else Color.White.copy(alpha = 0.65f),
                                        modifier = Modifier.size(22.dp),
                                    )
                                }

                                IconButton(
                                    onClick = onPrev,
                                    modifier = Modifier
                                        .size(56.dp)
                                        .testTag("player_prev_button"),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_prev),
                                        contentDescription = stringResource(R.string.action_prev),
                                        tint = Color.White,
                                        modifier = Modifier.size(34.dp),
                                    )
                                }

                                Box(
                                    modifier = Modifier
                                        .size(72.dp)
                                        .clip(CircleShape)
                                        .background(Color.White)
                                        .clickable(onClick = onTogglePlay)
                                        .testTag("player_play_pause_button"),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    if (playback.isPreparing) {
                                        CircularProgressIndicator(
                                            color = BitChordRed,
                                            strokeWidth = 3.dp,
                                            modifier = Modifier.size(30.dp),
                                        )
                                    } else {
                                        Icon(
                                            painter = painterResource(
                                                if (playback.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                                            ),
                                            contentDescription = if (playback.isPlaying) {
                                                stringResource(R.string.action_pause)
                                            } else {
                                                stringResource(R.string.action_play)
                                            },
                                            tint = Color.Black,
                                            modifier = Modifier.size(36.dp),
                                        )
                                    }
                                }

                                IconButton(
                                    onClick = onNext,
                                    modifier = Modifier
                                        .size(56.dp)
                                        .testTag("player_next_button"),
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_next),
                                        contentDescription = stringResource(R.string.action_next),
                                        tint = Color.White,
                                        modifier = Modifier.size(34.dp),
                                    )
                                }

                                IconButton(
                                    onClick = onCycleRepeat,
                                    modifier = Modifier.testTag("player_repeat_button"),
                                ) {
                                    Icon(
                                        painter = painterResource(
                                            if (playback.repeatMode == RepeatMode.ONE) R.drawable.ic_repeat_one
                                            else R.drawable.ic_repeat,
                                        ),
                                        contentDescription = stringResource(R.string.action_repeat),
                                        tint = if (playback.repeatMode != RepeatMode.OFF) BitChordRed else Color.White.copy(alpha = 0.65f),
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                            }
                        }
                    }
                    PlayerPanel.QUEUE -> {
                        QueuePanel(
                            playback = playback,
                            onPlayQueueIndex = onPlayQueueIndex,
                            onMoveQueueItem = onMoveQueueItem,
                            onRemoveFromQueue = onRemoveFromQueue,
                            onClearUpcoming = onClearUpcoming,
                            onOpenOptions = { idx, item -> queueOptionsTarget = idx to item },
                        )
                    }
                }
            }
        }
    }

    addToPlaylistTarget?.let { targetTrack ->
        AddToPlaylistDialog(
            track = targetTrack,
            playlists = playlists,
            onDismiss = { addToPlaylistTarget = null },
            onSelectPlaylist = { plId ->
                onAddTrackToPlaylist(plId, targetTrack)
                addToPlaylistTarget = null
            },
            onCreateAndAdd = { name ->
                onCreatePlaylistAndAdd(name, targetTrack)
                addToPlaylistTarget = null
            },
        )
    }

    queueOptionsTarget?.let { (idx, targetTrack) ->
        AlertDialog(
            onDismissRequest = { queueOptionsTarget = null },
            title = {
                Text(
                    text = targetTrack.title,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    if (targetTrack.isRemote) {
                        QueueOptionRow(
                            label = stringResource(R.string.action_download),
                            iconRes = R.drawable.ic_download,
                            testTag = "queue_option_download",
                            onClick = {
                                queueOptionsTarget = null
                                onDownloadTrack(targetTrack)
                            },
                        )
                    }
                    QueueOptionRow(
                        label = stringResource(R.string.action_add_to_playlist),
                        iconRes = R.drawable.ic_playlist_add,
                        testTag = "queue_option_add_playlist",
                        onClick = {
                            queueOptionsTarget = null
                            addToPlaylistTarget = targetTrack
                        },
                    )
                    QueueOptionRow(
                        label = "Play next",
                        iconRes = R.drawable.ic_play,
                        testTag = "queue_option_play_next",
                        onClick = {
                            queueOptionsTarget = null
                            onPlayNext(targetTrack)
                        },
                    )
                    QueueOptionRow(
                        label = "Remove from queue",
                        iconRes = R.drawable.ic_delete,
                        tint = BitChordRed,
                        testTag = "queue_option_remove",
                        onClick = {
                            queueOptionsTarget = null
                            onRemoveFromQueue(idx)
                        },
                    )
                }
            },
            confirmButton = {
                TextButton(onClick = { queueOptionsTarget = null }) {
                    Text("Close")
                }
            },
        )
    }
}

private data class KeyedQueueItem(
    val stableKey: String,
    val originalIndex: Int,
    val track: Track,
)

private fun buildStableQueueKeys(queue: List<Track>): List<String> {
    val seen = HashMap<String, Int>(queue.size)
    return queue.map { item ->
        val count = seen[item.id] ?: 0
        seen[item.id] = count + 1
        "${item.id}#$count"
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun QueuePanel(
    playback: PlaybackSnapshot,
    onPlayQueueIndex: (Int) -> Unit,
    onMoveQueueItem: (Int, Int) -> Unit,
    onRemoveFromQueue: (Int) -> Unit,
    onClearUpcoming: () -> Unit,
    onOpenOptions: (Int, Track) -> Unit,
) {
    var searchQuery by remember { mutableStateOf("") }
    val trimmed = searchQuery.trim().lowercase()
    val filtering = trimmed.isNotEmpty()

    val listState = rememberLazyListState()
    val haptics = LocalHapticFeedback.current
    val density = LocalDensity.current
    val defaultRowHeightPx = remember(density) { with(density) { 66.dp.toPx() } }
    val edgeThresholdPx = remember(density) { with(density) { 72.dp.toPx() } }
    val maxAutoScrollPxPerFrame = remember(density) { with(density) { 14.dp.toPx() } }
    val dragElevationPx = remember(density) { with(density) { 14.dp.toPx() } }
    val rowSpacingPx = remember(density) { with(density) { 8.dp.toPx() } }

    // Maintain a local keyed working copy during an active drag so fast swaps never
    // cancel pointerInput or desync the active playing highlight before service echoes back.
    var draggingKey by remember { mutableStateOf<String?>(null) }
    var dragAccumulatedY by remember { mutableFloatStateOf(0f) }
    var measuredRowHeightPx by remember { mutableFloatStateOf(defaultRowHeightPx) }
    var localQueue by remember { mutableStateOf(emptyList<Pair<String, Track>>()) }
    var localQueueIndex by remember { mutableIntStateOf(playback.queueIndex) }

    val isActivelyDragging = draggingKey != null && !filtering
    val snapshotKeyed = remember(playback.queue) {
        val keys = buildStableQueueKeys(playback.queue)
        playback.queue.mapIndexed { idx, track -> keys[idx] to track }
    }
    LaunchedEffect(snapshotKeyed, playback.queueIndex, isActivelyDragging) {
        if (!isActivelyDragging) {
            localQueue = snapshotKeyed
            localQueueIndex = playback.queueIndex
        }
    }

    val activeQueue = if (isActivelyDragging) localQueue else snapshotKeyed
    val activeQueueIndex = if (isActivelyDragging) localQueueIndex else playback.queueIndex

    val indexedQueue = remember(activeQueue, trimmed) {
        activeQueue.mapIndexedNotNull { idx, (key, item) ->
            if (!filtering ||
                item.title.lowercase().contains(trimmed) ||
                item.artist.lowercase().contains(trimmed)
            ) {
                KeyedQueueItem(stableKey = key, originalIndex = idx, track = item)
            } else {
                null
            }
        }
    }

    // Cancel any active drag if the user starts filtering.
    LaunchedEffect(filtering) {
        if (filtering && draggingKey != null) {
            draggingKey = null
            dragAccumulatedY = 0f
        }
    }

    val currentOnMove by rememberUpdatedState(onMoveQueueItem)
    val currentRowHeight by rememberUpdatedState(measuredRowHeightPx)
    val currentQueueRef by rememberUpdatedState(activeQueue)
    val currentActiveIndexRef by rememberUpdatedState(activeQueueIndex)

    // Helper performing a single adjacent swap locally + notifying MusicService immediately.
    fun swapStep(from: Int, to: Int) {
        val list = localQueue.toMutableList()
        if (from !in list.indices || to !in list.indices || from == to) return
        val moved = list.removeAt(from)
        list.add(to, moved)
        localQueue = list
        localQueueIndex = when {
            from == localQueueIndex -> to
            from < localQueueIndex && to >= localQueueIndex -> localQueueIndex - 1
            from > localQueueIndex && to <= localQueueIndex -> localQueueIndex + 1
            else -> localQueueIndex
        }
        currentOnMove(from, to)
        haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
    }

    fun evaluateReorder() {
        val key = draggingKey ?: return
        val threshold = currentRowHeight.coerceAtLeast(48f)
        var currentFrom = localQueue.indexOfFirst { it.first == key }
        if (currentFrom < 0) return
        while (dragAccumulatedY > threshold && currentFrom < localQueue.lastIndex) {
            swapStep(currentFrom, currentFrom + 1)
            currentFrom += 1
            dragAccumulatedY -= threshold
        }
        while (dragAccumulatedY < -threshold && currentFrom > 0) {
            swapStep(currentFrom, currentFrom - 1)
            currentFrom -= 1
            dragAccumulatedY += threshold
        }
    }

    // Smooth auto-scroll loop when the dragged row approaches the top or bottom edge.
    LaunchedEffect(draggingKey) {
        val key = draggingKey ?: return@LaunchedEffect
        while (draggingKey == key) {
            var scrollDelta = 0f
            withFrameNanos {
                val layoutInfo = listState.layoutInfo
                val itemInfo = layoutInfo.visibleItemsInfo.firstOrNull { it.key == key }
                if (itemInfo != null) {
                    val draggedTop = itemInfo.offset + dragAccumulatedY
                    val draggedBottom = draggedTop + itemInfo.size
                    val vpStart = layoutInfo.viewportStartOffset.toFloat()
                    val vpEnd = layoutInfo.viewportEndOffset.toFloat()
                    if (draggedTop < vpStart + edgeThresholdPx && listState.canScrollBackward) {
                        val intensity = ((vpStart + edgeThresholdPx - draggedTop) / edgeThresholdPx).coerceIn(0.15f, 1f)
                        scrollDelta = -maxAutoScrollPxPerFrame * intensity
                    } else if (draggedBottom > vpEnd - edgeThresholdPx && listState.canScrollForward) {
                        val intensity = ((draggedBottom - (vpEnd - edgeThresholdPx)) / edgeThresholdPx).coerceIn(0.15f, 1f)
                        scrollDelta = maxAutoScrollPxPerFrame * intensity
                    }
                }
            }
            if (scrollDelta != 0f) {
                val consumed = listState.scrollBy(scrollDelta)
                if (consumed != 0f) {
                    dragAccumulatedY += consumed
                    evaluateReorder()
                }
            }
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = "Queue (${activeQueue.size})",
                style = MaterialTheme.typography.titleLarge,
                color = Color.White,
            )
            TextButton(
                onClick = onClearUpcoming,
                enabled = activeQueueIndex < activeQueue.lastIndex,
                modifier = Modifier.testTag("queue_clear_button"),
            ) {
                Text("Clear upcoming", color = BitChordRed)
            }
        }

        // Compact in-queue search bar
        OutlinedTextField(
            value = searchQuery,
            onValueChange = { searchQuery = it },
            placeholder = { Text("Filter queue...", maxLines = 1) },
            singleLine = true,
            shape = RoundedCornerShape(14.dp),
            leadingIcon = {
                Icon(
                    painter = painterResource(R.drawable.ic_search),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
            },
            trailingIcon = {
                if (searchQuery.isNotEmpty()) {
                    IconButton(onClick = { searchQuery = "" }) {
                        Icon(
                            painter = painterResource(R.drawable.ic_close),
                            contentDescription = stringResource(R.string.action_clear),
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            },
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 8.dp)
                .testTag("queue_search_input"),
        )

        if (indexedQueue.isEmpty()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = "No queued songs match \"$searchQuery\"",
                    style = MaterialTheme.typography.bodyMedium,
                    color = Color.White.copy(alpha = 0.6f),
                )
            }
        } else {
            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .testTag("queue_list"),
                contentPadding = PaddingValues(bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(
                    items = indexedQueue,
                    key = { _, entry -> entry.stableKey },
                ) { _, entry ->
                    val originalIdx = entry.originalIndex
                    val item = entry.track
                    val isCurrent = originalIdx == activeQueueIndex
                    val isDragging = draggingKey == entry.stableKey
                    val dragScale by animateFloatAsState(
                        targetValue = if (isDragging) 1.025f else 1f,
                        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                        label = "queueDragScale",
                    )
                    val dragElevation by animateFloatAsState(
                        targetValue = if (isDragging) dragElevationPx else 0f,
                        animationSpec = tween(durationMillis = 150, easing = FastOutSlowInEasing),
                        label = "queueDragElevation",
                    )
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .zIndex(if (isDragging) 2f else 0f)
                            .graphicsLayer {
                                translationY = if (isDragging) dragAccumulatedY else 0f
                                scaleX = dragScale
                                scaleY = dragScale
                                shadowElevation = dragElevation
                            }
                            .onSizeChanged { sz ->
                                if (sz.height > 0) measuredRowHeightPx = sz.height + rowSpacingPx
                            }
                            .heightIn(min = 58.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(
                                when {
                                    isDragging -> Color(0xFF2C161A)
                                    isCurrent -> BitChordRed.copy(alpha = 0.18f)
                                    else -> Color.White.copy(alpha = 0.06f)
                                },
                            )
                            .border(
                                if (isDragging) 1.dp else 0.5.dp,
                                when {
                                    isDragging -> BitChordRed
                                    isCurrent -> BitChordRed.copy(alpha = 0.35f)
                                    else -> Color.White.copy(alpha = 0.08f)
                                },
                                RoundedCornerShape(14.dp),
                            )
                            .combinedClickable(
                                onClick = { onPlayQueueIndex(originalIdx) },
                                onLongClick = { onOpenOptions(originalIdx, item) },
                            )
                            .padding(start = 2.dp, end = 2.dp, top = 6.dp, bottom = 6.dp)
                            .testTag("queue_item_$originalIdx"),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        // Instant drag-on-touch handle (=) — 48x48dp hit target, dimmed & disabled while filtering.
                        Box(
                            modifier = Modifier
                                .size(width = 48.dp, height = 48.dp)
                                .let { base ->
                                    if (filtering) {
                                        base
                                    } else {
                                        base.pointerInput(entry.stableKey) {
                                            detectVerticalDragGestures(
                                                onDragStart = {
                                                    localQueue = currentQueueRef
                                                    localQueueIndex = currentActiveIndexRef
                                                    draggingKey = entry.stableKey
                                                    dragAccumulatedY = 0f
                                                    haptics.performHapticFeedback(HapticFeedbackType.TextHandleMove)
                                                },
                                                onDragEnd = {
                                                    draggingKey = null
                                                    dragAccumulatedY = 0f
                                                },
                                                onDragCancel = {
                                                    draggingKey = null
                                                    dragAccumulatedY = 0f
                                                },
                                                onVerticalDrag = { change, dragAmount ->
                                                    change.consume()
                                                    if (draggingKey != entry.stableKey) return@detectVerticalDragGestures
                                                    dragAccumulatedY += dragAmount
                                                    evaluateReorder()
                                                },
                                            )
                                        }
                                    }
                                }
                                .testTag("queue_drag_handle_$originalIdx"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_drag_handle),
                                contentDescription = if (filtering) "Clear search to reorder" else "Drag to reorder",
                                tint = when {
                                    filtering -> Color.White.copy(alpha = 0.2f)
                                    isDragging -> BitChordRed
                                    else -> Color.White.copy(alpha = 0.56f)
                                },
                                modifier = Modifier.size(20.dp),
                            )
                        }

                        TrackArtwork(
                            uriString = if (item.isRemote) null else item.uriString,
                            artworkUrl = item.artworkUrl,
                            contentDescription = item.title,
                            modifier = Modifier.size(40.dp),
                            shape = RoundedCornerShape(8.dp),
                            iconSize = 18.dp,
                            targetPx = 96,
                        )

                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = item.title,
                                style = MaterialTheme.typography.titleSmall,
                                color = if (isCurrent) BitChordRed else Color.White,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = item.artist,
                                style = MaterialTheme.typography.bodySmall,
                                color = Color.White.copy(alpha = 0.62f),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }

                        IconButton(
                            onClick = { onRemoveFromQueue(originalIdx) },
                            modifier = Modifier.testTag("queue_remove_$originalIdx"),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = "Remove from queue",
                                tint = Color.White.copy(alpha = 0.7f),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun QueueOptionRow(
    label: String,
    iconRes: Int,
    tint: Color = Color.White,
    testTag: String,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 8.dp, vertical = 8.dp)
            .testTag(testTag),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            painter = painterResource(iconRes),
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(20.dp),
        )
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge,
            color = tint,
        )
    }
}

@Composable
private fun AddToPlaylistDialog(
    track: Track,
    playlists: List<Playlist>,
    onDismiss: () -> Unit,
    onSelectPlaylist: (String) -> Unit,
    onCreateAndAdd: (String) -> Unit,
) {
    var newName by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Add to playlist") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(
                    text = "${track.title} · ${track.artist}",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = newName,
                        onValueChange = { newName = it },
                        placeholder = { Text("New playlist name") },
                        singleLine = true,
                        modifier = Modifier
                            .weight(1f)
                            .testTag("add_playlist_new_name_input"),
                    )
                    Button(
                        onClick = { onCreateAndAdd(newName.trim().ifEmpty { "New Playlist" }) },
                        enabled = newName.isNotBlank(),
                        colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
                        shape = RoundedCornerShape(10.dp),
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .testTag("add_playlist_create_button"),
                    ) {
                        Text("Add")
                    }
                }
                if (playlists.isEmpty()) {
                    Text(
                        text = "No playlists yet — create one above.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 220.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        items(playlists, key = { it.id }) { pl ->
                            val alreadyIn = track.id in pl.trackIds
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 48.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(MaterialTheme.colorScheme.surfaceVariant)
                                    .clickable { onSelectPlaylist(pl.id) }
                                    .padding(horizontal = 12.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = pl.name,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.Medium),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Spacer(Modifier.width(8.dp))
                                Text(
                                    text = if (alreadyIn) "Added" else "${pl.trackIds.size}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (alreadyIn) BitChordRed else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Done")
            }
        },
    )
}
