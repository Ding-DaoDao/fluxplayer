package com.fluxplayer.app.core.data.danmaku

import android.util.Log
import com.fluxplayer.app.core.common.SharedHttpClient
import com.fluxplayer.app.core.model.AnimeMatch
import com.fluxplayer.app.core.model.EpisodeInfo
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.math.ceil
import kotlin.random.Random

class MgtvDanmakuFetcher(
    private val client: OkHttpClient = SharedHttpClient.newBuilder()
        .connectTimeout(15L, TimeUnit.SECONDS)
        .readTimeout(30L, TimeUnit.SECONDS)
        .build(),
) : PlatformDanmakuFetcher {

    private val noRedirectClient: OkHttpClient by lazy {
        client.newBuilder()
            .followRedirects(false)
            .followSslRedirects(false)
            .build()
    }

    override val name: String = "芒果弹幕"
    override val sourceId: String = "mgtv"

    override fun match(url: String): Boolean {
        return url.contains("mgtv.com")
    }

    override suspend fun fetchDanmaku(url: String): InputStream? = withContext(Dispatchers.IO) {
        fetchDanmakuImpl(url)
    }

    /** 原实现：内部为阻塞网络调用，必须在 IO 线程执行 */
    private suspend fun fetchDanmakuImpl(url: String): InputStream? {
        Log.d(TAG, "fetchDanmaku called for $url")
        return try {
            val segments = url.split("/")
            if (segments.size < 6) {
                Log.w(TAG, "fetchDanmaku: url segments < 6")
                return null
            }

            val vid = segments[5].removeSuffix(".html").substringBefore("?")
            val cid = segments[4]

            // Try to get cdn_version for newer barrage format
            val danmuFrom = try {
                val versionUrl = "https://galaxy.bz.mgtv.com/getctlbarrage?version=3.0.0&vid=$vid&abroad=0&pid=0&os=&uuid=&deviceid=2cc092cb-f9df-4f4f-a1ce-33c7fe3575cf&cid=393717&ticket=&mac=&platform=0&appVersion=3.0.0&reqtype=form-post&callback=jsonp_1658216873648_19074&allowedRC=1"
                val req = Request.Builder()
                    .url(versionUrl)
                    .header("User-Agent", PC_UA)
                    .header("Referer", url)
                    .get()
                    .build()
                val body = client.newCall(req).execute().use { resp -> resp.body?.string() }
                if (body != null) {
                    val jsonMatch = Regex("""\{[\S\s]+\}""").find(body)
                    if (jsonMatch != null) {
                        JSONObject(jsonMatch.value).optJSONObject("data")
                            ?.optString("cdn_version")
                            ?.takeIf { it.isNotEmpty() }
                    } else {
                        null
                    }
                } else {
                    null
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }

            val lines = mutableListOf<String>()

            if (danmuFrom != null) {
                // 常规剧集和综艺：bullet-ws 分片拉取（单片失败重试 3 次，避免偶发抖动提前截断）
                var fileNum = 0
                var consecutiveFailures = 0
                while (fileNum < MAX_WS_SEGMENTS) {
                    val hitvUrl = "https://bullet-ws.hitv.com/$danmuFrom/$fileNum.json"
                    try {
                        val req = Request.Builder()
                            .url(hitvUrl)
                            .header("User-Agent", PC_UA)
                            .header("Referer", url)
                            .get()
                            .build()
                        val body = client.newCall(req).execute().use { resp ->
                            if (resp.isSuccessful) resp.body?.string() else null
                        }
                        if (body == null) {
                            consecutiveFailures++
                            if (consecutiveFailures >= 3) break
                            continue
                        }
                        consecutiveFailures = 0
                        val data = JSONObject(body).optJSONObject("data")
                        if (data == null) {
                            fileNum++
                            continue
                        }
                        val items = data.optJSONArray("items")
                        if (items != null) {
                            for (i in 0 until items.length()) {
                                val item = items.optJSONObject(i) ?: continue
                                formatMgtvBarrage(item)?.let(lines::add)
                            }
                        }
                        fileNum++
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        consecutiveFailures++
                        if (consecutiveFailures >= 3) break
                    }
                }
            } else {
                // 电影/DVD/无 cdn_version 分支：优先查视频总时长，按 1 分钟切片每批 16 片并发拉取
                val durationMs = fetchVideoDurationMs(vid, url)
                if (durationMs > 0L) {
                    val endMs = durationMs + 60_000L
                    val plan = mutableListOf<Long>()
                    var t = 0L
                    while (t < endMs && plan.size < MAX_OP_SLICES) {
                        plan.add(t)
                        t += 60_000L
                    }
                    Log.d(TAG, "MGTV opbarrage concurrent plan: ${plan.size} slices for vid=$vid")
                    for (batch in plan.chunked(OP_CONCURRENT_BATCH)) {
                        val batchResults = coroutineScope {
                            batch.map { sliceMs ->
                                async(Dispatchers.IO) {
                                    fetchOpBarrageSlice(vid, cid, sliceMs, url)
                                }
                            }.awaitAll()
                        }
                        for (sliceLines in batchResults) {
                            lines.addAll(sliceLines)
                        }
                    }
                } else {
                    // 兜底：无法获取时长时退回顺序拉取（带单段重试）
                    var errNum = 0
                    var failNum = 0
                    var time = 0L
                    while (true) {
                        val slice = fetchOpBarrageRaw(vid, cid, time, url)
                        if (slice == null) {
                            failNum++
                            if (failNum < 3) continue
                            break
                        }
                        failNum = 0
                        val items = slice.optJSONArray("items")
                        if (items == null || items.length() == 0) {
                            errNum++
                            if (errNum > 2) break
                            time = slice.optLong("next", time + 60_000L)
                            continue
                        }
                        errNum = 0
                        for (i in 0 until items.length()) {
                            val item = items.optJSONObject(i) ?: continue
                            formatMgtvBarrage(item)?.let(lines::add)
                        }
                        time = slice.optLong("next", time + 60_000L)
                    }
                }
            }

            if (lines.isEmpty()) {
                Log.w(TAG, "fetchDanmaku: no danmaku data for $url")
                return null
            }

            DanmakuXmlHelper.buildCappedXmlStream(lines)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "fetchDanmaku failed for $url", e)
            null
        }
    }

    private fun fetchVideoDurationMs(vid: String, referer: String): Long {
        val infoUrl = "https://pcweb.api.mgtv.com/video/info?vid=$vid&_support=10000000&version=5.5.35&allowedRC=1"
        repeat(2) {
            try {
                val req = Request.Builder()
                    .url(infoUrl)
                    .header("User-Agent", PC_UA)
                    .header("Referer", referer)
                    .get()
                    .build()
                val body = client.newCall(req).execute().use { resp ->
                    if (resp.isSuccessful) resp.body?.string() else null
                } ?: return@repeat
                val timeStr = JSONObject(body)
                    .optJSONObject("data")
                    ?.optJSONObject("info")
                    ?.optString("time", "")
                    .orEmpty()
                if (timeStr.isNotBlank()) {
                    var totalSec = 0L
                    for (part in timeStr.split(":")) {
                        totalSec = totalSec * 60L + (part.trim().toLongOrNull() ?: 0L)
                    }
                    if (totalSec > 0L) return totalSec * 1000L
                }
                return 0L
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
            }
        }
        return 0L
    }

    private fun fetchOpBarrageRaw(vid: String, cid: String, timeMs: Long, referer: String): JSONObject? {
        val barrageUrl = "https://galaxy.bz.mgtv.com/cdn/opbarrage?version=3.0.0&vid=$vid&abroad=0&pid=0&os=&uuid=&deviceid=2cc092cb-f9df-4f4f-a1ce-33c7fe3575cf&cid=$cid&ticket=&mac=&platform=0&time=$timeMs&device=0&allowedRC=1&appVersion=3.0.0&reqtype=form-post&callback=cb$timeMs&allowedRC=1"
        return try {
            val req = Request.Builder()
                .url(barrageUrl)
                .header("User-Agent", PC_UA)
                .header("Referer", referer)
                .get()
                .build()
            val body = client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            } ?: return null
            val jsonMatch = Regex("""\{[\S\s]+\}""").find(body) ?: return null
            JSONObject(jsonMatch.value).optJSONObject("data")
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchOpBarrageSlice(vid: String, cid: String, timeMs: Long, referer: String): List<String> {
        val data = fetchOpBarrageRaw(vid, cid, timeMs, referer) ?: return emptyList()
        val items = data.optJSONArray("items") ?: return emptyList()
        val result = ArrayList<String>(items.length())
        for (i in 0 until items.length()) {
            val item = items.optJSONObject(i) ?: continue
            formatMgtvBarrage(item)?.let(result::add)
        }
        return result
    }

    private fun formatMgtvBarrage(item: JSONObject): String? {
        val time = item.optLong("time", -1L)
        if (time < 0) return null

        val timepoint = time / 1000.0
        val ct = if (item.isNull("v2_position") || item.optInt("v2_position", 0) == 0) 1 else 5

        val safeText = DanmakuXmlHelper.sanitizeAndEscapeXml(item.optString("content", ""))
        if (safeText.isEmpty()) return null

        var color = DanmakuXmlHelper.DEFAULT_WHITE_COLOR
        val v2Color = item.optJSONObject("v2_color")
        if (v2Color != null) {
            val left = v2Color.optJSONObject("color_left")
            if (left != null) {
                val r = left.optInt("r", 255)
                val g = left.optInt("g", 255)
                val b = left.optInt("b", 255)
                color = DanmakuXmlHelper.normalizeColor((r shl 16) or (g shl 8) or b)
            }
        }

        return "  <d p=\"$timepoint,$ct,25,$color,0\">$safeText</d>"
    }

    private fun extractMgtvVid(url: String): String? {
        val segments = url.split("/")
        if (segments.size >= 6) {
            val candidate = segments[5].split(".")[0]
            val cleaned = candidate.split("?")[0]
            if (cleaned.all { it.isDigit() } && cleaned.length in 5..20) {
                return cleaned
            }
            if (cleaned.isNotBlank()) return cleaned
        }

        val patterns = listOf(
            Regex("""/(\d+)\.html"""),
            Regex("""/v/(\d+)"""),
            Regex("""id=(\d+)"""),
        )
        for (pattern in patterns) {
            val match = pattern.find(url)
            if (match != null) return match.groupValues[1]
        }
        return null
    }

    private fun resolveVidFromClipPage(clipId: String): String {
        val clipUrl = "https://www.mgtv.com/b/$clipId.html"
        // 1. 先检查 302 Location 跳转
        try {
            val req = Request.Builder()
                .url(clipUrl)
                .header("User-Agent", PC_UA)
                .get()
                .build()
            noRedirectClient.newCall(req).execute().use { resp ->
                val loc = resp.header("Location").orEmpty()
                val match = Regex("""/b/\d+/(\d+)\.html""").find(loc)
                if (match != null) return match.groupValues[1]
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }

        // 2. 兜底抓取页面 HTML 提取 videoId
        try {
            val req = Request.Builder()
                .url(clipUrl)
                .header("User-Agent", PC_UA)
                .get()
                .build()
            val html = client.newCall(req).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string().orEmpty() else ""
            }
            val match = Regex("""videoId=(\d+)""").find(html)
                ?: Regex("""/b/\d+/(\d+)\.html""").find(html)
            if (match != null) return match.groupValues[1]
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
        }

        return ""
    }

    override suspend fun search(keyword: String): List<AnimeMatch> = withContext(Dispatchers.IO) {
        searchImpl(keyword)
    }

    /** 使用芒果新版 aphone/search/rebirth/v2 搜索接口（兼容单个合集V2/V3 与 dataJcross/dataQcross/playBean） */
    private suspend fun searchImpl(keyword: String): List<AnimeMatch> {
        Log.d(TAG, "========== search START: keyword=$keyword ==========")
        return try {
            val encoded = URLEncoder.encode(keyword, "UTF-8")
            val did = Random.nextLong(100_000_000_000_000L, 9_999_999_999_999_999L).toString()
            val seqId = System.currentTimeMillis().toString()
            val url = "https://mobileso.bz.mgtv.com/aphone/search/rebirth/v2?q=$encoded" +
                "&_support=10100001&device=23127PN0CC&osVersion=16&appVersion=9.3.3" +
                "&did=$did&mac=$did&seqId=$seqId&ticket=&userId=0&osType=android&type=10&abroad=0"

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", PC_UA)
                .get()
                .build()

            val body = client.newCall(request).execute().use { response ->
                Log.d(TAG, "search: HTTP ${response.code}")
                if (!response.isSuccessful) {
                    Log.w(TAG, "search: HTTP ${response.code} FAILED")
                    return emptyList()
                }
                response.body?.string().orEmpty()
            }
            if (body.isBlank()) {
                Log.w(TAG, "search: empty body")
                return emptyList()
            }

            val contents = JSONObject(body)
                .optJSONObject("data")
                ?.optJSONArray("contents")
                ?: return emptyList()

            val results = mutableListOf<AnimeMatch>()
            val seenUrls = mutableSetOf<String>()
            for (ci in 0 until contents.length()) {
                val blk = contents.optJSONObject(ci) ?: continue
                val blkName = blk.optString("name", "")
                // 芒果新增「单个合集V3」（独播新剧常只在 V3），V2 同步保留
                if (blkName != "单个合集V2" && blkName != "单个合集V3") continue

                val arr = blk.optJSONArray("data") ?: continue
                for (di in 0 until arr.length()) {
                    val item = arr.optJSONObject(di) ?: continue
                    val clipId = item.optString("clipId", "").trim()
                    var vid = ""

                    // 1. 优先从 dataJcross 取第一集 partId
                    val jcross = item.optJSONArray("dataJcross")
                    var jcFallback = ""
                    if (jcross != null) {
                        for (ji in 0 until jcross.length()) {
                            val ep = jcross.optJSONObject(ji) ?: continue
                            val partId = ep.optString("partId", "").trim()
                            if (partId.isEmpty()) continue
                            if (ep.optString("title", "").trim() == "1") {
                                vid = partId
                                break
                            }
                            if (jcFallback.isEmpty()) jcFallback = partId
                        }
                    }
                    if (vid.isEmpty()) vid = jcFallback

                    // 2. 兼容老字段 dataQcross
                    if (vid.isEmpty()) {
                        val qcross = item.optJSONArray("dataQcross")
                        if (qcross != null) {
                            for (qi in 0 until qcross.length()) {
                                val ep = qcross.optJSONObject(qi) ?: continue
                                val partId = ep.optString("partId", "").trim()
                                if (partId.isNotEmpty()) {
                                    vid = partId
                                    break
                                }
                            }
                        }
                    }

                    // 3. 顶层 partId
                    if (vid.isEmpty()) {
                        vid = item.optString("partId", "").trim()
                    }

                    // 4. 电影正片 vid 在 playBean.id（放在 Jcross/Qcross 之后，避免剧集取到精彩片段）
                    if (vid.isEmpty()) {
                        vid = item.optJSONObject("playBean")?.optString("id", "")?.trim().orEmpty()
                    }

                    // 5. 少数动画电影三处全空，通过 clipId 页面 302/HTML 换真实 vid
                    if (vid.isEmpty() && clipId.isNotEmpty()) {
                        vid = resolveVidFromClipPage(clipId)
                    }

                    if (clipId.isEmpty() || vid.isEmpty()) continue

                    val rawTitle = item.optString("title", "")
                    val title = Regex("<[^>]+>").replace(rawTitle, "").trim()
                    if (title.isEmpty()) continue

                    val fullUrl = "https://www.mgtv.com/b/$clipId/$vid.html"
                    if (!seenUrls.add(fullUrl)) continue

                    results.add(
                        AnimeMatch(
                            animeId = fullUrl.hashCode(),
                            title = title,
                            type = "芒果TV",
                            url = fullUrl,
                        ),
                    )
                }
            }

            Log.d(TAG, "search: parsed ${results.size} results")
            results
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "search: EXCEPTION ${e.javaClass.simpleName}: ${e.message}", e)
            emptyList()
        }
    }

    override suspend fun getEpisodes(anime: AnimeMatch): List<EpisodeInfo> = withContext(Dispatchers.IO) {
        getEpisodesImpl(anime)
    }

    private fun fetchEpisodePage(vid: String, page: Int, attempt: Int, referer: String): JSONObject? {
        val bust = if (attempt > 0) "&_r=${System.currentTimeMillis()}$attempt" else ""
        val pageUrl = "https://pcweb.api.mgtv.com/episode/list?_support=10000000&version=5.5.35" +
            "&video_id=$vid&page=$page&size=30&allowedRC=1&_support=10000000$bust"
        return try {
            val body = client.newCall(
                Request.Builder()
                    .url(pageUrl)
                    .header("User-Agent", PC_UA)
                    .header("Referer", referer)
                    .get()
                    .build(),
            ).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            } ?: return null
            val data = JSONObject(body).optJSONObject("data") ?: return null
            if (data.optJSONArray("list") != null) data else null
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    /** 原实现：内部为阻塞网络调用，必须在 IO 线程执行 */
    private suspend fun getEpisodesImpl(anime: AnimeMatch): List<EpisodeInfo> {
        Log.d(TAG, "========== getEpisodes START: title=${anime.title} url=${anime.url} ==========")
        return try {
            val url = anime.url.orEmpty()
            if (url.isBlank()) {
                Log.w(TAG, "getEpisodes: blank URL")
                return emptyList()
            }

            val vid = extractMgtvVid(url)
            if (vid.isNullOrBlank()) {
                Log.w(TAG, "getEpisodes: cannot extract vid from $url")
                return emptyList()
            }

            val firstData = fetchEpisodePage(vid, 1, 0, url)
                ?: fetchEpisodePage(vid, 1, 1, url)
                ?: return emptyList()

            val totalCount = firstData.optInt("count", 0)
            val totalPageRaw = firstData.optInt("total_page", 1).coerceAtLeast(1)
            val needPages = if (totalCount > 0) ceil(totalCount / 30.0).toInt() else totalPageRaw
            val pageTotal = maxOf(totalPageRaw, needPages)

            val allEpisodes = mutableListOf<EpisodeInfo>()
            val seenUrls = mutableSetOf<String>()

            addEpisodesFromList(firstData.optJSONArray("list") ?: JSONArray(), url, allEpisodes, seenUrls)

            // 每页最多重试 3 次：请求失败或整页均已收集（说明接口回退返回了上一页）时重试
            for (page in 2..pageTotal) {
                for (attempt in 0 until 3) {
                    val pageData = fetchEpisodePage(vid, page, attempt, url) ?: continue
                    val added = addEpisodesFromList(
                        pageData.optJSONArray("list") ?: JSONArray(),
                        url,
                        allEpisodes,
                        seenUrls,
                    )
                    if (added > 0) break
                }
            }

            // 末页兜底：芒果对超范围页码会钳制返回最后一页，防止中间页失败漏掉最新集
            if (totalCount > 0 && allEpisodes.size < totalCount) {
                for (attempt in 0 until 2) {
                    val lastData = fetchEpisodePage(vid, pageTotal + 99, attempt, url) ?: continue
                    addEpisodesFromList(lastData.optJSONArray("list") ?: JSONArray(), url, allEpisodes, seenUrls)
                }
            }

            Log.d(TAG, "getEpisodes: total ${allEpisodes.size} episodes")
            allEpisodes
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "getEpisodes: EXCEPTION ${e.javaClass.simpleName}: ${e.message}", e)
            emptyList()
        }.also {
            Log.d(TAG, "========== getEpisodes END: ${it.size} episodes ==========")
        }
    }

    private fun addEpisodesFromList(
        list: JSONArray,
        baseUrl: String,
        result: MutableList<EpisodeInfo>,
        seenUrls: MutableSet<String>,
    ): Int {
        var added = 0
        for (i in 0 until list.length()) {
            val it = list.optJSONObject(i) ?: continue

            val corner = it.optJSONArray("corner")
            var status = ""
            if (corner != null && corner.length() > 0) {
                val firstCorner = corner.optJSONObject(0)
                if (firstCorner != null) {
                    status = firstCorner.optString("font", "")
                }
            }

            if (Regex("预|花絮").containsMatchIn(status)) continue

            val epRelUrl = it.optString("url", "")
            if (epRelUrl.isBlank() || !seenUrls.add(epRelUrl)) continue

            val ts = it.optString("ts", "")
            val t1 = it.optString("t1", "")
            val t2 = it.optString("t2", "")
            val datePart = ts.split(" ").firstOrNull() ?: ""
            val title = buildString {
                if (datePart.isNotBlank()) {
                    append(datePart)
                    append("\t")
                }
                append(t1)
                if (t2.isNotBlank()) {
                    append("_")
                    append(t2)
                }
            }

            val epUrl = "https://www.mgtv.com$epRelUrl"
            result.add(
                EpisodeInfo(
                    episodeId = epUrl.hashCode(),
                    animeId = baseUrl.hashCode(),
                    title = title,
                    episodeNumber = result.size + 1,
                    url = epUrl,
                ),
            )
            added++
        }
        return added
    }

    companion object {
        private const val MAX_WS_SEGMENTS = 500
        private const val MAX_OP_SLICES = 720
        private const val OP_CONCURRENT_BATCH = 16
        private const val PC_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        private const val TAG = "MgtvDanmakuFetcher"
    }
}
