package com.delusional.nowplaying.service

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.app.usage.UsageEvents
import android.app.usage.UsageStatsManager
import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import com.delusional.nowplaying.MainActivity
import com.delusional.nowplaying.data.ActiveActivity
import com.delusional.nowplaying.data.ActivityKind
import com.delusional.nowplaying.data.PrefsStore
import com.delusional.nowplaying.data.RuntimeState
import com.delusional.nowplaying.data.SessionRecord
import com.delusional.nowplaying.discord.DiscordBridge
import com.delusional.nowplaying.util.SystemChecks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class PresenceService : Service() {

    companion object {
        const val ACTION_START = "com.delusional.nowplaying.START"
        const val ACTION_STOP = "com.delusional.nowplaying.STOP"
        private const val CHANNEL_ID = "nowplaying_presence_channel"
        private const val NOTIF_ID = 1001

        fun start(context: Context) {
            val intent = Intent(context, PresenceService::class.java).setAction(ACTION_START)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, PresenceService::class.java).setAction(ACTION_STOP)
            context.startService(intent)
        }
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var pollJob: Job? = null
    private var callbackJob: Job? = null

    private lateinit var prefs: PrefsStore
    private lateinit var pill: FloatingPillController
    private var launchers: Set<String> = emptySet()

    private var lastForegroundPkg: String? = null
    private var currentActivity: ActiveActivity? = null

    override fun onCreate() {
        super.onCreate()
        prefs = PrefsStore(this)
        pill = FloatingPillController(this)
        launchers = SystemChecks.getDefaultLauncherPackages(this)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopTracking()
            stopSelf()
            return START_NOT_STICKY
        }

        startForeground(NOTIF_ID, buildNotification("Waiting for app or game…"))
        RuntimeState.setRunning(true)
        DiscordBridge.init(prefs.discordAppId)
        startLoops()
        return START_STICKY
    }

    override fun onDestroy() {
        stopTracking()
        scope.cancel()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun stopTracking() {
        pollJob?.cancel()
        callbackJob?.cancel()
        finalizeCurrentSession()
        DiscordBridge.clearPresence()
        pill.hide()
        RuntimeState.setCurrentActivity(null)
        RuntimeState.setRunning(false)
        RuntimeState.setSdkStatus("Stopped")
    }

    private fun startLoops() {
        callbackJob?.cancel()
        callbackJob = scope.launch {
            while (isActive) {
                DiscordBridge.runCallbacks()
                RuntimeState.setSdkStatus(DiscordBridge.getLastStatus())
                delay(500L)
            }
        }

        pollJob?.cancel()
        pollJob = scope.launch {
            while (isActive) {
                tick()
                delay(2000L)
            }
        }
    }

    private fun tick() {
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!power.isInteractive) {
            val media = RuntimeState.activeMedia.value
            if (prefs.trackBackgroundMedia && media != null && media.isPlaying && media.packageName in SystemChecks.MUSIC_PACKAGES) {
                applyDetectedActivity(buildMediaActivity(media.packageName, media.title, media.artistOrChannel, ActivityKind.LISTENING))
            } else {
                clearIfActive()
            }
            return
        }

        val fgPkg = detectForegroundPackage() ?: lastForegroundPkg
        if (fgPkg != null) {
            lastForegroundPkg = fgPkg
        }

        val detected = resolveActivity(fgPkg)
        if (detected == null) {
            clearIfActive()
        } else {
            applyDetectedActivity(detected)
        }
    }

    private fun detectForegroundPackage(): String? {
        if (!SystemChecks.hasUsageAccess(this)) return null
        val usm = getSystemService(Context.USAGE_STATS_SERVICE) as UsageStatsManager
        val end = System.currentTimeMillis()
        val start = end - 15_000L
        val events = usm.queryEvents(start, end)
        val event = UsageEvents.Event()
        var latestPkg: String? = null
        while (events.hasNextEvent()) {
            events.getNextEvent(event)
            val isResumed = event.eventType == UsageEvents.Event.ACTIVITY_RESUMED ||
                @Suppress("DEPRECATION")
                (event.eventType == UsageEvents.Event.MOVE_TO_FOREGROUND)
            if (isResumed && !event.packageName.isNullOrBlank()) {
                latestPkg = event.packageName
            }
        }
        return latestPkg
    }

    private fun resolveActivity(fgPkg: String?): ActiveActivity? {
        val overrides = prefs.getOverrides()
        val media = RuntimeState.activeMedia.value

        val isIgnoredFg = fgPkg == null ||
            fgPkg == packageName ||
            fgPkg == "com.android.systemui" ||
            fgPkg in launchers

        if (!isIgnoredFg && fgPkg != null) {
            val ov = overrides[fgPkg]
            if (ov != null && !ov.enabled) {
                return checkBackgroundMedia(media)
            }

            val appInfo = runCatching { packageManager.getApplicationInfo(fgPkg, 0) }.getOrNull()
            val defaultLabel = appInfo?.let { packageManager.getApplicationLabel(it).toString() } ?: fgPkg
            val isGame = (ov?.forceGame == true) || (appInfo != null && SystemChecks.isSystemGame(appInfo))
            val isVideo = fgPkg in SystemChecks.VIDEO_PACKAGES
            val isMusic = fgPkg in SystemChecks.MUSIC_PACKAGES

            val shouldTrack = isGame || isVideo || isMusic || prefs.trackAllApps || (ov?.forceGame == true)
            if (shouldTrack) {
                val displayName = ov?.customName?.takeIf { it.isNotBlank() } ?: defaultLabel
                val kind = when {
                    isGame -> ActivityKind.PLAYING
                    isVideo -> ActivityKind.WATCHING
                    isMusic -> ActivityKind.LISTENING
                    else -> ActivityKind.PLAYING
                }

                val mediaMatches = media != null && media.isPlaying && media.packageName == fgPkg
                val details = when {
                    ov?.customDetails?.isNotBlank() == true -> ov.customDetails
                    mediaMatches && media!!.title.isNotBlank() -> media.title
                    isVideo -> "Watching $displayName"
                    isMusic -> "Listening on $displayName"
                    else -> "On Android"
                }
                val state = when {
                    mediaMatches && media!!.artistOrChannel.isNotBlank() -> media.artistOrChannel
                    isGame -> "Playing on Android"
                    else -> ""
                }

                val existing = currentActivity
                val startTime = if (existing != null && existing.packageName == fgPkg && existing.details == details) {
                    existing.startTimeMs
                } else {
                    System.currentTimeMillis()
                }

                return ActiveActivity(
                    packageName = fgPkg,
                    displayName = displayName,
                    details = details,
                    state = state,
                    kind = kind,
                    startTimeMs = startTime
                )
            }
        }

        return checkBackgroundMedia(media)
    }

    private fun checkBackgroundMedia(media: com.delusional.nowplaying.data.MediaSnapshot?): ActiveActivity? {
        if (!prefs.trackBackgroundMedia || media == null || !media.isPlaying) return null
        val pkg = media.packageName
        if (pkg.isBlank()) return null
        val kind = if (pkg in SystemChecks.VIDEO_PACKAGES) ActivityKind.WATCHING else ActivityKind.LISTENING
        return buildMediaActivity(pkg, media.title, media.artistOrChannel, kind)
    }

    private fun buildMediaActivity(
        pkg: String,
        title: String,
        artist: String,
        kind: ActivityKind
    ): ActiveActivity {
        val ov = prefs.getOverrides()[pkg]
        val appInfo = runCatching { packageManager.getApplicationInfo(pkg, 0) }.getOrNull()
        val label = ov?.customName?.takeIf { it.isNotBlank() }
            ?: appInfo?.let { packageManager.getApplicationLabel(it).toString() }
            ?: pkg
        val details = title.ifBlank { label }
        val existing = currentActivity
        val startTime = if (existing != null && existing.packageName == pkg && existing.details == details) {
            existing.startTimeMs
        } else {
            System.currentTimeMillis()
        }
        return ActiveActivity(
            packageName = pkg,
            displayName = label,
            details = details,
            state = artist,
            kind = kind,
            startTimeMs = startTime
        )
    }

    private fun applyDetectedActivity(next: ActiveActivity) {
        val prev = currentActivity
        val changed = prev == null ||
            prev.packageName != next.packageName ||
            prev.displayName != next.displayName ||
            prev.details != next.details ||
            prev.state != next.state ||
            prev.kind != next.kind

        if (changed) {
            if (prev != null && prev.packageName != next.packageName) {
                finalizeCurrentSession()
            }
            currentActivity = next
            RuntimeState.setCurrentActivity(next)

            val ov = prefs.getOverrides()[next.packageName]
            DiscordBridge.updatePresence(
                activityType = next.kind.discordType,
                name = next.displayName,
                details = next.details,
                state = next.state,
                startTimeMs = next.startTimeMs,
                largeImage = ov?.customImageUrl ?: "",
                largeText = next.displayName
            )
            updateNotification("${next.kind.verb} ${next.displayName}" +
                if (next.details.isNotBlank() && next.details != next.displayName) " • ${next.details}" else "")
        }

        pill.update(currentActivity, prefs.showFloatingPill)
    }

    private fun clearIfActive() {
        if (currentActivity != null) {
            finalizeCurrentSession()
            currentActivity = null
            RuntimeState.setCurrentActivity(null)
            DiscordBridge.clearPresence()
            updateNotification("Idle — waiting for a game or app")
        }
        pill.hide()
    }

    private fun finalizeCurrentSession() {
        val active = currentActivity ?: return
        val now = System.currentTimeMillis()
        prefs.appendSession(
            SessionRecord(
                packageName = active.packageName,
                displayName = active.displayName,
                kind = active.kind,
                startTimeMs = active.startTimeMs,
                endTimeMs = now
            )
        )
        RuntimeState.notifySessionsUpdated()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Discord Presence Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Shows the current game or app being broadcast to Discord"
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(content: String): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, PresenceService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle("NowPlaying • Discord")
            .setContentText(content)
            .setOngoing(true)
            .setContentIntent(openIntent)
            .addAction(android.R.drawable.ic_menu_close_clear_cancel, "Stop", stopIntent)
            .build()
    }

    private fun updateNotification(content: String) {
        val nm = getSystemService(NotificationManager::class.java)
        nm.notify(NOTIF_ID, buildNotification(content))
    }
}
