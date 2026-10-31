package com.fluxplayer.app.core.data.pan123

import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Pan123PlaybackTest {
    @Test
    fun http210ProbeStillProducesWenxiPlaybackUrlAndHeaders() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            if (request.url.host == "yun.123pan.cn") {
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body("""{"code":0,"data":{"DownloadUrl":"https://cdn.test/video?ref=obsolete"}}""".toResponseBody()).build()
            } else {
                assertEquals(PAN123_PROBE_USER_AGENT, request.header("User-Agent"))
                assertEquals(PAN123_REFERER, request.header("Referer"))
                assertEquals("bytes=0-8191", request.header("Range"))
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(210).message("Probe only")
                    .body("probe response".toResponseBody()).build()
            }
        }.build()
        val result = Pan123ApiClient(client).getResolvedDownloadInfo(item()).getOrThrow()
        assertEquals("https://cdn.test/video?ref=obsolete", result.url)
        assertEquals(pan123PlaybackHeaders(), result.headers)
        assertFalse(result.headers.containsKey("X-MF-PAN-RANGE"))
    }

    @Test
    fun playbackUsesWenxiRefererWithResolvedVideoUrl() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            val (body, type) = when (request.url.host) {
                "yun.123pan.cn" -> """{"code":0,"data":{"DownloadUrl":"https://gate.test/download"}}""" to "application/json"
                "gate.test" -> """{"data":{"redirect_url":"https://cdn.test/video.mp4"}}""" to "application/json"
                else -> {
                    assertEquals(PAN123_REFERER, request.header("Referer"))
                    "v" to "video/mp4"
                }
            }
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body(body.toResponseBody(type.toMediaType())).build()
        }.build()
        val result = Pan123ApiClient(client).getResolvedDownloadInfo(item()).getOrThrow()
        assertEquals("https://cdn.test/video.mp4", result.url)
        assertEquals(PAN123_REFERER, result.headers["Referer"])
    }

    @Test
    fun downloadUsesSignedWebSessionAndLowercaseFileFields() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals("yun.123pan.cn", request.url.host)
            assertEquals("/api/file/download_info", request.url.encodedPath)
            assertEquals("POST", request.method)
            assertEquals("web", request.header("platform"))
            assertEquals("Bearer playback-test", request.header("Authorization"))
            assertNotNull(request.header("auth-key"))
            assertNotNull(request.header("auth-value"))
            val buffer = okio.Buffer()
            request.body!!.writeTo(buffer)
            val body = JSONObject(buffer.readUtf8())
            assertTrue(body.get("fileId") is Number)
            assertEquals(123L, body.getLong("fileId"))
            assertEquals("video.mkv", body.getString("fileName"))
            assertEquals(1024L, body.getLong("size"))
            assertFalse(body.has("FileName"))
            assertFalse(body.has("Size"))
            Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"code":0,"data":{"DownloadUrl":"https://gate.test/download"}}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val info = Pan123ApiClient(client).apply { setToken("Bearer playback-test") }.getFileDownloadInfo(item()).getOrThrow()
        assertEquals("https://gate.test/download", info.url)
    }

    @Test
    fun rejectedDownloadDoesNotReturnAddressFromErrorPayload() = runBlocking {
        val client = OkHttpClient.Builder().addInterceptor { chain ->
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                .body("""{"code":403,"message":"暂时无法下载","data":{"DownloadUrl":"https://gate.test/error"}}""".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val result = Pan123ApiClient(client).getFileDownloadInfo(item())
        assertTrue(result.isFailure)
        assertEquals("暂时无法下载", result.exceptionOrNull()?.message)
    }

    private fun item() = Pan123FileItem(
        fileId = "123", fileName = "video.mkv", type = 0, size = 1024, etag = "etag", s3keyFlag = "s3",
        downloadUrl = "", createAt = "", trashedAt = "", starredStatus = 0,
    )
}
