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
import android.util.Log
import androidx.core.content.ContextCompat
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
    private val onVoiceStatusNotice: (String) -> Unit = {}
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
    private var pilotGuardJob: Job? = null
    private var pilotConsecutiveEmptyTimeouts = 0
    @Volatile
    private var lastPilotVoiceVerifiedOwner = false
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

    fun isPilotContinuousMode(): Boolean = pilotContinuousMode

    /**
     * Enables/disables invisible smooth continuous listening for Stealth Hands-Free Pilot Mode.
     * Uses a single calm on-device Acoustic + Owner Voiceprint + YouTube Speaker Shield monitor
     * so the mic NEVER bounces up/down every 150ms and only wakes SpeechRecognizer for the owner!
     */
    fun setPilotContinuousMode(enabled: Boolean) {
        pilotContinuousMode = enabled
        pilotPausedForTask = false
        pilotConsecutiveEmptyTimeouts = 0
        lastPilotVoiceVerifiedOwner = false
        cancelPilotRearm()
        stopPilotAcousticGuard()
        if (enabled) {
            if (_voiceState.value != VoiceState.SPEAKING) {
                schedulePilotRearm(180L)
            }
        } else {
            stopListening()
        }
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
        } else if (pilotContinuousMode && _voiceState.value != VoiceState.SPEAKING) {
            schedulePilotRearm(240L)
        }
    }

    fun triggerInstantPilotRearm(delayMs: Long = 220L) {
        if (pilotContinuousMode && !pilotPausedForTask && _voiceState.value != VoiceState.SPEAKING) {
            schedulePilotRearm(delayMs)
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

    private fun shouldUsePilotAcousticGuard(): Boolean {
        val hasMicPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPerm) return false
        return currentSettings.pilotSmoothWakeGuardEnabled ||
            (currentSettings.ownerVoiceLockEnabled && OwnerVoiceprintEngine.hasEnrolledProfile(context)) ||
            currentSettings.mediaSpeakerShieldEnabled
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
     * Smooth, single-session on-device AudioRecord guard for Hands-Free Full Pilot.
     * Eliminates rapid SpeechRecognizer up/down flickering while blocking wind, TV,
     * YouTube/phone speaker audio, and non-owner voices via OwnerVoiceprintEngine.
     */
    @SuppressLint("MissingPermission")
    private fun startPilotAcousticGuardMonitor() {
        if (pilotGuardJob?.isActive == true) return
        if (!pilotContinuousMode || pilotPausedForTask || _voiceState.value == VoiceState.SPEAKING) return

        pilotGuardJob = scope.launch(Dispatchers.IO) {
            val sampleRate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3_200)

            // Prefer VOICE_RECOGNITION first so Pilot matches OwnerVoiceprintEngine & Live Soul hardware gain
            val sources = intArrayOf(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.VOICE_COMMUNICATION
            )
            var recorder: AudioRecord? = null
            for (src in sources) {
                val cand = runCatching {
                    AudioRecord(
                        src,
                        sampleRate,
                        AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT,
                        minBuf * 2
                    )
                }.getOrNull()
                if (cand != null && cand.state == AudioRecord.STATE_INITIALIZED) {
                    recorder = cand
                    break
                }
                cand?.release()
            }

            if (recorder == null) {
                // Hardware busy: gracefully fall back to calm SpeechRecognizer re-arm
                if (pilotContinuousMode && !pilotPausedForTask && _voiceState.value != VoiceState.SPEAKING) {
                    mainHandler.postDelayed(
                        {
                            if (pilotContinuousMode && !pilotPausedForTask && _voiceState.value != VoiceState.SPEAKING) {
                                startRecognitionInternal(forWakeWord = false, silentMode = true)
                            }
                        },
                        900L
                    )
                }
                return@launch
            }

            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            var agc: AutomaticGainControl? = null
            var triggeredSpeechRecognizer = false

            try {
                val sessionId = recorder.audioSessionId
                runCatching {
                    if (AcousticEchoCanceler.isAvailable()) {
                        aec = AcousticEchoCanceler.create(sessionId)?.apply { enabled = true }
                    }
                }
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
                _voiceState.value = VoiceState.WAKE_STANDBY
                _audioLevel.value = 0f

                val frameBytes = ByteArray(2_560) // 80ms @ 16kHz PCM16
                val onsetFrames = ArrayList<ByteArray>(5)
                var ambientFloor = 0.008f
                var lastMediaCheckMs = 0L
                var mediaOnSpeaker = false
                var rejectedCooldownUntilMs = 0L

                while (isActive && pilotContinuousMode && !pilotPausedForTask && _voiceState.value != VoiceState.SPEAKING) {
                    val read = runCatching {
                        recorder.read(frameBytes, 0, frameBytes.size)
                    }.getOrDefault(-1)
                    if (read <= 0) {
                        delay(20L)
                        continue
                    }

                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastMediaCheckMs >= 600L) {
                        lastMediaCheckMs = nowMs
                        val ownMedia = if (_voiceState.value == VoiceState.SPEAKING) 1 else 0
                        mediaOnSpeaker = currentSettings.mediaSpeakerShieldEnabled &&
                            OwnerVoiceprintEngine.isExternalMediaPlayingOnPhoneSpeaker(
                                context = context,
                                ownActiveMediaPlayers = ownMedia
                            )
                    }

                    val chunk = if (read == frameBytes.size) frameBytes.copyOf() else frameBytes.copyOf(read)
                    OwnerVoiceprintEngine.applyWindCutHighPassInPlace(chunk)
                    val rms = computePcm16Rms(chunk)

                    if (nowMs < rejectedCooldownUntilMs) {
                        onsetFrames.clear()
                        continue
                    }

                    val triggerFloor = if (mediaOnSpeaker) {
                        maxOf(ambientFloor * 2.4f, 0.048f)
                    } else {
                        maxOf(ambientFloor * 2.1f, 0.013f, currentSettings.liveSoulNoiseGateThreshold)
                    }

                    val hasEnrolled = OwnerVoiceprintEngine.hasEnrolledProfile(context)
                    val lockActive = currentSettings.ownerVoiceLockEnabled && hasEnrolled
                    val isHumanSpeech = if (!mediaOnSpeaker && lockActive) {
                        rms >= triggerFloor
                    } else {
                        rms >= triggerFloor &&
                            OwnerVoiceprintEngine.isGenuineHumanSpeechFrame(
                                pcmBytes = chunk,
                                isExternalMediaPlaying = mediaOnSpeaker,
                                alreadyHighPassFiltered = true
                            )
                    }

                    if (isHumanSpeech) {
                        onsetFrames.add(chunk)
                        val neededFrames = if (lockActive) 4 else 3
                        if (onsetFrames.size >= neededFrames) {
                            val totalBytes = onsetFrames.sumOf { it.size }
                            val combined = ByteArray(totalBytes)
                            var offset = 0
                            for (f in onsetFrames) {
                                System.arraycopy(f, 0, combined, offset, f.size)
                                offset += f.size
                            }
                            onsetFrames.clear()

                            val verification = OwnerVoiceprintEngine.verifyPcm16Bytes(
                                pcmBytes = combined,
                                context = context,
                                strictness = currentSettings.ownerVoiceStrictness,
                                isExternalMediaPlaying = mediaOnSpeaker,
                                alreadyHighPassFiltered = true
                            )

                            val allowedToWake = if (lockActive) {
                                verification.isOwner
                            } else {
                                verification.isHumanVoice && (!mediaOnSpeaker || verification.isOwner)
                            }

                            if (allowedToWake) {
                                lastPilotVoiceVerifiedOwner = lockActive && verification.isOwner
                                triggeredSpeechRecognizer = true
                                break
                            } else {
                                // Silently reject YouTube voice, TV, wind, or another person nearby!
                                rejectedCooldownUntilMs = nowMs + 420L
                            }
                        }
                    } else {
                        if (onsetFrames.isNotEmpty() && rms < triggerFloor * 0.65f) {
                            onsetFrames.clear()
                        }
                        if (onsetFrames.isEmpty()) {
                            ambientFloor = (ambientFloor * 0.94f + rms * 0.06f).coerceIn(0.003f, 0.036f)
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Pilot acoustic guard loop exited safely", e)
            } finally {
                runCatching { aec?.release() }
                runCatching { ns?.release() }
                runCatching { agc?.release() }
                runCatching {
                    if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                        recorder.stop()
                    }
                }
                runCatching { recorder.release() }
                pilotGuardJob = null
            }

            if (triggeredSpeechRecognizer && pilotContinuousMode && !pilotPausedForTask && _voiceState.value != VoiceState.SPEAKING) {
                // Ultra-snappy 35ms HAL release gap so SpeechRecognizer catches the user's words immediately
                delay(35L)
                mainHandler.post {
                    if (pilotContinuousMode && !pilotPausedForTask && _voiceState.value != VoiceState.SPEAKING) {
                        startRecognitionInternal(forWakeWord = false, silentMode = true)
                    }
                }
            }
        }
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

        val (isOffline, isSlowNet) = checkNetworkCondition()
        val canOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(context) }.getOrDefault(false)
        // On slow mobile data (2G/3G/weak 4G), prefer zero-latency on-device STT first so JARVIS
        // hears every word clearly in ~150ms without waiting on slow speech upload!
        val useOfflineNow = !forceCloud && (preferOffline || isOffline || (isSlowNet && canOnDevice))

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
                            // transparently fall back to cloud recognizer once!
                            if (useOfflineNow && !isOffline && !retriedCloudFallbackThisTurn &&
                                (isOnDeviceLangMissing || error == SpeechRecognizer.ERROR_CLIENT)
                            ) {
                                retriedCloudFallbackThisTurn = true
                                Log.w(TAG, "On-device STT unavailable for locale ($error) — falling back to cloud STT")
                                mainHandler.postDelayed(
                                    { startRecognitionInternal(forWakeWord, silentMode, preferOffline = false, forceCloud = true) },
                                    120L
                                )
                                return@runCatching
                            }

                            // AUTOMATIC OFFLINE ON-DEVICE FALLBACK on cloud network errors
                            if (isNetworkOrServerErr && !useOfflineNow && !retriedOfflineThisTurn) {
                                retriedOfflineThisTurn = true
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
            // If YouTube/media is actively playing out the phone speaker and no Owner Voiceprint
            // already verified this utterance, require the wake word so YouTube speech never triggers actions!
            val mediaActiveNow = pilotContinuousMode &&
                currentSettings.mediaSpeakerShieldEnabled &&
                OwnerVoiceprintEngine.isExternalMediaPlayingOnPhoneSpeaker(context)
            if (mediaActiveNow && !wasOwnerVerified) {
                val wakePhrase = currentSettings.wakeWord.trim().lowercase(Locale.ROOT)
                val lower = spoken.lowercase(Locale.ROOT)
                val hasWake = lower.contains(wakePhrase) ||
                    lower.contains("jarvis") ||
                    spoken.contains("জার্ভিস") ||
                    spoken.contains("জারভিস")
                if (!hasWake) {
                    Log.i(TAG, "Media Speaker Shield ignored YouTube/background speech: $spoken")
                    _voiceState.value = VoiceState.IDLE
                    if (pilotContinuousMode && !pilotPausedForTask) {
                        schedulePilotRearm(320L)
                    }
                    return
                }
            }

            _voiceState.value = if (handsFreeActive) VoiceState.WAKE_STANDBY else VoiceState.IDLE
            onCommandRecognized(spoken)
            if (pilotContinuousMode && !pilotPausedForTask) {
                // Return calmly to the smooth guard if command executed silently without TTS or a busy task
                schedulePilotRearm(340L)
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
        if (!currentSettings.ttsEnabled && !forceSpeak) return
        val cleanText = GeminiStudioTtsClient.sanitizeTextForTts(rawText)
        if (cleanText.isBlank()) return

        _currentSpokenText.value = cleanText
        if (pilotContinuousMode) {
            // Pause continuous mic cleanly while speaking so JARVIS never hears its own TTS output
            cancelPilotRearm()
            stopRecognizerOnly()
        }
        stopPlaybackResourcesOnly()
        val settingsSnapshot = currentSettings

        speakJob = scope.launch {
            try {
                val voiceName = JarvisThemeModel.resolveEffectiveGeminiVoice(settingsSnapshot)
                val rawGeminiKeys = settingsSnapshot.geminiApiKey.trim()
                    .ifBlank { PermanentKeyStore.getGeminiApiKey(context).trim() }

                if (!com.example.core.ai.GeminiKeyRotator.hasAnyConfiguredKeys(rawGeminiKeys)) {
                    val missingMsg = "Gemini Studio Voice ($voiceName) requires your Gemini API Key in Control → Direct Gemini AI."
                    _ttsEngineStatus.value = "Gemini API Key Required ($voiceName)"
                    onVoiceStatusNotice(missingMsg)
                    onSpeechCompleted()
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
                            onPlaybackFailed = { errDetail ->
                                scope.launch {
                                    val err = "Gemini Voice playback interrupted: $errDetail"
                                    _ttsEngineStatus.value = err
                                    onVoiceStatusNotice(err)
                                    onSpeechCompleted()
                                }
                            }
                        )
                        if (started) return@launch
                        val err = "Gemini Studio Voice could not initialize audio output."
                        _ttsEngineStatus.value = err
                        onVoiceStatusNotice(err)
                        onSpeechCompleted()
                    }

                    is GeminiTtsSynthesisResult.AllKeysExhausted -> {
                        // Calm, non-intrusive status notice — NEVER a red HTTP 429 error popup!
                        _ttsEngineStatus.value = result.reason
                        onVoiceStatusNotice(result.reason)
                        onSpeechCompleted()
                    }

                    is GeminiTtsSynthesisResult.HttpError -> {
                        if (com.example.core.ai.GeminiKeyRotator.isRotatableHttpCode(result.httpCode) ||
                            result.reason.contains("429", ignoreCase = true)
                        ) {
                            val restingMsg = com.example.core.ai.GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE
                            _ttsEngineStatus.value = restingMsg
                            onVoiceStatusNotice(restingMsg)
                        } else {
                            _ttsEngineStatus.value = result.reason
                            onVoiceStatusNotice(result.reason)
                        }
                        onSpeechCompleted()
                    }

                    is GeminiTtsSynthesisResult.Failure -> {
                        _ttsEngineStatus.value = result.reason
                        onVoiceStatusNotice(result.reason)
                        onSpeechCompleted()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val errText = "Gemini Voice link interrupted: ${e.localizedMessage ?: "Retrying soon"}"
                _ttsEngineStatus.value = errText
                onVoiceStatusNotice(errText)
                onSpeechCompleted()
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
