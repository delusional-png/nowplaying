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
import com.delusional.nowplaying.data.MediaSnapshot
import com.delusional.nowplaying.data.PrefsStore
import com.delusional.nowplaying.data.RuntimeState
import com.delusional.nowplaying.data.SessionRecord
import com.delusional.nowplaying.discord.DiscordBridge
import com.delusional.nowplaying.util.IconResolver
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

        // Keep an active game sticky for 90s if you briefly switch to Discord/browser/another app
        private const val GAME_STICKY_GRACE_MS = 90_000L
        // Keep session start timestamps warm for 3 minutes so alt-tabbing doesn't reset the timer
        private const val TIMER_RESUME_WINDOW_MS = 180_000L

        private val DISCORD_PACKAGES = setOf(
            "com.discord",
            "com.discord.canary",
            "com.discord.ptb"
        )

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
    private var lastPushedImageUrl: String = ""

    // Sticky game state so brief app switches don't kill your game status
    private var stickyGamePkg: String? = null
    private var stickyGameLastSeenMs: Long = 0L

    // Remember recent session start times per package so switching back keeps your timer
    private data class CachedStart(val startMs: Long, val lastSeenMs: Long)
    private val recentStarts = mutableMapOf<String, CachedStart>()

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
        stickyGamePkg = null
        lastPushedImageUrl = ""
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
        val now = System.currentTimeMillis()
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!power.isInteractive) {
            val media = RuntimeState.activeMedia.value
            if (prefs.trackBackgroundMedia && media != null && media.isPlaying && media.packageName in SystemChecks.MUSIC_PACKAGES) {
                applyDetectedActivity(
                    buildMediaActivity(media.packageName, media.title, media.artistOrChannel, ActivityKind.LISTENING, now),
                    media.artUri
                )
            } else {
                clearIfActive()
            }
            return
        }

        val fgPkg = detectForegroundPackage() ?: lastForegroundPkg
        if (fgPkg != null) {
            lastForegroundPkg = fgPkg
        }

        val (detected, preferredArtUrl) = resolveActivity(fgPkg, now)
        if (detected == null) {
            clearIfActive()
        } else {
            applyDetectedActivity(detected, preferredArtUrl)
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

    private fun getOrResumeStartTime(pkg: String, now: Long): Long {
        val existing = recentStarts[pkg]
        val startMs = if (existing != null && (now - existing.lastSeenMs) <= TIMER_RESUME_WINDOW_MS) {
            existing.startMs
        } else {
            now
        }
        recentStarts[pkg] = CachedStart(startMs, now)
        return startMs
    }

    private fun resolveActivity(fgPkg: String?, now: Long): Pair<ActiveActivity?, String> {
        val overrides = prefs.getOverrides()
        val media = RuntimeState.activeMedia.value

        // Ignore NowPlaying itself, SystemUI, Discord (so checking your profile never breaks status!), and Home launcher
        val isUtilityFg = fgPkg == null ||
            fgPkg == packageName ||
            fgPkg == "com.android.systemui" ||
            fgPkg in DISCORD_PACKAGES ||
            fgPkg in launchers

        // Check if the foreground app is a game
        val fgOv = fgPkg?.let { overrides[it] }
        val fgInfo = if (!isUtilityFg && fgPkg != null) {
            runCatching { packageManager.getApplicationInfo(fgPkg, 0) }.getOrNull()
        } else null
        val fgEnabled = fgOv?.enabled != false
        val fgIsGame = !isUtilityFg && fgPkg != null && fgEnabled &&
            ((fgOv?.forceGame == true) || (fgInfo != null && SystemChecks.isSystemGame(fgInfo)))

        if (fgIsGame && fgPkg != null) {
            stickyGamePkg = fgPkg
            stickyGameLastSeenMs = now
        }

        // If we have an active sticky game within the grace window, keep the game primary
        // and BUNDLE any active media or secondary app onto it instead of flickering!
        val activeSticky = stickyGamePkg?.takeIf { (now - stickyGameLastSeenMs) <= GAME_STICKY_GRACE_MS }
        if (activeSticky != null && (isUtilityFg || !fgIsGame)) {
            val gameOv = overrides[activeSticky]
            if (gameOv?.enabled != false) {
                return buildBundledGameActivity(activeSticky, fgPkg, isUtilityFg, media, overrides, now)
            }
        } else if (activeSticky == null) {
            stickyGamePkg = null
        }

        if (fgIsGame && fgPkg != null) {
            return buildBundledGameActivity(fgPkg, null, true, media, overrides, now)
        }

        if (!isUtilityFg && fgPkg != null && fgEnabled) {
            val defaultLabel = fgInfo?.let { packageManager.getApplicationLabel(it).toString() } ?: fgPkg
            val isVideo = fgPkg in SystemChecks.VIDEO_PACKAGES
            val isMusic = fgPkg in SystemChecks.MUSIC_PACKAGES
            val mediaMatches = media != null && media.isPlaying && media.packageName == fgPkg

            val shouldTrack = isVideo || isMusic || mediaMatches || prefs.trackAllApps
            if (shouldTrack) {
                val displayName = fgOv?.customName?.takeIf { it.isNotBlank() } ?: defaultLabel
                val kind = when {
                    isVideo -> ActivityKind.WATCHING
                    isMusic -> ActivityKind.LISTENING
                    else -> ActivityKind.PLAYING
                }

                val details = when {
                    fgOv?.customDetails?.isNotBlank() == true -> fgOv.customDetails
                    mediaMatches && media!!.title.isNotBlank() -> media.title
                    else -> ""
                }
                val state = when {
                    mediaMatches && media!!.artistOrChannel.isNotBlank() -> media.artistOrChannel
                    else -> ""
                }
                val artUrl = if (mediaMatches) media!!.artUri else ""

                return Pair(
                    ActiveActivity(
                        packageName = fgPkg,
                        displayName = displayName,
                        details = details,
                        state = state,
                        kind = kind,
                        startTimeMs = getOrResumeStartTime(fgPkg, now)
                    ),
                    artUrl
                )
            }
        }

        // Fall back to background media (e.g., Spotify/YouTube/Firefox playing while on Home/Discord)
        if (prefs.trackBackgroundMedia && media != null && media.isPlaying && media.packageName.isNotBlank()) {
            val kind = when (media.packageName) {
                in SystemChecks.VIDEO_PACKAGES -> ActivityKind.WATCHING
                in SystemChecks.MUSIC_PACKAGES -> ActivityKind.LISTENING
                else -> ActivityKind.PLAYING
            }
            return Pair(
                buildMediaActivity(media.packageName, media.title, media.artistOrChannel, kind, now),
                media.artUri
            )
        }

        // If user just opened Discord to check their profile, keep previous activity alive briefly
        if (fgPkg in DISCORD_PACKAGES && currentActivity != null) {
            return Pair(currentActivity, lastPushedImageUrl)
        }

        return Pair(null, "")
    }

    private fun buildBundledGameActivity(
        gamePkg: String,
        secondaryFgPkg: String?,
        isUtilityFg: Boolean,
        media: MediaSnapshot?,
        overrides: Map<String, com.delusional.nowplaying.data.AppOverride>,
        now: Long
    ): Pair<ActiveActivity, String> {
        val ov = overrides[gamePkg]
        val appInfo = runCatching { packageManager.getApplicationInfo(gamePkg, 0) }.getOrNull()
        val defaultLabel = appInfo?.let { packageManager.getApplicationLabel(it).toString() } ?: gamePkg
        val displayName = ov?.customName?.takeIf { it.isNotBlank() } ?: defaultLabel

        // Clean card: NO "On Android" / "Playing on Android"!
        // Only show a subtitle if the user set a custom one OR if media / another app is bundled.
        var details = ov?.customDetails?.trim() ?: ""
        var state = ""

        if (media != null && media.isPlaying && media.packageName != gamePkg && media.title.isNotBlank()) {
            if (details.isBlank()) {
                details = "🎵 ${media.title}"
            } else {
                state = "🎵 ${media.title}"
            }
            if (state.isBlank() && media.artistOrChannel.isNotBlank()) {
                state = media.artistOrChannel
            }
        } else if (!isUtilityFg && secondaryFgPkg != null && secondaryFgPkg != gamePkg) {
            val secInfo = runCatching { packageManager.getApplicationInfo(secondaryFgPkg, 0) }.getOrNull()
            val secLabel = overrides[secondaryFgPkg]?.customName?.takeIf { it.isNotBlank() }
                ?: secInfo?.let { packageManager.getApplicationLabel(it).toString() }
            if (!secLabel.isNullOrBlank() && details.isBlank()) {
                details = "Also in $secLabel"
            }
        }

        return Pair(
            ActiveActivity(
                packageName = gamePkg,
                displayName = displayName,
                details = details,
                state = state,
                kind = ActivityKind.PLAYING,
                startTimeMs = getOrResumeStartTime(gamePkg, now)
            ),
            ""
        )
    }

    private fun buildMediaActivity(
        pkg: String,
        title: String,
        artist: String,
        kind: ActivityKind,
        now: Long
    ): ActiveActivity {
        val ov = prefs.getOverrides()[pkg]
        val appInfo = runCatching { packageManager.getApplicationInfo(pkg, 0) }.getOrNull()
        val label = ov?.customName?.takeIf { it.isNotBlank() }
            ?: appInfo?.let { packageManager.getApplicationLabel(it).toString() }
            ?: pkg
        return ActiveActivity(
            packageName = pkg,
            displayName = label,
            details = title,
            state = artist,
            kind = kind,
            startTimeMs = getOrResumeStartTime(pkg, now)
        )
    }

    private fun applyDetectedActivity(next: ActiveActivity, preferredArtUrl: String) {
        val ov = prefs.getOverrides()[next.packageName]
        val resolvedImage = when {
            !ov?.customImageUrl.isNullOrBlank() -> ov!!.customImageUrl
            preferredArtUrl.isNotBlank() -> preferredArtUrl
            else -> IconResolver.getCachedIconUrl(this, next.packageName) ?: ""
        }

        val prev = currentActivity
        val changed = prev == null ||
            prev.packageName != next.packageName ||
            prev.displayName != next.displayName ||
            prev.details != next.details ||
            prev.state != next.state ||
            prev.kind != next.kind ||
            resolvedImage != lastPushedImageUrl

        if (changed) {
            if (prev != null && prev.packageName != next.packageName) {
                finalizeCurrentSession()
            }
            currentActivity = next
            lastPushedImageUrl = resolvedImage
            RuntimeState.setCurrentActivity(next)

            DiscordBridge.updatePresence(
                activityType = next.kind.discordType,
                name = next.displayName,
                details = next.details,
                state = next.state,
                startTimeMs = next.startTimeMs,
                largeImage = resolvedImage,
                largeText = next.displayName
            )
            updateNotification("${next.kind.verb} ${next.displayName}" +
                if (next.details.isNotBlank() && next.details != next.displayName) " • ${next.details}" else "")
        }

        // If we don't have an icon URL yet, fetch the Play Store icon in the background
        if (resolvedImage.isBlank() && !IconResolver.isKnown(this, next.packageName)) {
            val targetPkg = next.packageName
            scope.launch {
                val fetched = IconResolver.fetchPlayStoreIconUrl(this@PresenceService, targetPkg)
                if (!fetched.isNullOrBlank() && currentActivity?.packageName == targetPkg) {
                    applyDetectedActivity(currentActivity!!, fetched)
                }
            }
        }

        pill.update(currentActivity, prefs.showFloatingPill)
    }

    private fun clearIfActive() {
        if (currentActivity != null) {
            finalizeCurrentSession()
            currentActivity = null
            lastPushedImageUrl = ""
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
