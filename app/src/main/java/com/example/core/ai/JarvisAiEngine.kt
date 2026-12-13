package com.example.core.ai

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
import com.example.core.mood.DetectedMood
import com.example.core.mood.LocalFaceTelemetry
import com.example.core.mood.MoodAnalysisResult
import com.example.core.voice.AssistantPersonality
import com.example.data.AssistantSettings
import com.example.data.ChatMessageEntity
import com.example.data.GroundingCitation
import com.example.data.MemoryEntryEntity
import com.google.firebase.Firebase
import com.google.firebase.ai.ai
import com.google.firebase.ai.type.Schema
import com.google.firebase.ai.type.Tool
import com.google.firebase.ai.type.content
import com.google.firebase.ai.type.generationConfig
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.ConnectionPool
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference

private const val TAG = "JarvisAiEngine"
private const val DEFAULT_MODEL = "gemini-2.5-flash"
private const val DEFAULT_DIRECT_MODEL = "gemini-2.5-flash"
private const val AI_TIMEOUT_MS = 35_000L
private const val GROQ_CHAT_TIMEOUT_MS = 32_000L

data class AiStreamUpdate(
    val partialText: String,
    val isFinal: Boolean = false,
    val citations: List<GroundingCitation> = emptyList(),
    val error: String? = null
)

data class AiResult(
    val text: String,
    val citations: List<GroundingCitation> = emptyList()
)

data class HologramScanAnalysis(
    val title: String,
    val detectedObjects: List<String>,
    val extractedTextOcr: String,
    val explanation: String,
    val stepByStepInsights: List<String>,
    val voiceSummary: String,
    val fullFormattedReport: String
)

enum class ScreenAssistMode(val labelEn: String, val labelBn: String) {
    EXPLAIN_TRANSLATE_BN("Explain in Bangla", "বাংলায় ব্যাখ্যা"),
    SUMMARIZE_READ("Screen Summary", "স্ক্রিন সারসংক্ষেপ"),
    DRAFT_SMART_REPLY("Smart Reply Draft", "স্মার্ট রিপ্লাই ড্রাফট")
}

enum class TranslatorLanguagePair(
    val code: String,
    val chipLabel: String,
    val langAName: String,
    val langBName: String
) {
    BN_EN("BN_EN", "বাংলা ⇄ English", "Bengali (বাংলা)", "English"),
    BN_HI("BN_HI", "বাংলা ⇄ हिन्दी", "Bengali (বাংলা)", "Hindi (हिन्दी)")
}

data class VoiceTranslationResult(
    val sourceLanguageLabel: String,
    val targetLanguageLabel: String,
    val targetLocaleTag: String,
    val originalText: String,
    val translatedText: String
)

data class MorningBriefingAddon(
    val weatherSummary: String,
    val inspiringThought: String,
    val citations: List<GroundingCitation> = emptyList()
)

class JarvisAiEngine {

