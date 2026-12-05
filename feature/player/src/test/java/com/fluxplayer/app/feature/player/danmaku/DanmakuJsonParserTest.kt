package com.fluxplayer.app.feature.player.danmaku

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuJsonParserTest {

    @Test
    fun parseArraySortsByTimeAndSniffsCommonFieldNames() {
        val json = """
            [
              {"time": 12.5, "content": "later", "mode": 5, "color": 16711680, "size": 28},
              {"time": 3.0, "content": "earlier", "mode": 1, "color": 16777215, "size": 25}
            ]
        """.trimIndent()

        val result = DanmakuJsonParser.parse(ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)))
        assertEquals(2, result.size)
        assertEquals("earlier", result[0].text)
        assertEquals(3000L, result[0].timeMs)
        assertEquals(Danmaku.MODE_SCROLL, result[0].mode)
        assertEquals("later", result[1].text)
        assertEquals(12500L, result[1].timeMs)
        assertEquals(Danmaku.MODE_TOP, result[1].mode)
    }

    @Test
    fun parseNestedObjectAndUtf8Bom() {
        val json = "\uFEFF" + """
            {
              "code": 0,
              "data": {
                "comments": [
                  {"t": 5.5, "m": "hello", "type": 4}
                ]
              }
            }
        """.trimIndent()

        val result = DanmakuJsonParser.parse(ByteArrayInputStream(json.toByteArray(Charsets.UTF_8)))
        assertEquals(1, result.size)
        assertEquals("hello", result[0].text)
        assertEquals(5500L, result[0].timeMs)
        assertEquals(Danmaku.MODE_BOTTOM, result[0].mode)
    }

    @Test
    fun parseUnknownStructureReturnsEmptyList() {
        val result = DanmakuJsonParser.parse(ByteArrayInputStream("not json".toByteArray(Charsets.UTF_8)))
        assertTrue(result.isEmpty())
    }

    @Test
    fun parseStreamRoutesJsonWithBomAndRejectsUnknownFormat() {
        val bomBytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte())
        val payload = """[{"time": 1.0, "text": "ok"}]""".toByteArray(Charsets.UTF_8)
        val result = DanmakuParser.parseStream(ByteArrayInputStream(bomBytes + payload))
        assertEquals(1, result.size)
        assertEquals("ok", result[0].text)

        val failed = runCatching {
            DanmakuParser.parseStream(ByteArrayInputStream("plain text".toByteArray(Charsets.UTF_8)))
        }.isFailure
        assertTrue(failed)
    }

    @Test
    fun parseStreamTransparentlyDecompressesGzip() {
        val json = """[{"time":2.5,"text":"gzip-danmaku","color":16777215}]"""
        val bos = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(bos).use { it.write(json.toByteArray(Charsets.UTF_8)) }

        val result = DanmakuParser.parseStream(ByteArrayInputStream(bos.toByteArray()))
        assertEquals(1, result.size)
        assertEquals("gzip-danmaku", result[0].text)
        assertEquals(2500L, result[0].timeMs)
    }

    @Test
    fun unwrapGzipIfNeededHandlesBothGzipAndPlainXml() {
        val xml = """<?xml version="1.0" encoding="UTF-8"?><i><d p="12.5,1,25,16777215,0,0,0,0">gzip-xml</d></i>"""
        val bos = java.io.ByteArrayOutputStream()
        java.util.zip.GZIPOutputStream(bos).use { it.write(xml.toByteArray(Charsets.UTF_8)) }

        val unwrappedGzip = DanmakuParser.unwrapGzipIfNeeded(ByteArrayInputStream(bos.toByteArray()))
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        assertEquals(xml, unwrappedGzip)

        val unwrappedPlain = DanmakuParser.unwrapGzipIfNeeded(ByteArrayInputStream(xml.toByteArray(Charsets.UTF_8)))
            .bufferedReader(Charsets.UTF_8)
            .use { it.readText() }
        assertEquals(xml, unwrappedPlain)
    }

    @Test
    fun thinIfOversizedCapsAndPreservesTimelineCoverage() {
        val list = List(50_000) { idx -> Danmaku(timeMs = idx * 10L, text = "dm-$idx") }
        val thinned = DanmakuParser.thinIfOversized(list, cap = 30_000)
        assertEquals(25_000, thinned.size)
        assertEquals("dm-0", thinned.first().text)
        assertEquals("dm-49998", thinned.last().text)
    }
}
