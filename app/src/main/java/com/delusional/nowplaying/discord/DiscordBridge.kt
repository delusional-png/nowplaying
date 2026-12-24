package com.delusional.nowplaying.discord

import android.app.Activity
import android.util.Log
import com.discord.socialsdk.DiscordSocialSdkInit

object DiscordBridge {
    private const val TAG = "DiscordBridge"
    private var loaded = false
    private var activityAttached = false

    fun attachActivity(activity: Activity) {
        try {
            DiscordSocialSdkInit.setEngineActivity(activity)
            activityAttached = true
            if (!loaded) {
                System.loadLibrary("nowplaying_discord")
                loaded = true
            }
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to initialize Discord Social SDK", t)
        }
    }

    fun isReady(): Boolean = loaded && activityAttached

    fun init(appId: Long) {
        if (!loaded) return
        try {
            nativeInit(appId)
        } catch (t: Throwable) {
            Log.e(TAG, "nativeInit failed", t)
        }
    }

    fun updatePresence(
        activityType: Int,
        name: String,
        details: String = "",
        state: String = "",
        startTimeMs: Long = System.currentTimeMillis(),
        largeImage: String = "",
        largeText: String = ""
    ) {
        if (!loaded) return
        try {
            nativeUpdatePresence(activityType, name, details, state, startTimeMs, largeImage, largeText)
        } catch (t: Throwable) {
            Log.e(TAG, "nativeUpdatePresence failed", t)
        }
    }

    fun clearPresence() {
        if (!loaded) return
        try {
            nativeClearPresence()
        } catch (t: Throwable) {
            Log.e(TAG, "nativeClearPresence failed", t)
        }
    }

    fun runCallbacks() {
        if (!loaded) return
        try {
            nativeRunCallbacks()
        } catch (t: Throwable) {
            Log.e(TAG, "nativeRunCallbacks failed", t)
        }
    }

    fun getLastStatus(): String {
        if (!loaded) return "Open app once to initialize SDK"
        return try {
            nativeGetLastStatus()
        } catch (t: Throwable) {
            "SDK error: ${t.message}"
        }
    }

    private external fun nativeInit(appId: Long)
    private external fun nativeUpdatePresence(
        activityType: Int,
        name: String,
        details: String,
        state: String,
        startTimeMs: Long,
        largeImage: String,
        largeText: String
    )
    private external fun nativeClearPresence()
    private external fun nativeRunCallbacks()
    private external fun nativeGetLastStatus(): String
}
