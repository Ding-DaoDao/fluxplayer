package com.fluxplayer.app.core.data.cache

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ThumbnailCacheAccessTest {
    @Test
    fun clearRejectsEarlierExtractionAndAllowsNewGeneration() = runTest {
        val access = ThumbnailCacheAccess()
        val old = access.generation
        access.clear { }
        var committed = false
        assertNull(access.ifCurrent(old) { committed = true })
        assertFalse(committed)
        access.ifCurrent(access.generation) { committed = true }
        assertTrue(committed)
    }

    @Test
    fun clearWaitsForReferenceWriteAndPreventsLateBackfill() = runTest {
        val access = ThumbnailCacheAccess()
        val generation = access.generation
        val releaseWrite = CompletableDeferred<Unit>()
        val events = mutableListOf<String>()
        launch {
            access.locked {
                releaseWrite.await()
                events.add("write")
            }
        }
        runCurrent()
        launch { access.clear { events.add("clear") } }
        runCurrent()
        assertTrue(events.isEmpty())
        releaseWrite.complete(Unit)
        runCurrent()
        access.ifCurrent(generation) { events.add("late-write") }
        assertEquals(listOf("write", "clear"), events)
    }

    @Test
    fun failedClearStillReleasesGateAndInvalidatesOldWork() = runTest {
        val access = ThumbnailCacheAccess()
        val old = access.generation
        runCatching { access.clear { error("清理失败") } }
        assertNull(access.ifCurrent(old) { true })
        assertEquals(true, access.ifCurrent(access.generation) { true })
    }
}
