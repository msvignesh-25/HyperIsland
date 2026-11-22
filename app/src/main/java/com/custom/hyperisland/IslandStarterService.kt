package com.custom.hyperisland

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.database.ContentObserver
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.drawable.GradientDrawable
import android.media.AudioManager
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.util.TypedValue
import android.view.Gravity
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.widget.TextView

class IslandStarterService : AccessibilityService() {

    private lateinit var windowManager: WindowManager
    private lateinit var pillView: TextView
    private lateinit var params: WindowManager.LayoutParams
    private lateinit var audioManager: AudioManager
    private lateinit var mediaSessionManager: MediaSessionManager

    private val handler = Handler(Looper.getMainLooper())
    private val allowedApps = mapOf(
        "com.spotify.music" to "Spotify",
        "com.miui.player" to "Mi Music"
    )

    private val activeCallbacks = mutableMapOf<String, MediaController.Callback>()

    private val volumeObserver = object : ContentObserver(handler) {
        override fun onChange(selfChange: Boolean) {
            checkAndPauseIfMuted()
        }
    }

    private val sessionsListener =
        MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
            attachPlaybackCallbacks(controllers)
            checkAndPauseIfMuted()
        }

    override fun onServiceConnected() {
        super.onServiceConnected()
        windowManager = getSystemService(WINDOW_SERVICE) as WindowManager
        audioManager = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        mediaSessionManager =
            getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager

        setupIslandPill()

        contentResolver.registerContentObserver(
            Settings.System.CONTENT_URI,
            true,
            volumeObserver
        )

        val tokenComponent = ComponentName(this, MediaTokenListener::class.java)
        try {
            mediaSessionManager.addOnActiveSessionsChangedListener(
                sessionsListener,
                tokenComponent
            )
            attachPlaybackCallbacks(mediaSessionManager.getActiveSessions(tokenComponent))
        } catch (_: SecurityException) {
            // Notification Access not granted yet
        }
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        checkAndPauseIfMuted()
    }

    private fun attachPlaybackCallbacks(controllers: List<MediaController>?) {
        controllers?.forEach { controller ->
            val pkg = controller.packageName
            if (pkg in allowedApps && !activeCallbacks.containsKey(pkg)) {
                val cb = object : MediaController.Callback() {
                    override fun onPlaybackStateChanged(state: PlaybackState?) {
                        if (state?.state == PlaybackState.STATE_PLAYING) {
                            checkAndPauseIfMuted()
                        }
                    }
                }
                controller.registerCallback(cb, handler)
                activeCallbacks[pkg] = cb
            }
        }
    }

    private fun checkAndPauseIfMuted() {
        val currentVolume = audioManager.getStreamVolume(AudioManager.STREAM_MUSIC)
        if (currentVolume > 0) return

        val tokenComponent = ComponentName(this, MediaTokenListener::class.java)
        val controllers = try {
            mediaSessionManager.getActiveSessions(tokenComponent)
        } catch (_: SecurityException) {
            return
        }

        for (controller in controllers) {
            val appLabel = allowedApps[controller.packageName] ?: continue
            val isPlaying = controller.playbackState?.state == PlaybackState.STATE_PLAYING
            if (isPlaying) {
                controller.transportControls.pause()
                showIslandMessage("$appLabel Paused")
                break
            }
        }
    }

    private fun setupIslandPill() {
        pillView = TextView(this).apply {
            text = ""
            setTextColor(Color.WHITE)
            textSize = 12.5f
            gravity = Gravity.CENTER
            background = GradientDrawable().apply {
                setColor(Color.BLACK)
                cornerRadius = 999f
            }
        }

        params = WindowManager.LayoutParams(
            dp(116),
            dp(32),
            WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN or
                WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.TOP or Gravity.CENTER_HORIZONTAL
            y = dp(9)
            layoutInDisplayCutoutMode =
                WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }

        windowManager.addView(pillView, params)
    }

    private fun showIslandMessage(message: String) {
        handler.removeCallbacksAndMessages(null)

        params.width = dp(215)
        params.height = dp(36)
        pillView.text = message
        windowManager.updateViewLayout(pillView, params)

        handler.postDelayed({
            params.width = dp(116)
            params.height = dp(32)
            pillView.text = ""
            windowManager.updateViewLayout(pillView, params)
        }, 2500)
    }

    override fun onInterrupt() {}

    override fun onDestroy() {
        contentResolver.unregisterContentObserver(volumeObserver)
        try {
            mediaSessionManager.removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (_: Exception) {}
        if (::pillView.isInitialized) windowManager.removeView(pillView)
        super.onDestroy()
    }

    private fun dp(value: Int): Int = TypedValue.applyDimension(
        TypedValue.COMPLEX_UNIT_DIP, value.toFloat(), resources.displayMetrics
    ).toInt()
}
