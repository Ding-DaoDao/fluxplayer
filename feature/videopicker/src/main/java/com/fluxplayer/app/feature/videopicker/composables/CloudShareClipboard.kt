package com.fluxplayer.app.feature.videopicker.composables

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.runtime.compositionLocalOf
import com.fluxplayer.app.core.data.cloud.CloudShareLink

internal val LocalCloudShareLink = compositionLocalOf<CloudShareLink?> { null }

/** 只在用户点选网盘时读取一次文本，不监听后台变化，也不把剪贴板写入偏好设置。 */
internal class CloudShareClipboard {
    private val lastPrompted = mutableMapOf<String, Long>()

    fun read(context: Context, provider: String): CloudShareLink? {
        if (!CloudShareLink.supports(provider)) return null
        val clip = try {
            context.getSystemService(ClipboardManager::class.java)?.primaryClip ?: return null
        } catch (_: SecurityException) {
            return null
        }
        if (Build.VERSION.SDK_INT >= 24 && clip.description.extras?.getBoolean(ClipDescription.EXTRA_IS_SENSITIVE) == true) return null
        if (clip.itemCount == 0) return null
        val text = clip.getItemAt(0).text ?: return null
        val timestamp = if (Build.VERSION.SDK_INT >= 26) clip.description.timestamp else 0L
        return match(provider, text, timestamp)
    }

    internal fun match(provider: String, text: CharSequence, timestamp: Long): CloudShareLink? {
        if (text.length !in 1..16384 || lastPrompted[provider] == timestamp) return null
        val link = CloudShareLink.find(provider, text.toString(), automatic = true) ?: return null
        // 同一次复制只询问一次，重新复制相同链接仍可询问。
        if (timestamp > 0) lastPrompted[provider] = timestamp
        return link
    }
}
