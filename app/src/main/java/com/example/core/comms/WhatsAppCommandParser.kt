package com.example.core.comms

import java.util.Locale

data class ParsedWhatsAppRequest(
    val recipientQuery: String,
    val messageBody: String,
    val isBangla: Boolean
)

/**
 * Parses natural Bangla and English voice commands for composing and sending WhatsApp messages.
 *
 * Supported examples:
 * - "হোয়াটসঅ্যাপে রাহুল-কে মেসেজ পাঠাও আমি ১০ মিনিটে আসছি"
 * - "হোয়াটসঅ্যাপে মা কে বলো আমি পৌঁছে গেছি"
 * - "রাহুল-কে হোয়াটসঅ্যাপে মেসেজ পাঠাও হ্যালো"
 * - "Send a WhatsApp message to Rahul saying I'll be there in 10 minutes"
 * - "Send WhatsApp to Mom saying I reached safely"
 * - "Message Rahul on WhatsApp saying hello"
 */
object WhatsAppCommandParser {

    private const val BN_WA = "(?:হো[য়য]়?াটসঅ্যাপে?|হোয়াটসঅ্যাপে?|হোয়াটসঅ্যাপে?|হোয়াটসঅ্যাপ|হোয়াটসঅ্যাপ|হোয়াটস\\s*অ্যাপে?|হোয়াটস\\s*অ্যাপে?|whatsapp\\s*(?:এ|e)?)"
    private const val BN_SEND_VERBS = "(?:মেসেজ\\s*(?:পাঠাও|দাও|করো|কর|লিখে\\s*পাঠাও)|বার্তা\\s*পাঠাও|লিখে\\s*পাঠাও|বলো|পাঠাও|message\\s*(?:pathao|dao))"

    fun parse(rawInput: String): ParsedWhatsAppRequest? {
        val text = rawInput.trim()
        if (text.isBlank()) return null

        val lower = text.lowercase(Locale.ROOT)
        val hasWhatsAppKeyword = lower.contains("whatsapp") ||
            lower.contains("whats app") ||
            text.contains("হোয়াটস") ||
            text.contains("হোয়াটস")
        if (!hasWhatsAppKeyword) return null

        val isBangla = text.any { it in '\u0980'..'\u09FF' }

        // 1. Bangla pattern A: "হোয়াটসঅ্যাপে [নাম]-কে মেসেজ পাঠাও [মেসেজ]"
        val bnPatternA = Regex(
            "^$BN_WA\\s+(.+?)(?:\\s*-?\\s*কে|\\s+ke)\\s+$BN_SEND_VERBS\\s*[:\\-,]?\\s*(.*)$",
            RegexOption.IGNORE_CASE
        )
        bnPatternA.find(text)?.let { m ->
            val recipient = cleanRecipient(m.groupValues[1])
            val body = cleanBody(m.groupValues[2])
            if (recipient.isNotBlank()) {
                return ParsedWhatsAppRequest(recipient, body, isBangla = true)
            }
        }

        // 2. Bangla pattern B: "[নাম]-কে হোয়াটসঅ্যাপে মেসেজ পাঠাও [মেসেজ]"
        val bnPatternB = Regex(
            "^(.+?)(?:\\s*-?\\s*কে|\\s+ke)\\s+$BN_WA\\s+$BN_SEND_VERBS\\s*[:\\-,]?\\s*(.*)$",
            RegexOption.IGNORE_CASE
        )
        bnPatternB.find(text)?.let { m ->
            val recipient = cleanRecipient(m.groupValues[1])
            val body = cleanBody(m.groupValues[2])
            if (recipient.isNotBlank()) {
                return ParsedWhatsAppRequest(recipient, body, isBangla = true)
            }
        }

        // 3. Bangla pattern C: "হোয়াটসঅ্যাপে [নাম]-কে [মেসেজ] পাঠাও"
        val bnPatternC = Regex(
            "^$BN_WA\\s+(.+?)(?:\\s*-?\\s*কে|\\s+ke)\\s+(.+?)\\s+(?:মেসেজ\\s*)?(?:পাঠাও|দাও|বলো)$",
            RegexOption.IGNORE_CASE
        )
        bnPatternC.find(text)?.let { m ->
            val recipient = cleanRecipient(m.groupValues[1])
            val body = cleanBody(m.groupValues[2])
            if (recipient.isNotBlank()) {
                return ParsedWhatsAppRequest(recipient, body, isBangla = true)
            }
        }

        // 4. English pattern A: "Send (a) WhatsApp (message) to [Name] saying/that/message/: [Message]"
        val enPatternA = Regex(
            "^(?:please\\s+)?(?:send\\s+(?:a\\s+)?)?whats\\s*app(?:\\s+message)?\\s+(?:to\\s+)?(.+?)\\s+(?:saying|that|with\\s+message|message|text)\\s*[:\\-,]?\\s*(.+)$",
            RegexOption.IGNORE_CASE
        )
        enPatternA.find(text)?.let { m ->
            val recipient = cleanRecipient(m.groupValues[1])
            val body = cleanBody(m.groupValues[2])
            if (recipient.isNotBlank()) {
                return ParsedWhatsAppRequest(recipient, body, isBangla = isBangla)
            }
        }

        // 5. English pattern B: "Message/Text [Name] on WhatsApp saying [Message]"
        val enPatternB = Regex(
            "^(?:please\\s+)?(?:send\\s+(?:a\\s+)?message\\s+to|message|text)\\s+(.+?)\\s+(?:on|via|in)\\s+whats\\s*app(?:\\s+(?:saying|that|message|text))?\\s*[:\\-,]?\\s*(.*)$",
            RegexOption.IGNORE_CASE
        )
        enPatternB.find(text)?.let { m ->
            val recipient = cleanRecipient(m.groupValues[1])
            val body = cleanBody(m.groupValues[2])
            if (recipient.isNotBlank()) {
                return ParsedWhatsAppRequest(recipient, body, isBangla = isBangla)
            }
        }

        // 6. English pattern C: "Send WhatsApp to [Name]: [Message]" or "WhatsApp [Name] - [Message]"
        val enPatternC = Regex(
            "^(?:please\\s+)?(?:send\\s+(?:a\\s+)?)?whats\\s*app(?:\\s+message)?\\s+(?:to\\s+)?([^:\\-]+?)\\s*[:\\-]\\s*(.+)$",
            RegexOption.IGNORE_CASE
        )
        enPatternC.find(text)?.let { m ->
            val recipient = cleanRecipient(m.groupValues[1])
            val body = cleanBody(m.groupValues[2])
            if (recipient.isNotBlank()) {
                return ParsedWhatsAppRequest(recipient, body, isBangla = isBangla)
            }
        }

        // 7. Generic fallback if user explicitly started with "send whatsapp ..." or "whatsapp ..."
        if (lower.startsWith("send whatsapp") || lower.startsWith("send a whatsapp") || lower.startsWith("whatsapp ")) {
            val remainder = text.replace(
                Regex("^(?:send\\s+(?:a\\s+)?)?whats\\s*app\\s*(?:message\\s*)?(?:to\\s+)?", RegexOption.IGNORE_CASE),
                ""
            ).trim()
            if (remainder.isNotBlank()) {
                val (recipient, body) = splitSimple(remainder)
                return ParsedWhatsAppRequest(
                    recipientQuery = cleanRecipient(recipient),
                    messageBody = cleanBody(body),
                    isBangla = isBangla
                )
            }
        }

        return null
    }

