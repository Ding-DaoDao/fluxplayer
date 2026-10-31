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

/** 分享链路对齐 wenxi 后的回归：`/b/api/share/get` + 节点 copy/save。 */
class Pan123ShareTest {
    @Test
    fun shareListingUsesWebEndpointWithPageAndPassword() = runBlocking {
        val api = api { request ->
            assertEquals("yun.123pan.cn", request.url.host)
            assertEquals("/b/api/share/get", request.url.encodedPath)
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
        assertEquals("node-1", listing.files.first().s3keyFlag)
        assertEquals("node", listing.files.first().storageNode)
        assertTrue(listing.files[1].isDirectory)
    }

    @Test
    fun expiredShareIsReportedInsteadOfReturningEmptyList() = runBlocking {
        val api = api { request -> response(request, """{"code":0,"data":{"Expired":true,"InfoList":[]}}""") }
        val failure = api.listShareFiles("share-key", null).exceptionOrNull()
        assertTrue(failure!!.message!!.contains("分享已失效"))
    }

    @Test
    fun copySaveWithoutStorageNodeFailsBeforeAnyRequest() = runBlocking {
        val api = api { throw AssertionError("缺少存储节点时不应发起请求") }
        val failure = api.copySaveFiles(
            "share-key",
            "",
            listOf(Pan123ShareFileItem("123", "a.mkv", 0, 10, "etag", "", "")),
            "0",
        ).exceptionOrNull()
        assertTrue(failure!!.message!!.contains("存储节点"))
    }

    @Test
    fun copySavePostsToShareNodeAndPollsTask() = runBlocking {
        val calls = mutableListOf<Request>()
        val api = api { request ->
            calls += request
            assertEquals("node.mshare.123pan.cn", request.url.host)
            assertEquals("Bearer fixture-token", request.header("Authorization"))
            if (request.url.encodedPath.endsWith("/copy/save")) {
                assertEquals("POST", request.method)
                val body = JSONObject(Buffer().also { request.body!!.writeTo(it) }.readUtf8())
                assertEquals("share-key", body.getString("shareKey"))
                assertEquals("pwd", body.getString("sharePwd"))
                val file = body.getJSONArray("fileList").getJSONObject(0)
                assertEquals(123L, file.getLong("fileId"))
                assertEquals(0, file.getLong("parentFileId"))
                response(request, """{"code":0,"data":{"taskID":"77"}}""")
            } else {
                assertEquals("/b/api/restful/goapi/v1/file/copy/save/get", request.url.encodedPath)
                assertEquals("77", request.url.queryParameter("taskID"))
                response(request, """{"code":0,"data":{"finished":true}}""")
            }
        }
        api.setToken("Bearer fixture-token")
        assertTrue(
            api.copySaveFiles(
                "share-key",
                "pwd",
                listOf(Pan123ShareFileItem("123", "a.mkv", 0, 10, "etag", "node-1", "node")),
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
