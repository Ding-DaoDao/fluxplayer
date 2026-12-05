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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.ByteArrayInputStream
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

class TencentDanmakuFetcher(
    private val client: OkHttpClient = SharedHttpClient.newBuilder()
        .connectTimeout(15L, TimeUnit.SECONDS)
        .readTimeout(30L, TimeUnit.SECONDS)
        .build()
) : PlatformDanmakuFetcher {

    override val name: String = "腾讯弹幕"
    override val sourceId: String = "tencent"

    override fun match(url: String): Boolean {
        return url.contains("v.qq.com") || url.contains("film.qq.com")
    }

    override suspend fun fetchDanmaku(url: String): InputStream? = withContext(Dispatchers.IO) {
        fetchDanmakuImpl(url)
    }

    /** 原实现：内部为阻塞网络调用，必须在 IO 线程执行 */
    private suspend fun fetchDanmakuImpl(url: String): InputStream? {
        Log.d(TAG, "fetchDanmaku called for $url")
        return try {
            val vid = extractVid(url)
            if (vid == null) {
                Log.w(TAG, "Failed to extract vid from $url")
                return null
            }
            Log.d(TAG, "fetchDanmaku: extracted vid=$vid")
            val result = fetchDanmakuByVid(vid, url)
            if (result == null) {
                Log.w(TAG, "fetchDanmakuByVid returned null")
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "fetchDanmaku failed for $url", e)
            null
        }
    }

    private fun extractVid(url: String): String? {
        val cleaned = url.split("?")[0]

        if (cleaned.endsWith(".html")) {
            val segments = cleaned.split("/")
            val last = segments.lastOrNull() ?: return null
            val vid = last.removeSuffix(".html")
            if (vid.length in 10..20) return vid
        }

        val vidPattern = Regex("[?&]vid=([^&]+)", RegexOption.IGNORE_CASE)
        val match = vidPattern.find(url)
        if (match != null) return match.groupValues[1]

        return null
    }

    private suspend fun fetchDanmakuByVid(vid: String, referer: String): InputStream? {
        var resolvedVid = vid
        var segmentNames = fetchSegmentNames(resolvedVid)
        if (segmentNames == null) {
            // 电影/聚合链接传入的可能是 cid 而非 vid，尝试反查真实 vid
            val realVid = resolveVidFromCid(vid)
            if (realVid != null && realVid != vid) {
                Log.d(TAG, "fetchDanmakuByVid: resolved cid=$vid -> realVid=$realVid")
                resolvedVid = realVid
                segmentNames = fetchSegmentNames(resolvedVid)
            }
        }
        if (segmentNames.isNullOrEmpty()) {
            Log.w(TAG, "fetchDanmakuByVid: no segments for vid=$resolvedVid")
            return null
        }
        Log.d(TAG, "fetchDanmakuByVid: ${segmentNames.size} segments, first=${segmentNames.first()}")

        val lines = fetchSegmentsConcurrent(resolvedVid, segmentNames, referer)
        return DanmakuXmlHelper.buildCappedXmlStream(lines)
    }

    private fun resolveVidFromCid(cid: String): String? {
        return try {
            val url = "https://pbaccess.video.qq.com/trpc.videosearch.search_cgi.http/load_playsource_list_info" +
                "?pageNum=0&id=$cid&dataType=2&pageContext=need_async%3Dtrue&scene=2&platform=2" +
                "&appId=10718&site=qq&vappid=34382579&vsecret=e496b057758aeb04b3a2d623c952a1c47e04ffb0a01e19cf" +
                "&g_tk=&g_vstk=&g_actk="
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", PC_UA)
                .header("Referer", "https://v.qq.com/")
                .get()
                .build()
            val body = client.newCall(request).execute().use { resp ->
                if (resp.isSuccessful) resp.body?.string() else null
            } ?: return null
            JSONObject(body)
                .optJSONObject("data")
                ?.optJSONObject("normalList")
                ?.optJSONArray("itemList")
                ?.optJSONObject(0)
                ?.optJSONObject("videoInfo")
                ?.optJSONArray("firstBlockSites")
                ?.optJSONObject(0)
                ?.optJSONArray("episodeInfoList")
                ?.optJSONObject(0)
                ?.optString("id", "")
                ?.takeIf { it.isNotBlank() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }
    }

    private fun fetchSegmentNames(vid: String): List<String>? {
        return try {
            val url = "https://dm.video.qq.com/barrage/base/$vid"
            Log.d(TAG, "fetchSegmentNames: $url")

            val request = Request.Builder()
                .url(url)
                .header("User-Agent", PC_UA)
                .header("Referer", "https://v.qq.com/")
                .get()
                .build()

            val body = client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    Log.w(TAG, "fetchSegmentNames HTTP ${response.code} for vid=$vid")
                    return null
                }

                response.body?.string() ?: run {
                    Log.w(TAG, "fetchSegmentNames: empty body for vid=$vid")
                    return null
                }
            }

            val json = JSONObject(body)
            val total = json.optString("total", "0")
            Log.d(TAG, "fetchSegmentNames: total=$total, body=${body.take(300)}")

            val indexObj = json.optJSONObject("segment_index")
            if (indexObj != null && indexObj.length() > 0) {
                val names = mutableListOf<String>()
                val keys = indexObj.keys()
                while (keys.hasNext()) {
                    val key = keys.next()
                    val seg = indexObj.optJSONObject(key)
                    if (seg != null) {
                        val name = seg.optString("segment_name", "")
                        if (name.isNotBlank()) names.add(name)
                    }
                }
                names.sort()
                return names.take(MAX_SEGMENTS)
            }

            val indexArr = json.optJSONArray("segment_index")
            if (indexArr != null && indexArr.length() > 0) {
                val names = mutableListOf<String>()
                for (i in 0 until indexArr.length()) {
                    val seg = indexArr.optJSONObject(i) ?: continue
                    val name = seg.optString("segment_name", "")
                    if (name.isNotBlank()) names.add(name)
                }
                return names.take(MAX_SEGMENTS)
            }

            Log.w(TAG, "fetchSegmentNames: no segment_index found")
            null
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "fetchSegmentNames failed for vid=$vid", e)
            null
        }
    }

    private suspend fun fetchSegmentsConcurrent(vid: String, names: List<String>, referer: String): List<String> {
        val results = mutableListOf<String>()
        for (batch in names.chunked(CONCURRENT_SEGMENT_BATCH)) {
            val batchLines = coroutineScope {
                batch.map { name ->
                    async(Dispatchers.IO) {
                        fetchSingleSegment(vid, name, referer)
                    }
                }.awaitAll()
            }
            for (segLines in batchLines) {
                results.addAll(segLines)
            }
        }
        return results
    }

    private fun fetchSingleSegment(vid: String, name: String, referer: String): List<String> {
        return try {
            val url = "https://dm.video.qq.com/barrage/segment/$vid/$name"
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", PC_UA)
                .header("Referer", referer)
                .get()
                .build()

            val body = client.newCall(request).execute().use { response ->
                if (response.isSuccessful) response.body?.string() else null
            } ?: return emptyList()
            if (body.isBlank() || body == "null") return emptyList()

            val json = JSONObject(body)
            val barrageList = json.optJSONArray("barrage_list") ?: return emptyList()
            val lines = ArrayList<String>(barrageList.length())
            for (i in 0 until barrageList.length()) {
                val item = barrageList.optJSONObject(i) ?: continue
                formatBarrageItem(item)?.let(lines::add)
            }
            lines
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "fetchSegment $name failed", e)
            emptyList()
        }
    }

    private fun formatBarrageItem(item: JSONObject): String? {
        val timeOffset = item.optLong("time_offset", -1L)
        if (timeOffset < 0) return null

        val timepoint = timeOffset / 1000.0
        val safeText = DanmakuXmlHelper.sanitizeAndEscapeXml(item.optString("content", ""))
        if (safeText.isEmpty()) return null

        val contentStyle = item.optString("content_style", "")
        val color = DanmakuXmlHelper.normalizeColor(parseColor(contentStyle))

        return "  <d p=\"$timepoint,1,25,$color,0\">$safeText</d>"
    }

    private fun parseColor(contentStyle: String): Int {
        if (contentStyle.isBlank()) return 0xFFFFFF
        return try {
            val match = Regex("""\[["']([\dA-Fa-f]+)""").find(contentStyle)
            if (match != null) {
                match.groupValues[1].toInt(16)
            } else 0xFFFFFF
        } catch (e: Exception) {
            0xFFFFFF
        }
    }

    private fun containsInvalidChars(s: String): Boolean {
        for (c in s) {
            if (c == '<' || c == '>' || c == '&' || c == ' ' || c == '\b') return true
        }
        return false
    }

    private fun escapeXml(text: String): String {
        val sb = StringBuilder()
        for (c in text) {
            when (c) {
                '&' -> sb.append("&amp;")
                '<' -> sb.append("&lt;")
                '>' -> sb.append("&gt;")
                '"' -> sb.append("&quot;")
                '\'' -> sb.append("&apos;")
                else -> sb.append(c)
            }
        }
        return sb.toString()
    }

    override suspend fun search(keyword: String): List<AnimeMatch> = withContext(Dispatchers.IO) {
        searchImpl(keyword)
    }

    /** 原实现：内部为阻塞网络调用，必须在 IO 线程执行 */
    private suspend fun searchImpl(keyword: String): List<AnimeMatch> {
        Log.d(TAG, "========== search START: keyword=$keyword ==========")
        return try {
            val encoded = URLEncoder.encode(keyword, "UTF-8")
            val dataVersion = resolveDataVersion()

            if (dataVersion.isNullOrBlank()) {
                Log.w(TAG, "search: resolveDataVersion returned null, trying fallback search")
                val fallback = fallbackSearch(keyword)
                Log.d(TAG, "search: fallback returned ${fallback.size} results")
                return fallback
            }

            Log.d(TAG, "search: resolved dataVersion=$dataVersion")

            val bodyJson = JSONObject().apply {
                put("version", dataVersion)
                put("clientType", 1)
                put("filterValue", "")
                put("uuid", "9C771991-2BD9-4200-AE44-898D626738EE")
                put("retry", 0)
                put("query", keyword)
                put("pagenum", 0)
                put("pagesize", 30)
                put("queryFrom", 110)
                put("searchDatakey", "")
                put("transInfo", "")
                put("isneedQc", true)
                put("preQid", "")
                put("adClientInfo", "")
                put("extraInfo", JSONObject().apply {
                    put("isNewMarkLabel", "1")
                    put("multi_terminal_pc", "1")
                    put("themeType", "1")
                    put("sugRelatedIds", "{}")
                    put("appVersion", "")
                })
            }

            val requestUrl = "https://pbaccess.video.qq.com/trpc.videosearch.mobile_search.MultiTerminalSearch/MbSearch?vplatform=2"
            Log.d(TAG, "search: POST $requestUrl")
            val request = Request.Builder()
                .url(requestUrl)
                .header("User-Agent", PC_UA)
                .header("Referer", "https://v.qq.com")
                .header("Origin", "https://v.qq.com")
                .header("Content-Type", "application/json")
                .header("Accept", "application/json")
                .post(bodyJson.toString().toRequestBody("application/json; charset=UTF-8".toMediaType()))
                .build()

            val (isSuccessful, httpCode, body) = client.newCall(request).execute().use { response ->
                Log.d(TAG, "search: MbSearch HTTP ${response.code}")
                Triple(response.isSuccessful, response.code, response.body?.string() ?: "")
            }

            if (!isSuccessful) {
                Log.w(TAG, "search: MbSearch FAILED HTTP=$httpCode body=${body.take(200)}")
                val fallback = fallbackSearch(keyword)
                Log.d(TAG, "search: fallback returned ${fallback.size} results")
                return fallback
            }

            if (body.isBlank()) {
                Log.w(TAG, "search: MbSearch response body is empty")
                val fallback = fallbackSearch(keyword)
                Log.d(TAG, "search: fallback returned ${fallback.size} results")
                return fallback
            }

            Log.d(TAG, "search: MbSearch response body len=${body.length}, sample=${body.take(200)}")
            val json = JSONObject(body)

            val keyList = json.keys().asSequence().toList()
            Log.d(TAG, "search: MbSearch response top-level keys=$keyList")

            val data = json.optJSONObject("data")
            if (data != null) {
                val searchResults = parseSearchResults(data, keyword)
                Log.d(TAG, "search: parseSearchResults returned ${searchResults.size} items")
                if (searchResults.isEmpty()) {
                    Log.w(TAG, "search: parseSearchResults empty, data keys=${data.keys().asSequence().toList()}")
                }
                return searchResults
            }

            Log.w(TAG, "search: MbSearch response has no 'data' object, body=${body.take(500)}")
            val fallback = fallbackSearch(keyword)
            Log.d(TAG, "search: fallback returned ${fallback.size} results")
            fallback
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "search: EXCEPTION ${e.javaClass.simpleName}: ${e.message}", e)
            try {
                fallbackSearch(keyword)
            } catch (e2: CancellationException) {
                throw e2
            } catch (e2: Exception) {
                Log.e(TAG, "search: fallbackSearch also EXCEPTION ${e2.javaClass.simpleName}: ${e2.message}", e2)
                emptyList()
            }
        }.also {
            Log.d(TAG, "========== search END: ${it.size} results ==========")
        }
    }

    private fun resolveDataVersion(): String? {
        return try {
            val htmlRequest = Request.Builder()
                .url("https://v.qq.com/x/search/?q=&queryFrom=")
                .header("User-Agent", PC_UA)
                .get()
                .build()

            val html = client.newCall(htmlRequest).execute().use { htmlResponse ->
                htmlResponse.body?.string()
            } ?: run {
                Log.w(TAG, "resolveDataVersion: HTML response body is null")
                return null
            }

            val scriptRegex = Regex("""<script\s+[^>]*src\s*=\s*"([^"]+)""")
            val matchResult = scriptRegex.find(html)
            if (matchResult == null) {
                Log.w(TAG, "resolveDataVersion: no <script src= found in HTML (len=${html.length})")
                Log.d(TAG, "HTML head sample: ${html.take(1000)}")
                return null
            }

            val jsUrl = matchResult.groupValues[1]
            val fullJsUrl = if (jsUrl.startsWith("//")) "https:$jsUrl" else jsUrl
            Log.d(TAG, "resolveDataVersion: js url=$fullJsUrl")

            val jsRequest = Request.Builder()
                .url(fullJsUrl)
                .header("User-Agent", PC_UA)
                .get()
                .build()

            val jsText = client.newCall(jsRequest).execute().use { jsResponse ->
                jsResponse.body?.string()
            } ?: return null

            val versionRegex = Regex("""dataVersion\s*=\s*"(\d+)"""")
            val versionMatch = versionRegex.find(jsText)
            val version = versionMatch?.groupValues?.get(1)

            if (version == null) {
                Log.w(TAG, "dataVersion not found in JS (len=${jsText.length})")
            }
            version
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "resolveDataVersion failed", e)
            null
        }
    }

    private suspend fun fallbackSearch(keyword: String): List<AnimeMatch> {
        Log.d(TAG, "fallbackSearch: START keyword=$keyword")
        return try {
            val encoded = URLEncoder.encode(keyword, "UTF-8")
            val url = "https://pbaccess.video.qq.com/trpc.videosearch.search_cgi.http/load_playsource_list_info?pageNum=0&id=$encoded&dataType=2&pageContext=need_async%3Dtrue&scene=2&platform=2&appId=10718&site=qq&vappid=34382579&vsecret=e496b057758aeb04b3a2d623c952a1c47e04ffb0a01e19cf"

            Log.d(TAG, "fallbackSearch: GET $url")
            val request = Request.Builder()
                .url(url)
                .header("User-Agent", PC_UA)
                .header("Referer", "https://v.qq.com")
                .get()
                .build()

            val body = client.newCall(request).execute().use { response ->
                Log.d(TAG, "fallbackSearch: HTTP ${response.code}")
                if (!response.isSuccessful) {
                    Log.w(TAG, "fallbackSearch: HTTP ${response.code} FAILED")
                    return emptyList()
                }
                response.body?.string() ?: ""
            }
            if (body.isBlank()) {
                Log.w(TAG, "fallbackSearch: empty body")
                return emptyList()
            }
            Log.d(TAG, "fallbackSearch: body len=${body.length}, sample=${body.take(200)}")
            val json = JSONObject(body)
            val results = parseSearchResults(json, keyword)
            Log.d(TAG, "fallbackSearch: ${results.size} results")
            results
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "fallbackSearch: EXCEPTION ${e.javaClass.simpleName}: ${e.message}", e)
            emptyList()
        }
    }

    private fun parseSearchResults(data: JSONObject, keyword: String): List<AnimeMatch> {
        Log.d(TAG, "parseSearchResults: data top keys=${data.keys().asSequence().toList()}")
        val list = mutableListOf<AnimeMatch>()

        val normalList = data.optJSONObject("normalList")?.optJSONArray("itemList")
            ?: JSONArray()
        Log.d(TAG, "parseSearchResults: normalList itemList length=${normalList.length()}")
        extractAnimeMatches(list, normalList)

        val areaBoxList = data.optJSONArray("areaBoxList") ?: JSONArray()
        Log.d(TAG, "parseSearchResults: areaBoxList length=${areaBoxList.length()}")
        for (i in 0 until areaBoxList.length()) {
            val box = areaBoxList.optJSONObject(i) ?: continue
            val itemList = box.optJSONArray("itemList") ?: continue
            Log.d(TAG, "parseSearchResults: areaBoxList[$i] itemList length=${itemList.length()}")
            extractAnimeMatches(list, itemList)
        }
        Log.d(TAG, "parseSearchResults: total extracted ${list.size} AnimeMatch items")
        return list
    }

    private fun extractAnimeMatches(list: MutableList<AnimeMatch>, itemList: JSONArray) {
        for (i in 0 until itemList.length()) {
            val item = itemList.optJSONObject(i) ?: continue
            val videoInfo = item.optJSONObject("videoInfo") ?: continue

            val title = Regex("<[^>]+>").replace(videoInfo.optString("title", ""), "")
            val typeName = videoInfo.optString("typeName", "")
            val year = videoInfo.optString("year", "")

            val playSites = videoInfo.optJSONArray("playSites")?.optJSONObject(0) ?: continue
            val episodeInfoList = playSites.optJSONArray("episodeInfoList")
            if (episodeInfoList == null || episodeInfoList.length() == 0) continue

            val firstEp = episodeInfoList.optJSONObject(0) ?: continue
            val epUrl = firstEp.optString("url", "")
            if (epUrl.isBlank()) continue

            val cid = extractCoverCid(epUrl) ?: continue

            val displayType = if (typeName.isNotBlank()) typeName else ""
            val displayYear = if (year.isNotBlank()) year else ""

            val suffix = if (displayType.isNotBlank()) {
                val yearPart = if (displayYear.isNotBlank()) " $displayYear" else ""
                " [$displayType$yearPart]"
            } else ""

            list.add(
                AnimeMatch(
                    animeId = cid.hashCode(),
                    title = title + suffix,
                    type = displayType,
                    url = epUrl
                )
            )
        }
    }

    override suspend fun getEpisodes(anime: AnimeMatch): List<EpisodeInfo> = withContext(Dispatchers.IO) {
        getEpisodesImpl(anime)
    }

    /** 原实现：内部为阻塞网络调用，必须在 IO 线程执行 */
    private suspend fun getEpisodesImpl(anime: AnimeMatch): List<EpisodeInfo> {
        val url = anime.url ?: run { Log.w(TAG, "getEpisodes: anime.url is null"); return emptyList() }
        val cid = extractCoverCid(url) ?: run {
            Log.w(TAG, "getEpisodes: cannot extract cid from url=$url")
            return emptyList()
        }
        Log.d(TAG, "========== getEpisodes START: cid=$cid url=$url ==========")

        return try {
            val allEpisodes = mutableListOf<EpisodeInfo>()
            val seenVids = mutableSetOf<String>()

            val pageContext = "lid=&cid=$cid&page_num=0&page_size=30&id_type=1&req_type=6&req_from=web_vsite&req_from_second_type=&detail_page_type=1"
            var curPageContext = pageContext
            var curtag = 0
            var tablen = 1

            while (curtag < tablen) {
                val paramsJson = JSONObject().apply {
                    put("req_from", "web_vsite")
                    put("page_id", "vsite_episode_list")
                    put("page_type", "detail_operation")
                    put("id_type", "1")
                    put("page_size", "")
                    put("cid", cid)
                    put("vid", "")
                    put("lid", "")
                    put("page_num", "")
                    put("page_context", curPageContext)
                    put("detail_page_type", "1")
                }

                val requestJson = JSONObject().apply {
                    put("page_params", paramsJson)
                    put("has_cache", 1)
                }

                Log.d(TAG, "getEpisodes: page curtag=$curtag tablen=$tablen pageContext=${curPageContext.take(80)}")

                val requestUrl = "https://pbaccess.video.qq.com/trpc.universal_backend_service.page_server_rpc.PageServer/GetPageData?video_appid=3000010&vplatform=2&vversion_name=8.2.96"
                val request = Request.Builder()
                    .url(requestUrl)
                    .header("User-Agent", PC_UA)
                    .header("Referer", "https://v.qq.com")
                    .header("Content-Type", "application/json")
                    .post(requestJson.toString().toRequestBody("application/json; charset=UTF-8".toMediaType()))
                    .build()

                val body = client.newCall(request).execute().use { response ->
                    Log.d(TAG, "getEpisodes: HTTP ${response.code}")
                    if (!response.isSuccessful) {
                        Log.w(TAG, "getEpisodes: HTTP ${response.code} FAILED, breaking")
                        null
                    } else {
                        response.body?.string() ?: run {
                            Log.w(TAG, "getEpisodes: empty body, breaking")
                            null
                        }
                    }
                } ?: break

                val json = JSONObject(body)
                val jsonData = json.optJSONObject("data")
                if (jsonData == null) {
                    Log.w(TAG, "getEpisodes: no 'data' in response, body=${body.take(300)}")
                    break
                }

                Log.d(TAG, "getEpisodes: data keys=${jsonData.keys().asSequence().toList()}")

                val moduleListDatas = jsonData.optJSONArray("module_list_datas")
                if (moduleListDatas == null) {
                    Log.w(TAG, "getEpisodes: no module_list_datas, body=${body.take(500)}")
                    break
                }
                val firstModule = moduleListDatas.optJSONObject(0) ?: run {
                    Log.w(TAG, "getEpisodes: module_list_datas[0] is null")
                    break
                }
                val moduleDatas = firstModule.optJSONArray("module_datas") ?: run {
                    Log.w(TAG, "getEpisodes: no module_datas")
                    break
                }
                val moduleData = moduleDatas.optJSONObject(0) ?: run {
                    Log.w(TAG, "getEpisodes: module_datas[0] is null")
                    break
                }
                val itemDataLists = moduleData.optJSONObject("item_data_lists") ?: run {
                    Log.w(TAG, "getEpisodes: no item_data_lists")
                    break
                }
                val items = itemDataLists.optJSONArray("item_datas")

                if (items != null) {
                    Log.d(TAG, "getEpisodes: items count=${items.length()}")
                    for (i in 0 until items.length()) {
                        val item = items.optJSONObject(i) ?: continue
                        val itemType = item.optString("item_type", "")
                        val itemParams = item.optJSONObject("item_params") ?: continue

                        val epVid = itemParams.optString("vid", "")
                        val epTitle = itemParams.optString("play_title", "")
                        val epSubtitle = itemParams.optString("video_subtitle", "")
                        val tagRight = itemParams.optString("tag_right_text", "")
                        val isTrailer = itemParams.optString("is_trailer", "")

                        if (itemType != "1") continue
                        if (epVid.isBlank()) continue
                        if (isTrailer == "1") continue
                        if (seenVids.contains(epVid)) continue

                        seenVids.add(epVid)
                        val displayTitle = if (tagRight.isNotBlank()) tagRight else ""
                        val titlePart = if (epSubtitle.isNotBlank()) "$epTitle $epSubtitle" else epTitle
                        val fullTitle = if (displayTitle.isNotBlank()) "$displayTitle $titlePart" else titlePart

                        val epUrl = "https://v.qq.com/x/cover/$cid/$epVid.html"
                        allEpisodes.add(
                            EpisodeInfo(
                                episodeId = epVid.hashCode(),
                                animeId = cid.hashCode(),
                                title = fullTitle,
                                episodeNumber = allEpisodes.size + 1,
                                url = epUrl
                            )
                        )
                    }
                }

                val moduleParams = moduleData.optJSONObject("module_params")
                val tabsStr = moduleParams?.optString("tabs", "") ?: ""

                val tabs = if (tabsStr.isBlank()) {
                    JSONArray()
                } else {
                    try { JSONArray(tabsStr) } catch (e: Exception) { JSONArray() }
                }

                tablen = tabs.length()
                curtag++

                if (curtag < tablen) {
                    val nextTab = tabs.optJSONObject(curtag)
                    val nextPageContext = nextTab?.optString("page_context", "") ?: ""
                    if (nextPageContext.isBlank()) break
                    curPageContext = nextPageContext
                }

                Log.d(TAG, "getEpisodes: tablen=$tablen curtag=$curtag hasMore=${curtag < tablen}")
            }

            Log.d(TAG, "getEpisodes: total ${allEpisodes.size} episodes for cid=$cid")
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

    private fun extractCoverCid(url: String): String? {
        val match = Regex("/x/cover/([^/]+)").find(url)
        return match?.groupValues?.get(1)
    }

    companion object {
        private const val MAX_SEGMENTS = 400
        private const val CONCURRENT_SEGMENT_BATCH = 12
        private const val PC_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
        private const val TAG = "TencentDanmakuFetcher"
    }
}
