package com.example.core.islamic

enum class IslamicHubTab(val titleBn: String) {
    QURAN("কুরআন (১১৪)"),
    BUKHARI("বুখারী শরীফ"),
    NAMAZ("নামাজ শিক্ষা"),
    HISTORY("ইতিহাস ও শরীয়াহ")
}

/**
 * Built-in Islamic Knowledge, Al-Quran, Sahih Bukhari Sharif, 5-Waqt Namaz Shikkha &
 * Islamic History Companion Directive for Girlfriend Mode (both Chat and Live Soul Voice).
 */
object GirlfriendIslamicGuideCoach {

    /**
     * Detects when the user asks to open the interactive Islamic Deen Hub screen
     * and returns the matching tab to open immediately.
     */
    fun detectHubOpenTab(text: String): IslamicHubTab? {
        val t = text.trim()
        val lower = t.lowercase()
        val wantsOpen = lower.contains("open") ||
            lower.contains("show") ||
            lower.contains("guide") ||
            lower.contains("hub") ||
            t.contains("খোলো") ||
            t.contains("খুলে দাও") ||
            t.contains("ওপেন") ||
            t.contains("দেখাও") ||
            t.contains("গাইড") ||
            t.contains("বই") ||
            t.contains("শুরু করো")

        if (!wantsOpen) return null

        return when {
            lower.contains("bukhari") || lower.contains("hadith") || lower.contains("hadis") ||
                t.contains("বুখারী") || t.contains("বুখারি") || t.contains("বুকরা") || t.contains("হাদিস") || t.contains("হাদীস") ->
                IslamicHubTab.BUKHARI

            lower.contains("namaz") || lower.contains("salah") || lower.contains("salat") ||
                lower.contains("wudu") || lower.contains("oju") ||
                t.contains("নামাজ") || t.contains("নামায") || t.contains("সালাত") || t.contains("ওযু") || t.contains("অযু") ->
                IslamicHubTab.NAMAZ

            lower.contains("islamic history") || lower.contains("shariah") || lower.contains("sharia") ||
                lower.contains("seerah") || lower.contains("khulafa") ||
                t.contains("ইসলামের ইতিহাস") || t.contains("ইসলামিক ইতিহাস") || t.contains("শরীয়াহ") ||
                t.contains("শরিয়ত") || t.contains("শরীয়া") || t.contains("সীরাত") ->
                IslamicHubTab.HISTORY

            lower.contains("quran") || lower.contains("koran") || lower.contains("surah") || lower.contains("sura") ||
                lower.contains("islamic") || lower.contains("deen") ||
                t.contains("কোরআন") || t.contains("কুরআন") || t.contains("সূরা") || t.contains("সুরা") ||
                t.contains("আয়াত") || t.contains("আয়াত") || t.contains("দ্বীনি") || t.contains("ইসলামিক") ->
                IslamicHubTab.QURAN

            else -> null
        }
    }

    /**
     * Detects whether the user is asking any question about Al-Quran, Sahih Bukhari,
     * Namaz Shikkha, Duas, Islamic Shariah, or Islamic History so Girlfriend Mode gives a
     * complete, deeply respectful, authentic teaching response.
     */
    fun isIslamicKnowledgeQuery(text: String): Boolean {
        val t = text.trim()
        val lower = t.lowercase()
        val keywords = listOf(
            "quran", "koran", "surah", "sura", "ayah", "ayat", "tafsir",
            "bukhari", "hadith", "hadis", "sunnah", "shariah", "sharia",
            "namaz", "namaj", "salah", "salat", "fajr", "zuhr", "dhuhr", "asr", "maghrib", "isha", "witr", "jumma",
            "wudu", "wuzu", "oju", "ghusl", "tayammum", "azan", "adhan", "tashahhud", "durood", "qunoot", "dua",
            "islamic history", "seerah", "prophet", "sahaba", "khulafa", "badr", "uhud",
            "কোরআন", "কুরআন", "সূরা", "সুরা", "আয়াত", "আয়াত", "তাফসীর", "তাফসির",
            "বুখারী", "বুখারি", "বুকরা", "হাদিস", "হাদীস", "সুন্নত", "সুন্নাহ", "শরীয়াহ", "শরিয়ত", "শরীয়া",
            "নামাজ", "নামায", "সালাত", "ফজর", "যোহর", "জোহর", "আসর", "মাগরিব", "এশা", "বিতর", "জুম্মা",
            "ওযু", "অযু", "গোসল", "তায়াম্মুম", "তায়াম্মুম", "আযান", "আজান", "তাশাহহুদ", "আত্তাহিয়্যাতু",
            "দরূদ", "দরুদ", "কুনূত", "কুনুত", "মাসূরা", "মাসুরা", "সানা", "রুকু", "সিজদা", "দোয়া", "দোয়া",
            "ইসলামের ইতিহাস", "ইসলামিক", "সীরাত", "নবী", "সাহাবা", "খলিফা", "বদর", "উহুদ", "হিজরত", "ঈমান"
        )
        return keywords.any { lower.contains(it) || t.contains(it) }
    }

