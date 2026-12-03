package com.example.core.holocanvas

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Base64
import android.util.Log
import com.example.core.ai.DirectGeminiRestClient
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.ai.GroqChatClient
import com.example.data.AssistantSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.util.concurrent.TimeUnit

private const val HOLO_TAG = "HoloCanvasEngine"
private const val GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta/models"

/**
 * Powers Mark-LVII's Interactive Holographic Projection Screen ("Holo-Canvas"):
 * 1. Auto-detects Bengali & English visual, formula, storyboard, and voice-edit requests.
 * 2. Generates Animated Formula & Study Whiteboards in 1–2s via Groq `llama-3.1-8b-instant` (or Gemini fallback).
 * 3. Generates Hologram Images, 3D Statues, Blueprints & Motion Storyboard frames via Gemini Image Generation
 *    using the user's existing saved Direct Gemini API Key.
 */
class HoloCanvasEngine {

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .writeTimeout(20, TimeUnit.SECONDS)
            .build()
    }

    private val groqClient by lazy { GroqChatClient(httpClient) }
    private val geminiRestClient by lazy { DirectGeminiRestClient(httpClient) }

    companion object {
        private val IMAGE_GEN_MODELS = listOf(
            "gemini-2.5-flash-image",
            "gemini-2.0-flash-exp-image-generation",
            "gemini-2.5-flash-image-preview"
        )
        private const val IMAGEN_FALLBACK_MODEL = "imagen-3.0-generate-002"

        /**
         * Classifies whether a user's spoken or typed prompt should automatically open/update Holo-Canvas.
         */
        fun detectHoloIntent(
            rawPrompt: String,
            isCanvasOpen: Boolean,
            hasExistingVisual: Boolean
        ): HoloIntent? {
            val text = rawPrompt.trim()
            if (text.length < 3) return null
            val lower = text.lowercase()

            // 1. Follow-up visual edit when Holo-Canvas is ALREADY open with a generated image/storyboard
            if (isCanvasOpen && hasExistingVisual) {
                val editCues = listOf(
                    "পাশে", "যোগ কর", "বসিয়ে দাও", "বসিয়ে দাও", "দাও", "লাগিয়ে দাও", "লাগিয়ে দাও",
                    "বদলে দাও", "পরিবর্তন", "পেছনে", "ব্যাকগ্রাউন্ড", "আরেকটা", "রং কর", "রঙ কর",
                    "add ", "put ", "beside", "next to", "change ", "replace ", "make it ", "with a ",
                    "in the background", "turn it into", "edit "
                )
                val formulaExclusion = lower.contains("সূত্র") || lower.contains("formula") || lower.contains("equation")
                if (!formulaExclusion && editCues.any { lower.contains(it) }) {
                    return HoloIntent.EditCurrentProjection(text)
                }
            }

            // 2. Formula / Math / Study Whiteboard trigger (Bangla + English)
            val hasMathExpr = Regex("""[a-zA-Z]\s*\^\s*\d|\([a-zA-Z0-9\s+\-]+\)\s*\^|a²|b²|x²|√|π|sin\(|cos\(|tan\(|log\(""").containsMatchIn(text)
            val formulaKeywords = listOf(
                "সূত্র", "ফর্মুলা", "সমীকরণ", "উপপাদ্য", "অংক", "অঙ্ক", "বীজগণিত", "জ্যামিতি",
                "ত্রিকোণমিতি", "বোর্ডে দেখাও", "হোয়াইটবোর্ড", "হোয়াইটবোর্ড", "পড়াশোনা", "পড়াশোনা",
                "formula", "equation", "theorem", "whiteboard", "study board", "derive ",
                "proof of", "pythagoras", "quadratic", "algebra", "calculus", "trigonometry",
                "newton's law", "ohm's law", "e=mc", "a+b", "a^2", "b^2"
            )
            val showVerb = listOf(
                "দেখাও", "বোঝাও", "লিখে দেখাও", "বোর্ডে", "ব্যাখ্যা", "প্রজেক্ট",
                "show", "explain", "display", "write", "solve", "project", "teach"
            ).any { lower.contains(it) }

            if ((hasMathExpr && (showVerb || formulaKeywords.any { lower.contains(it) })) ||
                formulaKeywords.any { lower.contains(it) && (showVerb || text.length <= 65) }
            ) {
                return HoloIntent.FormulaBoard(text)
            }

            // 3. Visual Projection / Hologram / Statue / Moving Storyboard trigger
            val explicitVisualTrigger = listOf(
                "মূর্তি", "মুর্তি", "হলোগ্রাম", "হলোগ্রাফিক", "প্রজেক্ট কর", "প্রজেকশন",
                "ছবি দেখাও", "ছবি বানাও", "ছবি আঁক", "আঁকো", "আঁক ", "এঁকে দেখাও", "দৃশ্য দেখাও",
                "ব্লুপ্রিন্ট", "মডেল দেখাও", "৩ডি", "3d ",
                "hologram", "holographic", "holo-canvas", "holo canvas", "project a ", "project an ",
                "statue", "sculpture", "blueprint", "generate image", "generate a ", "create an image",
                "draw ", "show me a ", "show me an ", "show a ", "show an ", "visualize ", "render ",
                "storyboard", "animation of"
            ).any { lower.contains(it) }

            // Also match descriptive Bengali scene phrases ending in "দেখাও" (e.g., "একটা বাঘ ... দেখাও")
            // OR vivid action scenes (e.g., "একটা বাঘ জঙ্গলের দিকে ছুটছে আর নদীতে জল খাচ্ছে")
            val motionActionCues = listOf(
                "ছুটছে", "দৌড়াচ্ছে", "দৌড়াচ্ছে", "জল খাচ্ছে", "পানি খাচ্ছে", "খাচ্ছে",
                "উড়ছে", "উড়ছে", "হাঁটছে", "সাঁতার কাটছে", "লাফাচ্ছে", "যুদ্ধ করছে", "হাঁকছে",
                "running", "chasing", "drinking", "flying", "swimming", "walking", "jumping",
                "fighting", "hunting", "dancing", "riding", "moving", "flowing", "sprinting",
                "storyboard", "story of", "scene where"
            )
            val hasMotionCue = motionActionCues.any { lower.contains(it) }

            val bengaliShowObject = (lower.contains("দেখাও") || lower.contains("বানিয়ে দাও") || lower.contains("বানিয়ে দাও")) &&
                !listOf("সময়", "সময়", "তারিখ", "ব্যাটারি", "আবহাওয়া", "আবহাওয়া", "খবর", "নিউজ", "অ্যাপ", "রিমাইন্ডার", "নোটিফিকেশন", "মেসেজ")
                    .any { lower.contains(it) } &&
                (lower.contains("একটা") || lower.contains("একটি") || lower.contains("বাঘ") || lower.contains("সিংহ") ||
                    lower.contains("ড্রাগন") || lower.contains("পাহাড়") || lower.contains("পাহাড়") ||
                    lower.contains("গাড়ি") || lower.contains("গাড়ি") || lower.contains("রোবট") ||
                    lower.contains("মহাকাশ") || lower.contains("গ্রহ") || lower.contains("মানুষ") ||
                    lower.contains("মন্দির") || lower.contains("তাজমহল") || lower.contains("ফুল") ||
                    lower.contains("পাখি") || lower.contains("ঘোড়া") || lower.contains("ঘোড়া") ||
                    lower.contains("রকেট") || lower.contains("জাহাজ") || lower.contains("জঙ্গল") ||
                    lower.contains("নদী") || lower.contains("আয়রন ম্যান") || lower.contains("আয়রন ম্যান"))

            val vividBengaliStory = hasMotionCue && (
                lower.contains("একটা") || lower.contains("একটি") || lower.contains("আর ") ||
                    lower.contains("এবং") || lower.contains("দিকে") || lower.contains("নদীতে") ||
                    lower.contains("জঙ্গল") || lower.contains("আকাশে")
                )

            if (!explicitVisualTrigger && !bengaliShowObject && !vividBengaliStory) {
                return null
            }

            val preferredStyle = when {
                lower.contains("মূর্তি") || lower.contains("মুর্তি") || lower.contains("statue") || lower.contains("sculpture") ->
                    HoloStyle.STATUE_3D
                lower.contains("blueprint") || lower.contains("ব্লুপ্রিন্ট") || lower.contains("schematic") ->
                    HoloStyle.BLUEPRINT
                lower.contains("4k") || lower.contains("realistic") || lower.contains("বাস্তব") ->
                    HoloStyle.REALISTIC_4K
                else -> null
            }

            return if (hasMotionCue) {
                HoloIntent.MotionStoryboard(text, preferredStyle)
            } else {
                HoloIntent.SingleProjection(text, preferredStyle)
            }
        }
    }

    /**
     * Generates an animated glowing Formula & Study Whiteboard in 1–2s using Groq `llama-3.1-8b-instant`
     * (with instant Gemini fallback). Always produces crisp step-by-step display lines + natural Bengali explanation.
     */
    suspend fun generateFormulaBoard(
        userPrompt: String,
        settings: AssistantSettings
    ): HoloFormulaBoard = withContext(Dispatchers.IO) {
        val systemPrompt = """
            You are Mark-LVII (JARVIS) Holographic Study Whiteboard Engine.
            Return ONLY valid JSON (no markdown fences, no commentary) with this exact schema:
            {
              "title": "Short crisp title (e.g. a² + b² এর সূত্র)",
              "subtitle": "Topic category (e.g. বীজগণিত • Algebraic Identity)",
              "lines": [
                "Main Formula: a² + b² = (a + b)² − 2ab",
                "Alternate Form: a² + b² = (a − b)² + 2ab",
                "Derivation: (a + b)² = a² + 2ab + b²  ⇒  a² + b² = (a + b)² − 2ab",
                "Example: a = 3, b = 4 ⇒ 3² + 4² = 9 + 16 = 25"
              ],
              "explanation_bn": "Warm, clear 2–3 sentence explanation in natural Bengali (বাংলা) addressing the user respectfully as 'স্যার' so JARVIS can read it aloud while the whiteboard animates."
            }
            Rules:
            - Include 4 to 6 clean, visually clear lines using proper Unicode math symbols (², ³, √, ×, ÷, ±, ⇒, π, θ).
            - Keep each line concise so it looks sharp on a futuristic holographic whiteboard.
            - explanation_bn MUST be warm, easy-to-understand Bengali (বাংলা) without raw markdown symbols.
        """.trimIndent()

        val groqKeys = settings.groqApiKeys.trim()
        val directGeminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(settings.geminiApiKey.trim())

        var rawJson: String? = null
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            rawJson = runCatching {
                withTimeout(5_500L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        userPrompt = userPrompt,
                        temperature = 0.25f
                    )
                }
            }.getOrNull()
        }

        if (rawJson.isNullOrBlank() && directGeminiKey.isNotBlank()) {
            rawJson = runCatching {
                withTimeout(15_000L) {
                    geminiRestClient.generateContent(
                        apiKey = directGeminiKey,
                        model = "gemini-2.5-flash-lite",
                        prompt = "$systemPrompt\n\nUser request: $userPrompt",
                        responseMimeType = "application/json",
                        temperature = 0.25f,
                        skipDebounce = true
                    ).text
                }
            }.getOrNull()
        }

        if (!rawJson.isNullOrBlank()) {
            parseFormulaBoardJson(rawJson, userPrompt)?.let { return@withContext it }
        }

        // Instant mathematical fallback if network/keys are temporarily unavailable
        buildLocalFormulaFallback(userPrompt)
    }

    /**
     * Breaks a moving scene / story request (e.g. "একটা বাঘ জঙ্গলের দিকে ছুটছে আর নদীতে জল খাচ্ছে")
     * into 3 sequential English visual prompts + Bengali frame captions in ~1s.
     */
    suspend fun planStoryboardScenes(
        userPrompt: String,
        settings: AssistantSettings
    ): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val systemPrompt = """
            You are a cinematic holographic storyboard director.
            Break the user's moving action/story description into EXACTLY 3 sequential visual storyboard frames.
            Return ONLY a valid JSON object:
            {
              "frames": [
                { "prompt_en": "Detailed vivid English visual description of frame 1", "caption_bn": "সংক্ষিপ্ত বাংলা ক্যাপশন (৫-৮ শব্দ)" },
                { "prompt_en": "Detailed vivid English visual description of frame 2", "caption_bn": "সংক্ষিপ্ত বাংলা ক্যাপশন (৫-৮ শব্দ)" },
                { "prompt_en": "Detailed vivid English visual description of frame 3", "caption_bn": "সংক্ষিপ্ত বাংলা ক্যাপশন (৫-৮ শব্দ)" }
              ]
            }
            Keep the exact same subject, environment, and visual continuity across all 3 frames.
        """.trimIndent()

        val groqKeys = settings.groqApiKeys.trim()
        val directGeminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(settings.geminiApiKey.trim())

        var rawJson: String? = null
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            rawJson = runCatching {
                withTimeout(5_000L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        userPrompt = userPrompt,
                        temperature = 0.45f
                    )
                }
            }.getOrNull()
        }

        if (rawJson.isNullOrBlank() && directGeminiKey.isNotBlank()) {
            rawJson = runCatching {
                withTimeout(12_000L) {
                    geminiRestClient.generateContent(
                        apiKey = directGeminiKey,
                        model = "gemini-2.5-flash-lite",
                        prompt = "$systemPrompt\n\nScene request: $userPrompt",
                        responseMimeType = "application/json",
                        temperature = 0.45f,
                        skipDebounce = true
                    ).text
                }
            }.getOrNull()
        }

        if (!rawJson.isNullOrBlank()) {
            val parsed = parseStoryboardPlan(rawJson)
            if (parsed.size >= 2) return@withContext parsed.take(3)
        }

        // Clean 3-beat fallback translated directly via prompt context
        listOf(
            "Opening wide cinematic shot of: $userPrompt" to "দৃশ্য ১ • সূচনা",
            "Mid-action dynamic tracking shot of: $userPrompt" to "দৃশ্য ২ • চলমান মুহূর্ত",
            "Peaceful closing shot completing the action of: $userPrompt" to "দৃশ্য ৩ • সমাপ্তি"
        )
    }

    /**
     * Translates/refines a user prompt (often in Bengali) into a crisp English image prompt in ~1s
     * so Gemini Image Generation produces razor-sharp results for any Bengali voice request.
     */
    suspend fun translateVisualPromptToEnglish(
        rawPrompt: String,
        editInstruction: String? = null,
        settings: AssistantSettings
    ): String = withContext(Dispatchers.IO) {
        val hasNonAscii = rawPrompt.any { it.code > 127 } || (editInstruction?.any { it.code > 127 } == true)
        if (!hasNonAscii && editInstruction.isNullOrBlank()) {
            return@withContext rawPrompt.trim()
        }

        val combined = if (!editInstruction.isNullOrBlank()) {
            "Original scene: $rawPrompt\nUser edit to apply: $editInstruction\nWrite ONE crisp, vivid English image prompt that combines the original scene with the requested edit."
        } else {
            "Convert this visual request into ONE crisp, vivid English image generation prompt (subject, pose, details, lighting). Return ONLY the English prompt sentence:\n$rawPrompt"
        }

        val groqKeys = settings.groqApiKeys.trim()
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            val fast = runCatching {
                withTimeout(4_000L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = "You translate Bengali/English visual requests into a single concise, vivid English image-generation prompt. Output ONLY the English prompt text.",
                        history = emptyList(),
                        userPrompt = combined,
                        temperature = 0.35f
                    )
                }
            }.getOrNull()?.trim()
            if (!fast.isNullOrBlank()) return@withContext fast
        }

        val directKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(settings.geminiApiKey.trim())
        if (directKey.isNotBlank()) {
            val gem = runCatching {
                withTimeout(8_000L) {
                    geminiRestClient.generateContent(
                        apiKey = directKey,
                        model = "gemini-2.5-flash-lite",
                        prompt = combined,
                        temperature = 0.35f,
                        skipDebounce = true
                    ).text.trim()
                }
            }.getOrNull()
            if (!gem.isNullOrBlank()) return@withContext gem
        }

        return@withContext if (!editInstruction.isNullOrBlank()) "$rawPrompt, $editInstruction" else rawPrompt
    }

    /**
     * Generates or edits a holographic image using the user's saved Direct Gemini API Key.
     * Walks Gemini native image generation models first, then falls back to Imagen 3 predict endpoint.
     */
    suspend fun generateHologramBitmap(
        apiKey: String,
        englishScenePrompt: String,
        style: HoloStyle,
        referenceBitmapForEdit: Bitmap? = null,
        editInstructionEn: String? = null
    ): Bitmap = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.replace("\\s+".toRegex(), "")
        require(cleanKey.isNotBlank()) {
            "Add your Direct Gemini API Key in Control tab to generate Holo-Canvas images."
        }

        val styledPrompt = if (referenceBitmapForEdit != null && !editInstructionEn.isNullOrBlank()) {
            "Edit this holographic projection image: $editInstructionEn. Keep the main subject consistent and render in this style: ${style.promptDirective}."
        } else {
            "$englishScenePrompt. Visual style: ${style.promptDirective}. No watermark, no text clutter, centered composition."
        }

        var lastError: String? = null

        // 1. Try Gemini native multimodal Image Generation models (`generateContent` with IMAGE modality)
        for (modelName in IMAGE_GEN_MODELS) {
            try {
                val bmp = callGeminiGenerateImageModel(
                    apiKey = cleanKey,
                    modelName = modelName,
                    prompt = styledPrompt,
                    referenceBitmap = referenceBitmapForEdit
                )
                if (bmp != null) return@withContext bmp
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                lastError = e.localizedMessage ?: "Image generation failed on $modelName"
                Log.w(HOLO_TAG, "Gemini image model $modelName failed: $lastError")
            }
        }

        // 2. Fallback to Imagen 3 REST `:predict` endpoint using the same Gemini API key
        try {
            val bmp = callImagenPredictFallback(
                apiKey = cleanKey,
                prompt = styledPrompt
            )
            if (bmp != null) return@withContext bmp
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            lastError = e.localizedMessage ?: lastError
            Log.w(HOLO_TAG, "Imagen fallback failed: ${e.message}")
        }

        throw IllegalStateException(
            lastError ?: "Gemini Image Generation could not create the hologram right now. Check your Gemini API key quota."
        )
    }

    private fun callGeminiGenerateImageModel(
        apiKey: String,
        modelName: String,
        prompt: String,
        referenceBitmap: Bitmap?
    ): Bitmap? {
        val parts = JSONArray().apply {
            put(JSONObject().put("text", prompt))
            if (referenceBitmap != null) {
                val jpeg = compressBitmapToJpeg(referenceBitmap)
                val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
                put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", "image/jpeg")
                            .put("data", b64)
                    )
                )
            }
        }

        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", parts)
                )
            )
            put(
                "generationConfig",
                JSONObject().put(
                    "responseModalities",
                    JSONArray().put("TEXT").put("IMAGE")
                )
            )
        }.toString()

        val req = Request.Builder()
            .url("$GEMINI_API_BASE/$modelName:generateContent?key=$apiKey")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                val msg = extractError(raw)
                throw IllegalStateException("Gemini Image HTTP ${resp.code}: $msg")
            }

            val root = JSONObject(raw)
            val candidates = root.optJSONArray("candidates") ?: return null
            for (c in 0 until candidates.length()) {
                val partsArr = candidates.optJSONObject(c)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts") ?: continue
                for (p in 0 until partsArr.length()) {
                    val partObj = partsArr.optJSONObject(p) ?: continue
                    val inlineObj = partObj.optJSONObject("inlineData") ?: partObj.optJSONObject("inline_data") ?: continue
                    val b64 = inlineObj.optString("data", "")
                    if (b64.isNotBlank()) {
                        val bytes = Base64.decode(b64, Base64.DEFAULT)
                        val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                        if (decoded != null) return decoded
                    }
                }
            }
            return null
        }
    }

    private fun callImagenPredictFallback(
        apiKey: String,
        prompt: String
    ): Bitmap? {
        val payload = JSONObject().apply {
            put("instances", JSONArray().put(JSONObject().put("prompt", prompt)))
            put(
                "parameters",
                JSONObject()
                    .put("sampleCount", 1)
                    .put("aspectRatio", "1:1")
            )
        }.toString()

        val req = Request.Builder()
            .url("$GEMINI_API_BASE/$IMAGEN_FALLBACK_MODEL:predict?key=$apiKey")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("Imagen HTTP ${resp.code}: ${extractError(raw)}")
            }
            val preds = JSONObject(raw).optJSONArray("predictions") ?: return null
            val b64 = preds.optJSONObject(0)?.optString("bytesBase64Encoded", "").orEmpty()
            if (b64.isBlank()) return null
            val bytes = Base64.decode(b64, Base64.DEFAULT)
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
        }
    }

    private fun compressBitmapToJpeg(bitmap: Bitmap): ByteArray {
        val maxSide = 768
        val scaled = if (bitmap.width > maxSide || bitmap.height > maxSide) {
            val ratio = maxSide.toFloat() / maxOf(bitmap.width, bitmap.height).toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else bitmap
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 85, out)
        return out.toByteArray()
    }

    private fun parseFormulaBoardJson(raw: String, fallbackPrompt: String): HoloFormulaBoard? {
        return try {
            val cleaned = raw.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val obj = JSONObject(cleaned.substring(start, end + 1))
            val title = obj.optString("title", "").trim().ifBlank { fallbackPrompt.take(40) }
            val subtitle = obj.optString("subtitle", "").trim().ifBlank { "HOLOGRAPHIC STUDY BOARD" }
            val linesArr = obj.optJSONArray("lines")
            val lines = mutableListOf<String>()
            if (linesArr != null) {
                for (i in 0 until linesArr.length()) {
                    val l = linesArr.optString(i, "").trim()
                    if (l.isNotBlank()) lines.add(l)
                }
            }
            if (lines.isEmpty()) return null
            val explanation = obj.optString("explanation_bn", "").trim()
                .ifBlank { obj.optString("explanation", "").trim() }
                .ifBlank { "স্যার, হলোগ্রাফিক বোর্ডে সূত্রটি ধাপে ধাপে দেখানো হয়েছে।" }
            HoloFormulaBoard(
                title = title,
                subtitle = subtitle,
                lines = lines,
                explanationSpoken = explanation
            )
        } catch (e: Exception) {
            Log.w(HOLO_TAG, "Failed to parse formula board JSON: ${e.message}")
            null
        }
    }

    private fun parseStoryboardPlan(raw: String): List<Pair<String, String>> {
        return try {
            val cleaned = raw.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return emptyList()
            val arr = JSONObject(cleaned.substring(start, end + 1)).optJSONArray("frames") ?: return emptyList()
            val result = mutableListOf<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val en = item.optString("prompt_en", "").trim()
                val bn = item.optString("caption_bn", "").trim().ifBlank { "দৃশ্য ${i + 1}" }
                if (en.isNotBlank()) result.add(en to bn)
            }
            result
        } catch (e: Exception) {
            Log.w(HOLO_TAG, "Failed to parse storyboard plan: ${e.message}")
            emptyList()
        }
    }

    private fun buildLocalFormulaFallback(prompt: String): HoloFormulaBoard {
        val lower = prompt.lowercase()
        return if (lower.contains("a^2") || lower.contains("a²") || lower.contains("b^2") || lower.contains("b²")) {
            HoloFormulaBoard(
                title = "a² + b² এর বীজগাণিতিক সূত্র",
                subtitle = "বীজগণিত • Algebraic Identity",
                lines = listOf(
                    "১) a² + b² = (a + b)² − 2ab",
                    "২) a² + b² = (a − b)² + 2ab",
                    "৩) a² + b² = ½ [ (a + b)² + (a − b)² ]",
                    "প্রমাণ: (a + b)² = a² + 2ab + b²  ⇒  a² + b² = (a + b)² − 2ab",
                    "উদাহরণ: a = 3, b = 4 ⇒ 3² + 4² = 9 + 16 = 25"
                ),
                explanationSpoken = "স্যার, এ স্কয়ার প্লাস বি স্কয়ার এর প্রধান দুটি সূত্র হলো এ প্লাস বি হোল স্কয়ার মাইনাস টু এ বি, এবং এ মাইনাস বি হোল স্কয়ার প্লাস টু এ বি। যেমন এ সমান তিন এবং বি সমান চার হলে ফলাফল হয় পঁচিশ।"
            )
        } else {
            HoloFormulaBoard(
                title = prompt.take(44),
                subtitle = "HOLO-CANVAS STUDY BOARD",
                lines = listOf(
                    "Topic: $prompt",
                    "Step 1: Identify given variables and constants",
                    "Step 2: Apply core mathematical / scientific relation",
                    "Step 3: Substitute known values and simplify cleanly"
                ),
                explanationSpoken = "স্যার, আপনার অনুরোধটি হলোগ্রাফিক স্টাডি বোর্ডে সাজানো হয়েছে। আরও বিস্তারিত জানতে আপনার Gemini বা Groq API Key সংযুক্ত রাখুন।"
            )
        }
    }

    private fun extractError(raw: String): String {
        return try {
            JSONObject(raw).optJSONObject("error")?.optString("message", "")?.takeIf { it.isNotBlank() }
                ?: raw.take(180)
        } catch (_: Exception) {
            raw.take(180)
        }
    }
}
