package com.example.core.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioFocusRequest
import android.media.AudioManager
import android.media.AudioRecordingConfiguration
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telephony.PhoneStateListener
import android.telephony.TelephonyCallback
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.concurrent.Executors

private const val TAG = "AudioConflictMonitor"

enum class AudioConflictReason {
    NONE,
    PHONE_CALL,
    OTHER_APP_MIC_OR_AUDIO
}

enum class PhoneCallState {
    IDLE,
    RINGING,
    OFFHOOK
}

/**
 * Monitors Android `TelephonyCallback` (API 31+), `PhoneStateListener` (API 24-30),
 * `AudioManager.OnModeChangedListener`, `AudioRecordingCallback`, and `AudioFocus` so JARVIS:
 * 1. Detects `CALL_STATE_RINGING` and can optionally listen for voice-activated call answering.
 * 2. IMMEDIATELY pauses JARVIS's microphone the instant a call enters `CALL_STATE_OFFHOOK`
 *    (answered/active call) or when WhatsApp / Camera / Voice Recorder takes the mic.
 * 3. Automatically resumes ONLY after `CALL_STATE_IDLE` and mic conflicts clear.
 */
class AudioConflictMonitor(
    private val context: Context,
    private val onConflictChanged: (AudioConflictReason) -> Unit,
    private val onCallStateChanged: (PhoneCallState) -> Unit = {}
) {
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
    private val telephonyManager = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
    private val mainHandler = Handler(Looper.getMainLooper())
    private val callbackExecutor = Executors.newSingleThreadExecutor()

    @Volatile
    private var telephonyCallState: PhoneCallState = PhoneCallState.IDLE

    @Volatile
    private var audioModeCallState: PhoneCallState = PhoneCallState.IDLE

    @Volatile
    private var allowListeningWhileRinging: Boolean = false

    @Volatile
    private var isOtherAppRecording = false

    @Volatile
    private var isAudioFocusLost = false

    @Volatile
    private var jarvisSelfRecordingActive = false

    @Volatile
    private var started = false

    private var lastReportedReason = AudioConflictReason.NONE
    private var lastReportedCallState = PhoneCallState.IDLE
    private var modeChangedListener: Any? = null
    private var telephonyCallbackObj: Any? = null

    @Suppress("DEPRECATION")
    private var legacyPhoneStateListener: PhoneStateListener? = null
    private var audioFocusRequest: AudioFocusRequest? = null

    private val recordingCallback = object : AudioManager.AudioRecordingCallback() {
        override fun onRecordingConfigChanged(configs: MutableList<AudioRecordingConfiguration>?) {
            val activeConfigs = configs.orEmpty()
            val otherMicBusy = if (activeConfigs.isEmpty()) {
                false
            } else if (!jarvisSelfRecordingActive) {
                true
            } else {
                activeConfigs.size > 1
            }
            isOtherAppRecording = otherMicBusy
            recomputeAndNotify()
        }
    }

    private val audioFocusChangeListener = AudioManager.OnAudioFocusChangeListener { focusChange ->
        when (focusChange) {
            AudioManager.AUDIOFOCUS_LOSS -> {
                if (!jarvisSelfRecordingActive) {
                    isAudioFocusLost = true
                    recomputeAndNotify()
                }
            }
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT,
            AudioManager.AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK -> {
                // Never treat transient audio focus changes triggered by our own AudioRecord/AudioTrack as a conflict
                if (!jarvisSelfRecordingActive) {
                    isAudioFocusLost = true
                    recomputeAndNotify()
                }
            }
            AudioManager.AUDIOFOCUS_GAIN -> {
                isAudioFocusLost = false
                recomputeAndNotify()
            }
        }
    }

    private val pollRunnable = object : Runnable {
        override fun run() {
            if (!started) return
            val modeState = mapAudioModeToCallState(audioManager?.mode ?: AudioManager.MODE_NORMAL)
            if (modeState != audioModeCallState) {
                audioModeCallState = modeState
                recomputeAndNotify()
            }
            mainHandler.postDelayed(this, 1_500L)
        }
    }

    fun setJarvisOwnMicActive(active: Boolean) {
        jarvisSelfRecordingActive = active
    }

    fun setAllowListeningWhileRinging(allow: Boolean) {
        if (allowListeningWhileRinging != allow) {
            allowListeningWhileRinging = allow
            if (started) {
                recomputeAndNotify()
            }
        }
    }

    fun start() {
        if (started) return
        started = true

        audioModeCallState = mapAudioModeToCallState(audioManager?.mode ?: AudioManager.MODE_NORMAL)

        // 1. Register AudioRecordingCallback (API 24+) to detect WhatsApp / Camera / Voice Recorder mic usage
        runCatching {
            audioManager?.registerAudioRecordingCallback(recordingCallback, mainHandler)
        }.onFailure { err ->
            Log.w(TAG, "AudioRecordingCallback registration skipped: ${err.message}")
        }

        // 2. Register AudioManager.OnModeChangedListener (API 31+) for instant call audio routing updates
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val listener = AudioManager.OnModeChangedListener { mode ->
                    audioModeCallState = mapAudioModeToCallState(mode)
                    recomputeAndNotify()
                }
                audioManager?.addOnModeChangedListener(callbackExecutor, listener)
                modeChangedListener = listener
            }.onFailure { err ->
                Log.w(TAG, "OnModeChangedListener registration skipped: ${err.message}")
            }
        }

        // 3. Register TelephonyCallback (API 31+) or PhoneStateListener (API 24-30) when READ_PHONE_STATE is granted
        registerTelephonyListenerIfPermitted()

        // Periodic fallback poll for older devices or audio-mode-only transitions
        mainHandler.postDelayed(pollRunnable, 1_500L)
        // Seed initial state without triggering false callbacks on CALL_STATE_IDLE / initial registration
        val initialCallState = currentCallState()
        val initialConflict = currentConflict()
        lastReportedCallState = initialCallState
        lastReportedReason = initialConflict
        if (initialCallState == PhoneCallState.RINGING || initialCallState == PhoneCallState.OFFHOOK) {
            mainHandler.post { onCallStateChanged(initialCallState) }
        }
        if (initialConflict == AudioConflictReason.PHONE_CALL) {
            mainHandler.post { onConflictChanged(initialConflict) }
        }
    }

    fun refreshTelephonyRegistration() {
        if (!started) return
        if (telephonyCallbackObj == null && legacyPhoneStateListener == null) {
            registerTelephonyListenerIfPermitted()
            recomputeAndNotify()
        }
    }

    private fun registerTelephonyListenerIfPermitted() {
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPhoneState) return

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching {
                val cb = object : TelephonyCallback(), TelephonyCallback.CallStateListener {
                    override fun onCallStateChanged(state: Int) {
                        val mapped = mapTelephonyState(state)
                        // Ignore redundant CALL_STATE_IDLE delivered immediately upon listener registration
                        if (mapped == PhoneCallState.IDLE && telephonyCallState == PhoneCallState.IDLE) return
                        telephonyCallState = mapped
                        recomputeAndNotify()
                    }
                }
                telephonyManager?.registerTelephonyCallback(callbackExecutor, cb)
                telephonyCallbackObj = cb
            }.onFailure { err ->
                Log.w(TAG, "TelephonyCallback registration skipped: ${err.message}")
            }
        } else {
            runCatching {
                mainHandler.post {
                    @Suppress("DEPRECATION")
                    val listener = object : PhoneStateListener() {
                        @Deprecated("Deprecated in Java")
                        override fun onCallStateChanged(state: Int, phoneNumber: String?) {
                            val mapped = mapTelephonyState(state)
                            // Ignore redundant CALL_STATE_IDLE delivered immediately upon listener registration
                            if (mapped == PhoneCallState.IDLE && telephonyCallState == PhoneCallState.IDLE) return
                            telephonyCallState = mapped
                            recomputeAndNotify()
                        }
                    }
                    @Suppress("DEPRECATION")
                    telephonyManager?.listen(listener, PhoneStateListener.LISTEN_CALL_STATE)
                    legacyPhoneStateListener = listener
                }
            }.onFailure { err ->
                Log.w(TAG, "PhoneStateListener registration skipped: ${err.message}")
            }
        }
    }

    fun requestSpeechAudioFocus(): Boolean {
        val am = audioManager ?: return true
        return runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val req = AudioFocusRequest.Builder(AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK)
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_ASSISTANT)
                            .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                            .build()
                    )
                    .setOnAudioFocusChangeListener(audioFocusChangeListener, mainHandler)
                    .build()
                audioFocusRequest = req
                am.requestAudioFocus(req) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            } else {
                @Suppress("DEPRECATION")
                am.requestAudioFocus(
                    audioFocusChangeListener,
                    AudioManager.STREAM_MUSIC,
                    AudioManager.AUDIOFOCUS_GAIN_TRANSIENT_MAY_DUCK
                ) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED
            }
        }.getOrDefault(true)
    }

    fun abandonSpeechAudioFocus() {
        val am = audioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                audioFocusRequest?.let { am.abandonAudioFocusRequest(it) }
                audioFocusRequest = null
            } else {
                @Suppress("DEPRECATION")
                am.abandonAudioFocus(audioFocusChangeListener)
            }
        }
    }

    fun currentCallState(): PhoneCallState {
        // OFFHOOK (active conversation) always takes highest precedence for immediate mic safety
        if (telephonyCallState == PhoneCallState.OFFHOOK || audioModeCallState == PhoneCallState.OFFHOOK) {
            return PhoneCallState.OFFHOOK
        }
        if (telephonyCallState == PhoneCallState.RINGING || audioModeCallState == PhoneCallState.RINGING) {
            return PhoneCallState.RINGING
        }
        return PhoneCallState.IDLE
    }

    fun currentConflict(): AudioConflictReason {
        val callState = currentCallState()
        return when {
            // CRITICAL MIC SAFETY: Always pause immediately during active call (OFFHOOK)
            callState == PhoneCallState.OFFHOOK -> AudioConflictReason.PHONE_CALL
            // During RINGING, allow listening ONLY when Voice-Activated Call Answering is enabled & permitted
            callState == PhoneCallState.RINGING -> {
                if (allowListeningWhileRinging) AudioConflictReason.NONE else AudioConflictReason.PHONE_CALL
            }
            isOtherAppRecording || isAudioFocusLost -> AudioConflictReason.OTHER_APP_MIC_OR_AUDIO
            else -> AudioConflictReason.NONE
        }
    }

    private fun recomputeAndNotify() {
        val callState = currentCallState()
        val reason = currentConflict()

        if (callState != lastReportedCallState) {
            lastReportedCallState = callState
            mainHandler.post { onCallStateChanged(callState) }
        }
        if (reason != lastReportedReason) {
            lastReportedReason = reason
            mainHandler.post { onConflictChanged(reason) }
        }
    }

    private fun mapTelephonyState(state: Int): PhoneCallState = when (state) {
        TelephonyManager.CALL_STATE_RINGING -> PhoneCallState.RINGING
        TelephonyManager.CALL_STATE_OFFHOOK -> PhoneCallState.OFFHOOK
        else -> PhoneCallState.IDLE
    }

    private fun mapAudioModeToCallState(mode: Int): PhoneCallState {
        // NEVER treat AudioManager.MODE_IN_COMMUNICATION as a phone call — VoIP / AudioRecord / Live Soul
        // can set MODE_IN_COMMUNICATION when NO phone call is happening.
        if (mode == AudioManager.MODE_IN_CALL) {
            return PhoneCallState.OFFHOOK
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R && mode == AudioManager.MODE_CALL_SCREENING) {
            return PhoneCallState.OFFHOOK
        }
        if (mode == AudioManager.MODE_RINGTONE) {
            return PhoneCallState.RINGING
        }
        return PhoneCallState.IDLE
    }

    fun stop() {
        started = false
        mainHandler.removeCallbacks(pollRunnable)
        abandonSpeechAudioFocus()

        runCatching { audioManager?.unregisterAudioRecordingCallback(recordingCallback) }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            (modeChangedListener as? AudioManager.OnModeChangedListener)?.let { listener ->
                runCatching { audioManager?.removeOnModeChangedListener(listener) }
            }
            modeChangedListener = null

            (telephonyCallbackObj as? TelephonyCallback)?.let { cb ->
                runCatching { telephonyManager?.unregisterTelephonyCallback(cb) }
            }
            telephonyCallbackObj = null
        } else {
            @Suppress("DEPRECATION")
            legacyPhoneStateListener?.let { listener ->
                runCatching { telephonyManager?.listen(listener, PhoneStateListener.LISTEN_NONE) }
            }
            legacyPhoneStateListener = null
        }

        telephonyCallState = PhoneCallState.IDLE
        audioModeCallState = PhoneCallState.IDLE
        isOtherAppRecording = false
        isAudioFocusLost = false
        lastReportedReason = AudioConflictReason.NONE
        lastReportedCallState = PhoneCallState.IDLE
    }
}
