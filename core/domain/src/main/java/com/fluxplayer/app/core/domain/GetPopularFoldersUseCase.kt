package com.fluxplayer.app.core.domain

import com.fluxplayer.app.core.common.Dispatcher
import com.fluxplayer.app.core.common.NextDispatchers
import com.fluxplayer.app.core.model.Folder
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map

class GetPopularFoldersUseCase @Inject constructor(
    private val getSortedFoldersUseCase: GetSortedFoldersUseCase,
    @Dispatcher(NextDispatchers.Default) private val defaultDispatcher: CoroutineDispatcher,
) {

    operator fun invoke(limit: Int = 5): Flow<List<Folder>> {
        return getSortedFoldersUseCase().map { folders ->
            folders.map { folder ->
                Triple(
                    folder,
                    folder.allMediaList.count { it.lastPlayedAt != null },
                    folder.recentlyPlayedVideo?.lastPlayedAt?.time ?: 0L,
                )
            }.sortedWith(
                compareByDescending<Triple<Folder, Int, Long>> { it.second }
                    .thenByDescending { it.third }
                    .thenByDescending { it.first.mediaList.size },
            ).take(limit).map { it.first }
        }.flowOn(defaultDispatcher)
    }
}
