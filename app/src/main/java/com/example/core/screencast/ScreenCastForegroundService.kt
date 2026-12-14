package com.example.core.screencast

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.graphics.Bitmap
import android.graphics.PixelFormat
import android.hardware.display.DisplayManager
import android.hardware.display.VirtualDisplay
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.accessibility.AccessibilitySafetyShield
import com.example.core.accessibility.JarvisAccessibilityBridge
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.ai.GeminiKeyRotator
import com.example.core.ai.GroqChatClient
import com.example.core.voice.GeminiSttResult
import com.example.core.voice.JarvisWakeWordService
import com.example.core.voice.VoiceSttAudioCodec
import com.example.data.AssistantSettings
import com.example.data.JarvisPreferences
import com.example.data.PermanentKeyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.util.Locale
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs
import kotlin.math.roundToInt

private const val CAST_TAG = "ScreenCastFgSvc"
private const val CAST_CHANNEL_ID = "mark_lvii_ai_master_screencast"
private const val CAST_NOTIF_ID = 4815

/**
 * Combined `mediaProjection|microphone` Foreground Service powering Mark-LVII's
 * **AI Master — Live Screen Sharing / Casting** system.
 *
 * Deeply hardened for Xiaomi/MIUI/HyperOS & Android 12–15:
 * 1. Opens ONE continuous `AudioRecord(MIC)` session immediately while still in foreground
 *    and keeps it continuously draining across background app switches & JARVIS replies
 *    (zero background `AudioRecord` tear-down/re-open failures!).
 * 2. Avoids `VOICE_COMMUNICATION` and hardware `AcousticEchoCanceler` (which crush/mute
 *    Xiaomi/MediaTek/Qualcomm microphones by -15 to -30 dB when not in a VoIP call).
 * 3. Runs a continuous stateful 80Hz DC-blocking high-pass filter + warm-up transient skip
 *    + tightly bounded adaptive noise floor so even soft Bengali speech triggers reliably.
 * 4. Sends pure 16kHz studio-enhanced WAV to Groq Whisper + all prioritized Gemini keys
 *    (bypassing broken hardware AAC encoders) with an automatic Android `SpeechRecognizer`
 *    emergency fallback if hardware `AudioRecord` is ever blocked by another app.
 */
class ScreenCastForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())

    private var captureThread: HandlerThread? = null
    private var captureHandler: Handler? = null
    private var mediaProjection: MediaProjection? = null
    private var virtualDisplay: VirtualDisplay? = null
    private var imageReader: ImageReader? = null

    private var voiceLoopJob: Job? = null
    private var sttTurnJob: Job? = null
    @Volatile
    private var activeRecorder: AudioRecord? = null
    private val isCastingActive = AtomicBoolean(false)
    private val isMicMuted = AtomicBoolean(false)
    private val isTranscribingUtterance = AtomicBoolean(false)
    @Volatile
    private var lastFrameEncodedAtMs: Long = 0L
    @Volatile
    private var lastVoiceUiUpdateMs: Long = 0L

    private var screenWidthPx: Int = 1080
    private var screenHeightPx: Int = 2400
    private var captureWidthPx: Int = 360
    private var captureHeightPx: Int = 780

    private val sttHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(24, TimeUnit.SECONDS)
            .writeTimeout(18, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    // Autonomous fallback TTS only if MainActivity/JarvisViewModel was swiped away while casting
    private var fallbackTts: TextToSpeech? = null
    @Volatile
    private var fallbackTtsReady = false

    private val projectionCallback = object : MediaProjection.Callback() {
        override fun onStop() {
            Log.d(CAST_TAG, "MediaProjection stopped by system/user.")
            stopCastingAndSelf(errorMessage = null)
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP_CAST -> {
                stopCastingAndSelf(errorMessage = null)
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_MUTE -> {
                val nowMuted = !isMicMuted.get()
                isMicMuted.set(nowMuted)
                if (nowMuted) {
                    stopActiveRecorderOnly()
                } else {
                    ScreenCastBridge.requestMicRestart()
                }
                ScreenCastBridge.updateState {
                    it.copy(
                        isMuted = nowMuted,
                        isVoiceListening = if (nowMuted) false else it.isVoiceListening,
                        voiceLevel = if (nowMuted) 0f else it.voiceLevel,
                        liveStatusText = if (nowMuted) "🔇 মাইক মিউট আছে (আবার চালু করতে ট্যাপ)" else "🎙️ মাইক লাইভ — সরাসরি কথা বলুন"
                    )
                }
                refreshNotification()
                return START_STICKY
            }
            ACTION_RESTART_MIC -> {
                if (isCastingActive.get()) {
                    isMicMuted.set(false)
                    ScreenCastBridge.setJarvisSpeaking(false)
                    ScreenCastBridge.setExecutingAction(false)
                    ScreenCastBridge.requestMicRestart()
                    stopActiveRecorderOnly()
                    ScreenCastBridge.updateState {
                        it.copy(
                            isMuted = false,
                            errorMessage = null,
                            liveStatusText = "🔄 মাইক রিসেট হচ্ছে — বলুন..."
                        )
                    }
                    refreshNotification()
                }
                return START_STICKY
            }
            ACTION_START_CAST -> {
                startLiveScreenCastSession(intent)
                return START_STICKY
            }
            else -> {
                if (!isCastingActive.get()) {
                    stopSelf()
                    return START_NOT_STICKY
                }
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        teardownProjectionAndVoice()
        runCatching { fallbackTts?.shutdown() }
        fallbackTts = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun startLiveScreenCastSession(intent: Intent) {
        // 1) MANDATORY on Android 14/15: promote to foreground with MEDIA_PROJECTION | MICROPHONE
        //    BEFORE calling MediaProjectionManager.getMediaProjection(...)!
        val hasMicPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED

        if (!promoteToForegroundSafely(includeMic = hasMicPerm)) {
            stopCastingAndSelf("ফোরগ্রাউন্ড স্ক্রিন কাস্টিং সার্ভিস চালু করা যায়নি।")
            return
        }

        val grant = ScreenCastBridge.consumePendingProjectionGrant()
        val resultCode = grant?.resultCode ?: intent.getIntExtra(EXTRA_RESULT_CODE, Activity.RESULT_CANCELED)
        val resultData: Intent? = grant?.data ?: if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            intent.getParcelableExtra(EXTRA_RESULT_DATA, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            intent.getParcelableExtra(EXTRA_RESULT_DATA)
        }

        if (resultCode != Activity.RESULT_OK || resultData == null) {
            stopCastingAndSelf("স্ক্রিন শেয়ারিংয়ের অনুমতি পাওয়া যায়নি—আবার চালু করুন।")
            return
        }

        teardownProjectionAndVoice()
        JarvisWakeWordService.releaseMicrophoneSync(this)

        ScreenCastBridge.updateState {
            it.copy(
                isConnecting = true,
                isCasting = false,
                isMuted = false,
                errorMessage = null,
                liveStatusText = "📡 লাইভ স্ক্রিন শেয়ারিং কানেক্ট হচ্ছে..."
            )
        }
        isMicMuted.set(false)
        isTranscribingUtterance.set(false)

        try {
            val mpm = getSystemService(Context.MEDIA_PROJECTION_SERVICE) as? MediaProjectionManager
            val projection = mpm?.getMediaProjection(resultCode, resultData)
            if (projection == null) {
                stopCastingAndSelf("MediaProjection তৈরি করা যায়নি—আবার চেষ্টা করুন।")
                return
            }

            mediaProjection = projection
            // Mandatory Android 14+ requirement: register callback BEFORE creating VirtualDisplay
            projection.registerCallback(projectionCallback, mainHandler)

            val metrics = resources.displayMetrics
            screenWidthPx = metrics.widthPixels.coerceAtLeast(360)
            screenHeightPx = metrics.heightPixels.coerceAtLeast(640)
            val densityDpi = metrics.densityDpi.coerceAtLeast(160)

            // Scale longest side to 720px so text/buttons stay crystal clear while JPEG stays ~35KB!
            val maxDim = 720f
            val scale = (maxDim / maxOf(screenWidthPx, screenHeightPx).toFloat()).coerceAtMost(1f)
            captureWidthPx = ((screenWidthPx * scale).roundToInt() and 0xFFFE).coerceAtLeast(240)
            captureHeightPx = ((screenHeightPx * scale).roundToInt() and 0xFFFE).coerceAtLeast(420)

            val thread = HandlerThread("MarkLviiScreenCastReader").apply { start() }
            captureThread = thread
            val handler = Handler(thread.looper)
            captureHandler = handler

            val reader = ImageReader.newInstance(
                captureWidthPx,
                captureHeightPx,
                PixelFormat.RGBA_8888,
                2
            )
            imageReader = reader
            reader.setOnImageAvailableListener({ r ->
                onScreenImageAvailable(r)
            }, handler)

            virtualDisplay = projection.createVirtualDisplay(
                "MarkLviiAiMasterCast",
                captureWidthPx,
                captureHeightPx,
                densityDpi,
                DisplayManager.VIRTUAL_DISPLAY_FLAG_AUTO_MIRROR,
                reader.surface,
                null,
                handler
            )

            isCastingActive.set(true)
            ScreenCastBridge.updateState {
                it.copy(
                    isCasting = true,
                    isConnecting = false,
                    isVoiceListening = hasMicPerm,
                    errorMessage = null,
                    liveStatusText = if (hasMicPerm) {
                        "🎙️ মাইক লাইভ — সরাসরি কথা বলুন"
                    } else {
                        "🟢 স্ক্রিন শেয়ারিং চালু (মাইক পারমিশন দিন)"
                    }
                )
            }
            refreshNotification()

            if (hasMicPerm) {
                startContinuousHandsFreeVoiceEngine()
            } else {
                ScreenCastBridge.updateState {
                    it.copy(errorMessage = "মাইক্রোফোন পারমিশন নেই—অ্যাপ থেকে মাইকের অনুমতি দিন।")
                }
            }
        } catch (t: Throwable) {
            Log.e(CAST_TAG, "Failed to start MediaProjection cast: ${t.message}", t)
            stopCastingAndSelf("স্ক্রিন শেয়ারিং শুরু করতে সমস্যা হয়েছে: ${t.localizedMessage ?: "Permission required"}")
        }
    }

    private fun onScreenImageAvailable(reader: ImageReader) {
        val image = runCatching { reader.acquireLatestImage() }.getOrNull() ?: return
        try {
            if (!isCastingActive.get()) return
            val now = System.currentTimeMillis()
            val forceImmediate = ScreenCastBridge.consumeImmediateFrameRequest()
            // Capture smoothly at ~1 frame per 700ms (or immediately when user finishes speaking!)
            if (!forceImmediate && (now - lastFrameEncodedAtMs) < 700L) {
                return
            }

            // Strict Safety Shield check BEFORE touching screen pixels!
            val a11yState = JarvisAccessibilityBridge.state.value
            val fgPkg = JarvisAccessibilityBridge.getForegroundPackageName()
            val excluded = JarvisAccessibilityBridge.userExcludedPackages.value
            val shieldEval = AccessibilitySafetyShield.evaluatePackage(fgPkg, null, excluded)
            if (a11yState.safetyShieldActive || shieldEval.isBlocked) {
                ScreenCastBridge.clearLatestScreenFrame()
                ScreenCastBridge.updateState {
                    it.copy(
                        safetyShieldPaused = true,
                        safetyShieldReason = a11yState.safetyShieldReason.ifBlank { shieldEval.reason },
                        currentForegroundPackage = fgPkg,
                        liveStatusText = "🛡️ সেফটি শিল্ড: পেমেন্ট/পাসওয়ার্ড স্ক্রিন সুরক্ষিত"
                    )
                }
                return
            }

            val planes = image.planes
            if (planes.isEmpty()) return
            val buffer = planes[0].buffer ?: return
            val pixelStride = planes[0].pixelStride
            val rowStride = planes[0].rowStride
            val imgW = image.width
            val imgH = image.height
            if (imgW <= 0 || imgH <= 0 || pixelStride <= 0) return

            val rowPadding = rowStride - pixelStride * imgW
            val bitmapWidth = imgW + rowPadding / pixelStride
            val rawBitmap = Bitmap.createBitmap(bitmapWidth, imgH, Bitmap.Config.ARGB_8888)
            rawBitmap.copyPixelsFromBuffer(buffer)

            val croppedBitmap = if (bitmapWidth != imgW) {
                Bitmap.createBitmap(rawBitmap, 0, 0, imgW, imgH).also {
                    rawBitmap.recycle()
                }
            } else {
                rawBitmap
            }

            val baos = ByteArrayOutputStream(42_000)
            croppedBitmap.compress(Bitmap.CompressFormat.JPEG, 72, baos)
            croppedBitmap.recycle()

            val jpeg = baos.toByteArray()
            if (jpeg.isNotEmpty()) {
                lastFrameEncodedAtMs = now
                ScreenCastBridge.updateLatestScreenFrame(
                    jpeg = jpeg,
                    screenWidthPx = screenWidthPx,
                    screenHeightPx = screenHeightPx,
                    packageName = fgPkg
                )
                if (ScreenCastBridge.state.value.safetyShieldPaused) {
                    ScreenCastBridge.updateState {
                        it.copy(
                            safetyShieldPaused = false,
                            safetyShieldReason = "",
                            liveStatusText = if (it.isJarvisSpeaking) {
                                "🔊 JARVIS AI Master বলছে..."
                            } else if (it.isMuted) {
                                "🔇 মাইক মিউট আছে"
                            } else {
                                "🎙️ মাইক লাইভ — সরাসরি কথা বলুন"
                            }
                        )
                    }
                }
            }
        } catch (t: Throwable) {
            Log.w(CAST_TAG, "Frame capture skipped safely: ${t.message}")
        } finally {
            runCatching { image.close() }
        }
    }

    /**
     * Ensures the Android audio HAL is in clean `MODE_NORMAL` and hardware mic isn't muted
     * before acquiring our persistent `AudioRecord` stream.
     */
    private fun prepareCleanAudioRouting() {
        runCatching {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            if (am.mode == AudioManager.MODE_IN_COMMUNICATION) {
                am.mode = AudioManager.MODE_NORMAL
            }
            if (am.isMicrophoneMute) {
                am.isMicrophoneMute = false
            }
        }
    }

    /**
     * Persistent, zero-beep, Xiaomi/MIUI/Android-14+ hardened continuous voice capture loop.
     *
     * Key design guarantee:
     * - Opens ONE persistent `AudioRecord(MIC)` right as casting begins (while in foreground)
     *   and keeps it continuously draining across background app switches and JARVIS TTS replies!
     * - Never destroys/re-opens `AudioRecord` every 10s or after every reply, which completely
     *   eliminates MIUI/Android 14 background mic zeroing!
     * - Uses a continuous stateful 80Hz high-pass filter to remove Xiaomi mic DC offset & rumble
     *   so soft Bengali speech triggers cleanly every single time.
     */
    @SuppressLint("MissingPermission")
    private fun startContinuousHandsFreeVoiceEngine() {
        voiceLoopJob?.cancel()
        voiceLoopJob = serviceScope.launch {
            val sampleRate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3_200)

            // CRITICAL: Prefer pure MIC FIRST (never VOICE_COMMUNICATION + AEC, which crushes
            // Xiaomi/Redmi/MTK/Qualcomm mics by -15 to -30 dB when not in a VoIP call!).
            val sourcePairs = buildList {
                add(MediaRecorder.AudioSource.MIC to "MIC")
                add(MediaRecorder.AudioSource.VOICE_RECOGNITION to "VOICE_REC")
                add(MediaRecorder.AudioSource.DEFAULT to "DEFAULT")
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                    add(MediaRecorder.AudioSource.UNPROCESSED to "UNPROCESSED")
                }
            }

            var sourceIdx = 0
            var allSourcesDeadCycles = 0

            while (isActive && isCastingActive.get()) {
                try {
                    if (isMicMuted.get()) {
                        ScreenCastBridge.updateState {
                            it.copy(isVoiceListening = false, voiceLevel = 0f)
                        }
                        delay(250L)
                        continue
                    }

                    prepareCleanAudioRouting()
                    val (audioSource, sourceLabel) = sourcePairs[sourceIdx % sourcePairs.size]
                    val recorder = runCatching {
                        AudioRecord(
                            audioSource,
                            sampleRate,
                            AudioFormat.CHANNEL_IN_MONO,
                            AudioFormat.ENCODING_PCM_16BIT,
                            minBuf * 3
                        )
                    }.getOrNull()

                    if (recorder == null || recorder.state != AudioRecord.STATE_INITIALIZED) {
                        recorder?.release()
                        sourceIdx = (sourceIdx + 1) % sourcePairs.size
                        allSourcesDeadCycles++
                        if (allSourcesDeadCycles >= sourcePairs.size) {
                            allSourcesDeadCycles = 0
                            tryAndroidSpeechRecognizerFallbackCycle()
                            delay(500L)
                        } else {
                            delay(100L)
                        }
                        continue
                    }

                    activeRecorder = recorder
                    var sourceProducedDeadZeros = false
                    var sourceReceivedAnyAudio = false

                    try {
                        recorder.startRecording()
                        if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                            sourceProducedDeadZeros = true
                        } else {
                            Log.i(CAST_TAG, "Persistent ScreenCast mic ACTIVE on source=$sourceLabel")
                            ScreenCastBridge.updateState {
                                it.copy(
                                    activeMicSource = sourceLabel,
                                    errorMessage = null,
                                    isVoiceListening = !it.isJarvisSpeaking && !it.isExecutingAction && !it.isMuted,
                                    liveStatusText = when {
                                        it.isJarvisSpeaking -> "🔊 JARVIS AI Master বলছে..."
                                        it.isExecutingAction -> "⚡ কাজ চলছে..."
                                        it.isMuted -> "🔇 মাইক মিউট আছে"
                                        else -> "🎙️ মাইক লাইভ — সরাসরি কথা বলুন"
                                    }
                                )
                            }

                            val frame = ByteArray(2_560) // 80ms @ 16kHz PCM16
                            val preRoll = ArrayDeque<ByteArray>(7) // ~480ms pre-roll (never clips 1st syllable!)
                            val onsetBuf = ArrayList<ByteArray>(3)
                            val speechBuf = ByteArrayOutputStream(128_000)

                            // Stateful ~80Hz DC-blocking high-pass filter (eliminates Xiaomi mic DC offset!)
                            var hpPrevX = 0f
                            var hpPrevY = 0f

                            var warmupFrames = 0
                            var calibrationFrames = 0
                            var ambientFloor = 0.0032f
                            var zeroFrames = 0
                            var speechStarted = false
                            var speechFrames = 0
                            var silenceAfterSpeechFrames = 0
                            var peakRms = 0f
                            var wasPausedLastFrame = false

                            fun clearCaptureBuffers() {
                                preRoll.clear()
                                onsetBuf.clear()
                                speechBuf.reset()
                                speechStarted = false
                                speechFrames = 0
                                silenceAfterSpeechFrames = 0
                                peakRms = 0f
                            }

                            fun applyContinuousHighPass(pcm: ByteArray, length: Int) {
                                val count = length / 2
                                var i = 0
                                while (i < count) {
                                    val lo = pcm[i * 2].toInt() and 0xFF
                                    val hi = pcm[i * 2 + 1].toInt()
                                    val x = ((hi shl 8) or lo).toShort().toFloat()
                                    val y = 0.965f * (hpPrevY + x - hpPrevX)
                                    hpPrevX = x
                                    hpPrevY = y
                                    val clamped = y.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                                    pcm[i * 2] = (clamped and 0xFF).toByte()
                                    pcm[i * 2 + 1] = ((clamped shr 8) and 0xFF).toByte()
                                    i++
                                }
                            }

                            while (isActive && isCastingActive.get() && !isMicMuted.get()) {
                                if (ScreenCastBridge.consumeMicRestartRequest()) {
                                    Log.i(CAST_TAG, "Manual mic restart requested — reopening AudioRecord")
                                    break
                                }

                                val nowMs = System.currentTimeMillis()
                                val curState = ScreenCastBridge.state.value

                                // Safety watchdogs so speaking/executing flags can NEVER deadlock the mic!
                                val speakSince = ScreenCastBridge.jarvisSpeakingSinceMs
                                if (curState.isJarvisSpeaking && speakSince > 0L && (nowMs - speakSince) > 28_000L) {
                                    Log.w(CAST_TAG, "Speaking watchdog cleared stale isJarvisSpeaking after 28s")
                                    ScreenCastBridge.setJarvisSpeaking(false)
                                }
                                val execSince = ScreenCastBridge.executingActionSinceMs
                                if (curState.isExecutingAction && execSince > 0L && (nowMs - execSince) > 24_000L) {
                                    Log.w(CAST_TAG, "Action watchdog cleared stale isExecutingAction after 24s")
                                    ScreenCastBridge.setExecutingAction(false)
                                }

                                val read = runCatching { recorder.read(frame, 0, frame.size) }.getOrDefault(-1)
                                if (read <= 0) {
                                    zeroFrames++
                                    if (zeroFrames >= 12) {
                                        sourceProducedDeadZeros = true
                                        break
                                    }
                                    delay(16L)
                                    continue
                                }

                                // Check raw hardware activity BEFORE filtering to detect OS-zeroed mic HAL
                                var rawMaxAbs = 0
                                var rIdx = 0
                                while (rIdx + 1 < read) {
                                    val lo = frame[rIdx].toInt() and 0xFF
                                    val hi = frame[rIdx + 1].toInt()
                                    val v = abs(((hi shl 8) or lo).toShort().toInt())
                                    if (v > rawMaxAbs) rawMaxAbs = v
                                    rIdx += 8
                                }

                                if (rawMaxAbs <= 10) {
                                    zeroFrames++
                                    if (zeroFrames >= 24 && !speechStarted) {
                                        Log.w(CAST_TAG, "Source $sourceLabel yielded 24 dead-zero frames — cycling source")
                                        sourceProducedDeadZeros = true
                                        break
                                    }
                                } else {
                                    zeroFrames = 0
                                    sourceReceivedAnyAudio = true
                                    allSourcesDeadCycles = 0
                                }

                                // Discard first 4 hardware power-on frames (~320ms) to skip DC pop spikes!
                                if (warmupFrames < 4) {
                                    warmupFrames++
                                    continue
                                }

                                // Keep draining quietly while JARVIS speaks (+650ms echo tail), executes, or transcribes!
                                val freshState = ScreenCastBridge.state.value
                                val inEchoTail = ScreenCastBridge.lastJarvisSpeechEndedAtMs > 0L &&
                                    (nowMs - ScreenCastBridge.lastJarvisSpeechEndedAtMs) < 650L
                                val pausedNow = freshState.isJarvisSpeaking ||
                                    freshState.isExecutingAction ||
                                    isTranscribingUtterance.get() ||
                                    inEchoTail

                                if (pausedNow) {
                                    if (!wasPausedLastFrame || speechStarted) {
                                        clearCaptureBuffers()
                                        ScreenCastBridge.updateState {
                                            it.copy(isVoiceListening = false, voiceLevel = 0f)
                                        }
                                    }
                                    wasPausedLastFrame = true
                                    continue
                                }

                                if (wasPausedLastFrame) {
                                    wasPausedLastFrame = false
                                    clearCaptureBuffers()
                                    // Recalibrate quickly over 2 clean post-speech frames
                                    calibrationFrames = 0
                                    ScreenCastBridge.updateState {
                                        it.copy(
                                            isVoiceListening = true,
                                            liveStatusText = "🎙️ মাইক লাইভ — সরাসরি কথা বলুন"
                                        )
                                    }
                                }

                                // Copy & run continuous 80Hz DC-blocking high-pass filter!
                                val chunk = frame.copyOf(read)
                                applyContinuousHighPass(chunk, read)
                                val rms = VoiceSttAudioCodec.computePcm16Rms(chunk)

                                // Update live mic waveform meter smoothly (~12 FPS)
                                if (nowMs - lastVoiceUiUpdateMs >= 80L) {
                                    lastVoiceUiUpdateMs = nowMs
                                    val visualAmp = ((rms - ambientFloor * 0.55f) / 0.048f).coerceIn(0.06f, 1f)
                                    ScreenCastBridge.updateState {
                                        it.copy(isVoiceListening = true, voiceLevel = visualAmp)
                                    }
                                }

                                // Brief 2-frame (~160ms) noise-floor calibration with tight 0.018f ceiling!
                                if (calibrationFrames < 2 && !speechStarted) {
                                    calibrationFrames++
                                    ambientFloor = if (calibrationFrames == 1) {
                                        rms.coerceIn(0.0012f, 0.018f)
                                    } else {
                                        (ambientFloor * 0.55f + rms * 0.45f).coerceIn(0.0012f, 0.018f)
                                    }
                                    if (preRoll.size >= 5) preRoll.removeFirst()
                                    preRoll.addLast(chunk)
                                    continue
                                }

                                if (!speechStarted) {
                                    // Clean noise-immune human speech trigger (ignores clicks/taps/hum, catches real voice fast!)
                                    val startThreshold = maxOf(
                                        ambientFloor * 1.65f,
                                        ambientFloor + 0.0060f,
                                        0.0065f
                                    )
                                    if (rms >= startThreshold) {
                                        onsetBuf.add(chunk)
                                        if (onsetBuf.size >= 3) { // 240ms clean human voice onset (zero accidental clicks!)
                                            speechStarted = true
                                            peakRms = rms
                                            speechBuf.reset()
                                            for (f in preRoll) speechBuf.write(f)
                                            for (f in onsetBuf) speechBuf.write(f)
                                            speechFrames = preRoll.size + onsetBuf.size
                                            silenceAfterSpeechFrames = 0
                                            preRoll.clear()
                                            onsetBuf.clear()
                                            ScreenCastBridge.updateState {
                                                it.copy(liveStatusText = "🗣️ আপনার কথা শুনছি...")
                                            }
                                        }
                                    } else {
                                        if (onsetBuf.isNotEmpty() && rms < startThreshold * 0.72f) {
                                            onsetBuf.clear()
                                        }
                                        if (preRoll.size >= 5) preRoll.removeFirst()
                                        preRoll.addLast(chunk)
                                        // Smoothly track ambient room floor while staying strictly <= 0.018f
                                        ambientFloor = (ambientFloor * 0.90f + rms * 0.10f).coerceIn(0.0012f, 0.018f)
                                    }
                                } else {
                                    speechBuf.write(chunk)
                                    speechFrames++
                                    if (rms > peakRms) peakRms = rms

                                    val stopThreshold = maxOf(
                                        ambientFloor * 1.30f,
                                        ambientFloor + 0.0035f,
                                        peakRms * 0.24f
                                    )
                                    if (rms < stopThreshold) {
                                        silenceAfterSpeechFrames++
                                    } else {
                                        silenceAfterSpeechFrames = 0
                                    }

                                    // Ultra-snappy ~560ms end-of-speech pause (7 frames) or max ~11s utterance (138 frames)
                                    val minSpeechMet = speechFrames >= 8
                                    if ((minSpeechMet && silenceAfterSpeechFrames >= 7) || speechFrames >= 138) {
                                        val capturedPcm = speechBuf.toByteArray()
                                        val capturedPeak = peakRms
                                        val capturedFloor = ambientFloor
                                        clearCaptureBuffers()
                                        // Reject faint ambient noise bursts before ever touching the network!
                                        val isRealVoice = capturedPcm.size >= 6_400 &&
                                            capturedPeak >= maxOf(capturedFloor * 1.95f, 0.0105f)
                                        if (isRealVoice) {
                                            dispatchCapturedUtteranceFast(capturedPcm)
                                        } else {
                                            ScreenCastBridge.updateState {
                                                it.copy(liveStatusText = "🎙️ মাইক লাইভ — সরাসরি কথা বলুন")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (t: Throwable) {
                        Log.w(CAST_TAG, "Persistent mic source $sourceLabel error: ${t.message}")
                        sourceProducedDeadZeros = true
                    } finally {
                        if (activeRecorder === recorder) activeRecorder = null
                        runCatching {
                            if (recorder.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                                recorder.stop()
                            }
                        }
                        runCatching { recorder.release() }
                    }

                    if (!isCastingActive.get()) break

                    if (sourceProducedDeadZeros) {
                        sourceIdx = (sourceIdx + 1) % sourcePairs.size
                        if (!sourceReceivedAnyAudio) {
                            allSourcesDeadCycles++
                            if (allSourcesDeadCycles >= sourcePairs.size) {
                                allSourcesDeadCycles = 0
                                Log.w(CAST_TAG, "All AudioRecord sources yielded silence — invoking SpeechRecognizer fallback!")
                                tryAndroidSpeechRecognizerFallbackCycle()
                                delay(450L)
                            } else {
                                delay(120L)
                            }
                        } else {
                            delay(250L)
                        }
                    } else {
                        delay(180L)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w(CAST_TAG, "Voice engine outer guard: ${t.message}")
                    delay(600L)
                }
            }
        }
    }

    /**
     * FAST 1-SHOT AUDIO DISPATCH:
     * When ViewModel is attached (normal mode), skips separate Groq Whisper STT completely
     * and dispatches the crisp 16kHz PCM16 + live screenshot directly into `AiMasterScreenController`
     * for ONE SINGLE multimodal Gemini 2.5 Flash Audio+Vision call (`thinkingBudget = 0`).
     * Eliminates 8–14s delay AND eliminates Whisper English hallucinations!
     */
    private fun dispatchCapturedUtteranceFast(pcm16: ByteArray) {
        if (!isTranscribingUtterance.compareAndSet(false, true)) return
        // Trigger an immediate fresh screen frame right as the user finishes speaking!
        ScreenCastBridge.requestImmediateFrameCapture()
        ScreenCastBridge.updateState {
            it.copy(
                isVoiceListening = false,
                voiceLevel = 0f,
                liveStatusText = "⚡ AI Master শুনছে ও দেখছে..."
            )
        }

        sttTurnJob?.cancel()
        sttTurnJob = serviceScope.launch {
            try {
                if (isDeviceCompletelyOffline()) {
                    ScreenCastBridge.updateState {
                        it.copy(liveStatusText = "📡 ইন্টারনেট সংযোগ নেই — অফলাইন চেক করুন")
                    }
                    delay(1_200L)
                    return@launch
                }

                // FAST PATH: Send raw 16kHz PCM16 + live screenshot directly in 1 multimodal call!
                if (ScreenCastBridge.isViewModelAttached()) {
                    // Brief 80ms wait for fresh screenshot frame (if screen changed)
                    delay(80L)
                    val (jpeg, sw, sh) = ScreenCastBridge.getLatestScreenFrame()
                    val fgPkg = JarvisAccessibilityBridge.getForegroundPackageName()
                    val event = ScreenCastCommandEvent(
                        transcript = "",
                        audioPcm16 = pcm16,
                        screenJpeg = jpeg,
                        screenWidthPx = sw,
                        screenHeightPx = sh,
                        foregroundPackage = fgPkg
                    )
                    ScreenCastBridge.emitSpokenCommand(event)
                    delay(120L)
                    return@launch
                }

                // Detached-service fallback only if MainActivity/ViewModel was swiped away
                val (groqKeysRaw, geminiKeysRaw, _) = loadEffectiveKeysAndSettings()
                val sttRes = transcribeDualEngineWavFirst(
                    pcm16 = pcm16,
                    groqKeysRaw = groqKeysRaw,
                    geminiKeysRaw = geminiKeysRaw,
                    isSlowNetwork = false
                )
                if (sttRes is GeminiSttResult.Transcript && sttRes.text.trim().length >= 2) {
                    handleDetachedVoiceReply(sttRes.text.trim())
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(CAST_TAG, "Fast audio dispatch failed safely: ${t.message}")
            } finally {
                isTranscribingUtterance.set(false)
                val st = ScreenCastBridge.state.value
                if (st.isCasting && !st.isJarvisSpeaking && !st.isExecutingAction && !st.isMuted) {
                    ScreenCastBridge.updateState {
                        it.copy(
                            isVoiceListening = true,
                            liveStatusText = "🎙️ মাইক লাইভ — সরাসরি কথা বলুন"
                        )
                    }
                }
            }
        }
    }

    private suspend fun deliverRecognizedCommand(heard: String) {
        // Give 120ms for fresh immediate screenshot frame to land
        delay(120L)
        val (jpeg, sw, sh) = ScreenCastBridge.getLatestScreenFrame()
        val fgPkg = JarvisAccessibilityBridge.getForegroundPackageName()
        val event = ScreenCastCommandEvent(
            transcript = heard,
            screenJpeg = jpeg,
            screenWidthPx = sw,
            screenHeightPx = sh,
            foregroundPackage = fgPkg
        )
        if (ScreenCastBridge.isViewModelAttached()) {
            ScreenCastBridge.emitSpokenCommand(event)
            // Brief settle so ViewModel collector flips isExecutingAction=true cleanly
            delay(250L)
        } else {
            handleDetachedVoiceReply(heard)
        }
    }

    /**
     * Emergency Android `SpeechRecognizer` (`bn-BD`) fallback if ALL 4 hardware `AudioRecord`
     * sources return dead zeros (e.g., OEM HAL lock or another app blocking raw PCM capture).
     */
    private suspend fun tryAndroidSpeechRecognizerFallbackCycle() {
        if (!isCastingActive.get() || isMicMuted.get()) return
        val cur = ScreenCastBridge.state.value
        if (cur.isJarvisSpeaking || cur.isExecutingAction) return

        val available = runCatching { SpeechRecognizer.isRecognitionAvailable(applicationContext) }
            .getOrDefault(false)
        if (!available) {
            ScreenCastBridge.updateState {
                it.copy(
                    liveStatusText = "⚠️ মাইক অন্য অ্যাপে ব্যস্ত — 'মাইক রিসেট' চাপুন",
                    activeMicSource = "BLOCKED"
                )
            }
            return
        }

        val deferred = CompletableDeferred<String?>()
        var sr: SpeechRecognizer? = null

        mainHandler.post {
            try {
                sr = SpeechRecognizer.createSpeechRecognizer(applicationContext)
                sr?.setRecognitionListener(object : RecognitionListener {
                    override fun onReadyForSpeech(params: Bundle?) {
                        ScreenCastBridge.updateState {
                            it.copy(
                                isVoiceListening = true,
                                activeMicSource = "SYSTEM_SR",
                                liveStatusText = "🎙️ সিস্টেম মাইক লাইভ — কথা বলুন"
                            )
                        }
                    }
                    override fun onBeginningOfSpeech() {
                        ScreenCastBridge.updateState { it.copy(liveStatusText = "🗣️ আপনার কথা শুনছি...") }
                    }
                    override fun onRmsChanged(rmsdB: Float) {
                        val norm = ((rmsdB + 2f) / 12f).coerceIn(0.08f, 1f)
                        ScreenCastBridge.updateState { it.copy(voiceLevel = norm) }
                    }
                    override fun onBufferReceived(buffer: ByteArray?) = Unit
                    override fun onEndOfSpeech() {
                        ScreenCastBridge.updateState { it.copy(voiceLevel = 0f) }
                    }
                    override fun onError(error: Int) {
                        if (!deferred.isCompleted) deferred.complete(null)
                    }
                    override fun onResults(results: Bundle?) {
                        val text = results
                            ?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                            ?.firstOrNull()
                            ?.trim()
                        if (!deferred.isCompleted) deferred.complete(text)
                    }
                    override fun onPartialResults(partialResults: Bundle?) = Unit
                    override fun onEvent(eventType: Int, params: Bundle?) = Unit
                })

                val recIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "bn-BD")
                    putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, false)
                    putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 1)
                }
                sr?.startListening(recIntent)
            } catch (t: Throwable) {
                Log.w(CAST_TAG, "SpeechRecognizer fallback failed: ${t.message}")
                if (!deferred.isCompleted) deferred.complete(null)
            }
        }

        val recognized = withTimeoutOrNull(9_000L) { deferred.await() }
        mainHandler.post {
            runCatching { sr?.cancel() }
            runCatching { sr?.destroy() }
        }

        if (!recognized.isNullOrBlank() && recognized.length >= 2 && isCastingActive.get() && !isMicMuted.get()) {
            Log.i(CAST_TAG, "ScreenCast System SpeechRecognizer heard: \"$recognized\"")
            ScreenCastBridge.requestImmediateFrameCapture()
            deliverRecognizedCommand(recognized)
        }
    }

    /**
     * Always sends crystal-clear 16kHz studio-enhanced WAV (never buggy hardware AAC)
     * to Groq Whisper first and then all prioritized Gemini Flash keys/models!
     */
    private fun transcribeDualEngineWavFirst(
        pcm16: ByteArray,
        groqKeysRaw: String,
        geminiKeysRaw: String,
        isSlowNetwork: Boolean
    ): GeminiSttResult {
        val hasGroq = GroqChatClient.parseApiKeys(groqKeysRaw).isNotEmpty()
        val hasGemini = GeminiKeyRotator.hasAnyConfiguredKeys(geminiKeysRaw)

        if (hasGroq) {
            val groqRes = runCatching {
                VoiceSttAudioCodec.transcribePcmWithGroqWhisper(
                    httpClient = sttHttpClient,
                    pcm16Bytes = pcm16,
                    rawGroqKeys = groqKeysRaw,
                    isSlowNetwork = isSlowNetwork
                )
            }.getOrElse { GeminiSttResult.ApiUnavailable(it.localizedMessage ?: "Groq STT error") }
            if (groqRes is GeminiSttResult.Transcript) return groqRes
            if (!hasGemini) return groqRes
        }

        if (hasGemini) {
            val prompt = "Transcribe the user's spoken Bengali, English, or Banglish voice command verbatim in plain text " +
                "(no quotes, no markdown). Even if the voice is soft, transcribe clearly. " +
                "Only if there is strictly zero human speech, output: EMPTY"
            return runCatching {
                VoiceSttAudioCodec.transcribePcmWithGemini(
                    httpClient = sttHttpClient,
                    pcm16Bytes = pcm16,
                    rawGeminiKeys = geminiKeysRaw,
                    prompt = prompt,
                    isSlowNetwork = isSlowNetwork,
                    forceWavFallback = true // Direct pure 16kHz studio WAV — zero MTK/Xiaomi AAC codec bugs!
                )
            }.getOrElse { GeminiSttResult.ApiUnavailable(it.localizedMessage ?: "Gemini STT error") }
        }

        return GeminiSttResult.ApiUnavailable("No STT API keys configured")
    }

    private suspend fun handleDetachedVoiceReply(heard: String) {
        val reply = "স্যার, আপনার কথা শুনেছি—Mark-LVII অ্যাপটি ব্যাকগ্রাউন্ডে খুলে রাখলে আমি আপনার স্ক্রিনের সব কাজ করে দেব।"
        ScreenCastBridge.setJarvisSpeaking(true, reply)
        speakFallbackTts(reply)
    }

    private suspend fun speakFallbackTts(text: String) {
        if (fallbackTts == null) {
            fallbackTts = TextToSpeech(applicationContext) { status ->
                fallbackTtsReady = (status == TextToSpeech.SUCCESS)
                if (fallbackTtsReady) {
                    fallbackTts?.setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    fallbackTts?.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                        override fun onStart(utteranceId: String?) {
                            ScreenCastBridge.setJarvisSpeaking(true)
                        }
                        override fun onDone(utteranceId: String?) {
                            ScreenCastBridge.setJarvisSpeaking(false)
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            ScreenCastBridge.setJarvisSpeaking(false)
                        }
                    })
                }
            }
            delay(450L)
        }
        val tts = fallbackTts
        if (tts == null || !fallbackTtsReady) {
            ScreenCastBridge.setJarvisSpeaking(false)
            return
        }
        val hasBn = text.any { it in '\u0980'..'\u09FF' }
        tts.setLanguage(if (hasBn) Locale.forLanguageTag("bn-BD") else Locale.UK)
        tts.speak(text, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    private fun stopActiveRecorderOnly() {
        val rec = activeRecorder
        activeRecorder = null
        if (rec != null) {
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) rec.stop()
            }
            runCatching { rec.release() }
        }
    }

    private fun teardownProjectionAndVoice() {
        isCastingActive.set(false)
        isTranscribingUtterance.set(false)
        sttTurnJob?.cancel()
        sttTurnJob = null
        voiceLoopJob?.cancel()
        voiceLoopJob = null
        stopActiveRecorderOnly()

        runCatching { virtualDisplay?.release() }
        virtualDisplay = null
        runCatching { imageReader?.setOnImageAvailableListener(null, null) }
        runCatching { imageReader?.close() }
        imageReader = null
        runCatching { mediaProjection?.unregisterCallback(projectionCallback) }
        runCatching { mediaProjection?.stop() }
        mediaProjection = null
        runCatching { captureThread?.quitSafely() }
        captureThread = null
        captureHandler = null
        ScreenCastBridge.clearLatestScreenFrame()
    }

    private fun stopCastingAndSelf(errorMessage: String?) {
        teardownProjectionAndVoice()
        ScreenCastBridge.resetStopped(errorMessage)
        runCatching { ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE) }
        stopSelf()
    }

    private fun promoteToForegroundSafely(includeMic: Boolean): Boolean {
        val notif = buildCastNotification()
        return runCatching {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> {
                    val fgsType = if (includeMic) {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION or
                            ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                    } else {
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    }
                    ServiceCompat.startForeground(this, CAST_NOTIF_ID, notif, fgsType)
                }
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q -> {
                    ServiceCompat.startForeground(
                        this,
                        CAST_NOTIF_ID,
                        notif,
                        ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
                    )
                }
                else -> {
                    startForeground(CAST_NOTIF_ID, notif)
                }
            }
            true
        }.getOrElse { err ->
            Log.e(CAST_TAG, "startForeground failed: ${err.message}", err)
            false
        }
    }

    private fun refreshNotification() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
        runCatching { nm.notify(CAST_NOTIF_ID, buildCastNotification()) }
    }

    private fun buildCastNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPi = PendingIntent.getActivity(
            this,
            201,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val muteIntent = Intent(this, ScreenCastForegroundService::class.java).apply {
            action = ACTION_TOGGLE_MUTE
        }
        val mutePi = PendingIntent.getService(
            this,
            202,
            muteIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val resetMicIntent = Intent(this, ScreenCastForegroundService::class.java).apply {
            action = ACTION_RESTART_MIC
        }
        val resetMicPi = PendingIntent.getService(
            this,
            204,
            resetMicIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, ScreenCastForegroundService::class.java).apply {
            action = ACTION_STOP_CAST
        }
        val stopPi = PendingIntent.getService(
            this,
            203,
            stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val muted = isMicMuted.get()
        val subtitle = if (muted) {
            "স্ক্রিন শেয়ারিং চালু • মাইক মিউট আছে"
        } else {
            "স্ক্রিন দেখছে এবং আপনার কথা স্পষ্ট শুনছে — সরাসরি বলুন"
        }

        return NotificationCompat.Builder(this, CAST_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Mark-LVII AI Master • লাইভ স্ক্রিন শেয়ারিং")
            .setContentText(subtitle)
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPi)
            .addAction(0, if (muted) "মাইক চালু" else "মিউট", mutePi)
            .addAction(0, "মাইক রিসেট", resetMicPi)
            .addAction(0, "বন্ধ করুন", stopPi)
            .build()
    }

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                CAST_CHANNEL_ID,
                "Mark-LVII AI Master Live Screen Share",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Live Screen Sharing & Two-Way AI Master Voice Control"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private suspend fun loadEffectiveKeysAndSettings(): Triple<String, String, AssistantSettings> {
        val prefsSettings = runCatching {
            JarvisPreferences(applicationContext).settingsFlow.first()
        }.getOrElse { AssistantSettings() }

        val mergedGeminiRaw = listOf(
            prefsSettings.geminiApiKey.trim(),
            PermanentKeyStore.getGeminiApiKey(applicationContext).trim()
        ).filter { it.isNotBlank() }.joinToString(",")

        val geminiRaw = FirebaseSafeGuard.resolveDirectGeminiApiKey(mergedGeminiRaw)
        val groqRaw = listOf(
            prefsSettings.groqApiKeys.trim(),
            PermanentKeyStore.getGroqApiKeys(applicationContext).trim()
        ).filter { it.isNotBlank() }.joinToString(",")

        return Triple(
            groqRaw,
            geminiRaw,
            prefsSettings.copy(geminiApiKey = geminiRaw, groqApiKeys = groqRaw)
        )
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
        val up = caps.linkUpstreamBandwidthKbps
        val down = caps.linkDownstreamBandwidthKbps
        val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
        return if (isWifi) {
            (up in 1..2_500) || (down in 1..3_000)
        } else {
            up <= 0 || up < 5_000 || (down in 1..5_000)
        }
    }

    companion object {
        private const val ACTION_START_CAST = "com.example.screencast.ACTION_START_CAST"
        private const val ACTION_STOP_CAST = "com.example.screencast.ACTION_STOP_CAST"
        private const val ACTION_TOGGLE_MUTE = "com.example.screencast.ACTION_TOGGLE_MUTE"
        private const val ACTION_RESTART_MIC = "com.example.screencast.ACTION_RESTART_MIC"
        private const val EXTRA_RESULT_CODE = "extra_result_code"
        private const val EXTRA_RESULT_DATA = "extra_result_data"

        fun start(context: Context, resultCode: Int, resultData: Intent) {
            ScreenCastBridge.storePendingProjectionGrant(resultCode, resultData)
            runCatching {
                val intent = Intent(context.applicationContext, ScreenCastForegroundService::class.java).apply {
                    action = ACTION_START_CAST
                    putExtra(EXTRA_RESULT_CODE, resultCode)
                }
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }.onFailure { err ->
                Log.e(CAST_TAG, "Failed to start ScreenCastForegroundService: ${err.message}", err)
                ScreenCastBridge.resetStopped("স্ক্রিন শেয়ারিং সার্ভিস চালু করা যায়নি।")
            }
        }

        fun toggleMute(context: Context) {
            if (!ScreenCastBridge.state.value.isCasting) return
            runCatching {
                val intent = Intent(context.applicationContext, ScreenCastForegroundService::class.java).apply {
                    action = ACTION_TOGGLE_MUTE
                }
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }
        }

        fun restartMic(context: Context) {
            if (!ScreenCastBridge.state.value.isCasting) return
            runCatching {
                val intent = Intent(context.applicationContext, ScreenCastForegroundService::class.java).apply {
                    action = ACTION_RESTART_MIC
                }
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }
        }

        fun stop(context: Context) {
            runCatching {
                val intent = Intent(context.applicationContext, ScreenCastForegroundService::class.java).apply {
                    action = ACTION_STOP_CAST
                }
                context.applicationContext.startService(intent)
            }.onFailure {
                runCatching {
                    context.applicationContext.stopService(
                        Intent(context.applicationContext, ScreenCastForegroundService::class.java)
                    )
                }
                ScreenCastBridge.resetStopped(null)
            }
        }
    }
}
