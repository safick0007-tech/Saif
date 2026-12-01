package com.example.core.voice

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

private const val TAG = "ElevenLabsTtsClient"

enum class JarvisVoicePreset(
    val voiceId: String,
    val displayName: String,
    val subtitle: String,
    val isFemale: Boolean = false
) {
    CLASSIC_JARVIS_MALE(
        voiceId = "pNInz6obpgDQGcFmaJgB",
        displayName = "Classic JARVIS (Male)",
        subtitle = "Deep, authoritative Iron Man JARVIS tone (Bangla + English)",
        isFemale = false
    ),
    CRIMSON_ARMOR_MALE(
        voiceId = "VR6AewLTigWG4xSOukaG",
        displayName = "Crimson Armor (Male)",
        subtitle = "Powerful, commanding deep male armor voice",
        isFemale = false
    ),
    STEALTH_SHADOW_MALE(
        voiceId = "TxGEqnHWrfWFTfGW9XjX",
        displayName = "Stealth Shadow (Male)",
        subtitle = "Deep, calm tactical stealth male voice",
        isFemale = false
    ),
    FRIDAY_ROSE_FEMALE(
        voiceId = "EXAVITQu4vr4xnSDxMaL",
        displayName = "FRIDAY Rose (Female)",
        subtitle = "Warm, enchanting FRIDAY female voice",
        isFemale = true
    ),
    NOVA_VIOLET_FEMALE(
        voiceId = "21m00Tcm4TlvDq8ikWAM",
        displayName = "Nova Violet (Female)",
        subtitle = "Crisp, expressive futuristic female voice",
        isFemale = true
    ),
    AURORA_PEARL_FEMALE(
        voiceId = "AZnzlk1XvdvUeBnXmlld",
        displayName = "Aurora Pearl (Female)",
        subtitle = "Soft, serene crystalline female voice",
        isFemale = true
    ),
    AERO_GLOW_FEMALE(
        voiceId = "MF3mGyEYCl7XYWbV9V6O",
        displayName = "Aero Glow (Female)",
        subtitle = "Lively, sweet, enchanting iridescent voice",
        isFemale = true
    ),
    GEORGE_DEEP_BRITISH(
        voiceId = "JBFqnCBsd6RMkjVDRZzb",
        displayName = "George — Deep British",
        subtitle = "Classic British AI tone (Bangla + English)",
        isFemale = false
    );

    companion object {
        fun fromVoiceId(id: String): JarvisVoicePreset? =
            entries.firstOrNull { it.voiceId.equals(id.trim(), ignoreCase = true) }

        fun labelFor(voiceId: String): String =
            fromVoiceId(voiceId)?.displayName ?: "Custom (${voiceId.take(10)})"
    }
}

sealed class ElevenLabsSynthesisResult {
    data class Success(
        val audioFile: File,
        val voiceLabel: String
    ) : ElevenLabsSynthesisResult()

    data class HttpError(
        val httpCode: Int,
        val reason: String
    ) : ElevenLabsSynthesisResult()

    data class FallbackRequired(
        val reason: String
    ) : ElevenLabsSynthesisResult()
}

/**
 * Mark-LVII `tts_elevenlabs` REST client.
 * Uses `eleven_multilingual_v2` tuned for a calm, authoritative JARVIS cadence in both Bangla and English,
 * writes returned MP3 bytes to `context.cacheDir`, and reports exact non-200 HTTP errors clearly.
 */
class ElevenLabsTtsClient {

    companion object {
        const val MODEL_MULTILINGUAL_V2 = "eleven_multilingual_v2"
        const val STABILITY = 0.55
        const val SIMILARITY_BOOST = 0.80
        const val STYLE = 0.35
        const val USE_SPEAKER_BOOST = true
        private const val BASE_URL = "https://api.elevenlabs.io/v1/text-to-speech"
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    suspend fun synthesizeToFile(
        context: Context,
        apiKey: String,
        voiceId: String,
        text: String
    ): ElevenLabsSynthesisResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return@withContext ElevenLabsSynthesisResult.FallbackRequired("No ElevenLabs API key configured")
        }

        if (!isNetworkOnline(context)) {
            return@withContext ElevenLabsSynthesisResult.FallbackRequired("Device offline — ElevenLabs unreachable")
        }

