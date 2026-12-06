package com.fluxplayer.app.feature.player.service

import android.net.Uri
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.CacheWriter
import com.fluxplayer.app.core.common.CloudAccountIdentity
import com.fluxplayer.app.core.common.CloudAwareCacheKeyRegistry
import com.fluxplayer.app.core.common.CloudPlaylistCache
import com.fluxplayer.app.core.common.CloudUriScheme
import com.fluxplayer.app.core.common.sanitizeUrl
import com.fluxplayer.app.core.data.cloud.CloudUriResolver
import com.fluxplayer.app.feature.player.extensions.outroMs
import java.io.InterruptedIOException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext

/**
 * 下一集预加载助手：
 * 1. 在当前剧集距结尾（或片尾跳过点）60 秒内触发，每集仅触发一次。
 * 2. 若下一集为未解析的 cloud:// 或已过期的云盘直链，后台预解析并刷新播放列表项。
 * 3. 开启播放缓存时，通过 Media3 [CacheWriter] 预取下一集前 4 MB 数据到 SimpleCache，
 *    复用 [CloudAwareMediaSourceFactory] 完全一致的上游请求头与缓存键策略。
 */
@OptIn(UnstableApi::class)
internal class NextEpisodePreloader(
    private val scope: CoroutineScope,
    private val cloudUriResolver: CloudUriResolver,
    private val cacheKeyRegistry: CloudAwareCacheKeyRegistry,
    private val mediaSourceFactory: CloudAwareMediaSourceFactory,
    private val isPlaybackCacheEnabled: () -> Boolean,
    private val ioDispatcher: CoroutineDispatcher = Dispatchers.IO,
    private val mainDispatcher: CoroutineDispatcher = Dispatchers.Main,
) {
    private data class PreloadKey(
        val nextIndex: Int,
        val mediaId: String,
        val uri: String,
    )

    private var preloadJob: Job? = null
    private var lastAttemptedKey: PreloadKey? = null
    private var selfReplacingUri: String? = null

    /**
     * 主线程定时检查播放进度；满足条件时触发下一集预解析与首段字节预取。
     */
    fun onProgressTick(player: Player) {
        if (!player.isPlaying || !player.hasNextMediaItem()) return
        val currentItem = player.currentMediaItem ?: return
        val durationMs = player.duration
        val currentPositionMs = player.currentPosition
        if (currentPositionMs < 0L) return

        val effectiveEndMs = computeEffectiveEndMs(durationMs, currentItem.mediaMetadata.outroMs)
        if (effectiveEndMs <= 0L || effectiveEndMs == C.TIME_UNSET) return
        if (effectiveEndMs - currentPositionMs > PRELOAD_LEAD_TIME_MS) return

        val nextIndex = player.nextMediaItemIndex
        if (nextIndex == C.INDEX_UNSET ||
            nextIndex == player.currentMediaItemIndex ||
            nextIndex !in 0 until player.mediaItemCount
        ) {
            return
        }

        val nextItem = player.getMediaItemAt(nextIndex)
        val nextUriStr = nextItem.localConfiguration?.uri?.toString().orEmpty()
        val key = PreloadKey(
            nextIndex = nextIndex,
            mediaId = nextItem.mediaId,
            uri = nextUriStr,
        )
        if (lastAttemptedKey == key) return

        preloadJob?.cancel()
        lastAttemptedKey = key
        preloadJob = scope.launch(ioDispatcher) {
            runPreload(player, nextIndex, nextItem, key)
        }
    }

    /**
     * 播放列表变化时，仅当下一集目标实际变更（排除自身 replaceMediaItem 刷新）才取消当前预加载。
     */
    fun onPlaylistChanged(player: Player) {
        val attempted = lastAttemptedKey ?: return
        if (player.mediaItemCount == 0 || !player.hasNextMediaItem()) {
            cancel()
            return
        }
        val currentNextIndex = player.nextMediaItemIndex
        if (currentNextIndex != attempted.nextIndex || currentNextIndex !in 0 until player.mediaItemCount) {
            cancel()
            return
        }
        val currentNextItem = player.getMediaItemAt(currentNextIndex)
        val currentUri = currentNextItem.localConfiguration?.uri?.toString().orEmpty()
        if (currentNextItem.mediaId != attempted.mediaId ||
            (currentUri != attempted.uri && currentUri != selfReplacingUri)
        ) {
            cancel()
        }
    }

    /**
     * 取消进行中的预加载任务（含正在执行的 CacheWriter）并重置状态。
     */
    fun cancel() {
        preloadJob?.cancel()
        preloadJob = null
        lastAttemptedKey = null
        selfReplacingUri = null
    }

    /**
     * 取消进行中的预加载任务并短暂等待其退出，避免 Service 销毁时与 SimpleCache.release() 竞争。
     */
    suspend fun cancelAndJoin() {
        val job = preloadJob
        cancel()
        job?.join()
    }

    private suspend fun runPreload(
        player: Player,
        nextIndex: Int,
        initialNextItem: MediaItem,
        initialKey: PreloadKey,
    ) {
        var effectiveItem = initialNextItem
        val currentUri = initialNextItem.localConfiguration?.uri
        val cloudOriginUri = findCloudOriginUri(initialNextItem)

        // 1. 云盘 URL 预解析或过期刷新
        val needsResolve = when {
            cloudOriginUri == null -> false
            currentUri == null || CloudUriScheme.isCloudUri(currentUri) -> true
            else -> isCloudUrlExpiredOrMissing(cloudOriginUri)
        }

        if (needsResolve && cloudOriginUri != null) {
            val resolvedUri = try {
                cloudUriResolver.resolve(cloudOriginUri)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Next episode cloud URI pre-resolve failed: $cloudOriginUri", e)
                null
            }

            if (resolvedUri != null) {
                cacheKeyRegistry.register(resolvedUri.toString(), cloudOriginUri.toString())
                Log.d(
                    TAG,
                    "Pre-resolved next episode [$nextIndex]: $cloudOriginUri -> ${sanitizeUrl(resolvedUri.toString())}",
                )
                val updated = withContext(mainDispatcher) {
                    if (!isActive || lastAttemptedKey != initialKey) return@withContext null
                    if (nextIndex !in 0 until player.mediaItemCount) return@withContext null
                    if (player.currentMediaItemIndex == nextIndex) return@withContext null
                    val latestItem = player.getMediaItemAt(nextIndex)
                    if (latestItem.mediaId != initialNextItem.mediaId) return@withContext null

                    val newItem = latestItem.buildUpon()
                        .setUri(resolvedUri)
                        .setMediaId(latestItem.mediaId)
                        .build()
                    val refreshedKey = initialKey.copy(uri = resolvedUri.toString())
                    selfReplacingUri = resolvedUri.toString()
                    try {
                        lastAttemptedKey = refreshedKey
                        player.replaceMediaItem(nextIndex, newItem)
                    } finally {
                        selfReplacingUri = null
                    }
                    newItem
                }
                if (updated != null) {
                    effectiveItem = updated
                } else {
                    // 列表已变更或已切入该集，不再继续字节预取
                    return
                }
            } else {
                // 云盘直链解析/刷新失败时不回退预取可能已过期的旧链接
                return
            }
        }

        // 2. 开启播放缓存时，对 http/https 渐进式流预取前 4 MB 到 SimpleCache
        if (!isPlaybackCacheEnabled()) return
        val targetUri = effectiveItem.localConfiguration?.uri ?: return
        if (!isPrefetchableProgressiveHttpUri(targetUri)) return

        val cacheDataSource = mediaSourceFactory.createPrefetchCacheDataSource(effectiveItem) ?: return
        val dataSpec = DataSpec.Builder()
            .setUri(targetUri)
            .setPosition(0L)
            .setLength(PREFETCH_BYTES)
            .build()

        val cacheWriter = CacheWriter(
            cacheDataSource,
            dataSpec,
            ByteArray(BUFFER_SIZE_BYTES),
            null,
        )
        val cancelHandle = currentCoroutineContext()[Job]?.invokeOnCompletion { cause ->
            if (cause != null) {
                cacheWriter.cancel()
            }
        }
        try {
            runInterruptible(ioDispatcher) {
                cacheWriter.cache()
            }
            Log.d(
                TAG,
                "Prefetched next episode [$nextIndex] (up to $PREFETCH_BYTES bytes): mediaId=${effectiveItem.mediaId}",
            )
        } catch (e: CancellationException) {
            cacheWriter.cancel()
            throw e
        } catch (e: InterruptedIOException) {
            if (!currentCoroutineContext().isActive) {
                throw CancellationException("Next episode prefetch cancelled", e)
            }
            Log.w(TAG, "Next episode prefetch interrupted [$nextIndex]: ${effectiveItem.mediaId}", e)
        } catch (e: Exception) {
            Log.w(TAG, "Next episode prefetch failed [$nextIndex]: ${effectiveItem.mediaId}", e)
        } finally {
            cancelHandle?.dispose()
        }
    }

    private fun findCloudOriginUri(item: MediaItem): Uri? {
        item.localConfiguration?.uri?.takeIf { CloudUriScheme.isCloudUri(it) }?.let { return it }
        val mediaIdUri = runCatching { item.mediaId.toUri() }.getOrNull()
        if (mediaIdUri != null && CloudUriScheme.isCloudUri(mediaIdUri)) return mediaIdUri
        val extraOrigin = item.mediaMetadata.extras?.getString("cloudOriginUri")
            ?: item.mediaMetadata.extras?.getString("cloud_origin_uri")
        if (!extraOrigin.isNullOrBlank()) {
            val extraUri = runCatching { extraOrigin.toUri() }.getOrNull()
            if (extraUri != null && CloudUriScheme.isCloudUri(extraUri)) return extraUri
        }
        return null
    }

    private fun isCloudUrlExpiredOrMissing(cloudUri: Uri): Boolean {
        val provider = CloudUriScheme.getProvider(cloudUri) ?: return false
        val fileId = CloudUriScheme.getFileId(cloudUri) ?: return false
        val account = cloudUri.getQueryParameter("account") ?: "legacy"
        val spaceId = cloudUri.getQueryParameter("space")
        val cacheProvider = if (spaceId == null) provider else "$provider:space:$spaceId"
        val cached = CloudAccountIdentity.runAs(provider, account) {
            CloudPlaylistCache.getResolvedUrl(cacheProvider, fileId)
        }
        return cached == null
    }

    companion object {
        private const val TAG = "NextEpisodePreloader"
        const val TICK_INTERVAL_MS = 2_000L
        const val PRELOAD_LEAD_TIME_MS = 60_000L
        const val PREFETCH_BYTES = 4L * 1024 * 1024
        private const val BUFFER_SIZE_BYTES = 128 * 1024

        internal fun computeEffectiveEndMs(durationMs: Long, outroMs: Long?): Long {
            if (durationMs <= 0L || durationMs == C.TIME_UNSET) return C.TIME_UNSET
            val outroStartMs = when {
                outroMs == null -> null
                outroMs < -1L -> durationMs + outroMs
                outroMs > 0L -> outroMs
                else -> null
            }
            return if (outroStartMs != null && outroStartMs > 0L) {
                minOf(durationMs, outroStartMs)
            } else {
                durationMs
            }
        }

        internal fun isPrefetchableProgressiveHttpUri(uri: Uri): Boolean {
            val scheme = uri.scheme?.lowercase() ?: return false
            if (scheme != "http" && scheme != "https") return false
            val path = uri.path.orEmpty().lowercase()
            if (path.endsWith(".m3u8") || path.endsWith(".mpd")) return false
            return true
        }
    }
}
