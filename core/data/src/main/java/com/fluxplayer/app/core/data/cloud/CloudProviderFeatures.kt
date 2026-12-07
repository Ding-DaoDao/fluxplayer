package com.fluxplayer.app.core.data.cloud

import com.fluxplayer.app.core.data.CloudHttpClient
import com.fluxplayer.app.core.data.aliyun.AliyunApiClient
import com.fluxplayer.app.core.data.cloud189.C189ApiClient
import com.fluxplayer.app.core.data.guangya.GuangyaApiClient
import com.fluxplayer.app.core.data.guangya.GuangyaProtocol
import com.fluxplayer.app.core.data.pan123.Pan123ApiClient
import com.fluxplayer.app.core.data.persondrive.Pan115ApiClient
import com.fluxplayer.app.core.data.persondrive.XunleiApiClient
import com.fluxplayer.app.core.data.quark.QuarkApiClient
import com.fluxplayer.app.core.data.yun139.Yun139ApiClient
import com.fluxplayer.app.core.data.yun139.Yun139AuthProvider
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlinx.coroutines.delay
import org.json.JSONArray
import org.json.JSONObject

/** 分享文件直链：URL 已按来源注册好播放头，可直接交给播放器或下载器。 */
data class CloudShareSource(val url: String, val headers: Map<String, String>)

/** 分享直下用的客户端标识（与 wenxi 的 `_shareDownload` 保持一致）。 */
private const val QUARK_SHARE_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Safari/537.36 QuarkPC/6.9.7.761 QuarkCloudDrive/6.9.7.761 quark-cloud-drive/2.5.40"
private const val UC_SHARE_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) uc-cloud-drive/1.8.8 Chrome/100.0.4896.160 Electron/18.3.5.16-b62cf9c50d Safari/537.36 Channel/ucpan_other_ch"

/** 把列表项的元数据（etag/s3keyFlag）还原成 123 下载接口需要的条目。 */
private fun pan123Item(file: CloudRemoteFile): com.fluxplayer.app.core.data.pan123.Pan123FileItem {
    val metadata = runCatching { JSONObject(file.token) }.getOrElse { JSONObject() }
    return com.fluxplayer.app.core.data.pan123.Pan123FileItem(
        fileId = file.id,
        fileName = file.name,
        type = if (file.directory) 1 else 0,
        size = file.size,
        etag = metadata.optString("etag"),
        raw = metadata.optJSONObject("raw"),
        s3keyFlag = metadata.optString("s3"),
        downloadUrl = metadata.optString("downloadUrl"),
        createAt = "",
        trashedAt = "",
        starredStatus = 0,
        parentFileId = file.parentId,
    )
}

