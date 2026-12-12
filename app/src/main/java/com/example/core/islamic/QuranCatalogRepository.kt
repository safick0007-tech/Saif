package com.example.core.islamic

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap

data class QuranSurahMeta(
    val number: Int,
    val arabicName: String,
    val banglaName: String,
    val englishName: String,
    val meaningBn: String,
    val revelationTypeBn: String,
    val ayahCount: Int,
    val juzInfoBn: String
)

data class QuranAyahItem(
    val numberInSurah: Int,
    val arabicText: String,
    val pronunciationBnOrEn: String,
    val banglaTranslation: String
)

/**
 * Complete A-to-Z Al-Quran catalog (all 114 Surahs) with offline essential Namaz Surahs
 * and live Uthmani Arabic + Bengali translation + transliteration loader (all 6,236 Ayahs).
 */
object QuranCatalogRepository {

    private val surahCache = ConcurrentHashMap<Int, List<QuranAyahItem>>()

    val allSurahs: List<QuranSurahMeta> = listOf(
        QuranSurahMeta(1, "الفاتحة", "সূরা আল-ফাতিহা", "Al-Fatiha", "সূচনা", "মাক্কী", 7, "পারা ১"),
        QuranSurahMeta(2, "البقرة", "সূরা আল-বাকারা", "Al-Baqarah", "বকনা-বাছুর", "মাদানী", 286, "পারা ১-৩"),
        QuranSurahMeta(3, "آل عمران", "সূরা আলে-ইমরান", "Aal-E-Imran", "ইমরানের পরিবার", "মাদানী", 200, "পারা ৩-৪"),
        QuranSurahMeta(4, "النساء", "সূরা আন-নিসা", "An-Nisa", "নারী", "মাদানী", 176, "পারা ৪-৬"),
        QuranSurahMeta(5, "المائدة", "সূরা আল-মায়িদাহ", "Al-Ma'idah", "খাদ্য পরিবেশিত টেবিল", "মাদানী", 120, "পারা ৬-৭"),
        QuranSurahMeta(6, "الأنعام", "সূরা আল-আনআম", "Al-An'am", "গবাদি পশু", "মাক্কী", 165, "পারা ৭-৮"),
        QuranSurahMeta(7, "الأعراف", "সূরা আল-আ'রাফ", "Al-A'raf", "উঁচু স্থান", "মাক্কী", 206, "পারা ৮-৯"),
        QuranSurahMeta(8, "الأنفال", "সূরা আল-আনফাল", "Al-Anfal", "যুদ্ধলব্ধ সম্পদ", "মাদানী", 75, "পারা ৯-১০"),
        QuranSurahMeta(9, "التوبة", "সূরা আত-তাওবাহ", "At-Tawbah", "অনুশোচনা", "মাদানী", 129, "পারা ১০-১১"),
        QuranSurahMeta(10, "يونس", "সূরা ইউনুস", "Yunus", "নবী ইউনুস (আ.)", "মাক্কী", 109, "পারা ১১"),
        QuranSurahMeta(11, "هود", "সূরা হুদ", "Hud", "নবী হুদ (আ.)", "মাক্কী", 123, "পারা ১১-১২"),
        QuranSurahMeta(12, "يوسف", "সূরা ইউসুফ", "Yusuf", "নবী ইউসুফ (আ.)", "মাক্কী", 111, "পারা ১২-১৩"),
        QuranSurahMeta(13, "الرعد", "সূরা আর-রা'দ", "Ar-Ra'd", "বজ্রনাদ", "মাদানী", 43, "পারা ১৩"),
        QuranSurahMeta(14, "إبراهيم", "সূরা ইবরাহীম", "Ibrahim", "নবী ইবরাহীম (আ.)", "মাক্কী", 52, "পারা ১৩"),
        QuranSurahMeta(15, "الحجر", "সূরা আল-হিজর", "Al-Hijr", "পাথুরে উপত্যকা", "মাক্কী", 99, "পারা ১৪"),
        QuranSurahMeta(16, "النحل", "সূরা আন-নাহল", "An-Nahl", "মৌমাছি", "মাক্কী", 128, "পারা ১৪"),
        QuranSurahMeta(17, "الإسراء", "সূরা বনী-ইসরাঈল", "Al-Isra", "নৈশভ্রমণ (মেরাজ)", "মাক্কী", 111, "পারা ১৫"),
        QuranSurahMeta(18, "الكهف", "সূরা আল-কাহফ", "Al-Kahf", "গুহা", "মাক্কী", 110, "পারা ১৫-১৬"),
        QuranSurahMeta(19, "مريم", "সূরা মারইয়াম", "Maryam", "বিবি মারইয়াম (আ.)", "মাক্কী", 98, "পারা ১৬"),
        QuranSurahMeta(20, "طه", "সূরা ত্বা-হা", "Ta-Ha", "ত্বা-হা", "মাক্কী", 135, "পারা ১৬"),
        QuranSurahMeta(21, "الأنبياء", "সূরা আল-আম্বিয়া", "Al-Anbiya", "নবীগণ", "মাক্কী", 112, "পারা ১৭"),
        QuranSurahMeta(22, "الحج", "সূরা আল-হজ্জ", "Al-Hajj", "হজ্জ", "মাদানী", 78, "পারা ১৭"),
        QuranSurahMeta(23, "المؤمنون", "সূরা আল-মুমিনূন", "Al-Mu'minun", "মুমিনগণ", "মাক্কী", 118, "পারা ১৮"),
        QuranSurahMeta(24, "النور", "সূরা আন-নূর", "An-Nur", "আলো", "মাদানী", 64, "পারা ১৮"),
        QuranSurahMeta(25, "الفرقان", "সূরা আল-ফুরকান", "Al-Furqan", "সত্য-মিথ্যার মানদণ্ড", "মাক্কী", 77, "পারা ১৮-১৯"),
        QuranSurahMeta(26, "الشعراء", "সূরা আশ-শু'আরা", "Ash-Shu'ara", "কবিগণ", "মাক্কী", 227, "পারা ১৯"),
        QuranSurahMeta(27, "النمل", "সূরা আন-নামল", "An-Naml", "পিপীলিকা", "মাক্কী", 93, "পারা ১৯-২০"),
        QuranSurahMeta(28, "القصص", "সূরা আল-কাসাস", "Al-Qasas", "কাহিনী", "মাক্কী", 88, "পারা ২০"),
        QuranSurahMeta(29, "العنكبوت", "সূরা আল-আনকাবূত", "Al-Ankabut", "মাকড়সা", "মাক্কী", 69, "পারা ২০-২১"),
        QuranSurahMeta(30, "الروم", "সূরা আর-রূম", "Ar-Rum", "রোমান জাতি", "মাক্কী", 60, "পারা ২১"),
        QuranSurahMeta(31, "لقمان", "সূরা লুকমান", "Luqman", "হযরত লুকমান (আ.)", "মাক্কী", 34, "পারা ২১"),
        QuranSurahMeta(32, "السجدة", "সূরা আস-সাজদাহ", "As-Sajdah", "সিজদা", "মাক্কী", 30, "পারা ২১"),
        QuranSurahMeta(33, "الأحزاب", "সূরা আল-আহযাব", "Al-Ahzab", "সম্মিলিত বাহিনী", "মাদানী", 73, "পারা ২১-২২"),
        QuranSurahMeta(34, "سبإ", "সূরা সাবা", "Saba", "সাবা জাতি", "মাক্কী", 54, "পারা ২২"),
        QuranSurahMeta(35, "فاطر", "সূরা ফাতির", "Fatir", "আদি স্রষ্টা", "মাক্কী", 45, "পারা ২২"),
        QuranSurahMeta(36, "يس", "সূরা ইয়াসীন", "Ya-Sin", "কুরআনের হৃদয় (ইয়াসীন)", "মাক্কী", 83, "পারা ২২-২৩"),
        QuranSurahMeta(37, "الصافات", "সূরা আস-সাফফাত", "As-Saffat", "সারিবদ্ধভাবে দণ্ডায়মান", "মাক্কী", 182, "পারা ২৩"),
        QuranSurahMeta(38, "ص", "সূরা সোয়াদ", "Sad", "সোয়াদ", "মাক্কী", 88, "পারা ২৩"),
        QuranSurahMeta(39, "الزمر", "সূরা আয-যুমার", "Az-Zumar", "দলসমূহ", "মাক্কী", 75, "পারা ২৩-২৪"),
        QuranSurahMeta(40, "غافر", "সূরা আল-মুমিন (গাফির)", "Ghafir", "ক্ষমাশীল", "মাক্কী", 85, "পারা ২৪"),
        QuranSurahMeta(41, "فصلت", "সূরা হা-মীম সাজদাহ", "Fussilat", "সুস্পষ্ট বিবরণ", "মাক্কী", 54, "পারা ২৪-২৫"),
        QuranSurahMeta(42, "الشورى", "সূরা আশ-শূরা", "Ash-Shura", "পরামর্শ", "মাক্কী", 53, "পারা ২৫"),
        QuranSurahMeta(43, "الزخرف", "সূরা আয-যুখরুফ", "Az-Zukhruf", "সোনাদানা", "মাক্কী", 89, "পারা ২৫"),
        QuranSurahMeta(44, "الدخان", "সূরা আদ-দুখান", "Ad-Dukhan", "ধোঁয়া", "মাক্কী", 59, "পারা ২৫"),
        QuranSurahMeta(45, "الجاثية", "সূরা আল-জাসিয়াহ", "Al-Jathiyah", "নতজানু", "মাক্কী", 37, "পারা ২৫"),
        QuranSurahMeta(46, "الأحقاف", "সূরা আল-আহকাফ", "Al-Ahqaf", "বালুর পাহাড়", "মাক্কী", 35, "পারা ২৬"),
        QuranSurahMeta(47, "محمد", "সূরা মুহাম্মদ", "Muhammad", "হযরত মুহাম্মদ (সা.)", "মাদানী", 38, "পারা ২৬"),
        QuranSurahMeta(48, "الفتح", "সূরা আল-ফাতহ", "Al-Fath", "বিজয়", "মাদানী", 29, "পারা ২৬"),
        QuranSurahMeta(49, "الحجرات", "সূরা আল-হুজুরাত", "Al-Hujurat", "বাসগৃহসমূহ", "মাদানী", 18, "পারা ২৬"),
        QuranSurahMeta(50, "ق", "সূরা ক্বাফ", "Qaf", "ক্বাফ", "মাক্কী", 45, "পারা ২৬"),
        QuranSurahMeta(51, "الذاريات", "সূরা আয-যারিয়াত", "Adh-Dhariyat", "বিক্ষেপকারী বায়ু", "মাক্কী", 60, "পারা ২৬-২৭"),
        QuranSurahMeta(52, "الطور", "সূরা আত-তূর", "At-Tur", "তূর পাহাড়", "মাক্কী", 49, "পারা ২৭"),
        QuranSurahMeta(53, "النجم", "সূরা আন-নাজম", "An-Najm", "নক্ষত্র", "মাক্কী", 62, "পারা ২৭"),
        QuranSurahMeta(54, "القمر", "সূরা আল-কামার", "Al-Qamar", "চন্দ্র", "মাক্কী", 55, "পারা ২৭"),
        QuranSurahMeta(55, "الرحمن", "সূরা আর-রাহমান", "Ar-Rahman", "পরম করুণাময়", "মাদানী", 78, "পারা ২৭"),
        QuranSurahMeta(56, "الواقعة", "সূরা আল-ওয়াকিয়াহ", "Al-Waqi'ah", "নিশ্চিত ঘটনা", "মাক্কী", 96, "পারা ২৭"),
        QuranSurahMeta(57, "الحديد", "সূরা আল-হাদীদ", "Al-Hadid", "লোহা", "মাদানী", 29, "পারা ২৭"),
        QuranSurahMeta(58, "المجادلة", "সূরা আল-মুজাদালাহ", "Al-Mujadila", "অনুযোগকারিণী", "মাদানী", 22, "পারা ২৮"),
        QuranSurahMeta(59, "الحشر", "সূরা আল-হাশর", "Al-Hashr", "সমাবেশ", "মাদানী", 24, "পারা ২৮"),
        QuranSurahMeta(60, "الممتحنة", "সূরা আল-মুমতাহিনাহ", "Al-Mumtahanah", "নারী পরীক্ষা", "মাদানী", 13, "পারা ২৮"),
        QuranSurahMeta(61, "الصف", "সূরা আস-সাফ", "As-Saff", "সারিবদ্ধ সৈন্যদল", "মাদানী", 14, "পারা ২৮"),
        QuranSurahMeta(62, "الجمعة", "সূরা আল-জুমুআহ", "Al-Jumu'ah", "শুক্রবার / জুম্মা", "মাদানী", 11, "পারা ২৮"),
        QuranSurahMeta(63, "المنافقون", "সূরা আল-মুনাফিকূন", "Al-Munafiqun", "কপট বিশ্বাসীগণ", "মাদানী", 11, "পারা ২৮"),
        QuranSurahMeta(64, "التغابن", "সূরা আত-তাগাবুন", "At-Taghabun", "মোহ অপসারণ", "মাদানী", 18, "পারা ২৮"),
        QuranSurahMeta(65, "الطلاق", "সূরা আত-তালাক", "At-Talaq", "তালাক", "মাদানী", 12, "পারা ২৮"),
        QuranSurahMeta(66, "التحريم", "সূরা আত-তাহরীম", "At-Tahrim", "নিষিদ্ধকরণ", "মাদানী", 12, "পারা ২৮"),
        QuranSurahMeta(67, "الملك", "সূরা আল-মুলক", "Al-Mulk", "সার্বভৌম কর্তৃত্ব", "মাক্কী", 30, "পারা ২৯"),
        QuranSurahMeta(68, "القلم", "সূরা আল-কালাম", "Al-Qalam", "কলম", "মাক্কী", 52, "পারা ২৯"),
        QuranSurahMeta(69, "الحاقة", "সূরা আল-হাক্কাহ", "Al-Haqqah", "নিশ্চিত সত্য", "মাক্কী", 52, "পারা ২৯"),
        QuranSurahMeta(70, "المعارج", "সূরা আল-মাআরিজ", "Al-Ma'arij", "উন্নয়নের সোপান", "মাক্কী", 44, "পারা ২৯"),
        QuranSurahMeta(71, "نوح", "সূরা নূহ", "Nuh", "নবী নূহ (আ.)", "মাক্কী", 28, "পারা ২৯"),
        QuranSurahMeta(72, "الجن", "সূরা আল-জিন", "Al-Jinn", "জিন সম্প্রদায়", "মাক্কী", 28, "পারা ২৯"),
        QuranSurahMeta(73, "المزمل", "সূরা আল-মুযযাম্মিল", "Al-Muzzammil", "বস্ত্রাচ্ছাদিত", "মাক্কী", 20, "পারা ২৯"),
        QuranSurahMeta(74, "المدثر", "সূরা আল-মুদ্দাসসির", "Al-Muddaththir", "পোশাক পরিহিত", "মাক্কী", 56, "পারা ২৯"),
        QuranSurahMeta(75, "القيامة", "সূরা আল-কিয়ামাহ", "Al-Qiyamah", "পুনরুত্থান", "মাক্কী", 40, "পারা ২৯"),
        QuranSurahMeta(76, "الإنسان", "সূরা আদ-দাহর (আল-ইনসান)", "Al-Insan", "মানুষ", "মাদানী", 31, "পারা ২৯"),
        QuranSurahMeta(77, "المرسلات", "সূরা আল-মুরসালাত", "Al-Mursalat", "প্রেরিত বায়ু", "মাক্কী", 50, "পারা ২৯"),
        QuranSurahMeta(78, "النبإ", "সূরা আন-নাবা", "An-Naba", "মহাসংবাদ", "মাক্কী", 40, "পারা ৩০"),
        QuranSurahMeta(79, "النازعات", "সূরা আন-নাযিআত", "An-Nazi'at", "প্রচেষ্টাকারী", "মাক্কী", 46, "পারা ৩০"),
        QuranSurahMeta(80, "عبس", "সূরা আবাসা", "Abasa", "তিনি ভ্রুকুটি করলেন", "মাক্কী", 42, "পারা ৩০"),
        QuranSurahMeta(81, "التكوير", "সূরা আত-তাকভীর", "At-Takwir", "অন্ধকারাচ্ছন্ন", "মাক্কী", 29, "পারা ৩০"),
        QuranSurahMeta(82, "الإنفطار", "সূরা আল-ইনফিতার", "Al-Infitar", "বিদীর্ণ হওয়া", "মাক্কী", 19, "পারা ৩০"),
        QuranSurahMeta(83, "المطففين", "সূরা আল-মুতাফফিফীন", "Al-Mutaffifin", "মাপে কম দেওয়া", "মাক্কী", 36, "পারা ৩০"),
        QuranSurahMeta(84, "الإنشقاق", "সূরা আল-ইনশিকাক", "Al-Inshiqaq", "খণ্ড-বিখণ্ডকরণ", "মাক্কী", 25, "পারা ৩০"),
        QuranSurahMeta(85, "البروج", "সূরা আল-বুরূজ", "Al-Buruj", "নক্ষত্রপুঞ্জ", "মাক্কী", 22, "পারা ৩০"),
        QuranSurahMeta(86, "الطارق", "সূরা আত-তারিক", "At-Tariq", "রাতের আগন্তুক", "মাক্কী", 17, "পারা ৩০"),
        QuranSurahMeta(87, "الأعلى", "সূরা আল-আ'লা", "Al-A'la", "সর্বোন্নত", "মাক্কী", 19, "পারা ৩০"),
        QuranSurahMeta(88, "الغاشية", "সূরা আল-গাশিয়াহ", "Al-Ghashiyah", "বিহ্বলকর ঘটনা", "মাক্কী", 26, "পারা ৩০"),
        QuranSurahMeta(89, "الفجر", "সূরা আল-ফাজর", "Al-Fajr", "ভোরবেলা", "মাক্কী", 30, "পারা ৩০"),
        QuranSurahMeta(90, "البلد", "সূরা আল-বালাদ", "Al-Balad", "নগরী", "মাক্কী", 20, "পারা ৩০"),
        QuranSurahMeta(91, "الشمس", "সূরা আশ-শামস", "Ash-Shams", "সূর্য", "মাক্কী", 15, "পারা ৩০"),
        QuranSurahMeta(92, "الليل", "সূরা আল-লাইল", "Al-Layl", "রাত্রি", "মাক্কী", 21, "পারা ৩০"),
        QuranSurahMeta(93, "الضحى", "সূরা আদ-দুহা", "Ad-Duha", "পূর্বাহ্ণ", "মাক্কী", 11, "পারা ৩০"),
        QuranSurahMeta(94, "الشرح", "সূরা আল-ইনশিরাহ", "Ash-Sharh", "বক্ষ প্রশস্তকরণ", "মাক্কী", 8, "পারা ৩০"),
        QuranSurahMeta(95, "التين", "সূরা আত-তীন", "At-Tin", "ডুমুর", "মাক্কী", 8, "পারা ৩০"),
        QuranSurahMeta(96, "العلق", "সূরা আল-আলাক", "Al-Alaq", "রক্তপিণ্ড (প্রথম ওহী)", "মাক্কী", 19, "পারা ৩০"),
        QuranSurahMeta(97, "القدر", "সূরা আল-কদর", "Al-Qadr", "মহিমান্বিত রজনী", "মাক্কী", 5, "পারা ৩০"),
        QuranSurahMeta(98, "البينة", "সূরা আল-বাইয়্যিনাহ", "Al-Bayyinah", "সুস্পষ্ট প্রমাণ", "মাদানী", 8, "পারা ৩০"),
        QuranSurahMeta(99, "الزلزلة", "সূরা আয-যিলযাল", "Az-Zalzalah", "ভূমিকম্প", "মাদানী", 8, "পারা ৩০"),
        QuranSurahMeta(100, "العاديات", "সূরা আল-আদিয়াত", "Al-Adiyat", "অভিযানকারী", "মাক্কী", 11, "পারা ৩০"),
        QuranSurahMeta(101, "القارعة", "সূরা আল-কারিআহ", "Al-Qari'ah", "মহাসংকট", "মাক্কী", 11, "পারা ৩০"),
        QuranSurahMeta(102, "التكاثر", "সূরা আত-তাকাসুর", "At-Takathur", "প্রাচুর্যের প্রতিযোগিতা", "মাক্কী", 8, "পারা ৩০"),
        QuranSurahMeta(103, "العصر", "সূরা আল-আসর", "Al-Asr", "মহাকাল / সময়", "মাক্কী", 3, "পারা ৩০"),
        QuranSurahMeta(104, "الهمزة", "সূরা আল-হুমাযাহ", "Al-Humazah", "পরনিন্দাকারী", "মাক্কী", 9, "পারা ৩০"),
        QuranSurahMeta(105, "الفيل", "সূরা আল-ফীল", "Al-Fil", "হাতি", "মাক্কী", 5, "পারা ৩০"),
        QuranSurahMeta(106, "قريش", "সূরা কুরাইশ", "Quraysh", "কুরাইশ গোত্র", "মাক্কী", 4, "পারা ৩০"),
        QuranSurahMeta(107, "الماعون", "সূরা আল-মাঊন", "Al-Ma'un", "নিত্যপ্রয়োজনীয় সাহায্য", "মাক্কী", 7, "পারা ৩০"),
        QuranSurahMeta(108, "الكوثر", "সূরা আল-কাওসার", "Al-Kawthar", "জান্নাতের ঝরনা (কাওসার)", "মাক্কী", 3, "পারা ৩০"),
        QuranSurahMeta(109, "الكافرون", "সূরা আল-কাফিরূন", "Al-Kafirun", "অবিশ্বাসীগণ", "মাক্কী", 6, "পারা ৩০"),
        QuranSurahMeta(110, "النصر", "সূরা আন-নাসর", "An-Nasr", "সাহায্য ও বিজয়", "মাদানী", 3, "পারা ৩০"),
        QuranSurahMeta(111, "المسد", "সূরা আল-লাহাব", "Al-Masad", "জ্বলন্ত অঙ্গার", "মাক্কী", 5, "পারা ৩০"),
        QuranSurahMeta(112, "الإخلاص", "সূরা আল-ইখলাস", "Al-Ikhlas", "একত্ববাদ (কুরআনের এক-তৃতীয়াংশ)", "মাক্কী", 4, "পারা ৩০"),
        QuranSurahMeta(113, "الفلق", "সূরা আল-ফালাক", "Al-Falaq", "প্রভাত", "মাক্কী", 5, "পারা ৩০"),
        QuranSurahMeta(114, "الناس", "সূরা আন-নাস", "An-Nas", "মানবজাতি", "মাক্কী", 6, "পারা ৩০")
    )

