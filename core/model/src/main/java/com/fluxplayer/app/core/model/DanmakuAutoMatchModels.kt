package com.fluxplayer.app.core.model

/**
 * 从视频文件名及父目录名解析出的影视信息。
 */
data class ParsedVideoTitle(
    /** 清洗后的剧名/番名/片名 */
    val seriesTitle: String,
    /** 原始文件名（不含扩展名） */
    val rawTitle: String,
    /** 季数（如 S02 -> 2），未知为 null */
    val season: Int? = null,
    /** 集数（如 E05 / 第5集 -> 5），电影或未知为 null */
    val episode: Int? = null,
    /** 发行年份（如 2024），未知为 null */
    val year: Int? = null,
    /** 是否为 SP / OVA / 特别篇 */
    val isSpecial: Boolean = false,
    /** 是否应跳过自动弹幕匹配（如手机录像、录屏、无意义数字串） */
    val shouldSkip: Boolean = false,
)

/**
 * 弹弹 play `/api/v2/match` 接口返回的单条匹配结果。
 */
data class DanmakuMatchCandidate(
    val episodeId: Int,
    val animeId: Int,
    val animeTitle: String,
    val episodeTitle: String,
    val type: String = "",
    val shift: Double = 0.0,
)

/**
 * 弹弹 play `/api/v2/match` 接口的完整响应。
 */
data class DanmakuMatchResponse(
    val isMatched: Boolean,
    val matches: List<DanmakuMatchCandidate> = emptyList(),
)

/**
 * 自动匹配弹幕的最终结果。
 */
sealed interface DanmakuAutoMatchResult {
    /** L0：命中本地同名弹幕文件 */
    data class LocalFile(
        val filePath: String,
    ) : DanmakuAutoMatchResult

    /** L1 / L2 / L3：命中网络弹幕源 */
    data class Network(
        val source: DanmakuSource,
        val anime: AnimeMatch,
        val episode: EpisodeInfo,
        val episodes: List<EpisodeInfo>,
        val searchKeyword: String,
        val searchResults: List<AnimeMatch> = emptyList(),
        val matchStage: String,
    ) : DanmakuAutoMatchResult

    /** 仅搜到候选动漫列表但未能自动定集/下载失败（保留结果到搜索面板供手动点选） */
    data class PartialSearch(
        val source: DanmakuSource,
        val searchKeyword: String,
        val searchResults: List<AnimeMatch>,
    ) : DanmakuAutoMatchResult
}
