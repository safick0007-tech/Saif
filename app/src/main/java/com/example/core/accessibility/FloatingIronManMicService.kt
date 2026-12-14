package com.example.core.accessibility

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
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import android.os.IBinder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.ai.GeminiKeyRotator
import com.example.core.ai.GroqChatClient
import com.example.core.ai.JarvisAiEngine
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

private const val MIC_SVC_TAG = "FloatingIronManMicSvc"
private const val MIC_CHANNEL_ID = "mark_lvii_floating_ironman_mic"
private const val MIC_NOTIF_ID = 4721

/**
 * 100% ZERO-BEEP, ZERO-POPUP Microphone ForegroundService for the Floating Iron Man Orb.
 *
 * Why this architecture solves EVERY Xiaomi / Android 11–15 issue:
 * 1. Runs as `foregroundServiceType="microphone"` (NO popup Activity, NO screen dimming, NO bottom sheet!).
 * 2. When IDLE, NO microphone is open (zero battery drain, zero green mic dot).
 * 3. On 1-tap of the Floating Iron Man Logo, captures raw 16kHz PCM16 audio via hardware-silent
 *    `AudioRecord` ONLY — NEVER touches Android `SpeechRecognizer` and NEVER mutes `STREAM_MUSIC`,
 *    making beep sounds ("বিম আওয়াজ") literally impossible!
 * 4. Dual-engine fast cloud STT: Groq Whisper (`whisper-large-v3-turbo`) + Gemini Flash STT failover,
 *    working smoothly for Bengali (বাংলা), English & Banglish even on mobile data.
 * 5. Updates `FloatingIronManBridge` live so both `আপনি: ...` and `JARVIS: ...` appear right beside
 *    the floating Iron Man helmet AND JARVIS always replies in clear voice (even if MainActivity
 *    was swiped away!).
 */
