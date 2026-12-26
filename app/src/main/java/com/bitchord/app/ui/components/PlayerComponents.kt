package com.bitchord.app.ui.components

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bitchord.app.R
import com.bitchord.app.data.ArtworkLoader
import com.bitchord.app.model.Playlist
import com.bitchord.app.model.Track
import com.bitchord.app.ui.theme.BitChordRed
import com.bitchord.app.ui.theme.BitChordRedLight

@Composable
fun BitChordLogo(
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
) {
    Box(
        modifier = modifier
            .size(size)
            .clip(RoundedCornerShape(size * 0.24f))
            .background(Brush.verticalGradient(listOf(BitChordRedLight, BitChordRed))),
        contentAlignment = Alignment.Center,
    ) {
        Image(
            painter = painterResource(R.drawable.ic_bitchord_foreground_opt),
            contentDescription = stringResource(R.string.app_name),
            contentScale = ContentScale.Crop,
            modifier = Modifier.fillMaxSize(),
        )
    }
}

@Composable
fun TrackArtwork(
    uriString: String?,
    contentDescription: String,
    modifier: Modifier = Modifier,
    artworkUrl: String? = null,
    shape: Shape = RoundedCornerShape(10.dp),
    iconSize: Dp = 20.dp,
    targetPx: Int = 192,
) {
    val context = LocalContext.current
    val cacheKey = if (!artworkUrl.isNullOrBlank()) artworkUrl else uriString
    var bitmap by remember(cacheKey) {
        mutableStateOf<Bitmap?>(ArtworkLoader.getCached(cacheKey))
    }

    LaunchedEffect(cacheKey) {
        if (cacheKey != null && bitmap == null) {
            bitmap = ArtworkLoader.load(
                context = context,
                localUriString = if (artworkUrl.isNullOrBlank()) uriString else null,
                artworkUrl = artworkUrl,
                targetPx = targetPx,
            )
        }
    }

    val currentBmp = bitmap
    if (currentBmp != null) {
        Image(
            bitmap = currentBmp.asImageBitmap(),
            contentDescription = contentDescription,
            contentScale = ContentScale.Crop,
            modifier = modifier
                .clip(shape)
                .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, shape),
        )
    } else {
        Box(
            modifier = modifier
                .clip(shape)
                .background(MaterialTheme.colorScheme.surfaceVariant)
                .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, shape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_music_note),
                contentDescription = contentDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(iconSize),
            )
        }
    }
}

