package com.fluxplayer.app.settings.screens.webdav

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.fluxplayer.app.core.data.repository.WebDavRepository
import com.fluxplayer.app.core.model.WebDavServer
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class WebDavSettingsUiState(
    val servers: List<WebDavServer> = emptyList(),
    val activeServerIds: Set<String> = emptySet(),
    val showAddDialog: Boolean = false,
    val showEditDialog: WebDavServer? = null,
    val showDeleteConfirmation: WebDavServer? = null,
    val testingServer: Boolean = false,
    val testResult: String? = null,
    val editingServer: WebDavServer = WebDavServer(name = "", url = "", username = "", password = ""),
)

@HiltViewModel
class WebDavSettingsViewModel @Inject constructor(
    private val webDavRepository: WebDavRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(WebDavSettingsUiState())
    val uiState: StateFlow<WebDavSettingsUiState> = _uiState.asStateFlow()

    private var connectionTest: Job? = null
    private var connectionRevision = 0L

    private fun invalidateConnectionTest() {
        connectionRevision++
        connectionTest?.cancel()
        connectionTest = null
        _uiState.update { it.copy(testingServer = false, testResult = null) }
    }

    init {
        viewModelScope.launch {
            webDavRepository.servers.collect { servers ->
                _uiState.update {
                    it.copy(servers = servers)
                }
            }
        }
        viewModelScope.launch {
            webDavRepository.activeServers.collect { active ->
                _uiState.update {
                    it.copy(activeServerIds = active.map { it.id }.toSet())
                }
            }
        }
    }

    fun showAddDialog() {
        invalidateConnectionTest()
        _uiState.update {
            it.copy(
                showAddDialog = true,
                editingServer = WebDavServer(name = "", url = "", username = "", password = ""),
                testResult = null,
            )
        }
    }

    fun showEditDialog(server: WebDavServer) {
        invalidateConnectionTest()
        _uiState.update {
            it.copy(
                showEditDialog = server,
                editingServer = server,
                testResult = null,
            )
        }
    }

    fun dismissDialog() {
        invalidateConnectionTest()
        _uiState.update {
            it.copy(
                showAddDialog = false,
                showEditDialog = null,
                showDeleteConfirmation = null,
                testResult = null,
            )
        }
    }

    fun updateEditingName(name: String) {
        _uiState.update {
            it.copy(editingServer = it.editingServer.copy(name = name))
        }
    }

    fun updateEditingUrl(url: String) {
        invalidateConnectionTest()
        _uiState.update {
            it.copy(editingServer = it.editingServer.copy(url = url))
        }
    }

    fun updateEditingUsername(username: String) {
        invalidateConnectionTest()
        _uiState.update {
            it.copy(editingServer = it.editingServer.copy(username = username))
        }
    }

    fun updateEditingPassword(password: String) {
        invalidateConnectionTest()
        _uiState.update {
            it.copy(editingServer = it.editingServer.copy(password = password))
        }
    }

    fun saveServer() {
        val server = _uiState.value.editingServer
        if (server.name.isBlank() || server.url.isBlank()) return

        val adding = _uiState.value.showAddDialog
        viewModelScope.launch {
            if (adding) {
                webDavRepository.addServer(
                    server.copy(
                        id = java.util.UUID.randomUUID().toString(),
                    ),
                )
            } else {
                webDavRepository.updateServer(server)
            }
        }
        dismissDialog()
    }

    fun deleteServer(server: WebDavServer) {
        viewModelScope.launch {
            webDavRepository.deleteServer(server.id)
        }
        dismissDialog()
    }

    fun toggleServerActive(id: String) {
        viewModelScope.launch {
            webDavRepository.toggleActive(id)
        }
    }

    fun testConnection() {
        val server = _uiState.value.editingServer
        if (server.url.isBlank()) return
        invalidateConnectionTest()
        val revision = connectionRevision
        _uiState.update { it.copy(testingServer = true, testResult = null) }
        connectionTest = viewModelScope.launch {
            try {
                val result = webDavRepository.testConnection(server.url, server.username, server.password)
                publishTestResult(revision, server, if (result.isSuccess) "ok" else result.exceptionOrNull()?.message ?: "失败")
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (error: Exception) {
                publishTestResult(revision, server, error.message ?: "失败")
            } finally {
                if (revision == connectionRevision) {
                    _uiState.update { it.copy(testingServer = false) }
                }
            }
        }
    }

    /** 即使底层请求未及时响应取消，也只向原编辑会话及原连接参数回填。 */
    private fun publishTestResult(revision: Long, tested: WebDavServer, message: String) {
        _uiState.update { state ->
            val current = state.editingServer
            if (revision == connectionRevision && (state.showAddDialog || state.showEditDialog != null) &&
                current.url == tested.url && current.username == tested.username && current.password == tested.password
            ) {
                state.copy(testResult = message)
            } else {
                state
            }
        }
    }

    fun showDeleteConfirmation(server: WebDavServer) {
        _uiState.update { it.copy(showDeleteConfirmation = server) }
    }
}
