package com.example.core.media

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import android.media.audiofx.BassBoost
import android.media.audiofx.LoudnessEnhancer
import android.media.audiofx.Virtualizer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.lang.ref.SoftReference
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * Real-time synchronized energy snapshot for the 7-second slow-motion cinematic intro lighting visuals
 * so every light ray, shockwave, and Dolby 3D soundwave arc pulses in lockstep with the audio.
 */
data class CinemaAudioPulse(
    val bassImpact: Float,
    val shimmerEnergy: Float,
    val surroundPan: Float // -1f (Left) .. +1f (Right)
)

/**
 * Procedural 44.1 kHz Stereo Dolby-3D Surround Cinema Intro Sound Engine (7.0-Second Slow-Motion Edition).
 *
 * Synthesizes a loud, weighty, slow-motion theater-grade Dolby 3D mix synchronized
 * millisecond-for-millisecond to the 7-second Iron Man slow-motion lighting sequence:
 *  - 0.00s - 1.95s : Slow 360-degree orbiting binaural spatial whoosh (ITD + ILD) + Arc turbine spool + deep sub riser
 *  - 1.38s - 1.96s : Resonant titanium faceplate lock + slow-motion rising repulsor eye-charge sweep
 *  - 1.95s         : Colossal slow-motion Dolby 3D sub-bass impact drop + 360-degree plasma light blast
 *  - 3.25s & 4.55s : Secondary & tertiary slow-motion spatial shockwave swells
 *  - 1.96s - 6.90s : Lush stereo-wide heroic synth-brass chord swell + multi-tap cinema hall reverb
 */
class DolbyCinemaIntroSoundEngine {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var playJob: Job? = null

    @Volatile
    private var activeTrack: AudioTrack? = null

    @Volatile
    private var virtualizer: Virtualizer? = null

    @Volatile
    private var bassBoost: BassBoost? = null

    @Volatile
    private var loudnessEnhancer: LoudnessEnhancer? = null

    /**
     * Synthesizes (or retrieves cached) 7.0s 44.1kHz stereo PCM master and plays it immediately
     * via AudioTrack with hardware 3D Virtualizer + BassBoost + LoudnessEnhancer.
     */
    fun playIntro(onPlaybackStarted: (() -> Unit)? = null) {
        stop()
        playJob = scope.launch {
            val pcm = getOrSynthesizeStereoMaster()
            if (!isActive) return@launch

            val byteCount = pcm.size * 2
            val minBuf = AudioTrack.getMinBufferSize(
                SAMPLE_RATE,
                AudioFormat.CHANNEL_OUT_STEREO,
                AudioFormat.ENCODING_PCM_16BIT
            ).coerceAtLeast(16_384)

            val track = runCatching {
                AudioTrack.Builder()
                    .setAudioAttributes(
                        AudioAttributes.Builder()
                            .setUsage(AudioAttributes.USAGE_MEDIA)
                            .setContentType(AudioAttributes.CONTENT_TYPE_MOVIE)
                            .build()
                    )
                    .setAudioFormat(
                        AudioFormat.Builder()
                            .setSampleRate(SAMPLE_RATE)
                            .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                            .setChannelMask(AudioFormat.CHANNEL_OUT_STEREO)
                            .build()
                    )
                    .setTransferMode(AudioTrack.MODE_STATIC)
                    .setBufferSizeInBytes(max(byteCount, minBuf))
                    .build()
            }.getOrNull() ?: return@launch

            activeTrack = track

            // Attach hardware Dolby-style 3D spatializer, sub-bass punch, and clean loudness lift
            val sessionId = track.audioSessionId
            if (sessionId > 0) {
                runCatching {
                    Virtualizer(0, sessionId).apply {
                        if (strengthSupported) {
                            setStrength(1000.toShort())
                        }
                        enabled = true
                        virtualizer = this
                    }
                }
                runCatching {
                    BassBoost(0, sessionId).apply {
                        if (strengthSupported) {
                            setStrength(750.toShort())
                        }
                        enabled = true
                        bassBoost = this
                    }
                }
                runCatching {
                    LoudnessEnhancer(sessionId).apply {
                        setTargetGain(320) // +3.2 dB clean theatrical loudness punch
                        enabled = true
                        loudnessEnhancer = this
                    }
                }
            }

            runCatching {
                track.write(pcm, 0, pcm.size)
                track.setVolume(1.0f)
                track.play()
                onPlaybackStarted?.invoke()
            }
        }
    }

