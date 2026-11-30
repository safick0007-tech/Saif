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
    NEUTRAL_CALM("MOOD: CALM", "শান্ত / মনোযোগী", "Calm / Focused"),
    HAPPY("MOOD: HAPPY", "আনন্দিত", "Happy / Smiling"),
    SAD_TIRED("MOOD: LOW", "উদাস / ক্লান্ত", "Sad / Tired"),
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
 * Outcome of a single preview-less CameraX ImageAnalysis + ML Kit sample.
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
 * Structured mood & social context result returned by Gemini Vision (Firebase AI Logic).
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
 * Non-intrusive empathetic check-in card displayed on the HUD when the user looks sad, upset, or tired.
 */
data class EmpatheticCheckInCard(
    val message: String,
    val isBangla: Boolean,
    val mood: DetectedMood,
    val timestamp: Long = System.currentTimeMillis()
)

/**
 * Live HUD & Settings state for the Stealth Mood & Empathy Sensor.
 */
data class MoodSensorUiState(
    val isEnabled: Boolean = false,
    val hasCameraPermission: Boolean = false,
    val isSamplingFrame: Boolean = false,
    val isAnalyzingVision: Boolean = false,
    val isPausedBySafety: Boolean = false,
    val pauseReason: String = "",
    val detectedMood: DetectedMood = DetectedMood.STANDBY,
    val statusDetail: String = "Sensor OFF",
    val lastFaceCount: Int = 0,
    val skippedNoFaceCount: Int = 0,
    val lastSampleTimestamp: Long = 0L,
    val lastCheckInTimestamp: Long = 0L,
    val activeCheckIn: EmpatheticCheckInCard? = null
)
