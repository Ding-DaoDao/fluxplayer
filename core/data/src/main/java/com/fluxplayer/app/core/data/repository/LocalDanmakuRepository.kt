package com.fluxplayer.app.core.data.repository

import android.content.Context
import android.net.Uri
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import com.fluxplayer.app.core.data.danmaku.DanmakuApiClient
import com.fluxplayer.app.core.data.danmaku.DanmakuDownloadManager
import com.fluxplayer.app.core.data.danmaku.PlatformDanmakuFetcher
import com.fluxplayer.app.core.data.danmaku.PlatformDanmakuRouter
import com.fluxplayer.app.core.model.AnimeMatch
import com.fluxplayer.app.core.model.DanmakuMatchResponse
import com.fluxplayer.app.core.model.DanmakuSource
import com.fluxplayer.app.core.model.EpisodeInfo
import java.io.InputStream
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private const val TAG = "LocalDanmakuRepository"

/**
 * 弹幕仓库实现。
 */
@Singleton
class LocalDanmakuRepository @Inject constructor(
    @ApplicationContext context: Context,
) : DanmakuRepository {

    private val apiClient = DanmakuApiClient()
    private val downloadManager = DanmakuDownloadManager(context)
    private val platformRouter = PlatformDanmakuRouter()

    override suspend fun matchVideo(
        source: DanmakuSource,
        fileName: String,
        fileHash: String,
        fileSize: Long,
        videoDurationSeconds: Long,
        matchMode: String,
    ): DanmakuMatchResponse? {
        if (DanmakuSource.isPlatformSource(source)) return null
        return apiClient.matchVideo(
            source = source,
            fileName = fileName,
            fileHash = fileHash,
            fileSize = fileSize,
            videoDurationSeconds = videoDurationSeconds,
            matchMode = matchMode,
        )
    }

    override suspend fun searchAnime(source: DanmakuSource, keyword: String): List<AnimeMatch> {
        // PLATFORM 源走独立 fetcher（B站、腾讯、芒果等），通用 API 源走 DanmakuApiClient
        if (DanmakuSource.isPlatformSource(source)) {
            return searchPlatformAnime(keyword, source)
        }
        return apiClient.searchAnime(source, keyword)
    }

    override suspend fun getEpisodes(source: DanmakuSource, anime: AnimeMatch): List<EpisodeInfo> {
        if (DanmakuSource.isPlatformSource(source)) {
            val fetcher = getPlatformFetcherBySource(source) ?: return emptyList()
            Log.d(TAG, "getEpisodes: routing to ${fetcher.name} animeId=${anime.animeId} url=${anime.url} title=${anime.title}")
            val result = fetcher.getEpisodes(anime)
            Log.d(TAG, "getEpisodes: ${fetcher.name} returned ${result.size} episodes")
            return result
        }
        return apiClient.getEpisodes(source, anime.animeId)
    }

    override suspend fun downloadAndCache(source: DanmakuSource, episode: EpisodeInfo): Uri? {
        val episodeId = episode.episodeId

        // 检查缓存（按 sourceId 隔离，避免多源 episodeId 碰撞）
        if (downloadManager.isCached(source.id, episodeId)) {
            return downloadManager.getCacheUri(source.id, episodeId)
        }

        // PLATFORM 源走独立 fetcher：需要用视频页面 URL 下载，而非 API episodeId
        val inputStream = if (DanmakuSource.isPlatformSource(source)) {
            val fetcher = getPlatformFetcherBySource(source) ?: return null
            val videoUrl = buildPlatformEpisodeUrl(source, episode)
            Log.d(TAG, "downloadAndCache: platform source -> fetcher=${fetcher.name} url=$videoUrl")
            fetcher.fetchDanmaku(videoUrl)
        } else {
            apiClient.downloadDanmaku(source, episodeId)
        } ?: return null

        // 保存到缓存
        val file = withContext(Dispatchers.IO) {
            inputStream.use { stream ->
                downloadManager.saveFromStream(source.id, episodeId, stream)
            }
        }

        return Uri.fromFile(file)
    }

    /**
     * 为平台源构造视频页面 URL，供 fetcher.fetchDanmaku 使用。
     * 优先使用 EpisodeInfo.url（API 返回的链接），否则根据 sourceId 推断。
     */
    private fun buildPlatformEpisodeUrl(source: DanmakuSource, episode: EpisodeInfo): String {
        // 优先用 API 返回的完整 URL（含 http://、https:// 以及 rrsp://、hxq:// 等自定义协议）
        val apiUrl = episode.url
        if (!apiUrl.isNullOrBlank() && apiUrl.contains("://")) {
            return apiUrl
        }

        // 根据平台类型构造 URL
        val sourceId = source.id.removePrefix("platform:")
        return when (sourceId) {
            "bilibili" -> "https://www.bilibili.com/bangumi/play/ep${episode.episodeId}"
            "tencent" -> "https://v.qq.com/x/cover/mzc00200.html"
            else -> {
                Log.w(TAG, "Cannot build URL for platform=$sourceId, url=${episode.url}")
                if (!apiUrl.isNullOrBlank()) "https://$apiUrl" else ""
            }
        }
    }

    override suspend fun fetchDanmakuByUrl(videoUrl: String): Uri? {
        val fetcher = platformRouter.matchFetcher(videoUrl)
        if (fetcher == null) {
            Log.w(TAG, "No fetcher matched for URL: $videoUrl")
            return null
        }
        Log.d(TAG, "Fetching danmaku via ${fetcher.name} for $videoUrl")
        val inputStream = fetcher.fetchDanmaku(videoUrl) ?: return null
        val cacheKey = generateCacheKey(videoUrl)
        return cacheDanmakuStream(inputStream, cacheKey)
    }

    override fun matchPlatformFetcher(videoUrl: String): PlatformDanmakuFetcher? {
        return platformRouter.matchFetcher(videoUrl)
    }

    override fun getAllPlatformFetchers(): List<PlatformDanmakuFetcher> {
        return platformRouter.allFetchers()
    }

    override suspend fun searchPlatformAnime(keyword: String, source: DanmakuSource): List<AnimeMatch> {
        val fetcher = getPlatformFetcherBySource(source) ?: return emptyList()
        return fetcher.search(keyword)
    }

    override fun getPlatformFetcherBySource(source: DanmakuSource): PlatformDanmakuFetcher? {
        val sourceId = source.id.removePrefix("platform:")
        return platformRouter.getFetcherBySourceId(sourceId)
    }

    override suspend fun cacheDanmakuStream(inputStream: InputStream, cacheKey: String): Uri =
        withContext(Dispatchers.IO) {
            val episodeId = cacheKey.hashCode()
            val file = inputStream.use { stream ->
                downloadManager.saveFromStream(episodeId, stream)
            }
            Uri.fromFile(file)
        }

    override fun isCached(episodeId: Int): Boolean {
        return downloadManager.isCached(episodeId)
    }

    override fun getCacheUri(episodeId: Int): Uri? {
        return downloadManager.getCacheUri(episodeId)
    }

    override fun clearCache() {
        downloadManager.clearAll()
    }

    private fun generateCacheKey(url: String): String {
        val digest = MessageDigest.getInstance("MD5")
        val hash = digest.digest(url.toByteArray(Charsets.UTF_8))
        return hash.joinToString("") { "%02x".format(it) }
    }
}
