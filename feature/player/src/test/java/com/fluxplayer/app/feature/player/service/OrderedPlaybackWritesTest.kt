package com.fluxplayer.app.feature.player.service

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class OrderedPlaybackWritesTest {
    @Test
    fun finalSaveWaitsForOlderSampleAndAllowsBackwardSeek() = runTest {
        val writes = OrderedPlaybackWrites(this)
        val release = CompletableDeferred<Unit>()
        val saved = mutableListOf<Long>()
        writes.launch {
            release.await()
            saved.add(1000L)
        }
        writes.launch { saved.add(200L) }
        runCurrent()
        assertEquals(emptyList<Long>(), saved)
        release.complete(Unit)
        runCurrent()
        assertEquals(listOf(1000L, 200L), saved)
    }

    @Test
    fun cancelledSampleDoesNotBlockFinalSave() = runTest {
        val writes = OrderedPlaybackWrites(this)
        val first = writes.launch { CompletableDeferred<Unit>().await() }
        writes.launch { }
        first.cancel()
        var saved = false
        writes.launch { saved = true }.join()
        assertEquals(true, saved)
    }
}
