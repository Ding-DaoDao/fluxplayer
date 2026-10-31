package com.fluxplayer.app.core.data.cloud

import com.fluxplayer.app.core.common.CloudPlayHeaders
import com.fluxplayer.app.core.data.pan123.Pan123ApiClient
import com.fluxplayer.app.core.data.quark.QuarkApiClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** 分享直链（夸克/UC 登录态）与转存确认的回归。 */
class QuarkShareDirectTest {
    private fun client(handler: (Request, JSONObject) -> String): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val request = chain.request()
        val buffer = Buffer()
        request.body?.writeTo(buffer)
        val body = JSONObject(buffer.readUtf8().ifBlank { "{}" })
        Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
            .body(handler(request, body).toResponseBody()).build()
    }.build()

    private fun session() = CloudShareSession("share-id", "pass", "stoken", "root")

    @Test
    fun directSourceIsOnlyOfferedForQuarkLikeProviders() = runBlocking {
        val http = client { _, _ -> error("不应发起请求") }
        val features = CloudProviderFeatures.from(Pan123ApiClient(http))
        assertNull(features.shareDirectSource(session(), CloudRemoteFile("f1", "a.mp4", false, 10, "tok")))
    }

    @Test
    fun directSourceReturnsCdnUrlAndRegistersPlaybackHeaders() = runBlocking {
        val http = client { request, body ->
            assertEquals("/1/clouddrive/file/download", request.url.encodedPath)
            assertEquals("win32", request.url.queryParameter("sys"))
            assertEquals("3.23.2", request.url.queryParameter("ve"))
            assertEquals("share-id", body.getString("pwd_id"))
            assertEquals("stoken", body.getString("stoken"))
            assertEquals("f1", body.getJSONArray("fids").getString(0))
            assertEquals("tok", body.getJSONArray("fids_token").getString(0))
            assertTrue(request.header("User-Agent")!!.contains("QuarkPC"))
            """{"status":200,"code":0,"data":[{"fid":"f1","download_url":"https://cdn.quark.cn/file?sign=1","size":10}]}"""
        }
        val api = QuarkApiClient(http).apply { setCookie("__uid=u; __pus=p; __puus=q") }
        val features = CloudProviderFeatures.from(api, "quark")
        val source = features.shareDirectSource(session(), CloudRemoteFile("f1", "a.mp4", false, 10, "tok"))
        assertEquals("https://cdn.quark.cn/file?sign=1", source?.url)
        assertTrue(source!!.headers.getValue("User-Agent").contains("QuarkPC"))
        assertEquals("quark", CloudPlayHeaders.activeProvider)
        assertEquals(source.headers, CloudPlayHeaders.getHeaders("cdn.quark.cn"))
    }

    @Test
    fun directSourceRejectsForeignFileAndSizeMismatch() = runBlocking {
        val foreign = CloudProviderFeatures.from(
            QuarkApiClient(client { _, _ -> """{"status":200,"code":0,"data":[{"fid":"other","download_url":"https://cdn.quark.cn/x","size":10}]}""" }),
            "quark",
        )
        assertNull(foreign.shareDirectSource(session(), CloudRemoteFile("f1", "a.mp4", false, 10, "tok")))

        val mismatched = CloudProviderFeatures.from(
            QuarkApiClient(client { _, _ -> """{"status":200,"code":0,"data":[{"fid":"f1","download_url":"https://cdn.quark.cn/x","size":9}]}""" }),
            "quark",
        )
        assertNull(mismatched.shareDirectSource(session(), CloudRemoteFile("f1", "a.mp4", false, 10, "tok")))
    }

    @Test
    fun directSourceFallsBackWhenEndpointRejects() = runBlocking {
        val features = CloudProviderFeatures.from(
            QuarkApiClient(client { _, _ -> """{"status":403,"code":41020,"message":"分享已失效"}""" }),
            "quark",
        )
        assertNull(features.shareDirectSource(session(), CloudRemoteFile("f1", "a.mp4", false, 10, "tok")))
    }

    @Test
    fun transferIsConfirmedOnlyAfterFileBecomesVisible() = runBlocking {
        var listCalls = 0
        val http = client { request, _ ->
            when (request.url.encodedPath.substringAfter("/clouddrive/")) {
                "file/sort" -> {
                    listCalls++
                    if (listCalls == 1) {
                        """{"status":200,"code":0,"data":{"list":[],"total":0}}"""
                    } else {
                        """{"status":200,"code":0,"data":{"list":[{"fid":"99","file_name":"a.mp4","dir":false,"size":10}],"total":1}}"""
                    }
                }
                "share/sharepage/save" -> """{"status":200,"code":0,"data":{"task_id":"task"}}"""
                "task" -> """{"status":200,"code":0,"data":{"status":2,"save_as":{"save_as_top_fids":["99"]}}}"""
                else -> error("意外的请求 ${request.url}")
            }
        }
        val features = CloudProviderFeatures.from(QuarkApiClient(http), "quark")
        val confirmed = features.saveShareConfirmed(session(), listOf(CloudRemoteFile("f1", "a.mp4", false, 10, "tok")), "0")
        assertTrue(confirmed)
    }
}
