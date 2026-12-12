package com.example.core.islamic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class BukhariBookMeta(
    val bookNumber: Int,
    val titleBn: String,
    val titleEn: String,
    val hadithStart: Int,
    val hadithEnd: Int
)

data class BukhariHadithItem(
    val hadithNumber: Int,
    val bookNumber: Int,
    val bookTitleBn: String,
    val arabicText: String,
    val banglaText: String,
    val lessonBn: String = ""
)

/**
 * Complete Sahih al-Bukhari Sharif (সহীহ বুখারী শরীফ) repository:
 *  - All 97 authentic Books (কিতাব) with exact Hadith ranges (1..7563)
 *  - Offline foundational treasury of beloved Sahih Bukhari Hadiths (Arabic + Bengali + lesson)
 *  - Real-time Hadith fetcher (fawazahmed0 public Hadith CDN: ben-bukhari + ara-bukhari) for any
 *    Book section (1..97) or any individual Hadith number (1..7563)
 */
object SahihBukhariRepository {

    private val sectionCache = ConcurrentHashMap<Int, List<BukhariHadithItem>>()
    private val singleHadithCache = ConcurrentHashMap<Int, BukhariHadithItem>()

    val all97Books: List<BukhariBookMeta> = listOf(
        BukhariBookMeta(1, "ওহীর সূচনা", "Revelation", 1, 7),
        BukhariBookMeta(2, "ঈমান", "Belief (Iman)", 8, 58),
        BukhariBookMeta(3, "ইলম (জ্ঞান)", "Knowledge", 59, 134),
        BukhariBookMeta(4, "ওযু", "Ablutions (Wudu)", 135, 247),
        BukhariBookMeta(5, "গোসল", "Bathing (Ghusl)", 248, 293),
        BukhariBookMeta(6, "হায়েয", "Menstrual Periods", 294, 333),
        BukhariBookMeta(7, "তায়াম্মুম", "Tayammum", 334, 348),
        BukhariBookMeta(8, "সালাত (নামাজ)", "Prayers (Salat)", 349, 520),
        BukhariBookMeta(9, "সালাতের ওয়াক্তসমূহ", "Times of the Prayers", 521, 602),
        BukhariBookMeta(10, "আযান", "Call to Prayers (Adhaan)", 603, 875),
        BukhariBookMeta(11, "জুমু'আ", "Friday Prayer", 876, 941),
        BukhariBookMeta(12, "ভয়ের সালাত", "Fear Prayer", 942, 947),
        BukhariBookMeta(13, "দুই ঈদ", "The Two Festivals (Eids)", 948, 989),
        BukhariBookMeta(14, "বিতর সালাত", "Witr Prayer", 990, 1004),
        BukhariBookMeta(15, "বৃষ্টির দোয়া (ইস্তিসকা)", "Invoking Allah for Rain", 1005, 1039),
        BukhariBookMeta(16, "সূর্য ও চন্দ্রগ্রহণ", "Eclipses", 1040, 1066),
        BukhariBookMeta(17, "তিলাওয়াতে সিজদা", "Prostration During Recital", 1067, 1079),
        BukhariBookMeta(18, "সালাত কসর করা", "Shortening the Prayers", 1080, 1119),
        BukhariBookMeta(19, "তাহাজ্জুদ (রাতের নামাজ)", "Prayer at Night (Tahajjud)", 1120, 1187),
        BukhariBookMeta(20, "মক্কা ও মদীনা মসজিদের ফযীলত", "Virtues of Prayer at Makkah & Madinah", 1188, 1197),
        BukhariBookMeta(21, "সালাতে করণীয় ও বর্জনীয়", "Actions while Praying", 1198, 1223),
        BukhariBookMeta(22, "সালাতে ভুল (সাহু সিজদা)", "Forgetfulness in Prayer", 1224, 1236),
        BukhariBookMeta(23, "জানাযা", "Funerals (Al-Janaa'iz)", 1237, 1394),
        BukhariBookMeta(24, "যাকাত", "Obligatory Charity Tax (Zakat)", 1395, 1512),
        BukhariBookMeta(25, "হজ্জ", "Hajj (Pilgrimage)", 1513, 1772),
        BukhariBookMeta(26, "উমরাহ", "Umrah (Minor Pilgrimage)", 1773, 1805),
        BukhariBookMeta(27, "হজ্জে বাধাপ্রাপ্ত ব্যক্তি", "Pilgrims Prevented from Hajj", 1806, 1820),
        BukhariBookMeta(28, "ইহরামে শিকারের কাফফারা", "Penalty of Hunting in Ihram", 1821, 1866),
        BukhariBookMeta(29, "মদীনার ফযীলত", "Virtues of Madinah", 1867, 1890),
        BukhariBookMeta(30, "সিয়াম (রোজা)", "Fasting (Sawm)", 1891, 2007),
        BukhariBookMeta(31, "তারাবীহ সালাত", "Praying at Night in Ramadan", 2008, 2013),
        BukhariBookMeta(32, "লাইলাতুল কদরের ফযীলত", "Virtues of Night of Qadr", 2014, 2024),
        BukhariBookMeta(33, "ইতিকাফ", "Retiring to a Mosque (I'tikaf)", 2025, 2046),
        BukhariBookMeta(34, "ক্রয়-বিক্রয়", "Sales and Trade", 2047, 2238),
        BukhariBookMeta(35, "অগ্রিম ক্রয়-বিক্রয় (সালাম)", "Sales in Advance (As-Salam)", 2239, 2256),
        BukhariBookMeta(36, "শুফআ (অগ্রাধিকার ক্রয়)", "Shuf'a (Pre-emption)", 2257, 2259),
        BukhariBookMeta(37, "ভাড়া ও মজুরি", "Hiring", 2260, 2286),
        BukhariBookMeta(38, "ঋণ হস্তান্তর (হাওয়ালা)", "Transferance of Debt", 2287, 2289),
        BukhariBookMeta(39, "যামিনদারি (কাফালাহ)", "Kafalah (Surety)", 2290, 2298),
        BukhariBookMeta(40, "প্রতিনিধিত্ব (ওয়াকালাহ)", "Representation", 2299, 2319),
        BukhariBookMeta(41, "কৃষিকাজ", "Agriculture", 2320, 2350),
        BukhariBookMeta(42, "পানি বণ্টন", "Distribution of Water", 2351, 2383),
        BukhariBookMeta(43, "ঋণ আদায় ও দেউলিয়াত্ব", "Loans & Bankruptcy", 2384, 2409),
        BukhariBookMeta(44, "বিবাদ মীমাংসা", "Khusoomaat", 2410, 2425),
        BukhariBookMeta(45, "পড়ে পাওয়া বস্তু", "Lost Things Picked Up", 2426, 2439),
        BukhariBookMeta(46, "যুলুম ও অন্যায়", "Oppressions", 2440, 2482),
        BukhariBookMeta(47, "অংশীদারিত্ব", "Partnership", 2483, 2507),
        BukhariBookMeta(48, "বন্ধক রাখা", "Mortgaging", 2508, 2515),
        BukhariBookMeta(49, "দাসমুক্তি", "Manumission of Slaves", 2516, 2559),
        BukhariBookMeta(50, "মুকাতাব", "Makaatib", 2560, 2565),
        BukhariBookMeta(51, "হেবা ও উপহার", "Gifts", 2566, 2636),
        BukhariBookMeta(52, "সাক্ষ্যদান", "Witnesses", 2637, 2689),
        BukhariBookMeta(53, "সন্ধি ও মীমাংসা", "Peacemaking", 2690, 2710),
        BukhariBookMeta(54, "শর্তাবলি", "Conditions", 2711, 2737),
        BukhariBookMeta(55, "অসিয়ত", "Wills and Testaments", 2738, 2781),
        BukhariBookMeta(56, "জিহাদ ও সফর", "Fighting for the Cause of Allah", 2782, 3090),
        BukhariBookMeta(57, "খুমুস (এক-পঞ্চমাংশ)", "One-fifth of Booty", 3091, 3155),
        BukhariBookMeta(58, "জিযইয়া ও সন্ধি", "Jizyah and Mawaada'ah", 3156, 3189),
        BukhariBookMeta(59, "সৃষ্টির সূচনা", "Beginning of Creation", 3190, 3325),
        BukhariBookMeta(60, "নবী-রাসূলগণ (আ.)", "Prophets", 3326, 3488),
        BukhariBookMeta(61, "মানাকিব (নবী ও সাহাবাদের মর্যাদা)", "Virtues and Merits", 3489, 3648),
        BukhariBookMeta(62, "সাহাবায়ে কেরামের ফযীলত", "Companions of the Prophet", 3649, 3775),
        BukhariBookMeta(63, "আনসারদের মর্যাদা", "Merits of the Helpers in Madinah", 3776, 3948),
        BukhariBookMeta(64, "মাগাযী (যুদ্ধ-অভিযানসমূহ)", "Military Expeditions (Al-Maghaazi)", 3949, 4473),
        BukhariBookMeta(65, "তাফসীরুল কুরআন", "Prophetic Commentary on the Quran", 4474, 4977),
        BukhariBookMeta(66, "ফাযায়েলুল কুরআন", "Virtues of the Quran", 4978, 5062),
        BukhariBookMeta(67, "বিবাহ (নিকাহ)", "Wedlock & Marriage", 5063, 5250),
        BukhariBookMeta(68, "তালাক", "Divorce", 5251, 5350),
        BukhariBookMeta(69, "ভরণপোষণ", "Supporting the Family", 5351, 5372),
        BukhariBookMeta(70, "খাদ্যদ্রব্য", "Food & Meals", 5373, 5466),
        BukhariBookMeta(71, "আকীকা", "Sacrifice on Birth (Aqiqah)", 5467, 5474),
        BukhariBookMeta(72, "শিকার ও যবেহ", "Hunting & Slaughtering", 5475, 5544),
        BukhariBookMeta(73, "কুরবানী", "Al-Adha Festival Sacrifice", 5545, 5574),
        BukhariBookMeta(74, "পানীয়সমূহ", "Drinks", 5575, 5639),
        BukhariBookMeta(75, "রোগী ও চিকিৎসা সেবা", "Patients", 5640, 5677),
        BukhariBookMeta(76, "তিব্ব (চিকিৎসাবিজ্ঞান)", "Medicine", 5678, 5782),
        BukhariBookMeta(77, "পোশাক-পরিচ্ছদ", "Dress", 5783, 5969),
        BukhariBookMeta(78, "আদব ও শিষ্টাচার", "Good Manners and Form (Al-Adab)", 5970, 6226),
        BukhariBookMeta(79, "অনুমতি প্রার্থনা", "Asking Permission", 6227, 6303),
        BukhariBookMeta(80, "দোয়া ও মুনাজাত", "Invocations (Duas)", 6304, 6411),
        BukhariBookMeta(81, "রিকাক (হৃদয় গলানো উপদেশ)", "To Make the Heart Tender", 6412, 6593),
        BukhariBookMeta(82, "তাকদীর (ভাগ্য)", "Divine Will (Al-Qadar)", 6594, 6620),
        BukhariBookMeta(83, "শপথ ও মানত", "Oaths and Vows", 6621, 6707),
        BukhariBookMeta(84, "শপথের কাফফারা", "Expiation for Unfulfilled Oaths", 6708, 6722),
        BukhariBookMeta(85, "ফারায়েয (উত্তরাধিকার আইন)", "Laws of Inheritance", 6723, 6771),
        BukhariBookMeta(86, "হুদুদ (দণ্ডবিধি)", "Limits and Punishments", 6772, 6859),
        BukhariBookMeta(87, "দিয়াত (রক্তপণ)", "Blood Money", 6860, 6917),
        BukhariBookMeta(88, "মুরতাদ", "Apostates", 6918, 6939),
        BukhariBookMeta(89, "বাধ্যবাধকতা", "Coercion", 6940, 6952),
        BukhariBookMeta(90, "কৌশল অবলম্বন", "Tricks", 6953, 6981),
        BukhariBookMeta(91, "স্বপ্নের ব্যাখ্যা", "Interpretation of Dreams", 6982, 7047),
        BukhariBookMeta(92, "ফিতনা ও শেষ যামানা", "Afflictions and End of the World", 7048, 7136),
        BukhariBookMeta(93, "বিচার-আচার (আহকাম)", "Judgments", 7137, 7225),
        BukhariBookMeta(94, "আকাঙ্ক্ষা", "Wishes", 7226, 7245),
        BukhariBookMeta(95, "খবরে ওয়াহিদ", "Accepting Information Given by a Truthful Person", 7246, 7267),
        BukhariBookMeta(96, "কুরআন ও সুন্নাহ আঁকড়ে ধরা", "Holding Fast to the Quran and Sunnah", 7268, 7370),
        BukhariBookMeta(97, "তাওহীদ (আল্লাহর একত্ববাদ)", "Oneness & Uniqueness of Allah (Tawheed)", 7371, 7563)
    )

