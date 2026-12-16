package com.example.core.screencast

import android.util.Log
import com.example.core.DeviceActionsController
import com.example.core.RingerModeTarget
import com.example.core.accessibility.AccessibilitySafetyShield
import com.example.core.accessibility.JarvisAccessibilityBridge
import com.example.core.accessibility.SafeGestureDirection
import com.example.core.accessibility.SafeGlobalAction
import com.example.core.appagent.InteractiveScreenSnapshot
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

private const val MASTER_TAG = "AiMasterScreenCtrl"

data class AiMasterActionStep(
    val type: String,
    val appName: String = "",
    val elementId: Int = -1,
    val x: Int = -1,
    val y: Int = -1,
    val text: String = "",
    val submit: Boolean = false,
    val direction: String = "",
    val urlOrQuery: String = ""
)

/**
 * Accessibility & Device Execution Engine for **Live with JARVIS (AI Master)**.
 *
 * Supplies Gemini Multimodal Live (`LiveWithJarvisService`) with:
 * 1. OpenAPI tool declarations (`get_screen_elements`, `perform_phone_action`, `end_live_session`).
 * 2. Instant Safety-Shield-verified Accessibility UI snapshots & visible text reading.
 * 3. Direct multi-app execution (`OPEN_APP`, `YOUTUBE_PLAY`, `WEB_SEARCH`, `TAP_ELEMENT`,
 *    `TAP_TEXT`, `TAP_COORDINATE`, `TYPE_TEXT`, `SCROLL`, `GLOBAL_ACTION`, `FLASHLIGHT`).
 */
