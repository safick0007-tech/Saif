package com.example.core.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.graphics.Color
import android.graphics.Path
import android.graphics.PixelFormat
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import java.util.Locale
import kotlin.math.abs

private const val TAG = "JarvisAccessibilitySvc"

class JarvisAccessibilityService : AccessibilityService() {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile
    private var currentForegroundPkg: String = ""

    @Volatile
    private var currentForegroundClass: String = ""

    @Volatile
    private var safetyShieldPaused: Boolean = false

    @Volatile
    private var activeShieldReason: String = ""

    private val overlayScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var orbVisualCollectJob: Job? = null

    private var activeOverlayView: View? = null
    private var agentStopBannerView: View? = null
    private var agentCaptionCard: LinearLayout? = null
    private var agentCaptionBorder: GradientDrawable? = null
    private var agentStopStatusText: TextView? = null
    private var agentUserCaptionText: TextView? = null
    private var agentJarvisCaptionText: TextView? = null
    private var agentOrbButton: AnimatedIronManOrbView? = null
    private var agentOrbAutoHideRunnable: Runnable? = null
    private var agentStopCallback: (() -> Unit)? = null
    private var agentVoiceCallback: (() -> Unit)? = null
    private var isCaptionPlacedRightOfOrb: Boolean = false