    /**
     * Offline foundational treasury of authentic Sahih Bukhari Hadiths for instant reading
     * and learning even without internet.
     */
    val offlineFeaturedHadiths: List<BukhariHadithItem> = listOf(
        BukhariHadithItem(
            hadithNumber = 1,
            bookNumber = 1,
            bookTitleBn = "ওহীর সূচনা",
            arabicText = "إِنَّمَا الأَعْمَالُ بِالنِّيَّاتِ، وَإِنَّمَا لِكُلِّ امْرِئٍ مَا نَوَى",
            banglaText = "হযরত উমর ইবনুল খাত্তাব (রা.) হতে বর্ণিত: রাসূলুল্লাহ (সা.) বলেছেন, 'সকল কাজের ফলাফল নিয়তের (উদ্দেশ্যের) ওপর নির্ভরশীল। প্রত্যেক ব্যক্তি তাই পাবে, যা সে নিয়ত করবে।'",
            lessonBn = "যেকোনো ভালো কাজ, নামাজ বা পড়াশোনা শুরু করার আগে খাঁটি নিয়ত করা সবচেয়ে জরুরি।"
        ),
        BukhariHadithItem(
            hadithNumber = 8,
            bookNumber = 2,
            bookTitleBn = "ঈমান",
            arabicText = "بُنِيَ الإِسْلاَمُ عَلَى خَمْسٍ: شَهَادَةِ أَنْ لاَ إِلَهَ إِلاَّ اللَّهُ وَأَنَّ مُحَمَّدًا رَسُولُ اللَّهِ، وَإِقَامِ الصَّلاَةِ، وَإِيتَاءِ الزَّكَاةِ، وَالْحَجِّ، وَصَوْمِ رَمَضَانَ",
            banglaText = "ইবনে উমর (রা.) হতে বর্ণিত: রাসূলুল্লাহ (সা.) বলেছেন, 'ইসলামের ভিত্তি পাঁচটি স্তম্ভের ওপর প্রতিষ্ঠিত—(১) এ সাক্ষ্য দেওয়া যে আল্লাহ ছাড়া কোনো সত্য উপাস্য নেই এবং মুহাম্মদ (সা.) আল্লাহর রাসূল, (২) নামাজ কায়েম করা, (৩) যাকাত আদায় করা, (৪) হজ্জ পালন করা এবং (৫) রমযানের রোজা রাখা।'",
            lessonBn = "ইসলামের এই ৫টি স্তম্ভ প্রতিটি মুসলিমের জীবনের মূল ভিত্তি।"
        ),
        BukhariHadithItem(
            hadithNumber = 13,
            bookNumber = 2,
            bookTitleBn = "ঈমান",
            arabicText = "لاَ يُؤْمِنُ أَحَدُكُمْ حَتَّى يُحِبَّ لأَخِيهِ مَا يُحِبُّ لِنَفْسِهِ",
            banglaText = "হযরত আনাস (রা.) হতে বর্ণিত: নবী করীম (সা.) বলেছেন, 'তোমাদের কেউ প্রকৃত মুমিন হতে পারবে না, যতক্ষণ না সে নিজের জন্য যা পছন্দ করে, তার ভাইয়ের জন্যও তাই পছন্দ করে।'",
            lessonBn = "অন্যের কল্যাণ কামনা ও হিংসামুক্ত অন্তরই প্রকৃত ঈমানের পরিচয়।"
        ),
        BukhariHadithItem(
            hadithNumber = 527,
            bookNumber = 9,
            bookTitleBn = "সালাতের ওয়াক্তসমূহ",
            arabicText = "أَيُّ الْعَمَلِ أَحَبُّ إِلَى اللَّهِ؟ قَالَ: الصَّلاَةُ عَلَى وَقْتِهَا، قَالَ ثُمَّ أَيٌّ؟ قَالَ: بِرُّ الْوَالِدَيْنِ",
            banglaText = "হযরত আব্দুল্লাহ ইবনে মাসঊদ (রা.) জিজ্ঞেস করলেন, 'আল্লাহর নিকট কোন আমল সবচেয়ে বেশি প্রিয়?' নবী (সা.) বললেন: 'সময়মতো নামাজ আদায় করা।' তিনি বললেন, 'এরপর কোনটি?' নবী (সা.) বললেন: 'পিতা-মাতার সাথে সদ্ব্যবহার করা।' তিনি বললেন, 'এরপর কোনটি?' নবী (সা.) বললেন: 'আল্লাহর রাস্তায় জিহাদ (সত্যের সংগ্রাম) করা।'",
            lessonBn = "পাঁচ ওয়াক্ত নামাজ সময়মতো পড়া এবং মা-বাবার খেদমত করা আল্লাহর কাছে সর্বোচ্চ প্রিয় আমল।"
        ),
        BukhariHadithItem(
            hadithNumber = 5027,
            bookNumber = 66,
            bookTitleBn = "ফাযায়েলুল কুরআন",
            arabicText = "خَيْرُكُمْ مَنْ تَعَلَّمَ الْقُرْآنَ وَعَلَّمَهُ",
            banglaText = "হযরত উসমান (রা.) হতে বর্ণিত: নবী করীম (সা.) বলেছেন, 'তোমাদের মধ্যে সর্বোত্তম সেই ব্যক্তি, যে নিজে কুরআন শেখে এবং অন্যকে তা শেখায়।'",
            lessonBn = "প্রতিদিন অল্প অল্প করে হলেও কুরআন শেখা ও অর্থ বোঝা অশেষ সওয়াবের কাজ।"
        ),
        BukhariHadithItem(
            hadithNumber = 5971,
            bookNumber = 78,
            bookTitleBn = "আদব ও শিষ্টাচার",
            arabicText = "مَنْ أَحَقُّ النَّاسِ بِحُسْنِ صَحَابَتِي؟ قَالَ: أُمُّكَ، قَالَ ثُمَّ مَنْ؟ قَالَ: أُمُّكَ، قَالَ ثُمَّ مَنْ؟ قَالَ: أُمُّكَ، قَالَ ثُمَّ مَنْ؟ قَالَ: أَبُوكَ",
            banglaText = "এক ব্যক্তি রাসূলুল্লাহ (সা.)-কে জিজ্ঞেস করলেন, 'মানুষের মধ্যে আমার উত্তম আচরণের সবচেয়ে বেশি হকদার কে?' তিনি বললেন, 'তোমার মা।' লোকটি বলল, 'তারপর কে?' তিনি বললেন, 'তোমার মা।' সে বলল, 'তারপর কে?' তিনি বললেন, 'তোমার মা।' সে বলল, 'তারপর কে?' তিনি বললেন, 'তোমার বাবা।'",
            lessonBn = "ইসলামে মায়ের মর্যাদা তিনগুণ বেশি এবং পিতা-মাতার সন্তুষ্টিতে আল্লাহর সন্তুষ্টি নিহিত।"
        ),
        BukhariHadithItem(
            hadithNumber = 6018,
            bookNumber = 78,
            bookTitleBn = "আদব ও শিষ্টাচার",
            arabicText = "مَنْ كَانَ يُؤْمِنُ بِاللَّهِ وَالْيَوْمِ الآخِرِ فَلْيَقُلْ خَيْرًا أَوْ لِيَصْمُتْ",
            banglaText = "হযরত আবু হুরায়রা (রা.) হতে বর্ণিত: রাসূলুল্লাহ (সা.) বলেছেন, 'যে ব্যক্তি আল্লাহ ও আখিরাতের ওপর ঈমান রাখে, সে যেন ভালো কথা বলে অথবা চুপ থাকে।'",
            lessonBn = "কথাবার্তায় ভদ্রতা, সত্যবাদিতা ও সংযম মুমিনের সৌন্দর্য।"
        ),
        BukhariHadithItem(
            hadithNumber = 6114,
            bookNumber = 78,
            bookTitleBn = "আদব ও শিষ্টাচার",
            arabicText = "لَيْسَ الشَّدِيدُ بِالصُّرَعَةِ، إِنَّمَا الشَّدِيدُ الَّذِي يَمْلِكُ نَفْسَهُ عِنْدَ الْغَضَبِ",
            banglaText = "হযরত আবু হুরায়রা (রা.) হতে বর্ণিত: রাসূলুল্লাহ (সা.) বলেছেন, 'প্রকৃত বীর সেই নয় যে কুস্তিতে অন্যকে হারিয়ে দেয়; বরং প্রকৃত শক্তিশালী সেই ব্যক্তি যে রাগের সময় নিজেকে নিয়ন্ত্রণ করতে পারে।'",
            lessonBn = "রাগ দমন করা এবং ধৈর্য ধরা প্রকৃত মানসিক শক্তির পরিচয়।"
        ),
        BukhariHadithItem(
            hadithNumber = 6406,
            bookNumber = 80,
            bookTitleBn = "দোয়া ও মুনাজাত",
            arabicText = "كَلِمَتَانِ خَفِيفَتَانِ عَلَى اللِّسَانِ، ثَقِيلَتَانِ فِي الْمِيزَانِ، حَبِيبَتَانِ إِلَى الرَّحْمَنِ: سُبْحَانَ اللَّهِ وَبِحَمْدِهِ، سُبْحَانَ اللَّهِ الْعَظِيمِ",
            banglaText = "হযরত আবু হুরায়রা (রা.) হতে বর্ণিত: নবী (সা.) বলেছেন, 'দুটি বাক্য এমন রয়েছে যা জিহ্বায় উচ্চারণে খুবই সহজ, কিন্তু মীযানের পাল্লায় অত্যন্ত ভারী এবং পরম করুণাময় আল্লাহর নিকট অতি প্রিয়: সুবহানাল্লাহি ওয়া বিহামদিহী, সুবহানাল্লাহিল আযীম।'",
            lessonBn = "কাজকর্মের ফাঁকে এই ছোট্ট তাসবীহ পড়লে অসীম নেকি অর্জিত হয়।"
        )
    )

