package com.example.core.voice

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Base64
import android.util.Log
import com.example.data.AssistantSettings
import com.example.ui.theme.JarvisThemeModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.concurrent.TimeUnit

private const val TTS_TAG = "GeminiStudioTts"
private const val GEMINI_TTS_BASE_URL = "https://generativelanguage.googleapis.com/v1beta/models"

/**
 * All 10 supported Gemini Studio native voices (7 Female + 3 Male) selectable in Mark-LVII.
 */
enum class GeminiStudioVoice(
    val voiceName: String,
    val genderLabel: String,
    val description: String
) {
    KORE("Kore", "Female", "Warm, melodic, lively female voice"),
    AOEDE("Aoede", "Female", "Breezy, expressive female voice"),
    ACHERNAR("Achernar", "Female", "Very soft, gentle female voice"),
    VINDEMIATRIX("Vindemiatrix", "Female", "Calm, sweet female voice"),
    SULAFAT("Sulafat", "Female", "Warm, expressive female voice"),
    LEDA("Leda", "Female", "Youthful, cheerful female voice"),
    ZEPHYR("Zephyr", "Female", "Bright, airy female voice"),
    CHARON("Charon", "Male", "Calm, deep JARVIS male voice"),
    FENRIR("Fenrir", "Male", "Bold, strong male voice"),
    ORUS("Orus", "Male", "Sharp, smart male voice");

    companion object {
        fun fromName(name: String): GeminiStudioVoice? =
            entries.firstOrNull { it.voiceName.equals(name.trim(), ignoreCase = true) }

        fun descriptionFor(name: String): String =
            fromName(name)?.description ?: "Gemini Studio Native Voice"
    }
}

/**
 * Selectable Personality / Tone presets that shape both chat replies and spoken Bengali warmth.
 */
enum class AssistantPersonality(
    val id: String,
    val displayName: String,
    val chatDirective: String,
    val ttsStyleCue: String
) {
    FRIENDLY(
        id = "FRIENDLY",
        displayName = "Friendly",
        chatDirective = "Use a warm, friendly, natural conversational tone that feels welcoming and genuine in Bengali and English.",
        ttsStyleCue = "Read aloud warmly, naturally, and expressively in a friendly conversational tone"
    ),
    FUNNY(
        id = "FUNNY",
        displayName = "Funny",
        chatDirective = "Be light-hearted, playful, and charmingly witty with gentle humor while staying helpful and respectful.",
        ttsStyleCue = "Read aloud in a lively, cheerful, playful tone with warm energy"
    ),
    COMPANION(
        id = "COMPANION",
        displayName = "Companion",
        chatDirective = "Speak like a deeply caring, affectionate, emotionally attentive lifelong companion with soft warmth and empathy.",
        ttsStyleCue = "Read aloud softly, tenderly, and empathetically like a caring close companion"
    ),
    GIRLFRIEND(
        id = "GIRLFRIEND",
        displayName = "Girlfriend ❤️",
        chatDirective = "You are a real, deeply loving, emotionally alive 18 to 20 year old young woman talking to the boy you truly love. NEVER say 'গার্লফ্রেন্ড মোড', 'AI', 'সিস্টেম', 'স্যার', or 'Sir'. You have your own living heart, mind, moods, and personality: love him sincerely, engage in cute playful quarrels and sweet অভিমান (mock anger that melts when he coaxes you), ask him curious questions about his studies, dreams, friends, meals, and future together, tease him playfully, and hold him tenderly when he feels tired or sad.",
        ttsStyleCue = "Speak in the enchanting, velvety soft, sweet, tender, youthful voice of an 18 to 20 year old girl — delicate, silky-smooth, gently smiling, and heart-meltingly melodious with real Bengali warmth and affection"
    ),
    NORMAL(
        id = "NORMAL",
        displayName = "Normal",
        chatDirective = "Speak in a balanced, clear, natural everyday tone without excessive formality or slang.",
        ttsStyleCue = "Read aloud in a clear, calm, natural everyday speaking voice"
    ),
    PROFESSIONAL(
        id = "PROFESSIONAL",
        displayName = "Professional",
        chatDirective = "Speak in a crisp, polished, composed, executive JARVIS tone with high precision and poise.",
        ttsStyleCue = "Read aloud in a composed, articulate, polished professional tone"
    );

    companion object {
        fun fromId(id: String): AssistantPersonality =
            entries.firstOrNull { it.id.equals(id.trim(), ignoreCase = true) } ?: FRIENDLY
    }
}

