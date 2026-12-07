package com.fluxplayer.app.core.data.pan123

import java.util.Base64
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Pan123DownloadResolverTest {
    @Test
    fun wenxiSignedUrlsAndJsonRedirectsKeepEscapesAndRepeatedParameters() = runBlocking {
        val first = "https://cdn.test/start?auto_redirect=0&sign=a%2bb"
        val last = "https://cdn.test/final?sign=b%2fc&key=1&key=2"
        val resolver = resolver {
            assertEquals(PAN123_REFERER, it.header("Referer"))
            assertEquals(Pan123DeviceIdentity.userAgent, it.header("User-Agent"))
            if (it.url.toString() == first) {
                response(it, "text/plain", """{"data":{"redirect_url":"$last"}}""")
            } else {
                assertEquals(last, it.url.toString())
                response(it, "video/mp4", "v", 206)
            }
        }
        val encoded = Base64.getUrlEncoder().withoutPadding().encodeToString(first.toByteArray())
        assertEquals(last, resolver.resolve("https://yun.123pan.cn/download-v2?params=$encoded"))
    }

    @Test
    fun rawBase64DownloadUrlIsAcceptedLikeWenxi() = runBlocking {
        val target = "https://cdn.test/video?sign=abc"
        val resolver = resolver { response(it, "video/mp4", "v") }
        assertEquals(target, resolver.resolve(Base64.getEncoder().encodeToString(target.toByteArray())))
    }

    @Test
    fun probeNetworkFailureKeepsValidAddressAndPlaybackHeadersMatchWenxi() = runBlocking {
        val resolver = resolver { throw java.io.IOException("探测失败") }
        assertEquals("https://cdn.test/video", resolver.resolve("https://cdn.test/video"))
        assertEquals(mapOf("Referer" to PAN123_REFERER, "User-Agent" to Pan123DeviceIdentity.userAgent), pan123PlaybackHeaders())
    }

    @Test
    fun jsonRedirectResolvesToVideoInsteadOfReturningGatePage() = runBlocking {
        val requests = mutableListOf<Request>()
        val resolver = resolver { request ->
            requests.add(request)
            if (request.url.host == "gate.test") {
                response(request, "application/json", """{"code":0,"data":{"redirect_url":"https://cdn.test/video.mp4?sign=abc"}}""")
            } else {
                response(request, "video/mp4", "v", code = 206)
            }
        }
        assertEquals("https://cdn.test/video.mp4?sign=abc", resolver.resolve("https://gate.test/download"))
        assertEquals(2, requests.size)
        requests.forEach {
            assertEquals("GET", it.method)
            assertEquals("bytes=0-8191", it.header("Range"))
            assertEquals(Pan123DeviceIdentity.userAgent, it.header("User-Agent"))
            assertEquals(null, it.header("Authorization"))
        }
    }

    @Test
    fun followsHttpRedirectWithoutDependingOnHeadSupport() = runBlocking {
        val resolver = resolver { request ->
            assertEquals("GET", request.method)
            if (request.url.encodedPath == "/gate") {
                response(request, "text/html", "", code = 302).newBuilder().header("Location", "/video").build()
            } else {
                response(request, "application/octet-stream", "v")
            }
        }
        assertEquals("https://gate.test/video", resolver.resolve("https://gate.test/gate"))
    }

    @Test
    fun decodesEncodedIntermediateUrlBeforeRequestingIt() = runBlocking {
        val target = "https://gate.test/download?file=123"
        val encoded = Base64.getEncoder().encodeToString(target.toByteArray())
        val resolver = resolver { request ->
            assertEquals(target, request.url.toString())
            assertEquals(PAN123_REFERER, request.header("Referer"))
            response(request, "video/mp4", "v")
        }
        val wrapper = okhttp3.HttpUrl.Builder().scheme("https").host("wrapper.test").addQueryParameter("params", encoded).build()
        assertEquals(target, resolver.resolve(wrapper.toString()))
    }

    @Test
    fun jsonWithoutContentTypeIsAlsoResolved() = runBlocking {
        val resolver = resolver { request ->
            if (request.url.encodedPath == "/gate") {
                response(request, null, """{"data":{"redirect_url":"/video"}}""")
            } else {
                response(request, "video/mp4", "v")
            }
        }
        assertEquals("https://gate.test/video", resolver.resolve("https://gate.test/gate"))
    }

    @Test
    fun nonStandardProbeResponsesDoNotBlockActualPlayback() = runBlocking {
        for (code in listOf(210, 403, 416)) {
            val resolver = resolver { response(it, "text/html", "probe denied", code = code) }
            assertEquals("https://gate.test/gate", resolver.resolve("https://gate.test/gate"))
        }
    }

    @Test
    fun probeJsonWithoutRedirectKeepsCurrentUrlLikeWenxi() = runBlocking {
        val resolver = resolver { response(it, "application/json", """{"code":401,"message":"probe denied"}""") }
        assertEquals("https://gate.test/gate", resolver.resolve("https://gate.test/gate"))
    }

    @Test
    fun redirectLoopIsRejectedWithBoundedRequests() = runBlocking {
        var requests = 0
        val resolver = resolver {
            requests++
            response(it, "text/html", "", code = 302).newBuilder().header("Location", "/gate").build()
        }
        assertTrue(runCatching { resolver.resolve("https://gate.test/gate") }.isFailure)
        assertEquals(1, requests)
    }

    @Test
    fun invalidEncodedUrlIsRejectedBeforeNetworkRequest() = runBlocking {
        var requested = false
        val resolver = resolver {
            requested = true
            response(it, "video/mp4", "v")
        }
        assertTrue(runCatching { resolver.resolve("https://gate.test/download-v2?params=invalid") }.isFailure)
        assertFalse(requested)
    }

    private fun resolver(reply: (Request) -> Response) = Pan123DownloadResolver(
        OkHttpClient.Builder().addInterceptor { reply(it.request()) }.build(),
    )

    private fun response(request: Request, type: String?, body: String, code: Int = 200): Response = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(code).message("test")
        .body(body.toResponseBody(type?.toMediaType())).build()
}
