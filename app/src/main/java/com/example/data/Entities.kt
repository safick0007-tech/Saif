package com.example.data

import androidx.room.Entity
import androidx.room.PrimaryKey
import org.json.JSONArray
import org.json.JSONObject

enum class MessageRole { USER, JARVIS, SYSTEM }
enum class InteractionMode { HUD, RESEARCH, DEV, VISION, ROUTINE }
enum class MemoryCategory(val label: String) {
    PREFERENCE("Preference"),
    FACT("Fact"),
    CONTACT("Contact"),
    CONTEXT("Context")
}

enum class RoutineStepType(val label: String, val bnLabel: String) {
    WEATHER("Weather Report", "আবহাওয়া রিপোর্ট"),
    REMINDERS("Pending Reminders", "বাকি রিমাইন্ডার"),
    NEWS_BRIEFING("AI News Briefing", "সংবাদ ব্রিফিং"),
    FLASHLIGHT_ON("Flashlight ON", "ফ্ল্যাশলাইট চালু"),
    FLASHLIGHT_OFF("Flashlight OFF", "ফ্ল্যাশলাইট বন্ধ"),
    OPEN_APP("Open App", "অ্যাপ খুলুন"),
    AI_PROMPT("Custom AI Prompt", "এআই প্রম্পট")
}

enum class PluginActionType(val label: String) {
    AI_PROMPT("Custom AI Prompt"),
    WEB_SEARCH("Web Search"),
    OPEN_APP("Open App"),
    YOUTUBE_SEARCH("YouTube Search"),
    SYSTEM_ACTION("System Control")
}

enum class UndoActionType {
    NONE,
    DELETE_MEMORY,
    RESTORE_MEMORY,
    DELETE_REMINDER,
    RESTORE_REMINDER,
    TOGGLE_FLASHLIGHT
}

data class GroundingCitation(
    val title: String,
    val url: String
)

data class RoutineStep(
    val type: RoutineStepType,
    val payload: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("type", type.name)
        put("payload", payload)
    }

    companion object {
        fun listToJson(steps: List<RoutineStep>): String {
            val arr = JSONArray()
            steps.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        fun listFromJson(raw: String): List<RoutineStep> {
            return try {
                val arr = JSONArray(raw)
                (0 until arr.length()).mapNotNull { i ->
                    val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                    val typeName = obj.optString("type", RoutineStepType.AI_PROMPT.name)
                    val type = runCatching { RoutineStepType.valueOf(typeName) }
                        .getOrDefault(RoutineStepType.AI_PROMPT)
                    RoutineStep(type = type, payload = obj.optString("payload", ""))
                }
            } catch (_: Exception) {
                emptyList()
            }
        }
    }
}

object CitationSerializer {
    fun toJson(citations: List<GroundingCitation>): String {
        val arr = JSONArray()
        citations.forEach { c ->
            arr.put(JSONObject().apply {
                put("title", c.title)
                put("url", c.url)
            })
        }
        return arr.toString()
    }

    fun fromJson(raw: String): List<GroundingCitation> {
        if (raw.isBlank()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { i ->
                val obj = arr.optJSONObject(i) ?: return@mapNotNull null
                val url = obj.optString("url", "")
                if (url.isBlank()) null else GroundingCitation(
                    title = obj.optString("title", url),
                    url = url
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }
}

@Entity(tableName = "chat_messages")
data class ChatMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val role: String, // MessageRole.name
    val content: String,
    val mode: String = InteractionMode.HUD.name,
    val citationsJson: String = "[]",
    val timestamp: Long = System.currentTimeMillis()
)

@Entity(tableName = "memory_vault")
data class MemoryEntryEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val category: String = MemoryCategory.FACT.name,
    val memoryKey: String,
    val memoryValue: String,
    val source: String = "Manual",
    val updatedAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "reminders")
data class ReminderEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,
    val note: String = "",
    val triggerAtMillis: Long,
    val isCompleted: Boolean = false,
    val isAlarm: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "routines")
data class RoutineEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val triggerPhrase: String,
    val stepsJson: String,
    val isEnabled: Boolean = true,
    val lastRunAt: Long = 0L
)

@Entity(tableName = "plugin_commands")
data class PluginCommandEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val name: String,
    val triggerPhrase: String,
    val actionType: String = PluginActionType.AI_PROMPT.name,
    val payload: String,
    val isEnabled: Boolean = true,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "action_logs")
data class ActionLogEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val moduleName: String,
    val description: String,
    val undoType: String = UndoActionType.NONE.name,
    val undoPayload: String = "",
    val canUndo: Boolean = false,
    val isUndone: Boolean = false,
    val timestamp: Long = System.currentTimeMillis()
)

enum class ScheduledPhotoStatus(val label: String) {
    PENDING("Scheduled"),
    WAITING_FOR_UNLOCK("Waiting for Unlock"),
    SENDING("Sending"),
    COMPLETED("Completed"),
    FAILED("Failed"),
    CANCELLED("Cancelled")
}

@Entity(tableName = "scheduled_photo_jobs")
data class ScheduledPhotoJobEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val photoPathsJson: String, // JSON array of app-owned local file paths served via FileProvider
    val targetPackagesJson: String, // JSON array of Android package names (WhatsApp, Telegram, Instagram, Facebook, Messenger, etc.)
    val recipientName: String = "",
    val caption: String = "",
    val scheduledAtMillis: Long,
    val status: String = ScheduledPhotoStatus.PENDING.name,
    val lastStatusNote: String = "",
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "yt_viral_messages")
data class YouTubeViralMessageEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val messageType: String, // ViralMessageType.name
    val headline: String,
    val summaryBn: String,
    val bodyDetailBn: String,
    val topicQuery: String = "",
    val payloadJson: String = "",
    val isRead: Boolean = false,
    val isFromAutoRadar: Boolean = false,
    val createdAt: Long = System.currentTimeMillis()
)

