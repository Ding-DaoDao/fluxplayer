package com.fluxplayer.app.core.data.danmaku

import android.util.Base64
import android.util.Log
import com.fluxplayer.app.core.common.SharedHttpClient
import com.fluxplayer.app.core.model.AnimeMatch
import com.fluxplayer.app.core.model.EpisodeInfo
import java.io.InputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/**
 * 人人视频弹幕抓取器（美剧/英剧/电影弹幕源）。
 *
 * 协议：
 * - 搜索/剧集接口：HMAC-SHA256 请求签名 + AES-ECB-PKCS5 解密响应
 * - 弹幕接口：`https://static-dm.rrmj.plus/v1/produce/danmu/EPISODE/{sid}`
 */
class RrspDanmakuFetcher(
    private val client: OkHttpClient = SharedHttpClient.newBuilder()
        .connectTimeout(15L, TimeUnit.SECONDS)
        .readTimeout(30L, TimeUnit.SECONDS)
        .build(),
) : PlatformDanmakuFetcher {

    override val name: String = "人人弹幕"
    override val sourceId: String = "rrsp"

    override fun match(url: String): Boolean =
        url.startsWith(SCHEME_PREFIX) || url.contains("rrmj.plus")

    override suspend fun search(keyword: String): List<AnimeMatch> = withContext(Dispatchers.IO) {
        try {
            val encoded = URLEncoder.encode(keyword, "UTF-8")
            val url = "$API_HOST/m-station/search/drama?keywords=$encoded&size=10&order=match&search_after=&isExecuteVipActivity=true"
            val signPath = "/m-station/search/drama?isExecuteVipActivity=true&keywords=$keyword&order=match&search_after=&size=10"
            val json = signedGet(url, signPath) ?: return@withContext emptyList()
            val list = json.optJSONObject("data")?.optJSONArray("searchDramaList")
                ?: return@withContext emptyList()
            val results = mutableListOf<AnimeMatch>()
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val id = item.optString("id", "").ifBlank { item.optLong("id", 0L).takeIf { it > 0 }?.toString().orEmpty() }
                val title = item.optString("title", "").trim()
                if (id.isBlank() || title.isBlank()) continue
                results.add(
                    AnimeMatch(
                        animeId = id.toIntOrNull() ?: id.hashCode(),
                        title = title,
                        type = item.optString("classify", ""),
                        episodeCount = item.optInt("episodeTotal", 0),
                        url = "${SCHEME_PREFIX}drama/$id",
                    ),
                )
            }
            results
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "search failed for keyword=$keyword", e)
            emptyList()
        }
    }

    override suspend fun getEpisodes(anime: AnimeMatch): List<EpisodeInfo> = withContext(Dispatchers.IO) {
        try {
            val dramaId = anime.url?.removePrefix("${SCHEME_PREFIX}drama/")
                ?.takeIf { it.isNotBlank() }
                ?: anime.animeId.toString()
            val url = "$API_HOST/m-station/drama/page?hsdrOpen=0&isAgeLimit=0&dramaId=$dramaId&quality=UHD4K&hevcOpen=0"
            val signPath = "/m-station/drama/page?dramaId=$dramaId&hevcOpen=0&hsdrOpen=0&isAgeLimit=0&quality=UHD4K"
            val json = signedGet(url, signPath) ?: return@withContext emptyList()
            val episodeList = json.optJSONObject("data")?.optJSONArray("episodeList")
                ?: return@withContext emptyList()
            val results = mutableListOf<EpisodeInfo>()
            for (i in 0 until episodeList.length()) {
                val item = episodeList.optJSONObject(i) ?: continue
                val sid = item.optString("sid", "").trim()
                if (sid.isBlank()) continue
                val epNoRaw = item.optString("episodeNo", "").trim()
                val epNum = epNoRaw.toIntOrNull() ?: (i + 1)
                val epTitle = if (epNoRaw.isNotBlank() && epNoRaw.all { it.isDigit() }) {
                    "第${epNoRaw}集"
                } else {
                    epNoRaw.ifBlank { "第${i + 1}集" }
                }
                results.add(
                    EpisodeInfo(
                        episodeId = sid.toIntOrNull() ?: sid.hashCode(),
                        animeId = anime.animeId,
                        title = epTitle,
                        episodeNumber = epNum,
                        url = "${SCHEME_PREFIX}episode/$sid",
                    ),
                )
            }
            results
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "getEpisodes failed for anime=${anime.title}", e)
            emptyList()
        }
    }

    override suspend fun fetchDanmaku(url: String): InputStream? = withContext(Dispatchers.IO) {
        try {
            val sid = url.removePrefix("${SCHEME_PREFIX}episode/")
                .substringAfterLast("/")
                .trim()
            if (sid.isBlank()) return@withContext null
            val dmUrl = "https://static-dm.rrmj.plus/v1/produce/danmu/EPISODE/$sid"
            val req = Request.Builder()
                .url(dmUrl)
                .header("User-Agent", PC_UA)
                .get()
                .build()
            val body = client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "fetchDanmaku HTTP ${resp.code} for sid=$sid")
                    return@withContext null
                }
                resp.body?.string()
            } ?: return@withContext null
            if (body.isBlank()) return@withContext null

            val array = JSONArray(body)
            val lines = ArrayList<String>(array.length())
            for (i in 0 until array.length()) {
                val item = array.optJSONObject(i) ?: continue
                val pParts = item.optString("p", "").split(",")
                val timeSec = pParts.firstOrNull()?.toDoubleOrNull() ?: continue
                val text = DanmakuXmlHelper.sanitizeAndEscapeXml(item.optString("d", ""))
                if (text.isEmpty()) continue
                val mode = pParts.getOrNull(1)?.toIntOrNull()?.takeIf { it in 1..6 } ?: 1
                val color = DanmakuXmlHelper.normalizeColor(
                    pParts.getOrNull(3)?.toIntOrNull() ?: DanmakuXmlHelper.DEFAULT_WHITE_COLOR,
                )
                lines.add("  <d p=\"$timeSec,$mode,25,$color,0\">$text</d>")
            }
            DanmakuXmlHelper.buildCappedXmlStream(lines)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "fetchDanmaku failed for $url", e)
            null
        }
    }

    private fun signedGet(url: String, signPath: String): JSONObject? {
        val timestamp = System.currentTimeMillis().toString()
        val payload = "GET\naliId:$ALI_ID\nct:web_applet\ncv:1.0.0\nt:$timestamp\n$signPath"
        val signature = hmacSha256Base64(payload, HMAC_SECRET)
        val req = Request.Builder()
            .url(url)
            .header("aliId", ALI_ID)
            .header("t", timestamp)
            .header("x-ca-sign", signature)
            .header("cv", "1.0.0")
            .header("ct", "web_applet")
            .header("User-Agent", PC_UA)
            .get()
            .build()
        val body = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(TAG, "signedGet HTTP ${resp.code} for $signPath")
                return null
            }
            resp.body?.string()
        } ?: return null
        val trimmed = body.trim()
        if (trimmed.isEmpty()) return null
        val decrypted = if (trimmed.startsWith("{")) trimmed else aesEcbDecrypt(trimmed, AES_KEY)
        return JSONObject(decrypted)
    }

    private fun hmacSha256Base64(data: String, secret: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        val digest = mac.doFinal(data.toByteArray(Charsets.UTF_8))
        return Base64.encodeToString(digest, Base64.NO_WRAP)
    }

    private fun aesEcbDecrypt(base64Cipher: String, key: String): String {
        val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key.toByteArray(Charsets.UTF_8), "AES"))
        val decoded = Base64.decode(base64Cipher, Base64.DEFAULT)
        return String(cipher.doFinal(decoded), Charsets.UTF_8)
    }

    companion object {
        private const val TAG = "RrspDanmakuFetcher"
        private const val SCHEME_PREFIX = "rrsp://"
        private const val API_HOST = "https://api.rrmj.plus"
        private const val ALI_ID = "A0FE18F1-ED4B-4983-879F-97853A999A17"
        private const val AES_KEY = "3b744389882a4067"
        private const val HMAC_SECRET = "ES513W0B1CsdUrR13Qk5EgDAKPeeKZY"
        private const val PC_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/120.0.0.0 Safari/537.36"
    }
}