    fun bookTitleForNumber(bookNumber: Int): String =
        all97Books.firstOrNull { it.bookNumber == bookNumber }?.titleBn ?: "সহীহ বুখারী (কিতাব $bookNumber)"

    /**
     * Fetches authentic Sahih Bukhari Hadiths for any Book section (1..97) in Bengali + Arabic
     * from the public Hadith API CDN, with graceful fallback to offline featured Hadiths.
     */
    suspend fun fetchBookHadiths(bookNumber: Int): Result<List<BukhariHadithItem>> = withContext(Dispatchers.IO) {
        val clamped = bookNumber.coerceIn(1, 97)
        sectionCache[clamped]?.let { return@withContext Result.success(it) }

        val bookTitle = bookTitleForNumber(clamped)
        val remote = runCatching {
            val bnJson = httpGetString("https://cdn.jsdelivr.net/gh/fawazahmed0/hadith-api@1/editions/ben-bukhari/sections/$clamped.min.json")
                ?: httpGetString("https://cdn.jsdelivr.net/gh/fawazahmed0/hadith-api@1/editions/ben-bukhari/sections/$clamped.json")
                ?: error("Bengali section unavailable")
            val arJson = runCatching {
                httpGetString("https://cdn.jsdelivr.net/gh/fawazahmed0/hadith-api@1/editions/ara-bukhari/sections/$clamped.min.json")
            }.getOrNull()

            val bnRoot = JSONObject(bnJson)
            val bnArr = bnRoot.getJSONArray("hadiths")
            val arMap = HashMap<Int, String>()
            if (!arJson.isNullOrBlank()) {
                runCatching {
                    val arArr = JSONObject(arJson).getJSONArray("hadiths")
                    for (i in 0 until arArr.length()) {
                        val obj = arArr.getJSONObject(i)
                        val num = obj.optInt("hadithnumber", 0)
                        val txt = obj.optString("text", "").trim()
                        if (num > 0 && txt.isNotBlank()) arMap[num] = txt
                    }
                }
            }

            val items = ArrayList<BukhariHadithItem>(bnArr.length())
            for (i in 0 until bnArr.length()) {
                val obj = bnArr.getJSONObject(i)
                val num = obj.optInt("hadithnumber", 0)
                val bnText = obj.optString("text", "").trim()
                if (bnText.isBlank()) continue
                items.add(
                    BukhariHadithItem(
                        hadithNumber = num,
                        bookNumber = clamped,
                        bookTitleBn = bookTitle,
                        arabicText = arMap[num].orEmpty(),
                        banglaText = bnText
                    )
                )
            }
            items
        }

        remote.getOrNull()?.takeIf { it.isNotEmpty() }?.let { fetched ->
            sectionCache[clamped] = fetched
            return@withContext Result.success(fetched)
        }

        val offlineMatches = offlineFeaturedHadiths.filter { it.bookNumber == clamped }
        if (offlineMatches.isNotEmpty()) {
            return@withContext Result.success(offlineMatches)
        }

        Result.failure(
            remote.exceptionOrNull()
                ?: IllegalStateException("নেটওয়ার্ক ধীর হওয়ায় হাদীস লোড হয়নি। মায়া-কে সরাসরি হাদীস নম্বর বা বিষয় জিজ্ঞেস করুন।")
        )
    }

