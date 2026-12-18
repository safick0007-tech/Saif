package com.example.core.livesoul

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
import okhttp3.ConnectionPool
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val DIRECT_LIVE_TAG = "DirectGeminiLive"
private const val DIRECT_LIVE_WS_URL =
    "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"

internal data class LiveToolCallItem(
    val id: String,
    val name: String,
    val args: JSONObject
)

internal sealed interface LiveTransportEvent {
    data class ServerTurn(
        val interrupted: Boolean = false,
        val turnComplete: Boolean = false,
        val inputTranscript: String? = null,
        val outputTranscript: String? = null,
        val pcmAudioChunks: List<ByteArray> = emptyList()
    ) : LiveTransportEvent

    data class ToolCall(val calls: List<LiveToolCallItem>) : LiveTransportEvent
    data class GoAway(val reason: String) : LiveTransportEvent
    data class Disconnected(val error: String?) : LiveTransportEvent
}

internal class LiveWebSocketException(
    val code: Int?,
    val rawReason: String
) : IllegalStateException(formatLiveErrorMessage(code, rawReason))

internal fun formatLiveErrorMessage(code: Int?, rawReason: String): String {
    val cleanReason = rawReason.trim()
    return when {
        code != null && cleanReason.isNotBlank() -> "Live Error $code: $cleanReason"
        code != null -> "Live Error $code: WebSocket closed"
        cleanReason.startsWith("Live Error", ignoreCase = true) -> cleanReason
        cleanReason.isNotBlank() -> "Live Error: $cleanReason"
        else -> "Live Error: Connection failed"
    }
}

/**
 * Direct OkHttp WebSocket client for Gemini Multimodal Live API (`BidiGenerateContent`).
 * Runs with ZERO FirebaseApp dependency using the user's or build's Gemini API key directly.
 */
