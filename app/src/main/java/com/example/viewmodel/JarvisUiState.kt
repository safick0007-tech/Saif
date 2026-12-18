package com.example.viewmodel

import android.graphics.Bitmap
import com.example.core.InstalledAppItem
import com.example.core.LoadedAttachment
import com.example.core.SystemTelemetry
import com.example.core.ai.HologramScanAnalysis
import com.example.core.ai.ScreenAssistMode
import com.example.core.ai.TranslatorLanguagePair
import com.example.core.comms.ContactCandidate
import com.example.core.livesoul.LiveSoulStatus
import com.example.core.livesoul.LiveSoulUiState
import com.example.core.media.MiniPlayerUiState
import com.example.core.mood.MoodSensorUiState
import com.example.core.scheduler.SharePlatformOption
import com.example.core.voice.VisemeShape
import com.example.core.voice.VoiceState
import com.example.data.GroundingCitation

enum class JarvisTab(val title: String) {
    HUD("HUD"),
    STUDIO("Studio"),
    AGENTS("Agents"),
    ACTIONS("Actions"),
    VAULT("Vault"),
    CONTROL("Control")
}

data class StudioVoiceDirective(
    val subTab: com.example.core.ytstudio.StudioSubTab,
    val topic: String = "",
    val autoTriggerAction: Boolean = false,
    val token: Long = System.currentTimeMillis()
)

enum class AgentSubTab(val title: String) {
    RESEARCH("Deep Research"),
    DEV("Dev Agent"),
    VISION("Vision & Docs")
}

enum class ReactorState {
    IDLE,
    LISTENING,
    WAKE_STANDBY,
    THINKING,
    SPEAKING
}

data class PendingConfirmation(
    val title: String,
    val description: String,
    val moduleTag: String,
    val onConfirm: () -> Unit
)

data class PendingWhatsAppContactChoice(
    val recipientQuery: String,
    val messageBody: String,
    val isBangla: Boolean,
    val candidates: List<ContactCandidate>
)

data class CommunicationPermissionsState(
    val hasAnswerPhoneCalls: Boolean = false,
    val hasReadPhoneState: Boolean = false,
    val hasReadContacts: Boolean = false,
    val hasAudioLibraryPermission: Boolean = false,
    val isIncomingCallRinging: Boolean = false
)

data class HudVolumeFeedback(
    val percent: Int,
    val isMuted: Boolean,
    val label: String,
    val timestamp: Long = System.currentTimeMillis()
)

sealed interface AgentWorkState {
    data object Idle : AgentWorkState
    data class Running(val stageLabel: String) : AgentWorkState
    data class Success(
        val content: String,
        val citations: List<GroundingCitation> = emptyList()
    ) : AgentWorkState
    data class Error(val message: String) : AgentWorkState
}

enum class AppListSource {
    HOME_SCREEN_ACCESSIBILITY,
    INSTALLED_PACKAGE_MANAGER_FALLBACK,
    INSTALLED_PACKAGE_MANAGER
}

data class AppListCardData(
    val title: String,
    val subtitle: String,
    val apps: List<String>,
    val source: AppListSource,
    val spokenSummary: String,
    val showEnableAccessibilityButton: Boolean,
    val timestamp: Long = System.currentTimeMillis()
)

data class HologramFollowUpTurn(
    val question: String,
    val answer: String,
    val timestamp: Long = System.currentTimeMillis()
)

data class HologramScannerUiState(
    val isActive: Boolean = false,
    val imageName: String = "",
    val bitmap: Bitmap? = null,
    val isScanning: Boolean = false,
    val scanStageLabel: String = "INITIALIZING HOLOGRAPHIC EMITTER...",
    val analysis: HologramScanAnalysis? = null,
    val followUps: List<HologramFollowUpTurn> = emptyList(),
    val isAnsweringFollowUp: Boolean = false,
    val errorMessage: String? = null
)

data class PhotoSchedulerUiState(
    val isDialogOpen: Boolean = false,
    val openedToken: Long = 0L,
    val prefillPackages: List<String> = emptyList(),
    val prefillTimeMillis: Long? = null,
    val prefillRecipient: String = "",
    val prefillCaption: String = "",
    val canScheduleExactAlarms: Boolean = true,
    val availablePlatforms: List<SharePlatformOption> = emptyList(),
    val isSavingJob: Boolean = false
)

data class LiveScreenAssistCardData(
    val sourcePackage: String,
    val mode: ScreenAssistMode,
    val aiResponse: String,
    val isLoading: Boolean = false,
    val errorMessage: String? = null,
    val timestamp: Long = System.currentTimeMillis()
)

data class SuitDiagnosticsCardData(
    val batteryPercent: Int,
    val isCharging: Boolean,
    val batteryTempC: Float,
    val ramUsedGb: Float,
    val ramTotalGb: Float,
    val storageFreeGb: Float,
    val storageTotalGb: Float,
    val networkLabel: String,
    val isOffline: Boolean,
    val spokenReport: String,
    val timestamp: Long = System.currentTimeMillis()
)

data class MorningBriefingCardData(
    val greetingTitle: String,
    val dateLine: String,
    val timeAmPm: String,
    val weatherSummary: String,
    val batteryLine: String,
    val todayScheduledPhotosCount: Int,
    val pendingRemindersCount: Int,
    val inspiringThought: String,
    val spokenScript: String,
    val isLoading: Boolean = false,
    val citations: List<GroundingCitation> = emptyList(),
    val timestamp: Long = System.currentTimeMillis()
)

