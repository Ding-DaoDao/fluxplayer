package com.fluxplayer.app.core.data.danmaku

import android.util.Log
import com.fluxplayer.app.core.data.repository.DanmakuRepository
import com.fluxplayer.app.core.model.AnimeMatch
import com.fluxplayer.app.core.model.DanmakuAutoMatchResult
import com.fluxplayer.app.core.model.DanmakuSource
import com.fluxplayer.app.core.model.EpisodeInfo
import com.fluxplayer.app.core.model.ParsedVideoTitle
import java.io.File
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

private const val TAG = "DanmakuAutoMatcher"

private fun logD(msg: String) {
    runCatching { Log.d(TAG, msg) }
}

private fun logW(msg: String, tr: Throwable? = null) {
    runCatching { if (tr != null) Log.w(TAG, msg, tr) else Log.w(TAG, msg) }
}

private const val HASH_CHUNK_BYTES = 16 * 1024 * 1024 // 16MB
private const val ZERO_HASH = "00000000000000000000000000000000"
private const val MATCH_API_TIMEOUT_MS = 3_500L
private const val PER_SOURCE_TIMEOUT_MS = 10_000L
private const val MIN_SEARCH_ANIME_SCORE = 0.58
private const val MIN_MATCH_CANDIDATE_SCORE = 0.72
private const val MIN_VIDEO_DURATION_SECONDS = 60L

data class AutoMatchRequest(
    val mediaId: String,
    val rawTitle: String,
    val localVideoPath: String? = null,
    val parentPath: String? = null,
    val localDanmakuDir: String? = null,
    val durationSeconds: Long = 0L,
    val sources: List<DanmakuSource>,
    val preferredSourceId: String? = null,
    val siblingTitles: List<String> = emptyList(),
)

/**
 * 视频播放自动弹幕匹配引擎（L0 本地同名 -> 仅第一优先级可用源 L2/L3）。
 *
 * - L0：本地同名弹幕文件（视频同目录 / 配置的本地弹幕目录，0 网络开销）
 * - L2/L3：仅使用从左到右第一个已启用弹幕源，不跨源向下轮询；
 *   若该源搜到候选动漫列表但未能自动定集/下载失败，返回 [DanmakuAutoMatchResult.PartialSearch] 供面板直接展示。
 */
