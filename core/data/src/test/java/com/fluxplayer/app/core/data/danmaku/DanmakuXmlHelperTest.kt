package com.fluxplayer.app.core.data.danmaku

import com.fluxplayer.app.core.model.DanmakuSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuXmlHelperTest {

    @Test
    fun normalizeColorFallsBackToWhiteOnNegativeOrOutOfRange() {
        assertEquals(0, DanmakuXmlHelper.normalizeColor(0))
        assertEquals(0xFFFFFF, DanmakuXmlHelper.normalizeColor(-1))
        assertEquals(0xFFFFFF, DanmakuXmlHelper.normalizeColor(0x1000000))
        assertEquals(0xFF6600, DanmakuXmlHelper.normalizeColor(0xFF6600))
    }

    @Test
    fun sanitizeAndEscapeXmlStripsControlCharsAndEscapesEntities() {
        val cleaned = DanmakuXmlHelper.sanitizeAndEscapeXml("a<b&c>d\u0000\u0007\ne")
        assertEquals("a&lt;b&amp;c&gt;d e", cleaned)
    }

    @Test
    fun buildCappedXmlStreamThinsOversizedDanmakuEvenly() {
        val lines = List(60_000) { idx -> "  <d p=\"$idx,1,25,16777215,0\">dm-$idx</d>" }
        val stream = DanmakuXmlHelper.buildCappedXmlStream(lines, cap = 30_000)
        assertNotNull(stream)
        val xml = stream!!.bufferedReader().readText()
        val count = Regex("<d ").findAll(xml).count()
        assertEquals(30_000, count)
        assertTrue(xml.contains("dm-0"))
        assertTrue(xml.contains("dm-59998"))
    }

    @Test
    fun routerIncludesRrspAndHxqAndFilterValidAppendsMissingPlatformSources() {
        val router = PlatformDanmakuRouter()
        val rrsp = router.getFetcherBySourceId("rrsp")
        val hxq = router.getFetcherBySourceId("hxq")
        assertNotNull(rrsp)
        assertNotNull(hxq)
        assertTrue(rrsp!!.match("rrsp://episode/123"))
        assertTrue(hxq!!.match("hxq://episode/456"))

        val migrated = DanmakuSource.filterValid(listOf(DanmakuSource.DANDANPLAY, DanmakuSource.BILIBILI))
        assertTrue(migrated.any { it.id == DanmakuSource.RRSP.id })
        assertTrue(migrated.any { it.id == DanmakuSource.HXQ.id })
    }
}
