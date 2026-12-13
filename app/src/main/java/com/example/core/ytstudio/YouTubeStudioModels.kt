package com.example.core.ytstudio

import android.content.Context
import android.graphics.Bitmap
import org.json.JSONArray
import org.json.JSONObject

enum class StudioSubTab(val labelBn: String, val labelEn: String) {
    INBOX("ইনবক্স", "Viral Inbox"),
    AI_PROMPT("AI প্রম্পট", "A-to-Z Prompt"),
    VIDEO_CRITIC("ভিডিও রিভিউ", "Video Critic"),
    SCHEDULER("সিডিউল", "Schedule"),
    CHANNEL_KIT("চ্যানেল কিট", "Channel Kit")
}

enum class StudioVideoFormat(val labelBn: String, val queryHint: String) {
    SHORTS("Shorts (৯:১৬)", "shorts"),
    LONG("Long Video (১৬:৯)", "full video"),
    BOTH("Shorts + Long", "trending")
}

enum class ViralMessageType(val badgeBn: String) {
    VIRAL_ALERT("🔥 ভাইরাল অ্যালার্ট"),
    BLUEPRINT("🎬 AI প্রম্পট ও SEO"),
    VIDEO_REVIEW("🎥 ভিডিও রিভিউ"),
    CHANNEL_KIT("🚀 চ্যানেল কিট"),
    SCHEDULE("⏰ সিডিউল আপডেট")
}

data class YouTubeChannelProfile(
    val channelName: String = "",
    val niche: String = "বাংলা AI গল্প ও ফ্যাক্টস",
    val format: StudioVideoFormat = StudioVideoFormat.BOTH,
    val autoRadarEnabled: Boolean = true,
    val scanIntervalHours: Int = 4,
    val lastScanMillis: Long = 0L,
    val pendingOfflineSync: Boolean = false
)

data class ViralVideoTrendItem(
    val videoId: String,
    val title: String,
    val channelName: String,
    val viewsText: String,
    val durationText: String,
    val thumbnailUrl: String
)

data class PeakPublishSlot(
    val id: String,
    val labelBn: String,
    val reasonBn: String,
    val triggerAtMillis: Long,
    val isRecommended: Boolean = false
)

data class ViralBlueprintPayload(
    val topicTitle: String,
    val format: StudioVideoFormat,
    val whyViralBn: String,
    val hook3SecBn: String,
    val fullScriptBn: String,
    val aiVideoPrompts: List<String>,
    val thumbnailPrompt: String,
    val titles: List<String>,
    val seoDescription: String,
    val tags: List<String>,
    val hashtags: List<String>,
    val bestTimeLabelBn: String,
    val voiceSummaryBn: String
) {
    fun toJson(): String = JSONObject().apply {
        put("topicTitle", topicTitle)
        put("format", format.name)
        put("whyViralBn", whyViralBn)
        put("hook3SecBn", hook3SecBn)
        put("fullScriptBn", fullScriptBn)
        put("aiVideoPrompts", JSONArray(aiVideoPrompts))
        put("thumbnailPrompt", thumbnailPrompt)
        put("titles", JSONArray(titles))
        put("seoDescription", seoDescription)
        put("tags", JSONArray(tags))
        put("hashtags", JSONArray(hashtags))
        put("bestTimeLabelBn", bestTimeLabelBn)
        put("voiceSummaryBn", voiceSummaryBn)
    }.toString()

    companion object {
        fun fromJson(raw: String): ViralBlueprintPayload? {
            if (raw.isBlank()) return null
            return runCatching {
                val obj = JSONObject(raw)
                ViralBlueprintPayload(
                    topicTitle = obj.optString("topicTitle", ""),
                    format = runCatching {
                        StudioVideoFormat.valueOf(obj.optString("format", StudioVideoFormat.BOTH.name))
                    }.getOrDefault(StudioVideoFormat.BOTH),
                    whyViralBn = obj.optString("whyViralBn", ""),
                    hook3SecBn = obj.optString("hook3SecBn", ""),
                    fullScriptBn = obj.optString("fullScriptBn", ""),
                    aiVideoPrompts = obj.optJSONArray("aiVideoPrompts").toStringList(),
                    thumbnailPrompt = obj.optString("thumbnailPrompt", ""),
                    titles = obj.optJSONArray("titles").toStringList(),
                    seoDescription = obj.optString("seoDescription", ""),
                    tags = obj.optJSONArray("tags").toStringList(),
                    hashtags = obj.optJSONArray("hashtags").toStringList(),
                    bestTimeLabelBn = obj.optString("bestTimeLabelBn", ""),
                    voiceSummaryBn = obj.optString("voiceSummaryBn", "")
                )
            }.getOrNull()
        }
    }
}

