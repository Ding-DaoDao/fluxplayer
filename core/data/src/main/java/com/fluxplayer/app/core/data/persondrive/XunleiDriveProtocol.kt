package com.fluxplayer.app.core.data.persondrive

import java.security.MessageDigest
import com.fluxplayer.app.core.model.WebDavResource
import org.json.JSONObject
import okio.ByteString.Companion.decodeBase64

/** 仅采用官网网页客户端身份，不使用移动端私有客户端密钥。 */
object XunleiDriveProtocol {
    const val CLIENT_ID = "Xqp0kJBXWhwaTpB6"
    const val VERSION = "1.93.9"
    const val ORIGIN = "https://pan.xunlei.com"
    const val AUTH = "https://xluser-ssl.xunlei.com"
    const val API = "https://api-pan.xunlei.com"
    const val GATEWAY_API = "https://api-gateway-pan.xunlei.com"
    const val SEARCH_PATH = "/xlppc.searcher.api/drive_file_search"
    const val LOGIN = "https://i.xunlei.com/center/account/personal/login/?redirect_url=https%3A%2F%2Fpan.xunlei.com%2F"
    const val PLAYBACK_UA = "ANDROID-com.xunlei.downloadprovider/8.31.0.9726 netWorkType/5G appid/40 deviceName/Xiaomi_M2004j7ac deviceModel/M2004J7AC OSVersion/12 protocolVersion/301 platformVersion/10 sdkVersion/512000 Oauth2Client/0.9 (Linux 4_14_186-perf-gddfs8vbb238b) (JAVA 0)"
    private val salts = listOf("nSRZ+dnDOmo6D1T2nSKYP2qJ","IYXEGQcnn9EPsfbBGN7mOTeo","KsNB42qr58JR7sZw/ZJpH+cy2","GxVMxHYFNwWCjtPE","+QoEaqp","hsCZLjlslE/6v6uziIzGCnw7mL","1X5EmnTRduq9YHHJrna","vtWp5chbRbIiVvNn+l","Zfk0F","l","Wj+LeMfybKPoZep3m6T3k","lybzZGLYzhgBwM3CDO","7oNGgod8jui69+Z","pGW","+gjRQKugSO3PXtWKa31cYZKI+z")
    fun captchaSign(device: String, timestamp: String): String {
        var digest = "$CLIENT_ID${VERSION}pan.xunlei.com$device$timestamp"
        for (salt in salts) digest = MessageDigest.getInstance("MD5").digest((digest + salt).toByteArray(Charsets.UTF_8)).joinToString("") { "%02x".format(it.toInt() and 255) }
        return "1.$digest"
    }
    fun subject(token: String): String = runCatching {
        val body = token.split('.').getOrNull(1)?.decodeBase64()?.utf8() ?: return ""
        DriveJson.text(JSONObject(body), "sub")
    }.getOrDefault("")
    fun checked(status: Int, data: JSONObject): JSONObject {
        val error = DriveJson.text(data, "error")
        if (status == 401 || error == "unauthenticated") throw DriveLoginRequired("迅雷网盘")
        if (error in setOf("captcha_required", "captcha_invalid")) throw DriveLoginRequired("迅雷网盘", "迅雷操作验证未完成，请重新网页登录")
        val code = data.optInt("code", 0)
        check(status in 200..299 && error.isEmpty() && code == 0) {
            DriveJson.text(data, "error_description", "message", "msg", "error").ifBlank { "迅雷请求失败（HTTP $status）" }
        }
        return data.optJSONObject("data") ?: data
    }
    fun page(data: JSONObject, cursor: String): DrivePage {
        val files = requireNotNull(data.optJSONArray("files")) { "迅雷文件列表响应不完整" }
        val entries = (0 until files.length()).map {
            val file = files.getJSONObject(it)
            val id = DriveJson.text(file, "id")
            val name = DriveJson.text(file, "name")
            require(id.isNotBlank() && name.isNotBlank()) { "迅雷文件信息不完整" }
            DriveEntry(WebDavResource(name, id, file.optString("kind") == "drive#folder", file.optLong("size"),
                DriveJson.text(file, "modified_time"), DriveJson.text(file, "thumbnail_link").takeIf(String::isNotEmpty)),
                parentId = DriveJson.text(file, "parent_id"))
        }
        val next = DriveJson.text(data, "next_page_token").takeIf(String::isNotEmpty)
        check(next == null || next != cursor && entries.isNotEmpty()) { "迅雷目录分页重复或不完整，请刷新重试" }
        return DrivePage(entries, next)
    }

    fun searchParams(
        keyword: String,
        parent: String = "",
        cursor: String = "",
        userId: String = "",
        onlyFolders: Boolean = false,
        limit: Int = 100,
    ): Map<String, String> {
        val trimmed = keyword.trim()
        require(trimmed.isNotBlank()) { "搜索关键词不能为空" }
        return buildMap {
            put("keyword", trimmed)
            put("limit", limit.coerceIn(1, 100).toString())
            put("space", "*")
            if (userId.isNotBlank()) put("user_id", userId)
            put("parent_id", parent.takeUnless { it == "root" }.orEmpty())
            put("page_token", cursor)
            if (onlyFolders) put("type", "FOLDER")
        }
    }

    fun searchPage(data: JSONObject, defaultParent: String, cursor: String): DrivePage {
        val files = data.optJSONArray("files") ?: return DrivePage(emptyList(), null)
        val entries = (0 until files.length()).mapNotNull { index ->
            val file = files.optJSONObject(index) ?: return@mapNotNull null
            val id = DriveJson.text(file, "id")
            val name = DriveJson.text(file, "name")
            if (id.isBlank() || name.isBlank()) return@mapNotNull null
            DriveEntry(
                WebDavResource(
                    name,
                    id,
                    file.optString("kind") == "drive#folder",
                    file.optLong("size"),
                    DriveJson.text(file, "modified_time"),
                    DriveJson.text(file, "thumbnail_link").takeIf(String::isNotEmpty),
                ),
                parentId = DriveJson.text(file, "parent_id").ifBlank { defaultParent },
            )
        }
        val next = DriveJson.text(data, "next_page_token").takeIf { it.isNotEmpty() && it != cursor && entries.isNotEmpty() }
        return DrivePage(entries, next)
    }
    fun playback(data: JSONObject, size: Long): DrivePlayback {
        val url = data.optJSONObject("links")?.optJSONObject("application/octet-stream")?.optString("url").orEmpty()
            .ifBlank { DriveJson.text(data, "web_content_link") }
        val actualSize = data.optLong("size", size)
        check(size <= 0 || actualSize <= 0 || actualSize == size) { "迅雷文件大小不匹配，请刷新列表" }
        return DrivePlayback(DriveJson.checkedUrl(url), mapOf("User-Agent" to PLAYBACK_UA))
    }
}
