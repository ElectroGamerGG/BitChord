package com.bitchord.lite.service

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
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.support.v4.media.MediaMetadataCompat
import android.support.v4.media.session.MediaSessionCompat
import android.support.v4.media.session.PlaybackStateCompat
import android.widget.Toast
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import androidx.media.app.NotificationCompat.MediaStyle
import androidx.media.session.MediaButtonReceiver
import com.bitchord.lite.R
import com.bitchord.lite.data.AppPrefs
import com.bitchord.lite.model.RepeatMode
import com.bitchord.lite.model.Track
import com.bitchord.lite.ui.PlayerActivity
import kotlin.random.Random

class MusicService : Service(),
    MediaPlayer.OnPreparedListener,
    MediaPlayer.OnCompletionListener,
    MediaPlayer.OnErrorListener {

    interface PlaybackListener {
        fun onPlaybackStateChanged()
    }

    inner class LocalBinder : Binder() {
        fun getService(): MusicService = this@MusicService
    }

    private val binder = LocalBinder()
    private val listeners = ArrayList<PlaybackListener>(2)

    private var mediaPlayer: MediaPlayer? = null
    private lateinit var audioManager: AudioManager
    private lateinit var mediaSession: MediaSessionCompat
    private lateinit var notificationManager: NotificationManager
    private var focusRequest: AudioFocusRequest? = null

    private val queue = ArrayList<Track>()
    private val shuffleHistory = ArrayList<Int>()
    private var currentIndex: Int = -1
    private var isPrepared: Boolean = false
    private var isPreparing: Boolean = false
    private var isPlayingState: Boolean = false
    private var resumeOnFocusGain: Boolean = false
    private var noisyRegistered: Boolean = false
    private var consecutiveErrors: Int = 0
    private var pendingSeekMs: Int = 0

    var shuffleEnabled: Boolean = false
        private set
    var repeatMode: RepeatMode = RepeatMode.OFF
        private set

    private val audioAttributes: AudioAttributes = AudioAttributes.Builder()
        .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
        .setUsage(AudioAttributes.USAGE_MEDIA)
        .build()

    private val audioFocusListener = AudioManager.OnAudioFocusChangeListener { change ->
        when (change) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                resumeOnFocusGain = false
                pauseInternal(abandonFocus = true)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT -> {
                resumeOnFocusGain = isPlayingState || isPreparing
                pauseInternal(abandonFocus = false)
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                try {
                    mediaPlayer?.setVolume(DUCK_VOLUME, DUCK_VOLUME)
                } catch (_: IllegalStateException) {
                    // Ignored
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                try {
                    mediaPlayer?.setVolume(1.0f, 1.0f)
                } catch (_: IllegalStateException) {
                    // Ignored
                }
                if (resumeOnFocusGain) {
                    resumeOnFocusGain = false
                    resumeInternal()
                }
            }
        }
    }

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                resumeOnFocusGain = false
                pauseInternal(abandonFocus = false)
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        notificationManager = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

        shuffleEnabled = AppPrefs.isShuffleEnabled(this)
        repeatMode = AppPrefs.getRepeatMode(this)

        createNotificationChannel()
        initMediaSession()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent != null) {
            MediaButtonReceiver.handleIntent(mediaSession, intent)
            when (intent.action) {
                ACTION_PREV -> playPrevious()
                ACTION_PLAY_PAUSE -> togglePlayPause()
                ACTION_NEXT -> playNext(fromCompletion = false)
                ACTION_CLOSE -> stopAndClose()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        unregisterNoisyReceiver()
        abandonAudioFocus()
        releasePlayer()
        mediaSession.isActive = false
        mediaSession.release()
        listeners.clear()
        super.onDestroy()
    }

    fun addListener(listener: PlaybackListener) {
        if (!listeners.contains(listener)) {
            listeners.add(listener)
        }
    }

    fun removeListener(listener: PlaybackListener) {
        listeners.remove(listener)
    }

    fun getCurrentTrack(): Track? {
        return if (currentIndex in queue.indices) queue[currentIndex] else null
    }

    fun getQueue(): List<Track> = ArrayList(queue)

    fun getCurrentIndex(): Int = currentIndex

    fun isPlaying(): Boolean = isPlayingState

    fun isPreparing(): Boolean = isPreparing

    fun getCurrentPositionMs(): Int {
        val player = mediaPlayer ?: return pendingSeekMs
        return if (isPrepared) {
            try {
                player.currentPosition
            } catch (_: IllegalStateException) {
                0
            }
        } else {
            pendingSeekMs
        }
    }

    fun getDurationMs(): Int {
        val player = mediaPlayer
        if (player != null && isPrepared) {
            try {
                val dur = player.duration
                if (dur > 0) return dur
            } catch (_: IllegalStateException) {
                // Fall back to metadata duration
            }
        }
        return getCurrentTrack()?.durationMs?.toInt() ?: 0
    }

    fun playQueue(tracks: List<Track>, startIndex: Int) {
        if (tracks.isEmpty()) return
        queue.clear()
        queue.addAll(tracks)
        shuffleHistory.clear()
        consecutiveErrors = 0
        currentIndex = startIndex.coerceIn(0, queue.lastIndex)

        // Ensure service stays alive after Activity unbinds on API 26+.
        ContextCompat.startForegroundService(this, Intent(this, MusicService::class.java))
        startCurrentTrack(startedForeground = true)
    }

    fun playNextInQueue(track: Track) {
        if (queue.isEmpty()) {
            playQueue(listOf(track), 0)
            return
        }
        val insertIndex = (currentIndex + 1).coerceIn(0, queue.size)
        queue.add(insertIndex, track)
        notifyListeners()
    }

    fun addToQueue(track: Track) {
        if (queue.isEmpty()) {
            playQueue(listOf(track), 0)
            return
        }
        queue.add(track)
        notifyListeners()
    }

    fun jumpToQueueIndex(index: Int) {
        if (index !in queue.indices) return
        if (currentIndex in queue.indices && currentIndex != index) {
            pushShuffleHistory(currentIndex)
        }
        consecutiveErrors = 0
        currentIndex = index
        startCurrentTrack()
    }

    fun removeFromQueue(index: Int) {
        if (index !in queue.indices) return
        if (queue.size == 1) {
            stopAndClose()
            return
        }
        queue.removeAt(index)
        when {
            index < currentIndex -> currentIndex--
            index == currentIndex -> {
                currentIndex = index.coerceAtMost(queue.lastIndex)
                startCurrentTrack()
                return
            }
        }
        notifyListeners()
    }

    fun clearQueueExceptCurrent() {
        val current = getCurrentTrack() ?: return
        queue.clear()
        queue.add(current)
        shuffleHistory.clear()
        currentIndex = 0
        notifyListeners()
    }

    fun togglePlayPause() {
        if (queue.isEmpty()) return
        if (isPlayingState || isPreparing) {
            resumeOnFocusGain = false
            pauseInternal(abandonFocus = false)
        } else {
            resumeInternal()
        }
    }

    fun seekTo(positionMs: Int) {
        val clamped = positionMs.coerceIn(0, getDurationMs().coerceAtLeast(0))
        val player = mediaPlayer
        if (player != null && isPrepared) {
            try {
                player.seekTo(clamped)
            } catch (_: IllegalStateException) {
                // Ignored
            }
        } else {
            pendingSeekMs = clamped
        }
        updateMediaSessionState()
        notifyListeners()
    }

    fun toggleShuffle(): Boolean {
        shuffleEnabled = !shuffleEnabled
        AppPrefs.setShuffleEnabled(this, shuffleEnabled)
        shuffleHistory.clear()
        notifyListeners()
        return shuffleEnabled
    }

    fun cycleRepeatMode(): RepeatMode {
        repeatMode = repeatMode.next()
        AppPrefs.setRepeatMode(this, repeatMode)
        notifyListeners()
        return repeatMode
    }

    fun playNext(fromCompletion: Boolean) {
        if (queue.isEmpty()) return

        if (fromCompletion && repeatMode == RepeatMode.ONE) {
            seekTo(0)
            resumeInternal()
            return
        }

        val nextIndex = computeNextIndex(fromCompletion)
        if (nextIndex == null) {
            // Reached end of queue with RepeatMode.OFF.
            isPlayingState = false
            isPreparing = false
            unregisterNoisyReceiver()
            seekTo(0)
            try {
                mediaPlayer?.pause()
            } catch (_: IllegalStateException) {
                // Ignored
            }
            updateMediaSessionState()
            updateNotification(isForeground = false)
            notifyListeners()
            return
        }

        if (currentIndex in queue.indices) {
            pushShuffleHistory(currentIndex)
        }
        currentIndex = nextIndex
        if (!fromCompletion) {
            consecutiveErrors = 0
        }
        startCurrentTrack()
    }

    fun playPrevious() {
        if (queue.isEmpty()) return
        // Restart current track if more than 3 seconds in.
        if (getCurrentPositionMs() > 3000) {
            seekTo(0)
            return
        }
        val prevIndex = if (shuffleEnabled && shuffleHistory.isNotEmpty()) {
            shuffleHistory.removeAt(shuffleHistory.lastIndex).coerceIn(0, queue.lastIndex)
        } else if (currentIndex > 0) {
            currentIndex - 1
        } else if (repeatMode == RepeatMode.ALL) {
            queue.lastIndex
        } else {
            0
        }
        consecutiveErrors = 0
        currentIndex = prevIndex
        startCurrentTrack()
    }

    fun stopAndClose() {
        resumeOnFocusGain = false
        isPlayingState = false
        isPreparing = false
        isPrepared = false
        pendingSeekMs = 0
        unregisterNoisyReceiver()
        abandonAudioFocus()
        releasePlayer()
        queue.clear()
        shuffleHistory.clear()
        currentIndex = -1
        mediaSession.isActive = false
        updateMediaSessionState()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        notificationManager.cancel(NOTIFICATION_ID)
        notifyListeners()
        stopSelf()
    }

    private fun startCurrentTrack(startedForeground: Boolean = false) {
        val track = getCurrentTrack() ?: return
        if (!requestAudioFocus()) {
            if (startedForeground) {
                updateNotification(isForeground = true)
                ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
            }
            Toast.makeText(this, R.string.toast_track_error, Toast.LENGTH_SHORT).show()
            return
        }

        val player = ensurePlayer()
        isPrepared = false
        isPreparing = true
        isPlayingState = false
        pendingSeekMs = 0

        try {
            player.reset()
            player.setAudioAttributes(audioAttributes)
            player.setDataSource(this, Uri.parse(track.contentUri))
            player.setOnPreparedListener(this)
            player.setOnCompletionListener(this)
            player.setOnErrorListener(this)
            player.prepareAsync()
        } catch (_: Exception) {
            handlePlaybackError()
            return
        }

        registerNoisyReceiver()
        mediaSession.isActive = true
        updateMediaSessionMetadata(track)
        updateMediaSessionState()
        updateNotification(isForeground = true)
        notifyListeners()
    }

    private fun resumeInternal() {
        if (queue.isEmpty()) return
        if (!isPrepared) {
            if (!isPreparing) {
                startCurrentTrack()
            }
            return
        }
        if (!requestAudioFocus()) return
        try {
            mediaPlayer?.setVolume(1.0f, 1.0f)
            mediaPlayer?.start()
            isPlayingState = true
            registerNoisyReceiver()
            mediaSession.isActive = true
            updateMediaSessionState()
            updateNotification(isForeground = true)
            notifyListeners()
        } catch (_: IllegalStateException) {
            startCurrentTrack()
        }
    }

    private fun pauseInternal(abandonFocus: Boolean) {
        if (isPrepared) {
            try {
                if (mediaPlayer?.isPlaying == true) {
                    mediaPlayer?.pause()
                }
            } catch (_: IllegalStateException) {
                // Ignored
            }
        }
        isPlayingState = false
        isPreparing = false
        unregisterNoisyReceiver()
        if (abandonFocus) {
            abandonAudioFocus()
        }
        updateMediaSessionState()
        updateNotification(isForeground = false)
        notifyListeners()
    }

    override fun onPrepared(mp: MediaPlayer) {
        isPreparing = false
        isPrepared = true
        consecutiveErrors = 0
        if (pendingSeekMs > 0) {
            try {
                mp.seekTo(pendingSeekMs)
            } catch (_: IllegalStateException) {
                // Ignored
            }
            pendingSeekMs = 0
        }
        try {
            mp.setVolume(1.0f, 1.0f)
            mp.start()
            isPlayingState = true
            registerNoisyReceiver()
        } catch (_: IllegalStateException) {
            isPlayingState = false
        }
        getCurrentTrack()?.let { updateMediaSessionMetadata(it) }
        updateMediaSessionState()
        updateNotification(isForeground = isPlayingState)
        notifyListeners()
    }

    override fun onCompletion(mp: MediaPlayer) {
        isPlayingState = false
        playNext(fromCompletion = true)
    }

    override fun onError(mp: MediaPlayer, what: Int, extra: Int): Boolean {
        handlePlaybackError()
        return true
    }

    private fun handlePlaybackError() {
        isPrepared = false
        isPreparing = false
        isPlayingState = false
        consecutiveErrors++
        if (consecutiveErrors >= queue.size || queue.isEmpty()) {
            consecutiveErrors = 0
            Toast.makeText(this, R.string.toast_no_tracks_playable, Toast.LENGTH_SHORT).show()
            unregisterNoisyReceiver()
            abandonAudioFocus()
            updateMediaSessionState()
            updateNotification(isForeground = false)
            notifyListeners()
            return
        }
        Toast.makeText(this, R.string.toast_track_error, Toast.LENGTH_SHORT).show()
        playNext(fromCompletion = true)
    }

    private fun computeNextIndex(fromCompletion: Boolean): Int? {
        if (queue.isEmpty()) return null
        if (queue.size == 1) {
            return if (repeatMode == RepeatMode.ALL || !fromCompletion) 0 else null
        }
        if (shuffleEnabled) {
            var candidate = Random.nextInt(queue.size)
            if (candidate == currentIndex) {
                candidate = (candidate + 1) % queue.size
            }
            return candidate
        }
        return when {
            currentIndex < queue.lastIndex -> currentIndex + 1
            repeatMode == RepeatMode.ALL || !fromCompletion -> 0
            else -> null
        }
    }

    private fun pushShuffleHistory(index: Int) {
        if (shuffleHistory.size >= MAX_SHUFFLE_HISTORY) {
            shuffleHistory.removeAt(0)
        }
        shuffleHistory.add(index)
    }

    private fun ensurePlayer(): MediaPlayer {
        val existing = mediaPlayer
        if (existing != null) return existing
        val created = MediaPlayer().apply {
            setWakeMode(applicationContext, PowerManager.PARTIAL_WAKE_LOCK)
        }
        mediaPlayer = created
        return created
    }

    private fun releasePlayer() {
        val player = mediaPlayer ?: return
        mediaPlayer = null
        try {
            player.reset()
        } catch (_: IllegalStateException) {
            // Ignored
        }
        try {
            player.release()
        } catch (_: Exception) {
            // Ignored
        }
    }

    private fun requestAudioFocus(): Boolean {
        val result = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val request = focusRequest ?: AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN)
                .setAudioAttributes(audioAttributes)
                .setAcceptsDelayedFocusGain(false)
                .setWillPauseWhenDucked(false)
                .setOnAudioFocusChangeListener(audioFocusListener)
                .build()
                .also { focusRequest = it }
            audioManager.requestAudioFocus(request)
        } else {
            @Suppress("DEPRECATION")
            audioManager.requestAudioFocus(
                audioFocusListener,
                AudioManager.STREAM_MUSIC,
                AudioManager.AUDIOFOCUS_GAIN
            )
        }
        return result == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
    }

    private fun abandonAudioFocus() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            focusRequest?.let { audioManager.abandonAudioFocusRequest(it) }
        } else {
            @Suppress("DEPRECATION")
            audioManager.abandonAudioFocus(audioFocusListener)
        }
    }

    private fun registerNoisyReceiver() {
        if (noisyRegistered) return
        val filter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        try {
            ContextCompat.registerReceiver(
                this,
                noisyReceiver,
                filter,
                ContextCompat.RECEIVER_NOT_EXPORTED
            )
            noisyRegistered = true
        } catch (_: Exception) {
            // Ignored
        }
    }

    private fun unregisterNoisyReceiver() {
        if (!noisyRegistered) return
        try {
            unregisterReceiver(noisyReceiver)
        } catch (_: IllegalArgumentException) {
            // Ignored
        } finally {
            noisyRegistered = false
        }
    }

    private fun initMediaSession() {
        mediaSession = MediaSessionCompat(this, "BitChordLiteSession").apply {
            setCallback(object : MediaSessionCompat.Callback() {
                override fun onPlay() {
                    resumeInternal()
                }

                override fun onPause() {
                    resumeOnFocusGain = false
                    pauseInternal(abandonFocus = false)
                }

                override fun onSkipToNext() {
                    playNext(fromCompletion = false)
                }

                override fun onSkipToPrevious() {
                    playPrevious()
                }

                override fun onSeekTo(pos: Long) {
                    seekTo(pos.toInt())
                }

                override fun onStop() {
                    stopAndClose()
                }
            })
        }
    }

    private fun updateMediaSessionMetadata(track: Track) {
        val metadata = MediaMetadataCompat.Builder()
            .putString(MediaMetadataCompat.METADATA_KEY_TITLE, track.title)
            .putString(MediaMetadataCompat.METADATA_KEY_ARTIST, track.artist)
            .putLong(MediaMetadataCompat.METADATA_KEY_DURATION, getDurationMs().toLong())
            .build()
        mediaSession.setMetadata(metadata)
    }

    private fun updateMediaSessionState() {
        val state = when {
            isPreparing -> PlaybackStateCompat.STATE_BUFFERING
            isPlayingState -> PlaybackStateCompat.STATE_PLAYING
            getCurrentTrack() != null -> PlaybackStateCompat.STATE_PAUSED
            else -> PlaybackStateCompat.STATE_STOPPED
        }
        val actions = PlaybackStateCompat.ACTION_PLAY or
            PlaybackStateCompat.ACTION_PAUSE or
            PlaybackStateCompat.ACTION_PLAY_PAUSE or
            PlaybackStateCompat.ACTION_SKIP_TO_NEXT or
            PlaybackStateCompat.ACTION_SKIP_TO_PREVIOUS or
            PlaybackStateCompat.ACTION_SEEK_TO or
            PlaybackStateCompat.ACTION_STOP

        val playbackState = PlaybackStateCompat.Builder()
            .setActions(actions)
            .setState(state, getCurrentPositionMs().toLong(), if (isPlayingState) 1.0f else 0f)
            .build()
        mediaSession.setPlaybackState(playbackState)
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notification_channel_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notification_channel_desc)
                setShowBadge(false)
            }
            notificationManager.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(track: Track): Notification {
        val piFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        } else {
            PendingIntent.FLAG_UPDATE_CURRENT
        }

        val contentIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, PlayerActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP
            },
            piFlags
        )

        val prevIntent = servicePendingIntent(ACTION_PREV, 1, piFlags)
        val playPauseIntent = servicePendingIntent(ACTION_PLAY_PAUSE, 2, piFlags)
        val nextIntent = servicePendingIntent(ACTION_NEXT, 3, piFlags)
        val closeIntent = servicePendingIntent(ACTION_CLOSE, 4, piFlags)

        val playPauseIcon = if (isPlayingState || isPreparing) R.drawable.ic_pause else R.drawable.ic_play
        val playPauseTitle = getString(if (isPlayingState || isPreparing) R.string.cd_pause else R.string.cd_play)

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(track.title)
            .setContentText(track.artist)
            .setContentIntent(contentIntent)
            .setDeleteIntent(closeIntent)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setOnlyAlertOnce(true)
            .setShowWhen(false)
            .setOngoing(isPlayingState || isPreparing)
            .addAction(R.drawable.ic_prev, getString(R.string.cd_prev), prevIntent)
            .addAction(playPauseIcon, playPauseTitle, playPauseIntent)
            .addAction(R.drawable.ic_next, getString(R.string.cd_next), nextIntent)
            .addAction(R.drawable.ic_close, getString(R.string.cd_close), closeIntent)
            .setStyle(
                MediaStyle()
                    .setMediaSession(mediaSession.sessionToken)
                    .setShowActionsInCompactView(0, 1, 2)
            )
            .build()
    }

    private fun servicePendingIntent(action: String, requestCode: Int, flags: Int): PendingIntent {
        val intent = Intent(this, MusicService::class.java).apply {
            this.action = action
        }
        return PendingIntent.getService(this, requestCode, intent, flags)
    }

    private fun updateNotification(isForeground: Boolean) {
        val track = getCurrentTrack() ?: return
        val notification = buildNotification(track)
        if (isForeground) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    startForeground(
                        NOTIFICATION_ID,
                        notification,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                    )
                } else {
                    startForeground(NOTIFICATION_ID, notification)
                }
            } catch (_: Exception) {
                notificationManager.notify(NOTIFICATION_ID, notification)
            }
        } else {
            ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_DETACH)
            notificationManager.notify(NOTIFICATION_ID, notification)
        }
    }

    private fun notifyListeners() {
        val snapshot = ArrayList(listeners)
        for (i in snapshot.indices) {
            snapshot[i].onPlaybackStateChanged()
        }
    }

    companion object {
        const val CHANNEL_ID = "bitchord_lite_playback"
        const val NOTIFICATION_ID = 1001

        const val ACTION_PREV = "com.bitchord.lite.action.PREV"
        const val ACTION_PLAY_PAUSE = "com.bitchord.lite.action.PLAY_PAUSE"
        const val ACTION_NEXT = "com.bitchord.lite.action.NEXT"
        const val ACTION_CLOSE = "com.bitchord.lite.action.CLOSE"

        private const val DUCK_VOLUME = 0.25f
        private const val MAX_SHUFFLE_HISTORY = 32
    }
}
