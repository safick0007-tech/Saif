package com.example.core.ai

import android.util.Log
import com.example.data.ChatMessageEntity
import com.example.data.MessageRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.Callback
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

private const val GROQ_TAG = "GroqChatClient"
private const val GROQ_CHAT_ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"
private const val GROQ_MODELS_ENDPOINT = "https://api.groq.com/openai/v1/models"
private const val GROQ_HTTP_TIMEOUT_SECONDS = 30L

/**
 * Resilient Groq Chat client with:
 * - Ordered model fallback list (`llama-3.3-70b-versatile`, `llama-3.1-8b-instant`, `gemma2-9b-it`)
 * - Automatic `GET /openai/v1/models` live model discovery & caching when a model returns 404/400
 * - 30-second connect/read/write timeouts for reliable delivery on slow mobile networks
 * - Automatic multi-key rotation on 401/403/429/5xx
 */
class GroqChatClient(
    httpClient: OkHttpClient
) {
    private val groqHttpClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(GROQ_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .readTimeout(GROQ_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .writeTimeout(GROQ_HTTP_TIMEOUT_SECONDS, TimeUnit.SECONDS)
        .build()

    companion object {
        val FALLBACK_GROQ_MODELS = listOf(
            "llama-3.3-70b-versatile",
            "llama-3.1-8b-instant",
            "gemma2-9b-it"
        )
        const val DEFAULT_GROQ_MODEL = "llama-3.3-70b-versatile"

        fun parseApiKeys(rawKeys: String): List<String> =
            rawKeys
                .split(',', '\n', ';')
                .map { it.trim().trim('"', '\'') }
                .filter { it.isNotBlank() }
                .distinct()
    }

    private val rotationCounter = AtomicInteger(0)
    private val invalidKeysSessionCache = java.util.Collections.synchronizedSet(mutableSetOf<String>())
    private val unavailableModelsCache = java.util.Collections.synchronizedSet(mutableSetOf<String>())

    @Volatile
    private var cachedWorkingModel: String? = null

    suspend fun generateChatReply(
        rawApiKeys: String,
        systemPrompt: String,
        history: List<ChatMessageEntity>,
        userPrompt: String,
        temperature: Float = 0.65f,
        maxTokens: Int = 512,
        onStatusUpdate: ((String) -> Unit)? = null
    ): String = withContext(Dispatchers.IO) {
        val allKeys = parseApiKeys(rawApiKeys)
        val keys = allKeys.filterNot { it in invalidKeysSessionCache }.ifEmpty { allKeys }
        require(keys.isNotEmpty()) { "No valid Groq API keys available." }

        val cleanPrompt = userPrompt.trim()
        val recentTurns = history
            .filter { it.content.isNotBlank() }
            .takeLast(6)
            .let { list ->
                val last = list.lastOrNull()
                if (last != null &&
                    last.role == MessageRole.USER.name &&
                    last.content.trim().equals(cleanPrompt, ignoreCase = true)
                ) {
                    list.dropLast(1)
                } else {
                    list
                }
            }

        val messagesArray = JSONArray().apply {
            put(
                JSONObject()
                    .put("role", "system")
                    .put("content", systemPrompt)
            )
            recentTurns.forEach { msg ->
                val role = if (msg.role == MessageRole.USER.name) "user" else "assistant"
                put(
                    JSONObject()
                        .put("role", role)
                        .put("content", msg.content.take(280))
                )
            }
            put(
                JSONObject()
                    .put("role", "user")
                    .put("content", cleanPrompt)
            )
        }

        val startIndex = (rotationCounter.get() and 0x7FFFFFFF) % keys.size
        var lastError: Exception? = null

        for (attempt in keys.indices) {
            val keyIndex = (startIndex + attempt) % keys.size
            val apiKey = keys[keyIndex]

            if (attempt > 0) {
                onStatusUpdate?.invoke("ROTATING GROQ KEY...")
            }

            // Build ordered model list: cached confirmed model first, then standard fallback list
            val modelsToTry = buildList {
                cachedWorkingModel?.takeIf { it.isNotBlank() && it !in unavailableModelsCache }?.let { add(it) }
                FALLBACK_GROQ_MODELS.forEach { m ->
                    if (m !in unavailableModelsCache && m !in this) add(m)
                }
            }.toMutableList()

            if (modelsToTry.isEmpty()) {
                modelsToTry.addAll(FALLBACK_GROQ_MODELS)
            }

            var discoveredFreshModels = false
            var modelIdx = 0
            var rotateToNextKey = false

            while (modelIdx < modelsToTry.size) {
                val modelId = modelsToTry[modelIdx]
                modelIdx++

                try {
                    val payloadJson = JSONObject().apply {
                        put("model", modelId)
                        put("messages", messagesArray)
                        put("temperature", temperature.toDouble())
                        put("max_tokens", maxTokens.coerceIn(128, 2048))
                    }.toString()

                    val request = Request.Builder()
                        .url(GROQ_CHAT_ENDPOINT)
                        .addHeader("Authorization", "Bearer $apiKey")
                        .addHeader("Content-Type", "application/json")
                        .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                        .build()

                    val response = executeCancellable(groqHttpClient.newCall(request))
                    val result = response.use { resp ->
                        val rawBody = resp.body?.string().orEmpty()
                        if (!resp.isSuccessful) {
                            val code = resp.code
                            val apiMsg = extractErrorMessage(rawBody)
                            Log.w(GROQ_TAG, "Groq key #${keyIndex + 1} model=$modelId failed HTTP $code: $apiMsg")
                            lastError = IllegalStateException("Groq HTTP $code: $apiMsg")

                            when {
                                code == 404 || code == 400 -> {
                                    // Model unavailable or deprecated — cache as unavailable and query /models if not yet done
                                    unavailableModelsCache.add(modelId)
                                    if (cachedWorkingModel == modelId) {
                                        cachedWorkingModel = null
                                    }
                                    if (!discoveredFreshModels) {
                                        discoveredFreshModels = true
                                        onStatusUpdate?.invoke("DISCOVERING ACTIVE GROQ MODEL...")
                                        val discovered = discoverActiveGroqChatModels(apiKey)
                                        for (cand in discovered) {
                                            if (cand !in unavailableModelsCache && cand !in modelsToTry) {
                                                modelsToTry.add(modelIdx, cand)
                                                break
                                            }
                                        }
                                    }
                                    null // try next model in queue
                                }
                                code == 401 || code == 403 -> {
                                    invalidKeysSessionCache.add(apiKey)
                                    rotationCounter.set((keyIndex + 1) % keys.size)
                                    rotateToNextKey = true
                                    null
                                }
                                code == 429 || code in 500..504 -> {
                                    rotationCounter.set((keyIndex + 1) % keys.size)
                                    rotateToNextKey = true
                                    null
                                }
                                else -> {
                                    rotationCounter.set((keyIndex + 1) % keys.size)
                                    rotateToNextKey = true
                                    null
                                }
                            }
                        } else {
                            val content = JSONObject(rawBody)
                                .optJSONArray("choices")
                                ?.optJSONObject(0)
                                ?.optJSONObject("message")
                                ?.optString("content", "")
                                ?.trim()
                                .orEmpty()

                            if (content.isBlank()) {
                                lastError = IllegalStateException("Groq returned an empty response.")
                                null
                            } else {
                                cachedWorkingModel = modelId
                                rotationCounter.set(keyIndex)
                                content
                            }
                        }
                    }

                    if (result != null) {
                        return@withContext result
                    }
                    if (rotateToNextKey) {
                        break
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Log.w(GROQ_TAG, "Groq request error on key #${keyIndex + 1} model=$modelId: ${e.message}")
                    lastError = e
                    rotationCounter.set((keyIndex + 1) % keys.size)
                    break
                }
            }
        }

        throw lastError ?: IllegalStateException("All configured Groq API keys failed.")
    }

    /**
     * Queries `GET https://api.groq.com/openai/v1/models` and returns active `llama`/`qwen`/`gemma`
     * chat models (explicitly excluding `whisper` audio and `guard` safety classifier models).
     */
    private suspend fun discoverActiveGroqChatModels(apiKey: String): List<String> {
        return try {
            val req = Request.Builder()
                .url(GROQ_MODELS_ENDPOINT)
                .addHeader("Authorization", "Bearer $apiKey")
                .get()
                .build()

            executeCancellable(groqHttpClient.newCall(req)).use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(GROQ_TAG, "Groq /models lookup returned HTTP ${resp.code}")
                    return emptyList()
                }
                val raw = resp.body?.string().orEmpty()
                val dataArr = JSONObject(raw).optJSONArray("data") ?: return emptyList()
                val candidates = mutableListOf<String>()
                for (i in 0 until dataArr.length()) {
                    val obj = dataArr.optJSONObject(i) ?: continue
                    val id = obj.optString("id", "").trim()
                    if (id.isBlank()) continue
                    if (obj.has("active") && !obj.optBoolean("active", true)) continue
                    val lower = id.lowercase()
                    if (lower.contains("whisper") || lower.contains("guard") ||
                        lower.contains("tts") || lower.contains("embed") ||
                        lower.contains("vision") || lower.contains("playai")
                    ) {
                        continue
                    }
                    if (lower.contains("llama") || lower.contains("qwen") || lower.contains("gemma")) {
                        candidates.add(id)
                    }
                }
                val prioritized = candidates.sortedWith(
                    compareByDescending<String> { it.contains("llama-3.3", ignoreCase = true) }
                        .thenByDescending { it.contains("instant", ignoreCase = true) }
                        .thenByDescending { it.contains("llama", ignoreCase = true) }
                        .thenByDescending { it.contains("qwen", ignoreCase = true) }
                        .thenByDescending { it.contains("gemma", ignoreCase = true) }
                )
                prioritized.firstOrNull()?.let { best ->
                    Log.i(GROQ_TAG, "Auto-discovered active Groq chat model: $best")
                    cachedWorkingModel = best
                }
                prioritized
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(GROQ_TAG, "Groq /models auto-discovery failed: ${e.message}")
            emptyList()
        }
    }

    private suspend fun executeCancellable(call: Call): Response =
        suspendCancellableCoroutine { cont ->
            cont.invokeOnCancellation {
                runCatching { call.cancel() }
            }
            call.enqueue(object : Callback {
                override fun onFailure(call: Call, e: IOException) {
                    if (cont.isActive) {
                        cont.resumeWithException(e)
                    }
                }

                override fun onResponse(call: Call, response: Response) {
                    if (cont.isActive) {
                        cont.resume(response)
                    } else {
                        runCatching { response.close() }
                    }
                }
            })
        }

    private fun extractErrorMessage(raw: String): String {
        return try {
            val err = JSONObject(raw).optJSONObject("error")
            err?.optString("message", "")?.takeIf { it.isNotBlank() } ?: raw.take(180)
        } catch (_: Exception) {
            raw.take(180)
        }
    }
}
