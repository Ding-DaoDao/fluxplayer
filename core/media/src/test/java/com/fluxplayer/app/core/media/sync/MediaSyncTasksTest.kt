package com.fluxplayer.app.core.media.sync

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertSame
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class MediaSyncTasksTest {
    @Test
    fun repeatedRequestsShareOneParseAndCanRetryAfterCompletion() = runTest {
        val tasks = MediaSyncTasks(this, StandardTestDispatcher(testScheduler))
        val release = CompletableDeferred<Unit>()
        var parses = 0
        val first = tasks.launch("video") {
            parses++
            release.await()
        }
        repeat(100) { assertSame(first, tasks.launch("video") { parses++ }) }
        runCurrent()
        assertEquals(1, parses)
        release.complete(Unit)
        runCurrent()
        tasks.launch("video") { parses++ }.join()
        assertEquals(2, parses)
    }

    @Test
    fun distinctVideosRespectConcurrencyLimit() = runTest {
        val tasks = MediaSyncTasks(this, StandardTestDispatcher(testScheduler))
        val release = CompletableDeferred<Unit>()
        var active = 0
        var peak = 0
        var completed = 0
        repeat(20) { index ->
            tasks.launch("video-$index") {
                active++
                peak = maxOf(peak, active)
                release.await()
                active--
                completed++
            }
        }
        runCurrent()
        assertEquals(2, active)
        release.complete(Unit)
        runCurrent()
        assertEquals(2, peak)
        assertEquals(20, completed)
    }

    @Test
    fun cancelledTaskReleasesKeyAndConcurrencyPermit() = runTest {
        val tasks = MediaSyncTasks(this, StandardTestDispatcher(testScheduler), concurrency = 1)
        val first = tasks.launch("video") { CompletableDeferred<Unit>().await() }
        runCurrent()
        first.cancel()
        first.join()
        var retried = false
        tasks.launch("video") { retried = true }.join()
        assertEquals(true, retried)
    }
}
