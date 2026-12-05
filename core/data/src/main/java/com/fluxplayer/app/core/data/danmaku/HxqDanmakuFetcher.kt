package com.fluxplayer.app.core.data.danmaku

import android.util.Base64
import android.util.Log
import com.fluxplayer.app.core.common.SharedHttpClient
import com.fluxplayer.app.core.model.AnimeMatch
import com.fluxplayer.app.core.model.EpisodeInfo
import java.io.InputStream
import java.net.URLEncoder
import java.security.MessageDigest
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.IvParameterSpec
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject

/**
 * 韩小圈弹幕抓取器（韩剧/韩综弹幕源）。
 *
 * 协议：
 * - 搜索/剧集接口：AES-CBC 解密（key/iv 由 `md5(md5(device_uid + ts) + jnisign1)` 派生）
 * - 弹幕接口：`https://hxqapi.hiyun.tv/api/danmu/playItem/list` 分页拉取
 */
class HxqDanmakuFetcher(
    private val client: OkHttpClient = SharedHttpClient.newBuilder()
        .connectTimeout(15L, TimeUnit.SECONDS)
        .readTimeout(30L, TimeUnit.SECONDS)
        .build(),
) : PlatformDanmakuFetcher {

    override val name: String = "韩小圈弹幕"
    override val sourceId: String = "hxq"

    override fun match(url: String): Boolean =
        url.startsWith(SCHEME_PREFIX) || url.contains("hiyun.tv")

    override suspend fun search(keyword: String): List<AnimeMatch> = withContext(Dispatchers.IO) {
        try {
            val encoded = URLEncoder.encode(keyword, "UTF-8")
            val url = "$API_HOST/api/search/s5?k=$encoded&srefer=search_history&type=2&page=1"
            val json = encryptedGet(url) ?: return@withContext emptyList()
            val list = json.optJSONArray("seriesList") ?: return@withContext emptyList()
            val results = mutableListOf<AnimeMatch>()
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val sid = item.optString("sid", "").trim()
                val title = item.optString("name", "").trim()
                if (sid.isBlank() || title.isBlank()) continue
                results.add(
                    AnimeMatch(
                        animeId = sid.toIntOrNull() ?: sid.hashCode(),
                        title = title,
                        type = item.optString("category", "韩剧"),
                        episodeCount = item.optInt("count", 0),
                        url = "${SCHEME_PREFIX}series/$sid",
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
            val sid = anime.url?.removePrefix("${SCHEME_PREFIX}series/")
                ?.takeIf { it.isNotBlank() }
                ?: anime.animeId.toString()
            val url = "$API_HOST/api/series2/detail/normal?sid=$sid"
            val json = encryptedGet(url) ?: return@withContext emptyList()
            val playItems = json.optJSONArray("playItems") ?: return@withContext emptyList()
            val results = mutableListOf<EpisodeInfo>()
            for (i in 0 until playItems.length()) {
                val item = playItems.optJSONObject(i) ?: continue
                val pid = item.optString("pid", "").trim()
                if (pid.isBlank()) continue
                val serialNo = item.optString("serialNo", "").trim()
                val rawTitle = item.optString("title", "").trim()
                val epTitle = when {
                    serialNo.isNotBlank() && rawTitle.isNotBlank() && !rawTitle.contains(serialNo) ->
                        "${serialNo}_$rawTitle"
                    rawTitle.isNotBlank() -> rawTitle
                    serialNo.isNotBlank() -> "第${serialNo}集"
                    else -> "第${i + 1}集"
                }
                results.add(
                    EpisodeInfo(
                        episodeId = pid.toIntOrNull() ?: pid.hashCode(),
                        animeId = anime.animeId,
                        title = epTitle,
                        episodeNumber = serialNo.toIntOrNull() ?: (i + 1),
                        url = "${SCHEME_PREFIX}episode/$pid",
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
            val pid = url.removePrefix("${SCHEME_PREFIX}episode/")
                .substringAfterLast("/")
                .trim()
            if (pid.isBlank()) return@withContext null

            var prevId = "0"
            var fromAxis = "0"
            val lines = mutableListOf<String>()

            for (page in 0 until MAX_PAGES) {
                val dmUrl = "$API_HOST/api/danmu/playItem/list?pid=$pid&prevId=$prevId&fromAxis=$fromAxis&toAxis=60000&offset=0"
                val req = Request.Builder()
                    .url(dmUrl)
                    .header("vc", HEADER_VC)
                    .header("vn", HEADER_VN)
                    .header("uk", HEADER_UK)
                    .header("sign", HEADER_SIGN)
                    .get()
                    .build()
                val body = client.newCall(req).execute().use { resp ->
                    if (!resp.isSuccessful) {
                        Log.w(TAG, "fetchDanmaku HTTP ${resp.code} at page=$page pid=$pid")
                        return@use null
                    }
                    resp.body?.string()
                } ?: break

                val json = JSONObject(body)
                val list = json.optJSONArray("danmus") ?: break
                if (list.length() == 0) break

                for (i in 0 until list.length()) {
                    val item = list.optJSONObject(i) ?: continue
                    val timeSec = item.optLong("t", -1L).takeIf { it >= 0 }?.div(1000.0) ?: continue
                    val mode = if (item.optInt("tp", 1) == 2) 5 else 1
                    val color = DanmakuXmlHelper.normalizeColor(
                        item.optInt("sc", DanmakuXmlHelper.DEFAULT_WHITE_COLOR),
                    )
                    val text = DanmakuXmlHelper.sanitizeAndEscapeXml(item.optString("con", ""))
                    if (text.isEmpty()) continue
                    lines.add("  <d p=\"$timeSec,$mode,25,$color,0\">$text</d>")
                }

                val nextPrevId = json.optString("lastId", "")
                val nextAxis = json.optString("nextAxis", "")
                if (nextPrevId.isBlank() || (nextPrevId == prevId && nextAxis == fromAxis)) {
                    break
                }
                prevId = nextPrevId
                fromAxis = nextAxis.ifBlank { fromAxis }
            }

            DanmakuXmlHelper.buildCappedXmlStream(lines)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "fetchDanmaku failed for $url", e)
            null
        }
    }

    private fun encryptedGet(url: String): JSONObject? {
        val req = Request.Builder()
            .url(url)
            .header("vc", HEADER_VC)
            .header("vn", HEADER_VN)
            .header("uk", HEADER_UK)
            .header("sign", HEADER_SIGN)
            .get()
            .build()
        val body = client.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) {
                Log.w(TAG, "encryptedGet HTTP ${resp.code} for $url")
                return null
            }
            resp.body?.string()
        } ?: return null
        val wrapper = JSONObject(body)
        val ts = wrapper.optString("ts", "")
        val encryptedData = wrapper.optString("data", "")
        if (encryptedData.isBlank()) return wrapper
        val keyIv = md5Hex(md5Hex(DEVICE_UID + ts) + JNI_SIGN_1)
        val decrypted = aesCbcDecrypt(encryptedData, keyIv)
        return JSONObject(decrypted)
    }

    private fun aesCbcDecrypt(base64Cipher: String, keyIv: String): String {
        val keyBytes = keyIv.substring(0, 16).toByteArray(Charsets.UTF_8)
        val ivBytes = keyIv.substring(16, 32).toByteArray(Charsets.UTF_8)
        val cipher = Cipher.getInstance("AES/CBC/PKCS5Padding")
        cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(keyBytes, "AES"), IvParameterSpec(ivBytes))
        val decoded = Base64.decode(base64Cipher, Base64.DEFAULT)
        return String(cipher.doFinal(decoded), Charsets.UTF_8)
    }

    private fun md5Hex(input: String): String {
        val digest = MessageDigest.getInstance("MD5").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    companion object {
        private const val TAG = "HxqDanmakuFetcher"
        private const val SCHEME_PREFIX = "hxq://"
        private const val API_HOST = "https://hxqapi.hiyun.tv"
        private const val DEVICE_UID = "gkX2Yf1kGmuZRimfkQiV"
        private const val JNI_SIGN_1 = "34F9Q53w/HJW8E6Q"
        private const val HEADER_VC = "a_7000"
        private const val HEADER_VN = "6.0"
        private const val HEADER_UK = "IVuC8FcJ01jKLnwEEtrnECE7hGOtlmp/Mcj0iH/0Pww="
        private const val HEADER_SIGN =
            "q9hAsx+NXVWrIPy0Lt5x1C3lyde6TfgmDZdLCMQsUYCS6iLrTA6z9EkGslkrhNOLCrj28xRlOyiO2DcDFvpg6sX4mpaxxH+VYu4MiXuYzZceMOhum5Ckk2V/GjUqU1NGLRKuwHqdWpb4cwfw47OX3uKYUsKsXp09yiWwhAwvaJb3m+6R87aBCK3C5ndciqaHVeybVWSZiAi5nf9pgYy+paCJpLY74z+PU1kg7I0iAMDlfcB2AQDw1XfAV0VLJGLeQZT5X05D0w4K6dxbh0/VJAN9xMzM9oGqVC5M85Tdg7bnEENnqlIN5wiRFk/DSfe471xIgawhOH/jEvjdeyhWDXpeFUzx+ioui+MIw08gJUBTul7hnd+MOrY1WR6MQbjACcSUGa31bF53wSbLSjO7xbXQEgSYpJnCjO8blNfedFWbZGwtlOUh+Fj4WpMs3Md4CCIwf/XEPG/lXOaPqk8sbg=="
        private const val MAX_PAGES = 500
    }
}
