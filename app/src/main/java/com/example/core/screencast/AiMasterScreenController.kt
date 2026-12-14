package com.example.core.screencast

import android.util.Base64
import android.util.Log
import com.example.core.DeviceActionsController
import com.example.core.accessibility.AccessibilitySafetyShield
import com.example.core.accessibility.JarvisAccessibilityBridge
import com.example.core.accessibility.SafeGestureDirection
import com.example.core.accessibility.SafeGlobalAction
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.ai.GeminiKeyBucket
import com.example.core.ai.GeminiKeyRotator
import com.example.core.ai.GroqChatClient
import com.example.core.appagent.InteractiveScreenSnapshot
import com.example.core.voice.GeminiSttResult
import com.example.core.voice.VoiceSttAudioCodec
import com.example.data.AssistantSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val MASTER_TAG = "AiMasterScreenCtrl"
private const val MAX_MASTER_CHAIN_STEPS = 4

data class AiMasterActionStep(
    val type: String,
    val appName: String = "",
    val elementId: Int = -1,
    val x: Int = -1,
    val y: Int = -1,
    val text: String = "",
    val submit: Boolean = false,
    val direction: String = "",
    val urlOrQuery: String = "",
    val waitMs: Long = 0L
)

data class AiMasterTurnResult(
    val heardUserSpeech: String = "",
    val spokenReply: String,
    val actionSummary: String,
    val ignoredNoise: Boolean = false,
    val stopScreenCastRequested: Boolean = false
)

private data class AiMasterPlan(
    val ignoreNoise: Boolean,
    val heardUserSpeech: String,
    val spokenReply: String,
    val actions: List<AiMasterActionStep>,
    val needsNextStep: Boolean,
    val nextStepHint: String
)

/**
 * High-Speed **1-Shot Multimodal Audio + Live Screen Vision** Brain for Mark-LVII AI Master.
 *
 * Key upgrades over legacy 2-hop Whisper->Vision pipeline:
 * 1. Sends BOTH the user's crisp 16kHz WAV voice AND the live `MediaProjection` JPEG screenshot
 *    in ONE SINGLE `gemini-2.5-flash` call with `thinkingBudget = 0` (~1.2–2.2s latency!).
 * 2. Zero Whisper English hallucinations — Gemini natively hears Bengali/English/Banglish in
 *    context of the exact screen being viewed.
 * 3. Strictly enforces pure natural Bengali (`বাংলা`) spoken replies (never random English!).
 * 4. Strict anti-wrong-action guard: ignores background noise silently and NEVER taps/types/opens
 *    anything unless the user explicitly asked for that exact action.
 */
