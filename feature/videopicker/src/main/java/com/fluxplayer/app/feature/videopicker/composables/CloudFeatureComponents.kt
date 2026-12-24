package com.fluxplayer.app.feature.videopicker.composables

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.fluxplayer.app.core.ui.components.NextDialog

enum class CloudFeatureAction(val label: String) {
    Search("搜索网盘"),
    Upload("上传文件"),
    Create("创建分享"),
    Import("打开分享链接"),
    Spaces("家庭空间"),
    Account("账号容量"),
    Playback("播放设置"),
}

@Composable
internal fun CloudFeatureForm(
    title: String,
    onDismiss: () -> Unit,
    confirmLabel: String,
    onConfirm: () -> Unit,
    confirmEnabled: Boolean = true,
    dismissLabel: String = "取消",
    content: @Composable ColumnScope.() -> Unit,
) {
    NextDialog(
        title = { Text(title) },
        onDismissRequest = onDismiss,
        content = {
            Column(
                Modifier.fillMaxWidth().heightIn(max = 460.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp),
                content = content,
            )
        },
        confirmButton = { Button(onClick = onConfirm, enabled = confirmEnabled) { Text(confirmLabel) } },
        dismissButton = { if (confirmLabel != "完成") TextButton(onClick = onDismiss) { Text(dismissLabel) } },
    )
}
