package com.delusional.nowplaying.data

enum class ActivityKind(val discordType: Int, val verb: String) {
    PLAYING(0, "Playing"),
    LISTENING(2, "Listening to"),
    WATCHING(3, "Watching")
}

data class ActiveActivity(
    val packageName: String,
    val displayName: String,
    val details: String,
    val state: String,
    val kind: ActivityKind,
    val startTimeMs: Long
)

data class SessionRecord(
    val packageName: String,
    val displayName: String,
    val kind: ActivityKind,
    val startTimeMs: Long,
    val endTimeMs: Long
) {
    val durationMs: Long get() = (endTimeMs - startTimeMs).coerceAtLeast(0L)
}

data class AppOverride(
    val packageName: String,
    val enabled: Boolean = true,
    val forceGame: Boolean = false,
    val customName: String = "",
    val customDetails: String = "",
    val customImageUrl: String = ""
)

data class InstalledAppEntry(
    val packageName: String,
    val label: String,
    val isSystemGame: Boolean,
    val isMediaApp: Boolean
)
