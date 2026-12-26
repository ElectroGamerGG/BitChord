package com.bitchord.app.state

import android.app.Application
import android.net.Uri
import android.webkit.CookieManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.bitchord.app.data.AddonClient
import com.bitchord.app.data.AudioDownloader
import com.bitchord.app.data.HttpHelper
import com.bitchord.app.data.JioSaavnClient
import com.bitchord.app.data.LyricsProviders
import com.bitchord.app.data.LyricsRepository
import com.bitchord.app.data.LyricsTranslator
import com.bitchord.app.data.MusicStore
import com.bitchord.app.data.SharedNetwork
import com.bitchord.app.data.SingleProviderFetchResult
import com.bitchord.app.data.SourcePriorityResolver
import com.bitchord.app.data.SpotifyClient
import com.bitchord.app.data.YouTubeMusicClient
import com.bitchord.app.data.YouTubeMusicLyricsSource
import com.bitchord.app.model.AddonConfig
import com.bitchord.app.model.FolderGroup
import com.bitchord.app.model.LibraryTab
import com.bitchord.app.model.LyricsAttemptStatus
import com.bitchord.app.model.LyricsProviderId
import com.bitchord.app.model.LyricsResult
import com.bitchord.app.model.LyricsSettings
import com.bitchord.app.model.LyricsSyncType
import com.bitchord.app.model.LyricsUiState
import com.bitchord.app.model.OnlineFilter
import com.bitchord.app.model.PlaybackSnapshot
import com.bitchord.app.model.Playlist
import com.bitchord.app.model.ResolvedStream
import com.bitchord.app.model.SearchSuggestions
import com.bitchord.app.model.SpotifyAccount
import com.bitchord.app.model.SpotifyPlaylistSummary
import com.bitchord.app.model.Track
import com.bitchord.app.model.TrackSource
import com.bitchord.app.model.YouTubeAccount
import com.bitchord.app.service.MusicService
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

data class PendingDownload(
    val track: Track,
    val stream: ResolvedStream,
    val suggestedFileName: String,
    val mimeType: String,
)

data class MusicUiState(
    val tracks: List<Track> = emptyList(),
    val playlists: List<Playlist> = emptyList(),
    val addons: List<AddonConfig> = MusicStore.defaultAddons(),
    val youtubeAccount: YouTubeAccount? = null,
    val spotifyAccount: SpotifyAccount? = null,
    val spotifyPlaylists: List<SpotifyPlaylistSummary> = emptyList(),
    val preferAddonsForPlayback: Boolean = true,
    val activeTab: LibraryTab = LibraryTab.ONLINE,
    val selectedFolder: String? = null,
    val selectedPlaylistId: String? = null,
    val searchOpen: Boolean = false,
    val searchQuery: String = "",
    val onlineQuery: String = "",
    val onlineFilter: OnlineFilter = OnlineFilter.YOUTUBE_MUSIC,
    val onlineResults: List<Track> = emptyList(),
    val onlineSearching: Boolean = false,
    val onlineError: String? = null,
    val searchSuggestions: SearchSuggestions = SearchSuggestions(),
    val loadingSuggestions: Boolean = false,
    val suggestionsDismissed: Boolean = false,
    val addonsScreenOpen: Boolean = false,
    val ytLoginDialogOpen: Boolean = false,
    val spotifyLoginDialogOpen: Boolean = false,
    val addonTestStatus: Map<String, String> = emptyMap(),
    val addonInstallBusy: Boolean = false,
    val addonInstallError: String? = null,
    val addonEditBusy: Boolean = false,
    val addonEditError: String? = null,
    val addonCatalogResults: List<Track> = emptyList(),
    val playerOpen: Boolean = false,
    val playback: PlaybackSnapshot = PlaybackSnapshot(),
    val isImporting: Boolean = false,
    val isLoadingYtLikes: Boolean = false,
    val isLoadingSpotify: Boolean = false,
    val pendingDownload: PendingDownload? = null,
    val downloadingTrackId: String? = null,
    val downloadProgress: Int = 0,
    val lyricsSettings: LyricsSettings = LyricsSettings(),
    val lyricsState: LyricsUiState = LyricsUiState.Idle,
    val selectedLyricsProvider: LyricsProviderId? = null,
    val lyricsProviderStatuses: Map<LyricsProviderId, LyricsAttemptStatus> = emptyMap(),
    val lastPlaybackError: String? = null,
    val notice: String? = null,
) {
    val folders: List<FolderGroup>
        get() = tracks
            .groupBy { it.folder }
            .entries
            .sortedBy { it.key.lowercase() }
            .map { (name, list) -> FolderGroup(name = name, tracks = list.sortedBy { it.title.lowercase() }) }

    val trackMap: Map<String, Track>
        get() = tracks.associateBy { it.id }

    val selectedPlaylist: Playlist?
        get() = selectedPlaylistId?.let { id -> playlists.firstOrNull { it.id == id } }
}

class MusicViewModel(application: Application) : AndroidViewModel(application) {
    private val store = MusicStore(application)
    private val lyricsRepository = LyricsRepository(
        context = application,
        providers = LyricsProviders.all.map { source ->
            if (source.id == LyricsProviderId.YOUTUBE_MUSIC) {
                YouTubeMusicLyricsSource { _uiState.value.youtubeAccount }
            } else {
                source
            }
        },
    )
    private val trackLyricsProviderOverrides =
        object : LinkedHashMap<String, LyricsProviderId>(48, 0.75f, true) {
            override fun removeEldestEntry(
                eldest: MutableMap.MutableEntry<String, LyricsProviderId>?,
            ): Boolean = size > 48
        }
    private var noticeJob: Job? = null
    private var searchJob: Job? = null
    private var suggestJob: Job? = null
    private var lyricsJob: Job? = null
    private var translateJob: Job? = null
    private var lastLyricsTrackId: String? = null

    private val _uiState = MutableStateFlow(MusicUiState())
    val uiState: StateFlow<MusicUiState> = _uiState.asStateFlow()

