package com.fluxplayer.app.core.data.danmaku

import org.json.JSONObject

/** 网络转换和本地导入共用的 JSON 弹幕元数据解析规则。 */
object DanmakuJsonMetadata {
    data class Packed(
        val timeSeconds: Double?,
        val mode: Int?,
        val fontSize: Float?,
        val color: Int?,
    )

    /** 明确单位优先；progress/prog 和带毫秒后缀的字段按毫秒，通用 time 默认按秒。 */
    fun parseTimeMs(item: JSONObject, field: String, defaultUnit: String? = null): Long? {
        val value = item.optDouble(field, Double.NaN)
        if (!value.isFinite() || value < 0) return null
        val unit = item.optString("timeUnit", item.optString("time_unit", defaultUnit.orEmpty())).trim().lowercase()
        val milliseconds = when (unit) {
            "ms", "millisecond", "milliseconds" -> true
            "s", "sec", "second", "seconds" -> false
            "" -> field.lowercase() in setOf("progress", "prog", "time_ms", "timems", "offset_ms")
            else -> return null
        }
        val result = if (milliseconds) value else value * 1000
        return result.takeIf { it.isFinite() && it < Long.MAX_VALUE.toDouble() }?.toLong()
    }

    /** 支持十进制 RGB、带前缀的十六进制 RGB 和有符号 ARGB。 */
    fun parseColor(value: Any?): Int? {
        val text = value?.toString()?.trim() ?: return null
        val number = when {
            text.startsWith("#") -> text.drop(1).takeIf { it.length == 6 || it.length == 8 }?.toLongOrNull(16)
            text.startsWith("0x", ignoreCase = true) -> text.drop(2).toLongOrNull(16)
            else -> text.toLongOrNull()
        } ?: return null
        if (number < Int.MIN_VALUE.toLong() || number > 0xFFFFFFFFL) return null
        return (number and 0xFFFFFF).toInt()
    }

    /** 按优先级读取颜色字段，非法值继续尝试后续字段。 */
    fun colorFrom(item: JSONObject, vararg keys: String): Int? =
        keys.firstNotNullOfOrNull { parseColor(item.opt(it)) }

    /**
     * 完整 B站格式为八项；弹弹格式为时间、模式、颜色、弹幕池（可附用户和行号）。
     * 四项简写的末项为 0/1 时优先按弹弹格式解释，避免把黑色和深蓝误当成字号。
     * 五项、七项按 B站简写处理；四项、六项存在歧义时优先按弹弹格式处理。
     * 第四项明确不是弹幕池时，兼容省略尾部字段的 B站简写。
     */
    fun parsePacked(value: String): Packed? {
        val parts = value.split(',').map(String::trim)
        if (parts.size < 3) return null
        val fourth = parts.getOrNull(3)?.toIntOrNull()
        val standard = parts.size >= 8 || parts.size == 5 || parts.size == 7 ||
            (parts.size in 4..6 && fourth != null && fourth !in 0..1)
        return Packed(
            timeSeconds = parts[0].toDoubleOrNull()?.takeIf { it.isFinite() && it >= 0 },
            mode = parts[1].toIntOrNull()?.takeIf { it in 1..6 },
            fontSize = if (standard) parts[2].toFloatOrNull()?.takeIf { it.isFinite() && it > 0 } else null,
            color = parseColor(parts.getOrNull(if (standard) 3 else 2)),
        )
    }
}
