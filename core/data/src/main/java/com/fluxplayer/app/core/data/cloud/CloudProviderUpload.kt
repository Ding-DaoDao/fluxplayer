package com.fluxplayer.app.core.data.cloud

import java.security.KeyFactory
import java.security.MessageDigest
import java.security.SecureRandom
import java.security.spec.X509EncodedKeySpec
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okio.ByteString.Companion.decodeBase64
import okio.ByteString.Companion.toByteString
import org.json.JSONObject

internal class CloudProviderUpload(private val features: CloudProviderFeatures, private val client: OkHttpClient) {
    private val storageClient = client.newBuilder().cookieJar(okhttp3.CookieJar.NO_COOKIES)
        .followRedirects(false).followSslRedirects(false).retryOnConnectionFailure(false).build()
    private suspend fun post(path: String, body: JSONObject) = uploadStage(features.provider, "上传接口 $path") { features.data(features.post(path, body)) }

    suspend fun upload(parent: String, source: CloudUploadSource): String =
        uploadStage(features.provider, "准备上传") {
            when (features.provider) {
                "alipan" -> aliyun(parent, source)
                "pan123" -> pan123(parent, source)
                "quark", "uc" -> quark(parent, source)
                "yun139" -> mobile(parent, source)
                "cloud189" -> tianyi(parent, source)
                "guangya" -> guangya(parent, source)
                else -> error("未知网盘")
            }
        }

    private suspend fun aliyun(parent: String, source: CloudUploadSource): String {
        val chunk = maxOf(10L * 1024 * 1024, (source.size + 8999) / 9000)
        val count = maxOf(1, ((source.size + chunk - 1) / chunk).toInt())
        val drive = features.driveId()
        val task = post(
            "/adrive/v2/file/createWithFolders",
            jsonObject(
                "drive_id" to drive, "parent_file_id" to parent, "name" to source.name,
                "type" to "file", "size" to source.size, "check_name_mode" to "refuse", "content_hash_name" to "none",
                "proof_version" to "v1", "part_info_list" to (1..count).map { jsonObject("part_number" to it) },
            ),
        )
        check(!task.optBoolean("exist")) { "已有同名文件，请重命名后上传" }
        val id = task.requiredString("file_id")
        if (!task.optBoolean("rapid_upload")) {
            val uploadId = task.requiredString("upload_id")
            val parts = task.objects("part_info_list").sortedBy { it.optInt("part_number") }
            check(parts.size == count) { "阿里未返回完整上传分段" }
            parts.forEachIndexed { index, part ->
                check(part.optInt("part_number") == index + 1) { "上传分段序号错误" }
                val headers = part.optString("content_type").takeIf { it.isNotBlank() }?.let { mapOf("Content-Type" to it) }.orEmpty()
                uploadStage(features.provider, "上传第 ${index + 1} 段") {
                    source.send(storageClient, part.requiredString("upload_url"), index * chunk, minOf(source.size, (index + 1) * chunk), headers)
                }
            }
            post("/v2/file/complete", jsonObject("drive_id" to drive, "file_id" to id, "upload_id" to uploadId))
        }
        return id
    }

