package com.fluxplayer.app.feature.videopicker.screens.mediapicker

import android.net.Uri
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.EaseOutCubic
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.calculateStartPadding
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.rememberLazyGridState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.shape.ZeroCornerSize
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.FloatingActionButtonMenu
import androidx.compose.material3.FloatingActionButtonMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleFloatingActionButton
import androidx.compose.material3.ToggleFloatingActionButtonDefaults.animateIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.NestedScrollConnection
import androidx.compose.ui.input.nestedscroll.NestedScrollSource
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.tooling.preview.PreviewLightDark
import androidx.compose.ui.tooling.preview.PreviewParameter
import androidx.compose.ui.tooling.preview.PreviewScreenSizes
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import androidx.core.net.toUri
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.common.storagePermission
import com.fluxplayer.app.core.media.services.MediaService
import com.fluxplayer.app.core.model.ApplicationPreferences
import com.fluxplayer.app.core.model.Folder
import com.fluxplayer.app.core.model.MediaLayoutMode
import com.fluxplayer.app.core.model.MediaViewMode
import com.fluxplayer.app.core.model.NavStyle
import com.fluxplayer.app.core.model.StartupPage
import com.fluxplayer.app.core.model.SurfaceStyle
import com.fluxplayer.app.core.model.Video
import com.fluxplayer.app.core.model.WebDavServer
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.base.DataState
import com.fluxplayer.app.core.ui.components.CancelButton
import com.fluxplayer.app.core.ui.components.CapsuleDockBar
import com.fluxplayer.app.core.ui.components.DoneButton
import com.fluxplayer.app.core.ui.components.FullWidthNavBar
import com.fluxplayer.app.core.ui.components.MediaPullToRefreshBox as PullToRefreshBox
import com.fluxplayer.app.core.ui.components.MediaTextField as OutlinedTextField
import com.fluxplayer.app.core.ui.components.NavBarItem
import com.fluxplayer.app.core.ui.components.NextDialog
import com.fluxplayer.app.core.ui.components.GlassTopBarIconButton
import com.fluxplayer.app.core.ui.components.NextTopAppBar
import com.fluxplayer.app.core.ui.composables.PermissionMissingView
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.core.ui.extensions.copy
import com.fluxplayer.app.core.ui.preview.DayNightPreview
import com.fluxplayer.app.core.ui.preview.VideoPickerPreviewParameterProvider
import com.fluxplayer.app.core.ui.theme.FluxTheme
import com.fluxplayer.app.core.ui.theme.MediaControlsBackdrop
import com.fluxplayer.app.core.ui.theme.LocalMediaBackdrop
import com.fluxplayer.app.core.ui.theme.LocalMediaPreferences
import com.fluxplayer.app.core.ui.theme.LocalMediaScrollBottomPadding
import com.fluxplayer.app.core.ui.theme.NextPlayerTheme
import com.fluxplayer.app.core.ui.theme.mediaFloating
import com.fluxplayer.app.core.ui.theme.mediaPage
import com.fluxplayer.app.feature.videopicker.composables.MediaView
import com.fluxplayer.app.feature.videopicker.composables.NoVideosFound
import com.fluxplayer.app.feature.videopicker.composables.QuickSettingsDialog
import com.fluxplayer.app.feature.videopicker.composables.RenameDialog
import com.fluxplayer.app.feature.videopicker.composables.TextIconToggleButton
import com.fluxplayer.app.feature.videopicker.composables.VideoInfoDialog
import com.fluxplayer.app.feature.videopicker.screens.audiobook.AudiobookNavigation
import com.fluxplayer.app.feature.videopicker.screens.audiobook.AudiobookTabContent
import com.fluxplayer.app.feature.videopicker.screens.history.HistoryTabContent
import com.fluxplayer.app.feature.videopicker.state.SelectedFolder
import com.fluxplayer.app.feature.videopicker.state.SelectedVideo
import com.fluxplayer.app.feature.videopicker.state.rememberSelectionManager
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberPermissionState
import com.google.accompanist.permissions.shouldShowRationale
import com.kyant.backdrop.backdrops.LayerBackdrop
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop

