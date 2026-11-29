package com.fluxplayer.app

import android.app.Application
import coil3.ImageLoader
import coil3.PlatformContext
import coil3.SingletonImageLoader
import com.fluxplayer.app.core.common.di.ApplicationScope
import com.fluxplayer.app.core.data.backup.AutoBackupHelper
import com.fluxplayer.app.core.data.cloud189.C189AuthProvider
import com.fluxplayer.app.core.data.cloud189.C189SessionKeeper
import com.fluxplayer.app.core.data.openlist.OpenListManager
import com.fluxplayer.app.core.data.openlist.OpenListManagerProvider
import com.fluxplayer.app.core.data.openlist.OpenListService
import com.fluxplayer.app.core.data.repository.MediaRepository
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import com.fluxplayer.app.core.tingshu.ListeningAudioPreferencesProvider
import com.fluxplayer.app.crash.CrashActivity
import com.fluxplayer.app.crash.GlobalExceptionHandler
import dagger.Lazy
import dagger.hilt.android.HiltAndroidApp
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

@HiltAndroidApp
class NextPlayerApplication : Application(), SingletonImageLoader.Factory, ListeningAudioPreferencesProvider {

    override val listeningRequireAudioFocus: Flow<Boolean>
        get() = preferencesRepository.get().persistedPlayerPreferences.map { it.requireAudioFocus }

    override val listeningPauseOnHeadsetDisconnect: Flow<Boolean>
        get() = preferencesRepository.get().persistedPlayerPreferences.map { it.pauseOnHeadsetDisconnect }

    @Inject
    lateinit var preferencesRepository: Lazy<PreferencesRepository>

    @Inject
    lateinit var imageLoader: Lazy<ImageLoader>

    @Inject
    @ApplicationScope
    lateinit var applicationScope: CoroutineScope

    @Inject
    lateinit var autoBackupHelper: Lazy<AutoBackupHelper>

    @Inject
    lateinit var mediaRepository: Lazy<MediaRepository>

    @Inject
    lateinit var mcpExecutor: Lazy<com.fluxplayer.app.mcp.AppMcpExecutor>

    lateinit var openListManager: OpenListManager
        private set

    override fun onCreate() {
        super.onCreate()
        com.fluxplayer.app.core.mcp.McpServerManager.configure({ mcpExecutor.get() }, this)

        // OpenList 管理器初始化（延迟加载配置与自动启动到后台线程，避免阻塞冷启动主线程）
        openListManager = OpenListManager(this, applicationScope)
        OpenListManagerProvider.init(openListManager)

        registerActivityLifecycleCallbacks(C189SessionKeeper(applicationScope))
        applicationScope.launch(Dispatchers.IO) {
            C189AuthProvider.initialize(this@NextPlayerApplication)
            if (openListManager.getAutoStart()) {
                OpenListService.start(this@NextPlayerApplication)
            }
        }

        Thread.setDefaultUncaughtExceptionHandler(GlobalExceptionHandler(applicationContext, CrashActivity::class.java))

        // 预热听书仓库（书源元数据、JAR/JDR 装载与最近收听历史），避免首次切到听书页才开始初始化
        applicationScope.launch(Dispatchers.IO) {
            com.fluxplayer.app.core.tingshu.TingshuRepository.get(this@NextPlayerApplication)
        }

        // 「打开应用后备份一次」错峰 3 秒执行，避免与首帧渲染和媒体库同步争抢 IO
        applicationScope.launch(Dispatchers.IO) {
            delay(3_000L)
            autoBackupHelper.get().performAutoBackup(onLaunch = true)
        }

        // 清理超过 30 天未播放的 media_state 记录（低优先级，延后 5 秒执行）
        applicationScope.launch(Dispatchers.IO) {
            delay(5_000L)
            val thirtyDaysMs = 30L * 24 * 60 * 60 * 1000
            mediaRepository.get().deleteStaleState(System.currentTimeMillis() - thirtyDaysMs)
        }
    }

    override fun newImageLoader(context: PlatformContext): ImageLoader = imageLoader.get()
}