@Entity(tableName = "yt_scheduled_uploads")
data class YouTubeScheduledUploadEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val videoUriString: String = "",
    val videoDisplayName: String = "",
    val title: String,
    val description: String = "",
    val tagsCsv: String = "",
    val videoFormat: String = "SHORTS", // SHORTS or LONG
    val visibilityMode: String = "SCHEDULED", // SCHEDULED or UNLISTED
    val scheduledAtMillis: Long,
    val peakTimeReasonBn: String = "",
    val status: String = "SCHEDULED", // SCHEDULED, READY, PUBLISHED
    val createdAt: Long = System.currentTimeMillis()
)

data class AssistantSettings(
    val wakeWord: String = "Hey Jarvis",
    val handsFreeEnabled: Boolean = false,
    val lockScreenListeningEnabled: Boolean = false, // Defaults OFF on fresh install
    val voiceCallAnswerEnabled: Boolean = true,
    val autoSpeakerphoneOnVoiceAnswer: Boolean = false,
    val localAudioPlayerMode: String = "EXTERNAL", // EXTERNAL (Default) or BUILTIN_HUD
    val moodSensorEnabled: Boolean = false, // Stealth Mood & Empathy Sensor defaults OFF
    val moodSampleIntervalSec: Int = 25, // Configurable 20-30s+ sampling interval
    val moodCheckInCooldownMin: Int = 10, // Anti-spam cooldown (default 10 min)
    val languageMode: String = "AUTO", // AUTO, EN, BN
    val ttsEnabled: Boolean = true,
    val ttsPitch: Float = 0.78f,
    val ttsSpeed: Float = 0.94f,
    val cinematicFilterEnabled: Boolean = true,
    val avatarMode: Boolean = true, // Shows holographic face beneath/with Arc Reactor
    val avatarFullFocus: Boolean = false,
    val confirmSensitiveActions: Boolean = true,
    val userDisplayName: String = "সফিক", // Default user display name for personalized voice alerts
    val overrideSilentForScheduledAlerts: Boolean = true, // Route lock-screen unlock alert via USAGE_ALARM
    val smartNotificationReaderEnabled: Boolean = false, // Hands-free notification reader defaults OFF
    val userCity: String = "Bongaon",
    val llmProvider: String = "GEMINI_DIRECT", // GEMINI_DIRECT (Direct REST / Auto), GEMINI_FIREBASE, or OPENAI_CUSTOM
    val ttsProvider: String = "GEMINI_STUDIO", // GEMINI_STUDIO (Native Gemini Voice) or ANDROID_NATIVE
    val geminiApiKey: String = "", // Direct Gemini API key (permanently stored, zero Firebase dependency)
    val directGeminiModel: String = "gemini-3.8-flash", // Primary chat model (auto-fallback to gemini-2.5-flash-lite on 429)
    val geminiKeyVerified: Boolean = false, // Persisted green "Verified" badge status for Gemini key
    val groqApiKeys: String = "", // Optional comma-separated Groq API keys for ultra-fast llama-3.3-70b-versatile chat
    val openAiApiKey: String = "",
    val openAiModel: String = "gpt-4o-mini",
    val selectedThemeModelId: String = "CLASSIC_JARVIS", // 1 of 7 animated models
    val voiceGenderMode: String = "AUTO", // AUTO (Auto Match Theme), MALE, FEMALE
    val geminiVoiceOverride: String = "", // Blank = Auto Match Theme; or manual Gemini voice name (Kore, Charon, etc.)
    val assistantPersonality: String = "FRIENDLY", // FRIENDLY, FUNNY, COMPANION, NORMAL, PROFESSIONAL
    val androidTtsFallbackEnabled: Boolean = false, // Built-in robotic Android TTS disabled by default
    val liveSoulVoicePreset: String = "Charon", // Synced with active theme Gemini voice
    val liveSoulAmbientPiano: Boolean = false,
    val liveSoulNoiseGateThreshold: Float = 0f, // Mic Noise Gate RMS threshold (0f = OFF / Ultra-Sensitive default)
    val backgroundWakeWordEnabled: Boolean = false, // Background & Screen-Off "Hey Jarvis" Wake-Word Service (default OFF)
    val autoStartLiveSoulOnOpen: Boolean = true, // Silently connect Live Soul on HUD open (default ON)
    val holographicArchCaptionsEnabled: Boolean = true, // Glossy Curved Holographic Live Captions (Default ON)
    val holographicCaptionSizeSp: Float = 13.5f, // Small (11sp) to Medium (16sp)
    val girlfriendSpokenEnglishEnabled: Boolean = true, // Built-in loving Bengali-to-English Spoken English teacher inside Girlfriend Mode
    val spokenEnglishLevel: Int = 1, // Current mastery level (1..12)
    val spokenEnglishTurnsInLevel: Int = 0, // Completed practice turns in current level (0..4)
    val spokenEnglishMasteredCount: Int = 0, // Total English speaking turns practiced
    val ownerVoiceLockEnabled: Boolean = false, // Only respond to enrolled owner's biometric voiceprint
    val ownerVoiceStrictness: Float = 0.55f, // 0f = Normal, 0.55f = Balanced, 1f = Strict
    val mediaSpeakerShieldEnabled: Boolean = true, // Block YouTube / songs / phone speaker audio from triggering mic
    val pilotSmoothWakeGuardEnabled: Boolean = true, // Smooth acoustic voice-gate + optional wake guard so Full Pilot mic never flickers on/off
    val excludedAccessibilityPackages: Set<String> = emptySet()
)
