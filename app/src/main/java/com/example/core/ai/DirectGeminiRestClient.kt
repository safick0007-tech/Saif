package com.example.core.ai

import android.graphics.Bitmap
import android.util.Base64
import android.util.Log
import com.example.data.GroundingCitation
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

private const val REST_TAG = "DirectGeminiRest"
private const val GEMINI_REST_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
private const val DEFAULT_DIRECT_GEMINI_MODEL = "gemini-3.8-flash"
private val FALLBACK_DIRECT_MODELS = listOf("gemini-3.8-flash")

/**
 * Standalone Direct Gemini REST API client (generativelanguage.googleapis.com).
 *
 * Has ZERO dependency on FirebaseApp or google-services.json so Mark-LVII works reliably
 * in standalone APK builds (GitHub/Codemagic) with text, vision, Google Search grounding,
 * and structured JSON responses.
 */
class DirectGeminiRestClient(
    private val httpClient: OkHttpClient
) {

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

        val normalizedInput = model.trim()
            .removePrefix("models/")
            .let { raw ->
                when {
                    raw.isBlank() -> DEFAULT_DIRECT_GEMINI_MODEL
                    raw.equals("gemini-2.0-flash", ignoreCase = true) -> DEFAULT_DIRECT_GEMINI_MODEL
                    else -> raw
                }
            }

        val candidateModels = buildList {
            add(normalizedInput)
            FALLBACK_DIRECT_MODELS.forEach { fb ->
                if (!fb.equals(normalizedInput, ignoreCase = true)) add(fb)
            }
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

        var lastError: Exception? = null
        for ((idx, targetModel) in candidateModels.withIndex()) {
            try {
                return@withContext executeSingleModelCall(
                    apiKey = cleanKey,
                    modelName = targetModel,
                    partsArray = partsArray,
                    enableGoogleSearch = enableGoogleSearch,
                    responseMimeType = responseMimeType,
                    temperature = temperature
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: ModelNotFoundOrUnsupportedException) {
                lastError = e
                Log.w(REST_TAG, "Model $targetModel unavailable (${e.message}), trying fallback...")
                if (idx == candidateModels.lastIndex) throw e
            } catch (e: Exception) {
                // If Google Search tool caused a 400 on a model/account, retry once without tool
                if (enableGoogleSearch && e.message?.contains("google_search", ignoreCase = true) == true) {
                    return@withContext executeSingleModelCall(
                        apiKey = cleanKey,
                        modelName = targetModel,
                        partsArray = partsArray,
                        enableGoogleSearch = false,
                        responseMimeType = responseMimeType,
                        temperature = temperature
                    )
                }
                throw e
            }
        }
        throw lastError ?: IllegalStateException("Gemini Direct REST request failed.")
    }

    private fun executeSingleModelCall(
        apiKey: String,
        modelName: String,
        partsArray: JSONArray,
        enableGoogleSearch: Boolean,
        responseMimeType: String?,
        temperature: Float
    ): AiResult {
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

        val url = "$GEMINI_REST_BASE/$modelName:generateContent?key=$apiKey"
        val request = Request.Builder()
            .url(url)
            .addHeader("Content-Type", "application/json")
            .post(body.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(request).execute().use { response ->
            val raw = response.body?.string().orEmpty()
            if (!response.isSuccessful) {
                val apiMessage = extractApiErrorMessage(raw)
                if (response.code == 404 || apiMessage.contains("not found", ignoreCase = true) ||
                    apiMessage.contains("not supported", ignoreCase = true)
                ) {
                    throw ModelNotFoundOrUnsupportedException("HTTP ${response.code}: $apiMessage")
                }
                val friendlyMsg = when (response.code) {
                    400, 401, 403 -> "Invalid or unauthorized Gemini API key. Check your key in Control → LLM Brain. ($apiMessage)"
                    429 -> "Gemini API rate limit reached. Please wait a few seconds and retry."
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
}
