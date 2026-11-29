package com.fluxplayer.app.settings.screens.webdav

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledTonalButton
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
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.model.WebDavServer
import com.fluxplayer.app.core.ui.R
import com.fluxplayer.app.core.ui.components.CancelButton
import com.fluxplayer.app.core.ui.components.ClickablePreferenceItem
import com.fluxplayer.app.core.ui.components.FluxSettingsScaffold
import com.fluxplayer.app.core.ui.components.ListSectionTitle
import com.fluxplayer.app.core.ui.components.MediaGroupSpacer as HorizontalDivider
import com.fluxplayer.app.core.ui.components.MediaIconBadge
import com.fluxplayer.app.core.ui.components.MediaLoadingIndicator
import com.fluxplayer.app.core.ui.components.MediaTextField as OutlinedTextField
import com.fluxplayer.app.core.ui.components.NextDialog
import com.fluxplayer.app.core.ui.components.NextSwitch
import com.fluxplayer.app.core.ui.designsystem.NextIcons
import com.fluxplayer.app.core.ui.theme.ContinuousDialog
import com.fluxplayer.app.core.ui.theme.continuousSegmentedShape

@Composable
fun WebDavSettingsScreen(
    onNavigateUp: () -> Unit,
    viewModel: WebDavSettingsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsStateWithLifecycle()

    WebDavSettingsContent(
        uiState = uiState,
        onNavigateUp = onNavigateUp,
        onAddClick = viewModel::showAddDialog,
        onEditClick = viewModel::showEditDialog,
        onDeleteClick = viewModel::showDeleteConfirmation,
        onSetActive = viewModel::toggleServerActive,
    )

    // Add dialog
    if (uiState.showAddDialog) {
        ServerEditDialog(
            title = stringResource(R.string.add_webdav_server),
            server = uiState.editingServer,
            onNameChange = viewModel::updateEditingName,
            onUrlChange = viewModel::updateEditingUrl,
            onUsernameChange = viewModel::updateEditingUsername,
            onPasswordChange = viewModel::updateEditingPassword,
            onSave = viewModel::saveServer,
            onDismiss = viewModel::dismissDialog,
            onTest = viewModel::testConnection,
            isTesting = uiState.testingServer,
            testResult = uiState.testResult,
        )
    }

    // Edit dialog
    uiState.showEditDialog?.let {
        ServerEditDialog(
            title = stringResource(R.string.edit_webdav_server),
            server = uiState.editingServer,
            onNameChange = viewModel::updateEditingName,
            onUrlChange = viewModel::updateEditingUrl,
            onUsernameChange = viewModel::updateEditingUsername,
            onPasswordChange = viewModel::updateEditingPassword,
            onSave = viewModel::saveServer,
            onDismiss = viewModel::dismissDialog,
            onTest = viewModel::testConnection,
            isTesting = uiState.testingServer,
            testResult = uiState.testResult,
        )
    }

    // Delete confirmation
    uiState.showDeleteConfirmation?.let { server ->
        NextDialog(
            onDismissRequest = viewModel::dismissDialog,
            title = {
                Text(
                    text = stringResource(R.string.delete_server),
                    modifier = Modifier.fillMaxWidth(),
                )
            },
            confirmButton = {
                TextButton(
                    onClick = { viewModel.deleteServer(server) },
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) {
                    Text(text = stringResource(R.string.delete))
                }
            },
            dismissButton = { CancelButton(onClick = viewModel::dismissDialog) },
            content = {
                Text(
                    text = stringResource(R.string.delete_server_named, server.name),
                    style = MaterialTheme.typography.bodyMedium,
                )
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun WebDavSettingsContent(
    uiState: WebDavSettingsUiState,
    onNavigateUp: () -> Unit,
    onAddClick: () -> Unit,
    onEditClick: (WebDavServer) -> Unit,
    onDeleteClick: (WebDavServer) -> Unit,
    onSetActive: (String) -> Unit,
) {
    FluxSettingsScaffold(
        title = "WebDAV",
        onNavigateUp = onNavigateUp,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(state = rememberScrollState())
                .padding(innerPadding)
                .padding(horizontal = 16.dp),
        ) {
            ListSectionTitle(text = stringResource(R.string.server_list))

            if (uiState.servers.isEmpty()) {
                Surface(
                    shape = ContinuousDialog,
                    color = MaterialTheme.colorScheme.surfaceBright,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 24.dp, vertical = 28.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                        verticalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        MediaIconBadge(NextIcons.Dns, modifier = Modifier.size(48.dp))
                        Text(
                            text = stringResource(R.string.no_servers_hint),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            } else {
                Column {
                    uiState.servers.forEachIndexed { index, server ->
                        ServerCard(
                            server = server,
                            isActive = server.id in uiState.activeServerIds,
                            onActivate = { onSetActive(server.id) },
                            onEdit = { onEditClick(server) },
                            onDelete = { onDeleteClick(server) },
                            isFirstItem = index == 0,
                            isLastItem = index == uiState.servers.lastIndex,
                        )
                        if (index < uiState.servers.lastIndex) {
                            HorizontalDivider()
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(16.dp))

            ClickablePreferenceItem(
                title = stringResource(R.string.add_server),
                description = stringResource(R.string.add_webdav_server),
                icon = NextIcons.Add,
                onClick = onAddClick,
                isFirstItem = true,
                isLastItem = true,
            )

            Spacer(modifier = Modifier.height(32.dp))
        }
    }
}

@Composable
private fun ServerCard(
    server: WebDavServer,
    isActive: Boolean,
    onActivate: () -> Unit,
    onEdit: () -> Unit,
    onDelete: () -> Unit,
    isFirstItem: Boolean,
    isLastItem: Boolean,
) {
    Surface(
        onClick = onEdit,
        color = MaterialTheme.colorScheme.surfaceBright,
        shape = continuousSegmentedShape(isFirst = isFirstItem, isLast = isLastItem),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            MediaIconBadge(NextIcons.Dns, enabled = isActive)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    text = server.name,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = if (isActive) FontWeight.SemiBold else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = server.url,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                IconButton(
                    onClick = onEdit,
                    modifier = Modifier.size(36.dp),
                ) {
                    Icon(
                        imageVector = NextIcons.Edit,
                        contentDescription = stringResource(R.string.edit),
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                if (!isActive) {
                    IconButton(
                        onClick = onDelete,
                        modifier = Modifier.size(36.dp),
                    ) {
                        Icon(
                            imageVector = NextIcons.Delete,
                            contentDescription = stringResource(R.string.delete),
                            modifier = Modifier.size(20.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
                Spacer(modifier = Modifier.width(4.dp))
                NextSwitch(
                    checked = isActive,
                    onCheckedChange = { onActivate() },
                )
            }
        }
    }
}

@Composable
internal fun ServerEditDialog(
    title: String,
    server: WebDavServer,
    onNameChange: (String) -> Unit,
    onUrlChange: (String) -> Unit,
    onUsernameChange: (String) -> Unit,
    onPasswordChange: (String) -> Unit,
    onSave: () -> Unit,
    onDismiss: () -> Unit,
    onTest: () -> Unit,
    isTesting: Boolean,
    testResult: String?,
) {
    val maximumFormHeight = LocalConfiguration.current.screenHeightDp.dp * 0.6f
    var passwordVisible by remember { mutableStateOf(false) }

    NextDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        content = {
            Column(
                modifier = Modifier
                    .heightIn(max = maximumFormHeight)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedTextField(
                    value = server.name,
                    onValueChange = onNameChange,
                    label = { Text(stringResource(R.string.webdav_field_name)) },
                    placeholder = { Text(stringResource(R.string.webdav_name_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = server.url,
                    onValueChange = onUrlChange,
                    label = { Text(stringResource(R.string.server_url)) },
                    placeholder = { Text(stringResource(R.string.webdav_url_placeholder)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = server.username,
                    onValueChange = onUsernameChange,
                    label = { Text(stringResource(R.string.webdav_field_username)) },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = server.password,
                    onValueChange = onPasswordChange,
                    label = { Text(stringResource(R.string.webdav_field_password)) },
                    singleLine = true,
                    visualTransformation = if (passwordVisible) VisualTransformation.None else PasswordVisualTransformation(),
                    trailingIcon = {
                        IconButton(onClick = { passwordVisible = !passwordVisible }) {
                            Icon(
                                imageVector = if (passwordVisible) NextIcons.VisibilityOff else NextIcons.Visibility,
                                contentDescription = stringResource(
                                    if (passwordVisible) R.string.webdav_hide_password else R.string.webdav_show_password,
                                ),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                )

                // 测试连接按钮与状态反馈
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilledTonalButton(
                        onClick = onTest,
                        enabled = !isTesting && server.url.isNotBlank(),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        if (isTesting) {
                            MediaLoadingIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(stringResource(R.string.test_connection))
                    }
                    testResult?.let { result ->
                        val isOk = result == "ok"
                        Surface(
                            shape = RoundedCornerShape(12.dp),
                            color = if (isOk) {
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.6f)
                            } else {
                                MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.7f)
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                text = if (isOk) {
                                    stringResource(R.string.webdav_connection_ok)
                                } else {
                                    stringResource(R.string.webdav_connection_failed, result)
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (isOk) {
                                    MaterialTheme.colorScheme.onPrimaryContainer
                                } else {
                                    MaterialTheme.colorScheme.onErrorContainer
                                },
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = server.name.isNotBlank() && server.url.isNotBlank(),
                onClick = onSave,
                shape = RoundedCornerShape(14.dp),
            ) {
                Text(text = stringResource(R.string.save))
            }
        },
        dismissButton = { CancelButton(onClick = onDismiss) },
    )
}
