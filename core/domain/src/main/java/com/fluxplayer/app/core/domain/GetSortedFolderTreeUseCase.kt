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

class GetSortedFolderTreeUseCase @Inject constructor(
    private val mediaRepository: MediaRepository,
    private val preferencesRepository: PreferencesRepository,
    @Dispatcher(NextDispatchers.Default) private val defaultDispatcher: CoroutineDispatcher,
) {
    operator fun invoke(folderPath: String? = null): Flow<Folder?> {
        val sortPrefsFlow = preferencesRepository.applicationPreferences
            .map { Triple(it.sortBy, it.sortOrder, it.excludeFolders) }
            .distinctUntilChanged()

        return combine(
            mediaRepository.getFoldersFlow(),
            sortPrefsFlow,
        ) { folders, (sortBy, sortOrder, excludeFolders) ->
            val currentFolder = folderPath?.let {
                folders.find { it.path == folderPath } ?: return@combine null
            } ?: Folder.rootFolder

            val sort = Sort(by = sortBy, order = sortOrder)
            val normalizedExcluded = excludeFolders.normalizeExcludedFolders()
            if (folderPath != null && folderPath.isPathExcluded(normalizedExcluded)) {
                return@combine null
            }
            val foldersByParent = folders.groupBy { it.parentPath }

            currentFolder.copy(
                folderList = buildFoldersFor(
                    path = currentFolder.path,
                    foldersByParent = foldersByParent,
                    normalizedExcluded = normalizedExcluded,
                ),
            ).let { folder ->
                if (folderPath == null) folder.getInitialFolderWithContent() else folder
            }.let { folder ->
                folder.copy(
                    mediaList = folder.mediaList.sortedWith(sort.videoComparator()),
                    folderList = folder.folderList.sortedWith(sort.folderComparator()),
                )
            }
        }.flowOn(defaultDispatcher)
    }

    private fun Folder.getInitialFolderWithContent(): Folder {
        return when {
            mediaList.isEmpty() && folderList.size == 1 -> folderList.first().getInitialFolderWithContent()
            else -> this
        }
    }

    private fun buildFoldersFor(
        path: String,
        foldersByParent: Map<String?, List<Folder>>,
        normalizedExcluded: List<String>,
    ): List<Folder> {
        val children = foldersByParent[path] ?: return emptyList()
        return children.mapNotNull { directory ->
            if (directory.path.isPathExcluded(normalizedExcluded)) return@mapNotNull null
            Folder(
                name = directory.name,
                path = directory.path,
                dateModified = directory.dateModified,
                mediaList = directory.mediaList,
                folderList = buildFoldersFor(
                    path = directory.path,
                    foldersByParent = foldersByParent,
                    normalizedExcluded = normalizedExcluded,
                ),
            )
        }
    }
}
