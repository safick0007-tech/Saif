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
 * - Continuously listens with lightweight SpeechRecognizer restart loop
 * - Automatically pauses its mic whenever foreground Live Soul is active (zero mic conflict)
 * - Wakes the screen briefly and brings MainActivity forward to launch Live Soul + inline Holo-Canvas
 */
class JarvisWakeWordService : Service() {

    private val mainHandler = Handler(Looper.getMainLooper())
    private var speechRecognizer: SpeechRecognizer? = null
    private var isListeningNow = false
    private var isPausedForForeground = false
    private var isDestroyed = false
    private var lastWakeTriggerAtMs = 0L
    private var wakeLock: PowerManager.WakeLock? = null

    private val restartRunnable = Runnable {
        if (!isDestroyed && !isPausedForForeground) {
            startListeningCycle()
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isDestroyed = false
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
                isPausedForForeground = true
                WakeWordServiceBridge.setMicPaused(true)
                stopRecognizerQuietly()
                updateNotification("Live Soul active in foreground • Standby")
            }

            ACTION_RESUME_MIC -> {
                isPausedForForeground = false
                WakeWordServiceBridge.setMicPaused(false)
                updateNotification("Listening for \"Hey Jarvis\" / \"হে জার্ভিস\"")
                scheduleRestart(450L)
            }

            else -> {
                val startPaused = intent?.getBooleanExtra(EXTRA_START_PAUSED, false) == true
                isPausedForForeground = startPaused
                WakeWordServiceBridge.setMicPaused(startPaused)
                if (startPaused) {
                    stopRecognizerQuietly()
                    updateNotification("Live Soul active in foreground • Standby")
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
        mainHandler.removeCallbacksAndMessages(null)
        stopRecognizerQuietly()
        releaseWakeLockSafely()
        WakeWordServiceBridge.setMicPaused(false)
        WakeWordServiceBridge.setRunning(false)
        super.onDestroy()
    }

    private fun stopEverythingAndSelf() {
        isDestroyed = true
        mainHandler.removeCallbacksAndMessages(null)
        stopRecognizerQuietly()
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
            mainHandler.postDelayed(restartRunnable, delayMs)
        }
    }

    private fun stopRecognizerQuietly() {
        mainHandler.removeCallbacks(restartRunnable)
        isListeningNow = false
        val rec = speechRecognizer
        speechRecognizer = null
        if (rec != null) {
            runCatching { rec.stopListening() }
            runCatching { rec.cancel() }
            runCatching { rec.destroy() }
        }
    }

    private fun startListeningCycle() {
        if (isDestroyed || isPausedForForeground || isListeningNow) return
        if (!hasRecordAudioPermission(this)) {
            stopEverythingAndSelf()
            return
        }
        if (!SpeechRecognizer.isRecognitionAvailable(this)) {
            scheduleRestart(3_000L)
            return
        }

        stopRecognizerQuietly()

        val recognizer = runCatching { SpeechRecognizer.createSpeechRecognizer(this) }.getOrNull()
        if (recognizer == null) {
            scheduleRestart(2_500L)
            return
        }
        speechRecognizer = recognizer

        recognizer.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {
                isListeningNow = true
            }

            override fun onBeginningOfSpeech() = Unit
            override fun onRmsChanged(rmsdB: Float) = Unit
            override fun onBufferReceived(buffer: ByteArray?) = Unit

            override fun onEndOfSpeech() {
                isListeningNow = false
            }

            override fun onError(error: Int) {
                isListeningNow = false
                if (isDestroyed || isPausedForForeground) return
                val backoffMs = when (error) {
                    SpeechRecognizer.ERROR_NO_MATCH,
                    SpeechRecognizer.ERROR_SPEECH_TIMEOUT -> 350L
                    SpeechRecognizer.ERROR_RECOGNIZER_BUSY -> 1_100L
                    SpeechRecognizer.ERROR_AUDIO,
                    SpeechRecognizer.ERROR_INSUFFICIENT_PERMISSIONS -> 2_200L
                    else -> 1_000L
                }
                scheduleRestart(backoffMs)
            }

            override fun onResults(results: Bundle?) {
                isListeningNow = false
                val matches = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                if (!handleCandidates(matches)) {
                    scheduleRestart(350L)
                }
            }

            override fun onPartialResults(partialResults: Bundle?) {
                val partials = partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION).orEmpty()
                handleCandidates(partials)
            }

            override fun onEvent(eventType: Int, params: Bundle?) = Unit
        })

        val recognizerIntent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            // Recognize Bengali + English seamlessly
            putExtra(RecognizerIntent.EXTRA_LANGUAGE, "bn-IN")
            putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, "bn-IN")
            putExtra(RecognizerIntent.EXTRA_ONLY_RETURN_LANGUAGE_PREFERENCE, false)
            putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            putExtra(RecognizerIntent.EXTRA_MAX_RESULTS, 3)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 1_400L)
            putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 1_100L)
        }

        val started = runCatching {
            recognizer.startListening(recognizerIntent)
            isListeningNow = true
            true
        }.getOrDefault(false)

        if (!started) {
            isListeningNow = false
            scheduleRestart(1_500L)
        }
    }

    private fun handleCandidates(candidates: List<String>): Boolean {
        if (isDestroyed || isPausedForForeground) return false
        val matchedText = candidates.firstOrNull { isWakePhraseMatch(it) } ?: return false

        val now = System.currentTimeMillis()
        if (now - lastWakeTriggerAtMs < 2_500L) {
            return true
        }
        lastWakeTriggerAtMs = now

        // Immediately release microphone so Live Soul gets clean audio input
        isPausedForForeground = true
        WakeWordServiceBridge.setMicPaused(true)
        stopRecognizerQuietly()
        updateNotification("Waking JARVIS...")

        val trailing = HoloCanvasEngine.stripWakePhrase(matchedText)
        triggerScreenWakeAndLaunch(trailing)
        return true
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
            "হে জার্ভিস",
            "হ্যালো জার্ভিস",
            "হাই জার্ভিস",
            "ওহে জার্ভিস",
            "জার্ভিস"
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
            if (!WakeWordServiceBridge.isServiceRunning.value) return
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = ACTION_PAUSE_MIC
            }
            runCatching { context.startService(intent) }
        }

        fun resumeMic(context: Context) {
            if (!hasRecordAudioPermission(context)) return
            val intent = Intent(context, JarvisWakeWordService::class.java).apply {
                action = if (WakeWordServiceBridge.isServiceRunning.value) ACTION_RESUME_MIC else ACTION_START
                putExtra(EXTRA_START_PAUSED, false)
            }
            runCatching {
                if (WakeWordServiceBridge.isServiceRunning.value) {
                    context.startService(intent)
                } else {
                    ContextCompat.startForegroundService(context, intent)
                }
            }
        }
    }
}
