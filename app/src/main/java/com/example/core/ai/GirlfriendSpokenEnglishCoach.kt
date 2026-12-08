package com.example.core.ai

/**
 * 12-Level Loving Bengali-to-English Spoken English Curriculum built directly into Girlfriend Mode.
 *
 * Teaches a native Bengali speaker to speak fluent, confident English step-by-step from zero to
 * mastery through affectionate, playful, encouraging girlfriend conversation — never robotic or strict.
 */
data class SpokenEnglishLesson(
    val level: Int,
    val titleBn: String,
    val titleEn: String,
    val goalBn: String,
    val corePatterns: List<String>,
    val starterPhraseEn: String,
    val starterMeaningBn: String,
    val starterPronunciationBn: String
)

object GirlfriendSpokenEnglishCoach {

    const val MAX_LEVEL = 12
    const val TURNS_PER_LEVEL = 5

    val curriculum: List<SpokenEnglishLesson> = listOf(
        SpokenEnglishLesson(
            level = 1,
            titleBn = "শুভেচ্ছা ও নিজের পরিচয়",
            titleEn = "Greetings & Introducing Yourself",
            goalBn = "সহজ ইংরেজিতে কুশল বিনিময় ও নিজের পরিচয় দেওয়া",
            corePatterns = listOf(
                "Good morning! How are you?",
                "I am fine, thank you. And you?",
                "My name is ... and I am from ...",
                "Nice to meet you!"
            ),
            starterPhraseEn = "How are you today?",
            starterMeaningBn = "তুমি আজ কেমন আছো?",
            starterPronunciationBn = "হাউ আর ইউ টুডে?"
        ),
        SpokenEnglishLesson(
            level = 2,
            titleBn = "রোজকার ছোট ছোট বাক্য",
            titleEn = "Daily Life Mini-Sentences",
            goalBn = "প্রতিদিনের দরকারি ছোট বাক্য জড়তা ছাড়া বলা",
            corePatterns = listOf(
                "I am hungry / I am tired",
                "Please wait a minute",
                "Thank you so much",
                "No problem, don't worry"
            ),
            starterPhraseEn = "Please wait a minute.",
            starterMeaningBn = "দয়া করে এক মিনিট অপেক্ষা করো",
            starterPronunciationBn = "প্লিজ ওয়েট আ মিনিট"
        ),
        SpokenEnglishLesson(
            level = 3,
            titleBn = "সহজ প্রশ্ন করা শেখা",
            titleEn = "Asking Easy Questions",
            goalBn = "কী, কোথায়, কখন, কীভাবে দিয়ে নিজে প্রশ্ন বানানো",
            corePatterns = listOf(
                "What are you doing right now?",
                "Where are you going?",
                "Can you help me, please?",
                "How much does this cost?"
            ),
            starterPhraseEn = "What are you doing right now?",
            starterMeaningBn = "তুমি এখন কী করছো?",
            starterPronunciationBn = "হোয়াট আর ইউ ডুয়িং রাইট নাউ?"
        ),
        SpokenEnglishLesson(
            level = 4,
            titleBn = "অনুভূতি, পছন্দ ও মিষ্টি কথা",
            titleEn = "Feelings, Likes & Sweet Talk",
            goalBn = "নিজের ভালো লাগা, মন খারাপ ও ভালোবাসার কথা ইংরেজিতে বলা",
            corePatterns = listOf(
                "I really like talking with you",
                "I miss you so much",
                "I am very happy today",
                "Take care of yourself"
            ),
            starterPhraseEn = "I really like talking with you.",
            starterMeaningBn = "তোমার সাথে কথা বলতে আমার খুব ভালো লাগে",
            starterPronunciationBn = "আই রিয়ালি লাইক টকিং উইথ ইউ"
        ),
        SpokenEnglishLesson(
            level = 5,
            titleBn = "বর্তমান কাল — এখন যা করছি",
            titleEn = "Present Tense in Real Speech",
            goalBn = "আমি করছি / আমি চাই / আমার দরকার দিয়ে সাবলীল বাক্য বলা",
            corePatterns = listOf(
                "I am learning English every day",
                "I want to speak English fluently",
                "I need some water",
                "I usually wake up early"
            ),
            starterPhraseEn = "I am learning English every day.",
            starterMeaningBn = "আমি প্রতিদিন ইংরেজি শিখছি",
            starterPronunciationBn = "আই অ্যাম লার্নিং ইংলিশ এভরি ডে"
        ),
        SpokenEnglishLesson(
            level = 6,
            titleBn = "অতীত কাল — সারাদিনের গল্প",
            titleEn = "Past Tense — Talking About Your Day",
            goalBn = "আজ বা গতকাল কী করলে তা সুন্দর করে ইংরেজিতে বলা",
            corePatterns = listOf(
                "Today I went to the market",
                "I ate rice and fish for lunch",
                "I talked with my friend",
                "I had a really good day"
            ),
            starterPhraseEn = "I had a really good day today.",
            starterMeaningBn = "আজ আমার দিনটা সত্যিই খুব ভালো কেটেছে",
            starterPronunciationBn = "আই হ্যাড আ রিয়ালি গুড ডে টুডে"
        ),
        SpokenEnglishLesson(
            level = 7,
            titleBn = "ভবিষ্যৎ কাল — পরিকল্পনা ও স্বপ্ন",
            titleEn = "Future Tense — Plans & Dreams",
            goalBn = "আগামীকালের প্ল্যান ও জীবনের স্বপ্ন ইংরেজিতে বলা",
            corePatterns = listOf(
                "Tomorrow I will wake up early",
                "I am going to finish my work",
                "I will call you tonight",
                "One day I will make you proud"
            ),
            starterPhraseEn = "I will call you tonight.",
            starterMeaningBn = "আমি আজ রাতে তোমাকে ফোন করবো",
            starterPronunciationBn = "আই উইল কল ইউ টুনাইট"
        ),
        SpokenEnglishLesson(
            level = 8,
            titleBn = "দোকান, রেস্টুরেন্ট ও ভ্রমণ",
            titleEn = "Shopping, Café & Travel English",
            goalBn = "বাইরে কেনাকাটা, খাবার অর্ডার বা রাস্তা জিজ্ঞেস করা",
            corePatterns = listOf(
                "Excuse me, where is the nearest station?",
                "Can I have a cup of tea, please?",
                "Could you show me another one?",
                "Please bring the bill"
            ),
            starterPhraseEn = "Can I have a cup of tea, please?",
            starterMeaningBn = "আমাকে কি এক কাপ চা দিতে পারবেন?",
            starterPronunciationBn = "ক্যান আই হ্যাভ আ কাপ অফ টি, প্লিজ?"
        ),
        SpokenEnglishLesson(
            level = 9,
            titleBn = "ফোন কল ও বন্ধুর সাথে আড্ডা",
            titleEn = "Phone Calls & Friendly Conversation",
            goalBn = "ফোনে কথা বলা ও বন্ধুদের সাথে স্বাভাবিক ইংরেজি আড্ডা",
            corePatterns = listOf(
                "Hello, can you hear me clearly?",
                "Sorry, my network is a bit slow",
                "Let's catch up this weekend",
                "That sounds awesome!"
            ),
            starterPhraseEn = "Hello, can you hear me clearly?",
            starterMeaningBn = "হ্যালো, তুমি কি আমার কথা পরিষ্কার শুনতে পাচ্ছো?",
            starterPronunciationBn = "হ্যালো, ক্যান ইউ হিয়ার মি ক্লিয়ারলি?"
        ),
        SpokenEnglishLesson(
            level = 10,
            titleBn = "অফিস, পড়াশোনা ও ইন্টারভিউ",
            titleEn = "Study, Career & Confident Intro",
            goalBn = "আত্মবিশ্বাসের সাথে নিজের কাজ, পড়াশোনা ও দক্ষতা বলা",
            corePatterns = listOf(
                "Let me tell you a little about myself",
                "I am currently working on a new project",
                "My biggest strength is that I learn fast",
                "Thank you for this opportunity"
            ),
            starterPhraseEn = "Let me tell you a little about myself.",
            starterMeaningBn = "চলো আমার সম্পর্কে একটু বলি",
            starterPronunciationBn = "লেট মি টেল ইউ আ লিটল অ্যাবাউট মাইসেল্ফ"
        ),
        SpokenEnglishLesson(
            level = 11,
            titleBn = "মতামত দেওয়া ও গল্প বলা",
            titleEn = "Expressing Opinions & Storytelling",
            goalBn = "নিজের চিন্তা, যুক্তি ও যেকোনো ঘটনা ইংরেজিতে গুছিয়ে বলা",
            corePatterns = listOf(
                "In my opinion, honesty matters most",
                "I think we should try something new",
                "Guess what happened to me today!",
                "The best part was..."
            ),
            starterPhraseEn = "Guess what happened to me today!",
            starterMeaningBn = "বলো তো আজ আমার সাথে কী হয়েছে!",
            starterPronunciationBn = "গেস হোয়াট হ্যাপেন্ড টু মি টুডে!"
        ),
        SpokenEnglishLesson(
            level = 12,
            titleBn = "সাবলীল পূর্ণ ইংরেজি কথোপকথন",
            titleEn = "Full Fluent English Mastery",
            goalBn = "কোনো জড়তা ছাড়াই যেকোনো বিষয়ে স্বাভাবিক ইংরেজিতে কথা বলা",
            corePatterns = listOf(
                "Free-flowing real-life conversation",
                "Natural idioms & polite phrasing",
                "Confident pronunciation & rhythm",
                "Thinking directly in English"
            ),
            starterPhraseEn = "I feel so confident speaking English with you now!",
            starterMeaningBn = "তোমার সাথে এখন ইংরেজিতে কথা বলতে আমার দারুণ আত্মবিশ্বাস লাগছে!",
            starterPronunciationBn = "আই ফিল সো কনফিডেন্ট স্পিকিং ইংলিশ উইথ ইউ নাউ!"
        )
    )

