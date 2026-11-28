package com.fluxplayer.app.core.common

import java.util.concurrent.ConcurrentHashMap

object CloudPlaylistCache {
    data class FileMetadata(
        val fileName: String,
        val etag: String? = null,
        val size: Long? = null,
        val s3keyFlag: String? = null,
        val downloadUrl: String? = null,
        val parentPath: String? = null,
        val pickCode: String? = null,
    )

    private data class CachedUrl(val url: String, val timestamp: Long)

    private val resolvedUrls = ConcurrentHashMap<String, ConcurrentHashMap<String, CachedUrl>>()
    private val fileMetadata = ConcurrentHashMap<String, ConcurrentHashMap<String, FileMetadata>>()
    private const val URL_TTL_MS = 15 * 60 * 1000L // 15 分钟
    private const val MAX_ENTRIES_PER_PROVIDER = 1000

    fun getResolvedUrl(provider: String, fileId: String): String? {
        val cacheKey = CloudAccountIdentity.cacheKey(provider)
        val providerMap = resolvedUrls[cacheKey] ?: return null
        val entry = providerMap[fileId] ?: return null
        if (System.currentTimeMillis() - entry.timestamp > URL_TTL_MS) {
            providerMap.remove(fileId, entry)
            return null
        }
        return entry.url
    }

    fun putResolvedUrl(provider: String, fileId: String, url: String) {
        val providerMap = resolvedUrls.computeIfAbsent(CloudAccountIdentity.cacheKey(provider)) { ConcurrentHashMap() }
        val now = System.currentTimeMillis()
        if (providerMap.size >= MAX_ENTRIES_PER_PROVIDER) {
            providerMap.entries.removeIf { now - it.value.timestamp > URL_TTL_MS }
            if (providerMap.size >= MAX_ENTRIES_PER_PROVIDER) {
                providerMap.clear()
            }
        }
        providerMap[fileId] = CachedUrl(url, now)
    }

    fun getFileMetadata(provider: String, fileId: String): FileMetadata? {
        return fileMetadata[CloudAccountIdentity.cacheKey(provider)]?.get(fileId)
    }

    fun putFileMetadata(provider: String, fileId: String, metadata: FileMetadata) {
        val providerMap = fileMetadata.computeIfAbsent(CloudAccountIdentity.cacheKey(provider)) { ConcurrentHashMap() }
        if (providerMap.size >= MAX_ENTRIES_PER_PROVIDER && !providerMap.containsKey(fileId)) {
            providerMap.clear()
        }
        providerMap[fileId] = metadata
    }

    fun clearResolvedUrls(provider: String) {
        resolvedUrls.remove(CloudAccountIdentity.cacheKey(provider))
    }

    fun clear() {
        resolvedUrls.clear()
        fileMetadata.clear()
    }
}
