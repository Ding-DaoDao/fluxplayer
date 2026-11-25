package com.fluxplayer.app.core.data.persondrive

import android.content.Context
import com.fluxplayer.app.core.data.cloud.CloudRemoteFile
import com.fluxplayer.app.core.data.cloud.cloudPreferences
import com.fluxplayer.app.core.data.security.CloudSessionFence
import com.fluxplayer.app.core.data.security.getSecret
import com.fluxplayer.app.core.data.security.putSecret
import com.fluxplayer.app.core.model.WebDavResource
import okhttp3.FormBody
import okhttp3.Request
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONObject

object Pan115Protocol {
    const val LOGIN = "https://115.com/?cid=0&offset=0&tab=&mode=wangpan"
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    fun validCookie(cookie: String): Boolean = listOf("UID", "CID", "SEID").all { key -> cookiePairs(cookie)[key].orEmpty().isNotBlank() }
    fun cookiePairs(cookie: String): Map<String, String> = cookie.split(';').mapNotNull {
        val parts = it.trim().split('=', limit = 2)
        if (parts.size == 2) parts[0] to parts[1] else null
    }.toMap()
    fun checked(status: Int, json: JSONObject): JSONObject {
        val code = json.optInt("errno", json.optInt("errNo", json.optInt("code")))
        val message = DriveJson.text(json, "error", "errmsg", "message")
        if (status == 401 || code in setOf(99, 401, 990001) ||
            !json.optBoolean("state") && Regex("未登录|请.*登录|登录.*失效").containsMatchIn(message)) throw DriveLoginRequired("115 网盘")
        check(status in 200..299 && json.optBoolean("state")) { message.ifBlank { "115 请求失败，请在官网完成验证后重试" } }
        return json
    }
    fun verifyUser(cookie: String, data: JSONObject) {
        val uid = DriveJson.text(data, "user_id")
        require(uid.matches(Regex("[0-9]+")) && uid == cookiePairs(cookie)["UID"]?.substringBefore('_')) { "115 账号身份校验失败" }
    }
    fun entry(json: JSONObject): DriveEntry {
        val fileId = DriveJson.text(json, "fid", "file_id")
        val folder = fileId.isBlank()
        val id = if (folder) DriveJson.text(json, "cid", "category_id") else fileId
        require(id.matches(Regex("[0-9]+"))) { "115 文件标识无效" }
        val name = DriveJson.text(json, "n", "file_name", "category_name")
        require(name.isNotBlank()) { "115 文件名称缺失" }
        return DriveEntry(WebDavResource(name, if (folder) "dir:$id" else id, folder,
            size = json.optLong("s", json.optLong("file_size")),
            lastModified = DriveJson.text(json, "t", "user_ptime")), DriveJson.text(json, "pc", "pick_code"))
    }
    fun page(json: JSONObject, parent: String, offset: Int): DrivePage {
        require(!json.has("cid") || DriveJson.text(json, "cid") == parent) { "115 返回了其他目录，请刷新重试" }
        val rows = requireNotNull(json.optJSONArray("data")) { "115 文件列表格式异常" }
        val total = json.optLong("count", -1)
        val entries = (0 until rows.length()).map { entry(rows.getJSONObject(it)) }
        check(entries.map { it.file.path }.distinct().size == entries.size) { "115 目录内容重复，请刷新重试" }
        check(entries.isNotEmpty() || total < 0 || offset >= total) { "115 目录分页不完整" }
        val end = offset.toLong() + entries.size
        val more = entries.isNotEmpty() && if (total >= 0) end < total else entries.size >= 500
        return DrivePage(entries, if (more) end.toString() else null)
    }

