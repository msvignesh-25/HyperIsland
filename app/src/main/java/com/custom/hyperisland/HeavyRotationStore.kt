package com.custom.hyperisland

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject

/**
 * 100% offline rolling 7-day listen log for the "Weekly Heavy Rotation" smart playlist.
 */
object HeavyRotationStore {
    private const val PREFS_NAME = "cadence_heavy_rotation"
    private const val KEY_LISTENS = "listen_events"
    private const val KEY_CYCLE_START = "heavy_rotation_cycle_start_ms"
    private const val SEVEN_DAYS_MS = 7L * 24L * 60L * 60L * 1000L
    const val PLAYLIST_ID = "__heavy_rotation__"
    const val PLAYLIST_TITLE = "Weekly Heavy Rotation"
    private const val MAX_TRACKS = 15

    private data class ListenEvent(val trackId: Long, val timestampMs: Long)

    @Synchronized
    fun ensureCycleInitialized(context: Context): Long {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        var start = prefs.getLong(KEY_CYCLE_START, 0L)
        if (start <= 0L) {
            start = System.currentTimeMillis()
            prefs.edit().putLong(KEY_CYCLE_START, start).apply()
        }
        return start
    }

    @Synchronized
    fun isReadyToDisplay(context: Context): Boolean {
        val start = ensureCycleInitialized(context)
        val now = System.currentTimeMillis()
        if (now - start >= SEVEN_DAYS_MS) {
            // Advance cycle start if more than 14 days have passed
            if (now - start >= SEVEN_DAYS_MS * 2L) {
                context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit().putLong(KEY_CYCLE_START, now - SEVEN_DAYS_MS).apply()
            }
            return true
        }
        return false
    }

    @Synchronized
    fun recordListen(context: Context, trackId: Long) {
        val now = System.currentTimeMillis()
        val events = loadPrunedEvents(context, now).toMutableList()
        events.add(ListenEvent(trackId, now))
        saveEvents(context, events)
    }

    @Synchronized
    fun getTopTrackIds(context: Context, limit: Int = MAX_TRACKS): List<Long> {
        val now = System.currentTimeMillis()
        val events = loadPrunedEvents(context, now)
        if (events.isEmpty()) return emptyList()

        // Group by trackId -> (count, mostRecentTimestamp)
        val stats = mutableMapOf<Long, Pair<Int, Long>>()
        for (e in events) {
            val prev = stats[e.trackId]
            if (prev == null) {
                stats[e.trackId] = 1 to e.timestampMs
            } else {
                stats[e.trackId] = (prev.first + 1) to maxOf(prev.second, e.timestampMs)
            }
        }

        return stats.entries
            .sortedWith(
                compareByDescending<Map.Entry<Long, Pair<Int, Long>>> { it.value.first }
                    .thenByDescending { it.value.second }
            )
            .take(limit)
            .map { it.key }
    }

    private fun loadPrunedEvents(context: Context, nowMs: Long): List<ListenEvent> {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val raw = prefs.getString(KEY_LISTENS, null) ?: return emptyList()
        val cutoff = nowMs - SEVEN_DAYS_MS
        val result = mutableListOf<ListenEvent>()
        try {
            val arr = JSONArray(raw)
            for (i in 0 until arr.length()) {
                val obj = arr.getJSONObject(i)
                val id = obj.optLong("id", -1L)
                val ts = obj.optLong("ts", 0L)
                if (id > 0L && ts >= cutoff) {
                    result.add(ListenEvent(id, ts))
                }
            }
        } catch (_: Exception) {
            return emptyList()
        }
        return result
    }

    private fun saveEvents(context: Context, events: List<ListenEvent>) {
        val arr = JSONArray()
        for (e in events) {
            arr.put(JSONObject().apply {
                put("id", e.trackId)
                put("ts", e.timestampMs)
            })
        }
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putString(KEY_LISTENS, arr.toString())
            .apply()
    }
}
