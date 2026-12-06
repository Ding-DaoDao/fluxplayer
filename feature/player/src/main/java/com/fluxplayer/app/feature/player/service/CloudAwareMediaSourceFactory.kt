package com.fluxplayer.app.feature.player.service

import android.net.Uri
import android.util.Log
import androidx.media3.common.MediaItem
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import com.fluxplayer.app.core.common.CloudAwareCacheKeyRegistry
import com.fluxplayer.app.core.common.CloudUriScheme
import com.fluxplayer.app.core.data.cache.PlaybackCacheManager

class CloudAwareMediaSourceFactory(
    private val authAwareFactory: DataSource.Factory,
    private val cacheKeyRegistry: CloudAwareCacheKeyRegistry? = null,
    private val playbackCacheManager: PlaybackCacheManager? = null,
) : MediaSource.Factory {

    private var cachedFactory = DefaultMediaSourceFactory(authAwareFactory)
    private val nonCachedFactory = DefaultMediaSourceFactory(authAwareFactory)
    private var storedDrmSessionManagerProvider: DrmSessionManagerProvider? = null
    private var storedLoadErrorHandlingPolicy: LoadErrorHandlingPolicy? = null

    @Volatile
    private var simpleCache: SimpleCache? = null

    @Volatile
    private var defaultCacheDataSourceFactory: CacheDataSource.Factory? = null

    fun updateCacheSettings(maxSizeBytes: Long) {
        val manager = playbackCacheManager ?: return
        val cache: SimpleCache = manager.getCache(maxSizeBytes)
        simpleCache = cache
        val cacheDataSourceFactory = buildDefaultCacheDataSourceFactory(cache)
        defaultCacheDataSourceFactory = cacheDataSourceFactory
        cachedFactory = DefaultMediaSourceFactory(cacheDataSourceFactory)
        storedDrmSessionManagerProvider?.let { cachedFactory.setDrmSessionManagerProvider(it) }
        storedLoadErrorHandlingPolicy?.let { cachedFactory.setLoadErrorHandlingPolicy(it) }
    }

    fun disableCache() {
        simpleCache = null
        defaultCacheDataSourceFactory = null
        cachedFactory = nonCachedFactory
    }

    /**
     * 为下一集预加载构建与 [createMediaSource] 完全一致的 [CacheDataSource]
     * （复用相同的上游请求头、云盘账号作用域和缓存键策略），确保切集时命中 SimpleCache。
     * 当缓存未启用或 URI 非 http/https 时返回 null。
     */
    fun createPrefetchCacheDataSource(mediaItem: MediaItem): CacheDataSource? {
        val cache = simpleCache ?: return null
        val uri = mediaItem.localConfiguration?.uri ?: return null
        if (uri.scheme !in listOf("http", "https")) return null

        val ownerUri = Uri.parse(mediaItem.mediaId)
        val ownerProvider = CloudUriScheme.getProvider(ownerUri)
        if (ownerProvider != null && authAwareFactory is AuthAwareDataSourceFactory) {
            val account = ownerUri.getQueryParameter("account") ?: "legacy"
            val scoped = authAwareFactory.forCloudAccount(ownerProvider, account)
            return buildCloudCacheDataSourceFactory(cache, mediaItem.mediaId, scoped).createDataSource()
        }

        cacheKeyRegistry?.let { registry ->
            if (CloudUriScheme.isCloudUri(ownerUri)) {
                registry.register(uri.toString(), mediaItem.mediaId)
            }
        }
        return defaultCacheDataSourceFactory?.createDataSource()
    }

    private fun buildDefaultCacheDataSourceFactory(cache: SimpleCache): CacheDataSource.Factory {
        val cacheDataSourceFactory = CacheDataSource.Factory()
            .setCache(cache)
            .setUpstreamDataSourceFactory(authAwareFactory)
            .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        val registry = cacheKeyRegistry
        if (registry != null) {
            cacheDataSourceFactory.setCacheKeyFactory { spec ->
                val resolvedUrl = spec.uri.toString()
                val originalUri = registry.getOriginalUri(resolvedUrl)
                if (originalUri != null) {
                    // 复合缓存键 = cloud URI + URL 路径
                    // 不同画质的 URL 路径不同 → 缓存键不同 → 互不干扰
                    // 同画质跨会话 CDN 域名可能变但路径不变 → 缓存可复用
                    val urlPath = try {
                        Uri.parse(resolvedUrl).path ?: resolvedUrl
                    } catch (_: Exception) {
                        resolvedUrl
                    }
                    "$originalUri|$urlPath"
                } else {
                    spec.key ?: resolvedUrl
                }
            }
        }
        return cacheDataSourceFactory
    }

    private fun buildCloudCacheDataSourceFactory(
        cache: SimpleCache,
        mediaId: String,
        scopedFactory: DataSource.Factory,
    ): CacheDataSource.Factory = CacheDataSource.Factory()
        .setCache(cache)
        .setUpstreamDataSourceFactory(scopedFactory)
        .setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
        .setCacheKeyFactory { spec -> "$mediaId|${spec.uri.path.orEmpty()}" }

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val uri = mediaItem.localConfiguration?.uri ?: Uri.EMPTY
        val ownerUri = Uri.parse(mediaItem.mediaId)
        val ownerProvider = CloudUriScheme.getProvider(ownerUri)
        if (ownerProvider != null && authAwareFactory is AuthAwareDataSourceFactory && uri.scheme in listOf("http", "https")) {
            val account = ownerUri.getQueryParameter("account") ?: "legacy"
            val scoped = authAwareFactory.forCloudAccount(ownerProvider, account)
            val cache = simpleCache
            // 清单文件绕过 SimpleCache 直接拉取：阿里云盘等直链的 HLS 清单带签名，过期后
            // 缓存中按 path 复用的旧清单仍指向已失效的分片地址，且写入一次性缓存键会污染磁盘缓存。
            val source: DataSource.Factory = if (cache != null) {
                val cachedSourceFactory = buildCloudCacheDataSourceFactory(cache, mediaItem.mediaId, scoped)
                DataSource.Factory { ManifestBypassDataSource(cachedSourceFactory, scoped) }
            } else {
                scoped
            }
            val ownedFactory = DefaultMediaSourceFactory(source)
            storedDrmSessionManagerProvider?.let { ownedFactory.setDrmSessionManagerProvider(it) }
            storedLoadErrorHandlingPolicy?.let { ownedFactory.setLoadErrorHandlingPolicy(it) }
            return ownedFactory.createMediaSource(mediaItem)
        }
        Log.d(TAG, "createMediaSource: uri=$uri, fragment=${uri.fragment}, mediaId=${mediaItem.mediaId}")

        // 云盘 URI (cloud://) 理论上已被 MediaItemEnricher 预解析为 HTTP URL。
        // 若仍出现 cloud URI，说明 enricher 未覆盖的异常路径，此时不能在主线程
        // runBlocking 解析（网络 IO 阻塞 → ANR），记录错误日志并交给下游兜底处理。
        if (CloudUriScheme.isCloudUri(uri)) {
            Log.e(
                TAG,
                "createMediaSource: cloud URI not pre-resolved (enricher should have handled it): $uri",
            )
            return nonCachedFactory.createMediaSource(mediaItem)
        }

        // 非云盘 URI：本地文件使用 nonCachedFactory，网络文件使用 cachedFactory
        val factory = if (uri.scheme in listOf("http", "https")) {
            // 如果 mediaId 是云盘 URI，注册缓存键映射
            cacheKeyRegistry?.let { registry ->
                val mediaIdUri = Uri.parse(mediaItem.mediaId)
                if (CloudUriScheme.isCloudUri(mediaIdUri)) {
                    registry.register(uri.toString(), mediaItem.mediaId)
                }
            }
            cachedFactory
        } else {
            nonCachedFactory
        }
        return factory.createMediaSource(mediaItem)
    }

    override fun getSupportedTypes(): IntArray {
        return cachedFactory.supportedTypes
    }

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
        storedDrmSessionManagerProvider = drmSessionManagerProvider
        cachedFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
        nonCachedFactory.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
        storedLoadErrorHandlingPolicy = loadErrorHandlingPolicy
        cachedFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        nonCachedFactory.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        return this
    }

    private class ManifestBypassDataSource(
        private val cachedFactory: DataSource.Factory,
        private val directFactory: DataSource.Factory,
    ) : DataSource {
        private val listeners = mutableListOf<TransferListener>()
        private var active: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            listeners.add(transferListener)
            active?.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val delegate = if (isManifestPath(dataSpec.uri.path.orEmpty())) {
                directFactory.createDataSource()
            } else {
                cachedFactory.createDataSource()
            }
            listeners.forEach(delegate::addTransferListener)
            active = delegate
            return delegate.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            active?.read(buffer, offset, length) ?: error("No active data source")

        override fun getUri(): Uri? = active?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            active?.responseHeaders ?: emptyMap()

        override fun close() {
            active?.close()
            active = null
        }
    }

    companion object {
        private const val TAG = "CloudAwareMediaSourceFactory"

        private fun isManifestPath(path: String): Boolean =
            path.endsWith(".m3u8", ignoreCase = true) || path.endsWith(".mpd", ignoreCase = true)
    }
}
