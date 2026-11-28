package com.fluxplayer.app.core.model

import java.io.Serializable

data class Folder(
    val name: String,
    val path: String,
    val dateModified: Long,
    val parentPath: String? = null,
    val formattedMediaSize: String = "",
    val mediaList: List<Video> = emptyList(),
    val folderList: List<Folder> = emptyList(),
) : Serializable {

    val mediaSize: Long = mediaList.sumOf { it.size } + folderList.sumOf { it.mediaSize }
    val mediaDuration: Long = mediaList.sumOf { it.duration } + folderList.sumOf { it.mediaDuration }
    val allMediaList: List<Video> by lazy(LazyThreadSafetyMode.PUBLICATION) {
        mediaList + folderList.flatMap { it.allMediaList }
    }
    val recentlyPlayedVideo: Video? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        var latest = mediaList.recentPlayed()
        var latestTime = latest?.lastPlayedAt?.time ?: Long.MIN_VALUE
        for (child in folderList) {
            val candidate = child.recentlyPlayedVideo ?: continue
            val time = candidate.lastPlayedAt?.time ?: continue
            if (latest == null || time > latestTime) {
                latest = candidate
                latestTime = time
            }
        }
        latest
    }
    val firstVideo: Video? by lazy(LazyThreadSafetyMode.PUBLICATION) {
        mediaList.firstOrNull() ?: folderList.firstNotNullOfOrNull { it.firstVideo }
    }

    fun isRecentlyPlayedVideo(video: Video?): Boolean {
        val recent = recentlyPlayedVideo ?: return false
        if (video == null) return false
        return video.path == recent.path
    }

    companion object {
        val rootFolder = Folder(
            name = "Root",
            path = "/",
            dateModified = System.currentTimeMillis(),
        )

        val sample = Folder(
            name = "Folder 1",
            path = "/storage/emulated/0/DCIM/Camera/Live Photos",
            dateModified = 2000,
            formattedMediaSize = "1KB",
        )
    }
}
