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

    @Test
    fun reconfigureUsesDisplayAreaRatioWhenProvided() {
        val allocator = DanmakuTrackAllocator()

        allocator.reconfigure(viewWidth = 1080f, viewHeight = 1000f, fontSize = 30f, displayAreaRatio = 0f)
        assertEquals(0, allocator.trackCount)

        allocator.reconfigure(viewWidth = 1080f, viewHeight = 1000f, fontSize = 30f, displayAreaRatio = 0.35f)
        val tracks35 = allocator.trackCount

        allocator.reconfigure(viewWidth = 1080f, viewHeight = 1000f, fontSize = 30f, displayAreaRatio = 1.0f)
        val tracks100 = allocator.trackCount

        assertTrue(tracks35 >= 1)
        assertTrue(tracks100 > tracks35)
    }

    @Test
    fun longDanmakuCanEnterTrackOncePrevLeavesRightEdgePlusGap() {
        val allocator = DanmakuTrackAllocator()
        allocator.reconfigure(viewWidth = 1000f, viewHeight = 500f, fontSize = 30f, displayMode = 1)

        val first = Danmaku(timeMs = 0L, text = "short")
        val longNext = Danmaku(timeMs = 1000L, text = "a very long danmaku text")

        assertEquals(0, allocator.allocateScrollTrack(100f, 1000f, 200f, 0L, first))
        // 推进 1.0 秒，第一条弹幕左移 200px，右边缘在 900px，距右边界仅 100px (< 同行最小间距 120px)，不应过于紧凑入轨
        var now = 0L
        repeat(10) {
            now += 100L
            allocator.moveTrackItems(speedPxPerSec = 200f, deltaMs = 100f, currentTimeMs = now)
        }
        assertEquals(-1, allocator.allocateScrollTrack(600f, 1000f, 200f, now))

        // 再推进 0.2 秒（共 1.2 秒），右边缘移至 860px，留出 140px (>= 120px)，长弹幕应可直接入轨
        repeat(2) {
            now += 100L
            allocator.moveTrackItems(speedPxPerSec = 200f, deltaMs = 100f, currentTimeMs = now)
        }
        assertEquals(0, allocator.allocateScrollTrack(600f, 1000f, 200f, now, longNext))
    }
}
