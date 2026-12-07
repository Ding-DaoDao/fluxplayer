package com.fluxplayer.app.core.data.pan123

import java.math.BigInteger
import java.security.MessageDigest
import java.util.Locale
import org.json.JSONArray
import org.json.JSONObject

data class Pan123FastlinkResult(
    val name: String,
    val link: String,
    val copyText: String,
    val error: String = "",
)

data class Pan123FastlinkImportSummary(
    val succeeded: Int,
    val failed: Int,
    val errors: List<String> = emptyList(),
)

/**
 * 123 秒传码（123FLCPV2$）生成与导入助手，与 123Pan-Android 的 FastlinkRepository 完全兼容，
 * 并额外支持导入解析（含二级 `.123fastlink.json` 种子自动展开与目录自动创建）。
 */
object Pan123FastlinkHelper {

    internal data class Record(
        val path: String,
        val fileName: String,
        val etag: String,
        val size: Long,
    )

    suspend fun generate(
        client: Pan123ApiClient,
        targets: List<Pan123FileItem>,
        onProgress: (done: Int, total: Int, name: String) -> Unit = { _, _, _ -> },
    ): List<Pan123FastlinkResult> {
        val results = mutableListOf<Pan123FastlinkResult>()
        var seedFolderId = ""

        suspend fun getSeedFolder(): String {
            if (seedFolderId.isNotBlank()) return seedFolderId
            return runCatching {
                val root = client.listFiles("0", 1, "file_name", "asc").getOrThrow()
                val existing = root.items.firstOrNull { it.isDirectory && it.fileName == "秒传" }
                if (existing != null) {
                    seedFolderId = existing.fileId
                    existing.fileId
                } else {
                    client.createFolder("秒传", "0").getOrThrow()
                    val again = client.listFiles("0", 1, "file_name", "asc").getOrThrow()
                    val created = again.items.firstOrNull { it.isDirectory && it.fileName == "秒传" }?.fileId ?: "0"
                    seedFolderId = created
                    created
                }
            }.getOrDefault("0")
        }

        targets.forEachIndexed { index, file ->
            val item = try {
                val records = mutableListOf<Record>()
                var skipped = 0
                collect(client, file, records, 0) { skipped += 1 }
                if (records.isEmpty()) {
                    throw IllegalStateException(
                        if (skipped > 0) "所选项目没有可导出的文件（$skipped 个缺少有效校验值）" else "所选项目没有可导出的文件",
                    )
                }
                val seedName = "${cleanPathPart(file.fileName).ifBlank { "123FastLink_Export" }}.123fastlink.json"
                val seedBytes = buildSeedJson(records).toByteArray(Charsets.UTF_8)
                val md5 = md5Hex(seedBytes)
                val folderId = getSeedFolder()
                val pre = client.uploadRequestRaw(
                    name = seedName,
                    parentId = folderId,
                    size = seedBytes.size.toLong(),
                    md5 = md5,
                    duplicate = 0,
                    notReuse = true,
                    overwriteOnDuplicate = true,
                )
                val reuse = pre.optBoolean("Reuse", pre.optBoolean("reuse", false))
                if (!reuse) {
                    val info = pre.optJSONObject("Info")
                    val fileId = info?.optLong("FileId", 0L)?.takeIf { it > 0L }?.toString()
                        ?: pre.optLong("FileId", 0L).takeIf { it > 0L }?.toString()
                        ?: ""
                    val bucket = pre.optString("Bucket").ifBlank { pre.optString("bucket") }
                    val key = pre.optString("Key").ifBlank { pre.optString("key") }
                    val uploadId = pre.optString("UploadId").ifBlank { pre.optString("uploadId") }
                    val storageNode = pre.optString("StorageNode").ifBlank { pre.optString("storageNode") }
                    val auth = client.prepareSingleUploadRaw(storageNode, bucket, key)
                    val urlsObj = auth.optJSONObject("presignedUrls") ?: auth.optJSONObject("presigned_urls")
                    val putUrl = urlsObj?.optString("1").orEmpty().ifBlank {
                        val firstKey = urlsObj?.keys()?.let { if (it.hasNext()) it.next() else null }
                        if (firstKey != null) urlsObj.optString(firstKey) else ""
                    }
                    check(putUrl.isNotBlank()) { "未返回种子上传地址" }
                    val headers = buildMap {
                        val h = auth.optJSONObject("headers")
                        if (h != null) {
                            val keys = h.keys()
                            while (keys.hasNext()) {
                                val k = keys.next()
                                val v = h.optString(k)
                                if (v.isNotBlank()) put(k, v)
                            }
                        }
                    }
                    client.putBytesRaw(putUrl, headers, seedBytes)
                    val completedId = client.completeUploadRaw(fileId, uploadId, storageNode, bucket, key, seedBytes.size.toLong())
                    if (completedId.isNotBlank()) {
                        runCatching { client.trashFileIds(listOf(completedId)) }
                    }
                }
                val link = buildLink(Record(seedName, seedName, md5, seedBytes.size.toLong()))
                Pan123FastlinkResult(
                    name = file.fileName,
                    link = link,
                    copyText = "🎬：${file.fileName}\n🔗：$link",
                )
            } catch (err: Exception) {
                Pan123FastlinkResult(
                    name = file.fileName,
                    link = "",
                    copyText = "",
                    error = err.message?.takeIf { it.isNotBlank() } ?: "生成失败",
                )
            }
            results += item
            onProgress(index + 1, targets.size, file.fileName)
        }
        return results
    }

