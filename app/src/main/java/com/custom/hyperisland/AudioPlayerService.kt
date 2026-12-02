package com.custom.hyperisland

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.media.audiofx.AudioEffect
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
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
    private var lastVolumeZeroToastTime = 0L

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
        if (currentAudioSessionId != C.AUDIO_SESSION_ID_UNSET && currentAudioSessionId != 0) {
            openAudioEffectSession(currentAudioSessionId)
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
                }
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                if (isPlaying) {
                    checkVolumeZeroAndPause()
                }
                syncWidget(player)
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady) {
                    checkVolumeZeroAndPause()
                }
            }

            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) {
                syncWidget(player)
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

    override fun onDestroy() {
        try {
            unregisterReceiver(volumeReceiver)
        } catch (_: Exception) {}
        try {
            contentResolver.unregisterContentObserver(volumeObserver)
        } catch (_: Exception) {}
        bottomCardManager?.dismiss()
        bottomCardManager = null
        closeAudioEffectSession(currentAudioSessionId)
        currentAudioSessionId = C.AUDIO_SESSION_ID_UNSET
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }

    companion object {
        @Volatile
        var currentAudioSessionId: Int = C.AUDIO_SESSION_ID_UNSET
            private set
    }
}
