package com.rifsxd.ksunext.ui.util

import android.annotation.SuppressLint
import android.app.DownloadManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.Environment
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.rifsxd.ksunext.ksuApp
import com.rifsxd.ksunext.ui.util.module.LatestVersionInfo
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap

/**
 * @author weishu
 * @date 2023/6/22.
 */

/** Downloads this app started, by DownloadManager id -> expected SHA-256 ("" = none published). */
private val pendingDownloads = ConcurrentHashMap<Long, String>()

/** Only HTTPS may deliver a module zip that will later be flashed as root. */
fun isHttpsUrl(url: String): Boolean =
    runCatching { java.net.URI(url).scheme.equals("https", ignoreCase = true) }
        .getOrDefault(false)

/** Strip any path components so a crafted name cannot escape Downloads. */
private fun sanitizeDownloadFileName(fileName: String): String {
    val base = fileName.replace('\\', '/').substringAfterLast('/')
        .replace(Regex("[\\u0000-\\u001F]"), "_")
        .trim()
    return base.takeIf { it.isNotEmpty() && it != "." && it != ".." } ?: "module.zip"
}

private fun sha256Hex(context: Context, uri: Uri): String? = runCatching {
    val digest = MessageDigest.getInstance("SHA-256")
    val input = context.contentResolver.openInputStream(uri) ?: return null
    input.use { source ->
        val buffer = ByteArray(64 * 1024)
        while (true) {
            val read = source.read(buffer)
            if (read < 0) break
            digest.update(buffer, 0, read)
        }
    }
    digest.digest().joinToString("") { "%02x".format(it) }
}.getOrNull()

@SuppressLint("Range")
fun download(
    context: Context,
    url: String,
    fileName: String,
    description: String,
    onDownloaded: (Uri) -> Unit = {},
    onDownloading: () -> Unit = {},
    expectedSha256: String? = null
) {
    require(isHttpsUrl(url)) { "Refusing non-HTTPS module download" }
    val safeFileName = sanitizeDownloadFileName(fileName)
    val expectedHash = expectedSha256?.lowercase()?.takeIf { it.matches(Regex("[0-9a-f]{64}")) }
    val downloadManager = context.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager

    val query = DownloadManager.Query()
    query.setFilterByStatus(
        DownloadManager.STATUS_RUNNING or DownloadManager.STATUS_PAUSED or
            DownloadManager.STATUS_PENDING or DownloadManager.STATUS_SUCCESSFUL
    )
    downloadManager.query(query)?.use { cursor ->
        val uriIndex = cursor.getColumnIndex(DownloadManager.COLUMN_URI)
        val localUriIndex = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
        val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
        val titleIndex = cursor.getColumnIndex(DownloadManager.COLUMN_TITLE)
        if (uriIndex < 0 || localUriIndex < 0 || statusIndex < 0 || titleIndex < 0) {
            return@use
        }
        while (cursor.moveToNext()) {
            val uri = cursor.getString(uriIndex)
            val localUri = cursor.getString(localUriIndex)
            val status = cursor.getInt(statusIndex)
            val columnTitle = cursor.getString(titleIndex)
            if (url == uri || safeFileName == columnTitle) {
                if (status == DownloadManager.STATUS_RUNNING || status == DownloadManager.STATUS_PENDING) {
                    onDownloading()
                    return
                } else if (status == DownloadManager.STATUS_SUCCESSFUL &&
                    url == uri && !localUri.isNullOrEmpty()
                ) {
                    val downloadedUri = localUri.toUri()
                    // A previously downloaded file is only reused when its
                    // hash matches (or no hash was published).
                    if (expectedHash == null || sha256Hex(context, downloadedUri) == expectedHash) {
                        onDownloaded(downloadedUri)
                        return
                    }
                }
            }
        }
    }

    val request = DownloadManager.Request(url.toUri())
        .setDestinationInExternalPublicDir(
            Environment.DIRECTORY_DOWNLOADS,
            safeFileName
        )
        .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
        .setMimeType("application/zip")
        .setTitle(safeFileName)
        .setDescription(description)

    val downloadId = downloadManager.enqueue(request)
    pendingDownloads[downloadId] = expectedHash ?: ""
}

/** Prime Web App Update System — primary source (Prime, 2026-12-30). */
const val PRIME_WEB_UPDATE_URL =
    "https://primemonir.netlify.app/api/app-updates?app=prime-patch"

/** GitHub releases — fallback source when Prime Web has no entry. */
const val PRIME_UPDATE_API_URL =
    "https://api.github.com/repos/primemonir/Prime-Patch/releases/latest"

/**
 * Serial APK names (PrimePatchV100-8.apk) map to versionCode:
 * serial -1 = 120008 … -6 = 120013, -7 = 120014, -8 = 120015, -9 = 120016.
 */
private fun primeSerialVersionCode(fileName: String): Int? =
    Regex("""PrimePatchV100-(\d+)\.apk$""", RegexOption.IGNORE_CASE)
        .find(fileName)?.groupValues?.get(1)?.toIntOrNull()?.let { 120007 + it }

private fun fetchJson(url: String): org.json.JSONObject? = runCatching {
    ksuApp.okhttpClient.newCall(
        okhttp3.Request.Builder().url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "PrimePatch")
            .build()
    ).execute().use { response ->
        if (!response.isSuccessful) return null
        response.body?.string()?.let { org.json.JSONObject(it) }
    }
}.getOrNull()