    /**
     * 解析并导入秒传码到目标目录（支持 123FLCPV2$ / 123FLCP$ / etag#size#path 格式；
     * 若解析出 `.123fastlink.json` 二级种子则自动秒传下载并展开导入）。
     */
    suspend fun importFastlink(
        client: Pan123ApiClient,
        rawText: String,
        targetParentId: String,
        onProgress: (done: Int, total: Int, name: String) -> Unit = { _, _, _ -> },
    ): Pan123FastlinkImportSummary {
        val parsed = parseFastlinkText(rawText)
        if (parsed.isEmpty()) {
            return Pan123FastlinkImportSummary(0, 1, listOf("未识别到有效的 123 秒传码"))
        }

        // 若包含 .123fastlink.json 二级种子，自动秒传拉取种子内容展开
        val expanded = mutableListOf<Record>()
        for (entry in parsed) {
            if (entry.fileName.endsWith(".123fastlink.json", ignoreCase = true)) {
                val seedRecords = runCatching { expandSeed(client, entry, targetParentId) }.getOrNull()
                if (!seedRecords.isNullOrEmpty()) {
                    expanded += seedRecords
                    continue
                }
            }
            expanded += entry
        }

        val folderCache = mutableMapOf<String, String>("" to targetParentId)
        suspend fun ensurePath(parentPath: String): String {
            val clean = parentPath.trim('/')
            if (clean.isEmpty()) return targetParentId
            folderCache[clean]?.let { return it }
            val parts = clean.split('/').filter { it.isNotBlank() }
            var currentParent = targetParentId
            var currentPath = ""
            for (part in parts) {
                currentPath = if (currentPath.isEmpty()) part else "$currentPath/$part"
                val cached = folderCache[currentPath]
                if (cached != null) {
                    currentParent = cached
                    continue
                }
                val list = client.listFiles(currentParent, 1, "file_name", "asc").getOrNull()?.items.orEmpty()
                val existing = list.firstOrNull { it.isDirectory && it.fileName == part }
                val nextId = if (existing != null) {
                    existing.fileId
                } else {
                    client.createFolder(part, currentParent).getOrThrow()
                    val after = client.listFiles(currentParent, 1, "file_name", "asc").getOrThrow().items
                    after.firstOrNull { it.isDirectory && it.fileName == part }?.fileId
                        ?: throw Pan123ApiException("创建目录失败：$part")
                }
                folderCache[currentPath] = nextId
                currentParent = nextId
            }
            return currentParent
        }

        var ok = 0
        var fail = 0
        val errors = mutableListOf<String>()
        expanded.forEachIndexed { idx, record ->
            try {
                val cleanPath = record.path.trim('/')
                val dirPath = if ('/' in cleanPath) cleanPath.substringBeforeLast('/') else ""
                val fileName = cleanPath.substringAfterLast('/').ifBlank { record.fileName }
                val parentId = ensurePath(dirPath)
                val res = client.uploadRequestRaw(
                    name = fileName,
                    parentId = parentId,
                    size = record.size,
                    md5 = record.etag,
                    duplicate = 1,
                    notReuse = false,
                )
                val reused = res.optBoolean("Reuse", res.optBoolean("reuse", false))
                if (reused) {
                    ok += 1
                } else {
                    fail += 1
                    errors += "$fileName：云端无对应秒传记录"
                }
            } catch (e: Exception) {
                fail += 1
                errors += "${record.fileName}：${e.message ?: "导入失败"}"
            }
            onProgress(idx + 1, expanded.size, record.fileName)
        }
        return Pan123FastlinkImportSummary(ok, fail, errors)
    }

