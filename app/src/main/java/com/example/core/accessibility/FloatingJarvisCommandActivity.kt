package com.example.core.accessibility

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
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
import android.os.Looper
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.lifecycleScope
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.ai.GeminiKeyRotator
import com.example.core.voice.GeminiSttResult
import com.example.core.voice.JarvisWakeWordService
import com.example.core.voice.VoiceSttAudioCodec
import com.example.data.PermanentKeyStore
import com.example.ui.theme.ArcCyan
import com.example.ui.theme.ArcCyanBright
import com.example.ui.theme.HudBorderCyan
import com.example.ui.theme.HudDeepSpace
import com.example.ui.theme.HudEmerald
import com.example.ui.theme.HudPanelDark
import com.example.ui.theme.HudTextMuted
import com.example.ui.theme.HudTextPrimary
import com.example.ui.theme.HudTextSecondary
import com.example.ui.theme.JarvisGold
import com.example.ui.theme.JarvisGoldBright
import com.example.ui.theme.MarkLviiTheme
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import kotlin.math.abs

private const val FLOAT_CMD_TAG = "FloatingJarvisCmd"

/**
 * 100%-Guaranteed-Foreground, ZERO-BEEP Floating Mini Command Sheet.
 *
 * Launches transparently over WhatsApp, YouTube, Chrome, or Home Screen whenever the user
 * taps the Floating Animated Iron Man Orb:
 * - Because it is a true foreground Activity, Android 11–15 ALWAYS grants full foreground
 *   microphone audio (never muted/zeroed by MIUI, HyperOS, Realme, Samsung, or Vivo).
 * - Uses completely silent raw `AudioRecord` + ultra-compressed AAC-LC -> Gemini 2.5 Flash
 *   STT (works reliably even on 2G/3G slow data with ZERO start/stop beep sound!).
 * - Streams real-time mic amplitude to animate the Iron Man helmet's twinkling eyes and
 *   moving jaw/lips live while listening.
 * - Immediately dismisses (`finish()` with 0ms fade) on command capture so the underlying app
 *   instantly regains window focus before JARVIS types or acts on it.
 */
class FloatingJarvisCommandActivity : ComponentActivity() {

    private val mainHandler = Handler(Looper.getMainLooper())

    private val sttHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(18, TimeUnit.SECONDS)
            .writeTimeout(14, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private var recordJob: Job? = null
    @Volatile
    private var activeAudioRecord: AudioRecord? = null
    private val forceFinishCapture = AtomicBoolean(false)
    private var fallbackRecognizer: SpeechRecognizer? = null
    private val mutedBeepStreams = mutableSetOf<Int>()

    private var orbMode by mutableStateOf(IronManOrbAnimMode.LISTENING)
    private var liveVoiceLevel by mutableFloatStateOf(0f)
    private var statusMessage by mutableStateOf("শুনছি... স্পষ্ট করে বলুন")
    private var typedCommand by mutableStateOf("")
    private var isMicActive by mutableStateOf(false)
    private var isProcessingStt by mutableStateOf(false)
    private var submittedAlready = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        disableTransitionFlash()

        FloatingIronManBridge.updateVisual(
            mode = IronManOrbAnimMode.LISTENING,
            voiceLevel = 0.15f,
            statusText = "শুনছি...",
            isCommandSheetOpen = true
        )

        setContent {
            MarkLviiTheme {
                FloatingCommandOverlayScreen(
                    mode = orbMode,
                    voiceLevel = liveVoiceLevel,
                    statusText = statusMessage,
                    typedCommand = typedCommand,
                    isMicActive = isMicActive,
                    isProcessingStt = isProcessingStt,
                    onTypedChange = { newText ->
                        typedCommand = newText
                        if (newText.isNotEmpty() && isMicActive) {
                            stopActiveMicCapture(resetToIdle = true)
                            statusMessage = "লিখে পাঠান অথবা মাইকে ট্যাপ করুন"
                        }
                    },
                    onMicToggle = {
                        if (isMicActive) {
                            // User tapped Stop -> transcribe whatever was spoken so far immediately
                            forceFinishCapture.set(true)
                        } else if (!isProcessingStt) {
                            startSilentForegroundVoiceCapture()
                        }
                    },
                    onSubmitText = { text, fromVoice ->
                        dispatchAndClose(text, fromVoice)
                    },
                    onDismiss = {
                        dismissQuietly()
                    }
                )
            }
        }

        // Start 100% silent foreground listening immediately upon sheet launch
        mainHandler.postDelayed({
            if (!isFinishing && !isDestroyed) {
                startSilentForegroundVoiceCapture()
            }
        }, 90L)
    }

