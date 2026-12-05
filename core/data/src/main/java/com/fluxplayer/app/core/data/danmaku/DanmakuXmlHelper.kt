package com.fluxplayer.app.core.data.danmaku

import java.io.ByteArrayInputStream
import java.io.InputStream
import kotlin.math.ceil

/**
 * 弹幕 XML 构建与超大弹幕自动抽稀工具。
 */
internal object DanmakuXmlHelper {
    /** 单集弹幕条数上限，超出时自动按等间隔步长均匀抽稀，防止内存与解析卡顿 */
    const val MAX_DANMAKU_CAP = 30_000

    const val DEFAULT_WHITE_COLOR = 0xFFFFFF

    /** 将负值（如 -1）或越界颜色值兜底为白色，保留合法的黑色（0x000000） */
    fun normalizeColor(color: Int): Int =
        if (color < 0 || color > DEFAULT_WHITE_COLOR) DEFAULT_WHITE_COLOR else color

    /** 清洗控制字符并转义 XML 特殊字符，返回空串表示该条弹幕无效 */
    fun sanitizeAndEscapeXml(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (c in raw) {
            if (c.code < 0x20 || c.code == 0x7F) {
                if (c == '\t' || c == '\n' || c == '\r') sb.append(' ')
                continue
            }
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(c)
            }
        }
        return sb.toString().trim()
    }

    /** 计算抽稀步长：不超过上限返回 1，否则按 ceil(total / cap) 等间隔采样 */
    fun computeStride(total: Int, cap: Int = MAX_DANMAKU_CAP): Int {
        if (total <= cap || cap <= 0) return 1
        return ceil(total.toDouble() / cap.toDouble()).toInt().coerceAtLeast(1)
    }

    /** 将 `<d ...>...</d>` 行列表封装为完整 Bilibili XML 流，超出上限自动均匀抽稀 */
    fun buildCappedXmlStream(lines: List<String>, cap: Int = MAX_DANMAKU_CAP): InputStream? {
        if (lines.isEmpty()) return null
        val stride = computeStride(lines.size, cap)
        val sb = StringBuilder(minOf(lines.size / stride + 1, cap) * 64 + 64)
        sb.append("<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<i>\n")
        var i = 0
        while (i < lines.size) {
            sb.append(lines[i])
            if (!lines[i].endsWith('\n')) sb.append('\n')
            i += stride
        }
        sb.append("</i>\n")
        return ByteArrayInputStream(sb.toString().toByteArray(Charsets.UTF_8))
    }
}
