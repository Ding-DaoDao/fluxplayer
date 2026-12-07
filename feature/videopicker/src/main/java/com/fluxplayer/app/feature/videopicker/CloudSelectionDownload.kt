package com.fluxplayer.app.feature.videopicker

import android.content.Context
import com.fluxplayer.app.core.data.cloud.CloudProviderFeatures
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
import com.fluxplayer.app.core.data.repository.CloudDownloadRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 使用完整的选中快照顺序下载，避免相邻文件的下载任务相互取消。 */
internal suspend fun CloudDownloadRepository.downloadCloudSelection(
    appContext: Context,
    features: CloudProviderFeatures,
    files: List<CloudRemoteFile>,
    headers: (String) -> Map<String, String>,
    onProgress: (String, Float, Long, Long, String?) -> Unit,
    onFailure: (String) -> Unit,
    onStart: (String) -> Unit = {},
) {
    val downloadableFiles = files.distinctBy { it.id }.filterNot { it.directory }
    if (downloadableFiles.isEmpty()) return

    val context = currentCoroutineContext()
    val progressNotificationId = DownloadNotificationHelper.nextNotificationId()
    val isBatch = downloadableFiles.size > 1
    var replacedProgressNotification = false
    onStart(DownloadNotificationHelper.buildStartMessage(downloadableFiles.first().name, downloadableFiles.size))

    try {
        for ((idx, file) in downloadableFiles.withIndex()) {
            context.ensureActive()
            onProgress(file.name, 0f, 0, 0, null)
            DownloadNotificationHelper.showProgress(
                context = appContext,
                notificationId = progressNotificationId,
                fileName = file.name,
                downloadedBytes = 0L,
                totalBytes = 0L,
                currentIndex = idx + 1,
                totalCount = downloadableFiles.size,
            )
            try {
                val url = features.resolvePersonalDownload(file)
                val result = download(
                    url = url,
                    fileName = file.name,
                    headers = headers(url),
                    provider = if (features.provider == "alipan") "aliyun" else features.provider,
                    onProgress = { event ->
                        context.ensureActive()
                        onProgress(event.fileName, event.progress, event.downloadedBytes, event.totalBytes, null)
                        DownloadNotificationHelper.showProgress(
                            context = appContext,
                            notificationId = progressNotificationId,
                            fileName = event.fileName,
                            downloadedBytes = event.downloadedBytes,
                            totalBytes = event.totalBytes,
                            currentIndex = idx + 1,
                            totalCount = downloadableFiles.size,
                        )
                    },
                )
                context.ensureActive()
                onProgress(result.fileName, 1f, result.size, result.size, result.filePath)
                val completedId = if (isBatch) {
                    DownloadNotificationHelper.nextNotificationId()
                } else {
                    replacedProgressNotification = true
                    progressNotificationId
                }
                DownloadNotificationHelper.showCompleted(
                    context = appContext,
                    notificationId = completedId,
                    filePath = result.filePath,
                    fileName = result.fileName,
                    totalCount = downloadableFiles.size,
                )
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                context.ensureActive()
                onProgress(file.name, 0f, 0, 0, null)
                val failedId = if (isBatch) {
                    DownloadNotificationHelper.nextNotificationId()
                } else {
                    replacedProgressNotification = true
                    progressNotificationId
                }
                DownloadNotificationHelper.showFailed(
                    context = appContext,
                    notificationId = failedId,
                    fileName = file.name,
                    errorMessage = error.message,
                )
                onFailure("${file.name} 下载失败：${error.message}")
            }
        }
        if (isBatch && !replacedProgressNotification) {
            DownloadNotificationHelper.cancel(appContext, progressNotificationId)
        }
    } catch (cancelled: CancellationException) {
        if (!replacedProgressNotification) {
            DownloadNotificationHelper.cancel(appContext, progressNotificationId)
        }
        throw cancelled
    }
}
