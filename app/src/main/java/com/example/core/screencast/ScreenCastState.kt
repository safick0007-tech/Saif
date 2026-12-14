package com.example.core.screencast

import android.content.Intent
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

data class ScreenCastUiState(
    val isCasting: Boolean = false,
    val isConnecting: Boolean = false,
    val isVoiceListening: Boolean = false,
    val isJarvisSpeaking: Boolean = false,
    val isExecutingAction: Boolean = false,
    val isMuted: Boolean = false,
    val safetyShieldPaused: Boolean = false,
    val safetyShieldReason: String = "",
    val currentForegroundPackage: String = "",
    val currentAppLabel: String = "",
    val liveStatusText: String = "স্ক্রিন শেয়ারিং বন্ধ আছে",
    val activeMicSource: String = "",
    val lastUserSpeech: String = "",
    val lastJarvisReply: String = "",
    val lastActionExecuted: String = "",
    val framesCapturedCount: Int = 0,
    val voiceLevel: Float = 0f,
    val errorMessage: String? = null
)

data class ScreenCastCommandEvent(
    val transcript: String = "",
    val audioPcm16: ByteArray? = null,
    val screenJpeg: ByteArray?,
    val screenWidthPx: Int,
    val screenHeightPx: Int,
    val foregroundPackage: String,
    val capturedAtMs: Long = System.currentTimeMillis()
)

data class PendingProjectionGrant(
    val resultCode: Int,
    val data: Intent
)

/**
 * Thread-safe real-time bridge between:
 * - `ScreenCastForegroundService` (`MediaProjection` + Always-On `Microphone`)
 * - `AiMasterScreenController` (Multimodal Gemini Vision + Accessibility Action Engine)
 * - `JarvisViewModel` & `VoiceEngine` (Two-way Gemini Studio Voice playback + UI state)
 */
object ScreenCastBridge {

    private val _state = MutableStateFlow(ScreenCastUiState())
    val state: StateFlow<ScreenCastUiState> = _state.asStateFlow()

    private val _spokenCommands = MutableSharedFlow<ScreenCastCommandEvent>(extraBufferCapacity = 8)
    val spokenCommands: SharedFlow<ScreenCastCommandEvent> = _spokenCommands.asSharedFlow()

    private val pendingProjectionGrant = AtomicReference<PendingProjectionGrant?>(null)
    private val latestFrameJpeg = AtomicReference<ByteArray?>(null)
    @Volatile
    private var latestFrameCapturedAtMs: Long = 0L
    @Volatile
    private var latestScreenWidthPx: Int = 1080
    @Volatile
    private var latestScreenHeightPx: Int = 2400

    @Volatile
    var jarvisSpeakingSinceMs: Long = 0L
        private set

    @Volatile
    var lastJarvisSpeechEndedAtMs: Long = 0L
        private set

    @Volatile
    var executingActionSinceMs: Long = 0L
        private set

    private val viewModelAttached = AtomicBoolean(false)
    private val immediateFrameRequested = AtomicBoolean(false)
    private val micRestartRequested = AtomicBoolean(false)

    fun storePendingProjectionGrant(resultCode: Int, data: Intent) {
        pendingProjectionGrant.set(PendingProjectionGrant(resultCode, data))
    }

    fun consumePendingProjectionGrant(): PendingProjectionGrant? {
        return pendingProjectionGrant.getAndSet(null)
    }

    fun setViewModelAttached(attached: Boolean) {
        viewModelAttached.set(attached)
    }

    fun isViewModelAttached(): Boolean = viewModelAttached.get()

    fun requestImmediateFrameCapture() {
        immediateFrameRequested.set(true)
    }

    fun consumeImmediateFrameRequest(): Boolean = immediateFrameRequested.getAndSet(false)

    fun requestMicRestart() {
        micRestartRequested.set(true)
    }

    fun consumeMicRestartRequest(): Boolean = micRestartRequested.getAndSet(false)

    fun updateLatestScreenFrame(
        jpeg: ByteArray?,
        screenWidthPx: Int,
        screenHeightPx: Int,
        packageName: String
    ) {
        latestFrameJpeg.set(jpeg)
        latestScreenWidthPx = screenWidthPx.coerceAtLeast(360)
        latestScreenHeightPx = screenHeightPx.coerceAtLeast(640)
        if (jpeg != null) {
            latestFrameCapturedAtMs = System.currentTimeMillis()
        }
        _state.update { cur ->
            cur.copy(
                currentForegroundPackage = packageName.ifBlank { cur.currentForegroundPackage },
                framesCapturedCount = if (jpeg != null) cur.framesCapturedCount + 1 else cur.framesCapturedCount
            )
        }
    }

