package com.example.core.livesoul

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.math.sin

private const val TAG = "AmbientPianoSynth"

/**
 * Lightweight procedural ambient soft-piano chord synthesizer (24kHz mono PCM)
 * designed to play gently underneath JARVIS poetry recitations or soothing empathy talks.
 * Uses warm electric-piano harmonics with slow arpeggiation and automatic ducking while JARVIS speaks.
 */
class AmbientPianoSynthesizer(
    private val scope: CoroutineScope
) {
    private val sampleRate = 24_000
    private var synthJob: Job? = null
    private var audioTrack: AudioTrack? = null

    @Volatile
    private var isDucked: Boolean = false

    @Volatile
    private var running: Boolean = false

    // Soothing cinematic progression: Cmaj7 -> Am9 -> Fmaj7 -> G6 (Hz)
    private val chords = listOf(
        doubleArrayOf(130.81, 196.00, 246.94, 329.63, 392.00), // Cmaj7
        doubleArrayOf(110.00, 164.81, 220.00, 246.94, 329.63), // Am9
        doubleArrayOf(87.31, 174.61, 220.00, 261.63, 329.63),  // Fmaj7
        doubleArrayOf(98.00, 196.00, 246.94, 293.66, 329.63)   // G6
    )

    fun setDucked(ducked: Boolean) {
        isDucked = ducked
    }

    fun start() {
        if (running) return
        running = true
        synthJob = scope.launch(Dispatchers.Default) {
            val minBuf = AudioTrack.getMinBufferSize(
                sampleRate,
                AudioFormat.CHANNEL_OUT_MONO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(4800)

            val track = try {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MUSIC)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(sampleRate)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STREAM)
                    .setBufferSizeInBytes(minBuf * 2)
                    .build()
            } catch (e: Exception) {
                Log.w(TAG, "Unable to initialize ambient piano AudioTrack", e)
                running = false
                return@launch
            }

            audioTrack = track
            try {
                track.play()
                val chunkSamples = 1200 // 50ms chunks
                val pcmBuffer = ShortArray(chunkSamples)
                val chordDurationSec = 4.6
                var globalSample = 0L
                var currentGain = 0.085

                while (isActive && running) {
                    val targetGain = if (isDucked) 0.045 else 0.095
                    for (i in 0 until chunkSamples) {
                        currentGain += (targetGain - currentGain) * 0.0008
                        val tSec = globalSample.toDouble() / sampleRate.toDouble()
                        val chordIdx = ((tSec / chordDurationSec).toInt()) % chords.size
                        val localT = tSec % chordDurationSec
                        val notes = chords[chordIdx]

                        var mix = 0.0
                        for (n in notes.indices) {
                            // Gentle staggered arpeggio entry every 0.28s
                            val noteT = localT - (n * 0.28)
                            if (noteT > 0.0) {
                                val freq = notes[n]
                                // Soft attack + warm exponential piano decay
                                val attack = (noteT / 0.035).coerceAtMost(1.0)
                                val decay = exp(-noteT * 0.72)
                                val env = attack * decay
                                val w = 2.0 * PI * freq * noteT
                                // Warm fundamental + delicate Rhodes 2nd & 3rd overtones
                                val tone = sin(w) * 0.74 + sin(2.0 * w) * 0.19 + sin(3.0 * w) * 0.07
                                mix += tone * env * (if (n == 0) 0.30 else 0.20)
                            }
                        }

                        // Soft fade-out at tail of chord bar for seamless transition
                        val tailFade = if (localT > chordDurationSec - 0.35) {
                            ((chordDurationSec - localT) / 0.35).coerceIn(0.0, 1.0)
                        } else {
                            1.0
                        }

                        val sampleVal = (mix * tailFade * currentGain * Short.MAX_VALUE)
                            .roundToInt()
                            .coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt())
                        pcmBuffer[i] = sampleVal.toShort()
                        globalSample++
                    }

                    if (!running) break
                    track.write(pcmBuffer, 0, pcmBuffer.size, AudioTrack.WRITE_BLOCKING)
                }
            } catch (e: Exception) {
                Log.w(TAG, "Ambient piano playback ended: ${e.localizedMessage}")
            } finally {
                releaseTrack(track)
            }
        }
    }

    fun stop() {
        running = false
        synthJob?.cancel()
        synthJob = null
        audioTrack?.let { releaseTrack(it) }
        audioTrack = null
    }

    private fun releaseTrack(track: AudioTrack) {
        try {
            track.pause()
            track.flush()
            track.stop()
        } catch (_: Exception) {
        }
        try {
            track.release()
        } catch (_: Exception) {
        }
    }
}
