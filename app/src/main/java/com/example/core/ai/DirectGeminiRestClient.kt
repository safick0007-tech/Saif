package com.example.core.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.data.GroundingCitation
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicLong

private const val REST_TAG = "DirectGeminiRest"
private const val GEMINI_REST_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
private const val DEFAULT_DIRECT_GEMINI_MODEL = "gemini-3.8-flash"
private const val RATE_LIMIT_FALLBACK_MODEL = "gemini-2.5-flash-lite"
private const val SECONDARY_LITE_MODEL = "gemini-3.8-flash-lite"
private const val TERTIARY_LITE_MODEL = "gemini-2.0-flash-lite"
private const val MIN_REQUEST_INTERVAL_MS = 2_000L
private const val SERVER_RETRY_DELAY_MS = 2_000L
private const val RATE_LIMIT_RETRY_DELAY_MS = 3_000L

private val DEPRECATED_MODELS = setOf(
    "gemini-2.0-flash",
    "gemini-2.0-flash-exp",
    "gemini-2.5-flash"
)

sealed class GeminiKeyVerificationResult {
    data class Valid(
        val modelName: String,
        val badgeText: String = "Verified — Key is valid. Live voice is available (Gemini 3.8 Live)"
    ) : GeminiKeyVerificationResult()

    data class Invalid(
        val httpCode: Int,
        val reason: String
    ) : GeminiKeyVerificationResult()
}

/**
 * Standalone Direct Gemini REST API client (generativelanguage.googleapis.com).
 *
 * Features:
 * - Zero dependency on FirebaseApp or google-services.json
 * - Always trims API key and model name before every request
 * - Auto-migrates deprecated models (`gemini-2.0-flash`, `gemini-2.5-flash`) to `gemini-3.8-flash`
 * - Built-in 2-second request debounce to prevent rapid/duplicate spam
 * - Automatically strips `google_search` grounding tool if free-tier quota rejects it (HTTP 429/400/403)
 * - Silent HTTP 429 rate-limit recovery: waits 3 seconds and retries across available flash/lite models
 * - Dynamic model discovery (`GET /v1beta/models`) fallback so 404 never blocks the user
 */
