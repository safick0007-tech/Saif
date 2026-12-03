package com.example.core.livesoul

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.AutomaticGainControl
import android.media.audiofx.NoiseSuppressor
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.sqrt

data class VoiceCalibrationUiState(
    val isCalibrating: Boolean = false,
    val phaseLabel: String = "",
    val progress: Float = 0f,
    val liveRms: Float = 0f,
    val resultMessage: String? = null
)

data class VoiceCalibrationResult(
    val optimalThreshold: Float,
    val ambientNoiseRms: Float,
    val userVoiceRms: Float
)

/**
 * 3-second real-time microphone noise floor & close-voice calibrator.
 * - Phase 1 (1.2s): Samples ambient room noise (fans, AC, distant voices)
 * - Phase 2 (1.8s): Samples the user's normal close speaking voice
 * Computes the optimal RMS Noise Gate threshold so background noise is dropped cleanly.
 */
class VoiceGateCalibrator(private val context: Context) {

    @SuppressLint("MissingPermission")
    suspend fun calibrateThreeSeconds(
        onProgress: (VoiceCalibrationUiState) -> Unit
    ): VoiceCalibrationResult = withContext(Dispatchers.IO) {
        val granted = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.RECORD_AUDIO
        ) == PackageManager.PERMISSION_GRANTED
        require(granted) { "Microphone permission is required to calibrate your voice." }

        val sampleRate = 16_000
        val minBuf = AudioRecord.getMinBufferSize(
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT
        ).coerceAtLeast(3200)

        var record = AudioRecord(
            MediaRecorder.AudioSource.VOICE_COMMUNICATION,
            sampleRate,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
            minBuf * 2
        )
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            record = AudioRecord(
                MediaRecorder.AudioSource.MIC,
                sampleRate,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 2
            )
        }
        if (record.state != AudioRecord.STATE_INITIALIZED) {
            record.release()
            throw IllegalStateException("Could not open microphone for calibration.")
        }

        val sessionId = record.audioSessionId
        val ns = runCatching {
            if (NoiseSuppressor.isAvailable()) NoiseSuppressor.create(sessionId)?.apply { enabled = true } else null
        }.getOrNull()
        val aec = runCatching {
            if (AcousticEchoCanceler.isAvailable()) AcousticEchoCanceler.create(sessionId)?.apply { enabled = true } else null
        }.getOrNull()
        val agc = runCatching {
            if (AutomaticGainControl.isAvailable()) AutomaticGainControl.create(sessionId)?.apply { enabled = true } else null
        }.getOrNull()

        val ambientSamples = mutableListOf<Float>()
        val voiceSamples = mutableListOf<Float>()
        val frame = ByteArray(1920) // 60ms

        try {
            record.startRecording()
            val startMs = System.currentTimeMillis()
            val totalMs = 3_000L
            val ambientPhaseMs = 1_200L

            while (isActive) {
                val elapsed = System.currentTimeMillis() - startMs
                if (elapsed >= totalMs) break

                val read = record.read(frame, 0, frame.size)
                if (read <= 0) continue

                val rms = computeRms(frame, read)
                val inAmbientPhase = elapsed < ambientPhaseMs
                if (inAmbientPhase) {
                    ambientSamples.add(rms)
                } else {
                    voiceSamples.add(rms)
                }

                val progress = (elapsed.toFloat() / totalMs.toFloat()).coerceIn(0f, 1f)
                val phaseText = if (inAmbientPhase) {
                    "1/2 Stay quiet... measuring room noise"
                } else {
                    "2/2 Speak naturally now (e.g. 'Hey Jarvis')..."
                }
                onProgress(
                    VoiceCalibrationUiState(
                        isCalibrating = true,
                        phaseLabel = phaseText,
                        progress = progress,
                        liveRms = (rms * 4.5f).coerceIn(0f, 1f),
                        resultMessage = null
                    )
                )
            }
        } finally {
            runCatching { ns?.release() }
            runCatching { aec?.release() }
            runCatching { agc?.release() }
            runCatching { record.stop() }
            runCatching { record.release() }
        }

        val sortedAmbient = ambientSamples.sorted()
        val ambientP85 = if (sortedAmbient.isNotEmpty()) {
            sortedAmbient[((sortedAmbient.size - 1) * 0.85f).toInt()]
        } else 0.015f

        val sortedVoice = voiceSamples.sorted()
        val voiceP85 = if (sortedVoice.isNotEmpty()) {
            sortedVoice[((sortedVoice.size - 1) * 0.85f).toInt()]
        } else 0.09f

        // Place gate comfortably above ambient noise floor while catching clear close speech
        val optimal = if (voiceP85 > ambientP85 * 1.6f) {
            (ambientP85 + (voiceP85 - ambientP85) * 0.34f).coerceIn(0.022f, 0.145f)
        } else {
            maxOf(ambientP85 * 1.8f, 0.045f).coerceIn(0.025f, 0.145f)
        }

        VoiceCalibrationResult(
            optimalThreshold = optimal,
            ambientNoiseRms = ambientP85,
            userVoiceRms = voiceP85
        )
    }

    private fun computeRms(bytes: ByteArray, length: Int): Float {
        val sampleCount = length / 2
        if (sampleCount <= 0) return 0f
        val bb = ByteBuffer.wrap(bytes, 0, sampleCount * 2).order(ByteOrder.LITTLE_ENDIAN)
        var sumSq = 0.0
        for (i in 0 until sampleCount) {
            val s = bb.short.toDouble() / 32768.0
            sumSq += s * s
        }
        return sqrt(sumSq / sampleCount).toFloat().coerceIn(0f, 1f)
    }
}
