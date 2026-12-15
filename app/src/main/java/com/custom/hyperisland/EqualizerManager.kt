package com.custom.hyperisland

import android.content.Context
import android.media.audiofx.BassBoost
import android.media.audiofx.Equalizer
import android.media.audiofx.Virtualizer
import androidx.media3.common.C

/**
 * Manages native Equalizer, BassBoost, and Virtualizer attached to ExoPlayer's audioSessionId.
 */
object EqualizerManager {
    private const val PREFS_NAME = "cadence_eq_prefs"
    private const val KEY_ENABLED = "eq_enabled"
    private const val KEY_PRESET = "eq_preset"
    private const val KEY_BASS = "eq_bass_strength"
    private const val KEY_VIRTUALIZER = "eq_virt_strength"
    private const val KEY_BAND_PREFIX = "eq_band_"

    private var equalizer: Equalizer? = null
    private var bassBoost: BassBoost? = null
    private var virtualizer: Virtualizer? = null
    private var attachedSessionId: Int = C.AUDIO_SESSION_ID_UNSET

    val PRESETS = listOf("Flat", "Bass Boost", "Vocal", "Treble", "Dynamic", "Custom")

    @Synchronized
    fun attachToSession(context: Context, sessionId: Int) {
        if (sessionId == C.AUDIO_SESSION_ID_UNSET || sessionId == 0) return
        if (attachedSessionId == sessionId && equalizer != null) return
        release()
        attachedSessionId = sessionId

        try {
            equalizer = Equalizer(0, sessionId)
            bassBoost = BassBoost(0, sessionId)
            virtualizer = Virtualizer(0, sessionId)
            applySavedSettings(context)
        } catch (_: Exception) {
            release()
        }
    }

    @Synchronized
    fun release() {
        try { equalizer?.release() } catch (_: Exception) {}
        try { bassBoost?.release() } catch (_: Exception) {}
        try { virtualizer?.release() } catch (_: Exception) {}
        equalizer = null
        bassBoost = null
        virtualizer = null
        attachedSessionId = C.AUDIO_SESSION_ID_UNSET
    }

    private fun applySavedSettings(context: Context) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val enabled = prefs.getBoolean(KEY_ENABLED, false)
        setEnabledInternal(enabled)

        val eq = equalizer ?: return
        val numBands = eq.numberOfBands.toInt()
        val range = eq.bandLevelRange
        val minLv = range[0].toInt()
        val maxLv = range[1].toInt()
        for (b in 0 until numBands) {
            val saved = prefs.getInt("$KEY_BAND_PREFIX$b", 0).coerceIn(minLv, maxLv)
            try { eq.setBandLevel(b.toShort(), saved.toShort()) } catch (_: Exception) {}
        }

        val bass = prefs.getInt(KEY_BASS, 0).coerceIn(0, 1000)
        try {
            if (bassBoost?.strengthSupported == true) {
                bassBoost?.setStrength(bass.toShort())
            }
        } catch (_: Exception) {}

        val virt = prefs.getInt(KEY_VIRTUALIZER, 0).coerceIn(0, 1000)
        try {
            if (virtualizer?.strengthSupported == true) {
                virtualizer?.setStrength(virt.toShort())
            }
        } catch (_: Exception) {}
    }

    private fun setEnabledInternal(enabled: Boolean) {
        try { equalizer?.enabled = enabled } catch (_: Exception) {}
        try { bassBoost?.enabled = enabled } catch (_: Exception) {}
        try { virtualizer?.enabled = enabled } catch (_: Exception) {}
    }

    fun isEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_ENABLED, false)

    fun setEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putBoolean(KEY_ENABLED, enabled).apply()
        setEnabledInternal(enabled)
    }

    fun getPreset(context: Context): String =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getString(KEY_PRESET, "Flat") ?: "Flat"

    fun applyPreset(context: Context, preset: String) {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
        prefs.putString(KEY_PRESET, preset)
        val levelsMb = when (preset) {
            "Flat" -> listOf(0, 0, 0, 0, 0)
            "Bass Boost" -> listOf(600, 400, 0, 0, 100)
            "Vocal" -> listOf(-200, 100, 450, 350, 100)
            "Treble" -> listOf(0, 0, 150, 450, 600)
            "Dynamic" -> listOf(450, 200, -100, 300, 450)
            else -> null
        }
        if (levelsMb != null) {
            val eq = equalizer
            val minLv = eq?.bandLevelRange?.get(0)?.toInt() ?: -1500
            val maxLv = eq?.bandLevelRange?.get(1)?.toInt() ?: 1500
            for (i in 0 until 5) {
                val lv = levelsMb[i].coerceIn(minLv, maxLv)
                prefs.putInt("$KEY_BAND_PREFIX$i", lv)
                try { eq?.setBandLevel(i.toShort(), lv.toShort()) } catch (_: Exception) {}
            }
        }
        prefs.apply()
    }

    fun getBandLevelMb(context: Context, band: Int): Int =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt("$KEY_BAND_PREFIX$band", 0)

    fun setBandLevelMb(context: Context, band: Int, levelMb: Int) {
        val eq = equalizer
        val minLv = eq?.bandLevelRange?.get(0)?.toInt() ?: -1500
        val maxLv = eq?.bandLevelRange?.get(1)?.toInt() ?: 1500
        val clamped = levelMb.coerceIn(minLv, maxLv)
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit()
            .putInt("$KEY_BAND_PREFIX$band", clamped)
            .putString(KEY_PRESET, "Custom")
            .apply()
        try { eq?.setBandLevel(band.toShort(), clamped.toShort()) } catch (_: Exception) {}
    }

    fun getBandRangeMb(): Pair<Int, Int> {
        val range = equalizer?.bandLevelRange ?: return -1500 to 1500
        return range[0].toInt() to range[1].toInt()
    }

    fun getBassPercent(context: Context): Int =
        (context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_BASS, 0) / 10).coerceIn(0, 100)

    fun setBassPercent(context: Context, percent: Int) {
        val strength = (percent.coerceIn(0, 100) * 10).toShort()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_BASS, strength.toInt()).apply()
        try {
            if (bassBoost?.strengthSupported == true) {
                bassBoost?.setStrength(strength)
            }
        } catch (_: Exception) {}
    }

    fun getVirtualizerPercent(context: Context): Int =
        (context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getInt(KEY_VIRTUALIZER, 0) / 10).coerceIn(0, 100)

    fun setVirtualizerPercent(context: Context, percent: Int) {
        val strength = (percent.coerceIn(0, 100) * 10).toShort()
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit().putInt(KEY_VIRTUALIZER, strength.toInt()).apply()
        try {
            if (virtualizer?.strengthSupported == true) {
                virtualizer?.setStrength(strength)
            }
        } catch (_: Exception) {}
    }
}
