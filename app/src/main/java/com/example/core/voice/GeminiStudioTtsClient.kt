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
import okhttp3.ConnectionPool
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
import java.security.MessageDigest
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

    data class AllKeysExhausted(
        val reason: String = com.example.core.ai.GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE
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
 * Pure Gemini Studio Voice REST TTS client powered by centralized `GeminiKeyRotator`.
 *
 * - Strips raw URLs, markdown symbols (`*`, `#`, `` ` ``), and long code blocks before sending
 *   to `gemini-2.5-flash-preview-tts` so each request stays crisp and saves daily quota.
 * - On HTTP 429 (quota/rate limit) or HTTP 403 (invalid/blocked key), immediately marks ONLY
 *   that specific key on a 5-minute cooldown and silently retries the exact same request with
 *   the next active key in round-robin order across all saved keys.
 * - Decodes base64 `inlineData.data`, prepends a 44-byte RIFF WAV header for raw PCM, applies
 *   premium DSP, and returns a cached `.wav` file for `MediaPlayer` + 3D Face lip-sync.
 */
class GeminiStudioTtsClient {

    companion object {
        const val PROVIDER_GEMINI_STUDIO = "GEMINI_STUDIO"
        val TTS_MODEL_FALLBACK_CHAIN = listOf(
            "gemini-2.5-flash-preview-tts",
            "gemini-2.5-pro-preview-tts",
            "gemini-3.8-flash-tts",
            "gemini-3.8-flash-lite-tts"
        )
        private const val MAX_QUOTA_SAFE_SPEECH_CHARS = 420
        private const val MAX_SLOW_NET_SPEECH_CHARS = 240

        /**
         * Quota-saver & low-network text cleaner for Gemini TTS:
         * Strips fenced/inline code blocks, raw URLs, markdown symbols (`*`, `#`, `` ` ``, `_`, `~`, `>`),
         * and trims gracefully at sentence/word boundaries so voice requests stay short & fast.
         */
        fun sanitizeTextForTts(raw: String, maxChars: Int = MAX_QUOTA_SAFE_SPEECH_CHARS): String {
            var text = raw
                // Remove fenced code blocks completely
                .replace(Regex("```[\\s\\S]*?```"), " ")
                // Remove inline code backtick spans if long, or strip backticks if short
                .replace(Regex("`[^`]{40,}`"), " ")
                .replace("`", "")
                // Remove markdown links [label](url) -> label
                .replace(Regex("\\[([^\\]]+)]\\((https?://[^)]+)\\)"), "$1")
                // Strip raw URLs & bare domains
                .replace(Regex("https?://\\S+", RegexOption.IGNORE_CASE), " ")
                .replace(Regex("\\bwww\\.\\S+", RegexOption.IGNORE_CASE), " ")
                // Strip markdown formatting symbols
                .replace(Regex("[#*_~>|]+"), " ")
                // Collapse whitespace
                .replace(Regex("\\s+"), " ")
                .trim()

            if (text.length > maxChars) {
                val slice = text.substring(0, maxChars)
                val lastBreak = maxOf(
                    slice.lastIndexOf('।'),
                    slice.lastIndexOf('.'),
                    slice.lastIndexOf('?'),
                    slice.lastIndexOf('!')
                )
                text = if (lastBreak >= maxChars / 2) {
                    slice.substring(0, lastBreak + 1).trim()
                } else {
                    slice.substringBeforeLast(' ', slice).trim()
                }
            }
            return text
        }
    }

    private val failed404Models = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    // Per-(key + model) rate-limit cooldown so hitting 429 on flash-tts NEVER blocks pro-tts on the same key!
    private val keyModelCooldowns = java.util.concurrent.ConcurrentHashMap<String, Long>()

    private val httpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(42, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private fun isLowBandwidthNetwork(context: Context): Boolean {
        return try {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val net = cm.activeNetwork ?: return true
            val caps = cm.getNetworkCapabilities(net) ?: return true
            val upKbps = caps.linkUpstreamBandwidthKbps
            val downKbps = caps.linkDownstreamBandwidthKbps
            val isWifi = caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
            if (isWifi) {
                (upKbps in 1..2_500) || (downKbps in 1..3_500)
            } else {
                upKbps <= 0 || upKbps < 5_000 || (downKbps in 1..5_000)
            }
        } catch (_: Throwable) {
            false
        }
    }

    private fun resolvePersistentCacheFile(
        context: Context,
        voiceName: String,
        personalityId: String,
        cleanText: String
    ): File {
        val digest = MessageDigest.getInstance("SHA-256")
            .digest("$voiceName|$personalityId|$cleanText".toByteArray(Charsets.UTF_8))
            .take(12)
            .joinToString("") { "%02x".format(it) }
        val cacheDir = File(context.cacheDir, "jarvis_tts_lru").apply { mkdirs() }
        return File(cacheDir, "tts_$digest.wav")
    }

    private fun trimPersistentCache(context: Context) {
        runCatching {
            val dir = File(context.cacheDir, "jarvis_tts_lru")
            val files = dir.listFiles()?.sortedByDescending { it.lastModified() } ?: return
            if (files.size > 32) {
                files.drop(32).forEach { it.delete() }
            }
        }
    }

    private fun buildTtsPayload(promptText: String, voiceName: String): String {
        return JSONObject().apply {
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
    }

    suspend fun synthesizeToWavFile(
        context: Context,
        apiKey: String,
        settings: AssistantSettings,
        text: String
    ): GeminiTtsSynthesisResult = withContext(Dispatchers.IO) {
        if (!com.example.core.ai.GeminiKeyRotator.hasAnyConfiguredKeys(apiKey)) {
            return@withContext GeminiTtsSynthesisResult.Failure(
                "Gemini API Key is missing. Save & Verify your key in Control → Direct Gemini AI."
            )
        }
        val lowBw = isLowBandwidthNetwork(context)
        val cleanText = sanitizeTextForTts(
            raw = text,
            maxChars = if (lowBw) MAX_SLOW_NET_SPEECH_CHARS else MAX_QUOTA_SAFE_SPEECH_CHARS
        )
        if (cleanText.isBlank()) {
            return@withContext GeminiTtsSynthesisResult.Failure("Empty speech text.")
        }

        val voiceName = JarvisThemeModel.resolveEffectiveGeminiVoice(settings)
        val personality = AssistantPersonality.fromId(settings.assistantPersonality)

        // ZERO-LATENCY PERSISTENT CACHE HIT: plays instantly in 0ms even on 2G or offline!
        val cachedClip = resolvePersistentCacheFile(context, voiceName, personality.id, cleanText)
        if (cachedClip.exists() && cachedClip.length() > 128L) {
            cachedClip.setLastModified(System.currentTimeMillis())
            val playbackCopy = File(context.cacheDir, "jarvis_gemini_tts_${System.currentTimeMillis()}.wav")
            if (runCatching { cachedClip.copyTo(playbackCopy, overwrite = true); true }.getOrDefault(false)) {
                return@withContext GeminiTtsSynthesisResult.Success(
                    audioFile = playbackCopy,
                    voiceName = voiceName,
                    modelUsed = "cached-gemini-voice",
                    isWav = true
                )
            }
        }

        if (!isNetworkAvailable(context)) {
            return@withContext GeminiTtsSynthesisResult.Failure(
                "No internet connection for Gemini Studio Voice."
            )
        }

        // Use dedicated TTS bucket + prioritized list so Chat/Live cooldowns NEVER block Gemini Studio Voice!
        val candidateKeys = com.example.core.ai.GeminiKeyRotator.acquireAllKeysPrioritized(
            rawKeys = apiKey,
            includeBuildFallback = true,
            bucket = com.example.core.ai.GeminiKeyBucket.TTS
        )
        if (candidateKeys.isEmpty()) {
            return@withContext GeminiTtsSynthesisResult.AllKeysExhausted(
                com.example.core.ai.GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE
            )
        }

        val isFemaleOrGirlfriend = personality == AssistantPersonality.GIRLFRIEND ||
            GeminiStudioVoice.fromName(voiceName)?.genderLabel.equals("Female", ignoreCase = true)
        // Crisp, clean Gemini-TTS style cue (avoids verbose meta-prompts that can trigger empty 200 responses!)
        val styledPrompt = if (isFemaleOrGirlfriend) {
            "Say warmly in a soft, sweet, natural voice: $cleanText"
        } else {
            "Say clearly in a calm, warm, natural voice: $cleanText"
        }
        val styledPayload = buildTtsPayload(styledPrompt, voiceName)
        val barePayload = buildTtsPayload(cleanText, voiceName)

        val activeModels = TTS_MODEL_FALLBACK_CHAIN.filterNot { it.lowercase() in failed404Models }
            .ifEmpty { TTS_MODEL_FALLBACK_CHAIN }

        var lastHttpError: GeminiTtsSynthesisResult.HttpError? = null
        var encounteredQuotaOrForbidden = false
        val invalidKeysThisCall = HashSet<String>()

        // Iterate MODEL-FIRST across ALL 3 keys (e.g. flash-tts on Key1 -> Key2 -> Key3,
        // then pro-tts on Key1 -> Key2 -> Key3!) so 3 keys x multiple TTS models maximize success!
        for (modelName in activeModels) {
            val nowMs = System.currentTimeMillis()
            for (currentKey in candidateKeys) {
                if (currentKey in invalidKeysThisCall) continue
                val pairKey = "$currentKey|$modelName"
                val pairCooldownUntil = keyModelCooldowns[pairKey] ?: 0L
                if (nowMs < pairCooldownUntil) continue

                var triedBareRetry = false
                while (true) {
                    val payloadToSend = if (triedBareRetry) barePayload else styledPayload
                    try {
                        val url = "$GEMINI_TTS_BASE_URL/$modelName:generateContent?key=$currentKey"
                        val request = Request.Builder()
                            .url(url)
                            .addHeader("Content-Type", "application/json")
                            .post(payloadToSend.toRequestBody("application/json; charset=utf-8".toMediaType()))
                            .build()

                        // Single transparent retry on transient slow-network socket drop
                        val response = try {
                            httpClient.newCall(request).execute()
                        } catch (io: IOException) {
                            Log.w(TTS_TAG, "Gemini TTS transient network drop on $modelName — retrying once")
                            Thread.sleep(240L)
                            httpClient.newCall(request).execute()
                        }

                        var needBareRetry = false
                        var completedResult: GeminiTtsSynthesisResult? = null

                        response.use { resp ->
                            val rawBody = resp.body?.string().orEmpty()
                            if (!resp.isSuccessful) {
                                val code = resp.code
                                val apiDetail = extractApiErrorMessage(rawBody)
                                Log.w(TTS_TAG, "Gemini TTS $modelName failed with HTTP $code: $apiDetail")
                                lastHttpError = GeminiTtsSynthesisResult.HttpError(
                                    httpCode = code,
                                    reason = "Gemini TTS HTTP $code ($modelName): ${apiDetail.take(160)}"
                                )

                                if (code == 404) {
                                    failed404Models.add(modelName.lowercase())
                                    return@use
                                }

                                if (code == 403 || code == 401 ||
                                    apiDetail.contains("API_KEY_INVALID", ignoreCase = true) ||
                                    apiDetail.contains("API key not valid", ignoreCase = true)
                                ) {
                                    invalidKeysThisCall.add(currentKey)
                                    encounteredQuotaOrForbidden = true
                                    com.example.core.ai.GeminiKeyRotator.markKeyCooldown(
                                        key = currentKey,
                                        httpCode = code,
                                        reason = apiDetail,
                                        bucket = com.example.core.ai.GeminiKeyBucket.TTS
                                    )
                                    return@use
                                }

                                if (code == 429 || com.example.core.ai.GeminiKeyRotator.isRotatableErrorDetail(code, apiDetail)) {
                                    encounteredQuotaOrForbidden = true
                                    // Cool down ONLY this (key, model) pair for 40s — let the SAME key still try pro-tts!
                                    keyModelCooldowns[pairKey] = System.currentTimeMillis() + 40_000L
                                    return@use
                                }

                                if (code == 400 && !triedBareRetry) {
                                    // Retry once with bare text without style wrapper
                                    needBareRetry = true
                                    return@use
                                }

                                return@use
                            }

                            val extracted = extractAudioInlineData(rawBody)
                            if (extracted == null) {
                                Log.w(TTS_TAG, "Gemini TTS $modelName returned HTTP 200 without audio inlineData (bareRetry=$triedBareRetry)")
                                if (!triedBareRetry) {
                                    needBareRetry = true
                                    return@use
                                }
                                lastHttpError = GeminiTtsSynthesisResult.HttpError(
                                    httpCode = 200,
                                    reason = "Gemini TTS ($modelName) returned no audio data."
                                )
                                return@use
                            }

                            val rawAudioBytes = Base64.decode(extracted.base64Data, Base64.DEFAULT)
                            if (rawAudioBytes.size < 64) {
                                if (!triedBareRetry) {
                                    needBareRetry = true
                                    return@use
                                }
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
                                // Save processed WAV to persistent LRU cache for 0ms instant future replay
                                runCatching {
                                    outFile.copyTo(cachedClip, overwrite = true)
                                    trimPersistentCache(context)
                                }
                            }

                            keyModelCooldowns.remove(pairKey)
                            com.example.core.ai.GeminiKeyRotator.markKeySuccess(
                                key = currentKey,
                                bucket = com.example.core.ai.GeminiKeyBucket.TTS
                            )
                            completedResult = GeminiTtsSynthesisResult.Success(
                                audioFile = outFile,
                                voiceName = voiceName,
                                modelUsed = modelName,
                                isWav = isWav
                            )
                        }

                        if (completedResult != null) {
                            return@withContext completedResult!!
                        }
                        if (needBareRetry && !triedBareRetry) {
                            triedBareRetry = true
                            continue
                        }
                        // If model returned 404, skip remaining keys for this dead model
                        if (modelName.lowercase() in failed404Models) break
                        break
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        Log.w(TTS_TAG, "Gemini TTS network error on $modelName", e)
                        lastHttpError = GeminiTtsSynthesisResult.HttpError(
                            httpCode = 0,
                            reason = "Gemini TTS network error: ${e.localizedMessage ?: "Connection failed"}"
                        )
                        break
                    } catch (e: Exception) {
                        Log.w(TTS_TAG, "Gemini TTS unexpected error on $modelName", e)
                        lastHttpError = GeminiTtsSynthesisResult.HttpError(
                            httpCode = 0,
                            reason = "Gemini TTS error: ${e.localizedMessage ?: "Synthesis failed"}"
                        )
                        break
                    }
                }
                if (modelName.lowercase() in failed404Models) break
            }
        }

        if (encounteredQuotaOrForbidden) {
            return@withContext GeminiTtsSynthesisResult.AllKeysExhausted(
                com.example.core.ai.GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE
            )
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
