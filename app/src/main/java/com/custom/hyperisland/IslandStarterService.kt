package com.custom.hyperisland

import android.accessibilityservice.AccessibilityService
import android.content.BroadcastReceiver
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.media.AudioManager
import android.media.AudioPlaybackConfiguration
import android.media.session.MediaController
import android.media.session.PlaybackState
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import kotlin.math.roundToInt

class IslandStarterService : AccessibilityService() {

    private lateinit var audioManager: AudioManager
    private val handler = Handler(Looper.getMainLooper())
    private var bluetoothSmartManager: BluetoothSmartManager? = null
    private var bottomCardManager: BottomCardManager? = null

    private val allowedApps = mapOf(
        "com.spotify.music" to "Spotify",
        "com.miui.player" to "Mi Music",
        "com.custom.hyperisland" to "HyperIsland"
    )

    private var lastToastTime = 0L

    // 1. Fires instantaneously whenever hardware volume buttons are pressed
    private val volumeReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == "android.media.VOLUME_CHANGED_ACTION") {
                checkAndPauseIfMuted()
            }
        }
    }

    // 2. Fires instantaneously whenever any app starts outputting audio
    private val playbackCallback = object : AudioManager.AudioPlaybackCallback() {
        override fun onPlaybackConfigChanged(configs: MutableList<AudioPlaybackConfiguration>?) {
            checkAndPauseIfMuted()
        }
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager

        val filter = IntentFilter("android.media.VOLUME_CHANGED_ACTION")
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(volumeReceiver, filter, Context.RECEIVER_EXPORTED)
        } else {
            registerReceiver(volumeReceiver, filter)
        }

        audioManager.registerAudioPlaybackCallback(playbackCallback, handler)
        bottomCardManager = BottomCardManager(this)
        bluetoothSmartManager = BluetoothSmartManager(this).also { it.register() }
        checkAndPauseIfMuted()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        checkAndPauseIfMuted()
    }

    private fun checkAndPauseIfMuted() {
        if (!::audioManager.isInitialized) return
        val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (currentVolume > 0) return

        val controllers = MediaTokenListener.getActiveMediaControllers(this)
        val pausedLabels = mutableListOf<String>()
        val pausedControllers = mutableListOf<MediaController>()

        for (controller in controllers) {
            val appLabel = allowedApps[controller.packageName] ?: continue
            val isPlaying = controller.playbackState?.state == PlaybackState.STATE_PLAYING
            if (isPlaying) {
                controller.transportControls.pause()
                pausedLabels.add(appLabel)
                pausedControllers.add(controller)
            }
        }

        if (pausedLabels.isNotEmpty()) {
            showVolumeZeroPill(pausedLabels.joinToString(", "), pausedControllers)
        }
    }

    private fun showVolumeZeroPill(
        appLabel: String,
        pausedControllers: List<MediaController>
    ) {
        val now = System.currentTimeMillis()
        if (now - lastToastTime < 1500) return
        lastToastTime = now

        bottomCardManager?.showVolumeZeroPill(appLabel) {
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

    override fun onInterrupt() {}

    override fun onDestroy() {
        try {
            unregisterReceiver(volumeReceiver)
        } catch (_: Exception) {}
        if (::audioManager.isInitialized) {
            audioManager.unregisterAudioPlaybackCallback(playbackCallback)
        }
        bluetoothSmartManager?.unregister()
        bluetoothSmartManager = null
        bottomCardManager?.dismiss()
        bottomCardManager = null
        super.onDestroy()
    }

    companion object {
        fun isEnabled(context: Context): Boolean {
            val expected = ComponentName(context, IslandStarterService::class.java).flattenToString()
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            return enabledServices.split(':').any { it.equals(expected, ignoreCase = true) }
        }
    }
}