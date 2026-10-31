package com.fluxplayer.app.core.data.pan123

import com.fluxplayer.app.core.data.security.CloudSessionFence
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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class Pan123LoginTest {
    @Test
    fun passwordLoginAndIdentityVerificationNeverRequestLegacyConfig() = runBlocking {
        val calls = mutableListOf<Request>()
        val password = " password + 中文 "
        val api = api { request ->
            calls.add(request)
            when (request.url.host) {
                "user.123pan.cn" -> {
                    assertEquals("/api/user/sign_in", request.url.encodedPath)
                    assertEquals("POST", request.method)
                    assertEquals("web", request.header("platform"))
                    assertEquals("132", request.header("app-version"))
                    assertEquals("https://user.123pan.cn", request.header("Origin"))
                    assertEquals("https://user.123pan.cn/", request.header("Referer"))
                    assertEquals(null, request.header("Authorization"))
                    assertNotNull(request.header("loginuuid"))
                    val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                    assertEquals("fixture-user", body.getString("passport"))
                    assertEquals(password, body.getString("password"))
                    assertFalse(body.getBoolean("remember"))
                    response(request, """{"code":200,"data":{"token":"candidate-token","refresh_token_expire_time":2000000000}}""")
                }
                "yun.123pan.cn" -> {
                    assertEquals("/b/api/user/info", request.url.encodedPath)
                    assertEquals("GET", request.method)
                    assertEquals("Bearer candidate-token", request.header("Authorization"))
                    assertNotNull(request.header("auth-key"))
                    assertNotNull(request.header("auth-value"))
                    response(request, """{"code":0,"data":{"UID":123,"Nickname":"fixture"}}""")
                }
                else -> throw UnknownHostException("旧配置域名不可达")
            }
        }
        val result = api.loginVerified(" fixture-user ", password).getOrThrow()
        assertEquals("123", result.userId)
        assertEquals("candidate-token", result.token)
        assertEquals(2000000000L, result.refreshTokenExpireTime)
        assertEquals(2, calls.size)
        assertEquals(calls.first().header("loginuuid"), calls.last().header("loginuuid"))
    }

    @Test
    fun signedDownloadUsesWenxiEndpointWithoutLegacyConfig() = runBlocking {
        val api = api { request ->
            assertEquals("yun.123pan.cn", request.url.host)
            assertEquals("/api/file/download_info", request.url.encodedPath)
            assertEquals("POST", request.method)
            assertEquals("Bearer fixture-token", request.header("Authorization"))
            assertNotNull(request.header("auth-key"))
            val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
            assertEquals(123L, body.getLong("fileId"))
            response(request, """{"code":0,"data":{"DownloadUrl":"https://cdn.test/video"}}""")
        }
        api.setToken("Bearer fixture-token")
        val file = Pan123FileItem("123", "video.mp4", 0, 1024, etag = "etag", s3keyFlag = "s3", downloadUrl = "", createAt = "", trashedAt = "", starredStatus = 0)
        assertEquals("https://cdn.test/video", api.getFileDownloadInfo(file).getOrThrow().url)
    }

    @Test
    fun importedTokenIsVerifiedDirectlyWithoutPasswordLoginOrConfig() = runBlocking {
        var calls = 0
        val api = api { request ->
            calls++
            assertEquals("yun.123pan.cn", request.url.host)
            assertEquals("/b/api/user/info", request.url.encodedPath)
            assertEquals("Bearer imported-token", request.header("Authorization"))
            response(request, """{"code":0,"data":{"userId":"456","Nickname":"imported"}}""")
        }
        assertEquals(456L, api.verifyImportedToken("Bearer imported-token").getOrThrow().uid)
        assertEquals(1, calls)
    }

    @Test
    fun invalidImportedTokenDoesNotTriggerAnotherLogin() = runBlocking {
        var calls = 0
        val api = api { request ->
            calls++
            response(request, """{"code":20101} """)
        }
        assertTrue(api.verifyImportedToken("Bearer invalid-token").isFailure)
        assertEquals(1, calls)
    }

    @Test
    fun passwordRequestDoesNotFollowRedirectsOrSendCredentialsToAnotherHost() = runBlocking {
        var calls = 0
        val api = api { request ->
            calls++
            response(request, "", 302).newBuilder().header("Location", "https://other.test/sign_in").build()
        }
        assertTrue(api.login("fixture-user", "fixture-password").isFailure)
        assertEquals(1, calls)
    }

    @Test
    fun autoLoginRejectsIdentityMismatch() = runBlocking {
        val api = api { request ->
            response(
                request,
                if (request.url.host == "user.123pan.cn") {
                    """{"code":200,"data":{"token":"candidate-token"}}"""
                } else {
                    """{"code":0,"data":{"UID":999}}"""
                },
            )
        }
        assertTrue(api.loginVerified("fixture-user", "fixture-password", expectedUserId = "123").isFailure)
    }

    @Test
    fun logoutDuringLoginPreventsLateTokenCommit() = runBlocking {
        val api = api { request ->
            CloudSessionFence.advance("pan123")
            response(request, """{"code":200,"data":{"token":"late-token"}}""")
        }
        assertTrue(api.login("fixture-user", "fixture-password").isFailure)
        assertEquals(null, api.getToken())
    }

    @Test
    fun errorMessagesNeverEchoRawCredentials() {
        val secret = "fixture-password"
        val failure = runCatching { parsePan123LoginResponse(401, """{"code":401,"message":"wrong $secret"}""") }.exceptionOrNull()!!
        assertFalse(failure.message!!.contains(secret))
        assertEquals("123 登录失败，请检查账号和密码后重试", failure.message)
        assertTrue(runCatching { parsePan123LoginResponse(200, """{"code":401,"message":"captcha required"}""") }.exceptionOrNull()!!.message!!.contains("安全验证"))
        assertTrue(runCatching { parsePan123LoginResponse(429, secret) }.exceptionOrNull()!!.message!!.contains("频繁"))
        assertTrue(runCatching { parsePan123LoginResponse(503, secret) }.exceptionOrNull()!!.message!!.contains("暂时不可用"))
        assertFalse(runCatching { parsePan123LoginResponse(200, secret) }.exceptionOrNull()!!.message!!.contains(secret))
    }

    @Test
    fun missingOrInvalidTokensAreRejectedEvenWithSuccessCode() {
        for (token in listOf("", "null", "has space", "contains\nnewline")) {
            val text = JSONObject().put("code", 200).put("data", JSONObject().put("token", token)).toString()
            assertTrue(runCatching { parsePan123LoginResponse(200, text) }.isFailure)
        }
        assertTrue(runCatching { parsePan123LoginResponse(200, """{"code":200}""") }.isFailure)
    }

    private fun api(reply: (Request) -> Response) = Pan123ApiClient(OkHttpClient.Builder().addInterceptor { reply(it.request()) }.build())

    private fun response(request: Request, text: String, status: Int = 200) = Response.Builder().request(request).protocol(Protocol.HTTP_1_1)
        .code(status).message("fixture").body(text.toResponseBody()).build()
}
