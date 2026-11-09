package com.fluxplayer.app.feature.player.danmaku

import android.util.Log
import com.fluxplayer.app.core.data.danmaku.DanmakuJsonMetadata
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream

private const val TAG = "DanmakuJsonParser"

/**
 * 通用 JSON 弹幕解析器。
 *
 * 支持常见中文视频平台（腾讯/爱奇艺/优酷/B站 JSON 导出）的弹幕格式。
 * 自动嗅探字段名匹配以下常见映射：
 *
 * | 字段   | 可能的名字                                           |
 * |--------|-----------------------------------------------------|
 * | 时间   | time / t / time_offset / offset / showTime          |
 * | 内容   | content / m / text / message / words                |
 * | 模式   | type / mode                                          |
 * | 颜色   | color / c / colour                                   |
 * | 字号   | size / s / fontSize / font_size                      |
 */
object DanmakuJsonParser {

    private const val DEFAULT_COLOR = 0xFFFFFF
    private const val DEFAULT_FONT_SIZE = 25f
    private const val ALPHA_MASK = 0xFF shl 24

    private class FieldNames(
        val time: String,
        val text: String,
        val mode: String,
        val color: String,
        val size: String,
    )

    fun parse(inputStream: InputStream): List<Danmaku> {
        val text = inputStream.bufferedReader().use { it.readText() }
        val trimmed = text.trimStart('\uFEFF', ' ', '\t', '\r', '\n')

        return when {
            trimmed.startsWith("[") -> parseArray(JSONArray(trimmed))
            trimmed.startsWith("{") -> parseObject(JSONObject(trimmed))
            else -> {
                Log.e(TAG, "Unknown JSON structure: starts with ${trimmed.take(20)}")
                emptyList()
            }
        }
    }

    private fun parseArray(jsonArray: JSONArray, defaultUnit: String? = null): List<Danmaku> {
        val len = jsonArray.length()
        Log.d(TAG, "parseArray: length=$len")
        if (len == 0) return emptyList()

        val first = jsonArray.get(0)
        if (first !is JSONObject) {
            Log.d(TAG, "parseArray: first item is ${first?.javaClass?.simpleName}, not JSONObject")
            return emptyList()
        }
        val fields = detectFields(first) ?: return emptyList()

        val result = mutableListOf<Danmaku>()
        for (i in 0 until len) {
            val obj = jsonArray.optJSONObject(i)
            if (obj == null) {
                if (i < 3) Log.d(TAG, "parseArray: item[$i] is not JSONObject")
                continue
            }
            val item = parseItem(obj, fields, defaultUnit)
            if (item != null) {
                result.add(item)
            } else {
                if (i < 3) Log.d(TAG, "parseArray: item[$i] parseItem returned null")
            }
        }

        result.sortBy { it.timeMs }
        Log.d(TAG, "JSON parsed: ${result.size} items (array)")
        return result
    }

    private fun parseObject(jsonObject: JSONObject): List<Danmaku> {
        val defaultUnit = jsonObject.optString("timeUnit", jsonObject.optString("time_unit", ""))
        // 先检查自身是否为一条弹幕
        val selfFields = detectFields(jsonObject)
        if (selfFields != null) {
            val item = parseItem(jsonObject, selfFields, defaultUnit)
            if (item != null) {
                Log.d(TAG, "JSON parsed: 1 item (single object)")
                return listOf(item)
            }
        }

        // 递归搜索：遍历所有值，找到 JSONArray 优先解析
        val result = recursiveFindArray(jsonObject, defaultUnit)
        if (result.isNotEmpty()) {
            Log.d(TAG, "JSON parsed: ${result.size} items (nested object)")
            return result
        }

        // 特殊的 B站 protobuf 风格：{"items": {"item": [...]}}
        val itemKeys = listOf("danmaku", "danmu", "items", "comments", "list")
        for (key in itemKeys) {
            val nested = jsonObject.optJSONObject(key)
            if (nested != null) {
                val arr = nested.optJSONArray("item") ?: nested.optJSONArray("list") ?: continue
                return parseArray(arr, nested.optString("timeUnit", nested.optString("time_unit", defaultUnit)))
            }
        }

        Log.w(TAG, "Could not find any danmaku array in JSON object")
        return emptyList()
    }

    /** 递归遍历 JSONObject 的所有值，找到第一个 JSONArray 并尝试解析 */
    private fun recursiveFindArray(obj: JSONObject, inheritedUnit: String): List<Danmaku> {
        val defaultUnit = obj.optString("timeUnit", obj.optString("time_unit", inheritedUnit))
        val iter = obj.keys()
        while (iter.hasNext()) {
            val key = iter.next()
            try {
                when (val value = obj.get(key)) {
                    is JSONArray -> {
                        if (value.length() > 0 && value.get(0) is JSONObject) {
                            val fields = detectFields(value.getJSONObject(0))
                            if (fields != null) {
                                return parseArray(value, defaultUnit)
                            }
                        }
                    }
                    is JSONObject -> {
                        // 递归
                        val sub = recursiveFindArray(value, defaultUnit)
                        if (sub.isNotEmpty()) return sub
                    }
                }
            } catch (_: Exception) { }
        }
        return emptyList()
    }

    /** B站 JSON 格式：time/mode/fontSize/color 信息在 "p" 字段的逗号分隔字符串中 */
    private val BILIBILI_JSON_KEYS = setOf("p", "m")