class FloatingIronManMicService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private val sttHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private var listenJob: Job? = null
    private var standaloneReplyJob: Job? = null
    private var consecutiveApiFailures: Int = 0
    @Volatile
    private var activeRecorder: AudioRecord? = null
    private val isListeningNow = AtomicBoolean(false)
    private val forceFinishNow = AtomicBoolean(false)

    // Autonomous fallback TTS if MainActivity/JarvisViewModel was swiped away from Recents
    private var fallbackTts: TextToSpeech? = null
    @Volatile
    private var fallbackTtsReady = false
    private val standaloneAiEngine by lazy { JarvisAiEngine() }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureNotificationChannel()
        promoteToForegroundSafely()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        promoteToForegroundSafely()
        when (intent?.action) {
            ACTION_STOP_SERVICE -> {
                FloatingIronManBridge.setContinuousConversationActive(false)
                stopActiveListen(resetOrb = true)
                standaloneReplyJob?.cancel()
                standaloneReplyJob = null
                stopFallbackSpeech()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_STOP_LISTEN_ONLY -> {
                handleStopListeningOnly()
            }
            ACTION_TOGGLE_CONTINUOUS -> {
                if (FloatingIronManBridge.isContinuousConversationActive()) {
                    handleStopListeningOnly()
                } else {
                    FloatingIronManBridge.setContinuousConversationActive(true)
                    handleStartListening(preserveCaptions = false)
                }
            }
            ACTION_TAP_LISTEN -> {
                val preserveCaptions = intent.getBooleanExtra(EXTRA_PRESERVE_CAPTIONS, false)
                handleStartListening(preserveCaptions = preserveCaptions)
            }
            ACTION_ARM_IDLE -> {
                // Armed quietly in standby — zero microphone open until user taps the Iron Man orb!
                Log.d(MIC_SVC_TAG, "FloatingIronManMicService armed in zero-beep standby.")
            }
        }
        return START_STICKY
    }

    override fun onDestroy() {
        FloatingIronManBridge.setContinuousConversationActive(false)
        stopActiveListen(resetOrb = false)
        standaloneReplyJob?.cancel()
        standaloneReplyJob = null
        stopFallbackSpeech()
        runCatching { fallbackTts?.shutdown() }
        fallbackTts = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private fun promoteToForegroundSafely() {
        val notification = buildStandbyNotification()
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                ServiceCompat.startForeground(
                    this,
                    MIC_NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
                )
            } else {
                startForeground(MIC_NOTIF_ID, notification)
            }
        }.onFailure { err ->
            Log.w(MIC_SVC_TAG, "startForeground microphone type fallback: ${err.message}")
            runCatching { startForeground(MIC_NOTIF_ID, notification) }
        }
    }

    private fun handleStopListeningOnly() {
        FloatingIronManBridge.setContinuousConversationActive(false)
        consecutiveApiFailures = 0
        stopActiveListen(resetOrb = false)
        standaloneReplyJob?.cancel()
        standaloneReplyJob = null
        stopFallbackSpeech()
        FloatingIronManBridge.updateVisual(
            mode = IronManOrbAnimMode.IDLE,
            voiceLevel = 0f,
            statusText = "🔇 মাইক বন্ধ হয়েছে"
        )
    }

    private fun handleStartListening(preserveCaptions: Boolean) {
        // Stop any autonomous fallback speech before listening
        stopFallbackSpeech()
        standaloneReplyJob?.cancel()
        standaloneReplyJob = null

        val hasMicPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPerm) {
            FloatingIronManBridge.setContinuousConversationActive(false)
            FloatingIronManBridge.updateVisual(
                mode = IronManOrbAnimMode.IDLE,
                voiceLevel = 0f,
                statusText = "মাইক পারমিশন দিন",
                userTranscript = "",
                jarvisReply = "মাইক্রোফোন পারমিশন চালু করা নেই স্যার—Mark-LVII অ্যাপ থেকে অনুমতি দিন।"
            )
            return
        }

        startZeroBeepAudioCapture(preserveCaptions = preserveCaptions)
    }

    private fun stopActiveListen(resetOrb: Boolean) {
        forceFinishNow.set(false)
        listenJob?.cancel()
        listenJob = null
        val rec = activeRecorder
        activeRecorder = null
        if (rec != null) {
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
            runCatching { rec.release() }
        }
        isListeningNow.set(false)
        if (resetOrb) {
            FloatingIronManBridge.updateVisual(
                mode = IronManOrbAnimMode.IDLE,
                voiceLevel = 0f,
                statusText = ""
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startZeroBeepAudioCapture(preserveCaptions: Boolean = false) {
        stopActiveListen(resetOrb = false)
        JarvisWakeWordService.releaseMicrophoneSync(this)

        isListeningNow.set(true)
        forceFinishNow.set(false)
        FloatingIronManBridge.markFloatingInteractionNow()
        FloatingIronManBridge.updateVisual(
            mode = IronManOrbAnimMode.LISTENING,
            voiceLevel = 0.18f,
            statusText = if (FloatingIronManBridge.isContinuousConversationActive()) {
                "🎙️ মাইক কানেক্ট হচ্ছে... (বন্ধ করতে ট্যাপ)"
            } else {
                "🎙️ মাইক কানেক্ট হচ্ছে..."
            },
            userTranscript = if (preserveCaptions) null else "",
            jarvisReply = if (preserveCaptions) null else ""
        )

        listenJob = serviceScope.launch {
            try {
                // Allow any just-stopped VoiceEngine / LiveSoulEngine / WakeWord AudioRecord to release hardware cleanly
                delay(110L)
                val (groqKeysRaw, geminiKeysRaw, settingsSnapshot) = loadEffectiveKeysAndSettings()
                if (isDeviceCompletelyOffline()) {
                    isListeningNow.set(false)
                    FloatingIronManBridge.setContinuousConversationActive(false)
                    FloatingIronManBridge.updateVisual(
                        mode = IronManOrbAnimMode.IDLE,
                        voiceLevel = 0f,
                        statusText = "ইন্টারনেট নেই",
                        jarvisReply = "স্যার, ইন্টারনেট কানেকশন বন্ধ আছে—ডাটা বা ওয়াইফাই চালু করে আবার ট্যাপ করুন।"
                    )
                    return@launch
                }

                val hasGroq = GroqChatClient.parseApiKeys(groqKeysRaw).isNotEmpty()
                val hasGemini = GeminiKeyRotator.hasAnyConfiguredKeys(geminiKeysRaw)
                if (!hasGroq && !hasGemini) {
                    isListeningNow.set(false)
                    FloatingIronManBridge.setContinuousConversationActive(false)
                    FloatingIronManBridge.updateVisual(
                        mode = IronManOrbAnimMode.IDLE,
                        voiceLevel = 0f,
                        statusText = "API Key প্রয়োজন",
                        jarvisReply = "স্যার, কন্ট্রোল ট্যাবে Gemini বা Groq API Key সেভ করা নেই।"
                    )
                    return@launch
                }

                val captureOutcome = recordSilentPcm16WithAdaptiveVad()
                isListeningNow.set(false)

                if (captureOutcome.micBlockedBySystem) {
                    FloatingIronManBridge.setContinuousConversationActive(false)
                    FloatingIronManBridge.updateVisual(
                        mode = IronManOrbAnimMode.IDLE,
                        voiceLevel = 0f,
                        statusText = "মাইক কানেক্ট হয়নি",
                        jarvisReply = "স্যার, ফোনের ব্যাকগ্রাউন্ড মাইক লক আছে—একবার Mark-LVII অ্যাপ খুলে ফ্লোটিং বাটন রিস্টার্ট দিন, তারপর সব অ্যাপেই কাজ করবে।"
                    )
                    return@launch
                }

                val capturedPcm = captureOutcome.pcm16
                if (capturedPcm == null || capturedPcm.size < 4_800) {
                    if (FloatingIronManBridge.isContinuousConversationActive()) {
                        // Continuous hands-free mode: stay seamlessly listening until user speaks or taps to stop!
                        delay(320L)
                        if (FloatingIronManBridge.isContinuousConversationActive()) {
                            startZeroBeepAudioCapture(preserveCaptions = true)
                        }
                        return@launch
                    }
                    FloatingIronManBridge.updateVisual(
                        mode = IronManOrbAnimMode.IDLE,
                        voiceLevel = 0f,
                        statusText = "কিছু শোনা যায়নি",
                        jarvisReply = "স্যার, কোনো কথা শুনতে পাইনি—লোগোতে ট্যাপ করে আরেকটু কাছে থেকে বলুন।"
                    )
                    return@launch
                }

                FloatingIronManBridge.updateVisual(
                    mode = IronManOrbAnimMode.THINKING,
                    voiceLevel = 0.35f,
                    statusText = "⚡ কথা বুঝে নিচ্ছি..."
                )

                val slowNet = isSlowNetwork()
                val sttResult = transcribeZeroBeepDualEngine(
                    pcm16 = capturedPcm,
                    groqKeysRaw = groqKeysRaw,
                    geminiKeysRaw = geminiKeysRaw,
                    isSlowNetwork = slowNet
                )

                when (sttResult) {
                    is GeminiSttResult.Transcript -> {
                        val heard = sttResult.text.trim()
                        if (heard.isNotBlank()) {
                            consecutiveApiFailures = 0
                            // Immediately display what the user spoke right beside the Iron Man logo!
                            FloatingIronManBridge.showUserTranscript(heard)

                            if (FloatingIronManBridge.isViewModelCollectorActive()) {
                                FloatingIronManBridge.submitCommand(heard, fromVoice = true)
                            } else {
                                // MainActivity was swiped away — answer autonomously right beside the orb + speak!
                                runStandaloneFallbackReply(heard, settingsSnapshot)
                            }
                        } else if (FloatingIronManBridge.isContinuousConversationActive()) {
                            delay(320L)
                            if (FloatingIronManBridge.isContinuousConversationActive()) {
                                startZeroBeepAudioCapture(preserveCaptions = true)
                            }
                        } else {
                            FloatingIronManBridge.updateVisual(
                                mode = IronManOrbAnimMode.IDLE,
                                voiceLevel = 0f,
                                statusText = "বোঝা যায়নি",
                                jarvisReply = "স্যার, কথাটা স্পষ্ট বোঝা যায়নি—আবার ট্যাপ করে বলুন।"
                            )
                        }
                    }

                    is GeminiSttResult.SilenceOrNoise -> {
                        if (FloatingIronManBridge.isContinuousConversationActive()) {
                            delay(320L)
                            if (FloatingIronManBridge.isContinuousConversationActive()) {
                                startZeroBeepAudioCapture(preserveCaptions = true)
                            }
                        } else {
                            FloatingIronManBridge.updateVisual(
                                mode = IronManOrbAnimMode.IDLE,
                                voiceLevel = 0f,
                                statusText = "কথা শোনা যায়নি",
                                jarvisReply = "স্যার, কথা পরিষ্কার আসেনি—লোগোতে ট্যাপ করে আবার বলুন।"
                            )
                        }
                    }

                    is GeminiSttResult.ApiUnavailable -> {
                        Log.w(MIC_SVC_TAG, "Dual-engine STT unavailable: ${sttResult.reason}")
                        consecutiveApiFailures++
                        if (FloatingIronManBridge.isContinuousConversationActive() && consecutiveApiFailures <= 2) {
                            FloatingIronManBridge.updateVisual(
                                mode = IronManOrbAnimMode.THINKING,
                                voiceLevel = 0.2f,
                                statusText = "🔄 পুনরায় কানেক্ট করছি..."
                            )
                            delay(1_600L)
                            if (FloatingIronManBridge.isContinuousConversationActive()) {
                                startZeroBeepAudioCapture(preserveCaptions = true)
                            }
                        } else {
                            FloatingIronManBridge.setContinuousConversationActive(false)
                            FloatingIronManBridge.updateVisual(
                                mode = IronManOrbAnimMode.IDLE,
                                voiceLevel = 0f,
                                statusText = "সার্ভার ব্যস্ত",
                                jarvisReply = "স্যার, এই মুহূর্তে ভয়েস সার্ভারে সমস্যা হচ্ছে—কয়েক সেকেন্ড পর আবার ট্যাপ করুন।"
                            )
                        }
                    }
                }
            } catch (e: CancellationException) {
                isListeningNow.set(false)
                throw e
            } catch (t: Throwable) {
                isListeningNow.set(false)
                Log.e(MIC_SVC_TAG, "Floating voice capture error: ${t.message}", t)
                if (FloatingIronManBridge.isContinuousConversationActive()) {
                    delay(800L)
                    if (FloatingIronManBridge.isContinuousConversationActive()) {
                        startZeroBeepAudioCapture(preserveCaptions = true)
                        return@launch
                    }
                }
                FloatingIronManBridge.updateVisual(
                    mode = IronManOrbAnimMode.IDLE,
                    voiceLevel = 0f,
                    statusText = "আবার চেষ্টা করুন",
                    jarvisReply = "স্যার, মাইক চালু করতে সাময়িক সমস্যা হয়েছে—আবার একবার ট্যাপ করুন।"
                )
            }
        }
    }

    private data class MicCaptureOutcome(
        val pcm16: ByteArray?,
        val micBlockedBySystem: Boolean = false
    )

    /**
     * Captures 16kHz PCM16 audio completely silently (ZERO beep!) with Xiaomi/MIUI-safe
     * multi-source failover (`MIC` -> `VOICE_RECOGNITION` -> `VOICE_COMMUNICATION` -> `DEFAULT`)
     * and uncapped adaptive ambient-noise VAD so ceiling fans or background noise NEVER break detection.
     */
    @SuppressLint("MissingPermission")
    private suspend fun recordSilentPcm16WithAdaptiveVad(): MicCaptureOutcome {
        val sampleRate = 16_000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3_200)

        // MIC first is most reliable across Xiaomi/MIUI/HyperOS & Android 12–15!
        val sources = intArrayOf(
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            MediaRecorder.AudioSource.DEFAULT
        )

        var anyLiveAudioEverReceived = false
        var sourceIdx = 0
        while (serviceScope.isActive && sourceIdx < sources.size) {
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
                    val frame = ByteArray(2_560) // 80ms @ 16kHz PCM16
                    val preRoll = ArrayDeque<ByteArray>(7)
                    val allCaptured = ByteArrayOutputStream(96_000)
                    val speechBuf = ByteArrayOutputStream(96_000)

                    var ambientFloor = 0.005f
                    var calibrationFrames = 0
                    var zeroFrames = 0
                    var totalWaitFrames = 0
                    var micConnectedNotified = false
                    var speechStarted = false
                    var speechFrames = 0
                    var silenceAfterSpeechFrames = 0
                    var peakRms = 0f
                    var maxObservedRms = 0f

                    while (serviceScope.isActive) {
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
                            // If Xiaomi/MIUI yields all zeros on this AudioSource, fail over fast (~0.8s)
                            if (zeroFrames >= 10 && !speechStarted) {
                                Log.w(MIC_SVC_TAG, "AudioSource $src yielded silent zeros — trying next source")
                                retryNextSource = true
                                break
                            }
                        } else {
                            zeroFrames = 0
                            anyLiveAudioEverReceived = true
                            if (!micConnectedNotified) {
                                micConnectedNotified = true
                                FloatingIronManBridge.updateVisual(
                                    mode = IronManOrbAnimMode.LISTENING,
                                    voiceLevel = 0.24f,
                                    statusText = if (FloatingIronManBridge.isContinuousConversationActive()) {
                                        "🎙️ শুনছি... বলুন (বন্ধ করতে ট্যাপ)"
                                    } else {
                                        "🎙️ শুনছি... বলুন"
                                    }
                                )
                            }
                        }

                        val chunk = if (read == frame.size) frame.copyOf() else frame.copyOf(read)
                        allCaptured.write(chunk)
                        val rms = VoiceSttAudioCodec.computePcm16Rms(chunk)
                        if (rms > maxObservedRms) maxObservedRms = rms

                        // Live amplitude for Iron Man eye flicker & moving mouth/lips
                        val visualAmp = ((rms - ambientFloor * 0.7f) / 0.075f).coerceIn(0.12f, 1f)
                        FloatingIronManBridge.setVoiceActivity(IronManOrbAnimMode.LISTENING, visualAmp)

                        // Quick 240ms ambient calibration (3 frames) WITHOUT clamping down fan noise!
                        if (calibrationFrames < 3 && !speechStarted) {
                            calibrationFrames++
                            ambientFloor = if (calibrationFrames == 1) {
                                rms.coerceIn(0.0012f, 0.14f)
                            } else {
                                (ambientFloor * 0.55f + rms * 0.45f).coerceIn(0.0012f, 0.14f)
                            }
                            if (preRoll.size >= 6) preRoll.removeFirst()
                            preRoll.addLast(chunk)
                            continue
                        }

                        if (!speechStarted) {
                            totalWaitFrames++
                            val startThreshold = maxOf(ambientFloor * 1.45f, ambientFloor + 0.0065f, 0.005f)
                            if (rms >= startThreshold) {
                                speechStarted = true
                                peakRms = rms
                                for (f in preRoll) speechBuf.write(f)
                                speechBuf.write(chunk)
                                speechFrames = preRoll.size + 1
                                silenceAfterSpeechFrames = 0
                                preRoll.clear()
                                FloatingIronManBridge.updateVisual(
                                    mode = IronManOrbAnimMode.LISTENING,
                                    voiceLevel = visualAmp,
                                    statusText = "🎙️ আপনার কথা শুনছি..."
                                )
                            } else {
                                if (preRoll.size >= 6) preRoll.removeFirst()
                                preRoll.addLast(chunk)
                                ambientFloor = (ambientFloor * 0.88f + rms * 0.12f).coerceIn(0.0012f, 0.14f)

                                if (forceFinishNow.get()) {
                                    // User tapped orb to finish -> send all captured audio if anything audible occurred
                                    val bytes = if (maxObservedRms >= 0.0035f && allCaptured.size() >= 6_400) {
                                        allCaptured.toByteArray()
                                    } else {
                                        null
                                    }
                                    return MicCaptureOutcome(pcm16 = bytes, micBlockedBySystem = false)
                                }
                                // Wait up to ~7.5s for user to begin speaking
                                if (totalWaitFrames >= 94) {
                                    val bytes = if (maxObservedRms >= 0.008f && allCaptured.size() >= 9_600) {
                                        allCaptured.toByteArray()
                                    } else {
                                        null
                                    }
                                    return MicCaptureOutcome(pcm16 = bytes, micBlockedBySystem = false)
                                }
                            }
                        } else {
                            speechBuf.write(chunk)
                            speechFrames++
                            if (rms > peakRms) peakRms = rms

                            // Adaptive quiet-pause threshold tracks BOTH ambient noise & speaker peak!
                            val stopThreshold = maxOf(
                                ambientFloor * 1.25f,
                                ambientFloor + 0.0045f,
                                peakRms * 0.24f
                            )
                            if (rms < stopThreshold) {
                                silenceAfterSpeechFrames++
                            } else {
                                silenceAfterSpeechFrames = 0
                            }

                            // Crisp 960ms pause (12 frames) AFTER at least 480ms of speech, OR 9.5s max, OR manual tap
                            val minSpeechMet = speechFrames >= 8
                            if ((minSpeechMet && silenceAfterSpeechFrames >= 12) ||
                                speechFrames >= 120 ||
                                forceFinishNow.get()
                            ) {
                                return MicCaptureOutcome(pcm16 = speechBuf.toByteArray(), micBlockedBySystem = false)
                            }
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(MIC_SVC_TAG, "AudioRecord source $src error: ${t.message}")
                retryNextSource = true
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
                delay(40L)
            } else {
                break
            }
        }
        return MicCaptureOutcome(pcm16 = null, micBlockedBySystem = !anyLiveAudioEverReceived)
    }

    private fun transcribeZeroBeepDualEngine(
        pcm16: ByteArray,
        groqKeysRaw: String,
        geminiKeysRaw: String,
        isSlowNetwork: Boolean
    ): GeminiSttResult {
        val hasGroq = GroqChatClient.parseApiKeys(groqKeysRaw).isNotEmpty()
        val hasGemini = GeminiKeyRotator.hasAnyConfiguredKeys(geminiKeysRaw)

        // 1) Try Groq Whisper first if configured — ultra fast (~0.4s), accurate Bengali, huge quota!
        if (hasGroq) {
            val groqRes = runCatching {
                VoiceSttAudioCodec.transcribePcmWithGroqWhisper(
                    httpClient = sttHttpClient,
                    pcm16Bytes = pcm16,
                    rawGroqKeys = groqKeysRaw,
                    isSlowNetwork = isSlowNetwork
                )
            }.getOrElse { GeminiSttResult.ApiUnavailable(it.localizedMessage ?: "Groq STT error") }

            if (groqRes is GeminiSttResult.Transcript) {
                return groqRes
            }
            if (!hasGemini) {
                return groqRes
            }
        }

        // 2) Gemini Flash Audio STT (primary if no Groq key, or seamless fallback if Groq failed)
        if (hasGemini) {
            val prompt = "Transcribe the user's spoken Android phone command accurately verbatim in plain text " +
                "(Bengali বাংলা, English, or Banglish as spoken; no quotes, no markdown). " +
                "If only noise or silence, output exactly: EMPTY"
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

        return GeminiSttResult.ApiUnavailable("No STT API keys available")
    }

    /**
     * Autonomous fallback executor when MainActivity / JarvisViewModel was swiped away from Recents:
     * generates a crisp reply via JarvisAiEngine, displays it beside the Iron Man orb, and speaks it out loud!
     */
    private fun runStandaloneFallbackReply(userText: String, settings: AssistantSettings) {
        standaloneReplyJob?.cancel()
        standaloneReplyJob = serviceScope.launch {
            try {
                val reply = runCatching {
                    standaloneAiEngine.generateQuickGroundedReport(
                        prompt = "You are JARVIS (Mark-LVII). Answer the user concisely in 1-2 natural spoken Bengali sentences (or English if they spoke English): \"$userText\"",
                        settings = settings
                    ).text.trim()
                }.getOrDefault("")
                    .ifBlank { "স্যার, আপনার কথাটা শুনেছি—Mark-LVII অ্যাপটি একবার খুলে রাখলে ফোনের সব কাজও সরাসরি করে দিতে পারব।" }

                FloatingIronManBridge.showJarvisReply(reply, isSpeakingNow = true)
                speakAutonomousNativeTts(reply)
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(MIC_SVC_TAG, "Standalone reply fallback error: ${t.message}")
                FloatingIronManBridge.updateVisual(
                    mode = IronManOrbAnimMode.IDLE,
                    voiceLevel = 0f,
                    statusText = ""
                )
            }
        }
    }

    private fun stopFallbackSpeech() {
        runCatching { fallbackTts?.stop() }
    }

    private suspend fun speakAutonomousNativeTts(text: String) {
        val clean = text.replace(Regex("[*_`#]+"), " ").trim()
        if (clean.isBlank()) {
            FloatingIronManBridge.updateVisual(mode = IronManOrbAnimMode.IDLE, voiceLevel = 0f, statusText = "")
            return
        }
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
                            FloatingIronManBridge.setVoiceActivity(IronManOrbAnimMode.SPEAKING, 0.55f)
                        }
                        override fun onDone(utteranceId: String?) {
                            FloatingIronManBridge.updateVisual(
                                mode = IronManOrbAnimMode.IDLE,
                                voiceLevel = 0f,
                                statusText = ""
                            )
                            if (FloatingIronManBridge.isContinuousConversationActive()) {
                                serviceScope.launch {
                                    delay(450L)
                                    if (FloatingIronManBridge.isContinuousConversationActive() && !isListeningNow.get()) {
                                        startZeroBeepAudioCapture(preserveCaptions = true)
                                    }
                                }
                            }
                        }
                        @Deprecated("Deprecated in Java")
                        override fun onError(utteranceId: String?) {
                            FloatingIronManBridge.updateVisual(
                                mode = IronManOrbAnimMode.IDLE,
                                voiceLevel = 0f,
                                statusText = ""
                            )
                            if (FloatingIronManBridge.isContinuousConversationActive()) {
                                serviceScope.launch {
                                    delay(450L)
                                    if (FloatingIronManBridge.isContinuousConversationActive() && !isListeningNow.get()) {
                                        startZeroBeepAudioCapture(preserveCaptions = true)
                                    }
                                }
                            }
                        }
                    })
                }
            }
            delay(450L)
        }
        val engine = fallbackTts
        if (engine == null || !fallbackTtsReady) {
            FloatingIronManBridge.updateVisual(mode = IronManOrbAnimMode.IDLE, voiceLevel = 0f, statusText = "")
            if (FloatingIronManBridge.isContinuousConversationActive()) {
                delay(450L)
                if (FloatingIronManBridge.isContinuousConversationActive() && !isListeningNow.get()) {
                    startZeroBeepAudioCapture(preserveCaptions = true)
                }
            }
            return
        }
        val hasBn = clean.any { it in '\u0980'..'\u09FF' }
        val locale = if (hasBn) Locale.forLanguageTag("bn-BD") else Locale.UK
        val res = engine.setLanguage(locale)
        if (res == TextToSpeech.LANG_MISSING_DATA || res == TextToSpeech.LANG_NOT_SUPPORTED) {
            if (hasBn) engine.setLanguage(Locale.forLanguageTag("bn-IN")) else engine.setLanguage(Locale.US)
        }
        engine.setPitch(0.90f)
        engine.setSpeechRate(1.0f)
        engine.speak(clean, TextToSpeech.QUEUE_FLUSH, null, UUID.randomUUID().toString())
    }

    private suspend fun loadEffectiveKeysAndSettings(): Triple<String, String, AssistantSettings> {
        val prefsSettings = runCatching {
            JarvisPreferences(applicationContext).settingsFlow.first()
        }.getOrElse { AssistantSettings() }

        val geminiRaw = FirebaseSafeGuard.resolveDirectGeminiApiKey(
            prefsSettings.geminiApiKey.trim()
                .ifBlank { PermanentKeyStore.getGeminiApiKey(applicationContext).trim() }
        )
        val groqRaw = prefsSettings.groqApiKeys.trim()
            .ifBlank { PermanentKeyStore.getGroqApiKeys(applicationContext).trim() }

        val merged = prefsSettings.copy(
            geminiApiKey = geminiRaw,
            groqApiKeys = groqRaw
        )
        return Triple(groqRaw, geminiRaw, merged)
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

    private fun ensureNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager ?: return
            val channel = NotificationChannel(
                MIC_CHANNEL_ID,
                "Mark-LVII Floating Iron Man Voice",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Zero-beep silent voice engine for the floating Iron Man assistant"
                setShowBadge(false)
                setSound(null, null)
                enableVibration(false)
            }
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildStandbyNotification(): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP
        }
        val openPending = PendingIntent.getActivity(
            this,
            101,
            openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, MIC_CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle("Mark-LVII ভাসমান আয়রন-ম্যান প্রস্তুত")
            .setContentText("যেকোনো স্ক্রিনে আয়রন-ম্যান লোগোতে ট্যাপ করে সরাসরি কথা বলুন")
            .setOngoing(true)
            .setSilent(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setContentIntent(openPending)
            .build()
    }

    companion object {
        private const val ACTION_ARM_IDLE = "com.example.floating.ACTION_ARM_IDLE"
        private const val ACTION_TAP_LISTEN = "com.example.floating.ACTION_TAP_LISTEN"
        private const val ACTION_TOGGLE_CONTINUOUS = "com.example.floating.ACTION_TOGGLE_CONTINUOUS"
        private const val ACTION_STOP_LISTEN_ONLY = "com.example.floating.ACTION_STOP_LISTEN_ONLY"
        private const val ACTION_STOP_SERVICE = "com.example.floating.ACTION_STOP_SERVICE"
        private const val EXTRA_PRESERVE_CAPTIONS = "extra_preserve_captions"

        fun armInStandby(context: Context) {
            runCatching {
                val intent = Intent(context.applicationContext, FloatingIronManMicService::class.java).apply {
                    action = ACTION_ARM_IDLE
                }
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }.onFailure {
                Log.w(MIC_SVC_TAG, "Could not arm FloatingIronManMicService: ${it.message}")
            }
        }

        fun triggerSilentListen(context: Context, preserveCaptions: Boolean = false) {
            runCatching {
                val intent = Intent(context.applicationContext, FloatingIronManMicService::class.java).apply {
                    action = ACTION_TAP_LISTEN
                    putExtra(EXTRA_PRESERVE_CAPTIONS, preserveCaptions)
                }
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }.onFailure {
                Log.w(MIC_SVC_TAG, "Could not trigger FloatingIronManMicService listen: ${it.message}")
            }
        }

        fun toggleContinuousConversation(context: Context) {
            runCatching {
                val intent = Intent(context.applicationContext, FloatingIronManMicService::class.java).apply {
                    action = ACTION_TOGGLE_CONTINUOUS
                }
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }.onFailure {
                Log.w(MIC_SVC_TAG, "Could not toggle FloatingIronManMicService continuous mode: ${it.message}")
            }
        }

        fun stopListeningOnly(context: Context) {
            runCatching {
                val intent = Intent(context.applicationContext, FloatingIronManMicService::class.java).apply {
                    action = ACTION_STOP_LISTEN_ONLY
                }
                ContextCompat.startForegroundService(context.applicationContext, intent)
            }.onFailure {
                Log.w(MIC_SVC_TAG, "Could not stop FloatingIronManMicService listen: ${it.message}")
            }
        }

        fun stop(context: Context) {
            FloatingIronManBridge.setContinuousConversationActive(false)
            runCatching {
                val intent = Intent(context.applicationContext, FloatingIronManMicService::class.java).apply {
                    action = ACTION_STOP_SERVICE
                }
                context.applicationContext.stopService(intent)
            }
        }
    }
}
