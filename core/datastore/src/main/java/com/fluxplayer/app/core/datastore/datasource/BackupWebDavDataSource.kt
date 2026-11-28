package com.fluxplayer.app.core.datastore.datasource

import androidx.datastore.core.DataStore
import com.fluxplayer.app.core.common.Logger
import com.fluxplayer.app.core.model.BackupWebDavConfig
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

class BackupWebDavDataSource @Inject constructor(
    private val backupWebDavDataStore: DataStore<BackupWebDavConfig>,
) {

    companion object {
        private const val TAG = "BackupWebDavDataSource"
    }

    val config: Flow<BackupWebDavConfig> = backupWebDavDataStore.data

    /** 备份恢复必须向调用方报告写入失败，避免显示虚假的成功结果。 */
    suspend fun updateOrThrow(transform: suspend (BackupWebDavConfig) -> BackupWebDavConfig) {
        backupWebDavDataStore.updateData(transform)
    }

    suspend fun update(
        transform: suspend (BackupWebDavConfig) -> BackupWebDavConfig,
    ) {
        try {
            backupWebDavDataStore.updateData(transform)
        } catch (ioException: IOException) {
            Logger.logError(TAG, "Failed to update backup WebDAV config: $ioException")
        }
    }
}
