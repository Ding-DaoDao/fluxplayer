package com.fluxplayer.app.core.data.cloud

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * 列表读被服务端限流。
 *
 * [retryAfterMs] 来自响应头 `Retry-After`，服务端没给时为 `null`。
 * 只有列表读会抛这个异常，写操作（删除/移动/转存）保持原有的一次性行为。
 */
class CloudRateLimitException(
    val retryAfterMs: Long? = null,
    message: String = "网盘请求过于频繁，请稍后重试",
) : IllegalStateException(message)

/**
 * 正常浏览和搜索共用分页队列，避免两个目录同时翻页触发服务端限流。
 *
 * 与 wenxi 的 `_listPage` 对齐：被限流时先把间隔抬到至少 1s，再按 2s / 5s 退避
 * 重放同一页（服务端 `Retry-After` 更长时以它为准），最多重放两次。
 * 重放期间仍然占用队列，避免并发把限流放大成更长的冷却。
 */
internal class CloudListGate(
    private var intervalMs: Long,
    private val afterCompletion: Boolean = false,
    private val maxRetries: Int = 2,
    private val backoffMs: LongArray = DEFAULT_BACKOFF,
) {
    private val mutex = Mutex()
    private var nextAt = 0L

    suspend fun <T> run(read: suspend () -> T): T = mutex.withLock { execute(read) }

    private suspend fun <T> execute(read: suspend () -> T): T {
        var attempt = 0
        while (true) {
            val remaining = nextAt - System.nanoTime() / 1_000_000
            if (remaining > 0) delay(remaining)
            nextAt = System.nanoTime() / 1_000_000 + intervalMs
            try {
                return read()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                if (error !is CloudRateLimitException) throw error
                if (intervalMs < MIN_INTERVAL_MS) intervalMs = MIN_INTERVAL_MS
                if (attempt >= maxRetries.coerceAtMost(backoffMs.size)) throw error
                val backoff = maxOf(backoffMs[attempt], error.retryAfterMs ?: 0L)
                attempt++
                nextAt = System.nanoTime() / 1_000_000 + backoff
            } finally {
                if (afterCompletion) nextAt = maxOf(nextAt, System.nanoTime() / 1_000_000 + intervalMs)
            }
        }
    }

    private companion object {
        const val MIN_INTERVAL_MS = 1_000L

        /** 与 wenxi 一致：第 1 次重放等 2s，第 2 次等 5s。 */
        val DEFAULT_BACKOFF = longArrayOf(2_000L, 5_000L)
    }
}