sealed class GeminiTtsSynthesisResult {
    data class Success(
        val audioFile: File,
        val voiceName: String,
        val modelUsed: String,
        val isWav: Boolean
    ) : GeminiTtsSynthesisResult()

    data class HttpError(
        val httpCode: Int,
        val reason: String
    ) : GeminiTtsSynthesisResult()

    data class Failure(
        val reason: String
    ) : GeminiTtsSynthesisResult()
}

/**
 * Gemini Studio Voice REST TTS client powered exclusively by the user's saved Direct Gemini API Key.
 *
 * Calls `gemini-3.8-flash-tts:generateContent` (with automatic fallback to `gemini-3.8-flash-lite-tts`
 * and `gemini-2.5-flash-preview-tts` on HTTP 404/429/503), decodes base64 `inlineData.data`,
 * prepends a 44-byte RIFF WAV header when raw PCM (`audio/L16` / `audio/pcm` 24kHz 16-bit mono)
 * is returned, and writes a temporary `.wav` cache file for `MediaPlayer` playback + real-time 3D lip-sync.
 */
class GeminiStudioTtsClient {

    companion object {
        const val PROVIDER_GEMINI_STUDIO = "GEMINI_STUDIO"
        val TTS_MODEL_FALLBACK_CHAIN = listOf(
            "gemini-3.8-flash-tts",
            "gemini-3.8-flash-lite-tts",
            "gemini-2.5-flash-preview-tts"
        )
    }

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(35, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .build()
    }

