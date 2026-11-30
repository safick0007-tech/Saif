package com.example.core.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.DeviceActionsController
import com.example.core.ai.JarvisAiEngine
import com.example.core.comms.CallAnswerCommandMatcher
import com.example.core.comms.CallAnswerController
import com.example.core.media.JarvisMediaController
import com.example.core.media.MediaControlAction
import com.example.data.AssistantSettings
import com.example.data.InteractionMode
import com.example.data.JarvisDatabase
import com.example.data.JarvisPreferences
import com.example.data.JarvisRepository
import com.example.data.MessageRole
import com.example.viewmodel.CommandRouter
import com.example.viewmodel.ParsedCommand
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale

private const val TAG = "JarvisListeningService"

/**
 * Battery-smart Android Foreground Service (`foregroundServiceType="microphone"`) that listens
 * for the wake word ("Hey Jarvis" / "জার্ভিস") even when the phone screen is off or locked.
 *
 * Key guarantees:
 * 1. Persistent low-priority notification with a direct "Turn Off" action button.
 * 2. Acquires a lightweight `PARTIAL_WAKE_LOCK` ONLY while processing a command and speaking
 *    the reply, then immediately releases it to preserve battery.
 * 3. Automatically pauses microphone on phone calls or when another app (WhatsApp/Camera/Recorder)
 *    takes mic or audio focus, and resumes once clear.
 * 4. Enforces `KeyguardManager.isKeyguardLocked` security (allows general Q&A, time/weather, TTS;
 *    blocks private apps, reading messages, and UI clicks until unlocked).
 */
class JarvisListeningService : Service() {

    companion object {
        const val ACTION_START = "com.example.action.START_LOCKSCREEN_LISTENING"
        const val ACTION_STOP = "com.example.action.STOP_LOCKSCREEN_LISTENING"
        const val ACTION_TURN_OFF = "com.example.action.TURN_OFF_FROM_NOTIFICATION"

        private const val CHANNEL_ID = "jarvis_lockscreen_standby_channel"
        private const val NOTIFICATION_ID = 5701
        private const val WAKE_LOCK_TAG = "MarkLVII:JarvisCommandWakeLock"
        private const val WAKE_LOCK_SAFETY_TIMEOUT_MS = 45_000L
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val mainHandler = Handler(Looper.getMainLooper())

    private lateinit var preferences: JarvisPreferences
    private lateinit var repository: JarvisRepository
    private lateinit var aiEngine: JarvisAiEngine
    private lateinit var deviceActions: DeviceActionsController
    private lateinit var mediaController: JarvisMediaController
    private lateinit var voiceEngine: VoiceEngine
    private lateinit var conflictMonitor: AudioConflictMonitor

    private var speechRecognizer: SpeechRecognizer? = null
    private var commandWakeLock: PowerManager.WakeLock? = null
    private var commandJob: Job? = null

    @Volatile
    private var currentSettings: AssistantSettings = AssistantSettings()

    @Volatile
    private var isServiceActive: Boolean = false

    @Volatile
    private var waitingForFollowUpCommand: Boolean = false

    @Volatile
    private var isProcessingOrSpeaking: Boolean = false

    @Volatile
    private var activeConflict: AudioConflictReason = AudioConflictReason.NONE

    @Volatile
    private var pausedByInAppMic: Boolean = false

    @Volatile
    private var isIncomingCallRinging: Boolean = false

    private val restartRecognizerRunnable = Runnable {
        if (shouldListenNow()) {
            startStandbyRecognition()
        }
    }

    override fun onCreate() {
        super.onCreate()
        preferences = JarvisPreferences(applicationContext)
        repository = JarvisRepository(JarvisDatabase.getInstance(applicationContext), preferences)
        aiEngine = JarvisAiEngine()
        deviceActions = DeviceActionsController(applicationContext)
        mediaController = JarvisMediaController(applicationContext, serviceScope)

        voiceEngine = VoiceEngine(
            context = applicationContext,
            scope = serviceScope,
            onCommandRecognized = {},
            onWakeWordTriggered = {},
            onVoiceError = { err -> Log.w(TAG, "Service voice error: $err") }
        )

        conflictMonitor = AudioConflictMonitor(
            context = applicationContext,
            onConflictChanged = { reason -> handleAudioConflictChange(reason) },
            onCallStateChanged = { callState -> handlePhoneCallStateChange(callState) }
        )

        ensureNotificationChannel()

        // Keep settings synchronized (wake word, language, ElevenLabs voice studio, call answer mode)
        serviceScope.launch {
            preferences.settingsFlow.collect { settings ->
                val wakeChanged = currentSettings.wakeWord != settings.wakeWord
                currentSettings = settings
                voiceEngine.updateSettings(settings)
                updateRingingListenPolicy()
                if (wakeChanged && isServiceActive) {
                    updateNotification()
                }
            }
        }

        // Yield mic instantly whenever the in-app HUD mic button is actively listening
        serviceScope.launch {
            LockScreenListeningBridge.inAppMicActive.collect { inAppActive ->
                pausedByInAppMic = inAppActive
                if (!isServiceActive) return@collect
                if (inAppActive) {
                    stopStandbyRecognitionOnly()
                    updateBridgeStatus(
                        BackgroundListenStatus.PAUSED_IN_APP_MIC,
                        "Yielded mic to active HUD"
                    )
                } else if (shouldListenNow()) {
                    scheduleStandbyRestart(650L)
                }
            }
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_TURN_OFF -> {
                serviceScope.launch {
                    runCatching {
                        preferences.updateSettings { it.copy(lockScreenListeningEnabled = false) }
                        repository.logAction("core/lockscreen_service", "Turned off Lock-Screen Mode from notification")
                    }
                    shutdownServiceCleanly()
                }
                return START_NOT_STICKY
            }

            ACTION_STOP -> {
                shutdownServiceCleanly()
                return START_NOT_STICKY
            }
        }

        // Android 14+ requires RECORD_AUDIO before promoting to FOREGROUND_SERVICE_TYPE_MICROPHONE
        val hasMicPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPerm) {
            Log.w(TAG, "RECORD_AUDIO permission missing; cannot start microphone foreground service.")
            shutdownServiceCleanly()
            return START_NOT_STICKY
        }

        val notification = buildStandbyNotification()
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to enter microphone foreground mode", e)
            shutdownServiceCleanly()
            return START_NOT_STICKY
        }

