package com.example.core.appagent

import android.util.Log
import com.example.core.DeviceActionsController
import com.example.core.InstalledAppItem
import com.example.core.accessibility.AccessibilitySafetyShield
import com.example.core.accessibility.JarvisAccessibilityBridge
import com.example.core.accessibility.SafeGestureDirection
import com.example.core.accessibility.SafeGlobalAction
import com.example.core.ai.DirectGeminiRestClient
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.ai.GroqChatClient
import com.example.data.AssistantSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

private const val AGENT_TAG = "InAppTaskAgent"
private const val MAX_AGENT_STEPS = 12

data class ScreenUiElement(
    val id: Int,
    val label: String,
    val role: String,
    val clickable: Boolean,
    val editable: Boolean,
    val centerX: Int,
    val centerY: Int,
    val checkedState: String = "",
    val scrollable: Boolean = false
)

data class InteractiveScreenSnapshot(
    val success: Boolean,
    val packageName: String = "",
    val elements: List<ScreenUiElement> = emptyList(),
    val blockedBySafetyShield: Boolean = false,
    val errorMessage: String = ""
)

data class InAppAgentUiState(
    val isRunning: Boolean = false,
    val isHandsFreePilotActive: Boolean = false,
    val targetAppLabel: String = "",
    val goal: String = "",
    val currentStep: Int = 0,
    val maxSteps: Int = MAX_AGENT_STEPS,
    val statusMessage: String = "",
    val lastScreenGuidelineBn: String = "",
    val stepHistory: List<String> = emptyList(),
    val completedSummary: String? = null,
    val errorMessage: String? = null,
    val needsAccessibilityPermission: Boolean = false
)

private data class AgentStepDecision(
    val action: String,
    val elementId: Int = -1,
    val text: String = "",
    val pressEnter: Boolean = true,
    val thoughtBn: String = "",
    val summaryBn: String = ""
)

/**
 * Safety-Shielded Autonomous Hands-Free Full-Phone Pilot & In-App Task Agent for Mark-LVII.
 *
 * Security Guarantees:
 * - Strictly honors `AccessibilitySafetyShield` before launch AND on every single step
 *   (blocks banking/UPI/payment/OTP/password/excluded apps).
 * - Never auto-taps financial, purchase, uninstall, or destructive buttons — pauses immediately
 *   and hands control back to the user.
 * - Shows a floating top STOP (and optional Voice) overlay banner during execution.
 * - Hard capped at 12 steps per task with loop protection and full Throwable safety.
 */