    private suspend fun pan123(parent: String, source: CloudUploadSource): String {
        val pre = post(
            "file/upload_request",
            jsonObject(
                "driveId" to 0,
                "duplicate" to 1,
                "NotReuse" to true,
                "etag" to source.hash("MD5"),
                "fileName" to source.name,
                "parentFileId" to parent.toLong(),
                "size" to source.size,
                "type" to 0,
            ),
        )
        val infoObj = pre.optJSONObject("Info")
        val id = infoObj?.optString("FileId").takeIf { !it.isNullOrBlank() && it != "null" }
            ?: pre.optString("FileId").takeIf { it.isNotBlank() && it != "null" }
            ?: pre.optString("fileId").takeIf { it.isNotBlank() && it != "null" }
            ?: ""
        if (pre.optBoolean("Reuse") || pre.optBoolean("reuse")) {
            check(id.isNotBlank()) { "123 秒传未返回文件标识" }
            return id
        }
        if (pre.uploadString("AccessKeyId").isNotEmpty() && pre.uploadString("SecretAccessKey").isNotEmpty()) {
            s3(pre, source)
            post("file/upload_complete", jsonObject("fileId" to id))
            return id
        }
        val sliceSize = pre.optLong("SliceSize", pre.optLong("sliceSize", 0L))
            .takeIf { it > 0L } ?: (16L * 1024 * 1024)
        val count = maxOf(1, ((source.size + sliceSize - 1) / sliceSize).toInt())
        val bucket = pre.optString("Bucket").ifBlank { pre.requiredString("bucket") }
        val key = pre.optString("Key").ifBlank { pre.requiredString("key") }
        val uploadId = pre.optString("UploadId").ifBlank { pre.optString("uploadId") }
        val storageNode = pre.optString("StorageNode").ifBlank { pre.optString("storageNode") }
        repeat(count) { index ->
            val request = if (count == 1) {
                jsonObject("storage_node" to storageNode, "bucket" to bucket, "key" to key)
            } else {
                jsonObject(
                    "StorageNode" to storageNode,
                    "bucket" to bucket,
                    "key" to key,
                    "uploadId" to uploadId,
                    "partNumberStart" to (index + 1),
                    "partNumberEnd" to (index + 2),
                )
            }
            val urls = post(if (count == 1) "file/s3_upload_object/auth" else "file/s3_repare_upload_parts_batch", request)
            val presigned = urls.optJSONObject("presignedUrls") ?: urls.getJSONObject("presigned_urls")
            val partUrl = presigned.optString((index + 1).toString()).ifBlank { presigned.optString("1") }
            val extraHeaders = buildMap {
                val h = urls.optJSONObject("headers")
                if (h != null) {
                    val keys = h.keys()
                    while (keys.hasNext()) {
                        val k = keys.next()
                        val v = h.optString(k)
                        if (v.isNotBlank()) put(k, v)
                    }
                }
            }
            uploadStage(features.provider, "上传第 ${index + 1} 段") {
                source.send(storageClient, partUrl, index * sliceSize, minOf(source.size, (index + 1) * sliceSize), extraHeaders)
            }
        }
        val complete = post(
            "file/upload_complete/v2",
            jsonObject(
                "upload_id" to uploadId,
                "file_id" to (id.toLongOrNull() ?: 0L),
                "is_multipart" to (count > 1),
                "isReuse" to false,
                "file_source_page" to 0,
            ),
        )
        var finalId = complete.optJSONObject("file_info")?.optLong("FileId", 0L)?.takeIf { it > 0L }?.toString()
            ?: id.takeIf { it.isNotBlank() && it != "0" }
            ?: ""
        if (finalId.isBlank()) {
            var waitSeconds = complete.optLong("duration", 1L).coerceIn(1L, 10L)
            for (round in 0 until 60) {
                if (round > 0) kotlinx.coroutines.delay(waitSeconds * 1000L)
                val poll = features.data(
                    features.get(
                        "file/upload_complete/result",
                        mapOf(
                            "file_id" to id.ifBlank { "0" },
                            "storage_node" to storageNode,
                            "bucket" to bucket,
                            "key" to key,
                            "upload_id" to uploadId,
                            "file_size" to source.size.toString(),
                        ),
                    ),
                )
                val pollId = poll.optJSONObject("file_info")?.optLong("FileId", 0L) ?: 0L
                if (pollId > 0L) {
                    finalId = pollId.toString()
                    break
                }
                waitSeconds = poll.optLong("duration", waitSeconds).coerceIn(1L, 10L)
            }
        }
        check(finalId.isNotBlank()) { "123 合并完成但未返回文件 ID，请稍后刷新查看" }
        return finalId
    }

