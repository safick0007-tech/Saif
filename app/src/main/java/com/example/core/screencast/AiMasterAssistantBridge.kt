package com.example.core.screencast

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean

data class LiveTranscriptLogEvent(
    val isUser: Boolean,
    val text: String,
    val actionSummary: String = ""
)

data class AiMasterUiState(
    val isLiveActive: Boolean = false,
    val isConnecting: Boolean = false,
    val isMicMuted: Boolean = false,
    val isSpeakerMuted: Boolean = false,
    val isScreenSharing: Boolean = true,
    val isCaptionsEnabled: Boolean = true,
    val isOverlayExpanded: Boolean = true,
    val isListening: Boolean = false,
    val isJarvisSpeaking: Boolean = false,
    val isExecutingAction: Boolean = false,
    val safetyShieldPaused: Boolean = false,
    val safetyShieldReason: String = "",
    val currentForegroundPackage: String = "",
    val framesSharedCount: Int = 0,
    val sessionStartedAtMs: Long = 0L,
    val liveStatusText: String = "Live with JARVIS বন্ধ আছে",
    val lastUserSpeech: String = "",
    val lastJarvisReply: String = "",
    val lastActionExecuted: String = "",
    val voiceLevel: Float = 0f,
    val errorMessage: String? = null
)

/**
 * Thread-safe real-time bridge between `LiveWithJarvisService` (Live Notification + Gemini Live
 * Audio + Direct Accessibility Screen Sharing), `GeminiLiveFloatingOverlay`, `JarvisViewModel`,
 * and `VoiceEngine`.
 */
object AiMasterAssistantBridge {

    private val _state = MutableStateFlow(AiMasterUiState())
    val state: StateFlow<AiMasterUiState> = _state.asStateFlow()

    private val _transcriptLogs = MutableSharedFlow<LiveTranscriptLogEvent>(extraBufferCapacity = 16)
    val transcriptLogs: SharedFlow<LiveTranscriptLogEvent> = _transcriptLogs.asSharedFlow()

    private val viewModelAttached = AtomicBoolean(false)

    fun setViewModelAttached(attached: Boolean) {
        viewModelAttached.set(attached)
    }

    fun isViewModelAttached(): Boolean = viewModelAttached.get()

    fun emitTranscriptLog(isUser: Boolean, text: String, actionSummary: String = "") {
        val clean = text.trim()
        if (clean.isBlank() && actionSummary.isBlank()) return
        _transcriptLogs.tryEmit(
            LiveTranscriptLogEvent(
                isUser = isUser,
                text = clean,
                actionSummary = actionSummary.trim()
            )
        )
    }

    fun setOverlayExpanded(expanded: Boolean) {
        _state.update { cur ->
            if (!cur.isLiveActive && !cur.isConnecting) return@update cur
            cur.copy(isOverlayExpanded = expanded)
        }
    }

    fun toggleCaptions() {
        _state.update { cur ->
            if (!cur.isLiveActive && !cur.isConnecting) return@update cur
            cur.copy(isCaptionsEnabled = !cur.isCaptionsEnabled)
        }
    }

    fun setJarvisSpeaking(speaking: Boolean, replyText: String? = null) {
        _state.update { cur ->
            if (!cur.isLiveActive && !cur.isConnecting) {
                return@update if (cur.isJarvisSpeaking) cur.copy(isJarvisSpeaking = false) else cur
            }
            cur.copy(
                isJarvisSpeaking = speaking,
                lastJarvisReply = replyText?.takeIf { it.isNotBlank() } ?: cur.lastJarvisReply,
                liveStatusText = when {
                    speaking -> "🔊 JARVIS কথা বলছে..."
                    cur.isExecutingAction -> "⚡ কাজ সম্পন্ন করছে..."
                    cur.isMicMuted -> "🔇 মাইক মিউট আছে"
                    cur.safetyShieldPaused -> "🛡️ সেফটি শিল্ড: স্ক্রিন গোপন আছে"
                    cur.isScreenSharing -> "🎙️ মাইক ও স্ক্রিন শেয়ারিং লাইভ"
                    else -> "🎙️ মাইক লাইভ (স্ক্রিন শেয়ার বন্ধ)"
                }
            )
        }
    }

    fun setExecutingAction(executing: Boolean, actionSummary: String? = null) {
        _state.update { cur ->
            if (!cur.isLiveActive && !cur.isConnecting) return@update cur
            cur.copy(
                isExecutingAction = executing,
                lastActionExecuted = actionSummary?.takeIf { it.isNotBlank() } ?: cur.lastActionExecuted,
                liveStatusText = when {
                    executing && !actionSummary.isNullOrBlank() -> "⚡ $actionSummary"
                    executing -> "⚡ AI Master কাজ করছে..."
                    cur.isMicMuted -> "🔇 মাইক মিউট আছে"
                    cur.isScreenSharing -> "🎙️ মাইক ও স্ক্রিন শেয়ারিং লাইভ"
                    else -> "🎙️ মাইক লাইভ (স্ক্রিন শেয়ার বন্ধ)"
                }
            )
        }
    }

    fun updateState(transform: (AiMasterUiState) -> AiMasterUiState) {
        _state.update(transform)
    }

    fun resetStopped(errorMessage: String? = null) {
        _state.value = AiMasterUiState(
            isLiveActive = false,
            isConnecting = false,
            liveStatusText = if (errorMessage.isNullOrBlank()) "Live with JARVIS বন্ধ আছে" else errorMessage,
            errorMessage = errorMessage
        )
    }
}
