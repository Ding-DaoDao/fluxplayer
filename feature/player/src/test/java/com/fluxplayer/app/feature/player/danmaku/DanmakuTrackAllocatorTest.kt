package com.fluxplayer.app.feature.player.danmaku

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuTrackAllocatorTest {

    @Test
    fun reconfigureComputesTrackCountByDisplayMode() {
        val allocator = DanmakuTrackAllocator()

        allocator.reconfigure(viewWidth = 1080f, viewHeight = 600f, fontSize = 30f, displayMode = 0)
        assertEquals(0, allocator.trackCount)

        allocator.reconfigure(viewWidth = 1080f, viewHeight = 600f, fontSize = 30f, displayMode = 4)
        assertEquals(4, allocator.trackCount)
        assertEquals(42f, allocator.trackHeight, 0.01f)

        allocator.reconfigure(viewWidth = 1080f, viewHeight = 600f, fontSize = 30f, displayMode = 9)
        assertTrue(allocator.trackCount in 1..64)
    }

    @Test
    fun allocateScrollTrackDistributesRoundRobinAndQueuesWhenFull() {
        val allocator = DanmakuTrackAllocator()
        allocator.reconfigure(viewWidth = 1000f, viewHeight = 500f, fontSize = 30f, displayMode = 2)

        val dm1 = Danmaku(timeMs = 1000L, text = "first")
        val dm2 = Danmaku(timeMs = 1000L, text = "second")
        val dm3 = Danmaku(timeMs = 1000L, text = "third")

        val t1 = allocator.allocateScrollTrack(200f, 1000f, 200f, 1000L, dm1)
        val t2 = allocator.allocateScrollTrack(200f, 1000f, 200f, 1000L, dm2)
        val t3 = allocator.allocateScrollTrack(200f, 1000f, 200f, 1000L, dm3)

        assertEquals(0, t1)
        assertEquals(1, t2)
        assertEquals(-1, t3)
        assertTrue(allocator.hasPending())
    }

    @Test
    fun pendingDanmakuAllocatesAfterTracksMoveEnoughDistance() {
        val allocator = DanmakuTrackAllocator()
        allocator.reconfigure(viewWidth = 1000f, viewHeight = 500f, fontSize = 30f, displayMode = 1)

        val first = Danmaku(timeMs = 1000L, text = "first")
        val queued = Danmaku(timeMs = 1000L, text = "queued")

        assertEquals(0, allocator.allocateScrollTrack(200f, 1000f, 500f, 1000L, first))
        assertEquals(-1, allocator.allocateScrollTrack(200f, 1000f, 500f, 1000L, queued))
        assertNull(allocator.tryAllocatePending(500f, 1000L, 1000f))

        // 模拟推进若干帧，使第一条弹幕左移留出足够空间（每次步进 <=100ms）
        var now = 1000L
        repeat(10) {
            now += 100L
            allocator.moveTrackItems(speedPxPerSec = 500f, deltaMs = 100f, currentTimeMs = now)
        }

        val allocated = allocator.tryAllocatePending(500f, now, 1000f)
        assertNotNull(allocated)
        assertEquals(0, allocated!!.first)
        assertEquals("queued", allocated.second.danmaku.text)
        assertFalse(allocator.hasPending())
    }

    @Test
    fun canOccupyPredicateSkipsRejectedTracksAndClearResetsState() {
        val allocator = DanmakuTrackAllocator()
        allocator.reconfigure(viewWidth = 1000f, viewHeight = 500f, fontSize = 30f, displayMode = 2)

        val assigned = allocator.allocateScrollTrack(
            danmakuWidth = 150f,
            viewWidth = 1000f,
            speedPxPerSec = 200f,
            currentTimeMs = 500L,
            canOccupy = { track -> track != 0 },
        )
        assertEquals(1, assigned)

        allocator.clear()
        assertFalse(allocator.hasPending())
        assertEquals(0, allocator.allocateScrollTrack(150f, 1000f, 200f, 600L))
    }
}
