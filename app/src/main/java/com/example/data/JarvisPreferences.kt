package com.example.data

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.jarvisDataStore: DataStore<Preferences> by preferencesDataStore(
    name = "mark_lvii_preferences"
)

class JarvisPreferences(private val context: Context) {

    private object Keys {
        val WAKE_WORD = stringPreferencesKey("wake_word")
        val HANDS_FREE = booleanPreferencesKey("hands_free_enabled")
        val LOCK_SCREEN_LISTENING = booleanPreferencesKey("lock_screen_listening_enabled")
        val VOICE_CALL_ANSWER = booleanPreferencesKey("voice_call_answer_enabled")
        val AUTO_SPEAKERPHONE_ON_ANSWER = booleanPreferencesKey("auto_speakerphone_on_answer")
        val LOCAL_AUDIO_PLAYER_MODE = stringPreferencesKey("local_audio_player_mode")
        val MOOD_SENSOR_ENABLED = booleanPreferencesKey("mood_sensor_enabled")
        val MOOD_SAMPLE_INTERVAL_SEC = intPreferencesKey("mood_sample_interval_sec")
        val MOOD_CHECKIN_COOLDOWN_MIN = intPreferencesKey("mood_checkin_cooldown_min")
        val LANGUAGE_MODE = stringPreferencesKey("language_mode")
        val TTS_ENABLED = booleanPreferencesKey("tts_enabled")
        val TTS_PITCH = floatPreferencesKey("tts_pitch")
        val TTS_SPEED = floatPreferencesKey("tts_speed")
        val CINEMATIC_FILTER_ENABLED = booleanPreferencesKey("cinematic_filter_enabled")
        val AVATAR_MODE = booleanPreferencesKey("avatar_mode")
        val AVATAR_FULL_FOCUS = booleanPreferencesKey("avatar_full_focus")
        val CONFIRM_SENSITIVE = booleanPreferencesKey("confirm_sensitive_actions")
        val USER_DISPLAY_NAME = stringPreferencesKey("user_display_name")
        val OVERRIDE_SILENT_SCHEDULED_ALERTS = booleanPreferencesKey("override_silent_scheduled_alerts")
        val SMART_NOTIFICATION_READER_ENABLED = booleanPreferencesKey("smart_notification_reader_enabled")
        val USER_CITY = stringPreferencesKey("user_city")
        val LLM_PROVIDER = stringPreferencesKey("llm_provider")
        val TTS_PROVIDER = stringPreferencesKey("tts_provider")
        val GEMINI_API_KEY = stringPreferencesKey("gemini_api_key")
        val DIRECT_GEMINI_MODEL = stringPreferencesKey("direct_gemini_model")
        val GEMINI_KEY_VERIFIED = booleanPreferencesKey("gemini_key_verified")
        val GROQ_API_KEYS = stringPreferencesKey("groq_api_keys")
        val OPENAI_API_KEY = stringPreferencesKey("openai_api_key")
        val OPENAI_MODEL = stringPreferencesKey("openai_model")
        val SELECTED_THEME_MODEL_ID = stringPreferencesKey("selected_theme_model_id")
        val VOICE_GENDER_MODE = stringPreferencesKey("voice_gender_mode")
        val GEMINI_VOICE_OVERRIDE = stringPreferencesKey("gemini_voice_override")
        val ASSISTANT_PERSONALITY = stringPreferencesKey("assistant_personality")
        val ANDROID_TTS_FALLBACK_ENABLED = booleanPreferencesKey("android_tts_fallback_enabled")
        val LIVE_SOUL_VOICE_PRESET = stringPreferencesKey("live_soul_voice_preset")
        val LIVE_SOUL_AMBIENT_PIANO = booleanPreferencesKey("live_soul_ambient_piano")
        val LIVE_SOUL_NOISE_GATE_THRESHOLD_V2 = floatPreferencesKey("live_soul_noise_gate_threshold_v2")
        val BACKGROUND_WAKE_WORD_ENABLED = booleanPreferencesKey("background_wake_word_enabled")
        val AUTO_START_LIVE_SOUL_ON_OPEN = booleanPreferencesKey("auto_start_live_soul_on_open")
        val HOLOGRAPHIC_ARCH_CAPTIONS_ENABLED = booleanPreferencesKey("holographic_arch_captions_enabled")
        val HOLOGRAPHIC_CAPTION_SIZE_SP = floatPreferencesKey("holographic_caption_size_sp")
        val GIRLFRIEND_SPOKEN_ENGLISH_ENABLED = booleanPreferencesKey("girlfriend_spoken_english_enabled")
        val SPOKEN_ENGLISH_LEVEL = intPreferencesKey("spoken_english_level")
        val SPOKEN_ENGLISH_TURNS_IN_LEVEL = intPreferencesKey("spoken_english_turns_in_level")
        val SPOKEN_ENGLISH_MASTERED_COUNT = intPreferencesKey("spoken_english_mastered_count")
        val OWNER_VOICE_LOCK_ENABLED = booleanPreferencesKey("owner_voice_lock_enabled")
        val OWNER_VOICE_STRICTNESS = floatPreferencesKey("owner_voice_strictness")
        val MEDIA_SPEAKER_SHIELD_ENABLED = booleanPreferencesKey("media_speaker_shield_enabled")
        val PILOT_SMOOTH_WAKE_GUARD_ENABLED = booleanPreferencesKey("pilot_smooth_wake_guard_enabled")
        val EXCLUDED_ACCESSIBILITY_PACKAGES = stringSetPreferencesKey("excluded_accessibility_packages")
    }