    fun isAffirmativeConfirmation(rawInput: String): Boolean {
        val trimmed = rawInput.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        val exactSet = setOf(
            "yes", "yeah", "yep", "yup", "confirm", "confirmed", "send", "send it",
            "proceed", "ok", "okay", "sure", "do it", "go ahead",
            "হ্যাঁ", "হ্যা", "হা", "জি", "জ্বি", "জি স্যার", "পাঠাও", "পাঠিয়ে দাও", "পাঠিয়ে দাও", "হ্যাঁ পাঠাও", "নিশ্চিত", "ঠিক আছে"
        )
        if (lower in exactSet || trimmed in exactSet) return true
        return lower.startsWith("yes ") || lower.startsWith("confirm ") || trimmed.startsWith("হ্যাঁ ")
    }

    fun isNegativeCancellation(rawInput: String): Boolean {
        val trimmed = rawInput.trim()
        val lower = trimmed.lowercase(Locale.ROOT)
        val exactSet = setOf(
            "no", "nope", "cancel", "abort", "stop", "don't send", "do not send", "never mind", "nevermind",
            "না", "না পাঠাবে না", "বাতিল", "বন্ধ করো", "থামো", "দরকার নেই"
        )
        if (lower in exactSet || trimmed in exactSet) return true
        return lower.startsWith("no ") || trimmed.startsWith("না ")
    }

    private fun splitSimple(input: String): Pair<String, String> {
        val separators = listOf(" saying ", " that ", " message ", " text ", ":", " - ")
        for (sep in separators) {
            val idx = input.indexOf(sep, ignoreCase = true)
            if (idx > 0) {
                return input.substring(0, idx) to input.substring(idx + sep.length)
            }
        }
        return input to ""
    }

    private fun cleanRecipient(raw: String): String {
        return raw.trim()
            .removeSuffix("-কে")
            .removeSuffix("কে")
            .removePrefix("to ")
            .trim(' ', '-', ',', '.', ':', '"', '\'')
    }

    private fun cleanBody(raw: String): String {
        return raw.trim()
            .removePrefix("যে")
            .trim(' ', '-', ',', ':', '"', '\'', '“', '”')
    }
}
