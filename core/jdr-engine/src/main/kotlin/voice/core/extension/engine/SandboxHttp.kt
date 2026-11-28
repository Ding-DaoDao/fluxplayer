package voice.core.extension.engine

import java.io.IOException
import java.util.concurrent.TimeUnit
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import okhttp3.Call
import okhttp3.Callback
import okhttp3.FormBody
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response

/**
 * The http bridge source scripts use. Options and the response cross the JS
 * boundary as JSON strings:
 * options = `{params?, headers?, body?, json?, form?, timeoutMs?}`,
 * response = `{status, headers, body}`.
 */
public fun interface SandboxHttp {

    public suspend fun request(
        method: String,
        url: String,
        optionsJson: String,
    ): String
}

private const val MAX_RESPONSE_BYTES = 10L * 1024 * 1024
private const val MIN_TIMEOUT_MS = 1_000L
private const val DEFAULT_TIMEOUT_MS = 30_000L
private const val MAX_TIMEOUT_MS = 60_000L

public class OkHttpSandboxHttp(baseClient: OkHttpClient) : SandboxHttp {

    private val baseClient = baseClient.newBuilder()
        .callTimeout(DEFAULT_TIMEOUT_MS, TimeUnit.MILLISECONDS)
        .build()

    override suspend fun request(
        method: String,
        url: String,
        optionsJson: String,
    ): String {
        val options: JsonObject = if (optionsJson.isBlank()) {
            JsonObject(emptyMap())
        } else {
            Json.parseToJsonElement(optionsJson).jsonObject
        }
        val timeoutMs = (options["timeoutMs"]?.jsonPrimitive?.content?.toLongOrNull() ?: DEFAULT_TIMEOUT_MS)
            .coerceIn(MIN_TIMEOUT_MS, MAX_TIMEOUT_MS)
        val httpUrl = url.toHttpUrl()
        val urlBuilder = httpUrl.newBuilder()
        options["params"]?.jsonObject?.forEach { (name, value) ->
            urlBuilder.addQueryParameter(name, value.jsonPrimitive.content)
        }
        val client = if (timeoutMs == DEFAULT_TIMEOUT_MS) {
            baseClient
        } else {
            baseClient.newBuilder()
                .callTimeout(timeoutMs, TimeUnit.MILLISECONDS)
                .build()
        }
        val builder = Request.Builder().url(urlBuilder.build())
        options["headers"]?.jsonObject?.forEach { (name, value) ->
            builder.header(name, value.jsonPrimitive.content)
        }
        val body = when {
            options["json"] != null -> {
                options["json"].toString()
                    .toRequestBody("application/json; charset=utf-8".toMediaType())
            }
            options["form"] != null -> {
                val form = FormBody.Builder()
                options["form"]?.jsonObject?.forEach { (name, value) ->
                    form.add(name, value.jsonPrimitive.content)
                }
                form.build()
            }
            options["body"] != null -> {
                options["body"]?.jsonPrimitive?.content
                    ?.toRequestBody("application/octet-stream".toMediaType())
            }
            method.equals("POST", ignoreCase = true) -> ByteArray(0).toRequestBody(null)
            else -> null
        }
        builder.method(method.uppercase(), body)
        val call = client.newCall(builder.build())
        return suspendCancellableCoroutine { continuation ->
            continuation.invokeOnCancellation { call.cancel() }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (continuation.isActive) continuation.resumeWithException(e)
                }

                override fun onResponse(call: Call, response: Response) {
                    try {
                        val result = response.use { res ->
                            val probe = options["responseMode"]?.jsonPrimitive?.content == "probe"
                            val type = res.header("Content-Type").orEmpty().lowercase()
                            // 直链探测只读取 JSON 跳转信息，音频流留给播放器处理。
                            val readBody = !probe || res.code == 210 || type.contains("json") || type.startsWith("text/")
                            val text = if (readBody) {
                                val source = checkNotNull(res.body) { "HTTP 响应为空" }.source()
                                source.request(MAX_RESPONSE_BYTES + 1)
                                check(source.buffer.size <= MAX_RESPONSE_BYTES) { "响应超过 ${MAX_RESPONSE_BYTES / 1024 / 1024}MB 上限" }
                                source.readUtf8()
                            } else {
                                ""
                            }
                            val headers = buildJsonObject {
                                // duplicate header names (set-cookie!) are joined, not overwritten
                                val merged = LinkedHashMap<String, String>()
                                res.headers.forEach { (name, value) ->
                                    val key = name.lowercase()
                                    merged[key] = merged[key]?.let { "$it, $value" } ?: value
                                }
                                // 123 的 210 跳转响应偶尔漏写 JSON 类型，验证正文后补齐供源识别。
                                if (probe && res.code == 210 && runCatching { Json.parseToJsonElement(text) }.isSuccess) {
                                    merged["content-type"] = "application/json"
                                }
                                merged.forEach { (name, value) -> put(name, value) }
                            }
                            buildJsonObject {
                                put("status", res.code)
                                put("url", res.request.url.toString())
                                put("headers", headers)
                                put("body", text)
                            }.toString()
                        }
                        if (continuation.isActive) continuation.resume(result)
                    } catch (e: Throwable) {
                        if (continuation.isActive) continuation.resumeWithException(e)
                    }
                }
            })
        }
    }
}
