package com.fluxplayer.app.core.data.cache

import java.util.concurrent.atomic.AtomicLong
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** 文件提交、数据库引用和清理共用一道门，清理前已开始的提取不能重新提交。 */
@Singleton
class ThumbnailCacheAccess @Inject constructor() {
    private val mutex = Mutex()
    private val revision = AtomicLong()
    val generation: Long get() = revision.get()

    suspend fun <T> locked(action: suspend () -> T): T = mutex.withLock { action() }

    suspend fun <T> ifCurrent(generation: Long, action: suspend () -> T): T? = locked {
        if (generation == revision.get()) action() else null
    }

    suspend fun clear(action: suspend () -> Unit) = locked {
        revision.incrementAndGet()
        action()
    }
}