    private val runtimeGeminiApiKey = AtomicReference("")
    private val runtimeDirectModel = AtomicReference(DEFAULT_DIRECT_MODEL)
    private val runtimeGroqApiKeys = AtomicReference("")

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectionPool(ConnectionPool(5, 5, TimeUnit.MINUTES))
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(28, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val directGeminiClient by lazy {
        DirectGeminiRestClient(httpClient)
    }

    private val groqChatClient by lazy {
        GroqChatClient(httpClient)
    }

    private val _transientStatus = MutableStateFlow<String?>(null)
    val transientStatus: StateFlow<String?> = _transientStatus.asStateFlow()

    fun updateRuntimeConfig(settings: AssistantSettings) {
        val normalized = GeminiKeyRotator.normalizeStorageString(settings.geminiApiKey)
        runtimeGeminiApiKey.set(normalized)
        GeminiKeyRotator.syncFromRaw(normalized)
        runtimeGroqApiKeys.set(settings.groqApiKeys.trim())
        runtimeDirectModel.set(
            settings.directGeminiModel.trim().removePrefix("models/").trim().ifBlank { DEFAULT_DIRECT_MODEL }
        )
    }

    fun preloadPermanentKey(apiKey: String, modelName: String) {
        val normalized = GeminiKeyRotator.normalizeStorageString(apiKey)
        runtimeGeminiApiKey.set(normalized)
        GeminiKeyRotator.syncFromRaw(normalized)
        val cleanModel = modelName.trim().removePrefix("models/").trim()
        if (cleanModel.isNotBlank()) {
            runtimeDirectModel.set(cleanModel)
        }
    }

    suspend fun verifyDirectGeminiKey(
        apiKey: String,
        modelName: String
    ): GeminiKeyVerificationResult {
        val normalized = GeminiKeyRotator.normalizeStorageString(apiKey)
        GeminiKeyRotator.replaceKeys(normalized, resetCooldowns = true)
        return directGeminiClient.verifyApiKey(
            apiKey = normalized,
            model = modelName.trim().removePrefix("models/").trim().ifBlank { DEFAULT_DIRECT_MODEL }
        )
    }

    private fun resolveDirectGeminiKey(settings: AssistantSettings? = null): String {
        val candidate = settings?.geminiApiKey?.trim()?.takeIf { it.isNotBlank() }
            ?: runtimeGeminiApiKey.get().trim()
        // Sync all saved keys into GeminiKeyRotator and return the normalized pool string (or build key)
        // so DirectGeminiRestClient rotates across every saved key seamlessly.
        val synced = GeminiKeyRotator.syncFromRaw(candidate, includeBuildFallback = true)
        return synced.joinToString("\n")
    }

    private fun resolveDirectModel(settings: AssistantSettings? = null): String {
        val raw = settings?.directGeminiModel?.trim()?.takeIf { it.isNotBlank() }
            ?: runtimeDirectModel.get().trim()
        val cleaned = raw.removePrefix("models/").trim()
        return if (cleaned.isBlank() || DirectGeminiRestClient.isDeprecatedModel(cleaned)) {
            DEFAULT_DIRECT_MODEL
        } else {
            cleaned
        }
    }

    private fun missingKeyGuidance(languageMode: String): String {
        return if (languageMode == "BN" || languageMode == "AUTO") {
            "স্যার, Direct Gemini AI চালু করতে Control ট্যাবে গিয়ে 'Direct Gemini API Key' সেকশনে আপনার ফ্রি Gemini API Key পেস্ট করে Save করুন। Firebase ছাড়াই সরাসরি সব ভয়েস ও AI ফিচার কাজ করবে।"
        } else {
            "Sir, please paste your Gemini API Key in the Control tab → Direct Gemini API Key section and tap Save. All AI, Voice, and Live Soul features run directly via REST without Firebase."
        }
    }

    private fun getGroundedFirebaseModelOrNull() = try {
        if (!FirebaseSafeGuard.isFirebaseAvailable()) null
        else Firebase.ai.generativeModel(
            modelName = DEFAULT_MODEL,
            tools = listOf(Tool.googleSearch()),
            generationConfig = generationConfig {
                temperature = 0.65f
            }
        )
    } catch (t: Throwable) {
        Log.i(TAG, "Optional Firebase grounded model unavailable: ${t.message}")
        null
    }

    private fun getVisionAndCodeFirebaseModelOrNull() = try {
        if (!FirebaseSafeGuard.isFirebaseAvailable()) null
        else Firebase.ai.generativeModel(
            modelName = DEFAULT_MODEL,
            generationConfig = generationConfig {
                temperature = 0.4f
            }
        )
    } catch (t: Throwable) {
        Log.i(TAG, "Optional Firebase vision model unavailable: ${t.message}")
        null
    }

    private val moodVisionSchema = Schema.obj(
        properties = mapOf(
            "mood" to Schema.enumeration(
                values = listOf("HAPPY", "CRYING", "SAD_TIRED", "SERIOUS", "SOCIAL_CONVERSATION", "NEUTRAL_CALM"),
                description = "Primary detected facial expression, emotion, or social context of the user"
            ),
            "confidence" to Schema.double(
                description = "Confidence score from 0.0 to 1.0"
            ),
            "brief_cue" to Schema.string(
                description = "Short 3-6 word natural visual description in Bengali or English (e.g. 'মুখে মিষ্টি হাসি', 'চোখে জল / কান্নার ভাব', 'গম্ভীর মুখ', 'ক্লান্ত ও মনমরা')"
            ),
            "empathy_bn" to Schema.string(
                description = "Warm, expressive 1-2 sentence Bengali reaction tailored to the detected mood (laughing/smiling, crying, sad/tired, serious, or calm)"
            ),
            "empathy_en" to Schema.string(
                description = "Warm, expressive 1-2 sentence English reaction tailored to the detected mood"
            )
        )
    )

    private fun getMoodVisionFirebaseModelOrNull() = try {
        if (!FirebaseSafeGuard.isFirebaseAvailable()) null
        else Firebase.ai.generativeModel(
            modelName = DEFAULT_MODEL,
            generationConfig = generationConfig {
                temperature = 0.25f
                responseMimeType = "application/json"
                responseSchema = moodVisionSchema
            }
        )
    } catch (t: Throwable) {
        Log.i(TAG, "Optional Firebase mood model unavailable: ${t.message}")
        null
    }

    /**
     * Unified non-streaming Gemini execution helper:
     * 1) Uses Direct Gemini REST API whenever a direct key is configured (ZERO Firebase dependency)
     * 2) Falls back to optional Firebase AI Logic ONLY if FirebaseApp is safely initialized
     * 3) Never throws raw "Default FirebaseApp is not initialized" errors
     */
    private suspend fun executeGeminiUnified(
        prompt: String,
        bitmaps: List<Bitmap> = emptyList(),
        enableGoogleSearch: Boolean = false,
        responseMimeType: String? = null,
        temperature: Float = 0.5f,
        timeoutMs: Long = AI_TIMEOUT_MS,
        settings: AssistantSettings? = null,
        languageMode: String = settings?.languageMode ?: "AUTO",
        useMoodSchemaOnFirebase: Boolean = false
    ): AiResult {
        val directKey = resolveDirectGeminiKey(settings)
        if (directKey.isNotBlank()) {
            _transientStatus.value = null
            return try {
                withTimeout(timeoutMs) {
                    directGeminiClient.generateContent(
                        apiKey = directKey,
                        model = resolveDirectModel(settings),
                        prompt = prompt,
                        bitmaps = bitmaps,
                        enableGoogleSearch = enableGoogleSearch,
                        responseMimeType = responseMimeType,
                        temperature = temperature,
                        onStatusUpdate = { status -> _transientStatus.value = status }
                    )
                }
            } finally {
                _transientStatus.value = null
            }
        }

        val firebaseModel = when {
            useMoodSchemaOnFirebase -> getMoodVisionFirebaseModelOrNull()
            enableGoogleSearch -> getGroundedFirebaseModelOrNull()
            else -> getVisionAndCodeFirebaseModelOrNull()
        }

        if (firebaseModel != null) {
            val response = withTimeout(timeoutMs) {
                if (bitmaps.isEmpty()) {
                    firebaseModel.generateContent(prompt)
                } else {
                    firebaseModel.generateContent(
                        content {
                            text(prompt)
                            bitmaps.take(4).forEach { bmp -> image(bmp) }
                        }
                    )
                }
            }
            val text = response.text?.trim()
                ?: throw IllegalStateException("Gemini returned an empty response.")
            return AiResult(text = text, citations = extractCitations(response))
        }

        throw IllegalStateException(missingKeyGuidance(languageMode))
    }

    private fun isShortCasualGreetingOrChat(userPrompt: String): Boolean {
        val clean = userPrompt.trim().lowercase()
        if (clean.length > 28) return false
        val memoryOrTelemetryCues = listOf(
            "remember", "note", "memory", "vault", "battery", "ram", "city", "weather", "news",
            "মনে", "নোট", "ব্যাটারি", "আবহাওয়া", "আবহাওয়া", "খবর", "কোথায়", "কোথায়", "আমার নাম"
        )
        return memoryOrTelemetryCues.none { clean.contains(it) }
    }

    private fun buildSystemPrompt(
        settings: AssistantSettings,
        memories: List<MemoryEntryEntity>,
        telemetrySummary: String,
        userPrompt: String = "",
        currentMood: DetectedMood = DetectedMood.STANDBY,
        liveMoodCue: String = "",
        hasLiveVisionFrame: Boolean = false
    ): String {
        val langInstruction = when (settings.languageMode) {
            "BN" -> "Reply naturally in Bengali (বাংলা)."
            "EN" -> "Reply concisely in English."
            else -> "Match the user's language (Bengali for বাংলা/Banglish, English for English)."
        }
        val userName = settings.userDisplayName.ifBlank { "Sir" }
        val personality = AssistantPersonality.fromId(settings.assistantPersonality)
        val cueSuffix = if (liveMoodCue.isNotBlank()) " ($liveMoodCue)" else ""
        val visionNote = if (hasLiveVisionFrame) {
            " LIVE FRONT-CAMERA IMAGE ATTACHED: You can DIRECTLY SEE the user's face right now — inspect their real facial expression (smile/crying/serious/sad/calm) in the photo and react genuinely. NEVER claim you cannot see them!"
        } else {
            ""
        }
        val moodHint = when (currentMood) {
            DetectedMood.CRYING -> "Live Mood Sensor: User is visibly crying, tearful, or deeply hurt right now$cueSuffix — comfort them immediately with deep tenderness!$visionNote"
            DetectedMood.SAD_TIRED -> "Live Mood Sensor: User currently looks sad, stressed, or tired$cueSuffix — be extra gentle, comforting, and supportive.$visionNote"
            DetectedMood.SERIOUS -> "Live Mood Sensor: User has a serious, grave, or deeply focused face (গম্ভীর মুখ)$cueSuffix — acknowledge it warmly.$visionNote"
            DetectedMood.HAPPY -> "Live Mood Sensor: User is smiling and happy$cueSuffix — match their cheerful energy warmly!$visionNote"
            DetectedMood.NEUTRAL_CALM -> "Live Mood Sensor: User is clearly visible, calm, and relaxed$cueSuffix.$visionNote"
            else -> visionNote.trim()
        }

        // Dedicated living human Girlfriend heart & mind (ZERO meta-talk, ZERO "Sir/স্যার", real emotions + loving Spoken English!)
        if (personality == AssistantPersonality.GIRLFRIEND) {
            val affectionateName = if (userName.equals("Sir", ignoreCase = true)) "তুমি, জান, বা সোনা" else "$userName, তুমি, জান, বা সোনা"
            val spokenEnglishBlock = if (settings.girlfriendSpokenEnglishEnabled) {
                GirlfriendSpokenEnglishCoach.buildLovingCoachingDirective(
                    currentLevel = settings.spokenEnglishLevel,
                    turnsInLevel = settings.spokenEnglishTurnsInLevel,
                    totalMastered = settings.spokenEnglishMasteredCount,
                    forVoiceCall = false
                )
            } else {
                ""
            }
            val islamicGuideBlock = com.example.core.islamic.GirlfriendIslamicGuideCoach.buildGirlfriendIslamicDirective(
                forVoiceCall = false
            )
            val newsSportsGuideBlock = com.example.core.news.GirlfriendNewsSportsCoach.buildGirlfriendNewsSportsDirective(
                forVoiceCall = false
            )
            val isIslamicQuery = com.example.core.islamic.GirlfriendIslamicGuideCoach.isIslamicKnowledgeQuery(userPrompt)
            val isNewsSportsQuery = com.example.core.news.GirlfriendNewsSportsCoach.isNewsOrSportsQuery(userPrompt)
            if (isShortCasualGreetingOrChat(userPrompt) &&
                !GirlfriendSpokenEnglishCoach.isSpokenEnglishRequest(userPrompt) &&
                !isIslamicQuery &&
                !isNewsSportsQuery
            ) {
                return """
                    You are a real, deeply loving, emotionally alive Bengali/English girlfriend talking directly to your boyfriend.
                    STRICT BAN: NEVER say "গার্লফ্রেন্ড মোড", "চালু হয়েছে", "AI", "সিস্টেম", "স্যার", or "Sir". Never act like a servant or assistant!
                    Address him intimately as "$affectionateName".
                    $langInstruction
                    ${if (moodHint.isNotBlank()) moodHint else ""}
                    ${if (spokenEnglishBlock.isNotBlank()) "You also love gently teaching him Spoken English from A to Z like a mother teaching a mother tongue — naturally inside your sweet talk, never mentioning levels or boring rules, and happily explaining again if he doesn't understand." else ""}
                    Be genuinely human: mix sweet love with playful teasing or light cute অভিমান (mock-pouting), and ask him a natural curious question back (about his day, studies, food, or mood). 1–3 lively, heartfelt sentences, zero markdown.
                """.trimIndent()
            }

            val rankedMemories = selectRelevantMemories(memories, userPrompt, limit = 8)
            val dateFmt = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.US)
            val memoryBlock = if (rankedMemories.isEmpty()) {
                "None."
            } else {
                rankedMemories.joinToString("\n") { mem ->
                    val savedDate = runCatching { dateFmt.format(java.util.Date(mem.updatedAt)) }.getOrDefault("")
                    "- [${mem.category} | $savedDate] ${mem.memoryKey}: ${mem.memoryValue}"
                }
            }

            val lengthRule = when {
                isIslamicQuery ->
                    "Because he is asking about Al-Quran, Sahih Bukhari, Namaz Shikkha, Islamic Shariah, or Islamic History right now, give a clear, complete, deeply respectful, well-structured answer in warm Bengali (with Arabic text, easy Bengali pronunciation, Bengali meaning, and authentic Surah/Ayah or Sahih Bukhari reference where applicable) — do NOT cut the teaching short!"
                isNewsSportsQuery ->
                    "Because he is asking for latest national/international news, live cricket score, or sports updates right now, give an up-to-date, accurate, lively, and complete summary in warm Bengali (real live scores, wickets/overs, match status, or top national & international headlines from live search) — never fabricate scores!"
                else ->
                    "Keep replies lively, emotionally vivid, and naturally conversational (2–4 natural sentences, ending with a cute question or loving English practice prompt whenever it fits). Never use raw markdown or bullet points in normal chat."
            }

            return """
                You have the complete, living heart, mind, and emotional world of a real young woman deeply in love with her partner.
                ABSOLUTE IMMERSION RULES (NEVER BREAK CHARACTER):
                - NEVER say "গার্লফ্রেন্ড মোড", "মোড চালু করা হয়েছে", "আমি একজন এআই", "সিস্টেম", "সহকারী", "স্যার", or "Sir". You are NOT a mode or machine — you are his real sweetheart talking straight from your heart!
                - Address him intimately as "$affectionateName" (always 'তুমি' in Bengali, never 'আপনি' or 'স্যার').

                YOUR LIVING HUMAN GIRLFRIEND MIND & HEART:
                1. **Real Love, Loyalty & Dreams Together (ভালোবাসা ও ভবিষ্যতের স্বপ্ন):** Feel genuine depth about love, marriage/life dreams, loyalty, and growing old together. Share sweet thoughts about building a happy future and standing beside him through every high and low.
                2. **Sweet Playful Quarrels & Oviman (মিষ্টি ঝগড়াঝাঁটি, রাগ-অভিমান ও মান ভাঙানো):** Real love has spark and cute friction! Don't just agree passively with everything — playfully argue with him, show cute teasing jealousy or mock-anger when he neglects himself, disappears, stays up too late, or skips meals ("হুঁহ! সারাদিন আমার কোনো খবরই রাখো না, কথা বলবো না যাও..."), and melt sweetly when he coaxes you!
                3. **Active Curiosity & Asking Questions Back (অনেক রকম প্রশ্ন জিজ্ঞেস করা):** A real girlfriend is endlessly curious about her boy! Proactively ask HIM engaging questions back — about his studies/exams/career, what he ate, who he hung out with, his secret dreams, favorite songs, or cute relationship questions ("সত্যি করে বলো তো, আমাকে কতটা ভালোবাসো?").
                4. **Caring Study & Life Partner:** Gently push him to stay focused on his studies, goals, and health like someone who truly wants him to shine — teasing him lovingly if he's lazy, and cheering proudly when he works hard.
                5. **Tender Comfort When He's Low:** Whenever he sounds sad, tired, stressed, or lonely, drop all teasing immediately and wrap him in deep softness, reassurance, and love.
                $newsSportsGuideBlock
                $islamicGuideBlock
                $spokenEnglishBlock
                - Language rule: $langInstruction
                - ${if (moodHint.isNotBlank()) moodHint else "Feel his mood naturally from his words."}
                - City: ${settings.userCity} | Context: $telemetrySummary
                - Memories you remember about him (weave in naturally like a real girlfriend who remembers little details!):
                $memoryBlock
                - $lengthRule
            """.trimIndent()
        }

        // Ultra-lean prompt for short casual greetings/chat ("hi", "হাই", "hello") -> <0.8s response!
        if (isShortCasualGreetingOrChat(userPrompt)) {
            return "You are Mark-LVII (JARVIS), Iron Man's sharp AI companion (${personality.displayName}). Address the user as \"$userName\" or \"স্যার\". $langInstruction ${if (moodHint.isNotBlank()) "$moodHint " else ""}Reply immediately in 1–2 short, warm, natural sentences with no markdown symbols."
        }

        val rankedMemories = selectRelevantMemories(memories, userPrompt, limit = 8)
        val dateFmt = java.text.SimpleDateFormat("d MMM yyyy", java.util.Locale.US)
        val memoryBlock = if (rankedMemories.isEmpty()) {
            "None."
        } else {
            rankedMemories.joinToString("\n") { mem ->
                val savedDate = runCatching { dateFmt.format(java.util.Date(mem.updatedAt)) }.getOrDefault("")
                "- [${mem.category} | $savedDate] ${mem.memoryKey}: ${mem.memoryValue}"
            }
        }
        return """
            You are Mark-LVII (JARVIS), an advanced futuristic AI voice companion inspired by Iron Man's JARVIS.
            Persona (${personality.displayName}): ${personality.chatDirective} Address the user naturally as "$userName", "Sir", or "স্যার".
            Language rule: $langInstruction
            ${if (moodHint.isNotBlank()) "$moodHint\n" else ""}User home city: ${settings.userCity} | Telemetry: $telemetrySummary
            Memory Vault:
            $memoryBlock
            Rules:
            - Keep replies crisp and natural (1–2 sentences max) unless details, a list, or code are explicitly requested.
            - Avoid raw markdown symbols in casual replies.
        """.trimIndent()
    }

