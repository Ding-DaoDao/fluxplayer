package com.fluxplayer.app.feature.player.danmaku

import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuSchedulingTest {
    @Test
    fun denseFilteredCommentsHaveBoundedScanWork() = onMain {
        val view = newView()
        view.setDanmakuList(List(10_000) { Danmaku(0, "blocked") })
        view.blockKeywords = listOf("blocked")
        emit(view)
        assertEquals(128, field(view, "nextEmitIndex"))
        emit(view)
        assertEquals(256, field(view, "nextEmitIndex"))
    }

    @Test
    fun frameLimitLeavesUnprocessedCommentsAndTracksAvailable() = onMain {
        val view = newView()
        view.displayMode = 8
        view.reconfigure()
        view.setDanmakuList(List(20) { Danmaku(0, "comment-$it") })
        emit(view)
        assertEquals(5, field(view, "nextEmitIndex"))
        val allocator = field(view, "trackAllocator") as DanmakuTrackAllocator
        assertEquals(5, allocator.allocateScrollTrack(20f, 1000f, 100f, 0))
    }

    @Test
    fun fullScreenDoesNotConsumeOrReserveMoreComments() = onMain {
        val view = newView()
        view.maxActiveDanmaku = 0
        view.setDanmakuList(List(20) { Danmaku(0, "comment") })
        emit(view)
        assertEquals(0, field(view, "nextEmitIndex"))
    }

    @Test
    fun rejectedCommentDoesNotOccupyTrack() = onMain {
        val allocator = DanmakuTrackAllocator()
        allocator.reconfigure(1000f, 600f, 30f, displayMode = 1)
        assertEquals(-1, allocator.allocateScrollTrack(20f, 1000f, 100f, 0, canOccupy = { false }))
        assertEquals(0, allocator.allocateScrollTrack(20f, 1000f, 100f, 0))
    }

    @Test
    fun pauseStopsCallbacksAndResumeStartsFreshFrameTiming() = onMain {
        val view = newView()
        val valid = DanmakuView::class.java.getDeclaredField("isSurfaceValid").apply { isAccessible = true }
        valid.setBoolean(view, true)
        try {
            view.resumePlayback()
            assertTrue(field(view, "isRunning") as Boolean)
            // 无真实 Surface 时只验证暂停调度，不尝试锁定画布。
            valid.setBoolean(view, false)
            view.pausePlayback()
            assertFalse(field(view, "isRunning") as Boolean)
            valid.setBoolean(view, true)
            view.resumePlayback()
            assertTrue(field(view, "isRunning") as Boolean)
            assertEquals(0L, field(view, "lastFrameTimeNs"))
            assertEquals(0L, field(view, "nextFrameTimeNs"))
        } finally {
            valid.setBoolean(view, false)
            view.pausePlayback()
        }
    }

    private fun newView() = DanmakuView(InstrumentationRegistry.getInstrumentation().targetContext)

    private fun emit(view: DanmakuView) {
        DanmakuView::class.java.getDeclaredMethod("emitNewDanmaku").apply { isAccessible = true }.invoke(view)
    }

    private fun field(view: DanmakuView, name: String): Any? =
        DanmakuView::class.java.getDeclaredField(name).apply { isAccessible = true }.get(view)

    private fun onMain(block: () -> Unit) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(block)
    }
}