    private fun normalizeTtsProvider(raw: String?): String = when (raw?.trim()?.uppercase()) {
        "ANDROID_NATIVE" -> "ANDROID_NATIVE"
        else -> "GEMINI_STUDIO"
    }

    private fun readSettings(prefs: Preferences): AssistantSettings {
        return AssistantSettings(
            wakeWord = prefs[Keys.WAKE_WORD] ?: "Hey Jarvis",
            handsFreeEnabled = prefs[Keys.HANDS_FREE] ?: false,
            lockScreenListeningEnabled = prefs[Keys.LOCK_SCREEN_LISTENING] ?: false,
            voiceCallAnswerEnabled = prefs[Keys.VOICE_CALL_ANSWER] ?: true,
            autoSpeakerphoneOnVoiceAnswer = prefs[Keys.AUTO_SPEAKERPHONE_ON_ANSWER] ?: false,
            localAudioPlayerMode = prefs[Keys.LOCAL_AUDIO_PLAYER_MODE] ?: "EXTERNAL",
            moodSensorEnabled = prefs[Keys.MOOD_SENSOR_ENABLED] ?: false,
            moodSampleIntervalSec = (prefs[Keys.MOOD_SAMPLE_INTERVAL_SEC] ?: 25).coerceIn(15, 120),
            moodCheckInCooldownMin = (prefs[Keys.MOOD_CHECKIN_COOLDOWN_MIN] ?: 10).coerceIn(2, 60),
            languageMode = prefs[Keys.LANGUAGE_MODE] ?: "AUTO",
            ttsEnabled = prefs[Keys.TTS_ENABLED] ?: true,
            ttsPitch = prefs[Keys.TTS_PITCH] ?: 0.78f,
            ttsSpeed = prefs[Keys.TTS_SPEED] ?: 0.94f,
            cinematicFilterEnabled = prefs[Keys.CINEMATIC_FILTER_ENABLED] ?: true,
            avatarMode = prefs[Keys.AVATAR_MODE] ?: true,
            avatarFullFocus = prefs[Keys.AVATAR_FULL_FOCUS] ?: false,
            confirmSensitiveActions = prefs[Keys.CONFIRM_SENSITIVE] ?: true,
            userDisplayName = prefs[Keys.USER_DISPLAY_NAME]?.takeIf { it.isNotBlank() } ?: "সফিক",
            overrideSilentForScheduledAlerts = prefs[Keys.OVERRIDE_SILENT_SCHEDULED_ALERTS] ?: true,
            smartNotificationReaderEnabled = prefs[Keys.SMART_NOTIFICATION_READER_ENABLED] ?: false,
            userCity = prefs[Keys.USER_CITY] ?: "Bongaon",
            llmProvider = prefs[Keys.LLM_PROVIDER] ?: "GEMINI_DIRECT",
            ttsProvider = normalizeTtsProvider(prefs[Keys.TTS_PROVIDER]),
            geminiApiKey = (prefs[Keys.GEMINI_API_KEY] ?: "").trim()
                .ifBlank { PermanentKeyStore.getGeminiApiKey(context) },
            directGeminiModel = prefs[Keys.DIRECT_GEMINI_MODEL]
                ?.trim()
                ?.removePrefix("models/")
                ?.trim()
                ?.takeIf {
                    it.isNotBlank() && !com.example.core.ai.DirectGeminiRestClient.isDeprecatedModel(it)
                }
                ?: PermanentKeyStore.getDirectGeminiModel(context),
            geminiKeyVerified = (prefs[Keys.GEMINI_KEY_VERIFIED] ?: PermanentKeyStore.isGeminiKeyVerified(context)) &&
                ((prefs[Keys.GEMINI_API_KEY] ?: "").trim().ifBlank { PermanentKeyStore.getGeminiApiKey(context) }).isNotBlank(),
            groqApiKeys = prefs[Keys.GROQ_API_KEYS]?.trim().orEmpty(),
            openAiApiKey = prefs[Keys.OPENAI_API_KEY] ?: "",
            openAiModel = prefs[Keys.OPENAI_MODEL] ?: "gpt-4o-mini",
            selectedThemeModelId = prefs[Keys.SELECTED_THEME_MODEL_ID] ?: "CLASSIC_JARVIS",
            voiceGenderMode = prefs[Keys.VOICE_GENDER_MODE] ?: "AUTO",
            geminiVoiceOverride = prefs[Keys.GEMINI_VOICE_OVERRIDE]?.trim().orEmpty(),
            assistantPersonality = prefs[Keys.ASSISTANT_PERSONALITY]?.takeIf { it.isNotBlank() } ?: "FRIENDLY",
            androidTtsFallbackEnabled = prefs[Keys.ANDROID_TTS_FALLBACK_ENABLED] ?: false,
            liveSoulVoicePreset = prefs[Keys.LIVE_SOUL_VOICE_PRESET] ?: "Charon",
            liveSoulAmbientPiano = prefs[Keys.LIVE_SOUL_AMBIENT_PIANO] ?: false,
            liveSoulNoiseGateThreshold = (prefs[Keys.LIVE_SOUL_NOISE_GATE_THRESHOLD_V2] ?: 0f).coerceIn(0f, 0.16f),
            backgroundWakeWordEnabled = prefs[Keys.BACKGROUND_WAKE_WORD_ENABLED] ?: false,
            autoStartLiveSoulOnOpen = prefs[Keys.AUTO_START_LIVE_SOUL_ON_OPEN] ?: true,
            holographicArchCaptionsEnabled = prefs[Keys.HOLOGRAPHIC_ARCH_CAPTIONS_ENABLED] ?: true,
            holographicCaptionSizeSp = (prefs[Keys.HOLOGRAPHIC_CAPTION_SIZE_SP] ?: 13.5f).coerceIn(11f, 16f),
            girlfriendSpokenEnglishEnabled = prefs[Keys.GIRLFRIEND_SPOKEN_ENGLISH_ENABLED] ?: true,
            spokenEnglishLevel = (prefs[Keys.SPOKEN_ENGLISH_LEVEL] ?: 1).coerceIn(1, 12),
            spokenEnglishTurnsInLevel = (prefs[Keys.SPOKEN_ENGLISH_TURNS_IN_LEVEL] ?: 0).coerceIn(0, 10),
            spokenEnglishMasteredCount = (prefs[Keys.SPOKEN_ENGLISH_MASTERED_COUNT] ?: 0).coerceAtLeast(0),
            ownerVoiceLockEnabled = prefs[Keys.OWNER_VOICE_LOCK_ENABLED] ?: false,
            ownerVoiceStrictness = (prefs[Keys.OWNER_VOICE_STRICTNESS] ?: 0.55f).coerceIn(0.25f, 0.85f),
            mediaSpeakerShieldEnabled = prefs[Keys.MEDIA_SPEAKER_SHIELD_ENABLED] ?: true,
            pilotSmoothWakeGuardEnabled = prefs[Keys.PILOT_SMOOTH_WAKE_GUARD_ENABLED] ?: true,
            excludedAccessibilityPackages = prefs[Keys.EXCLUDED_ACCESSIBILITY_PACKAGES] ?: emptySet()
        )
    }

