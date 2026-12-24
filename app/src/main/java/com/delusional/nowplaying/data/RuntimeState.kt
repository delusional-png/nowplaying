package com.delusional.nowplaying.data

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class MediaSnapshot(
    val packageName: String,
    val title: String,
    val artistOrChannel: String,
    val isPlaying: Boolean,
    val artUri: String = ""
)

object RuntimeState {
    private val _isRunning = MutableStateFlow(false)
    val isRunning: StateFlow<Boolean> = _isRunning.asStateFlow()

    private val _currentActivity = MutableStateFlow<ActiveActivity?>(null)
    val currentActivity: StateFlow<ActiveActivity?> = _currentActivity.asStateFlow()

    private val _sdkStatus = MutableStateFlow("Idle")
    val sdkStatus: StateFlow<String> = _sdkStatus.asStateFlow()

    private val _activeMedia = MutableStateFlow<MediaSnapshot?>(null)
    val activeMedia: StateFlow<MediaSnapshot?> = _activeMedia.asStateFlow()

    private val _sessionsVersion = MutableStateFlow(0)
    val sessionsVersion: StateFlow<Int> = _sessionsVersion.asStateFlow()

    fun setRunning(running: Boolean) { _isRunning.value = running }
    fun setCurrentActivity(activity: ActiveActivity?) { _currentActivity.value = activity }
    fun setSdkStatus(status: String) { _sdkStatus.value = status }
    fun setActiveMedia(media: MediaSnapshot?) { _activeMedia.value = media }
    fun notifySessionsUpdated() { _sessionsVersion.value += 1 }
}
