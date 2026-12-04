package com.fluxplayer.app.core.data.backup

import com.fluxplayer.app.core.model.BackupData
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipInputStream
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.CancellationException
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

/** 只解析到内存，用户确认恢复之前不写入任何配置或文件。 */
data class BackupArchive(
    val data: BackupData,
    val openListFiles: Map<String, ByteArray> = emptyMap(),
    val coverFiles: Map<String, ByteArray> = emptyMap(),
    val warnings: List<String> = emptyList(),
    val danmakuFontFiles: Map<String, ByteArray> = emptyMap(),
)

data class BackupExportResult(
    val fileName: String = "",
    val warnings: List<String> = emptyList(),
) {
    fun successMessage(message: String): String =
        if (warnings.isEmpty()) message else "$message；${warnings.size} 个账号凭证未能备份"
}

internal object BackupArchiveCodec {
    internal const val MAX_ARCHIVE_BYTES = 64 * 1024 * 1024
    private const val MAX_JSON_BYTES = 16 * 1024 * 1024
    private const val MAX_ENTRIES = 2048
    private val json = Json {
        ignoreUnknownKeys = true
        // 必须保留：version 依赖默认值写出，否则解码时读不到版本号。
        encodeDefaults = true
        // 空值不落盘。备份里大量字段是"这个网盘没登录"，写 null 纯属浪费体积。
        explicitNulls = false
    }

    fun encode(archive: BackupArchive): ByteArray {
        validate(archive.data)
        require(
            archive.openListFiles.size + archive.coverFiles.size + archive.danmakuFontFiles.size < MAX_ENTRIES,
        ) { "备份文件条目过多" }
        val configBytes = json.encodeToString(BackupData.serializer(), archive.data).toByteArray(Charsets.UTF_8)
        require(configBytes.size <= MAX_JSON_BYTES) { "备份配置过大" }
        require(
            configBytes.size.toLong() +
                archive.openListFiles.values.sumOf { it.size.toLong() } +
                archive.coverFiles.values.sumOf { it.size.toLong() } +
                archive.danmakuFontFiles.values.sumOf { it.size.toLong() } <= MAX_ARCHIVE_BYTES,
        ) { "备份文件过大" }
        return ByteArrayOutputStream().use { output ->
            ZipOutputStream(output).use { zip ->
                // 归档主体是纯 JSON，压到最紧能把体积再砍一半；封面等已不再入包。
                zip.setLevel(9)
                zip.putNextEntry(ZipEntry("backup.json"))
                zip.write(configBytes)
                zip.closeEntry()
                archive.openListFiles.forEach { (name, bytes) ->
                    validateFileName(name)
                    zip.putNextEntry(ZipEntry("openlist_data/$name"))
                    zip.write(bytes)
                    zip.closeEntry()
                }
                archive.coverFiles.forEach { (name, bytes) ->
                    com.fluxplayer.app.core.tingshu.ListeningCoverStore.validateName(name)
                    zip.putNextEntry(ZipEntry("listening_covers/$name"))
                    zip.write(bytes)
                    zip.closeEntry()
                }
                archive.danmakuFontFiles.forEach { (name, bytes) ->
                    validateFileName(name)
                    zip.putNextEntry(ZipEntry("danmaku_fonts/$name"))
                    zip.write(bytes)
                    zip.closeEntry()
                }
            }
            output.toByteArray()
        }
    }

    /** 仅接受本版创建的无密码 ZIP，不读取旧加密归档、旧版 ZIP 或独立 JSON。 */
    fun decode(input: InputStream): BackupArchive = decodeZip(readLimited(input, MAX_ARCHIVE_BYTES))

    private fun decodeZip(bytes: ByteArray): BackupArchive {
        require(bytes.size >= 4 && bytes[0] == 'P'.code.toByte() && bytes[1] == 'K'.code.toByte() && bytes[2] == 3.toByte() && bytes[3] == 4.toByte()) {
            "不支持旧版或其他格式的备份，请选择当前版本新建的 ZIP 备份"
        }
        var data: BackupData? = null
        val files = linkedMapOf<String, ByteArray>()
        val covers = linkedMapOf<String, ByteArray>()
        val danmakuFonts = linkedMapOf<String, ByteArray>()
        var totalBytes = 0
        var count = 0
        ZipInputStream(ByteArrayInputStream(bytes)).use { zip ->
            var entry = zip.nextEntry
            while (entry != null) {
                require(++count <= MAX_ENTRIES) { "备份文件条目过多" }
                val content = readLimited(zip, (MAX_ARCHIVE_BYTES - totalBytes).coerceAtLeast(0))
                totalBytes += content.size
                when {
                    entry.name == "backup.json" -> {
                        require(data == null) { "备份文件包含重复的 backup.json" }
                        data = decodeJson(content)
                    }
                    !entry.isDirectory && entry.name.startsWith("listening_covers/") -> {
                        val name = entry.name.removePrefix("listening_covers/")
                        com.fluxplayer.app.core.tingshu.ListeningCoverStore.validateName(name)
                        require(name !in covers) { "备份包含重复的封面" }
                        covers[name] = content
                    }
                    !entry.isDirectory && entry.name.startsWith("openlist_data/") -> {
                        val name = entry.name.removePrefix("openlist_data/")
                        validateFileName(name)
                        require(name !in files) { "备份文件包含重复的 OpenList 数据" }
                        files[name] = content
                    }
                    !entry.isDirectory && entry.name.startsWith("danmaku_fonts/") -> {
                        val name = entry.name.removePrefix("danmaku_fonts/")
                        validateFileName(name)
                        require(name !in danmakuFonts) { "备份包含重复的弹幕字体文件" }
                        danmakuFonts[name] = content
                    }
                }
                zip.closeEntry()
                entry = zip.nextEntry
            }
        }
        return BackupArchive(
            data = requireNotNull(data) { "备份文件中没有 backup.json" },
            openListFiles = files,
            coverFiles = covers,
            danmakuFontFiles = danmakuFonts,
        )
    }

