package com.example.core.voice

import android.app.KeyguardManager
import android.content.Context
import com.example.viewmodel.ParsedCommand
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class LockScreenPolicyDecision(
    val allowed: Boolean,
    val blockedMessageEn: String = "",
    val blockedMessageBn: String = ""
)

/**
 * Enforces Lock-Screen Security Policy when `KeyguardManager.isKeyguardLocked` is true:
 * - ALLOWS: general Q&A, time/date queries, weather & flight info, and spoken TTS replies.
 * - BLOCKS: opening private apps, reading/sending messages, reading screen/home apps,
 *           modifying settings, or clicking UI elements until the user unlocks the phone.
 */
object LockScreenSecurityGuard {

    private val SENSITIVE_QUERY_KEYWORDS = listOf(
        "read my message",
        "read messages",
        "read sms",
        "read whatsapp",
        "check my messages",
        "check whatsapp",
        "read my email",
        "read emails",
        "open ",
        "launch ",
        "unlock",
        "send message",
        "send sms",
        "send whatsapp",
        "delete ",
        "uninstall",
        "tap ",
        "click ",
        "মেসেজ পড়ো",
        "মেসেজ পড়ো",
        "মেসেজ দেখাও",
        "মেসেজ পাঠাও",
        "হোয়াটসঅ্যাপ",
        "হোয়াটসঅ্যাপ",
        "অ্যাপ খোলো",
        "খোলো"
    )

    private val TIME_DATE_KEYWORDS = listOf(
        "what time",
        "current time",
        "tell me the time",
        "time is it",
        "what is the date",
        "today's date",
        "what day is",
        "কয়টা বাজে",
        "কয়টা বাজে",
        "সময় কত",
        "সময় কত",
        "আজ কত তারিখ",
        "আজকের তারিখ",
        "আজ কী বার",
        "আজ কি বার"
    )

    fun isDeviceLocked(context: Context): Boolean {
        return try {
            val km = context.getSystemService(Context.KEYGUARD_SERVICE) as? KeyguardManager
            km?.isKeyguardLocked == true
        } catch (_: Exception) {
            false
        }
    }

    fun evaluate(command: ParsedCommand, rawInput: String, isDeviceLocked: Boolean): LockScreenPolicyDecision {
        if (!isDeviceLocked) return LockScreenPolicyDecision(allowed = true)

        val lower = rawInput.trim().lowercase(Locale.ROOT)
        val hasSensitiveText = SENSITIVE_QUERY_KEYWORDS.any { kw ->
            lower.contains(kw) || rawInput.contains(kw)
        }

        val allowed = when (command) {
            is ParsedCommand.AnswerIncomingCall,
            is ParsedCommand.MediaPlaybackControl,
            is ParsedCommand.SetVolume,
            is ParsedCommand.WeatherLookup,
            is ParsedCommand.FlightLookup,
            is ParsedCommand.RunSuitDiagnostics,
            is ParsedCommand.DailyMorningBriefing -> true

            is ParsedCommand.AskAi -> !hasSensitiveText

            // Block opening private apps, sending/reading messages, UI clicks, screen scans, settings, routines
            is ParsedCommand.OpenApp,
            is ParsedCommand.PlayStreamingMedia,
            is ParsedCommand.PlayLocalMedia,
            is ParsedCommand.SendMessage,
            is ParsedCommand.SendWhatsAppMessage,
            is ParsedCommand.SchedulePhotos,
            is ParsedCommand.OpenSetting,
            is ParsedCommand.SetRingerMode,
            is ParsedCommand.AccessibilityGlobal,
            is ParsedCommand.AccessibilityGesture,
            is ParsedCommand.AccessibilityClick,
            is ParsedCommand.AccessibilityType,
            is ParsedCommand.ReadDeviceApps,
            is ParsedCommand.ExplainInstalledApps,
            is ParsedCommand.RunInAppTask,
            is ParsedCommand.ToggleHandsFreePilot,
            is ParsedCommand.GuideAppScreen,
            is ParsedCommand.CurrentScreenTask,
            is ParsedCommand.SmartComposeAndType,
            is ParsedCommand.ToggleGirlfriendMode,
            is ParsedCommand.OpenIslamicDeenHub,
            is ParsedCommand.OpenNewsSportsHub,
            is ParsedCommand.ScanUserMood,
            is ParsedCommand.AnalyzeScreen,
            is ParsedCommand.RecallMemories,
            is ParsedCommand.ToggleTranslatorMode,
            is ParsedCommand.RunRoutine,
            is ParsedCommand.RunPlugin,
            is ParsedCommand.YouTubeSearch,
            is ParsedCommand.OpenYouTubeStudio,
            is ParsedCommand.WebSearch,
            is ParsedCommand.UndoLastAction,
            is ParsedCommand.ToggleFlashlight,
            is ParsedCommand.AddReminder,
            is ParsedCommand.RememberFact -> false
        }

        return if (allowed) {
            LockScreenPolicyDecision(allowed = true)
        } else {
            LockScreenPolicyDecision(
                allowed = false,
                blockedMessageEn = "Your phone is currently locked, Sir. Please unlock your device before I open private apps, read or send messages, or interact with the screen.",
                blockedMessageBn = "স্যার, আপনার ফোনটি এখন লক করা আছে। প্রাইভেট অ্যাপ খোলা, মেসেজ পড়া বা স্ক্রিনে ক্লিক করার আগে অনুগ্রহ করে ফোনটি আনলক করুন।"
            )
        }
    }

    /**
     * Instant zero-latency local time/date readout when locked (avoids extra network latency & battery).
     */
    fun tryAnswerTimeOrDateLocally(rawInput: String, useBangla: Boolean): String? {
        val lower = rawInput.trim().lowercase(Locale.ROOT)
        if (TIME_DATE_KEYWORDS.none { lower.contains(it) || rawInput.contains(it) }) {
            return null
        }
        val now = Date()
        return if (useBangla) {
            val timeStr = SimpleDateFormat("hh:mm a", Locale.US).format(now)
            val dateStr = SimpleDateFormat("EEEE, d MMMM yyyy", Locale.US).format(now)
            "স্যার, এখন সময় $timeStr এবং আজ $dateStr।"
        } else {
            val timeStr = SimpleDateFormat("h:mm a", Locale.US).format(now)
            val dateStr = SimpleDateFormat("EEEE, MMMM d, yyyy", Locale.US).format(now)
            "The current time is $timeStr, Sir. Today is $dateStr."
        }
    }
}