@Composable
fun MediaPickerRoute(
    viewModel: MediaPickerViewModel = hiltViewModel(),
    onPlayVideo: (uri: Uri, title: String?) -> Unit,
    onPlayVideos: (uris: List<Uri>, startUri: Uri, isAudioOnly: Boolean) -> Unit,
    onFolderClick: (folderPath: String, selectedTab: Int) -> Unit,
    onSettingsClick: () -> Unit,
    onSearchClick: () -> Unit,
    onNavigateUp: () -> Unit,
    onWebDavClick: () -> Unit = {},
    onPlayAudioChapter: (Uri, Uri?, Long, List<Uri>, Int) -> Unit = { _, _, _, _, _ -> },
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()
    val activeWebDavServers by viewModel.activeWebDavServers.collectAsStateWithLifecycle()
    if (!uiState.preferencesLoaded) return

    val prefs = uiState.preferences
    val visibleTabs = remember(
        prefs.showVideosTab,
        prefs.showBrowseTab,
        prefs.showHistoryTab,
        prefs.showAudiobookTab,
    ) {
        buildList {
            if (prefs.showVideosTab) add(0)
            if (prefs.showBrowseTab) add(1)
            if (prefs.showHistoryTab) add(2)
            if (prefs.showAudiobookTab) add(3)
        }.ifEmpty { listOf(0) }
    }

    var selectedTab by rememberSaveable {
        mutableIntStateOf(
            viewModel.routedTab?.takeIf { it in visibleTabs }
                ?: when (uiState.preferences.startupPage) {
                    StartupPage.VIDEOS -> if (0 in visibleTabs) 0 else visibleTabs.first()
                    StartupPage.BROWSE -> if (1 in visibleTabs) 1 else visibleTabs.first()
                    StartupPage.HISTORY -> if (2 in visibleTabs) 2 else visibleTabs.first()
                    StartupPage.AUDIOBOOK -> if (3 in visibleTabs) 3 else visibleTabs.first()
                },
        )
    }

    // 当设置变更导致当前 Tab 被隐藏时，自动切到第一个可见 Tab
    LaunchedEffect(visibleTabs) {
        if (selectedTab !in visibleTabs && visibleTabs.isNotEmpty()) {
            selectedTab = visibleTabs.first()
        }
    }

    MediaPickerScreen(
        uiState = uiState,
        activeWebDavServers = activeWebDavServers,
        selectedTab = selectedTab,
        onTabSelected = { selectedTab = it },
        onPlayVideos = onPlayVideos,
        onNavigateUp = onNavigateUp,
        onPlayVideo = { uri, title ->
            onPlayVideo(uri, title)
        },
        onFolderClick = { folderPath ->
            onFolderClick(folderPath, selectedTab)
        },
        onSettingsClick = onSettingsClick,
        onSearchClick = onSearchClick,
        onWebDavClick = {
            if (1 in visibleTabs) {
                selectedTab = 1
            } else {
                selectedTab = visibleTabs.first()
            }
        },
        onEvent = viewModel::onEvent,
        visibleTabs = visibleTabs,
        onPlayAudioChapter = onPlayAudioChapter,
    )
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class, ExperimentalPermissionsApi::class)
@Composable
internal fun MediaPickerScreen(
    uiState: MediaPickerUiState,
    activeWebDavServers: List<WebDavServer> = emptyList(),
    selectedTab: Int = 0,
    onTabSelected: (Int) -> Unit = {},
    onNavigateUp: () -> Unit = {},
    onPlayVideo: (Uri, String?) -> Unit = { _, _ -> },
    onPlayVideos: (List<Uri>, Uri, Boolean) -> Unit = { _, _, _ -> },
    onFolderClick: (String) -> Unit = {},
    onSettingsClick: () -> Unit = {},
    onSearchClick: () -> Unit = {},
    onWebDavClick: () -> Unit = {},
    onEvent: (MediaPickerUiEvent) -> Unit = {},
    visibleTabs: List<Int> = listOf(0, 1, 2),
    onPlayAudioChapter: (Uri, Uri?, Long, List<Uri>, Int) -> Unit = { _, _, _, _, _ -> },
) {
    val selectionManager = rememberSelectionManager()
    val permissionState = rememberPermissionState(permission = storagePermission)
    val lazyGridState = rememberLazyGridState()
    val selectVideoFileLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.GetContent(),
        onResult = { it?.let { onPlayVideo(it, null) } },
    )

    var isFabExpanded by rememberSaveable { mutableStateOf(false) }
    var showQuickSettingsDialog by rememberSaveable { mutableStateOf(false) }
    var showUrlDialog by rememberSaveable { mutableStateOf(false) }

    var showRenameActionFor: Video? by rememberSaveable { mutableStateOf(null) }
    var showInfoActionFor: Video? by rememberSaveable { mutableStateOf(null) }
    var showDeleteVideosConfirmation by rememberSaveable { mutableStateOf(false) }

    var selectedProvider by rememberSaveable { mutableStateOf<String?>(null) }
    var cloudSelectionProvider by remember { mutableStateOf<String?>(null) }
    var providerLogout by remember { mutableStateOf<(() -> Unit)?>(null) }
    var showLogoutConfirmation by rememberSaveable { mutableStateOf(false) }
    // 从历史页面跳转到云盘目录的目标（fileId, label）
    var navigateToDirParam by rememberSaveable { mutableStateOf<Pair<String, String>?>(null) }
    // 听书详情页是否正在展示（用于隐藏外层顶栏）
    var audiobookInDetail by remember { mutableStateOf(false) }
    var audiobookNavigation by remember { mutableStateOf<AudiobookNavigation?>(null) }
    LaunchedEffect(selectedTab, selectedProvider) {
        if (selectedTab != 1 || selectedProvider == null) cloudSelectionProvider = null
    }

    val cloudSelectionActive = selectedTab == 1 && selectedProvider != null && cloudSelectionProvider == selectedProvider

    val selectedItemsSize = selectionManager.selectedFolders.size + selectionManager.selectedVideos.size
    val totalItemsSize = (uiState.mediaDataState as? DataState.Success)?.value?.run { folderList.size + mediaList.size } ?: 0
    val useFloatingBottomBar = uiState.preferences.useFloatingBottomBar
    val navStyle = uiState.preferences.navStyle
    val surfaceStyle = uiState.preferences.surfaceStyle
    val useLiquidGlass = useFloatingBottomBar &&
        uiState.preferences.useLiquidGlass &&
        android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
    val backdrop = rememberLayerBackdrop()
    var isNavBarCollapsed by rememberSaveable { mutableStateOf(false) }
    val density = LocalDensity.current
    val collapseThresholdPx = remember(density) { with(density) { 24.dp.toPx() } }
    val navBarNestedScroll = remember(collapseThresholdPx, useFloatingBottomBar, navStyle) {
        var accumulatedDy = 0f
        object : NestedScrollConnection {
            override fun onPreScroll(available: Offset, source: NestedScrollSource): Offset {
                if (!useFloatingBottomBar || navStyle != NavStyle.DOCK) return Offset.Zero
                val dy = available.y
                if (dy == 0f) return Offset.Zero
                if ((dy < 0f && accumulatedDy > 0f) || (dy > 0f && accumulatedDy < 0f)) {
                    accumulatedDy = 0f
                }
                accumulatedDy += dy
                if (accumulatedDy <= -collapseThresholdPx) {
                    isNavBarCollapsed = true
                    accumulatedDy = 0f
                } else if (accumulatedDy >= collapseThresholdPx) {
                    isNavBarCollapsed = false
                    accumulatedDy = 0f
                }
                return Offset.Zero
            }
        }
    }
    LaunchedEffect(selectedTab) {
        isNavBarCollapsed = false
    }

    CompositionLocalProvider(
        LocalMediaBackdrop provides backdrop,
        LocalMediaScrollBottomPadding provides if (useFloatingBottomBar) 88.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding() else 0.dp,
    ) {
        Box(modifier = Modifier.fillMaxSize().nestedScroll(navBarNestedScroll)) {
            Scaffold(
                topBar = {
                    if (selectedProvider != null && selectedTab == 1 && !selectionManager.isInSelectionMode) {
                        // 已进入 provider → 不显示 Scaffold 顶栏，由 TabContent 内部 ProviderTopBar 接管
                    } else if (audiobookInDetail && selectedTab == 3 && !selectionManager.isInSelectionMode) {
                        // 听书详情页 → 不显示 Scaffold 顶栏，由 AudiobookDetailContent 内部顶栏接管
                    } else if ((selectedTab == 1 || selectedTab == 2 || selectedTab == 3) && !selectionManager.isInSelectionMode) {
                        NextTopAppBar(
                            title = when (selectedTab) {
                                1 -> stringResource(R.string.browse)
                                2 -> stringResource(R.string.history)
                                else -> audiobookNavigation?.title ?: stringResource(R.string.audiobook)
                            },
                            fontWeight = FontWeight.Bold,
                            navigationIcon = {
                                if (selectedTab == 3) {
                                    audiobookNavigation?.let { navigation ->
                                        Box(modifier = Modifier.padding(end = 8.dp)) {
                                            GlassTopBarIconButton(
                                                icon = NextIcons.ArrowBack,
                                                contentDescription = stringResource(R.string.navigate_up),
                                                onClick = navigation.onBack,
                                            )
                                        }
                                    }
                                }
                            },
                            actions = {
                                GlassTopBarIconButton(
                                    icon = NextIcons.Settings,
                                    contentDescription = stringResource(id = R.string.settings),
                                    onClick = onSettingsClick,
                                )
                            },
                        )
                    } else {
                        NextTopAppBar(
                            title = (uiState.folderName ?: stringResource(R.string.app_name)).takeIf { !selectionManager.isInSelectionMode } ?: "",
                            fontWeight = FontWeight.Bold.takeIf { uiState.folderName == null },
                            navigationIcon = {
                                if (selectionManager.isInSelectionMode) {
                                    Row(
                                        modifier = Modifier
                                            .clip(CircleShape)
                                            .background(MaterialTheme.colorScheme.mediaFloating)
                                            .clickable { selectionManager.exitSelectionMode() }
                                            .padding(8.dp)
                                            .padding(end = 8.dp),
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                                    ) {
                                        Icon(
                                            imageVector = NextIcons.Close,
                                            contentDescription = stringResource(id = R.string.navigate_up),
                                        )
                                        Text(
                                            text = stringResource(R.string.m_n_selected, selectedItemsSize, totalItemsSize),
                                            style = MaterialTheme.typography.labelLarge,
                                        )
                                    }
                                } else if (uiState.folderName != null) {
                                    Box(modifier = Modifier.padding(end = 8.dp)) {
                                        GlassTopBarIconButton(
                                            icon = NextIcons.ArrowBack,
                                            contentDescription = stringResource(id = R.string.navigate_up),
                                            onClick = onNavigateUp,
                                        )
                                    }
                                }
                            },
                            actions = {
                                if (selectionManager.isInSelectionMode) {
                                    GlassTopBarIconButton(
                                        icon = if (selectedItemsSize != totalItemsSize) {
                                            NextIcons.SelectAll
                                        } else {
                                            NextIcons.DeselectAll
                                        },
                                        contentDescription = if (selectedItemsSize != totalItemsSize) {
                                            stringResource(R.string.select_all)
                                        } else {
                                            stringResource(R.string.deselect_all)
                                        },
                                        onClick = {
                                            if (selectedItemsSize != totalItemsSize) {
                                                (uiState.mediaDataState as? DataState.Success)?.value?.let { folder ->
                                                    folder.folderList.forEach { selectionManager.selectFolder(it) }
                                                    folder.mediaList.forEach { selectionManager.selectVideo(it) }
                                                }
                                            } else {
                                                selectionManager.exitSelectionMode()
                                            }
                                        },
                                    )
                                } else {
                                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                        GlassTopBarIconButton(
                                            icon = NextIcons.Search,
                                            contentDescription = stringResource(id = R.string.search),
                                            onClick = onSearchClick,
                                        )
                                        GlassTopBarIconButton(
                                            icon = NextIcons.DashBoard,
                                            contentDescription = stringResource(id = R.string.menu),
                                            onClick = { showQuickSettingsDialog = true },
                                        )
                                        GlassTopBarIconButton(
                                            icon = NextIcons.Settings,
                                            contentDescription = stringResource(id = R.string.settings),
                                            onClick = onSettingsClick,
                                        )
                                    }
                                }
                            },
                        )
                    }
                },
                bottomBar = {
                    if (selectionManager.isInSelectionMode && selectionManager.allSelectedVideos.isNotEmpty()) {
                        SelectionActionsSheet(
                            show = true,
                            showRenameAction = selectionManager.isSingleVideoSelected,
                            showInfoAction = selectionManager.isSingleVideoSelected,
                            onPlayAction = {
                                val videoUris = selectionManager.allSelectedVideos.map { it.uriString.toUri() }
                                onPlayVideos(videoUris, videoUris.first(), false)
                                selectionManager.exitSelectionMode()
                            },
                            onRenameAction = {
                                val selectedVideo = selectionManager.selectedVideos.firstOrNull() ?: return@SelectionActionsSheet
                                val video = (uiState.mediaDataState as? DataState.Success)?.value?.mediaList
                                    ?.find { it.uriString == selectedVideo.uriString } ?: return@SelectionActionsSheet
                                showRenameActionFor = video
                            },
                            onInfoAction = {
                                val selectedVideo = selectionManager.selectedVideos.firstOrNull() ?: return@SelectionActionsSheet
                                val video = (uiState.mediaDataState as? DataState.Success)?.value?.mediaList
                                    ?.find { it.uriString == selectedVideo.uriString } ?: return@SelectionActionsSheet
                                showInfoActionFor = video
                                selectionManager.exitSelectionMode()
                            },
                            onShareAction = {
                                onEvent(MediaPickerUiEvent.ShareVideos(selectionManager.allSelectedVideos.map { it.uriString }))
                            },
                            onDeleteAction = {
                                if (MediaService.willSystemAsksForDeleteConfirmation()) {
                                    onEvent(MediaPickerUiEvent.DeleteVideos(selectionManager.allSelectedVideos.map { it.uriString }))
                                    selectionManager.exitSelectionMode()
                                } else {
                                    showDeleteVideosConfirmation = true
                                }
                            },
                        )
                    } else if (!useFloatingBottomBar) {
                        AnimatedVisibility(
                            visible = !cloudSelectionActive && !audiobookInDetail && !selectionManager.isInSelectionMode,
                            enter = slideInVertically(tween(240, easing = EaseOutCubic)) { it } +
                                expandVertically(tween(240, easing = EaseOutCubic), expandFrom = Alignment.Bottom) +
                                fadeIn(tween(180)),
                            exit = slideOutVertically(tween(200, easing = EaseOutCubic)) { it } +
                                shrinkVertically(tween(200, easing = EaseOutCubic), shrinkTowards = Alignment.Bottom) +
                                fadeOut(tween(150)),
                        ) {
                            FloatingBottomBar(
                                selectedTab = selectedTab,
                                onTabSelected = onTabSelected,
                                backdrop = null,
                                navStyle = NavStyle.FULL_BAR,
                                surfaceStyle = surfaceStyle,
                                visibleTabs = visibleTabs,
                            )
                        }
                    }
                },
                floatingActionButton = {
                    if (selectionManager.isInSelectionMode || selectedTab != 0) return@Scaffold

                    FloatingActionButtonMenu(
                        modifier = if (useFloatingBottomBar) Modifier.padding(bottom = 80.dp) else Modifier,
                        expanded = isFabExpanded,
                        button = {
                            ToggleFloatingActionButton(
                                checked = isFabExpanded,
                                onCheckedChange = { isFabExpanded = !isFabExpanded },
                            ) {
                                val icon by remember {
                                    derivedStateOf {
                                        if (checkedProgress > 0.5f) NextIcons.Close else NextIcons.Play
                                    }
                                }
                                Icon(
                                    imageVector = icon,
                                    contentDescription = stringResource(
                                        if (isFabExpanded) R.string.close_menu else R.string.open_menu,
                                    ),
                                    modifier = Modifier.animateIcon(checkedProgress = { checkedProgress }),
                                )
                            }
                        },
                    ) {
                        FloatingActionButtonMenuItem(
                            onClick = {
                                isFabExpanded = false
                                showUrlDialog = true
                            },
                            icon = {
                                Icon(
                                    imageVector = NextIcons.Link,
                                    contentDescription = null,
                                )
                            },
                            text = {
                                Text(text = stringResource(id = R.string.open_network_stream))
                            },
                        )
                        FloatingActionButtonMenuItem(
                            onClick = {
                                isFabExpanded = false
                                selectVideoFileLauncher.launch("video/*")
                            },
                            icon = {
                                Icon(
                                    imageVector = NextIcons.FileOpen,
                                    contentDescription = null,
                                )
                            },
                            text = {
                                Text(text = stringResource(id = R.string.open_local_video))
                            },
                        )
                        FloatingActionButtonMenuItem(
                            onClick = {
                                isFabExpanded = false
                                val folder = (uiState.mediaDataState as? DataState.Success)?.value ?: return@FloatingActionButtonMenuItem
                                val videoToPlay = folder.recentlyPlayedVideo ?: folder.firstVideo ?: return@FloatingActionButtonMenuItem
                                onPlayVideo(videoToPlay.uriString.toUri(), null)
                            },
                            icon = {
                                Icon(
                                    imageVector = NextIcons.History,
                                    contentDescription = null,
                                )
                            },
                            text = {
                                Text(text = stringResource(id = R.string.recently_played))
                            },
                        )
                    }
                },
                containerColor = MaterialTheme.colorScheme.mediaPage,
            ) { scaffoldPadding ->
                val scrollBottomPadding = if (useFloatingBottomBar) {
                    88.dp + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()
                } else {
                    scaffoldPadding.calculateBottomPadding()
                }
                val contentPadding = if (useFloatingBottomBar) {
                    PaddingValues(
                        top = scaffoldPadding.calculateTopPadding(),
                        bottom = if (audiobookInDetail) {
                            scaffoldPadding.calculateBottomPadding()
                        } else {
                            scrollBottomPadding
                        },
                    )
                } else {
                    scaffoldPadding
                }
                // 为每个 Tab 提供独立的可保存状态：切 Tab 时滚动位置等 rememberSaveable 状态不再丢失
                val tabStateHolder = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
                val animateTabs = uiState.preferences.navAnimationsEnabled
                val slideTabs = uiState.preferences.useTabSlideAnimation
                CompositionLocalProvider(LocalMediaScrollBottomPadding provides scrollBottomPadding) {
                    AnimatedContent(
                        targetState = selectedTab,
                        modifier = Modifier.fillMaxSize()
                            .then(if (useLiquidGlass) Modifier.layerBackdrop(backdrop) else Modifier),
                        transitionSpec = {
                            if (!animateTabs) {
                                EnterTransition.None togetherWith ExitTransition.None
                            } else if (!slideTabs) {
                                fadeIn(tween(240, easing = EaseOutCubic)) togetherWith
                                    fadeOut(tween(180, easing = EaseOutCubic))
                            } else {
                                val dir = if (targetState > initialState) 1 else -1
                                val spec = spring<androidx.compose.ui.unit.IntOffset>(
                                    dampingRatio = 1f,
                                    stiffness = 420f,
                                )
                                slideInHorizontally(animationSpec = spec) { dir * it } togetherWith
                                    slideOutHorizontally(animationSpec = spec) { -dir * it }
                            }
                        },
                        label = "TabTransition",
                    ) { tab ->
                        // 正文控件采样独立页面底层，外层导航仍采样完整页面。
                        MediaControlsBackdrop(MaterialTheme.colorScheme.mediaPage, glow = false) {
                            tabStateHolder.SaveableStateProvider(key = "picker_tab_$tab") {
                                when (tab) {
                                    0 -> {
                                        when (uiState.mediaDataState) {
                                            is DataState.Error -> {
                                            }

                                            is DataState.Loading -> {
                                                com.fluxplayer.app.core.ui.components.MediaListSkeleton(contentPadding = contentPadding)
                                            }

                                            is DataState.Success -> {
                                                PullToRefreshBox(
                                                    modifier = Modifier
                                                        .fillMaxSize()
                                                        .padding(top = contentPadding.calculateTopPadding())
                                                        .padding(start = contentPadding.calculateStartPadding(LocalLayoutDirection.current))
                                                        .background(MaterialTheme.colorScheme.mediaPage),
                                                    isRefreshing = uiState.refreshing,
                                                    onRefresh = { onEvent(MediaPickerUiEvent.Refresh) },
                                                ) {
                                                    val updatedScaffoldPadding = contentPadding.copy(top = 0.dp, start = 0.dp)
                                                    PermissionMissingView(
                                                        isGranted = permissionState.status.isGranted,
                                                        showRationale = permissionState.status.shouldShowRationale,
                                                        permission = permissionState.permission,
                                                        launchPermissionRequest = { permissionState.launchPermissionRequest() },
                                                    ) {
                                                        val rootFolder = uiState.mediaDataState.value
                                                        if (rootFolder == null || rootFolder.folderList.isEmpty() && rootFolder.mediaList.isEmpty()) {
                                                            NoVideosFound(contentPadding = updatedScaffoldPadding)
                                                            return@PermissionMissingView
                                                        }
                                                        MediaView(
                                                            rootFolder = rootFolder,
                                                            preferences = uiState.preferences,
                                                            playedUriSet = uiState.playedUriSet,
                                                            onFolderClick = onFolderClick,
                                                            onVideoClick = { onPlayVideo(it, null) },
                                                            selectionManager = selectionManager,
                                                            lazyGridState = lazyGridState,
                                                            contentPadding = updatedScaffoldPadding,
                                                            onVideoLoaded = { onEvent(MediaPickerUiEvent.AddToSync(it)) },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }

                                    1 -> {
                                        val browseConsumesBottom = !useFloatingBottomBar && selectedProvider != null
                                        CompositionLocalProvider(
                                            LocalMediaScrollBottomPadding provides if (browseConsumesBottom) 0.dp else scrollBottomPadding,
                                        ) {
                                            BrowseTabs(
                                                onPlayVideo = onPlayVideo,
                                                onPlayVideos = onPlayVideos,
                                                onSettingsClick = onSettingsClick,
                                                selectedProvider = selectedProvider,
                                                onProviderSelected = {
                                                    selectedProvider = it
                                                    cloudSelectionProvider = null
                                                },
                                                onCloudSelectionModeChanged = { provider, active ->
                                                    if (provider == selectedProvider && selectedTab == 1) {
                                                        cloudSelectionProvider = provider.takeIf { active }
                                                    }
                                                },
                                                onProviderLogoutChanged = { providerLogout = it },
                                                preferences = uiState.preferences,
                                                onProviderReordered = { onEvent(MediaPickerUiEvent.ReorderProviders(it)) },
                                                navigateToDirParam = navigateToDirParam,
                                                onNavigateToDirConsumed = { navigateToDirParam = null },
                                                webDavServers = activeWebDavServers,
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .padding(
                                                        if (useFloatingBottomBar || selectedProvider == null) {
                                                            contentPadding.copy(bottom = 0.dp)
                                                        } else {
                                                            contentPadding
                                                        },
                                                    ),
                                            )
                                        }
                                    }

                                    2 -> {
                                        HistoryTabContent(
                                            onPlayVideo = onPlayVideo,
                                            onPlayVideos = onPlayVideos,
                                            onNavigateToCloudDir = { providerId, fileId, label ->
                                                onTabSelected(1) // 切换到"浏览"Tab
                                                selectedProvider = providerId
                                                navigateToDirParam = fileId to label
                                            },
                                            modifier = Modifier
                                                .fillMaxSize()
                                                .padding(contentPadding.copy(bottom = 0.dp)),
                                        )
                                    }

                                    3 -> {
                                        val audiobookConsumesBottom = !useFloatingBottomBar && audiobookNavigation != null
                                        CompositionLocalProvider(
                                            LocalMediaScrollBottomPadding provides if (audiobookConsumesBottom) 0.dp else scrollBottomPadding,
                                        ) {
                                            AudiobookTabContent(
                                                onPlayChapter = onPlayAudioChapter,
                                                onShowingDetailChanged = { audiobookInDetail = it },
                                                onNavigationChanged = { audiobookNavigation = it },
                                                modifier = Modifier
                                                    .fillMaxSize()
                                                    .padding(
                                                        if (useFloatingBottomBar || audiobookNavigation == null) {
                                                            contentPadding.copy(bottom = 0.dp)
                                                        } else {
                                                            contentPadding
                                                        },
                                                    ),
                                            )
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            // Floating bar overlay
            AnimatedVisibility(
                visible = useFloatingBottomBar && !selectionManager.isInSelectionMode && !audiobookInDetail && !cloudSelectionActive,
                modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                enter = slideInVertically(tween(240, easing = EaseOutCubic)) { it } + fadeIn(tween(180)),
                exit = slideOutVertically(tween(200, easing = EaseOutCubic)) { it } + fadeOut(tween(150)),
            ) {
                FloatingBottomBar(
                    selectedTab = selectedTab,
                    onTabSelected = onTabSelected,
                    backdrop = backdrop.takeIf { useLiquidGlass },
                    navStyle = navStyle,
                    surfaceStyle = surfaceStyle,
                    visibleTabs = visibleTabs,
                    isCollapsed = isNavBarCollapsed,
                    onExpand = { isNavBarCollapsed = false },
                )
            }
        }

        LaunchedEffect(lazyGridState) {
            snapshotFlow { lazyGridState.isScrollInProgress }.collect { scrolling ->
                if (scrolling && isFabExpanded) {
                    isFabExpanded = false
                }
            }
        }

        LaunchedEffect(selectionManager.isInSelectionMode) {
            if (selectionManager.isInSelectionMode) {
                isFabExpanded = false
            }
        }

        BackHandler(enabled = isFabExpanded) {
            isFabExpanded = false
        }

        BackHandler(enabled = selectionManager.isInSelectionMode) {
            selectionManager.exitSelectionMode()
        }

        if (showQuickSettingsDialog) {
            QuickSettingsDialog(
                applicationPreferences = uiState.preferences,
                onDismiss = { showQuickSettingsDialog = false },
                updatePreferences = { onEvent(MediaPickerUiEvent.UpdateMenu(it)) },
            )
        }

        if (showUrlDialog) {
            NetworkUrlDialog(
                onDismiss = { showUrlDialog = false },
                onDone = { onPlayVideo(it.toUri(), null) },
            )
        }

        showRenameActionFor?.let { video ->
            RenameDialog(
                name = video.displayName,
                onDismiss = { showRenameActionFor = null },
                onDone = {
                    onEvent(MediaPickerUiEvent.RenameVideo(video.uriString.toUri(), it))
                    showRenameActionFor = null
                    selectionManager.exitSelectionMode()
                },
            )
        }

        showInfoActionFor?.let { video ->
            VideoInfoDialog(
                video = video,
                onDismiss = { showInfoActionFor = null },
            )
        }

        if (showLogoutConfirmation) {
            LogoutConfirmationDialog(
                onConfirm = {
                    providerLogout?.invoke()
                    showLogoutConfirmation = false
                },
                onCancel = { showLogoutConfirmation = false },
            )
        }

        if (showDeleteVideosConfirmation) {
            DeleteConfirmationDialog(
                selectedVideos = selectionManager.selectedVideos,
                selectedFolders = selectionManager.selectedFolders,
                onConfirm = {
                    onEvent(MediaPickerUiEvent.DeleteVideos(selectionManager.allSelectedVideos.map { it.uriString }))
                    selectionManager.exitSelectionMode()
                    showDeleteVideosConfirmation = false
                },
                onCancel = { showDeleteVideosConfirmation = false },
            )
        }
    } // CompositionLocalProvider
}

@Composable
private fun LogoutConfirmationDialog(
    modifier: Modifier = Modifier,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    NextDialog(
        onDismissRequest = onCancel,
        title = {
            Text(
                text = stringResource(R.string.logout_confirmation_title),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = modifier,
            ) {
                Text(text = stringResource(R.string.logout))
            }
        },
        dismissButton = { CancelButton(onClick = onCancel) },
        modifier = modifier,
        content = {
            Text(
                text = stringResource(R.string.logout_confirmation_message),
                style = MaterialTheme.typography.titleSmall,
            )
        },
    )
}

@Composable
private fun DeleteConfirmationDialog(
    modifier: Modifier = Modifier,
    selectedVideos: Set<SelectedVideo>,
    selectedFolders: Set<SelectedFolder>,
    onConfirm: () -> Unit,
    onCancel: () -> Unit,
) {
    NextDialog(
        onDismissRequest = onCancel,
        title = {
            Text(
                text = when {
                    selectedVideos.isEmpty() -> when (selectedFolders.size) {
                        1 -> stringResource(R.string.delete_one_folder)
                        else -> stringResource(R.string.delete_folders, selectedFolders.size)
                    }

                    selectedFolders.isEmpty() -> when (selectedVideos.size) {
                        1 -> stringResource(R.string.delete_one_video)
                        else -> stringResource(R.string.delete_videos, selectedVideos.size)
                    }

                    else -> stringResource(R.string.delete_items, selectedFolders.size + selectedVideos.size)
                },
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                modifier = modifier,
            ) {
                Text(text = stringResource(R.string.delete))
            }
        },
        dismissButton = { CancelButton(onClick = onCancel) },
        modifier = modifier,
        content = {
            Text(
                text = if ((selectedFolders.size + selectedVideos.size) == 1) {
                    stringResource(R.string.delete_item_info)
                } else {
                    stringResource(R.string.delete_items_info)
                },
                style = MaterialTheme.typography.titleSmall,
            )
        },
    )
}

@Composable
private fun NetworkUrlDialog(
    onDismiss: () -> Unit,
    onDone: (String) -> Unit,
) {
    var url by rememberSaveable { mutableStateOf("") }
    NextDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.network_stream)) },
        content = {
            Text(text = stringResource(R.string.enter_a_network_url))
            Spacer(modifier = Modifier.height(10.dp))
            OutlinedTextField(
                value = url,
                onValueChange = { url = it },
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text(text = stringResource(R.string.example_url)) },
            )
        },
        confirmButton = {
            DoneButton(
                enabled = url.isNotBlank(),
                onClick = { onDone(url) },
            )
        },
        dismissButton = { CancelButton(onClick = onDismiss) },
    )
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun SelectionActionsSheet(
    modifier: Modifier = Modifier,
    show: Boolean,
    showRenameAction: Boolean,
    showInfoAction: Boolean,
    onPlayAction: () -> Unit,
    onRenameAction: () -> Unit,
    onShareAction: () -> Unit,
    onInfoAction: () -> Unit,
    onDeleteAction: () -> Unit,
) {
    AnimatedVisibility(
        modifier = modifier.padding(
            start = WindowInsets.displayCutout.asPaddingValues()
                .calculateStartPadding(LocalLayoutDirection.current),
        ),
        visible = show,
        enter = slideInVertically { it },
        exit = slideOutVertically { it },
    ) {
        val shape = MaterialTheme.shapes.largeIncreased.copy(
            bottomStart = ZeroCornerSize,
            bottomEnd = ZeroCornerSize,
        )
        Column(modifier = Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier
                    .align(Alignment.CenterHorizontally)
                    .fillMaxWidth()
                    .background(
                        color = MaterialTheme.colorScheme.mediaFloating,
                        shape = shape,
                    )
                    .clip(shape)
                    .horizontalScroll(rememberScrollState())
                    .navigationBarsPadding()
                    .padding(
                        horizontal = 8.dp,
                        vertical = 12.dp,
                    ),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceEvenly,
            ) {
                SelectionAction(
                    imageVector = NextIcons.Play,
                    title = stringResource(R.string.play),
                    onClick = onPlayAction,
                )
                if (showRenameAction) {
                    SelectionAction(
                        imageVector = NextIcons.Edit,
                        title = stringResource(R.string.rename),
                        onClick = onRenameAction,
                    )
                }
                SelectionAction(
                    imageVector = NextIcons.Share,
                    title = stringResource(R.string.share),
                    onClick = onShareAction,
                )
                if (showInfoAction) {
                    SelectionAction(
                        imageVector = NextIcons.Info,
                        title = stringResource(id = R.string.info),
                        onClick = onInfoAction,
                    )
                }
                SelectionAction(
                    imageVector = NextIcons.Delete,
                    title = stringResource(id = R.string.delete),
                    onClick = onDeleteAction,
                )
            }
        }
    }
}

@Composable
private fun SelectionAction(
    imageVector: ImageVector,
    title: String,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .defaultMinSize(
                minWidth = 75.dp,
                minHeight = 64.dp,
            )
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(
                horizontal = 16.dp,
                vertical = 8.dp,
            ),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Icon(
            imageVector = imageVector,
            contentDescription = title,
            modifier = Modifier.size(24.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(modifier = Modifier.size(4.dp))
        Text(
            text = title,
            modifier = Modifier,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@PreviewScreenSizes
@PreviewLightDark
@Composable
private fun MediaPickerScreenPreview(
    @PreviewParameter(VideoPickerPreviewParameterProvider::class)
    videos: List<Video>,
) {
    NextPlayerTheme {
        MediaPickerScreen(
            uiState = MediaPickerUiState(
                folderName = null,
                mediaDataState = DataState.Success(
                    value = Folder(
                        name = "Root Folder",
                        path = "/root",
                        dateModified = System.currentTimeMillis(),
                        folderList = listOf(
                            Folder(name = "Folder 1", path = "/root/folder1", dateModified = System.currentTimeMillis()),
                            Folder(name = "Folder 2", path = "/root/folder2", dateModified = System.currentTimeMillis()),
                        ),
                        mediaList = videos,
                    ),
                ),
                preferences = ApplicationPreferences().copy(
                    mediaViewMode = MediaViewMode.FOLDER_TREE,
                    mediaLayoutMode = MediaLayoutMode.GRID,
                ),
            ),
        )
    }
}

@Preview
@Composable
private fun ButtonPreview() {
    Surface {
        TextIconToggleButton(
            text = "Title",
            icon = NextIcons.Title,
            onClick = {},
        )
    }
}

@DayNightPreview
@Composable
private fun MediaPickerNoVideosFoundPreview() {
    NextPlayerTheme {
        Surface {
            MediaPickerScreen(
                uiState = MediaPickerUiState(
                    folderName = null,
                    mediaDataState = DataState.Success(null),
                    preferences = ApplicationPreferences(),
                ),
            )
        }
    }
}

@Composable
private fun FloatingBottomBar(
    selectedTab: Int,
    onTabSelected: (Int) -> Unit,
    backdrop: LayerBackdrop?,
    navStyle: NavStyle,
    surfaceStyle: SurfaceStyle,
    visibleTabs: List<Int> = listOf(0, 1, 2),
    isCollapsed: Boolean = false,
    onExpand: () -> Unit = {},
) {
    val tabs = buildList {
        if (0 in visibleTabs) {
            add(
                NavBarItem(
                    key = 0,
                    label = stringResource(R.string.videos),
                    icon = NextIcons.VideoOutline,
                    selectedIcon = NextIcons.Video,
                ),
            )
        }
        if (1 in visibleTabs) {
            add(
                NavBarItem(
                    key = 1,
                    label = stringResource(R.string.browse),
                    icon = NextIcons.FolderOutline,
                    selectedIcon = NextIcons.Folder,
                ),
            )
        }
        if (2 in visibleTabs) {
            add(
                NavBarItem(
                    key = 2,
                    label = stringResource(R.string.history),
                    icon = NextIcons.HistoryOutline,
                    selectedIcon = NextIcons.History,
                ),
            )
        }
        if (3 in visibleTabs) {
            add(
                NavBarItem(
                    key = 3,
                    label = stringResource(R.string.audiobook),
                    icon = NextIcons.AudioOutline,
                    selectedIcon = NextIcons.Audio,
                ),
            )
        }
    }
    if (tabs.isEmpty()) return
    val preferences = LocalMediaPreferences.current

    // 通栏：贴底通宽，图标在上标签在下，选中态是固定 64×32 指示胶囊
    if (navStyle == NavStyle.FULL_BAR) {
        FullWidthNavBar(
            items = tabs,
            selectedKey = selectedTab,
            onSelect = onTabSelected,
        )
        return
    }

    // 悬浮舱：上滑时优雅缓动收缩为底部同高度最左侧单个胶囊，点击单胶囊流畅弹回完整 4 项底栏
    val collapseProgress by animateFloatAsState(
        targetValue = if (isCollapsed) 1f else 0f,
        animationSpec = spring(dampingRatio = 0.88f, stiffness = 170f),
        label = "floating-nav-collapse",
    )
    val activeTab = tabs.firstOrNull { it.key == selectedTab } ?: tabs.first()
    val expandedAlpha = (1f - collapseProgress * 1.35f).coerceIn(0f, 1f)
    val collapsedAlpha = ((collapseProgress - 0.25f) / 0.75f).coerceIn(0f, 1f)

    BoxWithConstraints(
        modifier = Modifier
            .fillMaxWidth()
            .navigationBarsPadding()
            .padding(horizontal = 12.dp, vertical = 12.dp),
        contentAlignment = Alignment.CenterStart,
    ) {
        val expandedWidth = maxWidth
        val collapsedWidth = 78.dp
        val animatedWidth = lerp(expandedWidth, collapsedWidth, collapseProgress)
        val glassBackdrop = LocalMediaBackdrop.current
        val useGlassDock = glassBackdrop != null && android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU
        val navGlassConfig = com.fluxplayer.app.core.ui.navbar.NavGlassConfig(
            navbarEnabled = backdrop != null,
            blurDp = preferences.glassBlurDp,
            distortionDp = preferences.glassDistortionDp,
            translucency = preferences.glassTranslucency,
            dispersion = preferences.glassDispersion,
        )

        Box(
            modifier = Modifier
                .width(animatedWidth)
                .height(64.dp),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (expandedAlpha > 0.01f) {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .graphicsLayer {
                            alpha = expandedAlpha
                            scaleX = 0.94f + 0.06f * expandedAlpha
                            scaleY = 0.97f + 0.03f * expandedAlpha
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    if (useGlassDock) {
                        com.fluxplayer.app.core.ui.navbar.FloatingNavBar(
                            modifier = Modifier.fillMaxWidth(),
                            backdrop = glassBackdrop,
                            axis = com.fluxplayer.app.core.ui.navbar.NavAxis.Horizontal,
                            selectedTabIndex = { tabs.indexOfFirst { it.key == selectedTab }.coerceAtLeast(0) },
                            onTabSelected = { index -> tabs.getOrNull(index)?.let { onTabSelected(it.key) } },
                            tabs = tabs.map { com.fluxplayer.app.core.ui.navbar.GlassTabItem(it.icon, it.selectedIcon, it.label) },
                            config = navGlassConfig,
                        )
                    } else {
                        CapsuleDockBar(
                            items = tabs,
                            selectedKey = selectedTab,
                            onSelect = onTabSelected,
                            containerColor = FluxTheme.colorScheme.surfaceContainerHigh,
                            shadowElevation = 0.dp,
                        )
                    }
                }
            }

            if (collapsedAlpha > 0.01f) {
                com.fluxplayer.app.core.ui.navbar.CollapsedGlassNavCapsule(
                    tab = com.fluxplayer.app.core.ui.navbar.GlassTabItem(
                        icon = activeTab.icon,
                        selectedIcon = activeTab.selectedIcon,
                        label = activeTab.label,
                    ),
                    backdrop = glassBackdrop.takeIf { useGlassDock },
                    config = navGlassConfig,
                    onClick = onExpand,
                    modifier = Modifier
                        .width(collapsedWidth)
                        .height(60.dp)
                        .graphicsLayer {
                            alpha = collapsedAlpha
                            val s = 0.88f + 0.12f * collapsedAlpha
                            scaleX = s
                            scaleY = s
                            translationX = (1f - collapsedAlpha) * 12.dp.toPx()
                            transformOrigin = TransformOrigin(0f, 0.5f)
                        },
                )
            }
        }
    }
}

@DayNightPreview
@Composable
private fun MediaPickerLoadingPreview() {
    NextPlayerTheme {
        Surface {
            MediaPickerScreen(
                uiState = MediaPickerUiState(
                    folderName = null,
                    mediaDataState = DataState.Loading,
                    preferences = ApplicationPreferences(),
                ),
            )
        }
    }
}
