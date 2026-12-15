package com.custom.hyperisland

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.roundToInt

/**
 * Foreground Media3 MediaSessionService for 100% offline local audio playback.
 *
 * Publishes a standard system MediaSession with a sessionActivity pointing to MainActivity,
 * allowing HyperOS Dynamic Island and the lock screen to display playback controls, track info,
 * and open the app directly when the notch pill is tapped.
 */
@OptIn(UnstableApi::class)
class AudioPlayerService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private lateinit var audioManager: AudioManager
    private var bottomCardManager: BottomCardManager? = null
    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var widgetTickerJob: Job? = null
    private var loggedMediaIdForCurrentPlay: String? = null
    private var lastVolumeZeroToastTime = 0L

    private val noisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                mediaSession?.player?.pause()
            }
        }
    }

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") {
                checkVolumeZeroAndPause()
            }
        }
    }

    private val volumeObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            checkVolumeZeroAndPause()
        }
    }

    override fun onCreate() {
        super.onCreate()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        bottomCardManager = BottomCardManager(this)

        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(volumeReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(volumeReceiver, filter)
        }
        val noisyFilter = IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(noisyReceiver, noisyFilter, Context.RECEIVER_NOT_EXPORTED)
        } else {
            registerReceiver(noisyReceiver, noisyFilter)
        }
        contentResolver.registerContentObserver(
            Settings.System.CONTENT_URI,
            true,
            volumeObserver
        )

        val audioAttributes = AudioAttributes.Builder()
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .setUsage(C.USAGE_MEDIA)
            .build()

        val player = ExoPlayer.Builder(this)
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        currentAudioSessionId = player.audioSessionId
        activePlayer = player
        restorePlaybackState(player)
        if (currentAudioSessionId != C.AUDIO_SESSION_ID_UNSET && currentAudioSessionId != 0) {
            openAudioEffectSession(currentAudioSessionId)
            EqualizerManager.attachToSession(this, currentAudioSessionId)
        }

        player.addListener(object : Player.Listener {
            override fun onAudioSessionIdChanged(audioSessionId: Int) {
                val previous = currentAudioSessionId
                if (previous != C.AUDIO_SESSION_ID_UNSET && previous != 0 && previous != audioSessionId) {
                    closeAudioEffectSession(previous)
                }
                currentAudioSessionId = audioSessionId
                if (audioSessionId != C.AUDIO_SESSION_ID_UNSET && audioSessionId != 0) {
                    openAudioEffectSession(audioSessionId)
                    EqualizerManager.attachToSession(this@AudioPlayerService, audioSessionId)
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    checkVolumeZeroAndPause()
                    startWidgetTicker(player)
                } else {
                    stopWidgetTicker()
                    maybeLogListen(player)
                    savePlaybackState(player)
                }
                syncWidget(player)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) {
                    checkVolumeZeroAndPause()
                }
            }

            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                loggedMediaIdForCurrentPlay = null
                if (SleepTimerManager.stopAfterCurrentSong && reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO) {
                    player.pause()
                    SleepTimerManager.cancel()
                }
                if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                    reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK
                ) {
                    upNextUserQueueCount = (upNextUserQueueCount - 1).coerceAtLeast(0)
                }
                syncWidget(player)
                savePlaybackState(player)
            }

            override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) {
                syncWidget(player)
            }
        })

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val sessionActivityPendingIntent = PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        mediaSession = MediaSession.Builder(this, player)
            .setSessionActivity(sessionActivityPendingIntent)
            .build()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val player = mediaSession?.player
        when (intent?.action) {
            MusicWidgetProvider.ACTION_PLAY_PAUSE -> {
                if (player == null || player.mediaItemCount == 0) {
                    openMainActivity()
                } else if (player.isPlaying) {
                    player.pause()
                } else {
                    player.play()
                }
            }
            MusicWidgetProvider.ACTION_NEXT -> {
                if (player != null && player.hasNextMediaItem()) {
                    player.seekToNextMediaItem()
                }
            }
            MusicWidgetProvider.ACTION_PREV -> {
                if (player != null && player.hasPreviousMediaItem()) {
                    player.seekToPreviousMediaItem()
                }
            }
        }
        return super.onStartCommand(intent, flags, startId)
    }

    private fun syncWidget(player: Player) {
        val meta = player.mediaMetadata
        MusicWidgetProvider.updateAllWidgets(
            context = this,
            title = meta.title?.toString(),
            artist = meta.artist?.toString(),
            isPlaying = player.isPlaying,
            artUri = meta.artworkUri
        )
    }

    private fun openMainActivity() {
        val intent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        startActivity(intent)
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val player = mediaSession?.player
        if (player == null || !player.playWhenReady || player.mediaItemCount == 0) {
            stopSelf()
        }
    }

    private fun isVolumeMutedOrZero(): Boolean {
        if (!::audioManager.isInitialized) return false
        return audioManager.getStreamVolume(AudioManager.STREAM_MUSIC) == 0 ||
            audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
    }

    private fun checkVolumeZeroAndPause() {
        val player = mediaSession?.player ?: return
        if (!isVolumeMutedOrZero()) return
        if (player.playWhenReady || player.isPlaying) {
            player.pause()
            val now = System.currentTimeMillis()
            if (now - lastVolumeZeroToastTime >= 1500) {
                lastVolumeZeroToastTime = now
                bottomCardManager?.showVolumeZeroPill("HyperIsland") {
                    val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    val targetVol = (maxVol * 0.30f).roundToInt().coerceAtLeast(1)
                    audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                    player.play()
                }
            }
        }
    }

    private fun openAudioEffectSession(sessionId: Int) {
        sendBroadcast(Intent(AudioEffect.ACTION_OPEN_AUDIO_EFFECT_CONTROL_SESSION).apply {
            putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
            putExtra(AudioEffect.EXTRA_CONTENT_TYPE, AudioEffect.CONTENT_TYPE_MUSIC)
        })
    }

    private fun closeAudioEffectSession(sessionId: Int) {
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId == 0) return
        sendBroadcast(Intent(AudioEffect.ACTION_CLOSE_AUDIO_EFFECT_CONTROL_SESSION).apply {
            putExtra(AudioEffect.EXTRA_AUDIO_SESSION, sessionId)
            putExtra(AudioEffect.EXTRA_PACKAGE_NAME, packageName)
        })
    }

    private fun startWidgetTicker(player: Player) {
        widgetTickerJob?.cancel()
        widgetTickerJob = serviceScope.launch {
            while (isActive && player.isPlaying) {
                MusicWidgetProvider.updateProgressOnly(
                    this@AudioPlayerService,
                    player.currentPosition,
                    player.duration
                )
                maybeLogListen(player)
                delay(1000L)
            }
        }
    }

    private fun stopWidgetTicker() {
        widgetTickerJob?.cancel()
        widgetTickerJob = null
    }

    private fun maybeLogListen(player: Player) {
        val item = player.currentMediaItem ?: return
        val mediaId = item.mediaId
        if (mediaId.isBlank() || mediaId == loggedMediaIdForCurrentPlay) return
        val pos = player.currentPosition
        val dur = player.duration
        val qualifies = pos >= 30_000L || (dur > 0L && pos > dur / 2L)
        if (qualifies) {
            loggedMediaIdForCurrentPlay = mediaId
            val trackId = mediaId.toLongOrNull() ?: return
            HeavyRotationStore.recordListen(this, trackId)
        }
    }

    override fun onDestroy() {
        stopWidgetTicker()
        serviceScope.cancel()
        mediaSession?.player?.let { savePlaybackState(it) }
        activePlayer = null
        try {
            unregisterReceiver(volumeReceiver)
        } catch (_: Exception) {}
        try {
            unregisterReceiver(noisyReceiver)
        } catch (_: Exception) {}
        try {
            contentResolver.unregisterContentObserver(volumeObserver)
        } catch (_: Exception) {}
        bottomCardManager?.dismiss()
        bottomCardManager = null
        EqualizerManager.release()
        closeAudioEffectSession(currentAudioSessionId)
        currentAudioSessionId = C.AUDIO_SESSION_ID_UNSET
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    private fun savePlaybackState(player: Player) {
        val count = player.mediaItemCount
        if (count == 0) return
        val array = JSONArray()
        for (i in 0 until count) {
            val item = player.getMediaItemAt(i)
            val uri = item.localConfiguration?.uri?.toString() ?: continue
            val meta = item.mediaMetadata
            val obj = JSONObject().apply {
                put("id", item.mediaId)
                put("uri", uri)
                put("title", meta.title?.toString() ?: "Unknown Track")
                put("artist", meta.artist?.toString() ?: "Unknown Artist")
                put("album", meta.albumTitle?.toString() ?: "")
                put("artUri", meta.artworkUri?.toString() ?: "")
            }
            array.put(obj)
        }
        getSharedPreferences(PREFS_PLAYBACK, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_QUEUE, array.toString())
            .putInt(KEY_INDEX, player.currentMediaItemIndex.coerceAtLeast(0))
            .putLong(KEY_POSITION, player.currentPosition.coerceAtLeast(0L))
            .apply()
    }

    private fun restorePlaybackState(player: Player) {
        val prefs = getSharedPreferences(PREFS_PLAYBACK, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_QUEUE, null) ?: return
        try {
            val array = JSONArray(raw)
            if (array.length() == 0) return
            val items = mutableListOf<MediaItem>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val uriStr = obj.optString("uri")
                if (uriStr.isBlank()) continue
                val artStr = obj.optString("artUri")
                val meta = MediaMetadata.Builder()
                    .setTitle(obj.optString("title", "Unknown Track"))
                    .setArtist(obj.optString("artist", "Unknown Artist"))
                    .setAlbumTitle(obj.optString("album", ""))
                    .setArtworkUri(if (artStr.isNotBlank()) Uri.parse(artStr) else null)
                    .build()
                items.add(
                    MediaItem.Builder()
                        .setMediaId(obj.optString("id", ""))
                        .setUri(Uri.parse(uriStr))
                        .setMediaMetadata(meta)
                        .build()
                )
            }
            if (items.isEmpty()) return
            val savedIndex = prefs.getInt(KEY_INDEX, 0).coerceIn(0, items.lastIndex)
            val savedPos = prefs.getLong(KEY_POSITION, 0L).coerceAtLeast(0L)
            player.setMediaItems(items, savedIndex, savedPos)
            player.prepare()
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val PREFS_PLAYBACK = "hyper_island_playback"
        private const val KEY_QUEUE = "saved_queue"
        private const val KEY_INDEX = "saved_index"
        private const val KEY_POSITION = "saved_position"

        @Volatile
        var currentAudioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
            private set

        @Volatile
        private var activePlayer: Player? = null

        @Volatile
        var upNextUserQueueCount: Int = 0
            private set

        private val staticHandler = Handler(Looper.getMainLooper())

        fun resetUserQueueCount() {
            upNextUserQueueCount = 0
        }

        fun playNext(item: MediaItem) {
            staticHandler.post {
                val p = activePlayer ?: return@post
                if (p.mediaItemCount == 0) {
                    p.setMediaItem(item)
                    p.prepare()
                    p.play()
                    upNextUserQueueCount = 0
                } else {
                    val insertIdx = (p.currentMediaItemIndex + 1).coerceAtMost(p.mediaItemCount)
                    p.addMediaItem(insertIdx, item)
                    upNextUserQueueCount++
                }
            }
        }

        fun addToQueue(item: MediaItem) {
            staticHandler.post {
                val p = activePlayer ?: return@post
                if (p.mediaItemCount == 0) {
                    p.setMediaItem(item)
                    p.prepare()
                    p.play()
                    upNextUserQueueCount = 0
                } else {
                    val insertIdx = (p.currentMediaItemIndex + 1 + upNextUserQueueCount).coerceAtMost(p.mediaItemCount)
                    p.addMediaItem(insertIdx, item)
                    upNextUserQueueCount++
                }
            }
        }

        fun clearUserQueue() {
            staticHandler.post {
                val p = activePlayer ?: return@post
                val count = upNextUserQueueCount
                if (count > 0 && p.mediaItemCount > p.currentMediaItemIndex + 1) {
                    val from = p.currentMediaItemIndex + 1
                    val to = (from + count).coerceAtMost(p.mediaItemCount)
                    if (to > from) {
                        p.removeMediaItems(from, to)
                    }
                }
                upNextUserQueueCount = 0
            }
        }

        fun hasLoadedQueue(): Boolean {
            return (activePlayer?.mediaItemCount ?: 0) > 0
        }

        fun resumePlayback() {
            staticHandler.post {
                activePlayer?.let { p ->
                    if (p.mediaItemCount > 0 && !p.isPlaying) {
                        p.play()
                    }
                }
            }
        }

        fun setPlayerVolume(volume: Float) {
            staticHandler.post {
                activePlayer?.volume = volume.coerceIn(0f, 1f)
            }
        }
    }
}
