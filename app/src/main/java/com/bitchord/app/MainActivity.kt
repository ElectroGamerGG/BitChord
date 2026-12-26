package com.bitchord.app

import android.Manifest
import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContract
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.core.view.WindowCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bitchord.app.model.LibraryTab
import com.bitchord.app.state.MusicUiState
import com.bitchord.app.state.MusicViewModel
import com.bitchord.app.state.PendingDownload
import com.bitchord.app.ui.components.MiniPlayer
import com.bitchord.app.ui.screens.AccountsAddonsScreen
import com.bitchord.app.ui.screens.LibraryMainScreen
import com.bitchord.app.ui.screens.PlayerSheet
import com.bitchord.app.ui.screens.SpotifyLoginScreen
import com.bitchord.app.ui.screens.YouTubeLoginScreen
import com.bitchord.app.ui.theme.BitChordRed
import com.bitchord.app.ui.theme.BitChordTheme

class MainActivity : ComponentActivity() {

    private val viewModel: MusicViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        com.bitchord.app.data.SharedNetwork.init(this)
        com.bitchord.app.data.WebViewPoTokenProvider.installIfNeeded(this)
        enableEdgeToEdge()
        handleIncomingAudioIntent(intent)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val view = LocalView.current
            if (!view.isInEditMode) {
                SideEffect {
                    val window = (view.context as? Activity)?.window ?: return@SideEffect
                    val controller = WindowCompat.getInsetsController(window, view)
                    controller.isAppearanceLightStatusBars = false
                    controller.isAppearanceLightNavigationBars = false
                }
            }

            BitChordTheme(darkTheme = true) {
                BitChordLiteApp(state = state, viewModel = viewModel)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIncomingAudioIntent(intent)
    }

    private fun handleIncomingAudioIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_VIEW) {
            val uri: Uri = intent.data ?: return
            viewModel.openAndPlayExternalUri(uri)
        }
    }
}

