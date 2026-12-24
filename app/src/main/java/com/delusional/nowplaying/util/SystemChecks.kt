package com.delusional.nowplaying.util

import android.app.AppOpsManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import android.os.Process
import android.provider.Settings
import com.delusional.nowplaying.data.InstalledAppEntry
import com.delusional.nowplaying.service.MediaMonitorService

object SystemChecks {
    val VIDEO_PACKAGES = setOf(
        "com.google.android.youtube",
        "app.revanced.android.youtube",
        "app.rvx.android.youtube",
        "com.vanced.android.youtube",
        "org.schabi.newpipe",
        "tv.twitch.android.app",
        "com.netflix.mediaclient",
        "com.disney.disneyplus",
        "com.amazon.avod.thirdpartyclient",
        "com.crunchyroll.crunchyroid"
    )

    val MUSIC_PACKAGES = setOf(
        "com.google.android.apps.youtube.music",
        "app.revanced.android.apps.youtube.music",
        "com.spotify.music",
        "com.apple.android.music",
        "com.soundcloud.android",
        "com.amazon.mp3",
        "com.aspiro.tidal"
    )

    val BROWSER_PACKAGES = setOf(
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

    fun isDefaultEnabledApp(packageName: String, isSystemGame: Boolean): Boolean {
        return isSystemGame ||
            packageName in VIDEO_PACKAGES ||
            packageName in MUSIC_PACKAGES ||
            packageName in BROWSER_PACKAGES
    }

    fun hasUsageAccess(context: Context): Boolean {
        val appOps = context.getSystemService(Context.APP_OPS_SERVICE) as AppOpsManager
        val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            appOps.unsafeCheckOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        } else {
            @Suppress("DEPRECATION")
            appOps.checkOpNoThrow(
                AppOpsManager.OPSTR_GET_USAGE_STATS,
                Process.myUid(),
                context.packageName
            )
        }
        return mode == AppOpsManager.MODE_ALLOWED
    }

    fun hasNotificationListener(context: Context): Boolean {
        val enabled = Settings.Secure.getString(
            context.contentResolver,
            "enabled_notification_listeners"
        ) ?: return false
        val flat = ComponentName(context, MediaMonitorService::class.java).flattenToString()
        return enabled.contains(flat)
    }

    fun hasOverlayPermission(context: Context): Boolean = Settings.canDrawOverlays(context)

    fun isBatteryUnrestricted(context: Context): Boolean {
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        return pm.isIgnoringBatteryOptimizations(context.packageName)
    }

    fun isDiscordInstalled(context: Context): Boolean {
        return try {
            context.packageManager.getPackageInfo("com.discord", 0)
            true
        } catch (_: PackageManager.NameNotFoundException) {
            false
        }
    }

    fun openUsageSettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun openNotificationListenerSettings(context: Context) {
        context.startActivity(
            Intent(Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun openOverlaySettings(context: Context) {
        context.startActivity(
            Intent(
                Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        )
    }

    fun openBatterySettings(context: Context) {
        val intent = Intent(
            Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
            Uri.parse("package:${context.packageName}")
        ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        try {
            context.startActivity(intent)
        } catch (_: Throwable) {
            context.startActivity(
                Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        }
    }

    fun isSystemGame(info: ApplicationInfo): Boolean {
        return info.category == ApplicationInfo.CATEGORY_GAME ||
            @Suppress("DEPRECATION")
            ((info.flags and ApplicationInfo.FLAG_IS_GAME) != 0)
    }

    fun getInstalledLaunchableApps(context: Context): List<InstalledAppEntry> {
        val pm = context.packageManager
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER)
        val resolved = pm.queryIntentActivities(intent, 0)
        val seen = mutableSetOf<String>()
        val list = mutableListOf<InstalledAppEntry>()
        for (ri in resolved) {
            val pkg = ri.activityInfo?.packageName ?: continue
            if (pkg == context.packageName || !seen.add(pkg)) continue
            val appInfo = ri.activityInfo.applicationInfo
            val label = ri.loadLabel(pm)?.toString()?.takeIf { it.isNotBlank() } ?: pkg
            list.add(
                InstalledAppEntry(
                    packageName = pkg,
                    label = label,
                    isSystemGame = isSystemGame(appInfo),
                    isMediaApp = pkg in VIDEO_PACKAGES || pkg in MUSIC_PACKAGES
                )
            )
        }
        return list.sortedWith(
            compareByDescending<InstalledAppEntry> { it.isSystemGame || it.isMediaApp }
                .thenBy { it.label.lowercase() }
        )
    }

    fun getDefaultLauncherPackages(context: Context): Set<String> {
        val intent = Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME)
        return context.packageManager.queryIntentActivities(intent, 0)
            .mapNotNull { it.activityInfo?.packageName }
            .toSet()
    }

    fun formatDuration(ms: Long): String {
        val totalSec = (ms / 1000L).coerceAtLeast(0L)
        val hrs = totalSec / 3600
        val mins = (totalSec % 3600) / 60
        val secs = totalSec % 60
        return if (hrs > 0) {
            String.format("%d:%02d:%02d", hrs, mins, secs)
        } else {
            String.format("%02d:%02d", mins, secs)
        }
    }
}