data class VoiceTranslatorUiState(
    val isActive: Boolean = false,
    val pair: TranslatorLanguagePair = TranslatorLanguagePair.BN_EN,
    val isTranslating: Boolean = false,
    val lastOriginalText: String = "",
    val lastTranslatedText: String = "",
    val sourceLangLabel: String = "",
    val targetLangLabel: String = "",
    val targetLocaleTag: String = "en-US",
    val errorMessage: String? = null
)

data class HudLiveState(
    val telemetry: SystemTelemetry = SystemTelemetry(),
    val voiceState: VoiceState = VoiceState.IDLE,
    val audioLevel: Float = 0f,
    val visemeLevel: Float = 0f,
    val visemeShape: VisemeShape = VisemeShape.CLOSED,
    val partialTranscript: String = "",
    val spokenCaptionText: String = "",
    val captionUpdatedAtMs: Long = 0L,
    val isAiThinking: Boolean = false,
    val streamingReply: String = "",
    val streamingCitations: List<GroundingCitation> = emptyList(),
    val latestAppListCard: AppListCardData? = null,
    val hologramScanner: HologramScannerUiState = HologramScannerUiState(),
    val miniPlayer: MiniPlayerUiState = MiniPlayerUiState(),
    val hudVolumeFeedback: HudVolumeFeedback? = null,
    val moodSensor: MoodSensorUiState = MoodSensorUiState(),
    val girlfriendReactorEffect: com.example.ui.components.GirlfriendReactorEffect =
        com.example.ui.components.GirlfriendReactorEffect.NORMAL_SPECTRUM,
    val islamicHubOpenTab: com.example.core.islamic.IslamicHubTab? = null,
    val newsSportsHubOpenTab: com.example.core.news.NewsSportsHubTab? = null,
    val liveSoul: LiveSoulUiState = LiveSoulUiState(),
    val voiceCalibration: com.example.core.livesoul.VoiceCalibrationUiState = com.example.core.livesoul.VoiceCalibrationUiState(),
    val holoCanvas: com.example.core.holocanvas.HoloCanvasUiState = com.example.core.holocanvas.HoloCanvasUiState(),
    val stardustHologram: com.example.core.stardust.StardustHologramState = com.example.core.stardust.StardustHologramState(),
    val photoScheduler: PhotoSchedulerUiState = PhotoSchedulerUiState(),
    val liveScreenAssist: LiveScreenAssistCardData? = null,
    val suitDiagnostics: SuitDiagnosticsCardData? = null,
    val morningBriefing: MorningBriefingCardData? = null,
    val voiceTranslator: VoiceTranslatorUiState = VoiceTranslatorUiState(),
    val hasDndPolicyAccess: Boolean = false,
    val activeTaskLabel: String = "STANDBY // ALL SYSTEMS NOMINAL",
    val proactiveWeatherSummary: String = "",
    val isRefreshingBriefing: Boolean = false,
    val flashlightOn: Boolean = false,
    val mediaVolumePercent: Int = 50,
    val errorBanner: String? = null,
    val statusToast: String? = null
) {
    val reactorState: ReactorState
        get() = when {
            liveSoul.isActive && liveSoul.status == LiveSoulStatus.SPEAKING -> ReactorState.SPEAKING
            liveSoul.isActive && liveSoul.status == LiveSoulStatus.CONNECTING -> ReactorState.THINKING
            liveSoul.isActive && liveSoul.status == LiveSoulStatus.LISTENING -> ReactorState.LISTENING
            isAiThinking -> ReactorState.THINKING
            voiceState == VoiceState.SPEAKING -> ReactorState.SPEAKING
            voiceState == VoiceState.LISTENING -> ReactorState.LISTENING
            voiceState == VoiceState.WAKE_STANDBY -> ReactorState.WAKE_STANDBY
            else -> ReactorState.IDLE
        }

    val isJarvisSpeakingNow: Boolean
        get() = (liveSoul.isActive && liveSoul.status == LiveSoulStatus.SPEAKING) ||
            ((!liveSoul.isActive || liveSoul.status == LiveSoulStatus.PAUSED) && voiceState == VoiceState.SPEAKING)

    val activeArchCaptionText: String
        get() = when {
            liveSoul.isActive && liveSoul.status != LiveSoulStatus.PAUSED ->
                liveSoul.liveJarvisTranscript.ifBlank { spokenCaptionText }
            spokenCaptionText.isNotBlank() -> spokenCaptionText
            else -> streamingReply
        }
}

data class VisionWorkUiState(
    val attachment: LoadedAttachment? = null,
    val workState: AgentWorkState = AgentWorkState.Idle
)

data class SmartCardResult(
    val title: String,
    val body: String,
    val citations: List<GroundingCitation> = emptyList()
)

data class DeviceHubState(
    val installedApps: List<InstalledAppItem> = emptyList(),
    val appGuide: com.example.core.appagent.PhoneAppGuideUiState = com.example.core.appagent.PhoneAppGuideUiState(),
    val inAppAgent: com.example.core.appagent.InAppAgentUiState = com.example.core.appagent.InAppAgentUiState(),
    val weatherCard: SmartCardResult? = null,
    val flightCard: SmartCardResult? = null,
    val isLoadingWeather: Boolean = false,
    val isLoadingFlight: Boolean = false,
    val hubError: String? = null
)

data class GeminiKeyVerifyUiState(
    val isVerifying: Boolean = false,
    val isVerified: Boolean = false,
    val statusMessage: String = "",
    val isError: Boolean = false
)

