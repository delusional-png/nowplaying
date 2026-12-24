package com.delusional.nowplaying.util

import android.content.Context
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.zip.GZIPInputStream

object DiscordGameCatalog {
    private const val TAG = "DiscordGameCatalog"
    private const val CACHE_FILE = "discord_detectable_games.tsv"
    private const val CACHE_TTL_MS = 7L * 24L * 60L * 60L * 1000L

    private val exactMap = ConcurrentHashMap<String, Long>()
    private val normalizedMap = ConcurrentHashMap<String, Long>()
    private val loaded = AtomicBoolean(false)
    private val fetching = AtomicBoolean(false)

    private fun normalize(name: String): String =
        name.lowercase().replace(Regex("[^a-z0-9]"), "")

    fun lookupAppId(displayName: String): Long? {
        if (displayName.isBlank()) return null
        val lower = displayName.trim().lowercase()
        exactMap[lower]?.let { return it }
        val norm = normalize(displayName)
        if (norm.length >= 3) {
            normalizedMap[norm]?.let { return it }
        }
        return null
    }

    suspend fun ensureLoaded(context: Context) {
        if (loaded.get()) return
        val file = File(context.applicationContext.filesDir, CACHE_FILE)
        if (file.exists() && (System.currentTimeMillis() - file.lastModified()) < CACHE_TTL_MS) {
            loadFromDisk(file)
            if (exactMap.isNotEmpty()) {
                loaded.set(true)
                return
            }
        }
        refreshFromDiscord(context)
    }

    private suspend fun loadFromDisk(file: File) = withContext(Dispatchers.IO) {
        try {
            file.forEachLine { line ->
                val tab = line.indexOf('\t')
                if (tab > 0) {
                    val key = line.substring(0, tab)
                    val id = line.substring(tab + 1).toLongOrNull() ?: return@forEachLine
                    exactMap[key] = id
                    val norm = normalize(key)
                    if (norm.length >= 3) {
                        normalizedMap.putIfAbsent(norm, id)
                    }
                }
            }
            Log.i(TAG, "Loaded ${exactMap.size} official Discord games from cache")
        } catch (t: Throwable) {
            Log.w(TAG, "Failed reading game cache: ${t.message}")
        }
    }

    private suspend fun refreshFromDiscord(context: Context) {
        if (!fetching.compareAndSet(false, true)) return
        withContext(Dispatchers.IO) {
            try {
                val url = URL("https://discord.com/api/v9/applications/detectable")
                val conn = (url.openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 10_000
                    readTimeout = 20_000
                    setRequestProperty("Accept-Encoding", "gzip")
                    setRequestProperty("User-Agent", "NowPlaying-Android/1.2")
                }
                if (conn.responseCode == 200) {
                    val stream = if ("gzip".equals(conn.contentEncoding, ignoreCase = true)) {
                        GZIPInputStream(conn.inputStream)
                    } else {
                        conn.inputStream
                    }
                    val jsonText = stream.bufferedReader().use { it.readText() }
                    val arr = JSONArray(jsonText)
                    val lines = StringBuilder(arr.length() * 32)
                    for (i in 0 until arr.length()) {
                        val obj = arr.optJSONObject(i) ?: continue
                        val id = obj.optString("id").toLongOrNull() ?: continue
                        val name = obj.optString("name").trim()
                        if (name.isNotEmpty()) {
                            val lower = name.lowercase()
                            exactMap[lower] = id
                            val norm = normalize(lower)
                            if (norm.length >= 3) normalizedMap.putIfAbsent(norm, id)
                            lines.append(lower).append('\t').append(id).append('\n')
                        }
                        val aliases = obj.optJSONArray("aliases")
                        if (aliases != null) {
                            for (j in 0 until aliases.length()) {
                                val alias = aliases.optString(j).trim().lowercase()
                                if (alias.isNotEmpty()) {
                                    exactMap.putIfAbsent(alias, id)
                                    val norm = normalize(alias)
                                    if (norm.length >= 3) normalizedMap.putIfAbsent(norm, id)
                                    lines.append(alias).append('\t').append(id).append('\n')
                                }
                            }
                        }
                    }
                    val file = File(context.applicationContext.filesDir, CACHE_FILE)
                    file.writeText(lines.toString())
                    loaded.set(true)
                    Log.i(TAG, "Cached ${exactMap.size} official Discord game entries")
                }
                conn.disconnect()
            } catch (t: Throwable) {
                Log.w(TAG, "Failed fetching Discord detectable catalog: ${t.message}")
            } finally {
                fetching.set(false)
            }
        }
    }
}
