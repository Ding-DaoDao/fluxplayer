package com.fluxplayer.app.settings.screens.storage

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fluxplayer.app.core.data.cache.PlaybackCacheManager
import com.fluxplayer.app.core.data.cache.ThumbnailCacheManager
import com.fluxplayer.app.core.data.danmaku.DanmakuDownloadManager
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import com.fluxplayer.app.core.tingshu.ListeningCoverStore
import com.fluxplayer.app.core.tingshu.ListeningDownloads
import com.fluxplayer.app.core.ui.cache.BookCoverCache
import com.fluxplayer.app.feature.tingshu.ListeningStreamCache
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

private const val MIN_STORAGE_REFRESH_VISIBILITY_MS = 320L

data class StorageManagementUiState(
    val isCalculating: Boolean = true,
    val isCleaning: Boolean = false,
    val appSizeBytes: Long = 0L,
    val playbackCacheBytes: Long = 0L,
    val playbackCacheLimitBytes: Long = 2L * 1024 * 1024 * 1024,
    val listeningCacheBytes: Long = 0L,
    val listeningCacheLimitBytes: Long = Long.MAX_VALUE,
    val offlineAudioBytes: Long = 0L,
    val coversThumbnailsBytes: Long = 0L,
    val danmakuCacheBytes: Long = 0L,
    val tempCacheBytes: Long = 0L,
    val otherDataBytes: Long = 0L,
    val lastCleanedBytes: Long? = null,
) {
    val danmakuAndTempCacheBytes: Long
        get() = danmakuCacheBytes + tempCacheBytes

    val cleanableAllCachesBytes: Long
        get() = playbackCacheBytes + listeningCacheBytes + coversThumbnailsBytes + danmakuAndTempCacheBytes
}

