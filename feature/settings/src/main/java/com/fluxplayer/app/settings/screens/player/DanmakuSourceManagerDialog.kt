package com.fluxplayer.app.settings.screens.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.model.DanmakuSource
import com.fluxplayer.app.core.model.DanmakuSourceType
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.components.MediaAlertDialog as AlertDialog
import com.fluxplayer.app.core.ui.components.MediaTextField as OutlinedTextField
import com.fluxplayer.app.core.ui.components.NextSwitch
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.core.ui.theme.mediaFloatingContent
import java.util.UUID

private sealed interface DanmakuEditorMode {
    data object Add : DanmakuEditorMode
    data class Edit(val source: DanmakuSource) : DanmakuEditorMode
}

@Composable
fun DanmakuSourceManagerDialog(
    sources: List<DanmakuSource>,
    onUpdateSources: (List<DanmakuSource>) -> Unit,
    onDismiss: () -> Unit,
) {
    var editorMode by remember { mutableStateOf<DanmakuEditorMode?>(null) }
    var draftName by remember { mutableStateOf("") }
    var draftUrl by remember { mutableStateOf("") }
    var pendingDeleteSource by remember { mutableStateOf<DanmakuSource?>(null) }

    fun openAddForm() {
        draftName = ""
        draftUrl = ""
        editorMode = DanmakuEditorMode.Add
    }

    fun openEditForm(source: DanmakuSource) {
        draftName = source.name
        draftUrl = source.baseUrl
        editorMode = DanmakuEditorMode.Edit(source)
    }

    val currentMode = editorMode
    val isFormValid = draftName.isNotBlank() && draftUrl.isNotBlank()

    AlertDialog(
        onDismissRequest = {
            if (currentMode != null) {
                editorMode = null
            } else {
                onDismiss()
            }
        },
        title = {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    text = when (currentMode) {
                        is DanmakuEditorMode.Add -> stringResource(R.string.danmaku_add_custom_title)
                        is DanmakuEditorMode.Edit -> stringResource(R.string.danmaku_edit_custom_title)
                        null -> stringResource(R.string.danmaku_sources)
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (currentMode == null) {
                    Button(
                        onClick = ::openAddForm,
                        shape = RoundedCornerShape(14.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 6.dp),
                    ) {
                        Icon(
                            imageVector = NextIcons.Add,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(modifier = Modifier.width(4.dp))
                        Text(stringResource(R.string.add))
                    }
                }
            }
        },
        text = {
            if (currentMode != null) {
                SourceEditorFields(
                    name = draftName,
                    url = draftUrl,
                    onNameChange = { draftName = it },
                    onUrlChange = { draftUrl = it },
                )
            } else if (sources.isEmpty()) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.mediaFloatingContent,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = stringResource(R.string.danmaku_source_empty_hint),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(16.dp),
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(max = 360.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(sources, key = { it.id }) { source ->
                        SourceRow(
                            source = source,
                            onToggleEnabled = {
                                onUpdateSources(
                                    sources.map { s ->
                                        if (s.id == source.id) s.copy(enabled = !s.enabled) else s
                                    },
                                )
                            },
                            onEdit = { openEditForm(source) },
                            onDelete = { pendingDeleteSource = source },
                        )
                    }
                }
            }
        },
        dismissButton = if (currentMode != null) {
            {
                TextButton(onClick = { editorMode = null }) {
                    Text(stringResource(R.string.cancel))
                }
            }
        } else {
            null
        },
        confirmButton = {
            if (currentMode != null) {
                Button(
                    onClick = {
                        val trimmedName = draftName.trim()
                        val trimmedUrl = draftUrl.trim().trimEnd('/')
                        when (currentMode) {
                            is DanmakuEditorMode.Add -> {
                                val newSource = DanmakuSource(
                                    id = UUID.randomUUID().toString(),
                                    name = trimmedName,
                                    baseUrl = trimmedUrl,
                                    type = DanmakuSourceType.CUSTOM,
                                )
                                onUpdateSources(sources + newSource)
                            }
                            is DanmakuEditorMode.Edit -> {
                                onUpdateSources(
                                    sources.map { s ->
                                        if (s.id == currentMode.source.id) {
                                            s.copy(name = trimmedName, baseUrl = trimmedUrl)
                                        } else {
                                            s
                                        }
                                    },
                                )
                            }
                        }
                        editorMode = null
                    },
                    enabled = isFormValid,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(
                        stringResource(
                            if (currentMode is DanmakuEditorMode.Edit) R.string.save else R.string.confirm_add,
                        ),
                    )
                }
            } else {
                Button(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(14.dp),
                ) {
                    Text(stringResource(R.string.done))
                }
            }
        },
    )

    pendingDeleteSource?.let { sourceToDelete ->
        AlertDialog(
            onDismissRequest = { pendingDeleteSource = null },
            title = { Text(stringResource(R.string.delete)) },
            text = { Text(stringResource(R.string.delete_server_named, sourceToDelete.name)) },
            dismissButton = {
                TextButton(onClick = { pendingDeleteSource = null }) {
                    Text(stringResource(R.string.cancel))
                }
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        onUpdateSources(sources.filter { it.id != sourceToDelete.id })
                        pendingDeleteSource = null
                    },
                ) {
                    Text(
                        text = stringResource(R.string.delete),
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            },
        )
    }
}

@Composable
private fun SourceEditorFields(
    name: String,
    url: String,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        OutlinedTextField(
            value = name,
            onValueChange = onNameChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.danmaku_field_name)) },
            placeholder = { Text(stringResource(R.string.danmaku_name_placeholder)) },
            singleLine = true,
        )
        OutlinedTextField(
            value = url,
            onValueChange = onUrlChange,
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.danmaku_field_url)) },
            placeholder = { Text(stringResource(R.string.danmaku_url_placeholder)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
        )
    }
}

@Composable
private fun SourceRow(
    source: DanmakuSource,
    onToggleEnabled: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
) {
    val isCustom = source.type == DanmakuSourceType.CUSTOM
    Surface(
        onClick = { if (isCustom) onEdit() else onToggleEnabled() },
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.mediaFloatingContent,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = source.name,
                            fontWeight = FontWeight.SemiBold,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f, fill = false),
                        )
                        Text(
                            text = stringResource(
                                if (isCustom) R.string.danmaku_source_custom else R.string.danmaku_source_builtin,
                            ),
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Text(
                        text = source.baseUrl,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                NextSwitch(
                    checked = source.enabled,
                    onCheckedChange = { onToggleEnabled() },
                )
            }
            if (isCustom) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onEdit,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            imageVector = NextIcons.Edit,
                            contentDescription = stringResource(R.string.edit),
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(44.dp),
                    ) {
                        Icon(
                            imageVector = NextIcons.Delete,
                            contentDescription = stringResource(R.string.delete),
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
            }
        }
    }
}