    fun searchParams(keyword: String, parent: String, offset: Int, limit: Int = 100): Map<String, String> {
        val trimmed = keyword.trim()
        require(trimmed.isNotBlank()) { "搜索关键词不能为空" }
        val directory = parent.removePrefix("dir:").ifBlank { "0" }
        require(directory.matches(Regex("[0-9]+"))) { "115 目录标识无效" }
        return linkedMapOf(
            "aid" to "1",
            "cid" to directory,
            "search_value" to trimmed,
            "offset" to offset.coerceAtLeast(0).toString(),
            "limit" to limit.coerceIn(1, 500).toString(),
            "format" to "json",
        )
    }

    fun searchPage(json: JSONObject, defaultParent: String, offset: Int, limit: Int = 100): DrivePage {
        val rows = json.optJSONArray("data") ?: return DrivePage(emptyList(), null)
        val total = json.optLong("count", -1)
        val entries = (0 until rows.length()).map { index ->
            val row = rows.getJSONObject(index)
            val base = entry(row)
            val rawParent = if (base.file.isDirectory) {
                DriveJson.text(row, "pid", "parent_id")
            } else {
                DriveJson.text(row, "cid", "category_id", "pid")
            }
            val parentId = rawParent.takeIf { it.matches(Regex("[0-9]+")) }
                ?.let { if (it == "0") "0" else "dir:$it" }
                ?: defaultParent
            base.copy(parentId = parentId)
        }
        val end = offset.toLong() + entries.size
        val more = entries.isNotEmpty() && if (total >= 0) end < total else entries.size >= limit
        return DrivePage(entries, if (more) end.toString() else null)
    }
    fun downloadCookies(setCookies: List<String>): String {
        val cookies = linkedMapOf<String, String>()
        for (raw in setCookies) {
            val pair = raw.substringBefore(';').trim().split('=', limit = 2)
            if (pair.size != 2 || !pair[0].matches(Regex("acw_tc[A-Za-z0-9_-]*")) || pair[1].any { it == '\r' || it == '\n' }) continue
            // 同名下载 Cookie 以后到的值为准，不能让 CDN 误读前一个旧值。
            if (pair[1].isBlank()) cookies.remove(pair[0]) else cookies[pair[0]] = pair[1]
        }
        return cookies.entries.joinToString("; ") { "${it.key}=${it.value}" }
    }
    fun downloadInfo(decoded: JSONObject, id: String, pickCode: String, size: Long): String {
        val info = requireNotNull(decoded.optJSONObject(id)) { "115 返回了其他文件的播放信息" }
        check(DriveJson.text(info, "pick_code").let { it.isEmpty() || it == pickCode }) { "115 下载标识不匹配，请刷新重试" }
        val actualSize = info.optLong("file_size", info.optLong("fs", -1))
        check(size < 0 || actualSize == size) { "115 文件大小不一致，请刷新重试" }
        return DriveJson.checkedUrl(info.optJSONObject("url")?.optString("url").orEmpty())
    }
}

