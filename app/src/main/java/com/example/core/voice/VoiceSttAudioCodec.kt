package com.example.core.voice

import android.media.MediaCodec
import android.media.MediaCodecInfo
import android.media.MediaFormat
import android.util.Base64
import android.util.Log
import com.example.core.ai.GeminiKeyRotator
import com.example.core.ai.GroqChatClient
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.MultipartBody
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import kotlin.math.abs
import kotlin.math.sqrt

private const val CODEC_TAG = "VoiceSttAudioCodec"

internal sealed interface GeminiSttResult {
    data class Transcript(val text: String) : GeminiSttResult
    data object SilenceOrNoise : GeminiSttResult
    data class ApiUnavailable(val reason: String) : GeminiSttResult
}

/**
 * Shared studio-clarity speech DSP + hardware 16 kbps AAC-LC ADTS (~2 KB/sec) encoder +
 * normalized WAV fallback + multi-key Gemini Flash STT client used by both
 * [JarvisWakeWordService] (100% zero-beep "Hey Jarvis") and [VoiceEngine].
 */
internal object VoiceSttAudioCodec {

    fun computePcm16Rms(pcmBytes: ByteArray): Float {
        val sampleCount = pcmBytes.size / 2
        if (sampleCount <= 0) return 0f
        var sumSq = 0.0
        var i = 0
        while (i < sampleCount) {
            val lo = pcmBytes[i * 2].toInt() and 0xFF
            val hi = pcmBytes[i * 2 + 1].toInt()
            val s = ((hi shl 8) or lo).toShort() / 32768f
            sumSq += (s * s).toDouble()
            i++
        }
        return sqrt(sumSq / sampleCount).toFloat()
    }

    /**
     * Studio vocal clarity pre-processor:
     * - Continuous speech-presence pre-emphasis sharpens Bengali & English consonants.
     * - Smooth auto-leveling gain (up to 5.5x for soft/distant voices) + soft-knee limiter.
     */
    fun enhanceVoicePcm16ForClarity(pcm16Bytes: ByteArray): ByteArray {
        val sampleCount = pcm16Bytes.size / 2
        if (sampleCount <= 1) return ByteArray(0)

        val floats = FloatArray(sampleCount)
        var prevX = 0f
        var sumSq = 0.0
        var peak = 0f
        var i = 0
        while (i < sampleCount) {
            val lo = pcm16Bytes[i * 2].toInt() and 0xFF
            val hi = pcm16Bytes[i * 2 + 1].toInt()
            val x = ((hi shl 8) or lo).toShort() / 32768f
            val pre = x - 0.42f * prevX
            prevX = x
            floats[i] = pre
            sumSq += (pre * pre).toDouble()
            val a = abs(pre)
            if (a > peak) peak = a
            i++
        }
        val rms = sqrt(sumSq / sampleCount).toFloat()
        if (peak < 0.0007f) return ByteArray(0)

        val rmsGain = if (rms > 0.0012f) 0.24f / rms else 1f
        val peakCapGain = if (peak > 0.0025f) 0.92f / peak else 1f
        val gain = minOf(rmsGain, peakCapGain * 1.45f).coerceIn(1.0f, 8.5f)

        val out = ByteArray(sampleCount * 2)
        var j = 0
        while (j < sampleCount) {
            val boosted = floats[j] * gain
            val limited = when {
                boosted > 0.78f -> 0.78f + 0.22f * ((boosted - 0.78f) / (1f + (boosted - 0.78f) * 3.5f))
                boosted < -0.78f -> -0.78f - 0.22f * ((-boosted - 0.78f) / (1f + (-boosted - 0.78f) * 3.5f))
                else -> boosted
            }
            val s = (limited * 32767f).toInt().coerceIn(-32_768, 32_767)
            out[j * 2] = (s and 0xFF).toByte()
            out[j * 2 + 1] = ((s shr 8) and 0xFF).toByte()
            j++
        }
        return out
    }

    fun encodeBestGeminiSttAudio(
        pcm16Bytes: ByteArray,
        isSlowNetwork: Boolean
    ): Pair<ByteArray, String> {
        val enhancedPcm16k = enhanceVoicePcm16ForClarity(pcm16Bytes)
        if (enhancedPcm16k.isEmpty()) return ByteArray(0) to "audio/wav"

        val targetBitrate = if (isSlowNetwork) 12_000 else 24_000
        val aacBytes = encodePcm16kToAacAdts(enhancedPcm16k, bitRateBps = targetBitrate)
        if (aacBytes != null && aacBytes.size >= 120) {
            return aacBytes to "audio/aac"
        }
        return encodeNormalizedWav(
            pcm16Bytes = enhancedPcm16k,
            downsampleTo8kHz = isSlowNetwork,
            alreadyEnhanced = true
        ) to "audio/wav"
    }

