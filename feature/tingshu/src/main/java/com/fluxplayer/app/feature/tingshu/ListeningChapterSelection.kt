package com.fluxplayer.app.feature.tingshu

/** 目录位置会变化，已有章节身份时必须在最新目录中重新定位。 */
internal fun listeningChapterIndex(episodeUrls: List<String>, requestedIndex: Int, episodeUrl: String?): Int {
    val index = if (episodeUrl.isNullOrBlank()) requestedIndex else episodeUrls.indexOf(episodeUrl)
    require(index in episodeUrls.indices) { "该章节已从目录中移除，请刷新目录后重新选择章节" }
    return index
}
