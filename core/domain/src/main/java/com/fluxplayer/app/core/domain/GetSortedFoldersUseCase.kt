package com.fluxplayer.app.core.domain

import com.fluxplayer.app.core.common.Dispatcher
import com.fluxplayer.app.core.common.NextDispatchers
import com.fluxplayer.app.core.data.repository.MediaRepository
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import com.fluxplayer.app.core.model.Folder
import com.fluxplayer.app.core.model.Sort
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

class GetSortedFoldersUseCase @Inject constructor(
    private val mediaRepository: MediaRepository,
    private val preferencesRepository: PreferencesRepository,
    @Dispatcher(NextDispatchers.Default) private val defaultDispatcher: CoroutineDispatcher,
) {

    operator fun invoke(): Flow<List<Folder>> {
        val sortPrefsFlow = preferencesRepository.applicationPreferences
            .map { Triple(it.sortBy, it.sortOrder, it.excludeFolders) }
            .distinctUntilChanged()

        return combine(
            mediaRepository.getFoldersFlow(),
            sortPrefsFlow,
        ) { folders, (sortBy, sortOrder, excludeFolders) ->
            val normalizedExcluded = excludeFolders.normalizeExcludedFolders()
            val nonExcludedDirectories = folders.filter {
                it.mediaList.isNotEmpty() && !it.path.isPathExcluded(normalizedExcluded)
            }

            val sort = Sort(by = sortBy, order = sortOrder)
            nonExcludedDirectories.sortedWith(sort.folderComparator())
        }.flowOn(defaultDispatcher)
    }
}
