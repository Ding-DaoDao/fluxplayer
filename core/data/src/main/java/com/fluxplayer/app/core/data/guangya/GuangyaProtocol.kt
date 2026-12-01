package com.fluxplayer.app.core.data.guangya

import com.fluxplayer.app.core.model.WebDavResource
import java.io.File
import java.io.RandomAccessFile
import java.net.URI
import java.security.MessageDigest
import java.text.ParsePosition
import java.text.SimpleDateFormat
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import org.json.JSONTokener

/** 协议字段参考 wenxi 的光鸭适配器；只使用官网公开客户端标识。 */
object GuangyaProtocol {
    const val PROVIDER = "guangya"
    const val API = "https://api.guangyapan.com"
    const val ACCOUNT = "https://account.guangyapan.com"
    const val WEB = "https://www.guangyapan.com"
    const val CLIENT_ID = "aMe-8VSlkrbQXpUR"
    const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"
    val playbackHeaders = mapOf("User-Agent" to USER_AGENT, "Referer" to "$WEB/")

    data class Page(val files: List<WebDavResource>, val hasMore: Boolean, val total: Long = -1)
    data class SearchEntry(val file: WebDavResource, val parentId: String)
    data class SearchPage(val entries: List<SearchEntry>, val hasMore: Boolean, val total: Long = -1)

    fun trustedLoginUrl(url: String): Boolean = runCatching {
        val uri = URI(url)
        uri.scheme == "https" && uri.rawUserInfo == null && (uri.port == -1 || uri.port == 443) &&
            uri.host in setOf("www.guangyapan.com", "account.guangyapan.com")
    }.getOrDefault(false)

    /** 官网 SDK 的凭据可能包在 credentials/token/data 内，设备字段保留外层值。 */
    fun credentials(raw: String): JSONObject {
        val value = JSONTokener(raw).nextValue()
        val outer = if (value is String) JSONObject(value) else value as? JSONObject ?: error("光鸭登录凭据格式无效")
        var data = outer
        repeat(2) {
            if (first(data, "access_token", "accessToken").isEmpty()) {
                data = listOf("credentials", "token", "data").firstNotNullOfOrNull(data::optJSONObject) ?: data
            }
        }
        val result = JSONObject(data.toString())
        for (key in listOf("device_id", "deviceId", "device_sign", "deviceSign", "expires_at", "expiresAt")) {
            if (first(result, key).isEmpty() && outer.has(key)) result.put(key, outer.get(key))
        }
        return result
    }

    fun checked(httpStatus: Int, json: JSONObject): JSONObject {
        val code = first(json, "code")
        val error = first(json, "error")
        val message = first(json, "msg", "message", "error_description")
        if (httpStatus == 401 || code == "401" || error == "unauthenticated" || error == "invalid_grant" ||
            Regex("access\\s*token.*(?:invalid|expired)|accessToken.*(?:无效|过期)", RegexOption.IGNORE_CASE).containsMatchIn(message)
        ) throw GuangyaLoginRequired()
        check(httpStatus in 200..299 && json.opt("success") != false && error.isBlank() && (code.isBlank() || code == "0")) {
            message.ifBlank { "光鸭请求失败（HTTP $httpStatus）" }
        }
        return json.optJSONObject("data") ?: json
    }

    fun first(json: JSONObject, vararg keys: String): String =
        keys.firstNotNullOfOrNull { key -> json.opt(key)?.takeIf { it != JSONObject.NULL }?.toString()?.trim()?.takeIf(String::isNotEmpty) }.orEmpty()