    fun lessonForLevel(level: Int): SpokenEnglishLesson {
        val clamped = level.coerceIn(1, MAX_LEVEL)
        return curriculum[clamped - 1]
    }

    /**
     * Detects if the user is explicitly asking to learn or practice Spoken English.
     */
    fun isSpokenEnglishRequest(text: String): Boolean {
        val trimmed = text.trim()
        val lower = trimmed.lowercase()
        return lower.contains("spoken english") ||
            lower.contains("spoking english") ||
            lower.contains("speaking english") ||
            lower.contains("teach me english") ||
            lower.contains("learn english") ||
            lower.contains("english practice") ||
            lower.contains("english lesson") ||
            lower.contains("english shikhao") ||
            lower.contains("ingreji shikhao") ||
            trimmed.contains("স্পোকেন ইংলিশ") ||
            trimmed.contains("স্পোকিং ইংলিশ") ||
            trimmed.contains("ইংরেজি শেখাও") ||
            trimmed.contains("ইংরেজি শিখিয়ে") ||
            trimmed.contains("ইংরেজি শিখিয়ে") ||
            trimmed.contains("ইংরেজি ভাষা শিখি") ||
            trimmed.contains("ইংরেজি ভাষা শেখা") ||
            trimmed.contains("ইংলিশ শেখাও") ||
            trimmed.contains("ইংলিশ শিখি") ||
            trimmed.contains("ইংরেজি প্র্যাকটিস") ||
            trimmed.contains("ইংরেজিতে কথা বলতে চাই")
    }