    private suspend fun mobile(parent: String, source: CloudUploadSource): String {
        val hash = source.hash("SHA-256")
        val chunk = if (source.size > 30L * 1024 * 1024 * 1024) 512L * 1024 * 1024 else 100L * 1024 * 1024
        val count = maxOf(1, ((source.size + chunk - 1) / chunk).toInt())
        val parts = (0 until count).map { index -> jsonObject("partNumber" to index + 1, "partSize" to minOf(chunk, source.size - index * chunk), "parallelHashCtx" to jsonObject("partOffset" to index * chunk)) }
        val pre = post(
            "create",
            jsonObject(
                "contentHash" to hash, "contentHashAlgorithm" to "SHA256", "contentType" to "application/octet-stream",
                "parallelUpload" to false, "partInfos" to parts.take(100), "size" to source.size, "parentFileId" to parent,
                "name" to source.name, "type" to "file", "fileRenameMode" to "auto_rename",
            ),
        )
        check(!pre.optBoolean("exist")) { "已有同名文件，请重命名后上传" }
        val id = pre.requiredString("fileId")
        if (pre.optBoolean("rapidUpload")) return id
        val uploadId = pre.requiredString("uploadId")
        for (first in 0 until count step 100) {
            val batch = if (first == 0) pre else post("getUploadUrl", jsonObject("fileId" to id, "uploadId" to uploadId, "partInfos" to parts.drop(first).take(100)))
            val addresses = batch.objects("partInfos").sortedBy { it.optInt("partNumber") }
            check(addresses.size == minOf(100, count - first)) { "移动未返回完整上传分段" }
            addresses.forEachIndexed { offset, part ->
                val index = part.optInt("partNumber") - 1
                check(index == first + offset) { "移动上传分段序号异常" }
                uploadStage(features.provider, "上传第 ${index + 1} 段") {
                    source.send(storageClient, part.requiredString("uploadUrl"), index * chunk, minOf(source.size, (index + 1) * chunk), mapOf("Content-Type" to "application/octet-stream", "Origin" to "https://yun.139.com", "Referer" to "https://yun.139.com/"))
                }
            }
        }
        post("complete", jsonObject("contentHash" to hash, "contentHashAlgorithm" to "SHA256", "fileId" to id, "uploadId" to uploadId))
        return id
    }

    private suspend fun quark(parent: String, source: CloudUploadSource): String {
        val response = features.post(
            "file/upload/pre",
            jsonObject(
                "ccp_hash_update" to true, "dir_name" to "", "file_name" to source.name, "format_type" to source.mimeType,
                "pdir_fid" to parent, "size" to source.size, "l_created_at" to source.file.lastModified(),
                "l_updated_at" to source.file.lastModified(), "same_path_reuse" to false,
            ),
        )
        val pre = features.data(response)
        val task = pre.requiredString("task_id")
        val hashes = post("file/update/hash", jsonObject("md5" to source.hash("MD5"), "sha1" to source.hash("SHA-1"), "task_id" to task))
        if (hashes.optBoolean("finish")) return hashes.optString("fid").ifBlank { pre.optString("fid") }
        val bucket = pre.requiredString("bucket")
        val key = pre.requiredString("obj_key")
        val uploadId = pre.requiredString("upload_id")
        val endpoint = pre.requiredString("upload_url").toHttpUrl()
        val address = endpoint.newBuilder().scheme("https").host(if (endpoint.host.startsWith("$bucket.")) endpoint.host else "$bucket.${endpoint.host}")
            .encodedPath("/").addPathSegments(key).query(null).build()
        suspend fun authorize(meta: String): String = post("file/upload/auth", jsonObject("auth_info" to pre.get("auth_info"), "auth_meta" to meta, "task_id" to task)).requiredString("auth_key")
        val agent = "aliyun-sdk-js/6.6.1 Chrome 98.0.4758.80 on Windows 10 64-bit"
        val origin = if (features.provider == "uc") "https://drive.uc.cn/" else "https://pan.quark.cn/"
        val chunk = response.optJSONObject("metadata")?.optLong("part_size", 8L * 1024 * 1024) ?: 8L * 1024 * 1024
        check(chunk > 0) { "上传分段大小无效" }
        val count = maxOf(1, ((source.size + chunk - 1) / chunk).toInt())
        val etags = mutableListOf<String>()
        repeat(count) { index ->
            val date = httpDate()
            val auth = authorize("PUT\n\n${source.mimeType}\n$date\nx-oss-date:$date\nx-oss-user-agent:$agent\n/$bucket/$key?partNumber=${index + 1}&uploadId=$uploadId")
            val url = address.newBuilder().addQueryParameter("partNumber", (index + 1).toString()).addQueryParameter("uploadId", uploadId).build()
            val etag = uploadStage(features.provider, "上传第 ${index + 1} 段") {
                source.send(
                    storageClient,
                    url.toString(),
                    index * chunk,
                    minOf(source.size, (index + 1) * chunk),
                    mapOf(
                        "Authorization" to auth,
                        "Content-Type" to source.mimeType,
                        "Referer" to origin,
                        "x-oss-date" to date,
                        "x-oss-user-agent" to agent,
                    ),
                )
            }
            check(etag.isNotBlank()) { "网盘未确认上传分段" }
            etags.add(etag)
        }
        val xml = completeXml(etags)
        val date = httpDate()
        val hash = base64(MessageDigest.getInstance("MD5").digest(xml.toByteArray()))
        val callback = base64(pre.get("callback").toString().toByteArray())
        val auth = authorize("POST\n$hash\napplication/xml\n$date\nx-oss-callback:$callback\nx-oss-date:$date\nx-oss-user-agent:$agent\n/$bucket/$key?uploadId=$uploadId")
        raw(
            Request.Builder().url(address.newBuilder().addQueryParameter("uploadId", uploadId).build())
                .post(xml.toByteArray(Charsets.UTF_8).toRequestBody("application/xml".toMediaType()))
                .header("Authorization", auth).header("Content-MD5", hash).header("Referer", origin)
                .header("x-oss-callback", callback).header("x-oss-date", date).header("x-oss-user-agent", agent).build(),
            "合并上传分段",
        )
        val finished = post("file/upload/finish", jsonObject("obj_key" to key, "task_id" to task))
        return finished.optString("fid").ifBlank { pre.optString("fid") }
    }