@Composable
private fun BitChordLiteApp(
    state: MusicUiState,
    viewModel: MusicViewModel,
) {
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val keyboardController = LocalSoftwareKeyboardController.current

    // Dismiss Home search focus/keyboard and any text-selection handles whenever an overlay opens.
    LaunchedEffect(
        state.playerOpen,
        state.addonsScreenOpen,
        state.ytLoginDialogOpen,
        state.spotifyLoginDialogOpen,
    ) {
        if (state.playerOpen || state.addonsScreenOpen || state.ytLoginDialogOpen || state.spotifyLoginDialogOpen) {
            focusManager.clearFocus(force = true)
            keyboardController?.hide()
        }
    }

    val audioPicker = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenMultipleDocuments(),
    ) { uris ->
        if (uris.isNotEmpty()) {
            viewModel.importUris(uris)
        }
    }

    val saveAudioContract = remember {
        object : ActivityResultContract<PendingDownload, Uri?>() {
            override fun createIntent(context: Context, input: PendingDownload): Intent {
                return Intent(Intent.ACTION_CREATE_DOCUMENT).apply {
                    addCategory(Intent.CATEGORY_OPENABLE)
                    type = input.mimeType
                    putExtra(Intent.EXTRA_TITLE, input.suggestedFileName)
                }
            }

            override fun parseResult(resultCode: Int, intent: Intent?): Uri? {
                return if (resultCode == Activity.RESULT_OK) intent?.data else null
            }
        }
    }

    val saveAudioLauncher = rememberLauncherForActivityResult(
        contract = saveAudioContract,
    ) { uri ->
        if (uri != null) {
            viewModel.downloadPendingToUri(uri)
        } else {
            viewModel.onDownloadDestinationCancelled()
        }
    }

    LaunchedEffect(state.pendingDownload) {
        val pending = state.pendingDownload ?: return@LaunchedEffect
        saveAudioLauncher.launch(pending)
    }

    val notifPermLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestPermission(),
    ) { }

    LaunchedEffect(Unit) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val granted = ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.POST_NOTIFICATIONS,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                notifPermLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
    }

    val bgColor = MaterialTheme.colorScheme.background
    val embedHostNeeded by com.bitchord.app.service.YouTubeEmbedBridge.hostRequested.collectAsStateWithLifecycle()
    Box(modifier = Modifier.fillMaxSize().background(bgColor)) {
        // Non-interactive 220dp host WebView mounted lazily only when zero-login YouTube embed
        // fallback is invoked, keeping cold startup WebView-free with zero visual bleed or touch capture.
        if (embedHostNeeded) {
            androidx.compose.ui.viewinterop.AndroidView(
                factory = { ctx -> com.bitchord.app.service.YouTubeEmbedBridge.createHostContainer(ctx) },
                onRelease = { container ->
                    val wv = container.getChildAt(0) as? android.webkit.WebView
                    if (wv != null) {
                        com.bitchord.app.service.YouTubeEmbedBridge.detachWebView(wv)
                    }
                },
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .size(220.dp),
            )
        }

        Surface(
            modifier = Modifier.fillMaxSize(),
            color = bgColor,
        ) {
            Box(modifier = Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .windowInsetsPadding(WindowInsets.statusBars)
                    .widthIn(max = 720.dp)
                    .align(Alignment.TopCenter),
            ) {
                if (state.addonsScreenOpen) {
                    AccountsAddonsScreen(
                        state = state,
                        onBack = { viewModel.setAddonsScreenOpen(false) },
                        onOpenYouTubeLogin = { viewModel.setYtLoginDialogOpen(true) },
                        onSignOutYouTube = viewModel::signOutYouTube,
                        onLoadYouTubeLikes = viewModel::loadYouTubeLikedMusic,
                        onOpenSpotifyLogin = { viewModel.setSpotifyLoginDialogOpen(true) },
                        onSignOutSpotify = viewModel::signOutSpotify,
                        onLoadSpotifyLibrary = viewModel::loadSpotifyLibrary,
                        onImportSpotifyUrl = { url -> viewModel.importSpotifyPlaylistFromUrl(url, openAfterImport = true) },
                        onImportSpotifyPlaylist = viewModel::importSpotifyPlaylistById,
                        onTogglePreferAddons = viewModel::setPreferAddonsForPlayback,
                        onMoveAddonPriority = viewModel::moveAddonPriority,
                        onToggleAddon = viewModel::toggleAddon,
                        onSetJioSaavnQuality = viewModel::setJioSaavnQuality,
                        onAddCustomAddon = { name, url, onSuccess ->
                            viewModel.addCustomAddon(name, url, onSuccess)
                        },
                        onClearAddonInstallError = viewModel::clearAddonInstallError,
                        onEditAddon = { id, name, url, onSuccess ->
                            viewModel.editAddon(id, name, url, onSuccess)
                        },
                        onClearAddonEditError = viewModel::clearAddonEditError,
                        onRemoveAddon = viewModel::removeAddon,
                        onTestAddon = viewModel::testAddon,
                        onSearchSource = { filter ->
                            viewModel.setAddonsScreenOpen(false)
                            viewModel.selectTab(LibraryTab.ONLINE)
                            viewModel.setOnlineFilter(filter)
                        },
                        onSetLyricsEnabled = viewModel::setLyricsEnabled,
                        onSetLyricsPreviewEnabled = viewModel::setLyricsPreviewEnabled,
                        onSetLyricsOffsetMs = viewModel::setLyricsOffsetMs,
                        onSetLyricsFontStyle = { b, i, u, s -> viewModel.setLyricsFontStyle(b, i, u, s) },
                        onToggleLyricsProvider = viewModel::toggleLyricsProvider,
                        onMoveLyricsProvider = viewModel::moveLyricsProvider,
                    )
                } else {
                    LibraryMainScreen(
                        state = state,
                        onSelectTab = viewModel::selectTab,
                        onOpenFolder = viewModel::openFolder,
                        onOpenPlaylist = viewModel::openPlaylist,
                        onOpenSettings = { viewModel.setAddonsScreenOpen(true) },
                        onToggleSearch = viewModel::setSearchOpen,
                        onSearchQueryChange = viewModel::setSearchQuery,
                        onOnlineQueryChange = viewModel::setOnlineQuery,
                        onRunOnlineSearch = { q -> viewModel.runOnlineSearch(query = q ?: state.onlineQuery) },
                        onDismissSuggestions = viewModel::dismissSearchSuggestions,
                        onQuickDiscover = { mood -> viewModel.runOnlineSearch(query = mood) },
                        onSelectOnlineFilter = viewModel::setOnlineFilter,
                        onImportSpotifyUrl = { url -> viewModel.importSpotifyPlaylistFromUrl(url, openAfterImport = true) },
                        onOpenSpotifyLogin = { viewModel.setSpotifyLoginDialogOpen(true) },
                        onSaveRemoteTrack = viewModel::saveRemoteTrackToLibrary,
                        onDownloadTrack = viewModel::requestDownload,
                        onAddMusicClick = { audioPicker.launch(arrayOf("audio/*")) },
                        onPlayTrack = viewModel::playTrack,
                        onPlayNext = viewModel::playNext,
                        onAddToQueue = viewModel::addToQueue,
                        onRemoveTrack = viewModel::removeTrack,
                        onCreatePlaylist = viewModel::createPlaylist,
                        onRenamePlaylist = viewModel::renamePlaylist,
                        onDeletePlaylist = viewModel::deletePlaylist,
                        onAddTrackToPlaylist = viewModel::addTrackToPlaylist,
                        onRemoveTrackFromPlaylist = viewModel::removeTrackFromPlaylist,
                    )
                }
            }

            // Bottom dock with vertical gradient scrim so scrolled tracks fade out cleanly
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            0.0f to Color.Transparent,
                            0.28f to bgColor.copy(alpha = 0.88f),
                            0.65f to bgColor.copy(alpha = 0.98f),
                            1.0f to bgColor,
                        ),
                    ),
                contentAlignment = Alignment.BottomCenter,
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 560.dp)
                        .windowInsetsPadding(WindowInsets.navigationBars)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    state.playback.currentTrack?.let { current ->
                        MiniPlayer(
                            track = current,
                            isPlaying = state.playback.isPlaying,
                            isPreparing = state.playback.isPreparing,
                            positionMs = state.playback.positionMs,
                            durationMs = state.playback.durationMs,
                            resolvedSourceBadge = state.playback.resolvedSourceBadge,
                            errorMessage = state.lastPlaybackError,
                            onOpenPlayer = { viewModel.setPlayerOpen(true) },
                            onTogglePlay = viewModel::togglePlay,
                            onNext = viewModel::skipNext,
                        )
                    }

                    BottomLibraryBar(
                        activeTab = state.activeTab,
                        onSelectTab = viewModel::selectTab,
                    )
                }
            }

            // Transient notice pill anchored above the bottom dock so it never covers the search bar
            val noticeText = state.notice.orEmpty()
            val showSignInAction = noticeText.contains("sign-in", ignoreCase = true) && state.youtubeAccount == null
            AnimatedVisibility(
                visible = state.notice != null,
                enter = fadeIn() + slideInVertically { it / 2 },
                exit = fadeOut() + slideOutVertically { it / 2 },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .fillMaxWidth()
                    .widthIn(max = 560.dp)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(
                        bottom = if (state.playback.currentTrack != null) 164.dp else 92.dp,
                        start = 16.dp,
                        end = 16.dp,
                    ),
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(Color(0xF01C1C1E))
                        .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(16.dp))
                        .padding(start = 16.dp, end = if (showSignInAction) 8.dp else 16.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = noticeText,
                        style = MaterialTheme.typography.labelLarge,
                        color = Color.White,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    if (showSignInAction) {
                        Box(
                            modifier = Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(10.dp))
                                .background(BitChordRed)
                                .clickable { viewModel.setYtLoginDialogOpen(true) }
                                .padding(horizontal = 14.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Sign in",
                                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                                color = Color.White,
                            )
                        }
                    }
                }
            }

            // Full-screen Now Playing overlay
            AnimatedVisibility(
                visible = state.playerOpen && state.playback.currentTrack != null,
                enter = slideInVertically { it } + fadeIn(),
                exit = slideOutVertically { it } + fadeOut(),
            ) {
                val currentTrack = state.playback.currentTrack
                PlayerSheet(
                    playback = state.playback,
                    playlists = state.playlists,
                    lyricsSettings = state.lyricsSettings,
                    lyricsState = state.lyricsState,
                    selectedLyricsProvider = state.selectedLyricsProvider,
                    lyricsProviderStatuses = state.lyricsProviderStatuses,
                    isDownloading = currentTrack != null && state.downloadingTrackId == currentTrack.id,
                    downloadProgress = state.downloadProgress,
                    onDownload = currentTrack?.takeIf { it.isRemote }?.let { track ->
                        { viewModel.requestDownload(track) }
                    },
                    onDownloadTrack = viewModel::requestDownload,
                    onPlayNext = viewModel::playNext,
                    onAddTrackToPlaylist = viewModel::addTrackToPlaylist,
                    onCreatePlaylistAndAdd = { name, track ->
                        viewModel.createPlaylistAndAddTrack(name, track)
                    },
                    onRetryLyrics = viewModel::retryLyrics,
                    onToggleLyricsTranslation = viewModel::toggleLyricsTranslation,
                    onSelectLyricsProvider = viewModel::selectLyricsProvider,
                    onOpenLyricsSourcesSettings = viewModel::openLyricsSourcesSettings,
                    onClose = { viewModel.setPlayerOpen(false) },
                    onTogglePlay = viewModel::togglePlay,
                    onPrev = viewModel::skipPrev,
                    onNext = viewModel::skipNext,
                    onSeek = viewModel::seekTo,
                    onToggleShuffle = viewModel::toggleShuffle,
                    onCycleRepeat = viewModel::cycleRepeatMode,
                    onPlayQueueIndex = viewModel::playQueueIndex,
                    onMoveQueueItem = viewModel::moveQueueItem,
                    onRemoveFromQueue = viewModel::removeFromQueue,
                    onClearUpcoming = viewModel::clearUpcomingQueue,
                )
            }

            // Full-screen YouTube Music Login WebView overlay (no fade/slide animation
            // to avoid Chromium WebView surface teardown crashes on emulators/older GPUs)
            if (state.ytLoginDialogOpen) {
                YouTubeLoginScreen(
                    onCookieCaptured = viewModel::onYouTubeCookieCaptured,
                    onClose = { viewModel.setYtLoginDialogOpen(false) },
                )
            }

            // Full-screen optional Spotify Login WebView overlay
            if (state.spotifyLoginDialogOpen) {
                SpotifyLoginScreen(
                    onTokenCaptured = viewModel::onSpotifyTokenCaptured,
                    onClose = { viewModel.setSpotifyLoginDialogOpen(false) },
                )
            }
        }
    }
    }
}

