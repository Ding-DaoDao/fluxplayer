package com.fluxplayer.app.core.tingshu

import org.json.JSONArray
import org.json.JSONObject

/** 所有字段先解析完成，再允许恢复流程写入文件或偏好。 */
internal data class ListeningLibraryBackup(
    val books: Map<String, String>,
    val library: Map<String, Any>,
    val playback: Map<String, Any>,
    val recentKeys: List<String>,
) {
    fun bookModels(): Map<String, ListeningBook> = books.mapValues { (key, raw) ->
        val data = JSONObject(raw)
        val episodes = data.getJSONArray("episodes")
        val extras = data.optJSONObject("jdrChapterExtras")
        ListeningBook(
            key, data.getString("sourceId"), data.getString("url"), data.getString("title"), data.getString("coverUrl"), data.getString("intro"),
            List(episodes.length()) { index ->
                val episode = episodes.getJSONObject(index)
                com.github.eprendre.tingshu.utils.Episode(episode.getString("title"), episode.getString("url"))
            },
            data.optString("jdrBookExtras", "{}"),
            extras?.keys()?.asSequence()?.associateWith { extras.getString(it) }.orEmpty(),
        )
    }

    companion object {
        fun parse(raw: String): ListeningLibraryBackup {
            val data = JSONObject(raw)
            require(data.getInt("version") == 1) { "不支持的听书备份版本" }
            fun string(value: Any): String = (value as? String) ?: error("备份字符串字段无效")
            fun key(value: String): String = value.also { require(it.matches(Regex("[a-f0-9]{64}"))) { "无效的备份书籍标识" } }
            fun number(value: Any): Long {
                require(value is Number && value.toDouble().isFinite() && value.toDouble() >= 0 && value.toDouble() < Long.MAX_VALUE.toDouble()) { "备份数值字段无效" }
                return value.toLong().also { require(it.toDouble() == value.toDouble()) { "备份整数字段无效" } }
            }
            val books = data.getJSONObject("books").let { entries ->
                entries.keys().asSequence().associate { bookKey ->
                    key(bookKey)
                    val book = entries.getJSONObject(bookKey)
                    listOf("sourceId", "url", "title", "coverUrl", "intro").forEach { string(book.get(it)) }
                    val episodes = book.getJSONArray("episodes")
                    require(episodes.length() > 0) { "备份书籍没有章节" }
                    repeat(episodes.length()) { index ->
                        val episode = episodes.getJSONObject(index)
                        string(episode.get("title"))
                        string(episode.get("url"))
                    }
                    if (book.has("jdrBookExtras")) JSONObject(string(book.get("jdrBookExtras")))
                    if (book.has("jdrChapterExtras")) {
                        val extras = book.getJSONObject("jdrChapterExtras")
                        extras.keys().forEach { JSONObject(string(extras.get(it))) }
                    }
                    bookKey to book.toString()
                }
            }
            var recent = emptyList<String>()
            val library = buildMap<String, Any> {
                val values = data.getJSONObject("library")
                values.keys().forEach { name ->
                    when {
                        name == "recentBooks" -> {
                            val encoded = string(values.get(name))
                            val array = JSONArray(encoded)
                            recent = List(array.length()) { key(string(array.get(it))) }
                            require(recent.all { it in books }) { "最近收听缺少书籍目录" }
                            put(name, encoded)
                        }
                        name.startsWith("playedAt.") -> {
                            key(name.removePrefix("playedAt."))
                            put(name, number(values.get(name)))
                        }
                        name.startsWith("progress.") || name.startsWith("chapters.") -> {
                            key(name.substringAfter('.'))
                            val encoded = string(values.get(name))
                            val progress = JSONObject(encoded)
                            fun validate(item: JSONObject, hasUrl: Boolean) {
                                if (hasUrl) string(item.get("url"))
                                number(item.get("position"))
                                number(item.get("duration"))
                            }
                            if (name.startsWith("progress.")) validate(progress, true) else progress.keys().forEach { validate(progress.getJSONObject(it), false) }
                            put(name, encoded)
                        }
                    }
                }
            }
            val playback = buildMap<String, Any> {
                val values = if (data.has("playback")) data.getJSONObject("playback") else JSONObject()
                values.keys().forEach { name ->
                    when {
                        name == "speed" -> {
                            val value = values.get(name)
                            require(value is Number && value.toDouble().isFinite()) { "备份倍速无效" }
                            put(name, value.toFloat().coerceIn(0.5f, 4f))
                        }
                        name.endsWith(".intro") || name.endsWith(".outro") -> {
                            key(name.substringBeforeLast('.'))
                            put(name, number(values.get(name)).coerceAtMost(300).toInt())
                        }
                    }
                }
            }
            return ListeningLibraryBackup(books, library, playback, recent)
        }
    }
}
