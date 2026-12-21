package com.wbbridge.app.server

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/** 本地端点监听的端口；客户端配置里也写这个。 */
const val SERVER_PORT = 8765

/** 客户端 baseUrl 的固定形式。 */
val SERVER_BASE_URL = "http://127.0.0.1:$SERVER_PORT/v1"

/**
 * 服务状态。Service 写，界面读；同一进程内直接观察。
 *
 * 状态放在进程级对象里而不是通过 Binder 传：只有一个服务、一个界面，
 * 多一层 IPC 只会多一处可能不一致的地方。
 */
object ServerStatus {

    var running by mutableStateOf(false)
        internal set

    var port by mutableStateOf(SERVER_PORT)
        internal set

    var lastError by mutableStateOf<String?>(null)
        internal set

    var requests by mutableStateOf(0)
        private set

    private val lock = Any()

    fun markRunning(port: Int) {
        this.port = port
        lastError = null
        running = true
    }

    fun markStopped(error: String? = null) {
        running = false
        lastError = error
    }

    fun bump() {
        synchronized(lock) { requests += 1 }
    }

    fun clearRequests() {
        synchronized(lock) { requests = 0 }
    }
}
