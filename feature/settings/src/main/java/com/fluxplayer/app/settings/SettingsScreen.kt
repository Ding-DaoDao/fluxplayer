package com.fluxplayer.app.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.avbox.AppInfoHeaderCard
import com.fluxplayer.app.core.ui.components.FluxSettingsScaffold
import com.fluxplayer.app.core.ui.components.MediaIconBadge
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.core.ui.theme.continuousSegmentedShape

@Composable
fun SettingsScreen(
    onNavigateUp: () -> Unit,
    onItemClick: (Setting) -> Unit,
) {
    val context = LocalContext.current
    val version = remember(context) { context.packageManager.getPackageInfo(context.packageName, 0).versionName.orEmpty() }
    FluxSettingsScaffold(
        title = stringResource(R.string.settings),
        onNavigateUp = onNavigateUp,
    ) { innerPadding ->
        val groups = remember {
            listOf(
                R.string.settings_group_interface to listOf(SettingRow.APPEARANCE, SettingRow.MEDIA_LIBRARY),
                R.string.settings_group_playback to listOf(SettingRow.PLAYER, SettingRow.GESTURES, SettingRow.AUDIO, SettingRow.SUBTITLE),
                R.string.settings_group_content to listOf(SettingRow.AUDIOBOOK, SettingRow.WEBDAV, SettingRow.OPENLIST),
                R.string.settings_group_data to listOf(SettingRow.STORAGE, SettingRow.BACKUP, SettingRow.GENERAL, SettingRow.ABOUT),
            )
        }
        Column(
            Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(top = 12.dp, bottom = 32.dp),
            verticalArrangement = Arrangement.spacedBy(20.dp),
        ) {
            AppInfoHeaderCard(version)
            SettingsDestination(SettingRow.MCP, first = true, last = true) { onItemClick(Setting.MCP) }
            groups.forEach { (label, rows) ->
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        text = stringResource(label),
                        modifier = Modifier.padding(start = 12.dp),
                        style = MaterialTheme.typography.labelLarge,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        rows.forEachIndexed { index, row ->
                            SettingsDestination(row, index == 0, index == rows.lastIndex) { onItemClick(row.setting) }
                        }
                    }
                }
            }
        }
    }
}

/** 设置首页使用独立的目的地卡片，图标、标题、说明和箭头各自占据固定区域。 */
@Composable
private fun SettingsDestination(row: SettingRow, first: Boolean, last: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        color = MaterialTheme.colorScheme.surfaceBright,
        shape = continuousSegmentedShape(isFirst = first, isLast = last),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 64.dp)
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            MediaIconBadge(row.icon)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = stringResource(row.titleResId),
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = stringResource(row.descriptionResId),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Icon(
                imageVector = NextIcons.ChevronRight,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f),
            )
        }
    }
}

enum class Setting {
    MCP,
    APPEARANCE,
    MEDIA_LIBRARY,
    PLAYER,
    GESTURES,
    AUDIO,
    AUDIOBOOK,
    SUBTITLE,
    WEBDAV,
    OPENLIST,
    STORAGE,
    BACKUP,
    GENERAL,
    ABOUT,
}

private enum class SettingRow(
    val titleResId: Int,
    val descriptionResId: Int,
    val icon: ImageVector,
    val setting: Setting,
) {
    MCP(
        titleResId = R.string.mcp_settings,
        descriptionResId = R.string.mcp_settings_description,
        icon = NextIcons.Link,
        setting = Setting.MCP,
    ),
    APPEARANCE(
        titleResId = R.string.appearance_name,
        descriptionResId = R.string.appearance_description,
        icon = NextIcons.Appearance,
        setting = Setting.APPEARANCE,
    ),
    MEDIA_LIBRARY(
        titleResId = R.string.media_library,
        descriptionResId = R.string.media_library_description,
        icon = NextIcons.Movie,
        setting = Setting.MEDIA_LIBRARY,
    ),
    PLAYER(
        titleResId = R.string.player_name,
        descriptionResId = R.string.player_description,
        icon = NextIcons.Player,
        setting = Setting.PLAYER,
    ),
    GESTURES(
        titleResId = R.string.gestures_name,
        descriptionResId = R.string.gestures_description,
        icon = NextIcons.SwipeHorizontal,
        setting = Setting.GESTURES,
    ),
    AUDIO(
        titleResId = R.string.audio,
        descriptionResId = R.string.audio_desc,
        icon = NextIcons.Audio,
        setting = Setting.AUDIO,
    ),
    AUDIOBOOK(
        titleResId = R.string.audiobook_settings,
        descriptionResId = R.string.audiobook_settings_description,
        icon = NextIcons.Headset,
        setting = Setting.AUDIOBOOK,
    ),
    SUBTITLE(
        titleResId = R.string.subtitle,
        descriptionResId = R.string.subtitle_desc,
        icon = NextIcons.Subtitle,
        setting = Setting.SUBTITLE,
    ),
    WEBDAV(
        titleResId = R.string.webdav_settings,
        descriptionResId = R.string.webdav_settings_description,
        icon = NextIcons.Dns,
        setting = Setting.WEBDAV,
    ),
    OPENLIST(
        titleResId = R.string.openlist_settings,
        descriptionResId = R.string.openlist_settings_description,
        icon = NextIcons.Settings,
        setting = Setting.OPENLIST,
    ),
    STORAGE(
        titleResId = R.string.storage_management,
        descriptionResId = R.string.storage_management_description,
        icon = NextIcons.Storage,
        setting = Setting.STORAGE,
    ),
    BACKUP(
        titleResId = R.string.backup_and_restore,
        descriptionResId = R.string.backup_and_restore_description,
        icon = NextIcons.Backup,
        setting = Setting.BACKUP,
    ),
    GENERAL(
        titleResId = R.string.general_name,
        descriptionResId = R.string.general_description,
        icon = NextIcons.ExtraSettings,
        setting = Setting.GENERAL,
    ),
    ABOUT(
        titleResId = R.string.about_name,
        descriptionResId = R.string.about_description,
        icon = NextIcons.Info,
        setting = Setting.ABOUT,
    ),
}