    fun file(json: JSONObject): WebDavResource {
        val id = first(json, "fileId", "file_id", "id", "resId", "resourceId")
        val name = first(json, "fileName", "name", "filename", "dirName", "title")
        require(id.isNotEmpty() && name.isNotEmpty()) { "光鸭返回的文件信息不完整" }
        val resType = first(json, "resType", "res_type")
        val type = first(json, "type", "fileType").lowercase()
        val directory = resType == "2" || resType != "1" && (
            listOf("isDir", "isdir", "dir", "isFolder", "folder").any { first(json, it) in setOf("true", "1") } ||
                first(json, "dirName").isNotEmpty() || type in setOf("folder", "dir", "directory", "0") ||
                !Regex("\\.[a-zA-Z0-9]{1,16}$").containsMatchIn(name) && first(json, "dirType", "dir_type") == "1"
            )
        val modified = first(
            json,
            "updatedAt",
            "updateAt",
            "updated_at",
            "updateTime",
            "modifyTime",
            "modifiedAt",
            "mtime",
            "utime",
            "createdAt",
            "createAt",
            "created_at",
            "createTime",
            "ctime",
        )
        val createdRaw = first(json, "createdAt", "createAt", "created_at", "createTime", "ctime").ifBlank { modified }
        val normalizedCreated = createdRaw.takeIf { it.isNotEmpty() }?.let { raw ->
            modifiedTime(raw)?.toString() ?: raw
        }.orEmpty()
        return WebDavResource(
            name = name,
            path = id,
            isDirectory = directory,
            size = first(json, "fileSize", "size", "file_size").toLongOrNull() ?: 0,
            lastModified = modified,
            thumbnailUrl = first(json, "thumbnail", "thumbnailUrl", "thumbnailURL", "cover").takeIf(String::isNotEmpty),
            createdAt = normalizedCreated,
        )
    }

    /** 日期兼容官网的紧凑日期、秒/毫秒/微秒时间戳与带时区的 ISO 文本。 */
    fun modifiedTime(raw: String): Long? {
        val text = raw.trim()
        if (text.isEmpty()) return null
        fun calendar(value: String, pattern: String): Long? {
            val parser = SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }
            val position = ParsePosition(0)
            return parser.parse(value, position)?.time?.takeIf { position.index == value.length }
        }
        if (text.matches(Regex("[0-9]{8}|[0-9]{14}"))) {
            calendar(text, if (text.length == 8) "yyyyMMdd" else "yyyyMMddHHmmss")?.let { return it }
        }
        text.toBigDecimalOrNull()?.let { value ->
            val millis = when {
                value >= 100000000000000L.toBigDecimal() -> value.divide(1000.toBigDecimal())
                value >= 100000000000L.toBigDecimal() -> value
                else -> value.multiply(1000.toBigDecimal())
            }
            return if (millis >= java.math.BigDecimal.ZERO && millis <= Long.MAX_VALUE.toBigDecimal()) millis.toLong() else null
        }
        val normalized = text.replace(Regex("([+-][0-9]{2}):([0-9]{2})$"), "$1$2")
            .replace(Regex("[Zz]$"), "+0000")
            .replace(Regex("(\\.[0-9]{3})[0-9]+"), "$1")
        for (pattern in listOf("yyyy-MM-dd'T'HH:mm:ss.SSSZ", "yyyy-MM-dd'T'HH:mm:ssZ", "yyyy-MM-dd'T'HH:mm:ss.SSS", "yyyy-MM-dd'T'HH:mm:ss", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd")) {
            calendar(normalized, pattern)?.let { return it }
        }
        return null
    }

    /** 合并分页后验证实际增长，不能用页号推算已经拿到的文件数量。 */
    fun appendPage(previous: List<WebDavResource>, page: Page): Page {
        val files = (previous + page.files).distinctBy { it.path }
        val more = if (page.total >= 0) files.size < page.total else page.hasMore
        check(page.files.isNotEmpty() || !more) { "光鸭目录分页不完整，请刷新重试" }
        check(previous.isEmpty() || page.files.isEmpty() || files.size > previous.size) { "光鸭目录分页重复，请刷新重试" }
        return Page(files, more, page.total)
    }

    fun historyParent(parentId: String, label: String): String = "$parentId|$label"

    fun page(data: JSONObject, pageNumber: Int): Page {
        val array = listOf("list", "items", "files", "records", "content").firstNotNullOfOrNull(data::optJSONArray)
        if (array == null && data.length() == 0 && pageNumber == 0) return Page(emptyList(), false)
        requireNotNull(array) { "光鸭未返回有效文件列表" }
        val files = (0 until array.length()).map { file(array.getJSONObject(it)) }
        val total = data.optLong("total", data.optLong("totalCount", -1)).takeIf { it > 0 } ?: -1
        val hasMore = when {
            data.has("hasMore") -> data.optBoolean("hasMore")
            total >= 0 -> (pageNumber + 1L) * 100 < total
            else -> files.size >= 100
        }
        check(files.isNotEmpty() || !hasMore) { "光鸭目录分页不完整，请刷新重试" }
        return Page(files, hasMore, total)
    }

