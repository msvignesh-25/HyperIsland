package com.custom.hyperisland

import android.Manifest
import android.content.ContentUris
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.MediaStore
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata

data class AudioTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String,
    val durationMs: Long,
    val contentUri: Uri,
    val albumArtUri: Uri?,
    val dateAddedSec: Long
) {
    fun toMediaItem(): MediaItem {
        val metadata = MediaMetadata.Builder()
            .setTitle(title)
            .setArtist(artist)
            .setAlbumTitle(album)
            .setArtworkUri(albumArtUri)
            .build()
        return MediaItem.Builder()
            .setMediaId(id.toString())
            .setUri(contentUri)
            .setMediaMetadata(metadata)
            .build()
    }
}

enum class TrackSortOrder(val label: String) {
    TITLE_ASC("A–Z"),
    ARTIST_ASC("Artist"),
    DATE_ADDED_DESC("Recent"),
    DURATION_DESC("Length")
}

object LocalMusicRepository {

    fun requiredAudioPermission(): String {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.READ_MEDIA_AUDIO
        } else {
            Manifest.permission.READ_EXTERNAL_STORAGE
        }
    }

    fun hasAudioPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            requiredAudioPermission()
        ) == PackageManager.PERMISSION_GRANTED
    }

    private const val PREFS_NAME = "hyper_island_prefs"
    private const val KEY_HIDE_JUNK_AUDIO = "hide_junk_audio"

    fun isHideJunkAudioEnabled(context: Context): Boolean {
        return context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .getBoolean(KEY_HIDE_JUNK_AUDIO, true)
    }

    fun setHideJunkAudioEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
            .edit()
            .putBoolean(KEY_HIDE_JUNK_AUDIO, enabled)
            .apply()
    }

    fun scanLocalAudio(context: Context): List<AudioTrack> {
        if (!hasAudioPermission(context)) return emptyList()

        val hideJunk = isHideJunkAudioEnabled(context)
        val tracks = mutableListOf<AudioTrack>()
        val collection = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        } else {
            MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
        }

        val pathColumn = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            MediaStore.Audio.Media.RELATIVE_PATH
        } else {
            @Suppress("DEPRECATION")
            MediaStore.Audio.Media.DATA
        }

        val projection = arrayOf(
            MediaStore.Audio.Media._ID,
            MediaStore.Audio.Media.TITLE,
            MediaStore.Audio.Media.ARTIST,
            MediaStore.Audio.Media.ALBUM,
            MediaStore.Audio.Media.ALBUM_ID,
            MediaStore.Audio.Media.DURATION,
            MediaStore.Audio.Media.DATE_ADDED,
            MediaStore.Audio.Media.DISPLAY_NAME,
            pathColumn
        )

        val selection = "${MediaStore.Audio.Media.IS_MUSIC} != 0 AND ${MediaStore.Audio.Media.DURATION} > 1000"
        val sortOrder = "${MediaStore.Audio.Media.TITLE} ASC"

        context.contentResolver.query(
            collection,
            projection,
            selection,
            null,
            sortOrder
        )?.use { cursor ->
            val idCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media._ID)
            val titleCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.TITLE)
            val artistCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ARTIST)
            val albumCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM)
            val albumIdCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.ALBUM_ID)
            val durationCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DURATION)
            val dateCol = cursor.getColumnIndexOrThrow(MediaStore.Audio.Media.DATE_ADDED)
            val displayNameCol = cursor.getColumnIndex(MediaStore.Audio.Media.DISPLAY_NAME)
            val pathCol = cursor.getColumnIndex(pathColumn)

            val artBaseUri = Uri.parse("content://media/external/audio/albumart")

            while (cursor.moveToNext()) {
                val durationMs = cursor.getLong(durationCol)
                val displayName = if (displayNameCol >= 0) cursor.getString(displayNameCol) ?: "" else ""
                val path = if (pathCol >= 0) cursor.getString(pathCol) ?: "" else ""

                if (hideJunk) {
                    if (durationMs < 30_000L) continue
                    if (displayName.startsWith("AUD", ignoreCase = true)) continue
                    if (path.contains("call", ignoreCase = true) ||
                        path.contains("recordings", ignoreCase = true) ||
                        path.contains("sound_recorder", ignoreCase = true)
                    ) {
                        continue
                    }
                }

                val id = cursor.getLong(idCol)
                val title = cursor.getString(titleCol)?.takeIf { it.isNotBlank() } ?: "Unknown Track"
                val rawArtist = cursor.getString(artistCol)
                val artist = if (rawArtist.isNullOrBlank() || rawArtist == "<unknown>") {
                    "Unknown Artist"
                } else {
                    rawArtist
                }
                val album = cursor.getString(albumCol) ?: "Unknown Album"
                val albumId = cursor.getLong(albumIdCol)
                val dateAdded = cursor.getLong(dateCol)

                val contentUri = ContentUris.withAppendedId(
                    MediaStore.Audio.Media.EXTERNAL_CONTENT_URI,
                    id
                )
                val artUri = if (albumId > 0) {
                    ContentUris.withAppendedId(artBaseUri, albumId)
                } else {
                    null
                }

                tracks.add(
                    AudioTrack(
                        id = id,
                        title = title,
                        artist = artist,
                        album = album,
                        durationMs = durationMs,
                        contentUri = contentUri,
                        albumArtUri = artUri,
                        dateAddedSec = dateAdded
                    )
                )
            }
        }
        return tracks
    }

    fun filterAndSort(
        tracks: List<AudioTrack>,
        query: String,
        sort: TrackSortOrder
    ): List<AudioTrack> {
        val trimmed = query.trim().lowercase()
        val filtered = if (trimmed.isEmpty()) {
            tracks
        } else {
            tracks.filter {
                it.title.lowercase().contains(trimmed) ||
                    it.artist.lowercase().contains(trimmed) ||
                    it.album.lowercase().contains(trimmed)
            }
        }
        return when (sort) {
            TrackSortOrder.TITLE_ASC -> filtered.sortedWith(
                compareBy<AudioTrack>(
                    { if (indexBucketChar(it.title) == '#') 0 else 1 },
                    { it.title.lowercase() }
                )
            )
            TrackSortOrder.ARTIST_ASC -> filtered.sortedBy { it.artist.lowercase() }
            TrackSortOrder.DATE_ADDED_DESC -> filtered.sortedByDescending { it.dateAddedSec }
            TrackSortOrder.DURATION_DESC -> filtered.sortedByDescending { it.durationMs }
        }
    }

    fun indexBucketChar(title: String): Char {
        val first = title.trimStart().firstOrNull()?.uppercaseChar() ?: return '#'
        return if (first in 'A'..'Z') first else '#'
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000).coerceAtLeast(0)
        val minutes = totalSec / 60
        val seconds = totalSec % 60
        return "%d:%02d".format(minutes, seconds)
    }
}
