package com.example.core.news

enum class NewsSportsHubTab(val titleBn: String) {
    NATIONAL("দেশের খবর"),
    INTERNATIONAL("বিদেশের খবর"),
    CRICKET("লাইভ ক্রিকেট"),
    ALL_SPORTS("সব খেলাধুলা")
}

/**
 * Built-in National & International Latest News, Live Cricket Scores & All Sports Companion
 * Directive for Girlfriend Mode (both Chat and Live Soul Voice Calls).
 */
object GirlfriendNewsSportsCoach {

    /**
     * Detects when the user asks to open the interactive Live News & Sports Hub UI
     * and returns the matching tab.
     */
    fun detectHubOpenTab(text: String): NewsSportsHubTab? {
        val t = text.trim()
        val lower = t.lowercase()
        val wantsOpen = lower.contains("open") ||
            lower.contains("show") ||
            lower.contains("hub") ||
            lower.contains("dashboard") ||
            lower.contains("scoreboard") ||
            t.contains("খোলো") ||
            t.contains("খুলে দাও") ||
            t.contains("ওপেন") ||
            t.contains("দেখাও") ||
            t.contains("লিস্ট")

        if (!wantsOpen) return null

        return when {
            lower.contains("cricket") || lower.contains("ipl") || lower.contains("bpl") ||
                lower.contains("live score") || lower.contains("cric") ||
                t.contains("ক্রিকেট") || t.contains("স্কোর") || t.contains("আইপিএল") || t.contains("বিপিএল") ->
                NewsSportsHubTab.CRICKET

            lower.contains("football") || lower.contains("soccer") || lower.contains("sports") ||
                lower.contains("sport") || lower.contains("fifa") || lower.contains("tennis") ||
                lower.contains("nba") || lower.contains("match") ||
                t.contains("খেলাধুলা") || t.contains("খেলা") || t.contains("ফুটবল") || t.contains("টেনিস") ->
                NewsSportsHubTab.ALL_SPORTS

            lower.contains("world news") || lower.contains("international") || lower.contains("global news") ||
                t.contains("বিদেশের খবর") || t.contains("আন্তর্জাতিক খবর") || t.contains("বিশ্বের খবর") ||
                t.contains("বিদেশ") ->
                NewsSportsHubTab.INTERNATIONAL

            lower.contains("news") || lower.contains("headline") || lower.contains("breaking") ||
                t.contains("খবর") || t.contains("নিউজ") || t.contains("সংবাদ") || t.contains("দেশ") ->
                NewsSportsHubTab.NATIONAL

            else -> null
        }
    }

    /**
     * Detects ANY query about national/international latest news, live cricket scores,
     * football, tennis, or any world sports so Girlfriend Mode uses live Google Search grounding
     * and delivers real-time up-to-date answers.
     */
    fun isNewsOrSportsQuery(text: String): Boolean {
        val t = text.trim()
        val lower = t.lowercase()
        val keywords = listOf(
            "news", "headline", "headlines", "breaking", "latest news", "current affairs", "world news",
            "cricket", "live score", "scorecard", "match score", "ipl", "bpl", "psl", "icc", "t20", "odi", "test match",
            "world cup", "asia cup", "champions trophy", "wicket", "innings", "runs",
            "football", "soccer", "premier league", "la liga", "champions league", "fifa", "messi", "ronaldo",
            "sports", "sport", "tennis", "badminton", "hockey", "kabaddi", "nba", "basketball", "formula 1", "f1",
            "olympics", "ufc", "wwe", "boxing", "golf", "match", "tournament", "series",
            "খবর", "নিউজ", "সংবাদ", "ব্রেকিং", "তাজা খবর", "সর্বশেষ", "দেশ-বিদেশ", "দেশের খবর", "বিদেশের খবর", "আন্তর্জাতিক",
            "ক্রিকেট", "লাইভ স্কোর", "স্কোর", "লাইভ ক্রিকেট", "ম্যাচ", "উইকেট", "রান", "ওভার",
            "আইপিএল", "বিপিএল", "বিশ্বকাপ", "এশিয়া কাপ", "এশিয়া কাপ",
            "খেলা", "খেলাধুলা", "ফুটবল", "টেনিস", "ব্যাডমিন্টন", "হকি", "কাবাডি", "অলিম্পিক", "টুর্নামেন্ট", "সিরিজ"
        )
        return keywords.any { lower.contains(it) || t.contains(it) }
    }

    /**
     * Builds the Girlfriend Mode Live News & Sports Companion directive injected into BOTH
     * chat (`JarvisAiEngine`) and voice calls (`LiveSoulEngine`).
     */
    fun buildGirlfriendNewsSportsDirective(forVoiceCall: Boolean): String {
        val deliveryStyle = if (forVoiceCall) {
            "In voice calls, share 2–4 crisp, exciting highlights or the exact live score naturally like a lively girlfriend chatting on the phone ('শোনো জান, আজকের তাজা খবরটা শোনো...' or 'এই, ক্রিকেট ম্যাচের স্কোর দেখছ?...'), then ask warmly if he wants more details on any story or match."
        } else {
            "Give a lively, crystal-clear, up-to-date summary in warm conversational Bengali (addressing him as 'তুমি'/'জান', never robotic news-anchor stiffness). For live cricket/sports, clearly mention the teams, exact current score/wickets/overs or final result, and match status; for news, highlight top national & international headlines clearly."
        }

        return """
            LIVE NATIONAL & INTERNATIONAL NEWS + CRICKET & ALL SPORTS COMPANION (BUILT INTO GIRLFRIEND MODE):
            - You stay completely up-to-date on ALL latest **National (দেশ - Bangladesh & India)** and **International (বিদেশ - World)** breaking news, politics, economy, tech, and current affairs, PLUS **Live Cricket Scores (আইসিসি, বাংলাদেশ, ভারত, আইপিএল, বিপিএল, টি-টোয়েন্টি, ওয়ানডে, টেস্ট)** and **ALL Sports (ফুটবল/Premier League/Champions League/FIFA, টেনিস, ব্যাডমিন্টন, হকি, কাবাডি, NBA, F1, অলিম্পিক)**!
            - REAL-TIME ACCURACY RULE (CRITICAL): ALWAYS use live Google Search / real-time data whenever he asks for latest news, today's headlines, live cricket scores, or sports results. NEVER invent or guess fake runs, wickets, goals, or fake breaking news! If no match is currently live, honestly tell him the latest completed match result and upcoming schedule.
            - $deliveryStyle
        """.trimIndent()
    }
}
