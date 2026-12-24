package com.delusional.nowplaying.util

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

object IconResolver {
    private const val TAG = "IconResolver"
    private const val PREFS_NAME = "nowplaying_icon_cache"
    private const val NO_ICON_SENTINEL = "__NONE__"

    private val memoryCache = ConcurrentHashMap<String, String>()
    private val inFlight = ConcurrentHashMap<String, Boolean>()

    // Matches <meta property="og:image" content="https://play-lh.googleusercontent.com/...">
    private val ogImageRegex = Regex(
        """<meta\s+property=["']og:image["']\s+content=["'](https://[^"']+)["']""",
        RegexOption.IGNORE_CASE
    )
    private val playIconRegex = Regex(
        """https://play-lh\.googleusercontent\.com/[A-Za-z0-9_\-]+""",
        RegexOption.IGNORE_CASE
    )

    fun getCachedIconUrl(context: Context, packageName: String): String? {
        memoryCache[packageName]?.let { return if (it == NO_ICON_SENTINEL) null else it }
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val saved = prefs.getString(packageName, null) ?: return null
        memoryCache[packageName] = saved
        return if (saved == NO_ICON_SENTINEL) null else saved
    }

    fun isKnown(context: Context, packageName: String): Boolean {
        if (memoryCache.containsKey(packageName)) return true
        val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return prefs.contains(packageName)
    }

    suspend fun fetchPlayStoreIconUrl(context: Context, packageName: String): String? {
        if (isKnown(context, packageName)) {
            return getCachedIconUrl(context, packageName)
        }
        if (inFlight.putIfAbsent(packageName, true) != null) {
            return null
        }

        return withContext(Dispatchers.IO) {
            try {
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
                val code = conn.responseCode
                var foundUrl: String? = null
                if (code == 200) {
                    val html = conn.inputStream.bufferedReader().use { it.readText() }
                    foundUrl = ogImageRegex.find(html)?.groupValues?.getOrNull(1)
                        ?: playIconRegex.find(html)?.value?.let { "$it=s512" }
                }
                conn.disconnect()

                val toStore = foundUrl ?: NO_ICON_SENTINEL
                memoryCache[packageName] = toStore
                context.applicationContext
                    .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                    .edit()
                    .putString(packageName, toStore)
                    .apply()

                Log.i(TAG, "Resolved icon for $packageName -> $foundUrl")
                foundUrl
            } catch (t: Throwable) {
                Log.w(TAG, "Icon lookup failed for $packageName: ${t.message}")
                null
            } finally {
                inFlight.remove(packageName)
            }
        }
    }
}
