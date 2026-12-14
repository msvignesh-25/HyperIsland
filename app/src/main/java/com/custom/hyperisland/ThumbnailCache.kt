package com.custom.hyperisland

import android.content.ContentResolver
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * In-memory LruCache for song/album thumbnails loaded asynchronously on Dispatchers.IO.
 */
object ThumbnailCache {
    private val maxMemoryKb = (Runtime.getRuntime().maxMemory() / 1024L).toInt()
    private val cacheSizeKb = (maxMemoryKb / 8).coerceAtLeast(4096)

    private val cache = object : LruCache<Long, Bitmap>(cacheSizeKb) {
        override fun sizeOf(key: Long, value: Bitmap): Int {
            return value.byteCount / 1024
        }
    }

    fun getCached(trackId: Long): Bitmap? = cache.get(trackId)

    suspend fun loadThumbnail(
        resolver: ContentResolver,
        trackId: Long,
        artUri: Uri?,
        contentUri: Uri
    ): Bitmap? {
        cache.get(trackId)?.let { return it }

        val bitmap = withContext(Dispatchers.IO) {
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    val targetUri = artUri ?: contentUri
                    resolver.loadThumbnail(targetUri, Size(256, 256), null)
                } else {
                    artUri?.let { uri ->
                        resolver.openInputStream(uri)?.use { stream ->
                            BitmapFactory.decodeStream(stream)
                        }
                    }
                }
            } catch (_: Exception) {
                null
            }
        }

        if (bitmap != null) {
            cache.put(trackId, bitmap)
        }
        return bitmap
    }
}