    private suspend fun tianyi(parent: String, source: CloudUploadSource): String {
        val webHeaders = mapOf("User-Agent" to TIANYI_UPLOAD_UA)
        val session = features.get("portal/v2/getUserBriefInfo.action", emptyMap(), webHeaders).requiredString("sessionKey")
        check(session.isNotBlank()) { "天翼上传会话已失效，请重新登录" }
        val rsaInfo = features.get("security/generateRsaKey.action", emptyMap(), webHeaders)
        val publicKey = rsaInfo.requiredString("pubKey").replace("-----BEGIN PUBLIC KEY-----", "").replace("-----END PUBLIC KEY-----", "").replace(Regex("\\s"), "")
        val rsa = KeyFactory.getInstance("RSA").generatePublic(X509EncodedKeySpec(publicKey.decodeBase64()?.toByteArray() ?: error("天翼返回的加密公钥无效")))
        val pkId = rsaInfo.requiredString("pkId")
        suspend fun call(path: String, params: Map<String, String>, allowExisting: Boolean = false): JSONObject {
            val date = System.currentTimeMillis().toString()
            val secret = ByteArray(12).also { SecureRandom().nextBytes(it) }.hex()
            val plain = params.entries.joinToString("&") { "${it.key}=${it.value}" }
            val cipher = Cipher.getInstance("AES/ECB/PKCS5Padding").apply { init(Cipher.ENCRYPT_MODE, SecretKeySpec(secret.take(16).toByteArray(), "AES")) }
            val encrypted = cipher.doFinal(plain.toByteArray()).hex()
            val signature = hmac("HmacSHA1", secret.toByteArray(), "SessionKey=$session&Operate=GET&RequestURI=$path&Date=$date&params=$encrypted".toByteArray()).hex()
            val encryptionText = base64(Cipher.getInstance("RSA/ECB/PKCS1Padding").apply { init(Cipher.ENCRYPT_MODE, rsa) }.doFinal(secret.toByteArray()))
            val request = Request.Builder().url(("https://upload.cloud.189.cn$path").toHttpUrl().newBuilder().addQueryParameter("params", encrypted).build())
                .header("Accept", "application/json;charset=UTF-8").header("User-Agent", TIANYI_UPLOAD_UA).header("SessionKey", session).header("Signature", signature)
                .header("X-Request-Date", date).header("X-Request-ID", UUID.randomUUID().toString()).header("EncryptionText", encryptionText).header("PkId", pkId).build()
            val result = JSONObject(raw(request, "上传接口 $path"))
            val code = result.optString("code")
            uploadStage(features.provider, "上传接口 $path") {
                check(code == "SUCCESS" || allowExisting && code == "FileDoesExist") { "天翼上传失败：$code${uploadErrorHint(code)}" }
            }
            return result
        }
        val chunk = 10L * 1024 * 1024
        val count = maxOf(1, ((source.size + chunk - 1) / chunk).toInt())
        val hash = source.hash("MD5")
        val hashes = (0 until count).map { source.digest("MD5", it * chunk, minOf(source.size, (it + 1) * chunk)) }
        val sliceHash = if (source.size <= chunk) hash else MessageDigest.getInstance("MD5").digest(hashes.joinToString("\n") { it.hex().uppercase(Locale.US) }.toByteArray()).hex()
        val pre = features.data(
            call(
                "/person/initMultiUpload",
                TianyiUploadProtocol.initialize(parent, source.name, source.size, chunk, hash, sliceHash),
            ),
        )
        var uploadId = pre.requiredString("uploadFileId")
        var dataExists = pre.optInt("fileDataExists") == 1
        if (count > 1 && !dataExists) {
            val checked = features.data(call("/person/checkTransSecond", linkedMapOf("fileMd5" to hash, "sliceMd5" to sliceHash, "uploadFileId" to uploadId)))
            checked.optString("uploadFileId").takeIf { it.isNotBlank() && it != "null" }?.let { uploadId = it }
            dataExists = checked.optInt("fileDataExists") == 1
        }
        if (!dataExists) {
            val state = call("/person/getUploadedPartsInfo", mapOf("uploadFileId" to uploadId), allowExisting = true)
            dataExists = state.optString("code") == "FileDoesExist"
            val uploaded = features.data(state).optString("uploadedPartList").split(',').mapNotNull { it.trim().toIntOrNull() }.toSet()
            for (index in 0 until count) {
                if (dataExists) break
                if (index + 1 in uploaded) continue
                val urls = call("/person/getMultiUploadUrls", mapOf("uploadFileId" to uploadId, "partInfo" to "${index + 1}-${base64(hashes[index])}"), allowExisting = true)
                if (urls.optString("code") == "FileDoesExist") break
                val part = urls.getJSONObject("uploadUrls").getJSONObject("partNumber_${index + 1}")
                val headers = TianyiUploadProtocol.headers(part.optString("requestHeader"))
                uploadStage(features.provider, "上传第 ${index + 1} 段") {
                    source.send(storageClient, part.requiredString("requestURL"), index * chunk, minOf(source.size, (index + 1) * chunk), headers)
                }
            }
        }
        val completed = call("/person/commitMultiUploadFile", TianyiUploadProtocol.commit(uploadId, hash, sliceHash, count))
        return TianyiUploadProtocol.completedId(completed)
    }

