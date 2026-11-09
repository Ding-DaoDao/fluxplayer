package com.fluxplayer.app.feature.player.danmaku

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import androidx.test.platform.app.InstrumentationRegistry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuSchedulingTest {
    @Test
    fun fixedCommentsReflowAfterResizeWithoutExtendingLifetime() = onMain {
        val view = newView()
        view.layout(0, 0, 1000, 600)
        view.reconfigure()
        view.setDanmakuList(listOf(Danmaku(0, "底部位置", mode = 4)))
        emit(view)
        val oldY = active(view).single().y
        view.setPlayerTime(1000)
        view.layout(0, 0, 600, 400)
        view.bottomMargin = 80
        view.reconfigure()
        val resized = active(view).single()
        assertTrue(resized.y < oldY)
        assertEquals((600f - resized.textWidth) / 2f, resized.x, 0.01f)
        assertEquals(0L, resized.startTimeMs)
        view.setPlayerTime(4000)
        update(view)
        assertTrue(active(view).isEmpty())
    }

    @Test
    fun localJsonInheritsTimeUnitFromOuterObject() = onMain {
        val json = "{\"timeUnit\":\"ms\",\"data\":{\"comments\":[{\"time\":600,\"text\":\"毫秒\"}]}}"
        assertEquals(600L, DanmakuParser.parseStream(json.byteInputStream()).single().timeMs)
    }

    @Test
    fun endingPlaybackWithNegativeOffsetDoesNotOverflowTimeline() = onMain {
        val view = newView()
        view.setDanmakuList(listOf(Danmaku(10000, "结束")))
        view.timeOffsetMs = -1000
        view.seekTo(Long.MAX_VALUE)
        assertEquals(1, field(view, "nextEmitIndex"))
        assertTrue(active(view).isEmpty())
    }

    @Test
    fun commentsWaitUntilTheirTimestamp() = onMain {
        val view = newView()
        view.setDanmakuList(listOf(Danmaku(10000, "按时显示")))
        view.setPlayerTime(9000)
        emit(view)
        assertEquals(0, field(view, "nextEmitIndex"))
        view.setPlayerTime(10000)
        emit(view)
        assertEquals(1, field(view, "nextEmitIndex"))
    }

    @Test
    fun offsetsAndSeekingUseSameTimeline() = onMain {
        for (offset in listOf(-1000L, 1000L)) {
            val view = newView()
            view.setDanmakuList(listOf(Danmaku(10000, "同步")))
            view.timeOffsetMs = offset
            view.seekTo(10000 + offset - 1)
            emit(view)
            assertEquals(0, field(view, "nextEmitIndex"))
            view.setPlayerTime(10000 + offset)
            emit(view)
            assertEquals(1, field(view, "nextEmitIndex"))
        }
    }

    @Test
    fun changingOffsetRepositionsPreviouslyConsumedComments() = onMain {
        val view = newView()
        view.setDanmakuList(listOf(Danmaku(10000, "同步")))
        view.setPlayerTime(10000)
        emit(view)
        assertEquals(1, field(view, "nextEmitIndex"))
        view.timeOffsetMs = 1000
        assertEquals(0, field(view, "nextEmitIndex"))
        assertTrue(active(view).isEmpty())
    }

    @Test
    fun fixedCommentsAreCenteredAndExpireWithoutMoving() = onMain {
        val view = newView()
        view.layout(0, 0, 1000, 600)
        view.reconfigure()
        view.setDanmakuList(listOf(Danmaku(0, "顶部", mode = 5), Danmaku(0, "底部", mode = 4)))
        emit(view)
        assertEquals(2, active(view).size)
        val top = active(view).first { it.mode == 5 }
        val bottom = active(view).first { it.mode == 4 }
        assertTrue(top.y < bottom.y)
        assertEquals((1000f - top.textWidth) / 2f, top.x, 0.01f)
        val oldX = top.x
        view.setPlayerTime(1000)
        update(view)
        assertEquals(oldX, top.x, 0f)
        view.setPlayerTime(4000)
        update(view)
        assertTrue(active(view).isEmpty())
    }

    @Test
    fun finalEmptyFrameClearsPreviouslyDrawnText() = onMain {
        val view = newView()
        view.layout(0, 0, 1000, 600)
        view.reconfigure()
        view.setDanmakuList(listOf(Danmaku(0, "可见弹幕", mode = 5)))
        emit(view)
        val bitmap = Bitmap.createBitmap(1000, 600, Bitmap.Config.ARGB_8888)
        try {
            val canvas = Canvas(bitmap)
            view.renderCanvas(canvas)
            assertFalse(field(view, "surfaceCleared") as Boolean)
            view.setPlayerTime(4000)
            update(view)
            view.renderCanvas(canvas)
            assertTrue(field(view, "surfaceCleared") as Boolean)
            val pixels = IntArray(1000 * 600)
            bitmap.getPixels(pixels, 0, 1000, 0, 0, 1000, 600)
            assertTrue(pixels.all { Color.alpha(it) == 0 })
        } finally {
            bitmap.recycle()
        }
    }

    @Test
    fun detectsJsonAndXmlByContentIncludingBom() = onMain {
        val json = "\uFEFF" + " ".repeat(5000) + "\n[{\"time\":600,\"text\":\"测试\",\"color\":\"#FF0000\"}]"
        val parsed = DanmakuParser.parseStream(json.byteInputStream())
        assertEquals(600000L, parsed.single().timeMs)
        assertEquals(Color.RED, parsed.single().color)
        val xml = "<i><d p=\"600,1,25,16711680,0,0,0,0\">测试</d></i>"
        assertEquals(600000L, DanmakuParser.parseStream(xml.byteInputStream()).single().timeMs)
    }

    private fun active(view: DanmakuView): List<ActiveDanmaku> =
        (field(view, "activeDanmaku") as List<*>).filterIsInstance<ActiveDanmaku>()

    private fun update(view: DanmakuView) {
        DanmakuView::class.java.getDeclaredMethod("update", Float::class.javaPrimitiveType)
            .apply { isAccessible = true }.invoke(view, 16f)
    }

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
