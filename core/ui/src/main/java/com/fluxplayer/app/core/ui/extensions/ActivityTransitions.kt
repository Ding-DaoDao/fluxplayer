package com.fluxplayer.app.core.ui.extensions

import android.app.Activity
import android.os.Build
import com.fluxplayer.app.core.ui.R

/**
 * 为听书全屏播放页注册柔和的底部上滑展开 / 下滑收起转场，
 * 同时兼容 Android 14+ 的 [Activity.overrideActivityTransition] 与旧版 [Activity.overridePendingTransition]。
 */
fun Activity.applyAudioPlayerOpenTransition() {
    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        overrideActivityTransition(
            Activity.OVERRIDE_TRANSITION_OPEN,
            R.anim.audio_player_enter,
            R.anim.audio_player_bg_exit,
        )
        overrideActivityTransition(
            Activity.OVERRIDE_TRANSITION_CLOSE,
            R.anim.audio_player_bg_enter,
            R.anim.audio_player_exit,
        )
    } else {
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.audio_player_enter, R.anim.audio_player_bg_exit)
    }
}

fun Activity.applyAudioPlayerCloseTransition() {
    if (Build.VERSION.SDK_INT < Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
        @Suppress("DEPRECATION")
        overridePendingTransition(R.anim.audio_player_bg_enter, R.anim.audio_player_exit)
    }
}
