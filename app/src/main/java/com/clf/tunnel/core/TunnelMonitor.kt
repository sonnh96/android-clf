package com.clf.tunnel.core

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class TunnelStatus { STOPPED, STARTING, CONNECTED, RECONNECTING, STOPPING }

data class TunnelState(
    val status: TunnelStatus = TunnelStatus.STOPPED,
    val connections: Int = 0,
    val runningVersion: String? = null,
    val lastError: String? = null,
)

/** Trạng thái và log của tunnel, do service ghi và giao diện đọc. */
class TunnelMonitor {
    private val _state = MutableStateFlow(TunnelState())
    val state: StateFlow<TunnelState> = _state.asStateFlow()

    private val _logs = MutableStateFlow<List<String>>(emptyList())
    val logs: StateFlow<List<String>> = _logs.asStateFlow()

    fun update(transform: (TunnelState) -> TunnelState) = _state.update(transform)

    fun log(line: String) = _logs.update { (it + line).takeLast(MAX_LINES) }

    fun clearLogs() {
        _logs.value = emptyList()
    }

    private companion object {
        const val MAX_LINES = 300
    }
}
