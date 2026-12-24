package com.bitchord.lite.ui

import android.Manifest
import android.content.ComponentCallbacks2
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.os.IBinder
import android.text.Editable
import android.text.TextWatcher
import android.view.LayoutInflater
import android.view.View
import android.widget.Button
import android.widget.EditText
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import androidx.activity.OnBackPressedCallback
import androidx.appcompat.app.AlertDialog
import androidx.appcompat.app.AppCompatActivity
import androidx.appcompat.widget.SwitchCompat
import androidx.core.app.ActivityCompat
import androidx.core.content.ContextCompat
import androidx.recyclerview.widget.DividerItemDecoration
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.bitchord.lite.R
import com.bitchord.lite.data.AppPrefs
import com.bitchord.lite.data.ArtworkLoader
import com.bitchord.lite.data.LibrarySnapshot
import com.bitchord.lite.data.MusicRepository
import com.bitchord.lite.data.PlaylistStore
import com.bitchord.lite.model.FolderGroup
import com.bitchord.lite.model.Playlist
import com.bitchord.lite.model.Track
import com.bitchord.lite.service.MusicService
import java.util.Locale

class MainActivity : AppCompatActivity(), MusicService.PlaybackListener {

    private enum class Tab {
        SONGS, FOLDERS, PLAYLISTS
    }

    private lateinit var btnNewPlaylist: ImageButton
    private lateinit var btnSettings: ImageButton
    private lateinit var etSearch: EditText
    private lateinit var btnClearSearch: ImageButton

    private lateinit var tvTabSongs: TextView
    private lateinit var tvTabFolders: TextView
    private lateinit var tvTabPlaylists: TextView
    private lateinit var indicatorSongs: View
    private lateinit var indicatorFolders: View
    private lateinit var indicatorPlaylists: View

    private lateinit var layoutSubHeader: View
    private lateinit var btnSubBack: ImageButton
    private lateinit var tvSubTitle: TextView
    private lateinit var tvSubCount: TextView

    private lateinit var rvList: RecyclerView
    private lateinit var tvStatus: TextView
    private lateinit var layoutPermission: View
    private lateinit var btnGrantPermission: Button

    private lateinit var miniPlayerDivider: View
    private lateinit var layoutMiniPlayer: View
    private lateinit var ivMiniArt: ImageView
    private lateinit var tvMiniTitle: TextView
    private lateinit var tvMiniArtist: TextView
    private lateinit var btnMiniPlayPause: ImageButton
    private lateinit var btnMiniNext: ImageButton

    private lateinit var trackAdapter: TrackAdapter
    private lateinit var folderAdapter: FolderAdapter
    private lateinit var playlistAdapter: PlaylistAdapter

    private var activeTab: Tab = Tab.SONGS
    private var selectedFolder: FolderGroup? = null
    private var selectedPlaylistId: String? = null
    private var searchQuery: String = ""
    private var isScanning: Boolean = false
    private var hasLoadedOnce: Boolean = false

    private var snapshot: LibrarySnapshot = LibrarySnapshot(emptyList(), emptyList(), emptyMap())
    private var playlists: List<Playlist> = emptyList()

