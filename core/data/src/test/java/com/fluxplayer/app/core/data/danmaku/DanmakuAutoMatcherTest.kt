package com.fluxplayer.app.core.data.danmaku

import android.net.Uri
import com.fluxplayer.app.core.data.repository.DanmakuRepository
import com.fluxplayer.app.core.model.AnimeMatch
import com.fluxplayer.app.core.model.DanmakuAutoMatchResult
import com.fluxplayer.app.core.model.DanmakuMatchCandidate
import com.fluxplayer.app.core.model.DanmakuMatchResponse
import com.fluxplayer.app.core.model.DanmakuSource
import com.fluxplayer.app.core.model.DanmakuSourceType
import com.fluxplayer.app.core.model.EpisodeInfo
import java.io.InputStream
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

class DanmakuAutoMatcherTest {

    private val customFirst = DanmakuSource(
        id = "custom-1",
        name = "自定义源",
        baseUrl = "https://custom.example.com",
        type = DanmakuSourceType.CUSTOM,
        enabled = true,
    )

    private val platformFirst = DanmakuSource.BILIBILI.copy(enabled = true)
    private val dandanSecond = DanmakuSource.DANDANPLAY.copy(enabled = true)

    @Test
    fun firstPriorityPlatformSourceIsNotPreemptedBySecondSourceMatchApi() = runTest {
        val callOrder = mutableListOf<String>()
        val repo = FakeDanmakuRepository(
            onMatchVideo = { source, _ ->
                callOrder += "match:${source.id}"
                DanmakuMatchResponse(
                    isMatched = true,
                    matches = listOf(
                        DanmakuMatchCandidate(
                            episodeId = 2001,
                            animeId = 200,
                            animeTitle = "牧神记",
                            episodeTitle = "第1集",
                        ),
                    ),
                )
            },
            onSearchAnime = { source, _ ->
                callOrder += "search:${source.id}"
                if (source.id == platformFirst.id) {
                    listOf(AnimeMatch(animeId = 100, title = "牧神记", episodeCount = 26))
                } else {
                    emptyList()
                }
            },
            onGetEpisodes = { _, anime ->
                listOf(EpisodeInfo(episodeId = 1001, animeId = anime.animeId, title = "第1集", episodeNumber = 1))
            },
        )

        val matcher = DanmakuAutoMatcher(repo)
        val result = matcher.autoMatch(
            AutoMatchRequest(
                mediaId = "file:///storage/emulated/0/TestDir/牧神记 第1集.mp4",
                rawTitle = "牧神记 第1集.mp4",
                durationSeconds = 1200L,
                sources = listOf(platformFirst, dandanSecond),
            ),
        ) as DanmakuAutoMatchResult.Network

        assertEquals(platformFirst.id, result.source.id)
        assertEquals(listOf("search:${platformFirst.id}"), callOrder)
    }

    @Test
    fun fallsBackToSecondSourceOnlyAfterFirstSourceL2AndL3BothMiss() = runTest {
        val callOrder = mutableListOf<String>()
        val repo = FakeDanmakuRepository(
            onMatchVideo = { source, _ ->
                callOrder += "match:${source.id}"
                if (source.id == dandanSecond.id) {
                    DanmakuMatchResponse(
                        isMatched = true,
                        matches = listOf(
                            DanmakuMatchCandidate(
                                episodeId = 2002,
                                animeId = 200,
                                animeTitle = "牧神记",
                                episodeTitle = "第2集",
                            ),
                        ),
                    )
                } else {
                    null
                }
            },
            onSearchAnime = { source, _ ->
                callOrder += "search:${source.id}"
                emptyList()
            },
            onGetEpisodes = { _, anime ->
                listOf(EpisodeInfo(episodeId = 2002, animeId = anime.animeId, title = "第2集", episodeNumber = 2))
            },
        )

        val matcher = DanmakuAutoMatcher(repo)
        val result = matcher.autoMatch(
            AutoMatchRequest(
                mediaId = "file:///storage/emulated/0/TestDir/牧神记 第2集.mp4",
                rawTitle = "牧神记 第2集.mp4",
                durationSeconds = 1200L,
                sources = listOf(customFirst, dandanSecond),
            ),
        ) as DanmakuAutoMatchResult.Network

        assertEquals(dandanSecond.id, result.source.id)
        assertEquals(
            listOf("match:${customFirst.id}", "search:${customFirst.id}", "match:${dandanSecond.id}"),
            callOrder,
        )
    }

    private class FakeDanmakuRepository(
        private val onMatchVideo: suspend (DanmakuSource, String) -> DanmakuMatchResponse? = { _, _ -> null },
        private val onSearchAnime: suspend (DanmakuSource, String) -> List<AnimeMatch> = { _, _ -> emptyList() },
        private val onGetEpisodes: suspend (DanmakuSource, AnimeMatch) -> List<EpisodeInfo> = { _, _ -> emptyList() },
    ) : DanmakuRepository {
        override suspend fun matchVideo(
            source: DanmakuSource,
            fileName: String,
            fileHash: String,
            fileSize: Long,
            videoDurationSeconds: Long,
            matchMode: String,
        ): DanmakuMatchResponse? = onMatchVideo(source, fileName)

        override suspend fun searchAnime(source: DanmakuSource, keyword: String): List<AnimeMatch> =
            onSearchAnime(source, keyword)

        override suspend fun getEpisodes(source: DanmakuSource, anime: AnimeMatch): List<EpisodeInfo> =
            onGetEpisodes(source, anime)

        override suspend fun downloadAndCache(source: DanmakuSource, episode: EpisodeInfo): Uri? = null
        override suspend fun fetchDanmakuByUrl(videoUrl: String): Uri? = null
        override fun matchPlatformFetcher(videoUrl: String): PlatformDanmakuFetcher? = null
        override fun getAllPlatformFetchers(): List<PlatformDanmakuFetcher> = emptyList()
        override suspend fun searchPlatformAnime(keyword: String, source: DanmakuSource): List<AnimeMatch> = emptyList()
        override fun getPlatformFetcherBySource(source: DanmakuSource): PlatformDanmakuFetcher? = null
        override suspend fun cacheDanmakuStream(inputStream: InputStream, cacheKey: String): Uri =
            throw UnsupportedOperationException()
        override fun isCached(episodeId: Int): Boolean = false
        override fun getCacheUri(episodeId: Int): Uri? = null
        override fun clearCache() = Unit
    }
}
