package com.fluxplayer.app.core.domain

import com.fluxplayer.app.core.common.Dispatcher
import com.fluxplayer.app.core.common.NextDispatchers
import com.fluxplayer.app.core.data.repository.MediaRepository
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import com.fluxplayer.app.core.model.Sort
import com.fluxplayer.app.core.model.Video
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

class GetSortedVideosUseCase @Inject constructor(
    private val mediaRepository: MediaRepository,
    private val preferencesRepository: PreferencesRepository,
    @Dispatcher(NextDispatchers.Default) private val defaultDispatcher: CoroutineDispatcher = Dispatchers.Default,
) {

    operator fun invoke(folderPath: String? = null): Flow<List<Video>> {
        val videosFlow = if (folderPath != null) {
            mediaRepository.getVideosFlowFromFolderPath(folderPath)
        } else {
            mediaRepository.getVideosFlow()
        }
        val sortPrefsFlow = preferencesRepository.applicationPreferences
            .map { Triple(it.sortBy, it.sortOrder, it.excludeFolders) }
            .distinctUntilChanged()

        return combine(
            videosFlow,
            sortPrefsFlow,
        ) { videoItems, (sortBy, sortOrder, excludeFolders) ->
            val normalizedExcluded = excludeFolders.normalizeExcludedFolders()
            val nonExcludedVideos = if (normalizedExcluded.isEmpty()) {
                videoItems
            } else {
                videoItems.filterNot { it.parentPath.isPathExcluded(normalizedExcluded) }
            }

            val sort = Sort(by = sortBy, order = sortOrder)
            nonExcludedVideos.sortedWith(sort.videoComparator())
        }.flowOn(defaultDispatcher)
    }
}

internal fun Collection<String>.normalizeExcludedFolders(): List<String> = mapNotNull { path ->
    val trimmed = path.trim()
    if (trimmed.isEmpty()) {
        null
    } else {
        trimmed.trimEnd('/').ifEmpty { "/" }
    }
}

internal fun String.isPathExcluded(normalizedExcludedFolders: List<String>): Boolean {
    if (normalizedExcludedFolders.isEmpty()) return false
    val normalizedPath = trimEnd('/').ifEmpty { "/" }
    return normalizedExcludedFolders.any { excluded ->
        normalizedPath == excluded ||
            (excluded == "/" && normalizedPath.startsWith("/")) ||
            normalizedPath.startsWith("$excluded/")
    }
}
