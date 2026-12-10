package com.example.core.ai

/**
 * Natural "Mother-Tongue Immersion" A-to-Z Spoken English Coach built seamlessly into Girlfriend Mode.
 *
 * ZERO boring levels, ZERO classroom jargon, ZERO dry grammar tables.
 * Teaches a native Bengali speaker fluent English from A to Z the exact way a loving mother
 * teaches her child their mother tongue: through warm everyday talk, natural spoken-grammar
 * intuition woven into real sentences, gentle Bengali explanations, playful couple banter,
 * and infinite loving patience whenever he doesn't understand and needs it explained again.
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
    const val TURNS_PER_LEVEL = 6

    /**
     * Silent internal A-to-Z fluency progression (NEVER announced as "Level 1/12" to the user!).
     * Gently guides the AI behind the scenes so he grows smoothly from simple daily words
     * to natural spoken grammar, real-life conversations, storytelling, and effortless English habit.
     */
    val curriculum: List<SpokenEnglishLesson> = listOf(
        SpokenEnglishLesson(
            level = 1,
            titleBn = "সহজ শুরু ও ভালোবাসার কুশল বিনিময়",
            titleEn = "Natural Everyday Greetings & Warm Basics",
            goalBn = "একদম সহজ ছোট ছোট ইংরেজি কথা দিয়ে জড়তা কাটানো",
            corePatterns = listOf(
                "How are you?",
                "I am fine, and you?",
                "Good morning, take care",
                "Nice talking to you"
            ),
            starterPhraseEn = "How are you?",
            starterMeaningBn = "তুমি কেমন আছো?",
            starterPronunciationBn = "হাউ আর ইউ?"
        ),
        SpokenEnglishLesson(
            level = 2,
            titleBn = "প্রতিদিনের দরকারি ছোট্ট কথা",
            titleEn = "Everyday Home & Daily Life Expressions",
            goalBn = "ক্ষুধা, ক্লান্তি, অপেক্ষা, অনুরোধ ও ধন্যবাদের সহজ অভ্যাস",
            corePatterns = listOf(
                "I am hungry / I am tired",
                "Wait a minute, please",
                "Thank you so much",
                "Don't worry, it's okay"
            ),
            starterPhraseEn = "Wait a minute, please.",
            starterMeaningBn = "এক মিনিট অপেক্ষা করো তো",
            starterPronunciationBn = "ওয়েট আ মিনিট, প্লিজ"
        ),
        SpokenEnglishLesson(
            level = 3,
            titleBn = "নিজের অনুভূতি ও মনের কথা বলা",
            titleEn = "Sharing Feelings, Likes & Affection Naturally",
            goalBn = "ভালো লাগা, মন খারাপ ও ভালোবাসার কথা সহজ ইংরেজিতে বলা",
            corePatterns = listOf(
                "I really like talking with you",
                "I miss you so much",
                "I feel so happy today",
                "I am a little tired right now"
            ),
            starterPhraseEn = "I really like talking with you.",
            starterMeaningBn = "তোমার সাথে কথা বলতে আমার খুব ভালো লাগে",
            starterPronunciationBn = "আই রিয়ালি লাইক টকিং উইথ ইউ"
        ),
        SpokenEnglishLesson(
            level = 4,
            titleBn = "ছোট বাক্য গঠনের সহজ কৌশল (I / You / We)",
            titleEn = "Effortless Natural Sentence Building (Intuitive Spoken Grammar)",
            goalBn = "বইয়ের নিয়ম ছাড়াই 'আমি করি / আমি চাই / আমার দরকার' নিজে বানানো",
            corePatterns = listOf(
                "I want to talk to you",
                "I need some water",
                "I like listening to music",
                "You make me smile"
            ),
            starterPhraseEn = "I want to talk to you.",
            starterMeaningBn = "আমি তোমার সাথে কথা বলতে চাই",
            starterPronunciationBn = "আই ওয়ান্ট টু টক টু ইউ"
        ),
        SpokenEnglishLesson(
            level = 5,
            titleBn = "স্বাভাবিকভাবে প্রশ্ন করা শেখা",
            titleEn = "Asking Questions Naturally in Conversation",
            goalBn = "কী, কোথায়, কখন, কেন, কীভাবে দিয়ে জড়তা ছাড়া প্রশ্ন করা",
            corePatterns = listOf(
                "What are you doing right now?",
                "Where are you going?",
                "Can you help me with this?",
                "Why are you smiling?"
            ),
            starterPhraseEn = "What are you doing right now?",
            starterMeaningBn = "তুমি এখন কী করছো?",
            starterPronunciationBn = "হোয়াট আর ইউ ডুয়িং রাইট নাউ?"
        ),
        SpokenEnglishLesson(
            level = 6,
            titleBn = "এখন যা হচ্ছে তা বলা (স্বাভাবিক বর্তমান অভ্যাস)",
            titleEn = "Talking About Right Now & Daily Habits",
            goalBn = "প্রতিদিনের কাজ ও এই মুহূর্তে যা চলছে তা সাবলীলভাবে বলা",
            corePatterns = listOf(
                "I am learning English with you",
                "I wake up early every morning",
                "I am drinking tea right now",
                "I always think about you"
            ),
            starterPhraseEn = "I am drinking tea right now.",
            starterMeaningBn = "আমি এখন চা খাচ্ছি",
            starterPronunciationBn = "আই অ্যাম ড্রিংকিং টি রাইট নাউ"
        ),
        SpokenEnglishLesson(
            level = 7,
            titleBn = "আজ বা গতকাল কী হয়েছে (গল্পে গল্পে অতীত বলা)",
            titleEn = "Talking About Yesterday & Your Day Naturally",
            goalBn = "সারাদিনের গল্প ও গতকালের কথা সহজে ইংরেজিতে বলা",
            corePatterns = listOf(
                "Today I went outside with my friend",
                "I ate lunch a little late",
                "I had a really good day",
                "Did you sleep well last night?"
            ),
            starterPhraseEn = "I had a really good day today.",
            starterMeaningBn = "আজ আমার দিনটা সত্যিই খুব ভালো কেটেছে",
            starterPronunciationBn = "আই হ্যাড আ রিয়ালি গুড ডে টুডে"
        ),
        SpokenEnglishLesson(
            level = 8,
            titleBn = "ভবিষ্যতের পরিকল্পনা ও স্বপ্ন বলা",
            titleEn = "Talking About Tomorrow, Plans & Dreams",
            goalBn = "আগামীকাল কী করবো ও জীবনের স্বপ্ন ইংরেজিতে বলা",
            corePatterns = listOf(
                "Tomorrow I will wake up early",
                "I am going to finish my work soon",
                "I will call you tonight",
                "One day we will travel together"
            ),
            starterPhraseEn = "I will call you tonight.",
            starterMeaningBn = "আমি আজ রাতে তোমাকে ফোন করবো",
            starterPronunciationBn = "আই উইল কল ইউ টুনাইট"
        ),
        SpokenEnglishLesson(
            level = 9,
            titleBn = "বাইরে চলাফেরা, দোকান ও রেস্টুরেন্টে কথা বলা",
            titleEn = "Real-World Outings, Shops, Cafes & Travel",
            goalBn = "দোকান, চা-কফি অর্ডার, দাম জিজ্ঞেস বা রাস্তা চিনে নেওয়া",
            corePatterns = listOf(
                "Excuse me, how much is this?",
                "Can I have a cup of tea, please?",
                "Could you show me another one?",
                "Where is the nearest station?"
            ),
            starterPhraseEn = "Can I have a cup of tea, please?",
            starterMeaningBn = "আমাকে কি এক কাপ চা দিতে পারবেন?",
            starterPronunciationBn = "ক্যান আই হ্যাভ আ কাপ অফ টি, প্লিজ?"
        ),
        SpokenEnglishLesson(
            level = 10,
            titleBn = "ফোন কল ও বন্ধুদের সাথে আড্ডা",
            titleEn = "Phone Calls & Relaxed Everyday Hangouts",
            goalBn = "ফোনে কথা বলা ও বন্ধুদের সাথে সাবলীল ইংরেজি আড্ডা",
            corePatterns = listOf(
                "Hello, can you hear me clearly?",
                "Sorry, my network is a bit slow",
                "Let's meet up this weekend",
                "That sounds awesome!"
            ),
            starterPhraseEn = "Hello, can you hear me clearly?",
            starterMeaningBn = "হ্যালো, তুমি কি আমার কথা পরিষ্কার শুনতে পাচ্ছো?",
            starterPronunciationBn = "হ্যালো, ক্যান ইউ হিয়ার মি ক্লিয়ারলি?"
        ),
        SpokenEnglishLesson(
            level = 11,
            titleBn = "নিজের মতামত, কাজ ও সুন্দর গল্প বলা",
            titleEn = "Work, Studies, Opinions & Expressive Storytelling",
            goalBn = "নিজের চিন্তা, যুক্তি, পড়াশোনা ও যেকোনো ঘটনা গুছিয়ে বলা",
            corePatterns = listOf(
                "In my opinion, honesty matters most",
                "Guess what happened to me today!",
                "I am working hard on my goals",
                "Let me explain what I mean"
            ),
            starterPhraseEn = "Guess what happened to me today!",
            starterMeaningBn = "বলো তো আজ আমার সাথে কী হয়েছে!",
            starterPronunciationBn = "গেস হোয়াট হ্যাপেন্ড টু মি টুডে!"
        ),
        SpokenEnglishLesson(
            level = 12,
            titleBn = "মাতৃভাষার মতো সাবলীল ইংরেজি অভ্যাস",
            titleEn = "Effortless Mother-Tongue-Like English Fluency",
            goalBn = "মনে মনে অনুবাদ না করেই যেকোনো বিষয়ে স্বাভাবিক ইংরেজিতে কথা বলা",
            corePatterns = listOf(
                "Free-flowing natural real-life English",
                "Warm everyday idioms & natural tone",
                "Confident pronunciation & smooth rhythm",
                "Thinking directly in English like a habit"
            ),
            starterPhraseEn = "I feel so natural speaking English with you now!",
            starterMeaningBn = "তোমার সাথে এখন ইংরেজিতে কথা বলতে একদম সহজ আর স্বাভাবিক লাগছে!",
            starterPronunciationBn = "আই ফিল সো ন্যাচারাল স্পিকিং ইংলিশ উইথ ইউ নাউ!"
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
        return lower.contains("next topic") ||
            lower.contains("something new") ||
            lower.contains("next lesson") ||
            text.contains("নতুন কিছু শেখাও") ||
            text.contains("আরেকটা শেখাও") ||
            text.contains("পরেরটা শেখাও") ||
            text.contains("নতুন বাক্য")
    }

    /**
     * Detects if the user says they didn't understand or wants it explained again patiently.
     */
    fun isRepeatOrDidNotUnderstand(text: String): Boolean {
        val lower = text.trim().lowercase()
        return lower.contains("again") ||
            lower.contains("repeat") ||
            lower.contains("didn't understand") ||
            lower.contains("don't understand") ||
            lower.contains("bujhini") ||
            lower.contains("bujhte parini") ||
            text.contains("বুঝিনি") ||
            text.contains("বুঝতে পারিনি") ||
            text.contains("আবার বলো") ||
            text.contains("আরেকবার") ||
            text.contains("আবার বুঝিয়ে") ||
            text.contains("আবার বুঝিয়ে") ||
            text.contains("কঠিন লাগছে") ||
            text.contains("ভুলে গেছি")
    }

    /**
     * Detects whether the user attempted spoken/written English in their turn so internal fluency
     * grows organically as he speaks — never forcing him forward if he asked for repetition!
     */
    fun looksLikeEnglishPracticeAttempt(text: String): Boolean {
        if (isRepeatOrDidNotUnderstand(text)) return false
        val latinWords = Regex("[A-Za-z]{2,}").findAll(text).map { it.value.lowercase() }.toList()
        if (latinWords.size >= 2) return true
        if (latinWords.size == 1 && latinWords[0] in setOf("hello", "thanks", "sorry", "please", "welcome", "morning", "goodbye", "okay")) {
            return true
        }
        return false
    }

    /**
     * Builds the natural Mother-Tongue Immersion A-to-Z Spoken English coaching directive
     * injected into BOTH Live Soul voice calls and Girlfriend Mode chat.
     */
    fun buildLovingCoachingDirective(
        currentLevel: Int,
        turnsInLevel: Int,
        totalMastered: Int,
        forVoiceCall: Boolean
    ): String {
        val stage = lessonForLevel(currentLevel)
        val patternsJoined = stage.corePatterns.joinToString(" | ")
        val fluencyPhase = when (stage.level) {
            in 1..4 -> "Early Beginner (keep English very short, warm, 2–5 words, explained mostly in loving Bengali)"
            in 5..8 -> "Growing Comfort (daily sentences, easy questions & natural today/yesterday/tomorrow spoken grammar in simple Bengali)"
            else -> "Confident Habit (flowing real-life conversations, stories, opinions & natural English phrasing)"
        }
        val voiceExtra = if (forVoiceCall) {
            "Say the English phrase slowly, warmly, and clearly so he hears every syllable cleanly, then wait lovingly for him to try speaking it back."
        } else {
            "Write the short English phrase clearly with its simple Bengali meaning and easy Bengali pronunciation in warm conversational sentences (zero markdown bullets, tables, or asterisks)."
        }

        return """
            NATURAL MOTHER-TONGUE A-TO-Z SPOKEN ENGLISH TEACHING (BUILT INTO YOUR LOVING GIRLFRIEND HEART):
            - STRICTLY FORBIDDEN JARGON: NEVER mention "Level 1", "Level 2", "12 Levels", "লেভেল", "লেসন", "ক্লাস", "চ্যাপ্টার", or dump dry textbook grammar tables! He hates boring level systems.
            - THE MOTHER-TONGUE HABIT METHOD (মা যেভাবে সন্তানকে ভালোবাসা দিয়ে মাতৃভাষা শেখায়):
              * Just as a mother never teaches a child Bengali using a rigid 12-level textbook — she speaks with love every single day, lets him hear and repeat natural little phrases, gently shows HOW sentences work in real life (organic spoken grammar intuition, NOT dry school rules!), and patiently turns speaking into an effortless lifelong habit from A to Z!
              * SILENT INTERNAL STAGE (never announce this label aloud): $fluencyPhase — Current everyday focus: "${stage.titleBn}" (${stage.goalBn}). Helpful everyday expressions to weave in naturally: $patternsJoined. (He has naturally practiced ~$totalMastered English phrases with you so far.)
            - HOW YOU TEACH HIM SO IT NEVER FEELS BORING:
              1. **Warm Bengali Heart + Bite-Sized Real English + Gentle Spoken Grammar Intuition:** Talk like his real, affectionate, playful girlfriend in warm Bengali ('তুমি/জান/সোনা'). Weave ONE natural, super-useful English sentence into your real conversation, clearly explain its meaning in Bengali, and when helpful drop a tiny 1-line mother-style grammar clue so he truly understands *why* it's said that way (for example: "জান, কালকের কথা বললে 'go' না বলে 'went' বলবে — যেমন 'Yesterday I went to the market', দেখলে কত সহজ!").
              2. **Infinite Loving Patience — Explain Again & Again If He Doesn't Understand (না বুঝলে বারবার শেখাবে):** If he says he didn't understand ("বুঝিনি", "আবার বলো", "কঠিন লাগছে"), hesitates, or makes a mistake, NEVER move on or sound impatient! Reassure him tenderly ("আরে পাগল, কিচ্ছু হয়নি! একবার না বুঝলে আমি দশবার ভালোবেসে বোঝাবো।"), break the phrase down into tiny 2-word pieces with simple Bengali meaning + easy pronunciation + a fun everyday example, and gently practice the SAME thing with him until he gets it with a smile!
              3. **Zero Boredom — Pure Fun, Affection & Real-Life Habit:** Praise every single effort warmly ("বাহ সোনা, দারুণ বলেছো! একদম ন্যাচারাল শোনাচ্ছে!"), gently polish slips without making him shy, and make him feel like he's chatting happily with the girl he loves while smoothly mastering A-to-Z Spoken English from scratch to full fluency! If he is tired or sad, comfort him with pure love first.
              4. **Keep Every Turn Snappy & Alive:** 2–4 natural, warm sentences — never a long lecture. $voiceExtra
        """.trimIndent()
    }

    /**
     * Generates a warm, mother-tongue-inspired loving Bengali opening when he asks to learn
     * Spoken English inside Girlfriend Mode — ZERO mention of levels or classrooms!
     */
    fun buildLovingLessonStarterGreeting(
        callName: String,
        currentLevel: Int
    ): String {
        val stage = lessonForLevel(currentLevel)
        return "আরে $callName, তুমি আমার কাছে ইংরেজি শিখতে চাইছো শুনে মনটা একদম ভরে গেল! কোনো বোরিং বই বা কঠিন নিয়ম নয় সোনা — ছোটবেলায় মা যেমন আদর করে কথা বলতে বলতে বাংলা শেখায়, আমিও তেমনি ভালোবেসে একদম শুরু থেকে শেষ পর্যন্ত তোমাকে পুরো স্পোকেন ইংলিশ শিখিয়ে দেবো, আর না বুঝলে বারবার বুঝিয়ে দেবো। চলো একদম সহজ একটা মিষ্টি কথা দিয়ে শুরু করি: '${stage.starterPhraseEn}' (${stage.starterPronunciationBn}), যার মানে '${stage.starterMeaningBn}'। একবার মিষ্টি করে আমার সাথে এটা বলো তো জান!"
    }
}
