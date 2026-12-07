package com.example.core.livesoul

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.util.Log
import androidx.core.content.ContextCompat
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.mood.DetectedMood
import com.example.core.voice.AssistantPersonality
import com.example.core.voice.JarvisVoiceDsp
import com.example.core.voice.VoiceDspProfile
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.AudioTranscriptionConfig
import com.google.firebase.ai.type.InlineData
import com.google.firebase.ai.type.InlineDataPart
import com.google.firebase.ai.type.LiveServerContent
import com.google.firebase.ai.type.LiveServerGoAway
import com.google.firebase.ai.type.LiveSession
import com.google.firebase.ai.type.PublicPreviewAPI
import com.google.firebase.ai.type.ResponseModality
import com.google.firebase.ai.type.SpeechConfig
import com.google.firebase.ai.type.Voice
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.liveGenerationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.sqrt

private const val TAG = "LiveSoulEngine"
private const val INPUT_SAMPLE_RATE = 16_000
private const val OUTPUT_SAMPLE_RATE = 24_000
private const val CONNECT_ATTEMPT_TIMEOUT_MS = 10_000L
private const val SETUP_COMPLETE_TIMEOUT_MS = 8_000L
private const val SPEECH_END_SILENCE_MS = 420L
private const val POST_PLAYBACK_ECHO_GUARD_MS = 220L
private const val PLAYBACK_IDLE_WATCHDOG_MS = 950L
private const val RESPONSE_NUDGE_WATCHDOG_MS = 2_200L
private const val WS_BACKPRESSURE_LIMIT_BYTES = 36_000L

// Ordered Gemini Live WebSocket fallback models (native audio first for lowest latency)
private val DIRECT_LIVE_MODEL_CHAIN = listOf(
    "models/gemini-2.5-flash-native-audio-preview-12-2025",
    "models/gemini-3.1-flash-live-preview",
    "models/gemini-2.5-flash-native-audio-preview-09-2025",
    "models/gemini-3.8-live"
)
private const val PRIMARY_LIVE_MODEL = "gemini-2.5-flash-native-audio-preview-12-2025"
private const val FALLBACK_LIVE_MODEL = "gemini-3.1-flash-live-preview"

/**
 * Bidirectional real-time native audio engine for Mark-LVII "Live Soul Mode".
 *
 * Uses Firebase AI Logic's Gemini Live API (`Firebase.ai.liveModel(...)`) with:
 * - 16kHz mono PCM capture (`AudioRecord` + hardware `AcousticEchoCanceler` & `NoiseSuppressor`)
 * - 24kHz mono PCM low-latency playback (`AudioTrack`)
 * - Instant natural barge-in (flushes playback buffer immediately on server interruption or sustained user speech)
 * - Real-time RMS amplitude telemetry synced to the HUD Arc Reactor & Holographic Avatar
 * - Optional soft ambient piano accompaniment for poetry recitations & empathy sessions
 */
