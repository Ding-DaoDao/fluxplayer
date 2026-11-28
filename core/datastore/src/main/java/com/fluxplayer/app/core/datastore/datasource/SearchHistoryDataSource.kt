package com.fluxplayer.app.core.datastore.datasource

import androidx.datastore.core.DataStore
import com.fluxplayer.app.core.common.Logger
import com.fluxplayer.app.core.model.SearchHistory
import java.io.IOException
import javax.inject.Inject
import kotlinx.coroutines.flow.Flow

class SearchHistoryDataSource @Inject constructor(
    private val searchHistoryDataStore: DataStore<SearchHistory>,
) {

    companion object {
        private const val TAG = "SearchHistoryDataSource"
    }

    val searchHistory: Flow<SearchHistory> = searchHistoryDataStore.data

    suspend fun update(
        transform: suspend (SearchHistory) -> SearchHistory,
    ) {
        try {
            searchHistoryDataStore.updateData(transform)
        } catch (ioException: IOException) {
            Logger.logError(TAG, "Failed to update search history: $ioException")
        }
    }

    /** 备份恢复必须向调用方报告写入失败，避免显示虚假的成功结果。 */
    suspend fun updateOrThrow(transform: suspend (SearchHistory) -> SearchHistory) {
        searchHistoryDataStore.updateData(transform)
    }
}
