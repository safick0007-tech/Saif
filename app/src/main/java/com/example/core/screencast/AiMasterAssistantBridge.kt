package com.example.core.screencast

import android.content.Context
import com.example.core.appagent.InteractiveScreenSnapshot
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Snapshot of the user's real screen captured via Android 11+ `AccessibilityService.takeScreenshot()`
 * BEFORE the translucent Google Gemini-style AI Master bottom overlay appears.
 */
data class AiMasterCapturedContext(
    val screenJpeg: ByteArray? = null,
    val screenWidthPx: Int = 1080,
    val screenHeightPx: Int = 2400,
    val foregroundPackage: String = "",
    val interactiveSnapshot: InteractiveScreenSnapshot = InteractiveScreenSnapshot(success = false),
    val visibleText: String = "",
    val safetyShieldBlocked: Boolean = false,
    val safetyShieldReason: String = "",
    val isAccessibilityReady: Boolean = false,
    val triggerSource: String = "",
    val capturedAtMs: Long = System.currentTimeMillis()
) {
    val hasScreenshot: Boolean
        get() = screenJpeg != null && screenJpeg.isNotEmpty()
}

data class AiMasterRequest(
    val transcript: String = "",
    val audioPcm16: ByteArray? = null,
    val capturedContext: AiMasterCapturedContext,
    val createdAtMs: Long = System.currentTimeMillis()
)

data class AiMasterUiState(
    val isOverlayOpen: Boolean = false,
    val volumeShortcutEnabled: Boolean = true,
    val isListening: Boolean = false,
    val isThinking: Boolean = false,
    val isJarvisSpeaking: Boolean = false,
    val isExecutingAction: Boolean = false,
    val hasScreenshot: Boolean = false,
    val safetyShieldBlocked: Boolean = false,
    val safetyShieldReason: String = "",
    val currentForegroundPackage: String = "",
    val triggerSource: String = "",
    val liveStatusText: String = "ভলিউম ডাউন ২ বার চাপুন বা ট্যাপ করুন",
    val lastUserSpeech: String = "",
    val lastJarvisReply: String = "",
    val lastActionExecuted: String = "",
    val voiceLevel: Float = 0f,
    val errorMessage: String? = null
)

/**
 * Thread-safe bridge between:
 * - `JarvisAccessibilityService` (Direct Screenshot + Volume-Down Double-Press + UI Actions)
 * - `AiMasterTileService` (Quick Settings Tile)
 * - `AiMasterOverlayActivity` (Google Gemini-Style Translucent Foreground Voice Sheet)
 * - `JarvisViewModel` & `AiMasterScreenController` (1-Shot Multimodal Audio+Vision Engine)
 */
object AiMasterAssistantBridge {

    private const val PREFS_NAME = "mark_lvii_ai_master_prefs"
    private const val KEY_VOLUME_SHORTCUT = "volume_down_double_press_enabled"

    private val _state = MutableStateFlow(AiMasterUiState())
    val state: StateFlow<AiMasterUiState> = _state.asStateFlow()

    private val _requests = MutableSharedFlow<AiMasterRequest>(extraBufferCapacity = 4)
    val requests: SharedFlow<AiMasterRequest> = _requests.asSharedFlow()

    private val _overlayDismissSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val overlayDismissSignal: SharedFlow<Unit> = _overlayDismissSignal.asSharedFlow()

    private val _overlayOpenedSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val overlayOpenedSignal: SharedFlow<Unit> = _overlayOpenedSignal.asSharedFlow()

    private val _stopSpeakingSignal = MutableSharedFlow<Unit>(extraBufferCapacity = 4)
    val stopSpeakingSignal: SharedFlow<Unit> = _stopSpeakingSignal.asSharedFlow()

    private val latestCapturedContext = AtomicReference<AiMasterCapturedContext?>(null)
    private val viewModelAttached = AtomicBoolean(false)

    @Volatile
    private var prefsLoaded = false

