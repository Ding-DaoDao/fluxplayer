package com.fluxplayer.app.core.data.webdav

import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response

/** 请求和响应体读取共享取消生命周期，响应始终在回调中关闭。 */
internal suspend fun <T> Call.readCancellable(read: (Response) -> T): T = suspendCancellableCoroutine { continuation ->
    continuation.invokeOnCancellation { cancel() }
    enqueue(object : Callback {
        override fun onFailure(call: Call, e: IOException) {
            continuation.resumeWithException(e)
        }

        override fun onResponse(call: Call, response: Response) {
            val result = runCatching {
                response.use {
                    if (!continuation.isActive) throw IOException("目录请求已取消")
                    read(it)
                }
            }
            result.fold(continuation::resume, continuation::resumeWithException)
        }
    })
}
