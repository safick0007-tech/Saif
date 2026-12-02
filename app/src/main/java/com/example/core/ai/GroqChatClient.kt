package com.example.core.ai

import android.util.Log
import com.example.data.ChatMessageEntity
import com.example.data.MessageRole
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.atomic.AtomicInteger

private const val GROQ_TAG = "GroqChatClient"
private const val GROQ_CHAT_ENDPOINT = "https://api.groq.com/openai/v1/chat/completions"

/**
 * Ultra-fast Groq Chat client (`llama-3.3-70b-versatile`) with automatic multi-key rotation.
 *
 * Supports comma-separated (or newline-separated) Groq API keys saved in DataStore.
 * If one key hits HTTP 429 (rate limit), 401/403, or 5xx, it seamlessly rotates to the next key
 * while preserving the unified conversation history & memory prompt.
 */
class GroqChatClient(
    private val httpClient: OkHttpClient
) {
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
        var lastError: Exception? = null

        for (attempt in keys.indices) {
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

                httpClient.newCall(request).execute().use { response ->
                    val rawBody = response.body?.string().orEmpty()
                    if (!response.isSuccessful) {
                        val code = response.code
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

    private fun extractErrorMessage(raw: String): String {
        return try {
            val err = JSONObject(raw).optJSONObject("error")
            err?.optString("message", "")?.takeIf { it.isNotBlank() } ?: raw.take(180)
        } catch (_: Exception) {
            raw.take(180)
        }
    }
}
