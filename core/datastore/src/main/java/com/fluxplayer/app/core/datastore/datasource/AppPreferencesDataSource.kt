package com.fluxplayer.app.core.datastore.datasource

import androidx.datastore.core.DataStore
import com.fluxplayer.app.core.common.Logger
import com.fluxplayer.app.core.model.ApplicationPreferences
import java.io.IOException
import javax.inject.Inject

class AppPreferencesDataSource @Inject constructor(
    private val appPreferences: DataStore<ApplicationPreferences>,
) : PreferencesDataSource<ApplicationPreferences> {

    companion object {
        private const val TAG = "AppPreferencesDataSource"
    }

    override val preferences = appPreferences.data

    /** 备份恢复必须向调用方报告写入失败，避免显示虚假的成功结果。 */
    suspend fun updateOrThrow(transform: suspend (ApplicationPreferences) -> ApplicationPreferences) {
        appPreferences.updateData(transform)
    }

    override suspend fun update(
        transform: suspend (ApplicationPreferences) -> ApplicationPreferences,
    ) {
        try {
            appPreferences.updateData(transform)
        } catch (ioException: IOException) {
            Logger.logError(TAG, "Failed to update app preferences: $ioException")
        }
    }
}
