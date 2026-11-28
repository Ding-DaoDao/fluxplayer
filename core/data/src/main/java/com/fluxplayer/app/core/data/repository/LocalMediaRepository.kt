package com.fluxplayer.app.core.data.repository

import android.net.Uri
import androidx.datastore.core.DataStore
import com.fluxplayer.app.core.data.mappers.toFolder
import com.fluxplayer.app.core.data.mappers.toVideo
import com.fluxplayer.app.core.data.mappers.toVideoState
import com.fluxplayer.app.core.data.models.VideoState
import com.fluxplayer.app.core.database.converter.UriListConverter
import com.fluxplayer.app.core.database.dao.DirectoryDao
import com.fluxplayer.app.core.database.dao.MediumDao
import com.fluxplayer.app.core.database.dao.MediumStateDao
import com.fluxplayer.app.core.database.relations.DirectoryWithMedia
import com.fluxplayer.app.core.database.relations.MediumWithInfo
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.model.Folder
import com.fluxplayer.app.core.model.Video
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

class LocalMediaRepository @Inject constructor(
    private val mediumDao: MediumDao,
    private val mediumStateDao: MediumStateDao,
    private val directoryDao: DirectoryDao,
    private val preferences: DataStore<ApplicationPreferences>,
) : MediaRepository {

    companion object {
        private val AUDIO_EXTENSIONS = setOf("mp3", "m4a", "aac", "flac", "wav", "ogg", "opus", "wma")
    }

    private suspend fun skipVideoState(uri: String): Boolean {
        if (!preferences.data.first().videoIncognito) return false
        val extension = Uri.parse(uri).lastPathSegment?.substringAfterLast('.', "")?.lowercase(java.util.Locale.ROOT)
        if (extension in AUDIO_EXTENSIONS) return false
        val medium = mediumDao.getWithInfo(uri)
        if (medium != null && medium.mediumEntity.width == 0 && medium.mediumEntity.height == 0 && medium.videoStreamInfo == null && medium.audioStreamsInfo.isNotEmpty()) return false
        return true
    }

    override fun getVideosFlow(): Flow<List<Video>> {
        return mediumDao.getAllWithInfo().map { it.map(MediumWithInfo::toVideo) }
    }

    override fun getVideosFlowFromFolderPath(folderPath: String): Flow<List<Video>> {
        return mediumDao.getAllWithInfoFromDirectory(folderPath).map { it.map(MediumWithInfo::toVideo) }
    }

    override fun getFoldersFlow(): Flow<List<Folder>> {
        return directoryDao.getAllWithMedia().map { it.map(DirectoryWithMedia::toFolder) }
    }

    override suspend fun getVideoByUri(uri: String): Video? {
        return mediumDao.getWithInfo(uri)?.toVideo()
    }

    override suspend fun getVideoState(uri: String): VideoState? {
        return mediumStateDao.get(uri)?.toVideoState()
    }

    override suspend fun updateMediumLastPlayedTime(uri: String, lastPlayedTime: Long) {
        if (skipVideoState(uri)) return
        mediumStateDao.upsertLastPlayedTime(uri, lastPlayedTime)
    }

    override suspend fun updateMediumPosition(uri: String, position: Long) {
        if (skipVideoState(uri)) return
        // 原子 upsert：避免读-改-写两次 DB 往返与并发丢更新（播放进度高频调用）
        mediumStateDao.upsertPosition(
            uri = uri,
            position = position,
            lastPlayedTime = System.currentTimeMillis(),
        )
    }

    override suspend fun updateMediumPlaybackSpeed(uri: String, playbackSpeed: Float) {
        if (skipVideoState(uri)) return
        mediumStateDao.upsertPlaybackSpeed(uri, playbackSpeed, System.currentTimeMillis())
    }

    override suspend fun updateMediumAudioTrack(uri: String, audioTrackIndex: Int) {
        if (skipVideoState(uri)) return
        mediumStateDao.upsertAudioTrack(uri, audioTrackIndex, System.currentTimeMillis())
    }

    override suspend fun updateMediumSubtitleTrack(uri: String, subtitleTrackIndex: Int) {
        if (skipVideoState(uri)) return
        mediumStateDao.upsertSubtitleTrack(uri, subtitleTrackIndex, System.currentTimeMillis())
    }

    override suspend fun updateMediumZoom(uri: String, zoom: Float) {
        if (skipVideoState(uri)) return
        mediumStateDao.upsertZoom(uri, zoom, System.currentTimeMillis())
    }

    override suspend fun addExternalSubtitleToMedium(uri: String, subtitleUri: Uri) {
        if (skipVideoState(uri)) return
        mediumStateDao.appendExternalSubtitle(
            uri = uri,
            encodedSubtitle = UriListConverter.fromListToString(listOf(subtitleUri)),
            lastPlayedTime = System.currentTimeMillis(),
        )
    }

    override suspend fun updateSubtitleDelay(uri: String, delay: Long) {
        if (skipVideoState(uri)) return
        mediumStateDao.upsertSubtitleDelay(uri, delay, System.currentTimeMillis())
    }

    override suspend fun updateSubtitleSpeed(uri: String, speed: Float) {
        if (skipVideoState(uri)) return
        mediumStateDao.upsertSubtitleSpeed(uri, speed, System.currentTimeMillis())
    }

    override suspend fun updateMediumIntroOutro(uri: String, introMs: Long, outroMs: Long) {
        if (skipVideoState(uri)) return
        mediumStateDao.upsertIntroOutro(
            uri = uri,
            introMs = introMs,
            outroMs = outroMs,
            lastPlayedTime = System.currentTimeMillis(),
        )
    }

    override suspend fun deleteStaleState(staleBefore: Long) {
        mediumStateDao.deleteStale(cutoff = staleBefore)
    }
}
