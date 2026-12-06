package com.fluxplayer.app.core.data.webdav

import android.net.Uri
import android.util.Log
import com.fluxplayer.app.core.common.SharedHttpClient
import com.fluxplayer.app.core.model.WebDavResource
import java.io.IOException
import java.io.StringReader
import java.net.SocketException
import java.net.SocketTimeoutException
import java.util.concurrent.TimeUnit
import kotlin.io.encoding.Base64
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.xmlpull.v1.XmlPullParser
import org.xmlpull.v1.XmlPullParserFactory

/**
 * WebDAV 客户端 —— 使用 PROPFIND 协议列出目录。
 *
 * 不依赖任何外部 XML 库，使用 Android 内置 XmlPullParser。
 */
class WebDavClient(
    private val client: OkHttpClient = DEFAULT_CLIENT,
) {

    companion object {
        private const val TAG = "WebDavClient"

        private val DEFAULT_CLIENT = SharedHttpClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

        private val MEDIA_TYPE_XML = "application/xml; charset=utf-8".toMediaType()

        /** 网络抖动时的额外尝试次数与退避基数；仅用于读操作和幂等写入。 */
        private const val MAX_NETWORK_RETRIES = 2
        private const val RETRY_BASE_DELAY_MS = 600L

        private const val PROPFIND_BODY = """<?xml version="1.0" encoding="utf-8"?>
<D:propfind xmlns:D="DAV:">
    <D:prop>
        <D:displayname/>
        <D:resourcetype/>
        <D:getcontentlength/>
        <D:getlastmodified/>
    </D:prop>
</D:propfind>"""
    }

    /**
     * 列出指定路径下的文件和目录。
     *
     * @param baseUrl WebDAV 服务器基础 URL（如 http://192.168.1.100:5005）
     * @param path 要列出的路径（如 / 或 /视频/电影）
     * @param authHeader Authorization header 值（如 "Basic xxx"）
     * @return Result 包含资源列表，第一项通常是请求的目录自身
     */
    suspend fun listDirectory(
        baseUrl: String,
        path: String,
        authHeader: String,
    ): Result<List<WebDavResource>> = withRetry {
        withContext(Dispatchers.IO) {
            try {
                val normalizedBase = baseUrl.trimEnd('/')
                val url = if (path.startsWith("/")) "$normalizedBase$path" else "$normalizedBase/$path"
                val targetUrl = if (url.endsWith("/")) url else "$url/"

                val request = Request.Builder()
                    .url(targetUrl)
                    .header("Authorization", authHeader)
                    .header("Depth", "1")
                    .method("PROPFIND", PROPFIND_BODY.toRequestBody(MEDIA_TYPE_XML))
                    .build()

                client.newCall(request).readCancellable { response ->

                    if (!response.isSuccessful) {
                        Log.w(TAG, "PROPFIND failed: HTTP ${response.code} for $url")
                        return@readCancellable Result.failure(
                            WebDavException("HTTP ${response.code}: ${response.message}", statusCode = response.code),
                        )
                    }

                    val body = response.body?.string() ?: return@readCancellable Result.success(emptyList())
                    val resources = parsePropfindResponse(body, normalizedBase, path)
                    Result.success(resources)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.e(TAG, "listDirectory failed for path=$path", e)
                Result.failure(e.asWebDavError())
            }
        }
    }

    /**
     * 测试 WebDAV 服务器连接（使用 PROPFIND Depth: 0 请求以校验认证凭据）。
     */
    suspend fun testConnection(
        baseUrl: String,
        username: String,
        password: String,
    ): Result<Boolean> = withRetry {
        withContext(Dispatchers.IO) {
            try {
                val normalizedBase = baseUrl.trimEnd('/')
                val targetUrl = "$normalizedBase/"
                val requestBuilder = Request.Builder()
                    .url(targetUrl)
                    .header("Depth", "0")
                    .method("PROPFIND", PROPFIND_BODY.toRequestBody(MEDIA_TYPE_XML))
                if (username.isNotBlank() || password.isNotBlank()) {
                    val auth = "Basic " + Base64.Default.encode("$username:$password".toByteArray())
                    requestBuilder.header("Authorization", auth)
                }
                val request = requestBuilder.build()

                client.newCall(request).execute().use { response ->
                    if (response.isSuccessful) {
                        Result.success(true)
                    } else {
                        Result.failure(WebDavException("HTTP ${response.code}: ${response.message}", statusCode = response.code))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.e(TAG, "testConnection failed", e)
                Result.failure(e.asWebDavError())
            }
        }
    }

    /**
     * 解析 PROPFIND XML 响应。
     *
     * 标准格式：
     * ```xml
     * <D:multistatus xmlns:D="DAV:">
     *   <D:response>
     *     <D:href>/video.mp4</D:href>
     *     <D:propstat>
     *       <D:prop>
     *         <D:displayname>video.mp4</D:displayname>
     *         <D:resourcetype/>
     *         <D:getcontentlength>12345</D:getcontentlength>
     *         <D:getlastmodified>Mon, 01 Jan 2024 00:00:00 GMT</D:getlastmodified>
     *       </D:prop>
     *     </D:propstat>
     *   </D:response>
     * </D:multistatus>
     * ```
     */
    private fun parsePropfindResponse(
        xml: String,
        baseUrl: String,
        queryPath: String = "/",
    ): List<WebDavResource> {
        val results = mutableListOf<WebDavResource>()

        // 提取 baseUrl 的路径部分，用于 href 相对化处理
        // 例如 https://webdav.123pan.cn/webdav → /webdav
        val basePath = Uri.parse(baseUrl).path?.trimEnd('/') ?: ""
        // 当前查询路径（带 / 前缀），用于跳过 PROPFIND 返回的"当前目录自身"记录
        val normalizedQuery = queryPath.trimEnd('/').let { if (it.isEmpty()) "/" else it }

        val factory = XmlPullParserFactory.newInstance()
        factory.isNamespaceAware = false
        val parser = factory.newPullParser()
        parser.setInput(StringReader(xml))

        var currentHref: String? = null
        var currentName: String? = null
        var currentIsDir = false
        var currentSize = 0L
        var currentLastModified = ""
        var currentCreatedAt = ""
        var inResponse = false
        var inProp = false
        var inPropstat = false

        @Suppress("SpellCheckingInspection")
        while (parser.eventType != XmlPullParser.END_DOCUMENT) {
            when (parser.eventType) {
                XmlPullParser.START_TAG -> {
                    val tagName = parser.name.lowercase()
                    when {
                        tagName.endsWith("response") -> {
                            inResponse = true
                            currentHref = null
                            currentName = null
                            currentIsDir = false
                            currentSize = 0L
                            currentLastModified = ""
                            currentCreatedAt = ""
                        }
                        tagName.endsWith("propstat") -> inPropstat = true
                        tagName.endsWith("prop") -> if (inPropstat) inProp = true
                        tagName.endsWith("href") -> {
                            currentHref = parser.nextText().trim()
                        }
                        tagName.endsWith("displayname") -> {
                            currentName = parser.nextText().trim()
                        }
                        tagName.endsWith("getcontentlength") -> {
                            val text = parser.nextText().trim()
                            currentSize = text.toLongOrNull() ?: 0L
                        }
                        tagName.endsWith("getlastmodified") -> {
                            currentLastModified = parser.nextText().trim()
                        }
                        tagName.endsWith("creationdate") -> {
                            currentCreatedAt = parser.nextText().trim()
                        }
                        tagName.endsWith("collection") -> {
                            currentIsDir = true
                        }
                    }
                }

                XmlPullParser.END_TAG -> {
                    val tagName = parser.name.lowercase()
                    when {
                        tagName.endsWith("prop") -> inProp = false
                        tagName.endsWith("propstat") -> inPropstat = false
                        tagName.endsWith("response") -> {
                            inResponse = false
                            val href = currentHref
                            // 跳过 null / 根目录自身
                            if (!href.isNullOrEmpty()) {
                                // 先对 href 做 URL 解码（兼容非 ASCII 字符如中文、日文等，并保留文件名中的 '+'）
                                val decodedHref = try {
                                    java.net.URLDecoder.decode(href.replace("+", "%2B"), "UTF-8")
                                } catch (_: Exception) {
                                    href
                                }
                                // 将原始 href 转为相对于 baseUrl 的路径
                                // 兼容三种格式：
                                //   绝对 URL: https://host/webdav/动漫/ → /动漫/
                                //   域名绝对路径: /webdav/动漫/ → /动漫/
                                //   相对路径: 动漫/ → /动漫/
                                val relativePath = when {
                                    decodedHref.startsWith("http://") || decodedHref.startsWith("https://") -> {
                                        Uri.parse(decodedHref).path ?: decodedHref
                                    }
                                    basePath.isNotEmpty() && decodedHref.startsWith("$basePath/") -> {
                                        decodedHref.removePrefix(basePath)
                                    }
                                    basePath.isNotEmpty() && decodedHref == basePath -> {
                                        "/"
                                    }
                                    else -> decodedHref
                                }.trimEnd('/').let { if (it.isEmpty()) "/" else it }

                                // 跳过根目录自身 或 当前目录自身
                                if (relativePath != "/" && relativePath != normalizedQuery) {
                                    val name = currentName
                                        ?: relativePath.trimEnd('/').substringAfterLast('/')
                                            .ifEmpty { relativePath }

                                    results.add(
                                        WebDavResource(
                                            name = name,
                                            path = relativePath,
                                            isDirectory = currentIsDir,
                                            size = currentSize,
                                            lastModified = currentLastModified,
                                            createdAt = currentCreatedAt,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
            }
            parser.next()
        }

        return results
    }

    /**
     * 创建文件夹（MKCOL 方法）。
     */
    suspend fun createFolder(
        baseUrl: String,
        path: String,
        authHeader: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val normalizedBase = baseUrl.trimEnd('/')
            val url = if (path.startsWith("/")) "$normalizedBase$path" else "$normalizedBase/$path"
            val targetUrl = if (url.endsWith("/")) url else "$url/"

            val request = Request.Builder()
                .url(targetUrl)
                .header("Authorization", authHeader)
                .method("MKCOL", null)
                .build()

            client.newCall(request).execute().use { response ->
                // 405 = 目录已存在（RFC 4918），对“确保目录存在”的调用方来说等同于成功。
                if (response.isSuccessful || response.code == 201 || response.code == 405) {
                    Result.success(Unit)
                } else {
                    Result.failure(WebDavException("HTTP ${response.code}: ${response.message}", statusCode = response.code))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "createFolder failed for path=$path", e)
            Result.failure(e)
        }
    }

    /**
     * 删除资源（DELETE 方法）。
     */
    suspend fun delete(
        baseUrl: String,
        path: String,
        authHeader: String,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val normalizedBase = baseUrl.trimEnd('/')
            val url = if (path.startsWith("/")) "$normalizedBase$path" else "$normalizedBase/$path"

            val request = Request.Builder()
                .url(url)
                .header("Authorization", authHeader)
                .delete()
                .build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code == 204) {
                    Result.success(Unit)
                } else {
                    Result.failure(WebDavException("HTTP ${response.code}: ${response.message}", statusCode = response.code))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "delete failed for path=$path", e)
            Result.failure(e)
        }
    }

    /**
     * 移动资源（MOVE 方法）。
     */
    suspend fun move(
        baseUrl: String,
        sourcePath: String,
        destinationPath: String,
        authHeader: String,
        overwrite: Boolean = false,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val normalizedBase = baseUrl.trimEnd('/')
            val sourceUrl = if (sourcePath.startsWith("/")) "$normalizedBase$sourcePath" else "$normalizedBase/$sourcePath"
            val destUrl = buildEncodedDestUrl(normalizedBase, destinationPath)

            val request = Request.Builder()
                .url(sourceUrl)
                .header("Authorization", authHeader)
                .header("Destination", destUrl)
                .header("Overwrite", if (overwrite) "T" else "F")
                .method("MOVE", null)
                .build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code in 200..299) {
                    Result.success(Unit)
                } else {
                    Result.failure(WebDavException("HTTP ${response.code}: ${response.message}", statusCode = response.code))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "move failed from $sourcePath to $destinationPath", e)
            Result.failure(e)
        }
    }

    /**
     * 复制资源（COPY 方法）。
     */
    suspend fun copy(
        baseUrl: String,
        sourcePath: String,
        destinationPath: String,
        authHeader: String,
        overwrite: Boolean = false,
    ): Result<Unit> = withContext(Dispatchers.IO) {
        try {
            val normalizedBase = baseUrl.trimEnd('/')
            val sourceUrl = if (sourcePath.startsWith("/")) "$normalizedBase$sourcePath" else "$normalizedBase/$sourcePath"
            val destUrl = buildEncodedDestUrl(normalizedBase, destinationPath)

            val request = Request.Builder()
                .url(sourceUrl)
                .header("Authorization", authHeader)
                .header("Destination", destUrl)
                .header("Overwrite", if (overwrite) "T" else "F")
                .method("COPY", null)
                .build()

            client.newCall(request).execute().use { response ->
                if (response.isSuccessful || response.code in 200..299) {
                    Result.success(Unit)
                } else {
                    Result.failure(WebDavException("HTTP ${response.code}: ${response.message}", statusCode = response.code))
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "copy failed from $sourcePath to $destinationPath", e)
            Result.failure(e)
        }
    }

    /**
     * 构建 URL 编码的 Destination 头。
     * 对路径中的每一段单独编码，避免中文等非 ASCII 字符导致 HTTP 解析失败。
     */
    private fun buildEncodedDestUrl(baseUrl: String, path: String): String {
        val normalizedBase = baseUrl.trimEnd('/')
        val normalizedPath = if (path.startsWith("/")) path else "/$path"
        val encodedPath = normalizedPath.split("/").joinToString("/") { segment ->
            if (segment.isEmpty()) "" else Uri.encode(segment)
        }
        return "$normalizedBase$encodedPath"
    }

    /**
     * 上传文件到 WebDAV 服务器（PUT 方法）。
     */
    suspend fun put(
        baseUrl: String,
        path: String,
        data: ByteArray,
        authHeader: String,
        contentType: String = "application/octet-stream",
    ): Result<Unit> = withRetry {
        withContext(Dispatchers.IO) {
            try {
                val normalizedBase = baseUrl.trimEnd('/')
                val url = if (path.startsWith("/")) "$normalizedBase$path" else "$normalizedBase/$path"

                val request = Request.Builder()
                    .url(url)
                    .header("Authorization", authHeader)
                    .put(data.toRequestBody(contentType.toMediaType()))
                    .build()

                val response = client.newCall(request).execute()
                response.use { resp ->
                    if (resp.isSuccessful || resp.code in 200..299) {
                        // 消费 response body 确保连接完全 flush（某些 WebDAV 实现需要）
                        resp.body?.bytes()
                        Log.d(TAG, "PUT success for path=$path")
                        Result.success(Unit)
                    } else {
                        val errBody = resp.body?.string() ?: ""
                        Log.w(TAG, "PUT failed for path=$path: HTTP ${resp.code} body=$errBody")
                        Result.failure(WebDavException("HTTP ${resp.code}: ${resp.message}, body=$errBody", statusCode = resp.code))
                    }
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.e(TAG, "put failed for path=$path", e)
                Result.failure(e.asWebDavError())
            }
        }
    }

    /**
     * 从 WebDAV 服务器下载文件（GET 方法）。
     */
    suspend fun get(
        baseUrl: String,
        path: String,
        authHeader: String,
        maxBytes: Long = Long.MAX_VALUE,
    ): Result<ByteArray> = withRetry {
        withContext(Dispatchers.IO) {
            try {
                val normalizedBase = baseUrl.trimEnd('/')
                val url = if (path.startsWith("/")) "$normalizedBase$path" else "$normalizedBase/$path"

                val request = Request.Builder()
                    .url(url)
                    .header("Authorization", authHeader)
                    .get()
                    .build()

                client.newCall(request).readCancellable { resp ->
                    if (!resp.isSuccessful) {
                        return@readCancellable Result.failure(
                            WebDavException("HTTP ${resp.code}: ${resp.message}", statusCode = resp.code),
                        )
                    }
                    val body = checkNotNull(resp.body) { "服务器没有返回备份内容" }
                    require(body.contentLength() <= maxBytes) { "备份文件过大" }
                    val bytes = body.byteStream().use { input ->
                        val output = java.io.ByteArrayOutputStream()
                        val buffer = ByteArray(8192)
                        var total = 0L
                        while (true) {
                            val count = input.read(buffer)
                            if (count < 0) break
                            total += count
                            require(total <= maxBytes) { "备份文件过大" }
                            output.write(buffer, 0, count)
                        }
                        output.toByteArray()
                    }
                    Result.success(bytes)
                }
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (e: Exception) {
                Log.e(TAG, "get failed for path=$path", e)
                Result.failure(e.asWebDavError())
            }
        }
    }

    /**
     * 网络抖动（连接被重置、超时）在部分 WebDAV 服务端上很常见。
     * 读操作和幂等写入在 [MAX_NETWORK_RETRIES] 次内退避重试，非 IO 错误立即返回。
     */
    private suspend fun <T> withRetry(block: suspend () -> Result<T>): Result<T> {
        var last: Result<T>? = null
        for (attempt in 0..MAX_NETWORK_RETRIES) {
            val result = block()
            if (result.isSuccess) return result
            last = result
            if (!result.exceptionOrNull().isTransientNetworkError() || attempt == MAX_NETWORK_RETRIES) return result
            delay(RETRY_BASE_DELAY_MS * (attempt + 1))
        }
        return requireNotNull(last)
    }

    /** 映射后的 [WebDavException] 把原始 IOException 放在 cause 里，判断时要顺着 cause 找。 */
    private fun Throwable?.isTransientNetworkError(): Boolean = when {
        this == null -> false
        this is IOException -> true
        else -> cause.isTransientNetworkError()
    }

    /** 把底层网络异常换成可读的中文提示，避免界面直接显示 “Connection reset”。 */
    private fun Exception.asWebDavError(): Exception = when (this) {
        is SocketTimeoutException -> WebDavException("WebDAV 连接超时，请检查网络后重试", this)
        is SocketException -> WebDavException("WebDAV 连接被重置，请稍后重试", this)
        is IOException -> WebDavException("WebDAV 网络异常，请检查网络后重试", this)
        else -> this
    }

    /** [statusCode] 仅在服务器返回了非 2xx HTTP 状态时存在，供调用方区分 404 / 405 等语义。 */
    class WebDavException(
        message: String,
        cause: Throwable? = null,
        val statusCode: Int? = null,
    ) : Exception(message, cause)
}