data class VideoCriticReport(
    val videoName: String,
    val videoUriString: String,
    val durationSec: Int,
    val isVerticalShorts: Boolean,
    val overallScore: Int,
    val hookScore: Int,
    val visualScore: Int,
    val pacingScore: Int,
    val viralPotentialLabelBn: String,
    val whatIsGood: List<String>,
    val mistakesWithTimestamps: List<String>,
    val improvementSteps: List<String>,
    val suggestedTitles: List<String>,
    val seoDescription: String,
    val tags: List<String>,
    val voiceSummaryBn: String,
    val sampledFrames: List<Bitmap> = emptyList()
) {
    fun toJson(): String = JSONObject().apply {
        put("videoName", videoName)
        put("videoUriString", videoUriString)
        put("durationSec", durationSec)
        put("isVerticalShorts", isVerticalShorts)
        put("overallScore", overallScore)
        put("hookScore", hookScore)
        put("visualScore", visualScore)
        put("pacingScore", pacingScore)
        put("viralPotentialLabelBn", viralPotentialLabelBn)
        put("whatIsGood", JSONArray(whatIsGood))
        put("mistakesWithTimestamps", JSONArray(mistakesWithTimestamps))
        put("improvementSteps", JSONArray(improvementSteps))
        put("suggestedTitles", JSONArray(suggestedTitles))
        put("seoDescription", seoDescription)
        put("tags", JSONArray(tags))
        put("voiceSummaryBn", voiceSummaryBn)
    }.toString()
}

/**
 * High-viral remake prompt & rewritten script pack generated directly from an analyzed user video.
 * Designed so the creator can copy ready-made scripts & English AI video prompts (Veo/Sora/Kling/Runway/Pika)
 * to recreate a higher-view version of ANY uploaded video.
 */