internal class DirectGeminiLiveSession private constructor(
    private val webSocket: WebSocket,
    val events: Channel<LiveTransportEvent>,
    val activeModelPath: String,
    private val toolCallPending: AtomicBoolean
) {
    private val closed = AtomicBoolean(false)

    fun queueSizeBytes(): Long = runCatching { webSocket.queueSize() }.getOrDefault(0L)

    fun sendAudioPcm(pcmBytes: ByteArray, sampleRateHz: Int = 16_000) {
        // Gate realtimeInput while server is processing a toolCall to prevent 1008 Policy Violation disconnects!
        if (closed.get() || toolCallPending.get() || pcmBytes.isEmpty()) return
        val b64 = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "mediaChunks",
                JSONArray().put(
                    JSONObject()
                        .put("mimeType", "audio/pcm;rate=$sampleRateHz")
                        .put("data", b64)
                )
            )
        ).toString()
        if (!webSocket.send(payload)) {
            throw LiveWebSocketException(null, "Live WebSocket closed while streaming microphone audio.")
        }
    }

    fun sendAudioPcm16k(pcmBytes: ByteArray) = sendAudioPcm(pcmBytes, 16_000)

    fun sendAudioStreamEnd() {
        if (closed.get() || toolCallPending.get()) return
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put("audioStreamEnd", true)
        ).toString()
        runCatching { webSocket.send(payload) }
    }

    /**
     * Streams a live upright front-camera RAM JPEG frame into the active Gemini Multimodal Live
     * session so both Girlfriend Mode and JARVIS literally see the user's face & expression live!
     * Automatically yields to voice audio on slow 2G/3G links whenever the uplink queue is busy.
     */
    fun sendImageFrameJpeg(jpegBytes: ByteArray, maxQueueBytes: Long = 115_000L): Boolean {
        if (closed.get() || toolCallPending.get() || jpegBytes.isEmpty()) return false
        // Priority guard: allow crisp 768px screenshots on fast links, tighten aggressively on 2G/3G so voice NEVER stalls
        if (queueSizeBytes() > maxQueueBytes) return false
        val b64 = Base64.encodeToString(jpegBytes, Base64.NO_WRAP)
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "mediaChunks",
                JSONArray().put(
                    JSONObject()
                        .put("mimeType", "image/jpeg")
                        .put("data", b64)
                )
            )
        ).toString()
        return runCatching { webSocket.send(payload) }.getOrDefault(false)
    }

    fun sendTextTurn(prompt: String): Boolean {
        if (closed.get() || prompt.isBlank()) return false
        val payload = JSONObject().put(
            "clientContent",
            JSONObject()
                .put(
                    "turns",
                    JSONArray().put(
                        JSONObject()
                            .put("role", "user")
                            .put("parts", JSONArray().put(JSONObject().put("text", prompt)))
                    )
                )
                .put("turnComplete", true)
        ).toString()
        return runCatching { webSocket.send(payload) }.getOrDefault(false)
    }

    fun sendToolResponse(callId: String, name: String, resultJson: JSONObject): Boolean {
        return sendToolResponses(listOf(Triple(callId, name, resultJson)))
    }

    fun sendToolResponses(responses: List<Triple<String, String, JSONObject>>): Boolean {
        if (closed.get() || responses.isEmpty()) return false
        val arr = JSONArray()
        for ((callId, name, resultJson) in responses) {
            if (callId.isBlank() || name.isBlank()) continue
            arr.put(
                JSONObject()
                    .put("id", callId)
                    .put("name", name)
                    .put("response", resultJson)
            )
        }
        if (arr.length() == 0) return false
        val payload = JSONObject().put(
            "toolResponse",
            JSONObject().put("functionResponses", arr)
        ).toString()
        toolCallPending.set(false)
        return runCatching { webSocket.send(payload) }.getOrDefault(false)
    }

    fun close() {
        if (closed.compareAndSet(false, true)) {
            runCatching { webSocket.close(1000, "Session ended") }
            events.close()
        }
    }

    companion object {
        private val wsHttpClient by lazy {
            OkHttpClient.Builder()
                .connectionPool(ConnectionPool(4, 5, TimeUnit.MINUTES))
                .connectTimeout(25, TimeUnit.SECONDS)
                .writeTimeout(45, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(15, TimeUnit.SECONDS)
                .retryOnConnectionFailure(true)
                .build()
        }

        suspend fun connect(
            apiKey: String,
            modelName: String,
            voiceName: String,
            systemPrompt: String,
            includeRealtimeInputConfig: Boolean = true,
            includeGoogleSearch: Boolean = true,
            customFunctionDeclarations: JSONArray? = null,
            disableThinkingBudget: Boolean = false,
            isLowBandwidth: Boolean = false,
            connectTimeoutMs: Long = 22_000L,
            setupCompleteTimeoutMs: Long = 16_000L
        ): DirectGeminiLiveSession {
            val cleanedKey = apiKey.replace("\\s+".toRegex(), "")
            if (cleanedKey.isBlank()) {
                throw LiveWebSocketException(401, "Gemini API key is empty.")
            }

            val modelPath = if (modelName.startsWith("models/")) modelName else "models/$modelName"
            val events = Channel<LiveTransportEvent>(capacity = Channel.UNLIMITED)
            val wsOpened = CompletableDeferred<Unit>()
            val setupReady = CompletableDeferred<Unit>()
            val terminalDelivered = AtomicBoolean(false)
            val toolCallPending = AtomicBoolean(false)

            val request = Request.Builder()
                .url("$DIRECT_LIVE_WS_URL?key=$cleanedKey")
                .build()

            fun failOrDisconnect(code: Int?, reason: String) {
                val formatted = formatLiveErrorMessage(code, reason)
                val err = LiveWebSocketException(code, reason)
                if (!wsOpened.isCompleted) {
                    wsOpened.completeExceptionally(err)
                }
                if (!setupReady.isCompleted) {
                    setupReady.completeExceptionally(err)
                } else if (terminalDelivered.compareAndSet(false, true)) {
                    events.trySend(LiveTransportEvent.Disconnected(formatted))
                }
                events.close()
            }

            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    if (!wsOpened.isCompleted) {
                        wsOpened.complete(Unit)
                    }
                    val setupObj = JSONObject().apply {
                        put("model", modelPath)
                        put(
                            "generationConfig",
                            JSONObject().apply {
                                put("responseModalities", JSONArray().put("AUDIO"))
                                if (disableThinkingBudget) {
                                    put(
                                        "thinkingConfig",
                                        JSONObject().put("thinkingBudget", 0)
                                    )
                                }
                                put(
                                    "speechConfig",
                                    JSONObject().put(
                                        "voiceConfig",
                                        JSONObject().put(
                                            "prebuiltVoiceConfig",
                                            JSONObject().put("voiceName", voiceName)
                                        )
                                    )
                                )
                            }
                        )
                        if (includeRealtimeInputConfig) {
                            put("inputAudioTranscription", JSONObject())
                            put("outputAudioTranscription", JSONObject())
                            put(
                                "realtimeInputConfig",
                                JSONObject().put(
                                    "automaticActivityDetection",
                                    JSONObject().apply {
                                        put("disabled", false)
                                        put("startOfSpeechSensitivity", "START_SENSITIVITY_HIGH")
                                        put("endOfSpeechSensitivity", "END_SENSITIVITY_HIGH")
                                        put("prefixPaddingMs", if (isLowBandwidth) 150 else 100)
                                        put("silenceDurationMs", if (isLowBandwidth) 360 else 250)
                                    }
                                )
                            )
                        }
                        val toolsArray = JSONArray()
                        if (includeGoogleSearch) {
                            toolsArray.put(JSONObject().put("googleSearch", JSONObject()))
                        }
                        if (customFunctionDeclarations != null && customFunctionDeclarations.length() > 0) {
                            toolsArray.put(JSONObject().put("functionDeclarations", customFunctionDeclarations))
                        }
                        if (toolsArray.length() > 0) {
                            put("tools", toolsArray)
                        }
                        put(
                            "systemInstruction",
                            JSONObject().put(
                                "parts",
                                JSONArray().put(JSONObject().put("text", systemPrompt))
                            )
                        )
                    }
                    val setupPayload = JSONObject().put("setup", setupObj).toString()
                    val sent = webSocket.send(setupPayload)
                    if (!sent) {
                        failOrDisconnect(null, "Failed to send setup frame to $modelPath")
                    }
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    handleIncomingJson(text)
                }

                override fun onMessage(webSocket: WebSocket, bytes: ByteString) {
                    handleIncomingJson(bytes.utf8())
                }

                private fun handleIncomingJson(raw: String) {
                    try {
                        val obj = JSONObject(raw)
                        if (obj.has("setupComplete")) {
                            if (!setupReady.isCompleted) {
                                setupReady.complete(Unit)
                            }
                            return
                        }
                        if (obj.has("error")) {
                            val errObj = obj.optJSONObject("error")
                            val errCode = errObj?.optInt("code", -1)?.takeIf { it > 0 }
                            val errMsg = errObj?.optString("message", "").orEmpty().ifBlank { raw.take(180) }
                            failOrDisconnect(errCode, errMsg)
                            return
                        }
                        if (obj.has("goAway")) {
                            events.trySend(LiveTransportEvent.GoAway("Live Soul session time limit reached."))
                            return
                        }
                        if (obj.has("toolCall")) {
                            val callsArr = obj.optJSONObject("toolCall")?.optJSONArray("functionCalls")
                            val parsedCalls = mutableListOf<LiveToolCallItem>()
                            if (callsArr != null) {
                                for (i in 0 until callsArr.length()) {
                                    val c = callsArr.optJSONObject(i) ?: continue
                                    val cId = c.optString("id", "").trim()
                                    val cName = c.optString("name", "").trim()
                                    val cArgs = c.optJSONObject("args") ?: JSONObject()
                                    if (cId.isNotBlank() && cName.isNotBlank()) {
                                        parsedCalls.add(LiveToolCallItem(cId, cName, cArgs))
                                    }
                                }
                            }
                            if (parsedCalls.isNotEmpty()) {
                                toolCallPending.set(true)
                                events.trySend(LiveTransportEvent.ToolCall(parsedCalls))
                            } else {
                                toolCallPending.set(false)
                            }
                            return
                        }
                        if (obj.has("toolCallCancellation")) {
                            toolCallPending.set(false)
                            return
                        }
                        val serverContent = obj.optJSONObject("serverContent") ?: return
                        toolCallPending.set(false)
                        val interrupted = serverContent.optBoolean("interrupted", false)
                        val turnComplete = serverContent.optBoolean("turnComplete", false)
                        val inputTrans = serverContent.optJSONObject("inputTranscription")
                            ?.optString("text", "")
                            ?.takeIf { it.isNotBlank() }
                        val outputTrans = serverContent.optJSONObject("outputTranscription")
                            ?.optString("text", "")
                            ?.takeIf { it.isNotBlank() }

                        val pcmChunks = mutableListOf<ByteArray>()
                        val parts = serverContent.optJSONObject("modelTurn")?.optJSONArray("parts")
                        if (parts != null) {
                            for (i in 0 until parts.length()) {
                                val inlineData = parts.optJSONObject(i)?.optJSONObject("inlineData") ?: continue
                                val mime = inlineData.optString("mimeType", "")
                                val b64 = inlineData.optString("data", "")
                                if (b64.isNotBlank() && (mime.isBlank() || mime.startsWith("audio/", ignoreCase = true))) {
                                    val decoded = Base64.decode(b64, Base64.DEFAULT)
                                    if (decoded.isNotEmpty()) pcmChunks.add(decoded)
                                }
                            }
                        }

                        events.trySend(
                            LiveTransportEvent.ServerTurn(
                                interrupted = interrupted,
                                turnComplete = turnComplete,
                                inputTranscript = inputTrans,
                                outputTranscript = outputTrans,
                                pcmAudioChunks = pcmChunks
                            )
                        )
                    } catch (e: Exception) {
                        Log.w(DIRECT_LIVE_TAG, "Failed to parse Live WebSocket message: ${e.message}")
                    }
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    val httpCode = response?.code
                    val respMsg = response?.message?.takeIf { it.isNotBlank() }
                    val respBody = runCatching { response?.body?.string()?.take(180)?.trim() }.getOrNull()
                        ?.takeIf { !it.isNullOrBlank() }
                    val detail = listOfNotNull(respMsg, respBody, t.localizedMessage)
                        .distinct()
                        .joinToString(" — ")
                        .ifBlank { "WebSocket handshake failed" }
                    failOrDisconnect(httpCode, detail)
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    val cleanReason = reason.ifBlank { "Server closing WebSocket" }
                    runCatching { webSocket.close(code, cleanReason) }
                    if (code != 1000 || !setupReady.isCompleted) {
                        failOrDisconnect(code, cleanReason)
                    } else {
                        events.close()
                    }
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    val cleanReason = reason.ifBlank { "WebSocket closed" }
                    if (!setupReady.isCompleted || code != 1000) {
                        failOrDisconnect(code, cleanReason)
                    } else {
                        events.close()
                    }
                }
            }

            val ws = wsHttpClient.newWebSocket(request, listener)

            return try {
                // Strict 8-second total connection timeout + 6-second setupComplete timeout after socket opens
                withTimeout(connectTimeoutMs) {
                    wsOpened.await()
                    withTimeout(setupCompleteTimeoutMs) {
                        setupReady.await()
                    }
                }
                DirectGeminiLiveSession(ws, events, modelPath, toolCallPending)
            } catch (e: kotlinx.coroutines.TimeoutCancellationException) {
                runCatching { ws.cancel() }
                events.close()
                val stage = if (wsOpened.isCompleted) "setupComplete timeout (${setupCompleteTimeoutMs / 1000}s)" else "connection timeout (${connectTimeoutMs / 1000}s)"
                throw LiveWebSocketException(408, "$stage on $modelPath")
            } catch (e: Exception) {
                runCatching { ws.cancel() }
                events.close()
                throw e
            }
        }
    }
}
