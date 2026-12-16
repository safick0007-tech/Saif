package com.example.core.news

import android.util.Log
import android.util.Xml
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import org.xmlpull.v1.XmlPullParser
import java.io.StringReader
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

private const val NEWS_TAG = "LiveNewsSportsRepo"

data class NewsArticleItem(
    val id: String,
    val title: String,
    val source: String,
    val publishedLabel: String,
    val link: String,
    val summary: String = ""
)

data class LiveSportMatchItem(
    val id: String,
    val sportLabelBn: String,
    val title: String,
    val scoreLine: String,
    val statusBadge: String,
    val isLive: Boolean,
    val link: String = ""
)

data class NewsSportsTabData(
    val tab: NewsSportsHubTab,
    val matches: List<LiveSportMatchItem> = emptyList(),
    val articles: List<NewsArticleItem> = emptyList(),
    val fetchedAtMs: Long = System.currentTimeMillis(),
    val errorMessage: String? = null
)

/**
 * 100% Real-Time Live News & Sports Repository (NO mock or fake data!).
 *
 * Uses live, public, zero-API-key feeds:
 * - National News (দেশ): Google News Bengali RSS (BD + IN/WB top headlines)
 * - International News (বিদেশ): Google News World Bengali RSS + BBC Bengali RSS fallback
 * - Live Cricket (লাইভ ক্রিকেট): ESPNcricinfo Live Scores XML + Google News Cricket Bengali RSS
 * - All Sports (সব খেলাধুলা): ESPN Public Live Scoreboard JSON API (Football/Soccer, NBA) + Google News Sports Bengali RSS
 */
