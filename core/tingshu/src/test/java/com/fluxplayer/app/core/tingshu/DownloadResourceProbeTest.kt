package com.fluxplayer.app.core.tingshu

import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType
import okhttp3.OkHttpClient
import okhttp3.ResponseBody
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okio.BufferedSource
import okio.ForwardingSource
import okio.buffer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class DownloadResourceProbeTest {
    @Test
    fun htmlMethodNotAllowedFallsBackToAuthenticatedOneByteRange() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(405).setHeader("Content-Type", "text/html"))
            server.enqueue(rangeResponse())
            val size = DownloadResourceProbe(OkHttpClient()).size(server.url("/audio").toString(), mapOf("Authorization" to "Bearer test", "Range" to "bytes=9-99"))
            assertEquals(9000L, size)
            val head = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            val get = checkNotNull(server.takeRequest(1, TimeUnit.SECONDS))
            assertEquals("HEAD", head.method)
            assertNull(head.getHeader("Range"))
            assertEquals("GET", get.method)
            assertEquals("bytes=0-0", get.getHeader("Range"))
            assertEquals("identity", get.getHeader("Accept-Encoding"))
            assertEquals("Bearer test", get.getHeader("Authorization"))
        }
    }

    @Test
    fun headWithoutLengthFallsBackToRangeTotal() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setHeader("Content-Type", "audio/mpeg").removeHeader("Content-Length"))
            server.enqueue(rangeResponse())
            assertEquals(9000L, DownloadResourceProbe(OkHttpClient()).size(server.url("/audio").toString(), emptyMap()))
            assertEquals(2, server.requestCount)
        }
    }

    @Test
    fun ignoredRangeIsRejectedWithoutReadingResponseBody() = runBlocking {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setResponseCode(405))
            server.enqueue(MockResponse().setHeader("Content-Type", "audio/mpeg").setBody("not a one byte range"))
            val reads = AtomicInteger()
            val client = OkHttpClient.Builder().addNetworkInterceptor { chain ->
                val response = chain.proceed(chain.request())
                val original = checkNotNull(response.body)
                val observed = object : ResponseBody() {
                    private val source = object : ForwardingSource(original.source()) {
                        override fun read(sink: okio.Buffer, byteCount: Long): Long {
                            reads.incrementAndGet()
                            return super.read(sink, byteCount)
                        }
                    }.buffer()

                    override fun contentType(): MediaType? = original.contentType()
                    override fun contentLength(): Long = original.contentLength()
                    override fun source(): BufferedSource = source
                }
                response.newBuilder().body(observed).build()
            }.build()
            assertRejected { DownloadResourceProbe(client).size(server.url("/audio").toString(), emptyMap()) }
            assertEquals(0, reads.get())
        }
    }

    @Test
    fun redirectToManifestIsRejectedByPathOrType() = runBlocking {
        listOf("/audio.mpd" to "application/octet-stream", "/signed" to "application/dash+xml").forEach { (path, type) ->
            MockWebServer().use { server ->
                server.enqueue(MockResponse().setResponseCode(302).setHeader("Location", server.url(path)))
                server.enqueue(MockResponse().setHeader("Content-Type", type).setHeader("Content-Length", "200"))
                assertRejected { DownloadResourceProbe(OkHttpClient()).size(server.url("/audio").toString(), emptyMap()) }
                assertEquals(2, server.requestCount)
            }
        }
    }

    private fun rangeResponse(): MockResponse = MockResponse().setResponseCode(206).setHeader("Content-Type", "audio/mpeg").setBody("a").setHeader("Content-Range", "bytes 0-0/9000")

    private suspend fun assertRejected(block: suspend () -> Unit) {
        try {
            block()
        } catch (_: IllegalArgumentException) {
            return
        } catch (_: IllegalStateException) {
            return
        }
        throw AssertionError("应拒绝无效下载响应")
    }
}
