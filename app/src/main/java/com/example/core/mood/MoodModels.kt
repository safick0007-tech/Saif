package com.example.core.mood

/**
 * High-level mood and social context categories detected by the
 * Mark-LVII Stealth Mood & Empathy Sensor (ML Kit + Gemini Vision).
 */
enum class DetectedMood(
    val hudBadge: String,
    val bnLabel: String,
    val enLabel: String
) {
    STANDBY("MOOD: STANDBY", "স্ট্যান্ডবাই", "Standby"),
    NO_FACE("MOOD: NO FACE", "মুখ দেখা যাচ্ছে না", "No Face Visible"),
    NEUTRAL_CALM("MOOD: CALM", "শান্ত / স্বাভাবিক", "Calm / Focused"),
    HAPPY("MOOD: HAPPY", "হাসিখুশি 😊", "Happy / Smiling"),
    SERIOUS("MOOD: SERIOUS", "গম্ভীর মুখ 😐", "Serious / Stern"),
    SAD_TIRED("MOOD: LOW", "মন খারাপ / ক্লান্ত 😔", "Sad / Tired"),
    CRYING("MOOD: CRYING", "কান্না / কষ্ট 😢", "Crying / Teary"),
    SOCIAL_CONVERSATION("SOCIAL: STANDBY", "কথোপকথন চলছে", "Conversation Standby")
}

/**
 * Lightweight on-device ML Kit face telemetry extracted before calling Gemini Vision.
 */
data class LocalFaceTelemetry(
    val faceCount: Int,
    val primarySmileProb: Float?,
    val primaryEyesOpenProb: Float?,
    val primaryHeadYawDeg: Float
)

/**
 * Outcome of a single CameraX ImageAnalysis + ML Kit sample.
 */
sealed interface StealthSampleOutcome {
    data object NoFaceDetected : StealthSampleOutcome
    data class FaceCaptured(
        val jpegBytesInRam: ByteArray,
        val telemetry: LocalFaceTelemetry
    ) : StealthSampleOutcome
    data class SkippedOrError(val reason: String) : StealthSampleOutcome
}

/**
 * Structured mood & social context result returned by Gemini Vision.
 */
data class MoodAnalysisResult(
    val mood: DetectedMood,
    val faceCount: Int,
    val confidence: Float,
    val briefCue: String,
    val empatheticMessageBn: String,
    val empatheticMessageEn: String
)

/**
 * Non-intrusive empathetic check-in card displayed on the HUD when the user looks sad, crying, or tired.
 */
data class EmpatheticCheckInCard(
    val message: String,
    val isBangla: Boolean,
    val mood: DetectedMood,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Live HUD & Settings state for the Mood & Empathy Sensor.
 */
data class MoodSensorUiState(
    val isEnabled: Boolean = false,
    val hasCameraPermission: Boolean = false,
    val isLivePreviewBound: Boolean = false,
    val isSamplingFrame: Boolean = false,
    val isAnalyzingVision: Boolean = false,
    val isPausedBySafety: Boolean = false,
    val pauseReason: String = "",
    val detectedMood: DetectedMood = DetectedMood.STANDBY,
    val statusDetail: String = "Sensor OFF",
    val lastVisionCue: String = "",
    val lastFaceCount: Int = 0,
    val liveSmilePercent: Int = 0,
    val liveEyesOpenPercent: Int = 100,
    val skippedNoFaceCount: Int = 0,
    val lastSampleTimestamp: Long = 0L,
    val lastCheckInTimestamp: Long = 0L,
    val activeCheckIn: EmpatheticCheckInCard? = null
)
