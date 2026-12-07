package com.fluxplayer.app.core.data.pan123

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.zip.CRC32

/**
 * 123 请求签名，与 123Pan-Android 的 ApiSigner 完全一致：
 *
 * 签名输入：`时间戳|随机数|实际 path|platform|signVersion|key`，
 * key = CRC32（北京时间 yyyyMMddHHmm 逐位映射到 MAPPER_APP3），
 * 最终以 `key=时间戳-随机数-签名` 追加到 URL query。
 */
object Pan123ApiSigner {
    private const val MAPPER_APP3 = "adefghlmyijnopkqrstubcvwsz"
    private val BEIJING_TZ: TimeZone = TimeZone.getTimeZone("GMT+8")

    data class SignedParam(val key: String, val value: String)

    fun signed(
        now: Long,
        random: Long,
        path: String,
        platform: String,
        signVersion: String,
        fractionalTimestamp: Boolean = true,
    ): SignedParam {
        val formatter = SimpleDateFormat("yyyyMMddHHmm", Locale.US).apply {
            timeZone = BEIJING_TZ
        }
        val digits = formatter.format(Date(now))
        val mapped = buildString(digits.length) {
            for (digit in digits) {
                append(MAPPER_APP3[digit - '0'])
            }
        }
        val key = crc32(mapped).toString()
        val seconds = now / 1000
        val millis = now % 1000
        val timestamp = if (fractionalTimestamp && millis != 0L) {
            val fraction = millis.toString().padStart(3, '0').trimEnd('0')
            "$seconds.$fraction"
        } else {
            seconds.toString()
        }
        val signature = crc32("$timestamp|$random|$path|$platform|$signVersion|$key").toString()
        return SignedParam(key, "$timestamp-$random-$signature")
    }

    /** 标准 CRC-32（0xEDB88320），输出无符号十进制。 */
    fun crc32(text: String): Long {
        val crc = CRC32()
        crc.update(text.toByteArray(Charsets.US_ASCII))
        return crc.value
    }
}
