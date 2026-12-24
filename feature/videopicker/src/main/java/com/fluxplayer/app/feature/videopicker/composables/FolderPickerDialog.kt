package com.fluxplayer.app.feature.videopicker.composables

import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.model.WebDavResource

/** 在个人盘样式的目录中选择移动、复制目标。 */
@Composable
fun FolderPickerDialog(
    action: String,
    folders: List<WebDavResource>,
    isLoading: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (targetFolderId: String) -> Unit,
    onNavigateToFolder: (folderId: String) -> Unit,
    onCreateFolder: (parentFolderId: String, name: String) -> Unit,
) {
    var showCreateDialog by remember { mutableStateOf(false) }

    var path by remember { mutableStateOf(listOf("" to "根目录")) }
    val current = path.last().first
    val moving = action == "move"
    LaunchedEffect(Unit) { onNavigateToFolder("") }

    CloudDirectoryDialog(
        title = if (moving) "移动到" else "复制到",
        resources = if (isLoading) emptyList() else folders,
        path = path,
        busy = isLoading,
        message = "",
        onNavigate = { next ->
            path = next
            onNavigateToFolder(next.last().first)
        },
        onClose = onDismiss,
        onStop = onDismiss,
        bottomBar = {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(enabled = !isLoading, onClick = { showCreateDialog = true }) {
                    Icon(Icons.Default.Add, null, Modifier.size(18.dp))
                    Text("新建文件夹")
                }
                Spacer(Modifier.width(12.dp))
                Button(enabled = !isLoading, modifier = Modifier.weight(1f), onClick = { onConfirm(current) }) {
                    Text(if (moving) "移动到此处" else "复制到此处")
                }
            }
        },
    )
    if (showCreateDialog) {
        CreateFolderDialog(
            onDismiss = { showCreateDialog = false },
            onCreate = { name ->
                onCreateFolder(current, name)
                showCreateDialog = false
            },
        )
    }
}

/**
 * 新建文件夹对话框
 */
@Composable
fun CreateFolderDialog(
    onDismiss: () -> Unit,
    onCreate: (String) -> Unit,
) {
    var folderName by remember { mutableStateOf("") }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("新建文件夹") },
        text = {
            OutlinedTextField(
                value = folderName,
                onValueChange = { folderName = it },
                label = { Text("文件夹名称") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            TextButton(
                onClick = {
                    if (folderName.isNotBlank()) {
                        onCreate(folderName.trim())
                    }
                },
                enabled = folderName.isNotBlank(),
            ) {
                Text("创建")
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("取消")
            }
        },
    )
}