    private suspend fun guangya(parent: String, source: CloudUploadSource): String {
        val parentId = parent.takeUnless { it in setOf("root", "0", "/") }.orEmpty()
        val resObj = jsonObject("fileSize" to source.size)
        val isSmallFile = source.size < 1024L * 1024L
        if (isSmallFile) {
            resObj.put("md5", base64(source.digest("MD5")))
        }
        val tokenData = post(
            "/nd.bizuserres.s/v1/get_res_center_token",
            jsonObject(
                "capacity" to 2,
                "name" to source.name,
                "res" to resObj,
                "parentId" to parentId,
            ),
        )
        val taskId = tokenData.requiredString("taskId")
        var needsUpload = true
        if (isSmallFile) {
            // 小文件在传 MD5 时可能直接完成，仅在返回 OSS 上传凭证时才继续分片上传。
            needsUpload = tokenData.optJSONObject("creds") != null && tokenData.uploadString("fullEndPoint").isNotEmpty()
        } else {
            val gcid = com.fluxplayer.app.core.data.guangya.GuangyaProtocol.calculateGcid(source.file)
            val flash = post(
                "/nd.bizuserres.s/v1/check_can_flash_upload",
                jsonObject("taskId" to taskId, "gcid" to gcid),
            )
            needsUpload = !flash.optBoolean("canFlashUpload", false)
        }
        if (needsUpload) {
            guangyaOssMultipart(tokenData, source)
        }
        repeat(8) { attempt ->
            val info = runCatching {
                post("/nd.bizuserres.s/v1/file/get_info_by_task_id", jsonObject("taskId" to taskId))
            }.getOrNull()
            if (info != null) {
                val id = com.fluxplayer.app.core.data.guangya.GuangyaProtocol.first(info, "fileId", "file_id", "id")
                if (id.isNotBlank()) return id
            }
            if (attempt < 7) kotlinx.coroutines.delay(1500)
        }
        return ""
    }