    /**
     * Smoothly silences and releases AudioTrack + 3D audio effects when intro ends or is skipped.
     */
    fun stop() {
        playJob?.cancel()
        playJob = null

        val track = activeTrack
        activeTrack = null
        if (track != null) {
            runCatching {
                if (track.playState == AudioTrack.PLAYSTATE_PLAYING) {
                    track.setVolume(0f)
                    track.pause()
                    track.flush()
                    track.stop()
                }
            }
            runCatching { track.release() }
        }

        runCatching { virtualizer?.release() }
        virtualizer = null
        runCatching { bassBoost?.release() }
        bassBoost = null
        runCatching { loudnessEnhancer?.release() }
        loudnessEnhancer = null
    }

    companion object {
        const val SAMPLE_RATE = 44_100
        const val INTRO_DURATION_SEC = 7.00f
        const val IMPACT_TIME_SEC = 1.95f
        const val SECOND_WAVE_SEC = 3.25f
        const val THIRD_WAVE_SEC = 4.55f

        private const val TOTAL_FRAMES = (SAMPLE_RATE * INTRO_DURATION_SEC).toInt()
        private const val TWO_PI = 2.0 * PI

        @Volatile
        private var cachedMasterRef: SoftReference<ShortArray>? = null
        private val synthLock = Any()

        /**
         * Pre-warms the 7-second stereo master buffer off-main-thread so cold launches start instantaneously.
         */
        fun prewarmAsync() {
            if (cachedMasterRef?.get() != null) return
            CoroutineScope(Dispatchers.Default).launch {
                runCatching { getOrSynthesizeStereoMaster() }
            }
        }

        /**
         * Deterministic slow-motion audio-visual energy curve locked to the exact 7-second cinema master.
         */
        fun computeEnergyAtSec(tSec: Float): CinemaAudioPulse {
            val t = tSec.coerceIn(0f, INTRO_DURATION_SEC)
            val preCharge = if (t < IMPACT_TIME_SEC) {
                val p = (t / IMPACT_TIME_SEC)
                p * p * 0.65f
            } else {
                0f
            }
            val impactDecay = if (t >= IMPACT_TIME_SEC) {
                val dt = t - IMPACT_TIME_SEC
                exp(-dt * 1.15f)
            } else {
                0f
            }
            val secondRipple = if (t >= SECOND_WAVE_SEC) {
                val dt = t - SECOND_WAVE_SEC
                exp(-dt * 1.95f) * 0.48f
            } else {
                0f
            }
            val thirdRipple = if (t >= THIRD_WAVE_SEC) {
                val dt = t - THIRD_WAVE_SEC
                exp(-dt * 2.25f) * 0.34f
            } else {
                0f
            }
            val bass = (preCharge * 0.52f + impactDecay * 1.0f + secondRipple + thirdRipple).coerceIn(0f, 1f)

            val shimmer = when {
                t < 1.38f -> (t / 1.38f) * 0.36f
                t < IMPACT_TIME_SEC -> 0.36f + ((t - 1.38f) / (IMPACT_TIME_SEC - 1.38f)) * 0.64f
                t < 5.85f -> (0.88f * exp(-(t - IMPACT_TIME_SEC) * 0.25f) +
                    0.18f * (0.5f + 0.5f * sin((t - IMPACT_TIME_SEC) * 2.6f)))
                else -> ((INTRO_DURATION_SEC - t) / (INTRO_DURATION_SEC - 5.85f)).coerceIn(0f, 1f) * 0.42f
            }.coerceIn(0f, 1f)

            val pan = if (t < IMPACT_TIME_SEC) {
                sin((t / IMPACT_TIME_SEC) * 2.0f * PI.toFloat())
            } else {
                sin((t - IMPACT_TIME_SEC) * 1.25f) * 0.70f
            }

            return CinemaAudioPulse(
                bassImpact = bass,
                shimmerEnergy = shimmer,
                surroundPan = pan.coerceIn(-1f, 1f)
            )
        }

        private fun getOrSynthesizeStereoMaster(): ShortArray {
            cachedMasterRef?.get()?.let { return it }
            synchronized(synthLock) {
                cachedMasterRef?.get()?.let { return it }
                val synthesized = synthesizeDolby3DCinemaMaster()
                cachedMasterRef = SoftReference(synthesized)
                return synthesized
            }
        }

        private fun synthesizeDolby3DCinemaMaster(): ShortArray {
            val dryL = FloatArray(TOTAL_FRAMES)
            val dryR = FloatArray(TOTAL_FRAMES)

            // Deterministic LCG PRNG for crisp spatial whoosh & slow-motion plasma crackles
            var rngState = 0x5A17C0DE_1337BEEFL
            fun nextWhiteNoise(): Float {
                rngState = rngState * 6364136223846793005L + 1442695040888963407L
                val bits = ((rngState ushr 33).toInt() and 0x7FFF_FFFF)
                return (bits / 1073741823.5f) - 1.0f
            }

            // Phase accumulators for click-free slow-motion frequency sweeps
            var turbinePhase = 0.0
            var riserPhase1 = 0.0
            var riserPhase2 = 0.0
            var repulsorPhase = 0.0
            var boomSubPhase = 0.0
            var boomPunchPhase = 0.0
            var ripplePhase2 = 0.0
            var ripplePhase3 = 0.0

            // Heroic D-Major9 / Lydian Cinema Brass-Synth chord voices
            val chordFreqs = doubleArrayOf(
                73.42,   // D2 (deep cinema foundation)
                110.00,  // A2 (power fifth)
                146.83,  // D3
                220.00,  // A3
                293.66,  // D4
                369.99,  // F#4 (heroic major third)
                440.00,  // A4
                554.37,  // C#5 (shimmering major 7th)
                659.25   // E5 (soaring 9th)
            )
            val chordWeights = floatArrayOf(0.32f, 0.24f, 0.22f, 0.19f, 0.16f, 0.15f, 0.13f, 0.10f, 0.09f)
            val chordPhasesL = DoubleArray(chordFreqs.size)
            val chordPhasesR = DoubleArray(chordFreqs.size)

            // Simple 1-pole filters for sweeping whoosh & plasma sparkle
            var whooshLp = 0f
            var whooshHpPrev = 0f
            var whooshHpOut = 0f
            var crackleHpPrev = 0f

            // Circular buffer for authentic binaural ITD (Interaural Time Difference up to 0.7ms = 32 samples)
            val itdRing = FloatArray(64)
            var itdWriteIdx = 0

            val invSr = 1.0 / SAMPLE_RATE

            for (i in 0 until TOTAL_FRAMES) {
                val t = (i * invSr).toFloat()
                var sL = 0f
                var sR = 0f

                // ------------------------------------------------------------------
                // 1. SLOW 360° ORBITING BINAURAL WHOOSH + ARC TURBINE SPOOL (0.00s - 2.04s)
                // ------------------------------------------------------------------
                if (t < 2.08f) {
                    val p = (t / IMPACT_TIME_SEC).coerceIn(0f, 1f)
                    val env = sin(min(1f, t / 0.24f) * (PI / 2.0)).toFloat() *
                        (if (t > IMPACT_TIME_SEC - 0.03f) exp(-(t - (IMPACT_TIME_SEC - 0.03f)) * 18f) else 1f)

                    // Filtered slow swirling wind/energy whoosh
                    val rawNoise = nextWhiteNoise()
                    val lpAlpha = (0.03f + p * p * 0.30f).coerceIn(0.025f, 0.40f)
                    whooshLp += lpAlpha * (rawNoise - whooshLp)
                    whooshHpOut = 0.95f * (whooshHpOut + whooshLp - whooshHpPrev)
                    whooshHpPrev = whooshLp

                    // Slow majestic Arc-Reactor turbine spool (68 Hz -> 520 Hz)
                    val turbineFreq = 68.0 + 452.0 * (p * p * p)
                    turbinePhase += TWO_PI * turbineFreq * invSr
                    val turbine = (
                        sin(turbinePhase) * 0.62 +
                            sin(turbinePhase * 2.0) * 0.28 +
                            sin(turbinePhase * 3.0) * 0.14
                        ).toFloat() * (0.25f + 0.75f * p)

                    val orbitMono = (whooshHpOut * 1.12f + turbine * 0.55f) * env * 0.72f
                    itdRing[itdWriteIdx] = orbitMono

                    // Smooth 360° surround orbit around the head, converging dead-center at t=1.95s
                    val azimuth = (-PI + p * 2.0 * PI).toFloat()
                    val pan = sin(azimuth) // -1 (Left) -> +1 (Right) -> 0 (Center)
                    val gainL = sqrt((1f - pan) * 0.5f)
                    val gainR = sqrt((1f + pan) * 0.5f)

                    val delaySamplesL = ((max(0f, pan)) * 28f).toInt()
                    val delaySamplesR = ((max(0f, -pan)) * 28f).toInt()
                    val delayedL = itdRing[(itdWriteIdx - delaySamplesL) and 63]
                    val delayedR = itdRing[(itdWriteIdx - delaySamplesR) and 63]
                    itdWriteIdx = (itdWriteIdx + 1) and 63

                    sL += delayedL * gainL
                    sR += delayedR * gainR

                    // Deep slow-motion THX/Dolby Sub-Bass tension riser (34 Hz -> 76 Hz + octave)
                    val riserFreq = 34.0 + 42.0 * (p * p)
                    riserPhase1 += TWO_PI * riserFreq * invSr
                    riserPhase2 += TWO_PI * (riserFreq * 2.0) * invSr
                    val riserAmp = (p * p) * env * 0.54f
                    val riserSample = (sin(riserPhase1) * 0.75 + sin(riserPhase2) * 0.35).toFloat() * riserAmp
                    sL += riserSample
                    sR += riserSample
                }

                // ------------------------------------------------------------------
                // 2. SLOW-MOTION TITANIUM FACEPLATE LOCK & REPULSOR CHARGE (1.38s - 1.99s)
                // ------------------------------------------------------------------
                if (t in 1.38f..2.02f) {
                    val dtLock = t - 1.38f
                    // Heavy metallic titanium helmet lock clank at t = 1.38s
                    if (dtLock < 0.24f) {
                        val clankEnv = exp(-dtLock * 22f)
                        val clank = (
                            sin(TWO_PI * 980.0 * dtLock) * 0.45 +
                                sin(TWO_PI * 1640.0 * dtLock) * 0.35 +
                                sin(TWO_PI * 2680.0 * dtLock) * 0.24 +
                                sin(TWO_PI * 3920.0 * dtLock) * 0.16
                            ).toFloat() * clankEnv * 0.58f
                        sL += clank * 0.95f
                        sR += clank * 1.05f
                    }
                    // Slow-motion repulsor eye-ignition whine (360 Hz -> 2250 Hz over 0.57s)
                    val rp = (dtLock / 0.57f).coerceIn(0f, 1f)
                    val repFreq = 360.0 + 1890.0 * (rp * rp)
                    repulsorPhase += TWO_PI * repFreq * invSr
                    val repEnv = sin(min(1f, dtLock / 0.08f) * (PI / 2.0)).toFloat() *
                        (if (t > IMPACT_TIME_SEC - 0.01f) exp(-(t - (IMPACT_TIME_SEC - 0.01f)) * 24f) else 1f)
                    val repWave = (
                        sin(repulsorPhase) * 0.64 +
                            sin(repulsorPhase * 2.01) * 0.26 +
                            sin(repulsorPhase * 0.5) * 0.22
                        ).toFloat() * repEnv * (0.28f + 0.44f * rp)
                    val repPan = sin(dtLock * 14f) * 0.30f
                    sL += repWave * (1f - repPan)
                    sR += repWave * (1f + repPan)
                }

                // ------------------------------------------------------------------
                // 3. COLOSSAL SLOW-MOTION DOLBY 3D IMPACT BOOM (Exact Sync at t = 1.95s)
                // ------------------------------------------------------------------
                if (t >= IMPACT_TIME_SEC) {
                    val dt = t - IMPACT_TIME_SEC

                    // Long, weighty slow-motion cinema sub-bass drop: 145 Hz -> 32 Hz
                    val subFreq = 32.0 + 113.0 * exp(-dt * 3.1)
                    boomSubPhase += TWO_PI * subFreq * invSr
                    val subAttack = min(1f, dt / 0.008f)
                    val subDecay = exp(-dt * 0.78f)
                    val subSample = (
                        sin(boomSubPhase) * 0.82 +
                            sin(boomSubPhase * 2.0) * 0.44 + // Upper sub harmonic so phone speakers hit HARD!
                            sin(boomSubPhase * 3.0) * 0.16
                        ).toFloat() * subAttack * subDecay * 1.08f

                    // Weighty slow-motion chest-thump transient punch
                    val punchFreq = 58.0 + 168.0 * exp(-dt * 15.5)
                    boomPunchPhase += TWO_PI * punchFreq * invSr
                    val punchSample = sin(boomPunchPhase).toFloat() * subAttack * exp(-dt * 8.5f) * 0.74f

                    // Wide stereo shockwave air-blast wash
                    val blastEnv = subAttack * exp(-dt * 4.5f)
                    val blastL = nextWhiteNoise() * blastEnv * 0.45f
                    val blastR = nextWhiteNoise() * blastEnv * 0.45f

                    sL += subSample + punchSample + blastL
                    sR += subSample + punchSample + blastR

                    // ------------------------------------------------------------------
                    // 4. SECONDARY & TERTIARY SLOW-MOTION SHOCKWAVE RIPPLES (3.25s & 4.55s)
                    // ------------------------------------------------------------------
                    if (t >= SECOND_WAVE_SEC) {
                        val dt2 = t - SECOND_WAVE_SEC
                        val rFreq2 = 42.0 + 68.0 * exp(-dt2 * 4.2)
                        ripplePhase2 += TWO_PI * rFreq2 * invSr
                        val rEnv2 = min(1f, dt2 / 0.025f) * exp(-dt2 * 1.65f)
                        val rWave2 = (sin(ripplePhase2) * 0.72 + sin(ripplePhase2 * 2.0) * 0.36).toFloat() * rEnv2 * 0.50f
                        val rPan2 = cos(dt2 * 4.0f) * 0.38f
                        sL += rWave2 * (1f - rPan2)
                        sR += rWave2 * (1f + rPan2)
                    }

                    if (t >= THIRD_WAVE_SEC) {
                        val dt3 = t - THIRD_WAVE_SEC
                        val rFreq3 = 48.0 + 54.0 * exp(-dt3 * 4.5)
                        ripplePhase3 += TWO_PI * rFreq3 * invSr
                        val rEnv3 = min(1f, dt3 / 0.03f) * exp(-dt3 * 1.85f)
                        val rWave3 = (sin(ripplePhase3) * 0.70 + sin(ripplePhase3 * 2.0) * 0.32).toFloat() * rEnv3 * 0.38f
                        val rPan3 = -sin(dt3 * 3.6f) * 0.42f
                        sL += rWave3 * (1f - rPan3)
                        sR += rWave3 * (1f + rPan3)
                    }

                    // ------------------------------------------------------------------
                    // 5. SLOW-MOTION 360° ELECTRIC PLASMA SPARKS & SHIMMER (1.95s - 5.40s)
                    // ------------------------------------------------------------------
                    if (dt < 3.55f) {
                        val sparkGate = exp(-dt * 0.92f)
                        val n = nextWhiteNoise()
                        val hpSpark = n - crackleHpPrev
                        crackleHpPrev = n
                        val sparkBurst = if (abs(n) > 0.78f) hpSpark * 0.38f else hpSpark * 0.05f
                        val sparkPan = sin(dt * 7.8f)
                        sL += sparkBurst * sparkGate * (0.65f - 0.35f * sparkPan)
                        sR += sparkBurst * sparkGate * (0.65f + 0.35f * sparkPan)
                    }

                    // ------------------------------------------------------------------
                    // 6. HEROIC SLOW-MOTION DOLBY 3D STEREO SYNTH-BRASS CHORD SWELL (1.96s - 6.95s)
                    // ------------------------------------------------------------------
                    val padAttack = min(1f, dt / 0.55f)
                    val padTail = if (t > 5.45f) {
                        val fadeP = ((t - 5.45f) / (INTRO_DURATION_SEC - 5.45f)).coerceIn(0f, 1f)
                        (1f - fadeP) * (1f - fadeP)
                    } else {
                        1f
                    }
                    val padEnv = padAttack * padTail * 0.64f

                    // Slow, hypnotic 3D surround chorus wave breathing across Left & Right
                    val stereoBreath = sin(dt * 1.15f) * 0.28f
                    var chordL = 0f
                    var chordR = 0f
                    for (v in chordFreqs.indices) {
                        val baseF = chordFreqs[v]
                        val detune = if (v % 2 == 0) 1.0032 else 0.9968
                        chordPhasesL[v] += TWO_PI * baseF * invSr
                        chordPhasesR[v] += TWO_PI * (baseF * detune) * invSr
                        val w = chordWeights[v]
                        val waveL = (sin(chordPhasesL[v]) + 0.26 * sin(chordPhasesL[v] * 2.0)).toFloat()
                        val waveR = (sin(chordPhasesR[v]) + 0.26 * sin(chordPhasesR[v] * 2.0)).toFloat()
                        val voiceSpread = if (v % 2 == 0) (1f + stereoBreath) else (1f - stereoBreath)
                        chordL += waveL * w * voiceSpread
                        chordR += waveR * w * (2f - voiceSpread)
                    }
                    sL += chordL * padEnv
                    sR += chordR * padEnv
                }

                // Smooth final-frame fade-out safety so zero click on release
                val endFade = if (i > TOTAL_FRAMES - 2200) {
                    (TOTAL_FRAMES - i).coerceAtLeast(0) / 2200f
                } else {
                    1f
                }

                dryL[i] = sL * endFade
                dryR[i] = sR * endFade
            }

            // ------------------------------------------------------------------
            // 7. STEREO CINEMA HALL REVERB (Cross-channel 3D Dolby spatial depth)
            // ------------------------------------------------------------------
            val wetL = dryL.copyOf()
            val wetR = dryR.copyOf()
            val tapsL = intArrayOf(1283, 1907, 2963, 4127, 5413)
            val tapsR = intArrayOf(1451, 2137, 3251, 4493, 5801)
            val tapGains = floatArrayOf(0.24f, 0.19f, 0.15f, 0.11f, 0.08f)

            for (i in 0 until TOTAL_FRAMES) {
                var revL = 0f
                var revR = 0f
                for (k in tapsL.indices) {
                    val idxL = i - tapsL[k]
                    val idxR = i - tapsR[k]
                    if (idxL >= 0) {
                        revL += (if (k % 2 == 0) dryL[idxL] else dryR[idxL]) * tapGains[k]
                    }
                    if (idxR >= 0) {
                        revR += (if (k % 2 == 0) dryR[idxR] else dryL[idxR]) * tapGains[k]
                    }
                }
                wetL[i] = dryL[i] + revL
                wetR[i] = dryR[i] + revR
            }

            // ------------------------------------------------------------------
            // 8. MASTER CINEMA LOUDNESS MAXIMIZER & PEAK NORMALIZATION (-0.4 dBFS)
            // ------------------------------------------------------------------
            var peak = 0.001f
            for (i in 0 until TOTAL_FRAMES) {
                val satL = tanh((wetL[i] * 1.48f).toDouble()).toFloat()
                val satR = tanh((wetR[i] * 1.48f).toDouble()).toFloat()
                wetL[i] = satL
                wetR[i] = satR
                val aL = abs(satL)
                val aR = abs(satR)
                if (aL > peak) peak = aL
                if (aR > peak) peak = aR
            }

            val normGain = (0.95f / peak) * Short.MAX_VALUE
            val interleaved = ShortArray(TOTAL_FRAMES * 2)
            for (i in 0 until TOTAL_FRAMES) {
                val outL = (wetL[i] * normGain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                val outR = (wetR[i] * normGain).toInt().coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
                interleaved[i * 2] = outL
                interleaved[i * 2 + 1] = outR
            }

            return interleaved
        }
    }
}
