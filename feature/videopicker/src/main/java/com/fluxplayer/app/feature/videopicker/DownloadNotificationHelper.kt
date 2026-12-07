package com.fluxplayer.app.feature.videopicker

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.SystemClock
import android.util.Log
import android.webkit.MimeTypeMap
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.abs

/**
 * 系统通知栏下载进度 & 完成通知工具类。
 *
 * - 使用低优先级静默通道（[CHANNEL_ID]）展示下载进度，避免频繁震动/响铃。
 * - 内置进度节流，避免高频更新触发 Android `NotificationManager` 限流。
 * - 下载完成后生成可点击打开的通知，`.apk` 文件直接唤起系统包安装器。
 */
object DownloadNotificationHelper {

    private const val TAG = "DownloadNotifHelper"
    private const val CHANNEL_ID = "flux_downloads"
    private const val CHANNEL_NAME = "文件下载"
    private const val APK_MIME_TYPE = "application/vnd.android.package-archive"
    private const val PROGRESS_THROTTLE_MS = 500L
    private const val PROGRESS_MIN_INTERVAL_MS = 200L
    private const val PROGRESS_MIN_PERCENT_DELTA = 2

    private val idGenerator = AtomicInteger(20_001)
    private val progressThrottleMap = ConcurrentHashMap<Int, ThrottleState>()

    private data class ThrottleState(
        val lastNotifyMs: Long,
        val lastPercent: Int,
        val lastIndex: Int,
        val lastBytes: Long,
        val smoothedBytesPerSec: Double,
    )

    /** 分配唯一的下载通知 ID。 */
    fun nextNotificationId(): Int = idGenerator.getAndIncrement()

    /** 生成应用内「开始下载」提示文案。 */
    fun buildStartMessage(fileName: String, totalCount: Int = 1): String {
        return if (totalCount > 1) {
            "开始下载 $totalCount 个文件，可在通知栏查看进度"
        } else {
            "开始下载: $fileName，可在通知栏查看进度"
        }
    }

