package com.fluxplayer.app.feature.videopicker.quark

import android.app.Application
import com.fluxplayer.app.core.data.cloud.CloudUriResolver
import com.fluxplayer.app.core.data.repository.CloudDownloadRepository
import com.fluxplayer.app.core.data.repository.PlaybackHistoryRepository
import com.fluxplayer.app.core.data.repository.PreferencesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject

/**
 * UC 网盘浏览器。
 *
 * 来源在构造时固定为 `uc`，自带客户端、偏好文件（`uc`）与播放鉴权；
 * 与 [QuarkBrowserViewModel] 不共享任何可变状态。
 */
@HiltViewModel
class UcBrowserViewModel @Inject constructor(
    application: Application,
    preferencesRepository: PreferencesRepository,
    cloudUriResolver: CloudUriResolver,
    playbackHistoryRepository: PlaybackHistoryRepository,
    cloudDownloadRepository: CloudDownloadRepository,
) : QuarkLikeBrowserViewModel(
    application = application,
    provider = "uc",
    preferencesRepository = preferencesRepository,
    cloudUriResolver = cloudUriResolver,
    playbackHistoryRepository = playbackHistoryRepository,
    cloudDownloadRepository = cloudDownloadRepository,
)
