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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.fluxplayer.app.core.mcp.McpAccessibilityService
import com.fluxplayer.app.core.mcp.McpServerManager
import com.fluxplayer.app.core.ui.R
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

    FluxSettingsScaffold(title = stringResource(R.string.mcp_settings_title), onNavigateUp = onNavigateUp) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(if (state.running) stringResource(R.string.mcp_enabled) else stringResource(R.string.mcp_disabled), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.mcp_capabilities))
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.mcp_allow_lan), Modifier.weight(1f))
                        Switch(checked = state.lan, enabled = !busy, onCheckedChange = { enabled ->
                            scope.launch { McpServerManager.setLanEnabled(enabled) }
                        })
                    }
                    Text(
                        stringResource(R.string.mcp_lan_description),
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
                    ) { Text(if (busy) stringResource(R.string.mcp_busy) else if (state.running) stringResource(R.string.mcp_stop) else stringResource(R.string.mcp_start)) }
                    state.error?.let { Text(it, color = MaterialTheme.colorScheme.error) }
                    Text(stringResource(R.string.mcp_lan_toggle_hint), style = MaterialTheme.typography.bodySmall)
                }
            }
            if (state.running) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.mcp_connection_info), style = MaterialTheme.typography.titleMedium)
                        SelectionContainer {
                            Text(state.urls.joinToString("\n"))
                        }
                        if (state.lan && state.urls.size == 1) {
                            Text(stringResource(R.string.mcp_no_lan_address))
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
                        }) { Text(stringResource(R.string.mcp_copy_config)) }
                        if (copied) Text(stringResource(R.string.mcp_config_copied))
                        Text(stringResource(R.string.mcp_protocol_details))
                        Text(stringResource(R.string.mcp_client_hint))
                    }
                }
            }
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(stringResource(R.string.mcp_ui_control), style = MaterialTheme.typography.titleMedium)
                    Text(if (accessibility) stringResource(R.string.mcp_accessibility_ready) else stringResource(R.string.mcp_accessibility_unavailable))
                    OutlinedButton(onClick = { context.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)) }) {
                        Text(stringResource(R.string.mcp_open_accessibility))
                    }
                    Text(stringResource(R.string.mcp_accessibility_hint))
                }
            }
            Text(stringResource(R.string.mcp_instructions), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.mcp_computer_hint))
            Text(stringResource(R.string.mcp_lifetime_hint))
            Text(stringResource(R.string.mcp_targets_hint))
        }
    }
}
