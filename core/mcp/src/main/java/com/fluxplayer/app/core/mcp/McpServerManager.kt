package com.fluxplayer.app.core.mcp

import android.content.Context
import android.content.SharedPreferences
import java.net.Inet4Address
import java.net.NetworkInterface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class McpServerState(
    val running: Boolean = false,
    val lan: Boolean = false,
    val urls: List<String> = emptyList(),
    val error: String? = null,
)

/** 连接只在当前应用进程内有效，无需密钥，不自动开启监听。 */
object McpServerManager {
    const val PORT = 17890
    private val mutex = Mutex()
    private val mutableState = MutableStateFlow(McpServerState())
    val state = mutableState.asStateFlow()
    private var server: McpHttpServer? = null
    private val networkAccess = McpNetworkAccess()
    private var preferences: SharedPreferences? = null
    private var toolExecutorProvider: () -> McpToolExecutor = { McpPlaybackRegistry }
    val toolExecutor: McpToolExecutor
        get() = toolExecutorProvider()

    fun configure(executor: McpToolExecutor, context: Context) {
        configure({ executor }, context)
    }

    fun configure(executorProvider: () -> McpToolExecutor, context: Context) {
        check(server == null) { "请先关闭连接" }
        toolExecutorProvider = executorProvider
        preferences = context.applicationContext.getSharedPreferences("mcp_settings", Context.MODE_PRIVATE)
        networkAccess.lanEnabled = preferences?.getBoolean("allow_lan", false) == true
        mutableState.value = mutableState.value.copy(lan = networkAccess.lanEnabled)
    }

    suspend fun setLanEnabled(enabled: Boolean) = withContext(Dispatchers.IO) {
        mutex.withLock {
            networkAccess.lanEnabled = enabled
            preferences?.edit()?.putBoolean("allow_lan", enabled)?.apply()
            mutableState.value = mutableState.value.copy(
                lan = enabled,
                urls = if (server != null) connectionUrls(enabled) else emptyList(),
            )
        }
    }

    suspend fun start() = withContext(Dispatchers.IO) {
        mutex.withLock {
            if (server != null) return@withLock
            // 始终保留监听，通过真实来源地址控制局域网访问，切换权限不重启服务。
            val candidate = McpHttpServer("0.0.0.0", PORT, toolExecutor, networkAccess)
            try {
                candidate.start(5_000, true)
                server = candidate
                mutableState.value = McpServerState(
                    running = true,
                    lan = networkAccess.lanEnabled,
                    urls = connectionUrls(networkAccess.lanEnabled),
                )
            } catch (_: Exception) {
                candidate.stop()
                mutableState.value = McpServerState(lan = networkAccess.lanEnabled, error = "启动失败，请检查端口 $PORT 是否被占用后重试")
            }
        }
    }

    suspend fun stop() = withContext(Dispatchers.IO) {
        mutex.withLock {
            server?.stop()
            server = null
            mutableState.value = McpServerState(lan = networkAccess.lanEnabled)
        }
    }

    private fun connectionUrls(lan: Boolean): List<String> =
        (listOf("127.0.0.1") + if (lan) lanAddresses() else emptyList()).map { "http://$it:$PORT/mcp" }

    private fun lanAddresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .flatMap { it.inetAddresses.toList() }
            .filterIsInstance<Inet4Address>()
            .filter { it.isSiteLocalAddress }
            .mapNotNull { it.hostAddress }
            .distinct()
    }.getOrDefault(emptyList())
}
