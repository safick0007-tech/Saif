package com.example.core.holocanvas

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * Fetches live YouTube search results and channel video feeds directly over HTTPS
 * WITHOUT requiring any Google login, OAuth token, or YouTube Data API key.
 *
 * Parses YouTube's embedded `ytInitialData` JSON cleanly (with regex safety fallback)
 * to return real video IDs, titles, channel names, durations, views, and HD thumbnails.
 */
object HoloYouTubeFeedFetcher {
    private const val TAG = "HoloYouTubeFetcher"

    private val client: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(8, TimeUnit.SECONDS)
            .readTimeout(10, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()
    }

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    suspend fun fetchVideos(
        query: String,
        maxItems: Int = 20
    ): List<HoloYouTubeVideoItem> = withContext(Dispatchers.IO) {
        val clean = query.trim().ifBlank { "bangla trending songs music video" }
        val encoded = runCatching { URLEncoder.encode(clean, "UTF-8") }
            .getOrDefault(clean.replace(" ", "+"))
        val url = "https://www.youtube.com/results?search_query=$encoded"
        fetchAndParseYouTubePage(url, maxItems)
    }

    suspend fun fetchChannelVideos(
        channelNameOrHandle: String,
        maxItems: Int = 20
    ): List<HoloYouTubeVideoItem> = withContext(Dispatchers.IO) {
        val clean = channelNameOrHandle.trim()
        if (clean.isBlank()) return@withContext fetchVideos("bangla official youtube channel", maxItems)

        // If user provided an explicit @handle, try the channel's /videos tab first
        val handleMatch = Regex("(?:youtube\\.com/)?(@[a-zA-Z0-9._-]{2,50})", RegexOption.IGNORE_CASE)
            .find(clean)?.groupValues?.getOrNull(1)
        if (!handleMatch.isNullOrBlank()) {
            val channelItems = fetchAndParseYouTubePage("https://www.youtube.com/$handleMatch/videos", maxItems)
            if (channelItems.isNotEmpty()) return@withContext channelItems
        }

        // Otherwise search for the channel's latest official uploads
        fetchVideos("$clean official videos", maxItems)
    }

