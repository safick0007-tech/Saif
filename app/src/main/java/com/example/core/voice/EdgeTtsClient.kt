package com.example.core.voice

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import com.example.data.AssistantSettings
import com.example.ui.theme.JarvisModelGender
import com.example.ui.theme.JarvisThemeModel
import com.example.ui.theme.JarvisVoiceMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import java.io.ByteArrayOutputStream
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

private const val EDGE_TAG = "EdgeTtsClient"
private const val TRUSTED_CLIENT_TOKEN = "6A5AA1D4EAFF4E9FB37E23D68491D6F4"
private const val CHROMIUM_FULL_VERSION = "143.0.3650.75"
private const val CHROMIUM_MAJOR_VERSION = "143"
private const val SEC_MS_GEC_VERSION = "1-$CHROMIUM_FULL_VERSION"
private const val WIN_EPOCH_SECONDS = 11_644_473_600L
private const val EDGE_WSS_BASE =
    "wss://speech.platform.bing.com/consumer/speech/synthesize/readaloud/edge/v1"
private const val EDGE_SYNTH_TIMEOUT_MS = 18_000L

data class EdgeBanglaVoiceProfile(
    val voiceName: String,
    val pitch: String,
    val rate: String,
    val shortName: String,
    val displayLabel: String,
    val isFemale: Boolean
)

sealed class EdgeTtsSynthesisResult {
    data class Success(
        val audioFile: File,
        val voiceLabel: String
    ) : EdgeTtsSynthesisResult()

    data class NetworkError(
        val reason: String
    ) : EdgeTtsSynthesisResult()
}

/**
 * Zero-API-key Microsoft Edge Neural TTS client over OkHttp WebSocket.
 *
 * Uses the standard Edge Read-Aloud SSML protocol with Indian Bengali (`bn-IN`) neural voices:
 * - Female themes (FRIDAY Rose, Nova Violet, Aurora Pearl, Aero Glow): `bn-IN-TanishaaNeural` (pitch -2Hz, rate -5%)
 * - Male themes (Classic JARVIS, Crimson Armor, Stealth Shadow): `bn-IN-BashkarNeural` (pitch -4Hz, rate -5%)
 *
 * Writes the streamed MP3 audio to a temporary file in `context.cacheDir` for playback through
 * `VoiceEngine`'s existing `MediaPlayer` + real-time 3D lip-sync & Arc Reactor waveform pipeline.
 */
class EdgeTtsClient {

    companion object {
        const val PROVIDER_EDGE_BANGLA_NEURAL = "EDGE_BANGLA_NEURAL"

        val FEMALE_INDIAN_BANGLA = EdgeBanglaVoiceProfile(
            voiceName = "bn-IN-TanishaaNeural",
            pitch = "-2Hz",
            rate = "-5%",
            shortName = "Tanishaa (bn-IN)",
            displayLabel = "Indian Bangla Neural • Tanishaa",
            isFemale = true
        )

        val MALE_INDIAN_BANGLA = EdgeBanglaVoiceProfile(
            voiceName = "bn-IN-BashkarNeural",
            pitch = "-4Hz",
            rate = "-5%",
            shortName = "Bashkar (bn-IN)",
            displayLabel = "Indian Bangla Neural • Bashkar",
            isFemale = false
        )

        fun resolveVoiceProfile(settings: AssistantSettings): EdgeBanglaVoiceProfile {
            val mode = JarvisVoiceMode.fromId(settings.voiceGenderMode)
            val useFemale = when (mode) {
                JarvisVoiceMode.FEMALE -> true
                JarvisVoiceMode.MALE -> false
                JarvisVoiceMode.AUTO -> {
                    val themeModel = JarvisThemeModel.fromId(settings.selectedThemeModelId)
                    themeModel.gender == JarvisModelGender.FEMALE
                }
            }
            return if (useFemale) FEMALE_INDIAN_BANGLA else MALE_INDIAN_BANGLA
        }
    }

    private val clockSkewSeconds = AtomicLong(0L)

    private val wsHttpClient: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(12, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(12, TimeUnit.SECONDS)
            .build()
    }

