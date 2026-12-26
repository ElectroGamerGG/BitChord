package com.bitchord.app.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes as PlatformAudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import androidx.annotation.OptIn
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.hls.HlsMediaSource
import androidx.media3.exoplayer.source.ProgressiveMediaSource
import com.bitchord.app.MainActivity
import com.bitchord.app.R
import com.bitchord.app.data.ArtworkLoader
import com.bitchord.app.data.MusicStore
import com.bitchord.app.data.SharedNetwork
import com.bitchord.app.data.SourcePriorityResolver
import com.bitchord.app.data.YouTubeMusicClient
import com.bitchord.app.model.PlaybackSnapshot
import com.bitchord.app.model.RepeatMode
import com.bitchord.app.model.ResolvedStream
import com.bitchord.app.model.Track
import com.bitchord.app.model.TrackSource
import com.metrolist.innertubex.InnerTubeLogLevel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlin.random.Random

/**
 * Background music playback service built on **Media3 ExoPlayer** + shared **OkHttpDataSource**
 * (matching headers, cookies, proxy config, and per-network IPv4 DNS memory with InnerTubeX).
 * Supports direct HTTP(S) audio, HLS, seekable SABR/UMP audio streams, and local SAF URIs.
 */
@OptIn(UnstableApi::class)
class MusicService : Service() {

