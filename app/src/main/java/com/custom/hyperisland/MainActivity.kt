package com.custom.hyperisland

import android.Manifest
import android.app.AlertDialog
import android.app.Dialog
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.widget.Button
import android.widget.EditText
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.SeekBar
import android.widget.TextView
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import androidx.recyclerview.widget.LinearLayoutManager
import androidx.recyclerview.widget.RecyclerView
import com.google.common.util.concurrent.ListenableFuture
import com.google.common.util.concurrent.MoreExecutors

class MainActivity : AppCompatActivity(), SleepTimerManager.Listener {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var controllerFuture: ListenableFuture<MediaController>? = null
    private var mediaController: MediaController? = null

    private var allTracks: List<AudioTrack> = emptyList()
    private var displayedTracks: List<AudioTrack> = emptyList()
    private var searchQuery: String = ""
    private var sortOrder: TrackSortOrder = TrackSortOrder.TITLE_ASC
    private var showingPlaylistsTab: Boolean = false
    private var openedPlaylist: Playlist? = null

    private lateinit var trackAdapter: TrackAdapter
    private lateinit var recyclerTracks: RecyclerView
    private lateinit var playlistsContainer: LinearLayout
    private lateinit var playlistsScroll: ScrollView
    private lateinit var songsControlsRow: LinearLayout
    private lateinit var btnTabSongs: Button
    private lateinit var btnTabPlaylists: Button
    private lateinit var btnSort: Button
    private lateinit var btnTimerHeader: Button
    private lateinit var btnGrantAudio: Button

    // Mini-player views
    private lateinit var miniPlayerCard: LinearLayout
    private lateinit var tvMiniTitle: TextView
    private lateinit var tvMiniArtist: TextView
    private lateinit var btnMiniPlayPause: Button
    private lateinit var miniProgress: ProgressBar

    // Optional Now-Playing dialog live references
    private var nowPlayingDialog: Dialog? = null
    private var npSeekBar: SeekBar? = null
    private var npElapsed: TextView? = null
    private var npTotal: TextView? = null
    private var npPlayPause: Button? = null
    private var npTitle: TextView? = null
    private var npArtist: TextView? = null
    private var npArt: ImageView? = null
    private var npTimerStatus: TextView? = null

    private val progressUpdater = object : Runnable {
        override fun run() {
            updatePlaybackProgress()
            mainHandler.postDelayed(this, 500L)
        }
    }

