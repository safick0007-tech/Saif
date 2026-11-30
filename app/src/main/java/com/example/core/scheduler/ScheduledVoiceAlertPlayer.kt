package com.example.core.scheduler

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioManager
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.util.Locale
import java.util.UUID

private const val TAG = "ScheduledVoiceAlert"

/**
 * Lightweight standalone TTS helper for background scheduled photo alarms, lock-screen unlock
 * prompts, manual-send fallbacks, and completion confirmations. Supports routing through
 * AudioAttributes.USAGE_ALARM to override Silent Mode when enabled in Settings.
 */
object ScheduledVoiceAlertPlayer {

    fun buildLockScreenUnlockPrompt(userDisplayName: String, isBangla: Boolean): String {
        val name = userDisplayName.trim().ifBlank { "সফিক" }
        return if (isBangla) {
            "$name, সময় হয়ে গেছে। দয়া করে ফোনের লকটা খুলে দিন, আমি শিডিউল করা ছবিগুলো সেন্ড করবো।"
        } else {
            "$name, it is time. Please unlock your phone so I can send your scheduled photos."
        }
    }

    fun buildManualSendFallbackPrompt(isBangla: Boolean): String {
        return if (isBangla) {
            "ছবিগুলো রেডি করে দিয়েছি, শুধু সেন্ড বাটনে চাপ দিন।"
        } else {
            "I have prepared the photos for you. Please tap the Send button."
        }
    }

    fun buildCompletionPrompt(userDisplayName: String, isBangla: Boolean): String {
        val name = userDisplayName.trim().ifBlank { "সফিক" }
        return if (isBangla) {
            "$name, সব ছবি সফলভাবে সেন্ড হয়ে গেছে।"
        } else {
            "$name, all scheduled photos have been sent successfully."
        }
    }

    suspend fun speakBlocking(
        context: Context,
        text: String,
        overrideSilentMode: Boolean,
        timeoutMs: Long = 12_000L
    ): Boolean = withContext(Dispatchers.Main) {
        if (text.isBlank()) return@withContext false

        val initResult = CompletableDeferred<Boolean>()
        var ttsRef: TextToSpeech? = null

        val tts = TextToSpeech(context.applicationContext) { status ->
            if (!initResult.isCompleted) {
                initResult.complete(status == TextToSpeech.SUCCESS)
            }
        }
        ttsRef = tts

        val initialized = withTimeoutOrNull(4_000L) { initResult.await() } == true
        if (!initialized) {
            Log.w(TAG, "Standalone TTS failed to initialize")
            runCatching { ttsRef.shutdown() }
            return@withContext false
        }

        val doneDeferred = CompletableDeferred<Boolean>()
        val utteranceId = "jarvis_sched_${UUID.randomUUID().toString().take(8)}"

        try {
            val isBangla = text.any { it in '\u0980'..'\u09FF' }
            val targetLocale = if (isBangla) Locale("bn", "BD") else Locale.US
            val localeRes = tts.setLanguage(targetLocale)
            if (localeRes == TextToSpeech.LANG_MISSING_DATA || localeRes == TextToSpeech.LANG_NOT_SUPPORTED) {
                if (isBangla) {
                    val altBn = tts.setLanguage(Locale("bn", "IN"))
                    if (altBn == TextToSpeech.LANG_MISSING_DATA || altBn == TextToSpeech.LANG_NOT_SUPPORTED) {
                        tts.setLanguage(Locale.US)
                    }
                } else {
                    tts.setLanguage(Locale.getDefault())
                }
            }

            val usage = if (overrideSilentMode) {
                AudioAttributes.USAGE_ALARM
            } else {
                AudioAttributes.USAGE_NOTIFICATION
            }
            val audioAttrs = AudioAttributes.Builder()
                .setUsage(usage)
                .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                .build()
            tts.setAudioAttributes(audioAttrs)
            tts.setPitch(0.92f)
            tts.setSpeechRate(0.95f)

            tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
                override fun onStart(id: String?) = Unit
                override fun onDone(id: String?) {
                    if (id == utteranceId && !doneDeferred.isCompleted) {
                        doneDeferred.complete(true)
                    }
                }

                @Deprecated("Deprecated in Java")
                override fun onError(id: String?) {
                    if (id == utteranceId && !doneDeferred.isCompleted) {
                        doneDeferred.complete(false)
                    }
                }

                override fun onError(id: String?, errorCode: Int) {
                    if (id == utteranceId && !doneDeferred.isCompleted) {
                        doneDeferred.complete(false)
                    }
                }
            })

            val params = Bundle().apply {
                putInt(
                    TextToSpeech.Engine.KEY_PARAM_STREAM,
                    if (overrideSilentMode) AudioManager.STREAM_ALARM else AudioManager.STREAM_NOTIFICATION
                )
                putFloat(TextToSpeech.Engine.KEY_PARAM_VOLUME, 1.0f)
            }

            val speakStatus = tts.speak(text, TextToSpeech.QUEUE_FLUSH, params, utteranceId)
            if (speakStatus != TextToSpeech.SUCCESS) {
                return@withContext false
            }

            withTimeoutOrNull(timeoutMs) { doneDeferred.await() } == true
        } catch (e: Exception) {
            Log.e(TAG, "Scheduled voice alert playback failed", e)
            false
        } finally {
            runCatching {
                tts.stop()
                tts.shutdown()
            }
        }
    }
}