    val settingsFlow: Flow<AssistantSettings> = context.jarvisDataStore.data.map { prefs ->
        readSettings(prefs)
    }

    suspend fun updateSettings(transform: (AssistantSettings) -> AssistantSettings) {
        context.jarvisDataStore.edit { prefs ->
            val current = readSettings(prefs)
            val updated = transform(current)
            prefs[Keys.WAKE_WORD] = updated.wakeWord.ifBlank { "Hey Jarvis" }
            prefs[Keys.HANDS_FREE] = updated.handsFreeEnabled
            prefs[Keys.LOCK_SCREEN_LISTENING] = updated.lockScreenListeningEnabled
            prefs[Keys.VOICE_CALL_ANSWER] = updated.voiceCallAnswerEnabled
            prefs[Keys.AUTO_SPEAKERPHONE_ON_ANSWER] = updated.autoSpeakerphoneOnVoiceAnswer
            prefs[Keys.LOCAL_AUDIO_PLAYER_MODE] = updated.localAudioPlayerMode
            prefs[Keys.MOOD_SENSOR_ENABLED] = updated.moodSensorEnabled
            prefs[Keys.MOOD_SAMPLE_INTERVAL_SEC] = updated.moodSampleIntervalSec.coerceIn(15, 120)
            prefs[Keys.MOOD_CHECKIN_COOLDOWN_MIN] = updated.moodCheckInCooldownMin.coerceIn(2, 60)
            prefs[Keys.LANGUAGE_MODE] = updated.languageMode
            prefs[Keys.TTS_ENABLED] = updated.ttsEnabled
            prefs[Keys.TTS_PITCH] = updated.ttsPitch.coerceIn(0.5f, 2.0f)
            prefs[Keys.TTS_SPEED] = updated.ttsSpeed.coerceIn(0.5f, 2.0f)
            prefs[Keys.CINEMATIC_FILTER_ENABLED] = updated.cinematicFilterEnabled
            prefs[Keys.AVATAR_MODE] = updated.avatarMode
            prefs[Keys.AVATAR_FULL_FOCUS] = updated.avatarFullFocus
            prefs[Keys.CONFIRM_SENSITIVE] = updated.confirmSensitiveActions
            prefs[Keys.USER_DISPLAY_NAME] = updated.userDisplayName.trim().ifBlank { "সফিক" }
            prefs[Keys.OVERRIDE_SILENT_SCHEDULED_ALERTS] = updated.overrideSilentForScheduledAlerts
            prefs[Keys.SMART_NOTIFICATION_READER_ENABLED] = updated.smartNotificationReaderEnabled
            prefs[Keys.USER_CITY] = updated.userCity.ifBlank { "Bongaon" }
            prefs[Keys.LLM_PROVIDER] = updated.llmProvider
            prefs[Keys.TTS_PROVIDER] = normalizeTtsProvider(updated.ttsProvider)
            val cleanGeminiKey = com.example.core.ai.GeminiKeyRotator.normalizeStorageString(updated.geminiApiKey)
            val cleanGeminiModel = updated.directGeminiModel
                .trim()
                .removePrefix("models/")
                .trim()
                .takeIf {
                    it.isNotBlank() && !com.example.core.ai.DirectGeminiRestClient.isDeprecatedModel(it)
                }
                ?: "gemini-3.8-flash"
            val effectiveVerified = updated.geminiKeyVerified && cleanGeminiKey.isNotBlank()
            prefs[Keys.GEMINI_API_KEY] = cleanGeminiKey
            prefs[Keys.DIRECT_GEMINI_MODEL] = cleanGeminiModel
            prefs[Keys.GEMINI_KEY_VERIFIED] = effectiveVerified
            PermanentKeyStore.saveGeminiConfig(
                context = context,
                apiKey = cleanGeminiKey,
                modelName = cleanGeminiModel,
                verified = effectiveVerified
            )
            com.example.core.ai.GeminiKeyRotator.syncFromRaw(cleanGeminiKey)
            prefs[Keys.GROQ_API_KEYS] = updated.groqApiKeys.trim()
            prefs[Keys.OPENAI_API_KEY] = updated.openAiApiKey.trim()
            prefs[Keys.OPENAI_MODEL] = updated.openAiModel.ifBlank { "gpt-4o-mini" }
            prefs[Keys.SELECTED_THEME_MODEL_ID] = updated.selectedThemeModelId.ifBlank { "CLASSIC_JARVIS" }
            prefs[Keys.VOICE_GENDER_MODE] = updated.voiceGenderMode.ifBlank { "AUTO" }
            prefs[Keys.GEMINI_VOICE_OVERRIDE] = updated.geminiVoiceOverride.trim()
            prefs[Keys.ASSISTANT_PERSONALITY] = updated.assistantPersonality.ifBlank { "FRIENDLY" }
            prefs[Keys.ANDROID_TTS_FALLBACK_ENABLED] = updated.androidTtsFallbackEnabled
            prefs[Keys.LIVE_SOUL_VOICE_PRESET] = updated.liveSoulVoicePreset.ifBlank { "Charon" }
            prefs[Keys.LIVE_SOUL_AMBIENT_PIANO] = updated.liveSoulAmbientPiano
            prefs[Keys.LIVE_SOUL_NOISE_GATE_THRESHOLD_V2] = updated.liveSoulNoiseGateThreshold.coerceIn(0f, 0.16f)
            prefs[Keys.BACKGROUND_WAKE_WORD_ENABLED] = updated.backgroundWakeWordEnabled
            prefs[Keys.AUTO_START_LIVE_SOUL_ON_OPEN] = updated.autoStartLiveSoulOnOpen
            prefs[Keys.HOLOGRAPHIC_ARCH_CAPTIONS_ENABLED] = updated.holographicArchCaptionsEnabled
            prefs[Keys.HOLOGRAPHIC_CAPTION_SIZE_SP] = updated.holographicCaptionSizeSp.coerceIn(11f, 16f)
            prefs[Keys.GIRLFRIEND_SPOKEN_ENGLISH_ENABLED] = updated.girlfriendSpokenEnglishEnabled
            prefs[Keys.SPOKEN_ENGLISH_LEVEL] = updated.spokenEnglishLevel.coerceIn(1, 12)
            prefs[Keys.SPOKEN_ENGLISH_TURNS_IN_LEVEL] = updated.spokenEnglishTurnsInLevel.coerceIn(0, 10)
            prefs[Keys.SPOKEN_ENGLISH_MASTERED_COUNT] = updated.spokenEnglishMasteredCount.coerceAtLeast(0)
            prefs[Keys.OWNER_VOICE_LOCK_ENABLED] = updated.ownerVoiceLockEnabled
            prefs[Keys.OWNER_VOICE_STRICTNESS] = updated.ownerVoiceStrictness.coerceIn(0.25f, 0.85f)
            prefs[Keys.MEDIA_SPEAKER_SHIELD_ENABLED] = updated.mediaSpeakerShieldEnabled
            prefs[Keys.PILOT_SMOOTH_WAKE_GUARD_ENABLED] = updated.pilotSmoothWakeGuardEnabled
            prefs[Keys.EXCLUDED_ACCESSIBILITY_PACKAGES] = updated.excludedAccessibilityPackages
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .toSet()
        }
    }
}
