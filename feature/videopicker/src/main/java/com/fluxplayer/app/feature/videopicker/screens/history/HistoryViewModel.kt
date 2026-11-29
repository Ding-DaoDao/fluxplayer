package com.fluxplayer.app.feature.videopicker.screens.history

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fluxplayer.app.core.data.repository.AudiobookProgressRepository
import com.fluxplayer.app.core.data.repository.PlaybackHistoryRepository
import com.fluxplayer.app.core.model.PlaybackHistory
import com.fluxplayer.app.feature.videopicker.CloudDirectoryCache
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class HistoryUiState(
    val historyList: List<PlaybackHistory> = emptyList(),
    val isLoading: Boolean = true,
)

@HiltViewModel
class HistoryViewModel @Inject constructor(
    private val playbackHistoryRepository: PlaybackHistoryRepository,
    private val audiobookProgressRepository: AudiobookProgressRepository,
    @ApplicationContext private val context: Context,
) : ViewModel() {

    private val _uiState = MutableStateFlow(HistoryUiState())
    val uiState: StateFlow<HistoryUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            playbackHistoryRepository.getHistoryFlow().collect { historyList ->
                val latestPerDir = latestHistoryPerDirectory(historyList)
                _uiState.value = HistoryUiState(
                    historyList = latestPerDir,
                    isLoading = false,
                )
            }
        }
    }

    fun deleteItem(uriString: String) {
        viewModelScope.launch {
            playbackHistoryRepository.deleteItem(uriString)
        }
    }

    fun deleteItems(uriStrings: Collection<String>) {
        if (uriStrings.isEmpty()) return
        val targets = uriStrings.toList()
        viewModelScope.launch {
            targets.forEach { uri ->
                playbackHistoryRepository.deleteItem(uri)
            }
        }
    }

    fun clearAll() {
        viewModelScope.launch {
            playbackHistoryRepository.clearAll()
            audiobookProgressRepository.clear()
            // 清除云盘目录缓存
            CloudDirectoryCache.clearAll(context)
        }
    }
}
