package com.delusional.nowplaying.service

import android.content.ComponentName
import android.content.Context
import android.media.MediaMetadata
import android.media.session.MediaController
import android.media.session.MediaSessionManager
import android.media.session.PlaybackState
import android.service.notification.NotificationListenerService
import android.service.notification.StatusBarNotification
import com.delusional.nowplaying.data.MediaSnapshot
import com.delusional.nowplaying.data.RuntimeState

class MediaMonitorService : NotificationListenerService() {

    private var sessionManager: MediaSessionManager? = null
    private val sessionsListener = MediaSessionManager.OnActiveSessionsChangedListener { controllers ->
        refreshFromControllers(controllers)
    }

    override fun onListenerConnected() {
        super.onListenerConnected()
        try {
            sessionManager = getSystemService(Context.MEDIA_SESSION_SERVICE) as MediaSessionManager
            val comp = ComponentName(this, MediaMonitorService::class.java)
            sessionManager?.addOnActiveSessionsChangedListener(sessionsListener, comp)
            refreshFromControllers(sessionManager?.getActiveSessions(comp))
        } catch (_: Throwable) {
        }
    }

    override fun onListenerDisconnected() {
        super.onListenerDisconnected()
        try {
            sessionManager?.removeOnActiveSessionsChangedListener(sessionsListener)
        } catch (_: Throwable) {
        }
        RuntimeState.setActiveMedia(null)
    }

    override fun onNotificationPosted(sbn: StatusBarNotification?) {
        super.onNotificationPosted(sbn)
        pollActiveSessions()
    }

    override fun onNotificationRemoved(sbn: StatusBarNotification?) {
        super.onNotificationRemoved(sbn)
        pollActiveSessions()
    }

    private fun pollActiveSessions() {
        try {
            val comp = ComponentName(this, MediaMonitorService::class.java)
            refreshFromControllers(sessionManager?.getActiveSessions(comp))
        } catch (_: Throwable) {
        }
    }

    private fun refreshFromControllers(controllers: List<MediaController>?) {
        if (controllers.isNullOrEmpty()) {
            RuntimeState.setActiveMedia(null)
            return
        }

        val playing = controllers.firstOrNull { ctrl ->
            ctrl.playbackState?.state == PlaybackState.STATE_PLAYING
        }

        if (playing == null) {
            RuntimeState.setActiveMedia(null)
            return
        }

        val meta = playing.metadata
        val title = meta?.getString(MediaMetadata.METADATA_KEY_TITLE)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_TITLE)
            ?: ""
        val artist = meta?.getString(MediaMetadata.METADATA_KEY_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ARTIST)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_SUBTITLE)
            ?: ""
        val rawArt = meta?.getString(MediaMetadata.METADATA_KEY_ART_URI)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_ALBUM_ART_URI)
            ?: meta?.getString(MediaMetadata.METADATA_KEY_DISPLAY_ICON_URI)
            ?: ""
        val httpArt = if (rawArt.startsWith("https://") || rawArt.startsWith("http://")) rawArt else ""

        RuntimeState.setActiveMedia(
            MediaSnapshot(
                packageName = playing.packageName ?: "",
                title = title.trim(),
                artistOrChannel = artist.trim(),
                isPlaying = true,
                artUri = httpArt
            )
        )
    }
}
