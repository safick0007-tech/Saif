package com.example.core.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.AudioManager
import android.media.MediaPlayer
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.core.ai.FirebaseSafeGuard
import com.example.data.AssistantSettings
import com.example.data.PermanentKeyStore
import com.example.ui.theme.JarvisThemeModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.FileInputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs
import kotlin.math.sin

private const val TAG = "VoiceEngine"

enum class VoiceState { IDLE, LISTENING, WAKE_STANDBY, SPEAKING }
enum class VisemeShape { CLOSED, AH, EE, OH, WIDE }

class VoiceEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onCommandRecognized: (String) -> Unit,
    private val onWakeWordTriggered: () -> Unit,
    private val onVoiceError: (String) -> Unit
) {
    private val mainHandler = Handler(Looper.getMainLooper())
    private val geminiTtsClient = GeminiStudioTtsClient()
    private val audioFxController = JarvisAudioFxController()

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var mediaPlayer: MediaPlayer? = null
    private var activeTempAudioFile: File? = null

    private var currentSettings = AssistantSettings()
    private var handsFreeActive = false
    private var pilotContinuousMode = false
    private var pilotPausedForTask = false
    private var pilotRearmRunnable: Runnable? = null
    private var waitingForWakeCommand = false
    private var retriedOfflineThisTurn = false
    private var speakJob: Job? = null
    private var visemeJob: Job? = null
    private var mutedBeepStreams = mutableListOf<Int>()
    private var beepRestoreRunnable: Runnable? = null

    private val pendingSynthUtterances = ConcurrentHashMap<String, CompletableDeferred<Boolean>>()

    private val _voiceState = MutableStateFlow(VoiceState.IDLE)
    val voiceState: StateFlow<VoiceState> = _voiceState.asStateFlow()

    private val _audioLevel = MutableStateFlow(0f)
    val audioLevel: StateFlow<Float> = _audioLevel.asStateFlow()

    private val _partialTranscript = MutableStateFlow("")
    val partialTranscript: StateFlow<String> = _partialTranscript.asStateFlow()

    private val _visemeLevel = MutableStateFlow(0f)
    val visemeLevel: StateFlow<Float> = _visemeLevel.asStateFlow()

    private val _visemeShape = MutableStateFlow(VisemeShape.CLOSED)
    val visemeShape: StateFlow<VisemeShape> = _visemeShape.asStateFlow()

    private val _ttsEngineStatus = MutableStateFlow("Native JARVIS Voice (0.85x Pitch • Ready)")
    val ttsEngineStatus: StateFlow<String> = _ttsEngineStatus.asStateFlow()

    private val _currentSpokenText = MutableStateFlow("")
    val currentSpokenText: StateFlow<String> = _currentSpokenText.asStateFlow()

    init {
        // Defer TTS service bind until after the initial Activity frame commits to SurfaceSyncGroup
        mainHandler.postDelayed({
            if (tts == null) initTts()
        }, 250L)
    }

    fun updateSettings(settings: AssistantSettings) {
        currentSettings = settings
        tts?.setPitch(settings.ttsPitch.coerceIn(0.5f, 2.0f))
        tts?.setSpeechRate(settings.ttsSpeed.coerceIn(0.5f, 2.0f))
        if (_voiceState.value != VoiceState.SPEAKING) {
            _ttsEngineStatus.value = buildIdleStatusSummary(settings)
        }
    }

    private fun buildIdleStatusSummary(settings: AssistantSettings): String {
        val fxTag = if (settings.cinematicFilterEnabled) "HUD FX ON" else "HUD FX OFF"
        val voiceName = JarvisThemeModel.resolveEffectiveGeminiVoice(settings)
        val personality = AssistantPersonality.fromId(settings.assistantPersonality).displayName
        val resolvedKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(
            settings.geminiApiKey.trim().ifBlank { PermanentKeyStore.getGeminiApiKey(context) }
        )
        return when {
            settings.ttsProvider == "ANDROID_NATIVE" ->
                "Android TTS (${String.format(Locale.US, "%.2fx", settings.ttsPitch)}) • $fxTag"
            resolvedKey.isNotBlank() ->
                "Gemini Studio Voice • $voiceName ($personality) • $fxTag"
            settings.androidTtsFallbackEnabled ->
                "Gemini Key Needed ($voiceName) • Android Fallback ON"
            else ->
                "Gemini Studio Voice ($voiceName) • Add Gemini Key in Control"
        }
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    tts?.setPitch(currentSettings.ttsPitch.coerceIn(0.5f, 2.0f))
                    tts?.setSpeechRate(currentSettings.ttsSpeed.coerceIn(0.5f, 2.0f))
                    tts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            if (utteranceId != null && pendingSynthUtterances.containsKey(utteranceId)) {
                                return
                            }
                            _voiceState.value = VoiceState.SPEAKING
                            startCadenceVisemePulse()
                        }

                        override fun onDone(utteranceId: String?) {
                            if (utteranceId != null) {
                                val deferred = pendingSynthUtterances.remove(utteranceId)
                                if (deferred != null) {
                                    deferred.complete(true)
                                    return
                                }
                            }
                            onSpeechCompleted()
                        }

                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            handleUtteranceError(utteranceId)
                        }

                        override fun onError(utteranceId: String?, errorCode: Int) {
                            handleUtteranceError(utteranceId)
                        }
                    })
                } else {
                    Log.w(TAG, "TextToSpeech init returned status $status")
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to initialize TextToSpeech", e)
        }
    }

    private fun handleUtteranceError(utteranceId: String?) {
        if (utteranceId != null) {
            val deferred = pendingSynthUtterances.remove(utteranceId)
            if (deferred != null) {
                deferred.complete(false)
                return
            }
        }
        stopVisemePulse()
        _voiceState.value = if (handsFreeActive) VoiceState.WAKE_STANDBY else VoiceState.IDLE
        if (pilotContinuousMode && !pilotPausedForTask) {
            schedulePilotRearm(180L)
        }
    }

    private fun onSpeechCompleted() {
        stopVisemePulse()
        _voiceState.value = VoiceState.IDLE
        if (pilotContinuousMode && !pilotPausedForTask) {
            schedulePilotRearm(140L)
        }
    }

    fun startOneShotListening(silentMode: Boolean = true) {
        stopSpeaking()
        waitingForWakeCommand = false
        mainHandler.post {
            startRecognitionInternal(forWakeWord = false, silentMode = silentMode)
        }
    }

    /**
     * Enables/disables invisible ultra-fast continuous listening for Stealth Hands-Free Pilot Mode.
     * Automatically re-arms silently after timeouts or command execution with zero floating UI bar.
     */
    fun setPilotContinuousMode(enabled: Boolean) {
        pilotContinuousMode = enabled
        pilotPausedForTask = false
        cancelPilotRearm()
        if (enabled) {
            if (_voiceState.value != VoiceState.SPEAKING) {
                schedulePilotRearm(100L)
            }
        } else {
            stopListening()
        }
    }

    /**
     * Temporarily pauses the continuous Pilot microphone while an in-app multi-step task is running,
     * then resumes listening within 120ms as soon as the task completes.
     */
    fun setPilotTaskBusy(busy: Boolean) {
        pilotPausedForTask = busy
        if (busy) {
            cancelPilotRearm()
            stopRecognizerOnly()
        } else if (pilotContinuousMode && _voiceState.value != VoiceState.SPEAKING) {
            schedulePilotRearm(120L)
        }
    }

    fun triggerInstantPilotRearm(delayMs: Long = 140L) {
        if (pilotContinuousMode && !pilotPausedForTask && _voiceState.value != VoiceState.SPEAKING) {
            schedulePilotRearm(delayMs)
        }
    }

    private fun cancelPilotRearm() {
        pilotRearmRunnable?.let { mainHandler.removeCallbacks(it) }
        pilotRearmRunnable = null
    }

    private fun schedulePilotRearm(delayMs: Long) {
        cancelPilotRearm()
        if (!pilotContinuousMode || pilotPausedForTask) return
        val r = Runnable {
            pilotRearmRunnable = null
            if (pilotContinuousMode && !pilotPausedForTask &&
                _voiceState.value != VoiceState.SPEAKING &&
                _voiceState.value != VoiceState.LISTENING
            ) {
                startRecognitionInternal(forWakeWord = false, silentMode = true)
            }
        }
        pilotRearmRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun stopRecognizerOnly() {
        mainHandler.post {
            try {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
            } catch (e: Exception) {
                Log.w(TAG, "Error pausing SpeechRecognizer", e)
            }
            scheduleRestoreBeepStreams(delayMs = 200L)
            _audioLevel.value = 0f
            _partialTranscript.value = ""
            if (_voiceState.value == VoiceState.LISTENING || _voiceState.value == VoiceState.WAKE_STANDBY) {
                _voiceState.value = VoiceState.IDLE
            }
        }
    }

    fun setHandsFreeMode(enabled: Boolean) {
        // Legacy wake-word SpeechRecognizer loop disabled permanently; Live Soul handles hands-free silently.
        handsFreeActive = false
        stopListening()
    }

    fun stopListening() {
        handsFreeActive = false
        waitingForWakeCommand = false
        cancelPilotRearm()
        mainHandler.post {
            try {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping SpeechRecognizer", e)
            }
            scheduleRestoreBeepStreams(delayMs = 260L)
            _audioLevel.value = 0f
            _partialTranscript.value = ""
            if (_voiceState.value == VoiceState.LISTENING || _voiceState.value == VoiceState.WAKE_STANDBY) {
                _voiceState.value = VoiceState.IDLE
            }
        }
    }

    /**
     * Silences Android/Google SpeechRecognizer start AND end chimes completely (including MIUI/HyperOS)
     * using FLAG_REMOVE_SOUND_AND_VIBRATE, and always restores every stream cleanly.
     */
    private fun muteRecognizerBeepStreams(includeMusicChime: Boolean) {
        beepRestoreRunnable?.let { mainHandler.removeCallbacks(it) }
        beepRestoreRunnable = null
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val targets = buildList {
            add(AudioManager.STREAM_NOTIFICATION)
            add(AudioManager.STREAM_SYSTEM)
            if (includeMusicChime) add(AudioManager.STREAM_MUSIC)
        }
        for (stream in targets) {
            if (stream !in mutedBeepStreams) {
                val mutedNow = runCatching {
                    if (!am.isStreamMute(stream)) {
                        am.adjustStreamVolume(stream, AudioManager.ADJUST_MUTE, AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE)
                        true
                    } else false
                }.getOrDefault(false)
                if (mutedNow) mutedBeepStreams.add(stream)
            }
        }
    }

    private fun unmuteMusicStreamOnly() {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (mutedBeepStreams.remove(AudioManager.STREAM_MUSIC)) {
            runCatching {
                am.adjustStreamVolume(AudioManager.STREAM_MUSIC, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE)
            }
        }
    }

    private fun scheduleRestoreBeepStreams(delayMs: Long) {
        beepRestoreRunnable?.let { mainHandler.removeCallbacks(it) }
        val r = Runnable { restoreAllBeepStreamsNow() }
        beepRestoreRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun restoreAllBeepStreamsNow() {
        beepRestoreRunnable?.let { mainHandler.removeCallbacks(it) }
        beepRestoreRunnable = null
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val copy = mutedBeepStreams.toList()
        mutedBeepStreams.clear()
        for (stream in copy) {
            runCatching {
                am.adjustStreamVolume(stream, AudioManager.ADJUST_UNMUTE, AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE)
            }
        }
    }

    private fun checkNetworkCondition(): Pair<Boolean, Boolean> {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false to false
        val net = cm.activeNetwork ?: return true to true
        val caps = cm.getNetworkCapabilities(net) ?: return true to true
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) {
            return true to true
        }
        val upKbps = caps.linkUpstreamBandwidthKbps
        val downKbps = caps.linkDownstreamBandwidthKbps
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        val isSlow = if (isWifi) {
            (upKbps in 1..2_500) || (downKbps in 1..3_000)
        } else {
            upKbps <= 0 || upKbps < 5_000 || (downKbps in 1..5_000)
        }
        return false to isSlow
    }

    private fun startRecognitionInternal(
        forWakeWord: Boolean,
        silentMode: Boolean = true,
        preferOffline: Boolean = false
    ) {
        if (!preferOffline) {
            retriedOfflineThisTurn = false
        }
        val (isOffline, isSlowNet) = checkNetworkCondition()
        val useOfflineNow = preferOffline || isOffline

        val canOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)

        if (!SpeechRecognizer.isRecognitionAvailable(context) && !canOnDevice) {
            onVoiceError("Android Speech Recognition service is unavailable on this device.")
            _voiceState.value = VoiceState.IDLE
            handsFreeActive = false
            return
        }

        try {
            if (silentMode) {
                muteRecognizerBeepStreams(includeMusicChime = true)
            }
            _partialTranscript.value = ""
            speechRecognizer?.destroy()
            val createdRecognizer = if (useOfflineNow && canOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(context) }.getOrNull()
                    ?: SpeechRecognizer.createSpeechRecognizer(context)
            } else {
                SpeechRecognizer.createSpeechRecognizer(context)
            }
            speechRecognizer = createdRecognizer.apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        _voiceState.value = if (forWakeWord && !waitingForWakeCommand) {
                            VoiceState.WAKE_STANDBY
                        } else {
                            VoiceState.LISTENING
                        }
                        // Unmute music stream shortly after start beep window, while keeping system/notification muted
                        // until recognition completes so the stop-listening chime is ALSO 100% silent!
                        if (silentMode) {
                            mainHandler.postDelayed({ unmuteMusicStreamOnly() }, 240L)
                        }
                    }

                    override fun onBeginningOfSpeech() {
                        _voiceState.value = VoiceState.LISTENING
                    }

                    override fun onRmsChanged(rmsdB: Float) {
                        val normalized = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
                        _audioLevel.value = normalized
                    }

                    override fun onBufferReceived(buffer: ByteArray?) = Unit

                    override fun onEndOfSpeech() {
                        _audioLevel.value = 0f
                        if (silentMode) {
                            // Silence Google SpeechRecognizer's end-of-speech chime on MIUI/Pixel
                            muteRecognizerBeepStreams(includeMusicChime = true)
                            scheduleRestoreBeepStreams(delayMs = 420L)
                        }
                    }

                    override fun onError(error: Int) {
                        runCatching {
                            _audioLevel.value = 0f
                            if (silentMode) {
                                scheduleRestoreBeepStreams(delayMs = 360L)
                            }
                            val isNetworkOrServerErr = error == SpeechRecognizer.ERROR_NETWORK ||
                                error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                                error == SpeechRecognizer.ERROR_SERVER ||
                                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                    error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED)
                            val isBenign = error == SpeechRecognizer.ERROR_NO_MATCH ||
                                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT

                            // LOW-NETWORK PARTIAL TRANSCRIPT RESCUE: if weak internet dropped right after
                            // capturing the user's words in partialResults, deliver it instead of losing their voice!
                            val rescuedPartial = _partialTranscript.value.trim()
                            if (rescuedPartial.length >= 2 && (isNetworkOrServerErr || isBenign)) {
                                Log.i(TAG, "Rescued partial transcript on low-network error ($error): $rescuedPartial")
                                _partialTranscript.value = ""
                                handleTranscript(rescuedPartial, forWakeWord)
                                return@runCatching
                            }

                            // AUTOMATIC OFFLINE ON-DEVICE FALLBACK: on weak/dropped network, immediately
                            // retry with EXTRA_PREFER_OFFLINE / on-device recognizer so JARVIS still hears 100%!
                            if (isNetworkOrServerErr && !useOfflineNow && !retriedOfflineThisTurn) {
                                retriedOfflineThisTurn = true
                                Log.w(TAG, "SpeechRecognizer network error ($error) — auto-retrying offline on-device STT")
                                mainHandler.postDelayed(
                                    { startRecognitionInternal(forWakeWord, silentMode, preferOffline = true) },
                                    160L
                                )
                                return@runCatching
                            }

                            if (handsFreeActive) {
                                _voiceState.value = VoiceState.WAKE_STANDBY
                                mainHandler.postDelayed(
                                    { if (handsFreeActive && _voiceState.value != VoiceState.SPEAKING) startRecognitionInternal(true, true) },
                                    if (isBenign) 500L else 1400L
                                )
                            } else if (pilotContinuousMode && !pilotPausedForTask) {
                                _voiceState.value = VoiceState.IDLE
                                if (error == SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS) {
                                    pilotContinuousMode = false
                                    onVoiceError(mapSpeechError(error))
                                } else {
                                    val retryDelay = when {
                                        isBenign -> 150L
                                        error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 450L
                                        error == SpeechRecognizer.ERROR_CLIENT -> 220L
                                        else -> 650L
                                    }
                                    schedulePilotRearm(retryDelay)
                                }
                            } else {
                                _voiceState.value = VoiceState.IDLE
                                if (!isBenign && error != SpeechRecognizer.ERROR_CLIENT) {
                                    onVoiceError(mapSpeechError(error))
                                }
                            }
                        }.onFailure { t ->
                            Log.e(TAG, "SpeechRecognizer onError handler failed safely", t)
                            _voiceState.value = VoiceState.IDLE
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        runCatching {
                            _audioLevel.value = 0f
                            if (silentMode) {
                                scheduleRestoreBeepStreams(delayMs = 360L)
                            }
                            val spoken = results
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                ?.trim()
                                .orEmpty()
                                .ifBlank { _partialTranscript.value.trim() }
                            _partialTranscript.value = ""

                            if (spoken.isBlank()) {
                                if (handsFreeActive) {
                                    mainHandler.postDelayed({ startRecognitionInternal(true, true) }, 450L)
                                } else if (pilotContinuousMode && !pilotPausedForTask) {
                                    _voiceState.value = VoiceState.IDLE
                                    schedulePilotRearm(140L)
                                } else {
                                    _voiceState.value = VoiceState.IDLE
                                }
                                return
                            }

                            handleTranscript(spoken, forWakeWord)
                        }.onFailure { t ->
                            Log.e(TAG, "SpeechRecognizer onResults handler failed safely", t)
                            _voiceState.value = VoiceState.IDLE
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        runCatching {
                            val partial = partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                .orEmpty()
                            if (partial.isNotBlank()) {
                                _partialTranscript.value = partial
                            }
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }

            val localeTag = when (currentSettings.languageMode) {
                "BN" -> "bn-BD"
                "EN" -> "en-US"
                else -> "bn-BD"
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                if (useOfflineNow || isSlowNet) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, useOfflineNow)
                }
                if (pilotContinuousMode) {
                    // Ultra-fast end-of-speech detection so execution begins the moment user finishes speaking
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, if (isSlowNet) 900L else 550L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, if (isSlowNet) 650L else 400L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 200L)
                } else if (isSlowNet || useOfflineNow) {
                    // Generous silence buffer on slow networks so sentences are never cut off early
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_600L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_200L)
                }
            }
            speechRecognizer?.startListening(intent)
            // Absolute safety restore in case OEM recognizer never delivers a callback
            if (silentMode) {
                scheduleRestoreBeepStreams(delayMs = 12_000L)
            }
        } catch (e: Exception) {
            restoreAllBeepStreamsNow()
            Log.e(TAG, "SpeechRecognizer start failed", e)
            _voiceState.value = VoiceState.IDLE
            if (pilotContinuousMode && !pilotPausedForTask) {
                schedulePilotRearm(700L)
            } else {
                onVoiceError("Could not start microphone listener: ${e.localizedMessage ?: "Unknown error"}")
            }
        }
    }

    private fun handleTranscript(spoken: String, forWakeWord: Boolean) {
        if (!forWakeWord || waitingForWakeCommand) {
            waitingForWakeCommand = false
            _voiceState.value = if (handsFreeActive) VoiceState.WAKE_STANDBY else VoiceState.IDLE
            onCommandRecognized(spoken)
            if (pilotContinuousMode && !pilotPausedForTask) {
                // Re-arm quickly if command executed silently without starting TTS or a busy task
                schedulePilotRearm(260L)
            }
            return
        }

        val wakePhrase = currentSettings.wakeWord.trim().lowercase(Locale.ROOT)
        val lower = spoken.lowercase(Locale.ROOT)
        val matchedWake = lower.contains(wakePhrase) ||
            lower.contains("jarvis") ||
            spoken.contains("জারভিস")

        if (matchedWake) {
            onWakeWordTriggered()
            val stripped = spoken
                .replace(Regex(Regex.escape(currentSettings.wakeWord), RegexOption.IGNORE_CASE), "")
                .replace(Regex("hey\\s+jarvis|jarvis|জারভিস", RegexOption.IGNORE_CASE), "")
                .trim(' ', ',', '.', '?', '!')
            if (stripped.length >= 2) {
                onCommandRecognized(stripped)
            } else {
                waitingForWakeCommand = true
                speak(if (currentSettings.languageMode == "BN") "জি স্যার, বলুন।" else "Yes Sir, I am listening.")
            }
        } else if (handsFreeActive) {
            mainHandler.postDelayed({ startRecognitionInternal(true) }, 450L)
        }
    }

    /**
     * Speaks asynchronously using Gemini Studio Voice (powered by the user's saved Direct Gemini API Key),
     * playing the cached `.wav` file through Android `MediaPlayer` + real-time 3D lip-sync & Arc Reactor waveform.
     *
     * Strict Fallback Rule: Built-in Android Google TTS is OFF by default and is NEVER used silently when OFF;
     * if Gemini TTS returns an error while fallback is OFF, the exact HTTP error banner is displayed on the HUD.
     */
    fun speak(rawText: String, forceSpeak: Boolean = false) {
        if (!currentSettings.ttsEnabled && !forceSpeak) return
        val cleanText = rawText
            .replace(Regex("```[\\s\\S]*?```"), " Code block ready on screen. ")
            .replace(Regex("[#*_`>]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(650)
        if (cleanText.isBlank()) return

        _currentSpokenText.value = cleanText
        if (pilotContinuousMode) {
            // Pause continuous mic cleanly while speaking so JARVIS never hears its own TTS output
            cancelPilotRearm()
            stopRecognizerOnly()
        }
        if (tts == null) initTts()
        stopPlaybackResourcesOnly()
        val settingsSnapshot = currentSettings

        speakJob = scope.launch {
            try {
                val voiceName = JarvisThemeModel.resolveEffectiveGeminiVoice(settingsSnapshot)
                val useAndroidNativeOnly = settingsSnapshot.ttsProvider == "ANDROID_NATIVE"
                val allowNativeFallback = useAndroidNativeOnly || settingsSnapshot.androidTtsFallbackEnabled

                if (useAndroidNativeOnly) {
                    speakNativeAndroidTts(
                        cleanText = cleanText,
                        settings = settingsSnapshot,
                        fallbackReason = null
                    )
                    return@launch
                }

                val resolvedGeminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(
                    settingsSnapshot.geminiApiKey.trim()
                        .ifBlank { PermanentKeyStore.getGeminiApiKey(context) }
                )

                if (resolvedGeminiKey.isBlank()) {
                    val missingMsg = "Gemini Studio Voice ($voiceName) requires your Gemini API Key in Control → Direct Gemini AI."
                    _ttsEngineStatus.value = "Gemini API Key Required ($voiceName)"
                    if (allowNativeFallback) {
                        speakNativeAndroidTts(
                            cleanText = cleanText,
                            settings = settingsSnapshot,
                            fallbackReason = "Android TTS Fallback Active"
                        )
                    } else {
                        onVoiceError(missingMsg)
                        onSpeechCompleted()
                    }
                    return@launch
                }

                _ttsEngineStatus.value = "Gemini Studio Voice • $voiceName..."

                when (
                    val result = geminiTtsClient.synthesizeToWavFile(
                        context = context,
                        apiKey = resolvedGeminiKey,
                        settings = settingsSnapshot,
                        text = cleanText
                    )
                ) {
                    is GeminiTtsSynthesisResult.Success -> {
                        val envelope = if (result.isWav) {
                            withContext(Dispatchers.IO) {
                                audioFxController.extractWavAmplitudeEnvelope(result.audioFile, windowMs = 45)
                            }
                        } else null

                        val started = playAudioFileWithFx(
                            audioFile = result.audioFile,
                            settings = settingsSnapshot,
                            statusLabel = "Gemini Voice • ${result.voiceName}",
                            wavEnvelope = envelope,
                            onPlaybackFailed = { errDetail ->
                                scope.launch {
                                    if (allowNativeFallback) {
                                        speakNativeAndroidTts(
                                            cleanText = cleanText,
                                            settings = settingsSnapshot,
                                            fallbackReason = "Playback fallback — Android TTS active"
                                        )
                                    } else {
                                        val err = "Gemini Voice playback failed: $errDetail"
                                        _ttsEngineStatus.value = err
                                        onVoiceError(err)
                                        onSpeechCompleted()
                                    }
                                }
                            }
                        )
                        if (started) return@launch
                        if (allowNativeFallback) {
                            speakNativeAndroidTts(
                                cleanText = cleanText,
                                settings = settingsSnapshot,
                                fallbackReason = "MediaPlayer fallback — Android TTS active"
                            )
                        } else {
                            val err = "Gemini Studio Voice could not initialize MediaPlayer."
                            _ttsEngineStatus.value = err
                            onVoiceError(err)
                            onSpeechCompleted()
                        }
                    }

                    is GeminiTtsSynthesisResult.HttpError -> {
                        _ttsEngineStatus.value = result.reason
                        onVoiceError(result.reason)
                        if (allowNativeFallback) {
                            speakNativeAndroidTts(
                                cleanText = cleanText,
                                settings = settingsSnapshot,
                                fallbackReason = result.reason
                            )
                        } else {
                            onSpeechCompleted()
                        }
                    }

                    is GeminiTtsSynthesisResult.Failure -> {
                        _ttsEngineStatus.value = result.reason
                        onVoiceError(result.reason)
                        if (allowNativeFallback) {
                            speakNativeAndroidTts(
                                cleanText = cleanText,
                                settings = settingsSnapshot,
                                fallbackReason = result.reason
                            )
                        } else {
                            onSpeechCompleted()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (settingsSnapshot.androidTtsFallbackEnabled || settingsSnapshot.ttsProvider == "ANDROID_NATIVE") {
                    Log.w(TAG, "Speech pipeline recovered via direct native TTS fallback", e)
                    speakNativeDirect(cleanText, settingsSnapshot, "Recovered via Android TTS")
                } else {
                    val errText = "Gemini Voice error: ${e.localizedMessage ?: "Audio link interrupted"}"
                    _ttsEngineStatus.value = errText
                    onVoiceError(errText)
                    onSpeechCompleted()
                }
            }
        }
    }

    private suspend fun speakNativeAndroidTts(
        cleanText: String,
        settings: AssistantSettings,
        fallbackReason: String?
    ) {
        if (!ttsReady) {
            _ttsEngineStatus.value = "Initializing Android TTS engine..."
            initTts()
            delay(350L)
            if (!ttsReady) {
                _ttsEngineStatus.value = fallbackReason ?: "Android TTS engine unavailable"
                return
            }
        }

        val engineLabel = fallbackReason ?: String.format(
            Locale.US,
            "Native JARVIS Voice (%.2fx Pitch / %.2fx Rate)",
            settings.ttsPitch,
            settings.ttsSpeed
        )

        // When the Cinematic JARVIS Helmet HUD Filter is ON, synthesize native TTS to a WAV file
        // and play through MediaPlayer + Equalizer + PresetReverb + exact PCM amplitude lip-sync.
        if (settings.cinematicFilterEnabled) {
            val wavFile = synthesizeNativeToWav(cleanText, settings)
            if (wavFile != null && wavFile.exists() && wavFile.length() > 100L) {
                val activeVoice = JarvisThemeModel.resolveEffectiveGeminiVoice(settings)
                val isFemaleOrGirlfriend = settings.assistantPersonality.equals("GIRLFRIEND", ignoreCase = true) ||
                    GeminiStudioVoice.fromName(activeVoice)?.genderLabel.equals("Female", ignoreCase = true)
                val envelope = withContext(Dispatchers.IO) {
                    JarvisVoiceDsp.applyToWavFileInPlace(
                        wavFile = wavFile,
                        profile = if (isFemaleOrGirlfriend) VoiceDspProfile.GIRLFRIEND_SOFT_SWEET else VoiceDspProfile.JARVIS_DEEP_ECHO
                    )
                    audioFxController.extractWavAmplitudeEnvelope(wavFile, windowMs = 45)
                }
                val started = playAudioFileWithFx(
                    audioFile = wavFile,
                    settings = settings,
                    statusLabel = engineLabel,
                    wavEnvelope = envelope,
                    onPlaybackFailed = { _ ->
                        speakNativeDirect(cleanText, settings, engineLabel)
                    }
                )
                if (started) return
            }
        }

        speakNativeDirect(cleanText, settings, engineLabel)
    }

    private fun configureNativeTtsLanguageAndTone(cleanText: String, settings: AssistantSettings) {
        val containsBengali = cleanText.any { it in '\u0980'..'\u09FF' }
        val containsHindi = cleanText.any { it in '\u0900'..'\u097F' }
        val preferredLocale = when {
            containsHindi -> Locale.forLanguageTag("hi-IN")
            containsBengali -> Locale.forLanguageTag("bn-BD")
            settings.languageMode == "BN" -> Locale.forLanguageTag("bn-BD")
            else -> Locale.UK // Refined British JARVIS cadence
        }

        val langRes = tts?.setLanguage(preferredLocale)
        if (langRes == TextToSpeech.LANG_MISSING_DATA || langRes == TextToSpeech.LANG_NOT_SUPPORTED) {
            if (containsHindi) {
                val fallbackHi = tts?.setLanguage(Locale("hi", "IN"))
                if (fallbackHi == TextToSpeech.LANG_MISSING_DATA || fallbackHi == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.getDefault())
                }
            } else if (containsBengali || settings.languageMode == "BN") {
                val bnIn = tts?.setLanguage(Locale.forLanguageTag("bn-IN"))
                if (bnIn == TextToSpeech.LANG_MISSING_DATA || bnIn == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.getDefault())
                }
            } else {
                val usRes = tts?.setLanguage(Locale.US)
                if (usRes == TextToSpeech.LANG_MISSING_DATA || usRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                    tts?.setLanguage(Locale.getDefault())
                }
            }
        }

        val activeVoice = JarvisThemeModel.resolveEffectiveGeminiVoice(settings)
        val isFemaleOrGirlfriend = settings.assistantPersonality.equals("GIRLFRIEND", ignoreCase = true) ||
            GeminiStudioVoice.fromName(activeVoice)?.genderLabel.equals("Female", ignoreCase = true)
        if (isFemaleOrGirlfriend) {
            // Sweet, soft, enchanting & captivating female tone for native fallback
            tts?.setPitch(1.16f)
            tts?.setSpeechRate(0.96f)
        } else {
            // Deep, resonant, smooth JARVIS baritone pitch and calm speech rate
            tts?.setPitch(settings.ttsPitch.coerceIn(0.5f, 0.90f))
            tts?.setSpeechRate(settings.ttsSpeed.coerceIn(0.5f, 2.0f))
        }
    }

    private suspend fun synthesizeNativeToWav(
        cleanText: String,
        settings: AssistantSettings
    ): File? = withContext(Dispatchers.IO) {
        val wavFile = File(context.cacheDir, "jarvis_native_${System.currentTimeMillis()}.wav")
        val utteranceId = "synth_${UUID.randomUUID()}"
        val deferred = CompletableDeferred<Boolean>()
        pendingSynthUtterances[utteranceId] = deferred

        try {
            withContext(Dispatchers.Main) {
                configureNativeTtsLanguageAndTone(cleanText, settings)
                val res = tts?.synthesizeToFile(cleanText, Bundle(), wavFile, utteranceId)
                if (res != TextToSpeech.SUCCESS) {
                    pendingSynthUtterances.remove(utteranceId)?.complete(false)
                }
            }

            val ok = withTimeoutOrNull(4_500L) { deferred.await() } == true
            if (ok && wavFile.exists() && wavFile.length() > 100L) {
                wavFile
            } else {
                wavFile.delete()
                null
            }
        } catch (e: Exception) {
            Log.w(TAG, "Native TTS synthesizeToFile unavailable, using direct speak()", e)
            wavFile.delete()
            null
        } finally {
            pendingSynthUtterances.remove(utteranceId)
        }
    }

    private fun speakNativeDirect(
        cleanText: String,
        settings: AssistantSettings,
        statusLabel: String
    ) {
        if (!ttsReady) return
        mainHandler.post {
            runCatching {
                configureNativeTtsLanguageAndTone(cleanText, settings)
                _ttsEngineStatus.value = statusLabel
                tts?.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
            }.onFailure { err ->
                Log.e(TAG, "Direct native TTS speak failed", err)
                stopVisemePulse()
                _voiceState.value = VoiceState.IDLE
            }
        }
    }

    private suspend fun playAudioFileWithFx(
        audioFile: File,
        settings: AssistantSettings,
        statusLabel: String,
        wavEnvelope: Pair<FloatArray, Int>?,
        onPlaybackFailed: (String) -> Unit
    ): Boolean = withContext(Dispatchers.Main) {
        try {
            releaseMediaPlayerOnly()
            activeTempAudioFile = audioFile

            val player = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setVolume(1.0f, 1.0f)
                FileInputStream(audioFile).use { fis ->
                    setDataSource(fis.fd)
                }
                setOnPreparedListener { mp ->
                    if (mp !== mediaPlayer) {
                        runCatching { mp.release() }
                        return@setOnPreparedListener
                    }
                    try {
                        val isGirlfriendVoice = settings.assistantPersonality.equals("GIRLFRIEND", ignoreCase = true)
                        val useHelmetFx = settings.cinematicFilterEnabled && !isGirlfriendVoice
                        val fxApplied = runCatching {
                            audioFxController.applyHelmetHudEffects(
                                mediaPlayer = mp,
                                enabled = useHelmetFx
                            )
                        }.getOrDefault(false)
                        // Subtle formant-preserving pitch polish: deeper smooth baritone for JARVIS,
                        // delicate youthful 18–20yo sweetness for Girlfriend Mode.
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.M) {
                            runCatching {
                                val params = mp.playbackParams
                                if (isGirlfriendVoice) {
                                    params.pitch = 1.03f
                                    params.speed = 1.0f
                                } else if (useHelmetFx) {
                                    params.pitch = 0.94f
                                    params.speed = 0.98f
                                }
                                mp.playbackParams = params
                            }
                        }
                        val fxSuffix = when {
                            isGirlfriendVoice -> " • Soft Sweet Voice ❤️"
                            useHelmetFx && fxApplied -> " • Deep Smooth HUD Echo"
                            useHelmetFx -> " • Deep Smooth Echo"
                            else -> " • Direct Audio"
                        }

                        val sessionId = runCatching { mp.audioSessionId }.getOrDefault(0)
                        val vizAttached = if (sessionId > 0) {
                            runCatching {
                                audioFxController.attachRealtimeVisualizer(
                                    context = context,
                                    audioSessionId = sessionId
                                ) { amplitude, viseme ->
                                    if (mp === mediaPlayer && runCatching { mp.isPlaying }.getOrDefault(false)) {
                                        _audioLevel.value = amplitude
                                        _visemeLevel.value = amplitude
                                        _visemeShape.value = viseme
                                    }
                                }
                            }.getOrDefault(false)
                        } else false

                        if (mp !== mediaPlayer) return@setOnPreparedListener
                        // Start audio FIRST; begin holographic lip-sync ONLY once MediaPlayer.start() actually begins playing
                        mp.start()
                        _ttsEngineStatus.value = "$statusLabel$fxSuffix"
                        _voiceState.value = VoiceState.SPEAKING
                        startRealtimeSyncLoop(mp, wavEnvelope, vizAttached)
                    } catch (t: Throwable) {
                        Log.w(TAG, "MediaPlayer onPrepared failed safely", t)
                        stopVisemePulse()
                        audioFxController.release()
                        releaseMediaPlayerOnly()
                        onPlaybackFailed("MediaPlayer start error: ${t.localizedMessage ?: "stopped"}")
                    }
                }
                setOnCompletionListener { mp ->
                    if (mp !== mediaPlayer) return@setOnCompletionListener
                    runCatching {
                        stopVisemePulse()
                        audioFxController.release()
                        releaseMediaPlayerOnly()
                        onSpeechCompleted()
                    }
                }
                setOnErrorListener { mp, what, extra ->
                    Log.w(TAG, "MediaPlayer error ($what / $extra)")
                    if (mp === mediaPlayer) {
                        runCatching {
                            stopVisemePulse()
                            audioFxController.release()
                            releaseMediaPlayerOnly()
                            onPlaybackFailed("MediaPlayer error ($what / $extra)")
                        }
                    }
                    true
                }
                prepareAsync()
            }
            mediaPlayer = player
            true
        } catch (t: Throwable) {
            Log.w(TAG, "MediaPlayer setup failed", t)
            stopVisemePulse()
            audioFxController.release()
            releaseMediaPlayerOnly()
            false
        }
    }

    private fun startRealtimeSyncLoop(
        player: MediaPlayer,
        wavEnvelope: Pair<FloatArray, Int>?,
        visualizerAttached: Boolean
    ) {
        visemeJob?.cancel()
        visemeJob = scope.launch {
            var cadenceTick = 0f
            val shapes = listOf(
                VisemeShape.AH,
                VisemeShape.EE,
                VisemeShape.OH,
                VisemeShape.WIDE,
                VisemeShape.AH,
                VisemeShape.CLOSED
            )
            var idx = 0

            while (isActive) {
                val playing = runCatching { player.isPlaying }.getOrDefault(false)
                if (!playing && _voiceState.value != VoiceState.SPEAKING) break

                val vizRecentlyActive = visualizerAttached &&
                    (System.currentTimeMillis() - audioFxController.lastVisualizerCaptureMillis) < 280L

                if (!vizRecentlyActive) {
                    val posMs = runCatching { player.currentPosition }.getOrDefault(0)
                    val envelopeSamples = wavEnvelope?.first
                    val windowMs = wavEnvelope?.second ?: 45

                    if (envelopeSamples != null && envelopeSamples.isNotEmpty()) {
                        val slice = (posMs / windowMs).coerceIn(0, envelopeSamples.lastIndex)
                        val amp = envelopeSamples[slice]
                        val brightness = ((abs(sin(posMs * 0.008f)) * 0.65f) + 0.2f).coerceIn(0f, 1f)
                        _audioLevel.value = amp
                        _visemeLevel.value = amp
                        _visemeShape.value = audioFxController.amplitudeToViseme(amp, brightness)
                    } else if (playing) {
                        cadenceTick += 0.38f
                        val wave = (abs(sin(cadenceTick)) * 0.62f + abs(sin(cadenceTick * 2.15f)) * 0.38f)
                            .coerceIn(0.10f, 0.96f)
                        _audioLevel.value = wave
                        _visemeLevel.value = wave
                        _visemeShape.value = if (wave < 0.18f) VisemeShape.CLOSED else shapes[idx % shapes.size]
                        idx++
                    }
                }
                delay(45L)
            }
        }
    }

    private fun startCadenceVisemePulse() {
        visemeJob?.cancel()
        visemeJob = scope.launch {
            var tick = 0f
            val shapes = listOf(
                VisemeShape.AH,
                VisemeShape.EE,
                VisemeShape.OH,
                VisemeShape.WIDE,
                VisemeShape.AH,
                VisemeShape.CLOSED
            )
            var idx = 0
            while (isActive) {
                tick += 0.42f
                val wave = (abs(sin(tick)) * 0.65f + abs(sin(tick * 2.3f)) * 0.35f).coerceIn(0.12f, 1f)
                _visemeLevel.value = wave
                _audioLevel.value = wave
                _visemeShape.value = if (wave < 0.2f) VisemeShape.CLOSED else shapes[idx % shapes.size]
                idx++
                delay(75L)
            }
        }
    }

    private fun stopPlaybackResourcesOnly() {
        speakJob?.cancel()
        speakJob = null
        pendingSynthUtterances.values.forEach { it.complete(false) }
        pendingSynthUtterances.clear()
        runCatching { tts?.stop() }
        audioFxController.release()
        releaseMediaPlayerOnly()
        stopVisemePulse()
    }

    private fun releaseMediaPlayerOnly() {
        runCatching {
            mediaPlayer?.let { mp ->
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        }
        mediaPlayer = null
        runCatching { activeTempAudioFile?.delete() }
        activeTempAudioFile = null
    }

    fun stopSpeaking() {
        stopPlaybackResourcesOnly()
        if (_voiceState.value == VoiceState.SPEAKING) {
            _voiceState.value = if (handsFreeActive) VoiceState.WAKE_STANDBY else VoiceState.IDLE
        }
    }

    private fun stopVisemePulse() {
        visemeJob?.cancel()
        visemeJob = null
        _visemeLevel.value = 0f
        _audioLevel.value = 0f
        _visemeShape.value = VisemeShape.CLOSED
    }

    private fun mapSpeechError(code: Int): String = when (code) {
        SpeechRecognizer.ERROR_AUDIO -> "Audio recording error."
        SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> "Microphone permission is required."
        SpeechRecognizer.ERROR_NETWORK, SpeechRecognizer.ERROR_NETWORK_TIMEOUT -> "Network error during voice recognition."
        SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> "Speech recognizer is busy; please try again."
        SpeechRecognizer.ERROR_SERVER -> "Speech recognition server error."
        else -> "Voice input could not be understood."
    }

    fun release() {
        pilotContinuousMode = false
        pilotPausedForTask = false
        cancelPilotRearm()
        stopListening()
        restoreAllBeepStreamsNow()
        stopSpeaking()
        mainHandler.post {
            speechRecognizer?.destroy()
            speechRecognizer = null
        }
        tts?.shutdown()
        tts = null
    }
}
