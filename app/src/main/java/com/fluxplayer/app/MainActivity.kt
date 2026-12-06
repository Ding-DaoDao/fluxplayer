package com.fluxplayer.app

import android.Manifest
import android.content.Intent
import android.graphics.Color
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Environment
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.animation.AnimatedContentTransitionScope
import androidx.compose.animation.EnterTransition
import androidx.compose.animation.ExitTransition
import androidx.compose.animation.core.spring
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.IntOffset
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.rememberNavController
import com.fluxplayer.app.core.common.di.ApplicationScope
import com.fluxplayer.app.core.common.storagePermission
import com.fluxplayer.app.core.data.backup.AutoBackupHelper
import com.fluxplayer.app.core.data.backup.BackupManager
import com.fluxplayer.app.core.media.services.MediaService
import com.fluxplayer.app.core.media.sync.MediaSynchronizer
import com.fluxplayer.app.core.model.AccentPreset
import com.fluxplayer.app.core.model.BackupWebDavConfig
import com.fluxplayer.app.core.model.SurfaceStyle
import com.fluxplayer.app.core.model.ThemeConfig
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.components.MediaAlertDialog as AlertDialog
import com.fluxplayer.app.core.ui.theme.NextPlayerTheme
import com.fluxplayer.app.core.ui.theme.mediaPage
import com.fluxplayer.app.navigation.MediaRootRoute
import com.fluxplayer.app.navigation.mediaNavGraph
import com.fluxplayer.app.navigation.settingsNavGraph
import com.fluxplayer.app.settings.screens.backup.BackupViewModel
import com.fluxplayer.app.settings.screens.backup.RemoteRestoreDialog
import com.google.accompanist.permissions.ExperimentalPermissionsApi
import com.google.accompanist.permissions.isGranted
import com.google.accompanist.permissions.rememberMultiplePermissionsState
import dagger.Lazy
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var synchronizer: Lazy<MediaSynchronizer>

    @Inject
    lateinit var mediaService: MediaService

    @Inject
    lateinit var autoBackupHelper: Lazy<AutoBackupHelper>

    @Inject
    lateinit var backupManager: Lazy<BackupManager>

    @Inject
    @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    private val viewModel: MainViewModel by viewModels()

    /** 应用内直接恢复用的备份视图模型，避免为了看远端列表跳去设置页。 */
    private val backupRestoreViewModel: BackupViewModel by viewModels()

    /** 应用回到前台时重新检测远程备份，至少间隔一段时间，避免频繁请求 WebDAV。 */
    private val backupCheckMinIntervalMs = 30 * 60 * 1000L
    // 初始为 0，保证冷启动进入前台时一定会检测一次远端新备份；
    // 之后同一进程内最多每 backupCheckMinIntervalMs 检测一次，避免频繁请求。
    private var lastBackupCheckAt = 0L

    @OptIn(ExperimentalPermissionsApi::class)
    override fun onCreate(savedInstanceState: Bundle?) {
        val splashScreen = installSplashScreen()
        super.onCreate(savedInstanceState)
        mediaService.initialize(this@MainActivity)

        var uiState: MainActivityUiState by mutableStateOf(MainActivityUiState.Loading)

        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.uiState.collect { state ->
                    uiState = state
                }
            }
        }

        splashScreen.setKeepOnScreenCondition {
            when (uiState) {
                MainActivityUiState.Loading -> true
                is MainActivityUiState.Success -> false
            }
        }

        setContent {
            val shouldUseDarkTheme = shouldUseDarkTheme(uiState = uiState)

            LaunchedEffect(shouldUseDarkTheme) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(
                        lightScrim = Color.TRANSPARENT,
                        darkScrim = Color.TRANSPARENT,
                        detectDarkMode = { shouldUseDarkTheme },
                    ),
                    navigationBarStyle = SystemBarStyle.auto(
                        lightScrim = Color.TRANSPARENT,
                        darkScrim = Color.TRANSPARENT,
                        detectDarkMode = { shouldUseDarkTheme },
                    ),
                )
            }

            val hideStatusBar = (uiState as? MainActivityUiState.Success)?.preferences?.hideStatusBar == true
            fun applyStatusBarVisibility() {
                val controller = WindowInsetsControllerCompat(window, window.decorView)
                controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                if (hideStatusBar) controller.hide(WindowInsetsCompat.Type.statusBars()) else controller.show(WindowInsetsCompat.Type.statusBars())
            }
            LaunchedEffect(hideStatusBar, shouldUseDarkTheme) { applyStatusBarVisibility() }
            LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { applyStatusBarVisibility() }

            NextPlayerTheme(
                mediaShell = true,
                preferences = (uiState as? MainActivityUiState.Success)?.preferences,
                darkTheme = shouldUseDarkTheme,
                highContrastDarkTheme = shouldUseHighContrastDarkTheme(uiState = uiState),
                accentPreset = shouldUseAccentPreset(uiState = uiState),
                surfaceStyle = shouldUseSurfaceStyle(uiState = uiState),
            ) {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.mediaPage,
                ) {
                    val permissionsToRequest = remember {
                        buildList {
                            add(storagePermission)
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                add(Manifest.permission.POST_NOTIFICATIONS)
                            }
                        }
                    }
                    val permissionsState = rememberMultiplePermissionsState(permissions = permissionsToRequest)

                    // 仅首次进入时自动请求，避免永久拒绝后每次回到前台都重复弹系统权限框
                    var hasRequestedPermissions by rememberSaveable { mutableStateOf(false) }

                    LifecycleEventEffect(event = Lifecycle.Event.ON_START) {
                        if (!permissionsState.allPermissionsGranted && !hasRequestedPermissions) {
                            hasRequestedPermissions = true
                            permissionsState.launchMultiplePermissionRequest()
                        }
                    }

                    val storageGranted = permissionsState.permissions.firstOrNull {
                        it.permission == storagePermission
                    }?.status?.isGranted ?: false

                    LaunchedEffect(storageGranted) {
                        if (storageGranted) {
                            synchronizer.get().startSync()
                        }
                    }

                    // MANAGE_EXTERNAL_STORAGE 引导（Android 11+）
                    val promptPrefs = remember { getSharedPreferences(PREFS_APP_PROMPTS, MODE_PRIVATE) }
                    var showManageStorageDialog by rememberSaveable { mutableStateOf(false) }
                    var hasDismissedManageStorage by rememberSaveable {
                        mutableStateOf(promptPrefs.getBoolean(KEY_MANAGE_STORAGE_DISMISSED, false))
                    }

                    LaunchedEffect(storageGranted) {
                        if (storageGranted &&
                            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R &&
                            !Environment.isExternalStorageManager() &&
                            !hasDismissedManageStorage
                        ) {
                            showManageStorageDialog = true
                            hasDismissedManageStorage = true
                        }
                    }

                    val manageStorageLauncher = rememberLauncherForActivityResult(
                        ActivityResultContracts.StartActivityForResult(),
                    ) {
                        // 返回后无需额外处理
                    }

                    if (showManageStorageDialog) {
                        AlertDialog(
                            onDismissRequest = {
                                showManageStorageDialog = false
                                promptPrefs.edit().putBoolean(KEY_MANAGE_STORAGE_DISMISSED, true).apply()
                            },
                            title = { Text("需要所有文件访问权限") },
                            text = { Text("Flux Player 需要「所有文件访问」权限才能完整浏览和管理您的视频文件。请在接下来的设置页面中开启此权限。") },
                            confirmButton = {
                                TextButton(onClick = {
                                    showManageStorageDialog = false
                                    val appIntent = Intent(
                                        Settings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                                        Uri.parse("package:$packageName"),
                                    )
                                    try {
                                        manageStorageLauncher.launch(appIntent)
                                    } catch (_: Exception) {
                                        manageStorageLauncher.launch(
                                            Intent(Settings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION),
                                        )
                                    }
                                }) { Text("去开启") }
                            },
                            dismissButton = {
                                TextButton(onClick = {
                                    showManageStorageDialog = false
                                    promptPrefs.edit().putBoolean(KEY_MANAGE_STORAGE_DISMISSED, true).apply()
                                }) { Text("稍后再说") }
                            },
                        )
                    }

                    val mainNavController = rememberNavController()

                    // 参考 FlClash / iOS Push/Pop：纯水平临界阻尼弹簧 + 底层 0.301W 视差，无多余缩放和淡入淡出。
                    val springOffset = spring<IntOffset>(dampingRatio = 1f, stiffness = 440f)

                    val animateNavigation = (uiState as? MainActivityUiState.Success)?.preferences?.navAnimationsEnabled != false
                    NavHost(
                        navController = mainNavController,
                        startDestination = MediaRootRoute,
                        enterTransition = {
                            if (!animateNavigation) {
                                EnterTransition.None
                            } else {
                                slideIntoContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Start,
                                    animationSpec = springOffset,
                                )
                            }
                        },
                        exitTransition = {
                            if (!animateNavigation) {
                                ExitTransition.None
                            } else {
                                slideOutOfContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.Start,
                                    animationSpec = springOffset,
                                    targetOffset = { fullOffset -> (fullOffset * 0.301f).toInt() },
                                )
                            }
                        },
                        popEnterTransition = {
                            if (!animateNavigation) {
                                EnterTransition.None
                            } else {
                                slideIntoContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                                    animationSpec = springOffset,
                                    initialOffset = { fullOffset -> (fullOffset * 0.301f).toInt() },
                                )
                            }
                        },
                        popExitTransition = {
                            if (!animateNavigation) {
                                ExitTransition.None
                            } else {
                                slideOutOfContainer(
                                    towards = AnimatedContentTransitionScope.SlideDirection.End,
                                    animationSpec = springOffset,
                                )
                            }
                        },
                    ) {
                        mediaNavGraph(
                            context = this@MainActivity,
                            navController = mainNavController,
                        )
                        settingsNavGraph(navController = mainNavController)
                    }

                    // 启动时如果检测到 WebDAV 上有新备份，在应用内直接提示，而不是等用户进入设置页。
                    val backupConfigFlow = remember {
                        flow {
                            emitAll(withContext(Dispatchers.IO) { backupManager.get() }.backupConfig)
                        }
                    }
                    val backupConfig by backupConfigFlow.collectAsStateWithLifecycle(initialValue = BackupWebDavConfig())
                    var showNewBackupDialog by rememberSaveable { mutableStateOf(false) }
                    var showRemoteRestore by rememberSaveable { mutableStateOf(false) }
                    val backupDialogScope = rememberCoroutineScope()
                    LaunchedEffect(backupConfig.hasPendingNewBackup) {
                        if (backupConfig.hasPendingNewBackup) showNewBackupDialog = true
                    }
                    if (showNewBackupDialog) {
                        val newBackupText = remember(backupConfig.lastSeenRemoteBackup, backupConfig.lastSeenRemoteBackupAt) {
                            val meta = BackupWebDavConfig.parseBackupFileName(backupConfig.lastSeenRemoteBackup)
                            val timeMillis = meta.timestampMillis ?: backupConfig.lastSeenRemoteBackupAt.takeIf { it > 0L }
                            val timeText = timeMillis?.let {
                                java.text.SimpleDateFormat("MM-dd HH:mm", java.util.Locale.getDefault()).format(java.util.Date(it))
                            }
                            when {
                                !meta.deviceName.isNullOrBlank() && timeText != null ->
                                    "发现来自「${meta.deviceName}」的新备份（$timeText）。是否要从其中恢复？"
                                !meta.deviceName.isNullOrBlank() ->
                                    "发现来自「${meta.deviceName}」的新备份。是否要从其中恢复？"
                                timeText != null ->
                                    "服务器上发现了新的备份文件（$timeText）。是否要从其中恢复？"
                                else -> null
                            }
                        } ?: stringResource(R.string.backup_new_available_message)
                        AlertDialog(
                            onDismissRequest = {
                                showNewBackupDialog = false
                                backupDialogScope.launch(Dispatchers.IO) { backupManager.get().dismissPendingNewBackup() }
                            },
                            title = { Text(stringResource(R.string.backup_new_available_title)) },
                            text = { Text(newBackupText) },
                            confirmButton = {
                                TextButton(onClick = {
                                    showNewBackupDialog = false
                                    backupDialogScope.launch(Dispatchers.IO) { backupManager.get().dismissPendingNewBackup() }
                                    // 就地弹出远端备份列表，不跳转任何页面。
                                    showRemoteRestore = true
                                }) { Text(stringResource(R.string.backup_remote_files)) }
                            },
                            dismissButton = {
                                TextButton(onClick = {
                                    showNewBackupDialog = false
                                    backupDialogScope.launch(Dispatchers.IO) { backupManager.get().dismissPendingNewBackup() }
                                }) { Text(stringResource(R.string.cancel)) }
                            },
                        )
                    }
                    if (showRemoteRestore) {
                        RemoteRestoreDialog(
                            viewModel = backupRestoreViewModel,
                            onFinished = { showRemoteRestore = false },
                        )
                    }
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        val now = System.currentTimeMillis()
        if (now - lastBackupCheckAt < backupCheckMinIntervalMs) return
        lastBackupCheckAt = now
        lifecycleScope.launch(Dispatchers.IO) {
            autoBackupHelper.get().checkNewBackupAvailable()
        }
    }

    override fun onStop() {
        super.onStop()
        applicationScope.launch(Dispatchers.IO) {
            autoBackupHelper.get().performAutoBackup(onLaunch = false)
        }
    }

    companion object {
        private const val PREFS_APP_PROMPTS = "app_prompts"
        private const val KEY_MANAGE_STORAGE_DISMISSED = "manage_storage_prompt_dismissed"
    }
}