    init {
        SharedNetwork.init(application)
        viewModelScope.launch {
            val loadedTracks = withContext(Dispatchers.IO) { store.loadTracks() }
            val loadedPlaylists = withContext(Dispatchers.IO) { store.loadPlaylists() }
            val loadedAddons = withContext(Dispatchers.IO) { store.loadAddons() }
            val loadedAccount = withContext(Dispatchers.IO) { store.loadYouTubeAccount() }
            val loadedSpotify = withContext(Dispatchers.IO) { store.loadSpotifyAccount() }
            val preferAddons = withContext(Dispatchers.IO) { store.loadPreferAddonsForPlayback() }
            val loadedLyrics = withContext(Dispatchers.IO) { store.loadLyricsSettings() }
            _uiState.update {
                it.copy(
                    tracks = loadedTracks.sortedBy { t -> t.title.lowercase() },
                    playlists = loadedPlaylists,
                    addons = loadedAddons,
                    youtubeAccount = loadedAccount,
                    spotifyAccount = loadedSpotify,
                    preferAddonsForPlayback = preferAddons,
                    lyricsSettings = loadedLyrics,
                    lyricsState = if (loadedLyrics.enabled) it.lyricsState else LyricsUiState.Disabled,
                )
            }
            // Defer non-critical network prewarm & initial discovery slightly off first frame
            delay(180L)
            YouTubeMusicClient.prewarmAsync(loadedAccount)
            if (_uiState.value.onlineResults.isEmpty() && _uiState.value.onlineQuery.isBlank()) {
                loadInitialDiscovery(loadedAddons, loadedAccount)
            }
        }
        viewModelScope.launch {
            MusicService.snapshot.collect { snap ->
                val currentTrack = snap.currentTrack
                val trackChanged = currentTrack?.id != lastLyricsTrackId
                _uiState.update { state ->
                    val clearedError = if (
                        snap.isPlaying ||
                        snap.isPreparing ||
                        currentTrack?.id != state.playback.currentTrack?.id
                    ) {
                        null
                    } else {
                        state.lastPlaybackError
                    }
                    val clearedNotice = if (
                        snap.isPlaying &&
                        state.notice != null &&
                        (state.notice.contains("YouTube", ignoreCase = true) ||
                            state.notice.contains("timed out", ignoreCase = true) ||
                            state.notice.contains("error", ignoreCase = true))
                    ) {
                        null
                    } else {
                        state.notice
                    }
                    state.copy(
                        playback = snap,
                        lastPlaybackError = snap.errorMessage ?: clearedError,
                        notice = clearedNotice,
                    )
                }
                if (trackChanged) {
                    lastLyricsTrackId = currentTrack?.id
                    val savedOverride = currentTrack?.id?.let { trackLyricsProviderOverrides[it] }
                    _uiState.update {
                        it.copy(
                            selectedLyricsProvider = savedOverride,
                            lyricsProviderStatuses = emptyMap(),
                        )
                    }
                    loadLyricsForTrack(currentTrack, forceRefresh = false, providerOverride = savedOverride)
                }
                snap.errorMessage?.let { msg ->
                    showNotice(msg, durationMs = 5_500L)
                    MusicService.enqueue(getApplication()) { it.clearError() }
                }
            }
        }
    }

    // Lyrics Controls & Fetching

    private fun attemptStatusFor(result: LyricsResult): LyricsAttemptStatus {
        if (result.isInstrumental) return LyricsAttemptStatus.INSTRUMENTAL
        return when (result.syncType) {
            LyricsSyncType.WORD_SYNCED -> LyricsAttemptStatus.WORD_SYNCED
            LyricsSyncType.LINE_SYNCED -> LyricsAttemptStatus.LINE_SYNCED
            LyricsSyncType.PLAIN -> LyricsAttemptStatus.PLAIN
            LyricsSyncType.INSTRUMENTAL -> LyricsAttemptStatus.INSTRUMENTAL
        }
    }

    private fun uiStateForResult(result: LyricsResult): LyricsUiState =
        if (result.isInstrumental) LyricsUiState.Instrumental(result.providerLabel)
        else LyricsUiState.Loaded(result)

