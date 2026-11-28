package com.fluxplayer.app.core.tingshu

import android.app.DownloadManager
import android.content.Context
import android.net.Uri
import com.fluxplayer.app.core.common.SharedHttpClient
import java.io.File
import java.security.MessageDigest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject

data class ListeningDownload(val status: Int, val downloaded: Long, val size: Long, val reason: Int = 0)

/** 下载交给系统持续执行，应用重启后仍可查询状态并优先播放已完成的音频。 */
class ListeningDownloads(context: Context) {
    private val app = context.applicationContext
    private val manager = app.getSystemService(Context.DOWNLOAD_SERVICE) as DownloadManager
    private val prefs = app.getSharedPreferences("listening_downloads", Context.MODE_PRIVATE)
    private val client = SharedHttpClient.newBuilder().connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS).readTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
    private val directory = File(app.getExternalFilesDir(null) ?: app.filesDir, "listening_audio").apply { mkdirs() }
    var limitBytes: Long
        get() = prefs.getLong("limit", 2L * 1024 * 1024 * 1024)
        set(value) {
            prefs.edit().putLong("limit", value.coerceAtLeast(512L * 1024 * 1024)).apply()
        }

    fun state(book: ListeningBook, index: Int): ListeningDownload? = record(book, index)?.let { data ->
        manager.query(DownloadManager.Query().setFilterById(data.getLong("id")))?.use { cursor ->
            if (!cursor.moveToFirst()) return@use null
            ListeningDownload(cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)), cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)), cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)), cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON)))
        }
    }

    fun offlineUri(book: ListeningBook, index: Int): Uri? {
        val data = record(book, index) ?: return null
        if (state(book, index)?.status != DownloadManager.STATUS_SUCCESSFUL) return null
        return File(directory, data.getString("file")).takeIf { it.isFile && it.length() > 0 }?.let(Uri::fromFile)
    }

    fun states(book: ListeningBook): Map<Int, ListeningDownload> {
        val records = book.episodes.indices.mapNotNull { index -> record(book, index)?.let { it.getLong("id") to index } }.toMap()
        if (records.isEmpty()) return emptyMap()
        return manager.query(DownloadManager.Query().setFilterById(*records.keys.toLongArray()))?.use { cursor ->
            buildMap {
                while (cursor.moveToNext()) {
                    val index = records[cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID))] ?: continue
                    put(index, ListeningDownload(cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)), cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_BYTES_DOWNLOADED_SO_FAR)), cursor.getLong(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_TOTAL_SIZE_BYTES)), cursor.getInt(cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_REASON))))
                }
            }
        }.orEmpty()
    }

    suspend fun enqueue(repository: TingshuRepository, book: ListeningBook, index: Int, allowMetered: Boolean = false): Unit = withContext(Dispatchers.IO) {
        if (state(book, index)?.status in setOf(DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED) || offlineUri(book, index) != null) return@withContext
        val resource = repository.resolve(book, index)
        val headers = resource.headers + repository.playbackHeaders(book.sourceId, resource.url)
        val size = DownloadResourceProbe(client).size(resource.url, headers)
        val coroutineContext = currentCoroutineContext()
        coroutineContext.ensureActive()
        synchronized(lock) {
            coroutineContext.ensureActive()
            if (state(book, index)?.status in setOf(DownloadManager.STATUS_PENDING, DownloadManager.STATUS_RUNNING, DownloadManager.STATUS_PAUSED) || offlineUri(book, index) != null) return@synchronized
            require(size <= limitBytes - reservedBytes()) { "离线空间不足，请清理已下载音频或提高空间上限" }
            require(size < directory.usableSpace - 50L * 1024 * 1024) { "设备剩余存储空间不足" }
            val key = key(book, index)
            val previous = record(book, index)
            val destination = File(directory, "$key-${java.util.UUID.randomUUID()}.audio")
            val download = DownloadManager.Request(Uri.parse(resource.url)).setTitle("${book.title} · ${book.episodes[index].title}")
                .setDestinationUri(Uri.fromFile(destination)).setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED)
                .setAllowedOverMetered(allowMetered).setAllowedOverRoaming(false)
            headers.forEach { (name, value) -> download.addRequestHeader(name, value) }
            coroutineContext.ensureActive()
            val id = manager.enqueue(download)
            val saved = prefs.edit().putString(key, JSONObject().put("id", id).put("file", destination.name).put("size", size).toString()).commit()
            if (!saved) {
                manager.remove(id)
                // commit 失败也可能已更新内存，恢复旧记录以保持查询一致。
                prefs.edit().apply {
                    if (previous == null) remove(key) else putString(key, previous.toString())
                }.apply()
                error("下载记录保存失败，请重试")
            }
            previous?.let { manager.remove(it.getLong("id")) }
        }
    }

    fun reservedBytes(): Long {
        val sizesById = mutableMapOf<Long, Long>()
        prefs.all.values.filterIsInstance<String>().forEach { raw ->
            runCatching {
                val data = JSONObject(raw)
                val id = data.getLong("id")
                sizesById[id] = (sizesById[id] ?: 0L) + data.optLong("size")
            }
        }
        if (sizesById.isEmpty()) return 0L
        val ids = sizesById.keys
        return runCatching {
            manager.query(DownloadManager.Query().setFilterById(*ids.toLongArray()))?.use { cursor ->
                val idColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_ID)
                val statusColumn = cursor.getColumnIndexOrThrow(DownloadManager.COLUMN_STATUS)
                var total = 0L
                while (cursor.moveToNext()) {
                    if (cursor.getInt(statusColumn) != DownloadManager.STATUS_FAILED) {
                        total += sizesById[cursor.getLong(idColumn)] ?: 0L
                    }
                }
                total
            } ?: 0L
        }.getOrDefault(0L)
    }

    fun remove(book: ListeningBook, index: Int) = synchronized(lock) {
        val key = key(book, index)
        record(book, index)?.let { manager.remove(it.getLong("id")) }
        prefs.edit().remove(key).apply()
    }

    fun clear() = synchronized(lock) {
        val limit = limitBytes
        prefs.all.values.filterIsInstance<String>().forEach { raw -> runCatching { manager.remove(JSONObject(raw).getLong("id")) } }
        prefs.edit().clear().putLong("limit", limit).apply()
        directory.listFiles().orEmpty().forEach { it.delete() }
    }

    private fun record(book: ListeningBook, index: Int): JSONObject? = prefs.getString(key(book, index), null)?.let { runCatching { JSONObject(it) }.getOrNull() }
    private fun key(book: ListeningBook, index: Int): String = MessageDigest.getInstance("SHA-256").digest("${book.key}\u0000${book.episodes[index].url}".toByteArray()).joinToString("") { "%02x".format(it) }

    companion object {
        private val lock = Any()
    }
}
