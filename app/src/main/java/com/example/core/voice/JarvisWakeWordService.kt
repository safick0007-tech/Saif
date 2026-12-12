package com.example.core.voice

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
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
import com.example.core.ai.GeminiKeyRotator
import com.example.core.holocanvas.HoloCanvasEngine
import com.example.data.PermanentKeyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

private const val WAKE_TAG = "JarvisWakeWordService"

data class WakeWordEvent(
    val trailingCommand: String,
    val timestampMs: Long = System.currentTimeMillis()
)

object WakeWordServiceBridge {
    private val _isServiceRunning = MutableStateFlow(false)
    val isServiceRunning: StateFlow<Boolean> = _isServiceRunning.asStateFlow()

    private val _isMicPausedForForeground = MutableStateFlow(false)
    val isMicPausedForForeground: StateFlow<Boolean> = _isMicPausedForForeground.asStateFlow()

    private val _wakeEvents = MutableSharedFlow<WakeWordEvent>(extraBufferCapacity = 4)
    val wakeEvents: SharedFlow<WakeWordEvent> = _wakeEvents.asSharedFlow()

    internal fun setRunning(running: Boolean) {
        _isServiceRunning.value = running
    }

    internal fun setMicPaused(paused: Boolean) {
        _isMicPausedForForeground.value = paused
    }

    internal fun emitWakeEvent(trailingCommand: String) {
        _wakeEvents.tryEmit(WakeWordEvent(trailingCommand = trailingCommand.trim()))
    }
}

/**
 * 100% ZERO-BEEP "Hey Jarvis" / "হে জার্ভিস" Wake-Word ForegroundService.
 *
 * Architecture:
 * - PRIMARY ENGINE (Online 2G/3G/4G/WiFi): Runs a completely silent raw `AudioRecord` listener
 *   (MIC -> VOICE_RECOGNITION -> DEFAULT failover, NoiseSuppressor + AGC, NO AcousticEchoCanceler)
 *   that NEVER invokes Android SpeechRecognizer in standby -> LITERALLY ZERO BEEP SOUND on ALL OEMs!
 *   The instant the user speaks, captures 400ms pre-roll + speech -> cuts crisply after 320ms silence
 *   -> compresses to ~2 KB/sec 16 kbps AAC-LC ADTS (with automatic WAV fallback) -> transcribes via
 *   Gemini 2.5 Flash so both "Hey Jarvis" and any trailing Bengali/English command trigger instantly!
 * - OFFLINE / NO-KEY FALLBACK: Waits silently on `AudioRecord` until real voice energy arrives
 *   (never loops SpeechRecognizer in silence!) and only then triggers one triple-stream-muted
 *   (STREAM_MUSIC + STREAM_NOTIFICATION + STREAM_SYSTEM) SpeechRecognizer cycle before returning
 *   to silent AudioRecord standby.
 * - SELF-HEALING WATCHDOG: Checks every 4s and auto-recovers if any OEM HAL or phone call interrupts mic.
 */
class JarvisWakeWordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val wakeSttHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(16, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private var wakeAudioJob: Job? = null
    private var wakeSttJob: Job? = null
    @Volatile
    private var activeRecorder: AudioRecord? = null
    private val isAudioLoopAlive = AtomicBoolean(false)
    @Volatile
    private var isTranscribingWakeClip = false

    private var speechRecognizer: SpeechRecognizer? = null
    private var isListeningRecognizerNow = false

    @Volatile
    private var isPausedForOtherMic = false
    @Volatile
    private var isDestroyed = false
    private var lastWakeTriggerAtMs = 0L
    private var wakeLock: PowerManager.WakeLock? = null

    private val mutedBeepStreams = mutableSetOf<Int>()
    private val safetyUnmuteRunnable = Runnable {
        restoreRecognizerBeepStreams()
    }

    private var pendingWakePhraseText: String? = null
    private val pendingWakeRunnable = Runnable {
        val phrase = pendingWakePhraseText
        pendingWakePhraseText = null
        if (!phrase.isNullOrBlank()) {
            fireWakeNow(phrase)
        }
    }

    private val restartSilentMonitorRunnable = Runnable {
        if (!isDestroyed && !isPausedForOtherMic) {
            startSilentWakeAudioMonitor()
        }
    }

    private val selfHealingWatchdogRunnable = object : Runnable {
        override fun run() {
            if (isDestroyed) return
            if (!isPausedForOtherMic &&
                !isAudioLoopAlive.get() &&
                wakeAudioJob?.isActive != true &&
                !isListeningRecognizerNow
            ) {
                Log.w(WAKE_TAG, "Hey Jarvis watchdog detected idle listener — auto-rearming silently")
                startSilentWakeAudioMonitor()
            }
            mainHandler.postDelayed(this, 4_000L)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isDestroyed = false
        activeInstance = this
        ensureSilentChannel()
        mainHandler.postDelayed(selfHealingWatchdogRunnable, 4_000L)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val action = intent?.action ?: ACTION_START

        if (action == ACTION_STOP) {
            stopEverythingAndSelf()
            return START_NOT_STICKY
        }

        if (!hasRecordAudioPermission(this)) {
            stopEverythingAndSelf()
            return START_NOT_STICKY
        }

        if (!startAsMicrophoneForeground()) {
            stopEverythingAndSelf()
            return START_NOT_STICKY
        }

        WakeWordServiceBridge.setRunning(true)

        when (action) {
            ACTION_PAUSE_MIC -> {
                pauseAllMicCaptureInternal("JARVIS Active • Wake Standby")
            }

            ACTION_RESUME_MIC -> {
                resumeSilentWakeInternal()
            }

            else -> {
                val startPaused = intent?.getBooleanExtra(EXTRA_START_PAUSED, false) == true
                if (startPaused) {
                    pauseAllMicCaptureInternal("JARVIS Active • Wake Standby")
                } else {
                    resumeSilentWakeInternal()
                }
            }
        }

        return START_STICKY
    }

    override fun onDestroy() {
        isDestroyed = true
        if (activeInstance === this) {
            activeInstance = null
        }
        mainHandler.removeCallbacksAndMessages(null)
        stopSilentWakeAudioMonitor(waitForHalRelease = false)
        stopRecognizerQuietly()
        restoreRecognizerBeepStreams()
        releaseWakeLockSafely()
        serviceScope.cancel()
        WakeWordServiceBridge.setMicPaused(false)
        WakeWordServiceBridge.setRunning(false)
        super.onDestroy()
    }

    internal fun pauseAllMicCaptureInternal(
        statusText: String = "JARVIS Active • Wake Standby",
        waitForHalRelease: Boolean = false
    ): Boolean {
        val hadActiveMic = isAudioLoopAlive.get() ||
            wakeAudioJob?.isActive == true ||
            isListeningRecognizerNow ||
            speechRecognizer != null
        isPausedForOtherMic = true
        WakeWordServiceBridge.setMicPaused(true)
        mainHandler.removeCallbacks(restartSilentMonitorRunnable)
        stopSilentWakeAudioMonitor(waitForHalRelease = waitForHalRelease)
        stopRecognizerQuietly()
        restoreRecognizerBeepStreams()
        updateNotification(statusText)
        return hadActiveMic
    }

    internal fun resumeSilentWakeInternal() {
        if (isDestroyed || !hasRecordAudioPermission(this)) return
        val wasPaused = isPausedForOtherMic
        isPausedForOtherMic = false
        WakeWordServiceBridge.setMicPaused(false)
        updateNotification("Silent Wake Active • Say \"Hey Jarvis\" / \"হে জার্ভিস\"")
        if (wasPaused || (!isAudioLoopAlive.get() && wakeAudioJob?.isActive != true && !isListeningRecognizerNow)) {
            scheduleSilentRestart(260L)
        }
    }

    private fun stopEverythingAndSelf() {
        isDestroyed = true
        if (activeInstance === this) {
            activeInstance = null
        }
        mainHandler.removeCallbacksAndMessages(null)
        stopSilentWakeAudioMonitor(waitForHalRelease = false)
        stopRecognizerQuietly()
        restoreRecognizerBeepStreams()
        releaseWakeLockSafely()
        serviceScope.cancel()
        WakeWordServiceBridge.setMicPaused(false)
        WakeWordServiceBridge.setRunning(false)
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                stopForeground(STOP_FOREGROUND_REMOVE)
            } else {
                @Suppress("DEPRECATION")
                stopForeground(true)
            }
        }
        stopSelf()
    }

    private fun scheduleSilentRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartSilentMonitorRunnable)
        if (!isDestroyed && !isPausedForOtherMic) {
            mainHandler.postDelayed(restartSilentMonitorRunnable, delayMs.coerceAtLeast(180L))
        }
    }

    private fun stopSilentWakeAudioMonitor(waitForHalRelease: Boolean) {
        wakeAudioJob?.cancel()
        wakeAudioJob = null
        wakeSttJob?.cancel()
        wakeSttJob = null
        isTranscribingWakeClip = false
        val rec = activeRecorder
        if (rec != null) {
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
        }
        if (waitForHalRelease && isAudioLoopAlive.get()) {
            val deadline = System.currentTimeMillis() + 280L
            while (isAudioLoopAlive.get() && System.currentTimeMillis() < deadline) {
                runCatching { Thread.sleep(15L) }
            }
        }
    }

    /**
     * 100% SILENT AudioRecord Wake-Word Listener (ZERO system beep on EVERY Android phone!).
     * Listens continuously at ultra-low power, detects speech in 160ms with 400ms pre-roll
     * (never clipping "Hey"), cuts cleanly after 320ms silence, and transcribes with ~2 KB/sec
     * AAC-LC -> Gemini 2.5 Flash (works even on 2G/3G slow data!).
     */
    @SuppressLint("MissingPermission")
    private fun startSilentWakeAudioMonitor() {
        if (isDestroyed || isPausedForOtherMic) return
        if (!hasRecordAudioPermission(this)) {
            stopEverythingAndSelf()
            return
        }
        if (wakeAudioJob?.isActive == true || isListeningRecognizerNow) return

        stopRecognizerQuietly()
        restoreRecognizerBeepStreams()

        wakeAudioJob = serviceScope.launch {
            isAudioLoopAlive.set(true)
            var fallbackToSingleMutedRecognizer = false
            try {
                val sampleRate = 16_000
                val minBuf = AudioRecord.getMinBufferSize(
                    sampleRate,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT
                ).coerceAtLeast(3_200)

                // Prefer raw MIC first so MIUI/Samsung/Realme never mute VOICE_RECOGNITION in background
                val sources = intArrayOf(
                    MediaRecorder.AudioSource.MIC,
                    MediaRecorder.AudioSource.VOICE_RECOGNITION,
                    MediaRecorder.AudioSource.DEFAULT
                )

                var sourceIdx = 0
                while (isActive && !isDestroyed && !isPausedForOtherMic && sourceIdx < sources.size) {
                    val src = sources[sourceIdx]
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
                        sourceIdx++
                        continue
                    }

                    activeRecorder = recorder
                    var ns: NoiseSuppressor? = null
                    var agc: AutomaticGainControl? = null
                    var retryNextSource = false

                    try {
                        val sessionId = recorder.audioSessionId
                        // Skip AcousticEchoCanceler (no far-end track during wake standby; AEC can mute mics!)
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
                            val frameBytes = ByteArray(2_560) // 80ms @ 16kHz PCM16
                            val preRoll = ArrayDeque<ByteArray>(6) // 400ms pre-roll -> never clips "Hey"
                            val onsetFrames = ArrayList<ByteArray>(4)
                            val utteranceStream = ByteArrayOutputStream(48_000)

                            var ambientFloor = 0.0038f
                            var calibrationFrames = 0
                            var consecutiveDeadFrames = 0
                            var lastMediaCheckMs = 0L
                            var mediaOnSpeaker = false
                            var hpPrevX = 0f
                            var hpPrevY = 0f

                            var isCapturing = false
                            var captureFrames = 0
                            var silentAfterSpeechFrames = 0
                            var peakSpeechRms = 0f

                            fun pushPreRoll(frame: ByteArray) {
                                if (preRoll.size >= 5) preRoll.removeFirst()
                                preRoll.addLast(frame)
                            }

                            fun applyWindHighPass(pcm: ByteArray) {
                                val count = pcm.size / 2
                                var idx = 0
                                while (idx < count) {
                                    val lo = pcm[idx * 2].toInt() and 0xFF
                                    val hi = pcm[idx * 2 + 1].toInt()
                                    val x = ((hi shl 8) or lo).toFloat()
                                    val y = 0.968f * (hpPrevY + x - hpPrevX)
                                    hpPrevX = x
                                    hpPrevY = y
                                    val clamped = y.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                    pcm[idx * 2] = (clamped and 0xFF).toByte()
                                    pcm[idx * 2 + 1] = ((clamped shr 8) and 0xFF).toByte()
                                    idx++
                                }
                            }

                            while (isActive && !isDestroyed && !isPausedForOtherMic) {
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

                                // Drain audio quietly while previous wake clip is being checked
                                if (isTranscribingWakeClip) {
                                    onsetFrames.clear()
                                    preRoll.clear()
                                    continue
                                }

                                // Detect dead/muted HAL audio (maxAbs <= 12) and switch AudioSource automatically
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
                                    if (consecutiveDeadFrames >= 24) {
                                        Log.w(WAKE_TAG, "Wake AudioRecord source=$src muted/zero — cycling next AudioSource")
                                        retryNextSource = true
                                        break
                                    }
                                    continue
                                } else {
                                    consecutiveDeadFrames = 0
                                }

                                val nowMs = System.currentTimeMillis()
                                if (nowMs - lastMediaCheckMs >= 700L) {
                                    lastMediaCheckMs = nowMs
                                    mediaOnSpeaker = OwnerVoiceprintEngine.isExternalMediaPlayingOnPhoneSpeaker(
                                        context = this@JarvisWakeWordService,
                                        ownActiveMediaPlayers = 0
                                    )
                                }

                                val chunk = if (read == frameBytes.size) frameBytes.copyOf() else frameBytes.copyOf(read)
                                applyWindHighPass(chunk)
                                val rms = VoiceSttAudioCodec.computePcm16Rms(chunk)

                                if (calibrationFrames < 4 && !isCapturing) {
                                    calibrationFrames++
                                    ambientFloor = (ambientFloor * 0.65f + rms * 0.35f).coerceIn(0.0012f, 0.016f)
                                    pushPreRoll(chunk)
                                    continue
                                }

                                if (isCapturing) {
                                    utteranceStream.write(chunk)
                                    captureFrames++
                                    if (rms > peakSpeechRms) peakSpeechRms = rms

                                    val stopFloor = if (mediaOnSpeaker) {
                                        maxOf(ambientFloor * 1.38f, peakSpeechRms * 0.28f, 0.015f)
                                    } else {
                                        maxOf(ambientFloor * 1.22f, peakSpeechRms * 0.20f, 0.0038f)
                                    }

                                    if (rms < stopFloor) {
                                        silentAfterSpeechFrames++
                                    } else {
                                        silentAfterSpeechFrames = 0
                                    }

                                    // Crisp 320ms end-of-speech cut (4 frames) or 6.4s cap (80 frames)
                                    if (silentAfterSpeechFrames >= 4 || captureFrames >= 80) {
                                        val capturedPcm = utteranceStream.toByteArray()
                                        utteranceStream.reset()
                                        isCapturing = false
                                        captureFrames = 0
                                        silentAfterSpeechFrames = 0
                                        peakSpeechRms = 0f
                                        preRoll.clear()
                                        onsetFrames.clear()

                                        if (capturedPcm.size >= 6_400) {
                                            val rawKeys = PermanentKeyStore.getGeminiApiKey(this@JarvisWakeWordService).trim()
                                            val offlineNow = isDeviceCompletelyOffline()
                                            val slowNetNow = isSlowNetwork()
                                            if (!offlineNow && GeminiKeyRotator.hasAnyConfiguredKeys(rawKeys)) {
                                                isTranscribingWakeClip = true
                                                wakeSttJob?.cancel()
                                                wakeSttJob = serviceScope.launch {
                                                    try {
                                                        val wakePrompt =
                                                            "Listen carefully to this voice clip. The user may be calling their AI assistant " +
                                                                "'Hey Jarvis' (or 'হে জার্ভিস' / 'জারভিস' / 'জার্ভিস') optionally followed by a command " +
                                                                "in Bengali (বাংলা), English, or Banglish. " +
                                                                "Transcribe the exact spoken words verbatim in plain text (no quotes, no markdown). " +
                                                                "If the clip contains only noise, music, TV background, breathing, or silence, output exactly: EMPTY"
                                                        val res = VoiceSttAudioCodec.transcribePcmWithGemini(
                                                            httpClient = wakeSttHttpClient,
                                                            pcm16Bytes = capturedPcm,
                                                            rawGeminiKeys = rawKeys,
                                                            prompt = wakePrompt,
                                                            isSlowNetwork = slowNetNow
                                                        )
                                                        when (res) {
                                                            is GeminiSttResult.Transcript -> {
                                                                Log.i(WAKE_TAG, "Silent Wake Gemini STT heard: ${res.text}")
                                                                if (isWakePhraseMatch(res.text)) {
                                                                    mainHandler.post {
                                                                        if (!isDestroyed && !isPausedForOtherMic) {
                                                                            fireWakeNow(res.text)
                                                                        }
                                                                    }
                                                                }
                                                            }
                                                            is GeminiSttResult.SilenceOrNoise -> Unit
                                                            is GeminiSttResult.ApiUnavailable -> {
                                                                Log.w(WAKE_TAG, "Wake Gemini STT unavailable (${res.reason})")
                                                            }
                                                        }
                                                    } finally {
                                                        isTranscribingWakeClip = false
                                                    }
                                                }
                                            } else {
                                                // Completely offline or no Gemini key -> trigger ONE silent-muted SpeechRecognizer turn
                                                fallbackToSingleMutedRecognizer = true
                                                break
                                            }
                                        }
                                    }
                                    continue
                                }

                                // ---- ULTRA-SENSITIVE STANDBY SPEECH DETECTION ----
                                val triggerFloor = if (mediaOnSpeaker) {
                                    maxOf(ambientFloor * 1.85f, 0.024f)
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
                                    if (onsetFrames.size >= 2) { // Crisp 160ms voice onset
                                        val rawKeys = PermanentKeyStore.getGeminiApiKey(this@JarvisWakeWordService).trim()
                                        val offlineNow = isDeviceCompletelyOffline()
                                        if (!offlineNow && GeminiKeyRotator.hasAnyConfiguredKeys(rawKeys)) {
                                            utteranceStream.reset()
                                            for (f in preRoll) utteranceStream.write(f)
                                            for (f in onsetFrames) utteranceStream.write(f)
                                            captureFrames = preRoll.size + onsetFrames.size
                                            silentAfterSpeechFrames = 0
                                            peakSpeechRms = rms
                                            isCapturing = true
                                            preRoll.clear()
                                            onsetFrames.clear()
                                        } else {
                                            onsetFrames.clear()
                                            fallbackToSingleMutedRecognizer = true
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
                    } catch (t: Throwable) {
                        Log.w(WAKE_TAG, "Silent wake AudioRecord loop exited safely", t)
                    } finally {
                        if (activeRecorder === recorder) activeRecorder = null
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
                        sourceIdx++
                        delay(80L)
                    } else {
                        break
                    }
                }

                if (sourceIdx >= sources.size) {
                    fallbackToSingleMutedRecognizer = true
                }
            } finally {
                isAudioLoopAlive.set(false)
            }

            if (fallbackToSingleMutedRecognizer && !isDestroyed && !isPausedForOtherMic) {
                delay(45L)
                mainHandler.post {
                    if (!isDestroyed && !isPausedForOtherMic) {
                        startSingleMutedRecognizerFallback()
                    }
                }
            }
        }
    }

    /**
     * Triple-stream mute (STREAM_MUSIC + STREAM_NOTIFICATION + STREAM_SYSTEM) used ONLY during
     * the rare offline/no-key SpeechRecognizer fallback so Android NEVER plays any "beep" sound!
     */
    private fun muteRecognizerBeepStreams() {
        mainHandler.removeCallbacks(safetyUnmuteRunnable)
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val streams = intArrayOf(
            AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_SYSTEM,
            AudioManager.STREAM_MUSIC
        )
        for (stream in streams) {
            if (stream !in mutedBeepStreams) {
                val muted = runCatching {
                    if (!am.isStreamMute(stream)) {
                        am.adjustStreamVolume(
                            stream,
                            AudioManager.ADJUST_MUTE,
                            AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE
                        )
                        true
                    } else false
                }.getOrDefault(false)
                if (muted) mutedBeepStreams.add(stream)
            }
        }
        mainHandler.postDelayed(safetyUnmuteRunnable, 2_200L)
    }

    private fun unmuteMusicStreamOnly() {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (mutedBeepStreams.remove(AudioManager.STREAM_MUSIC)) {
            runCatching {
                am.adjustStreamVolume(
                    AudioManager.STREAM_MUSIC,
                    AudioManager.ADJUST_UNMUTE,
                    AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE
                )
            }
        }
    }

    private fun restoreRecognizerBeepStreams() {
        mainHandler.removeCallbacks(safetyUnmuteRunnable)
        if (mutedBeepStreams.isEmpty()) return
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val copy = mutedBeepStreams.toList()
        mutedBeepStreams.clear()
        for (stream in copy) {
            runCatching {
                am.adjustStreamVolume(
                    stream,
                    AudioManager.ADJUST_UNMUTE,
                    AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE
                )
            }
        }
    }

    private fun stopRecognizerQuietly() {
        mainHandler.removeCallbacks(pendingWakeRunnable)
        pendingWakePhraseText = null
        isListeningRecognizerNow = false
        val rec = speechRecognizer
        speechRecognizer = null
        if (rec != null) {
            runCatching { rec.stopListening() }
            runCatching { rec.cancel() }
            runCatching { rec.destroy() }
        }
    }

    /**
     * Single-turn muted fallback recognizer used ONLY when device is completely offline or has no
     * Gemini API key, and ONLY AFTER silent AudioRecord detected voice activity. Returns straight
     * back to silent AudioRecord standby afterward (ZERO idle beep loop!).
     */
    private fun startSingleMutedRecognizerFallback() {
        if (isDestroyed || isPausedForOtherMic || isListeningRecognizerNow) return
        val canOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) }.getOrDefault(false)
        if (!SpeechRecognizer.isRecognitionAvailable(this) && !canOnDevice) {
            scheduleSilentRestart(1_800L)
            return
        }

        stopRecognizerQuietly()
        val offline = isDeviceCompletelyOffline()
        val recognizer = if (offline && canOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(this) }.getOrNull()
                ?: runCatching { SpeechRecognizer.createSpeechRecognizer(this) }.getOrNull()
        } else {
            runCatching { SpeechRecognizer.createSpeechRecognizer(this) }.getOrNull()
        }
        if (recognizer == null) {
            scheduleSilentRestart(1_000L)
            return
        }
        speechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListeningRecognizerNow = true
                mainHandler.postDelayed({ unmuteMusicStreamOnly() }, 240L)
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                isListeningRecognizerNow = false
                muteRecognizerBeepStreams()
            }

            override fun onError(error: Int) {
                isListeningRecognizerNow = false
                mainHandler.postDelayed({ restoreRecognizerBeepStreams() }, 320L)
                if (isDestroyed || isPausedForOtherMic) return
                val pending = pendingWakePhraseText
                if (!pending.isNullOrBlank()) {
                    mainHandler.removeCallbacks(pendingWakeRunnable)
                    pendingWakePhraseText = null
                    fireWakeNow(pending)
                    return
                }
                stopRecognizerQuietly()
                scheduleSilentRestart(450L)
            }

            override fun onResults(results: Bundle?) {
                isListeningRecognizerNow = false
                mainHandler.postDelayed({ restoreRecognizerBeepStreams() }, 320L)
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                if (!handleCandidates(matches, isFinalResult = true)) {
                    val pending = pendingWakePhraseText
                    if (!pending.isNullOrBlank()) {
                        mainHandler.removeCallbacks(pendingWakeRunnable)
                        pendingWakePhraseText = null
                        fireWakeNow(pending)
                    } else {
                        stopRecognizerQuietly()
                        scheduleSilentRestart(260L)
                    }
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partials = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                handleCandidates(partials, isFinalResult = false)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "bn-BD")
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 4)
            if (offline) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 650L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 480L)
        }

        muteRecognizerBeepStreams()
        val started = runCatching {
            recognizer.startListening(recognizerIntent)
            isListeningRecognizerNow = true
            true
        }.getOrDefault(false)

        if (!started) {
            isListeningRecognizerNow = false
            restoreRecognizerBeepStreams()
            stopRecognizerQuietly()
            scheduleSilentRestart(750L)
        }
    }

    private fun handleCandidates(candidates: List<String>, isFinalResult: Boolean): Boolean {
        if (isDestroyed || isPausedForOtherMic) return false
        val matchedText = candidates.firstOrNull { isWakePhraseMatch(it) } ?: return false

        if (isFinalResult) {
            mainHandler.removeCallbacks(pendingWakeRunnable)
            pendingWakePhraseText = null
            fireWakeNow(matchedText)
            return true
        }

        pendingWakePhraseText = matchedText
        mainHandler.removeCallbacks(pendingWakeRunnable)
        mainHandler.postDelayed(pendingWakeRunnable, if (isSlowNetwork()) 480L else 380L)
        return true
    }

    private fun fireWakeNow(matchedText: String) {
        if (isDestroyed || isPausedForOtherMic) return
        val now = System.currentTimeMillis()
        if (now - lastWakeTriggerAtMs < 1_800L) {
            return
        }
        lastWakeTriggerAtMs = now

        // Synchronously stop & release mic hardware BEFORE VoiceEngine / LiveSoul grabs it!
        pauseAllMicCaptureInternal("Waking JARVIS...", waitForHalRelease = true)

        val trailing = stripAllWakeVariants(matchedText)
        triggerScreenWakeAndLaunch(trailing)
    }

    private fun triggerScreenWakeAndLaunch(trailingCommand: String) {
        // 1. Acquire brief screen wake lock so locked/screen-off device lights up immediately
        runCatching {
            releaseWakeLockSafely()
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager
            @Suppress("DEPRECATION")
            val wl = pm?.newWakeLock(
                PowerManager.SCREEN_BRIGHT_WAKE_LOCK or PowerManager.ACQUIRE_CAUSES_WAKEUP,
                "MarkLVII:HeyJarvisWake"
            )
            wl?.setReferenceCounted(false)
            wl?.acquire(6_000L)
            wakeLock = wl
        }

        // 2. Notify JarvisViewModel IMMEDIATELY (executes even if backgrounded or screen-off!)
        WakeWordServiceBridge.emitWakeEvent(trailingCommand)

        // 3. Also attempt to bring MainActivity to foreground for visual HUD/cold-start launches
        runCatching {
            val launchIntent = Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_NEW_TASK or
                    Intent.FLAG_ACTIVITY_SINGLE_TOP or
                    Intent.FLAG_ACTIVITY_REORDER_TO_FRONT
                putExtra(EXTRA_WAKE_WORD_TRIGGERED, true)
                putExtra(EXTRA_WAKE_TRAILING_TEXT, trailingCommand)
            }
            startActivity(launchIntent)
        }

        mainHandler.postDelayed({ releaseWakeLockSafely() }, 6_200L)
    }

    private fun releaseWakeLockSafely() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    private fun isDeviceCompletelyOffline(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(net) ?: return true
        return !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private fun isSlowNetwork(): Boolean {
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(net) ?: return true
        val upKbps = caps.linkUpstreamBandwidthKbps
        val downKbps = caps.linkDownstreamBandwidthKbps
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        return if (isWifi) {
            (upKbps in 1..2_500) || (downKbps in 1..3_000)
        } else {
            upKbps <= 0 || upKbps < 5_000 || (downKbps in 1..5_000)
        }
    }

    private fun startAsMicrophoneForeground(): Boolean {
        val notification = buildNotification("Silent Wake Active • Say \"Hey Jarvis\" / \"হে জার্ভিস\"")
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(NOTIFICATION_ID, notification)
            }
            true
        } catch (_: Throwable) {
            false
        }
    }

    private fun ensureSilentChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val existing = nm.getNotificationChannel(CHANNEL_ID)
            if (existing == null) {
                val channel = NotificationChannel(
                    CHANNEL_ID,
                    "Jarvis Background Listener",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Silent background wake-word listener for Hey Jarvis"
                    setSound(null, null)
                    enableVibration(false)
                    enableLights(false)
                    setShowBadge(false)
                }
                nm.createNotificationChannel(channel)
            }
        }
    }

    private fun buildNotification(statusText: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, JarvisWakeWordService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this,
            102,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Mark-LVII Wake-Word Active")
            .setContentText(statusText)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPending)
            .addAction(0, "Stop", stopPending)
            .build()
    }

    private fun updateNotification(statusText: String) {
        runCatching {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            nm.notify(NOTIFICATION_ID, buildNotification(statusText))
        }
    }

    companion object {
        private const val CHANNEL_ID = "jarvis_wake_word_channel"
        private const val NOTIFICATION_ID = 7742

        @Volatile
        private var activeInstance: JarvisWakeWordService? = null

        @Volatile
        private var customWakePhraseLower: String = "hey jarvis"

        const val ACTION_START = "com.example.action.WAKE_WORD_START"
        const val ACTION_STOP = "com.example.action.WAKE_WORD_STOP"
        const val ACTION_PAUSE_MIC = "com.example.action.WAKE_WORD_PAUSE_MIC"
        const val ACTION_RESUME_MIC = "com.example.action.WAKE_WORD_RESUME_MIC"

        const val EXTRA_START_PAUSED = "extra_start_paused"
        const val EXTRA_WAKE_WORD_TRIGGERED = "extra_wake_word_triggered"
        const val EXTRA_WAKE_TRAILING_TEXT = "extra_wake_trailing_text"

        private val WAKE_PHRASES = listOf(
            "hey jarvis",
            "hay jarvis",
            "hello jarvis",
            "hi jarvis",
            "ok jarvis",
            "okay jarvis",
            "jarvis",
            "jarvish",
            "jarbis",
            "jarpis",
            "jarves",
            "jarvez",
            "charvis",
            "zarvis",
            "garvis",
            "হে জার্ভিস",
            "হে জারভিস",
            "হে জারবিস",
            "হে জারপিস",
            "হে জার্জিস",
            "হে সার্ভিস",
            "হে যার বীজ",
            "হে যার বিজ",
            "হে যারভিস",
            "হেই জার্ভিস",
            "হেই জারভিস",
            "হেই জারবিস",
            "হ্যালো জার্ভিস",
            "হ্যালো জারভিস",
            "হ্যালো জারবিস",
            "হাই জার্ভিস",
            "হাই জারভিস",
            "হাই জারবিস",
            "ওহে জার্ভিস",
            "ওহে জারভিস",
            "জার্ভিস",
            "জারভিস",
            "জারবিস",
            "জারপিস",
            "জার্জিস",
            "জার্ভিশ",
            "জারভিশ",
            "যার বীজ",
            "যার বিজ",
            "যারভিস",
            "জার্বেস",
            "জারভেস",
            "জার্ভেস"
        )

        fun setCustomWakeWord(phrase: String) {
            val cleaned = phrase.trim().lowercase(Locale.getDefault())
            if (cleaned.length >= 3) {
                customWakePhraseLower = cleaned
            }
        }

        fun isWakePhraseMatch(raw: String): Boolean {
            val lower = raw.trim().lowercase(Locale.getDefault())
            if (lower.isBlank()) return false
            val custom = customWakePhraseLower
            if (custom.length >= 3 && lower.contains(custom)) return true
            return WAKE_PHRASES.any { lower.contains(it) }
        }

        fun stripAllWakeVariants(raw: String): String {
            val custom = customWakePhraseLower
            val withoutCustom = if (custom.length >= 3) {
                raw.replace(Regex(Regex.escape(custom), RegexOption.IGNORE_CASE), "")
            } else raw
            return HoloCanvasEngine.stripWakePhrase(withoutCustom)
        }

        fun hasRecordAudioPermission(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        }

        /**
         * Synchronously stops AudioRecord / SpeechRecognizer BEFORE Live Soul or VoiceEngine
         * acquires the microphone, guaranteeing ZERO microphone HAL collision.
         */
        fun releaseMicrophoneSync(context: Context): Boolean {
            val svc = activeInstance
            if (svc != null) {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    return svc.pauseAllMicCaptureInternal(
                        statusText = "JARVIS Active • Wake Standby",
                        waitForHalRelease = true
                    )
                }
                val latch = CountDownLatch(1)
                var released = false
                Handler(Looper.getMainLooper()).post {
                    released = runCatching {
                        svc.pauseAllMicCaptureInternal(
                            statusText = "JARVIS Active • Wake Standby",
                            waitForHalRelease = true
                        )
                    }.getOrDefault(false)
                    latch.countDown()
                }
                runCatching { latch.await(500L, TimeUnit.MILLISECONDS) }
                return released
            }
            pauseMic(context)
            return false
        }

        fun start(context: Context, startPaused: Boolean = false) {
            if (!hasRecordAudioPermission(context)) return
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_START_PAUSED, startPaused)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun stop(context: Context) {
            activeInstance?.let { svc ->
                Handler(Looper.getMainLooper()).post {
                    runCatching { svc.stopEverythingAndSelf() }
                }
                return
            }
            if (!WakeWordServiceBridge.isServiceRunning.value) {
                runCatching { context.stopService(Intent(context, JarvisWakeWordService::class.java)) }
                return
            }
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }

        fun pauseMic(context: Context) {
            activeInstance?.let { svc ->
                Handler(Looper.getMainLooper()).post {
                    runCatching { svc.pauseAllMicCaptureInternal("JARVIS Active • Wake Standby") }
                }
                return
            }
            if (!WakeWordServiceBridge.isServiceRunning.value) return
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = ACTION_PAUSE_MIC
            }
            runCatching { context.startService(intent) }
        }

        fun resumeMic(context: Context) {
            if (!hasRecordAudioPermission(context)) return
            activeInstance?.let { svc ->
                Handler(Looper.getMainLooper()).post {
                    runCatching { svc.resumeSilentWakeInternal() }
                }
                return
            }
            if (!WakeWordServiceBridge.isServiceRunning.value) return
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = ACTION_RESUME_MIC
                putExtra(EXTRA_START_PAUSED, false)
            }
            runCatching {
                context.startService(intent)
            }
        }
    }
}
