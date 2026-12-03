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
private const val GROQ_TOTAL_DEADLINE_MS = 6_000L

/**
 * Ultra-fast Groq Chat client (`llama-3.3-70b-versatile`) with strict 6-second timeout
 * and automatic multi-key rotation.
 *
 * Supports comma-separated (or newline-separated) Groq API keys saved in DataStore.
 * If Groq stalls past 6 seconds, hits HTTP 429, or errors out, it aborts immediately
 * so the caller can seamlessly fall back to Gemini.
 */
class GroqChatClient(
    httpClient: OkHttpClient
) {
    private val groqHttpClient: OkHttpClient = httpClient.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .readTimeout(6, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .build()

    companion object {
        const val DEFAULT_GROQ_MODEL = "llama-3.3-70b-versatile"

        fun parseApiKeys(rawKeys: String): List<String> =
            rawKeys
                .split(',', '\n', ';')
                .map { it.trim().trim('"', '\'') }
                .filter { it.isNotBlank() }
                .distinct()
    }

    private val rotationCounter = AtomicInteger(0)

    suspend fun generateChatReply(
        rawApiKeys: String,
        systemPrompt: String,
        history: List<ChatMessageEntity>,
        userPrompt: String,
        temperature: Float = 0.65f,
        onStatusUpdate: ((String) -> Unit)? = null
    ): String = withContext(Dispatchers.IO) {
        val keys = parseApiKeys(rawApiKeys)
        require(keys.isNotEmpty()) { "No Groq API keys configured." }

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
            // Keep the exact same compact 6-turn unified history shared with Gemini
            recentTurns.forEach { msg ->
                val role = if (msg.role == MessageRole.USER.name) "user" else "assistant"
                put(
                    JSONObject()
                        .put("role", role)
                        .put("content", msg.content.take(360))
                )
            }
            put(
                JSONObject()
                    .put("role", "user")
                    .put("content", cleanPrompt)
            )
        }

        val payloadJson = JSONObject().apply {
            put("model", DEFAULT_GROQ_MODEL)
            put("messages", messagesArray)
            put("temperature", temperature.toDouble())
            put("max_tokens", 512)
        }.toString()

        val startIndex = (rotationCounter.get() and 0x7FFFFFFF) % keys.size
        val deadlineMs = System.currentTimeMillis() + GROQ_TOTAL_DEADLINE_MS
        var lastError: Exception? = null

        for (attempt in keys.indices) {
            val remainingMs = deadlineMs - System.currentTimeMillis()
            if (remainingMs <= 300L) {
                throw lastError ?: IllegalStateException("Groq request timed out after 6 seconds.")
            }

            val keyIndex = (startIndex + attempt) % keys.size
            val apiKey = keys[keyIndex]

            if (attempt > 0) {
                onStatusUpdate?.invoke("ROTATING GROQ KEY...")
            }

            try {
                val request = Request.Builder()
                    .url(GROQ_CHAT_ENDPOINT)
                    .addHeader("Authorization", "Bearer $apiKey")
                    .addHeader("Content-Type", "application/json")
                    .post(payloadJson.toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                val callClient = if (attempt == 0) {
                    groqHttpClient
                } else {
                    groqHttpClient.newBuilder()
                        .callTimeout(remainingMs, TimeUnit.MILLISECONDS)
                        .readTimeout(remainingMs, TimeUnit.MILLISECONDS)
                        .build()
                }

                val response = executeCancellable(callClient.newCall(request))
                response.use { resp ->
                    val rawBody = resp.body?.string().orEmpty()
                    if (!resp.isSuccessful) {
                        val code = resp.code
                        val apiMsg = extractErrorMessage(rawBody)
                        Log.w(GROQ_TAG, "Groq key #${keyIndex + 1} failed with HTTP $code: $apiMsg")
                        lastError = IllegalStateException("Groq HTTP $code: $apiMsg")

                        // Advance rotation index so subsequent requests prefer the next healthy key
                        rotationCounter.set((keyIndex + 1) % keys.size)
                        if (code == 429 || code == 401 || code == 403 || code in 500..504) {
                            return@use
                        }
                        throw lastError!!
                    }

                    val content = JSONObject(rawBody)
                        .optJSONArray("choices")
                        ?.optJSONObject(0)
                        ?.optJSONObject("message")
                        ?.optString("content", "")
                        ?.trim()
                        .orEmpty()

                    if (content.isBlank()) {
                        lastError = IllegalStateException("Groq returned an empty response.")
                        return@use
                    }

                    // Keep current healthy key active for fast consecutive turns
                    rotationCounter.set(keyIndex)
                    return@withContext content
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(GROQ_TAG, "Groq request error on key #${keyIndex + 1}: ${e.message}")
                lastError = e
                rotationCounter.set((keyIndex + 1) % keys.size)
            }
        }

        throw lastError ?: IllegalStateException("All configured Groq API keys failed.")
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
