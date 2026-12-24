package com.bitchord.lite.ui

import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.core.widget.ImageViewCompat
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bitchord.lite.R
import com.bitchord.lite.data.AppPrefs
import com.bitchord.lite.data.ArtworkLoader
import com.bitchord.lite.model.RepeatMode
import com.bitchord.lite.model.Track
import com.bitchord.lite.model.formatDuration
import com.bitchord.lite.service.MusicService

class PlayerActivity : AppCompatActivity(), MusicService.PlaybackListener {

    private lateinit var btnBack: ImageButton
    private lateinit var btnQueue: ImageButton
    private lateinit var ivArt: ImageView
    private lateinit var tvTitle: TextView
    private lateinit var tvArtist: TextView
    private lateinit var tvFolder: TextView
    private lateinit var seekBar: SeekBar
    private lateinit var tvElapsed: TextView
    private lateinit var tvTotal: TextView
    private lateinit var btnShuffle: ImageButton
    private lateinit var btnPrev: ImageButton
    private lateinit var btnPlayPause: ImageButton
    private lateinit var btnNext: ImageButton
    private lateinit var btnRepeat: ImageButton

    private var musicService: MusicService? = null
    private var isStarted: Boolean = false
    private var isUserSeeking: Boolean = false
    private var currentDurationMs: Int = 0

    // Main-thread handler polls SeekBar ONLY while visible and actively playing.
    private val seekHandler = Handler(Looper.getMainLooper())
    private val seekTickRunnable = object : Runnable {
        override fun run() {
            val service = musicService
            if (!isStarted || service == null || !service.isPlaying() || isUserSeeking) {
                return
            }
            updateSeekProgress(service)
            seekHandler.postDelayed(this, SEEK_POLL_MS)
        }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? MusicService.LocalBinder ?: return
            musicService = binder.getService().also { it.addListener(this@PlayerActivity) }
            renderState()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            stopSeekUpdates()
            musicService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_player)