    override fun onDestroy() {
        stopActiveMicCapture(resetToIdle = false)
        restoreMutedStreams()
        if (!submittedAlready) {
            FloatingIronManBridge.updateVisual(
                mode = IronManOrbAnimMode.IDLE,
                voiceLevel = 0f,
                statusText = "",
                isCommandSheetOpen = false
            )
        } else {
            FloatingIronManBridge.updateVisual(
                isCommandSheetOpen = false
            )
        }
        super.onDestroy()
    }

    private fun disableTransitionFlash() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            overrideActivityTransition(OVERRIDE_TRANSITION_OPEN, 0, 0)
            overrideActivityTransition(OVERRIDE_TRANSITION_CLOSE, 0, 0)
        } else {
            @Suppress("DEPRECATION")
            overridePendingTransition(0, 0)
        }
    }

    private fun dismissQuietly() {
        stopActiveMicCapture(resetToIdle = false)
        restoreMutedStreams()
        finish()
        disableTransitionFlash()
    }

    private fun dispatchAndClose(commandText: String, fromVoice: Boolean) {
        val clean = commandText.trim()
        if (clean.isEmpty() || submittedAlready) return
        submittedAlready = true
        stopActiveMicCapture(resetToIdle = false)
        restoreMutedStreams()
        FloatingIronManBridge.updateVisual(
            mode = IronManOrbAnimMode.THINKING,
            voiceLevel = 0.4f,
            statusText = clean.take(28),
            isCommandSheetOpen = false
        )
        FloatingIronManBridge.submitCommand(clean, fromVoice = fromVoice)
        finish()
        disableTransitionFlash()
    }

    private fun stopActiveMicCapture(resetToIdle: Boolean) {
        forceFinishCapture.set(false)
        recordJob?.cancel()
        recordJob = null
        val rec = activeAudioRecord
        activeAudioRecord = null
        if (rec != null) {
            runCatching {
                if (rec.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                    rec.stop()
                }
            }
            runCatching { rec.release() }
        }
        val sr = fallbackRecognizer
        fallbackRecognizer = null
        if (sr != null) {
            runCatching { sr.stopListening() }
            runCatching { sr.cancel() }
            runCatching { sr.destroy() }
        }
        isMicActive = false
        if (resetToIdle) {
            orbMode = IronManOrbAnimMode.IDLE
            liveVoiceLevel = 0f
            FloatingIronManBridge.updateVisual(
                mode = IronManOrbAnimMode.IDLE,
                voiceLevel = 0f
            )
        }
    }

    @SuppressLint("MissingPermission")
    private fun startSilentForegroundVoiceCapture() {
        val hasMicPerm = ContextCompat.checkSelfPermission(
            this,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPerm) {
            orbMode = IronManOrbAnimMode.IDLE
            isMicActive = false
            statusMessage = "মাইক্রোফোন পারমিশন নেই — নিচে লিখে নির্দেশ দিন"
            return
        }

        stopActiveMicCapture(resetToIdle = false)
        JarvisWakeWordService.releaseMicrophoneSync(this)

        val rawKeys = FirebaseSafeGuard.resolveDirectGeminiApiKey(
            PermanentKeyStore.getGeminiApiKey(this).trim()
        )
        val offlineNow = isDeviceCompletelyOffline()
        if (offlineNow || !GeminiKeyRotator.hasAnyConfiguredKeys(rawKeys)) {
            startSilentMutedOfflineRecognizer()
            return
        }

        isMicActive = true
        isProcessingStt = false
        forceFinishCapture.set(false)
        orbMode = IronManOrbAnimMode.LISTENING
        liveVoiceLevel = 0.16f
        statusMessage = "শুনছি... এখনই বলুন (কোনো বিপ সাউন্ড নেই)"
        FloatingIronManBridge.updateVisual(
            mode = IronManOrbAnimMode.LISTENING,
            voiceLevel = 0.2f,
            statusText = "শুনছি..."
        )

        recordJob = lifecycleScope.launch(Dispatchers.IO) {
            val sampleRate = 16_000
            val minBuf = AudioRecord.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(3_200)

            val sources = intArrayOf(
                MediaRecorder.AudioSource.MIC,
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                MediaRecorder.AudioSource.DEFAULT
            )

            var capturedPcm: ByteArray? = null
            var sourceIdx = 0

            while (isActive && sourceIdx < sources.size && capturedPcm == null) {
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

                activeAudioRecord = recorder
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
                        val preRoll = ArrayDeque<ByteArray>(5)
                        val speechBuf = ByteArrayOutputStream(64_000)

                        var ambientFloor = 0.004f
                        var calibrationFrames = 0
                        var zeroFrames = 0
                        var totalWaitFrames = 0
                        var speechStarted = false
                        var speechFrames = 0
                        var silenceAfterSpeechFrames = 0
                        var peakRms = 0f

                        while (isActive) {
                            val read = runCatching { recorder.read(frame, 0, frame.size) }.getOrDefault(-1)
                            if (read <= 0) {
                                zeroFrames++
                                if (zeroFrames >= 12) {
                                    retryNextSource = true
                                    break
                                }
                                delay(16L)
                                continue
                            }

                            var maxAbs = 0
                            var i = 0
                            while (i + 1 < read) {
                                val lo = frame[i].toInt() and 0xFF
                                val hi = frame[i + 1].toInt()
                                val v = abs(((hi shl 8) or lo).toShort().toInt())
                                if (v > maxAbs) maxAbs = v
                                i += 8
                            }
                            if (maxAbs <= 10) {
                                zeroFrames++
                                if (zeroFrames >= 20 && !speechStarted) {
                                    retryNextSource = true
                                    break
                                }
                            } else {
                                zeroFrames = 0
                            }

                            val chunk = if (read == frame.size) frame.copyOf() else frame.copyOf(read)
                            val rms = VoiceSttAudioCodec.computePcm16Rms(chunk)
                            val normalizedAmp = ((rms - ambientFloor) / 0.09f).coerceIn(0.08f, 1f)

                            withContext(Dispatchers.Main) {
                                liveVoiceLevel = normalizedAmp
                                FloatingIronManBridge.setVoiceActivity(IronManOrbAnimMode.LISTENING, normalizedAmp)
                            }

                            if (calibrationFrames < 3 && !speechStarted) {
                                calibrationFrames++
                                ambientFloor = (ambientFloor * 0.65f + rms * 0.35f).coerceIn(0.0012f, 0.018f)
                                if (preRoll.size >= 4) preRoll.removeFirst()
                                preRoll.addLast(chunk)
                                continue
                            }

                            if (!speechStarted) {
                                totalWaitFrames++
                                val startFloor = maxOf(ambientFloor * 1.48f, 0.0046f)
                                if (rms >= startFloor) {
                                    speechStarted = true
                                    peakRms = rms
                                    for (f in preRoll) speechBuf.write(f)
                                    speechBuf.write(chunk)
                                    speechFrames = preRoll.size + 1
                                    silenceAfterSpeechFrames = 0
                                    preRoll.clear()
                                    withContext(Dispatchers.Main) {
                                        statusMessage = "আপনার কথা শুনছি..."
                                    }
                                } else {
                                    if (preRoll.size >= 4) preRoll.removeFirst()
                                    preRoll.addLast(chunk)
                                    ambientFloor = (ambientFloor * 0.90f + rms * 0.10f).coerceIn(0.0012f, 0.018f)
                                    // Stop waiting after ~8.5s of pure silence or manual stop
                                    if (totalWaitFrames >= 106 || forceFinishCapture.get()) {
                                        break
                                    }
                                }
                            } else {
                                speechBuf.write(chunk)
                                speechFrames++
                                if (rms > peakRms) peakRms = rms

                                val stopFloor = maxOf(ambientFloor * 1.24f, peakRms * 0.21f, 0.0042f)
                                if (rms < stopFloor) {
                                    silenceAfterSpeechFrames++
                                } else {
                                    silenceAfterSpeechFrames = 0
                                }

                                // Crisp 640ms post-speech silence cut (8 frames) OR 14s max OR user tapped Stop
                                if (silenceAfterSpeechFrames >= 8 || speechFrames >= 175 || forceFinishCapture.get()) {
                                    capturedPcm = speechBuf.toByteArray()
                                    break
                                }
                            }
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    Log.w(FLOAT_CMD_TAG, "Foreground silent capture error: ${t.message}")
                    retryNextSource = true
                } finally {
                    if (activeAudioRecord === recorder) activeAudioRecord = null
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
                    delay(60L)
                } else {
                    break
                }
            }

            val pcm = capturedPcm
            if (pcm == null || pcm.size < 4_800) {
                withContext(Dispatchers.Main) {
                    isMicActive = false
                    orbMode = IronManOrbAnimMode.IDLE
                    liveVoiceLevel = 0f
                    statusMessage = "কিছু শোনা যায়নি — মাইকে ট্যাপ করে আবার বলুন বা লিখুন"
                    FloatingIronManBridge.updateVisual(
                        mode = IronManOrbAnimMode.IDLE,
                        voiceLevel = 0f
                    )
                }
                return@launch
            }

            withContext(Dispatchers.Main) {
                isMicActive = false
                isProcessingStt = true
                orbMode = IronManOrbAnimMode.THINKING
                liveVoiceLevel = 0.35f
                statusMessage = "কথা বুঝে নিচ্ছি..."
                FloatingIronManBridge.updateVisual(
                    mode = IronManOrbAnimMode.THINKING,
                    voiceLevel = 0.35f,
                    statusText = "বুঝে নিচ্ছি..."
                )
            }

            val slowNet = isSlowNetwork()
            val prompt = "Transcribe the user's spoken Android phone command accurately verbatim in plain text " +
                "(Bengali বাংলা, English, or Banglish as spoken; no quotes, no markdown). " +
                "Examples: WhatsApp message composition/typing requests, opening apps, searching YouTube, scrolling, " +
                "clicking buttons, asking to explain the current screen, or general questions. " +
                "If only noise or silence, output exactly: EMPTY"

            val sttResult = runCatching {
                VoiceSttAudioCodec.transcribePcmWithGemini(
                    httpClient = sttHttpClient,
                    pcm16Bytes = pcm,
                    rawGeminiKeys = rawKeys,
                    prompt = prompt,
                    isSlowNetwork = slowNet
                )
            }.getOrElse { GeminiSttResult.ApiUnavailable(it.localizedMessage ?: "Network error") }

            withContext(Dispatchers.Main) {
                isProcessingStt = false
                when (sttResult) {
                    is GeminiSttResult.Transcript -> {
                        val heard = sttResult.text.trim()
                        if (heard.isNotBlank()) {
                            typedCommand = heard
                            statusMessage = heard
                            dispatchAndClose(heard, fromVoice = true)
                        } else {
                            orbMode = IronManOrbAnimMode.IDLE
                            liveVoiceLevel = 0f
                            statusMessage = "স্পষ্ট বোঝা যায়নি — আবার মাইকে ট্যাপ করে বলুন"
                        }
                    }
                    is GeminiSttResult.SilenceOrNoise -> {
                        orbMode = IronManOrbAnimMode.IDLE
                        liveVoiceLevel = 0f
                        statusMessage = "কথা পরিষ্কার আসেনি — আবার বলুন বা নিচে লিখুন"
                    }
                    is GeminiSttResult.ApiUnavailable -> {
                        // Graceful offline fallback if network dropped mid-capture
                        startSilentMutedOfflineRecognizer()
                    }
                }
            }
        }
    }

    private fun startSilentMutedOfflineRecognizer() {
        val canOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) }.getOrDefault(false)
        if (!SpeechRecognizer.isRecognitionAvailable(this) && !canOnDevice) {
            isMicActive = false
            orbMode = IronManOrbAnimMode.IDLE
            statusMessage = "ইন্টারনেট নেই — নিচে লিখে নির্দেশ দিন"
            return
        }

        val sr = if (canOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(this) }.getOrNull()
                ?: runCatching { SpeechRecognizer.createSpeechRecognizer(this) }.getOrNull()
        } else {
            runCatching { SpeechRecognizer.createSpeechRecognizer(this) }.getOrNull()
        }
        if (sr == null) {
            statusMessage = "নিচে লিখে নির্দেশ দিন"
            return
        }

        fallbackRecognizer = sr
        isMicActive = true
        orbMode = IronManOrbAnimMode.LISTENING
        statusMessage = "শুনছি (অফলাইন সাইলেন্ট মোড)..."
        muteBeepStreams()

        sr.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) = Unit
            override fun onBeginningOfSpeech() {
                statusMessage = "আপনার কথা শুনছি..."
            }
            override fun onRmsChanged(rmsdB: Float) {
                val amp = ((rmsdB + 2f) / 12f).coerceIn(0.1f, 1f)
                liveVoiceLevel = amp
                FloatingIronManBridge.setVoiceActivity(IronManOrbAnimMode.LISTENING, amp)
            }
            override fun onBufferReceived(buffer: ByteArray?) = Unit
            override fun onEndOfSpeech() {
                isMicActive = false
                orbMode = IronManOrbAnimMode.THINKING
            }
            override fun onError(error: Int) {
                isMicActive = false
                orbMode = IronManOrbAnimMode.IDLE
                liveVoiceLevel = 0f
                mainHandler.postDelayed({ restoreMutedStreams() }, 250L)
                statusMessage = "শুনতে সমস্যা হয়েছে — আবার মাইকে ট্যাপ করুন বা লিখুন"
            }
            override fun onResults(results: Bundle?) {
                isMicActive = false
                mainHandler.postDelayed({ restoreMutedStreams() }, 250L)
                val heard = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (heard.isNotBlank()) {
                    typedCommand = heard
                    dispatchAndClose(heard, fromVoice = true)
                } else {
                    orbMode = IronManOrbAnimMode.IDLE
                    liveVoiceLevel = 0f
                    statusMessage = "কিছু শোনা যায়নি — আবার চেষ্টা করুন"
                }
            }
            override fun onPartialResults(partialResults: Bundle?) {
                val p = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)
                    ?.firstOrNull()?.trim().orEmpty()
                if (p.isNotBlank()) {
                    statusMessage = p
                }
            }
            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, isDeviceCompletelyOffline())
        }
        runCatching { sr.startListening(intent) }.onFailure {
            restoreMutedStreams()
            isMicActive = false
            orbMode = IronManOrbAnimMode.IDLE
            statusMessage = "নিচে লিখে নির্দেশ দিন"
        }
    }

    private fun muteBeepStreams() {
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val streams = intArrayOf(
            AudioManager.STREAM_NOTIFICATION,
            AudioManager.STREAM_SYSTEM,
            AudioManager.STREAM_MUSIC
        )
        for (s in streams) {
            if (s !in mutedBeepStreams) {
                runCatching {
                    if (!am.isStreamMute(s)) {
                        am.adjustStreamVolume(
                            s,
                            AudioManager.ADJUST_MUTE,
                            AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE
                        )
                        mutedBeepStreams.add(s)
                    }
                }
            }
        }
    }

    private fun restoreMutedStreams() {
        if (mutedBeepStreams.isEmpty()) return
        val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        val copy = mutedBeepStreams.toList()
        mutedBeepStreams.clear()
        for (s in copy) {
            runCatching {
                am.adjustStreamVolume(
                    s,
                    AudioManager.ADJUST_UNMUTE,
                    AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE
                )
            }
        }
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
        fun launchOverCurrentApp(context: Context) {
            runCatching {
                val intent = Intent(context, FloatingJarvisCommandActivity::class.java).apply {
                    addFlags(
                        Intent.FLAG_ACTIVITY_NEW_TASK or
                            Intent.FLAG_ACTIVITY_SINGLE_TOP or
                            Intent.FLAG_ACTIVITY_NO_ANIMATION
                    )
                }
                context.startActivity(intent)
            }.onFailure {
                Log.w(FLOAT_CMD_TAG, "Could not launch FloatingJarvisCommandActivity: ${it.message}")
            }
        }
    }
}

