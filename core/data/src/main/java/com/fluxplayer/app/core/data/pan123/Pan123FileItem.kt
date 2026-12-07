package com.fluxplayer.app.core.data.pan123

import org.json.JSONObject

data class Pan123FileItem(
    val fileId: String,
    val fileName: String,
    val type: Int,
    val size: Long,
    val category: Int = 0,
    val etag: String,
    val s3keyFlag: String,
    val downloadUrl: String,
    val createAt: String,
    val trashedAt: String,
    val starredStatus: Int,
    val thumbnailUrl: String? = null,
    val raw: JSONObject? = null,
    val parentFileId: String = "",
    val directLink: Int = 0,
    val updateAt: String = "",
) {
    val isDirectory: Boolean get() = type == 1
    val isVideo: Boolean get() = Regex("\\.(mp4|mkv|avi|rmvb|mov|flv|wmv|webm|m4v|ts)$", RegexOption.IGNORE_CASE).containsMatchIn(fileName)
    val isImage: Boolean get() = Regex("\\.(jpg|jpeg|png|webp|gif|bmp)$", RegexOption.IGNORE_CASE).containsMatchIn(fileName)
    val isArchive: Boolean get() = !isDirectory && Regex("\\.(zip|rar|7z|tar|gz|tgz|bz2|xz)$", RegexOption.IGNORE_CASE).containsMatchIn(fileName)
}