object LiveNewsAndSportsRepository {

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(12, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private val cache = ConcurrentHashMap<NewsSportsHubTab, NewsSportsTabData>()
    private const val CACHE_TTL_MS = 90_000L

    suspend fun loadTabData(
        tab: NewsSportsHubTab,
        forceRefresh: Boolean = false
    ): NewsSportsTabData = withContext(Dispatchers.IO) {
        if (!forceRefresh) {
            val cached = cache[tab]
            if (cached != null &&
                cached.errorMessage == null &&
                System.currentTimeMillis() - cached.fetchedAtMs < CACHE_TTL_MS
            ) {
                return@withContext cached
            }
        }

        val result = when (tab) {
            NewsSportsHubTab.NATIONAL -> loadNationalNews()
            NewsSportsHubTab.INTERNATIONAL -> loadInternationalNews()
            NewsSportsHubTab.CRICKET -> loadLiveCricket()
            NewsSportsHubTab.ALL_SPORTS -> loadAllSports()
        }
        if (result.errorMessage == null && (result.articles.isNotEmpty() || result.matches.isNotEmpty())) {
            cache[tab] = result
        }
        result
    }

    private fun loadNationalNews(): NewsSportsTabData {
        val bd = fetchRssItems("https://news.google.com/rss?hl=bn&gl=BD&ceid=BD:bn", defaultSource = "দেশের খবর", limit = 12)
        val wb = fetchRssItems("https://news.google.com/rss?hl=bn&gl=IN&ceid=IN:bn", defaultSource = "ভারত ও বাংলা", limit = 8)
        val merged = mergeUniqueArticles(bd, wb, maxCount = 18)
        return if (merged.isNotEmpty()) {
            NewsSportsTabData(tab = NewsSportsHubTab.NATIONAL, articles = merged)
        } else {
            NewsSportsTabData(
                tab = NewsSportsHubTab.NATIONAL,
                errorMessage = "ইন্টারনেট সংযোগ দুর্বল বা অফলাইন। রিফ্রেশ ট্যাপ করে আবার চেষ্টা করো।"
            )
        }
    }

    private fun loadInternationalNews(): NewsSportsTabData {
        val worldBn = fetchRssItems(
            "https://news.google.com/rss/headlines/section/topic/WORLD?hl=bn&gl=BD&ceid=BD:bn",
            defaultSource = "আন্তর্জাতিক",
            limit = 14
        )
        val bbcBn = fetchRssItems(
            "https://feeds.bbci.co.uk/bengali/rss.xml",
            defaultSource = "BBC বাংলা",
            limit = 10
        )
        val merged = mergeUniqueArticles(worldBn, bbcBn, maxCount = 18)
        return if (merged.isNotEmpty()) {
            NewsSportsTabData(tab = NewsSportsHubTab.INTERNATIONAL, articles = merged)
        } else {
            NewsSportsTabData(
                tab = NewsSportsHubTab.INTERNATIONAL,
                errorMessage = "আন্তর্জাতিক খবর লোড করা যায়নি। ইন্টারনেট চেক করে রিফ্রেশ করো।"
            )
        }
    }

    private fun loadLiveCricket(): NewsSportsTabData {
        val liveMatches = fetchCricinfoLiveScores()
        val cricketNews = fetchRssItems(
            "https://news.google.com/rss/search?q=%E0%A6%95%E0%A7%8D%E0%A6%B0%E0%A6%BF%E0%A6%95%E0%A7%87%E0%A6%9F+OR+cricket+score+OR+IPL+OR+BPL&hl=bn&gl=BD&ceid=BD:bn",
            defaultSource = "ক্রিকেট আপডেট",
            limit = 12
        )
        return if (liveMatches.isNotEmpty() || cricketNews.isNotEmpty()) {
            NewsSportsTabData(
                tab = NewsSportsHubTab.CRICKET,
                matches = liveMatches,
                articles = cricketNews
            )
        } else {
            NewsSportsTabData(
                tab = NewsSportsHubTab.CRICKET,
                errorMessage = "লাইভ ক্রিকেট ডেটা লোড হয়নি। ইন্টারনেট চেক করে রিফ্রেশ ট্যাপ করো।"
            )
        }
    }

    private fun loadAllSports(): NewsSportsTabData {
        val footballMatches = fetchEspnScoreboard(
            url = "https://site.api.espn.com/apis/site/v2/sports/soccer/all/scoreboard",
            sportLabelBn = "ফুটবল",
            limit = 10
        )
        val basketballMatches = fetchEspnScoreboard(
            url = "https://site.api.espn.com/apis/site/v2/sports/basketball/nba/scoreboard",
            sportLabelBn = "বাস্কেটবল (NBA)",
            limit = 6
        )
        val sportsNews = fetchRssItems(
            "https://news.google.com/rss/headlines/section/topic/SPORTS?hl=bn&gl=BD&ceid=BD:bn",
            defaultSource = "খেলাধুলা",
            limit = 14
        )
        val allMatches = (footballMatches + basketballMatches).sortedByDescending { it.isLive }
        return if (allMatches.isNotEmpty() || sportsNews.isNotEmpty()) {
            NewsSportsTabData(
                tab = NewsSportsHubTab.ALL_SPORTS,
                matches = allMatches,
                articles = sportsNews
            )
        } else {
            NewsSportsTabData(
                tab = NewsSportsHubTab.ALL_SPORTS,
                errorMessage = "খেলাধুলার লাইভ আপডেট পাওয়া যায়নি। রিফ্রেশ করে আবার চেষ্টা করো।"
            )
        }
    }

    private fun fetchCricinfoLiveScores(): List<LiveSportMatchItem> {
        val xmlBody = fetchRawText("https://static.cricinfo.com/rss/livescores.xml") ?: return emptyList()
        val parsed = parseRssXml(xmlBody, defaultSource = "ESPNcricinfo", limit = 16)
        return parsed.mapIndexed { idx, item ->
            val raw = item.title.trim()
            val isLiveMatch = raw.contains("*") || raw.contains("/") ||
                raw.contains("live", ignoreCase = true) || raw.contains("trail", ignoreCase = true)
            LiveSportMatchItem(
                id = "cric_$idx",
                sportLabelBn = "ক্রিকেট",
                title = raw,
                scoreLine = item.summary.ifBlank { raw },
                statusBadge = if (isLiveMatch) "LIVE" else "MATCH",
                isLive = isLiveMatch,
                link = item.link
            )
        }.sortedByDescending { it.isLive }
    }

    private fun fetchEspnScoreboard(
        url: String,
        sportLabelBn: String,
        limit: Int
    ): List<LiveSportMatchItem> {
        val body = fetchRawText(url) ?: return emptyList()
        return runCatching {
            val root = JSONObject(body)
            val events = root.optJSONArray("events") ?: return@runCatching emptyList()
            val out = ArrayList<LiveSportMatchItem>(minOf(events.length(), limit))
            for (i in 0 until minOf(events.length(), limit)) {
                val ev = events.optJSONObject(i) ?: continue
                val name = ev.optString("shortName").ifBlank { ev.optString("name") }.trim()
                val comp = ev.optJSONArray("competitions")?.optJSONObject(0) ?: continue
                val competitors = comp.optJSONArray("competitors")
                val statusObj = comp.optJSONObject("status")
                val statusType = statusObj?.optJSONObject("type")
                val stateStr = statusType?.optString("state").orEmpty().lowercase(Locale.ROOT)
                val shortDetail = statusType?.optString("shortDetail").orEmpty().ifBlank {
                    statusType?.optString("description").orEmpty()
                }
                val isLive = stateStr == "in"
                val scoreLine = if (competitors != null && competitors.length() >= 2) {
                    val t1 = competitors.optJSONObject(0)
                    val t2 = competitors.optJSONObject(1)
                    val n1 = t1?.optJSONObject("team")?.optString("shortDisplayName").orEmpty()
                        .ifBlank { t1?.optJSONObject("team")?.optString("displayName").orEmpty() }
                    val s1 = t1?.optString("score").orEmpty()
                    val n2 = t2?.optJSONObject("team")?.optString("shortDisplayName").orEmpty()
                        .ifBlank { t2?.optJSONObject("team")?.optString("displayName").orEmpty() }
                    val s2 = t2?.optString("score").orEmpty()
                    if (s1.isNotBlank() || s2.isNotBlank()) {
                        "$n1 $s1  —  $s2 $n2"
                    } else {
                        "$n1 vs $n2"
                    }
                } else {
                    name
                }
                if (name.isNotBlank() || scoreLine.isNotBlank()) {
                    out.add(
                        LiveSportMatchItem(
                            id = "espn_${sportLabelBn}_$i",
                            sportLabelBn = sportLabelBn,
                            title = name.ifBlank { scoreLine },
                            scoreLine = scoreLine,
                            statusBadge = when {
                                isLive -> "LIVE • $shortDetail"
                                shortDetail.isNotBlank() -> shortDetail
                                else -> "UPCOMING"
                            },
                            isLive = isLive
                        )
                    )
                }
            }
            out
        }.getOrElse {
            Log.w(NEWS_TAG, "ESPN scoreboard parse skipped for $sportLabelBn: ${it.message}")
            emptyList()
        }
    }

    private fun fetchRssItems(
        url: String,
        defaultSource: String,
        limit: Int
    ): List<NewsArticleItem> {
        val xmlBody = fetchRawText(url) ?: return emptyList()
        return parseRssXml(xmlBody, defaultSource, limit)
    }

    private fun fetchRawText(url: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", "Mozilla/5.0 (Linux; Android 14) MarkLVII/2.0")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                resp.body?.string()
            }
        }.onFailure {
            Log.w(NEWS_TAG, "Fetch failed for $url: ${it.message}")
        }.getOrNull()
    }

    private fun parseRssXml(
        xml: String,
        defaultSource: String,
        limit: Int
    ): List<NewsArticleItem> {
        val results = ArrayList<NewsArticleItem>(limit)
        runCatching {
            val parser = Xml.newPullParser()
            parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false)
            parser.setInput(StringReader(xml))

            var eventType = parser.eventType
            var insideItem = false
            var title = ""
            var link = ""
            var pubDate = ""
            var source = ""
            var description = ""
            var idx = 0

            while (eventType != XmlPullParser.END_DOCUMENT && results.size < limit) {
                when (eventType) {
                    XmlPullParser.START_TAG -> {
                        when (parser.name.lowercase(Locale.ROOT)) {
                            "item" -> {
                                insideItem = true
                                title = ""
                                link = ""
                                pubDate = ""
                                source = ""
                                description = ""
                            }
                            "title" -> if (insideItem) title = parser.nextText().trim()
                            "link" -> if (insideItem) link = parser.nextText().trim()
                            "pubdate" -> if (insideItem) pubDate = parser.nextText().trim()
                            "source" -> if (insideItem) source = parser.nextText().trim()
                            "description" -> if (insideItem) description = parser.nextText().trim()
                        }
                    }
                    XmlPullParser.END_TAG -> {
                        if (parser.name.equals("item", ignoreCase = true) && insideItem) {
                            insideItem = false
                            if (title.isNotBlank()) {
                                // Google News titles often end with " - Source Name"
                                var cleanTitle = decodeHtmlEntities(title)
                                var resolvedSource = decodeHtmlEntities(source)
                                val dashIdx = cleanTitle.lastIndexOf(" - ")
                                if (dashIdx > 12 && resolvedSource.isBlank()) {
                                    resolvedSource = cleanTitle.substring(dashIdx + 3).trim()
                                    cleanTitle = cleanTitle.substring(0, dashIdx).trim()
                                } else if (dashIdx > 12 && resolvedSource.isNotBlank() &&
                                    cleanTitle.endsWith(" - $resolvedSource")
                                ) {
                                    cleanTitle = cleanTitle.substring(0, dashIdx).trim()
                                }
                                val cleanDesc = stripHtml(decodeHtmlEntities(description)).take(200)
                                results.add(
                                    NewsArticleItem(
                                        id = "rss_${defaultSource.hashCode()}_${idx++}",
                                        title = cleanTitle,
                                        source = resolvedSource.ifBlank { defaultSource },
                                        publishedLabel = formatPubDate(pubDate),
                                        link = link,
                                        summary = if (cleanDesc == cleanTitle) "" else cleanDesc
                                    )
                                )
                            }
                        }
                    }
                }
                eventType = parser.next()
            }
        }
        return results
    }

    private fun mergeUniqueArticles(
        primary: List<NewsArticleItem>,
        secondary: List<NewsArticleItem>,
        maxCount: Int
    ): List<NewsArticleItem> {
        val seen = HashSet<String>()
        val merged = ArrayList<NewsArticleItem>(maxCount)
        for (item in primary + secondary) {
            val key = item.title.lowercase(Locale.ROOT).take(48)
            if (seen.add(key)) {
                merged.add(item)
                if (merged.size >= maxCount) break
            }
        }
        return merged
    }

    private fun formatPubDate(raw: String): String {
        if (raw.isBlank()) return "সর্বশেষ"
        val formats = listOf(
            "EEE, dd MMM yyyy HH:mm:ss zzz",
            "EEE, dd MMM yyyy HH:mm:ss Z"
        )
        for (fmt in formats) {
            val parsed = runCatching {
                SimpleDateFormat(fmt, Locale.ENGLISH).parse(raw)
            }.getOrNull()
            if (parsed != null) {
                val diffMin = ((System.currentTimeMillis() - parsed.time) / 60_000L).coerceAtLeast(0L)
                return when {
                    diffMin < 2L -> "এইমাত্র"
                    diffMin < 60L -> "$diffMin মি. আগে"
                    diffMin < 1440L -> "${diffMin / 60L} ঘণ্টা আগে"
                    else -> "${diffMin / 1440L} দিন আগে"
                }
            }
        }
        return raw.take(16)
    }

    private fun stripHtml(input: String): String {
        return input.replace(Regex("<[^>]*>"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    private fun decodeHtmlEntities(input: String): String {
        return input
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&apos;", "'")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("&nbsp;", " ")
            .trim()
    }
}
