package com.example.viewmodel

import android.app.Application
import android.app.KeyguardManager
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.util.Log
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.viewModelScope
import com.example.core.DeviceActionsController
import com.example.core.FileProcessor
import com.example.core.LoadedAttachment
import com.example.core.ReminderScheduler
import com.example.core.RingerModeTarget
import com.example.core.SystemMonitor
import com.example.core.accessibility.AccessibilitySafetyShield
import com.example.core.accessibility.AccessibilityShieldUiState
import com.example.core.accessibility.JarvisAccessibilityBridge
import com.example.core.accessibility.SafeGestureDirection
import com.example.core.accessibility.SafeGlobalAction
import com.example.core.ai.DirectGeminiRestClient
import com.example.core.ai.GeminiKeyVerificationResult
import com.example.core.ai.JarvisAiEngine
import com.example.core.ai.ScreenAssistMode
import com.example.core.ai.TranslatorLanguagePair
import com.example.core.comms.CallAnswerController
import com.example.core.comms.ContactCandidate
import com.example.core.comms.ContactsLookupHelper
import com.example.core.comms.WhatsAppCommandParser
import com.example.core.livesoul.LiveSoulEngine
import com.example.core.livesoul.LiveSoulStatus
import com.example.core.media.JarvisMediaController
import com.example.core.media.LocalAudioLibrary
import com.example.core.media.MediaCommandParser
import com.example.core.media.MediaControlAction
import com.example.core.media.ParsedMediaIntent
import com.example.core.media.StreamingProvider
import com.example.core.media.VolumeFeedbackResult
import com.example.core.mood.DetectedMood
import com.example.core.mood.EmpatheticCheckInCard
import com.example.core.mood.MoodSensorUiState
import com.example.core.mood.StealthMoodSensorEngine
import com.example.core.mood.StealthSampleOutcome
import com.example.core.notifications.IncomingMessageNotification
import com.example.core.notifications.NotificationReaderBridge
import com.example.core.notifications.NotificationReaderUiState
import com.example.core.scheduler.ParsedPhotoScheduleCommand
import com.example.core.scheduler.ScheduledPhotoAlarmManager
import com.example.core.scheduler.ScheduledPhotoExecutionService
import com.example.core.scheduler.ScheduledPhotoJson
import com.example.core.scheduler.ScheduledPhotoStorage
import com.example.core.scheduler.SharePlatformCatalog
import com.example.core.voice.AudioConflictMonitor
import com.example.core.voice.AudioConflictReason
import com.example.core.voice.PhoneCallState
import com.example.core.voice.VisemeShape
import com.example.core.voice.VoiceEngine
import com.example.core.voice.VoiceState
import com.example.data.ActionLogEntity
import com.example.data.AssistantSettings
import com.example.data.ChatMessageEntity
import com.example.data.GroundingCitation
import com.example.data.InteractionMode
import com.example.data.JarvisDatabase
import com.example.data.JarvisPreferences
import com.example.data.JarvisRepository
import com.example.data.MemoryCategory
import com.example.data.MemoryEntryEntity
import com.example.data.MessageRole
import com.example.data.PermanentKeyStore
import com.example.data.PluginActionType
import com.example.data.PluginCommandEntity
import com.example.data.ReminderEntity
import com.example.data.RoutineEntity
import com.example.data.RoutineStep
import com.example.data.RoutineStepType
import com.example.data.ScheduledPhotoJobEntity
import com.example.data.ScheduledPhotoStatus
import com.example.data.UndoActionType
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineExceptionHandler
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.withContext

private const val TAG = "JarvisViewModel"

class JarvisViewModel(application: Application) : AndroidViewModel(application) {

    private val appContext = application.applicationContext
    private val database = JarvisDatabase.getInstance(appContext)
    private val preferences = JarvisPreferences(appContext)
    private val repository = JarvisRepository(database, preferences)
    private val aiEngine = JarvisAiEngine()
    private val systemMonitor = SystemMonitor(appContext)
    private val deviceActions = DeviceActionsController(appContext)
    private val fileProcessor = FileProcessor(appContext)
    private val mediaController = JarvisMediaController(appContext, viewModelScope)
    private val moodSensorEngine = StealthMoodSensorEngine(appContext)
    private val liveSoulEngine = LiveSoulEngine(
        context = appContext,
        onSessionEndedUnexpectedly = { reason ->
            handleLiveSoulUnexpectedEnd(reason)
        }
    )
    private var userManuallyPausedLiveSoul: Boolean = false
    private var hasAutoStartedForCurrentForeground: Boolean = false
    private var girlfriendEffectResetJob: Job? = null
    private var lastAnalyzedLiveSoulReply: String = ""

    private val voiceEngine = VoiceEngine(
        context = appContext,
        scope = viewModelScope,
        onCommandRecognized = { spoken ->
            processCommand(spoken, fromVoice = true)
        },
        onWakeWordTriggered = {
            _hudState.update { it.copy(activeTaskLabel = "VOICE LINK ACTIVE // LISTENING") }
        },
        onVoiceError = { msg ->
            if (isQuotaOrRestingNotice(msg)) {
                _hudState.update {
                    it.copy(
                        errorBanner = null,
                        statusToast = com.example.core.ai.GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE
                    )
                }
            } else {
                _hudState.update { it.copy(errorBanner = msg) }
            }
        },
        onVoiceStatusNotice = { notice ->
            _hudState.update {
                it.copy(
                    errorBanner = null,
                    statusToast = notice
                )
            }
        },
        onVoiceIdle = {
            syncWakeWordMicArbitration()
        }
    )

    private val initialPermanentKey: String = PermanentKeyStore.getGeminiApiKey(appContext).also {
        com.example.core.ai.GeminiKeyRotator.syncFromRaw(it)
    }
    private val initialPermanentModel: String = PermanentKeyStore.getDirectGeminiModel(appContext)
    private val initialPermanentVerified: Boolean =
        PermanentKeyStore.isGeminiKeyVerified(appContext) && initialPermanentKey.isNotBlank()

