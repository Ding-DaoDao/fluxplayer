package com.fluxplayer.app.core.data.webdav

import java.io.IOException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.Timeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CancellableResponseTest {
    @Test
    fun cancellationAbortsCallAndClosesLateResponse() = runTest {
        val call = FakeCall()
        var read = false
        val job = launch { call.readCancellable { read = true } }
        runCurrent()
        job.cancel()
        runCurrent()
        assertTrue(call.isCanceled())
        val body = TrackingBody()
        call.respond(body)
        runCurrent()
        assertTrue(body.closed)
        assertEquals(false, read)
    }

    @Test
    fun successfulResponseIsReadAndClosed() = runTest {
        val call = FakeCall()
        var result = ""
        val job = launch { result = call.readCancellable { it.body!!.string() } }
        runCurrent()
        val body = TrackingBody()
        call.respond(body)
        job.join()
        assertEquals("directory", result)
        assertTrue(body.closed)
    }

    @Test
    fun readerFailureStillClosesResponse() = runTest {
        val call = FakeCall()
        var failure: Throwable? = null
        val job = launch {
            failure = runCatching { call.readCancellable<Unit> { throw IOException("读取失败") } }.exceptionOrNull()
        }
        runCurrent()
        val body = TrackingBody()
        call.respond(body)
        job.join()
        assertTrue(failure is IOException)
        assertTrue(body.closed)
    }

    private class TrackingBody : ResponseBody() {
        private val buffer = Buffer().writeUtf8("directory")
        var closed = false

        override fun contentType() = null
        override fun contentLength() = 9L
        override fun source(): BufferedSource = buffer
        override fun close() {
            closed = true
            super.close()
        }
    }

    private class FakeCall : Call {
        private lateinit var callback: Callback
        private var cancelled = false
        private var executed = false

        fun respond(body: ResponseBody) {
            callback.onResponse(this, Response.Builder().request(request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body).build())
        }

        override fun request(): Request = Request.Builder().url("https://example.test/").build()
        override fun execute(): Response = error("测试仅使用异步请求")
        override fun enqueue(responseCallback: Callback) {
            executed = true
            callback = responseCallback
        }

        override fun cancel() {
            cancelled = true
        }

        override fun isExecuted() = executed
        override fun isCanceled() = cancelled
        override fun timeout() = Timeout.NONE
        override fun clone(): Call = FakeCall()
    }
}