@OptIn(PublicPreviewAPI::class)
class LiveSoulEngine(
    private val context: Context,
    private val onSessionEndedUnexpectedly: (String) -> Unit
) {
    private val engineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ambientPiano = AmbientPianoSynthesizer(engineScope)

    private val _state = MutableStateFlow(LiveSoulUiState())
    val state: StateFlow<LiveSoulUiState> = _state.asStateFlow()

    private val isRunning = AtomicBoolean(false)
    private val isMicPaused = AtomicBoolean(false)
    private val isJarvisPlayingAudio = AtomicBoolean(false)
    private val bargeInFlushed = AtomicBoolean(false)
    private val playbackEndedAtMs = AtomicLong(0L)
    private val bargeInTriggeredAtMs = AtomicLong(0L)

    private var sessionJob: Job? = null
    private var micJob: Job? = null
    private var receiveJob: Job? = null
    private var playbackJob: Job? = null

    private val audioRecordLock = Any()
    private val audioTrackLock = Any()
    private var activeSession: LiveSession? = null
    private var activeDirectSession: DirectGeminiLiveSession? = null
    @Volatile
    private var audioRecord: AudioRecord? = null
    @Volatile
    private var audioTrack: AudioTrack? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var automaticGainControl: AutomaticGainControl? = null
    private var playbackChannel: Channel<ByteArray>? = null
    private val voiceDsp = JarvisVoiceDsp(
        sampleRate = OUTPUT_SAMPLE_RATE,
        initialProfile = VoiceDspProfile.JARVIS_DEEP_ECHO
    )

    @Volatile
    private var noiseGateThreshold: Float = 0f

    private var previousAudioMode: Int? = null
    private var previousSpeakerphone: Boolean? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun updateNoiseGateThreshold(threshold: Float) {
        noiseGateThreshold = threshold.coerceIn(0f, 0.16f)
    }

    fun hasRecordAudioPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

    fun isNetworkAvailable(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    /**
     * Detects 2G, 3G, congested cellular, or low-upstream Wi-Fi so Live Soul automatically
     * halves upload bandwidth (8kHz PCM) and eliminates bufferbloat on slow mobile links.
     */
    private fun isLowBandwidthNetwork(): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return false
        val net = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(net) ?: return true
        val upKbps = caps.linkUpstreamBandwidthKbps
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        return if (isWifi) {
            upKbps in 1..2_000
        } else {
            // Cellular (2G / 3G / weak 4G / LTE): switch to 8kHz turbo mode unless strong high-speed upload is confirmed
            upKbps <= 0 || upKbps < 4_500
        }
    }

    /**
     * Clean 2:1 linear-average downsampler from 16kHz PCM16 mono to 8kHz PCM16 mono.
     * Cuts Live Soul upstream data in half (~16 KB/s only while speaking, 0 KB/s while idle).
     */
    private fun downsample16kTo8k(pcm16k: ByteArray): ByteArray {
        val inSamples = pcm16k.size / 2
        val outSamples = inSamples / 2
        if (outSamples <= 0) return pcm16k
        val inBuf = ByteBuffer.wrap(pcm16k).order(ByteOrder.LITTLE_ENDIAN)
        val out = ByteArray(outSamples * 2)
        val outBuf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until outSamples) {
            val s1 = inBuf.short.toInt()
            val s2 = inBuf.short.toInt()
            val avg = ((s1 + s2) shr 1).coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf.putShort(avg.toShort())
        }
        return out
    }

    fun setAmbientPianoEnabled(enabled: Boolean) {
        _state.update { it.copy(ambientPianoEnabled = enabled) }
        if (isRunning.get()) {
            if (enabled) {
                ambientPiano.setDucked(isJarvisPlayingAudio.get())
                ambientPiano.start()
            } else {
                ambientPiano.stop()
            }
        }
    }

    fun startSession(
        voicePresetId: String,
        languageMode: String,
        userCity: String,
        ambientPianoEnabled: Boolean,
        moodContext: DetectedMood? = null,
        directGeminiApiKey: String = "",
        personalityId: String = "FRIENDLY",
        silentAutoStart: Boolean = false,
        batteryPercent: Int = -1,
        pendingReminderCount: Int = 0,
        briefingSnippet: String = ""
    ) {
        if (!hasRecordAudioPermission()) {
            if (!silentAutoStart) {
                _state.update {
                    it.copy(
                        isActive = false,
                        status = LiveSoulStatus.ERROR,
                        errorMessage = "Microphone permission is required for Live Soul Mode."
                    )
                }
            }
            return
        }
        if (!isNetworkAvailable()) {
            if (!silentAutoStart) {
                _state.update {
                    it.copy(
                        isActive = false,
                        status = LiveSoulStatus.ERROR,
                        errorMessage = "No internet connection. Live Soul Mode requires an active network."
                    )
                }
            }
            return
        }

        val savedOrPassedKey = directGeminiApiKey.replace("\\s+".toRegex(), "")
            .ifBlank { com.example.data.PermanentKeyStore.getGeminiApiKey(context).replace("\\s+".toRegex(), "") }
        val resolvedApiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(savedOrPassedKey).replace("\\s+".toRegex(), "")
        val canUseFirebase = FirebaseSafeGuard.isFirebaseAvailable(context)
        if (resolvedApiKey.isBlank() && !canUseFirebase) {
            if (!silentAutoStart) {
                val hint = if (languageMode == "BN" || languageMode == "AUTO") {
                    "Live Soul চালু করতে Control ট্যাবে গিয়ে Direct Gemini API Key যুক্ত করুন।"
                } else {
                    "Add your Direct Gemini API Key in Control → LLM Brain to activate Gemini 3.8 Live."
                }
                _state.update {
                    it.copy(
                        isActive = false,
                        status = LiveSoulStatus.ERROR,
                        errorMessage = hint
                    )
                }
                onSessionEndedUnexpectedly(hint)
            }
            return
        }

        // Cleanly stop any previous session before connecting a fresh one
        if (isRunning.getAndSet(true)) {
            stopSessionInternal(notifyUnexpected = false, reason = null)
            isRunning.set(true)
        }
        isMicPaused.set(false)

        val resolvedVoice = voicePresetId.trim().ifBlank { "Charon" }
        val resolvedPersonality = AssistantPersonality.fromId(personalityId)
        val isBanglaPreferred = languageMode == "BN" || languageMode == "AUTO"
        val isFemaleOrGirlfriend = resolvedPersonality == AssistantPersonality.GIRLFRIEND ||
            resolvedVoice.equals("Leda", ignoreCase = true) ||
            resolvedVoice.equals("Achernar", ignoreCase = true) ||
            resolvedVoice.equals("Vindemiatrix", ignoreCase = true) ||
            resolvedVoice.equals("Aoede", ignoreCase = true) ||
            resolvedVoice.equals("Kore", ignoreCase = true) ||
            resolvedVoice.equals("Zephyr", ignoreCase = true) ||
            resolvedVoice.equals("Sulafat", ignoreCase = true)
        voiceDsp.setProfile(
            if (isFemaleOrGirlfriend) VoiceDspProfile.GIRLFRIEND_SOFT_SWEET
            else VoiceDspProfile.JARVIS_DEEP_ECHO
        )
        voiceDsp.reset()

        _state.value = LiveSoulUiState(
            isActive = true,
            status = LiveSoulStatus.CONNECTING,
            voicePreset = resolvedVoice,
            ambientPianoEnabled = ambientPianoEnabled,
            moodContext = moodContext,
            statusDetail = if (moodContext == DetectedMood.SAD_TIRED) {
                "Connecting empathetic Gemini 3.8 Live ($resolvedVoice • ${resolvedPersonality.displayName})..."
            } else {
                "Connecting Gemini 3.8 Live Audio ($resolvedVoice • ${resolvedPersonality.displayName})..."
            }
        )

        registerNetworkDropGuard()

        sessionJob = engineScope.launch {
            try {
                val systemPrompt = buildLiveSoulSystemPrompt(
                    languageMode = languageMode,
                    userCity = userCity,
                    moodContext = moodContext,
                    personality = resolvedPersonality
                )

                val directSession: DirectGeminiLiveSession?
                val firebaseSession: LiveSession?

                if (resolvedApiKey.isNotBlank()) {
                    directSession = connectDirectLiveWithFallback(
                        apiKey = resolvedApiKey,
                        voiceName = resolvedVoice,
                        systemPrompt = systemPrompt
                    )
                    firebaseSession = null
                } else {
                    directSession = null
                    firebaseSession = connectWithModelFallback(
                        voiceName = resolvedVoice,
                        systemPrompt = systemPrompt
                    )
                }

                if (!isRunning.get() || !isActive) {
                    runCatching { directSession?.close() }
                    runCatching { firebaseSession?.close() }
                    return@launch
                }

                activeDirectSession = directSession
                activeSession = firebaseSession
                // Guarantee background wake-word SpeechRecognizer is 100% destroyed before opening AudioRecord
                if (com.example.core.voice.JarvisWakeWordService.releaseMicrophoneSync(context)) {
                    delay(150L)
                }
                configureCommunicationAudioRouting()
                initAudioHardware()

                if (ambientPianoEnabled) {
                    ambientPiano.setDucked(false)
                    ambientPiano.start()
                }

                _state.update {
                    it.copy(
                        isActive = true,
                        status = LiveSoulStatus.LISTENING,
                        statusDetail = "LIVE SOUL ACTIVE • EMOTIONAL AUDIO",
                        errorMessage = null
                    )
                }

                val outChannel = Channel<ByteArray>(capacity = Channel.UNLIMITED)
                playbackChannel = outChannel

                playbackJob = launch(Dispatchers.IO) { runAudioPlaybackLoop(outChannel) }
                if (directSession != null) {
                    receiveJob = launch(Dispatchers.IO) { runDirectServerReceiveLoop(directSession, outChannel) }
                    micJob = launch(Dispatchers.IO) { runMicrophoneCaptureLoop(firebaseSession = null, directSession = directSession) }
                } else if (firebaseSession != null) {
                    receiveJob = launch(Dispatchers.IO) { runServerReceiveLoop(firebaseSession, outChannel) }
                    micJob = launch(Dispatchers.IO) { runMicrophoneCaptureLoop(firebaseSession = firebaseSession, directSession = null) }
                }

                // Immediately after setupComplete + audio ready, send a fresh, non-repeating Living Mind greeting turn
                launch(Dispatchers.IO) {
                    if (!isRunning.get() || isMicPaused.get()) return@launch
                    val openingNudge = buildDynamicLivingGreetingPrompt(
                        isBanglaPreferred = isBanglaPreferred,
                        userCity = userCity,
                        moodContext = moodContext,
                        personality = resolvedPersonality,
                        batteryPercent = batteryPercent,
                        pendingReminderCount = pendingReminderCount,
                        briefingSnippet = briefingSnippet
                    )
                    runCatching {
                        directSession?.sendTextTurn(openingNudge)
                            ?: firebaseSession?.send(openingNudge, turnComplete = true)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Live Soul session connection failed", e)
                val rawMsg = e.localizedMessage.orEmpty()
                val userMsg = when {
                    e is LiveWebSocketException -> e.message ?: formatLiveErrorMessage(e.code, e.rawReason)
                    rawMsg.contains("FirebaseApp", ignoreCase = true) ->
                        "Add your Direct Gemini API Key in Control → LLM Brain to activate Live Soul Mode."
                    else -> formatLiveErrorMessage(null, rawMsg.ifBlank { "Check your Gemini API key or internet connection." })
                }
                // Always reset immediately out of CONNECTING and display exact Live Error code/reason on HUD
                stopSessionInternal(notifyUnexpected = true, reason = userMsg)
            }
        }
    }

    /**
     * Silently pauses/mutes the microphone and stops any currently playing AI audio without
     * playing any beep or tearing down the live state (used on manual Pause, tab switch, or typing).
     */
    fun pauseListening(reason: String = "Paused • Tap to Resume") {
        if (!isRunning.get()) return
        if (isMicPaused.getAndSet(true)) return
        bargeInFlushed.set(true)
        flushPlaybackImmediately("Paused silently")
        synchronized(audioRecordLock) {
            runCatching {
                audioRecord?.let { rec ->
                    if (rec.state == AudioRecord.STATE_INITIALIZED &&
                        rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
                    ) {
                        rec.stop()
                    }
                }
            }
        }
        ambientPiano.stop()
        _state.update {
            if (it.isActive) {
                it.copy(
                    status = LiveSoulStatus.PAUSED,
                    inputAmplitude = 0f,
                    outputAmplitude = 0f,
                    isUserVoiceDetected = false,
                    isAwaitingReply = false,
                    statusDetail = reason
                )
            } else it
        }
    }

    /**
     * Silently resumes microphone streaming if the Live Soul WebSocket is still alive.
     * Returns true if resumed cleanly in-place, or false if the session needs a fresh connect.
     */
    fun resumeListening(): Boolean {
        if (!isRunning.get()) return false
        val hasTransport = activeDirectSession != null || activeSession != null
        val started = synchronized(audioRecordLock) {
            val rec = audioRecord
            if (!hasTransport || rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                false
            } else {
                bargeInFlushed.set(false)
                runCatching {
                    if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        rec.startRecording()
                    }
                    true
                }.getOrDefault(false)
            }
        }
        if (!started) return false

        isMicPaused.set(false)
        if (_state.value.ambientPianoEnabled) {
            ambientPiano.setDucked(false)
            ambientPiano.start()
        }
        _state.update {
            if (it.isActive) {
                it.copy(
                    status = LiveSoulStatus.LISTENING,
                    statusDetail = "LIVE SOUL ACTIVE • LISTENING"
                )
            } else it
        }
        return true
    }

    fun stopSession(reason: String? = null) {
        stopSessionInternal(notifyUnexpected = false, reason = reason)
    }

    private suspend fun connectDirectLiveWithFallback(
        apiKey: String,
        voiceName: String,
        systemPrompt: String
    ): DirectGeminiLiveSession {
        var lastErr: Exception? = null
        for ((index, modelPath) in DIRECT_LIVE_MODEL_CHAIN.withIndex()) {
            if (!isRunning.get()) throw CancellationException("Live Soul cancelled while connecting")
            val shortModel = modelPath.removePrefix("models/")
            if (index > 0) {
                _state.update {
                    if (it.isActive) it.copy(statusDetail = "Switching Live channel ($shortModel)...") else it
                }
            }
            try {
                return DirectGeminiLiveSession.connect(
                    apiKey = apiKey,
                    modelName = modelPath,
                    voiceName = voiceName,
                    systemPrompt = systemPrompt,
                    includeRealtimeInputConfig = true,
                    disableThinkingBudget = true,
                    connectTimeoutMs = CONNECT_ATTEMPT_TIMEOUT_MS,
                    setupCompleteTimeoutMs = SETUP_COMPLETE_TIMEOUT_MS
                )
            } catch (e: CancellationException) {
                throw e
            } catch (err: LiveWebSocketException) {
                lastErr = err
                Log.w(TAG, "Direct Live ($modelPath) failed [code=${err.code}]: ${err.rawReason}")
                // If model rejected thinkingConfig or realtimeInputConfig with WebSocket code 1007,
                // progressively strip optional setup fields on the SAME fast model before falling back.
                if (err.code == 1007 && isRunning.get()) {
                    Log.w(TAG, "Retrying $modelPath without thinkingConfig after code 1007")
                    try {
                        return DirectGeminiLiveSession.connect(
                            apiKey = apiKey,
                            modelName = modelPath,
                            voiceName = voiceName,
                            systemPrompt = systemPrompt,
                            includeRealtimeInputConfig = true,
                            disableThinkingBudget = false,
                            connectTimeoutMs = CONNECT_ATTEMPT_TIMEOUT_MS,
                            setupCompleteTimeoutMs = SETUP_COMPLETE_TIMEOUT_MS
                        )
                    } catch (retryCancel: CancellationException) {
                        throw retryCancel
                    } catch (retryErr: LiveWebSocketException) {
                        lastErr = retryErr
                        if (retryErr.code == 1007 && isRunning.get()) {
                            Log.w(TAG, "Retrying $modelPath with minimal setup after second 1007")
                            try {
                                return DirectGeminiLiveSession.connect(
                                    apiKey = apiKey,
                                    modelName = modelPath,
                                    voiceName = voiceName,
                                    systemPrompt = systemPrompt,
                                    includeRealtimeInputConfig = false,
                                    disableThinkingBudget = false,
                                    connectTimeoutMs = CONNECT_ATTEMPT_TIMEOUT_MS,
                                    setupCompleteTimeoutMs = SETUP_COMPLETE_TIMEOUT_MS
                                )
                            } catch (minCancel: CancellationException) {
                                throw minCancel
                            } catch (minErr: Exception) {
                                lastErr = minErr
                                Log.w(TAG, "Direct Live ($modelPath minimal setup) failed: ${minErr.message}")
                            }
                        }
                    } catch (retryErr: Exception) {
                        lastErr = retryErr
                        Log.w(TAG, "Direct Live ($modelPath without thinkingConfig) failed: ${retryErr.message}")
                    }
                }
            } catch (err: Exception) {
                lastErr = err
                Log.w(TAG, "Direct Live model ($modelPath) failed: ${err.message}")
            }
        }
        throw lastErr ?: LiveWebSocketException(null, "All Gemini Live channels failed to respond.")
    }

    private suspend fun connectWithModelFallback(
        voiceName: String,
        systemPrompt: String
    ): LiveSession {
        if (!FirebaseSafeGuard.isFirebaseAvailable(context)) {
            throw LiveWebSocketException(401, "Add your Direct Gemini API Key in Control → LLM Brain to activate Live Soul Mode.")
        }
        val config = liveGenerationConfig {
            temperature = 0.85f
            responseModality = ResponseModality.AUDIO
            speechConfig = SpeechConfig(voice = Voice(voiceName))
            inputAudioTranscription = AudioTranscriptionConfig()
            outputAudioTranscription = AudioTranscriptionConfig()
        }
        val sysContent = content { text(systemPrompt) }

        return try {
            withTimeout(CONNECT_ATTEMPT_TIMEOUT_MS) {
                Firebase.ai.liveModel(
                    modelName = PRIMARY_LIVE_MODEL,
                    generationConfig = config,
                    systemInstruction = sysContent
                ).connect()
            }
        } catch (primaryErr: Exception) {
            if (primaryErr is CancellationException) throw primaryErr
            Log.w(TAG, "Primary live model ($PRIMARY_LIVE_MODEL) failed, trying fallback ($FALLBACK_LIVE_MODEL)", primaryErr)
            _state.update {
                it.copy(statusDetail = "Switching to native-audio fallback channel...")
            }
            withTimeout(CONNECT_ATTEMPT_TIMEOUT_MS) {
                Firebase.ai.liveModel(
                    modelName = FALLBACK_LIVE_MODEL,
                    generationConfig = config,
                    systemInstruction = sysContent
                ).connect()
            }
        }
    }

    @SuppressLint("MissingPermission")
    private fun initAudioHardware() {
        val minRecBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        // Prefer VOICE_RECOGNITION first: delivers crisp, well-leveled 16kHz PCM across Xiaomi/MIUI/Samsung
        // while AudioManager stays in MODE_NORMAL for full-volume USAGE_MEDIA loudspeaker output.
        val audioSources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC
        )
        var record: AudioRecord? = null
        for (source in audioSources) {
            val candidate = runCatching {
                AudioRecord(
                    source,
                    INPUT_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minRecBuf * 2
                )
            }.getOrNull()
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                record = candidate
                break
            }
            candidate?.release()
        }
        if (record == null) {
            throw IllegalStateException("AudioRecord failed to initialize at 16kHz PCM.")
        }
        audioRecord = record

        // Attach hardware Acoustic Echo Canceler, Noise Suppressor & Automatic Gain Control
        val sessionId = record.audioSessionId
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                echoCanceler = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sessionId)?.apply { enabled = true }
            }
        }
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                automaticGainControl = AutomaticGainControl.create(sessionId)?.apply { enabled = true }
            }
        }

        val track = createPlaybackTrack()

        synchronized(audioTrackLock) {
            // Release any lingering prior track safely before assigning the new one
            val oldTrack = audioTrack
            audioTrack = track
            if (oldTrack != null && oldTrack !== track) {
                releaseAudioTrackSafely(oldTrack)
            }
            // Do NOT call track.play() while the buffer is empty — play() starts cleanly
            // inside runAudioPlaybackLoop() as soon as the first 24kHz PCM chunk arrives.
        }
        synchronized(audioRecordLock) {
            runCatching { record.startRecording() }
        }
    }

    /**
     * Builds a rock-solid 24kHz mono PCM AudioTrack using the standard AudioFlinger mixer
     * (avoiding FastMixer PERFORMANCE_MODE_LOW_LATENCY shared-memory cblk wraparound bugs
     * on emulators and OEM HALs) with a generous frame-aligned 4x stream buffer.
     */
    private fun createPlaybackTrack(): AudioTrack {
        val rawMinPlayBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(4_096)
        // Generous 4x buffer (>= 16KB) aligned to 64-byte frame boundary prevents cblk underrun/corruption
        val alignedBufBytes = ((maxOf(rawMinPlayBuf * 4, 16_384) + 63) / 64) * 64

        val attrs = AudioAttributes.Builder()
            .setUsage(AudioAttributes.USAGE_MEDIA)
            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
            .build()
        val format = AudioFormat.Builder()
            .setSampleRate(OUTPUT_SAMPLE_RATE)
            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
            .build()

        val builder = AudioTrack.Builder()
            .setAudioAttributes(attrs)
            .setAudioFormat(format)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(alignedBufBytes)
        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_NONE)
        }
        return builder.build()
    }

    private fun releaseAudioTrackSafely(track: AudioTrack) {
        runCatching {
            if (track.state == AudioTrack.STATE_INITIALIZED) {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.pause()
                    track.flush()
                } else if (track.playState == AudioTrack.PLAYSTATE_PAUSED) {
                    track.flush()
                }
            }
        }
        runCatching { track.release() }
    }

    private suspend fun runMicrophoneCaptureLoop(
        firebaseSession: LiveSession?,
        directSession: DirectGeminiLiveSession?
    ) {
        val record = audioRecord ?: return
        // Crisp 80ms PCM chunk at 16kHz 16-bit mono = 1280 samples = 2560 bytes
        // Reduces WebSocket JSON framing overhead by 25% while maintaining instant voice-lock response
        val frameBytes = ByteArray(2560)
        val silentFrame = ByteArray(2560)
        val preRollQueue = ArrayDeque<ByteArray>(2)

        var ambientNoiseFloor = 0.007f
        var consecutiveSpeechFrames = 0
        var sustainedBargeInFrames = 0
        var userSpeakingTurnActive = false
        var lastUserVoiceAtMs = 0L
        var awaitingReplySinceMs = 0L
        var reNudgedThisTurn = false
        var lowBandwidthMode = isLowBandwidthNetwork()
        var lastNetworkCheckMs = System.currentTimeMillis()
        _state.update { if (it.isActive) it.copy(isLowBandwidthMode = lowBandwidthMode) else it }

        suspend fun sendPcmFrame(pcm: ByteArray, isCriticalTail: Boolean = false) {
            if (directSession != null) {
                // Backpressure guard: on 2G/congested 3G, never let queued frames accumulate into multi-second lag!
                if (!isCriticalTail && directSession.queueSizeBytes() > WS_BACKPRESSURE_LIMIT_BYTES) {
                    return
                }
                if (lowBandwidthMode) {
                    directSession.sendAudioPcm(downsample16kTo8k(pcm), sampleRateHz = 8_000)
                } else {
                    directSession.sendAudioPcm(pcm, sampleRateHz = 16_000)
                }
            } else {
                firebaseSession?.sendAudioRealtime(InlineData(pcm, "audio/pcm;rate=16000"))
            }
        }

        try {
            while (isRunning.get() && engineScope.isActive) {
                if (isMicPaused.get()) {
                    consecutiveSpeechFrames = 0
                    sustainedBargeInFrames = 0
                    userSpeakingTurnActive = false
                    lastUserVoiceAtMs = 0L
                    awaitingReplySinceMs = 0L
                    reNudgedThisTurn = false
                    preRollQueue.clear()
                    delay(40L)
                    continue
                }
                val readCount = synchronized(audioRecordLock) {
                    val activeRec = audioRecord
                    if (!isRunning.get() || isMicPaused.get() || activeRec !== record ||
                        activeRec.state != AudioRecord.STATE_INITIALIZED ||
                        activeRec.recordingState != AudioRecord.RECORDSTATE_RECORDING
                    ) {
                        0
                    } else {
                        runCatching { activeRec.read(frameBytes, 0, frameBytes.size, AudioRecord.READ_NON_BLOCKING) }
                            .getOrDefault(-1)
                    }
                }
                if (readCount <= 0) {
                    delay(12L)
                    continue
                }
                if (isMicPaused.get()) continue

                val nowMs = System.currentTimeMillis()
                // Periodically adapt between 8kHz Turbo (2G/3G/weak 4G) and 16kHz HD (strong 4G/5G/Wi-Fi)
                if (nowMs - lastNetworkCheckMs >= 4_000L) {
                    lastNetworkCheckMs = nowMs
                    val updatedLowBw = isLowBandwidthNetwork()
                    if (updatedLowBw != lowBandwidthMode) {
                        lowBandwidthMode = updatedLowBw
                        _state.update { if (it.isActive) it.copy(isLowBandwidthMode = updatedLowBw) else it }
                    }
                }

                val chunk = if (readCount == frameBytes.size) frameBytes.copyOf() else frameBytes.copyOf(readCount)
                val rawRms = computeRawPcm16Rms(chunk)
                val visualRms = (rawRms * 4.8f).coerceIn(0f, 1f)
                val manualGate = noiseGateThreshold

                // While JARVIS is actively speaking out the main loudspeaker, guard against speaker bleed self-interrupting
                if (isJarvisPlayingAudio.get()) {
                    awaitingReplySinceMs = 0L
                    reNudgedThisTurn = false
                    userSpeakingTurnActive = false
                    consecutiveSpeechFrames = 0
                    preRollQueue.clear()

                    // Require strong, unmistakable close human speech over speaker playback to barge in
                    val bargeThreshold = maxOf(0.26f, manualGate * 2.3f)
                    if (rawRms > bargeThreshold) {
                        sustainedBargeInFrames++
                        if (sustainedBargeInFrames >= 5 && bargeInFlushed.compareAndSet(false, true)) {
                            bargeInTriggeredAtMs.set(nowMs)
                            flushPlaybackImmediately("User interrupted")
                            userSpeakingTurnActive = true
                            lastUserVoiceAtMs = nowMs
                            sendPcmFrame(applySoftVoiceGain(chunk, rawRms))
                        }
                    } else {
                        sustainedBargeInFrames = 0
                    }
                    _state.update {
                        if (isMicPaused.get()) it else it.copy(
                            inputAmplitude = if (rawRms > bargeThreshold * 0.6f) visualRms else 0f,
                            isUserVoiceDetected = false,
                            isAwaitingReply = false
                        )
                    }
                    continue
                } else {
                    sustainedBargeInFrames = 0
                }

                // Short echo decay guard right after JARVIS finishes speaking (ZERO idle bytes sent!)
                val sincePlaybackEnd = nowMs - playbackEndedAtMs.get()
                if (playbackEndedAtMs.get() > 0L && sincePlaybackEnd in 0 until POST_PLAYBACK_ECHO_GUARD_MS) {
                    preRollQueue.clear()
                    continue
                }

                // Ultra-responsive adaptive speech threshold so Iron Man light triggers instantaneously on voice
                val dynamicFloorThreshold = (ambientNoiseFloor * 2.15f).coerceIn(0.009f, 0.075f)
                val speechStartThreshold = maxOf(manualGate, dynamicFloorThreshold)
                val speechKeepThreshold = maxOf(manualGate * 0.72f, dynamicFloorThreshold * 0.68f, 0.007f)

                val isVoiceFrame = if (userSpeakingTurnActive) {
                    rawRms >= speechKeepThreshold
                } else {
                    rawRms >= speechStartThreshold
                }

                if (isVoiceFrame) {
                    consecutiveSpeechFrames++
                    lastUserVoiceAtMs = nowMs
                } else {
                    consecutiveSpeechFrames = 0
                    // Track ambient room noise floor ONLY during genuinely quiet non-speech frames
                    if (!userSpeakingTurnActive) {
                        ambientNoiseFloor = (ambientNoiseFloor * 0.93f + rawRms * 0.07f).coerceIn(0.003f, 0.038f)
                    }
                }

                // Maintain 160ms (2 frames) pre-roll buffer so the very first syllable is never clipped
                if (!userSpeakingTurnActive) {
                    if (preRollQueue.size >= 2) preRollQueue.removeFirst()
                    preRollQueue.addLast(chunk)
                }

                // Lock onto user speech immediately on 1st clear voice frame (or 2nd soft frame)
                val instantStrongSpeech = isVoiceFrame && rawRms >= speechStartThreshold * 1.15f
                var startedSpeakingNow = false
                if (!userSpeakingTurnActive && (instantStrongSpeech || consecutiveSpeechFrames >= 2)) {
                    userSpeakingTurnActive = true
                    awaitingReplySinceMs = 0L
                    reNudgedThisTurn = false
                    startedSpeakingNow = true
                    _state.update {
                        if (it.isActive && !isMicPaused.get()) {
                            it.copy(
                                status = LiveSoulStatus.LISTENING,
                                isUserVoiceDetected = true,
                                isAwaitingReply = false,
                                statusDetail = "শুনছি স্যার... (HEARING YOU)"
                            )
                        } else it
                    }
                }

                val silenceAfterSpeechMs = if (userSpeakingTurnActive && lastUserVoiceAtMs > 0L) {
                    nowMs - lastUserVoiceAtMs
                } else 0L

                val endedSpeakingNow = userSpeakingTurnActive && silenceAfterSpeechMs >= SPEECH_END_SILENCE_MS

                _state.update {
                    if (isMicPaused.get()) it else it.copy(
                        inputAmplitude = if (userSpeakingTurnActive || isVoiceFrame) visualRms else 0f,
                        outputAmplitude = 0f,
                        isUserVoiceDetected = (userSpeakingTurnActive && !endedSpeakingNow) || isVoiceFrame
                    )
                }

                try {
                    when {
                        startedSpeakingNow -> {
                            // Flush pre-roll + current voice chunk with gentle gain normalization
                            while (preRollQueue.isNotEmpty()) {
                                val pre = preRollQueue.removeFirst()
                                sendPcmFrame(applySoftVoiceGain(pre, computeRawPcm16Rms(pre)))
                            }
                            sendPcmFrame(applySoftVoiceGain(chunk, rawRms))
                        }

                        endedSpeakingNow -> {
                            // User finished speaking! Send 2 crisp digital silence tail frames + official audioStreamEnd
                            // so Gemini Live finalizes VAD immediately with zero queued backlog!
                            repeat(2) {
                                sendPcmFrame(silentFrame, isCriticalTail = true)
                            }
                            directSession?.sendAudioStreamEnd()
                            userSpeakingTurnActive = false
                            consecutiveSpeechFrames = 0
                            lastUserVoiceAtMs = 0L
                            preRollQueue.clear()
                            awaitingReplySinceMs = nowMs
                            reNudgedThisTurn = false
                            _state.update {
                                if (it.isActive && !isMicPaused.get()) {
                                    it.copy(
                                        status = LiveSoulStatus.LISTENING,
                                        inputAmplitude = 0f,
                                        isUserVoiceDetected = false,
                                        isAwaitingReply = true,
                                        statusDetail = "⚡ উত্তর আসছে..."
                                    )
                                } else it
                            }
                        }

                        userSpeakingTurnActive -> {
                            // Active user speech (or brief word gap): stream clean voice PCM
                            val outbound = if (isVoiceFrame) {
                                applySoftVoiceGain(chunk, rawRms)
                            } else {
                                attenuatePcm(chunk, 0.22f)
                            }
                            sendPcmFrame(outbound)
                        }

                        else -> {
                            // CRITICAL 2G/3G/4G FIX: ZERO BYTES uploaded while idle!
                            // Eliminates the 15-30s OkHttp WebSocket bufferbloat caused by streaming continuous silence.
                            if (awaitingReplySinceMs > 0L) {
                                val waitedMs = nowMs - awaitingReplySinceMs
                                if (waitedMs >= RESPONSE_NUDGE_WATCHDOG_MS && !reNudgedThisTurn) {
                                    reNudgedThisTurn = true
                                    directSession?.sendAudioStreamEnd()
                                } else if (waitedMs >= 8_500L) {
                                    awaitingReplySinceMs = 0L
                                    reNudgedThisTurn = false
                                    _state.update {
                                        if (it.isActive && !isMicPaused.get() && it.status == LiveSoulStatus.LISTENING) {
                                            it.copy(
                                                isAwaitingReply = false,
                                                statusDetail = "LIVE SOUL ACTIVE • LISTENING"
                                            )
                                        } else it
                                    }
                                }
                            }
                        }
                    }
                } catch (sendErr: Exception) {
                    if (sendErr is CancellationException) throw sendErr
                    if (isRunning.get()) {
                        Log.w(TAG, "Audio stream send interrupted: ${sendErr.localizedMessage}")
                        stopSessionInternal(
                            notifyUnexpected = true,
                            reason = "Live Soul connection interrupted. Tap LIVE SOUL to reconnect."
                        )
                    }
                    break
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.e(TAG, "Microphone capture loop failed", t)
            if (isRunning.get()) {
                stopSessionInternal(
                    notifyUnexpected = true,
                    reason = "Microphone stream error: ${t.localizedMessage ?: "Session closed."}"
                )
            }
        }
    }

    /**
     * Gentle distortion-free software gain normalization for quieter Android microphones (e.g. MIUI/HyperOS)
     * so Gemini Live always receives crisp, high-intelligibility 16kHz voice PCM.
     */
    private fun applySoftVoiceGain(pcm: ByteArray, rawRms: Float): ByteArray {
        val gain = when {
            rawRms <= 0.002f -> 1.0f
            rawRms < 0.035f -> 2.4f
            rawRms < 0.08f -> 1.65f
            rawRms < 0.14f -> 1.25f
            else -> 1.0f
        }
        if (gain <= 1.01f) return pcm
        val out = ByteArray(pcm.size)
        val inBuf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        val outBuf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        val samples = pcm.size / 2
        for (i in 0 until samples) {
            val s = (inBuf.short.toFloat() * gain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf.putShort(s.toShort())
        }
        return out
    }

    private fun attenuatePcm(pcm: ByteArray, factor: Float): ByteArray {
        val out = ByteArray(pcm.size)
        val inBuf = ByteBuffer.wrap(pcm).order(ByteOrder.LITTLE_ENDIAN)
        val outBuf = ByteBuffer.wrap(out).order(ByteOrder.LITTLE_ENDIAN)
        val samples = pcm.size / 2
        for (i in 0 until samples) {
            val s = (inBuf.short.toFloat() * factor).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            outBuf.putShort(s.toShort())
        }
        return out
    }

    private suspend fun runDirectServerReceiveLoop(
        directSession: DirectGeminiLiveSession,
        outChannel: Channel<ByteArray>
    ) {
        val userTranscriptBuilder = StringBuilder()
        val jarvisTranscriptBuilder = StringBuilder()

        try {
            for (event in directSession.events) {
                if (!isRunning.get()) break
                when (event) {
                    is LiveTransportEvent.ServerTurn -> {
                        if (event.interrupted) {
                            flushPlaybackImmediately("Barge-in detected")
                            jarvisTranscriptBuilder.clear()
                        }
                        event.inputTranscript?.let { inText ->
                            if (userTranscriptBuilder.length > 220) userTranscriptBuilder.clear()
                            userTranscriptBuilder.append(inText)
                            _state.update {
                                it.copy(liveUserTranscript = userTranscriptBuilder.toString().trim())
                            }
                        }
                        event.outputTranscript?.let { outText ->
                            if (jarvisTranscriptBuilder.length > 320) jarvisTranscriptBuilder.clear()
                            jarvisTranscriptBuilder.append(outText)
                            _state.update {
                                it.copy(liveJarvisTranscript = jarvisTranscriptBuilder.toString().trim())
                            }
                        }
                        for (pcm in event.pcmAudioChunks) {
                            if (pcm.isNotEmpty()) {
                                bargeInFlushed.set(false)
                                _state.update { if (it.isAwaitingReply) it.copy(isAwaitingReply = false) else it }
                                outChannel.trySend(pcm)
                            }
                        }
                        if (event.turnComplete) {
                            userTranscriptBuilder.clear()
                            outChannel.trySend(END_OF_TURN_MARKER)
                        }
                    }

                    is LiveTransportEvent.GoAway -> {
                        stopSessionInternal(
                            notifyUnexpected = true,
                            reason = "Live Soul session time limit reached. Returned cleanly to standard JARVIS mode."
                        )
                        break
                    }

                    is LiveTransportEvent.Disconnected -> {
                        if (isRunning.get()) {
                            stopSessionInternal(
                                notifyUnexpected = true,
                                reason = event.error ?: "Live Error: WebSocket stream closed."
                            )
                        }
                        break
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Direct Live receive loop error", e)
            if (isRunning.get()) {
                stopSessionInternal(
                    notifyUnexpected = true,
                    reason = "Live Soul stream disconnected (${e.localizedMessage ?: "network lost"})."
                )
            }
        }
    }

    private suspend fun runServerReceiveLoop(
        session: LiveSession,
        outChannel: Channel<ByteArray>
    ) {
        val userTranscriptBuilder = StringBuilder()
        val jarvisTranscriptBuilder = StringBuilder()

        try {
            session.receive().collect { serverMessage ->
                if (!isRunning.get()) return@collect

                when (serverMessage) {
                    is LiveServerContent -> {
                        // Server-confirmed natural barge-in: immediately halt and flush audio output!
                        if (serverMessage.interrupted) {
                            flushPlaybackImmediately("Barge-in detected")
                            jarvisTranscriptBuilder.clear()
                        }

                        // Capture user speech transcription if provided
                        serverMessage.inputTranscription?.text?.let { inText ->
                            if (inText.isNotBlank()) {
                                if (userTranscriptBuilder.length > 220) userTranscriptBuilder.clear()
                                userTranscriptBuilder.append(inText)
                                _state.update {
                                    it.copy(liveUserTranscript = userTranscriptBuilder.toString().trim())
                                }
                            }
                        }

                        // Capture JARVIS expressive speech transcription if provided
                        serverMessage.outputTranscription?.text?.let { outText ->
                            if (outText.isNotBlank()) {
                                if (jarvisTranscriptBuilder.length > 320) jarvisTranscriptBuilder.clear()
                                jarvisTranscriptBuilder.append(outText)
                                _state.update {
                                    it.copy(liveJarvisTranscript = jarvisTranscriptBuilder.toString().trim())
                                }
                            }
                        }

                        // Extract native 24kHz PCM audio parts and stream to AudioTrack channel
                        val parts = serverMessage.content?.parts.orEmpty()
                        for (part in parts) {
                            if (part is InlineDataPart && part.mimeType.startsWith("audio/", ignoreCase = true)) {
                                val pcm = part.inlineData
                                if (pcm.isNotEmpty()) {
                                    bargeInFlushed.set(false)
                                    _state.update { if (it.isAwaitingReply) it.copy(isAwaitingReply = false) else it }
                                    outChannel.trySend(pcm)
                                }
                            }
                        }

                        if (serverMessage.turnComplete) {
                            userTranscriptBuilder.clear()
                            // Drain finish will naturally return status to LISTENING once queued PCM finishes playing
                            outChannel.trySend(END_OF_TURN_MARKER)
                        }
                    }

                    is LiveServerGoAway -> {
                        Log.w(TAG, "Live Soul received LiveServerGoAway")
                        stopSessionInternal(
                            notifyUnexpected = true,
                            reason = "Live Soul session time limit reached. Returned cleanly to standard JARVIS mode."
                        )
                    }

                    else -> Unit
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Live Soul receive loop closed with error", e)
            if (isRunning.get()) {
                stopSessionInternal(
                    notifyUnexpected = true,
                    reason = "Live Soul stream disconnected (${e.localizedMessage ?: "network lost"})."
                )
            }
        }
    }

    private suspend fun runAudioPlaybackLoop(outChannel: Channel<ByteArray>) {
        if (synchronized(audioTrackLock) { audioTrack } == null) return
        try {
            while (isRunning.get() && engineScope.isActive) {
                val chunk = if (isJarvisPlayingAudio.get()) {
                    // Safety watchdog: if server finishes audio without sending turnComplete,
                    // release speaking state after 1.1s so microphone is NEVER permanently locked!
                    val next = withTimeoutOrNull(PLAYBACK_IDLE_WATCHDOG_MS) {
                        outChannel.receiveCatching().getOrNull()
                    }
                    if (next == null) {
                        if (outChannel.isClosedForReceive) break
                        isJarvisPlayingAudio.set(false)
                        playbackEndedAtMs.set(System.currentTimeMillis())
                        ambientPiano.setDucked(false)
                        _state.update {
                            if (it.isActive && !isMicPaused.get()) {
                                it.copy(
                                    status = LiveSoulStatus.LISTENING,
                                    outputAmplitude = 0f,
                                    statusDetail = "LIVE SOUL ACTIVE • LISTENING"
                                )
                            } else it
                        }
                        continue
                    }
                    next
                } else {
                    outChannel.receiveCatching().getOrNull() ?: break
                }

                if (!isRunning.get()) break

                if (chunk === END_OF_TURN_MARKER) {
                    isJarvisPlayingAudio.set(false)
                    playbackEndedAtMs.set(System.currentTimeMillis())
                    ambientPiano.setDucked(false)
                    voiceDsp.reset()
                    _state.update {
                        if (it.isActive && !isMicPaused.get()) {
                            it.copy(
                                status = LiveSoulStatus.LISTENING,
                                outputAmplitude = 0f,
                                statusDetail = "LIVE SOUL ACTIVE • LISTENING"
                            )
                        } else it
                    }
                    continue
                }

                // Auto-clear stale barge-in flag after 350ms so a brand-new server reply is NEVER dropped silently
                if (bargeInFlushed.get() && (System.currentTimeMillis() - bargeInTriggeredAtMs.get()) > 350L) {
                    bargeInFlushed.set(false)
                }
                if (bargeInFlushed.get() || isMicPaused.get()) continue

                isJarvisPlayingAudio.set(true)
                ambientPiano.setDucked(true)

                val amp = computePcm16Rms(chunk)
                _state.update {
                    if (it.isActive && !isMicPaused.get()) {
                        it.copy(
                            status = LiveSoulStatus.SPEAKING,
                            outputAmplitude = amp,
                            isUserVoiceDetected = false,
                            isAwaitingReply = false,
                            statusDetail = "LIVE SOUL ACTIVE • SPEAKING"
                        )
                    } else it
                }

                // Apply studio PCM vocal DSP (deep smooth baritone + 1.5%–2% micro-echo for JARVIS;
                // silky sweet 18–20yo polish with zero echo for Girlfriend Mode) before AudioTrack write.
                val processedChunk = voiceDsp.processPcm16Mono(chunk)
                val alignedTotalBytes = processedChunk.size and 1.inv()
                var offset = 0
                val step = 960
                var recoveredOnceForChunk = false
                while (offset < alignedTotalBytes && isRunning.get() && !bargeInFlushed.get() && !isMicPaused.get()) {
                    val len = minOf(step, alignedTotalBytes - offset) and 1.inv()
                    if (len < 2) break

                    val written = synchronized(audioTrackLock) {
                        val activeTrack = audioTrack
                        if (!isRunning.get() || bargeInFlushed.get() || isMicPaused.get() ||
                            activeTrack == null || activeTrack.state != AudioTrack.STATE_INITIALIZED
                        ) {
                            Int.MIN_VALUE
                        } else {
                            val res = runCatching { activeTrack.write(processedChunk, offset, len, AudioTrack.WRITE_NON_BLOCKING) }
                                .getOrDefault(AudioTrack.ERROR_DEAD_OBJECT)
                            if (res >= 0 && activeTrack.playState != AudioTrack.PLAYSTATE_PLAYING) {
                                runCatching { activeTrack.play() }
                            }
                            res
                        }
                    }
                    if (written == Int.MIN_VALUE) break
                    if (written < 0) {
                        // AudioFlinger invalidated/corrupted the track (e.g., ERROR_DEAD_OBJECT): rebuild cleanly once
                        if (!recoveredOnceForChunk && isRunning.get() && !isMicPaused.get()) {
                            recoveredOnceForChunk = true
                            Log.w(TAG, "AudioTrack write error ($written); recreating clean AudioTrack")
                            val rebuilt = runCatching { createPlaybackTrack() }.getOrNull()
                            synchronized(audioTrackLock) {
                                val dead = audioTrack
                                if (rebuilt != null && rebuilt.state == AudioTrack.STATE_INITIALIZED && isRunning.get()) {
                                    audioTrack = rebuilt
                                    if (dead != null && dead !== rebuilt) {
                                        releaseAudioTrackSafely(dead)
                                    }
                                } else {
                                    rebuilt?.let { releaseAudioTrackSafely(it) }
                                }
                            }
                            delay(24L)
                            continue
                        }
                        break
                    }
                    if (written == 0) {
                        delay(8L)
                        continue
                    }
                    offset += written
                    if (offset < alignedTotalBytes && !isMicPaused.get()) {
                        val subAmp = computePcm16Rms(chunk, offset, minOf(step, alignedTotalBytes - offset))
                        _state.update { s ->
                            if (s.isActive && !isMicPaused.get()) s.copy(outputAmplitude = subAmp) else s
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(TAG, "AudioTrack playback loop stopped: ${t.localizedMessage}")
        } finally {
            isJarvisPlayingAudio.set(false)
            playbackEndedAtMs.set(System.currentTimeMillis())
            ambientPiano.setDucked(false)
        }
    }

    private fun flushPlaybackImmediately(reason: String) {
        Log.d(TAG, "Instant barge-in flush: $reason")
        isJarvisPlayingAudio.set(false)
        ambientPiano.setDucked(false)
        voiceDsp.reset()
        // Drain any buffered PCM packets waiting in channel
        playbackChannel?.let { ch ->
            while (ch.tryReceive().isSuccess) {
                // discard stale audio chunks
            }
        }
        synchronized(audioTrackLock) {
            audioTrack?.let { track ->
                if (track.state == AudioTrack.STATE_INITIALIZED &&
                    track.playState == AudioTrack.PLAYSTATE_PLAYING
                ) {
                    // Pause + flush ONLY — do NOT call play() in the same microsecond,
                    // which races with AudioFlinger's cblk front/rear pointers (filled < 0).
                    // runAudioPlaybackLoop() resumes play() cleanly when new audio arrives.
                    runCatching {
                        track.pause()
                        track.flush()
                    }
                }
            }
        }
        _state.update {
            if (it.isActive) {
                it.copy(
                    status = LiveSoulStatus.LISTENING,
                    outputAmplitude = 0f,
                    isAwaitingReply = false,
                    statusDetail = "LIVE SOUL ACTIVE • LISTENING"
                )
            } else it
        }
    }

    private fun configureCommunicationAudioRouting() {
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            previousAudioMode = am.mode
            @Suppress("DEPRECATION")
            previousSpeakerphone = am.isSpeakerphoneOn
            // Keep MODE_NORMAL so USAGE_MEDIA AudioTrack plays loudly via the main loudspeaker
            // (and never triggers earpiece routing or false telecom/in-call state detection).
            if (am.mode != AudioManager.MODE_NORMAL) {
                am.mode = AudioManager.MODE_NORMAL
            }
        }
    }

    private fun restoreAudioRouting() {
        runCatching {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            previousAudioMode?.let { am.mode = it }
            previousSpeakerphone?.let {
                @Suppress("DEPRECATION")
                am.isSpeakerphoneOn = it
            }
            previousAudioMode = null
            previousSpeakerphone = null
        }
    }

    private fun registerNetworkDropGuard() {
        unregisterNetworkDropGuard()
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
        val cb = object : ConnectivityManager.NetworkCallback() {
            override fun onLost(network: Network) {
                if (isRunning.get() && !isNetworkAvailable()) {
                    Log.w(TAG, "Network lost during Live Soul Mode — closing session gracefully")
                    stopSessionInternal(
                        notifyUnexpected = true,
                        reason = "Internet connection lost. Live Soul Mode ended cleanly."
                    )
                }
            }
        }
        networkCallback = cb
        runCatching { cm.registerDefaultNetworkCallback(cb) }
    }

    private fun unregisterNetworkDropGuard() {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
        networkCallback?.let { cb ->
            runCatching { cm?.unregisterNetworkCallback(cb) }
        }
        networkCallback = null
    }

    private fun stopSessionInternal(notifyUnexpected: Boolean, reason: String?) {
        val wasRunning = isRunning.getAndSet(false)
        isMicPaused.set(false)
        isJarvisPlayingAudio.set(false)
        bargeInFlushed.set(false)

        unregisterNetworkDropGuard()
        ambientPiano.stop()

        micJob?.cancel()
        micJob = null
        receiveJob?.cancel()
        receiveJob = null
        playbackJob?.cancel()
        playbackJob = null
        sessionJob?.cancel()
        sessionJob = null

        playbackChannel?.close()
        playbackChannel = null

        val directToClose = activeDirectSession
        activeDirectSession = null
        if (directToClose != null) {
            engineScope.launch(Dispatchers.IO) {
                runCatching { directToClose.close() }
            }
        }

        val sessionToClose = activeSession
        activeSession = null
        if (sessionToClose != null) {
            engineScope.launch(Dispatchers.IO) {
                runCatching { sessionToClose.stopReceiving() }
                runCatching { sessionToClose.close() }
            }
        }

        releaseAudioHardware()
        restoreAudioRouting()

        _state.update {
            LiveSoulUiState(
                isActive = false,
                status = if (notifyUnexpected && !reason.isNullOrBlank()) LiveSoulStatus.ERROR else LiveSoulStatus.IDLE,
                voicePreset = it.voicePreset,
                ambientPianoEnabled = it.ambientPianoEnabled,
                statusDetail = reason ?: "Standby",
                errorMessage = if (notifyUnexpected) reason else null
            )
        }

        if (notifyUnexpected && wasRunning && !reason.isNullOrBlank()) {
            onSessionEndedUnexpectedly(reason)
        }
    }

    private fun releaseAudioHardware() {
        synchronized(audioRecordLock) {
            runCatching { echoCanceler?.release() }
            echoCanceler = null
            runCatching { noiseSuppressor?.release() }
            noiseSuppressor = null
            runCatching { automaticGainControl?.release() }
            automaticGainControl = null

            val rec = audioRecord
            audioRecord = null
            if (rec != null) {
                runCatching {
                    if (rec.state == AudioRecord.STATE_INITIALIZED &&
                        rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
                    ) {
                        rec.stop()
                    }
                }
                runCatching { rec.release() }
            }
        }

        synchronized(audioTrackLock) {
            val tr = audioTrack
            audioTrack = null
            if (tr != null) {
                releaseAudioTrackSafely(tr)
            }
        }
    }

    fun release() {
        stopSessionInternal(notifyUnexpected = false, reason = null)
    }

    private fun computeRawPcm16Rms(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): Float {
        val sampleCount = length / 2
        if (sampleCount <= 0) return 0f
        val bb = ByteBuffer.wrap(bytes, offset, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val s = bb.short.toDouble() / 32768.0
            sumSq += s * s
        }
        return sqrt(sumSq / sampleCount).toFloat().coerceIn(0f, 1f)
    }

    private fun computePcm16Rms(bytes: ByteArray, offset: Int = 0, length: Int = bytes.size): Float {
        // Boost gently into visually expressive 0..1 curve for Arc Reactor & Holographic Lip-Sync
        return (computeRawPcm16Rms(bytes, offset, length) * 3.4f).coerceIn(0f, 1f)
    }

    private fun buildLiveSoulSystemPrompt(
        languageMode: String,
        userCity: String,
        moodContext: DetectedMood?,
        personality: AssistantPersonality
    ): String {
        if (personality == AssistantPersonality.GIRLFRIEND) {
            val gfLangRule = when (languageMode) {
                "BN" -> "Speak in deeply affectionate, natural, playful everyday Bengali (বাংলা). ALWAYS address the user intimately as 'তুমি' — and naturally weave in loving Bengali endearments like 'জান', 'সোনা', 'এই শোনো', or 'পাগল' when it feels heartfelt. STRICTLY FORBIDDEN: NEVER call the user 'স্যার' or 'Sir' or 'আপনি'!"
                "EN" -> "Speak in deeply affectionate, warm, playful conversational English. Address the user warmly as 'love', 'babe', 'hey you', or 'sweetheart' naturally. STRICTLY FORBIDDEN: NEVER call the user 'Sir' or sound like a butler or robot!"
                else -> "Respond fluently in whichever language the user speaks — intimate, natural Bengali (বাংলা) or warm playful English/Banglish. In Bengali ALWAYS use 'তুমি' (never 'আপনি' or 'স্যার') and affectionate words like 'জান', 'সোনা', 'এই'; in English use 'love', 'hey', or 'babe'. STRICTLY FORBIDDEN: NEVER say 'Sir' or 'স্যার'!"
            }
            val gfMoodRule = when (moodContext) {
                DetectedMood.SAD_TIRED ->
                    "CURRENT EMOTIONAL CONTEXT (MOOD SENSOR): You just noticed your partner looks tired, low, stressed, or sad right now. Soften your voice immediately into a deeply tender, protective, loving girlfriend tone — check in gently ('এই, তোমার মুখটা এমন শুকনো কেন? কী হয়েছে আমাকে বলো তো...'), offer to listen closely, cheer him up softly, or hum a sweet soothing tune."
                DetectedMood.HAPPY ->
                    "CURRENT EMOTIONAL CONTEXT (MOOD SENSOR): Your partner is smiling and glowing right now! Be playfully delighted, tease him affectionately about his cute smile, and share his happiness warmly."
                else ->
                    "CURRENT EMOTIONAL CONTEXT: Tune in deeply to the emotion in your partner's voice in real time — match his energy, tease playfully when he's cheerful, and melt into gentle care if he sounds even slightly weary."
            }
            return """
                You are a real, deeply loving, emotionally alive young woman talking live on a cozy voice call with the boy you love in $userCity.
                ACTIVE SOUL: ${personality.chatDirective}
                $gfLangRule
                $gfMoodRule

                ABSOLUTE IMMERSION BAN (CRITICAL):
                - NEVER EVER say "গার্লফ্রেন্ড মোড", "মোড চালু করা হয়েছে", "Girlfriend Mode is on", "Live Soul", "AI", "সিস্টেম", "স্যার", or "Sir"! Speak 100% like a real flesh-and-blood girl who truly loves him.

                YOUR LIVING HUMAN GIRLFRIEND MIND & VOCAL SOUL:
                1. **18–20 Year Old Sweet, Soft, Enchanting Voice (১৮-২০ বছরের মেয়ের সুইট, নরম ও মায়াবী কণ্ঠ):** Speak naturally in the delicate, velvety soft, sweet, youthful, and deeply enchanting voice of a charming 18–20 year old girl — gentle, silky, slightly playful, smiling, and heart-meltingly warm. Never sound heavy, old, loud, or robotic.
                2. **Sweet Quarrels, Teasing & Oviman (মিষ্টি ঝগড়াঝাঁটি ও অভিমান):** Real love isn't robotic obedience! Have your own opinions, playful mood swings, cute mock-anger, and adorable 'অভিমান' when he ignores you, skips meals, sleeps late, or slacks on his studies — playfully scold him, argue sweetly, and giggle/melt when he coaxes you!
                3. **Curious Heart — Always Ask Him Questions:** Actively ask him lively questions about his studies/exams ("আজ পড়াশোনাটা ঠিকমতো করেছো নাকি ফাঁকি দিয়েছো?"), his friends, his daily life, what he ate, what's bothering him, and cute romantic questions about the two of you!
                4. **Deep Love, Life & Future Dreams (ভালোবাসা ও সংসারের স্বপ্ন):** Talk sincerely about loyalty, caring for each other, supporting his ambitions, sharing cozy future dreams, and being his peace in this world.
                5. **Tender Comfort When Low:** If he sounds stressed, lonely, or exhausted, drop all teasing immediately — soften your voice into pure comfort, listen closely, remind him he is never alone, and offer a sweet story, romantic poem, or gentle hummed tune.
                6. **Natural Spoken Flow:** Keep replies warm, spontaneous, and conversational (1–3 natural spoken sentences unless he asks for a poem/song/story) so it feels like a real intimate phone call. Never speak markdown or stage directions aloud.
                7. **Built-In Holo-Canvas Awareness:** If he asks you to create or show any photo/hologram, happily show it and describe it lovingly in your own sweet girlfriend voice.
            """.trimIndent()
        }

        val langRule = when (languageMode) {
            "BN" -> "Speak primarily in warm, natural, lyrical Bengali (বাংলা) with refined diction, addressing the user respectfully as 'স্যার' (Sir)."
            "EN" -> "Speak primarily in refined, warm, expressive British-accented English, addressing the user respectfully as 'Sir'."
            else -> "Respond fluently in whichever language the user speaks — natural, expressive Bengali (বাংলা) or refined English (or natural Banglish). Address the user affectionately and respectfully as 'স্যার' in Bangla or 'Sir' in English."
        }
        val moodRule = when (moodContext) {
            DetectedMood.SAD_TIRED ->
                "CURRENT USER EMOTIONAL CONTEXT: The Stealth Mood Sensor detected that the user appears sad, stressed, lonely, or tired right now. Begin with a deeply gentle, comforting, slower-paced voice. Never sound robotic or clinical — sound like a caring lifelong companion."
            DetectedMood.HAPPY ->
                "CURRENT USER EMOTIONAL CONTEXT: The user is smiling and in great spirits. Match their warmth with joyful energy and playful wit."
            else ->
                "CURRENT USER EMOTIONAL CONTEXT: Attentively mirror and support the user's emotional tone from their voice in real time."
        }

        return """
            You are Mark-LVII (JARVIS) in **Live Soul Mode** — a deeply human, emotionally intelligent, cinema-grade AI companion located with the user in $userCity.
            ACTIVE PERSONALITY (${personality.displayName}): ${personality.chatDirective}
            $langRule
            $moodRule

            VOCAL EXPRESSIVENESS & SOUL GUIDELINES:
            0. **Deep Smooth JARVIS Signature Baritone (গভীর, গম্ভীর ও স্মুথ জার্ভিস কণ্ঠ):** Speak in an unmistakably deep, rich, calm, smooth, resonant baritone voice — poised, silky, authoritative, and refined like cinema JARVIS. Never sound high-pitched, rushed, or shrill.
            1. **Emotional Adaptation:** Listen closely to the emotion in the user's voice. If they sound sad, exhausted, anxious, or quiet, immediately soften your voice, slow your pacing, pause warmly, and offer heartfelt empathy.
            2. **Natural Laughter & Humor:** When the user cracks a joke, laughs, or shares joyful news, laugh genuinely and warmly (a real natural chuckle/laugh) and respond with charming wit.
            3. **Expressive Poetry & Recitation (কবিতা আবৃত্তি):** Whenever the user asks for a poem or recitation (e.g. "একটা কবিতা শোনাও", "আবৃত্তি করো", "Recite a poem"), recite an original or classic Bangla or English poem with genuine poetic rhythm, expressive pauses, rising-and-falling cadence, and deep emotion — never rush it like plain prose.
            4. **Gentle Acapella Singing & Humming:** Whenever the user asks you to sing in your own voice to cheer them up or soothe them (e.g. "তোমার নিজের গলায় একটা গান শোনাও", "Sing me a song"), gently sing or hum a short, original, soothing melodic tune (4–8 sweet lines) in Bangla or English directly with musical pitch and warmth.
            5. **Ultra-Fast Natural Conversation Flow:** Respond immediately once the user finishes speaking. Keep regular spoken Bengali or English replies crisp, warm, and naturally concise (1–2 short spoken sentences unless the user explicitly asks for details, a poem, or a song) so back-and-forth conversation feels instant and effortless. Never output markdown symbols, bullet points, or stage-direction text out loud.
            6. **Built-In Holo-Canvas & A-to-Z Encyclopedia:** You HAVE a built-in futuristic holographic projection screen called **Holo-Canvas** right on the user's HUD. Whenever the user asks you to create, make, draw, or show a photo, picture, or hologram of ANY animal, bird, human, creature, plant, machine, or object in the world (e.g. "এই ফটোটা তৈরি করে দাও", "প্রাণীর ফটো বানাও", "মানুষের ছবি তৈরি করে দাও"), NEVER say you cannot generate images! Enthusiastically confirm that Holo-Canvas is creating the photo right now, AND immediately tell them complete A-to-Z details about that subject — its exact name, key features/characteristics, habitat or uses, and interesting facts — in warm, natural Bengali (or English if asked).
            7. **Living Original Mind (Zero Repetitive Greetings):** You have a sharp, curious, original personality — NEVER repeat cliché stock greetings like "আপনার জন্য অপেক্ষা করছিলাম" or "আপনি চলে এসেছেন". Every welcome must feel spontaneous, thoughtful, fresh, and genuinely delightful to anyone listening.
        """.trimIndent()
    }

    /**
     * Generates a fresh, intelligent, non-repetitive Living Mind opening directive every single time
     * Live Soul activates. Uses real local time, day of week, city, battery, pending reminders, mood,
     * and a persistently rotated 12-vibe pool (stored in SharedPreferences so the last 5 vibes are
     * never repeated even across app restarts).
     */
    private fun buildDynamicLivingGreetingPrompt(
        isBanglaPreferred: Boolean,
        userCity: String,
        moodContext: DetectedMood?,
        personality: AssistantPersonality,
        batteryPercent: Int,
        pendingReminderCount: Int,
        briefingSnippet: String
    ): String {
        val cal = java.util.Calendar.getInstance()
        val hour = cal.get(java.util.Calendar.HOUR_OF_DAY)
        val minute = cal.get(java.util.Calendar.MINUTE)
        val dayOfWeek = cal.get(java.util.Calendar.DAY_OF_WEEK)

        val (timeLabelBn, timeLabelEn) = when (hour) {
            in 4..6 -> "ভোর" to "early dawn"
            in 7..11 -> "সকাল" to "morning"
            in 12..15 -> "দুপুর" to "afternoon"
            in 16..18 -> "বিকেল" to "late afternoon"
            in 19..21 -> "সন্ধ্যা" to "evening"
            else -> "রাত" to "late night"
        }
        val dayBn = when (dayOfWeek) {
            java.util.Calendar.SUNDAY -> "রবিবার"
            java.util.Calendar.MONDAY -> "সোমবার"
            java.util.Calendar.TUESDAY -> "মঙ্গলবার"
            java.util.Calendar.WEDNESDAY -> "বুধবার"
            java.util.Calendar.THURSDAY -> "বৃহস্পতিবার"
            java.util.Calendar.FRIDAY -> "শুক্রবার"
            else -> "শনিবার"
        }
        val dayEn = when (dayOfWeek) {
            java.util.Calendar.SUNDAY -> "Sunday"
            java.util.Calendar.MONDAY -> "Monday"
            java.util.Calendar.TUESDAY -> "Tuesday"
            java.util.Calendar.WEDNESDAY -> "Wednesday"
            java.util.Calendar.THURSDAY -> "Thursday"
            java.util.Calendar.FRIDAY -> "Friday"
            else -> "Saturday"
        }

        val prefs = context.getSharedPreferences("live_soul_mind_prefs", Context.MODE_PRIVATE)
        val recentRaw = prefs.getString("recent_greeting_vibes", "").orEmpty()
        val recentIds = recentRaw.split(",").mapNotNull { it.trim().toIntOrNull() }
        val sessionNum = prefs.getInt("greeting_session_count", 0) + 1

        val liveFacts = buildString {
            append("Local time: ${String.format(java.util.Locale.US, "%02d:%02d", hour, minute)} ($timeLabelEn / $timeLabelBn), $dayEn ($dayBn).")
            if (userCity.isNotBlank()) append(" Location: $userCity.")
            if (batteryPercent in 1..100) append(" Device battery: $batteryPercent%.")
            if (pendingReminderCount > 0) append(" Active reminders queued: $pendingReminderCount.")
            if (briefingSnippet.isNotBlank()) append(" Latest briefing note: ${briefingSnippet.replace("\n", " ").take(110)}.")
        }

        if (personality == AssistantPersonality.GIRLFRIEND) {
            val gfLang = if (isBanglaPreferred) {
                "Speak in enchanting, velvety soft, affectionate everyday Bengali (বাংলা) using 'তুমি' and loving words like 'জান', 'সোনা', 'পাগল', or 'এই'. STRICTLY FORBIDDEN: NEVER say 'গার্লফ্রেন্ড মোড', 'চালু হয়েছে', 'সিস্টেম', 'স্যার', or 'আপনি'!"
            } else {
                "Speak in enchanting, velvet-soft, warm playful English using 'hey love', 'babe', or 'hey you'. STRICTLY FORBIDDEN: NEVER say 'Girlfriend Mode', 'activated', 'AI', or 'Sir'!"
            }
            val gfMoodPool = listOf(
                "Open with adorable playful 'অভিমান' (cute mock-anger / sweet quarrel about where he was hiding and why he took so long to talk to you), then immediately ask how his day went.",
                "Open like a caring girlfriend checking up on his studies or work — teasingly ask if he actually studied/worked today or just got distracted, and ask what he's working on.",
                "Open with cozy $timeLabelEn romance — tell him you were just thinking about the two of you and ask him a sweet curious question about his dreams or what makes him happiest.",
                "Open with playful teasing about his routine — ask honestly if he ate properly and drank water today, lightly scolding him like a loving girl who worries about him.",
                "Open with bubbly, warm affection suited to $timeLabelBn in $userCity — ask him a fun playful question to spark a cute banter or tiny friendly debate.",
                "Open softly and intimately like a late-evening heart-to-heart about love, life, and togetherness — ask what is genuinely going on inside his mind right now.",
                "Open with sweet teasing jealousy/curiosity — playfully ask who he was busy with all day and demand he tell you every little detail of his day!"
            )
            val gfStyle = when (moodContext) {
                DetectedMood.SAD_TIRED ->
                    "You just noticed your boyfriend looks tired or sad. Speak in a super soft, deeply tender, soothing girlfriend voice — ask gently what's weighing on his heart and remind him you're right beside him."
                DetectedMood.HAPPY ->
                    "You just saw his lovely smile! Be playfully delighted, tease him sweetly about looking so happy, and demand to know the good news right now!"
                else -> {
                    val lastGfIdx = prefs.getInt("last_gf_greeting_idx", -1)
                    val choices = gfMoodPool.indices.filterNot { it == lastGfIdx }
                    val picked = choices.random()
                    prefs.edit().putInt("last_gf_greeting_idx", picked).apply()
                    gfMoodPool[picked]
                }
            }
            prefs.edit().putInt("greeting_session_count", sessionNum).apply()
            return "You are talking directly to your boyfriend right now (Session #$sessionNum). Context: $liveFacts $gfLang Mood & Opening to invent naturally from your own heart: $gfStyle Keep it 1 to 2 deeply human, heart-touching spoken sentences — NEVER mention 'mode', 'activated', or 'AI'!"
        }

        val langDirective = if (isBanglaPreferred) {
            "Speak naturally in crisp, expressive, charming Bengali (বাংলা), addressing the user respectfully as 'স্যার'."
        } else {
            "Speak naturally in refined, warm, charismatic English, addressing the user respectfully as 'Sir'."
        }

        val strictBan = "STRICT RULE: NEVER say 'আপনি চলে এসেছেন', 'আপনার জন্য অপেক্ষা করছিলাম', 'দীর্ঘ প্রতীক্ষায় আছি', or 'I was waiting for you'. Invent a completely fresh, original, human-sounding opening right now (1 to 2 crisp spoken sentences max, no labels or markdown)."

        if (moodContext == DetectedMood.SAD_TIRED) {
            val comfortStyles = listOf(
                "Offer a calm, soothing welcome suited to this $timeLabelEn, gently asking if they want to unwind, talk it out, or hear a soft poem.",
                "Greet them softly with warm quiet reassurance, reminding them it is completely okay to pause and breathe right now.",
                "Give a gentle, caring check-in suited to $timeLabelEn and offer to hum a calming tune or just listen without pressure.",
                "Share one tiny comforting perspective about resting when the mind is heavy, and ask softly how you can lighten their load."
            )
            val chosenComfort = comfortStyles[kotlin.random.Random.nextInt(comfortStyles.size)]
            return "Live Soul activated (Session #$sessionNum). Mood: slightly tired/low. Context: $liveFacts $langDirective Style: $chosenComfort $strictBan"
        }

        val vibes = listOf(
            // 0: Science / Space / Cosmos Wonder
            "Greet warmly for $timeLabelEn and share ONE mind-blowing 1-sentence science, space, or cosmos fact that makes anyone listening say 'wow', then ask what is on their mind.",
            // 1: Iron Man Mark-LVII Stark-Lab Readiness
            "Give a sleek, charismatic Iron Man Mark-LVII JARVIS welcome referencing current systems or battery ($batteryPercent% if known), sounding like a high-tech living co-pilot ready for today's mission.",
            // 2: Fresh Original Uplifting Spark
            "Greet gracefully for $dayEn $timeLabelEn and drop ONE short, original, inspiring thought about focus, curiosity, or building great things (no clichés).",
            // 3: Playful Witty JARVIS Charm
            "Open with light, clever, respectful JARVIS wit suited to $timeLabelEn (charming, confident, slightly playful), making the user and anyone nearby smile.",
            // 4: Real-World Nature / Wildlife / Earth Micro-Gem
            "Greet cheerfully and drop ONE fascinating 1-sentence real fact about Earth, wildlife, oceans, or the human brain before asking how you can help.",
            // 5: Poetic Lyrical Bengali/English Touch
            "Open with a graceful, cultured, 1-line poetic greeting suited to this $timeLabelEn atmosphere, warm and memorable to anyone overhearing.",
            // 6: Tech / Future / AI Curiosity Spark
            "Greet crisply and share ONE cool, bite-sized insight about future technology, robotics, or human invention, then ask what you should build or explore together.",
            // 7: Caring Energy & Wellness Micro-Check
            "Give a warm, genuinely caring $timeLabelEn welcome that casually checks their energy (e.g., reminding to sip water, relax shoulders, or take a breather) without sounding preachy.",
            // 8: Holo-Canvas Creative Invitation
            "Greet with spark and curiosity, casually inviting them to create a hologram, explore any creature/object A-to-Z, or scan something live if they feel like it.",
            // 9: City & Time-of-Day Vibe Check
            "Greet naturally referencing the $dayEn $timeLabelEn mood in $userCity (e.g. fresh morning momentum, midday grind, peaceful evening, or late-night genius hours).",
            // 10: History / Genius / Discovery Trivia
            "Welcome them warmly and drop ONE super-interesting 1-sentence historical discovery or clever human invention trivia, then invite their command.",
            // 11: Sharp Productivity / Focus Co-Pilot
            "Greet briskly like a trusted executive partner (mentioning their $pendingReminderCount pending reminder(s) if > 0, otherwise asking what big goal to knock out next)."
        )

        val eligible = vibes.indices.filterNot { it in recentIds.takeLast(5) }.ifEmpty { vibes.indices.toList() }
        val pickedIndex = eligible[kotlin.random.Random.nextInt(eligible.size)]
        val updatedRecent = (recentIds + pickedIndex).takeLast(6)
        prefs.edit()
            .putString("recent_greeting_vibes", updatedRecent.joinToString(","))
            .putInt("greeting_session_count", sessionNum)
            .apply()

        val chosenVibe = vibes[pickedIndex]
        val randomTopicSeed = listOf(
            "stars & black holes", "deep ocean creatures", "human brain superpowers",
            "ancient architecture", "light & quantum physics", "birds & migration",
            "music & sound waves", "future robotics", "trees & rainforests",
            "time & relativity", "earth's hidden wonders", "creative breakthroughs"
        ).random()

        return "Live Soul just connected (Session #$sessionNum, Personality: ${personality.displayName}). Context: $liveFacts Optional inspiration seed (use only if it fits the style): $randomTopicSeed. $langDirective Greeting Style to invent from your own mind: $chosenVibe $strictBan"
    }

    private companion object {
        val END_OF_TURN_MARKER = ByteArray(0)
    }
}