    private fun loadLyricsForTrack(
        track: Track?,
        forceRefresh: Boolean,
        providerOverride: LyricsProviderId? = _uiState.value.selectedLyricsProvider,
    ) {
        lyricsJob?.cancel()
        translateJob?.cancel()
        val settings = _uiState.value.lyricsSettings
        if (!settings.enabled) {
            _uiState.update { it.copy(lyricsState = LyricsUiState.Disabled) }
            return
        }
        if (track == null) {
            _uiState.update { it.copy(lyricsState = LyricsUiState.Idle) }
            return
        }

        if (providerOverride != null) {
            if (!forceRefresh) {
                val cached = lyricsRepository.getCachedForProvider(track.id, providerOverride)
                if (cached != null) {
                    val status = attemptStatusFor(cached)
                    _uiState.update {
                        it.copy(
                            selectedLyricsProvider = providerOverride,
                            lyricsProviderStatuses = it.lyricsProviderStatuses + (providerOverride to status),
                            lyricsState = uiStateForResult(cached),
                        )
                    }
                    return
                }
            }
            _uiState.update {
                it.copy(
                    selectedLyricsProvider = providerOverride,
                    lyricsState = LyricsUiState.Loading,
                )
            }
            lyricsJob = viewModelScope.launch {
                val outcome = withContext(Dispatchers.IO) {
                    lyricsRepository.fetchFromProvider(track, providerOverride, forceRefresh = forceRefresh)
                }
                val latest = _uiState.value
                if (latest.playback.currentTrack?.id != track.id || latest.selectedLyricsProvider != providerOverride) {
                    return@launch
                }
                if (!latest.lyricsSettings.enabled) {
                    _uiState.update { it.copy(lyricsState = LyricsUiState.Disabled) }
                    return@launch
                }
                _uiState.update { st ->
                    when (outcome) {
                        is SingleProviderFetchResult.Success -> st.copy(
                            lyricsProviderStatuses = st.lyricsProviderStatuses + (providerOverride to attemptStatusFor(outcome.result)),
                            lyricsState = uiStateForResult(outcome.result),
                        )
                        is SingleProviderFetchResult.Empty -> {
                            val hasVideoId = track.source == TrackSource.YOUTUBE_MUSIC &&
                                (track.sourceId ?: track.uriString).length == 11
                            val msg = if (providerOverride == LyricsProviderId.YOUTUBE_MUSIC && !hasVideoId) {
                                "YouTube Music lyrics are only available for YouTube tracks."
                            } else {
                                "No lyrics found on ${providerOverride.displayName}."
                            }
                            st.copy(
                                lyricsProviderStatuses = st.lyricsProviderStatuses + (providerOverride to LyricsAttemptStatus.NO_MATCH),
                                lyricsState = LyricsUiState.NotFound(providerId = providerOverride, message = msg),
                            )
                        }
                        is SingleProviderFetchResult.RateLimited -> st.copy(
                            lyricsProviderStatuses = st.lyricsProviderStatuses + (providerOverride to LyricsAttemptStatus.RATE_LIMITED),
                            lyricsState = LyricsUiState.Error(
                                message = "${providerOverride.displayName} is rate-limited right now. Try another provider or retry later.",
                                providerId = providerOverride,
                                rateLimited = true,
                            ),
                        )
                        is SingleProviderFetchResult.Failed -> st.copy(
                            lyricsProviderStatuses = st.lyricsProviderStatuses + (providerOverride to LyricsAttemptStatus.ERROR),
                            lyricsState = LyricsUiState.Error(
                                message = "Couldn't load lyrics from ${providerOverride.displayName}: ${outcome.message}",
                                providerId = providerOverride,
                            ),
                        )
                    }
                }
            }
            return
        }

        if (!forceRefresh) {
            val cached = lyricsRepository.getCached(track.id)
            if (cached != null) {
                val status = attemptStatusFor(cached)
                _uiState.update {
                    it.copy(
                        selectedLyricsProvider = null,
                        lyricsProviderStatuses = it.lyricsProviderStatuses + (cached.providerId to status),
                        lyricsState = uiStateForResult(cached),
                    )
                }
                return
            }
        }

        _uiState.update {
            it.copy(
                selectedLyricsProvider = null,
                lyricsState = LyricsUiState.Loading,
                lyricsProviderStatuses = if (forceRefresh) emptyMap() else it.lyricsProviderStatuses,
            )
        }
        lyricsJob = viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                lyricsRepository.fetchLyrics(
                    track = track,
                    settings = settings,
                    forceRefresh = forceRefresh,
                    onAttemptStatus = { pid, status ->
                        _uiState.update { st ->
                            if (st.playback.currentTrack?.id != track.id || st.selectedLyricsProvider != null) {
                                st
                            } else {
                                st.copy(lyricsProviderStatuses = st.lyricsProviderStatuses + (pid to status))
                            }
                        }
                    },
                )
            }
            val latest = _uiState.value
            if (latest.playback.currentTrack?.id != track.id || latest.selectedLyricsProvider != null) {
                return@launch
            }
            if (!latest.lyricsSettings.enabled) {
                _uiState.update { it.copy(lyricsState = LyricsUiState.Disabled) }
                return@launch
            }
            _uiState.update {
                it.copy(
                    lyricsState = when {
                        result == null -> LyricsUiState.NotFound(
                            providerId = null,
                            message = "None of your enabled lyrics providers matched this track.",
                        )
                        else -> uiStateForResult(result)
                    },
                )
            }
        }
    }

    fun selectLyricsProvider(providerId: LyricsProviderId?) {
        val current = _uiState.value.playback.currentTrack ?: return
        if (providerId == null) {
            trackLyricsProviderOverrides.remove(current.id)
        } else {
            trackLyricsProviderOverrides[current.id] = providerId
        }
        _uiState.update { it.copy(selectedLyricsProvider = providerId) }
        loadLyricsForTrack(current, forceRefresh = false, providerOverride = providerId)
    }

    fun openLyricsSourcesSettings() {
        _uiState.update {
            it.copy(
                playerOpen = false,
                addonsScreenOpen = true,
            )
        }
    }

    fun retryLyrics() {
        val current = _uiState.value.playback.currentTrack ?: return
        loadLyricsForTrack(
            track = current,
            forceRefresh = true,
            providerOverride = _uiState.value.selectedLyricsProvider,
        )
    }

    fun toggleLyricsTranslation() {
        val current = _uiState.value.lyricsState as? LyricsUiState.Loaded ?: return
        if (current.showingTranslation) {
            _uiState.update {
                it.copy(lyricsState = current.copy(showingTranslation = false, translateError = null))
            }
            return
        }
        val alreadyTranslated = current.result.lines.any { !it.translation.isNullOrBlank() }
        if (alreadyTranslated) {
            _uiState.update {
                it.copy(lyricsState = current.copy(showingTranslation = true, translateError = null))
            }
            return
        }
        translateJob?.cancel()
        _uiState.update {
            it.copy(lyricsState = current.copy(translating = true, translateError = null))
        }
        val trackId = current.result.trackId
        val providerId = current.result.providerId
        translateJob = viewModelScope.launch {
            val translated = withContext(Dispatchers.IO) {
                LyricsTranslator.translateLines(current.result.lines)
            }
            val latest = _uiState.value.lyricsState as? LyricsUiState.Loaded ?: return@launch
            if (latest.result.trackId != trackId || latest.result.providerId != providerId) return@launch
            if (translated == null) {
                _uiState.update {
                    it.copy(
                        lyricsState = latest.copy(
                            translating = false,
                            translateError = "Translation unavailable right now",
                        ),
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        lyricsState = latest.copy(
                            result = latest.result.copy(lines = translated),
                            showingTranslation = true,
                            translating = false,
                            translateError = null,
                        ),
                    )
                }
            }
        }
    }

    fun setLyricsEnabled(enabled: Boolean) {
        val updated = _uiState.value.lyricsSettings.copy(enabled = enabled)
        _uiState.update {
            it.copy(
                lyricsSettings = updated,
                lyricsState = if (enabled) it.lyricsState else LyricsUiState.Disabled,
            )
        }
        store.saveLyricsSettings(updated)
        if (!enabled) {
            lyricsJob?.cancel()
            translateJob?.cancel()
        } else {
            loadLyricsForTrack(_uiState.value.playback.currentTrack, forceRefresh = false)
        }
    }

    fun setLyricsPreviewEnabled(enabled: Boolean) {
        val updated = _uiState.value.lyricsSettings.copy(showPreview = enabled)
        _uiState.update { it.copy(lyricsSettings = updated) }
        store.saveLyricsSettings(updated)
    }

    fun setLyricsOffsetMs(offsetMs: Int) {
        val clamped = offsetMs.coerceIn(-5000, 5000)
        val updated = _uiState.value.lyricsSettings.copy(offsetMs = clamped)
        _uiState.update { it.copy(lyricsSettings = updated) }
        store.saveLyricsSettings(updated)
    }

    fun setLyricsFontStyle(
        bold: Boolean = _uiState.value.lyricsSettings.fontBold,
        italic: Boolean = _uiState.value.lyricsSettings.fontItalic,
        underline: Boolean = _uiState.value.lyricsSettings.fontUnderline,
        shadow: Boolean = _uiState.value.lyricsSettings.fontShadow,
    ) {
        val updated = _uiState.value.lyricsSettings.copy(
            fontBold = bold,
            fontItalic = italic,
            fontUnderline = underline,
            fontShadow = shadow,
        )
        _uiState.update { it.copy(lyricsSettings = updated) }
        store.saveLyricsSettings(updated)
    }

    fun toggleLyricsProvider(providerId: LyricsProviderId) {
        val updatedProviders = _uiState.value.lyricsSettings.providers.map {
            if (it.id == providerId) it.copy(enabled = !it.enabled) else it
        }
        val updated = _uiState.value.lyricsSettings.copy(providers = updatedProviders)
        val disabledSelected = updatedProviders.firstOrNull { it.id == providerId }?.enabled == false &&
            _uiState.value.selectedLyricsProvider == providerId
        val nextOverride = if (disabledSelected) {
            _uiState.value.playback.currentTrack?.id?.let { trackLyricsProviderOverrides.remove(it) }
            null
        } else {
            _uiState.value.selectedLyricsProvider
        }
        _uiState.update {
            it.copy(
                lyricsSettings = updated,
                selectedLyricsProvider = nextOverride,
                lyricsProviderStatuses = emptyMap(),
            )
        }
        store.saveLyricsSettings(updated)
        lyricsRepository.clearCache()
        if (updated.enabled) {
            loadLyricsForTrack(_uiState.value.playback.currentTrack, forceRefresh = true, providerOverride = nextOverride)
        }
    }

    fun moveLyricsProvider(providerId: LyricsProviderId, direction: Int) {
        val current = _uiState.value.lyricsSettings.providers.toMutableList()
        val idx = current.indexOfFirst { it.id == providerId }
        val target = idx + direction
        if (idx < 0 || target !in current.indices) return
        val item = current.removeAt(idx)
        current.add(target, item)
        val updated = _uiState.value.lyricsSettings.copy(providers = current)
        _uiState.update { it.copy(lyricsSettings = updated, lyricsProviderStatuses = emptyMap()) }
        store.saveLyricsSettings(updated)
        lyricsRepository.clearCache()
        if (updated.enabled) {
            loadLyricsForTrack(
                _uiState.value.playback.currentTrack,
                forceRefresh = true,
                providerOverride = _uiState.value.selectedLyricsProvider,
            )
        }
    }

    fun showNotice(message: String, durationMs: Long = 2600L) {
        _uiState.update { it.copy(notice = message) }
        noticeJob?.cancel()
        noticeJob = viewModelScope.launch {
            delay(durationMs)
            _uiState.update { if (it.notice == message) it.copy(notice = null) else it }
        }
    }

    // Navigation & Filtering
    fun selectTab(tab: LibraryTab) {
        _uiState.update {
            it.copy(
                activeTab = tab,
                selectedFolder = null,
                selectedPlaylistId = null,
                addonsScreenOpen = false,
            )
        }
    }

    fun openFolder(folderName: String?) {
        _uiState.update { it.copy(selectedFolder = folderName) }
    }

    fun openPlaylist(playlistId: String?) {
        _uiState.update { it.copy(selectedPlaylistId = playlistId) }
    }

    fun setSearchOpen(open: Boolean) {
        _uiState.update {
            it.copy(
                searchOpen = open,
                searchQuery = if (open) it.searchQuery else "",
            )
        }
    }

    fun setSearchQuery(query: String) {
        _uiState.update { it.copy(searchQuery = query) }
    }

    fun setOnlineQuery(query: String) {
        _uiState.update {
            it.copy(
                onlineQuery = query,
                suggestionsDismissed = false,
                searchSuggestions = if (query.isBlank()) SearchSuggestions() else it.searchSuggestions,
                loadingSuggestions = query.trim().length >= 2 && SpotifyClient.extractPlaylistId(query) == null,
            )
        }
        suggestJob?.cancel()
        val trimmed = query.trim()
        if (trimmed.length < 2 || SpotifyClient.extractPlaylistId(trimmed) != null) {
            _uiState.update { it.copy(searchSuggestions = SearchSuggestions(), loadingSuggestions = false) }
            return
        }
        suggestJob = viewModelScope.launch {
            delay(250L)
            val ytAccount = _uiState.value.youtubeAccount
            val res = withContext(Dispatchers.IO) {
                runCatching { YouTubeMusicClient.fetchSearchSuggestions(trimmed, ytAccount) }
                    .getOrDefault(SearchSuggestions())
            }
            if (_uiState.value.onlineQuery.trim() != trimmed) return@launch
            _uiState.update {
                it.copy(searchSuggestions = res, loadingSuggestions = false)
            }
        }
    }

    fun dismissSearchSuggestions() {
        suggestJob?.cancel()
        _uiState.update {
            it.copy(suggestionsDismissed = true, loadingSuggestions = false)
        }
    }

    fun setOnlineFilter(filter: OnlineFilter) {
        _uiState.update { it.copy(onlineFilter = filter, onlineError = null) }
        if (_uiState.value.onlineQuery.isNotBlank()) {
            runOnlineSearch(_uiState.value.onlineQuery, filter)
        } else if (filter == OnlineFilter.ADDONS) {
            loadAddonCatalog()
        }
    }

    fun loadAddonCatalog() {
        val customAddons = _uiState.value.addons.filter { it.enabled && it.kind == "CUSTOM" }
        if (customAddons.isEmpty()) {
            _uiState.update { it.copy(addonCatalogResults = emptyList(), onlineError = null) }
            return
        }
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update { it.copy(onlineSearching = true, onlineError = null) }
            val errors = mutableListOf<String>()
            val catalog = customAddons.map { addon ->
                async(Dispatchers.IO) {
                    runCatching { AddonClient.fetchCatalog(addon) }
                        .onFailure { synchronized(errors) { errors.add("${addon.name}: ${it.message}") } }
                        .getOrDefault(emptyList())
                }
            }.awaitAll().flatten()
            _uiState.update {
                it.copy(
                    addonCatalogResults = catalog,
                    onlineSearching = false,
                    onlineError = if (catalog.isEmpty() && errors.isNotEmpty()) errors.joinToString("\n") else null,
                )
            }
        }
    }

    fun setAddonsScreenOpen(open: Boolean) {
        _uiState.update { it.copy(addonsScreenOpen = open) }
    }

    fun setYtLoginDialogOpen(open: Boolean) {
        _uiState.update { it.copy(ytLoginDialogOpen = open) }
    }

    fun setSpotifyLoginDialogOpen(open: Boolean) {
        _uiState.update { it.copy(spotifyLoginDialogOpen = open) }
    }

    fun setPlayerOpen(open: Boolean) {
        _uiState.update { it.copy(playerOpen = open) }
    }

    private fun loadInitialDiscovery(addons: List<AddonConfig>, ytAccount: YouTubeAccount?) {
        viewModelScope.launch {
            val ytAddon = addons.firstOrNull { it.kind == "YOUTUBE_MUSIC" && it.enabled }
            val jioAddon = addons.firstOrNull { it.kind == "JIOSAAVN" && it.enabled }
            val hits = withContext(Dispatchers.IO) {
                var ytHits: List<Track> = emptyList()
                if (ytAddon != null) {
                    ytHits = runCatching { YouTubeMusicClient.fetchHomeFeed(ytAccount) }
                        .getOrDefault(emptyList())
                    if (ytHits.isEmpty()) {
                        ytHits = runCatching { YouTubeMusicClient.searchSongs("top hits", ytAccount) }
                            .getOrDefault(emptyList())
                    }
                }
                if (ytHits.isNotEmpty()) {
                    ytHits
                } else if (jioAddon != null) {
                    runCatching { JioSaavnClient.searchSongs("top hits", jioAddon.qualityKbps) }
                        .getOrDefault(emptyList())
                } else {
                    emptyList()
                }
            }
            if (hits.isNotEmpty() && _uiState.value.onlineQuery.isBlank() && _uiState.value.onlineResults.isEmpty()) {
                _uiState.update { it.copy(onlineResults = hits) }
            }
        }
    }

    // Real Online Search across enabled addons in priority order + Spotify playlist URL import
    fun runOnlineSearch(
        query: String = _uiState.value.onlineQuery,
        filter: OnlineFilter = _uiState.value.onlineFilter,
    ) {
        val clean = query.trim()
        if (clean.isEmpty()) return

        // Direct Spotify playlist link/URI pasted into search bar -> import without login
        val spPlaylistId = SpotifyClient.extractPlaylistId(clean)
        if (spPlaylistId != null) {
            importSpotifyPlaylistFromUrl(clean, openAfterImport = true)
            return
        }

        suggestJob?.cancel()
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    onlineQuery = clean,
                    onlineFilter = filter,
                    onlineSearching = true,
                    onlineError = null,
                    suggestionsDismissed = true,
                    loadingSuggestions = false,
                )
            }
            val st = _uiState.value
            val enabledAddons = st.addons.filter { it.enabled }
            val errors = mutableListOf<String>()

            val filteredAddons = enabledAddons.filter { addon ->
                when (filter) {
                    OnlineFilter.ALL -> addon.kind != "SPOTIFY" || st.spotifyAccount != null
                    OnlineFilter.JIOSAAVN -> addon.kind == "JIOSAAVN"
                    OnlineFilter.YOUTUBE_MUSIC -> addon.kind == "YOUTUBE_MUSIC"
                    OnlineFilter.SPOTIFY -> addon.kind == "SPOTIFY"
                    OnlineFilter.ADDONS -> addon.kind == "CUSTOM"
                }
            }

            if (filter == OnlineFilter.SPOTIFY && st.spotifyAccount == null) {
                _uiState.update {
                    it.copy(
                        onlineResults = emptyList(),
                        onlineSearching = false,
                        onlineError = "Paste a public Spotify playlist link above to import without login, or sign in to Spotify from Accounts & Addons to search tracks.",
                    )
                }
                return@launch
            }

            val tasks = filteredAddons.map { addon ->
                async(Dispatchers.IO) {
                    runCatching {
                        when (addon.kind) {
                            "JIOSAAVN" -> JioSaavnClient.searchSongs(clean, addon.qualityKbps)
                            "YOUTUBE_MUSIC" -> YouTubeMusicClient.searchSongs(clean, st.youtubeAccount)
                            "SPOTIFY" -> {
                                val acc = st.spotifyAccount ?: return@runCatching emptyList()
                                SpotifyClient.searchTracks(clean, acc)
                            }
                            else -> AddonClient.search(addon, clean)
                        }
                    }.onFailure {
                        synchronized(errors) { errors.add("${addon.name}: ${it.message}") }
                    }.getOrDefault(emptyList())
                }
            }

            if (tasks.isEmpty()) {
                _uiState.update {
                    it.copy(
                        onlineResults = emptyList(),
                        onlineSearching = false,
                        onlineError = "No enabled source matches this filter. Open Addons to enable one.",
                    )
                }
                return@launch
            }

            val merged = tasks.awaitAll().flatten()
            _uiState.update {
                it.copy(
                    onlineResults = merged,
                    onlineSearching = false,
                    onlineError = if (merged.isEmpty() && errors.isNotEmpty()) errors.joinToString("\n") else null,
                )
            }
        }
    }

    // YouTube Music Account Login / Logout / Liked Songs
    fun onYouTubeCookieCaptured(cookie: String) {
        viewModelScope.launch {
            _uiState.update { it.copy(ytLoginDialogOpen = false) }
            showNotice("Verifying YouTube Music session...")
            val account = withContext(Dispatchers.IO) {
                runCatching { YouTubeMusicClient.fetchAccountInfo(cookie) }
                    .getOrElse {
                        YouTubeAccount(
                            cookie = cookie,
                            displayName = "YouTube Music Account",
                            handle = "Signed in",
                        )
                    }
            }
            YouTubeMusicClient.onSessionChanged()
            withContext(Dispatchers.IO) { store.saveYouTubeAccount(account) }
            _uiState.update { it.copy(youtubeAccount = account) }
            showNotice("Signed in as ${account.displayName}")
        }
    }

    fun signOutYouTube() {
        viewModelScope.launch {
            YouTubeMusicClient.onSessionChanged()
            withContext(Dispatchers.IO) { store.saveYouTubeAccount(null) }
            try {
                CookieManager.getInstance().removeAllCookies(null)
                CookieManager.getInstance().flush()
            } catch (_: Exception) {
            }
            _uiState.update { it.copy(youtubeAccount = null) }
            showNotice("Signed out of YouTube Music")
        }
    }

    fun loadYouTubeLikedMusic() {
        val account = _uiState.value.youtubeAccount ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingYtLikes = true) }
            val result = withContext(Dispatchers.IO) {
                runCatching { YouTubeMusicClient.fetchLikedSongs(account) }
            }
            result.fold(
                onSuccess = { likedTracks ->
                    if (likedTracks.isEmpty()) {
                        showNotice("No liked tracks returned by YouTube Music")
                    } else {
                        _uiState.update { st ->
                            val existingIds = st.tracks.map { it.id }.toSet()
                            val newTracks = likedTracks.filter { it.id !in existingIds }
                            val mergedTracks = (st.tracks + newTracks).sortedBy { it.title.lowercase() }
                            val plId = "yt_liked_music"
                            val updatedPl = Playlist(
                                id = plId,
                                name = "YouTube Music Likes",
                                trackIds = likedTracks.map { it.id },
                                isRemoteYouTube = true,
                            )
                            val mergedPlaylists = listOf(updatedPl) + st.playlists.filterNot { it.id == plId }
                            viewModelScope.launch(Dispatchers.IO) {
                                store.saveTracks(mergedTracks)
                                store.savePlaylists(mergedPlaylists)
                            }
                            st.copy(
                                tracks = mergedTracks,
                                playlists = mergedPlaylists,
                                selectedPlaylistId = plId,
                                activeTab = LibraryTab.PLAYLISTS,
                                addonsScreenOpen = false,
                                isLoadingYtLikes = false,
                            )
                        }
                        showNotice("Loaded ${likedTracks.size} liked tracks")
                    }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isLoadingYtLikes = false) }
                    showNotice("Could not load likes: ${err.message}")
                },
            )
            _uiState.update { it.copy(isLoadingYtLikes = false) }
        }
    }

    // Spotify Optional Account Login, Library & Public Playlist Import
    fun onSpotifyTokenCaptured(bearerToken: String, clientToken: String?) {
        viewModelScope.launch {
            _uiState.update { it.copy(spotifyLoginDialogOpen = false, isLoadingSpotify = true) }
            showNotice("Connecting Spotify account...")
            val profile = withContext(Dispatchers.IO) {
                SpotifyClient.fetchAccountProfile(bearerToken, clientToken)
            }
            withContext(Dispatchers.IO) { store.saveSpotifyAccount(profile) }
            _uiState.update { it.copy(spotifyAccount = profile, isLoadingSpotify = false) }
            showNotice("Connected Spotify as ${profile.displayName}")
            loadSpotifyLibrary()
        }
    }

    fun signOutSpotify() {
        viewModelScope.launch {
            withContext(Dispatchers.IO) { store.saveSpotifyAccount(null) }
            _uiState.update { it.copy(spotifyAccount = null, spotifyPlaylists = emptyList()) }
            showNotice("Signed out of Spotify")
        }
    }

    fun loadSpotifyLibrary() {
        val account = _uiState.value.spotifyAccount ?: return
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSpotify = true) }
            val result = withContext(Dispatchers.IO) {
                runCatching { SpotifyClient.fetchLibraryPlaylists(account) }
            }
            result.fold(
                onSuccess = { list ->
                    _uiState.update { it.copy(spotifyPlaylists = list, isLoadingSpotify = false) }
                    showNotice("Loaded ${list.size} Spotify playlists")
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isLoadingSpotify = false) }
                    showNotice("Spotify library error: ${err.message}")
                },
            )
        }
    }

    fun importSpotifyPlaylistById(playlistId: String, fallbackName: String) {
        val account = _uiState.value.spotifyAccount
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSpotify = true) }
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    if (account != null) {
                        val tracks = SpotifyClient.fetchPlaylistTracks(account, playlistId)
                        fallbackName to tracks
                    } else {
                        SpotifyClient.fetchPublicPlaylist(playlistId)
                    }
                }
            }
            result.fold(
                onSuccess = { (name, tracks) ->
                    saveImportedSpotifyPlaylist("sp_pl_$playlistId", name, tracks, openAfterImport = true)
                },
                onFailure = { err ->
                    _uiState.update { it.copy(isLoadingSpotify = false) }
                    showNotice("Spotify import failed: ${err.message}")
                },
            )
        }
    }

    fun importSpotifyPlaylistFromUrl(urlOrUri: String, openAfterImport: Boolean = false) {
        val playlistId = SpotifyClient.extractPlaylistId(urlOrUri)
        if (playlistId == null) {
            showNotice("Enter a valid Spotify playlist link or URI")
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(isLoadingSpotify = true, onlineSearching = openAfterImport) }
            val result = withContext(Dispatchers.IO) {
                runCatching { SpotifyClient.fetchPublicPlaylist(playlistId) }
            }
            result.fold(
                onSuccess = { (name, tracks) ->
                    saveImportedSpotifyPlaylist("sp_pl_$playlistId", name, tracks, openAfterImport = openAfterImport)
                },
                onFailure = { err ->
                    _uiState.update {
                        it.copy(
                            isLoadingSpotify = false,
                            onlineSearching = false,
                            onlineError = if (openAfterImport) err.message else it.onlineError,
                        )
                    }
                    showNotice("Spotify import failed: ${err.message}")
                },
            )
        }
    }

    private fun saveImportedSpotifyPlaylist(
        plId: String,
        name: String,
        tracks: List<Track>,
        openAfterImport: Boolean,
    ) {
        if (tracks.isEmpty()) {
            _uiState.update { it.copy(isLoadingSpotify = false, onlineSearching = false) }
            showNotice("No tracks found in Spotify playlist")
            return
        }
        _uiState.update { st ->
            val existingIds = st.tracks.map { it.id }.toSet()
            val newTracks = tracks.filter { it.id !in existingIds }
            val mergedTracks = (st.tracks + newTracks).sortedBy { it.title.lowercase() }
            val playlist = Playlist(
                id = plId,
                name = name,
                trackIds = tracks.map { it.id },
                isRemoteSpotify = true,
            )
            val mergedPlaylists = listOf(playlist) + st.playlists.filterNot { it.id == plId }
            viewModelScope.launch(Dispatchers.IO) {
                store.saveTracks(mergedTracks)
                store.savePlaylists(mergedPlaylists)
            }
            st.copy(
                tracks = mergedTracks,
                playlists = mergedPlaylists,
                onlineResults = if (openAfterImport) tracks else st.onlineResults,
                onlineSearching = false,
                onlineError = null,
                isLoadingSpotify = false,
                activeTab = if (openAfterImport) LibraryTab.PLAYLISTS else st.activeTab,
                selectedPlaylistId = if (openAfterImport) plId else st.selectedPlaylistId,
                addonsScreenOpen = false,
            )
        }
        showNotice("Imported \"${name}\" (${tracks.size} tracks)")
    }

    // Addon management & priority ordering (matching original BitChord)
    fun setPreferAddonsForPlayback(enabled: Boolean) {
        _uiState.update { it.copy(preferAddonsForPlayback = enabled) }
        viewModelScope.launch(Dispatchers.IO) { store.savePreferAddonsForPlayback(enabled) }
        showNotice(
            if (enabled) "Secondary fallback enabled (JioSaavn / addons)"
            else "YouTube Music only (no automatic fallback)",
        )
    }

    fun moveAddonPriority(addonId: String, delta: Int) {
        _uiState.update { st ->
            val list = st.addons.toMutableList()
            val idx = list.indexOfFirst { it.id == addonId }
            val target = idx + delta
            if (idx < 0 || target !in list.indices) return@update st
            val item = list.removeAt(idx)
            list.add(target, item)
            viewModelScope.launch(Dispatchers.IO) { store.saveAddons(list) }
            st.copy(addons = list)
        }
    }

    fun toggleAddon(addonId: String) {
        _uiState.update { st ->
            val updated = st.addons.map { a ->
                if (a.id == addonId) a.copy(enabled = !a.enabled) else a
            }
            viewModelScope.launch(Dispatchers.IO) { store.saveAddons(updated) }
            st.copy(addons = updated)
        }
    }

    fun setJioSaavnQuality(kbps: Int) {
        _uiState.update { st ->
            val updated = st.addons.map { a ->
                if (a.kind == "JIOSAAVN") a.copy(qualityKbps = kbps) else a
            }
            viewModelScope.launch(Dispatchers.IO) { store.saveAddons(updated) }
            st.copy(addons = updated)
        }
        showNotice("JioSaavn quality set to $kbps kbps")
    }

    fun clearAddonInstallError() {
        _uiState.update { it.copy(addonInstallError = null) }
    }

    fun clearAddonEditError() {
        _uiState.update { it.copy(addonEditError = null) }
    }

    fun addCustomAddon(name: String, url: String, onSuccess: () -> Unit = {}) {
        val cleanUrl = url.trim()
        if (!HttpHelper.isSafeHttpUrl(cleanUrl)) {
            _uiState.update { it.copy(addonInstallError = "URL must start with https:// or http://") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(addonInstallBusy = true, addonInstallError = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching { AddonClient.installFromUrl(name, cleanUrl) }
            }
            result.fold(
                onSuccess = { loaded ->
                    val entry = loaded.config
                    _uiState.update { st ->
                        val withoutDup = st.addons.filterNot { it.id == entry.id && !it.isBuiltIn }
                        val updated = withoutDup + entry
                        viewModelScope.launch(Dispatchers.IO) { store.saveAddons(updated) }
                        st.copy(
                            addons = updated,
                            addonInstallBusy = false,
                            addonInstallError = null,
                            addonTestStatus = st.addonTestStatus + (entry.id to loaded.statusMessage),
                        )
                    }
                    showNotice("Installed addon \"${entry.name}\"")
                    onSuccess()
                },
                onFailure = { err ->
                    val msg = SharedNetwork.redactForLog(err.message ?: "Could not reach addon or invalid manifest")
                    _uiState.update { it.copy(addonInstallBusy = false, addonInstallError = msg) }
                },
            )
        }
    }

    fun editAddon(addonId: String, newName: String, newUrl: String, onSuccess: () -> Unit = {}) {
        val existing = _uiState.value.addons.firstOrNull { it.id == addonId && !it.isBuiltIn } ?: return
        val cleanUrl = newUrl.trim()
        if (!HttpHelper.isSafeHttpUrl(cleanUrl)) {
            _uiState.update { it.copy(addonEditError = "URL must start with https:// or http://") }
            return
        }
        viewModelScope.launch {
            _uiState.update { it.copy(addonEditBusy = true, addonEditError = null) }
            val result = withContext(Dispatchers.IO) {
                runCatching { AddonClient.editFromUrl(existing, newName, cleanUrl) }
            }
            result.fold(
                onSuccess = { loaded ->
                    val updatedEntry = loaded.config
                    _uiState.update { st ->
                        val updatedList = st.addons.map { if (it.id == addonId) updatedEntry else it }
                        viewModelScope.launch(Dispatchers.IO) { store.saveAddons(updatedList) }
                        st.copy(
                            addons = updatedList,
                            addonEditBusy = false,
                            addonEditError = null,
                            addonTestStatus = st.addonTestStatus + (addonId to loaded.statusMessage),
                        )
                    }
                    showNotice("Updated addon \"${updatedEntry.name}\"")
                    onSuccess()
                },
                onFailure = { err ->
                    val msg = SharedNetwork.redactForLog(err.message ?: "Could not validate updated manifest")
                    _uiState.update { it.copy(addonEditBusy = false, addonEditError = msg) }
                },
            )
        }
    }

    fun removeAddon(addonId: String) {
        _uiState.update { st ->
            val updated = st.addons.filterNot { it.id == addonId && !it.isBuiltIn }
            viewModelScope.launch(Dispatchers.IO) { store.saveAddons(updated) }
            st.copy(
                addons = updated,
                addonTestStatus = st.addonTestStatus - addonId,
            )
        }
        showNotice("Addon removed")
    }

    fun testAddon(addon: AddonConfig) {
        _uiState.update { it.copy(addonTestStatus = it.addonTestStatus + (addon.id to "Testing...")) }
        viewModelScope.launch {
            val status = withContext(Dispatchers.IO) {
                runCatching {
                    when (addon.kind) {
                        "JIOSAAVN" -> {
                            val hits = JioSaavnClient.searchSongs("a", addon.qualityKbps)
                            if (hits.isNotEmpty()) "Connected (${hits.size} results)" else "Reachable"
                        }
                        "YOUTUBE_MUSIC" -> {
                            val hits = YouTubeMusicClient.searchSongs("music", _uiState.value.youtubeAccount)
                            val mode = if (_uiState.value.youtubeAccount != null) "signed in" else "guest mode"
                            if (hits.isNotEmpty()) "Connected ($mode, ${hits.size} results)" else "Unavailable ($mode — no results)"
                        }
                        "SPOTIFY" -> {
                            val acc = _uiState.value.spotifyAccount
                            if (acc != null) {
                                val lists = SpotifyClient.fetchLibraryPlaylists(acc)
                                "Connected (${lists.size} playlists)"
                            } else {
                                "Ready (public playlist import active; sign in optional)"
                            }
                        }
                        else -> AddonClient.testConnection(addon)
                    }
                }.getOrElse { "Error: ${it.message ?: "Failed"}" }
            }
            _uiState.update { it.copy(addonTestStatus = it.addonTestStatus + (addon.id to status)) }
        }
    }

    fun saveRemoteTrackToLibrary(track: Track) {
        var added = false
        _uiState.update { st ->
            if (st.tracks.any { it.id == track.id }) return@update st
            added = true
            val merged = (st.tracks + track).sortedBy { it.title.lowercase() }
            viewModelScope.launch(Dispatchers.IO) { store.saveTracks(merged) }
            st.copy(tracks = merged)
        }
        showNotice(if (added) "Saved \"${track.title}\" to library" else "Already in library")
    }

    // Zero-permission SAF audio download to a user-selected local file
    fun requestDownload(track: Track) {
        if (!track.isRemote) {
            showNotice("This track is already on your device")
            return
        }
        if (_uiState.value.downloadingTrackId != null) {
            showNotice("Another download is already in progress")
            return
        }
        val st = _uiState.value
        _uiState.update { it.copy(downloadingTrackId = track.id, downloadProgress = 0) }
        showNotice("Preparing download for \"${track.title}\"...")
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val stream = SourcePriorityResolver.resolve(
                        track = track,
                        addons = st.addons,
                        ytAccount = st.youtubeAccount,
                        allowSecondaryFallback = st.preferAddonsForPlayback,
                    )
                    val (ext, mime) = AudioDownloader.extensionAndMimeFor(stream)
                    val suggested = AudioDownloader.sanitizeFileName(track.title, track.artist, ext)
                    PendingDownload(
                        track = track,
                        stream = stream,
                        suggestedFileName = suggested,
                        mimeType = mime,
                    )
                }
            }
            result.fold(
                onSuccess = { pending ->
                    _uiState.update { it.copy(pendingDownload = pending, downloadProgress = 0) }
                },
                onFailure = { err ->
                    _uiState.update { it.copy(downloadingTrackId = null, downloadProgress = 0, pendingDownload = null) }
                    showNotice("Download unavailable: ${err.message ?: "Stream error"}")
                },
            )
        }
    }

    fun onDownloadDestinationCancelled() {
        _uiState.update {
            it.copy(pendingDownload = null, downloadingTrackId = null, downloadProgress = 0)
        }
    }

    fun downloadPendingToUri(destinationUri: Uri) {
        val pending = _uiState.value.pendingDownload ?: return
        _uiState.update {
            it.copy(pendingDownload = null, downloadingTrackId = pending.track.id, downloadProgress = 0)
        }
        showNotice("Downloading \"${pending.track.title}\"...")
        viewModelScope.launch {
            val result = withContext(Dispatchers.IO) {
                runCatching {
                    val bytes = AudioDownloader.downloadToUri(
                        context = getApplication(),
                        stream = pending.stream,
                        destinationUri = destinationUri,
                        onProgress = { pct ->
                            _uiState.update { cur ->
                                if (cur.downloadingTrackId == pending.track.id) cur.copy(downloadProgress = pct) else cur
                            }
                        },
                    )
                    val localTrack = runCatching {
                        store.readTrackFromUri(destinationUri, takePersistablePermission = true)
                    }.getOrNull()
                    bytes to localTrack
                }
            }
            result.fold(
                onSuccess = { (bytes, localTrack) ->
                    if (localTrack != null) {
                        _uiState.update { st ->
                            val existingIds = st.tracks.map { it.id }.toSet()
                            val merged = if (localTrack.id in existingIds) {
                                st.tracks
                            } else {
                                (st.tracks + localTrack).sortedBy { it.title.lowercase() }
                            }
                            if (localTrack.id !in existingIds) {
                                viewModelScope.launch(Dispatchers.IO) { store.saveTracks(merged) }
                            }
                            st.copy(tracks = merged, downloadingTrackId = null, downloadProgress = 100)
                        }
                    } else {
                        _uiState.update { it.copy(downloadingTrackId = null, downloadProgress = 100) }
                    }
                    val sizeLabel = if (bytes >= 1024L * 1024L) {
                        "%.1f MB".format(bytes / (1024.0 * 1024.0))
                    } else {
                        "${maxOf(1L, bytes / 1024L)} KB"
                    }
                    showNotice("Saved \"${pending.track.title}\" ($sizeLabel)")
                },
                onFailure = { err ->
                    _uiState.update { it.copy(downloadingTrackId = null, downloadProgress = 0) }
                    showNotice("Download failed: ${err.message ?: "Write error"}")
                },
            )
        }
    }

    // Importing audio files via zero-permission Storage Access Framework
    fun importUris(uris: List<Uri>) {
        if (uris.isEmpty()) return
        viewModelScope.launch {
            _uiState.update { it.copy(isImporting = true) }
            val imported = withContext(Dispatchers.IO) {
                uris.map { uri -> store.readTrackFromUri(uri, takePersistablePermission = true) }
            }
            var addedCount = 0
            _uiState.update { st ->
                val existingIds = st.tracks.map { it.id }.toSet()
                val newItems = imported.filter { it.id !in existingIds }
                addedCount = newItems.size
                val merged = (st.tracks + newItems).sortedBy { it.title.lowercase() }
                viewModelScope.launch(Dispatchers.IO) { store.saveTracks(merged) }
                st.copy(tracks = merged, isImporting = false)
            }
            showNotice(
                if (addedCount > 0) "Added $addedCount track${if (addedCount == 1) "" else "s"}"
                else "Selected tracks are already in your library",
            )
        }
    }

    fun openAndPlayExternalUri(uri: Uri) {
        viewModelScope.launch {
            val track = withContext(Dispatchers.IO) {
                store.readTrackFromUri(uri, takePersistablePermission = false)
            }
            var queueList: List<Track> = emptyList()
            _uiState.update { st ->
                val existing = st.tracks.firstOrNull { it.uriString == track.uriString }
                val merged = if (existing != null) st.tracks else (st.tracks + track).sortedBy { it.title.lowercase() }
                queueList = merged
                if (existing == null) {
                    viewModelScope.launch(Dispatchers.IO) { store.saveTracks(merged) }
                }
                st.copy(tracks = merged, playerOpen = true)
            }
            val startIdx = queueList.indexOfFirst { it.uriString == track.uriString }.coerceAtLeast(0)
            MusicService.enqueue(getApplication()) { service ->
                service.setQueueAndPlay(queueList, startIdx)
            }
        }
    }

    fun removeTrack(track: Track) {
        _uiState.update { st ->
            val updatedTracks = st.tracks.filterNot { it.id == track.id }
            val updatedPlaylists = st.playlists.map { p ->
                if (track.id in p.trackIds) p.copy(trackIds = p.trackIds.filterNot { it == track.id }) else p
            }
            viewModelScope.launch(Dispatchers.IO) {
                store.saveTracks(updatedTracks)
                store.savePlaylists(updatedPlaylists)
            }
            st.copy(tracks = updatedTracks, playlists = updatedPlaylists)
        }
        MusicService.enqueue(getApplication()) { it.removeTrackById(track.id) }
        showNotice("Removed \"${track.title}\"")
    }

    // Playback actions
    fun playTrack(track: Track, contextTracks: List<Track>) {
        val list = if (contextTracks.isNotEmpty()) contextTracks else _uiState.value.tracks
        val startIdx = list.indexOfFirst { it.id == track.id }.coerceAtLeast(0)
        MusicService.enqueue(getApplication()) { service ->
            service.setQueueAndPlay(list, startIdx)
        }
    }

    fun playQueueIndex(index: Int) {
        MusicService.enqueue(getApplication()) { it.playQueueIndex(index) }
    }

    fun togglePlay() {
        MusicService.enqueue(getApplication()) { it.togglePlay() }
    }

    fun seekTo(positionMs: Long) {
        MusicService.enqueue(getApplication()) { it.seekTo(positionMs) }
    }

    fun skipNext() {
        MusicService.enqueue(getApplication()) { it.skipNext() }
    }

    fun skipPrev() {
        MusicService.enqueue(getApplication()) { it.skipPrev() }
    }

    fun toggleShuffle() {
        MusicService.enqueue(getApplication()) { it.toggleShuffle() }
    }

    fun cycleRepeatMode() {
        MusicService.enqueue(getApplication()) { it.cycleRepeatMode() }
    }

    fun playNext(track: Track) {
        MusicService.enqueue(getApplication()) { it.playNext(track) }
        showNotice("Playing \"${track.title}\" next")
    }

    fun addToQueue(track: Track) {
        MusicService.enqueue(getApplication()) { it.addToQueue(track) }
        showNotice("Added \"${track.title}\" to queue")
    }

    fun moveQueueItem(from: Int, to: Int) {
        MusicService.enqueue(getApplication()) { it.moveQueueItem(from, to) }
    }

    fun removeFromQueue(index: Int) {
        MusicService.enqueue(getApplication()) { it.removeFromQueue(index) }
    }

    fun clearUpcomingQueue() {
        MusicService.enqueue(getApplication()) { it.clearUpcoming() }
        showNotice("Cleared upcoming queue")
    }

    // Playlist actions
    fun createPlaylist(name: String) {
        val clean = name.trim().ifEmpty { "New Playlist" }
        val pl = Playlist(
            id = "pl_${System.currentTimeMillis()}",
            name = clean,
            trackIds = emptyList(),
        )
        _uiState.update { st ->
            val updated = listOf(pl) + st.playlists
            viewModelScope.launch(Dispatchers.IO) { store.savePlaylists(updated) }
            st.copy(playlists = updated)
        }
        showNotice("Created \"$clean\"")
    }

    fun createPlaylistAndAddTrack(name: String, track: Track) {
        val clean = name.trim().ifEmpty { "New Playlist" }
        val pl = Playlist(
            id = "pl_${System.currentTimeMillis()}",
            name = clean,
            trackIds = listOf(track.id),
        )
        _uiState.update { st ->
            val existingIds = st.tracks.map { it.id }.toSet()
            val updatedTracks = if (track.id in existingIds) {
                st.tracks
            } else {
                (st.tracks + track).sortedBy { it.title.lowercase() }
            }
            val updatedPlaylists = listOf(pl) + st.playlists
            viewModelScope.launch(Dispatchers.IO) {
                if (track.id !in existingIds) store.saveTracks(updatedTracks)
                store.savePlaylists(updatedPlaylists)
            }
            st.copy(tracks = updatedTracks, playlists = updatedPlaylists)
        }
        showNotice("Added to \"$clean\"")
    }

    fun renamePlaylist(playlistId: String, newName: String) {
        val clean = newName.trim()
        if (clean.isEmpty()) return
        _uiState.update { st ->
            val updated = st.playlists.map { p -> if (p.id == playlistId) p.copy(name = clean) else p }
            viewModelScope.launch(Dispatchers.IO) { store.savePlaylists(updated) }
            st.copy(playlists = updated)
        }
        showNotice("Renamed to \"$clean\"")
    }

    fun deletePlaylist(playlistId: String) {
        _uiState.update { st ->
            val updated = st.playlists.filterNot { it.id == playlistId }
            viewModelScope.launch(Dispatchers.IO) { store.savePlaylists(updated) }
            st.copy(
                playlists = updated,
                selectedPlaylistId = if (st.selectedPlaylistId == playlistId) null else st.selectedPlaylistId,
            )
        }
        showNotice("Playlist deleted")
    }

    fun addTrackToPlaylist(playlistId: String, track: Track) {
        _uiState.update { st ->
            val existingIds = st.tracks.map { it.id }.toSet()
            val updatedTracks = if (track.id in existingIds) st.tracks else (st.tracks + track).sortedBy { it.title.lowercase() }
            val updatedPlaylists = st.playlists.map { p ->
                if (p.id != playlistId || track.id in p.trackIds) p
                else p.copy(trackIds = p.trackIds + track.id)
            }
            viewModelScope.launch(Dispatchers.IO) {
                if (track.id !in existingIds) store.saveTracks(updatedTracks)
                store.savePlaylists(updatedPlaylists)
            }
            st.copy(tracks = updatedTracks, playlists = updatedPlaylists)
        }
        showNotice("Added to playlist")
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        _uiState.update { st ->
            val updated = st.playlists.map { p ->
                if (p.id != playlistId) p
                else p.copy(trackIds = p.trackIds.filterNot { it == trackId })
            }
            viewModelScope.launch(Dispatchers.IO) { store.savePlaylists(updated) }
            st.copy(playlists = updated)
        }
    }
}