    /**
     * Built-in offline Namaz & essential Surahs so the user can read, memorize, and practice
     * even with zero internet connection.
     */
    private val offlineEssentialSurahs: Map<Int, List<QuranAyahItem>> = mapOf(
        1 to listOf(
            QuranAyahItem(1, "بِسْمِ اللَّهِ الرَّحْمَٰنِ الرَّحِيمِ", "বিসমিল্লা-হির রাহমা-নির রাহীম", "পরম করুণাময় ও অসীম দয়ালু আল্লাহর নামে শুরু করছি।"),
            QuranAyahItem(2, "الْحَمْدُ لِلَّهِ رَبِّ الْعَالَمِينَ", "আলহামদু লিল্লা-হি রাব্বিল আ-লামীন", "সমস্ত প্রশংসা জগৎসমূহের প্রতিপালক আল্লাহর জন্য।"),
            QuranAyahItem(3, "الرَّحْمَٰنِ الرَّحِيمِ", "আর-রাহমা-নির রাহীম", "যিনি পরম করুণাময়, অসীম দয়ালু।"),
            QuranAyahItem(4, "مَالِكِ يَوْمِ الدِّينِ", "মা-লিকি ইয়াওমিদ্দীন", "যিনি বিচার দিনের মালিক।"),
            QuranAyahItem(5, "إِيَّاكَ نَعْبُدُ وَإِيَّاكَ نَسْتَعِينُ", "ইয়্যা-কা না'বুদু ওয়া ইয়্যা-কা নাসতাঈন", "আমরা কেবল তোমারই ইবাদত করি এবং তোমারই কাছে সাহায্য প্রার্থনা করি।"),
            QuranAyahItem(6, "اهْدِنَا الصِّرَاطَ الْمُسْتَقِيمَ", "ইহদিনাস সিরা-তাল মুসতাকীম", "আমাদেরকে সরল-সঠিক পথ প্রদর্শন করো।"),
            QuranAyahItem(7, "صِرَاطَ الَّذِينَ أَنْعَمْتَ عَلَيْهِمْ غَيْرِ الْمَغْضُوبِ عَلَيْهِمْ وَلَا الضَّالِّينَ", "সিরা-তাল্লাযীনা আন'আমতা আলাইহিম, গাইরিল মাগদূবি আলাইহিম ওয়ালাদ দ-ল্লীন (আমীন)", "তাদের পথ, যাদের প্রতি তুমি অনুগ্রহ করেছ; তাদের পথ নয়, যাদের ওপর গযব নাজিল হয়েছে এবং যারা পথভ্রষ্ট হয়েছে।")
        ),
        103 to listOf(
            QuranAyahItem(1, "وَالْعَصْرِ", "ওয়াল আসর", "মহাকালের শপথ!"),
            QuranAyahItem(2, "إِنَّ الْإِنسَانَ لَفِي خُسْرٍ", "ইন্নাল ইনসা-না লাফী খুসর", "নিশ্চয়ই মানুষ ক্ষতিগ্রস্ততার মধ্যে নিমজ্জিত।"),
            QuranAyahItem(3, "إِلَّا الَّذِينَ آمَنُوا وَعَمِلُوا الصَّالِحَاتِ وَتَوَاصَوْا بِالْحَقِّ وَتَوَاصَوْا بِالصَّبْرِ", "ইল্লাল্লাযীনা আ-মানূ ওয়া আমিলুস সা-লিহা-তি ওয়া তাওয়া-সাও বিল হাক্কি ওয়া তাওয়া-সাও বিস সবর", "তবে তারা ব্যতীত যারা ঈমান এনেছে, সৎকর্ম করেছে এবং পরস্পরকে সত্যের ও ধৈর্যের উপদেশ দিয়েছে।")
        ),
        108 to listOf(
            QuranAyahItem(1, "إِنَّا أَعْطَيْنَاكَ الْكَوْثَرَ", "ইন্না আ'তাইনা-কাল কাওসার", "নিশ্চয়ই আমি তোমাকে কাওসার (অফুরন্ত কল্যাণ) দান করেছি।"),
            QuranAyahItem(2, "فَصَلِّ لِرَبِّكَ وَانْحَرْ", "ফাসাল্লি লিরাব্বিকা ওয়ানহার", "অতএব তোমার প্রতিপালকের উদ্দেশ্যে নামাজ আদায় করো এবং কুরবানি করো।"),
            QuranAyahItem(3, "إِنَّ شَانِئَكَ هُوَ الْأَبْتَرُ", "ইন্না শা-নিআকা হুওয়াল আবতার", "নিশ্চয়ই তোমার শত্রুই তো নির্বংশ।")
        ),
        109 to listOf(
            QuranAyahItem(1, "قُلْ يَا أَيُّهَا الْكَافِرُونَ", "কুল ইয়া- আইয়ুহাল কা-ফিরূন", "বলুন, হে কাফিরগণ!"),
            QuranAyahItem(2, "لَا أَعْبُدُ مَا تَعْبُدُونَ", "লা- আ'বুদু মা- তা'বুদূন", "আমি তার ইবাদত করি না, যার ইবাদত তোমরা করো।"),
            QuranAyahItem(3, "وَلَا أَنتُمْ عَابِدُونَ مَا أَعْبُدُ", "ওয়ালা- আনতুম আ-বিদূনা মা- আ'বুদ", "এবং তোমরাও তাঁর ইবাদতকারী নও, যাঁর ইবাদত আমি করি।"),
            QuranAyahItem(4, "وَلَا أَنَا عَابِدٌ مَّا عَبَدتُّمْ", "ওয়ালা- আনা আ-বিদুম মা- আবাত্তুম", "আর আমি তার ইবাদতকারী নই, যার ইবাদত তোমরা করে আসছো।"),
            QuranAyahItem(5, "وَلَا أَنتُمْ عَابِدُونَ مَا أَعْبُدُ", "ওয়ালা- আনতুম আ-বিদূনা মা- আ'বুদ", "এবং তোমরাও তাঁর ইবাদতকারী নও, যাঁর ইবাদত আমি করি।"),
            QuranAyahItem(6, "لَكُمْ دِينُكُمْ وَلِيَ دِينِ", "লাকুম দীনুকুম ওয়ালিয়া দীন", "তোমাদের দ্বীন তোমাদের জন্য এবং আমার দ্বীন আমার জন্য।")
        ),
        112 to listOf(
            QuranAyahItem(1, "قُلْ هُوَ اللَّهُ أَحَدٌ", "কুল হুওয়াল্লা-হু আহাদ", "বলুন, তিনিই আল্লাহ, এক ও অদ্বিতীয়।"),
            QuranAyahItem(2, "اللَّهُ الصَّمَدُ", "আল্লা-হুস সামাদ", "আল্লাহ অমুখাপেক্ষী (সকলেই তাঁর মুখাপেক্ষী)।"),
            QuranAyahItem(3, "لَمْ يَلِدْ وَلَمْ يُولَدْ", "লাম ইয়ালিদ ওয়ালাম ইউলাদ", "তিনি কাউকে জন্ম দেননি এবং তাঁকেও জন্ম দেওয়া হয়নি।"),
            QuranAyahItem(4, "وَلَمْ يَكُن لَّهُ كُفُوًا أَحَدٌ", "ওয়ালাম ইয়াকুল্লাহু কুফুওয়ান আহাদ", "এবং তাঁর সমতুল্য কেউই নেই।")
        ),
        113 to listOf(
            QuranAyahItem(1, "قُلْ أَعُوذُ بِرَبِّ الْفَلَقِ", "কুল আঊযু বিরাব্বিল ফালাক", "বলুন, আমি আশ্রয় প্রার্থনা করছি প্রভাতের প্রতিপালকের।"),
            QuranAyahItem(2, "مِن شَرِّ مَا خَلَقَ", "মিন শাররি মা- খালাক", "তিনি যা সৃষ্টি করেছেন তার অনিষ্ট হতে,"),
            QuranAyahItem(3, "وَمِن شَرِّ غَاسِقٍ إِذَا وَقَبَ", "ওয়া মিন শাররি গা-সিকিন ইযা- ওয়াকাব", "এবং অন্ধকার রাতের অনিষ্ট হতে, যখন তা ঘনিয়ে আসে,"),
            QuranAyahItem(4, "وَمِن شَرِّ النَّفَّاثَاتِ فِي الْعُقَدِ", "ওয়া মিন শাররিন নাফফা-সা-তি ফিল উকাদ", "এবং গ্রন্থিতে ফুঁকদানকারিণীদের অনিষ্ট হতে,"),
            QuranAyahItem(5, "وَمِن شَرِّ حَاسِدٍ إِذَا حَسَدَ", "ওয়া মিন শাররি হা-সিদিন ইযা- হাসাদ", "এবং হিংসুকের অনিষ্ট হতে, যখন সে হিংসা করে।")
        ),
        114 to listOf(
            QuranAyahItem(1, "قُلْ أَعُوذُ بِرَبِّ النَّاسِ", "কুল আঊযু বিরাব্বিন না-স", "বলুন, আমি আশ্রয় প্রার্থনা করছি মানুষের প্রতিপালকের,"),
            QuranAyahItem(2, "مَلِكِ النَّاسِ", "মালিকিন না-স", "মানুষের অধিপতির,"),
            QuranAyahItem(3, "إِلَٰهِ النَّاسِ", "ইলা-হিন না-স", "মানুষের উপাস্যের,"),
            QuranAyahItem(4, "مِن شَرِّ الْوَسْوَاسِ الْخَنَّاسِ", "মিন শাররিল ওয়াসওয়া-সিল খান্না-স", "আত্মগোপনকারী কুমন্ত্রণাদাতার অনিষ্ট হতে,"),
            QuranAyahItem(5, "الَّذِي يُوَسْوِسُ فِي صُدُورِ النَّاسِ", "আল্লাযী ইউওয়াসভিসু ফী সুদূরিন না-স", "যে মানুষের অন্তরে কুমন্ত্রণা দেয়,"),
            QuranAyahItem(6, "مِنَ الْجِنَّةِ وَالنَّاسِ", "মিনাল জিন্নাতি ওয়ান না-স", "জিনের মধ্য থেকে অথবা মানুষের মধ্য থেকে।")
        )
    )

