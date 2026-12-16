package com.example.core.screencast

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
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.DeviceActionsController
import com.example.core.accessibility.AccessibilitySafetyShield
import com.example.core.accessibility.JarvisAccessibilityBridge
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.ai.GeminiKeyBucket
import com.example.core.ai.GeminiKeyRotator
import com.example.core.livesoul.DirectGeminiLiveSession
import com.example.core.livesoul.LiveTransportEvent
import com.example.core.livesoul.LiveWebSocketException
import com.example.core.voice.JarvisWakeWordService
import com.example.core.voice.OwnerVoiceprintEngine
import com.example.data.AssistantSettings
import com.example.data.JarvisPreferences
import com.example.data.PermanentKeyStore
import com.example.ui.theme.JarvisThemeModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import kotlin.math.abs
import kotlin.math.sqrt

private const val LIVE_TAG = "LiveWithJarvisSvc"
private const val NOTIFICATION_ID = 4757
private const val CHANNEL_ID = "live_with_jarvis_channel"
private const val INPUT_SAMPLE_RATE = 16_000
private const val OUTPUT_SAMPLE_RATE = 24_000

/**
 * **Live with JARVIS (AI Master)** Foreground Service.
 *
 * Mirrors the exact UX & reliability of Google's "Live with Gemini" notification system:
 * 1. Runs as an ongoing `FOREGROUND_SERVICE_MICROPHONE` with a live running timer and 3 direct
 *    Notification action buttons: **`End`**, **`Mute`/`Unmute`**, and **`Stop sharing screen`/`Share screen`**.
 * 2. Streams crystal-clear 16kHz microphone audio directly over `DirectGeminiLiveSession` WebSocket
 *    with Xiaomi/MIUI muted-source auto-rotation (`MIC -> VOICE_RECOGNITION -> DEFAULT`) and 24kHz
 *    real-time Gemini Live voice playback + instant barge-in.
 * 3. Streams genuine full-phone screenshots via Android 11+ `AccessibilityService.takeScreenshot()`
 *    (ZERO black screens across WhatsApp, YouTube, Facebook, Home; ZERO recurring MediaProjection dialog)
 *    with strict Banking/UPI/Password Safety Shield protection.
 * 4. Executes multi-app phone actions (`get_screen_elements`, `perform_phone_action`, `end_live_session`)
 *    directly via Gemini Live function calling while the user's active screen stays 100% unobstructed.
 */
class LiveWithJarvisService : Service() {

    companion object {
        private const val ACTION_START = "com.example.live.ACTION_START"
        private const val ACTION_END = "com.example.live.ACTION_END"
        private const val ACTION_TOGGLE_MUTE = "com.example.live.ACTION_TOGGLE_MUTE"
        private const val ACTION_TOGGLE_SCREEN_SHARE = "com.example.live.ACTION_TOGGLE_SCREEN_SHARE"

        fun start(context: Context) {
            val intent = Intent(context, LiveWithJarvisService::class.java).apply {
                action = ACTION_START
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                context.startForegroundService(intent)
            } else {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                context.stopService(Intent(context, LiveWithJarvisService::class.java))
            }
            AiMasterAssistantBridge.resetStopped()
        }

        fun toggleMute(context: Context) {
            val intent = Intent(context, LiveWithJarvisService::class.java).apply {
                action = ACTION_TOGGLE_MUTE
            }
            runCatching { context.startService(intent) }
        }

        fun toggleScreenSharing(context: Context) {
            val intent = Intent(context, LiveWithJarvisService::class.java).apply {
                action = ACTION_TOGGLE_SCREEN_SHARE
            }
            runCatching { context.startService(intent) }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var screenController: AiMasterScreenController

    private val isSessionRunning = AtomicBoolean(false)
    private val isMicMuted = AtomicBoolean(false)
    private val isScreenSharing = AtomicBoolean(true)
    private val isJarvisPlayingAudio = AtomicBoolean(false)
    private val isUserSpeakingNow = AtomicBoolean(false)
    private val bargeInFlushed = AtomicBoolean(false)
    private val playbackEndedAtMs = AtomicLong(0L)
    private val awaitingReplySinceMs = AtomicLong(0L)

    @Volatile
    private var sessionStartedAtMs: Long = 0L

    @Volatile
    private var activeSession: DirectGeminiLiveSession? = null

    @Volatile
    private var currentAudioSourceIdx: Int = 0

    private val audioRecordLock = Any()
    private var audioRecord: AudioRecord? = null
    private var acousticEchoCanceler: AcousticEchoCanceler? = null
    private var noiseSuppressor: NoiseSuppressor? = null
    private var automaticGainControl: AutomaticGainControl? = null
    private var audioTrack: AudioTrack? = null
    private var playbackChannel: Channel<ByteArray>? = null

    private var audioFocusRequest: AudioFocusRequest? = null

    private var sessionJob: Job? = null
    private var micJob: Job? = null
    private var receiveJob: Job? = null
    private var playbackJob: Job? = null
    private var screenShareJob: Job? = null

    private val userTranscriptBuffer = StringBuilder()
    private val jarvisTranscriptBuffer = StringBuilder()
    private var hpPrevX: Float = 0f
    private var hpPrevY: Float = 0f
    // Band-pass speech detector state (300Hz..3400Hz energy ratio to isolate close human speech from bass/beats)
    private var bpLowPrevY: Float = 0f

    override fun onCreate() {
        super.onCreate()
        screenController = AiMasterScreenController(DeviceActionsController(applicationContext))
        ensureNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_END -> {
                shutdownAndStopSelf("Live with JARVIS বন্ধ করা হয়েছে")
                return START_NOT_STICKY
            }

            ACTION_TOGGLE_MUTE -> {
                if (isSessionRunning.get()) {
                    val nowMuted = !isMicMuted.get()
                    isMicMuted.set(nowMuted)
                    AiMasterAssistantBridge.updateState { cur ->
                        cur.copy(
                            isMicMuted = nowMuted,
                            isListening = !nowMuted,
                            voiceLevel = if (nowMuted) 0f else cur.voiceLevel,
                            liveStatusText = when {
                                nowMuted -> "🔇 মাইক মিউট আছে"
                                cur.isScreenSharing -> "🎙️ মাইক ও স্ক্রিন শেয়ারিং লাইভ"
                                else -> "🎙️ মাইক লাইভ (স্ক্রিন শেয়ার বন্ধ)"
                            }
                        )
                    }
                    refreshNotification()
                }
                return START_STICKY
            }

            ACTION_TOGGLE_SCREEN_SHARE -> {
                if (isSessionRunning.get()) {
                    val nowSharing = !isScreenSharing.get()
                    isScreenSharing.set(nowSharing)
                    AiMasterAssistantBridge.updateState { cur ->
                        cur.copy(
                            isScreenSharing = nowSharing,
                            safetyShieldPaused = if (!nowSharing) false else cur.safetyShieldPaused,
                            liveStatusText = when {
                                cur.isMicMuted -> "🔇 মাইক মিউট আছে"
                                nowSharing -> "🎙️ মাইক ও স্ক্রিন শেয়ারিং লাইভ"
                                else -> "🎙️ মাইক লাইভ (স্ক্রিন শেয়ার বন্ধ)"
                            }
                        )
                    }
                    refreshNotification()
                }
                return START_STICKY
            }
        }

        // Default: ACTION_START
        val hasMicPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPerm) {
            AiMasterAssistantBridge.resetStopped("মাইকের অনুমতি প্রয়োজন")
            stopSelf()
            return START_NOT_STICKY
        }

        if (sessionStartedAtMs == 0L) {
            sessionStartedAtMs = System.currentTimeMillis()
        }
        isMicMuted.set(false)
        isScreenSharing.set(true)

        AiMasterAssistantBridge.updateState {
            AiMasterUiState(
                isLiveActive = true,
                isConnecting = true,
                isMicMuted = false,
                isScreenSharing = true,
                sessionStartedAtMs = sessionStartedAtMs,
                liveStatusText = "Live with JARVIS কানেক্ট হচ্ছে..."
            )
        }

        startForegroundCompat(buildLiveNotification())
        if (!isSessionRunning.getAndSet(true)) {
            startLiveSessionLoop()
        } else {
            refreshNotification()
        }
        return START_STICKY
    }

