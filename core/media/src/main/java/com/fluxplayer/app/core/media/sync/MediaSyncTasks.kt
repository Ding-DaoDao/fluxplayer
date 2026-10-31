package com.fluxplayer.app.core.media.sync

import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** 同一媒体只保留一个任务，并限制不同媒体的解析并发数。 */
internal class MediaSyncTasks(
    private val scope: CoroutineScope,
    private val dispatcher: CoroutineDispatcher,
    concurrency: Int = 2,
) {
    private val jobs = mutableMapOf<String, Job>()
    private val permits = Semaphore(concurrency)

    fun launch(key: String, sync: suspend () -> Unit): Job = synchronized(jobs) {
        jobs[key]?.let { return@synchronized it }
        // 先登记再启动，避免任务先完成而遗留已完成的登记。
        val job = scope.launch(dispatcher, start = CoroutineStart.LAZY) {
            permits.withPermit { sync() }
        }
        jobs[key] = job
        job.invokeOnCompletion {
            synchronized(jobs) {
                if (jobs[key] === job) jobs.remove(key)
            }
        }
        job.start()
        job
    }
}
