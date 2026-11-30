package com.example.core.scheduler

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import org.json.JSONArray
import java.util.Calendar
import java.util.Locale

data class SharePlatformOption(
    val packageName: String,
    val displayName: String,
    val shortTag: String,
    val isPrimary: Boolean = true,
    val isInstalled: Boolean = false
)

data class ParsedPhotoScheduleCommand(
    val targetPackages: List<String>,
    val scheduledAtMillis: Long?,
    val recipientName: String,
    val caption: String,
    val isBangla: Boolean
)

object ScheduledPhotoJson {
    fun encodeStringList(items: List<String>): String {
        val arr = JSONArray()
        items.forEach { arr.put(it) }
        return arr.toString()
    }

    fun decodeStringList(raw: String): List<String> {
        if (raw.isBlank()) return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            (0 until arr.length()).mapNotNull { idx ->
                arr.optString(idx).takeIf { it.isNotBlank() }
            }
        }.getOrDefault(emptyList())
    }
}

object SharePlatformCatalog {
    const val PKG_WHATSAPP = "com.whatsapp"
    const val PKG_WHATSAPP_BUSINESS = "com.whatsapp.w4b"
    const val PKG_TELEGRAM = "org.telegram.messenger"
    const val PKG_TELEGRAM_WEB = "org.telegram.messenger.web"
    const val PKG_INSTAGRAM = "com.instagram.android"
    const val PKG_FACEBOOK = "com.facebook.katana"
    const val PKG_MESSENGER = "com.facebook.orca"

    val PRIMARY_PLATFORMS = listOf(
        SharePlatformOption(PKG_WHATSAPP, "WhatsApp", "WA", isPrimary = true),
        SharePlatformOption(PKG_TELEGRAM, "Telegram", "TG", isPrimary = true),
        SharePlatformOption(PKG_INSTAGRAM, "Instagram", "IG", isPrimary = true),
        SharePlatformOption(PKG_FACEBOOK, "Facebook", "FB", isPrimary = true),
        SharePlatformOption(PKG_MESSENGER, "Messenger", "MSG", isPrimary = true)
    )

    fun displayNameForPackage(context: Context, packageName: String): String {
        PRIMARY_PLATFORMS.firstOrNull { it.packageName == packageName }?.let { return it.displayName }
        if (packageName == PKG_WHATSAPP_BUSINESS) return "WhatsApp Business"
        if (packageName == PKG_TELEGRAM_WEB) return "Telegram"
        return runCatching {
            val pm = context.packageManager
            val appInfo = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getApplicationInfo(packageName, PackageManager.ApplicationInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getApplicationInfo(packageName, 0)
            }
            pm.getApplicationLabel(appInfo).toString()
        }.getOrDefault(packageName.substringAfterLast('.').replaceFirstChar { it.uppercase() })
    }

    fun isPackageInstalled(context: Context, packageName: String): Boolean {
        return runCatching {
            val pm = context.packageManager
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.getPackageInfo(packageName, PackageManager.PackageInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.getPackageInfo(packageName, 0)
            }
            true
        }.getOrDefault(false)
    }

    /**
     * Resolves an installed package variant if e.g. WhatsApp Business or Telegram Web is installed instead.
     */
    fun resolveInstalledPackage(context: Context, requestedPackage: String): String? {
        if (isPackageInstalled(context, requestedPackage)) return requestedPackage
        if (requestedPackage == PKG_WHATSAPP && isPackageInstalled(context, PKG_WHATSAPP_BUSINESS)) {
            return PKG_WHATSAPP_BUSINESS
        }
        if (requestedPackage == PKG_TELEGRAM && isPackageInstalled(context, PKG_TELEGRAM_WEB)) {
            return PKG_TELEGRAM_WEB
        }
        return null
    }

