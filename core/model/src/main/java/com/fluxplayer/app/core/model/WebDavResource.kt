package com.fluxplayer.app.core.model

data class WebDavResource(
    val name: String,
    val path: String,
    val isDirectory: Boolean,
    val size: Long = 0,
    val lastModified: String = "",
    val thumbnailUrl: String? = null,
    val fileCount: Int? = null,
    val folderSize: Long = 0,
    val category: String = "",
    val createdAt: String = "",
) {
    val fileType: FileType
        get() {
            if (isDirectory) return FileType.FOLDER
            val dotIdx = name.lastIndexOf('.')
            if (dotIdx < 0 || dotIdx == name.lastIndex) return FileType.UNKNOWN
            return EXTENSION_TO_TYPE[name.substring(dotIdx).lowercase()] ?: FileType.UNKNOWN
        }

    val isVideo: Boolean get() = fileType == FileType.VIDEO
    val isAudio: Boolean get() = fileType == FileType.AUDIO
    val isImage: Boolean get() = fileType == FileType.IMAGE
    val isDoc: Boolean get() = fileType == FileType.DOC
    val isArchive: Boolean get() = fileType == FileType.ARCHIVE

    val fileEmoji: String
        get() = when (fileType) {
            FileType.FOLDER -> "📂"
            FileType.VIDEO -> "🎬"
            FileType.AUDIO -> "🎵"
            FileType.DOC -> "📒"
            FileType.IMAGE -> "🖼️"
            FileType.ARCHIVE -> "📦"
            FileType.UNKNOWN -> "❓"
        }

    val fileTypeLabel: String
        get() = when {
            isDirectory -> ""
            category.isNotBlank() -> when (category.lowercase()) {
                "video" -> "视频"
                "audio" -> "音频"
                "image" -> "图片"
                "doc" -> "文档"
                "archive" -> "压缩包"
                else -> ""
            }
            else -> when (fileType) {
                FileType.VIDEO -> "视频"
                FileType.AUDIO -> "音频"
                FileType.IMAGE -> "图片"
                FileType.DOC -> "文档"
                FileType.ARCHIVE -> "压缩包"
                else -> ""
            }
        }

    enum class FileType {
        FOLDER,
        VIDEO,
        AUDIO,
        IMAGE,
        DOC,
        ARCHIVE,
        UNKNOWN,
    }

    companion object {
        val VIDEO_EXTENSIONS = listOf(
            ".mp4", ".mkv", ".avi", ".mov", ".wmv", ".flv",
            ".webm", ".m4v", ".3gp", ".ts", ".mts", ".m2ts",
        )
        val AUDIO_EXTENSIONS = listOf(
            ".mp3", ".flac", ".wav", ".aac", ".ogg", ".m4a", ".wma", ".opus", ".ape", ".alac",
        )
        val IMAGE_EXTENSIONS = listOf(
            ".jpg", ".jpeg", ".png", ".gif", ".webp", ".bmp", ".svg", ".ico", ".tiff", ".avif",
        )
        val DOC_EXTENSIONS = listOf(
            ".pdf", ".doc", ".docx", ".xls", ".xlsx", ".ppt", ".pptx", ".txt", ".md", ".csv", ".rtf", ".epub",
        )
        val ARCHIVE_EXTENSIONS = listOf(
            ".zip",
            ".rar",
            ".7z",
            ".tar",
            ".gz",
            ".bz2",
            ".xz",
            ".iso",
        )

        private val EXTENSION_TO_TYPE: Map<String, FileType> = buildMap {
            VIDEO_EXTENSIONS.forEach { put(it, FileType.VIDEO) }
            AUDIO_EXTENSIONS.forEach { put(it, FileType.AUDIO) }
            IMAGE_EXTENSIONS.forEach { put(it, FileType.IMAGE) }
            DOC_EXTENSIONS.forEach { put(it, FileType.DOC) }
            ARCHIVE_EXTENSIONS.forEach { put(it, FileType.ARCHIVE) }
        }
    }
}
