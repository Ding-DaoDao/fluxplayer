package com.fluxplayer.app.feature.videopicker

/** 关闭选择器或切换目录后，即使网络请求未及时取消也不能回写旧结果。 */
internal class PickerRequestTracker {
    private var generation = 0L

    fun begin(): Long = ++generation

    /** 只接收当前上下文的创建结果，过期结果不能刷新新会话或修改加载状态。 */
    suspend fun <T : Any> awaitCurrent(ticket: Long, operation: suspend () -> T): T? {
        if (!isCurrent(ticket)) return null
        val result = operation()
        return result.takeIf { isCurrent(ticket) }
    }

    fun invalidate() {
        generation++
    }

    fun isCurrent(ticket: Long): Boolean = ticket == generation
}