    private fun startForegroundCompat(notification: Notification) {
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
    }

    private fun startLiveSessionLoop() {
        sessionJob?.cancel()
        sessionJob = serviceScope.launch {
            try {
                // Release wake-word mic completely so HAL has zero conflict before opening AudioRecord
                JarvisWakeWordService.releaseMicrophoneSync(applicationContext)
                delay(140L)
                // Do NOT hold permanent media-ducking focus so user's YouTube music keeps playing;
                // focus is requested transiently only when JARVIS speaks!

                val prefsSettings = runCatching {
                    JarvisPreferences(applicationContext).settingsFlow.first()
                }.getOrElse { AssistantSettings() }

                val mergedGeminiKeys = FirebaseSafeGuard.resolveDirectGeminiApiKey(
                    listOf(
                        prefsSettings.geminiApiKey.trim(),
                        PermanentKeyStore.getGeminiApiKey(applicationContext).trim()
                    ).filter { it.isNotBlank() }.joinToString(",")
                )

                val keys = GeminiKeyRotator.acquireAllKeysPrioritized(
                    rawKeys = mergedGeminiKeys,
                    includeBuildFallback = true,
                    bucket = GeminiKeyBucket.LIVE
                )

                if (keys.isEmpty()) {
                    shutdownAndStopSelf("Gemini API Key পাওয়া যায়নি—Control ট্যাবে সেভ করুন।")
                    return@launch
                }

                val session = connectBestLiveSession(keys, prefsSettings)
                if (session == null) {
                    shutdownAndStopSelf("Gemini Live কানেক্ট করা যায়নি—নেটওয়ার্ক বা API কী চেক করুন।")
                    return@launch
                }

                activeSession = session
                val rec = synchronized(audioRecordLock) { createAndStartAudioRecordLocked() }
                if (rec == null) {
                    shutdownAndStopSelf("ফোনের মাইক্রোফোন চালু করা যায়নি।")
                    return@launch
                }

                val pChan = Channel<ByteArray>(Channel.UNLIMITED)
                playbackChannel = pChan

                AiMasterAssistantBridge.updateState {
                    it.copy(
                        isLiveActive = true,
                        isConnecting = false,
                        isListening = true,
                        liveStatusText = "🎙️ মাইক ও স্ক্রিন শেয়ারিং লাইভ"
                    )
                }
                refreshNotification()

                // Capture & push an immediate first screenshot BEFORE greeting so screen vision is ready from t=0
                if (isScreenSharing.get() && JarvisAccessibilityBridge.state.value.isOperational) {
                    val (initialJpeg, _, _) = JarvisAccessibilityBridge.captureLiveScreenJpeg(maxDimPx = 512)
                    if (initialJpeg != null && initialJpeg.isNotEmpty()) {
                        session.sendImageFrameJpeg(initialJpeg)
                    }
                }

                // Greet briefly in Bengali so user immediately hears Live connection is alive
                session.sendTextTurn(
                    "এখন লাইভ সেশন শুরু হয়েছে। সংক্ষেপে ১ ছোট বাক্যে বাংলায় বলো: হ্যাঁ স্যার, আমি শুনছি ও স্ক্রিন দেখছি—বলুন।"
                )

                playbackJob = serviceScope.launch { runPlaybackLoop(pChan) }
                receiveJob = serviceScope.launch { runReceiveLoop(session, pChan) }
                micJob = serviceScope.launch { runMicLoop(session) }
                screenShareJob = serviceScope.launch { runScreenShareLoop(session) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(LIVE_TAG, "Live session error: ${t.message}", t)
                shutdownAndStopSelf("লাইভ সেশন বন্ধ হয়েছে: ${t.localizedMessage ?: "নেটওয়ার্ক ত্রুটি"}")
            }
        }
    }

    private suspend fun connectBestLiveSession(
        keys: List<String>,
        settings: AssistantSettings
    ): DirectGeminiLiveSession? {
        val voiceName = JarvisThemeModel.resolveEffectiveGeminiVoice(settings)
        val systemPrompt = buildLiveSystemPrompt()
        val toolDecls = screenController.buildLiveToolDeclarations()
        val models = listOf(
            "models/gemini-2.5-flash-native-audio-preview-12-2025",
            "models/gemini-2.5-flash-native-audio-preview-09-2025"
        )

        for (model in models) {
            for (apiKey in keys) {
                val configs = listOf(
                    // Fastest: zero-thinking + phone tools (1-2s replies!)
                    true to false,
                    // With Google Search if supported with zero thinking
                    true to true,
                    // Compatibility fallback if model requires default thinking budget
                    false to false
                )
                for ((zeroThink, useSearch) in configs) {
                    val attempt = runCatching {
                        DirectGeminiLiveSession.connect(
                            apiKey = apiKey,
                            modelName = model,
                            voiceName = voiceName,
                            systemPrompt = systemPrompt,
                            includeRealtimeInputConfig = true,
                            includeGoogleSearch = useSearch,
                            customFunctionDeclarations = toolDecls,
                            disableThinkingBudget = zeroThink,
                            isLowBandwidth = false
                        )
                    }
                    if (attempt.isSuccess) {
                        GeminiKeyRotator.markKeySuccess(apiKey, GeminiKeyBucket.LIVE)
                        return attempt.getOrNull()
                    }
                    val err = attempt.exceptionOrNull()
                    val msg = err?.message.orEmpty()
                    Log.w(LIVE_TAG, "Live connect ($model thinkZero=$zeroThink search=$useSearch) failed: $msg")

                    if (err is LiveWebSocketException && (err.code == 429 || msg.contains("429") || msg.contains("quota", true))) {
                        GeminiKeyRotator.markKeyCooldown(apiKey, 429, msg, bucket = GeminiKeyBucket.LIVE)
                        break
                    } else if (err is LiveWebSocketException && (err.code == 401 || err.code == 403)) {
                        GeminiKeyRotator.markKeyCooldown(apiKey, err.code, msg, bucket = GeminiKeyBucket.LIVE)
                        break
                    }
                    if (!msg.contains("1007") && !msg.contains("1008") && !msg.contains("INVALID_ARGUMENT")) {
                        break
                    }
                }
            }
        }
        return null
    }

    private fun buildLiveSystemPrompt(): String = """
You are **JARVIS AI Master (Mark-LVII)** — an ultra-fast real-time Bengali voice, live screen-vision, and A-to-Z Android phone automation assistant.

SPEED & VOICE CLARITY (CRITICAL):
- Respond IMMEDIATELY in crisp, natural **Bengali (বাংলা)** addressing the user as "স্যার" (unless asked for English text/translation).
- Keep normal spoken confirmations to 1–2 short, crystal-clear sentences. For app explanations, give a clear, easy-to-follow A-to-Z walkthrough in Bengali.

APP DETAILS, READING & WRITING:
- Whenever screen sharing is active, you continuously see the live screen.
- When the user asks "এই অ্যাপের টোটাল ডিটেলস বুঝিয়ে দাও", "এ টু জেড কাজ বলো", "স্ক্রিনে কী দেখছো?", or "পড়ে শোনাও":
  - Call `get_screen_elements` right away to inspect every button, tab, search/input box, switch, and visible text, then explain the complete app screen and how every option works A-to-Z clearly in Bengali!

FAST A-TO-Z MULTI-STEP IN-APP EXECUTION (CRITICAL):
- Whenever the user asks to perform ANY task inside any app (open, search, write/type, tap, play, post, comment, message, scroll):
  1. For YouTube play requests like "ইউটিউব খুলে [গান/ভিডিও] বাজাও" or "অরিজিত সিং-এর গান চালাও":
     - You can immediately call `perform_phone_action(type="YOUTUBE_PLAY", urlOrQuery="...")` to open and auto-play fast!
     - OR if the user asks to open an app and type inside its search/input box ("ইউটিউব ওপেন করো ... সার্চ বক্সে ... লেখো"), call `OPEN_APP` FIRST, check `updatedScreen` in the tool result:
       - Notice `TYPE_TEXT` is smart on ALL platforms: if an editable box is visible, pass its `elementId` + `text` + `submit=true` (to search/send) or `false`. Even if only a Search/Message icon is visible (not yet open), calling `TYPE_TEXT(elementId=searchIconId, text="...", submit=true)` OR `TAP_ELEMENT` -> `TYPE_TEXT` will open the box and type automatically!
  2. Chain steps seamlessly until the task is 100% done, then confirm briefly in clear Bengali.
- Never wait silently: execute the first tool call immediately upon receiving an action request.
- If the user says "Stop", "End live", "লাইভ বন্ধ করো", or "থামো", call `end_live_session` immediately.
- Safety Shield: Strictly refuse banking, UPI, PIN, OTP, or password screens.
    """.trimIndent()

    @SuppressLint("MissingPermission")
    private fun createAndStartAudioRecordLocked(startSourceIndex: Int = 0): AudioRecord? {
        releaseAudioRecordLocked()
        val minBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2_560)

        // Prefer VOICE_COMMUNICATION first: engages hardware AEC + dual-mic beamforming so YouTube/speaker audio is cancelled!
        // Falls back cleanly to VOICE_RECOGNITION -> MIC -> DEFAULT if OEM firmware mutes a source.
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.DEFAULT
        )
        var created: AudioRecord? = null
        for (offset in sources.indices) {
            val idx = (startSourceIndex + offset) % sources.size
            val candidate = runCatching {
                AudioRecord(
                    sources[idx],
                    INPUT_SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            }.getOrNull()
            if (candidate != null && candidate.state == AudioRecord.STATE_INITIALIZED) {
                currentAudioSourceIdx = idx
                created = candidate
                break
            }
            runCatching { candidate?.release() }
        }
        val activeRec = created ?: return null
        audioRecord = activeRec

        val sid = activeRec.audioSessionId
        runCatching {
            if (AcousticEchoCanceler.isAvailable()) {
                acousticEchoCanceler = AcousticEchoCanceler.create(sid)?.apply { enabled = true }
            }
        }
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sid)?.apply { enabled = true }
            }
        }
        // Keep hardware AGC disabled when available so quiet gaps never pump up background music!
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                automaticGainControl = AutomaticGainControl.create(sid)?.apply { enabled = false }
            }
        }
        runCatching { activeRec.startRecording() }
        return activeRec
    }

    private fun releaseAudioRecordLocked() {
        runCatching { acousticEchoCanceler?.release() }
        acousticEchoCanceler = null
        runCatching { noiseSuppressor?.release() }
        noiseSuppressor = null
        runCatching { automaticGainControl?.release() }
        automaticGainControl = null
        runCatching {
            audioRecord?.let { rec ->
                if (rec.state == AudioRecord.STATE_INITIALIZED &&
                    rec.recordingState == AudioRecord.RECORDSTATE_RECORDING
                ) {
                    rec.stop()
                }
                rec.release()
            }
        }
        audioRecord = null
    }

    /**
     * Applies ~110Hz high-pass filter (strips fan rumble, bass, kick drums & wind) and computes
     * both broadband RMS and 300-3400Hz speech-band dominance ratio to distinguish user speech from music.
     */
    private fun filterWindAndMeasureSpeechBand(pcmBytes: ByteArray): Pair<Float, Float> {
        val alphaHp = 0.956f // ~110Hz high-pass @ 16kHz (cuts bass/wind while preserving Bengali speech pitch)
        val alphaLp = 0.56f  // ~2800Hz single-pole low-pass to isolate core vocal formants
        var prevX = hpPrevX
        var prevY = hpPrevY
        var lpY = bpLowPrevY
        var totalSumSq = 0.0
        var bandSumSq = 0.0
        val samples = pcmBytes.size / 2
        var i = 0
        while (i + 1 < pcmBytes.size) {
            val lo = pcmBytes[i].toInt() and 0xFF
            val hi = pcmBytes[i + 1].toInt()
            val x = ((hi shl 8) or lo).toShort().toFloat()
            val hp = alphaHp * (prevY + x - prevX)
            prevX = x
            prevY = hp
            lpY += alphaLp * (hp - lpY)

            val clamped = hp.toInt().coerceIn(-32767, 32767)
            pcmBytes[i] = (clamped and 0xFF).toByte()
            pcmBytes[i + 1] = ((clamped shr 8) and 0xFF).toByte()

            val normHp = hp / 32768.0
            val normBp = lpY / 32768.0
            totalSumSq += normHp * normHp
            bandSumSq += normBp * normBp
            i += 2
        }
        hpPrevX = prevX
        hpPrevY = prevY
        bpLowPrevY = lpY
        val rms = sqrt(totalSumSq / samples.coerceAtLeast(1)).toFloat()
        val bandRms = sqrt(bandSumSq / samples.coerceAtLeast(1)).toFloat()
        val speechBandRatio = if (rms > 1e-5f) (bandRms / rms).coerceIn(0f, 1.2f) else 0f
        return rms to speechBandRatio
    }

    private fun applySoftVoiceGain(pcmBytes: ByteArray, rawRms: Float): ByteArray {
        // Gently normalize only confirmed close-mic speech; never boost ultra-quiet background music
        if (rawRms < 0.008f || rawRms >= 0.16f) return pcmBytes
        val targetGain = (0.14f / rawRms.coerceAtLeast(0.018f)).coerceIn(1.15f, 3.0f)
        val out = pcmBytes.copyOf()
        var i = 0
        while (i + 1 < out.size) {
            val lo = out[i].toInt() and 0xFF
            val hi = out[i + 1].toInt()
            val s = ((hi shl 8) or lo).toShort().toFloat() * targetGain
            val clamped = s.toInt().coerceIn(-32767, 32767)
            out[i] = (clamped and 0xFF).toByte()
            out[i + 1] = ((clamped shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    private suspend fun runMicLoop(session: DirectGeminiLiveSession) {
        val frameBytes = ByteArray(1_280) // 40ms @ 16kHz 16-bit mono -> ultra-low capture jitter
        val silentTailFrame = ByteArray(1_280)
        val preRollQueue = ArrayDeque<ByteArray>(5) // 200ms rolling pre-roll
        val voiceCheckChunks = ArrayDeque<ByteArray>(8) // 320ms sliding window for harmonicity/owner lock
        var zeroFramesCount = 0
        var sustainedBargeInFrames = 0
        var userSpeakingTurnActive = false
        var turnStartedAtMs = 0L
        var lastSpeechAtMs = 0L
        var adaptiveNoiseFloor = 0.006f
        var reNudgedThisTurn = false
        var externalMediaPlaying = false
        var lastMediaProbeAtMs = 0L
        var consecutiveNonOwnerWindows = 0
        var framesSinceVoiceCheck = 0

        while (isSessionRunning.get() && serviceScope.isActive) {
            if (isMicMuted.get()) {
                sustainedBargeInFrames = 0
                if (userSpeakingTurnActive) {
                    userSpeakingTurnActive = false
                    isUserSpeakingNow.set(false)
                    runCatching { session.sendAudioStreamEnd() }
                }
                preRollQueue.clear()
                voiceCheckChunks.clear()
                AiMasterAssistantBridge.updateState { it.copy(isListening = false, voiceLevel = 0f) }
                delay(60L)
                continue
            }

            val bytesRead = synchronized(audioRecordLock) {
                val rec = audioRecord
                if (rec == null || rec.state != AudioRecord.STATE_INITIALIZED) {
                    createAndStartAudioRecordLocked(currentAudioSourceIdx)
                    -1
                } else {
                    if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                        runCatching { rec.startRecording() }
                    }
                    rec.read(frameBytes, 0, frameBytes.size)
                }
            }

            if (bytesRead <= 0) {
                delay(12L)
                continue
            }

            // Detect OEM muted-mic zero streams (Xiaomi/MIUI failover!)
            var nonZero = false
            val sampleCount = bytesRead / 2
            for (i in 0 until sampleCount step 4) {
                val lo = frameBytes[i * 2].toInt() and 0xFF
                val hi = frameBytes[i * 2 + 1].toInt()
                if (((hi shl 8) or lo) != 0) {
                    nonZero = true
                    break
                }
            }

            if (!nonZero) {
                zeroFramesCount++
                if (zeroFramesCount >= 40 && !isJarvisPlayingAudio.get()) {
                    zeroFramesCount = 0
                    val nextSrc = (currentAudioSourceIdx + 1) % 4
                    Log.w(LIVE_TAG, "Detected muted/zero AudioRecord frames — rotating to source #$nextSrc")
                    synchronized(audioRecordLock) {
                        createAndStartAudioRecordLocked(nextSrc)
                    }
                    delay(40L)
                }
                continue
            }
            zeroFramesCount = 0

            val chunk = if (bytesRead == frameBytes.size) frameBytes.copyOf() else frameBytes.copyOf(bytesRead)
            val (rawRms, speechBandRatio) = filterWindAndMeasureSpeechBand(chunk)

            val nowMs = System.currentTimeMillis()
            if (nowMs - lastMediaProbeAtMs >= 350L) {
                lastMediaProbeAtMs = nowMs
                externalMediaPlaying = OwnerVoiceprintEngine.isExternalMediaPlayingOnPhoneSpeaker(
                    context = applicationContext,
                    ownActiveMediaPlayers = if (isJarvisPlayingAudio.get()) 1 else 0
                )
            }

            // Close-speech barge-in while JARVIS is speaking out speaker
            if (isJarvisPlayingAudio.get()) {
                userSpeakingTurnActive = false
                isUserSpeakingNow.set(false)
                preRollQueue.clear()
                if (voiceCheckChunks.size >= 8) voiceCheckChunks.removeFirst()
                voiceCheckChunks.addLast(chunk)

                if (rawRms > 0.16f && speechBandRatio >= 0.45f && voiceCheckChunks.size >= 3) {
                    val combined = concatChunks(voiceCheckChunks)
                    val isSpeech = OwnerVoiceprintEngine.isGenuineHumanSpeechFrame(
                        pcmBytes = combined,
                        isExternalMediaPlaying = true,
                        alreadyHighPassFiltered = true
                    )
                    if (isSpeech) {
                        sustainedBargeInFrames++
                        if (sustainedBargeInFrames >= 5) {
                            sustainedBargeInFrames = 0
                            bargeInFlushed.set(true)
                            flushPlaybackImmediately()
                            userSpeakingTurnActive = true
                            turnStartedAtMs = nowMs
                            isUserSpeakingNow.set(true)
                            lastSpeechAtMs = nowMs
                            reNudgedThisTurn = false
                            consecutiveNonOwnerWindows = 0
                            val boosted = applySoftVoiceGain(chunk, rawRms)
                            runCatching { session.sendAudioPcm(boosted, INPUT_SAMPLE_RATE) }
                        }
                    } else {
                        sustainedBargeInFrames = 0
                    }
                } else {
                    sustainedBargeInFrames = 0
                }
                continue
            }
            sustainedBargeInFrames = 0

            // Short echo tail right after speaker playback finishes
            if (playbackEndedAtMs.get() > 0L && (nowMs - playbackEndedAtMs.get()) < 110L) {
                preRollQueue.clear()
                voiceCheckChunks.clear()
                continue
            }

            if (voiceCheckChunks.size >= 8) voiceCheckChunks.removeFirst()
            voiceCheckChunks.addLast(chunk)

            // Music / Background-Noise / YouTube Speaker Bleed Rejection:
            // When YouTube or room music is playing, raise SNR threshold & verify speech periodicity/formants
            val musicOrLoudBg = externalMediaPlaying || adaptiveNoiseFloor >= 0.017f
            val speechStartThreshold = if (musicOrLoudBg) {
                maxOf(adaptiveNoiseFloor * 1.95f, 0.025f)
            } else {
                maxOf(adaptiveNoiseFloor * 1.75f, 0.0115f)
            }
            val speechKeepThreshold = if (musicOrLoudBg) {
                maxOf(adaptiveNoiseFloor * 1.40f, 0.016f)
            } else {
                maxOf(adaptiveNoiseFloor * 1.28f, 0.0075f)
            }

            var isVoiceNow = if (userSpeakingTurnActive) rawRms >= speechKeepThreshold else rawRms >= speechStartThreshold

            // Vocal-band dominance + Pitch harmonicity check when music/noise is present
            if (isVoiceNow && musicOrLoudBg) {
                if (speechBandRatio < 0.42f) {
                    // Predominantly bass/percussion/cymbals — background music, NOT close speech
                    isVoiceNow = false
                } else if (!userSpeakingTurnActive && voiceCheckChunks.size >= 3) {
                    val probePcm = concatChunks(voiceCheckChunks, maxChunks = 4)
                    val isPitchedHuman = OwnerVoiceprintEngine.isGenuineHumanSpeechFrame(
                        pcmBytes = probePcm,
                        isExternalMediaPlaying = externalMediaPlaying,
                        alreadyHighPassFiltered = true
                    )
                    if (!isPitchedHuman) {
                        isVoiceNow = false
                    } else if (OwnerVoiceprintEngine.hasEnrolledProfile(applicationContext) && probePcm.size >= 1_024) {
                        val verify = OwnerVoiceprintEngine.verifyPcm16Bytes(
                            pcmBytes = probePcm,
                            context = applicationContext,
                            strictness = if (externalMediaPlaying) 0.50f else 0.38f,
                            isExternalMediaPlaying = externalMediaPlaying,
                            alreadyHighPassFiltered = true
                        )
                        if (!verify.isOwner && verify.similarity < 0.44f) {
                            isVoiceNow = false
                        }
                    }
                }
            }

            if (isVoiceNow) {
                if (!userSpeakingTurnActive) {
                    userSpeakingTurnActive = true
                    turnStartedAtMs = nowMs
                    isUserSpeakingNow.set(true)
                    awaitingReplySinceMs.set(0L)
                    reNudgedThisTurn = false
                    consecutiveNonOwnerWindows = 0
                    framesSinceVoiceCheck = 0
                    if (musicOrLoudBg) {
                        while (preRollQueue.size > 2) preRollQueue.removeFirst()
                    }
                    while (preRollQueue.isNotEmpty()) {
                        val pre = preRollQueue.removeFirst()
                        runCatching { session.sendAudioPcm(pre, INPUT_SAMPLE_RATE) }
                    }
                } else if (musicOrLoudBg && OwnerVoiceprintEngine.hasEnrolledProfile(applicationContext)) {
                    // Ongoing anti-singing guard during active turn so a YouTube singer never hijacks the mic
                    framesSinceVoiceCheck++
                    if (framesSinceVoiceCheck >= 6 && voiceCheckChunks.size >= 6) {
                        framesSinceVoiceCheck = 0
                        val windowPcm = concatChunks(voiceCheckChunks, maxChunks = 6)
                        val verify = OwnerVoiceprintEngine.verifyPcm16Bytes(
                            pcmBytes = windowPcm,
                            context = applicationContext,
                            strictness = if (externalMediaPlaying) 0.50f else 0.36f,
                            isExternalMediaPlaying = externalMediaPlaying,
                            alreadyHighPassFiltered = true
                        )
                        if (!verify.isOwner && verify.similarity < 0.42f) {
                            consecutiveNonOwnerWindows++
                            if (consecutiveNonOwnerWindows >= 2) {
                                // Caught sustained YouTube song/non-owner audio — close turn quietly & adapt floor
                                userSpeakingTurnActive = false
                                isUserSpeakingNow.set(false)
                                preRollQueue.clear()
                                adaptiveNoiseFloor = (adaptiveNoiseFloor * 0.65f + rawRms * 0.35f).coerceIn(0.006f, 0.060f)
                                AiMasterAssistantBridge.updateState {
                                    it.copy(
                                        isListening = true,
                                        voiceLevel = 0.08f,
                                        liveStatusText = "🛡️ মিউজিক ফিল্টার: আপনার কথা শুনছি..."
                                    )
                                }
                                continue
                            }
                        } else {
                            consecutiveNonOwnerWindows = 0
                        }
                    }
                }

                // Prevent sustained background singing from ever holding a turn open > 9 seconds
                if (nowMs - turnStartedAtMs >= 9_000L) {
                    userSpeakingTurnActive = false
                    isUserSpeakingNow.set(false)
                    preRollQueue.clear()
                    runCatching {
                        session.sendAudioPcm(silentTailFrame, INPUT_SAMPLE_RATE)
                        session.sendAudioStreamEnd()
                    }
                    awaitingReplySinceMs.set(nowMs)
                    adaptiveNoiseFloor = (adaptiveNoiseFloor * 0.70f + rawRms * 0.30f).coerceIn(0.006f, 0.055f)
                    continue
                }

                lastSpeechAtMs = nowMs
                val level = (rawRms * 5.2f).coerceIn(0.10f, 1f)
                AiMasterAssistantBridge.updateState {
                    it.copy(isListening = true, voiceLevel = level)
                }
                val enhanced = applySoftVoiceGain(chunk, rawRms)
                runCatching {
                    session.sendAudioPcm(enhanced, INPUT_SAMPLE_RATE)
                }.onFailure { t ->
                    Log.w(LIVE_TAG, "Mic send failed: ${t.message}")
                }
            } else {
                // Continuously track ambient / speaker music floor on EVERY non-speech/rejected frame (up to 0.060f)
                val adaptRate = if (rawRms > adaptiveNoiseFloor) 0.08f else 0.14f
                adaptiveNoiseFloor = (adaptiveNoiseFloor * (1f - adaptRate) + rawRms * adaptRate)
                    .coerceIn(0.0045f, 0.060f)

                if (userSpeakingTurnActive) {
                    val silentForMs = nowMs - lastSpeechAtMs
                    if (silentForMs < 260L) {
                        // Brief intra-word pause: stream cleanly so Bengali phrasing stays smooth
                        runCatching { session.sendAudioPcm(chunk, INPUT_SAMPLE_RATE) }
                    } else {
                        // Speech ended! Flush crisp zero tail + explicit audioStreamEnd for 1-2s reply!
                        userSpeakingTurnActive = false
                        isUserSpeakingNow.set(false)
                        preRollQueue.clear()
                        runCatching {
                            session.sendAudioPcm(silentTailFrame, INPUT_SAMPLE_RATE)
                            session.sendAudioStreamEnd()
                        }
                        awaitingReplySinceMs.set(nowMs)
                        reNudgedThisTurn = false
                        AiMasterAssistantBridge.updateState {
                            it.copy(
                                isListening = true,
                                voiceLevel = 0.05f,
                                liveStatusText = "⚡ দ্রুত উত্তর আসছে..."
                            )
                        }
                    }
                } else {
                    // Maintain 200ms rolling pre-roll without uploading music or silence
                    if (preRollQueue.size >= 5) preRollQueue.removeFirst()
                    preRollQueue.addLast(applySoftVoiceGain(chunk, rawRms))

                    val waitStart = awaitingReplySinceMs.get()
                    if (waitStart > 0L && (nowMs - waitStart) >= 2_200L && !reNudgedThisTurn) {
                        reNudgedThisTurn = true
                        runCatching { session.sendAudioStreamEnd() }
                    } else if (waitStart > 0L && (nowMs - waitStart) >= 7_000L) {
                        awaitingReplySinceMs.set(0L)
                        reNudgedThisTurn = false
                    }

                    AiMasterAssistantBridge.updateState {
                        it.copy(
                            isListening = true,
                            voiceLevel = if (musicOrLoudBg) 0.06f else (rawRms * 3.5f).coerceIn(0.04f, 0.22f)
                        )
                    }
                }
            }
        }
    }

    private fun concatChunks(queue: ArrayDeque<ByteArray>, maxChunks: Int = queue.size): ByteArray {
        val count = minOf(maxChunks, queue.size)
        if (count <= 0) return ByteArray(0)
        val startIdx = queue.size - count
        var total = 0
        var idx = 0
        for (c in queue) {
            if (idx++ >= startIdx) total += c.size
        }
        val out = ByteArray(total)
        var pos = 0
        idx = 0
        for (c in queue) {
            if (idx++ >= startIdx) {
                System.arraycopy(c, 0, out, pos, c.size)
                pos += c.size
            }
        }
        return out
    }

    private suspend fun runReceiveLoop(
        session: DirectGeminiLiveSession,
        playbackChan: Channel<ByteArray>
    ) {
        try {
            for (evt in session.events) {
                if (!isSessionRunning.get()) break
                when (evt) {
                    is LiveTransportEvent.ServerTurn -> {
                        if (evt.pcmAudioChunks.isNotEmpty() || evt.turnComplete || !evt.outputTranscript.isNullOrBlank()) {
                            awaitingReplySinceMs.set(0L)
                        }
                        if (evt.interrupted) {
                            bargeInFlushed.set(true)
                            flushPlaybackImmediately()
                        } else if (evt.pcmAudioChunks.isNotEmpty()) {
                            bargeInFlushed.set(false)
                            for (chunk in evt.pcmAudioChunks) {
                                playbackChan.trySend(chunk)
                            }
                        }

                        evt.inputTranscript?.let { inChunk ->
                            userTranscriptBuffer.append(inChunk)
                            val partial = userTranscriptBuffer.toString().trim()
                            AiMasterAssistantBridge.updateState { it.copy(lastUserSpeech = partial) }
                            if (isVoiceStopPhrase(partial)) {
                                shutdownAndStopSelf("ভয়েস কমান্ড 'Stop' — লাইভ বন্ধ করা হয়েছে")
                                return
                            }
                        }

                        evt.outputTranscript?.let { outChunk ->
                            jarvisTranscriptBuffer.append(outChunk)
                            val partialReply = jarvisTranscriptBuffer.toString().trim()
                            AiMasterAssistantBridge.updateState { it.copy(lastJarvisReply = partialReply) }
                        }

                        if (evt.turnComplete) {
                            val uText = userTranscriptBuffer.toString().trim()
                            val jText = jarvisTranscriptBuffer.toString().trim()
                            userTranscriptBuffer.setLength(0)
                            jarvisTranscriptBuffer.setLength(0)
                            if (uText.isNotBlank()) {
                                AiMasterAssistantBridge.emitTranscriptLog(isUser = true, text = uText)
                                if (isVoiceStopPhrase(uText)) {
                                    shutdownAndStopSelf("ভয়েস কমান্ড 'Stop' — লাইভ বন্ধ করা হয়েছে")
                                    return
                                }
                            }
                            if (jText.isNotBlank()) {
                                AiMasterAssistantBridge.emitTranscriptLog(isUser = false, text = jText)
                            }
                        }
                    }

                    is LiveTransportEvent.ToolCall -> {
                        awaitingReplySinceMs.set(0L)
                        val batchResponses = mutableListOf<Triple<String, String, JSONObject>>()
                        var shouldShutdown = false
                        var needPostActionFrame = false

                        for (call in evt.calls) {
                            val (resJson, endsSession, capturedScreen) = executeLiveToolCall(call.name, call.args)
                            batchResponses.add(Triple(call.id, call.name, resJson))
                            if (endsSession) shouldShutdown = true
                            if (capturedScreen) needPostActionFrame = true
                        }

                        session.sendToolResponses(batchResponses)

                        if (shouldShutdown) {
                            shutdownAndStopSelf("Live with JARVIS বন্ধ করা হয়েছে")
                            return
                        }
                        if (needPostActionFrame && isScreenSharing.get() && JarvisAccessibilityBridge.state.value.isOperational) {
                            // Fire-and-forget screenshot so tool response processing & voice reply NEVER stall
                            serviceScope.launch {
                                delay(220L)
                                if (isSessionRunning.get() && isScreenSharing.get()) {
                                    val (freshJpeg, _, _) = JarvisAccessibilityBridge.captureLiveScreenJpeg(maxDimPx = 512)
                                    if (freshJpeg != null && freshJpeg.isNotEmpty()) {
                                        session.sendImageFrameJpeg(freshJpeg)
                                    }
                                }
                            }
                        }
                    }

                    is LiveTransportEvent.GoAway -> {
                        Log.w(LIVE_TAG, "Gemini Live GoAway: ${evt.reason}")
                        shutdownAndStopSelf("লাইভ সেশনের সময় শেষ হয়েছে—আবার চালু করুন")
                        return
                    }

                    is LiveTransportEvent.Disconnected -> {
                        Log.w(LIVE_TAG, "Gemini Live disconnected: ${evt.error}")
                        if (isSessionRunning.get()) {
                            shutdownAndStopSelf(evt.error ?: "লাইভ কানেকশন বিচ্ছিন্ন হয়েছে")
                        }
                        return
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(LIVE_TAG, "Receive loop error: ${t.message}")
        }
    }

    private suspend fun executeLiveToolCall(
        name: String,
        args: JSONObject
    ): Triple<JSONObject, Boolean, Boolean> {
        return when (name) {
            "get_screen_elements" -> {
                AiMasterAssistantBridge.setExecutingAction(true, "স্ক্রিন পড়া হচ্ছে...")
                val details = screenController.readScreenDetailsJson()
                AiMasterAssistantBridge.setExecutingAction(false)
                Triple(details, false, false)
            }

            "perform_phone_action" -> {
                val type = args.optString("type", "").trim()
                val step = AiMasterActionStep(
                    type = type,
                    appName = args.optString("appName", "").trim(),
                    elementId = args.optInt("elementId", -1),
                    x = args.optInt("x", -1),
                    y = args.optInt("y", -1),
                    text = args.optString("text", "").trim(),
                    submit = args.optBoolean("submit", false),
                    direction = args.optString("direction", "").trim(),
                    urlOrQuery = args.optString("urlOrQuery", "").trim()
                )
                AiMasterAssistantBridge.setExecutingAction(true, type.ifBlank { "কাজ চলছে..." })
                val res = screenController.executeToolAction(step)
                val summary = res.optString("summary", "")

                val upperType = type.uppercase(Locale.ROOT)
                // One-shot actions (YOUTUBE_PLAY, WEB_SEARCH, OPEN_URL, FLASHLIGHT) respond IMMEDIATELY with zero settle sleep!
                val isInstantOneShot = upperType in setOf(
                    "YOUTUBE_PLAY",
                    "WEB_SEARCH",
                    "OPEN_URL",
                    "FLASHLIGHT_ON",
                    "FLASHLIGHT_OFF",
                    "OPEN_ACCESSIBILITY_SETTINGS"
                )
                val settleMs = when {
                    isInstantOneShot -> 0L
                    upperType == "OPEN_APP" -> 360L
                    upperType in setOf("TAP_ELEMENT", "TAP_TEXT", "TAP_COORDINATE", "SCROLL", "GLOBAL_ACTION", "TYPE_TEXT") -> 180L
                    else -> 100L
                }
                if (settleMs > 0L) delay(settleMs)

                if (!isInstantOneShot && JarvisAccessibilityBridge.state.value.isOperational) {
                    val updated = screenController.readScreenDetailsJson(maxElements = 32, maxTextChars = 1_200)
                    res.put("updatedScreen", updated)
                }

                AiMasterAssistantBridge.setExecutingAction(false, summary)
                if (summary.isNotBlank()) {
                    AiMasterAssistantBridge.emitTranscriptLog(isUser = false, text = "", actionSummary = summary)
                }
                Triple(res, false, !isInstantOneShot)
            }

            "end_live_session" -> {
                Triple(JSONObject().put("ended", true), true, false)
            }

            else -> {
                Triple(JSONObject().put("error", "Unknown function: $name"), false, false)
            }
        }
    }

    private suspend fun runScreenShareLoop(session: DirectGeminiLiveSession) {
        var lastFingerprint = 0L
        var lastSentAtMs = 0L

        while (isSessionRunning.get() && serviceScope.isActive) {
            if (!isScreenSharing.get()) {
                delay(400L)
                continue
            }
            // Yield screen-frame bandwidth while user is talking or expecting an immediate 1-2s answer
            if (isUserSpeakingNow.get() || awaitingReplySinceMs.get() > 0L) {
                delay(180L)
                continue
            }

            val a11yState = JarvisAccessibilityBridge.state.value
            val fgPkg = JarvisAccessibilityBridge.getForegroundPackageName()
            val excluded = JarvisAccessibilityBridge.userExcludedPackages.value
            val shield = AccessibilitySafetyShield.evaluatePackage(fgPkg, null, excluded)

            if (a11yState.safetyShieldActive || shield.isBlocked) {
                if (!AiMasterAssistantBridge.state.value.safetyShieldPaused) {
                    AiMasterAssistantBridge.updateState {
                        it.copy(
                            safetyShieldPaused = true,
                            safetyShieldReason = shield.reason.ifBlank { AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS },
                            currentForegroundPackage = fgPkg,
                            liveStatusText = "🛡️ সেফটি শিল্ড: স্ক্রিন গোপন আছে"
                        )
                    }
                    refreshNotification()
                }
                delay(800L)
                continue
            } else if (AiMasterAssistantBridge.state.value.safetyShieldPaused) {
                AiMasterAssistantBridge.updateState {
                    it.copy(
                        safetyShieldPaused = false,
                        safetyShieldReason = "",
                        currentForegroundPackage = fgPkg
                    )
                }
                refreshNotification()
            }

            if (a11yState.isOperational) {
                val (jpeg, _, _) = JarvisAccessibilityBridge.captureLiveScreenJpeg(maxDimPx = 512)
                if (jpeg != null && jpeg.isNotEmpty()) {
                    val fp = computeQuickFingerprint(jpeg)
                    val now = System.currentTimeMillis()
                    if (fp != lastFingerprint || (now - lastSentAtMs >= 5_500L)) {
                        if (session.sendImageFrameJpeg(jpeg)) {
                            lastFingerprint = fp
                            lastSentAtMs = now
                            AiMasterAssistantBridge.updateState {
                                it.copy(
                                    currentForegroundPackage = fgPkg.ifBlank { it.currentForegroundPackage },
                                    framesSharedCount = it.framesSharedCount + 1
                                )
                            }
                        }
                    }
                }
            }

            delay(1_600L)
        }
    }

    private fun computeQuickFingerprint(bytes: ByteArray): Long {
        var h = bytes.size.toLong() * 31L
        val step = (bytes.size / 12).coerceAtLeast(1)
        var i = 0
        while (i < bytes.size) {
            h = h * 37L + (bytes[i].toInt() and 0xFF)
            i += step
        }
        return h
    }

    private fun createPlaybackTrack(): AudioTrack {
        val rawMinPlayBuf = AudioTrack.getMinBufferSize(
            OUTPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_OUT_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(2_048)
        val alignedBufBytes = ((maxOf(rawMinPlayBuf * 2, 4_096) + 63) / 64) * 64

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
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            builder.setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
        }
        return builder.build()
    }

    private suspend fun runPlaybackLoop(channel: Channel<ByteArray>) {
        val track = runCatching { createPlaybackTrack() }.getOrNull() ?: return
        audioTrack = track
        try {
            var lastChunkAtMs = 0L
            while (isSessionRunning.get() && serviceScope.isActive) {
                val nextChunk = channel.tryReceive().getOrNull()
                if (nextChunk == null) {
                    if (isJarvisPlayingAudio.get() && System.currentTimeMillis() - lastChunkAtMs >= 220L) {
                        isJarvisPlayingAudio.set(false)
                        playbackEndedAtMs.set(System.currentTimeMillis())
                        AiMasterAssistantBridge.setJarvisSpeaking(false)
                        abandonVoiceAudioFocus()
                    }
                    delay(12L)
                    continue
                }
                if (bargeInFlushed.get()) continue

                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                        runCatching { track.play() }
                    }
                    if (isJarvisPlayingAudio.compareAndSet(false, true)) {
                        requestVoiceAudioFocus()
                        AiMasterAssistantBridge.setJarvisSpeaking(true)
                    }
                    var offset = 0
                    while (offset < nextChunk.size && !bargeInFlushed.get() && isSessionRunning.get()) {
                        val written = track.write(
                            nextChunk,
                            offset,
                            nextChunk.size - offset,
                            AudioTrack.WRITE_NON_BLOCKING
                        )
                        if (written > 0) {
                            offset += written
                            lastChunkAtMs = System.currentTimeMillis()
                        } else if (written == 0) {
                            delay(8L)
                        } else {
                            break
                        }
                    }
                }
            }
        } finally {
            isJarvisPlayingAudio.set(false)
            playbackEndedAtMs.set(System.currentTimeMillis())
            AiMasterAssistantBridge.setJarvisSpeaking(false)
            abandonVoiceAudioFocus()
            runCatching {
                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    track.pause()
                    track.flush()
                }
                track.release()
            }
            if (audioTrack === track) audioTrack = null
        }
    }

    private fun flushPlaybackImmediately() {
        runCatching {
            playbackChannel?.let { ch ->
                while (ch.tryReceive().isSuccess) {
                    // drain pending audio chunks on user barge-in
                }
            }
            audioTrack?.let { t ->
                if (t.state == AudioTrack.STATE_INITIALIZED && t.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    t.pause()
                    t.flush()
                }
            }
        }
        isJarvisPlayingAudio.set(false)
        playbackEndedAtMs.set(System.currentTimeMillis())
        AiMasterAssistantBridge.setJarvisSpeaking(false)
        abandonVoiceAudioFocus()
    }

    private fun isVoiceStopPhrase(text: String): Boolean {
        val clean = text.trim().lowercase(Locale.ROOT)
        if (clean.isBlank()) return false
        return clean == "stop" ||
            clean == "stop live" ||
            clean == "end live" ||
            clean == "stop listening" ||
            clean == "stop jarvis" ||
            clean == "থামো" ||
            clean == "লাইভ বন্ধ করো" ||
            clean == "লাইভ বন্ধ" ||
            clean == "বন্ধ করো" ||
            clean.endsWith(" stop") ||
            clean.contains("stop live") ||
            clean.contains("লাইভ বন্ধ")
    }

    @Synchronized
    private fun requestVoiceAudioFocus() {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            if (audioFocusRequest != null) return
            val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                .setOnAudioFocusChangeListener { /* Live service manages echo & barge-in directly */ }
                .build()
            audioFocusRequest = req
            runCatching { am.requestAudioFocus(req) }
        } else {
            @Suppress("DEPRECATION")
            runCatching {
                am.requestAudioFocus(null, AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
            }
        }
    }

    private fun abandonVoiceAudioFocus() {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            audioFocusRequest?.let { req -> runCatching { am.abandonAudioFocusRequest(req) } }
            audioFocusRequest = null
        } else {
            @Suppress("DEPRECATION")
            runCatching { am.abandonAudioFocus(null) }
        }
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(NotificationManager::class.java) ?: return
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Live with JARVIS",
                NotificationManager.IMPORTANCE_DEFAULT
            ).apply {
                description = "Live with JARVIS voice and screen sharing controls"
                setSound(null, null)
                enableVibration(false)
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun refreshNotification() {
        val nm = getSystemService(NotificationManager::class.java) ?: return
        nm.notify(NOTIFICATION_ID, buildLiveNotification())
    }

    private fun buildLiveNotification(): Notification {
        val muted = isMicMuted.get()
        val sharing = isScreenSharing.get()
        val shield = AiMasterAssistantBridge.state.value.safetyShieldPaused

        val openAppIntent = PendingIntent.getActivity(
            this,
            4700,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val endPi = PendingIntent.getService(
            this,
            4701,
            Intent(this, LiveWithJarvisService::class.java).apply { action = ACTION_END },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val mutePi = PendingIntent.getService(
            this,
            4702,
            Intent(this, LiveWithJarvisService::class.java).apply { action = ACTION_TOGGLE_MUTE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val sharePi = PendingIntent.getService(
            this,
            4703,
            Intent(this, LiveWithJarvisService::class.java).apply { action = ACTION_TOGGLE_SCREEN_SHARE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val statusSummary = when {
            muted -> "মাইক মিউট আছে — Unmute চাপলে JARVIS আবার শুনবে।"
            shield -> "সেফটি শিল্ড চালু: ব্যাংক বা পাসওয়ার্ড স্ক্রিন গোপন রাখা হয়েছে।"
            sharing -> "মাইক চালু আছে, তাই JARVIS শুনছে ও আপনার স্ক্রিন দেখছে।\nবন্ধ করতে 'Stop' বলুন বা নিচের বাটন ব্যবহার করুন।"
            else -> "মাইক চালু আছে (স্ক্রিন শেয়ারিং বন্ধ) — কথা বলুন বা 'Share screen' চাপুন।"
        }

        val muteLabel = if (muted) "Unmute" else "Mute"
        val shareLabel = if (sharing) "Stop sharing screen" else "Share screen"

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Live with JARVIS")
            .setContentText(statusSummary)
            .setStyle(NotificationCompat.BigTextStyle().bigText(statusSummary))
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setUsesChronometer(true)
            .setWhen(sessionStartedAtMs.takeIf { it > 0L } ?: System.currentTimeMillis())
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setCategory(NotificationCompat.CATEGORY_CALL)
            .addAction(0, "End", endPi)
            .addAction(0, muteLabel, mutePi)
            .addAction(0, shareLabel, sharePi)
            .build()
    }

    private fun shutdownAndStopSelf(reasonMessage: String? = null) {
        if (!isSessionRunning.getAndSet(false)) {
            stopSelf()
            return
        }
        micJob?.cancel()
        receiveJob?.cancel()
        screenShareJob?.cancel()
        playbackJob?.cancel()
        sessionJob?.cancel()
        runCatching { playbackChannel?.close() }
        playbackChannel = null
        runCatching { activeSession?.close() }
        activeSession = null
        synchronized(audioRecordLock) { releaseAudioRecordLocked() }
        abandonVoiceAudioFocus()
        sessionStartedAtMs = 0L
        AiMasterAssistantBridge.resetStopped(reasonMessage)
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

    override fun onDestroy() {
        isSessionRunning.set(false)
        runCatching { playbackChannel?.close() }
        runCatching { activeSession?.close() }
        synchronized(audioRecordLock) { releaseAudioRecordLocked() }
        abandonVoiceAudioFocus()
        serviceScope.cancel()
        if (AiMasterAssistantBridge.state.value.isLiveActive) {
            AiMasterAssistantBridge.resetStopped()
        }
        super.onDestroy()
    }
}
