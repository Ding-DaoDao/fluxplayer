package com.fluxplayer.app.feature.videopicker.composables

/** 排序字段与方向独立变化，仍向各网盘传递原有的标准排序键。 */
internal data class CloudListSort(val field: String, val descending: Boolean) {
    val label: String get() = fields.first { it.first == this.field }.second

    fun withField(field: String): String = "$field:${if (descending) "desc" else "asc"}"

    fun reversedKey(): String = "$field:${if (descending) "asc" else "desc"}"

    companion object {
        val fields = listOf("name" to "名称", "time" to "修改时间", "size" to "大小")

        fun fromKey(key: String): CloudListSort {
            val field = key.substringBefore(':').takeIf { candidate -> fields.any { it.first == candidate } } ?: "name"
            return CloudListSort(field, key.substringAfter(':') == "desc")
        }
    }
}