    suspend fun synthesizeToFile(
        context: Context,
        settings: AssistantSettings,
        text: String
    ): EdgeTtsSynthesisResult = withContext(Dispatchers.IO) {
        val cleanText = sanitizeForSsml(text)
        if (cleanText.isBlank()) {
            return@withContext EdgeTtsSynthesisResult.NetworkError("Empty speech text")
        }
        if (!isNetworkAvailable(context)) {
            return@withContext EdgeTtsSynthesisResult.NetworkError("Offline — no internet connection")
        }

        val profile = resolveVoiceProfile(settings)

        // First attempt using current clock offset; if server responds 403 with Date header, adjust clock skew & retry once
        val firstAttempt = executeEdgeWebSocketSynthesis(context, profile, cleanText)
        if (firstAttempt is AttemptOutcome.Success) {
            return@withContext EdgeTtsSynthesisResult.Success(
                audioFile = firstAttempt.file,
                voiceLabel = profile.displayLabel
            )
        }
        if (firstAttempt is AttemptOutcome.ClockSkewRetry) {
            Log.i(EDGE_TAG, "Adjusting Edge TTS clock skew by ${firstAttempt.skewSeconds}s and retrying")
            clockSkewSeconds.set(firstAttempt.skewSeconds)
            val secondAttempt = executeEdgeWebSocketSynthesis(context, profile, cleanText)
            if (secondAttempt is AttemptOutcome.Success) {
                return@withContext EdgeTtsSynthesisResult.Success(
                    audioFile = secondAttempt.file,
                    voiceLabel = profile.displayLabel
                )
            }
            val reason = (secondAttempt as? AttemptOutcome.Failed)?.reason ?: "Edge TTS handshake failed"
            return@withContext EdgeTtsSynthesisResult.NetworkError(reason)
        }

        val reason = (firstAttempt as? AttemptOutcome.Failed)?.reason ?: "Edge TTS unavailable"
        EdgeTtsSynthesisResult.NetworkError(reason)
    }

    private sealed class AttemptOutcome {
        data class Success(val file: File) : AttemptOutcome()
        data class ClockSkewRetry(val skewSeconds: Long) : AttemptOutcome()
        data class Failed(val reason: String) : AttemptOutcome()
    }

    private suspend fun executeEdgeWebSocketSynthesis(
        context: Context,
        profile: EdgeBanglaVoiceProfile,
        cleanText: String
    ): AttemptOutcome {
        val connectionId = randomHex32()
        val requestId = randomHex32()
        val muid = randomHex32().uppercase(Locale.US)
        val secMsGec = generateSecMsGec(clockSkewSeconds.get())

        val wsUrl = "$EDGE_WSS_BASE?TrustedClientToken=$TRUSTED_CLIENT_TOKEN" +
            "&ConnectionId=$connectionId" +
            "&Sec-MS-GEC=$secMsGec" +
            "&Sec-MS-GEC-Version=$SEC_MS_GEC_VERSION"

        val request = Request.Builder()
            .url(wsUrl)
            .header("Pragma", "no-cache")
            .header("Cache-Control", "no-cache")
            .header("Origin", "chrome-extension://jdiccldimpdaibmpdkjnbmckianbfold")
            .header(
                "User-Agent",
                "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) " +
                    "Chrome/$CHROMIUM_MAJOR_VERSION.0.0.0 Safari/537.36 Edg/$CHROMIUM_MAJOR_VERSION.0.0.0"
            )
            .header("Accept-Encoding", "gzip, deflate, br, zstd")
            .header("Accept-Language", "en-US,en;q=0.9,bn-IN;q=0.8")
            .header("Cookie", "muid=$muid;")
            .build()

        val resultDeferred = CompletableDeferred<AttemptOutcome>()
        val audioBuffer = ByteArrayOutputStream()
        val completed = AtomicBoolean(false)
        var activeSocket: WebSocket? = null

        val listener = object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) {
                try {
                    val timestamp = formatEdgeTimestamp()
                    val configMessage = buildString {
                        append("X-Timestamp:").append(timestamp).append("\r\n")
                        append("Content-Type:application/json; charset=utf-8\r\n")
                        append("Path:speech.config\r\n\r\n")
                        append(
                            """{"context":{"synthesis":{"audio":{"metadataoptions":{"sentenceBoundaryEnabled":"false","wordBoundaryEnabled":"false"},"outputFormat":"audio-24khz-48kbitrate-mono-mp3"}}}}"""
                        )
                    }
                    webSocket.send(configMessage)

                    val ssmlBody = buildString {
                        append("<speak version='1.0' xmlns='http://www.w3.org/2001/10/synthesis' xml:lang='bn-IN'>")
                        append("<voice name='${profile.voiceName}'>")
                        append("<prosody pitch='${profile.pitch}' rate='${profile.rate}' volume='+0%'>")
                        append(escapeXml(cleanText))
                        append("</prosody>")
                        append("</voice>")
                        append("</speak>")
                    }

                    val ssmlMessage = buildString {
                        append("X-RequestId:").append(requestId).append("\r\n")
                        append("Content-Type:application/ssml+xml\r\n")
                        append("X-Timestamp:").append(timestamp).append("Z\r\n")
                        append("Path:ssml\r\n\r\n")
                        append(ssmlBody)
                    }
                    webSocket.send(ssmlMessage)
                } catch (e: Exception) {
                    if (completed.compareAndSet(false, true)) {
                        resultDeferred.complete(AttemptOutcome.Failed("Failed to send SSML: ${e.message}"))
                    }
                    runCatching { webSocket.close(1000, "Send error") }
                }
            }