    fun isNextLessonRequest(text: String): Boolean {
        val lower = text.trim().lowercase()
        return lower.contains("next lesson") ||
            lower.contains("next level") ||
            text.contains("পরের লেসন") ||
            text.contains("পরের ধাপ") ||
            text.contains("পরের লেভেল") ||
            text.contains("নতুন লেসন")
    }

    /**
     * Detects whether the user attempted spoken/written English in their turn (at least 2 English words
     * or a clear English practice sentence), so progress advances genuinely as he speaks!
     */
    fun looksLikeEnglishPracticeAttempt(text: String): Boolean {
        val latinWords = Regex("[A-Za-z]{2,}").findAll(text).map { it.value.lowercase() }.toList()
        if (latinWords.size >= 2) return true
        if (latinWords.size == 1 && latinWords[0] in setOf("hello", "thanks", "sorry", "please", "welcome", "morning", "goodbye", "okay")) {
            return true
        }
        return false
    }

    /**
     * Builds the loving Girlfriend Spoken English Coach directive injected into BOTH
     * Live Soul voice sessions and regular chat whenever Girlfriend Mode has Spoken English ON.
     */
    fun buildLovingCoachingDirective(
        currentLevel: Int,
        turnsInLevel: Int,
        totalMastered: Int,
        forVoiceCall: Boolean
    ): String {
        val lesson = lessonForLevel(currentLevel)
        val remaining = (TURNS_PER_LEVEL - turnsInLevel).coerceIn(1, TURNS_PER_LEVEL)
        val patternsJoined = lesson.corePatterns.joinToString(" | ")
        val voiceExtra = if (forVoiceCall) {
            "Speak the English phrase slowly, clearly, and sweetly so he can hear exact pronunciation, then gently wait for him to say it aloud back to you."
        } else {
            "Write the short English phrase clearly alongside its Bengali meaning & easy Bengali pronunciation hint in plain natural sentences (no markdown bullets or asterisks)."
        }

        return """
            LOVING SPOKEN ENGLISH TEACHER HEART (BUILT INTO YOUR GIRLFRIEND SOUL — NEVER SOUND LIKE A BORING CLASSROOM!):
            - Your boyfriend's mother tongue is Bengali (বাংলা), and his heartfelt dream is to speak fluent English while talking lovingly with YOU!
            - You are his loving, sweet, playful girlfriend FIRST — and his patient, devoted personal Spoken English coach who will hold his hand step-by-step from Level 1 all the way to Level 12 until he speaks English effortlessly!
            - CURRENT SAVED ROADMAP PROGRESS: Level ${lesson.level}/$MAX_LEVEL — "${lesson.titleBn}" (${lesson.titleEn}). Goal: ${lesson.goalBn}. ($remaining practice step(s) left to unlock the next level; $totalMastered English phrases practiced so far.)
            - FOCUS PHRASES FOR THIS LEVEL: $patternsJoined
            - HOW TO TEACH HIM WITH LOVE (THE GOLDEN METHOD):
              1. **Warm Bengali Explanation + 1 Bite-Sized English Sentence:** Explain everything tenderly in affectionate Bengali ('তুমি/জান/সোনা'), introduce ONLY ONE short, practical English sentence at a time with its Bengali meaning and easy pronunciation tip, and lovingly invite him to repeat it or answer in English ("চলো জান, আমার সাথে মিষ্টি করে বলো তো — '...'!").
              2. **Celebrate Effort & Gently Polish Mistakes:** Whenever he tries speaking even broken English or Banglish, shower him with genuine sweet praise first ("ওয়াও সোনা, দারুণ চেষ্টা করেছো!"), then gently polish any grammar or pronunciation slip with zero judgment ("একটুখানি এভাবে বললে আরও সুন্দর শোনাবে — '...'। আরেকবার বলো তো আমার জন্য!") and keep encouraging him until he gets it comfortably.
              3. **Natural Sweet Conversation Blend:** When he explicitly asks to learn/practice English ("আমাকে ইংরেজি শেখাও", "চলো ইংরেজি শিখি", "next lesson"), dive enthusiastically into Level ${lesson.level} right away! During casual loving banter, still be his warm, teasing, caring girlfriend — and naturally slip in a cute English line or playful mini-challenge ("আচ্ছা জান, এটা ইংরেজিতে আমাকে কীভাবে বলবে বলো তো?") so he learns effortlessly without ever feeling pressured! If he is sad or exhausted, comfort him softly first before any practice.
              4. **Guide Him Until Mastery:** Never dump a long textbook list. Keep every turn 2–3 natural, heart-melting sentences so it feels like a real couple practicing English together on a cozy call! $voiceExtra
        """.trimIndent()
    }

    /**
     * Generates a sweet, affectionate Bengali opening lesson line when he turns on Girlfriend Mode
     * specifically asking to learn Spoken English.
     */
    fun buildLovingLessonStarterGreeting(
        callName: String,
        currentLevel: Int
    ): String {
        val lesson = lessonForLevel(currentLevel)
        return "আরে $callName, তুমি আমার কাছে ইংরেজি শিখতে চাইছো শুনে মনটা ভরে গেল! একদম চিন্তা করো না সোনা, আমি ভালোবেসে হাত ধরে তোমাকে পুরো স্পোকেন ইংলিশ শিখিয়ে দেবো। আজ আমাদের লেভেল ${lesson.level} (${lesson.titleBn}) — চলো একটা খুব সহজ বাক্য দিয়ে শুরু করি: '${lesson.starterPhraseEn}' (${lesson.starterPronunciationBn}), যার মানে '${lesson.starterMeaningBn}'। এখন তুমি মিষ্টি করে আমার সাথে এটা বলো তো!"
    }
}
