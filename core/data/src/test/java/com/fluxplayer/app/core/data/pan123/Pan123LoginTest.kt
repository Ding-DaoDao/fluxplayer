package com.fluxplayer.app.core.data.pan123

import java.net.UnknownHostException
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class Pan123LoginTest {
    @Test
    fun passwordLoginAndIdentityVerificationAlignWith123PanAndroid() = runBlocking {
        val calls = mutableListOf<Request>()
        val password = " password + 中文 "
        val api = api { request ->
            calls.add(request)
            when (request.url.encodedPath) {
                "/api/user/sign_in" -> {
                    assertEquals("api.123278.com", request.url.host)
                    assertEquals("POST", request.method)
                    assertEquals("android", request.header("platform"))
                    assertEquals("3200", request.header("app-version"))
                    assertEquals("3.2.0", request.header("x-app-version"))
                    assertEquals("1007", request.header("x-channel"))
                    assertEquals(null, request.header("Authorization"))
                    val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                    assertEquals("13800138000", body.getString("passport"))
                    assertEquals(password, body.getString("password"))
                    assertEquals(1, body.getInt("type"))
                    assertTrue(body.getBoolean("remember"))
                    assertTrue(body.getBoolean("gray"))
                    response(request, """{"code":200,"data":{"token":"candidate-token","refresh_token_expire_time":2000000000}}""")
                }
                "/api/user/info" -> {
                    assertEquals("api.123278.com", request.url.host)
                    assertEquals("GET", request.method)
                    assertEquals("Bearer candidate-token", request.header("Authorization"))
                    assertTrue(request.url.queryParameterNames.isNotEmpty())
                    response(request, """{"code":0,"data":{"UID":123,"Nickname":"fixture"}}""")
                }
                else -> throw UnknownHostException("Unexpected path: ${request.url}")
            }
        }
        val result = api.loginVerified(" 13800138000 ", password).getOrThrow()
        assertEquals("123", result.userId)
        assertEquals("candidate-token", result.token)
        assertEquals(2000000000L, result.refreshTokenExpireTime)
        assertEquals(2, calls.size)
    }

    @Test
    fun emailLoginUsesType2AndOperateType2() = runBlocking {
        val api = api { request ->
            val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            assertEquals("user@example.com", body.getString("mail"))
            assertEquals(2, body.getInt("type"))
            assertEquals(2, body.getInt("operateType"))
            response(request, """{"code":200,"data":{"token":"email-token"}}""")
        }
        val outcome = api.loginOutcome("user@example.com", "secret")
        assertTrue(outcome is Pan123LoginOutcome.Ok)
        assertEquals("email-token", (outcome as Pan123LoginOutcome.Ok).result.token)
    }

    @Test
    fun loginNeedVerifyIsDetectedForCode11000AndVerifyUserFlag() = runBlocking {
        val api = api { request ->
            response(request, """{"code":200,"data":{"VerifyUser":true}}""")
        }
        val outcome = api.loginOutcome("13800138000", "secret")
        assertEquals(Pan123LoginOutcome.NeedVerify("13800138000"), outcome)
    }

    @Test
    fun v2DownloadInfoBuildsDirectUrlFromDispatchList() = runBlocking {
        val api = api { request ->
            assertEquals("api.123278.com", request.url.host)
            assertEquals("/b/api/v2/file/download_info", request.url.encodedPath)
            assertEquals("POST", request.method)
            assertEquals("web", request.header("platform"))
            assertEquals("Bearer fixture-token", request.header("Authorization"))
            val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            assertEquals("123", body.getString("fileId"))
            assertEquals("etag", body.getString("etag"))
            assertEquals("s3", body.getString("s3keyFlag"))
            response(
                request,
                """{"code":0,"data":{"downloadPath":"/path/video.mp4?k=1","dispatchList":[{"prefix":"https://cdn.test/"}]}}""",
            )
        }
        api.setToken("Bearer fixture-token")
        val file = Pan123FileItem("123", "video.mp4", 0, 1024, etag = "etag", s3keyFlag = "s3", downloadUrl = "", createAt = "", trashedAt = "", starredStatus = 0)
        assertEquals("https://cdn.test/path/video.mp4?k=1", api.getFileDownloadInfo(file).getOrThrow().url)
    }

    @Test
    fun importedTokenIsVerifiedDirectlyWithoutPasswordLogin() = runBlocking {
        var calls = 0
        val api = api { request ->
            calls++
            assertEquals("api.123278.com", request.url.host)
            assertEquals("/api/user/info", request.url.encodedPath)
            assertEquals("Bearer imported-token", request.header("Authorization"))
            response(request, """{"code":0,"data":{"UID":456,"Nickname":"imported"}}""")
        }
        assertEquals(456L, api.verifyImportedToken("Bearer imported-token").getOrThrow().uid)
        assertEquals(1, calls)
    }

    @Test
    fun invalidImportedTokenDoesNotTriggerAnotherLogin() = runBlocking {
        var calls = 0
        val api = api { request ->
            calls++
            response(request, """{"code":401,"message":"expired"}""")
        }
        assertTrue(api.verifyImportedToken("Bearer invalid-token").isFailure)
        assertEquals(1, calls)
    }

    @Test
    fun passwordRequestDoesNotFollowRedirects() = runBlocking {
        var calls = 0
        val api = api { request ->
            calls++
            response(request, "", 302).newBuilder().header("Location", "https://other.test/sign_in").build()
        }
        assertTrue(api.login("13800138000", "fixture-password").isFailure)
        assertEquals(1, calls)
    }

    @Test
    fun missingOrInvalidTokensAreRejectedEvenWithSuccessCode() {
        for (token in listOf("", "null", "has space", "contains\nnewline")) {
            val text = JSONObject().put("code", 200).put("data", JSONObject().put("token", token)).toString()
            assertTrue(runCatching { parsePan123LoginResponse(200, text) }.isFailure)
        }
        assertTrue(runCatching { parsePan123LoginResponse(200, """{"code":200}""") }.isFailure)
        assertFalse(isPan123DirectMediaUrl("https://cdn.test/thumb_24_24?trade_key=123pan-thumbnail"))
        assertTrue(isPan123DirectMediaUrl("https://cdn.test/video.mp4?sign=1"))
    }

    @Test
    fun trashDeleteCode11000WithFrequentMessageIsNotSwallowedAsRateLimit() = runBlocking {
        var calls = 0
        val api = api { request ->
            calls++
            response(request, """{"code":11000,"message":"操作过于频繁，请先安全验证"}""")
        }
        api.setToken("Bearer fixture-token")
        val err = api.clearTrash().exceptionOrNull()
        assertTrue(err is Pan123ApiException)
        assertEquals(Pan123ApiException.CODE_NEED_VERIFY, (err as Pan123ApiException).code)
        assertTrue(err.needsVerify)
        assertEquals(1, calls)
    }

    @Test
    fun missingS3KeyFlagFallsBackToFileDownloadInfo() = runBlocking {
        val api = api { request ->
            when (request.url.encodedPath) {
                "/api/file/download_info" -> response(request, """{"code":0,"data":{"DownloadUrl":"https://cdn.test/video.mp4"}}""")
                "/video.mp4" -> response(request, "ok", 206)
                else -> throw UnknownHostException("Unexpected path: ${request.url}")
            }
        }
        api.setToken("Bearer fixture-token")
        val file = Pan123FileItem("123", "video.mp4", 0, 1024, etag = "etag", s3keyFlag = "", downloadUrl = "", createAt = "", trashedAt = "", starredStatus = 0)
        assertEquals("https://cdn.test/video.mp4", api.getFileDownloadInfo(file).getOrThrow().url)
    }

    private fun api(reply: (Request) -> Response) = Pan123ApiClient(OkHttpClient.Builder().addInterceptor { reply(it.request()) }.build())

    private fun response(request: Request, text: String, status: Int = 200) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        .code(status).message("fixture").body(text.toResponseBody()).build()
}