data class VideoViralRemakePack(
    val sourceVideoName: String,
    val isVerticalShorts: Boolean,
    val originalScore: Int,
    val projectedViralScore: Int,
    val estimatedViewBoostBn: String,
    val whyMoreViewsBn: String,
    val videoConceptTitleBn: String,
    val viralHook3SecBn: String,
    val fullRemakeScriptBn: String,
    val masterAiVideoPrompt: String,
    val sceneByScenePrompts: List<String>,
    val thumbnailPrompt: String,
    val bgmAndEditingTipsBn: String,
    val upgradedTitles: List<String>,
    val seoDescription: String,
    val tags: List<String>,
    val voiceSummaryBn: String
) {
    fun buildCopyAllText(): String = buildString {
        append("🚀 ভাইরাল রিমেক প্রম্পট ও স্ক্রিপ্ট প্যাক\n")
        append("🎯 শিরোনাম: $videoConceptTitleBn\n")
        append("📈 স্কোর উন্নতি: $originalScore% → $projectedViralScore% ($estimatedViewBoostBn)\n\n")
        append("⚡ নতুন ৩-সেকেন্ড ভাইরাল হুক (বাংলা):\n$viralHook3SecBn\n\n")
        append("📜 সম্পূর্ণ নতুন সাজানো স্ক্রিপ্ট (বাংলা):\n$fullRemakeScriptBn\n\n")
        append("🎬 MASTER AI VIDEO PROMPT (Veo / Sora / Kling / Runway / Pika):\n$masterAiVideoPrompt\n\n")
        if (sceneByScenePrompts.isNotEmpty()) {
            append("🎞️ SCENE-BY-SCENE AI VIDEO PROMPTS:\n")
            sceneByScenePrompts.forEachIndexed { idx, scene ->
                append("Scene ${idx + 1}: $scene\n\n")
            }
        }
        if (thumbnailPrompt.isNotBlank()) {
            append("🖼️ THUMBNAIL AI PROMPT:\n$thumbnailPrompt\n\n")
        }
        if (bgmAndEditingTipsBn.isNotBlank()) {
            append("🎵 BGM ও এডিটিং টিপস:\n$bgmAndEditingTipsBn\n\n")
        }
        if (upgradedTitles.isNotEmpty()) {
            append("🔥 আপগ্রেডেড ভাইরাল টাইটেল:\n")
            upgradedTitles.forEachIndexed { i, t -> append("${i + 1}. $t\n") }
        }
    }.trim()

    fun toBlueprintPayload(bestTimeLabelBn: String): ViralBlueprintPayload {
        val allPrompts = buildList {
            if (masterAiVideoPrompt.isNotBlank()) add("MASTER PROMPT: $masterAiVideoPrompt")
            addAll(sceneByScenePrompts)
        }
        return ViralBlueprintPayload(
            topicTitle = videoConceptTitleBn.ifBlank { sourceVideoName },
            format = if (isVerticalShorts) StudioVideoFormat.SHORTS else StudioVideoFormat.LONG,
            whyViralBn = "$estimatedViewBoostBn — $whyMoreViewsBn",
            hook3SecBn = viralHook3SecBn,
            fullScriptBn = fullRemakeScriptBn,
            aiVideoPrompts = allPrompts,
            thumbnailPrompt = thumbnailPrompt,
            titles = upgradedTitles,
            seoDescription = seoDescription,
            tags = tags,
            hashtags = if (isVerticalShorts) {
                listOf("#Shorts", "#BanglaViral", "#ViralRemake", "#TrendingBangla")
            } else {
                listOf("#BanglaVideo", "#YouTubeBangla", "#ViralRemake", "#Trending")
            },
            bestTimeLabelBn = bestTimeLabelBn,
            voiceSummaryBn = voiceSummaryBn
        )
    }

    fun toJson(): String = JSONObject().apply {
        put("sourceVideoName", sourceVideoName)
        put("isVerticalShorts", isVerticalShorts)
        put("originalScore", originalScore)
        put("projectedViralScore", projectedViralScore)
        put("estimatedViewBoostBn", estimatedViewBoostBn)
        put("whyMoreViewsBn", whyMoreViewsBn)
        put("videoConceptTitleBn", videoConceptTitleBn)
        put("viralHook3SecBn", viralHook3SecBn)
        put("fullRemakeScriptBn", fullRemakeScriptBn)
        put("masterAiVideoPrompt", masterAiVideoPrompt)
        put("sceneByScenePrompts", JSONArray(sceneByScenePrompts))
        put("thumbnailPrompt", thumbnailPrompt)
        put("bgmAndEditingTipsBn", bgmAndEditingTipsBn)
        put("upgradedTitles", JSONArray(upgradedTitles))
        put("seoDescription", seoDescription)
        put("tags", JSONArray(tags))
        put("voiceSummaryBn", voiceSummaryBn)
    }.toString()
}

