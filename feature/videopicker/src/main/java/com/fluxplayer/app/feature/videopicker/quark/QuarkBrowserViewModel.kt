package com.fluxplayer.app.feature.videopicker.quark

import android.app.Application
import com.fluxplayer.app.core.data.cloud.CloudUriResolver
import com.fluxplayer.app.core.data.repository.CloudDownloadRepository
import com.fluxplayer.app.core.data.repository.PlaybackHistoryRepository
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/**
 * 夸克网盘浏览器。
 *
 * 来源在构造时固定为 `quark`，自带客户端、偏好文件（`quark`）与播放鉴权；
 * 与 [UcBrowserViewModel] 不共享任何可变状态。
 */
@HiltViewModel
class QuarkBrowserViewModel @Inject constructor(
    application: Application,
    preferencesRepository: PreferencesRepository,
    cloudUriResolver: CloudUriResolver,
    playbackHistoryRepository: PlaybackHistoryRepository,
    cloudDownloadRepository: CloudDownloadRepository,
) : QuarkLikeBrowserViewModel(
    application = application,
    provider = "quark",
    preferencesRepository = preferencesRepository,
    cloudUriResolver = cloudUriResolver,
    playbackHistoryRepository = playbackHistoryRepository,
    cloudDownloadRepository = cloudDownloadRepository,
)
