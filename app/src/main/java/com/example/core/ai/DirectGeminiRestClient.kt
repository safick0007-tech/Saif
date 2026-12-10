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
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

private const val REST_TAG = "DirectGeminiRest"
private const val GEMINI_REST_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
private const val DEFAULT_DIRECT_GEMINI_MODEL = "gemini-2.5-flash"
private const val RATE_LIMIT_FALLBACK_MODEL = "gemini-2.0-flash"
private const val SECONDARY_LITE_MODEL = "gemini-2.5-flash-lite"
private const val TERTIARY_LITE_MODEL = "gemini-2.0-flash-lite"
private const val MIN_REQUEST_INTERVAL_MS = 1_200L
private const val SERVER_RETRY_DELAY_MS = 350L
private const val RATE_LIMIT_RETRY_DELAY_MS = 500L

private val DEPRECATED_MODELS = setOf(
    "gemini-1.0-pro",
    "gemini-1.5-flash",
    "gemini-1.5-pro",
    "gemini-2.0-flash-exp",
    "gemini-3.8-flash",
    "gemini-3.8-flash-lite"
)

sealed class GeminiKeyVerificationResult {
    data class Valid(
        val modelName: String,
        val badgeText: String = "Verified — Key is valid. Fast Chat & Live Soul ready"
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
 * - Defaults to ultra-fast `gemini-2.5-flash-lite` and caches the fastest confirmed working model per key
 * - Remembers 404 models in memory so they are never retried on subsequent chat turns
 * - Zero-delay failover across fast flash/lite models + zero-thinking budget for sub-second chat replies
 */
class DirectGeminiRestClient(
    baseHttpClient: OkHttpClient
) {
    private val httpClient: OkHttpClient = baseHttpClient.newBuilder()
        .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
        .connectTimeout(25, TimeUnit.SECONDS)
        .readTimeout(28, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()

    companion object {
        const val DEFAULT_DIRECT_GEMINI_MODEL = "gemini-2.5-flash"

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
    @Volatile
    private var cachedWorkingModelKeyHash: Int = 0
    @Volatile
    private var cachedWorkingModel: String? = null
    private val failed404Models = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    /**
     * Lightweight metadata verification (`GET /v1beta/models/{model}`) across all pasted Gemini API keys
     * without consuming text-generation tokens or triggering rate limits.
     */
    suspend fun verifyApiKey(
        apiKey: String,
        model: String = DEFAULT_DIRECT_GEMINI_MODEL
    ): GeminiKeyVerificationResult = withContext(Dispatchers.IO) {
        val parsedKeys = GeminiKeyRotator.parseKeys(apiKey)
        if (parsedKeys.isEmpty()) {
            return@withContext GeminiKeyVerificationResult.Invalid(0, "Please enter at least one Gemini API key first.")
        }
        val normalizedModel = normalizeModelName(model)

        var validCount = 0
        var lastErrorCode = 0
        var lastErrorReason = ""

        for (singleKey in parsedKeys) {
            when (val res = verifySingleKey(singleKey, normalizedModel)) {
                is GeminiKeyVerificationResult.Valid -> {
                    validCount++
                    GeminiKeyRotator.markKeySuccess(singleKey)
                }
                is GeminiKeyVerificationResult.Invalid -> {
                    lastErrorCode = res.httpCode
                    lastErrorReason = res.reason
                    if (GeminiKeyRotator.isRotatableHttpCode(res.httpCode)) {
                        GeminiKeyRotator.markKeyCooldown(singleKey, res.httpCode, res.reason)
                    }
                }
            }
        }

        if (validCount > 0) {
            val badge = when {
                parsedKeys.size > 1 && validCount == parsedKeys.size ->
                    "Verified — $validCount Gemini Keys Active • Auto-Rotation Ready"
                parsedKeys.size > 1 ->
                    "Verified — $validCount/${parsedKeys.size} Gemini Keys Active • Auto-Rotation Ready"
                else ->
                    "Verified — Key is valid. Fast Chat, Voice & Live Soul ready"
            }
            return@withContext GeminiKeyVerificationResult.Valid(
                modelName = normalizedModel,
                badgeText = badge
            )
        }

        GeminiKeyVerificationResult.Invalid(
            httpCode = lastErrorCode,
            reason = lastErrorReason.ifBlank { "No valid Gemini API keys found." }
        )
    }

    private fun verifySingleKey(
        cleanKey: String,
        normalizedModel: String
    ): GeminiKeyVerificationResult {
        return try {
            val modelUrl = "$GEMINI_REST_BASE/$normalizedModel?key=$cleanKey"
            val req = Request.Builder().url(modelUrl).get().build()
            httpClient.newCall(req).execute().use { resp ->
                val raw = resp.body?.string().orEmpty()
                if (resp.isSuccessful) {
                    return GeminiKeyVerificationResult.Valid(modelName = normalizedModel)
                }
                if (resp.code == 400 || resp.code == 401 || resp.code == 403) {
                    val msg = extractApiErrorMessage(raw)
                    val isKeyInvalid = resp.code == 401 || resp.code == 403 ||
                        raw.contains("API_KEY_INVALID", ignoreCase = true) ||
                        msg.contains("API_KEY_INVALID", ignoreCase = true) ||
                        msg.contains("API key not valid", ignoreCase = true)
                    val reason = if (isKeyInvalid) {
                        "HTTP ${resp.code}: Invalid API key ($msg)"
                    } else {
                        "HTTP ${resp.code}: $msg"
                    }
                    return GeminiKeyVerificationResult.Invalid(resp.code, reason)
                }
                if (resp.code == 404) {
                    val listReq = Request.Builder()
                        .url("$GEMINI_REST_BASE?pageSize=1&key=$cleanKey")
                        .get()
                        .build()
                    httpClient.newCall(listReq).execute().use { listResp ->
                        val listRaw = listResp.body?.string().orEmpty()
                        return if (listResp.isSuccessful) {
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
                GeminiKeyVerificationResult.Invalid(resp.code, "HTTP ${resp.code}: $errMsg")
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
        onStatusUpdate: ((String) -> Unit)? = null,
        skipDebounce: Boolean = false,
        fastChatMode: Boolean = false
    ): AiResult = withContext(Dispatchers.IO) {
        require(GeminiKeyRotator.hasAnyConfiguredKeys(apiKey)) { "Gemini API key is missing." }

        val candidateKeys = GeminiKeyRotator.acquireCandidateOrder(apiKey)
        if (candidateKeys.isEmpty()) {
            throw IllegalStateException(GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE)
        }

        // Only apply cooldown for background/automated calls; interactive chat ALWAYS skips debounce!
        if (!skipDebounce) {
            debounceMutex.withLock {
                val now = System.currentTimeMillis()
                val elapsed = now - lastRequestTimestampMs.get()
                if (lastRequestTimestampMs.get() > 0L && elapsed in 0 until MIN_REQUEST_INTERVAL_MS) {
                    delay(MIN_REQUEST_INTERVAL_MS - elapsed)
                }
                lastRequestTimestampMs.set(System.currentTimeMillis())
            }
        } else {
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

        var lastException: Exception? = null
        var hadRotatableKeyFailure = false

        for ((keyIndex, currentKey) in candidateKeys.withIndex()) {
            val hasNextKey = keyIndex < candidateKeys.lastIndex
            try {
                val result = generateContentWithSingleKey(
                    cleanKey = currentKey,
                    model = model,
                    partsArray = partsArray,
                    enableGoogleSearch = enableGoogleSearch,
                    responseMimeType = responseMimeType,
                    temperature = temperature,
                    onStatusUpdate = onStatusUpdate,
                    fastChatMode = fastChatMode,
                    preferRotateOverModelFallbackOn429 = hasNextKey
                )
                GeminiKeyRotator.markKeySuccess(currentKey)
                return@withContext result
            } catch (e: CancellationException) {
                throw e
            } catch (e: RateLimitException) {
                hadRotatableKeyFailure = true
                GeminiKeyRotator.markKeyCooldown(currentKey, 429, e.message.orEmpty())
                lastException = e
                Log.w(REST_TAG, "HTTP 429 on key #${keyIndex + 1} — rotating silently to next Gemini key")
            } catch (e: KeyForbiddenException) {
                hadRotatableKeyFailure = true
                GeminiKeyRotator.markKeyCooldown(currentKey, e.httpCode, e.message.orEmpty())
                lastException = e
                Log.w(REST_TAG, "HTTP ${e.httpCode} on key #${keyIndex + 1} — rotating silently to next Gemini key")
            } catch (e: Exception) {
                lastException = e
                if (!hasNextKey) throw e
                Log.w(REST_TAG, "Request error on key #${keyIndex + 1} (${e.message}) — trying next key")
            }
        }

        if (hadRotatableKeyFailure || GeminiKeyRotator.isAllKeysExhausted(apiKey)) {
            throw IllegalStateException(GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE)
        }
        throw lastException ?: IllegalStateException(GeminiKeyRotator.ALL_KEYS_RESTING_MESSAGE)
    }

    private suspend fun generateContentWithSingleKey(
        cleanKey: String,
        model: String,
        partsArray: JSONArray,
        enableGoogleSearch: Boolean,
        responseMimeType: String?,
        temperature: Float,
        onStatusUpdate: ((String) -> Unit)?,
        fastChatMode: Boolean,
        preferRotateOverModelFallbackOn429: Boolean
    ): AiResult {
        val keyHash = cleanKey.hashCode()
        val requestedNormalized = normalizeModelName(model)
        val normalizedModel = when {
            cachedWorkingModelKeyHash == keyHash &&
                !cachedWorkingModel.isNullOrBlank() &&
                (fastChatMode || requestedNormalized.lowercase() in failed404Models) -> cachedWorkingModel!!
            requestedNormalized.lowercase() in failed404Models -> DEFAULT_DIRECT_GEMINI_MODEL
            else -> requestedNormalized
        }

        fun rememberWorkingModel(working: String) {
            cachedWorkingModelKeyHash = keyHash
            cachedWorkingModel = working
        }

        try {
            val res = executeWithToolFallback(
                apiKey = cleanKey,
                modelName = normalizedModel,
                partsArray = partsArray,
                enableGoogleSearch = enableGoogleSearch,
                responseMimeType = responseMimeType,
                temperature = temperature,
                fastChatMode = fastChatMode
            )
            rememberWorkingModel(normalizedModel)
            return res
        } catch (e: CancellationException) {
            throw e
        } catch (e: KeyForbiddenException) {
            throw e
        } catch (serverErr: TransientServerException) {
            Log.w(REST_TAG, "HTTP ${serverErr.httpCode} on $normalizedModel — failing over immediately")
            onStatusUpdate?.invoke("SWITCHING SERVER...")

            val fallbackModels = buildList {
                add(DEFAULT_DIRECT_GEMINI_MODEL)
                add(RATE_LIMIT_FALLBACK_MODEL)
                add(SECONDARY_LITE_MODEL)
                add(TERTIARY_LITE_MODEL)
                if (cachedModelsKeyHash == keyHash) addAll(cachedDiscoveredFlashModels)
            }.distinctBy { it.lowercase() }
                .filterNot {
                    it.equals(normalizedModel, ignoreCase = true) ||
                        isDeprecatedModel(it) ||
                        it.lowercase() in failed404Models
                }
                .take(4)

            for (candidate in fallbackModels) {
                try {
                    val res = executeSingleModelCall(
                        apiKey = cleanKey,
                        modelName = candidate,
                        partsArray = partsArray,
                        enableGoogleSearch = false,
                        responseMimeType = responseMimeType,
                        temperature = temperature,
                        fastChatMode = fastChatMode
                    )
                    rememberWorkingModel(candidate)
                    return res
                } catch (e: CancellationException) {
                    throw e
                } catch (e: KeyForbiddenException) {
                    throw e
                } catch (e: RateLimitException) {
                    if (preferRotateOverModelFallbackOn429) throw e
                    Log.w(REST_TAG, "Fallback model $candidate hit HTTP 429")
                } catch (e: ModelNotFoundOrUnsupportedException) {
                    failed404Models.add(candidate.lowercase())
                } catch (e: TransientServerException) {
                    Log.w(REST_TAG, "Fallback model $candidate also busy (HTTP ${e.httpCode})")
                }
            }

            delay(SERVER_RETRY_DELAY_MS)
            return executeWithToolFallback(
                apiKey = cleanKey,
                modelName = normalizedModel,
                partsArray = partsArray,
                enableGoogleSearch = false,
                responseMimeType = responseMimeType,
                temperature = temperature,
                fastChatMode = fastChatMode
            )
        } catch (rateLimitErr: RateLimitException) {
            // If another saved key is active, rotate IMMEDIATELY to the fresh key on the exact same model!
            if (preferRotateOverModelFallbackOn429) {
                throw rateLimitErr
            }

            // Only if this is the last active key, also try alternate fast lite quotas before resting the key
            Log.w(REST_TAG, "HTTP 429 on $normalizedModel (last active key) — trying fallback models")
            onStatusUpdate?.invoke("SWITCHING SERVER...")
            lastRequestTimestampMs.set(System.currentTimeMillis())

            val candidateFallbacks = buildList {
                add(DEFAULT_DIRECT_GEMINI_MODEL)
                add(RATE_LIMIT_FALLBACK_MODEL)
                add(SECONDARY_LITE_MODEL)
                add(TERTIARY_LITE_MODEL)
                if (cachedModelsKeyHash == keyHash) addAll(cachedDiscoveredFlashModels)
            }.distinctBy { it.lowercase() }
                .filterNot {
                    it.equals(normalizedModel, ignoreCase = true) ||
                        isDeprecatedModel(it) ||
                        it.lowercase() in failed404Models
                }
                .take(4)

            for (candidate in candidateFallbacks) {
                try {
                    val res = executeSingleModelCall(
                        apiKey = cleanKey,
                        modelName = candidate,
                        partsArray = partsArray,
                        enableGoogleSearch = false,
                        responseMimeType = responseMimeType,
                        temperature = temperature,
                        fastChatMode = fastChatMode
                    )
                    rememberWorkingModel(candidate)
                    return res
                } catch (e: CancellationException) {
                    throw e
                } catch (e: KeyForbiddenException) {
                    throw e
                } catch (e: ModelNotFoundOrUnsupportedException) {
                    failed404Models.add(candidate.lowercase())
                } catch (e: TransientServerException) {
                    Log.w(REST_TAG, "Fallback model $candidate busy (HTTP ${e.httpCode})")
                } catch (e: RateLimitException) {
                    Log.w(REST_TAG, "Fallback model $candidate also hit HTTP 429")
                }
            }

            throw rateLimitErr
        } catch (notFoundErr: ModelNotFoundOrUnsupportedException) {
            failed404Models.add(normalizedModel.lowercase())
            onStatusUpdate?.invoke("SWITCHING SERVER...")

            val immediateFallbacks = listOf(
                DEFAULT_DIRECT_GEMINI_MODEL,
                RATE_LIMIT_FALLBACK_MODEL,
                SECONDARY_LITE_MODEL,
                TERTIARY_LITE_MODEL
            ).distinctBy { it.lowercase() }
                .filterNot {
                    it.equals(normalizedModel, ignoreCase = true) ||
                        isDeprecatedModel(it) ||
                        it.lowercase() in failed404Models
                }

            var lastErr: Exception = notFoundErr
            for (fb in immediateFallbacks) {
                try {
                    Log.w(REST_TAG, "Model $normalizedModel returned 404, switching immediately to $fb")
                    val res = executeWithToolFallback(
                        apiKey = cleanKey,
                        modelName = fb,
                        partsArray = partsArray,
                        enableGoogleSearch = enableGoogleSearch,
                        responseMimeType = responseMimeType,
                        temperature = temperature,
                        fastChatMode = fastChatMode
                    )
                    rememberWorkingModel(fb)
                    return res
                } catch (e: CancellationException) {
                    throw e
                } catch (e: KeyForbiddenException) {
                    throw e
                } catch (e: RateLimitException) {
                    if (preferRotateOverModelFallbackOn429) throw e
                    lastErr = e
                } catch (e: ModelNotFoundOrUnsupportedException) {
                    failed404Models.add(fb.lowercase())
                    lastErr = e
                } catch (e: TransientServerException) {
                    lastErr = e
                }
            }

            val discovered = discoverWorkingFlashModels(cleanKey)
                .filterNot { it.lowercase() in failed404Models }
                .take(3)
            for (fb in discovered) {
                try {
                    val res = executeWithToolFallback(
                        apiKey = cleanKey,
                        modelName = fb,
                        partsArray = partsArray,
                        enableGoogleSearch = enableGoogleSearch,
                        responseMimeType = responseMimeType,
                        temperature = temperature,
                        fastChatMode = fastChatMode
                    )
                    rememberWorkingModel(fb)
                    return res
                } catch (e: CancellationException) {
                    throw e
                } catch (e: KeyForbiddenException) {
                    throw e
                } catch (e: RateLimitException) {
                    if (preferRotateOverModelFallbackOn429) throw e
                    lastErr = e
                } catch (e: Exception) {
                    lastErr = e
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
        temperature: Float,
        fastChatMode: Boolean = false
    ): AiResult {
        return try {
            executeSingleModelCall(
                apiKey = apiKey,
                modelName = modelName,
                partsArray = partsArray,
                enableGoogleSearch = enableGoogleSearch,
                responseMimeType = responseMimeType,
                temperature = temperature,
                fastChatMode = fastChatMode
            )
        } catch (e: Exception) {
            if (fastChatMode && e.message?.contains("thinking", ignoreCase = true) == true) {
                return executeSingleModelCall(
                    apiKey = apiKey,
                    modelName = modelName,
                    partsArray = partsArray,
                    enableGoogleSearch = enableGoogleSearch,
                    responseMimeType = responseMimeType,
                    temperature = temperature,
                    fastChatMode = false
                )
            }
            if (enableGoogleSearch && e !is ModelNotFoundOrUnsupportedException && e !is TransientServerException && e !is RateLimitException && e !is KeyForbiddenException) {
                Log.w(REST_TAG, "Grounded request failed on $modelName (${e.message}) — retrying cleanly without google_search tool")
                executeSingleModelCall(
                    apiKey = apiKey,
                    modelName = modelName,
                    partsArray = partsArray,
                    enableGoogleSearch = false,
                    responseMimeType = responseMimeType,
                    temperature = temperature,
                    fastChatMode = fastChatMode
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
        fastChatMode: Boolean = false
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
                    val maxTok = when {
                        !responseMimeType.isNullOrBlank() -> 2048
                        fastChatMode -> 340
                        else -> 1024
                    }
                    put("maxOutputTokens", maxTok)
                    if (!responseMimeType.isNullOrBlank()) {
                        put("responseMimeType", responseMimeType)
                    }
                    // Disable hidden chain-of-thought thinking during fast chat so replies arrive
                    // immediately (~300-650ms) even on slow mobile data!
                    if (fastChatMode &&
                        (cleanModel.contains("2.5-flash", ignoreCase = true) ||
                            cleanModel.contains("3.", ignoreCase = true))
                    ) {
                        put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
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

        // Single transparent retry on flaky 2G/3G mobile socket drop so slow data never kills a voice reply
        val response = try {
            httpClient.newCall(request).execute()
        } catch (io: IOException) {
            Log.w(REST_TAG, "Transient network drop on $cleanModel (${io.message}) — retrying once immediately")
            Thread.sleep(240L)
            httpClient.newCall(request).execute()
        }
        response.use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val apiMessage = extractApiErrorMessage(raw)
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
                val isKeyInvalid = response.code == 401 || response.code == 403 ||
                    raw.contains("API_KEY_INVALID", ignoreCase = true) ||
                    apiMessage.contains("API_KEY_INVALID", ignoreCase = true) ||
                    apiMessage.contains("API key not valid", ignoreCase = true)
                if (isKeyInvalid) {
                    throw KeyForbiddenException(
                        httpCode = response.code,
                        message = "HTTP ${response.code}: $apiMessage"
                    )
                }
                throw IllegalStateException("Gemini REST error (HTTP ${response.code}): ${apiMessage.take(220)}")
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
    private class KeyForbiddenException(val httpCode: Int, message: String) : Exception(message)
    private class TransientServerException(val httpCode: Int, message: String) : Exception(message)
}