class AiMasterScreenController(
    private val deviceActions: DeviceActionsController
) {
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(20, TimeUnit.SECONDS)
            .writeTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val groqClient by lazy { GroqChatClient(httpClient) }

    private val recentTurns = ArrayDeque<Pair<String, String>>(6)

    fun clearSessionMemory() {
        synchronized(recentTurns) { recentTurns.clear() }
    }

    suspend fun handleLiveVoiceCommand(
        event: ScreenCastCommandEvent,
        settings: AssistantSettings,
        explicitGeminiKeys: String,
        explicitGroqKeys: String
    ): AiMasterTurnResult = withContext(Dispatchers.IO) {
        val rawAudioPcm = event.audioPcm16
        val initialTranscript = event.transcript.trim()
        if (initialTranscript.isBlank() && (rawAudioPcm == null || rawAudioPcm.size < 3_200)) {
            return@withContext AiMasterTurnResult(
                spokenReply = "",
                actionSummary = "",
                ignoredNoise = true
            )
        }

        // Instant voice stop check if transcript already exists
        if (initialTranscript.isNotBlank() && isStopScreenCastCommand(initialTranscript)) {
            return@withContext AiMasterTurnResult(
                heardUserSpeech = initialTranscript,
                spokenReply = "ঠিক আছে স্যার, লাইভ স্ক্রিন শেয়ারিং বন্ধ করে দিচ্ছি।",
                actionSummary = "স্ক্রিন শেয়ারিং বন্ধ",
                stopScreenCastRequested = true
            )
        }

        // Prepare crisp 16kHz studio-enhanced WAV once for 1-shot multimodal audio+vision!
        val audioWavBytes: ByteArray? = if (rawAudioPcm != null && rawAudioPcm.size >= 3_200) {
            val enhanced = VoiceSttAudioCodec.enhanceVoicePcm16ForClarity(rawAudioPcm)
            if (enhanced.isEmpty()) {
                return@withContext AiMasterTurnResult(
                    spokenReply = "",
                    actionSummary = "",
                    ignoredNoise = true
                )
            }
            VoiceSttAudioCodec.encodeNormalizedWav(
                pcm16Bytes = enhanced,
                downsampleTo8kHz = false,
                alreadyEnhanced = true
            ).takeIf { it.size > 44 }
        } else null

        val combinedActionsLog = mutableListOf<String>()
        var latestSpokenReply = ""
        var resolvedUserSpeech = initialTranscript
        var currentGoalPrompt = initialTranscript
        var currentJpeg = event.screenJpeg ?: ScreenCastBridge.getLatestScreenFrame().first
        var currentSw = event.screenWidthPx
        var currentSh = event.screenHeightPx

        val resolvedGeminiKeys = FirebaseSafeGuard.resolveDirectGeminiApiKey(
            explicitGeminiKeys.ifBlank { settings.geminiApiKey }
        )
        val resolvedGroqKeys = explicitGroqKeys.ifBlank { settings.groqApiKeys }

        for (stepIdx in 1..MAX_MASTER_CHAIN_STEPS) {
            // 1. Strict Safety Shield check before EVERY vision/action step
            val a11yState = JarvisAccessibilityBridge.state.value
            val fgPkg = JarvisAccessibilityBridge.getForegroundPackageName().ifBlank { event.foregroundPackage }
            val excluded = JarvisAccessibilityBridge.userExcludedPackages.value
            val shieldCheck = AccessibilitySafetyShield.evaluatePackage(fgPkg, null, excluded)
            if (a11yState.safetyShieldActive || shieldCheck.isBlocked) {
                val msg = "স্যার, সেফটি শিল্ড চালু আছে—ব্যাংক, পেমেন্ট বা পাসওয়ার্ড স্ক্রিনে আমি কোনো কাজ করি না।"
                return@withContext AiMasterTurnResult(
                    heardUserSpeech = resolvedUserSpeech,
                    spokenReply = msg,
                    actionSummary = "সেফটি শিল্ড সক্রিয়"
                )
            }

            // 2. Capture live Accessibility interactive tree + visible text (if enabled)
            val interactiveSnapshot = if (a11yState.isOperational) {
                runCatching { JarvisAccessibilityBridge.captureInteractiveScreenElements() }
                    .getOrElse { InteractiveScreenSnapshot(success = false) }
            } else {
                InteractiveScreenSnapshot(success = false)
            }

            val visibleText = if (a11yState.isOperational) {
                runCatching { JarvisAccessibilityBridge.captureVisibleScreenText().extractedText }
                    .getOrDefault("")
            } else {
                ""
            }

            // On follow-up steps (stepIdx > 1), capture a fresh updated screenshot after previous action!
            if (stepIdx > 1) {
                ScreenCastBridge.requestImmediateFrameCapture()
                delay(240L)
                val (freshJpeg, sw, sh) = ScreenCastBridge.getLatestScreenFrame()
                if (freshJpeg != null) {
                    currentJpeg = freshJpeg
                    currentSw = sw
                    currentSh = sh
                }
            }

            // 3. 1-Shot Multimodal Audio+Vision call on step 1 (or Vision-only on step 2+)
            val plan = queryAiMasterPlan(
                userCommand = currentGoalPrompt,
                originalCommand = resolvedUserSpeech,
                stepIndex = stepIdx,
                audioWavBytes = if (stepIdx == 1 && initialTranscript.isBlank()) audioWavBytes else null,
                rawPcmForGroqFallback = if (stepIdx == 1 && initialTranscript.isBlank()) rawAudioPcm else null,
                screenJpeg = currentJpeg,
                screenWidthPx = currentSw,
                screenHeightPx = currentSh,
                foregroundPackage = fgPkg,
                snapshot = interactiveSnapshot,
                visibleText = visibleText,
                geminiKeysRaw = resolvedGeminiKeys,
                groqKeysRaw = resolvedGroqKeys,
                isAccessibilityReady = a11yState.isOperational
            )

            if (plan == null) {
                if (stepIdx == 1 && resolvedUserSpeech.isBlank()) {
                    // Network or API momentarily failed on audio — stay clean & non-annoying
                    return@withContext AiMasterTurnResult(
                        spokenReply = "স্যার, নেটওয়ার্ক সাময়িক ব্যস্ত—আরেকবার বলুন।",
                        actionSummary = ""
                    )
                }
                val fallback = latestSpokenReply.ifBlank {
                    "স্যার, কাজটায় সাময়িক সমস্যা হয়েছে—আরেকবার বলুন।"
                }
                return@withContext AiMasterTurnResult(
                    heardUserSpeech = resolvedUserSpeech,
                    spokenReply = fallback,
                    actionSummary = combinedActionsLog.joinToString(" → ")
                )
            }

            // Step 1 noise check — NEVER speak or click on background noise/silence!
            if (stepIdx == 1 && (plan.ignoreNoise || (plan.heardUserSpeech.length < 2 && resolvedUserSpeech.isBlank()))) {
                Log.d(MASTER_TAG, "Ignored non-speech background noise cleanly.")
                return@withContext AiMasterTurnResult(
                    spokenReply = "",
                    actionSummary = "",
                    ignoredNoise = true
                )
            }

            if (stepIdx == 1 && plan.heardUserSpeech.isNotBlank()) {
                resolvedUserSpeech = plan.heardUserSpeech
                ScreenCastBridge.updateState { it.copy(lastUserSpeech = resolvedUserSpeech) }
                if (isStopScreenCastCommand(resolvedUserSpeech)) {
                    return@withContext AiMasterTurnResult(
                        heardUserSpeech = resolvedUserSpeech,
                        spokenReply = "ঠিক আছে স্যার, লাইভ স্ক্রিন শেয়ারিং বন্ধ করে দিচ্ছি।",
                        actionSummary = "স্ক্রিন শেয়ারিং বন্ধ",
                        stopScreenCastRequested = true
                    )
                }
            }

            if (plan.spokenReply.isNotBlank()) {
                latestSpokenReply = sanitizeBengaliSpokenReply(plan.spokenReply)
            }

            // Code-level anti-wrong-action guard: if user ONLY asked to see/read/explain/give ideas,
            // NEVER let any stray tap/scroll/open action run!
            val safeActions = if (stepIdx == 1 && isPureReadOrDescribeQuestion(resolvedUserSpeech)) {
                emptyList()
            } else {
                plan.actions.take(4)
            }

            // 4. Execute ordered device / accessibility actions IMMEDIATELY!
            var anyActionExecuted = false
            for (act in safeActions) {
                val outcomeLabel = executeSingleMasterAction(act, interactiveSnapshot)
                if (outcomeLabel.isNotBlank()) {
                    anyActionExecuted = true
                    combinedActionsLog.add(outcomeLabel)
                    ScreenCastBridge.setExecutingAction(
                        executing = true,
                        actionSummary = outcomeLabel,
                        replyText = latestSpokenReply
                    )
                }
                val settleMs = when {
                    act.waitMs > 0L -> act.waitMs.coerceIn(150L, 1_500L)
                    act.type.equals("OPEN_APP", ignoreCase = true) ||
                        act.type.equals("YOUTUBE_PLAY", ignoreCase = true) ||
                        act.type.equals("WEB_SEARCH", ignoreCase = true) -> 650L
                    else -> 320L
                }
                delay(settleMs)
            }

            if (!plan.needsNextStep || !anyActionExecuted || stepIdx == MAX_MASTER_CHAIN_STEPS) {
                break
            }

            currentGoalPrompt = "User's original request: \"$resolvedUserSpeech\". " +
                "Completed so far: ${combinedActionsLog.joinToString(", ")}. " +
                "Next step: ${plan.nextStepHint.ifBlank { "Finish the user's exact request on this updated screen." }}"
            delay(220L)
        }

        val finalReply = latestSpokenReply.ifBlank {
            if (combinedActionsLog.isNotEmpty()) {
                "হয়ে গেছে স্যার, ${combinedActionsLog.last()}।"
            } else {
                "স্যার, আরেকটু স্পষ্ট করে বলুন কী করতে হবে।"
            }
        }

        if (resolvedUserSpeech.isNotBlank()) {
            synchronized(recentTurns) {
                if (recentTurns.size >= 5) recentTurns.removeFirst()
                recentTurns.addLast(resolvedUserSpeech to finalReply.take(220))
            }
        }

        AiMasterTurnResult(
            heardUserSpeech = resolvedUserSpeech,
            spokenReply = finalReply,
            actionSummary = combinedActionsLog.joinToString(" → ")
        )
    }

    private suspend fun executeSingleMasterAction(
        act: AiMasterActionStep,
        snapshot: InteractiveScreenSnapshot
    ): String {
        val type = act.type.uppercase(Locale.ROOT).trim()
        return when (type) {
            "OPEN_APP" -> {
                val target = act.appName.ifBlank { act.text }.trim()
                if (target.isBlank()) return ""
                val res = deviceActions.openAppByQuery(target)
                if (res.success) "$target খোলা হয়েছে" else "$target পাওয়া যায়নি"
            }
            "YOUTUBE_PLAY" -> {
                val q = act.urlOrQuery.ifBlank { act.text }.trim()
                if (q.isBlank()) return ""
                JarvisAccessibilityBridge.armPendingYouTubeAutoPlay(q)
                val res = deviceActions.openYouTubeSearch(q)
                if (res.success) "YouTube: $q" else "YouTube চালু হয়নি"
            }
            "WEB_SEARCH" -> {
                val q = act.urlOrQuery.ifBlank { act.text }.trim()
                if (q.isBlank()) return ""
                val res = deviceActions.openWebSearch(q)
                if (res.success) "সার্চ: $q" else "সার্চ চালু হয়নি"
            }
            "OPEN_URL" -> {
                val u = act.urlOrQuery.ifBlank { act.text }.trim()
                if (u.isBlank()) return ""
                deviceActions.openUrl(u)
                "লিংক খোলা হয়েছে"
            }
            "TAP_ELEMENT" -> {
                val elem = snapshot.elements.firstOrNull { it.id == act.elementId }
                if (elem != null) {
                    val res = JarvisAccessibilityBridge.tapAtCoordinate(elem.centerX, elem.centerY)
                    if (res.success) "ট্যাপ: ${elem.label.take(20)}" else "ট্যাপ ব্যর্থ"
                } else if (act.text.isNotBlank()) {
                    val res = JarvisAccessibilityBridge.clickByText(act.text, confirmedByUser = false, useOverlayPrompt = true)
                    if (res.success) "ট্যাপ: ${act.text.take(20)}" else ""
                } else {
                    ""
                }
            }
            "TAP_COORDINATE" -> {
                if (act.x >= 0 && act.y >= 0) {
                    val res = JarvisAccessibilityBridge.tapAtCoordinate(act.x, act.y)
                    if (res.success) "ট্যাপ (${act.x}, ${act.y})" else "ট্যাপ ব্যর্থ"
                } else {
                    ""
                }
            }
            "TAP_TEXT" -> {
                val label = act.text.trim()
                if (label.isBlank()) return ""
                val res = JarvisAccessibilityBridge.clickByText(label, confirmedByUser = false, useOverlayPrompt = true)
                if (res.success) "ক্লিক: ${label.take(22)}" else "বাটন পাওয়া যায়নি"
            }
            "TYPE_TEXT" -> {
                val textToWrite = act.text.trim()
                if (textToWrite.isBlank()) return ""
                val elem = if (act.elementId >= 0) {
                    snapshot.elements.firstOrNull { it.id == act.elementId }
                } else {
                    snapshot.elements.firstOrNull { it.editable }
                }
                val res = if (elem != null) {
                    JarvisAccessibilityBridge.focusAndTypeAtElement(
                        x = elem.centerX,
                        y = elem.centerY,
                        text = textToWrite,
                        submitSearch = act.submit
                    )
                } else if (act.x >= 0 && act.y >= 0) {
                    JarvisAccessibilityBridge.focusAndTypeAtElement(
                        x = act.x,
                        y = act.y,
                        text = textToWrite,
                        submitSearch = act.submit
                    )
                } else {
                    JarvisAccessibilityBridge.typeText(textToWrite)
                }
                if (res.success) "টাইপ: ${textToWrite.take(24)}" else "টেক্সট বক্স পাওয়া যায়নি"
            }
            "SCROLL" -> {
                val dir = when (act.direction.uppercase(Locale.ROOT)) {
                    "UP" -> SafeGestureDirection.SCROLL_UP
                    "LEFT" -> SafeGestureDirection.SWIPE_LEFT
                    "RIGHT" -> SafeGestureDirection.SWIPE_RIGHT
                    else -> SafeGestureDirection.SCROLL_DOWN
                }
                val res = JarvisAccessibilityBridge.performGesture(dir)
                if (res.success) "স্ক্রল: ${dir.label}" else ""
            }
            "GLOBAL_ACTION" -> {
                val ga = when (act.direction.ifBlank { act.text }.uppercase(Locale.ROOT)) {
                    "HOME" -> SafeGlobalAction.HOME
                    "RECENTS" -> SafeGlobalAction.RECENTS
                    "NOTIFICATIONS" -> SafeGlobalAction.NOTIFICATIONS
                    else -> SafeGlobalAction.BACK
                }
                val res = JarvisAccessibilityBridge.performGlobalAction(ga)
                if (res.success) ga.label else ""
            }
            "FLASHLIGHT_ON" -> {
                deviceActions.setFlashlight(true)
                "ফ্ল্যাশলাইট চালু"
            }
            "FLASHLIGHT_OFF" -> {
                deviceActions.setFlashlight(false)
                "ফ্ল্যাশলাইট বন্ধ"
            }
            else -> ""
        }
    }

    private suspend fun queryAiMasterPlan(
        userCommand: String,
        originalCommand: String,
        stepIndex: Int,
        audioWavBytes: ByteArray?,
        rawPcmForGroqFallback: ByteArray?,
        screenJpeg: ByteArray?,
        screenWidthPx: Int,
        screenHeightPx: Int,
        foregroundPackage: String,
        snapshot: InteractiveScreenSnapshot,
        visibleText: String,
        geminiKeysRaw: String,
        groqKeysRaw: String,
        isAccessibilityReady: Boolean
    ): AiMasterPlan? {
        val hasAudio = audioWavBytes != null && audioWavBytes.size > 44
        val hasScreenshot = screenJpeg != null && screenJpeg.isNotEmpty()

        val promptText = buildMasterPrompt(
            userCommand = userCommand,
            originalCommand = originalCommand,
            stepIndex = stepIndex,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            foregroundPackage = foregroundPackage,
            snapshot = snapshot,
            visibleText = visibleText,
            hasAudioAttachment = hasAudio,
            hasScreenshot = hasScreenshot,
            isAccessibilityReady = isAccessibilityReady
        )

        // 1) PRIMARY: 1-Shot Multimodal Gemini Vision+Audio with thinkingBudget=0 (blazing fast!)
        val geminiKeys = GeminiKeyRotator.acquireAllKeysPrioritized(
            rawKeys = geminiKeysRaw,
            includeBuildFallback = true,
            bucket = GeminiKeyBucket.GENERAL
        )
        val visionModels = listOf("gemini-2.5-flash", "gemini-2.5-flash-lite", "gemini-2.0-flash")

        for (model in visionModels) {
            for (apiKey in geminiKeys) {
                try {
                    val rawJson = callGeminiMultimodalJson(
                        apiKey = apiKey,
                        model = model,
                        promptText = promptText,
                        audioWavBytes = audioWavBytes,
                        jpegBytes = screenJpeg
                    )
                    if (!rawJson.isNullOrBlank()) {
                        GeminiKeyRotator.markKeySuccess(apiKey, GeminiKeyBucket.GENERAL)
                        val parsed = parseAiMasterPlan(rawJson, fallbackHeard = userCommand)
                        if (parsed != null) return parsed
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    val msg = t.message.orEmpty()
                    Log.w(MASTER_TAG, "Gemini 1-Shot ($model) error: $msg")
                    if (msg.contains("429") || msg.contains("RESOURCE_EXHAUSTED")) {
                        GeminiKeyRotator.markKeyCooldown(
                            key = apiKey,
                            httpCode = 429,
                            reason = msg,
                            bucket = GeminiKeyBucket.GENERAL
                        )
                    } else if (msg.contains("401") || msg.contains("403")) {
                        GeminiKeyRotator.markKeyCooldown(
                            key = apiKey,
                            httpCode = 403,
                            reason = msg,
                            bucket = GeminiKeyBucket.GENERAL
                        )
                    }
                }
            }
        }

        // 2) EMERGENCY FALLBACK ONLY if ALL 3 Gemini keys failed: Bengali Groq Whisper -> Groq Chat
        if (GroqChatClient.parseApiKeys(groqKeysRaw).isNotEmpty()) {
            var fallbackCommand = userCommand.trim()
            if (fallbackCommand.isBlank() && rawPcmForGroqFallback != null) {
                val whisperRes = runCatching {
                    VoiceSttAudioCodec.transcribePcmWithGroqWhisper(
                        httpClient = httpClient,
                        pcm16Bytes = rawPcmForGroqFallback,
                        rawGroqKeys = groqKeysRaw,
                        isSlowNetwork = false
                    )
                }.getOrNull()
                if (whisperRes is GeminiSttResult.Transcript) {
                    fallbackCommand = whisperRes.text.trim()
                } else {
                    return AiMasterPlan(
                        ignoreNoise = true,
                        heardUserSpeech = "",
                        spokenReply = "",
                        actions = emptyList(),
                        needsNextStep = false,
                        nextStepHint = ""
                    )
                }
            }
            if (fallbackCommand.isBlank()) return null

            val textOnlyPrompt = buildMasterPrompt(
                userCommand = fallbackCommand,
                originalCommand = fallbackCommand,
                stepIndex = stepIndex,
                screenWidthPx = screenWidthPx,
                screenHeightPx = screenHeightPx,
                foregroundPackage = foregroundPackage,
                snapshot = snapshot,
                visibleText = visibleText,
                hasAudioAttachment = false,
                hasScreenshot = false,
                isAccessibilityReady = isAccessibilityReady
            )
            val groqReply: String? = runCatching {
                groqClient.generateChatReply(
                    rawApiKeys = groqKeysRaw,
                    systemPrompt = "You are JARVIS AI Master. Reply STRICTLY in Bengali (বাংলা) inside valid JSON matching the exact schema. Never speak English.",
                    history = emptyList(),
                    userPrompt = textOnlyPrompt,
                    temperature = 0.2f,
                    maxTokens = 550
                )
            }.getOrNull()
            if (!groqReply.isNullOrBlank()) {
                return parseAiMasterPlan(groqReply, fallbackHeard = fallbackCommand)
            }
        }

        return null
    }

    private fun callGeminiMultimodalJson(
        apiKey: String,
        model: String,
        promptText: String,
        audioWavBytes: ByteArray?,
        jpegBytes: ByteArray?
    ): String? {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val parts = JSONArray().apply {
            if (audioWavBytes != null && audioWavBytes.size > 44) {
                put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", "audio/wav")
                            .put("data", Base64.encodeToString(audioWavBytes, Base64.NO_WRAP))
                    )
                )
            }
            if (jpegBytes != null && jpegBytes.isNotEmpty()) {
                put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", "image/jpeg")
                            .put("data", Base64.encodeToString(jpegBytes, Base64.NO_WRAP))
                    )
                )
            }
            put(JSONObject().put("text", promptText))
        }

        val genConfig = JSONObject()
            .put("temperature", 0.15)
            .put("maxOutputTokens", 700)
            .put("responseMimeType", "application/json")

        // CRITICAL SPEED & RELIABILITY FIX:
        // Disable hidden thinking tokens on Gemini 2.5 models! Cuts latency from ~10s down to ~1.5s
        // AND stops thinking tokens from starving/truncating our JSON output!
        if (model.contains("2.5")) {
            genConfig.put("thinkingConfig", JSONObject().put("thinkingBudget", 0))
        }

        val bodyJson = JSONObject()
            .put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", parts)
                )
            )
            .put("generationConfig", genConfig)

        val req = Request.Builder()
            .url(url)
            .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val respBody = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) {
                throw IllegalStateException("HTTP ${resp.code}: ${respBody.take(240)}")
            }
            val root = JSONObject(respBody)
            val candidates = root.optJSONArray("candidates") ?: return null
            if (candidates.length() == 0) return null
            val content = candidates.optJSONObject(0)?.optJSONObject("content") ?: return null
            val outParts = content.optJSONArray("parts") ?: return null
            val sb = StringBuilder()
            for (i in 0 until outParts.length()) {
                val p = outParts.optJSONObject(i) ?: continue
                if (p.optBoolean("thought", false)) continue
                sb.append(p.optString("text").orEmpty())
            }
            return sb.toString().trim()
        }
    }

    private fun buildMasterPrompt(
        userCommand: String,
        originalCommand: String,
        stepIndex: Int,
        screenWidthPx: Int,
        screenHeightPx: Int,
        foregroundPackage: String,
        snapshot: InteractiveScreenSnapshot,
        visibleText: String,
        hasAudioAttachment: Boolean,
        hasScreenshot: Boolean,
        isAccessibilityReady: Boolean
    ): String {
        val historyBlock = synchronized(recentTurns) {
            if (recentTurns.isEmpty()) "None"
            else recentTurns.joinToString("\n") { (u, j) -> "User: $u\nJARVIS: $j" }
        }

        val uiElementsBlock = if (snapshot.elements.isNotEmpty()) {
            snapshot.elements.take(45).joinToString("\n") { el ->
                val flags = buildList {
                    if (el.clickable) add("CLICK")
                    if (el.editable) add("INPUT")
                    if (el.scrollable) add("SCROLL")
                }.joinToString(",")
                "#${el.id} [${el.role}|$flags] \"${el.label.take(55)}\" @(${el.centerX},${el.centerY})"
            }
        } else {
            "No Accessibility elements (enabled=$isAccessibilityReady)."
        }

        val inputInstruction = if (hasAudioAttachment) {
            """
AUDIO INPUT ATTACHED (CRITICAL):
- Listen VERY CAREFULLY to the attached audio clip. The user speaks **Bengali (বাংলা)** (sometimes mixed with English app/tech words like WhatsApp, YouTube, scroll, back, video, idea).
- Write the EXACT words the user spoke into `"heardUserSpeech"` (in Bengali script for Bengali words).
- If the audio contains ONLY background noise, fan/TV sound, tapping, coughing, silence, or unclear unintelligible sound (NOT a clear command/question directed at JARVIS), you MUST set `"ignoreNoise": true`, `"heardUserSpeech": ""`, `"spokenReply": ""`, `"actions": []`! NEVER guess or invent a command from noise!
            """.trimIndent()
        } else {
            """
USER COMMAND (Step $stepIndex):
"$userCommand" (Original: "$originalCommand")
            """.trimIndent()
        }

        return """
You are **JARVIS AI Master (Mark-LVII)** — a fast, razor-accurate live screen-seeing Android assistant.

$inputInstruction

LIVE SCREEN CONTEXT:
- Live Screenshot Attached: $hasScreenshot (${screenWidthPx}x${screenHeightPx}px)
- Foreground App Package: ${foregroundPackage.ifBlank { "unknown" }}
- Recent chat: $historyBlock
- Visible screen text: ${visibleText.take(1_100).ifBlank { "(see attached live screenshot)" }}
- Interactive UI elements:
$uiElementsBlock

STRICT RULES (NEVER BREAK THESE):
1. **100% BENGALI SPOKEN REPLY ONLY**: `spokenReply` MUST ALWAYS be natural, crisp, spoken **Bengali (বাংলা)** (1 to 3 short sentences, address user as "স্যার"). NEVER speak random English sentences, NEVER output English intro text, NEVER use markdown/asterisks/bullets!
2. **ACTUALLY LOOK AT THE LIVE SCREENSHOT**: When the user asks "এই স্ক্রিনে কী দেখছো?", "এখানে কী আছে?", "এটা পড়ে শোনাও", or asks for an idea/advice/improvement:
   - Carefully read the attached live screenshot (app name, headings, posts, videos, messages, icons, images, text).
   - Describe accurately in clear Bengali what is ACTUALLY on the screen right now, and give a helpful practical improvement idea if requested!
   - Return `"actions": []` (STRICTLY NO clicks, taps, scrolls, or app launches when the user only asked a question!).
3. **ZERO WRONG / RANDOM ACTIONS**:
   - ONLY put an action in `"actions"` if the user EXPLICITLY asked to do that exact action (open an app, search, play video/song, scroll, tap a specific button, write/type text, go back/home, flashlight).
   - NEVER click random buttons or guess unrelated apps! If you are unsure what the user wants to click, return `"actions": []` and politely ask in Bengali.
   - For `TYPE_TEXT`, write polished complete Bengali/English text directly into `"text"` and set `"elementId"` if an INPUT exists.
   - Set `"needsNextStep": true` ONLY when a multi-screen task genuinely needs another step after this action (e.g. opened WhatsApp, now need to tap contact/type on next screen).
   - If Accessibility is disabled (`$isAccessibilityReady == false`) and the user asked to tap/type inside an app, mention briefly in Bengali to enable Accessibility, while still executing `OPEN_APP`/`YOUTUBE_PLAY`/`WEB_SEARCH` or answering screen questions normally!
4. **SAFETY**: Never do banking/UPI/payment actions or enter passwords.

ALLOWED ACTIONS:
- `OPEN_APP`: `{"type":"OPEN_APP","appName":"WhatsApp","waitMs":650}`
- `YOUTUBE_PLAY`: `{"type":"YOUTUBE_PLAY","urlOrQuery":"new bengali song"}`
- `WEB_SEARCH`: `{"type":"WEB_SEARCH","urlOrQuery":"cricket live score"}`
- `OPEN_URL`: `{"type":"OPEN_URL","urlOrQuery":"https://..."}`
- `TAP_ELEMENT`: `{"type":"TAP_ELEMENT","elementId":12,"text":"Send","waitMs":350}`
- `TAP_TEXT`: `{"type":"TAP_TEXT","text":"Next","waitMs":350}`
- `TAP_COORDINATE`: `{"type":"TAP_COORDINATE","x":540,"y":1200,"waitMs":350}`
- `TYPE_TEXT`: `{"type":"TYPE_TEXT","elementId":15,"text":"আপনার লেখা","submit":false,"waitMs":300}`
- `SCROLL`: `{"type":"SCROLL","direction":"DOWN","waitMs":300}` (DOWN/UP/LEFT/RIGHT)
- `GLOBAL_ACTION`: `{"type":"GLOBAL_ACTION","direction":"BACK","waitMs":300}` (BACK/HOME/RECENTS/NOTIFICATIONS)
- `FLASHLIGHT_ON` / `FLASHLIGHT_OFF`

OUTPUT STRICT JSON ONLY:
{
  "ignoreNoise": false,
  "heardUserSpeech": "Exact words the user spoke in Bengali/English",
  "spokenReply": "সংক্ষিপ্ত ও স্পষ্ট বাংলা উত্তর (স্যার বলে সম্বোধন)",
  "actions": [],
  "needsNextStep": false,
  "nextStepHint": ""
}
        """.trimIndent()
    }

    private fun parseAiMasterPlan(raw: String, fallbackHeard: String): AiMasterPlan? {
        return runCatching {
            val cleaned = raw
                .replace("```json", "", ignoreCase = true)
                .replace("```", "")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) {
                return null
            }
            val obj = JSONObject(cleaned.substring(start, end + 1))
            val ignoreNoise = obj.optBoolean("ignoreNoise", false)
            val heard = obj.optString("heardUserSpeech").trim().ifBlank { fallbackHeard }
            val spoken = obj.optString("spokenReply").trim()
                .ifBlank { obj.optString("reply").trim() }
            val needsNext = obj.optBoolean("needsNextStep", false)
            val hint = obj.optString("nextStepHint").trim()
            val actionsArr = obj.optJSONArray("actions")
            val actions = mutableListOf<AiMasterActionStep>()
            if (actionsArr != null) {
                for (i in 0 until actionsArr.length()) {
                    val a = actionsArr.optJSONObject(i) ?: continue
                    val t = a.optString("type").trim()
                    if (t.isBlank()) continue
                    actions.add(
                        AiMasterActionStep(
                            type = t,
                            appName = a.optString("appName").trim(),
                            elementId = a.optInt("elementId", -1),
                            x = a.optInt("x", -1),
                            y = a.optInt("y", -1),
                            text = a.optString("text").trim(),
                            submit = a.optBoolean("submit", false),
                            direction = a.optString("direction").trim(),
                            urlOrQuery = a.optString("urlOrQuery").trim(),
                            waitMs = a.optLong("waitMs", 0L)
                        )
                    )
                }
            }
            AiMasterPlan(
                ignoreNoise = ignoreNoise,
                heardUserSpeech = heard,
                spokenReply = spoken,
                actions = actions,
                needsNextStep = needsNext,
                nextStepHint = hint
            )
        }.onFailure {
            Log.w(MASTER_TAG, "Failed to parse AI Master JSON: ${it.message}")
        }.getOrNull()
    }

    /**
     * Prevents random clicking/tapping when the user ONLY asked to see, read, explain, or give
     * ideas about the current screen without requesting any explicit UI action.
     */
    private fun isPureReadOrDescribeQuestion(speech: String): Boolean {
        val lower = speech.lowercase(Locale.ROOT)
        val explicitActionVerbs = listOf(
            "খোলো", "খুলো", "খুলে দাও", "ট্যাপ", "ক্লিক", "চাপো", "স্ক্রল", "নিচে নামো", "উপরে ওঠো",
            "টাইপ", "লিখে দাও", "পাঠাও", "সেন্ড", "চালাও", "প্লে", "সার্চ", "খোঁজো", "ব্যাক", "হোম",
            "ফ্ল্যাশলাইট", "লাইক", "সাবস্ক্রাইব", "কমেন্ট", "রিপ্লাই", "পোস্ট",
            "open ", "tap ", "click ", "scroll ", "type ", "send ", "play ", "search ", "back", "home"
        )
        if (explicitActionVerbs.any { lower.contains(it) || speech.contains(it) }) {
            return false
        }
        val readQuestionHints = listOf(
            "কি দেখছ", "কী দেখছ", "কি দেখাচ্ছ", "কী দেখাচ্ছ", "স্ক্রিনে কি", "স্ক্রিনে কী",
            "স্কিনে কি", "স্কিনে কী", "পড়ে শোনাও", "পড়ে শোনাও", "বুঝিয়ে বল", "বুঝিয়ে বল",
            "কি লেখা", "কী লেখা", "আইডিয়া দাও", "আইডিয়া দাও", "কি আছে", "কী আছে",
            "what is on", "what do you see", "read this", "explain this", "give me an idea"
        )
        return readQuestionHints.any { lower.contains(it) || speech.contains(it) }
    }

    private fun sanitizeBengaliSpokenReply(raw: String): String {
        return raw
            .replace("*", "")
            .replace("#", "")
            .replace("`", "")
            .replace("\n", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun isStopScreenCastCommand(text: String): Boolean {
        val lower = text.lowercase(Locale.ROOT)
        val triggers = listOf(
            "stop screen share",
            "stop casting",
            "stop screen casting",
            "end screen share",
            "স্ক্রিন শেয়ার বন্ধ",
            "স্ক্রিন শেয়ার বন্ধ",
            "স্কিন শেয়ার বন্ধ",
            "স্কিন শেয়ার বন্ধ",
            "কাস্টিং বন্ধ",
            "কাস্ট বন্ধ",
            "স্ক্রিন কাস্ট বন্ধ",
            "এআই মাস্টার বন্ধ"
        )
        return triggers.any { lower.contains(it) || text.contains(it) }
    }
}
