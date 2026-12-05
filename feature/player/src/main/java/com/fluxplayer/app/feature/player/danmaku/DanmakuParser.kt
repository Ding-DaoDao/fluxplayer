package com.fluxplayer.app.feature.player.danmaku

import android.content.Context
import android.net.Uri
import android.util.Log
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.io.PushbackInputStream
import java.util.zip.GZIPInputStream
import java.util.zip.GZIPOutputStream

private const val TAG = "DanmakuParser"

/**
 * B站弹幕 XML 解析与写入工具。
 *
 * XML 格式兼容 Bilibili 弹幕：
 * ```xml
 * <i>
 *   <d p="time(sec),mode,fontSize,color(dec),timestamp,pool,uid,rowId">text</d>
 *   ...
 * </i>
 * ```
 * 其中 `p` 属性逗号分隔：
 *   0. time    — 出现时间（秒，float）
 *   1. mode    — 1=滚动, 4=底部, 5=顶部, 6=反向
 *   2. fontSize— 字号（25=标准, 18=小, 36=大）
 *   3. color   — 十进制 RGB（如 16777215 = 0xFFFFFF）
 *   4. timestamp — 发送时间戳（unix 秒，可选）
 *   5. pool    — 弹幕池（0=普通, 1=字幕）
 *   6. uid     — 用户 ID
 *   7. rowId   — 弹幕 ID
 */
object DanmakuParser {

    /** 默认弹幕持续时长（毫秒），约 3.8 秒横穿屏幕 */
    const val DEFAULT_DURATION_MS = 3800L

    /** 单集弹幕最大解析条数，超出时自动等间隔均匀抽稀，防止超大弹幕包导致内存飙升 */
    const val MAX_DANMAKU_COUNT = 30_000