    private suspend fun guangyaOssMultipart(tokenData: JSONObject, source: CloudUploadSource) {
        val creds = tokenData.optJSONObject("creds") ?: error("光鸭未返回上传凭据")
        val accessKeyId = creds.requiredString("accessKeyID")
        val secretAccessKey = creds.requiredString("secretAccessKey")
        val securityToken = creds.requiredString("sessionToken").trim()
        val fullEndpoint = tokenData.requiredString("fullEndPoint").trimEnd('/')
        val bucket = tokenData.requiredString("bucketName")
        val objectKey = tokenData.requiredString("objectPath").trimStart('/')
        val baseUrl = "$fullEndpoint/$objectKey".toHttpUrl()

        fun signHeaders(
            method: String,
            contentType: String = "",
            contentMd5: String = "",
            subResources: Map<String, String> = emptyMap(),
        ): Map<String, String> {
            val date = httpDate()
            val resource = buildString {
                append('/').append(bucket).append('/').append(objectKey)
                if (subResources.isNotEmpty()) {
                    append('?')
                    append(
                        subResources.toSortedMap().entries.joinToString("&") { (k, v) ->
                            if (v.isEmpty()) k else "$k=$v"
                        },
                    )
                }
            }
            val canonical = listOf(
                method.uppercase(Locale.US),
                contentMd5,
                contentType,
                date,
                "x-oss-date:$date",
                "x-oss-security-token:$securityToken",
                resource,
            ).joinToString("\n")
            val sig = base64(hmac("HmacSHA1", secretAccessKey.toByteArray(Charsets.UTF_8), canonical.toByteArray(Charsets.UTF_8)))
            return buildMap {
                put("Authorization", "OSS $accessKeyId:$sig")
                put("x-oss-date", date)
                put("x-oss-security-token", securityToken)
                if (contentType.isNotEmpty()) put("Content-Type", contentType)
                if (contentMd5.isNotEmpty()) put("Content-MD5", contentMd5)
            }
        }

        fun buildUrl(subResources: Map<String, String>): okhttp3.HttpUrl = baseUrl.newBuilder().apply {
            subResources.forEach { (k, v) -> addQueryParameter(k, v) }
        }.build()

        suspend fun ossControlRequest(
            method: String,
            subResources: Map<String, String>,
            bodyBytes: ByteArray = ByteArray(0),
            contentType: String = "",
            stage: String,
        ): String {
            val contentMd5 = if (bodyBytes.isNotEmpty()) base64(MessageDigest.getInstance("MD5").digest(bodyBytes)) else ""
            val headers = signHeaders(method, contentType, contentMd5, subResources)
            val requestBody = when (method) {
                "DELETE" -> null
                else -> bodyBytes.toRequestBody(contentType.takeIf { it.isNotEmpty() }?.toMediaType())
            }
            val builder = Request.Builder().url(buildUrl(subResources)).method(method, requestBody)
            headers.forEach { (k, v) -> builder.header(k, v) }
            return raw(builder.build(), stage)
        }

        val initXml = ossControlRequest(
            method = "POST",
            subResources = mapOf("uploads" to ""),
            contentType = source.mimeType,
            stage = "初始化光鸭分段上传",
        )
        val uploadId = Regex("<UploadId>([^<]+)</UploadId>").find(initXml)?.groupValues?.get(1)
            ?: error("光鸭未返回分段上传标识")
        val chunk = maxOf(5L * 1024 * 1024, (source.size + 8999) / 9000)
        var completed = false
        try {
            val etags = mutableListOf<String>()
            var start = 0L
            while (start < source.size || (source.size == 0L && etags.isEmpty())) {
                val end = minOf(source.size, start + chunk)
                val partNumber = etags.size + 1
                val sub = mapOf("partNumber" to partNumber.toString(), "uploadId" to uploadId)
                val chunkMd5 = base64(source.digest("MD5", start, end))
                val headers = signHeaders("PUT", "application/octet-stream", chunkMd5, sub)
                val etag = uploadStage(features.provider, "上传第 $partNumber 段") {
                    source.send(storageClient, buildUrl(sub).toString(), start, end, headers)
                }
                check(etag.isNotBlank()) { "光鸭未确认上传分段" }
                etags.add(etag.trim('"'))
                if (source.size == 0L) break
                start = end
            }
            val completeBody = (
                "<?xml version=\"1.0\" encoding=\"UTF-8\"?>" + completeXml(etags)
                ).toByteArray(Charsets.UTF_8)
            ossControlRequest(
                method = "POST",
                subResources = mapOf("uploadId" to uploadId),
                bodyBytes = completeBody,
                contentType = "application/xml",
                stage = "合并光鸭上传分段",
            )
            completed = true
        } finally {
            if (!completed) {
                withContext(kotlinx.coroutines.NonCancellable) {
                    try {
                        ossControlRequest("DELETE", mapOf("uploadId" to uploadId), stage = "取消光鸭上传分段")
                    } catch (_: Exception) { /* 中止失败时由服务端回收未完成分段。 */ }
                }
            }
        }
    }