data class ChannelBrandingKit(
    val niche: String,
    val channelNames: List<String>,
    val handles: List<String>,
    val aboutSeoBn: String,
    val channelKeywords: List<String>,
    val logoPrompt: String,
    val bannerPrompt: String,
    val firstThreeVideoIdeas: List<String>,
    val creationStepsBn: List<String>,
    val voiceSummaryBn: String
) {
    fun toJson(): String = JSONObject().apply {
        put("niche", niche)
        put("channelNames", JSONArray(channelNames))
        put("handles", JSONArray(handles))
        put("aboutSeoBn", aboutSeoBn)
        put("channelKeywords", JSONArray(channelKeywords))
        put("logoPrompt", logoPrompt)
        put("bannerPrompt", bannerPrompt)
        put("firstThreeVideoIdeas", JSONArray(firstThreeVideoIdeas))
        put("creationStepsBn", JSONArray(creationStepsBn))
        put("voiceSummaryBn", voiceSummaryBn)
    }.toString()
}

internal fun JSONArray?.toStringList(): List<String> {
    if (this == null) return emptyList()
    val out = mutableListOf<String>()
    for (i in 0 until length()) {
        val v = optString(i, "").trim()
        if (v.isNotBlank()) out.add(v)
    }
    return out
}

/**
 * Lightweight SharedPreferences store for channel profile and offline/online sync flags
 * so both ViewModel and BroadcastReceiver can read/write instantly without waiting on DataStore.
 */
object YouTubeChannelProfileStore {
    private const val PREF_NAME = "mark_lvii_yt_creator_profile"
    private const val KEY_CHANNEL_NAME = "channel_name"
    private const val KEY_NICHE = "channel_niche"
    private const val KEY_FORMAT = "video_format"
    private const val KEY_AUTO_RADAR = "auto_radar_enabled"
    private const val KEY_INTERVAL_HOURS = "scan_interval_hours"
    private const val KEY_LAST_SCAN = "last_scan_millis"
    private const val KEY_PENDING_OFFLINE_SYNC = "pending_offline_sync"

    fun load(context: Context): YouTubeChannelProfile {
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        val formatRaw = prefs.getString(KEY_FORMAT, StudioVideoFormat.BOTH.name)
        val format = runCatching { StudioVideoFormat.valueOf(formatRaw ?: "") }
            .getOrDefault(StudioVideoFormat.BOTH)
        return YouTubeChannelProfile(
            channelName = prefs.getString(KEY_CHANNEL_NAME, "").orEmpty(),
            niche = prefs.getString(KEY_NICHE, "বাংলা AI গল্প ও ফ্যাক্টস").orEmpty()
                .ifBlank { "বাংলা AI গল্প ও ফ্যাক্টস" },
            format = format,
            autoRadarEnabled = prefs.getBoolean(KEY_AUTO_RADAR, true),
            scanIntervalHours = prefs.getInt(KEY_INTERVAL_HOURS, 4).coerceIn(1, 24),
            lastScanMillis = prefs.getLong(KEY_LAST_SCAN, 0L),
            pendingOfflineSync = prefs.getBoolean(KEY_PENDING_OFFLINE_SYNC, false)
        )
    }

    fun save(context: Context, profile: YouTubeChannelProfile) {
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putString(KEY_CHANNEL_NAME, profile.channelName.trim())
            .putString(KEY_NICHE, profile.niche.trim().ifBlank { "বাংলা AI গল্প ও ফ্যাক্টস" })
            .putString(KEY_FORMAT, profile.format.name)
            .putBoolean(KEY_AUTO_RADAR, profile.autoRadarEnabled)
            .putInt(KEY_INTERVAL_HOURS, profile.scanIntervalHours.coerceIn(1, 24))
            .putLong(KEY_LAST_SCAN, profile.lastScanMillis)
            .putBoolean(KEY_PENDING_OFFLINE_SYNC, profile.pendingOfflineSync)
            .apply()
    }

    fun markPendingOfflineSync(context: Context, pending: Boolean) {
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit().putBoolean(KEY_PENDING_OFFLINE_SYNC, pending).apply()
    }

    fun markScannedNow(context: Context) {
        val prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
        prefs.edit()
            .putLong(KEY_LAST_SCAN, System.currentTimeMillis())
            .putBoolean(KEY_PENDING_OFFLINE_SYNC, false)
            .apply()
    }
}
