package com.fluxplayer.app.core.data.danmaku

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DanmakuJsonMetadataTest {
    @Test
    fun acceptsBilibiliCommentsWithOmittedTrailingFields() {
        for (count in 4..8) {
            val parts = listOf("10", "1", "25", "16711680", "0", "0", "user", "123")
            val packed = DanmakuJsonMetadata.parsePacked(parts.take(count).joinToString(","))!!
            assertEquals(16711680, packed.color)
            assertEquals(25f, packed.fontSize)
        }
        for (count in listOf(5, 7, 8)) {
            val parts = listOf("10", "1", "25", "0", "0", "0", "user", "123")
            assertEquals(0, DanmakuJsonMetadata.parsePacked(parts.take(count).joinToString(","))!!.color)
        }
    }

    @Test
    fun inheritsOuterTimeUnitButAllowsItemOverride() {
        val item = JSONObject().put("time", 600).put("text", "时间单位")
        assertEquals(600L, DanmakuJsonMetadata.parseTimeMs(item, "time", "ms"))
        assertTrue(DanmakuApiClient().formatCommentAsXml(item, "ms").contains("p=\"0.6,"))
        item.put("timeUnit", " s ")
        assertEquals(600000L, DanmakuJsonMetadata.parseTimeMs(item, "time", "ms"))
    }

    @Test
    fun timeUnitDoesNotChangeAcrossNumericThresholds() {
        for (time in listOf(300, 499, 500, 600, 3600)) {
            assertEquals(time * 1000L, DanmakuJsonMetadata.parseTimeMs(JSONObject().put("time", time), "time"))
            assertEquals(time.toLong(), DanmakuJsonMetadata.parseTimeMs(JSONObject().put("progress", time), "progress"))
        }
    }

    @Test
    fun explicitTimeUnitOverridesFieldDefault() {
        assertEquals(300L, DanmakuJsonMetadata.parseTimeMs(JSONObject().put("time", 300).put("timeUnit", "ms"), "time"))
        assertEquals(600000L, DanmakuJsonMetadata.parseTimeMs(JSONObject().put("progress", 600).put("time_unit", "s"), "progress"))
        for (time in listOf(-1, "NaN", "Infinity", "1e300")) {
            assertNull(DanmakuJsonMetadata.parseTimeMs(JSONObject().put("time", time), "time"))
        }
    }

    @Test
    fun networkConversionUsesSameTimeUnitsAsLocalImport() {
        val client = DanmakuApiClient()
        assertTrue(client.formatCommentAsXml(JSONObject().put("progress", 300).put("text", "测试")).contains("p=\"0.3,"))
        assertTrue(client.formatCommentAsXml(JSONObject().put("time", 600).put("text", "测试")).contains("p=\"600.0,"))
    }

    @Test
    fun parsesDecimalAndHexColors() {
        for (value in listOf(16711680, "16711680", "#FF0000", "0xFF0000", "#FFFF0000", -65536)) {
            assertEquals(0xFF0000, DanmakuJsonMetadata.parseColor(value))
        }
        assertEquals(0, DanmakuJsonMetadata.parseColor(0))
        assertEquals(64, DanmakuJsonMetadata.parseColor(64))
    }

    @Test
    fun rejectsInvalidColors() {
        for (value in listOf(null, JSONObject.NULL, "", "#GG0000", "#F00", "4294967296", "-2147483649")) {
            assertNull(DanmakuJsonMetadata.parseColor(value))
        }
    }

    @Test
    fun preservesCompactDarkColorsWithoutTreatingThemAsFontSizes() {
        for (color in listOf(0, 1, 64, 100, 255, 16711680)) {
            for (p in listOf("10,1,$color", "10,1,$color,0", "10,1,$color,1,user,123")) {
                val packed = DanmakuJsonMetadata.parsePacked(p)!!
                assertEquals(color, packed.color)
                assertNull(packed.fontSize)
                assertEquals(10.0, packed.timeSeconds!!, 0.0)
            }
        }
    }

    @Test
    fun preservesFullBilibiliFontSizeAndColors() {
        for (color in listOf(0, 64, 16711680)) {
            val packed = DanmakuJsonMetadata.parsePacked("10,5,25,$color,0,0,user,123")!!
            assertEquals(color, packed.color)
            assertEquals(25f, packed.fontSize)
            assertEquals(5, packed.mode)
        }
        assertEquals(0xFF0000, DanmakuJsonMetadata.parsePacked("10,1,25,16711680")!!.color)
    }

    @Test
    fun rejectsInvalidPackedTimes() {
        for (p in listOf("NaN,1,0,0", "Infinity,1,0,0", "-1,1,0,0")) {
            assertNull(DanmakuJsonMetadata.parsePacked(p)!!.timeSeconds)
        }
    }

    @Test
    fun networkConversionPreservesPackedColorsAndModes() {
        val client = DanmakuApiClient()
        for (color in listOf(0, 64, 16711680)) {
            val xml = client.formatCommentAsXml(JSONObject().put("p", "10,5,$color,0").put("m", "彩色弹幕"))
            assertTrue(xml, xml.contains("p=\"10.0,5,25,$color,0,0,0,0\""))
        }
    }

    @Test
    fun networkConversionSupportsExplicitColorsAliasesAndFallbacks() {
        val client = DanmakuApiClient()
        for (key in listOf("color", "c", "colour")) {
            val item = JSONObject().put("time", 10).put("text", "测试").put(key, "#FF0000")
            assertTrue(client.formatCommentAsXml(item).contains(",1,25,16711680,"))
        }
        val item = JSONObject().put("p", "10,1,64,0").put("m", "测试").put("color", "invalid")
        assertTrue(client.formatCommentAsXml(item).contains(",1,25,64,"))
        item.put("color", 0)
        assertTrue(client.formatCommentAsXml(item).contains(",1,25,0,"))
        item.remove("p")
        item.put("time", 10).put("color", "invalid")
        assertTrue(client.formatCommentAsXml(item).contains(",1,25,16777215,"))
    }
}