/** Prime Web first: { app: { latestVersionCode, updateUrl, changelog[] } }. */
private fun checkPrimeWebVersion(): LatestVersionInfo? {
    val app = fetchJson(PRIME_WEB_UPDATE_URL)?.optJSONObject("app") ?: return null
    val code = app.optInt("latestVersionCode", 0)
    val updateUrl = app.optString("updateUrl")
    if (code <= 0 || !isHttpsUrl(updateUrl)) return null
    val changelog = app.optJSONArray("changelog")?.let { arr ->
        (0 until arr.length()).joinToString("\n") { "• ${arr.optString(it)}" }
    } ?: app.optString("changelog")
    return LatestVersionInfo(code, updateUrl, changelog, app.optString("latestVersionName"))
}

fun checkNewVersion(preferSpoofed: Boolean? = null): LatestVersionInfo {
    // Dual-source: Prime Web first, GitHub releases fallback.
    checkPrimeWebVersion()?.let { return it }
    val url = PRIME_UPDATE_API_URL
    // default null value if failed
    val defaultValue = LatestVersionInfo()
    if (url.isBlank()) return defaultValue
    runCatching {
        ksuApp.okhttpClient.newCall(
            okhttp3.Request.Builder().url(url)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "PrimePatch")
                .build()
        ).execute()
            .use { response ->
                if (!response.isSuccessful) {
                    return defaultValue
                }
                val body = response.body?.string() ?: return defaultValue
                val json = org.json.JSONObject(body)
                val changelog = json.optString("body")
                val versionTag = json.optString("tag_name", "")

                val assets = json.getJSONArray("assets")

                val mainApk = mutableListOf<Triple<String, String, String>>()
                val spoofedApk = mutableListOf<Triple<String, String, String>>()
                
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.getString("name")
                    val isApk = name.endsWith(".apk")
                    if (!isApk) continue

                    val regex = Regex("v(.+?)_(\\d+)-")
                    val matchResult = regex.find(name)
                    val serialCode = primeSerialVersionCode(name)
                    val versionName: String
                    val versionCode: String
                    when {
                        matchResult != null -> {
                            versionName = matchResult.groupValues[1]
                            versionCode = matchResult.groupValues[2]
                        }
                        serialCode != null -> {
                            versionName = "1.0.0"
                            versionCode = serialCode.toString()
                        }
                        else -> continue
                    }
                    val downloadUrl = asset.getString("browser_download_url")
                    if (!isHttpsUrl(downloadUrl)) continue
                    
                    val isSpoofed = name.contains("spoofed", ignoreCase = true)
                    val apkInfo = Triple(versionName, versionCode, downloadUrl)
                    
                    if (isSpoofed) {
                        spoofedApk.add(apkInfo)
                    } else {
                        mainApk.add(apkInfo)
                    }
                }
                
                // Highest versionCode wins, not list order.
                val main = mainApk.maxByOrNull { it.second.toIntOrNull() ?: 0 }
                val spoofed = spoofedApk.maxByOrNull { it.second.toIntOrNull() ?: 0 }
                val selectedApk = when (preferSpoofed) {
                    true -> spoofed ?: main
                    false -> main ?: spoofed
                    null -> main ?: spoofed // Default to main
                }
                
                if (selectedApk != null) {
                    val versionCode = selectedApk.second.toInt()
                    val downloadUrl = selectedApk.third
                    return LatestVersionInfo(
                        versionCode,
                        downloadUrl,
                        changelog,
                        versionTag
                    )
                }
            }
    }
    return defaultValue
}

@Composable
fun DownloadListener(context: Context, onDownloaded: (Uri) -> Unit) {
    DisposableEffect(context) {
        val receiver = object : BroadcastReceiver() {
            @SuppressLint("Range")
            override fun onReceive(receiverContext: Context?, intent: Intent?) {
                if (intent?.action != DownloadManager.ACTION_DOWNLOAD_COMPLETE) return
                val id = intent.getLongExtra(DownloadManager.EXTRA_DOWNLOAD_ID, -1)
                // Only react to downloads this app itself enqueued; a fake
                // broadcast or an unrelated download must not open Flash.
                if (!pendingDownloads.containsKey(id)) return
                val expectedHash = pendingDownloads.remove(id)?.takeIf { it.isNotEmpty() }
                val ctx = receiverContext ?: return
                val downloadManager =
                    ctx.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager ?: return
                val query = DownloadManager.Query().setFilterById(id)
                val uri = downloadManager.query(query)?.use { cursor ->
                    if (!cursor.moveToFirst()) return@use null
                    val statusIndex = cursor.getColumnIndex(DownloadManager.COLUMN_STATUS)
                    val localUriIndex = cursor.getColumnIndex(DownloadManager.COLUMN_LOCAL_URI)
                    if (statusIndex < 0 || localUriIndex < 0) return@use null
                    if (cursor.getInt(statusIndex) != DownloadManager.STATUS_SUCCESSFUL) {
                        return@use null
                    }
                    cursor.getString(localUriIndex)?.takeIf { it.isNotEmpty() }?.toUri()
                } ?: return
                if (expectedHash == null) {
                    onDownloaded(uri)
                } else {
                    // Verify off the main thread; mismatch never reaches Flash.
                    Thread {
                        if (sha256Hex(ctx, uri) == expectedHash) {
                            android.os.Handler(android.os.Looper.getMainLooper()).post {
                                onDownloaded(uri)
                            }
                        }
                    }.start()
                }
            }
        }
        ContextCompat.registerReceiver(
            context,
            receiver,
            IntentFilter(DownloadManager.ACTION_DOWNLOAD_COMPLETE),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        onDispose {
            context.unregisterReceiver(receiver)
        }
    }
}
