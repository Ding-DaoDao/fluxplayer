package com.fluxplayer.app.feature.player.service

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** 按调用顺序保存播放采样，避免旧进度覆盖退出时的新进度。 */
internal class OrderedPlaybackWrites(private val scope: CoroutineScope) {
    private var previous: Job? = null

    @Synchronized
    fun launch(write: suspend () -> Unit): Job {
        val predecessor = previous
        return scope.launch {
            predecessor?.join()
            write()
        }.also { previous = it }
    }
}
