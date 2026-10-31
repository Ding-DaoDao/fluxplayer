package com.fluxplayer.app.feature.videopicker.screens.webdav

/** 即使旧请求不响应取消，也只允许最新服务器和目录的结果更新界面。 */
internal class DirectoryRequestTracker {
    private var generation = 0L

    fun invalidate() {
        generation++
    }

    fun begin(serverId: String, path: String): Ticket {
        invalidate()
        return Ticket(generation, serverId, path)
    }

    fun isCurrent(ticket: Ticket, serverId: String?, path: String?): Boolean =
        ticket.generation == generation && ticket.serverId == serverId && ticket.path == path

    data class Ticket(val generation: Long, val serverId: String, val path: String)
}
