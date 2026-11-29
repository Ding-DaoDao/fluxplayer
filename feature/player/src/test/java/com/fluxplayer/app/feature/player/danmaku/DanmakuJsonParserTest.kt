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
}
