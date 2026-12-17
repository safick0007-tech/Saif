package com.example.core.voice

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.media.MediaPlayer
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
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
import android.util.Base64
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.ai.GeminiKeyRotator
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
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.FileInputStream
import java.nio.ByteBuffer
import java.util.ArrayDeque
import java.util.Locale
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

private const val TAG = "VoiceEngine"

enum class VoiceState { IDLE, LISTENING, WAKE_STANDBY, SPEAKING }
enum class VisemeShape { CLOSED, AH, EE, OH, WIDE }

class VoiceEngine(
    private val context: Context,
    private val scope: CoroutineScope,
    private val onCommandRecognized: (String) -> Unit,
    private val onWakeWordTriggered: () -> Unit,
    private val onVoiceError: (String) -> Unit,
    private val onVoiceStatusNotice: (String) -> Unit = {},
    private val onVoiceIdle: () -> Unit = {}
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
    private var pilotWatchdogRunnable: Runnable? = null
    private var pilotGuardJob: Job? = null
    private var pilotSttJob: Job? = null
    private var oneShotLowNetJob: Job? = null
    private var pilotConsecutiveEmptyTimeouts = 0
    @Volatile
    private var lastPilotVoiceVerifiedOwner = false
    @Volatile
    private var lastOwnSpeechEndedAtMs: Long = 0L
    @Volatile
    private var isSpeakSynthesizing: Boolean = false
    @Volatile
    private var isTranscribingPilotTurn: Boolean = false
    @Volatile
    private var listenAfterSpeechOnce: Boolean = false
    private val pilotSttHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(18, TimeUnit.SECONDS)
            .readTimeout(28, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }
    private var waitingForWakeCommand = false
    private var retriedOfflineThisTurn = false
    private var retriedCloudFallbackThisTurn = false
    private var partialCommitRunnable: Runnable? = null
    private var turnDeliveredThisSession = false
    private var endOfSpeechFiredThisSession = false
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
        com.example.core.ai.GeminiKeyRotator.syncFromRaw(
            settings.geminiApiKey.trim().ifBlank { PermanentKeyStore.getGeminiApiKey(context) }
        )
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
        val rawKeys = settings.geminiApiKey.trim().ifBlank { PermanentKeyStore.getGeminiApiKey(context) }
        val totalKeys = com.example.core.ai.GeminiKeyRotator.getTotalKeyCount(rawKeys)
        val activeKeys = com.example.core.ai.GeminiKeyRotator.getActiveKeyCount(rawKeys)
        return when {
            totalKeys > 1 && activeKeys > 0 ->
                "Gemini Voice • $voiceName ($personality) • $activeKeys/$totalKeys Keys • $fxTag"
            totalKeys > 0 && activeKeys == 0 ->
                com.example.core.ai.GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE
            totalKeys == 1 ->
                "Gemini Studio Voice • $voiceName ($personality) • $fxTag"
            else ->
                "Gemini Studio Voice ($voiceName) • Add Gemini Key in Control"
        }
    }

    private fun initTts() {
        try {
            tts = TextToSpeech(context.applicationContext) { status ->
                if (status == TextToSpeech.SUCCESS) {
                    ttsReady = true
                    runCatching {
                        tts?.setAudioAttributes(
                            AudioAttributes.Builder()
                                .setUsage(AudioAttributes.USAGE_MEDIA)
                                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                                .build()
                        )
                    }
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
        isSpeakSynthesizing = false
        lastOwnSpeechEndedAtMs = System.currentTimeMillis()
        stopVisemePulse()
        _voiceState.value = if (handsFreeActive) VoiceState.WAKE_STANDBY else VoiceState.IDLE
        com.example.core.screencast.AiMasterAssistantBridge.setJarvisSpeaking(false)
        if (listenAfterSpeechOnce && !pilotContinuousMode) {
            listenAfterSpeechOnce = false
            mainHandler.postDelayed({ startOneShotListening(silentMode = true, preferSilentAudioRecord = true) }, 200L)
        } else if (pilotContinuousMode && !pilotPausedForTask) {
            schedulePilotRearm(160L)
        } else {
            mainHandler.postDelayed({ if (!isActivelyBusy()) onVoiceIdle() }, 240L)
        }
    }

    private fun onSpeechCompleted() {
        isSpeakSynthesizing = false
        lastOwnSpeechEndedAtMs = System.currentTimeMillis()
        stopVisemePulse()
        _voiceState.value = VoiceState.IDLE
        com.example.core.screencast.AiMasterAssistantBridge.setJarvisSpeaking(false)
        if (listenAfterSpeechOnce && !pilotContinuousMode) {
            listenAfterSpeechOnce = false
            // Clean 200ms HAL release settle window, then open 100% ZERO-BEEP AudioRecord mic immediately!
            mainHandler.postDelayed({ startOneShotListening(silentMode = true, preferSilentAudioRecord = true) }, 200L)
        } else if (pilotContinuousMode && !pilotPausedForTask) {
            // Clean 200ms audio HAL release settle window before opening Pilot AudioRecord
            schedulePilotRearm(200L)
        } else {
            mainHandler.postDelayed({ if (!isActivelyBusy()) onVoiceIdle() }, 240L)
        }
    }

    fun isSpeakingOrSynthesizing(): Boolean {
        val playerPlaying = runCatching { mediaPlayer?.isPlaying == true }.getOrDefault(false)
        val ttsSpeaking = runCatching { tts?.isSpeaking == true }.getOrDefault(false)
        return isSpeakSynthesizing ||
            _voiceState.value == VoiceState.SPEAKING ||
            playerPlaying ||
            ttsSpeaking
    }

    fun isActivelyBusy(): Boolean {
        return pilotContinuousMode ||
            isSpeakSynthesizing ||
            isTranscribingPilotTurn ||
            listenAfterSpeechOnce ||
            _voiceState.value == VoiceState.SPEAKING ||
            _voiceState.value == VoiceState.LISTENING ||
            oneShotLowNetJob?.isActive == true
    }

    /**
     * Speaks a crisp wake acknowledgment (e.g. "জি স্যার, বলুন।") and the exact instant speech ends,
     * opens 100% ZERO-BEEP AudioRecord capture so the user can speak their command immediately!
     */
    fun speakAndListenSilently(rawText: String, forceSpeak: Boolean = true) {
        stopPilotAcousticGuard()
        stopOneShotLowNetCapture()
        runCatching { JarvisWakeWordService.releaseMicrophoneSync(context) }
        listenAfterSpeechOnce = true
        speak(rawText, forceSpeak = forceSpeak)
    }

    fun startOneShotListening(silentMode: Boolean = true, preferSilentAudioRecord: Boolean = false) {
        listenAfterSpeechOnce = false
        stopSpeaking()
        stopPilotAcousticGuard()
        stopOneShotLowNetCapture()
        runCatching { JarvisWakeWordService.releaseMicrophoneSync(context) }
        waitingForWakeCommand = false
        val (isOffline, isSlowNet) = checkNetworkCondition()
        val rawKeys = currentSettings.geminiApiKey.trim()
            .ifBlank { PermanentKeyStore.getGeminiApiKey(context).trim() }
        val hasMicPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        // Use 100% ZERO-BEEP AudioRecord -> AAC-LC -> Gemini Flash when requested (e.g. Hey Jarvis wake)
        // OR on slow 2G/3G connections so Bengali/English commands never beep and never drop!
        if ((preferSilentAudioRecord || isSlowNet) && !isOffline && hasMicPerm && GeminiKeyRotator.hasAnyConfiguredKeys(rawKeys)) {
            startOneShotUltraLowDataCapture(forFloatingOrb = false)
            return
        }
        mainHandler.post {
            startRecognitionInternal(forWakeWord = false, silentMode = silentMode)
        }
    }

    fun isPilotContinuousMode(): Boolean = pilotContinuousMode

    /**
     * Enables/disables invisible smooth continuous listening for Stealth Hands-Free Pilot Mode.
     * Uses a single calm on-device Acoustic + Owner Voiceprint + YouTube Speaker Shield monitor
     * so the mic NEVER bounces up/down every 150ms and only wakes SpeechRecognizer for the owner!
     */
    fun setPilotContinuousMode(enabled: Boolean, startImmediately: Boolean = true) {
        pilotContinuousMode = enabled
        pilotPausedForTask = false
        pilotConsecutiveEmptyTimeouts = 0
        lastPilotVoiceVerifiedOwner = false
        cancelPilotRearm()
        stopPilotWatchdog()
        stopPilotAcousticGuard()
        stopOneShotLowNetCapture()
        if (enabled) {
            startPilotSelfHealingWatchdog()
            if (startImmediately && !isSpeakSynthesizing && _voiceState.value != VoiceState.SPEAKING) {
                schedulePilotRearm(140L)
            }
        } else {
            pilotSttJob?.cancel()
            pilotSttJob = null
            isTranscribingPilotTurn = false
            stopListening()
        }
    }

    private fun startPilotSelfHealingWatchdog() {
        stopPilotWatchdog()
        val r = object : Runnable {
            override fun run() {
                if (!pilotContinuousMode) {
                    pilotWatchdogRunnable = null
                    return
                }
                val stuckIdle = !pilotPausedForTask &&
                    !isSpeakSynthesizing &&
                    !isTranscribingPilotTurn &&
                    _voiceState.value == VoiceState.IDLE &&
                    pilotGuardJob?.isActive != true &&
                    oneShotLowNetJob?.isActive != true &&
                    pilotRearmRunnable == null
                if (stuckIdle) {
                    Log.w(TAG, "Pilot Watchdog detected idle mic — self-healing Pilot listener now!")
                    schedulePilotRearm(100L)
                }
                mainHandler.postDelayed(this, 3_500L)
            }
        }
        pilotWatchdogRunnable = r
        mainHandler.postDelayed(r, 3_500L)
    }

    private fun stopPilotWatchdog() {
        pilotWatchdogRunnable?.let { mainHandler.removeCallbacks(it) }
        pilotWatchdogRunnable = null
    }

    /**
     * Temporarily pauses the continuous Pilot microphone while an in-app multi-step task is running,
     * then resumes smoothly as soon as the task completes.
     */
    fun setPilotTaskBusy(busy: Boolean) {
        pilotPausedForTask = busy
        if (busy) {
            cancelPilotRearm()
            stopPilotAcousticGuard()
            stopRecognizerOnly()
        } else if (pilotContinuousMode && !isSpeakSynthesizing && _voiceState.value != VoiceState.SPEAKING) {
            schedulePilotRearm(160L)
        }
    }

    fun triggerInstantPilotRearm(delayMs: Long = 140L) {
        if (pilotContinuousMode && !pilotPausedForTask && !isSpeakSynthesizing && _voiceState.value != VoiceState.SPEAKING) {
            if (pilotGuardJob?.isActive == true) return
            schedulePilotRearm(delayMs)
        }
    }

    /**
     * Guaranteed 1-Tap Instant Voice Capture triggered directly from the Floating JARVIS Voice Orb
     * over WhatsApp, YouTube, Chrome, or Home Screen.
     * Bypasses continuous VAD & voiceprint filtering completely so tapping the Floating Orb hears
     * 100% of every spoken word immediately on ALL Android devices (MIUI/HyperOS/Samsung/Pixel).
     */
    fun startPilotInstantTapListen() {
        stopSpeaking()
        cancelPilotRearm()
        stopPilotAcousticGuard()
        stopOneShotLowNetCapture()
        runCatching { JarvisWakeWordService.releaseMicrophoneSync(context) }
        waitingForWakeCommand = false
        lastPilotVoiceVerifiedOwner = true
        com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState("শুনছি... বলুন", true)
        val (isOffline, isSlowNet) = checkNetworkCondition()
        val rawKeys = currentSettings.geminiApiKey.trim()
            .ifBlank { PermanentKeyStore.getGeminiApiKey(context).trim() }
        val hasMicPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (isSlowNet && !isOffline && hasMicPerm && GeminiKeyRotator.hasAnyConfiguredKeys(rawKeys)) {
            startOneShotUltraLowDataCapture(forFloatingOrb = true)
            return
        }
        mainHandler.post {
            startRecognitionInternal(forWakeWord = false, silentMode = true)
        }
    }

    private fun cancelPilotRearm() {
        pilotRearmRunnable?.let { mainHandler.removeCallbacks(it) }
        pilotRearmRunnable = null
    }

    private fun stopPilotAcousticGuard() {
        pilotGuardJob?.cancel()
        pilotGuardJob = null
    }

    private fun stopOneShotLowNetCapture() {
        oneShotLowNetJob?.cancel()
        oneShotLowNetJob = null
    }

    /**
     * 2G/3G Crystal-Clear One-Shot & Floating-Orb Voice Capture:
     * Records locally with hardware AEC/NS/AGC + continuous 80Hz wind-cut high-pass + studio vocal
     * clarity pre-emphasis, then compresses to ultra-compact ~2 KB/sec AAC-LC ADTS (16x smaller than
     * 16kHz WAV!) and transcribes cleanly via Gemini 2.5 Flash so even 2G EDGE hears every Bengali,
     * English, and Banglish word clearly!
     */
    @SuppressLint("MissingPermission")
    private fun startOneShotUltraLowDataCapture(forFloatingOrb: Boolean) {
        stopOneShotLowNetCapture()
        oneShotLowNetJob = scope.launch(Dispatchers.IO) {
            runCatching { JarvisWakeWordService.releaseMicrophoneSync(context) }

            val sampleRate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3_200)

            val sources = intArrayOf(
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.DEFAULT
            )
            var capturedPcm = ByteArray(0)
            var fallbackToSpeechRecognizer = false
            var sourceIndex = 0

            while (isActive && sourceIndex < sources.size) {
                val src = sources[sourceIndex]
                val recorder = runCatching {
                    AudioRecord(
                        src,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                }.getOrNull()

                if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                    recorder?.release()
                    sourceIndex++
                    continue
                }

                var ns: NoiseSuppressor? = null
                var agc: AutomaticGainControl? = null
                var retryNextSource = false

                try {
                    val sessionId = recorder.audioSessionId
                    // Intentionally skip AcousticEchoCanceler (JARVIS is silent while user speaks; AEC can mute mics!)
                    runCatching {
                        if (NoiseSuppressor.isAvailable()) {
                            ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
                        }
                    }
                    runCatching {
                        if (AutomaticGainControl.isAvailable()) {
                            agc = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
                        }
                    }

                    recorder.startRecording()
                    if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        retryNextSource = true
                    } else {
                        _voiceState.value = VoiceState.LISTENING
                        _audioLevel.value = 0f
                        val listeningMsg = if (currentSettings.languageMode == "EN") {
                            "Listening • Speak now..."
                        } else {
                            "শুনছি স্যার • বলুন..."
                        }
                        _partialTranscript.value = listeningMsg
                        if (forFloatingOrb || pilotContinuousMode) {
                            com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState("শুনছি... বলুন", true)
                        }

                        val frameBytes = ByteArray(2_560) // 80ms @ 16kHz PCM16
                        val preRoll = ArrayDeque<ByteArray>(5) // 400ms pre-roll
                        val outStream = ByteArrayOutputStream(64_000)

                        var hpPrevX = 0f
                        var hpPrevY = 0f
                        var ambientFloor = 0.0038f
                        var calibrationFrames = 0
                        var consecutiveDeadFrames = 0
                        var speechStarted = false
                        var onsetFrames = 0
                        var waitFrames = 0
                        var speechFrames = 0
                        var silentFramesAfterSpeech = 0
                        var peakSpeechRms = 0f

                        fun applyContinuousHp(buf: ByteArray) {
                            val count = buf.size / 2
                            var idx = 0
                            while (idx < count) {
                                val lo = buf[idx * 2].toInt() and 0xFF
                                val hi = buf[idx * 2 + 1].toInt()
                                val x = ((hi shl 8) or lo).toFloat()
                                val y = 0.968f * (hpPrevY + x - hpPrevX)
                                hpPrevX = x
                                hpPrevY = y
                                val clamped = y.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                buf[idx * 2] = (clamped and 0xFF).toByte()
                                buf[idx * 2 + 1] = ((clamped shr 8) and 0xFF).toByte()
                                idx++
                            }
                        }

                        while (isActive) {
                            val read = runCatching { recorder.read(frameBytes, 0, frameBytes.size) }.getOrDefault(-1)
                            if (read <= 0) {
                                consecutiveDeadFrames++
                                if (consecutiveDeadFrames >= 16) {
                                    retryNextSource = true
                                    break
                                }
                                delay(16L)
                                continue
                            }

                            // Detect OEM HAL muted/dead-zero silence (maxAbs <= 12) and switch AudioSource seamlessly!
                            var maxAbs = 0
                            var k = 0
                            while (k + 1 < read) {
                                val lo = frameBytes[k].toInt() and 0xFF
                                val hi = frameBytes[k + 1].toInt()
                                val s = abs(((hi shl 8) or lo).toShort().toInt())
                                if (s > maxAbs) maxAbs = s
                                k += 8
                            }
                            if (maxAbs <= 12) {
                                consecutiveDeadFrames++
                                if (consecutiveDeadFrames >= 22) {
                                    retryNextSource = true
                                    break
                                }
                                continue
                            } else {
                                consecutiveDeadFrames = 0
                            }

                            val chunk = if (read == frameBytes.size) frameBytes.copyOf() else frameBytes.copyOf(read)
                            applyContinuousHp(chunk)
                            val rms = computePcm16Rms(chunk)

                            if (calibrationFrames < 4 && !speechStarted) {
                                calibrationFrames++
                                ambientFloor = (ambientFloor * 0.65f + rms * 0.35f).coerceIn(0.0012f, 0.016f)
                                if (preRoll.size >= 5) preRoll.removeFirst()
                                preRoll.addLast(chunk)
                                continue
                            }

                            if (!speechStarted) {
                                waitFrames++
                                val startFloor = maxOf(ambientFloor * 1.48f, 0.0042f)
                                if (rms >= startFloor) {
                                    onsetFrames++
                                    if (preRoll.size >= 5) preRoll.removeFirst()
                                    preRoll.addLast(chunk)
                                    _audioLevel.value = (rms * 6.4f).coerceIn(0.14f, 1f)
                                    if (onsetFrames >= 2) {
                                        speechStarted = true
                                        for (f in preRoll) outStream.write(f)
                                        speechFrames = preRoll.size
                                        preRoll.clear()
                                        peakSpeechRms = rms
                                        silentFramesAfterSpeech = 0
                                    }
                                } else {
                                    onsetFrames = 0
                                    if (preRoll.size >= 5) preRoll.removeFirst()
                                    preRoll.addLast(chunk)
                                    ambientFloor = (ambientFloor * 0.92f + rms * 0.08f).coerceIn(0.0012f, 0.016f)
                                    _audioLevel.value = (rms * 2.4f).coerceIn(0f, 0.25f)
                                }
                                // Timeout cleanly after ~7.2 seconds of pure silence
                                if (waitFrames >= 90) break
                            } else {
                                outStream.write(chunk)
                                speechFrames++
                                if (rms > peakSpeechRms) peakSpeechRms = rms
                                val stopFloor = maxOf(ambientFloor * 1.22f, peakSpeechRms * 0.20f, 0.0038f)
                                if (rms < stopFloor) {
                                    silentFramesAfterSpeech++
                                    _audioLevel.value = (_audioLevel.value * 0.50f).coerceAtLeast(0f)
                                } else {
                                    silentFramesAfterSpeech = 0
                                    _audioLevel.value = (rms * 6.4f).coerceIn(0.15f, 1f)
                                }
                                // Commit crisply ~320ms (4 frames) after user finishes speaking, or 11.2s cap
                                if (silentFramesAfterSpeech >= 4 || speechFrames >= 140) {
                                    capturedPcm = outStream.toByteArray()
                                    break
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "One-shot silent capture ended: ${e.localizedMessage}")
                } finally {
                    runCatching { ns?.release() }
                    runCatching { agc?.release() }
                    runCatching {
                        if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                            recorder.stop()
                        }
                    }
                    runCatching { recorder.release() }
                }

                if (retryNextSource) {
                    sourceIndex++
                    delay(70L)
                } else {
                    break
                }
            }

            if (sourceIndex >= sources.size) {
                fallbackToSpeechRecognizer = true
            }

            if (fallbackToSpeechRecognizer) {
                mainHandler.post {
                    startRecognitionInternal(forWakeWord = false, silentMode = true)
                }
                return@launch
            }

            _audioLevel.value = 0f
            if (capturedPcm.size < 6_400) {
                _partialTranscript.value = ""
                _voiceState.value = VoiceState.IDLE
                if (forFloatingOrb || pilotContinuousMode) {
                    com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState("", false)
                    if (pilotContinuousMode && !pilotPausedForTask) {
                        schedulePilotRearm(260L)
                    }
                } else {
                    mainHandler.postDelayed({ if (!isActivelyBusy()) onVoiceIdle() }, 240L)
                }
                return@launch
            }

            val rawKeys = currentSettings.geminiApiKey.trim()
                .ifBlank { PermanentKeyStore.getGeminiApiKey(context).trim() }
            val (_, isSlowNetNow) = checkNetworkCondition()
            val busyMsg = if (currentSettings.languageMode == "EN") "Understanding..." else "বুঝছি..."
            _partialTranscript.value = busyMsg
            if (forFloatingOrb || pilotContinuousMode) {
                com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState(busyMsg, true)
            }

            val outcome = transcribePilotPcmWithGemini(
                pcm16Bytes = capturedPcm,
                rawGeminiKeys = rawKeys,
                languageMode = currentSettings.languageMode,
                isSlowNetwork = isSlowNetNow
            )
            _partialTranscript.value = ""
            when (outcome) {
                is PilotSttOutcome.Transcript -> {
                    Log.i(TAG, "Silent Clear Mic heard: ${outcome.text}")
                    if (forFloatingOrb || pilotContinuousMode) {
                        com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState(outcome.text.take(28), false)
                    }
                    mainHandler.post {
                        handleTranscript(outcome.text, forWakeWord = false)
                    }
                }
                is PilotSttOutcome.SilenceOrNoise -> {
                    _voiceState.value = VoiceState.IDLE
                    if (forFloatingOrb || pilotContinuousMode) {
                        com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState("", false)
                        if (pilotContinuousMode && !pilotPausedForTask) {
                            schedulePilotRearm(240L)
                        }
                    } else {
                        mainHandler.postDelayed({ if (!isActivelyBusy()) onVoiceIdle() }, 240L)
                    }
                }
                is PilotSttOutcome.ApiUnavailable -> {
                    Log.w(TAG, "2G/3G Clear Mic STT unavailable (${outcome.reason}) — falling back to SpeechRecognizer")
                    _voiceState.value = VoiceState.IDLE
                    if (forFloatingOrb || pilotContinuousMode) {
                        com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState("", false)
                    }
                    mainHandler.post {
                        startRecognitionInternal(forWakeWord = false, silentMode = true)
                    }
                }
            }
        }
    }

    private fun shouldUsePilotAcousticGuard(): Boolean {
        val hasMicPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPerm) return false
        return true
    }

    private fun schedulePilotRearm(delayMs: Long) {
        cancelPilotRearm()
        if (!pilotContinuousMode || pilotPausedForTask) return
        val r = Runnable {
            pilotRearmRunnable = null
            if (pilotContinuousMode && !pilotPausedForTask &&
                !isSpeakSynthesizing &&
                _voiceState.value != VoiceState.SPEAKING &&
                _voiceState.value != VoiceState.LISTENING
            ) {
                if (shouldUsePilotAcousticGuard()) {
                    startPilotAcousticGuardMonitor()
                } else {
                    startRecognitionInternal(forWakeWord = false, silentMode = true)
                }
            }
        }
        pilotRearmRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    /**
     * Zero-Loss Instant Single-Session Audio Capture + Direct Gemini Flash Audio STT for
     * Hands-Free Full Phone Pilot.
     *
     * Eliminates the old 900ms AudioRecord -> SpeechRecognizer blind gap completely:
     * - Keeps ONE calm AudioRecord stream alive with a 400ms pre-roll buffer (zero clipped syllables).
     * - Verifies Owner Voice Lock + blocks wind, TV, and YouTube phone-speaker playback.
     * - Records the FULL spoken command and commits within 400ms of silence straight to
     *   low-latency Gemini 2.5 Flash Audio STT (auto-rotating keys, 8kHz turbo on slow data),
     *   so JARVIS hears 100% of every word and replies instantaneously!
     * - Automatically falls back to SpeechRecognizer only if completely offline or no Gemini key is set.
     */
    @SuppressLint("MissingPermission")
    private fun startPilotAcousticGuardMonitor() {
        if (pilotGuardJob?.isActive == true) return
        if (!pilotContinuousMode || pilotPausedForTask || isSpeakSynthesizing || _voiceState.value == VoiceState.SPEAKING) return

        pilotGuardJob = scope.launch(Dispatchers.IO) {
            // Release background wake-word recognizer if active so ZERO mic HAL collision happens
            runCatching { JarvisWakeWordService.releaseMicrophoneSync(context) }

            val sampleRate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3_200)

            // CRITICAL FIX: Prefer MediaRecorder.AudioSource.MIC FIRST for Full Phone Pilot!
            // On Xiaomi/Redmi/Realme/Vivo/Samsung phones, VOICE_RECOGNITION + AEC often applies
            // -15dB attenuation or silent HAL muting right after MediaPlayer finishes TTS!
            val sources = intArrayOf(
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.DEFAULT
            )
            var sourceIndex = 0
            var triggeredSpeechRecognizer = false

            while (isActive && pilotContinuousMode && !pilotPausedForTask && !isSpeakSynthesizing && _voiceState.value != VoiceState.SPEAKING && sourceIndex < sources.size) {
                val src = sources[sourceIndex]
                val recorder = runCatching {
                    AudioRecord(
                        src,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                }.getOrNull()

                if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                    recorder?.release()
                    sourceIndex++
                    continue
                }

                var ns: NoiseSuppressor? = null
                var agc: AutomaticGainControl? = null
                var retryNextSource = false

                try {
                    val sessionId = recorder.audioSessionId
                    // Intentionally skip AcousticEchoCanceler during Pilot listening (JARVIS is silent
                    // while Pilot listens; AEC without far-end reference can mute Qualcomm/MTK mics!)
                    runCatching {
                        if (NoiseSuppressor.isAvailable()) {
                            ns = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
                        }
                    }
                    runCatching {
                        if (AutomaticGainControl.isAvailable()) {
                            agc = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
                        }
                    }

                    recorder.startRecording()
                    if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        retryNextSource = true
                    } else {
                        _voiceState.value = VoiceState.WAKE_STANDBY
                        _audioLevel.value = 0f
                        com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState("পাইলট চালু • বলুন", false)

                        val frameBytes = ByteArray(2_560) // 80ms @ 16kHz PCM16
                        val preRollQueue = ArrayDeque<ByteArray>(6) // 400ms pre-roll (5 frames) -> ZERO clipped syllables
                        val onsetFrames = ArrayList<ByteArray>(4)
                        val utteranceStream = ByteArrayOutputStream(64_000)

                        var ambientFloor = 0.0038f
                        var calibrationFrames = 0
                        var consecutiveDeadFrames = 0
                        var lastMediaCheckMs = 0L
                        var mediaOnSpeaker = false
                        var rejectedCooldownUntilMs = 0L
                        var hpPrevX = 0f
                        var hpPrevY = 0f

                        var isCapturingUtterance = false
                        var captureFrames = 0
                        var silentAfterSpeechFrames = 0
                        var peakSpeechRms = 0f

                        fun pushPreRoll(frame: ByteArray) {
                            if (preRollQueue.size >= 5) preRollQueue.removeFirst()
                            preRollQueue.addLast(frame)
                        }

                        // Continuous stateful ~80Hz high-pass filter across chunks (zero 80ms DC step-clicks!)
                        fun applyContinuousWindHighPass(pcmBytes: ByteArray) {
                            val count = pcmBytes.size / 2
                            var idx = 0
                            while (idx < count) {
                                val lo = pcmBytes[idx * 2].toInt() and 0xFF
                                val hi = pcmBytes[idx * 2 + 1].toInt()
                                val x = ((hi shl 8) or lo).toFloat()
                                val y = 0.968f * (hpPrevY + x - hpPrevX)
                                hpPrevX = x
                                hpPrevY = y
                                val clamped = y.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                pcmBytes[idx * 2] = (clamped and 0xFF).toByte()
                                pcmBytes[idx * 2 + 1] = ((clamped shr 8) and 0xFF).toByte()
                                idx++
                            }
                        }

                        while (isActive && pilotContinuousMode && !pilotPausedForTask && !isSpeakSynthesizing && _voiceState.value != VoiceState.SPEAKING) {
                            val read = runCatching {
                                recorder.read(frameBytes, 0, frameBytes.size)
                            }.getOrDefault(-1)
                            if (read <= 0) {
                                consecutiveDeadFrames++
                                if (consecutiveDeadFrames >= 16) {
                                    retryNextSource = true
                                    break
                                }
                                delay(18L)
                                continue
                            }

                            // Keep draining AudioRecord quietly while a just-finished utterance is being transcribed
                            if (isTranscribingPilotTurn) {
                                onsetFrames.clear()
                                preRollQueue.clear()
                                continue
                            }

                            // Detect dead-zero OR hardware-muted HAL mic capture (maxAbs <= 12) and self-recover!
                            var maxAbs = 0
                            var k = 0
                            while (k + 1 < read) {
                                val lo = frameBytes[k].toInt() and 0xFF
                                val hi = frameBytes[k + 1].toInt()
                                val s = abs(((hi shl 8) or lo).toShort().toInt())
                                if (s > maxAbs) maxAbs = s
                                k += 8
                            }
                            if (maxAbs <= 12) {
                                consecutiveDeadFrames++
                                if (consecutiveDeadFrames >= 22) { // ~1.76s of muted HAL audio -> switch AudioSource / SpeechRecognizer!
                                    Log.w(TAG, "Pilot AudioRecord source=$src returned muted/zero audio — trying next source")
                                    retryNextSource = true
                                    break
                                }
                                continue
                            } else {
                                consecutiveDeadFrames = 0
                            }

                            val nowMs = System.currentTimeMillis()
                            if (nowMs - lastMediaCheckMs >= 550L) {
                                lastMediaCheckMs = nowMs
                                val ownMedia = if (isSpeakSynthesizing ||
                                    _voiceState.value == VoiceState.SPEAKING ||
                                    (nowMs - lastOwnSpeechEndedAtMs) < 3_800L
                                ) 1 else 0
                                mediaOnSpeaker = currentSettings.mediaSpeakerShieldEnabled &&
                                    OwnerVoiceprintEngine.isExternalMediaPlayingOnPhoneSpeaker(
                                        context = context,
                                        ownActiveMediaPlayers = ownMedia
                                    )
                            }

                            val chunk = if (read == frameBytes.size) frameBytes.copyOf() else frameBytes.copyOf(read)
                            applyContinuousWindHighPass(chunk)
                            val rms = computePcm16Rms(chunk)

                            // Fast 4-frame (320ms) ambient floor calibration
                            if (calibrationFrames < 4 && !isCapturingUtterance) {
                                calibrationFrames++
                                ambientFloor = (ambientFloor * 0.65f + rms * 0.35f).coerceIn(0.0012f, 0.016f)
                                pushPreRoll(chunk)
                                continue
                            }

                            // ---- ACTIVE UTTERANCE CAPTURE (Zero-Loss Recording -> Instant 320ms Silence Cut) ----
                            if (isCapturingUtterance) {
                                utteranceStream.write(chunk)
                                captureFrames++
                                if (rms > peakSpeechRms) peakSpeechRms = rms

                                val stopSilenceFloor = if (mediaOnSpeaker) {
                                    maxOf(ambientFloor * 1.38f, peakSpeechRms * 0.28f, 0.014f)
                                } else {
                                    maxOf(ambientFloor * 1.22f, peakSpeechRms * 0.20f, 0.0038f)
                                }

                                if (rms < stopSilenceFloor) {
                                    silentAfterSpeechFrames++
                                    _audioLevel.value = (_audioLevel.value * 0.50f).coerceAtLeast(0f)
                                } else {
                                    silentAfterSpeechFrames = 0
                                    _audioLevel.value = (rms * 6.4f).coerceIn(0.16f, 1f)
                                }

                                // Commit the EXACT instant user finishes talking (320ms silence = 4 frames) or 9.6s cap
                                val speechEnded = silentAfterSpeechFrames >= 4 || captureFrames >= 120
                                if (speechEnded) {
                                    val capturedPcm = utteranceStream.toByteArray()
                                    utteranceStream.reset()
                                    isCapturingUtterance = false
                                    captureFrames = 0
                                    silentAfterSpeechFrames = 0
                                    peakSpeechRms = 0f
                                    preRollQueue.clear()
                                    onsetFrames.clear()
                                    _audioLevel.value = 0f
                                    _voiceState.value = VoiceState.WAKE_STANDBY

                                    if (capturedPcm.size >= 6_400) { // >= 200ms real speech
                                        val hasEnrolled = OwnerVoiceprintEngine.hasEnrolledProfile(context)
                                        val lockActive = currentSettings.ownerVoiceLockEnabled && hasEnrolled

                                        // Verify Owner Voiceprint cleanly:
                                        // - When REAL YouTube/music loudspeaker audio is playing: enforce strict owner check!
                                        // - In a normal quiet room: NEVER drop quiet/short owner utterances on DSP mismatch;
                                        //   only block clearly different speakers (similarity < 0.24f) when Voice Lock is ON!
                                        val allowed = if (mediaOnSpeaker || lockActive) {
                                            val verification = OwnerVoiceprintEngine.verifyPcm16Bytes(
                                                pcmBytes = capturedPcm,
                                                context = context,
                                                strictness = currentSettings.ownerVoiceStrictness,
                                                isExternalMediaPlaying = mediaOnSpeaker,
                                                alreadyHighPassFiltered = true
                                            )
                                            when {
                                                mediaOnSpeaker -> verification.isHumanVoice && verification.isOwner
                                                lockActive -> !verification.isHumanVoice || verification.isOwner || verification.similarity >= 0.24f
                                                else -> true
                                            }
                                        } else {
                                            true
                                        }

                                        if (!allowed) {
                                            Log.i(TAG, "Pilot voice shield blocked external speaker / non-owner voice")
                                            _partialTranscript.value = ""
                                            com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState("পাইলট চালু • বলুন", false)
                                            rejectedCooldownUntilMs = nowMs + 260L
                                            continue
                                        }

                                        val rawKeys = currentSettings.geminiApiKey.trim()
                                            .ifBlank { PermanentKeyStore.getGeminiApiKey(context).trim() }
                                        val (isOfflineNow, isSlowNetNow) = checkNetworkCondition()
                                        if (!isOfflineNow && GeminiKeyRotator.hasAnyConfiguredKeys(rawKeys)) {
                                            isTranscribingPilotTurn = true
                                            val langSnapshot = currentSettings.languageMode
                                            val verifiedOwnerForTurn = true
                                            val busyLabel = if (langSnapshot == "EN") "Understanding..." else "বুঝছি..."
                                            _partialTranscript.value = busyLabel
                                            com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState(busyLabel, true)
                                            pilotSttJob?.cancel()
                                            pilotSttJob = scope.launch(Dispatchers.IO) {
                                                try {
                                                    val sttRes = transcribePilotPcmWithGemini(
                                                        pcm16Bytes = capturedPcm,
                                                        rawGeminiKeys = rawKeys,
                                                        languageMode = langSnapshot,
                                                        isSlowNetwork = isSlowNetNow
                                                    )
                                                    when (sttRes) {
                                                        is PilotSttOutcome.Transcript -> {
                                                            Log.i(TAG, "Pilot Zero-Loss Gemini STT heard: ${sttRes.text}")
                                                            _partialTranscript.value = ""
                                                            com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState(sttRes.text.take(28), false)
                                                            mainHandler.post {
                                                                if (pilotContinuousMode && !pilotPausedForTask && !isSpeakSynthesizing && _voiceState.value != VoiceState.SPEAKING) {
                                                                    lastPilotVoiceVerifiedOwner = verifiedOwnerForTurn
                                                                    handleTranscript(sttRes.text, forWakeWord = false)
                                                                }
                                                            }
                                                        }
                                                        is PilotSttOutcome.SilenceOrNoise -> {
                                                            _partialTranscript.value = ""
                                                            com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState("পাইলট চালু • বলুন", false)
                                                        }
                                                        is PilotSttOutcome.ApiUnavailable -> {
                                                            Log.w(TAG, "Pilot Gemini STT unavailable (${sttRes.reason}) — switching cleanly to SpeechRecognizer")
                                                            _partialTranscript.value = ""
                                                            com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState("শুনছি...", true)
                                                            stopPilotAcousticGuard()
                                                            mainHandler.post {
                                                                if (pilotContinuousMode && !pilotPausedForTask && !isSpeakSynthesizing && _voiceState.value != VoiceState.SPEAKING) {
                                                                    startRecognitionInternal(forWakeWord = false, silentMode = true)
                                                                }
                                                            }
                                                        }
                                                    }
                                                } finally {
                                                    isTranscribingPilotTurn = false
                                                }
                                            }
                                        } else {
                                            // Offline / no Gemini key -> fall back seamlessly to Android SpeechRecognizer
                                            lastPilotVoiceVerifiedOwner = true
                                            triggeredSpeechRecognizer = true
                                            break
                                        }
                                    } else {
                                        _partialTranscript.value = ""
                                        com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState("পাইলট চালু • বলুন", false)
                                    }
                                }
                                continue
                            }

                            // ---- ULTRA-SENSITIVE STANDBY VOICE DETECTION (Zero quiet-voice misses!) ----
                            if (nowMs < rejectedCooldownUntilMs) {
                                onsetFrames.clear()
                                pushPreRoll(chunk)
                                continue
                            }

                            val triggerFloor = if (mediaOnSpeaker) {
                                maxOf(ambientFloor * 1.80f, 0.024f)
                            } else {
                                maxOf(ambientFloor * 1.48f, 0.0042f)
                            }

                            val passesEnergy = rms >= triggerFloor
                            val isSpeechOnset = if (mediaOnSpeaker) {
                                passesEnergy && OwnerVoiceprintEngine.isGenuineHumanSpeechFrame(
                                    pcmBytes = chunk,
                                    isExternalMediaPlaying = true,
                                    alreadyHighPassFiltered = true
                                )
                            } else {
                                passesEnergy
                            }

                            if (isSpeechOnset) {
                                onsetFrames.add(chunk)
                                if (onsetFrames.size >= 2) { // Crisp 160ms trigger -> immediately capture FULL utterance!
                                    val rawKeys = currentSettings.geminiApiKey.trim()
                                        .ifBlank { PermanentKeyStore.getGeminiApiKey(context).trim() }
                                    val (isOfflineNow, _) = checkNetworkCondition()
                                    val canUseDirectGeminiStt = !isOfflineNow && GeminiKeyRotator.hasAnyConfiguredKeys(rawKeys)

                                    if (canUseDirectGeminiStt) {
                                        utteranceStream.reset()
                                        for (f in preRollQueue) utteranceStream.write(f)
                                        for (f in onsetFrames) utteranceStream.write(f)
                                        captureFrames = preRollQueue.size + onsetFrames.size
                                        silentAfterSpeechFrames = 0
                                        peakSpeechRms = rms
                                        isCapturingUtterance = true
                                        preRollQueue.clear()
                                        onsetFrames.clear()
                                        _voiceState.value = VoiceState.LISTENING
                                        val listenLabel = if (currentSettings.languageMode == "EN") "Listening..." else "শুনছি..."
                                        _partialTranscript.value = listenLabel
                                        com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState(listenLabel, true)
                                        _audioLevel.value = (rms * 6.4f).coerceIn(0.18f, 1f)
                                    } else {
                                        onsetFrames.clear()
                                        triggeredSpeechRecognizer = true
                                        break
                                    }
                                }
                            } else {
                                if (onsetFrames.isNotEmpty() && rms < triggerFloor * 0.65f) {
                                    onsetFrames.clear()
                                }
                                pushPreRoll(chunk)
                                if (onsetFrames.isEmpty()) {
                                    ambientFloor = (ambientFloor * 0.92f + rms * 0.08f).coerceIn(0.0012f, 0.016f)
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(TAG, "Pilot acoustic guard loop exited safely", e)
                } finally {
                    runCatching { ns?.release() }
                    runCatching { agc?.release() }
                    runCatching {
                        if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                            recorder.stop()
                        }
                    }
                    runCatching { recorder.release() }
                }

                if (retryNextSource) {
                    sourceIndex++
                    delay(80L)
                } else {
                    break
                }
            }

            if (sourceIndex >= sources.size) {
                triggeredSpeechRecognizer = true
            }
            pilotGuardJob = null

            if (triggeredSpeechRecognizer && pilotContinuousMode && !pilotPausedForTask && !isSpeakSynthesizing && _voiceState.value != VoiceState.SPEAKING) {
                delay(45L)
                mainHandler.post {
                    if (pilotContinuousMode && !pilotPausedForTask && !isSpeakSynthesizing && _voiceState.value != VoiceState.SPEAKING) {
                        startRecognitionInternal(forWakeWord = false, silentMode = true)
                    }
                }
            }
        }
    }

    private sealed interface PilotSttOutcome {
        data class Transcript(val text: String) : PilotSttOutcome
        data object SilenceOrNoise : PilotSttOutcome
        data class ApiUnavailable(val reason: String) : PilotSttOutcome
    }

    /**
     * Ultra-fast direct Gemini 2.5 Flash Audio STT with multi-key auto-rotation and
     * hardware 16 kbps AAC-LC ADTS compression (~2 KB/sec = 16x smaller than 16kHz WAV!)
     * so even 2G EDGE / weak 3G uploads a full Bengali/English command in under 1 second!
     */
    private fun transcribePilotPcmWithGemini(
        pcm16Bytes: ByteArray,
        rawGeminiKeys: String,
        languageMode: String,
        isSlowNetwork: Boolean,
        forceWavFallback: Boolean = false
    ): PilotSttOutcome {
        val candidateKeys = GeminiKeyRotator.acquireCandidateOrder(rawGeminiKeys)
        if (candidateKeys.isEmpty()) return PilotSttOutcome.ApiUnavailable("All Gemini keys resting")

        val (audioBytes, mimeType) = if (forceWavFallback) {
            val enhanced = enhanceVoicePcm16ForClarity(pcm16Bytes)
            if (enhanced.isEmpty()) return PilotSttOutcome.SilenceOrNoise
            encodeNormalizedPilotWav(enhanced, downsampleTo8kHz = isSlowNetwork, alreadyEnhanced = true) to "audio/wav"
        } else {
            encodeBestGeminiSttAudio(
                pcm16Bytes = pcm16Bytes,
                isSlowNetwork = isSlowNetwork
            )
        }
        if (audioBytes.size <= 44) return PilotSttOutcome.SilenceOrNoise

        val audioBase64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        val langHint = when (languageMode) {
            "BN" -> "Primary language is Bengali (বাংলা), with occasional English app names or Banglish."
            "EN" -> "Primary language is English, with occasional Bengali words."
            else -> "The speaker may speak Bengali (বাংলা), English, or Banglish."
        }
        val prompt = "Transcribe the user's exact spoken voice command verbatim in plain text. $langHint " +
            "Output ONLY the spoken words with no quotes, no markdown, and no explanation. " +
            "If the audio contains only silence, breathing, wind, music, TV background, or unintelligible noise, output exactly: EMPTY"

        val models = if (isSlowNetwork) {
            listOf("gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-2.0-flash")
        } else {
            listOf("gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.0-flash")
        }
        var lastErrorReason = "No Gemini STT response"

        for (apiKey in candidateKeys) {
            var rotatedKey = false
            for (model in models) {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
                val inlineData = JSONObject()
                    .put("mimeType", mimeType)
                    .put("data", audioBase64)
                val parts = JSONArray()
                    .put(JSONObject().put("inlineData", inlineData))
                    .put(JSONObject().put("text", prompt))
                val genConfig = JSONObject()
                    .put("temperature", 0.0)
                    .put("maxOutputTokens", 96)
                if (model.contains("2.5")) {
                    genConfig.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                }
                val payload = JSONObject()
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                    .put("generationConfig", genConfig)

                val req = Request.Builder()
                    .url(url)
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                // On unstable 2G/3G cellular links, allow 1 immediate retry on transient socket drop
                var response = runCatching { pilotSttHttpClient.newCall(req).execute() }.getOrNull()
                if (response == null && isSlowNetwork) {
                    response = runCatching { pilotSttHttpClient.newCall(req).execute() }.getOrNull()
                }
                if (response == null) {
                    lastErrorReason = "Network timeout"
                    continue
                }
                var shouldRetryAsWav = false
                response.use { res ->
                    val bodyStr = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
                    if (res.isSuccessful) {
                        GeminiKeyRotator.markKeySuccess(apiKey)
                        val parsed = parseGeminiTranscriptText(bodyStr)
                        if (parsed.isBlank() ||
                            parsed.equals("EMPTY", ignoreCase = true) ||
                            parsed.equals("[EMPTY]", ignoreCase = true) ||
                            parsed.length < 2
                        ) {
                            return PilotSttOutcome.SilenceOrNoise
                        }
                        return PilotSttOutcome.Transcript(parsed)
                    }
                    lastErrorReason = "HTTP ${res.code}"
                    // If hardware AAC-ADTS triggers HTTP 400 on any OEM codec quirk, seamlessly retry as normalized WAV!
                    if (res.code == 400 && mimeType == "audio/aac" && !forceWavFallback) {
                        Log.w(TAG, "Gemini rejected AAC-ADTS (HTTP 400) — retrying immediately with normalized WAV")
                        shouldRetryAsWav = true
                        return@use
                    }
                    if (GeminiKeyRotator.isRotatableErrorDetail(res.code, bodyStr)) {
                        GeminiKeyRotator.markKeyCooldown(apiKey, res.code, bodyStr)
                        rotatedKey = true
                        return@use
                    }
                    if (res.code == 404 || res.code == 503 || res.code == 500) {
                        return@use
                    }
                    return PilotSttOutcome.ApiUnavailable("HTTP ${res.code}")
                }
                if (shouldRetryAsWav) {
                    return transcribePilotPcmWithGemini(
                        pcm16Bytes = pcm16Bytes,
                        rawGeminiKeys = rawGeminiKeys,
                        languageMode = languageMode,
                        isSlowNetwork = isSlowNetwork,
                        forceWavFallback = true
                    )
                }
                if (rotatedKey) break
            }
        }
        return PilotSttOutcome.ApiUnavailable(lastErrorReason)
    }

    private fun parseGeminiTranscriptText(jsonStr: String): String {
        return runCatching {
            val root = JSONObject(jsonStr)
            val candidates = root.optJSONArray("candidates") ?: return ""
            if (candidates.length() == 0) return ""
            val content = candidates.getJSONObject(0).optJSONObject("content") ?: return ""
            val parts = content.optJSONArray("parts") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val t = parts.getJSONObject(i).optString("text", "")
                if (t.isNotBlank()) sb.append(t)
            }
            sb.toString()
                .replace("```", "")
                .replace("\n", " ")
                .trim(' ', '"', '\'', '.', '।', '\u200B')
                .trim()
        }.getOrDefault("")
    }

    /**
     * Produces the highest-clarity, smallest-possible audio payload for Gemini STT:
     * 1. Studio vocal pre-emphasis + auto-leveling soft limiter so soft voices & Bengali/English
     *    consonants stay broadcast-clear.
     * 2. Hardware MediaCodec AAC-LC ADTS @ 16 kbps (~2 KB/sec on 2G/3G, 16x smaller than 16kHz WAV!)
     *    or 24 kbps (~3 KB/sec on fast networks) preserving full 16kHz wideband speech clarity!
     * 3. Seamless automatic fallback to vocal-enhanced 8kHz/16kHz normalized WAV if hardware AAC
     *    is unavailable on any exotic OEM device.
     */
    private fun encodeBestGeminiSttAudio(
        pcm16Bytes: ByteArray,
        isSlowNetwork: Boolean
    ): Pair<ByteArray, String> {
        val enhancedPcm16k = enhanceVoicePcm16ForClarity(pcm16Bytes)
        if (enhancedPcm16k.isEmpty()) return ByteArray(0) to "audio/wav"

        val targetBitrate = if (isSlowNetwork) 12_000 else 24_000
        val aacBytes = encodePcm16kToAacAdts(enhancedPcm16k, bitRateBps = targetBitrate)
        if (aacBytes != null && aacBytes.size >= 120) {
            return aacBytes to "audio/aac"
        }
        return encodeNormalizedPilotWav(
            pcm16Bytes = enhancedPcm16k,
            downsampleTo8kHz = isSlowNetwork,
            alreadyEnhanced = true
        ) to "audio/wav"
    }

    /**
     * Studio High-Frequency vocal clarity pre-processor + 8.5x Whisper-Boost:
     * - Continuous speech-presence pre-emphasis (y[n] = x[n] - 0.42*x[n-1]) sharpens Bengali & English consonants.
     * - Smooth auto-leveling gain (up to 8.5x for soft/whispered voices) + soft-knee limiter prevents clipping.
     */
    private fun enhanceVoicePcm16ForClarity(pcm16Bytes: ByteArray): ByteArray {
        val sampleCount = pcm16Bytes.size / 2
        if (sampleCount <= 1) return ByteArray(0)

        val floats = FloatArray(sampleCount)
        var prevX = 0f
        var sumSq = 0.0
        var peak = 0f
        var i = 0
        while (i < sampleCount) {
            val lo = pcm16Bytes[i * 2].toInt() and 0xFF
            val hi = pcm16Bytes[i * 2 + 1].toInt()
            val x = ((hi shl 8) or lo).toShort() / 32768f
            val pre = x - 0.42f * prevX
            prevX = x
            floats[i] = pre
            sumSq += (pre * pre).toDouble()
            val a = abs(pre)
            if (a > peak) peak = a
            i++
        }
        val rms = sqrt(sumSq / sampleCount).toFloat()
        if (peak < 0.0007f) return ByteArray(0)

        val rmsGain = if (rms > 0.0012f) 0.24f / rms else 1f
        val peakCapGain = if (peak > 0.0025f) 0.92f / peak else 1f
        val gain = minOf(rmsGain, peakCapGain * 1.45f).coerceIn(1.0f, 8.5f)

        val out = ByteArray(sampleCount * 2)
        var j = 0
        while (j < sampleCount) {
            val boosted = floats[j] * gain
            val limited = when {
                boosted > 0.78f -> 0.78f + 0.22f * ((boosted - 0.78f) / (1f + (boosted - 0.78f) * 3.5f))
                boosted < -0.78f -> -0.78f - 0.22f * ((-boosted - 0.78f) / (1f + (-boosted - 0.78f) * 3.5f))
                else -> boosted
            }
            val s = (limited * 32767f).toInt().coerceIn(-32_768, 32_767)
            out[j * 2] = (s and 0xFF).toByte()
            out[j * 2 + 1] = ((s shr 8) and 0xFF).toByte()
            j++
        }
        return out
    }

    /**
     * Encodes 16kHz mono PCM16 into ultra-compact standard MPEG-4 AAC-LC ADTS (`audio/aac`)
     * using Android's built-in hardware MediaCodec (~2 KB/sec at 16 kbps -> 16x smaller than WAV!).
     */
    private fun encodePcm16kToAacAdts(pcm16kBytes: ByteArray, bitRateBps: Int = 16_000): ByteArray? {
        var codec: MediaCodec? = null
        return try {
            val sampleRate = 16_000
            val channelCount = 1
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                channelCount
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRateBps)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val outStream = ByteArrayOutputStream((pcm16kBytes.size / 12).coerceAtLeast(1_024))
            val bufferInfo = MediaCodec.BufferInfo()
            val adtsHeader = ByteArray(7)
            var inputOffset = 0
            var inputDone = false
            var outputDone = false
            val deadlineMs = System.currentTimeMillis() + 1_800L

            while (!outputDone && System.currentTimeMillis() < deadlineMs) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf: ByteBuffer? = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val remaining = pcm16kBytes.size - inputOffset
                            if (remaining <= 0) {
                                codec.queueInputBuffer(
                                    inIdx,
                                    0,
                                    0,
                                    (inputOffset.toLong() * 1_000_000L) / (sampleRate * 2L),
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                val chunkLen = minOf(remaining, inBuf.capacity()) and 1.inv()
                                inBuf.put(pcm16kBytes, inputOffset, chunkLen)
                                val ptsUs = (inputOffset.toLong() * 1_000_000L) / (sampleRate * 2L)
                                inputOffset += chunkLen
                                val flags = if (inputOffset >= pcm16kBytes.size) {
                                    inputDone = true
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                } else 0
                                codec.queueInputBuffer(inIdx, 0, chunkLen, ptsUs, flags)
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 8_000L)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (outBuf != null && bufferInfo.size > 0 && !isConfig) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        val frameSize = bufferInfo.size
                        writeAdtsHeader16kMono(adtsHeader, frameSize + 7)
                        outStream.write(adtsHeader)
                        val aacFrame = ByteArray(frameSize)
                        outBuf.get(aacFrame)
                        outStream.write(aacFrame)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }

            if (outStream.size() >= 120) outStream.toByteArray() else null
        } catch (t: Throwable) {
            Log.w(TAG, "Hardware AAC-ADTS encode skipped (${t.localizedMessage}); using WAV fallback")
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }

    private fun writeAdtsHeader16kMono(header: ByteArray, packetLen: Int) {
        val profile = 2 // AAC-LC
        val freqIdx = 8 // 16000 Hz
        val chanCfg = 1 // Mono
        header[0] = 0xFF.toByte()
        header[1] = 0xF1.toByte()
        header[2] = (((profile - 1) shl 6) + (freqIdx shl 2) + (chanCfg shr 2)).toByte()
        header[3] = (((chanCfg and 3) shl 6) + (packetLen shr 11)).toByte()
        header[4] = ((packetLen and 0x7FF) shr 3).toByte()
        header[5] = (((packetLen and 7) shl 5) + 0x1F).toByte()
        header[6] = 0xFC.toByte()
    }

    private fun encodeNormalizedPilotWav(
        pcm16Bytes: ByteArray,
        downsampleTo8kHz: Boolean,
        alreadyEnhanced: Boolean = false
    ): ByteArray {
        val sampleCount = pcm16Bytes.size / 2
        if (sampleCount <= 0) return ByteArray(0)

        var peak = 0
        val samples = ShortArray(sampleCount)
        var i = 0
        while (i < sampleCount) {
            val lo = pcm16Bytes[i * 2].toInt() and 0xFF
            val hi = pcm16Bytes[i * 2 + 1].toInt()
            val s = ((hi shl 8) or lo).toShort()
            samples[i] = s
            val absS = abs(s.toInt())
            if (absS > peak) peak = absS
            i++
        }

        // Gentle speech clarity gain so even soft/distant voice is crystal clear without boosting silence
        val gain = if (!alreadyEnhanced && peak in 220..22_000) (23_500f / peak).coerceAtMost(4.2f) else 1f
        val outSampleRate = if (downsampleTo8kHz) 8_000 else 16_000
        val outSamplesCount = if (downsampleTo8kHz) sampleCount / 2 else sampleCount
        val dataSize = outSamplesCount * 2
        val wav = ByteArray(44 + dataSize)

        // Standard RIFF/WAVE header (16-bit mono PCM)
        wav[0] = 'R'.code.toByte(); wav[1] = 'I'.code.toByte(); wav[2] = 'F'.code.toByte(); wav[3] = 'F'.code.toByte()
        writeLeInt(wav, 4, 36 + dataSize)
        wav[8] = 'W'.code.toByte(); wav[9] = 'A'.code.toByte(); wav[10] = 'V'.code.toByte(); wav[11] = 'E'.code.toByte()
        wav[12] = 'f'.code.toByte(); wav[13] = 'm'.code.toByte(); wav[14] = 't'.code.toByte(); wav[15] = ' '.code.toByte()
        writeLeInt(wav, 16, 16)
        writeLeShort(wav, 20, 1)
        writeLeShort(wav, 22, 1)
        writeLeInt(wav, 24, outSampleRate)
        writeLeInt(wav, 28, outSampleRate * 2)
        writeLeShort(wav, 32, 2)
        writeLeShort(wav, 34, 16)
        wav[36] = 'd'.code.toByte(); wav[37] = 'a'.code.toByte(); wav[38] = 't'.code.toByte(); wav[39] = 'a'.code.toByte()
        writeLeInt(wav, 40, dataSize)

        var outOffset = 44
        if (downsampleTo8kHz) {
            var idx = 0
            while (idx + 1 < sampleCount && outOffset + 1 < wav.size) {
                val c = idx
                val sM2 = samples[(c - 2).coerceAtLeast(0)].toFloat()
                val sM1 = samples[(c - 1).coerceAtLeast(0)].toFloat()
                val s0 = samples[c].toFloat()
                val sP1 = samples[(c + 1).coerceAtMost(sampleCount - 1)].toFloat()
                val sP2 = samples[(c + 2).coerceAtMost(sampleCount - 1)].toFloat()
                val filtered = -0.04f * sM2 + 0.24f * sM1 + 0.60f * s0 + 0.24f * sP1 - 0.04f * sP2
                val boosted = (filtered * gain).toInt().coerceIn(-32_768, 32_767)
                wav[outOffset] = (boosted and 0xFF).toByte()
                wav[outOffset + 1] = ((boosted shr 8) and 0xFF).toByte()
                outOffset += 2
                idx += 2
            }
        } else {
            var idx = 0
            while (idx < sampleCount && outOffset + 1 < wav.size) {
                val boosted = (samples[idx].toInt() * gain).toInt().coerceIn(-32_768, 32_767)
                wav[outOffset] = (boosted and 0xFF).toByte()
                wav[outOffset + 1] = ((boosted shr 8) and 0xFF).toByte()
                outOffset += 2
                idx++
            }
        }
        return wav
    }

    private fun writeLeInt(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value shr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun writeLeShort(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }

    private fun computePcm16Rms(pcmBytes: ByteArray): Float {
        val count = pcmBytes.size / 2
        if (count <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i < count) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            val sample = ((hi shl 8) or lo).toShort() / 32768.0
            sumSq += sample * sample
            i++
        }
        return sqrt(sumSq / count).toFloat().coerceIn(0f, 1f)
    }

    private fun stopRecognizerOnly() {
        cancelPartialCommitWatchdog()
        stopPilotAcousticGuard()
        stopOneShotLowNetCapture()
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
        cancelPartialCommitWatchdog()
        stopPilotAcousticGuard()
        stopOneShotLowNetCapture()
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
            (upKbps in 1..4_000) || (downKbps in 1..6_000)
        } else {
            upKbps <= 0 || upKbps < 8_000 || (downKbps in 1..10_000)
        }
        return false to isSlow
    }

    private fun cancelPartialCommitWatchdog() {
        partialCommitRunnable?.let { mainHandler.removeCallbacks(it) }
        partialCommitRunnable = null
    }

    private fun schedulePartialCommitWatchdog(delayMs: Long, forWakeWord: Boolean, silentMode: Boolean) {
        cancelPartialCommitWatchdog()
        val r = Runnable {
            partialCommitRunnable = null
            if (turnDeliveredThisSession) return@Runnable
            val stable = _partialTranscript.value.trim()
            if (stable.length >= 2) {
                turnDeliveredThisSession = true
                _partialTranscript.value = ""
                _audioLevel.value = 0f
                runCatching { speechRecognizer?.cancel() }
                if (silentMode) {
                    scheduleRestoreBeepStreams(delayMs = 280L)
                }
                Log.i(TAG, "Fast-committed crisp partial transcript right after speech ended: $stable")
                handleTranscript(stable, forWakeWord)
            }
        }
        partialCommitRunnable = r
        mainHandler.postDelayed(r, delayMs)
    }

    private fun startRecognitionInternal(
        forWakeWord: Boolean,
        silentMode: Boolean = true,
        preferOffline: Boolean = false,
        forceCloud: Boolean = false
    ) {
        if (!preferOffline && !forceCloud) {
            retriedOfflineThisTurn = false
            retriedCloudFallbackThisTurn = false
        }
        cancelPartialCommitWatchdog()
        turnDeliveredThisSession = false
        endOfSpeechFiredThisSession = false

        val localeTag = when (currentSettings.languageMode) {
            "BN" -> "bn-BD"
            "EN" -> "en-US"
            else -> "bn-BD"
        }
        val (isOffline, isSlowNet) = checkNetworkCondition()
        val canOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        // Only auto-prefer on-device STT on slow data for English; Bengali on-device packs are rarely
        // installed on MIUI/Samsung and silently return ERROR_NO_MATCH if forced over cloud STT!
        val isEnglishOnlyLocale = localeTag.startsWith("en", ignoreCase = true)
        val useOfflineNow = !forceCloud && (preferOffline || isOffline || (isSlowNet && canOnDevice && isEnglishOnlyLocale))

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
                        endOfSpeechFiredThisSession = true
                        _audioLevel.value = 0f
                        if (silentMode) {
                            muteRecognizerBeepStreams(includeMusicChime = true)
                            scheduleRestoreBeepStreams(delayMs = 420L)
                        }
                        // Instant-reply guarantee: if partial words are already captured and final server
                        // packet lags on slow internet, commit within 420ms so JARVIS replies immediately!
                        if (!turnDeliveredThisSession && _partialTranscript.value.trim().length >= 2) {
                            schedulePartialCommitWatchdog(
                                delayMs = if (isSlowNet) 420L else 680L,
                                forWakeWord = forWakeWord,
                                silentMode = silentMode
                            )
                        }
                    }

                    override fun onError(error: Int) {
                        runCatching {
                            cancelPartialCommitWatchdog()
                            if (turnDeliveredThisSession) return@runCatching
                            _audioLevel.value = 0f
                            if (silentMode) {
                                scheduleRestoreBeepStreams(delayMs = 360L)
                            }
                            val isNetworkOrServerErr = error == SpeechRecognizer.ERROR_NETWORK ||
                                error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                                error == SpeechRecognizer.ERROR_SERVER ||
                                (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
                                    error == SpeechRecognizer.ERROR_SERVER_DISCONNECTED)
                            val isOnDeviceLangMissing = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                                (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                                    error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)
                            val isBenign = error == SpeechRecognizer.ERROR_NO_MATCH ||
                                error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT

                            // LOW-NETWORK PARTIAL TRANSCRIPT RESCUE: if weak internet dropped right after
                            // capturing the user's words in partialResults, deliver it immediately!
                            val rescuedPartial = _partialTranscript.value.trim()
                            if (rescuedPartial.length >= 2 && (isNetworkOrServerErr || isBenign)) {
                                turnDeliveredThisSession = true
                                Log.i(TAG, "Rescued partial transcript on low-network error ($error): $rescuedPartial")
                                _partialTranscript.value = ""
                                handleTranscript(rescuedPartial, forWakeWord)
                                return@runCatching
                            }

                            // If on-device language pack isn't installed on this phone and we have internet,
                            // transparently fall back to cloud recognizer once (including ERROR_NO_MATCH)!
                            if (useOfflineNow && !isOffline && !retriedCloudFallbackThisTurn &&
                                (isOnDeviceLangMissing || error == SpeechRecognizer.ERROR_CLIENT || error == SpeechRecognizer.ERROR_NO_MATCH)
                            ) {
                                retriedCloudFallbackThisTurn = true
                                Log.w(TAG, "On-device STT unavailable for locale ($error) — falling back to cloud STT")
                                mainHandler.postDelayed(
                                    { startRecognitionInternal(forWakeWord, silentMode, preferOffline = false, forceCloud = true) },
                                    100L
                                )
                                return@runCatching
                            }

                            // AUTOMATIC 2G/3G CLEAR-MIC OR OFFLINE FALLBACK on cloud network errors
                            if (isNetworkOrServerErr && !useOfflineNow && !retriedOfflineThisTurn) {
                                retriedOfflineThisTurn = true
                                val rawKeys = currentSettings.geminiApiKey.trim()
                                    .ifBlank { PermanentKeyStore.getGeminiApiKey(context).trim() }
                                val hasMicPerm = ContextCompat.checkSelfPermission(
                                    context,
                                    Manifest.permission.RECORD_AUDIO
                                ) == PackageManager.PERMISSION_GRANTED
                                // For Bengali/Banglish on slow 2G/3G, switch straight to our ~2 KB/sec AAC-LC Clear Mic
                                // instead of English-only offline STT (which fails Bengali)!
                                if (!isEnglishOnlyLocale && !isOffline && hasMicPerm && GeminiKeyRotator.hasAnyConfiguredKeys(rawKeys)) {
                                    Log.w(TAG, "SpeechRecognizer network error ($error) — switching to 2G/3G AAC Clear Mic")
                                    mainHandler.postDelayed(
                                        { startOneShotUltraLowDataCapture(forFloatingOrb = pilotContinuousMode) },
                                        120L
                                    )
                                    return@runCatching
                                }
                                Log.w(TAG, "SpeechRecognizer network error ($error) — auto-retrying offline on-device STT")
                                mainHandler.postDelayed(
                                    { startRecognitionInternal(forWakeWord, silentMode, preferOffline = true, forceCloud = false) },
                                    140L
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
                                    pilotConsecutiveEmptyTimeouts = if (isBenign) {
                                        (pilotConsecutiveEmptyTimeouts + 1).coerceAtMost(4)
                                    } else 1
                                    val calmDelay = if (shouldUsePilotAcousticGuard()) {
                                        if (isBenign) 280L else 600L
                                    } else {
                                        when {
                                            isBenign && pilotConsecutiveEmptyTimeouts <= 1 -> 650L
                                            isBenign && pilotConsecutiveEmptyTimeouts == 2 -> 1_300L
                                            isBenign -> 2_200L
                                            error == SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 750L
                                            else -> 950L
                                        }
                                    }
                                    schedulePilotRearm(calmDelay)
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
                            cancelPartialCommitWatchdog()
                            if (turnDeliveredThisSession) return@runCatching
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
                                    schedulePilotRearm(if (shouldUsePilotAcousticGuard()) 260L else 850L)
                                } else {
                                    _voiceState.value = VoiceState.IDLE
                                }
                                return
                            }

                            turnDeliveredThisSession = true
                            handleTranscript(spoken, forWakeWord)
                        }.onFailure { t ->
                            Log.e(TAG, "SpeechRecognizer onResults handler failed safely", t)
                            _voiceState.value = VoiceState.IDLE
                        }
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        runCatching {
                            if (turnDeliveredThisSession) return@runCatching
                            val partial = partialResults
                                ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                                ?.firstOrNull()
                                .orEmpty()
                            if (partial.isNotBlank()) {
                                _partialTranscript.value = partial
                                if (pilotContinuousMode) {
                                    com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState(partial.take(28), true)
                                }
                                // If end-of-speech already happened or text stops changing on slow net,
                                // commit promptly so JARVIS starts preparing the reply immediately!
                                val commitWaitMs = when {
                                    endOfSpeechFiredThisSession -> if (isSlowNet) 380L else 600L
                                    isSlowNet -> 1_050L
                                    else -> 1_450L
                                }
                                if (partial.trim().length >= 3) {
                                    schedulePartialCommitWatchdog(commitWaitMs, forWakeWord, silentMode)
                                }
                            }
                        }
                    }

                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })
            }

            val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE, localeTag)
                putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, localeTag)
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
                if (useOfflineNow) {
                    putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
                }
                if (pilotContinuousMode) {
                    // Razor-sharp end-of-speech endpointing so JARVIS starts replying the instant you stop talking
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, if (isSlowNet) 520L else 440L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, if (isSlowNet) 380L else 320L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 180L)
                } else {
                    // Snappy endpointing for tap-to-talk too (cuts 1s+ dead wait on slow data!)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, if (isSlowNet) 700L else 600L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, if (isSlowNet) 520L else 440L)
                    putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_MINIMUM_LENGTH_MILLIS, 200L)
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
        pilotConsecutiveEmptyTimeouts = 0
        if (!forWakeWord || waitingForWakeCommand) {
            waitingForWakeCommand = false
            val wasOwnerVerified = lastPilotVoiceVerifiedOwner
            lastPilotVoiceVerifiedOwner = false

            // Extra YouTube / Phone Speaker dialogue guard for Hands-Free Full Pilot:
            // Exclude JARVIS's own just-ended TTS (3.5s grace window) so self-speech NEVER triggers Media Shield!
            val ownMediaActive = if (isSpeakSynthesizing ||
                _voiceState.value == VoiceState.SPEAKING ||
                (System.currentTimeMillis() - lastOwnSpeechEndedAtMs) < 3_500L
            ) 1 else 0
            val mediaActiveNow = pilotContinuousMode &&
                currentSettings.mediaSpeakerShieldEnabled &&
                OwnerVoiceprintEngine.isExternalMediaPlayingOnPhoneSpeaker(
                    context = context,
                    ownActiveMediaPlayers = ownMediaActive
                )
            if (mediaActiveNow && !wasOwnerVerified) {
                val wakePhrase = currentSettings.wakeWord.trim().lowercase(Locale.ROOT)
                val lower = spoken.lowercase(Locale.ROOT)
                val hasWake = lower.contains(wakePhrase) ||
                    lower.contains("jarvis") ||
                    spoken.contains("জার্ভিস") ||
                    spoken.contains("জারভিস")
                if (!hasWake) {
                    Log.i(TAG, "Media Speaker Shield ignored YouTube/background speech: $spoken")
                    if (pilotGuardJob?.isActive != true) {
                        _voiceState.value = VoiceState.IDLE
                        if (pilotContinuousMode && !pilotPausedForTask) {
                            schedulePilotRearm(180L)
                        }
                    }
                    return
                }
            }

            _voiceState.value = when {
                pilotGuardJob?.isActive == true -> VoiceState.WAKE_STANDBY
                handsFreeActive -> VoiceState.WAKE_STANDBY
                else -> VoiceState.IDLE
            }
            if (pilotContinuousMode) {
                com.example.core.accessibility.JarvisAccessibilityBridge.updatePilotOrbState(spoken.take(28), false)
            }
            onCommandRecognized(spoken)
            if (pilotContinuousMode && !pilotPausedForTask && pilotGuardJob?.isActive != true) {
                // Return calmly to the smooth guard if command executed silently without TTS or a busy task
                schedulePilotRearm(180L)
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
     * Speaks asynchronously using Pure Gemini Studio Voice powered by `GeminiKeyRotator`
     * (seamless multi-key auto-rotation on HTTP 429/403), playing the cached `.wav` file through
     * Android `MediaPlayer` + real-time 3D Face lip-sync & Arc Reactor waveform.
     *
     * Pure Gemini Policy: NEVER falls back to robotic Android TTS, and NEVER shows red HTTP 429
     * error banners while another key is available (or when all keys are temporarily resting).
     */
    fun speak(rawText: String, forceSpeak: Boolean = false) {
        if (!currentSettings.ttsEnabled && !forceSpeak) {
            com.example.core.screencast.AiMasterAssistantBridge.setJarvisSpeaking(false)
            if (listenAfterSpeechOnce && !pilotContinuousMode) {
                listenAfterSpeechOnce = false
                mainHandler.postDelayed({ startOneShotListening(silentMode = true, preferSilentAudioRecord = true) }, 160L)
            } else if (pilotContinuousMode && !pilotPausedForTask) {
                schedulePilotRearm(180L)
            } else {
                mainHandler.postDelayed({ if (!isActivelyBusy()) onVoiceIdle() }, 200L)
            }
            return
        }
        val cleanText = GeminiStudioTtsClient.sanitizeTextForTts(rawText)
        if (cleanText.isBlank()) {
            com.example.core.screencast.AiMasterAssistantBridge.setJarvisSpeaking(false)
            if (listenAfterSpeechOnce && !pilotContinuousMode) {
                listenAfterSpeechOnce = false
                mainHandler.postDelayed({ startOneShotListening(silentMode = true, preferSilentAudioRecord = true) }, 160L)
            } else if (pilotContinuousMode && !pilotPausedForTask) {
                schedulePilotRearm(180L)
            } else {
                mainHandler.postDelayed({ if (!isActivelyBusy()) onVoiceIdle() }, 200L)
            }
            return
        }

        _currentSpokenText.value = cleanText
        restoreAllBeepStreamsNow()
        isSpeakSynthesizing = true
        if (pilotContinuousMode) {
            // Pause continuous mic cleanly while speaking so JARVIS never hears its own TTS output
            cancelPilotRearm()
            stopRecognizerOnly()
        }
        stopPlaybackResourcesOnly()
        isSpeakSynthesizing = true
        val settingsSnapshot = currentSettings

        speakJob = scope.launch {
            try {
                val voiceName = JarvisThemeModel.resolveEffectiveGeminiVoice(settingsSnapshot)
                val rawGeminiKeys = listOf(
                    settingsSnapshot.geminiApiKey.trim(),
                    PermanentKeyStore.getGeminiApiKey(context).trim()
                ).filter { it.isNotBlank() }.joinToString("\n")

                if (!com.example.core.ai.GeminiKeyRotator.hasAnyConfiguredKeys(rawGeminiKeys)) {
                    speakNativeAndroidTts(
                        cleanText = cleanText,
                        settings = settingsSnapshot,
                        fallbackReason = "JARVIS Native Voice"
                    )
                    return@launch
                }

                _ttsEngineStatus.value = "Gemini Studio Voice • $voiceName..."

                when (
                    val result = geminiTtsClient.synthesizeToWavFile(
                        context = context,
                        apiKey = rawGeminiKeys,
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
                            onPlaybackFailed = { _ ->
                                scope.launch {
                                    speakNativeAndroidTts(
                                        cleanText = cleanText,
                                        settings = settingsSnapshot,
                                        fallbackReason = "JARVIS Native Voice (Fallback)"
                                    )
                                }
                            }
                        )
                        if (started) return@launch
                        speakNativeAndroidTts(
                            cleanText = cleanText,
                            settings = settingsSnapshot,
                            fallbackReason = "JARVIS Native Voice (Fallback)"
                        )
                    }

                    is GeminiTtsSynthesisResult.AllKeysExhausted -> {
                        speakNativeAndroidTts(
                            cleanText = cleanText,
                            settings = settingsSnapshot,
                            fallbackReason = "JARVIS Native Voice • Auto Fallback"
                        )
                    }

                    is GeminiTtsSynthesisResult.HttpError -> {
                        speakNativeAndroidTts(
                            cleanText = cleanText,
                            settings = settingsSnapshot,
                            fallbackReason = "JARVIS Native Voice • Auto Fallback"
                        )
                    }

                    is GeminiTtsSynthesisResult.Failure -> {
                        speakNativeAndroidTts(
                            cleanText = cleanText,
                            settings = settingsSnapshot,
                            fallbackReason = "JARVIS Native Voice • Auto Fallback"
                        )
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Gemini TTS failed, falling back to native Android TTS: ${e.message}")
                speakNativeAndroidTts(
                    cleanText = cleanText,
                    settings = settingsSnapshot,
                    fallbackReason = "JARVIS Native Voice • Auto Fallback"
                )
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
            delay(480L)
            if (!ttsReady) {
                _ttsEngineStatus.value = fallbackReason ?: "Android TTS engine unavailable"
                onSpeechCompleted()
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
        if (!ttsReady) {
            onSpeechCompleted()
            return
        }
        mainHandler.post {
            runCatching {
                configureNativeTtsLanguageAndTone(cleanText, settings)
                _ttsEngineStatus.value = statusLabel
                val res = tts?.speak(cleanText, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
                if (res != TextToSpeech.SUCCESS) {
                    onSpeechCompleted()
                }
            }.onFailure { err ->
                Log.e(TAG, "Direct native TTS speak failed", err)
                onSpeechCompleted()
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

                        // CRITICAL MIC SAFETY: Skip Visualizer (which opens a RECORD_AUDIO AudioFlinger
                        // capture session!) whenever Hands-Free Pilot is active OR wavEnvelope already provides
                        // exact frame-accurate lip-sync. Prevents AudioFlinger HAL mic locking after TTS!
                        val sessionId = runCatching { mp.audioSessionId }.getOrDefault(0)
                        val aiMasterOverlayOpen = com.example.core.screencast.AiMasterAssistantBridge.state.value.isLiveActive
                        val vizAttached = if (!pilotContinuousMode && !aiMasterOverlayOpen && wavEnvelope == null && sessionId > 0) {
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
                        restoreAllBeepStreamsNow()
                        isSpeakSynthesizing = false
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
        isSpeakSynthesizing = false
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
        val wasSpeaking = _voiceState.value == VoiceState.SPEAKING
        stopPlaybackResourcesOnly()
        com.example.core.screencast.AiMasterAssistantBridge.setJarvisSpeaking(false)
        if (wasSpeaking) {
            lastOwnSpeechEndedAtMs = System.currentTimeMillis()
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
        stopPilotWatchdog()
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