    private suspend fun s3(pre: JSONObject, source: CloudUploadSource) {
        val endpoint = pre.requiredString("EndPoint").let { if (it.contains("://")) it else "https://$it" }.toHttpUrl()
        val path = "/" + (listOf(pre.requiredString("Bucket")) + pre.requiredString("Key").split('/')).joinToString("/") { awsEscape(it) }
        val url = endpoint.newBuilder().encodedPath(path).query(null).fragment(null).build()
        val token = pre.uploadString("SessionToken")
        suspend fun request(method: String, query: Map<String, String>, text: String = "", start: Long? = null, end: Long = source.size): String {
            val canonicalQuery = query.toSortedMap().entries.joinToString("&") { "${awsEscape(it.key)}=${awsEscape(it.value)}" }
            val address = url.newBuilder().encodedQuery(canonicalQuery.takeIf { it.isNotEmpty() }).build()
            val date = SimpleDateFormat("yyyyMMdd'T'HHmmss'Z'", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date())
            val shortDate = date.take(8)
            val hash = if (start != null) source.hash("SHA-256", start, end) else MessageDigest.getInstance("SHA-256").digest(text.toByteArray()).hex()
            val host = address.host + if (address.port == 443 && address.scheme == "https" || address.port == 80 && address.scheme == "http") "" else ":${address.port}"
            val canonicalHeaders = "host:$host\nx-amz-content-sha256:$hash\nx-amz-date:$date\n" + if (token.isBlank()) "" else "x-amz-security-token:$token\n"
            val signedHeaders = "host;x-amz-content-sha256;x-amz-date" + if (token.isBlank()) "" else ";x-amz-security-token"
            val canonical = "$method\n${address.encodedPath}\n${address.encodedQuery.orEmpty()}\n$canonicalHeaders\n$signedHeaders\n$hash"
            val scope = "$shortDate/123pan/s3/aws4_request"
            val toSign = "AWS4-HMAC-SHA256\n$date\n$scope\n${MessageDigest.getInstance("SHA-256").digest(canonical.toByteArray()).hex()}"
            var key = ("AWS4" + pre.requiredString("SecretAccessKey")).toByteArray()
            listOf(shortDate, "123pan", "s3", "aws4_request").forEach { key = hmac("HmacSHA256", key, it.toByteArray()) }
            val signature = hmac("HmacSHA256", key, toSign.toByteArray()).hex()
            val headers = mutableMapOf("Authorization" to "AWS4-HMAC-SHA256 Credential=${pre.requiredString("AccessKeyId")}/$scope, SignedHeaders=$signedHeaders, Signature=$signature", "x-amz-content-sha256" to hash, "x-amz-date" to date)
            if (token.isNotBlank()) headers["x-amz-security-token"] = token
            if (start != null) return uploadStage(features.provider, "S3 上传文件分段") { source.send(storageClient, address.toString(), start, end, headers) }
            val builder = Request.Builder().url(address).method(method, if (method == "DELETE") null else text.toByteArray(Charsets.UTF_8).toRequestBody("application/xml".toMediaType()))
            headers.forEach { (key, value) -> builder.header(key, value) }
            return raw(builder.build(), "S3 ${if (method == "DELETE") "取消分段" else if ("uploads" in query) "创建分段任务" else "合并分段"}")
        }
        val chunk = maxOf(8L * 1024 * 1024, (source.size + 8999) / 9000)
        if (source.size <= chunk) {
            request("PUT", emptyMap(), start = 0)
            return
        }
        val initialized = request("POST", mapOf("uploads" to ""))
        val uploadId = Regex("<UploadId>([^<]+)</UploadId>").find(initialized)?.groupValues?.get(1) ?: error("123 未创建分段上传任务")
        var completed = false
        try {
            val etags = mutableListOf<String>()
            var start = 0L
            while (start < source.size) {
                val etag = request("PUT", mapOf("partNumber" to (etags.size + 1).toString(), "uploadId" to uploadId), start = start, end = minOf(source.size, start + chunk))
                check(etag.isNotBlank()) { "123 未确认上传分段" }
                etags.add(etag)
                start += chunk
            }
            request("POST", mapOf("uploadId" to uploadId), completeXml(etags))
            completed = true
        } finally {
            if (!completed) {
                withContext(kotlinx.coroutines.NonCancellable) {
                    try {
                        request("DELETE", mapOf("uploadId" to uploadId))
                    } catch (_: Exception) { /* 中止失败时由网盘回收未完成分段。 */ }
                }
            }
        }
    }