    @Volatile
    private var lastExternalSnapshotAtMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d(TAG, "JarvisAccessibilityService connected with Safety Shield armed.")
        JarvisAccessibilityBridge.attachService(this)
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        if (event == null) return
        try {
            handleAccessibilityEventSafely(event)
        } catch (t: Throwable) {
            Log.w(TAG, "Accessibility event handled safely after error: ${t.localizedMessage}")
        }
    }

    private fun handleAccessibilityEventSafely(event: AccessibilityEvent) {
        val pkg = event.packageName?.toString()?.trim().orEmpty()
        val cls = event.className?.toString()?.trim().orEmpty()
        if (pkg.isNotEmpty()) {
            currentForegroundPkg = pkg
        }
        if (cls.isNotEmpty() && event.eventType == AccessibilityEvent.TYPE_WINDOW_STATE_CHANGED) {
            currentForegroundClass = cls
        }

        // 1. Strict Hardcoded + User Blocklist check BEFORE touching any screen content
        val excluded = JarvisAccessibilityBridge.userExcludedPackages.value
        val safetyCheck = AccessibilitySafetyShield.evaluatePackage(
            packageName = currentForegroundPkg,
            className = currentForegroundClass,
            userExcludedPackages = excluded
        )

        if (safetyCheck.isBlocked) {
            engageSafetyShield(safetyCheck.reason)
            return
        }

        // 2. Special WhatsApp Payments screen detection (pauses immediately on UPI/Payments UI)
        if (currentForegroundPkg.lowercase(Locale.ROOT) in AccessibilitySafetyShield.WHATSAPP_PACKAGES) {
            val eventText = event.text?.joinToString(" ").orEmpty()
            val contentDesc = event.contentDescription?.toString().orEmpty()
            if (AccessibilitySafetyShield.isWhatsAppPaymentText(eventText) ||
                AccessibilitySafetyShield.isWhatsAppPaymentText(contentDesc) ||
                detectWhatsAppPaymentInHeader()
            ) {
                engageSafetyShield(AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS)
                return
            }
        }

        // Safe non-excluded app in foreground
        if (safetyShieldPaused) {
            safetyShieldPaused = false
            activeShieldReason = ""
        }
        JarvisAccessibilityBridge.updateForegroundStatus(
            packageName = currentForegroundPkg,
            blocked = false,
            reason = ""
        )

        // 3. One-shot confirmed WhatsApp Auto-Send (strictly after passing Financial Safety Shield)
        if (currentForegroundPkg.lowercase(Locale.ROOT) in AccessibilitySafetyShield.WHATSAPP_PACKAGES &&
            JarvisAccessibilityBridge.isPendingWhatsAppAutoSendActive()
        ) {
            tryPerformPendingWhatsAppAutoSend()
        }

        // 4. One-shot YouTube First-Video Auto-Play Fallback (8s timeout)
        if (currentForegroundPkg.equals("com.google.android.youtube", ignoreCase = true) &&
            JarvisAccessibilityBridge.isPendingYouTubeAutoPlayActive()
        ) {
            tryPerformPendingYouTubeAutoPlay()
        }

        // 5. One-shot Multi-Platform Scheduled Photo Auto-Sender (15s timeout per platform, strictly after Financial Safety Shield)
        if (JarvisAccessibilityBridge.getActivePendingScheduledAutoSend(currentForegroundPkg) != null) {
            tryPerformPendingScheduledPhotoAutoSend(currentForegroundPkg)
        }

        // 6. Rolling privacy-safe external screen text snapshot (strictly after Safety Shield, zero passwords/banking)
        captureAndCacheExternalSnapshotIfSafe(currentForegroundPkg)
    }

    override fun onInterrupt() {
        dismissOverlaySafely()
        Log.w(TAG, "JarvisAccessibilityService interrupted.")
    }

    override fun onDestroy() {
        dismissOverlaySafely()
        JarvisAccessibilityBridge.clearPendingWhatsAppAutoSend()
        JarvisAccessibilityBridge.clearPendingYouTubeAutoPlay()
        JarvisAccessibilityBridge.clearPendingScheduledAutoSend()
        dismissAgentStopBannerSafely()
        overlayScope.cancel()
        JarvisAccessibilityBridge.detachService()
        super.onDestroy()
    }

    private fun engageSafetyShield(reason: String) {
        safetyShieldPaused = true
        activeShieldReason = reason
        // Immediately cancel any pending auto actions if a financial/payment screen appears
        JarvisAccessibilityBridge.clearPendingWhatsAppAutoSend("WhatsApp auto-send aborted by Safety Shield")
        JarvisAccessibilityBridge.clearPendingYouTubeAutoPlay("YouTube auto-play aborted by Safety Shield")
        JarvisAccessibilityBridge.clearPendingScheduledAutoSend("Scheduled photo auto-send aborted by Safety Shield")
        JarvisAccessibilityBridge.clearExternalScreenSnapshot()
        dismissOverlaySafely()
        dismissAgentStopBannerSafely()
        JarvisAccessibilityBridge.updateForegroundStatus(
            packageName = currentForegroundPkg,
            blocked = true,
            reason = reason
        )
    }

    /**
     * Locates the WhatsApp Send button (`com.whatsapp:id/send` or contentDescription `"Send"`)
     * when `pendingWhatsAppAutoSend` is armed (within 10s), performs `ACTION_CLICK` strictly ONCE,
     * and immediately resets the flag to false so it can never trigger accidentally.
     */
    private fun tryPerformPendingWhatsAppAutoSend() {
        if (!JarvisAccessibilityBridge.isPendingWhatsAppAutoSendActive()) return

        // Re-verify foreground safety & ensure this is NOT a WhatsApp Payments screen
        val safety = reverifyForegroundSafety()
        if (safety.isBlocked) {
            JarvisAccessibilityBridge.clearPendingWhatsAppAutoSend("Aborted: ${safety.reason}")
            return
        }

        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        val rootPkg = root.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
        if (rootPkg !in AccessibilitySafetyShield.WHATSAPP_PACKAGES) return

        if (detectWhatsAppPaymentInHeader()) {
            engageSafetyShield(AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS)
            return
        }

        val sendNode = findWhatsAppSendButton(root) ?: return
        val clickable = findClickableAncestor(sendNode) ?: return
        if (!clickable.isEnabled) return

        // Atomically consume the one-time flag BEFORE clicking so duplicate events can never re-trigger
        val targetContact = JarvisAccessibilityBridge.consumePendingWhatsAppAutoSend() ?: return
        val clicked = runCatching {
            clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }.getOrDefault(false)

        if (clicked) {
            Log.d(TAG, "Executed one-shot WhatsApp auto-send click for $targetContact.")
            JarvisAccessibilityBridge.recordStatus("WhatsApp message sent to $targetContact")
        } else {
            JarvisAccessibilityBridge.recordStatus("WhatsApp chat ready for $targetContact (tap Send)")
        }
    }

    private fun findWhatsAppSendButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        // 1. Primary lookup by official WhatsApp Send button resource ID
        val resourceIds = listOf("com.whatsapp:id/send", "com.whatsapp.w4b:id/send")
        for (resId in resourceIds) {
            val found = runCatching { root.findAccessibilityNodeInfosByViewId(resId) }.getOrNull()
            val ready = found?.firstOrNull { node ->
                node.isVisibleToUser && node.isEnabled && !node.isPassword
            }
            if (ready != null) return ready
        }

        // 2. Fallback lookup by contentDescription == "Send" (or Bengali locale "পাঠান")
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 260) {
            val node = queue.removeFirst()
            visited++
            if (node.isVisibleToUser && node.isEnabled && !node.isPassword) {
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val descLower = desc.lowercase(Locale.ROOT)
                val isSendDesc = descLower == "send" || desc == "পাঠান"
                val isVoiceOrPayment = descLower.contains("voice") ||
                    descLower.contains("audio") ||
                    descLower.contains("pay") ||
                    descLower.contains("upi")
                if (isSendDesc && !isVoiceOrPayment && (node.isClickable || node.parent?.isClickable == true)) {
                    return node
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    /**
     * One-shot YouTube Auto-Play fallback (8s timeout):
     * If YouTube opened on the search results screen without auto-playing, locates the first
     * playable video result in `com.google.android.youtube`, performs `ACTION_CLICK` strictly ONCE,
     * and immediately resets `pendingYouTubeAutoPlay = false`.
     */
    private fun tryPerformPendingYouTubeAutoPlay() {
        if (!JarvisAccessibilityBridge.isPendingYouTubeAutoPlayActive()) return

        val safety = reverifyForegroundSafety()
        if (safety.isBlocked) {
            JarvisAccessibilityBridge.clearPendingYouTubeAutoPlay("Aborted: ${safety.reason}")
            return
        }

        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        val rootPkg = root.packageName?.toString().orEmpty()
        if (!rootPkg.equals("com.google.android.youtube", ignoreCase = true)) return

        // If YouTube is ALREADY playing a video directly, consume & clear the flag immediately
        if (isYouTubePlayerAlreadyOpen(root)) {
            val query = JarvisAccessibilityBridge.consumePendingYouTubeAutoPlay() ?: return
            JarvisAccessibilityBridge.recordStatus("YouTube started playing '$query'")
            return
        }

        val videoNode = findFirstPlayableYouTubeVideoNode(root) ?: return
        val clickable = findClickableAncestor(videoNode) ?: return
        if (!clickable.isEnabled) return

        // Atomically reset pendingYouTubeAutoPlay = false BEFORE clicking so it fires strictly once
        val query = JarvisAccessibilityBridge.consumePendingYouTubeAutoPlay() ?: return
        val clicked = runCatching {
            clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }.getOrDefault(false)

        if (clicked) {
            Log.d(TAG, "Auto-clicked first YouTube video result for '$query'.")
            JarvisAccessibilityBridge.recordStatus("Auto-played first YouTube result for '$query'")
        }
    }

    /**
     * One-shot Multi-Platform Scheduled Photo Auto-Sender:
     * Strictly gated behind the Financial Safety Shield and a 15-second timeout per platform.
     * Step A: If a recipient picker screen is shown and `recipientName` is specified, clicks the matching
     *         recipient row once.
     * Step B: Locates the platform's Send / Post / Share button (by resource ID or text/contentDescription)
     *         and performs `ACTION_CLICK` strictly ONCE, immediately resetting the flag.
     */
    private fun tryPerformPendingScheduledPhotoAutoSend(foregroundPkg: String) {
        val activeState = JarvisAccessibilityBridge.getActivePendingScheduledAutoSend(foregroundPkg) ?: return

        // Re-verify Financial / Banking / UPI Safety Shield before touching any node
        val safety = reverifyForegroundSafety()
        if (safety.isBlocked) {
            JarvisAccessibilityBridge.clearPendingScheduledAutoSend("Aborted: ${safety.reason}")
            return
        }

        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        val rootPkg = root.packageName?.toString()?.lowercase(Locale.ROOT).orEmpty()
        if (rootPkg in AccessibilitySafetyShield.WHATSAPP_PACKAGES && detectWhatsAppPaymentInHeader()) {
            engageSafetyShield(AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS)
            return
        }

        // Step A: On recipient picker screen, select the requested recipient once if visible
        if (activeState.recipientName.isNotBlank() && !activeState.recipientClicked) {
            val recipientNode = findRecipientNodeForScheduledSend(root, activeState.recipientName)
            val clickableRecipient = recipientNode?.let { findClickableAncestor(it) }
            if (clickableRecipient != null && clickableRecipient.isEnabled) {
                JarvisAccessibilityBridge.markScheduledRecipientClicked(foregroundPkg)
                runCatching { clickableRecipient.performAction(AccessibilityNodeInfo.ACTION_CLICK) }
                JarvisAccessibilityBridge.recordStatus("Selected recipient '${activeState.recipientName}' in $foregroundPkg")
                return
            }
        }

        // Step B: Locate Send / Post / Share button for this platform
        val sendNode = findScheduledPhotoSendOrPostButton(root, rootPkg) ?: return
        val clickable = findClickableAncestor(sendNode) ?: return
        if (!clickable.isEnabled) return

        // Atomically consume the one-shot flag BEFORE clicking so it fires strictly ONCE
        val consumed = JarvisAccessibilityBridge.consumeScheduledAutoSendClick(foregroundPkg) ?: return
        val clicked = runCatching {
            clickable.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }.getOrDefault(false)

        if (clicked) {
            Log.d(TAG, "Executed one-shot scheduled photo auto-send in ${consumed.targetPackage}")
            JarvisAccessibilityBridge.recordStatus("Scheduled photo sent via ${consumed.targetPackage}")
        }
    }

    private fun findRecipientNodeForScheduledSend(
        root: AccessibilityNodeInfo,
        recipientName: String
    ): AccessibilityNodeInfo? {
        val needle = recipientName.trim().lowercase(Locale.ROOT)
        if (needle.length < 2) return null

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 280) {
            val node = queue.removeFirst()
            visited++
            if (node.isVisibleToUser && !node.isPassword && !node.isEditable) {
                val txt = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val txtLower = txt.lowercase(Locale.ROOT)
                val descLower = desc.lowercase(Locale.ROOT)
                if ((txtLower.contains(needle) || descLower.contains(needle)) &&
                    !txtLower.contains("search") &&
                    !descLower.contains("search")
                ) {
                    return node
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun findScheduledPhotoSendOrPostButton(
        root: AccessibilityNodeInfo,
        packageNameLower: String
    ): AccessibilityNodeInfo? {
        // 1. Platform-specific well-known Send / Post / Share resource IDs
        val candidateIds = when {
            packageNameLower in AccessibilitySafetyShield.WHATSAPP_PACKAGES -> listOf(
                "com.whatsapp:id/send",
                "com.whatsapp.w4b:id/send"
            )
            packageNameLower.startsWith("org.telegram.messenger") -> listOf(
                "$packageNameLower:id/chat_send_button",
                "$packageNameLower:id/send_button"
            )
            packageNameLower == "com.instagram.android" -> listOf(
                "com.instagram.android:id/next_button_textview",
                "com.instagram.android:id/share_footer_button"
            )
            packageNameLower == "com.facebook.katana" -> listOf(
                "com.facebook.katana:id/primary_named_button"
            )
            else -> emptyList()
        }

        for (resId in candidateIds) {
            val found = runCatching { root.findAccessibilityNodeInfosByViewId(resId) }.getOrNull()
            val ready = found?.firstOrNull { node ->
                node.isVisibleToUser && node.isEnabled && !node.isPassword
            }
            if (ready != null) return ready
        }

        // 2. Universal safe BFS lookup by exact Send / Post / Share / পাঠান label or contentDescription
        val exactTargets = setOf("send", "post", "share", "পাঠান", "পোস্ট", "শেয়ার", "শেয়ার")
        val forbiddenTerms = listOf("voice", "audio", "record", "pay", "upi", "money", "delete", "cancel", "discard")

        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 300) {
            val node = queue.removeFirst()
            visited++
            if (node.isVisibleToUser && node.isEnabled && !node.isPassword && !node.isEditable) {
                val txt = node.text?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                val desc = node.contentDescription?.toString()?.trim()?.lowercase(Locale.ROOT).orEmpty()
                val combined = "$txt $desc"
                val hasForbidden = forbiddenTerms.any { combined.contains(it) }
                val matchesTarget = (txt in exactTargets || desc in exactTargets)
                if (matchesTarget && !hasForbidden && (node.isClickable || node.parent?.isClickable == true)) {
                    return node
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun isYouTubePlayerAlreadyOpen(root: AccessibilityNodeInfo): Boolean {
        val playerIds = listOf(
            "com.google.android.youtube:id/player_view",
            "com.google.android.youtube:id/watch_player",
            "com.google.android.youtube:id/player_control_play_pause_replay_button",
            "com.google.android.youtube:id/player_fragment_container"
        )
        for (id in playerIds) {
            val matches = runCatching { root.findAccessibilityNodeInfosByViewId(id) }.getOrNull()
            val visibleLarge = matches?.firstOrNull { node ->
                if (!node.isVisibleToUser) return@firstOrNull false
                val r = android.graphics.Rect()
                node.getBoundsInScreen(r)
                r.height() > 260 && r.top < (resources.displayMetrics.heightPixels * 0.45f)
            }
            if (visibleLarge != null) return true
        }
        return false
    }

    private fun findFirstPlayableYouTubeVideoNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val displayHeight = resources.displayMetrics.heightPixels.coerceAtLeast(640)
        val displayWidth = resources.displayMetrics.widthPixels.coerceAtLeast(360)
        val minResultTopPx = (displayHeight * 0.14f).toInt()
        val maxResultTopPx = (displayHeight * 0.85f).toInt()
        val durationPattern = Regex("\\b\\d{1,2}:\\d{2}\\b")

        // 1. Primary: Known YouTube result thumbnail / video row view IDs
        val candidateIds = listOf(
            "com.google.android.youtube:id/thumbnail",
            "com.google.android.youtube:id/video_info_view",
            "com.google.android.youtube:id/title"
        )
        for (resId in candidateIds) {
            val found = runCatching { root.findAccessibilityNodeInfosByViewId(resId) }.getOrNull() ?: continue
            for (node in found) {
                if (!node.isVisibleToUser || !node.isEnabled || node.isPassword) continue
                val clickable = findClickableAncestor(node) ?: continue
                val rect = android.graphics.Rect()
                clickable.getBoundsInScreen(rect)
                if (rect.top < minResultTopPx || rect.top > maxResultTopPx || rect.height() < 90) continue
                val desc = "${node.text?.toString().orEmpty()} ${node.contentDescription?.toString().orEmpty()} ${clickable.contentDescription?.toString().orEmpty()}"
                    .lowercase(Locale.ROOT)
                if (isYouTubeNonVideoOrAd(desc)) continue
                return clickable
            }
        }

        // 2. Fallback: First large clickable video item card in YouTube search results (Litho/Compose UI)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 320) {
            val node = queue.removeFirst()
            visited++
            if (node.isVisibleToUser && node.isEnabled && node.isClickable && !node.isPassword) {
                val rect = android.graphics.Rect()
                node.getBoundsInScreen(rect)
                val inResultsRegion = rect.top >= minResultTopPx &&
                    rect.top <= maxResultTopPx &&
                    rect.width() >= (displayWidth * 0.45f) &&
                    rect.height() >= 110
                if (inResultsRegion) {
                    val desc = node.contentDescription?.toString()?.trim().orEmpty()
                    val text = node.text?.toString()?.trim().orEmpty()
                    val combined = "$desc $text".lowercase(Locale.ROOT)
                    val looksLikeVideo = !isYouTubeNonVideoOrAd(combined) && (
                        combined.contains("minute") ||
                            combined.contains("second") ||
                            combined.contains("hour") ||
                            combined.contains("views") ||
                            combined.contains("ago") ||
                            combined.contains("play video") ||
                            combined.contains("মিনিট") ||
                            combined.contains("সেকেন্ড") ||
                            durationPattern.containsMatchIn(combined)
                        )
                    if (looksLikeVideo) {
                        return node
                    }
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun isYouTubeNonVideoOrAd(lowerDesc: String): Boolean {
        if (lowerDesc.isBlank()) return false
        val skipHints = listOf(
            "sponsored",
            "ad ·",
            "visit advertiser",
            "install",
            "search youtube",
            "voice search",
            "navigate up",
            "more options",
            "action menu",
            "subscribe",
            "cast. disconnected",
            "notifications",
            "account",
            "filter",
            "clear query"
        )
        return skipHints.any { lowerDesc.contains(it) }
    }

    private fun reverifyForegroundSafety(): SafetyCheckResult {
        val excluded = JarvisAccessibilityBridge.userExcludedPackages.value
        val activeRootPkg = try {
            rootInActiveWindow?.packageName?.toString()
        } catch (_: Exception) {
            null
        } ?: currentForegroundPkg

        val check = AccessibilitySafetyShield.evaluatePackage(
            packageName = activeRootPkg,
            className = currentForegroundClass,
            userExcludedPackages = excluded
        )
        if (check.isBlocked) {
            engageSafetyShield(check.reason)
            return check
        }
        if (activeRootPkg.lowercase(Locale.ROOT) in AccessibilitySafetyShield.WHATSAPP_PACKAGES &&
            detectWhatsAppPaymentInHeader()
        ) {
            engageSafetyShield(AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS)
            return SafetyCheckResult(true, AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS)
        }
        if (safetyShieldPaused) {
            return SafetyCheckResult(true, activeShieldReason.ifBlank { AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS })
        }
        return SafetyCheckResult(false)
    }

    private fun detectWhatsAppPaymentInHeader(): Boolean {
        return try {
            val root = rootInActiveWindow ?: return false
            val stack = ArrayDeque<AccessibilityNodeInfo>()
            stack.add(root)
            var visited = 0
            while (stack.isNotEmpty() && visited < 28) {
                val node = stack.removeFirst()
                visited++
                if (node.isPassword) return true
                val txt = node.text?.toString()
                val desc = node.contentDescription?.toString()
                if (AccessibilitySafetyShield.isWhatsAppPaymentText(txt) ||
                    AccessibilitySafetyShield.isWhatsAppPaymentText(desc)
                ) {
                    return true
                }
                for (i in 0 until node.childCount) {
                    node.getChild(i)?.let { stack.addLast(it) }
                }
            }
            false
        } catch (_: Exception) {
            false
        }
    }

    fun executeSafeGlobalAction(action: SafeGlobalAction): AccessibilityActionResult {
        // Block screenshots on protected financial/excluded apps; allow safe navigation exits (Back/Home)
        if (action == SafeGlobalAction.SCREENSHOT) {
            val check = reverifyForegroundSafety()
            if (check.isBlocked) {
                return AccessibilityActionResult(false, "${check.reason} — Screenshot blocked for privacy.")
            }
        }

        val actionInt = when (action) {
            SafeGlobalAction.BACK -> GLOBAL_ACTION_BACK
            SafeGlobalAction.HOME -> GLOBAL_ACTION_HOME
            SafeGlobalAction.RECENTS -> GLOBAL_ACTION_RECENTS
            SafeGlobalAction.NOTIFICATIONS -> GLOBAL_ACTION_NOTIFICATIONS
            SafeGlobalAction.SCREENSHOT -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    GLOBAL_ACTION_TAKE_SCREENSHOT
                } else {
                    return AccessibilityActionResult(false, "Global screenshot requires Android 9 or newer.")
                }
            }
        }

        val ok = performGlobalAction(actionInt)
        val msg = if (ok) "Executed global action: ${action.label}." else "Could not perform ${action.label}."
        JarvisAccessibilityBridge.recordStatus(msg)
        return AccessibilityActionResult(ok, msg)
    }

    fun executeSafeGesture(direction: SafeGestureDirection): AccessibilityActionResult {
        val check = reverifyForegroundSafety()
        if (check.isBlocked) {
            return AccessibilityActionResult(false, "${check.reason} — Gestures paused.")
        }

        val metrics = resources.displayMetrics
        val w = metrics.widthPixels.toFloat().coerceAtLeast(360f)
        val h = metrics.heightPixels.toFloat().coerceAtLeast(640f)

        val path = Path().apply {
            when (direction) {
                SafeGestureDirection.SCROLL_DOWN -> {
                    moveTo(w * 0.5f, h * 0.78f)
                    lineTo(w * 0.5f, h * 0.22f)
                }
                SafeGestureDirection.SCROLL_UP -> {
                    moveTo(w * 0.5f, h * 0.22f)
                    lineTo(w * 0.5f, h * 0.78f)
                }
                SafeGestureDirection.SWIPE_LEFT -> {
                    moveTo(w * 0.85f, h * 0.5f)
                    lineTo(w * 0.15f, h * 0.5f)
                }
                SafeGestureDirection.SWIPE_RIGHT -> {
                    moveTo(w * 0.15f, h * 0.5f)
                    lineTo(w * 0.85f, h * 0.5f)
                }
            }
        }

        return try {
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0L, 175L))
                .build()
            val dispatched = dispatchGesture(gesture, null, null)
            val msg = if (dispatched) "Performed ${direction.label}." else "Gesture dispatch failed."
            JarvisAccessibilityBridge.recordStatus(msg)
            AccessibilityActionResult(dispatched, msg)
        } catch (e: Exception) {
            Log.e(TAG, "Gesture failed", e)
            AccessibilityActionResult(false, "Gesture error: ${e.localizedMessage ?: "Unsupported"}")
        }
    }

    fun executeClickByText(
        targetText: String,
        confirmedByUser: Boolean = false,
        useOverlayPrompt: Boolean = true
    ): AccessibilityActionResult {
        val query = targetText.trim()
        if (query.isBlank()) {
            return AccessibilityActionResult(false, "Specify a visible button or label to tap.")
        }

        val check = reverifyForegroundSafety()
        if (check.isBlocked) {
            return AccessibilityActionResult(false, "${check.reason} — UI taps paused.")
        }

        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return AccessibilityActionResult(false, "No active window available to inspect.")

        val matched = findMatchingNode(root, query)
            ?: return AccessibilityActionResult(false, "Could not find UI element matching '$query'.")

        if (matched.node.isPassword) {
            return AccessibilityActionResult(
                false,
                "${AccessibilitySafetyShield.PASSWORD_SHIELD_STATUS} — Password fields are strictly protected."
            )
        }

        val label = matched.matchedLabel.ifBlank { query }

        // Mandatory User Confirmation Gate for sensitive / irreversible actions
        if (!confirmedByUser && AccessibilitySafetyShield.requiresConfirmation(query, label)) {
            if (useOverlayPrompt && currentForegroundPkg != packageName) {
                showAccessibilityConfirmationOverlay(label) {
                    executeClickByText(query, confirmedByUser = true, useOverlayPrompt = false)
                }
            }
            return AccessibilityActionResult(
                success = false,
                message = "Confirmation required before clicking sensitive action '$label'.",
                needsConfirmation = true,
                matchedLabel = label
            )
        }

        val clickableTarget = findClickableAncestor(matched.node)
            ?: return AccessibilityActionResult(false, "Found '$label', but it is not clickable.")

        val clicked = clickableTarget.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        val msg = if (clicked) "Tapped '$label'." else "Unable to tap '$label'."
        JarvisAccessibilityBridge.recordStatus(msg)
        return AccessibilityActionResult(clicked, msg, matchedLabel = label)
    }

    fun executeAssistTyping(textToType: String): AccessibilityActionResult {
        if (textToType.isBlank()) {
            return AccessibilityActionResult(false, "No text provided for typing assist.")
        }
        val check = reverifyForegroundSafety()
        if (check.isBlocked) {
            return AccessibilityActionResult(false, "${check.reason} — Typing assist paused.")
        }

        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return AccessibilityActionResult(false, "No active window available.")

        val focusedInput = findBestMessageInputNode(root)
            ?: return AccessibilityActionResult(false, "No active text field found on screen.")

        if (focusedInput.isPassword) {
            return AccessibilityActionResult(
                false,
                "${AccessibilitySafetyShield.PASSWORD_SHIELD_STATUS} — JARVIS never types into password or PIN fields."
            )
        }

        val ok = injectTextIntoEditableNode(focusedInput, textToType)
        val msg = if (ok) "Assisted typing into active field." else "Active field did not accept text input."
        JarvisAccessibilityBridge.recordStatus(msg)
        return AccessibilityActionResult(ok, msg)
    }

    /**
     * Locates the best visible non-password message/text input box across WhatsApp, WhatsApp Business,
     * Messenger, Telegram, Instagram, Gmail, Notes, Chrome, and standard Android EditTexts.
     */
    private fun findBestMessageInputNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        // 1. Direct WhatsApp / Messenger / Telegram known composer IDs first
        val knownComposerIds = listOf(
            "com.whatsapp:id/entry",
            "com.whatsapp.w4b:id/entry",
            "com.facebook.orca:id/composer_edit_text",
            "com.instagram.android:id/row_thread_composer_edittext"
        )
        for (resId in knownComposerIds) {
            val found = runCatching { root.findAccessibilityNodeInfosByViewId(resId) }.getOrNull()
            val valid = found?.firstOrNull { it.isVisibleToUser && it.isEnabled && !it.isPassword }
            if (valid != null) return valid
        }

        // 2. Currently focused input field
        val focused = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }.getOrNull()
        if (focused != null && !focused.isPassword && focused.isEnabled &&
            (focused.isEditable || focused.className?.toString()?.contains("EditText", ignoreCase = true) == true)
        ) {
            return focused
        }

        // 3. Prefer bottom-most visible editable node (in chat apps, message box is at the bottom whereas search bar is at top!)
        val editables = mutableListOf<Pair<AccessibilityNodeInfo, Int>>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 280) {
            val node = queue.removeFirst()
            visited++
            if (node.isPassword) continue
            val isEd = node.isEditable || node.className?.toString()?.contains("EditText", ignoreCase = true) == true
            if (isEd && node.isVisibleToUser && node.isEnabled) {
                val rect = android.graphics.Rect()
                node.getBoundsInScreen(rect)
                editables.add(node to rect.bottom)
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return editables.maxByOrNull { it.second }?.first ?: findFirstEditableNode(root)
    }

    /**
     * Injects text reliably into ANY Android chat/text box:
     * 1) Focus + Click + ACTION_SET_TEXT
     * 2) Automatic Clipboard + ACTION_PASTE fallback if custom editors (WhatsApp/WebView/Instagram) reject ACTION_SET_TEXT.
     */
    private fun injectTextIntoEditableNode(node: AccessibilityNodeInfo, text: String): Boolean {
        runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
        runCatching { node.performAction(AccessibilityNodeInfo.ACTION_CLICK) }

        val args = Bundle().apply {
            putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        }
        val setOk = runCatching {
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        }.getOrDefault(false)
        if (setOk) return true

        // Fallback: Clipboard + ACTION_PASTE (100% reliable on WhatsApp, Instagram, Telegram & WebViews!)
        return runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            cm.setPrimaryClip(ClipData.newPlainText("JARVIS Message", text))
            // Select existing text if any so paste cleanly replaces it
            val curLen = node.text?.length ?: 0
            if (curLen > 0) {
                val selArgs = Bundle().apply {
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_START_INT, 0)
                    putInt(AccessibilityNodeInfo.ACTION_ARGUMENT_SELECTION_END_INT, curLen)
                }
                node.performAction(AccessibilityNodeInfo.ACTION_SET_SELECTION, selArgs)
            }
            node.performAction(AccessibilityNodeInfo.ACTION_PASTE)
        }.getOrDefault(false)
    }

    private data class NodeMatch(
        val node: AccessibilityNodeInfo,
        val matchedLabel: String
    )

    private fun findMatchingNode(root: AccessibilityNodeInfo, query: String): NodeMatch? {
        val qLower = query.lowercase(Locale.ROOT)
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var partialMatch: NodeMatch? = null
        var visited = 0

        while (queue.isNotEmpty() && visited < 260) {
            val node = queue.removeFirst()
            visited++
            if (!node.isPassword) {
                val txt = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                if (txt.equals(query, ignoreCase = true)) {
                    return NodeMatch(node, txt)
                }
                if (desc.equals(query, ignoreCase = true)) {
                    return NodeMatch(node, desc)
                }
                if (partialMatch == null) {
                    if (txt.lowercase(Locale.ROOT).contains(qLower)) {
                        partialMatch = NodeMatch(node, txt)
                    } else if (desc.lowercase(Locale.ROOT).contains(qLower)) {
                        partialMatch = NodeMatch(node, desc)
                    }
                }
            }
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return partialMatch
    }

    private fun findFirstEditableNode(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        while (queue.isNotEmpty() && visited < 200) {
            val node = queue.removeFirst()
            visited++
            if (node.isEditable && !node.isPassword) return node
            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return null
    }

    private fun findClickableAncestor(node: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        var cur: AccessibilityNodeInfo? = node
        var depth = 0
        while (cur != null && depth < 6) {
            if (cur.isClickable) return cur
            cur = cur.parent
            depth++
        }
        return if (node.isClickable) node else null
    }

    /**
     * Traverses `rootInActiveWindow` (after navigating to the launcher home screen) to collect
     * visible clickable app icon labels (`text` and `contentDescription`), deduplicated and
     * stripped of status bar, navigation bar, and widget noise.
     */
    fun readVisibleHomeScreenApps(): HomeScreenScanResult {
        val check = reverifyForegroundSafety()
        if (check.isBlocked) {
            return HomeScreenScanResult(
                success = false,
                errorMessage = "${check.reason} — Home screen scan paused."
            )
        }

        val root = selectHomeScreenRootWindow()
            ?: return HomeScreenScanResult(
                success = false,
                errorMessage = "Could not inspect the active home screen window."
            )

        val rootPkg = root.packageName?.toString().orEmpty()
        val displayHeight = resources.displayMetrics.heightPixels.coerceAtLeast(640)
        val statusBarCutoffPx = (displayHeight * 0.055f).toInt().coerceAtLeast(48)
        val navBarCutoffPx = (displayHeight * 0.945f).toInt()

        val collected = LinkedHashMap<String, String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0

        while (queue.isNotEmpty() && visited < 420) {
            val node = queue.removeFirst()
            visited++

            val nodePkg = node.packageName?.toString().orEmpty()
            val className = node.className?.toString().orEmpty().lowercase(Locale.ROOT)
            val viewId = node.viewIdResourceName.orEmpty().lowercase(Locale.ROOT)

            // Skip system UI bars and known non-app widget containers
            if (nodePkg == "com.android.systemui" ||
                HomeScreenLabelFilter.isNoiseContainer(className, viewId)
            ) {
                continue
            }

            if (node.isVisibleToUser && !node.isPassword) {
                val bounds = android.graphics.Rect()
                node.getBoundsInScreen(bounds)
                val outsideSystemBars = bounds.bottom > statusBarCutoffPx && bounds.top < navBarCutoffPx

                val isClickableIconOrLabel = node.isClickable ||
                    (node.parent?.isClickable == true && !className.contains("edittext"))

                if (outsideSystemBars && isClickableIconOrLabel) {
                    val rawCandidate = extractBestAppLabel(node)
                    val cleaned = HomeScreenLabelFilter.cleanAndValidate(rawCandidate)
                    if (cleaned != null) {
                        val key = cleaned.lowercase(Locale.ROOT)
                        if (!collected.containsKey(key)) {
                            collected[key] = cleaned
                        }
                    }
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }

        val appList = collected.values.toList()
        return if (appList.isNotEmpty()) {
            JarvisAccessibilityBridge.recordStatus("Detected ${appList.size} home screen apps")
            HomeScreenScanResult(
                success = true,
                appLabels = appList,
                launcherPackage = rootPkg
            )
        } else {
            HomeScreenScanResult(
                success = false,
                launcherPackage = rootPkg,
                errorMessage = "No clickable app icons were visible on the current home screen."
            )
        }
    }

    private fun selectHomeScreenRootWindow(): AccessibilityNodeInfo? {
        val active = runCatching { rootInActiveWindow }.getOrNull()
        val activePkg = active?.packageName?.toString().orEmpty()
        if (active != null && activePkg != "com.android.systemui" && activePkg != packageName) {
            return active
        }
        return runCatching {
            windows?.firstOrNull { win ->
                val root = win.root
                val pkg = root?.packageName?.toString().orEmpty()
                root != null &&
                    win.type == android.view.accessibility.AccessibilityWindowInfo.TYPE_APPLICATION &&
                    pkg != "com.android.systemui" &&
                    pkg != packageName
            }?.root
        }.getOrNull() ?: active
    }

    private fun extractBestAppLabel(node: AccessibilityNodeInfo): String? {
        val directText = node.text?.toString()?.trim().orEmpty()
        if (directText.isNotBlank()) return directText

        val directDesc = node.contentDescription?.toString()?.trim().orEmpty()
        if (directDesc.isNotBlank()) return directDesc

        // Some launchers put the clickable flag on a wrapper ViewGroup with a single child TextView
        if (node.isClickable && node.childCount in 1..3) {
            for (i in 0 until node.childCount) {
                val child = node.getChild(i) ?: continue
                val cText = child.text?.toString()?.trim().orEmpty()
                if (cText.isNotBlank()) return cText
                val cDesc = child.contentDescription?.toString()?.trim().orEmpty()
                if (cDesc.isNotBlank()) return cDesc
            }
        }
        return null
    }

    /**
     * Privacy-safe Live Screen Assistant text extractor.
     * Strictly verifies the Financial/Banking/UPI Safety Shield, skips all password fields (`node.isPassword`),
     * skips system bars, and extracts visible readable text hierarchy from `rootInActiveWindow`.
     */
    fun captureVisibleScreenText(): ScreenTextCaptureResult {
        val safety = reverifyForegroundSafety()
        if (safety.isBlocked) {
            JarvisAccessibilityBridge.clearExternalScreenSnapshot()
            return ScreenTextCaptureResult(
                success = false,
                packageName = currentForegroundPkg,
                blockedBySafetyShield = true,
                errorMessage = "${safety.reason} — Screen reading is strictly blocked for your privacy."
            )
        }

        val root = runCatching { rootInActiveWindow }.getOrNull()
            ?: return ScreenTextCaptureResult(
                success = false,
                packageName = currentForegroundPkg,
                errorMessage = "No active window is available to read right now."
            )

        val rootPkg = root.packageName?.toString().orEmpty().ifBlank { currentForegroundPkg }
        val rootSafety = AccessibilitySafetyShield.evaluatePackage(
            packageName = rootPkg,
            className = currentForegroundClass,
            userExcludedPackages = JarvisAccessibilityBridge.userExcludedPackages.value
        )
        if (rootSafety.isBlocked) {
            engageSafetyShield(rootSafety.reason)
            return ScreenTextCaptureResult(
                success = false,
                packageName = rootPkg,
                blockedBySafetyShield = true,
                errorMessage = "${rootSafety.reason} — Screen reading blocked."
            )
        }

        val extracted = extractSafeVisibleTextFromRoot(root)
        return if (extracted.isNotBlank()) {
            JarvisAccessibilityBridge.recordStatus("Captured screen context from $rootPkg")
            ScreenTextCaptureResult(
                success = true,
                packageName = rootPkg,
                extractedText = extracted
            )
        } else {
            ScreenTextCaptureResult(
                success = false,
                packageName = rootPkg,
                errorMessage = "No readable text was found on the current screen."
            )
        }
    }

    private fun captureAndCacheExternalSnapshotIfSafe(foregroundPkg: String) {
        if (foregroundPkg.isBlank()) return
        if (foregroundPkg == packageName || foregroundPkg == "com.android.systemui") return
        val now = System.currentTimeMillis()
        if (now - lastExternalSnapshotAtMs < 1_800L) return

        val root = runCatching { rootInActiveWindow }.getOrNull() ?: return
        val rootPkg = root.packageName?.toString().orEmpty()
        if (rootPkg.isBlank() || rootPkg == packageName || rootPkg == "com.android.systemui") return

        val safety = AccessibilitySafetyShield.evaluatePackage(
            packageName = rootPkg,
            className = currentForegroundClass,
            userExcludedPackages = JarvisAccessibilityBridge.userExcludedPackages.value
        )
        if (safety.isBlocked) {
            JarvisAccessibilityBridge.clearExternalScreenSnapshot()
            return
        }
        if (rootPkg.lowercase(Locale.ROOT) in AccessibilitySafetyShield.WHATSAPP_PACKAGES &&
            detectWhatsAppPaymentInHeader()
        ) {
            JarvisAccessibilityBridge.clearExternalScreenSnapshot()
            return
        }

        lastExternalSnapshotAtMs = now
        val text = extractSafeVisibleTextFromRoot(root, maxNodes = 260, maxChars = 4_500)
        if (text.length >= 10) {
            JarvisAccessibilityBridge.recordExternalScreenSnapshot(rootPkg, text)
        }
    }

    private fun extractSafeVisibleTextFromRoot(
        root: AccessibilityNodeInfo,
        maxNodes: Int = 420,
        maxChars: Int = 6_000
    ): String {
        val lines = LinkedHashSet<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0
        var totalChars = 0

        while (queue.isNotEmpty() && visited < maxNodes && totalChars < maxChars) {
            val node = queue.removeFirst()
            visited++

            val nodePkg = node.packageName?.toString().orEmpty()
            if (nodePkg == "com.android.systemui") continue

            // Strictly skip password/PIN/OTP fields and their subtrees
            if (node.isPassword) continue

            val viewIdLower = node.viewIdResourceName.orEmpty().lowercase(Locale.ROOT)
            if (viewIdLower.contains("password") || viewIdLower.contains("pin_input") || viewIdLower.contains("otp")) {
                continue
            }

            if (node.isVisibleToUser) {
                val txt = node.text?.toString()?.trim().orEmpty()
                val desc = node.contentDescription?.toString()?.trim().orEmpty()
                val chosen = when {
                    txt.length >= 2 -> txt
                    desc.length >= 4 && !desc.equals("Navigate up", ignoreCase = true) &&
                        !desc.equals("More options", ignoreCase = true) &&
                        !desc.equals("Back", ignoreCase = true) -> desc
                    else -> ""
                }
                if (chosen.isNotBlank() && !lines.contains(chosen)) {
                    lines.add(chosen)
                    totalChars += chosen.length + 1
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }

        return lines.joinToString("\n").take(maxChars).trim()
    }

    /**
     * Native TYPE_ACCESSIBILITY_OVERLAY confirmation gate shown over non-excluded apps
     * before executing any sensitive/irreversible UI click (Send, Delete, Confirm, Submit, Remove, Uninstall).
     * Requires zero SYSTEM_ALERT_WINDOW permission.
     */
    private fun showAccessibilityConfirmationOverlay(
        actionLabel: String,
        onConfirmed: () -> Unit
    ) {
        mainHandler.post {
            dismissOverlaySafely()
            try {
                val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post
                val density = resources.displayMetrics.density
                fun dp(v: Int): Int = (v * density).toInt()

                val container = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(20), dp(18), dp(20), dp(18))
                    background = GradientDrawable().apply {
                        setColor(Color.parseColor("#F0081626"))
                        cornerRadius = dp(16).toFloat()
                        setStroke(dp(2), Color.parseColor("#E6B84C"))
                    }
                }

                val titleView = TextView(this).apply {
                    text = "MARK-LVII // CONFIRM ACTION"
                    setTextColor(Color.parseColor("#FFD873"))
                    textSize = 15f
                    setPadding(0, 0, 0, dp(6))
                }
                val bodyView = TextView(this).apply {
                    text = "JARVIS requests explicit confirmation before tapping sensitive control:\n\"$actionLabel\""
                    setTextColor(Color.parseColor("#EAF7FF"))
                    textSize = 14f
                    setPadding(0, 0, 0, dp(14))
                }

                val buttonRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.END
                }

                val cancelBtn = Button(this).apply {
                    text = "Abort"
                    setTextColor(Color.parseColor("#B8F8FF"))
                    setBackgroundColor(Color.parseColor("#142C44"))
                    setOnClickListener {
                        dismissOverlaySafely()
                        JarvisAccessibilityBridge.recordStatus("Aborted sensitive click: $actionLabel")
                    }
                }
                val confirmBtn = Button(this).apply {
                    text = "Confirm Click"
                    setTextColor(Color.parseColor("#040B14"))
                    setBackgroundColor(Color.parseColor("#E6B84C"))
                    setOnClickListener {
                        dismissOverlaySafely()
                        onConfirmed()
                    }
                }

                val btnParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginStart = dp(10) }

                buttonRow.addView(cancelBtn)
                buttonRow.addView(confirmBtn, btnParams)
                container.addView(titleView)
                container.addView(bodyView)
                container.addView(buttonRow)

                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.MATCH_PARENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_TOUCH_MODAL,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.CENTER
                    horizontalMargin = 0.08f
                }

                wm.addView(container, params)
                activeOverlayView = container
            } catch (e: Exception) {
                Log.w(TAG, "Accessibility overlay could not be displayed; in-app gate handles confirmation", e)
            }
        }
    }

    private fun dismissOverlaySafely() {
        val view = activeOverlayView ?: return
        activeOverlayView = null
        mainHandler.post {
            try {
                val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                wm?.removeViewImmediate(view)
            } catch (_: Exception) {
                // Already detached
            }
        }
    }

    /**
     * Safety-shielded interactive UI element snapshot for Mark-LVII's In-App Task Agent.
     * Strictly skips banking/payment screens, password/PIN/OTP fields, and system bars.
     */
    fun captureInteractiveScreenElements(): com.example.core.appagent.InteractiveScreenSnapshot {
        val safety = reverifyForegroundSafety()
        if (safety.isBlocked) {
            dismissAgentStopBannerSafely()
            return com.example.core.appagent.InteractiveScreenSnapshot(
                success = false,
                packageName = currentForegroundPkg,
                blockedBySafetyShield = true,
                errorMessage = safety.reason
            )
        }

        val root = runCatching { rootInActiveWindow }.getOrNull()
            ?: return com.example.core.appagent.InteractiveScreenSnapshot(
                success = false,
                packageName = currentForegroundPkg,
                errorMessage = "No active window available."
            )

        val rootPkg = root.packageName?.toString().orEmpty().ifBlank { currentForegroundPkg }
        val rootSafety = AccessibilitySafetyShield.evaluatePackage(
            packageName = rootPkg,
            className = currentForegroundClass,
            userExcludedPackages = JarvisAccessibilityBridge.userExcludedPackages.value
        )
        if (rootSafety.isBlocked) {
            engageSafetyShield(rootSafety.reason)
            return com.example.core.appagent.InteractiveScreenSnapshot(
                success = false,
                packageName = rootPkg,
                blockedBySafetyShield = true,
                errorMessage = rootSafety.reason
            )
        }
        if (rootPkg.lowercase(Locale.ROOT) in AccessibilitySafetyShield.WHATSAPP_PACKAGES &&
            detectWhatsAppPaymentInHeader()
        ) {
            engageSafetyShield(AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS)
            return com.example.core.appagent.InteractiveScreenSnapshot(
                success = false,
                packageName = rootPkg,
                blockedBySafetyShield = true,
                errorMessage = AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS
            )
        }

        val metrics = resources.displayMetrics
        val topGuardPx = (metrics.heightPixels * 0.055f).toInt()
        val bottomGuardPx = (metrics.heightPixels * 0.96f).toInt()

        val elements = mutableListOf<com.example.core.appagent.ScreenUiElement>()
        val seenKeys = HashSet<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        queue.add(root)
        var visited = 0

        while (queue.isNotEmpty() && visited < 480 && elements.size < 55) {
            val node = queue.removeFirst()
            visited++

            val nodePkg = node.packageName?.toString().orEmpty()
            if (nodePkg == "com.android.systemui" || nodePkg == packageName) continue
            if (node.isPassword) continue

            val viewIdLower = node.viewIdResourceName.orEmpty().lowercase(Locale.ROOT)
            if (viewIdLower.contains("password") || viewIdLower.contains("pin_input") || viewIdLower.contains("otp")) {
                continue
            }

            if (node.isVisibleToUser && node.isEnabled) {
                val rect = android.graphics.Rect()
                node.getBoundsInScreen(rect)
                val cx = rect.centerX()
                val cy = rect.centerY()
                val insideSafeArea = rect.width() > 8 && rect.height() > 8 &&
                    cx in 4 until metrics.widthPixels &&
                    cy in topGuardPx until bottomGuardPx

                if (insideSafeArea) {
                    val clsSimple = node.className?.toString()?.substringAfterLast('.').orEmpty()
                    val isEditable = node.isEditable || clsSimple.contains("EditText", ignoreCase = true)
                    val isSwitch = node.isCheckable ||
                        clsSimple.contains("Switch", ignoreCase = true) ||
                        clsSimple.contains("CheckBox", ignoreCase = true) ||
                        clsSimple.contains("Toggle", ignoreCase = true)
                    val isClickable = node.isClickable || isEditable || isSwitch
                    val txt = node.text?.toString()?.trim().orEmpty()
                    val desc = node.contentDescription?.toString()?.trim().orEmpty()
                    val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        node.hintText?.toString()?.trim().orEmpty()
                    } else ""
                    val label = when {
                        txt.isNotBlank() -> txt
                        desc.isNotBlank() -> desc
                        hint.isNotBlank() -> hint
                        isEditable -> "Text input field"
                        isSwitch -> "Toggle switch"
                        else -> ""
                    }.take(85)

                    val checkedState = when {
                        isSwitch -> if (node.isChecked) "ON" else "OFF"
                        node.isSelected -> "SELECTED"
                        else -> ""
                    }

                    if (label.isNotBlank() && (isClickable || isEditable || isSwitch || label.length >= 3)) {
                        val dedupKey = "${label.lowercase(Locale.ROOT)}@${cx / 24}_${cy / 24}"
                        if (seenKeys.add(dedupKey)) {
                            elements.add(
                                com.example.core.appagent.ScreenUiElement(
                                    id = elements.size,
                                    label = label,
                                    role = when {
                                        isEditable -> "Input"
                                        isSwitch -> "Switch"
                                        clsSimple.contains("Button", ignoreCase = true) -> "Button"
                                        clsSimple.contains("Tab", ignoreCase = true) -> "Tab"
                                        clsSimple.contains("Image", ignoreCase = true) -> "Icon"
                                        else -> "Item"
                                    },
                                    clickable = isClickable,
                                    editable = isEditable,
                                    centerX = cx,
                                    centerY = cy,
                                    checkedState = checkedState,
                                    scrollable = node.isScrollable
                                )
                            )
                        }
                    }
                }
            }

            for (i in 0 until node.childCount) {
                node.getChild(i)?.let { queue.addLast(it) }
            }
        }

        return com.example.core.appagent.InteractiveScreenSnapshot(
            success = elements.isNotEmpty(),
            packageName = rootPkg,
            elements = elements
        )
    }

    fun getActiveForegroundPackageName(): String {
        val rootPkg = runCatching { rootInActiveWindow?.packageName?.toString()?.trim().orEmpty() }.getOrDefault("")
        return rootPkg.ifBlank { currentForegroundPkg }
    }

    fun executeTapAtCoordinate(x: Int, y: Int): AccessibilityActionResult {
        val safety = reverifyForegroundSafety()
        if (safety.isBlocked) {
            return AccessibilityActionResult(false, safety.reason)
        }
        return try {
            val metrics = resources.displayMetrics
            val safeX = x.coerceIn(4, (metrics.widthPixels - 4).coerceAtLeast(4)).toFloat()
            val safeY = y.coerceIn(4, (metrics.heightPixels - 4).coerceAtLeast(4)).toFloat()
            val path = Path().apply { moveTo(safeX, safeY) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, 45L)
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val ok = dispatchGesture(gesture, null, null)
            AccessibilityActionResult(ok, if (ok) "Tapped ($x, $y)" else "Tap failed")
        } catch (t: Throwable) {
            Log.w(TAG, "Coordinate tap failed safely: ${t.message}")
            AccessibilityActionResult(false, "Tap error: ${t.localizedMessage}")
        }
    }

    fun executeFocusAndTypeAtElement(
        x: Int,
        y: Int,
        text: String,
        submitSearch: Boolean
    ): AccessibilityActionResult {
        val safety = reverifyForegroundSafety()
        if (safety.isBlocked) {
            return AccessibilityActionResult(false, safety.reason)
        }
        if (text.isBlank()) {
            return AccessibilityActionResult(false, "Empty text")
        }
        executeTapAtCoordinate(x, y)

        val root = runCatching { rootInActiveWindow }.getOrNull()
            ?: return AccessibilityActionResult(false, "No active window")

        // Find focused or nearest editable non-password node
        var targetNode: AccessibilityNodeInfo? = runCatching {
            root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
        }.getOrNull()?.takeIf { !it.isPassword && (it.isEditable || it.className?.toString()?.contains("EditText", true) == true) }

        if (targetNode == null) {
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            queue.add(root)
            var visited = 0
            while (queue.isNotEmpty() && visited < 260) {
                val n = queue.removeFirst()
                visited++
                if (n.isPassword) continue
                val isEd = n.isEditable || n.className?.toString()?.contains("EditText", ignoreCase = true) == true
                if (isEd && n.isVisibleToUser && n.isEnabled) {
                    targetNode = n
                    break
                }
                for (i in 0 until n.childCount) {
                    n.getChild(i)?.let { queue.addLast(it) }
                }
            }
        }

        val node = findBestMessageInputNode(root)
            ?: return AccessibilityActionResult(false, "No editable field found")
        if (node.isPassword) {
            return AccessibilityActionResult(false, "Password field blocked by Safety Shield")
        }

        val typed = injectTextIntoEditableNode(node, text)

        if (typed && submitSearch) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                runCatching {
                    node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }
            }
        }
        return AccessibilityActionResult(typed, if (typed) "Typed '$text'" else "Could not type text")
    }

    /**
     * Medium-sized (76dp) draggable Floating Animated Iron Man Orb (`TYPE_ACCESSIBILITY_OVERLAY`,
     * requiring ZERO extra "Draw over other apps" permission!).
     *
     * Floats over WhatsApp, YouTube, Chrome, Instagram, or Home Screen:
     * - Animated Iron Man helmet with glowing blinking/flickering eyes & moving articulated jaw/lips!
     * - Single Tap: Triggers 100% ZERO-BEEP, ZERO-POPUP `FloatingIronManMicService` directly!
     * - Live Side Caption Bubble: Displays both what the user spoke (`আপনি: ...`) and JARVIS's reply
     *   (`JARVIS: ...`) cleanly right beside the floating Iron Man logo — auto-flipping left/right on drag.
     * - Drag anywhere: Smoothly reposition so it never covers WhatsApp's Send button or controls.
     * - Long Press: Cleanly disables the Floating Iron Man Orb & stops mic service.
     * - Automatically hides on Banking/UPI/Password screens via Safety Shield.
     */
    fun showAgentStopBannerOverlay(
        statusText: String,
        onStop: () -> Unit,
        onVoiceTap: (() -> Unit)? = null,
        isListeningNow: Boolean = false
    ) {
        agentStopCallback = onStop
        agentVoiceCallback = onVoiceTap
        val safety = reverifyForegroundSafety()
        if (safety.isBlocked) {
            dismissAgentStopBannerSafely()
            return
        }
        mainHandler.post {
            try {
                if (agentStopBannerView != null) {
                    updateFloatingOrbVisuals(statusText, isListeningNow)
                    return@post
                }

                val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager ?: return@post
                val density = resources.displayMetrics.density
                fun dp(v: Int): Int = (v * density).toInt()

                val rootRow = LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    gravity = Gravity.CENTER_VERTICAL
                }

                val captionBg = GradientDrawable().apply {
                    setColor(Color.parseColor("#F0071524"))
                    cornerRadius = dp(16).toFloat()
                    setStroke(dp(1), Color.parseColor("#00E5FF"))
                }

                val captionCard = LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    setPadding(dp(12), dp(8), dp(12), dp(8))
                    background = captionBg
                    elevation = dp(6).toFloat()
                    visibility = if (statusText.isNotBlank()) View.VISIBLE else View.GONE
                    setOnClickListener {
                        // Tap caption card anytime to tuck it neatly away while keeping the Iron Man logo visible
                        FloatingIronManBridge.clearCaptionsOnly()
                        this.visibility = View.GONE
                    }
                }

                val maxCaptionWidth = dp(224)

                val statusLabel = TextView(this).apply {
                    text = statusText.take(42)
                    setTextColor(Color.parseColor("#6CEBFF"))
                    textSize = 10.5f
                    typeface = Typeface.DEFAULT_BOLD
                    maxLines = 1
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    maxWidth = maxCaptionWidth
                    visibility = if (statusText.isNotBlank()) View.VISIBLE else View.GONE
                }

                val userCaptionView = TextView(this).apply {
                    setTextColor(Color.parseColor("#8CF6FF"))
                    textSize = 12f
                    typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
                    maxLines = 3
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    maxWidth = maxCaptionWidth
                    setPadding(0, dp(3), 0, 0)
                    visibility = View.GONE
                }

                val jarvisCaptionView = TextView(this).apply {
                    setTextColor(Color.parseColor("#FFF8DC"))
                    textSize = 12f
                    typeface = Typeface.SANS_SERIF
                    maxLines = 6
                    ellipsize = android.text.TextUtils.TruncateAt.END
                    maxWidth = maxCaptionWidth
                    setPadding(0, dp(4), 0, 0)
                    visibility = View.GONE
                }

                captionCard.addView(statusLabel)
                captionCard.addView(userCaptionView)
                captionCard.addView(jarvisCaptionView)

                // Medium size (76dp) so the glowing Iron Man eyes & moving jaw/lips look vivid and awesome!
                val orbSize = dp(76)
                val orbView = AnimatedIronManOrbView(this).apply {
                    contentDescription = "Tap Animated Iron Man JARVIS Assistant"
                    setOrbAnimationState(
                        mode = if (isListeningNow) IronManOrbAnimMode.LISTENING else IronManOrbAnimMode.IDLE,
                        voiceLevel = if (isListeningNow) 0.35f else 0f
                    )
                }

                val captionParamsLeft = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.WRAP_CONTENT,
                    LinearLayout.LayoutParams.WRAP_CONTENT
                ).apply { marginEnd = dp(8) }
                val orbParams = LinearLayout.LayoutParams(orbSize, orbSize)

                isCaptionPlacedRightOfOrb = false
                rootRow.addView(captionCard, captionParamsLeft)
                rootRow.addView(orbView, orbParams)

                fun placeCaptionSide(placeOnRight: Boolean) {
                    if (isCaptionPlacedRightOfOrb == placeOnRight) return
                    isCaptionPlacedRightOfOrb = placeOnRight
                    rootRow.removeAllViews()
                    if (placeOnRight) {
                        val rightParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginStart = dp(8) }
                        rootRow.addView(orbView, orbParams)
                        rootRow.addView(captionCard, rightParams)
                    } else {
                        val leftParams = LinearLayout.LayoutParams(
                            LinearLayout.LayoutParams.WRAP_CONTENT,
                            LinearLayout.LayoutParams.WRAP_CONTENT
                        ).apply { marginEnd = dp(8) }
                        rootRow.addView(captionCard, leftParams)
                        rootRow.addView(orbView, orbParams)
                    }
                }

                val metrics = resources.displayMetrics
                val params = WindowManager.LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_ACCESSIBILITY_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                        WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
                    PixelFormat.TRANSLUCENT
                ).apply {
                    gravity = Gravity.TOP or Gravity.END
                    x = dp(8)
                    y = (metrics.heightPixels * 0.34f).toInt()
                }

                // Drag + Single-Tap (Zero-Beep Direct Mic Listen) + Long-Press (Turn Off Orb)
                var downRawX = 0f
                var downRawY = 0f
                var startX = 0
                var startY = 0
                var moved = false
                var longPressFired = false
                val longPressRunnable = Runnable {
                    longPressFired = true
                    FloatingIronManBridge.setContinuousConversationActive(false)
                    FloatingIronManMicService.stop(this@JarvisAccessibilityService)
                    agentStopCallback?.invoke()
                }

                orbView.setOnTouchListener { _, event ->
                    when (event.actionMasked) {
                        MotionEvent.ACTION_DOWN -> {
                            downRawX = event.rawX
                            downRawY = event.rawY
                            startX = params.x
                            startY = params.y
                            moved = false
                            longPressFired = false
                            mainHandler.postDelayed(longPressRunnable, 750L)
                            true
                        }
                        MotionEvent.ACTION_MOVE -> {
                            val dx = (downRawX - event.rawX).toInt() // Gravity.END -> invert X delta
                            val dy = (event.rawY - downRawY).toInt()
                            if (abs(dx) > dp(6) || abs(dy) > dp(6)) {
                                moved = true
                                mainHandler.removeCallbacks(longPressRunnable)
                            }
                            if (moved) {
                                params.x = (startX + dx).coerceIn(0, (metrics.widthPixels - orbSize).coerceAtLeast(0))
                                params.y = (startY + dy).coerceIn(dp(40), (metrics.heightPixels - orbSize - dp(40)).coerceAtLeast(dp(40)))
                                // Flip caption card to right side of orb if orb is dragged into left half of screen
                                val orbCenterFromRight = params.x + orbSize / 2
                                placeCaptionSide(orbCenterFromRight > metrics.widthPixels / 2)
                                runCatching { wm.updateViewLayout(rootRow, params) }
                            }
                            true
                        }
                        MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                            mainHandler.removeCallbacks(longPressRunnable)
                            if (!moved && !longPressFired && event.actionMasked == MotionEvent.ACTION_UP) {
                                val cb = agentVoiceCallback
                                if (cb != null) {
                                    cb.invoke()
                                } else {
                                    FloatingIronManMicService.toggleContinuousConversation(this@JarvisAccessibilityService)
                                }
                            }
                            true
                        }
                        else -> false
                    }
                }

                wm.addView(rootRow, params)
                agentStopBannerView = rootRow
                agentCaptionCard = captionCard
                agentCaptionBorder = captionBg
                agentStopStatusText = statusLabel
                agentUserCaptionText = userCaptionView
                agentJarvisCaptionText = jarvisCaptionView
                agentOrbButton = orbView
                scheduleCaptionAutoFade(keepVisible = isListeningNow, delayMs = 3_200L)

                // Drive 60fps Iron Man eyes twinkle, moving lips & Live Side Captions from FloatingIronManBridge
                orbVisualCollectJob?.cancel()
                orbVisualCollectJob = overlayScope.launch {
                    FloatingIronManBridge.visualState.collect { vis ->
                        val orb = agentOrbButton ?: return@collect
                        agentStopBannerView?.visibility = View.VISIBLE
                        orb.setOrbAnimationState(mode = vis.mode, voiceLevel = vis.voiceLevel)

                        val borderColor = when (vis.mode) {
                            IronManOrbAnimMode.LISTENING -> Color.parseColor("#00E676")
                            IronManOrbAnimMode.THINKING -> Color.parseColor("#00E5FF")
                            IronManOrbAnimMode.SPEAKING -> Color.parseColor("#FFD54F")
                            IronManOrbAnimMode.IDLE -> Color.parseColor("#00B8D4")
                        }
                        agentCaptionBorder?.setStroke(dp(1), borderColor)

                        val statusTextVal = vis.statusText.trim()
                        val userTextVal = vis.userTranscript.trim()
                        val jarvisTextVal = vis.jarvisReply.trim()

                        agentStopStatusText?.let { st ->
                            if (statusTextVal.isNotBlank()) {
                                st.text = statusTextVal.take(44)
                                st.setTextColor(borderColor)
                                st.visibility = View.VISIBLE
                            } else {
                                st.visibility = View.GONE
                            }
                        }

                        agentUserCaptionText?.let { uv ->
                            if (userTextVal.isNotBlank()) {
                                uv.text = "আপনি: $userTextVal"
                                uv.visibility = View.VISIBLE
                            } else {
                                uv.visibility = View.GONE
                            }
                        }

                        agentJarvisCaptionText?.let { jv ->
                            if (jarvisTextVal.isNotBlank()) {
                                jv.text = "JARVIS: $jarvisTextVal"
                                jv.visibility = View.VISIBLE
                            } else {
                                jv.visibility = View.GONE
                            }
                        }

                        val hasAnyCaption = statusTextVal.isNotBlank() ||
                            userTextVal.isNotBlank() ||
                            jarvisTextVal.isNotBlank()

                        agentCaptionCard?.visibility = if (hasAnyCaption) View.VISIBLE else View.GONE

                        if (hasAnyCaption) {
                            val isActiveMode = vis.mode == IronManOrbAnimMode.LISTENING ||
                                vis.mode == IronManOrbAnimMode.THINKING ||
                                vis.mode == IronManOrbAnimMode.SPEAKING
                            val fadeDelay = if (userTextVal.isNotBlank() || jarvisTextVal.isNotBlank()) {
                                9_500L
                            } else {
                                3_200L
                            }
                            scheduleCaptionAutoFade(keepVisible = isActiveMode, delayMs = fadeDelay)
                        }
                    }
                }
            } catch (t: Throwable) {
                Log.w(TAG, "Floating Animated Iron Man Orb could not attach: ${t.message}")
            }
        }
    }

    fun updatePilotOrbState(statusText: String, isListeningNow: Boolean) {
        if (agentStopBannerView == null) return
        mainHandler.post {
            updateFloatingOrbVisuals(statusText, isListeningNow)
        }
    }

    private fun updateFloatingOrbVisuals(statusText: String, isListeningNow: Boolean) {
        val currentBridge = FloatingIronManBridge.visualState.value
        val hasConversation = currentBridge.userTranscript.isNotBlank() || currentBridge.jarvisReply.isNotBlank()

        agentStopStatusText?.let { st ->
            if (statusText.isNotBlank()) {
                st.text = statusText.take(44)
                st.visibility = View.VISIBLE
            } else if (!hasConversation) {
                st.visibility = View.GONE
            }
        }
        if (statusText.isNotBlank() || hasConversation) {
            agentCaptionCard?.visibility = View.VISIBLE
        } else {
            agentCaptionCard?.visibility = View.GONE
        }
        agentOrbButton?.let { orb ->
            val targetMode = when {
                isListeningNow -> IronManOrbAnimMode.LISTENING
                currentBridge.mode == IronManOrbAnimMode.SPEAKING -> IronManOrbAnimMode.SPEAKING
                currentBridge.mode == IronManOrbAnimMode.THINKING -> IronManOrbAnimMode.THINKING
                else -> IronManOrbAnimMode.IDLE
            }
            orb.setOrbAnimationState(
                mode = targetMode,
                voiceLevel = if (isListeningNow) maxOf(currentBridge.voiceLevel, 0.35f) else currentBridge.voiceLevel
            )
        }
        scheduleCaptionAutoFade(
            keepVisible = isListeningNow ||
                currentBridge.mode == IronManOrbAnimMode.SPEAKING ||
                currentBridge.mode == IronManOrbAnimMode.THINKING,
            delayMs = if (hasConversation) 9_500L else 3_200L
        )
    }

    private fun scheduleCaptionAutoFade(keepVisible: Boolean, delayMs: Long = 3_200L) {
        agentOrbAutoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        agentOrbAutoHideRunnable = null
        if (!keepVisible) {
            val r = Runnable {
                agentCaptionCard?.visibility = View.GONE
            }
            agentOrbAutoHideRunnable = r
            mainHandler.postDelayed(r, delayMs)
        }
    }

    fun dismissAgentStopBannerSafely() {
        orbVisualCollectJob?.cancel()
        orbVisualCollectJob = null
        agentOrbAutoHideRunnable?.let { mainHandler.removeCallbacks(it) }
        agentOrbAutoHideRunnable = null
        FloatingIronManBridge.resetToIdle()
        val view = agentStopBannerView ?: return
        agentStopBannerView = null
        agentCaptionCard = null
        agentCaptionBorder = null
        agentStopStatusText = null
        agentUserCaptionText = null
        agentJarvisCaptionText = null
        agentOrbButton = null
        agentStopCallback = null
        agentVoiceCallback = null
        isCaptionPlacedRightOfOrb = false
        mainHandler.post {
            try {
                val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                wm?.removeViewImmediate(view)
            } catch (_: Throwable) {
                // Already detached
            }
        }
    }
}