    /**
     * Returns the 5 primary social/messaging platforms (with live install status) plus any other
     * installed apps that handle ACTION_SEND for images.
     */
    fun discoverSharePlatforms(context: Context): List<SharePlatformOption> {
        val primary = PRIMARY_PLATFORMS.map { opt ->
            val resolved = resolveInstalledPackage(context, opt.packageName)
            opt.copy(
                packageName = resolved ?: opt.packageName,
                isInstalled = resolved != null
            )
        }
        val primaryPkgSet = primary.map { it.packageName }.toSet() +
            setOf(PKG_WHATSAPP, PKG_WHATSAPP_BUSINESS, PKG_TELEGRAM, PKG_TELEGRAM_WEB, context.packageName)

        val extras = runCatching {
            val pm = context.packageManager
            val sendIntent = Intent(Intent.ACTION_SEND).apply { type = "image/*" }
            val resolved = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                pm.queryIntentActivities(sendIntent, PackageManager.ResolveInfoFlags.of(0L))
            } else {
                @Suppress("DEPRECATION")
                pm.queryIntentActivities(sendIntent, 0)
            }
            resolved
                .mapNotNull { info ->
                    val pkg = info.activityInfo?.packageName ?: return@mapNotNull null
                    if (pkg in primaryPkgSet) return@mapNotNull null
                    val label = info.loadLabel(pm)?.toString()?.trim().orEmpty()
                    if (label.isBlank()) return@mapNotNull null
                    val shortTag = label.filter { it.isLetterOrDigit() }.take(3).uppercase(Locale.ROOT).ifBlank { "APP" }
                    SharePlatformOption(
                        packageName = pkg,
                        displayName = label,
                        shortTag = shortTag,
                        isPrimary = false,
                        isInstalled = true
                    )
                }
                .distinctBy { it.packageName }
                .sortedBy { it.displayName.lowercase(Locale.ROOT) }
                .take(12)
        }.getOrDefault(emptyList())

        return primary + extras
    }
}

/**
 * Parses natural Bangla & English voice commands for scheduling multi-platform photo sends.
 * Examples:
 * - "৪টার সময় হোয়াটসঅ্যাপ আর টেলিগ্রামে এই ছবিগুলো পাঠিয়ে দিও"
 * - "সন্ধ্যা ৭:৩০ টায় ইনস্টাগ্রাম আর ফেসবুকে ছবি পোস্ট করো"
 * - "Schedule photos to WhatsApp and Telegram at 4 PM"
 * - "Send these photos on Facebook and Messenger at 8:30 pm"
 */
object ScheduledPhotoCommandParser {

    private val BENGALI_DIGIT_MAP = mapOf(
        '০' to '0', '১' to '1', '২' to '2', '৩' to '3', '৪' to '4',
        '৫' to '5', '৬' to '6', '৭' to '7', '৮' to '8', '৯' to '9'
    )

    fun parse(rawText: String): ParsedPhotoScheduleCommand? {
        val text = rawText.trim()
        if (text.isBlank()) return null

        val isBangla = text.any { it in '\u0980'..'\u09FF' }
        val normalized = convertBengaliDigits(text)
        val lower = normalized.lowercase(Locale.ROOT)

        val mentionsPhoto = lower.contains("photo") ||
            lower.contains("picture") ||
            lower.contains("image") ||
            lower.contains("pic") ||
            text.contains("ছবি") ||
            text.contains("ফটো") ||
            text.contains("পিক")

        val mentionsScheduleIntent = lower.contains("schedule") ||
            lower.contains("at ") ||
            lower.contains("in ") ||
            text.contains("শিডিউল") ||
            text.contains("সময়") ||
            text.contains("সময়") ||
            text.contains("টায়") ||
            text.contains("টায়") ||
            text.contains("টার") ||
            text.contains("মিনিট পর") ||
            text.contains("ঘণ্টা পর") ||
            text.contains("ঘন্টা পর")

        val mentionsSendOrPost = lower.contains("send") ||
            lower.contains("share") ||
            lower.contains("post") ||
            lower.contains("schedule") ||
            text.contains("পাঠাও") ||
            text.contains("পাঠিয়ে") ||
            text.contains("পাঠিয়ে") ||
            text.contains("সেন্ড") ||
            text.contains("পোস্ট") ||
            text.contains("শেয়ার") ||
            text.contains("শেয়ার")

        if (!mentionsPhoto || (!mentionsScheduleIntent && !mentionsSendOrPost)) {
            return null
        }

        // Only hijack photo-send voice command if scheduling/multi-platform intent is clearly present
        val platforms = extractPlatforms(text, lower)
        if (!mentionsScheduleIntent && platforms.size < 2 && !lower.contains("schedule") && !text.contains("শিডিউল")) {
            return null
        }

        val scheduledAt = parseScheduledTimeMillis(text, lower)
        val recipient = extractRecipient(text)

        return ParsedPhotoScheduleCommand(
            targetPackages = platforms.ifEmpty { listOf(SharePlatformCatalog.PKG_WHATSAPP) },
            scheduledAtMillis = scheduledAt,
            recipientName = recipient,
            caption = "",
            isBangla = isBangla
        )
    }

    private fun convertBengaliDigits(input: String): String {
        val sb = StringBuilder(input.length)
        for (ch in input) {
            sb.append(BENGALI_DIGIT_MAP[ch] ?: ch)
        }
        return sb.toString()
    }