    val ayatAlKursiOffline = QuranAyahItem(
        numberInSurah = 255,
        arabicText = "اللَّهُ لَا إِلَٰهَ إِلَّا هُوَ الْحَيُّ الْقَيُّومُ ۚ لَا تَأْخُذُهُ سِنَةٌ وَلَا نَوْمٌ ۚ لَّهُ مَا فِي السَّمَاوَاتِ وَمَا فِي الْأَرْضِ ۗ مَن ذَا الَّذِي يَشْفَعُ عِندَهُ إِلَّا بِإِذْنِهِ ۚ يَعْلَمُ مَا بَيْنَ أَيْدِيهِمْ وَمَا خَلْفَهُمْ ۖ وَلَا يُحِيطُونَ بِشَيْءٍ مِّنْ عِلْمِهِ إِلَّا بِمَا شَاءَ ۚ وَسِعَ كُرْسِيُّهُ السَّمَاوَاتِ وَالْأَرْضَ ۖ وَلَا يَئُودُهُ حِفْظُهُمَا ۚ وَهُوَ الْعَلِيُّ الْعَظِيمُ",
        pronunciationBnOrEn = "আল্লা-হু লা- ইলা-হা ইল্লা- হুওয়াল হাইয়্যুল কাইয়্যূম। লা- তা'খুযুহু সিনাতুওঁ ওয়ালা- নাওম। লাহু মা- ফিস সামা-ওয়া-তি ওয়ামা- ফিল আরদ। মান যাল্লাযী ইয়াশফা'উ ইনদাহু ইল্লা- বিইযনিহ। ইয়া'লামু মা- বাইনা আইদীহিম ওয়ামা- খালফাহুম। ওয়ালা- ইউহীতাূনা বিশাইইম মিন ইলমিহী ইল্লা- বিমা- শা-আ। ওয়াসিআ কুরসিয়্যুহুস সামা-ওয়া-তি ওয়াল আরদ। ওয়ালা- ইয়াঊদুহু হিফযুহুমা- ওয়াহুওয়াল আলিয়্যুল আযীম।",
        banglaTranslation = "আল্লাহ ছাড়া কোনো সত্য উপাস্য নেই। তিনি চিরঞ্জীব, সবকিছুর ধারক। তন্দ্রা বা নিদ্রা তাঁকে স্পর্শ করে না। আকাশমণ্ডলী ও পৃথিবীতে যা কিছু আছে সবই তাঁর। তাঁর অনুমতি ছাড়া তাঁর কাছে সুপারিশ করার কে আছে? তাদের সামনে ও পেছনে যা আছে সবই তিনি জানেন। তিনি যতটুকু ইচ্ছা করেন তা ছাড়া তাঁর জ্ঞানের কিছুই তারা আয়ত্ত করতে পারে না। তাঁর কুরসী আকাশমণ্ডলী ও পৃথিবীময় বিস্তৃত এবং এগুলোর রক্ষণাবেক্ষণ তাঁকে ক্লান্ত করে না। তিনিই সর্বোচ্চ, মহান। (সূরা আল-বাকারা, আয়াত ২৫৫)"
    )

