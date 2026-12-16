package com.example.core

import android.app.NotificationManager
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageManager
import android.hardware.camera2.CameraCharacteristics
import android.hardware.camera2.CameraManager
import android.media.AudioManager
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.provider.Settings
import android.util.Log
import java.net.URLEncoder

private const val TAG = "DeviceActions"

enum class RingerModeTarget {
    SILENT,
    VIBRATE,
    NORMAL
}

data class InstalledAppItem(
    val label: String,
    val packageName: String,
    val isSystemApp: Boolean = false
)

data class ActionExecutionResult(
    val success: Boolean,
    val message: String,
    val needsPermissionSettings: Boolean = false
)

class DeviceActionsController(private val context: Context) {

    var isFlashlightOn: Boolean = false
        private set

    fun vibratePulse(durationMs: Long = 35L) {
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                val vm = context.getSystemService(Context.VIBRATOR_MANAGER_SERVICE) as? VibratorManager
                vm?.defaultVibrator?.vibrate(
                    VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE)
                )
            } else {
                @Suppress("DEPRECATION")
                val v = context.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                    v?.vibrate(VibrationEffect.createOneShot(durationMs, VibrationEffect.DEFAULT_AMPLITUDE))
                } else {
                    @Suppress("DEPRECATION")
                    v?.vibrate(durationMs)
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "Vibration skipped", e)
        }
    }

    fun setFlashlight(enable: Boolean): ActionExecutionResult {
        return try {
            val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as? CameraManager
                ?: return ActionExecutionResult(false, "Camera service unavailable.")
            val cameraId = cameraManager.cameraIdList.firstOrNull { id ->
                val chars = cameraManager.getCameraCharacteristics(id)
                chars.get(CameraCharacteristics.FLASH_INFO_AVAILABLE) == true
            } ?: return ActionExecutionResult(false, "No hardware flashlight found on this device.")

            cameraManager.setTorchMode(cameraId, enable)
            isFlashlightOn = enable
            ActionExecutionResult(
                true,
                if (enable) "Flashlight engaged (ON)." else "Flashlight disengaged (OFF)."
            )
        } catch (e: Exception) {
            Log.e(TAG, "Torch toggle failed", e)
            ActionExecutionResult(false, "Unable to toggle flashlight: ${e.localizedMessage ?: "Unsupported"}")
        }
    }

    fun getMediaVolumePercent(): Int {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager ?: return 50
        val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        val cur = am.getStreamVolume(AudioManager.STREAM_MUSIC)
        return ((cur * 100) / max).coerceIn(0, 100)
    }

    fun setMediaVolumePercent(percent: Int): ActionExecutionResult {
        return try {
            val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
                ?: return ActionExecutionResult(false, "Audio service unavailable.")
            val max = am.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
            val target = ((percent.coerceIn(0, 100) / 100f) * max).toInt()
            am.setStreamVolume(AudioManager.STREAM_MUSIC, target, AudioManager.FLAG_SHOW_UI)
            ActionExecutionResult(true, "Media volume adjusted to ${percent.coerceIn(0, 100)}%.")
        } catch (e: Exception) {
            ActionExecutionResult(false, "Could not change volume: ${e.localizedMessage}")
        }
    }

    fun hasDndPolicyAccess(): Boolean {
        val nm = context.getSystemService(Context.NOTIFICATION_SERVICE) as? NotificationManager
            ?: return false
        return runCatching { nm.isNotificationPolicyAccessGranted }.getOrDefault(false)
    }

    fun openDndPolicySettings(): ActionExecutionResult {
        val intent = Intent(Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startSafeIntent(intent, "Opened Do Not Disturb access settings.")
    }

    fun setRingerMode(target: RingerModeTarget, isBangla: Boolean = false): ActionExecutionResult {
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
            ?: return ActionExecutionResult(false, "Audio service unavailable.")
        val needsDnd = target == RingerModeTarget.SILENT ||
            (target == RingerModeTarget.NORMAL && am.ringerMode == AudioManager.RINGER_MODE_SILENT)
        if (needsDnd && !hasDndPolicyAccess()) {
            return ActionExecutionResult(
                success = false,
                needsPermissionSettings = true,
                message = if (isBangla) {
                    "ফোন সাইলেন্ট বা নরমাল করতে Do Not Disturb (DND) পারমিশন প্রয়োজন। Control ট্যাব থেকে এক ট্যাপে অনুমতি দিন।"
                } else {
                    "Do Not Disturb policy access is required to switch Silent/Normal ringer mode. Grant it in Control settings."
                }
            )
        }
        return try {
            val androidMode = when (target) {
                RingerModeTarget.SILENT -> AudioManager.RINGER_MODE_SILENT
                RingerModeTarget.VIBRATE -> AudioManager.RINGER_MODE_VIBRATE
                RingerModeTarget.NORMAL -> AudioManager.RINGER_MODE_NORMAL
            }
            am.ringerMode = androidMode
            val msg = when (target) {
                RingerModeTarget.SILENT -> if (isBangla) "ফোন সাইলেন্ট মোডে করা হয়েছে, স্যার।" else "Phone ringer set to Silent mode, Sir."
                RingerModeTarget.VIBRATE -> if (isBangla) "ফোন ভাইব্রেট মোডে করা হয়েছে, স্যার।" else "Phone ringer set to Vibrate mode, Sir."
                RingerModeTarget.NORMAL -> if (isBangla) "ফোন নরমাল রিং মোডে ফিরিয়ে আনা হয়েছে, স্যার।" else "Phone ringer restored to Normal mode, Sir."
            }
            ActionExecutionResult(true, msg)
        } catch (se: SecurityException) {
            Log.w(TAG, "Ringer mode blocked by DND policy", se)
            ActionExecutionResult(
                success = false,
                needsPermissionSettings = true,
                message = if (isBangla) {
                    "সাইলেন্ট মোড পরিবর্তন করতে DND পারমিশন চালু করুন।"
                } else {
                    "Enable Do Not Disturb access in Control settings to change ringer mode."
                }
            )
        } catch (e: Exception) {
            ActionExecutionResult(false, "Could not update ringer mode: ${e.localizedMessage}")
        }
    }

    fun openSystemSettings(target: String): ActionExecutionResult {
        val intent = when (target.lowercase()) {
            "wifi", "wi-fi", "internet" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Intent(Settings.Panel.ACTION_INTERNET_CONNECTIVITY)
                } else {
                    Intent(Settings.ACTION_WIFI_SETTINGS)
                }
            }
            "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
            "accessibility" -> Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS)
            "brightness", "display" -> Intent(Settings.ACTION_DISPLAY_SETTINGS)
            "volume", "sound" -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    Intent(Settings.Panel.ACTION_VOLUME)
                } else {
                    Intent(Settings.ACTION_SOUND_SETTINGS)
                }
            }
            else -> Intent(Settings.ACTION_SETTINGS)
        }.apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startSafeIntent(intent, "Opened $target settings panel.")
    }

    fun listLaunchableApps(): List<InstalledAppItem> {
        return try {
            val pm = context.packageManager
            val mainIntent = Intent(Intent.ACTION_MAIN, null).apply {
                addCategory(Intent.CATEGORY_LAUNCHER)
            }
            val resolveInfos = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(mainIntent, PackageManager.ResolveInfoFlags.of(0))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(mainIntent, 0)
            }
            resolveInfos
                .mapNotNull { info ->
                    val actInfo = info.activityInfo ?: return@mapNotNull null
                    val pkg = actInfo.packageName ?: return@mapNotNull null
                    if (pkg == context.packageName) return@mapNotNull null
                    val flags = actInfo.applicationInfo?.flags ?: 0
                    val isSys = (flags and ApplicationInfo.FLAG_SYSTEM) != 0 &&
                        (flags and ApplicationInfo.FLAG_UPDATED_SYSTEM_APP) == 0
                    InstalledAppItem(
                        label = info.loadLabel(pm).toString().trim(),
                        packageName = pkg,
                        isSystemApp = isSys
                    )
                }
                .filter { it.label.isNotBlank() }
                .distinctBy { it.packageName }
                .sortedWith(compareBy<InstalledAppItem> { it.isSystemApp }.thenBy { it.label.lowercase() })
        } catch (e: Exception) {
            Log.w(TAG, "Could not enumerate installed apps", e)
            emptyList()
        }
    }

    /**
     * Returns user-installed launchable apps first; if none are third-party (e.g., fresh device),
     * returns all launchable apps detected via ACTION_MAIN + CATEGORY_LAUNCHER.
     */
    fun listUserInstalledAppsWithFallback(): List<InstalledAppItem> {
        val all = listLaunchableApps()
        val userApps = all.filter { !it.isSystemApp }
        return if (userApps.isNotEmpty()) userApps else all
    }

    fun openAppByQuery(query: String): ActionExecutionResult {
        val rawLower = query.trim().lowercase()
        if (rawLower.isBlank()) return ActionExecutionResult(false, "Specify an app name to launch.")

        val normalized = rawLower
            .replace("অ্যাপটা", "")
            .replace("অ্যাপটি", "")
            .replace("অ্যাপ", "")
            .replace("টা", "")
            .replace("টি", "")
            .replace("app", "")
            .replace("open", "")
            .trim()
            .ifBlank { rawLower }

        val knownAliasPackages = mapOf(
            "youtube" to "com.google.android.youtube",
            "ইউটিউব" to "com.google.android.youtube",
            "yt" to "com.google.android.youtube",
            "whatsapp" to "com.whatsapp",
            "হোয়াটসঅ্যাপ" to "com.whatsapp",
            "হোয়াটসঅ্যাপ" to "com.whatsapp",
            "facebook" to "com.facebook.katana",
            "ফেসবুক" to "com.facebook.katana",
            "instagram" to "com.instagram.android",
            "ইনস্টাগ্রাম" to "com.instagram.android",
            "chrome" to "com.android.chrome",
            "ক্রোম" to "com.android.chrome",
            "play store" to "com.android.vending",
            "প্লে স্টোর" to "com.android.vending",
            "telegram" to "org.telegram.messenger",
            "টেলিগ্রাম" to "org.telegram.messenger",
            "messenger" to "com.facebook.orca",
            "মেসেঞ্জার" to "com.facebook.orca",
            "maps" to "com.google.android.apps.maps",
            "ম্যাপস" to "com.google.android.apps.maps",
            "gmail" to "com.google.android.gm",
            "জিমেইল" to "com.google.android.gm",
            "spotify" to "com.spotify.music",
            "স্পটিফাই" to "com.spotify.music",
            "settings" to "com.android.settings",
            "সেটিংস" to "com.android.settings"
        )

        val directAliasPkg = knownAliasPackages.entries
            .firstOrNull { (k, _) -> normalized == k || normalized.contains(k) || rawLower.contains(k) }
            ?.value

        if (directAliasPkg != null) {
            val directIntent = context.packageManager.getLaunchIntentForPackage(directAliasPkg)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (directIntent != null) {
                return startSafeIntent(directIntent, "Launching $directAliasPkg.")
            }
        }

        val searchTerm = when {
            normalized.contains("ক্যামেরা") -> "camera"
            normalized.contains("গ্যালারি") -> "gallery"
            normalized.contains("ক্যালকুলেটর") -> "calculator"
            normalized.contains("ক্যালেন্ডার") -> "calendar"
            normalized.contains("ঘড়ি") || normalized.contains("অ্যালার্ম") -> "clock"
            normalized.contains("ফ্লিপকার্ট") -> "flipkart"
            normalized.contains("অ্যামাজন") -> "amazon"
            normalized.contains("সেটিংস") -> "settings"
            else -> normalized
        }

        val apps = listLaunchableApps()
        val match = apps.firstOrNull { it.label.lowercase() == searchTerm }
            ?: apps.firstOrNull { it.label.lowercase().startsWith(searchTerm) }
            ?: apps.firstOrNull { it.label.lowercase().contains(searchTerm) || it.packageName.lowercase().contains(searchTerm) }

        if (match != null) {
            val launchIntent = context.packageManager.getLaunchIntentForPackage(match.packageName)?.apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            if (launchIntent != null) {
                return startSafeIntent(launchIntent, "Launching ${match.label}.")
            }
        }
        return ActionExecutionResult(false, "App '$query' was not found on this device.")
    }

    fun launchSms(recipient: String, body: String): ActionExecutionResult {
        val uri = Uri.parse("smsto:${Uri.encode(recipient.trim())}")
        val intent = Intent(Intent.ACTION_SENDTO, uri).apply {
            putExtra("sms_body", body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startSafeIntent(intent, "SMS composer launched for ${recipient.ifBlank { "recipient" }}.")
    }

    fun launchWhatsApp(recipient: String, body: String): ActionExecutionResult {
        val digits = recipient.filter { it.isDigit() }
        return launchWhatsAppDirectChat(
            cleanApiDigits = digits,
            body = body,
            contactDisplayName = recipient.ifBlank { "contact" }
        )
    }

    /**
     * Launches WhatsApp directly to a specific chat with pre-filled text using:
     * `https://api.whatsapp.com/send?phone={cleanNumber}&text={urlEncodedMessage}`
     * targeting package `com.whatsapp`, with graceful fallback to WhatsApp Business or browser handler.
     */
    fun launchWhatsAppDirectChat(
        cleanApiDigits: String,
        body: String,
        contactDisplayName: String = ""
    ): ActionExecutionResult {
        val digits = cleanApiDigits.filter { it.isDigit() }
        val encodedText = URLEncoder.encode(body, "UTF-8")
        val url = if (digits.isNotBlank()) {
            "https://api.whatsapp.com/send?phone=$digits&text=$encodedText"
        } else {
            "https://api.whatsapp.com/send?text=$encodedText"
        }
        val uri = Uri.parse(url)
        val label = contactDisplayName.ifBlank { if (digits.isNotBlank()) "+$digits" else "WhatsApp" }

        // 1. Primary: launch com.whatsapp directly
        val primaryIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.whatsapp")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (startSafeIntent(primaryIntent, "Opened WhatsApp chat for $label.").success) {
            return ActionExecutionResult(true, "Opened WhatsApp chat for $label.")
        }

        // 2. Secondary: try WhatsApp Business (com.whatsapp.w4b)
        val businessIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            setPackage("com.whatsapp.w4b")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        if (startSafeIntent(businessIntent, "Opened WhatsApp Business chat for $label.").success) {
            return ActionExecutionResult(true, "Opened WhatsApp Business chat for $label.")
        }

        // 3. Fallback: standard ACTION_VIEW intent without package restriction
        val fallbackIntent = Intent(Intent.ACTION_VIEW, uri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startSafeIntent(fallbackIntent, "Opened WhatsApp message link for $label.")
    }

    fun launchEmail(recipient: String, subject: String, body: String): ActionExecutionResult {
        val intent = Intent(Intent.ACTION_SENDTO).apply {
            data = Uri.parse("mailto:")
            if (recipient.isNotBlank()) putExtra(Intent.EXTRA_EMAIL, arrayOf(recipient.trim()))
            putExtra(Intent.EXTRA_SUBJECT, subject.ifBlank { "Message from Mark-LVII" })
            putExtra(Intent.EXTRA_TEXT, body)
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startSafeIntent(intent, "Email composer opened.")
    }

    fun openYouTubeSearch(query: String): ActionExecutionResult {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val searchUri = Uri.parse("https://www.youtube.com/results?search_query=$encoded")
        // Target YouTube app directly first so MIUI/browser chooser never intercepts
        val ytAppIntent = Intent(Intent.ACTION_VIEW, searchUri).apply {
            setPackage("com.google.android.youtube")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        val directRes = startSafeIntent(ytAppIntent, "Opened YouTube search for '$query'.")
        if (directRes.success) return directRes

        val fallbackIntent = Intent(Intent.ACTION_VIEW, searchUri).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startSafeIntent(fallbackIntent, "Opened YouTube search for '$query'.")
    }

    fun openWebSearch(query: String): ActionExecutionResult {
        val encoded = URLEncoder.encode(query.trim(), "UTF-8")
        val intent = Intent(
            Intent.ACTION_VIEW,
            Uri.parse("https://www.google.com/search?q=$encoded")
        ).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startSafeIntent(intent, "Opened web search for '$query'.")
    }

    fun openUrl(url: String): ActionExecutionResult {
        val safeUrl = if (url.startsWith("http://") || url.startsWith("https://")) url else "https://$url"
        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(safeUrl)).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startSafeIntent(intent, "Opening link in browser.")
    }

    fun shareText(title: String, text: String): ActionExecutionResult {
        val sendIntent = Intent(Intent.ACTION_SEND).apply {
            type = "text/plain"
            putExtra(Intent.EXTRA_SUBJECT, title)
            putExtra(Intent.EXTRA_TEXT, text)
        }
        val chooser = Intent.createChooser(sendIntent, title).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        return startSafeIntent(chooser, "Opened system share sheet.")
    }

    private fun startSafeIntent(intent: Intent, successMessage: String): ActionExecutionResult {
        val readyIntent = Intent(intent).apply {
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
        }
        // Prefer AccessibilityService.startActivity first: Android 10-16 / HyperOS allows BAL-exempt launches from background services!
        if (com.example.core.accessibility.JarvisAccessibilityBridge.launchActivityIntent(readyIntent)) {
            return ActionExecutionResult(true, successMessage)
        }
        return try {
            context.startActivity(readyIntent)
            ActionExecutionResult(true, successMessage)
        } catch (e: Exception) {
            Log.e(TAG, "Intent launch failed", e)
            ActionExecutionResult(false, "No compatible Android app available for this action.")
        }
    }
}