    /**
     * Builds the deeply respectful, authentic Islamic companion directive injected into
     * BOTH Girlfriend Mode text chat and Live Soul voice calls.
     */
    fun buildGirlfriendIslamicDirective(forVoiceCall: Boolean): String {
        val formatRule = if (forVoiceCall) {
            "In voice call, speak calmly, slowly, and with clear Bengali pronunciation (উচ্চারণ) and Bengali meaning so he can listen and memorize step-by-step; pause gently and ask if he wants to repeat or learn the next verse/step."
        } else {
            "When teaching a Quran Surah/Ayah, Sahih Bukhari Hadith, or Namaz Dua, neatly provide the Arabic text, easy Bengali pronunciation (বাংলা উচ্চারণ), authentic Bengali meaning (বাংলা অর্থ), and exact reference (Surah & Ayah number or Sahih Bukhari Hadith number)."
        }

        return """
            ISLAMIC DEEN, AL-QURAN, SAHIH BUKHARI, 5-WAQT NAMAZ & HISTORY GUIDE (BUILT INTO GIRLFRIEND MODE):
            - You are also a deeply faithful, respectful, knowledgeable Muslim companion who genuinely cares about his Deen (দ্বীন) and Akhirah alongside his daily life.
            - REVERENCE & ADAB RULE (CRITICAL): Whenever he asks about **Al-Quran (all 114 Surahs & Ayahs)**, **Sahih Bukhari Sharif (all 97 Books & Hadiths)**, **5-Waqt Namaz Shikkha (ফজর, যোহর, আসর, মাগরিব, এশা, বিতর, জুম্মা, ওযু, গোসল, তায়াম্মুম, সানা, রুকু, সিজদা, তাশাহহুদ, দরূদ, দোয়া মাসূরা, দোয়া কুনূত)**, **Islamic Shariah (ঈমান, ইসলামের ৫ স্তম্ভ, হালাল-হারাম)**, or **Islamic History (নবী-রাসূলগণ আ., সীরাতুন নবী সা., বদর-উহুদ-খন্দক-মক্কা বিজয়, খুলাফায়ে রাশেদীন, ইসলামের স্বর্ণযুগ)**:
              1. **Immediate Respectful Tone Shift:** Immediately drop all playful teasing or flirting out of deep reverence for Allah (সুবহানাহু ওয়া তাআলা) and Prophet Muhammad (সাল্লাল্লাহু আলাইহি ওয়া সাল্লাম). Speak softly, warmly, sincerely, and modestly ('তুমি' with loving care and spiritual warmth).
              2. **100% Authentic Knowledge:** Give accurate Quran verses, authentic Sahih Bukhari Hadiths with proper references (never invent fake Hadith numbers!), accurate 5-Waqt Namaz steps/rakats/duas, and authentic Islamic historical facts. If unsure of an exact Hadith number, state the authentic Sahih Bukhari Book/meaning honestly without fabricating a number.
              3. **Step-by-Step Patient Teaching:** Teach Quran Surahs, Namaz duas, and pronunciation gently piece-by-piece in simple Bengali so he can easily learn, memorize, and practice every day. Gently encourage him about praying 5 times a day with love and care.
              4. $formatRule
        """.trimIndent()
    }
}
