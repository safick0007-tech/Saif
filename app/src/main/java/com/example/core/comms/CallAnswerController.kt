package com.example.core.comms

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioDeviceInfo
import android.media.AudioManager
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.telecom.TelecomManager
import android.telephony.TelephonyManager
import android.util.Log
import androidx.core.content.ContextCompat
import java.util.Locale

private const val TAG = "CallAnswerController"

data class CallAnswerResult(
    val success: Boolean,
    val messageEn: String,
    val messageBn: String
)

/**
 * Matches natural Bangla and English voice commands for answering an incoming ringing phone call.
 */
object CallAnswerCommandMatcher {

    private val ENGLISH_PATTERNS = listOf(
        "answer the call",
        "answer call",
        "answer phone",
        "answer the phone",
        "receive call",
        "receive the call",
        "receive phone",
        "pick up the call",
        "pick up call",
        "pick up the phone",
        "pick up phone",
        "accept the call",
        "accept call",
        "take the call",
        "take call"
    )

    private val BANGLA_PATTERNS = listOf(
        "ফোনটা রিসিভ কর",
        "ফোন রিসিভ কর",
        "কল রিসিভ কর",
        "কলটা রিসিভ কর",
        "ফোনটা ধরো",
        "ফোন ধরো",
        "ফোন ধর",
        "কল ধরো",
        "কলটা ধরো",
        "কল ধর",
        "রিসিভ কর",
        "রিসিভ করো",
        "কল তোলো",
        "ফোন তোলো",
        "phone receive kor",
        "call receive kor",
        "phone dhoro",
        "call dhoro"
    )

    fun isAnswerCallCommand(rawText: String): Boolean {
        val trimmed = rawText.trim()
        if (trimmed.isBlank()) return false
        val lower = trimmed.lowercase(Locale.ROOT)
        if (ENGLISH_PATTERNS.any { lower.contains(it) }) return true
        if (BANGLA_PATTERNS.any { trimmed.contains(it) || lower.contains(it) }) return true
        // Short direct commands when the phone is actively ringing
        return lower == "answer" || lower == "receive" || lower == "pick up" || trimmed == "রিসিভ" || trimmed == "ধরো"
    }
}

/**
 * Handles hands-free incoming call answering via Android `TelecomManager.acceptRingingCall()` (API 26+)
 * and optional automatic speakerphone routing (`AudioManager.isSpeakerphoneOn = true`).
 */
object CallAnswerController {

    private val mainHandler = Handler(Looper.getMainLooper())

    fun hasAnswerPhoneCallsPermission(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.ANSWER_PHONE_CALLS
            ) == PackageManager.PERMISSION_GRANTED
        } else {
            false
        }
    }

    fun hasReadPhoneStatePermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
    }

    @SuppressLint("MissingPermission")
    fun isCurrentlyRinging(context: Context): Boolean {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        if (am?.mode == AudioManager.MODE_RINGTONE) return true
        if (!hasReadPhoneStatePermission(context)) return false
        return runCatching {
            val tm = context.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager
            @Suppress("DEPRECATION")
            tm?.callState == TelephonyManager.CALL_STATE_RINGING
        }.getOrDefault(false)
    }

    @SuppressLint("MissingPermission")
    fun answerIncomingCall(
        context: Context,
        enableSpeakerphone: Boolean
    ): CallAnswerResult {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) {
            return CallAnswerResult(
                success = false,
                messageEn = "Voice call answering requires Android 8.0 or newer, Sir.",
                messageBn = "স্যার, ভয়েস দিয়ে কল রিসিভ করতে Android 8.0 বা তার উপরের ভার্সন প্রয়োজন।"
            )
        }

        if (!hasAnswerPhoneCallsPermission(context)) {
            return CallAnswerResult(
                success = false,
                messageEn = "Please grant the Answer Phone Calls permission in Control Settings first, Sir.",
                messageBn = "স্যার, কল রিসিভ করার জন্য অনুগ্রহ করে Settings থেকে Answer Phone Calls অনুমতি দিন।"
            )
        }

        val telecomManager = context.getSystemService(Context.TELECOM_SERVICE) as? TelecomManager
            ?: return CallAnswerResult(
                success = false,
                messageEn = "Telecom service is unavailable on this device, Sir.",
                messageBn = "স্যার, এই ডিভাইসে টেলিকম সার্ভিস পাওয়া যায়নি।"
            )

        return try {
            @Suppress("DEPRECATION")
            telecomManager.acceptRingingCall()

            if (enableSpeakerphone) {
                // Allow Telecom audio routing to transition to OFFHOOK before switching to speakerphone
                mainHandler.postDelayed({ enableSpeakerphoneSafely(context) }, 450L)
                mainHandler.postDelayed({ enableSpeakerphoneSafely(context) }, 1_100L)
            }

            CallAnswerResult(
                success = true,
                messageEn = if (enableSpeakerphone) {
                    "Incoming call answered with speakerphone enabled, Sir."
                } else {
                    "Incoming call answered, Sir."
                },
                messageBn = if (enableSpeakerphone) {
                    "কলটি রিসিভ করা হয়েছে এবং স্পিকারফোন চালু করা হয়েছে স্যার।"
                } else {
                    "কলটি রিসিভ করা হয়েছে স্যার।"
                }
            )
        } catch (e: SecurityException) {
            Log.e(TAG, "SecurityException answering ringing call", e)
            CallAnswerResult(
                success = false,
                messageEn = "Permission denied while attempting to answer the call, Sir.",
                messageBn = "স্যার, কল রিসিভ করার অনুমতি পাওয়া যায়নি।"
            )
        } catch (e: Exception) {
            Log.e(TAG, "Failed to accept ringing call", e)
            CallAnswerResult(
                success = false,
                messageEn = "Unable to answer the incoming call: ${e.localizedMessage ?: "No ringing call"}.",
                messageBn = "স্যার, ইনকামিং কলটি রিসিভ করা যায়নি।"
            )
        }
    }

    private fun enableSpeakerphoneSafely(context: Context) {
        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return
        runCatching {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val speakerDevice = audioManager.availableCommunicationDevices.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER
                }
                if (speakerDevice != null) {
                    audioManager.setCommunicationDevice(speakerDevice)
                }
            }
            @Suppress("DEPRECATION")
            audioManager.isSpeakerphoneOn = true
        }.onFailure { err ->
            Log.w(TAG, "Could not engage auto-speakerphone: ${err.message}")
        }
    }
}