    val settings: StateFlow<AssistantSettings> = repository.settings.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = AssistantSettings(
            geminiApiKey = initialPermanentKey,
            directGeminiModel = initialPermanentModel,
            geminiKeyVerified = initialPermanentVerified
        )
    )

    val messages: StateFlow<List<ChatMessageEntity>> = repository.messages.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val memories: StateFlow<List<MemoryEntryEntity>> = repository.memories.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val reminders: StateFlow<List<ReminderEntity>> = repository.reminders.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val routines: StateFlow<List<RoutineEntity>> = repository.routines.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val plugins: StateFlow<List<PluginCommandEntity>> = repository.plugins.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val actionLogs: StateFlow<List<ActionLogEntity>> = repository.actionLogs.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    val scheduledPhotoJobs: StateFlow<List<ScheduledPhotoJobEntity>> = repository.scheduledPhotoJobs.stateIn(
        scope = viewModelScope,
        started = SharingStarted.WhileSubscribed(5000),
        initialValue = emptyList()
    )

    private val _selectedTab = MutableStateFlow(JarvisTab.HUD)
    val selectedTab: StateFlow<JarvisTab> = _selectedTab.asStateFlow()

    private val _selectedAgentSubTab = MutableStateFlow(AgentSubTab.RESEARCH)
    val selectedAgentSubTab: StateFlow<AgentSubTab> = _selectedAgentSubTab.asStateFlow()

    private val _hudState = MutableStateFlow(HudLiveState())
    val hudState: StateFlow<HudLiveState> = _hudState.asStateFlow()

    private val _researchState = MutableStateFlow<AgentWorkState>(AgentWorkState.Idle)
    val researchState: StateFlow<AgentWorkState> = _researchState.asStateFlow()

    private val _devState = MutableStateFlow<AgentWorkState>(AgentWorkState.Idle)
    val devState: StateFlow<AgentWorkState> = _devState.asStateFlow()

    private val _visionState = MutableStateFlow(VisionWorkUiState())
    val visionState: StateFlow<VisionWorkUiState> = _visionState.asStateFlow()

    private val _deviceHubState = MutableStateFlow(DeviceHubState())
    val deviceHubState: StateFlow<DeviceHubState> = _deviceHubState.asStateFlow()

    private val _geminiKeyVerifyState = MutableStateFlow(
        if (initialPermanentVerified) {
            GeminiKeyVerifyUiState(
                isVerifying = false,
                isVerified = true,
                statusMessage = "Verified — Key is valid. Live voice is available (Gemini 3.8 Live)",
                isError = false
            )
        } else {
            GeminiKeyVerifyUiState()
        }
    )
    val geminiKeyVerifyState: StateFlow<GeminiKeyVerifyUiState> = _geminiKeyVerifyState.asStateFlow()

    private val _pendingConfirmation = MutableStateFlow<PendingConfirmation?>(null)
    val pendingConfirmation: StateFlow<PendingConfirmation?> = _pendingConfirmation.asStateFlow()

    private val _pendingWhatsAppChoice = MutableStateFlow<PendingWhatsAppContactChoice?>(null)
    val pendingWhatsAppChoice: StateFlow<PendingWhatsAppContactChoice?> = _pendingWhatsAppChoice.asStateFlow()

    private val _commsState = MutableStateFlow(CommunicationPermissionsState())
    val commsState: StateFlow<CommunicationPermissionsState> = _commsState.asStateFlow()

    private val _needsContactsPermissionPrompt = MutableStateFlow(false)
    val needsContactsPermissionPrompt: StateFlow<Boolean> = _needsContactsPermissionPrompt.asStateFlow()

    private var deferredWhatsAppAfterPermission: Triple<String, String, String>? = null

    private val _needsAudioPermissionPrompt = MutableStateFlow(false)
    val needsAudioPermissionPrompt: StateFlow<Boolean> = _needsAudioPermissionPrompt.asStateFlow()

    private var deferredLocalAudioAfterPermission: Pair<String, Boolean>? = null

    val accessibilityState: StateFlow<AccessibilityShieldUiState> = JarvisAccessibilityBridge.state
    val ttsEngineStatus: StateFlow<String> = voiceEngine.ttsEngineStatus
    val notificationReaderState: StateFlow<NotificationReaderUiState> = NotificationReaderBridge.state

    private val _studioVoiceDirective = MutableStateFlow<StudioVoiceDirective?>(null)
    val studioVoiceDirective: StateFlow<StudioVoiceDirective?> = _studioVoiceDirective.asStateFlow()

    fun consumeStudioVoiceDirective() {
        _studioVoiceDirective.value = null
    }

    private val holoCanvasEngine = com.example.core.holocanvas.HoloCanvasEngine()
    private val phoneAppGuideEngine = com.example.core.appagent.PhoneAppGuideEngine()
    private val inAppTaskAgent = com.example.core.appagent.InAppTaskAgent(deviceActions)
    private val voiceGateCalibrator = com.example.core.livesoul.VoiceGateCalibrator(appContext)
    private val latestHoloCameraFrame = java.util.concurrent.atomic.AtomicReference<Bitmap?>(null)
    @Volatile
    private var latestHoloCameraFrameAtMs: Long = 0L

    private var activeAiJob: Job? = null
    private var hologramJob: Job? = null
    private var holoCanvasJob: Job? = null
    private var holoCanvasIdleJob: Job? = null
    private var appGuideJob: Job? = null
    private var inAppAgentJob: Job? = null
    private var floatingAutoRearmJob: Job? = null
    private var lastVoiceStateForFloating: VoiceState = VoiceState.IDLE
    private val holoCoroutineExceptionHandler = CoroutineExceptionHandler { _, throwable ->
        if (throwable is CancellationException) return@CoroutineExceptionHandler
        Log.e(TAG, "Holo-Canvas coroutine guarded against crash", throwable)
        _hudState.update {
            it.copy(
                holoCanvas = it.holoCanvas.copy(
                    isLoading = false,
                    isScanningCamera = false,
                    loadingStatus = "",
                    errorMessage = throwable.localizedMessage?.takeIf { m -> m.isNotBlank() }
                        ?: "ছবি বা অ্যানিমেশন তৈরি করতে সাময়িক সমস্যা হয়েছে। আবার চেষ্টা করুন।"
                )
            )
        }
    }
    private var liveSoulTranscriptJob: Job? = null
    private var voiceCalibrationJob: Job? = null
    private var ownerVoiceEnrollmentJob: Job? = null
    private var volumeFeedbackJob: Job? = null
    private var moodLoopJob: Job? = null

    private var moodLifecycleOwnerRef: java.lang.ref.WeakReference<LifecycleOwner>? = null
    private var isAppForegrounded: Boolean = false
    private var isScreenLocked: Boolean = false
    private var isPhoneCallActive: Boolean = false
    private var isExternalCameraBusy: Boolean = false
    private var isFlashlightHoldingCamera: Boolean = false
    @Volatile
    private var isCinemaIntroPlaying: Boolean = false
    private var postCinemaIntroResumeJob: Job? = null
    @Volatile
    private var isAwaitingNotificationVoiceReply: Boolean = false
    @Volatile
    private var isAwaitingHoloCanvasVoiceEdit: Boolean = false
    @Volatile
    private var lastLiveSoulHoloTranscript: String = ""
    @Volatile
    private var lastLiveSoulMediaTranscript: String = ""
    @Volatile
    private var lastWakeWordHandledAtMs: Long = 0L
    @Volatile
    private var lastCommandProcessedAtMs: Long = 0L
    @Volatile
    private var lastCommandNormalized: String = ""

    private val inAppCallMonitor = AudioConflictMonitor(
        context = appContext,
        onConflictChanged = { reason ->
            if (reason == AudioConflictReason.PHONE_CALL) {
                // CRITICAL MIC & CAMERA SAFETY: Immediately silence mic/TTS/media, close Live Soul, and release front camera on call
                if (liveSoulEngine.state.value.isActive) {
                    stopLiveSoulMode("Live Soul paused for incoming phone call.")
                }
                voiceEngine.stopListening()
                voiceEngine.stopSpeaking()
                mediaController.pauseBuiltInIfPlaying()
                isPhoneCallActive = true
                moodSensorEngine.forceUnbindCamera("Phone Call")
                evaluateStealthMoodSensorLoop()
            }
        },
        onCallStateChanged = { callState ->
            val ringing = callState == PhoneCallState.RINGING
            val activeCall = callState == PhoneCallState.RINGING || callState == PhoneCallState.OFFHOOK
            _commsState.update { it.copy(isIncomingCallRinging = ringing) }
            if (activeCall && liveSoulEngine.state.value.isActive) {
                stopLiveSoulMode("Live Soul closed for incoming phone call.")
            }
            if (callState == PhoneCallState.OFFHOOK) {
                voiceEngine.stopListening()
                voiceEngine.stopSpeaking()
                mediaController.pauseBuiltInIfPlaying()
            }
            if (isPhoneCallActive != activeCall) {
                isPhoneCallActive = activeCall
                if (activeCall) {
                    moodSensorEngine.forceUnbindCamera("Phone Call")
                }
                evaluateStealthMoodSensorLoop()
            }
        }
    )

    init {
        aiEngine.preloadPermanentKey(initialPermanentKey, initialPermanentModel)

        viewModelScope.launch(Dispatchers.IO) {
            com.example.core.voice.OwnerVoiceprintEngine.initialize(appContext)
            ReminderScheduler.ensureChannel(appContext)
            JarvisAccessibilityBridge.refreshSystemEnabledStatus(appContext)
            refreshCommunicationPermissions()
            refreshMoodCameraPermission()
            refreshTacticalPermissions()
            repository.ensureStarterData()
            loadInstalledApps()
        }
        viewModelScope.launch {
            delay(150L)
            inAppCallMonitor.start()
        }

        // Subtly display transient server retry/fallback status (e.g., "SWITCHING SERVER...") on the HUD
        viewModelScope.launch {
            aiEngine.transientStatus.collect { status ->
                if (!status.isNullOrBlank()) {
                    _hudState.update { it.copy(activeTaskLabel = status) }
                }
            }
        }

        // Observe Hands-Free Smart Notification Reader incoming WhatsApp/Messenger/Telegram/SMS events
        viewModelScope.launch {
            NotificationReaderBridge.incomingEvents.collect { item ->
                handleIncomingSmartNotification(item)
            }
        }

        // Sync DataStore settings into AI Engine, VoiceEngine, Live Soul Noise Gate, Accessibility Safety Shield, Call Monitor, and Mood Sensor
        viewModelScope.launch {
            settings.collect { current ->
                aiEngine.updateRuntimeConfig(current)
                voiceEngine.updateSettings(current)
                if (current.groqApiKeys.isNotBlank()) {
                    PermanentKeyStore.saveGroqApiKeys(appContext, current.groqApiKeys)
                }
                liveSoulEngine.updateNoiseGateThreshold(current.liveSoulNoiseGateThreshold)
                liveSoulEngine.updateVoiceShieldSettings(
                    ownerVoiceLockEnabled = current.ownerVoiceLockEnabled,
                    ownerVoiceStrictness = current.ownerVoiceStrictness,
                    mediaSpeakerShieldEnabled = current.mediaSpeakerShieldEnabled
                )
                JarvisAccessibilityBridge.updateUserExcludedPackages(current.excludedAccessibilityPackages)
                inAppCallMonitor.setAllowListeningWhileRinging(
                    current.voiceCallAnswerEnabled && CallAnswerController.hasAnswerPhoneCallsPermission(appContext)
                )
                updateMoodState { it.copy(isEnabled = current.moodSensorEnabled) }
                evaluateStealthMoodSensorLoop()
                com.example.core.voice.JarvisWakeWordService.setCustomWakeWord(current.wakeWord)
                syncWakeWordMicArbitration()
            }
        }

        // Collect "Hey Jarvis" wake events directly in ViewModelScope so background / screen-off
        // wake commands ALWAYS execute immediately even if Compose UI is paused or BAL blocks startActivity!
        viewModelScope.launch {
            com.example.core.voice.WakeWordServiceBridge.wakeEvents.collect { evt ->
                onWakeWordActivated(evt.trailingCommand)
            }
        }

        // Collect 1-Tap Zero-Beep Floating Iron Man Mic submissions and execute immediately!
        com.example.core.accessibility.FloatingIronManBridge.setViewModelCollectorActive(true)
        viewModelScope.launch {
            com.example.core.accessibility.FloatingIronManBridge.submittedCommands.collect { submission ->
                floatingAutoRearmJob?.cancel()
                processCommand(submission.text, fromVoice = submission.fromVoice)
                // Watchdog safety net: if the command finishes silently without speaking TTS,
                // still auto-reconnect the floating mic once AI thinking / agent task finishes!
                if (com.example.core.accessibility.FloatingIronManBridge.isContinuousConversationActive()) {
                    scheduleFloatingContinuousAutoRearm(initialDelayMs = 2_200L, waitForIdle = true)
                }
            }
        }

        // Sync Built-in JARVIS Mini-Player state into HUD
        viewModelScope.launch {
            mediaController.miniPlayerState.collect { miniState ->
                _hudState.update { it.copy(miniPlayer = miniState) }
            }
        }

        // Sync Live Soul Mode (Gemini Live Native Audio) into HUD, Arc Reactor waveform & Holographic Avatar lip-sync
        viewModelScope.launch {
            var prevLiveSoulUsingMic = false
            liveSoulEngine.state.collect { soul ->
                val liveSoulUsingMic = soul.isActive && soul.status != LiveSoulStatus.PAUSED
                inAppCallMonitor.setJarvisOwnMicActive(liveSoulUsingMic)
                if (liveSoulUsingMic) {
                    com.example.core.voice.JarvisWakeWordService.releaseMicrophoneSync(appContext)
                } else if (prevLiveSoulUsingMic) {
                    syncWakeWordMicArbitration()
                }
                prevLiveSoulUsingMic = liveSoulUsingMic
                val liveUserText = soul.liveUserTranscript.trim()
                if (soul.isActive && liveUserText.length >= 4 &&
                    liveUserText != lastLiveSoulHoloTranscript &&
                    liveUserText != lastLiveSoulMediaTranscript
                ) {
                    // Debounce streaming partial Live Soul transcripts (~750ms) so Holo-Canvas / Media triggers
                    // fire cleanly ONCE on the complete sentence instead of cancelling & thrashing frames mid-speech!
                    liveSoulTranscriptJob?.cancel()
                    liveSoulTranscriptJob = viewModelScope.launch {
                        delay(750L)
                        if (!liveSoulEngine.state.value.isActive) return@launch
                        val settledText = liveSoulEngine.state.value.liveUserTranscript.trim()
                        if (settledText.length < 4) return@launch

                        if (settledText != lastLiveSoulHoloTranscript) {
                            val curCanvas = _hudState.value.holoCanvas
                            val detected = com.example.core.holocanvas.HoloCanvasEngine.detectHoloIntent(
                                rawPrompt = settledText,
                                isCanvasOpen = curCanvas.isOpen,
                                hasExistingVisual = curCanvas.frames.isNotEmpty(),
                                isArCameraEnabled = curCanvas.isArCameraEnabled,
                                currentFacing = curCanvas.cameraFacing
                            )
                            if (detected != null) {
                                lastLiveSoulHoloTranscript = settledText
                                val isCameraVisionCmd = detected is com.example.core.holocanvas.HoloIntent.OpenCameraAndDetect ||
                                    detected is com.example.core.holocanvas.HoloIntent.DetectCameraNow ||
                                    detected is com.example.core.holocanvas.HoloIntent.SwitchCameraFacing
                                handleHoloCanvasIntent(detected, speakResult = isCameraVisionCmd)
                                return@launch
                            }
                        }

                        if (settledText != lastLiveSoulMediaTranscript) {
                            val parsedMedia = MediaCommandParser.parse(settledText)
                            if (parsedMedia is ParsedMediaIntent.PlayStreaming) {
                                lastLiveSoulMediaTranscript = settledText
                                handlePlayStreamingMedia(
                                    query = parsedMedia.query,
                                    provider = parsedMedia.provider,
                                    isBangla = parsedMedia.isBangla
                                )
                            } else if (parsedMedia is ParsedMediaIntent.PlayLocalAudio) {
                                lastLiveSoulMediaTranscript = settledText
                                handlePlayLocalAudio(
                                    query = parsedMedia.query,
                                    isBangla = parsedMedia.isBangla
                                )
                                return@launch
                            }
                        }

                        if (settledText != lastLiveSoulMediaTranscript) {
                            updateMoodFromUserText(settledText)
                            trackGirlfriendSpokenEnglishProgress(settledText)
                            if (settings.value.moodSensorEnabled) {
                                val lowerVisual = settledText.lowercase()
                                val asksAboutMyFaceOrMood = lowerVisual.contains("দেখ") ||
                                    lowerVisual.contains("মুখ") ||
                                    lowerVisual.contains("হাস") ||
                                    lowerVisual.contains("কাঁদ") ||
                                    lowerVisual.contains("কান্ন") ||
                                    lowerVisual.contains("গম্ভীর") ||
                                    lowerVisual.contains("মুড") ||
                                    lowerVisual.contains("চেহারা") ||
                                    lowerVisual.contains("কেমন লাগ") ||
                                    lowerVisual.contains("see me") ||
                                    lowerVisual.contains("look at me") ||
                                    lowerVisual.contains("my face") ||
                                    lowerVisual.contains("smiling") ||
                                    lowerVisual.contains("crying") ||
                                    lowerVisual.contains("serious") ||
                                    lowerVisual.contains("my mood")
                                if (asksAboutMyFaceOrMood) {
                                    moodSensorEngine.peekLatestLiveJpegCopy(5_500L)?.let { liveJpeg ->
                                        liveSoulEngine.sendLiveCameraFrameToSession(liveJpeg)
                                        liveJpeg.fill(0)
                                    }
                                }
                            }
                            val routed = CommandRouter.route(settledText, emptyList(), emptyList())
                            when (routed) {
                                is ParsedCommand.ToggleGirlfriendMode -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    val alreadyGf = settings.value.assistantPersonality == "GIRLFRIEND"
                                    if (routed.startSpokenEnglish && alreadyGf) {
                                        // Already in Live Soul Girlfriend call — let her teach immediately without restarting call!
                                        if (!settings.value.girlfriendSpokenEnglishEnabled) {
                                            repository.updateSettings { it.copy(girlfriendSpokenEnglishEnabled = true) }
                                        }
                                    } else {
                                        toggleGirlfriendMode(
                                            enabled = routed.enable,
                                            speakGreeting = true,
                                            startSpokenEnglish = routed.startSpokenEnglish
                                        )
                                    }
                                }
                                is ParsedCommand.OpenIslamicDeenHub -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    openIslamicDeenHub(routed.tab)
                                }
                                is ParsedCommand.OpenNewsSportsHub -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    openNewsSportsHub(routed.tab)
                                }
                                is ParsedCommand.ScanUserMood -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    moodSensorEngine.peekLatestLiveJpegCopy(5_500L)?.let { liveJpeg ->
                                        liveSoulEngine.sendLiveCameraFrameToSession(liveJpeg)
                                        liveJpeg.fill(0)
                                    }
                                    triggerImmediateMoodScan(speakResult = true)
                                }
                                is ParsedCommand.ToggleHandsFreePilot -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    toggleHandsFreePilot(routed.enable)
                                }
                                is ParsedCommand.GuideAppScreen -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    openAndGuideAppScreen(routed.appQuery, speakResult = true)
                                }
                                is ParsedCommand.CurrentScreenTask -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    runTaskOnCurrentForegroundScreen(routed.goal, speakResult = true)
                                }
                                is ParsedCommand.RunInAppTask -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    startInAppTaskAgent(
                                        appQuery = routed.appQuery,
                                        goal = routed.taskGoal,
                                        speakResult = true
                                    )
                                }
                                is ParsedCommand.SmartComposeAndType -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    runSmartComposeAndType(
                                        instruction = routed.instruction,
                                        targetAppQuery = routed.targetAppQuery,
                                        recipientName = routed.recipientName,
                                        autoSend = routed.autoSend,
                                        speakResult = true
                                    )
                                }
                                is ParsedCommand.OpenApp -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    val openRes = deviceActions.openAppByQuery(routed.appQuery)
                                    if (openRes.success && JarvisAccessibilityBridge.state.value.isOperational) {
                                        // Attach Floating JARVIS Voice Orb over the opened app so the user can
                                        // immediately give follow-up commands (WhatsApp typing, scroll, click, etc.)!
                                        ensureFloatingPilotOrbAttached("JARVIS • ট্যাপ করে বলুন")
                                    }
                                }
                                is ParsedCommand.SendWhatsAppMessage -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    processCommand(settledText, fromVoice = true)
                                }
                                is ParsedCommand.AccessibilityGlobal -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    performAccessibilityGlobal(routed.action, speakReply = false)
                                }
                                is ParsedCommand.AccessibilityGesture -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    performAccessibilityGesture(routed.direction, speakReply = false)
                                }
                                is ParsedCommand.AccessibilityClick -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    performAccessibilityClick(routed.targetText, speakReply = false)
                                }
                                is ParsedCommand.AccessibilityType -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    performAccessibilityTyping(routed.text, speakReply = false)
                                }
                                is ParsedCommand.ExplainInstalledApps -> {
                                    lastLiveSoulMediaTranscript = settledText
                                    if (routed.specificAppQuery.isNullOrBlank()) {
                                        scanAndExplainAllInstalledApps(speakSummary = false)
                                    } else {
                                        explainSpecificInstalledApp(routed.specificAppQuery, speakResult = false)
                                    }
                                }
                                else -> Unit
                            }
                        }
                    }
                }
                _hudState.update { state ->
                    if (soul.isActive) {
                        val isPaused = soul.status == LiveSoulStatus.PAUSED
                        val liveAmp = when {
                            soul.status == LiveSoulStatus.SPEAKING -> soul.outputAmplitude
                            soul.status == LiveSoulStatus.LISTENING -> if (soul.isUserVoiceDetected) soul.inputAmplitude.coerceAtLeast(0.24f) else soul.inputAmplitude
                            soul.status == LiveSoulStatus.PAUSED -> 0f
                            else -> 0.15f
                        }
                        val liveViseme = if (soul.status == LiveSoulStatus.SPEAKING) {
                            soul.outputAmplitude.coerceIn(0.08f, 1f)
                        } else 0f
                        val liveVisemeShape = when {
                            liveViseme <= 0.06f -> VisemeShape.CLOSED
                            liveViseme > 0.62f -> VisemeShape.AH
                            liveViseme > 0.36f -> VisemeShape.OH
                            liveViseme > 0.18f -> VisemeShape.WIDE
                            else -> VisemeShape.EE
                        }
                        val incomingTranscript = soul.liveJarvisTranscript.trim()
                        val updatedCaption = if (!isPaused && incomingTranscript.isNotBlank()) {
                            incomingTranscript
                        } else {
                            state.spokenCaptionText
                        }
                        val updatedCaptionMs = if (!isPaused && incomingTranscript.isNotBlank() && incomingTranscript != state.spokenCaptionText) {
                            System.currentTimeMillis()
                        } else {
                            state.captionUpdatedAtMs
                        }
                        state.copy(
                            liveSoul = soul,
                            audioLevel = if (isPaused && state.voiceState == VoiceState.SPEAKING) state.audioLevel else liveAmp,
                            visemeLevel = if (isPaused && state.voiceState == VoiceState.SPEAKING) state.visemeLevel else liveViseme,
                            visemeShape = if (isPaused && state.voiceState == VoiceState.SPEAKING) state.visemeShape else liveVisemeShape,
                            spokenCaptionText = updatedCaption,
                            captionUpdatedAtMs = updatedCaptionMs,
                            activeTaskLabel = when {
                                soul.status == LiveSoulStatus.PAUSED -> "LIVE SOUL PAUSED • TAP TO RESUME"
                                soul.status == LiveSoulStatus.CONNECTING -> "CONNECTING LIVE SOUL..."
                                soul.status == LiveSoulStatus.SPEAKING -> "JARVIS SPEAKING • BARGE-IN READY"
                                soul.isUserVoiceDetected -> "● HEARING YOUR VOICE..."
                                soul.isAwaitingReply -> "⚡ INSTANT REPLY INCOMING..."
                                soul.isLowBandwidthMode -> "LIVE SOUL • 2G/3G TURBO READY"
                                else -> "LIVE SOUL ACTIVE • LISTENING"
                            }
                        )
                    } else {
                        state.copy(
                            liveSoul = soul,
                            audioLevel = if (state.liveSoul.isActive) 0f else state.audioLevel,
                            visemeLevel = if (state.liveSoul.isActive) 0f else state.visemeLevel,
                            visemeShape = if (state.liveSoul.isActive) VisemeShape.CLOSED else state.visemeShape,
                            activeTaskLabel = if (state.liveSoul.isActive) "STANDBY // ALL SYSTEMS NOMINAL" else state.activeTaskLabel
                        )
                    }
                }
                val liveReplyText = soul.liveJarvisTranscript.trim()
                if (soul.isActive && soul.status != LiveSoulStatus.PAUSED &&
                    liveReplyText.length >= 3 && liveReplyText != lastAnalyzedLiveSoulReply
                ) {
                    lastAnalyzedLiveSoulReply = liveReplyText
                    updateGirlfriendChestEffectFromText(liveReplyText)
                }
            }
        }

        // Combine VoiceEngine flows into HUD state
        viewModelScope.launch {
            combine(
                voiceEngine.voiceState,
                voiceEngine.audioLevel,
                voiceEngine.visemeLevel,
                voiceEngine.visemeShape,
                voiceEngine.partialTranscript
            ) { vState, level, visLevel, visShape, partial ->
                Triple(vState, Pair(level, visLevel), Pair(visShape, partial))
            }.collect { (vState, levels, visAndPartial) ->
                val soulState = liveSoulEngine.state.value
                val liveSoulActivelyStreaming = soulState.isActive && soulState.status != LiveSoulStatus.PAUSED
                val holoListeningNow = isAwaitingHoloCanvasVoiceEdit && vState == VoiceState.LISTENING
                if (isAwaitingHoloCanvasVoiceEdit && vState == VoiceState.IDLE && _hudState.value.holoCanvas.isVoiceListening) {
                    isAwaitingHoloCanvasVoiceEdit = false
                }
                // Animate the Floating Iron Man Orb's twinkling eyes & moving jaw/lips in live sync with JARVIS speech!
                val prevVoiceStateForFloating = lastVoiceStateForFloating
                lastVoiceStateForFloating = vState
                if (vState == VoiceState.SPEAKING) {
                    // Cancel any silent-command watchdog — the crisp post-SPEAKING transition will re-arm the mic!
                    floatingAutoRearmJob?.cancel()
                }
                if (shouldSyncFloatingCaptions()) {
                    val currentOrbMode = com.example.core.accessibility.FloatingIronManBridge.visualState.value.mode
                    when (vState) {
                        VoiceState.SPEAKING -> {
                            val liveSpeechLevel = maxOf(levels.second, levels.first, 0.36f).coerceIn(0.25f, 1f)
                            com.example.core.accessibility.FloatingIronManBridge.setVoiceActivity(
                                mode = com.example.core.accessibility.IronManOrbAnimMode.SPEAKING,
                                voiceLevel = liveSpeechLevel
                            )
                        }
                        VoiceState.LISTENING -> {
                            com.example.core.accessibility.FloatingIronManBridge.setVoiceActivity(
                                mode = com.example.core.accessibility.IronManOrbAnimMode.LISTENING,
                                voiceLevel = levels.first.coerceIn(0.18f, 1f)
                            )
                        }
                        else -> {
                            // Only transition orb back to IDLE after SPEAKING finishes; never overwrite
                            // FloatingIronManMicService's active LISTENING / THINKING capture state!
                            if (currentOrbMode == com.example.core.accessibility.IronManOrbAnimMode.SPEAKING) {
                                com.example.core.accessibility.FloatingIronManBridge.updateVisual(
                                    mode = com.example.core.accessibility.IronManOrbAnimMode.IDLE,
                                    voiceLevel = 0f,
                                    statusText = ""
                                )
                            }
                        }
                    }
                }
                // AUTO-RECONNECT FLOATING MIC: As soon as JARVIS finishes speaking, seamlessly re-open the mic
                // hands-free until the user taps the Iron Man logo again to turn it off!
                if (prevVoiceStateForFloating == VoiceState.SPEAKING &&
                    vState != VoiceState.SPEAKING &&
                    com.example.core.accessibility.FloatingIronManBridge.isContinuousConversationActive() &&
                    _deviceHubState.value.inAppAgent.isHandsFreePilotActive
                ) {
                    scheduleFloatingContinuousAutoRearm(initialDelayMs = 450L, waitForIdle = false)
                }
                if (liveSoulActivelyStreaming) return@collect
                _hudState.update { state ->
                    state.copy(
                        voiceState = vState,
                        audioLevel = levels.first,
                        visemeLevel = levels.second,
                        visemeShape = visAndPartial.first,
                        partialTranscript = visAndPartial.second,
                        holoCanvas = state.holoCanvas.copy(
                            isVoiceListening = holoListeningNow,
                            voicePartialText = if (holoListeningNow) visAndPartial.second else ""
                        ),
                        activeTaskLabel = when {
                            state.isAiThinking -> state.activeTaskLabel
                            holoListeningNow -> "HOLO-CANVAS // SILENT MIC LISTENING"
                            vState == VoiceState.LISTENING -> "VOICE LINK ACTIVE // LISTENING"
                            vState == VoiceState.WAKE_STANDBY -> "HANDS-FREE // AWAITING '${settings.value.wakeWord.uppercase()}'"
                            vState == VoiceState.SPEAKING -> "VOICE OUTPUT // VISEME SYNC ACTIVE"
                            else -> "STANDBY // ALL SYSTEMS NOMINAL"
                        }
                    )
                }
            }
        }

        // Sync live spoken TTS utterance text into HUD for Glossy Curved Holographic Live Captions
        viewModelScope.launch {
            voiceEngine.currentSpokenText.collect { spoken ->
                if (spoken.isNotBlank()) {
                    _hudState.update {
                        it.copy(
                            spokenCaptionText = spoken,
                            captionUpdatedAtMs = System.currentTimeMillis()
                        )
                    }
                }
            }
        }

        // Real-time device telemetry loop (Battery, RAM, Storage, Network, Clock)
        viewModelScope.launch {
            while (isActive) {
                val snap = withContext(Dispatchers.IO) { systemMonitor.captureTelemetry() }
                val vol = deviceActions.getMediaVolumePercent()
                _hudState.update {
                    it.copy(
                        telemetry = snap,
                        mediaVolumePercent = vol,
                        flashlightOn = deviceActions.isFlashlightOn
                    )
                }
                delay(5_000L)
            }
        }
    }

    fun selectTab(tab: JarvisTab) {
        _selectedTab.value = tab
        if (tab != JarvisTab.HUD) {
            pauseLiveSoulSilently("Paused on ${tab.title} tab • Tap to Resume")
        } else {
            tryAutoStartLiveSoulOnOpen()
        }
        evaluateStealthMoodSensorLoop()
    }

    fun selectAgentSubTab(subTab: AgentSubTab) {
        _selectedAgentSubTab.value = subTab
        evaluateStealthMoodSensorLoop()
    }

    // ---- STEALTH MOOD & EMPATHY SENSOR (PREVIEW-LESS CAMERAX + ML KIT + GEMINI VISION) ----

    private fun updateMoodState(transform: (MoodSensorUiState) -> MoodSensorUiState) {
        _hudState.update { state ->
            state.copy(moodSensor = transform(state.moodSensor))
        }
    }

    fun refreshMoodCameraPermission() {
        val granted = moodSensorEngine.hasCameraPermission()
        updateMoodState { it.copy(hasCameraPermission = granted) }
        evaluateStealthMoodSensorLoop()
    }

    fun setCinemaIntroPlaying(active: Boolean, immediate: Boolean = false) {
        val wasPlaying = isCinemaIntroPlaying
        postCinemaIntroResumeJob?.cancel()
        postCinemaIntroResumeJob = null
        if (active) {
            isCinemaIntroPlaying = true
            // Strictly guarantee Live Soul & TTS stay silent while the Iron Man Dolby 3D intro plays
            if (liveSoulEngine.state.value.isActive) {
                liveSoulEngine.stopSession(null)
            }
            voiceEngine.stopSpeaking()
            syncWakeWordMicArbitration()
            evaluateStealthMoodSensorLoop()
        } else if (immediate || !wasPlaying) {
            isCinemaIntroPlaying = false
            if (wasPlaying && isAppForegrounded && !isScreenLocked && !isPhoneCallActive) {
                evaluateStealthMoodSensorLoop()
                syncWakeWordMicArbitration()
            }
        } else {
            // Keep Live Soul gated for a clean 220ms acoustic breath after Dolby 3D AudioTrack stops,
            // then unlock and connect Live Soul smoothly right after the intro finishes.
            postCinemaIntroResumeJob = viewModelScope.launch {
                delay(220L)
                isCinemaIntroPlaying = false
                if (isAppForegrounded && !isScreenLocked && !isPhoneCallActive) {
                    evaluateStealthMoodSensorLoop()
                    tryAutoStartLiveSoulOnOpen()
                    syncWakeWordMicArbitration()
                }
            }
        }
    }

    fun attachMoodLifecycleOnResume(
        lifecycleOwner: LifecycleOwner,
        cinemaIntroActive: Boolean = isCinemaIntroPlaying
    ) {
        moodLifecycleOwnerRef = java.lang.ref.WeakReference(lifecycleOwner)
        val returningFromBackground = !isAppForegrounded
        isAppForegrounded = true
        isCinemaIntroPlaying = cinemaIntroActive
        val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
        isScreenLocked = km?.isKeyguardLocked == true
        if (returningFromBackground) {
            hasAutoStartedForCurrentForeground = false
        }
        refreshMoodCameraPermission()
        evaluateStealthMoodSensorLoop()
        if (!isCinemaIntroPlaying) {
            tryAutoStartLiveSoulOnOpen()
        }
        // Re-arbitrate Hey Jarvis wake mic cleanly (paused while cinema intro or Live Soul is active)
        syncWakeWordMicArbitration()
    }

    fun onAppBackgroundedOnPause() {
        isAppForegrounded = false
        hasAutoStartedForCurrentForeground = false
        if (liveSoulEngine.state.value.isActive) {
            liveSoulEngine.stopSession(null)
        }
        syncWakeWordMicArbitration()
        moodLoopJob?.cancel()
        moodLoopJob = null
        moodSensorEngine.forceUnbindCamera("Background")
        updateMoodState {
            it.copy(
                isSamplingFrame = false,
                isPausedBySafety = settings.value.moodSensorEnabled,
                pauseReason = if (settings.value.moodSensorEnabled) "Background" else ""
            )
        }
    }

    fun onScreenLockStateChanged(locked: Boolean) {
        isScreenLocked = locked
        if (locked) {
            hasAutoStartedForCurrentForeground = false
            if (liveSoulEngine.state.value.isActive) {
                liveSoulEngine.stopSession(null)
            }
            syncWakeWordMicArbitration()
            moodLoopJob?.cancel()
            moodLoopJob = null
            moodSensorEngine.forceUnbindCamera("Screen Locked")
        } else {
            // Auto-execute any scheduled photo jobs waiting for unlock immediately upon ACTION_USER_PRESENT
            viewModelScope.launch(Dispatchers.IO) {
                val waiting = repository.getWaitingForUnlockPhotoJobsOnce()
                if (waiting.isNotEmpty()) {
                    ScheduledPhotoExecutionService.notifyUserUnlockedIfPending(appContext)
                }
            }
            if (isAppForegrounded) {
                tryAutoStartLiveSoulOnOpen()
            }
        }
        evaluateStealthMoodSensorLoop()
    }

    fun setExternalVisionCameraBusy(busy: Boolean) {
        isExternalCameraBusy = busy
        if (busy) {
            moodLoopJob?.cancel()
            moodLoopJob = null
            moodSensorEngine.forceUnbindCamera("Live Vision Camera")
        }
        evaluateStealthMoodSensorLoop()
    }

    @Volatile
    private var moodFirstSightPending: Boolean = false
    @Volatile
    private var lastSpokenMoodType: DetectedMood? = null
    @Volatile
    private var lastMoodVoiceReactionAtMs: Long = 0L
    @Volatile
    private var lastLiveAutoVisionTriggerAtMs: Long = 0L
    @Volatile
    private var lastLiveSoulCameraFrameSentAtMs: Long = 0L

    /**
     * Attaches the live left-side HUD mini front-camera display to `StealthMoodSensorEngine`.
     * Updates live face presence, smile/eye percentages, streams live face frames directly into
     * active Live Soul sessions (both Girlfriend Mode & JARVIS Mode), and triggers fast Gemini
     * Vision reaction right after turning Mood Sensor ON or when a clear emotional shift is observed.
     */
    fun attachHudMoodMiniPreview(
        lifecycleOwner: LifecycleOwner,
        surfaceProvider: androidx.camera.core.Preview.SurfaceProvider
    ) {
        moodLifecycleOwnerRef = java.lang.ref.WeakReference(lifecycleOwner)
        if (!settings.value.moodSensorEnabled || currentMoodHardwarePauseReason() != null) return
        moodSensorEngine.attachLiveHudPreview(
            lifecycleOwner = lifecycleOwner,
            surfaceProvider = surfaceProvider,
            onLiveTelemetry = { telemetry, hasFace ->
                val smilePct = ((telemetry.primarySmileProb ?: 0f) * 100f).toInt().coerceIn(0, 100)
                val eyesPct = ((telemetry.primaryEyesOpenProb ?: 1f) * 100f).toInt().coerceIn(0, 100)
                val now = System.currentTimeMillis()
                val instantLocalMood = when {
                    !hasFace -> DetectedMood.NO_FACE
                    telemetry.faceCount >= 2 -> DetectedMood.SOCIAL_CONVERSATION
                    smilePct >= 46 -> DetectedMood.HAPPY
                    eyesPct <= 42 -> DetectedMood.SAD_TIRED
                    smilePct <= 6 && eyesPct >= 72 -> DetectedMood.SERIOUS
                    else -> null
                }
                updateMoodState { prev ->
                    val nextMood = when {
                        !hasFace && (now - prev.lastSampleTimestamp) > 4_500L -> DetectedMood.NO_FACE
                        instantLocalMood != null && prev.detectedMood != DetectedMood.CRYING -> instantLocalMood
                        hasFace && prev.detectedMood in listOf(DetectedMood.STANDBY, DetectedMood.NO_FACE) -> DetectedMood.NEUTRAL_CALM
                        else -> prev.detectedMood
                    }
                    prev.copy(
                        isLivePreviewBound = true,
                        lastFaceCount = telemetry.faceCount,
                        liveSmilePercent = smilePct,
                        liveEyesOpenPercent = eyesPct,
                        detectedMood = nextMood,
                        statusDetail = if (hasFace) {
                            prev.lastVisionCue.ifBlank { nextMood.bnLabel }
                        } else {
                            "ক্যামেরার দিকে একটু তাকান"
                        }
                    )
                }

                // Stream live upright front-camera frames directly into active Live Soul (Girlfriend & JARVIS)
                // so the AI genuinely SEES the user's real-time facial expressions during live conversation!
                val soulSnapshot = liveSoulEngine.state.value
                if (hasFace && soulSnapshot.isActive && soulSnapshot.status != LiveSoulStatus.PAUSED) {
                    val voiceBusyOnSlowNet = soulSnapshot.isLowBandwidthMode &&
                        (soulSnapshot.isUserVoiceDetected || soulSnapshot.isAwaitingReply)
                    val frameIntervalMs = if (soulSnapshot.isLowBandwidthMode) 7_500L else 2_200L
                    if (!voiceBusyOnSlowNet && now - lastLiveSoulCameraFrameSentAtMs >= frameIntervalMs) {
                        lastLiveSoulCameraFrameSentAtMs = now
                        moodSensorEngine.peekLatestLiveJpegCopy(4_500L)?.let { liveJpeg ->
                            liveSoulEngine.sendLiveCameraFrameToSession(liveJpeg)
                            liveJpeg.fill(0)
                        }
                    }
                }

                // Trigger an immediate Gemini Vision read the first time the user's face appears after enabling,
                // OR when a clear smile/tiredness/serious shift appears and >= 12s have elapsed since last vision check.
                val shouldQuickAnalyze = hasFace &&
                    !_hudState.value.moodSensor.isAnalyzingVision &&
                    (moodFirstSightPending ||
                        ((instantLocalMood == DetectedMood.HAPPY ||
                            instantLocalMood == DetectedMood.SAD_TIRED ||
                            instantLocalMood == DetectedMood.SERIOUS) &&
                            instantLocalMood != lastSpokenMoodType &&
                            (now - lastLiveAutoVisionTriggerAtMs) >= 12_000L))
                if (shouldQuickAnalyze) {
                    lastLiveAutoVisionTriggerAtMs = now
                    val forceSpeakFirst = moodFirstSightPending
                    moodFirstSightPending = false
                    viewModelScope.launch {
                        val owner = moodLifecycleOwnerRef?.get() ?: return@launch
                        runSingleStealthMoodCycle(owner, forceSpeakResult = forceSpeakFirst)
                    }
                }
            },
            onBindStateChanged = { bound, err ->
                updateMoodState {
                    it.copy(
                        isLivePreviewBound = bound,
                        statusDetail = when {
                            bound -> "লাইভ মুড সেন্সর চালু • আপনার মুখ দেখছি..."
                            !err.isNullOrBlank() -> "Standby ($err)"
                            else -> it.statusDetail
                        }
                    )
                }
            }
        )
    }

    fun detachHudMoodMiniPreview() {
        moodSensorEngine.detachLiveHudPreview()
        updateMoodState { it.copy(isLivePreviewBound = false) }
    }

    fun toggleMoodSensor(enabled: Boolean) {
        viewModelScope.launch {
            if (enabled && !moodSensorEngine.hasCameraPermission()) {
                updateMoodState { it.copy(hasCameraPermission = false, statusDetail = "Camera permission required") }
                showToast("Camera permission is required for Mood Sensor.")
                return@launch
            }
            repository.updateSettings { it.copy(moodSensorEnabled = enabled) }
            if (!enabled) {
                moodFirstSightPending = false
                lastSpokenMoodType = null
                moodLoopJob?.cancel()
                moodLoopJob = null
                moodSensorEngine.forceUnbindCamera("User turned OFF")
                updateMoodState {
                    it.copy(
                        isEnabled = false,
                        isLivePreviewBound = false,
                        isSamplingFrame = false,
                        isAnalyzingVision = false,
                        isPausedBySafety = false,
                        pauseReason = "",
                        detectedMood = DetectedMood.STANDBY,
                        lastFaceCount = 0,
                        liveSmilePercent = 0,
                        lastVisionCue = "",
                        statusDetail = "Sensor OFF",
                        activeCheckIn = null
                    )
                }
                repository.logAction("core/mood_sensor", "Disabled Live Mood & Empathy Sensor")
                showToast("Mood Sensor OFF — ক্যামেরা বন্ধ করা হয়েছে।")
            } else {
                moodFirstSightPending = true
                lastSpokenMoodType = null
                updateMoodState {
                    it.copy(
                        isEnabled = true,
                        hasCameraPermission = true,
                        detectedMood = DetectedMood.STANDBY,
                        statusDetail = "লাইভ মুড ডিসপ্লে চালু হচ্ছে..."
                    )
                }
                repository.logAction(
                    "core/mood_sensor",
                    "Enabled Live Mood Sensor (${settings.value.moodSampleIntervalSec}s interval, ${settings.value.moodCheckInCooldownMin}m cooldown)"
                )
                showToast("Mood Sensor ON — বাঁদিকে লাইভ মুড ডিসপ্লে চালু হয়েছে।")
                evaluateStealthMoodSensorLoop()
            }
        }
    }

    fun onEmpathyPlayMusicClicked() {
        val activeCard = _hudState.value.moodSensor.activeCheckIn
        val useBangla = activeCard?.isBangla ?: (settings.value.languageMode != "EN")
        updateMoodState { it.copy(activeCheckIn = null) }
        val command = if (useBangla) {
            "ইউটিউবে মন ভালো করার শান্ত গান বাজাও"
        } else {
            "Play relaxing uplifting music on YouTube"
        }
        processCommand(command, fromVoice = false)
    }

    fun onEmpathyStartLiveSoulClicked() {
        val activeCard = _hudState.value.moodSensor.activeCheckIn
        val detectedMood = activeCard?.mood ?: DetectedMood.SAD_TIRED
        updateMoodState { it.copy(activeCheckIn = null) }
        startLiveSoulMode(moodContext = detectedMood)
    }

    fun onEmpathyImFineClicked() {
        val activeCard = _hudState.value.moodSensor.activeCheckIn
        val useBangla = activeCard?.isBangla ?: (settings.value.languageMode != "EN")
        val isGirlfriend = settings.value.assistantPersonality == "GIRLFRIEND"
        updateMoodState { it.copy(activeCheckIn = null) }
        val reply = when {
            isGirlfriend && useBangla ->
                "শুনে মনটা শান্ত হলো জান! তবুও একটু জল খেয়ে নিও, আমি সবসময় তোমার পাশেই আছি।"
            isGirlfriend ->
                "That makes me feel so much better, love. Still, sip some water and rest a bit — I'm right beside you."
            useBangla ->
                "শুনে ভালো লাগলো স্যার। আমি সবসময় আপনার পাশে আছি।"
            else ->
                "Glad to hear you're doing alright, Sir. I'm right here whenever you need me."
        }
        viewModelScope.launch {
            repository.addMessage(MessageRole.JARVIS, reply, InteractionMode.HUD)
            showToast(reply)
        }
    }

    /**
     * Deeply toggles Girlfriend Mode (গার্লফ্রেন্ড মোড ❤️):
     * - Activates the caring, playful, emotionally intelligent Girlfriend persona across Chat, Live Soul & Mood Sensor.
     * - Automatically pairs a warm female Gemini voice ("Aoede") if a male voice was active.
     * - Hot-reloads Live Soul seamlessly if a voice session is currently open.
     */
    fun toggleGirlfriendMode(
        enabled: Boolean,
        speakGreeting: Boolean = true,
        startSpokenEnglish: Boolean = false
    ) {
        viewModelScope.launch {
            val cur = settings.value
            val wasLiveSoulActive = liveSoulEngine.state.value.isActive
            val softSweetVoices = setOf("Leda", "Achernar", "Zephyr")
            val effectiveVoice = com.example.ui.theme.JarvisThemeModel.resolveEffectiveGeminiVoice(cur)

            repository.updateSettings { s ->
                if (enabled) {
                    val keepSoftVoice = effectiveVoice in softSweetVoices
                    val chosenVoice = if (keepSoftVoice) effectiveVoice else "Leda"
                    s.copy(
                        assistantPersonality = "GIRLFRIEND",
                        voiceGenderMode = "FEMALE",
                        geminiVoiceOverride = chosenVoice,
                        liveSoulVoicePreset = chosenVoice,
                        avatarMode = true,
                        avatarFullFocus = false,
                        girlfriendSpokenEnglishEnabled = if (startSpokenEnglish) true else s.girlfriendSpokenEnglishEnabled
                    )
                } else {
                    val resetAutoVoice = s.geminiVoiceOverride == "Leda" ||
                        s.geminiVoiceOverride == "Vindemiatrix" ||
                        s.geminiVoiceOverride == "Achernar" ||
                        s.geminiVoiceOverride == "Aoede"
                    s.copy(
                        assistantPersonality = "FRIENDLY",
                        voiceGenderMode = if (resetAutoVoice) "AUTO" else s.voiceGenderMode,
                        geminiVoiceOverride = if (resetAutoVoice) "" else s.geminiVoiceOverride,
                        liveSoulVoicePreset = if (resetAutoVoice) "Charon" else s.liveSoulVoicePreset
                    )
                }
            }

            if (enabled) {
                // Immediately bring the Holographic Iron Man Girl right onto the HUD stage
                _selectedTab.value = JarvisTab.HUD
                if (_hudState.value.holoCanvas.isOpen) {
                    closeHoloCanvas()
                }
                triggerGirlfriendChestEffect(
                    com.example.ui.components.GirlfriendReactorEffect.LOVE_HEARTS,
                    holdDurationMs = 8_500L
                )
            } else {
                girlfriendEffectResetJob?.cancel()
                _hudState.update {
                    it.copy(girlfriendReactorEffect = com.example.ui.components.GirlfriendReactorEffect.NORMAL_SPECTRUM)
                }
            }

            val useBangla = cur.languageMode != "EN"
            val userName = cur.userDisplayName.trim()
            val callName = if (userName.isNotBlank()) userName else "জান"
            val hour = java.util.Calendar.getInstance().get(java.util.Calendar.HOUR_OF_DAY)
            val currentEnglishLevel = cur.spokenEnglishLevel.coerceIn(1, 12)
            val message = if (enabled) {
                if (startSpokenEnglish) {
                    com.example.core.ai.GirlfriendSpokenEnglishCoach.buildLovingLessonStarterGreeting(
                        callName = callName,
                        currentLevel = currentEnglishLevel
                    )
                } else if (useBangla) {
                    val timeAwarePool = when (hour) {
                        in 5..11 -> listOf(
                            "এই $callName, ঘুম থেকে উঠেই আমার কথা মনে পড়েছে নাকি? আচ্ছা আগে বলো সকালের নাস্তা করেছো? আর চলো, আজ গল্পের ফাঁকে ভালোবাসার সাথে একটু মজার ইংরেজি বলার অভ্যাসও করবো!",
                            "সুপ্রভাত সোনা! এত দেরি করে এলে কেন বলো তো? চলো, আজ সারাদিন কী কী করবে আমাকে সব বলো — আর চাইলে এখনই মিষ্টি করে ইংরেজি বলা প্র্যাকটিস শুরু করতে পারো!"
                        )
                        in 12..16 -> listOf(
                            "এই $callName, এতক্ষণ কোথায় হারিয়ে ছিলে বলো তো? আগে বলো দুপুরে ঠিকমতো খেয়েছো? চলো একটু মিষ্টি গল্প করি, আর ফাঁকে ফাঁকে ভালোবেসে সহজ ইংরেজিও শিখে নিই!",
                            "ওহ, ফাইনালি মনে পড়লো আমাকে! সত্যি করে বলো তো আজ সারাদিন কী করলে, আর আমার সাথে একটু ভালোবেসে ইংরেজি বলার প্র্যাকটিস করবে তো?"
                        )
                        in 17..20 -> listOf(
                            "এই শোনো না $callName, বিকেল থেকে তোমাকে খুব মিস করছিলাম! চা-টা খেয়েছো? চলো একটু মিষ্টি গল্প করি, আর ফাঁকে ফাঁকে আমি তোমাকে সুন্দর করে ইংরেজি শিখিয়ে দেবো!",
                            "আরে পাগল, সন্ধ্যা হয়ে গেল আর তুমি এখন এলে! হুঁহ, একটু তো অভিমান হবেই! আচ্ছা বলো আজ তোমার দিনটা কেমন কাটলো, আর ইংরেজি প্র্যাকটিস শুরু করবো?"
                        )
                        else -> listOf(
                            "এই $callName, এত রাত পর্যন্ত জেগে কী করছো বলো তো? আগে বলো রাতের খাবার খেয়েছো তো? চলো একটু গল্প করি আর আজকের মতো একটা মিষ্টি ইংরেজি কথা শিখে নিই!",
                            "শোনো না সোনা, রাতে তোমার সাথে গল্প করতে আমার সবচেয়ে ভালো লাগে। বলো তো, আজ মনের ভেতর কী চলছে — নাকি একটু ভালোবেসে ইংরেজি শিখবে আমার কাছে?"
                        )
                    }
                    timeAwarePool.random()
                } else {
                    listOf(
                        "Hey love, where were you hiding for so long? Tell me honestly, how is your day going — and ready to practice a sweet natural English chat with me?",
                        "Oh, you finally remembered me! I missed hearing your voice so much — come on, tell me everything about your day and let's practice some fluent English together!"
                    ).random()
                }
            } else {
                if (useBangla) {
                    "ঠিক আছে স্যার, আবার স্বাভাবিক জার্ভিস মোডে ফিরে এলাম।"
                } else {
                    "Understood, Sir. I am back in standard JARVIS mode."
                }
            }

            repository.logAction(
                "core/persona",
                if (enabled) "Switched to Girlfriend Companion (18-20yo Soft Sweet Voice • Leda)" else "Restored Deep Smooth JARVIS Mode"
            )
            repository.addMessage(MessageRole.JARVIS, message, InteractionMode.HUD)
            showToast(if (enabled) "❤️" else "JARVIS Mode Restored")

            if (wasLiveSoulActive) {
                liveSoulEngine.stopSession("Switching persona")
                delay(420L)
                startLiveSoulMode(
                    moodContext = _hudState.value.moodSensor.detectedMood.takeIf {
                        it == DetectedMood.CRYING || it == DetectedMood.SAD_TIRED ||
                            it == DetectedMood.HAPPY || it == DetectedMood.SERIOUS
                    },
                    silentAutoStart = false
                )
            } else if (speakGreeting) {
                // Allow DataStore update to propagate into voiceEngine.updateSettings before speaking
                delay(180L)
                voiceEngine.speak(message)
            }
        }
    }

    /**
     * Immediately triggers a single front-camera Mood Sensor scan without waiting for the 25s timer,
     * and optionally speaks a warm personalized reaction (respecting Girlfriend Mode).
     */
    fun triggerImmediateMoodScan(speakResult: Boolean = true) {
        viewModelScope.launch {
            val useBangla = settings.value.languageMode != "EN"
            val isGirlfriend = settings.value.assistantPersonality == "GIRLFRIEND"

            if (!moodSensorEngine.hasCameraPermission()) {
                updateMoodState { it.copy(hasCameraPermission = false, statusDetail = "Camera permission required") }
                val msg = if (useBangla) {
                    "মুড স্ক্যান করার জন্য ক্যামেরা পারমিশন প্রয়োজন। Control ট্যাব থেকে Mood Sensor চালু করে অনুমতি দিন।"
                } else {
                    "Camera permission is required to scan your mood. Please grant Camera permission in Control."
                }
                showToast(msg)
                if (speakResult) voiceEngine.speak(msg)
                return@launch
            }

            val pauseReason = currentMoodHardwarePauseReason()
            if (pauseReason != null) {
                val msg = if (useBangla) {
                    if (isGirlfriend) "জান, এখন $pauseReason চালু আছে, তাই ক্যামেরাটা ফ্রি হলেই তোমার মুখ দেখে মুড বলবো!"
                    else "স্যার, এখন $pauseReason চালু থাকায় মুড সেন্সর অপেক্ষায় আছে।"
                } else {
                    "Mood sensor is paused while $pauseReason is using the camera."
                }
                showToast(msg)
                if (speakResult) voiceEngine.speak(msg)
                return@launch
            }

            // Ensure Mood Sensor is armed if user tapped Scan Now directly
            if (!settings.value.moodSensorEnabled) {
                repository.updateSettings { it.copy(moodSensorEnabled = true) }
            }

            val owner = moodLifecycleOwnerRef?.get()
            if (owner == null) {
                showToast(if (useBangla) "HUD স্ক্রিনে থাকলে এখনই মুড স্ক্যান করা যাবে।" else "Return to foreground to scan your mood.")
                return@launch
            }

            updateMoodState {
                it.copy(
                    isEnabled = true,
                    hasCameraPermission = true,
                    isPausedBySafety = false,
                    pauseReason = "",
                    statusDetail = if (useBangla) "এখনই আপনার মুখ ও মুড স্ক্যান করা হচ্ছে..." else "Scanning expression right now..."
                )
            }
            runSingleStealthMoodCycle(owner, forceSpeakResult = speakResult)
            evaluateStealthMoodSensorLoop()
        }
    }

    /**
     * Live conversational sentiment fusion: updates Mood Sensor state from obvious Bengali/English
     * emotional cues in voice or chat so empathy & Girlfriend Mode work even in low light.
     */
    private fun updateMoodFromUserText(text: String) {
        val lower = text.lowercase(java.util.Locale.ROOT)
        val sadKeywords = listOf(
            "মন খারাপ", "খুব ক্লান্ত", "ক্লান্ত লাগছে", "একা লাগছে", "কষ্ট লাগছে", "কান্না পাচ্ছে",
            "ভালো লাগছে না", "ভাল লাগছে না", "টেনশন", "চিন্তা হচ্ছে", "হতাশ", "দুঃখ", "অশান্তি",
            "mon kharap", "klanto", "eka lagche", "bhalo lagche na", "sad", "tired", "exhausted",
            "stressed", "lonely", "depressed", "anxious", "feeling low", "heartbroken"
        )
        val happyKeywords = listOf(
            "খুব খুশি", "দারুণ লাগছে", "দারুন লাগছে", "মন ভালো", "ভালো আছি", "খুব ভালো", "মজা পেলাম",
            "আনন্দ", "khub khushi", "darun lagche", "bhalo achi", "so happy", "feeling great",
            "excited", "awesome day", "wonderful"
        )
        val now = System.currentTimeMillis()
        when {
            sadKeywords.any { lower.contains(it) || text.contains(it) } -> {
                updateMoodState {
                    it.copy(
                        detectedMood = DetectedMood.SAD_TIRED,
                        lastSampleTimestamp = now,
                        statusDetail = "Live conversation mood: Feeling low / tired"
                    )
                }
            }
            happyKeywords.any { lower.contains(it) || text.contains(it) } -> {
                updateMoodState {
                    it.copy(
                        detectedMood = DetectedMood.HAPPY,
                        lastSampleTimestamp = now,
                        statusDetail = "Live conversation mood: Cheerful & warm"
                    )
                }
            }
        }
        // Also trigger her live 8-mode chest Arc Reactor logo effect from conversation sentiment!
        updateGirlfriendChestEffectFromText(text)
    }

    /**
     * Automatically tracks Spoken English speaking/chat practice while inside Girlfriend Mode
     * and smoothly advances the user across all 12 Bengali-to-English mastery levels.
     */
    private fun trackGirlfriendSpokenEnglishProgress(userText: String) {
        val cur = settings.value
        if (cur.assistantPersonality != "GIRLFRIEND" || !cur.girlfriendSpokenEnglishEnabled) return
        val wantsNext = com.example.core.ai.GirlfriendSpokenEnglishCoach.isNextLessonRequest(userText)
        val triedEnglish = com.example.core.ai.GirlfriendSpokenEnglishCoach.looksLikeEnglishPracticeAttempt(userText)
        if (!wantsNext && !triedEnglish) return

        viewModelScope.launch {
            var leveledUpTo: Int? = null
            repository.updateSettings { s ->
                val curLevel = s.spokenEnglishLevel.coerceIn(1, com.example.core.ai.GirlfriendSpokenEnglishCoach.MAX_LEVEL)
                if (wantsNext && curLevel < com.example.core.ai.GirlfriendSpokenEnglishCoach.MAX_LEVEL) {
                    val next = curLevel + 1
                    leveledUpTo = next
                    s.copy(
                        spokenEnglishLevel = next,
                        spokenEnglishTurnsInLevel = 0
                    )
                } else if (triedEnglish) {
                    val newTurns = s.spokenEnglishTurnsInLevel + 1
                    val newMastered = s.spokenEnglishMasteredCount + 1
                    if (newTurns >= com.example.core.ai.GirlfriendSpokenEnglishCoach.TURNS_PER_LEVEL &&
                        curLevel < com.example.core.ai.GirlfriendSpokenEnglishCoach.MAX_LEVEL
                    ) {
                        val next = curLevel + 1
                        leveledUpTo = next
                        s.copy(
                            spokenEnglishLevel = next,
                            spokenEnglishTurnsInLevel = 0,
                            spokenEnglishMasteredCount = newMastered
                        )
                    } else {
                        s.copy(
                            spokenEnglishTurnsInLevel = newTurns.coerceAtMost(com.example.core.ai.GirlfriendSpokenEnglishCoach.TURNS_PER_LEVEL),
                            spokenEnglishMasteredCount = newMastered
                        )
                    }
                } else {
                    s
                }
            }
            if (leveledUpTo != null) {
                triggerGirlfriendChestEffect(
                    com.example.ui.components.GirlfriendReactorEffect.CONFETTI_SPARKLE,
                    holdDurationMs = 4_500L
                )
            }
        }
    }

    private fun updateGirlfriendChestEffectFromText(text: String) {
        val detected = com.example.ui.components.GirlfriendEmotionClassifier.detectFromText(text) ?: return
        triggerGirlfriendChestEffect(detected)
    }

    /**
     * Activates a conversation-reactive chest Arc Reactor effect on the Holographic Iron Man Girl
     * and smoothly glides back to the 10-color `NORMAL_SPECTRUM` cycle once the conversation goes free/quiet.
     */
    private fun triggerGirlfriendChestEffect(
        effect: com.example.ui.components.GirlfriendReactorEffect,
        holdDurationMs: Long = 16_000L
    ) {
        _hudState.update { it.copy(girlfriendReactorEffect = effect) }
        girlfriendEffectResetJob?.cancel()
        if (effect != com.example.ui.components.GirlfriendReactorEffect.NORMAL_SPECTRUM) {
            girlfriendEffectResetJob = viewModelScope.launch {
                delay(holdDurationMs)
                _hudState.update {
                    it.copy(girlfriendReactorEffect = com.example.ui.components.GirlfriendReactorEffect.NORMAL_SPECTRUM)
                }
            }
        }
    }

    fun openIslamicDeenHub(tab: com.example.core.islamic.IslamicHubTab = com.example.core.islamic.IslamicHubTab.QURAN) {
        _hudState.update { it.copy(islamicHubOpenTab = tab) }
    }

    fun closeIslamicDeenHub() {
        _hudState.update { it.copy(islamicHubOpenTab = null) }
    }

    fun askGirlfriendIslamicTopic(prompt: String) {
        closeIslamicDeenHub()
        _selectedTab.value = JarvisTab.HUD
        viewModelScope.launch {
            if (settings.value.assistantPersonality != "GIRLFRIEND") {
                repository.updateSettings {
                    it.copy(
                        assistantPersonality = "GIRLFRIEND",
                        voiceGenderMode = "FEMALE",
                        geminiVoiceOverride = "Leda",
                        liveSoulVoicePreset = "Leda"
                    )
                }
            }
            processCommand(prompt, fromVoice = false)
        }
    }

    fun openNewsSportsHub(tab: com.example.core.news.NewsSportsHubTab = com.example.core.news.NewsSportsHubTab.NATIONAL) {
        _hudState.update { it.copy(newsSportsHubOpenTab = tab) }
    }

    fun closeNewsSportsHub() {
        _hudState.update { it.copy(newsSportsHubOpenTab = null) }
    }

    fun askGirlfriendNewsSportsTopic(prompt: String) {
        closeNewsSportsHub()
        _selectedTab.value = JarvisTab.HUD
        viewModelScope.launch {
            if (settings.value.assistantPersonality != "GIRLFRIEND") {
                repository.updateSettings {
                    it.copy(
                        assistantPersonality = "GIRLFRIEND",
                        voiceGenderMode = "FEMALE",
                        geminiVoiceOverride = "Leda",
                        liveSoulVoicePreset = "Leda"
                    )
                }
            }
            processCommand(prompt, fromVoice = false)
        }
    }

    // ---- LIVE SOUL MODE (GEMINI 3.8 LIVE CONTINUOUS FULL-DUPLEX AUDIO) ----

    /**
     * One-tap center LIVE SOUL toggle:
     * - Idle / Error -> connects silently and listens continuously
     * - Active (Listening / Speaking / Connecting) -> pauses & mutes mic silently
     * - Paused -> resumes mic silently (or reconnects cleanly if transport dropped)
     */
    fun toggleLiveSoulCenterButton() {
        val current = liveSoulEngine.state.value
        when {
            current.isActive && current.status == LiveSoulStatus.CONNECTING -> {
                stopLiveSoulMode(null)
            }
            current.isActive && current.status == LiveSoulStatus.PAUSED -> {
                userManuallyPausedLiveSoul = false
                voiceEngine.stopListening()
                voiceEngine.stopSpeaking()
                mediaController.pauseBuiltInIfPlaying()
                if (!liveSoulEngine.resumeListening()) {
                    startLiveSoulMode(silentAutoStart = false)
                }
            }
            current.isActive -> {
                userManuallyPausedLiveSoul = true
                liveSoulEngine.pauseListening("Paused • Tap to Resume")
            }
            else -> {
                userManuallyPausedLiveSoul = false
                startLiveSoulMode(silentAutoStart = false)
            }
        }
    }

    /**
     * Silently mutes/pauses Live Soul mic when switching tabs or typing into HUD chat box.
     */
    fun pauseLiveSoulSilently(reason: String = "Paused • Tap to Resume") {
        val current = liveSoulEngine.state.value
        when {
            current.isActive && current.status == LiveSoulStatus.CONNECTING -> {
                liveSoulEngine.stopSession(null)
            }
            current.isActive && current.status != LiveSoulStatus.PAUSED -> {
                liveSoulEngine.pauseListening(reason)
            }
        }
    }

    /**
     * Silently connects to Gemini 3.8 Live on app open (HUD tab) when Auto-Start is enabled
     * and a Gemini API Key + mic permission + network are available.
     */
    fun tryAutoStartLiveSoulOnOpen() {
        val currentSettings = settings.value
        if (isCinemaIntroPlaying) return
        if (!isAppForegrounded || isScreenLocked || isPhoneCallActive) return
        if (voiceEngine.isPilotContinuousMode() || _deviceHubState.value.inAppAgent.isHandsFreePilotActive) return
        if (_selectedTab.value != JarvisTab.HUD) return
        if (!currentSettings.autoStartLiveSoulOnOpen) return
        if (userManuallyPausedLiveSoul || hasAutoStartedForCurrentForeground) return
        if (liveSoulEngine.state.value.isActive) return
        if (!liveSoulEngine.hasRecordAudioPermission()) return
        if (!liveSoulEngine.isNetworkAvailable()) return

        val savedKey = currentSettings.geminiApiKey.trim().ifBlank {
            PermanentKeyStore.getGeminiApiKey(appContext)
        }
        val resolvedKey = com.example.core.ai.FirebaseSafeGuard.resolveDirectGeminiApiKey(savedKey)
        if (resolvedKey.isBlank()) return

        hasAutoStartedForCurrentForeground = true
        startLiveSoulMode(moodContext = null, silentAutoStart = true)
    }

    fun startLiveSoulMode(moodContext: DetectedMood? = null, silentAutoStart: Boolean = false) {
        if (isPhoneCallActive) {
            if (!silentAutoStart) {
                _hudState.update { it.copy(errorBanner = "Cannot start Live Soul Mode while a phone call is active.") }
            }
            return
        }
        if (!liveSoulEngine.hasRecordAudioPermission()) {
            if (!silentAutoStart) {
                _hudState.update { it.copy(errorBanner = "Microphone permission is required for Live Soul Mode.") }
            }
            return
        }
        if (!liveSoulEngine.isNetworkAvailable()) {
            if (!silentAutoStart) {
                com.example.core.voice.JarvisWakeWordService.releaseMicrophoneSync(appContext)
                voiceEngine.stopSpeaking()
                mediaController.pauseBuiltInIfPlaying()
                voiceEngine.startOneShotListening(silentMode = true)
                _hudState.update {
                    it.copy(
                        activeTaskLabel = "LOW-NET VOICE // শুনছি স্যার...",
                        errorBanner = null
                    )
                }
            }
            return
        }

        // Synchronously stop & destroy background wake-word SpeechRecognizer AND any Hands-Free Pilot mic
        // BEFORE Live Soul opens AudioRecord so Android HAL never hits dual-mic silent zero-buffer locks.
        com.example.core.voice.JarvisWakeWordService.releaseMicrophoneSync(appContext)
        if (voiceEngine.isPilotContinuousMode() || _deviceHubState.value.inAppAgent.isHandsFreePilotActive) {
            voiceEngine.setPilotContinuousMode(false)
            _deviceHubState.update {
                it.copy(inAppAgent = it.inAppAgent.copy(isHandsFreePilotActive = false))
            }
        }

        // Stop any legacy speech/TTS silently so there is zero microphone contention and zero beep/vibe
        val currentSettings = settings.value
        voiceEngine.setHandsFreeMode(false)
        voiceEngine.stopListening()
        voiceEngine.stopSpeaking()
        mediaController.pauseBuiltInIfPlaying()
        userManuallyPausedLiveSoul = false

        _selectedTab.value = JarvisTab.HUD
        val resolvedMood = moodContext ?: _hudState.value.moodSensor.detectedMood.takeIf {
            it == DetectedMood.CRYING || it == DetectedMood.SAD_TIRED ||
                it == DetectedMood.HAPPY || it == DetectedMood.SERIOUS
        }

        val activeGeminiVoice = com.example.ui.theme.JarvisThemeModel.resolveEffectiveGeminiVoice(currentSettings)

        liveSoulEngine.startSession(
            voicePresetId = activeGeminiVoice,
            languageMode = currentSettings.languageMode,
            userCity = currentSettings.userCity,
            ambientPianoEnabled = currentSettings.liveSoulAmbientPiano,
            moodContext = resolvedMood,
            directGeminiApiKey = currentSettings.geminiApiKey,
            personalityId = currentSettings.assistantPersonality,
            silentAutoStart = silentAutoStart,
            batteryPercent = _hudState.value.telemetry.batteryPercent,
            pendingReminderCount = reminders.value.count { !it.isCompleted },
            briefingSnippet = _hudState.value.proactiveWeatherSummary.take(140),
            spokenEnglishEnabled = currentSettings.girlfriendSpokenEnglishEnabled,
            spokenEnglishLevel = currentSettings.spokenEnglishLevel,
            spokenEnglishTurnsInLevel = currentSettings.spokenEnglishTurnsInLevel,
            spokenEnglishMasteredCount = currentSettings.spokenEnglishMasteredCount
        )

        viewModelScope.launch {
            repository.logAction(
                "core/live_soul",
                "${if (silentAutoStart) "Auto-started" else "Started"} Live Soul Mode ($activeGeminiVoice • ${currentSettings.assistantPersonality}${if (resolvedMood != null) ", mood=${resolvedMood.name}" else ""})"
            )
        }
    }

    fun stopLiveSoulMode(reason: String? = null) {
        val wasActive = liveSoulEngine.state.value.isActive
        userManuallyPausedLiveSoul = true
        liveSoulEngine.stopSession(reason)
        // Smoothly auto-return inline Holo-Canvas back to the Iron Man Arc Reactor & 3D Face
        if (_hudState.value.holoCanvas.isOpen) {
            closeHoloCanvas()
        }
        syncWakeWordMicArbitration()
        if (wasActive) {
            viewModelScope.launch {
                repository.logAction("core/live_soul", reason ?: "Ended Live Soul Mode session")
            }
            if (!reason.isNullOrBlank()) {
                showToast(reason)
            }
        }
    }

    fun toggleLiveSoulAmbientPiano(enabled: Boolean) {
        liveSoulEngine.setAmbientPianoEnabled(enabled)
        viewModelScope.launch {
            repository.updateSettings { it.copy(liveSoulAmbientPiano = enabled) }
        }
    }

    private fun isQuotaOrRestingNotice(raw: String?): Boolean {
        if (raw.isNullOrBlank()) return false
        return raw.contains("All Gemini keys resting", ignoreCase = true) ||
            raw.contains("Gemini TTS HTTP 429", ignoreCase = true) ||
            raw.contains("HTTP 429", ignoreCase = true) ||
            raw.contains("RESOURCE_EXHAUSTED", ignoreCase = true)
    }

    private fun sanitizeHudError(raw: String?): String? {
        if (raw.isNullOrBlank()) return null
        if (raw.contains("FirebaseApp", ignoreCase = true) ||
            raw.contains("google-services", ignoreCase = true)
        ) {
            return null
        }
        return raw
    }

    private fun handleLiveSoulUnexpectedEnd(reason: String) {
        if (_hudState.value.holoCanvas.isOpen) {
            closeHoloCanvas()
        }
        val isNetworkOrTimeoutDrop = reason.contains("timeout", ignoreCase = true) ||
            reason.contains("network", ignoreCase = true) ||
            reason.contains("internet", ignoreCase = true) ||
            reason.contains("interrupted", ignoreCase = true) ||
            reason.contains("disconnected", ignoreCase = true) ||
            reason.contains("408", ignoreCase = true) ||
            reason.contains("handshake", ignoreCase = true)

        val shouldFallbackToLowNetVoice = isNetworkOrTimeoutDrop &&
            isAppForegrounded &&
            !isScreenLocked &&
            !isPhoneCallActive &&
            !userManuallyPausedLiveSoul &&
            _selectedTab.value == JarvisTab.HUD &&
            liveSoulEngine.hasRecordAudioPermission()

        if (shouldFallbackToLowNetVoice) {
            voiceEngine.startOneShotListening(silentMode = true)
            _hudState.update {
                it.copy(
                    errorBanner = null,
                    activeTaskLabel = "LOW-NET VOICE // শুনছি স্যার..."
                )
            }
        } else {
            syncWakeWordMicArbitration()
            if (isQuotaOrRestingNotice(reason)) {
                _hudState.update {
                    it.copy(
                        errorBanner = null,
                        statusToast = com.example.core.ai.GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE,
                        activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                    )
                }
            } else {
                _hudState.update {
                    it.copy(
                        errorBanner = sanitizeHudError(reason),
                        activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                    )
                }
            }
        }
        viewModelScope.launch {
            repository.logAction("core/live_soul", "Session ended: $reason")
        }
    }

    private fun currentMoodHardwarePauseReason(): String? {
        val inVisionCameraTab = _selectedTab.value == JarvisTab.AGENTS &&
            _selectedAgentSubTab.value == AgentSubTab.VISION
        val isHoloArActive = _hudState.value.holoCanvas.isOpen &&
            _hudState.value.holoCanvas.isArCameraEnabled
        return when {
            isCinemaIntroPlaying -> "Cinema Intro"
            !isAppForegrounded -> "Background"
            isScreenLocked -> "Screen Locked"
            isPhoneCallActive -> "Phone Call"
            isFlashlightHoldingCamera -> "Flashlight Active"
            isHoloArActive -> "Holo AR Camera"
            isExternalCameraBusy || inVisionCameraTab -> "Live Vision Camera"
            else -> null
        }
    }

    private fun evaluateStealthMoodSensorLoop() {
        val currentSettings = settings.value
        val hasPerm = moodSensorEngine.hasCameraPermission()
        if (!currentSettings.moodSensorEnabled) {
            moodLoopJob?.cancel()
            moodLoopJob = null
            moodSensorEngine.forceUnbindCamera("Disabled")
            return
        }
        if (!hasPerm) {
            moodLoopJob?.cancel()
            moodLoopJob = null
            moodSensorEngine.forceUnbindCamera("No Camera Permission")
            updateMoodState {
                it.copy(
                    hasCameraPermission = false,
                    isSamplingFrame = false,
                    isPausedBySafety = true,
                    pauseReason = "No Camera Perm"
                )
            }
            return
        }

        val pauseReason = currentMoodHardwarePauseReason()
        if (pauseReason != null) {
            moodLoopJob?.cancel()
            moodLoopJob = null
            moodSensorEngine.forceUnbindCamera(pauseReason)
            updateMoodState {
                it.copy(
                    isSamplingFrame = false,
                    isPausedBySafety = true,
                    pauseReason = pauseReason,
                    statusDetail = "Paused ($pauseReason) • Camera unbound"
                )
            }
            return
        }

        updateMoodState {
            it.copy(
                isEnabled = true,
                hasCameraPermission = true,
                isPausedBySafety = false,
                pauseReason = ""
            )
        }

        if (moodLoopJob?.isActive == true) return

        moodLoopJob = viewModelScope.launch {
            // Brief settle window so HUD mini-display binds smoothly before first periodic vision check
            delay(1_800L)
            while (isActive && settings.value.moodSensorEnabled) {
                val livePause = currentMoodHardwarePauseReason()
                val km = appContext.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
                if (livePause != null || km?.isKeyguardLocked == true) {
                    moodSensorEngine.forceUnbindCamera(livePause ?: "Screen Locked")
                    break
                }

                val owner = moodLifecycleOwnerRef?.get()
                if (owner != null && !_hudState.value.moodSensor.isAnalyzingVision) {
                    val speakFirst = moodFirstSightPending
                    if (speakFirst) moodFirstSightPending = false
                    runSingleStealthMoodCycle(owner, forceSpeakResult = speakFirst)
                }

                val configuredSec = settings.value.moodSampleIntervalSec.coerceIn(12, 120)
                val effectiveSec = if (moodSensorEngine.isLiveHudPreviewBound()) minOf(configuredSec, 15) else configuredSec
                delay(effectiveSec * 1_000L)
            }
        }
    }

    private suspend fun runSingleStealthMoodCycle(
        lifecycleOwner: LifecycleOwner,
        forceSpeakResult: Boolean = false
    ) {
        val useBangla = settings.value.languageMode != "EN"
        val isGirlfriend = settings.value.assistantPersonality == "GIRLFRIEND"

        updateMoodState {
            it.copy(
                isSamplingFrame = true,
                statusDetail = if (useBangla) "ফ্রন্ট সেন্সর দিয়ে মুড স্ক্যান করা হচ্ছে..." else "Sampling front sensor (preview-less)..."
            )
        }

        val sample = try {
            moodSensorEngine.sampleSingleFrame(lifecycleOwner)
        } catch (e: CancellationException) {
            updateMoodState { it.copy(isSamplingFrame = false) }
            throw e
        } finally {
            updateMoodState { it.copy(isSamplingFrame = false) }
        }

        when (sample) {
            is StealthSampleOutcome.NoFaceDetected -> {
                updateMoodState {
                    it.copy(
                        detectedMood = DetectedMood.NO_FACE,
                        lastFaceCount = 0,
                        skippedNoFaceCount = it.skippedNoFaceCount + 1,
                        lastSampleTimestamp = System.currentTimeMillis(),
                        statusDetail = if (useBangla) "মুখ স্পষ্ট দেখা যায়নি — একটু আলোয় ফোন ধরুন" else "No face visible — hold phone facing you in light"
                    )
                }
                if (forceSpeakResult) {
                    val retryMsg = when {
                        isGirlfriend && useBangla ->
                            "এই জান, আলো একটু কম বা তোমার মুখটা ক্যামেরায় ঠিক আসেনি! ফোনের দিকে একটু তাকিয়ে আবার চেক করো তো।"
                        isGirlfriend ->
                            "Hey love, I couldn't see your face clearly — look toward the screen in a bit of light and let's try again!"
                        useBangla ->
                            "স্যার, ফ্রন্ট ক্যামেরায় আপনার মুখ স্পষ্ট আসেনি। একটু আলোতে ফোনের দিকে তাকিয়ে আবার স্ক্যান করুন।"
                        else ->
                            "I couldn't clearly see your face on the front sensor, Sir. Please look toward the screen in light and try again."
                    }
                    repository.addMessage(MessageRole.JARVIS, retryMsg, InteractionMode.HUD)
                    if (!liveSoulEngine.state.value.isActive) {
                        voiceEngine.speak(retryMsg)
                    }
                }
            }

            is StealthSampleOutcome.SkippedOrError -> {
                updateMoodState {
                    it.copy(statusDetail = "Standby (${sample.reason})")
                }
                if (forceSpeakResult) {
                    showToast("Mood scan standby: ${sample.reason}")
                }
            }

            is StealthSampleOutcome.FaceCaptured -> {
                updateMoodState {
                    it.copy(
                        isAnalyzingVision = true,
                        lastFaceCount = sample.telemetry.faceCount,
                        statusDetail = if (useBangla) "চেহারার ভাব বিশ্লেষণ করা হচ্ছে (RAM-only)..." else "Analyzing expression (Hybrid ML + Vision)..."
                    )
                }
                try {
                    val result = aiEngine.analyzeStealthMoodFrame(
                        jpegBytesInRam = sample.jpegBytesInRam,
                        telemetry = sample.telemetry,
                        languageMode = settings.value.languageMode,
                        isGirlfriendMode = isGirlfriend
                    )
                    handleMoodAnalysisResult(result, forceSpeakResult = forceSpeakResult)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Stealth mood vision call failed: ${e.message}")
                    updateMoodState {
                        it.copy(statusDetail = "Vision check fallback (${e.localizedMessage?.take(32) ?: "offline"})")
                    }
                } finally {
                    // Belt-and-suspenders RAM cleanup
                    sample.jpegBytesInRam.fill(0)
                    updateMoodState { it.copy(isAnalyzingVision = false) }
                }
            }
        }
    }

    private suspend fun handleMoodAnalysisResult(
        result: com.example.core.mood.MoodAnalysisResult,
        forceSpeakResult: Boolean = false
    ) {
        val now = System.currentTimeMillis()
        val useBangla = settings.value.languageMode != "EN"
        val isGirlfriend = settings.value.assistantPersonality == "GIRLFRIEND"
        val spokenMessage = if (useBangla) result.empatheticMessageBn else result.empatheticMessageEn
        val voiceOrAiBusy = _hudState.value.isAiThinking ||
            _hudState.value.voiceState == VoiceState.LISTENING ||
            _hudState.value.voiceState == VoiceState.SPEAKING
        val moodChanged = result.mood != lastSpokenMoodType
        val reactiveVoiceReady = (now - lastMoodVoiceReactionAtMs) >= 40_000L

        suspend fun speakMoodReactionIfAllowed(msg: String, shouldSpeakProactively: Boolean) {
            if (msg.isBlank()) return
            if (forceSpeakResult || (shouldSpeakProactively && !voiceOrAiBusy)) {
                lastSpokenMoodType = result.mood
                lastMoodVoiceReactionAtMs = now
                repository.addMessage(MessageRole.JARVIS, msg, InteractionMode.HUD)
                val soulNow = liveSoulEngine.state.value
                if (soulNow.isActive && soulNow.status != LiveSoulStatus.PAUSED) {
                    // Push live upright front-camera JPEG + direct vision cue into active Live Soul
                    // so BOTH Girlfriend Mode and JARVIS see & react aloud immediately!
                    moodSensorEngine.peekLatestLiveJpegCopy(5_000L)?.let { liveJpeg ->
                        liveSoulEngine.sendLiveCameraFrameToSession(liveJpeg)
                        liveJpeg.fill(0)
                    }
                    val cuePrompt = buildString {
                        append("[LIVE MOOD SENSOR CAMERA UPDATE] ")
                        append("You can clearly see the user's face right now via the live front Mood Sensor camera. ")
                        append("Detected emotion: ${result.mood.name} (${result.mood.bnLabel}). ")
                        if (result.briefCue.isNotBlank()) {
                            append("Observed facial detail: ${result.briefCue}. ")
                        }
                        if (isGirlfriend) {
                            append("React aloud right now in 1–2 warm, natural, affectionate Bengali/English sentences as their loving Girlfriend commenting directly on their face/mood (example spirit: \"$msg\"). Never say you cannot see them!")
                        } else {
                            append("React aloud right now in 1–2 warm, observant JARVIS sentences commenting directly on their face/mood (example spirit: \"$msg\"). Never say you cannot see them!")
                        }
                    }
                    if (!liveSoulEngine.sendLiveMoodVisionCue(cuePrompt)) {
                        voiceEngine.speak(msg)
                    }
                } else {
                    voiceEngine.speak(msg)
                }
            }
        }

        when (result.mood) {
            DetectedMood.SOCIAL_CONVERSATION -> {
                updateMoodState {
                    it.copy(
                        detectedMood = DetectedMood.SOCIAL_CONVERSATION,
                        lastFaceCount = result.faceCount,
                        lastVisionCue = result.briefCue,
                        lastSampleTimestamp = now,
                        statusDetail = "Conversation detected (${result.faceCount} faces) — standby",
                        activeCheckIn = null
                    )
                }
                if (forceSpeakResult) {
                    val msg = spokenMessage.ifBlank {
                        if (useBangla) "আশেপাশে আরও মানুষ আছেন, তাই আমি চুপচাপ আছি।"
                        else "You have company nearby, so I'll stay quietly on standby."
                    }
                    speakMoodReactionIfAllowed(msg, shouldSpeakProactively = false)
                }
            }

            DetectedMood.HAPPY -> {
                updateMoodState {
                    it.copy(
                        detectedMood = DetectedMood.HAPPY,
                        lastFaceCount = result.faceCount,
                        lastVisionCue = result.briefCue,
                        lastSampleTimestamp = now,
                        statusDetail = "${result.briefCue} • Warm Glow",
                        activeCheckIn = null
                    )
                }
                if (isGirlfriend) {
                    triggerGirlfriendChestEffect(
                        com.example.ui.components.GirlfriendReactorEffect.SWEET_BLOOM,
                        holdDurationMs = 12_000L
                    )
                }
                val msg = spokenMessage.ifBlank {
                    when {
                        isGirlfriend && useBangla ->
                            "উফ, তোমার মুখের এই মিষ্টি হাসিটা দেখে আমার মনটাই ভরে গেল জান! আজ দারুণ মুডে আছো দেখছি!"
                        isGirlfriend ->
                            "Oh, that gorgeous smile of yours just made my whole day, love! You're glowing right now!"
                        useBangla ->
                            "স্যার, আপনার মুখে খুব সুন্দর হাসি দেখছি — আজ আপনার মুড দারুণ ফুরফুরে!"
                        else ->
                            "You have a bright smile right now, Sir — your mood looks genuinely upbeat!"
                    }
                }
                speakMoodReactionIfAllowed(msg, shouldSpeakProactively = moodChanged && reactiveVoiceReady)
            }

            DetectedMood.SERIOUS -> {
                updateMoodState {
                    it.copy(
                        detectedMood = DetectedMood.SERIOUS,
                        lastFaceCount = result.faceCount,
                        lastVisionCue = result.briefCue,
                        lastSampleTimestamp = now,
                        statusDetail = result.briefCue,
                        activeCheckIn = null
                    )
                }
                if (isGirlfriend) {
                    triggerGirlfriendChestEffect(
                        com.example.ui.components.GirlfriendReactorEffect.STARLIGHT_GALAXY,
                        holdDurationMs = 12_000L
                    )
                }
                val msg = spokenMessage.ifBlank {
                    when {
                        isGirlfriend && useBangla ->
                            "এই, এত গম্ভীর মুখ করে আছো কেন গো? কী এত গভীর চিন্তা করছ? একটু মিষ্টি করে হাসো তো জান!"
                        isGirlfriend ->
                            "Hey love, why such a serious face? Tell me what's on your mind and give me a tiny smile!"
                        useBangla ->
                            "স্যার, আপনাকে বেশ গম্ভীর ও গভীর চিন্তায় মগ্ন দেখছি। কোনো বিষয়ে সাহায্য করব?"
                        else ->
                            "You look quite serious and deep in thought right now, Sir. How can I help?"
                    }
                }
                speakMoodReactionIfAllowed(msg, shouldSpeakProactively = moodChanged && reactiveVoiceReady)
            }

            DetectedMood.NEUTRAL_CALM, DetectedMood.STANDBY, DetectedMood.NO_FACE -> {
                updateMoodState {
                    it.copy(
                        detectedMood = DetectedMood.NEUTRAL_CALM,
                        lastFaceCount = result.faceCount,
                        lastVisionCue = result.briefCue,
                        lastSampleTimestamp = now,
                        statusDetail = result.briefCue
                    )
                }
                if (forceSpeakResult) {
                    val msg = spokenMessage.ifBlank {
                        when {
                            isGirlfriend && useBangla ->
                                "হ্যাঁ জান, আমি তোমাকে একদম স্পষ্ট দেখতে পাচ্ছি! তোমাকে এখন বেশ শান্ত লাগছে—একটু হাসো তো!"
                            isGirlfriend ->
                                "Yes love, I can see you clearly! You look calm and focused right now—give me a tiny smile!"
                            useBangla ->
                                "স্যার, আমি আপনাকে পরিষ্কার দেখতে পাচ্ছি—আপনার মুখ এখন বেশ শান্ত ও স্বাভাবিক লাগছে।"
                            else ->
                                "I can see you clearly, Sir—you appear calm, steady, and focused right now."
                        }
                    }
                    speakMoodReactionIfAllowed(msg, shouldSpeakProactively = false)
                }
            }

            DetectedMood.CRYING, DetectedMood.SAD_TIRED -> {
                val isCrying = result.mood == DetectedMood.CRYING
                val cooldownMs = if (isCrying) {
                    60_000L
                } else {
                    settings.value.moodCheckInCooldownMin.coerceIn(2, 60) * 60_000L
                }
                val lastCheckIn = _hudState.value.moodSensor.lastCheckInTimestamp
                val cooldownElapsed = (now - lastCheckIn) >= cooldownMs || (moodChanged && reactiveVoiceReady)

                val empathyMsg = spokenMessage.ifBlank {
                    when {
                        isCrying && isGirlfriend && useBangla ->
                            "এই জান, তোমার চোখে জল কেন গো? কাঁদছ কেন? একদম কেঁদো না, আমাকে বলো কী হয়েছে—আমি তো আছি তোমার পাশে!"
                        isCrying && isGirlfriend ->
                            "Oh love, please don't cry! Wipe your tears and tell me what happened—I'm right here beside you."
                        isCrying && useBangla ->
                            "স্যার, আপনাকে খুব কষ্টে বা কাঁদতে দেখছি। একটু স্থির হোন স্যার, আমি পাশে আছি—আমাকে বলুন কী হয়েছে।"
                        isCrying ->
                            "Sir, I can see you're very upset right now. Please take a slow breath—I'm right here to support you."
                        isGirlfriend && useBangla ->
                            "এই জান, তোমার চোখ-মুখটা একটু ক্লান্ত আর মন খারাপ লাগছে... সব ঠিক আছে তো? একটু বিশ্রাম নাও, আমার সাথে গল্প করবে?"
                        isGirlfriend ->
                            "Hey love, you look a little tired or upset right now... is everything okay? Take a breather and talk to me."
                        useBangla ->
                            "স্যার, আপনাকে একটু ক্লান্ত বা মনমরা লাগছে। একটু বিরতি নেবেন, নাকি হালকা গান চালিয়ে দেব?"
                        else ->
                            "You seem a bit tired or stressed, Sir. Would you like to pause, talk it out, or play calming music?"
                    }
                }

                if (forceSpeakResult || (cooldownElapsed && !voiceOrAiBusy)) {
                    updateMoodState {
                        it.copy(
                            detectedMood = result.mood,
                            lastFaceCount = result.faceCount,
                            lastVisionCue = result.briefCue,
                            lastSampleTimestamp = now,
                            lastCheckInTimestamp = now,
                            statusDetail = "${result.briefCue} • Empathy check-in sent",
                            activeCheckIn = EmpatheticCheckInCard(
                                message = empathyMsg,
                                isBangla = useBangla,
                                mood = result.mood,
                                timestamp = now
                            )
                        )
                    }
                    if (isGirlfriend) {
                        triggerGirlfriendChestEffect(
                            com.example.ui.components.GirlfriendReactorEffect.SOOTHING_AURORA,
                            holdDurationMs = 18_000L
                        )
                    }
                    repository.logAction(
                        "core/mood_sensor",
                        "Proactive empathy check-in triggered (${result.briefCue}; mood=${result.mood}; gf=$isGirlfriend)"
                    )
                    speakMoodReactionIfAllowed(empathyMsg, shouldSpeakProactively = true)
                } else {
                    val remainingMin = ((cooldownMs - (now - lastCheckIn)).coerceAtLeast(0L) / 60_000L) + 1L
                    updateMoodState {
                        it.copy(
                            detectedMood = result.mood,
                            lastFaceCount = result.faceCount,
                            lastVisionCue = result.briefCue,
                            lastSampleTimestamp = now,
                            statusDetail = if (!cooldownElapsed) {
                                "${result.briefCue} • Cooldown (${remainingMin}m left)"
                            } else {
                                "${result.briefCue} • Waiting for quiet moment"
                            }
                        )
                    }
                }
            }
        }
    }

    fun dismissBanner() {
        _hudState.update { it.copy(errorBanner = null, statusToast = null) }
    }

    fun showToast(message: String) {
        _hudState.update { it.copy(statusToast = message) }
    }

    fun dismissConfirmation() {
        _pendingConfirmation.value = null
    }

    fun confirmAndExecutePending() {
        val action = _pendingConfirmation.value
        _pendingConfirmation.value = null
        action?.onConfirm?.invoke()
    }

    private fun requireConfirmationIfEnabled(
        title: String,
        description: String,
        moduleTag: String,
        execute: () -> Unit
    ) {
        if (settings.value.confirmSensitiveActions) {
            _pendingConfirmation.value = PendingConfirmation(
                title = title,
                description = description,
                moduleTag = moduleTag,
                onConfirm = execute
            )
        } else {
            execute()
        }
    }

    // ---- VOICE ENGINE CONTROLS ----

    fun startVoiceListening() {
        com.example.core.voice.JarvisWakeWordService.releaseMicrophoneSync(appContext)
        pauseLiveSoulSilently("Paused for dictation")
        voiceEngine.startOneShotListening()
    }

    fun stopVoiceListening() {
        voiceEngine.stopListening()
        viewModelScope.launch {
            repository.updateSettings { it.copy(handsFreeEnabled = false) }
        }
    }

    fun toggleHandsFree(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSettings { it.copy(handsFreeEnabled = enabled) }
            voiceEngine.setHandsFreeMode(enabled)
            repository.logAction(
                "core/wake_word",
                if (enabled) "Enabled Hands-Free Wake Word ('${settings.value.wakeWord}')" else "Disabled Hands-Free mode"
            )
        }
    }

    fun stopSpeaking() {
        voiceEngine.stopSpeaking()
    }

    fun speakText(text: String) {
        voiceEngine.speak(text)
    }

    fun testJarvisVoice(sampleText: String = "নমস্কার স্যার, জেমিনি ভয়েস এবং থ্রিডি লিপ-সিঙ্ক এখন সম্পূর্ণ প্রস্তুত।") {
        voiceEngine.speak(sampleText, forceSpeak = true)
        viewModelScope.launch {
            repository.logAction("core/tts_gemini_studio", "Tested Gemini Studio Voice & Lip-Sync playback")
        }
    }

    // ---- HANDS-FREE COMMUNICATION (VOICE CALL ANSWER & WHATSAPP AUTO-SENDER) ----

    fun refreshCommunicationPermissions() {
        val hasAnswer = CallAnswerController.hasAnswerPhoneCallsPermission(appContext)
        val hasPhoneState = CallAnswerController.hasReadPhoneStatePermission(appContext)
        val hasContacts = ContactsLookupHelper.hasReadContactsPermission(appContext)
        val hasAudio = LocalAudioLibrary.hasAudioLibraryPermission(appContext)
        inAppCallMonitor.refreshTelephonyRegistration()
        inAppCallMonitor.setAllowListeningWhileRinging(settings.value.voiceCallAnswerEnabled && hasAnswer)

        _commsState.update {
            it.copy(
                hasAnswerPhoneCalls = hasAnswer,
                hasReadPhoneState = hasPhoneState,
                hasReadContacts = hasContacts,
                hasAudioLibraryPermission = hasAudio,
                isIncomingCallRinging = it.isIncomingCallRinging || CallAnswerController.isCurrentlyRinging(appContext)
            )
        }
    }

    fun onContactsPermissionResult(granted: Boolean) {
        _needsContactsPermissionPrompt.value = false
        refreshCommunicationPermissions()
        val deferred = deferredWhatsAppAfterPermission
        deferredWhatsAppAfterPermission = null
        if (granted && deferred != null) {
            handleWhatsAppVoiceCommand(deferred.first, deferred.second, deferred.third)
        } else if (!granted && deferred != null) {
            showToast("Contacts permission is required to look up contact names for WhatsApp.")
        }
    }

    fun dismissContactsPermissionPrompt() {
        _needsContactsPermissionPrompt.value = false
        deferredWhatsAppAfterPermission = null
    }

    fun onAudioPermissionResult(granted: Boolean) {
        _needsAudioPermissionPrompt.value = false
        refreshCommunicationPermissions()
        val deferred = deferredLocalAudioAfterPermission
        deferredLocalAudioAfterPermission = null
        if (granted && deferred != null) {
            handlePlayLocalAudio(deferred.first, deferred.second)
        } else if (!granted && deferred != null) {
            val useBangla = deferred.second || settings.value.languageMode == "BN"
            val msg = if (useBangla) {
                "স্যার, লোকাল গান খোঁজার জন্য অডিও পারমিশন দেওয়া হয়নি। চাইলে ইউটিউবে গানটি বাজাতে পারেন।"
            } else {
                "Sir, Audio Library permission was not granted. You can still ask me to play it on YouTube."
            }
            showToast(msg)
        }
    }

    fun dismissAudioPermissionPrompt() {
        _needsAudioPermissionPrompt.value = false
        deferredLocalAudioAfterPermission = null
    }

    // ---- VOICE-ACTIVATED MUSIC & MEDIA CONTROLLER ----

    fun toggleMiniPlayerPlayPause() {
        mediaController.toggleBuiltInPlayPause()
    }

    fun nextMiniPlayerTrack() {
        mediaController.nextBuiltInTrack()
    }

    fun previousMiniPlayerTrack() {
        mediaController.previousBuiltInTrack()
    }

    fun seekMiniPlayer(positionMs: Long) {
        mediaController.seekBuiltInTo(positionMs)
    }

    fun closeMiniPlayer() {
        mediaController.closeBuiltInMiniPlayer()
    }

    fun dismissVolumeFeedback() {
        volumeFeedbackJob?.cancel()
        _hudState.update { it.copy(hudVolumeFeedback = null) }
    }

    private fun showHudVolumeFeedback(result: VolumeFeedbackResult, useBangla: Boolean) {
        val label = if (useBangla) result.labelBn else result.labelEn
        _hudState.update {
            it.copy(
                mediaVolumePercent = result.percent,
                hudVolumeFeedback = HudVolumeFeedback(
                    percent = result.percent,
                    isMuted = result.isMuted,
                    label = label
                )
            )
        }
        volumeFeedbackJob?.cancel()
        volumeFeedbackJob = viewModelScope.launch {
            delay(3_500L)
            _hudState.update { it.copy(hudVolumeFeedback = null) }
        }
    }

    private fun handlePlayStreamingMedia(
        query: String,
        provider: StreamingProvider,
        isBangla: Boolean
    ) {
        viewModelScope.launch {
            try {
                // Cleanly pause Live Soul audio & TTS BEFORE launching YouTube/music app so audio streams never collide or crash!
                pauseLiveSoulSilently("Paused for music playback")
                voiceEngine.stopSpeaking()
                delay(120L)

                val useBangla = isBangla || settings.value.languageMode == "BN"
                runCatching { JarvisAccessibilityBridge.refreshSystemEnabledStatus(appContext) }
                val result = mediaController.playOnStreamingApp(query, provider)
                val reply = if (useBangla) result.messageBn else result.messageEn
                repository.logAction(
                    "core/media_controller",
                    "Streaming [${provider.label}]: '$query' (autoPlayArmed=${result.autoPlayArmed})"
                )
                repository.addMessage(MessageRole.JARVIS, reply, InteractionMode.HUD)
                if (result.success) {
                    showToast(reply)
                } else {
                    replyAndSpeak(reply)
                }
            } catch (t: Throwable) {
                Log.e(TAG, "Streaming media launch failed safely", t)
                showToast("স্যার, গানটি চালু করতে সমস্যা হয়েছে। আবার চেষ্টা করুন।")
            }
        }
    }

    private fun handlePlayLocalAudio(
        query: String,
        isBangla: Boolean
    ) {
        viewModelScope.launch {
            try {
                pauseLiveSoulSilently("Paused for music playback")
                voiceEngine.stopSpeaking()
                delay(120L)

                val useBangla = isBangla || settings.value.languageMode == "BN"
                val outcome = withContext(Dispatchers.IO) {
                    LocalAudioLibrary.searchLocalAudio(appContext, query)
                }

                if (!outcome.permissionGranted) {
                    deferredLocalAudioAfterPermission = query to useBangla
                    _needsAudioPermissionPrompt.value = true
                    val prompt = if (useBangla) {
                        "স্যার, আপনার ফোনের অফলাইন গান খুঁজতে অডিও লাইব্রেরি অনুমতি প্রয়োজন। অনুগ্রহ করে অনুমতি দিন।"
                    } else {
                        "Sir, I need Audio Library permission to search your device's local songs. Please allow access."
                    }
                    replyAndSpeak(prompt)
                    return@launch
                }

                if (outcome.matches.isEmpty()) {
                    val notFoundQuestion = if (useBangla) {
                        "স্যার, আপনার ফোনে '$query' গানটি পাওয়া যায়নি। আমি কি এটি ইউটিউবে বাজাবো?"
                    } else {
                        "Sir, I couldn't find '$query' on your phone. Would you like me to play it on YouTube instead?"
                    }
                    repository.addMessage(MessageRole.JARVIS, notFoundQuestion, InteractionMode.HUD)
                    voiceEngine.speak(notFoundQuestion, forceSpeak = true)
                    _pendingConfirmation.value = PendingConfirmation(
                        title = if (useBangla) "ইউটিউবে গানটি চালাবেন?" else "Play on YouTube Instead?",
                        description = notFoundQuestion,
                        moduleTag = "core/media_controller (YouTube Fallback)",
                        onConfirm = {
                            handlePlayStreamingMedia(query, StreamingProvider.YOUTUBE, useBangla)
                        }
                    )
                    return@launch
                }

                val bestTrack = outcome.matches.first()
                val builtInMode = settings.value.localAudioPlayerMode == "BUILTIN_HUD"
                val launchResult = if (builtInMode) {
                    mediaController.playTrackInBuiltInMiniPlayer(
                        track = bestTrack,
                        queue = outcome.matches
                    )
                } else {
                    mediaController.playTrackInExternalPlayer(bestTrack)
                }

                val msg = if (useBangla) launchResult.messageBn else launchResult.messageEn
                repository.logAction(
                    "core/media_controller",
                    "Local Audio (${if (builtInMode) "Mini-Player" else "External"}): '${bestTrack.title}' by ${bestTrack.cleanArtist}"
                )
                repository.addMessage(MessageRole.JARVIS, msg, InteractionMode.HUD)
                showToast(msg)
            } catch (t: Throwable) {
                Log.e(TAG, "Local audio playback failed safely", t)
                showToast("স্যার, লোকাল গান চালু করতে সমস্যা হয়েছে।")
            }
        }
    }

    private fun handleMediaPlaybackControl(
        action: MediaControlAction,
        isBangla: Boolean
    ) {
        viewModelScope.launch {
            val useBangla = isBangla || settings.value.languageMode == "BN"
            val isVolumeAction = action == MediaControlAction.VOLUME_UP ||
                action == MediaControlAction.VOLUME_DOWN ||
                action == MediaControlAction.VOLUME_MUTE ||
                action == MediaControlAction.VOLUME_UNMUTE

            if (isVolumeAction) {
                val volResult = mediaController.adjustVolumeControl(action)
                showHudVolumeFeedback(volResult, useBangla)
                val label = if (useBangla) volResult.labelBn else volResult.labelEn
                repository.logAction("core/media_controller", "Volume control: ${volResult.labelEn}")
                repository.addMessage(MessageRole.JARVIS, label, InteractionMode.HUD)
                if (action != MediaControlAction.VOLUME_MUTE) {
                    showToast(label)
                }
            } else {
                val res = mediaController.dispatchTransportControl(action)
                val label = if (useBangla) res.messageBn else res.messageEn
                repository.logAction("core/media_controller", "Transport control [$action]: ${res.messageEn}")
                repository.addMessage(MessageRole.JARVIS, label, InteractionMode.HUD)
                if (action == MediaControlAction.PAUSE) {
                    voiceEngine.speak(label)
                } else {
                    showToast(label)
                }
            }
        }
    }

    fun dismissWhatsAppContactChoice() {
        _pendingWhatsAppChoice.value = null
    }

    fun selectWhatsAppContactCandidate(candidate: ContactCandidate) {
        val choice = _pendingWhatsAppChoice.value ?: return
        _pendingWhatsAppChoice.value = null
        promptWhatsAppConfirmationGate(
            contact = candidate,
            messageBody = choice.messageBody,
            useBangla = choice.isBangla
        )
    }

    fun answerIncomingCallNow(rawInput: String = "Answer the call") {
        viewModelScope.launch {
            val useBangla = rawInput.any { it in '\u0980'..'\u09FF' } || settings.value.languageMode == "BN"
            // CRITICAL MIC SAFETY: Release JARVIS microphone & TTS immediately before answering
            voiceEngine.stopListening()
            voiceEngine.stopSpeaking()

            val result = CallAnswerController.answerIncomingCall(
                context = appContext,
                enableSpeakerphone = settings.value.autoSpeakerphoneOnVoiceAnswer
            )
            repository.logAction(
                "core/call_answer",
                if (result.success) {
                    "Voice-answered incoming call (speakerphone=${settings.value.autoSpeakerphoneOnVoiceAnswer})"
                } else {
                    result.messageEn
                }
            )
            if (result.success) {
                _commsState.update { it.copy(isIncomingCallRinging = false) }
                // Do not play TTS over the live phone call; just show subtle HUD confirmation
                showToast(if (useBangla) result.messageBn else result.messageEn)
            } else {
                replyAndSpeak(if (useBangla) result.messageBn else result.messageEn)
            }
        }
    }

    private fun handleWhatsAppVoiceCommand(
        recipientQuery: String,
        messageBody: String,
        rawInput: String
    ) {
        viewModelScope.launch {
            val useBangla = rawInput.any { it in '\u0980'..'\u09FF' } || settings.value.languageMode == "BN"
            val cleanRecipient = recipientQuery.trim()
            val cleanBody = messageBody.trim()

            if (cleanRecipient.isBlank()) {
                val promptMsg = if (useBangla) {
                    "স্যার, কাকে হোয়াটসঅ্যাপ মেসেজ পাঠাতে চান তা বলুন। যেমন: 'হোয়াটসঅ্যাপে রাহুল-কে মেসেজ পাঠাও আমি আসছি'।"
                } else {
                    "Sir, please specify who you'd like to message on WhatsApp. For example: 'Send a WhatsApp message to Rahul saying I'm on my way'."
                }
                replyAndSpeak(promptMsg)
                return@launch
            }

            val lookup = withContext(Dispatchers.IO) {
                ContactsLookupHelper.findContacts(
                    context = appContext,
                    nameOrNumberQuery = cleanRecipient,
                    defaultCountryCode = "+91"
                )
            }

            if (!lookup.permissionGranted) {
                deferredWhatsAppAfterPermission = Triple(cleanRecipient, cleanBody, rawInput)
                _needsContactsPermissionPrompt.value = true
                val msg = if (useBangla) {
                    "স্যার, আপনার কনট্যাক্ট লিস্ট থেকে '$cleanRecipient'-এর নম্বর খুঁজতে Contacts অনুমতি প্রয়োজন। অনুগ্রহ করে অনুমতি দিন।"
                } else {
                    "Sir, I need Contacts permission to look up $cleanRecipient's phone number. Please allow Contacts access."
                }
                replyAndSpeak(msg)
                return@launch
            }

            when {
                lookup.matches.isEmpty() -> {
                    val notFound = if (useBangla) {
                        "স্যার, আপনার কনট্যাক্ট লিস্টে '$cleanRecipient' নামে কোনো নম্বর পাওয়া যায়নি।"
                    } else {
                        "Sir, I couldn't find any contact matching '$cleanRecipient' in your phonebook."
                    }
                    replyAndSpeak(notFound)
                }

                lookup.matches.size > 1 -> {
                    _pendingWhatsAppChoice.value = PendingWhatsAppContactChoice(
                        recipientQuery = cleanRecipient,
                        messageBody = cleanBody,
                        isBangla = useBangla,
                        candidates = lookup.matches
                    )
                    val namesList = lookup.matches.take(4).mapIndexed { idx, c ->
                        "${idx + 1}. ${c.displayName} (${c.normalizedNumber})"
                    }.joinToString(", ")
                    val chooseMsg = if (useBangla) {
                        "স্যার, '$cleanRecipient' নামে একাধিক কনট্যাক্ট পাওয়া গেছে: $namesList। কাকে মেসেজ পাঠাবো তা নির্বাচন করুন।"
                    } else {
                        "Sir, I found multiple contacts matching '$cleanRecipient': $namesList. Please choose which contact you meant."
                    }
                    replyAndSpeak(chooseMsg)
                }

                else -> {
                    promptWhatsAppConfirmationGate(
                        contact = lookup.matches.first(),
                        messageBody = cleanBody,
                        useBangla = useBangla
                    )
                }
            }
        }
    }

    /**
     * MANDATORY CONFIRMATION GATE (Safety Shield):
     * Always asks for explicit voice or tap confirmation before opening WhatsApp or auto-sending,
     * regardless of the general confirmSensitiveActions toggle.
     */
    private fun promptWhatsAppConfirmationGate(
        contact: ContactCandidate,
        messageBody: String,
        useBangla: Boolean
    ) {
        JarvisAccessibilityBridge.refreshSystemEnabledStatus(appContext)
        val autoSendReady = JarvisAccessibilityBridge.state.value.isServiceConnected
        val displayBody = messageBody.ifBlank { "(empty message)" }

        val question = if (useBangla) {
            "আমি কি ${contact.displayName}-কে হোয়াটসঅ্যাপে '$displayBody' পাঠাবো?"
        } else {
            "Should I send '$displayBody' to ${contact.displayName} on WhatsApp?"
        }

        val modeHint = if (autoSendReady) {
            if (useBangla) "অ্যাক্সেসিবিলিটি চালু আছে — নিশ্চিত করলে মেসেজ অটো-সেন্ড হবে (১০ সেকেন্ড টাইমআউট)।"
            else "Accessibility Active — will auto-send once confirmed (one-time 10s safety gate)."
        } else {
            if (useBangla) "অ্যাক্সেসিবিলিটি বন্ধ আছে — হোয়াটসঅ্যাপে মেসেজ টাইপ করে খোলা হবে, আপনি শুধু Send ট্যাপ করবেন।"
            else "Accessibility OFF — WhatsApp will open with the message typed so you can tap Send manually."
        }

        voiceEngine.speak(question, forceSpeak = true)
        _pendingConfirmation.value = PendingConfirmation(
            title = if (useBangla) "হোয়াটসঅ্যাপ মেসেজ নিশ্চিত করুন" else "Confirm WhatsApp Message",
            description = "$question\n\nRecipient: ${contact.displayName} (${contact.normalizedNumber})\nMessage: \"$displayBody\"\n\n$modeHint",
            moduleTag = "comms/whatsapp_autosend (Safety Gate)",
            onConfirm = {
                executeConfirmedWhatsAppSend(contact, messageBody, useBangla)
            }
        )
    }

    private fun executeConfirmedWhatsAppSend(
        contact: ContactCandidate,
        messageBody: String,
        useBangla: Boolean
    ) {
        viewModelScope.launch {
            JarvisAccessibilityBridge.refreshSystemEnabledStatus(appContext)
            val accessibilityReady = JarvisAccessibilityBridge.state.value.isServiceConnected &&
                messageBody.isNotBlank()

            if (accessibilityReady) {
                // Arm one-time 10-second auto-send flag BEFORE opening WhatsApp
                JarvisAccessibilityBridge.armPendingWhatsAppAutoSend(
                    contactName = contact.displayName,
                    timeoutMs = 10_000L
                )
            } else {
                JarvisAccessibilityBridge.clearPendingWhatsAppAutoSend()
            }

            val launchResult = deviceActions.launchWhatsAppDirectChat(
                cleanApiDigits = contact.whatsAppApiNumber,
                body = messageBody,
                contactDisplayName = contact.displayName
            )

            if (!launchResult.success) {
                JarvisAccessibilityBridge.clearPendingWhatsAppAutoSend("Cancelled: WhatsApp launch failed")
                val errMsg = if (useBangla) {
                    "স্যার, আপনার ডিভাইসে হোয়াটসঅ্যাপ খোলা যায়নি।"
                } else {
                    "Sir, I could not launch WhatsApp on this device."
                }
                repository.logAction("comms/whatsapp_autosend", "Failed to open WhatsApp for ${contact.displayName}")
                replyAndSpeak(errMsg)
                return@launch
            }

            val confirmationMsg = when {
                accessibilityReady && useBangla ->
                    "স্যার, ${contact.displayName}-কে হোয়াটসঅ্যাপে মেসেজ পাঠানো হচ্ছে।"
                accessibilityReady ->
                    "Sending your WhatsApp message to ${contact.displayName} now, Sir."
                useBangla ->
                    "স্যার, ${contact.displayName}-এর চ্যাটে মেসেজটি লিখে হোয়াটসঅ্যাপ খুলে দিয়েছি। অ্যাক্সেসিবিলিটি সার্ভিস বন্ধ থাকায় অনুগ্রহ করে Send বাটনে ট্যাপ করুন।"
                else ->
                    "Opened WhatsApp for ${contact.displayName} with your message ready, Sir. Since Accessibility Service is off, please tap Send manually."
            }

            repository.logAction(
                "comms/whatsapp_autosend",
                if (accessibilityReady) {
                    "Confirmed & armed 10s WhatsApp auto-send to ${contact.displayName} (${contact.normalizedNumber})"
                } else {
                    "Opened manual WhatsApp draft for ${contact.displayName} (${contact.normalizedNumber})"
                }
            )
            replyAndSpeak(confirmationMsg)
        }
    }

    // ---- PRIMARY COMMAND DISPATCHER ----

    private fun shouldSyncFloatingCaptions(): Boolean =
        _deviceHubState.value.inAppAgent.isHandsFreePilotActive ||
            com.example.core.accessibility.FloatingIronManBridge.isRecentFloatingInteraction()

    fun processCommand(rawInput: String, fromVoice: Boolean = false) {
        val trimmed = rawInput.trim()
        if (trimmed.isBlank()) return
        if (shouldSyncFloatingCaptions()) {
            com.example.core.accessibility.FloatingIronManBridge.showUserTranscript(trimmed)
        }
        updateMoodFromUserText(trimmed)

        // Close inline Holo-Canvas immediately if user says/types "বন্ধ করো" / "close hologram" while open
        if (_hudState.value.holoCanvas.isOpen &&
            com.example.core.holocanvas.HoloCanvasEngine.isCloseHologramCommand(trimmed)
        ) {
            closeHoloCanvas()
            return
        }

        // Direct "Hey Jarvis" / "হে জার্ভিস" wake phrase morphs center stage to armed inline Holo-Canvas
        if (com.example.core.holocanvas.HoloCanvasEngine.isWakePhrase(trimmed)) {
            val trailing = com.example.core.holocanvas.HoloCanvasEngine.stripWakePhrase(trimmed)
            if (trailing.isBlank()) {
                onWakeWordActivated("")
                return
            }
        }

        if (!fromVoice) {
            // Auto-pause Live Soul mic cleanly whenever the user sends a typed HUD command
            pauseLiveSoulSilently("Paused while typing")
        }

        // If user tapped the Voice Edit mic inside Holo-Canvas, route dictation directly to Holo-Canvas
        if (fromVoice && isAwaitingHoloCanvasVoiceEdit) {
            isAwaitingHoloCanvasVoiceEdit = false
            submitHoloCanvasPrompt(trimmed)
            return
        }

        // Smart debounce: ultra-short 320ms identical-echo guard in Stealth Pilot Mode so rapid voice
        // commands ("নিচে টানো" -> "নিচে টানো" -> "ভিডিও প্লে করো") fire instantaneously without delay!
        val nowMs = System.currentTimeMillis()
        val normalized = trimmed.lowercase(java.util.Locale.ROOT)
        val elapsedSinceLast = nowMs - lastCommandProcessedAtMs
        val isPilotTurbo = _deviceHubState.value.inAppAgent.isHandsFreePilotActive
        if (isPilotTurbo) {
            if (elapsedSinceLast < 320L && normalized == lastCommandNormalized) {
                Log.d(TAG, "Debounced immediate echo within 320ms in Pilot mode: $trimmed")
                return
            }
        } else if (elapsedSinceLast < 2_000L && (fromVoice || normalized == lastCommandNormalized)) {
            Log.d(TAG, "Debounced rapid/duplicate command within 2s cooldown: $trimmed")
            return
        }
        lastCommandProcessedAtMs = nowMs
        lastCommandNormalized = normalized

        // Support voice/text selection when multiple WhatsApp contacts matched
        val activeChoice = _pendingWhatsAppChoice.value
        if (activeChoice != null) {
            if (WhatsAppCommandParser.isNegativeCancellation(trimmed)) {
                dismissWhatsAppContactChoice()
                showToast("WhatsApp message cancelled.")
                return
            }
            val picked = matchContactChoiceByVoice(trimmed, activeChoice.candidates)
            if (picked != null) {
                selectWhatsAppContactCandidate(picked)
                return
            }
        }

        // Support voice/text confirmation when a Mandatory Confirmation Dialog is active
        val activePending = _pendingConfirmation.value
        if (activePending != null) {
            if (WhatsAppCommandParser.isAffirmativeConfirmation(trimmed)) {
                confirmAndExecutePending()
                return
            }
            if (WhatsAppCommandParser.isNegativeCancellation(trimmed)) {
                dismissConfirmation()
                showToast("Action aborted.")
                return
            }
        }

        // Hands-Free Smart Notification inline voice reply dictation & confirmation
        val activeNotif = NotificationReaderBridge.state.value.activeIncoming
        if (activeNotif != null && activeNotif.canDirectReply) {
            if (isAwaitingNotificationVoiceReply) {
                isAwaitingNotificationVoiceReply = false
                if (WhatsAppCommandParser.isNegativeCancellation(trimmed)) {
                    dismissNotificationBanner()
                    showToast("Reply cancelled.")
                    return
                }
                NotificationReaderBridge.updatePendingReplyDraft(trimmed)
                val useBangla = settings.value.languageMode != "EN" || trimmed.any { it in '\u0980'..'\u09FF' }
                val confirmPrompt = if (useBangla) {
                    "${activeNotif.sender}-কে উত্তর হিসেবে '$trimmed' পাঠাবো? নিশ্চিত হলে 'হ্যাঁ' বলুন অথবা Confirm ট্যাপ করুন।"
                } else {
                    "Ready to reply '$trimmed' to ${activeNotif.sender}. Say Yes or tap Confirm & Send to send."
                }
                voiceEngine.speak(confirmPrompt, forceSpeak = true)
                return
            } else if (NotificationReaderBridge.state.value.pendingReplyDraft.isNotBlank()) {
                if (WhatsAppCommandParser.isAffirmativeConfirmation(trimmed)) {
                    confirmSendNotificationDirectReply()
                    return
                }
                if (WhatsAppCommandParser.isNegativeCancellation(trimmed)) {
                    dismissNotificationBanner()
                    return
                }
            } else if (fromVoice && (WhatsAppCommandParser.isAffirmativeConfirmation(trimmed) ||
                    trimmed.lowercase().startsWith("reply") || trimmed.contains("রিপ্লাই"))
            ) {
                startVoiceReplyForNotification()
                return
            }
        }

        // Real-Time Two-Way Voice Translator Mode: route speech directly to instant translation
        if (_hudState.value.voiceTranslator.isActive) {
            val lowerTr = trimmed.lowercase()
            val isStoppingTranslator = lowerTr.contains("stop translator") ||
                lowerTr.contains("close translator") ||
                lowerTr.contains("exit translator") ||
                lowerTr.contains("translator off") ||
                trimmed.contains("দোভাষী বন্ধ")
            if (isStoppingTranslator) {
                toggleTranslatorMode(enable = false, pair = null, isBangla = trimmed.any { it in '\u0980'..'\u09FF' })
                return
            }
            translateSpokenInput(trimmed)
            return
        }

        viewModelScope.launch {
            repository.addMessage(MessageRole.USER, trimmed, InteractionMode.HUD)

            // High-priority interceptor for Holo-Canvas Live AR Camera & Object Detection voice/text commands
            // (checked BEFORE CommandRouter so "ক্যামেরাটা অন করো" or "এই জিনিসটার নাম কি?" opens Mark-LVII's
            // own Holo-Canvas AR Vision Camera instead of launching the external system camera app!)
            val preCanvas = _hudState.value.holoCanvas
            val directHoloIntent = com.example.core.holocanvas.HoloCanvasEngine.detectDirectCameraOrHoloCommand(
                rawPrompt = trimmed,
                isCanvasOpen = preCanvas.isOpen,
                isArCameraEnabled = preCanvas.isArCameraEnabled,
                currentFacing = preCanvas.cameraFacing
            )
            if (directHoloIntent != null) {
                handleHoloCanvasIntent(directHoloIntent, speakResult = true)
                return@launch
            }

            val enabledRoutines = repository.getEnabledRoutinesOnce()
            val enabledPlugins = repository.getEnabledPluginsOnce()

            when (val cmd = CommandRouter.route(trimmed, enabledRoutines, enabledPlugins)) {
                is ParsedCommand.RunRoutine -> executeRoutine(cmd.routine)
                is ParsedCommand.RunPlugin -> executePlugin(cmd.plugin, cmd.rawInput)
                is ParsedCommand.AnswerIncomingCall -> answerIncomingCallNow(cmd.rawInput)
                is ParsedCommand.SchedulePhotos -> handleParsedSchedulePhotosCommand(cmd.parsed)
                is ParsedCommand.SendWhatsAppMessage -> {
                    handleWhatsAppVoiceCommand(cmd.recipientQuery, cmd.messageBody, cmd.rawInput)
                }
                is ParsedCommand.PlayStreamingMedia -> {
                    handlePlayStreamingMedia(cmd.query, cmd.provider, cmd.isBangla)
                }
                is ParsedCommand.PlayLocalMedia -> {
                    handlePlayLocalAudio(cmd.query, cmd.isBangla)
                }
                is ParsedCommand.MediaPlaybackControl -> {
                    handleMediaPlaybackControl(cmd.action, cmd.isBangla)
                }
                is ParsedCommand.OpenApp -> {
                    val res = deviceActions.openAppByQuery(cmd.appQuery)
                    repository.logAction("actions/open_app", res.message)
                    replyAndSpeak(res.message)
                }
                is ParsedCommand.ToggleFlashlight -> toggleFlashlight(cmd.enable, speakReply = true)
                is ParsedCommand.SetRingerMode -> handleSetRingerMode(cmd.target, cmd.isBangla)
                is ParsedCommand.OpenSetting -> {
                    val res = deviceActions.openSystemSettings(cmd.target)
                    repository.logAction("actions/computer_settings", res.message)
                    replyAndSpeak(res.message)
                }
                is ParsedCommand.SetVolume -> {
                    val useBangla = trimmed.any { it in '\u0980'..'\u09FF' } || settings.value.languageMode == "BN"
                    val volResult = mediaController.setVolumePercent(cmd.percent)
                    showHudVolumeFeedback(volResult, useBangla)
                    val label = if (useBangla) volResult.labelBn else volResult.labelEn
                    repository.logAction("core/media_controller", volResult.labelEn)
                    replyAndSpeak(label)
                }
                is ParsedCommand.SendMessage -> {
                    requestSendMessage(cmd.channel, cmd.recipient, "", cmd.body)
                }
                is ParsedCommand.YouTubeSearch -> {
                    val res = deviceActions.openYouTubeSearch(cmd.query)
                    repository.logAction("actions/youtube_video", res.message)
                    replyAndSpeak(res.message)
                }
                is ParsedCommand.WebSearch -> {
                    val res = deviceActions.openWebSearch(cmd.query)
                    repository.logAction("actions/web_search", res.message)
                    replyAndSpeak(res.message)
                }
                is ParsedCommand.WeatherLookup -> {
                    val city = cmd.city ?: settings.value.userCity
                    askGeminiStream(
                        prompt = "Give a concise, live weather report for $city including current temperature, condition, humidity, and brief advice.",
                        taskLabel = "WEATHER SCAN // $city"
                    )
                }
                is ParsedCommand.FlightLookup -> {
                    askGeminiStream(
                        prompt = "Use Google Search grounding to look up live flight routes, typical airlines, duration, and status info for: ${cmd.query}",
                        taskLabel = "FLIGHT TRACKER // GROUNDED SEARCH"
                    )
                }
                is ParsedCommand.AddReminder -> {
                    val triggerMillis = System.currentTimeMillis() + cmd.delayMinutes * 60_000L
                    createReminder(
                        title = cmd.title,
                        note = if (fromVoice) "Voice-activated reminder" else "Command reminder",
                        triggerAtMillis = triggerMillis,
                        isAlarm = cmd.isAlarm,
                        speakConfirmation = true
                    )
                }
                is ParsedCommand.RememberFact -> {
                    val mappedCategory = when (cmd.category) {
                        "Dates", "Items", "Work" -> MemoryCategory.CONTEXT
                        else -> MemoryCategory.FACT
                    }
                    repository.addMemory(mappedCategory, cmd.key, cmd.value, source = if (fromVoice) "Voice [${cmd.category}]" else "HUD [${cmd.category}]")
                    val msg = if (settings.value.languageMode == "BN" || trimmed.any { it in '\u0980'..'\u09FF' }) {
                        "মনে রাখা হয়েছে স্যার (${cmd.category}): ${cmd.key} — ${cmd.value}"
                    } else {
                        "Stored in Long-Term Memory Vault, Sir (${cmd.category}): ${cmd.key} — ${cmd.value}."
                    }
                    replyAndSpeak(msg)
                }
                is ParsedCommand.RecallMemories -> handleRecallMemories(cmd.query, cmd.isBangla)
                is ParsedCommand.AnalyzeScreen -> handleAnalyzeScreen(cmd.mode, cmd.rawInput, cmd.isBangla)
                is ParsedCommand.RunSuitDiagnostics -> runSuitDiagnostics(cmd.isBangla, speakReply = true)
                is ParsedCommand.DailyMorningBriefing -> runDailyMorningBriefing(cmd.isBangla)
                is ParsedCommand.ToggleTranslatorMode -> toggleTranslatorMode(cmd.enable, cmd.pair, cmd.isBangla)
                is ParsedCommand.OpenYouTubeStudio -> {
                    selectTab(JarvisTab.STUDIO)
                    _studioVoiceDirective.value = StudioVoiceDirective(
                        subTab = cmd.subTab,
                        topic = cmd.topic,
                        autoTriggerAction = cmd.autoTriggerAction
                    )
                    val ack = when (cmd.subTab) {
                        com.example.core.ytstudio.StudioSubTab.INBOX ->
                            "ইউটিউব ভাইরাল স্টুডিও খুলেছি স্যার—লাইভ ট্রেন্ড ও ইনবক্স চেক করছি।"
                        com.example.core.ytstudio.StudioSubTab.AI_PROMPT ->
                            "ইউটিউব স্টুডিওতে এ-আই ভিডিও প্রম্পট ও এস-ই-ও তৈরি করছি স্যার।"
                        com.example.core.ytstudio.StudioSubTab.VIDEO_CRITIC ->
                            "ভিডিও রিভিউয়ার খুলেছি স্যার—গ্যালারি থেকে আপনার ভিডিও সিলেক্ট করলেই ভুল-ঠিক বলে দেব।"
                        com.example.core.ytstudio.StudioSubTab.SCHEDULER ->
                            "স্মার্ট ভাইরাল টাইম সিডিউলার খুলেছি স্যার—সেরা পিক-টাইম বেছে সিডিউল করুন।"
                        com.example.core.ytstudio.StudioSubTab.CHANNEL_KIT ->
                            "নতুন চ্যানেল ক্রিয়েটর কিট তৈরি করছি স্যার।"
                    }
                    replyAndSpeak(ack)
                }
                is ParsedCommand.UndoLastAction -> {
                    val undoable = actionLogs.value.firstOrNull { it.canUndo && !it.isUndone }
                    if (undoable != null) {
                        undoAction(undoable)
                    } else {
                        replyAndSpeak("No reversible action found in recent history, Sir.")
                    }
                }
                is ParsedCommand.AccessibilityGlobal -> {
                    performAccessibilityGlobal(cmd.action, speakReply = true)
                }
                is ParsedCommand.AccessibilityGesture -> {
                    performAccessibilityGesture(cmd.direction, speakReply = false)
                }
                is ParsedCommand.AccessibilityClick -> {
                    performAccessibilityClick(cmd.targetText, speakReply = true)
                }
                is ParsedCommand.AccessibilityType -> {
                    performAccessibilityTyping(cmd.text, speakReply = true)
                }
                is ParsedCommand.ReadDeviceApps -> {
                    readHomeOrInstalledApps(
                        homeScreenOnly = cmd.homeScreenOnly,
                        rawInput = cmd.rawInput
                    )
                }
                is ParsedCommand.ExplainInstalledApps -> {
                    if (cmd.specificAppQuery.isNullOrBlank()) {
                        scanAndExplainAllInstalledApps(speakSummary = true)
                    } else {
                        explainSpecificInstalledApp(cmd.specificAppQuery, speakResult = true)
                    }
                }
                is ParsedCommand.ToggleHandsFreePilot -> {
                    toggleHandsFreePilot(cmd.enable)
                }
                is ParsedCommand.GuideAppScreen -> {
                    openAndGuideAppScreen(cmd.appQuery, speakResult = true)
                }
                is ParsedCommand.CurrentScreenTask -> {
                    runTaskOnCurrentForegroundScreen(cmd.goal, speakResult = true)
                }
                is ParsedCommand.SmartComposeAndType -> {
                    runSmartComposeAndType(
                        instruction = cmd.instruction,
                        targetAppQuery = cmd.targetAppQuery,
                        recipientName = cmd.recipientName,
                        autoSend = cmd.autoSend,
                        speakResult = true
                    )
                }
                is ParsedCommand.RunInAppTask -> {
                    startInAppTaskAgent(
                        appQuery = cmd.appQuery,
                        goal = cmd.taskGoal,
                        speakResult = true
                    )
                }
                is ParsedCommand.ToggleGirlfriendMode -> {
                    val alreadyGf = settings.value.assistantPersonality == "GIRLFRIEND"
                    if (cmd.startSpokenEnglish && alreadyGf) {
                        if (!settings.value.girlfriendSpokenEnglishEnabled) {
                            repository.updateSettings { it.copy(girlfriendSpokenEnglishEnabled = true) }
                        }
                        val hasGroq = com.example.core.ai.GroqChatClient.parseApiKeys(settings.value.groqApiKeys).isNotEmpty()
                        val label = if (hasGroq) "NEURAL CORE // GROQ INSTANT" else "NEURAL CORE // GEMINI 3.8"
                        askGeminiStream(cmd.rawInput, label)
                    } else {
                        toggleGirlfriendMode(
                            enabled = cmd.enable,
                            speakGreeting = true,
                            startSpokenEnglish = cmd.startSpokenEnglish
                        )
                    }
                }
                is ParsedCommand.OpenIslamicDeenHub -> {
                    if (settings.value.assistantPersonality != "GIRLFRIEND") {
                        repository.updateSettings {
                            it.copy(
                                assistantPersonality = "GIRLFRIEND",
                                voiceGenderMode = "FEMALE",
                                geminiVoiceOverride = "Leda",
                                liveSoulVoicePreset = "Leda"
                            )
                        }
                    }
                    openIslamicDeenHub(cmd.tab)
                    val openReply = when (cmd.tab) {
                        com.example.core.islamic.IslamicHubTab.QURAN ->
                            "পবিত্র কুরআন শরীফের ১১৪টি সূরার গাইড খুলে দিয়েছি। যেকোনো সূরায় ট্যাপ করে আরবি, উচ্চারণ ও বাংলা অর্থ পড়তে পারো।"
                        com.example.core.islamic.IslamicHubTab.BUKHARI ->
                            "সহীহ বুখারী শরীফের ৯৭টি কিতাব ও হাদীসের ভান্ডার খুলে দিয়েছি। যেকোনো হাদীস নম্বর বা কিতাব খুঁজে পড়তে পারো।"
                        com.example.core.islamic.IslamicHubTab.NAMAZ ->
                            "পাঁচ ওয়াক্ত নামাজ শিক্ষার সম্পূর্ণ গাইড খুলে দিয়েছি—ওযু, রাকাত চার্ট ও ধাপে ধাপে ১২টি ধাপ আরবি উচ্চারণসহ দেখে নাও।"
                        com.example.core.islamic.IslamicHubTab.HISTORY ->
                            "মুসলিম শরীয়াহ ও ইসলামের ঐতিহাসিক ইতিহাসের গাইড খুলে দিয়েছি। নবীজীর সীরাত, খুলাফায়ে রাশেদীন ও শরীয়াহর মূল কথা পড়ো।"
                    }
                    repository.addMessage(MessageRole.JARVIS, openReply, InteractionMode.HUD)
                    voiceEngine.speak(openReply)
                }
                is ParsedCommand.OpenNewsSportsHub -> {
                    if (settings.value.assistantPersonality != "GIRLFRIEND") {
                        repository.updateSettings {
                            it.copy(
                                assistantPersonality = "GIRLFRIEND",
                                voiceGenderMode = "FEMALE",
                                geminiVoiceOverride = "Leda",
                                liveSoulVoicePreset = "Leda"
                            )
                        }
                    }
                    openNewsSportsHub(cmd.tab)
                    val openReply = when (cmd.tab) {
                        com.example.core.news.NewsSportsHubTab.NATIONAL ->
                            "জান, আজকের দেশের তাজা খবরগুলো খুলে দিয়েছি। চাইলে 'মুখে শোনাও' বাটনে ট্যাপ করো, আমি সব পড়ে শোনাবো!"
                        com.example.core.news.NewsSportsHubTab.INTERNATIONAL ->
                            "জান, বিদেশের আর আন্তর্জাতিক সর্বশেষ খবরগুলো খুলে দিয়েছি—দেখে নাও অথবা আমাকে বলো শোনাতে!"
                        com.example.core.news.NewsSportsHubTab.CRICKET ->
                            "এই নাও জান, লাইভ ক্রিকেট স্কোরবোর্ড আর তাজা ক্রিকেট আপডেট খুলে দিয়েছি!"
                        com.example.core.news.NewsSportsHubTab.ALL_SPORTS ->
                            "জান, ফুটবল, ক্রিকেটসহ বিশ্ব খেলাধুলার সব লাইভ স্কোর আর তাজা খবর খুলে দিয়েছি!"
                    }
                    repository.addMessage(MessageRole.JARVIS, openReply, InteractionMode.HUD)
                    voiceEngine.speak(openReply)
                }
                is ParsedCommand.ScanUserMood -> {
                    triggerImmediateMoodScan(speakResult = true)
                }
                is ParsedCommand.AskAi -> {
                    trackGirlfriendSpokenEnglishProgress(cmd.prompt)
                    val activeHolo = _hudState.value.hologramScanner
                    val curCanvas = _hudState.value.holoCanvas
                    val holoIntent = com.example.core.holocanvas.HoloCanvasEngine.detectHoloIntent(
                        rawPrompt = cmd.prompt,
                        isCanvasOpen = curCanvas.isOpen,
                        hasExistingVisual = curCanvas.frames.isNotEmpty(),
                        isArCameraEnabled = curCanvas.isArCameraEnabled,
                        currentFacing = curCanvas.cameraFacing
                    )
                    val pilotActive = _deviceHubState.value.inAppAgent.isHandsFreePilotActive
                    val externalAppOpen = JarvisAccessibilityBridge.state.value.isOperational &&
                        JarvisAccessibilityBridge.isExternalAppInForeground(appContext.packageName)

                    if (activeHolo.isActive && activeHolo.bitmap != null && !activeHolo.isScanning) {
                        askHologramFollowUp(cmd.prompt)
                    } else if (holoIntent != null) {
                        handleHoloCanvasIntent(holoIntent, speakResult = true)
                    } else if (pilotActive && externalAppOpen && looksLikeInAppActionCommand(cmd.prompt)) {
                        runTaskOnCurrentForegroundScreen(cmd.prompt, speakResult = false)
                    } else {
                        val hasGroq = com.example.core.ai.GroqChatClient.parseApiKeys(settings.value.groqApiKeys).isNotEmpty()
                        val label = if (hasGroq) "NEURAL CORE // GROQ INSTANT" else "NEURAL CORE // GEMINI 3.8"
                        askGeminiStream(cmd.prompt, label)
                    }
                }
            }
        }
    }

    // ---- ACCESSIBILITY SERVICE & SAFETY SHIELD ----

    fun refreshAccessibilityStatus() {
        JarvisAccessibilityBridge.refreshSystemEnabledStatus(appContext)
        if (_deviceHubState.value.inAppAgent.isHandsFreePilotActive) {
            com.example.core.accessibility.FloatingIronManMicService.armInStandby(appContext)
        }
    }

    fun openAccessibilitySettings() {
        val opened = JarvisAccessibilityBridge.openAccessibilitySettings(appContext)
        viewModelScope.launch {
            repository.logAction("core/accessibility", "Opened Android Accessibility Settings")
        }
        showToast(if (opened) "Select 'Mark-LVII (JARVIS Hands-Free)' to enable." else "Could not open Accessibility Settings.")
    }

    fun addExcludedAccessibilityPackage(packageName: String) {
        val clean = packageName.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            repository.updateSettings { current ->
                current.copy(excludedAccessibilityPackages = current.excludedAccessibilityPackages + clean)
            }
            repository.logAction("core/accessibility", "Added '$clean' to Safety Shield Excluded Apps")
            showToast("Added '$clean' to Excluded Apps.")
        }
    }

    fun removeExcludedAccessibilityPackage(packageName: String) {
        viewModelScope.launch {
            repository.updateSettings { current ->
                current.copy(excludedAccessibilityPackages = current.excludedAccessibilityPackages - packageName)
            }
            repository.logAction("core/accessibility", "Removed '$packageName' from Excluded Apps")
            showToast("Removed '$packageName' from custom exclusions.")
        }
    }

    fun performAccessibilityGlobal(action: SafeGlobalAction, speakReply: Boolean = false) {
        viewModelScope.launch {
            val res = JarvisAccessibilityBridge.performGlobalAction(action)
            repository.logAction("core/accessibility", res.message)
            if (speakReply) replyAndSpeak(res.message) else showToast(res.message)
        }
    }

    fun performAccessibilityGesture(direction: SafeGestureDirection, speakReply: Boolean = false) {
        viewModelScope.launch {
            val res = JarvisAccessibilityBridge.performGesture(direction)
            repository.logAction("core/accessibility", res.message)
            if (speakReply) replyAndSpeak(res.message) else showToast(res.message)
        }
    }

    fun performAccessibilityClick(targetText: String, speakReply: Boolean = false) {
        val clean = targetText.trim()
        if (clean.isBlank()) return

        // Mandatory User Confirmation Gate — NEVER bypassed for sensitive/irreversible UI clicks
        if (AccessibilitySafetyShield.requiresConfirmation(clean)) {
            voiceEngine.speak("Please confirm before I tap $clean.")
            _pendingConfirmation.value = PendingConfirmation(
                title = "Confirm Sensitive UI Tap",
                description = "JARVIS requires explicit voice or tap confirmation before clicking irreversible/sensitive control:\n\"$clean\"",
                moduleTag = "core/accessibility (Safety Gate)",
                onConfirm = {
                    viewModelScope.launch {
                        val res = JarvisAccessibilityBridge.clickByText(
                            targetText = clean,
                            confirmedByUser = true,
                            useOverlayPrompt = false
                        )
                        repository.logAction("core/accessibility", res.message)
                        if (speakReply) replyAndSpeak(res.message) else showToast(res.message)
                    }
                }
            )
            return
        }

        viewModelScope.launch {
            val res = JarvisAccessibilityBridge.clickByText(
                targetText = clean,
                confirmedByUser = false,
                useOverlayPrompt = true
            )
            if (res.needsConfirmation) {
                val label = res.matchedLabel.ifBlank { clean }
                voiceEngine.speak("Please confirm before I tap $label.")
                _pendingConfirmation.value = PendingConfirmation(
                    title = "Confirm Sensitive UI Tap",
                    description = "Detected sensitive control \"$label\". Confirm to proceed with tap.",
                    moduleTag = "core/accessibility (Safety Gate)",
                    onConfirm = {
                        viewModelScope.launch {
                            val confirmedRes = JarvisAccessibilityBridge.clickByText(
                                targetText = clean,
                                confirmedByUser = true,
                                useOverlayPrompt = false
                            )
                            repository.logAction("core/accessibility", confirmedRes.message)
                            if (speakReply) replyAndSpeak(confirmedRes.message) else showToast(confirmedRes.message)
                        }
                    }
                )
            } else {
                repository.logAction("core/accessibility", res.message)
                if (speakReply) replyAndSpeak(res.message) else showToast(res.message)
            }
        }
    }

    fun performAccessibilityTyping(text: String, speakReply: Boolean = false) {
        if (text.isBlank()) return
        viewModelScope.launch {
            val res = JarvisAccessibilityBridge.typeText(text)
            repository.logAction("core/accessibility", res.message)
            if (speakReply) replyAndSpeak(res.message) else showToast(res.message)
        }
    }

    fun dismissAppListCard() {
        _hudState.update { it.copy(latestAppListCard = null) }
    }

    fun readHomeOrInstalledApps(
        homeScreenOnly: Boolean,
        rawInput: String = ""
    ) {
        viewModelScope.launch {
            val useBangla = rawInput.any { it in '\u0980'..'\u09FF' } || settings.value.languageMode == "BN"
            _hudState.update {
                it.copy(
                    activeTaskLabel = if (homeScreenOnly) {
                        "HOME SCREEN SCAN // ACCESSIBILITY"
                    } else {
                        "APP INVENTORY // PACKAGEMANAGER"
                    }
                )
            }

            if (homeScreenOnly) {
                JarvisAccessibilityBridge.refreshSystemEnabledStatus(appContext)
                val serviceConnected = JarvisAccessibilityBridge.state.value.isServiceConnected

                if (serviceConnected) {
                    val scan = JarvisAccessibilityBridge.scanHomeScreenApps()
                    if (scan.success && scan.appLabels.isNotEmpty()) {
                        val apps = scan.appLabels
                        val spokenList = apps.take(18).joinToString(", ")
                        val spoken = if (useBangla) {
                            val bnCount = SystemMonitor.toBengaliDigits(apps.size.toString())
                            val extra = if (apps.size > 18) " এবং আরও কয়েকটি অ্যাপ রয়েছে।" else "।"
                            "স্যার, আপনার হোম স্ক্রিনে মোট $bnCount টি অ্যাপ পাওয়া গেছে: $spokenList$extra"
                        } else {
                            val extra = if (apps.size > 18) ", and ${apps.size - 18} more." else "."
                            "Sir, I found ${apps.size} apps on your home screen: $spokenList$extra"
                        }

                        val chatBody = if (useBangla) {
                            "হোম স্ক্রিনে পাওয়া অ্যাপসমূহ (${SystemMonitor.toBengaliDigits(apps.size.toString())} টি):\n" +
                                apps.joinToString(" • ")
                        } else {
                            "Visible Home Screen Apps (${apps.size}):\n" +
                                apps.joinToString(" • ")
                        }

                        _hudState.update {
                            it.copy(
                                latestAppListCard = AppListCardData(
                                    title = if (useBangla) "হোম স্ক্রিন অ্যাপস" else "HOME SCREEN APPS",
                                    subtitle = if (useBangla) {
                                        "অ্যাক্সেসিবিলিটি স্ক্যানে পাওয়া অ্যাপগুলো — যেকোনো অ্যাপে ট্যাপ করে সরাসরি খুলুন।"
                                    } else {
                                        "Detected live via Jarvis Accessibility Service — tap any app to launch."
                                    },
                                    apps = apps,
                                    source = AppListSource.HOME_SCREEN_ACCESSIBILITY,
                                    spokenSummary = spoken,
                                    showEnableAccessibilityButton = false
                                ),
                                activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                            )
                        }
                        repository.addMessage(MessageRole.JARVIS, chatBody, InteractionMode.HUD)
                        repository.logAction("core/accessibility", "Scanned ${apps.size} home screen apps")
                        voiceEngine.speak(spoken)
                        return@launch
                    }
                }

                // Fallback to PackageManager launchable apps when Accessibility Service is disabled or launcher returned empty
                val installed = withContext(Dispatchers.IO) {
                    deviceActions.listUserInstalledAppsWithFallback()
                }
                val labels = installed.map { it.label }.distinct()
                val spokenList = labels.take(16).joinToString(", ")
                val spoken = if (useBangla) {
                    val bnCount = SystemMonitor.toBengaliDigits(labels.size.toString())
                    if (labels.isEmpty()) {
                        "স্যার, অ্যাক্সেসিবিলিটি সার্ভিস বন্ধ থাকায় হোম স্ক্রিন স্ক্যান করা যায়নি এবং কোনো লঞ্চযোগ্য অ্যাপ পাওয়া যায়নি।"
                    } else {
                        "স্যার, অ্যাক্সেসিবিলিটি সার্ভিস এখন বন্ধ আছে। তাই আপনার ফোনে ইনস্টল থাকা $bnCount টি অ্যাপের তালিকা বলছি: $spokenList। সঠিক হোম স্ক্রিন অ্যাপ পড়ার জন্য অ্যাক্সেসিবিলিটি চালু করুন।"
                    }
                } else {
                    if (labels.isEmpty()) {
                        "Sir, Accessibility Service is currently disabled, and no launchable apps were detected."
                    } else {
                        "Sir, Accessibility Service is currently disabled, so I cannot read the exact home screen layout. Here are ${labels.size} installed apps on your device instead: $spokenList. You can enable Accessibility Service below for exact home screen reading."
                    }
                }

                val chatBody = if (useBangla) {
                    "অ্যাক্সেসিবিলিটি সার্ভিস বন্ধ আছে — ইনস্টল করা অ্যাপসমূহ (${SystemMonitor.toBengaliDigits(labels.size.toString())} টি):\n" +
                        labels.joinToString(" • ")
                } else {
                    "Accessibility Service is disabled — showing Installed Launchable Apps (${labels.size}):\n" +
                        labels.joinToString(" • ")
                }

                _hudState.update {
                    it.copy(
                        latestAppListCard = AppListCardData(
                            title = if (useBangla) "ইনস্টল করা অ্যাপস (ফলব্যাক)" else "INSTALLED APPS (FALLBACK)",
                            subtitle = if (useBangla) {
                                "অ্যাক্সেসিবিলিটি সার্ভিস বন্ধ থাকায় PackageManager থেকে অ্যাপ তালিকা দেখানো হচ্ছে। নিচের বাটনে ট্যাপ করে চালু করুন।"
                            } else {
                                "Accessibility Service is disabled. Showing launchable apps via PackageManager — tap any app to open."
                            },
                            apps = labels,
                            source = AppListSource.INSTALLED_PACKAGE_MANAGER_FALLBACK,
                            spokenSummary = spoken,
                            showEnableAccessibilityButton = !serviceConnected
                        ),
                        activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                    )
                }
                repository.addMessage(MessageRole.JARVIS, chatBody, InteractionMode.HUD)
                repository.logAction("actions/open_app", "Home screen reader fell back to PackageManager (${labels.size} apps)")
                voiceEngine.speak(spoken)
                return@launch
            }

            // Direct "List my installed apps" request via PackageManager
            val installed = withContext(Dispatchers.IO) {
                deviceActions.listUserInstalledAppsWithFallback()
            }
            val labels = installed.map { it.label }.distinct()
            val spokenList = labels.take(18).joinToString(", ")
            val spoken = if (useBangla) {
                val bnCount = SystemMonitor.toBengaliDigits(labels.size.toString())
                if (labels.isEmpty()) {
                    "স্যার, আপনার ডিভাইসে কোনো লঞ্চযোগ্য অ্যাপ পাওয়া যায়নি।"
                } else {
                    "স্যার, আপনার ফোনে মোট $bnCount টি ইনস্টল করা অ্যাপ রয়েছে: $spokenList।"
                }
            } else {
                if (labels.isEmpty()) {
                    "Sir, no launchable installed apps were found on this device."
                } else {
                    val extra = if (labels.size > 18) ", and ${labels.size - 18} more." else "."
                    "Sir, you have ${labels.size} launchable apps installed: $spokenList$extra"
                }
            }

            val chatBody = if (useBangla) {
                "ইনস্টল করা অ্যাপসমূহ (${SystemMonitor.toBengaliDigits(labels.size.toString())} টি):\n" +
                    labels.joinToString(" • ")
            } else {
                "Installed Launchable Apps (${labels.size}):\n" +
                    labels.joinToString(" • ")
            }

            _hudState.update {
                it.copy(
                    latestAppListCard = AppListCardData(
                        title = if (useBangla) "ইনস্টল করা অ্যাপসমূহ" else "INSTALLED APPS",
                        subtitle = if (useBangla) {
                            "PackageManager থেকে প্রাপ্ত অ্যাপ তালিকা — যেকোনো অ্যাপে ট্যাপ করে খুলুন।"
                        } else {
                            "Detected via Android PackageManager — tap any app chip to launch."
                        },
                        apps = labels,
                        source = AppListSource.INSTALLED_PACKAGE_MANAGER,
                        spokenSummary = spoken,
                        showEnableAccessibilityButton = !accessibilityState.value.isOperational
                    ),
                    activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                )
            }
            repository.addMessage(MessageRole.JARVIS, chatBody, InteractionMode.HUD)
            repository.logAction("actions/open_app", "Listed ${labels.size} installed launchable apps")
            voiceEngine.speak(spoken)
        }
    }

    // ---- HOLOGRAPHIC PHOTO SCANNER & GEMINI VISION ANALYZER ----

    fun scanHologramPhotoUri(uri: Uri) {
        hologramJob?.cancel()
        _selectedTab.value = JarvisTab.HUD
        hologramJob = viewModelScope.launch {
            _hudState.update {
                it.copy(
                    hologramScanner = HologramScannerUiState(
                        isActive = true,
                        imageName = "Loading visual feed...",
                        bitmap = null,
                        isScanning = true,
                        scanStageLabel = "INITIALIZING HOLOGRAPHIC PROJECTOR..."
                    ),
                    activeTaskLabel = "HOLOGRAM SCANNER // LOADING PHOTO"
                )
            }
            try {
                val loaded = fileProcessor.loadImageUri(uri)
                val bmp = loaded.bitmaps.firstOrNull()
                    ?: throw IllegalStateException("Selected image could not be projected.")
                runHologramDeepAnalysis(bmp, loaded.displayName)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Hologram gallery load failed", e)
                _hudState.update {
                    it.copy(
                        hologramScanner = it.hologramScanner.copy(
                            isScanning = false,
                            errorMessage = e.localizedMessage ?: "Failed to load image for holographic projection."
                        ),
                        activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                    )
                }
            }
        }
    }

    fun scanHologramPhotoBitmap(bitmap: Bitmap) {
        hologramJob?.cancel()
        _selectedTab.value = JarvisTab.HUD
        hologramJob = viewModelScope.launch {
            val captureName = "holo_capture_${System.currentTimeMillis() % 10000}.png"
            runHologramDeepAnalysis(bitmap, captureName)
        }
    }

    private suspend fun runHologramDeepAnalysis(bitmap: Bitmap, imageName: String) {
        deviceActions.vibratePulse(35L)
        _hudState.update {
            it.copy(
                hologramScanner = HologramScannerUiState(
                    isActive = true,
                    imageName = imageName,
                    bitmap = bitmap,
                    isScanning = true,
                    scanStageLabel = "SWEEPING LASER // EXTRACTING OBJECTS, OCR & INSIGHTS..."
                ),
                activeTaskLabel = "HOLOGRAM SCANNER // GEMINI VISION ACTIVE"
            )
        }
        try {
            val analysis = aiEngine.analyzeHologramPhoto(
                bitmap = bitmap,
                languageMode = settings.value.languageMode
            )
            _hudState.update {
                it.copy(
                    hologramScanner = it.hologramScanner.copy(
                        isScanning = false,
                        scanStageLabel = "ANALYSIS COMPLETE",
                        analysis = analysis,
                        errorMessage = null
                    ),
                    activeTaskLabel = "HOLOGRAM LOCKED // VOICE SUMMARY ACTIVE"
                )
            }
            repository.addMessage(
                role = MessageRole.JARVIS,
                content = "Hologram Scan — ${analysis.title}\n${analysis.fullFormattedReport}",
                mode = InteractionMode.VISION
            )
            repository.logAction("actions/hologram_scanner", "Analyzed hologram photo: ${analysis.title}")
            // Automatically speak clear summary aloud via active TTS engine (Gemini Studio Voice)
            voiceEngine.speak(analysis.voiceSummary)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Hologram Gemini Vision analysis failed", e)
            _hudState.update {
                it.copy(
                    hologramScanner = it.hologramScanner.copy(
                        isScanning = false,
                        errorMessage = e.localizedMessage ?: "Gemini Vision analysis failed. Please retry."
                    ),
                    activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                )
            }
        }
    }

    fun askHologramFollowUp(question: String) {
        val cleanQuestion = question.trim()
        val currentHolo = _hudState.value.hologramScanner
        val bmp = currentHolo.bitmap ?: return
        if (cleanQuestion.isBlank() || currentHolo.isAnsweringFollowUp) return

        viewModelScope.launch {
            _hudState.update {
                it.copy(
                    hologramScanner = it.hologramScanner.copy(
                        isAnsweringFollowUp = true,
                        errorMessage = null
                    ),
                    activeTaskLabel = "HOLOGRAM Q&A // GEMINI VISION"
                )
            }
            try {
                val previousReport = currentHolo.analysis?.fullFormattedReport.orEmpty()
                val historyPairs = currentHolo.followUps.map { it.question to it.answer }
                val answer = aiEngine.answerHologramFollowUp(
                    bitmap = bmp,
                    previousReport = previousReport,
                    followUpHistory = historyPairs,
                    question = cleanQuestion,
                    languageMode = settings.value.languageMode
                )
                val newTurn = HologramFollowUpTurn(question = cleanQuestion, answer = answer.text)
                _hudState.update {
                    it.copy(
                        hologramScanner = it.hologramScanner.copy(
                            isAnsweringFollowUp = false,
                            followUps = it.hologramScanner.followUps + newTurn
                        ),
                        activeTaskLabel = "HOLOGRAM LOCKED // VOICE REPLY ACTIVE"
                    )
                }
                repository.addMessage(
                    role = MessageRole.JARVIS,
                    content = answer.text,
                    mode = InteractionMode.VISION
                )
                repository.logAction("actions/hologram_scanner", "Answered hologram follow-up Q&A")
                voiceEngine.speak(answer.text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Hologram follow-up failed", e)
                _hudState.update {
                    it.copy(
                        hologramScanner = it.hologramScanner.copy(
                            isAnsweringFollowUp = false,
                            errorMessage = e.localizedMessage ?: "Could not answer hologram follow-up."
                        ),
                        activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                    )
                }
            }
        }
    }

    fun closeHologramScanner() {
        hologramJob?.cancel()
        hologramJob = null
        _hudState.update {
            it.copy(
                hologramScanner = HologramScannerUiState(),
                activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
            )
        }
    }

    private fun askGeminiStream(prompt: String, taskLabel: String) {
        activeAiJob?.cancel()
        activeAiJob = viewModelScope.launch {
            _hudState.update {
                it.copy(
                    isAiThinking = true,
                    streamingReply = "",
                    streamingCitations = emptyList(),
                    errorBanner = null,
                    activeTaskLabel = taskLabel
                )
            }
            try {
                val history = repository.getRecentMessages(6)
                val mems = repository.getAllMemoriesOnce()
                val curSettings = settings.value
                val telemetry = _hudState.value.telemetry.toPromptSummary()

                val liveMoodFrame = if (curSettings.moodSensorEnabled) {
                    moodSensorEngine.peekLatestLiveJpegCopy(5_500L)
                } else null

                aiEngine.streamConversation(
                    userPrompt = prompt,
                    history = history,
                    memories = mems,
                    settings = curSettings,
                    telemetrySummary = telemetry,
                    currentMood = _hudState.value.moodSensor.detectedMood,
                    liveMoodCue = _hudState.value.moodSensor.lastVisionCue,
                    liveCameraFrameJpeg = liveMoodFrame
                ).collect { update ->
                    if (update.error != null) {
                        val safeErr = sanitizeHudError(update.error) ?: update.error
                        if (isQuotaOrRestingNotice(safeErr)) {
                            val restingReply = "স্যার, AI সার্ভার এখন একটু ব্যস্ত আছে—কয়েক সেকেন্ড পর আবার বলুন।"
                            if (shouldSyncFloatingCaptions()) {
                                com.example.core.accessibility.FloatingIronManBridge.showJarvisReply(
                                    text = restingReply,
                                    isSpeakingNow = true
                                )
                                viewModelScope.launch { voiceEngine.speak(restingReply) }
                            }
                            _hudState.update {
                                it.copy(
                                    isAiThinking = false,
                                    streamingReply = "",
                                    errorBanner = null,
                                    statusToast = com.example.core.ai.GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE,
                                    activeTaskLabel = "STANDBY // RETRY READY"
                                )
                            }
                        } else {
                            if (shouldSyncFloatingCaptions()) {
                                com.example.core.accessibility.FloatingIronManBridge.showJarvisReply(
                                    text = safeErr,
                                    isSpeakingNow = true
                                )
                                viewModelScope.launch { voiceEngine.speak(safeErr) }
                            }
                            _hudState.update {
                                it.copy(
                                    isAiThinking = false,
                                    streamingReply = "",
                                    errorBanner = safeErr,
                                    activeTaskLabel = "ERROR // RETRY READY"
                                )
                            }
                        }
                    } else if (!update.isFinal) {
                        if (update.partialText.isNotBlank() && shouldSyncFloatingCaptions()) {
                            com.example.core.accessibility.FloatingIronManBridge.showJarvisReply(
                                text = update.partialText,
                                isSpeakingNow = false
                            )
                        }
                        _hudState.update {
                            it.copy(
                                streamingReply = update.partialText,
                                streamingCitations = update.citations,
                                spokenCaptionText = if (update.partialText.isNotBlank()) update.partialText else it.spokenCaptionText,
                                captionUpdatedAtMs = if (update.partialText.isNotBlank()) System.currentTimeMillis() else it.captionUpdatedAtMs
                            )
                        }
                    } else {
                        val finalText = update.partialText.trim()
                        if (finalText.isNotBlank()) {
                            if (shouldSyncFloatingCaptions()) {
                                com.example.core.accessibility.FloatingIronManBridge.showJarvisReply(
                                    text = finalText,
                                    isSpeakingNow = true
                                )
                            }
                            // Render text reply on the HUD immediately BEFORE TTS audio generation starts
                            _hudState.update {
                                it.copy(
                                    isAiThinking = false,
                                    streamingReply = "",
                                    streamingCitations = emptyList(),
                                    errorBanner = null,
                                    spokenCaptionText = finalText,
                                    captionUpdatedAtMs = System.currentTimeMillis(),
                                    activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                                )
                            }
                            repository.addMessage(
                                role = MessageRole.JARVIS,
                                content = finalText,
                                mode = InteractionMode.HUD,
                                citations = update.citations
                            )
                            updateGirlfriendChestEffectFromText(finalText)
                            // Speak asynchronously in background so Gemini TTS NEVER blocks HUD text display
                            viewModelScope.launch {
                                voiceEngine.speak(finalText)
                            }
                        } else {
                            val emptyMsg = "স্যার, সার্ভার থেকে উত্তর আসেনি—আবার একবার বলুন।"
                            if (shouldSyncFloatingCaptions()) {
                                com.example.core.accessibility.FloatingIronManBridge.showJarvisReply(
                                    text = emptyMsg,
                                    isSpeakingNow = true
                                )
                                viewModelScope.launch { voiceEngine.speak(emptyMsg) }
                            }
                            _hudState.update {
                                it.copy(
                                    isAiThinking = false,
                                    streamingReply = "",
                                    errorBanner = "Empty reply received from AI server. Please try again.",
                                    activeTaskLabel = "ERROR // RETRY READY"
                                )
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Typed chat request failed unexpectedly", e)
                val errMsg = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "AI request failed. Please retry."
                if (isQuotaOrRestingNotice(errMsg)) {
                    val restingReply = "স্যার, AI সার্ভার এখন একটু ব্যস্ত আছে—কয়েক সেকেন্ড পর আবার বলুন।"
                    if (shouldSyncFloatingCaptions()) {
                        com.example.core.accessibility.FloatingIronManBridge.showJarvisReply(
                            text = restingReply,
                            isSpeakingNow = true
                        )
                        viewModelScope.launch { voiceEngine.speak(restingReply) }
                    }
                    _hudState.update {
                        it.copy(
                            isAiThinking = false,
                            streamingReply = "",
                            errorBanner = null,
                            statusToast = com.example.core.ai.GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE,
                            activeTaskLabel = "STANDBY // RETRY READY"
                        )
                    }
                } else {
                    val safe = sanitizeHudError(errMsg) ?: errMsg
                    if (shouldSyncFloatingCaptions()) {
                        com.example.core.accessibility.FloatingIronManBridge.showJarvisReply(
                            text = safe,
                            isSpeakingNow = true
                        )
                        viewModelScope.launch { voiceEngine.speak(safe) }
                    }
                    _hudState.update {
                        it.copy(
                            isAiThinking = false,
                            streamingReply = "",
                            errorBanner = safe,
                            activeTaskLabel = "ERROR // RETRY READY"
                        )
                    }
                }
            }
        }
    }

    private suspend fun replyAndSpeak(text: String, citations: List<GroundingCitation> = emptyList()) {
        if (text.isNotBlank()) {
            if (shouldSyncFloatingCaptions()) {
                com.example.core.accessibility.FloatingIronManBridge.showJarvisReply(
                    text = text,
                    isSpeakingNow = true
                )
            }
            _hudState.update {
                it.copy(
                    spokenCaptionText = text,
                    captionUpdatedAtMs = System.currentTimeMillis()
                )
            }
        }
        repository.addMessage(MessageRole.JARVIS, text, InteractionMode.HUD, citations)
        voiceEngine.speak(text)
    }

    // ---- PROACTIVE BRIEFING ----

    fun refreshProactiveBriefing() {
        viewModelScope.launch {
            val city = settings.value.userCity
            val pendingCount = repository.getPendingRemindersOnce().size
            _hudState.update { it.copy(isRefreshingBriefing = true, errorBanner = null) }
            try {
                val lang = settings.value.languageMode
                val prompt = if (lang == "BN" || lang == "AUTO") {
                    "Use Google Search to get today's current weather in $city and write a 2-line friendly JARVIS briefing in Bengali (বাংলা) including temperature, condition, and noting there are $pendingCount pending reminders."
                } else {
                    "Use Google Search to get today's current weather in $city and write a 2-line crisp JARVIS briefing in English including temperature, condition, and noting there are $pendingCount pending reminders."
                }
                val result = aiEngine.generateQuickGroundedReport(prompt, settings.value)
                _hudState.update {
                    it.copy(
                        proactiveWeatherSummary = result.text,
                        isRefreshingBriefing = false
                    )
                }
                repository.logAction("actions/proactive", "Updated live Proactive Briefing for $city")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Briefing refresh failed", e)
                val safeErr = sanitizeHudError(e.localizedMessage ?: "Failed to refresh live briefing.")
                _hudState.update {
                    it.copy(
                        isRefreshingBriefing = false,
                        errorBanner = safeErr
                    )
                }
            }
        }
    }

    // ---- DEVICE ACTIONS HUB ----

    fun loadInstalledApps() {
        viewModelScope.launch(Dispatchers.IO) {
            val apps = deviceActions.listLaunchableApps()
            _deviceHubState.update { it.copy(installedApps = apps) }
        }
    }

    fun launchApp(appNameOrPackage: String) {
        viewModelScope.launch {
            val res = deviceActions.openAppByQuery(appNameOrPackage)
            repository.logAction("actions/open_app", res.message)
            showToast(res.message)
        }
    }

    fun toggleFlashlight(enable: Boolean, speakReply: Boolean = false) {
        viewModelScope.launch {
            val previous = deviceActions.isFlashlightOn
            if (enable) {
                // Zero camera conflict: pause Stealth Mood Sensor before engaging Torch hardware
                isFlashlightHoldingCamera = true
                moodLoopJob?.cancel()
                moodLoopJob = null
                moodSensorEngine.forceUnbindCamera("Flashlight Active")
            }
            val res = deviceActions.setFlashlight(enable)
            val nowOn = deviceActions.isFlashlightOn
            isFlashlightHoldingCamera = nowOn
            if (!nowOn) {
                evaluateStealthMoodSensorLoop()
            }
            _hudState.update { it.copy(flashlightOn = nowOn) }
            repository.logAction(
                moduleName = "actions/computer_settings",
                description = res.message,
                undoType = if (res.success) UndoActionType.TOGGLE_FLASHLIGHT else UndoActionType.NONE,
                undoPayload = previous.toString(),
                canUndo = res.success
            )
            if (speakReply) replyAndSpeak(res.message) else showToast(res.message)
        }
    }

    fun adjustVolume(percent: Int) {
        viewModelScope.launch {
            val res = deviceActions.setMediaVolumePercent(percent)
            _hudState.update { it.copy(mediaVolumePercent = deviceActions.getMediaVolumePercent()) }
            repository.logAction("actions/computer_settings", res.message)
        }
    }

    fun openDeviceSetting(target: String) {
        viewModelScope.launch {
            val res = deviceActions.openSystemSettings(target)
            repository.logAction("actions/computer_settings", res.message)
            showToast(res.message)
        }
    }

    fun requestSendMessage(channel: String, recipient: String, subject: String, body: String) {
        if (channel.equals("WHATSAPP", ignoreCase = true) && recipient.isNotBlank()) {
            handleWhatsAppVoiceCommand(recipient, body, "$recipient $body")
            return
        }
        requireConfirmationIfEnabled(
            title = "Confirm $channel Dispatch",
            description = "Target: ${recipient.ifBlank { "Select in app" }}\nMessage: ${body.ifBlank { "(empty draft)" }}",
            moduleTag = "actions/send_message"
        ) {
            viewModelScope.launch {
                val res = when (channel.uppercase()) {
                    "WHATSAPP" -> deviceActions.launchWhatsApp(recipient, body)
                    "EMAIL" -> deviceActions.launchEmail(recipient, subject, body)
                    else -> deviceActions.launchSms(recipient, body)
                }
                repository.logAction("actions/send_message", res.message)
                replyAndSpeak(res.message)
            }
        }
    }

    private fun matchContactChoiceByVoice(input: String, candidates: List<ContactCandidate>): ContactCandidate? {
        val lower = input.trim().lowercase()
        val index = when {
            lower == "1" || lower.contains("first") || input.contains("১") || input.contains("প্রথম") -> 0
            lower == "2" || lower.contains("second") || input.contains("২") || input.contains("দ্বিতীয়") || input.contains("দ্বিতীয়") -> 1
            lower == "3" || lower.contains("third") || input.contains("৩") || input.contains("তৃতীয়") || input.contains("তৃতীয়") -> 2
            lower == "4" || lower.contains("fourth") || input.contains("৪") -> 3
            lower == "5" || lower.contains("fifth") || input.contains("৫") -> 4
            else -> Regex("\\b(\\d)\\b").find(lower)?.groupValues?.getOrNull(1)?.toIntOrNull()?.minus(1)
        }
        if (index != null && index in candidates.indices) {
            return candidates[index]
        }
        return candidates.firstOrNull { c ->
            val nameLower = c.displayName.lowercase()
            nameLower == lower || nameLower.contains(lower) || lower.contains(nameLower)
        }
    }

    fun launchYouTube(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            val res = deviceActions.openYouTubeSearch(query)
            repository.logAction("actions/youtube_video", res.message)
            showToast(res.message)
        }
    }

    fun launchWebSearch(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            val res = deviceActions.openWebSearch(query)
            repository.logAction("actions/web_search", res.message)
            showToast(res.message)
        }
    }

    fun openExternalUrl(url: String) {
        deviceActions.openUrl(url)
    }

    fun fetchWeatherCard(cityInput: String) {
        val city = cityInput.trim().ifBlank { settings.value.userCity }
        viewModelScope.launch {
            _deviceHubState.update { it.copy(isLoadingWeather = true, hubError = null) }
            try {
                val res = aiEngine.generateQuickGroundedReport(
                    "Live weather report for $city: current temp (°C), feels like, humidity, wind, rain chance, and 24h outlook in crisp bullet points.",
                    settings.value
                )
                _deviceHubState.update {
                    it.copy(
                        isLoadingWeather = false,
                        weatherCard = SmartCardResult("Weather // $city", res.text, res.citations)
                    )
                }
                repository.logAction("actions/weather_report", "Fetched live weather card for $city")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _deviceHubState.update {
                    it.copy(isLoadingWeather = false, hubError = e.localizedMessage ?: "Weather lookup failed.")
                }
            }
        }
    }

    fun fetchFlightCard(routeOrCode: String) {
        if (routeOrCode.isBlank()) return
        viewModelScope.launch {
            _deviceHubState.update { it.copy(isLoadingFlight = true, hubError = null) }
            try {
                val res = aiEngine.generateQuickGroundedReport(
                    "Flight Finder report using live Google Search for: '$routeOrCode'. Include airlines, approximate duration, airport codes, live status or typical schedule, and fare guidance.",
                    settings.value
                )
                _deviceHubState.update {
                    it.copy(
                        isLoadingFlight = false,
                        flightCard = SmartCardResult("Flight Intel // $routeOrCode", res.text, res.citations)
                    )
                }
                repository.logAction("actions/flight_finder", "Searched flight intel: $routeOrCode")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _deviceHubState.update {
                    it.copy(isLoadingFlight = false, hubError = e.localizedMessage ?: "Flight lookup failed.")
                }
            }
        }
    }

    // ---- AGENTS: RESEARCH, DEV, VISION ----

    fun runResearchAgent(topic: String) {
        if (topic.isBlank()) return
        viewModelScope.launch {
            _researchState.value = AgentWorkState.Running("Initializing Mark-LVII Research Agent...")
            try {
                val res = aiEngine.runDeepResearch(
                    topic = topic.trim(),
                    languageMode = settings.value.languageMode,
                    onStageUpdate = { stage ->
                        _researchState.value = AgentWorkState.Running(stage)
                    }
                )
                _researchState.value = AgentWorkState.Success(res.text, res.citations)
                repository.addMessage(MessageRole.JARVIS, "Research Report ($topic):\n${res.text.take(500)}...", InteractionMode.RESEARCH, res.citations)
                repository.logAction("core/tasks/research", "Completed deep research: $topic")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Research Agent failed", e)
                _researchState.value = AgentWorkState.Error(e.localizedMessage ?: "Deep Research failed.")
            }
        }
    }

    fun runDevAgent(taskType: String, language: String, prompt: String) {
        if (prompt.isBlank()) return
        viewModelScope.launch {
            _devState.value = AgentWorkState.Running("Compiling $language $taskType blueprint...")
            try {
                val res = aiEngine.runDevAgent(
                    taskType = taskType,
                    language = language,
                    prompt = prompt.trim(),
                    languageMode = settings.value.languageMode
                )
                _devState.value = AgentWorkState.Success(res.text)
                repository.logAction("actions/dev_agent", "Dev Agent ($taskType / $language)")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Dev Agent failed", e)
                _devState.value = AgentWorkState.Error(e.localizedMessage ?: "Dev Agent execution failed.")
            }
        }
    }

    fun loadImageAttachment(uri: Uri) {
        viewModelScope.launch {
            _visionState.update { it.copy(workState = AgentWorkState.Running("Decoding visual feed...")) }
            try {
                val loaded = fileProcessor.loadImageUri(uri)
                _visionState.value = VisionWorkUiState(attachment = loaded, workState = AgentWorkState.Idle)
                repository.logAction("actions/screen_processor", "Loaded image: ${loaded.displayName}")
            } catch (e: Exception) {
                _visionState.update { it.copy(workState = AgentWorkState.Error(e.localizedMessage ?: "Could not load image.")) }
            }
        }
    }

    fun loadCapturedBitmap(bitmap: Bitmap) {
        val loaded = LoadedAttachment(
            displayName = "camera_capture_${System.currentTimeMillis() % 10000}.png",
            mimeType = "image/png",
            bitmaps = listOf(bitmap)
        )
        _visionState.value = VisionWorkUiState(attachment = loaded, workState = AgentWorkState.Idle)
        viewModelScope.launch {
            repository.logAction("actions/screenview", "Captured camera frame for Gemini Vision")
        }
    }

    fun loadDocumentAttachment(uri: Uri) {
        viewModelScope.launch {
            _visionState.update { it.copy(workState = AgentWorkState.Running("Parsing document payload...")) }
            try {
                val loaded = fileProcessor.loadDocumentUri(uri)
                _visionState.value = VisionWorkUiState(attachment = loaded, workState = AgentWorkState.Idle)
                repository.logAction("actions/file_processor", "Loaded file: ${loaded.displayName}")
            } catch (e: Exception) {
                _visionState.update { it.copy(workState = AgentWorkState.Error(e.localizedMessage ?: "Could not read document.")) }
            }
        }
    }

    fun analyzeCurrentAttachment(prompt: String) {
        val attachment = _visionState.value.attachment ?: return
        val effectivePrompt = prompt.trim().ifBlank {
            "Analyze this content thoroughly, extract key data points, and summarize clearly."
        }
        viewModelScope.launch {
            _visionState.update { it.copy(workState = AgentWorkState.Running("Running Gemini Vision multimodal scan...")) }
            try {
                val result = if (attachment.bitmaps.isNotEmpty()) {
                    aiEngine.analyzeVisionImages(attachment.bitmaps, effectivePrompt, settings.value.languageMode)
                } else {
                    aiEngine.analyzeTextDocument(
                        fileName = attachment.displayName,
                        documentText = attachment.extractedText.orEmpty(),
                        prompt = effectivePrompt,
                        languageMode = settings.value.languageMode
                    )
                }
                _visionState.update { it.copy(workState = AgentWorkState.Success(result.text)) }
                repository.addMessage(
                    MessageRole.JARVIS,
                    "Vision Scan (${attachment.displayName}):\n${result.text.take(450)}",
                    InteractionMode.VISION
                )
                repository.logAction("actions/screen_processor", "Analyzed ${attachment.displayName}")
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Vision/Document analysis failed", e)
                _visionState.update { it.copy(workState = AgentWorkState.Error(e.localizedMessage ?: "Analysis failed.")) }
            }
        }
    }

    fun clearAttachment() {
        _visionState.value = VisionWorkUiState()
    }

    // ---- REMINDERS & ROUTINES ----

    fun createReminder(
        title: String,
        note: String,
        triggerAtMillis: Long,
        isAlarm: Boolean,
        speakConfirmation: Boolean = false
    ) {
        if (title.isBlank()) return
        viewModelScope.launch {
            val id = repository.addReminder(title, note, triggerAtMillis, isAlarm)
            ReminderScheduler.scheduleReminder(appContext, id, title, note, triggerAtMillis, isAlarm)
            val msg = "${if (isAlarm) "Alarm" else "Reminder"} scheduled: $title."
            if (speakConfirmation) replyAndSpeak(msg) else showToast(msg)
        }
    }

    fun toggleReminder(reminder: ReminderEntity) {
        viewModelScope.launch {
            repository.toggleReminderComplete(reminder)
        }
    }

    fun requestDeleteReminder(reminder: ReminderEntity) {
        requireConfirmationIfEnabled(
            title = "Delete Reminder",
            description = "Remove '${reminder.title}' from active schedule?",
            moduleTag = "actions/reminder"
        ) {
            viewModelScope.launch {
                repository.deleteReminder(reminder)
                showToast("Reminder removed (Undo available in Vault).")
            }
        }
    }

    fun testReminderNotification() {
        val posted = ReminderScheduler.postNotification(
            appContext,
            9991,
            "Mark-LVII Diagnostic Alert",
            "Tactical notification channel is online, Sir.",
            isAlarm = false
        )
        showToast(if (posted) "Notification dispatched." else "Grant Notification permission to receive alerts.")
    }

    fun executeRoutine(routine: RoutineEntity) {
        viewModelScope.launch {
            val steps = RoutineStep.listFromJson(routine.stepsJson)
            _hudState.update {
                it.copy(
                    isAiThinking = true,
                    activeTaskLabel = "ROUTINE ENGINE // ${routine.name.uppercase()}"
                )
            }
            val summaryLines = mutableListOf("Routine Executed: ${routine.name}")
            val citations = mutableListOf<GroundingCitation>()

            try {
                for (step in steps) {
                    when (step.type) {
                        RoutineStepType.WEATHER -> {
                            val city = step.payload.ifBlank { settings.value.userCity }
                            val r = aiEngine.generateQuickGroundedReport(
                                "2-sentence live weather summary for $city.",
                                settings.value
                            )
                            summaryLines.add("• Weather ($city): ${r.text}")
                            citations.addAll(r.citations)
                        }
                        RoutineStepType.REMINDERS -> {
                            val pending = repository.getPendingRemindersOnce()
                            val remLine = if (pending.isEmpty()) {
                                "No pending reminders."
                            } else {
                                "${pending.size} pending: " + pending.take(4).joinToString(", ") { it.title }
                            }
                            summaryLines.add("• Reminders: $remLine")
                        }
                        RoutineStepType.NEWS_BRIEFING -> {
                            val q = step.payload.ifBlank { "Top 3 world and technology headlines today in 3 concise bullet points." }
                            val r = aiEngine.generateQuickGroundedReport(q, settings.value)
                            summaryLines.add("• Briefing:\n${r.text}")
                            citations.addAll(r.citations)
                        }
                        RoutineStepType.FLASHLIGHT_ON -> {
                            val res = deviceActions.setFlashlight(true)
                            _hudState.update { it.copy(flashlightOn = deviceActions.isFlashlightOn) }
                            summaryLines.add("• ${res.message}")
                        }
                        RoutineStepType.FLASHLIGHT_OFF -> {
                            val res = deviceActions.setFlashlight(false)
                            _hudState.update { it.copy(flashlightOn = deviceActions.isFlashlightOn) }
                            summaryLines.add("• ${res.message}")
                        }
                        RoutineStepType.OPEN_APP -> {
                            val res = deviceActions.openAppByQuery(step.payload)
                            summaryLines.add("• ${res.message}")
                        }
                        RoutineStepType.AI_PROMPT -> {
                            val r = aiEngine.generateQuickGroundedReport(
                                step.payload.ifBlank { "Give a brief tactical status greeting." },
                                settings.value
                            )
                            summaryLines.add("• ${r.text}")
                            citations.addAll(r.citations)
                        }
                    }
                }
                repository.updateRoutine(routine.copy(lastRunAt = System.currentTimeMillis()))
                repository.logAction("core/routines/engine", "Executed routine: ${routine.name}")
                val fullReport = summaryLines.joinToString("\n\n")
                repository.addMessage(MessageRole.JARVIS, fullReport, InteractionMode.ROUTINE, citations.distinctBy { it.url })
                voiceEngine.speak(fullReport)
                _selectedTab.value = JarvisTab.HUD
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Routine execution error", e)
                _hudState.update { it.copy(errorBanner = "Routine error: ${e.localizedMessage}") }
            } finally {
                _hudState.update {
                    it.copy(
                        isAiThinking = false,
                        activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                    )
                }
            }
        }
    }

    fun saveRoutine(name: String, triggerPhrase: String, steps: List<RoutineStep>) {
        if (name.isBlank() || triggerPhrase.isBlank() || steps.isEmpty()) return
        viewModelScope.launch {
            repository.saveRoutine(
                RoutineEntity(
                    name = name.trim(),
                    triggerPhrase = triggerPhrase.trim(),
                    stepsJson = RoutineStep.listToJson(steps),
                    isEnabled = true
                )
            )
            showToast("Routine '$name' saved.")
        }
    }

    fun toggleRoutineEnabled(routine: RoutineEntity) {
        viewModelScope.launch {
            repository.updateRoutine(routine.copy(isEnabled = !routine.isEnabled))
        }
    }

    fun requestDeleteRoutine(routine: RoutineEntity) {
        requireConfirmationIfEnabled(
            title = "Delete Routine",
            description = "Permanently delete routine '${routine.name}'?",
            moduleTag = "actions/routines"
        ) {
            viewModelScope.launch {
                repository.deleteRoutine(routine.id, routine.name)
                showToast("Routine deleted.")
            }
        }
    }

    // ---- MEMORY VAULT, PLUGINS & UNDO ----

    fun addMemory(category: MemoryCategory, key: String, value: String) {
        if (key.isBlank() || value.isBlank()) return
        viewModelScope.launch {
            repository.addMemory(category, key, value, source = "Vault UI")
            showToast("Saved to Long-Term Memory Vault.")
        }
    }

    fun updateMemory(entry: MemoryEntryEntity) {
        viewModelScope.launch {
            repository.updateMemory(entry)
            showToast("Memory entry updated.")
        }
    }

    fun requestDeleteMemory(entry: MemoryEntryEntity) {
        requireConfirmationIfEnabled(
            title = "Delete Memory Entry",
            description = "Erase '${entry.memoryKey}' from Long-Term Memory Vault?",
            moduleTag = "memory/memory_manager"
        ) {
            viewModelScope.launch {
                repository.deleteMemory(entry)
                showToast("Memory erased (reversible via Undo Log).")
            }
        }
    }

    fun requestClearAllMemories() {
        requireConfirmationIfEnabled(
            title = "Purge Memory Vault",
            description = "This will permanently erase all saved preferences and facts in Room storage.",
            moduleTag = "memory/memory_manager"
        ) {
            viewModelScope.launch {
                repository.clearAllMemories()
                showToast("Memory Vault purged.")
            }
        }
    }

    private suspend fun executePlugin(plugin: PluginCommandEntity, rawInput: String) {
        val type = runCatching { PluginActionType.valueOf(plugin.actionType) }
            .getOrDefault(PluginActionType.AI_PROMPT)
        repository.logAction("core/plugin_loader", "Triggered plugin '${plugin.name}'")
        when (type) {
            PluginActionType.AI_PROMPT -> {
                askGeminiStream("${plugin.payload}\n\nUser input: $rawInput", "PLUGIN // ${plugin.name.uppercase()}")
            }
            PluginActionType.WEB_SEARCH -> {
                val res = deviceActions.openWebSearch(plugin.payload)
                replyAndSpeak(res.message)
            }
            PluginActionType.OPEN_APP -> {
                val res = deviceActions.openAppByQuery(plugin.payload)
                replyAndSpeak(res.message)
            }
            PluginActionType.YOUTUBE_SEARCH -> {
                val res = deviceActions.openYouTubeSearch(plugin.payload)
                replyAndSpeak(res.message)
            }
            PluginActionType.SYSTEM_ACTION -> {
                val res = deviceActions.openSystemSettings(plugin.payload)
                replyAndSpeak(res.message)
            }
        }
    }

    fun savePlugin(name: String, triggerPhrase: String, actionType: PluginActionType, payload: String) {
        if (name.isBlank() || triggerPhrase.isBlank() || payload.isBlank()) return
        viewModelScope.launch {
            repository.savePlugin(
                PluginCommandEntity(
                    name = name.trim(),
                    triggerPhrase = triggerPhrase.trim(),
                    actionType = actionType.name,
                    payload = payload.trim()
                )
            )
            showToast("Custom command '${name.trim()}' registered.")
        }
    }

    fun togglePlugin(plugin: PluginCommandEntity) {
        viewModelScope.launch {
            repository.updatePlugin(plugin.copy(isEnabled = !plugin.isEnabled))
        }
    }

    fun deletePlugin(plugin: PluginCommandEntity) {
        viewModelScope.launch {
            repository.deletePlugin(plugin.id, plugin.name)
            showToast("Plugin removed.")
        }
    }

    fun undoAction(log: ActionLogEntity) {
        viewModelScope.launch {
            val result = repository.performUndo(log) { targetFlash ->
                deviceActions.setFlashlight(targetFlash)
                _hudState.update { it.copy(flashlightOn = deviceActions.isFlashlightOn) }
            }
            showToast(result)
            voiceEngine.speak(result)
        }
    }

    // ---- SETTINGS & EXPORT ----

    fun updateSettings(transform: (AssistantSettings) -> AssistantSettings) {
        viewModelScope.launch {
            repository.updateSettings(transform)
        }
    }

    fun saveAndVerifyGeminiKey(rawApiKey: String, rawModelName: String) {
        val parsedKeys = com.example.core.ai.GeminiKeyRotator.parseKeys(rawApiKey)
        val cleanKey = com.example.core.ai.GeminiKeyRotator.normalizeStorageString(rawApiKey)
        val cleanModel = rawModelName.trim()
            .removePrefix("models/")
            .trim()
            .ifBlank { DirectGeminiRestClient.DEFAULT_DIRECT_GEMINI_MODEL }

        // Save permanently immediately so the full key list is never lost across restarts/updates
        PermanentKeyStore.saveGeminiConfig(
            context = appContext,
            apiKey = cleanKey,
            modelName = cleanModel,
            verified = false
        )
        com.example.core.ai.GeminiKeyRotator.replaceKeys(cleanKey, resetCooldowns = true)
        aiEngine.preloadPermanentKey(cleanKey, cleanModel)

        if (parsedKeys.isEmpty()) {
            viewModelScope.launch {
                repository.updateSettings {
                    it.copy(
                        llmProvider = "GEMINI_DIRECT",
                        geminiApiKey = "",
                        directGeminiModel = cleanModel,
                        geminiKeyVerified = false
                    )
                }
            }
            _geminiKeyVerifyState.value = GeminiKeyVerifyUiState(
                isVerifying = false,
                isVerified = false,
                statusMessage = "Please enter at least one Gemini API key (AIza...) before verifying.",
                isError = true
            )
            return
        }

        _geminiKeyVerifyState.value = GeminiKeyVerifyUiState(
            isVerifying = true,
            isVerified = false,
            statusMessage = if (parsedKeys.size > 1) {
                "Verifying ${parsedKeys.size} Gemini keys for auto-rotation..."
            } else {
                "Verifying key with Gemini..."
            },
            isError = false
        )

        viewModelScope.launch {
            repository.updateSettings {
                it.copy(
                    llmProvider = "GEMINI_DIRECT",
                    geminiApiKey = cleanKey,
                    directGeminiModel = cleanModel,
                    geminiKeyVerified = false
                )
            }

            when (val result = aiEngine.verifyDirectGeminiKey(cleanKey, cleanModel)) {
                is GeminiKeyVerificationResult.Valid -> {
                    PermanentKeyStore.saveGeminiConfig(
                        context = appContext,
                        apiKey = cleanKey,
                        modelName = cleanModel,
                        verified = true
                    )
                    repository.updateSettings {
                        it.copy(
                            llmProvider = "GEMINI_DIRECT",
                            geminiApiKey = cleanKey,
                            directGeminiModel = cleanModel,
                            geminiKeyVerified = true
                        )
                    }
                    _geminiKeyVerifyState.value = GeminiKeyVerifyUiState(
                        isVerifying = false,
                        isVerified = true,
                        statusMessage = result.badgeText,
                        isError = false
                    )
                    showToast(
                        if (parsedKeys.size > 1) "${parsedKeys.size} Gemini keys saved & verified • Auto-Rotation Ready"
                        else "Gemini key saved & verified permanently."
                    )
                }

                is GeminiKeyVerificationResult.Invalid -> {
                    PermanentKeyStore.saveGeminiConfig(
                        context = appContext,
                        apiKey = cleanKey,
                        modelName = cleanModel,
                        verified = false
                    )
                    repository.updateSettings {
                        it.copy(
                            llmProvider = "GEMINI_DIRECT",
                            geminiApiKey = cleanKey,
                            directGeminiModel = cleanModel,
                            geminiKeyVerified = false
                        )
                    }
                    _geminiKeyVerifyState.value = GeminiKeyVerifyUiState(
                        isVerifying = false,
                        isVerified = false,
                        statusMessage = result.reason,
                        isError = true
                    )
                }
            }
        }
    }

    fun clearGeminiKey() {
        val currentModel = settings.value.directGeminiModel.ifBlank { DirectGeminiRestClient.DEFAULT_DIRECT_GEMINI_MODEL }
        PermanentKeyStore.saveGeminiConfig(
            context = appContext,
            apiKey = "",
            modelName = currentModel,
            verified = false
        )
        com.example.core.ai.GeminiKeyRotator.replaceKeys("", resetCooldowns = true)
        aiEngine.preloadPermanentKey("", currentModel)
        _geminiKeyVerifyState.value = GeminiKeyVerifyUiState()
        viewModelScope.launch {
            repository.updateSettings {
                it.copy(
                    geminiApiKey = "",
                    geminiKeyVerified = false
                )
            }
        }
        showToast("Gemini API keys cleared.")
    }

    fun requestClearChatHistory() {
        requireConfirmationIfEnabled(
            title = "Clear Transcript",
            description = "Remove all conversation messages from local history?",
            moduleTag = "core/chat"
        ) {
            viewModelScope.launch {
                repository.clearChatHistory()
                showToast("Conversation history cleared.")
            }
        }
    }

    fun exportAndShareSessionJson(onJsonReady: (String) -> Unit) {
        viewModelScope.launch {
            val json = withContext(Dispatchers.IO) { repository.exportSessionAndMemoryJson() }
            onJsonReady(json)
            deviceActions.shareText("Mark-LVII Session & Memory Vault Export", json)
            repository.logAction("dashboard", "Exported session & memory vault JSON")
        }
    }

    // ---- MULTI-PLATFORM SCHEDULED PHOTO SENDER ----

    fun refreshScheduledPhotoState() {
        viewModelScope.launch(Dispatchers.IO) {
            val canExact = ScheduledPhotoAlarmManager.canScheduleExactAlarms(appContext)
            val platforms = SharePlatformCatalog.discoverSharePlatforms(appContext)
            _hudState.update { hud ->
                hud.copy(
                    photoScheduler = hud.photoScheduler.copy(
                        canScheduleExactAlarms = canExact,
                        availablePlatforms = platforms
                    )
                )
            }
        }
    }

    fun openPhotoScheduler(
        prefillPackages: List<String> = emptyList(),
        prefillTimeMillis: Long? = null,
        prefillRecipient: String = "",
        prefillCaption: String = ""
    ) {
        viewModelScope.launch {
            val canExact = withContext(Dispatchers.IO) {
                ScheduledPhotoAlarmManager.canScheduleExactAlarms(appContext)
            }
            val platforms = withContext(Dispatchers.IO) {
                SharePlatformCatalog.discoverSharePlatforms(appContext)
            }
            _hudState.update { hud ->
                hud.copy(
                    photoScheduler = hud.photoScheduler.copy(
                        isDialogOpen = true,
                        openedToken = System.currentTimeMillis(),
                        prefillPackages = prefillPackages,
                        prefillTimeMillis = prefillTimeMillis,
                        prefillRecipient = prefillRecipient,
                        prefillCaption = prefillCaption,
                        canScheduleExactAlarms = canExact,
                        availablePlatforms = platforms
                    )
                )
            }
        }
    }

    fun closePhotoScheduler() {
        _hudState.update { hud ->
            hud.copy(photoScheduler = hud.photoScheduler.copy(isDialogOpen = false))
        }
    }

    fun openExactAlarmSettings() {
        val opened = ScheduledPhotoAlarmManager.openExactAlarmSettings(appContext)
        if (!opened) {
            showToast("Open Android Settings > Apps > Mark-LVII > Alarms & reminders.")
        }
    }

    private suspend fun handleParsedSchedulePhotosCommand(parsed: ParsedPhotoScheduleCommand) {
        openPhotoScheduler(
            prefillPackages = parsed.targetPackages,
            prefillTimeMillis = parsed.scheduledAtMillis,
            prefillRecipient = parsed.recipientName,
            prefillCaption = parsed.caption
        )
        val userName = settings.value.userDisplayName.trim().ifBlank { "সফিক" }
        val platformNames = parsed.targetPackages.joinToString(", ") {
            SharePlatformCatalog.displayNameForPackage(appContext, it)
        }
        val reply = if (parsed.isBangla) {
            "$userName, শিডিউল ফটো প্যানেল খুলে দিয়েছি ($platformNames)। দয়া করে ছবিগুলো সিলেক্ট করে শিডিউল কনফার্ম করুন।"
        } else {
            "$userName, I opened the Photo Scheduler pre-configured for $platformNames. Please pick your photos and confirm."
        }
        replyAndSpeak(reply)
    }

    fun schedulePhotoJob(
        photoUris: List<Uri>,
        targetPackages: List<String>,
        recipientName: String,
        caption: String,
        scheduledAtMillis: Long
    ) {
        if (photoUris.isEmpty() || targetPackages.isEmpty()) {
            showToast("Select at least one photo and one target platform.")
            return
        }
        viewModelScope.launch {
            _hudState.update { hud ->
                hud.copy(photoScheduler = hud.photoScheduler.copy(isSavingJob = true))
            }
            try {
                val persistedPaths = ScheduledPhotoStorage.persistPickedPhotos(appContext, photoUris)
                if (persistedPaths.isEmpty()) {
                    showToast("Could not copy selected photos. Please try again.")
                    return@launch
                }

                val safeTrigger = scheduledAtMillis.coerceAtLeast(System.currentTimeMillis() + 5_000L)
                val job = ScheduledPhotoJobEntity(
                    photoPathsJson = ScheduledPhotoJson.encodeStringList(persistedPaths),
                    targetPackagesJson = ScheduledPhotoJson.encodeStringList(targetPackages),
                    recipientName = recipientName.trim(),
                    caption = caption.trim(),
                    scheduledAtMillis = safeTrigger,
                    status = ScheduledPhotoStatus.PENDING.name,
                    lastStatusNote = "Alarm armed for ${targetPackages.size} platform(s)"
                )
                val jobId = repository.insertScheduledPhotoJob(job)
                ScheduledPhotoAlarmManager.scheduleExactAlarm(appContext, jobId, safeTrigger)

                val timeStr = java.text.SimpleDateFormat("hh:mm a", java.util.Locale.getDefault())
                    .format(java.util.Date(safeTrigger))
                val platformsLabel = targetPackages.joinToString(", ") {
                    SharePlatformCatalog.displayNameForPackage(appContext, it)
                }
                val isBangla = settings.value.languageMode != "EN"
                val userName = settings.value.userDisplayName.trim().ifBlank { "সফিক" }
                val confirmMsg = if (isBangla) {
                    "$userName, ${persistedPaths.size}টি ছবি $timeStr-এ $platformsLabel-এ সেন্ড করার জন্য শিডিউল করা হয়েছে।"
                } else {
                    "$userName, scheduled ${persistedPaths.size} photo(s) for $platformsLabel at $timeStr."
                }
                showToast(confirmMsg)
                replyAndSpeak(confirmMsg)
            } finally {
                _hudState.update { hud ->
                    hud.copy(photoScheduler = hud.photoScheduler.copy(isSavingJob = false))
                }
            }
        }
    }

    fun runScheduledPhotoJobNow(jobId: Long) {
        ScheduledPhotoAlarmManager.cancelAlarm(appContext, jobId)
        ScheduledPhotoExecutionService.startRunNow(appContext, jobId)
        closePhotoScheduler()
        showToast("Starting scheduled photo delivery now...")
    }

    fun cancelScheduledPhotoJob(jobId: Long) {
        viewModelScope.launch {
            ScheduledPhotoAlarmManager.cancelAlarm(appContext, jobId)
            repository.updateScheduledPhotoJobStatus(
                id = jobId,
                status = ScheduledPhotoStatus.CANCELLED,
                note = "Cancelled by user"
            )
            showToast("Scheduled photo delivery cancelled.")
        }
    }

    fun deleteScheduledPhotoJob(job: ScheduledPhotoJobEntity) {
        viewModelScope.launch {
            ScheduledPhotoAlarmManager.cancelAlarm(appContext, job.id)
            withContext(Dispatchers.IO) {
                ScheduledPhotoStorage.deletePersistedFiles(
                    ScheduledPhotoJson.decodeStringList(job.photoPathsJson)
                )
            }
            repository.deleteScheduledPhotoJob(job.id)
            showToast("Scheduled photo job removed.")
        }
    }

    // ---- MARK-LVII TACTICAL UPGRADE PACK (6 MODULES) ----

    fun refreshTacticalPermissions() {
        NotificationReaderBridge.refreshAccessStatus(appContext)
        val hasDnd = deviceActions.hasDndPolicyAccess()
        _hudState.update { it.copy(hasDndPolicyAccess = hasDnd) }
    }

    fun openNotificationListenerSettings() {
        val opened = NotificationReaderBridge.openNotificationAccessSettings(appContext)
        showToast(
            if (opened) "Enable 'Mark-LVII Smart Notification Reader' for hands-free message readback."
            else "Open Android Settings > Notification Access to enable Mark-LVII."
        )
    }

    fun openDndPolicySettings() {
        val result = deviceActions.openDndPolicySettings()
        showToast(
            if (result.success) "Grant Do Not Disturb access so JARVIS can switch Silent / Vibrate / Normal mode."
            else "Open Android Settings > Special App Access > Do Not Disturb."
        )
    }

    fun toggleSmartNotificationReader(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSettings { it.copy(smartNotificationReaderEnabled = enabled) }
            repository.logAction(
                "core/notification_reader",
                if (enabled) "Enabled Smart Notification Reader" else "Disabled Smart Notification Reader"
            )
            if (enabled && !NotificationReaderBridge.isListenerEnabledInSettings(appContext)) {
                showToast("Notification Reader ON — tap 'Grant Notif Access' to connect.")
            } else {
                showToast(if (enabled) "Smart Notification Reader ON." else "Smart Notification Reader OFF.")
            }
        }
    }

    private fun handleIncomingSmartNotification(item: IncomingMessageNotification) {
        if (!settings.value.smartNotificationReaderEnabled) return
        if (isPhoneCallActive || liveSoulEngine.state.value.isActive) return
        val userName = settings.value.userDisplayName.trim().ifBlank { "সফিক" }
        val useBangla = settings.value.languageMode != "EN"
        val spokenText = if (useBangla) {
            "$userName, ${item.sender} আপনাকে ${item.appNameBn}-এ মেসেজ পাঠিয়েছে: '${item.message.take(150)}'।" +
                if (item.canDirectReply) " আপনি কি রিপ্লাই দিতে চান?" else ""
        } else {
            "$userName, ${item.sender} sent you a message on ${item.appNameEn}: '${item.message.take(150)}'." +
                if (item.canDirectReply) " Would you like to reply?" else ""
        }
        viewModelScope.launch {
            repository.logAction("core/notification_reader", "Announced ${item.appNameEn} message from ${item.sender}")
        }
        voiceEngine.speak(spokenText)
    }

    fun startVoiceReplyForNotification() {
        val active = NotificationReaderBridge.state.value.activeIncoming ?: return
        isAwaitingNotificationVoiceReply = true
        val useBangla = settings.value.languageMode != "EN"
        showToast(if (useBangla) "${active.sender}-এর জন্য রিপ্লাই বলুন..." else "Speak your reply for ${active.sender}...")
        startVoiceListening()
    }

    fun updateNotificationReplyDraft(draft: String) {
        NotificationReaderBridge.updatePendingReplyDraft(draft)
    }

    fun confirmSendNotificationDirectReply() {
        val active = NotificationReaderBridge.state.value.activeIncoming ?: return
        val draft = NotificationReaderBridge.state.value.pendingReplyDraft.trim()
        if (draft.isBlank()) {
            showToast("Speak or type a reply first.")
            return
        }
        val (ok, msg) = NotificationReaderBridge.sendDirectReply(appContext, active.notificationKey, draft)
        isAwaitingNotificationVoiceReply = false
        val useBangla = settings.value.languageMode != "EN"
        val feedback = if (ok) {
            if (useBangla) "${active.sender}-কে আপনার রিপ্লাই পাঠানো হয়েছে, স্যার।" else "Reply sent to ${active.sender}, Sir."
        } else {
            msg
        }
        viewModelScope.launch {
            repository.logAction("core/notification_reader", "Direct reply to ${active.sender} (${active.appNameEn}): $msg")
            replyAndSpeak(feedback)
        }
    }

    fun dismissNotificationBanner() {
        isAwaitingNotificationVoiceReply = false
        NotificationReaderBridge.dismissActiveIncoming()
    }

    // Module 1: Live Screen Assistant
    private fun handleAnalyzeScreen(mode: ScreenAssistMode, rawInput: String, isBangla: Boolean) {
        viewModelScope.launch {
            val useBangla = isBangla || settings.value.languageMode == "BN"
            JarvisAccessibilityBridge.refreshSystemEnabledStatus(appContext)
            if (!JarvisAccessibilityBridge.state.value.isOperational) {
                val msg = if (useBangla) {
                    "স্যার, লাইভ স্ক্রিন অ্যাসিস্ট্যান্টের জন্য Control ট্যাব থেকে Mark-LVII Accessibility Service চালু করুন।"
                } else {
                    "Sir, please enable Mark-LVII Accessibility Service in the Control tab to use Live Screen Assistant."
                }
                replyAndSpeak(msg)
                return@launch
            }

            _hudState.update {
                it.copy(
                    liveScreenAssist = LiveScreenAssistCardData(
                        sourcePackage = "Scanning...",
                        mode = mode,
                        aiResponse = "",
                        isLoading = true
                    ),
                    activeTaskLabel = "LIVE SCREEN ASSISTANT // ANALYZING"
                )
            }

            val capture = JarvisAccessibilityBridge.captureVisibleScreenText()
            if (!capture.success) {
                val errMsg = if (capture.blockedBySafetyShield) {
                    if (useBangla) {
                        "নিরাপত্তার জন্য ব্যাংকিং বা পেমেন্ট স্ক্রিন পড়া বন্ধ রাখা হয়েছে, স্যার।"
                    } else {
                        capture.errorMessage
                    }
                } else {
                    capture.errorMessage.ifBlank {
                        if (useBangla) "স্ক্রিনে কোনো পড়াযোগ্য লেখা পাওয়া যায়নি।" else "No readable text found on screen."
                    }
                }
                _hudState.update {
                    it.copy(
                        liveScreenAssist = LiveScreenAssistCardData(
                            sourcePackage = capture.packageName,
                            mode = mode,
                            aiResponse = "",
                            isLoading = false,
                            errorMessage = errMsg
                        ),
                        activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                    )
                }
                replyAndSpeak(errMsg)
                return@launch
            }

            try {
                val result = aiEngine.analyzeScreenText(
                    extractedText = capture.extractedText,
                    packageName = capture.packageName,
                    userRequest = rawInput,
                    mode = mode,
                    settings = settings.value
                )
                _hudState.update {
                    it.copy(
                        liveScreenAssist = LiveScreenAssistCardData(
                            sourcePackage = capture.packageName,
                            mode = mode,
                            aiResponse = result.text,
                            isLoading = false
                        ),
                        activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                    )
                }
                repository.logAction("core/screen_assistant", "Analyzed screen (${capture.packageName}, mode=${mode.name})")
                replyAndSpeak(result.text)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val err = e.localizedMessage ?: "Screen analysis failed."
                _hudState.update {
                    it.copy(
                        liveScreenAssist = LiveScreenAssistCardData(
                            sourcePackage = capture.packageName,
                            mode = mode,
                            aiResponse = "",
                            isLoading = false,
                            errorMessage = err
                        ),
                        activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                    )
                }
                replyAndSpeak(err)
            }
        }
    }

    fun dismissScreenAssistCard() {
        _hudState.update { it.copy(liveScreenAssist = null) }
    }

    // Module 2: Long-Term Memory Recall
    private fun handleRecallMemories(query: String, isBangla: Boolean) {
        viewModelScope.launch {
            val useBangla = isBangla || settings.value.languageMode == "BN"
            val allMemories = repository.getAllMemoriesOnce()
            if (allMemories.isEmpty()) {
                val emptyMsg = if (useBangla) {
                    "স্যার, আপনার মেমোরি ভল্টে এখনো কোনো তথ্য সংরক্ষিত নেই। যেকোনো কিছু সেভ করতে বলুন 'মনে রেখো ...'।"
                } else {
                    "Your Long-Term Memory Vault is currently empty, Sir. Say 'Remember that ...' anytime to save personal notes."
                }
                replyAndSpeak(emptyMsg)
                return@launch
            }

            val lower = query.lowercase()
            if (lower.contains("open memory vault") || query.contains("মেমোরি ভল্ট")) {
                _selectedTab.value = JarvisTab.VAULT
            }

            // Use Gemini with full memory vault context for natural topic recall, or crisp list summary
            val summaryList = allMemories.take(8).mapIndexed { idx, mem ->
                "${idx + 1}. ${mem.memoryKey}: ${mem.memoryValue}"
            }.joinToString("\n")
            val reply = if (useBangla) {
                "স্যার, আপনার মেমোরি ভল্টে মোট ${allMemories.size}টি তথ্য সংরক্ষিত আছে:\n$summaryList"
            } else {
                "Sir, you have ${allMemories.size} saved item(s) in your Long-Term Memory Vault:\n$summaryList"
            }
            replyAndSpeak(reply)
        }
    }

    // Module 4: Tactical Ringer Mode & Suit Diagnostics
    private fun handleSetRingerMode(target: RingerModeTarget, isBangla: Boolean) {
        viewModelScope.launch {
            val useBangla = isBangla || settings.value.languageMode == "BN"
            val res = deviceActions.setRingerMode(target, useBangla)
            refreshTacticalPermissions()
            repository.logAction("actions/ringer_mode", res.message)
            if (res.needsPermissionSettings) {
                val prompt = if (isBangla || settings.value.languageMode == "BN") {
                    "স্যার, ফোন সাইলেন্ট করতে Do Not Disturb অনুমতি প্রয়োজন। এখন সেটিংস খুলে দিচ্ছি।"
                } else {
                    res.message
                }
                deviceActions.openDndPolicySettings()
                replyAndSpeak(prompt)
            } else {
                val localized = if (isBangla || settings.value.languageMode == "BN") {
                    when (target) {
                        RingerModeTarget.SILENT -> "স্যার, ফোনটি সাইলেন্ট মোডে দেওয়া হয়েছে।"
                        RingerModeTarget.VIBRATE -> "স্যার, ফোনটি ভাইব্রেট মোডে দেওয়া হয়েছে।"
                        RingerModeTarget.NORMAL -> "স্যার, ফোনটি নরমাল রিং মোডে ফিরিয়ে আনা হয়েছে।"
                    }
                } else {
                    res.message
                }
                replyAndSpeak(localized)
            }
        }
    }

    fun runSuitDiagnostics(isBangla: Boolean = settings.value.languageMode != "EN", speakReply: Boolean = true) {
        viewModelScope.launch {
            val snap = withContext(Dispatchers.IO) { systemMonitor.captureTelemetry() }
            val userName = settings.value.userDisplayName.trim().ifBlank { if (isBangla) "স্যার" else "Sir" }
            val spoken = if (isBangla) {
                "$userName, মার্ক-৫৭ সিস্টেম রিপোর্ট তৈরি। ব্যাটারি ${snap.batteryPercent} শতাংশ${if (snap.isCharging) " (চার্জিং)" else ""} এবং তাপমাত্রা ${String.format(java.util.Locale.US, "%.1f", snap.batteryTempC)} ডিগ্রি সেলসিয়াস। " +
                    "র‍্যাম ব্যবহার হচ্ছে ${String.format(java.util.Locale.US, "%.1f", snap.ramUsedGb)} জিবি (${String.format(java.util.Locale.US, "%.1f", snap.ramTotalGb)} জিবির মধ্যে)। " +
                    "ফ্রি স্টোরেজ রয়েছে ${String.format(java.util.Locale.US, "%.1f", snap.storageFreeGb)} জিবি এবং নেটওয়ার্ক স্ট্যাটাস ${snap.networkLabel}।"
            } else {
                "$userName, Mark-LVII suit diagnostics complete. Battery is at ${snap.batteryPercent}%${if (snap.isCharging) " and charging" else ""} at ${String.format(java.util.Locale.US, "%.1f", snap.batteryTempC)} degrees Celsius. " +
                    "RAM usage is ${String.format(java.util.Locale.US, "%.1f", snap.ramUsedGb)} of ${String.format(java.util.Locale.US, "%.1f", snap.ramTotalGb)} gigabytes, with ${String.format(java.util.Locale.US, "%.1f", snap.storageFreeGb)} gigabytes of storage free. Network uplink is ${snap.networkLabel}."
            }

            _hudState.update {
                it.copy(
                    telemetry = snap,
                    suitDiagnostics = SuitDiagnosticsCardData(
                        batteryPercent = snap.batteryPercent,
                        isCharging = snap.isCharging,
                        batteryTempC = snap.batteryTempC,
                        ramUsedGb = snap.ramUsedGb,
                        ramTotalGb = snap.ramTotalGb,
                        storageFreeGb = snap.storageFreeGb,
                        storageTotalGb = snap.storageTotalGb,
                        networkLabel = snap.networkLabel,
                        isOffline = snap.isOffline,
                        spokenReport = spoken
                    )
                )
            }
            _selectedTab.value = JarvisTab.HUD
            repository.logAction("core/suit_diagnostics", "Suit Diagnostics: Bat ${snap.batteryPercent}% (${snap.batteryTempC}°C), RAM ${snap.ramUsedGb}/${snap.ramTotalGb}GB, Storage ${snap.storageFreeGb}GB free")
            if (speakReply) replyAndSpeak(spoken)
        }
    }

    fun dismissSuitDiagnosticsCard() {
        _hudState.update { it.copy(suitDiagnostics = null) }
    }

    // Module 5: Daily Morning Briefing
    fun runDailyMorningBriefing(isBangla: Boolean = settings.value.languageMode != "EN") {
        viewModelScope.launch {
            val useBangla = isBangla || settings.value.languageMode == "BN"
            val snap = withContext(Dispatchers.IO) { systemMonitor.captureTelemetry() }
            val userName = settings.value.userDisplayName.trim().ifBlank { if (useBangla) "সফিক" else "Sir" }

            val pendingReminders = repository.getPendingRemindersOnce()
            val allJobs = scheduledPhotoJobs.value
            val calToday = java.util.Calendar.getInstance()
            val todayDay = calToday.get(java.util.Calendar.DAY_OF_YEAR)
            val todayYear = calToday.get(java.util.Calendar.YEAR)
            val todayPhotoJobsCount = allJobs.count { job ->
                val isActiveJob = job.status == ScheduledPhotoStatus.PENDING.name ||
                    job.status == ScheduledPhotoStatus.WAITING_FOR_UNLOCK.name
                if (!isActiveJob) return@count false
                val c = java.util.Calendar.getInstance().apply { timeInMillis = job.scheduledAtMillis }
                c.get(java.util.Calendar.DAY_OF_YEAR) == todayDay && c.get(java.util.Calendar.YEAR) == todayYear
            }

            val greetingTitle = if (useBangla) "শুভ সকাল, $userName!" else "Good Morning, $userName!"
            val dateLine = if (useBangla) "${snap.dayOfWeekBengali}, ${snap.dateBengali}" else "${snap.dayOfWeekEnglish}, ${snap.dateEnglish}"
            val batteryLine = if (useBangla) {
                "ব্যাটারি ${snap.batteryPercent}%${if (snap.isCharging) " (চার্জিং)" else ""} • ${String.format(java.util.Locale.US, "%.1f", snap.batteryTempC)}°C"
            } else {
                "Battery ${snap.batteryPercent}%${if (snap.isCharging) " (Charging)" else ""} • ${String.format(java.util.Locale.US, "%.1f", snap.batteryTempC)}°C"
            }

            _selectedTab.value = JarvisTab.HUD
            _hudState.update {
                it.copy(
                    morningBriefing = MorningBriefingCardData(
                        greetingTitle = greetingTitle,
                        dateLine = dateLine,
                        timeAmPm = snap.clockTime,
                        weatherSummary = "",
                        batteryLine = batteryLine,
                        todayScheduledPhotosCount = todayPhotoJobsCount,
                        pendingRemindersCount = pendingReminders.size,
                        inspiringThought = "",
                        spokenScript = "",
                        isLoading = true
                    ),
                    activeTaskLabel = "MORNING BRIEFING // COMPILING INTEL"
                )
            }

            val addon = aiEngine.generateMorningBriefingAddon(
                city = settings.value.userCity,
                isBangla = useBangla,
                isOffline = snap.isOffline
            )

            val spoken = if (useBangla) {
                "শুভ সকাল $userName! আজ ${snap.dayOfWeekBengali}, ${snap.dateBengali} এবং এখন সময় ${snap.clockTime}। " +
                    "${addon.weatherSummary} " +
                    "আপনার ফোনের ব্যাটারি ${snap.batteryPercent} শতাংশ। " +
                    "আজ আপনার ${todayPhotoJobsCount}টি শিডিউল ফটো এবং ${pendingReminders.size}টি রিমাইন্ডার রয়েছে। " +
                    "আজকের অনুপ্রেরণা: ${addon.inspiringThought}"
            } else {
                "Good morning $userName! Today is ${snap.dayOfWeekEnglish}, ${snap.dateEnglish}, and the time is ${snap.clockTime}. " +
                    "${addon.weatherSummary} " +
                    "Your phone battery is at ${snap.batteryPercent} percent. " +
                    "You have $todayPhotoJobsCount scheduled photo job(s) today and ${pendingReminders.size} pending reminder(s). " +
                    "Thought for the day: ${addon.inspiringThought}"
            }

            _hudState.update {
                it.copy(
                    morningBriefing = MorningBriefingCardData(
                        greetingTitle = greetingTitle,
                        dateLine = dateLine,
                        timeAmPm = snap.clockTime,
                        weatherSummary = addon.weatherSummary,
                        batteryLine = batteryLine,
                        todayScheduledPhotosCount = todayPhotoJobsCount,
                        pendingRemindersCount = pendingReminders.size,
                        inspiringThought = addon.inspiringThought,
                        spokenScript = spoken,
                        isLoading = false,
                        citations = addon.citations
                    ),
                    activeTaskLabel = "STANDBY // ALL SYSTEMS NOMINAL"
                )
            }
            repository.logAction("core/morning_briefing", "Delivered Daily Morning Briefing (${settings.value.userCity})")
            replyAndSpeak(spoken)
        }
    }

    fun dismissMorningBriefingCard() {
        _hudState.update { it.copy(morningBriefing = null) }
    }

    // Module 6: Real-Time Two-Way Voice Translator ("দোভাষী মোড" / "Translator Mode")
    fun toggleTranslatorMode(
        enable: Boolean,
        pair: TranslatorLanguagePair? = null,
        isBangla: Boolean = settings.value.languageMode != "EN"
    ) {
        val nextPair = pair ?: _hudState.value.voiceTranslator.pair
        _hudState.update { hud ->
            hud.copy(
                voiceTranslator = hud.voiceTranslator.copy(
                    isActive = enable,
                    pair = nextPair,
                    isTranslating = false,
                    errorMessage = null
                ),
                activeTaskLabel = if (enable) "TRANSLATOR MODE // ${nextPair.chipLabel}" else "STANDBY // ALL SYSTEMS NOMINAL"
            )
        }
        val useBangla = isBangla || settings.value.languageMode == "BN"
        val statusMsg = if (enable) {
            if (useBangla) "দোভাষী মোড চালু হয়েছে (${nextPair.chipLabel})। যেকোনো ভাষায় বলুন, আমি সাথে সাথে অনুবাদ করে শোনাবো।"
            else "Translator Mode active (${nextPair.chipLabel}). Speak in either language for instant spoken translation."
        } else {
            if (useBangla) "দোভাষী মোড বন্ধ করা হয়েছে।" else "Translator Mode closed."
        }
        viewModelScope.launch {
            repository.logAction("core/voice_translator", if (enable) "Enabled Translator Mode (${nextPair.code})" else "Disabled Translator Mode")
        }
        showToast(statusMsg)
        voiceEngine.speak(statusMsg)
    }

    fun setTranslatorPair(pair: TranslatorLanguagePair) {
        _hudState.update { hud ->
            hud.copy(
                voiceTranslator = hud.voiceTranslator.copy(pair = pair, errorMessage = null),
                activeTaskLabel = if (hud.voiceTranslator.isActive) "TRANSLATOR MODE // ${pair.chipLabel}" else hud.activeTaskLabel
            )
        }
    }

    fun translateSpokenInput(spokenText: String) {
        val clean = spokenText.trim()
        if (clean.isBlank()) return
        val currentPair = _hudState.value.voiceTranslator.pair
        viewModelScope.launch {
            _hudState.update { hud ->
                hud.copy(
                    voiceTranslator = hud.voiceTranslator.copy(
                        isActive = true,
                        isTranslating = true,
                        lastOriginalText = clean,
                        errorMessage = null
                    ),
                    activeTaskLabel = "TRANSLATING // ${currentPair.chipLabel}"
                )
            }
            try {
                val result = aiEngine.translateTwoWay(clean, currentPair)
                _hudState.update { hud ->
                    hud.copy(
                        voiceTranslator = hud.voiceTranslator.copy(
                            isTranslating = false,
                            lastOriginalText = result.originalText,
                            lastTranslatedText = result.translatedText,
                            sourceLangLabel = result.sourceLanguageLabel,
                            targetLangLabel = result.targetLanguageLabel,
                            targetLocaleTag = result.targetLocaleTag,
                            errorMessage = null
                        ),
                        activeTaskLabel = "TRANSLATOR MODE // ${currentPair.chipLabel}"
                    )
                }
                voiceEngine.speak(result.translatedText, forceSpeak = true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _hudState.update { hud ->
                    hud.copy(
                        voiceTranslator = hud.voiceTranslator.copy(
                            isTranslating = false,
                            errorMessage = e.localizedMessage ?: "Translation failed."
                        ),
                        activeTaskLabel = "TRANSLATOR MODE // ${currentPair.chipLabel}"
                    )
                }
            }
        }
    }

    // ---- 3-SECOND VOICE NOISE GATE CALIBRATION ----

    fun calibrateVoiceNoiseGate() {
        voiceCalibrationJob?.cancel()
        val wasLiveSoulActive = liveSoulEngine.state.value.isActive &&
            liveSoulEngine.state.value.status != LiveSoulStatus.PAUSED

        voiceCalibrationJob = viewModelScope.launch {
            if (wasLiveSoulActive) {
                liveSoulEngine.pauseListening("Paused for 3s mic calibration")
            }
            voiceEngine.stopListening()
            _hudState.update {
                it.copy(
                    voiceCalibration = com.example.core.livesoul.VoiceCalibrationUiState(
                        isCalibrating = true,
                        phaseLabel = "1/2 Stay quiet... measuring room noise",
                        progress = 0.02f
                    )
                )
            }
            try {
                val result = voiceGateCalibrator.calibrateThreeSeconds { progressState ->
                    _hudState.update { it.copy(voiceCalibration = progressState) }
                }
                repository.updateSettings {
                    it.copy(liveSoulNoiseGateThreshold = result.optimalThreshold)
                }
                liveSoulEngine.updateNoiseGateThreshold(result.optimalThreshold)
                val pct = (result.optimalThreshold * 100f).toInt().coerceIn(1, 20)
                val summary = "Calibrated! Optimal close-voice gate set (${pct}% RMS • background noise blocked)."
                _hudState.update {
                    it.copy(
                        voiceCalibration = com.example.core.livesoul.VoiceCalibrationUiState(
                            isCalibrating = false,
                            progress = 1f,
                            resultMessage = summary
                        )
                    )
                }
                showToast(summary)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val err = e.localizedMessage ?: "Calibration failed. Check microphone permission."
                _hudState.update {
                    it.copy(
                        voiceCalibration = com.example.core.livesoul.VoiceCalibrationUiState(
                            isCalibrating = false,
                            resultMessage = err
                        )
                    )
                }
                showToast(err)
            } finally {
                if (wasLiveSoulActive) {
                    liveSoulEngine.resumeListening()
                }
            }
        }
    }

    // ---- ON-DEVICE OWNER VOICEPRINT ENROLLMENT & LIVE MATCH TEST ----

    fun recordOwnerVoiceSample() {
        ownerVoiceEnrollmentJob?.cancel()
        val wasLiveSoulActive = liveSoulEngine.state.value.isActive &&
            liveSoulEngine.state.value.status != LiveSoulStatus.PAUSED
        val wasPilotContinuous = voiceEngine.isPilotContinuousMode()

        ownerVoiceEnrollmentJob = viewModelScope.launch {
            if (wasLiveSoulActive) {
                liveSoulEngine.pauseListening("ভয়েস রেকর্ড করার জন্য সাময়িক বিরতি")
            }
            com.example.core.voice.JarvisWakeWordService.releaseMicrophoneSync(appContext)
            voiceEngine.stopListening()
            delay(220L)
            try {
                val success = com.example.core.voice.OwnerVoiceprintEngine.recordNextEnrollmentSample(appContext)
                val nowState = com.example.core.voice.OwnerVoiceprintEngine.enrollmentState.value
                if (success && nowState.isEnrolled) {
                    repository.updateSettings {
                        it.copy(
                            ownerVoiceLockEnabled = true,
                            mediaSpeakerShieldEnabled = true,
                            pilotSmoothWakeGuardEnabled = true
                        )
                    }
                    showToast("আপনার ভয়েস লক অ্যাক্টিভ হয়েছে! এখন শুধু আপনার আওয়াজই JARVIS চিনবে।")
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "ভয়েস রেকর্ড করতে সমস্যা হয়েছে।")
            } finally {
                if (wasLiveSoulActive) {
                    liveSoulEngine.resumeListening()
                } else if (wasPilotContinuous) {
                    delay(350L)
                    voiceEngine.setPilotContinuousMode(true)
                }
            }
        }
    }

    fun testOwnerVoiceMatch() {
        ownerVoiceEnrollmentJob?.cancel()
        val wasLiveSoulActive = liveSoulEngine.state.value.isActive &&
            liveSoulEngine.state.value.status != LiveSoulStatus.PAUSED
        val wasPilotContinuous = voiceEngine.isPilotContinuousMode()

        ownerVoiceEnrollmentJob = viewModelScope.launch {
            if (wasLiveSoulActive) {
                liveSoulEngine.pauseListening("ভয়েস টেস্টের জন্য সাময়িক বিরতি")
            }
            com.example.core.voice.JarvisWakeWordService.releaseMicrophoneSync(appContext)
            voiceEngine.stopListening()
            delay(220L)
            try {
                val res = com.example.core.voice.OwnerVoiceprintEngine.runLiveVoiceMatchTest(
                    context = appContext,
                    strictness = settings.value.ownerVoiceStrictness
                )
                if (res != null) {
                    val pct = (res.similarity * 100f).toInt().coerceIn(0, 100)
                    showToast(
                        if (res.isOwner) "ভয়েস মিলেছে ($pct%) — JARVIS সাড়া দেবে!"
                        else "অন্য আওয়াজ / মিডিয়া ব্লক হয়েছে ($pct%)"
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                showToast(e.localizedMessage ?: "ভয়েস টেস্ট ব্যর্থ হয়েছে।")
            } finally {
                if (wasLiveSoulActive) {
                    liveSoulEngine.resumeListening()
                } else if (wasPilotContinuous) {
                    delay(350L)
                    voiceEngine.setPilotContinuousMode(true)
                }
            }
        }
    }

    fun resetOwnerVoiceprint() {
        ownerVoiceEnrollmentJob?.cancel()
        com.example.core.voice.OwnerVoiceprintEngine.clearEnrollment(appContext)
        updateSettings { it.copy(ownerVoiceLockEnabled = false) }
        showToast("ভয়েস প্রোফাইল রিসেট করা হয়েছে।")
    }

    // ---- BACKGROUND "HEY JARVIS" WAKE-WORD REMOVED (Replaced by Live Soul + 1-Tap Floating Iron Man) ----

    private fun syncWakeWordMicArbitration() {
        // Background "Hey Jarvis" Wake-Word service removed per user request so it never wastes battery
        // or competes for Android microphone hardware with Live Soul or the Floating Iron Man orb.
        if (com.example.core.voice.WakeWordServiceBridge.isServiceRunning.value) {
            com.example.core.voice.JarvisWakeWordService.stop(appContext)
        }
        if (settings.value.lockScreenListeningEnabled) {
            viewModelScope.launch {
                repository.updateSettings { it.copy(lockScreenListeningEnabled = false) }
            }
        }
    }

    fun toggleBackgroundWakeWordService(enabled: Boolean) {
        viewModelScope.launch {
            repository.updateSettings { it.copy(lockScreenListeningEnabled = false) }
            com.example.core.voice.JarvisWakeWordService.stop(appContext)
        }
    }

    /**
     * Triggered when 100% silent "Hey Jarvis" / "হে জার্ভিস" wakes JARVIS (in-app, background, or screen-off):
     * 1) Synchronously releases wake-word mic (zero HAL collision, zero beep!)
     * 2) If a trailing command was spoken in the same breath ("Hey Jarvis, WhatsApp kholo"),
     *    IMMEDIATELY executes it & speaks the reply!
     * 3) If bare "Hey Jarvis" was spoken, IMMEDIATELY replies warmly ("জি স্যার, বলুন।") and the exact
     *    instant the greeting ends, opens 100% ZERO-BEEP AudioRecord command capture so JARVIS hears
     *    the user's next instruction cleanly (even on slow 2G/3G!) and starts executing immediately!
     */
    fun onWakeWordActivated(trailingCommand: String = "") {
        val now = System.currentTimeMillis()
        if (now - lastWakeWordHandledAtMs < 1_400L) return
        lastWakeWordHandledAtMs = now

        // Synchronously release wake-word AudioRecord BEFORE VoiceEngine speaks or captures
        com.example.core.voice.JarvisWakeWordService.releaseMicrophoneSync(appContext)
        _selectedTab.value = JarvisTab.HUD
        userManuallyPausedLiveSoul = false

        val cleanTrailing = trailingCommand.trim()
        if (cleanTrailing.isNotBlank()) {
            val curCanvas = _hudState.value.holoCanvas
            val detected = com.example.core.holocanvas.HoloCanvasEngine.detectHoloIntent(
                rawPrompt = cleanTrailing,
                isCanvasOpen = true,
                hasExistingVisual = curCanvas.frames.isNotEmpty(),
                isArCameraEnabled = curCanvas.isArCameraEnabled,
                currentFacing = curCanvas.cameraFacing
            )
            if (detected != null && detected !is com.example.core.holocanvas.HoloIntent.WakeAndReady) {
                _hudState.update {
                    it.copy(
                        holoCanvas = it.holoCanvas.copy(
                            isOpen = true,
                            errorMessage = null
                        )
                    )
                }
                scheduleHoloCanvasIdleAutoReturn()
                val shouldSpeak = detected is com.example.core.holocanvas.HoloIntent.OpenCameraAndDetect ||
                    detected is com.example.core.holocanvas.HoloIntent.DetectCameraNow ||
                    detected is com.example.core.holocanvas.HoloIntent.SwitchCameraFacing ||
                    detected is com.example.core.holocanvas.HoloIntent.SingleProjection ||
                    detected is com.example.core.holocanvas.HoloIntent.MotionStoryboard ||
                    detected is com.example.core.holocanvas.HoloIntent.FormulaBoard
                if (shouldSpeak) {
                    pauseLiveSoulSilently("Paused while Holo-Canvas presents A-to-Z projection")
                }
                handleHoloCanvasIntent(detected, speakResult = shouldSpeak)
            } else {
                // Execute ANY general voice command spoken right after "Hey Jarvis" / "হে জার্ভিস" immediately!
                pauseLiveSoulSilently("Executing Hey Jarvis wake command")
                _hudState.update { it.copy(activeTaskLabel = "HEY JARVIS // ${cleanTrailing.take(26)}") }
                processCommand(cleanTrailing, fromVoice = true)
            }
            return
        }

        // Bare "Hey Jarvis" / "হে জার্ভিস":
        // Immediately acknowledge aloud + open 100% ZERO-BEEP command capture (works in foreground,
        // over other apps, screen-off, and on slow 2G/3G!) so JARVIS hears & executes right away!
        pauseLiveSoulSilently("Hey Jarvis instant command capture")
        val curSettings = settings.value
        val isGirlfriend = curSettings.assistantPersonality == "GIRLFRIEND"
        val wakeGreeting = when {
            isGirlfriend -> {
                if (curSettings.languageMode == "EN") "Yes love, tell me." else "হ্যাঁ বলো জানু, শুনছি।"
            }
            curSettings.languageMode == "EN" -> "Yes Sir, listening."
            else -> "জি স্যার, বলুন।"
        }
        _hudState.update {
            it.copy(activeTaskLabel = "HEY JARVIS // শুনছি স্যার...")
        }
        voiceEngine.speakAndListenSilently(wakeGreeting, forceSpeak = curSettings.ttsEnabled)
    }

    private fun scheduleHoloCanvasIdleAutoReturn() {
        holoCanvasIdleJob?.cancel()
        holoCanvasIdleJob = viewModelScope.launch {
            while (true) {
                delay(90_000L)
                val hud = _hudState.value
                val canvas = hud.holoCanvas
                if (!canvas.isOpen) break
                val soul = liveSoulEngine.state.value
                val conversationActive = soul.isActive &&
                    (soul.status == LiveSoulStatus.LISTENING ||
                        soul.status == LiveSoulStatus.SPEAKING ||
                        soul.status == LiveSoulStatus.CONNECTING)
                if (!conversationActive &&
                    !canvas.isLoading &&
                    !canvas.isArCameraEnabled &&
                    !canvas.isVoiceListening &&
                    canvas.mode != com.example.core.holocanvas.HoloCanvasMode.YOUTUBE_PLAYER
                ) {
                    closeHoloCanvas()
                    break
                }
            }
        }
    }

    // ---- INTERACTIVE HOLOGRAPHIC PROJECTION SCREEN ("HOLO-CANVAS") ----

    fun toggleHoloCanvasOpen() {
        val currentlyOpen = _hudState.value.holoCanvas.isOpen
        if (currentlyOpen) {
            closeHoloCanvas()
        } else {
            _hudState.update {
                it.copy(
                    holoCanvas = it.holoCanvas.copy(
                        isOpen = true,
                        errorMessage = null
                    )
                )
            }
            scheduleHoloCanvasIdleAutoReturn()
        }
    }

    fun closeHoloCanvas() {
        holoCanvasJob?.cancel()
        holoCanvasJob = null
        holoCanvasIdleJob?.cancel()
        holoCanvasIdleJob = null
        if (isAwaitingHoloCanvasVoiceEdit) {
            isAwaitingHoloCanvasVoiceEdit = false
            voiceEngine.stopListening()
        }
        if (_hudState.value.holoCanvas.isArCameraEnabled) {
            setExternalVisionCameraBusy(false)
        }
        latestHoloCameraFrame.set(null)
        latestHoloCameraFrameAtMs = 0L
        val oldFrames = _hudState.value.holoCanvas.frames
        _hudState.update {
            it.copy(
                holoCanvas = it.holoCanvas.copy(
                    isOpen = false,
                    mode = com.example.core.holocanvas.HoloCanvasMode.HOLO_IMAGE,
                    isLoading = false,
                    frames = emptyList(),
                    youtubeSession = null,
                    isArCameraEnabled = false,
                    isScanningCamera = false,
                    isVoiceListening = false,
                    voicePartialText = ""
                )
            )
        }
        releaseHoloFramesSafely(oldFrames)
    }

    /**
     * Deletes/removes the currently displayed photo, animation storyboard, formula board, or YouTube player
     * inside Holo-Canvas while keeping Holo-Canvas cleanly open and ready for the next creation.
     */
    fun clearHoloCanvasMedia() {
        holoCanvasJob?.cancel()
        val wasYouTube = _hudState.value.holoCanvas.mode == com.example.core.holocanvas.HoloCanvasMode.YOUTUBE_PLAYER
        val oldFrames = _hudState.value.holoCanvas.frames
        _hudState.update {
            it.copy(
                holoCanvas = it.holoCanvas.copy(
                    mode = if (it.holoCanvas.isArCameraEnabled) {
                        com.example.core.holocanvas.HoloCanvasMode.LIVE_CAMERA_SCAN
                    } else {
                        com.example.core.holocanvas.HoloCanvasMode.HOLO_IMAGE
                    },
                    currentPrompt = "",
                    baseVisualPrompt = "",
                    isLoading = false,
                    loadingStatus = "",
                    formulaBoard = null,
                    frames = emptyList(),
                    entityDetails = null,
                    youtubeSession = null,
                    errorMessage = null,
                    generationToken = System.currentTimeMillis()
                )
            )
        }
        releaseHoloFramesSafely(oldFrames)
        scheduleHoloCanvasIdleAutoReturn()
        showToast(if (wasYouTube) "ইউটিউব প্লেয়ার বন্ধ করা হয়েছে" else "ছবি মুছে ফেলা হয়েছে")
    }

    /**
     * Drops references to previous Holo-Canvas frames without manually calling `Bitmap.recycle()`.
     * On Android 8+ (API 26+), Bitmap pixel buffers live in native memory managed by `NativeAllocationRegistry`
     * and are safely freed by GC once Jetpack Compose's RenderThread finishes drawing exiting AnimatedContent slots.
     */
    @Suppress("UNUSED_PARAMETER")
    private fun releaseHoloFramesSafely(
        oldFrames: List<com.example.core.holocanvas.HoloStoryboardFrame>,
        keepBitmaps: Set<Bitmap> = emptySet()
    ) {
        // Intentionally do NOT call bmp.recycle() here to avoid HWUI / Skia "trying to use a recycled bitmap" crashes.
    }

    private suspend fun buildSafeHoloFrame(
        bitmap: Bitmap?,
        caption: String,
        scenePrompt: String
    ): com.example.core.holocanvas.HoloStoryboardFrame? = withContext(Dispatchers.IO) {
        try {
            if (bitmap == null || bitmap.isRecycled || bitmap.width <= 0 || bitmap.height <= 0) {
                return@withContext null
            }
            val imgBmp = runCatching { bitmap.asImageBitmap() }.getOrNull() ?: return@withContext null
            com.example.core.holocanvas.HoloStoryboardFrame(
                bitmap = bitmap,
                caption = caption,
                scenePrompt = scenePrompt,
                imageBitmap = imgBmp
            )
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to prepare HoloStoryboardFrame: ${t.message}", t)
            null
        }
    }

    fun toggleHoloCanvasArCamera(enabled: Boolean) {
        setExternalVisionCameraBusy(enabled)
        if (!enabled) {
            latestHoloCameraFrame.set(null)
            latestHoloCameraFrameAtMs = 0L
        }
        _hudState.update {
            it.copy(
                holoCanvas = it.holoCanvas.copy(
                    isArCameraEnabled = enabled,
                    mode = if (enabled && it.holoCanvas.frames.isEmpty() && it.holoCanvas.formulaBoard == null) {
                        com.example.core.holocanvas.HoloCanvasMode.LIVE_CAMERA_SCAN
                    } else if (!enabled && it.holoCanvas.mode == com.example.core.holocanvas.HoloCanvasMode.LIVE_CAMERA_SCAN) {
                        com.example.core.holocanvas.HoloCanvasMode.HOLO_IMAGE
                    } else {
                        it.holoCanvas.mode
                    },
                    isScanningCamera = if (!enabled) false else it.holoCanvas.isScanningCamera
                )
            )
        }
        scheduleHoloCanvasIdleAutoReturn()
    }

    fun onHoloLiveCameraFrame(bitmap: Bitmap) {
        latestHoloCameraFrame.set(bitmap)
        latestHoloCameraFrameAtMs = System.currentTimeMillis()
    }

    fun switchHoloCameraFacing() {
        val currentFacing = _hudState.value.holoCanvas.cameraFacing
        val nextFacing = if (currentFacing == com.example.core.holocanvas.HoloCameraFacing.BACK) {
            com.example.core.holocanvas.HoloCameraFacing.FRONT
        } else {
            com.example.core.holocanvas.HoloCameraFacing.BACK
        }
        handleHoloCanvasIntent(
            com.example.core.holocanvas.HoloIntent.SwitchCameraFacing(nextFacing),
            speakResult = false
        )
    }

    fun toggleHoloDetailsExpanded() {
        _hudState.update {
            it.copy(
                holoCanvas = it.holoCanvas.copy(
                    isDetailsExpanded = !it.holoCanvas.isDetailsExpanded
                )
            )
        }
    }

    fun detectCurrentHoloCameraFrame(userQuestion: String = "") {
        handleHoloCanvasIntent(
            com.example.core.holocanvas.HoloIntent.DetectCameraNow(userQuestion),
            speakResult = true
        )
    }

    private suspend fun waitForFreshHoloCameraFrame(
        minTimestampMs: Long,
        maxWaitMs: Long
    ): Bitmap? {
        val deadline = System.currentTimeMillis() + maxWaitMs
        while (System.currentTimeMillis() < deadline) {
            val bmp = latestHoloCameraFrame.get()
            if (bmp != null && latestHoloCameraFrameAtMs >= minTimestampMs) {
                return bmp
            }
            delay(120L)
        }
        return latestHoloCameraFrame.get()
    }

    /**
     * Toggles the 100% silent microphone inside Inline Holo-Canvas (ZERO beep/sound).
     * Whatever the user says is automatically turned into an exact Holo-Canvas image, A-to-Z explanation, or camera detection!
     */
    fun toggleHoloCanvasSilentVoice() {
        if (isAwaitingHoloCanvasVoiceEdit || _hudState.value.holoCanvas.isVoiceListening) {
            isAwaitingHoloCanvasVoiceEdit = false
            voiceEngine.stopListening()
            _hudState.update {
                it.copy(
                    holoCanvas = it.holoCanvas.copy(
                        isVoiceListening = false,
                        voicePartialText = ""
                    )
                )
            }
            return
        }
        startHoloCanvasVoiceEdit()
    }

    fun startHoloCanvasVoiceEdit() {
        com.example.core.voice.JarvisWakeWordService.releaseMicrophoneSync(appContext)
        pauseLiveSoulSilently("Paused for Holo-Canvas silent mic")
        isAwaitingHoloCanvasVoiceEdit = true
        _hudState.update {
            it.copy(
                holoCanvas = it.holoCanvas.copy(
                    isOpen = true,
                    isVoiceListening = true,
                    voicePartialText = "",
                    errorMessage = null
                )
            )
        }
        scheduleHoloCanvasIdleAutoReturn()
        voiceEngine.startOneShotListening(silentMode = true)
    }

    fun submitHoloCanvasPrompt(rawPrompt: String) {
        val clean = rawPrompt.trim()
        if (clean.isBlank()) return
        isAwaitingHoloCanvasVoiceEdit = false
        _hudState.update {
            it.copy(
                holoCanvas = it.holoCanvas.copy(
                    isVoiceListening = false,
                    voicePartialText = ""
                )
            )
        }
        val curCanvas = _hudState.value.holoCanvas
        val detected = com.example.core.holocanvas.HoloCanvasEngine.detectHoloIntent(
            rawPrompt = clean,
            isCanvasOpen = true,
            hasExistingVisual = curCanvas.frames.isNotEmpty(),
            isArCameraEnabled = curCanvas.isArCameraEnabled,
            currentFacing = curCanvas.cameraFacing
        )
        // Inside Holo-Canvas, EVERY typed or spoken creature/bird/object/material prompt projects a fresh hologram
        // AND generates complete A-to-Z details unless it matched CloseCanvas, Camera/Detect, FormulaBoard, Storyboard, or Edit!
        val intent = when {
            detected != null && detected !is com.example.core.holocanvas.HoloIntent.WakeAndReady -> detected
            curCanvas.mode == com.example.core.holocanvas.HoloCanvasMode.YOUTUBE_PLAYER ->
                com.example.core.holocanvas.HoloIntent.PlayYouTubeInCanvas(clean)
            else -> com.example.core.holocanvas.HoloIntent.SingleProjection(clean)
        }
        handleHoloCanvasIntent(intent, speakResult = true)
    }

    fun selectHoloCanvasStyle(style: com.example.core.holocanvas.HoloStyle) {
        val cur = _hudState.value.holoCanvas
        _hudState.update {
            it.copy(holoCanvas = it.holoCanvas.copy(selectedStyle = style))
        }
        scheduleHoloCanvasIdleAutoReturn()
        val basePrompt = cur.baseVisualPrompt.ifBlank { cur.currentPrompt }
        if (basePrompt.isNotBlank() &&
            cur.mode != com.example.core.holocanvas.HoloCanvasMode.FORMULA_BOARD &&
            cur.mode != com.example.core.holocanvas.HoloCanvasMode.YOUTUBE_PLAYER
        ) {
            if (cur.mode == com.example.core.holocanvas.HoloCanvasMode.MOTION_STORYBOARD) {
                handleHoloCanvasIntent(
                    com.example.core.holocanvas.HoloIntent.MotionStoryboard(basePrompt, style),
                    speakResult = false
                )
            } else {
                handleHoloCanvasIntent(
                    com.example.core.holocanvas.HoloIntent.SingleProjection(basePrompt, style),
                    speakResult = false
                )
            }
        }
    }

    fun saveHoloCanvasToGallery(activeFrameIndex: Int) {
        viewModelScope.launch {
            try {
                val canvas = _hudState.value.holoCanvas
                val bitmapToSave = when {
                    canvas.mode == com.example.core.holocanvas.HoloCanvasMode.FORMULA_BOARD && canvas.formulaBoard != null ->
                        com.example.core.holocanvas.HoloCanvasMediaExporter.renderFormulaBoardToBitmap(canvas.formulaBoard)
                    canvas.frames.isNotEmpty() ->
                        canvas.frames[activeFrameIndex.coerceIn(0, canvas.frames.lastIndex)].bitmap
                    else -> null
                }?.takeIf { !it.isRecycled } ?: return@launch

                val res = com.example.core.holocanvas.HoloCanvasMediaExporter.saveBitmapToGallery(
                    context = appContext,
                    bitmap = bitmapToSave
                )
                res.onSuccess { msg -> showToast(msg) }
                    .onFailure { err -> showToast("Save failed: ${err.localizedMessage ?: "Unknown error"}") }
            } catch (t: Throwable) {
                showToast("Save failed: ${t.localizedMessage ?: "Try again"}")
            }
        }
    }

    fun shareHoloCanvasProjection(activeFrameIndex: Int) {
        viewModelScope.launch {
            try {
                val canvas = _hudState.value.holoCanvas
                val bitmapToShare = when {
                    canvas.mode == com.example.core.holocanvas.HoloCanvasMode.FORMULA_BOARD && canvas.formulaBoard != null ->
                        com.example.core.holocanvas.HoloCanvasMediaExporter.renderFormulaBoardToBitmap(canvas.formulaBoard)
                    canvas.frames.isNotEmpty() ->
                        canvas.frames[activeFrameIndex.coerceIn(0, canvas.frames.lastIndex)].bitmap
                    else -> null
                }?.takeIf { !it.isRecycled } ?: return@launch

                val res = com.example.core.holocanvas.HoloCanvasMediaExporter.shareBitmap(
                    context = appContext,
                    bitmap = bitmapToShare,
                    caption = canvas.currentPrompt
                )
                res.onFailure { err -> showToast("Share failed: ${err.localizedMessage ?: "Unknown error"}") }
            } catch (t: Throwable) {
                showToast("Share failed: ${t.localizedMessage ?: "Try again"}")
            }
        }
    }

    private fun handleHoloCanvasIntent(
        intent: com.example.core.holocanvas.HoloIntent,
        speakResult: Boolean
    ) {
        if (intent is com.example.core.holocanvas.HoloIntent.CloseCanvas) {
            closeHoloCanvas()
            return
        }
        if (intent is com.example.core.holocanvas.HoloIntent.ClearMedia) {
            clearHoloCanvasMedia()
            return
        }
        if (intent is com.example.core.holocanvas.HoloIntent.WakeAndReady) {
            _selectedTab.value = JarvisTab.HUD
            _hudState.update {
                it.copy(
                    holoCanvas = it.holoCanvas.copy(
                        isOpen = true,
                        errorMessage = null
                    )
                )
            }
            scheduleHoloCanvasIdleAutoReturn()
            if (!liveSoulEngine.state.value.isActive) {
                startLiveSoulMode(silentAutoStart = true)
            } else if (liveSoulEngine.state.value.status == LiveSoulStatus.PAUSED) {
                liveSoulEngine.resumeListening()
            }
            return
        }

        holoCanvasJob?.cancel()
        scheduleHoloCanvasIdleAutoReturn()
        val curSettings = settings.value
        val geminiKey = com.example.core.ai.FirebaseSafeGuard.resolveDirectGeminiApiKey(
            curSettings.geminiApiKey.trim().ifBlank { PermanentKeyStore.getGeminiApiKey(appContext) }
        )

        holoCanvasJob = viewModelScope.launch(holoCoroutineExceptionHandler) {
            when (intent) {
                is com.example.core.holocanvas.HoloIntent.WakeAndReady,
                is com.example.core.holocanvas.HoloIntent.CloseCanvas,
                is com.example.core.holocanvas.HoloIntent.ClearMedia -> Unit

                is com.example.core.holocanvas.HoloIntent.PlayYouTubeInCanvas -> {
                    val previousFrames = _hudState.value.holoCanvas.frames
                    _selectedTab.value = JarvisTab.HUD
                    pauseLiveSoulSilently("Paused while YouTube plays inside Holo-Canvas")
                    voiceEngine.stopSpeaking()
                    _hudState.update {
                        it.copy(
                            holoCanvas = it.holoCanvas.copy(
                                isOpen = true,
                                mode = com.example.core.holocanvas.HoloCanvasMode.YOUTUBE_PLAYER,
                                currentPrompt = intent.query,
                                frames = emptyList(),
                                formulaBoard = null,
                                entityDetails = null,
                                youtubeSession = null,
                                isScanningCamera = false,
                                isLoading = true,
                                loadingStatus = if (intent.query.isBlank()) {
                                    "OPENING YOUTUBE IN HOLO-CANVAS..."
                                } else {
                                    "YOUTUBE • ${intent.query.take(28)}..."
                                },
                                errorMessage = null
                            )
                        )
                    }
                    releaseHoloFramesSafely(previousFrames)
                    try {
                        val session = holoCanvasEngine.resolveYouTubeSession(intent.query)
                        val captionMsg = if (session.query.isBlank()) {
                            "হলো ক্যানভাসে ইউটিউব চালু করা হয়েছে স্যার।"
                        } else {
                            "হলো ক্যানভাসে ইউটিউবে '${session.title}' প্লে হচ্ছে স্যার।"
                        }
                        _hudState.update {
                            it.copy(
                                holoCanvas = it.holoCanvas.copy(
                                    isOpen = true,
                                    mode = com.example.core.holocanvas.HoloCanvasMode.YOUTUBE_PLAYER,
                                    currentPrompt = session.title.ifBlank { intent.query },
                                    youtubeSession = session,
                                    isLoading = false,
                                    loadingStatus = "",
                                    errorMessage = null,
                                    generationToken = System.currentTimeMillis()
                                ),
                                spokenCaptionText = captionMsg,
                                captionUpdatedAtMs = System.currentTimeMillis()
                            )
                        }
                        repository.addMessage(MessageRole.JARVIS, captionMsg, InteractionMode.HUD)
                        repository.logAction("holo_canvas/youtube", "Playing in Holo-Canvas: ${session.title} (${session.watchUrl})")
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.e(TAG, "Holo-Canvas YouTube launch failed safely", t)
                        _hudState.update {
                            it.copy(
                                holoCanvas = it.holoCanvas.copy(
                                    isLoading = false,
                                    errorMessage = "হলো ক্যানভাসে ইউটিউব লোড করা যায়নি। ইন্টারনেট চেক করে আবার চেষ্টা করুন।"
                                )
                            )
                        }
                    }
                }

                is com.example.core.holocanvas.HoloIntent.FormulaBoard -> {
                    _hudState.update {
                        it.copy(
                            holoCanvas = it.holoCanvas.copy(
                                isOpen = true,
                                mode = com.example.core.holocanvas.HoloCanvasMode.FORMULA_BOARD,
                                currentPrompt = intent.prompt,
                                isLoading = true,
                                loadingStatus = "RENDERING FORMULA WHITEBOARD...",
                                errorMessage = null
                            )
                        )
                    }
                    try {
                        val board = holoCanvasEngine.generateFormulaBoard(intent.prompt, curSettings)
                        _hudState.update {
                            it.copy(
                                holoCanvas = it.holoCanvas.copy(
                                    isOpen = true,
                                    mode = com.example.core.holocanvas.HoloCanvasMode.FORMULA_BOARD,
                                    isLoading = false,
                                    loadingStatus = "",
                                    formulaBoard = board,
                                    errorMessage = null,
                                    generationToken = System.currentTimeMillis()
                                ),
                                spokenCaptionText = board.explanationSpoken,
                                captionUpdatedAtMs = System.currentTimeMillis()
                            )
                        }
                        repository.addMessage(
                            role = MessageRole.JARVIS,
                            content = "${board.title}\n${board.lines.joinToString("\n")}\n\n${board.explanationSpoken}",
                            mode = InteractionMode.HUD
                        )
                        if (speakResult) {
                            viewModelScope.launch { voiceEngine.speak(board.explanationSpoken) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.e(TAG, "Formula whiteboard failed", t)
                        _hudState.update {
                            it.copy(
                                holoCanvas = it.holoCanvas.copy(
                                    isLoading = false,
                                    errorMessage = t.localizedMessage ?: "ফর্মুলা বোর্ড লোড করা যায়নি। আবার চেষ্টা করুন।"
                                )
                            )
                        }
                    }
                }

                is com.example.core.holocanvas.HoloIntent.SingleProjection -> {
                    val activeStyle = intent.preferredStyle ?: _hudState.value.holoCanvas.selectedStyle
                    val previousFrames = _hudState.value.holoCanvas.frames
                    _selectedTab.value = JarvisTab.HUD
                    _hudState.update {
                        it.copy(
                            holoCanvas = it.holoCanvas.copy(
                                isOpen = true,
                                mode = com.example.core.holocanvas.HoloCanvasMode.HOLO_IMAGE,
                                selectedStyle = activeStyle,
                                currentPrompt = intent.prompt,
                                baseVisualPrompt = intent.prompt,
                                frames = emptyList(),
                                entityDetails = null,
                                isDetailsExpanded = true,
                                isScanningCamera = false,
                                isLoading = true,
                                loadingStatus = "PROJECTING ${activeStyle.label.uppercase()} + A-Z...",
                                errorMessage = null
                            )
                        )
                    }
                    // Release previous ImageBitmap / Bitmap before allocating a new one to prevent OOM
                    releaseHoloFramesSafely(previousFrames)
                    try {
                        // Use supervisorScope + Result inside async so an image failure NEVER propagates
                        // out of async to crash viewModelScope before await()!
                        supervisorScope {
                            val detailsDeferred = async {
                                try {
                                    holoCanvasEngine.generateEntityDetails(
                                        subjectPrompt = intent.prompt,
                                        settings = curSettings,
                                        explicitGeminiKey = geminiKey
                                    )
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Throwable) {
                                    null
                                }
                            }
                            val visualDeferred = async {
                                try {
                                    val enPrompt = holoCanvasEngine.translateVisualPromptToEnglish(
                                        rawPrompt = intent.prompt,
                                        settings = curSettings
                                    )
                                    val bmp = holoCanvasEngine.generateHologramBitmap(
                                        apiKey = geminiKey,
                                        englishScenePrompt = enPrompt,
                                        style = activeStyle,
                                        maxDim = 512
                                    )
                                    Result.success(enPrompt to bmp)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (t: Throwable) {
                                    Result.failure<Pair<String, Bitmap>>(t)
                                }
                            }

                            // Step A (~1s): Show A-to-Z Details & speak immediately without waiting for image finish
                            val details = detailsDeferred.await()
                            if (details != null) {
                                _hudState.update {
                                    it.copy(
                                        holoCanvas = it.holoCanvas.copy(
                                            entityDetails = details,
                                            isDetailsExpanded = true
                                        ),
                                        spokenCaptionText = details.spokenSummary,
                                        captionUpdatedAtMs = System.currentTimeMillis()
                                    )
                                }
                                val dossierText = buildString {
                                    append("${details.title} (${details.category})\n")
                                    if (details.shortDescription.isNotBlank()) append("${details.shortDescription}\n")
                                    if (details.features.isNotEmpty()) {
                                        append("বৈশিষ্ট্য: ${details.features.joinToString(", ")}\n")
                                    }
                                    if (details.usesOrHabitat.isNotBlank()) {
                                        append("ব্যবহার/পরিচিতি: ${details.usesOrHabitat}\n")
                                    }
                                    if (details.aToZFacts.isNotEmpty()) {
                                        append("A to Z: ${details.aToZFacts.joinToString(" • ")}")
                                    }
                                }.trim()
                                repository.addMessage(
                                    role = MessageRole.JARVIS,
                                    content = dossierText,
                                    mode = InteractionMode.HUD
                                )
                                if (speakResult && !liveSoulEngine.state.value.isActive) {
                                    viewModelScope.launch { runCatching { voiceEngine.speak(details.spokenSummary) } }
                                }
                            }

                            // Step B: Safely build & render the Hologram ImageBitmap on Holo-Canvas
                            val visualResult = visualDeferred.await()
                            val (enPrompt, bitmap) = visualResult.getOrElse { err -> throw err }
                            val frame = buildSafeHoloFrame(
                                bitmap = bitmap,
                                caption = details?.title?.ifBlank { intent.prompt } ?: intent.prompt,
                                scenePrompt = enPrompt
                            ) ?: throw IllegalStateException("ছবিটি প্রসেস করা যায়নি। আবার চেষ্টা করুন।")

                            _hudState.update {
                                it.copy(
                                    holoCanvas = it.holoCanvas.copy(
                                        isOpen = true,
                                        mode = com.example.core.holocanvas.HoloCanvasMode.HOLO_IMAGE,
                                        selectedStyle = activeStyle,
                                        isLoading = false,
                                        loadingStatus = "",
                                        frames = listOf(frame),
                                        errorMessage = null,
                                        generationToken = System.currentTimeMillis()
                                    )
                                )
                            }
                            if (details == null && speakResult && !liveSoulEngine.state.value.isActive) {
                                val spoken = if (curSettings.languageMode != "EN") {
                                    "স্যার, আপনার অনুরোধ অনুযায়ী হলোগ্রাম প্রজেক্ট করা হয়েছে।"
                                } else {
                                    "Your hologram projection is live on Holo-Canvas, Sir."
                                }
                                viewModelScope.launch { runCatching { voiceEngine.speak(spoken) } }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.e(TAG, "Holo-Canvas SingleProjection failed safely", t)
                        _hudState.update {
                            it.copy(
                                holoCanvas = it.holoCanvas.copy(
                                    isLoading = false,
                                    errorMessage = t.localizedMessage?.takeIf { m -> m.isNotBlank() }
                                        ?: "ছবি লোড করতে সমস্যা হয়েছে। আবার চেষ্টা করুন।"
                                )
                            )
                        }
                    }
                }

                is com.example.core.holocanvas.HoloIntent.OpenCameraAndDetect -> {
                    _selectedTab.value = JarvisTab.HUD
                    if (intent.autoDetect) {
                        pauseLiveSoulSilently("Paused for Live AR Object Detection")
                    }
                    setExternalVisionCameraBusy(true)
                    latestHoloCameraFrame.set(null)
                    val openStartMs = System.currentTimeMillis()
                    _hudState.update {
                        it.copy(
                            holoCanvas = it.holoCanvas.copy(
                                isOpen = true,
                                mode = com.example.core.holocanvas.HoloCanvasMode.LIVE_CAMERA_SCAN,
                                isArCameraEnabled = true,
                                cameraFacing = intent.facing,
                                frames = emptyList(),
                                formulaBoard = null,
                                entityDetails = null,
                                isDetailsExpanded = true,
                                isLoading = false,
                                isScanningCamera = intent.autoDetect,
                                currentPrompt = intent.userQuestion,
                                errorMessage = null
                            )
                        )
                    }

                    if (intent.autoDetect) {
                        try {
                            val firstFrame = waitForFreshHoloCameraFrame(openStartMs, maxWaitMs = 4_500L)
                            if (firstFrame == null) {
                                _hudState.update {
                                    it.copy(
                                        holoCanvas = it.holoCanvas.copy(
                                            isScanningCamera = false,
                                            errorMessage = "ক্যামেরা পারমিশন দিয়ে আবার 'ডিটেক্ট' ট্যাপ করুন স্যার।"
                                        )
                                    )
                                }
                                return@launch
                            }
                            // Brief 450ms settle window so autofocus locks cleanly on the target object
                            delay(450L)
                            val sharpFrame = latestHoloCameraFrame.get() ?: firstFrame
                            val detectedDetails = holoCanvasEngine.analyzeCameraFrame(
                                bitmap = sharpFrame,
                                userQuestion = intent.userQuestion,
                                settings = curSettings,
                                explicitGeminiKey = geminiKey
                            )
                            _hudState.update {
                                it.copy(
                                    holoCanvas = it.holoCanvas.copy(
                                        isScanningCamera = false,
                                        entityDetails = detectedDetails,
                                        isDetailsExpanded = true,
                                        errorMessage = null
                                    ),
                                    spokenCaptionText = detectedDetails.spokenSummary,
                                    captionUpdatedAtMs = System.currentTimeMillis()
                                )
                            }
                            val logSummary = buildString {
                                append("[AR Vision] ${detectedDetails.title} (${detectedDetails.category})\n")
                                if (detectedDetails.shortDescription.isNotBlank()) append("${detectedDetails.shortDescription}\n")
                                if (detectedDetails.features.isNotEmpty()) append("বৈশিষ্ট্য: ${detectedDetails.features.joinToString(", ")}\n")
                                if (detectedDetails.usesOrHabitat.isNotBlank()) append("ব্যবহার: ${detectedDetails.usesOrHabitat}")
                            }.trim()
                            repository.addMessage(MessageRole.JARVIS, logSummary, InteractionMode.HUD)
                            if (speakResult) {
                                viewModelScope.launch { voiceEngine.speak(detectedDetails.spokenSummary, forceSpeak = true) }
                            }
                        } catch (e: CancellationException) {
                            throw e
                        } catch (t: Throwable) {
                            Log.e(TAG, "AR Camera detect failed safely", t)
                            _hudState.update {
                                it.copy(
                                    holoCanvas = it.holoCanvas.copy(
                                        isScanningCamera = false,
                                        errorMessage = t.localizedMessage ?: "অবজেক্ট ডিটেক্ট করা যায়নি। আবার চেষ্টা করুন।"
                                    )
                                )
                            }
                        }
                    } else if (speakResult) {
                        val lensBn = if (intent.facing == com.example.core.holocanvas.HoloCameraFacing.FRONT) "ফ্রন্ট" else "ব্যাক"
                        val spoken = if (curSettings.languageMode != "EN") {
                            "স্যার, হলো-ক্যানভা $lensBn ক্যামেরা চালু করা হয়েছে। যেকোনো জিনিস দেখিয়ে বলুন ওটাকে ডিটেক্ট কর।"
                        } else {
                            "Sir, Holo-Canvas live camera is active. Point at any object and say detect this."
                        }
                        viewModelScope.launch { voiceEngine.speak(spoken) }
                    }
                }

                is com.example.core.holocanvas.HoloIntent.SwitchCameraFacing -> {
                    _selectedTab.value = JarvisTab.HUD
                    setExternalVisionCameraBusy(true)
                    latestHoloCameraFrame.set(null)
                    latestHoloCameraFrameAtMs = 0L
                    _hudState.update {
                        it.copy(
                            holoCanvas = it.holoCanvas.copy(
                                isOpen = true,
                                mode = com.example.core.holocanvas.HoloCanvasMode.LIVE_CAMERA_SCAN,
                                isArCameraEnabled = true,
                                cameraFacing = intent.facing,
                                errorMessage = null
                            )
                        )
                    }
                    if (speakResult) {
                        val spoken = if (intent.facing == com.example.core.holocanvas.HoloCameraFacing.FRONT) {
                            if (curSettings.languageMode != "EN") "স্যার, ফ্রন্ট ক্যামেরা চালু করা হয়েছে।" else "Switched to front camera, Sir."
                        } else {
                            if (curSettings.languageMode != "EN") "স্যার, ব্যাক ক্যামেরা চালু করা হয়েছে।" else "Switched to back camera, Sir."
                        }
                        viewModelScope.launch { voiceEngine.speak(spoken) }
                    }
                }

                is com.example.core.holocanvas.HoloIntent.DetectCameraNow -> {
                    val cur = _hudState.value.holoCanvas
                    if (!cur.isArCameraEnabled) {
                        handleHoloCanvasIntent(
                            com.example.core.holocanvas.HoloIntent.OpenCameraAndDetect(
                                facing = cur.cameraFacing,
                                autoDetect = true,
                                userQuestion = intent.userQuestion
                            ),
                            speakResult = speakResult
                        )
                        return@launch
                    }
                    pauseLiveSoulSilently("Paused for Live AR Object Detection")
                    _hudState.update {
                        it.copy(
                            holoCanvas = it.holoCanvas.copy(
                                isOpen = true,
                                mode = com.example.core.holocanvas.HoloCanvasMode.LIVE_CAMERA_SCAN,
                                frames = emptyList(),
                                formulaBoard = null,
                                isScanningCamera = true,
                                errorMessage = null
                            )
                        )
                    }
                    try {
                        val now = System.currentTimeMillis()
                        val cached = latestHoloCameraFrame.get()
                        val targetFrame = if (cached != null && (now - latestHoloCameraFrameAtMs) <= 2_500L) {
                            cached
                        } else {
                            waitForFreshHoloCameraFrame(now - 2_000L, maxWaitMs = 3_000L)
                        }
                        if (targetFrame == null) {
                            _hudState.update {
                                it.copy(
                                    holoCanvas = it.holoCanvas.copy(
                                        isScanningCamera = false,
                                        errorMessage = "লাইভ ক্যামেরা ফ্রেম পাওয়া যায়নি। এক সেকেন্ড পর আবার চেষ্টা করুন স্যার।"
                                    )
                                )
                            }
                            return@launch
                        }
                        val detectedDetails = holoCanvasEngine.analyzeCameraFrame(
                            bitmap = targetFrame,
                            userQuestion = intent.userQuestion,
                            settings = curSettings,
                            explicitGeminiKey = geminiKey
                        )
                        _hudState.update {
                            it.copy(
                                holoCanvas = it.holoCanvas.copy(
                                    isScanningCamera = false,
                                    entityDetails = detectedDetails,
                                    isDetailsExpanded = true,
                                    errorMessage = null
                                ),
                                spokenCaptionText = detectedDetails.spokenSummary,
                                captionUpdatedAtMs = System.currentTimeMillis()
                            )
                        }
                        val logSummary = buildString {
                            append("[AR Vision] ${detectedDetails.title} (${detectedDetails.category})\n")
                            if (detectedDetails.shortDescription.isNotBlank()) append("${detectedDetails.shortDescription}\n")
                            if (detectedDetails.features.isNotEmpty()) append("বৈশিষ্ট্য: ${detectedDetails.features.joinToString(", ")}\n")
                            if (detectedDetails.usesOrHabitat.isNotBlank()) append("ব্যবহার: ${detectedDetails.usesOrHabitat}")
                        }.trim()
                        repository.addMessage(MessageRole.JARVIS, logSummary, InteractionMode.HUD)
                        if (speakResult) {
                            viewModelScope.launch { voiceEngine.speak(detectedDetails.spokenSummary, forceSpeak = true) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.e(TAG, "DetectCameraNow failed safely", t)
                        _hudState.update {
                            it.copy(
                                holoCanvas = it.holoCanvas.copy(
                                    isScanningCamera = false,
                                    errorMessage = t.localizedMessage ?: "অবজেক্ট ডিটেক্ট করা যায়নি। আবার চেষ্টা করুন।"
                                )
                            )
                        }
                    }
                }

                is com.example.core.holocanvas.HoloIntent.MotionStoryboard -> {
                    val activeStyle = intent.preferredStyle ?: _hudState.value.holoCanvas.selectedStyle
                    val previousFrames = _hudState.value.holoCanvas.frames
                    _selectedTab.value = JarvisTab.HUD
                    _hudState.update {
                        it.copy(
                            holoCanvas = it.holoCanvas.copy(
                                isOpen = true,
                                mode = com.example.core.holocanvas.HoloCanvasMode.MOTION_STORYBOARD,
                                selectedStyle = activeStyle,
                                currentPrompt = intent.prompt,
                                baseVisualPrompt = intent.prompt,
                                entityDetails = null,
                                isDetailsExpanded = true,
                                isScanningCamera = false,
                                isLoading = true,
                                loadingStatus = "PLANNING 3-SCENE STORYBOARD + A-Z...",
                                frames = emptyList(),
                                errorMessage = null
                            )
                        )
                    }
                    releaseHoloFramesSafely(previousFrames)
                    try {
                        // Use supervisorScope + safe catches inside async so storyboard planning or details
                        // can NEVER propagate an uncaught exception out of async and crash the app!
                        supervisorScope {
                            val detailsDeferred = async {
                                try {
                                    holoCanvasEngine.generateEntityDetails(
                                        subjectPrompt = intent.prompt,
                                        settings = curSettings,
                                        explicitGeminiKey = geminiKey
                                    )
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (_: Throwable) {
                                    null
                                }
                            }
                            val scenesDeferred = async {
                                try {
                                    holoCanvasEngine.planStoryboardScenes(intent.prompt, curSettings)
                                } catch (e: CancellationException) {
                                    throw e
                                } catch (t: Throwable) {
                                    Log.w(TAG, "Storyboard scene planning fallback triggered: ${t.message}")
                                    val safeEn = runCatching {
                                        holoCanvasEngine.translateVisualPromptToEnglish(intent.prompt, settings = curSettings)
                                    }.getOrDefault(intent.prompt)
                                    listOf(
                                        "Opening wide shot of $safeEn in natural environment" to "দৃশ্য ১ • সূচনা",
                                        "Dynamic mid-action shot of $safeEn in motion" to "দৃশ্য ২ • চলমান মুহূর্ত",
                                        "Cinematic closing shot of $safeEn in golden light" to "দৃশ্য ৩ • সমাপ্তি"
                                    )
                                }
                            }

                            val details = detailsDeferred.await()
                            if (details != null) {
                                _hudState.update {
                                    it.copy(
                                        holoCanvas = it.holoCanvas.copy(
                                            entityDetails = details,
                                            isDetailsExpanded = true
                                        ),
                                        spokenCaptionText = details.spokenSummary,
                                        captionUpdatedAtMs = System.currentTimeMillis()
                                    )
                                }
                                if (speakResult && !liveSoulEngine.state.value.isActive) {
                                    viewModelScope.launch { runCatching { voiceEngine.speak(details.spokenSummary) } }
                                }
                            }

                            val scenes = scenesDeferred.await().take(4)
                            val storyboardToken = System.currentTimeMillis()
                            val firstSceneEn = scenes.firstOrNull()?.first
                                ?: holoCanvasEngine.translateVisualPromptToEnglish(intent.prompt, settings = curSettings)
                            val captionsBn = scenes.map { it.second }

                            _hudState.update {
                                it.copy(
                                    holoCanvas = it.holoCanvas.copy(
                                        loadingStatus = "RENDERING HERO HOLOGRAM..."
                                    )
                                )
                            }

                            val heroBmp = holoCanvasEngine.generateHologramBitmap(
                                apiKey = geminiKey,
                                englishScenePrompt = firstSceneEn,
                                style = activeStyle,
                                maxDim = 448
                            )

                            _hudState.update {
                                it.copy(
                                    holoCanvas = it.holoCanvas.copy(
                                        loadingStatus = "SYNTHESIZING 4-FRAME ANIMATION..."
                                    )
                                )
                            }

                            val animatedPairs = holoCanvasEngine.synthesizeKineticAnimationFrames(
                                heroBitmap = heroBmp,
                                captions = captionsBn,
                                style = activeStyle,
                                targetSize = 384
                            )
                            val collected = mutableListOf<com.example.core.holocanvas.HoloStoryboardFrame>()
                            for ((idx, pair) in animatedPairs.withIndex()) {
                                val (frameBmp, captionBn) = pair
                                val safeFrame = buildSafeHoloFrame(
                                    bitmap = frameBmp,
                                    caption = captionBn,
                                    scenePrompt = scenes.getOrNull(idx)?.first ?: firstSceneEn
                                )
                                if (safeFrame != null) {
                                    collected.add(safeFrame)
                                }
                            }
                            if (collected.isEmpty()) {
                                buildSafeHoloFrame(
                                    bitmap = heroBmp,
                                    caption = captionsBn.firstOrNull() ?: intent.prompt,
                                    scenePrompt = firstSceneEn
                                )?.let { collected.add(it) }
                            } else {
                                // Hero bitmap is no longer needed once all 4 kinetic frames are safely built
                                runCatching { if (!heroBmp.isRecycled) heroBmp.recycle() }
                            }

                            _hudState.update {
                                it.copy(
                                    holoCanvas = it.holoCanvas.copy(
                                        frames = collected.toList(),
                                        generationToken = storyboardToken,
                                        isLoading = false,
                                        loadingStatus = "",
                                        errorMessage = null
                                    )
                                )
                            }
                            if (details == null && speakResult && !liveSoulEngine.state.value.isActive) {
                                val spoken = if (curSettings.languageMode != "EN") {
                                    "স্যার, আপনার চলমান দৃশ্যের হলোগ্রাফিক অ্যানিমেশন তৈরি হয়ে গেছে।"
                                } else {
                                    "Your holographic motion animation is now playing on Holo-Canvas, Sir."
                                }
                                viewModelScope.launch { runCatching { voiceEngine.speak(spoken) } }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.e(TAG, "MotionStoryboard failed safely", t)
                        _hudState.update {
                            it.copy(
                                holoCanvas = it.holoCanvas.copy(
                                    isLoading = false,
                                    errorMessage = t.localizedMessage?.takeIf { m -> m.isNotBlank() }
                                        ?: "স্টোরিবোর্ড তৈরি করা যায়নি। আবার চেষ্টা করুন।"
                                )
                            )
                        }
                    }
                }

                is com.example.core.holocanvas.HoloIntent.EditCurrentProjection -> {
                    val cur = _hudState.value.holoCanvas
                    val activeStyle = cur.selectedStyle
                    val previousFrames = cur.frames
                    val refBmp = previousFrames.firstOrNull()?.bitmap?.takeIf { !it.isRecycled }
                    val baseDesc = cur.baseVisualPrompt.ifBlank { cur.currentPrompt }
                    _hudState.update {
                        it.copy(
                            holoCanvas = it.holoCanvas.copy(
                                isOpen = true,
                                mode = com.example.core.holocanvas.HoloCanvasMode.HOLO_IMAGE,
                                currentPrompt = "${cur.currentPrompt} + ${intent.editInstruction}",
                                isLoading = true,
                                loadingStatus = "APPLYING VOICE EDIT TO HOLOGRAM...",
                                errorMessage = null
                            )
                        )
                    }
                    try {
                        val mergedEn = holoCanvasEngine.translateVisualPromptToEnglish(
                            rawPrompt = baseDesc,
                            editInstruction = intent.editInstruction,
                            settings = curSettings
                        )
                        val updatedBmp = holoCanvasEngine.generateHologramBitmap(
                            apiKey = geminiKey,
                            englishScenePrompt = mergedEn,
                            style = activeStyle,
                            referenceBitmapForEdit = refBmp,
                            editInstructionEn = mergedEn
                        )
                        val updatedFrame = buildSafeHoloFrame(
                            bitmap = updatedBmp,
                            caption = intent.editInstruction,
                            scenePrompt = mergedEn
                        ) ?: throw IllegalStateException("এডিট করা ছবিটি লোড করা যায়নি। আবার চেষ্টা করুন।")

                        _hudState.update {
                            it.copy(
                                holoCanvas = it.holoCanvas.copy(
                                    isLoading = false,
                                    loadingStatus = "",
                                    baseVisualPrompt = mergedEn,
                                    frames = listOf(updatedFrame),
                                    errorMessage = null,
                                    generationToken = System.currentTimeMillis()
                                )
                            )
                        }
                        releaseHoloFramesSafely(previousFrames, keepBitmaps = setOf(updatedFrame.bitmap))
                        if (speakResult) {
                            val spoken = if (curSettings.languageMode != "EN") {
                                "স্যার, আপনার নির্দেশ অনুযায়ী হলোগ্রামটি আপডেট করা হয়েছে।"
                            } else {
                                "I have updated the hologram projection as requested, Sir."
                            }
                            viewModelScope.launch { voiceEngine.speak(spoken) }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.e(TAG, "EditCurrentProjection failed safely", t)
                        _hudState.update {
                            it.copy(
                                holoCanvas = it.holoCanvas.copy(
                                    isLoading = false,
                                    errorMessage = t.localizedMessage?.takeIf { m -> m.isNotBlank() }
                                        ?: "হলোগ্রাম এডিট করা যায়নি। আবার চেষ্টা করুন।"
                                )
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- SAFE PHONE APP GUIDE & AI IN-APP TASK AGENT ----

    fun scanAndExplainAllInstalledApps(speakSummary: Boolean = true) {
        appGuideJob?.cancel()
        val curSettings = settings.value
        val geminiKey = com.example.core.ai.FirebaseSafeGuard.resolveDirectGeminiApiKey(
            curSettings.geminiApiKey.trim().ifBlank { PermanentKeyStore.getGeminiApiKey(appContext) }
        )
        val guideHandler = CoroutineExceptionHandler { _, throwable ->
            if (throwable is CancellationException) return@CoroutineExceptionHandler
            Log.e(TAG, "App Guide scan guarded against crash", throwable)
            _deviceHubState.update {
                it.copy(
                    appGuide = it.appGuide.copy(
                        isLoading = false,
                        errorMessage = "অ্যাপগুলো বিশ্লেষণ করতে সমস্যা হয়েছে। আবার চেষ্টা করুন।"
                    )
                )
            }
        }

        appGuideJob = viewModelScope.launch(guideHandler) {
            _deviceHubState.update {
                it.copy(
                    appGuide = it.appGuide.copy(
                        isLoading = true,
                        errorMessage = null
                    )
                )
            }
            val apps = withContext(Dispatchers.IO) {
                deviceActions.listUserInstalledAppsWithFallback()
            }
            if (apps.isEmpty()) {
                _deviceHubState.update {
                    it.copy(
                        appGuide = com.example.core.appagent.PhoneAppGuideUiState(
                            isLoading = false,
                            errorMessage = "ফোনে কোনো লঞ্চযোগ্য অ্যাপ পাওয়া যায়নি।"
                        )
                    )
                }
                return@launch
            }
            val entries = phoneAppGuideEngine.analyzeInstalledApps(
                apps = apps,
                settings = curSettings,
                explicitGeminiKey = geminiKey
            )
            val protectedCount = entries.count { it.isSafetyShieldProtected }
            val previewLines = entries.take(6).joinToString(" ") { "${it.label} (${it.category}): ${it.purposeBn}" }
            val bnCount = SystemMonitor.toBengaliDigits(entries.size.toString())
            val spoken = buildString {
                append("স্যার, আপনার ফোনে মোট $bnCount টি অ্যাপ স্ক্যান করে প্রতিটির কাজ তালিকাভুক্ত করেছি। ")
                if (protectedCount > 0) {
                    append("নিরাপত্তার জন্য ${SystemMonitor.toBengaliDigits(protectedCount.toString())} টি ব্যাংকিং বা পেমেন্ট অ্যাপ সেফটি শিল্ডে সুরক্ষিত রাখা হয়েছে। ")
                }
                append("যেমন: ")
                append(entries.take(3).joinToString(" ") { "${it.label} — ${it.purposeBn}" })
                append(" সম্পূর্ণ তালিকা ও প্রতিটি অ্যাপের কাজ Actions ট্যাবে দেখতে পাবেন।")
            }

            _deviceHubState.update {
                it.copy(
                    installedApps = apps,
                    appGuide = com.example.core.appagent.PhoneAppGuideUiState(
                        isLoading = false,
                        entries = entries,
                        summarySpokenBn = spoken,
                        selectedEntry = entries.firstOrNull(),
                        errorMessage = null
                    )
                )
            }

            val chatDump = buildString {
                append("ফোনের অ্যাপ গাইড ($bnCount টি অ্যাপ):\n")
                entries.take(18).forEach { e ->
                    val shieldTag = if (e.isSafetyShieldProtected) " [সুরক্ষিত]" else ""
                    append("• ${e.label} (${e.category})$shieldTag: ${e.purposeBn}\n")
                }
            }.trim()
            repository.addMessage(MessageRole.JARVIS, chatDump, InteractionMode.HUD)
            repository.logAction("core/app_guide", "Explained ${entries.size} installed apps")
            if (speakSummary && !liveSoulEngine.state.value.isActive) {
                viewModelScope.launch { runCatching { voiceEngine.speak(spoken) } }
            }
        }
    }

    fun explainSpecificInstalledApp(appQuery: String, speakResult: Boolean = true) {
        val clean = appQuery.trim()
        if (clean.isBlank()) {
            scanAndExplainAllInstalledApps(speakSummary = speakResult)
            return
        }
        appGuideJob?.cancel()
        val curSettings = settings.value
        val geminiKey = com.example.core.ai.FirebaseSafeGuard.resolveDirectGeminiApiKey(
            curSettings.geminiApiKey.trim().ifBlank { PermanentKeyStore.getGeminiApiKey(appContext) }
        )
        appGuideJob = viewModelScope.launch {
            try {
                val installed = withContext(Dispatchers.IO) { deviceActions.listLaunchableApps() }
                val lower = clean.lowercase()
                val match = installed.firstOrNull {
                    it.label.lowercase() == lower ||
                        it.label.lowercase().contains(lower) ||
                        it.packageName.lowercase().contains(lower)
                } ?: com.example.core.InstalledAppItem(label = clean, packageName = clean.lowercase(), isSystemApp = false)

                val entry = phoneAppGuideEngine.explainSingleApp(match, curSettings, geminiKey)
                _deviceHubState.update {
                    val merged = (listOf(entry) + it.appGuide.entries).distinctBy { e -> e.packageName }
                    it.copy(
                        appGuide = it.appGuide.copy(
                            isLoading = false,
                            entries = merged,
                            selectedEntry = entry,
                            errorMessage = null
                        )
                    )
                }
                val reply = "স্যার, ${entry.label} (${entry.category}) এর কাজ হলো: ${entry.purposeBn}"
                repository.addMessage(MessageRole.JARVIS, reply, InteractionMode.HUD)
                if (speakResult && !liveSoulEngine.state.value.isActive) {
                    viewModelScope.launch { runCatching { voiceEngine.speak(reply) } }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(TAG, "explainSpecificInstalledApp failed safely: ${t.message}")
                showToast("অ্যাপটির তথ্য আনা যায়নি।")
            }
        }
    }

    fun selectAppGuideEntry(entry: com.example.core.appagent.AppGuideEntry?) {
        _deviceHubState.update {
            it.copy(appGuide = it.appGuide.copy(selectedEntry = entry))
        }
    }

    private fun looksLikeInAppActionCommand(text: String): Boolean {
        val lower = text.trim().lowercase()
        val questionOnlyPrefixes = listOf("কেন ", "কবে ", "কে ", "কোথায় ", "কোথায় ", "what is ", "who is ", "why ", "when ")
        if (questionOnlyPrefixes.any { lower.startsWith(it) || text.startsWith(it) }) return false
        val actionHints = listOf(
            "করো", "কর", "খোলো", "খুলো", "চালাও", "ক্লিক", "ট্যাপ", "সার্চ", "খোঁজো", "খোজো",
            "লেখো", "লিখো", "লিখে", "টাইপ", "স্ক্রল", "এসকরোল", "টান", "টানো", "টানা",
            "নামো", "ওপরে", "উপরে", "ওঠো", "উঠো", "নিচে", "ব্যাকে", "ব্যাক", "পেছনে", "পিছনে", "হোম",
            "অন", "অফ", "বন্ধ", "চালু", "লাইক", "সাবস্ক্রাইব", "শেয়ার", "শেয়ার", "পাঠাও", "পাঠিয়ে", "পাঠিয়ে",
            "সেন্ড", "মেসেজ", "ভিডিও", "রিল", "প্লে", "পেলে", "পজ", "ডাউনলোড", "চাপো", "পোস্ট", "কমেন্ট", "রিপ্লাই",
            "প্রথম", "দ্বিতীয়", "দ্বিতীয়", "তৃতীয়", "তৃতীয়", "পরের", "আগের", "নেক্সট", "ওটা", "এটা", "ডানে", "বামে", "সরাও",
            "tap", "click", "open", "play", "pause", "video", "reel", "search", "type", "write",
            "scroll", "swipe", "back", "home", "turn on", "turn off", "select", "next", "previous",
            "like", "share", "send", "message", "reply", "comment", "close"
        )
        return actionHints.any { lower.contains(it) || text.contains(it) }
    }

    private fun scheduleHandsFreeFollowUpListen() {
        // Replaced broken continuous background mic re-arm with guaranteed 1-Tap Silent Floating Iron Man Orb!
    }

    private fun ensureFloatingPilotOrbAttached(statusText: String = "আয়রন-ম্যান • ট্যাপ করে বলুন") {
        if (!JarvisAccessibilityBridge.state.value.isOperational) return
        JarvisAccessibilityBridge.showAgentStopBanner(
            statusText = statusText,
            onStop = { stopInAppTaskAgent(disablePilot = true) },
            onVoiceTap = { triggerHandsFreePilotVoiceListen() },
            isListeningNow = false
        )
    }

    private fun scheduleFloatingContinuousAutoRearm(
        initialDelayMs: Long = 450L,
        waitForIdle: Boolean = false
    ) {
        floatingAutoRearmJob?.cancel()
        floatingAutoRearmJob = viewModelScope.launch {
            delay(initialDelayMs)
            if (waitForIdle) {
                // Wait patiently while AI response or in-app automation is still running (up to 45s)
                var waitedMs = 0L
                while (waitedMs < 45_000L &&
                    com.example.core.accessibility.FloatingIronManBridge.isContinuousConversationActive()
                ) {
                    val speaking = voiceEngine.voiceState.value == VoiceState.SPEAKING
                    if (speaking) {
                        // Speaking started — let the SPEAKING -> IDLE transition trigger the crisp 450ms rearm!
                        return@launch
                    }
                    val busy = _hudState.value.isAiThinking ||
                        _deviceHubState.value.inAppAgent.isRunning ||
                        com.example.core.accessibility.FloatingIronManBridge.visualState.value.mode ==
                        com.example.core.accessibility.IronManOrbAnimMode.LISTENING
                    if (!busy) break
                    delay(350L)
                    waitedMs += 350L
                }
                delay(350L)
            }

            if (!com.example.core.accessibility.FloatingIronManBridge.isContinuousConversationActive()) return@launch
            if (!_deviceHubState.value.inAppAgent.isHandsFreePilotActive) return@launch
            if (voiceEngine.voiceState.value == VoiceState.SPEAKING) return@launch
            if (_hudState.value.isAiThinking || _deviceHubState.value.inAppAgent.isRunning) return@launch
            if (com.example.core.accessibility.FloatingIronManBridge.visualState.value.mode ==
                com.example.core.accessibility.IronManOrbAnimMode.LISTENING
            ) {
                return@launch
            }

            com.example.core.voice.JarvisWakeWordService.releaseMicrophoneSync(appContext)
            com.example.core.accessibility.FloatingIronManBridge.markFloatingInteractionNow()
            com.example.core.accessibility.FloatingIronManMicService.triggerSilentListen(
                context = appContext,
                preserveCaptions = true
            )
        }
    }

    private fun triggerHandsFreePilotVoiceListen() {
        // 1-Tap Continuous Mic Toggle:
        // - Tap 1 (OFF -> ON): Connects mic & auto-reconnects seamlessly after every JARVIS reply!
        // - Tap 2 (ON -> OFF): Stops mic, speech & continuous loop cleanly until tapped again!
        if (com.example.core.accessibility.FloatingIronManBridge.isContinuousConversationActive()) {
            floatingAutoRearmJob?.cancel()
            floatingAutoRearmJob = null
            com.example.core.accessibility.FloatingIronManBridge.setContinuousConversationActive(false)
            voiceEngine.stopSpeaking()
            voiceEngine.stopListening()
            com.example.core.accessibility.FloatingIronManMicService.stopListeningOnly(appContext)
            return
        }

        // Release ALL competing audio/mic pipelines immediately so FloatingIronManMicService connects cleanly!
        floatingAutoRearmJob?.cancel()
        floatingAutoRearmJob = null
        voiceEngine.stopSpeaking()
        voiceEngine.stopListening()
        voiceEngine.setPilotContinuousMode(false)
        userManuallyPausedLiveSoul = true
        if (liveSoulEngine.state.value.isActive) {
            liveSoulEngine.stopSession(null)
        }
        com.example.core.voice.JarvisWakeWordService.releaseMicrophoneSync(appContext)
        if (!_deviceHubState.value.inAppAgent.isHandsFreePilotActive) {
            _deviceHubState.update {
                it.copy(inAppAgent = it.inAppAgent.copy(isHandsFreePilotActive = true))
            }
        }
        com.example.core.accessibility.FloatingIronManBridge.setContinuousConversationActive(true)
        com.example.core.accessibility.FloatingIronManBridge.markFloatingInteractionNow()
        // 100% ZERO-POPUP, ZERO-BEEP live microphone capture right beside the Floating Iron Man Logo!
        com.example.core.accessibility.FloatingIronManMicService.triggerSilentListen(
            context = appContext,
            preserveCaptions = false
        )
    }

    fun toggleHandsFreePilot(enabled: Boolean) {
        if (enabled && !JarvisAccessibilityBridge.state.value.isOperational) {
            _deviceHubState.update {
                it.copy(
                    inAppAgent = it.inAppAgent.copy(
                        isHandsFreePilotActive = false,
                        needsAccessibilityPermission = true,
                        errorMessage = "স্যার, ফ্লোটিং আয়রন-ম্যান কন্ট্রোল চালু করতে প্রথমে Accessibility সার্ভিস অন করে দিন।"
                    )
                )
            }
            val msg = "স্যার, ফ্লোটিং আয়রন-ম্যান বাটন চালু করতে প্রথমে Accessibility সার্ভিসটি একবার অন করে দিন।"
            viewModelScope.launch {
                repository.addMessage(MessageRole.JARVIS, msg, InteractionMode.HUD)
                runCatching { voiceEngine.speak(msg) }
            }
            return
        }

        if (enabled) {
            voiceEngine.setPilotContinuousMode(false)
            // Arm microphone foreground service right now while MainActivity is in foreground
            // so Android 12–15 / Xiaomi NEVER blocks mic access when tapping the floating logo in other apps!
            com.example.core.accessibility.FloatingIronManMicService.armInStandby(appContext)
            ensureFloatingPilotOrbAttached("আয়রন-ম্যান প্রস্তুত • ট্যাপ করুন")
            _deviceHubState.update {
                it.copy(
                    inAppAgent = it.inAppAgent.copy(
                        isHandsFreePilotActive = true,
                        needsAccessibilityPermission = false,
                        errorMessage = null,
                        statusMessage = "ফ্লোটিং আয়রন-ম্যান চালু — যেকোনো স্ক্রিনে লোগোতে ট্যাপ করে সরাসরি কথা বলুন।",
                        completedSummary = "স্যার, অ্যানিমেটেড ফ্লোটিং আয়রন-ম্যান কন্ট্রোল চালু হয়েছে। এখন হোয়াটসঅ্যাপ, ইউটিউব বা যেকোনো স্ক্রিনে ভাসমান আয়রন-ম্যান লোগোতে ১ বার ট্যাপ করে বললেই কোনো পপআপ বা বিপ শব্দ ছাড়াই পাশে লাইভ লেখা উঠবে এবং জার্ভিস কথা বলে কাজ করে দেবে।"
                    )
                )
            }
            val msg = "ফ্লোটিং আয়রন-ম্যান কন্ট্রোল চালু হয়েছে স্যার। যেকোনো স্ক্রিনে লোগোতে একবার ট্যাপ করে বললেই আমি শুনব এবং কাজ করে দেব।"
            runCatching { voiceEngine.speak(msg) }
            viewModelScope.launch {
                repository.addMessage(MessageRole.JARVIS, msg, InteractionMode.HUD)
                repository.logAction("core/in_app_agent", "Enabled Zero-Popup Floating Iron Man Voice & Live Caption Orb")
            }
        } else {
            stopInAppTaskAgent(disablePilot = true)
            if (!settings.value.lockScreenListeningEnabled) {
                com.example.core.voice.JarvisWakeWordService.stop(appContext)
            }
            val msg = "স্যার, ফ্লোটিং আয়রন-ম্যান কন্ট্রোল বন্ধ করা হয়েছে।"
            viewModelScope.launch {
                repository.addMessage(MessageRole.JARVIS, msg, InteractionMode.HUD)
                runCatching { voiceEngine.speak(msg) }
            }
        }
    }

    fun openAndGuideAppScreen(
        appQuery: String?,
        speakResult: Boolean = true
    ) {
        inAppAgentJob?.cancel()
        inAppTaskAgent.requestStop(dismissBanner = true)
        pauseLiveSoulSilently("Paused for Live App Guideline")
        voiceEngine.stopSpeaking()

        val pilotKeepBanner = _deviceHubState.value.inAppAgent.isHandsFreePilotActive
        val curSettings = settings.value
        val geminiKey = com.example.core.ai.FirebaseSafeGuard.resolveDirectGeminiApiKey(
            curSettings.geminiApiKey.trim().ifBlank { PermanentKeyStore.getGeminiApiKey(appContext) }
        )

        val guideHandler = CoroutineExceptionHandler { _, throwable ->
            if (throwable is CancellationException) return@CoroutineExceptionHandler
            Log.e(TAG, "openAndGuideAppScreen guarded", throwable)
            voiceEngine.setPilotTaskBusy(false)
            JarvisAccessibilityBridge.dismissAgentStopBanner()
            _deviceHubState.update {
                it.copy(
                    inAppAgent = it.inAppAgent.copy(
                        isRunning = false,
                        errorMessage = "অ্যাপের গাইডলাইন পড়তে সাময়িক সমস্যা হয়েছে।"
                    )
                )
            }
        }

        inAppAgentJob = viewModelScope.launch(guideHandler) {
            voiceEngine.setPilotTaskBusy(true)
            try {
                val finalState = inAppTaskAgent.openAndGuideApp(
                    appQuery = appQuery,
                    phoneAppGuideEngine = phoneAppGuideEngine,
                    settings = curSettings,
                    explicitGeminiKey = geminiKey,
                    keepHandsFreeBanner = pilotKeepBanner,
                    onVoiceTap = if (pilotKeepBanner) ({ triggerHandsFreePilotVoiceListen() }) else null,
                    onStopAll = { stopInAppTaskAgent(disablePilot = true) },
                    onProgress = { progressState ->
                        _deviceHubState.update { it.copy(inAppAgent = progressState) }
                    }
                )
                val summary = finalState.completedSummary ?: finalState.errorMessage
                if (!summary.isNullOrBlank()) {
                    if (shouldSyncFloatingCaptions()) {
                        com.example.core.accessibility.FloatingIronManBridge.showJarvisReply(
                            text = summary,
                            isSpeakingNow = speakResult
                        )
                    }
                    repository.addMessage(MessageRole.JARVIS, summary, InteractionMode.HUD)
                    repository.logAction("core/in_app_agent", "Guideline (${finalState.targetAppLabel}): $summary")
                    if (speakResult) {
                        runCatching { voiceEngine.speak(summary) }
                    }
                }
            } finally {
                voiceEngine.setPilotTaskBusy(false)
            }
        }
    }

    fun runSmartComposeAndType(
        instruction: String,
        targetAppQuery: String? = null,
        recipientName: String? = null,
        autoSend: Boolean = false,
        speakResult: Boolean = true
    ) {
        val cleanInst = instruction.trim()
        if (cleanInst.isBlank()) return

        val pilotKeepBanner = _deviceHubState.value.inAppAgent.isHandsFreePilotActive
        inAppAgentJob?.cancel()
        inAppTaskAgent.requestStop(dismissBanner = !pilotKeepBanner)
        pauseLiveSoulSilently("Paused for Smart Polished Message Typing")
        voiceEngine.stopSpeaking()

        val curSettings = settings.value
        val geminiKey = com.example.core.ai.FirebaseSafeGuard.resolveDirectGeminiApiKey(
            curSettings.geminiApiKey.trim().ifBlank { PermanentKeyStore.getGeminiApiKey(appContext) }
        )

        val handler = CoroutineExceptionHandler { _, throwable ->
            if (throwable is CancellationException) return@CoroutineExceptionHandler
            Log.e(TAG, "runSmartComposeAndType guarded", throwable)
            voiceEngine.setPilotTaskBusy(false)
            JarvisAccessibilityBridge.updatePilotOrbState("", false)
        }

        inAppAgentJob = viewModelScope.launch(handler) {
            voiceEngine.setPilotTaskBusy(true)
            try {
                val finalState = inAppTaskAgent.composePolishedMessageAndType(
                    instruction = cleanInst,
                    targetAppQuery = targetAppQuery,
                    recipientName = recipientName,
                    autoSend = autoSend,
                    settings = curSettings,
                    explicitGeminiKey = geminiKey,
                    keepHandsFreeBanner = pilotKeepBanner,
                    onVoiceTap = ({ triggerHandsFreePilotVoiceListen() }),
                    onStopAll = { stopInAppTaskAgent(disablePilot = true) },
                    onProgress = { progressState ->
                        _deviceHubState.update { it.copy(inAppAgent = progressState) }
                    }
                )
                val summary = finalState.completedSummary ?: finalState.errorMessage
                if (!summary.isNullOrBlank()) {
                    val willSpeak = speakResult || finalState.errorMessage != null
                    if (shouldSyncFloatingCaptions()) {
                        com.example.core.accessibility.FloatingIronManBridge.showJarvisReply(
                            text = summary,
                            isSpeakingNow = willSpeak
                        )
                    }
                    repository.addMessage(MessageRole.JARVIS, summary, InteractionMode.HUD)
                    repository.logAction("core/in_app_agent", "Smart Compose & Type: $summary")
                    if (willSpeak) {
                        runCatching { voiceEngine.speak(summary) }
                    }
                }
            } finally {
                voiceEngine.setPilotTaskBusy(false)
            }
        }
    }

    fun runTaskOnCurrentForegroundScreen(
        goal: String,
        speakResult: Boolean = true
    ) {
        val cleanGoal = goal.trim()
        if (cleanGoal.isBlank()) return

        val pilotKeepBanner = _deviceHubState.value.inAppAgent.isHandsFreePilotActive
        inAppAgentJob?.cancel()
        inAppTaskAgent.requestStop(dismissBanner = !pilotKeepBanner)
        pauseLiveSoulSilently("Paused for Current-Screen Task Agent")
        voiceEngine.stopSpeaking()

        val curSettings = settings.value
        val geminiKey = com.example.core.ai.FirebaseSafeGuard.resolveDirectGeminiApiKey(
            curSettings.geminiApiKey.trim().ifBlank { PermanentKeyStore.getGeminiApiKey(appContext) }
        )

        val agentHandler = CoroutineExceptionHandler { _, throwable ->
            if (throwable is CancellationException) return@CoroutineExceptionHandler
            Log.e(TAG, "runTaskOnCurrentForegroundScreen guarded", throwable)
            voiceEngine.setPilotTaskBusy(false)
            if (!pilotKeepBanner) JarvisAccessibilityBridge.dismissAgentStopBanner()
            _deviceHubState.update {
                it.copy(
                    inAppAgent = it.inAppAgent.copy(
                        isRunning = false,
                        errorMessage = "স্ক্রিনে কাজ চালানোর সময় সাময়িক সমস্যা হয়েছে।"
                    )
                )
            }
        }

        inAppAgentJob = viewModelScope.launch(agentHandler) {
            voiceEngine.setPilotTaskBusy(true)
            try {
                val finalState = inAppTaskAgent.runTaskOnCurrentScreen(
                    goal = cleanGoal,
                    settings = curSettings,
                    explicitGeminiKey = geminiKey,
                    keepHandsFreeBanner = pilotKeepBanner,
                    onVoiceTap = ({ triggerHandsFreePilotVoiceListen() }),
                    onStopAll = { stopInAppTaskAgent(disablePilot = true) },
                    onProgress = { progressState ->
                        _deviceHubState.update { it.copy(inAppAgent = progressState) }
                    }
                )
                val summary = finalState.completedSummary ?: finalState.errorMessage
                if (!summary.isNullOrBlank()) {
                    val willSpeak = speakResult || finalState.errorMessage != null
                    if (shouldSyncFloatingCaptions()) {
                        com.example.core.accessibility.FloatingIronManBridge.showJarvisReply(
                            text = summary,
                            isSpeakingNow = willSpeak
                        )
                    }
                    repository.addMessage(MessageRole.JARVIS, summary, InteractionMode.HUD)
                    repository.logAction("core/in_app_agent", "${finalState.targetAppLabel}: $summary")
                    if (willSpeak) {
                        runCatching { voiceEngine.speak(summary) }
                    }
                }
            } finally {
                voiceEngine.setPilotTaskBusy(false)
            }
        }
    }

    fun startInAppTaskAgent(
        appQuery: String,
        goal: String,
        speakResult: Boolean = true
    ) {
        val cleanApp = appQuery.trim()
        val cleanGoal = goal.trim()
        if (cleanApp.isBlank() || cleanGoal.isBlank()) {
            showToast("অ্যাপের নাম এবং কী কাজ করতে হবে তা লিখুন।")
            return
        }

        val pilotKeepBanner = _deviceHubState.value.inAppAgent.isHandsFreePilotActive
        inAppAgentJob?.cancel()
        inAppTaskAgent.requestStop(dismissBanner = !pilotKeepBanner)
        pauseLiveSoulSilently("Paused for safe In-App Task Agent")
        voiceEngine.stopSpeaking()

        val curSettings = settings.value
        val geminiKey = com.example.core.ai.FirebaseSafeGuard.resolveDirectGeminiApiKey(
            curSettings.geminiApiKey.trim().ifBlank { PermanentKeyStore.getGeminiApiKey(appContext) }
        )

        val agentHandler = CoroutineExceptionHandler { _, throwable ->
            if (throwable is CancellationException) return@CoroutineExceptionHandler
            Log.e(TAG, "InAppTaskAgent coroutine guarded", throwable)
            voiceEngine.setPilotTaskBusy(false)
            if (!pilotKeepBanner) JarvisAccessibilityBridge.dismissAgentStopBanner()
            _deviceHubState.update {
                it.copy(
                    inAppAgent = it.inAppAgent.copy(
                        isRunning = false,
                        errorMessage = "অটোমেশন চালানোর সময় সাময়িক সমস্যা হয়েছে।"
                    )
                )
            }
        }

        inAppAgentJob = viewModelScope.launch(agentHandler) {
            voiceEngine.setPilotTaskBusy(true)
            try {
                val finalState = inAppTaskAgent.runTask(
                    appQuery = cleanApp,
                    goal = cleanGoal,
                    settings = curSettings,
                    explicitGeminiKey = geminiKey,
                    keepHandsFreeBanner = pilotKeepBanner,
                    onVoiceTap = ({ triggerHandsFreePilotVoiceListen() }),
                    onStopAll = { stopInAppTaskAgent(disablePilot = true) },
                    onProgress = { progressState ->
                        _deviceHubState.update { it.copy(inAppAgent = progressState) }
                    }
                )
                val summary = finalState.completedSummary ?: finalState.errorMessage
                if (!summary.isNullOrBlank()) {
                    val willSpeak = speakResult || finalState.errorMessage != null
                    if (shouldSyncFloatingCaptions()) {
                        com.example.core.accessibility.FloatingIronManBridge.showJarvisReply(
                            text = summary,
                            isSpeakingNow = willSpeak
                        )
                    }
                    repository.addMessage(MessageRole.JARVIS, summary, InteractionMode.HUD)
                    repository.logAction("core/in_app_agent", "${finalState.targetAppLabel}: $summary")
                    if (willSpeak) {
                        runCatching { voiceEngine.speak(summary) }
                    }
                }
            } finally {
                voiceEngine.setPilotTaskBusy(false)
            }
        }
    }

    fun stopInAppTaskAgent(disablePilot: Boolean = true) {
        floatingAutoRearmJob?.cancel()
        floatingAutoRearmJob = null
        inAppTaskAgent.requestStop(dismissBanner = true)
        inAppAgentJob?.cancel()
        inAppAgentJob = null
        if (disablePilot) {
            com.example.core.accessibility.FloatingIronManBridge.setContinuousConversationActive(false)
            voiceEngine.setPilotContinuousMode(false)
            com.example.core.accessibility.FloatingIronManMicService.stop(appContext)
        } else {
            voiceEngine.setPilotTaskBusy(false)
        }
        JarvisAccessibilityBridge.dismissAgentStopBanner()
        _deviceHubState.update {
            it.copy(
                inAppAgent = it.inAppAgent.copy(
                    isRunning = false,
                    isHandsFreePilotActive = if (disablePilot) false else it.inAppAgent.isHandsFreePilotActive,
                    statusMessage = "ব্যবহারকারীর নির্দেশে থামানো হয়েছে।",
                    completedSummary = "স্যার, অ্যাপ অটোমেশন সাথে সাথে থামিয়ে দেওয়া হয়েছে।"
                )
            )
        }
        showToast("JARVIS In-App Agent থামানো হয়েছে")
    }

    override fun onCleared() {
        super.onCleared()
        com.example.core.accessibility.FloatingIronManBridge.setContinuousConversationActive(false)
        com.example.core.accessibility.FloatingIronManBridge.setViewModelCollectorActive(false)
        floatingAutoRearmJob?.cancel()
        holoCanvasJob?.cancel()
        holoCanvasIdleJob?.cancel()
        appGuideJob?.cancel()
        inAppAgentJob?.cancel()
        inAppTaskAgent.requestStop()
        liveSoulTranscriptJob?.cancel()
        voiceCalibrationJob?.cancel()
        ownerVoiceEnrollmentJob?.cancel()
        volumeFeedbackJob?.cancel()
        moodLoopJob?.cancel()
        liveSoulEngine.release()
        moodSensorEngine.release()
        inAppCallMonitor.stop()
        mediaController.release()
        voiceEngine.release()
    }
}