class DirectGeminiRestClient(
    private val httpClient: OkHttpClient
) {
    companion object {
        const val DEFAULT_DIRECT_GEMINI_MODEL = "gemini-3.8-flash"

        fun isDeprecatedModel(modelName: String): Boolean {
            val cleaned = modelName.trim().removePrefix("models/").trim().lowercase()
            return cleaned in DEPRECATED_MODELS
        }
    }

    private val debounceMutex = Mutex()
    private val lastRequestTimestampMs = AtomicLong(0L)
    @Volatile
    private var cachedModelsKeyHash: Int = 0
    @Volatile
    private var cachedDiscoveredFlashModels: List<String> = emptyList()

    /**
     * Single lightweight metadata call (`GET /v1beta/models/{model}`) to verify the Gemini API key
     * without consuming text-generation tokens or triggering rate limits.
     */
    suspend fun verifyApiKey(
        apiKey: String,
        model: String = DEFAULT_DIRECT_GEMINI_MODEL
    ): GeminiKeyVerificationResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        if (cleanKey.isBlank()) {
            return@withContext GeminiKeyVerificationResult.Invalid(0, "Please enter a Gemini API key first.")
        }
        val normalizedModel = normalizeModelName(model)

        try {
            val modelUrl = "$GEMINI_REST_BASE/$normalizedModel?key=$cleanKey"
            val req = Request.Builder().url(modelUrl).get().build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    return@withContext GeminiKeyVerificationResult.Valid(modelName = normalizedModel)
                }
                if (resp.code == 400 || resp.code == 401 || resp.code == 403) {
                    val msg = extractApiErrorMessage(raw)
                    return@withContext GeminiKeyVerificationResult.Invalid(
                        resp.code,
                        "HTTP ${resp.code}: Invalid API key ($msg)"
                    )
                }
                // If specific model returned 404, verify the key itself via lightweight models list
                if (resp.code == 404) {
                    val listReq = Request.Builder()
                        .url("$GEMINI_REST_BASE?pageSize=1&key=$cleanKey")
                        .get()
                        .build()
                    httpClient.newCall(listReq).execute().use { listResp ->
                        val listRaw = listResp.body?.string().orEmpty()
                        return@withContext if (listResp.isSuccessful) {
                            GeminiKeyVerificationResult.Valid(modelName = normalizedModel)
                        } else {
                            GeminiKeyVerificationResult.Invalid(
                                listResp.code,
                                "HTTP ${listResp.code}: ${extractApiErrorMessage(listRaw)}"
                            )
                        }
                    }
                }
                val errMsg = extractApiErrorMessage(raw)
                return@withContext GeminiKeyVerificationResult.Invalid(resp.code, "HTTP ${resp.code}: $errMsg")
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            GeminiKeyVerificationResult.Invalid(0, "Network error: ${e.localizedMessage ?: "Check internet connection"}")
        }
    }

    suspend fun generateContent(
        apiKey: String,
        model: String,
        prompt: String,
        bitmaps: List<Bitmap> = emptyList(),
        enableGoogleSearch: Boolean = false,
        responseMimeType: String? = null,
        temperature: Float = 0.6f,
        onStatusUpdate: ((String) -> Unit)? = null
    ): AiResult = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.trim()
        require(cleanKey.isNotBlank()) { "Gemini API key is missing." }

        val normalizedModel = normalizeModelName(model)

        // 2-second smart cooldown between sequential Gemini requests to protect free-tier RPM
        debounceMutex.withLock {
            val now = System.currentTimeMillis()
            val elapsed = now - lastRequestTimestampMs.get()
            if (lastRequestTimestampMs.get() > 0L && elapsed in 0 until MIN_REQUEST_INTERVAL_MS) {
                delay(MIN_REQUEST_INTERVAL_MS - elapsed)
            }
            lastRequestTimestampMs.set(System.currentTimeMillis())
        }

        val partsArray = JSONArray().apply {
            put(JSONObject().put("text", prompt))
            bitmaps.take(4).forEach { bmp ->
                val jpegBytes = compressBitmapForGemini(bmp)
                val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
                put(
                    JSONObject().put(
                        "inline_data",
                        JSONObject()
                            .put("mime_type", "image/jpeg")
                            .put("data", b64)
                    )
                )
            }
        }

        try {
            return@withContext executeWithToolFallback(
                apiKey = cleanKey,
                modelName = normalizedModel,
                partsArray = partsArray,
                enableGoogleSearch = enableGoogleSearch,
                responseMimeType = responseMimeType,
                temperature = temperature
            )
        } catch (e: CancellationException) {
            throw e
        } catch (serverErr: TransientServerException) {
            // Silent HTTP 503/500/502/504 handling: show subtle HUD status, wait 2s and retry primary once,
            // then walk lightweight fallback models + discovered Flash/Lite models before showing any error.
            Log.w(REST_TAG, "HTTP ${serverErr.httpCode} on $normalizedModel — waiting 2s and retrying once")
            onStatusUpdate?.invoke("SWITCHING SERVER...")
            delay(SERVER_RETRY_DELAY_MS)
            lastRequestTimestampMs.set(System.currentTimeMillis())

            try {
                return@withContext executeWithToolFallback(
                    apiKey = cleanKey,
                    modelName = normalizedModel,
                    partsArray = partsArray,
                    enableGoogleSearch = enableGoogleSearch,
                    responseMimeType = responseMimeType,
                    temperature = temperature
                )
            } catch (e: CancellationException) {
                throw e
            } catch (retryErr: Exception) {
                if (retryErr !is TransientServerException &&
                    retryErr !is RateLimitException &&
                    retryErr !is ModelNotFoundOrUnsupportedException
                ) {
                    throw retryErr
                }
                Log.w(REST_TAG, "Primary retry on $normalizedModel failed (${retryErr.message}); switching to lightweight fallbacks")
            }

            onStatusUpdate?.invoke("SWITCHING SERVER...")
            val discovered = discoverWorkingFlashModels(cleanKey)
            val fallbackModels = buildList {
                add(SECONDARY_LITE_MODEL)
                add(RATE_LIMIT_FALLBACK_MODEL)
                add(TERTIARY_LITE_MODEL)
                addAll(discovered)
            }.distinctBy { it.lowercase() }
                .filterNot { it.equals(normalizedModel, ignoreCase = true) || isDeprecatedModel(it) }
                .take(6)

            for (candidate in fallbackModels) {
                try {
                    Log.w(REST_TAG, "Falling back after HTTP ${serverErr.httpCode} to $candidate")
                    return@withContext executeSingleModelCall(
                        apiKey = cleanKey,
                        modelName = candidate,
                        partsArray = partsArray,
                        enableGoogleSearch = false,
                        responseMimeType = responseMimeType,
                        temperature = temperature
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: TransientServerException) {
                    Log.w(REST_TAG, "Fallback model $candidate also busy (HTTP ${e.httpCode}), trying next")
                } catch (e: RateLimitException) {
                    Log.w(REST_TAG, "Fallback model $candidate hit HTTP 429, trying next")
                } catch (e: ModelNotFoundOrUnsupportedException) {
                    Log.w(REST_TAG, "Fallback model $candidate unavailable (404), trying next")
                }
            }

            throw IllegalStateException(
                "Gemini servers are temporarily overloaded (HTTP ${serverErr.httpCode}) across all fallback models. Please try again in a moment."
            )
        } catch (rateLimitErr: RateLimitException) {
            // Silent 429 recovery: notify HUD, wait 3 seconds, then try lightweight + discovered models WITHOUT google_search
            Log.w(REST_TAG, "HTTP 429 on $normalizedModel — waiting 3s before silent fallback retry")
            onStatusUpdate?.invoke("SWITCHING SERVER...")
            delay(RATE_LIMIT_RETRY_DELAY_MS)
            lastRequestTimestampMs.set(System.currentTimeMillis())

            val discovered = discoverWorkingFlashModels(cleanKey)
            val candidateFallbacks = buildList {
                add(SECONDARY_LITE_MODEL)
                add(RATE_LIMIT_FALLBACK_MODEL)
                add(TERTIARY_LITE_MODEL)
                addAll(discovered)
                add(normalizedModel)
            }.distinctBy { it.lowercase() }
                .filterNot { isDeprecatedModel(it) }
                .take(6)

            for (candidate in candidateFallbacks) {
                try {
                    Log.w(REST_TAG, "Retrying silently after HTTP 429 using $candidate (no search tool)")
                    return@withContext executeSingleModelCall(
                        apiKey = cleanKey,
                        modelName = candidate,
                        partsArray = partsArray,
                        enableGoogleSearch = false,
                        responseMimeType = responseMimeType,
                        temperature = temperature
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ModelNotFoundOrUnsupportedException) {
                    Log.w(REST_TAG, "Fallback model $candidate unavailable (404), trying next")
                } catch (e: TransientServerException) {
                    Log.w(REST_TAG, "Fallback model $candidate busy (HTTP ${e.httpCode}), trying next")
                } catch (e: RateLimitException) {
                    Log.w(REST_TAG, "Fallback model $candidate also hit HTTP 429")
                }
            }

            throw IllegalStateException(
                "Gemini ফ্রি-টিয়ার লিমিট সাময়িকভাবে পূর্ণ হয়েছে (HTTP 429)। ৩০ সেকেন্ড পরে চেষ্টা করুন অথবা সরাসরি Live Soul বাটনে কথা বলুন।"
            )
        } catch (notFoundErr: ModelNotFoundOrUnsupportedException) {
            // Configured model returned 404: discover live available models on this key & fall back cleanly
            onStatusUpdate?.invoke("SWITCHING SERVER...")
            val discovered = discoverWorkingFlashModels(cleanKey)
            val fallbacks = buildList {
                add(DEFAULT_DIRECT_GEMINI_MODEL)
                add(SECONDARY_LITE_MODEL)
                add(RATE_LIMIT_FALLBACK_MODEL)
                add(TERTIARY_LITE_MODEL)
                addAll(discovered)
            }.distinctBy { it.lowercase() }
                .filterNot { it.equals(normalizedModel, ignoreCase = true) || isDeprecatedModel(it) }
                .take(6)

            var lastErr: Exception = notFoundErr
            for (fb in fallbacks) {
                try {
                    Log.w(REST_TAG, "Model $normalizedModel returned 404, falling back to $fb")
                    return@withContext executeWithToolFallback(
                        apiKey = cleanKey,
                        modelName = fb,
                        partsArray = partsArray,
                        enableGoogleSearch = enableGoogleSearch,
                        responseMimeType = responseMimeType,
                        temperature = temperature
                    )
                } catch (e: CancellationException) {
                    throw e
                } catch (e: ModelNotFoundOrUnsupportedException) {
                    lastErr = e
                } catch (e: TransientServerException) {
                    Log.w(REST_TAG, "Fallback model $fb busy (HTTP ${e.httpCode}), trying next")
                    lastErr = IllegalStateException(
                        "Gemini servers are temporarily overloaded (HTTP ${e.httpCode}). Please try again in a moment."
                    )
                } catch (e: RateLimitException) {
                    delay(RATE_LIMIT_RETRY_DELAY_MS)
                    lastErr = IllegalStateException(
                        "Gemini ফ্রি-টিয়ার লিমিট সাময়িকভাবে পূর্ণ হয়েছে (HTTP 429)। ৩০ সেকেন্ড পরে চেষ্টা করুন অথবা Live Soul মোড ব্যবহার করুন।"
                    )
                }
            }
            throw lastErr
        }
    }

    private fun discoverWorkingFlashModels(apiKey: String): List<String> {
        val keyHash = apiKey.hashCode()
        if (cachedModelsKeyHash == keyHash && cachedDiscoveredFlashModels.isNotEmpty()) {
            return cachedDiscoveredFlashModels
        }
        return try {
            val req = Request.Builder()
                .url("$GEMINI_REST_BASE?pageSize=50&key=${apiKey.trim()}")
                .get()
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return emptyList()
                val raw = resp.body?.string().orEmpty()
                val modelsArr = JSONObject(raw).optJSONArray("models") ?: return emptyList()
                val found = mutableListOf<String>()
                for (i in 0 until modelsArr.length()) {
                    val obj = modelsArr.optJSONObject(i) ?: continue
                    val name = obj.optString("name", "").removePrefix("models/").trim()
                    if (name.isBlank() || isDeprecatedModel(name)) continue
                    val lower = name.lowercase()
                    if (!lower.contains("gemini") || !lower.contains("flash")) continue
                    if (lower.contains("tts") || lower.contains("image") || lower.contains("embedding") || lower.contains("live") || lower.contains("native-audio")) {
                        continue
                    }
                    val methods = obj.optJSONArray("supportedGenerationMethods")
                    var supportsGenerate = false
                    if (methods != null) {
                        for (j in 0 until methods.length()) {
                            if (methods.optString(j) == "generateContent") {
                                supportsGenerate = true
                                break
                            }
                        }
                    }
                    if (supportsGenerate) {
                        found.add(name)
                    }
                }
                val prioritized = found.sortedWith(
                    compareByDescending<String> { it.contains("3.8") }
                        .thenByDescending { it.contains("lite") }
                        .thenByDescending { it.contains("3.") }
                        .thenByDescending { it }
                )
                cachedModelsKeyHash = keyHash
                cachedDiscoveredFlashModels = prioritized
                prioritized
            }
        } catch (e: Exception) {
            Log.w(REST_TAG, "Dynamic model discovery skipped: ${e.message}")
            emptyList()
        }
    }

    private fun normalizeModelName(rawModel: String): String {
        val cleaned = rawModel.trim().removePrefix("models/").trim()
        return when {
            cleaned.isBlank() -> DEFAULT_DIRECT_GEMINI_MODEL
            isDeprecatedModel(cleaned) -> DEFAULT_DIRECT_GEMINI_MODEL
            else -> cleaned
        }
    }

    private fun executeWithToolFallback(
        apiKey: String,
        modelName: String,
        partsArray: JSONArray,
        enableGoogleSearch: Boolean,
        responseMimeType: String?,
        temperature: Float
    ): AiResult {
        return try {
            executeSingleModelCall(
                apiKey = apiKey,
                modelName = modelName,
                partsArray = partsArray,
                enableGoogleSearch = enableGoogleSearch,
                responseMimeType = responseMimeType,
                temperature = temperature
            )
        } catch (e: Exception) {
            // Free-tier keys frequently return HTTP 429 / 400 / 403 when Google Search grounding tool is attached.
            // Immediately retry the SAME model WITHOUT google_search, while letting 404 and 5xx flow cleanly to retry/fallback.
            if (enableGoogleSearch && e !is ModelNotFoundOrUnsupportedException && e !is TransientServerException) {
                Log.w(REST_TAG, "Grounded request failed on $modelName (${e.message}) — retrying cleanly without google_search tool")
                executeSingleModelCall(
                    apiKey = apiKey,
                    modelName = modelName,
                    partsArray = partsArray,
                    enableGoogleSearch = false,
                    responseMimeType = responseMimeType,
                    temperature = temperature
                )
            } else {
                throw e
            }
        }
    }

    private fun executeSingleModelCall(
        apiKey: String,
        modelName: String,
        partsArray: JSONArray,
        enableGoogleSearch: Boolean,
        responseMimeType: String?,
        temperature: Float,
        includeZeroThinkingBudget: Boolean = true
    ): AiResult {
        val cleanKey = apiKey.trim()
        val cleanModel = modelName.trim().removePrefix("models/").trim()

        val body = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", partsArray)
                )
            )
            put(
                "generationConfig",
                JSONObject().apply {
                    put("temperature", temperature.toDouble())
                    if (includeZeroThinkingBudget) {
                        put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                    }
                    if (!responseMimeType.isNullOrBlank()) {
                        put("responseMimeType", responseMimeType)
                    }
                }
            )
            if (enableGoogleSearch && responseMimeType.isNullOrBlank()) {
                put(
                    "tools",
                    JSONArray().put(JSONObject().put("google_search", JSONObject()))
                )
            }
        }

        val url = "$GEMINI_REST_BASE/$cleanModel:generateContent?key=$cleanKey"
        val request = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val apiMessage = extractApiErrorMessage(raw)
                // If an older fallback model rejects thinkingConfig with HTTP 400, immediately retry without it
                if (response.code == 400 && includeZeroThinkingBudget &&
                    (apiMessage.contains("thinking", ignoreCase = true) || apiMessage.contains("Unknown name", ignoreCase = true))
                ) {
                    Log.w(REST_TAG, "Model $cleanModel does not accept thinkingConfig — retrying without thinkingBudget")
                    return executeSingleModelCall(
                        apiKey = apiKey,
                        modelName = modelName,
                        partsArray = partsArray,
                        enableGoogleSearch = enableGoogleSearch,
                        responseMimeType = responseMimeType,
                        temperature = temperature,
                        includeZeroThinkingBudget = false
                    )
                }
                if (response.code == 429) {
                    throw RateLimitException("HTTP 429: $apiMessage")
                }
                if (response.code == 500 || response.code == 502 || response.code == 503 || response.code == 504 ||
                    (response.code >= 500 && response.code < 600) ||
                    apiMessage.contains("high demand", ignoreCase = true) ||
                    apiMessage.contains("overloaded", ignoreCase = true) ||
                    apiMessage.contains("service unavailable", ignoreCase = true)
                ) {
                    throw TransientServerException(response.code, "HTTP ${response.code}: $apiMessage")
                }
                if (response.code == 404 || apiMessage.contains("not found", ignoreCase = true) ||
                    apiMessage.contains("not supported", ignoreCase = true)
                ) {
                    throw ModelNotFoundOrUnsupportedException("HTTP ${response.code}: $apiMessage")
                }
                val friendlyMsg = when (response.code) {
                    400, 401, 403 -> "Invalid or unauthorized Gemini API key. Check your key in Control → LLM Brain. ($apiMessage)"
                    else -> "Gemini REST error (HTTP ${response.code}): ${apiMessage.take(180)}"
                }
                throw IllegalStateException(friendlyMsg)
            }

            val root = JSONObject(raw)
            val candidates = root.optJSONArray("candidates")
            val firstCandidate = candidates?.optJSONObject(0)
            val contentParts = firstCandidate?.optJSONObject("content")?.optJSONArray("parts")

            val textBuilder = StringBuilder()
            if (contentParts != null) {
                for (i in 0 until contentParts.length()) {
                    val partText = contentParts.optJSONObject(i)?.optString("text", "").orEmpty()
                    if (partText.isNotEmpty()) {
                        if (textBuilder.isNotEmpty()) textBuilder.append("\n")
                        textBuilder.append(partText)
                    }
                }
            }

            val finalText = textBuilder.toString().trim()
            if (finalText.isBlank()) {
                throw IllegalStateException("Gemini returned an empty response. Please try again.")
            }

            val citations = extractRestCitations(firstCandidate)
            return AiResult(text = finalText, citations = citations)
        }
    }

    private fun extractRestCitations(candidate: JSONObject?): List<GroundingCitation> {
        if (candidate == null) return emptyList()
        return try {
            val grounding = candidate.optJSONObject("groundingMetadata") ?: return emptyList()
            val chunks = grounding.optJSONArray("groundingChunks") ?: return emptyList()
            val list = mutableListOf<GroundingCitation>()
            for (i in 0 until chunks.length()) {
                val web = chunks.optJSONObject(i)?.optJSONObject("web") ?: continue
                val uri = web.optString("uri", "").trim()
                if (uri.isNotBlank()) {
                    val title = web.optString("title", "").trim().ifBlank { uri }
                    list.add(GroundingCitation(title = title, url = uri))
                }
            }
            list.distinctBy { it.url }
        } catch (_: Exception) {
            emptyList()
        }
    }

    private fun extractApiErrorMessage(raw: String): String {
        return try {
            val err = JSONObject(raw).optJSONObject("error")
            err?.optString("message", "")?.takeIf { it.isNotBlank() } ?: raw.take(180)
        } catch (_: Exception) {
            raw.take(180)
        }
    }

    private fun compressBitmapForGemini(bitmap: Bitmap): ByteArray {
        val maxDim = 1024
        val scaled = if (bitmap.width > maxDim || bitmap.height > maxDim) {
            val ratio = minOf(maxDim.toFloat() / bitmap.width, maxDim.toFloat() / bitmap.height)
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else {
            bitmap
        }
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        if (scaled !== bitmap) {
            runCatching { scaled.recycle() }
        }
        return out.toByteArray()
    }

    private class ModelNotFoundOrUnsupportedException(message: String) : Exception(message)
    private class RateLimitException(message: String) : Exception(message)
    private class TransientServerException(val httpCode: Int, message: String) : Exception(message)
}