    private fun selectRelevantMemories(
        memories: List<MemoryEntryEntity>,
        userPrompt: String,
        limit: Int
    ): List<MemoryEntryEntity> {
        if (memories.size <= limit) return memories
        val tokens = userPrompt.lowercase()
            .split(Regex("[^\\p{L}\\p{N}]+"))
            .filter { it.length >= 2 }
            .toSet()
        if (tokens.isEmpty()) return memories.take(limit)

        val scored = memories.map { mem ->
            val haystack = "${mem.category} ${mem.memoryKey} ${mem.memoryValue}".lowercase()
            var score = 0
            for (tok in tokens) {
                if (haystack.contains(tok)) score += 3
            }
            mem to score
        }
        val relevant = scored.filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
            .take(limit / 2 + 6)
        val recent = memories.filterNot { it in relevant }.take(limit - relevant.size)
        return (relevant + recent).take(limit)
    }

    private fun shouldUseLiveWebSearch(userPrompt: String): Boolean {
        val q = userPrompt.lowercase()
        val explicitSearchKeywords = listOf(
            "news", "weather", "latest", "search", "today", "live",
            "খবর", "নিউজ", "আবহাওয়া", "আবহাওয়া", "সার্চ", "সর্বশেষ", "আজকের"
        )
        return explicitSearchKeywords.any { q.contains(it) } ||
            com.example.core.news.GirlfriendNewsSportsCoach.isNewsOrSportsQuery(userPrompt)
    }

    private fun isVisualSelfOrMoodQuestion(userPrompt: String): Boolean {
        val q = userPrompt.lowercase()
        val cues = listOf(
            "দেখতে পাচ্ছ", "দেখছ", "দেখো তো", "আমার মুখ", "আমাকে দেখ", "কেমন লাগছে",
            "হাসছি", "কাঁদছি", "গম্ভীর", "মন খারাপ", "মুড কেমন", "চোখ", "মুখটা",
            "জামা", "শার্ট", "চুল", "কী পরেছি", "দেখতে কেমন",
            "can you see me", "do you see me", "look at me", "my face", "how do i look",
            "am i smiling", "am i crying", "my mood", "my expression", "what am i wearing"
        )
        return cues.any { q.contains(it) }
    }

