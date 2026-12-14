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
import android.media.AudioRecord
import android.media.ImageReader
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.media.projection.MediaProjection
import android.media.projection.MediaProjectionManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.Looper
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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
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
 * Why running MediaProjection + Always-On Microphone inside ONE active foreground service
 * solves every Xiaomi/MIUI/HyperOS & Android 12–15 background issue:
 * 1. Android grants active MediaProjection+Mic services top-tier live priority so neither
 *    the microphone nor JARVIS's spoken voice is muted/killed when switching to WhatsApp,
 *    YouTube, Chrome, Facebook, Instagram, or Home Screen.
 * 2. Streams crisp 720p-scaled JPEG screen frames cleanly into RAM with zero disk writes
 *    and automatic Banking/UPI/Password Safety Shield redaction.
 * 3. Runs a zero-beep, echo-safe continuous two-way voice loop: automatically pauses mic
 *    while JARVIS speaks and seamlessly resumes listening 420ms after JARVIS finishes.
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
    @Volatile
    private var activeRecorder: AudioRecord? = null
    private val isCastingActive = AtomicBoolean(false)
    private val isMicMuted = AtomicBoolean(false)
    @Volatile
    private var lastFrameEncodedAtMs: Long = 0L

    private var screenWidthPx: Int = 1080
    private var screenHeightPx: Int = 2400
    private var captureWidthPx: Int = 360
    private var captureHeightPx: Int = 780

    private val sttHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(22, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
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
                }
                ScreenCastBridge.updateState {
                    it.copy(
                        isMuted = nowMuted,
                        isVoiceListening = if (nowMuted) false else it.isVoiceListening,
                        liveStatusText = if (nowMuted) "🔇 মাইক মিউট আছে (আবার চালু করতে ট্যাপ)" else "🎙️ শুনছি... বলুন"
                    )
                }
                refreshNotification()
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
                        "🟢 লাইভ স্ক্রিন শেয়ারিং চালু — শুনছি... বলুন"
                    } else {
                        "🟢 স্ক্রিন শেয়ারিং চালু (মাইক পারমিশন দিন)"
                    }
                )
            }
            refreshNotification()

            if (hasMicPerm) {
                startTwoWayHandsFreeVoiceLoop()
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
            // Capture smoothly at ~1 frame per 1.1s (or immediately when user speaks!)
            if (!forceImmediate && (now - lastFrameEncodedAtMs) < 1_100L) {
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

            val baos = ByteArrayOutputStream(36_000)
            croppedBitmap.compress(Bitmap.CompressFormat.JPEG, 68, baos)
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
                                "🎙️ শুনছি... বলুন"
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
     * Continuous, zero-beep, echo-guarded two-way microphone loop running inside the active
     * `mediaProjection|microphone` foreground service so the user can speak naturally from
     * ANY app on the phone and immediately hear JARVIS AI Master respond & execute actions!
     */
    private fun startTwoWayHandsFreeVoiceLoop() {
        voiceLoopJob?.cancel()
        voiceLoopJob = serviceScope.launch {
            var consecutiveEmptyOrBlocked = 0
            while (isActive && isCastingActive.get()) {
                try {
                    val curState = ScreenCastBridge.state.value
                    // Pause listening cleanly while muted, while JARVIS is speaking, or while an action is running
                    if (isMicMuted.get() || curState.isJarvisSpeaking || curState.isExecutingAction) {
                        ScreenCastBridge.updateState { it.copy(isVoiceListening = false, voiceLevel = 0f) }
                        delay(220L)
                        continue
                    }

                    // Small acoustic tail guard right after JARVIS finishes speaking so speaker echo dies out
                    delay(360L)
                    if (!isCastingActive.get() || isMicMuted.get()) continue
                    if (ScreenCastBridge.state.value.isJarvisSpeaking || ScreenCastBridge.state.value.isExecutingAction) {
                        continue
                    }

                    if (isDeviceCompletelyOffline()) {
                        ScreenCastBridge.updateState {
                            it.copy(
                                isVoiceListening = false,
                                liveStatusText = "📡 ইন্টারনেট সংযোগের অপেক্ষায়..."
                            )
                        }
                        delay(2_000L)
                        continue
                    }

                    val (groqKeysRaw, geminiKeysRaw, _) = loadEffectiveKeysAndSettings()
                    val hasGroq = GroqChatClient.parseApiKeys(groqKeysRaw).isNotEmpty()
                    val hasGemini = GeminiKeyRotator.hasAnyConfiguredKeys(geminiKeysRaw)
                    if (!hasGroq && !hasGemini) {
                        ScreenCastBridge.updateState {
                            it.copy(
                                isVoiceListening = false,
                                errorMessage = "কন্ট্রোল ট্যাবে Gemini বা Groq API Key সেভ করা নেই।"
                            )
                        }
                        delay(3_000L)
                        continue
                    }

                    ScreenCastBridge.updateState {
                        it.copy(
                            isVoiceListening = true,
                            liveStatusText = "🎙️ শুনছি... যেকোনো অ্যাপে কথা বলুন"
                        )
                    }

                    val outcome = captureOneUtteranceWithAdaptiveVad()
                    ScreenCastBridge.updateState { it.copy(isVoiceListening = false, voiceLevel = 0f) }

                    if (!isCastingActive.get() || isMicMuted.get()) continue
                    if (ScreenCastBridge.state.value.isJarvisSpeaking || ScreenCastBridge.state.value.isExecutingAction) {
                        continue
                    }

                    if (outcome.micBlockedBySystem) {
                        consecutiveEmptyOrBlocked++
                        Log.w(CAST_TAG, "Mic yielded silent zeros (attempt $consecutiveEmptyOrBlocked)")
                        delay(if (consecutiveEmptyOrBlocked <= 2) 450L else 1_200L)
                        continue
                    }
                    consecutiveEmptyOrBlocked = 0

                    val pcm = outcome.pcm16
                    if (pcm == null || pcm.size < 4_800) {
                        delay(150L)
                        continue
                    }

                    // Trigger an immediate fresh screen frame right as the user finishes speaking!
                    ScreenCastBridge.requestImmediateFrameCapture()
                    ScreenCastBridge.updateState {
                        it.copy(liveStatusText = "⚡ আপনার কথা বুঝে নিচ্ছি...")
                    }

                    val sttRes = transcribeDualEngine(
                        pcm16 = pcm,
                        groqKeysRaw = groqKeysRaw,
                        geminiKeysRaw = geminiKeysRaw,
                        isSlowNetwork = isSlowNetwork()
                    )

                    when (sttRes) {
                        is GeminiSttResult.Transcript -> {
                            val heard = sttRes.text.trim()
                            if (heard.length >= 2) {
                                // Allow 120ms for fresh immediate screenshot frame to land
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
                                    // Wait briefly for ViewModel collector to flip isExecutingAction=true
                                    delay(300L)
                                } else {
                                    // Fallback if MainActivity was swiped away while casting
                                    handleDetachedVoiceReply(heard)
                                }
                            }
                        }
                        is GeminiSttResult.SilenceOrNoise -> {
                            // Quietly return to listening without disturbing the user
                            delay(150L)
                        }
                        is GeminiSttResult.ApiUnavailable -> {
                            Log.w(CAST_TAG, "STT server busy: ${sttRes.reason}")
                            ScreenCastBridge.updateState {
                                it.copy(liveStatusText = "🔄 ভয়েস সার্ভার পুনরায় কানেক্ট হচ্ছে...")
                            }
                            delay(1_200L)
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w(CAST_TAG, "ScreenCast voice loop guarded error: ${t.message}")
                    delay(700L)
                }
            }
        }
    }

    private data class UtteranceOutcome(
        val pcm16: ByteArray?,
        val micBlockedBySystem: Boolean = false
    )

    @SuppressLint("MissingPermission")
    private suspend fun captureOneUtteranceWithAdaptiveVad(): UtteranceOutcome {
        val sampleRate = 16_000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3_200)

        // VOICE_COMMUNICATION enables hardware AcousticEchoCanceler; falls back cleanly to MIC & VOICE_RECOGNITION!
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.DEFAULT
        )

        var anyLiveAudioEverReceived = false
        var sourceIdx = 0
        while (serviceScope.isActive && isCastingActive.get() && !isMicMuted.get() && sourceIdx < sources.size) {
            if (ScreenCastBridge.state.value.isJarvisSpeaking || ScreenCastBridge.state.value.isExecutingAction) {
                return UtteranceOutcome(pcm16 = null, micBlockedBySystem = false)
            }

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
            var aec: AcousticEchoCanceler? = null
            var ns: NoiseSuppressor? = null
            var agc: AutomaticGainControl? = null
            var retryNextSource = false

            try {
                val sid = recorder.audioSessionId
                runCatching {
                    if (AcousticEchoCanceler.isAvailable()) {
                        aec = AcousticEchoCanceler.create(sid)?.apply { enabled = true }
                    }
                }
                runCatching {
                    if (NoiseSuppressor.isAvailable()) {
                        ns = NoiseSuppressor.create(sid)?.apply { enabled = true }
                    }
                }
                runCatching {
                    if (AutomaticGainControl.isAvailable()) {
                        agc = AutomaticGainControl.create(sid)?.apply { enabled = true }
                    }
                }

                recorder.startRecording()
                if (recorder.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                    retryNextSource = true
                } else {
                    val frame = ByteArray(2_560) // 80ms @ 16kHz PCM16
                    val preRoll = ArrayDeque<ByteArray>(7)
                    val speechBuf = ByteArrayOutputStream(96_000)

                    var ambientFloor = 0.006f
                    var calibrationFrames = 0
                    var zeroFrames = 0
                    var idleWaitFrames = 0
                    var speechStarted = false
                    var speechFrames = 0
                    var silenceAfterSpeechFrames = 0
                    var peakRms = 0f

                    while (serviceScope.isActive && isCastingActive.get() && !isMicMuted.get()) {
                        if (ScreenCastBridge.state.value.isJarvisSpeaking || ScreenCastBridge.state.value.isExecutingAction) {
                            return UtteranceOutcome(pcm16 = null, micBlockedBySystem = false)
                        }

                        val read = runCatching { recorder.read(frame, 0, frame.size) }.getOrDefault(-1)
                        if (read <= 0) {
                            zeroFrames++
                            if (zeroFrames >= 8) {
                                retryNextSource = true
                                break
                            }
                            delay(16L)
                            continue
                        }

                        var maxAbs = 0
                        var idx = 0
                        while (idx + 1 < read) {
                            val lo = frame[idx].toInt() and 0xFF
                            val hi = frame[idx + 1].toInt()
                            val v = abs(((hi shl 8) or lo).toShort().toInt())
                            if (v > maxAbs) maxAbs = v
                            idx += 8
                        }

                        if (maxAbs <= 6) {
                            zeroFrames++
                            if (zeroFrames >= 10 && !speechStarted) {
                                retryNextSource = true
                                break
                            }
                        } else {
                            zeroFrames = 0
                            anyLiveAudioEverReceived = true
                        }

                        val chunk = if (read == frame.size) frame.copyOf() else frame.copyOf(read)
                        val rms = VoiceSttAudioCodec.computePcm16Rms(chunk)
                        val visualAmp = ((rms - ambientFloor * 0.7f) / 0.075f).coerceIn(0.08f, 1f)
                        ScreenCastBridge.updateState { it.copy(voiceLevel = visualAmp) }

                        if (calibrationFrames < 3 && !speechStarted) {
                            calibrationFrames++
                            ambientFloor = if (calibrationFrames == 1) {
                                rms.coerceIn(0.0015f, 0.14f)
                            } else {
                                (ambientFloor * 0.55f + rms * 0.45f).coerceIn(0.0015f, 0.14f)
                            }
                            if (preRoll.size >= 6) preRoll.removeFirst()
                            preRoll.addLast(chunk)
                            continue
                        }

                        if (!speechStarted) {
                            idleWaitFrames++
                            val startThreshold = maxOf(ambientFloor * 1.50f, ambientFloor + 0.0075f, 0.0065f)
                            if (rms >= startThreshold) {
                                speechStarted = true
                                peakRms = rms
                                for (f in preRoll) speechBuf.write(f)
                                speechBuf.write(chunk)
                                speechFrames = preRoll.size + 1
                                silenceAfterSpeechFrames = 0
                                preRoll.clear()
                                ScreenCastBridge.updateState {
                                    it.copy(liveStatusText = "🎙️ আপনার কথা শুনছি...")
                                }
                            } else {
                                if (preRoll.size >= 6) preRoll.removeFirst()
                                preRoll.addLast(chunk)
                                ambientFloor = (ambientFloor * 0.88f + rms * 0.12f).coerceIn(0.0015f, 0.14f)
                                // Refresh calibration cycle every ~10s of quiet standby
                                if (idleWaitFrames >= 125) {
                                    return UtteranceOutcome(pcm16 = null, micBlockedBySystem = false)
                                }
                            }
                        } else {
                            speechBuf.write(chunk)
                            speechFrames++
                            if (rms > peakRms) peakRms = rms

                            val stopThreshold = maxOf(
                                ambientFloor * 1.25f,
                                ambientFloor + 0.005f,
                                peakRms * 0.24f
                            )
                            if (rms < stopThreshold) {
                                silenceAfterSpeechFrames++
                            } else {
                                silenceAfterSpeechFrames = 0
                            }

                            // Crisp 960ms end-of-speech pause after >= 480ms speech, or max 10s utterance
                            val minSpeechMet = speechFrames >= 8
                            if ((minSpeechMet && silenceAfterSpeechFrames >= 12) || speechFrames >= 125) {
                                return UtteranceOutcome(pcm16 = speechBuf.toByteArray(), micBlockedBySystem = false)
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(CAST_TAG, "AudioRecord source $src error: ${t.message}")
                retryNextSource = true
            } finally {
                if (activeRecorder === recorder) activeRecorder = null
                runCatching { aec?.release() }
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
                delay(40L)
            } else {
                break
            }
        }
        return UtteranceOutcome(pcm16 = null, micBlockedBySystem = !anyLiveAudioEverReceived)
    }

    private fun transcribeDualEngine(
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
            val prompt = "Transcribe the user's spoken Bengali, English, or Banglish command verbatim in plain text " +
                "(no quotes, no markdown). If only background noise or silence, output exactly: EMPTY"
            return runCatching {
                VoiceSttAudioCodec.transcribePcmWithGemini(
                    httpClient = sttHttpClient,
                    pcm16Bytes = pcm16,
                    rawGeminiKeys = geminiKeysRaw,
                    prompt = prompt,
                    isSlowNetwork = isSlowNetwork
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
            "স্ক্রিন দেখছে এবং আপনার কথা শুনছে — যেকোনো অ্যাপে সরাসরি বলুন"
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
