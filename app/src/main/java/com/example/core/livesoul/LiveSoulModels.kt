package com.example.core.livesoul

import com.example.core.mood.DetectedMood

/**
 * Runtime lifecycle state of the Gemini Multimodal Live Native Audio session.
 */
enum class LiveSoulStatus {
    IDLE,
    CONNECTING,
    LISTENING,
    SPEAKING,
    PAUSED,
    ERROR
}

/**
 * Expressive male voice presets supported by Firebase AI Logic Gemini Live API.
 */
enum class LiveSoulVoicePreset(
    val voiceId: String,
    val titleEn: String,
    val subtitleBn: String
) {
    CHARON(
        voiceId = "Charon",
        titleEn = "Charon (Deep & Calm)",
        subtitleBn = "গভীর, শান্ত ও পরিশীলিত জার্ভিস কণ্ঠ"
    ),
    FENRIR(
        voiceId = "Fenrir",
        titleEn = "Fenrir (Warm & Expressive)",
        subtitleBn = "উষ্ণ, আবেগময় ও দরদী কণ্ঠ"
    ),
    PUCK(
        voiceId = "Puck",
        titleEn = "Puck (Lively & Witty)",
        subtitleBn = "প্রাণবন্ত, রসিক ও বন্ধুত্বপূর্ণ কণ্ঠ"
    );

    companion object {
        fun fromId(id: String): LiveSoulVoicePreset =
            entries.firstOrNull { it.voiceId.equals(id, ignoreCase = true) } ?: CHARON
    }
}

/**
 * Live UI state exposed to the JARVIS HUD, Arc Reactor, and Holographic Avatar.
 */
data class LiveSoulUiState(
    val isActive: Boolean = false,
    val status: LiveSoulStatus = LiveSoulStatus.IDLE,
    val voicePreset: String = LiveSoulVoicePreset.CHARON.voiceId,
    val ambientPianoEnabled: Boolean = false,
    val moodContext: DetectedMood? = null,
    val outputAmplitude: Float = 0f,
    val inputAmplitude: Float = 0f,
    val isUserVoiceDetected: Boolean = false,
    val isAwaitingReply: Boolean = false,
    val isLowBandwidthMode: Boolean = false,
    val liveUserTranscript: String = "",
    val liveJarvisTranscript: String = "",
    val statusDetail: String = "Standby",
    val errorMessage: String? = null
)
