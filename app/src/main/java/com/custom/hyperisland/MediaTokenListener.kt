package com.custom.hyperisland

import android.content.ComponentName
import android.content.Context
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.service.notification.NotificationListenerService
import androidx.core.app.NotificationManagerCompat

/**
 * NotificationListenerService token bridge used to query active system MediaSessions
 * (Spotify, Mi Music, and HyperIsland's built-in AudioPlayerService) without internet access.
 */
class MediaTokenListener : NotificationListenerService() {

    companion object {
        fun isEnabled(context: Context): Boolean {
            return NotificationManagerCompat
                .getEnabledListenerPackages(context)
                .contains(context.packageName)
        }

        fun getActiveMediaControllers(context: Context): List<MediaController> {
            val manager = context.getSystemService(Context.MEDIA_SESSION_SERVICE) as? MediaSessionManager
                ?: return emptyList()
            val tokenComponent = ComponentName(context, MediaTokenListener::class.java)
            return try {
                manager.getActiveSessions(tokenComponent)
            } catch (_: SecurityException) {
                emptyList()
            }
        }
    }
}
