package com.fluxplayer.app.settings.screens.webdav

import com.fluxplayer.app.core.data.repository.WebDavRepository
import com.fluxplayer.app.core.model.WebDavResource
import com.fluxplayer.app.core.model.WebDavServer
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class WebDavSettingsViewModelTest {
    private val dispatcher = StandardTestDispatcher()
    private val server = WebDavServer("a", "A", "https://a.test", "user", "password")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun lateResultCannotCrossDialogSessions() = runTest(dispatcher) {
        val repository = TestRepository()
        val model = WebDavSettingsViewModel(repository)
        model.showEditDialog(server)
        model.testConnection()
        runCurrent()
        model.dismissDialog()
        model.showEditDialog(server.copy(id = "b", url = "https://b.test"))
        repository.result.complete(Result.success(true))
        runCurrent()
        assertNull(model.uiState.value.testResult)
        assertFalse(model.uiState.value.testingServer)
    }

    @Test
    fun parameterEditInvalidatesInFlightAndCompletedTests() = runTest(dispatcher) {
        val repository = TestRepository()
        val model = WebDavSettingsViewModel(repository)
        model.showEditDialog(server)
        model.testConnection()
        runCurrent()
        model.updateEditingPassword("changed")
        repository.result.complete(Result.success(true))
        runCurrent()
        assertNull(model.uiState.value.testResult)
        model.testConnection()
        runCurrent()
        assertEquals("ok", model.uiState.value.testResult)
        model.updateEditingUrl("https://new.test")
        assertNull(model.uiState.value.testResult)
        assertFalse(model.uiState.value.testingServer)
    }

    @Test
    fun addingServerUsesCapturedDialogModeAfterDismissal() = runTest(dispatcher) {
        val repository = TestRepository()
        val model = WebDavSettingsViewModel(repository)
        model.showAddDialog()
        model.updateEditingName("New")
        model.updateEditingUrl("https://new.test")
        model.saveServer()
        runCurrent()
        assertEquals(1, repository.added)
    }

    private class TestRepository : WebDavRepository {
        override val servers = flowOf(emptyList<WebDavServer>())
        override val activeServers = flowOf(emptyList<WebDavServer>())
        val result = CompletableDeferred<Result<Boolean>>()
        var added = 0
        override suspend fun testConnection(baseUrl: String, username: String, password: String): Result<Boolean> =
            withContext(NonCancellable) { result.await() }
        override suspend fun addServer(server: WebDavServer) {
            added++
        }
        override suspend fun updateServer(server: WebDavServer) = Unit
        override suspend fun deleteServer(id: String) = Unit
        override suspend fun toggleActive(id: String) = Unit
        override suspend fun listDirectory(baseUrl: String, path: String, authHeader: String): Result<List<WebDavResource>> = error("未使用")
        override suspend fun createFolder(baseUrl: String, path: String, authHeader: String): Result<Unit> = error("未使用")
        override suspend fun delete(baseUrl: String, path: String, authHeader: String): Result<Unit> = error("未使用")
        override suspend fun move(baseUrl: String, sourcePath: String, destinationPath: String, authHeader: String): Result<Unit> = error("未使用")
        override suspend fun copy(baseUrl: String, sourcePath: String, destinationPath: String, authHeader: String): Result<Unit> = error("未使用")
        override suspend fun uploadFile(baseUrl: String, path: String, authHeader: String, data: ByteArray): Result<Unit> = error("未使用")
        override suspend fun downloadFile(baseUrl: String, path: String, authHeader: String): Result<ByteArray> = error("未使用")
    }
}
