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
import com.delusional.nowplaying.util.DiscordGameCatalog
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

        // Keep session start timestamps warm for 2 minutes so quick alt-tabbing doesn't reset the timer
        private const val TIMER_RESUME_WINDOW_MS = 120_000L

        private val DISCORD_PACKAGES = setOf(
            "com.discord",
            "com.discord.canary",
            "com.discord.ptb"
        )

        private val BROWSER_PACKAGES = setOf(
            "org.mozilla.firefox",
            "org.mozilla.firefox_beta",
            "org.mozilla.fenix",
            "org.mozilla.focus",
            "com.android.chrome",
            "com.chrome.beta",
            "com.chrome.dev",
            "com.chrome.canary",
            "com.brave.browser",
            "com.microsoft.emmx",
            "com.opera.browser",
            "com.opera.gx",
            "com.opera.mini.native",
            "com.kiwibrowser.browser",
            "com.sec.android.app.sbrowser",
            "com.vivaldi.browser",
            "com.duckduckgo.mobile.android",
            "org.torproject.torbrowser",
            "com.UCMobile.intl",
            "com.heytap.browser",
            "com.coloros.browser"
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
    private var lastPushedAppId: Long = 0L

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

        startForeground(NOTIF_ID, buildNotification("Waiting for a game or app…"))
        RuntimeState.setRunning(true)
        DiscordBridge.init(prefs.discordAppId)
        lastPushedAppId = prefs.discordAppId
        scope.launch { DiscordGameCatalog.ensureLoaded(this@PresenceService) }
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

    private fun isPrivateOrBlockedMedia(media: MediaSnapshot?): Boolean {
        if (media == null || !media.isPlaying || media.packageName.isBlank()) return true
        if (prefs.ignoreBrowsers && media.packageName in BROWSER_PACKAGES) return true
        val t = media.title.trim().lowercase()
        val a = media.artistOrChannel.trim().lowercase()
        // Never leak browser private/incognito tab placeholders
        if (media.packageName in BROWSER_PACKAGES) {
            if (t.isBlank() ||
                t == "a site is playing media" ||
                t.contains("private browsing") ||
                t.contains("incognito") ||
                t.contains("private tab") ||
                a.contains("private browsing") ||
                a.contains("incognito")
            ) {
                return true
            }
        }
        return false
    }

    private fun tick() {
        val now = System.currentTimeMillis()
        val power = getSystemService(Context.POWER_SERVICE) as PowerManager
        if (!power.isInteractive) {
            val media = RuntimeState.activeMedia.value
            if (prefs.trackBackgroundMedia && !isPrivateOrBlockedMedia(media) && media!!.packageName in SystemChecks.MUSIC_PACKAGES) {
                applyDetectedActivity(
                    buildMediaActivity(media.packageName, media.title, media.artistOrChannel, ActivityKind.LISTENING, now),
                    media.artUri,
                    isGame = false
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

        val resolved = resolveActivity(fgPkg, now)
        if (resolved == null) {
            clearIfActive()
        } else {
            applyDetectedActivity(resolved.activity, resolved.preferredArtUrl, resolved.isGame)
        }
    }

    private data class ResolvedResult(
        val activity: ActiveActivity,
        val preferredArtUrl: String,
        val isGame: Boolean
    )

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

    private fun resolveActivity(fgPkg: String?, now: Long): ResolvedResult? {
        val overrides = prefs.getOverrides()
        val rawMedia = RuntimeState.activeMedia.value
        val safeMedia = if (isPrivateOrBlockedMedia(rawMedia)) null else rawMedia

        // While peeking at Discord or NowPlaying itself, keep the current status alive
        // so checking your own profile doesn't wipe it.
        if ((fgPkg in DISCORD_PACKAGES || fgPkg == packageName || fgPkg == "com.android.systemui") && currentActivity != null) {
            val prev = currentActivity!!
            val prevIsGame = prev.kind == ActivityKind.PLAYING && prev.packageName !in BROWSER_PACKAGES
            return ResolvedResult(prev, lastPushedImageUrl, prevIsGame)
        }

        // Home screen / launcher: immediately clear any closed game (no 90s stuck icon!),
        // only fall back to dedicated background music (e.g. Spotify) if enabled.
        val isHomeOrSystem = fgPkg == null ||
            fgPkg in launchers ||
            fgPkg == packageName ||
            fgPkg == "com.android.systemui" ||
            fgPkg in DISCORD_PACKAGES

        if (!isHomeOrSystem && fgPkg != null) {
            // Respect Ignore Browsers setting for private-tab safety
            if (prefs.ignoreBrowsers && fgPkg in BROWSER_PACKAGES) {
                return null
            }

            val fgOv = overrides[fgPkg]
            val fgInfo = runCatching { packageManager.getApplicationInfo(fgPkg, 0) }.getOrNull()
            val defaultLabel = fgInfo?.let { packageManager.getApplicationLabel(it).toString() } ?: fgPkg
            val displayName = fgOv?.customName?.takeIf { it.isNotBlank() } ?: defaultLabel
            val isGame = (fgOv?.forceGame == true) || (fgInfo != null && SystemChecks.isSystemGame(fgInfo))
            val isEnabled = fgOv?.enabled ?: SystemChecks.isDefaultEnabledApp(fgPkg, isGame)

            if (!isEnabled && !prefs.trackAllApps) {
                return null
            }

            // 1. Clean game card: NEVER mix background YouTube/music titles onto a game!
            if (isGame) {
                return ResolvedResult(
                    activity = ActiveActivity(
                        packageName = fgPkg,
                        displayName = displayName,
                        details = fgOv?.customDetails?.trim() ?: "",
                        state = "",
                        kind = ActivityKind.PLAYING,
                        startTimeMs = getOrResumeStartTime(fgPkg, now)
                    ),
                    preferredArtUrl = "",
                    isGame = true
                )
            }

            // 2. Non-game foreground app (YouTube, Spotify, explicitly enabled app, or Track All Apps)
            val isVideo = fgPkg in SystemChecks.VIDEO_PACKAGES
            val isMusic = fgPkg in SystemChecks.MUSIC_PACKAGES
            val mediaMatches = safeMedia != null && safeMedia.packageName == fgPkg

            val shouldTrack = isVideo || isMusic || mediaMatches || (fgOv?.enabled == true) || prefs.trackAllApps
            if (shouldTrack) {
                val kind = when {
                    isVideo -> ActivityKind.WATCHING
                    isMusic -> ActivityKind.LISTENING
                    else -> ActivityKind.PLAYING
                }
                val details = when {
                    fgOv?.customDetails?.isNotBlank() == true -> fgOv.customDetails
                    mediaMatches && safeMedia!!.title.isNotBlank() -> safeMedia.title
                    else -> ""
                }
                val state = when {
                    mediaMatches && safeMedia!!.artistOrChannel.isNotBlank() -> safeMedia.artistOrChannel
                    else -> ""
                }
                val artUrl = if (mediaMatches) safeMedia!!.artUri else ""

                return ResolvedResult(
                    activity = ActiveActivity(
                        packageName = fgPkg,
                        displayName = displayName,
                        details = details,
                        state = state,
                        kind = kind,
                        startTimeMs = getOrResumeStartTime(fgPkg, now)
                    ),
                    preferredArtUrl = artUrl,
                    isGame = false
                )
            }
        }

        // 3. Background music/media fallback (only when on Home / untracked app, and browsers are filtered when ignoreBrowsers=true)
        if (prefs.trackBackgroundMedia && safeMedia != null) {
            val kind = when (safeMedia.packageName) {
                in SystemChecks.VIDEO_PACKAGES -> ActivityKind.WATCHING
                in SystemChecks.MUSIC_PACKAGES -> ActivityKind.LISTENING
                else -> ActivityKind.PLAYING
            }
            return ResolvedResult(
                activity = buildMediaActivity(safeMedia.packageName, safeMedia.title, safeMedia.artistOrChannel, kind, now),
                preferredArtUrl = safeMedia.artUri,
                isGame = false
            )
        }

        return null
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

    private fun applyDetectedActivity(next: ActiveActivity, preferredArtUrl: String, isGame: Boolean) {
        val ov = prefs.getOverrides()[next.packageName]
        val officialGameId = if (isGame && prefs.useOfficialGameIds) {
            DiscordGameCatalog.lookupAppId(next.displayName)
        } else null
        val targetAppId = officialGameId ?: prefs.discordAppId

        // When matched to an official Discord Game ID, let Discord render its own official game icon,
        // Streaks, Recent Activity, View Game Profile, and Play button (unless user set a custom image URL).
        val cacheKey = if (isGame) "steam:${next.displayName}" else "play:${next.packageName}"
        val resolvedImage = when {
            !ov?.customImageUrl.isNullOrBlank() -> ov!!.customImageUrl
            officialGameId != null -> ""
            preferredArtUrl.isNotBlank() -> preferredArtUrl
            else -> IconResolver.getCachedIconUrl(this, cacheKey) ?: ""
        }

        val prev = currentActivity
        val changed = prev == null ||
            prev.packageName != next.packageName ||
            prev.displayName != next.displayName ||
            prev.details != next.details ||
            prev.state != next.state ||
            prev.kind != next.kind ||
            resolvedImage != lastPushedImageUrl ||
            targetAppId != lastPushedAppId

        if (changed) {
            if (prev != null && prev.packageName != next.packageName) {
                finalizeCurrentSession()
            }
            if (targetAppId != lastPushedAppId) {
                DiscordBridge.init(targetAppId)
                lastPushedAppId = targetAppId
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
                largeText = if (resolvedImage.isNotBlank()) next.displayName else ""
            )
            updateNotification("${next.kind.verb} ${next.displayName}" +
                if (next.details.isNotBlank() && next.details != next.displayName) " • ${next.details}" else "")
        }

        // For non-official games/apps without an icon yet, fetch from Steam (for games) or Play Store in background
        if (officialGameId == null && resolvedImage.isBlank() && !IconResolver.isKnown(this, cacheKey)) {
            val targetPkg = next.packageName
            val targetName = next.displayName
            scope.launch {
                val fetched = IconResolver.fetchBestIconUrl(
                    context = this@PresenceService,
                    packageName = targetPkg,
                    displayName = targetName,
                    preferSteam = isGame
                )
                if (!fetched.isNullOrBlank() && currentActivity?.packageName == targetPkg) {
                    applyDetectedActivity(currentActivity!!, fetched, isGame)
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