    fun encodePcm16kToAacAdts(pcm16kBytes: ByteArray, bitRateBps: Int = 16_000): ByteArray? {
        var codec: MediaCodec? = null
        return try {
            val sampleRate = 16_000
            val channelCount = 1
            val format = MediaFormat.createAudioFormat(
                MediaFormat.MIMETYPE_AUDIO_AAC,
                sampleRate,
                channelCount
            ).apply {
                setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC)
                setInteger(MediaFormat.KEY_BIT_RATE, bitRateBps)
                setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 16_384)
            }

            codec = MediaCodec.createEncoderByType(MediaFormat.MIMETYPE_AUDIO_AAC)
            codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE)
            codec.start()

            val outStream = ByteArrayOutputStream((pcm16kBytes.size / 12).coerceAtLeast(1_024))
            val bufferInfo = MediaCodec.BufferInfo()
            val adtsHeader = ByteArray(7)
            var inputOffset = 0
            var inputDone = false
            var outputDone = false
            val deadlineMs = System.currentTimeMillis() + 1_800L

            while (!outputDone && System.currentTimeMillis() < deadlineMs) {
                if (!inputDone) {
                    val inIdx = codec.dequeueInputBuffer(8_000L)
                    if (inIdx >= 0) {
                        val inBuf: ByteBuffer? = codec.getInputBuffer(inIdx)
                        if (inBuf != null) {
                            inBuf.clear()
                            val remaining = pcm16kBytes.size - inputOffset
                            if (remaining <= 0) {
                                codec.queueInputBuffer(
                                    inIdx,
                                    0,
                                    0,
                                    (inputOffset.toLong() * 1_000_000L) / (sampleRate * 2L),
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                )
                                inputDone = true
                            } else {
                                val chunkLen = minOf(remaining, inBuf.capacity()) and 1.inv()
                                inBuf.put(pcm16kBytes, inputOffset, chunkLen)
                                val ptsUs = (inputOffset.toLong() * 1_000_000L) / (sampleRate * 2L)
                                inputOffset += chunkLen
                                val flags = if (inputOffset >= pcm16kBytes.size) {
                                    inputDone = true
                                    MediaCodec.BUFFER_FLAG_END_OF_STREAM
                                } else 0
                                codec.queueInputBuffer(inIdx, 0, chunkLen, ptsUs, flags)
                            }
                        }
                    }
                }

                val outIdx = codec.dequeueOutputBuffer(bufferInfo, 8_000L)
                if (outIdx >= 0) {
                    val outBuf = codec.getOutputBuffer(outIdx)
                    val isConfig = (bufferInfo.flags and MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0
                    if (outBuf != null && bufferInfo.size > 0 && !isConfig) {
                        outBuf.position(bufferInfo.offset)
                        outBuf.limit(bufferInfo.offset + bufferInfo.size)
                        val frameSize = bufferInfo.size
                        writeAdtsHeader16kMono(adtsHeader, frameSize + 7)
                        outStream.write(adtsHeader)
                        val aacFrame = ByteArray(frameSize)
                        outBuf.get(aacFrame)
                        outStream.write(aacFrame)
                    }
                    codec.releaseOutputBuffer(outIdx, false)
                    if ((bufferInfo.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0) {
                        outputDone = true
                    }
                }
            }

            if (outStream.size() >= 120) outStream.toByteArray() else null
        } catch (t: Throwable) {
            Log.w(CODEC_TAG, "Hardware AAC-ADTS encode skipped (${t.localizedMessage}); using WAV fallback")
            null
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
        }
    }

    private fun writeAdtsHeader16kMono(header: ByteArray, packetLen: Int) {
        val profile = 2 // AAC-LC
        val freqIdx = 8 // 16000 Hz
        val chanCfg = 1 // Mono
        header[0] = 0xFF.toByte()
        header[1] = 0xF1.toByte()
        header[2] = (((profile - 1) shl 6) + (freqIdx shl 2) + (chanCfg shr 2)).toByte()
        header[3] = (((chanCfg and 3) shl 6) + (packetLen shr 11)).toByte()
        header[4] = ((packetLen and 0x7FF) shr 3).toByte()
        header[5] = (((packetLen and 7) shl 5) + 0x1F).toByte()
        header[6] = 0xFC.toByte()
    }

    fun encodeNormalizedWav(
        pcm16Bytes: ByteArray,
        downsampleTo8kHz: Boolean,
        alreadyEnhanced: Boolean = false
    ): ByteArray {
        val sampleCount = pcm16Bytes.size / 2
        if (sampleCount <= 0) return ByteArray(0)

        var peak = 0
        val samples = ShortArray(sampleCount)
        var i = 0
        while (i < sampleCount) {
            val lo = pcm16Bytes[i * 2].toInt() and 0xFF
            val hi = pcm16Bytes[i * 2 + 1].toInt()
            val s = ((hi shl 8) or lo).toShort()
            samples[i] = s
            val absS = abs(s.toInt())
            if (absS > peak) peak = absS
            i++
        }

        val gain = if (!alreadyEnhanced && peak in 180..22_000) (23_500f / peak).coerceAtMost(4.8f) else 1f
        val outSampleRate = if (downsampleTo8kHz) 8_000 else 16_000
        val outSamplesCount = if (downsampleTo8kHz) sampleCount / 2 else sampleCount
        val dataSize = outSamplesCount * 2
        val wav = ByteArray(44 + dataSize)

        wav[0] = 'R'.code.toByte(); wav[1] = 'I'.code.toByte(); wav[2] = 'F'.code.toByte(); wav[3] = 'F'.code.toByte()
        writeLeInt(wav, 4, 36 + dataSize)
        wav[8] = 'W'.code.toByte(); wav[9] = 'A'.code.toByte(); wav[10] = 'V'.code.toByte(); wav[11] = 'E'.code.toByte()
        wav[12] = 'f'.code.toByte(); wav[13] = 'm'.code.toByte(); wav[14] = 't'.code.toByte(); wav[15] = ' '.code.toByte()
        writeLeInt(wav, 16, 16)
        writeLeShort(wav, 20, 1)
        writeLeShort(wav, 22, 1)
        writeLeInt(wav, 24, outSampleRate)
        writeLeInt(wav, 28, outSampleRate * 2)
        writeLeShort(wav, 32, 2)
        writeLeShort(wav, 34, 16)
        wav[36] = 'd'.code.toByte(); wav[37] = 'a'.code.toByte(); wav[38] = 't'.code.toByte(); wav[39] = 'a'.code.toByte()
        writeLeInt(wav, 40, dataSize)

        var outOffset = 44
        if (downsampleTo8kHz) {
            var idx = 0
            while (idx + 1 < sampleCount && outOffset + 1 < wav.size) {
                val c = idx
                val sM2 = samples[(c - 2).coerceAtLeast(0)].toFloat()
                val sM1 = samples[(c - 1).coerceAtLeast(0)].toFloat()
                val s0 = samples[c].toFloat()
                val sP1 = samples[(c + 1).coerceAtMost(sampleCount - 1)].toFloat()
                val sP2 = samples[(c + 2).coerceAtMost(sampleCount - 1)].toFloat()
                val filtered = -0.04f * sM2 + 0.24f * sM1 + 0.60f * s0 + 0.24f * sP1 - 0.04f * sP2
                val boosted = (filtered * gain).toInt().coerceIn(-32_768, 32_767)
                wav[outOffset] = (boosted and 0xFF).toByte()
                wav[outOffset + 1] = ((boosted shr 8) and 0xFF).toByte()
                outOffset += 2
                idx += 2
            }
        } else {
            var idx = 0
            while (idx < sampleCount && outOffset + 1 < wav.size) {
                val boosted = (samples[idx].toInt() * gain).toInt().coerceIn(-32_768, 32_767)
                wav[outOffset] = (boosted and 0xFF).toByte()
                wav[outOffset + 1] = ((boosted shr 8) and 0xFF).toByte()
                outOffset += 2
                idx++
            }
        }
        return wav
    }

    private fun writeLeInt(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
        buf[offset + 2] = ((value shr 16) and 0xFF).toByte()
        buf[offset + 3] = ((value shr 24) and 0xFF).toByte()
    }

    private fun writeLeShort(buf: ByteArray, offset: Int, value: Int) {
        buf[offset] = (value and 0xFF).toByte()
        buf[offset + 1] = ((value shr 8) and 0xFF).toByte()
    }

    fun transcribePcmWithGemini(
        httpClient: OkHttpClient,
        pcm16Bytes: ByteArray,
        rawGeminiKeys: String,
        prompt: String,
        isSlowNetwork: Boolean,
        forceWavFallback: Boolean = false
    ): GeminiSttResult {
        val candidateKeys = GeminiKeyRotator.acquireAllKeysPrioritized(rawGeminiKeys)
        if (candidateKeys.isEmpty()) return GeminiSttResult.ApiUnavailable("No Gemini keys configured")

        val (audioBytes, mimeType) = if (forceWavFallback) {
            val enhanced = enhanceVoicePcm16ForClarity(pcm16Bytes)
            if (enhanced.isEmpty()) return GeminiSttResult.SilenceOrNoise
            encodeNormalizedWav(enhanced, downsampleTo8kHz = isSlowNetwork, alreadyEnhanced = true) to "audio/wav"
        } else {
            encodeBestGeminiSttAudio(pcm16Bytes = pcm16Bytes, isSlowNetwork = isSlowNetwork)
        }
        if (audioBytes.size <= 44) return GeminiSttResult.SilenceOrNoise

        val audioBase64 = Base64.encodeToString(audioBytes, Base64.NO_WRAP)
        val models = if (isSlowNetwork) {
            listOf("gemini-2.5-flash-lite", "gemini-2.5-flash", "gemini-2.0-flash")
        } else {
            listOf("gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.0-flash")
        }
        var lastErrorReason = "No Gemini STT response"

        for (apiKey in candidateKeys) {
            var rotatedKey = false
            for (model in models) {
                val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
                val inlineData = JSONObject()
                    .put("mimeType", mimeType)
                    .put("data", audioBase64)
                val parts = JSONArray()
                    .put(JSONObject().put("inlineData", inlineData))
                    .put(JSONObject().put("text", prompt))
                val genConfig = JSONObject()
                    .put("temperature", 0.0)
                    .put("maxOutputTokens", 96)
                if (model.contains("2.5")) {
                    genConfig.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
                }
                val payload = JSONObject()
                    .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", parts)))
                    .put("generationConfig", genConfig)

                val req = Request.Builder()
                    .url(url)
                    .post(payload.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                    .build()

                var response = runCatching { httpClient.newCall(req).execute() }.getOrNull()
                if (response == null && isSlowNetwork) {
                    response = runCatching { httpClient.newCall(req).execute() }.getOrNull()
                }
                if (response == null) {
                    lastErrorReason = "Network timeout"
                    continue
                }
                var shouldRetryAsWav = false
                response.use { res ->
                    val bodyStr = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
                    if (res.isSuccessful) {
                        GeminiKeyRotator.markKeySuccess(apiKey)
                        val parsed = parseGeminiTranscriptText(bodyStr)
                        if (parsed.isBlank() ||
                            parsed.equals("EMPTY", ignoreCase = true) ||
                            parsed.equals("[EMPTY]", ignoreCase = true) ||
                            parsed.length < 2
                        ) {
                            return GeminiSttResult.SilenceOrNoise
                        }
                        return GeminiSttResult.Transcript(parsed)
                    }
                    lastErrorReason = "HTTP ${res.code}"
                    if (res.code == 400 && mimeType == "audio/aac" && !forceWavFallback) {
                        Log.w(CODEC_TAG, "Gemini rejected AAC-ADTS (HTTP 400) — retrying immediately with normalized WAV")
                        shouldRetryAsWav = true
                        return@use
                    }
                    if (GeminiKeyRotator.isRotatableErrorDetail(res.code, bodyStr)) {
                        GeminiKeyRotator.markKeyCooldown(apiKey, res.code, bodyStr)
                        rotatedKey = true
                        return@use
                    }
                    if (res.code == 404 || res.code == 503 || res.code == 500) {
                        return@use
                    }
                    return GeminiSttResult.ApiUnavailable("HTTP ${res.code}")
                }
                if (shouldRetryAsWav) {
                    return transcribePcmWithGemini(
                        httpClient = httpClient,
                        pcm16Bytes = pcm16Bytes,
                        rawGeminiKeys = rawGeminiKeys,
                        prompt = prompt,
                        isSlowNetwork = isSlowNetwork,
                        forceWavFallback = true
                    )
                }
                if (rotatedKey) break
            }
        }
        return GeminiSttResult.ApiUnavailable(lastErrorReason)
    }

    /**
     * Ultra-fast, zero-beep Groq Whisper STT (`whisper-large-v3-turbo` -> `whisper-large-v3`)
     * supporting Bengali (বাংলা), English & Banglish cleanly even when Gemini keys are resting.
     */
    fun transcribePcmWithGroqWhisper(
        httpClient: OkHttpClient,
        pcm16Bytes: ByteArray,
        rawGroqKeys: String,
        isSlowNetwork: Boolean
    ): GeminiSttResult {
        val keys = GroqChatClient.parseApiKeys(rawGroqKeys)
        if (keys.isEmpty()) return GeminiSttResult.ApiUnavailable("No Groq API keys configured")

        val enhanced = enhanceVoicePcm16ForClarity(pcm16Bytes)
        if (enhanced.isEmpty()) return GeminiSttResult.SilenceOrNoise
        // Always preserve crisp 16kHz speech bandwidth — 8kHz causes Whisper Bengali hallucinations!
        val wavBytes = encodeNormalizedWav(
            pcm16Bytes = enhanced,
            downsampleTo8kHz = false,
            alreadyEnhanced = true
        )
        if (wavBytes.size <= 44) return GeminiSttResult.SilenceOrNoise

        val models = listOf("whisper-large-v3-turbo", "whisper-large-v3")
        var lastReason = "Groq Whisper unavailable"

        for (apiKey in keys) {
            var keyFailed = false
            for (model in models) {
                val body = MultipartBody.Builder()
                    .setType(MultipartBody.FORM)
                    .addFormDataPart(
                        "file",
                        "command.wav",
                        wavBytes.toRequestBody("audio/wav".toMediaType())
                    )
                    .addFormDataPart("model", model)
                    .addFormDataPart("language", "bn")
                    .addFormDataPart("response_format", "json")
                    .addFormDataPart("temperature", "0")
                    .addFormDataPart(
                        "prompt",
                        "বাংলা Android ভয়েস কমান্ড: স্ক্রিনে কী দেখছো, হোয়াটসঅ্যাপ খোলো, ইউটিউব, গান চালাও, মেসেজ লেখো, নিচে স্ক্রল করো, ব্যাক করো, আইডিয়া দাও।"
                    )
                    .build()

                val req = Request.Builder()
                    .url("https://api.groq.com/openai/v1/audio/transcriptions")
                    .addHeader("Authorization", "Bearer $apiKey")
                    .post(body)
                    .build()

                val response = runCatching { httpClient.newCall(req).execute() }.getOrNull()
                if (response == null) {
                    lastReason = "Groq network timeout"
                    continue
                }
                response.use { res ->
                    val respBody = runCatching { res.body?.string().orEmpty() }.getOrDefault("")
                    if (res.isSuccessful) {
                        val text = runCatching {
                            JSONObject(respBody).optString("text", "")
                        }.getOrDefault("")
                            .replace("\n", " ")
                            .trim(' ', '"', '\'', '\u200B')
                            .trim()

                        // Filter classic Whisper silence/noise hallucinations
                        val lower = text.lowercase()
                        val isHallucination = text.length < 2 ||
                            lower == "thank you" ||
                            lower == "thank you." ||
                            lower == "thanks for watching" ||
                            lower == "thanks for watching." ||
                            lower == "please subscribe" ||
                            lower == "you" ||
                            lower == "bye." ||
                            lower.contains("subscribe to my channel") ||
                            lower.contains("mbc news") ||
                            text == "ধন্যবাদ।" ||
                            text == "ধন্যবাদ" ||
                            text == "সাবস্ক্রাইব করুন।" ||
                            text == "সাবস্ক্রাইব করুন" ||
                            text.contains("বাংলা Android ভয়েস কমান্ড")
                        return if (isHallucination) {
                            GeminiSttResult.SilenceOrNoise
                        } else {
                            GeminiSttResult.Transcript(text)
                        }
                    }
                    lastReason = "Groq HTTP ${res.code}"
                    if (res.code == 401 || res.code == 403 || res.code == 429) {
                        keyFailed = true
                        return@use
                    }
                }
                if (keyFailed) break
            }
        }
        return GeminiSttResult.ApiUnavailable(lastReason)
    }

    private fun parseGeminiTranscriptText(jsonStr: String): String {
        return runCatching {
            val root = JSONObject(jsonStr)
            val candidates = root.optJSONArray("candidates") ?: return ""
            if (candidates.length() == 0) return ""
            val content = candidates.getJSONObject(0).optJSONObject("content") ?: return ""
            val parts = content.optJSONArray("parts") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until parts.length()) {
                val t = parts.getJSONObject(i).optString("text", "")
                if (t.isNotBlank()) sb.append(t)
            }
            sb.toString()
                .replace("```", "")
                .replace("\n", " ")
                .trim(' ', '"', '\'', '.', '।', '\u200B')
                .trim()
        }.getOrDefault("")
    }
}
