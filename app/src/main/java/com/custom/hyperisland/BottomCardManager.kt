package com.custom.hyperisland

import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import android.text.TextUtils
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast

/**
 * Renders sleek, self-dismissing (3.5s) bottom-anchored overlay cards.
 * Strictly anchored at Gravity.BOTTOM so Xiaomi's native HyperIsland top notch remains unobstructed.
 */
class BottomCardManager(private val context: Context) {

    private val windowManager = context.getSystemService(Context.WINDOW_SERVICE) as WindowManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private var currentView: View? = null

    private val autoDismissRunnable = Runnable { dismiss() }

    fun showConnectedCard(
        deviceName: String,
        batterySummary: String,
        isMuted: Boolean,
        onPlayApp: (packageName: String) -> Unit,
        onUnmuteAndPlay: () -> Unit
    ) {
        mainHandler.post {
            if (!Settings.canDrawOverlays(context)) {
                Toast.makeText(context, "$deviceName • $batterySummary", Toast.LENGTH_SHORT).show()
                return@post
            }

            val card = buildBaseCard()

            // Header row: Device Name + Dismiss
            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val titleCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val tvTitle = TextView(context).apply {
                text = "🎧  $deviceName"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
            }

            val tvBattery = TextView(context).apply {
                text = batterySummary
                setTextColor(Color.parseColor("#A5F3FC"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(2), 0, 0)
            }

            titleCol.addView(tvTitle)
            titleCol.addView(tvBattery)

            val btnClose = createPillButton("✕", "#2A2E39", Color.LTGRAY) { dismiss() }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                setPadding(0, 0, 0, 0)
            }

            headerRow.addView(titleCol)
            headerRow.addView(btnClose)
            card.addView(headerRow)

            // Optional Unmute to 35% & Play button when STREAM_MUSIC == 0
            if (isMuted) {
                val btnUnmute = createPillButton(
                    "🔊  Unmute to 35% & Play",
                    "#2563EB",
                    Color.WHITE
                ) {
                    onUnmuteAndPlay()
                    dismiss()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.MATCH_PARENT,
                        LinearLayout.LayoutParams.WRAP_CONTENT
                    ).apply { topMargin = dp(10) }
                }
                card.addView(btnUnmute)
            }

            // One-tap music app row
            val actionsRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(10) }
            }

            val apps = listOf(
                "Built-in" to context.packageName,
                "Spotify" to "com.spotify.music",
                "Mi Music" to "com.miui.player"
            )

            apps.forEachIndexed { idx, (label, pkg) ->
                val btn = createPillButton(label, "#272B36", Color.WHITE) {
                    onPlayApp(pkg)
                    dismiss()
                }.apply {
                    layoutParams = LinearLayout.LayoutParams(
                        0,
                        LinearLayout.LayoutParams.WRAP_CONTENT,
                        1f
                    ).apply {
                        if (idx > 0) marginStart = dp(8)
                    }
                }
                actionsRow.addView(btn)
            }

            card.addView(actionsRow)
            showCardView(card)
        }
    }

    fun showNearbyPairCard(
        modelName: String,
        rssi: Int,
        onTapToPair: () -> Unit
    ) {
        mainHandler.post {
            if (!Settings.canDrawOverlays(context)) {
                Toast.makeText(context, "Nearby headset: $modelName", Toast.LENGTH_SHORT).show()
                return@post
            }

            val card = buildBaseCard()

            val headerRow = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val titleCol = LinearLayout(context).apply {
                orientation = LinearLayout.VERTICAL
                layoutParams = LinearLayout.LayoutParams(0, LinearLayout.LayoutParams.WRAP_CONTENT, 1f)
            }

            val tvTitle = TextView(context).apply {
                text = "🎧  $modelName Nearby"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = Typeface.DEFAULT_BOLD
            }

            val tvSub = TextView(context).apply {
                text = "Ready to pair  •  Signal ${rssi} dBm"
                setTextColor(Color.parseColor("#9CA3AF"))
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                setPadding(0, dp(2), 0, 0)
            }

            titleCol.addView(tvTitle)
            titleCol.addView(tvSub)

            val btnClose = createPillButton("✕", "#2A2E39", Color.LTGRAY) { dismiss() }.apply {
                layoutParams = LinearLayout.LayoutParams(dp(36), dp(36))
                setPadding(0, 0, 0, 0)
            }

            headerRow.addView(titleCol)
            headerRow.addView(btnClose)
            card.addView(headerRow)

            val btnPair = createPillButton("Tap to Pair", "#10B981", Color.BLACK) {
                onTapToPair()
                dismiss()
            }.apply {
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { topMargin = dp(12) }
            }
            card.addView(btnPair)

            showCardView(card)
        }
    }

    fun showVolumeZeroPill(
        pausedAppLabel: String,
        onUnmuteAndPlay: () -> Unit
    ) {
        mainHandler.post {
            if (!Settings.canDrawOverlays(context)) {
                Toast.makeText(context, "Volume 0 — $pausedAppLabel Paused", Toast.LENGTH_SHORT).show()
                return@post
            }

            val pill = buildBaseCard().apply {
                setPadding(dp(14), dp(10), dp(12), dp(10))
            }

            val row = LinearLayout(context).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            val tvMsg = TextView(context).apply {
                text = "🔇  Vol 0 — $pausedAppLabel Paused"
                setTextColor(Color.WHITE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
                typeface = Typeface.DEFAULT_BOLD
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                layoutParams = LinearLayout.LayoutParams(
                    0,
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    1f
                ).apply { marginEnd = dp(8) }
            }

            val btnUnmute = createPillButton("🔊 30% & Play", "#2563EB", Color.WHITE) {
                onUnmuteAndPlay()
                dismiss()
            }

            row.addView(tvMsg)
            row.addView(btnUnmute)
            pill.addView(row)

            showCardView(pill)
        }
    }

    fun dismiss() {
        mainHandler.post {
            mainHandler.removeCallbacks(autoDismissRunnable)
            currentView?.let { view ->
                try {
                    windowManager.removeViewImmediate(view)
                } catch (_: Exception) {
                }
                currentView = null
            }
        }
    }

    private fun showCardView(view: View) {
        dismissInternalImmediate()

        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            y = dp(24)
        }

        val wrapper = LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), 0, dp(16), 0)
            addView(view)
        }

        wrapper.translationY = dp(80).toFloat()
        wrapper.alpha = 0f

        try {
            windowManager.addView(wrapper, params)
            currentView = wrapper
            wrapper.animate()
                .translationY(0f)
                .alpha(1f)
                .setDuration(220L)
                .start()

            mainHandler.removeCallbacks(autoDismissRunnable)
            mainHandler.postDelayed(autoDismissRunnable, AUTO_DISMISS_MS)
        } catch (_: Exception) {
            currentView = null
        }
    }

    private fun dismissInternalImmediate() {
        mainHandler.removeCallbacks(autoDismissRunnable)
        currentView?.let { view ->
            try {
                windowManager.removeViewImmediate(view)
            } catch (_: Exception) {
            }
            currentView = null
        }
    }

    private fun buildBaseCard(): LinearLayout {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(22).toFloat()
            setColor(Color.parseColor("#EE16181E"))
            setStroke(dp(1), Color.parseColor("#2E3340"))
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            background = bg
            setPadding(dp(16), dp(14), dp(16), dp(14))
            elevation = dp(10).toFloat()
        }
    }

    private fun createPillButton(
        label: String,
        bgHex: String,
        textColor: Int,
        onClick: () -> Unit
    ): Button {
        val bg = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(14).toFloat()
            setColor(Color.parseColor(bgHex))
        }
        return Button(context).apply {
            text = label
            isAllCaps = false
            setTextColor(textColor)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            typeface = Typeface.DEFAULT_BOLD
            background = bg
            minHeight = dp(38)
            minimumHeight = dp(38)
            setPadding(dp(12), dp(6), dp(12), dp(6))
            setOnClickListener { onClick() }
        }
    }

    private fun dp(value: Int): Int {
        return TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP,
            value.toFloat(),
            context.resources.displayMetrics
        ).toInt()
    }

    companion object {
        private const val AUTO_DISMISS_MS = 3500L
    }
}
