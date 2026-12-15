package com.custom.hyperisland

import android.content.ContentResolver
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.os.Build
import android.util.LruCache
import android.util.Size
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/**
 * In-memory LruCache for song/album thumbnails loaded asynchronously on Dispatchers.IO
 * with MediaMetadataRetriever ID3 embeddedPicture fallback.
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
        context: Context,
        trackId: Long,
        artUri: Uri?,
        contentUri: Uri
    ): Bitmap? {
        cache.get(trackId)?.let { return it }

        val bitmap = withContext(Dispatchers.IO) {
            val resolver: ContentResolver = context.contentResolver
            var bmp: Bitmap? = null

            // 1. Try MediaStore loadThumbnail on API 29+
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && artUri != null) {
                bmp = try {
                    resolver.loadThumbnail(artUri, Size(256, 256), null)
                } catch (_: Exception) {
                    null
                }
            } else if (artUri != null) {
                bmp = try {
                    resolver.openInputStream(artUri)?.use { stream ->
                        BitmapFactory.decodeStream(stream)
                    }
                } catch (_: Exception) {
                    null
                }
            }

            // 2. Fallback to MediaMetadataRetriever embeddedPicture downsampled to 128x128
            if (bmp == null) {
                val retriever = MediaMetadataRetriever()
                try {
                    retriever.setDataSource(context, contentUri)
                    val embedded = retriever.embeddedPicture
                    if (embedded != null && embedded.isNotEmpty()) {
                        val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                        BitmapFactory.decodeByteArray(embedded, 0, embedded.size, opts)
                        var inSample = 1
                        while ((opts.outWidth / inSample) > 256 || (opts.outHeight / inSample) > 256) {
                            inSample *= 2
                        }
                        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = inSample }
                        val raw = BitmapFactory.decodeByteArray(embedded, 0, embedded.size, decodeOpts)
                        if (raw != null) {
                            bmp = Bitmap.createScaledBitmap(raw, 128, 128, true)
                            if (bmp !== raw) raw.recycle()
                        }
                    }
                } catch (_: Exception) {
                    null
                } finally {
                    try { retriever.release() } catch (_: Exception) {}
                }
            }
            bmp
        }

        if (bitmap != null) {
            cache.put(trackId, bitmap)
        }
        return bitmap
    }
}
