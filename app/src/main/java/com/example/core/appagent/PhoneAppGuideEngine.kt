package com.example.core.appagent

import android.util.Log
import com.example.core.accessibility.AccessibilitySafetyShield
import com.example.core.ai.DirectGeminiRestClient
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.ai.GroqChatClient
import com.example.core.InstalledAppItem
import com.example.data.AssistantSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.TimeUnit

private const val GUIDE_TAG = "PhoneAppGuideEngine"

data class AppGuideEntry(
    val label: String,
    val packageName: String,
    val category: String,
    val purposeBn: String,
    val quickTasksBn: List<String> = emptyList(),
    val isSystemApp: Boolean = false,
    val isSafetyShieldProtected: Boolean = false
)

data class PhoneAppGuideUiState(
    val isLoading: Boolean = false,
    val entries: List<AppGuideEntry> = emptyList(),
    val summarySpokenBn: String = "",
    val selectedEntry: AppGuideEntry? = null,
    val errorMessage: String? = null
)

/**
 * Scans all launchable apps on the user's Android device and explains what each app does
 * in clear Bengali (with instant built-in catalog + Groq/Gemini AI enrichment for unfamiliar apps).
 * Strictly flags banking/UPI/payment apps as protected by Safety Shield.
 */
class PhoneAppGuideEngine {

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(25, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .writeTimeout(25, TimeUnit.SECONDS)
            .build()
    }

    private val groqClient by lazy { GroqChatClient(httpClient) }
    private val geminiRestClient by lazy { DirectGeminiRestClient(httpClient) }

    private data class KnownAppInfo(
        val category: String,
        val purposeBn: String,
        val quickTasksBn: List<String>
    )

    suspend fun analyzeInstalledApps(
        apps: List<InstalledAppItem>,
        settings: AssistantSettings,
        explicitGeminiKey: String = ""
    ): List<AppGuideEntry> = withContext(Dispatchers.IO) {
        if (apps.isEmpty()) return@withContext emptyList()

        val knownEntries = mutableListOf<AppGuideEntry>()
        val unknownApps = mutableListOf<InstalledAppItem>()

        for (app in apps) {
            val shield = AccessibilitySafetyShield.evaluatePackage(app.packageName)
            val known = lookupKnownApp(app.packageName, app.label)
            if (known != null) {
                knownEntries.add(
                    AppGuideEntry(
                        label = app.label,
                        packageName = app.packageName,
                        category = known.category,
                        purposeBn = if (shield.isBlocked) {
                            "${known.purposeBn} (নিরাপত্তার জন্য সেফটি শিল্ডে সুরক্ষিত)"
                        } else {
                            known.purposeBn
                        },
                        quickTasksBn = if (shield.isBlocked) emptyList() else known.quickTasksBn,
                        isSystemApp = app.isSystemApp,
                        isSafetyShieldProtected = shield.isBlocked
                    )
                )
            } else if (shield.isBlocked) {
                knownEntries.add(
                    AppGuideEntry(
                        label = app.label,
                        packageName = app.packageName,
                        category = "ব্যাংকিং / পেমেন্ট",
                        purposeBn = "এটি একটি আর্থিক বা পেমেন্ট সংক্রান্ত অ্যাপ। নিরাপত্তার জন্য জার্ভিস এর ভেতরে অটোমেশন বন্ধ রাখে।",
                        quickTasksBn = emptyList(),
                        isSystemApp = app.isSystemApp,
                        isSafetyShieldProtected = true
                    )
                )
            } else {
                unknownApps.add(app)
            }
        }

        val enrichedUnknowns = if (unknownApps.isNotEmpty()) {
            enrichUnknownAppsWithAi(unknownApps.take(25), settings, explicitGeminiKey)
        } else {
            emptyList()
        }

        val enrichedMap = enrichedUnknowns.associateBy { it.packageName }
        val finalUnknownEntries = unknownApps.map { app ->
            enrichedMap[app.packageName] ?: AppGuideEntry(
                label = app.label,
                packageName = app.packageName,
                category = if (app.isSystemApp) "সিস্টেম অ্যাপ" else "ইউটিলিটি অ্যাপ",
                purposeBn = "${app.label} আপনার ফোনে ইনস্টল করা একটি অ্যাপ। জার্ভিস এটি খুলে ভেতরের স্ক্রিন পড়ে কাজ করতে পারে।",
                quickTasksBn = listOf("${app.label} খুলে সার্চ করো"),
                isSystemApp = app.isSystemApp,
                isSafetyShieldProtected = false
            )
        }

        (knownEntries + finalUnknownEntries)
            .distinctBy { it.packageName }
            .sortedWith(compareBy<AppGuideEntry> { it.isSystemApp }.thenBy { it.label.lowercase(Locale.ROOT) })
    }

