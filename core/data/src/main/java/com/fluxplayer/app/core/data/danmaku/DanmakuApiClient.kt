package com.fluxplayer.app.core.data.danmaku

import android.util.Base64
import android.util.Log
import com.fluxplayer.app.core.common.SharedHttpClient
import com.fluxplayer.app.core.model.AnimeMatch
import com.fluxplayer.app.core.model.DanmakuMatchCandidate
import com.fluxplayer.app.core.model.DanmakuMatchResponse
import com.fluxplayer.app.core.model.DanmakuSource
import com.fluxplayer.app.core.model.EpisodeInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit

/**
 * 弹幕 API 客户端 —— 兼容弹弹 play 开放平台 / 自建 API。
 *
 * 支持的端点：
 * - GET {baseUrl}/api/v2/search/anime?keyword=xxx      → 搜索动漫
 * - GET {baseUrl}/api/v2/bangumi/{animeId}              → 获取剧集列表
 * - GET {baseUrl}/api/v2/comment/{episodeId}            → 下载 Bilibili XML 弹幕
 *
 * 认证：弹弹 play 官方 API v2 需要签名验证（X-AppId + X-Timestamp + X-Signature）。
 * 当 source.appId 不为空时自动添加认证头。
 */
class DanmakuApiClient(
    private val client: OkHttpClient = DEFAULT_CLIENT,
) {

    companion object {
        private const val TAG = "DanmakuApiClient"
        private const val USER_AGENT =
            "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Mobile Safari/537.36"
        private const val FALLBACK_DD_APP_ID = "ddplayandroidv3"
        private const val FALLBACK_DD_APP_SECRET = "pDa60YtGYCGKBpw28KfMe5iFiZuooF6V"
        private const val MAX_ATTEMPTS = 3
        private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

        private val DEFAULT_CLIENT = SharedHttpClient.newBuilder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    /**
     * 通过文件特征/文件名精确匹配弹幕（弹弹 play `/api/v2/match`）。
     *
     * @param source 弹幕源配置
     * @param fileName 视频文件名（不含路径）
     * @param fileHash 本地文件前 16MB MD5（32位小写十六进制），云盘/流媒体传 32 个 '0'
     * @param fileSize 文件字节数，云盘/流媒体传 0
     * @param videoDurationSeconds 视频时长（秒），未知传 0
     * @param matchMode 匹配模式："hashAndFileName" 或 "fileNameOnly"
     * @return 匹配响应；若源不支持该接口或网络错误返回 null
     */
    suspend fun matchVideo(
        source: DanmakuSource,
        fileName: String,
        fileHash: String,
        fileSize: Long,
        videoDurationSeconds: Long,
        matchMode: String = "hashAndFileName",
    ): DanmakuMatchResponse? = withContext(Dispatchers.IO) {
        matchVideoImpl(source, fileName, fileHash, fileSize, videoDurationSeconds, matchMode)
    }

    private suspend fun matchVideoImpl(
        source: DanmakuSource,
        fileName: String,
        fileHash: String,
        fileSize: Long,
        videoDurationSeconds: Long,
        matchMode: String,
    ): DanmakuMatchResponse? {
        return try {
            val apiPath = "/api/v2/match"
            val url = buildUrl(source, apiPath)
            val payload = JSONObject().apply {
                put("fileName", fileName)
                put("fileHash", fileHash)
                put("fileSize", fileSize)
                put("videoDuration", videoDurationSeconds)
                put("matchMode", matchMode)
            }.toString()
            val request = buildRequest(source, apiPath, url)
                .post(payload.toRequestBody(JSON_MEDIA_TYPE))
                .build()
            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "matchVideo HTTP ${response.code} for source=${source.id} fileName=$fileName")
                    return null
                }
                val body = response.body?.string() ?: return null
                parseMatchResult(body)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "matchVideo failed for source=${source.id} fileName=$fileName", e)
            null
        }
    }

    /**
     * 搜索动漫。
     *
     * @param source 弹幕源配置
     * @param keyword 关键词
     * @return 匹配的动漫列表，失败返回空列表
     */
    suspend fun searchAnime(source: DanmakuSource, keyword: String): List<AnimeMatch> = withContext(Dispatchers.IO) {
        searchAnimeImpl(source, keyword)
    }

    /** 原实现：内部为阻塞网络调用，必须在 IO 线程执行 */
    private suspend fun searchAnimeImpl(source: DanmakuSource, keyword: String): List<AnimeMatch> {
        return try {
            val apiPath = "/api/v2/search/anime"
            val url = buildUrl(source, apiPath, mapOf("keyword" to keyword))
            val body = executeGetWithRetry(source, apiPath, url)?.body ?: return emptyList()
            parseSearchResult(body)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "searchAnime failed for keyword=$keyword", e)
            emptyList()
        }
    }

    /**
     * 获取动漫详情（包含剧集列表）。
     *
     * @param source 弹幕源配置
     * @param animeId 动漫 ID
     * @return 剧集列表，失败返回空列表
     */
    suspend fun getEpisodes(source: DanmakuSource, animeId: Int): List<EpisodeInfo> = withContext(Dispatchers.IO) {
        getEpisodesImpl(source, animeId)
    }

    /** 原实现：内部为阻塞网络调用，必须在 IO 线程执行 */
    private suspend fun getEpisodesImpl(source: DanmakuSource, animeId: Int): List<EpisodeInfo> {
        return try {
            val apiPath = "/api/v2/bangumi/$animeId"
            val url = buildUrl(source, apiPath)
            val body = executeGetWithRetry(source, apiPath, url)?.body ?: return emptyList()
            parseEpisodes(body, animeId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "getEpisodes failed for animeId=$animeId", e)
            emptyList()
        }
    }

    /**
     * 下载弹幕文件（Bilibili XML 格式）。
     *
     * @param source 弹幕源配置
     * @param episodeId 剧集 ID
     * @return 弹幕 XML 输入流，失败返回 null
     */
    suspend fun downloadDanmaku(source: DanmakuSource, episodeId: Int): InputStream? = withContext(Dispatchers.IO) {
        downloadDanmakuImpl(source, episodeId)
    }

    /** 原实现：内部为阻塞网络调用，必须在 IO 线程执行 */
    private suspend fun downloadDanmakuImpl(source: DanmakuSource, episodeId: Int): InputStream? {
        return try {
            val apiPath = "/api/v2/comment/$episodeId"
            val relatedUrl = buildUrl(source, apiPath, mapOf("withRelated" to "true", "chConvert" to "1"))
            // 优先拉取含第三方关联源的弹幕；若关联源导致超时/5xx，自动降级为仅拉主库弹幕
            val fetched = executeGetWithRetry(source, apiPath, relatedUrl)
                ?: executeGetWithRetry(
                    source,
                    apiPath,
                    buildUrl(source, apiPath, mapOf("withRelated" to "false", "chConvert" to "1")),
                )
                ?: return null

            val contentType = fetched.contentType
            val bodyStr = fetched.body
            Log.d(TAG, "downloadDanmaku: episodeId=$episodeId contentType=$contentType len=${bodyStr.length}")

            if (contentType.contains("xml", ignoreCase = true) ||
                (contentType.contains("text", ignoreCase = true) && !bodyStr.trimStart().startsWith("{"))
            ) {
                if (bodyStr.isBlank()) null else bodyStr.byteInputStream(Charsets.UTF_8)
            } else if (bodyStr.trimStart().startsWith("{")) {
                val xmlText = convertJsonToXml(bodyStr) ?: return null
                xmlText.byteInputStream(Charsets.UTF_8)
            } else if (bodyStr.isNotBlank()) {
                bodyStr.byteInputStream(Charsets.UTF_8)
            } else {
                null
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "downloadDanmaku failed for episodeId=$episodeId", e)
            null
        }
    }

    private data class HttpTextResponse(
        val contentType: String,
        val body: String,
    )

    /**
     * 带退避重试与鉴权兜底的 GET 请求：
     * - 网络抖动 / 429 / 5xx 自动重试（最多 3 次）
     * - 内置弹弹Play 源遇到 401/403（如设备时钟偏差导致签名失效）时自动切换至 AppSecret 鉴权兜底
     */
    private suspend fun executeGetWithRetry(
        source: DanmakuSource,
        apiPath: String,
        url: String,
    ): HttpTextResponse? {
        var useFallbackAuth = false
        for (attempt in 0 until MAX_ATTEMPTS) {
            try {
                val request = buildRequest(source, apiPath, url, useFallbackAuth).get().build()
                client.newCall(request).execute().use { response ->
                    val code = response.code
                    if (response.isSuccessful) {
                        val body = response.body?.string() ?: return null
                        return HttpTextResponse(
                            contentType = response.header("Content-Type", "") ?: "",
                            body = body,
                        )
                    }
                    Log.w(TAG, "GET $apiPath HTTP $code (attempt=${attempt + 1}, fallbackAuth=$useFallbackAuth)")
                    if ((code == 401 || code == 403) && source.id == DanmakuSource.DANDANPLAY.id && !useFallbackAuth) {
                        useFallbackAuth = true
                        continue
                    }
                    if (code != 429 && code < 500) {
                        return null
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "GET $apiPath failed (attempt=${attempt + 1}): ${e.message}")
            }
            if (attempt + 1 < MAX_ATTEMPTS) {
                delay(350L * (attempt + 1))
            }
        }
        return null
    }

    // ── 内部方法 ──────────────────────────────────────────

    /**
     * 构造 HTTP 请求（含认证头）。
     *
     * 当 source.appId 不为空时，使用签名验证模式添加请求头：
     * - X-AppId: source.appId
     * - X-Timestamp: 当前 Unix 时间戳（秒）
     * - X-Signature: base64(sha256(appId + timestamp + apiPath + token))
     */
    private fun buildRequest(
        source: DanmakuSource,
        apiPath: String,
        url: String,
        useFallbackSecretAuth: Boolean = false,
    ): Request.Builder {
        val builder = Request.Builder()
            .url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", "application/json")

        if (useFallbackSecretAuth && source.id == DanmakuSource.DANDANPLAY.id) {
            builder.addHeader("X-AppId", FALLBACK_DD_APP_ID)
            builder.addHeader("X-AppSecret", FALLBACK_DD_APP_SECRET)
        } else if (source.appId.isNotBlank() && source.token.isNotBlank()) {
            val timestamp = System.currentTimeMillis() / 1000
            val signature = generateSignature(
                source.appId,
                timestamp,
                apiPath,
                source.token,
            )
            builder.addHeader("X-AppId", source.appId)
            builder.addHeader("X-Timestamp", timestamp.toString())
            builder.addHeader("X-Signature", signature)
        }

        return builder
    }

    /**
     * 生成签名。
     *
     * 算法：base64(sha256(AppId + Timestamp + Path + AppSecret))
     */
    private fun generateSignature(
        appId: String,
        timestamp: Long,
        path: String,
        appSecret: String,
    ): String {
        val data = "$appId$timestamp$path$appSecret"
        val digest = MessageDigest.getInstance("SHA-256")
        val hash = digest.digest(data.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(hash, Base64.NO_WRAP)
    }

    /**
     * 构造完整 URL。
     *
     * 对于弹弹 play 官方：{baseUrl}/api/v2/{path}
     * 对于自建 API（如 danmu-api）：{baseUrl}/api/v2/{path}，
     * 其中 baseUrl 可能已包含 token（如 http://host:9321/87654321）
     */
    private fun buildUrl(
        source: DanmakuSource,
        path: String,
        params: Map<String, String> = emptyMap(),
    ): String {
        val base = source.baseUrl.trimEnd('/')
        val query = if (params.isNotEmpty()) {
            params.entries.joinToString("&") {
                "${it.key}=${URLEncoder.encode(it.value, "UTF-8")}"
            }
        } else ""

        return if (query.isNotEmpty()) "$base$path?$query" else "$base$path"
    }

    /** 解析 /api/v2/match 返回的 JSON */
    private fun parseMatchResult(jsonStr: String): DanmakuMatchResponse? {
        val root = JSONObject(jsonStr)
        if (!root.optBoolean("success", true)) {
            Log.w(TAG, "match API returned error: ${root.optString("errorMessage")}")
            return null
        }

        val isMatched = root.optBoolean("isMatched", false)
        val matchesArray = root.optJSONArray("matches")
        val candidates = mutableListOf<DanmakuMatchCandidate>()
        if (matchesArray != null) {
            for (i in 0 until matchesArray.length()) {
                val obj = matchesArray.optJSONObject(i) ?: continue
                val episodeId = obj.optInt("episodeId", 0).takeIf { it != 0 }
                    ?: obj.optString("episodeId", "").toIntOrNull()
                    ?: continue
                val animeId = obj.optInt("animeId", 0)
                candidates.add(
                    DanmakuMatchCandidate(
                        episodeId = episodeId,
                        animeId = animeId,
                        animeTitle = obj.optString("animeTitle", ""),
                        episodeTitle = obj.optString("episodeTitle", ""),
                        type = obj.optString("type", ""),
                        shift = obj.optDouble("shift", 0.0),
                    ),
                )
            }
        }
        return DanmakuMatchResponse(
            isMatched = isMatched,
            matches = candidates,
        )
    }

    /** 解析搜索返回的 JSON */
    private fun parseSearchResult(jsonStr: String): List<AnimeMatch> {
        val root = JSONObject(jsonStr)
        if (!root.optBoolean("success", true)) {
            Log.w(TAG, "search API returned error: ${root.optString("errorMessage")}")
            return emptyList()
        }

        val animesArray = root.optJSONArray("animes") ?: return emptyList()
        val results = mutableListOf<AnimeMatch>()

        for (i in 0 until animesArray.length()) {
            val obj = animesArray.optJSONObject(i) ?: continue
            results.add(
                AnimeMatch(
                    animeId = obj.optInt("animeId", 0),
                    title = obj.optString("animeTitle", ""),
                    type = obj.optString("type", ""),
                    summary = obj.optString("typeDescription", ""),
                    episodeCount = obj.optInt("episodeCount", 0),
                ),
            )
        }

        return results
    }

    /** 解析剧集列表 JSON */
    private fun parseEpisodes(jsonStr: String, animeId: Int): List<EpisodeInfo> {
        val root = JSONObject(jsonStr)

        // 兼容两种结构：
        // 1. {"bangumi": {"animeId":..., "episodes": [...]}}
        // 2. {"episodes": [...]}
        val bangumiObj = root.optJSONObject("bangumi")
        val episodesArray = bangumiObj?.optJSONArray("episodes")
            ?: root.optJSONArray("episodes")
            ?: return emptyList()

        val results = mutableListOf<EpisodeInfo>()

        for (i in 0 until episodesArray.length()) {
            val obj = episodesArray.optJSONObject(i) ?: continue

            val epTitle = obj.optString("episodeTitle", "")
            val epNumber = obj.optInt("episodeNumber", 0)
            // episodeId 可能是 Int 或 String
            val epId = obj.optInt("episodeId", 0).takeIf { it != 0 }
                ?: obj.optString("episodeId", "").toIntOrNull()
                ?: continue

            results.add(
                EpisodeInfo(
                    episodeId = epId,
                    animeId = animeId,
                    title = epTitle,
                    episodeNumber = epNumber,
                ),
            )
        }

        return results
    }

    /**
     * 将 JSON 格式的弹幕响应转为 Bilibili XML 流。
     *
     * 部分自建 API 可能返回 JSON 格式如 {"comments": [...], "danmaku": [...]}
     */
    private fun convertJsonToXml(jsonStr: String): String? {
        val root = JSONObject(jsonStr)
        Log.d(TAG, "convertJsonToXml: root keys=${root.names()?.toString()}")

        // 找出包含弹幕数据的数组
        val commentsArray = root.optJSONArray("comments")
            ?: root.optJSONArray("danmaku")
            ?: root.optJSONArray("items")
            ?: root.optJSONArray("list")
            ?: let {
                val data = root.opt("data")
                if (data is JSONArray) {
                    Log.d(TAG, "Found data array with ${data.length()} items")
                    data
                } else {
                    // 也检查 data.comments
                    val dataObj = root.optJSONObject("data")
                    dataObj?.optJSONArray("comments")
                        ?: dataObj?.optJSONArray("danmaku")
                        ?: dataObj?.optJSONArray("items")
                }
            }

        Log.d(TAG, "convertJsonToXml: commentsArray=${commentsArray?.length()} items")
        if (commentsArray == null || commentsArray.length() == 0) {
            return null
        }

        return buildString {
            appendLine("<?xml version=\"1.0\" encoding=\"UTF-8\"?>")
            appendLine("<i>")
            val total = commentsArray.length()
            val stride = DanmakuXmlHelper.computeStride(total)
            val unit = root.optString("timeUnit", root.optString("time_unit", ""))
            var i = 0
            while (i < total) {
                val item = commentsArray.optJSONObject(i)
                if (item != null) {
                    appendLine(formatCommentAsXml(item, unit))
                }
                i += stride
            }
            appendLine("</i>")
        }
    }

    /**
     * 将 JSON 弹幕对象格式化为 Bilibili XML <d> 元素。
     *
     * 支持多种字段映射：
     * | B站 p 字段 | JSON 字段                           |
     * |-----------|-------------------------------------|
     * | time      | time/p/start/progress/timeOffset    |
     * | mode      | mode/type                           |
     * | fontSize  | fontSize/size/font_size             |
     * | color     | color/c                             |
     */
    internal fun formatCommentAsXml(item: JSONObject, defaultUnit: String? = null): String {
        // 弹弹 play API 返回的 p 字段是 Bilibili 格式 "time,mode,color,pool"
        val packed = DanmakuJsonMetadata.parsePacked(item.optString("p", ""))
        val time = packed?.timeSeconds
            ?: listOf("time_ms", "timeMs", "progress", "time", "start")
                .firstNotNullOfOrNull { DanmakuJsonMetadata.parseTimeMs(item, it, defaultUnit) }
                ?.div(1000.0)
            ?: 0.0
        val mode = item.optInt("mode", -1).takeIf { it in 1..6 }
            ?: item.optInt("type", -1).takeIf { it in 1..6 }
            ?: packed?.mode
            ?: 1
        val fontSize = item.optInt("fontSize", -1).takeIf { it > 0 }
            ?: item.optInt("size", -1).takeIf { it > 0 }
            ?: packed?.fontSize?.toInt()
            ?: 25
        val rawColor = DanmakuJsonMetadata.colorFrom(item, "color", "c", "colour")
            ?: packed?.color
            ?: DanmakuXmlHelper.DEFAULT_WHITE_COLOR
        val color = DanmakuXmlHelper.normalizeColor(rawColor)
        val text = item.optString("text", "")
            .ifEmpty { item.optString("content", "") }
            .ifEmpty { item.optString("m", "") }

        if (time < 0.01 && text.length > 1) {
            Log.d(TAG, "  first comment: time=$time text=${text.take(20)}")
        }

        return buildString {
            append("  <d p=\"")
            append(time)
            append(',')
            append(mode)
            append(',')
            append(fontSize)
            append(',')
            append(color)
            append(",0,0,0,0\">")
            append(DanmakuXmlHelper.sanitizeAndEscapeXml(text))
            append("</d>")
        }
    }

    private fun escapeXml(text: String): String = buildString {
        for (c in text) {
            when (c) {
                '&' -> append("&amp;")
                '<' -> append("&lt;")
                '>' -> append("&gt;")
                '"' -> append("&quot;")
                '\'' -> append("&apos;")
                else -> append(c)
            }
        }
    }
}
