package com.fluxplayer.app.core.data.pan123

import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** 分享链路对齐 123Pan-Android：主域 `/api/share/get` + 主域批量 `/api/restful/goapi/v1/file/copy/save`。 */
class Pan123ShareTest {
    @Test
    fun shareListingUsesAppEndpointWithPageAndPassword() = runBlocking {
        val api = api { request ->
            assertEquals("api.123278.com", request.url.host)
            assertEquals("/api/share/get", request.url.encodedPath)
            assertEquals("GET", request.method)
            assertEquals("Bearer fixture-token", request.header("Authorization"))
            assertEquals("100", request.url.queryParameter("limit"))
            assertEquals("0", request.url.queryParameter("next"))
            assertEquals("file_name", request.url.queryParameter("orderBy"))
            assertEquals("asc", request.url.queryParameter("orderDirection"))
            assertEquals("share-key", request.url.queryParameter("shareKey"))
            assertEquals("12", request.url.queryParameter("ParentFileId"))
            assertEquals("3", request.url.queryParameter("Page"))
            assertEquals("abcd", request.url.queryParameter("SharePwd"))
            response(
                request,
                """{"code":0,"data":{"InfoList":[""" +
                    """{"FileId":"11","FileName":"a.mp4","Type":0,"Size":10,"Etag":"e","S3KeyFlag":"node-1","StorageNode":"node"},""" +
                    """{"FileId":"12","FileName":"dir","Type":1,"Size":0}""" +
                    """],"Next":"-1","total":2}}""",
            )
        }
        api.setToken("Bearer fixture-token")
        val listing = api.listShareFiles("share-key", "abcd", "12", page = 3).getOrThrow()
        assertEquals(2, listing.total)
        assertEquals(2, listing.files.size)
        assertEquals("a.mp4", listing.files.first().fileName)
        assertTrue(listing.files[1].isDirectory)
    }

    @Test
    fun expiredShareIsReportedInsteadOfReturningEmptyList() = runBlocking {
        val api = api { request -> response(request, """{"code":0,"data":{"Expired":true,"InfoList":[]}}""") }
        api.setToken("Bearer fixture-token")
        val failure = api.listShareFiles("share-key", null).exceptionOrNull()
        assertTrue(failure!!.message!!.contains("分享已失效"))
    }

    @Test
    fun copySavePostsToMainApiAndPollsUntilStatus4() = runBlocking {
        val calls = mutableListOf<Request>()
        val api = api { request ->
            calls += request
            assertEquals("api.123278.com", request.url.host)
            assertEquals("Bearer fixture-token", request.header("Authorization"))
            if (request.url.encodedPath == "/api/restful/goapi/v1/file/copy/save") {
                assertEquals("POST", request.method)
                val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                assertEquals("share-key", body.getString("share_key"))
                assertEquals("pwd", body.getString("share_pwd"))
                val file = body.getJSONArray("file_list").getJSONObject(0)
                assertEquals(123L, file.getLong("file_id"))
                assertEquals(0L, file.getLong("parent_file_id"))
                response(request, """{"code":0,"data":{"taskID":"77"}}""")
            } else {
                assertEquals("/api/restful/goapi/v1/file/copy/save/get", request.url.encodedPath)
                assertEquals("77", request.url.queryParameter("taskID"))
                response(request, """{"code":0,"data":{"status":4}}""")
            }
        }
        api.setToken("Bearer fixture-token")
        assertTrue(
            api.copySaveFiles(
                "share-key",
                "pwd",
                listOf(Pan123ShareFileItem("123", "a.mkv", 0, 10, "etag")),
                "0",
            ).getOrThrow(),
        )
        assertEquals(2, calls.size)
    }

    private fun api(reply: (Request) -> Response) =
        Pan123ApiClient(OkHttpClient.Builder().addInterceptor { reply(it.request()) }.build())

    private fun response(request: Request, text: String, status: Int = 200) = Response.Builder()
        .request(request).protocol(Protocol.HTTP_1_1).code(status).message("fixture")
        .body(text.toResponseBody()).build()
}