    companion object {
        const val ACTION_TOGGLE_PLAY = "com.bitchord.app.ACTION_TOGGLE_PLAY"
        const val ACTION_NEXT = "com.bitchord.app.ACTION_NEXT"
        const val ACTION_PREV = "com.bitchord.app.ACTION_PREV"
        const val ACTION_STOP = "com.bitchord.app.ACTION_STOP"

        private const val TAG = "BitChordPlayer"
        private const val CHANNEL_ID = "bitchord_playback"
        private const val NOTIFICATION_ID = 1001
        private const val POLL_INTERVAL_MS = 400L

        private val _snapshot = MutableStateFlow(PlaybackSnapshot())
        val snapshot: StateFlow<PlaybackSnapshot> = _snapshot.asStateFlow()

        @Volatile
        private var instance: MusicService? = null

        private val pendingCommands = mutableListOf<(MusicService) -> Unit>()

        fun enqueue(context: Context, command: (MusicService) -> Unit) {
            val existing = instance
            if (existing != null) {
                command(existing)
                return
            }
            synchronized(pendingCommands) {
                pendingCommands.add(command)
            }
            val intent = Intent(context, MusicService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    context.startForegroundService(intent)
                } else {
                    context.startService(intent)
                }
            } catch (_: Exception) {
                try {
                    context.startService(intent)
                } catch (_: Exception) {
                }
            }
        }
    }

    private lateinit var store: MusicStore
    private lateinit var audioManager: AudioManager
    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var notificationManager: NotificationManager

    private var exoPlayer: ExoPlayer? = null
    private var activeSabrFactory: SabrDataSource.Factory? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var focusRequest: AudioFocusRequest? = null
    private var hasAudioFocus = false
    private var resumeOnFocusGain = false
    private var isForeground = false
    private var noisyReceiverRegistered = false

    private val queue = mutableListOf<Track>()
    private var queueIndex = -1
    private var shuffle = false
    private var repeatMode = RepeatMode.OFF
    private var isPreparing = false
    private var resolvedSourceBadge: String? = null
    private var lastError: String? = null
    @Volatile private var playGeneration = 0L
    private var activeRetryStage = 0 // 0 = initial, 1 = alternate YT / IPv4 retry, 2 = secondary fallback
    private var usingEmbedPlayer = false
    private val triedYouTubeVideoIds = LinkedHashSet<String>()
    private var activeStreamVideoId: String? = null

    private val handler = Handler(Looper.getMainLooper())
    private val progressRunnable = object : Runnable {
        override fun run() {
            if (usingEmbedPlayer) {
                if (!isPreparing && YouTubeEmbedBridge.isPlaying()) {
                    emitSnapshot(
                        positionMs = safeCurrentPosition(),
                        durationMs = safeDuration(),
                    )
                    handler.postDelayed(this, POLL_INTERVAL_MS)
                }
                return
            }
            val player = exoPlayer
            if (player != null && !isPreparing && player.isPlaying) {
                emitSnapshot(
                    positionMs = player.currentPosition.coerceAtLeast(0L),
                    durationMs = safeDuration(),
                )
                handler.postDelayed(this, POLL_INTERVAL_MS)
            }
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                pausePlayback()
            }
        }
    }

    private val focusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                hasAudioFocus = false
                resumeOnFocusGain = false
                pausePlayback()
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = isCurrentlyPlaying()
                pausePlayback(keepResumeFlag = true)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                exoPlayer?.volume = 0.25f
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                hasAudioFocus = true
                exoPlayer?.volume = 1f
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    resumePlayback()
                }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        instance = this
        SharedNetwork.init(this)
        store = MusicStore(this)
        shuffle = store.loadShuffle()
        repeatMode = store.loadRepeatMode()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        createNotificationChannel()
        initMediaSession()
        initWakeLock()
        YouTubeMusicClient.prewarmAsync(store.loadYouTubeAccount())

        val commands = synchronized(pendingCommands) {
            val copy = pendingCommands.toList()
            pendingCommands.clear()
            copy
        }
        commands.forEach { it(this) }
        if (queue.isEmpty()) {
            emitSnapshot()
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        MediaButtonReceiver.handleIntent(mediaSession, intent)
        when (intent?.action) {
            ACTION_TOGGLE_PLAY -> togglePlay()
            ACTION_NEXT -> skipNext()
            ACTION_PREV -> skipPrev()
            ACTION_STOP -> stopAndClose()
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !isForeground) {
            showNotification()
        }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onTaskRemoved(rootIntent: Intent?) {
        if (!isCurrentlyPlaying()) {
            stopAndClose()
        }
        super.onTaskRemoved(rootIntent)
    }

    override fun onDestroy() {
        stopProgressPolling()
        releasePlayer()
        abandonAudioFocus()
        unregisterNoisyReceiver()
        releaseWakeLock()
        try {
            mediaSession.isActive = false
            mediaSession.release()
        } catch (_: Exception) {
        }
        if (instance === this) {
            instance = null
        }
        super.onDestroy()
    }

    // Public control methods called by MusicViewModel

    fun setQueueAndPlay(tracks: List<Track>, startIndex: Int) {
        if (tracks.isEmpty()) return
        queue.clear()
        queue.addAll(tracks)
        queueIndex = startIndex.coerceIn(0, queue.lastIndex)
        lastError = null
        startCurrentTrack()
    }

    fun playQueueIndex(index: Int) {
        if (index !in queue.indices) return
        queueIndex = index
        lastError = null
        startCurrentTrack()
    }

    fun togglePlay() {
        if (queue.isEmpty()) return
        if (isPreparing) return
        if (isCurrentlyPlaying()) {
            pausePlayback()
        } else {
            if (lastError != null || (!usingEmbedPlayer && exoPlayer == null)) {
                lastError = null
                startCurrentTrack()
            } else {
                resumePlayback()
            }
        }
    }

    fun seekTo(positionMs: Long) {
        if (isPreparing) return
        val dur = safeDuration()
        val clamped = positionMs.coerceIn(0L, if (dur > 0L) dur else positionMs)
        if (usingEmbedPlayer) {
            YouTubeEmbedBridge.seekTo(clamped)
            emitSnapshot(positionMs = clamped, durationMs = dur)
            updateMediaSessionState()
            return
        }
        val player = exoPlayer ?: return
        player.seekTo(clamped)
        emitSnapshot(positionMs = clamped, durationMs = dur)
        updateMediaSessionState()
    }

    fun skipNext(fromCompletion: Boolean = false) {
        if (queue.isEmpty()) return
        if (fromCompletion && repeatMode == RepeatMode.ONE) {
            seekTo(0L)
            resumePlayback()
            return
        }
        val nextIndex = when {
            shuffle && queue.size > 1 -> {
                val candidates = queue.indices.filter { it != queueIndex }
                candidates[Random.nextInt(candidates.size)]
            }
            queueIndex < queue.lastIndex -> queueIndex + 1
            repeatMode == RepeatMode.ALL -> 0
            fromCompletion -> {
                pausePlayback()
                seekTo(0L)
                return
            }
            else -> 0
        }
        queueIndex = nextIndex
        lastError = null
        startCurrentTrack()
    }

    fun skipPrev() {
        if (queue.isEmpty()) return
        val pos = safeCurrentPosition()
        if (pos > 3500L) {
            seekTo(0L)
            return
        }
        queueIndex = if (queueIndex > 0) queueIndex - 1 else queue.lastIndex
        lastError = null
        startCurrentTrack()
    }

    fun toggleShuffle() {
        shuffle = !shuffle
        store.saveShuffle(shuffle)
        emitSnapshot()
    }

    fun cycleRepeatMode() {
        repeatMode = when (repeatMode) {
            RepeatMode.OFF -> RepeatMode.ALL
            RepeatMode.ALL -> RepeatMode.ONE
            RepeatMode.ONE -> RepeatMode.OFF
        }
        store.saveRepeatMode(repeatMode)
        emitSnapshot()
    }

    fun playNext(track: Track) {
        if (queue.isEmpty()) {
            setQueueAndPlay(listOf(track), 0)
            return
        }
        val insertAt = (queueIndex + 1).coerceAtMost(queue.size)
        queue.add(insertAt, track)
        emitSnapshot()
    }

    fun addToQueue(track: Track) {
        if (queue.isEmpty()) {
            setQueueAndPlay(listOf(track), 0)
            return
        }
        queue.add(track)
        emitSnapshot()
    }

    fun moveQueueItem(from: Int, to: Int) {
        if (from == to || from !in queue.indices || to !in queue.indices) return
        val moved = queue.removeAt(from)
        queue.add(to, moved)
        queueIndex = when {
            from == queueIndex -> to
            from < queueIndex && to >= queueIndex -> queueIndex - 1
            from > queueIndex && to <= queueIndex -> queueIndex + 1
            else -> queueIndex
        }
        emitSnapshot()
    }

    fun removeFromQueue(index: Int) {
        if (index !in queue.indices) return
        if (queue.size == 1) {
            stopAndClose()
            return
        }
        val removingCurrent = index == queueIndex
        queue.removeAt(index)
        when {
            index < queueIndex -> queueIndex -= 1
            removingCurrent -> {
                queueIndex = queueIndex.coerceAtMost(queue.lastIndex)
                startCurrentTrack()
                return
            }
        }
        emitSnapshot()
    }

    fun clearUpcoming() {
        if (queueIndex < 0 || queueIndex >= queue.lastIndex) return
        while (queue.size > queueIndex + 1) {
            queue.removeAt(queue.lastIndex)
        }
        emitSnapshot()
    }

    fun removeTrackById(trackId: String) {
        val idx = queue.indexOfFirst { it.id == trackId }
        if (idx >= 0) {
            removeFromQueue(idx)
        }
    }

    fun stopAndClose() {
        stopProgressPolling()
        releasePlayer()
        abandonAudioFocus()
        unregisterNoisyReceiver()
        releaseWakeLock()
        queue.clear()
        queueIndex = -1
        isPreparing = false
        lastError = null
        mediaSession.isActive = false
        emitSnapshot(positionMs = 0L, durationMs = 0L)
        if (isForeground) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
            isForeground = false
        }
        notificationManager.cancel(NOTIFICATION_ID)
        stopSelf()
    }

    fun clearError() {
        lastError = null
        emitSnapshot()
    }

    // Internals

    private fun startCurrentTrack() {
        val track = queue.getOrNull(queueIndex) ?: return
        val generation = ++playGeneration
        activeRetryStage = 0
        triedYouTubeVideoIds.clear()
        activeStreamVideoId = track.sourceId ?: track.uriString
        if (track.source == TrackSource.YOUTUBE_MUSIC) {
            activeStreamVideoId?.takeIf { it.isNotBlank() }?.let { triedYouTubeVideoIds.add(it) }
        }
        stopProgressPolling()
        releasePlayer()
        store.saveLastTrackId(track.id)

        if (!requestAudioFocus()) {
            emitSnapshot(positionMs = 0L, durationMs = track.durationMs)
            return
        }

        isPreparing = true
        resolvedSourceBadge = if (track.isRemote) "Resolving..." else "On Device"
        emitSnapshot(positionMs = 0L, durationMs = track.durationMs)

        if (track.isRemote) {
            Thread({
                val resolved: Result<ResolvedStream> = runCatching {
                    val addons = store.loadAddons()
                    val ytAccount = store.loadYouTubeAccount()
                    val preferAddons = store.loadPreferAddonsForPlayback()
                    val stream = SourcePriorityResolver.resolve(
                        track = track,
                        addons = addons,
                        ytAccount = ytAccount,
                        allowSecondaryFallback = preferAddons,
                    )
                    if (YouTubeMusicClient.isStreamExpired(stream)) {
                        YouTubeMusicClient.evictCachedStream(track.sourceId ?: track.uriString)
                        SourcePriorityResolver.resolve(
                            track = track,
                            addons = addons,
                            ytAccount = ytAccount,
                            allowSecondaryFallback = preferAddons,
                            forceFreshYouTube = true,
                        )
                    } else {
                        stream
                    }
                }
                handler.post {
                    if (generation != playGeneration) return@post
                    resolved.fold(
                        onSuccess = { stream ->
                            resolvedSourceBadge = stream.resolvedLabel ?: track.sourceLabel
                            prepareStream(track, stream, generation)
                        },
                        onFailure = { err ->
                            isPreparing = false
                            resolvedSourceBadge = null
                            lastError = SharedNetwork.redactForLog(err.message)
                                .ifBlank { "Unable to stream \"${track.title}\"" }
                            emitSnapshot(positionMs = 0L, durationMs = track.durationMs)
                            showNotification()
                        },
                    )
                }
            }, "BitChordStreamResolver").start()
        } else {
            prepareStream(track, ResolvedStream(url = track.uriString, resolvedLabel = "On Device"), generation)
        }
    }

    private fun prepareStream(
        track: Track,
        stream: ResolvedStream,
        generation: Long,
    ) {
        if (generation != playGeneration) return
        if (stream.isYouTubeEmbed || stream.url.startsWith("youtube-embed://")) {
            val videoId = stream.url.removePrefix("youtube-embed://")
                .ifBlank { track.sourceId ?: track.uriString }
            prepareEmbedPlayback(track, videoId, generation)
            return
        }
        if (track.isRemote && !stream.isSabr && YouTubeMusicClient.isStreamExpired(stream)) {
            handlePlaybackFailure(track, generation, isHttp403 = false, reason = "stream_expired")
            return
        }

        try {
            val player = ExoPlayer.Builder(this)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(C.USAGE_MEDIA)
                        .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
                        .build(),
                    /* handleAudioFocus = */ false,
                )
                .build()

            val mediaSource = buildMediaSource(track, stream)
            player.addListener(
                object : Player.Listener {
                    override fun onPlaybackStateChanged(playbackState: Int) {
                        if (player !== exoPlayer || generation != playGeneration) return
                        when (playbackState) {
                            Player.STATE_READY -> {
                                if (isPreparing) {
                                    isPreparing = false
                                    lastError = null
                                    registerNoisyReceiver()
                                    acquireWakeLock()
                                    mediaSession.isActive = true
                                    updateMediaSessionMetadata(track, safeDuration())
                                    updateMediaSessionState()
                                    emitSnapshot(positionMs = player.currentPosition, durationMs = safeDuration())
                                    startProgressPolling()
                                    showNotification()
                                }
                            }
                            Player.STATE_ENDED -> {
                                skipNext(fromCompletion = true)
                            }
                            else -> {}
                        }
                    }

                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        if (player !== exoPlayer || generation != playGeneration) return
                        updateMediaSessionState()
                        emitSnapshot()
                        if (isPlaying) startProgressPolling() else stopProgressPolling()
                    }

                    override fun onPlayerError(error: PlaybackException) {
                        if (player !== exoPlayer || generation != playGeneration) return
                        val httpCode = (error.cause as? HttpDataSource.InvalidResponseCodeException)?.responseCode
                        val is403 = httpCode == 403
                        val reason = SharedNetwork.redactForLog(
                            if (httpCode != null) "HTTP $httpCode" else error.errorCodeName,
                        )
                        SharedNetwork.logSafe(
                            InnerTubeLogLevel.WARN,
                            TAG,
                            "ExoPlayer error track=${track.id} stage=$activeRetryStage reason=$reason",
                        )
                        handlePlaybackFailure(track, generation, isHttp403 = is403, reason = reason)
                    }
                },
            )

            exoPlayer = player
            usingEmbedPlayer = false
            player.setMediaSource(mediaSource)
            player.prepare()
            player.playWhenReady = true
        } catch (err: Exception) {
            SharedNetwork.logSafe(
                InnerTubeLogLevel.WARN,
                TAG,
                "prepareStream failed: ${SharedNetwork.redactForLog(err.message)}",
            )
            handlePlaybackFailure(track, generation, isHttp403 = false, reason = err.javaClass.simpleName)
        }
    }

    private fun buildMediaSource(track: Track, stream: ResolvedStream): androidx.media3.exoplayer.source.MediaSource {
        // 1. SABR/UMP seekable segmented audio via InnerTubeX SabrAudioStream
        stream.sabrBootstrap?.let { bootstrap ->
            val sabrFactory = SabrDataSource.Factory(bootstrap)
            activeSabrFactory = sabrFactory
            val mediaItem = MediaItem.Builder()
                .setUri("sabr://${track.sourceId ?: track.id}".toUri())
                .setMimeType(stream.mimeType?.substringBefore(';')?.trim())
                .build()
            return ProgressiveMediaSource.Factory(sabrFactory).createMediaSource(mediaItem)
        }

        // 2. Local device content:// or file:// URI
        if (!track.isRemote) {
            val localFactory = DefaultDataSource.Factory(this)
            return ProgressiveMediaSource.Factory(localFactory).createMediaSource(MediaItem.fromUri(stream.url.toUri()))
        }

        // 3. Remote HTTP(S) or HLS via the single shared OkHttpClient (matching headers/cookies/IPv4 DNS)
        val okClient = if (SharedNetwork.shouldForceIpv4ForCurrentNetwork() && SharedNetwork.isYouTubeUrl(stream.url)) {
            SharedNetwork.ipv4OkHttpClient
        } else {
            SharedNetwork.okHttpClient
        }
        val headers = YouTubeMusicClient.headersForStreamUrl(stream.url, stream.headers)
        val okFactory = OkHttpDataSource.Factory(okClient)
        if (headers.isNotEmpty()) {
            val ua = headers.entries.firstOrNull { it.key.equals("User-Agent", ignoreCase = true) }?.value
            if (!ua.isNullOrBlank()) okFactory.setUserAgent(ua)
            val rest = headers.filterKeys { !it.equals("User-Agent", ignoreCase = true) }
            if (rest.isNotEmpty()) okFactory.setDefaultRequestProperties(rest)
        }

        val mediaItem = MediaItem.fromUri(stream.url.toUri())
        val isHls = stream.isHls ||
            stream.mimeType?.contains("mpegurl", ignoreCase = true) == true ||
            stream.url.contains(".m3u8", ignoreCase = true)
        return if (isHls) {
            HlsMediaSource.Factory(okFactory).createMediaSource(mediaItem)
        } else {
            ProgressiveMediaSource.Factory(okFactory).createMediaSource(mediaItem)
        }
    }

    private fun handlePlaybackFailure(
        track: Track,
        generation: Long,
        isHttp403: Boolean,
        reason: String,
    ) {
        releasePlayer()
        if (!track.isRemote) {
            isPreparing = false
            lastError = "Unable to play \"${track.title}\""
            releaseWakeLock()
            emitSnapshot(positionMs = 0L, durationMs = track.durationMs)
            showNotification()
            return
        }

        if (track.source == TrackSource.YOUTUBE_MUSIC && isHttp403) {
            SharedNetwork.markCurrentNetworkIpv4Only("exoplayer_http_403")
        }

        val isEmbedEngineFailure = reason.contains("timed out", ignoreCase = true) ||
            reason.contains("autoplay", ignoreCase = true) ||
            reason.contains("API failed", ignoreCase = true) ||
            reason.contains("renderer stopped", ignoreCase = true) ||
            reason.contains("WebView unavailable", ignoreCase = true)

        val isTrackBlockedError = reason.contains("150") ||
            reason.contains("101") ||
            reason.contains("152") ||
            reason.contains("153") ||
            reason.contains("error 2", ignoreCase = true) ||
            reason.contains("error 5", ignoreCase = true) ||
            isHttp403

        if (track.source == TrackSource.YOUTUBE_MUSIC && isEmbedEngineFailure && activeRetryStage == 0) {
            // Embed engine timed out or autoplay was blocked — try ONE fast native InnerTubeX retry
            // (never looping back into another hidden WebView embed), then immediately fall back to JioSaavn.
            activeRetryStage = 1
            resolvedSourceBadge = "Switching to JioSaavn…"
            emitSnapshot(positionMs = 0L, durationMs = track.durationMs)
            Thread({
                val vid = activeStreamVideoId ?: track.sourceId ?: track.uriString
                YouTubeMusicClient.evictCachedStream(vid)
                val nativeRetry = runCatching {
                    YouTubeMusicClient.resolveStream(
                        videoId = vid,
                        account = store.loadYouTubeAccount(),
                        forceFresh = true,
                        allowEmbed = false,
                    )
                }
                handler.post {
                    if (generation != playGeneration) return@post
                    nativeRetry.fold(
                        onSuccess = { stream ->
                            lastError = null
                            resolvedSourceBadge = stream.resolvedLabel ?: "YouTube Music"
                            prepareStream(track, stream, generation)
                        },
                        onFailure = {
                            attemptSecondaryFallback(track, generation, reason)
                        },
                    )
                }
            }, "BitChordYtNativeRetry").start()
        } else if (track.source == TrackSource.YOUTUBE_MUSIC && isTrackBlockedError && activeRetryStage == 0) {
            // Try at most 1 alternate matching YouTube audio/Topic/lyrics upload before JioSaavn fallback.
            activeRetryStage = 1
            resolvedSourceBadge = "Trying alternate YouTube…"
            emitSnapshot(positionMs = 0L, durationMs = track.durationMs)
            val excludedSnapshot = triedYouTubeVideoIds.toSet()
            Thread({
                val found = YouTubeMusicClient.findAlternateVideoIds(
                    title = track.title,
                    artist = track.artist,
                    excludeIds = excludedSnapshot,
                    account = store.loadYouTubeAccount(),
                    maxResults = 1,
                )
                val altId = found.firstOrNull()
                if (altId != null) {
                    handler.post {
                        if (generation != playGeneration) return@post
                        triedYouTubeVideoIds.add(altId)
                        activeStreamVideoId = altId
                    }
                    YouTubeMusicClient.evictCachedStream(altId)
                    val altRes = runCatching {
                        YouTubeMusicClient.resolveStream(
                            videoId = altId,
                            account = store.loadYouTubeAccount(),
                            forceFresh = true,
                            allowEmbed = true,
                        )
                    }
                    handler.post {
                        if (generation != playGeneration) return@post
                        altRes.fold(
                            onSuccess = { stream ->
                                lastError = null
                                resolvedSourceBadge = if (stream.isYouTubeEmbed) {
                                    "YouTube Music (Audio)"
                                } else {
                                    stream.resolvedLabel ?: "YouTube Music"
                                }
                                prepareStream(track, stream, generation)
                            },
                            onFailure = {
                                attemptSecondaryFallback(track, generation, reason)
                            },
                        )
                    }
                } else {
                    handler.post {
                        if (generation != playGeneration) return@post
                        attemptSecondaryFallback(track, generation, reason)
                    }
                }
            }, "BitChordYtAltResolver").start()
        } else if (activeRetryStage == 0 && track.source == TrackSource.YOUTUBE_MUSIC) {
            // Retry YouTube Music fresh (with IPv4 DNS if 403 occurred) BEFORE leaving YouTube!
            activeRetryStage = 1
            resolvedSourceBadge = "Retrying YouTube…"
            emitSnapshot(positionMs = 0L, durationMs = track.durationMs)
            Thread({
                YouTubeMusicClient.evictCachedStream(track.sourceId ?: track.uriString)
                val retry = runCatching {
                    SourcePriorityResolver.resolve(
                        track = track,
                        addons = store.loadAddons(),
                        ytAccount = store.loadYouTubeAccount(),
                        allowSecondaryFallback = false,
                        forceFreshYouTube = true,
                    )
                }
                handler.post {
                    if (generation != playGeneration) return@post
                    retry.fold(
                        onSuccess = { stream ->
                            lastError = null
                            resolvedSourceBadge = stream.resolvedLabel ?: track.sourceLabel
                            prepareStream(track, stream, generation)
                        },
                        onFailure = {
                            attemptSecondaryFallback(track, generation, reason)
                        },
                    )
                }
            }, "BitChordYtRetry").start()
        } else if (activeRetryStage < 2) {
            attemptSecondaryFallback(track, generation, reason)
        } else {
            isPreparing = false
            lastError = "Unable to play \"${track.title}\" ($reason)"
            releaseWakeLock()
            emitSnapshot(positionMs = 0L, durationMs = track.durationMs)
            showNotification()
        }
    }

    private fun attemptSecondaryFallback(track: Track, generation: Long, priorReason: String) {
        activeRetryStage = 2
        lastError = null
        resolvedSourceBadge = "Fallback: JioSaavn…"
        emitSnapshot(positionMs = 0L, durationMs = track.durationMs)
        Thread({
            if (track.source == TrackSource.YOUTUBE_MUSIC) {
                YouTubeMusicClient.evictCachedStream(track.sourceId ?: track.uriString)
            }
            val resolved = runCatching {
                SourcePriorityResolver.resolve(
                    track = track,
                    addons = store.loadAddons(),
                    ytAccount = store.loadYouTubeAccount(),
                    allowSecondaryFallback = store.loadPreferAddonsForPlayback(),
                    skipDirect = true,
                )
            }
            handler.post {
                if (generation != playGeneration) return@post
                resolved.fold(
                    onSuccess = { stream ->
                        lastError = null
                        resolvedSourceBadge = stream.resolvedLabel ?: track.sourceLabel
                        prepareStream(track, stream, generation)
                    },
                    onFailure = { err ->
                        isPreparing = false
                        resolvedSourceBadge = null
                        val fallbackMsg = SharedNetwork.redactForLog(err.message)
                        val displayReason = if (
                            fallbackMsg.isBlank() ||
                            fallbackMsg.equals("YouTube Music playback error", ignoreCase = true)
                        ) {
                            priorReason
                        } else {
                            fallbackMsg
                        }
                        lastError = if (displayReason.isNotBlank()) {
                            displayReason
                        } else {
                            "Unable to play \"${track.title}\""
                        }
                        releaseWakeLock()
                        emitSnapshot(positionMs = 0L, durationMs = track.durationMs)
                        showNotification()
                    },
                )
            }
        }, "BitChordFallbackResolver").start()
    }

    private fun prepareEmbedPlayback(track: Track, videoId: String, generation: Long) {
        releasePlayer()
        if (!requestAudioFocus()) return
        usingEmbedPlayer = true
        activeStreamVideoId = videoId
        triedYouTubeVideoIds.add(videoId)
        resolvedSourceBadge = "YouTube Music"
        isPreparing = true
        emitSnapshot(positionMs = 0L, durationMs = track.durationMs)
        YouTubeEmbedBridge.loadAndPlay(
            videoId = videoId,
            callback = object : YouTubeEmbedBridge.Listener {
                override fun onReady() {
                    if (generation != playGeneration || !usingEmbedPlayer) return
                    registerNoisyReceiver()
                    acquireWakeLock()
                    mediaSession.isActive = true
                    updateMediaSessionMetadata(track, safeDuration())
                    updateMediaSessionState()
                    emitSnapshot(positionMs = 0L, durationMs = safeDuration())
                    showNotification()
                }

                override fun onPlayingChanged(playing: Boolean) {
                    if (generation != playGeneration || !usingEmbedPlayer) return
                    if (playing && isPreparing) {
                        isPreparing = false
                        lastError = null
                    }
                    updateMediaSessionMetadata(track, safeDuration())
                    updateMediaSessionState()
                    emitSnapshot(positionMs = safeCurrentPosition(), durationMs = safeDuration())
                    if (playing) startProgressPolling() else stopProgressPolling()
                    showNotification()
                }

                override fun onProgress(positionMs: Long, durationMs: Long) {
                    if (generation != playGeneration || !usingEmbedPlayer) return
                    emitSnapshot(positionMs = positionMs, durationMs = safeDuration())
                }

                override fun onEnded() {
                    if (generation != playGeneration || !usingEmbedPlayer) return
                    skipNext(fromCompletion = true)
                }

                override fun onError(code: Int, message: String) {
                    if (generation != playGeneration || !usingEmbedPlayer) return
                    handlePlaybackFailure(track, generation, isHttp403 = false, reason = message)
                }
            },
        )
    }

    private fun resumePlayback() {
        if (!requestAudioFocus()) return
        if (usingEmbedPlayer) {
            YouTubeEmbedBridge.play()
            registerNoisyReceiver()
            acquireWakeLock()
            mediaSession.isActive = true
            updateMediaSessionState()
            emitSnapshot()
            startProgressPolling()
            showNotification()
            return
        }
        val player = exoPlayer ?: return
        player.playWhenReady = true
        player.play()
        registerNoisyReceiver()
        acquireWakeLock()
        mediaSession.isActive = true
        updateMediaSessionState()
        emitSnapshot()
        startProgressPolling()
        showNotification()
    }

    private fun pausePlayback(keepResumeFlag: Boolean = false) {
        if (!keepResumeFlag) resumeOnFocusGain = false
        stopProgressPolling()
        if (usingEmbedPlayer) {
            YouTubeEmbedBridge.pause()
        } else {
            exoPlayer?.pause()
        }
        unregisterNoisyReceiver()
        releaseWakeLock()
        updateMediaSessionState()
        emitSnapshot()
        showNotification()
    }

    private fun releasePlayer() {
        if (usingEmbedPlayer) {
            usingEmbedPlayer = false
            YouTubeEmbedBridge.stop()
        }
        activeSabrFactory?.release()
        activeSabrFactory = null
        val player = exoPlayer
        exoPlayer = null
        if (player != null) {
            try {
                player.stop()
                player.release()
            } catch (_: Exception) {
            }
        }
    }

    private fun isCurrentlyPlaying(): Boolean =
        if (usingEmbedPlayer) YouTubeEmbedBridge.isPlaying() else exoPlayer?.isPlaying == true

    private fun safeCurrentPosition(): Long =
        if (usingEmbedPlayer) YouTubeEmbedBridge.currentPositionMs().coerceAtLeast(0L)
        else exoPlayer?.currentPosition?.coerceAtLeast(0L) ?: 0L

    private fun safeDuration(): Long {
        if (usingEmbedPlayer) {
            val d = YouTubeEmbedBridge.durationMs()
            return if (d > 0L) d else (queue.getOrNull(queueIndex)?.durationMs ?: 0L)
        }
        val d = exoPlayer?.duration ?: C.TIME_UNSET
        return if (d != C.TIME_UNSET && d > 0L) d else (queue.getOrNull(queueIndex)?.durationMs ?: 0L)
    }

    private fun startProgressPolling() {
        handler.removeCallbacks(progressRunnable)
        handler.post(progressRunnable)
    }

    private fun stopProgressPolling() {
        handler.removeCallbacks(progressRunnable)
    }

    private fun emitSnapshot(
        positionMs: Long = safeCurrentPosition(),
        durationMs: Long = safeDuration(),
    ) {
        _snapshot.value = PlaybackSnapshot(
            queue = queue.toList(),
            queueIndex = queueIndex,
            isPlaying = isCurrentlyPlaying(),
            isPreparing = isPreparing,
            positionMs = positionMs.coerceAtLeast(0L),
            durationMs = durationMs.coerceAtLeast(0L),
            shuffle = shuffle,
            repeatMode = repeatMode,
            resolvedSourceBadge = resolvedSourceBadge,
            errorMessage = lastError,
        )
    }

    private fun requestAudioFocus(): Boolean {
        if (hasAudioFocus) return true
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(
                    PlatformAudioAttributes.Builder()
                        .setUsage(PlatformAudioAttributes.USAGE_MEDIA)
                        .setContentType(PlatformAudioAttributes.CONTENT_TYPE_MUSIC)
                        .build(),
                )
                .setOnAudioFocusChangeListener(focusListener)
                .build()
            focusRequest = req
            audioManager.requestAudioFocus(req)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                focusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN,
            )
        }
        hasAudioFocus = result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
        return hasAudioFocus
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
            focusRequest = null
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(focusListener)
        }
        hasAudioFocus = false
    }

    private fun registerNoisyReceiver() {
        if (!noisyReceiverRegistered) {
            try {
                registerReceiver(noisyReceiver, IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY))
                noisyReceiverRegistered = true
            } catch (_: Exception) {
            }
        }
    }

    private fun unregisterNoisyReceiver() {
        if (noisyReceiverRegistered) {
            try {
                unregisterReceiver(noisyReceiver)
            } catch (_: Exception) {
            }
            noisyReceiverRegistered = false
        }
    }

    private fun initWakeLock() {
        val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "BitChord:Playback")
    }

    private fun acquireWakeLock() {
        try {
            wakeLock?.let { wl ->
                if (!wl.isHeld) {
                    wl.acquire(4 * 60 * 60 * 1000L)
                }
            }
        } catch (_: Exception) {
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
        }
    }

    private fun initMediaSession() {
        mediaSession = MediaSessionCompat(this, "BitChordSession").apply {
            setCallback(
                object : MediaSessionCompat.Callback() {
                    override fun onPlay() = togglePlay()
                    override fun onPause() = pausePlayback()
                    override fun onSkipToNext() = skipNext()
                    override fun onSkipToPrevious() = skipPrev()
                    override fun onStop() = stopAndClose()
                    override fun onSeekTo(pos: Long) = seekTo(pos)
                },
            )
        }
    }

    private fun updateMediaSessionMetadata(track: Track, durationMs: Long) {
        val builder = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, track.title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, track.artist)
            .putString(MediaMetadataCompat.METADATA_KEY_ALBUM, track.album)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, durationMs)
        ArtworkLoader.getCached(track.artworkUrl ?: track.uriString)?.let { bmp ->
            builder.putBitmap(MediaMetadataCompat.METADATA_KEY_ALBUM_ART, bmp)
        }
        mediaSession.setMetadata(builder.build())
    }

    private fun updateMediaSessionState() {
        val playing = isCurrentlyPlaying()
        val state = if (playing) PlaybackStateCompat.STATE_PLAYING else PlaybackStateCompat.STATE_PAUSED
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_STOP
        mediaSession.setPlaybackState(
            PlaybackStateCompat.Builder()
                .setActions(actions)
                .setState(state, safeCurrentPosition(), if (playing) 1f else 0f)
                .build(),
        )
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun pendingServiceAction(action: String, requestCode: Int): PendingIntent {
        val intent = Intent(this, MusicService::class.java).apply { this.action = action }
        val flags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        return PendingIntent.getService(this, requestCode, intent, flags)
    }

    private fun buildNotification(): Notification {
        val track = queue.getOrNull(queueIndex)
        val playing = isCurrentlyPlaying()

        val contentIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }
        val openAppPi = PendingIntent.getActivity(this, 0, contentIntent, piFlags)

        val playPauseIcon = if (playing) R.drawable.ic_pause else R.drawable.ic_play
        val playPauseLabel = if (playing) getString(R.string.action_pause) else getString(R.string.action_play)

        val builder = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_music)
            .setContentTitle(track?.title ?: getString(R.string.app_name))
            .setContentText(track?.artist ?: "")
            .setContentIntent(openAppPi)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOngoing(playing)
            .setShowWhen(false)
            .setSilent(true)
            .addAction(R.drawable.ic_prev, getString(R.string.action_prev), pendingServiceAction(ACTION_PREV, 1))
            .addAction(playPauseIcon, playPauseLabel, pendingServiceAction(ACTION_TOGGLE_PLAY, 2))
            .addAction(R.drawable.ic_next, getString(R.string.action_next), pendingServiceAction(ACTION_NEXT, 3))
            .addAction(R.drawable.ic_close, getString(R.string.action_close), pendingServiceAction(ACTION_STOP, 4))
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2),
            )

        track?.let {
            ArtworkLoader.getCached(it.artworkUrl ?: it.uriString)?.let { bmp -> builder.setLargeIcon(bmp) }
        }
        return builder.build()
    }

    private fun showNotification() {
        val notification = buildNotification()
        try {
            if (!isForeground) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
                isForeground = true
            } else {
                notificationManager.notify(NOTIFICATION_ID, notification)
            }
        } catch (_: Exception) {
        }
    }
}
