package com.fluxplayer.app.feature.videopicker.screens.history

import com.fluxplayer.app.core.model.PlaybackHistory
import java.net.URI
import java.net.URLDecoder

/** 同目录只留最近记录，但网盘来源、账号和服务器必须参与目录归属判断。 */
internal fun latestHistoryPerDirectory(history: List<PlaybackHistory>): List<PlaybackHistory> = history
    .filter { it.parentPath != null }
    .groupBy { item ->
        val uri = runCatching { URI(item.uriString) }.getOrNull()
        val owner = if (uri?.scheme == "cloud") {
            val account = uri.rawQuery.orEmpty().split('&').firstNotNullOfOrNull { pair ->
                val parts = pair.split('=', limit = 2)
                if (parts.size == 2 && parts[0] == "account") runCatching { URLDecoder.decode(parts[1], "UTF-8") }.getOrNull() else null
            } ?: "legacy"
            listOf("cloud", uri.host.orEmpty(), account)
        } else {
            // 普通服务器按源地址区分，口令不参与目录分组。
            listOf(uri?.scheme.orEmpty(), uri?.host.orEmpty(), uri?.port?.toString().orEmpty(), uri?.rawUserInfo?.substringBefore(':').orEmpty())
        }
        val rawParent = item.parentPath.orEmpty()
        val parent = if (uri?.scheme == "cloud" && rawParent.contains('|')) {
            rawParent.substringBefore('|').ifBlank { rawParent }
        } else rawParent
        Triple(item.source, owner, parent)
    }
    .values.map { entries -> entries.maxBy { it.lastPlayedTime } }
    .sortedByDescending { it.lastPlayedTime }
