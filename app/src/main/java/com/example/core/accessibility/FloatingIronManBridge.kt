package com.example.core.accessibility

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

enum class IronManOrbAnimMode {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING
}

data class IronManOrbVisualState(
    val mode: IronManOrbAnimMode = IronManOrbAnimMode.IDLE,
    /** Normalized 0f..1f live voice/mic/TTS amplitude driving eye flicker & jaw/lip sync. */
    val voiceLevel: Float = 0f,
    val statusText: String = "",
    val isCommandSheetOpen: Boolean = false
)

data class FloatingCommandSubmission(
    val text: String,
    val fromVoice: Boolean,
    val submittedAtMs: Long = System.currentTimeMillis()
)

/**
 * Real-time bridge connecting:
 * - Floating Animated Iron Man Orb (rendered in JarvisAccessibilityService)
 * - 1-Tap Silent Foreground Mini Command Sheet (FloatingJarvisCommandActivity)
 * - JarvisViewModel & VoiceEngine (live TTS lip-sync & command execution on external apps)
 */
object FloatingIronManBridge {

    private val _visualState = MutableStateFlow(IronManOrbVisualState())
    val visualState: StateFlow<IronManOrbVisualState> = _visualState.asStateFlow()

    private val _submittedCommands = MutableSharedFlow<FloatingCommandSubmission>(extraBufferCapacity = 4)
    val submittedCommands: SharedFlow<FloatingCommandSubmission> = _submittedCommands.asSharedFlow()

    fun updateVisual(
        mode: IronManOrbAnimMode? = null,
        voiceLevel: Float? = null,
        statusText: String? = null,
        isCommandSheetOpen: Boolean? = null
    ) {
        _visualState.update { cur ->
            cur.copy(
                mode = mode ?: cur.mode,
                voiceLevel = voiceLevel?.coerceIn(0f, 1f) ?: cur.voiceLevel,
                statusText = statusText ?: cur.statusText,
                isCommandSheetOpen = isCommandSheetOpen ?: cur.isCommandSheetOpen
            )
        }
    }

    fun setVoiceActivity(mode: IronManOrbAnimMode, voiceLevel: Float) {
        _visualState.update { cur ->
            // Do not let background idle updates override an open foreground command sheet listening state
            if (cur.isCommandSheetOpen && mode == IronManOrbAnimMode.IDLE) {
                cur
            } else {
                cur.copy(
                    mode = mode,
                    voiceLevel = voiceLevel.coerceIn(0f, 1f)
                )
            }
        }
    }

    fun submitCommand(text: String, fromVoice: Boolean) {
        val clean = text.trim()
        if (clean.isEmpty()) return
        _submittedCommands.tryEmit(
            FloatingCommandSubmission(
                text = clean,
                fromVoice = fromVoice
            )
        )
    }

    fun resetToIdle() {
        _visualState.value = IronManOrbVisualState()
    }
}