@HiltViewModel
class StorageManagementViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val playbackCacheManager: PlaybackCacheManager,
    private val thumbnailCacheManager: ThumbnailCacheManager,
    private val preferencesRepository: PreferencesRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(StorageManagementUiState())
    val uiState: StateFlow<StorageManagementUiState> = _uiState.asStateFlow()

    private val refreshMutex = Mutex()
    private val danmakuDownloadManager by lazy { DanmakuDownloadManager(context) }
    private val listeningDownloads by lazy { ListeningDownloads(context) }

    init {
        refresh()
    }

    fun refresh() {
        viewModelScope.launch(Dispatchers.IO) {
            refreshInternal()
        }
    }

    fun consumeLastCleanedMessage() {
        _uiState.update { it.copy(lastCleanedBytes = null) }
    }

    fun clearDanmakuAndTempCache() {
        runCleanup {
            val before = danmakuDownloadManager.getCacheSize() + tempCacheSize()
            danmakuDownloadManager.clearAll()
            clearSafeTempCache()
            before
        }
    }

    fun clearPlaybackCache() {
        runCleanup {
            val before = playbackCacheManager.getCacheSize()
            playbackCacheManager.clearCache()
            before
        }
    }

    fun clearCoversAndThumbnails() {
        runCleanup {
            val before = coversAndThumbnailsSize()
            thumbnailCacheManager.clear()
            BookCoverCache.clear(context)
            File(context.cacheDir, "image_cache").deleteRecursively()
            before
        }
    }

    fun clearListeningCache() {
        runCleanup {
            ListeningStreamCache.initialize(context)
            val before = ListeningStreamCache.size(context)
            ListeningStreamCache.clear(context)
            before
        }
    }

    fun clearOfflineAudio() {
        runCleanup {
            val before = listeningDownloads.reservedBytes()
            listeningDownloads.clear()
            before
        }
    }

    fun clearAllCaches() {
        runCleanup {
            ListeningStreamCache.initialize(context)
            val before = playbackCacheManager.getCacheSize() +
                ListeningStreamCache.size(context) +
                coversAndThumbnailsSize() +
                danmakuDownloadManager.getCacheSize() +
                tempCacheSize()
            playbackCacheManager.clearCache()
            ListeningStreamCache.clear(context)
            thumbnailCacheManager.clear()
            BookCoverCache.clear(context)
            File(context.cacheDir, "image_cache").deleteRecursively()
            danmakuDownloadManager.clearAll()
            clearSafeTempCache()
            before
        }
    }

    private fun runCleanup(block: suspend () -> Long) {
        viewModelScope.launch(Dispatchers.IO) {
            _uiState.update { it.copy(isCleaning = true) }
            val freed = runCatching { block() }.getOrDefault(0L)
            refreshInternal()
            _uiState.update { it.copy(isCleaning = false, lastCleanedBytes = freed) }
        }
    }

    private suspend fun refreshInternal() = refreshMutex.withLock {
        val startedAt = System.currentTimeMillis()
        _uiState.update { it.copy(isCalculating = true) }
        try {
            ListeningStreamCache.initialize(context)

            val appSize = try {
                val pkg = context.packageManager.getPackageInfo(context.packageName, 0)
                File(pkg.applicationInfo?.sourceDir.orEmpty()).length()
            } catch (_: Exception) {
                0L
            }

            val playbackCacheBytes = playbackCacheManager.getCacheSize()
            val playbackLimitBytes = runCatching {
                preferencesRepository.playerPreferences.first().playbackCacheMaxSize.bytes
            }.getOrDefault(5L * 1024 * 1024 * 1024)

            val listeningCacheBytes = ListeningStreamCache.size(context)
            val listeningLimitBytes = ListeningStreamCache.limit.value

            val offlineAudioBytes = listeningDownloads.reservedBytes()
            val coversThumbnailsBytes = coversAndThumbnailsSize()
            val danmakuCacheBytes = danmakuDownloadManager.getCacheSize()
            val tempCacheBytes = tempCacheSize()

            val totalInternalBytes = dirSize(context.cacheDir) + dirSize(context.filesDir)
            val accountedInternalBytes = playbackCacheBytes +
                listeningCacheBytes +
                coversThumbnailsBytes +
                danmakuCacheBytes
            val otherDataBytes = (totalInternalBytes - accountedInternalBytes).coerceAtLeast(0L)

            val remaining = MIN_STORAGE_REFRESH_VISIBILITY_MS - (System.currentTimeMillis() - startedAt)
            if (remaining > 0L) delay(remaining)

            _uiState.update { state ->
                state.copy(
                    isCalculating = false,
                    appSizeBytes = appSize,
                    playbackCacheBytes = playbackCacheBytes,
                    playbackCacheLimitBytes = playbackLimitBytes,
                    listeningCacheBytes = listeningCacheBytes,
                    listeningCacheLimitBytes = listeningLimitBytes,
                    offlineAudioBytes = offlineAudioBytes,
                    coversThumbnailsBytes = coversThumbnailsBytes,
                    danmakuCacheBytes = danmakuCacheBytes,
                    tempCacheBytes = tempCacheBytes,
                    otherDataBytes = otherDataBytes,
                )
            }
        } catch (_: Exception) {
            val remaining = MIN_STORAGE_REFRESH_VISIBILITY_MS - (System.currentTimeMillis() - startedAt)
            if (remaining > 0L) delay(remaining)
            _uiState.update { it.copy(isCalculating = false) }
        }
    }

    private suspend fun coversAndThumbnailsSize(): Long {
        val bookCovers = BookCoverCache.size(context)
        val restoredCovers = ListeningCoverStore.restoredSize(context)
        val videoThumbs = dirSize(File(context.filesDir, "thumbnails"))
        val coilCache = dirSize(File(context.cacheDir, "image_cache"))
        return bookCovers + restoredCovers + videoThumbs + coilCache
    }

    private fun tempCacheSize(): Long {
        val preserved = setOf("playback_cache", "danmaku_cache", "image_cache", "listening_stream_cache")
        return context.cacheDir.listFiles()
            ?.filter { it.name !in preserved }
            ?.sumOf { if (it.isDirectory) dirSize(it) else it.length() }
            ?: 0L
    }

    private fun clearSafeTempCache() {
        val preserved = setOf("playback_cache", "danmaku_cache", "image_cache", "listening_stream_cache")
        context.cacheDir.listFiles()
            ?.filter { it.name !in preserved }
            ?.forEach { file ->
                runCatching {
                    if (file.isDirectory) file.deleteRecursively() else file.delete()
                }
            }
    }

    private fun dirSize(dir: File): Long {
        if (!dir.exists()) return 0L
        return try {
            dir.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } catch (_: Exception) {
            0L
        }
    }
}