@Composable
private fun BottomLibraryBar(
    activeTab: LibraryTab,
    onSelectTab: (LibraryTab) -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .background(MaterialTheme.colorScheme.surfaceContainer)
            .border(1.dp, MaterialTheme.colorScheme.outlineVariant, RoundedCornerShape(24.dp))
            .padding(horizontal = 6.dp, vertical = 4.dp),
        horizontalArrangement = Arrangement.SpaceEvenly,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        val tabs = listOf(
            Triple(LibraryTab.ONLINE, R.string.tab_online, R.drawable.ic_online),
            Triple(LibraryTab.SONGS, R.string.tab_songs, R.drawable.ic_music_note),
            Triple(LibraryTab.PLAYLISTS, R.string.tab_playlists, R.drawable.ic_playlist),
        )
        tabs.forEach { (tab, labelRes, iconRes) ->
            val selected = tab == activeTab
            val tint = if (selected) BitChordRed else MaterialTheme.colorScheme.onSurfaceVariant
            Column(
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 50.dp)
                    .clip(RoundedCornerShape(18.dp))
                    .background(if (selected) BitChordRed.copy(alpha = 0.14f) else Color.Transparent)
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null,
                        onClick = { onSelectTab(tab) },
                    )
                    .padding(vertical = 6.dp)
                    .testTag("tab_${tab.name.lowercase()}"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                Icon(
                    painter = painterResource(iconRes),
                    contentDescription = stringResource(labelRes),
                    tint = tint,
                    modifier = Modifier.size(22.dp),
                )
                Spacer(Modifier.height(2.dp))
                Text(
                    text = stringResource(labelRes),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                        fontSize = 10.sp,
                    ),
                    color = tint,
                    maxLines = 1,
                )
            }
        }
    }
}
