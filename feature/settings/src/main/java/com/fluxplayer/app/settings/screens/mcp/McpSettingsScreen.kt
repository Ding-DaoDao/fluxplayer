package com.fluxplayer.app.settings.screens.mcp

import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.mcp.McpAccessibilityService
import com.fluxplayer.app.core.mcp.McpServerManager
import com.fluxplayer.app.core.ui.components.FluxSettingsScaffold
import kotlinx.coroutines.launch
import org.json.JSONObject

@Composable
fun McpSettingsScreen(onNavigateUp: () -> Unit) {
    val state by McpServerManager.state.collectAsStateWithLifecycle()
    var busy by remember { mutableStateOf(false) }
    var copied by remember(state.running) { mutableStateOf(false) }
    val context = LocalContext.current
    val accessibility by McpAccessibilityService.available.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val clipboard = LocalClipboardManager.current

    FluxSettingsScaffold(title = "MCP 智能体连接", onNavigateUp = onNavigateUp) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (state.running) "连接已开启" else "连接已关闭", style = MaterialTheme.typography.titleMedium)
                    Text("无需密钥。智能体可控制播放、读写文件、修改设置，并通过辅助功能操作 App 的全部页面。")
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("允许局域网连接", Modifier.weight(1f))
                        Switch(checked = state.lan, enabled = !busy, onCheckedChange = { enabled ->
                            scope.launch { McpServerManager.setLanEnabled(enabled) }
                        })
                    }
                    Text(
                        "默认仅本机可连接。开启局域网后，任何能访问此地址的客户端都能操作 App，包括修改设置和删除数据；无需密钥。",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(
                        enabled = !busy,
                        onClick = {
                            busy = true
                            scope.launch {
                                try {
                                    if (state.running) McpServerManager.stop() else McpServerManager.start()
                                } finally {
                                    busy = false
                                }
                            }
                        },
                    ) { Text(if (busy) "处理中…" else if (state.running) "关闭连接" else "开启连接") }
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Text("局域网开关可随时切换，不会开启或关闭 MCP 服务，也不影响本机和 USB 连接。", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (state.running) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text("连接信息", style = MaterialTheme.typography.titleMedium)
                        SelectionContainer {
                            Text(state.urls.joinToString("\n"))
                        }
                        if (state.lan && state.urls.size == 1) {
                            Text("尚未发现局域网 IPv4 地址，请连接 Wi-Fi 后关闭并重新开启连接。")
                        }
                        OutlinedButton(onClick = {
                            val url = state.urls.last()
                            val config = JSONObject().put(
                                "mcpServers",
                                JSONObject().put(
                                    "fluxplayer",
                                    JSONObject().put("type", "http").put("url", url),
                                ),
                            )
                            clipboard.setText(AnnotatedString(config.toString(2)))
                            copied = true
                        }) { Text("复制连接配置示例") }
                        if (copied) Text("连接配置已复制。")
                        Text("传输：Streamable HTTP（JSON 响应）\n协议：2025-03-26 / 2025-06-18 / 2025-11-25\n认证：无")
                        Text("配置字段因智能体客户端而异，请使用支持 Streamable HTTP 地址的客户端。")
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text("完整界面控制", style = MaterialTheme.typography.titleMedium)
                    Text(if (accessibility) "辅助功能已连接，可操作 App 全部页面" else "辅助功能未连接；需手动在系统中开启 Flux Player 智能体界面控制")
                    OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                        Text("打开系统辅助功能设置")
                    }
                    Text("直接播放控制、媒体、历史、设置和文件工具不依赖辅助功能。界面工具用于读取、点击、长按、输入、滚动及滑动，包括页面中的删除、转存和账号操作。")
                }
            }
            Text("使用说明", style = MaterialTheme.typography.titleMedium)
            Text("电脑连接手机时，使用手机的局域网地址，不能使用 127.0.0.1。也可以通过 USB 调试转发本机端口，具体步骤见项目的 MCP 使用说明。")
            Text("连接仅在本次 App 进程运行期间有效，不会随开机或重启自动开启；系统结束进程后需重新开启。无需访问密钥。")
            Text("video 代表视频或本地听书，tingshu 代表书源听书。网盘管理、书源搜索、账号及其他设置可通过界面工具访问。Android 权限仍由系统授权，辅助功能仅操作 Flux Player，不控制其他应用。")
        }
    }
}