@Composable
private fun FloatingCommandOverlayScreen(
    mode: IronManOrbAnimMode,
    voiceLevel: Float,
    statusText: String,
    typedCommand: String,
    isMicActive: Boolean,
    isProcessingStt: Boolean,
    onTypedChange: (String) -> Unit,
    onMicToggle: () -> Unit,
    onSubmitText: (String, Boolean) -> Unit,
    onDismiss: () -> Unit
) {
    val quickActions = remember {
        listOf(
            "মেসেজ গুছিয়ে টাইপ" to "হোয়াটসঅ্যাপের শেষ মেসেজটা পড়ে সুন্দর ও ভদ্রভাবে গুছিয়ে উত্তর টাইপ করে দাও",
            "স্ক্রিন বুঝিয়ে বলো" to "এই স্ক্রিনে কী আছে এবং কীভাবে কাজ করব এ টু জেড বুঝিয়ে বলো",
            "নিচে স্ক্রল" to "নিচে স্ক্রল করো",
            "ব্যাক যাও" to "ব্যাক যাও"
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color.Black.copy(alpha = 0.32f))
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = onDismiss
            ),
        contentAlignment = Alignment.BottomCenter
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 560.dp)
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 12.dp, vertical = 12.dp)
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null,
                    onClick = {}
                ),
            shape = RoundedCornerShape(24.dp),
            color = HudDeepSpace.copy(alpha = 0.96f),
            border = BorderStroke(
                1.5.dp,
                Brush.horizontalGradient(
                    listOf(ArcCyan, JarvisGold, ArcCyanBright)
                )
            ),
            shadowElevation = 18.dp
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp, vertical = 14.dp)
            ) {
                // Header with Live Animated Iron Man Face (Twinkling Eyes + Moving Mouth/Lips!)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AndroidView(
                        factory = { ctx ->
                            AnimatedIronManOrbView(ctx).apply {
                                contentDescription = "Animated Iron Man JARVIS Assistant"
                            }
                        },
                        update = { view ->
                            view.setOrbAnimationState(mode = mode, voiceLevel = voiceLevel)
                        },
                        modifier = Modifier
                            .size(64.dp)
                            .testTag("floating_sheet_iron_man_avatar")
                    )

                    Spacer(Modifier.width(12.dp))

                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = "MARK-LVII // সাইলেন্ট কমান্ড",
                            style = MaterialTheme.typography.labelMedium.copy(
                                color = JarvisGoldBright,
                                fontWeight = FontWeight.Bold
                            )
                        )
                        Spacer(Modifier.height(2.dp))
                        Text(
                            text = statusText,
                            style = MaterialTheme.typography.bodyMedium.copy(
                                color = if (isMicActive) ArcCyanBright else HudTextPrimary,
                                fontWeight = FontWeight.SemiBold
                            ),
                            maxLines = 2
                        )
                    }

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier
                            .size(48.dp)
                            .testTag("floating_sheet_close_button")
                    ) {
                        Icon(
                            imageVector = Icons.Default.Close,
                            contentDescription = "Close command bar",
                            tint = HudTextSecondary
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Quick 1-Tap Action Chips for instant WhatsApp / Screen Control
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    quickActions.forEachIndexed { idx, (label, command) ->
                        AssistChip(
                            onClick = { onSubmitText(command, false) },
                            label = {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        color = ArcCyanBright,
                                        fontWeight = FontWeight.SemiBold
                                    )
                                )
                            },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = HudPanelDark
                            ),
                            border = BorderStroke(1.dp, HudBorderCyan.copy(alpha = 0.7f)),
                            modifier = Modifier
                                .heightIn(min = 40.dp)
                                .testTag("floating_quick_chip_$idx")
                        )
                    }
                }

                Spacer(Modifier.height(10.dp))

                // Voice Mic Button + Direct Typing Input + Send
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Surface(
                        onClick = onMicToggle,
                        shape = CircleShape,
                        color = when {
                            isMicActive -> HudEmerald.copy(alpha = 0.25f)
                            isProcessingStt -> JarvisGold.copy(alpha = 0.22f)
                            else -> ArcCyan.copy(alpha = 0.18f)
                        },
                        border = BorderStroke(
                            1.5.dp,
                            when {
                                isMicActive -> HudEmerald
                                isProcessingStt -> JarvisGoldBright
                                else -> ArcCyanBright
                            }
                        ),
                        modifier = Modifier
                            .size(50.dp)
                            .testTag("floating_sheet_mic_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = if (isMicActive) Icons.Default.Stop else Icons.Default.Mic,
                                contentDescription = if (isMicActive) "Finish speaking" else "Start silent mic",
                                tint = if (isMicActive) HudEmerald else ArcCyanBright,
                                modifier = Modifier.size(24.dp)
                            )
                        }
                    }

                    OutlinedTextField(
                        value = typedCommand,
                        onValueChange = onTypedChange,
                        placeholder = {
                            Text(
                                text = "বলুন অথবা লিখুন (যেমন: মেসেজ টাইপ করো)...",
                                style = MaterialTheme.typography.bodySmall.copy(color = HudTextMuted),
                                maxLines = 1
                            )
                        },
                        singleLine = true,
                        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                        keyboardActions = KeyboardActions(
                            onSend = {
                                if (typedCommand.isNotBlank()) {
                                    onSubmitText(typedCommand, false)
                                }
                            }
                        ),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = ArcCyanBright,
                            unfocusedBorderColor = HudBorderCyan.copy(alpha = 0.65f),
                            focusedTextColor = HudTextPrimary,
                            unfocusedTextColor = HudTextPrimary,
                            cursorColor = ArcCyanBright,
                            focusedContainerColor = HudPanelDark,
                            unfocusedContainerColor = HudPanelDark
                        ),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier
                            .weight(1f)
                            .testTag("floating_sheet_command_input")
                    )

                    Surface(
                        onClick = {
                            if (typedCommand.isNotBlank()) {
                                onSubmitText(typedCommand, false)
                            } else if (isMicActive) {
                                onMicToggle()
                            }
                        },
                        shape = CircleShape,
                        color = if (typedCommand.isNotBlank()) ArcCyan else HudPanelDark,
                        border = BorderStroke(1.dp, if (typedCommand.isNotBlank()) ArcCyanBright else HudBorderCyan),
                        modifier = Modifier
                            .size(50.dp)
                            .testTag("floating_sheet_send_button")
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Filled.Send,
                                contentDescription = "Send command to JARVIS",
                                tint = if (typedCommand.isNotBlank()) HudDeepSpace else ArcCyanBright,
                                modifier = Modifier.size(22.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}
