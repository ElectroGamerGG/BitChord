package com.bitchord.app.ui.screens

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.bitchord.app.R
import com.bitchord.app.model.LibraryTab
import com.bitchord.app.model.OnlineFilter
import com.bitchord.app.model.Playlist
import com.bitchord.app.model.Track
import com.bitchord.app.state.MusicUiState
import com.bitchord.app.ui.components.BitChordLogo
import com.bitchord.app.ui.components.TrackArtwork
import com.bitchord.app.ui.components.TrackRow
import com.bitchord.app.ui.theme.BitChordRed

@Composable
fun LibraryMainScreen(
    state: MusicUiState,
    onSelectTab: (LibraryTab) -> Unit,
    onOpenFolder: (String?) -> Unit,
    onOpenPlaylist: (String?) -> Unit,
    onOpenSettings: () -> Unit,
    onToggleSearch: (Boolean) -> Unit,
    onSearchQueryChange: (String) -> Unit,
    onOnlineQueryChange: (String) -> Unit,
    onRunOnlineSearch: (String?) -> Unit,
    onDismissSuggestions: () -> Unit,
    onQuickDiscover: (String) -> Unit,
    onSelectOnlineFilter: (OnlineFilter) -> Unit,
    onImportSpotifyUrl: (String) -> Unit,
    onOpenSpotifyLogin: () -> Unit,
    onSaveRemoteTrack: (Track) -> Unit,
    onDownloadTrack: (Track) -> Unit,
    onAddMusicClick: () -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onRemoveTrack: (Track) -> Unit,
    onCreatePlaylist: (String) -> Unit,
    onRenamePlaylist: (String, String) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onAddTrackToPlaylist: (String, Track) -> Unit,
    onRemoveTrackFromPlaylist: (String, String) -> Unit,
) {
    BackHandler(
        enabled = state.selectedFolder != null || state.selectedPlaylistId != null || state.searchOpen,
    ) {
        when {
            state.selectedFolder != null -> onOpenFolder(null)
            state.selectedPlaylistId != null -> onOpenPlaylist(null)
            state.searchOpen -> onToggleSearch(false)
        }
    }

    var showCreatePlaylist by remember { mutableStateOf(false) }
    var renameTarget by remember { mutableStateOf<Playlist?>(null) }
    var deleteTarget by remember { mutableStateOf<Playlist?>(null) }
    var groupByFolder by remember { mutableStateOf(false) }

    val q = state.searchQuery.trim().lowercase()
    val filteredTracks = remember(state.tracks, state.selectedFolder, q) {
        state.tracks.filter { track ->
            val folderOk = state.selectedFolder == null || track.folder == state.selectedFolder
            val queryOk = q.isEmpty() ||
                track.title.lowercase().contains(q) ||
                track.artist.lowercase().contains(q) ||
                track.album.lowercase().contains(q) ||
                track.folder.lowercase().contains(q)
            folderOk && queryOk
        }
    }
    val bottomPadding = if (state.playback.currentTrack != null) 184.dp else 108.dp

    Column(modifier = Modifier.fillMaxSize()) {
        // Clean minimal header: BitChord logo/name + single Settings gear button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(start = 16.dp, end = 6.dp, top = 8.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BitChordLogo(size = 28.dp)
            Spacer(Modifier.width(10.dp))
            Text(
                text = stringResource(R.string.app_name),
                style = MaterialTheme.typography.titleLarge.copy(fontWeight = FontWeight.ExtraBold),
                color = MaterialTheme.colorScheme.onBackground,
            )
            Spacer(Modifier.weight(1f))

            if (state.activeTab != LibraryTab.ONLINE) {
                IconButton(
                    onClick = { onToggleSearch(!state.searchOpen) },
                    modifier = Modifier.testTag("toggle_search_button"),
                ) {
                    Icon(
                        painter = painterResource(if (state.searchOpen) R.drawable.ic_close else R.drawable.ic_search),
                        contentDescription = stringResource(R.string.action_search),
                        tint = if (state.searchOpen) BitChordRed else MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(22.dp),
                    )
                }
            }

            IconButton(
                onClick = onOpenSettings,
                modifier = Modifier.testTag("open_settings_button"),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_settings),
                    contentDescription = stringResource(R.string.action_settings),
                    tint = MaterialTheme.colorScheme.onBackground,
                    modifier = Modifier.size(23.dp),
                )
            }
        }

        // Expandable local search bar
        AnimatedVisibility(visible = state.searchOpen && state.activeTab != LibraryTab.ONLINE) {
            OutlinedTextField(
                value = state.searchQuery,
                onValueChange = onSearchQueryChange,
                placeholder = { Text(stringResource(R.string.search_hint)) },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                leadingIcon = {
                    Icon(
                        painter = painterResource(R.drawable.ic_search),
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                    )
                },
                trailingIcon = {
                    if (state.searchQuery.isNotEmpty()) {
                        IconButton(onClick = { onSearchQueryChange("") }) {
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
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .testTag("search_input"),
            )
        }

        // Content body
        when {
            state.selectedPlaylist != null -> {
                val pl = state.selectedPlaylist!!
                val plTracks = pl.trackIds.mapNotNull { state.trackMap[it] }
                val sourceTag = when {
                    pl.isRemoteSpotify -> "Spotify · plays via addons"
                    pl.isRemoteYouTube -> "YouTube Music"
                    else -> "Playlist"
                }
                DrillDownTrackList(
                    title = pl.name,
                    subtitle = "${plTracks.size} track${if (plTracks.size == 1) "" else "s"} · $sourceTag",
                    tracks = plTracks,
                    state = state,
                    bottomPadding = bottomPadding,
                    onBack = { onOpenPlaylist(null) },
                    onPlayTrack = onPlayTrack,
                    onPlayNext = onPlayNext,
                    onAddToQueue = onAddToQueue,
                    onAddTrackToPlaylist = onAddTrackToPlaylist,
                    onDownloadTrack = onDownloadTrack,
                    onRemoveTrack = { track -> onRemoveTrackFromPlaylist(pl.id, track.id) },
                    removeLabel = "Remove from playlist",
                )
            }

            state.activeTab == LibraryTab.ONLINE -> {
                OnlineSearchContent(
                    state = state,
                    bottomPadding = bottomPadding,
                    onQueryChange = onOnlineQueryChange,
                    onSubmitSearch = onRunOnlineSearch,
                    onDismissSuggestions = onDismissSuggestions,
                    onQuickDiscover = onQuickDiscover,
                    onSelectFilter = onSelectOnlineFilter,
                    onImportSpotifyUrl = onImportSpotifyUrl,
                    onOpenSpotifyLogin = onOpenSpotifyLogin,
                    onOpenSettings = onOpenSettings,
                    onPlayTrack = onPlayTrack,
                    onPlayNext = onPlayNext,
                    onAddToQueue = onAddToQueue,
                    onSaveRemoteTrack = onSaveRemoteTrack,
                    onDownloadTrack = onDownloadTrack,
                    onAddTrackToPlaylist = onAddTrackToPlaylist,
                )
            }

            state.activeTab == LibraryTab.SONGS -> {
                val folders = remember(state.tracks) { state.folders }
                Column(modifier = Modifier.fillMaxSize()) {
                    // Unified folder filter chips + Flat/Grouped toggle + Add local audio button
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 4.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(if (groupByFolder) BitChordRed else MaterialTheme.colorScheme.surfaceVariant)
                                .clickable { groupByFolder = !groupByFolder }
                                .padding(horizontal = 12.dp)
                                .testTag("songs_group_toggle"),
                            contentAlignment = Alignment.Center,
                        ) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Icon(
                                    painter = painterResource(if (groupByFolder) R.drawable.ic_folder else R.drawable.ic_music_note),
                                    contentDescription = null,
                                    tint = if (groupByFolder) Color.White else MaterialTheme.colorScheme.onBackground,
                                    modifier = Modifier.size(16.dp),
                                )
                                Text(
                                    text = if (groupByFolder) "By folder" else "Flat list",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = if (groupByFolder) Color.White else MaterialTheme.colorScheme.onBackground,
                                )
                            }
                        }

                        Spacer(Modifier.weight(1f))

                        OutlinedButton(
                            onClick = onAddMusicClick,
                            enabled = !state.isImporting,
                            shape = RoundedCornerShape(12.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .testTag("add_music_button"),
                        ) {
                            if (state.isImporting) {
                                CircularProgressIndicator(
                                    color = BitChordRed,
                                    strokeWidth = 2.dp,
                                    modifier = Modifier.size(16.dp),
                                )
                            } else {
                                Icon(
                                    painter = painterResource(R.drawable.ic_add),
                                    contentDescription = null,
                                    tint = BitChordRed,
                                    modifier = Modifier.size(18.dp),
                                )
                                Spacer(Modifier.width(4.dp))
                                Text("Add local", color = MaterialTheme.colorScheme.onBackground)
                            }
                        }
                    }

                    if (folders.isNotEmpty()) {
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            item(key = "folder_all") {
                                val selected = state.selectedFolder == null
                                FilterChipPill(
                                    label = "All Songs (${state.tracks.size})",
                                    selected = selected,
                                    onClick = { onOpenFolder(null) },
                                    testTag = "folder_chip_all",
                                )
                            }
                            items(folders, key = { it.name }) { folder ->
                                val selected = state.selectedFolder == folder.name
                                FilterChipPill(
                                    label = "${folder.name} (${folder.tracks.size})",
                                    selected = selected,
                                    onClick = { onOpenFolder(if (selected) null else folder.name) },
                                    testTag = "folder_chip_${folder.name}",
                                )
                            }
                        }
                    }

                    if (filteredTracks.isEmpty()) {
                        EmptyMusicState(
                            title = if (q.isNotEmpty()) "No matching songs" else stringResource(R.string.empty_songs_title),
                            subtitle = if (q.isNotEmpty()) "Try a different song, artist, or folder name." else stringResource(R.string.empty_songs_subtitle),
                            actionLabel = if (q.isEmpty()) stringResource(R.string.action_add_music) else null,
                            onAction = onAddMusicClick,
                        )
                    } else if (groupByFolder && state.selectedFolder == null) {
                        val grouped = remember(filteredTracks) {
                            filteredTracks.groupBy { it.folder }.entries.sortedBy { it.key.lowercase() }
                        }
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = bottomPadding),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            grouped.forEach { (folderName, tracksInFolder) ->
                                item(key = "hdr_$folderName") {
                                    Row(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .padding(start = 8.dp, end = 8.dp, top = 10.dp, bottom = 4.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_folder),
                                            contentDescription = null,
                                            tint = BitChordRed,
                                            modifier = Modifier.size(16.dp),
                                        )
                                        Text(
                                            text = "$folderName (${tracksInFolder.size})",
                                            style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                                            color = MaterialTheme.colorScheme.onBackground,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                                items(tracksInFolder, key = { "${folderName}_${it.id}" }) { track ->
                                    TrackRow(
                                        track = track,
                                        isCurrent = state.playback.currentTrack?.id == track.id,
                                        isPlaying = state.playback.isPlaying,
                                        playlists = state.playlists,
                                        onClick = { onPlayTrack(track, filteredTracks) },
                                        onPlayNext = { onPlayNext(track) },
                                        onAddToQueue = { onAddToQueue(track) },
                                        onAddToPlaylist = { plId -> onAddTrackToPlaylist(plId, track) },
                                        onDownload = if (track.isRemote) ({ onDownloadTrack(track) }) else null,
                                        onRemove = { onRemoveTrack(track) },
                                    )
                                }
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = bottomPadding),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            items(filteredTracks, key = { it.id }) { track ->
                                TrackRow(
                                    track = track,
                                    isCurrent = state.playback.currentTrack?.id == track.id,
                                    isPlaying = state.playback.isPlaying,
                                    playlists = state.playlists,
                                    onClick = { onPlayTrack(track, filteredTracks) },
                                    onPlayNext = { onPlayNext(track) },
                                    onAddToQueue = { onAddToQueue(track) },
                                    onAddToPlaylist = { plId -> onAddTrackToPlaylist(plId, track) },
                                    onDownload = if (track.isRemote) ({ onDownloadTrack(track) }) else null,
                                    onRemove = { onRemoveTrack(track) },
                                )
                            }
                        }
                    }
                }
            }

            state.activeTab == LibraryTab.PLAYLISTS -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item {
                        OutlinedButton(
                            onClick = { showCreatePlaylist = true },
                            shape = RoundedCornerShape(14.dp),
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("create_playlist_button"),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_add),
                                contentDescription = null,
                                tint = BitChordRed,
                                modifier = Modifier.size(18.dp),
                            )
                            Spacer(Modifier.width(8.dp))
                            Text("New Playlist", color = MaterialTheme.colorScheme.onBackground)
                        }
                    }
                    if (state.playlists.isEmpty()) {
                        item {
                            EmptyMusicState(
                                title = stringResource(R.string.empty_playlists_title),
                                subtitle = stringResource(R.string.empty_playlists_subtitle),
                                actionLabel = null,
                                onAction = {},
                            )
                        }
                    } else {
                        items(state.playlists, key = { it.id }) { pl ->
                            var plMenuOpen by remember { mutableStateOf(false) }
                            val validCount = pl.trackIds.count { it in state.trackMap }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(min = 64.dp)
                                    .clip(RoundedCornerShape(16.dp))
                                    .background(MaterialTheme.colorScheme.surface)
                                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                                    .clickable { onOpenPlaylist(pl.id) }
                                    .padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                            ) {
                                Box(
                                    modifier = Modifier
                                        .size(42.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(MaterialTheme.colorScheme.surfaceVariant),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    Icon(
                                        painter = painterResource(R.drawable.ic_playlist),
                                        contentDescription = pl.name,
                                        tint = BitChordRed,
                                        modifier = Modifier.size(22.dp),
                                    )
                                }
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = pl.name,
                                        style = MaterialTheme.typography.titleMedium,
                                        color = MaterialTheme.colorScheme.onBackground,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val plSuffix = when {
                                        pl.isRemoteSpotify -> " · Spotify"
                                        pl.isRemoteYouTube -> " · YouTube Music"
                                        else -> ""
                                    }
                                    Text(
                                        text = "$validCount track${if (validCount == 1) "" else "s"}$plSuffix",
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Box {
                                    IconButton(onClick = { plMenuOpen = true }) {
                                        Icon(
                                            painter = painterResource(R.drawable.ic_more),
                                            contentDescription = stringResource(R.string.action_more),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                    DropdownMenu(
                                        expanded = plMenuOpen,
                                        onDismissRequest = { plMenuOpen = false },
                                    ) {
                                        DropdownMenuItem(
                                            text = { Text("Rename") },
                                            onClick = {
                                                plMenuOpen = false
                                                renameTarget = pl
                                            },
                                        )
                                        DropdownMenuItem(
                                            text = { Text("Delete", color = BitChordRed) },
                                            onClick = {
                                                plMenuOpen = false
                                                deleteTarget = pl
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }

    if (showCreatePlaylist) {
        PlaylistNameDialog(
            title = "New Playlist",
            initialValue = "",
            confirmLabel = "Create",
            onDismiss = { showCreatePlaylist = false },
            onConfirm = { name ->
                onCreatePlaylist(name)
                showCreatePlaylist = false
            },
        )
    }

    renameTarget?.let { pl ->
        PlaylistNameDialog(
            title = "Rename Playlist",
            initialValue = pl.name,
            confirmLabel = "Save",
            onDismiss = { renameTarget = null },
            onConfirm = { newName ->
                onRenamePlaylist(pl.id, newName)
                renameTarget = null
            },
        )
    }

    deleteTarget?.let { pl ->
        AlertDialog(
            onDismissRequest = { deleteTarget = null },
            title = { Text("Delete \"${pl.name}\"?") },
            text = { Text("Your audio files will stay on your device.") },
            confirmButton = {
                Button(
                    onClick = {
                        onDeletePlaylist(pl.id)
                        deleteTarget = null
                    },
                    colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
                ) {
                    Text("Delete")
                }
            },
            dismissButton = {
                TextButton(onClick = { deleteTarget = null }) {
                    Text("Cancel")
                }
            },
        )
    }
}

@Composable
private fun FilterChipPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    testTag: String,
) {
    Box(
        modifier = Modifier
            .heightIn(min = 48.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(if (selected) BitChordRed else MaterialTheme.colorScheme.surface)
            .border(
                1.dp,
                if (selected) BitChordRed else MaterialTheme.colorScheme.outlineVariant,
                RoundedCornerShape(14.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp)
            .testTag(testTag),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) Color.White else MaterialTheme.colorScheme.onBackground,
            maxLines = 1,
        )
    }
}

@Composable
private fun OnlineSearchContent(
    state: MusicUiState,
    bottomPadding: androidx.compose.ui.unit.Dp,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: (String?) -> Unit,
    onDismissSuggestions: () -> Unit,
    onQuickDiscover: (String) -> Unit,
    onSelectFilter: (OnlineFilter) -> Unit,
    onImportSpotifyUrl: (String) -> Unit,
    onOpenSpotifyLogin: () -> Unit,
    onOpenSettings: () -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onSaveRemoteTrack: (Track) -> Unit,
    onDownloadTrack: (Track) -> Unit,
    onAddTrackToPlaylist: (String, Track) -> Unit,
) {
    val spotifyGreen = Color(0xFF1DB954)
    var spotifyQuickUrl by remember { mutableStateOf("") }
    val showSuggestionsPanel = !state.suggestionsDismissed &&
        state.onlineQuery.trim().length >= 2 &&
        (state.loadingSuggestions ||
            state.searchSuggestions.queries.isNotEmpty() ||
            state.searchSuggestions.tracks.isNotEmpty())

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            OutlinedTextField(
                value = state.onlineQuery,
                onValueChange = onQueryChange,
                placeholder = { Text("Search songs or paste Spotify link...") },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmitSearch(null) }),
                trailingIcon = {
                    if (state.onlineQuery.isNotEmpty()) {
                        IconButton(
                            onClick = { onQueryChange("") },
                            modifier = Modifier.testTag("online_search_clear_button"),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = stringResource(R.string.action_clear),
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }
                },
                modifier = Modifier
                    .weight(1f)
                    .testTag("online_search_input"),
            )
            Button(
                onClick = { onSubmitSearch(null) },
                enabled = state.onlineQuery.isNotBlank() && !state.onlineSearching,
                colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier
                    .heightIn(min = 52.dp)
                    .testTag("online_search_button"),
            ) {
                Icon(
                    painter = painterResource(R.drawable.ic_search),
                    contentDescription = stringResource(R.string.action_search),
                    modifier = Modifier.size(20.dp),
                )
            }
        }

        // Live debounced YouTube Music suggestions + matching song previews
        AnimatedVisibility(visible = showSuggestionsPanel) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 4.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(16.dp))
                    .padding(vertical = 6.dp)
                    .testTag("search_suggestions_panel"),
            ) {
                if (state.loadingSuggestions &&
                    state.searchSuggestions.queries.isEmpty() &&
                    state.searchSuggestions.tracks.isEmpty()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        CircularProgressIndicator(
                            color = BitChordRed,
                            strokeWidth = 2.dp,
                            modifier = Modifier.size(16.dp),
                        )
                        Text(
                            text = "Finding suggestions…",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                } else {
                    state.searchSuggestions.tracks.take(4).forEach { track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 52.dp)
                                .clickable {
                                    onDismissSuggestions()
                                    onPlayTrack(track, state.searchSuggestions.tracks)
                                }
                                .padding(horizontal = 12.dp, vertical = 6.dp)
                                .testTag("suggestion_track_${track.id}"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            TrackArtwork(
                                uriString = null,
                                artworkUrl = track.artworkUrl,
                                contentDescription = track.title,
                                modifier = Modifier.size(38.dp),
                                shape = RoundedCornerShape(8.dp),
                                iconSize = 16.dp,
                                targetPx = 96,
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                                    color = MaterialTheme.colorScheme.onBackground,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = track.artist,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            Icon(
                                painter = painterResource(R.drawable.ic_play),
                                contentDescription = stringResource(R.string.action_play),
                                tint = BitChordRed,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                    }

                    state.searchSuggestions.queries.take(5).forEach { suggestion ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable {
                                    onQueryChange(suggestion)
                                    onSubmitSearch(suggestion)
                                }
                                .padding(horizontal = 14.dp, vertical = 6.dp)
                                .testTag("suggestion_query_$suggestion"),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_search),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(18.dp),
                            )
                            Text(
                                text = suggestion,
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f),
                            )
                        }
                    }
                }
            }
        }

        // Source filter chips (YouTube Music primary default, JioSaavn secondary fallback)
        LazyRow(
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            val filters = listOf(
                OnlineFilter.YOUTUBE_MUSIC to "YT Music",
                OnlineFilter.ALL to "All",
                OnlineFilter.JIOSAAVN to "JioSaavn",
                OnlineFilter.SPOTIFY to "Spotify",
                OnlineFilter.ADDONS to "Addons",
            )
            items(filters) { (filter, label) ->
                val selected = state.onlineFilter == filter
                val chipColor = if (filter == OnlineFilter.SPOTIFY) spotifyGreen else BitChordRed
                val textColor = when {
                    selected && filter == OnlineFilter.SPOTIFY -> Color.Black
                    selected -> Color.White
                    else -> MaterialTheme.colorScheme.onBackground
                }
                Box(
                    modifier = Modifier
                        .heightIn(min = 48.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(if (selected) chipColor else MaterialTheme.colorScheme.surfaceVariant)
                        .clickable { onSelectFilter(filter) }
                        .padding(horizontal = 14.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = label,
                        style = MaterialTheme.typography.labelLarge,
                        color = textColor,
                    )
                }
            }
        }

        // Inline Spotify import panel when Spotify filter is active
        if (state.onlineFilter == OnlineFilter.SPOTIFY) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 6.dp)
                    .clip(RoundedCornerShape(16.dp))
                    .background(MaterialTheme.colorScheme.surface)
                    .border(1.dp, spotifyGreen.copy(alpha = 0.4f), RoundedCornerShape(16.dp))
                    .padding(14.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = "Spotify Playlists & Tracks",
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                    color = spotifyGreen,
                )
                Text(
                    text = "Paste any public Spotify playlist link to import with no login. Tracks play automatically through your active addons.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        value = spotifyQuickUrl,
                        onValueChange = { spotifyQuickUrl = it },
                        placeholder = { Text("https://open.spotify.com/playlist/...") },
                        singleLine = true,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = {
                            onImportSpotifyUrl(spotifyQuickUrl)
                            spotifyQuickUrl = ""
                        },
                        enabled = spotifyQuickUrl.isNotBlank() && !state.isLoadingSpotify,
                        colors = ButtonDefaults.buttonColors(containerColor = spotifyGreen),
                        shape = RoundedCornerShape(12.dp),
                        modifier = Modifier.heightIn(min = 50.dp),
                    ) {
                        Text("Import", color = Color.Black)
                    }
                }
                if (state.spotifyAccount == null) {
                    TextButton(onClick = onOpenSpotifyLogin) {
                        Text("Sign in to Spotify to load Liked Songs & search", color = spotifyGreen)
                    }
                }
            }
        } else {
            // Quick discovery mood/chart pills for instant Online home browsing
            LazyRow(
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                val moods = listOf("Top Hits", "Trending", "Bollywood", "Chill", "Lo-Fi", "Workout", "Indie")
                items(moods) { mood ->
                    Box(
                        modifier = Modifier
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(20.dp))
                            .background(MaterialTheme.colorScheme.surface)
                            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(20.dp))
                            .clickable { onQuickDiscover(mood) }
                            .padding(horizontal = 14.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = mood,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.onBackground,
                        )
                    }
                }
            }
        }

        val customAddons = state.addons.filter { it.kind == "CUSTOM" && it.enabled }
        val displayedResults = when {
            state.onlineFilter == OnlineFilter.ADDONS && state.onlineQuery.isBlank() -> state.addonCatalogResults
            else -> state.onlineResults
        }

        when {
            state.onlineSearching -> {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 56.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator(color = BitChordRed)
                }
            }

            state.onlineError != null -> {
                EmptyMusicState(
                    title = "No streams found",
                    subtitle = state.onlineError,
                    actionLabel = "Settings",
                    onAction = onOpenSettings,
                )
            }

            state.onlineFilter == OnlineFilter.ADDONS && state.onlineQuery.isBlank() && displayedResults.isEmpty() -> {
                EmptyMusicState(
                    title = if (customAddons.isEmpty()) "No custom addons enabled" else "Search your addons",
                    subtitle = if (customAddons.isEmpty()) {
                        "Open Settings to install an HTTP JSON addon manifest or {query} search endpoint. YouTube Music stays active by default."
                    } else {
                        "Active addons: ${customAddons.joinToString(", ") { it.name }}. Type a song above or tap a mood pill to search."
                    },
                    actionLabel = "Settings",
                    onAction = onOpenSettings,
                )
            }

            displayedResults.isEmpty() -> {
                EmptyMusicState(
                    title = "Online Home",
                    subtitle = "Tap a mood pill above or search YouTube Music (no login required), JioSaavn, Spotify playlists, or custom addons.",
                    actionLabel = "Settings",
                    onAction = onOpenSettings,
                )
            }

            else -> {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 6.dp, bottom = bottomPadding),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    items(displayedResults, key = { it.id }) { track ->
                        TrackRow(
                            track = track,
                            isCurrent = state.playback.currentTrack?.id == track.id,
                            isPlaying = state.playback.isPlaying,
                            playlists = state.playlists,
                            onClick = { onPlayTrack(track, displayedResults) },
                            onPlayNext = { onPlayNext(track) },
                            onAddToQueue = { onAddToQueue(track) },
                            onAddToPlaylist = { plId -> onAddTrackToPlaylist(plId, track) },
                            onSaveToLibrary = { onSaveRemoteTrack(track) },
                            onDownload = if (track.isRemote) ({ onDownloadTrack(track) }) else null,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun DrillDownTrackList(
    title: String,
    subtitle: String,
    tracks: List<Track>,
    state: MusicUiState,
    bottomPadding: androidx.compose.ui.unit.Dp,
    onBack: () -> Unit,
    onPlayTrack: (Track, List<Track>) -> Unit,
    onPlayNext: (Track) -> Unit,
    onAddToQueue: (Track) -> Unit,
    onAddTrackToPlaylist: (String, Track) -> Unit,
    onDownloadTrack: (Track) -> Unit,
    onRemoveTrack: (Track) -> Unit,
    removeLabel: String,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 12.dp, end = 12.dp, top = 4.dp, bottom = bottomPadding),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(
                        painter = painterResource(R.drawable.ic_back),
                        contentDescription = stringResource(R.string.action_back),
                        tint = MaterialTheme.colorScheme.onBackground,
                        modifier = Modifier.size(22.dp),
                    )
                }
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleLarge,
                        color = MaterialTheme.colorScheme.onBackground,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (tracks.isNotEmpty()) {
                    Button(
                        onClick = { onPlayTrack(tracks.first(), tracks) },
                        colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier.heightIn(min = 48.dp),
                    ) {
                        Icon(
                            painter = painterResource(R.drawable.ic_play),
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(4.dp))
                        Text("Play")
                    }
                }
            }
        }
        if (tracks.isEmpty()) {
            item {
                EmptyMusicState(
                    title = "Empty",
                    subtitle = "Add songs from Songs or Online search.",
                    actionLabel = null,
                    onAction = {},
                )
            }
        } else {
            items(tracks, key = { it.id }) { track ->
                TrackRow(
                    track = track,
                    isCurrent = state.playback.currentTrack?.id == track.id,
                    isPlaying = state.playback.isPlaying,
                    playlists = state.playlists,
                    onClick = { onPlayTrack(track, tracks) },
                    onPlayNext = { onPlayNext(track) },
                    onAddToQueue = { onAddToQueue(track) },
                    onAddToPlaylist = { plId -> onAddTrackToPlaylist(plId, track) },
                    onDownload = if (track.isRemote) ({ onDownloadTrack(track) }) else null,
                    onRemove = { onRemoveTrack(track) },
                    removeLabel = removeLabel,
                )
            }
        }
    }
}

@Composable
private fun EmptyMusicState(
    title: String,
    subtitle: String,
    actionLabel: String?,
    onAction: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 48.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(64.dp)
                .clip(RoundedCornerShape(18.dp))
                .background(MaterialTheme.colorScheme.surfaceVariant),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_music_note),
                contentDescription = null,
                tint = BitChordRed,
                modifier = Modifier.size(32.dp),
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            color = MaterialTheme.colorScheme.onBackground,
            textAlign = TextAlign.Center,
        )
        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (actionLabel != null) {
            Button(
                onClick = onAction,
                colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.heightIn(min = 48.dp),
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
private fun PlaylistNameDialog(
    title: String,
    initialValue: String,
    confirmLabel: String,
    onDismiss: () -> Unit,
    onConfirm: (String) -> Unit,
) {
    var text by remember(initialValue) { mutableStateOf(initialValue) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = {
            OutlinedTextField(
                value = text,
                onValueChange = { text = it },
                placeholder = { Text("Playlist name") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(text.trim().ifEmpty { "New Playlist" }) },
                colors = ButtonDefaults.buttonColors(containerColor = BitChordRed),
            ) {
                Text(confirmLabel)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
    )
}