    private suspend fun fetchAndParseYouTubePage(
        url: String,
        maxItems: Int
    ): List<HoloYouTubeVideoItem> = runCatching {
        withTimeout(9_000L) {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", DESKTOP_UA)
                .header("Accept-Language", "en-US,en;q=0.9,bn;q=0.8")
                .header("Cookie", "CONSENT=YES+cb.20230531-04-p0.en+FX+908; PREF=f4=4000000&hl=en")
                .get()
                .build()

            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return@use emptyList()
                val html = resp.body?.string().orEmpty()
                if (html.isBlank()) return@use emptyList()

                val parsedJson = extractYtInitialDataJson(html)
                val fromJson = if (parsedJson != null) {
                    collectVideoRenderersFromJson(parsedJson, maxItems)
                } else {
                    emptyList()
                }
                if (fromJson.isNotEmpty()) {
                    fromJson
                } else {
                    fallbackRegexExtract(html, maxItems)
                }
            }
        }
    }.onFailure { err ->
        Log.w(TAG, "YouTube feed fetch failed for $url: ${err.message}")
    }.getOrDefault(emptyList())

    private fun extractYtInitialDataJson(html: String): JSONObject? {
        val markers = listOf(
            "var ytInitialData = ",
            "window[\"ytInitialData\"] = ",
            "ytInitialData = "
        )
        for (marker in markers) {
            val startIdx = html.indexOf(marker)
            if (startIdx < 0) continue
            val jsonStart = html.indexOf('{', startIdx + marker.length)
            if (jsonStart < 0) continue

            // Balanced brace scanner (respects string literals & escapes)
            var depth = 0
            var inString = false
            var escaped = false
            var endIdx = -1
            val limit = (jsonStart + 2_500_000).coerceAtMost(html.length)
            for (i in jsonStart until limit) {
                val c = html[i]
                if (inString) {
                    if (escaped) {
                        escaped = false
                    } else if (c == '\\') {
                        escaped = true
                    } else if (c == '"') {
                        inString = false
                    }
                } else {
                    when (c) {
                        '"' -> inString = true
                        '{' -> depth++
                        '}' -> {
                            depth--
                            if (depth == 0) {
                                endIdx = i
                                break
                            }
                        }
                    }
                }
            }
            if (endIdx > jsonStart) {
                val raw = html.substring(jsonStart, endIdx + 1)
                val parsed = runCatching { JSONObject(raw) }.getOrNull()
                if (parsed != null) return parsed
            }
        }
        return null
    }

    private fun collectVideoRenderersFromJson(
        root: JSONObject,
        maxItems: Int
    ): List<HoloYouTubeVideoItem> {
        val results = mutableListOf<HoloYouTubeVideoItem>()
        val seenIds = HashSet<String>()

        fun walk(node: Any?) {
            if (results.size >= maxItems || node == null) return
            when (node) {
                is JSONObject -> {
                    val renderer = node.optJSONObject("videoRenderer")
                        ?: node.optJSONObject("compactVideoRenderer")
                        ?: node.optJSONObject("gridVideoRenderer")
                    if (renderer != null) {
                        parseVideoRenderer(renderer)?.let { item ->
                            if (seenIds.add(item.videoId)) {
                                results.add(item)
                            }
                        }
                        if (results.size >= maxItems) return
                    }

                    // Also support Shorts (reelItemRenderer / shortsLockupViewModel)
                    val reel = node.optJSONObject("reelItemRenderer")
                    if (reel != null) {
                        val vid = reel.optString("videoId", "").trim()
                        if (vid.length == 11 && seenIds.add(vid)) {
                            val title = extractText(reel.optJSONObject("headline")).ifBlank { "YouTube Short" }
                            val views = extractText(reel.optJSONObject("viewCountText"))
                            results.add(
                                HoloYouTubeVideoItem(
                                    videoId = vid,
                                    title = title,
                                    channelName = "YouTube Shorts",
                                    durationText = "SHORTS",
                                    viewsText = views
                                )
                            )
                        }
                        if (results.size >= maxItems) return
                    }

                    val keys = node.keys()
                    while (keys.hasNext() && results.size < maxItems) {
                        val k = keys.next()
                        if (k == "videoRenderer" || k == "compactVideoRenderer" || k == "gridVideoRenderer") {
                            continue
                        }
                        walk(node.opt(k))
                    }
                }

                is JSONArray -> {
                    for (i in 0 until node.length()) {
                        if (results.size >= maxItems) break
                        walk(node.opt(i))
                    }
                }
            }
        }

        walk(root)
        return results
    }

    private fun parseVideoRenderer(renderer: JSONObject): HoloYouTubeVideoItem? {
        val videoId = renderer.optString("videoId", "").trim()
        if (!videoId.matches(Regex("[a-zA-Z0-9_-]{11}"))) return null

        val title = extractText(renderer.optJSONObject("title")).trim()
        if (title.isBlank()) return null

        val channel = extractText(renderer.optJSONObject("ownerText"))
            .ifBlank { extractText(renderer.optJSONObject("longBylineText")) }
            .ifBlank { extractText(renderer.optJSONObject("shortBylineText")) }
            .trim()

        val duration = extractText(renderer.optJSONObject("lengthText")).trim()
        val views = extractText(renderer.optJSONObject("shortViewCountText"))
            .ifBlank { extractText(renderer.optJSONObject("viewCountText")) }
            .trim()

        return HoloYouTubeVideoItem(
            videoId = videoId,
            title = title,
            channelName = channel.ifBlank { "YouTube" },
            durationText = duration.ifBlank { "LIVE" },
            viewsText = views,
            thumbnailUrl = "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        )
    }

    private fun extractText(obj: JSONObject?): String {
        if (obj == null) return ""
        val simple = obj.optString("simpleText", "")
        if (simple.isNotBlank()) return simple
        val runs = obj.optJSONArray("runs") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until runs.length()) {
            val text = runs.optJSONObject(i)?.optString("text", "").orEmpty()
            if (text.isNotEmpty()) sb.append(text)
        }
        return sb.toString()
    }

    private fun fallbackRegexExtract(html: String, maxItems: Int): List<HoloYouTubeVideoItem> {
        val items = mutableListOf<HoloYouTubeVideoItem>()
        val seen = HashSet<String>()
        val regex = Regex("\"(?:videoRenderer|compactVideoRenderer)\":\\{\"videoId\":\"([a-zA-Z0-9_-]{11})\"")
        for (match in regex.findAll(html)) {
            if (items.size >= maxItems) break
            val vid = match.groupValues[1]
            if (!seen.add(vid)) continue
            val start = match.range.first
            val snippet = html.substring(start, (start + 1200).coerceAtMost(html.length))
            val rawTitle = Regex("\"title\":\\{\"runs\":\\[\\{\"text\":\"([^\"]{2,140})\"")
                .find(snippet)?.groupValues?.getOrNull(1)
                ?: Regex("\"title\":\\{\"simpleText\":\"([^\"]{2,140})\"")
                    .find(snippet)?.groupValues?.getOrNull(1)
                ?: "YouTube Video"
            val rawChannel = Regex("\"(?:ownerText|longBylineText)\":\\{\"runs\":\\[\\{\"text\":\"([^\"]{2,80})\"")
                .find(snippet)?.groupValues?.getOrNull(1)
                ?: "YouTube"
            items.add(
                HoloYouTubeVideoItem(
                    videoId = vid,
                    title = rawTitle.replace("\\u0026", "&").replace("\\\"", "\"").trim(),
                    channelName = rawChannel.replace("\\u0026", "&").trim()
                )
            )
        }
        return items
    }
}