    /** 确保下载通知渠道已创建（Android 8.0+）。 */
    fun ensureChannel(context: Context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        if (manager.getNotificationChannel(CHANNEL_ID) != null) return
        val channel = NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_LOW,
        ).apply {
            setShowBadge(false)
        }
        manager.createNotificationChannel(channel)
    }

    /**
     * 更新系统通知栏中的下载进度（自动节流）。
     */
    fun showProgress(
        context: Context,
        notificationId: Int,
        fileName: String,
        downloadedBytes: Long,
        totalBytes: Long,
        currentIndex: Int = 1,
        totalCount: Int = 1,
    ) {
        if (!canPostNotifications(context)) return

        val indeterminate = totalBytes <= 0L
        val percent = if (indeterminate) {
            0
        } else {
            ((downloadedBytes * 100L) / totalBytes).toInt().coerceIn(0, 100)
        }

        val now = SystemClock.elapsedRealtime()
        val prev = progressThrottleMap[notificationId]
        val sameFile = prev != null && prev.lastIndex == currentIndex && downloadedBytes >= prev.lastBytes
        if (sameFile) {
            val elapsed = now - prev.lastNotifyMs
            if (elapsed < PROGRESS_MIN_INTERVAL_MS) return
            val percentChanged = !indeterminate && abs(percent - prev.lastPercent) >= PROGRESS_MIN_PERCENT_DELTA
            if (elapsed < PROGRESS_THROTTLE_MS && !percentChanged) return
        }

        val smoothedSpeed = if (sameFile) {
            val elapsedMs = (now - prev.lastNotifyMs).coerceAtLeast(1L)
            val deltaBytes = (downloadedBytes - prev.lastBytes).coerceAtLeast(0L)
            val instantBytesPerSec = deltaBytes * 1000.0 / elapsedMs.toDouble()
            if (prev.smoothedBytesPerSec > 0.0) {
                prev.smoothedBytesPerSec * 0.6 + instantBytesPerSec * 0.4
            } else {
                instantBytesPerSec
            }
        } else {
            0.0
        }

        progressThrottleMap[notificationId] = ThrottleState(
            lastNotifyMs = now,
            lastPercent = percent,
            lastIndex = currentIndex,
            lastBytes = downloadedBytes,
            smoothedBytesPerSec = smoothedSpeed,
        )

        ensureChannel(context)

        val title = if (totalCount > 1) {
            "正在下载 ($currentIndex/$totalCount) · $fileName"
        } else {
            fileName
        }
        val speedText = if (smoothedSpeed >= 1.0) formatSpeed(smoothedSpeed) else null
        val contentText = buildString {
            when {
                !indeterminate -> {
                    append("$percent% · ${formatBytes(downloadedBytes)} / ${formatBytes(totalBytes)}")
                }
                downloadedBytes > 0L -> {
                    append(formatBytes(downloadedBytes))
                }
                else -> {
                    append("正在连接...")
                }
            }
            if (speedText != null) {
                append(" · ")
                append(speedText)
            }
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle(title)
            .setContentText(contentText)
            .setProgress(100, percent, indeterminate)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        safeNotify(context, notificationId, notification)
    }

    /**
     * 显示下载完成通知；点击通知可直接打开文件或安装 APK。
     */
    fun showCompleted(
        context: Context,
        notificationId: Int,
        filePath: String,
        fileName: String,
        totalCount: Int = 1,
    ) {
        progressThrottleMap.remove(notificationId)
        if (!canPostNotifications(context)) return

        ensureChannel(context)

        val isApk = fileName.endsWith(".apk", ignoreCase = true) ||
            filePath.endsWith(".apk", ignoreCase = true)
        val openPendingIntent = buildOpenPendingIntent(context, notificationId, filePath, fileName, isApk)
        val subtitle = when {
            openPendingIntent == null -> "已保存 · $fileName"
            isApk -> "点击安装 · $fileName"
            else -> "点击打开 · $fileName"
        }

        val builder = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("下载完成")
            .setContentText(subtitle)
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)

        if (openPendingIntent != null) {
            builder.setContentIntent(openPendingIntent)
        }

        safeNotify(context, notificationId, builder.build())
    }

    /**
     * 显示下载失败通知。
     */
    fun showFailed(
        context: Context,
        notificationId: Int,
        fileName: String,
        errorMessage: String? = null,
    ) {
        progressThrottleMap.remove(notificationId)
        if (!canPostNotifications(context)) return

        ensureChannel(context)

        val contentText = if (!errorMessage.isNullOrBlank()) {
            "$fileName · $errorMessage"
        } else {
            fileName
        }

        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_notify_error)
            .setContentTitle("下载失败")
            .setContentText(contentText)
            .setProgress(0, 0, false)
            .setOngoing(false)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()

        safeNotify(context, notificationId, notification)
    }

    /**
     * 取消并移除指定通知。
     */
    fun cancel(context: Context, notificationId: Int) {
        progressThrottleMap.remove(notificationId)
        try {
            NotificationManagerCompat.from(context).cancel(notificationId)
        } catch (e: SecurityException) {
            Log.w(TAG, "cancel notification failed: ${e.message}")
        }
    }

    private fun buildOpenPendingIntent(
        context: Context,
        notificationId: Int,
        filePath: String,
        fileName: String,
        isApk: Boolean,
    ): PendingIntent? {
        val file = File(filePath)
        if (!file.exists()) return null

        val uri = try {
            FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                file,
            )
        } catch (e: IllegalArgumentException) {
            Log.w(TAG, "FileProvider cannot share path=$filePath: ${e.message}")
            return null
        }

        val mimeType = if (isApk) {
            APK_MIME_TYPE
        } else {
            resolveMimeType(fileName, filePath)
        }

        val openIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, mimeType)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }

        return PendingIntent.getActivity(
            context,
            notificationId,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun resolveMimeType(fileName: String, filePath: String): String {
        val ext = fileName.substringAfterLast('.', "")
            .ifBlank { filePath.substringAfterLast('.', "") }
            .lowercase(Locale.ROOT)
        if (ext.isEmpty()) return "*/*"
        if (ext == "apk") return APK_MIME_TYPE
        return MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext) ?: "*/*"
    }

    private fun canPostNotifications(context: Context): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.POST_NOTIFICATIONS,
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun safeNotify(
        context: Context,
        notificationId: Int,
        notification: android.app.Notification,
    ) {
        try {
            NotificationManagerCompat.from(context).notify(notificationId, notification)
        } catch (e: SecurityException) {
            Log.w(TAG, "notify blocked by permission: ${e.message}")
        }
    }

    private fun formatSpeed(bytesPerSec: Double): String {
        val units = arrayOf("B/s", "KB/s", "MB/s", "GB/s")
        var value = bytesPerSec.coerceAtLeast(0.0)
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return if (unitIndex == 0) {
            "${value.toLong()} B/s"
        } else {
            String.format(Locale.US, "%.1f %s", value, units[unitIndex])
        }
    }

    private fun formatBytes(bytes: Long): String {
        if (bytes <= 0L) return "0 B"
        val units = arrayOf("B", "KB", "MB", "GB", "TB")
        var value = bytes.toDouble()
        var unitIndex = 0
        while (value >= 1024.0 && unitIndex < units.lastIndex) {
            value /= 1024.0
            unitIndex++
        }
        return String.format(Locale.US, "%.1f %s", value, units[unitIndex])
    }
}