    fun ensurePrefsLoaded(context: Context) {
        if (prefsLoaded) return
        prefsLoaded = true
        val enabled = runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .getBoolean(KEY_VOLUME_SHORTCUT, true)
        }.getOrDefault(true)
        _state.update { it.copy(volumeShortcutEnabled = enabled) }
    }

    fun isVolumeShortcutEnabled(): Boolean = _state.value.volumeShortcutEnabled

    fun setVolumeShortcutEnabled(context: Context, enabled: Boolean) {
        prefsLoaded = true
        runCatching {
            context.applicationContext
                .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_VOLUME_SHORTCUT, enabled)
                .apply()
        }
        _state.update { it.copy(volumeShortcutEnabled = enabled) }
    }

    fun setViewModelAttached(attached: Boolean) {
        viewModelAttached.set(attached)
    }

    fun isViewModelAttached(): Boolean = viewModelAttached.get()

    fun storeCapturedContext(ctx: AiMasterCapturedContext) {
        latestCapturedContext.set(ctx)
        _state.update { cur ->
            cur.copy(
                hasScreenshot = ctx.hasScreenshot,
                safetyShieldBlocked = ctx.safetyShieldBlocked,
                safetyShieldReason = ctx.safetyShieldReason,
                currentForegroundPackage = ctx.foregroundPackage.ifBlank { cur.currentForegroundPackage },
                triggerSource = ctx.triggerSource.ifBlank { cur.triggerSource }
            )
        }
    }

    fun peekCapturedContext(maxAgeMs: Long = 35_000L): AiMasterCapturedContext? {
        val ctx = latestCapturedContext.get() ?: return null
        return if (System.currentTimeMillis() - ctx.capturedAtMs <= maxAgeMs) ctx else null
    }

    fun clearCapturedContext() {
        latestCapturedContext.set(null)
    }

    fun notifyOverlayOpened(triggerSource: String) {
        _state.update {
            it.copy(
                isOverlayOpen = true,
                isThinking = false,
                isExecutingAction = false,
                errorMessage = null,
                triggerSource = triggerSource,
                liveStatusText = "🎙️ শুনছি... সরাসরি বলুন"
            )
        }
        _overlayOpenedSignal.tryEmit(Unit)
    }

    fun notifyOverlayClosed() {
        _state.update {
            it.copy(
                isOverlayOpen = false,
                isListening = false,
                voiceLevel = 0f
            )
        }
    }

    fun requestDismissOverlay() {
        _overlayDismissSignal.tryEmit(Unit)
    }

    fun requestStopSpeaking() {
        _stopSpeakingSignal.tryEmit(Unit)
    }

    fun setListening(listening: Boolean, voiceLevel: Float = 0f, statusText: String? = null) {
        _state.update { cur ->
            cur.copy(
                isListening = listening,
                voiceLevel = if (listening) voiceLevel else 0f,
                liveStatusText = statusText ?: if (listening) "🎙️ শুনছি... সরাসরি বলুন" else cur.liveStatusText
            )
        }
    }

    fun submitRequest(request: AiMasterRequest) {
        _state.update { cur ->
            cur.copy(
                isListening = false,
                isThinking = true,
                isExecutingAction = false,
                voiceLevel = 0f,
                errorMessage = null,
                lastUserSpeech = request.transcript.ifBlank { cur.lastUserSpeech },
                lastJarvisReply = "",
                lastActionExecuted = "",
                liveStatusText = if (request.capturedContext.hasScreenshot) {
                    "✨ AI Master আপনার স্ক্রিন দেখছে..."
                } else {
                    "✨ AI Master চিন্তা করছে..."
                }
            )
        }
        _requests.tryEmit(request)
    }

    fun setExecutingAction(executing: Boolean, actionSummary: String? = null, replyText: String? = null) {
        _state.update { cur ->
            cur.copy(
                isThinking = false,
                isExecutingAction = executing,
                lastActionExecuted = actionSummary?.takeIf { it.isNotBlank() } ?: cur.lastActionExecuted,
                lastJarvisReply = replyText?.takeIf { it.isNotBlank() } ?: cur.lastJarvisReply,
                liveStatusText = when {
                    executing && !actionSummary.isNullOrBlank() -> "⚡ $actionSummary"
                    executing -> "⚡ AI Master কাজ করছে..."
                    !replyText.isNullOrBlank() -> "✅ উত্তর প্রস্তুত"
                    else -> "প্রস্তুত"
                }
            )
        }
    }

    fun setTurnCompleted(
        heardUserSpeech: String = "",
        spokenReply: String = "",
        actionSummary: String = "",
        errorMessage: String? = null
    ) {
        _state.update { cur ->
            cur.copy(
                isListening = false,
                isThinking = false,
                isExecutingAction = false,
                lastUserSpeech = heardUserSpeech.ifBlank { cur.lastUserSpeech },
                lastJarvisReply = spokenReply.ifBlank { cur.lastJarvisReply },
                lastActionExecuted = actionSummary.ifBlank { cur.lastActionExecuted },
                errorMessage = errorMessage,
                liveStatusText = when {
                    !errorMessage.isNullOrBlank() -> errorMessage
                    actionSummary.isNotBlank() -> "✅ $actionSummary"
                    spokenReply.isNotBlank() -> "✅ সম্পন্ন"
                    else -> "মাইকে ট্যাপ করে আবার বলুন"
                }
            )
        }
    }

    fun setJarvisSpeaking(speaking: Boolean, replyText: String? = null) {
        _state.update { cur ->
            cur.copy(
                isJarvisSpeaking = speaking,
                lastJarvisReply = replyText?.takeIf { it.isNotBlank() } ?: cur.lastJarvisReply,
                liveStatusText = when {
                    speaking -> "🔊 JARVIS বলছে..."
                    cur.isThinking -> cur.liveStatusText
                    cur.isListening -> "🎙️ শুনছি... সরাসরি বলুন"
                    else -> cur.liveStatusText
                }
            )
        }
    }

    fun updateState(transform: (AiMasterUiState) -> AiMasterUiState) {
        _state.update(transform)
    }
}
