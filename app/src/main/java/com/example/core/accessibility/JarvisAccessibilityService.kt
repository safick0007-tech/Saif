package com.example.core.accessibility

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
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
import android.view.Display
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.ByteArrayOutputStream
import java.util.Locale
import kotlin.coroutines.resume
import kotlin.math.abs
import kotlin.math.max
import kotlin.math.roundToInt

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

    private var activeOverlayView: View? = null
    private var geminiLiveFloatingOverlay: com.example.core.screencast.GeminiLiveFloatingOverlay? = null

    @Volatile
    private var lastExternalSnapshotAtMs: Long = 0L

    override fun onServiceConnected() {
        super.onServiceConnected()
        Log.d(TAG, "JarvisAccessibilityService connected with Safety Shield & Direct Screenshot armed.")
        JarvisAccessibilityBridge.attachService(this)
        mainHandler.post {
            if (geminiLiveFloatingOverlay == null) {
                geminiLiveFloatingOverlay = com.example.core.screencast.GeminiLiveFloatingOverlay(this).apply {
                    startObserving()
                }
            }
        }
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
        geminiLiveFloatingOverlay?.destroy()
        geminiLiveFloatingOverlay = null
        Log.w(TAG, "JarvisAccessibilityService interrupted.")
    }

    override fun onDestroy() {
        dismissOverlaySafely()
        geminiLiveFloatingOverlay?.destroy()
        geminiLiveFloatingOverlay = null
        JarvisAccessibilityBridge.clearPendingWhatsAppAutoSend()
        JarvisAccessibilityBridge.clearPendingYouTubeAutoPlay()
        JarvisAccessibilityBridge.clearPendingScheduledAutoSend()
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
            SafeGlobalAction.QUICK_SETTINGS -> GLOBAL_ACTION_QUICK_SETTINGS
            SafeGlobalAction.LOCK_SCREEN -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                    GLOBAL_ACTION_LOCK_SCREEN
                } else {
                    return AccessibilityActionResult(false, "Lock screen requires Android 9 or newer.")
                }
            }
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
            "com.instagram.android:id/row_thread_composer_edittext",
            "com.google.android.youtube:id/search_edit_text",
            "com.android.chrome:id/url_bar",
            "com.android.vending:id/search_box_text_input"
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
     * Injects text reliably into ANY Android chat/text/search box:
     * 1) Focus + Click + ACTION_SET_TEXT (verifies snippet actually replaced old text)
     * 2) Automatic Clipboard + SelectAll + ACTION_PASTE fallback for Chrome/YouTube/WhatsApp/Facebook/WebViews.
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

        val sampleSnippet = text.trim().take(minOf(4, text.trim().length))
        val textActuallyApplied = if (setOk) {
            runCatching {
                node.refresh()
                val cur = node.text?.toString()?.trim().orEmpty()
                val stillHint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    node.isShowingHintText
                } else false
                !stillHint && (sampleSnippet.isEmpty() || cur.contains(sampleSnippet, ignoreCase = true))
            }.getOrDefault(true)
        } else {
            false
        }
        if (textActuallyApplied) return true

        // Fallback: Clipboard + ACTION_PASTE (100% reliable for Bengali/English across ChatGPT, WhatsApp, Instagram, YouTube, Facebook, Chrome!)
        return runCatching {
            val cm = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return false
            cm.setPrimaryClip(ClipData.newPlainText("JARVIS Text", text))
            runCatching { node.performAction(AccessibilityNodeInfo.ACTION_FOCUS) }
            node.refresh()
            val stillHint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                node.isShowingHintText
            } else false
            val curLen = if (stillHint) 0 else (node.text?.length ?: 0)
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
            geminiLiveFloatingOverlay?.setPausedForConfirmationGate(true)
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
        val view = activeOverlayView ?: run {
            geminiLiveFloatingOverlay?.setPausedForConfirmationGate(false)
            return
        }
        activeOverlayView = null
        mainHandler.post {
            try {
                val wm = getSystemService(Context.WINDOW_SERVICE) as? WindowManager
                wm?.removeViewImmediate(view)
            } catch (_: Exception) {
                // Already detached
            }
            geminiLiveFloatingOverlay?.setPausedForConfirmationGate(false)
        }
    }

    /**
     * Safety-shielded interactive UI element snapshot for Mark-LVII's In-App Task Agent.
     * Strictly skips banking/payment screens, password/PIN/OTP fields, and system bars.
     */
    fun captureInteractiveScreenElements(): com.example.core.appagent.InteractiveScreenSnapshot {
        val safety = reverifyForegroundSafety()
        if (safety.isBlocked) {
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
        // 0.028f sits right below the status bar so top-toolbar Search / Back / Menu icons (e.g. YouTube, Play Store, Chrome) are never clipped
        val topGuardPx = (metrics.heightPixels * 0.028f).toInt()
        val bottomGuardPx = (metrics.heightPixels * 0.965f).toInt()

        val elements = mutableListOf<com.example.core.appagent.ScreenUiElement>()
        val seenKeys = HashSet<String>()
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        val roots = if (rootPkg == "com.android.systemui") {
            getAllVisibleRootsIncludingSystem(root)
        } else {
            getSafeApplicationRoots(root)
        }
        roots.forEach { queue.addLast(it) }
        var visited = 0

        while (queue.isNotEmpty() && visited < 580 && elements.size < 65) {
            val node = queue.removeFirst()
            visited++

            val nodePkg = node.packageName?.toString().orEmpty()
            if (nodePkg == packageName) continue
            if (nodePkg == "com.android.systemui" && rootPkg != "com.android.systemui") continue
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
                    val hasClickableParent = !node.isClickable && findClickableAncestor(node) != null
                    val isClickable = node.isClickable || isEditable || isSwitch || hasClickableParent
                    val txt = node.text?.toString()?.trim().orEmpty()
                    val desc = node.contentDescription?.toString()?.trim().orEmpty()
                    val hint = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                        node.hintText?.toString()?.trim().orEmpty()
                    } else ""
                    val resourceFallback = if (isClickable) {
                        when {
                            viewIdLower.contains("search") -> "Search"
                            viewIdLower.contains("url") || viewIdLower.contains("omnibox") -> "Search or type web address"
                            viewIdLower.contains("send") -> "Send"
                            viewIdLower.contains("entry") || viewIdLower.contains("composer") || viewIdLower.contains("comment") -> "Message input"
                            else -> ""
                        }
                    } else ""
                    val label = when {
                        txt.isNotBlank() -> txt
                        desc.isNotBlank() -> desc
                        hint.isNotBlank() -> hint
                        resourceFallback.isNotBlank() -> resourceFallback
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
                            val lowerLbl = label.lowercase(Locale.ROOT)
                            val looksLikeInputTrigger = !isEditable && isClickable && (
                                lowerLbl.contains("search") ||
                                    lowerLbl.contains("what's on your mind") ||
                                    lowerLbl.contains("type a message") ||
                                    lowerLbl.contains("comment") ||
                                    lowerLbl.contains("write") ||
                                    lowerLbl.contains("address") ||
                                    lowerLbl.contains("সার্চ") ||
                                    lowerLbl.contains("খুঁজুন") ||
                                    lowerLbl.contains("লিখুন")
                                )
                            elements.add(
                                com.example.core.appagent.ScreenUiElement(
                                    id = elements.size,
                                    label = label,
                                    role = when {
                                        isEditable -> "Input"
                                        looksLikeInputTrigger -> "InputTrigger"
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

    private fun getSafeApplicationRoots(primaryRoot: AccessibilityNodeInfo? = runCatching { rootInActiveWindow }.getOrNull()): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        if (primaryRoot != null) roots.add(primaryRoot)
        runCatching {
            windows.forEach { win ->
                if (win.type == AccessibilityWindowInfo.TYPE_APPLICATION || win.type == AccessibilityWindowInfo.TYPE_ACCESSIBILITY_OVERLAY) {
                    val r = win.root ?: return@forEach
                    val pkg = r.packageName?.toString().orEmpty()
                    if (pkg.isNotBlank() && pkg != "com.android.systemui" && pkg != packageName && r != primaryRoot) {
                        roots.add(r)
                    }
                }
            }
        }
        return roots
    }

    private fun getAllVisibleRootsIncludingSystem(primaryRoot: AccessibilityNodeInfo? = runCatching { rootInActiveWindow }.getOrNull()): List<AccessibilityNodeInfo> {
        val roots = mutableListOf<AccessibilityNodeInfo>()
        if (primaryRoot != null) roots.add(primaryRoot)
        runCatching {
            windows.forEach { win ->
                val r = win.root ?: return@forEach
                val pkg = r.packageName?.toString().orEmpty()
                if (pkg.isNotBlank() && pkg != packageName && r != primaryRoot) {
                    roots.add(r)
                }
            }
        }
        return roots
    }

    suspend fun executeClearRamRecents(): AccessibilityActionResult {
        val opened = withContext(Dispatchers.Main) {
            runCatching { performGlobalAction(GLOBAL_ACTION_RECENTS) }.getOrDefault(false)
        }
        if (!opened) {
            return AccessibilityActionResult(false, "রিসেন্ট স্ক্রিন খোলা যায়নি")
        }
        kotlinx.coroutines.delay(580L)

        val clearIds = listOf(
            "com.android.systemui:id/clearAnimView",
            "com.android.systemui:id/clear_all_recents",
            "com.android.systemui:id/clear_all",
            "com.android.systemui:id/btn_clear_all",
            "com.mi.android.globallauncher:id/clearAnimView",
            "com.miui.home:id/clearAnimView",
            "com.sec.android.app.launcher:id/clear_all",
            "com.android.launcher3:id/clear_all"
        )
        val clearKeywords = listOf(
            "clear all", "close all", "clean up", "free up", "clear memory",
            "সব মুছুন", "সব বন্ধ করুন", "পরিষ্কার"
        )

        val clicked = withContext(Dispatchers.Main) {
            val roots = getAllVisibleRootsIncludingSystem()
            // 1. Try known MIUI / Android Recents Clear button IDs
            for (r in roots) {
                for (resId in clearIds) {
                    val found = runCatching { r.findAccessibilityNodeInfosByViewId(resId) }.getOrNull()
                    val target = found?.firstOrNull { it.isVisibleToUser && it.isEnabled }
                    if (target != null) {
                        val clk = findClickableAncestor(target) ?: target
                        if (runCatching { clk.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
                            return@withContext true
                        }
                        val rect = android.graphics.Rect()
                        target.getBoundsInScreen(rect)
                        if (rect.width() > 4 && rect.height() > 4 &&
                            executeTapAtCoordinate(rect.centerX(), rect.centerY()).success
                        ) {
                            return@withContext true
                        }
                    }
                }
            }
            // 2. Try matching label/contentDescription ("Clear all", "Close all", "সব মুছুন", "X")
            for (r in roots) {
                for (kw in clearKeywords) {
                    val m = findMatchingNode(r, kw)?.node
                    if (m != null && m.isVisibleToUser) {
                        val clk = findClickableAncestor(m) ?: m
                        if (runCatching { clk.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
                            return@withContext true
                        }
                        val rect = android.graphics.Rect()
                        m.getBoundsInScreen(rect)
                        if (rect.width() > 4 && rect.height() > 4 &&
                            executeTapAtCoordinate(rect.centerX(), rect.centerY()).success
                        ) {
                            return@withContext true
                        }
                    }
                }
            }
            // 3. Fallback: isolated bottom-center clickable Clear/X button in MIUI/Android Recents (center 36%..64%, bottom 76%..94%)
            val metrics = resources.displayMetrics
            val minX = (metrics.widthPixels * 0.36f).toInt()
            val maxX = (metrics.widthPixels * 0.64f).toInt()
            val minY = (metrics.heightPixels * 0.76f).toInt()
            val maxY = (metrics.heightPixels * 0.94f).toInt()
            val queue = ArrayDeque<AccessibilityNodeInfo>()
            roots.forEach { queue.addLast(it) }
            var visited = 0
            while (queue.isNotEmpty() && visited < 380) {
                val n = queue.removeFirst()
                visited++
                if (n.isVisibleToUser && n.isEnabled && n.isClickable) {
                    val rect = android.graphics.Rect()
                    n.getBoundsInScreen(rect)
                    if (rect.centerX() in minX..maxX && rect.centerY() in minY..maxY &&
                        rect.width() in 48..280 && rect.height() in 48..220
                    ) {
                        if (runCatching { n.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
                            return@withContext true
                        }
                    }
                }
                for (i in 0 until n.childCount) {
                    n.getChild(i)?.let { queue.addLast(it) }
                }
            }
            false
        }

        kotlinx.coroutines.delay(350L)
        if (!clicked) {
            withContext(Dispatchers.Main) {
                runCatching { performGlobalAction(GLOBAL_ACTION_HOME) }
            }
        }
        return AccessibilityActionResult(
            success = clicked,
            message = if (clicked) "র‍্যাম ও ব্যাকগ্রাউন্ড অ্যাপ ক্লিয়ার করা হয়েছে" else "রিসেন্ট স্ক্রিনে কোনো রানিং অ্যাপ পাওয়া যায়নি বা ক্লিয়ার বাটন মেলেনি"
        )
    }

    suspend fun executeClearAllNotifications(): AccessibilityActionResult {
        val listenerCleared = com.example.core.notifications.JarvisNotificationListenerService.clearAllCancelableNotifications()
        val opened = withContext(Dispatchers.Main) {
            runCatching { performGlobalAction(GLOBAL_ACTION_NOTIFICATIONS) }.getOrDefault(false)
        }
        if (!opened) {
            return if (listenerCleared) {
                AccessibilityActionResult(true, "সব নোটিফিকেশন ক্লিয়ার করা হয়েছে")
            } else {
                AccessibilityActionResult(false, "নোটিফিকেশন প্যানেল খোলা যায়নি")
            }
        }
        kotlinx.coroutines.delay(560L)

        val clearIds = listOf(
            "com.android.systemui:id/dismiss_view",
            "com.android.systemui:id/clear_all",
            "com.android.systemui:id/notification_clear_all",
            "com.android.systemui:id/clear_notifications",
            "com.android.systemui:id/clear_all_notifications"
        )
        val clearKeywords = listOf(
            "clear all", "dismiss all", "clear notifications", "সব মুছুন", "পরিষ্কার", "clear"
        )

        val uiCleared = withContext(Dispatchers.Main) {
            val roots = getAllVisibleRootsIncludingSystem()
            for (r in roots) {
                for (resId in clearIds) {
                    val found = runCatching { r.findAccessibilityNodeInfosByViewId(resId) }.getOrNull()
                    val target = found?.firstOrNull { it.isVisibleToUser && it.isEnabled }
                    if (target != null) {
                        val clk = findClickableAncestor(target) ?: target
                        if (runCatching { clk.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
                            return@withContext true
                        }
                        val rect = android.graphics.Rect()
                        target.getBoundsInScreen(rect)
                        if (rect.width() > 4 && rect.height() > 4 &&
                            executeTapAtCoordinate(rect.centerX(), rect.centerY()).success
                        ) {
                            return@withContext true
                        }
                    }
                }
            }
            for (r in roots) {
                for (kw in clearKeywords) {
                    val m = findMatchingNode(r, kw)?.node
                    if (m != null && m.isVisibleToUser) {
                        val clk = findClickableAncestor(m) ?: m
                        if (runCatching { clk.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
                            return@withContext true
                        }
                    }
                }
            }
            false
        }

        kotlinx.coroutines.delay(350L)
        withContext(Dispatchers.Main) {
            val fgPkg = getActiveForegroundPackageName()
            if (fgPkg == "com.android.systemui") {
                runCatching { performGlobalAction(GLOBAL_ACTION_BACK) }
            }
        }

        val ok = listenerCleared || uiCleared
        return AccessibilityActionResult(
            success = ok,
            message = if (ok) "সব নোটিফিকেশন ক্লিয়ার করা হয়েছে" else "নোটিফিকেশন প্যানেলে ক্লিয়ার করার মতো কোনো নোটিফিকেশন নেই"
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

    fun executeLongPressAtCoordinate(x: Int, y: Int, holdMs: Long = 620L): AccessibilityActionResult {
        val safety = reverifyForegroundSafety()
        if (safety.isBlocked) {
            return AccessibilityActionResult(false, safety.reason)
        }
        return try {
            val metrics = resources.displayMetrics
            val safeX = x.coerceIn(4, (metrics.widthPixels - 4).coerceAtLeast(4)).toFloat()
            val safeY = y.coerceIn(4, (metrics.heightPixels - 4).coerceAtLeast(4)).toFloat()
            val path = Path().apply { moveTo(safeX, safeY) }
            val stroke = GestureDescription.StrokeDescription(path, 0L, holdMs.coerceIn(480L, 1_500L))
            val gesture = GestureDescription.Builder().addStroke(stroke).build()
            val ok = dispatchGesture(gesture, null, null)
            AccessibilityActionResult(ok, if (ok) "Long pressed ($x, $y)" else "Long press failed")
        } catch (t: Throwable) {
            Log.w(TAG, "Coordinate long-press failed safely: ${t.message}")
            AccessibilityActionResult(false, "Long press error: ${t.localizedMessage}")
        }
    }

    fun performClickAtNodeNear(x: Int, y: Int): Boolean {
        val safety = reverifyForegroundSafety()
        if (safety.isBlocked) return false
        val fgPkg = getActiveForegroundPackageName()
        val roots = if (fgPkg == "com.android.systemui") {
            getAllVisibleRootsIncludingSystem()
        } else {
            getSafeApplicationRoots()
        }
        if (roots.isEmpty()) return false

        var bestNode: AccessibilityNodeInfo? = null
        var bestArea = Int.MAX_VALUE
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        roots.forEach { queue.addLast(it) }
        var visited = 0
        while (queue.isNotEmpty() && visited < 420) {
            val n = queue.removeFirst()
            visited++
            if (n.isPassword || !n.isVisibleToUser || !n.isEnabled) continue
            if (n.isClickable) {
                val rect = android.graphics.Rect()
                n.getBoundsInScreen(rect)
                if (rect.contains(x, y)) {
                    val area = rect.width() * rect.height()
                    if (area in 1 until bestArea) {
                        bestArea = area
                        bestNode = n
                    }
                }
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return bestNode?.let { runCatching { it.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false) } ?: false
    }

    fun hasVisibleEditableNode(): Boolean {
        val roots = getSafeApplicationRoots()
        if (roots.isEmpty()) return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        roots.forEach { queue.addLast(it) }
        var visited = 0
        while (queue.isNotEmpty() && visited < 320) {
            val n = queue.removeFirst()
            visited++
            if (n.isPassword) continue
            val isEd = n.isEditable || n.className?.toString()?.contains("EditText", ignoreCase = true) == true
            if (isEd && n.isVisibleToUser && n.isEnabled) return true
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return false
    }

    fun hasVisibleEditableNear(x: Int, y: Int): Boolean {
        if (x < 0 || y < 0) return false
        val roots = getSafeApplicationRoots()
        if (roots.isEmpty()) return false
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        roots.forEach { queue.addLast(it) }
        var visited = 0
        while (queue.isNotEmpty() && visited < 320) {
            val n = queue.removeFirst()
            visited++
            if (n.isPassword) continue
            val isEd = n.isEditable || n.className?.toString()?.contains("EditText", ignoreCase = true) == true
            if (isEd && n.isVisibleToUser && n.isEnabled) {
                val rect = android.graphics.Rect()
                n.getBoundsInScreen(rect)
                if (rect.contains(x, y)) return true
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.addLast(it) }
            }
        }
        return false
    }

    private fun findKnownSendOrPostButton(root: AccessibilityNodeInfo): AccessibilityNodeInfo? {
        val knownSendIds = listOf(
            "com.whatsapp:id/send",
            "com.whatsapp.w4b:id/send",
            "com.facebook.orca:id/send_button",
            "com.facebook.orca:id/composer_send_button",
            "com.instagram.android:id/row_thread_composer_button_send",
            "org.telegram.messenger:id/chat_send_button",
            "com.openai.chatgpt:id/send_button",
            "com.google.android.apps.bard:id/send_button"
        )
        for (resId in knownSendIds) {
            val found = runCatching { root.findAccessibilityNodeInfosByViewId(resId) }.getOrNull()
            val ready = found?.firstOrNull { it.isVisibleToUser && it.isEnabled && !it.isPassword }
            if (ready != null) return ready
        }
        val labelMatch = findMatchingNode(root, "Send prompt")?.node
            ?: findMatchingNode(root, "Send message")?.node
            ?: findMatchingNode(root, "Send")?.node
            ?: findMatchingNode(root, "পাঠান")?.node
            ?: findMatchingNode(root, "প্রম্পট পাঠান")?.node
            ?: findMatchingNode(root, "মেসেজ পাঠান")?.node
            ?: findMatchingNode(root, "Post")?.node
            ?: findMatchingNode(root, "পোস্ট")?.node
            ?: findMatchingNode(root, "Submit")?.node
        return labelMatch?.let { findClickableAncestor(it) }?.takeIf { it.isVisibleToUser && it.isEnabled && !it.isPassword }
    }

    fun executeSubmitInputAction(queryHint: String = ""): Boolean {
        val roots = getSafeApplicationRoots()
        val root = roots.firstOrNull() ?: return false
        for (r in roots) {
            val sendOrPost = findKnownSendOrPostButton(r)
            if (sendOrPost != null) {
                if (runCatching { sendOrPost.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
                    return true
                }
            }
        }
        val activeEdit = runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }
            .getOrNull()
            ?.takeIf { !it.isPassword && it.isEnabled && (it.isEditable || it.className?.toString()?.contains("EditText", true) == true) }
            ?: findFirstEditableNode(root)
        if (activeEdit != null && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            val imeOk = runCatching {
                activeEdit.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
            }.getOrDefault(false)
            if (imeOk) return true
        }
        for (r in roots) {
            val submitBtn = findMatchingNode(r, "Search")?.node
                ?: findMatchingNode(r, "সার্চ")?.node
                ?: findMatchingNode(r, "Go")?.node
                ?: findMatchingNode(r, "Done")?.node
                ?: findMatchingNode(r, "Submit")?.node
                ?: queryHint.takeIf { it.isNotBlank() }?.let { findMatchingNode(r, it)?.node }
            val clickableSubmit = submitBtn?.let { findClickableAncestor(it) }
            if (clickableSubmit != null && clickableSubmit.isEnabled && !clickableSubmit.isPassword) {
                if (runCatching { clickableSubmit.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)) {
                    return true
                }
            }
        }
        return false
    }

    fun executeTypeIntoEditableNear(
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

        val roots = getSafeApplicationRoots()
        val root = roots.firstOrNull()
            ?: return AccessibilityActionResult(false, "No active window")

        var targetNode: AccessibilityNodeInfo? = null
        var bestDistSq = Long.MAX_VALUE

        // 1. Prefer editable node closest to tapped coordinates (x, y) across all active app windows
        val queue = ArrayDeque<AccessibilityNodeInfo>()
        roots.forEach { queue.addLast(it) }
        var visited = 0
        while (queue.isNotEmpty() && visited < 440) {
            val n = queue.removeFirst()
            visited++
            if (n.isPassword) continue
            val isEd = n.isEditable || n.className?.toString()?.contains("EditText", ignoreCase = true) == true
            if (isEd && n.isVisibleToUser && n.isEnabled) {
                val rect = android.graphics.Rect()
                n.getBoundsInScreen(rect)
                val dx = (rect.centerX() - x).toLong()
                val dy = (rect.centerY() - y).toLong()
                val distSq = dx * dx + dy * dy
                if (rect.contains(x, y)) {
                    targetNode = n
                    bestDistSq = 0L
                    break
                }
                if (distSq < bestDistSq) {
                    bestDistSq = distSq
                    targetNode = n
                }
            }
            for (i in 0 until n.childCount) {
                n.getChild(i)?.let { queue.addLast(it) }
            }
        }

        // 2. If distance is far or nothing matched near tap, check current focused input or chat/search composer
        val node = if (targetNode != null && (bestDistSq <= 320L * 320L || x < 0 || y < 0)) {
            targetNode
        } else {
            runCatching { root.findFocus(AccessibilityNodeInfo.FOCUS_INPUT) }
                .getOrNull()
                ?.takeIf { !it.isPassword && it.isEnabled && (it.isEditable || it.className?.toString()?.contains("EditText", true) == true) }
                ?: targetNode
                ?: findBestMessageInputNode(root)
        } ?: return AccessibilityActionResult(false, "No editable field found")

        if (node.isPassword) {
            return AccessibilityActionResult(false, "Password field blocked by Safety Shield")
        }

        val typed = injectTextIntoEditableNode(node, text)

        if (typed && submitSearch) {
            val freshRoots = getSafeApplicationRoots()
            var submitted = false
            // Check explicit Send / Post buttons FIRST (prevents inserting newline in WhatsApp/Instagram/Facebook comments!)
            for (r in freshRoots) {
                val sendOrPost = findKnownSendOrPostButton(r)
                if (sendOrPost != null) {
                    submitted = runCatching { sendOrPost.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
                    if (submitted) break
                }
            }
            if (!submitted && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                submitted = runCatching {
                    node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                }.getOrDefault(false)
            }
            if (!submitted) {
                for (r in freshRoots) {
                    val submitBtn = findMatchingNode(r, "Search")?.node
                        ?: findMatchingNode(r, "সার্চ")?.node
                        ?: findMatchingNode(r, "Go")?.node
                        ?: findMatchingNode(r, "Done")?.node
                        ?: findMatchingNode(r, "Submit")?.node
                        ?: findMatchingNode(r, text)?.node
                    val clickableSubmit = submitBtn?.let { findClickableAncestor(it) }
                    if (clickableSubmit != null && clickableSubmit.isEnabled && !clickableSubmit.isPassword) {
                        submitted = runCatching { clickableSubmit.performAction(AccessibilityNodeInfo.ACTION_CLICK) }.getOrDefault(false)
                        if (submitted) break
                    }
                }
            }
        }
        return AccessibilityActionResult(typed, if (typed) "Typed '$text'" else "Could not type text")
    }

    fun launchActivityIntent(intent: Intent): Boolean {
        return runCatching {
            val launchIntent = Intent(intent).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            startActivity(launchIntent)
            true
        }.getOrElse {
            Log.w(TAG, "Accessibility startActivity failed: ${it.message}")
            false
        }
    }

    fun executeFocusAndTypeAtElement(
        x: Int,
        y: Int,
        text: String,
        submitSearch: Boolean
    ): AccessibilityActionResult {
        executeTapAtCoordinate(x, y)
        return executeTypeIntoEditableNear(x, y, text, submitSearch)
    }

    /**
     * Captures the REAL full phone screen via Android 11+ `AccessibilityService.takeScreenshot()`.
     * Works across WhatsApp, YouTube, Facebook, Chrome, Home Screen, etc. with ZERO black screens
     * and ZERO recurring MediaProjection permission dialogs!
     * Strictly blocked on Banking/UPI/Password screens via Safety Shield.
     */
    suspend fun captureRealScreenJpeg(maxDimPx: Int = 960): Triple<ByteArray?, Int, Int> {
        val metrics = resources.displayMetrics
        val screenW = metrics.widthPixels.coerceAtLeast(360)
        val screenH = metrics.heightPixels.coerceAtLeast(640)

        // Strict Safety Shield check BEFORE touching pixels
        val safety = withContext(Dispatchers.Main) { reverifyForegroundSafety() }
        if (safety.isBlocked || safetyShieldPaused) {
            return Triple(null, screenW, screenH)
        }
        val fgLower = getActiveForegroundPackageName().lowercase(Locale.ROOT)
        if (fgLower in AccessibilitySafetyShield.WHATSAPP_PACKAGES &&
            withContext(Dispatchers.Main) { detectWhatsAppPaymentInHeader() }
        ) {
            withContext(Dispatchers.Main) {
                engageSafetyShield(AccessibilitySafetyShield.FINANCIAL_SHIELD_STATUS)
            }
            return Triple(null, screenW, screenH)
        }

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            return Triple(null, screenW, screenH)
        }

        val capturedBitmap: Bitmap? = withTimeoutOrNull(2_200L) {
            suspendCancellableCoroutine { cont ->
                try {
                    takeScreenshot(
                        Display.DEFAULT_DISPLAY,
                        mainExecutor,
                        object : TakeScreenshotCallback {
                            override fun onSuccess(screenshot: ScreenshotResult) {
                                var softwareBmp: Bitmap? = null
                                try {
                                    val hwBuf = screenshot.hardwareBuffer
                                    val cs = screenshot.colorSpace
                                    try {
                                        val wrapped = Bitmap.wrapHardwareBuffer(hwBuf, cs)
                                        if (wrapped != null) {
                                            softwareBmp = wrapped.copy(Bitmap.Config.ARGB_8888, false)
                                            wrapped.recycle()
                                        }
                                    } finally {
                                        hwBuf.close()
                                    }
                                } catch (t: Throwable) {
                                    Log.w(TAG, "HardwareBuffer screenshot wrap error: ${t.message}")
                                }
                                if (cont.isActive) cont.resume(softwareBmp)
                            }

                            override fun onFailure(errorCode: Int) {
                                Log.w(TAG, "Accessibility takeScreenshot failed with code=$errorCode")
                                if (cont.isActive) cont.resume(null)
                            }
                        }
                    )
                } catch (t: Throwable) {
                    Log.w(TAG, "takeScreenshot threw: ${t.message}")
                    if (cont.isActive) cont.resume(null)
                }
            }
        }

        if (capturedBitmap == null) {
            return Triple(null, screenW, screenH)
        }

        val jpegBytes = withContext(Dispatchers.Default) {
            try {
                val bw = capturedBitmap.width.coerceAtLeast(1)
                val bh = capturedBitmap.height.coerceAtLeast(1)
                val longest = max(bw, bh)
                val finalBmp = if (longest > maxDimPx) {
                    val scale = maxDimPx.toFloat() / longest.toFloat()
                    val tw = (bw * scale).roundToInt().coerceAtLeast(1)
                    val th = (bh * scale).roundToInt().coerceAtLeast(1)
                    Bitmap.createScaledBitmap(capturedBitmap, tw, th, true)
                } else {
                    capturedBitmap
                }
                val out = ByteArrayOutputStream(48_576)
                finalBmp.compress(Bitmap.CompressFormat.JPEG, 70, out)
                if (finalBmp !== capturedBitmap) {
                    finalBmp.recycle()
                }
                out.toByteArray()
            } catch (t: Throwable) {
                Log.w(TAG, "JPEG encode error: ${t.message}")
                null
            } finally {
                runCatching { capturedBitmap.recycle() }
            }
        }

        return Triple(jpegBytes?.takeIf { it.isNotEmpty() }, screenW, screenH)
    }

}