@Singleton
class DanmakuAutoMatcher @Inject constructor(
    private val danmakuRepository: DanmakuRepository,
) {
    private val localDanmakuExtensions = listOf("xml", "json", "bilibili")

    suspend fun autoMatch(
        request: AutoMatchRequest,
        onSearchStarted: ((DanmakuSource, String) -> Unit)? = null,
        onValidateNetworkCandidate: (suspend (DanmakuAutoMatchResult.Network) -> Boolean)? = null,
    ): DanmakuAutoMatchResult? = withContext(Dispatchers.IO) {
        // 1) L0：本地同名弹幕（不依赖网络，不受短视频过滤影响）
        findLocalSameNameDanmaku(request)?.let { localFile ->
            logD("L0 hit local danmaku: ${localFile.absolutePath}")
            return@withContext DanmakuAutoMatchResult.LocalFile(localFile.absolutePath)
        }

        val orderedSources = buildOrderedEnabledSources(request.sources, request.preferredSourceId)
        val primarySource = orderedSources.firstOrNull() ?: run {
            logD("No enabled danmaku sources, skip auto-match")
            return@withContext null
        }

        val parentDirNames = VideoTitleParser.extractParentDirNames(
            request.parentPath ?: request.localVideoPath?.let { File(it).parent },
        )
        val parsed = VideoTitleParser.parse(request.rawTitle, parentDirNames, request.siblingTitles)

        // 仅对无明确季/集标记的短视频跳过网络搜索；带 S03E02/第X集 等明确剧集标记的测试片仍正常匹配
        if (request.durationSeconds in 1 until MIN_VIDEO_DURATION_SECONDS &&
            parsed.episode == null &&
            parsed.season == null
        ) {
            logD("Skip auto-match for short video (${request.durationSeconds}s): ${request.rawTitle}")
            return@withContext null
        }
        if (parsed.shouldSkip) {
            logD("Skip auto-match by title filter: ${request.rawTitle}")
            return@withContext null
        }

        val displayKeyword = VideoTitleParser.buildSearchKeywords(parsed).firstOrNull()
            ?: parsed.seriesTitle.ifBlank { parsed.rawTitle }
        onSearchStarted?.invoke(primarySource, displayKeyword)

        var fallbackPartial: DanmakuAutoMatchResult.PartialSearch? = null

        // 2) 仅在第一优先源为非平台源时，懒计算前 16MB MD5 并尝试 /api/v2/match
        if (!DanmakuSource.isPlatformSource(primarySource)) {
            val localFile = request.localVideoPath?.let { File(it) }?.takeIf { it.isFile && it.canRead() }
            val fileHash = localFile?.let { computeFirst16MbMd5(it) } ?: ZERO_HASH
            val fileSize = localFile?.length() ?: 0L
            val matchMode = if (localFile != null && fileHash != ZERO_HASH) "hashAndFileName" else "fileNameOnly"
            val fileName = localFile?.name ?: request.rawTitle.ifBlank { parsed.rawTitle }

            val apiHit = tryMatchByApiForSource(
                source = primarySource,
                request = request,
                parsed = parsed,
                fileName = fileName,
                fileHash = fileHash,
                fileSize = fileSize,
                matchMode = matchMode,
            )
            if (apiHit != null) {
                if (onValidateNetworkCandidate == null || onValidateNetworkCandidate(apiHit)) {
                    return@withContext apiHit
                }
                if (apiHit.searchResults.isNotEmpty()) {
                    fallbackPartial = DanmakuAutoMatchResult.PartialSearch(
                        source = primarySource,
                        searchKeyword = apiHit.searchKeyword,
                        searchResults = apiHit.searchResults,
                    )
                }
            }
        }

        // 3) 同一源内降级走 L3 关键词搜索（不切换到下一个源）
        val searchOutcome = tryMatchBySearchForSource(
            source = primarySource,
            request = request,
            parsed = parsed,
            onValidateNetworkCandidate = onValidateNetworkCandidate,
        )
        searchOutcome ?: fallbackPartial
    }

    // ── L0: 本地同名弹幕 ──────────────────────────────────

    private fun findLocalSameNameDanmaku(request: AutoMatchRequest): File? {
        val baseNames = buildSet {
            request.localVideoPath?.let { path ->
                val f = File(path)
                if (f.nameWithoutExtension.isNotBlank()) add(f.nameWithoutExtension)
            }
            val cleanedRaw = request.rawTitle.trim()
            if (cleanedRaw.isNotBlank()) {
                add(cleanedRaw)
                val dot = cleanedRaw.lastIndexOf('.')
                if (dot > 0) add(cleanedRaw.substring(0, dot))
            }
        }
        if (baseNames.isEmpty()) return null

        val candidateDirs = buildList {
            request.localVideoPath?.let { path ->
                File(path).parentFile?.takeIf { it.isDirectory }?.let { add(it) }
            }
            request.localDanmakuDir?.takeIf { it.isNotBlank() }?.let { dirPath ->
                File(dirPath).takeIf { it.isDirectory }?.let { add(it) }
            }
        }.distinctBy { it.absolutePath }

        for (dir in candidateDirs) {
            for (base in baseNames) {
                for (ext in localDanmakuExtensions) {
                    val candidate = File(dir, "$base.$ext")
                    if (candidate.isFile && candidate.canRead() && candidate.length() > 0L) {
                        return candidate
                    }
                }
            }
        }
        return null
    }

    // ── L2: 单源 /api/v2/match ────────────────────────────

    private suspend fun tryMatchByApiForSource(
        source: DanmakuSource,
        request: AutoMatchRequest,
        parsed: ParsedVideoTitle,
        fileName: String,
        fileHash: String,
        fileSize: Long,
        matchMode: String,
    ): DanmakuAutoMatchResult.Network? {
        val response = try {
            withTimeoutOrNull(MATCH_API_TIMEOUT_MS) {
                danmakuRepository.matchVideo(
                    source = source,
                    fileName = fileName,
                    fileHash = fileHash,
                    fileSize = fileSize,
                    videoDurationSeconds = request.durationSeconds,
                    matchMode = matchMode,
                )
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logW("L2 match failed for source=${source.id}", e)
            null
        } ?: return null

        if (response.matches.isEmpty()) return null

        // 仅当本地 Hash 唯一精确命中时直接信任；fileNameOnly 或多候选一律走标题/季数二次打分校验，防自建源误匹配
        val trustDirect = response.isMatched &&
            matchMode == "hashAndFileName" &&
            response.matches.size == 1

        val chosen = if (trustDirect) {
            response.matches.first()
        } else {
            response.matches
                .map { candidate ->
                    val anime = AnimeMatch(animeId = candidate.animeId, title = candidate.animeTitle, type = candidate.type)
                    candidate to VideoTitleParser.scoreAnimeMatch(parsed, anime)
                }
                .maxByOrNull { it.second }
                ?.takeIf { it.second >= MIN_MATCH_CANDIDATE_SCORE }
                ?.first
        } ?: return null

        val anime = AnimeMatch(
            animeId = chosen.animeId,
            title = chosen.animeTitle,
            type = chosen.type,
        )
        val episode = EpisodeInfo(
            episodeId = chosen.episodeId,
            animeId = chosen.animeId,
            title = chosen.episodeTitle.ifBlank { chosen.animeTitle },
            episodeNumber = parsed.episode ?: 0,
        )

        val episodes = withTimeoutOrNull(3_000L) {
            if (chosen.animeId > 0) danmakuRepository.getEpisodes(source, anime) else emptyList()
        }.orEmpty().ifEmpty { listOf(episode) }

        val resolvedEpisode = episodes.firstOrNull { it.episodeId == episode.episodeId } ?: episode
        val distinctCandidates = response.matches
            .distinctBy { it.animeId }
            .map { AnimeMatch(animeId = it.animeId, title = it.animeTitle, type = it.type) }

        logD("L2 hit /api/v2/match: source=${source.id} anime=${anime.title} ep=${resolvedEpisode.title}")
        return DanmakuAutoMatchResult.Network(
            source = source,
            anime = anime,
            episode = resolvedEpisode,
            episodes = episodes,
            searchKeyword = parsed.seriesTitle.ifBlank { anime.title },
            searchResults = distinctCandidates,
            matchStage = "L2_API_MATCH",
        )
    }

    // ── L3: 单源文件名解析 + 搜索打分兜底 ─────────────────

    private suspend fun tryMatchBySearchForSource(
        source: DanmakuSource,
        request: AutoMatchRequest,
        parsed: ParsedVideoTitle,
        onValidateNetworkCandidate: (suspend (DanmakuAutoMatchResult.Network) -> Boolean)?,
    ): DanmakuAutoMatchResult? {
        val keywords = VideoTitleParser.buildSearchKeywords(parsed)
        if (keywords.isEmpty()) return null

        var bestPartial: DanmakuAutoMatchResult.PartialSearch? = null

        return try {
            withTimeoutOrNull(PER_SOURCE_TIMEOUT_MS) {
                for (searchKeyword in keywords) {
                    val animes = danmakuRepository.searchAnime(source, searchKeyword)
                    if (animes.isEmpty()) continue

                    if (bestPartial == null) {
                        bestPartial = DanmakuAutoMatchResult.PartialSearch(
                            source = source,
                            searchKeyword = searchKeyword,
                            searchResults = animes,
                        )
                    }

                    val ranked = animes
                        .map { it to VideoTitleParser.scoreAnimeMatch(parsed, it) }
                        .filter { it.second >= MIN_SEARCH_ANIME_SCORE }
                        .sortedByDescending { it.second }

                    if (ranked.isEmpty()) {
                        val top = animes.maxByOrNull { VideoTitleParser.scoreAnimeMatch(parsed, it) }
                        logD("L3 low confidence on source=${source.id} kw='$searchKeyword': best='${top?.title}'")
                        continue
                    }

                    // 依次尝试达标的 Top 3 候选，避免第 1 候选缺失目标集数时直接放弃
                    for ((anime, score) in ranked.take(3)) {
                        val episodes = danmakuRepository.getEpisodes(source, anime)
                        val matchedEp = VideoTitleParser.findBestEpisode(parsed, episodes, request.durationSeconds)
                            ?: continue

                        val candidate = DanmakuAutoMatchResult.Network(
                            source = source,
                            anime = anime,
                            episode = matchedEp,
                            episodes = episodes,
                            searchKeyword = searchKeyword,
                            searchResults = animes,
                            matchStage = "L3_KEYWORD_SEARCH",
                        )
                        if (onValidateNetworkCandidate == null || onValidateNetworkCandidate(candidate)) {
                            logD(
                                "L3 hit search: source=${source.id} keyword='$searchKeyword' anime='${anime.title}' (score=$score) ep='${matchedEp.title}'",
                            )
                            return@withTimeoutOrNull candidate
                        }
                    }
                }
                bestPartial
            } ?: bestPartial
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            logW("L3 search failed for source=${source.id}", e)
            bestPartial
        }
    }

    // ── 工具方法 ──────────────────────────────────────────

    internal fun buildOrderedEnabledSources(
        sources: List<DanmakuSource>,
        preferredSourceId: String?,
    ): List<DanmakuSource> {
        val enabled = DanmakuSource.filterValid(sources).filter { it.enabled }
        if (preferredSourceId.isNullOrBlank()) return enabled
        val preferred = enabled.firstOrNull { it.id == preferredSourceId } ?: return enabled
        return listOf(preferred) + enabled.filterNot { it.id == preferredSourceId }
    }

    private fun computeFirst16MbMd5(file: File): String? {
        return try {
            val digest = MessageDigest.getInstance("MD5")
            val buffer = ByteArray(64 * 1024)
            var remaining = HASH_CHUNK_BYTES.toLong()
            file.inputStream().use { input ->
                while (remaining > 0L) {
                    val toRead = minOf(buffer.size.toLong(), remaining).toInt()
                    val read = input.read(buffer, 0, toRead)
                    if (read <= 0) break
                    digest.update(buffer, 0, read)
                    remaining -= read
                }
            }
            digest.digest().joinToString("") { "%02x".format(it) }
        } catch (e: Exception) {
            logW("Failed to compute MD5 for ${file.name}", e)
            null
        }
    }
}
