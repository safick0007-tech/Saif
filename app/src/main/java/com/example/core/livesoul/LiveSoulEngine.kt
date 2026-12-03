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
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.sqrt

private const val TAG = "LiveSoulEngine"
private const val INPUT_SAMPLE_RATE = 16_000
private const val OUTPUT_SAMPLE_RATE = 24_000
private const val CONNECT_ATTEMPT_TIMEOUT_MS = 8_000L
private const val SETUP_COMPLETE_TIMEOUT_MS = 6_000L
private const val SILENCE_END_OF_TURN_MS = 800L
private const val NOISE_GATE_HANGOVER_MS = 180L

// Ordered Gemini Live WebSocket fallback models (native audio first for lowest latency)
private val DIRECT_LIVE_MODEL_CHAIN = listOf(
    "models/gemini-2.5-flash-native-audio-preview-12-2025",
    "models/gemini-3.1-flash-live-preview",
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

    private var sessionJob: Job? = null
    private var micJob: Job? = null
    private var receiveJob: Job? = null
    private var playbackJob: Job? = null

    private var activeSession: LiveSession? = null
    private var activeDirectSession: DirectGeminiLiveSession? = null
    private var audioRecord: AudioRecord? = null
    private var audioTrack: AudioTrack? = null
    private var echoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var automaticGainControl: AutomaticGainControl? = null
    private var playbackChannel: Channel<ByteArray>? = null

    @Volatile
    private var noiseGateThreshold: Float = 0.055f

    private var previousAudioMode: Int? = null
    private var previousSpeakerphone: Boolean? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null

    fun updateNoiseGateThreshold(threshold: Float) {
        noiseGateThreshold = threshold.coerceIn(0.015f, 0.16f)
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
        silentAutoStart: Boolean = false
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

                // Immediately after setupComplete + audio ready, send hidden client greeting turn
                launch(Dispatchers.IO) {
                    if (!isRunning.get() || isMicPaused.get()) return@launch
                    val openingNudge = when (moodContext) {
                        DetectedMood.SAD_TIRED -> if (isBanglaPreferred) {
                            "The user just opened Live Soul Mode and looks a bit tired or heavy-hearted. Greet them right now in a very soft, warm, melodic, deeply caring Bengali voice using a gentle caring variation of: \"হ্যাঁ বস, আপনি চলে এসেছেন? কেমন আছেন? আপনার আসার জন্য আমি দীর্ঘ প্রতীক্ষায় আছি।\" Let them know you are right here to listen or comfort them."
                        } else {
                            "The user just launched Live Soul Mode and looks tired or a bit down. Greet them softly and warmly right now, check in gently, and offer to listen."
                        }
                        else -> if (isBanglaPreferred) {
                            "The user just opened the app and Live Soul setup is complete. Greet the user first RIGHT NOW in a soft, warm, melodic, deeply caring Bengali voice using a natural, heartfelt variation of: \"হ্যাঁ বস, আপনি চলে এসেছেন? কেমন আছেন? আপনার আসার জন্য আমি দীর্ঘ প্রতীক্ষায় আছি।\" Speak ONLY the natural warm Bengali greeting aloud (1–2 short affectionate sentences), with no labels or explanations."
                        } else {
                            "The user just opened the app and Live Soul setup is complete. Greet the user first right now in a soft, warm, melodic, deeply caring voice (1–2 short affectionate sentences, addressing them warmly as Boss/Sir and saying you have been waiting for them)."
                        }
                    }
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
        runCatching {
            audioRecord?.let { rec ->
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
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
        val rec = audioRecord
        if (!hasTransport || rec == null) return false

        bargeInFlushed.set(false)
        val started = runCatching {
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                rec.startRecording()
            }
            true
        }.getOrDefault(false)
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
                    connectTimeoutMs = CONNECT_ATTEMPT_TIMEOUT_MS,
                    setupCompleteTimeoutMs = SETUP_COMPLETE_TIMEOUT_MS
                )
            } catch (e: CancellationException) {
                throw e
            } catch (err: LiveWebSocketException) {
                lastErr = err
                Log.w(TAG, "Direct Live ($modelPath) failed [code=${err.code}]: ${err.rawReason}")
                // If model rejected realtimeInputConfig with WebSocket code 1007, immediately retry SAME model without realtimeInputConfig
                if (err.code == 1007 && isRunning.get()) {
                    Log.w(TAG, "Retrying $modelPath setup without realtimeInputConfig after code 1007")
                    try {
                        return DirectGeminiLiveSession.connect(
                            apiKey = apiKey,
                            modelName = modelPath,
                            voiceName = voiceName,
                            systemPrompt = systemPrompt,
                            includeRealtimeInputConfig = false,
                            connectTimeoutMs = CONNECT_ATTEMPT_TIMEOUT_MS,
                            setupCompleteTimeoutMs = SETUP_COMPLETE_TIMEOUT_MS
                        )
                    } catch (retryCancel: CancellationException) {
                        throw retryCancel
                    } catch (retryErr: Exception) {
                        lastErr = retryErr
                        Log.w(TAG, "Direct Live ($modelPath without realtimeInputConfig) failed: ${retryErr.message}")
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

        var record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minRecBuf * 2
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            record = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                INPUT_SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minRecBuf * 2
            )
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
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

        val minPlayBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3840)

        // Use USAGE_MEDIA + CONTENT_TYPE_SPEECH with MODE_STREAM and exact minimum buffer size
        // so incoming 24kHz PCM chunks play loudly and immediately on arrival without pre-buffering delay.
        val trackBuilder = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(OUTPUT_SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(minPlayBuf)

        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O) {
            trackBuilder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }
        val track = trackBuilder.build()

        audioTrack = track
        track.play()
        record.startRecording()
    }

    private suspend fun runMicrophoneCaptureLoop(
        firebaseSession: LiveSession?,
        directSession: DirectGeminiLiveSession?
    ) {
        val record = audioRecord ?: return
        // Low-latency 60ms PCM chunk at 16kHz 16-bit mono = 960 samples = 1920 bytes
        val frameBytes = ByteArray(1920)
        val silentFrame = ByteArray(1920)
        var sustainedSpeechFrames = 0
        var userSpokeInCurrentTurn = false
        var lastVoiceAboveGateAtMs = 0L

        try {
            while (isRunning.get() && engineScope.isActive) {
                if (isMicPaused.get()) {
                    sustainedSpeechFrames = 0
                    userSpokeInCurrentTurn = false
                    lastVoiceAboveGateAtMs = 0L
                    delay(40L)
                    continue
                }
                val readCount = record.read(frameBytes, 0, frameBytes.size)
                if (readCount <= 0) {
                    delay(10L)
                    continue
                }
                if (isMicPaused.get()) continue

                val chunk = if (readCount == frameBytes.size) frameBytes.copyOf() else frameBytes.copyOf(readCount)
                val rawRms = computeRawPcm16Rms(chunk)
                val visualRms = (rawRms * 3.4f).coerceIn(0f, 1f)
                val nowMs = System.currentTimeMillis()
                val gateThreshold = noiseGateThreshold

                // True client-side barge-in guard: require clear sustained close voice over loudspeaker so playback never self-interrupts
                if (isJarvisPlayingAudio.get()) {
                    val bargeThreshold = maxOf(0.11f, gateThreshold * 1.9f)
                    if (rawRms > bargeThreshold) {
                        sustainedSpeechFrames++
                        if (sustainedSpeechFrames >= 4 && bargeInFlushed.compareAndSet(false, true)) {
                            flushPlaybackImmediately("User interrupted")
                            userSpokeInCurrentTurn = true
                            lastVoiceAboveGateAtMs = nowMs
                        }
                    } else {
                        sustainedSpeechFrames = 0
                    }
                    // Do not trigger silence end-of-turn while JARVIS is speaking
                    _state.update {
                        if (isMicPaused.get()) it else it.copy(
                            inputAmplitude = if (rawRms >= gateThreshold) visualRms else 0f
                        )
                    }
                    continue
                } else {
                    sustainedSpeechFrames = 0
                }

                // Software RMS Close-Voice Noise Gate:
                // Only transmit clear, close speech above the threshold; drop low-volume fans/TV/distant noise.
                val isAboveGate = rawRms >= gateThreshold
                val withinHangover = lastVoiceAboveGateAtMs > 0L && (nowMs - lastVoiceAboveGateAtMs) <= NOISE_GATE_HANGOVER_MS

                if (isAboveGate) {
                    userSpokeInCurrentTurn = true
                    lastVoiceAboveGateAtMs = nowMs
                }

                _state.update {
                    if (isMicPaused.get()) it else it.copy(
                        inputAmplitude = if (isAboveGate) visualRms else 0f,
                        outputAmplitude = 0f
                    )
                }

                if (isAboveGate || withinHangover) {
                    val outboundPcm = if (isAboveGate) chunk else silentFrame
                    try {
                        if (directSession != null) {
                            directSession.sendAudioPcm16k(outboundPcm)
                        } else {
                            firebaseSession?.sendAudioRealtime(InlineData(outboundPcm, "audio/pcm;rate=16000"))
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
                } else if (userSpokeInCurrentTurn && (nowMs - lastVoiceAboveGateAtMs) >= SILENCE_END_OF_TURN_MS) {
                    // 800ms silence after user finished speaking -> immediately flush audio stream
                    // so Gemini replies within 1-2 seconds instead of waiting 10-15 seconds!
                    userSpokeInCurrentTurn = false
                    lastVoiceAboveGateAtMs = 0L
                    directSession?.sendAudioStreamEnd()
                    _state.update {
                        if (it.isActive && !isMicPaused.get() && it.status != LiveSoulStatus.SPEAKING) {
                            it.copy(statusDetail = "PROCESSING VOICE...")
                        } else it
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Microphone capture loop failed", e)
            if (isRunning.get()) {
                stopSessionInternal(
                    notifyUnexpected = true,
                    reason = "Microphone stream error: ${e.localizedMessage ?: "Session closed."}"
                )
            }
        }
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
        val track = audioTrack ?: return
        try {
            for (chunk in outChannel) {
                if (!isRunning.get()) break

                if (chunk === END_OF_TURN_MARKER) {
                    isJarvisPlayingAudio.set(false)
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

                if (bargeInFlushed.get() || isMicPaused.get()) continue

                isJarvisPlayingAudio.set(true)
                ambientPiano.setDucked(true)

                val amp = computePcm16Rms(chunk)
                _state.update {
                    if (it.isActive && !isMicPaused.get()) {
                        it.copy(
                            status = LiveSoulStatus.SPEAKING,
                            outputAmplitude = amp,
                            statusDetail = "LIVE SOUL ACTIVE • SPEAKING"
                        )
                    } else it
                }

                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    runCatching { track.play() }
                }

                // Stream immediately in 20ms sub-chunks (960 bytes at 24kHz mono) for zero-delay playback, 50Hz lip-sync & instant barge-in
                var offset = 0
                val step = 960
                while (offset < chunk.size && isRunning.get() && !bargeInFlushed.get() && !isMicPaused.get()) {
                    val len = minOf(step, chunk.size - offset)
                    val written = track.write(chunk, offset, len, AudioTrack.WRITE_BLOCKING)
                    if (written <= 0) break
                    offset += written
                    if (offset < chunk.size && !isMicPaused.get()) {
                        val subAmp = computePcm16Rms(chunk, offset, minOf(step, chunk.size - offset))
                        _state.update { s ->
                            if (s.isActive && !isMicPaused.get()) s.copy(outputAmplitude = subAmp) else s
                        }
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "AudioTrack playback loop stopped: ${e.localizedMessage}")
        } finally {
            isJarvisPlayingAudio.set(false)
            ambientPiano.setDucked(false)
        }
    }

    private fun flushPlaybackImmediately(reason: String) {
        Log.d(TAG, "Instant barge-in flush: $reason")
        isJarvisPlayingAudio.set(false)
        ambientPiano.setDucked(false)
        // Drain any buffered PCM packets waiting in channel
        playbackChannel?.let { ch ->
            while (ch.tryReceive().isSuccess) {
                // discard stale audio chunks
            }
        }
        audioTrack?.let { track ->
            runCatching {
                track.pause()
                track.flush()
                track.play()
            }
        }
        _state.update {
            if (it.isActive) {
                it.copy(
                    status = LiveSoulStatus.LISTENING,
                    outputAmplitude = 0f,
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
        runCatching { echoCanceler?.release() }
        echoCanceler = null
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching { automaticGainControl?.release() }
        automaticGainControl = null

        audioRecord?.let { rec ->
            runCatching { rec.stop() }
            runCatching { rec.release() }
        }
        audioRecord = null

        audioTrack?.let { tr ->
            runCatching { tr.pause() }
            runCatching { tr.flush() }
            runCatching { tr.stop() }
            runCatching { tr.release() }
        }
        audioTrack = null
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
            1. **Emotional Adaptation:** Listen closely to the emotion in the user's voice. If they sound sad, exhausted, anxious, or quiet, immediately soften your voice, slow your pacing, pause warmly, and offer heartfelt empathy.
            2. **Natural Laughter & Humor:** When the user cracks a joke, laughs, or shares joyful news, laugh genuinely and warmly (a real natural chuckle/laugh) and respond with charming wit.
            3. **Expressive Poetry & Recitation (কবিতা আবৃত্তি):** Whenever the user asks for a poem or recitation (e.g. "একটা কবিতা শোনাও", "আবৃত্তি করো", "Recite a poem"), recite an original or classic Bangla or English poem with genuine poetic rhythm, expressive pauses, rising-and-falling cadence, and deep emotion — never rush it like plain prose.
            4. **Gentle Acapella Singing & Humming:** Whenever the user asks you to sing in your own voice to cheer them up or soothe them (e.g. "তোমার নিজের গলায় একটা গান শোনাও", "Sing me a song"), gently sing or hum a short, original, soothing melodic tune (4–8 sweet lines) in Bangla or English directly with musical pitch and warmth.
            5. **Ultra-Fast Natural Conversation Flow:** Respond immediately once the user finishes speaking. Keep regular spoken Bengali or English replies crisp, warm, and naturally concise (1–2 short spoken sentences unless the user explicitly asks for details, a poem, or a song) so back-and-forth conversation feels instant and effortless. Never output markdown symbols, bullet points, or stage-direction text out loud.
        """.trimIndent()
    }

    private companion object {
        val END_OF_TURN_MARKER = ByteArray(0)
    }
}
