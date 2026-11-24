package com.fluxplayer.app.feature.videopicker

import com.fluxplayer.app.core.data.cloud.CloudProviderFeatures
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
import com.fluxplayer.app.core.data.repository.CloudDownloadRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** 使用完整的选中快照顺序下载，避免相邻文件的下载任务相互取消。 */
internal suspend fun CloudDownloadRepository.downloadCloudSelection(
    features: CloudProviderFeatures,
    files: List<CloudRemoteFile>,
    headers: (String) -> Map<String, String>,
    onProgress: (String, Float, Long, Long, String?) -> Unit,
    onFailure: (String) -> Unit,
) {
    val context = currentCoroutineContext()
    for (file in files.distinctBy { it.id }) {
        if (file.directory) continue
        context.ensureActive()
        onProgress(file.name, 0f, 0, 0, null)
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
                },
            )
            context.ensureActive()
            onProgress(result.fileName, 1f, result.size, result.size, result.filePath)
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (error: Exception) {
            context.ensureActive()
            onProgress(file.name, 0f, 0, 0, null)
            onFailure("${file.name} 下载失败：${error.message}")
        }
    }
}