    private suspend fun expandSeed(
        client: Pan123ApiClient,
        seed: Record,
        targetParentId: String,
    ): List<Record> {
        val res = client.uploadRequestRaw(
            name = seed.fileName,
            parentId = targetParentId,
            size = seed.size,
            md5 = seed.etag,
            duplicate = 1,
            notReuse = false,
        )
        val info = res.optJSONObject("Info")
        val fileId = info?.optLong("FileId", 0L)?.takeIf { it > 0L }?.toString()
            ?: res.optLong("FileId", 0L).takeIf { it > 0L }?.toString()
            ?: return emptyList()
        try {
            val fileItem = client.getFileInfo(fileId).getOrNull() ?: return emptyList()
            val dl = client.getResolvedDownloadInfo(fileItem).getOrThrow()
            val text = client.downloadBytesRaw(dl.url, dl.headers).toString(Charsets.UTF_8)
            val json = JSONObject(text)
            val common = json.optString("commonPath", "")
            val usesBase62 = json.optBoolean("usesBase62EtagsInExport", true)
            val arr = json.optJSONArray("files") ?: return emptyList()
            return (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val rawEtag = obj.optString("etag").trim()
                val hexEtag = normalizeEtag(rawEtag, usesBase62) ?: return@mapNotNull null
                val size = obj.optLong("size", 0L)
                val path = (common + obj.optString("path")).trimStart('/')
                val name = obj.optString("fileName").ifBlank { path.substringAfterLast('/') }
                Record(path = path.ifBlank { name }, fileName = name, etag = hexEtag, size = size)
            }
        } finally {
            runCatching { client.trashFileIds(listOf(fileId)) }
        }
    }

    internal fun parseFastlinkText(raw: String): List<Record> {
        val text = raw.trim()
        if (text.isEmpty()) return emptyList()
        val out = mutableListOf<Record>()
        val headerRegex = Regex("123FLCPV2?\\$([^%]*)%([^\\s]+)")
        val matches = headerRegex.findAll(text).toList()
        if (matches.isNotEmpty()) {
            for (m in matches) {
                val isV2 = m.value.startsWith("123FLCPV2$")
                val prefix = m.groupValues[1]
                val body = m.groupValues[2]
                for (entry in body.split('$')) {
                    val parts = entry.split('#', limit = 3)
                    if (parts.size < 3) continue
                    val etag = normalizeEtag(parts[0], preferBase62 = isV2) ?: continue
                    val size = parts[1].toLongOrNull() ?: continue
                    val path = (prefix + parts[2]).trimStart('/')
                    val name = path.substringAfterLast('/')
                    if (name.isNotBlank()) out += Record(path, name, etag, size)
                }
            }
            return out
        }
        // 兜底：逐行解析 etag#size#path
        for (line in text.lines()) {
            val parts = line.trim().split('#', limit = 3)
            if (parts.size < 3) continue
            val etag = normalizeEtag(parts[0], preferBase62 = false) ?: continue
            val size = parts[1].toLongOrNull() ?: continue
            val path = parts[2].trim().trimStart('/')
            val name = path.substringAfterLast('/')
            if (name.isNotBlank()) out += Record(path, name, etag, size)
        }
        return out
    }

