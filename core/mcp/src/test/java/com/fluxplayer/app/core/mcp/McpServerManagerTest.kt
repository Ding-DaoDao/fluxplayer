package com.fluxplayer.app.core.mcp

import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpServerManagerTest {
    @Test
    fun changingLanWhileStoppedDoesNotStartServiceAndStopPreservesChoice() = runBlocking {
        try {
            McpServerManager.setLanEnabled(true)
            assertFalse(McpServerManager.state.value.running)
            assertTrue(McpServerManager.state.value.lan)
            McpServerManager.stop()
            assertFalse(McpServerManager.state.value.running)
            assertTrue(McpServerManager.state.value.lan)
            McpServerManager.setLanEnabled(false)
            assertFalse(McpServerManager.state.value.running)
            assertFalse(McpServerManager.state.value.lan)
        } finally {
            McpServerManager.setLanEnabled(false)
        }
    }
}
