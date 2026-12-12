package com.example.core.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import android.os.Build
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

private const val VP_TAG = "OwnerVoiceprint"
private const val VP_PREFS = "mark_lvii_owner_voiceprint"
private const val VP_KEY_PROFILE = "owner_voiceprint_profile_v1"
private const val SAMPLE_RATE_HZ = 16_000
private const val FFT_SIZE = 512
private const val NUM_MEL_BANDS = 20
private const val REQUIRED_ENROLLMENT_SAMPLES = 3
// Gentle ~80Hz high-pass alpha: cuts wind gusts, fan rumble, and DC offset while keeping
// 100% of male (85-160Hz) and female (165-300Hz) fundamental vocal pitch intact.
private const val WIND_HP_ALPHA = 0.968f

/**
 * Persisted biometric vocal signature of the phone's owner (100% on-device, zero cloud upload).
 */
data class OwnerVoiceprintProfile(
    val melEmbedding: FloatArray, // 20-dim CMN L2-normalized Mel log-energy signature
    val meanPitchHz: Float,       // Owner's fundamental pitch F0 (Hz)
    val pitchToleranceHz: Float,  // Natural vocal pitch spread (Hz)
    val meanCentroidHz: Float,    // Average voiced spectral centroid (Hz)
    val meanRms: Float,           // Typical close-mic speaking loudness
    val sampleCount: Int,
    val enrolledAtMs: Long
)

data class SpeakerVerificationResult(
    val isOwner: Boolean,
    val isHumanVoice: Boolean,
    val isWindOrNoise: Boolean,
    val similarity: Float,        // 0f..1f combined biometric score
    val pitchHz: Float,
    val harmonicity: Float,
    val reason: String
)

data class OwnerVoiceEnrollmentUiState(
    val isEnrolled: Boolean = false,
    val recordedSamples: Int = 0,
    val requiredSamples: Int = REQUIRED_ENROLLMENT_SAMPLES,
    val isRecordingSample: Boolean = false,
    val isTestingVoice: Boolean = false,
    val liveMicLevel: Float = 0f,
    val recordingProgress: Float = 0f,
    val promptTextBn: String = "",
    val statusMessage: String? = null,
    val lastTestMatched: Boolean? = null,
    val lastTestScorePercent: Int? = null
)

/**
 * On-device Owner Speaker Voiceprint + Wind/TV/YouTube Acoustic Shield.
 *
 * Uses pure Android AudioRecord + real DSP (high-pass wind rejection, 512-pt FFT 20-band Mel
 * cepstral mean-normalized vocal embedding, autocorrelation F0 pitch tracking, harmonicity,
 * spectral flatness, and AudioManager media-speaker detection) so JARVIS recognizes ONLY
 * the owner's voice and ignores YouTube audio, songs, TV dialogue, wind, and nearby people.
 */
object OwnerVoiceprintEngine {

    val ENROLLMENT_PROMPTS_BN = listOf(
        "হ্যালো জার্ভিস, আমি তোমার মালিক, শুধু আমার কথাই শুনবে।",
        "আজকের আবহাওয়া কেমন আছে, একটু বলো তো জার্ভিস?",
        "ইউটিউব বা টিভির আওয়াজ নয়, শুধু আমার গলার আওয়াজ চিনবে।"
    )

    private val lock = Any()
    @Volatile
    private var cachedProfile: OwnerVoiceprintProfile? = null
    private val stagingSamples = mutableListOf<ExtractedVoiceSample>()

    private val _enrollmentState = MutableStateFlow(OwnerVoiceEnrollmentUiState())
    val enrollmentState: StateFlow<OwnerVoiceEnrollmentUiState> = _enrollmentState.asStateFlow()

    // Precomputed Hamming window & Mel filterbank weights for ultra-fast <0.4ms frame extraction
    private val hammingWindow = FloatArray(FFT_SIZE) { i ->
        (0.54 - 0.46 * cos(2.0 * PI * i / (FFT_SIZE - 1))).toFloat()
    }
    private val melFilterBank: Array<FloatArray> by lazy { buildMelFilterBank() }

    private data class ExtractedVoiceSample(
        val embedding: FloatArray,
        val meanPitchHz: Float,
        val pitchStdHz: Float,
        val meanCentroidHz: Float,
        val meanRms: Float,
        val voicedFrames: Int
    )

    fun initialize(context: Context) {
        val loaded = loadProfile(context)
        _enrollmentState.update {
            it.copy(
                isEnrolled = loaded != null,
                recordedSamples = if (loaded != null) REQUIRED_ENROLLMENT_SAMPLES else stagingSamples.size,
                promptTextBn = ENROLLMENT_PROMPTS_BN[0]
            )
        }
    }

    fun hasEnrolledProfile(context: Context? = null): Boolean {
        if (cachedProfile != null) return true
        if (context != null) return loadProfile(context) != null
        return false
    }

    fun getProfile(context: Context? = null): OwnerVoiceprintProfile? {
        cachedProfile?.let { return it }
        return if (context != null) loadProfile(context) else null
    }

    fun clearEnrollment(context: Context) {
        synchronized(lock) {
            cachedProfile = null
            stagingSamples.clear()
            context.applicationContext
                .getSharedPreferences(VP_PREFS, Context.MODE_PRIVATE)
                .edit()
                .remove(VP_KEY_PROFILE)
                .apply()
        }
        _enrollmentState.value = OwnerVoiceEnrollmentUiState(
            isEnrolled = false,
            recordedSamples = 0,
            promptTextBn = ENROLLMENT_PROMPTS_BN[0],
            statusMessage = "ভয়েস প্রোফাইল রিসেট হয়েছে। আবার ৩টি নমুনা রেকর্ড করুন।"
        )
    }

