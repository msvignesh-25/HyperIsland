package com.custom.hyperisland

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import android.util.TypedValue
import android.view.HapticFeedbackConstants
import android.view.MotionEvent
import android.view.View

/**
 * Lightweight A-Z + # vertical index scrubber with haptic feedback.
 */
class AlphabetIndexBar(context: Context) : View(context) {

    private val letters = charArrayOf(
        '#', 'A', 'B', 'C', 'D', 'E', 'F', 'G', 'H', 'I', 'J', 'K', 'L', 'M',
        'N', 'O', 'P', 'Q', 'R', 'S', 'T', 'U', 'V', 'W', 'X', 'Y', 'Z'
    )

    private var activeIndex: Int = -1
    private var isDragging: Boolean = false

    var onLetterSelected: ((letter: Char, touchY: Float) -> Unit)? = null
    var onDragEnded: (() -> Unit)? = null

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
        textSize = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_SP,
            10f,
            context.resources.displayMetrics
        )
        typeface = Typeface.DEFAULT_BOLD
    }

    fun setActiveLetter(letter: Char) {
        val idx = letters.indexOf(letter.uppercaseChar())
        if (idx >= 0 && idx != activeIndex) {
            activeIndex = idx
            invalidate()
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (height <= 0 || width <= 0) return

        val slotHeight = height.toFloat() / letters.size
        val centerX = width / 2f
        val fontMetrics = textPaint.fontMetrics
        val baselineOffset = -(fontMetrics.ascent + fontMetrics.descent) / 2f

        for (i in letters.indices) {
            val isSelected = i == activeIndex
            textPaint.color = if (isSelected) {
                Color.parseColor("#38BDF8")
            } else {
                Color.parseColor("#9CA3AF")
            }
            val centerY = slotHeight * i + slotHeight / 2f + baselineOffset
            canvas.drawText(letters[i].toString(), centerX, centerY, textPaint)
        }
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                isDragging = true
                handleTouch(event.y)
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (isDragging) {
                    handleTouch(event.y)
                }
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                isDragging = false
                onDragEnded?.invoke()
                return true
            }
        }
        return super.onTouchEvent(event)
    }

    private fun handleTouch(y: Float) {
        if (height <= 0) return
        val idx = ((y / height) * letters.size).toInt().coerceIn(0, letters.lastIndex)
        if (idx != activeIndex) {
            activeIndex = idx
            performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            invalidate()
        }
        onLetterSelected?.invoke(letters[idx], y.coerceIn(0f, height.toFloat()))
    }
}