/** 扩展功能复用当前浏览器的客户端和登录态，避免维护第二份账号凭据。 */
class CloudProviderFeatures private constructor(
    val provider: String,
    internal val call: suspend (String, JSONObject?, Map<String, String>, Map<String, String>) -> JSONObject,
    internal val driveId: () -> String = { "" },
    private val folderLoader: suspend (String, Int) -> Pair<List<CloudRemoteFile>, Boolean>,
    private val legacyShare: CloudShareGateway? = null,
    private val resolvePersonal: suspend (CloudRemoteFile) -> String,
    internal val httpClient: okhttp3.OkHttpClient = CloudHttpClient.DEFAULT,
    internal val mediaHeaders: () -> Map<String, String> = { emptyMap() },
    private val resolveDownload: suspend (CloudRemoteFile) -> String = resolvePersonal,
    private val searchAccount: () -> String = { "" },
    internal val manageFiles: suspend (List<CloudRemoteFile>, String?) -> Unit = { _, _ -> error("当前网盘不支持批量管理") },
    private val renameFile: (suspend (CloudRemoteFile, String) -> Unit)? = null,
    private val copyFiles: (suspend (List<CloudRemoteFile>, String) -> Unit)? = null,
    private val downloadHeaders: (String) -> Map<String, String> = { emptyMap() },
    /** 上传/新建/转存等扩展入口：个人盘只提供选中后的批量文件操作。 */
    val supportsExtendedMenu: Boolean = true,
    /** 独立控制上传入口：支持上传但尚未支持分享的网盘可单独开启。 */
    val supportsUpload: Boolean = supportsExtendedMenu,
    private val remoteSearcher: (suspend (keyword: String, rootId: String, category: CloudSearchCategory, cursor: String?) -> CloudRemoteSearchPage)? = null,
    private val supportsSubfolderRemoteSearch: Boolean = false,
) {
    val supportsRename: Boolean get() = renameFile != null
    val supportsCopy: Boolean get() = copyFiles != null
    fun supportsRemoteSearch(root: String): Boolean =
        remoteSearcher != null && (supportsSubfolderRemoteSearch || root == rootId)

    suspend fun searchPersonalPage(
        keyword: String,
        root: String,
        category: CloudSearchCategory,
        cursor: String? = null,
    ): CloudRemoteSearchPage {
        checkAccount()
        val searcher = requireNotNull(remoteSearcher) { "当前网盘暂不支持服务端搜索" }
        return searcher(keyword, root, category, cursor)
    }

    val accountId = com.fluxplayer.app.core.common.CloudAccountIdentity.active(provider)
    internal fun checkAccount() {
        check(accountId == com.fluxplayer.app.core.common.CloudAccountIdentity.active(provider)) { "账号已切换，请重新打开操作界面" }
    }
    companion object {
        private fun parsePageCursor(cursor: String?): Pair<Int, Int> {
            val parts = cursor?.split(':').orEmpty()
            val page = parts.getOrNull(0)?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val consumed = parts.getOrNull(1)?.toIntOrNull()?.coerceAtLeast(0) ?: 0
            return page to consumed
        }

        private fun formatPageCursor(nextPage: Int, consumed: Int): String = "$nextPage:$consumed"

        fun from(client: AliyunApiClient) = CloudProviderFeatures("alipan", { path, body, _, headers ->
            client.featureRequest(path, body ?: JSONObject(), headers)
        }, { client.driveId }, { parent, page ->
            // 阿里使用游标分页，目标目录直接走独立的完整读取流程。
            val result = mutableListOf<CloudRemoteFile>()
            var marker: String? = null
            val markers = mutableSetOf<String>()
            do {
                val listing = client.listFiles(parent, nextMarker = marker).getOrThrow()
                result.addAll(listing.items.map { CloudRemoteFile(it.fileId, it.fileName, it.type == "folder", it.size, parentId = parent) })
                marker = listing.nextMarker.takeIf { it.isNotBlank() }
                check(marker == null || markers.add(marker)) { "目录分页重复，请重试" }
                check(markers.size < 200) { "目录过大，请缩小范围" }
            } while (marker != null)
            result to false
        }, resolvePersonal = { file -> client.getDownloadUrl(file.id).getOrThrow() }, httpClient = client.featureHttpClient, searchAccount = { client.driveId }, manageFiles = { files, target -> client.manageFiles(files.map { it.id }, target).getOrThrow() }, renameFile = { file, name -> check(client.renameFile(file.id, name).getOrThrow()) { "阿里云盘未确认重命名" } }, copyFiles = { files, target -> files.forEach { check(client.copyFile(it.id, target).getOrThrow()) { "阿里云盘未确认复制" } } }, remoteSearcher = { keyword, _, category, cursor ->
            val listing = client.searchFiles(keyword, nextMarker = cursor, onlyFolders = category == CloudSearchCategory.Folder).getOrThrow()
            CloudRemoteSearchPage(
                files = listing.items.map {
                    CloudRemoteFile(
                        it.fileId,
                        it.fileName,
                        it.type == "folder",
                        it.size,
                        parentId = it.parentFileId.ifBlank { "root" },
                        thumbnailUrl = it.thumbnail.ifBlank { null },
                        lastModified = it.updatedAt.ifBlank { it.createdAt },
                    )
                },
                nextCursor = listing.nextMarker.takeIf { it.isNotBlank() },
            )
        })

        /** [type] 必须与 client 的来源一致；默认直接取客户端来源，避免两处传参不一致。 */
        fun from(client: QuarkApiClient, type: String = client.provider) = CloudProviderFeatures(type, { path, body, query, headers ->
            client.featureRequest(path, body, query, headers)
        }, folderLoader = { parent, page ->
            val items = client.listFiles(parent, page).getOrThrow()
            items.map { CloudRemoteFile(it.fid, it.fileName, it.dir, it.size, parentId = parent, thumbnailUrl = it.thumbnail.ifBlank { null }) } to (items.size >= client.pageSize)
        }, resolvePersonal = { file -> client.resolvePlaybackUrl(file.id, file.name) }, httpClient = client.featureHttpClient, mediaHeaders = { client.featureHeaders() }, resolveDownload = { client.getDownloadUrl(it.id).getOrThrow() }, searchAccount = {
            val cookie = client.getCookie()
            val identity = Regex("(?:^|;\\s*)(__uid|__pus)=([^;]+)").findAll(cookie).associate { it.groupValues[1] to it.groupValues[2] }.toSortedMap().entries.joinToString(";") { "${it.key}=${it.value}" }
            identity.ifBlank { cookie }
        }, manageFiles = { files, target ->
            check((if (target == null) client.deleteFiles(files.map { it.id }) else client.moveFiles(files.map { it.id }, target)).getOrThrow()) { "网盘未确认文件操作" }
        }, renameFile = { file, name -> check(client.renameFile(file.id, name).getOrThrow()) { "夸克网盘未确认重命名" } }, remoteSearcher = { keyword, _, _, cursor ->
            val (page, prevConsumed) = parsePageCursor(cursor)
            val (items, total) = client.searchFiles(keyword, page = page, size = client.pageSize).getOrThrow()
            val consumed = prevConsumed + items.size
            val hasMore = items.isNotEmpty() && if (total >= 0) consumed < total else items.size >= client.pageSize
            CloudRemoteSearchPage(
                files = items.map {
                    CloudRemoteFile(
                        it.fid,
                        it.fileName,
                        it.dir,
                        it.size,
                        parentId = it.pdirFid.ifBlank { "0" },
                        thumbnailUrl = it.thumbnail.ifBlank { null },
                        lastModified = it.updatedAt.takeIf { ts -> ts > 0 }?.toString().orEmpty(),
                    )
                },
                nextCursor = if (hasMore) formatPageCursor(page + 1, consumed) else null,
            )
        })

        fun from(client: Pan123ApiClient) = CloudProviderFeatures("pan123", { path, body, query, _ ->
            client.featureRequest(path, body, query)
        }, folderLoader = { parent, startPage ->
            // 游标模式与页码模式都支持：有服务端游标就用游标，否则按页码递增
            val result = mutableListOf<CloudRemoteFile>()
            val seen = mutableSetOf<String>()
            val seenCursors = mutableSetOf<String>()
            var page = startPage
            var cursor: String? = null
            var finished = false
            var rounds = 0
            while (!finished) {
                check(rounds++ < 200) { "目录过大，请缩小范围" }
                val listing = client.listFiles(parentFileId = parent, page = page, next = cursor).getOrThrow()
                val unique = listing.items.filter { seen.add(it.fileId) }
                check(unique.isNotEmpty() || !listing.hasMore) { "目录分页重复，请刷新" }
                result.addAll(unique.map { CloudRemoteFile(it.fileId, it.fileName, it.isDirectory, it.size, jsonObject("etag" to it.etag, "s3" to it.s3keyFlag, "downloadUrl" to it.downloadUrl, "raw" to it.raw).toString(), parent, thumbnailUrl = it.thumbnailUrl, lastModified = it.createAt) })
                if (!listing.hasMore) {
                    finished = true
                } else {
                    listing.nextCursor?.let { next ->
                        check(seenCursors.add(next)) { "目录分页重复，请重试" }
                        cursor = next
                    }
                    page += 1
                }
            }
            result to false
        }, legacyShare = Pan123ShareGateway(client), resolvePersonal = { file ->
            // 与浏览器下载链路一致：fileDownloadInfo → HEAD 跟随 → CDN 直链
            client.resolveDownloadUrlViaHead(pan123Item(file)).getOrThrow()
        }, httpClient = client.featureHttpClient, searchAccount = { searchTokenAccount(client.getToken().orEmpty()) }, manageFiles = { files, target ->
            check((if (target == null) client.trashFile(files.map(::pan123Item)) else client.moveFiles(files.map { it.id }, target)).getOrThrow()) { "123 未确认文件操作" }
        }, renameFile = { file, name -> check(client.renameFile(file.id, name).getOrThrow()) { "123 云盘未确认重命名" } }, copyFiles = { files, target ->
            check(client.copyFiles(files.map(::pan123Item), target).getOrThrow()) { "123 云盘未确认复制" }
        }, remoteSearcher = { keyword, _, category, cursor ->
            val page = cursor?.takeIf { it.startsWith("p:") }?.removePrefix("p:")?.toIntOrNull()?.coerceAtLeast(1) ?: 1
            val typeFilter = when (category) {
                CloudSearchCategory.Image -> 1
                CloudSearchCategory.Video -> 2
                CloudSearchCategory.Audio -> 3
                CloudSearchCategory.Document -> 4
                CloudSearchCategory.Folder -> 5
                CloudSearchCategory.Archive -> 6
                CloudSearchCategory.Other -> 7
                CloudSearchCategory.All -> null
            }
            val listing = client.listFiles(parentFileId = "0", page = page, searchData = keyword, fileTypeFilter = typeFilter).getOrThrow()
            val nextCursor = when {
                listing.items.isEmpty() || !listing.hasMore -> null
                else -> "p:${page + 1}"
            }
            CloudRemoteSearchPage(
                files = listing.items.map {
                    CloudRemoteFile(
                        it.fileId,
                        it.fileName,
                        it.isDirectory,
                        it.size,
                        jsonObject("etag" to it.etag, "s3" to it.s3keyFlag, "downloadUrl" to it.downloadUrl, "raw" to it.raw).toString(),
                        it.parentFileId.ifBlank { "0" },
                        thumbnailUrl = it.thumbnailUrl,
                        lastModified = it.createAt,
                    )
                },
                nextCursor = nextCursor,
            )
        })

        fun from(client: Yun139ApiClient) = CloudProviderFeatures("yun139", { path, body, _, _ ->
            client.featureRequest(path, body ?: JSONObject())
        }, folderLoader = { parent, _ ->
            val result = mutableListOf<CloudRemoteFile>()
            var cursor: String? = null
            val cursors = mutableSetOf<String>()
            do {
                val listing = client.listFiles(parent, pageCursor = cursor).getOrThrow()
                result.addAll(listing.items.map { CloudRemoteFile(it.fileId, it.fileName, it.isDir, it.fileSize, parentId = parent, thumbnailUrl = it.thumbnailUrl, lastModified = it.lastOpTime.ifBlank { it.createDate }) })
                cursor = listing.nextMarker.takeIf { it.isNotBlank() && it != "null" }
                check(cursor == null || cursors.add(cursor)) { "目录分页重复，请重试" }
                check(cursors.size < 200) { "目录过大，请缩小范围" }
            } while (cursor != null)
            result to false
        }, resolvePersonal = { file -> client.getDownloadUrl(file.id, file.name).getOrThrow() }, httpClient = client.featureHttpClient, searchAccount = { Yun139AuthProvider.phoneNumber.ifBlank { Yun139AuthProvider.userDomainId }.ifBlank { Yun139AuthProvider.authorization } }, manageFiles = { files, target ->
            check((if (target == null) client.deleteFiles(files.map { it.id }) else client.moveFiles(files.map { it.id }, target)).getOrThrow()) { "移动未确认文件操作" }
        }, renameFile = { file, name -> check(client.renameFile(file.id, name).getOrThrow()) { "移动云盘未确认重命名" } }, copyFiles = { files, target ->
            check(client.copyFiles(files.map { it.id }, target).getOrThrow()) { "移动云盘未确认复制" }
        }, remoteSearcher = { keyword, _, _, cursor ->
            val listing = client.searchFiles(keyword, pageCursor = cursor).getOrThrow()
            CloudRemoteSearchPage(
                files = listing.items.map {
                    CloudRemoteFile(
                        it.fileId,
                        it.fileName,
                        it.isDir,
                        it.fileSize,
                        parentId = it.parentFileId.ifBlank { "/" },
                        thumbnailUrl = it.thumbnailUrl,
                        lastModified = it.lastOpTime.ifBlank { it.createDate },
                    )
                },
                nextCursor = listing.nextMarker.takeIf { it.isNotBlank() },
            )
        })

        fun from(client: C189ApiClient) = CloudProviderFeatures("cloud189", { path, body, query, headers ->
            val params = body?.let { json -> json.keys().asSequence().associateWith { json.get(it).toString() } } ?: query
            client.featureRequest(path, params, body != null, headers)
        }, folderLoader = { parent, _ ->
            val pageSize = 100
            val result = mutableListOf<CloudRemoteFile>()
            val seen = mutableSetOf<String>()
            var finished = false
            for (page in 1..200) {
                val listing = client.listFiles(folderId = parent, pageNum = page, pageSize = pageSize).getOrThrow()
                val unique = listing.items.filter { seen.add(it.id) }
                result.addAll(unique.map { CloudRemoteFile(it.id, it.name, it.isDir, it.size, parentId = parent, thumbnailUrl = it.thumbnailUrl, lastModified = it.lastOpTime.ifBlank { it.createDate }) })
                // 用实际累计数量判断，服务端缩小每页数量时也不会漏掉后面的文件。
                finished = if (listing.totalCount > 0) result.size >= listing.totalCount else listing.items.size < pageSize
                if (finished) break
                check(unique.isNotEmpty()) { "天翼目录分页未完整返回，请刷新重试" }
            }
            check(finished) { "目录过大，请缩小范围" }
            result to false
        }, legacyShare = C189ShareGateway(client), resolvePersonal = { file -> client.getDownloadUrl(file.id).getOrThrow() }, httpClient = client.featureHttpClient, searchAccount = { com.fluxplayer.app.core.data.cloud189.C189AuthProvider.searchIdentity }, manageFiles = { files, target ->
            val entries = files.map { com.fluxplayer.app.core.data.cloud189.C189FileItem(it.id, it.name, it.directory, it.size) }
            check((if (target == null) client.deleteFiles(entries) else client.moveFiles(entries, target)).getOrThrow()) { "天翼未确认文件操作" }
        }, renameFile = { file, name -> check(client.renameFile(file.id, name, file.directory).getOrThrow()) { "天翼云盘未确认重命名" } }, copyFiles = { files, target ->
            val entries = files.map { com.fluxplayer.app.core.data.cloud189.C189FileItem(it.id, it.name, it.directory, it.size) }
            check(client.copyFiles(entries, target).getOrThrow()) { "天翼云盘未确认复制" }
        }, remoteSearcher = { keyword, root, category, cursor ->
            val pageSize = 100
            val (page, prevConsumed) = parsePageCursor(cursor)
            val fileType = when (category) {
                CloudSearchCategory.All -> "0"
                CloudSearchCategory.Folder -> "2"
                else -> "1"
            }
            val listing = client.searchFiles(filename = keyword, folderId = root, pageNum = page, pageSize = pageSize, fileType = fileType).getOrThrow()
            val consumed = prevConsumed + listing.items.size
            val hasMore = listing.items.isNotEmpty() && if (listing.totalCount > 0) consumed < listing.totalCount else listing.items.size >= pageSize
            CloudRemoteSearchPage(
                files = listing.items.map {
                    CloudRemoteFile(
                        it.id,
                        it.name,
                        it.isDir,
                        it.size,
                        parentId = it.parentId.ifBlank { root },
                        thumbnailUrl = it.thumbnailUrl,
                        lastModified = it.lastOpTime.ifBlank { it.createDate },
                    )
                },
                nextCursor = if (hasMore) formatPageCursor(page + 1, consumed) else null,
            )
        }, supportsSubfolderRemoteSearch = true)

        /** 115 的目录分页用 offset 游标，写操作区分文件 fid 与目录 cid。 */
        fun from(client: Pan115ApiClient) = CloudProviderFeatures(
            "pan115",
            { _, _, _, _ -> error("115 网盘暂不支持分享操作") },
            folderLoader = { parent, _ ->
                val result = mutableListOf<CloudRemoteFile>()
                var cursor = ""
                val cursors = mutableSetOf<String>()
                do {
                    val page = client.list(parent, cursor)
                    result.addAll(page.entries.map { CloudRemoteFile(it.file.path, it.file.name, it.file.isDirectory, it.file.size, it.pickCode, parent, it.file.thumbnailUrl, it.file.lastModified) })
                    cursor = page.next.orEmpty()
                    check(cursor.isEmpty() || cursors.add(cursor)) { "目录分页重复，请重试" }
                    check(cursors.size < 200) { "目录过大，请缩小范围" }
                } while (cursor.isNotEmpty())
                result to false
            },
            resolvePersonal = { file -> client.downloadSpec(file).url },
            resolveDownload = { file -> client.downloadSpec(file).url },
            manageFiles = { files, target -> if (target == null) client.deleteFiles(files) else client.moveFiles(files, target) },
            renameFile = { file, name -> client.renameFile(file, name) },
            copyFiles = { files, target -> client.copyFiles(files, target) },
            downloadHeaders = { url -> client.cachedDownloadHeaders(url) },
            supportsExtendedMenu = false,
            remoteSearcher = { keyword, root, _, cursor ->
                val page = client.searchFiles(keyword, root, cursor.orEmpty())
                CloudRemoteSearchPage(
                    files = page.entries.map {
                        CloudRemoteFile(it.file.path, it.file.name, it.file.isDirectory, it.file.size, it.pickCode, it.parentId.ifBlank { root }, it.file.thumbnailUrl, it.file.lastModified)
                    },
                    nextCursor = page.next,
                )
            },
            supportsSubfolderRemoteSearch = true,
        )

        /** 迅雷：命令式接口（batchMove/batchTrash/PATCH 重命名），根目录 parent_id 为空。 */
        fun from(client: XunleiApiClient) = CloudProviderFeatures(
            "xunlei",
            { _, _, _, _ -> error("迅雷网盘暂不支持分享操作") },
            folderLoader = { parent, _ ->
                val result = mutableListOf<CloudRemoteFile>()
                var cursor = ""
                val cursors = mutableSetOf<String>()
                do {
                    val page = client.list(parent, cursor)
                    result.addAll(page.entries.map { CloudRemoteFile(it.file.path, it.file.name, it.file.isDirectory, it.file.size, it.pickCode, parent, it.file.thumbnailUrl, it.file.lastModified) })
                    cursor = page.next.orEmpty()
                    check(cursor.isEmpty() || cursors.add(cursor)) { "目录分页重复，请重试" }
                    check(cursors.size < 200) { "目录过大，请缩小范围" }
                } while (cursor.isNotEmpty())
                result to false
            },
            resolvePersonal = { file -> client.downloadSpec(file).url },
            resolveDownload = { file -> client.downloadSpec(file).url },
            manageFiles = { files, target -> if (target == null) client.deleteFiles(files) else client.moveFiles(files, target) },
            renameFile = { file, name -> client.renameFile(file, name) },
            copyFiles = { files, target -> client.copyFiles(files, target) },
            downloadHeaders = { url -> client.cachedDownloadHeaders(url) },
            supportsExtendedMenu = false,
            remoteSearcher = { keyword, root, category, cursor ->
                val page = client.searchFiles(keyword, root, cursor.orEmpty(), onlyFolders = category == CloudSearchCategory.Folder)
                CloudRemoteSearchPage(
                    files = page.entries.map {
                        CloudRemoteFile(it.file.path, it.file.name, it.file.isDirectory, it.file.size, it.pickCode, it.parentId.ifBlank { root }, it.file.thumbnailUrl, it.file.lastModified)
                    },
                    nextCursor = page.next,
                )
            },
            supportsSubfolderRemoteSearch = true,
        )

        /** 光鸭：写操作返回异步任务号，客户端等到任务成功才结束。 */
        fun from(client: GuangyaApiClient) = CloudProviderFeatures(
            "guangya",
            { path, body, _, _ -> client.featurePost(path, body ?: JSONObject()) },
            folderLoader = { parent, _ ->
                var state = GuangyaProtocol.Page(emptyList(), hasMore = true)
                var pageNumber = 0
                while (state.hasMore) {
                    state = GuangyaProtocol.appendPage(state.files, client.list(parent, pageNumber))
                    pageNumber += 1
                    check(pageNumber < 200) { "目录过大，请缩小范围" }
                }
                state.files.map { CloudRemoteFile(it.path, it.name, it.isDirectory, it.size, parentId = parent, thumbnailUrl = it.thumbnailUrl, lastModified = it.lastModified) } to false
            },
            resolvePersonal = { file -> client.downloadUrl(file.id) },
            resolveDownload = { file -> client.downloadUrl(file.id) },
            manageFiles = { files, target -> if (target == null) client.deleteFiles(files) else client.moveFiles(files, target) },
            renameFile = { file, name -> client.renameFile(file, name) },
            copyFiles = { files, target -> client.copyFiles(files, target) },
            downloadHeaders = { GuangyaProtocol.playbackHeaders },
            supportsExtendedMenu = false,
            supportsUpload = true,
            remoteSearcher = { keyword, root, _, cursor ->
                val pageSize = 100
                val (pageNum, prevConsumed) = parsePageCursor(cursor)
                val page = client.searchFiles(keyword, root, pageNum - 1, pageSize)
                val consumed = prevConsumed + page.entries.size
                val hasMore = page.entries.isNotEmpty() && if (page.total >= 0) consumed < page.total else page.hasMore
                CloudRemoteSearchPage(
                    files = page.entries.map {
                        CloudRemoteFile(it.file.path, it.file.name, it.file.isDirectory, it.file.size, parentId = it.parentId.ifBlank { root }, thumbnailUrl = it.file.thumbnailUrl, lastModified = it.file.lastModified)
                    },
                    nextCursor = if (hasMore) formatPageCursor(pageNum + 1, consumed) else null,
                )
            },
            supportsSubfolderRemoteSearch = true,
        )
    }

    /** 只暴露不可逆的账号空间摘要，不把令牌和 Cookie 写入历史键。 */
    fun searchSessionKey(): String = java.security.MessageDigest.getInstance("SHA-256")
        .digest("$provider\u0000$accountId\u0000${searchAccount()}\u0000${driveId()}".toByteArray())
        .joinToString("") { "%02x".format(it) }

    val rootId: String get() = when (provider) {
        "alipan" -> "root"
        "yun139" -> "/"
        "cloud189" -> "-11"
        "xunlei" -> ""
        "guangya" -> "root"
        else -> "0"
    }

    /** 下载器只拿到 URL：按 URL 补齐网盘自己签发的头（115/迅雷的 CDN Cookie 就靠这里带）。 */
    fun downloadHeadersFor(url: String): Map<String, String> = fileHeaders() + downloadHeaders(url)

    suspend fun listFolders(parent: String): List<CloudRemoteFile> {
        checkAccount()
        return listPersonalFiles(parent).filter { it.directory }
    }

    suspend fun listPersonalFiles(parent: String): List<CloudRemoteFile> {
        checkAccount()
        val result = mutableListOf<CloudRemoteFile>()
        val seen = mutableSetOf<String>()
        for (page in 1..200) {
            val (items, more) = folderLoader(parent, page)
            val unique = items.filter { seen.add(it.id) }
            check(unique.isNotEmpty() || !more) { "目标目录分页重复，请刷新" }
            result.addAll(unique)
            if (!more) return result
        }
        error("目录过大，请缩小范围")
    }

    internal suspend fun post(path: String, body: JSONObject): JSONObject { checkAccount(); return call(path, body, emptyMap(), emptyMap()) }
    internal suspend fun get(path: String, query: Map<String, String>, headers: Map<String, String> = emptyMap()): JSONObject { checkAccount(); return call(path, null, query, headers) }
    internal fun data(json: JSONObject): JSONObject = json.optJSONObject("data") ?: json

    suspend fun createShare(files: List<CloudRemoteFile>, options: CloudShareOptions): CloudCreatedShare {
        checkAccount()
        require(files.isNotEmpty()) { "请先选择文件" }
        require(options.expiryDays == null || options.expiryDays > 0) { "分享有效期无效" }
        val ids = files.map { it.id }
        val password = options.password
        return when (provider) {
            "alipan" -> {
                val json = post(
                    "/adrive/v2/share_link/create",
                    jsonObject(
                        "drive_id" to driveId(),
                        "file_id_list" to ids,
                        "share_name" to options.title,
                        "share_pwd" to password,
                        "expiration" to expiration(options.expiryDays),
                    ),
                )
                CloudCreatedShare(json.optString("share_url").ifBlank { "https://www.alipan.com/s/${json.requiredString("share_id")}" }, json.optString("share_pwd", password))
            }
            "quark", "uc" -> {
                require(options.expiryDays in listOf(null, 1, 7, 30)) { "有效期支持 1、7、30 天或永久" }
                val body = jsonObject(
                    "fid_list" to ids,
                    "title" to options.title,
                    "url_type" to if (password.isBlank()) 1 else 2,
                    "expired_type" to when (options.expiryDays) {
                        1 -> 2
                        7 -> 3
                        30 -> 4
                        else -> 1
                    },
                )
                if (password.isNotBlank()) body.put("passcode", password)
                if (provider == "quark") body.put("support_error_code", JSONArray(listOf("41060"))) else body.put("public_search", false)
                val task = pollTask(data(post("share", body)).requiredString("task_id"))
                val shareId = task.requiredString("share_id")
                val share = data(post("share/password", jsonObject("share_id" to shareId)))
                CloudCreatedShare(share.optString("share_url").ifBlank { "https://${if (provider == "uc") "drive.uc.cn" else "pan.quark.cn"}/s/$shareId" }, share.optString("passcode").ifBlank { password })
            }
            "pan123" -> {
                val body = jsonObject(
                    "driveId" to 0,
                    "fileIdList" to ids.joinToString(","),
                    "expiration" to pan123Expiration(options.expiryDays),
                    "shareName" to options.title,
                    "sharePwd" to password,
                    "event" to "shareCreate",
                    "fileNum" to files.size,
                    "isPayShare" to false,
                    "renameVisible" to false,
                    "shareModality" to 4,
                    "trafficLimitSwitch" to 1,
                    "trafficSwitch" to 1,
                    "fillPwdSwitch" to 0,
                )
                val share = data(post("share/create", body))
                val links = share.optJSONObject("shareLinkList")
                val key = share.optString("ShareKey").ifBlank { share.optString("shareKey") }
                val url = links?.optJSONArray("list")?.optString(0).orEmpty()
                    .ifBlank { links?.optString("standBy").orEmpty() }
                    .ifBlank { "https://www.123865.com/s/$key" }
                CloudCreatedShare(url, password)
            }
            "cloud189" -> {
                require(options.expiryDays in listOf(null, 1, 7)) { "天翼分享有效期支持 1、7 天或永久" }
                require(password.isBlank()) { "天翼访问码由服务器生成，请留空" }
                val params = mapOf("shareType" to "3", "expireTime" to (options.expiryDays ?: 2099).toString())
                val share = if (ids.size == 1) {
                    get("share/createShareLink.action", params + ("fileId" to ids.single())).objects("shareLinkList").firstOrNull() ?: error("天翼未返回分享链接")
                } else {
                    data(post("share/createBatchShare.action", jsonObject("fileIdList" to ids, "shareType" to 3, "expireTime" to (options.expiryDays ?: 2099))))
                }
                CloudCreatedShare(share.requiredString("url"), share.requiredString("accessCode"))
            }
            "yun139" -> {
                require(options.expiryDays in listOf(null, 1, 7, 30)) { "移动分享有效期支持 1、7、30 天或永久" }
                require(password.isBlank()) { "移动提取码由服务器生成，请留空" }
                val req = jsonObject(
                    "subLinkType" to 0, "encrypt" to 1, "coIDLst" to files.filterNot { it.directory }.map { it.id },
                    "caIDLst" to files.filter { it.directory }.map { it.id }, "pubType" to 1, "dedicatedName" to options.title,
                    "periodUnit" to 1, "viewerLst" to emptyList<String>(), "extInfo" to jsonObject("isWatermark" to 0, "shareChannel" to "3001"),
                    "commonAccountInfo" to mobileAccount(),
                )
                options.expiryDays?.let { req.put("period", it) }
                val result = data(post("https://yun.139.com/orchestration/personalCloud-rebuild/outlink/v1.0/getOutLink", jsonObject("getOutLinkReq" to req)))
                val share = result.objects("getOutLinkResSet").firstOrNull()
                    ?: result.optJSONObject("getOutLinkRes")?.objects("getOutLinkResSet")?.firstOrNull() ?: error("移动未返回分享链接")
                CloudCreatedShare(share.optString("linkUrl").ifBlank { share.requiredString("shareUrl") }, share.optString("passwd"))
            }
            else -> error("未知网盘")
        }.also { require(it.url.startsWith("https://") || it.url.startsWith("http://")) { "网盘返回的分享地址无效" } }
    }

    internal suspend fun pollTask(id: String): JSONObject {
        checkAccount()
        repeat(40) { attempt ->
            val task = data(get("task", mapOf("task_id" to id, "retry_index" to attempt.toString())))
            val status = task.optInt("status", task.optInt("task_status", 0))
            check(task.optInt("status") !in listOf(3, 4) && task.optInt("task_status") !in listOf(3, 4)) { task.optString("message", "网盘任务失败") }
            if (status == 2 || task.optInt("task_status") == 2 || task.optLong("finished_at") > 0) return task
            delay(750)
        }
        error("网盘任务超时，请刷新目标目录确认结果")
    }

    suspend fun openShare(text: String, password: String): CloudShareSession {
        checkAccount()
        legacyShare?.let { return it.open(text, password) }
        if (provider == "yun139") return mobileOpenShare(text, password)
        val domains = when (provider) {
            "alipan" -> "(?:www\\.)?(?:alipan\\.com|aliyundrive\\.com)"
            "quark" -> "pan\\.quark\\.cn"
            "uc" -> "drive\\.uc\\.cn"
            "yun139" -> "(?:yun\\.139\\.com|caiyun\\.139\\.com)"
            else -> error("请使用当前网盘已有的分享转存入口")
        }
        val id = Regex("https?://$domains/(?:s|t)/([A-Za-z0-9_-]+)", RegexOption.IGNORE_CASE).find(text)?.groupValues?.get(1)
            ?: error("请输入当前网盘的有效分享链接")
        val pwd = password.ifBlank { Regex("(?:提取码|访问码|密码|pwd=|password=|passcode=)[:：\\s]*([A-Za-z0-9]+)").find(text)?.groupValues?.get(1).orEmpty() }
        return when (provider) {
            "alipan" -> {
                val json = post("/v2/share_link/get_share_token", jsonObject("share_id" to id, "share_pwd" to pwd))
                CloudShareSession(id, pwd, json.requiredString("share_token"), "root")
            }
            "quark", "uc" -> {
                val body = jsonObject("pwd_id" to id, "passcode" to pwd)
                body.put(if (provider == "quark") "support_visit_limit_private_share" else "share_for_transfer", true)
                val json = data(post("share/sharepage/token", body))
                CloudShareSession(id, pwd, json.requiredString("stoken"), json.optString("first_fid").ifBlank { if (provider == "quark") "" else "0" })
            }
            else -> CloudShareSession(id, pwd, rootId = "root")
        }
    }

    /** 阿里的分享 token 约两小时过期，每次列表/转存前重取（wenxi 同款）；取不到就如实报错，不拿旧 token 掩盖。 */
    private suspend fun alipanShareToken(session: CloudShareSession): String {
        val token = runCatching {
            post("/v2/share_link/get_share_token", jsonObject("share_id" to session.id, "share_pwd" to session.password))
                .requiredString("share_token")
        }.getOrElse { error("阿里未返回分享凭据，请检查提取码或重新打开分享：${it.message}") }
        return token
    }

    suspend fun listShare(session: CloudShareSession, parentId: String): List<CloudRemoteFile> {
        checkAccount()
        legacyShare?.let { return it.list(session, parentId) }
        val result = mutableListOf<CloudRemoteFile>()
        val seen = mutableSetOf<String>()
        var marker = ""
        // 阿里的分享 token 短命，进入目录前先刷一次
        val shareToken = if (provider == "alipan") alipanShareToken(session) else session.token
        repeat(200) { page ->
            val response = when (provider) {
                "alipan" -> call(
                    "/adrive/v2/file/list_by_share",
                    jsonObject(
                        "share_id" to session.id,
                        "parent_file_id" to parentId,
                        "limit" to 100,
                        "marker" to marker,
                        "order_by" to "name",
                        "order_direction" to "ASC",
                    ),
                    emptyMap(),
                    mapOf("X-Share-Token" to shareToken),
                )
                "quark", "uc" -> {
                    // 夸克与 UC 的分享接口参数不同（wenxi quark_uc.dart 的 list 分流）
                    val quark = provider == "quark"
                    val query = buildMap {
                        put("pwd_id", session.id)
                        put("stoken", session.token)
                        put("pdir_fid", parentId)
                        put("_page", (page + 1).toString())
                        put("_size", if (quark) "100" else "50")
                        put("_fetch_total", "1")
                        if (quark) {
                            put("ver", "2")
                            put("_sort", "file_type:asc,file_name:asc")
                            put("force", "0")
                            put("_fetch_banner", "0")
                            put("_fetch_share", "0")
                            put("fetch_relate_conversation", "0")
                        } else {
                            put("entry", "ft")
                            put("fetch_file_list", "1")
                            put("passcode", "")
                            put("_fetch_task", "1")
                            put("_fetch_share", "1")
                            put("_sort", "")
                        }
                    }
                    data(get(if (quark) "share/sharepage/detail" else "transfer_share/detail", query))
                }
                else -> return mobileListShare(session, parentId)
            }
            val array = if (provider == "alipan") {
                response.objects("items")
            } else {
                check(response.has("list") || response.optJSONObject("detail_info")?.has("list") == true) { "分享文件列表不完整" }
                if (response.has("list")) response.objects("list") else response.getJSONObject("detail_info").objects("list")
            }
            val batch = array.map { file ->
                if (provider == "alipan") {
                    CloudRemoteFile(file.requiredString("file_id"), file.requiredString("name"), file.optString("type") == "folder", file.optLong("size"), parentId = parentId)
                } else {
                    CloudRemoteFile(file.requiredString("fid"), file.optString("file_name", file.optString("fname")), file.optBoolean("dir") || file.optInt("dir") == 1 || file.optInt("isdir") == 1, file.optLong("size", file.optLong("fsize")), file.optString("share_fid_token"), parentId)
                }
            }
            val fresh = batch.filter { seen.add(it.id) }
            result.addAll(fresh)
            if (provider == "alipan") {
                val next = response.optString("next_marker")
                if (next.isBlank()) return result
                check(next != marker && fresh.isNotEmpty()) { "阿里分享分页重复，请刷新重试" }
                marker = next
            } else {
                // 夸克每页 100、UC 每页 50；整页重复说明游标没前进，不能当读完静默返回
                val pageSize = if (provider == "quark") 100 else 50
                if (batch.isEmpty()) return result
                check(fresh.isNotEmpty()) { "分享分页重复，请刷新重试" }
                if (batch.size < pageSize) return result
            }
        }
        error("分享目录过大，请缩小范围")
    }

    suspend fun saveShare(session: CloudShareSession, files: List<CloudRemoteFile>, target: String) {
        checkAccount()
        require(files.isNotEmpty()) { "请选择文件" }
        legacyShare?.let {
            it.save(session, files, target)
            return
        }
        when (provider) {
            "alipan" -> {
                val shareToken = alipanShareToken(session)
                files.forEach { file ->
                    val response = call(
                        "/v2/file/copy",
                        jsonObject(
                            "share_id" to session.id,
                            "file_id" to file.id,
                            "to_drive_id" to driveId(),
                            "to_parent_file_id" to target,
                            "auto_rename" to true,
                        ),
                        emptyMap(),
                        mapOf("X-Share-Token" to shareToken),
                    )
                    response.optString("async_task_id").takeIf { it.isNotBlank() }?.let { taskId ->
                        var finished = false
                        for (attempt in 0 until 40) {
                            val task = post("/v2/async_task/get", jsonObject("async_task_id" to taskId))
                            val state = task.optString("state").lowercase(Locale.US)
                            check(state !in setOf("failed", "fail", "cancelled")) { "阿里转存任务失败" }
                            if (state in setOf("succeed", "success")) {
                                finished = true
                                break
                            }
                            delay(750)
                        }
                        check(finished) { "阿里转存超时，请刷新目标目录确认" }
                    }
                    check(response.has("file_id") || response.has("async_task_id")) { "阿里未确认转存结果" }
                }
            }
            "quark", "uc" -> {
                require(files.all { it.token.isNotBlank() }) { "分享凭证缺失，请重新打开链接" }
                quarkUcSave(session, files, target)
            }
            "yun139" -> mobileSaveShare(session, files, target)
        }
    }

    /** 夸克/UC 的转存任务：返回任务结果，`save_as_top_fids` 用于确认文件真的落地。 */
    private suspend fun quarkUcSave(session: CloudShareSession, files: List<CloudRemoteFile>, target: String): JSONObject {
        val task = data(
            post(
                "share/sharepage/save",
                jsonObject(
                    "pwd_id" to session.id,
                    "stoken" to session.token,
                    "pdir_fid" to files.first().parentId,
                    "to_pdir_fid" to target,
                    "fid_list" to files.map { it.id },
                    "fid_token_list" to files.map { it.token },
                    "scene" to "link",
                ),
            ),
        )
        return pollTask(task.requiredString("task_id"))
    }

    /**
     * 分享文件直链（仅夸克/UC 的登录态）：不转存，直接取 CDN 地址。
     *
     * 与 wenxi 的 `tryShareDownload` 同义：任何异常都返回 `null`，由调用方回退到
     * 「转存后播放/下载」——直下接口不可用或凭证过期，不代表分享不可播。
     * 游客（未登录）不走这条路。
     */
    suspend fun shareDirectSource(session: CloudShareSession, file: CloudRemoteFile): CloudShareSource? {
        if (provider !in setOf("quark", "uc") || file.directory) return null
        if (file.token.isBlank() || session.token.isBlank()) return null
        checkAccount()
        val shareUa = if (provider == "uc") UC_SHARE_UA else QUARK_SHARE_UA
        val body = jsonObject(
            "fids" to listOf(file.id),
            "fids_token" to listOf(file.token),
            "pwd_id" to session.id,
            "stoken" to session.token,
        )
        if (provider == "quark") {
            body.put("speedup_session", "")
            body.put("token", "")
        }
        val json = try {
            call(
                "file/download",
                body,
                mapOf("sys" to "win32", "ve" to if (provider == "uc") "1.8.8" else "3.23.2"),
                mapOf("User-Agent" to shareUa),
            )
        } catch (error: Exception) {
            if (error is kotlinx.coroutines.CancellationException) throw error
            return null
        }
        val items = json.optJSONArray("data") ?: return null
        // 一次只请求一个文件：返回多项说明对不上，宁可回退也不要猜。
        if (items.length() != 1) return null
        val item = items.getJSONObject(0)
        if (item.optString("fid") != file.id) return null
        val url = item.optString("download_url").ifBlank { item.optString("url") }
        val uri = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        val domain = if (provider == "uc") ".uc.cn" else ".quark.cn"
        if (uri.scheme !in setOf("http", "https")) return null
        if (uri.host.isNullOrBlank() || !uri.host.endsWith(domain) || uri.userInfo != null) return null
        val size = item.optLong("size", 0)
        if (file.size > 0 && size > 0 && size != file.size) return null
        val headers = mediaHeaders().toMutableMap()
        headers["User-Agent"] = shareUa
        headers["referer"] = if (provider == "uc") "https://drive.uc.cn/" else "https://pan.quark.cn/"
        com.fluxplayer.app.core.common.CloudPlayHeaders.activeProvider = provider
        com.fluxplayer.app.core.common.CloudPlayHeaders.registerFor(provider, uri.host, headers)
        return CloudShareSource(url, headers)
    }

    /**
     * 转存并确认文件已在目标目录可见。
     *
     * 夸克/UC 的任务完成只代表服务端处理完，目录索引会滞后；立即刷新常常看不到文件。
     * 有 `save_as_top_fids` 时按 fid 精确确认，否则退回「新增条目数量」判断。
     * 返回 `false` 表示已提交但索引还没跟上，UI 应提示稍后刷新，而不是当作失败。
     */
    suspend fun saveShareConfirmed(session: CloudShareSession, files: List<CloudRemoteFile>, target: String): Boolean {
        checkAccount()
        require(files.isNotEmpty()) { "请选择文件" }
        val before = listPersonalFiles(target).filter { !it.directory }.map { it.id }.toSet()
        val expected = if (provider in setOf("quark", "uc")) {
            quarkUcSave(session, files, target).optJSONObject("save_as")
                ?.optJSONArray("save_as_top_fids")
                ?.let { array -> (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) } }
                .orEmpty()
        } else {
            saveShare(session, files, target)
            emptyList()
        }
        repeat(8) { attempt ->
            val visible = listPersonalFiles(target).filter { !it.directory }
            val confirmed = if (expected.isNotEmpty()) {
                expected.count { id -> visible.any { it.id == id } }
            } else {
                visible.count { it.id !in before }
            }
            if (confirmed >= files.size) return true
            if (attempt < 7) delay(500)
        }
        return false
    }

    suspend fun upload(parent: String, source: CloudUploadSource) {
        checkAccount()
        require(source.name.isNotBlank() && source.name.none { it == '/' || it == '\\' || it.code < 32 }) { "文件名称无效" }
        val id = CloudProviderUpload(this, httpClient).upload(parent, source)
        repeat(8) {
            val matches = listPersonalFiles(parent).filter { !it.directory && if (id.isNotBlank()) it.id == id else it.name == source.name }
            check(matches.size <= 1) { "上传目录中出现多个同名文件，请刷新确认" }
            if (matches.size == 1) {
                check(matches.single().size == source.size) { "上传后的文件大小不一致，请检查网盘文件" }
                source.onProgress(source.size, source.size)
                return
            }
            delay(750)
        }
        error("上传已提交，网盘仍在处理，请稍后刷新文件列表确认")
    }

    /** 用户明确选择转存后，从目标目录确认新增文件，再交给播放器。 */
    suspend fun transferAndResolve(session: CloudShareSession, file: CloudRemoteFile, target: String, forPlayback: Boolean = true): Pair<String, String> {
        checkAccount()
        require(!file.directory) { "请选择文件" }
        val before = listPersonalFiles(target).map { it.id }.toSet()
        saveShare(session, listOf(file), target)
        repeat(10) {
            val matches = listPersonalFiles(target).filter { !it.directory && it.id !in before && (file.size <= 0 || it.size == file.size) }
            if (matches.size == 1) {
                val actual = matches.single()
                val url = if (forPlayback) resolvePersonal(actual) else resolveDownload(actual)
                if (forPlayback) com.fluxplayer.app.core.common.CloudPlaylistCache.putResolvedUrl(provider, actual.id, url)
                return actual.id to url
            }
            check(matches.size <= 1) { "目标目录同时新增了多个文件，请在网盘中选择转存文件播放" }
            delay(800)
        }
        error("转存已提交，文件暂不可见，请稍后从网盘目录打开")
    }

    suspend fun resolvePersonalFile(id: String, parent: String): String {
        checkAccount()
        val file = listPersonalFiles(parent).singleOrNull { it.id == id && !it.directory } ?: error("文件已移动或删除，请重新从网盘打开")
        return resolvePersonal(file)
    }

    suspend fun resolvePersonalDownload(file: CloudRemoteFile): String {
        checkAccount()
        require(!file.directory) { "文件夹不能直接下载" }
        val complete = if (provider == "pan123" && file.token.isBlank()) listPersonalFiles(file.parentId).single { it.id == file.id } else file
        return resolveDownload(complete)
    }

    suspend fun renamePersonalFile(file: CloudRemoteFile, newName: String) {
        checkAccount()
        checkNotNull(renameFile) { "当前网盘不支持重命名" }(file, newName)
    }

    suspend fun copyPersonalFiles(files: List<CloudRemoteFile>, target: String) {
        checkAccount()
        checkNotNull(copyFiles) { "当前网盘不支持复制" }(files, target)
    }

    fun fileHeaders(): Map<String, String> = mapOf(
        "Referer" to when (provider) {
            "alipan" -> com.fluxplayer.app.core.data.aliyun.AliyunAuthProvider.PLAY_REFERER
            "quark" -> "https://pan.quark.cn/"
            "uc" -> "https://drive.uc.cn/"
            "yun139" -> "https://yun.139.com/"
            "cloud189" -> "https://cloud.189.cn/"
            "pan115" -> "https://115.com/"
            "xunlei" -> "https://pan.xunlei.com/"
            "guangya" -> "https://www.guangyapan.com/"
            else -> "https://yun.123pan.cn/"
        },
        "User-Agent" to "Mozilla/5.0",
    ) + mediaHeaders().filterKeys { !it.equals("Authorization", true) }

    internal fun mobileAccount() = jsonObject("account" to mobileAccountNumber(), "accountType" to 1)

    /**
     * 移动的分享/家庭接口都要带账号。优先用登录时存下的手机号，
     * 否则从 Basic 凭据里解出（格式 `mobile:<账号>:<token>`，与 wenxi 的 accountId 一致）。
     */
    private fun mobileAccountNumber(): String {
        if (Yun139AuthProvider.phoneNumber.isNotBlank()) return Yun139AuthProvider.phoneNumber
        val account = runCatching {
            val raw = Yun139AuthProvider.authorization.removePrefix("Basic").trim()
            // 凭据可能是无 padding 的 Base64（wenxi 用 base64.normalize 补齐），这里同样补齐
            val padded = raw + "=".repeat((4 - raw.length % 4) % 4)
            String(java.util.Base64.getDecoder().decode(padded)).split(':').getOrNull(1).orEmpty()
        }.getOrDefault("")
        check(account.isNotBlank()) { "移动云盘账号信息缺失，请重新登录" }
        return account
    }

    private fun expiration(days: Int?): String {
        if (days == null) return ""
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(System.currentTimeMillis() + days.toLong() * 86_400_000))
    }

    /**
     * 123 的有效期按北京时间解读：写 UTC 时刻 + 8 小时的墙钟时间，再标 +08:00。
     * 这样无论服务端按偏移解析还是按本地时间解析，到期时刻都一致（与 wenxi 相同）。
     */
    private fun pan123Expiration(days: Int?): String {
        if (days == null) return "2099-12-12T08:00:00+08:00"
        return SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }
            .format(Date(System.currentTimeMillis() + days.toLong() * 86_400_000 + 8 * 3_600_000L)) + "+08:00"
    }
}