    fun searchRequestBody(keyword: String, parent: String, page: Int, pageSize: Int = 100): JSONObject {
        val trimmed = keyword.trim()
        require(trimmed.isNotBlank()) { "搜索关键词不能为空" }
        val resolvedParent = parent.takeUnless { it in setOf("root", "0", "/") }.orEmpty()
        return JSONObject().apply {
            put("page", page.coerceAtLeast(0))
            put("pageSize", pageSize.coerceIn(1, 100))
            put("name", trimmed)
            if (resolvedParent.isNotEmpty()) put("parentId", resolvedParent)
        }
    }

    fun searchPage(data: JSONObject, defaultParent: String, pageNumber: Int, pageSize: Int = 100): SearchPage {
        val array = listOf("list", "items", "files", "records", "content").firstNotNullOfOrNull(data::optJSONArray)
            ?: return SearchPage(emptyList(), false, 0)
        val entries = (0 until array.length()).mapNotNull { index ->
            val item = array.optJSONObject(index) ?: return@mapNotNull null
            val resource = runCatching { file(item) }.getOrNull() ?: return@mapNotNull null
            val parentId = first(item, "parentId", "parentFileId", "parent_id").ifBlank { defaultParent }
            SearchEntry(resource, parentId)
        }
        val total = data.optLong("total", data.optLong("totalCount", -1)).takeIf { it >= 0 } ?: -1
        val hasMore = when {
            entries.isEmpty() -> false
            data.has("hasMore") -> data.optBoolean("hasMore")
            total >= 0 -> (pageNumber + 1L) * pageSize < total
            else -> entries.size >= pageSize
        }
        return SearchPage(entries, hasMore, total)
    }

    fun downloadUrl(data: JSONObject): String {
        val url = first(data, "signedURL", "signedUrl", "downloadUrl", "download_url", "url", "cdnUrl")
        val uri = runCatching { URI(url) }.getOrNull()
        require(uri != null && uri.scheme in setOf("https", "http") && !uri.host.isNullOrBlank() && uri.rawUserInfo == null) {
            "光鸭未返回有效播放地址，请确认文件下载权限"
        }
        return url
    }

    /** 将手机号规范化为光鸭短信登录接口要求的格式（如 `+86 13800138000`）。 */
    fun normalizeSmsPhone(raw: String): String {
        val compact = raw.trim().replace(Regex("[\\s-]+"), " ")
        require(compact.isNotEmpty()) { "请输入手机号" }
        val digitsOnly = compact.replace(" ", "")
        return when {
            digitsOnly.matches(Regex("1\\d{10}")) -> "+86 $digitsOnly"
            digitsOnly.matches(Regex("\\+?861\\d{10}")) -> "+86 ${digitsOnly.takeLast(11)}"
            compact.startsWith("+") -> compact
            else -> compact
        }
    }

    /** 光鸭秒传 GCID 计算：按文件体积选择分块大小，拼接各块 SHA-1 后再做一次 SHA-1（大写十六进制）。 */
    suspend fun calculateGcid(file: File): String = withContext(Dispatchers.IO) {
        val context = currentCoroutineContext()
        val fileSize = file.length()
        val chunkSize = when {
            fileSize <= 0x8000000L -> 262_144L
            fileSize <= 0x10000000L -> 524_288L
            fileSize <= 0x20000000L -> 1_048_576L
            else -> 2_097_152L
        }
        val finalDigest = MessageDigest.getInstance("SHA-1")
        val buffer = ByteArray(64 * 1024)
        RandomAccessFile(file, "r").use { input ->
            var remainingTotal = fileSize
            while (remainingTotal > 0L) {
                context.ensureActive()
                val blockDigest = MessageDigest.getInstance("SHA-1")
                var remainingBlock = minOf(chunkSize, remainingTotal)
                while (remainingBlock > 0L) {
                    context.ensureActive()
                    val count = input.read(buffer, 0, minOf(buffer.size.toLong(), remainingBlock).toInt())
                    check(count > 0) { "读取上传文件失败" }
                    blockDigest.update(buffer, 0, count)
                    remainingBlock -= count
                    remainingTotal -= count
                }
                finalDigest.update(blockDigest.digest())
            }
        }
        finalDigest.digest().joinToString("") { "%02X".format(it) }
    }
}

class GuangyaLoginRequired : IllegalStateException("光鸭登录已失效，请重新登录")
