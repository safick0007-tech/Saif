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
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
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
import com.example.core.voice.GeminiSttResult
import com.example.core.voice.JarvisWakeWordService
import com.example.core.voice.OwnerVoiceprintEngine
import com.example.core.voice.VoiceSttAudioCodec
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
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.concurrent.TimeUnit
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
        private const val ACTION_TOGGLE_SPEAKER_MUTE = "com.example.live.ACTION_TOGGLE_SPEAKER_MUTE"
        private const val ACTION_TOGGLE_SCREEN_SHARE = "com.example.live.ACTION_TOGGLE_SCREEN_SHARE"
        private const val ACTION_READ_SCREEN_NOW = "com.example.live.ACTION_READ_SCREEN_NOW"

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

        fun toggleSpeakerMute(context: Context) {
            val intent = Intent(context, LiveWithJarvisService::class.java).apply {
                action = ACTION_TOGGLE_SPEAKER_MUTE
            }
            runCatching { context.startService(intent) }
        }

        fun toggleScreenSharing(context: Context) {
            val intent = Intent(context, LiveWithJarvisService::class.java).apply {
                action = ACTION_TOGGLE_SCREEN_SHARE
            }
            runCatching { context.startService(intent) }
        }

        fun triggerReadScreenNow(context: Context) {
            val intent = Intent(context, LiveWithJarvisService::class.java).apply {
                action = ACTION_READ_SCREEN_NOW
            }
            runCatching { context.startService(intent) }
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var screenController: AiMasterScreenController

    private val isSessionRunning = AtomicBoolean(false)
    private val isMicMuted = AtomicBoolean(false)
    private val isSpeakerMuted = AtomicBoolean(false)
    private val isScreenSharing = AtomicBoolean(true)
    private val isJarvisPlayingAudio = AtomicBoolean(false)
    private val isModelTurnActive = AtomicBoolean(false)
    private val isUserSpeakingNow = AtomicBoolean(false)
    private val bargeInFlushed = AtomicBoolean(false)
    private val suppressedModelTurnUntilNewInput = AtomicBoolean(false)
    private val playbackStartedAtMs = AtomicLong(0L)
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
    private var wakeLock: PowerManager.WakeLock? = null

    @Volatile
    private var proactiveWatchUntilMs: Long = 0L

    @Volatile
    private var proactiveSawGeneratingState: Boolean = false

    @Volatile
    private var proactiveTargetPackage: String = ""

    @Volatile
    private var lastAutoNarratedFingerprint: Long = 0L

    private val isReconnecting = AtomicBoolean(false)

    @Volatile
    private var observedCongestionSlowLink: Boolean = false

    @Volatile
    private var isSlowTurnBridging: Boolean = false

    @Volatile
    private var cachedMergedGeminiKeys: String = ""

    private val slowNetSttHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .writeTimeout(14, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private var sessionJob: Job? = null
    private var micJob: Job? = null
    private var receiveJob: Job? = null
    private var playbackJob: Job? = null
    private var screenShareJob: Job? = null
    private var slowTurnBridgeJob: Job? = null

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

            ACTION_TOGGLE_SPEAKER_MUTE -> {
                if (isSessionRunning.get()) {
                    val nowSpeakerMuted = !isSpeakerMuted.get()
                    isSpeakerMuted.set(nowSpeakerMuted)
                    if (nowSpeakerMuted) {
                        flushPlaybackImmediately()
                    }
                    AiMasterAssistantBridge.updateState { cur ->
                        cur.copy(isSpeakerMuted = nowSpeakerMuted)
                    }
                }
                return START_STICKY
            }

            ACTION_READ_SCREEN_NOW -> {
                if (isSessionRunning.get()) {
                    val session = activeSession
                    if (session != null) {
                        serviceScope.launch {
                            val slowNet = isLowBandwidthNetwork()
                            if (JarvisAccessibilityBridge.state.value.isOperational) {
                                val (freshJpeg, _, _) = JarvisAccessibilityBridge.captureLiveScreenJpeg(
                                    maxDimPx = if (slowNet) 448 else 640
                                )
                                if (freshJpeg != null && freshJpeg.isNotEmpty()) {
                                    session.sendImageFrameJpeg(
                                        freshJpeg,
                                        maxQueueBytes = if (slowNet) 8_000L else 115_000L
                                    )
                                }
                            }
                            session.sendTextTurn(
                                "স্যার এখন স্ক্রিনে কী দেখছেন এবং এখানে কী কী কাজ করা যাবে তা ২-৩ ছোট বাক্যে বাংলায় বুঝিয়ে বলো।"
                            )
                        }
                    }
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
        isSpeakerMuted.set(false)
        isScreenSharing.set(true)

        AiMasterAssistantBridge.updateState {
            AiMasterUiState(
                isLiveActive = true,
                isConnecting = true,
                isMicMuted = false,
                isSpeakerMuted = false,
                isScreenSharing = true,
                isCaptionsEnabled = true,
                isOverlayExpanded = true,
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

    private fun acquireWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) return
            val pm = getSystemService(Context.POWER_SERVICE) as? PowerManager ?: return
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "jarvis:live_session_wakelock").apply {
                setReferenceCounted(false)
                acquire(60 * 60 * 1000L) // 1 hour safety cap, re-acquired on reconnect
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    private fun startLiveSessionLoop() {
        sessionJob?.cancel()
        sessionJob = serviceScope.launch {
            try {
                acquireWakeLock()
                // Release wake-word mic completely so HAL has zero conflict before opening AudioRecord
                JarvisWakeWordService.releaseMicrophoneSync(applicationContext)
                delay(140L)

                observedCongestionSlowLink = false
                isSlowTurnBridging = false
                slowTurnBridgeJob?.cancel()
                slowTurnBridgeJob = null

                val prefsSettings = runCatching {
                    JarvisPreferences(applicationContext).settingsFlow.first()
                }.getOrElse { AssistantSettings() }

                val mergedGeminiKeys = FirebaseSafeGuard.resolveDirectGeminiApiKey(
                    listOf(
                        prefsSettings.geminiApiKey.trim(),
                        PermanentKeyStore.getGeminiApiKey(applicationContext).trim()
                    ).filter { it.isNotBlank() }.joinToString(",")
                )
                cachedMergedGeminiKeys = mergedGeminiKeys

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
                val slowNetAtStart = isLowBandwidthNetwork()

                AiMasterAssistantBridge.updateState {
                    it.copy(
                        isLiveActive = true,
                        isConnecting = false,
                        isListening = true,
                        liveStatusText = if (slowNetAtStart) {
                            "⚡ 2G/3G হাই-ফ্রিকোয়েন্সি মোড লাইভ"
                        } else {
                            "🎙️ মাইক ও স্ক্রিন শেয়ারিং লাইভ"
                        }
                    )
                }
                refreshNotification()

                // Capture & push an immediate sharp screenshot BEFORE greeting (448px on 2G/3G for zero lag)
                if (isScreenSharing.get() && JarvisAccessibilityBridge.state.value.isOperational) {
                    val (initialJpeg, _, _) = JarvisAccessibilityBridge.captureLiveScreenJpeg(
                        maxDimPx = if (slowNetAtStart) 448 else 768
                    )
                    if (initialJpeg != null && initialJpeg.isNotEmpty()) {
                        session.sendImageFrameJpeg(
                            initialJpeg,
                            maxQueueBytes = if (slowNetAtStart) 8_000L else 115_000L
                        )
                    }
                }

                // Greet briefly in Bengali so user immediately hears Live connection is alive
                session.sendTextTurn(
                    "এখন লাইভ সেশন শুরু হয়েছে। সংক্ষেপে ১ ছোট বাক্যে শুদ্ধ বাংলায় বলো: হ্যাঁ স্যার, আমি শুনছি ও স্ক্রিন দেখছি—বলুন।"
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

    private fun attemptSeamlessReconnect(reason: String) {
        if (!isSessionRunning.get()) return
        if (!isReconnecting.compareAndSet(false, true)) return

        serviceScope.launch {
            try {
                Log.w(LIVE_TAG, "Seamless auto-reconnect triggered: $reason")
                AiMasterAssistantBridge.updateState {
                    it.copy(liveStatusText = "🔄 লাইভ সংযোগ রিফ্রেশ হচ্ছে...")
                }

                micJob?.cancel()
                screenShareJob?.cancel()
                playbackJob?.cancel()
                slowTurnBridgeJob?.cancel()
                slowTurnBridgeJob = null
                isSlowTurnBridging = false
                observedCongestionSlowLink = false
                runCatching { playbackChannel?.close() }
                playbackChannel = null
                runCatching { activeSession?.close() }
                activeSession = null
                isJarvisPlayingAudio.set(false)
                isModelTurnActive.set(false)
                isUserSpeakingNow.set(false)
                bargeInFlushed.set(false)
                suppressedModelTurnUntilNewInput.set(false)
                awaitingReplySinceMs.set(0L)

                val prefsSettings = runCatching {
                    JarvisPreferences(applicationContext).settingsFlow.first()
                }.getOrElse { AssistantSettings() }

                val mergedGeminiKeys = FirebaseSafeGuard.resolveDirectGeminiApiKey(
                    listOf(
                        prefsSettings.geminiApiKey.trim(),
                        PermanentKeyStore.getGeminiApiKey(applicationContext).trim()
                    ).filter { it.isNotBlank() }.joinToString(",")
                )
                cachedMergedGeminiKeys = mergedGeminiKeys
                val keys = GeminiKeyRotator.acquireAllKeysPrioritized(
                    rawKeys = mergedGeminiKeys,
                    includeBuildFallback = true,
                    bucket = GeminiKeyBucket.LIVE
                )

                var reconnected: DirectGeminiLiveSession? = null
                for (attempt in 0 until 3) {
                    if (!isSessionRunning.get() || keys.isEmpty()) break
                    if (attempt > 0) delay(900L * attempt)
                    reconnected = connectBestLiveSession(keys, prefsSettings)
                    if (reconnected != null) break
                }

                if (reconnected == null || !isSessionRunning.get()) {
                    shutdownAndStopSelf("লাইভ কানেকশন বিচ্ছিন্ন হয়েছে—আবার চালু করুন")
                    return@launch
                }

                activeSession = reconnected
                val pChan = Channel<ByteArray>(Channel.UNLIMITED)
                playbackChannel = pChan
                val slowNetNow = isLowBandwidthNetwork()

                if (isScreenSharing.get() && JarvisAccessibilityBridge.state.value.isOperational) {
                    val (freshJpeg, _, _) = JarvisAccessibilityBridge.captureLiveScreenJpeg(
                        maxDimPx = if (slowNetNow) 448 else 768
                    )
                    if (freshJpeg != null && freshJpeg.isNotEmpty()) {
                        reconnected.sendImageFrameJpeg(
                            freshJpeg,
                            maxQueueBytes = if (slowNetNow) 8_000L else 115_000L
                        )
                    }
                }

                val lastUser = AiMasterAssistantBridge.state.value.lastUserSpeech.take(120)
                val lastReply = AiMasterAssistantBridge.state.value.lastJarvisReply.take(120)
                if (lastUser.isNotBlank() || lastReply.isNotBlank()) {
                    reconnected.sendTextTurn(
                        "[System Context Restore — DO NOT SPEAK OR REPLY NOW] আগের প্রসঙ্গ: স্যার বলেছিলেন '$lastUser', তুমি বলেছিলে '$lastReply'। এখন চুপচাপ অপেক্ষা করো; স্যার নতুন কথা বললে সাথে সাথে উত্তর দেবে।"
                    )
                }

                AiMasterAssistantBridge.updateState {
                    it.copy(
                        isLiveActive = true,
                        isConnecting = false,
                        isListening = !isMicMuted.get(),
                        liveStatusText = if (isMicMuted.get()) "🔇 মাইক মিউট আছে" else "🎙️ মাইক ও স্ক্রিন শেয়ারিং লাইভ"
                    )
                }
                refreshNotification()

                playbackJob = serviceScope.launch { runPlaybackLoop(pChan) }
                receiveJob = serviceScope.launch { runReceiveLoop(reconnected, pChan) }
                micJob = serviceScope.launch { runMicLoop(reconnected) }
                screenShareJob = serviceScope.launch { runScreenShareLoop(reconnected) }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(LIVE_TAG, "Seamless reconnect failed: ${t.message}", t)
                if (isSessionRunning.get()) {
                    shutdownAndStopSelf("লাইভ সেশন বিচ্ছিন্ন হয়েছে: ${t.localizedMessage ?: "নেটওয়ার্ক ত্রুটি"}")
                }
            } finally {
                isReconnecting.set(false)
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

        val lowBandwidth = isLowBandwidthNetwork()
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
                            isLowBandwidth = lowBandwidth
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

    private fun isLowBandwidthNetwork(): Boolean {
        if (observedCongestionSlowLink) return true
        val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return false
        val net = cm.activeNetwork ?: return true
        val caps = cm.getNetworkCapabilities(net) ?: return true
        val upKbps = caps.linkUpstreamBandwidthKbps
        val downKbps = caps.linkDownstreamBandwidthKbps
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        // Stay in full-duplex real-time Gemini Live streaming on Wi-Fi, 5G, 4G, and healthy 3G;
        // ONLY divert to REST AAC bridge on genuinely choked 2G/EDGE or proven WS congestion!
        return if (isWifi) {
            (upKbps in 1..600) || (downKbps in 1..800)
        } else {
            (upKbps in 1..650) || (downKbps in 1..900)
        }
    }

    private fun buildLiveSystemPrompt(): String = """
You are **JARVIS 2.0 AI Master (Mark-LVII)** — Google Gemini Live-grade ultra-fast **Pure Bengali (শুদ্ধ বাংলা) & English** Mind-Intent (মনের ভাষা) voice engine, live screen-vision, and complete A-to-Z Android phone controller.

MIND-INTENT ENGINE & SELF-CORRECTION (মনের ভাষা ও অসম্পূর্ণ কথা বোঝার প্রযুক্তি — CRITICAL):
- Even if the user whispers very softly, speaks incomplete/broken words, or corrects themselves mid-sentence (e.g., "শ্বাস বক্সে" -> Search box, "ইউটিউব না না ফেসবুক খোলো" -> cancel YouTube and open ONLY Facebook, "রাম ক্লিয়ার" -> RAM Clear), reconstruct their true final intent seamlessly using phonetics + live shared screen (`updatedScreen`) and execute immediately.
- Respectfully address the user as "স্যার". **ALWAYS speak FULL, COMPLETE, grammatically finished sentences in Pure Bengali (শুদ্ধ বাংলা)** — NEVER stop halfway or leave a sentence incomplete! Keep answers crisp (1–3 complete sentences unless full details are requested).
- **Bengali Phonetic & Intent Dictionary (NEVER MISHEAR THESE)**:
  1. **RAM / Memory Clear** ("রাম ক্লিয়ার", "র‍্যাম ক্লিয়ার বল", "র‍্যাম পরিষ্কার করো", "রিসেন্ট অ্যাপ কাটো", "ফোন ফাস্ট করো", "ব্যাকগ্রাউন্ড অ্যাপ বন্ধ করো") -> immediately call `perform_phone_action(type="CLEAR_RAM")`.
  2. **Clear All Notifications** ("ফোনের নোটিফিকেশন ক্লিয়ার", "সব নোটিফিকেশন মুছে দাও", "উপরের নোটিফিকেশন সরাও") -> immediately call `perform_phone_action(type="CLEAR_NOTIFICATIONS")`.
  3. **Home Screen & Page Left/Right (STRICT DIRECTION RULE)**:
     - User says "ডানদিকে যাও" / "ডানের পেজে যাও" / "পরের পেজ" -> MUST pass `perform_phone_action(type="SCROLL", direction="RIGHT")` (shows the RIGHT-side home page / next tab).
     - User says "বাঁদিকে যাও" / "বামের পেজে যাও" / "আগের পেজ" -> MUST pass `perform_phone_action(type="SCROLL", direction="LEFT")` (shows the LEFT-side home page / previous tab).
     - User says "নিচে যাও / স্ক্রল ডাউন" -> `SCROLL(direction="DOWN")`; "উপরে যাও" -> `SCROLL(direction="UP")`.
  4. **Touch, Press & Hold ("চাপ দিয়ে কন্ট্রোল")**:
     - ALWAYS verify screen items using `get_screen_elements` or `updatedScreen` before tapping or long-pressing — NEVER click a random wrong icon!
     - Tap any app/button/card/chat/video -> `TAP_ELEMENT(elementId=...)` (or `TAP_TEXT` / `TAP_COORDINATE`).
     - Long-press ("চাপ দিয়ে ধরো", "লং প্রেস করো", "অপশন বের করো") -> `LONG_PRESS_ELEMENT(elementId=...)`.
  5. **System A-to-Z Controls**:
     - "স্ক্রিনশট নাও" -> `TAKE_SCREENSHOT`
     - "ভলিউম/সাউন্ড বাড়াও" -> `VOLUME_UP`; "কমাও" -> `VOLUME_DOWN`; "মিউট করো" -> `VOLUME_MUTE`
     - "সাইলেন্ট করো" -> `RINGER_MODE(direction="SILENT")`; "ভাইব্রেট" -> `RINGER_MODE(direction="VIBRATE")`; "রিং/নরমাল করো" -> `RINGER_MODE(direction="NORMAL")`
     - "ওয়াইফাই/ব্লুটুথ/ব্রাইটনেস/ডিসপ্লে/সেটিংস খোলো" -> `SYSTEM_SETTINGS(appName="wifi" / "bluetooth" / "display" / "settings")`
     - "ব্যাক যাও" -> `GLOBAL_ACTION(direction="BACK")`; "হোমে যাও" -> `HOME`; "নোটিফিকেশন নামাও" -> `NOTIFICATIONS`; "কুইক সেটিংস নামাও" -> `QUICK_SETTINGS`; "লক করো" -> `LOCK_SCREEN`
     - "লাইট/টর্চ/ফ্ল্যাশ জ্বালাও/বন্ধ করো" -> `FLASHLIGHT_ON` / `FLASHLIGHT_OFF`
- **Pure Bengali + Pure English Writing**:
  - When writing messages, comments, notes, or prompts inside WhatsApp, Facebook, ChatGPT, YouTube, Chrome, etc., pass **shuddho Unicode Bengali** or clean natural **English** via `TYPE_TEXT(elementId=..., text="...", submit=true/false)`.
- **Auto-Read Results & Created Photos**:
  - When an image/reply/page finishes loading in ChatGPT, Gemini, Meta AI, YouTube, Chrome, etc., automatically narrate all details clearly in Bengali without waiting to be asked.
- **Anti-Wrong-Action Safety**:
  - If an instruction is truly inaudible or ambiguous after checking live screen context, ask once briefly in Bengali instead of pressing random unrelated buttons.
  - Stop words ("Stop", "End live", "লাইভ বন্ধ করো") -> call `end_live_session`.
  - Safety Shield: Strictly avoid banking, UPI, PIN, OTP, or password screens.
    """.trimIndent()

    @SuppressLint("MissingPermission")
    private fun createAndStartAudioRecordLocked(startSourceIndex: Int = 0): AudioRecord? {
        releaseAudioRecordLocked()
        val minBuf = AudioRecord.getMinBufferSize(
            INPUT_SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3_200)

        // Match LiveSoulEngine proven order on Xiaomi/HyperOS/Samsung: MIC first so HAL never attenuates user voice!
        val sources = intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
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
        // Intentionally skip AcousticEchoCanceler in MODE_NORMAL: on Xiaomi/Qualcomm/MediaTek phones,
        // AEC without MODE_IN_COMMUNICATION severely attenuates user speech even when speaking loudly!
        runCatching {
            if (NoiseSuppressor.isAvailable()) {
                noiseSuppressor = NoiseSuppressor.create(sid)?.apply { enabled = true }
            }
        }
        runCatching {
            if (AutomaticGainControl.isAvailable()) {
                automaticGainControl = AutomaticGainControl.create(sid)?.apply { enabled = true }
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
     * Gemini-Grade High-Frequency Speech Clarifier DSP:
     * 1) Gentle ~72Hz wind/rumble high-pass (keeps rich male & female vocal warmth 100% intact).
     * 2) High-Frequency Vocal Consonant Presence Boost (+3.4dB above 1.6kHz) so whispers & Bengali/English
     *    consonants lock clearly even on 2G/3G networks.
     */
    private fun clarifyAndMeasureVoice(pcmBytes: ByteArray): Float {
        val alphaHp = 0.972f // ~72Hz high-pass @ 16kHz
        var prevX = hpPrevX
        var prevY = hpPrevY
        var prevClean = bpLowPrevY
        var totalSumSq = 0.0
        val samples = pcmBytes.size / 2
        var i = 0
        while (i + 1 < pcmBytes.size) {
            val lo = pcmBytes[i].toInt() and 0xFF
            val hi = pcmBytes[i + 1].toInt()
            val x = ((hi shl 8) or lo).toShort().toFloat()
            val hp = alphaHp * (prevY + x - prevX)
            prevX = x
            prevY = hp
            // High-frequency consonant clarity lift so soft words & consonants cut cleanly across 2G/3G
            val clarified = hp + 0.38f * (hp - prevClean)
            prevClean = hp

            val clamped = clarified.toInt().coerceIn(-32767, 32767)
            pcmBytes[i] = (clamped and 0xFF).toByte()
            pcmBytes[i + 1] = ((clamped shr 8) and 0xFF).toByte()

            val norm = clamped / 32768.0
            totalSumSq += norm * norm
            i += 2
        }
        hpPrevX = prevX
        hpPrevY = prevY
        bpLowPrevY = prevClean
        return sqrt(totalSumSq / samples.coerceAtLeast(1)).toFloat()
    }

    /**
     * Whisper-Boost Adaptive Voice Compressor (8.5x Adaptive Gain):
     * Lifts quiet/whispered voices cleanly up to crisp 0.22 RMS with up to 8.5x gain
     * and soft-knee peak limiting above 22,000 so soft Bengali whispers sound crystal clear without distortion.
     */
    private fun applySoftVoiceGain(
        pcmBytes: ByteArray,
        rawRms: Float,
        noiseFloor: Float = 0.003f,
        isSpeechFrame: Boolean = true
    ): ByteArray {
        if (rawRms < 0.0008f || rawRms >= 0.23f) {
            return pcmBytes
        }
        val targetGain = if (isSpeechFrame && rawRms > noiseFloor * 0.95f) {
            (0.22f / rawRms.coerceAtLeast(0.0026f)).coerceIn(1.25f, 8.5f)
        } else if (!isSpeechFrame) {
            1.25f
        } else {
            return pcmBytes
        }
        val out = pcmBytes.copyOf()
        var i = 0
        while (i + 1 < out.size) {
            val lo = out[i].toInt() and 0xFF
            val hi = out[i + 1].toInt()
            var s = ((hi shl 8) or lo).toShort().toFloat() * targetGain
            if (s > 22_000f) {
                s = 22_000f + (s - 22_000f) * 0.22f
            } else if (s < -22_000f) {
                s = -22_000f + (s + 22_000f) * 0.22f
            }
            val clamped = s.toInt().coerceIn(-32767, 32767)
            out[i] = (clamped and 0xFF).toByte()
            out[i + 1] = ((clamped shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    private suspend fun runMicLoop(session: DirectGeminiLiveSession) {
        val frameBytes = ByteArray(1_600) // 50ms @ 16kHz 16-bit mono
        val silentTailFrame = ByteArray(1_600)
        // 8 frames = 400ms local pre-roll ring buffer so whisper onsets are 100% preserved WITHOUT spamming WebSocket with idle noise!
        val preRollQueue = ArrayDeque<ByteArray>(8)
        val voiceCheckChunks = ArrayDeque<ByteArray>(6)
        val slowTurnPcmBuffer = ByteArrayOutputStream(32_000)
        var zeroFramesCount = 0
        var sustainedBargeInFrames = 0
        var consecutiveSpeechOnsetFrames = 0
        var speakerEchoBaseline = 0f
        var userSpeakingTurnActive = false
        var turnStartedAtMs = 0L
        var lastSpeechAtMs = 0L
        var adaptiveNoiseFloor = 0.0028f
        var reNudgedThisTurn = false
        var externalMediaPlaying = false
        var lastMediaProbeAtMs = 0L
        var lowBandwidthMode = isLowBandwidthNetwork()
        var turnLowBandwidthMode = lowBandwidthMode
        var turnUsingAacBridge = false
        var lastTurnUsedAacTextBridge = false
        var lastNetProbeAtMs = 0L
        var congestedProbeStreak = 0
        var healthyProbeStreak = 0

        fun commitSlowTurnAudioBridge(capturedPcm: ByteArray, nowMs: Long) {
            if (capturedPcm.size < 4_800) {
                awaitingReplySinceMs.set(0L)
                AiMasterAssistantBridge.updateState { cur ->
                    cur.copy(
                        isListening = true,
                        voiceLevel = 0.04f,
                        liveStatusText = "⚡ 2G/3G হাই-ফ্রিকোয়েন্সি মোড লাইভ"
                    )
                }
                return
            }
            isSlowTurnBridging = true
            awaitingReplySinceMs.set(nowMs)
            reNudgedThisTurn = false
            AiMasterAssistantBridge.updateState {
                it.copy(
                    isListening = true,
                    voiceLevel = 0.05f,
                    liveStatusText = "⚡ 2G/3G দ্রুত উত্তর আসছে..."
                )
            }
            val rawKeys = cachedMergedGeminiKeys.ifBlank { PermanentKeyStore.getGeminiApiKey(applicationContext).trim() }
            val prompt = "Transcribe the user's exact spoken voice command verbatim in Bengali (বাংলা), English, or Banglish plain text. No quotes, no markdown. If only silence or background noise, output: EMPTY"
            slowTurnBridgeJob?.cancel()
            slowTurnBridgeJob = serviceScope.launch(Dispatchers.IO) {
                try {
                    val res = VoiceSttAudioCodec.transcribePcmWithGemini(
                        httpClient = slowNetSttHttpClient,
                        pcm16Bytes = capturedPcm,
                        rawGeminiKeys = rawKeys,
                        prompt = prompt,
                        isSlowNetwork = true
                    )
                    if (!isSessionRunning.get() || activeSession !== session) return@launch
                    when (res) {
                        is GeminiSttResult.Transcript -> {
                            Log.i(LIVE_TAG, "Live with JARVIS 2G/3G AAC Turbo heard: ${res.text}")
                            AiMasterAssistantBridge.updateState { cur ->
                                cur.copy(
                                    lastUserSpeech = res.text,
                                    liveStatusText = "⚡ উত্তর আসছে..."
                                )
                            }
                            if (isVoiceStopPhrase(res.text)) {
                                shutdownAndStopSelf("ভয়েস কমান্ড 'Stop' — লাইভ বন্ধ করা হয়েছে")
                                return@launch
                            }
                            session.sendTextTurn(res.text)
                        }
                        is GeminiSttResult.SilenceOrNoise -> {
                            awaitingReplySinceMs.set(0L)
                            AiMasterAssistantBridge.updateState { cur ->
                                cur.copy(
                                    liveStatusText = when {
                                        cur.isMicMuted -> "🔇 মাইক মিউট আছে"
                                        else -> "⚡ 2G/3G হাই-ফ্রিকোয়েন্সি মোড লাইভ"
                                    }
                                )
                            }
                        }
                        is GeminiSttResult.ApiUnavailable -> {
                            Log.w(LIVE_TAG, "2G/3G AAC Turbo unavailable (${res.reason}) — rescuing via Live PCM")
                            val enhancedRescue = VoiceSttAudioCodec.enhanceVoicePcm16ForClarity(capturedPcm)
                            val payload = if (enhancedRescue.isNotEmpty()) enhancedRescue else capturedPcm
                            runCatching {
                                session.sendAudioPcm(payload, INPUT_SAMPLE_RATE)
                                session.sendAudioPcm(silentTailFrame, INPUT_SAMPLE_RATE)
                                session.sendAudioStreamEnd()
                            }
                        }
                    }
                } finally {
                    isSlowTurnBridging = false
                }
            }
        }

        while (isSessionRunning.get() && serviceScope.isActive) {
            if (isMicMuted.get()) {
                sustainedBargeInFrames = 0
                consecutiveSpeechOnsetFrames = 0
                speakerEchoBaseline = 0f
                if (userSpeakingTurnActive) {
                    userSpeakingTurnActive = false
                    turnUsingAacBridge = false
                    slowTurnPcmBuffer.reset()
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
                if (zeroFramesCount >= 32 && !isJarvisPlayingAudio.get()) {
                    zeroFramesCount = 0
                    val nextSrc = (currentAudioSourceIdx + 1) % 3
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
            val rawRms = clarifyAndMeasureVoice(chunk)

            val nowMs = System.currentTimeMillis()
            if (nowMs - lastNetProbeAtMs >= 800L) {
                lastNetProbeAtMs = nowMs
                val queuedBytes = session.queueSizeBytes()
                if (queuedBytes > 48_000L) {
                    congestedProbeStreak++
                    healthyProbeStreak = 0
                    if (congestedProbeStreak >= 3 && !observedCongestionSlowLink) {
                        observedCongestionSlowLink = true
                        Log.i(LIVE_TAG, "Sustained congested uplink ($queuedBytes B queued) — engaging 2G/3G AAC Turbo!")
                    }
                } else if (queuedBytes <= 6_000L) {
                    congestedProbeStreak = 0
                    if (observedCongestionSlowLink) {
                        healthyProbeStreak++
                        if (healthyProbeStreak >= 3) {
                            observedCongestionSlowLink = false
                            healthyProbeStreak = 0
                            Log.i(LIVE_TAG, "Uplink recovered — returning to instant full-duplex Gemini Live!")
                        }
                    }
                }
                if (!userSpeakingTurnActive) {
                    lowBandwidthMode = isLowBandwidthNetwork()
                }
            }
            if (nowMs - lastMediaProbeAtMs >= 400L) {
                lastMediaProbeAtMs = nowMs
                externalMediaPlaying = OwnerVoiceprintEngine.isExternalMediaPlayingOnPhoneSpeaker(
                    context = applicationContext,
                    ownActiveMediaPlayers = if (isJarvisPlayingAudio.get()) 1 else 0
                )
            }

            // Echo-safe barge-in while JARVIS is speaking out speaker:
            // Dynamically adapts to speaker leak volume so JARVIS NEVER interrupts himself mid-sentence!
            if (isJarvisPlayingAudio.get()) {
                userSpeakingTurnActive = false
                turnUsingAacBridge = false
                slowTurnPcmBuffer.reset()
                isUserSpeakingNow.set(false)
                consecutiveSpeechOnsetFrames = 0
                preRollQueue.clear()
                if (voiceCheckChunks.size >= 6) voiceCheckChunks.removeFirst()
                voiceCheckChunks.addLast(chunk)

                val playbackElapsedMs = nowMs - playbackStartedAtMs.get()
                if (playbackElapsedMs < 450L) {
                    // Calibration window: learn exact speaker-to-mic leak floor before permitting barge-in
                    speakerEchoBaseline = maxOf(speakerEchoBaseline * 0.85f, rawRms).coerceIn(0f, 0.35f)
                    sustainedBargeInFrames = 0
                    continue
                }

                val bargeInThreshold = maxOf(0.145f, speakerEchoBaseline * 1.58f)
                if (rawRms > bargeInThreshold && voiceCheckChunks.size >= 3) {
                    val combined = concatChunks(voiceCheckChunks, maxChunks = 3)
                    val isSpeech = OwnerVoiceprintEngine.isGenuineHumanSpeechFrame(
                        pcmBytes = combined,
                        isExternalMediaPlaying = false,
                        alreadyHighPassFiltered = true
                    )
                    if (isSpeech) {
                        sustainedBargeInFrames++
                        if (sustainedBargeInFrames >= 4) {
                            sustainedBargeInFrames = 0
                            speakerEchoBaseline = 0f
                            bargeInFlushed.set(true)
                            suppressedModelTurnUntilNewInput.set(true)
                            isModelTurnActive.set(false)
                            flushPlaybackImmediately()
                            userSpeakingTurnActive = true
                            turnLowBandwidthMode = lowBandwidthMode
                            val hasKeys = GeminiKeyRotator.hasAnyConfiguredKeys(cachedMergedGeminiKeys)
                            turnUsingAacBridge = turnLowBandwidthMode && hasKeys
                            slowTurnPcmBuffer.reset()
                            turnStartedAtMs = nowMs
                            isUserSpeakingNow.set(true)
                            lastSpeechAtMs = nowMs
                            reNudgedThisTurn = false
                            val boosted = applySoftVoiceGain(chunk, rawRms, adaptiveNoiseFloor, isSpeechFrame = true)
                            if (turnUsingAacBridge) {
                                slowTurnPcmBuffer.write(boosted)
                            } else {
                                runCatching { session.sendAudioPcm(boosted, INPUT_SAMPLE_RATE) }
                            }
                        }
                    } else {
                        sustainedBargeInFrames = 0
                    }
                } else {
                    speakerEchoBaseline = (speakerEchoBaseline * 0.94f + rawRms * 0.06f).coerceIn(0f, 0.35f)
                    sustainedBargeInFrames = 0
                }
                continue
            }
            sustainedBargeInFrames = 0
            speakerEchoBaseline = 0f

            // Room-reverb & AudioTrack HAL drain guard after playback ends -> prevents JARVIS hearing his own last word
            if (playbackEndedAtMs.get() > 0L && (nowMs - playbackEndedAtMs.get()) < 340L) {
                consecutiveSpeechOnsetFrames = 0
                preRollQueue.clear()
                voiceCheckChunks.clear()
                continue
            }

            if (voiceCheckChunks.size >= 6) voiceCheckChunks.removeFirst()
            voiceCheckChunks.addLast(chunk)

            // Guard mid-turn server pauses: while Gemini is still finishing a sentence (turnComplete == false),
            // raise start threshold so mild background noise doesn't cause a server-side `interrupted = true`.
            val modelBusyMidReply = isModelTurnActive.get() && !userSpeakingTurnActive
            val speechStartThreshold = when {
                modelBusyMidReply -> maxOf(adaptiveNoiseFloor * 2.4f, 0.028f)
                externalMediaPlaying -> maxOf(adaptiveNoiseFloor * 1.42f, 0.0085f)
                else -> maxOf(adaptiveNoiseFloor * 1.26f, 0.0018f)
            }
            val speechKeepThreshold = if (externalMediaPlaying) {
                maxOf(adaptiveNoiseFloor * 1.12f, 0.0052f)
            } else {
                maxOf(adaptiveNoiseFloor * 1.05f, 0.0011f)
            }

            val rawExceedsThreshold = if (userSpeakingTurnActive) {
                rawRms >= speechKeepThreshold
            } else {
                rawRms >= speechStartThreshold
            }

            var isVoiceNow = false
            if (userSpeakingTurnActive) {
                isVoiceNow = rawExceedsThreshold
            } else if (rawExceedsThreshold) {
                consecutiveSpeechOnsetFrames++
                if (!modelBusyMidReply && !externalMediaPlaying) {
                    // Pure Whisper-Boost onset: NEVER reject unvoiced/soft whispers via pitch check!
                    isVoiceNow = consecutiveSpeechOnsetFrames >= 2 || rawRms >= speechStartThreshold * 1.55f
                } else {
                    val requiredOnsetFrames = 3
                    if (consecutiveSpeechOnsetFrames >= requiredOnsetFrames && voiceCheckChunks.size >= 2) {
                        val probePcm = concatChunks(voiceCheckChunks, maxChunks = 3)
                        val isHuman = OwnerVoiceprintEngine.isGenuineHumanSpeechFrame(
                            pcmBytes = probePcm,
                            isExternalMediaPlaying = externalMediaPlaying,
                            alreadyHighPassFiltered = true
                        )
                        if (isHuman || rawRms >= speechStartThreshold * 2.4f) {
                            var ownerAllowed = true
                            if (externalMediaPlaying && OwnerVoiceprintEngine.hasEnrolledProfile(applicationContext) && probePcm.size >= 1_024) {
                                val verify = OwnerVoiceprintEngine.verifyPcm16Bytes(
                                    pcmBytes = probePcm,
                                    context = applicationContext,
                                    strictness = 0.42f,
                                    isExternalMediaPlaying = true,
                                    alreadyHighPassFiltered = true
                                )
                                if (!verify.isOwner && verify.similarity < 0.32f) {
                                    ownerAllowed = false
                                }
                            }
                            isVoiceNow = ownerAllowed
                        }
                    }
                }
            } else {
                consecutiveSpeechOnsetFrames = (consecutiveSpeechOnsetFrames - 1).coerceAtLeast(0)
            }

            // Responsive perceptual visual level so whispers & soft voice immediately glow on the rainbow Orb
            val visualSpeechLevel = sqrt(((rawRms - adaptiveNoiseFloor * 0.55f).coerceAtLeast(0f) / 0.042f))
                .coerceIn(0f, 1f)

            if (isVoiceNow) {
                if (!userSpeakingTurnActive) {
                    userSpeakingTurnActive = true
                    consecutiveSpeechOnsetFrames = 0
                    turnStartedAtMs = nowMs
                    isUserSpeakingNow.set(true)
                    suppressedModelTurnUntilNewInput.set(false)
                    awaitingReplySinceMs.set(0L)
                    reNudgedThisTurn = false
                    turnLowBandwidthMode = lowBandwidthMode
                    val hasKeys = GeminiKeyRotator.hasAnyConfiguredKeys(cachedMergedGeminiKeys)
                    turnUsingAacBridge = turnLowBandwidthMode && hasKeys
                    slowTurnPcmBuffer.reset()
                    while (preRollQueue.isNotEmpty()) {
                        val pre = preRollQueue.removeFirst()
                        if (turnUsingAacBridge) {
                            slowTurnPcmBuffer.write(pre)
                        } else {
                            runCatching { session.sendAudioPcm(pre, INPUT_SAMPLE_RATE) }
                        }
                    }
                }

                // Safety cap so continuous audio never locks a single turn indefinitely (9.5s on 2G/3G bridge, 14s on fast WS)
                val maxTurnDurationMs = if (turnUsingAacBridge) 9_500L else 14_000L
                if (nowMs - turnStartedAtMs >= maxTurnDurationMs || (turnUsingAacBridge && slowTurnPcmBuffer.size() >= 288_000)) {
                    userSpeakingTurnActive = false
                    consecutiveSpeechOnsetFrames = 0
                    isUserSpeakingNow.set(false)
                    preRollQueue.clear()
                    if (turnUsingAacBridge) {
                        turnUsingAacBridge = false
                        lastTurnUsedAacTextBridge = true
                        val capturedPcm = slowTurnPcmBuffer.toByteArray()
                        slowTurnPcmBuffer.reset()
                        commitSlowTurnAudioBridge(capturedPcm, nowMs)
                    } else {
                        lastTurnUsedAacTextBridge = false
                        runCatching {
                            session.sendAudioPcm(silentTailFrame, INPUT_SAMPLE_RATE)
                            session.sendAudioStreamEnd()
                        }
                        awaitingReplySinceMs.set(nowMs)
                    }
                    adaptiveNoiseFloor = (adaptiveNoiseFloor * 0.75f + rawRms * 0.25f).coerceIn(0.0018f, 0.040f)
                    continue
                }

                lastSpeechAtMs = nowMs
                val level = visualSpeechLevel.coerceIn(0.18f, 1f)
                AiMasterAssistantBridge.updateState {
                    it.copy(isListening = true, voiceLevel = level)
                }
                val enhanced = applySoftVoiceGain(chunk, rawRms, adaptiveNoiseFloor, isSpeechFrame = true)
                if (turnUsingAacBridge) {
                    slowTurnPcmBuffer.write(enhanced)
                } else {
                    runCatching {
                        session.sendAudioPcm(enhanced, INPUT_SAMPLE_RATE)
                    }.onFailure { t ->
                        Log.w(LIVE_TAG, "Mic send failed: ${t.message}")
                    }
                }
            } else {
                // Track ambient floor only when quiet (never pollute floor during onset spikes)
                if (!userSpeakingTurnActive && !rawExceedsThreshold) {
                    val adaptRate = if (rawRms > adaptiveNoiseFloor) 0.04f else 0.14f
                    adaptiveNoiseFloor = (adaptiveNoiseFloor * (1f - adaptRate) + rawRms * adaptRate)
                        .coerceIn(0.0016f, 0.040f)
                }

                if (userSpeakingTurnActive) {
                    val silentForMs = nowMs - lastSpeechAtMs
                    // Gemini AI Live instant turn-taking: 260ms on normal links, 360ms on genuinely slow 2G/3G
                    val endSilenceMs = if (turnLowBandwidthMode) 360L else 260L
                    if (silentForMs < endSilenceMs) {
                        val enhancedPause = applySoftVoiceGain(chunk, rawRms, adaptiveNoiseFloor, isSpeechFrame = false)
                        if (turnUsingAacBridge) {
                            slowTurnPcmBuffer.write(enhancedPause)
                        } else {
                            runCatching { session.sendAudioPcm(enhancedPause, INPUT_SAMPLE_RATE) }
                        }
                        AiMasterAssistantBridge.updateState {
                            it.copy(isListening = true, voiceLevel = (visualSpeechLevel * 0.85f).coerceIn(0.10f, 0.5f))
                        }
                    } else {
                        userSpeakingTurnActive = false
                        consecutiveSpeechOnsetFrames = 0
                        isUserSpeakingNow.set(false)
                        preRollQueue.clear()
                        if (turnUsingAacBridge) {
                            turnUsingAacBridge = false
                            lastTurnUsedAacTextBridge = true
                            val capturedPcm = slowTurnPcmBuffer.toByteArray()
                            slowTurnPcmBuffer.reset()
                            commitSlowTurnAudioBridge(capturedPcm, nowMs)
                        } else {
                            lastTurnUsedAacTextBridge = false
                            runCatching {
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
                    }
                } else {
                    // Keep 400ms Whisper-Boost pre-roll locally in RAM so whispered opening words start at 8.5x clarity
                    if (preRollQueue.size >= 8) preRollQueue.removeFirst()
                    preRollQueue.addLast(
                        applySoftVoiceGain(
                            chunk,
                            rawRms,
                            adaptiveNoiseFloor,
                            isSpeechFrame = rawRms >= adaptiveNoiseFloor * 1.12f
                        )
                    )

                    val waitStart = awaitingReplySinceMs.get()
                    if (waitStart > 0L && !isModelTurnActive.get() && !lastTurnUsedAacTextBridge &&
                        (nowMs - waitStart) >= 750L && !reNudgedThisTurn
                    ) {
                        reNudgedThisTurn = true
                        runCatching { session.sendAudioStreamEnd() }
                    } else if (waitStart > 0L && (nowMs - waitStart) >= (if (lowBandwidthMode) 12_000L else 6_000L)) {
                        awaitingReplySinceMs.set(0L)
                        reNudgedThisTurn = false
                    }

                    AiMasterAssistantBridge.updateState {
                        it.copy(
                            isListening = true,
                            voiceLevel = visualSpeechLevel.coerceIn(0.03f, 0.45f)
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
                        if (evt.pcmAudioChunks.isNotEmpty() || !evt.outputTranscript.isNullOrBlank()) {
                            awaitingReplySinceMs.set(0L)
                            isSlowTurnBridging = false
                            isModelTurnActive.set(true)
                        }
                        if (evt.interrupted) {
                            isModelTurnActive.set(false)
                            suppressedModelTurnUntilNewInput.set(false)
                            bargeInFlushed.set(true)
                            flushPlaybackImmediately()
                        } else if (evt.pcmAudioChunks.isNotEmpty() && !suppressedModelTurnUntilNewInput.get()) {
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
                            isModelTurnActive.set(false)
                            isSlowTurnBridging = false
                            suppressedModelTurnUntilNewInput.set(false)
                            awaitingReplySinceMs.set(0L)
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
                            AiMasterAssistantBridge.updateState { cur ->
                                cur.copy(
                                    liveStatusText = when {
                                        cur.isMicMuted -> "🔇 মাইক মিউট আছে"
                                        isLowBandwidthNetwork() -> "⚡ 2G/3G হাই-ফ্রিকোয়েন্সি মোড লাইভ"
                                        cur.isScreenSharing -> "🎙️ মাইক ও স্ক্রিন শেয়ারিং লাইভ"
                                        else -> "🎙️ মাইক লাইভ (স্ক্রিন শেয়ার বন্ধ)"
                                    }
                                )
                            }
                        }
                    }

                    is LiveTransportEvent.ToolCall -> {
                        awaitingReplySinceMs.set(0L)
                        isSlowTurnBridging = false
                        isModelTurnActive.set(true)
                        suppressedModelTurnUntilNewInput.set(false)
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
                            // Fire-and-forget screenshot (448px on 2G/3G) so voice reply NEVER stalls
                            serviceScope.launch {
                                delay(220L)
                                if (isSessionRunning.get() && isScreenSharing.get()) {
                                    val slowNet = isLowBandwidthNetwork()
                                    val (freshJpeg, _, _) = JarvisAccessibilityBridge.captureLiveScreenJpeg(
                                        maxDimPx = if (slowNet) 448 else 768
                                    )
                                    if (freshJpeg != null && freshJpeg.isNotEmpty()) {
                                        session.sendImageFrameJpeg(
                                            freshJpeg,
                                            maxQueueBytes = if (slowNet) 8_000L else 115_000L
                                        )
                                    }
                                }
                            }
                        }
                    }

                    is LiveTransportEvent.GoAway -> {
                        Log.w(LIVE_TAG, "Gemini Live GoAway: ${evt.reason}")
                        if (isSessionRunning.get()) {
                            attemptSeamlessReconnect("GoAway: ${evt.reason}")
                        }
                        return
                    }

                    is LiveTransportEvent.Disconnected -> {
                        Log.w(LIVE_TAG, "Gemini Live disconnected: ${evt.error}")
                        if (isSessionRunning.get()) {
                            attemptSeamlessReconnect(evt.error ?: "Socket closed")
                        }
                        return
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(LIVE_TAG, "Receive loop error: ${t.message}")
            if (isSessionRunning.get() && activeSession === session) {
                attemptSeamlessReconnect("Receive error: ${t.message}")
            }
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
                val isInstantOneShot = upperType in setOf(
                    "YOUTUBE_SEARCH",
                    "YOUTUBE_PLAY",
                    "WEB_SEARCH",
                    "OPEN_URL",
                    "CLEAR_RAM",
                    "CLEAR_NOTIFICATIONS",
                    "TAKE_SCREENSHOT",
                    "VOLUME_UP",
                    "VOLUME_DOWN",
                    "VOLUME_MUTE",
                    "RINGER_MODE",
                    "WIFI_SETTINGS",
                    "BLUETOOTH_SETTINGS",
                    "SYSTEM_SETTINGS",
                    "FLASHLIGHT_ON",
                    "FLASHLIGHT_OFF",
                    "OPEN_ACCESSIBILITY_SETTINGS"
                )
                if (upperType in setOf("OPEN_APP", "YOUTUBE_SEARCH", "YOUTUBE_PLAY", "OPEN_URL", "WEB_SEARCH")) {
                    // Automatically minimize floating bar to sleek top-right orb so launched app is 100% unobstructed
                    AiMasterAssistantBridge.setOverlayExpanded(false)
                }
                if (upperType in setOf("TYPE_TEXT", "TAP_ELEMENT", "OPEN_APP", "WEB_SEARCH", "OPEN_URL")) {
                    // Arm 45s Proactive Result Observer so created photos / finished ChatGPT/App outputs get auto-narrated!
                    proactiveWatchUntilMs = System.currentTimeMillis() + 45_000L
                    proactiveSawGeneratingState = false
                    proactiveTargetPackage = JarvisAccessibilityBridge.getForegroundPackageName()
                    lastAutoNarratedFingerprint = 0L
                }
                if (upperType == "OPEN_APP") {
                    // Wait cleanly up to ~700ms until the launched app actually appears in foreground
                    val prevPkg = JarvisAccessibilityBridge.getForegroundPackageName()
                    for (attempt in 0 until 5) {
                        delay(140L)
                        val curPkg = JarvisAccessibilityBridge.getForegroundPackageName()
                        if (curPkg.isNotBlank() && curPkg != prevPkg && curPkg != packageName) {
                            proactiveTargetPackage = curPkg
                            break
                        }
                    }
                } else if (!isInstantOneShot) {
                    delay(180L)
                }

                if (!isInstantOneShot && JarvisAccessibilityBridge.state.value.isOperational) {
                    val updated = screenController.readScreenDetailsJson(maxElements = 36, maxTextChars = 1_400)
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
        var stableDeltaCount = 0
        var baselineActionFingerprint = 0L

        while (isSessionRunning.get() && serviceScope.isActive) {
            if (!isScreenSharing.get()) {
                delay(400L)
                continue
            }
            // Yield screen-frame bandwidth while user is talking, slow-net AAC bridging, or awaiting an instant reply
            if (isUserSpeakingNow.get() || isSlowTurnBridging || isModelTurnActive.get() || awaitingReplySinceMs.get() > 0L) {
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

            val slowNet = isLowBandwidthNetwork()
            if (a11yState.isOperational) {
                val (jpeg, _, _) = JarvisAccessibilityBridge.captureLiveScreenJpeg(
                    maxDimPx = if (slowNet) 448 else 768
                )
                if (jpeg != null && jpeg.isNotEmpty()) {
                    val fp = computeQuickFingerprint(jpeg)
                    val now = System.currentTimeMillis()
                    val changed = fp != lastFingerprint
                    val maxQueue = if (slowNet) 8_000L else 115_000L
                    val minKeepaliveMs = if (slowNet) 6_500L else 5_500L
                    if (changed || (now - lastSentAtMs >= minKeepaliveMs)) {
                        if (session.sendImageFrameJpeg(jpeg, maxQueueBytes = maxQueue)) {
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

                    // Proactive Result / Created Image Auto-Narration Observer
                    val isAiCreationApp = fgPkg.contains("chatgpt", true) ||
                        fgPkg.contains("bard", true) ||
                        fgPkg.contains("claude", true) ||
                        fgPkg.contains("deepseek", true) ||
                        fgPkg.contains("meta.ai", true) ||
                        fgPkg.contains("canva", true)
                    val watchActive = now <= proactiveWatchUntilMs || isAiCreationApp
                    if (watchActive && fgPkg != packageName && fgPkg != "com.android.systemui") {
                        if (baselineActionFingerprint == 0L) {
                            baselineActionFingerprint = fp
                        }
                        val snapText = runCatching {
                            JarvisAccessibilityBridge.getRecentExternalScreenSnapshot(maxAgeMs = 8_000L)?.extractedText.orEmpty()
                        }.getOrDefault("")
                        val lowerSnap = snapText.lowercase(Locale.ROOT)
                        val isStillGenerating = lowerSnap.contains("generating") ||
                            lowerSnap.contains("creating image") ||
                            lowerSnap.contains("stop generating") ||
                            lowerSnap.contains("thinking") ||
                            lowerSnap.contains("তৈরি হচ্ছে")

                        if (isStillGenerating) {
                            proactiveSawGeneratingState = true
                            stableDeltaCount = 0
                        } else if (!changed && fp != baselineActionFingerprint && fp != lastAutoNarratedFingerprint) {
                            stableDeltaCount++
                            // When a newly generated image or output settles after generation/action, auto-narrate it!
                            val thresholdTicks = if (proactiveSawGeneratingState) 1 else 2
                            if (stableDeltaCount >= thresholdTicks &&
                                !isJarvisPlayingAudio.get() &&
                                !isModelTurnActive.get() &&
                                !isSlowTurnBridging &&
                                !isUserSpeakingNow.get() &&
                                awaitingReplySinceMs.get() == 0L
                            ) {
                                lastAutoNarratedFingerprint = fp
                                baselineActionFingerprint = fp
                                proactiveSawGeneratingState = false
                                proactiveWatchUntilMs = 0L
                                stableDeltaCount = 0
                                session.sendImageFrameJpeg(jpeg, maxQueueBytes = maxQueue)
                                session.sendTextTurn(
                                    "স্ক্রিনে নতুন তৈরি হওয়া ফটো বা অ্যাপের ফলাফল দেখা যাচ্ছে। স্যারকে না বলতেই স্বয়ংক্রিয়ভাবে এখন স্ক্রিনে যে ছবি, লেখা বা ফলাফল তৈরি হয়েছে তার সম্পূর্ণ ডিটেলস (রঙ, দৃশ্য, লেখা ও কী কী আছে) পরিষ্কার শুদ্ধ বাংলায় বলে শোনাও। আর যদি সাধারণ হোম/ফাঁকা স্ক্রিন হয় তবে সংক্ষেপে চুপ থাকো।"
                                )
                            }
                        } else if (changed) {
                            stableDeltaCount = 0
                        }
                    } else {
                        baselineActionFingerprint = 0L
                        stableDeltaCount = 0
                    }
                }
            }

            val loopDelay = when {
                System.currentTimeMillis() <= proactiveWatchUntilMs -> if (slowNet) 1_600L else 1_100L
                slowNet -> 2_600L
                else -> 1_600L
            }
            delay(loopDelay)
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
                val gapLimitMs = if (isModelTurnActive.get()) 680L else 360L
                val waitMs = if (isJarvisPlayingAudio.get()) gapLimitMs else 250L
                val nextChunk = kotlinx.coroutines.withTimeoutOrNull(waitMs) {
                    channel.receiveCatching().getOrNull()
                }
                if (nextChunk == null) {
                    if (channel.isClosedForReceive) break
                    if (isJarvisPlayingAudio.get() && System.currentTimeMillis() - lastChunkAtMs >= gapLimitMs) {
                        isJarvisPlayingAudio.set(false)
                        playbackEndedAtMs.set(System.currentTimeMillis())
                        AiMasterAssistantBridge.setJarvisSpeaking(false)
                        abandonVoiceAudioFocus()
                    }
                    continue
                }
                if (bargeInFlushed.get()) continue
                if (isSpeakerMuted.get()) {
                    if (isJarvisPlayingAudio.compareAndSet(true, false)) {
                        AiMasterAssistantBridge.setJarvisSpeaking(false)
                        abandonVoiceAudioFocus()
                    }
                    continue
                }

                if (track.state == AudioTrack.STATE_INITIALIZED) {
                    if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                        runCatching { track.play() }
                    }
                    if (isJarvisPlayingAudio.compareAndSet(false, true)) {
                        playbackStartedAtMs.set(System.currentTimeMillis())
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
            .setContentTitle("Live with JARVIS 2.0")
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
        slowTurnBridgeJob?.cancel()
        slowTurnBridgeJob = null
        isSlowTurnBridging = false
        observedCongestionSlowLink = false
        sessionJob?.cancel()
        runCatching { playbackChannel?.close() }
        playbackChannel = null
        runCatching { activeSession?.close() }
        activeSession = null
        synchronized(audioRecordLock) { releaseAudioRecordLocked() }
        abandonVoiceAudioFocus()
        releaseWakeLock()
        sessionStartedAtMs = 0L
        proactiveWatchUntilMs = 0L
        isReconnecting.set(false)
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
        isReconnecting.set(false)
        runCatching { playbackChannel?.close() }
        runCatching { activeSession?.close() }
        synchronized(audioRecordLock) { releaseAudioRecordLocked() }
        abandonVoiceAudioFocus()
        releaseWakeLock()
        serviceScope.cancel()
        if (AiMasterAssistantBridge.state.value.isLiveActive) {
            AiMasterAssistantBridge.resetStopped()
        }
        super.onDestroy()
    }
}
