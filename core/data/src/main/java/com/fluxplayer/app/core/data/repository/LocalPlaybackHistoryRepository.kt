package com.fluxplayer.app.core.data.repository

import androidx.core.net.toUri
import androidx.datastore.core.DataStore
import com.fluxplayer.app.core.common.extensions.fromUri
import com.fluxplayer.app.core.data.cache.ThumbnailCacheAccess
import com.fluxplayer.app.core.data.extractor.ThumbnailExtractor
import com.fluxplayer.app.core.database.dao.MediumStateDao
import com.fluxplayer.app.core.database.dao.PlaybackHistoryDao
import com.fluxplayer.app.core.database.entities.PlaybackHistoryEntity
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.model.PlaybackHistory
import com.fluxplayer.app.core.model.VideoSource
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@Singleton
class LocalPlaybackHistoryRepository @Inject constructor(
    private val playbackHistoryDao: PlaybackHistoryDao,
    private val mediumStateDao: MediumStateDao,
    private val thumbnailExtractor: ThumbnailExtractor,
    private val preferences: DataStore<ApplicationPreferences>,
    private val thumbnailCacheAccess: ThumbnailCacheAccess,
) : PlaybackHistoryRepository {

    private val migrationScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var migrationAttempted = false

    private val thumbnailScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    init {
        migrationScope.launch {
            migrateFromMediaState()
        }
    }

    private suspend fun migrateFromMediaState() {
        if (migrationAttempted) return
        migrationAttempted = true

        // Only migrate if history table is empty
        if (playbackHistoryDao.hasAny()) return

        val mediaStates = mediumStateDao.getAll().first()
            .filter { it.lastPlayedTime != null }

        if (mediaStates.isEmpty()) return

        val entities = mediaStates.map { state ->
            val uriString = state.uriString
            val title = uriString.toUri().lastPathSegment ?: uriString
            val source = VideoSource.fromUri(uriString)

            PlaybackHistoryEntity(
                uriString = uriString,
                title = title,
                source = source.name,
                lastPlayedTime = state.lastPlayedTime ?: System.currentTimeMillis(),
                playbackPosition = state.playbackPosition,
                duration = 0L,
                originalUriString = if (source == VideoSource.WEBDAV) uriString else null,
            )
        }
        playbackHistoryDao.upsertAll(entities)
    }

    override suspend fun isPlayed(uriString: String): Boolean {
        return playbackHistoryDao.countByUri(uriString) > 0
    }

    override suspend fun getPlaybackPosition(uriString: String): Long? {
        val history = playbackHistoryDao.getByUri(uriString) ?: return null
        val position = history.playbackPosition
        if (position <= 0L) return null
        // 接近片尾的记录按未看完处理，避免恢复备份后点开直接跳到结尾
        if (history.duration > 0L && position >= history.duration - 5_000L) return null
        return position
    }

    override fun getAllHistoryFlow(): Flow<List<PlaybackHistory>> {
        return playbackHistoryDao.getAllAsFlow().map { entities -> entities.map { it.toPlaybackHistory() } }
    }

    override fun getHistoryFlow(): Flow<List<PlaybackHistory>> {
        val historyPrefs = preferences.data
            .map { it.historyMergeEnabled to it.historyLimit }
            .distinctUntilChanged()
        return combine(playbackHistoryDao.getAllAsFlow(), historyPrefs) { entities, (mergeEnabled, limit) ->
            val history = entities.map { it.toPlaybackHistory() }
            val visible = if (mergeEnabled) history.distinctBy { it.title.trim().lowercase(java.util.Locale.ROOT).ifBlank { it.uriString } } else history
            visible.take(limit.coerceIn(50, 1000))
        }
    }

    override suspend fun recordPlayback(
        uriString: String,
        title: String,
        source: VideoSource,
        position: Long,
        duration: Long,
        originalUriString: String?,
        thumbnailPath: String?,
        parentPath: String?,
    ) {
        if (preferences.data.first().videoIncognito) return
        // 原子写入：thumbnailPath 为 null 时由 SQL 层保留现有值，
        // 避免退出时多次 recordHistory 并发读-改-写把缩略图覆盖成 null
        val validThumbnail = thumbnailCacheAccess.locked {
            val validThumbnail = thumbnailExtractor.existingPath(thumbnailPath)
            playbackHistoryDao.upsertPreservingThumbnail(
                uriString = uriString,
                title = title,
                source = source.name,
                lastPlayedTime = System.currentTimeMillis(),
                playbackPosition = position,
                duration = duration,
                originalUriString = originalUriString,
                thumbnailPath = validThumbnail,
                parentPath = parentPath,
            )
            validThumbnail
        }
        // 只有完全没有缩略图时才异步提取
        if (validThumbnail == null &&
            playbackHistoryDao.getByUri(uriString)?.thumbnailPath == null
        ) {
            val generation = thumbnailCacheAccess.generation
            thumbnailScope.launch {
                if (generation != thumbnailCacheAccess.generation) return@launch
                val path = thumbnailExtractor.extract(
                    uriString = uriString,
                    source = source,
                    positionMs = position.coerceAtLeast(0),
                )
                thumbnailCacheAccess.ifCurrent(generation) {
                    thumbnailExtractor.existingPath(path)?.let { existing ->
                        playbackHistoryDao.updateThumbnailPath(uriString, existing)
                    }
                }
            }
        }
    }

    override suspend fun deleteItem(uriString: String) {
        thumbnailCacheAccess.locked {
            playbackHistoryDao.delete(uriString)
            thumbnailExtractor.deleteThumbnail(uriString)
        }
    }

    override suspend fun clearAll() {
        thumbnailCacheAccess.clear {
            playbackHistoryDao.clearAll()
            mediumStateDao.clearPlayedTimestamps()
            thumbnailExtractor.clearAll()
        }
    }

    private fun PlaybackHistoryEntity.toPlaybackHistory(): PlaybackHistory {
        return PlaybackHistory(
            uriString = uriString,
            title = title,
            source = try {
                VideoSource.valueOf(source)
            } catch (_: IllegalArgumentException) {
                VideoSource.OTHER
            },
            lastPlayedTime = lastPlayedTime,
            playbackPosition = playbackPosition,
            duration = duration,
            originalUriString = originalUriString,
            thumbnailPath = thumbnailPath,
            parentPath = parentPath,
        )
    }
}