    suspend fun explainSingleApp(
        app: InstalledAppItem,
        settings: AssistantSettings,
        explicitGeminiKey: String = ""
    ): AppGuideEntry = withContext(Dispatchers.IO) {
        val shield = AccessibilitySafetyShield.evaluatePackage(app.packageName)
        val known = lookupKnownApp(app.packageName, app.label)
        if (known != null) {
            return@withContext AppGuideEntry(
                label = app.label,
                packageName = app.packageName,
                category = known.category,
                purposeBn = if (shield.isBlocked) {
                    "${known.purposeBn} (নিরাপত্তার জন্য সেফটি শিল্ডে সুরক্ষিত)"
                } else {
                    known.purposeBn
                },
                quickTasksBn = if (shield.isBlocked) emptyList() else known.quickTasksBn,
                isSystemApp = app.isSystemApp,
                isSafetyShieldProtected = shield.isBlocked
            )
        }
        val aiList = enrichUnknownAppsWithAi(listOf(app), settings, explicitGeminiKey)
        aiList.firstOrNull() ?: AppGuideEntry(
            label = app.label,
            packageName = app.packageName,
            category = if (app.isSystemApp) "সিস্টেম অ্যাপ" else "অ্যান্ড্রয়েড অ্যাপ",
            purposeBn = "${app.label} আপনার ফোনে ইনস্টল করা একটি অ্যাপ।",
            quickTasksBn = if (shield.isBlocked) emptyList() else listOf("${app.label} খুলে দেখাও"),
            isSystemApp = app.isSystemApp,
            isSafetyShieldProtected = shield.isBlocked
        )
    }

