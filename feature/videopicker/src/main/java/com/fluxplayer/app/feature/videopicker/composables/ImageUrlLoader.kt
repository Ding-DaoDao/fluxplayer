package com.fluxplayer.app.feature.videopicker.composables

import androidx.compose.runtime.mutableStateMapOf
import com.fluxplayer.app.core.model.WebDavResource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch

/** 预加载和当前页共用状态，失败必须可见，取消后必须释放加载标记。 */
internal class ImageUrlLoader(
    private val scope: CoroutineScope,
    private val resolve: suspend (WebDavResource) -> Pair<String, Map<String, String>>?,
) {
    private val revisions = mutableMapOf<String, Long>()
    private var nextRevision = 0L
    fun revision(item: WebDavResource): Long = revisions[item.path] ?: 0L

    val urls = mutableStateMapOf<String, Pair<String, Map<String, String>>>()
    val loading = mutableStateMapOf<String, Boolean>()
    val errors = mutableStateMapOf<String, Boolean>()

    /** 图片传输或解码失败也进入重试态；旧地址的迟到错误不能清除新结果。 */
    fun imageFailed(item: WebDavResource, expected: Pair<String, Map<String, String>>, revision: Long) {
        if (revisions[item.path] != revision || urls[item.path] != expected) return
        urls.remove(item.path)
        errors[item.path] = true
    }

    fun load(item: WebDavResource, retry: Boolean = false) {
        if (urls.containsKey(item.path) || loading[item.path] == true || !retry && errors[item.path] == true) return
        revisions[item.path] = ++nextRevision
        loading[item.path] = true
        errors.remove(item.path)
        scope.launch {
            try {
                val result = resolve(item)
                ensureActive()
                if (result == null) errors[item.path] = true else urls[item.path] = result
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: Exception) {
                errors[item.path] = true
            } finally {
                loading.remove(item.path)
            }
        }
    }
}
