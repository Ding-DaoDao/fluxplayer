package com.github.eprendre.tingshu.sources

/** 合并书源后继续解析旧书籍记录，但不在在线书源列表增加入口。 */
interface SourceAliases {
    fun getSourceAliases(): List<String>
}
