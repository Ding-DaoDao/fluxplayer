package com.fluxplayer.app.core.mcp

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class McpNetworkAccessTest {
    @Test
    fun localConnectionsRemainAvailableWhenLanIsDisabled() {
        val access = McpNetworkAccess()
        assertTrue(access.allows("127.0.0.1"))
        assertTrue(access.allows("::1"))
        assertTrue(access.allows("::ffff:127.0.0.1"))
        assertFalse(access.allows("192.168.1.20"))
        assertFalse(access.allows("10.209.184.141"))
    }

    @Test
    fun togglingLanChangesRemoteAccessWithoutReplacingPolicy() {
        val access = McpNetworkAccess()
        access.lanEnabled = true
        assertTrue(access.allows("192.168.1.20"))
        access.lanEnabled = false
        assertFalse(access.allows("192.168.1.20"))
        assertTrue(access.allows("127.0.0.1"))
    }
}