    private val audioPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) {
            loadLocalLibrary()
        } else {
            Toast.makeText(this, "Audio permission required to scan offline music", Toast.LENGTH_SHORT).show()
        }
        refreshTabVisibility()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        connectMediaController()
        loadLocalLibrary()
    }

    override fun onResume() {
        super.onResume()
        SleepTimerManager.addListener(this)
        updateTimerBadge()
        if (allTracks.isEmpty() && LocalMusicRepository.hasAudioPermission(this)) {
            loadLocalLibrary()
        }
        refreshTabVisibility()
        mainHandler.post(progressUpdater)
    }

    override fun onPause() {
        super.onPause()
        SleepTimerManager.removeListener(this)
        mainHandler.removeCallbacks(progressUpdater)
    }

    override fun onDestroy() {
        nowPlayingDialog?.dismiss()
        controllerFuture?.let { MediaController.releaseFuture(it) }
        mediaController = null
        super.onDestroy()
    }

    override fun onSleepTimerTick(remainingMs: Long) {
        mainHandler.post { updateTimerBadge() }
    }

    override fun onSleepTimerFinished() {
        mainHandler.post {
            updateTimerBadge()
            Toast.makeText(this, "Sleep timer finished — Playback paused", Toast.LENGTH_SHORT).show()
        }
    }

    private fun connectMediaController() {
        val token = SessionToken(this, ComponentName(this, AudioPlayerService::class.java))
        val future = MediaController.Builder(this, token).buildAsync()
        controllerFuture = future
        future.addListener({
            try {
                val controller = future.get()
                mediaController = controller
                controller.addListener(object : Player.Listener {
                    override fun onIsPlayingChanged(isPlaying: Boolean) {
                        syncMiniPlayer()
                    }

                    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                        syncMiniPlayer()
                    }

                    override fun onMediaMetadataChanged(mediaMetadata: MediaMetadata) {
                        syncMiniPlayer()
                    }
                })
                syncMiniPlayer()
            } catch (_: Exception) {
            }
        }, MoreExecutors.directExecutor())
    }

    private fun loadLocalLibrary() {
        if (!LocalMusicRepository.hasAudioPermission(this)) return
        allTracks = LocalMusicRepository.scanLocalAudio(this)
        applyFilterAndSort()
    }

    private fun applyFilterAndSort() {
        val source = openedPlaylist?.let { pl ->
            val map = allTracks.associateBy { it.id }
            pl.trackIds.mapNotNull { map[it] }
        } ?: allTracks

        displayedTracks = LocalMusicRepository.filterAndSort(source, searchQuery, sortOrder)
        val actionText = if (openedPlaylist != null) "✕" else "+"
        trackAdapter.submitList(displayedTracks, actionText)
    }

    private fun playQueue(tracks: List<AudioTrack>, startIndex: Int) {
        val controller = mediaController
        if (controller == null) {
            Toast.makeText(this, "Player service starting… tap again", Toast.LENGTH_SHORT).show()
            return
        }
        val items = tracks.map { it.toMediaItem() }
        controller.setMediaItems(items, startIndex, 0L)
        controller.prepare()
        controller.play()
    }

    private fun openSystemEqualizer() {
        val intent = Intent(AudioEffect.ACTION_DISPLAY_AUDIO_EFFECT_CONTROL_PANEL).apply {
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
            putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
            val sessionId = AudioPlayerService.currentAudioSessionId
            if (sessionId != C.AUDIO_SESSION_ID_UNSET) {
                putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
            }
        }
        try {
            startActivity(intent)
        } catch (_: ActivityNotFoundException) {
            try {
                startActivity(Intent(Settings.ACTION_SOUND_SETTINGS))
            } catch (_: Exception) {
                Toast.makeText(this, "System Equalizer not available", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showSleepTimerDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(16), dp(20), dp(8))
        }

        if (SleepTimerManager.isRunning()) {
            val tvActive = TextView(this).apply {
                text = "Active countdown: ${SleepTimerManager.formatRemaining()}"
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(0, 0, 0, dp(12))
            }
            container.addView(tvActive)
        }

        val presetsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val dialogRef = arrayOfNulls<AlertDialog>(1)

        listOf(15, 30, 45, 60).forEachIndexed { idx, mins ->
            val btn = Button(this).apply {
                text = "${mins}m"
                isAllCaps = false
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if (idx > 0) marginStart = dp(6)
                }
                setOnClickListener {
                    startSleepTimer(mins)
                    dialogRef[0]?.dismiss()
                }
            }
            presetsRow.addView(btn)
        }
        container.addView(presetsRow)

        val etCustom = EditText(this).apply {
            hint = "Custom minutes (e.g. 25)"
            inputType = InputType.TYPE_CLASS_NUMBER
        }
        container.addView(etCustom)

        val builder = AlertDialog.Builder(this)
            .setTitle("Sleep Timer")
            .setView(container)
            .setPositiveButton("Set Custom") { _, _ ->
                val mins = etCustom.text.toString().trim().toIntOrNull()
                if (mins != null && mins > 0) {
                    startSleepTimer(mins)
                } else {
                    Toast.makeText(this, "Enter valid minutes", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Close", null)

        if (SleepTimerManager.isRunning()) {
            builder.setNeutralButton("Cancel Timer") { _, _ ->
                SleepTimerManager.cancel()
                updateTimerBadge()
            }
        }

        dialogRef[0] = builder.show()
    }

    private fun startSleepTimer(minutes: Int) {
        SleepTimerManager.start(minutes) {
            mediaController?.pause()
        }
        updateTimerBadge()
        Toast.makeText(this, "Sleep timer set for $minutes min", Toast.LENGTH_SHORT).show()
    }

    private fun updateTimerBadge() {
        val text = if (SleepTimerManager.isRunning()) {
            "⏱ ${SleepTimerManager.formatRemaining()}"
        } else {
            "⏱ Timer"
        }
        btnTimerHeader.text = text
        npTimerStatus?.text = if (SleepTimerManager.isRunning()) {
            "Sleep Timer: ${SleepTimerManager.formatRemaining()}"
        } else {
            "Sleep Timer: Off"
        }
    }

    private fun showCreatePlaylistDialog() {
        val input = EditText(this).apply {
            hint = "Enter playlist name"
            setSingleLine(true)
        }
        val wrapper = LinearLayout(this).apply {
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(input, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        AlertDialog.Builder(this)
            .setTitle("Create Playlist")
            .setView(wrapper)
            .setPositiveButton("Create") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    PlaylistRepository.createPlaylist(this, name)
                    renderPlaylistsList()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showRenamePlaylistDialog(playlist: Playlist) {
        val input = EditText(this).apply {
            setText(playlist.name)
            setSingleLine(true)
        }
        val wrapper = LinearLayout(this).apply {
            setPadding(dp(20), dp(12), dp(20), dp(4))
            addView(input, LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ))
        }
        AlertDialog.Builder(this)
            .setTitle("Rename Playlist")
            .setView(wrapper)
            .setPositiveButton("Save") { _, _ ->
                PlaylistRepository.renamePlaylist(this, playlist.id, input.text.toString())
                renderPlaylistsList()
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showAddToPlaylistDialog(track: AudioTrack) {
        val playlists = PlaylistRepository.getAllPlaylists(this)
        if (playlists.isEmpty()) {
            AlertDialog.Builder(this)
                .setTitle("No Playlists Yet")
                .setMessage("Create a custom playlist first?")
                .setPositiveButton("Create") { _, _ -> showCreatePlaylistDialog() }
                .setNegativeButton("Cancel", null)
                .show()
            return
        }
        val names = playlists.map { "${it.name} (${it.trackIds.size})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Add \"${track.title}\" to:")
            .setItems(names) { _, which ->
                val target = playlists[which]
                val added = PlaylistRepository.addTrackToPlaylist(this, target.id, track.id)
                val msg = if (added) "Added to ${target.name}" else "Already in ${target.name}"
                Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
                if (showingPlaylistsTab) renderPlaylistsList()
            }
            .show()
    }

    private fun showQuickSetupDialog() {
        val items = arrayOf(
            "Accessibility Service (${if (IslandStarterService.isEnabled(this)) "Granted" else "Missing"})",
            "Media Notification Access (${if (MediaTokenListener.isEnabled(this)) "Granted" else "Missing"})",
            "Overlay Bottom Cards (${if (Settings.canDrawOverlays(this)) "Granted" else "Missing"})",
            "Audio Storage (${if (LocalMusicRepository.hasAudioPermission(this)) "Granted" else "Missing"})",
            "Bluetooth Connect & Scan (Request)"
        )
        AlertDialog.Builder(this)
            .setTitle("Quick Setup & Permissions")
            .setItems(items) { _, which ->
                when (which) {
                    0 -> startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
                    1 -> startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
                    2 -> startActivity(Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, Uri.parse("package:$packageName")))
                    3 -> audioPermLauncher.launch(LocalMusicRepository.requiredAudioPermission())
                    4 -> requestBluetoothPermissions()
                }
            }
            .setNegativeButton("Close", null)
            .show()
    }

    private fun requestBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val perms = arrayOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.POST_NOTIFICATIONS
            ).filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }.toTypedArray()
            if (perms.isNotEmpty()) {
                requestPermissions(perms, 2001)
            } else {
                Toast.makeText(this, "Bluetooth permissions already granted", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun showNowPlayingDialog() {
        val controller = mediaController ?: return
        if (controller.mediaItemCount == 0) {
            Toast.makeText(this, "Tap a song to start playing", Toast.LENGTH_SHORT).show()
            return
        }

        val dialog = Dialog(this)
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        nowPlayingDialog = dialog

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setBackgroundColor(Color.parseColor("#111318"))
            setPadding(dp(22), dp(20), dp(22), dp(20))
        }

        val artView = ImageView(this).apply {
            layoutParams = LinearLayout.LayoutParams(dp(210), dp(210)).apply {
                bottomMargin = dp(16)
            }
            scaleType = ImageView.ScaleType.CENTER_CROP
            setBackgroundColor(Color.parseColor("#1E222B"))
        }
        npArt = artView

        val tvTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        npTitle = tvTitle

        val tvArtist = TextView(this).apply {
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setPadding(0, dp(4), 0, dp(14))
        }
        npArtist = tvArtist

        val seekBar = SeekBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            )
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onProgressChanged(sb: SeekBar?, progress: Int, fromUser: Boolean) {
                    if (fromUser) {
                        controller.seekTo(progress.toLong())
                    }
                }
                override fun onStartTrackingTouch(sb: SeekBar?) {}
                override fun onStopTrackingTouch(sb: SeekBar?) {}
            })
        }
        npSeekBar = seekBar

        val timeRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val tvElapsed = TextView(this).apply {
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val tvTotal = TextView(this).apply {
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            gravity = Gravity.END
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        npElapsed = tvElapsed
        npTotal = tvTotal
        timeRow.addView(tvElapsed)
        timeRow.addView(tvTotal)

        val controlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        val btnShuffle = createRoundBtn("🔀", "#232733") {
            controller.shuffleModeEnabled = !controller.shuffleModeEnabled
            Toast.makeText(this, if (controller.shuffleModeEnabled) "Shuffle On" else "Shuffle Off", Toast.LENGTH_SHORT).show()
        }
        val btnPrev = createRoundBtn("⏮", "#232733") { controller.seekToPreviousMediaItem() }
        val btnPlayPause = createRoundBtn("▶", "#38BDF8", Color.BLACK) {
            if (controller.isPlaying) controller.pause() else controller.play()
        }
        npPlayPause = btnPlayPause
        val btnNext = createRoundBtn("⏭", "#232733") { controller.seekToNextMediaItem() }
        val btnRepeat = createRoundBtn("🔁", "#232733") {
            controller.repeatMode = if (controller.repeatMode == Player.REPEAT_MODE_OFF) {
                Player.REPEAT_MODE_ALL
            } else {
                Player.REPEAT_MODE_OFF
            }
            Toast.makeText(this, if (controller.repeatMode == Player.REPEAT_MODE_ALL) "Repeat All" else "Repeat Off", Toast.LENGTH_SHORT).show()
        }

        controlsRow.addView(btnShuffle)
        controlsRow.addView(btnPrev)
        controlsRow.addView(btnPlayPause)
        controlsRow.addView(btnNext)
        controlsRow.addView(btnRepeat)

        val tvTimer = TextView(this).apply {
            setTextColor(Color.parseColor("#A5F3FC"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            setPadding(0, 0, 0, dp(10))
        }
        npTimerStatus = tvTimer

        val bottomTools = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
        }
        val btnEq = createFlatBtn("🎛 Equalizer", "#232733") { openSystemEqualizer() }
        val btnSleep = createFlatBtn("⏱ Sleep Timer", "#232733") { showSleepTimerDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) }
        }
        bottomTools.addView(btnEq)
        bottomTools.addView(btnSleep)

        root.addView(artView)
        root.addView(tvTitle)
        root.addView(tvArtist)
        root.addView(seekBar)
        root.addView(timeRow)
        root.addView(controlsRow)
        root.addView(tvTimer)
        root.addView(bottomTools)

        dialog.setContentView(root)
        dialog.window?.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
        dialog.setOnDismissListener {
            nowPlayingDialog = null
            npSeekBar = null
            npElapsed = null
            npTotal = null
            npPlayPause = null
            npTitle = null
            npArtist = null
            npArt = null
            npTimerStatus = null
        }

        syncMiniPlayer()
        updateTimerBadge()
        updatePlaybackProgress()
        dialog.show()
    }

    private fun syncMiniPlayer() {
        val controller = mediaController ?: return
        val hasItem = controller.mediaItemCount > 0
        miniPlayerCard.visibility = if (hasItem) View.VISIBLE else View.GONE
        if (!hasItem) return

        val meta = controller.mediaMetadata
        val title = meta.title?.toString() ?: "Unknown Track"
        val artist = meta.artist?.toString() ?: "Unknown Artist"
        val playIcon = if (controller.isPlaying) "⏸" else "▶"

        tvMiniTitle.text = title
        tvMiniArtist.text = artist
        btnMiniPlayPause.text = playIcon
        trackAdapter.setActiveTrackId(controller.currentMediaItem?.mediaId)

        npTitle?.text = title
        npArtist?.text = artist
        npPlayPause?.text = playIcon
        npArt?.let { imageView ->
            val artUri = meta.artworkUri
            val bmp = artUri?.let { loadArtworkBitmap(it) }
            if (bmp != null) {
                imageView.setImageBitmap(bmp)
            } else {
                imageView.setImageResource(R.drawable.ic_music_note)
            }
        }
    }

    private fun updatePlaybackProgress() {
        val controller = mediaController ?: return
        if (controller.mediaItemCount == 0) return
        val duration = controller.duration.coerceAtLeast(1L)
        val position = controller.currentPosition.coerceIn(0L, duration)

        miniProgress.max = duration.toInt()
        miniProgress.progress = position.toInt()

        npSeekBar?.max = duration.toInt()
        npSeekBar?.progress = position.toInt()
        npElapsed?.text = LocalMusicRepository.formatDuration(position)
        npTotal?.text = LocalMusicRepository.formatDuration(duration)
    }

    private fun loadArtworkBitmap(uri: Uri) = try {
        contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
    } catch (_: Exception) {
        null
    }

    private fun buildUi() {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0F1117"))
            setPadding(dp(14), dp(14), dp(14), dp(10))
        }

        // Top Header Bar
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val titleCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        titleCol.addView(TextView(this).apply {
            text = "HyperIsland"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
        })
        titleCol.addView(TextView(this).apply {
            text = "Offline Player • Zero Network"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        })

        val btnEq = createFlatBtn("🎛 EQ", "#1E222B") { openSystemEqualizer() }
        btnTimerHeader = createFlatBtn("⏱ Timer", "#1E222B") { showSleepTimerDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }
        val btnSetup = createFlatBtn("⚙", "#1E222B") { showQuickSetupDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }

        header.addView(titleCol)
        header.addView(btnEq)
        header.addView(btnTimerHeader)
        header.addView(btnSetup)
        root.addView(header)

        // Tabs Row
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(10))
        }
        btnTabSongs = createFlatBtn("Songs", "#2563EB") {
            showingPlaylistsTab = false
            openedPlaylist = null
            applyFilterAndSort()
            refreshTabVisibility()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnTabPlaylists = createFlatBtn("Playlists", "#1E222B") {
            showingPlaylistsTab = true
            openedPlaylist = null
            renderPlaylistsList()
            refreshTabVisibility()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
        }
        tabsRow.addView(btnTabSongs)
        tabsRow.addView(btnTabPlaylists)
        root.addView(tabsRow)

        // Search & Sort Row
        songsControlsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
        }
        val etSearch = EditText(this).apply {
            hint = "Search offline songs…"
            setHintTextColor(Color.parseColor("#6B7280"))
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            setSingleLine(true)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#1A1D26"))
            }
            setPadding(dp(12), dp(8), dp(12), dp(8))
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            addTextChangedListener(object : TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    searchQuery = s?.toString() ?: ""
                    applyFilterAndSort()
                }
                override fun afterTextChanged(s: Editable?) {}
            })
        }
        btnSort = createFlatBtn("Sort: ${sortOrder.label}", "#1E222B") {
            val all = TrackSortOrder.entries
            sortOrder = all[(sortOrder.ordinal + 1) % all.size]
            btnSort.text = "Sort: ${sortOrder.label}"
            applyFilterAndSort()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        }
        songsControlsRow.addView(etSearch)
        songsControlsRow.addView(btnSort)
        root.addView(songsControlsRow)

        // Grant Audio Permission Button (visible only when missing)
        btnGrantAudio = createFlatBtn("Grant Audio Storage Permission to Scan Music", "#2563EB") {
            audioPermLauncher.launch(LocalMusicRepository.requiredAudioPermission())
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        root.addView(btnGrantAudio)

        // Tracks RecyclerView
        trackAdapter = TrackAdapter(
            onTrackClick = { pos, _ -> playQueue(displayedTracks, pos) },
            onActionClick = { track ->
                val pl = openedPlaylist
                if (pl != null) {
                    PlaylistRepository.removeTrackFromPlaylist(this, pl.id, track.id)
                    openedPlaylist = PlaylistRepository.getAllPlaylists(this).firstOrNull { it.id == pl.id }
                    applyFilterAndSort()
                } else {
                    showAddToPlaylistDialog(track)
                }
            }
        )
        recyclerTracks = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = trackAdapter
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
        }
        root.addView(recyclerTracks)

        // Playlists Container
        playlistsContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        playlistsScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            visibility = View.GONE
            addView(playlistsContainer)
        }
        root.addView(playlistsScroll)

        // Docked Mini-Player
        miniPlayerCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(18).toFloat()
                setColor(Color.parseColor("#181B24"))
                setStroke(dp(1), Color.parseColor("#2E3340"))
            }
            setPadding(dp(14), dp(10), dp(14), dp(8))
            setOnClickListener { showNowPlayingDialog() }
        }

        val miniRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val miniTextCol = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        tvMiniTitle = TextView(this).apply {
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        tvMiniArtist = TextView(this).apply {
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
        }
        miniTextCol.addView(tvMiniTitle)
        miniTextCol.addView(tvMiniArtist)

        val btnMiniPrev = createFlatBtn("⏮", "#252936") { mediaController?.seekToPreviousMediaItem() }
        btnMiniPlayPause = createFlatBtn("▶", "#38BDF8", Color.BLACK) {
            mediaController?.let { if (it.isPlaying) it.pause() else it.play() }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }
        val btnMiniNext = createFlatBtn("⏭", "#252936") { mediaController?.seekToNextMediaItem() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }

        miniRow.addView(miniTextCol)
        miniRow.addView(btnMiniPrev)
        miniRow.addView(btnMiniPlayPause)
        miniRow.addView(btnMiniNext)

        miniProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(3)
            ).apply { topMargin = dp(8) }
        }

        miniPlayerCard.addView(miniRow)
        miniPlayerCard.addView(miniProgress)
        root.addView(miniPlayerCard)

        setContentView(root)
        refreshTabVisibility()
    }

    private fun refreshTabVisibility() {
        val hasAudio = LocalMusicRepository.hasAudioPermission(this)
        btnGrantAudio.visibility = if (!showingPlaylistsTab && !hasAudio) View.VISIBLE else View.GONE

        val inPlaylistDetail = showingPlaylistsTab && openedPlaylist != null
        val showTracksList = !showingPlaylistsTab || inPlaylistDetail

        songsControlsRow.visibility = if (showTracksList && hasAudio) View.VISIBLE else View.GONE
        recyclerTracks.visibility = if (showTracksList) View.VISIBLE else View.GONE
        playlistsScroll.visibility = if (showingPlaylistsTab && !inPlaylistDetail) View.VISIBLE else View.GONE

        btnTabSongs.background = roundedBg(if (!showingPlaylistsTab) "#2563EB" else "#1E222B", 12)
        btnTabPlaylists.background = roundedBg(if (showingPlaylistsTab) "#2563EB" else "#1E222B", 12)
    }

    private fun renderPlaylistsList() {
        playlistsContainer.removeAllViews()

        val btnCreate = createFlatBtn("+ Create Playlist", "#10B981", Color.BLACK) {
            showCreatePlaylistDialog()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        playlistsContainer.addView(btnCreate)

        val playlists = PlaylistRepository.getAllPlaylists(this)
        if (playlists.isEmpty()) {
            playlistsContainer.addView(TextView(this).apply {
                text = "No playlists yet. Tap '+ Create Playlist' to add one."
                setTextColor(Color.parseColor("#9CA3AF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                setPadding(dp(4), dp(12), dp(4), dp(12))
            })
            return
        }

        for (pl in playlists) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg("#1B1E26", 14)
                setPadding(dp(14), dp(12), dp(10), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener {
                    openedPlaylist = pl
                    applyFilterAndSort()
                    refreshTabVisibility()
                }
            }

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = pl.name
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
            })
            info.addView(TextView(this).apply {
                text = "${pl.trackIds.size} songs  •  Tap to open"
                setTextColor(Color.parseColor("#9CA3AF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })

            val btnRename = createFlatBtn("✎", "#2A2F3D") { showRenamePlaylistDialog(pl) }
            val btnDelete = createFlatBtn("🗑", "#3F1D24") {
                PlaylistRepository.deletePlaylist(this, pl.id)
                renderPlaylistsList()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(6) }
            }

            card.addView(info)
            card.addView(btnRename)
            card.addView(btnDelete)
            playlistsContainer.addView(card)
        }
    }

    private fun createFlatBtn(
        label: String,
        bgHex: String,
        textColor: Int = Color.WHITE,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = roundedBg(bgHex, 12)
            minHeight = dp(36)
            minimumHeight = dp(36)
            minWidth = dp(36)
            minimumWidth = dp(36)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { onClick() }
        }
    }

    private fun createRoundBtn(
        label: String,
        bgHex: String,
        textColor: Int = Color.WHITE,
        onClick: () -> Unit
    ): Button {
        return Button(this).apply {
            text = label
            isAllCaps = false
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
            background = roundedBg(bgHex, 24)
            layoutParams = LinearLayout.LayoutParams(dp(48), dp(48)).apply {
                marginStart = dp(6)
                marginEnd = dp(6)
            }
            setPadding(0, 0, 0, 0)
            setOnClickListener { onClick() }
        }
    }

    private fun roundedBg(hex: String, radiusDp: Int): GradientDrawable {
        return GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(radiusDp).toFloat()
            setColor(Color.parseColor(hex))
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            resources.displayMetrics
        ).toInt()
    }
}
