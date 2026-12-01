package com.custom.hyperisland

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.util.UUID

data class Playlist(
    val id: String,
    val name: String,
    val trackIds: List<Long>
)

/**
 * 100% offline local playlist storage persisted in app-private filesDir/playlists.json.
 */
object PlaylistRepository {

    private const val FILE_NAME = "playlists.json"

    fun getAllPlaylists(context: Context): List<Playlist> {
        val file = File(context.filesDir, FILE_NAME)
        if (!file.exists()) return emptyList()

        return try {
            val array = JSONArray(file.readText())
            val result = mutableListOf<Playlist>()
            for (i in 0 until array.length()) {
                val obj = array.getJSONObject(i)
                val id = obj.getString("id")
                val name = obj.getString("name")
                val idsArray = obj.optJSONArray("trackIds") ?: JSONArray()
                val trackIds = mutableListOf<Long>()
                for (j in 0 until idsArray.length()) {
                    trackIds.add(idsArray.getLong(j))
                }
                result.add(Playlist(id, name, trackIds))
            }
            result
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun createPlaylist(context: Context, name: String): Playlist {
        val cleanName = name.trim().ifEmpty { "My Playlist" }
        val playlists = getAllPlaylists(context).toMutableList()
        val created = Playlist(
            id = UUID.randomUUID().toString(),
            name = cleanName,
            trackIds = emptyList()
        )
        playlists.add(created)
        saveAll(context, playlists)
        return created
    }

    fun renamePlaylist(context: Context, playlistId: String, newName: String) {
        val cleanName = newName.trim()
        if (cleanName.isEmpty()) return
        val updated = getAllPlaylists(context).map {
            if (it.id == playlistId) it.copy(name = cleanName) else it
        }
        saveAll(context, updated)
    }

    fun deletePlaylist(context: Context, playlistId: String) {
        val updated = getAllPlaylists(context).filterNot { it.id == playlistId }
        saveAll(context, updated)
    }

    fun addTrackToPlaylist(context: Context, playlistId: String, trackId: Long): Boolean {
        var added = false
        val updated = getAllPlaylists(context).map { playlist ->
            if (playlist.id == playlistId && !playlist.trackIds.contains(trackId)) {
                added = true
                playlist.copy(trackIds = playlist.trackIds + trackId)
            } else {
                playlist
            }
        }
        if (added) saveAll(context, updated)
        return added
    }

    fun removeTrackFromPlaylist(context: Context, playlistId: String, trackId: Long) {
        val updated = getAllPlaylists(context).map { playlist ->
            if (playlist.id == playlistId) {
                playlist.copy(trackIds = playlist.trackIds.filterNot { it == trackId })
            } else {
                playlist
            }
        }
        saveAll(context, updated)
    }

    private fun saveAll(context: Context, playlists: List<Playlist>) {
        val array = JSONArray()
        for (playlist in playlists) {
            val obj = JSONObject().apply {
                put("id", playlist.id)
                put("name", playlist.name)
                put("trackIds", JSONArray(playlist.trackIds))
            }
            array.put(obj)
        }
        File(context.filesDir, FILE_NAME).writeText(array.toString())
    }
}
