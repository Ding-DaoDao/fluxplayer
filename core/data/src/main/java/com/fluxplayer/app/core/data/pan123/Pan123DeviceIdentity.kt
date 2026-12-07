package com.fluxplayer.app.core.data.pan123

import android.os.Build

/**
 * 请求设备头，与 123Pan-Android 的 DeviceIdentity 完全一致。
 */
object Pan123DeviceIdentity {
    private val model: String
        get() = runCatching { Build.MODEL }.getOrNull()?.takeIf { it.isNotBlank() } ?: "22101317C"

    private val release: String
        get() = runCatching { Build.VERSION.RELEASE }.getOrNull()?.takeIf { it.isNotBlank() } ?: "12"

    val userAgent: String
        get() = "Mozilla/5.0 (Linux; Android $release; $model) AppleWebKit/537.36 " +
            "(KHTML, like Gecko) Chrome/120.0.0.0 Mobile Safari/537.36"

    fun headers(): Map<String, String> {
        val device = model
        return linkedMapOf(
            "devicename" to "Redmi",
            "devicetype" to device,
            "devicemodel" to device,
            "osversion" to "Android_$release",
            "user-agent" to userAgent,
        )
    }
}