    /**
     * 从 content URI 加载并解析弹幕文件。
     * 自动检测文件格式（XML / JSON），路由到对应解析器。
     * @return 按时间排序的 [Danmaku] 列表，失败返回 null
     */
    suspend fun loadFromUri(context: Context, uri: Uri): List<Danmaku>? {
        return try {
            context.contentResolver.openInputStream(uri)?.use { stream ->
                parseStream(stream)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to load danmaku from URI: $uri", e)
            null
        }
    }

    /** 若流头部为 GZIP 魔数（0x1F 0x8B）则自动透明解压，否则原样返回。 */
    internal fun unwrapGzipIfNeeded(inputStream: InputStream): InputStream {
        val rawStream = PushbackInputStream(inputStream.buffered(), 4)
        val b0 = rawStream.read()
        val b1 = rawStream.read()
        if (b1 >= 0) rawStream.unread(b1)
        if (b0 >= 0) rawStream.unread(b0)
        return if (b0 == 0x1F && b1 == 0x8B) {
            GZIPInputStream(rawStream)
        } else {
            rawStream
        }
    }

    /** 根据实际内容识别格式，自动透明解压 GZIP 缓存，兼容不含扩展名的 content URI 和 UTF-8 BOM。 */
    fun parseStream(inputStream: InputStream): List<Danmaku> {
        val effectiveStream = unwrapGzipIfNeeded(inputStream)

        val stream = PushbackInputStream(effectiveStream.buffered(), 3)
        var first = stream.read()
        if (first == 0xEF) {
            val second = stream.read()
            val third = stream.read()
            require(second == 0xBB && third == 0xBF) { "不支持的弹幕文件编码" }
            first = stream.read()
        }
        while (first == ' '.code || first == '\t'.code || first == '\r'.code || first == '\n'.code) {
            first = stream.read()
        }
        if (first >= 0) stream.unread(first)
        val parsed = when (first) {
            '{'.code, '['.code -> DanmakuJsonParser.parse(stream)
            '<'.code -> parseBilibiliXmlInternal(stream)
            else -> error("无法识别弹幕文件格式")
        }
        return thinIfOversized(parsed)
    }

    /** 超过 [MAX_DANMAKU_COUNT] 条时按等间隔步长均匀抽稀，保持全片时间轴分布不变。 */
    internal fun thinIfOversized(list: List<Danmaku>, cap: Int = MAX_DANMAKU_COUNT): List<Danmaku> {
        if (list.size <= cap || cap <= 0) return list
        val stride = kotlin.math.ceil(list.size.toDouble() / cap.toDouble()).toInt().coerceAtLeast(2)
        val thinned = ArrayList<Danmaku>(list.size / stride + 1)
        var i = 0
        while (i < list.size) {
            thinned.add(list[i])
            i += stride
        }
        Log.d(TAG, "Auto-thinned danmaku from ${list.size} to ${thinned.size} (stride=$stride)")
        return thinned
    }

    /**
     * 解析 Bilibili XML 弹幕流（自动兼容 GZIP 压缩缓存，内置流式动态步长降采样，解析超大文件时内存峰值不超过 2×[MAX_DANMAKU_COUNT]）。
     * 返回按 [Danmaku.timeMs] 升序排列的列表。
     */
    fun parseBilibiliXml(inputStream: InputStream, maxKeep: Int = MAX_DANMAKU_COUNT): List<Danmaku> {
        return parseBilibiliXmlInternal(unwrapGzipIfNeeded(inputStream), maxKeep)
    }

    private fun parseBilibiliXmlInternal(inputStream: InputStream, maxKeep: Int = MAX_DANMAKU_COUNT): List<Danmaku> {
        val danmakus = mutableListOf<Danmaku>()
        val compactThreshold = if (maxKeep > 0) maxKeep * 2 else Int.MAX_VALUE
        var stride = 1
        var seenCount = 0

        try {
            val factory = XmlPullParserFactory.newInstance()
            val parser = factory.newPullParser()
            parser.setInput(inputStream, "UTF-8")

            var eventType = parser.eventType
            while (eventType != XmlPullParser.END_DOCUMENT) {
                if (eventType == XmlPullParser.START_TAG && parser.name == "d") {
                    val pAttr = parser.getAttributeValue(null, "p")
                    if (pAttr == null) {
                        eventType = parser.next()
                        continue
                    }
                    val keepThis = (seenCount % stride) == 0
                    seenCount++
                    val text = parser.nextText().trim()
                    if (!keepThis) {
                        eventType = parser.next()
                        continue
                    }

                    val parts = pAttr.split(",")
                    if (parts.size >= 4) {
                        try {
                            val timeMs = (parts[0].toFloat() * 1000).toLong()
                            val mode = parts[1].toInt()
                            val fontSize = parts[2].toFloat()
                            // B站 color 是十进制 RGB，需转为 ARGB
                            val rgb = parts[3].toInt()
                            val color = rgb or (0xFF shl 24) // 设 alpha=FF

                            danmakus.add(
                                Danmaku(
                                    timeMs = timeMs,
                                    text = text,
                                    mode = when (mode) {
                                        4 -> Danmaku.MODE_BOTTOM
                                        5 -> Danmaku.MODE_TOP
                                        else -> Danmaku.MODE_SCROLL // 1 或 6 都按滚动
                                    },
                                    fontSize = fontSize,
                                    color = color,
                                    index = seenCount - 1,
                                ),
                            )

                            // 达到内存阈值时原地折半抽稀并加倍采样步长，限制瞬时内存占用
                            if (danmakus.size >= compactThreshold) {
                                var writeIdx = 0
                                var readIdx = 0
                                while (readIdx < danmakus.size) {
                                    danmakus[writeIdx++] = danmakus[readIdx]
                                    readIdx += 2
                                }
                                danmakus.subList(writeIdx, danmakus.size).clear()
                                stride *= 2
                            }

                            if (danmakus.size <= 3 || danmakus.size % 5000 == 0) {
                                Log.d(
                                    TAG,
                                    "  #${danmakus.size}: t=${timeMs}ms mode=$mode " +
                                        "size=$fontSize text=${text.take(20)}",
                                )
                            }
                        } catch (_: NumberFormatException) {
                            // 跳过格式错误的条目
                        }
                    }
                }
                eventType = parser.next()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to parse Bilibili XML", e)
        }

        // 按时间排序
        danmakus.sortBy { it.timeMs }
        Log.d(TAG, "Parsed ${danmakus.size} danmaku items (seen=$seenCount, stride=$stride), sorted by time")
        return danmakus
    }

    /**
     * 将一条弹幕追加写入本地 XML 文件。
     * 如果文件不存在或格式不完整，会自动创建 <i>...</i> 根节点。
     */
    suspend fun appendToXml(context: Context, uri: Uri, danmaku: Danmaku) {
        try {
            val line = buildString {
                append("  <d p=\"")
                append(danmaku.timeMs / 1000f)
                append(',')
                append(danmaku.mode)
                append(',')
                append(danmaku.fontSize.toInt())
                append(',')
                append(danmaku.color and 0x00FFFFFF) // 去掉 alpha，存 RGB
                append(",0,0,0,0\">")
                append(escapeXml(danmaku.text))
                append("</d>\n")
            }

            val rawBytes = runCatching {
                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
            }.getOrNull()
            val isGzip = rawBytes != null && rawBytes.size >= 2 &&
                (rawBytes[0].toInt() and 0xFF) == 0x1F &&
                (rawBytes[1].toInt() and 0xFF) == 0x8B
            val existing = when {
                rawBytes == null -> ""
                isGzip -> runCatching {
                    GZIPInputStream(ByteArrayInputStream(rawBytes)).bufferedReader(Charsets.UTF_8).use { it.readText() }
                }.getOrNull().orEmpty()
                else -> rawBytes.toString(Charsets.UTF_8)
            }
            val updated = if (existing.isBlank()) {
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<i>\n$line</i>\n"
            } else {
                val closingIdx = existing.lastIndexOf("</i>")
                if (closingIdx >= 0) {
                    buildString(existing.length + line.length + 1) {
                        append(existing, 0, closingIdx)
                        if (closingIdx > 0 && existing[closingIdx - 1] != '\n') append('\n')
                        append(line)
                        append(existing, closingIdx, existing.length)
                    }
                } else {
                    buildString(existing.length + line.length + 6) {
                        append(existing)
                        if (existing.isNotEmpty() && !existing.endsWith('\n')) append('\n')
                        append(line)
                        append("</i>\n")
                    }
                }
            }
            context.contentResolver.openOutputStream(uri, "wt")?.use { out ->
                val utf8 = updated.toByteArray(Charsets.UTF_8)
                if (isGzip) {
                    GZIPOutputStream(out).use { it.write(utf8) }
                } else {
                    out.write(utf8)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to append danmaku to file", e)
        }
    }

    /** 简单 XML 转义 */
    private fun escapeXml(text: String): String = buildString {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(c)
            }
        }
    }
}
