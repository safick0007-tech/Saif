package com.example.core.accessibility

import android.accessibilityservice.AccessibilityService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.provider.Settings
import android.text.TextUtils
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import java.lang.ref.WeakReference
import java.util.Locale

enum class SafeGlobalAction(val label: String) {
    BACK("Back"),
    HOME("Home"),
    RECENTS("Recents"),
    NOTIFICATIONS("Notifications"),
    SCREENSHOT("Screenshot"),
    QUICK_SETTINGS("Quick Settings"),
    LOCK_SCREEN("Lock Screen")
}

enum class SafeGestureDirection(val label: String) {
    SCROLL_DOWN("Scroll Down"),
    SCROLL_UP("Scroll Up"),
    SWIPE_LEFT("Swipe Left"),
    SWIPE_RIGHT("Swipe Right")
}

data class AccessibilityActionResult(
    val success: Boolean,
    val message: String,
    val needsConfirmation: Boolean = false,
    val matchedLabel: String = ""
)

data class HomeScreenScanResult(
    val success: Boolean,
    val appLabels: List<String> = emptyList(),
    val launcherPackage: String = "",
    val errorMessage: String = ""
)

data class ScreenTextCaptureResult(
    val success: Boolean,
    val packageName: String = "",
    val extractedText: String = "",
    val blockedBySafetyShield: Boolean = false,
    val errorMessage: String = ""
)

data class ExternalScreenSnapshot(
    val packageName: String,
    val extractedText: String,
    val capturedAtMs: Long
)

/**
 * Cleans and filters launcher UI labels so only real visible app icon names remain,
 * stripping status bar telemetry, widgets, search bars, clocks, and accessibility hints.
 */
object HomeScreenLabelFilter {

    private val NOISE_CONTAINER_HINTS = setOf(
        "appwidget",
        "widget",
        "search_container",
        "search_box",
        "qsb",
        "smartspace",
        "clock",
        "weather",
        "status_bar",
        "navigation_bar",
        "page_indicator",
        "dots_page_indicator"
    )

    private val EXACT_NOISE_LABELS = setOf(
        "home",
        "back",
        "recents",
        "overview",
        "recent apps",
        "search",
        "google search",
        "voice search",
        "google lens",
        "lens",
        "ai mode",
        "apps list",
        "all apps",
        "app drawer",
        "workspace",
        "hotseat",
        "dock",
        "widgets",
        "wallpaper",
        "home settings",
        "clear all",
        "dismiss",
        "notifications",
        "quick settings",
        "status bar",
        "navigation bar",
        "folder",
        "empty"
    )

    private val NOISE_SUBSTRINGS = listOf(
        "page ",
        " of ",
        "battery",
        "charging",
        "wi-fi",
        "wifi",
        "mobile data",
        "signal",
        "bluetooth",
        "airplane mode",
        "double tap",
        "swipe up",
        "search apps",
        "type to search",
        "say \"hey google\"",
        "at a glance"
    )

    private val TIME_OR_METRIC_REGEX = Regex(
        "^(\\d{1,2}:\\d{2}(\\s?[ap]m)?|\\d{1,3}%|-?\\d{1,2}°[cf]?|\\d+)$",
        RegexOption.IGNORE_CASE
    )

    private val DATE_WIDGET_REGEX = Regex(
        "^(mon|tue|wed|thu|fri|sat|sun|jan|feb|mar|apr|may|jun|jul|aug|sep|oct|nov|dec)[a-z.,\\s\\d-]+$",
        RegexOption.IGNORE_CASE
    )

    fun isNoiseContainer(classNameLower: String, viewIdLower: String): Boolean {
        if (classNameLower.contains("appwidgethostview") || classNameLower.contains("searchview")) {
            return true
        }
        return NOISE_CONTAINER_HINTS.any { hint -> viewIdLower.contains(hint) }
    }