    private suspend fun collect(
        client: Pan123ApiClient,
        root: Pan123FileItem,
        out: MutableList<Record>,
        depth: Int,
        onSkip: () -> Unit,
    ) {
        if (root.isDirectory) {
            collectFolder(client, root.fileId, root.fileName, out, depth, onSkip)
            return
        }
        if (!validEtag(root.etag)) {
            onSkip()
            return
        }
        out += Record(root.fileName, root.fileName, root.etag.lowercase(Locale.ROOT), root.size)
    }

    private suspend fun collectFolder(
        client: Pan123ApiClient,
        folderId: String,
        folderPath: String,
        out: MutableList<Record>,
        depth: Int,
        onSkip: () -> Unit,
    ) {
        if (depth > 32) return
        var page = 1
        repeat(1000) {
            val batch = client.listFiles(folderId, page, "file_name", "asc").getOrThrow()
            batch.items.forEach { child ->
                if (child.isDirectory) {
                    collectFolder(client, child.fileId, "$folderPath/${child.fileName}", out, depth + 1, onSkip)
                } else if (!validEtag(child.etag)) {
                    onSkip()
                } else {
                    out += Record("$folderPath/${child.fileName}", child.fileName, child.etag.lowercase(Locale.ROOT), child.size)
                }
            }
            if (!batch.hasMore) return
            page += 1
        }
    }

    private fun buildSeedJson(records: List<Record>): String {
        val sorted = records.sortedWith { left, right -> naturalCompare(left.path, right.path) }
        val prefix = commonPath(sorted)
        val arr = JSONArray()
        var totalSize = 0L
        sorted.forEach { record ->
            var path = cleanFastlinkPath(record.path.ifBlank { record.fileName })
            if (prefix.isNotEmpty() && path.startsWith(prefix)) path = path.substring(prefix.length)
            val etag = record.etag.trim().lowercase(Locale.ROOT)
            totalSize += record.size
            arr.put(
                JSONObject().apply {
                    put("path", path)
                    put("fileName", record.fileName.ifBlank { path.substringAfterLast('/') })
                    put("etag", hexToBase62(etag))
                    put("size", record.size)
                    put("type", 0)
                    put("s3KeyFlag", "")
                },
            )
        }
        return JSONObject().apply {
            put("scriptVersion", "3.2.2-tdr.5")
            put("exportVersion", "1.0")
            put("usesBase62EtagsInExport", true)
            put("commonPath", prefix)
            put("totalFilesCount", sorted.size)
            put("totalSize", totalSize)
            put("formattedTotalSize", fastlinkSize(totalSize))
            put("files", arr)
        }.toString(2)
    }

    private fun buildLink(record: Record): String {
        val prefix = commonPath(listOf(record))
        var path = cleanFastlinkPath(record.path.ifBlank { record.fileName })
        if (prefix.isNotEmpty() && path.startsWith(prefix)) path = path.substring(prefix.length)
        return "123FLCPV2\$$prefix%${hexToBase62(record.etag)}#${record.size}#$path"
    }

    private fun validEtag(value: String): Boolean = Regex("^[0-9a-f]{32}$", RegexOption.IGNORE_CASE).matches(value)

