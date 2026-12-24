package com.delusional.nowplaying.util

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap

object IconResolver {
    private const val TAG = "IconResolver"
    private const val PREFS_NAME = "nowplaying_icon_cache_v2"
    private const val NO_ICON_SENTINEL = "__NONE__"

    private val memoryCache = ConcurrentHashMap<String, String>()
    private val inFlight = ConcurrentHashMap<String, Boolean>()

    private val ogImageRegex = Regex(
        """<meta\s+property=["']og:image["']\s+content=["'](https://[^"']+)["']""",
        RegexOption.IGNORE_CASE
    )
    private val playIconRegex = Regex(
        """https://play-lh\.googleusercontent\.com/[A-Za-z0-9_\-]+""",
        RegexOption.IGNORE_CASE
    )

    fun getCachedIconUrl(context: Context, cacheKey: String): String? {
        memoryCache[cacheKey]?.let { return if (it == NO_ICON_SENTINEL) null else it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(cacheKey, null) ?: return null
        memoryCache[cacheKey] = saved
        return if (saved == NO_ICON_SENTINEL) null else saved
    }

    fun isKnown(context: Context, cacheKey: String): Boolean {
        if (memoryCache.containsKey(cacheKey)) return true
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.contains(cacheKey)
    }

    suspend fun fetchBestIconUrl(
        context: Context,
        packageName: String,
        displayName: String,
        preferSteam: Boolean
    ): String? {
        val cacheKey = if (preferSteam) "steam:$displayName" else "play:$packageName"
        if (isKnown(context, cacheKey)) {
            return getCachedIconUrl(context, cacheKey)
        }
        if (inFlight.putIfAbsent(cacheKey, true) != null) {
            return null
        }

        return withContext(Dispatchers.IO) {
            try {
                var foundUrl: String? = null
                if (preferSteam && displayName.isNotBlank()) {
                    foundUrl = querySteamIcon(displayName)
                }
                if (foundUrl.isNullOrBlank()) {
                    foundUrl = queryPlayStoreIcon(packageName)
                }

                val toStore = foundUrl ?: NO_ICON_SENTINEL
                memoryCache[cacheKey] = toStore
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(cacheKey, toStore)
                    .apply()

                Log.i(TAG, "Resolved icon ($cacheKey) -> $foundUrl")
                foundUrl
            } catch (t: Throwable) {
                Log.w(TAG, "Icon lookup failed ($cacheKey): ${t.message}")
                null
            } finally {
                inFlight.remove(cacheKey)
            }
        }
    }

    private fun querySteamIcon(gameName: String): String? {
        return try {
            val encoded = URLEncoder.encode(gameName.trim(), "UTF-8")
            val url = URL("https://store.steampowered.com/api/storesearch/?term=$encoded&l=english&cc=US")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty("User-Agent", "NowPlaying-Android/1.2")
            }
            var result: String? = null
            if (conn.responseCode == 200) {
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val items = JSONObject(body).optJSONArray("items")
                if (items != null && items.length() > 0) {
                    val first = items.optJSONObject(0)
                    val appId = first?.optInt("id", 0) ?: 0
                    if (appId > 0) {
                        result = "https://shared.fastly.steamstatic.com/store_item_assets/steam/apps/$appId/header.jpg"
                    } else {
                        result = first?.optString("tiny_image")?.takeIf { it.startsWith("https://") }
                    }
                }
            }
            conn.disconnect()
            result
        } catch (_: Throwable) {
            null
        }
    }

    private fun queryPlayStoreIcon(packageName: String): String? {
        return try {
            val url = URL("https://play.google.com/store/apps/details?id=$packageName&hl=en")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 6000
                readTimeout = 6000
                setRequestProperty(
                    "User-Agent",
                    "Mozilla/5.0 (Linux; Android 15) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0 Mobile Safari/537.36"
                )
            }
            var result: String? = null
            if (conn.responseCode == 200) {
                val html = conn.inputStream.bufferedReader().use { it.readText() }
                result = ogImageRegex.find(html)?.groupValues?.getOrNull(1)
                    ?: playIconRegex.find(html)?.value?.let { "$it=s512" }
            }
            conn.disconnect()
            result
        } catch (_: Throwable) {
            null
        }
    }
}
