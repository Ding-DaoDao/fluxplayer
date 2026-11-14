package com.fluxplayer.app.core.data

import java.io.IOException
import kotlinx.coroutines.Job
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Timeout
import okio.buffer
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CancellableCloudCallTest {
    @Test
    fun cancellationBeforeHeadersAbortsCallAndReleasesLifetime() {
        val owner = Job()
        val call = FakeCall(beforeResponse = { owner.cancel() })
        runCatching { call.executeBoundTo(owner) }
        assertTrue(call.isCanceled())
        assertTrue(owner.children.none())
    }

    @Test
    fun cancellationAfterHeadersStillAbortsBodyRead() {
        val owner = Job()
        val call = FakeCall()
        val response = call.executeBoundTo(owner)
        assertFalse(call.isCanceled())
        owner.cancel()
        assertTrue(call.isCanceled())
        response.close()
        assertTrue(call.body.closed)
    }

    @Test
    fun closingSuccessfulResponseReleasesLifetimeAndUnderlyingBody() {
        val owner = Job()
        val call = FakeCall()
        call.executeBoundTo(owner).use { assertTrue(owner.children.any()) }
        assertTrue(call.body.closed)
        assertTrue(owner.children.none())
    }

    @Test
    fun requestFailureReleasesLifetime() {
        val owner = Job()
        val call = FakeCall(beforeResponse = { throw IOException("请求失败") })
        assertTrue(runCatching { call.executeBoundTo(owner) }.isFailure)
        assertTrue(owner.children.none())
    }

    private class TrackingBody : ResponseBody() {
        var closed = false
        private val source = object : okio.ForwardingSource(Buffer().writeUtf8("body")) {
            override fun close() {
                closed = true
                super.close()
            }
        }.buffer()
        override fun contentType() = null
        override fun contentLength() = 4L
        override fun source(): BufferedSource = source
    }

    private class FakeCall(private val beforeResponse: () -> Unit = {}) : Call {
        val body = TrackingBody()
        private var cancelled = false
        override fun request() = Request.Builder().url("https://example.test/").build()
        override fun execute(): Response {
            beforeResponse()
            if (cancelled) throw IOException("请求已取消")
            return Response.Builder().request(request()).protocol(Protocol.HTTP_1_1)
                .code(200).message("OK").body(body).build()
        }
        override fun cancel() {
            cancelled = true
        }
        override fun isCanceled() = cancelled
        override fun isExecuted() = true
        override fun enqueue(responseCallback: Callback) = error("测试仅使用同步请求")
        override fun timeout() = Timeout.NONE
        override fun clone(): Call = FakeCall(beforeResponse)
    }
}
