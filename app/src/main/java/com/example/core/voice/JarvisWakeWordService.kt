package com.example.core.voice

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioManager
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
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.core.holocanvas.HoloCanvasEngine
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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
 * Dedicated background & screen-off "Hey Jarvis" wake-word ForegroundService.
 * - Uses a silent low-importance notification channel ("Jarvis Background Listener")
 * - Silences Android SpeechRecognizer start/stop system beeps by muting STREAM_NOTIFICATION
 *   and STREAM_SYSTEM around startListening() and unmuting cleanly once ready/stopped
 * - Uses a calm 1500ms restart delay on silence/error so it never rapidly loops or beeps
 * - Completely stops & destroys SpeechRecognizer whenever MainActivity is in the foreground
 *   and synchronously releases the microphone BEFORE Live Soul starts AudioRecord
 */
class JarvisWakeWordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListeningNow = false
    @Volatile
    private var isPausedForForeground = false
    @Volatile
    private var isDestroyed = false
    private var lastWakeTriggerAtMs = 0L
    private var wakeLock: PowerManager.WakeLock? = null

    private val areBeepStreamsMuted = AtomicBoolean(false)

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

    private val restartRunnable = Runnable {
        if (!isDestroyed && !isPausedForForeground) {
            startListeningCycle()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isDestroyed = false
        activeInstance = this
        ensureSilentChannel()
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
                pauseAndDestroyRecognizerInternal("App in foreground • Standby")
            }

            ACTION_RESUME_MIC -> {
                isPausedForForeground = false
                WakeWordServiceBridge.setMicPaused(false)
                updateNotification("Listening for \"Hey Jarvis\" / \"হে জার্ভিস\"")
                scheduleRestart(350L)
            }

            else -> {
                val startPaused = intent?.getBooleanExtra(EXTRA_START_PAUSED, false) == true
                isPausedForForeground = startPaused
                WakeWordServiceBridge.setMicPaused(startPaused)
                if (startPaused) {
                    stopRecognizerQuietly()
                    updateNotification("App in foreground • Standby")
                } else {
                    updateNotification("Listening for \"Hey Jarvis\" / \"হে জার্ভিস\"")
                    scheduleRestart(350L)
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
        stopRecognizerQuietly()
        restoreRecognizerBeepStreams()
        releaseWakeLockSafely()
        WakeWordServiceBridge.setMicPaused(false)
        WakeWordServiceBridge.setRunning(false)
        super.onDestroy()
    }

    internal fun pauseAndDestroyRecognizerInternal(statusText: String = "App in foreground • Standby"): Boolean {
        val hadActiveMic = isListeningNow || speechRecognizer != null
        isPausedForForeground = true
        WakeWordServiceBridge.setMicPaused(true)
        stopRecognizerQuietly()
        restoreRecognizerBeepStreams()
        updateNotification(statusText)
        return hadActiveMic
    }

    internal fun resumeRecognizerInternal() {
        if (isDestroyed || !hasRecordAudioPermission(this)) return
        isPausedForForeground = false
        WakeWordServiceBridge.setMicPaused(false)
        updateNotification("Listening for \"Hey Jarvis\" / \"হে জার্ভিস\"")
        scheduleRestart(350L)
    }

    private fun stopEverythingAndSelf() {
        isDestroyed = true
        if (activeInstance === this) {
            activeInstance = null
        }
        mainHandler.removeCallbacksAndMessages(null)
        stopRecognizerQuietly()
        restoreRecognizerBeepStreams()
        releaseWakeLockSafely()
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

    private fun muteRecognizerBeepStreams() {
        if (!areBeepStreamsMuted.compareAndSet(false, true)) return
        runCatching {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            am.adjustStreamVolume(
                AudioManager.STREAM_NOTIFICATION,
                AudioManager.ADJUST_MUTE,
                AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE
            )
            am.adjustStreamVolume(
                AudioManager.STREAM_SYSTEM,
                AudioManager.ADJUST_MUTE,
                AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE
            )
        }
        mainHandler.removeCallbacks(safetyUnmuteRunnable)
        mainHandler.postDelayed(safetyUnmuteRunnable, 2_200L)
    }

    private fun restoreRecognizerBeepStreams() {
        mainHandler.removeCallbacks(safetyUnmuteRunnable)
        if (!areBeepStreamsMuted.compareAndSet(true, false)) return
        runCatching {
            val am = getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
            am.adjustStreamVolume(
                AudioManager.STREAM_NOTIFICATION,
                AudioManager.ADJUST_UNMUTE,
                AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE
            )
            am.adjustStreamVolume(
                AudioManager.STREAM_SYSTEM,
                AudioManager.ADJUST_UNMUTE,
                AudioManager.FLAG_REMOVE_SOUND_AND_VIBRATE
            )
        }
    }

    private fun startAsMicrophoneForeground(): Boolean {
        val notification = buildNotification("Listening for \"Hey Jarvis\" / \"হে জার্ভিস\"")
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

    private fun scheduleRestart(delayMs: Long) {
        mainHandler.removeCallbacks(restartRunnable)
        if (!isDestroyed && !isPausedForForeground) {
            mainHandler.postDelayed(restartRunnable, delayMs.coerceAtLeast(260L))
        }
    }

    private fun stopRecognizerQuietly() {
        mainHandler.removeCallbacks(restartRunnable)
        mainHandler.removeCallbacks(pendingWakeRunnable)
        pendingWakePhraseText = null
        isListeningNow = false
        val rec = speechRecognizer
        speechRecognizer = null
        if (rec != null) {
            runCatching { rec.stopListening() }
            runCatching { rec.cancel() }
            runCatching { rec.destroy() }
        }
    }

    private var preferOfflineNextCycle: Boolean = false
    private var consecutiveWakeNetworkErrors: Int = 0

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

    private fun startListeningCycle() {
        if (isDestroyed || isPausedForForeground || isListeningNow) return
        if (!hasRecordAudioPermission(this)) {
            stopEverythingAndSelf()
            return
        }
        val canOnDevice = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            runCatching { SpeechRecognizer.isOnDeviceRecognitionAvailable(this) }.getOrDefault(false)
        if (!SpeechRecognizer.isRecognitionAvailable(this) && !canOnDevice) {
            scheduleRestart(2_000L)
            return
        }

        stopRecognizerQuietly()

        val completelyOffline = isDeviceCompletelyOffline()
        val slowNet = isSlowNetwork()
        // NEVER get trapped in broken English-only on-device STT for Bengali while online on 2G/3G/4G!
        val useOffline = completelyOffline || (preferOfflineNextCycle && canOnDevice)
        val recognizer = if (useOffline && canOnDevice && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { SpeechRecognizer.createOnDeviceSpeechRecognizer(this) }.getOrNull()
                ?: runCatching { SpeechRecognizer.createSpeechRecognizer(this) }.getOrNull()
        } else {
            runCatching { SpeechRecognizer.createSpeechRecognizer(this) }.getOrNull()
        }
        if (recognizer == null) {
            scheduleRestart(1_200L)
            return
        }
        speechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListeningNow = true
                // Delay unmute slightly past the recognizer start chime window
                mainHandler.postDelayed({ restoreRecognizerBeepStreams() }, 220L)
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                isListeningNow = false
            }

            override fun onError(error: Int) {
                isListeningNow = false
                restoreRecognizerBeepStreams()
                if (isDestroyed || isPausedForForeground) return
                // If we already captured a partial "Hey Jarvis" before a minor timeout/error, fire it immediately!
                val pending = pendingWakePhraseText
                if (!pending.isNullOrBlank()) {
                    mainHandler.removeCallbacks(pendingWakeRunnable)
                    pendingWakePhraseText = null
                    fireWakeNow(pending)
                    return
                }
                val isNetErr = error == SpeechRecognizer.ERROR_NETWORK ||
                    error == SpeechRecognizer.ERROR_NETWORK_TIMEOUT ||
                    error == SpeechRecognizer.ERROR_SERVER
                val isOnDeviceMissing = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                    (error == SpeechRecognizer.ERROR_LANGUAGE_NOT_SUPPORTED ||
                        error == SpeechRecognizer.ERROR_LANGUAGE_UNAVAILABLE)

                // If on-device recognizer failed while online, immediately switch back to cloud recognizer!
                if (useOffline && !completelyOffline) {
                    preferOfflineNextCycle = false
                    consecutiveWakeNetworkErrors = 0
                } else if (isNetErr && !useOffline && canOnDevice) {
                    consecutiveWakeNetworkErrors++
                    // Only try 1 on-device rescue cycle after 2 consecutive cloud network drops on 2G/3G
                    if (consecutiveWakeNetworkErrors >= 2) {
                        preferOfflineNextCycle = true
                        consecutiveWakeNetworkErrors = 0
                    }
                } else {
                    consecutiveWakeNetworkErrors = 0
                }

                val backoffMs = when (error) {
                    SpeechRecognizer.ERROR_NETWORK,
                    SpeechRecognizer.ERROR_NETWORK_TIMEOUT,
                    SpeechRecognizer.ERROR_SERVER -> if (slowNet) 600L else 420L
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 260L
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 850L
                    SpeechRecognizer.ERROR_AUDIO,
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> 1_600L
                    else -> 500L
                }
                scheduleRestart(backoffMs)
            }

            override fun onResults(results: Bundle?) {
                isListeningNow = false
                restoreRecognizerBeepStreams()
                preferOfflineNextCycle = false
                consecutiveWakeNetworkErrors = 0
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                if (!handleCandidates(matches, isFinalResult = true)) {
                    val pending = pendingWakePhraseText
                    if (!pending.isNullOrBlank()) {
                        mainHandler.removeCallbacks(pendingWakeRunnable)
                        pendingWakePhraseText = null
                        fireWakeNow(pending)
                    } else {
                        scheduleRestart(260L)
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
            // Recognize Bengali + English seamlessly
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-BD")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "bn-BD")
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 4)
            if (useOffline) {
                putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
            }
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, if (slowNet) 950L else 750L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, if (slowNet) 680L else 550L)
        }

        // Mute system & notification streams right before startListening() to eliminate Android's beep
        muteRecognizerBeepStreams()

        val started = runCatching {
            recognizer.startListening(recognizerIntent)
            isListeningNow = true
            true
        }.getOrDefault(false)

        if (!started) {
            isListeningNow = false
            restoreRecognizerBeepStreams()
            scheduleRestart(750L)
        }
    }

    private fun handleCandidates(candidates: List<String>, isFinalResult: Boolean): Boolean {
        if (isDestroyed || isPausedForForeground) return false
        val matchedText = candidates.firstOrNull { isWakePhraseMatch(it) } ?: return false

        if (isFinalResult) {
            mainHandler.removeCallbacks(pendingWakeRunnable)
            pendingWakePhraseText = null
            fireWakeNow(matchedText)
            return true
        }

        // On partial match ("Hey Jarvis ..."), hold briefly so any trailing command spoken in the same
        // breath (e.g. "Hey Jarvis, ইউটিউব ওপেন করো") arrives completely before waking immediately!
        pendingWakePhraseText = matchedText
        mainHandler.removeCallbacks(pendingWakeRunnable)
        mainHandler.postDelayed(pendingWakeRunnable, if (isSlowNetwork()) 520L else 420L)
        return true
    }

    private fun fireWakeNow(matchedText: String) {
        if (isDestroyed || isPausedForForeground) return
        val now = System.currentTimeMillis()
        if (now - lastWakeTriggerAtMs < 2_200L) {
            return
        }
        lastWakeTriggerAtMs = now

        // Immediately stop & destroy SpeechRecognizer so Live Soul / VoiceEngine gets clean exclusive mic access
        pauseAndDestroyRecognizerInternal("Waking JARVIS...")

        val trailing = HoloCanvasEngine.stripWakePhrase(matchedText)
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

        // 2. Notify running ViewModel/Compose bridge immediately if process is already active
        WakeWordServiceBridge.emitWakeEvent(trailingCommand)

        // 3. Bring MainActivity to the foreground even over lock screen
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

    companion object {
        private const val CHANNEL_ID = "jarvis_wake_word_channel"
        private const val NOTIFICATION_ID = 7742

        @Volatile
        private var activeInstance: JarvisWakeWordService? = null

        const val ACTION_START = "com.example.action.WAKE_WORD_START"
        const val ACTION_STOP = "com.example.action.WAKE_WORD_STOP"
        const val ACTION_PAUSE_MIC = "com.example.action.WAKE_WORD_PAUSE_MIC"
        const val ACTION_RESUME_MIC = "com.example.action.WAKE_WORD_RESUME_MIC"

        const val EXTRA_START_PAUSED = "extra_start_paused"
        const val EXTRA_WAKE_WORD_TRIGGERED = "extra_wake_word_triggered"
        const val EXTRA_WAKE_TRAILING_TEXT = "extra_wake_trailing_text"

        private val WAKE_PHRASES = listOf(
            "hey jarvis",
            "hello jarvis",
            "hi jarvis",
            "ok jarvis",
            "jarvis",
            "jarvish",
            "jarbis",
            "jarvez",
            "charvis",
            "হে জার্ভিস",
            "হে জারভিস",
            "হ্যালো জার্ভিস",
            "হ্যালো জারভিস",
            "হাই জার্ভিস",
            "হাই জারভিস",
            "ওহে জার্ভিস",
            "ওহে জারভিস",
            "জার্ভিস",
            "জারভিস",
            "জারবিস",
            "জার্বেস",
            "জারভেস",
            "জার্ভেস"
        )

        fun isWakePhraseMatch(raw: String): Boolean {
            val lower = raw.trim().lowercase(Locale.getDefault())
            if (lower.isBlank()) return false
            return WAKE_PHRASES.any { lower.contains(it) }
        }

        fun hasRecordAudioPermission(context: Context): Boolean {
            return ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO
            ) == PackageManager.PERMISSION_GRANTED
        }

        /**
         * Synchronously stops and destroys SpeechRecognizer on the main looper BEFORE
         * Live Soul starts AudioRecord, guaranteeing ZERO microphone conflict.
         * Returns true if a SpeechRecognizer instance was actively released.
         */
        fun releaseMicrophoneSync(context: Context): Boolean {
            val svc = activeInstance
            if (svc != null) {
                if (Looper.myLooper() == Looper.getMainLooper()) {
                    return svc.pauseAndDestroyRecognizerInternal("App in foreground • Standby")
                }
                val latch = CountDownLatch(1)
                var released = false
                Handler(Looper.getMainLooper()).post {
                    released = runCatching {
                        svc.pauseAndDestroyRecognizerInternal("App in foreground • Standby")
                    }.getOrDefault(false)
                    latch.countDown()
                }
                runCatching { latch.await(450L, TimeUnit.MILLISECONDS) }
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
                    runCatching { svc.pauseAndDestroyRecognizerInternal("App in foreground • Standby") }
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
            // If service is already alive in-process, resume directly without triggering Android 14+ FGS background start!
            activeInstance?.let { svc ->
                Handler(Looper.getMainLooper()).post {
                    runCatching { svc.resumeRecognizerInternal() }
                }
                return
            }
            // Only send resume intent if the foreground service is ALREADY running — NEVER call startForegroundService()
            // from onPause/background (which causes ForegroundServiceDidNotStartInTimeException on Android 14+/MIUI!)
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
