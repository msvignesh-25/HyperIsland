package com.custom.hyperisland

import android.Manifest
import android.annotation.SuppressLint
import android.app.AlertDialog
import android.app.Dialog
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.ActivityNotFoundException
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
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
import android.widget.FrameLayout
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
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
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
    private enum class MainTab { SONGS, PLAYLISTS, DASHBOARD }
    private var currentTab: MainTab = MainTab.SONGS
    private var openedPlaylist: Playlist? = null

    private lateinit var trackAdapter: TrackAdapter
    private lateinit var recyclerTracks: RecyclerView
    private lateinit var tracksFrame: FrameLayout
    private lateinit var alphabetIndexBar: AlphabetIndexBar
    private lateinit var tvIndexBubble: TextView
    private lateinit var playlistsContainer: LinearLayout
    private lateinit var playlistsScroll: ScrollView
    private lateinit var dashboardContainer: LinearLayout
    private lateinit var dashboardScroll: ScrollView
    private lateinit var songsControlsRow: LinearLayout
    private lateinit var playlistDetailActionsRow: LinearLayout
    private lateinit var btnTabSongs: Button
    private lateinit var btnTabPlaylists: Button
    private lateinit var btnTabDashboard: Button
    private lateinit var btnSort: Button
    private lateinit var btnTimerHeader: Button
    private lateinit var btnGrantAudio: Button
    private lateinit var tvHeaderStatus: TextView

    // Mini-player views
    private lateinit var miniPlayerCard: LinearLayout
    private lateinit var tvMiniTitle: TextView
    private lateinit var tvMiniArtist: TextView
    private lateinit var btnMiniPlayPause: Button
    private lateinit var btnMiniShuffle: Button
    private lateinit var miniProgress: ProgressBar

    // Multi-select floating bar
    private lateinit var multiSelectBar: LinearLayout
    private lateinit var btnMultiPlayNext: Button
    private lateinit var btnMultiAddQueue: Button
    private var selectedTracksForQueue: List<AudioTrack> = emptyList()
    private var isShuffleEnabled: Boolean = true

    // Optional Now-Playing dialog live references
    private var nowPlayingDialog: Dialog? = null
    private var npSeekBar: SeekBar? = null
    private var npElapsed: TextView? = null
    private var npTotal: TextView? = null
    private var npPlayPause: Button? = null
    private var npShuffle: Button? = null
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

    private val btPermLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) {
        updateHeaderStatusStrip()
        if (currentTab == MainTab.DASHBOARD) renderDashboard()
    }

    private val apkPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        if (uri == null) return@registerForActivityResult
        val candidate = LocalApkUpdater.inspectPickedUri(this, uri)
        if (candidate == null) {
            Toast.makeText(this, "Invalid APK file selected", Toast.LENGTH_SHORT).show()
            return@registerForActivityResult
        }
        if (candidate.packageName != packageName) {
            Toast.makeText(this, "APK belongs to ${candidate.packageName}, not HyperIsland", Toast.LENGTH_LONG).show()
            return@registerForActivityResult
        }
        promptInstallCandidate(candidate)
    }

    private var pendingAutoConnect = false

    private val enableBtLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode != RESULT_OK) {
            pendingAutoConnect = false
        }
    }

    private val btStateReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action != BluetoothAdapter.ACTION_STATE_CHANGED) return
            val state = intent.getIntExtra(BluetoothAdapter.EXTRA_STATE, BluetoothAdapter.ERROR)
            if (state == BluetoothAdapter.STATE_ON && pendingAutoConnect) {
                pendingAutoConnect = false
                val targetName = BluetoothSmartManager.getTargetName(this@MainActivity)
                Toast.makeText(
                    this@MainActivity,
                    "Bluetooth ON — Connecting to $targetName...",
                    Toast.LENGTH_SHORT
                ).show()
                BluetoothSmartManager(this@MainActivity).prioritizeTargetHeadphone {
                    startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                }
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        buildUi()
        connectMediaController()
        loadLocalLibrary()
        val btFilter = IntentFilter(BluetoothAdapter.ACTION_STATE_CHANGED)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(btStateReceiver, btFilter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(btStateReceiver, btFilter)
        }
    }

    override fun onResume() {
        super.onResume()
        SleepTimerManager.addListener(this)
        updateTimerBadge()
        if (allTracks.isEmpty() && LocalMusicRepository.hasAudioPermission(this)) {
            loadLocalLibrary()
        }
        updateHeaderStatusStrip()
        if (currentTab == MainTab.DASHBOARD) renderDashboard()
        refreshTabVisibility()
        mainHandler.post(progressUpdater)
    }

    override fun onPause() {
        super.onPause()
        SleepTimerManager.removeListener(this)
        mainHandler.removeCallbacks(progressUpdater)
    }

    override fun onDestroy() {
        try {
            unregisterReceiver(btStateReceiver)
        } catch (_: Exception) {}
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
        trackAdapter.submitList(displayedTracks)
        updateIndexBarVisibility()
    }

    private fun updateIndexBarVisibility() {
        val showIndex = currentTab == MainTab.SONGS &&
            searchQuery.isBlank() &&
            displayedTracks.size >= 15 &&
            sortOrder == TrackSortOrder.TITLE_ASC &&
            openedPlaylist == null
        alphabetIndexBar.visibility = if (showIndex) View.VISIBLE else View.GONE
        if (!showIndex) tvIndexBubble.visibility = View.GONE
    }

    private fun scrollToIndexLetter(letter: Char) {
        if (displayedTracks.isEmpty()) return
        val target = letter.uppercaseChar()
        var pos = displayedTracks.indexOfFirst {
            LocalMusicRepository.indexBucketChar(it.title) == target
        }
        if (pos < 0) {
            pos = if (target == '#') {
                0
            } else {
                val nextIdx = displayedTracks.indexOfFirst {
                    val ch = LocalMusicRepository.indexBucketChar(it.title)
                    ch != '#' && ch >= target
                }
                if (nextIdx >= 0) nextIdx else displayedTracks.lastIndex
            }
        }
        (recyclerTracks.layoutManager as? LinearLayoutManager)?.scrollToPositionWithOffset(pos, 0)
    }

    private fun playQueue(tracks: List<AudioTrack>, startIndex: Int) {
        val controller = mediaController
        if (controller == null) {
            Toast.makeText(this, "Player service starting… tap again", Toast.LENGTH_SHORT).show()
            return
        }
        controller.shuffleModeEnabled = false
        val items = tracks.map { it.toMediaItem() }
        controller.setMediaItems(items, startIndex, 0L)
        controller.prepare()
        controller.play()
        syncShuffleButtons()
    }

    private fun toggleShuffleMode() {
        val controller = mediaController ?: return
        isShuffleEnabled = !isShuffleEnabled
        controller.shuffleModeEnabled = false

        val currentIdx = controller.currentMediaItemIndex
        val total = controller.mediaItemCount
        if (currentIdx >= 0 && currentIdx + 1 < total) {
            val upcomingStart = currentIdx + 1
            if (isShuffleEnabled) {
                val upcoming = (upcomingStart until total).map { controller.getMediaItemAt(it) }
                    .shuffled(kotlin.random.Random)
                controller.removeMediaItems(upcomingStart, total)
                controller.addMediaItems(upcoming)
            } else {
                val currentMediaId = controller.currentMediaItem?.mediaId
                val baseList = if (displayedTracks.isNotEmpty()) displayedTracks else allTracks
                val currentPos = baseList.indexOfFirst { it.id.toString() == currentMediaId }
                val orderedUpcoming = if (currentPos >= 0) {
                    (baseList.drop(currentPos + 1) + baseList.take(currentPos)).map { it.toMediaItem() }
                } else {
                    baseList.filter { it.id.toString() != currentMediaId }.map { it.toMediaItem() }
                }
                controller.removeMediaItems(upcomingStart, total)
                if (orderedUpcoming.isNotEmpty()) {
                    controller.addMediaItems(orderedUpcoming)
                }
            }
        }
        syncShuffleButtons()
        Toast.makeText(this, if (isShuffleEnabled) "Shuffle On" else "Shuffle Off", Toast.LENGTH_SHORT).show()
    }

    private fun syncShuffleButtons() {
        if (::btnMiniShuffle.isInitialized) {
            (btnMiniShuffle.background as? GradientDrawable)?.setColor(
                Color.parseColor(if (isShuffleEnabled) "#D63649" else "#242429")
            )
            btnMiniShuffle.setTextColor(Color.WHITE)
        }
        npShuffle?.let { btn ->
            (btn.background as? GradientDrawable)?.setColor(
                Color.parseColor(if (isShuffleEnabled) "#D63649" else "#242429")
            )
            btn.setTextColor(Color.WHITE)
        }
    }

    private fun playNextTracks(tracks: List<AudioTrack>) {
        if (tracks.isEmpty()) return
        val controller = mediaController
        if (controller == null) {
            Toast.makeText(this, "Player service starting… tap again", Toast.LENGTH_SHORT).show()
            return
        }
        if (controller.mediaItemCount == 0) {
            playQueue(tracks, 0)
            return
        }
        for (track in tracks.asReversed()) {
            AudioPlayerService.playNext(track.toMediaItem())
        }
        val msg = if (tracks.size == 1) "Playing next: ${tracks[0].title}" else "Playing next: ${tracks.size} songs"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun addToQueueTracks(tracks: List<AudioTrack>) {
        if (tracks.isEmpty()) return
        val controller = mediaController
        if (controller == null) {
            Toast.makeText(this, "Player service starting… tap again", Toast.LENGTH_SHORT).show()
            return
        }
        if (controller.mediaItemCount == 0) {
            playQueue(tracks, 0)
            return
        }
        for (track in tracks) {
            AudioPlayerService.addToQueue(track.toMediaItem())
        }
        val msg = if (tracks.size == 1) "Added to queue: ${tracks[0].title}" else "Added ${tracks.size} songs to queue"
        Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
    }

    private fun showTrackMenuDialog(track: AudioTrack) {
        val pl = openedPlaylist
        val playlistAction = if (pl != null) "Remove from Playlist" else "Add to Playlist"
        val options = arrayOf("Play Next", "Add to Queue", playlistAction)
        AlertDialog.Builder(this)
            .setTitle(track.title)
            .setItems(options) { _, which ->
                when (which) {
                    0 -> playNextTracks(listOf(track))
                    1 -> addToQueueTracks(listOf(track))
                    2 -> {
                        if (pl != null) {
                            PlaylistRepository.removeTrackFromPlaylist(this, pl.id, track.id)
                            openedPlaylist = PlaylistRepository.getAllPlaylists(this).firstOrNull { it.id == pl.id }
                            applyFilterAndSort()
                        } else {
                            showAddToPlaylistDialog(track)
                        }
                    }
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showQueueBottomSheet() {
        val controller = mediaController
        if (controller == null || controller.mediaItemCount == 0) {
            Toast.makeText(this, "Queue is empty", Toast.LENGTH_SHORT).show()
            return
        }

        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0A0D"))
            setPadding(dp(16), dp(20), dp(16), dp(16))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        val tvHeader = TextView(this).apply {
            text = "Up Next Queue (${controller.mediaItemCount})"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        val btnClose = createFlatBtn("✕", "#232733") { dialog.dismiss() }
        topBar.addView(tvHeader)
        topBar.addView(btnClose)
        root.addView(topBar)

        val listContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val scroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            addView(listContainer)
        }
        root.addView(scroll)

        fun renderQueueItems() {
            listContainer.removeAllViews()
            val curIdx = controller.currentMediaItemIndex
            val total = controller.mediaItemCount
            tvHeader.text = "Up Next Queue ($total)"

            val userCount = AudioPlayerService.upNextUserQueueCount.coerceAtMost((total - curIdx - 1).coerceAtLeast(0))
            val userEndIdx = curIdx + userCount

            fun addSectionHeader(title: String, showClear: Boolean = false) {
                val headerRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    setPadding(dp(2), dp(10), dp(2), dp(6))
                }
                headerRow.addView(TextView(this).apply {
                    text = title
                    setTextColor(Color.parseColor("#D63649"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    typeface = Typeface.DEFAULT_BOLD
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                })
                if (showClear) {
                    headerRow.addView(createFlatBtn("Clear", "#222228") {
                        AudioPlayerService.clearUserQueue()
                        listContainer.postDelayed({ renderQueueItems() }, 80L)
                    })
                }
                listContainer.addView(headerRow)
            }

            for (i in 0 until total) {
                if (i < curIdx) continue
                if (userCount > 0 && i == curIdx + 1) {
                    addSectionHeader("Queued by You ($userCount)", showClear = true)
                } else if (i == userEndIdx + 1) {
                    addSectionHeader(if (isShuffleEnabled) "Up Next (Shuffled)" else "Up Next")
                }
                val item = controller.getMediaItemAt(i)
                val title = item.mediaMetadata.title?.toString() ?: "Unknown Track"
                val artist = item.mediaMetadata.artist?.toString() ?: "Unknown Artist"
                val isCurrent = (i == curIdx)

                val row = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(12).toFloat()
                        setColor(Color.parseColor(if (isCurrent) "#2A1419" else "#16161A"))
                    }
                    setPadding(dp(12), dp(10), dp(8), dp(10))
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) }
                }

                val textCol = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                    setOnClickListener {
                        controller.seekTo(i, 0L)
                        controller.play()
                        renderQueueItems()
                    }
                }
                val tvTitle = TextView(this).apply {
                    text = if (isCurrent) "▶ $title" else title
                    setTextColor(if (isCurrent) Color.parseColor("#D63649") else Color.WHITE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                }
                val tvSub = TextView(this).apply {
                    text = if (isCurrent) "Now Playing • $artist" else artist
                    setTextColor(Color.parseColor("#9CA3AF"))
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    maxLines = 1
                }
                textCol.addView(tvTitle)
                textCol.addView(tvSub)
                row.addView(textCol)

                if (!isCurrent) {
                    if (i > curIdx + 1) {
                        val btnUp = createFlatBtn("↑", "#252936") {
                            controller.moveMediaItem(i, i - 1)
                            renderQueueItems()
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginStart = dp(4) }
                        }
                        row.addView(btnUp)
                    }
                    if (i < total - 1) {
                        val btnDown = createFlatBtn("↓", "#252936") {
                            controller.moveMediaItem(i, i + 1)
                            renderQueueItems()
                        }.apply {
                            layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginStart = dp(4) }
                        }
                        row.addView(btnDown)
                    }
                    val btnRemove = createFlatBtn("✕", "#7F1D1D") {
                        controller.removeMediaItem(i)
                        renderQueueItems()
                    }.apply {
                        layoutParams = LinearLayout.LayoutParams(dp(34), dp(34)).apply { marginStart = dp(4) }
                    }
                    row.addView(btnRemove)
                }

                listContainer.addView(row)
            }
        }

        renderQueueItems()
        dialog.setContentView(root)
        dialog.show()
    }

    private fun showEqualizerBottomSheet() {
        val dialog = Dialog(this, android.R.style.Theme_Black_NoTitleBar_Fullscreen)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.parseColor("#0A0A0D"))
            setPadding(dp(18), dp(22), dp(18), dp(18))
        }

        val topBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        topBar.addView(TextView(this).apply {
            text = "Equalizer"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        val btnMaster = createFlatBtn(
            if (EqualizerManager.isEnabled(this)) "ON" else "OFF",
            if (EqualizerManager.isEnabled(this)) "#D63649" else "#242429"
        ) { }
        btnMaster.setOnClickListener {
            val next = !EqualizerManager.isEnabled(this)
            EqualizerManager.setEnabled(this, next)
            btnMaster.text = if (next) "ON" else "OFF"
            btnMaster.background = roundedBg(if (next) "#D63649" else "#242429", 10)
        }
        topBar.addView(btnMaster)
        topBar.addView(createFlatBtn("✕", "#242429") { dialog.dismiss() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(8) }
        })
        root.addView(topBar)

        // Horizontal Preset Chips
        val presetScroll = android.widget.HorizontalScrollView(this).apply {
            isHorizontalScrollBarEnabled = false
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        val presetRow = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val presetButtons = mutableMapOf<String, Button>()
        val bandLabels = listOf("60Hz", "230Hz", "910Hz", "3.6kHz", "14kHz")
        val (minMb, maxMb) = EqualizerManager.getBandRangeMb()
        val spanMb = (maxMb - minMb).coerceAtLeast(100)
        val bandSeekBars = mutableListOf<SeekBar>()
        val bandDbViews = mutableListOf<TextView>()

        fun refreshPresetChips() {
            val cur = EqualizerManager.getPreset(this)
            presetButtons.forEach { (name, btn) ->
                btn.background = roundedBg(if (name == cur) "#D63649" else "#16161A", 14)
            }
        }

        fun refreshBandSliders() {
            for (i in 0 until 5) {
                val lv = EqualizerManager.getBandLevelMb(this, i)
                bandSeekBars.getOrNull(i)?.progress = (lv - minMb).coerceIn(0, spanMb)
                bandDbViews.getOrNull(i)?.text = "${lv / 100} dB"
            }
        }

        for (preset in EqualizerManager.PRESETS) {
            val chip = createFlatBtn(preset, "#16161A") {
                EqualizerManager.applyPreset(this, preset)
                refreshPresetChips()
                refreshBandSliders()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
            }
            presetButtons[preset] = chip
            presetRow.addView(chip)
        }
        presetScroll.addView(presetRow)
        root.addView(presetScroll)
        refreshPresetChips()

        // 5-Band Sliders Card
        val bandsCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#16161A", 14)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(14) }
        }
        for (i in 0 until 5) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = if (i < 4) dp(10) else 0 }
            }
            val tvFreq = TextView(this).apply {
                text = bandLabels[i]
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(dp(52), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val tvDb = TextView(this).apply {
                setTextColor(Color.parseColor("#D63649"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                gravity = Gravity.END
                layoutParams = LinearLayout.LayoutParams(dp(48), LinearLayout.LayoutParams.WRAP_CONTENT)
            }
            val sb = SeekBar(this).apply {
                max = spanMb
                progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#D63649"))
                thumbTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#D63649"))
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            val lv = minMb + progress
                            EqualizerManager.setBandLevelMb(this@MainActivity, i, lv)
                            tvDb.text = "${lv / 100} dB"
                            refreshPresetChips()
                        }
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            }
            bandSeekBars.add(sb)
            bandDbViews.add(tvDb)
            row.addView(tvFreq)
            row.addView(sb)
            row.addView(tvDb)
            bandsCard.addView(row)
        }
        refreshBandSliders()
        root.addView(bandsCard)

        // Bass Boost & Virtualizer Card
        val fxCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#16161A", 14)
            setPadding(dp(14), dp(14), dp(14), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        fun addFxSlider(label: String, initialPct: Int, onChange: (Int) -> Unit) {
            val hdr = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }
            hdr.addView(TextView(this).apply {
                text = label
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            })
            val tvPct = TextView(this).apply {
                text = "$initialPct%"
                setTextColor(Color.parseColor("#D63649"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            }
            hdr.addView(tvPct)
            fxCard.addView(hdr)
            fxCard.addView(SeekBar(this).apply {
                max = 100
                progress = initialPct
                progressTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#D63649"))
                thumbTintList = android.content.res.ColorStateList.valueOf(Color.parseColor("#D63649"))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                    override fun onProgressChanged(seekBar: SeekBar?, progress: Int, fromUser: Boolean) {
                        if (fromUser) {
                            tvPct.text = "$progress%"
                            onChange(progress)
                        }
                    }
                    override fun onStartTrackingTouch(seekBar: SeekBar?) {}
                    override fun onStopTrackingTouch(seekBar: SeekBar?) {}
                })
            })
        }
        addFxSlider("Bass Boost", EqualizerManager.getBassPercent(this)) {
            EqualizerManager.setBassPercent(this, it)
        }
        addFxSlider("Soundstage / Virtualizer", EqualizerManager.getVirtualizerPercent(this)) {
            EqualizerManager.setVirtualizerPercent(this, it)
        }
        root.addView(fxCard)

        root.addView(createFlatBtn("Open System EQ", "#242429") {
            dialog.dismiss()
            openSystemEqualizer()
        })

        dialog.setContentView(root)
        dialog.show()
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
            @Suppress("DEPRECATION")
            startActivityForResult(intent, 1001)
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
                if (currentTab == MainTab.PLAYLISTS) renderPlaylistsList()
            }
            .show()
    }

    private fun hasBluetoothPermissions(): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) ==
                PackageManager.PERMISSION_GRANTED &&
                ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
    }

    private fun requestBluetoothPermissions() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val perms = listOf(
                Manifest.permission.BLUETOOTH_CONNECT,
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.POST_NOTIFICATIONS
            ).filter {
                ContextCompat.checkSelfPermission(this, it) != PackageManager.PERMISSION_GRANTED
            }.toTypedArray()
            if (perms.isNotEmpty()) {
                btPermLauncher.launch(perms)
            } else {
                Toast.makeText(this, "Bluetooth permissions already granted", Toast.LENGTH_SHORT).show()
            }
        }
    }

    private fun updateHeaderStatusStrip() {
        val media = if (MediaTokenListener.isEnabled(this)) "🟢" else "🟠"
        val audio = if (LocalMusicRepository.hasAudioPermission(this)) "🟢" else "🟠"
        val bt = if (hasBluetoothPermissions()) "🟢" else "🟠"
        tvHeaderStatus.text = "Offline  •  $media Media  $audio Audio  $bt BT"
    }

    private fun checkDownloadsForUpdate() {
        val candidate = LocalApkUpdater.scanDownloadsForUpdate(this)
        if (candidate != null) {
            promptInstallCandidate(candidate)
        } else {
            AlertDialog.Builder(this)
                .setTitle("No Newer APK in Downloads")
                .setMessage("No newer HyperIsland APK was found in your Downloads folder.\n\nYou can also browse and pick a downloaded APK file directly.")
                .setPositiveButton("Browse APK File") { _, _ ->
                    apkPickerLauncher.launch(arrayOf("application/vnd.android.package-archive"))
                }
                .setNegativeButton("Close", null)
                .show()
        }
    }

    private fun promptInstallCandidate(candidate: LocalApkUpdater.ApkCandidate) {
        val (curCode, curName) = LocalApkUpdater.getCurrentVersionInfo(this)
        val statusMsg = if (candidate.versionCode > curCode) {
            "New update found!\n\nInstalled: v$curName (Build $curCode)\nFound: v${candidate.versionName} (Build ${candidate.versionCode})"
        } else {
            "APK inspected:\n\nInstalled: v$curName (Build $curCode)\nSelected: v${candidate.versionName} (Build ${candidate.versionCode})"
        }
        AlertDialog.Builder(this)
            .setTitle("Local APK Update")
            .setMessage(statusMsg)
            .setPositiveButton("Install APK") { _, _ ->
                if (!LocalApkUpdater.launchInstaller(this, candidate.file)) {
                    Toast.makeText(this, "Allow 'Install unknown apps' first", Toast.LENGTH_SHORT).show()
                    startActivity(
                        Intent(
                            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:$packageName")
                        )
                    )
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun showEditMacDialog() {
        val container = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(12), dp(20), dp(4))
        }
        val etName = EditText(this).apply {
            hint = "Headset Name (e.g. CMF Buds)"
            setText(BluetoothSmartManager.getTargetName(this@MainActivity))
            setSingleLine(true)
        }
        val etMac = EditText(this).apply {
            hint = "MAC Address (e.g. 3C:B0:ED:BE:FE:42)"
            setText(BluetoothSmartManager.getTargetMac(this@MainActivity))
            setSingleLine(true)
        }
        container.addView(etName)
        container.addView(etMac)

        AlertDialog.Builder(this)
            .setTitle("Priority Bluetooth Headset")
            .setView(container)
            .setPositiveButton("Save") { _, _ ->
                val mac = etMac.text.toString().trim()
                val name = etName.text.toString().trim()
                if (mac.isNotEmpty()) {
                    BluetoothSmartManager.setTargetDevice(this, mac, name)
                    renderDashboard()
                    Toast.makeText(this, "Saved $name ($mac)", Toast.LENGTH_SHORT).show()
                }
            }
            .setNegativeButton("Cancel", null)
            .show()
    }

    @SuppressLint("MissingPermission")
    private fun showPairedDevicePicker() {
        if (!hasBluetoothPermissions()) {
            requestBluetoothPermissions()
            return
        }
        val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
        val bonded = try {
            btManager?.adapter?.bondedDevices?.toList().orEmpty()
        } catch (_: SecurityException) {
            emptyList()
        }
        if (bonded.isEmpty()) {
            Toast.makeText(this, "No paired Bluetooth devices found", Toast.LENGTH_SHORT).show()
            return
        }
        val labels = bonded.map { "${it.name ?: "Unknown"} (${it.address})" }.toTypedArray()
        AlertDialog.Builder(this)
            .setTitle("Pick Priority Headset")
            .setItems(labels) { _, which ->
                val dev = bonded[which]
                BluetoothSmartManager.setTargetDevice(
                    this,
                    dev.address,
                    dev.name ?: BluetoothSmartManager.DEFAULT_TARGET_NAME
                )
                renderDashboard()
            }
            .show()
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
        val btnShuffle = createRoundBtn("🔀", if (isShuffleEnabled) "#D63649" else "#222228", Color.WHITE) {
            toggleShuffleMode()
        }
        npShuffle = btnShuffle
        val btnPrev = createRoundBtn("⏮", "#222228") { controller.seekToPreviousMediaItem() }
        val btnPlayPause = createRoundBtn("▶", "#D63649", Color.WHITE) {
            if (controller.isPlaying) controller.pause() else controller.play()
        }
        npPlayPause = btnPlayPause
        val btnNext = createRoundBtn("⏭", "#232733") { controller.seekToNextMediaItem() }
        val btnRepeat = createRoundBtn("🔁", "#232733") {
            val nextMode = when (controller.repeatMode) {
                Player.REPEAT_MODE_OFF -> Player.REPEAT_MODE_ALL
                Player.REPEAT_MODE_ALL -> Player.REPEAT_MODE_ONE
                else -> Player.REPEAT_MODE_OFF
            }
            controller.repeatMode = nextMode
            val msg = when (nextMode) {
                Player.REPEAT_MODE_ALL -> "Repeat All"
                Player.REPEAT_MODE_ONE -> "Repeat One"
                else -> "Repeat Off"
            }
            Toast.makeText(this, msg, Toast.LENGTH_SHORT).show()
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
        val btnEq = createFlatBtn("🎛 Equalizer", "#242429") { showEqualizerBottomSheet() }
        val btnSleep = createFlatBtn("⏱ Sleep Timer", "#232733") { showSleepTimerDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) }
        }
        val btnQueue = createFlatBtn("📋 Queue", "#232733") { showQueueBottomSheet() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(10) }
        }
        bottomTools.addView(btnEq)
        bottomTools.addView(btnSleep)
        bottomTools.addView(btnQueue)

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
            text = "Cadence"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
            typeface = Typeface.DEFAULT_BOLD
        })
        tvHeaderStatus = TextView(this).apply {
            text = "Offline  •  Checking status…"
            setTextColor(Color.parseColor("#38BDF8"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            setOnClickListener {
                currentTab = MainTab.DASHBOARD
                openedPlaylist = null
                renderDashboard()
                refreshTabVisibility()
            }
        }
        titleCol.addView(tvHeaderStatus)

        val btnEq = createFlatBtn("🎛 EQ", "#16161A") { showEqualizerBottomSheet() }
        btnTimerHeader = createFlatBtn("⏱ Timer", "#1E222B") { showSleepTimerDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { marginStart = dp(6) }
        }

        header.addView(titleCol)
        header.addView(btnEq)
        header.addView(btnTimerHeader)
        root.addView(header)

        // Tabs Row
        val tabsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, 0, 0, dp(10))
        }
        btnTabSongs = createFlatBtn("Songs", "#2563EB") {
            currentTab = MainTab.SONGS
            openedPlaylist = null
            applyFilterAndSort()
            refreshTabVisibility()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        }
        btnTabPlaylists = createFlatBtn("Playlists", "#1E222B") {
            currentTab = MainTab.PLAYLISTS
            openedPlaylist = null
            renderPlaylistsList()
            refreshTabVisibility()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        }
        btnTabDashboard = createFlatBtn("Dashboard", "#1E222B") {
            currentTab = MainTab.DASHBOARD
            openedPlaylist = null
            renderDashboard()
            refreshTabVisibility()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        }
        tabsRow.addView(btnTabSongs)
        tabsRow.addView(btnTabPlaylists)
        tabsRow.addView(btnTabDashboard)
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

        // Playlist Detail Actions Row (Play All / Shuffle / Back)
        playlistDetailActionsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(10))
            visibility = View.GONE
        }
        val btnPlaylistBack = createFlatBtn("◀ Back", "#1E222B") {
            openedPlaylist = null
            applyFilterAndSort()
            refreshTabVisibility()
        }
        val btnPlaylistPlayAll = createFlatBtn("▶ Play All", "#2563EB") {
            openedPlaylist?.let { playPlaylist(it, shuffle = false) }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
        }
        val btnPlaylistShuffle = createFlatBtn("🔀 Shuffle", "#10B981", Color.BLACK) {
            openedPlaylist?.let { playPlaylist(it, shuffle = true) }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
        }
        playlistDetailActionsRow.addView(btnPlaylistBack)
        playlistDetailActionsRow.addView(btnPlaylistPlayAll)
        playlistDetailActionsRow.addView(btnPlaylistShuffle)
        root.addView(playlistDetailActionsRow)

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
            onTrackClick = { pos, track ->
                val queue = if (isShuffleEnabled) {
                    val others = displayedTracks.filter { it.id != track.id }.shuffled(kotlin.random.Random)
                    listOf(track) + others
                } else {
                    displayedTracks
                }
                val startIndex = if (isShuffleEnabled) 0 else pos
                playQueue(queue, startIndex)
            },
            onMenuClick = { track -> showTrackMenuDialog(track) },
            onSelectionChanged = { selected ->
                selectedTracksForQueue = selected
                if (::multiSelectBar.isInitialized) {
                    if (selected.isEmpty()) {
                        multiSelectBar.visibility = View.GONE
                    } else {
                        multiSelectBar.visibility = View.VISIBLE
                        btnMultiPlayNext.text = "Play Next (${selected.size})"
                        btnMultiAddQueue.text = "Add to Queue (${selected.size})"
                    }
                }
            }
        )
        recyclerTracks = RecyclerView(this).apply {
            layoutManager = LinearLayoutManager(this@MainActivity)
            adapter = trackAdapter
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            addOnScrollListener(object : RecyclerView.OnScrollListener() {
                override fun onScrolled(rv: RecyclerView, dx: Int, dy: Int) {
                    val lm = rv.layoutManager as? LinearLayoutManager ?: return
                    val firstPos = lm.findFirstVisibleItemPosition()
                    if (firstPos in displayedTracks.indices) {
                        alphabetIndexBar.setActiveLetter(
                            LocalMusicRepository.indexBucketChar(displayedTracks[firstPos].title)
                        )
                    }
                }
            })
        }

        tvIndexBubble = TextView(this).apply {
            setTextColor(Color.BLACK)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 22f)
            typeface = Typeface.DEFAULT_BOLD
            gravity = Gravity.CENTER
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.OVAL
                setColor(Color.parseColor("#38BDF8"))
            }
            elevation = dp(6).toFloat()
            layoutParams = FrameLayout.LayoutParams(dp(52), dp(52)).apply {
                gravity = Gravity.END or Gravity.TOP
                marginEnd = dp(34)
            }
        }

        alphabetIndexBar = AlphabetIndexBar(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                dp(26),
                LinearLayout.LayoutParams.MATCH_PARENT
            ).apply {
                topMargin = dp(4)
                bottomMargin = dp(4)
            }
            onLetterSelected = { letter, touchY ->
                scrollToIndexLetter(letter)
                tvIndexBubble.text = letter.toString()
                tvIndexBubble.visibility = View.VISIBLE
                val maxY = (tracksFrame.height - dp(52)).coerceAtLeast(0).toFloat()
                tvIndexBubble.translationY = (touchY - dp(26)).coerceIn(0f, maxY)
            }
            onDragEnded = {
                tvIndexBubble.visibility = View.GONE
            }
        }

        val songsRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            layoutParams = FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT,
                FrameLayout.LayoutParams.MATCH_PARENT
            )
            recyclerTracks.layoutParams = LinearLayout.LayoutParams(
                0,
                LinearLayout.LayoutParams.MATCH_PARENT,
                1f
            )
            addView(recyclerTracks)
            addView(alphabetIndexBar)
        }

        tracksFrame = FrameLayout(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            addView(songsRow)
            addView(tvIndexBubble)
        }
        root.addView(tracksFrame)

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

        // Dashboard Container
        dashboardContainer = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        dashboardScroll = ScrollView(this).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                0,
                1f
            )
            visibility = View.GONE
            addView(dashboardContainer)
        }
        root.addView(dashboardScroll)

        // Floating Multi-Select Queue Bar
        multiSelectBar = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            visibility = View.GONE
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(14).toFloat()
                setColor(Color.parseColor("#1E293B"))
            }
            setPadding(dp(10), dp(8), dp(10), dp(8))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(8) }
        }
        btnMultiPlayNext = createFlatBtn("Play Next (0)", "#38BDF8", Color.BLACK) {
            playNextTracks(selectedTracksForQueue)
            trackAdapter.exitMultiSelect()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
        }
        btnMultiAddQueue = createFlatBtn("Add to Queue (0)", "#10B981", Color.BLACK) {
            addToQueueTracks(selectedTracksForQueue)
            trackAdapter.exitMultiSelect()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, dp(38), 1f).apply { marginEnd = dp(6) }
        }
        val btnMultiCancel = createFlatBtn("✕", "#334155") {
            trackAdapter.exitMultiSelect()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(38), dp(38))
        }
        multiSelectBar.addView(btnMultiPlayNext)
        multiSelectBar.addView(btnMultiAddQueue)
        multiSelectBar.addView(btnMultiCancel)
        root.addView(multiSelectBar)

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
        btnMiniPlayPause = createFlatBtn("▶", "#D63649", Color.WHITE) {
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

        btnMiniShuffle = createFlatBtn("🔀", "#D63649", Color.WHITE) {
            toggleShuffleMode()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginEnd = dp(4) }
        }
        val btnMiniQueue = createFlatBtn("☰", "#252936") {
            showQueueBottomSheet()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(dp(36), dp(36)).apply { marginStart = dp(4) }
        }

        miniRow.addView(miniTextCol)
        miniRow.addView(btnMiniShuffle)
        miniRow.addView(btnMiniPrev)
        miniRow.addView(btnMiniPlayPause)
        miniRow.addView(btnMiniNext)
        miniRow.addView(btnMiniQueue)

        miniProgress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(3)
            ).apply { topMargin = dp(8) }
        }

        miniPlayerCard.addView(miniRow)
        miniPlayerCard.addView(miniProgress)
        root.addView(miniPlayerCard)

        ViewCompat.setOnApplyWindowInsetsListener(root) { v, insets ->
            val topBars = insets.getInsets(
                WindowInsetsCompat.Type.statusBars() or WindowInsetsCompat.Type.displayCutout()
            )
            val navBars = insets.getInsets(WindowInsetsCompat.Type.navigationBars())
            v.setPadding(
                v.paddingLeft,
                topBars.top + dp(12),
                v.paddingRight,
                navBars.bottom + dp(8)
            )
            insets
        }
        setContentView(root)
        ViewCompat.requestApplyInsets(root)
        refreshTabVisibility()
    }

    private fun refreshTabVisibility() {
        val hasAudio = LocalMusicRepository.hasAudioPermission(this)
        btnGrantAudio.visibility = if (currentTab == MainTab.SONGS && !hasAudio) View.VISIBLE else View.GONE

        val inPlaylistDetail = currentTab == MainTab.PLAYLISTS && openedPlaylist != null
        val showTracksList = currentTab == MainTab.SONGS || inPlaylistDetail

        songsControlsRow.visibility = if (showTracksList && hasAudio) View.VISIBLE else View.GONE
        playlistDetailActionsRow.visibility = if (inPlaylistDetail) View.VISIBLE else View.GONE
        tracksFrame.visibility = if (showTracksList) View.VISIBLE else View.GONE
        updateIndexBarVisibility()
        playlistsScroll.visibility = if (currentTab == MainTab.PLAYLISTS && !inPlaylistDetail) View.VISIBLE else View.GONE
        dashboardScroll.visibility = if (currentTab == MainTab.DASHBOARD) View.VISIBLE else View.GONE

        btnTabSongs.background = roundedBg(if (currentTab == MainTab.SONGS) "#D63649" else "#16161A", 12)
        btnTabPlaylists.background = roundedBg(if (currentTab == MainTab.PLAYLISTS) "#D63649" else "#16161A", 12)
        btnTabDashboard.background = roundedBg(if (currentTab == MainTab.DASHBOARD) "#D63649" else "#16161A", 12)
    }

    private fun renderDashboard() {
        dashboardContainer.removeAllViews()
        updateHeaderStatusStrip()

        fun addSectionTitle(title: String) {
            dashboardContainer.addView(TextView(this).apply {
                text = title
                setTextColor(Color.parseColor("#A5F3FC"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                setPadding(dp(2), dp(8), dp(2), dp(8))
            })
        }

        fun addPermissionRow(name: String, subtitle: String, granted: Boolean, onTap: () -> Unit) {
            val card = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = roundedBg("#1B1E26", 14)
                setPadding(dp(14), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(8) }
                setOnClickListener { onTap() }
            }
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            col.addView(TextView(this).apply {
                text = name
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
                typeface = Typeface.DEFAULT_BOLD
            })
            col.addView(TextView(this).apply {
                text = subtitle
                setTextColor(Color.parseColor("#9CA3AF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
            val badge = TextView(this).apply {
                text = if (granted) "🟢 Granted" else "🟠 Missing"
                setTextColor(if (granted) Color.parseColor("#34D399") else Color.parseColor("#FBBF24"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                typeface = Typeface.DEFAULT_BOLD
            }
            card.addView(col)
            card.addView(badge)
            dashboardContainer.addView(card)
        }

        addSectionTitle("HYPEROS PERMISSION DASHBOARD")

        addPermissionRow(
            "Media / Notification Access",
            "Controls Spotify, Mi Music, Volume-0 & BT guard",
            MediaTokenListener.isEnabled(this)
        ) {
            startActivity(Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS))
        }

        addPermissionRow(
            "Audio Storage Access",
            "Scans offline local songs via MediaStore",
            LocalMusicRepository.hasAudioPermission(this)
        ) {
            audioPermLauncher.launch(LocalMusicRepository.requiredAudioPermission())
        }

        addPermissionRow(
            "Bluetooth Connect & Scan",
            "Auto-connects CMF Buds & reads local SoC",
            hasBluetoothPermissions()
        ) {
            requestBluetoothPermissions()
        }

        addPermissionRow(
            "Bottom Card Overlay",
            "Displays bottom-only Bluetooth & unmute pills",
            Settings.canDrawOverlays(this)
        ) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:$packageName")
                )
            )
        }

        addPermissionRow(
            "Install Local APKs",
            "Allows updating app from local APK file",
            LocalApkUpdater.canInstallPackages(this)
        ) {
            startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:$packageName")
                )
            )
        }

        // Priority Bluetooth Headset Card
        addSectionTitle("PRIORITY BLUETOOTH HEADSET")
        val btCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#1B1E26", 14)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(10) }
        }
        btCard.addView(TextView(this).apply {
            text = "🎧  ${BluetoothSmartManager.getTargetName(this@MainActivity)}"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            typeface = Typeface.DEFAULT_BOLD
        })
        btCard.addView(TextView(this).apply {
            text = "Priority MAC: ${BluetoothSmartManager.getTargetMac(this@MainActivity)}"
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, dp(10))
        })
        val btBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        btBtnRow.addView(createFlatBtn("Edit MAC", "#2A2F3D") { showEditMacDialog() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        btBtnRow.addView(createFlatBtn("Pick Paired", "#2A2F3D") { showPairedDevicePicker() }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        })
        btBtnRow.addView(createFlatBtn("Connect", "#2563EB") {
            if (!hasBluetoothPermissions()) {
                requestBluetoothPermissions()
                return@createFlatBtn
            }
            val btManager = getSystemService(Context.BLUETOOTH_SERVICE) as? BluetoothManager
            val adapter = btManager?.adapter
            if (adapter == null) {
                Toast.makeText(this@MainActivity, "Bluetooth unavailable", Toast.LENGTH_SHORT).show()
                return@createFlatBtn
            }
            if (adapter.isEnabled) {
                BluetoothSmartManager(this@MainActivity).prioritizeTargetHeadphone {
                    startActivity(Intent(Settings.ACTION_BLUETOOTH_SETTINGS))
                }
                Toast.makeText(
                    this@MainActivity,
                    "Connecting to ${BluetoothSmartManager.getTargetName(this@MainActivity)}…",
                    Toast.LENGTH_SHORT
                ).show()
            } else {
                pendingAutoConnect = true
                enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            }
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(6)
            }
        })
        btCard.addView(btBtnRow)
        dashboardContainer.addView(btCard)

        // Library Filter Toggle
        addSectionTitle("LIBRARY FILTER")
        val hideJunk = LocalMusicRepository.isHideJunkAudioEnabled(this)
        addPermissionRow(
            "Hide AUD* & Call Recordings",
            "Excludes AUD* voice files, Call/Recordings & clips < 30s",
            hideJunk
        ) {
            LocalMusicRepository.setHideJunkAudioEnabled(this, !hideJunk)
            loadLocalLibrary()
            renderDashboard()
        }

        // Offline Local APK Updater Card
        addSectionTitle("OFFLINE APP UPDATES")
        val (curCode, curName) = LocalApkUpdater.getCurrentVersionInfo(this)
        val updateCard = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            background = roundedBg("#1B1E26", 14)
            setPadding(dp(14), dp(12), dp(14), dp(12))
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(16) }
        }
        updateCard.addView(TextView(this).apply {
            text = "Installed: v$curName (Build $curCode)"
            setTextColor(Color.WHITE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
            typeface = Typeface.DEFAULT_BOLD
        })
        updateCard.addView(TextView(this).apply {
            text = "100% offline — inspects downloaded HyperIsland APKs locally"
            setTextColor(Color.parseColor("#9CA3AF"))
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, dp(2), 0, dp(10))
        })
        val updBtnRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
        }
        updBtnRow.addView(createFlatBtn("Check for Updates", "#10B981", Color.BLACK) {
            checkDownloadsForUpdate()
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
        })
        updBtnRow.addView(createFlatBtn("Browse APK", "#2A2F3D") {
            apkPickerLauncher.launch(arrayOf("application/vnd.android.package-archive"))
        }.apply {
            layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginStart = dp(8)
            }
        })
        updateCard.addView(updBtnRow)
        dashboardContainer.addView(updateCard)
    }

    private fun playPlaylist(playlist: Playlist, shuffle: Boolean) {
        val map = allTracks.associateBy { it.id }
        val tracks = playlist.trackIds.mapNotNull { map[it] }
        if (tracks.isEmpty()) {
            Toast.makeText(this, "Playlist has no playable tracks", Toast.LENGTH_SHORT).show()
            return
        }
        isShuffleEnabled = shuffle
        val queue = if (shuffle) tracks.shuffled(kotlin.random.Random) else tracks
        playQueue(queue, 0)
    }

    private fun formatDurationTotal(totalMs: Long): String {
        val totalSec = (totalMs / 1000L).coerceAtLeast(0L)
        val hours = totalSec / 3600L
        val mins = (totalSec % 3600L) / 60L
        val secs = totalSec % 60L
        return if (hours > 0) "${hours}h ${mins}m" else "${mins}m ${secs}s"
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

        // Pinned Smart Playlist: Weekly Heavy Rotation (hidden during Week 0)
        if (HeavyRotationStore.isReadyToDisplay(this)) {
            val heavyIds = HeavyRotationStore.getTopTrackIds(this)
            val heavyTracks = heavyIds.mapNotNull { id -> allTracks.firstOrNull { it.id == id } }
            val heavyCard = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                background = GradientDrawable().apply {
                    shape = GradientDrawable.RECTANGLE
                    cornerRadius = dp(14).toFloat()
                    setColor(Color.parseColor("#2A1419"))
                    setStroke(dp(1), Color.parseColor("#D63649"))
                }
                setPadding(dp(14), dp(12), dp(12), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(12) }
                setOnClickListener {
                    openedPlaylist = UserPlaylist(
                        id = HeavyRotationStore.PLAYLIST_ID,
                        name = HeavyRotationStore.PLAYLIST_TITLE,
                        trackIds = heavyIds
                    )
                    applyFilterAndSort()
                    refreshTabVisibility()
                }
            }
            val heavyInfo = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            heavyInfo.addView(TextView(this).apply {
                text = "🔥 ${HeavyRotationStore.PLAYLIST_TITLE}"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
                typeface = Typeface.DEFAULT_BOLD
            })
            heavyInfo.addView(TextView(this).apply {
                text = "${heavyTracks.size} top tracks (last 7 days)"
                setTextColor(Color.parseColor("#9CA3AF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            })
            heavyCard.addView(heavyInfo)
            if (heavyTracks.isNotEmpty()) {
                heavyCard.addView(createFlatBtn("▶", "#D63649", Color.WHITE) {
                    isShuffleEnabled = false
                    playQueue(heavyTracks, 0)
                })
            }
            playlistsContainer.addView(heavyCard)
        }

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

        val trackMap = allTracks.associateBy { it.id }

        for (pl in playlists) {
            val resolvedTracks = pl.trackIds.mapNotNull { trackMap[it] }
            val totalDurationMs = resolvedTracks.sumOf { it.durationMs }

            val card = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = roundedBg("#1B1E26", 14)
                setPadding(dp(14), dp(12), dp(14), dp(12))
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { bottomMargin = dp(10) }
                setOnClickListener {
                    openedPlaylist = pl
                    applyFilterAndSort()
                    refreshTabVisibility()
                }
            }

            val topRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val info = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            info.addView(TextView(this).apply {
                text = pl.name
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = Typeface.DEFAULT_BOLD
            })
            info.addView(TextView(this).apply {
                text = "${resolvedTracks.size} songs  •  ${formatDurationTotal(totalDurationMs)}"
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

            topRow.addView(info)
            topRow.addView(btnRename)
            topRow.addView(btnDelete)
            card.addView(topRow)

            val actionsRow = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }
            val btnPlayAll = createFlatBtn("▶ Play All", "#2563EB") {
                playPlaylist(pl, shuffle = false)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }
            val btnShuffle = createFlatBtn("🔀 Shuffle", "#10B981", Color.BLACK) {
                playPlaylist(pl, shuffle = true)
            }.apply {
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f).apply {
                    marginStart = dp(8)
                }
            }
            actionsRow.addView(btnPlayAll)
            actionsRow.addView(btnShuffle)
            card.addView(actionsRow)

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