        isServiceActive = true
        updateRingingListenPolicy()
        conflictMonitor.start()
        conflictMonitor.refreshTelephonyRegistration()
        LockScreenListeningBridge.refreshSystemChecks(applicationContext)

        activeConflict = conflictMonitor.currentConflict()
        handlePhoneCallStateChange(conflictMonitor.currentCallState())
        if (activeConflict != AudioConflictReason.NONE) {
            handleAudioConflictChange(activeConflict)
        } else if (!isIncomingCallRinging) {
            updateBridgeStatus(
                BackgroundListenStatus.STANDBY,
                "Listening for '${currentSettings.wakeWord}'"
            )
            scheduleStandbyRestart(300L)
        }

        return START_STICKY
    }

    override fun onBind(intent: Intent?): IBinder? = null

    private fun shouldListenNow(): Boolean {
        return isServiceActive &&
            !isProcessingOrSpeaking &&
            !pausedByInAppMic &&
            activeConflict == AudioConflictReason.NONE
    }

    private fun updateRingingListenPolicy() {
        val canVoiceAnswer = currentSettings.voiceCallAnswerEnabled &&
            CallAnswerController.hasAnswerPhoneCallsPermission(applicationContext)
        conflictMonitor.setAllowListeningWhileRinging(canVoiceAnswer)
    }

    private fun handlePhoneCallStateChange(callState: PhoneCallState) {
        if (!isServiceActive) return
        when (callState) {
            PhoneCallState.RINGING -> {
                val canVoiceAnswer = currentSettings.voiceCallAnswerEnabled &&
                    CallAnswerController.hasAnswerPhoneCallsPermission(applicationContext)
                isIncomingCallRinging = canVoiceAnswer
                LockScreenListeningBridge.updateState { it.copy(isPhoneRinging = true) }

                if (canVoiceAnswer) {
                    // Immediately stop any active TTS and listen directly for "ফোনটা রিসিভ কর" / "Answer the call"
                    commandJob?.cancel()
                    voiceEngine.stopSpeaking()
                    isProcessingOrSpeaking = false
                    waitingForFollowUpCommand = false
                    updateBridgeStatus(
                        BackgroundListenStatus.RINGING_AWAITING_ANSWER,
                        "Incoming Call — Say 'Answer Call' or 'ফোন ধরো'"
                    )
                    updateNotification("Incoming call — say 'Answer the call' or 'ফোন ধরো'")
                    if (activeConflict == AudioConflictReason.NONE) {
                        scheduleStandbyRestart(150L)
                    }
                }
            }

            PhoneCallState.OFFHOOK -> {
                // CRITICAL MIC SAFETY: The instant the call is answered/active, stop mic immediately
                isIncomingCallRinging = false
                activeConflict = AudioConflictReason.PHONE_CALL
                commandJob?.cancel()
                stopStandbyRecognitionOnly()
                voiceEngine.stopSpeaking()
                releaseCommandWakeLock()
                LockScreenListeningBridge.updateState { it.copy(isPhoneRinging = false) }
                updateBridgeStatus(
                    BackgroundListenStatus.PAUSED_CALL,
                    "Auto-Paused: Call Active (OFFHOOK)"
                )
                updateNotification("Call active — microphone paused until call ends")
            }

            PhoneCallState.IDLE -> {
                val wasRinging = isIncomingCallRinging
                isIncomingCallRinging = false
                LockScreenListeningBridge.updateState { it.copy(isPhoneRinging = false) }
                if (wasRinging && activeConflict == AudioConflictReason.NONE && !isProcessingOrSpeaking) {
                    updateBridgeStatus(
                        BackgroundListenStatus.STANDBY,
                        "Listening for '${currentSettings.wakeWord}'"
                    )
                    updateNotification()
                    scheduleStandbyRestart(800L)
                }
            }
        }
    }

    private fun handleAudioConflictChange(reason: AudioConflictReason) {
        activeConflict = reason
        if (!isServiceActive) return

        when (reason) {
            AudioConflictReason.PHONE_CALL -> {
                isIncomingCallRinging = false
                commandJob?.cancel()
                stopStandbyRecognitionOnly()
                voiceEngine.stopSpeaking()
                releaseCommandWakeLock()
                updateBridgeStatus(
                    BackgroundListenStatus.PAUSED_CALL,
                    "Auto-Paused: Phone Call Active"
                )
                updateNotification("Paused during phone call — will resume automatically")
            }

            AudioConflictReason.OTHER_APP_MIC_OR_AUDIO -> {
                stopStandbyRecognitionOnly()
                updateBridgeStatus(
                    BackgroundListenStatus.PAUSED_OTHER_MIC_APP,
                    "Auto-Paused: Another App Using Mic"
                )
                updateNotification("Paused while another app uses mic — will resume automatically")
            }

            AudioConflictReason.NONE -> {
                if (isIncomingCallRinging) {
                    updateBridgeStatus(
                        BackgroundListenStatus.RINGING_AWAITING_ANSWER,
                        "Incoming Call — Say 'Answer Call' or 'ফোন ধরো'"
                    )
                    updateNotification("Incoming call — say 'Answer the call' or 'ফোন ধরো'")
                    scheduleStandbyRestart(200L)
                } else {
                    updateBridgeStatus(
                        BackgroundListenStatus.STANDBY,
                        "Listening for '${currentSettings.wakeWord}'"
                    )
                    updateNotification()
                    // Smoothly resume standby wake listening after call/recording finishes
                    scheduleStandbyRestart(950L)
                }
            }
        }
    }

    private fun scheduleStandbyRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRecognizerRunnable)
        if (!isServiceActive) return
        mainHandler.postDelayed(restartRecognizerRunnable, delayMs)
    }

    private fun startStandbyRecognition() {
        if (!shouldListenNow()) return
        if (!SpeechRecognizer.isRecognitionAvailable(applicationContext)) {
            updateBridgeStatus(
                BackgroundListenStatus.PAUSED_OTHER_MIC_APP,
                "Speech recognizer service unavailable"
            )
            return
        }

        mainHandler.post {
            if (!shouldListenNow()) return@post
            stopStandbyRecognitionOnly()
            try {
                speechRecognizer = SpeechRecognizer.createSpeechRecognizer(applicationContext).apply {
                    setRecognitionListener(object : RecognitionListener {
                        override fun onReadyForSpeech(params: Bundle?) {
                            conflictMonitor.setJarvisOwnMicActive(true)
                            if (isIncomingCallRinging) {
                                updateBridgeStatus(
                                    BackgroundListenStatus.RINGING_AWAITING_ANSWER,
                                    "Incoming Call — Say 'Answer Call' or 'ফোন ধরো'"
                                )
                            } else {
                                updateBridgeStatus(
                                    BackgroundListenStatus.STANDBY,
                                    if (waitingForFollowUpCommand) {
                                        "Wake word heard — listening for command..."
                                    } else {
                                        "Listening for '${currentSettings.wakeWord}'"
                                    }
                                )
                            }
                        }

                        override fun onBeginningOfSpeech() = Unit
                        override fun onRmsChanged(rmsdB: Float) = Unit
                        override fun onBufferReceived(buffer: ByteArray?) = Unit
                        override fun onEndOfSpeech() {
                            conflictMonitor.setJarvisOwnMicActive(false)
                        }

                        override fun onError(error: Int) {
                            conflictMonitor.setJarvisOwnMicActive(false)
                            if (!shouldListenNow()) return

                            val isMicBusyError = error == SpeechRecognizer.ERROR_AUDIO ||
                                error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY
                            if (isMicBusyError) {
                                // Yield briefly in case another app just opened the microphone
                                scheduleStandbyRestart(2_200L)
                            } else {
                                // Lightweight battery-friendly backoff on silence/timeout
                                val backoff = if (waitingForFollowUpCommand) 500L else 1_100L
                                waitingForFollowUpCommand = false
                                scheduleStandbyRestart(backoff)
                            }
                        }

                        override fun onResults(results: Bundle?) {
                            conflictMonitor.setJarvisOwnMicActive(false)
                            val spoken = results
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                                .orEmpty()

                            if (spoken.isBlank()) {
                                waitingForFollowUpCommand = false
                                scheduleStandbyRestart(900L)
                                return
                            }

                            handleRecognizedSpeech(spoken)
                        }

                        override fun onPartialResults(partialResults: Bundle?) = Unit
                        override fun onEvent(eventType: Int, params: Bundle?) = Unit
                    })
                }

                val localeTag = when (currentSettings.languageMode) {
                    "BN" -> "bn-BD"
                    "EN" -> "en-US"
                    else -> Locale.getDefault().toLanguageTag()
                }
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                }
                speechRecognizer?.startListening(intent)
            } catch (e: Exception) {
                conflictMonitor.setJarvisOwnMicActive(false)
                Log.w(TAG, "Standby recognizer start failed, retrying softly", e)
                scheduleStandbyRestart(2_500L)
            }
        }
    }

    private fun stopStandbyRecognitionOnly() {
        mainHandler.removeCallbacks(restartRecognizerRunnable)
        conflictMonitor.setJarvisOwnMicActive(false)
        mainHandler.post {
            runCatching {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
                speechRecognizer?.destroy()
            }
            speechRecognizer = null
        }
    }

    private fun handleRecognizedSpeech(spoken: String) {
        // Priority 1: While an incoming call is ringing, directly accept Bangla/English call-answer commands
        if (isIncomingCallRinging || CallAnswerController.isCurrentlyRinging(applicationContext)) {
            if (currentSettings.voiceCallAnswerEnabled && CallAnswerCommandMatcher.isAnswerCallCommand(spoken)) {
                answerRingingCallImmediately(spoken)
                return
            }
            if (isIncomingCallRinging) {
                // Keep listening quickly during ringing until answered or call ends
                scheduleStandbyRestart(350L)
                return
            }
        }

        if (waitingForFollowUpCommand) {
            waitingForFollowUpCommand = false
            processBackgroundCommand(spoken)
            return
        }

        val wakePhrase = currentSettings.wakeWord.trim().lowercase(Locale.ROOT)
        val lower = spoken.lowercase(Locale.ROOT)
        val matchedWake = lower.contains(wakePhrase) ||
            lower.contains("jarvis") ||
            spoken.contains("জার্ভিস") ||
            spoken.contains("জারভিস")

        if (!matchedWake) {
            scheduleStandbyRestart(750L)
            return
        }

        // Wake word detected! Strip wake phrase to see if a full command followed immediately
        val stripped = spoken
            .replace(Regex(Regex.escape(currentSettings.wakeWord), RegexOption.IGNORE_CASE), "")
            .replace(Regex("hey\\s+jarvis|jarvis|জার্ভিস|জারভিস", RegexOption.IGNORE_CASE), "")
            .trim(' ', ',', '.', '?', '!')

        LockScreenListeningBridge.updateState { it.copy(lastDetectedPhrase = spoken) }

        if (stripped.length >= 2) {
            processBackgroundCommand(stripped)
        } else {
            // Short wake acknowledgement ("Yes Sir, listening") then listen for the actual command
            serviceScope.launch {
                isProcessingOrSpeaking = true
                stopStandbyRecognitionOnly()
                acquireCommandWakeLock()
                try {
                    val useBn = spoken.any { it in '\u0980'..'\u09FF' } || currentSettings.languageMode == "BN"
                    val prompt = if (useBn) "জি স্যার, বলুন।" else "Yes Sir, I am listening."
                    speakAndAwaitCompletion(prompt)
                    waitingForFollowUpCommand = true
                } finally {
                    releaseCommandWakeLock()
                    isProcessingOrSpeaking = false
                    if (shouldListenNow()) scheduleStandbyRestart(250L)
                }
            }
        }
    }

    private fun answerRingingCallImmediately(spokenTrigger: String) {
        // CRITICAL MIC SAFETY: Release JARVIS mic and TTS BEFORE answering so zero audio conflict occurs
        isIncomingCallRinging = false
        waitingForFollowUpCommand = false
        isProcessingOrSpeaking = false
        activeConflict = AudioConflictReason.PHONE_CALL
        stopStandbyRecognitionOnly()
        voiceEngine.stopSpeaking()
        releaseCommandWakeLock()

        val result = CallAnswerController.answerIncomingCall(
            context = applicationContext,
            enableSpeakerphone = currentSettings.autoSpeakerphoneOnVoiceAnswer
        )

        LockScreenListeningBridge.updateState {
            it.copy(
                isPhoneRinging = false,
                lastDetectedPhrase = spokenTrigger,
                status = BackgroundListenStatus.PAUSED_CALL,
                statusMessage = if (result.success) {
                    "Call Answered by Voice — Mic Paused Until Call Ends"
                } else {
                    result.messageEn
                }
            )
        }
        updateNotification(
            if (result.success) "Call answered — JARVIS mic paused until call ends"
            else "Paused during phone call"
        )

        serviceScope.launch {
            runCatching {
                repository.logAction(
                    "core/call_answer",
                    if (result.success) {
                        "Voice-answered incoming call ('$spokenTrigger', speakerphone=${currentSettings.autoSpeakerphoneOnVoiceAnswer})"
                    } else {
                        "Voice call answer attempt failed: ${result.messageEn}"
                    }
                )
            }
        }
    }

    private fun processBackgroundCommand(commandText: String) {
        commandJob?.cancel()
        commandJob = serviceScope.launch {
            isProcessingOrSpeaking = true
            stopStandbyRecognitionOnly()
            acquireCommandWakeLock()

            val locked = LockScreenSecurityGuard.isDeviceLocked(applicationContext)
            LockScreenListeningBridge.updateState {
                it.copy(
                    isDeviceLocked = locked,
                    status = BackgroundListenStatus.PROCESSING_COMMAND,
                    statusMessage = "Processing: $commandText"
                )
            }
            updateNotification("Processing command...")

            try {
                val useBangla = commandText.any { it in '\u0980'..'\u09FF' } || currentSettings.languageMode == "BN"
                val routines = repository.getEnabledRoutinesOnce()
                val plugins = repository.getEnabledPluginsOnce()
                val parsed = CommandRouter.route(commandText, routines, plugins)

                // Enforce Lock-Screen Security Policy when phone is locked
                val policy = LockScreenSecurityGuard.evaluate(parsed, commandText, isDeviceLocked = locked)
                if (!policy.allowed) {
                    val reply = if (useBangla) policy.blockedMessageBn else policy.blockedMessageEn
                    repository.addMessage(MessageRole.USER, commandText, InteractionMode.HUD)
                    repository.addMessage(MessageRole.JARVIS, reply, InteractionMode.HUD)
                    repository.logAction("core/lockscreen_security", "Blocked sensitive command while device locked")
                    speakAndAwaitCompletion(reply)
                    return@launch
                }

                // Instant zero-latency local Time/Date answer when asked
                val localTimeReply = LockScreenSecurityGuard.tryAnswerTimeOrDateLocally(commandText, useBangla)
                if (localTimeReply != null) {
                    repository.addMessage(MessageRole.USER, commandText, InteractionMode.HUD)
                    repository.addMessage(MessageRole.JARVIS, localTimeReply, InteractionMode.HUD)
                    speakAndAwaitCompletion(localTimeReply)
                    return@launch
                }

                // Handle safe commands (Weather, Flights, General Grounded Q&A) or unlocked device actions
                val replyText: String = when (parsed) {
                    is ParsedCommand.WeatherLookup -> {
                        val city = parsed.city ?: currentSettings.userCity
                        val prompt = if (useBangla) {
                            "Use Google Search to give a concise 2-sentence live weather report for $city in Bengali (বাংলা)."
                        } else {
                            "Use Google Search to give a concise 2-sentence live weather report for $city in English, addressing the user as Sir."
                        }
                        aiEngine.generateQuickGroundedReport(prompt, currentSettings).text
                    }

                    is ParsedCommand.FlightLookup -> {
                        aiEngine.generateQuickGroundedReport(
                            "Use Google Search to provide a concise 2-sentence flight status/info summary for: ${parsed.query}",
                            currentSettings
                        ).text
                    }

                    is ParsedCommand.ToggleFlashlight -> {
                        deviceActions.setFlashlight(parsed.enable).message
                    }

                    is ParsedCommand.OpenApp -> {
                        deviceActions.openAppByQuery(parsed.appQuery).message
                    }

                    is ParsedCommand.SetVolume -> {
                        val fb = mediaController.setVolumePercent(parsed.percent)
                        if (useBangla) fb.labelBn else fb.labelEn
                    }

                    is ParsedCommand.MediaPlaybackControl -> {
                        when (parsed.action) {
                            MediaControlAction.VOLUME_UP,
                            MediaControlAction.VOLUME_DOWN,
                            MediaControlAction.VOLUME_MUTE,
                            MediaControlAction.VOLUME_UNMUTE -> {
                                val fb = mediaController.adjustVolumeControl(parsed.action)
                                if (useBangla) fb.labelBn else fb.labelEn
                            }
                            else -> {
                                val res = mediaController.dispatchTransportControl(parsed.action)
                                if (useBangla) res.messageBn else res.messageEn
                            }
                        }
                    }

                    is ParsedCommand.PlayStreamingMedia -> {
                        val res = mediaController.playOnStreamingApp(parsed.query, parsed.provider)
                        if (useBangla) res.messageBn else res.messageEn
                    }

                    else -> {
                        val prompt = if (useBangla) {
                            "Reply concisely in 2-3 spoken sentences in Bengali (বাংলা) as Mark-LVII (JARVIS): $commandText"
                        } else {
                            "Reply concisely in 2-3 spoken sentences in English as Mark-LVII (JARVIS), addressing the user as Sir: $commandText"
                        }
                        aiEngine.generateQuickGroundedReport(prompt, currentSettings).text
                    }
                }

                repository.addMessage(MessageRole.USER, commandText, InteractionMode.HUD)
                repository.addMessage(MessageRole.JARVIS, replyText, InteractionMode.HUD)
                repository.logAction(
                    "core/lockscreen_service",
                    if (locked) "Answered lock-screen voice command" else "Answered background voice command"
                )
                speakAndAwaitCompletion(replyText)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Background command processing failed", e)
                val fallback = if (commandText.any { it in '\u0980'..'\u09FF' }) {
                    "স্যার, নেটওয়ার্ক সমস্যার কারণে উত্তর দিতে পারিনি। অনুগ্রহ করে আবার চেষ্টা করুন।"
                } else {
                    "I encountered a connection issue while processing that, Sir. Please try again."
                }
                speakAndAwaitCompletion(fallback)
            } finally {
                // Immediately release PARTIAL_WAKE_LOCK as soon as reply finishes to preserve battery
                releaseCommandWakeLock()
                isProcessingOrSpeaking = false
                if (isServiceActive && activeConflict == AudioConflictReason.NONE) {
                    updateBridgeStatus(
                        BackgroundListenStatus.STANDBY,
                        "Listening for '${currentSettings.wakeWord}'"
                    )
                    updateNotification()
                    scheduleStandbyRestart(650L)
                }
            }
        }
    }

    private suspend fun speakAndAwaitCompletion(text: String) {
        if (activeConflict == AudioConflictReason.PHONE_CALL) return

        updateBridgeStatus(BackgroundListenStatus.SPEAKING_REPLY, "Speaking reply aloud...")
        updateNotification("Speaking reply...")
        conflictMonitor.requestSpeechAudioFocus()
        try {
            voiceEngine.speak(text, forceSpeak = true)
            // Wait briefly for TTS/ElevenLabs to enter SPEAKING state
            withTimeoutOrNull(4_500L) {
                voiceEngine.voiceState.first { it == VoiceState.SPEAKING }
            }
            // Wait until playback finishes (bounded by safety timeout)
            withTimeoutOrNull(30_000L) {
                voiceEngine.voiceState.first { it != VoiceState.SPEAKING }
            }
        } finally {
            conflictMonitor.abandonSpeechAudioFocus()
        }
    }

    private fun acquireCommandWakeLock() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            if (commandWakeLock == null) {
                commandWakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, WAKE_LOCK_TAG).apply {
                    setReferenceCounted(false)
                }
            }
            if (commandWakeLock?.isHeld != true) {
                commandWakeLock?.acquire(WAKE_LOCK_SAFETY_TIMEOUT_MS)
            }
        }.onFailure { err ->
            Log.w(TAG, "PARTIAL_WAKE_LOCK acquire failed: ${err.message}")
        }
    }

    private fun releaseCommandWakeLock() {
        runCatching {
            if (commandWakeLock?.isHeld == true) {
                commandWakeLock?.release()
            }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "JARVIS Lock-Screen Standby",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Low-priority standby indicator while JARVIS listens for your wake word."
                setShowBadge(false)
                enableLights(false)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildStandbyNotification(subTextOverride: String? = null): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openAppPending = PendingIntent.getActivity(
            this,
            0,
            openAppIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val turnOffIntent = Intent(this, JarvisListeningService::class.java).apply {
            action = ACTION_TURN_OFF
        }
        val turnOffPending = PendingIntent.getService(
            this,
            1,
            turnOffIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val wakeLabel = currentSettings.wakeWord.ifBlank { "Hey Jarvis" }
        val title = "JARVIS Standby: Listening for '$wakeLabel'"
        val contentText = subTextOverride ?: "Screen-off wake listening active • Auto-pauses on calls"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(contentText)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setOngoing(true)
            .setSilent(true)
            .setContentIntent(openAppPending)
            .addAction(
                android.R.drawable.ic_lock_power_off,
                "Turn Off",
                turnOffPending
            )
            .build()
    }

    private fun updateNotification(subTextOverride: String? = null) {
        if (!isServiceActive) return
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIFICATION_ID, buildStandbyNotification(subTextOverride))
        }
    }

    private fun updateBridgeStatus(status: BackgroundListenStatus, message: String) {
        LockScreenListeningBridge.updateState {
            it.copy(
                isServiceRunning = isServiceActive,
                status = status,
                statusMessage = message,
                isDeviceLocked = LockScreenSecurityGuard.isDeviceLocked(applicationContext)
            )
        }
    }

    private fun shutdownServiceCleanly() {
        isServiceActive = false
        commandJob?.cancel()
        stopStandbyRecognitionOnly()
        conflictMonitor.stop()
        voiceEngine.stopSpeaking()
        releaseCommandWakeLock()
        LockScreenListeningBridge.updateState {
            it.copy(
                isServiceRunning = false,
                status = BackgroundListenStatus.OFF,
                statusMessage = "Lock-Screen Mode OFF"
            )
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        isServiceActive = false
        commandJob?.cancel()
        stopStandbyRecognitionOnly()
        conflictMonitor.stop()
        mediaController.release()
        voiceEngine.release()
        releaseCommandWakeLock()
        serviceScope.cancel()
        LockScreenListeningBridge.updateState {
            it.copy(
                isServiceRunning = false,
                status = BackgroundListenStatus.OFF,
                statusMessage = "Lock-Screen Mode OFF"
            )
        }
        super.onDestroy()
    }
}
