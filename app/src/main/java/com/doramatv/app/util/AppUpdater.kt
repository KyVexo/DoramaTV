package com.doramatv.app.util

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.doramatv.app.data.HttpClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.net.HttpURLConnection
import java.net.URL

data class UpdateInfo(
    val version: String,
    val tag: String,
    val notes: String,
    val apkUrl: String,
    val apkSizeBytes: Long
)

/**
 * Tiny zero-dependency auto-updater querying public GitHub Releases API:
 * https://api.github.com/repos/KyVexo/DoramaTV/releases/latest
 * Streams APK directly to cacheDir/updates/ (8 KB buffer) to keep RAM usage minimal.
 */
object AppUpdater {

    private const val LATEST_API = "https://api.github.com/repos/KyVexo/DoramaTV/releases/latest"

    fun currentVersion(context: Context): String = try {
        val info = context.packageManager.getPackageInfo(context.packageName, 0)
        info.versionName ?: "1.0.0"
    } catch (_: Exception) {
        "1.0.0"
    }

    suspend fun checkForUpdate(context: Context): UpdateInfo? = withContext(Dispatchers.IO) {
        val res = HttpClient.get(
            LATEST_API,
            headers = mapOf(
                "Accept" to "application/vnd.github+json",
                "User-Agent" to "DoramaTV-Updater"
            ),
            timeoutMs = 10_000
        )
        if (!res.isOk) return@withContext null
        val json = JSONObject(res.body)
        if (json.optBoolean("draft", false)) return@withContext null
        val tag = json.optString("tag_name", "").trim()
        val remoteVer = tag.removePrefix("v").removePrefix("V")
        val localVer = currentVersion(context).removePrefix("v").removePrefix("V")
        if (remoteVer.isEmpty() || !isNewer(remoteVer, localVer)) return@withContext null

        val assets = json.optJSONArray("assets") ?: return@withContext null
        var signedUrl = ""
        var signedSize = 0L
        var fallbackUrl = ""
        var fallbackSize = 0L
        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "")
            val url = a.optString("browser_download_url", "")
            val size = a.optLong("size", 0L)
            if (name.endsWith(".apk", ignoreCase = true) && url.isNotBlank()) {
                if (name.contains("signed", ignoreCase = true)) {
                    signedUrl = url
                    signedSize = size
                } else if (fallbackUrl.isEmpty()) {
                    fallbackUrl = url
                    fallbackSize = size
                }
            }
        }
        val finalUrl = signedUrl.ifEmpty { fallbackUrl }
        if (finalUrl.isEmpty()) return@withContext null
        val notes = json.optString("body", "").trim().ifEmpty { "Mejoras y correcciones disponibles." }
        UpdateInfo(
            version = remoteVer,
            tag = tag,
            notes = notes,
            apkUrl = finalUrl,
            apkSizeBytes = if (signedUrl.isNotEmpty()) signedSize else fallbackSize
        )
    }

    internal fun isNewer(remote: String, local: String): Boolean {
        val rParts = remote.substringBefore("-").split(".").map { it.toIntOrNull() ?: 0 }
        val lParts = local.substringBefore("-").split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(rParts.size, lParts.size)
        for (i in 0 until maxLen) {
            val r = rParts.getOrElse(i) { 0 }
            val l = lParts.getOrElse(i) { 0 }
            if (r > l) return true
            if (r < l) return false
        }
        return false
    }

    fun cleanupOldApks(context: Context) {
        try {
            val dir = File(context.cacheDir, "updates")
            if (dir.exists()) {
                dir.listFiles()?.forEach { it.delete() }
            }
        } catch (_: Exception) {
            // Non-critical cache cleanup
        }
    }

    private fun isValidApkFile(file: File): Boolean {
        if (!file.exists() || file.length() < 100_000L) return false
        return try {
            file.inputStream().use { inp ->
                val header = ByteArray(4)
                inp.read(header) == 4 &&
                    header[0] == 0x50.toByte() &&
                    header[1] == 0x4B.toByte() &&
                    header[2] == 0x03.toByte() &&
                    header[3] == 0x04.toByte()
            }
        } catch (_: Exception) {
            false
        }
    }

    suspend fun downloadApk(
        context: Context,
        url: String,
        expectedSizeBytes: Long = 0L,
        onProgress: (percent: Int) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Remove previous update files to save TV Box internal storage
        dir.listFiles()?.forEach { it.delete() }
        val outFile = File(dir, "doramatv-update.apk")

        var currentUrl = url
        var conn: HttpURLConnection? = null
        var serverTotal = -1L
        try {
            var redirects = 0
            while (true) {
                conn = (URL(currentUrl).openConnection() as HttpURLConnection).apply {
                    requestMethod = "GET"
                    connectTimeout = 15_000
                    readTimeout = 25_000
                    instanceFollowRedirects = false
                    setRequestProperty("User-Agent", "DoramaTV-Updater")
                }
                val code = conn.responseCode
                if (code in 300..399 && redirects < 6) {
                    val loc = conn.getHeaderField("Location")
                    if (!loc.isNullOrBlank()) {
                        currentUrl = URL(URL(currentUrl), loc).toString()
                        redirects++
                        conn.disconnect()
                        continue
                    }
                }
                if (code !in 200..299) {
                    throw RuntimeException("HTTP $code al descargar APK")
                }
                val total = conn.contentLengthLong
                serverTotal = total
                var downloaded = 0L
                var lastPct = -1
                conn.inputStream.use { input ->
                    FileOutputStream(outFile).use { output ->
                        val buf = ByteArray(8 * 1024)
                        while (true) {
                            val read = input.read(buf)
                            if (read <= 0) break
                            output.write(buf, 0, read)
                            downloaded += read
                            val pctDenom = if (total > 0L) total else expectedSizeBytes
                            if (pctDenom > 0L) {
                                val pct = ((downloaded * 100L) / pctDenom).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                    }
                }
                break
            }
        } catch (e: Exception) {
            outFile.delete()
            throw e
        } finally {
            conn?.disconnect()
        }

        val actualSize = outFile.length()
        val expected = when {
            serverTotal > 0L -> serverTotal
            expectedSizeBytes > 0L -> expectedSizeBytes
            else -> 0L
        }
        if (expected > 0L && actualSize != expected) {
            outFile.delete()
            throw RuntimeException("Descarga incompleta ($actualSize / $expected bytes)")
        }
        if (!isValidApkFile(outFile)) {
            outFile.delete()
            throw RuntimeException("El APK descargado está corrupto")
        }
        outFile
    }

    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            context.packageManager.canRequestPackageInstalls()
        } else {
            true
        }
    }

    fun openUnknownSourcesSettings(context: Context) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val intent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(intent)
        }
    }

    fun installApk(context: Context, apkFile: File) {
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
}