@Composable
fun TrackRow(
    track: Track,
    isCurrent: Boolean,
    isPlaying: Boolean,
    playlists: List<Playlist>,
    onClick: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onAddToPlaylist: (String) -> Unit,
    onRemove: (() -> Unit)? = null,
    onSaveToLibrary: (() -> Unit)? = null,
    onDownload: (() -> Unit)? = null,
    removeLabel: String = "Remove from library",
) {
    var menuOpen by remember { mutableStateOf(false) }
    var playlistMenuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 64.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (isCurrent) BitChordRed.copy(alpha = 0.12f)
                else Color.Transparent,
            )
            .clickable(onClick = onClick)
            .padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp)
            .testTag("track_row_${track.id}"),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        TrackArtwork(
            uriString = if (track.isRemote) null else track.uriString,
            artworkUrl = track.artworkUrl,
            contentDescription = track.title,
            modifier = Modifier.size(46.dp),
            shape = RoundedCornerShape(10.dp),
            iconSize = 20.dp,
            targetPx = 128,
        )

        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleMedium.copy(
                    fontWeight = if (isCurrent) FontWeight.Bold else FontWeight.SemiBold,
                ),
                color = if (isCurrent) BitChordRed else MaterialTheme.colorScheme.onBackground,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = buildString {
                append(track.artist)
                if (track.durationMs > 0L) {
                    append(" · ")
                    append(track.durationText)
                }
                if (track.isRemote) {
                    append(" · ")
                    append(track.sourceLabel)
                }
            }
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }

        if (isCurrent) {
            Icon(
                painter = painterResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                contentDescription = if (isPlaying) "Playing" else "Paused",
                tint = BitChordRed,
                modifier = Modifier.size(18.dp),
            )
        }

        Box {
            IconButton(
                onClick = { menuOpen = true },
                modifier = Modifier.testTag("track_menu_${track.id}"),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_more),
                    contentDescription = stringResource(R.string.action_more),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(20.dp),
                )
            }
            DropdownMenu(
                expanded = menuOpen,
                onDismissRequest = { menuOpen = false },
            ) {
                DropdownMenuItem(
                    text = { Text("Play next") },
                    onClick = {
                        menuOpen = false
                        onPlayNext()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Add to queue") },
                    onClick = {
                        menuOpen = false
                        onAddToQueue()
                    },
                )
                if (onSaveToLibrary != null) {
                    DropdownMenuItem(
                        text = { Text("Save to library") },
                        onClick = {
                            menuOpen = false
                            onSaveToLibrary()
                        },
                    )
                }
                if (onDownload != null) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.action_download)) },
                        onClick = {
                            menuOpen = false
                            onDownload()
                        },
                        modifier = Modifier.testTag("track_download_${track.id}"),
                    )
                }
                if (playlists.isNotEmpty()) {
                    DropdownMenuItem(
                        text = { Text("Add to playlist") },
                        onClick = {
                            menuOpen = false
                            playlistMenuOpen = true
                        },
                    )
                }
                if (onRemove != null) {
                    DropdownMenuItem(
                        text = { Text(removeLabel, color = BitChordRed) },
                        onClick = {
                            menuOpen = false
                            onRemove()
                        },
                    )
                }
            }

            DropdownMenu(
                expanded = playlistMenuOpen,
                onDismissRequest = { playlistMenuOpen = false },
            ) {
                playlists.forEach { pl ->
                    DropdownMenuItem(
                        text = { Text(pl.name) },
                        onClick = {
                            playlistMenuOpen = false
                            onAddToPlaylist(pl.id)
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun MiniPlayer(
    track: Track,
    isPlaying: Boolean,
    isPreparing: Boolean,
    positionMs: Long,
    durationMs: Long,
    onOpenPlayer: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    modifier: Modifier = Modifier,
    resolvedSourceBadge: String? = null,
    errorMessage: String? = null,
) {
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f

    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
            .clickable(onClick = onOpenPlayer)
            .testTag("mini_player"),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            TrackArtwork(
                uriString = if (track.isRemote) null else track.uriString,
                artworkUrl = track.artworkUrl,
                contentDescription = track.title,
                modifier = Modifier.size(44.dp),
                shape = RoundedCornerShape(10.dp),
                iconSize = 18.dp,
                targetPx = 128,
            )

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = track.title,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onBackground,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                val badge = resolvedSourceBadge?.takeIf { it.isNotBlank() } ?: track.sourceLabel
                val errText = errorMessage?.takeIf { it.isNotBlank() }
                val showError = errText != null && !isPlaying && !isPreparing
                Text(
                    text = when {
                        isPreparing -> badge.takeIf { it.startsWith("Resolving") || it.startsWith("Retrying") || it.startsWith("Switching") } ?: "Connecting · ${track.sourceLabel}"
                        errText != null && showError -> errText
                        else -> "${track.artist} · $badge"
                    },
                    style = MaterialTheme.typography.bodySmall,
                    color = if (showError) BitChordRed else MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(
                onClick = onTogglePlay,
                modifier = Modifier.testTag("mini_play_pause_button"),
            ) {
                if (isPreparing) {
                    CircularProgressIndicator(
                        color = BitChordRed,
                        strokeWidth = 2.dp,
                        modifier = Modifier.size(20.dp),
                    )
                } else {
                    Icon(
                        painter = painterResource(if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play),
                        contentDescription = if (isPlaying) stringResource(R.string.action_pause) else stringResource(R.string.action_play),
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(26.dp),
                    )
                }
            }

            IconButton(
                onClick = onNext,
                modifier = Modifier.testTag("mini_next_button"),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_next),
                    contentDescription = stringResource(R.string.action_next),
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(24.dp),
                )
            }
        }

        Box(
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .fillMaxWidth()
                .height(2.5.dp)
                .background(MaterialTheme.colorScheme.outlineVariant),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress)
                    .height(2.5.dp)
                    .background(BitChordRed),
            )
        }
    }
}
