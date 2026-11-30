package com.example.core.livesoul

import android.util.Base64
import android.util.Log
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.withTimeout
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

internal sealed interface LiveTransportEvent {
    data class ServerTurn(
        val interrupted: Boolean = false,
        val turnComplete: Boolean = false,
        val inputTranscript: String? = null,
        val outputTranscript: String? = null,
        val pcmAudioChunks: List<ByteArray> = emptyList()
    ) : LiveTransportEvent

    data class GoAway(val reason: String) : LiveTransportEvent
    data class Disconnected(val error: String?) : LiveTransportEvent
}

/**
 * Direct OkHttp WebSocket client for Gemini Multimodal Live API (`BidiGenerateContent`).
 * Runs with ZERO FirebaseApp dependency using the user's or build's Gemini API key directly.
 */
internal class DirectGeminiLiveSession private constructor(
    private val webSocket: WebSocket,
    val events: Channel<LiveTransportEvent>
) {
    private val closed = AtomicBoolean(false)

    fun sendAudioPcm16k(pcmBytes: ByteArray) {
        if (closed.get() || pcmBytes.isEmpty()) return
        val b64 = Base64.encodeToString(pcmBytes, Base64.NO_WRAP)
        val payload = JSONObject().put(
            "realtimeInput",
            JSONObject().put(
                "audio",
                JSONObject()
                    .put("mimeType", "audio/pcm;rate=16000")
                    .put("data", b64)
            )
        ).toString()
        if (!webSocket.send(payload)) {
            throw IllegalStateException("Live WebSocket closed while streaming microphone audio.")
        }
    }

    fun sendTextTurn(prompt: String) {
        if (closed.get() || prompt.isBlank()) return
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
        webSocket.send(payload)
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
                .connectTimeout(20, TimeUnit.SECONDS)
                .readTimeout(0, TimeUnit.MILLISECONDS)
                .pingInterval(25, TimeUnit.SECONDS)
                .build()
        }

        suspend fun connect(
            apiKey: String,
            modelName: String,
            voiceName: String,
            systemPrompt: String,
            timeoutMs: Long
        ): DirectGeminiLiveSession {
            val events = Channel<LiveTransportEvent>(capacity = Channel.UNLIMITED)
            val setupReady = CompletableDeferred<Unit>()
            val wsRef = arrayOfNulls<WebSocket>(1)

            val request = Request.Builder()
                .url("$DIRECT_LIVE_WS_URL?key=${apiKey.trim()}")
                .build()

            val listener = object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    val setupJson = JSONObject().put(
                        "setup",
                        JSONObject().apply {
                            put("model", "models/$modelName")
                            put(
                                "generationConfig",
                                JSONObject().apply {
                                    put("temperature", 0.85)
                                    put("responseModalities", JSONArray().put("AUDIO"))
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
                            put(
                                "systemInstruction",
                                JSONObject().put(
                                    "parts",
                                    JSONArray().put(JSONObject().put("text", systemPrompt))
                                )
                            )
                            put("inputAudioTranscription", JSONObject())
                            put("outputAudioTranscription", JSONObject())
                        }
                    ).toString()
                    webSocket.send(setupJson)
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
                        if (obj.has("goAway")) {
                            events.trySend(LiveTransportEvent.GoAway("Live Soul session time limit reached."))
                            return
                        }
                        val serverContent = obj.optJSONObject("serverContent") ?: return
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
                                if (mime.startsWith("audio/", ignoreCase = true) && b64.isNotBlank()) {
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
                    val codeInfo = response?.code?.let { "HTTP $it " } ?: ""
                    val msg = "$codeInfo${t.localizedMessage ?: "Live WebSocket connection failed."}".trim()
                    if (!setupReady.isCompleted) {
                        setupReady.completeExceptionally(IllegalStateException(msg))
                    } else {
                        events.trySend(LiveTransportEvent.Disconnected(msg))
                    }
                    events.close()
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (!setupReady.isCompleted) {
                        setupReady.completeExceptionally(
                            IllegalStateException(reason.ifBlank { "Live WebSocket closed ($code)." })
                        )
                    } else if (code != 1000) {
                        events.trySend(LiveTransportEvent.Disconnected(reason.ifBlank { "Connection closed ($code)." }))
                    }
                    events.close()
                }
            }

            val ws = wsHttpClient.newWebSocket(request, listener)
            wsRef[0] = ws

            return try {
                withTimeout(timeoutMs) {
                    setupReady.await()
                }
                DirectGeminiLiveSession(ws, events)
            } catch (e: Exception) {
                runCatching { ws.cancel() }
                events.close()
                throw e
            }
        }
    }
}