class InAppTaskAgent(
    private val deviceActions: DeviceActionsController
) {
    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private val groqClient by lazy { GroqChatClient(httpClient) }
    private val geminiRestClient by lazy { DirectGeminiRestClient(httpClient) }

    private val cancelRequested = AtomicBoolean(false)

    companion object {
        private val SENSITIVE_ELEMENT_KEYWORDS = listOf(
            "pay", "pay now", "proceed to pay", "buy now", "place order", "confirm order",
            "transfer", "send money", "upi", "pin", "otp", "password", "cvv",
            "uninstall", "delete account", "factory reset", "format", "erase all",
            "পেমেন্ট", "টাকা পাঠাও", "আনইনস্টল", "অর্ডার কনফার্ম", "পাসওয়ার্ড", "ওটিপি"
        )
    }

    fun requestStop(dismissBanner: Boolean = true) {
        cancelRequested.set(true)
        if (dismissBanner) {
            JarvisAccessibilityBridge.dismissAgentStopBanner()
        }
    }

    /**
     * Opens the specified app (or inspects the currently open app if `appQuery` is null/blank),
     * scans its real live screen elements, and speaks a clear Bengali guideline of what options
     * are available right now so the user can give follow-up voice instructions hands-free.
     */
    suspend fun openAndGuideApp(
        appQuery: String?,
        phoneAppGuideEngine: PhoneAppGuideEngine,
        settings: AssistantSettings,
        explicitGeminiKey: String,
        keepHandsFreeBanner: Boolean = false,
        onVoiceTap: (() -> Unit)? = null,
        onStopAll: (() -> Unit)? = null,
        onProgress: (InAppAgentUiState) -> Unit
    ): InAppAgentUiState = withContext(Dispatchers.IO) {
        cancelRequested.set(false)
        val stopHandler: () -> Unit = {
            requestStop(dismissBanner = true)
            onStopAll?.invoke()
        }

        if (!JarvisAccessibilityBridge.state.value.isOperational) {
            val needPerm = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = appQuery.orEmpty(),
                goal = "অ্যাপের গাইডলাইন পড়া",
                statusMessage = "স্ক্রিন দেখে গাইডলাইন বলার জন্য Accessibility Service চালু করা প্রয়োজন।",
                errorMessage = "স্যার, অ্যাপ খুলে স্ক্রিনের গাইডলাইন দেখার জন্য Control বা Actions থেকে Accessibility সার্ভিস একবার অন করে দিন।",
                needsAccessibilityPermission = true
            )
            onProgress(needPerm)
            return@withContext needPerm
        }

        val installed = deviceActions.listLaunchableApps()
        var targetLabel = ""
        var targetPkg = ""

        if (!appQuery.isNullOrBlank()) {
            val matched = findBestMatchingApp(installed, appQuery.trim().lowercase(Locale.ROOT))
            if (matched == null) {
                val notFound = InAppAgentUiState(
                    isRunning = false,
                    isHandsFreePilotActive = keepHandsFreeBanner,
                    targetAppLabel = appQuery,
                    errorMessage = "স্যার, আপনার ফোনে '$appQuery' অ্যাপটি খুঁজে পাওয়া যায়নি।"
                )
                onProgress(notFound)
                return@withContext notFound
            }

            val preSafety = AccessibilitySafetyShield.evaluatePackage(
                packageName = matched.packageName,
                className = null,
                userExcludedPackages = JarvisAccessibilityBridge.userExcludedPackages.value
            )
            if (preSafety.isBlocked) {
                val blocked = InAppAgentUiState(
                    isRunning = false,
                    isHandsFreePilotActive = keepHandsFreeBanner,
                    targetAppLabel = matched.label,
                    errorMessage = "সেফটি শিল্ড সুরক্ষা: '${matched.label}' একটি ব্যাংকিং/পেমেন্ট বা সুরক্ষিত অ্যাপ। নিরাপত্তার জন্য জার্ভিস এর ভিতরে স্ক্রিন পড়বে না।"
                )
                onProgress(blocked)
                return@withContext blocked
            }

            targetLabel = matched.label
            targetPkg = matched.packageName

            onProgress(
                InAppAgentUiState(
                    isRunning = true,
                    isHandsFreePilotActive = keepHandsFreeBanner,
                    targetAppLabel = targetLabel,
                    goal = "গাইডলাইন বিশ্লেষণ",
                    currentStep = 1,
                    statusMessage = "$targetLabel খোলা হচ্ছে এবং স্ক্রিন গাইডলাইন তৈরি হচ্ছে..."
                )
            )
            JarvisAccessibilityBridge.showAgentStopBanner(
                statusText = "JARVIS PILOT • $targetLabel গাইডলাইন দেখা হচ্ছে...",
                onStop = stopHandler,
                onVoiceTap = onVoiceTap
            )

            val launched = deviceActions.openAppByQuery(matched.label)
            if (!launched.success) {
                if (!keepHandsFreeBanner) JarvisAccessibilityBridge.dismissAgentStopBanner()
                val fail = InAppAgentUiState(
                    isRunning = false,
                    isHandsFreePilotActive = keepHandsFreeBanner,
                    targetAppLabel = targetLabel,
                    errorMessage = "স্যার, $targetLabel খোলা যায়নি।"
                )
                onProgress(fail)
                return@withContext fail
            }
            delay(1_000L)
        } else {
            val fgPkg = JarvisAccessibilityBridge.getForegroundPackageName()
            val matchedFg = installed.firstOrNull { it.packageName.equals(fgPkg, ignoreCase = true) }
            targetLabel = matchedFg?.label ?: fgPkg.substringAfterLast('.').ifBlank { "বর্তমান অ্যাপ" }
            targetPkg = fgPkg
            onProgress(
                InAppAgentUiState(
                    isRunning = true,
                    isHandsFreePilotActive = keepHandsFreeBanner,
                    targetAppLabel = targetLabel,
                    goal = "বর্তমান স্ক্রিনের গাইডলাইন",
                    currentStep = 1,
                    statusMessage = "$targetLabel-এর বর্তমান স্ক্রিন বিশ্লেষণ চলছে..."
                )
            )
        }

        try {
            val snapshot = JarvisAccessibilityBridge.captureInteractiveScreenElements()
            if (snapshot.blockedBySafetyShield) {
                val blocked = InAppAgentUiState(
                    isRunning = false,
                    isHandsFreePilotActive = keepHandsFreeBanner,
                    targetAppLabel = targetLabel,
                    errorMessage = "সেফটি শিল্ড সুরক্ষা: সংবেদনশীল বা ব্যাংকিং স্ক্রিন শনাক্ত হওয়ায় জার্ভিস নিরাপদে বিরতি নিয়েছে।"
                )
                onProgress(blocked)
                return@withContext blocked
            }

            val resolvedPkg = snapshot.packageName.ifBlank { targetPkg }
            val resolvedAppItem = installed.firstOrNull { it.packageName.equals(resolvedPkg, ignoreCase = true) }
                ?: InstalledAppItem(label = targetLabel.ifBlank { "অ্যাপ" }, packageName = resolvedPkg)
            val appPurpose = runCatching {
                phoneAppGuideEngine.explainSingleApp(resolvedAppItem, settings, explicitGeminiKey).purposeBn
            }.getOrDefault("")

            val guidelineBn = buildLiveScreenGuidelineBn(
                appLabel = resolvedAppItem.label,
                appPurposeBn = appPurpose,
                snapshot = snapshot,
                settings = settings,
                explicitGeminiKey = explicitGeminiKey
            )

            val done = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = resolvedAppItem.label,
                goal = "গাইডলাইন বিশ্লেষণ",
                currentStep = 1,
                lastScreenGuidelineBn = guidelineBn,
                stepHistory = listOf("${resolvedAppItem.label}-এর স্ক্রিন গাইডলাইন তৈরি সম্পন্ন"),
                completedSummary = guidelineBn
            )
            onProgress(done)
            done
        } catch (t: Throwable) {
            Log.e(AGENT_TAG, "openAndGuideApp failed safely", t)
            val err = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = targetLabel,
                errorMessage = "স্যার, এই অ্যাপের স্ক্রিন গাইডলাইন পড়তে সাময়িক সমস্যা হয়েছে।"
            )
            onProgress(err)
            err
        } finally {
            if (keepHandsFreeBanner && !cancelRequested.get()) {
                JarvisAccessibilityBridge.showAgentStopBanner(
                    statusText = "JARVIS PILOT • $targetLabel প্রস্তুত — কী করব বলুন",
                    onStop = stopHandler,
                    onVoiceTap = onVoiceTap
                )
            } else {
                JarvisAccessibilityBridge.dismissAgentStopBanner()
            }
        }
    }

    /**
     * Executes a multi-step task directly inside whichever safe app is currently open on screen,
     * WITHOUT relaunching the app — enabling true hands-free chained voice commands!
     */
    suspend fun runTaskOnCurrentScreen(
        goal: String,
        settings: AssistantSettings,
        explicitGeminiKey: String,
        keepHandsFreeBanner: Boolean = true,
        onVoiceTap: (() -> Unit)? = null,
        onStopAll: (() -> Unit)? = null,
        onProgress: (InAppAgentUiState) -> Unit
    ): InAppAgentUiState = withContext(Dispatchers.IO) {
        cancelRequested.set(false)
        val stopHandler: () -> Unit = {
            requestStop(dismissBanner = true)
            onStopAll?.invoke()
        }

        if (!JarvisAccessibilityBridge.state.value.isOperational) {
            val needPerm = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = "বর্তমান স্ক্রিন",
                goal = goal,
                statusMessage = "অ্যাপের ভেতরে কাজ করার জন্য Accessibility Service চালু করা প্রয়োজন।",
                errorMessage = "স্যার, স্ক্রিনে কাজ করার জন্য Control বা Actions থেকে Accessibility সার্ভিস একবার অন করে দিন।",
                needsAccessibilityPermission = true
            )
            onProgress(needPerm)
            return@withContext needPerm
        }

        val fgPkg = JarvisAccessibilityBridge.getForegroundPackageName()
        val preSafety = AccessibilitySafetyShield.evaluatePackage(
            packageName = fgPkg,
            className = null,
            userExcludedPackages = JarvisAccessibilityBridge.userExcludedPackages.value
        )
        if (preSafety.isBlocked) {
            val blocked = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = fgPkg.substringAfterLast('.').ifBlank { "সুরক্ষিত অ্যাপ" },
                goal = goal,
                errorMessage = "সেফটি শিল্ড সুরক্ষা: বর্তমান অ্যাপটি ব্যাংকিং/পেমেন্ট বা সুরক্ষিত অ্যাপ হওয়ায় জার্ভিস এর ভেতরে কাজ করবে না।"
            )
            onProgress(blocked)
            return@withContext blocked
        }

        val installed = deviceActions.listLaunchableApps()
        val appLabel = installed.firstOrNull { it.packageName.equals(fgPkg, ignoreCase = true) }?.label
            ?: fgPkg.substringAfterLast('.').ifBlank { "বর্তমান অ্যাপ" }

        // ZERO-LATENCY LOCAL FAST-PATH: executes direct gestures, send, type+send, play video, and visible label taps in <100ms!
        tryInstantLocalAction(
            goal = goal,
            appLabel = appLabel,
            keepHandsFreeBanner = keepHandsFreeBanner
        )?.let { instantResult ->
            onProgress(instantResult)
            return@withContext instantResult
        }

        executeAgentLoop(
            initialAppLabel = appLabel,
            goal = goal,
            initialHistory = mutableListOf("বর্তমান স্ক্রিনে কাজ শুরু: $appLabel"),
            settings = settings,
            explicitGeminiKey = explicitGeminiKey,
            keepHandsFreeBanner = keepHandsFreeBanner,
            onVoiceTap = onVoiceTap,
            stopHandler = stopHandler,
            onProgress = onProgress
        )
    }

    /**
     * AI Smart Polished Message Composer & Direct In-App Typing Engine:
     * 1) Uses Gemini 2.5 Flash (or Groq fast-path) to rewrite the user's rough spoken instruction
     *    into a clean, well-structured, polite message in the exact requested language & tone.
     * 2) If a target app (e.g. WhatsApp) is specified and not yet open, launches it cleanly
     *    (and opens the specified recipient chat if given!).
     * 3) Injects the polished message directly into the live message input field (`com.whatsapp:id/entry`
     *    or any focused/visible `EditText`) with automatic `ACTION_SET_TEXT` + Clipboard `ACTION_PASTE` fallback!
     * 4) Optionally taps Send immediately if the user explicitly said "সেন্ড করো / পাঠিয়ে দাও / send".
     */
    suspend fun composePolishedMessageAndType(
        instruction: String,
        targetAppQuery: String?,
        recipientName: String?,
        autoSend: Boolean,
        settings: AssistantSettings,
        explicitGeminiKey: String,
        keepHandsFreeBanner: Boolean = true,
        onVoiceTap: (() -> Unit)? = null,
        onStopAll: (() -> Unit)? = null,
        onProgress: (InAppAgentUiState) -> Unit
    ): InAppAgentUiState = withContext(Dispatchers.IO) {
        cancelRequested.set(false)
        val stopHandler: () -> Unit = {
            requestStop(dismissBanner = true)
            onStopAll?.invoke()
        }

        if (!JarvisAccessibilityBridge.state.value.isOperational) {
            val needPerm = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = targetAppQuery ?: "বর্তমান অ্যাপ",
                goal = instruction,
                errorMessage = "স্যার, হোয়াটসঅ্যাপ বা অন্য অ্যাপে সরাসরি টাইপ করার জন্য প্রথমে Accessibility সার্ভিসটি অন করে দিন।",
                needsAccessibilityPermission = true
            )
            onProgress(needPerm)
            return@withContext needPerm
        }

        JarvisAccessibilityBridge.updatePilotOrbState("মেসেজ গুছিয়ে লিখছি...", true)
        onProgress(
            InAppAgentUiState(
                isRunning = true,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = targetAppQuery ?: "বর্তমান অ্যাপ",
                goal = instruction,
                currentStep = 1,
                statusMessage = "আপনার মেসেজটি সুন্দর করে গুছানো হচ্ছে..."
            )
        )

        val polishedMessage = draftPolishedMessageText(
            instruction = instruction,
            settings = settings,
            explicitGeminiKey = explicitGeminiKey
        )
        if (polishedMessage.isBlank()) {
            JarvisAccessibilityBridge.updatePilotOrbState("", false)
            val err = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = targetAppQuery ?: "বর্তমান অ্যাপ",
                goal = instruction,
                errorMessage = "স্যার, মেসেজটি তৈরি করা যায়নি। আবার একটু পরিষ্কার করে বলুন কী লিখব।"
            )
            onProgress(err)
            return@withContext err
        }

        // Open target app only if explicitly requested AND not already in foreground
        val fgPkg = JarvisAccessibilityBridge.getForegroundPackageName().lowercase(Locale.ROOT)
        val installed = deviceActions.listLaunchableApps()
        val matchedTarget = targetAppQuery?.let { findBestMatchingApp(installed, it.lowercase(Locale.ROOT)) }
        val resolvedLabel = matchedTarget?.label
            ?: installed.firstOrNull { it.packageName.equals(fgPkg, ignoreCase = true) }?.label
            ?: targetAppQuery
            ?: "বর্তমান অ্যাপ"

        if (matchedTarget != null && !fgPkg.equals(matchedTarget.packageName, ignoreCase = true)) {
            val preSafety = AccessibilitySafetyShield.evaluatePackage(
                packageName = matchedTarget.packageName,
                className = null,
                userExcludedPackages = JarvisAccessibilityBridge.userExcludedPackages.value
            )
            if (preSafety.isBlocked) {
                val blocked = InAppAgentUiState(
                    isRunning = false,
                    isHandsFreePilotActive = keepHandsFreeBanner,
                    targetAppLabel = matchedTarget.label,
                    goal = instruction,
                    errorMessage = "সেফটি শিল্ড সুরক্ষা: '${matchedTarget.label}' সুরক্ষিত অ্যাপ হওয়ায় জার্ভিস এর ভেতরে টাইপ করবে না।"
                )
                onProgress(blocked)
                return@withContext blocked
            }
            deviceActions.openAppByQuery(matchedTarget.label)
            delay(1_150L)
        }

        // If a specific recipient name was spoken AND we're on a chat list (no message box visible yet), open their chat first
        val initialSnap = JarvisAccessibilityBridge.captureInteractiveScreenElements()
        if (initialSnap.blockedBySafetyShield) {
            val blocked = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = resolvedLabel,
                goal = instruction,
                errorMessage = "সেফটি শিল্ড সুরক্ষা: সংবেদনশীল বা ব্যাংকিং স্ক্রিনে জার্ভিস টাইপ করবে না।"
            )
            onProgress(blocked)
            return@withContext blocked
        }

        val hasEditableNow = initialSnap.elements.any { it.editable }
        if (!hasEditableNow && !recipientName.isNullOrBlank()) {
            val contactNode = initialSnap.elements.firstOrNull { el ->
                el.clickable && !el.editable && el.label.contains(recipientName, ignoreCase = true)
            }
            if (contactNode != null) {
                JarvisAccessibilityBridge.tapAtCoordinate(contactNode.centerX, contactNode.centerY)
                delay(750L)
            } else {
                // Delegate multi-step contact open + polished text typing to the autonomous agent loop!
                val exactGoal = buildString {
                    append("Open the chat with '$recipientName', type this EXACT polished message into the message box: \"$polishedMessage\"")
                    if (autoSend) append(", and then tap the Send button.") else append(", and stop without pressing Send.")
                }
                return@withContext executeAgentLoop(
                    initialAppLabel = resolvedLabel,
                    goal = exactGoal,
                    initialHistory = mutableListOf("পলিশড মেসেজ তৈরি হয়েছে: $polishedMessage"),
                    settings = settings,
                    explicitGeminiKey = explicitGeminiKey,
                    keepHandsFreeBanner = keepHandsFreeBanner,
                    onVoiceTap = onVoiceTap,
                    stopHandler = stopHandler,
                    onProgress = onProgress
                )
            }
        }

        // Direct instant injection into WhatsApp / active chat message input box!
        JarvisAccessibilityBridge.updatePilotOrbState("টাইপ করছি...", true)
        val typedRes = JarvisAccessibilityBridge.typeText(polishedMessage)
        if (!typedRes.success) {
            // Try clicking visible editable box from snapshot and typing again
            val refreshedSnap = JarvisAccessibilityBridge.captureInteractiveScreenElements()
            val editEl = refreshedSnap.elements.lastOrNull { it.editable }
            val retryOk = if (editEl != null) {
                JarvisAccessibilityBridge.focusAndTypeAtElement(
                    x = editEl.centerX,
                    y = editEl.centerY,
                    text = polishedMessage,
                    submitSearch = false
                ).success
            } else false

            if (!retryOk) {
                JarvisAccessibilityBridge.updatePilotOrbState("", false)
                val fail = InAppAgentUiState(
                    isRunning = false,
                    isHandsFreePilotActive = keepHandsFreeBanner,
                    targetAppLabel = resolvedLabel,
                    goal = instruction,
                    errorMessage = "স্যার, স্ক্রিনে মেসেজ লেখার ঘরটি খুঁজে পাওয়া যায়নি। আগে চ্যাটটি খুলে তারপর আবার বলুন।"
                )
                onProgress(fail)
                return@withContext fail
            }
        }

        var sentNow = false
        if (autoSend) {
            delay(220L)
            val afterTypeSnap = JarvisAccessibilityBridge.captureInteractiveScreenElements()
            val sendBtn = findSendButtonElement(afterTypeSnap.elements)
            if (sendBtn != null && !isSensitiveElement(sendBtn.label)) {
                JarvisAccessibilityBridge.tapAtCoordinate(sendBtn.centerX, sendBtn.centerY)
                sentNow = true
            }
        }

        val summary = if (sentNow) {
            "স্যার, সুন্দর করে গুছিয়ে মেসেজটি টাইপ করে পাঠিয়ে দিয়েছি।"
        } else {
            "স্যার, সুন্দর করে গুছিয়ে টাইপ করে দিয়েছি। পাঠাতে চাইলে বলুন সেন্ড করো।"
        }
        JarvisAccessibilityBridge.updatePilotOrbState(if (sentNow) "সেন্ড সম্পন্ন ✓" else "টাইপ সম্পন্ন ✓", false)
        val done = InAppAgentUiState(
            isRunning = false,
            isHandsFreePilotActive = keepHandsFreeBanner,
            targetAppLabel = resolvedLabel,
            goal = instruction,
            currentStep = 1,
            stepHistory = listOf("গুছিয়ে লেখা মেসেজ: $polishedMessage"),
            completedSummary = summary
        )
        onProgress(done)
        done
    }

    private suspend fun draftPolishedMessageText(
        instruction: String,
        settings: AssistantSettings,
        explicitGeminiKey: String
    ): String {
        val systemPrompt = """
            You are Mark-LVII (JARVIS), an expert Bengali & English message writer.
            The user spoke a voice command asking you to write/polish a message to type directly into WhatsApp or another app.
            Task:
            - Extract ONLY the actual message content they want to say, and rewrite it so it sounds super clear, natural, polite, warm, and well-structured (সুন্দর করে গুছিয়ে লেখা).
            - Match the language the user asked for (if they asked for English/ইংরেজিতে, write natural English; otherwise write natural, clean Bengali বাংলা matching their tone).
            - Output ONLY the final ready-to-paste message text.
            - NEVER include quotes, greetings to the user ("স্যার, এই যে মেসেজ"), markdown, or explanations.
        """.trimIndent()
        val userPrompt = "User voice request: $instruction"

        var drafted: String? = null
        val groqKeys = settings.groqApiKeys.trim()
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            drafted = runCatching {
                withTimeout(5_500L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        userPrompt = userPrompt,
                        temperature = 0.35f
                    )
                }
            }.getOrNull()
        }

        val geminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(
            explicitGeminiKey.ifBlank { settings.geminiApiKey.trim() }
        )
        if (drafted.isNullOrBlank() && geminiKey.isNotBlank()) {
            drafted = runCatching {
                withTimeout(9_000L) {
                    geminiRestClient.generateContent(
                        apiKey = geminiKey,
                        model = "gemini-2.5-flash",
                        prompt = "$systemPrompt\n\n$userPrompt",
                        temperature = 0.35f,
                        skipDebounce = true,
                        fastChatMode = true
                    ).text
                }
            }.getOrNull()
        }

        return drafted
            ?.replace("```", "")
            ?.trim(' ', '"', '\'', '“', '”', '\n')
            ?.trim()
            .orEmpty()
    }

    /**
     * Executes common single-step hands-free Pilot actions directly on the live Accessibility tree
     * with ZERO network/LLM latency (<100ms), while strictly enforcing AccessibilitySafetyShield.
     */
    private suspend fun tryInstantLocalAction(
        goal: String,
        appLabel: String,
        keepHandsFreeBanner: Boolean
    ): InAppAgentUiState? {
        val text = goal.trim()
        val lower = text.lowercase(Locale.ROOT)

        fun instantDone(summary: String, stepNote: String): InAppAgentUiState = InAppAgentUiState(
            isRunning = false,
            isHandsFreePilotActive = keepHandsFreeBanner,
            targetAppLabel = appLabel,
            goal = text,
            currentStep = 1,
            stepHistory = listOf(stepNote),
            completedSummary = summary
        )

        // 1. Instant directional scroll / swipe / global nav
        when {
            lower.contains("scroll down") || lower.contains("swipe up") ||
                text.contains("নিচের থেকে উপরে") || text.contains("নিচে থেকে উপরে") ||
                text.contains("উপরের দিকে টান") || text.contains("নিচে স্ক্রল") ||
                text.contains("নিচে নামো") || text.contains("পরের ভিডিও") || text.contains("পরের রিল") -> {
                val res = JarvisAccessibilityBridge.performGesture(SafeGestureDirection.SCROLL_DOWN)
                if (res.success) return instantDone("নিচে স্ক্রল করা হয়েছে।", "তাৎক্ষণিক স্ক্রল ডাউন")
            }
            lower.contains("scroll up") || lower.contains("swipe down") ||
                text.contains("উপরের থেকে নিচে") || text.contains("উপরে থেকে নিচে") ||
                text.contains("নিচের দিকে টান") || text.contains("উপরে স্ক্রল") ||
                text.contains("উপরে ওঠো") || text.contains("উপরে উঠো") || text.contains("আগের ভিডিও") -> {
                val res = JarvisAccessibilityBridge.performGesture(SafeGestureDirection.SCROLL_UP)
                if (res.success) return instantDone("উপরে স্ক্রল করা হয়েছে।", "তাৎক্ষণিক স্ক্রল আপ")
            }
            lower.contains("swipe left") || text.contains("ডান থেকে বামে") || text.contains("বামে টান") || text.contains("বামে সরা") -> {
                val res = JarvisAccessibilityBridge.performGesture(SafeGestureDirection.SWIPE_LEFT)
                if (res.success) return instantDone("বামে সরানো হয়েছে।", "তাৎক্ষণিক সোয়াইপ লেফট")
            }
            lower.contains("swipe right") || text.contains("বাম থেকে ডানে") || text.contains("ডানে টান") || text.contains("ডানে সরা") -> {
                val res = JarvisAccessibilityBridge.performGesture(SafeGestureDirection.SWIPE_RIGHT)
                if (res.success) return instantDone("ডানে সরানো হয়েছে।", "তাৎক্ষণিক সোয়াইপ রাইট")
            }
            lower == "back" || lower == "go back" || text.contains("পিছনে") || text.contains("পেছনে") || text.contains("ব্যাক") -> {
                val res = JarvisAccessibilityBridge.performGlobalAction(SafeGlobalAction.BACK)
                if (res.success) return instantDone("আগের স্ক্রিনে যাওয়া হয়েছে।", "তাৎক্ষণিক ব্যাক")
            }
            lower == "home" || lower == "go home" || text.contains("হোমে যাও") || text == "হোম" -> {
                val res = JarvisAccessibilityBridge.performGlobalAction(SafeGlobalAction.HOME)
                if (res.success) return instantDone("হোম স্ক্রিনে যাওয়া হয়েছে।", "তাৎক্ষণিক হোম")
            }
        }

        // Capture live UI snapshot once for instant local typing / send / video-play / button tap
        val snapshot = JarvisAccessibilityBridge.captureInteractiveScreenElements()
        if (snapshot.blockedBySafetyShield) {
            return InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = appLabel,
                goal = text,
                errorMessage = "সেফটি শিল্ড সুরক্ষা: সংবেদনশীল বা ব্যাংকিং স্ক্রিনে জার্ভিস নিরাপদে বিরতি নিয়েছে।"
            )
        }
        if (!snapshot.success || snapshot.elements.isEmpty()) return null

        // 2. Instant Type (+ optional Auto-Send) into visible text field
        val typeMatch = Regex(
            "^(?:type|write|enter\\s+text|টাইপ\\s*করো|টাইপ\\s*কর|লেখো|লিখো|লিখে\\s*দাও|মেসেজ\\s*লেখো|মেসেজ\\s*লিখো)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        ).find(text)
        if (typeMatch != null) {
            val rawBody = typeMatch.groupValues[1].trim()
            val wantsSend = rawBody.contains("সেন্ড") ||
                rawBody.contains("পাঠিয়ে দাও") ||
                rawBody.contains("পাঠিয়ে দাও") ||
                rawBody.endsWith("পাঠাও") ||
                rawBody.lowercase(Locale.ROOT).endsWith(" and send") ||
                rawBody.lowercase(Locale.ROOT).endsWith(" then send")
            val cleanBody = rawBody
                .replace(Regex("(?:\\s*(?:এবং|আর|করে)?\\s*(?:সেন্ড\\s*করো|সেন্ড\\s*কর|সেন্ড|পাঠিয়ে\\s*দাও|পাঠিয়ে\\s*দাও|পাঠাও)|\\s+(?:and|then)\\s+send)$", RegexOption.IGNORE_CASE), "")
                .trim()
            val editableNode = snapshot.elements.firstOrNull { it.editable }
            if (editableNode != null && cleanBody.isNotBlank()) {
                val typed = JarvisAccessibilityBridge.focusAndTypeAtElement(
                    x = editableNode.centerX,
                    y = editableNode.centerY,
                    text = cleanBody,
                    submitSearch = !wantsSend
                )
                if (typed.success) {
                    if (wantsSend) {
                        delay(180L)
                        val refreshed = JarvisAccessibilityBridge.captureInteractiveScreenElements()
                        val sendBtn = findSendButtonElement(refreshed.elements.ifEmpty { snapshot.elements })
                        if (sendBtn != null && !isSensitiveElement(sendBtn.label)) {
                            JarvisAccessibilityBridge.tapAtCoordinate(sendBtn.centerX, sendBtn.centerY)
                            return instantDone("'$cleanBody' লিখে সেন্ড করা হয়েছে।", "তাৎক্ষণিক টাইপ ও সেন্ড: $cleanBody")
                        }
                    }
                    return instantDone("'$cleanBody' লেখা হয়েছে।", "তাৎক্ষণিক টাইপ: $cleanBody")
                }
            }
        }

        // 3. Instant Send Button tap ("সেন্ড করো", "মেসেজ সেন্ড করো", "পাঠিয়ে দাও", "পাঠাও", "send")
        val isSendRequest = lower == "send" || lower == "send it" || lower == "send message" ||
            lower == "press send" || lower == "tap send" ||
            text == "সেন্ড" || text == "সেন্ড করো" || text == "সেন্ড কর" ||
            text == "মেসেজ সেন্ড করো" || text == "মেসেজ সেন্ড কর" ||
            text == "মেসেজ পাঠাও" || text == "মেসেজ পাঠিয়ে দাও" || text == "মেসেজ পাঠিয়ে দাও" ||
            text == "পাঠিয়ে দাও" || text == "পাঠিয়ে দাও" || text == "পাঠাও"
        if (isSendRequest) {
            val sendBtn = findSendButtonElement(snapshot.elements)
            if (sendBtn != null && !isSensitiveElement(sendBtn.label)) {
                JarvisAccessibilityBridge.tapAtCoordinate(sendBtn.centerX, sendBtn.centerY)
                return instantDone("মেসেজ সেন্ড করা হয়েছে।", "তাৎক্ষণিক সেন্ড ট্যাপ: ${sendBtn.label}")
            }
        }

        // 4. Instant Video Play / First or Second Video Tap ("ভিডিও প্লে করো", "ভিডিও পেলে করো", "প্রথম ভিডিও চালাও")
        val isVideoPlayCmd = lower.contains("play video") || lower.contains("play this video") ||
            lower.contains("play first video") || lower.contains("play the first video") ||
            lower.contains("play second video") ||
            text.contains("ভিডিও প্লে") || text.contains("ভিডিও পেলে") || text.contains("ভিডিও চালাও") ||
            text.contains("ভিডিওটা চালাও") || text.contains("প্রথম ভিডিও") ||
            text.contains("দ্বিতীয় ভিডিও") || text.contains("দ্বিতীয় ভিডিও") ||
            text == "প্লে করো" || text == "পেলে করো"
        if (isVideoPlayCmd) {
            val pickSecond = lower.contains("second") || text.contains("দ্বিতীয়") || text.contains("দ্বিতীয়")
            // First check for an explicit Play button on screen
            val explicitPlay = if (!pickSecond) {
                snapshot.elements.firstOrNull { el ->
                    el.clickable && !isSensitiveElement(el.label) &&
                        (el.label.equals("Play", true) || el.label.equals("Play video", true) ||
                            el.label.contains("play video", true) || el.label.contains("প্লে", true))
                }
            } else null

            val candidate = explicitPlay ?: run {
                val contentCards = snapshot.elements
                    .filter { el ->
                        el.clickable && !el.editable && !isSensitiveElement(el.label) &&
                            el.centerY in 260..1850 &&
                            el.label.length >= 6 &&
                            !el.label.equals("Search", true) &&
                            !el.label.equals("Home", true) &&
                            !el.label.equals("Shorts", true) &&
                            !el.label.equals("Subscriptions", true)
                    }
                    .sortedBy { it.centerY }
                if (pickSecond) contentCards.getOrNull(1) ?: contentCards.firstOrNull()
                else contentCards.firstOrNull()
            }

            if (candidate != null) {
                JarvisAccessibilityBridge.tapAtCoordinate(candidate.centerX, candidate.centerY)
                return instantDone("ভিডিও চালু করা হয়েছে।", "তাৎক্ষণিক ভিডিও প্লে: ${candidate.label.take(40)}")
            }
        }

        // 5. Instant Direct Visible Label Match ("<label> ক্লিক/ট্যাপ/খোলো")
        val directLabel = Regex("^(?:tap|click|press|open|ট্যাপ|ক্লিক|খোলো)\\s+(?:on\\s+)?(.{2,40})$", RegexOption.IGNORE_CASE)
            .find(text)?.groupValues?.getOrNull(1)?.trim()
            ?: Regex("^(.{2,40}?)\\s+(?:বাটনে\\s+|অপশনে\\s+)?(?:ট্যাপ|ক্লিক|চাপো|খোলো)\\s*(?:করো|কর)?$")
                .find(text)?.groupValues?.getOrNull(1)?.trim()
        if (!directLabel.isNullOrBlank()) {
            val targetEl = snapshot.elements.firstOrNull { el ->
                el.clickable && !isSensitiveElement(el.label) &&
                    el.label.contains(directLabel, ignoreCase = true)
            }
            if (targetEl != null) {
                JarvisAccessibilityBridge.tapAtCoordinate(targetEl.centerX, targetEl.centerY)
                return instantDone("'${targetEl.label}' ট্যাপ করা হয়েছে।", "তাৎক্ষণিক ট্যাপ: ${targetEl.label}")
            }
        }

        return null
    }

    private fun findSendButtonElement(elements: List<ScreenUiElement>): ScreenUiElement? {
        val sendKeywords = listOf("send", "পাঠান", "পাঠাও", "post", "reply", "submit")
        return elements.firstOrNull { el ->
            el.clickable && !el.editable && !isSensitiveElement(el.label) &&
                sendKeywords.any { kw -> el.label.equals(kw, ignoreCase = true) }
        } ?: elements.firstOrNull { el ->
            el.clickable && !el.editable && !isSensitiveElement(el.label) &&
                sendKeywords.any { kw -> el.label.contains(kw, ignoreCase = true) } &&
                !el.label.contains("money", ignoreCase = true) &&
                !el.label.contains("টাকা", ignoreCase = true)
        }
    }

    suspend fun runTask(
        appQuery: String,
        goal: String,
        settings: AssistantSettings,
        explicitGeminiKey: String,
        keepHandsFreeBanner: Boolean = false,
        onVoiceTap: (() -> Unit)? = null,
        onStopAll: (() -> Unit)? = null,
        onProgress: (InAppAgentUiState) -> Unit
    ): InAppAgentUiState = withContext(Dispatchers.IO) {
        cancelRequested.set(false)
        val stopHandler: () -> Unit = {
            requestStop(dismissBanner = true)
            onStopAll?.invoke()
        }

        // 1. Check Accessibility Service availability first
        if (!JarvisAccessibilityBridge.state.value.isOperational) {
            val needPerm = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = appQuery,
                goal = goal,
                statusMessage = "অ্যাপের ভেতরে কাজ করার জন্য Accessibility Service চালু করা প্রয়োজন।",
                errorMessage = "স্যার, অ্যাপের ভেতরে ঢুকে কাজ করার জন্য Control ট্যাব থেকে 'Accessibility & Safety Shield' একবার অন করে দিন।",
                needsAccessibilityPermission = true
            )
            onProgress(needPerm)
            return@withContext needPerm
        }

        // 2. Locate target app on the user's phone
        val installed = deviceActions.listLaunchableApps()
        val queryLower = appQuery.trim().lowercase(Locale.ROOT)
        val matchedApp = findBestMatchingApp(installed, queryLower)

        if (matchedApp == null) {
            val notFound = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = appQuery,
                goal = goal,
                errorMessage = "স্যার, আপনার ফোনে '$appQuery' অ্যাপটি খুঁজে পাওয়া যায়নি।"
            )
            onProgress(notFound)
            return@withContext notFound
        }

        // 3. STRICT SAFETY SHIELD CHECK before launching the app!
        val excluded = JarvisAccessibilityBridge.userExcludedPackages.value
        val preSafety = AccessibilitySafetyShield.evaluatePackage(
            packageName = matchedApp.packageName,
            className = null,
            userExcludedPackages = excluded
        )
        if (preSafety.isBlocked) {
            val blocked = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = matchedApp.label,
                goal = goal,
                errorMessage = "সেফটি শিল্ড সুরক্ষা: '${matchedApp.label}' একটি ব্যাংকিং/পেমেন্ট বা সুরক্ষিত অ্যাপ। আপনার নিরাপত্তার জন্য জার্ভিস এর ভেতরে অটোমেশন চালাবে না।"
            )
            onProgress(blocked)
            return@withContext blocked
        }

        val history = mutableListOf("অ্যাপ খোলা হচ্ছে: ${matchedApp.label}")
        onProgress(
            InAppAgentUiState(
                isRunning = true,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = matchedApp.label,
                goal = goal,
                currentStep = 0,
                maxSteps = MAX_AGENT_STEPS,
                statusMessage = "${matchedApp.label} খোলা হচ্ছে...",
                stepHistory = history.toList()
            )
        )
        JarvisAccessibilityBridge.showAgentStopBanner(
            statusText = "JARVIS • ${matchedApp.label} খোলা হচ্ছে...",
            onStop = stopHandler,
            onVoiceTap = onVoiceTap
        )

        val launchRes = deviceActions.openAppByQuery(matchedApp.label)
        if (!launchRes.success) {
            if (!keepHandsFreeBanner) JarvisAccessibilityBridge.dismissAgentStopBanner()
            val fail = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = matchedApp.label,
                goal = goal,
                stepHistory = history.toList(),
                errorMessage = "স্যার, ${matchedApp.label} চালু করা যায়নি।"
            )
            onProgress(fail)
            return@withContext fail
        }

        // Wait briefly for app UI to settle on screen
        delay(950L)

        executeAgentLoop(
            initialAppLabel = matchedApp.label,
            goal = goal,
            initialHistory = history,
            settings = settings,
            explicitGeminiKey = explicitGeminiKey,
            keepHandsFreeBanner = keepHandsFreeBanner,
            onVoiceTap = onVoiceTap,
            stopHandler = stopHandler,
            onProgress = onProgress
        )
    }

    private suspend fun executeAgentLoop(
        initialAppLabel: String,
        goal: String,
        initialHistory: MutableList<String>,
        settings: AssistantSettings,
        explicitGeminiKey: String,
        keepHandsFreeBanner: Boolean,
        onVoiceTap: (() -> Unit)?,
        stopHandler: () -> Unit,
        onProgress: (InAppAgentUiState) -> Unit
    ): InAppAgentUiState {
        var activeAppLabel = initialAppLabel
        val history = initialHistory

        fun emitProgress(step: Int, status: String) {
            onProgress(
                InAppAgentUiState(
                    isRunning = true,
                    isHandsFreePilotActive = keepHandsFreeBanner,
                    targetAppLabel = activeAppLabel,
                    goal = goal,
                    currentStep = step,
                    maxSteps = MAX_AGENT_STEPS,
                    statusMessage = status,
                    stepHistory = history.toList()
                )
            )
        }

        return try {
            var lastActionSignature = ""
            var repeatedSignatureCount = 0

            for (step in 1..MAX_AGENT_STEPS) {
                if (cancelRequested.get()) {
                    val stopped = InAppAgentUiState(
                        isRunning = false,
                        isHandsFreePilotActive = false,
                        targetAppLabel = activeAppLabel,
                        goal = goal,
                        currentStep = step,
                        stepHistory = history + "ব্যবহারকারীর নির্দেশে থামানো হয়েছে।",
                        completedSummary = "স্যার, আপনার নির্দেশে $activeAppLabel-এর অটোমেশন থামিয়ে দেওয়া হয়েছে।"
                    )
                    onProgress(stopped)
                    return stopped
                }

                JarvisAccessibilityBridge.showAgentStopBanner(
                    statusText = "JARVIS • ধাপ $step/$MAX_AGENT_STEPS: স্ক্রিন দেখা হচ্ছে...",
                    onStop = stopHandler,
                    onVoiceTap = onVoiceTap
                )
                emitProgress(step, "ধাপ $step/$MAX_AGENT_STEPS: $activeAppLabel-এর স্ক্রিন বিশ্লেষণ চলছে...")

                val snapshot = JarvisAccessibilityBridge.captureInteractiveScreenElements()
                if (snapshot.blockedBySafetyShield) {
                    val shieldState = InAppAgentUiState(
                        isRunning = false,
                        isHandsFreePilotActive = keepHandsFreeBanner,
                        targetAppLabel = activeAppLabel,
                        goal = goal,
                        currentStep = step,
                        stepHistory = history + "সেফটি শিল্ড: সংবেদনশীল স্ক্রিনে থামানো হয়েছে।",
                        errorMessage = "সেফটি শিল্ড সুরক্ষা: ব্যাংকিং, পেমেন্ট বা পাসওয়ার্ড স্ক্রিন শনাক্ত হওয়ায় জার্ভিস নিরাপদে থেমে গেছে।"
                    )
                    onProgress(shieldState)
                    return shieldState
                }

                if (!snapshot.success || snapshot.elements.isEmpty()) {
                    delay(450L)
                    continue
                }

                val decision = decideNextAction(
                    appLabel = activeAppLabel,
                    goal = goal,
                    snapshot = snapshot,
                    stepHistory = history,
                    stepIndex = step,
                    settings = settings,
                    explicitGeminiKey = explicitGeminiKey
                ) ?: run {
                    val failAi = InAppAgentUiState(
                        isRunning = false,
                        isHandsFreePilotActive = keepHandsFreeBanner,
                        targetAppLabel = activeAppLabel,
                        goal = goal,
                        currentStep = step,
                        stepHistory = history.toList(),
                        errorMessage = "স্যার, পরবর্তী ধাপ নির্ধারণ করা যায়নি। ইন্টারনেট বা API Key চেক করে আবার চেষ্টা করুন।"
                    )
                    onProgress(failAi)
                    return failAi
                }

                if (cancelRequested.get()) break

                val sig = "${decision.action}:${decision.elementId}:${decision.text}"
                val repeatableGesture = decision.action in setOf("SCROLL_DOWN", "SCROLL_UP", "SWIPE_LEFT", "SWIPE_RIGHT", "DONE")
                if (sig == lastActionSignature && !repeatableGesture) {
                    repeatedSignatureCount++
                    if (repeatedSignatureCount >= 2) {
                        val doneLoop = InAppAgentUiState(
                            isRunning = false,
                            isHandsFreePilotActive = keepHandsFreeBanner,
                            targetAppLabel = activeAppLabel,
                            goal = goal,
                            currentStep = step,
                            stepHistory = history + "কাজটি এই ধাপে সম্পন্ন হয়েছে।",
                            completedSummary = decision.summaryBn.ifBlank {
                                "স্যার, $activeAppLabel-এ আপনার কাজটি যতটুকু সম্ভব এগিয়ে দেওয়া হয়েছে।"
                            }
                        )
                        onProgress(doneLoop)
                        return doneLoop
                    }
                } else {
                    lastActionSignature = sig
                    repeatedSignatureCount = 0
                }

                when (decision.action.uppercase(Locale.ROOT)) {
                    "DONE" -> {
                        val msg = decision.summaryBn.ifBlank {
                            "স্যার, $activeAppLabel-এ আপনার কাজটি সম্পন্ন হয়েছে।"
                        }
                        history.add("সম্পন্ন: $msg")
                        val done = InAppAgentUiState(
                            isRunning = false,
                            isHandsFreePilotActive = keepHandsFreeBanner,
                            targetAppLabel = activeAppLabel,
                            goal = goal,
                            currentStep = step,
                            stepHistory = history.toList(),
                            completedSummary = msg
                        )
                        onProgress(done)
                        return done
                    }

                    "STOP_FOR_USER" -> {
                        val reason = decision.summaryBn.ifBlank {
                            "স্যার, এই ধাপটি আপনার নিজের যাচাই করে নেওয়া নিরাপদ হবে।"
                        }
                        history.add("নিরাপদে থামানো হয়েছে: $reason")
                        val paused = InAppAgentUiState(
                            isRunning = false,
                            isHandsFreePilotActive = keepHandsFreeBanner,
                            targetAppLabel = activeAppLabel,
                            goal = goal,
                            currentStep = step,
                            stepHistory = history.toList(),
                            completedSummary = reason
                        )
                        onProgress(paused)
                        return paused
                    }

                    "TAP_ELEMENT" -> {
                        val target = snapshot.elements.firstOrNull { it.id == decision.elementId }
                        if (target == null) {
                            history.add("ধাপ $step: বাটন পাওয়া যায়নি, স্ক্রিন আবার দেখা হচ্ছে")
                            delay(900L)
                            continue
                        }
                        if (isSensitiveElement(target.label)) {
                            val stopMsg = "নিরাপত্তা বিরতি: '${target.label}' একটি গুরুত্বপূর্ণ/আর্থিক বাটন হওয়ায় জার্ভিস এটি নিজে চাপেনি। আপনি চাইলে নিজে ট্যাপ করুন স্যার।"
                            history.add(stopMsg)
                            val guarded = InAppAgentUiState(
                                isRunning = false,
                                isHandsFreePilotActive = keepHandsFreeBanner,
                                targetAppLabel = activeAppLabel,
                                goal = goal,
                                currentStep = step,
                                stepHistory = history.toList(),
                                completedSummary = stopMsg
                            )
                            onProgress(guarded)
                            return guarded
                        }
                        val note = decision.thoughtBn.ifBlank { "'${target.label}' ট্যাপ করা হচ্ছে" }
                        history.add("ধাপ $step: $note")
                        emitProgress(step, note)
                        JarvisAccessibilityBridge.showAgentStopBanner(
                            statusText = "JARVIS • ধাপ $step: $note",
                            onStop = stopHandler,
                            onVoiceTap = onVoiceTap
                        )
                        JarvisAccessibilityBridge.tapAtCoordinate(target.centerX, target.centerY)
                        delay(480L)
                    }

                    "TYPE_TEXT" -> {
                        val target = snapshot.elements.firstOrNull { it.id == decision.elementId }
                            ?: snapshot.elements.firstOrNull { it.editable }
                        val textToType = decision.text.trim()
                        if (target == null || textToType.isBlank()) {
                            history.add("ধাপ $step: টাইপ করার ঘর পাওয়া যায়নি")
                            delay(420L)
                            continue
                        }
                        val note = decision.thoughtBn.ifBlank { "'$textToType' লিখে সার্চ করা হচ্ছে" }
                        history.add("ধাপ $step: $note")
                        emitProgress(step, note)
                        JarvisAccessibilityBridge.showAgentStopBanner(
                            statusText = "JARVIS • ধাপ $step: $note",
                            onStop = stopHandler,
                            onVoiceTap = onVoiceTap
                        )
                        JarvisAccessibilityBridge.focusAndTypeAtElement(
                            x = target.centerX,
                            y = target.centerY,
                            text = textToType,
                            submitSearch = decision.pressEnter
                        )
                        delay(550L)
                    }

                    "SCROLL_DOWN" -> {
                        val note = decision.thoughtBn.ifBlank { "নিচে স্ক্রল করা হচ্ছে" }
                        history.add("ধাপ $step: $note")
                        emitProgress(step, note)
                        JarvisAccessibilityBridge.performGesture(SafeGestureDirection.SCROLL_DOWN)
                        delay(340L)
                    }

                    "SCROLL_UP" -> {
                        val note = decision.thoughtBn.ifBlank { "উপরে স্ক্রল করা হচ্ছে" }
                        history.add("ধাপ $step: $note")
                        emitProgress(step, note)
                        JarvisAccessibilityBridge.performGesture(SafeGestureDirection.SCROLL_UP)
                        delay(340L)
                    }

                    "SWIPE_LEFT" -> {
                        val note = decision.thoughtBn.ifBlank { "বাম দিকে সরানো হচ্ছে" }
                        history.add("ধাপ $step: $note")
                        emitProgress(step, note)
                        JarvisAccessibilityBridge.performGesture(SafeGestureDirection.SWIPE_LEFT)
                        delay(340L)
                    }

                    "SWIPE_RIGHT" -> {
                        val note = decision.thoughtBn.ifBlank { "ডান দিকে সরানো হচ্ছে" }
                        history.add("ধাপ $step: $note")
                        emitProgress(step, note)
                        JarvisAccessibilityBridge.performGesture(SafeGestureDirection.SWIPE_RIGHT)
                        delay(340L)
                    }

                    "BACK" -> {
                        val note = decision.thoughtBn.ifBlank { "আগের স্ক্রিনে ফিরে যাওয়া হচ্ছে" }
                        history.add("ধাপ $step: $note")
                        emitProgress(step, note)
                        JarvisAccessibilityBridge.performGlobalAction(SafeGlobalAction.BACK)
                        delay(380L)
                    }

                    "HOME" -> {
                        val note = decision.thoughtBn.ifBlank { "হোম স্ক্রিনে যাওয়া হচ্ছে" }
                        history.add("ধাপ $step: $note")
                        emitProgress(step, note)
                        JarvisAccessibilityBridge.performGlobalAction(SafeGlobalAction.HOME)
                        delay(380L)
                    }

                    "RECENTS" -> {
                        val note = decision.thoughtBn.ifBlank { "রিসেন্ট অ্যাপ তালিকা খোলা হচ্ছে" }
                        history.add("ধাপ $step: $note")
                        emitProgress(step, note)
                        JarvisAccessibilityBridge.performGlobalAction(SafeGlobalAction.RECENTS)
                        delay(380L)
                    }

                    "NOTIFICATIONS" -> {
                        val note = decision.thoughtBn.ifBlank { "নোটিফিকেশন প্যানেল নামানো হচ্ছে" }
                        history.add("ধাপ $step: $note")
                        emitProgress(step, note)
                        JarvisAccessibilityBridge.performGlobalAction(SafeGlobalAction.NOTIFICATIONS)
                        delay(380L)
                    }

                    "OPEN_APP" -> {
                        val nextAppQuery = decision.text.trim()
                        val installed = deviceActions.listLaunchableApps()
                        val nextApp = findBestMatchingApp(installed, nextAppQuery.lowercase(Locale.ROOT))
                        if (nextApp != null) {
                            val check = AccessibilitySafetyShield.evaluatePackage(
                                packageName = nextApp.packageName,
                                className = null,
                                userExcludedPackages = JarvisAccessibilityBridge.userExcludedPackages.value
                            )
                            if (check.isBlocked) {
                                val blocked = InAppAgentUiState(
                                    isRunning = false,
                                    isHandsFreePilotActive = keepHandsFreeBanner,
                                    targetAppLabel = nextApp.label,
                                    goal = goal,
                                    currentStep = step,
                                    stepHistory = history + "সেফটি শিল্ড: ${nextApp.label} ব্লক করা হয়েছে।",
                                    errorMessage = "সেফটি শিল্ড সুরক্ষা: '${nextApp.label}' সুরক্ষিত অ্যাপ হওয়ায় খোলা হয়নি।"
                                )
                                onProgress(blocked)
                                return blocked
                            }
                            activeAppLabel = nextApp.label
                            val note = decision.thoughtBn.ifBlank { "${nextApp.label} খোলা হচ্ছে" }
                            history.add("ধাপ $step: $note")
                            emitProgress(step, note)
                            deviceActions.openAppByQuery(nextApp.label)
                            delay(1_800L)
                        } else {
                            delay(800L)
                        }
                    }

                    "SYSTEM_SETTING" -> {
                        val targetSetting = decision.text.trim().lowercase(Locale.ROOT)
                        val note = decision.thoughtBn.ifBlank { "সিস্টেম সেটিং ($targetSetting) চালু করা হচ্ছে" }
                        history.add("ধাপ $step: $note")
                        emitProgress(step, note)
                        when (targetSetting) {
                            "flashlight_on" -> deviceActions.setFlashlight(true)
                            "flashlight_off" -> deviceActions.setFlashlight(false)
                            "volume_up" -> deviceActions.setMediaVolumePercent(85)
                            "volume_down" -> deviceActions.setMediaVolumePercent(25)
                            else -> deviceActions.openSystemSettings(targetSetting.ifBlank { "settings" })
                        }
                        delay(1_300L)
                    }

                    else -> {
                        delay(900L)
                    }
                }
            }

            val finished = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = activeAppLabel,
                goal = goal,
                currentStep = MAX_AGENT_STEPS,
                stepHistory = history.toList(),
                completedSummary = "স্যার, $activeAppLabel-এ আপনার নির্দেশিত ধাপগুলো সম্পন্ন করা হয়েছে।"
            )
            onProgress(finished)
            finished
        } catch (e: CancellationException) {
            val cancelled = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = false,
                targetAppLabel = activeAppLabel,
                goal = goal,
                stepHistory = history + "কাজটি বাতিল করা হয়েছে।",
                completedSummary = "স্যার, অটোমেশন থামিয়ে দেওয়া হয়েছে।"
            )
            onProgress(cancelled)
            throw e
        } catch (t: Throwable) {
            Log.e(AGENT_TAG, "InAppTaskAgent failed safely", t)
            val err = InAppAgentUiState(
                isRunning = false,
                isHandsFreePilotActive = keepHandsFreeBanner,
                targetAppLabel = activeAppLabel,
                goal = goal,
                stepHistory = history.toList(),
                errorMessage = "স্যার, কাজটি করার সময় সাময়িক সমস্যা হয়েছে (${t.localizedMessage ?: "আবার চেষ্টা করুন"})।"
            )
            onProgress(err)
            err
        } finally {
            if (keepHandsFreeBanner && !cancelRequested.get()) {
                JarvisAccessibilityBridge.showAgentStopBanner(
                    statusText = "JARVIS PILOT • প্রস্তুত — পরবর্তী কাজ বলুন",
                    onStop = stopHandler,
                    onVoiceTap = onVoiceTap
                )
            } else {
                JarvisAccessibilityBridge.dismissAgentStopBanner()
            }
        }
    }

    private suspend fun buildLiveScreenGuidelineBn(
        appLabel: String,
        appPurposeBn: String,
        snapshot: InteractiveScreenSnapshot,
        settings: AssistantSettings,
        explicitGeminiKey: String
    ): String {
        val visibleItems = snapshot.elements
            .filter { it.label.length >= 2 }
            .take(28)
            .map { el ->
                val stateTag = if (el.checkedState.isNotBlank()) " (${el.checkedState})" else ""
                "${el.role}: ${el.label}$stateTag"
            }

        val fallbackQuick = buildString {
            append("স্যার, $appLabel প্রস্তুত। ")
            if (appPurposeBn.isNotBlank()) {
                append("$appPurposeBn ")
            }
            if (visibleItems.isNotEmpty()) {
                val topLabels = snapshot.elements.map { it.label }.distinct().take(6).joinToString(", ")
                append("এখন স্ক্রিনে $topLabels সহ ${snapshot.elements.size}টি অপশন দেখা যাচ্ছে। ")
            }
            append("এখন এর ভিতরে কী করতে চান বলুন, আমি করে দিচ্ছি।")
        }

        if (visibleItems.isEmpty()) return fallbackQuick

        val systemPrompt = """
            You are Mark-LVII (JARVIS) speaking naturally in clear Bengali (বাংলা).
            The user just opened "$appLabel" hands-free and wants a quick spoken guideline of what is on this screen and what they can ask you to do next.
            App Purpose: $appPurposeBn
            Write 2 to 3 short, friendly spoken Bengali sentences summarizing the main buttons/tabs/search/toggles visible right now, and end by asking what they want you to do inside this app.
            Keep it under 60 words, plain Bengali text only (no bullets, no markdown).
        """.trimIndent()
        val userPrompt = "Live visible UI options in $appLabel:\n${visibleItems.joinToString("\n")}"

        var aiReply: String? = null
        val groqKeys = settings.groqApiKeys.trim()
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            aiReply = runCatching {
                withTimeout(7_000L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        userPrompt = userPrompt,
                        temperature = 0.25f
                    )
                }
            }.getOrNull()
        }

        val geminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(
            explicitGeminiKey.ifBlank { settings.geminiApiKey.trim() }
        )
        if (aiReply.isNullOrBlank() && geminiKey.isNotBlank()) {
            aiReply = runCatching {
                withTimeout(9_000L) {
                    geminiRestClient.generateContent(
                        apiKey = geminiKey,
                        model = "gemini-2.5-flash",
                        prompt = "$systemPrompt\n\n$userPrompt",
                        temperature = 0.25f,
                        skipDebounce = true,
                        fastChatMode = true
                    ).text
                }
            }.getOrNull()
        }

        return aiReply?.trim()?.takeIf { it.length >= 12 } ?: fallbackQuick
    }

    private suspend fun decideNextAction(
        appLabel: String,
        goal: String,
        snapshot: InteractiveScreenSnapshot,
        stepHistory: List<String>,
        stepIndex: Int,
        settings: AssistantSettings,
        explicitGeminiKey: String
    ): AgentStepDecision? {
        val elementsText = snapshot.elements.take(50).joinToString("\n") { el ->
            val flags = buildList {
                if (el.editable) add("EDITABLE")
                if (el.clickable) add("CLICKABLE")
                if (el.checkedState.isNotBlank()) add(el.checkedState)
                if (el.scrollable) add("SCROLLABLE")
            }.joinToString(",")
            "[${el.id}] (${el.role}${if (flags.isNotBlank()) " $flags" else ""}) \"${el.label.take(80)}\""
        }

        val systemPrompt = """
            You are Mark-LVII (JARVIS) Safe Hands-Free Android Full-Phone Agent.
            The user wants you to accomplish a task hands-free inside "$appLabel" (or system controls).
            Goal: "$goal"
            Current foreground package: ${snapshot.packageName}
            Step: $stepIndex of $MAX_AGENT_STEPS
            Previous steps: ${stepHistory.takeLast(5).joinToString(" -> ")}

            Choose EXACTLY ONE next action from the visible UI elements below and return ONLY valid JSON:
            {
              "action": "TAP_ELEMENT" | "TYPE_TEXT" | "SCROLL_DOWN" | "SCROLL_UP" | "SWIPE_LEFT" | "SWIPE_RIGHT" | "BACK" | "HOME" | "RECENTS" | "NOTIFICATIONS" | "OPEN_APP" | "SYSTEM_SETTING" | "DONE" | "STOP_FOR_USER",
              "element_id": 0,
              "text": "text for TYPE_TEXT, app name for OPEN_APP, or setting key (wifi/bluetooth/display/sound/battery/flashlight_on/flashlight_off/volume_up/volume_down/settings) for SYSTEM_SETTING",
              "press_enter": true,
              "thought_bn": "Short 4-8 word Bengali status of this step",
              "summary_bn": "Clear 1-sentence Bengali completion or pause message when action is DONE or STOP_FOR_USER"
            }

            STRICT SAFETY RULES:
            - NEVER choose TAP_ELEMENT on payment, purchase, money transfer, UPI, delete, uninstall, factory reset, or password controls -> return STOP_FOR_USER instead.
            - If the goal is already achieved on screen (e.g., search results are open, video is playing, switch is already in desired ON/OFF state, target page is open), return DONE immediately!
            - To search: first TAP_ELEMENT on a search icon/bar if no EDITABLE search field is visible yet; if an EDITABLE field is visible, use TYPE_TEXT with press_enter=true.
            - Check Switch ON/OFF flags carefully before toggling so you do not undo an already-matching switch.
            - Return ONLY valid JSON with no markdown fences.
        """.trimIndent()

        val userPrompt = "Visible UI elements:\n$elementsText"

        var rawJson: String? = null
        val groqKeys = settings.groqApiKeys.trim()
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            rawJson = runCatching {
                withTimeout(5_500L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        userPrompt = userPrompt,
                        temperature = 0.15f
                    )
                }
            }.getOrNull()
        }

        val geminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(
            explicitGeminiKey.ifBlank { settings.geminiApiKey.trim() }
        )
        if (rawJson.isNullOrBlank() && geminiKey.isNotBlank()) {
            for (model in listOf("gemini-2.5-flash", "gemini-2.0-flash")) {
                rawJson = runCatching {
                    withTimeout(12_000L) {
                        geminiRestClient.generateContent(
                            apiKey = geminiKey,
                            model = model,
                            prompt = "$systemPrompt\n\n$userPrompt",
                            responseMimeType = "application/json",
                            temperature = 0.15f,
                            skipDebounce = true,
                            fastChatMode = true
                        ).text
                    }
                }.getOrNull()
                if (!rawJson.isNullOrBlank()) break
            }
        }

        if (rawJson.isNullOrBlank()) return null
        return parseDecisionJson(rawJson)
    }

    private fun parseDecisionJson(raw: String): AgentStepDecision? {
        return try {
            val cleaned = raw.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val obj = JSONObject(cleaned.substring(start, end + 1))
            val action = obj.optString("action", "").trim()
            if (action.isBlank()) return null
            AgentStepDecision(
                action = action,
                elementId = obj.optInt("element_id", -1),
                text = obj.optString("text", ""),
                pressEnter = obj.optBoolean("press_enter", true),
                thoughtBn = obj.optString("thought_bn", "").trim(),
                summaryBn = obj.optString("summary_bn", "").trim()
            )
        } catch (t: Throwable) {
            Log.w(AGENT_TAG, "Failed to parse step decision JSON: ${t.message}")
            null
        }
    }

    private fun isSensitiveElement(label: String): Boolean {
        val lower = label.lowercase(Locale.ROOT)
        return SENSITIVE_ELEMENT_KEYWORDS.any { lower.contains(it) }
    }

    private fun findBestMatchingApp(
        installed: List<InstalledAppItem>,
        queryLower: String
    ): InstalledAppItem? {
        if (queryLower.isBlank()) return null
        val bnAliasMap = mapOf(
            "ইউটিউব" to "youtube",
            "ক্রোম" to "chrome",
            "হোয়াটসঅ্যাপ" to "whatsapp",
            "হোয়াটসঅ্যাপ" to "whatsapp",
            "ফেসবুক" to "facebook",
            "ইনস্টাগ্রাম" to "instagram",
            "টেলিগ্রাম" to "telegram",
            "মেসেঞ্জার" to "messenger",
            "জিমেইল" to "gmail",
            "ম্যাপ" to "maps",
            "ম্যাপস" to "maps",
            "সেটিংস" to "settings",
            "সেটিং" to "settings",
            "প্লে স্টোর" to "play store",
            "গ্যালারি" to "gallery",
            "ফটোস" to "photos",
            "ক্যামেরা" to "camera",
            "ফ্লিপকার্ট" to "flipkart",
            "অ্যামাজন" to "amazon",
            "মিশো" to "meesho",
            "ক্যানভা" to "canva",
            "স্পটিফাই" to "spotify",
            "ক্যালকুলেটর" to "calculator",
            "ক্যালেন্ডার" to "calendar",
            "কন্টাক্টস" to "contacts",
            "ফাইল" to "files",
            "ট্রুকলার" to "truecaller",
            "জোমাটো" to "zomato",
            "সুইগি" to "swiggy",
            "ফোন" to "phone",
            "ডায়ালার" to "phone",
            "ডায়ালার" to "phone",
            "ঘড়ি" to "clock",
            "ঘড়ি" to "clock",
            "অ্যালার্ম" to "clock",
            "মেসেজ" to "messages",
            "নোট" to "notes"
        )
        val mapped = bnAliasMap.entries.firstOrNull { queryLower.contains(it.key) }?.value ?: queryLower
        return installed.firstOrNull { it.label.lowercase(Locale.ROOT) == mapped }
            ?: installed.firstOrNull { it.label.lowercase(Locale.ROOT) == queryLower }
            ?: installed.firstOrNull {
                it.label.lowercase(Locale.ROOT).contains(mapped) ||
                    it.packageName.lowercase(Locale.ROOT).contains(mapped.replace(" ", ""))
            }
            ?: installed.firstOrNull {
                it.label.lowercase(Locale.ROOT).contains(queryLower) ||
                    it.packageName.lowercase(Locale.ROOT).contains(queryLower)
            }
    }
}