    /**
     * Detects in real time whether YouTube, Spotify, Reels, Video Player, or any other EXTERNAL media app
     * is currently playing audio out of the phone's built-in loudspeaker (which would bleed into the mic).
     *
     * @param ownActiveMediaPlayers Number of active USAGE_MEDIA players belonging to THIS app (e.g., Live Soul
     *   AudioTrack or Ambient Piano) so JARVIS never mistakes its own voice/music for external YouTube media!
     * Returns `false` if audio is routed to Bluetooth/wired headphones (no speaker bleed into mic!).
     */
    fun isExternalMediaPlayingOnPhoneSpeaker(
        context: Context,
        ownActiveMediaPlayers: Int = 0
    ): Boolean {
        return try {
            val am = context.applicationContext.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return false

            // If user is wearing headphones / Bluetooth headset, YouTube sound is in their ears, not speaker bleed!
            val outputs = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
            val headsetConnected = outputs.any { dev ->
                dev.type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
                    dev.type == AudioDeviceInfo.TYPE_USB_HEADSET ||
                    dev.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
                    dev.type == AudioDeviceInfo.TYPE_BLE_HEADSET
            }
            if (headsetConnected) return false

            // CRITICAL: Check AudioManager.isMusicActive FIRST!
            // On Android 11-15 (MIUI/HyperOS/Samsung/Realme), activePlaybackConfigurations often retains
            // paused, idle, or recently-released MediaPlayer/YouTube/Chrome sessions even when the speaker
            // is 100% SILENT! If isMusicActive is false, NO external media is playing out the speaker right now.
            if (!am.isMusicActive) return false

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val configs = runCatching { am.activePlaybackConfigurations }.getOrDefault(emptyList())
                val activeMediaCount = configs.count { cfg ->
                    val usage = cfg.audioAttributes.usage
                    usage == AudioAttributes.USAGE_MEDIA ||
                        usage == AudioAttributes.USAGE_GAME
                }
                if (ownActiveMediaPlayers > 0) {
                    // Only treat as external YouTube/media when MORE media players are active than our own app's!
                    return activeMediaCount > ownActiveMediaPlayers
                }
                return activeMediaCount > 0 || am.isMusicActive
            }

            if (ownActiveMediaPlayers > 0) return false
            true
        } catch (_: Throwable) {
            false
        }
    }

    /**
     * Records one guided 2.8-second voice sample of the owner via real AudioRecord hardware.
     * After 3 samples are collected, automatically builds and persists the Master Owner Voiceprint.
     */
    @SuppressLint("MissingPermission")
    suspend fun recordNextEnrollmentSample(context: Context): Boolean = withContext(Dispatchers.IO) {
        val stepIndex = synchronized(lock) {
            if (cachedProfile != null && stagingSamples.isEmpty()) {
                // Re-enrolling from scratch
                stagingSamples.clear()
            }
            stagingSamples.size.coerceIn(0, REQUIRED_ENROLLMENT_SAMPLES - 1)
        }
        val prompt = ENROLLMENT_PROMPTS_BN[stepIndex]

        _enrollmentState.update {
            it.copy(
                isRecordingSample = true,
                isTestingVoice = false,
                recordingProgress = 0f,
                liveMicLevel = 0f,
                promptTextBn = prompt,
                statusMessage = "ধাপ ${stepIndex + 1}/$REQUIRED_ENROLLMENT_SAMPLES — এখন স্বাভাবিকভাবে বলুন...",
                lastTestMatched = null,
                lastTestScorePercent = null
            )
        }

        val capturedPcm = captureShortPcmWindow(
            durationMs = 2_800L,
            onProgress = { prog, amp ->
                _enrollmentState.update {
                    it.copy(recordingProgress = prog, liveMicLevel = amp)
                }
            }
        )

        if (capturedPcm == null || capturedPcm.size < SAMPLE_RATE_HZ / 2) {
            _enrollmentState.update {
                it.copy(
                    isRecordingSample = false,
                    liveMicLevel = 0f,
                    statusMessage = "মাইক্রোফোন চালু করা যায়নি। পারমিশন চেক করে আবার চেষ্টা করুন।"
                )
            }
            return@withContext false
        }

        val sample = extractVoiceSample(capturedPcm)
        if (sample == null || sample.voicedFrames < 6) {
            _enrollmentState.update {
                it.copy(
                    isRecordingSample = false,
                    liveMicLevel = 0f,
                    recordingProgress = 0f,
                    statusMessage = "পরিষ্কার গলার আওয়াজ পাওয়া যায়নি। ফোনের কাছে একটু স্পষ্ট করে আবার বলুন।"
                )
            }
            return@withContext false
        }

        var completedAll = false
        var countNow = 0
        synchronized(lock) {
            stagingSamples.add(sample)
            countNow = stagingSamples.size
            if (countNow >= REQUIRED_ENROLLMENT_SAMPLES) {
                val master = mergeSamplesIntoProfile(stagingSamples)
                cachedProfile = master
                saveProfile(context, master)
                stagingSamples.clear()
                completedAll = true
            }
        }

        if (completedAll) {
            _enrollmentState.update {
                it.copy(
                    isEnrolled = true,
                    recordedSamples = REQUIRED_ENROLLMENT_SAMPLES,
                    isRecordingSample = false,
                    liveMicLevel = 0f,
                    recordingProgress = 1f,
                    promptTextBn = ENROLLMENT_PROMPTS_BN[0],
                    statusMessage = "দারুণ! আপনার ভয়েস লক সেট হয়ে গেছে — এখন শুধু আপনার আওয়াজই চিনবে!"
                )
            }
        } else {
            val nextIdx = countNow.coerceIn(0, REQUIRED_ENROLLMENT_SAMPLES - 1)
            _enrollmentState.update {
                it.copy(
                    recordedSamples = countNow,
                    isRecordingSample = false,
                    liveMicLevel = 0f,
                    recordingProgress = 0f,
                    promptTextBn = ENROLLMENT_PROMPTS_BN[nextIdx],
                    statusMessage = "নমুনা $countNow/$REQUIRED_ENROLLMENT_SAMPLES সেভ হয়েছে! এবার পরের বাক্যটি রেকর্ড করুন।"
                )
            }
        }
        true
    }

    /**
     * Live 2.4-second voice test in Control so the user can test their own voice vs YouTube/friends.
     */
    @SuppressLint("MissingPermission")
    suspend fun runLiveVoiceMatchTest(
        context: Context,
        strictness: Float
    ): SpeakerVerificationResult? = withContext(Dispatchers.IO) {
        val profile = getProfile(context)
        if (profile == null) {
            _enrollmentState.update {
                it.copy(statusMessage = "আগে ৩ ধাপে আপনার ভয়েস রেকর্ড করুন।")
            }
            return@withContext null
        }

        _enrollmentState.update {
            it.copy(
                isTestingVoice = true,
                isRecordingSample = false,
                recordingProgress = 0f,
                liveMicLevel = 0f,
                statusMessage = "টেস্ট চলছে... ২ সেকেন্ড কথা বলুন (বা ইউটিউব/অন্য কেউ কথা বলুক)!"
            )
        }

        val pcm = captureShortPcmWindow(
            durationMs = 2_400L,
            onProgress = { prog, amp ->
                _enrollmentState.update {
                    it.copy(recordingProgress = prog, liveMicLevel = amp)
                }
            }
        )

        if (pcm == null) {
            _enrollmentState.update {
                it.copy(
                    isTestingVoice = false,
                    liveMicLevel = 0f,
                    statusMessage = "মাইক্রোফোন অ্যাক্সেস করা যায়নি।"
                )
            }
            return@withContext null
        }

        val mediaOn = isExternalMediaPlayingOnPhoneSpeaker(context)
        val result = verifyPcmShorts(
            pcm16k = pcm,
            profile = profile,
            strictness = strictness,
            isExternalMediaPlaying = mediaOn
        )
        val pct = (result.similarity * 100f).toInt().coerceIn(0, 100)
        val msg = when {
            result.isOwner -> "আপনার ভয়েস মিলেছে! ($pct% Match) — JARVIS সাড়া দেবে।"
            result.isWindOrNoise -> "বাতাস / ব্যাকগ্রাউন্ড নয়েজ বা গান ব্লক হয়েছে! ($pct%)"
            else -> "অন্য ব্যক্তির আওয়াজ বা ইউটিউব ভয়েস ব্লক হয়েছে! ($pct%)"
        }
        _enrollmentState.update {
            it.copy(
                isTestingVoice = false,
                liveMicLevel = 0f,
                recordingProgress = 0f,
                lastTestMatched = result.isOwner,
                lastTestScorePercent = pct,
                statusMessage = msg
            )
        }
        result
    }

    /**
     * Real-time acoustic + speaker verification on raw 16kHz PCM16 little-endian byte buffer.
     * Used directly inside BOTH `LiveSoulEngine` and `VoiceEngine` (Hands-Free Full Pilot).
     */
    fun verifyPcm16Bytes(
        pcmBytes: ByteArray,
        context: Context? = null,
        strictness: Float = 0.55f,
        isExternalMediaPlaying: Boolean = false,
        alreadyHighPassFiltered: Boolean = false
    ): SpeakerVerificationResult {
        val sampleCount = pcmBytes.size / 2
        if (sampleCount < FFT_SIZE) {
            return SpeakerVerificationResult(
                isOwner = false,
                isHumanVoice = false,
                isWindOrNoise = true,
                similarity = 0f,
                pitchHz = 0f,
                harmonicity = 0f,
                reason = "Too short"
            )
        }
        val shorts = ShortArray(sampleCount)
        var i = 0
        while (i < sampleCount) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            shorts[i] = ((hi shl 8) or lo).toShort()
            i++
        }
        val profile = getProfile(context)
        return verifyPcmShorts(
            pcm16k = shorts,
            profile = profile,
            strictness = strictness,
            isExternalMediaPlaying = isExternalMediaPlaying,
            alreadyHighPassFiltered = alreadyHighPassFiltered
        )
    }

    /**
     * Quick frame-level wind / TV broadband noise / music check (no voiceprint required).
     * Returns true ONLY if the 16kHz PCM frame contains genuine pitched human speech energy
     * rather than wind gusts, fan noise, or steady music/background chatter.
     */
    fun isGenuineHumanSpeechFrame(
        pcmBytes: ByteArray,
        isExternalMediaPlaying: Boolean = false,
        alreadyHighPassFiltered: Boolean = false
    ): Boolean {
        val n = pcmBytes.size / 2
        if (n < FFT_SIZE) return false
        val filtered = FloatArray(n)
        var prevX = 0f
        var prevY = 0f
        var energySum = 0.0
        for (i in 0 until n) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            val x = ((hi shl 8) or lo) / 32768f
            val y = if (alreadyHighPassFiltered) {
                x
            } else {
                val hp = WIND_HP_ALPHA * (prevY + x - prevX)
                prevX = x
                prevY = hp
                hp
            }
            filtered[i] = y
            energySum += (y * y).toDouble()
        }
        val rms = sqrt(energySum / n).toFloat()
        if (rms < if (isExternalMediaPlaying) 0.020f else 0.005f) return false

        val analysis = analyzeSingleFrame(filtered, 0)
        // Human speech has clear periodic pitch (68-410Hz), harmonicity, and non-noise spectral flatness
        val minHarmonicity = if (isExternalMediaPlaying) 0.28f else 0.16f
        val maxFlatness = if (isExternalMediaPlaying) 0.50f else 0.66f
        return analysis.harmonicity >= minHarmonicity &&
            analysis.spectralFlatness <= maxFlatness &&
            analysis.pitchHz in 68f..410f &&
            analysis.zcr in 0.008f..0.38f
    }

    /**
     * Applies a fast in-place ~80Hz wind/rumble high-pass filter to 16kHz PCM16 little-endian audio
     * so wind, fan rumble, and handling thumps are stripped while preserving male & female F0 voice pitch.
     */
    fun applyWindCutHighPassInPlace(pcmBytes: ByteArray): ByteArray {
        val n = pcmBytes.size / 2
        if (n < 2) return pcmBytes
        var prevX = 0f
        var prevY = 0f
        for (i in 0 until n) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            val x = ((hi shl 8) or lo).toFloat()
            val y = WIND_HP_ALPHA * (prevY + x - prevX)
            prevX = x
            prevY = y
            val clamped = y.toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
            pcmBytes[i * 2] = (clamped and 0xFF).toByte()
            pcmBytes[i * 2 + 1] = ((clamped shr 8) and 0xFF).toByte()
        }
        return pcmBytes
    }

    fun verifyPcmShorts(
        pcm16k: ShortArray,
        profile: OwnerVoiceprintProfile?,
        strictness: Float = 0.55f,
        isExternalMediaPlaying: Boolean = false,
        alreadyHighPassFiltered: Boolean = false
    ): SpeakerVerificationResult {
        val extracted = extractVoiceSample(pcm16k, alreadyHighPassFiltered = alreadyHighPassFiltered)
        if (extracted == null || extracted.voicedFrames < 2) {
            return SpeakerVerificationResult(
                isOwner = false,
                isHumanVoice = false,
                isWindOrNoise = true,
                similarity = 0f,
                pitchHz = 0f,
                harmonicity = 0f,
                reason = "Wind, music, or background noise rejected"
            )
        }

        // If no owner voiceprint is enrolled yet, fall back to human-speech + close-mic media check
        if (profile == null) {
            val passesMediaProximity = !isExternalMediaPlaying || extracted.meanRms >= 0.036f
            return SpeakerVerificationResult(
                isOwner = passesMediaProximity,
                isHumanVoice = true,
                isWindOrNoise = !passesMediaProximity,
                similarity = if (passesMediaProximity) 0.75f else 0.35f,
                pitchHz = extracted.meanPitchHz,
                harmonicity = 0.5f,
                reason = if (passesMediaProximity) "Human speech verified" else "Phone speaker media rejected"
            )
        }

        // 1. Cosine similarity on CMN 20-band Mel vocal timbre embedding (maps [-1,1] -> [0,1])
        val rawCos = cosineSimilarity(extracted.embedding, profile.melEmbedding)
        val timbreScore = ((rawCos + 1f) * 0.5f).coerceIn(0f, 1f)

        // 2. Spectral Centroid closeness (vocal tract resonance brightness)
        val centroidDiff = abs(extracted.meanCentroidHz - profile.meanCentroidHz)
        val centroidScore = exp(-((centroidDiff / 860.0).pow(2.0))).toFloat().coerceIn(0f, 1f)

        // 3. Fundamental Pitch F0 compatibility (separates male vs female / child / YouTube voices)
        val pitchDiff = abs(extracted.meanPitchHz - profile.meanPitchHz)
        val allowedPitchSpread = max(42f, profile.pitchToleranceHz * 2.4f)
        val directPitchScore = exp(-((pitchDiff / allowedPitchSpread).toDouble().pow(2.0))).toFloat().coerceIn(0f, 1f)
        // Guard against legacy profiles enrolled when autocorrelation had a 2x harmonic bias:
        // ONLY allow octave recovery when vocal timbre & spectral centroid already match strongly!
        val pitchScore = if (directPitchScore < 0.35f && timbreScore >= 0.72f && centroidScore >= 0.62f) {
            val halfDiff = min(
                abs(extracted.meanPitchHz * 2f - profile.meanPitchHz),
                abs(extracted.meanPitchHz - profile.meanPitchHz * 2f)
            )
            val octaveScore = (exp(-((halfDiff / (allowedPitchSpread * 1.4f)).toDouble().pow(2.0))).toFloat() * 0.72f)
                .coerceIn(0f, 0.72f)
            max(directPitchScore, octaveScore)
        } else {
            directPitchScore
        }

        // Weighted biometric similarity
        val combinedScore = (timbreScore * 0.52f + pitchScore * 0.32f + centroidScore * 0.16f).coerceIn(0f, 1f)

        // Empirically calibrated strictness curve for real-time voice commands & Live Soul:
        // 0.25 -> 0.475, 0.55 (default) -> 0.541, 0.85 -> 0.607, 1.0 -> 0.640
        val baseThreshold = 0.42f + (strictness.coerceIn(0f, 1f) * 0.22f)
        // Short commands (<= 1.0s, e.g. "Jarvis", "ব্যাক যাও", "ইউটিউব খোলো") have higher vowel variance than 3s enrollment
        val shortUtteranceGrace = if (pcm16k.size <= 16_000) 0.055f else 0f
        // When external YouTube/media is genuinely playing out the phone speaker, raise threshold + enforce close-mic proximity
        val mediaBoost = if (isExternalMediaPlaying) 0.085f else 0f
        val effectiveThreshold = (baseThreshold - shortUtteranceGrace + mediaBoost).coerceIn(0.40f, 0.78f)
        val proximityPass = !isExternalMediaPlaying || extracted.meanRms >= max(0.018f, profile.meanRms * 0.30f)

        val matched = combinedScore >= effectiveThreshold && pitchScore >= 0.14f && proximityPass
        Log.d(
            VP_TAG,
            "verify: matched=$matched score=${"%.2f".format(combinedScore)} thr=${"%.2f".format(effectiveThreshold)} " +
                "timbre=${"%.2f".format(timbreScore)} pitch=${"%.2f".format(pitchScore)} " +
                "f0=${"%.0f".format(extracted.meanPitchHz)}/${"%.0f".format(profile.meanPitchHz)}Hz " +
                "rms=${"%.3f".format(extracted.meanRms)} frames=${extracted.voicedFrames} extMedia=$isExternalMediaPlaying"
        )
        return SpeakerVerificationResult(
            isOwner = matched,
            isHumanVoice = true,
            isWindOrNoise = false,
            similarity = combinedScore,
            pitchHz = extracted.meanPitchHz,
            harmonicity = timbreScore,
            reason = when {
                matched -> "Owner voiceprint verified"
                !proximityPass -> "Distant / phone speaker audio ignored"
                pitchScore < 0.16f -> "Different speaker pitch rejected"
                else -> "Non-owner voice rejected"
            }
        )
    }

    @SuppressLint("MissingPermission")
    private suspend fun captureShortPcmWindow(
        durationMs: Long,
        onProgress: (Float, Float) -> Unit
    ): ShortArray? = withContext(Dispatchers.IO) {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE_HZ,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        // Prefer VOICE_RECOGNITION first so enrollment matches Live Soul & Pilot hardware gain across MIUI/HyperOS/Samsung!
        val sources = intArrayOf(
            MediaRecorder.AudioSource.VOICE_RECOGNITION,
            MediaRecorder.AudioSource.MIC,
            MediaRecorder.AudioSource.VOICE_COMMUNICATION
        )
        var rec: AudioRecord? = null
        for (src in sources) {
            val cand = runCatching {
                AudioRecord(
                    src,
                    SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2
                )
            }.getOrNull()
            if (cand != null && cand.state == AudioRecord.STATE_INITIALIZED) {
                rec = cand
                break
            }
            cand?.release()
        }
        val audioRecord = rec ?: return@withContext null

        var ns: NoiseSuppressor? = null
        var aec: AcousticEchoCanceler? = null
        var agc: AutomaticGainControl? = null
        try {
            val sid = audioRecord.audioSessionId
            runCatching { if (NoiseSuppressor.isAvailable()) ns = NoiseSuppressor.create(sid)?.apply { enabled = true } }
            runCatching { if (AcousticEchoCanceler.isAvailable()) aec = AcousticEchoCanceler.create(sid)?.apply { enabled = true } }
            runCatching { if (AutomaticGainControl.isAvailable()) agc = AutomaticGainControl.create(sid)?.apply { enabled = true } }

            val totalSamples = ((SAMPLE_RATE_HZ * durationMs) / 1000L).toInt()
            val out = ShortArray(totalSamples)
            val chunk = ShortArray(1024)
            var written = 0
            audioRecord.startRecording()

            while (isActive && written < totalSamples) {
                val toRead = min(chunk.size, totalSamples - written)
                val read = audioRecord.read(chunk, 0, toRead)
                if (read > 0) {
                    System.arraycopy(chunk, 0, out, written, read)
                    written += read
                    var sumSq = 0.0
                    for (k in 0 until read) {
                        val v = chunk[k] / 32768.0
                        sumSq += v * v
                    }
                    val rms = sqrt(sumSq / read).toFloat()
                    onProgress(
                        (written.toFloat() / totalSamples.toFloat()).coerceIn(0f, 1f),
                        (rms * 5.2f).coerceIn(0f, 1f)
                    )
                }
            }
            if (written < SAMPLE_RATE_HZ / 3) null else out.copyOf(written)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(VP_TAG, "Voice capture failed: ${e.message}")
            null
        } finally {
            runCatching { audioRecord.stop() }
            runCatching { ns?.release() }
            runCatching { aec?.release() }
            runCatching { agc?.release() }
            runCatching { audioRecord.release() }
        }
    }

    private data class FrameFeatures(
        val melLog: FloatArray,
        val pitchHz: Float,
        val harmonicity: Float,
        val centroidHz: Float,
        val spectralFlatness: Float,
        val zcr: Float,
        val rms: Float
    )

    private fun extractVoiceSample(
        pcm16k: ShortArray,
        alreadyHighPassFiltered: Boolean = false
    ): ExtractedVoiceSample? {
        val n = pcm16k.size
        if (n < FFT_SIZE) return null

        // Apply gentle ~80Hz wind/rumble high-pass ONCE (never double-filter!)
        val filtered = FloatArray(n)
        var prevX = 0f
        var prevY = 0f
        var rawPeak = 0f
        for (i in 0 until n) {
            val x = pcm16k[i] / 32768f
            val y = if (alreadyHighPassFiltered) {
                x
            } else {
                val hp = WIND_HP_ALPHA * (prevY + x - prevX)
                prevX = x
                prevY = hp
                hp
            }
            filtered[i] = y
            val a = abs(y)
            if (a > rawPeak) rawPeak = a
        }
        // Ignore pure dead digital silence
        if (rawPeak < 0.0025f) return null

        // Auto-normalize quiet speech up to 0.65 peak BEFORE voiced-frame extraction so normal/soft
        // voices on low-gain mobile mics never get falsely rejected as "no human voice"!
        val normGain = if (rawPeak < 0.65f) (0.65f / rawPeak).coerceAtMost(12f) else 1f
        if (normGain > 1.05f) {
            for (i in 0 until n) {
                filtered[i] = (filtered[i] * normGain).coerceIn(-1f, 1f)
            }
        }

        val hop = FFT_SIZE / 2 // 256 samples = 16ms hop
        val allFrames = ArrayList<FrameFeatures>((n / hop).coerceAtLeast(4))
        var offset = 0
        while (offset + FFT_SIZE <= n) {
            allFrames.add(analyzeSingleFrame(filtered, offset))
            offset += hop
        }

        // Primary pass: clean voiced human speech frames (rejects silence, wind, broadband hiss)
        var selected = allFrames.filter { f ->
            f.rms >= 0.012f &&
                f.harmonicity >= 0.16f &&
                f.spectralFlatness <= 0.64f &&
                f.pitchHz in 68f..410f &&
                f.zcr in 0.008f..0.40f
        }
        // Soft-spoken / very short word fallback pass (e.g., quiet "Jarvis" call)
        if (selected.size < 2) {
            selected = allFrames.filter { f ->
                f.rms >= 0.006f &&
                    f.harmonicity >= 0.12f &&
                    f.spectralFlatness <= 0.72f &&
                    f.pitchHz in 68f..410f &&
                    f.zcr in 0.005f..0.45f
            }
        }
        if (selected.size < 2) return null

        val sumMel = FloatArray(NUM_MEL_BANDS)
        val pitches = ArrayList<Float>(selected.size)
        var centroidSum = 0f
        var rmsSum = 0f
        for (f in selected) {
            for (b in 0 until NUM_MEL_BANDS) {
                sumMel[b] += f.melLog[b]
            }
            pitches.add(f.pitchHz)
            centroidSum += f.centroidHz
            // Convert normalized RMS back to true physical mic RMS for media proximity checks
            rmsSum += (f.rms / normGain)
        }
        val voicedCount = selected.size

        // Average + Cepstral Mean Normalization (makes embedding volume- & room-invariant!)
        val avgMel = FloatArray(NUM_MEL_BANDS) { sumMel[it] / voicedCount }
        var melMean = 0f
        for (v in avgMel) melMean += v
        melMean /= NUM_MEL_BANDS
        var normSq = 0f
        for (b in 0 until NUM_MEL_BANDS) {
            avgMel[b] -= melMean
            normSq += avgMel[b] * avgMel[b]
        }
        val norm = sqrt(normSq).coerceAtLeast(1e-5f)
        for (b in 0 until NUM_MEL_BANDS) {
            avgMel[b] /= norm
        }

        // Robust trimmed median/mean pitch F0
        pitches.sort()
        val trimStart = (pitches.size * 0.15f).toInt()
        val trimEnd = (pitches.size - trimStart).coerceAtLeast(trimStart + 1)
        val corePitches = pitches.subList(trimStart, trimEnd)
        val meanPitch = corePitches.average().toFloat()
        val pitchVar = corePitches.map { (it - meanPitch) * (it - meanPitch) }.average()
        val pitchStd = sqrt(pitchVar).toFloat().coerceIn(16f, 65f)

        return ExtractedVoiceSample(
            embedding = avgMel,
            meanPitchHz = meanPitch,
            pitchStdHz = pitchStd,
            meanCentroidHz = centroidSum / voicedCount,
            meanRms = rmsSum / voicedCount,
            voicedFrames = voicedCount
        )
    }

    private fun analyzeSingleFrame(samples: FloatArray, offset: Int): FrameFeatures {
        val real = FloatArray(FFT_SIZE)
        val imag = FloatArray(FFT_SIZE)
        var energy = 0.0
        var zeroCrossings = 0

        for (i in 0 until FFT_SIZE) {
            val s = samples[offset + i]
            energy += (s * s).toDouble()
            if (i > 0 && ((samples[offset + i - 1] >= 0f) != (s >= 0f))) {
                zeroCrossings++
            }
            real[i] = s * hammingWindow[i]
        }
        val rms = sqrt(energy / FFT_SIZE).toFloat()
        val zcr = zeroCrossings.toFloat() / FFT_SIZE.toFloat()

        // Unbiased normalized autocorrelation F0 pitch & harmonicity in human vocal range (70Hz..400Hz)
        // Uses a constant window length (winLen = FFT_SIZE - maxLag) for every lag so high-pitch
        // harmonics NEVER get artificially inflated over male fundamental pitch!
        val minLag = SAMPLE_RATE_HZ / 400 // 40 samples (400Hz)
        val maxLag = SAMPLE_RATE_HZ / 70  // 228 samples (70Hz)
        val winLen = FFT_SIZE - maxLag    // 284 samples constant across ALL lags
        var bestLag = minLag
        var bestCorr = 0f
        var energyA = 0.0
        var idxA = 0
        while (idxA < winLen) {
            val v = samples[offset + idxA].toDouble()
            energyA += v * v
            idxA += 2
        }
        if (energyA > 1e-8) {
            for (lag in minLag..maxLag) {
                var corr = 0.0
                var energyB = 0.0
                var i = 0
                while (i < winLen) {
                    val a = samples[offset + i].toDouble()
                    val b = samples[offset + i + lag].toDouble()
                    corr += a * b
                    energyB += b * b
                    i += 2
                }
                val denom = sqrt(energyA * energyB)
                if (denom > 1e-8) {
                    val normCorr = (corr / denom).toFloat()
                    if (normCorr > bestCorr) {
                        bestCorr = normCorr
                        bestLag = lag
                    }
                }
            }
        }
        val pitchHz = if (bestCorr > 0.12f) SAMPLE_RATE_HZ.toFloat() / bestLag.toFloat() else 0f
        val harmonicity = bestCorr.coerceIn(0f, 1f)

        // Radix-2 Cooley-Tukey 512-pt FFT
        fftInPlace(real, imag)

        val half = FFT_SIZE / 2
        val magSq = FloatArray(half)
        var weightedFreqSum = 0.0
        var magSum = 0.0
        var logSum = 0.0
        var arithSum = 0.0
        var flatBins = 0
        val binHz = SAMPLE_RATE_HZ.toDouble() / FFT_SIZE.toDouble()

        for (k in 1 until half) {
            val p = real[k] * real[k] + imag[k] * imag[k]
            magSq[k] = p
            val mag = sqrt(p.toDouble())
            val freq = k * binHz
            if (freq in 150.0..3800.0) {
                weightedFreqSum += freq * mag
                magSum += mag
                logSum += ln(p.toDouble() + 1e-10)
                arithSum += p.toDouble() + 1e-10
                flatBins++
            }
        }
        val centroidHz = if (magSum > 1e-6) (weightedFreqSum / magSum).toFloat() else 0f
        val spectralFlatness = if (flatBins > 0 && arithSum > 1e-10) {
            (exp(logSum / flatBins) / (arithSum / flatBins)).toFloat().coerceIn(0f, 1f)
        } else 1f

        val melLog = FloatArray(NUM_MEL_BANDS)
        for (b in 0 until NUM_MEL_BANDS) {
            val weights = melFilterBank[b]
            var bandEnergy = 1e-7
            for (k in 1 until half) {
                val w = weights[k]
                if (w > 0f) bandEnergy += (magSq[k] * w).toDouble()
            }
            melLog[b] = ln(bandEnergy).toFloat()
        }

        return FrameFeatures(
            melLog = melLog,
            pitchHz = pitchHz,
            harmonicity = harmonicity,
            centroidHz = centroidHz,
            spectralFlatness = spectralFlatness,
            zcr = zcr,
            rms = rms
        )
    }

    private fun mergeSamplesIntoProfile(samples: List<ExtractedVoiceSample>): OwnerVoiceprintProfile {
        val avgEmb = FloatArray(NUM_MEL_BANDS)
        var pitchSum = 0f
        var pitchStdSum = 0f
        var centroidSum = 0f
        var rmsSum = 0f
        for (s in samples) {
            for (b in 0 until NUM_MEL_BANDS) avgEmb[b] += s.embedding[b]
            pitchSum += s.meanPitchHz
            pitchStdSum += s.pitchStdHz
            centroidSum += s.meanCentroidHz
            rmsSum += s.meanRms
        }
        var normSq = 0f
        for (b in 0 until NUM_MEL_BANDS) {
            avgEmb[b] /= samples.size
            normSq += avgEmb[b] * avgEmb[b]
        }
        val norm = sqrt(normSq).coerceAtLeast(1e-5f)
        for (b in 0 until NUM_MEL_BANDS) avgEmb[b] /= norm

        return OwnerVoiceprintProfile(
            melEmbedding = avgEmb,
            meanPitchHz = pitchSum / samples.size,
            pitchToleranceHz = (pitchStdSum / samples.size).coerceIn(18f, 65f),
            meanCentroidHz = centroidSum / samples.size,
            meanRms = rmsSum / samples.size,
            sampleCount = samples.size,
            enrolledAtMs = System.currentTimeMillis()
        )
    }

    private fun cosineSimilarity(a: FloatArray, b: FloatArray): Float {
        if (a.size != b.size) return 0f
        var dot = 0f
        var na = 0f
        var nb = 0f
        for (i in a.indices) {
            dot += a[i] * b[i]
            na += a[i] * a[i]
            nb += b[i] * b[i]
        }
        val denom = sqrt(na * nb)
        return if (denom > 1e-6f) (dot / denom).coerceIn(-1f, 1f) else 0f
    }

    private fun buildMelFilterBank(): Array<FloatArray> {
        fun hzToMel(hz: Double) = 2595.0 * ln(1.0 + hz / 700.0) / ln(10.0)
        fun melToHz(mel: Double) = 700.0 * (10.0.pow(mel / 2595.0) - 1.0)

        val lowMel = hzToMel(150.0)
        val highMel = hzToMel(3800.0)
        val melPoints = DoubleArray(NUM_MEL_BANDS + 2) { i ->
            lowMel + i * (highMel - lowMel) / (NUM_MEL_BANDS + 1)
        }
        val binPoints = IntArray(NUM_MEL_BANDS + 2) { i ->
            val hz = melToHz(melPoints[i])
            ((FFT_SIZE + 1) * hz / SAMPLE_RATE_HZ).toInt().coerceIn(1, FFT_SIZE / 2 - 1)
        }
        val half = FFT_SIZE / 2
        return Array(NUM_MEL_BANDS) { m ->
            val filter = FloatArray(half)
            val left = binPoints[m]
            val center = binPoints[m + 1].coerceAtLeast(left + 1)
            val right = binPoints[m + 2].coerceAtLeast(center + 1).coerceAtMost(half - 1)
            for (k in left until center) {
                filter[k] = (k - left).toFloat() / (center - left).toFloat()
            }
            for (k in center..right) {
                filter[k] = (right - k).toFloat() / max(1, right - center).toFloat()
            }
            filter
        }
    }

    private fun fftInPlace(real: FloatArray, imag: FloatArray) {
        val n = real.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) {
                j = j xor bit
                bit = bit shr 1
            }
            j = j xor bit
            if (i < j) {
                val tr = real[i]; real[i] = real[j]; real[j] = tr
                val ti = imag[i]; imag[i] = imag[j]; imag[j] = ti
            }
        }
        var len = 2
        while (len <= n) {
            val ang = -2.0 * PI / len
            val wlenR = cos(ang).toFloat()
            val wlenI = sin(ang).toFloat()
            var i = 0
            while (i < n) {
                var wR = 1f
                var wI = 0f
                val halfLen = len shr 1
                for (k in 0 until halfLen) {
                    val uR = real[i + k]
                    val uI = imag[i + k]
                    val vR = real[i + k + halfLen] * wR - imag[i + k + halfLen] * wI
                    val vI = real[i + k + halfLen] * wI + imag[i + k + halfLen] * wR
                    real[i + k] = uR + vR
                    imag[i + k] = uI + vI
                    real[i + k + halfLen] = uR - vR
                    imag[i + k + halfLen] = uI - vI
                    val nextWR = wR * wlenR - wI * wlenI
                    wI = wR * wlenI + wI * wlenR
                    wR = nextWR
                }
                i += len
            }
            len = len shl 1
        }
    }

    private fun saveProfile(context: Context, profile: OwnerVoiceprintProfile) {
        runCatching {
            val json = JSONObject().apply {
                put("mel", JSONArray().apply { profile.melEmbedding.forEach { put(it.toDouble()) } })
                put("meanPitchHz", profile.meanPitchHz.toDouble())
                put("pitchToleranceHz", profile.pitchToleranceHz.toDouble())
                put("meanCentroidHz", profile.meanCentroidHz.toDouble())
                put("meanRms", profile.meanRms.toDouble())
                put("sampleCount", profile.sampleCount)
                put("enrolledAtMs", profile.enrolledAtMs)
            }.toString()
            context.applicationContext
                .getSharedPreferences(VP_PREFS, Context.MODE_PRIVATE)
                .edit()
                .putString(VP_KEY_PROFILE, json)
                .commit()
        }.onFailure {
            Log.w(VP_TAG, "Failed saving owner voiceprint: ${it.message}")
        }
    }

    private fun loadProfile(context: Context): OwnerVoiceprintProfile? {
        synchronized(lock) {
            cachedProfile?.let { return it }
            val raw = context.applicationContext
                .getSharedPreferences(VP_PREFS, Context.MODE_PRIVATE)
                .getString(VP_KEY_PROFILE, null) ?: return null
            return runCatching {
                val obj = JSONObject(raw)
                val arr = obj.getJSONArray("mel")
                if (arr.length() != NUM_MEL_BANDS) return null
                val emb = FloatArray(NUM_MEL_BANDS) { arr.getDouble(it).toFloat() }
                OwnerVoiceprintProfile(
                    melEmbedding = emb,
                    meanPitchHz = obj.getDouble("meanPitchHz").toFloat(),
                    pitchToleranceHz = obj.optDouble("pitchToleranceHz", 32.0).toFloat(),
                    meanCentroidHz = obj.optDouble("meanCentroidHz", 1100.0).toFloat(),
                    meanRms = obj.optDouble("meanRms", 0.05).toFloat(),
                    sampleCount = obj.optInt("sampleCount", REQUIRED_ENROLLMENT_SAMPLES),
                    enrolledAtMs = obj.optLong("enrolledAtMs", 0L)
                ).also { cachedProfile = it }
            }.getOrNull()
        }
    }
}
