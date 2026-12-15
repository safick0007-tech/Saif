package com.example.core.screencast

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.util.Log
import com.example.core.DeviceActionsController
import com.example.core.voice.GeminiStudioTtsClient
import com.example.core.voice.GeminiTtsSynthesisResult
import com.example.data.AssistantSettings
import com.example.data.JarvisPreferences
import com.example.data.PermanentKeyStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

private const val RUNNER_TAG = "AiMasterStandalone"

/**
 * Cold-start execution host for AI Master when triggered from ANY app (Volume-Down double-press,
 * Home long-press `ACTION_ASSIST`, or Quick Settings Tile) while `MainActivity`/`JarvisViewModel`
 * is NOT currently alive in memory.
 *
 * Uses the exact same `AiMasterScreenController` (1-shot multimodal Gemini 2.5 Flash Audio+Vision)
 * and `GeminiStudioTtsClient` (Pure Gemini Studio Voice) on an application-scoped coroutine so
 * actions AND spoken Bengali audio complete smoothly even after `AiMasterOverlayActivity` closes!
 */
object AiMasterStandaloneRunner {

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val ttsClient by lazy { GeminiStudioTtsClient() }

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var activePlayer: MediaPlayer? = null

    @Volatile
    private var controller: AiMasterScreenController? = null

    fun stopSpeaking() {
        runCatching {
            activePlayer?.let { mp ->
                if (mp.isPlaying) mp.stop()
                mp.reset()
                mp.release()
            }
        }
        activePlayer = null
        AiMasterAssistantBridge.setJarvisSpeaking(false)
    }

    fun executeStandalone(
        context: Context,
        request: AiMasterRequest
    ) {
        val appCtx = context.applicationContext
        stopSpeaking()
        activeJob?.cancel()
        activeJob = appScope.launch {
            try {
                val ctrl = controller ?: AiMasterScreenController(DeviceActionsController(appCtx)).also {
                    controller = it
                }
                val prefsSettings = runCatching {
                    JarvisPreferences(appCtx).settingsFlow.first()
                }.getOrElse { AssistantSettings() }

                val mergedGeminiKeys = listOf(
                    prefsSettings.geminiApiKey.trim(),
                    PermanentKeyStore.getGeminiApiKey(appCtx).trim()
                ).filter { it.isNotBlank() }.joinToString(",")

                val mergedGroqKeys = listOf(
                    prefsSettings.groqApiKeys.trim(),
                    PermanentKeyStore.getGroqApiKeys(appCtx).trim()
                ).filter { it.isNotBlank() }.joinToString(",")

                val result = ctrl.handleAssistantRequest(
                    request = request,
                    settings = prefsSettings,
                    explicitGeminiKeys = mergedGeminiKeys,
                    explicitGroqKeys = mergedGroqKeys,
                    onBeforeExecuteActions = {
                        // Dismiss overlay FIRST so the real target app regains 100% focus before taps/typing!
                        AiMasterAssistantBridge.requestDismissOverlay()
                        delay(260L)
                    }
                )

                if (result.ignoredNoise) {
                    AiMasterAssistantBridge.setTurnCompleted(
                        errorMessage = "স্পষ্ট কথা শোনা যায়নি—মাইকে ট্যাপ করে আবার বলুন।"
                    )
                    return@launch
                }

                val reply = result.spokenReply.trim()
                AiMasterAssistantBridge.setTurnCompleted(
                    heardUserSpeech = result.heardUserSpeech.ifBlank { request.transcript },
                    spokenReply = reply,
                    actionSummary = result.actionSummary
                )

                if (reply.isNotBlank()) {
                    speakWithGeminiStudio(
                        appContext = appCtx,
                        geminiKeys = mergedGeminiKeys,
                        settings = prefsSettings,
                        text = reply
                    )
                }
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.e(RUNNER_TAG, "Standalone AI Master error: ${t.message}", t)
                AiMasterAssistantBridge.setTurnCompleted(
                    errorMessage = "স্যার, সাময়িক নেটওয়ার্ক সমস্যা হয়েছে—আরেকবার বলুন।"
                )
            }
        }
    }

    private suspend fun speakWithGeminiStudio(
        appContext: Context,
        geminiKeys: String,
        settings: AssistantSettings,
        text: String
    ) {
        AiMasterAssistantBridge.setJarvisSpeaking(true, text)
        val res = runCatching {
            ttsClient.synthesizeToWavFile(
                context = appContext,
                apiKey = geminiKeys,
                settings = settings,
                text = text
            )
        }.getOrNull()

        if (res !is GeminiTtsSynthesisResult.Success) {
            AiMasterAssistantBridge.setJarvisSpeaking(false)
            return
        }

        runCatching {
            stopSpeaking()
            AiMasterAssistantBridge.setJarvisSpeaking(true, text)
            val mp = MediaPlayer().apply {
                setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build()
                )
                setDataSource(res.audioFile.absolutePath)
                setOnCompletionListener { player ->
                    runCatching { player.release() }
                    if (activePlayer === player) activePlayer = null
                    AiMasterAssistantBridge.setJarvisSpeaking(false)
                }
                setOnErrorListener { player, _, _ ->
                    runCatching { player.release() }
                    if (activePlayer === player) activePlayer = null
                    AiMasterAssistantBridge.setJarvisSpeaking(false)
                    true
                }
                prepare()
                start()
            }
            activePlayer = mp
        }.onFailure {
            AiMasterAssistantBridge.setJarvisSpeaking(false)
        }
    }
}
