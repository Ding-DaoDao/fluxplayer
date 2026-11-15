package com.fluxplayer.app.core.tingshu

import java.io.File

/** 恢复封面使用独立总配额，重复恢复时优先保留本次导入的图片。 */
internal object RestoredCoverFiles {
    private val imageName = Regex("[a-f0-9]{64}\\.img")

    fun validateName(name: String) {
        require(name.matches(imageName)) { "备份封面文件名无效" }
    }

    @Synchronized
    fun size(directory: File): Long = images(directory).sumOf { it.length() }

    @Synchronized
    fun restore(directory: File, files: Map<String, ByteArray>, limit: Long) {
        files.keys.forEach(::validateName)
        require(files.values.sumOf { it.size.toLong() } <= limit) { "备份封面总大小超过上限" }
        check(directory.isDirectory || directory.mkdirs()) { "无法创建封面目录" }
        // 上次进程中断遗留的临时文件不再参与恢复，避免反复中断后累积占用。
        temporaryFiles(directory).forEach { check(it.delete()) { "无法清理封面临时文件" } }
        files.forEach { (name, bytes) ->
            val temporary = File.createTempFile("cover-", ".tmp", directory)
            try {
                temporary.writeBytes(bytes)
                check(temporary.renameTo(directory.resolve(name))) { "恢复封面失败" }
            } finally {
                temporary.delete()
            }
        }
        var used = size(directory)
        images(directory).filter { it.name !in files }.sortedWith(compareBy<File> { it.lastModified() }.thenBy { it.name }).forEach { file ->
            if (used > limit) {
                val bytes = file.length()
                check(file.delete()) { "无法清理旧恢复封面" }
                used -= bytes
            }
        }
    }

    @Synchronized
    fun clear(directory: File) {
        (images(directory) + temporaryFiles(directory)).forEach { file -> check(file.delete()) { "无法清理恢复封面" } }
    }

    private fun images(directory: File): List<File> = directory.listFiles().orEmpty().filter { it.isFile && it.name.matches(imageName) }

    private fun temporaryFiles(directory: File): List<File> = directory.listFiles().orEmpty().filter { it.isFile && it.name.startsWith("cover-") && it.name.endsWith(".tmp") }
}