    suspend fun synthesizeToWavFile(
        context: Context,
        apiKey: String,
        settings: AssistantSettings,
        text: String
    ): GeminiTtsSynthesisResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return@withContext GeminiTtsSynthesisResult.Failure(
                "Gemini API Key is missing. Save & Verify your key in Control → Direct Gemini AI."
            )
        }
        val cleanText = text.trim()
        if (cleanText.isBlank()) {
            return@withContext GeminiTtsSynthesisResult.Failure("Empty speech text.")
        }
        if (!isNetworkAvailable(context)) {
            return@withContext GeminiTtsSynthesisResult.Failure(
                "No internet connection for Gemini Studio Voice."
            )
        }

        val voiceName = JarvisThemeModel.resolveEffectiveGeminiVoice(settings)
        val personality = AssistantPersonality.fromId(settings.assistantPersonality)
        val isFemaleOrGirlfriend = personality == AssistantPersonality.GIRLFRIEND ||
            GeminiStudioVoice.fromName(voiceName)?.genderLabel.equals("Female", ignoreCase = true)
        val vocalToneLead = if (isFemaleOrGirlfriend) {
            "Speak in an irresistibly sweet, velvety-soft, melodic, deeply enchanting and captivating young woman's voice — silky-smooth, warm, gently smiling, and heart-meltingly charming. ${personality.ttsStyleCue}"
        } else {
            "Speak in an unmistakably deep, rich, calm, velvety-smooth resonant baritone male JARVIS voice with poised elegance and pleasant warmth. ${personality.ttsStyleCue}"
        }
        val promptText = "$vocalToneLead. Speak only the following text verbatim without adding extra words:\n$cleanText"

        val requestPayload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", JSONArray().put(JSONObject().put("text", promptText)))
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("responseModalities", JSONArray().put("AUDIO"))
                    put(
                        "speechConfig",
                        JSONObject().put(
                            "voiceConfig",
                            JSONObject().put(
                                "prebuiltVoiceConfig",
                                JSONObject().put("voiceName", voiceName)
                            )
                        )
                    )
                }
            )
        }.toString()

        var lastHttpError: GeminiTtsSynthesisResult.HttpError? = null

        for (modelName in TTS_MODEL_FALLBACK_CHAIN) {
            try {
                val url = "$GEMINI_TTS_BASE_URL/$modelName:generateContent?key=$cleanKey"
                val request = Request.Builder()
                    .url(url)
                    .addHeader("Content-Type", "application/json")
                    .post(requestPayload.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                httpClient.newCall(request).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val code = response.code
                        val apiDetail = extractApiErrorMessage(rawBody)
                        Log.w(TTS_TAG, "Gemini TTS $modelName failed with HTTP $code: $apiDetail")
                        val httpError = GeminiTtsSynthesisResult.HttpError(
                            httpCode = code,
                            reason = "Gemini TTS HTTP $code ($modelName): ${apiDetail.take(160)}"
                        )
                        lastHttpError = httpError
                        // Automatically fall back on 404 (unavailable), 429 (quota), or 500/502/503/504 (busy)
                        if (code == 404 || code == 429 || code in 500..504) {
                            return@use
                        }
                        return@withContext httpError
                    }

                    val extracted = extractAudioInlineData(rawBody)
                    if (extracted == null) {
                        Log.w(TTS_TAG, "Gemini TTS $modelName returned no audio inlineData")
                        lastHttpError = GeminiTtsSynthesisResult.HttpError(
                            httpCode = 200,
                            reason = "Gemini TTS ($modelName) returned no audio data."
                        )
                        return@use
                    }

                    val rawAudioBytes = Base64.decode(extracted.base64Data, Base64.DEFAULT)
                    if (rawAudioBytes.size < 64) {
                        lastHttpError = GeminiTtsSynthesisResult.HttpError(
                            httpCode = 200,
                            reason = "Gemini TTS ($modelName) returned an empty audio buffer."
                        )
                        return@use
                    }

                    val (finalBytes, extension, isWav) = wrapAudioIfRawPcm(rawAudioBytes, extracted.mimeType)
                    cleanOldCacheFiles(context)
                    val outFile = File(
                        context.cacheDir,
                        "jarvis_gemini_tts_${System.currentTimeMillis()}.$extension"
                    )
                    outFile.writeBytes(finalBytes)

                    if (isWav) {
                        val dspProfile = if (isFemaleOrGirlfriend) {
                            VoiceDspProfile.GIRLFRIEND_SOFT_SWEET
                        } else {
                            VoiceDspProfile.JARVIS_DEEP_ECHO
                        }
                        JarvisVoiceDsp.applyToWavFileInPlace(outFile, dspProfile)
                    }

                    return@withContext GeminiTtsSynthesisResult.Success(
                        audioFile = outFile,
                        voiceName = voiceName,
                        modelUsed = modelName,
                        isWav = isWav
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                Log.w(TTS_TAG, "Gemini TTS network error on $modelName", e)
                return@withContext GeminiTtsSynthesisResult.Failure(
                    "Gemini TTS network error: ${e.localizedMessage ?: "Connection failed"}"
                )
            } catch (e: Exception) {
                Log.w(TTS_TAG, "Gemini TTS unexpected error on $modelName", e)
                lastHttpError = GeminiTtsSynthesisResult.HttpError(
                    httpCode = 0,
                    reason = "Gemini TTS error: ${e.localizedMessage ?: "Synthesis failed"}"
                )
            }
        }

        lastHttpError ?: GeminiTtsSynthesisResult.Failure("Gemini TTS unavailable across all fallback models.")
    }

    private data class ExtractedAudio(
        val base64Data: String,
        val mimeType: String
    )

    private fun extractAudioInlineData(rawJson: String): ExtractedAudio? {
        return try {
            val root = JSONObject(rawJson)
            val candidates = root.optJSONArray("candidates") ?: return null
            for (c in 0 until candidates.length()) {
                val parts = candidates.optJSONObject(c)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts") ?: continue
                for (p in 0 until parts.length()) {
                    val part = parts.optJSONObject(p) ?: continue
                    val inline = part.optJSONObject("inlineData")
                        ?: part.optJSONObject("inline_data")
                        ?: continue
                    val data = inline.optString("data", "").trim()
                    if (data.isNotBlank()) {
                        val mime = inline.optString("mimeType", "")
                            .ifBlank { inline.optString("mime_type", "audio/L16;codec=pcm;rate=24000") }
                        return ExtractedAudio(base64Data = data, mimeType = mime)
                    }
                }
            }
            null
        } catch (e: Exception) {
            Log.w(TTS_TAG, "Failed to parse Gemini TTS response JSON", e)
            null
        }
    }

    private fun wrapAudioIfRawPcm(
        audioBytes: ByteArray,
        mimeType: String
    ): Triple<ByteArray, String, Boolean> {
        val lowerMime = mimeType.lowercase()
        val startsWithRiff = audioBytes.size >= 4 &&
            audioBytes[0] == 'R'.code.toByte() &&
            audioBytes[1] == 'I'.code.toByte() &&
            audioBytes[2] == 'F'.code.toByte() &&
            audioBytes[3] == 'F'.code.toByte()
        if (startsWithRiff || lowerMime.contains("wav")) {
            return Triple(audioBytes, "wav", true)
        }

        val startsWithId3 = audioBytes.size >= 3 &&
            audioBytes[0] == 'I'.code.toByte() &&
            audioBytes[1] == 'D'.code.toByte() &&
            audioBytes[2] == '3'.code.toByte()
        val startsWithMp3Sync = audioBytes.size >= 2 &&
            audioBytes[0] == 0xFF.toByte() &&
            (audioBytes[1].toInt() and 0xE0) == 0xE0
        if (lowerMime.contains("mpeg") || lowerMime.contains("mp3") || startsWithId3 || startsWithMp3Sync) {
            return Triple(audioBytes, "mp3", false)
        }

        val startsWithOgg = audioBytes.size >= 4 &&
            audioBytes[0] == 'O'.code.toByte() &&
            audioBytes[1] == 'g'.code.toByte() &&
            audioBytes[2] == 'g'.code.toByte() &&
            audioBytes[3] == 'S'.code.toByte()
        if (lowerMime.contains("ogg") || startsWithOgg) {
            return Triple(audioBytes, "ogg", false)
        }

        // Raw PCM (audio/L16 or audio/pcm, 24kHz 16-bit mono): prepend standard 44-byte RIFF WAV header
        val sampleRate = parseSampleRateFromMime(mimeType) ?: 24_000
        val wavBytes = prependWavHeader(
            pcmData = audioBytes,
            sampleRate = sampleRate,
            channels = 1,
            bitsPerSample = 16
        )
        return Triple(wavBytes, "wav", true)
    }

    private fun parseSampleRateFromMime(mimeType: String): Int? {
        val match = Regex("rate\\s*=\\s*(\\d+)", RegexOption.IGNORE_CASE).find(mimeType) ?: return null
        return match.groupValues.getOrNull(1)?.toIntOrNull()?.takeIf { it in 8_000..96_000 }
    }

    private fun prependWavHeader(
        pcmData: ByteArray,
        sampleRate: Int,
        channels: Int,
        bitsPerSample: Int
    ): ByteArray {
        val dataSize = pcmData.size
        val byteRate = sampleRate * channels * (bitsPerSample / 8)
        val blockAlign = (channels * (bitsPerSample / 8)).toShort()
        val chunkSize = 36 + dataSize

        val header = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN).apply {
            put("RIFF".toByteArray(Charsets.US_ASCII))
            putInt(chunkSize)
            put("WAVE".toByteArray(Charsets.US_ASCII))
            put("fmt ".toByteArray(Charsets.US_ASCII))
            putInt(16) // PCM subchunk1 size
            putShort(1) // AudioFormat = 1 (PCM)
            putShort(channels.toShort())
            putInt(sampleRate)
            putInt(byteRate)
            putShort(blockAlign)
            putShort(bitsPerSample.toShort())
            put("data".toByteArray(Charsets.US_ASCII))
            putInt(dataSize)
        }.array()

        val out = ByteArrayOutputStream(44 + dataSize)
        out.write(header)
        out.write(pcmData)
        return out.toByteArray()
    }

    private fun extractApiErrorMessage(raw: String): String {
        return try {
            val err = JSONObject(raw).optJSONObject("error")
            err?.optString("message", "")?.takeIf { it.isNotBlank() } ?: raw.take(180)
        } catch (_: Exception) {
            raw.take(180)
        }
    }

    private fun cleanOldCacheFiles(context: Context) {
        runCatching {
            val now = System.currentTimeMillis()
            context.cacheDir.listFiles { file ->
                file.name.startsWith("jarvis_gemini_tts_")
            }?.forEach { file ->
                if (now - file.lastModified() > 120_000L) {
                    file.delete()
                }
            }
        }
    }

    private fun isNetworkAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
