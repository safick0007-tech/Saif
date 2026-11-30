package com.example.core.voice

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.MediaPlayer
import android.media.audiofx.Equalizer
import android.media.audiofx.PresetReverb
import android.media.audiofx.Visualizer
import android.util.Log
import androidx.core.content.ContextCompat
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.hypot
import kotlin.math.sqrt

private const val TAG = "JarvisAudioFxController"

/**
 * Manages the Iron Man Helmet HUD Audio Effect chain (`Equalizer` + subtle `PresetReverb`)
 * and real-time audio amplitude + viseme extraction for Arc Reactor & 3D Holographic Face sync.
 */
class JarvisAudioFxController {

    private var equalizer: Equalizer? = null
    private var presetReverb: PresetReverb? = null
    private var visualizer: Visualizer? = null

    @Volatile
    private var smoothedLevel = 0f

    @Volatile
    var lastVisualizerCaptureMillis: Long = 0L
        private set

    /**
     * Applies the Iron Man Helmet HUD audio profile to the active MediaPlayer session:
     * - Tightened sub-bass (< 120 Hz)
     * - Warm chest resonance (120–400 Hz) for deep authoritative JARVIS presence
     * - Subtle mid clarity contour (400–1200 Hz)
     * - Metallic HUD sheen & vocal intelligibility boost (1.5–4.5 kHz)
     * - Crisp holographic air (> 4.5 kHz)
     * - Subtle `PRESET_SMALLROOM` reverb (24% aux send) for helmet acoustic enclosure
     */
    fun applyHelmetHudEffects(
        mediaPlayer: MediaPlayer,
        enabled: Boolean
    ): Boolean {
        releaseEffectsOnly()
        if (!enabled) return false

        val sessionId = runCatching { mediaPlayer.audioSessionId }.getOrDefault(0)
        if (sessionId <= 0) return false

        var eqAttached = false
        var reverbAttached = false

        runCatching {
            val eq = Equalizer(0, sessionId)
            val bands = eq.numberOfBands.toInt()
            val range = eq.bandLevelRange
            val minLevel = range[0].toInt()
            val maxLevel = range[1].toInt()
            val posSpan = (maxLevel.coerceAtLeast(100)).toFloat()
            val negSpan = (minLevel.coerceAtMost(-100)).toFloat()

            for (i in 0 until bands) {
                val band = i.toShort()
                val centerHz = eq.getCenterFreq(band) / 1000
                val targetLevel = when {
                    centerHz < 120 -> (negSpan * 0.16f).toInt()
                    centerHz < 420 -> (posSpan * 0.24f).toInt()
                    centerHz < 1300 -> (negSpan * 0.08f).toInt()
                    centerHz < 4600 -> (posSpan * 0.42f).toInt()
                    else -> (posSpan * 0.30f).toInt()
                }.coerceIn(minLevel, maxLevel).toShort()

                eq.setBandLevel(band, targetLevel)
            }
            eq.enabled = true
            equalizer = eq
            eqAttached = true
        }.onFailure { err ->
            Log.w(TAG, "Equalizer effect unavailable on this device/emulator: ${err.message}")
        }

        runCatching {
            val reverb = PresetReverb(0, sessionId).apply {
                preset = PresetReverb.PRESET_SMALLROOM
                this.enabled = true
            }
            mediaPlayer.attachAuxEffect(reverb.id)
            mediaPlayer.setAuxEffectSendLevel(0.24f)
            presetReverb = reverb
            reverbAttached = true
        }.onFailure { err ->
            Log.w(TAG, "PresetReverb unavailable on this device/emulator: ${err.message}")
        }

        return eqAttached || reverbAttached
    }

    /**
     * Attaches Android `Visualizer` directly to the playing MediaPlayer session to extract
     * real-time audio amplitude and vowel viseme shapes for Arc Reactor & 3D Avatar lip-sync.
     * Safely checks `RECORD_AUDIO` permission and catches hardware/emulator limitations.
     */
    fun attachRealtimeVisualizer(
        context: Context,
        audioSessionId: Int,
        onAudioFrame: (amplitude: Float, viseme: VisemeShape) -> Unit
    ): Boolean {
        releaseVisualizerOnly()
        smoothedLevel = 0f
        lastVisualizerCaptureMillis = 0L

        if (audioSessionId <= 0) return false
        val hasMicPerm = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasMicPerm) return false

