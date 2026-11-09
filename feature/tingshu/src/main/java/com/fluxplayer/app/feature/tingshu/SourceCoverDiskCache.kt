package com.fluxplayer.app.feature.tingshu

import coil3.disk.DiskCache
import java.io.File
import java.io.IOException
import okio.buffer
import okio.source

/** 本地文件读取器不会自动写入 Coil 磁盘缓存，这里补上书籍标识到图片字节的缓存。 */
internal object SourceCoverDiskCache {
    fun cacheFile(cache: DiskCache?, key: String?, file: File, writeEnabled: Boolean): DiskCache.Snapshot? {
        if (!writeEnabled || cache == null || key == null || !file.isFile || file.length() == 0L) return null
        val editor = try {
            cache.openEditor(key)
        } catch (_: IOException) {
            null
        } ?: return null
        return try {
            cache.fileSystem.sink(editor.metadata).use { }
            file.source().use { input ->
                cache.fileSystem.sink(editor.data).buffer().use { it.writeAll(input) }
            }
            editor.commitAndOpenSnapshot()
        } catch (_: IOException) {
            // 缓存不可写时仍允许直接读取原文件，不把缓存故障变成图片加载失败。
            runCatching { editor.abort() }
            null
        }
    }
}