    internal fun normalizeEtag(raw: String, preferBase62: Boolean): String? {
        val clean = raw.trim()
        if (clean.isEmpty()) return null
        if (!preferBase62 && validEtag(clean)) return clean.lowercase(Locale.ROOT)
        if (validEtag(clean) && !clean.any { it in 'g'..'z' || it in 'G'..'Z' }) return clean.lowercase(Locale.ROOT)
        val hex = base62ToHex(clean) ?: return null
        return hex.padStart(32, '0').takeIf { validEtag(it) }
    }

    internal fun hexToBase62(value: String): String {
        val clean = value.trim()
        if (clean.isEmpty() || !Regex("^[0-9a-f]+$", RegexOption.IGNORE_CASE).matches(clean)) return clean
        var number = BigInteger(clean, 16)
        if (number == BigInteger.ZERO) return "0"
        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        val output = StringBuilder()
        val base = BigInteger.valueOf(62)
        while (number > BigInteger.ZERO) {
            val result = number.divideAndRemainder(base)
            output.append(alphabet[result[1].toInt()])
            number = result[0]
        }
        return output.reverse().toString()
    }

    internal fun base62ToHex(value: String): String? {
        val alphabet = "0123456789abcdefghijklmnopqrstuvwxyzABCDEFGHIJKLMNOPQRSTUVWXYZ"
        var number = BigInteger.ZERO
        val base = BigInteger.valueOf(62)
        for (ch in value) {
            val digit = alphabet.indexOf(ch)
            if (digit < 0) return null
            number = number.multiply(base).add(BigInteger.valueOf(digit.toLong()))
        }
        return number.toString(16).lowercase(Locale.ROOT)
    }

    private fun cleanName(value: String): String =
        value.replace(Regex("[\\\\/:*?\"<>|]+"), " ")
            .replace(Regex("\\s+"), " ")
            .replace(Regex("\\.{2,}"), ".")
            .trim()
            .trim('.', ' ')
            .take(255)

    private fun cleanPathPart(value: String): String = cleanName(value).replace(Regex("[#$%]"), "").trim()

    private fun cleanFastlinkPath(path: String): String =
        path.replace(Regex("[%#$]"), "")
            .split('/')
            .map(::cleanPathPart)
            .filter { it.isNotEmpty() }
            .joinToString("/")

    private fun commonPath(files: List<Record>): String {
        val paths = files.map { cleanFastlinkPath(it.path.ifBlank { it.fileName }) }.filter { it.isNotEmpty() }
        if (paths.isEmpty()) return ""
        val parts = paths.first().split('/').dropLast(1).toMutableList()
        for (index in 1 until paths.size) {
            val current = paths[index].split('/').dropLast(1)
            while (parts.isNotEmpty() && parts.indices.any { parts[it] != current.getOrNull(it) }) {
                parts.removeAt(parts.lastIndex)
            }
        }
        return if (parts.isEmpty()) "" else parts.joinToString("/") + "/"
    }

    private fun naturalCompare(left: String, right: String): Int {
        val a = left.split(Regex("(?<=\\D)(?=\\d)|(?<=\\d)(?=\\D)"))
        val b = right.split(Regex("(?<=\\D)(?=\\d)|(?<=\\d)(?=\\D)"))
        for (i in 0 until minOf(a.size, b.size)) {
            val x = a[i]
            val y = b[i]
            val xn = x.toLongOrNull()
            val yn = y.toLongOrNull()
            val cmp = if (xn != null && yn != null) xn.compareTo(yn) else x.compareTo(y, ignoreCase = true)
            if (cmp != 0) return cmp
        }
        return a.size - b.size
    }

    private fun md5Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("MD5").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun fastlinkSize(bytes: Long): String {
        var value = bytes.coerceAtLeast(0).toDouble()
        val units = arrayOf("B", "KB", "MB", "GB", "TB", "PB")
        var index = 0
        while (value >= 1024 && index < units.size - 1) {
            value /= 1024
            index += 1
        }
        if (index == 0) return "${Math.round(value)} B"
        val text = String.format(Locale.US, "%.2f", value).removeSuffix(".00")
        return "$text ${units[index]}"
    }
}