    /**
     * Fetches any individual Sahih Bukhari Hadith by number (1..7563) in Bengali + Arabic.
     */
    suspend fun fetchSingleHadith(hadithNumber: Int): Result<BukhariHadithItem> = withContext(Dispatchers.IO) {
        val clamped = hadithNumber.coerceIn(1, 7563)
        singleHadithCache[clamped]?.let { return@withContext Result.success(it) }
        offlineFeaturedHadiths.firstOrNull { it.hadithNumber == clamped }?.let {
            return@withContext Result.success(it)
        }

        val bookMeta = all97Books.firstOrNull { clamped in it.hadithStart..it.hadithEnd }
        val remote = runCatching {
            val bnJson = httpGetString("https://cdn.jsdelivr.net/gh/fawazahmed0/hadith-api@1/editions/ben-bukhari/$clamped.min.json")
                ?: error("Hadith #$clamped unavailable")
            val arJson = runCatching {
                httpGetString("https://cdn.jsdelivr.net/gh/fawazahmed0/hadith-api@1/editions/ara-bukhari/$clamped.min.json")
            }.getOrNull()

            val bnArr = JSONObject(bnJson).getJSONArray("hadiths")
            val bnText = bnArr.getJSONObject(0).optString("text", "").trim()
            val arText = arJson?.let {
                runCatching { JSONObject(it).getJSONArray("hadiths").getJSONObject(0).optString("text", "").trim() }.getOrDefault("")
            }.orEmpty()

            BukhariHadithItem(
                hadithNumber = clamped,
                bookNumber = bookMeta?.bookNumber ?: 0,
                bookTitleBn = bookMeta?.titleBn ?: "সহীহ বুখারী শরীফ",
                arabicText = arText,
                banglaText = bnText
            )
        }

        remote.getOrNull()?.takeIf { it.banglaText.isNotBlank() }?.let { item ->
            singleHadithCache[clamped] = item
            return@withContext Result.success(item)
        }

        Result.failure(
            remote.exceptionOrNull()
                ?: IllegalStateException("হাদীস নং $clamped লোড করা যায়নি। মায়া-কে জিজ্ঞেস করুন।")
        )
    }

    private fun httpGetString(urlStr: String): String? {
        val conn = (URL(urlStr).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 16_000
            setRequestProperty("Accept", "application/json")
        }
        return try {
            if (conn.responseCode in 200..299) {
                conn.inputStream.bufferedReader().use { it.readText() }
            } else {
                null
            }
        } finally {
            conn.disconnect()
        }
    }
}
