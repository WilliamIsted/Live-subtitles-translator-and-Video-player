package com.example.overlay

import com.example.core.AiTranslationState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class OverlayRuntimeStatus(
    val isServiceRunning: Boolean = false,
    val isCapturingScreen: Boolean = false,
    val isPaused: Boolean = false,
    val lastDetectedLanguage: String = "",
    val framesScanned: Int = 0,
    val lastError: String? = null,
)

/**
 * Shared singleton bridge keeping the system-wide floating overlay service
 * synchronized with the Jetpack Compose UI in real time.
 */
object OverlayStateBridge {
    private val _status = MutableStateFlow(OverlayRuntimeStatus())
    val status: StateFlow<OverlayRuntimeStatus> = _status.asStateFlow()

    private val _overlayTranslation = MutableStateFlow<AiTranslationState>(AiTranslationState.Idle)
    val overlayTranslation: StateFlow<AiTranslationState> = _overlayTranslation.asStateFlow()

    fun updateStatus(transform: (OverlayRuntimeStatus) -> OverlayRuntimeStatus) {
        _status.value = transform(_status.value)
    }

    fun updateTranslation(state: AiTranslationState) {
        _overlayTranslation.value = state
    }

    fun resetServiceState() {
        _status.value = OverlayRuntimeStatus()
        _overlayTranslation.value = AiTranslationState.Idle
    }
}
