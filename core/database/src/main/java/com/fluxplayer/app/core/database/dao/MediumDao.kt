package com.fluxplayer.app.core.database.dao

import androidx.room.Dao
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Upsert
import com.fluxplayer.app.core.database.entities.AudioStreamInfoEntity
import com.fluxplayer.app.core.database.entities.MediumEntity
import com.fluxplayer.app.core.database.entities.SubtitleStreamInfoEntity
import com.fluxplayer.app.core.database.entities.VideoStreamInfoEntity
import com.fluxplayer.app.core.database.relations.MediumWithInfo
import kotlinx.coroutines.flow.Flow

@Dao
interface MediumDao {

    /** 只清除应用截图目录的引用，保留媒体目录里的原始封面。 */
    @Query("UPDATE media SET thumbnail_path = NULL WHERE substr(thumbnail_path, 1, length(:directoryPrefix)) = :directoryPrefix")
    suspend fun clearGeneratedThumbnailPaths(directoryPrefix: String)

    @Upsert
    suspend fun upsert(medium: MediumEntity)

    @Upsert
    suspend fun upsertAll(media: List<MediumEntity>)

    @Query("SELECT * FROM media WHERE uri = :uri")
    suspend fun get(uri: String): MediumEntity?

    /** 批量查询，避免同步时逐条 SELECT 的 N+1 问题 */
    @Query("SELECT * FROM media WHERE uri IN (:uris)")
    suspend fun getByUris(uris: List<String>): List<MediumEntity>

    @Query("SELECT * FROM media WHERE uri = :uri")
    fun getAsFlow(uri: String): Flow<MediumEntity?>

    @Query("SELECT * FROM media")
    fun getAll(): Flow<List<MediumEntity>>

    @Query("SELECT * FROM media WHERE parent_path = :directoryPath")
    fun getAllFromDirectory(directoryPath: String): Flow<List<MediumEntity>>

    @Transaction
    @Query("SELECT * FROM media WHERE uri = :uri")
    suspend fun getWithInfo(uri: String): MediumWithInfo?

    @Transaction
    @Query("SELECT * FROM media")
    fun getAllWithInfo(): Flow<List<MediumWithInfo>>

    @Transaction
    @Query("SELECT * FROM media WHERE parent_path = :directoryPath")
    fun getAllWithInfoFromDirectory(directoryPath: String): Flow<List<MediumWithInfo>>

    @Query("DELETE FROM media WHERE uri in (:uris)")
    suspend fun delete(uris: List<String>)

    @Query("UPDATE media SET format = :format WHERE uri = :uri")
    suspend fun updateFormatIfPresent(uri: String, format: String?): Int

    /** 仅为仍存在的媒体原子提交解析结果，避免解析期间删除的媒体重新出现。 */
    @Transaction
    suspend fun saveParsedInfo(
        uri: String,
        format: String?,
        video: VideoStreamInfoEntity?,
        audio: List<AudioStreamInfoEntity>,
        subtitles: List<SubtitleStreamInfoEntity>,
    ): Boolean {
        if (updateFormatIfPresent(uri, format) == 0) return false
        video?.let { upsertVideoStreamInfo(it) }
        audio.forEach { upsertAudioStreamInfo(it) }
        subtitles.forEach { upsertSubtitleStreamInfo(it) }
        return true
    }

    @Upsert
    suspend fun upsertVideoStreamInfo(videoStreamInfoEntity: VideoStreamInfoEntity)

    @Upsert
    suspend fun upsertAudioStreamInfo(audioStreamInfoEntity: AudioStreamInfoEntity)

    @Upsert
    suspend fun upsertSubtitleStreamInfo(subtitleStreamInfoEntity: SubtitleStreamInfoEntity)
}
