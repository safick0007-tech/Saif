package com.example.core.voice

import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.pow
import kotlin.math.roundToInt
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Vocal DSP profiles tailored for Mark-LVII:
 * - [JARVIS_DEEP_ECHO]: Deep, smooth baritone chest warmth + silky presence + delicate 1.5%–2% micro-echo.
 * - [GIRLFRIEND_SOFT_SWEET]: Zero echo; velvety soft, sweet, bright 18–20yo female vocal polish.
 * - [BYPASS]: Untouched pass-through.
 */
enum class VoiceDspProfile {
    JARVIS_DEEP_ECHO,
    GIRLFRIEND_SOFT_SWEET,
    BYPASS
}

/**
 * Pure-Kotlin, zero-HAL-dependency real-time PCM16 studio vocal processor.
 *
 * Works identically across both Live Soul's real-time 24kHz AudioTrack stream and Gemini Studio /
 * Android Native TTS WAV playback without risking MIUI/Qualcomm PresetReverb muting bugs.
 */
class JarvisVoiceDsp(
    private val sampleRate: Int = 24_000,
    initialProfile: VoiceDspProfile = VoiceDspProfile.JARVIS_DEEP_ECHO
) {
    private var profile: VoiceDspProfile = initialProfile

    // Biquad filters for smooth studio EQ (zero ringing, double precision coefficients)
    private val subHpFilter = BiquadFilter()
    private val lowShelfFilter = BiquadFilter()
    private val presenceFilter = BiquadFilter()
    private val highSmoothFilter = BiquadFilter()

    // Circular delay line for delicate 1.5%–2% studio echo (JARVIS mode only)
    private val delayCapacity = ((sampleRate * 0.24f).roundToInt()).coerceAtLeast(1024)
    private val delayBuffer = FloatArray(delayCapacity)
    private val tap1Offset = ((sampleRate * 0.082f).roundToInt()).coerceIn(64, delayCapacity - 2)
    private val tap2Offset = ((sampleRate * 0.148f).roundToInt()).coerceIn(128, delayCapacity - 2)
    private var delayWriteIdx = 0
    private var echoLpState = 0f

    init {
        configureFilters(initialProfile)
    }

    @Synchronized
    fun setProfile(newProfile: VoiceDspProfile) {
        if (profile != newProfile) {
            profile = newProfile
            configureFilters(newProfile)
            resetStateOnly()
        }
    }

    @Synchronized
    fun reset() {
        resetStateOnly()
    }

    private fun resetStateOnly() {
        subHpFilter.reset()
        lowShelfFilter.reset()
        presenceFilter.reset()
        highSmoothFilter.reset()
        delayBuffer.fill(0f)
        delayWriteIdx = 0
        echoLpState = 0f
    }

    private fun configureFilters(target: VoiceDspProfile) {
        val sr = sampleRate.toDouble().coerceAtLeast(8_000.0)
        when (target) {
            VoiceDspProfile.JARVIS_DEEP_ECHO -> {
                // Tight sub-rumble cleanup so deep bass stays crisp and smooth on phone speakers
                subHpFilter.configureHighPass(sr, freqHz = 52.0, q = 0.707)
                // Deep authoritative baritone chest resonance (+4.2 dB low-shelf below 185 Hz)
                lowShelfFilter.configureLowShelf(sr, freqHz = 185.0, gainDb = 4.2, slope = 0.85)
                // Smooth vocal intelligibility contour without harshness
                presenceFilter.configurePeaking(sr, freqHz = 2550.0, gainDb = 1.3, q = 1.15)
                // Gentle sibilance/harshness roll-off for velvety smooth cinema finish
                highSmoothFilter.configureHighShelf(sr, freqHz = 6800.0, gainDb = -1.6, slope = 0.85)
            }

            VoiceDspProfile.GIRLFRIEND_SOFT_SWEET -> {
                // Clean airy bottom-end so young 18-20yo voice never sounds boxy or heavy
                subHpFilter.configureHighPass(sr, freqHz = 95.0, q = 0.707)
                // Delicate warm sweetness in lower-mid vocal fundamental
                lowShelfFilter.configureLowShelf(sr, freqHz = 240.0, gainDb = -1.2, slope = 0.8)
                // Soft enchanting vocal sweetness & breathy clarity
                presenceFilter.configurePeaking(sr, freqHz = 3250.0, gainDb = 1.9, q = 1.2)
                // Silky dreamy air shimmer (softens harsh "s" while keeping tone enchanting)
                highSmoothFilter.configureHighShelf(sr, freqHz = 6200.0, gainDb = 1.1, slope = 0.85)
            }

            VoiceDspProfile.BYPASS -> {
                subHpFilter.setBypass()
                lowShelfFilter.setBypass()
                presenceFilter.setBypass()
                highSmoothFilter.setBypass()
            }
        }
    }

    /**
     * Processes a 16-bit little-endian mono PCM byte chunk and returns a processed ByteArray.
     * Safe for continuous streaming chunks (maintains filter & delay continuity).
     */
    @Synchronized
    fun processPcm16Mono(input: ByteArray, length: Int = input.size): ByteArray {
        val alignedLen = (length.coerceAtMost(input.size)) and 1.inv()
        if (alignedLen < 2 || profile == VoiceDspProfile.BYPASS) {
            return if (alignedLen == input.size) input else input.copyOf(alignedLen)
        }

        val out = ByteArray(alignedLen)
        val isJarvisEcho = profile == VoiceDspProfile.JARVIS_DEEP_ECHO
        val makeUpGain = if (isJarvisEcho) 0.94f else 0.98f

        // Delicate 1.5%–2% smooth studio echo parameters (JARVIS mode only)
        val tap1Mix = 0.0175f  // 1.75% primary subtle room reflection (82ms)
        val tap2Mix = 0.0065f  // 0.65% soft silky second reflection (148ms)
        val echoFeedback = 0.11f
        val echoLpAlpha = 0.32f // Warm low-pass on echo tail so it never sounds metallic/harsh

        var i = 0
        while (i < alignedLen) {
            val lo = input[i].toInt() and 0xFF
            val hi = input[i + 1].toInt()
            val rawSample = ((hi shl 8) or lo).toShort().toFloat() / 32768f

            var s = subHpFilter.process(rawSample)
            s = lowShelfFilter.process(s)
            s = presenceFilter.process(s)
            s = highSmoothFilter.process(s)

            if (isJarvisEcho) {
                var idx1 = delayWriteIdx - tap1Offset
                if (idx1 < 0) idx1 += delayCapacity
                var idx2 = delayWriteIdx - tap2Offset
                if (idx2 < 0) idx2 += delayCapacity

                val d1 = delayBuffer[idx1]
                val d2 = delayBuffer[idx2]
                val wetRaw = d1 * tap1Mix + d2 * tap2Mix

                // Warm low-pass filter on the echo return for silky smoothness
                echoLpState += echoLpAlpha * (d1 - echoLpState)
                delayBuffer[delayWriteIdx] = (s + echoLpState * echoFeedback).coerceIn(-1.2f, 1.2f)
                delayWriteIdx++
                if (delayWriteIdx >= delayCapacity) delayWriteIdx = 0

                s += wetRaw
            }

            // Smooth soft-knee limiter prevents any harsh digital clipping
            val scaled = s * makeUpGain
            val limited = if (scaled > 0.86f || scaled < -0.86f) {
                (0.86f * tanh(scaled / 0.86f))
            } else {
                scaled
            }

            val pcmInt = (limited * 32767f).roundToInt().coerceIn(-32768, 32767)
            out[i] = (pcmInt and 0xFF).toByte()
            out[i + 1] = ((pcmInt shr 8) and 0xFF).toByte()
            i += 2
        }
        return out
    }

    private class BiquadFilter {
        private var b0 = 1.0
        private var b1 = 0.0
        private var b2 = 0.0
        private var a1 = 0.0
        private var a2 = 0.0
        private var z1 = 0.0
        private var z2 = 0.0

        fun reset() {
            z1 = 0.0
            z2 = 0.0
        }

        fun setBypass() {
            b0 = 1.0
            b1 = 0.0
            b2 = 0.0
            a1 = 0.0
            a2 = 0.0
            reset()
        }

        fun configureHighPass(sampleRate: Double, freqHz: Double, q: Double) {
            val w0 = 2.0 * PI * (freqHz / sampleRate)
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cosW0) / 2.0) / a0
            b1 = (-(1.0 + cosW0)) / a0
            b2 = ((1.0 + cosW0) / 2.0) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha) / a0
        }

        fun configureLowShelf(sampleRate: Double, freqHz: Double, gainDb: Double, slope: Double) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * (freqHz / sampleRate)
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = (sinW0 / 2.0) * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

            val a0 = (a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha
            b0 = (a * ((a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
            b1 = (2.0 * a * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
            b2 = (a * ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
            a1 = (-2.0 * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
            a2 = ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
        }

        fun configureHighShelf(sampleRate: Double, freqHz: Double, gainDb: Double, slope: Double) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * (freqHz / sampleRate)
            val cosW0 = cos(w0)
            val sinW0 = sin(w0)
            val alpha = (sinW0 / 2.0) * sqrt((a + 1.0 / a) * (1.0 / slope - 1.0) + 2.0)
            val twoSqrtAAlpha = 2.0 * sqrt(a) * alpha

            val a0 = (a + 1.0) - (a - 1.0) * cosW0 + twoSqrtAAlpha
            b0 = (a * ((a + 1.0) + (a - 1.0) * cosW0 + twoSqrtAAlpha)) / a0
            b1 = (-2.0 * a * ((a - 1.0) + (a + 1.0) * cosW0)) / a0
            b2 = (a * ((a + 1.0) + (a - 1.0) * cosW0 - twoSqrtAAlpha)) / a0
            a1 = (2.0 * ((a - 1.0) - (a + 1.0) * cosW0)) / a0
            a2 = ((a + 1.0) - (a - 1.0) * cosW0 - twoSqrtAAlpha) / a0
        }

        fun configurePeaking(sampleRate: Double, freqHz: Double, gainDb: Double, q: Double) {
            val a = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * PI * (freqHz / sampleRate)
            val cosW0 = cos(w0)
            val alpha = sin(w0) / (2.0 * q)

            val a0 = 1.0 + alpha / a
            b0 = (1.0 + alpha * a) / a0
            b1 = (-2.0 * cosW0) / a0
            b2 = (1.0 - alpha * a) / a0
            a1 = (-2.0 * cosW0) / a0
            a2 = (1.0 - alpha / a) / a0
        }

        fun process(input: Float): Float {
            val x = input.toDouble()
            val y = b0 * x + z1
            z1 = b1 * x - a1 * y + z2
            z2 = b2 * x - a2 * y
            return y.toFloat()
        }
    }

    companion object {
        /**
         * Processes a 16-bit mono RIFF WAV file in-place with the chosen [VoiceDspProfile].
         * Appends a tiny 140ms tail in JARVIS mode so the subtle 1.5%–2% echo fades out smoothly.
         */
        fun applyToWavFileInPlace(wavFile: File, profile: VoiceDspProfile): Boolean {
            if (profile == VoiceDspProfile.BYPASS || !wavFile.exists() || wavFile.length() < 48L) {
                return false
            }
            return runCatching {
                val bytes = wavFile.readBytes()
                if (bytes.size < 44) return false
                if (String(bytes, 0, 4, Charsets.US_ASCII) != "RIFF") return false

                val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
                var offset = 12
                var sampleRate = 24_000
                var channels = 1
                var bitsPerSample = 16
                var dataOffset = -1
                var dataSize = 0

                while (offset + 8 <= bytes.size) {
                    val chunkId = String(bytes, offset, 4, Charsets.US_ASCII)
                    val chunkSize = buf.getInt(offset + 4)
                    val bodyStart = offset + 8
                    if (chunkId == "fmt " && bodyStart + 16 <= bytes.size) {
                        channels = buf.getShort(bodyStart + 2).toInt().coerceAtLeast(1)
                        sampleRate = buf.getInt(bodyStart + 4).coerceIn(8_000, 96_000)
                        bitsPerSample = buf.getShort(bodyStart + 14).toInt().coerceAtLeast(8)
                    } else if (chunkId == "data") {
                        dataOffset = bodyStart
                        dataSize = chunkSize.coerceAtMost(bytes.size - bodyStart)
                        break
                    }
                    val step = 8 + chunkSize + (chunkSize and 1)
                    if (step <= 0) break
                    offset += step
                }

                if (dataOffset < 0 || dataSize < 4 || channels != 1 || bitsPerSample != 16) {
                    return false
                }

                val tailBytes = if (profile == VoiceDspProfile.JARVIS_DEEP_ECHO) {
                    ((sampleRate * 0.14f).roundToInt() * 2) and 1.inv()
                } else {
                    0
                }
                val paddedPcm = ByteArray(dataSize + tailBytes)
                System.arraycopy(bytes, dataOffset, paddedPcm, 0, dataSize)

                val dsp = JarvisVoiceDsp(sampleRate = sampleRate, initialProfile = profile)
                val processedPcm = dsp.processPcm16Mono(paddedPcm)

                val newFileBytes = buildMono16Wav(processedPcm, sampleRate)
                wavFile.writeBytes(newFileBytes)
                true
            }.getOrDefault(false)
        }

        private fun buildMono16Wav(pcmData: ByteArray, sampleRate: Int): ByteArray {
            val dataSize = pcmData.size
            val byteRate = sampleRate * 2
            val chunkSize = 36 + dataSize
            val out = ByteArray(44 + dataSize)
            val header = ByteBuffer.wrap(out, 0, 44).order(ByteOrder.LITTLE_ENDIAN)
            header.put("RIFF".toByteArray(Charsets.US_ASCII))
            header.putInt(chunkSize)
            header.put("WAVE".toByteArray(Charsets.US_ASCII))
            header.put("fmt ".toByteArray(Charsets.US_ASCII))
            header.putInt(16)
            header.putShort(1) // PCM
            header.putShort(1) // Mono
            header.putInt(sampleRate)
            header.putInt(byteRate)
            header.putShort(2) // BlockAlign
            header.putShort(16) // BitsPerSample
            header.put("data".toByteArray(Charsets.US_ASCII))
            header.putInt(dataSize)
            System.arraycopy(pcmData, 0, out, 44, dataSize)
            return out
        }
    }
}