            override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                val raw = bytes.toByteArray()
                if (raw.size <= 2) return
                val headerLen = ((raw[0].toInt() and 0xFF) shl 8) or (raw[1].toInt() and 0xFF)
                val dataOffset = 2 + headerLen
                if (headerLen <= 0 || dataOffset >= raw.size) return

                val headerStr = String(raw, 2, headerLen, Charsets.UTF_8)
                if (headerStr.contains("Path:audio", ignoreCase = true)) {
                    synchronized(audioBuffer) {
                        audioBuffer.write(raw, dataOffset, raw.size - dataOffset)
                    }
                }
            }

            override fun onMessage(webSocket: WebSocket, text: String) {
                if (text.contains("Path:turn.end", ignoreCase = true)) {
                    if (completed.compareAndSet(false, true)) {
                        val mp3Bytes = synchronized(audioBuffer) { audioBuffer.toByteArray() }
                        if (mp3Bytes.size > 128) {
                            try {
                                cleanOldCacheFiles(context)
                                val outFile = File(
                                    context.cacheDir,
                                    "jarvis_edge_tts_${System.currentTimeMillis()}.mp3"
                                )
                                outFile.writeBytes(mp3Bytes)
                                resultDeferred.complete(AttemptOutcome.Success(outFile))
                            } catch (e: Exception) {
                                resultDeferred.complete(AttemptOutcome.Failed("Cache write error: ${e.message}"))
                            }
                        } else {
                            resultDeferred.complete(AttemptOutcome.Failed("Edge TTS returned empty audio stream"))
                        }
                    }
                    runCatching { webSocket.close(1000, "Synthesis complete") }
                }
            }

            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                runCatching { webSocket.close(1000, null) }
            }

            override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                if (completed.compareAndSet(false, true)) {
                    val mp3Bytes = synchronized(audioBuffer) { audioBuffer.toByteArray() }
                    if (mp3Bytes.size > 128) {
                        try {
                            cleanOldCacheFiles(context)
                            val outFile = File(
                                context.cacheDir,
                                "jarvis_edge_tts_${System.currentTimeMillis()}.mp3"
                            )
                            outFile.writeBytes(mp3Bytes)
                            resultDeferred.complete(AttemptOutcome.Success(outFile))
                        } catch (e: Exception) {
                            resultDeferred.complete(AttemptOutcome.Failed("Cache write error: ${e.message}"))
                        }
                    } else {
                        resultDeferred.complete(AttemptOutcome.Failed("WebSocket closed ($code): $reason"))
                    }
                }
            }

            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                if (completed.compareAndSet(false, true)) {
                    val code = response?.code ?: 0
                    val serverDateHeader = response?.header("Date")
                    if (code == 403 && !serverDateHeader.isNullOrBlank()) {
                        val parsedSkew = computeServerClockSkewSeconds(serverDateHeader)
                        if (parsedSkew != null) {
                            resultDeferred.complete(AttemptOutcome.ClockSkewRetry(parsedSkew))
                            return
                        }
                    }
                    Log.w(EDGE_TAG, "Edge TTS WebSocket failure (HTTP $code): ${t.message}")
                    resultDeferred.complete(
                        AttemptOutcome.Failed(
                            if (code > 0) "Edge TTS HTTP $code" else (t.localizedMessage ?: "Connection failed")
                        )
                    )
                }
            }
        }

        return try {
            activeSocket = wsHttpClient.newWebSocket(request, listener)
            val outcome = withTimeoutOrNull(EDGE_SYNTH_TIMEOUT_MS) { resultDeferred.await() }
            if (outcome == null) {
                runCatching { activeSocket?.cancel() }
                AttemptOutcome.Failed("Edge TTS request timed out")
            } else {
                outcome
            }
        } catch (e: CancellationException) {
            runCatching { activeSocket?.cancel() }
            throw e
        } catch (e: Exception) {
            runCatching { activeSocket?.cancel() }
            AttemptOutcome.Failed(e.localizedMessage ?: "Edge TTS error")
        }
    }

    private fun generateSecMsGec(skewSeconds: Long): String {
        val unixSeconds = (System.currentTimeMillis() / 1000L) + skewSeconds
        var ticks = unixSeconds + WIN_EPOCH_SECONDS
        ticks -= (ticks % 300L)
        ticks *= 10_000_000L
        val payload = "${ticks}${TRUSTED_CLIENT_TOKEN}"
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(payload.toByteArray(Charsets.US_ASCII))
        val hex = StringBuilder(digest.size * 2)
        for (b in digest) {
            hex.append(String.format(Locale.US, "%02X", b.toInt() and 0xFF))
        }
        return hex.toString()
    }

    private fun computeServerClockSkewSeconds(dateHeader: String): Long? {
        return try {
            val parser = SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss zzz", Locale.US).apply {
                timeZone = TimeZone.getTimeZone("GMT")
            }
            val serverDate = parser.parse(dateHeader) ?: return null
            val localSec = System.currentTimeMillis() / 1000L
            val serverSec = serverDate.time / 1000L
            serverSec - localSec
        } catch (_: Exception) {
            null
        }
    }

    private fun formatEdgeTimestamp(): String {
        val fmt = SimpleDateFormat("EEE MMM dd yyyy HH:mm:ss 'GMT+0000 (Coordinated Universal Time)'", Locale.US)
        fmt.timeZone = TimeZone.getTimeZone("UTC")
        return fmt.format(Date(System.currentTimeMillis() + clockSkewSeconds.get() * 1000L))
    }

    private fun randomHex32(): String =
        UUID.randomUUID().toString().replace("-", "").lowercase(Locale.US)

    private fun sanitizeForSsml(raw: String): String {
        val sb = StringBuilder(raw.length)
        for (ch in raw) {
            val code = ch.code
            if (code in 0..8 || code == 11 || code == 12 || code in 14..31) {
                sb.append(' ')
            } else {
                sb.append(ch)
            }
        }
        return sb.toString().replace(Regex("\\s+"), " ").trim()
    }

    private fun escapeXml(input: String): String =
        input
            .replace("&", "&amp;")
            .replace("<", "&lt;")
            .replace(">", "&gt;")
            .replace("\"", "&quot;")
            .replace("'", "&apos;")

    private fun cleanOldCacheFiles(context: Context) {
        runCatching {
            val now = System.currentTimeMillis()
            context.cacheDir.listFiles { file ->
                file.name.startsWith("jarvis_edge_tts_") && file.name.endsWith(".mp3")
            }?.forEach { file ->
                if (now - file.lastModified() > 120_000L) {
                    file.delete()
                }
            }
        }
    }

    private fun isNetworkAvailable(context: Context): Boolean {
        val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            ?: return true
        val network = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(network) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }
}
