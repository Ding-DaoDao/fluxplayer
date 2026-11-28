package com.fluxplayer.app.settings.screens.backup

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.model.BackupWebDavConfig
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

internal fun formatBackupTimestamp(millis: Long): String =
    SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.getDefault()).format(Date(millis))

internal fun formatLastBackupStatus(label: String, millis: Long): String =
    if (millis > 0L) "$label：${formatBackupTimestamp(millis)}" else "$label：从未备份"

internal fun formatBackupFileSize(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes < 1024L -> "$bytes B"
    bytes < 1024L * 1024L -> String.format(Locale.US, "%.1f KB", bytes / 1024.0)
    else -> String.format(Locale.US, "%.2f MB", bytes / (1024.0 * 1024.0))
}

internal fun parseHttpLastModified(lastModified: String): Long =
    if (lastModified.isBlank()) {
        0L
    } else {
        runCatching {
            SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).parse(lastModified)?.time ?: 0L
        }.getOrDefault(0L)
    }

/** 恢复列表中单条备份的可读展示：时间 + 自动/手动标签 + 设备名 + 文件大小。 */
@Composable
internal fun RestoreFileListItem(
    file: RestoreFileEntry,
    enabled: Boolean,
    onClick: () -> Unit,
) {
    val meta = BackupWebDavConfig.parseBackupFileName(file.name)
    val metaTime = meta.timestampMillis
    val displayTime = metaTime ?: file.lastModifiedMillis.takeIf { it > 0L }
    val sizeText = formatBackupFileSize(file.sizeBytes)
    val primary = if (metaTime != null) {
        val tag = if (meta.isAutomatic) "自动备份" else "手动备份"
        "${formatBackupTimestamp(metaTime)} · $tag"
    } else {
        file.name
    }
    val secondaryParts = buildList {
        meta.deviceName?.let { add("设备：$it") }
        if (metaTime == null && displayTime != null) {
            add(formatBackupTimestamp(displayTime))
        }
        if (sizeText.isNotEmpty()) add(sizeText)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(enabled = enabled, onClick = onClick)
            .padding(vertical = 10.dp, horizontal = 4.dp),
    ) {
        Text(
            text = primary,
            style = MaterialTheme.typography.bodyMedium,
            color = if (enabled) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.onSurface.copy(alpha = 0.38f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (secondaryParts.isNotEmpty()) {
            Text(
                text = secondaryParts.joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
