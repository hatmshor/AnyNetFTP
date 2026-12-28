package com.anynetftp.app.installer

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

sealed class InstallEvent {
    data object Idle : InstallEvent()
    data class Progress(val message: String) : InstallEvent()
    data class Success(val packageName: String?) : InstallEvent()
    data class Failure(val statusCode: Int, val rawMessage: String?) : InstallEvent()
}

object InstallStatusBus {
    private val _events = MutableStateFlow<InstallEvent>(InstallEvent.Idle)
    val events: StateFlow<InstallEvent> = _events.asStateFlow()

    fun emit(event: InstallEvent) {
        _events.value = event
    }

    fun reset() {
        _events.value = InstallEvent.Idle
    }
}
