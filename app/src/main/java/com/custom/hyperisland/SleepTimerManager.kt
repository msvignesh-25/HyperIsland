package com.custom.hyperisland

import android.os.CountDownTimer
import java.util.concurrent.CopyOnWriteArraySet

/**
 * Singleton Sleep Timer manager with live countdown ticks and auto-pause callback.
 */
object SleepTimerManager {

    interface Listener {
        fun onSleepTimerTick(remainingMs: Long)
        fun onSleepTimerFinished()
    }

    private val listeners = CopyOnWriteArraySet<Listener>()
    private var timer: CountDownTimer? = null
    private var remainingMs: Long = 0L
    private var onFinishAction: (() -> Unit)? = null
    var fadeOutEnabled: Boolean = true
    var stopAfterCurrentSong: Boolean = false
        private set

    fun start(minutes: Int, onFinish: () -> Unit) {
        cancel()
        val durationMs = minutes.coerceAtLeast(1) * 60_000L
        startMs(durationMs, onFinish)
    }

    fun startStopAfterSong(onFinish: () -> Unit) {
        cancel()
        stopAfterCurrentSong = true
        onFinishAction = onFinish
        listeners.forEach { it.onSleepTimerTick(0L) }
    }

    fun extend(minutes: Int) {
        val action = onFinishAction ?: return
        val newMs = remainingMs + minutes.coerceAtLeast(1) * 60_000L
        timer?.cancel()
        timer = null
        startMs(newMs, action)
    }

    private fun startMs(durationMs: Long, onFinish: () -> Unit) {
        remainingMs = durationMs
        onFinishAction = onFinish
        stopAfterCurrentSong = false

        timer = object : CountDownTimer(durationMs, 1000L) {
            override fun onTick(millisUntilFinished: Long) {
                remainingMs = millisUntilFinished
                if (fadeOutEnabled && millisUntilFinished <= 5000L) {
                    AudioPlayerService.setPlayerVolume((millisUntilFinished / 5000f).coerceIn(0f, 1f))
                }
                listeners.forEach { it.onSleepTimerTick(millisUntilFinished) }
            }

            override fun onFinish() {
                remainingMs = 0L
                timer = null
                onFinishAction?.invoke()
                onFinishAction = null
                AudioPlayerService.setPlayerVolume(1.0f)
                listeners.forEach { it.onSleepTimerFinished() }
            }
        }.start()

        listeners.forEach { it.onSleepTimerTick(durationMs) }
    }

    fun cancel() {
        timer?.cancel()
        timer = null
        remainingMs = 0L
        stopAfterCurrentSong = false
        onFinishAction = null
        AudioPlayerService.setPlayerVolume(1.0f)
        listeners.forEach { it.onSleepTimerTick(0L) }
    }

    fun isRunning(): Boolean = (timer != null && remainingMs > 0L) || stopAfterCurrentSong

    fun getRemainingMs(): Long = remainingMs

    fun formatRemaining(): String {
        val totalSec = (remainingMs / 1000L).coerceAtLeast(0L)
        val mins = totalSec / 60
        val secs = totalSec % 60
        return "%02d:%02d".format(mins, secs)
    }

    fun addListener(listener: Listener) {
        listeners.add(listener)
    }

    fun removeListener(listener: Listener) {
        listeners.remove(listener)
    }
}
