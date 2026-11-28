package com.fluxplayer.app.core.domain

import com.fluxplayer.app.core.common.Dispatcher
import com.fluxplayer.app.core.common.NextDispatchers
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import com.fluxplayer.app.core.model.Folder
import com.fluxplayer.app.core.model.MediaViewMode
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

class GetSortedMediaUseCase @Inject constructor(
    private val getSortedVideosUseCase: GetSortedVideosUseCase,
    private val getSortedFoldersUseCase: GetSortedFoldersUseCase,
    private val getSortedFolderTreeUseCase: GetSortedFolderTreeUseCase,
    private val preferencesRepository: PreferencesRepository,
    @Dispatcher(NextDispatchers.Default) private val defaultDispatcher: CoroutineDispatcher,
) {

    @OptIn(ExperimentalCoroutinesApi::class)
    operator fun invoke(folderPath: String? = null): Flow<Folder?> {
        return preferencesRepository.applicationPreferences
            .map { it.mediaViewMode }
            .distinctUntilChanged()
            .flatMapLatest { viewMode ->
                when (viewMode) {
                    MediaViewMode.FOLDER_TREE -> getSortedFolderTreeUseCase(folderPath)
                    MediaViewMode.FOLDERS -> if (folderPath == null) {
                        getSortedFoldersUseCase().map { folders ->
                            Folder.rootFolder.copy(
                                mediaList = emptyList(),
                                folderList = folders,
                            )
                        }
                    } else {
                        getSortedVideosUseCase(folderPath).map { videos ->
                            val file = File(folderPath)
                            Folder(
                                name = file.name,
                                path = file.path,
                                dateModified = file.lastModified(),
                                mediaList = videos,
                                folderList = emptyList(),
                            )
                        }
                    }
                    MediaViewMode.VIDEOS -> getSortedVideosUseCase(folderPath).map { videos ->
                        Folder.rootFolder.copy(
                            mediaList = videos,
                            folderList = emptyList(),
                        )
                    }
                }
            }.flowOn(defaultDispatcher)
    }
}
