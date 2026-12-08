package com.custom.hyperisland

import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.database.ContentObserver
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat
import kotlin.math.roundToInt

/**
 * Persistent NotificationListenerService bound by HyperOS when Notification Access is granted.
 * Handles:
 * 1. Volume-0 Auto-Pause Guard for Spotify and Mi Music (via VOLUME_CHANGED_ACTION,
 *    Settings.System ContentObserver, and MediaController callbacks).
 * 2. BluetoothSmartManager lifecycle (CMF Buds priority auto-connect & SoC bottom cards).
 */
class MediaTokenListener : NotificationListenerService() {

    private lateinit var audioManager: AudioManager
    private lateinit var mediaSessionManager: MediaSessionManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var bottomCardManager: BottomCardManager? = null
    private var bluetoothSmartManager: BluetoothSmartManager? = null
    private var lastToastTime = 0L

    private val allowedApps = mapOf(
        "com.spotify.music" to "Spotify",
        "com.miui.player" to "Mi Music"
    )

    private val registeredCallbacks = mutableMapOf<MediaController, MediaController.Callback>()

    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") {
                checkAndPauseIfMuted()
            }
        }
    }

    private val volumeObserver = object : ContentObserver(mainHandler) {
        override fun onChange(selfChange: Boolean) {
            checkAndPauseIfMuted()
        }
    }

    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        syncControllerCallbacks(controllers.orEmpty())
        checkAndPauseIfMuted()
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        mediaSessionManager = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
        bottomCardManager = BottomCardManager(this)
        bluetoothSmartManager = BluetoothSmartManager(this).also { it.register() }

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

        val component = ComponentName(this, MediaTokenListener::class.java)
        try {
            mediaSessionManager.addOnActiveSessionsChangedListener(sessionsListener, component, mainHandler)
            syncControllerCallbacks(mediaSessionManager.getActiveSessions(component))
        } catch (_: SecurityException) {
        }

        checkAndPauseIfMuted()
    }

    override fun onListenerDisconnected() {
        try {
            unregisterReceiver(volumeReceiver)
        } catch (_: Exception) {}
        try {
            contentResolver.unregisterContentObserver(volumeObserver)
        } catch (_: Exception) {}
        if (::mediaSessionManager.isInitialized) {
            try {
                mediaSessionManager.removeOnActiveSessionsChangedListener(sessionsListener)
            } catch (_: Exception) {}
        }
        clearControllerCallbacks()
        bluetoothSmartManager?.unregister()
        bluetoothSmartManager = null
        bottomCardManager?.dismiss()
        bottomCardManager = null
        super.onListenerDisconnected()
    }

    private fun syncControllerCallbacks(controllers: List<MediaController>) {
        clearControllerCallbacks()
        for (controller in controllers) {
            if (!allowedApps.containsKey(controller.packageName)) continue
            val cb = object : MediaController.Callback() {
                override fun onPlaybackStateChanged(state: PlaybackState?) {
                    if (state?.state == PlaybackState.STATE_PLAYING ||
                        state?.state == PlaybackState.STATE_BUFFERING
                    ) {
                        checkAndPauseIfMuted()
                    }
                }

                override fun onAudioInfoChanged(info: MediaController.PlaybackInfo?) {
                    checkAndPauseIfMuted()
                }
            }
            try {
                controller.registerCallback(cb, mainHandler)
                registeredCallbacks[controller] = cb
            } catch (_: Exception) {
            }
        }
    }

    private fun clearControllerCallbacks() {
        registeredCallbacks.forEach { (controller, cb) ->
            try {
                controller.unregisterCallback(cb)
            } catch (_: Exception) {}
        }
        registeredCallbacks.clear()
    }

    private fun checkAndPauseIfMuted() {
        if (!::audioManager.isInitialized) return
        val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        val isMuted = currentVolume == 0 || audioManager.isStreamMute(AudioManager.STREAM_MUSIC)
        if (!isMuted) return

        val controllers = getActiveMediaControllers(this)
        val pausedLabels = mutableListOf<String>()
        val pausedControllers = mutableListOf<MediaController>()

        for (controller in controllers) {
            val appLabel = allowedApps[controller.packageName] ?: continue
            val state = controller.playbackState?.state
            if (state == PlaybackState.STATE_PLAYING || state == PlaybackState.STATE_BUFFERING) {
                controller.transportControls.pause()
                pausedLabels.add(appLabel)
                pausedControllers.add(controller)
            }
        }

        if (pausedLabels.isNotEmpty()) {
            val now = System.currentTimeMillis()
            if (now - lastToastTime < 1500) return
            lastToastTime = now

            bottomCardManager?.showVolumeZeroPill(pausedLabels.joinToString(", ")) {
                val maxVol = audioManager.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                val targetVol = (maxVol * 0.30f).roundToInt().coerceAtLeast(1)
                audioManager.setStreamVolume(AudioManager.STREAM_MUSIC, targetVol, 0)
                pausedControllers.forEach { controller ->
                    try {
                        controller.transportControls.play()
                    } catch (_: Exception) {
                    }
                }
            }
        }
    }

    companion object {
        fun isEnabled(context: Context): Boolean {
            return NotificationManagerCompat
                .getEnabledListenerPackages(context)
                .contains(context.packageName)
        }

        fun getActiveMediaControllers(context: Context): List<MediaController> {
            val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                ?: return emptyList()
            val tokenComponent = ComponentName(context, MediaTokenListener::class.java)
            return try {
                manager.getActiveSessions(tokenComponent)
            } catch (_: SecurityException) {
                emptyList()
            }
        }
    }
}
