package com.fluxplayer.app.core.data.danmaku

import android.content.Context
import android.net.Uri
import android.util.Log
import java.io.File
import java.io.InputStream
import java.util.zip.GZIPOutputStream

/**
 * 弹幕下载缓存管理器。
 *
 * 弹幕文件下载到 app 私有缓存目录 `danmaku_cache/` 中，
 * 以 episodeId 命名，格式为 Bilibili XML。
 */
class DanmakuDownloadManager(private val context: Context) {

    companion object {
        private const val TAG = "DanmakuDownloadManager"
        private const val CACHE_DIR = "danmaku_cache"
        internal const val MAX_CACHE_BYTES = 50L * 1024 * 1024 // 50 MB
        internal const val MAX_CACHE_FILES = 100
    }

    private val cacheDir: File
        get() = File(context.cacheDir, CACHE_DIR).also { it.mkdirs() }

    /**
     * 获取缓存文件路径（按 sourceId + episodeId 隔离，避免多源碰撞）。
     */
    fun getCacheFile(sourceId: String, episodeId: Int): File {
        val safePrefix = sourceId.replace(Regex("""[^a-zA-Z0-9._\-]"""), "_")
        return File(cacheDir, "${safePrefix}_$episodeId.xml")
    }

    /**
     * 获取缓存文件路径。
     * @param episodeId 剧集 ID
     * @return 缓存文件，可能不存在
     */
    fun getCacheFile(episodeId: Int): File {
        return File(cacheDir, "$episodeId.xml")
    }

    /**
     * 检查指定 sourceId + episodeId 的弹幕是否已缓存。
     */
    fun isCached(sourceId: String, episodeId: Int): Boolean {
        return getCacheFile(sourceId, episodeId).exists()
    }

    /**
     * 检查指定 episodeId 的弹幕是否已缓存。
     */
    fun isCached(episodeId: Int): Boolean {
        return getCacheFile(episodeId).exists()
    }

    /**
     * 获取缓存的 content URI（按 sourceId + episodeId 隔离）。
     */
    fun getCacheUri(sourceId: String, episodeId: Int): Uri? {
        val file = getCacheFile(sourceId, episodeId)
        if (!file.exists()) return null
        file.setLastModified(System.currentTimeMillis())
        return Uri.fromFile(file)
    }

    /**
     * 获取缓存的 content URI（用于 DanmakuParser）。
     * @return content URI，未缓存时返回 null
     */
    fun getCacheUri(episodeId: Int): Uri? {
        val file = getCacheFile(episodeId)
        if (!file.exists()) return null
        file.setLastModified(System.currentTimeMillis())
        return Uri.fromFile(file)
    }

    /**
     * 将弹幕 XML 以 GZIP 压缩写入缓存文件，并按 LRU 策略清理超限旧缓存。
     * @param episodeId 剧集 ID
     * @param xmlBytes XML 内容的字节数组
     * @return 写入的文件
     */
    fun saveToCache(episodeId: Int, xmlBytes: ByteArray): File {
        val file = getCacheFile(episodeId)
        writeGzipCompressed(file, xmlBytes.inputStream())
        Log.d(TAG, "Cached danmaku (gzip) to ${file.absolutePath} (${xmlBytes.size} -> ${file.length()} bytes)")
        pruneCacheIfNeeded(keepFile = file)
        return file
    }

    /**
     * 保存来自 API 的 XML 弹幕流（按 sourceId + episodeId 隔离，GZIP 压缩存储 + LRU 清理）。
     */
    fun saveFromStream(sourceId: String, episodeId: Int, inputStream: InputStream): File {
        val file = getCacheFile(sourceId, episodeId)
        val rawBytes = writeGzipCompressed(file, inputStream)
        Log.d(TAG, "Cached danmaku (gzip) to ${file.absolutePath} ($rawBytes -> ${file.length()} bytes)")
        pruneCacheIfNeeded(keepFile = file)
        return file
    }

    /**
     * 保存来自 API 的 XML 弹幕流（GZIP 压缩存储 + LRU 清理）。
     */
    fun saveFromStream(episodeId: Int, inputStream: InputStream): File {
        val file = getCacheFile(episodeId)
        val rawBytes = writeGzipCompressed(file, inputStream)
        Log.d(TAG, "Cached danmaku (gzip) to ${file.absolutePath} ($rawBytes -> ${file.length()} bytes)")
        pruneCacheIfNeeded(keepFile = file)
        return file
    }

    private fun writeGzipCompressed(target: File, inputStream: InputStream): Long {
        target.parentFile?.mkdirs()
        val tempFile = File(target.parentFile, "${target.name}.tmp")
        var rawBytes = 0L
        try {
            GZIPOutputStream(tempFile.outputStream().buffered()).use { gzipOut ->
                rawBytes = inputStream.copyTo(gzipOut)
            }
            if (target.exists()) target.delete()
            if (!tempFile.renameTo(target)) {
                tempFile.copyTo(target, overwrite = true)
                tempFile.delete()
            }
            target.setLastModified(System.currentTimeMillis())
        } catch (e: Exception) {
            tempFile.delete()
            throw e
        }
        return rawBytes
    }

    /** 按最近访问时间淘汰最旧的缓存文件，将总体积控制在 [maxBytes] 且总文件数控制在 [maxFiles] 以内。 */
    internal fun pruneCacheIfNeeded(
        keepFile: File? = null,
        maxBytes: Long = MAX_CACHE_BYTES,
        maxFiles: Int = MAX_CACHE_FILES,
    ) {
        val files = cacheDir.listFiles()?.filter { it.isFile && !it.name.endsWith(".tmp") } ?: return
        var totalBytes = files.sumOf { it.length() }
        var fileCount = files.size
        if (totalBytes <= maxBytes && fileCount <= maxFiles) return

        val oldestFirst = files.sortedBy { it.lastModified() }
        for (candidate in oldestFirst) {
            if (totalBytes <= maxBytes && fileCount <= maxFiles) break
            if (keepFile != null && candidate.absolutePath == keepFile.absolutePath) continue
            val size = candidate.length()
            if (candidate.delete()) {
                totalBytes -= size
                fileCount -= 1
            }
        }
    }

    /**
     * 删除指定 episodeId 的缓存。
     */
    fun deleteCache(episodeId: Int) {
        getCacheFile(episodeId).delete()
    }

    /**
     * 清空所有弹幕缓存。
     */
    fun clearAll() {
        cacheDir.listFiles()?.forEach { it.delete() }
        Log.d(TAG, "Cleared all danmaku cache")
    }

    /**
     * 获取缓存占用大小（字节）。
     */
    fun getCacheSize(): Long {
        return cacheDir.walk().filter { it.isFile }.sumOf { it.length() }
    }

    /**
     * 获取已缓存的 episodeId 列表。
     */
    fun getCachedEpisodeIds(): List<Int> {
        return cacheDir.listFiles()
            ?.mapNotNull { it.nameWithoutExtension.toIntOrNull() }
            ?: emptyList()
    }
}
