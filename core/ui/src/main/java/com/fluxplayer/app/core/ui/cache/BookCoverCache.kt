package com.fluxplayer.app.core.ui.cache

import android.content.Context
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.ImageLoader
import coil3.SingletonImageLoader
import coil3.disk.DiskCache
import coil3.memory.MemoryCache
import coil3.request.CachePolicy
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext

/** 共享听书封面缓存，与视频缩略图和书源状态独立。 */
object BookCoverCache {
    const val LIMIT_BYTES = com.fluxplayer.app.core.tingshu.ListeningCoverStore.CACHE_LIMIT_BYTES
    val capacityOptions = com.fluxplayer.app.core.tingshu.ListeningCoverStore.cacheLimits
    private val loaders = mutableMapOf<Boolean, ImageLoader>()
    private var sharedMemoryCache: MemoryCache? = null
    private var state: MutableStateFlow<Boolean>? = null

    fun capacity(context: Context) = com.fluxplayer.app.core.tingshu.ListeningCoverStore.configuredLimit(context.applicationContext)

    fun setCapacity(context: Context, bytes: Long) = com.fluxplayer.app.core.tingshu.ListeningCoverStore.setLimit(context.applicationContext, bytes)

    fun activeCapacity(context: Context): Long = disk(context).maxSize

    @Synchronized
    private fun enabledState(context: Context): MutableStateFlow<Boolean> {
        val appContext = context.applicationContext
        return state ?: MutableStateFlow(
            appContext.getSharedPreferences("book_cover_cache", Context.MODE_PRIVATE).getBoolean("enabled", true),
        ).also { state = it }
    }

    fun enabled(context: Context) = enabledState(context).asStateFlow()

    @Synchronized
    fun setEnabled(context: Context, enabled: Boolean) {
        val appContext = context.applicationContext
        appContext.getSharedPreferences("book_cover_cache", Context.MODE_PRIVATE).edit().putBoolean("enabled", enabled).apply()
        enabledState(appContext).value = enabled
    }

    @Synchronized
    private fun disk(context: Context): DiskCache = com.fluxplayer.app.core.tingshu.ListeningCoverStore.disk(context.applicationContext)

    @Synchronized
    private fun memoryCache(): MemoryCache =
        sharedMemoryCache ?: MemoryCache.Builder().maxSizeBytes(32L * 1024 * 1024).build().also { sharedMemoryCache = it }

    @Synchronized
    fun imageLoader(context: Context, enabled: Boolean = BookCoverCache.enabled(context).value): ImageLoader = loaders.getOrPut(enabled) {
        val appContext = context.applicationContext
        SingletonImageLoader.get(appContext).newBuilder()
            .diskCache(disk(appContext))
            .memoryCache(memoryCache())
            .diskCachePolicy(if (enabled) CachePolicy.ENABLED else CachePolicy.READ_ONLY)
            .build()
    }

    suspend fun size(context: Context): Long = withContext(Dispatchers.IO) { disk(context).size }

    suspend fun clear(context: Context) = withContext(Dispatchers.IO) {
        val appContext = context.applicationContext
        disk(appContext).clear()
        com.fluxplayer.app.core.tingshu.ListeningCoverStore.clearRestored(appContext)
        synchronized(this@BookCoverCache) { sharedMemoryCache?.clear() }
    }
}

@Composable
fun rememberBookCoverImageLoader(): ImageLoader {
    val appContext = LocalContext.current.applicationContext
    val enabledFlow = remember(appContext) { BookCoverCache.enabled(appContext) }
    val enabled by enabledFlow.collectAsStateWithLifecycle()
    return remember(appContext, enabled) { BookCoverCache.imageLoader(appContext, enabled) }
}