    private suspend fun raw(request: Request, stage: String): String = uploadStage(features.provider, stage) {
        withContext(Dispatchers.IO) {
            storageClient.newCall(request).execute().use { response ->
                val text = response.body?.string().orEmpty()
                check(response.isSuccessful && !uploadXmlError(text)) { "上传服务请求失败（${uploadResponseError(response, text)}）" }
                text
            }
        }
    }

    private fun JSONObject.uploadString(key: String): String = (opt(key) as? String)?.trim()?.takeUnless { it.isEmpty() || it.equals("null", true) }.orEmpty()

    private fun awsEscape(value: String): String = value.toByteArray(Charsets.UTF_8).joinToString("") { byte ->
        val code = byte.toInt() and 255
        if (code in 65..90 || code in 97..122 || code in 48..57 || code in setOf(45, 46, 95, 126)) code.toChar().toString() else "%%%02X".format(code)
    }

    companion object {
        private const val TIANYI_UPLOAD_UA = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    }

    private fun httpDate(): String = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss 'GMT'", Locale.US).apply { timeZone = TimeZone.getTimeZone("GMT") }.format(Date())
    private fun base64(bytes: ByteArray): String = bytes.toByteString().base64()
    private fun ByteArray.hex(): String = joinToString("") { "%02x".format(it) }
    private fun hmac(algorithm: String, key: ByteArray, value: ByteArray): ByteArray = Mac.getInstance(algorithm).apply { init(SecretKeySpec(key, algorithm)) }.doFinal(value)
    private fun completeXml(etags: List<String>): String = "<CompleteMultipartUpload>" + etags.mapIndexed { index, etag ->
        "<Part><PartNumber>${index + 1}</PartNumber><ETag>${etag.replace("&", "&amp;").replace("<", "&lt;").replace("\"", "&quot;")}</ETag></Part>"
    }.joinToString("") + "</CompleteMultipartUpload>"
}