        return runCatching {
            val minCapture = Visualizer.getCaptureSizeRange()[0].coerceAtLeast(128)
            val viz = Visualizer(audioSessionId).apply {
                captureSize = minCapture
                scalingMode = Visualizer.SCALING_MODE_NORMALIZED
                setDataCaptureListener(
                    object : Visualizer.OnDataCaptureListener {
                        override fun onWaveFormDataCapture(
                            visualizer: Visualizer?,
                            waveform: ByteArray?,
                            samplingRate: Int
                        ) {
                            if (waveform == null || waveform.isEmpty()) return
                            var sumSq = 0.0
                            for (b in waveform) {
                                val sample = ((b.toInt() and 0xFF) - 128) / 128.0
                                sumSq += sample * sample
                            }
                            val rms = sqrt(sumSq / waveform.size).toFloat()
                            val boosted = (rms * 3.1f).coerceIn(0f, 1f)
                            if (boosted > 0.015f) {
                                lastVisualizerCaptureMillis = System.currentTimeMillis()
                            }
                            smoothedLevel = smoothedLevel * 0.42f + boosted * 0.58f
                            val viseme = amplitudeToViseme(smoothedLevel, spectralBrightness = 0.5f)
                            onAudioFrame(smoothedLevel, viseme)
                        }

                        override fun onFftDataCapture(
                            visualizer: Visualizer?,
                            fft: ByteArray?,
                            samplingRate: Int
                        ) {
                            if (fft == null || fft.size < 16) return
                            var lowEnergy = 0f
                            var midEnergy = 0f
                            var highEnergy = 0f
                            val pairCount = (fft.size / 2).coerceAtMost(32)
                            for (i in 1 until pairCount) {
                                val real = fft[2 * i].toFloat()
                                val imag = fft[2 * i + 1].toFloat()
                                val mag = hypot(real.toDouble(), imag.toDouble()).toFloat()
                                when {
                                    i < 6 -> lowEnergy += mag
                                    i < 16 -> midEnergy += mag
                                    else -> highEnergy += mag
                                }
                            }
                            val total = (lowEnergy + midEnergy + highEnergy).coerceAtLeast(1f)
                            val brightness = ((midEnergy * 0.6f + highEnergy * 1.3f) / total).coerceIn(0f, 1f)
                            val energyNorm = (total / (pairCount * 28f)).coerceIn(0f, 1f)
                            if (energyNorm > 0.02f) {
                                lastVisualizerCaptureMillis = System.currentTimeMillis()
                                val combined = (smoothedLevel * 0.55f + energyNorm * 0.45f).coerceIn(0f, 1f)
                                smoothedLevel = combined
                                onAudioFrame(combined, amplitudeToViseme(combined, brightness))
                            }
                        }
                    },
                    (Visualizer.getMaxCaptureRate() / 2).coerceAtLeast(10_000),
                    true,
                    true
                )
                enabled = true
            }
            visualizer = viz
            true
        }.onFailure { err ->
            Log.w(TAG, "Visualizer unavailable on this session: ${err.message}")
        }.getOrDefault(false)
    }

    /**
     * Pure-Kotlin zero-permission 16-bit PCM WAV amplitude envelope extractor.
     * Used when Android native TTS synthesizes to a temporary WAV file so the Arc Reactor
     * and 3D Holographic Face sync accurately to actual speech syllables without extra permissions.
     */
    fun extractWavAmplitudeEnvelope(
        wavFile: File,
        windowMs: Int = 45
    ): Pair<FloatArray, Int> {
        return runCatching {
            val bytes = wavFile.readBytes()
            if (bytes.size < 44) return Pair(FloatArray(0), windowMs)

            val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
            var offset = 12
            var sampleRate = 22050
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
                    sampleRate = buf.getInt(bodyStart + 4).coerceAtLeast(8000)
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

            if (dataOffset < 0 || dataSize <= 0 || bitsPerSample != 16) {
                return Pair(FloatArray(0), windowMs)
            }

            val bytesPerFrame = channels * 2
            val framesPerWindow = ((sampleRate * windowMs) / 1000).coerceAtLeast(64)
            val bytesPerWindow = framesPerWindow * bytesPerFrame
            val windowCount = (dataSize / bytesPerWindow).coerceAtLeast(1)
            val envelope = FloatArray(windowCount)

            var maxRms = 0.001f
            for (w in 0 until windowCount) {
                val start = dataOffset + w * bytesPerWindow
                val end = (start + bytesPerWindow).coerceAtMost(dataOffset + dataSize - 1)
                var sumSq = 0.0
                var count = 0
                var pos = start
                while (pos + 1 < end) {
                    val sample = buf.getShort(pos).toDouble() / 32768.0
                    sumSq += sample * sample
                    count++
                    pos += bytesPerFrame
                }
                val rms = if (count > 0) sqrt(sumSq / count).toFloat() else 0f
                envelope[w] = rms
                if (rms > maxRms) maxRms = rms
            }

            val normFactor = (1f / maxRms.coerceAtLeast(0.08f)).coerceAtMost(6.5f)
            for (i in envelope.indices) {
                envelope[i] = (envelope[i] * normFactor).coerceIn(0f, 1f)
            }
            Pair(envelope, windowMs)
        }.getOrDefault(Pair(FloatArray(0), windowMs))
    }

    fun amplitudeToViseme(amplitude: Float, spectralBrightness: Float): VisemeShape = when {
        amplitude < 0.08f -> VisemeShape.CLOSED
        amplitude > 0.72f -> VisemeShape.WIDE
        amplitude > 0.45f && spectralBrightness > 0.56f -> VisemeShape.EE
        amplitude > 0.42f && spectralBrightness < 0.40f -> VisemeShape.OH
        amplitude > 0.22f -> VisemeShape.AH
        else -> VisemeShape.OH
    }

    private fun releaseEffectsOnly() {
        runCatching {
            equalizer?.enabled = false
            equalizer?.release()
        }
        equalizer = null

        runCatching {
            presetReverb?.enabled = false
            presetReverb?.release()
        }
        presetReverb = null
    }

    private fun releaseVisualizerOnly() {
        runCatching {
            visualizer?.enabled = false
            visualizer?.release()
        }
        visualizer = null
        lastVisualizerCaptureMillis = 0L
    }

    fun release() {
        releaseVisualizerOnly()
        releaseEffectsOnly()
        smoothedLevel = 0f
    }
}
