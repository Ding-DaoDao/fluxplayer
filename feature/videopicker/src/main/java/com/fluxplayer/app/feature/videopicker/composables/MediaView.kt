package com.fluxplayer.app.feature.videopicker.composables

import android.net.Uri
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyGridState
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.itemsIndexed
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.runtime.Composable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.onFirstVisible
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.core.net.toUri
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.model.Folder
import com.fluxplayer.app.core.model.MediaLayoutMode
import com.fluxplayer.app.core.model.MediaViewMode
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.components.ListSectionTitle
import com.fluxplayer.app.core.ui.extensions.plus
import com.fluxplayer.app.feature.videopicker.state.SelectionManager
import com.fluxplayer.app.feature.videopicker.state.rememberSelectionManager
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import kotlin.math.abs

@OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class, ExperimentalPermissionsApi::class)
@Composable
fun MediaView(
    rootFolder: Folder,
    preferences: ApplicationPreferences,
    playedUriSet: Set<String> = emptySet(),
    showHeaders: Boolean = preferences.mediaViewMode == MediaViewMode.FOLDER_TREE,
    selectionEnabled: Boolean = true,
    contentPadding: PaddingValues = PaddingValues(),
    selectionManager: SelectionManager = rememberSelectionManager(),
    lazyGridState: LazyGridState = rememberLazyGridState(),
    onFolderClick: (String) -> Unit,
    onVideoClick: (Uri) -> Unit,
    onVideoLoaded: (Uri) -> Unit,
) {
    val haptic = LocalHapticFeedback.current

    val folderMinWidth = 90.dp
    val videoMinWidth = 130.dp
    BoxWithConstraints {
        val contentHorizontalPadding = when (preferences.mediaLayoutMode) {
            MediaLayoutMode.LIST -> 8.dp
            MediaLayoutMode.GRID -> 8.dp
        }
        val itemSpacing = when (preferences.mediaLayoutMode) {
            MediaLayoutMode.LIST -> 2.dp
            MediaLayoutMode.GRID -> 2.dp
        }
        val maxWidth = this.maxWidth - (contentHorizontalPadding * 2) - itemSpacing
        val requestedColumns = preferences.mediaGridColumns.coerceIn(0, 6)
        val maxFolders = requestedColumns.takeIf { it > 0 } ?: (maxWidth / folderMinWidth).toInt().coerceAtLeast(1)
        val maxVideos = requestedColumns.takeIf { it > 0 } ?: (maxWidth / videoMinWidth).toInt().coerceAtLeast(1)
        val spans = when (preferences.mediaLayoutMode) {
            MediaLayoutMode.LIST -> 1
            MediaLayoutMode.GRID -> lcm(maxFolders, maxVideos)
        }

        val singleFolderSpan = when (preferences.mediaLayoutMode) {
            MediaLayoutMode.LIST -> 1
            MediaLayoutMode.GRID -> spans / maxFolders
        }
        val singleVideoSpan = when (preferences.mediaLayoutMode) {
            MediaLayoutMode.LIST -> 1
            MediaLayoutMode.GRID -> spans / maxVideos
        }

        LazyVerticalGrid(
            modifier = Modifier.fillMaxSize(),
            state = lazyGridState,
            columns = GridCells.Fixed(spans),
            contentPadding = contentPadding + PaddingValues(
                start = contentHorizontalPadding,
                top = 8.dp,
                end = contentHorizontalPadding,
                bottom = 88.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(itemSpacing),
            horizontalArrangement = Arrangement.spacedBy(itemSpacing),
        ) {
            if (showHeaders && rootFolder.folderList.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ListSectionTitle(text = stringResource(id = R.string.folders) + " (${rootFolder.folderList.size})")
                }
            }
            itemsIndexed(
                items = rootFolder.folderList,
                key = { _, folder -> folder.path },
                span = { _, _ -> GridItemSpan(singleFolderSpan) },
            ) { index, folder ->
                val selected by remember(selectionManager, folder.path, selectionEnabled) {
                    derivedStateOf { selectionEnabled && selectionManager.isFolderSelected(folder) }
                }
                FolderItem(
                    folder = folder,
                    preferences = preferences,
                    selected = selected,
                    isFirstItem = index == 0,
                    isLastItem = index == rootFolder.folderList.lastIndex,
                    onClick = {
                        if (selectionEnabled && selectionManager.isInSelectionMode) {
                            haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                            selectionManager.toggleFolderSelection(folder)
                        } else {
                            onFolderClick(folder.path)
                        }
                    },
                    onLongClick = {
                        if (selectionEnabled) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            selectionManager.toggleFolderSelection(folder)
                        }
                    },
                )
            }

            if (preferences.mediaViewMode == MediaViewMode.FOLDER_TREE && rootFolder.folderList.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    Spacer(modifier = Modifier.size(8.dp))
                }
            }

            if (showHeaders && rootFolder.mediaList.isNotEmpty()) {
                item(span = { GridItemSpan(maxLineSpan) }) {
                    ListSectionTitle(text = stringResource(id = R.string.videos) + " (${rootFolder.mediaList.size})")
                }
            }

            itemsIndexed(
                items = rootFolder.mediaList,
                key = { _, video -> video.uriString },
                span = { _, _ -> GridItemSpan(singleVideoSpan) },
            ) { index, video ->
                val selected by remember(selectionManager, video.uriString, selectionEnabled) {
                    derivedStateOf { selectionEnabled && selectionManager.isVideoSelected(video) }
                }
                VideoItem(
                    video = video,
                    preferences = preferences,
                    isPlayed = video.uriString in playedUriSet || video.path in playedUriSet,
                    isFirstItem = index == 0,
                    isLastItem = index == rootFolder.mediaList.lastIndex,
                    selected = selected,
                    onClick = {
                        if (selectionEnabled && selectionManager.isInSelectionMode) {
                            haptic.performHapticFeedback(HapticFeedbackType.VirtualKey)
                            selectionManager.toggleVideoSelection(video)
                        } else {
                            onVideoClick(video.uriString.toUri())
                        }
                    },
                    onLongClick = {
                        if (selectionEnabled) {
                            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                            selectionManager.toggleVideoSelection(video)
                        }
                    },
                    modifier = Modifier.onFirstVisible { onVideoLoaded(video.uriString.toUri()) },
                )
            }
        }
    }
}

fun lcm(a: Int, b: Int): Int {
    return abs(a * b) / gcd(a, b)
}

fun gcd(a: Int, b: Int): Int {
    return if (b == 0) a else gcd(b, a % b)
}