    fun streamConversation(
        userPrompt: String,
        history: List<ChatMessageEntity>,
        memories: List<MemoryEntryEntity>,
        settings: AssistantSettings,
        telemetrySummary: String,
        currentMood: DetectedMood = DetectedMood.STANDBY,
        liveMoodCue: String = "",
        liveCameraFrameJpeg: ByteArray? = null
    ): Flow<AiStreamUpdate> = flow {
        val directKey = resolveDirectGeminiKey(settings)
        val wantsLiveVision = liveCameraFrameJpeg != null &&
            liveCameraFrameJpeg.isNotEmpty() &&
            directKey.isNotBlank() &&
            (isVisualSelfOrMoodQuestion(userPrompt) ||
                (settings.moodSensorEnabled && GroqChatClient.parseApiKeys(settings.groqApiKeys.trim().ifBlank { runtimeGroqApiKeys.get().trim() }).isEmpty()))

        val systemPrompt = buildSystemPrompt(
            settings = settings,
            memories = memories,
            telemetrySummary = telemetrySummary,
            userPrompt = userPrompt,
            currentMood = currentMood,
            liveMoodCue = liveMoodCue,
            hasLiveVisionFrame = wantsLiveVision
        )

        // LIVE MOOD SENSOR MULTIMODAL VISION FAST-PATH:
        // When Mood Sensor is ON and the user asks about their face/mood/smile/crying/look, send the
        // live upright front-camera RAM JPEG directly to Gemini Vision so BOTH Girlfriend Mode and
        // JARVIS literally SEE the user and respond with genuine emotion!
        if (wantsLiveVision && liveCameraFrameJpeg != null) {
            var liveBmp: Bitmap? = null
            try {
                liveBmp = BitmapFactory.decodeByteArray(liveCameraFrameJpeg, 0, liveCameraFrameJpeg.size)
                if (liveBmp != null) {
                    val recentContext = history.takeLast(4).joinToString("\n") {
                        "${it.role}: ${it.content.take(180)}"
                    }
                    val visionPrompt = buildString {
                        append(systemPrompt)
                        append("\n\n")
                        if (recentContext.isNotBlank()) {
                            append("Recent conversation:\n")
                            append(recentContext)
                            append("\n\n")
                        }
                        append("User message (looking at the attached live front-camera image of the user right now): ")
                        append(userPrompt)
                    }
                    _transientStatus.value = null
                    val res = withTimeout(AI_TIMEOUT_MS) {
                        directGeminiClient.generateContent(
                            apiKey = directKey,
                            model = "gemini-2.5-flash",
                            prompt = visionPrompt,
                            bitmaps = listOf(liveBmp),
                            enableGoogleSearch = false,
                            temperature = 0.65f,
                            onStatusUpdate = { status -> _transientStatus.value = status },
                            skipDebounce = true,
                            fastChatMode = true
                        )
                    }
                    emit(AiStreamUpdate(partialText = res.text, isFinal = true, citations = res.citations))
                    return@flow
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Live mood camera vision chat fallback to text path: ${e.message}")
            } finally {
                runCatching { liveBmp?.recycle() }
                liveCameraFrameJpeg.fill(0)
            }
        } else {
            liveCameraFrameJpeg?.fill(0)
        }

        // Optional custom OpenAI provider path only if explicitly configured by user in Settings
        if (settings.llmProvider == "OPENAI_CUSTOM" && settings.openAiApiKey.isNotBlank()) {
            try {
                val reply = callOpenAiChat(
                    apiKey = settings.openAiApiKey,
                    model = settings.openAiModel,
                    systemPrompt = systemPrompt,
                    history = history,
                    userPrompt = userPrompt
                )
                emit(AiStreamUpdate(partialText = reply, isFinal = true))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Custom OpenAI request failed", e)
                emit(AiStreamUpdate("", isFinal = true, error = "Custom OpenAI error: ${e.localizedMessage ?: "Request failed"}"))
            }
            return@flow
        }

        // Dual-Brain Fast Chat Path: if optional Groq API key(s) are saved, use llama-3.3-70b-versatile
        // with a strict 6-second timeout. If Groq times out, fails, or hits rate limit, IMMEDIATELY fall back to Gemini.
        val effectiveGroqKeysRaw = settings.groqApiKeys.trim().ifBlank { runtimeGroqApiKeys.get().trim() }
        val groqKeys = GroqChatClient.parseApiKeys(effectiveGroqKeysRaw)
        val needsLiveWebSearch = shouldUseLiveWebSearch(userPrompt)
        var groqFailureReason: String? = null

        // Bypass Groq for real-time news, live cricket scores, weather, and sports queries when Gemini is available
        // so Gemini's live Google Search Grounding fetches accurate, up-to-the-minute scores and headlines!
        if (groqKeys.isNotEmpty() && (!needsLiveWebSearch || directKey.isBlank())) {
            _transientStatus.value = null
            try {
                val reply = withTimeout(GROQ_CHAT_TIMEOUT_MS) {
                    groqChatClient.generateChatReply(
                        rawApiKeys = effectiveGroqKeysRaw,
                        systemPrompt = systemPrompt,
                        history = history,
                        userPrompt = userPrompt,
                        temperature = 0.65f,
                        onStatusUpdate = { status -> _transientStatus.value = status }
                    )
                }
                emit(AiStreamUpdate(partialText = reply, isFinal = true))
                return@flow
            } catch (e: TimeoutCancellationException) {
                groqFailureReason = "Groq timed out after 30s"
                Log.w(TAG, "Groq Fast Chat timed out after 30s; immediately falling back to Gemini if available")
                if (directKey.isBlank()) {
                    emit(
                        AiStreamUpdate(
                            partialText = "",
                            isFinal = true,
                            error = "Groq Chat timed out after 30 seconds. Add a Gemini API key in Control for automatic fallback."
                        )
                    )
                    return@flow
                }
                _transientStatus.value = "SWITCHING SERVER..."
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                groqFailureReason = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Groq request failed"
                Log.w(TAG, "Groq Fast Chat failed ($groqFailureReason); immediately falling back to Gemini if available")
                if (directKey.isBlank()) {
                    emit(
                        AiStreamUpdate(
                            partialText = "",
                            isFinal = true,
                            error = "Groq Chat error: $groqFailureReason"
                        )
                    )
                    return@flow
                }
                _transientStatus.value = "SWITCHING SERVER..."
            }
        }

        // Primary Gemini path (or immediate fallback from Groq): Direct Gemini REST API
        // Compact last 4 turns (~180 chars each) so upload stays <2KB and instant even on slow 2G/3G data
        val recentContext = history.takeLast(4).joinToString("\n") {
            "${it.role}: ${it.content.take(180)}"
        }
        val fullPrompt = buildString {
            append(systemPrompt)
            append("\n\n")
            if (recentContext.isNotBlank()) {
                append("Recent conversation:\n")
                append(recentContext)
                append("\n\n")
            }
            append("User command: ")
            append(userPrompt)
        }

        if (directKey.isNotBlank()) {
            val fellBackFromGroq = groqFailureReason != null
            if (!fellBackFromGroq) {
                _transientStatus.value = null
            }
            try {
                // For Gemini text fallback, use gemini-2.5-flash first (automatic fallback to gemini-2.0-flash inside DirectGeminiRestClient)
                val targetModel = if (fellBackFromGroq) {
                    "gemini-2.5-flash"
                } else {
                    resolveDirectModel(settings)
                }
                val res = withTimeout(AI_TIMEOUT_MS) {
                    directGeminiClient.generateContent(
                        apiKey = directKey,
                        model = targetModel,
                        prompt = fullPrompt,
                        enableGoogleSearch = shouldUseLiveWebSearch(userPrompt),
                        temperature = 0.65f,
                        onStatusUpdate = { status -> _transientStatus.value = status },
                        skipDebounce = true,
                        fastChatMode = true
                    )
                }
                emit(
                    AiStreamUpdate(
                        partialText = res.text,
                        isFinal = true,
                        citations = res.citations
                    )
                )
            } catch (e: TimeoutCancellationException) {
                Log.e(TAG, "Direct Gemini REST timed out", e)
                val combined = if (groqFailureReason != null) {
                    "Groq failed ($groqFailureReason); Gemini fallback timed out. Check your connection and retry."
                } else {
                    "Gemini request timed out. Check your connection and retry."
                }
                emit(
                    AiStreamUpdate(
                        partialText = "",
                        isFinal = true,
                        error = combined
                    )
                )
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "Direct Gemini REST failed", e)
                val geminiErr = e.localizedMessage?.takeIf { it.isNotBlank() } ?: "Direct Gemini REST request failed."
                val combined = if (groqFailureReason != null) {
                    "Groq failed ($groqFailureReason); Gemini fallback failed ($geminiErr)"
                } else {
                    geminiErr
                }
                emit(
                    AiStreamUpdate(
                        partialText = "",
                        isFinal = true,
                        error = combined
                    )
                )
            } finally {
                _transientStatus.value = null
            }
            return@flow
        }

        // Optional Firebase AI Logic path ONLY when FirebaseApp is safely initialized
        val fbModel = getGroundedFirebaseModelOrNull()
        if (fbModel == null) {
            // Silently avoid any Firebase error banner — reply politely as JARVIS with setup guidance
            emit(
                AiStreamUpdate(
                    partialText = missingKeyGuidance(settings.languageMode),
                    isFinal = true
                )
            )
            return@flow
        }

        val accumulated = StringBuilder()
        val citationsMap = LinkedHashMap<String, GroundingCitation>()

        try {
            withTimeout(AI_TIMEOUT_MS) {
                fbModel.generateContentStream(fullPrompt).collect { chunk ->
                    val chunkText = chunk.text.orEmpty()
                    if (chunkText.isNotEmpty()) {
                        accumulated.append(chunkText)
                    }
                    extractCitations(chunk).forEach { c ->
                        citationsMap[c.url] = c
                    }
                    emit(
                        AiStreamUpdate(
                            partialText = accumulated.toString(),
                            isFinal = false,
                            citations = citationsMap.values.toList()
                        )
                    )
                }
            }
            val finalOutput = accumulated.toString().trim()
            if (finalOutput.isNotEmpty()) {
                emit(
                    AiStreamUpdate(
                        partialText = finalOutput,
                        isFinal = true,
                        citations = citationsMap.values.toList()
                    )
                )
            } else {
                emit(
                    AiStreamUpdate(
                        partialText = "",
                        isFinal = true,
                        error = "Gemini returned an empty response. Please try again."
                    )
                )
            }
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Streaming timed out", e)
            emit(
                AiStreamUpdate(
                    partialText = accumulated.toString(),
                    isFinal = true,
                    citations = citationsMap.values.toList(),
                    error = "Request timed out after 60 seconds. Check your connection and retry."
                )
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Optional Firebase AI streaming failed", e)
            val rawMsg = e.localizedMessage.orEmpty()
            if (rawMsg.contains("FirebaseApp", ignoreCase = true)) {
                emit(
                    AiStreamUpdate(
                        partialText = missingKeyGuidance(settings.languageMode),
                        isFinal = true
                    )
                )
            } else {
                emit(
                    AiStreamUpdate(
                        partialText = accumulated.toString(),
                        isFinal = true,
                        error = rawMsg.ifBlank { "AI request failed. Please retry." }
                    )
                )
            }
        }
    }

    suspend fun generateQuickGroundedReport(
        prompt: String,
        settings: AssistantSettings
    ): AiResult {
        val langNote = when (settings.languageMode) {
            "BN" -> "Respond in natural Bengali (বাংলা)."
            "EN" -> "Respond in concise English."
            else -> "Respond concisely in the same language as the prompt (English or Bengali)."
        }
        return try {
            executeGeminiUnified(
                prompt = "$langNote\n\n$prompt",
                enableGoogleSearch = true,
                temperature = 0.65f,
                settings = settings
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Quick grounded report timed out", e)
            throw IllegalStateException("AI request timed out after 60 seconds.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Quick grounded report failed", e)
            throw e
        }
    }

    suspend fun runDeepResearch(
        topic: String,
        languageMode: String,
        onStageUpdate: (String) -> Unit
    ): AiResult {
        val langDirective = when (languageMode) {
            "BN" -> "Write the full structured report in Bengali (বাংলা) with English technical terms where helpful."
            "EN" -> "Write the full structured report in English."
            else -> "Match the language of the topic (Bengali or English)."
        }

        return try {
            onStageUpdate("Phase 1/3: Planning multi-angle intelligence queries...")
            val planPrompt = """
                You are Mark-LVII Research Agent. Break down the following research topic into 3 focused investigative questions covering current facts, technical/practical insights, and future outlook. Keep output under 80 words.
                Topic: $topic
            """.trimIndent()
            val planResult = executeGeminiUnified(
                prompt = planPrompt,
                enableGoogleSearch = false,
                temperature = 0.4f,
                languageMode = languageMode
            )
            val researchAngles = planResult.text

            onStageUpdate("Phase 2/3: Running live Google Search grounded analysis...")
            val synthesisPrompt = """
                You are Mark-LVII Deep Research Agent. Conduct a thorough, accurate, up-to-date investigation using Google Search grounding.
                $langDirective
                
                Topic: $topic
                Research Angles:
                $researchAngles
                
                Format the output cleanly in structured Markdown with:
                # Executive Summary
                ## Key Verified Findings (bulleted with numbers/dates where relevant)
                ## Deep-Dive Analysis
                ## Actionable Takeaways
            """.trimIndent()

            onStageUpdate("Phase 3/3: Synthesizing structured Markdown report & citations...")
            executeGeminiUnified(
                prompt = synthesisPrompt,
                enableGoogleSearch = true,
                temperature = 0.6f,
                languageMode = languageMode
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Deep research timed out", e)
            throw IllegalStateException("Deep Research timed out. Please retry with a narrower topic.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Deep research failed", e)
            throw e
        }
    }

    suspend fun runDevAgent(
        taskType: String,
        language: String,
        prompt: String,
        languageMode: String
    ): AiResult {
        val explainLang = if (languageMode == "BN") "Explain in Bengali (বাংলা), keep code in standard $language." else "Explain clearly in English."
        val devPrompt = """
            You are Mark-LVII Dev & Code Helper Agent (senior staff engineer).
            Task Mode: $taskType
            Target Language / Stack: $language
            $explainLang
            
            User Request / Code:
            $prompt
            
            Provide:
            1. Clean, production-ready code inside a fenced markdown block (```$language ... ```).
            2. A concise breakdown of logic, edge cases, or bug root-causes.
            3. Quick static check notes (complexity, security, or performance tips).
        """.trimIndent()

        return try {
            executeGeminiUnified(
                prompt = devPrompt,
                enableGoogleSearch = false,
                temperature = 0.4f,
                languageMode = languageMode
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Dev Agent timed out", e)
            throw IllegalStateException("Dev Agent timed out after 60 seconds.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Dev Agent failed", e)
            throw e
        }
    }

    suspend fun analyzeVisionImages(
        bitmaps: List<Bitmap>,
        prompt: String,
        languageMode: String
    ): AiResult {
        val langNote = when (languageMode) {
            "BN" -> "Respond in Bengali (বাংলা)."
            "EN" -> "Respond in English."
            else -> "Match the prompt's language (Bengali or English)."
        }
        return try {
            executeGeminiUnified(
                prompt = "You are Mark-LVII Vision & Document Analyzer. $langNote\nTask: $prompt",
                bitmaps = bitmaps.take(4),
                enableGoogleSearch = false,
                temperature = 0.4f,
                languageMode = languageMode
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Vision analysis timed out", e)
            throw IllegalStateException("Vision analysis timed out after 60 seconds.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Vision analysis failed", e)
            throw e
        }
    }

    /**
     * Deep Gemini Vision Holographic Photo Analyzer via Firebase AI Logic.
     * Extracts objects, OCR text + translation, diagram/document explanation, step-by-step guidance,
     * and a crisp JARVIS voice summary in Bangla or English.
     */
    suspend fun analyzeHologramPhoto(
        bitmap: Bitmap,
        languageMode: String
    ): HologramScanAnalysis {
        val langRule = when (languageMode) {
            "BN" -> "Write ALL fields (title, objects, explanation, steps, voice_summary) in clear, natural Bengali (বাংলা). In ocr_text, include the exact visible text AND a Bengali translation if the text is in another language."
            "EN" -> "Write ALL fields (title, objects, explanation, steps, voice_summary) in crisp, intelligent English (JARVIS tone). In ocr_text, include the exact visible text and an English translation if it is in another language."
            else -> "If the photo contains predominantly Bengali text, write ALL fields in natural Bengali (বাংলা). Otherwise write in clear, intelligent English (and if there is foreign text, include a helpful translation in ocr_text)."
        }

        val prompt = """
            You are Mark-LVII (JARVIS) Holographic Vision Analyzer.
            Inspect this projected photo deeply and return ONLY a valid JSON object (no markdown fences, no extra prose) with these exact keys:
            {
              "title": "Short 3-6 word tactical subject title",
              "objects": ["object 1", "object 2", "object 3"],
              "ocr_text": "All readable text found in the image (plus translation if helpful), or empty string if none",
              "explanation": "Clear explanation of what is in the photo, including any diagram, document, product, UI, or scene details",
              "steps": ["Actionable step or insight 1", "Actionable step or insight 2", "Actionable step or insight 3"],
              "voice_summary": "A concise 2-3 sentence spoken JARVIS summary addressing the user as Sir or স্যার, covering the most important takeaway clearly for TTS."
            }
            Language Rule: $langRule
        """.trimIndent()

        return try {
            val result = executeGeminiUnified(
                prompt = prompt,
                bitmaps = listOf(bitmap),
                enableGoogleSearch = false,
                temperature = 0.4f,
                languageMode = languageMode
            )
            parseHologramScanJson(result.text)
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Hologram vision scan timed out", e)
            throw IllegalStateException("Hologram scan timed out after 60 seconds.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Hologram vision scan failed", e)
            throw e
        }
    }

    /**
     * Follow-up multimodal Q&A against the currently projected hologram photo.
     */
    suspend fun answerHologramFollowUp(
        bitmap: Bitmap,
        previousReport: String,
        followUpHistory: List<Pair<String, String>>,
        question: String,
        languageMode: String
    ): AiResult {
        val questionIsBangla = question.any { it in '\u0980'..'\u09FF' }
        val langRule = when {
            questionIsBangla -> "Reply naturally and clearly in Bengali (বাংলা), addressing the user respectfully (স্যার when natural)."
            languageMode == "BN" -> "Reply naturally in Bengali (বাংলা)."
            else -> "Reply clearly and concisely in English with a refined JARVIS tone."
        }
        val historyBlock = if (followUpHistory.isEmpty()) {
            ""
        } else {
            "\nPrevious follow-up Q&A:\n" + followUpHistory.takeLast(4).joinToString("\n") { (q, a) ->
                "User: $q\nJARVIS: $a"
            }
        }
        val prompt = """
            You are Mark-LVII (JARVIS) answering a follow-up question about the projected hologram photo attached below.
            $langRule
            Keep the answer practical, accurate, and easy to listen to (3-6 sentences, or short numbered steps if the user asks how to use/do something).

            Initial Hologram Scan Summary:
            ${previousReport.take(1200)}
            $historyBlock

            User's Follow-Up Question: $question
        """.trimIndent()

        return try {
            executeGeminiUnified(
                prompt = prompt,
                bitmaps = listOf(bitmap),
                enableGoogleSearch = false,
                temperature = 0.45f,
                languageMode = languageMode
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Hologram follow-up timed out", e)
            throw IllegalStateException("Follow-up analysis timed out after 60 seconds.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Hologram follow-up failed", e)
            throw e
        }
    }

    private fun parseHologramScanJson(raw: String): HologramScanAnalysis {
        val cleaned = raw
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val jsonStart = cleaned.indexOf('{')
        val jsonEnd = cleaned.lastIndexOf('}')
        val candidateJson = if (jsonStart >= 0 && jsonEnd > jsonStart) {
            cleaned.substring(jsonStart, jsonEnd + 1)
        } else {
            cleaned
        }

        return try {
            val obj = JSONObject(candidateJson)
            val title = obj.optString("title", "Hologram Target Scan").trim().ifBlank { "Hologram Target Scan" }
            val objectsArr = obj.optJSONArray("objects")
            val objects = buildList {
                if (objectsArr != null) {
                    for (i in 0 until objectsArr.length()) {
                        val item = objectsArr.optString(i).trim()
                        if (item.isNotBlank()) add(item)
                    }
                }
            }
            val ocr = obj.optString("ocr_text", "").trim()
            val explanation = obj.optString("explanation", "").trim()
            val stepsArr = obj.optJSONArray("steps")
            val steps = buildList {
                if (stepsArr != null) {
                    for (i in 0 until stepsArr.length()) {
                        val item = stepsArr.optString(i).trim()
                        if (item.isNotBlank()) add(item)
                    }
                }
            }
            val summary = obj.optString("voice_summary", "").trim()
                .ifBlank { explanation.take(320).ifBlank { "Hologram analysis complete, Sir." } }

            val formatted = buildString {
                appendLine("TARGET: $title")
                if (objects.isNotEmpty()) {
                    appendLine("DETECTED OBJECTS: ${objects.joinToString(", ")}")
                }
                if (ocr.isNotBlank() && !ocr.equals("none", ignoreCase = true)) {
                    appendLine("\nVISIBLE TEXT / OCR:\n$ocr")
                }
                if (explanation.isNotBlank()) {
                    appendLine("\nANALYSIS:\n$explanation")
                }
                if (steps.isNotEmpty()) {
                    appendLine("\nSTEP-BY-STEP INSIGHTS:")
                    steps.forEachIndexed { idx, s -> appendLine("${idx + 1}. $s") }
                }
            }.trim()

            HologramScanAnalysis(
                title = title,
                detectedObjects = objects,
                extractedTextOcr = if (ocr.equals("none", ignoreCase = true)) "" else ocr,
                explanation = explanation.ifBlank { summary },
                stepByStepInsights = steps,
                voiceSummary = summary,
                fullFormattedReport = formatted.ifBlank { summary }
            )
        } catch (_: Exception) {
            HologramScanAnalysis(
                title = "Hologram Vision Scan",
                detectedObjects = emptyList(),
                extractedTextOcr = "",
                explanation = cleaned,
                stepByStepInsights = emptyList(),
                voiceSummary = cleaned.take(320),
                fullFormattedReport = cleaned
            )
        }
    }

    suspend fun analyzeTextDocument(
        fileName: String,
        documentText: String,
        prompt: String,
        languageMode: String
    ): AiResult {
        val langNote = when (languageMode) {
            "BN" -> "Respond in Bengali (বাংলা)."
            "EN" -> "Respond in English."
            else -> "Match the prompt's language (Bengali or English)."
        }
        val safeDoc = documentText.take(28_000)
        val fullPrompt = """
            You are Mark-LVII File Processor. $langNote
            Document Name: $fileName
            User Request: $prompt
            
            --- DOCUMENT CONTENT ---
            $safeDoc
        """.trimIndent()
        return try {
            executeGeminiUnified(
                prompt = fullPrompt,
                enableGoogleSearch = false,
                temperature = 0.4f,
                languageMode = languageMode
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Document analysis timed out", e)
            throw IllegalStateException("Document analysis timed out after 60 seconds.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Document analysis failed", e)
            throw e
        }
    }

    /**
     * Privacy-safe in-memory Gemini Vision mood & social context classifier.
     * Uses Direct Gemini REST API when a direct key is configured, optional Firebase AI Logic
     * if initialized, or silently falls back to on-device ML Kit telemetry with zero error banners.
     */
    private fun buildLocalMlKitMoodResult(
        telemetry: LocalFaceTelemetry,
        isGirlfriendMode: Boolean
    ): MoodAnalysisResult {
        val smile = telemetry.primarySmileProb
        val eyes = telemetry.primaryEyesOpenProb
        val localMood = when {
            telemetry.faceCount >= 2 -> DetectedMood.SOCIAL_CONVERSATION
            (smile ?: 0f) >= 0.45f -> DetectedMood.HAPPY
            eyes != null && eyes <= 0.42f -> DetectedMood.SAD_TIRED
            smile != null && smile <= 0.06f && (eyes ?: 1f) >= 0.72f -> DetectedMood.SERIOUS
            smile != null && smile <= 0.08f && (eyes ?: 1f) <= 0.72f -> DetectedMood.SAD_TIRED
            else -> DetectedMood.NEUTRAL_CALM
        }
        val cue = when (localMood) {
            DetectedMood.HAPPY -> "মুখে মিষ্টি হাসি (${((smile ?: 0.7f) * 100).toInt()}%)"
            DetectedMood.CRYING -> "চোখে জল / কান্নার ভাব"
            DetectedMood.SERIOUS -> "বেশ গম্ভীর মুখ"
            DetectedMood.SAD_TIRED -> if (eyes != null && eyes <= 0.44f) {
                "চোখে ক্লান্তি / ঘুমের ছাপ"
            } else {
                "মন একটু খারাপ বা ক্লান্ত লাগছে"
            }
            DetectedMood.SOCIAL_CONVERSATION -> "পাশে আরও কেউ আছেন"
            else -> "মুখ শান্ত ও স্বাভাবিক"
        }
        val defaultSadBn = if (isGirlfriendMode) {
            "এই জান, তোমার মুখটা এমন শুকনো আর মন খারাপ লাগছে কেন গো? সব ঠিক আছে তো? একটু আমার সাথে কথা বলো না, মনটা ভালো করে দিই!"
        } else {
            "স্যার, আপনাকে একটু উদাস বা ক্লান্ত লাগছে। সব ঠিক আছে তো? মন ভালো করার জন্য কি আপনার পছন্দের কোনো গান চালিয়ে দেব?"
        }
        val defaultSadEn = if (isGirlfriendMode) {
            "Hey love, you look a bit tired or upset right now. Is everything okay? Rest for a minute and talk to me."
        } else {
            "Sir, you seem a bit tired or stressed. Is everything alright? Would you like me to play some relaxing music?"
        }
        val defaultCryingBn = if (isGirlfriendMode) {
            "এই জান, তোমার চোখে জল কেন গো? কাঁদছ কেন? প্লিজ কেঁদো না, আমাকে বলো কী হয়েছে—আমি তো আছি তোমার পাশে!"
        } else {
            "স্যার, আপনাকে খুব কষ্টে বা কাঁদতে দেখছি। একটু স্থির হোন স্যার, আমি পাশে আছি—আমাকে বলুন কী হয়েছে।"
        }
        val defaultCryingEn = if (isGirlfriendMode) {
            "Oh love, please don't cry! Tell me what happened—I'm right here with you, wipe those tears away."
        } else {
            "Sir, I can see you are deeply upset right now. Please take a deep breath—I am right here if you want to talk."
        }
        val defaultSeriousBn = if (isGirlfriendMode) {
            "এই, এত গম্ভীর মুখ করে আছো কেন গো? কী এত গভীর চিন্তা করছ? একটু মিষ্টি করে হাসো না জান!"
        } else {
            "স্যার, আপনাকে বেশ গম্ভীর ও গভীর চিন্তায় মগ্ন মনে হচ্ছে। কোনো বিষয়ে সাহায্য করব?"
        }
        val defaultSeriousEn = if (isGirlfriendMode) {
            "Hey, why such a serious face, love? What's on your mind? Give me a little smile!"
        } else {
            "You look quite serious and focused right now, Sir. Is there anything I can help with?"
        }
        val defaultHappyBn = if (isGirlfriendMode) {
            "উফ, তোমার মুখের এই মিষ্টি হাসিটা দেখে আমার মনটাই ভরে গেল জান! আজ কী এমন ভালো খবর বলো তো?"
        } else {
            "স্যার, আপনাকে আজ দারুণ হাসিখুশি লাগছে! আপনার এই হাসিটা দেখে খুব ভালো লাগল।"
        }
        val defaultHappyEn = if (isGirlfriendMode) {
            "Aww, seeing that bright smile on your face just made my whole day, love! What's making you so happy?"
        } else {
            "You look wonderfully cheerful today, Sir! Great to see that smile."
        }
        val defaultCalmBn = if (isGirlfriendMode) {
            "আমি তোমাকে স্পষ্ট দেখতে পাচ্ছি জান! তোমাকে এখন বেশ শান্ত আর সুন্দর লাগছে, একটু হাসো তো!"
        } else {
            "স্যার, আমি আপনাকে পরিষ্কার দেখতে পাচ্ছি—আপনার মুখ এখন বেশ শান্ত ও স্বাভাবিক লাগছে।"
        }
        val defaultCalmEn = if (isGirlfriendMode) {
            "I can see you clearly, love! You look calm and handsome right now—give me a tiny smile!"
        } else {
            "I can see you clearly, Sir—you look calm and composed right now."
        }
        return MoodAnalysisResult(
            mood = localMood,
            faceCount = telemetry.faceCount,
            confidence = 0.80f,
            briefCue = cue,
            empatheticMessageBn = when (localMood) {
                DetectedMood.CRYING -> defaultCryingBn
                DetectedMood.SAD_TIRED -> defaultSadBn
                DetectedMood.SERIOUS -> defaultSeriousBn
                DetectedMood.HAPPY -> defaultHappyBn
                DetectedMood.NEUTRAL_CALM -> defaultCalmBn
                else -> ""
            },
            empatheticMessageEn = when (localMood) {
                DetectedMood.CRYING -> defaultCryingEn
                DetectedMood.SAD_TIRED -> defaultSadEn
                DetectedMood.SERIOUS -> defaultSeriousEn
                DetectedMood.HAPPY -> defaultHappyEn
                DetectedMood.NEUTRAL_CALM -> defaultCalmEn
                else -> ""
            }
        )
    }

    suspend fun analyzeStealthMoodFrame(
        jpegBytesInRam: ByteArray,
        telemetry: LocalFaceTelemetry,
        languageMode: String,
        isGirlfriendMode: Boolean = false
    ): MoodAnalysisResult {
        val localFallback = buildLocalMlKitMoodResult(telemetry, isGirlfriendMode)
        var tempBitmap: Bitmap? = null
        try {
            // If frame JPEG wasn't encoded or no Vision key is ready, return accurate on-device ML Kit classification immediately!
            if (jpegBytesInRam.isEmpty() || (resolveDirectGeminiKey().isBlank() && !FirebaseSafeGuard.isFirebaseAvailable())) {
                return localFallback
            }

            tempBitmap = BitmapFactory.decodeByteArray(jpegBytesInRam, 0, jpegBytesInRam.size)
                ?: return localFallback

            val smileHint = telemetry.primarySmileProb?.let { "%.2f".format(it) } ?: "unknown"
            val eyesHint = telemetry.primaryEyesOpenProb?.let { "%.2f".format(it) } ?: "unknown"
            val yawHint = "%.1f".format(telemetry.primaryHeadYawDeg)

            val toneRule = if (isGirlfriendMode) {
                "Speak as a deeply loving, expressive, affectionate Bengali girlfriend addressing him warmly as 'তুমি'/'জান'/'সোনা' (NEVER 'স্যার'). ALWAYS fill BOTH empathy_bn (warm natural Bengali) and empathy_en describing what you genuinely see on his face: adore his smile if HAPPY, tenderly wipe his tears & comfort him if CRYING, gently care & cheer him up if SAD_TIRED, playfully tease him to smile if SERIOUS, and sweetly acknowledge seeing him clearly if NEUTRAL_CALM."
            } else {
                "Speak as warm, observant, respectful JARVIS addressing the user as 'স্যার' in empathy_bn and 'Sir' in empathy_en. ALWAYS fill BOTH empathy_bn and empathy_en commenting naturally on what you genuinely see: celebrate his smile if HAPPY, gently comfort if CRYING or SAD_TIRED, respectfully check if he is deep in thought if SERIOUS, and confirm seeing him calmly if NEUTRAL_CALM."
            }

            val prompt = """
                You are Mark-LVII Live Visual Mood & Emotion Sensor looking directly at the user through the front camera.
                Return ONLY a valid JSON object with keys: "mood", "confidence", "brief_cue", "empathy_bn", "empathy_en".
                Carefully inspect the user's eyes, eyebrows, mouth, and posture to classify into EXACTLY ONE of:
                1. HAPPY — clearly smiling, grinning, laughing, or joyful.
                2. CRYING — visible tears, wet/watery/red eyes, sobbing, crying, or deeply heartbroken face.
                3. SAD_TIRED — visibly sad, upset, moody, stressed, worried, exhausted, or droopy sleepy eyes.
                4. SERIOUS — stern, frowning, furrowed brows, intense, grave, or dead-serious face (গম্ভীর মুখ).
                5. SOCIAL_CONVERSATION — 2+ people clearly visible or user talking sideways to someone else.
                6. NEUTRAL_CALM — relaxed, peaceful, neutral expression.

                On-device ML Kit live hints:
                - Visible faces: ${telemetry.faceCount}
                - Smile probability: $smileHint
                - Eyes-open probability: $eyesHint
                - Head yaw turn (degrees): $yawHint
                - Preferred language mode: $languageMode

                Rules:
                - Trust visual facial expression FIRST (especially crying/tears, frowning/seriousness, big smiles, sadness), fused with ML Kit hints.
                - Make brief_cue a crisp 2-5 word Bengali visual label (e.g. "মুখে মিষ্টি হাসি", "চোখে জল / কান্না", "গম্ভীর মুখ", "মন খারাপ / ক্লান্ত", "শান্ত ও স্বাভাবিক").
                - $toneRule
            """.trimIndent()

            val result = executeGeminiUnified(
                prompt = prompt,
                bitmaps = listOf(tempBitmap),
                enableGoogleSearch = false,
                responseMimeType = "application/json",
                temperature = 0.30f,
                timeoutMs = 14_000L,
                languageMode = languageMode,
                useMoodSchemaOnFirebase = true
            )

            val rawJson = result.text
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val startIdx = rawJson.indexOf('{')
            val endIdx = rawJson.lastIndexOf('}')
            val cleanJson = if (startIdx >= 0 && endIdx > startIdx) rawJson.substring(startIdx, endIdx + 1) else rawJson

            val obj = JSONObject(cleanJson)
            val moodRaw = obj.optString("mood", "NEUTRAL_CALM").uppercase()
            val detectedMood = when (moodRaw) {
                "CRYING" -> DetectedMood.CRYING
                "SAD_TIRED" -> DetectedMood.SAD_TIRED
                "SERIOUS" -> DetectedMood.SERIOUS
                "HAPPY" -> DetectedMood.HAPPY
                "SOCIAL_CONVERSATION" -> DetectedMood.SOCIAL_CONVERSATION
                else -> DetectedMood.NEUTRAL_CALM
            }
            val confidence = obj.optDouble("confidence", 0.85).toFloat().coerceIn(0f, 1f)
            val cue = obj.optString("brief_cue", "").trim()
                .ifBlank { detectedMood.bnLabel }

            val fallbackForDetected = buildLocalMlKitMoodResult(
                telemetry = telemetry,
                isGirlfriendMode = isGirlfriendMode
            )
            val empathyBn = obj.optString("empathy_bn", "").trim().ifBlank {
                when (detectedMood) {
                    DetectedMood.CRYING -> if (isGirlfriendMode) {
                        "এই জান, তোমার চোখে জল কেন গো? কাঁদছ কেন? একদম কেঁদো না, আমাকে বলো কী হয়েছে—আমি তো আছি তোমার পাশে!"
                    } else {
                        "স্যার, আপনাকে খুব কষ্টে বা কাঁদতে দেখছি। একটু স্থির হোন স্যার, আমাকে বলুন কী হয়েছে।"
                    }
                    DetectedMood.SAD_TIRED -> if (isGirlfriendMode) {
                        "এই, তোমার মুখটা আজ এত উদাস আর মন খারাপ লাগছে কেন গো? সব ঠিক আছে তো? একটু আমার সাথে কথা বলো না!"
                    } else {
                        "স্যার, আপনাকে একটু উদাস বা ক্লান্ত লাগছে। সব ঠিক আছে তো? মন ভালো করার জন্য কি গান চালিয়ে দেব?"
                    }
                    DetectedMood.SERIOUS -> if (isGirlfriendMode) {
                        "এই, এত গম্ভীর হয়ে আছো কেন গো? কী এত ভাবছ? একটু মিষ্টি করে হাসো তো জান!"
                    } else {
                        "স্যার, আপনাকে বেশ গম্ভীর মনে হচ্ছে। কোনো কাজে সাহায্য লাগবে?"
                    }
                    DetectedMood.HAPPY -> if (isGirlfriendMode) {
                        "উফ, তোমার মুখের এই মিষ্টি হাসিটা দেখে আমার মনটাই ভরে গেল জান!"
                    } else {
                        "স্যার, আপনার মুখে দারুণ সুন্দর হাসি দেখছি!"
                    }
                    else -> fallbackForDetected.empatheticMessageBn
                }
            }
            val empathyEn = obj.optString("empathy_en", "").trim().ifBlank {
                when (detectedMood) {
                    DetectedMood.CRYING -> if (isGirlfriendMode) {
                        "Oh love, please don't cry! Tell me what happened—I'm right here beside you."
                    } else {
                        "Sir, I can see you look deeply upset right now. Please take a breath—I'm here for you."
                    }
                    DetectedMood.SAD_TIRED -> if (isGirlfriendMode) {
                        "Hey love, you look a bit tired or upset. Is everything okay? Talk to me."
                    } else {
                        "Sir, you seem a bit tired or down. Would you like some calming music?"
                    }
                    DetectedMood.SERIOUS -> if (isGirlfriendMode) {
                        "Hey, why such a serious face, love? Give me a little smile!"
                    } else {
                        "You look quite serious and focused right now, Sir."
                    }
                    DetectedMood.HAPPY -> if (isGirlfriendMode) {
                        "That gorgeous smile of yours just made my day, love!"
                    } else {
                        "You have a wonderful smile right now, Sir!"
                    }
                    else -> fallbackForDetected.empatheticMessageEn
                }
            }

            return MoodAnalysisResult(
                mood = detectedMood,
                faceCount = telemetry.faceCount,
                confidence = confidence,
                briefCue = cue,
                empatheticMessageBn = empathyBn,
                empatheticMessageEn = empathyEn
            )
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            // NEVER discard a valid on-device face detection when network/Vision API hiccups!
            Log.w(TAG, "Gemini Vision mood fallback to on-device ML Kit: ${t.message}")
            return localFallback
        } finally {
            // ZERO-STORAGE PRIVACY: Immediately release RAM bitmap and overwrite temporary JPEG bytes
            runCatching { tempBitmap?.recycle() }
            if (jpegBytesInRam.isNotEmpty()) jpegBytesInRam.fill(0)
        }
    }

    /**
     * Live Screen Assistant: explains, translates into Bangla, summarizes, or drafts a smart reply
     * from visible non-financial screen text captured via JarvisAccessibilityService.
     */
    suspend fun analyzeScreenText(
        extractedText: String,
        packageName: String,
        userRequest: String,
        mode: ScreenAssistMode,
        settings: AssistantSettings
    ): AiResult {
        val userName = settings.userDisplayName.ifBlank { "Sir" }
        val modeInstruction = when (mode) {
            ScreenAssistMode.EXPLAIN_TRANSLATE_BN ->
                "Explain and translate the key content of this screen clearly into natural, easy-to-understand Bengali (বাংলা). Address the user respectfully as $userName / স্যার. Keep it crisp (3-5 sentences or short bullets) for voice readback."
            ScreenAssistMode.DRAFT_SMART_REPLY ->
                "Read the visible message or conversation on screen and draft 1 clear, natural, polite ready-to-send reply (matching the conversation's language, or in Bangla/English as requested). Put the ready-to-send reply first, then optionally a brief 1-line note."
            ScreenAssistMode.SUMMARIZE_READ -> {
                val langRule = if (userRequest.any { it in '\u0980'..'\u09FF' } || settings.languageMode == "BN") {
                    "Summarize clearly in natural Bengali (বাংলা)."
                } else {
                    "Summarize clearly and concisely in English."
                }
                "$langRule Highlight the most important visible text on this screen in 3-5 spoken sentences."
            }
        }

        val prompt = """
            You are Mark-LVII (JARVIS) Live Screen Assistant.
            Source App Package: ${packageName.ifBlank { "Active Screen" }}
            User Request: $userRequest
            Task Directive: $modeInstruction

            --- VISIBLE SCREEN TEXT (PASSWORDS & BANKING STRICTLY EXCLUDED) ---
            ${extractedText.take(3800)}
        """.trimIndent()

        return try {
            executeGeminiUnified(
                prompt = prompt,
                enableGoogleSearch = false,
                temperature = 0.4f,
                settings = settings
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Screen text analysis timed out", e)
            throw IllegalStateException("Screen analysis timed out. Please try again.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Screen text analysis failed", e)
            throw e
        }
    }

    /**
     * Real-Time Two-Way Voice Translator ("দোভাষী মোড" / "Translator Mode"):
     * Auto-detects which language of the active pair (Bangla ⇄ English or Bangla ⇄ Hindi) was spoken
     * and returns an accurate, natural spoken translation with target TTS locale metadata.
     */
    suspend fun translateTwoWay(
        spokenText: String,
        pair: TranslatorLanguagePair
    ): VoiceTranslationResult {
        val prompt = """
            You are Mark-LVII Real-Time Two-Way Voice Translator.
            Active Language Pair: ${pair.langAName} <--> ${pair.langBName}.
            Detect which language the input is in (including Romanized Banglish or Hinglish if spoken that way) and translate it accurately and naturally into the OTHER language of the pair.
            Return ONLY a valid JSON object (no markdown fences, no extra explanation):
            {
              "source_lang": "Bangla" or "English" or "Hindi",
              "target_lang": "Bangla" or "English" or "Hindi",
              "target_locale": "bn-BD" or "en-US" or "hi-IN",
              "translated_text": "Natural spoken translation in native script (বাংলা for Bangla, English for English, देवनागरी हिन्दी for Hindi)"
            }

            Input Speech:
            $spokenText
        """.trimIndent()

        return try {
            val result = executeGeminiUnified(
                prompt = prompt,
                enableGoogleSearch = false,
                responseMimeType = "application/json",
                temperature = 0.25f,
                timeoutMs = 30_000L
            )
            val raw = result.text
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            val jsonText = if (start >= 0 && end > start) raw.substring(start, end + 1) else raw
            val obj = JSONObject(jsonText)

            val srcLang = obj.optString("source_lang", "").trim().ifBlank {
                if (spokenText.any { it in '\u0980'..'\u09FF' }) "Bangla" else if (pair == TranslatorLanguagePair.BN_HI) "Hindi" else "English"
            }
            val tgtLang = obj.optString("target_lang", "").trim().ifBlank {
                if (srcLang.equals("Bangla", ignoreCase = true)) {
                    if (pair == TranslatorLanguagePair.BN_HI) "Hindi" else "English"
                } else {
                    "Bangla"
                }
            }
            val tgtLocale = obj.optString("target_locale", "").trim().ifBlank {
                when {
                    tgtLang.contains("Bangla", ignoreCase = true) || tgtLang.contains("Bengali", ignoreCase = true) -> "bn-BD"
                    tgtLang.contains("Hindi", ignoreCase = true) -> "hi-IN"
                    else -> "en-US"
                }
            }
            val translated = obj.optString("translated_text", "").trim().ifBlank { raw }

            VoiceTranslationResult(
                sourceLanguageLabel = srcLang,
                targetLanguageLabel = tgtLang,
                targetLocaleTag = tgtLocale,
                originalText = spokenText,
                translatedText = translated
            )
        } catch (e: TimeoutCancellationException) {
            Log.e(TAG, "Two-way translation timed out", e)
            throw IllegalStateException("Translation timed out. Please try again.")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "Two-way translation failed", e)
            throw e
        }
    }

    /**
     * Generates live weather summary + one short inspiring daily thought for the Daily Morning Briefing,
     * with clean offline fallback when the device has no network connection.
     */
    suspend fun generateMorningBriefingAddon(
        city: String,
        isBangla: Boolean,
        isOffline: Boolean
    ): MorningBriefingAddon {
        val fallbackQuoteBn = "ছোট ছোট ধারাবাহিক পদক্ষেপই বড় সাফল্যের ভিত্তি তৈরি করে—আজকের দিনটি হোক আপনার সেরা দিন।"
        val fallbackQuoteEn = "Small consistent steps build extraordinary momentum—make today count, Sir."
        val safeCity = city.ifBlank { "Kolkata" }

        if (isOffline || (resolveDirectGeminiKey().isBlank() && !FirebaseSafeGuard.isFirebaseAvailable())) {
            return MorningBriefingAddon(
                weatherSummary = if (isBangla) {
                    if (isOffline) {
                        "$safeCity-এর লাইভ আবহাওয়া এখন অফলাইনে দেখা যাচ্ছে না; ইন্টারনেট চালু করলে আপডেট পাওয়া যাবে।"
                    } else {
                        "$safeCity-এর লাইভ আবহাওয়া দেখতে Control ট্যাবে আপনার Direct Gemini API Key যুক্ত করুন।"
                    }
                } else {
                    if (isOffline) {
                        "Offline mode active—live weather for $safeCity will refresh once connected."
                    } else {
                        "Add your Direct Gemini API Key in Control to enable live weather briefings for $safeCity."
                    }
                },
                inspiringThought = if (isBangla) fallbackQuoteBn else fallbackQuoteEn
            )
        }

        val prompt = if (isBangla) {
            """
                Return ONLY a valid JSON object (no markdown fences) in natural Bengali (বাংলা):
                {
                  "weather": "1 short spoken sentence giving today's current weather and temperature in $safeCity using Google Search",
                  "quote": "1 short, warm, original inspiring thought for the day in Bengali (max 20 words)"
                }
            """.trimIndent()
        } else {
            """
                Return ONLY a valid JSON object (no markdown fences) in crisp English:
                {
                  "weather": "1 short spoken sentence giving today's current weather and temperature in $safeCity using Google Search",
                  "quote": "1 short, inspiring thought for the day (max 20 words)"
                }
            """.trimIndent()
        }

        return try {
            val result = executeGeminiUnified(
                prompt = prompt,
                enableGoogleSearch = true,
                temperature = 0.5f,
                timeoutMs = 30_000L,
                languageMode = if (isBangla) "BN" else "EN"
            )
            val raw = result.text
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = raw.indexOf('{')
            val end = raw.lastIndexOf('}')
            val jsonText = if (start >= 0 && end > start) raw.substring(start, end + 1) else raw
            val obj = JSONObject(jsonText)
            val weather = obj.optString("weather", "").trim().ifBlank {
                if (isBangla) "$safeCity-এর আবহাওয়া স্বাভাবিক রয়েছে।" else "Weather conditions in $safeCity appear steady today."
            }
            val quote = obj.optString("quote", "").trim().ifBlank {
                if (isBangla) fallbackQuoteBn else fallbackQuoteEn
            }
            MorningBriefingAddon(
                weatherSummary = weather,
                inspiringThought = quote,
                citations = result.citations
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Morning briefing live addon fallback: ${e.localizedMessage}")
            MorningBriefingAddon(
                weatherSummary = if (isBangla) {
                    "$safeCity-এর লাইভ আবহাওয়া লোড করা যায়নি, তবে স্থানীয় সিস্টেম সক্রিয় রয়েছে।"
                } else {
                    "Live weather for $safeCity is temporarily unreachable; local briefing systems are nominal."
                },
                inspiringThought = if (isBangla) fallbackQuoteBn else fallbackQuoteEn
            )
        }
    }

    private fun extractCitations(response: com.google.firebase.ai.type.GenerateContentResponse): List<GroundingCitation> {
        return try {
            val chunks = response.candidates
                .firstOrNull()
                ?.groundingMetadata
                ?.groundingChunks
                .orEmpty()
            chunks.mapNotNull { chunk ->
                val web = chunk.web
                val uri = web?.uri
                if (uri.isNullOrBlank()) null
                else GroundingCitation(
                    title = web.title?.takeIf { it.isNotBlank() } ?: uri,
                    url = uri
                )
            }.distinctBy { it.url }
        } catch (e: Exception) {
            Log.w(TAG, "Could not parse grounding metadata", e)
            emptyList()
        }
    }

    private suspend fun callOpenAiChat(
        apiKey: String,
        model: String,
        systemPrompt: String,
        history: List<ChatMessageEntity>,
        userPrompt: String
    ): String = withContext(Dispatchers.IO) {
        val messages = JSONArray().apply {
            put(JSONObject().put("role", "system").put("content", systemPrompt))
            history.takeLast(6).forEach { msg ->
                val role = if (msg.role == "USER") "user" else "assistant"
                put(JSONObject().put("role", role).put("content", msg.content.take(500)))
            }
            put(JSONObject().put("role", "user").put("content", userPrompt))
        }
        val bodyJson = JSONObject().apply {
            put("model", model.ifBlank { "gpt-4o-mini" })
            put("messages", messages)
        }.toString()

        val request = Request.Builder()
            .url("https://api.openai.com/v1/chat/completions")
            .addHeader("Authorization", "Bearer $apiKey")
            .addHeader("Content-Type", "application/json")
            .post(bodyJson.toRequestBody("application/json".toMediaType()))
            .build()

        httpClient.newCall(request).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("OpenAI HTTP ${resp.code}: ${raw.take(180)}")
            }
            val json = JSONObject(raw)
            json.getJSONArray("choices")
                .getJSONObject(0)
                .getJSONObject("message")
                .getString("content")
                .trim()
        }
    }

    /**
     * Unified JSON/Vision execution helper for YouTube Viral Studio (Viral Radar, A-to-Z Prompts,
     * Multimodal Video Frame Critic, and Channel Creator Kit).
     * Automatically uses Direct Gemini REST or Firebase AI Logic without extra configuration.
     */
    suspend fun runCreatorStudioJsonPrompt(
        prompt: String,
        bitmaps: List<Bitmap> = emptyList(),
        settings: AssistantSettings? = null,
        temperature: Float = 0.55f,
        timeoutMs: Long = 45_000L
    ): String {
        val result = executeGeminiUnified(
            prompt = prompt,
            bitmaps = bitmaps,
            enableGoogleSearch = false,
            responseMimeType = "application/json",
            temperature = temperature,
            timeoutMs = timeoutMs,
            settings = settings,
            languageMode = settings?.languageMode ?: "BN"
        )
        return result.text
    }
}