/**
 * Returns `true` if dark theme should be used, as a function of the [uiState] and the
 * current system context.
 */
@Composable
fun shouldUseDarkTheme(
    uiState: MainActivityUiState,
): Boolean = when (uiState) {
    MainActivityUiState.Loading -> isSystemInDarkTheme()
    is MainActivityUiState.Success -> when (uiState.preferences.themeConfig) {
        ThemeConfig.SYSTEM -> isSystemInDarkTheme()
        ThemeConfig.OFF -> false
        ThemeConfig.ON -> true
    }
}

@Composable
fun shouldUseHighContrastDarkTheme(
    uiState: MainActivityUiState,
): Boolean = when (uiState) {
    MainActivityUiState.Loading -> false
    is MainActivityUiState.Success -> uiState.preferences.useHighContrastDarkTheme
}

@Composable
fun shouldUseAccentPreset(
    uiState: MainActivityUiState,
): AccentPreset = when (uiState) {
    MainActivityUiState.Loading -> AccentPreset.Default
    is MainActivityUiState.Success -> uiState.preferences.accentPreset
}

fun shouldUseSurfaceStyle(
    uiState: MainActivityUiState,
): SurfaceStyle = when (uiState) {
    MainActivityUiState.Loading -> SurfaceStyle.Default
    is MainActivityUiState.Success -> uiState.preferences.surfaceStyle
}