        bindViews()
        setupListeners()
    }

    override fun onStart() {
        super.onStart()
        isStarted = true
        val intent = Intent(this, MusicService::class.java)
        bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onStop() {
        isStarted = false
        stopSeekUpdates()
        musicService?.removeListener(this)
        try {
            unbindService(serviceConnection)
        } catch (_: IllegalArgumentException) {
            // Ignored
        }
        musicService = null
        super.onStop()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            ArtworkLoader.clear()
        }
    }

    override fun onPlaybackStateChanged() {
        runOnUiThread {
            renderState()
        }
    }

    private fun bindViews() {
        btnBack = findViewById(R.id.btnBack)
        btnQueue = findViewById(R.id.btnQueue)
        ivArt = findViewById(R.id.ivArt)
        tvTitle = findViewById(R.id.tvTitle)
        tvArtist = findViewById(R.id.tvArtist)
        tvFolder = findViewById(R.id.tvFolder)
        seekBar = findViewById(R.id.seekBar)
        tvElapsed = findViewById(R.id.tvElapsed)
        tvTotal = findViewById(R.id.tvTotal)
        btnShuffle = findViewById(R.id.btnShuffle)
        btnPrev = findViewById(R.id.btnPrev)
        btnPlayPause = findViewById(R.id.btnPlayPause)
        btnNext = findViewById(R.id.btnNext)
        btnRepeat = findViewById(R.id.btnRepeat)
    }

    private fun setupListeners() {
        btnBack.setOnClickListener { finish() }
        btnQueue.setOnClickListener { showQueueDialog() }
        btnPrev.setOnClickListener { musicService?.playPrevious() }
        btnPlayPause.setOnClickListener { musicService?.togglePlayPause() }
        btnNext.setOnClickListener { musicService?.playNext(fromCompletion = false) }

        btnShuffle.setOnClickListener {
            val enabled = musicService?.toggleShuffle() ?: return@setOnClickListener
            Toast.makeText(
                this,
                if (enabled) R.string.toast_shuffle_on else R.string.toast_shuffle_off,
                Toast.LENGTH_SHORT
            ).show()
        }

        btnRepeat.setOnClickListener {
            val mode = musicService?.cycleRepeatMode() ?: return@setOnClickListener
            val msg = when (mode) {
                RepeatMode.OFF -> R.string.toast_repeat_off
                RepeatMode.ALL -> R.string.toast_repeat_all
                RepeatMode.ONE -> R.string.toast_repeat_one
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
        }

        seekBar.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                if (fromUser && currentDurationMs > 0) {
                    val targetMs = (progress.toLong() * currentDurationMs.toLong()) / SEEK_MAX
                    tvElapsed.text = formatDuration(targetMs)
                }
            }

            override fun onStartTrackingTouch(sb: SeekBar?) {
                isUserSeeking = true
                stopSeekUpdates()
            }

            override fun onStopTrackingTouch(sb: SeekBar?) {
                isUserSeeking = false
                val progress = sb?.progress ?: 0
                if (currentDurationMs > 0) {
                    val targetMs = ((progress.toLong() * currentDurationMs.toLong()) / SEEK_MAX).toInt()
                    musicService?.seekTo(targetMs)
                }
                if (isStarted && musicService?.isPlaying() == true) {
                    startSeekUpdates()
                }
            }
        })
    }

    private fun renderState() {
        val service = musicService
        val track = service?.getCurrentTrack()
        if (service == null || track == null) {
            stopSeekUpdates()
            tvTitle.setText(R.string.nothing_playing)
            tvArtist.setText(R.string.tap_song_to_play)
            tvFolder.text = ""
            ivArt.setImageDrawable(null)
            ivArt.tag = null
            ivArt.visibility = View.GONE
            currentDurationMs = 0
            seekBar.progress = 0
            tvElapsed.text = getString(R.string.zero_time)
            tvTotal.text = getString(R.string.zero_time)
            btnPlayPause.setImageResource(R.drawable.ic_play)
            btnPlayPause.contentDescription = getString(R.string.cd_play)
            return
        }

        tvTitle.text = track.title
        tvArtist.text = track.artist
        tvFolder.text = track.folderName

        if (AppPrefs.isAlbumArtEnabled(this)) {
            ArtworkLoader.loadPlayerArt(this, ivArt, track)
        } else {
            ivArt.setImageDrawable(null)
            ivArt.tag = null
            ivArt.visibility = View.GONE
        }

        val playing = service.isPlaying() || service.isPreparing()
        btnPlayPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        btnPlayPause.contentDescription = getString(if (playing) R.string.cd_pause else R.string.cd_play)

        val accent = ContextCompat.getColorStateList(this, R.color.accent_red)
        val muted = ContextCompat.getColorStateList(this, R.color.text_secondary)

        ImageViewCompat.setImageTintList(btnShuffle, if (service.shuffleEnabled) accent else muted)
        when (service.repeatMode) {
            RepeatMode.OFF -> {
                btnRepeat.setImageResource(R.drawable.ic_repeat)
                ImageViewCompat.setImageTintList(btnRepeat, muted)
            }
            RepeatMode.ALL -> {
                btnRepeat.setImageResource(R.drawable.ic_repeat)
                ImageViewCompat.setImageTintList(btnRepeat, accent)
            }
            RepeatMode.ONE -> {
                btnRepeat.setImageResource(R.drawable.ic_repeat_one)
                ImageViewCompat.setImageTintList(btnRepeat, accent)
            }
        }

        updateSeekProgress(service)
        if (isStarted && service.isPlaying() && !isUserSeeking) {
            startSeekUpdates()
        } else {
            stopSeekUpdates()
        }
    }

    private fun updateSeekProgress(service: MusicService) {
        val duration = service.getDurationMs().coerceAtLeast(0)
        val position = service.getCurrentPositionMs().coerceIn(0, duration.coerceAtLeast(0))
        currentDurationMs = duration
        tvTotal.text = formatDuration(duration.toLong())
        if (!isUserSeeking) {
            tvElapsed.text = formatDuration(position.toLong())
            seekBar.progress = if (duration > 0) {
                ((position.toLong() * SEEK_MAX) / duration.toLong()).toInt().coerceIn(0, SEEK_MAX)
            } else {
                0
            }
        }
    }

    private fun startSeekUpdates() {
        seekHandler.removeCallbacks(seekTickRunnable)
        seekHandler.postDelayed(seekTickRunnable, SEEK_POLL_MS)
    }

    private fun stopSeekUpdates() {
        seekHandler.removeCallbacks(seekTickRunnable)
    }

    private fun showQueueDialog() {
        val service = musicService ?: return
        val queue = service.getQueue()
        if (queue.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle(getString(R.string.title_up_next, 0))
                .setMessage(R.string.empty_queue)
                .setPositiveButton(R.string.action_close, null)
                .show()
            return
        }

        val recyclerView = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@PlayerActivity)
            itemAnimator = null
            addItemDecoration(
                DividerItemDecoration(this@PlayerActivity, DividerItemDecoration.VERTICAL)
            )
            val maxHeightPx = (360 * resources.displayMetrics.density).toInt()
            layoutParams = ViewGroup.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                maxHeightPx
            )
        }

        val dialog = AlertDialog.Builder(this)
            .setTitle(getString(R.string.title_up_next, queue.size))
            .setView(recyclerView)
            .setNeutralButton(R.string.action_clear_queue) { _, _ ->
                service.clearQueueExceptCurrent()
            }
            .setPositiveButton(R.string.action_close, null)
            .create()

        lateinit var adapter: QueueAdapter
        adapter = QueueAdapter(
            items = queue.toMutableList(),
            currentIndexProvider = { service.getCurrentIndex() },
            onSelect = { index ->
                service.jumpToQueueIndex(index)
                dialog.dismiss()
            },
            onRemove = { index ->
                service.removeFromQueue(index)
                val updated = service.getQueue()
                if (updated.isEmpty()) {
                    dialog.dismiss()
                } else {
                    adapter.replaceItems(updated)
                    dialog.setTitle(getString(R.string.title_up_next, updated.size))
                }
            }
        )
        recyclerView.adapter = adapter
        recyclerView.scrollToPosition(service.getCurrentIndex().coerceAtLeast(0))
        dialog.show()
    }

    private class QueueAdapter(
        private val items: MutableList<Track>,
        private val currentIndexProvider: () -> Int,
        private val onSelect: (Int) -> Unit,
        private val onRemove: (Int) -> Unit
    ) : RecyclerView.Adapter<QueueAdapter.ViewHolder>() {

        fun replaceItems(newItems: List<Track>) {
            items.clear()
            items.addAll(newItems)
            notifyDataSetChanged()
        }

        override fun onCreateViewHolder(parent: ViewGroup, viewType: Int): ViewHolder {
            val view = LayoutInflater.from(parent.context)
                .inflate(R.layout.item_queue, parent, false)
            return ViewHolder(view)
        }

        override fun onBindViewHolder(holder: ViewHolder, position: Int) {
            val track = items[position]
            val context = holder.itemView.context
            val isCurrent = position == currentIndexProvider()

            holder.tvTitle.text = track.title
            holder.tvTitle.setTextColor(
                ContextCompat.getColor(
                    context,
                    if (isCurrent) R.color.accent_red else R.color.text_primary
                )
            )
            holder.tvArtist.text = "${track.artist}  ·  ${formatDuration(track.durationMs)}"

            holder.itemView.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onSelect(pos)
            }
            holder.btnRemove.setOnClickListener {
                val pos = holder.bindingAdapterPosition
                if (pos != RecyclerView.NO_POSITION) onRemove(pos)
            }
        }

        override fun getItemCount(): Int = items.size

        class ViewHolder(view: View) : RecyclerView.ViewHolder(view) {
            val tvTitle: TextView = view.findViewById(R.id.tvQueueTitle)
            val tvArtist: TextView = view.findViewById(R.id.tvQueueArtist)
            val btnRemove: ImageButton = view.findViewById(R.id.btnQueueRemove)
        }
    }

    companion object {
        private const val SEEK_MAX = 1000
        private const val SEEK_POLL_MS = 500L
    }
}
