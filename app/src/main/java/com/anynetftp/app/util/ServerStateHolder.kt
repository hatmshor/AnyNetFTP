package com.anynetftp.app.util

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class ServerUiState(
    val isRunning: Boolean = false,
    val ftpRunning: Boolean = false,
    val httpRunning: Boolean = false,
    val ftpPort: Int = 2121,
    val httpPort: Int = 8080,
    val rootPath: String = "",
    val activeConnections: Int = 0,
    val lastError: String? = null,
    val logs: List<String> = emptyList()
)

object ServerStateHolder {
    private const val MAX_LOGS = 40
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.US)

    private val _state = MutableStateFlow(ServerUiState())
    val state: StateFlow<ServerUiState> = _state.asStateFlow()

    @Synchronized
    fun update(transform: (ServerUiState) -> ServerUiState) {
        _state.value = transform(_state.value)
    }

    @Synchronized
    fun addLog(message: String) {
        val timestamp = synchronized(timeFormat) { timeFormat.format(Date()) }
        val entry = "[$timestamp] $message"
        val current = _state.value.logs
        val updated = (listOf(entry) + current).take(MAX_LOGS)
        _state.value = _state.value.copy(logs = updated)
    }

    @Synchronized
    fun clearLogs() {
        _state.value = _state.value.copy(logs = emptyList())
    }
}