    fun getOfflineSurahIfAvailable(surahNumber: Int): List<QuranAyahItem>? =
        surahCache[surahNumber] ?: offlineEssentialSurahs[surahNumber]

    /**
     * Fetches any of the 114 Surahs (all Ayahs with Uthmani Arabic + Bengali translation +
     * pronunciation transliteration) from Al-Quran Cloud public API, with instant offline fallback
     * for essential Namaz Surahs.
     */
    suspend fun fetchSurahAyahs(surahNumber: Int): Result<List<QuranAyahItem>> = withContext(Dispatchers.IO) {
        val clamped = surahNumber.coerceIn(1, 114)
        surahCache[clamped]?.let { return@withContext Result.success(it) }

        val remote = runCatching {
            val url = URL("https://api.alquran.cloud/v1/surah/$clamped/editions/quran-uthmani,bn.bengali,en.transliteration")
            val conn = (url.openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 12_000
                readTimeout = 18_000
                setRequestProperty("Accept", "application/json")
            }
            try {
                if (conn.responseCode !in 200..299) {
                    error("HTTP ${conn.responseCode}")
                }
                val body = conn.inputStream.bufferedReader().use { it.readText() }
                val root = JSONObject(body)
                val dataArr = root.getJSONArray("data")
                val arabicAyahs = dataArr.getJSONObject(0).getJSONArray("ayahs")
                val banglaAyahs = dataArr.getJSONObject(1).getJSONArray("ayahs")
                val transAyahs = if (dataArr.length() >= 3) dataArr.getJSONObject(2).getJSONArray("ayahs") else null

                val offlineMap = offlineEssentialSurahs[clamped]?.associateBy { it.numberInSurah }
                val list = ArrayList<QuranAyahItem>(arabicAyahs.length())
                for (i in 0 until arabicAyahs.length()) {
                    val arObj = arabicAyahs.getJSONObject(i)
                    val bnObj = banglaAyahs.getJSONObject(i)
                    val ayahNum = arObj.optInt("numberInSurah", i + 1)
                    val offlineMatch = offlineMap?.get(ayahNum)
                    val pron = offlineMatch?.pronunciationBnOrEn
                        ?: transAyahs?.optJSONObject(i)?.optString("text").orEmpty()
                    list.add(
                        QuranAyahItem(
                            numberInSurah = ayahNum,
                            arabicText = arObj.optString("text"),
                            pronunciationBnOrEn = pron,
                            banglaTranslation = bnObj.optString("text")
                        )
                    )
                }
                list
            } finally {
                conn.disconnect()
            }
        }

        remote.getOrNull()?.takeIf { it.isNotEmpty() }?.let { fetched ->
            surahCache[clamped] = fetched
            return@withContext Result.success(fetched)
        }

        offlineEssentialSurahs[clamped]?.let { fallback ->
            return@withContext Result.success(fallback)
        }

        Result.failure(
            remote.exceptionOrNull()
                ?: IllegalStateException("নেটওয়ার্ক ধীর হওয়ায় সূরাটি লোড হয়নি। মায়া-কে ভয়েস বা চ্যাটে জিজ্ঞেস করুন।")
        )
    }
}