    private var musicService: MusicService? = null
    private var isServiceBound: Boolean = false

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName?, service: IBinder?) {
            val binder = service as? MusicService.LocalBinder ?: return
            musicService = binder.getService().also { it.addListener(this@MainActivity) }
            updateMiniPlayer()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            musicService = null
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(R.layout.activity_main)

        bindViews()
        setupAdapters()
        setupListeners()
        setupBackNavigation()

        playlists = PlaylistStore.getPlaylists(this)
        if (MusicRepository.cachedSnapshot.tracks.isNotEmpty()) {
            snapshot = MusicRepository.cachedSnapshot
            hasLoadedOnce = true
        }
        updateTabUI()
        checkPermissionAndScan()
    }

    override fun onStart() {
        super.onStart()
        val intent = Intent(this, MusicService::class.java)
        isServiceBound = bindService(intent, serviceConnection, Context.BIND_AUTO_CREATE)
    }

    override fun onStop() {
        if (isServiceBound || musicService != null) {
            musicService?.removeListener(this)
            try {
                unbindService(serviceConnection)
            } catch (_: IllegalArgumentException) {
                // Ignored
            }
            musicService = null
            isServiceBound = false
        }
        super.onStop()
    }

    override fun onResume() {
        super.onResume()
        updateMiniPlayer()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        if (level >= ComponentCallbacks2.TRIM_MEMORY_RUNNING_LOW) {
            ArtworkLoader.clear()
        }
    }

    override fun onPlaybackStateChanged() {
        runOnUiThread {
            updateMiniPlayer()
        }
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        if (requestCode == REQ_PERMISSIONS) {
            if (hasAudioPermission()) {
                startLibraryScan()
            } else {
                showPermissionPrompt()
                Toast.makeText(this, R.string.permission_denied_toast, Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun bindViews() {
        btnNewPlaylist = findViewById(R.id.btnNewPlaylist)
        btnSettings = findViewById(R.id.btnSettings)
        etSearch = findViewById(R.id.etSearch)
        btnClearSearch = findViewById(R.id.btnClearSearch)

        tvTabSongs = findViewById(R.id.tvTabSongs)
        tvTabFolders = findViewById(R.id.tvTabFolders)
        tvTabPlaylists = findViewById(R.id.tvTabPlaylists)
        indicatorSongs = findViewById(R.id.indicatorSongs)
        indicatorFolders = findViewById(R.id.indicatorFolders)
        indicatorPlaylists = findViewById(R.id.indicatorPlaylists)

        layoutSubHeader = findViewById(R.id.layoutSubHeader)
        btnSubBack = findViewById(R.id.btnSubBack)
        tvSubTitle = findViewById(R.id.tvSubTitle)
        tvSubCount = findViewById(R.id.tvSubCount)

        rvList = findViewById(R.id.rvList)
        tvStatus = findViewById(R.id.tvStatus)
        layoutPermission = findViewById(R.id.layoutPermission)
        btnGrantPermission = findViewById(R.id.btnGrantPermission)

        miniPlayerDivider = findViewById(R.id.miniPlayerDivider)
        layoutMiniPlayer = findViewById(R.id.layoutMiniPlayer)
        ivMiniArt = findViewById(R.id.ivMiniArt)
        tvMiniTitle = findViewById(R.id.tvMiniTitle)
        tvMiniArtist = findViewById(R.id.tvMiniArtist)
        btnMiniPlayPause = findViewById(R.id.btnMiniPlayPause)
        btnMiniNext = findViewById(R.id.btnMiniNext)
    }

    private fun setupAdapters() {
        trackAdapter = TrackAdapter(
            onTrackClick = { list, index ->
                musicService?.playQueue(list, index)
            },
            onTrackMore = { track ->
                showTrackActionsDialog(track)
            }
        )
        folderAdapter = FolderAdapter(
            onFolderClick = { folder ->
                selectedFolder = folder
                renderCurrentView()
            }
        )
        playlistAdapter = PlaylistAdapter(
            onPlaylistClick = { playlist ->
                selectedPlaylistId = playlist.id
                renderCurrentView()
            },
            onPlaylistMore = { playlist ->
                showPlaylistActionsDialog(playlist)
            }
        )

        rvList.layoutManager = LinearLayoutManager(this)
        rvList.itemAnimator = null // Disable RecyclerView animations to save CPU/RAM.
        rvList.setHasFixedSize(true)
        rvList.addItemDecoration(DividerItemDecoration(this, DividerItemDecoration.VERTICAL))
        rvList.adapter = trackAdapter
    }

    private fun setupListeners() {
        findViewById<View>(R.id.tabSongs).setOnClickListener { switchTab(Tab.SONGS) }
        findViewById<View>(R.id.tabFolders).setOnClickListener { switchTab(Tab.FOLDERS) }
        findViewById<View>(R.id.tabPlaylists).setOnClickListener { switchTab(Tab.PLAYLISTS) }

        btnSubBack.setOnClickListener {
            selectedFolder = null
            selectedPlaylistId = null
            renderCurrentView()
        }

        btnNewPlaylist.setOnClickListener { showCreatePlaylistDialog() }
        btnSettings.setOnClickListener { showSettingsDialog() }
        btnGrantPermission.setOnClickListener { requestRequiredPermissions() }

        btnClearSearch.setOnClickListener { etSearch.setText("") }
        etSearch.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                searchQuery = s?.toString() ?: ""
                btnClearSearch.visibility = if (searchQuery.isEmpty()) View.GONE else View.VISIBLE
                renderCurrentView()
            }
            override fun afterTextChanged(s: Editable?) = Unit
        })

        layoutMiniPlayer.setOnClickListener {
            if (musicService?.getCurrentTrack() != null) {
                startActivity(Intent(this, PlayerActivity::class.java))
            }
        }
        btnMiniPlayPause.setOnClickListener {
            musicService?.togglePlayPause()
        }
        btnMiniNext.setOnClickListener {
            musicService?.playNext(fromCompletion = false)
        }
    }

    private fun setupBackNavigation() {
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (selectedFolder != null || selectedPlaylistId != null) {
                    selectedFolder = null
                    selectedPlaylistId = null
                    renderCurrentView()
                } else {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        })
    }

    private fun switchTab(tab: Tab) {
        if (activeTab == tab && selectedFolder == null && selectedPlaylistId == null) return
        activeTab = tab
        selectedFolder = null
        selectedPlaylistId = null
        updateTabUI()
        renderCurrentView()
    }

    private fun updateTabUI() {
        val activeColor = ContextCompat.getColor(this, R.color.accent_red)
        val inactiveColor = ContextCompat.getColor(this, R.color.text_secondary)
        val transparent = ContextCompat.getColor(this, R.color.transparent)

        tvTabSongs.setTextColor(if (activeTab == Tab.SONGS) activeColor else inactiveColor)
        indicatorSongs.setBackgroundColor(if (activeTab == Tab.SONGS) activeColor else transparent)

        tvTabFolders.setTextColor(if (activeTab == Tab.FOLDERS) activeColor else inactiveColor)
        indicatorFolders.setBackgroundColor(if (activeTab == Tab.FOLDERS) activeColor else transparent)

        tvTabPlaylists.setTextColor(if (activeTab == Tab.PLAYLISTS) activeColor else inactiveColor)
        indicatorPlaylists.setBackgroundColor(if (activeTab == Tab.PLAYLISTS) activeColor else transparent)

        btnNewPlaylist.visibility = if (activeTab == Tab.PLAYLISTS) View.VISIBLE else View.GONE
    }

    private fun hasAudioPermission(): Boolean {
        return when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.READ_MEDIA_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
            }
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.M -> {
                ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.READ_EXTERNAL_STORAGE
                ) == PackageManager.PERMISSION_GRANTED
            }
            else -> true
        }
    }

    private fun checkPermissionAndScan() {
        if (hasAudioPermission()) {
            startLibraryScan()
        } else {
            showPermissionPrompt()
            requestRequiredPermissions()
        }
    }

    private fun requestRequiredPermissions() {
        val toRequest = ArrayList<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (!hasAudioPermission()) {
                toRequest.add(Manifest.permission.READ_MEDIA_AUDIO)
            }
            if (ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.POST_NOTIFICATIONS
                ) != PackageManager.PERMISSION_GRANTED
            ) {
                toRequest.add(Manifest.permission.POST_NOTIFICATIONS)
            }
        } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            if (!hasAudioPermission()) {
                toRequest.add(Manifest.permission.READ_EXTERNAL_STORAGE)
            }
        }
        if (toRequest.isNotEmpty()) {
            ActivityCompat.requestPermissions(this, toRequest.toTypedArray(), REQ_PERMISSIONS)
        }
    }

    private fun showPermissionPrompt() {
        rvList.visibility = View.GONE
        tvStatus.visibility = View.GONE
        layoutSubHeader.visibility = View.GONE
        layoutPermission.visibility = View.VISIBLE
    }

    private fun startLibraryScan() {
        if (isScanning) return
        isScanning = true
        layoutPermission.visibility = View.GONE
        if (!hasLoadedOnce) {
            rvList.visibility = View.GONE
            tvStatus.setText(R.string.scanning)
            tvStatus.visibility = View.VISIBLE
        }
        MusicRepository.scanAsync(this) { result ->
            isScanning = false
            hasLoadedOnce = true
            snapshot = result
            playlists = PlaylistStore.getPlaylists(this)
            renderCurrentView()
        }
    }

    private fun renderCurrentView() {
        if (!hasAudioPermission()) {
            if (activeTab != Tab.PLAYLISTS) {
                showPermissionPrompt()
                return
            }
        }

        layoutPermission.visibility = View.GONE
        if (isScanning && !hasLoadedOnce && activeTab != Tab.PLAYLISTS) {
            rvList.visibility = View.GONE
            layoutSubHeader.visibility = View.GONE
            tvStatus.setText(R.string.scanning)
            tvStatus.visibility = View.VISIBLE
            return
        }

        when (activeTab) {
            Tab.SONGS -> {
                layoutSubHeader.visibility = View.GONE
                val filtered = MusicRepository.filterTracks(snapshot.tracks, searchQuery)
                attachAdapter(trackAdapter)
                trackAdapter.setCurrentTrackId(musicService?.getCurrentTrack()?.id ?: -1L)
                trackAdapter.submitList(filtered)
                updateEmptyState(
                    isEmpty = filtered.isEmpty(),
                    messageRes = if (searchQuery.isNotBlank()) R.string.empty_search else R.string.empty_songs
                )
            }

            Tab.FOLDERS -> {
                val folder = selectedFolder
                if (folder != null) {
                    val folderTracks = snapshot.tracks.filter { it.folderPath == folder.path }
                    val filtered = MusicRepository.filterTracks(folderTracks, searchQuery)
                    showSubHeader(folder.name, folderTracks.size)
                    attachAdapter(trackAdapter)
                    trackAdapter.setCurrentTrackId(musicService?.getCurrentTrack()?.id ?: -1L)
                    trackAdapter.submitList(filtered)
                    updateEmptyState(
                        isEmpty = filtered.isEmpty(),
                        messageRes = if (searchQuery.isNotBlank()) R.string.empty_search else R.string.empty_songs
                    )
                } else {
                    layoutSubHeader.visibility = View.GONE
                    val filtered = MusicRepository.filterFolders(snapshot.folders, searchQuery)
                    attachAdapter(folderAdapter)
                    folderAdapter.submitList(filtered)
                    updateEmptyState(
                        isEmpty = filtered.isEmpty(),
                        messageRes = if (searchQuery.isNotBlank()) R.string.empty_search else R.string.empty_folders
                    )
                }
            }

            Tab.PLAYLISTS -> {
                val playlistId = selectedPlaylistId
                val activePlaylist = if (playlistId != null) {
                    playlists.firstOrNull { it.id == playlistId }
                } else {
                    null
                }
                if (activePlaylist != null) {
                    val resolvedTracks = activePlaylist.songIds.mapNotNull { snapshot.tracksById[it] }
                    val filtered = MusicRepository.filterTracks(resolvedTracks, searchQuery)
                    showSubHeader(activePlaylist.name, resolvedTracks.size)
                    attachAdapter(trackAdapter)
                    trackAdapter.setCurrentTrackId(musicService?.getCurrentTrack()?.id ?: -1L)
                    trackAdapter.submitList(filtered)
                    updateEmptyState(
                        isEmpty = filtered.isEmpty(),
                        messageRes = if (searchQuery.isNotBlank()) R.string.empty_search else R.string.empty_playlist_songs
                    )
                } else {
                    selectedPlaylistId = null
                    layoutSubHeader.visibility = View.GONE
                    val needle = searchQuery.trim().lowercase(Locale.US)
                    val filtered = if (needle.isEmpty()) {
                        playlists
                    } else {
                        playlists.filter { it.searchKey.contains(needle) }
                    }
                    attachAdapter(playlistAdapter)
                    playlistAdapter.submitList(filtered)
                    updateEmptyState(
                        isEmpty = filtered.isEmpty(),
                        messageRes = if (searchQuery.isNotBlank()) R.string.empty_search else R.string.empty_playlists
                    )
                }
            }
        }
    }

    private fun attachAdapter(adapter: RecyclerView.Adapter<*>) {
        if (rvList.adapter !== adapter) {
            rvList.adapter = adapter
        }
    }

    private fun showSubHeader(title: String, songCount: Int) {
        layoutSubHeader.visibility = View.VISIBLE
        tvSubTitle.text = title
        tvSubCount.text = if (songCount == 1) {
            getString(R.string.song_count_one)
        } else {
            getString(R.string.song_count_many, songCount)
        }
    }

    private fun updateEmptyState(isEmpty: Boolean, messageRes: Int) {
        if (isEmpty) {
            rvList.visibility = View.GONE
            tvStatus.setText(messageRes)
            tvStatus.visibility = View.VISIBLE
        } else {
            tvStatus.visibility = View.GONE
            rvList.visibility = View.VISIBLE
        }
    }

    private fun updateMiniPlayer() {
        val service = musicService
        val track = service?.getCurrentTrack()
        trackAdapter.setCurrentTrackId(track?.id ?: -1L)

        if (track == null || service == null) {
            miniPlayerDivider.visibility = View.GONE
            layoutMiniPlayer.visibility = View.GONE
            return
        }

        miniPlayerDivider.visibility = View.VISIBLE
        layoutMiniPlayer.visibility = View.VISIBLE
        tvMiniTitle.text = track.title
        tvMiniArtist.text = track.artist

        val playing = service.isPlaying() || service.isPreparing()
        btnMiniPlayPause.setImageResource(if (playing) R.drawable.ic_pause else R.drawable.ic_play)
        btnMiniPlayPause.contentDescription = getString(if (playing) R.string.cd_pause else R.string.cd_play)

        if (AppPrefs.isAlbumArtEnabled(this)) {
            ArtworkLoader.loadThumbnail(this, ivMiniArt, track)
        } else {
            ivMiniArt.setImageDrawable(null)
            ivMiniArt.tag = null
            ivMiniArt.visibility = View.GONE
        }
    }

    private fun showTrackActionsDialog(track: Track) {
        val inPlaylistId = if (activeTab == Tab.PLAYLISTS) selectedPlaylistId else null
        val options = ArrayList<String>().apply {
            add(getString(R.string.action_play))
            add(getString(R.string.action_play_next))
            add(getString(R.string.action_add_queue))
            add(getString(R.string.action_add_playlist))
            if (inPlaylistId != null) {
                add(getString(R.string.action_remove_from_playlist))
            }
        }

        AlertDialog.Builder(this)
            .setTitle(track.title)
            .setItems(options.toTypedArray()) { _, which ->
                when (which) {
                    0 -> musicService?.playQueue(listOf(track), 0)
                    1 -> {
                        musicService?.playNextInQueue(track)
                        Toast.makeText(this, R.string.toast_added_play_next, Toast.LENGTH_SHORT).show()
                    }
                    2 -> {
                        musicService?.addToQueue(track)
                        Toast.makeText(this, R.string.toast_added_queue, Toast.LENGTH_SHORT).show()
                    }
                    3 -> showAddToPlaylistDialog(track)
                    4 -> {
                        if (inPlaylistId != null) {
                            PlaylistStore.removeTrack(this, inPlaylistId, track.id)
                            playlists = PlaylistStore.getPlaylists(this)
                            renderCurrentView()
                        }
                    }
                }
            }
            .show()
    }

    private fun showAddToPlaylistDialog(track: Track) {
        playlists = PlaylistStore.getPlaylists(this)
        val labels = ArrayList<String>(playlists.size + 1)
        for (playlist in playlists) {
            labels.add(playlist.name)
        }
        labels.add("+ ${getString(R.string.title_new_playlist)}")

        AlertDialog.Builder(this)
            .setTitle(R.string.title_add_to_playlist)
            .setItems(labels.toTypedArray()) { _, which ->
                if (which == playlists.size) {
                    showCreatePlaylistDialog(initialTrack = track)
                } else {
                    val target = playlists[which]
                    val added = PlaylistStore.addTrack(this, target.id, track.id)
                    playlists = PlaylistStore.getPlaylists(this)
                    val msg = if (added) {
                        getString(R.string.toast_added_playlist, target.name)
                    } else {
                        getString(R.string.toast_already_in_playlist, target.name)
                    }
                    Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                    if (activeTab == Tab.PLAYLISTS) {
                        renderCurrentView()
                    }
                }
            }
            .show()
    }

    private fun showCreatePlaylistDialog(initialTrack: Track? = null) {
        val input = EditText(this).apply {
            hint = getString(R.string.hint_playlist_name)
            setSingleLine(true)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
            setHintTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_secondary))
        }
        val padH = (20 * resources.displayMetrics.density).toInt()
        input.setPadding(padH, padH / 2, padH, padH / 2)

        AlertDialog.Builder(this)
            .setTitle(R.string.title_new_playlist)
            .setView(input)
            .setPositiveButton(R.string.action_create) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    val created = PlaylistStore.createPlaylist(this, name)
                    if (initialTrack != null) {
                        PlaylistStore.addTrack(this, created.id, initialTrack.id)
                    }
                    playlists = PlaylistStore.getPlaylists(this)
                    Toast.makeText(
                        this,
                        getString(R.string.toast_playlist_created, created.name),
                        Toast.LENGTH_SHORT
                    ).show()
                    renderCurrentView()
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showPlaylistActionsDialog(playlist: Playlist) {
        val options = arrayOf(
            getString(R.string.action_rename),
            getString(R.string.action_delete)
        )
        AlertDialog.Builder(this)
            .setTitle(playlist.name)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> showRenamePlaylistDialog(playlist)
                    1 -> confirmDeletePlaylist(playlist)
                }
            }
            .show()
    }

    private fun showRenamePlaylistDialog(playlist: Playlist) {
        val input = EditText(this).apply {
            setText(playlist.name)
            setSelection(playlist.name.length)
            setSingleLine(true)
            setTextColor(ContextCompat.getColor(this@MainActivity, R.color.text_primary))
        }
        val padH = (20 * resources.displayMetrics.density).toInt()
        input.setPadding(padH, padH / 2, padH, padH / 2)

        AlertDialog.Builder(this)
            .setTitle(R.string.title_rename_playlist)
            .setView(input)
            .setPositiveButton(R.string.action_save) { _, _ ->
                val newName = input.text.toString().trim()
                if (newName.isNotEmpty()) {
                    PlaylistStore.renamePlaylist(this, playlist.id, newName)
                    playlists = PlaylistStore.getPlaylists(this)
                    renderCurrentView()
                }
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun confirmDeletePlaylist(playlist: Playlist) {
        AlertDialog.Builder(this)
            .setTitle(getString(R.string.title_delete_playlist, playlist.name))
            .setMessage(R.string.msg_delete_playlist)
            .setPositiveButton(R.string.action_delete) { _, _ ->
                PlaylistStore.deletePlaylist(this, playlist.id)
                if (selectedPlaylistId == playlist.id) {
                    selectedPlaylistId = null
                }
                playlists = PlaylistStore.getPlaylists(this)
                renderCurrentView()
            }
            .setNegativeButton(R.string.action_cancel, null)
            .show()
    }

    private fun showSettingsDialog() {
        val view = LayoutInflater.from(this).inflate(R.layout.dialog_settings, null)
        val switchArt = view.findViewById<SwitchCompat>(R.id.switchAlbumArt)
        val switchPaths = view.findViewById<SwitchCompat>(R.id.switchFolderPaths)
        val btnRescan = view.findViewById<View>(R.id.btnRescan)

        switchArt.isChecked = AppPrefs.isAlbumArtEnabled(this)
        switchPaths.isChecked = AppPrefs.isShowFolderPaths(this)

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.title_settings)
            .setView(view)
            .setPositiveButton(R.string.action_close, null)
            .create()

        switchArt.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.setAlbumArtEnabled(this, isChecked)
            if (!isChecked) {
                ArtworkLoader.clear()
                Toast.makeText(this, R.string.toast_art_off, Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, R.string.toast_art_on, Toast.LENGTH_SHORT).show()
            }
            trackAdapter.notifyDataSetChanged()
            updateMiniPlayer()
        }

        switchPaths.setOnCheckedChangeListener { _, isChecked ->
            AppPrefs.setShowFolderPaths(this, isChecked)
            if (activeTab == Tab.FOLDERS && selectedFolder == null) {
                folderAdapter.notifyDataSetChanged()
            }
        }

        btnRescan.setOnClickListener {
            dialog.dismiss()
            if (hasAudioPermission()) {
                Toast.makeText(this, R.string.toast_rescanning, Toast.LENGTH_SHORT).show()
                startLibraryScan()
            } else {
                requestRequiredPermissions()
            }
        }

        dialog.show()
    }

    companion object {
        private const val REQ_PERMISSIONS = 101
    }
}