    fun cleanAndValidate(raw: String?): String? {
        if (raw.isNullOrBlank()) return null

        // Strip common Android launcher notification/folder/shortcut suffixes
        val cleaned = raw
            .substringBefore('\n')
            .replace(Regex(",\\s*\\d+\\s+notifications?.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex(",\\s*(has\\s+)?new\\s+notifications?.*$", RegexOption.IGNORE_CASE), "")
            .replace(Regex(",\\s*(folder|shortcut|app|double tap.*)$", RegexOption.IGNORE_CASE), "")
            .replace(Regex("^Folder:\\s*", RegexOption.IGNORE_CASE), "")
            .trim(' ', '.', ',', ':', ';', '-', '•')

        if (cleaned.length < 2 || cleaned.length > 32) return null

        val lower = cleaned.lowercase(Locale.ROOT)
        if (lower in EXACT_NOISE_LABELS) return null
        if (NOISE_SUBSTRINGS.any { lower.contains(it) }) return null
        if (TIME_OR_METRIC_REGEX.matches(cleaned)) return null
        if (DATE_WIDGET_REGEX.matches(cleaned) && cleaned.any { it.isDigit() }) return null

        return cleaned
    }
}

data class AccessibilityShieldUiState(
    val isServiceConnected: Boolean = false,
    val isServiceEnabledInSystem: Boolean = false,
    val currentForegroundPackage: String = "",
    val safetyShieldActive: Boolean = false,
    val safetyShieldReason: String = "",
    val lastActionStatus: String = "Standby"
) {
    val isOperational: Boolean
        get() = isServiceConnected || isServiceEnabledInSystem
}

object JarvisAccessibilityBridge {

    @Volatile
    private var serviceRef: WeakReference<JarvisAccessibilityService>? = null

    private val _state = MutableStateFlow(AccessibilityShieldUiState())
    val state: StateFlow<AccessibilityShieldUiState> = _state.asStateFlow()

    private val _userExcludedPackages = MutableStateFlow<Set<String>>(emptySet())
    val userExcludedPackages: StateFlow<Set<String>> = _userExcludedPackages.asStateFlow()

    // One-time WhatsApp auto-send gate (10-second timeout, strictly consumed once)
    private val whatsAppLock = Any()

    @Volatile
    private var pendingWhatsAppAutoSend: Boolean = false

    @Volatile
    private var pendingWhatsAppExpiresAtMs: Long = 0L

    @Volatile
    private var pendingWhatsAppTargetName: String = ""

    fun armPendingWhatsAppAutoSend(contactName: String, timeoutMs: Long = 10_000L) {
        synchronized(whatsAppLock) {
            pendingWhatsAppAutoSend = true
            pendingWhatsAppExpiresAtMs = System.currentTimeMillis() + timeoutMs
            pendingWhatsAppTargetName = contactName.ifBlank { "contact" }
        }
        recordStatus("Armed 10s WhatsApp auto-send for $contactName")
    }

    fun isPendingWhatsAppAutoSendActive(): Boolean {
        synchronized(whatsAppLock) {
            if (!pendingWhatsAppAutoSend) return false
            if (System.currentTimeMillis() > pendingWhatsAppExpiresAtMs) {
                pendingWhatsAppAutoSend = false
                pendingWhatsAppExpiresAtMs = 0L
                pendingWhatsAppTargetName = ""
                return false
            }
            return true
        }
    }

    /**
     * Atomically consumes the one-time WhatsApp auto-send flag so ACTION_CLICK can execute
     * at most ONCE and never triggers accidentally on later WhatsApp chats.
     */
    fun consumePendingWhatsAppAutoSend(): String? {
        synchronized(whatsAppLock) {
            if (!pendingWhatsAppAutoSend) return null
            val expired = System.currentTimeMillis() > pendingWhatsAppExpiresAtMs
            val target = pendingWhatsAppTargetName
            pendingWhatsAppAutoSend = false
            pendingWhatsAppExpiresAtMs = 0L
            pendingWhatsAppTargetName = ""
            return if (expired) null else target
        }
    }

    fun clearPendingWhatsAppAutoSend(reason: String = "") {
        val wasArmed: Boolean
        synchronized(whatsAppLock) {
            wasArmed = pendingWhatsAppAutoSend
            pendingWhatsAppAutoSend = false
            pendingWhatsAppExpiresAtMs = 0L
            pendingWhatsAppTargetName = ""
        }
        if (wasArmed && reason.isNotBlank()) {
            recordStatus(reason)
        }
    }

    // One-time YouTube Auto-Play gate (8-second timeout, strictly consumed once)
    private val youTubeLock = Any()

    @Volatile
    private var pendingYouTubeAutoPlay: Boolean = false

    @Volatile
    private var pendingYouTubeExpiresAtMs: Long = 0L

    @Volatile
    private var pendingYouTubeQuery: String = ""

    fun armPendingYouTubeAutoPlay(query: String, timeoutMs: Long = 8_000L) {
        synchronized(youTubeLock) {
            pendingYouTubeAutoPlay = true
            pendingYouTubeExpiresAtMs = System.currentTimeMillis() + timeoutMs
            pendingYouTubeQuery = query.trim()
        }
        recordStatus("Armed 8s YouTube auto-play for '$query'")
    }

    fun isPendingYouTubeAutoPlayActive(): Boolean {
        synchronized(youTubeLock) {
            if (!pendingYouTubeAutoPlay) return false
            if (System.currentTimeMillis() > pendingYouTubeExpiresAtMs) {
                pendingYouTubeAutoPlay = false
                pendingYouTubeExpiresAtMs = 0L
                pendingYouTubeQuery = ""
                return false
            }
            return true
        }
    }

    /**
     * Atomically consumes the one-time YouTube auto-play flag so ACTION_CLICK executes
     * strictly ONCE on the first playable search result.
     */
    fun consumePendingYouTubeAutoPlay(): String? {
        synchronized(youTubeLock) {
            if (!pendingYouTubeAutoPlay) return null
            val expired = System.currentTimeMillis() > pendingYouTubeExpiresAtMs
            val q = pendingYouTubeQuery
            pendingYouTubeAutoPlay = false
            pendingYouTubeExpiresAtMs = 0L
            pendingYouTubeQuery = ""
            return if (expired) null else q
        }
    }

    fun clearPendingYouTubeAutoPlay(reason: String = "") {
        val wasArmed: Boolean
        synchronized(youTubeLock) {
            wasArmed = pendingYouTubeAutoPlay
            pendingYouTubeAutoPlay = false
            pendingYouTubeExpiresAtMs = 0L
            pendingYouTubeQuery = ""
        }
        if (wasArmed && reason.isNotBlank()) {
            recordStatus(reason)
        }
    }

    // One-time Multi-Platform Scheduled Photo Auto-Send gate (15s timeout per platform, strictly consumed once)
    data class PendingScheduledAutoSendState(
        val targetPackage: String,
        val recipientName: String,
        val expiresAtMs: Long,
        val recipientClicked: Boolean = false
    )

    private val scheduledSendLock = Any()

    @Volatile
    private var pendingScheduledAutoSend: PendingScheduledAutoSendState? = null

    @Volatile
    private var lastScheduledAutoSendSucceeded: Boolean = false

    fun armPendingScheduledAutoSend(
        targetPackage: String,
        recipientName: String,
        timeoutMs: Long = 15_000L
    ) {
        synchronized(scheduledSendLock) {
            lastScheduledAutoSendSucceeded = false
            pendingScheduledAutoSend = PendingScheduledAutoSendState(
                targetPackage = targetPackage.lowercase(Locale.ROOT),
                recipientName = recipientName.trim(),
                expiresAtMs = System.currentTimeMillis() + timeoutMs,
                recipientClicked = false
            )
        }
        recordStatus("Armed scheduled photo auto-send for $targetPackage")
    }

    fun getActivePendingScheduledAutoSend(currentPackage: String): PendingScheduledAutoSendState? {
        synchronized(scheduledSendLock) {
            val state = pendingScheduledAutoSend ?: return null
            if (System.currentTimeMillis() > state.expiresAtMs) {
                pendingScheduledAutoSend = null
                return null
            }
            val currentLower = currentPackage.lowercase(Locale.ROOT)
            val matches = currentLower == state.targetPackage ||
                (state.targetPackage == "com.whatsapp" && currentLower == "com.whatsapp.w4b") ||
                (state.targetPackage == "org.telegram.messenger" && currentLower == "org.telegram.messenger.web")
            return if (matches) state else null
        }
    }

    fun markScheduledRecipientClicked(currentPackage: String) {
        synchronized(scheduledSendLock) {
            val state = pendingScheduledAutoSend ?: return
            if (state.targetPackage == currentPackage.lowercase(Locale.ROOT) ||
                (state.targetPackage == "com.whatsapp" && currentPackage.equals("com.whatsapp.w4b", ignoreCase = true))
            ) {
                pendingScheduledAutoSend = state.copy(recipientClicked = true)
            }
        }
    }

    /**
     * Atomically consumes the one-time scheduled photo Send/Post flag so ACTION_CLICK executes
     * strictly ONCE per platform and never triggers accidentally on unrelated screens.
     */
    fun consumeScheduledAutoSendClick(currentPackage: String): PendingScheduledAutoSendState? {
        synchronized(scheduledSendLock) {
            val state = pendingScheduledAutoSend ?: return null
            val expired = System.currentTimeMillis() > state.expiresAtMs
            val currentLower = currentPackage.lowercase(Locale.ROOT)
            val matches = currentLower == state.targetPackage ||
                (state.targetPackage == "com.whatsapp" && currentLower == "com.whatsapp.w4b") ||
                (state.targetPackage == "org.telegram.messenger" && currentLower == "org.telegram.messenger.web")
            if (expired || !matches) {
                if (expired) pendingScheduledAutoSend = null
                return null
            }
            pendingScheduledAutoSend = null
            lastScheduledAutoSendSucceeded = true
            return state
        }
    }

    fun wasLastScheduledAutoSendClicked(): Boolean = lastScheduledAutoSendSucceeded

    fun clearPendingScheduledAutoSend(reason: String = "") {
        val wasArmed: Boolean
        synchronized(scheduledSendLock) {
            wasArmed = pendingScheduledAutoSend != null
            pendingScheduledAutoSend = null
        }
        if (wasArmed && reason.isNotBlank()) {
            recordStatus(reason)
        }
    }

    fun attachService(service: JarvisAccessibilityService) {
        serviceRef = WeakReference(service)
        _state.update {
            it.copy(
                isServiceConnected = true,
                isServiceEnabledInSystem = true,
                lastActionStatus = "Accessibility Engine Connected"
            )
        }
    }

    private val screenSnapshotLock = Any()

    @Volatile
    private var lastExternalScreenSnapshot: ExternalScreenSnapshot? = null

    fun recordExternalScreenSnapshot(packageName: String, extractedText: String) {
        if (packageName.isBlank() || extractedText.isBlank()) return
        synchronized(screenSnapshotLock) {
            lastExternalScreenSnapshot = ExternalScreenSnapshot(
                packageName = packageName,
                extractedText = extractedText.take(6_000),
                capturedAtMs = System.currentTimeMillis()
            )
        }
    }

    fun clearExternalScreenSnapshot() {
        synchronized(screenSnapshotLock) {
            lastExternalScreenSnapshot = null
        }
    }

    fun getRecentExternalScreenSnapshot(maxAgeMs: Long = 180_000L): ExternalScreenSnapshot? {
        synchronized(screenSnapshotLock) {
            val snap = lastExternalScreenSnapshot ?: return null
            return if (System.currentTimeMillis() - snap.capturedAtMs <= maxAgeMs) snap else null
        }
    }

    fun detachService() {
        serviceRef = null
        clearPendingWhatsAppAutoSend()
        clearPendingYouTubeAutoPlay()
        clearPendingScheduledAutoSend()
        clearExternalScreenSnapshot()
        _state.update {
            it.copy(
                isServiceConnected = false,
                safetyShieldActive = false,
                safetyShieldReason = "",
                lastActionStatus = "Accessibility Service Disconnected"
            )
        }
    }

    fun updateUserExcludedPackages(packages: Set<String>) {
        _userExcludedPackages.value = packages
        val currentPkg = _state.value.currentForegroundPackage
        if (currentPkg.isNotBlank()) {
            val check = AccessibilitySafetyShield.evaluatePackage(currentPkg, null, packages)
            _state.update {
                it.copy(
                    safetyShieldActive = check.isBlocked,
                    safetyShieldReason = check.reason
                )
            }
        }
    }

    fun updateForegroundStatus(packageName: String, blocked: Boolean, reason: String) {
        _state.update {
            it.copy(
                currentForegroundPackage = packageName,
                safetyShieldActive = blocked,
                safetyShieldReason = if (blocked) reason else ""
            )
        }
    }

    fun recordStatus(status: String) {
        _state.update { it.copy(lastActionStatus = status) }
    }

    fun refreshSystemEnabledStatus(context: Context): Boolean {
        val enabled = isServiceEnabledInSettings(context)
        _state.update {
            it.copy(
                isServiceEnabledInSystem = enabled,
                isServiceConnected = if (!enabled) false else (serviceRef?.get() != null)
            )
        }
        return enabled
    }

    fun isServiceEnabledInSettings(context: Context): Boolean {
        return try {
            val expected = ComponentName(context, JarvisAccessibilityService::class.java).flattenToString()
            val enabledServices = Settings.Secure.getString(
                context.contentResolver,
                Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES
            ) ?: return false
            val splitter = TextUtils.SimpleStringSplitter(':')
            splitter.setString(enabledServices)
            while (splitter.hasNext()) {
                val component = splitter.next()
                if (component.equals(expected, ignoreCase = true) ||
                    component.endsWith("/.core.accessibility.JarvisAccessibilityService", ignoreCase = true)
                ) {
                    return true
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    fun openAccessibilitySettings(context: Context): Boolean {
        return try {
            val intent = Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(intent)
            true
        } catch (_: Exception) {
            false
        }
    }

    fun performGlobalAction(action: SafeGlobalAction): AccessibilityActionResult {
        val service = serviceRef?.get()
            ?: return AccessibilityActionResult(
                success = false,
                message = "Jarvis Accessibility Service is disabled. Enable it in Control > Accessibility & Safety Shield."
            )
        return service.executeSafeGlobalAction(action)
    }

    fun performGesture(direction: SafeGestureDirection): AccessibilityActionResult {
        val service = serviceRef?.get()
            ?: return AccessibilityActionResult(
                success = false,
                message = "Jarvis Accessibility Service is disabled. Enable it in Control > Accessibility & Safety Shield."
            )
        return service.executeSafeGesture(direction)
    }

    fun clickByText(
        targetText: String,
        confirmedByUser: Boolean = false,
        useOverlayPrompt: Boolean = true
    ): AccessibilityActionResult {
        val service = serviceRef?.get()
            ?: return AccessibilityActionResult(
                success = false,
                message = "Jarvis Accessibility Service is disabled. Enable it in Control > Accessibility & Safety Shield."
            )
        return service.executeClickByText(
            targetText = targetText,
            confirmedByUser = confirmedByUser,
            useOverlayPrompt = useOverlayPrompt
        )
    }

    fun typeText(text: String): AccessibilityActionResult {
        val service = serviceRef?.get()
            ?: return AccessibilityActionResult(
                success = false,
                message = "Jarvis Accessibility Service is disabled. Enable it in Control > Accessibility & Safety Shield."
            )
        return service.executeAssistTyping(text)
    }

    /**
     * Briefly navigates to the Android launcher home screen via `GLOBAL_ACTION_HOME`,
     * waits 600ms for the home screen UI tree to settle, and collects visible clickable app labels.
     */
    suspend fun scanHomeScreenApps(): HomeScreenScanResult {
        val service = serviceRef?.get()
            ?: return HomeScreenScanResult(
                success = false,
                errorMessage = "Jarvis Accessibility Service is disabled."
            )

        val wentHome = withContext(Dispatchers.Main) {
            runCatching { service.performGlobalAction(AccessibilityService.GLOBAL_ACTION_HOME) }
                .getOrDefault(false)
        }
        if (!wentHome) {
            return HomeScreenScanResult(
                success = false,
                errorMessage = "Could not navigate to the Home Screen."
            )
        }

        // Wait 600ms for the launcher home screen window and icons to settle
        delay(600L)

        var result = withContext(Dispatchers.Main) {
            service.readVisibleHomeScreenApps()
        }

        // Brief retry once if launcher transition animation is still finishing
        if (!result.success || result.appLabels.isEmpty()) {
            delay(250L)
            result = withContext(Dispatchers.Main) {
                service.readVisibleHomeScreenApps()
            }
        }

        // Smoothly bring Mark-LVII back to foreground so the chat list card is visible while TTS speaks
        withContext(Dispatchers.Main) {
            runCatching {
                val returnIntent = service.packageManager
                    .getLaunchIntentForPackage(service.packageName)
                    ?.apply {
                        addFlags(
                            Intent.FLAG_ACTIVITY_NEW_TASK or
                                Intent.FLAG_ACTIVITY_REORDER_TO_FRONT or
                                Intent.FLAG_ACTIVITY_SINGLE_TOP
                        )
                    }
                if (returnIntent != null) {
                    service.startActivity(returnIntent)
                }
            }
        }

        return result
    }

    /**
     * Captures visible non-password, non-financial screen text from `JarvisAccessibilityService`.
     * If Mark-LVII itself is currently in the foreground (e.g. user switched back to HUD to ask),
     * falls back cleanly to the most recent safe external-app screen snapshot (<3 minutes old).
     */
    suspend fun captureVisibleScreenText(): ScreenTextCaptureResult {
        val service = serviceRef?.get()
            ?: return ScreenTextCaptureResult(
                success = false,
                errorMessage = "Jarvis Accessibility Service is disabled. Enable it in Control > Accessibility & Safety Shield."
            )

        val liveResult = withContext(Dispatchers.Main) {
            service.captureVisibleScreenText()
        }

        if (liveResult.blockedBySafetyShield) {
            return liveResult
        }

        val isSelfForeground = liveResult.packageName.equals(service.packageName, ignoreCase = true)
        if (isSelfForeground) {
            val recentExternal = getRecentExternalScreenSnapshot()
            if (recentExternal != null && recentExternal.extractedText.isNotBlank()) {
                return ScreenTextCaptureResult(
                    success = true,
                    packageName = recentExternal.packageName,
                    extractedText = recentExternal.extractedText
                )
            }
        }

        if (!liveResult.success || liveResult.extractedText.isBlank()) {
            val recentExternal = getRecentExternalScreenSnapshot()
            if (recentExternal != null && recentExternal.extractedText.isNotBlank()) {
                return ScreenTextCaptureResult(
                    success = true,
                    packageName = recentExternal.packageName,
                    extractedText = recentExternal.extractedText
                )
            }
        }

        return liveResult
    }

    suspend fun captureInteractiveScreenElements(): com.example.core.appagent.InteractiveScreenSnapshot {
        val service = serviceRef?.get()
            ?: return com.example.core.appagent.InteractiveScreenSnapshot(
                success = false,
                errorMessage = "Jarvis Accessibility Service is disabled."
            )
        return withContext(Dispatchers.Main) {
            runCatching { service.captureInteractiveScreenElements() }
                .getOrElse {
                    com.example.core.appagent.InteractiveScreenSnapshot(
                        success = false,
                        errorMessage = it.localizedMessage ?: "Screen capture failed"
                    )
                }
        }
    }

    suspend fun tapAtCoordinate(x: Int, y: Int): AccessibilityActionResult {
        val service = serviceRef?.get()
            ?: return AccessibilityActionResult(false, "Accessibility Service is disabled.")
        return withContext(Dispatchers.Main) {
            runCatching { service.executeTapAtCoordinate(x, y) }
                .getOrElse { AccessibilityActionResult(false, it.localizedMessage ?: "Tap failed") }
        }
    }

    suspend fun longPressAtCoordinate(x: Int, y: Int, holdMs: Long = 620L): AccessibilityActionResult {
        val service = serviceRef?.get()
            ?: return AccessibilityActionResult(false, "Accessibility Service is disabled.")
        return withContext(Dispatchers.Main) {
            runCatching { service.executeLongPressAtCoordinate(x, y, holdMs) }
                .getOrElse { AccessibilityActionResult(false, it.localizedMessage ?: "Long press failed") }
        }
    }

    suspend fun tapElementWithFallback(x: Int, y: Int, label: String = ""): AccessibilityActionResult {
        val service = serviceRef?.get()
            ?: return AccessibilityActionResult(false, "Accessibility Service is disabled.")
        return withContext(Dispatchers.Main) {
            val nodeClicked = runCatching { service.performClickAtNodeNear(x, y) }.getOrDefault(false)
            if (nodeClicked) {
                AccessibilityActionResult(true, "Clicked ${label.ifBlank { "($x,$y)" }}")
            } else {
                runCatching { service.executeTapAtCoordinate(x, y) }
                    .getOrElse { AccessibilityActionResult(false, it.localizedMessage ?: "Tap failed") }
            }
        }
    }

    suspend fun focusAndTypeAtElement(
        x: Int,
        y: Int,
        text: String,
        submitSearch: Boolean = true
    ): AccessibilityActionResult {
        val service = serviceRef?.get()
            ?: return AccessibilityActionResult(false, "Accessibility Service is disabled.")
        val alreadyInsideEditable = withContext(Dispatchers.Main) {
            runCatching { service.hasVisibleEditableNear(x, y) }.getOrDefault(false)
        }
        if (x >= 0 && y >= 0) {
            withContext(Dispatchers.Main) {
                runCatching { service.executeTapAtCoordinate(x, y) }
            }
            if (alreadyInsideEditable) {
                delay(70L)
            } else {
                var foundEditable = false
                for (attempt in 0 until 11) {
                    delay(90L)
                    val ready = withContext(Dispatchers.Main) {
                        runCatching { service.hasVisibleEditableNode() }.getOrDefault(false)
                    }
                    if (ready && attempt >= 1) {
                        foundEditable = true
                        break
                    }
                    // If gesture tap didn't expand a search/comment trigger yet, try native ACTION_CLICK on its node
                    if (attempt == 3) {
                        withContext(Dispatchers.Main) {
                            runCatching { service.performClickAtNodeNear(x, y) }
                        }
                    }
                }
                if (foundEditable) delay(70L)
            }
        }
        val typedRes = withContext(Dispatchers.Main) {
            runCatching { service.executeTypeIntoEditableNear(x, y, text, submitSearch) }
                .getOrElse { AccessibilityActionResult(false, it.localizedMessage ?: "Typing failed") }
        }
        if (typedRes.success && submitSearch) {
            delay(170L)
            withContext(Dispatchers.Main) {
                if (runCatching { service.hasVisibleEditableNode() }.getOrDefault(false)) {
                    runCatching { service.executeSubmitInputAction(text) }
                }
            }
        }
        return typedRes
    }

    suspend fun submitActiveInputFallback(queryHint: String = ""): Boolean {
        val service = serviceRef?.get() ?: return false
        delay(120L)
        return withContext(Dispatchers.Main) {
            runCatching { service.executeSubmitInputAction(queryHint) }.getOrDefault(false)
        }
    }

    suspend fun clearRamRecents(): AccessibilityActionResult {
        val service = serviceRef?.get()
            ?: return AccessibilityActionResult(false, "Jarvis Accessibility Service is disabled.")
        return runCatching { service.executeClearRamRecents() }
            .getOrElse { AccessibilityActionResult(false, it.localizedMessage ?: "RAM clear failed") }
    }

    suspend fun clearAllNotifications(): AccessibilityActionResult {
        val service = serviceRef?.get()
            ?: return AccessibilityActionResult(false, "Jarvis Accessibility Service is disabled.")
        return runCatching { service.executeClearAllNotifications() }
            .getOrElse { AccessibilityActionResult(false, it.localizedMessage ?: "Notification clear failed") }
    }

    fun launchActivityIntent(intent: android.content.Intent): Boolean {
        val service = serviceRef?.get() ?: return false
        return service.launchActivityIntent(intent)
    }

    fun getForegroundPackageName(): String {
        val fromService = runCatching { serviceRef?.get()?.getActiveForegroundPackageName().orEmpty() }.getOrDefault("")
        return fromService.ifBlank { _state.value.currentForegroundPackage }
    }

    fun isExternalAppInForeground(selfPackage: String): Boolean {
        val pkg = getForegroundPackageName().trim()
        return pkg.isNotBlank() &&
            !pkg.equals(selfPackage, ignoreCase = true) &&
            pkg != "com.android.systemui"
    }

    suspend fun captureLiveScreenJpeg(maxDimPx: Int = 960): Triple<ByteArray?, Int, Int> {
        val service = serviceRef?.get() ?: return Triple(null, 1080, 2400)
        return runCatching { service.captureRealScreenJpeg(maxDimPx) }
            .getOrElse { Triple(null, 1080, 2400) }
    }

    fun showAgentStopBanner(
        statusText: String,
        onStop: () -> Unit,
        onVoiceTap: (() -> Unit)? = null,
        isListeningNow: Boolean = false
    ) {
        // Removed floating overlay — replaced by Live with JARVIS notification system.
    }

    fun updatePilotOrbState(statusText: String, isListeningNow: Boolean) {
        // Removed floating overlay.
    }

    fun dismissAgentStopBanner() {
        // Removed floating overlay.
    }
}
