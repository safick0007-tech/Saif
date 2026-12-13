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
    data class ExplainInstalledApps(val specificAppQuery: String?, val rawInput: String) : ParsedCommand
    data class RunInAppTask(val appQuery: String, val taskGoal: String, val rawInput: String) : ParsedCommand
    data class ToggleHandsFreePilot(val enable: Boolean, val rawInput: String) : ParsedCommand
    data class GuideAppScreen(val appQuery: String?, val rawInput: String) : ParsedCommand
    data class CurrentScreenTask(val goal: String, val rawInput: String) : ParsedCommand
    data class SmartComposeAndType(
        val instruction: String,
        val targetAppQuery: String? = null,
        val recipientName: String? = null,
        val autoSend: Boolean = false,
        val rawInput: String
    ) : ParsedCommand
    data class ToggleGirlfriendMode(
        val enable: Boolean,
        val rawInput: String,
        val startSpokenEnglish: Boolean = false
    ) : ParsedCommand
    data class OpenIslamicDeenHub(
        val tab: com.example.core.islamic.IslamicHubTab,
        val rawInput: String
    ) : ParsedCommand
    data class OpenNewsSportsHub(
        val tab: com.example.core.news.NewsSportsHubTab,
        val rawInput: String
    ) : ParsedCommand
    data class ScanUserMood(val rawInput: String) : ParsedCommand
    data class OpenYouTubeStudio(
        val subTab: com.example.core.ytstudio.StudioSubTab,
        val topic: String = "",
        val autoTriggerAction: Boolean = false,
        val isBangla: Boolean = true
    ) : ParsedCommand
    data class AskAi(val prompt: String) : ParsedCommand
}

object CommandRouter {