class AiMasterScreenController(
    private val deviceActions: DeviceActionsController
) {
    private var latestSnapshot: InteractiveScreenSnapshot = InteractiveScreenSnapshot(success = false)

    fun buildLiveToolDeclarations(): JSONArray {
        val getScreenDecl = JSONObject().apply {
            put("name", "get_screen_elements")
            put(
                "description",
                "Reads the current foreground app's clickable buttons, input fields, scrollable areas with their exact #id and (x,y) coordinates plus visible screen text. Always call this before tapping or typing inside an app."
            )
            put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put("properties", JSONObject())
            )
        }

        val actionProps = JSONObject().apply {
            put(
                "type",
                JSONObject()
                    .put("type", "STRING")
                    .put(
                        "description",
                        "One of: OPEN_APP, YOUTUBE_SEARCH, YOUTUBE_PLAY, WEB_SEARCH, OPEN_URL, TAP_ELEMENT, TAP_TEXT, TAP_COORDINATE, LONG_PRESS_ELEMENT, LONG_PRESS_COORDINATE, TYPE_TEXT, SCROLL, GLOBAL_ACTION, CLEAR_RAM, CLEAR_NOTIFICATIONS, TAKE_SCREENSHOT, VOLUME_UP, VOLUME_DOWN, VOLUME_MUTE, RINGER_MODE, WIFI_SETTINGS, BLUETOOTH_SETTINGS, SYSTEM_SETTINGS, FLASHLIGHT_ON, FLASHLIGHT_OFF, OPEN_ACCESSIBILITY_SETTINGS"
                    )
            )
            put(
                "appName",
                JSONObject().put("type", "STRING").put("description", "App name for OPEN_APP (e.g. WhatsApp, YouTube, Facebook, Chrome, Play Store) or target for SYSTEM_SETTINGS (wifi, bluetooth, display, brightness, sound, settings)")
            )
            put(
                "elementId",
                JSONObject().put("type", "INTEGER").put("description", "Element #id returned by get_screen_elements")
            )
            put(
                "x",
                JSONObject().put("type", "INTEGER").put("description", "Screen X coordinate in pixels")
            )
            put(
                "y",
                JSONObject().put("type", "INTEGER").put("description", "Screen Y coordinate in pixels")
            )
            put(
                "text",
                JSONObject().put("type", "STRING").put("description", "Exact button label for TAP_TEXT or full text to write for TYPE_TEXT")
            )
            put(
                "submit",
                JSONObject().put("type", "BOOLEAN").put("description", "Whether to press Search/Send/Post/Enter after TYPE_TEXT")
            )
            put(
                "direction",
                JSONObject().put("type", "STRING").put(
                    "description",
                    "For SCROLL: DOWN, UP, RIGHT (go to the RIGHT home screen page / next tab), LEFT (go to the LEFT home screen page / previous tab). For GLOBAL_ACTION: BACK, HOME, RECENTS, NOTIFICATIONS, QUICK_SETTINGS, LOCK_SCREEN, SCREENSHOT. For RINGER_MODE: SILENT, VIBRATE, NORMAL"
                )
            )
            put(
                "urlOrQuery",
                JSONObject().put("type", "STRING").put("description", "Search query for YOUTUBE_SEARCH, YOUTUBE_PLAY, or WEB_SEARCH, or https URL for OPEN_URL")
            )
        }

        val performActionDecl = JSONObject().apply {
            put("name", "perform_phone_action")
                    .put(
                        "description",
                        "Executes a real Android phone action (open an app, tap or long-press ANY screen item, type/search inside ANY app, scroll/swipe Home Screen pages left or right, go back/home/quick settings/lock screen, clear RAM/recents, clear all notifications, screenshot, volume, ringer mode, Wi-Fi/Bluetooth/System settings, YouTube, web search, flashlight) ONLY when the user explicitly requests that action."
                    )
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "OBJECT")
                            .put("properties", actionProps)
                            .put("required", JSONArray().put("type"))
                    )
            }

        val endLiveDecl = JSONObject().apply {
            put("name", "end_live_session")
            put(
                "description",
                "Ends the Live with JARVIS session ONLY when the user clearly says 'Stop', 'End live', 'লাইভ বন্ধ করো', or asks to terminate the live call."
            )
            put(
                "parameters",
                JSONObject()
                    .put("type", "OBJECT")
                    .put("properties", JSONObject())
            )
        }

        return JSONArray()
            .put(getScreenDecl)
            .put(performActionDecl)
            .put(endLiveDecl)
    }

    suspend fun readScreenDetailsJson(
        maxElements: Int = 60,
        maxTextChars: Int = 2_600
    ): JSONObject = withContext(Dispatchers.IO) {
        val a11yState = JarvisAccessibilityBridge.state.value
        val fgPkg = JarvisAccessibilityBridge.getForegroundPackageName()
        val excluded = JarvisAccessibilityBridge.userExcludedPackages.value
        val shield = AccessibilitySafetyShield.evaluatePackage(fgPkg, null, excluded)

        if (a11yState.safetyShieldActive || shield.isBlocked) {
            return@withContext JSONObject()
                .put("blockedBySafetyShield", true)
                .put("message", "Safety Shield is active on banking/payment/password screens. Never interact.")
        }

        if (!a11yState.isOperational) {
            return@withContext JSONObject()
                .put("accessibilityEnabled", false)
                .put("foregroundPackage", fgPkg)
                .put("message", "Accessibility service is currently disabled on this phone. Only OPEN_APP, YOUTUBE_PLAY, WEB_SEARCH, OPEN_URL, FLASHLIGHT work.")
        }

        val snapshot = runCatching { JarvisAccessibilityBridge.captureInteractiveScreenElements() }
            .getOrElse { InteractiveScreenSnapshot(success = false, packageName = fgPkg) }
        latestSnapshot = snapshot

        val visibleText = runCatching { JarvisAccessibilityBridge.captureVisibleScreenText().extractedText }
            .getOrDefault("")

        val elementsArr = JSONArray()
        snapshot.elements.take(maxElements).forEach { el ->
            elementsArr.put(
                JSONObject()
                    .put("id", el.id)
                    .put("role", el.role)
                    .put("label", el.label.take(75))
                    .put("x", el.centerX)
                    .put("y", el.centerY)
                    .put("clickable", el.clickable)
                    .put("editable", el.editable)
                    .put("scrollable", el.scrollable)
            )
        }

        JSONObject()
            .put("accessibilityEnabled", true)
            .put("foregroundPackage", fgPkg.ifBlank { snapshot.packageName })
            .put("visibleText", visibleText.take(maxTextChars))
            .put("elements", elementsArr)
    }

    suspend fun executeToolAction(step: AiMasterActionStep): JSONObject = withContext(Dispatchers.IO) {
        if (step.type.equals("OPEN_ACCESSIBILITY_SETTINGS", ignoreCase = true)) {
            deviceActions.openSystemSettings("accessibility")
            return@withContext JSONObject()
                .put("success", true)
                .put("summary", "Accessibility সেটিংস খোলা হয়েছে")
        }

        val a11yState = JarvisAccessibilityBridge.state.value
        val fgPkg = JarvisAccessibilityBridge.getForegroundPackageName()
        val excluded = JarvisAccessibilityBridge.userExcludedPackages.value
        val shield = AccessibilitySafetyShield.evaluatePackage(fgPkg, null, excluded)
        if (a11yState.safetyShieldActive || shield.isBlocked) {
            return@withContext JSONObject()
                .put("success", false)
                .put("summary", "সেফটি শিল্ড সক্রিয়")
                .put("reason", "Blocked on banking/payment/password screen")
        }

        if (latestSnapshot.elements.isEmpty() && a11yState.isOperational) {
            latestSnapshot = runCatching { JarvisAccessibilityBridge.captureInteractiveScreenElements() }
                .getOrElse { InteractiveScreenSnapshot(success = false) }
        }

        val outcome = executeSingleMasterAction(step, latestSnapshot)
        // Clear snapshot after navigation/input-submit/system clear so next step refreshes cleanly
        if (step.type.uppercase(Locale.ROOT) in setOf(
                "OPEN_APP", "TAP_ELEMENT", "TAP_TEXT", "TAP_COORDINATE",
                "LONG_PRESS_ELEMENT", "LONG_PRESS_COORDINATE",
                "SCROLL", "GLOBAL_ACTION", "TYPE_TEXT", "CLEAR_RAM", "CLEAR_NOTIFICATIONS"
            )
        ) {
            latestSnapshot = InteractiveScreenSnapshot(success = false)
        }
        Log.d(MASTER_TAG, "Tool action ${step.type} -> $outcome")
        JSONObject()
            .put("success", outcome.isNotBlank() && !outcome.contains("ব্যর্থ") && !outcome.contains("পাওয়া যায়নি"))
            .put("summary", outcome.ifBlank { "Action skipped or unsupported" })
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
            "YOUTUBE_SEARCH" -> {
                val q = act.urlOrQuery.ifBlank { act.text }.trim()
                if (q.isBlank()) return ""
                val res = deviceActions.openYouTubeSearch(q)
                if (res.success) "YouTube সার্চ: $q" else "YouTube সার্চ চালু হয়নি"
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
                    val res = JarvisAccessibilityBridge.tapElementWithFallback(elem.centerX, elem.centerY, elem.label)
                    if (res.success) "ট্যাপ: ${elem.label.take(20)}" else "ট্যাপ ব্যর্থ"
                } else if (act.text.isNotBlank()) {
                    val res = JarvisAccessibilityBridge.clickByText(act.text, confirmedByUser = false, useOverlayPrompt = true)
                    if (res.success) "ট্যাপ: ${act.text.take(20)}" else "বাটন পাওয়া যায়নি"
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
            "LONG_PRESS_ELEMENT" -> {
                val elem = snapshot.elements.firstOrNull { it.id == act.elementId }
                if (elem != null) {
                    val res = JarvisAccessibilityBridge.longPressAtCoordinate(elem.centerX, elem.centerY)
                    if (res.success) "লং প্রেস: ${elem.label.take(20)}" else "লং প্রেস ব্যর্থ"
                } else if (act.x >= 0 && act.y >= 0) {
                    val res = JarvisAccessibilityBridge.longPressAtCoordinate(act.x, act.y)
                    if (res.success) "লং প্রেস (${act.x}, ${act.y})" else "লং প্রেস ব্যর্থ"
                } else {
                    ""
                }
            }
            "LONG_PRESS_COORDINATE" -> {
                if (act.x >= 0 && act.y >= 0) {
                    val res = JarvisAccessibilityBridge.longPressAtCoordinate(act.x, act.y)
                    if (res.success) "লং প্রেস (${act.x}, ${act.y})" else "লং প্রেস ব্যর্থ"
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
                // Refresh live screen elements if cache has no editable field yet
                val activeSnapshot = if (snapshot.elements.none { it.editable } && JarvisAccessibilityBridge.state.value.isOperational) {
                    runCatching { JarvisAccessibilityBridge.captureInteractiveScreenElements() }
                        .getOrElse { snapshot }
                } else {
                    snapshot
                }
                val explicitElem = if (act.elementId >= 0) {
                    activeSnapshot.elements.firstOrNull { it.id == act.elementId }
                } else {
                    null
                }
                val editableElem = activeSnapshot.elements.firstOrNull { it.editable }
                val searchOrInputTrigger = if (explicitElem == null && editableElem == null && (act.x < 0 || act.y < 0)) {
                    findSearchOrInputTrigger(activeSnapshot)
                } else {
                    null
                }
                val targetElem = explicitElem ?: editableElem ?: searchOrInputTrigger

                val res = if (targetElem != null) {
                    JarvisAccessibilityBridge.focusAndTypeAtElement(
                        x = targetElem.centerX,
                        y = targetElem.centerY,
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
                    val direct = JarvisAccessibilityBridge.typeText(textToWrite)
                    if (direct.success && act.submit) {
                        JarvisAccessibilityBridge.submitActiveInputFallback(textToWrite)
                    }
                    direct
                }
                if (res.success) "টাইপ: ${textToWrite.take(24)}" else "টেক্সট বক্স পাওয়া যায়নি"
            }
            "SCROLL" -> {
                // Visual/Viewport semantics:
                // "RIGHT" (ডানদিকে যাও) moves viewport to the RIGHT page -> finger drags Right-to-Left (SWIPE_LEFT)
                // "LEFT"  (বাঁদিকে যাও)  moves viewport to the LEFT page  -> finger drags Left-to-Right (SWIPE_RIGHT)
                val normalizedDir = act.direction.uppercase(Locale.ROOT).trim()
                val dir = when (normalizedDir) {
                    "UP", "SCROLL_UP" -> SafeGestureDirection.SCROLL_UP
                    "RIGHT", "PAGE_RIGHT", "NEXT" -> SafeGestureDirection.SWIPE_LEFT
                    "LEFT", "PAGE_LEFT", "PREV" -> SafeGestureDirection.SWIPE_RIGHT
                    else -> SafeGestureDirection.SCROLL_DOWN
                }
                val res = JarvisAccessibilityBridge.performGesture(dir)
                if (res.success) {
                    when (dir) {
                        SafeGestureDirection.SWIPE_LEFT -> "ডানদিকে স্ক্রল করা হয়েছে"
                        SafeGestureDirection.SWIPE_RIGHT -> "বাঁদিকে স্ক্রল করা হয়েছে"
                        SafeGestureDirection.SCROLL_UP -> "উপরে স্ক্রল করা হয়েছে"
                        SafeGestureDirection.SCROLL_DOWN -> "নিচে স্ক্রল করা হয়েছে"
                    }
                } else ""
            }
            "GLOBAL_ACTION" -> {
                val ga = when (act.direction.ifBlank { act.text }.uppercase(Locale.ROOT).trim()) {
                    "HOME" -> SafeGlobalAction.HOME
                    "RECENTS" -> SafeGlobalAction.RECENTS
                    "NOTIFICATIONS" -> SafeGlobalAction.NOTIFICATIONS
                    "QUICK_SETTINGS", "QUICKSETTINGS", "CONTROL_CENTER" -> SafeGlobalAction.QUICK_SETTINGS
                    "LOCK_SCREEN", "LOCK", "POWER_OFF_SCREEN" -> SafeGlobalAction.LOCK_SCREEN
                    "SCREENSHOT" -> SafeGlobalAction.SCREENSHOT
                    else -> SafeGlobalAction.BACK
                }
                val res = JarvisAccessibilityBridge.performGlobalAction(ga)
                if (res.success) ga.label else ""
            }
            "CLEAR_RAM" -> {
                val res = JarvisAccessibilityBridge.clearRamRecents()
                if (res.success) {
                    res.message.ifBlank { "র‍্যাম ও রিসেন্ট অ্যাপ পরিষ্কার করা হয়েছে" }
                } else {
                    res.message.ifBlank { "র‍্যাম পরিষ্কার করা ব্যর্থ" }
                }
            }
            "CLEAR_NOTIFICATIONS" -> {
                val res = JarvisAccessibilityBridge.clearAllNotifications()
                if (res.success) {
                    res.message.ifBlank { "সব নোটিফিকেশন ক্লিয়ার করা হয়েছে" }
                } else {
                    res.message.ifBlank { "নোটিফিকেশন পরিষ্কার করা ব্যর্থ" }
                }
            }
            "TAKE_SCREENSHOT" -> {
                val res = JarvisAccessibilityBridge.performGlobalAction(SafeGlobalAction.SCREENSHOT)
                if (res.success) "স্ক্রিনশট নেওয়া হয়েছে" else "স্ক্রিনশট নেওয়া ব্যর্থ"
            }
            "VOLUME_UP" -> {
                val next = (deviceActions.getMediaVolumePercent() + 15).coerceAtMost(100)
                val res = deviceActions.setMediaVolumePercent(next)
                if (res.success) "ভলিউম $next% করা হয়েছে" else "ভলিউম বাড়ানো ব্যর্থ"
            }
            "VOLUME_DOWN" -> {
                val next = (deviceActions.getMediaVolumePercent() - 15).coerceAtLeast(0)
                val res = deviceActions.setMediaVolumePercent(next)
                if (res.success) "ভলিউম $next% করা হয়েছে" else "ভলিউম কমানো ব্যর্থ"
            }
            "VOLUME_MUTE" -> {
                val res = deviceActions.setMediaVolumePercent(0)
                if (res.success) "সাউন্ড মিউট করা হয়েছে" else "মিউট করা ব্যর্থ"
            }
            "RINGER_MODE" -> {
                val target = when (act.direction.ifBlank { act.text }.uppercase(Locale.ROOT).trim()) {
                    "SILENT", "MUTE" -> RingerModeTarget.SILENT
                    "VIBRATE" -> RingerModeTarget.VIBRATE
                    else -> RingerModeTarget.NORMAL
                }
                val res = deviceActions.setRingerMode(target, isBangla = true)
                res.message.ifBlank { if (res.success) "রিং মোড পরিবর্তন হয়েছে" else "রিং মোড পরিবর্তন ব্যর্থ" }
            }
            "WIFI_SETTINGS" -> {
                val res = deviceActions.openSystemSettings("wifi")
                if (res.success) "ওয়াই-ফাই সেটিংস খোলা হয়েছে" else "ওয়াই-ফাই সেটিংস খোলা ব্যর্থ"
            }
            "BLUETOOTH_SETTINGS" -> {
                val res = deviceActions.openSystemSettings("bluetooth")
                if (res.success) "ব্লুটুথ সেটিংস খোলা হয়েছে" else "ব্লুটুথ সেটিংস খোলা ব্যর্থ"
            }
            "SYSTEM_SETTINGS" -> {
                val target = act.appName.ifBlank { act.text }.ifBlank { "settings" }
                val res = deviceActions.openSystemSettings(target)
                if (res.success) "$target সেটিংস খোলা হয়েছে" else "সেটিংস খোলা ব্যর্থ"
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

    private fun findSearchOrInputTrigger(snapshot: InteractiveScreenSnapshot): com.example.core.appagent.ScreenUiElement? {
        val keywords = listOf(
            "search", "সার্চ", "অনুসন্ধান", "খুঁজুন",
            "type a message", "message", "মেসেজ", "write a comment", "add a comment", "comment", "কমেন্ট",
            "what's on your mind", "create post", "post", "reply", "লিখুন",
            "ask", "url", "address", "compose", "note", "subject",
            "search or type", "search youtube", "search google", "search for apps"
        )
        return snapshot.elements.firstOrNull { el ->
            val lower = el.label.lowercase(Locale.ROOT)
            el.clickable && (el.role == "InputTrigger" || keywords.any { kw -> lower.contains(kw) })
        } ?: snapshot.elements.firstOrNull { el ->
            val lower = el.label.lowercase(Locale.ROOT)
            keywords.any { kw -> lower.contains(kw) }
        }
    }
}
