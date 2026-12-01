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
private const val NOT_FOUND_FALLBACK_MODEL = "gemini-2.5-flash"
private const val MIN_REQUEST_INTERVAL_MS = 2_000L
private const val RATE_LIMIT_RETRY_DELAY_MS = 3_000L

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
 * - Built-in 2-second request debounce to prevent rapid/duplicate spam
 * - Silent HTTP 429 rate-limit recovery: waits 3 seconds and retries once,
 *   automatically falling back to `gemini-2.5-flash-lite`
 * - Supports text, multimodal images, Google Search grounding, and JSON mode
 */
class DirectGeminiRestClient(
    private val httpClient: OkHttpClient
) {
    companion object {
        const val DEFAULT_DIRECT_GEMINI_MODEL = "gemini-3.8-flash"
    }

    private val debounceMutex = Mutex()
    private val lastRequestTimestampMs = AtomicLong(0L)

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
        temperature: Float = 0.6f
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
        } catch (rateLimitErr: RateLimitException) {
            // Silent 429 protection: wait 3 seconds, then retry once with gemini-2.5-flash-lite
            val retryModel = if (normalizedModel.equals(RATE_LIMIT_FALLBACK_MODEL, ignoreCase = true)) {
                RATE_LIMIT_FALLBACK_MODEL
            } else {
                RATE_LIMIT_FALLBACK_MODEL
            }
            Log.w(REST_TAG, "HTTP 429 on $normalizedModel — waiting 3s and retrying silently with $retryModel")
            delay(RATE_LIMIT_RETRY_DELAY_MS)
            lastRequestTimestampMs.set(System.currentTimeMillis())

            return@withContext try {
                executeWithToolFallback(
                    apiKey = cleanKey,
                    modelName = retryModel,
                    partsArray = partsArray,
                    enableGoogleSearch = enableGoogleSearch,
                    responseMimeType = responseMimeType,
                    temperature = temperature
                )
            } catch (retryNotFound: ModelNotFoundOrUnsupportedException) {
                // If flash-lite is unavailable on this key/region, retry the primary model once after cooldown
                executeWithToolFallback(
                    apiKey = cleanKey,
                    modelName = normalizedModel,
                    partsArray = partsArray,
                    enableGoogleSearch = enableGoogleSearch,
                    responseMimeType = responseMimeType,
                    temperature = temperature
                )
            } catch (retryRateLimit: RateLimitException) {
                throw IllegalStateException(
                    "Gemini API rate limit reached (HTTP 429) even after auto-retry on $retryModel. Please wait a moment and try again."
                )
            }
        } catch (notFoundErr: ModelNotFoundOrUnsupportedException) {
            // If configured model returns 404, try fallback chain cleanly without gemini-2.0-flash
            val fallbacks = listOf(DEFAULT_DIRECT_GEMINI_MODEL, RATE_LIMIT_FALLBACK_MODEL, NOT_FOUND_FALLBACK_MODEL)
                .filterNot { it.equals(normalizedModel, ignoreCase = true) }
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
                } catch (e: RateLimitException) {
                    delay(RATE_LIMIT_RETRY_DELAY_MS)
                    lastErr = IllegalStateException("Gemini API rate limit reached (HTTP 429). Please wait a few seconds and retry.")
                }
            }
            throw lastErr
        }
    }

    private fun normalizeModelName(rawModel: String): String {
        val cleaned = rawModel.trim().removePrefix("models/").trim()
        return when {
            cleaned.isBlank() -> DEFAULT_DIRECT_GEMINI_MODEL
            cleaned.equals("gemini-2.0-flash", ignoreCase = true) -> DEFAULT_DIRECT_GEMINI_MODEL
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
            if (enableGoogleSearch && e !is RateLimitException && e !is ModelNotFoundOrUnsupportedException &&
                e.message?.contains("google_search", ignoreCase = true) == true
            ) {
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
        temperature: Float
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
                if (response.code == 429) {
                    throw RateLimitException("HTTP 429: $apiMessage")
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
}