        val resolvedVoiceId = voiceId.trim().ifBlank { JarvisVoicePreset.CLASSIC_JARVIS_MALE.voiceId }
        val safeVoicePath = resolvedVoiceId.replace(Regex("[^A-Za-z0-9_-]"), "")
        if (safeVoicePath.isBlank()) {
            return@withContext ElevenLabsSynthesisResult.HttpError(
                httpCode = 404,
                reason = "Invalid ElevenLabs Voice ID"
            )
        }

        val payloadJson = JSONObject().apply {
            put("text", text)
            put("model_id", MODEL_MULTILINGUAL_V2)
            put(
                "voice_settings",
                JSONObject().apply {
                    put("stability", STABILITY)
                    put("similarity_boost", SIMILARITY_BOOST)
                    put("style", STYLE)
                    put("use_speaker_boost", USE_SPEAKER_BOOST)
                }
            )
        }.toString()

        val request = Request.Builder()
            .url("$BASE_URL/$safeVoicePath")
            .header("Accept", "audio/mpeg")
            .header("xi-api-key", cleanKey)
            .header("Content-Type", "application/json")
            .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        try {
            httpClient.newCall(request).execute().use { response ->
                val code = response.code
                if (code != 200) {
                    val errorBody = runCatching { response.body?.string().orEmpty() }.getOrDefault("")
                    val detailMessage = extractElevenLabsErrorDetail(errorBody)
                    val baseLabel = when (code) {
                        401 -> "Invalid ElevenLabs API Key"
                        402 -> "ElevenLabs Quota / Credits Exceeded"
                        403 -> "ElevenLabs Access Denied"
                        404 -> "Invalid ElevenLabs Voice ID ($safeVoicePath)"
                        422 -> "Invalid ElevenLabs TTS Request"
                        429 -> "ElevenLabs Rate Limit / Quota Exceeded"
                        else -> "ElevenLabs Request Failed"
                    }
                    val fullReason = if (detailMessage.isNotBlank() &&
                        !baseLabel.contains(detailMessage, ignoreCase = true)
                    ) {
                        "$baseLabel — $detailMessage"
                    } else {
                        baseLabel
                    }
                    Log.w(TAG, "ElevenLabs synthesis returned HTTP $code: $fullReason")
                    return@withContext ElevenLabsSynthesisResult.HttpError(
                        httpCode = code,
                        reason = fullReason
                    )
                }

                val audioBytes = response.body?.bytes()
                if (audioBytes == null || audioBytes.size < 128) {
                    return@withContext ElevenLabsSynthesisResult.HttpError(
                        httpCode = code,
                        reason = "ElevenLabs returned an empty audio payload"
                    )
                }

                cleanupStaleCacheFiles(context.cacheDir)
                val outFile = File(context.cacheDir, "jarvis_el_${System.currentTimeMillis()}.mp3")
                outFile.writeBytes(audioBytes)

                ElevenLabsSynthesisResult.Success(
                    audioFile = outFile,
                    voiceLabel = JarvisVoicePreset.labelFor(safeVoicePath)
                )
            }
        } catch (e: IOException) {
            Log.w(TAG, "ElevenLabs network error", e)
            ElevenLabsSynthesisResult.FallbackRequired("ElevenLabs network error: ${e.localizedMessage ?: "Connection failed"}")
        } catch (e: Exception) {
            Log.w(TAG, "ElevenLabs unexpected error", e)
            ElevenLabsSynthesisResult.FallbackRequired("ElevenLabs error: ${e.localizedMessage ?: "Unavailable"}")
        }
    }

    private fun extractElevenLabsErrorDetail(rawBody: String): String {
        if (rawBody.isBlank()) return ""
        return try {
            val root = JSONObject(rawBody)
            val detailObj = root.optJSONObject("detail")
            if (detailObj != null) {
                detailObj.optString("message", "").trim()
                    .ifBlank { detailObj.optString("status", "").trim() }
            } else {
                root.optString("detail", "").trim()
                    .ifBlank { root.optString("message", "").trim() }
            }.take(120)
        } catch (_: Exception) {
            rawBody.take(100).trim()
        }
    }

    private fun isNetworkOnline(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return true
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun cleanupStaleCacheFiles(cacheDir: File) {
        runCatching {
            val cutoff = System.currentTimeMillis() - 120_000L
            cacheDir.listFiles { f ->
                (f.name.startsWith("jarvis_el_") || f.name.startsWith("jarvis_native_")) &&
                    f.lastModified() < cutoff
            }?.forEach { it.delete() }
        }
    }
}
