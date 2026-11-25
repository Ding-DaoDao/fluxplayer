package com.fluxplayer.app.core.data.cloud

import com.fluxplayer.app.core.data.aliyun.AliyunApiClient
import com.fluxplayer.app.core.data.cloud189.C189ApiClient
import com.fluxplayer.app.core.data.cloud189.C189AuthProvider
import com.fluxplayer.app.core.data.guangya.GuangyaProtocol
import com.fluxplayer.app.core.data.pan123.Pan123ApiClient
import com.fluxplayer.app.core.data.persondrive.Pan115Protocol
import com.fluxplayer.app.core.data.persondrive.XunleiDriveProtocol
import com.fluxplayer.app.core.data.quark.QuarkApiClient
import com.fluxplayer.app.core.data.yun139.Yun139ApiClient
import com.fluxplayer.app.core.data.yun139.Yun139AuthProvider
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudRemoteSearchTest {
    @After
    fun clear() {
        C189AuthProvider.clear()
        Yun139AuthProvider.clear()
    }

    @Test
    fun aliyunServerSearchUsesSearchEndpointEscapesQueryAndPaginates() = runBlocking {
        val requests = mutableListOf<Pair<String, JSONObject>>()
        val http = mockHttp { request ->
            val body = readJsonBody(request)
            requests.add(request.url.encodedPath to body)
            if (body.optString("marker").isBlank()) {
                """{"items":[{"file_id":"f1","name":"三体.mp4","type":"file","size":1024,"parent_file_id":"dir-1"},{"file_id":"d1","name":"三体合集","type":"folder","parent_file_id":"root"}],"next_marker":"m2"}"""
            } else {
                """{"items":[{"file_id":"f2","name":"三体.pdf","type":"file","size":512,"parent_file_id":"dir-2"}],"next_marker":""}"""
            }
        }
        val features = CloudProviderFeatures.from(
            AliyunApiClient(http).apply {
                authorization = "Bearer token"
                driveId = "drive-1"
            },
        )
        assertTrue(features.supportsRemoteSearch("root"))
        assertFalse(features.supportsRemoteSearch("dir-1"))

        val result = searchCloudRemote(
            query = """三"体\1""",
            root = features.rootId,
            rootLabel = "阿里云盘",
            searchPage = { q, cursor -> features.searchPersonalPage(q, features.rootId, CloudSearchCategory.All, cursor) },
            onProgress = {},
        )
        assertTrue(result.serverSearch)
        assertEquals(2, requests.size)
        assertEquals("/adrive/v3/file/search", requests[0].first)
        assertEquals("""name match "三\"体\\1"""", requests[0].second.getString("query"))
        assertEquals("m2", requests[1].second.getString("marker"))
        assertEquals(listOf("f1", "d1", "f2"), result.hits.map { it.file.id })
        assertEquals(listOf("dir-1", "root", "dir-2"), result.hits.map { it.file.parentId })
        assertEquals(listOf("所在目录", "阿里云盘", "所在目录"), result.hits.map { it.folderPath })

        val folderOnly = features.searchPersonalPage("三体", features.rootId, CloudSearchCategory.Folder)
        assertTrue(requests.last().second.getString("query").contains("""and type = "folder""""))
        assertTrue(folderOnly.files.isNotEmpty())
    }

    @Test
    fun quarkAndUcServerSearchStripHighlightsAndPaginateByTotal() = runBlocking {
        for (provider in listOf("quark", "uc")) {
            val urls = mutableListOf<String>()
            val http = mockHttp { request ->
                urls.add(request.url.toString())
                val page = request.url.queryParameter("_page")
                if (page == "1") {
                    """{"status":200,"code":0,"metadata":{"_total":3},"data":{"list":[{"fid":"1","file_name":"<em>电影</em>A.mp4","dir":false,"size":100,"pdir_fid":"p1"},{"fid":"2","file_name":"电影目录","dir":true,"pdir_fid":"0"}]}}"""
                } else {
                    """{"status":200,"code":0,"metadata":{"_total":3},"data":{"list":[{"fid":"3","file_name":"电影B.pdf","dir":false,"size":50,"pdir_fid":"p2"}]}}"""
                }
            }
            val features = CloudProviderFeatures.from(QuarkApiClient(http, provider).apply { setCookie("__uid=u1") })
            assertTrue(features.supportsRemoteSearch("0"))
            assertFalse(features.supportsRemoteSearch("p1"))

            val result = searchCloudRemote(
                query = "电影",
                root = features.rootId,
                rootLabel = "网盘",
                searchPage = { q, cursor -> features.searchPersonalPage(q, features.rootId, CloudSearchCategory.Video, cursor) },
                onProgress = {},
                category = CloudSearchCategory.Video,
            )
            assertEquals(2, urls.size)
            assertTrue(urls[0].contains("/1/clouddrive/file/search"))
            assertTrue(urls[0].contains(if (provider == "uc") "pc-api.uc.cn" else "drive-pc.quark.cn"))
            assertTrue(urls[0].contains(if (provider == "uc") "pr=UCBrowser" else "pr=ucpro"))
            assertTrue(urls[0].contains("_is_hl=0"))
            assertEquals(listOf("1"), result.hits.map { it.file.id })
            assertEquals("电影A.mp4", result.hits.single().file.name)
            assertEquals("p1", result.hits.single().file.parentId)
        }
    }

    @Test
    fun pan123ServerSearchPassesSearchDataAndPreservesMetadataAndParent() = runBlocking {
        val urls = mutableListOf<String>()
        val http = mockHttp { request ->
            urls.add(request.url.toString())
            if (request.url.queryParameter("next").isNullOrBlank()) {
                """{"code":0,"data":{"InfoList":[{"FileId":101,"FileName":"课程.mp4","Type":0,"Size":88,"Etag":"e1","S3KeyFlag":"s1","ParentFileId":55}],"Next":"cursor-2"}}"""
            } else {
                """{"code":0,"data":{"InfoList":[{"FileId":102,"FileName":"课程目录","Type":1,"Size":0,"Pid":0}],"Next":"-1"}}"""
            }
        }
        val features = CloudProviderFeatures.from(Pan123ApiClient(http).apply { setToken("fixture") })
        assertTrue(features.supportsRemoteSearch("0"))
        assertFalse(features.supportsRemoteSearch("55"))

        val result = searchCloudRemote(
            query = "课程",
            root = features.rootId,
            rootLabel = "123云盘",
            searchPage = { q, cursor -> features.searchPersonalPage(q, features.rootId, CloudSearchCategory.All, cursor) },
            onProgress = {},
        )
        assertEquals(2, urls.size)
        assertTrue(urls[0].contains("/file/list/new"))
        assertTrue(urls[0].contains("parentFileId=0"))
        assertTrue(urls[0].contains("SearchData="))
        assertTrue(urls[1].contains("next=cursor-2"))
        assertEquals(listOf("101", "102"), result.hits.map { it.file.id })
        assertEquals(listOf("55", "0"), result.hits.map { it.file.parentId })
        val tokenJson = JSONObject(result.hits[0].file.token)
        assertEquals("e1", tokenJson.getString("etag"))
        assertEquals("s1", tokenJson.getString("s3"))
    }

    @Test
    fun yun139ServerSearchUsesPcAuthMcloudSignAndParsesFilesAndFolders() = runBlocking {
        val captured = mutableListOf<Pair<Request, JSONObject>>()
        val http = mockHttp { request ->
            val body = readJsonBody(request)
            captured.add(request to body)
            val startNum = body.getJSONObject("showInfo").getInt("startNum")
            if (startNum == 1) {
                """{"resultCode":"0","total":3,"rows":[{"fileId":"f1","name":"资料.mp4","type":"1","size":4096,"parentFileId":"/docs"},{"fileId":"d1","name":"资料夹","type":"2","parentFileId":"/"}]}"""
            } else {
                """{"resultCode":"0","total":3,"rows":[{"fileId":"f2","name":"资料.txt","type":"1","size":128,"parentCatalogId":"/notes"}]}"""
            }
        }
        val mobileBasic = "basic " + "mobile:13800138000:secret-tok".toByteArray(Charsets.UTF_8).toByteString().base64().trimEnd('=')
        val client = Yun139ApiClient(http).apply {
            setToken(mobileBasic, "13800138000", "domain-1")
        }
        val features = CloudProviderFeatures.from(client)
        assertTrue(features.supportsRemoteSearch("/"))
        assertFalse(features.supportsRemoteSearch("/docs"))

        val result = searchCloudRemote(
            query = "资料",
            root = features.rootId,
            rootLabel = "移动云盘",
            searchPage = { q, cursor -> features.searchPersonalPage(q, features.rootId, CloudSearchCategory.All, cursor) },
            onProgress = {},
        )
        assertEquals(2, captured.size)
        val (firstReq, firstBody) = captured[0]
        assertEquals("https://search-njs.yun.139.com/search/SearchFile", firstReq.url.toString())
        val sentAuth = firstReq.header("authorization")!!
        assertTrue(sentAuth.startsWith("Basic "))
        assertEquals("pc:13800138000:secret-tok", sentAuth.removePrefix("Basic ").decodeBase64()?.utf8())
        assertTrue(firstReq.header("mcloud-sign").orEmpty().isNotBlank())
        assertEquals("10000034", firstReq.header("x-yun-app-channel"))
        assertEquals("web", firstReq.header("caller"))
        assertEquals(1, firstBody.getJSONObject("showInfo").getInt("startNum"))
        assertEquals(100, firstBody.getJSONObject("showInfo").getInt("stopNum"))
        assertEquals(101, captured[1].second.getJSONObject("showInfo").getInt("startNum"))
        assertEquals(listOf("f1", "d1", "f2"), result.hits.map { it.file.id })
        assertEquals(listOf(false, true, false), result.hits.map { it.file.directory })
        assertEquals(listOf("/docs", "/", "/notes"), result.hits.map { it.file.parentId })
    }

    @Test
    fun cloud189ServerSearchSupportsSubfolderAndFileTypeFiltering() = runBlocking {
        val queries = mutableListOf<Map<String, String>>()
        val http = mockHttp { request ->
            queries.add(request.url.queryParameterNames.associateWith { request.url.queryParameter(it).orEmpty() })
            val page = request.url.queryParameter("pageNum")
            if (page == "1") {
                """{"fileListAO":{"count":3,"folderList":[{"id":"d1","name":"合集","parentId":"sub-9"}],"fileList":[{"id":"f1","name":"合集.mkv","size":999,"parentId":"sub-10"}]}}"""
            } else {
                """{"fileListAO":{"count":3,"folderList":[],"fileList":[{"id":"f2","name":"合集.txt","size":10,"parentId":"sub-11"}]}}"""
            }
        }
        C189AuthProvider.accessToken = "c189-token"
        val features = CloudProviderFeatures.from(C189ApiClient(http))
        assertTrue(features.supportsRemoteSearch("-11"))
        assertTrue(features.supportsRemoteSearch("sub-9"))

        val all = searchCloudRemote(
            query = "合集",
            root = "sub-9",
            rootLabel = "子目录",
            searchPage = { q, cursor -> features.searchPersonalPage(q, "sub-9", CloudSearchCategory.All, cursor) },
            onProgress = {},
        )
        assertEquals(2, queries.size)
        assertEquals("sub-9", queries[0]["folderId"])
        assertEquals("1", queries[0]["recursive"])
        assertEquals("0", queries[0]["fileType"])
        assertEquals(listOf("d1", "f1", "f2"), all.hits.map { it.file.id })
        assertEquals(listOf("sub-9", "sub-10", "sub-11"), all.hits.map { it.file.parentId })

        features.searchPersonalPage("合集", "sub-9", CloudSearchCategory.Folder)
        assertEquals("2", queries.last()["fileType"])
        features.searchPersonalPage("合集", "sub-9", CloudSearchCategory.Video)
        assertEquals("1", queries.last()["fileType"])
    }

    @Test
    fun fallbackDropsToTreeSearchOnFirstPageErrorButStopsOnAuthFailure() = runBlocking {
        var treeReads = 0
        val fallback = searchCloudWithFallback(
            query = "电影",
            root = "0",
            rootLabel = "网盘",
            read = {
                treeReads++
                listOf(CloudRemoteFile("v1", "电影.mp4", false, parentId = "0"))
            },
            onProgress = {},
            remoteSearchPage = { _, _ -> error("搜索接口暂不可用") },
        )
        assertFalse(fallback.serverSearch)
        assertEquals(1, treeReads)
        assertEquals(listOf("v1"), fallback.hits.map { it.file.id })

        var authFallbackReads = 0
        val authFailure = runCatching {
            searchCloudWithFallback(
                query = "电影",
                root = "0",
                rootLabel = "网盘",
                read = {
                    authFallbackReads++
                    emptyList()
                },
                onProgress = {},
                remoteSearchPage = { _, _ -> throw CloudSearchHttpException(401) },
            )
        }.exceptionOrNull()
        assertTrue(authFailure is CloudSearchHttpException)
        assertEquals(0, authFallbackReads)
    }

    @Test
    fun completeFlatDirectoryCacheSkipsRemoteSearchAndSecondPageFailureKeepsFirstPageHits() = runBlocking {
        val cache = CloudDirectorySearchCache()
        cache.put("10", listOf(CloudRemoteFile("f1", "课件.pdf", false, parentId = "10")))
        var remoteCalls = 0
        val cached = searchCloudWithFallback(
            query = "课件",
            root = "10",
            rootLabel = "当前目录",
            read = { error("不应访问网络") },
            onProgress = {},
            cache = cache,
            remoteSearchPage = { _, _ ->
                remoteCalls++
                CloudRemoteSearchPage(emptyList())
            },
        )
        assertEquals(0, remoteCalls)
        assertEquals(listOf("f1"), cached.hits.map { it.file.id })

        val partial = searchCloudRemote(
            query = "电影",
            root = "0",
            rootLabel = "网盘",
            searchPage = { _, cursor ->
                if (cursor == null) {
                    CloudRemoteSearchPage(listOf(CloudRemoteFile("1", "电影1.mp4", false, parentId = "0")), nextCursor = "p2")
                } else {
                    error("下一页超时")
                }
            },
            onProgress = {},
        )
        assertTrue(partial.serverSearch)
        assertEquals(listOf("1"), partial.hits.map { it.file.id })
        assertEquals(1, partial.failedFolders)
        assertEquals(1, partial.issues.size)
    }

    @Test
    fun pan115SearchProtocolBuildsParamsAndExtractsParentsAndPickCodes() {
        val params = Pan115Protocol.searchParams("  电影 ", "dir:456", offset = 100, limit = 100)
        assertEquals("1", params["aid"])
        assertEquals("456", params["cid"])
        assertEquals("电影", params["search_value"])
        assertEquals("100", params["offset"])
        assertEquals("100", params["limit"])
        assertEquals("json", params["format"])

        val page = Pan115Protocol.searchPage(
            JSONObject(
                """{"state":true,"count":3,"data":[{"fid":"1001","cid":"888","n":"电影.mp4","pc":"pk1","s":2048},{"cid":"2002","pid":"0","n":"电影目录"}]}""",
            ),
            defaultParent = "0",
            offset = 0,
            limit = 100,
        )
        assertEquals(2, page.entries.size)
        assertEquals("1001", page.entries[0].file.path)
        assertEquals("pk1", page.entries[0].pickCode)
        assertEquals("dir:888", page.entries[0].parentId)
        assertFalse(page.entries[0].file.isDirectory)
        assertEquals("dir:2002", page.entries[1].file.path)
        assertTrue(page.entries[1].file.isDirectory)
        assertEquals("0", page.entries[1].parentId)
        assertEquals("2", page.next)
    }

    @Test
    fun xunleiSearchProtocolBuildsGatewayParamsValidatesCodeAndParsesEntries() {
        val params = XunleiDriveProtocol.searchParams(
            keyword = "剧集",
            parent = "dir-a",
            cursor = "tok-1",
            userId = "u-42",
            onlyFolders = true,
        )
        assertEquals("剧集", params["keyword"])
        assertEquals("dir-a", params["parent_id"])
        assertEquals("tok-1", params["page_token"])
        assertEquals("u-42", params["user_id"])
        assertEquals("*", params["space"])
        assertEquals("FOLDER", params["type"])

        val data = XunleiDriveProtocol.checked(
            200,
            JSONObject(
                """{"code":0,"data":{"next_page_token":"tok-2","files":[{"id":"f1","name":"剧集1.mkv","kind":"drive#file","size":4096,"parent_id":"dir-a"},{"id":"d1","name":"剧集合集","kind":"drive#folder","parent_id":""}]}}""",
            ),
        )
        val page = XunleiDriveProtocol.searchPage(data, defaultParent = "", cursor = "tok-1")
        assertEquals(listOf("f1", "d1"), page.entries.map { it.file.path })
        assertEquals(listOf(false, true), page.entries.map { it.file.isDirectory })
        assertEquals(listOf("dir-a", ""), page.entries.map { it.parentId })
        assertEquals("tok-2", page.next)

        val failed = runCatching {
            XunleiDriveProtocol.checked(200, JSONObject("""{"code":500,"message":"search unavailable"}"""))
        }
        assertTrue(failed.isFailure)
    }

    @Test
    fun guangyaSearchProtocolBuildsBodyAndParsesSubfolderResults() {
        val rootBody = GuangyaProtocol.searchRequestBody("  纪录片 ", "root", page = 0, pageSize = 100)
        assertEquals("纪录片", rootBody.getString("name"))
        assertEquals(0, rootBody.getInt("page"))
        assertEquals(100, rootBody.getInt("pageSize"))
        assertFalse(rootBody.has("parentId"))

        val subBody = GuangyaProtocol.searchRequestBody("纪录片", "gy-dir-9", page = 1, pageSize = 50)
        assertEquals("gy-dir-9", subBody.getString("parentId"))
        assertEquals(1, subBody.getInt("page"))

        val page = GuangyaProtocol.searchPage(
            JSONObject(
                """{"total":3,"list":[{"fileId":"g1","fileName":"纪录片.mp4","resType":1,"fileSize":1024,"parentId":"gy-dir-9"},{"fileId":"g2","fileName":"纪录片合集","resType":2}]}""",
            ),
            defaultParent = "root",
            pageNumber = 0,
            pageSize = 2,
        )
        assertEquals(listOf("g1", "g2"), page.entries.map { it.file.path })
        assertEquals(listOf(false, true), page.entries.map { it.file.isDirectory })
        assertEquals(listOf("gy-dir-9", "root"), page.entries.map { it.parentId })
        assertTrue(page.hasMore)
        assertEquals(3L, page.total)
    }

    private fun mockHttp(respond: (Request) -> String): OkHttpClient =
        OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            Response.Builder()
                .request(request)
                .protocol(Protocol.HTTP_1_1)
                .code(200)
                .message("OK")
                .body(respond(request).toResponseBody())
                .build()
        }.build()

    private fun readJsonBody(request: Request): JSONObject {
        val buffer = Buffer()
        request.body?.writeTo(buffer)
        return runCatching { JSONObject(buffer.readUtf8()) }.getOrElse { JSONObject() }
    }
}