    private fun extractPlatforms(raw: String, lower: String): List<String> {
        val found = mutableListOf<String>()
        if (lower.contains("whatsapp") || raw.contains("হোয়াটসঅ্যাপ") || raw.contains("হোয়াটসঅ্যাপ")) {
            found.add(SharePlatformCatalog.PKG_WHATSAPP)
        }
        if (lower.contains("telegram") || raw.contains("টেলিগ্রাম")) {
            found.add(SharePlatformCatalog.PKG_TELEGRAM)
        }
        if (lower.contains("instagram") || lower.contains("insta") || raw.contains("ইনস্টাগ্রাম") || raw.contains("ইন্সটাগ্রাম")) {
            found.add(SharePlatformCatalog.PKG_INSTAGRAM)
        }
        if (lower.contains("facebook") || raw.contains("ফেসবুক")) {
            found.add(SharePlatformCatalog.PKG_FACEBOOK)
        }
        if (lower.contains("messenger") || raw.contains("মেসেঞ্জার")) {
            found.add(SharePlatformCatalog.PKG_MESSENGER)
        }
        return found.distinct()
    }

    private fun parseScheduledTimeMillis(raw: String, lower: String): Long? {
        val now = Calendar.getInstance()

        // Relative delay: "in 10 minutes" / "10 মিনিট পর"
        Regex("(?:in\\s+)?(\\d{1,3})\\s*(?:min|minute|minutes|মিনিট)", RegexOption.IGNORE_CASE)
            .find(lower)?.let { m ->
                val mins = m.groupValues[1].toIntOrNull() ?: return@let
                if (mins in 1..1440) {
                    return System.currentTimeMillis() + mins * 60_000L
                }
            }

        // Exact clock time: "4 pm", "4:30 pm", "4টার", "7:30 টায়"
        val timeRegex = Regex(
            "(?:at\\s+)?(\\d{1,2})(?::(\\d{2}))?\\s*(am|pm|a\\.m\\.|p\\.m\\.|টার|টায়|টায়|টা)?",
            RegexOption.IGNORE_CASE
        )
        val match = timeRegex.findAll(lower).firstOrNull { m ->
            val hour = m.groupValues[1].toIntOrNull() ?: return@firstOrNull false
            val suffix = m.groupValues[3]
            val hasColon = m.groupValues[2].isNotEmpty()
            hour in 1..23 && (suffix.isNotEmpty() || hasColon || m.value.startsWith("at "))
        } ?: return null

        var hour = match.groupValues[1].toIntOrNull() ?: return null
        val minute = match.groupValues[2].toIntOrNull()?.coerceIn(0, 59) ?: 0
        val suffix = match.groupValues[3].lowercase(Locale.ROOT)

        val isEveningOrAfternoon = suffix.startsWith("p") ||
            raw.contains("বিকেল") || raw.contains("বিকাল") ||
            raw.contains("সন্ধ্যা") || raw.contains("রাত") || raw.contains("দুপুর")
        val isMorning = suffix.startsWith("a") || raw.contains("সকাল") || raw.contains("ভোর")

        if (isEveningOrAfternoon && hour in 1..11) {
            hour += 12
        } else if (isMorning && hour == 12) {
            hour = 0
        }

        val target = Calendar.getInstance().apply {
            set(Calendar.HOUR_OF_DAY, hour.coerceIn(0, 23))
            set(Calendar.MINUTE, minute)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }

        // If no AM/PM specified and 12-hour time already passed today, try +12h first, then tomorrow
        if (target.timeInMillis <= now.timeInMillis + 10_000L) {
            if (!isEveningOrAfternoon && !isMorning && hour in 1..11) {
                target.add(Calendar.HOUR_OF_DAY, 12)
            }
            if (target.timeInMillis <= now.timeInMillis + 10_000L) {
                target.add(Calendar.DAY_OF_YEAR, 1)
            }
        }
        return target.timeInMillis
    }

    private fun extractRecipient(raw: String): String {
        val bnRecipient = Regex("([\\u0980-\\u09FFa-zA-Z][\\u0980-\\u09FFa-zA-Z0-9 ._-]{1,24}?)-?কে\\b")
            .find(raw)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        if (bnRecipient.isNotBlank() &&
            !bnRecipient.contains("ছবি") &&
            !bnRecipient.contains("হোয়াটসঅ্যাপ") &&
            !bnRecipient.contains("টেলিগ্রাম")
        ) {
            return bnRecipient
        }

        val enRecipient = Regex("\\bto\\s+([A-Za-z][A-Za-z0-9 ._]{1,24})\\b", RegexOption.IGNORE_CASE)
            .find(raw)?.groupValues?.getOrNull(1)?.trim().orEmpty()
        val platformWords = setOf("whatsapp", "telegram", "instagram", "facebook", "messenger")
        return if (enRecipient.lowercase(Locale.ROOT) in platformWords) "" else enRecipient
    }
}