    private fun detectFields(obj: JSONObject): FieldNames? {
        val keysLower = mutableSetOf<String>()
        val iter = obj.keys()
        while (iter.hasNext()) {
            keysLower.add(iter.next().lowercase())
        }
        if (keysLower.isEmpty()) return null

        Log.d(TAG, "detectFields keys: $keysLower")

        // 检测 B站 JSON 格式（"p" + "m"）
        if (BILIBILI_JSON_KEYS.all { it in keysLower }) {
            Log.d(TAG, "detectFields: detected Bilibili JSON format (p+m)")
            val p = findOriginalKey(obj, "p")
            return FieldNames(p, findOriginalKey(obj, "m"), p, p, p)
        }

        val timeKey = pickKey(keysLower, listOf("time_ms", "timems", "offset_ms", "progress", "prog", "time", "t", "showtime",
            "time_offset", "timeoffset", "offset", "starttime"))
        val textKey = pickKey(keysLower, listOf("content", "m", "text", "message",
            "words", "danmaku", "data", "info"))
        if (timeKey == null || textKey == null) {
            Log.d(TAG, "detectFields: missing required keys (time=$timeKey, text=$textKey)")
            return null
        }

        val modeKey = pickKey(keysLower, listOf("type", "mode"))
        val colorKey = pickKey(keysLower, listOf("color", "c", "colour"))
        val sizeKey = pickKey(keysLower, listOf("size", "s", "fontsize", "font_size"))

        val rawTime = findOriginalKey(obj, timeKey)
        val rawText = findOriginalKey(obj, textKey)
        val rawMode = if (modeKey != null) findOriginalKey(obj, modeKey) else "mode"
        val rawColor = if (colorKey != null) findOriginalKey(obj, colorKey) else "color"
        val rawSize = if (sizeKey != null) findOriginalKey(obj, sizeKey) else "fontSize"

        Log.d(TAG, "detectFields: time='$rawTime' text='$rawText' mode='$rawMode' color='$rawColor' size='$rawSize'")
        return FieldNames(rawTime, rawText, rawMode, rawColor, rawSize)
    }

    private fun parseItem(obj: JSONObject, fields: FieldNames, defaultUnit: String?): Danmaku? {
        return try {
            // B站 JSON 格式："p" 字段包含逗号分隔的位置信息
            if (fields.time.equals("p", ignoreCase = true) && fields.mode == fields.time) {
                return parseBilibiliJsonItem(obj, fields)
            }

            val timeMs = DanmakuJsonMetadata.parseTimeMs(obj, fields.time, defaultUnit) ?: return null

            val text = obj.optString(fields.text, "").trim()
            if (text.isEmpty()) return null

            val mode = obj.optInt(fields.mode, 1)
            val colorRgb = DanmakuJsonMetadata.parseColor(obj.opt(fields.color)) ?: DEFAULT_COLOR
            val fontSize = obj.optDouble(fields.size, DEFAULT_FONT_SIZE.toDouble()).toFloat()

            Danmaku(
                timeMs = timeMs,
                text = text,
                mode = when (mode) {
                    4 -> Danmaku.MODE_BOTTOM
                    5 -> Danmaku.MODE_TOP
                    else -> Danmaku.MODE_SCROLL
                },
                fontSize = fontSize,
                color = colorRgb or ALPHA_MASK,
                index = 0,
            )
        } catch (_: Exception) {
            null
        }
    }

    /** 解析 B站 JSON 格式：`p` 字段 = "time,mode,fontSize,color,..." */
    private fun parseBilibiliJsonItem(obj: JSONObject, fields: FieldNames): Danmaku? {
        val pStr = obj.optString(fields.time, "")
        Log.d(TAG, "parseBilibiliJsonItem: p='${pStr.take(60)}...' text='${obj.optString(fields.text, "").take(20)}'")
        if (pStr.isEmpty()) return null

        val parts = pStr.split(",")
        if (parts.size < 3) {
            Log.d(TAG, "parseBilibiliJsonItem: p only has ${parts.size} parts")
            return null
        }

        val text = obj.optString(fields.text, "").trim()
        if (text.isEmpty()) return null

        return try {
            val packed = DanmakuJsonMetadata.parsePacked(pStr) ?: return null
            val timeMs = ((packed.timeSeconds ?: return null) * 1000).toLong()
            val mode = packed.mode ?: 1
            val fontSize = packed.fontSize ?: DEFAULT_FONT_SIZE
            val rgb = packed.color ?: DEFAULT_COLOR

            val color = rgb or ALPHA_MASK
            Log.d(TAG, "parseBilibiliJsonItem: OK time=${timeMs}ms mode=$mode fontSize=$fontSize color=#${rgb.toString(16)}")
            Danmaku(
                timeMs = timeMs,
                text = text,
                mode = when (mode) {
                    4 -> Danmaku.MODE_BOTTOM
                    5 -> Danmaku.MODE_TOP
                    else -> Danmaku.MODE_SCROLL
                },
                fontSize = fontSize,
                color = color,
                index = 0,
            )
        } catch (e: Exception) {
            Log.d(TAG, "parseBilibiliJsonItem: parse failed: ${e.message}")
            null
        }
    }

    /** 从候选列表中找出第一个存在的 key（不区分大小写），返回原始大小写 */
    private fun pickKey(keysLower: Set<String>, candidates: List<String>): String? {
        for (c in candidates) {
            if (c.lowercase() in keysLower) return c
        }
        return null
    }

    /** 从原 JSONObject 中找某 key 的原始大小写 */
    private fun findOriginalKey(obj: JSONObject, lowercaseKey: String): String {
        val iter = obj.keys()
        while (iter.hasNext()) {
            val key = iter.next()
            if (key.equals(lowercaseKey, ignoreCase = true)) return key
        }
        return lowercaseKey
    }
}
