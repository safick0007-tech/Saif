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
    val spokenReply: String,
    val actionSummary: String,
    val stopScreenCastRequested: Boolean = false
)

private data class AiMasterPlan(
    val spokenReply: String,
    val actions: List<AiMasterActionStep>,
    val needsNextStep: Boolean,
    val nextStepHint: String
)

/**
 * The **AI Master** Multimodal Vision + Analysis + Idea + A-to-Z Action Brain for Mark-LVII
 * Live Screen Sharing / Casting.
 *
 * Combines:
 * 1. Live `MediaProjection` JPEG screenshots (actually SEES everything on screen — text, photos,
 *    videos, posts, chat threads, buttons, errors, charts).
 * 2. Live `JarvisAccessibilityBridge` interactive element coordinates & text map.
 * 3. Multi-key Gemini Vision (`gemini-2.5-flash` -> `gemini-2.5-flash-lite`) with Groq fallback.
 * 4. Multi-step autonomous execution (up to 4 chained screens) for reading, writing, brainstorming
 *    ideas, opening apps, clicking, scrolling, typing, and completing A-to-Z tasks on voice command.
 */
class AiMasterScreenController(
    private val deviceActions: DeviceActionsController
) {
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(14, TimeUnit.SECONDS)
            .readTimeout(28, TimeUnit.SECONDS)
            .writeTimeout(18, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .build()
    }

    private val groqClient by lazy { GroqChatClient(httpClient) }

    private val recentTurns = ArrayDeque<Pair<String, String>>(8)

    fun clearSessionMemory() {
        synchronized(recentTurns) { recentTurns.clear() }
    }

    suspend fun handleLiveVoiceCommand(
        event: ScreenCastCommandEvent,
        settings: AssistantSettings,
        explicitGeminiKeys: String,
        explicitGroqKeys: String
    ): AiMasterTurnResult = withContext(Dispatchers.IO) {
        val userSpeech = event.transcript.trim()
        if (userSpeech.isBlank()) {
            return@withContext AiMasterTurnResult(
                spokenReply = "",
                actionSummary = ""
            )
        }

        // Instant voice stop check
        if (isStopScreenCastCommand(userSpeech)) {
            return@withContext AiMasterTurnResult(
                spokenReply = "ঠিক আছে স্যার, লাইভ স্ক্রিন শেয়ারিং বন্ধ করে দিচ্ছি।",
                actionSummary = "স্ক্রিন শেয়ারিং বন্ধ",
                stopScreenCastRequested = true
            )
        }

        val combinedActionsLog = mutableListOf<String>()
        var latestSpokenReply = ""
        var currentGoalPrompt = userSpeech
        var currentJpeg = event.screenJpeg
        var currentSw = event.screenWidthPx
        var currentSh = event.screenHeightPx

        val resolvedGeminiKeys = FirebaseSafeGuard.resolveDirectGeminiApiKey(
            explicitGeminiKeys.ifBlank { settings.geminiApiKey }
        )
        val resolvedGroqKeys = explicitGroqKeys.ifBlank { settings.groqApiKeys }

        for (stepIdx in 1..MAX_MASTER_CHAIN_STEPS) {
            // 1. Safety Shield check before EVERY vision/action step
            val a11yState = JarvisAccessibilityBridge.state.value
            val fgPkg = JarvisAccessibilityBridge.getForegroundPackageName().ifBlank { event.foregroundPackage }
            val excluded = JarvisAccessibilityBridge.userExcludedPackages.value
            val shieldCheck = AccessibilitySafetyShield.evaluatePackage(fgPkg, null, excluded)
            if (a11yState.safetyShieldActive || shieldCheck.isBlocked) {
                val msg = "স্যার, সেফটি শিল্ড চালু আছে—ব্যাংক, পেমেন্ট বা পাসওয়ার্ড স্ক্রিনে আমি কোনো ক্লিক বা স্ক্রিন বিশ্লেষণ করি না।"
                return@withContext AiMasterTurnResult(
                    spokenReply = msg,
                    actionSummary = "সেফটি শিল্ড সক্রিয়"
                )
            }

            // 2. Capture live Accessibility interactive tree + visible text (if Accessibility is enabled)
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

            // On follow-up steps (stepIdx > 1), request a brand-new live MediaProjection frame!
            if (stepIdx > 1) {
                ScreenCastBridge.requestImmediateFrameCapture()
                delay(350L)
                val (freshJpeg, sw, sh) = ScreenCastBridge.getLatestScreenFrame()
                if (freshJpeg != null) {
                    currentJpeg = freshJpeg
                    currentSw = sw
                    currentSh = sh
                }
            }

            // 3. Ask AI Master Brain (Gemini Vision multimodal primary -> Groq text fallback)
            val plan = queryAiMasterPlan(
                userCommand = currentGoalPrompt,
                originalCommand = userSpeech,
                stepIndex = stepIdx,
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
                val fallback = if (latestSpokenReply.isNotBlank()) {
                    latestSpokenReply
                } else {
                    "স্যার, এই মুহূর্তে এআই সার্ভারে চাপ একটু বেশি—আরেকবার বলুন, আমি সাথে সাথে করে দিচ্ছি।"
                }
                return@withContext AiMasterTurnResult(
                    spokenReply = fallback,
                    actionSummary = combinedActionsLog.joinToString(" → ")
                )
            }

            if (plan.spokenReply.isNotBlank()) {
                latestSpokenReply = plan.spokenReply
            }

            // 4. Execute ordered device / accessibility actions right now!
            var anyActionExecuted = false
            for (act in plan.actions.take(5)) {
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
                val settleMs = act.waitMs.coerceIn(0L, 2_500L)
                if (settleMs > 0L) {
                    delay(settleMs)
                } else if (act.type in setOf("OPEN_APP", "TAP_ELEMENT", "TAP_COORDINATE", "TAP_TEXT", "YOUTUBE_PLAY", "WEB_SEARCH")) {
                    delay(650L)
                }
            }

            if (!plan.needsNextStep || !anyActionExecuted || stepIdx == MAX_MASTER_CHAIN_STEPS) {
                break
            }

            currentGoalPrompt = "Original user request: \"$userSpeech\". " +
                "Actions completed so far: ${combinedActionsLog.joinToString(", ")}. " +
                "Next step hint: ${plan.nextStepHint.ifBlank { "Inspect the updated screen and finish the user's request." }}"
            delay(450L)
        }

        val finalReply = latestSpokenReply.ifBlank {
            if (combinedActionsLog.isNotEmpty()) {
                "স্যার, কাজটা সম্পন্ন করেছি—${combinedActionsLog.last()}।"
            } else {
                "স্যার, স্ক্রিন দেখেছি—আপনি কী কাজ করতে চান আরেকটু পরিষ্কার করে বলুন।"
            }
        }

        synchronized(recentTurns) {
            if (recentTurns.size >= 6) recentTurns.removeFirst()
            recentTurns.addLast(userSpeech to finalReply.take(240))
        }

        AiMasterTurnResult(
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
        val promptText = buildMasterPrompt(
            userCommand = userCommand,
            originalCommand = originalCommand,
            stepIndex = stepIndex,
            screenWidthPx = screenWidthPx,
            screenHeightPx = screenHeightPx,
            foregroundPackage = foregroundPackage,
            snapshot = snapshot,
            visibleText = visibleText,
            hasScreenshot = screenJpeg != null && screenJpeg.isNotEmpty(),
            isAccessibilityReady = isAccessibilityReady
        )

        // 1) Primary: Multimodal Gemini Vision (sends the real MediaProjection JPEG + UI map!)
        val geminiKeys = GeminiKeyRotator.acquireAllKeysPrioritized(
            rawKeys = geminiKeysRaw,
            includeBuildFallback = true,
            bucket = GeminiKeyBucket.GENERAL
        )
        val visionModels = listOf("gemini-2.5-flash", "gemini-2.5-flash-lite")

        for (model in visionModels) {
            for (apiKey in geminiKeys) {
                try {
                    val rawJson = callGeminiVisionJson(
                        apiKey = apiKey,
                        model = model,
                        promptText = promptText,
                        jpegBytes = screenJpeg
                    )
                    if (!rawJson.isNullOrBlank()) {
                        GeminiKeyRotator.markKeySuccess(apiKey, GeminiKeyBucket.GENERAL)
                        val parsed = parseAiMasterPlan(rawJson)
                        if (parsed != null) return parsed
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    val msg = t.message.orEmpty()
                    Log.w(MASTER_TAG, "Gemini Vision ($model) error: $msg")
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

        // 2) Seamless Fallback: Groq Chat with full Accessibility screen snapshot & text
        if (GroqChatClient.parseApiKeys(groqKeysRaw).isNotEmpty()) {
            val groqReply: String? = runCatching {
                groqClient.generateChatReply(
                    rawApiKeys = groqKeysRaw,
                    systemPrompt = "You are Mark-LVII JARVIS AI Master controlling an Android screen. Respond ONLY with valid JSON matching the requested schema.",
                    history = emptyList(),
                    userPrompt = promptText,
                    temperature = 0.25f,
                    maxTokens = 650
                )
            }.getOrNull()
            if (!groqReply.isNullOrBlank()) {
                return parseAiMasterPlan(groqReply)
            }
        }

        return null
    }

    private fun callGeminiVisionJson(
        apiKey: String,
        model: String,
        promptText: String,
        jpegBytes: ByteArray?
    ): String? {
        val url = "https://generativelanguage.googleapis.com/v1beta/models/$model:generateContent?key=$apiKey"
        val parts = JSONArray().apply {
            put(JSONObject().put("text", promptText))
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
            .put(
                "generationConfig",
                JSONObject()
                    .put("temperature", 0.25)
                    .put("maxOutputTokens", 750)
                    .put("responseMimeType", "application/json")
            )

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
                sb.append(outParts.optJSONObject(i)?.optString("text").orEmpty())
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
        hasScreenshot: Boolean,
        isAccessibilityReady: Boolean
    ): String {
        val historyBlock = synchronized(recentTurns) {
            if (recentTurns.isEmpty()) "None"
            else recentTurns.joinToString("\n") { (u, j) -> "User: $u\nJARVIS: $j" }
        }

        val uiElementsBlock = if (snapshot.elements.isNotEmpty()) {
            snapshot.elements.take(55).joinToString("\n") { el ->
                val flags = buildList {
                    if (el.clickable) add("CLICK")
                    if (el.editable) add("INPUT")
                    if (el.scrollable) add("SCROLL")
                }.joinToString(",")
                "#${el.id} [${el.role}|$flags] \"${el.label.take(65)}\" @(${el.centerX},${el.centerY})"
            }
        } else {
            "No Accessibility elements captured (Accessibility enabled=$isAccessibilityReady)."
        }

        return """
You are **JARVIS AI Master (Mark-LVII)** — the user's super-intelligent, live screen-seeing Android companion and A-to-Z executor.
You SEE the user's LIVE phone screen (${screenWidthPx}x${screenHeightPx}px, screenshot attached=$hasScreenshot) and can READ, ANALYZE, GIVE BRILLIANT IMPROVEMENT IDEAS, WRITE/TYPE polished content, and CONTROL ANY APP instantaneously!

CURRENT CONTEXT:
- Foreground app package: ${foregroundPackage.ifBlank { "unknown" }}
- Step $stepIndex of $MAX_MASTER_CHAIN_STEPS
- Recent conversation:
$historyBlock
- Visible screen text excerpt:
${visibleText.take(1_400).ifBlank { "(rely on attached live screenshot)" }}
- Interactive UI elements (exact real screen coordinates):
$uiElementsBlock

USER SPOKE RIGHT NOW:
"$userCommand"
(Original goal: "$originalCommand")

YOUR CAPABILITIES & RULES:
1. **Language & Tone**: Reply in warm, natural, spoken **Bengali (বাংলা)** (or English if the user spoke pure English). Address the user respectfully as "স্যার". Keep `spokenReply` crisp (2–4 natural spoken sentences, no markdown symbols, no bullet stars, ready to be spoken aloud by Gemini Studio Voice!).
2. **Reading & Smart Ideas**: If the user asks what is on screen, to read/explain something, or asks for ideas/improvements (e.g. better caption, video idea, reply idea, study explanation, error fix), LOOK closely at the attached screenshot AND visible text, explain clearly, and give a genuinely smart, practical improvement idea ("এইভাবে করলে আরও ভালো হবে..."). Return `"actions": []` when only reading/advising is requested.
3. **Writing & Instant App Execution**: If the user asks to open an app, search, play a song/video, scroll, click a button, write/compose a message/comment/note, or do ANY in-app task:
   - Include exact ordered actions in `"actions"`.
   - For `TYPE_TEXT`, write complete, natural, polished text directly in `"text"` (Bengali or English as appropriate). If an INPUT element `#id` exists, set `"elementId"`.
   - For tapping visible buttons, prefer `TAP_ELEMENT` with exact `"elementId"` from the UI list, OR `TAP_TEXT` with exact visible label, OR `TAP_COORDINATE` with real `(x, y)` on `${screenWidthPx}x${screenHeightPx}` if visible in screenshot.
   - If the task requires another screen after opening an app or clicking (e.g. Open WhatsApp -> next screen search/type), set `"needsNextStep": true` and explain what to do next in `"nextStepHint"`.
   - If Accessibility is disabled (`$isAccessibilityReady == false`) and the user requested tapping/typing inside an app, gently remind them in `spokenReply` to turn on Accessibility once, while still doing `OPEN_APP` / `YOUTUBE_PLAY` / `WEB_SEARCH` / reading / giving ideas!
4. **Safety**: Never perform financial transfers, UPI payments, or password entry.

ALLOWED ACTION TYPES:
- `OPEN_APP`: `{"type":"OPEN_APP","appName":"WhatsApp","waitMs":900}`
- `YOUTUBE_PLAY`: `{"type":"YOUTUBE_PLAY","urlOrQuery":"new bengali song"}`
- `WEB_SEARCH`: `{"type":"WEB_SEARCH","urlOrQuery":"cricket live score"}`
- `OPEN_URL`: `{"type":"OPEN_URL","urlOrQuery":"https://..."}`
- `TAP_ELEMENT`: `{"type":"TAP_ELEMENT","elementId":12,"text":"Send","waitMs":500}`
- `TAP_TEXT`: `{"type":"TAP_TEXT","text":"Next","waitMs":500}`
- `TAP_COORDINATE`: `{"type":"TAP_COORDINATE","x":540,"y":1200,"waitMs":500}`
- `TYPE_TEXT`: `{"type":"TYPE_TEXT","elementId":15,"text":"আপনার লেখা","submit":false,"waitMs":400}`
- `SCROLL`: `{"type":"SCROLL","direction":"DOWN","waitMs":450}` (DOWN/UP/LEFT/RIGHT)
- `GLOBAL_ACTION`: `{"type":"GLOBAL_ACTION","direction":"BACK","waitMs":450}` (BACK/HOME/RECENTS/NOTIFICATIONS)
- `FLASHLIGHT_ON` / `FLASHLIGHT_OFF`

OUTPUT STRICT JSON ONLY:
{
  "spokenReply": "Natural spoken response in Bengali/English to speak aloud right now",
  "actions": [],
  "needsNextStep": false,
  "nextStepHint": ""
}
        """.trimIndent()
    }

    private fun parseAiMasterPlan(raw: String): AiMasterPlan? {
        return runCatching {
            val cleaned = raw
                .replace("```json", "", ignoreCase = true)
                .replace("```", "")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) {
                // Model returned plain text instead of JSON — still speak it!
                return AiMasterPlan(
                    spokenReply = cleaned.take(500),
                    actions = emptyList(),
                    needsNextStep = false,
                    nextStepHint = ""
                )
            }
            val obj = JSONObject(cleaned.substring(start, end + 1))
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
                spokenReply = spoken,
                actions = actions,
                needsNextStep = needsNext,
                nextStepHint = hint
            )
        }.onFailure {
            Log.w(MASTER_TAG, "Failed to parse AI Master JSON: ${it.message}")
        }.getOrNull()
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
