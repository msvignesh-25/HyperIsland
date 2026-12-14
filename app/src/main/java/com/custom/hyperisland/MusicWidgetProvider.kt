package com.custom.hyperisland

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.appwidget.AppWidgetProvider
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.widget.RemoteViews

/**
 * 4x1 Spotify-style compact home screen widget for HyperIsland's 100% offline music player.
 */
class MusicWidgetProvider : AppWidgetProvider() {

    override fun onUpdate(
        context: Context,
        appWidgetManager: AppWidgetManager,
        appWidgetIds: IntArray
    ) {
        for (appWidgetId in appWidgetIds) {
            val views = buildRemoteViews(
                context = context,
                title = lastTitle,
                artist = lastArtist,
                isPlaying = lastIsPlaying,
                artUri = lastArtUri
            )
            appWidgetManager.updateAppWidget(appWidgetId, views)
        }
    }

    override fun onReceive(context: Context, intent: Intent) {
        super.onReceive(context, intent)
        val action = intent.action ?: return
        if (action == ACTION_PLAY_PAUSE || action == ACTION_NEXT || action == ACTION_PREV) {
            val serviceIntent = Intent(context, AudioPlayerService::class.java).apply {
                this.action = action
            }
            try {
                context.startService(serviceIntent)
            } catch (_: Exception) {
                val launchIntent = Intent(context, MainActivity::class.java).apply {
                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
                }
                context.startActivity(launchIntent)
            }
        }
    }

    companion object {
        const val ACTION_PLAY_PAUSE = "com.custom.hyperisland.WIDGET_PLAY_PAUSE"
        const val ACTION_NEXT = "com.custom.hyperisland.WIDGET_NEXT"
        const val ACTION_PREV = "com.custom.hyperisland.WIDGET_PREV"

        @Volatile
        private var lastTitle: String = "HyperIsland Player"
        @Volatile
        private var lastArtist: String = "Offline Library"
        @Volatile
        private var lastIsPlaying: Boolean = false
        @Volatile
        private var lastArtUri: Uri? = null

        fun updateAllWidgets(
            context: Context,
            title: String?,
            artist: String?,
            isPlaying: Boolean,
            artUri: Uri?
        ) {
            lastTitle = title?.takeIf { it.isNotBlank() } ?: "HyperIsland Player"
            lastArtist = artist?.takeIf { it.isNotBlank() } ?: "Offline Library"
            lastIsPlaying = isPlaying
            lastArtUri = artUri

            val appWidgetManager = AppWidgetManager.getInstance(context)
            val component = ComponentName(context, MusicWidgetProvider::class.java)
            val ids = appWidgetManager.getAppWidgetIds(component)
            if (ids.isEmpty()) return

            val views = buildRemoteViews(
                context = context,
                title = lastTitle,
                artist = lastArtist,
                isPlaying = lastIsPlaying,
                artUri = lastArtUri
            )
            appWidgetManager.updateAppWidget(ids, views)
        }

        private fun buildRemoteViews(
            context: Context,
            title: String,
            artist: String,
            isPlaying: Boolean,
            artUri: Uri?
        ): RemoteViews {
            val views = RemoteViews(context.packageName, R.layout.widget_music_4x1)
            views.setTextViewText(R.id.widget_title, title)
            views.setTextViewText(R.id.widget_artist, artist)
            views.setImageViewResource(
                R.id.widget_btn_play_pause,
                if (isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play
            )

            val bitmap = artUri?.let { loadScaledArtwork(context, it) }
            if (bitmap != null) {
                views.setImageViewBitmap(R.id.widget_album_art, bitmap)
            } else {
                views.setImageViewResource(R.id.widget_album_art, R.drawable.ic_music_note)
            }

            // Open MainActivity when tapping info or artwork
            val openAppIntent = Intent(context, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            }
            val openAppPending = PendingIntent.getActivity(
                context,
                10,
                openAppIntent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
            views.setOnClickPendingIntent(R.id.widget_info_area, openAppPending)
            views.setOnClickPendingIntent(R.id.widget_album_art, openAppPending)

            views.setOnClickPendingIntent(
                R.id.widget_btn_prev,
                actionPendingIntent(context, ACTION_PREV, 11)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_play_pause,
                actionPendingIntent(context, ACTION_PLAY_PAUSE, 12)
            )
            views.setOnClickPendingIntent(
                R.id.widget_btn_next,
                actionPendingIntent(context, ACTION_NEXT, 13)
            )

            return views
        }

        fun updateProgressOnly(context: Context, positionMs: Long, durationMs: Long) {
            val manager = AppWidgetManager.getInstance(context)
            val ids = manager.getAppWidgetIds(ComponentName(context, MusicWidgetProvider::class.java))
            if (ids.isEmpty()) return
            val progress = if (durationMs > 0L) {
                ((positionMs * 1000L) / durationMs).toInt().coerceIn(0, 1000)
            } else {
                0
            }
            val views = RemoteViews(context.packageName, R.layout.widget_music_4x1)
            views.setProgressBar(R.id.widget_progress, 1000, progress, false)
            manager.partiallyUpdateAppWidget(ids, views)
        }

        private fun actionPendingIntent(
            context: Context,
            action: String,
            requestCode: Int
        ): PendingIntent {
            val intent = Intent(context, MusicWidgetProvider::class.java).apply {
                this.action = action
            }
            return PendingIntent.getBroadcast(
                context,
                requestCode,
                intent,
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
            )
        }

        private fun loadScaledArtwork(context: Context, uri: Uri): Bitmap? {
            return try {
                val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, opts)
                }
                val maxDim = maxOf(opts.outWidth, opts.outHeight)
                val sampleSize = if (maxDim > 128) (maxDim / 128).coerceAtLeast(1) else 1
                val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
                context.contentResolver.openInputStream(uri)?.use {
                    BitmapFactory.decodeStream(it, null, decodeOpts)
                }
            } catch (_: Exception) {
                null
            }
        }
    }
}
