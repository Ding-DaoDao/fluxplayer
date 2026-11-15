package com.fluxplayer.app.core.tingshu

/** 还原重复下载添加的编号；版本号、任意改名仍需由用户保留原名。 */
internal fun jarSourceEntry(filename: String): String {
    val name = filename.trim()
    val entry = if (name.endsWith(".jar", ignoreCase = true)) {
        name.dropLast(4).trimEnd().replace(Regex("(?:\\s*(?:\\([0-9]+\\)|（[0-9]+）))+$"), "")
    } else {
        ""
    }
    require(entry.matches(Regex("[A-Za-z_][A-Za-z0-9_]*"))) {
        val displayName = name.replace(Regex("[\\r\\n\\t]"), " ").take(160)
        "无法识别书源文件名“$displayName”。请选择 .jdr、.zip 或 JAR 书源；JAR 应保留 sources_by_xxx.jar 这样的原名，支持自动去除重复下载编号 (1)。"
    }
    return entry
}
