package com.fluxplayer.app.core.data.cache

import androidx.room.withTransaction
import com.fluxplayer.app.core.data.extractor.ThumbnailExtractor
import com.fluxplayer.app.core.database.MediaDatabase
import com.fluxplayer.app.core.media.sync.MediaInfoSynchronizer
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.withContext

/** 仅清理应用生成的截图及图像缓存，书库中的原始封面和媒体文件不参与删除。 */
@Singleton
class ThumbnailCacheManager @Inject constructor(
    private val extractor: ThumbnailExtractor,
    private val synchronizer: MediaInfoSynchronizer,
    private val database: MediaDatabase,
    private val access: ThumbnailCacheAccess,
) {
    suspend fun clear() = withContext(Dispatchers.IO + NonCancellable) {
        access.clear {
            database.withTransaction {
                database.playbackHistoryDao().clearGeneratedThumbnailPaths(extractor.directoryPrefix)
                database.mediumDao().clearGeneratedThumbnailPaths(extractor.directoryPrefix)
            }
            extractor.clearAll()
            synchronizer.clearThumbnailsCache()
        }
    }
}