    private suspend fun enrichUnknownAppsWithAi(
        apps: List<InstalledAppItem>,
        settings: AssistantSettings,
        explicitGeminiKey: String
    ): List<AppGuideEntry> {
        val listPrompt = apps.joinToString("\n") { "- ${it.label} (${it.packageName})" }
        val systemPrompt = """
            You are Mark-LVII (JARVIS) Android App Guide.
            For each Android app below, return a JSON object with an "apps" array:
            {
              "apps": [
                {
                  "packageName": "exact.package.name",
                  "category": "Short Bengali category (e.g. সোশ্যাল, ভিডিও, এডিটিং, শপিং, টুলস, গেম, পড়াশোনা)",
                  "purpose_bn": "Clear 1-sentence Bengali explanation of what this app is used for",
                  "task_bn": "One short Bengali example task JARVIS can do inside this app (e.g. সার্চ করে দেখাও)"
                }
              ]
            }
            Return ONLY valid JSON without markdown fences.
        """.trimIndent()

        var rawJson: String? = null
        val groqKeys = settings.groqApiKeys.trim()
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            rawJson = runCatching {
                withTimeout(9_000L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        userPrompt = "Apps:\n$listPrompt",
                        temperature = 0.2f
                    )
                }
            }.getOrNull()
        }

        val geminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(
            explicitGeminiKey.ifBlank { settings.geminiApiKey.trim() }
        )
        if (rawJson.isNullOrBlank() && geminiKey.isNotBlank()) {
            rawJson = runCatching {
                withTimeout(12_000L) {
                    geminiRestClient.generateContent(
                        apiKey = geminiKey,
                        model = "gemini-2.5-flash",
                        prompt = "$systemPrompt\n\nApps:\n$listPrompt",
                        responseMimeType = "application/json",
                        temperature = 0.2f,
                        skipDebounce = true,
                        fastChatMode = true
                    ).text
                }
            }.getOrNull()
        }

        if (rawJson.isNullOrBlank()) return emptyList()
        return parseAiAppGuideJson(rawJson, apps)
    }

    private fun parseAiAppGuideJson(
        raw: String,
        sourceApps: List<InstalledAppItem>
    ): List<AppGuideEntry> {
        return try {
            val cleaned = raw.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return emptyList()
            val arr: JSONArray = JSONObject(cleaned.substring(start, end + 1)).optJSONArray("apps")
                ?: return emptyList()
            val byPkg = sourceApps.associateBy { it.packageName }
            val result = mutableListOf<AppGuideEntry>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val pkg = obj.optString("packageName", "").trim()
                val src = byPkg[pkg] ?: continue
                val cat = obj.optString("category", "").trim().ifBlank { "অ্যাপ" }
                val purpose = obj.optString("purpose_bn", "").trim()
                val task = obj.optString("task_bn", "").trim()
                if (purpose.isNotBlank()) {
                    val shield = AccessibilitySafetyShield.evaluatePackage(src.packageName)
                    result.add(
                        AppGuideEntry(
                            label = src.label,
                            packageName = src.packageName,
                            category = cat,
                            purposeBn = purpose,
                            quickTasksBn = if (!shield.isBlocked && task.isNotBlank()) listOf(task) else emptyList(),
                            isSystemApp = src.isSystemApp,
                            isSafetyShieldProtected = shield.isBlocked
                        )
                    )
                }
            }
            result
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(GUIDE_TAG, "Failed to parse AI app guide JSON: ${t.message}")
            emptyList()
        }
    }

    private fun lookupKnownApp(packageName: String, label: String): KnownAppInfo? {
        val pkg = packageName.lowercase(Locale.ROOT)
        val name = label.lowercase(Locale.ROOT)
        return when {
            pkg.contains("whatsapp") || name.contains("whatsapp") -> KnownAppInfo(
                category = "মেসেজিং",
                purposeBn = "মেসেজ পাঠানো, ভয়েস ও ভিডিও কল এবং ছবি-ডকুমেন্ট শেয়ার করার জন্য ব্যবহৃত হয়।",
                quickTasksBn = listOf("হোয়াটসঅ্যাপে চ্যাট সার্চ করো", "হোয়াটসঅ্যাপ খুলে নতুন মেসেজ দেখো")
            )
            pkg == "com.google.android.youtube" || name == "youtube" -> KnownAppInfo(
                category = "ভিডিও ও গান",
                purposeBn = "ভিডিও, গান, টিউটোরিয়াল, খবর এবং লাইভ স্ট্রিমিং দেখার জন্য ব্যবহৃত হয়।",
                quickTasksBn = listOf("ইউটিউব খুলে বাংলা গান সার্চ করো", "ইউটিউবে নতুন খবর সার্চ করো")
            )
            pkg.contains("youtube.music") || pkg.contains("spotify") || pkg.contains("jiosaavn") || pkg.contains("gaana") || pkg.contains("wynk") -> KnownAppInfo(
                category = "মিউজিক",
                purposeBn = "অনলাইনে গান, অ্যালবাম ও প্লেলিস্ট শোনার মিউজিক স্ট্রিমিং অ্যাপ।",
                quickTasksBn = listOf("$label খুলে পুরনো বাংলা গান সার্চ করো")
            )
            pkg.contains("facebook.katana") || pkg.contains("facebook.lite") || name == "facebook" -> KnownAppInfo(
                category = "সোশ্যাল মিডিয়া",
                purposeBn = "বন্ধুদের সাথে যোগাযোগ, পোস্ট, রিলস ও ভিডিও দেখার সোশ্যাল নেটওয়ার্ক অ্যাপ।",
                quickTasksBn = listOf("ফেসবুক খুলে সার্চ করো", "ফেসবুক ফিড স্ক্রল করো")
            )
            pkg.contains("facebook.orca") || name.contains("messenger") -> KnownAppInfo(
                category = "মেসেজিং",
                purposeBn = "ফেসবুক বন্ধুদের সাথে চ্যাট এবং অডিও-ভিডিও কল করার অ্যাপ।",
                quickTasksBn = listOf("মেসেঞ্জার খুলে মেসেজ দেখো")
            )
            pkg.contains("instagram") || name.contains("instagram") -> KnownAppInfo(
                category = "সোশ্যাল ও রিলস",
                purposeBn = "ছবি, স্টোরি ও শর্ট ভিডিও রিলস দেখা ও শেয়ার করার অ্যাপ।",
                quickTasksBn = listOf("ইনস্টাগ্রাম খুলে রিলস দেখো")
            )
            pkg.contains("telegram") || name.contains("telegram") -> KnownAppInfo(
                category = "মেসেজিং",
                purposeBn = "দ্রুত মেসেজিং, বড় ফাইল শেয়ারিং এবং চ্যানেল-গ্রুপ চালানোর ক্লাউড অ্যাপ।",
                quickTasksBn = listOf("টেলিগ্রাম খুলে চ্যানেল সার্চ করো")
            )
            pkg.contains("android.chrome") || pkg.contains("browser") || pkg.contains("firefox") || pkg.contains("opera") || pkg.contains("brave") -> KnownAppInfo(
                category = "ওয়েব ব্রাউজার",
                purposeBn = "ইন্টারনেটে যেকোনো তথ্য সার্চ করা ও ওয়েবসাইট ব্রাউজ করার জন্য ব্যবহৃত হয়।",
                quickTasksBn = listOf("$label খুলে আজকের সোনার দাম সার্চ করো", "$label খুলে আজকের খবর সার্চ করো")
            )
            pkg.contains("google.android.gm") || name == "gmail" -> KnownAppInfo(
                category = "ইমেইল",
                purposeBn = "অফিশিয়াল ও ব্যক্তিগত ইমেইল পাঠানো, পড়া এবং ম্যানেজ করার গুগল অ্যাপ।",
                quickTasksBn = listOf("জিমেইল খুলে নতুন ইমেইল দেখো")
            )
            pkg.contains("apps.maps") || name == "maps" -> KnownAppInfo(
                category = "নেভিগেশন ও ম্যাপ",
                purposeBn = "রাস্তার দিকনির্দেশনা, লাইভ ট্র্যাফিক এবং কাছাকাছি দোকান বা লোকেশন খোঁজার অ্যাপ।",
                quickTasksBn = listOf("ম্যাপ খুলে কাছাকাছি হাসপাতাল সার্চ করো")
            )
            pkg.contains("apps.photos") || name == "photos" || name == "gallery" || pkg.contains("gallery") -> KnownAppInfo(
                category = "ছবি ও গ্যালারি",
                purposeBn = "ফোনে তোলা ছবি ও ভিডিও দেখা, সাজানো এবং ব্যাকআপ রাখার অ্যাপ।",
                quickTasksBn = listOf("$label খুলে সাম্প্রতিক ছবি দেখাও")
            )
            pkg.contains("android.vending") || name.contains("play store") -> KnownAppInfo(
                category = "অ্যাপ স্টোর",
                purposeBn = "অ্যান্ড্রয়েড ফোনে নতুন অ্যাপ ও গেম ডাউনলোড এবং আপডেট করার অফিশিয়াল স্টোর।",
                quickTasksBn = listOf("প্লে স্টোর খুলে অ্যাপ সার্চ করো")
            )
            pkg.contains("android.settings") || name == "settings" -> KnownAppInfo(
                category = "ফোন সেটিংস",
                purposeBn = "ওয়াইফাই, ব্লুটুথ, ডিসপ্লে, ব্যাটারি, অ্যাপ ও ফোনের সব সিস্টেম সেটিংস নিয়ন্ত্রণের অ্যাপ।",
                quickTasksBn = listOf("সেটিংস খুলে ব্যাটারি অপশন দেখাও", "সেটিংস খুলে ডিসপ্লে তে যাও")
            )
            pkg.contains("camera") || name == "camera" -> KnownAppInfo(
                category = "ক্যামেরা",
                purposeBn = "ছবি তোলা ও ভিডিও রেকর্ড করার জন্য ফোনের ক্যামেরা অ্যাপ।",
                quickTasksBn = listOf("ক্যামেরা খুলে দেখাও")
            )
            pkg.contains("calculator") || name.contains("calculator") -> KnownAppInfo(
                category = "টুলস",
                purposeBn = "দ্রুত যোগ, বিয়োগ, গুণ, ভাগ ও বৈজ্ঞানিক হিসাব করার ক্যালকুলেটর অ্যাপ।",
                quickTasksBn = listOf("ক্যালকুলেটর খুলে দেখাও")
            )
            pkg.contains("deskclock") || pkg.contains("clock") || name == "clock" -> KnownAppInfo(
                category = "সময় ও অ্যালার্ম",
                purposeBn = "অ্যালার্ম সেট করা, টাইমার, স্টপওয়াচ এবং বিশ্ব ঘড়ি দেখার অ্যাপ।",
                quickTasksBn = listOf("ঘড়ি খুলে অ্যালার্ম দেখাও")
            )
            pkg.contains("calendar") || name.contains("calendar") -> KnownAppInfo(
                category = "ক্যালেন্ডার",
                purposeBn = "তারিখ, ছুটি, মিটিং এবং রিমাইন্ডার শিডিউল দেখার অ্যাপ।",
                quickTasksBn = listOf("ক্যালেন্ডার খুলে আজকের ইভেন্ট দেখো")
            )
            pkg.contains("contacts") || name == "contacts" -> KnownAppInfo(
                category = "কন্টাক্টস",
                purposeBn = "ফোন নম্বর, নাম ও ঠিকানা সেভ ও খোঁজার অ্যাপ।",
                quickTasksBn = listOf("কন্টাক্টস খুলে নম্বর সার্চ করো")
            )
            pkg.contains("dialer") || pkg.contains("telecom") || name == "phone" -> KnownAppInfo(
                category = "ফোন কল",
                purposeBn = "ফোন কল করা এবং কল হিস্ট্রি দেখার অ্যাপ।",
                quickTasksBn = listOf("ফোন অ্যাপ খুলে সাম্প্রতিক কল দেখো")
            )
            pkg.contains("messaging") || pkg.contains("mms") || name == "messages" -> KnownAppInfo(
                category = "এসএমএস",
                purposeBn = "টেক্সট মেসেজ (SMS) পাঠানো ও পড়ার অ্যাপ।",
                quickTasksBn = listOf("মেসেজ অ্যাপ খুলে নতুন এসএমএস দেখো")
            )
            pkg.contains("flipkart") || pkg.contains("amazon") || pkg.contains("meesho") || pkg.contains("myntra") || pkg.contains("daraz") -> KnownAppInfo(
                category = "অনলাইন শপিং",
                purposeBn = "অনলাইনে জামাকাপড়, মোবাইল, গ্যাজেট ও নিত্যপ্রয়োজনীয় জিনিস খোঁজা ও কেনার অ্যাপ।",
                quickTasksBn = listOf("$label খুলে হেডফোন সার্চ করো")
            )
            pkg.contains("zomato") || pkg.contains("swiggy") || pkg.contains("foodpanda") -> KnownAppInfo(
                category = "ফুড ডেলিভারি",
                purposeBn = "আশেপাশের রেস্তোরাঁ থেকে অনলাইনে খাবার খোঁজা ও অর্ডার করার অ্যাপ।",
                quickTasksBn = listOf("$label খুলে বিরিয়ানি সার্চ করো")
            )
            pkg.contains("canva") || pkg.contains("capcut") || pkg.contains("inshot") || pkg.contains("picsart") || pkg.contains("lightroom") || pkg.contains("snapseed") -> KnownAppInfo(
                category = "ছবি ও ভিডিও এডিটিং",
                purposeBn = "ছবি, পোস্টার, থাম্বনেইল বা ভিডিও এডিট ও ডিজাইন করার ক্রিয়েটিভ অ্যাপ।",
                quickTasksBn = listOf("$label খুলে টেমপ্লেট সার্চ করো")
            )
            pkg.contains("truecaller") -> KnownAppInfo(
                category = "কলার আইডি",
                purposeBn = "অপরিচিত ফোন নম্বরের নাম শনাক্ত করা এবং স্প্যাম কল ব্লক করার অ্যাপ।",
                quickTasksBn = listOf("ট্রুকলার খুলে সাম্প্রতিক কল দেখো")
            )
            pkg.contains("drive") || pkg.contains("docs") || pkg.contains("sheets") || pkg.contains("keep") || pkg.contains("notes") -> KnownAppInfo(
                category = "প্রোডাক্টিভিটি ও নোট",
                purposeBn = "ফাইল, ডকুমেন্ট, হিসাব ও গুরুত্বপূর্ণ নোট তৈরি এবং সংরক্ষণের অ্যাপ।",
                quickTasksBn = listOf("$label খুলে ফাইল সার্চ করো")
            )
            pkg.contains("file") || pkg.contains("documentsui") || name.contains("files") -> KnownAppInfo(
                category = "ফাইল ম্যানেজার",
                purposeBn = "ফোনের ডাউনলোড, ডকুমেন্ট, অডিও-ভিডিও ও স্টোরেজ ফাইল দেখার অ্যাপ।",
                quickTasksBn = listOf("ফাইল ম্যানেজার খুলে ডাউনলোড দেখাও")
            )
            pkg.contains("netflix") || pkg.contains("hotstar") || pkg.contains("primevideo") || pkg.contains("jiocinema") || pkg.contains("mxtech") -> KnownAppInfo(
                category = "সিনেমা ও বিনোদন",
                purposeBn = "সিনেমা, ওয়েব সিরিজ, নাটক ও ভিডিও দেখার বিনোদন অ্যাপ।",
                quickTasksBn = listOf("$label খুলে সিনেমা সার্চ করো")
            )
            pkg.contains("uber") || pkg.contains("ola") || pkg.contains("rapido") || pkg.contains("pathao") -> KnownAppInfo(
                category = "রাইড ও যাতায়াত",
                purposeBn = "গাড়ি, বাইক বা ক্যাব বুক করে যাতায়াত করার অ্যাপ।",
                quickTasksBn = listOf("$label খুলে দেখাও")
            )
            pkg.contains("zoom") || pkg.contains("meetings") || pkg.contains("teams") -> KnownAppInfo(
                category = "ভিডিও মিটিং",
                purposeBn = "অনলাইন ক্লাস ও অফিসের ভিডিও মিটিং করার অ্যাপ।",
                quickTasksBn = listOf("$label খুলে দেখাও")
            )
            else -> null
        }
    }
}
