package com.fluxplayer.app.core.data

import kotlinx.coroutines.Job
import okhttp3.Call
import okhttp3.Response
import okhttp3.ResponseBody
import okio.ForwardingSource
import okio.buffer

/** 保留同步调用的账号上下文，并让请求及响应体读取共同响应取消。 */
internal fun Call.executeBoundTo(owner: Job?): Response {
    val lifetime = Job(owner)
    lifetime.invokeOnCompletion { cancel() }
    try {
        val response = execute()
        val body = response.body
        if (body == null) {
            lifetime.complete()
            return response
        }
        val source = object : ForwardingSource(body.source()) {
            override fun close() {
                try {
                    super.close()
                } finally {
                    lifetime.complete()
                }
            }
        }.buffer()
        return response.newBuilder().body(object : ResponseBody() {
            override fun contentType() = body.contentType()
            override fun contentLength() = body.contentLength()
            override fun source() = source
        }).build()
    } catch (error: Throwable) {
        lifetime.complete()
        throw error
    }
}