class Pan115ApiClient(context: Context) : PersonalDriveClient(context, "pan115") {
    /** 下载直链的 acw_tc Cookie 只对当次响应有效，按 URL 留最近几条给下载器取。 */
    private val downloadHeaders = object : LinkedHashMap<String, Map<String, String>>(4, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Map<String, String>>): Boolean = size > 4
    }

    private fun headers(cookie: String) = mapOf("Cookie" to cookie, "User-Agent" to Pan115Protocol.USER_AGENT, "Referer" to "https://115.com/")
    override fun isConfigured(): Boolean = Pan115Protocol.validCookie(context.cloudPreferences(provider).getSecret(provider, "cookie").orEmpty())
    private suspend fun call(session: Session, path: String, params: Map<String, String>): JSONObject {
        val cookie = session.prefs.getSecret(provider, "cookie").orEmpty()
        if (!Pan115Protocol.validCookie(cookie)) throw DriveLoginRequired("115 网盘")
        val url = ("https://webapi.115.com" + path).toHttpUrl().newBuilder().apply { params.forEach { (key, value) -> addQueryParameter(key, value) } }.build()
        val response = DriveHttp.execute(Request.Builder().url(url).apply { headers(cookie).forEach { (k, v) -> header(k, v) } }.build())
        return Pan115Protocol.checked(response.status, response.json)
    }
    override suspend fun login(credentials: String) {
        CloudSessionFence.advance(provider)
        owned { session ->
            require(Pan115Protocol.validCookie(credentials)) { "115 登录凭据不完整，请继续在官网完成登录" }
            val response = DriveHttp.execute(Request.Builder().url("https://my.115.com/?ct=ajax&ac=nav")
                .apply { headers(credentials).forEach { (k, v) -> header(k, v) } }.build())
            val data = Pan115Protocol.checked(response.status, response.json).optJSONObject("data") ?: error("115 账号信息缺失")
            Pan115Protocol.verifyUser(credentials, data)
            save(session) { putSecret(provider, "cookie", credentials) }
        }
    }
    override suspend fun list(parent: String, cursor: String): DrivePage = owned { session ->
        val directory = parent.removePrefix("dir:")
        require(directory.matches(Regex("[0-9]+")))
        val offset = cursor.toIntOrNull() ?: 0
        val data = call(session, "/files", mapOf("cid" to directory, "offset" to "$offset", "limit" to "500", "asc" to "1", "o" to "file_name",
            "aid" to "1", "show_dir" to "1", "count_folders" to "1", "cur" to "1", "custom_order" to "1"))
        Pan115Protocol.page(data, directory, offset)
    }

    /** 服务端搜索（`GET https://webapi.115.com/files/search`），支持根目录与指定子目录。 */
    suspend fun searchFiles(keyword: String, parent: String = "0", cursor: String = "", limit: Int = 100): DrivePage = owned { session ->
        val offset = cursor.toIntOrNull()?.coerceAtLeast(0) ?: 0
        val data = call(session, "/files/search", Pan115Protocol.searchParams(keyword, parent, offset, limit))
        Pan115Protocol.searchPage(data, parent.ifBlank { "0" }, offset, limit)
    }
    override suspend fun playback(fileId: String, pickCode: String, size: Long): DrivePlayback = owned { session ->
        require(fileId.matches(Regex("[0-9]+")) && pickCode.matches(Regex("[A-Za-z0-9]+"))) { "115 播放信息缺失，请重新打开文件目录" }
        val cookie = session.prefs.getSecret(provider, "cookie").orEmpty()
        if (!Pan115Protocol.validCookie(cookie)) throw DriveLoginRequired("115 网盘")
        val cipher = Pan115Cipher()
        val body = FormBody.Builder().add("data", cipher.encode(JSONObject().put("pickcode", pickCode))).build()
        val response = DriveHttp.execute(Request.Builder().url("https://proapi.115.com/app/chrome/downurl?t=${System.currentTimeMillis() / 1000}")
            .apply { headers(cookie).forEach { (k, v) -> header(k, v) } }.post(body).build())
        val data = Pan115Protocol.checked(response.status, response.json)
        val url = Pan115Protocol.downloadInfo(cipher.decode(data.getString("data")), fileId, pickCode, size)
        val playbackHeaders = mutableMapOf("User-Agent" to Pan115Protocol.USER_AGENT, "Referer" to "https://115.com/")
        Pan115Protocol.downloadCookies(response.cookies).takeIf(String::isNotEmpty)?.let { playbackHeaders["Cookie"] = it }
        synchronized(downloadHeaders) { downloadHeaders[url] = playbackHeaders }
        DrivePlayback(url, playbackHeaders)
    }

    /** 单文件下载：选中快照里没有 pickCode 时回到目录里补齐，再走正常取链流程。 */
    suspend fun downloadSpec(file: CloudRemoteFile): DrivePlayback {
        require(!file.directory) { "文件夹不能直接下载" }
        val id = file.id.removePrefix("dir:")
        val pickCode = file.token.ifBlank {
            val listing = list(file.parentId.ifBlank { "0" }, "")
            val entry = listing.entries.firstOrNull { it.file.path == file.id }
            requireNotNull(entry) { "文件已移动或删除，请刷新目录后重试" }
            entry.pickCode
        }
        return playback(id, pickCode, file.size)
    }

    fun cachedDownloadHeaders(url: String): Map<String, String> = synchronized(downloadHeaders) { downloadHeaders[url].orEmpty() }

    private suspend fun post(session: Session, path: String, fields: List<Pair<String, String>>): JSONObject {
        val cookie = session.prefs.getSecret(provider, "cookie").orEmpty()
        if (!Pan115Protocol.validCookie(cookie)) throw DriveLoginRequired("115 网盘")
        val form = FormBody.Builder().apply { fields.forEach { (key, value) -> add(key, value) } }.build()
        val response = DriveHttp.execute(
            Request.Builder().url("https://webapi.115.com$path").apply { headers(cookie).forEach { (k, v) -> header(k, v) } }.post(form).build(),
        )
        return Pan115Protocol.checked(response.status, response.json)
    }

    /** 115 的 fid（文件）与 cid（目录）是两个字段，混在一个字段里会被服务端忽略。 */
    private fun mutationIds(files: List<CloudRemoteFile>): List<Pair<String, String>> {
        require(files.isNotEmpty()) { "请先选择文件" }
        val fields = mutableListOf<Pair<String, String>>()
        var fileIndex = 0
        var folderIndex = 0
        for (file in files) {
            val id = file.id.removePrefix("dir:")
            require(id.matches(Regex("[0-9]+"))) { "115 文件标识无效，请刷新目录后重试" }
            if (file.directory) fields += "cid[${folderIndex++}]" to id else fields += "fid[${fileIndex++}]" to id
        }
        return fields
    }

    private fun targetDirectory(target: String): String {
        val id = target.removePrefix("dir:")
        require(id.matches(Regex("[0-9]+"))) { "115 目标目录无效，请重新选择" }
        return id
    }

    suspend fun deleteFiles(files: List<CloudRemoteFile>) = owned { session ->
        post(session, "/rb/delete", mutationIds(files))
        Unit
    }

    suspend fun moveFiles(files: List<CloudRemoteFile>, target: String) = owned { session ->
        val directory = targetDirectory(target)
        require(files.none { it.directory && it.id.removePrefix("dir:") == directory }) { "不能移动到所选文件夹自身" }
        post(session, "/files/move", listOf("pid" to directory) + mutationIds(files))
        Unit
    }

    suspend fun copyFiles(files: List<CloudRemoteFile>, target: String) = owned { session ->
        val directory = targetDirectory(target)
        require(files.none { it.directory && it.id.removePrefix("dir:") == directory }) { "不能复制到所选文件夹自身" }
        require(files.none { it.directory && it.parentId.removePrefix("dir:") == directory }) { "所选文件已在目标目录中" }
        post(session, "/files/copy", listOf("pid" to directory) + mutationIds(files))
        Unit
    }

    suspend fun renameFile(file: CloudRemoteFile, newName: String) = owned { session ->
        val id = file.id.removePrefix("dir:")
        require(id.matches(Regex("[0-9]+"))) { "115 文件标识无效，请刷新目录后重试" }
        val name = newName.trim()
        require(name.isNotEmpty() && name.none { it == '/' || it == '\\' || it.code < 32 }) { "文件名称无效" }
        post(session, "/files/batch_rename", listOf("files_new_name[$id]" to name))
        Unit
    }

    suspend fun createFolder(parent: String, name: String): String = owned { session ->
        val directory = parent.removePrefix("dir:").ifBlank { "0" }
        require(directory.matches(Regex("[0-9]+"))) { "115 目录标识无效" }
        val folderName = name.trim()
        require(folderName.isNotEmpty()) { "文件夹名称不能为空" }
        val json = post(session, "/files/add", listOf("pid" to directory, "cname" to folderName))
        DriveJson.text(json, "cid", "category_id").also { require(it.matches(Regex("[0-9]+"))) { "115 未返回新文件夹标识" } }
    }
}