    fun validate(data: BackupData) {
        require(data.version == BackupData.CURRENT_VERSION) { "不支持此备份版本，请选择当前版本新建的备份" }
    }

    fun validateFileName(name: String) {
        require(name.isNotBlank() && name != "." && name != ".." && name.none { it == '/' || it == '\\' || it == '\u0000' || it == ':' }) {
            "备份包含无效的 OpenList 文件路径"
        }
    }

    private fun decodeJson(bytes: ByteArray): BackupData {
        require(bytes.size <= MAX_JSON_BYTES) { "备份配置过大" }
        val text = bytes.toString(Charsets.UTF_8).removePrefix("\uFEFF")
        val version = json.parseToJsonElement(text).jsonObject["version"]?.jsonPrimitive?.intOrNull
        require(version == BackupData.CURRENT_VERSION) { "不支持此备份版本，请选择当前版本新建的备份" }
        return json.decodeFromString(BackupData.serializer(), text).also(::validate)
    }

    private fun readLimited(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        var total = 0
        while (true) {
            val size = input.read(buffer)
            if (size < 0) break
            total += size
            require(total <= limit) { "备份文件过大" }
            output.write(buffer, 0, size)
        }
        return output.toByteArray()
    }
}

internal fun isBackupFileName(name: String): Boolean =
    name.startsWith("fluxplayer_backup_") && name.endsWith(".zip", ignoreCase = true)

/** 自动备份文件名：带独立 `_auto` 后缀，用于和手动备份区分。 */
private val AUTOMATIC_BACKUP_NAME = Regex(
    """^fluxplayer_backup_(?:.+_)?(\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}_\d{3})_[0-9a-f]{8}_auto\.zip$""",
    RegexOption.IGNORE_CASE,
)

/** 手动备份与旧版命名：同样按保留份数清理，但不匹配用户改名后的任意文件。 */
private val MANUAL_OR_LEGACY_BACKUP_NAME = Regex(
    """^fluxplayer_backup_(?:.+_)?(\d{4}-\d{2}-\d{2}_\d{2}-\d{2}-\d{2}(?:_\d{3})?)(?:_[0-9A-Za-z]{8})?\.zip$""",
    RegexOption.IGNORE_CASE,
)

/** 自动备份与手动备份统一参与保留份数清理，只有命名无法识别的文件才保留。 */
internal fun isPrunableBackupFileName(name: String): Boolean =
    AUTOMATIC_BACKUP_NAME.matches(name) || MANUAL_OR_LEGACY_BACKUP_NAME.matches(name)

/** 文件名内的时间为等宽格式，可以直接按字典序排序。 */
internal fun backupFileTimestampKey(name: String): String? =
    (AUTOMATIC_BACKUP_NAME.matchEntire(name) ?: MANUAL_OR_LEGACY_BACKUP_NAME.matchEntire(name))?.groupValues?.get(1)

/** 从文件名解析备份创建时间（毫秒）；不符合命名规则或解析失败时返回 null。 */
internal fun backupFileTimestampMillis(name: String): Long? {
    val key = backupFileTimestampKey(name) ?: return null
    val pattern = if (key.length > 19) "yyyy-MM-dd_HH-mm-ss_SSS" else "yyyy-MM-dd_HH-mm-ss"
    return runCatching {
        SimpleDateFormat(pattern, Locale.US).apply { isLenient = false }.parse(key)?.time
    }.getOrNull()
}

/**
 * 备份文件的有效创建时间：取文件名内嵌时间与服务器 lastModified 中较大的一个。
 * 部分 WebDAV 服务端返回的 lastModified 不可靠，用文件名时间兜底；
 * 用户手动改名的文件则退回服务器时间。
 */
internal fun backupFreshnessMillis(name: String, lastModified: String): Long {
    val fromName = backupFileTimestampMillis(name) ?: 0
    val fromServer = runCatching {
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(lastModified)?.time
    }.getOrNull() ?: 0
    return maxOf(fromName, fromServer)
}

/** 本地备份文件的有效创建时间：文件名内嵌时间与文件系统修改时间取较大值，兼容用户手动改名。 */
internal fun localBackupFreshnessMillis(name: String, lastModifiedMillis: Long): Long {
    val fromName = backupFileTimestampMillis(name) ?: 0L
    return maxOf(fromName, lastModifiedMillis.coerceAtLeast(0L))
}

internal suspend fun <T> backupResult(block: suspend () -> T): Result<T> = try {
    Result.success(block())
} catch (error: CancellationException) {
    throw error
} catch (error: Exception) {
    Result.failure(error)
}
