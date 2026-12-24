package com.delusional.nowplaying.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.delusional.nowplaying.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class ReleaseUpdate(
    val versionName: String,
    val notes: String,
    val apkUrl: String,
    val apkName: String
)

object UpdateChecker {
    private const val REPO = "delusional-png/nowplaying"
    private const val LATEST_API = "https://api.github.com/repos/$REPO/releases/latest"

    suspend fun checkForUpdate(): ReleaseUpdate? = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(LATEST_API).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 8_000
                readTimeout = 8_000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "NowPlaying-Android/${BuildConfig.VERSION_NAME}")
            }
            if (conn.responseCode != 200) {
                conn.disconnect()
                return@withContext null
            }
            val body = conn.inputStream.bufferedReader().use { it.readText() }
            conn.disconnect()

            val json = JSONObject(body)
            val tag = json.optString("tag_name", "").removePrefix("v").trim()
            if (tag.isBlank() || !isNewerVersion(tag, BuildConfig.VERSION_NAME)) {
                return@withContext null
            }

            val assets = json.optJSONArray("assets") ?: return@withContext null
            val preferredSuffix = if (BuildConfig.EDITION_NAME == "play-safe") "-play-safe.apk" else "-full.apk"

            var matchedUrl = ""
            var matchedName = ""
            var fallbackUrl = ""
            var fallbackName = ""

            for (i in 0 until assets.length()) {
                val asset = assets.optJSONObject(i) ?: continue
                val name = asset.optString("name", "")
                val url = asset.optString("browser_download_url", "")
                if (!url.startsWith("https://")) continue
                if (name.endsWith(preferredSuffix, ignoreCase = true)) {
                    matchedUrl = url
                    matchedName = name
                    break
                }
                if (name.endsWith(".apk", ignoreCase = true) && fallbackUrl.isBlank()) {
                    fallbackUrl = url
                    fallbackName = name
                }
            }

            val finalUrl = matchedUrl.ifBlank { fallbackUrl }
            val finalName = matchedName.ifBlank { fallbackName }
            if (finalUrl.isBlank()) return@withContext null

            ReleaseUpdate(
                versionName = tag,
                notes = json.optString("body", "").trim(),
                apkUrl = finalUrl,
                apkName = finalName
            )
        } catch (_: Throwable) {
            null
        }
    }

    suspend fun downloadApk(
        context: Context,
        update: ReleaseUpdate,
        onProgress: (Float) -> Unit
    ): File? = withContext(Dispatchers.IO) {
        try {
            if (!update.apkUrl.startsWith("https://")) return@withContext null
            val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
            updatesDir.listFiles()?.forEach { it.delete() }
            val outFile = File(updatesDir, "NowPlaying-${update.versionName}.apk")

            val conn = (URL(update.apkUrl).openConnection() as HttpURLConnection).apply {
                instanceFollowRedirects = true
                connectTimeout = 12_000
                readTimeout = 30_000
                setRequestProperty("User-Agent", "NowPlaying-Android/${BuildConfig.VERSION_NAME}")
            }
            if (conn.responseCode !in 200..299) {
                conn.disconnect()
                return@withContext null
            }

            val totalBytes = conn.contentLengthLong
            var downloaded = 0L
            conn.inputStream.use { input ->
                FileOutputStream(outFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read == -1) break
                        output.write(buf, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            onProgress((downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f))
                        }
                    }
                }
            }
            conn.disconnect()

            // Verify APK ZIP magic header (PK\x03\x04) before launching installer
            val header = ByteArray(4)
            outFile.inputStream().use { if (it.read(header) != 4) return@withContext null }
            val isZip = header[0] == 0x50.toByte() && header[1] == 0x4B.toByte() &&
                header[2] == 0x03.toByte() && header[3] == 0x04.toByte()
            if (!isZip) {
                outFile.delete()
                return@withContext null
            }
            onProgress(1f)
            outFile
        } catch (_: Throwable) {
            null
        }
    }

    fun installApk(context: Context, apkFile: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
            val permIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(permIntent)
            return
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(intent)
    }

    private fun isNewerVersion(remote: String, current: String): Boolean {
        val rParts = remote.split(".").mapNotNull { it.toIntOrNull() }
        val cParts = current.split(".").mapNotNull { it.toIntOrNull() }
        val maxLen = maxOf(rParts.size, cParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val c = cParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }
}