    fun clearLatestScreenFrame() {
        latestFrameJpeg.set(null)
        latestFrameCapturedAtMs = 0L
    }

    /**
     * Returns the current live screen JPEG.
     * NOTE: On Android, VirtualDisplay only pushes frames when screen pixels change, so a static
     * screen (reading WhatsApp/article/Home) still has the EXACT valid screenshot in `latestFrameJpeg`
     * even 60+ seconds later! Never expire it while casting & Safety Shield is clear.
     */
    fun getLatestScreenFrame(): Triple<ByteArray?, Int, Int> {
        val cur = _state.value
        if (!cur.isCasting || cur.safetyShieldPaused) {
            return Triple(null, latestScreenWidthPx, latestScreenHeightPx)
        }
        val bytes = latestFrameJpeg.get()
        return Triple(bytes?.takeIf { it.isNotEmpty() }, latestScreenWidthPx, latestScreenHeightPx)
    }

    fun emitSpokenCommand(event: ScreenCastCommandEvent) {
        executingActionSinceMs = System.currentTimeMillis()
        _state.update {
            it.copy(
                lastUserSpeech = event.transcript.ifBlank { it.lastUserSpeech },
                isVoiceListening = false,
                isExecutingAction = true,
                liveStatusText = "⚡ AI Master দ্রুত কাজ করছে..."
            )
        }
        _spokenCommands.tryEmit(event)
    }

    fun setJarvisSpeaking(speaking: Boolean, replyText: String? = null) {
        val now = System.currentTimeMillis()
        if (speaking) {
            if (jarvisSpeakingSinceMs == 0L) {
                jarvisSpeakingSinceMs = now
            }
        } else {
            if (jarvisSpeakingSinceMs != 0L || _state.value.isJarvisSpeaking) {
                lastJarvisSpeechEndedAtMs = now
            }
            jarvisSpeakingSinceMs = 0L
        }
        _state.update { cur ->
            if (!cur.isCasting && !cur.isConnecting) {
                return@update if (cur.isJarvisSpeaking) cur.copy(isJarvisSpeaking = false) else cur
            }
            cur.copy(
                isJarvisSpeaking = speaking,
                isVoiceListening = if (speaking) false else cur.isVoiceListening,
                lastJarvisReply = replyText?.takeIf { it.isNotBlank() } ?: cur.lastJarvisReply,
                liveStatusText = when {
                    speaking -> "🔊 JARVIS AI Master বলছে..."
                    cur.isExecutingAction -> "⚡ কাজ সম্পন্ন করছে..."
                    cur.isMuted -> "🔇 মাইক মিউট আছে"
                    else -> "🎙️ মাইক লাইভ — সরাসরি কথা বলুন"
                }
            )
        }
    }

    fun setExecutingAction(executing: Boolean, actionSummary: String? = null, replyText: String? = null) {
        executingActionSinceMs = if (executing) System.currentTimeMillis() else 0L
        _state.update { cur ->
            if (!cur.isCasting && !cur.isConnecting) {
                return@update if (cur.isExecutingAction) cur.copy(isExecutingAction = false) else cur
            }
            cur.copy(
                isExecutingAction = executing,
                lastActionExecuted = actionSummary?.takeIf { it.isNotBlank() } ?: cur.lastActionExecuted,
                lastJarvisReply = replyText?.takeIf { it.isNotBlank() } ?: cur.lastJarvisReply,
                liveStatusText = when {
                    executing && !actionSummary.isNullOrBlank() -> "⚡ $actionSummary"
                    executing -> "⚡ AI Master কাজ করছে..."
                    cur.isJarvisSpeaking -> "🔊 JARVIS AI Master বলছে..."
                    cur.isMuted -> "🔇 মাইক মিউট আছে"
                    else -> "🎙️ মাইক লাইভ — সরাসরি কথা বলুন"
                }
            )
        }
    }

    fun updateState(transform: (ScreenCastUiState) -> ScreenCastUiState) {
        _state.update(transform)
    }

    fun resetStopped(errorMessage: String? = null) {
        latestFrameJpeg.set(null)
        latestFrameCapturedAtMs = 0L
        jarvisSpeakingSinceMs = 0L
        lastJarvisSpeechEndedAtMs = 0L
        executingActionSinceMs = 0L
        micRestartRequested.set(false)
        _state.value = ScreenCastUiState(
            isCasting = false,
            isConnecting = false,
            liveStatusText = if (errorMessage.isNullOrBlank()) "স্ক্রিন শেয়ারিং বন্ধ আছে" else errorMessage,
            errorMessage = errorMessage
        )
    }
}
