package com.fluxplayer.app.core.mcp

import java.net.InetAddress

/** 局域网权限实时生效，本机和 USB 转发不受其影响。 */
class McpNetworkAccess {
    @Volatile
    var lanEnabled: Boolean = false

    fun allows(remoteAddress: String): Boolean = remoteAddress.isNotBlank() && (
        lanEnabled || runCatching {
            InetAddress.getByName(remoteAddress).isLoopbackAddress
        }.getOrDefault(false)
        )
}
