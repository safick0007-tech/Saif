package com.example.viewmodel

import com.example.core.RingerModeTarget
import com.example.core.accessibility.SafeGestureDirection
import com.example.core.accessibility.SafeGlobalAction
import com.example.core.ai.ScreenAssistMode
import com.example.core.ai.TranslatorLanguagePair
import com.example.core.comms.CallAnswerCommandMatcher
import com.example.core.comms.WhatsAppCommandParser
import com.example.core.media.MediaCommandParser
import com.example.core.media.MediaControlAction
import com.example.core.media.ParsedMediaIntent
import com.example.core.media.StreamingProvider
import com.example.core.scheduler.ParsedPhotoScheduleCommand
import com.example.core.scheduler.ScheduledPhotoCommandParser
import com.example.data.PluginCommandEntity
import com.example.data.RoutineEntity

sealed interface ParsedCommand {
    data class RunRoutine(val routine: RoutineEntity) : ParsedCommand
    data class RunPlugin(val plugin: PluginCommandEntity, val rawInput: String) : ParsedCommand
    data class AnswerIncomingCall(val rawInput: String) : ParsedCommand
    data class SchedulePhotos(val parsed: ParsedPhotoScheduleCommand, val rawInput: String) : ParsedCommand
    data class SendWhatsAppMessage(val recipientQuery: String, val messageBody: String, val rawInput: String) : ParsedCommand
    data class PlayStreamingMedia(val query: String, val provider: StreamingProvider, val isBangla: Boolean) : ParsedCommand
    data class PlayLocalMedia(val query: String, val isBangla: Boolean) : ParsedCommand
    data class MediaPlaybackControl(val action: MediaControlAction, val isBangla: Boolean) : ParsedCommand
    data class OpenApp(val appQuery: String) : ParsedCommand
    data class ToggleFlashlight(val enable: Boolean) : ParsedCommand
    data class SetRingerMode(val target: RingerModeTarget, val isBangla: Boolean) : ParsedCommand
    data class OpenSetting(val target: String) : ParsedCommand
    data class SetVolume(val percent: Int) : ParsedCommand
    data class SendMessage(val channel: String, val recipient: String, val body: String) : ParsedCommand
    data class YouTubeSearch(val query: String) : ParsedCommand
    data class WebSearch(val query: String) : ParsedCommand
    data class WeatherLookup(val city: String?) : ParsedCommand
    data class FlightLookup(val query: String) : ParsedCommand
    data class AddReminder(val title: String, val delayMinutes: Int, val isAlarm: Boolean) : ParsedCommand
    data class RememberFact(val key: String, val value: String, val category: String = "Personal") : ParsedCommand
    data class RecallMemories(val query: String, val isBangla: Boolean) : ParsedCommand
    data class AnalyzeScreen(val mode: ScreenAssistMode, val rawInput: String, val isBangla: Boolean) : ParsedCommand
    data class RunSuitDiagnostics(val isBangla: Boolean) : ParsedCommand
    data class DailyMorningBriefing(val isBangla: Boolean) : ParsedCommand
    data class ToggleTranslatorMode(
        val enable: Boolean,
        val pair: TranslatorLanguagePair? = null,
        val isBangla: Boolean
    ) : ParsedCommand
    data object UndoLastAction : ParsedCommand
    data class AccessibilityGlobal(val action: SafeGlobalAction) : ParsedCommand
    data class AccessibilityGesture(val direction: SafeGestureDirection) : ParsedCommand
    data class AccessibilityClick(val targetText: String) : ParsedCommand
    data class AccessibilityType(val text: String) : ParsedCommand
    data class ReadDeviceApps(val homeScreenOnly: Boolean, val rawInput: String) : ParsedCommand
    data class AskAi(val prompt: String) : ParsedCommand
}

object CommandRouter {

