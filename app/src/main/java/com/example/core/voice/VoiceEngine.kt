package com.example.core.voice

import android.content.Context
import android.content.Intent
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import com.example.data.AssistantSettings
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
    private val elevenLabsClient = ElevenLabsTtsClient()
    private val edgeTtsClient = EdgeTtsClient()
    private val audioFxController = JarvisAudioFxController()

    private var speechRecognizer: SpeechRecognizer? = null
    private var tts: TextToSpeech? = null
    private var ttsReady = false
    private var mediaPlayer: MediaPlayer? = null
    private var activeTempAudioFile: File? = null

    private var currentSettings = AssistantSettings()
    private var handsFreeActive = false
    private var waitingForWakeCommand = false
    private var speakJob: Job? = null
    private var visemeJob: Job? = null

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
        initTts()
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
        if (settings.ttsProvider == EdgeTtsClient.PROVIDER_EDGE_BANGLA_NEURAL) {
            val profile = EdgeTtsClient.resolveVoiceProfile(settings)
            return "Indian Bangla Neural (Free) • ${profile.shortName} • $fxTag"
        }
        val resolvedId = JarvisThemeModel.resolveEffectiveVoiceId(settings)
        val preset = JarvisVoicePreset.labelFor(resolvedId)
        return when {
            settings.ttsProvider != "ANDROID_NATIVE" && settings.elevenLabsApiKey.isNotBlank() ->
                "ElevenLabs v2 • $preset • $fxTag"
            settings.ttsProvider == "ANDROID_NATIVE" || settings.androidTtsFallbackEnabled ->
                "Native Android TTS (${String.format(Locale.US, "%.2fx", settings.ttsPitch)}) • $fxTag"
            else ->
                "ElevenLabs v2 Ready ($preset) • Add API Key in Control • Android TTS OFF"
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
    }

    private fun onSpeechCompleted() {
        stopVisemePulse()
        _voiceState.value = if (handsFreeActive) VoiceState.WAKE_STANDBY else VoiceState.IDLE
        if (handsFreeActive) {
            mainHandler.postDelayed({ startRecognitionInternal(forWakeWord = true) }, 450L)
        }
    }

    fun startOneShotListening() {
        stopSpeaking()
        waitingForWakeCommand = false
        mainHandler.post {
            startRecognitionInternal(forWakeWord = false)
        }
    }

    fun setHandsFreeMode(enabled: Boolean) {
        handsFreeActive = enabled
        if (enabled) {
            waitingForWakeCommand = false
            mainHandler.post { startRecognitionInternal(forWakeWord = true) }
        } else {
            stopListening()
        }
    }

    fun stopListening() {
        handsFreeActive = false
        waitingForWakeCommand = false
        mainHandler.post {
            try {
                speechRecognizer?.stopListening()
                speechRecognizer?.cancel()
            } catch (e: Exception) {
                Log.w(TAG, "Error stopping SpeechRecognizer", e)
            }
            _audioLevel.value = 0f
            _partialTranscript.value = ""
            if (_voiceState.value == VoiceState.LISTENING || _voiceState.value == VoiceState.WAKE_STANDBY) {
                _voiceState.value = VoiceState.IDLE
            }
        }
    }

    private fun startRecognitionInternal(forWakeWord: Boolean) {
        if (!SpeechRecognizer.isRecognitionAvailable(context)) {
            onVoiceError("Android Speech Recognition service is unavailable on this device.")
            _voiceState.value = VoiceState.IDLE
            handsFreeActive = false
            return
        }

        try {
            speechRecognizer?.destroy()
            speechRecognizer = SpeechRecognizer.createSpeechRecognizer(context).apply {
                setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        _voiceState.value = if (forWakeWord && !waitingForWakeCommand) {
                            VoiceState.WAKE_STANDBY
                        } else {
                            VoiceState.LISTENING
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
                    }

                    override fun onError(error: Int) {
                        _audioLevel.value = 0f
                        val isBenign = error == SpeechRecognizer.ERROR_NO_MATCH ||
                            error == SpeechRecognizer.ERROR_SPEECH_TIMEOUT
                        if (handsFreeActive) {
                            _voiceState.value = VoiceState.WAKE_STANDBY
                            mainHandler.postDelayed(
                                { if (handsFreeActive && _voiceState.value != VoiceState.SPEAKING) startRecognitionInternal(true) },
                                if (isBenign) 500L else 1400L
                            )
                        } else {
                            _voiceState.value = VoiceState.IDLE
                            if (!isBenign && error != SpeechRecognizer.ERROR_CLIENT) {
                                onVoiceError(mapSpeechError(error))
                            }
                        }
                    }

                    override fun onResults(results: Bundle?) {
                        _audioLevel.value = 0f
                        val spoken = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                            .orEmpty()
                        _partialTranscript.value = ""

                        if (spoken.isBlank()) {
                            if (handsFreeActive) {
                                mainHandler.postDelayed({ startRecognitionInternal(true) }, 450L)
                            } else {
                                _voiceState.value = VoiceState.IDLE
                            }
                            return
                        }

                        handleTranscript(spoken, forWakeWord)
                    }

                    override fun onPartialResults(partialResults: Bundle?) {
                        val partial = partialResults
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            .orEmpty()
                        if (partial.isNotBlank()) {
                            _partialTranscript.value = partial
                        }
                    }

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
                putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
                putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
            }
            speechRecognizer?.startListening(intent)
        } catch (e: Exception) {
            Log.e(TAG, "SpeechRecognizer start failed", e)
            _voiceState.value = VoiceState.IDLE
            onVoiceError("Could not start microphone listener: ${e.localizedMessage ?: "Unknown error"}")
        }
    }

    private fun handleTranscript(spoken: String, forWakeWord: Boolean) {
        if (!forWakeWord || waitingForWakeCommand) {
            waitingForWakeCommand = false
            _voiceState.value = if (handsFreeActive) VoiceState.WAKE_STANDBY else VoiceState.IDLE
            onCommandRecognized(spoken)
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
     * Speaks using ElevenLabs (`eleven_multilingual_v2`) when an API key is configured,
     * with optional Iron Man Helmet HUD AudioEffect processing and zero-crash automatic
     * fallback to tuned Android native TTS (0.85x pitch, 0.95x speed).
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
        stopPlaybackResourcesOnly()
        val settingsSnapshot = currentSettings

        speakJob = scope.launch {
            try {
                val resolvedVoiceId = JarvisThemeModel.resolveEffectiveVoiceId(settingsSnapshot)
                val useEdgeBangla = settingsSnapshot.ttsProvider == EdgeTtsClient.PROVIDER_EDGE_BANGLA_NEURAL
                val useElevenLabs = !useEdgeBangla &&
                    settingsSnapshot.ttsProvider != "ANDROID_NATIVE" &&
                    settingsSnapshot.elevenLabsApiKey.isNotBlank()
                val allowNativeFallback = settingsSnapshot.ttsProvider == "ANDROID_NATIVE" ||
                    settingsSnapshot.androidTtsFallbackEnabled

                if (useEdgeBangla) {
                    val profile = EdgeTtsClient.resolveVoiceProfile(settingsSnapshot)
                    _ttsEngineStatus.value = "Indian Bangla Neural • ${profile.shortName}..."

                    when (
                        val result = edgeTtsClient.synthesizeToFile(
                            context = context,
                            settings = settingsSnapshot,
                            text = cleanText
                        )
                    ) {
                        is EdgeTtsSynthesisResult.Success -> {
                            val started = playAudioFileWithFx(
                                audioFile = result.audioFile,
                                settings = settingsSnapshot,
                                statusLabel = result.voiceLabel,
                                wavEnvelope = null,
                                onPlaybackFailed = { _ ->
                                    scope.launch {
                                        speakNativeAndroidTts(
                                            cleanText = cleanText,
                                            settings = settingsSnapshot,
                                            fallbackReason = "Indian Bangla Neural (Offline Fallback • Android TTS)"
                                        )
                                    }
                                }
                            )
                            if (started) return@launch
                            speakNativeAndroidTts(
                                cleanText = cleanText,
                                settings = settingsSnapshot,
                                fallbackReason = "Indian Bangla Neural (Fallback • Android TTS)"
                            )
                        }

                        is EdgeTtsSynthesisResult.NetworkError -> {
                            // Silent fallback to Android Google TTS when Edge Neural network request fails
                            Log.w(TAG, "Edge Bangla Neural network fallback: ${result.reason}")
                            speakNativeAndroidTts(
                                cleanText = cleanText,
                                settings = settingsSnapshot,
                                fallbackReason = "Offline Fallback • Android TTS"
                            )
                        }
                    }
                    return@launch
                }

                if (useElevenLabs) {
                    val presetName = JarvisVoicePreset.labelFor(resolvedVoiceId)
                    _ttsEngineStatus.value = "ElevenLabs v2 • $presetName..."

                    when (
                        val result = elevenLabsClient.synthesizeToFile(
                            context = context,
                            apiKey = settingsSnapshot.elevenLabsApiKey,
                            voiceId = resolvedVoiceId,
                            text = cleanText
                        )
                    ) {
                        is ElevenLabsSynthesisResult.Success -> {
                            val started = playAudioFileWithFx(
                                audioFile = result.audioFile,
                                settings = settingsSnapshot,
                                statusLabel = "ElevenLabs v2 • ${result.voiceLabel}",
                                wavEnvelope = null,
                                onPlaybackFailed = { errDetail ->
                                    scope.launch {
                                        if (allowNativeFallback) {
                                            speakNativeAndroidTts(
                                                cleanText = cleanText,
                                                settings = settingsSnapshot,
                                                fallbackReason = "ElevenLabs playback fallback — Native TTS active"
                                            )
                                        } else {
                                            _ttsEngineStatus.value = "ElevenLabs audio playback error"
                                            onVoiceError("ElevenLabs audio playback failed: $errDetail")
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
                                    fallbackReason = "MediaPlayer fallback — Native TTS active"
                                )
                            } else {
                                _ttsEngineStatus.value = "ElevenLabs MediaPlayer setup failed"
                                onVoiceError("ElevenLabs audio could not initialize MediaPlayer.")
                                onSpeechCompleted()
                            }
                        }

                        is ElevenLabsSynthesisResult.HttpError -> {
                            val warning = "ElevenLabs HTTP ${result.httpCode}: ${result.reason}"
                            _ttsEngineStatus.value = warning
                            onVoiceError(warning)
                            if (allowNativeFallback) {
                                speakNativeAndroidTts(
                                    cleanText = cleanText,
                                    settings = settingsSnapshot,
                                    fallbackReason = warning
                                )
                            } else {
                                // Do NOT move lip-sync silently when ElevenLabs returns an HTTP error
                                onSpeechCompleted()
                            }
                        }

                        is ElevenLabsSynthesisResult.FallbackRequired -> {
                            _ttsEngineStatus.value = result.reason
                            if (allowNativeFallback) {
                                speakNativeAndroidTts(
                                    cleanText = cleanText,
                                    settings = settingsSnapshot,
                                    fallbackReason = result.reason
                                )
                            } else {
                                onVoiceError(result.reason)
                                onSpeechCompleted()
                            }
                        }
                    }
                } else if (allowNativeFallback) {
                    speakNativeAndroidTts(
                        cleanText = cleanText,
                        settings = settingsSnapshot,
                        fallbackReason = null
                    )
                } else {
                    // Android built-in TTS is disabled and no ElevenLabs key is set:
                    // keep curved captions visible cleanly without fake silent mouth movement
                    val presetName = JarvisVoicePreset.labelFor(resolvedVoiceId)
                    _ttsEngineStatus.value = "ElevenLabs API key needed for $presetName (Android TTS OFF)"
                    onSpeechCompleted()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (settingsSnapshot.ttsProvider == EdgeTtsClient.PROVIDER_EDGE_BANGLA_NEURAL ||
                    settingsSnapshot.androidTtsFallbackEnabled ||
                    settingsSnapshot.ttsProvider == "ANDROID_NATIVE"
                ) {
                    Log.w(TAG, "Speech pipeline recovered via direct native TTS fallback", e)
                    speakNativeDirect(cleanText, settingsSnapshot, "Recovered via Native TTS")
                } else {
                    val errText = "ElevenLabs error: ${e.localizedMessage ?: "Audio link interrupted"}"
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
                val envelope = withContext(Dispatchers.IO) {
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

        // Apply tuned deep JARVIS pitch (default 0.85f) and calm speech rate (default 0.95f)
        tts?.setPitch(settings.ttsPitch.coerceIn(0.5f, 2.0f))
        tts?.setSpeechRate(settings.ttsSpeed.coerceIn(0.5f, 2.0f))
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
                    val fxApplied = audioFxController.applyHelmetHudEffects(
                        mediaPlayer = mp,
                        enabled = settings.cinematicFilterEnabled
                    )
                    val fxSuffix = when {
                        settings.cinematicFilterEnabled && fxApplied -> " • HUD Filter ON"
                        settings.cinematicFilterEnabled -> " • HUD Filter Ready"
                        else -> " • Direct Audio"
                    }

                    val vizAttached = audioFxController.attachRealtimeVisualizer(
                        context = context,
                        audioSessionId = mp.audioSessionId
                    ) { amplitude, viseme ->
                        if (runCatching { mp.isPlaying }.getOrDefault(false)) {
                            _audioLevel.value = amplitude
                            _visemeLevel.value = amplitude
                            _visemeShape.value = viseme
                        }
                    }

                    // Start audio FIRST; begin holographic lip-sync ONLY once MediaPlayer.start() actually begins playing
                    mp.start()
                    _ttsEngineStatus.value = "$statusLabel$fxSuffix"
                    _voiceState.value = VoiceState.SPEAKING
                    startRealtimeSyncLoop(mp, wavEnvelope, vizAttached)
                }
                setOnCompletionListener {
                    stopVisemePulse()
                    audioFxController.release()
                    releaseMediaPlayerOnly()
                    onSpeechCompleted()
                }
                setOnErrorListener { _, what, extra ->
                    Log.w(TAG, "MediaPlayer error ($what / $extra)")
                    stopVisemePulse()
                    audioFxController.release()
                    releaseMediaPlayerOnly()
                    onPlaybackFailed("MediaPlayer error ($what / $extra)")
                    true
                }
                prepareAsync()
            }
            mediaPlayer = player
            true
        } catch (e: Exception) {
            Log.w(TAG, "MediaPlayer setup failed", e)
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
        stopListening()
        stopSpeaking()
        mainHandler.post {
            speechRecognizer?.destroy()
            speechRecognizer = null
        }
        tts?.shutdown()
        tts = null
    }
}
