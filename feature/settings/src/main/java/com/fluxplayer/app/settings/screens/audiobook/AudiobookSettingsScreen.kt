package com.fluxplayer.app.settings.screens.audiobook

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.components.ClickablePreferenceItem
import com.fluxplayer.app.core.ui.components.FluxSettingsScaffold
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.core.ui.theme.FluxTheme
import com.fluxplayer.app.feature.tingshu.ListeningSettingsCard
import com.fluxplayer.app.feature.tingshu.TingshuConfigContent

@Composable
fun AudiobookSettingsScreen(onNavigateUp: () -> Unit, onAudioSettingsClick: () -> Unit, viewModel: AudiobookSettingsViewModel = hiltViewModel()) {
    val context = LocalContext.current
    val preferences by viewModel.preferencesState.collectAsStateWithLifecycle()
    var error by remember { mutableStateOf<String?>(null) }
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        if (uri != null) {
            try {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION)
                viewModel.setRootUri(uri.toString())
                error = null
            } catch (_: SecurityException) {
                error = context.getString(R.string.audiobook_directory_error)
            }
        }
    }
    FluxSettingsScaffold(title = stringResource(R.string.audiobook_settings_title), onNavigateUp = onNavigateUp) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(20.dp), verticalArrangement = Arrangement.spacedBy(24.dp)) {
            ListeningSettingsCard(stringResource(R.string.audiobook_local_library), stringResource(R.string.audiobook_library_hint)) {
                ClickablePreferenceItem(
                    title = stringResource(R.string.audiobook_library_path),
                    description = preferences.audiobookRootUri.takeIf { it.isNotBlank() }?.let { Uri.decode(it.substringAfterLast('/')) } ?: stringResource(R.string.audiobook_library_unset),
                    icon = NextIcons.Folder,
                    onClick = { picker.launch(preferences.audiobookRootUri.takeIf { it.isNotBlank() }?.let(Uri::parse)) },
                    isFirstItem = true,
                    isLastItem = true,
                )
                Text(stringResource(R.string.audiobook_folder_hint), style = FluxTheme.typography.bodySmall, color = FluxTheme.colorScheme.onSurfaceVariant)
                if (preferences.audiobookRootUri.isNotBlank()) TextButton(onClick = { viewModel.setRootUri("") }) { Text(stringResource(R.string.audiobook_clear_path)) }
                error?.let { Text(it, color = FluxTheme.colorScheme.error) }
            }
            ListeningSettingsCard(stringResource(R.string.audiobook_playback), stringResource(R.string.audiobook_shared_audio_hint)) {
                ClickablePreferenceItem(
                    title = stringResource(R.string.audio),
                    description = stringResource(R.string.shared_audio_settings_description),
                    icon = NextIcons.Audio,
                    onClick = onAudioSettingsClick,
                    isFirstItem = true,
                    isLastItem = true,
                )
            }
            TingshuConfigContent()
            ListeningSettingsCard(stringResource(R.string.audiobook_cache_storage), stringResource(R.string.audiobook_cache_hint)) {
                com.fluxplayer.app.feature.tingshu.AppListeningCacheSettings()
            }
        }
    }
}