    fun route(
        rawText: String,
        routines: List<RoutineEntity>,
        plugins: List<PluginCommandEntity>
    ): ParsedCommand {
        val rawTrimmed = rawText.trim()
        val text = rawTrimmed
            .replace(
                Regex("^(?:hey\\s+|ok\\s+|hello\\s+|হে\\s+|হ্যালো\\s+|ওহে\\s+)?(?:jarvis|জার্ভিস|জারভিস)[,।:\\s-]+", RegexOption.IGNORE_CASE),
                ""
            )
            .trim()
            .ifBlank { rawTrimmed }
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

        // 0d2. YouTube Viral Studio & Creator Growth commands
        val isYtStudioOpen = lower.contains("youtube studio") ||
            lower.contains("yt studio") ||
            lower.contains("viral studio") ||
            lower.contains("creator studio") ||
            text.contains("ইউটিউব স্টুডিও") ||
            text.contains("ভাইরাল স্টুডিও") ||
            text.contains("ক্রিয়েটর স্টুডিও") ||
            text.contains("ক্রিয়েটর স্টুডিও")
        val isYtViralScan = lower.contains("viral video") ||
            lower.contains("viral trend") ||
            lower.contains("check viral") ||
            text.contains("ভাইরাল ভিডিও") ||
            text.contains("ভাইরাল ট্রেন্ড") ||
            text.contains("কি ভিডিও ভাইরাল") ||
            text.contains("কী ভিডিও ভাইরাল") ||
            (text.contains("ভিউ") && (text.contains("বাড়") || text.contains("বাড়") || text.contains("চ্যানেল")))
        val isYtVideoReview = lower.contains("review my video") ||
            lower.contains("video critic") ||
            lower.contains("check my video") ||
            (text.contains("ভিডিও") && (text.contains("রিভিউ") || text.contains("ভুল") || text.contains("চেক করে দাও")))
        val isYtChannelCreate = lower.contains("create youtube channel") ||
            lower.contains("channel branding") ||
            lower.contains("channel kit") ||
            (text.contains("চ্যানেল") && (text.contains("ক্রিয়েট") || text.contains("ক্রিয়েট") || text.contains("তৈরি") || text.contains("খুল")))
        val isYtPromptCmd = (lower.contains("ai video prompt") || lower.contains("viral prompt") ||
            text.contains("ভিডিও প্রম্পট") || text.contains("ভাইরাল প্রম্পট") ||
            text.contains("টাইটেল ডিসক্রিপশন") || text.contains("টাইটেল ও ট্যাগ"))
        val isYtScheduleCmd = (lower.contains("schedule video") || lower.contains("best time to upload") ||
            (text.contains("ভিডিও") && (text.contains("সিডিউল") || text.contains("কোন টাইমে") || text.contains("কোন সময়ে") || text.contains("কোন সময়ে"))))

        when {
            isYtVideoReview -> return ParsedCommand.OpenYouTubeStudio(
                subTab = com.example.core.ytstudio.StudioSubTab.VIDEO_CRITIC,
                isBangla = isBangla
            )
            isYtChannelCreate -> return ParsedCommand.OpenYouTubeStudio(
                subTab = com.example.core.ytstudio.StudioSubTab.CHANNEL_KIT,
                autoTriggerAction = true,
                isBangla = isBangla
            )
            isYtScheduleCmd -> return ParsedCommand.OpenYouTubeStudio(
                subTab = com.example.core.ytstudio.StudioSubTab.SCHEDULER,
                isBangla = isBangla
            )
            isYtPromptCmd -> return ParsedCommand.OpenYouTubeStudio(
                subTab = com.example.core.ytstudio.StudioSubTab.AI_PROMPT,
                topic = text,
                autoTriggerAction = true,
                isBangla = isBangla
            )
            isYtViralScan -> return ParsedCommand.OpenYouTubeStudio(
                subTab = com.example.core.ytstudio.StudioSubTab.INBOX,
                autoTriggerAction = true,
                isBangla = isBangla
            )
            isYtStudioOpen -> return ParsedCommand.OpenYouTubeStudio(
                subTab = com.example.core.ytstudio.StudioSubTab.INBOX,
                isBangla = isBangla
            )
        }

        // 0e. Girlfriend Mode toggle ("গার্লফ্রেন্ড মোড চালু/ওপেন করো") & Loving Spoken English Coach trigger
        val mentionsGirlfriendMode = lower.contains("girlfriend mode") ||
            lower.contains("gf mode") ||
            lower.contains("girlfriend mood") ||
            text.contains("গার্লফ্রেন্ড মোড") ||
            text.contains("গার্লফ্রেন্ড মুড") ||
            text.contains("গার্লফ্রেন্ডের মতো কথা") ||
            text.contains("গার্লফ্রেন্ডের মত কথা") ||
            text.contains("জার্ভিস মোডে ফিরে")
        val asksSpokenEnglish = com.example.core.ai.GirlfriendSpokenEnglishCoach.isSpokenEnglishRequest(text)
        if (mentionsGirlfriendMode || asksSpokenEnglish) {
            val turnOff = mentionsGirlfriendMode && !asksSpokenEnglish && (
                lower.contains("off") ||
                    lower.contains("stop") ||
                    lower.contains("disable") ||
                    lower.contains("exit") ||
                    lower.contains("close") ||
                    text.contains("বন্ধ") ||
                    text.contains("অফ") ||
                    text.contains("ফিরে যাও") ||
                    text.contains("ফিরে এসো") ||
                    text.contains("জার্ভিস মোডে")
                )
            return ParsedCommand.ToggleGirlfriendMode(
                enable = !turnOff,
                rawInput = text,
                startSpokenEnglish = asksSpokenEnglish
            )
        }

        // 0e-2. Islamic Deen Hub inside Girlfriend Mode ("কোরআন শরীফ খোলো" / "বুখারী শরীফ দেখাও" / "নামাজ শিক্ষা ওপেন করো" / "ইসলামের ইতিহাস দেখাও")
        val islamicHubTab = com.example.core.islamic.GirlfriendIslamicGuideCoach.detectHubOpenTab(text)
        if (islamicHubTab != null) {
            return ParsedCommand.OpenIslamicDeenHub(
                tab = islamicHubTab,
                rawInput = text
            )
        }

        // 0e-3. Live News & Sports Hub inside Girlfriend Mode ("দেশের খবর দেখাও" / "বিদেশের নিউজ খোলো" / "লাইভ ক্রিকেট স্কোর দেখাও" / "খেলাধুলার খবর দেখাও")
        val newsSportsTab = com.example.core.news.GirlfriendNewsSportsCoach.detectHubOpenTab(text)
        if (newsSportsTab != null) {
            return ParsedCommand.OpenNewsSportsHub(
                tab = newsSportsTab,
                rawInput = text
            )
        }

        // 0f. Instant Mood Sensor Scan ("আমার মুড চেক করো" / "আমাকে দেখতে পাচ্ছ?" / "check my mood")
        val isMoodScanCmd = lower.contains("check my mood") ||
            lower.contains("scan my mood") ||
            lower.contains("detect my mood") ||
            lower.contains("read my mood") ||
            lower.contains("how do i look") ||
            lower.contains("what is my mood") ||
            lower.contains("what's my mood") ||
            lower.contains("can you see me") ||
            lower.contains("do you see me") ||
            lower.contains("am i smiling") ||
            lower.contains("am i crying") ||
            text.contains("আমার মুড চেক") ||
            text.contains("মুড চেক কর") ||
            text.contains("আমার মুড কেমন") ||
            text.contains("আমার মন কেমন") ||
            text.contains("মুখ দেখে মুড") ||
            text.contains("মুখ দেখে বলো") ||
            text.contains("মুড স্ক্যান") ||
            text.contains("মুড সেন্সর চেক") ||
            text.contains("আমাকে দেখতে পাচ্ছ") ||
            text.contains("আমাকে দেখতে পারছ") ||
            text.contains("আমাকে দেখছ") ||
            text.contains("আমার মুখ দেখো") ||
            text.contains("আমি কি হাসছি") ||
            text.contains("আমি কি কাঁদছি") ||
            text.contains("আমার চেহারা দেখে")
        if (isMoodScanCmd) {
            return ParsedCommand.ScanUserMood(rawInput = text)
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

        // 2b-3. Smart AI Polished Message Composer & Direct Typing inside WhatsApp / ANY App
        // Matches: "আমার এই মেসেজটা টাইপিং করে দাও...", "গুছিয়ে টাইপিং করে দাও...", "সুন্দর করে মেসেজ লিখে দাও...",
        // "হোয়াটসঅ্যাপে রাহুলকে গুছিয়ে মেসেজ টাইপ করে দাও...", "polish and type a message..."
        val wantsPolishedComposeType = (
            (text.contains("গুছিয়ে") || text.contains("গুছিয়ে") || text.contains("সুন্দর করে") ||
                text.contains("ভালো করে") || text.contains("ভালোভাবে") || text.contains("ইংরেজিতে") ||
                text.contains("টাইপিং করে") || text.contains("টাইপ করে") || text.contains("লিখে দাও")) &&
                (text.contains("মেসেজ") || text.contains("টাইপিং") || text.contains("টাইপ") ||
                    text.contains("লিখে দাও") || text.contains("লেখো") || text.contains("লিখো") ||
                    text.contains("হোয়াটসঅ্যাপ") || text.contains("হোয়াটসঅ্যাপ") || lower.contains("whatsapp"))
            ) || (
            (lower.contains("compose") || lower.contains("polish") || lower.contains("draft") ||
                lower.contains("write nicely") || lower.contains("write a nice")) &&
                (lower.contains("type") || lower.contains("message") || lower.contains("whatsapp") || lower.contains("chat"))
            )
        if (wantsPolishedComposeType &&
            !text.contains("মেসেজটার উত্তর") &&
            !text.contains("মেসেজের উত্তর")
        ) {
            val autoSend = text.contains("সেন্ড") ||
                text.contains("পাঠিয়ে দাও") ||
                text.contains("পাঠিয়ে দাও") ||
                text.contains("পাঠাও") ||
                lower.contains("and send") ||
                lower.contains("then send")
            val targetApp = when {
                lower.contains("whatsapp") || text.contains("হোয়াটসঅ্যাপ") || text.contains("হোয়াটসঅ্যাপ") -> "WhatsApp"
                lower.contains("messenger") || text.contains("মেসেঞ্জার") -> "Messenger"
                lower.contains("telegram") || text.contains("টেলিগ্রাম") -> "Telegram"
                lower.contains("instagram") || text.contains("ইনস্টাগ্রাম") -> "Instagram"
                lower.contains("gmail") || text.contains("জিমেইল") -> "Gmail"
                else -> null
            }
            val recipientBn = Regex("(?:^|\\s)([^\\s,।]{2,20})কে\\s+(?:হোয়াটসঅ্যাপে|হোয়াটসঅ্যাপে|মেসেজ|সুন্দর|গুছিয়ে|গুছিয়ে|ভালো|টাইপ|লিখে)")
                .find(text)?.groupValues?.getOrNull(1)?.trim()
                ?.takeUnless { it in listOf("আমাকে", "তাকে", "এটাকে", "মেসেজটাকে", "কথাটাকে") }
            val recipientEn = Regex("(?i)(?:to|for)\\s+([A-Za-z][A-Za-z .]{1,22}?)\\s+(?:on whatsapp|saying|that|about|in whatsapp)")
                .find(text)?.groupValues?.getOrNull(1)?.trim()
            return ParsedCommand.SmartComposeAndType(
                instruction = text,
                targetAppQuery = targetApp,
                recipientName = recipientBn ?: recipientEn,
                autoSend = autoSend,
                rawInput = text
            )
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

        // 6b. Ultra-Fast Hands-Free Screen Gestures, Navigation, Direct Typing, Send & On-Screen Video Play
        // Placed ahead of Media/YouTube parsers so rapid Pilot commands execute instantaneously (<50ms)
        if (lower == "go back" || lower == "back" || lower == "press back" ||
            text == "পিছনে যাও" || text == "পেছনে যাও" || text == "ব্যাকে যাও" ||
            text == "ব্যাক করো" || text == "ব্যাক কর" || text == "ব্যাক" || text == "আগের পেজে যাও"
        ) {
            return ParsedCommand.AccessibilityGlobal(SafeGlobalAction.BACK)
        }
        if (lower == "go home" || lower == "home screen" || lower == "go to home" ||
            text == "হোমে যাও" || text == "হোম স্ক্রিনে যাও" || text == "হোম স্ক্রিন" || text == "হোম"
        ) {
            return ParsedCommand.AccessibilityGlobal(SafeGlobalAction.HOME)
        }
        if (lower == "open recents" || lower == "recent apps" || lower == "recents" ||
            text == "রিসেন্ট অ্যাপ" || text == "রিসেন্ট অ্যাপস" || text == "রিসেন্টস"
        ) {
            return ParsedCommand.AccessibilityGlobal(SafeGlobalAction.RECENTS)
        }
        if (lower == "open notifications" || lower == "show notifications" ||
            text.contains("নোটিফিকেশন খোলো") || text.contains("নোটিফিকেশন নামাও") || text.contains("নোটিফিকেশন দেখাও")
        ) {
            return ParsedCommand.AccessibilityGlobal(SafeGlobalAction.NOTIFICATIONS)
        }
        if (lower.contains("take screenshot") || lower == "screenshot" || text.contains("স্ক্রিনশট")) {
            return ParsedCommand.AccessibilityGlobal(SafeGlobalAction.SCREENSHOT)
        }

        // Scroll Down (finger drags bottom-to-top to reveal content below)
        val isScrollDown = lower.contains("scroll down") ||
            lower.contains("swipe up") ||
            lower.contains("next reel") ||
            lower.contains("next video") ||
            lower.contains("next short") ||
            text.contains("নিচের থেকে উপরে") ||
            text.contains("নিচে থেকে উপরে") ||
            text.contains("নিচ থেকে উপরে") ||
            text.contains("উপরের দিকে টান") ||
            text.contains("ওপরের দিকে টান") ||
            text.contains("উপরে টান") ||
            text.contains("নিচে স্ক্রল") ||
            text.contains("নিচে নামো") ||
            text.contains("নিচে যাও") ||
            text.contains("স্ক্রল ডাউন") ||
            text.contains("পরের ভিডিও") ||
            text.contains("পরের রিল") ||
            text.contains("নেক্সট রিল") ||
            text.contains("নেক্সট ভিডিও") ||
            text == "স্ক্রল করো" || text == "এসকরোল করো" || text == "স্ক্রল কর"
        if (isScrollDown) {
            return ParsedCommand.AccessibilityGesture(SafeGestureDirection.SCROLL_DOWN)
        }

        // Scroll Up (finger drags top-to-bottom to reveal content above)
        val isScrollUp = lower.contains("scroll up") ||
            lower.contains("swipe down") ||
            lower.contains("previous reel") ||
            lower.contains("previous video") ||
            text.contains("উপরের থেকে নিচে") ||
            text.contains("উপরে থেকে নিচে") ||
            text.contains("ওপরের থেকে নিচে") ||
            text.contains("ওপরে থেকে নিচে") ||
            text.contains("নিচের দিকে টান") ||
            text.contains("নিচে টান") ||
            text.contains("উপরে স্ক্রল") ||
            text.contains("ওপরে স্ক্রল") ||
            text.contains("উপরে ওঠো") ||
            text.contains("উপরে উঠো") ||
            text.contains("উপরে যাও") ||
            text.contains("ওপরে যাও") ||
            text.contains("স্ক্রল আপ") ||
            text.contains("আগের ভিডিও") ||
            text.contains("আগের রিল")
        if (isScrollUp) {
            return ParsedCommand.AccessibilityGesture(SafeGestureDirection.SCROLL_UP)
        }

        // Horizontal Swipes (Left / Right)
        val isSwipeLeft = lower.contains("swipe left") ||
            text.contains("বামে সোয়াইপ") ||
            text.contains("বামে সোয়াইপ") ||
            text.contains("ডান থেকে বামে") ||
            text.contains("বামে টান") ||
            text.contains("বাম দিকে টান") ||
            text.contains("বামে সরা")
        if (isSwipeLeft) {
            return ParsedCommand.AccessibilityGesture(SafeGestureDirection.SWIPE_LEFT)
        }
        val isSwipeRight = lower.contains("swipe right") ||
            text.contains("ডানে সোয়াইপ") ||
            text.contains("ডানে সোয়াইপ") ||
            text.contains("বাম থেকে ডানে") ||
            text.contains("ডানে টান") ||
            text.contains("ডান দিকে টান") ||
            text.contains("ডানে সরা")
        if (isSwipeRight) {
            return ParsedCommand.AccessibilityGesture(SafeGestureDirection.SWIPE_RIGHT)
        }

        // Instant On-Screen Send Button ("সেন্ড করো", "মেসেজ সেন্ড করো", "পাঠিয়ে দাও", "পাঠাও", "send")
        val isBareSendCmd = lower == "send" ||
            lower == "send it" ||
            lower == "send message" ||
            lower == "press send" ||
            lower == "tap send" ||
            text == "সেন্ড" ||
            text == "সেন্ড করো" ||
            text == "সেন্ড কর" ||
            text == "মেসেজ সেন্ড করো" ||
            text == "মেসেজ সেন্ড কর" ||
            text == "মেসেজ পাঠাও" ||
            text == "মেসেজ পাঠিয়ে দাও" ||
            text == "মেসেজ পাঠিয়ে দাও" ||
            text == "পাঠিয়ে দাও" ||
            text == "পাঠিয়ে দাও" ||
            text == "পাঠাও"
        if (isBareSendCmd) {
            return ParsedCommand.CurrentScreenTask(goal = text, rawInput = text)
        }

        // Instant On-Screen Video Play / Tap First Video ("ভিডিও প্লে করো", "ভিডিও পেলে করো", "প্রথম ভিডিও চালাও")
        val isOnScreenVideoPlay = lower == "play video" ||
            lower == "play this video" ||
            lower == "play first video" ||
            lower == "play the first video" ||
            lower == "play second video" ||
            text == "ভিডিও প্লে করো" ||
            text == "ভিডিও প্লে কর" ||
            text == "ভিডিও পেলে করো" ||
            text == "ভিডিও পেলে কর" ||
            text == "ভিডিও চালাও" ||
            text == "ভিডিওটা চালাও" ||
            text == "প্রথম ভিডিও চালাও" ||
            text == "প্রথম ভিডিও প্লে করো" ||
            text == "প্রথম ভিডিও পেলে করো" ||
            text == "দ্বিতীয় ভিডিও চালাও" ||
            text == "দ্বিতীয় ভিডিও চালাও" ||
            text == "প্লে করো" ||
            text == "পেলে করো"
        if (isOnScreenVideoPlay) {
            return ParsedCommand.CurrentScreenTask(goal = text, rawInput = text)
        }

        // Direct Fast Typing (optionally combined with instant Send)
        val fastTypeRegex = Regex(
            "^(?:type|write|enter\\s+text|টাইপ\\s*করো|টাইপ\\s*কর|লেখো|লিখো|লিখে\\s*দাও|মেসেজ\\s*লেখো|মেসেজ\\s*লিখো)\\s+(.+)$",
            RegexOption.IGNORE_CASE
        )
        fastTypeRegex.find(text)?.let { match ->
            val rawPayload = match.groupValues[1].trim()
            if (rawPayload.isNotBlank()) {
                val alsoSend = rawPayload.contains("সেন্ড") ||
                    rawPayload.contains("পাঠিয়ে দাও") ||
                    rawPayload.contains("পাঠিয়ে দাও") ||
                    rawPayload.endsWith("পাঠাও") ||
                    rawPayload.lowercase().endsWith(" and send") ||
                    rawPayload.lowercase().endsWith(" then send")
                return if (alsoSend) {
                    ParsedCommand.CurrentScreenTask(goal = text, rawInput = text)
                } else {
                    ParsedCommand.AccessibilityType(rawPayload)
                }
            }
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

        // 7c.1 Hands-Free Full-Phone Pilot Mode On/Off
        val wantsPilotOn = (
            (text.contains("হ্যান্ডস ফ্রি") || text.contains("হ্যান্ডস-ফ্রি") || text.contains("পাইলট") ||
                text.contains("পুরো ফোন") || text.contains("হাত না দিয়ে") || text.contains("হাত না দিয়ে")) &&
                (text.contains("চালু") || text.contains("অন") || text.contains("চালাও") || text.contains("কাজ করা") || text.contains("শুরু")) &&
                !text.contains("বন্ধ") && !text.contains("অফ")
            ) || (
            (lower.contains("hands free") || lower.contains("hands-free") || lower.contains("full phone") || lower.contains("pilot mode")) &&
                (lower.contains("on") || lower.contains("start") || lower.contains("enable") || lower.contains("control")) &&
                !lower.contains("off") && !lower.contains("stop") && !lower.contains("disable")
            )
        if (wantsPilotOn) {
            return ParsedCommand.ToggleHandsFreePilot(enable = true, rawInput = text)
        }

        val wantsPilotOff = (
            (text.contains("হ্যান্ডস ফ্রি") || text.contains("হ্যান্ডস-ফ্রি") || text.contains("পাইলট") || text.contains("অটোমেশন")) &&
                (text.contains("বন্ধ") || text.contains("অফ") || text.contains("থামাও") || text.contains("স্টপ"))
            ) || (
            (lower.contains("hands free") || lower.contains("hands-free") || lower.contains("pilot") || lower.contains("automation")) &&
                (lower.contains("off") || lower.contains("stop") || lower.contains("disable") || lower.contains("exit"))
            )
        if (wantsPilotOff) {
            return ParsedCommand.ToggleHandsFreePilot(enable = false, rawInput = text)
        }

        // 7c.2 Open App + Live Screen Guideline ("<App> খুলে তার ভিতরে কি কাজ আছে বলো" / "<App> খুলে গাইডলাইন বলো")
        val asksGuideline = text.contains("গাইডলাইন") || text.contains("গাইড লাইন") ||
            text.contains("সব অপশন") || text.contains("ভিতরে কী কী") || text.contains("ভিতরে কি কি") ||
            text.contains("ভেতরে কী কী") || text.contains("ভেতরে কি কি") ||
            text.contains("ভিতরে কি কাজ") || text.contains("ভিতরে কী কাজ") ||
            text.contains("ভেতরে কি কাজ") || text.contains("ভেতরে কী কাজ") ||
            lower.contains("guideline") || lower.contains("guide me") || lower.contains("guide this screen") ||
            lower.contains("what options are on screen")
        if (asksGuideline) {
            val appFromBn = Regex("^(.{2,32}?)\\s*(?:অ্যাপ(?:টা|টি|টার|টির|ের)?\\s*)?(?:খুলে|ওপেন\\s*করে|-?এর|তে)").find(text)
                ?.groupValues?.getOrNull(1)?.trim(' ', '-', ',', '।')
                ?.takeUnless { it.contains("এই") || it.contains("বর্তমান") || it.contains("স্ক্রিন") }
            val appFromEn = Regex("(?i)(?:open|launch)\\s+([a-zA-Z0-9 ._-]{2,32}?)\\s+(?:and|to)\\s+(?:guide|explain|show)").find(text)
                ?.groupValues?.getOrNull(1)?.trim()
            return ParsedCommand.GuideAppScreen(
                appQuery = appFromBn ?: appFromEn,
                rawInput = text
            )
        }

        // 7c.3 Explain installed apps purpose ("আমার ফোনের সব অ্যাপসের কাজ বলো" / "ক্যানভা অ্যাপটার কাজ কী?")
        val isOpenAndActPhrase = text.contains("খুলে") || text.contains("ওপেন করে") ||
            text.contains("ঢুকে") || text.contains("ভিতরে") || text.contains("ভেতরে")
        val asksAppPurpose = !isOpenAndActPhrase && (
            (
                (text.contains("অ্যাপ") || text.contains("অ্যাপস")) &&
                    (text.contains("কাজ") || text.contains("কাজে লাগে") || text.contains("ব্যবহার") || text.contains("কি করে") || text.contains("কী করে"))
                ) || (
                lower.contains("what do my apps do") ||
                    lower.contains("explain my apps") ||
                    lower.contains("explain installed apps") ||
                    lower.contains("purpose of my apps") ||
                    lower.contains("what does") && lower.contains("app do")
                )
            )
        if (asksAppPurpose) {
            val isAllAppsAsk = text.contains("সব অ্যাপ") || text.contains("যতগুলো অ্যাপ") ||
                text.contains("যেসব অ্যাপ") || text.contains("ফোনের অ্যাপ") || text.contains("ফোনে") ||
                lower.contains("my apps") || lower.contains("installed apps") || lower.contains("all apps")
            val specificApp = if (isAllAppsAsk) {
                null
            } else {
                Regex("^(.{2,35}?)\\s*(?:অ্যাপটার|অ্যাপটির|অ্যাপের|অ্যাপটা|অ্যাপ)\\s*(?:কাজ|কী|কি)").find(text)
                    ?.groupValues?.getOrNull(1)?.trim()
                    ?: Regex("(?i)what does\\s+(.{2,35}?)\\s+app\\s+do").find(text)
                        ?.groupValues?.getOrNull(1)?.trim()
            }
            return ParsedCommand.ExplainInstalledApps(specificAppQuery = specificApp, rawInput = text)
        }

        val asksInstalledApps = (
            (lower.contains("installed app") || lower.contains("my apps") || lower.contains("all apps") ||
                lower.contains("list app") || lower.contains("list my app") ||
                (lower.contains("what apps") && (lower.contains("have") || lower.contains("phone") || lower.contains("device") || lower.contains("installed"))))
            ) || (
            (text.contains("অ্যাপ") || text.contains("অ্যাপস")) &&
                (text.contains("ইনস্টল") || text.contains("ইন্সটল") || text.contains("তালিকা") ||
                    text.contains("লিস্ট") || text.contains("ফোনে") || text.contains("কী কী") || text.contains("কি কি")) &&
                !text.contains("খোলো") && !text.contains("ওপেন") && !text.contains("ঢুকে") && !text.contains("খুলে")
            )
        if (asksInstalledApps) {
            return ParsedCommand.ReadDeviceApps(homeScreenOnly = false, rawInput = text)
        }

        // 7d. Safe AI In-App Task Agent ("<App> খুলে <কাজ> করো", "<App>-এ ঢুকে <কাজ> কর", "Open <App> and <task>")
        val bnInAppTaskRegex = Regex(
            "^(.{2,32}?)\\s*(?:অ্যাপ(?:টা|টি|টার|টির|ের)?\\s*)?(?:খুলে|ওপেন\\s*করে|এর\\s*ভিতরে\\s*ঢুকে|ভিতরে\\s*ঢুকে|-?এ\\s*ঢুকে|তে\\s*ঢুকে|-?এ\\s*গিয়ে|-?এ\\s*গিয়ে|তে\\s*গিয়ে|তে\\s*গিয়ে)\\s+(.{3,160})$"
        )
        bnInAppTaskRegex.find(text)?.let { match ->
            val appTarget = match.groupValues[1].trim(' ', '-', ',', '।')
            val goal = match.groupValues[2].trim()
            val isHoloOrCamera = appTarget.contains("ক্যামেরা") || appTarget.contains("হলো") || appTarget.contains("ক্যানভা")
            if (appTarget.length >= 2 && goal.length >= 3 && !isHoloOrCamera) {
                return ParsedCommand.RunInAppTask(appQuery = appTarget, taskGoal = goal, rawInput = text)
            }
        }
        val enInAppTaskRegex = Regex(
            "^(?:open|launch|go to|inside)\\s+([a-zA-Z0-9 ._-]{2,32}?)\\s+(?:and|then|to)\\s+(.{3,160})$",
            RegexOption.IGNORE_CASE
        )
        enInAppTaskRegex.find(text)?.let { match ->
            val appTarget = match.groupValues[1].trim()
            val goal = match.groupValues[2].trim()
            val targetLower = appTarget.lowercase()
            if (targetLower !in listOf("camera", "holo canvas", "holo-canvas") && goal.length >= 3) {
                return ParsedCommand.RunInAppTask(appQuery = appTarget, taskGoal = goal, rawInput = text)
            }
        }

        // 7e. Direct Current-Screen Follow-Up Commands ("এখানে <কাজ> করো", "এখন এর ভিতরে <কাজ> করো")
        val bnCurrentScreenRegex = Regex(
            "^(?:এখন\\s+)?(?:এখানে|এই\\s*অ্যাপে|এই\\s*অ্যাপের\\s*ভিতরে|এর\\s*ভিতরে|ভিতরে|স্ক্রিনে)\\s+(.{3,160})$"
        )
        bnCurrentScreenRegex.find(text)?.let { match ->
            val goal = match.groupValues[1].trim()
            if (goal.length >= 3) {
                return ParsedCommand.CurrentScreenTask(goal = goal, rawInput = text)
            }
        }
        val enCurrentScreenRegex = Regex(
            "^(?:now\\s+)?(?:here|on this screen|inside this app)\\s+(.{3,160})$",
            RegexOption.IGNORE_CASE
        )
        enCurrentScreenRegex.find(text)?.let { match ->
            val goal = match.groupValues[1].trim()
            if (goal.length >= 3) {
                return ParsedCommand.CurrentScreenTask(goal = goal, rawInput = text)
            }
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

        // 15. Hands-Free Android Accessibility Tap/Click & Fallback Typing
        val tapRegex = Regex("^(?:tap|click|press|ট্যাপ|ক্লিক)\\s+(?:on\\s+)?(.+)$", RegexOption.IGNORE_CASE)
        tapRegex.find(text)?.let { match ->
            val target = match.groupValues[1].trim()
            if (target.isNotBlank()) return ParsedCommand.AccessibilityClick(target)
        }
        val bnTrailingTapRegex = Regex("^(.{2,40}?)\\s+(?:বাটনে\\s+|অপশনে\\s+)?(?:ট্যাপ|ক্লিক|চাপো)\\s*(?:করো|কর)?$")
        bnTrailingTapRegex.find(text)?.let { match ->
            val target = match.groupValues[1].trim()
            if (target.isNotBlank()) return ParsedCommand.AccessibilityClick(target)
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
