package com.jichi.velanav.update

import android.app.DownloadManager
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.Settings
import com.jichi.velanav.BuildConfig
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL

/** GitHub Release 中的最新版本信息 */
data class ReleaseInfo(
    val version: String,
    val body: String,
    val apkUrl: String
)

enum class UpdatePhase {
    IDLE,
    DOWNLOADING,
    INSTALLING,
    NEED_PERMISSION,
    FAILED
}

/**
 * 基于 GitHub Releases 的应用内更新：
 *  - 读取 latest release，挑选 .apk 资产
 *  - 版本号逐段比较
 *  - DownloadManager 下载后拉起系统安装器（无需 FileProvider）
 */
object UpdateManager {

    private const val API_URL = "https://api.github.com/repos/liliuli808/VelaNavWatchNav/releases/latest"
    private const val APK_MIME = "application/vnd.android.package-archive"

    suspend fun fetchLatest(): ReleaseInfo? = withContext(Dispatchers.IO) {
        try {
            val conn = (URL(API_URL).openConnection() as HttpURLConnection).apply {
                connectTimeout = 8000
                readTimeout = 8000
                setRequestProperty("Accept", "application/vnd.github+json")
                setRequestProperty("User-Agent", "VelaNav/${BuildConfig.VERSION_NAME}")
            }
            try {
                if (conn.responseCode != 200) return@withContext null
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val json = JSONObject(body)
                val tag = json.optString("tag_name").trim()
                val assets = json.optJSONArray("assets") ?: return@withContext null
                for (i in 0 until assets.length()) {
                    val asset = assets.getJSONObject(i)
                    val name = asset.optString("name")
                    if (name.endsWith(".apk", ignoreCase = true)) {
                        return@withContext ReleaseInfo(
                            version = tag.removePrefix("v").removePrefix("V"),
                            body = json.optString("body"),
                            apkUrl = asset.optString("browser_download_url")
                        )
                    }
                }
                null
            } finally {
                conn.disconnect()
            }
        } catch (_: Throwable) {
            null
        }
    }

    /** remote 版本是否高于 current，例如 1.0.2 > 1.0.1 */
    fun isNewer(remote: String, current: String = BuildConfig.VERSION_NAME): Boolean {
        val r = remote.split('.').mapNotNull { it.toIntOrNull() }
        val c = current.split('.').mapNotNull { it.toIntOrNull() }
        if (r.isEmpty()) return false
        for (i in 0 until maxOf(r.size, c.size)) {
            val a = r.getOrElse(i) { 0 }
            val b = c.getOrElse(i) { 0 }
            if (a != b) return a > b
        }
        return false
    }

    fun canInstall(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O ||
            context.packageManager.canRequestPackageInstalls()

    fun openInstallPermissionSettings(context: Context) {
        try {
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            )
        } catch (_: Throwable) {
        }
    }

    /**
     * 下载并拉起系统安装器。
     * 返回 INSTALLING 表示安装界面已打开；NEED_PERMISSION 表示需用户先允许安装未知应用。
     */
    suspend fun downloadAndInstall(context: Context, info: ReleaseInfo): UpdatePhase {
        if (!canInstall(context)) {
            openInstallPermissionSettings(context)
            return UpdatePhase.NEED_PERMISSION
        }
        val dm = context.getSystemService(Context.DOWNLOAD_SERVICE) as? DownloadManager
            ?: return UpdatePhase.FAILED

        return withContext(Dispatchers.IO) {
            val fileName = "VelaNav-${info.version}.apk"
            val request = try {
                DownloadManager.Request(Uri.parse(info.apkUrl))
                    .setTitle("VelaNav ${info.version}")
                    .setDescription("正在下载更新…")
                    .setMimeType(APK_MIME)
                    .setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                    .setDestinationInExternalFilesDir(
                        context,
                        Environment.DIRECTORY_DOWNLOADS,
                        fileName
                    )
            } catch (_: Throwable) {
                return@withContext UpdatePhase.FAILED
            }

            val id = try {
                dm.enqueue(request)
            } catch (_: Throwable) {
                return@withContext UpdatePhase.FAILED
            }

            var waitedMs = 0L
            while (waitedMs < MAX_WAIT_MS) {
                delay(1000)
                waitedMs += 1000
                val status = dm.query(DownloadManager.Query().setFilterById(id))?.use { c ->
                    if (c.moveToFirst()) {
                        c.getInt(c.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS))
                    } else {
                        -1
                    }
                } ?: -1
                when (status) {
                    DownloadManager.STATUS_SUCCESSFUL -> {
                        val uri = dm.getUriForDownloadedFile(id)
                            ?: return@withContext UpdatePhase.FAILED
                        withContext(Dispatchers.Main) { launchInstaller(context, uri) }
                        return@withContext UpdatePhase.INSTALLING
                    }
                    DownloadManager.STATUS_FAILED -> return@withContext UpdatePhase.FAILED
                }
            }
            UpdatePhase.FAILED
        }
    }

    private fun launchInstaller(context: Context, uri: Uri) {
        try {
            context.startActivity(
                Intent(Intent.ACTION_VIEW).apply {
                    setDataAndType(uri, APK_MIME)
                    addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
                }
            )
        } catch (_: Throwable) {
        }
    }

    private const val MAX_WAIT_MS = 15 * 60_000L
}
