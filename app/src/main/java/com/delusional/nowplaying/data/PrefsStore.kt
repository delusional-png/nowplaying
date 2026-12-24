package com.delusional.nowplaying.data

import android.content.Context
import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject

class PrefsStore(context: Context) {
    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences("nowplaying_prefs", Context.MODE_PRIVATE)

    companion object {
        const val DEFAULT_APP_ID = 1585665960688230502L
        private const val KEY_APP_ID = "discord_app_id"
        private const val KEY_TRACK_ALL_APPS = "track_all_apps"
        private const val KEY_SHOW_PILL = "show_floating_pill"
        private const val KEY_BG_MEDIA = "track_bg_media"
        private const val KEY_IGNORE_BROWSERS = "ignore_browsers"
        private const val KEY_OFFICIAL_GAME_IDS = "use_official_game_ids"
        private const val KEY_OVERRIDES = "app_overrides_json"
        private const val KEY_SESSIONS = "today_sessions_json"
    }

    var discordAppId: Long
        get() = prefs.getLong(KEY_APP_ID, DEFAULT_APP_ID)
        set(value) = prefs.edit().putLong(KEY_APP_ID, value).apply()

    var trackAllApps: Boolean
        get() = prefs.getBoolean(KEY_TRACK_ALL_APPS, false)
        set(value) = prefs.edit().putBoolean(KEY_TRACK_ALL_APPS, value).apply()

    var showFloatingPill: Boolean
        get() = prefs.getBoolean(KEY_SHOW_PILL, false)
        set(value) = prefs.edit().putBoolean(KEY_SHOW_PILL, value).apply()

    var trackBackgroundMedia: Boolean
        get() = prefs.getBoolean(KEY_BG_MEDIA, true)
        set(value) = prefs.edit().putBoolean(KEY_BG_MEDIA, value).apply()

    var ignoreBrowsers: Boolean
        get() = prefs.getBoolean(KEY_IGNORE_BROWSERS, true)
        set(value) = prefs.edit().putBoolean(KEY_IGNORE_BROWSERS, value).apply()

    var useOfficialGameIds: Boolean
        get() = prefs.getBoolean(KEY_OFFICIAL_GAME_IDS, true)
        set(value) = prefs.edit().putBoolean(KEY_OFFICIAL_GAME_IDS, value).apply()

    fun getOverrides(): Map<String, AppOverride> {
        val raw = prefs.getString(KEY_OVERRIDES, null) ?: return emptyMap()
        return try {
            val root = JSONObject(raw)
            val result = mutableMapOf<String, AppOverride>()
            root.keys().forEach { pkg ->
                val obj = root.optJSONObject(pkg) ?: return@forEach
                result[pkg] = AppOverride(
                    packageName = pkg,
                    enabled = obj.optBoolean("enabled", true),
                    forceGame = obj.optBoolean("forceGame", false),
                    customName = obj.optString("customName", ""),
                    customDetails = obj.optString("customDetails", ""),
                    customImageUrl = obj.optString("customImageUrl", "")
                )
            }
            result
        } catch (_: Throwable) {
            emptyMap()
        }
    }

    fun saveOverride(override: AppOverride) {
        val all = getOverrides().toMutableMap()
        all[override.packageName] = override
        val root = JSONObject()
        all.forEach { (pkg, item) ->
            val obj = JSONObject()
            obj.put("enabled", item.enabled)
            obj.put("forceGame", item.forceGame)
            obj.put("customName", item.customName)
            obj.put("customDetails", item.customDetails)
            obj.put("customImageUrl", item.customImageUrl)
            root.put(pkg, obj)
        }
        prefs.edit().putString(KEY_OVERRIDES, root.toString()).apply()
    }

    fun getSessions(): List<SessionRecord> {
        val raw = prefs.getString(KEY_SESSIONS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            val list = mutableListOf<SessionRecord>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val kind = runCatching {
                    ActivityKind.valueOf(o.optString("kind", "PLAYING"))
                }.getOrDefault(ActivityKind.PLAYING)
                list.add(
                    SessionRecord(
                        packageName = o.optString("pkg"),
                        displayName = o.optString("name"),
                        kind = kind,
                        startTimeMs = o.optLong("start"),
                        endTimeMs = o.optLong("end")
                    )
                )
            }
            list
        } catch (_: Throwable) {
            emptyList()
        }
    }

    fun appendSession(record: SessionRecord) {
        if (record.durationMs < 5_000L) return
        val existing = getSessions().toMutableList()
        existing.add(0, record)
        val trimmed = existing.take(40)
        val arr = JSONArray()
        trimmed.forEach { r ->
            val o = JSONObject()
            o.put("pkg", r.packageName)
            o.put("name", r.displayName)
            o.put("kind", r.kind.name)
            o.put("start", r.startTimeMs)
            o.put("end", r.endTimeMs)
            arr.put(o)
        }
        prefs.edit().putString(KEY_SESSIONS, arr.toString()).apply()
    }

    fun clearSessions() {
        prefs.edit().remove(KEY_SESSIONS).apply()
    }
}