    fun route(
        rawText: String,
        routines: List<RoutineEntity>,
        plugins: List<PluginCommandEntity>
    ): ParsedCommand {
        val text = rawText.trim()
        val lower = text.lowercase()
        val isBangla = text.any { it in '\u0980'..'\u09FF' }

        // 0. Daily Morning Briefing ("গুড মর্নিং জার্ভিস" / "Good Morning JARVIS")
        val isMorningBriefing = lower == "good morning" ||
            lower.contains("good morning jarvis") ||
            lower.contains("morning briefing") ||
            lower.contains("daily briefing") ||
            text.contains("গুড মর্নিং") ||
            text.contains("শুভ সকাল") ||
            text.contains("মর্নিং ব্রিফিং")
        if (isMorningBriefing) {
            return ParsedCommand.DailyMorningBriefing(isBangla = isBangla)
        }

        // 0b. Real-Time Voice Translator ("দোভাষী মোড" / "Translator Mode")
        val isTranslatorCmd = lower.contains("translator mode") ||
            lower.contains("voice translator") ||
            lower.contains("start translator") ||
            lower.contains("stop translator") ||
            lower.contains("exit translator") ||
            lower.contains("close translator") ||
            lower == "translator" ||
            text.contains("দোভাষী") ||
            text.contains("অনুবাদ মোড")
        if (isTranslatorCmd) {
            val turnOff = lower.contains("stop") ||
                lower.contains("off") ||
                lower.contains("close") ||
                lower.contains("exit") ||
                text.contains("বন্ধ")
            val pair = when {
                lower.contains("hindi") || text.contains("হিন্দি") -> TranslatorLanguagePair.BN_HI
                lower.contains("english") || text.contains("ইংরেজি") -> TranslatorLanguagePair.BN_EN
                else -> null
            }
            return ParsedCommand.ToggleTranslatorMode(
                enable = !turnOff,
                pair = pair,
                isBangla = isBangla
            )
        }

        // 0c. Live Screen Assistant ("স্ক্রিনে কী লেখা আছে", "Read my screen", "এই মেসেজটার উত্তর লিখে দাও")
        val isDraftReplyCmd = text.contains("মেসেজটার উত্তর") ||
            text.contains("মেসেজের উত্তর") ||
            text.contains("উত্তর লিখে দাও") ||
            text.contains("রিপ্লাই লিখে দাও") ||
            lower.contains("draft a reply") ||
            lower.contains("write a reply") ||
            lower.contains("reply to this message") ||
            lower.contains("suggest a reply")
        if (isDraftReplyCmd) {
            return ParsedCommand.AnalyzeScreen(
                mode = ScreenAssistMode.DRAFT_SMART_REPLY,
                rawInput = text,
                isBangla = isBangla
            )
        }
        val isReadScreenCmd = (
            (text.contains("স্ক্রিনে") || text.contains("স্ক্রিন")) &&
                (text.contains("কী লেখা") || text.contains("কি লেখা") || text.contains("পড়ে শোনাও") ||
                    text.contains("পড়ে শোনাও") || text.contains("বুঝিয়ে দাও") || text.contains("বুঝিয়ে দাও") ||
                    text.contains("অনুবাদ") || text.contains("ব্যাখ্যা"))
            ) ||
            lower.contains("read my screen") ||
            lower.contains("read the screen") ||
            lower.contains("explain my screen") ||
            lower.contains("summarize my screen") ||
            lower.contains("what is on my screen") ||
            lower.contains("what's on my screen") ||
            lower.contains("translate my screen")
        if (isReadScreenCmd) {
            val mode = if (isBangla || lower.contains("bangla") || lower.contains("bengali") || lower.contains("translate")) {
                ScreenAssistMode.EXPLAIN_TRANSLATE_BN
            } else {
                ScreenAssistMode.SUMMARIZE_READ
            }
            return ParsedCommand.AnalyzeScreen(
                mode = mode,
                rawInput = text,
                isBangla = isBangla
            )
        }

        // 0d. Suit Diagnostics ("সিস্টেম রিপোর্ট দাও" / "System Diagnostics")
        val isSuitDiagnostics = lower.contains("system diagnostics") ||
            lower.contains("suit diagnostics") ||
            lower.contains("system report") ||
            lower.contains("phone diagnostics") ||
            lower.contains("device diagnostics") ||
            text.contains("সিস্টেম রিপোর্ট") ||
            text.contains("সিস্টেম ডায়াগনস্টিক") ||
            text.contains("সিস্টেম ডায়াগনস্টিক") ||
            text.contains("ফোনের অবস্থা") ||
            text.contains("স্যুট রিপোর্ট")
        if (isSuitDiagnostics) {
            return ParsedCommand.RunSuitDiagnostics(isBangla = isBangla)
        }

        // 1. Check exact or contained Routine trigger phrases
        routines.firstOrNull { routine ->
            routine.isEnabled &&
                routine.triggerPhrase.isNotBlank() &&
                (lower.contains(routine.triggerPhrase.trim().lowercase()) ||
                    lower.contains(routine.name.trim().lowercase()))
        }?.let { return ParsedCommand.RunRoutine(it) }

        // 2. Check custom Plugin trigger phrases
        plugins.firstOrNull { plugin ->
            plugin.isEnabled &&
                plugin.triggerPhrase.isNotBlank() &&
                lower.contains(plugin.triggerPhrase.trim().lowercase())
        }?.let { return ParsedCommand.RunPlugin(it, text) }

        // 2b. Voice-Activated Incoming Call Answering (Bangla & English)
        if (CallAnswerCommandMatcher.isAnswerCallCommand(text)) {
            return ParsedCommand.AnswerIncomingCall(text)
        }

        // 2b-2. Multi-Platform Scheduled Photo Sender voice trigger (Bangla & English)
        ScheduledPhotoCommandParser.parse(text)?.let { parsedSchedule ->
            return ParsedCommand.SchedulePhotos(parsedSchedule, text)
        }

        // 2c. Natural Bilingual WhatsApp Message Composer & Auto-Sender
        WhatsAppCommandParser.parse(text)?.let { wa ->
            if (wa.recipientQuery.isNotBlank()) {
                return ParsedCommand.SendWhatsAppMessage(
                    recipientQuery = wa.recipientQuery,
                    messageBody = wa.messageBody,
                    rawInput = text
                )
            }
        }

        // 3. Undo command
        if (lower == "undo" || lower == "undo last action" || lower.contains("আনডু")) {
            return ParsedCommand.UndoLastAction
        }

        // 4. Long-Term Memory capture ("remember that..." / "মনে রেখো..." / "মনে রাখো...")
        val rememberRegex = Regex(
            "^(?:remember(?:\\s+that)?|save\\s+memory|note\\s+that|মনে\\s+রেখো|মনে\\s+রাখো|মনে\\s+রাখবে|মনে\\s+রেখে\\s+দাও)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        )
        rememberRegex.find(text)?.let { match ->
            val fact = match.groupValues[1].trim()
            val parts = fact.split(" is ", ":", "=", " হলো ", " হল ", limit = 2)
            val key = parts.first().trim().take(48).ifBlank { "Personal Note" }
            val value = if (parts.size > 1) parts[1].trim() else fact
            val category = inferMemoryCategory(fact)
            return ParsedCommand.RememberFact(key = key, value = value, category = category)
        }

        // 4b. Long-Term Memory recall ("আমি কী মনে রাখতে বলেছিলাম?" / "What did I ask you to remember?")
        val isRecallMemory = text.contains("মনে রাখতে বলেছিলাম") ||
            text.contains("কী মনে রেখেছ") ||
            text.contains("কি মনে রেখেছ") ||
            text.contains("আমার মেমোরি") ||
            text.contains("মেমোরি ভল্ট") ||
            lower.contains("what did i ask you to remember") ||
            lower.contains("what did i tell you to remember") ||
            lower.contains("show my memories") ||
            lower.contains("list my memories") ||
            lower.contains("open memory vault") ||
            lower.startsWith("what do you remember")
        if (isRecallMemory) {
            return ParsedCommand.RecallMemories(query = text, isBangla = isBangla)
        }

        // 5. Flashlight control
        if (lower.contains("flashlight") || lower.contains("torch") || text.contains("ফ্ল্যাশলাইট") || text.contains("টর্চ")) {
            val turnOff = lower.contains("off") || text.contains("বন্ধ") || lower.contains("disable") || text.contains("নিভিয়ে") || text.contains("নিভিয়ে")
            return ParsedCommand.ToggleFlashlight(enable = !turnOff)
        }

        // 5b. Ringer Mode control (Silent / Vibrate / Normal)
        val isSilentCmd = lower.contains("silent mode") ||
            lower.contains("put phone on silent") ||
            lower.contains("make phone silent") ||
            lower.contains("mute ringer") ||
            text.contains("সাইলেন্ট করো") ||
            text.contains("সাইলেন্ট কর") ||
            text.contains("সাইলেন্ট মোড")
        if (isSilentCmd) {
            return ParsedCommand.SetRingerMode(RingerModeTarget.SILENT, isBangla = isBangla)
        }
        val isVibrateCmd = lower.contains("vibrate mode") ||
            lower.contains("put phone on vibrate") ||
            lower.contains("make phone vibrate") ||
            text.contains("ভাইব্রেট করো") ||
            text.contains("ভাইব্রেট কর") ||
            text.contains("ভাইব্রেট মোড")
        if (isVibrateCmd) {
            return ParsedCommand.SetRingerMode(RingerModeTarget.VIBRATE, isBangla = isBangla)
        }
        val isNormalRingerCmd = lower.contains("normal mode") ||
            lower.contains("ringer normal") ||
            lower.contains("ring mode") ||
            lower.contains("unmute phone") ||
            lower.contains("unmute ringer") ||
            text.contains("নরমাল করো") ||
            text.contains("নরমাল কর") ||
            text.contains("নরমাল মোড") ||
            text.contains("রিং মোড")
        if (isNormalRingerCmd) {
            return ParsedCommand.SetRingerMode(RingerModeTarget.NORMAL, isBangla = isBangla)
        }

        // 6. System Settings shortcuts (Wi-Fi / Bluetooth / Brightness)
        if ((lower.contains("wifi") || lower.contains("wi-fi") || text.contains("ওয়াইফাই") || text.contains("ওয়াইফাই")) &&
            (lower.contains("open") || lower.contains("setting") || lower.contains("toggle") || lower.contains("turn") ||
                text.contains("খোলো") || text.contains("চালু") || text.contains("বন্ধ") || text.contains("সেটিং"))
        ) {
            return ParsedCommand.OpenSetting("wifi")
        }
        if ((lower.contains("bluetooth") || text.contains("ব্লুটুথ")) &&
            (lower.contains("open") || lower.contains("setting") || lower.contains("toggle") || lower.contains("turn") ||
                text.contains("খোলো") || text.contains("চালু") || text.contains("বন্ধ") || text.contains("সেটিং"))
        ) {
            return ParsedCommand.OpenSetting("bluetooth")
        }
        if ((lower.contains("brightness") || lower.contains("display")) &&
            (lower.contains("open") || lower.contains("setting") || lower.contains("adjust"))
        ) {
            return ParsedCommand.OpenSetting("brightness")
        }

        // 7. Voice-Activated Music, Streaming, Local Audio & Universal Media/Volume Controls
        MediaCommandParser.parse(text)?.let { mediaIntent ->
            return when (mediaIntent) {
                is ParsedMediaIntent.GlobalControl -> {
                    ParsedCommand.MediaPlaybackControl(mediaIntent.action, mediaIntent.isBangla)
                }
                is ParsedMediaIntent.SetVolumePercent -> {
                    ParsedCommand.SetVolume(mediaIntent.percent)
                }
                is ParsedMediaIntent.PlayLocalAudio -> {
                    ParsedCommand.PlayLocalMedia(mediaIntent.query, mediaIntent.isBangla)
                }
                is ParsedMediaIntent.PlayStreaming -> {
                    ParsedCommand.PlayStreamingMedia(mediaIntent.query, mediaIntent.provider, mediaIntent.isBangla)
                }
            }
        }

        // 7a. Fallback Volume Settings shortcut
        if (lower.contains("volume") || text.contains("ভলিউম")) {
            return ParsedCommand.OpenSetting("volume")
        }

        // 7b. Home Screen & Installed Apps Reader (Bilingual Bangla & English)
        val asksHomeScreenApps = (
            (lower.contains("home screen") || lower.contains("homescreen")) &&
                (lower.contains("app") || lower.contains("icon") || lower.contains("what") ||
                    lower.contains("list") || lower.contains("read") || lower.contains("show") || lower.contains("tell"))
            ) || (
            (text.contains("হোম স্ক্রিন") || text.contains("হোমস্ক্রিন") || text.contains("হোমে")) &&
                (text.contains("অ্যাপ") || text.contains("কী কী") || text.contains("কি কি") ||
                    text.contains("বলো") || text.contains("দেখাও") || text.contains("তালিকা"))
            )
        if (asksHomeScreenApps) {
            return ParsedCommand.ReadDeviceApps(homeScreenOnly = true, rawInput = text)
        }

        val asksInstalledApps = (
            (lower.contains("installed app") || lower.contains("my apps") || lower.contains("all apps") ||
                lower.contains("list app") || lower.contains("list my app") ||
                (lower.contains("what apps") && (lower.contains("have") || lower.contains("phone") || lower.contains("device") || lower.contains("installed"))))
            ) || (
            (text.contains("অ্যাপ") || text.contains("অ্যাপস")) &&
                (text.contains("ইনস্টল") || text.contains("ইন্সটল") || text.contains("তালিকা") ||
                    text.contains("লিস্ট") || text.contains("ফোনে") || text.contains("কী কী") || text.contains("কি কি")) &&
                !text.contains("খোলো") && !text.contains("ওপেন")
            )
        if (asksInstalledApps) {
            return ParsedCommand.ReadDeviceApps(homeScreenOnly = false, rawInput = text)
        }

        // 8. Open installed app (English + Bangla "<App> খোলো")
        val openAppRegex = Regex("^(?:open|launch|start)\\s+([a-zA-Z0-9 ._-]{2,40})$", RegexOption.IGNORE_CASE)
        openAppRegex.find(text)?.let { match ->
            val target = match.groupValues[1].trim()
            if (target.lowercase() !in listOf("settings", "wifi", "bluetooth", "display", "brightness", "recents", "notifications")) {
                return ParsedCommand.OpenApp(target)
            }
        }
        val bnOpenAppRegex = Regex("^(.{2,35})\\s+(?:অ্যাপ\\s+)?(?:খোলো|ওপেন\\s*করো|চালু\\s*করো)$")
        bnOpenAppRegex.find(text)?.let { match ->
            val target = match.groupValues[1].trim()
            if (target.isNotBlank() && !target.contains("সেটিং") && !target.contains("নোটিফিকেশন")) {
                return ParsedCommand.OpenApp(target)
            }
        }

        // 9. Communication (SMS / WhatsApp / Email)
        if (lower.startsWith("send whatsapp") || lower.startsWith("whatsapp ")) {
            val remainder = text.replace(Regex("^(?:send\\s+)?whatsapp\\s*(?:to\\s+)?", RegexOption.IGNORE_CASE), "")
            val (recipient, body) = splitRecipientAndBody(remainder)
            return ParsedCommand.SendWhatsAppMessage(recipient, body, text)
        }
        if (lower.startsWith("send sms") || lower.startsWith("send message") || text.startsWith("মেসেজ পাঠাও")) {
            val remainder = text
                .replace(Regex("^(?:send\\s+(?:sms|message)|মেসেজ\\s+পাঠাও)\\s*(?:to\\s+)?", RegexOption.IGNORE_CASE), "")
            val (recipient, body) = splitRecipientAndBody(remainder)
            return ParsedCommand.SendMessage("SMS", recipient, body)
        }
        if (lower.startsWith("send email") || lower.startsWith("email ")) {
            val remainder = text.replace(Regex("^(?:send\\s+)?email\\s*(?:to\\s+)?", RegexOption.IGNORE_CASE), "")
            val (recipient, body) = splitRecipientAndBody(remainder)
            return ParsedCommand.SendMessage("EMAIL", recipient, body)
        }

        // 10. YouTube playback search
        val ytRegex = Regex("^(?:play|youtube|watch)\\s+(.+?)(?:\\s+on\\s+youtube)?$", RegexOption.IGNORE_CASE)
        if (lower.contains("youtube") || lower.startsWith("play ")) {
            val query = ytRegex.find(text)?.groupValues?.getOrNull(1)
                ?: text.replace(Regex("youtube|play|search", RegexOption.IGNORE_CASE), "").trim()
            if (query.isNotBlank()) return ParsedCommand.YouTubeSearch(query)
        }

        // 11. Explicit Google web search browser launch
        val searchRegex = Regex("^(?:google\\s+search|search\\s+web\\s+for|গুগল\\s+সার্চ)\\s+(.+)$", RegexOption.IGNORE_CASE)
        searchRegex.find(text)?.let { match ->
            return ParsedCommand.WebSearch(match.groupValues[1].trim())
        }

        // 12. Reminders & Alarms
        val reminderRegex = Regex("^(?:remind\\s+me(?:\\s+to)?|set\\s+(?:a\\s+)?(?:reminder|alarm)(?:\\s+to|\\s+for)?|রিমাইন্ডার\\s+সেট\\s+করো)\\s+(.+)$", RegexOption.IGNORE_CASE)
        reminderRegex.find(text)?.let { match ->
            val rawTask = match.groupValues[1].trim()
            val minMatch = Regex("in\\s+(\\d+)\\s*(?:min|minute|minutes)", RegexOption.IGNORE_CASE).find(rawTask)
            val hrMatch = Regex("in\\s+(\\d+)\\s*(?:hr|hour|hours)", RegexOption.IGNORE_CASE).find(rawTask)
            val delayMin = when {
                minMatch != null -> minMatch.groupValues[1].toIntOrNull() ?: 15
                hrMatch != null -> (hrMatch.groupValues[1].toIntOrNull() ?: 1) * 60
                else -> 15
            }
            val cleanedTitle = rawTask
                .replace(Regex("\\s*in\\s+\\d+\\s*(?:min|minute|minutes|hr|hour|hours)", RegexOption.IGNORE_CASE), "")
                .trim()
                .ifBlank { rawTask }
            return ParsedCommand.AddReminder(
                title = cleanedTitle,
                delayMinutes = delayMin,
                isAlarm = lower.contains("alarm")
            )
        }

        // 13. Weather quick report
        if (lower.contains("weather") || text.contains("আবহাওয়া") || text.contains("আবহাওয়া")) {
            val cityMatch = Regex("(?:in|for|at)\\s+([a-zA-Z ]{2,30})", RegexOption.IGNORE_CASE).find(text)
            return ParsedCommand.WeatherLookup(cityMatch?.groupValues?.getOrNull(1)?.trim())
        }

        // 14. Flight lookup
        if (lower.contains("flight") || text.contains("ফ্লাইট")) {
            return ParsedCommand.FlightLookup(text)
        }

        // 15. Hands-Free Android Accessibility Actions (Global, Gestures, Click by text, Assist Typing)
        if (lower == "go back" || lower == "back" || text == "পিছনে যাও") {
            return ParsedCommand.AccessibilityGlobal(SafeGlobalAction.BACK)
        }
        if (lower == "go home" || lower == "home screen" || text == "হোমে যাও") {
            return ParsedCommand.AccessibilityGlobal(SafeGlobalAction.HOME)
        }
        if (lower == "open recents" || lower == "recent apps" || lower == "recents") {
            return ParsedCommand.AccessibilityGlobal(SafeGlobalAction.RECENTS)
        }
        if (lower == "open notifications" || lower == "show notifications" || text.contains("নোটিফিকেশন খোলো")) {
            return ParsedCommand.AccessibilityGlobal(SafeGlobalAction.NOTIFICATIONS)
        }
        if (lower.contains("take screenshot") || lower == "screenshot" || text.contains("স্ক্রিনশট")) {
            return ParsedCommand.AccessibilityGlobal(SafeGlobalAction.SCREENSHOT)
        }
        if (lower.contains("scroll down") || text.contains("নিচে স্ক্রল")) {
            return ParsedCommand.AccessibilityGesture(SafeGestureDirection.SCROLL_DOWN)
        }
        if (lower.contains("scroll up") || text.contains("উপরে স্ক্রল")) {
            return ParsedCommand.AccessibilityGesture(SafeGestureDirection.SCROLL_UP)
        }
        if (lower.contains("swipe left") || text.contains("বামে সোয়াইপ")) {
            return ParsedCommand.AccessibilityGesture(SafeGestureDirection.SWIPE_LEFT)
        }
        if (lower.contains("swipe right") || text.contains("ডানে সোয়াইপ")) {
            return ParsedCommand.AccessibilityGesture(SafeGestureDirection.SWIPE_RIGHT)
        }
        val tapRegex = Regex("^(?:tap|click|press|ট্যাপ|ক্লিক)\\s+(?:on\\s+)?(.+)$", RegexOption.IGNORE_CASE)
        tapRegex.find(text)?.let { match ->
            val target = match.groupValues[1].trim()
            if (target.isNotBlank()) return ParsedCommand.AccessibilityClick(target)
        }
        val typeRegex = Regex("^(?:type|enter\\s+text|টাইপ\\s+করো)\\s+(.+)$", RegexOption.IGNORE_CASE)
        typeRegex.find(text)?.let { match ->
            val toType = match.groupValues[1].trim()
            if (toType.isNotBlank()) return ParsedCommand.AccessibilityType(toType)
        }

        // 16. Default: Route to Gemini AI Logic with Google Search Grounding & Memory Vault
        return ParsedCommand.AskAi(text)
    }

    private fun splitRecipientAndBody(input: String): Pair<String, String> {
        val trimmed = input.trim()
        val separators = listOf(" saying ", " message ", " text ", ":", " - ")
        for (sep in separators) {
            val idx = trimmed.indexOf(sep, ignoreCase = true)
            if (idx > 0) {
                return trimmed.substring(0, idx).trim() to trimmed.substring(idx + sep.length).trim()
            }
        }
        return "" to trimmed
    }

    private fun inferMemoryCategory(fact: String): String {
        val lower = fact.lowercase()
        return when {
            lower.contains("birthday") || lower.contains("anniversary") || lower.contains("date") ||
                fact.contains("জন্মদিন") || fact.contains("তারিখ") -> "Dates"
            lower.contains("key") || lower.contains("wallet") || lower.contains("passport") ||
                lower.contains("kept") || lower.contains("drawer") || lower.contains("bag") ||
                fact.contains("চাবি") || fact.contains("রেখেছি") || fact.contains("ড্রয়ার") || fact.contains("ব্যাগ") -> "Items"
            lower.contains("meeting") || lower.contains("project") || lower.contains("office") ||
                fact.contains("অফিস") || fact.contains("মিটিং") -> "Work"
            else -> "Personal"
        }
    }
}
