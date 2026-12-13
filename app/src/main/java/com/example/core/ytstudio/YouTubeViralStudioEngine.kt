package com.example.core.ytstudio

import android.content.Context
import android.net.Uri
import android.util.Log
import com.example.core.ai.JarvisAiEngine
import com.example.core.holocanvas.HoloYouTubeFeedFetcher
import com.example.data.AssistantSettings
import com.example.data.YouTubeViralMessageEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private const val TAG = "YouTubeViralStudio"

data class LiveViralRadarResult(
    val trendingVideos: List<ViralVideoTrendItem>,
    val recommendedBlueprint: ViralBlueprintPayload,
    val inboxMessage: YouTubeViralMessageEntity
)

/**
 * Core AI + Live YouTube Trend Intelligence Engine for Mark-LVII YouTube Viral Studio.
 *
 * Powers:
 * 1) Auto Live Viral Trend Radar (real HTTPS YouTube feed + Gemini decoding)
 * 2) A-to-Z AI Video Prompt, Bangla Script, Thumbnail Prompt & SEO Blueprint Generator
 * 3) Multimodal Video Frame Critic (analyzes actual user video frames for mistakes & fixes)
 * 4) Channel Creator & Branding Kit Generator
 * 5) Smart Viral Peak-Time Publish Slot Recommender (Schedule / Unlisted first)
 */
class YouTubeViralStudioEngine(
    private val aiEngine: JarvisAiEngine
) {

    suspend fun scanLiveViralTrends(
        profile: YouTubeChannelProfile,
        settings: AssistantSettings?,
        isAutoRadar: Boolean = false
    ): LiveViralRadarResult = withContext(Dispatchers.IO) {
        val searchQuery = buildRadarQuery(profile)
        val rawVideos = HoloYouTubeFeedFetcher.fetchVideos(query = searchQuery, maxItems = 12)
        val fallbackVideos = if (rawVideos.isEmpty()) {
            HoloYouTubeFeedFetcher.fetchVideos(query = "bangla viral trending shorts video", maxItems = 10)
        } else {
            rawVideos
        }

        val trends = fallbackVideos.map { item ->
            ViralVideoTrendItem(
                videoId = item.videoId,
                title = item.title,
                channelName = item.channelName,
                viewsText = item.viewsText.ifBlank { "Trending" },
                durationText = item.durationText,
                thumbnailUrl = item.thumbnailUrl
            )
        }

        val trendContextText = trends.take(8).mapIndexed { idx, v ->
            "${idx + 1}. \"${v.title}\" | Channel: ${v.channelName} | Views: ${v.viewsText} | Duration: ${v.durationText}"
        }.joinToString("\n").ifBlank { "General Bangla trending videos & shorts for niche: ${profile.niche}" }

        val blueprint = generateAtoZBlueprint(
            topic = profile.niche,
            format = profile.format,
            channelName = profile.channelName,
            trendingContext = trendContextText,
            settings = settings
        )

        val topTrendHeadline = trends.firstOrNull()?.title?.take(48).orEmpty()
        val headline = if (isAutoRadar) {
            "🔥 অটো-রাডার অ্যালার্ট: ${blueprint.topicTitle.take(46)}"
        } else {
            "🔥 ভাইরাল ট্রেন্ড পাওয়া গেছে: ${blueprint.topicTitle.take(46)}"
        }

        val summaryBn = buildString {
            append(blueprint.whyViralBn.ifBlank { "এই টপিকে এখন ইউটিউবে দ্রুত ভিউ ও সাবস্ক্রাইবার আসছে।" })
            if (topTrendHeadline.isNotBlank()) {
                append("\nশীর্ষ ট্রেন্ড: $topTrendHeadline")
            }
            append("\nসেরা পাবলিশ সময়: ${blueprint.bestTimeLabelBn}")
        }

        val bodyDetailBn = buildString {
            append("🎯 এখন যে ভিডিও বানালে ভাইরাল হওয়ার সুযোগ বেশি:\n${blueprint.topicTitle}\n\n")
            append("⚡ প্রথম ৩ সেকেন্ডের হুক:\n${blueprint.hook3SecBn}\n\n")
            append("🎬 AI ভিডিও প্রম্পট (কপি করে Veo/Kling/Runway-এ দিন):\n")
            blueprint.aiVideoPrompts.forEachIndexed { i, p ->
                append("${i + 1}) $p\n")
            }
            append("\n🏷️ সেরা টাইটেল:\n${blueprint.titles.firstOrNull().orEmpty()}\n\n")
            append("⏰ সেরা সিডিউল সময়: ${blueprint.bestTimeLabelBn}")
        }

        val inboxMessage = YouTubeViralMessageEntity(
            messageType = ViralMessageType.VIRAL_ALERT.name,
            headline = headline,
            summaryBn = summaryBn,
            bodyDetailBn = bodyDetailBn,
            topicQuery = blueprint.topicTitle,
            payloadJson = blueprint.toJson(),
            isRead = false,
            isFromAutoRadar = isAutoRadar,
            createdAt = System.currentTimeMillis()
        )

        LiveViralRadarResult(
            trendingVideos = trends,
            recommendedBlueprint = blueprint,
            inboxMessage = inboxMessage
        )
    }

    suspend fun generateAtoZBlueprint(
        topic: String,
        format: StudioVideoFormat,
        channelName: String,
        trendingContext: String = "",
        settings: AssistantSettings? = null
    ): ViralBlueprintPayload = withContext(Dispatchers.IO) {
        val cleanTopic = topic.trim().ifBlank { "বাংলা ভাইরাল AI গল্প ও অজানা ফ্যাক্টস" }
        val peakSlot = recommendBestPeakSlots(format).first()
        val formatDesc = when (format) {
            StudioVideoFormat.SHORTS -> "YouTube Shorts (vertical 9:16, 35-55 seconds, ultra-fast pacing)"
            StudioVideoFormat.LONG -> "YouTube Long Video (16:9, 5-8 minutes, high retention storytelling)"
            StudioVideoFormat.BOTH -> "YouTube Shorts (9:16) or Long Video"
        }

        val prompt = """
            You are JARVIS, an elite Bengali & global YouTube Viral Growth Strategist and AI Video Director.
            User Channel: ${channelName.ifBlank { "New Bengali Creator Channel" }}
            Target Topic / Niche: "$cleanTopic"
            Video Format: $formatDesc
            ${if (trendingContext.isNotBlank()) "LIVE YOUTUBE TRENDING VIDEOS RIGHT NOW:\n$trendingContext\n" else ""}
            
            Create an A-to-Z viral video production package.
            Return ONLY valid JSON with these exact keys:
            {
              "topicTitle": "Specific high-viral video idea title in Bengali",
              "whyViralBn": "2 short sentences in Bengali explaining WHY this topic gets high views & subscribers right now",
              "hook3SecBn": "Exact spoken 3-second attention-grabbing opening hook line in Bengali",
              "fullScriptBn": "Complete ready-to-read Bengali voiceover script with clear scene pacing and Subscribe CTA at the end",
              "aiVideoPrompts": [
                "Scene 1 detailed English cinematic AI video generator prompt (for Veo/Kling/Runway/Sora, camera motion, lighting, 4k)",
                "Scene 2 detailed English cinematic AI video generator prompt",
                "Scene 3 detailed English cinematic AI video generator prompt",
                "Scene 4 climax/ending detailed English cinematic AI video generator prompt"
              ],
              "thumbnailPrompt": "Detailed English AI image prompt for an ultra-high-CTR YouTube thumbnail with emotional focal point and space for 2-3 bold Bengali words",
              "titles": [
                "High-CTR Viral Title Option 1 in Bengali (under 65 chars)",
                "Curiosity-Gap Viral Title Option 2 in Bengali",
                "Search-SEO Title Option 3 in Bengali + English keywords"
              ],
              "seoDescription": "Full YouTube SEO description in Bengali with keywords, curiosity summary, and subscribe CTA",
              "tags": ["tag1", "tag2", "tag3", "tag4", "tag5", "tag6", "tag7", "tag8", "tag9", "tag10"],
              "hashtags": ["#Shorts", "#BanglaViral", "#YouTubeGrowth", "#AIVideo", "#TrendingBangla"],
              "bestTimeLabelBn": "${peakSlot.labelBn} (${peakSlot.reasonBn})",
              "voiceSummaryBn": "Natural 2-sentence spoken Bengali summary addressing the user as স্যার"
            }
        """.trimIndent()

        val parsed = runCatching {
            val raw = aiEngine.runCreatorStudioJsonPrompt(
                prompt = prompt,
                settings = settings,
                temperature = 0.65f
            )
            val json = extractJsonObject(raw)
            ViralBlueprintPayload(
                topicTitle = json.optString("topicTitle", cleanTopic).ifBlank { cleanTopic },
                format = format,
                whyViralBn = json.optString("whyViralBn", ""),
                hook3SecBn = json.optString("hook3SecBn", ""),
                fullScriptBn = json.optString("fullScriptBn", ""),
                aiVideoPrompts = json.optJSONArray("aiVideoPrompts").toStringList(),
                thumbnailPrompt = json.optString("thumbnailPrompt", ""),
                titles = json.optJSONArray("titles").toStringList(),
                seoDescription = json.optString("seoDescription", ""),
                tags = json.optJSONArray("tags").toStringList(),
                hashtags = json.optJSONArray("hashtags").toStringList(),
                bestTimeLabelBn = json.optString("bestTimeLabelBn", peakSlot.labelBn).ifBlank { peakSlot.labelBn },
                voiceSummaryBn = json.optString("voiceSummaryBn", "")
            )
        }.onFailure { err ->
            Log.w(TAG, "AI Blueprint fallback triggered: ${err.message}")
        }.getOrNull()

        if (parsed != null && parsed.aiVideoPrompts.isNotEmpty() && parsed.titles.isNotEmpty()) {
            return@withContext parsed
        }

        // Clean structured fallback if offline or API key not set yet (never crashes or dead-ends!)
        buildFallbackBlueprint(cleanTopic, format, peakSlot)
    }

    suspend fun reviewUserVideo(
        context: Context,
        videoUri: Uri,
        userGoalNote: String,
        settings: AssistantSettings? = null
    ): VideoCriticReport = withContext(Dispatchers.IO) {
        val extracted = YouTubeVideoFrameExtractor.extractFrames(
            context = context,
            videoUri = videoUri,
            maxFrames = 4,
            maxDimensionPx = 512
        )

        val tsInfo = extracted.frameTimestampsSec.mapIndexed { idx, sec ->
            "Frame ${idx + 1} at ${formatSeconds(sec)}"
        }.joinToString(", ").ifBlank { "No frames decoded" }

        val orientationDesc = if (extracted.isVerticalShorts) {
            "Vertical 9:16 (YouTube Shorts format, ${extracted.width}x${extracted.height})"
        } else {
            "Horizontal 16:9 (Long Video format, ${extracted.width}x${extracted.height})"
        }

        val prompt = """
            You are JARVIS, a world-class YouTube Video Retention Critic & Viral Growth Coach.
            I have attached ${extracted.frames.size} chronological keyframes extracted from the user's actual video: $tsInfo.
            Video file name: "${extracted.displayName}"
            Duration: ${extracted.durationSec} seconds
            Format & Resolution: $orientationDesc
            Creator's note / goal: "${userGoalNote.ifBlank { "Maximize views, watch time, and subscribers on YouTube" }}"
            
            Inspect EVERY attached keyframe carefully for:
            - First 3-second visual hook strength (Frame 1)
            - Lighting, framing, clarity, clutter, color contrast
            - On-screen text readability / safe zones (especially Shorts UI overlap on bottom/right)
            - Pacing & visual variety across frames
            - Exact improvements needed so viewers watch till the end and subscribe
            
            Return ONLY valid JSON in natural Bengali (বাংলা) with these exact keys:
            {
              "overallScore": 78,
              "hookScore": 72,
              "visualScore": 80,
              "pacingScore": 75,
              "viralPotentialLabelBn": "উচ্চ সম্ভাবনা — ২টি দ্রুত সংশোধনেই ভাইরাল হওয়ার মতো",
              "whatIsGood": ["Good point 1 in Bengali", "Good point 2 in Bengali", "Good point 3 in Bengali"],
              "mistakesWithTimestamps": [
                "0:01–0:03 — Specific mistake seen in opening frame & how it hurts retention",
                "Mid video — Specific lighting/text/pacing issue seen in later frames"
              ],
              "improvementSteps": [
                "Actionable fix step 1 in Bengali",
                "Actionable fix step 2 in Bengali",
                "Actionable fix step 3 in Bengali"
              ],
              "suggestedTitles": [
                "High-CTR Viral Title 1 in Bengali",
                "Curiosity Viral Title 2 in Bengali"
              ],
              "seoDescription": "Optimized Bengali YouTube description ready to paste",
              "tags": ["tag1", "tag2", "tag3", "tag4", "tag5", "tag6", "tag7", "tag8"],
              "voiceSummaryBn": "2-3 warm, clear spoken Bengali sentences addressing user as স্যার summarizing the video's score, biggest mistake, and exact fix to get more views"
            }
        """.trimIndent()

        val aiReport = runCatching {
            val raw = aiEngine.runCreatorStudioJsonPrompt(
                prompt = prompt,
                bitmaps = extracted.frames,
                settings = settings,
                temperature = 0.45f,
                timeoutMs = 55_000L
            )
            val json = extractJsonObject(raw)
            VideoCriticReport(
                videoName = extracted.displayName,
                videoUriString = extracted.uriString,
                durationSec = extracted.durationSec,
                isVerticalShorts = extracted.isVerticalShorts,
                overallScore = json.optInt("overallScore", 74).coerceIn(10, 100),
                hookScore = json.optInt("hookScore", 70).coerceIn(10, 100),
                visualScore = json.optInt("visualScore", 76).coerceIn(10, 100),
                pacingScore = json.optInt("pacingScore", 72).coerceIn(10, 100),
                viralPotentialLabelBn = json.optString(
                    "viralPotentialLabelBn",
                    "মাঝারি থেকে উচ্চ সম্ভাবনা — হুক ও এডিট উন্নত করলে ভিউ বাড়বে"
                ),
                whatIsGood = json.optJSONArray("whatIsGood").toStringList(),
                mistakesWithTimestamps = json.optJSONArray("mistakesWithTimestamps").toStringList(),
                improvementSteps = json.optJSONArray("improvementSteps").toStringList(),
                suggestedTitles = json.optJSONArray("suggestedTitles").toStringList(),
                seoDescription = json.optString("seoDescription", ""),
                tags = json.optJSONArray("tags").toStringList(),
                voiceSummaryBn = json.optString("voiceSummaryBn", ""),
                sampledFrames = extracted.frames
            )
        }.onFailure { err ->
            Log.w(TAG, "AI Video Critic fallback triggered: ${err.message}")
        }.getOrNull()

        if (aiReport != null && (aiReport.whatIsGood.isNotEmpty() || aiReport.mistakesWithTimestamps.isNotEmpty())) {
            return@withContext aiReport
        }

        // Honest technical fallback if offline or API key missing
        VideoCriticReport(
            videoName = extracted.displayName,
            videoUriString = extracted.uriString,
            durationSec = extracted.durationSec,
            isVerticalShorts = extracted.isVerticalShorts,
            overallScore = 70,
            hookScore = 65,
            visualScore = if (extracted.width >= 720 || extracted.height >= 720) 80 else 64,
            pacingScore = 68,
            viralPotentialLabelBn = "টেকনিক্যাল চেক সম্পন্ন (পূর্ণ AI ভিশন রিভিউয়ের জন্য ইন্টারনেট ও Gemini Key নিশ্চিত করুন)",
            whatIsGood = listOf(
                "ভিডিও ফরম্যাট শনাক্ত হয়েছে: ${if (extracted.isVerticalShorts) "YouTube Shorts (৯:১৬)" else "Long Video (১৬:৯)"}",
                "মোট দৈর্ঘ্য: ${formatSeconds(extracted.durationSec)} এবং ${extracted.frames.size}টি ফ্রেম সফলভাবে স্ক্যান করা গেছে।"
            ),
            mistakesWithTimestamps = listOf(
                "0:00–0:03 — প্রথম ৩ সেকেন্ডে বড় বাংলা হুক-টেক্সট ও দ্রুত মুভমেন্ট না থাকলে দর্শক স্ক্রল করে চলে যায়।",
                if (extracted.isVerticalShorts && extracted.durationSec > 55) {
                    "0:45+ — Shorts ভিডিও ৩৫–৪৮ সেকেন্ডের মধ্যে রাখলে লুপ ও রিটেনশন সবচেয়ে বেশি আসে।"
                } else {
                    "মাঝের অংশ — প্রতি ৩–৫ সেকেন্ডে বি-রোল, জুম বা সাউন্ড এফেক্ট যোগ করুন।"
                }
            ),
            improvementSteps = listOf(
                "প্রথম ২ সেকেন্ডে কৌতূহলী প্রশ্ন বা চমকপ্রদ দৃশ্য দিয়ে শুরু করুন।",
                "নিচের ২০% ও ডান পাশের অংশ ফাঁকা রাখুন যাতে YouTube Shorts-এর বাটনে লেখা ঢেকে না যায়।",
                "ভিডিওর শেষে দর্শককে পরবর্তী পার্ট বা সাবস্ক্রাইব করার স্পষ্ট কারণ দিন।"
            ),
            suggestedTitles = listOf(
                "${extracted.displayName.substringBeforeLast('.')} — যা দেখলে চমকে যাবেন!",
                "এই একটি ভুলেই ভিউ কমে যায়! পুরো ভিডিও দেখুন"
            ),
            seoDescription = "এই ভিডিওতে দেখুন সম্পূর্ণ বিষয়টি সহজ বাংলায়। ভালো লাগলে লাইক ও সাবস্ক্রাইব করে পাশে থাকুন। #Shorts #BanglaVideo #Trending",
            tags = listOf("bangla video", "youtube shorts", "viral bangla", "trending", "bangla tips"),
            voiceSummaryBn = "স্যার, আপনার ভিডিওর ফ্রেম ও দৈর্ঘ্য চেক করেছি। প্রথম ৩ সেকেন্ডে শক্তিশালী হুক আর দ্রুত কাট যোগ করে পিক টাইমে সিডিউল করলে ভিউ অনেক বাড়বে।",
            sampledFrames = extracted.frames
        )
    }

    /**
     * Takes ANY analyzed video (frames + mistakes + improvement steps + format) and re-engineers
     * it into a high-viral remake pack: projected view boost, rewritten Bengali script,
     * master English AI video prompt & shot-by-shot prompts for Veo / Sora / Kling / Runway / Pika.
     */
    suspend fun generateViralRemakeFromVideo(
        report: VideoCriticReport,
        userGoalNote: String = "",
        settings: AssistantSettings? = null
    ): VideoViralRemakePack = withContext(Dispatchers.IO) {
        val aspectText = if (report.isVerticalShorts) {
            "Vertical 9:16 YouTube Shorts (fast-paced, 30-50 seconds, mobile-first safe zones)"
        } else {
            "Horizontal 16:9 YouTube Widescreen Video (cinematic storytelling, high retention)"
        }
        val targetScore = (report.overallScore + 22).coerceIn(88, 97)
        val mistakesText = report.mistakesWithTimestamps.joinToString("\n- ", prefix = "- ")
            .ifBlank { "- Weak opening 3-second hook and flat visual pacing" }
        val goodText = report.whatIsGood.joinToString("\n- ", prefix = "- ")
            .ifBlank { "- Core subject has strong audience curiosity potential" }
        val fixesText = report.improvementSteps.joinToString("\n- ", prefix = "- ")
            .ifBlank { "- Add strong pattern-interrupt hook, cinematic lighting, and tighter scene transitions" }

        val prompt = """
            You are JARVIS, an elite YouTube Viral Video Director, Retention Scriptwriter, and AI Video Prompt Engineer (for Veo 3, Sora, Kling, Runway Gen-3, Pika, Hailuo, CapCut AI).
            
            The creator uploaded their existing video and wants to REMAKE it from scratch using an external AI video generator so it gets MUCH MORE VIEWS and higher retention than the original!
            
            ORIGINAL VIDEO ANALYSIS:
            - File Name: "${report.videoName}"
            - Duration: ${report.durationSec} seconds
            - Format: $aspectText
            - Current Viral Score: ${report.overallScore}/100 (Hook: ${report.hookScore}%, Visual: ${report.visualScore}%, Pacing: ${report.pacingScore}%)
            - Creator Goal / Note: "${userGoalNote.ifBlank { "Recreate this exact video concept in a much more viral, high-view version" }}"
            - What worked well in original:
            $goodText
            - Mistakes hurting views in original:
            $mistakesText
            - Recommended fixes:
            $fixesText
            ${if (report.sampledFrames.isNotEmpty()) "- Attached ${report.sampledFrames.size} actual keyframes from the user's video — preserve the core topic/subject/story the user was trying to show, while upgrading visuals, hook, pacing, lighting, and storytelling to 10/10 viral quality!" else ""}
            
            Produce a complete, ready-to-use VIRAL REMAKE PROMPT & SCRIPT PACK.
            Return ONLY valid JSON with these exact keys:
            {
              "projectedViralScore": $targetScore,
              "estimatedViewBoostBn": "Short realistic Bengali boost estimate, e.g. '৩x – ৭x বেশি ভিউ ও ওয়াচ-টাইম সম্ভাবনা'",
              "whyMoreViewsBn": "2-3 clear Bengali sentences explaining specifically how this upgraded version fixes the original video's mistakes to skyrocket CTR, watch time, and shares",
              "videoConceptTitleBn": "Upgraded viral Bengali title/concept for the remade video",
              "viralHook3SecBn": "Ultra-strong spoken + on-screen 0:00-0:03 Bengali opening hook that stops viewers from scrolling",
              "fullRemakeScriptBn": "Complete rewritten Bengali voiceover/narration script with exact timestamps like [0:00-0:03], [0:03-0:12], [0:12-0:28], [0:28-0:42] fixing every flaw from the original video and ending with a natural loop/subscribe CTA",
              "masterAiVideoPrompt": "One comprehensive, ultra-detailed English prompt (including aspect ratio ${if (report.isVerticalShorts) "9:16 vertical" else "16:9 widescreen"}, cinematic camera work, dramatic lighting, visual style, pacing, subject consistency, 4K) ready to paste directly into Veo 3 / Sora / Kling / Runway / Pika to generate the upgraded viral video",
              "sceneByScenePrompts": [
                "Scene 1 (0:00-0:03 Hook): Detailed English AI video prompt for opening pattern-interrupt shot with camera movement, lighting, ${if (report.isVerticalShorts) "9:16 vertical" else "16:9"} framing",
                "Scene 2 (0:03-0:12 Build-up): Detailed English AI video prompt continuing the story with dynamic motion and crisp focus",
                "Scene 3 (0:12-0:25 Peak/Twist): Detailed English AI video prompt showing the main emotional/visual climax",
                "Scene 4 (0:25-End Payoff & Loop): Detailed English AI video prompt for memorable finale with clean safe zone for Bengali text/CTA"
              ],
              "thumbnailPrompt": "Ultra-high-CTR English AI image prompt for the remade video's thumbnail with dramatic contrast, expressive focal subject, clean space for 2-3 bold Bengali words",
              "bgmAndEditingTipsBn": "Practical Bengali tips on BGM mood/tempo, sound effects (whoosh/riser), subtitle font/color placement, and cut speed every 2-3 seconds",
              "upgradedTitles": [
                "Upgraded High-CTR Viral Bengali Title 1 (under 65 chars)",
                "Curiosity-Gap Bengali Title 2",
                "Search-Friendly Bengali + English Title 3"
              ],
              "seoDescription": "Upgraded SEO Bengali description ready to paste on YouTube with keywords and CTA",
              "tags": ["tag1", "tag2", "tag3", "tag4", "tag5", "tag6", "tag7", "tag8"],
              "voiceSummaryBn": "Warm 2-3 sentence spoken Bengali summary addressing the user as স্যার explaining the score jump from ${report.overallScore}% to the new target and confirming the new script & AI prompts are ready to copy"
            }
        """.trimIndent()

        val parsed = runCatching {
            val raw = aiEngine.runCreatorStudioJsonPrompt(
                prompt = prompt,
                bitmaps = report.sampledFrames,
                settings = settings,
                temperature = 0.6f,
                timeoutMs = 60_000L
            )
            val json = extractJsonObject(raw)
            val projected = json.optInt("projectedViralScore", targetScore)
                .coerceIn((report.overallScore + 8).coerceAtMost(98), 99)
            VideoViralRemakePack(
                sourceVideoName = report.videoName,
                isVerticalShorts = report.isVerticalShorts,
                originalScore = report.overallScore,
                projectedViralScore = projected,
                estimatedViewBoostBn = json.optString(
                    "estimatedViewBoostBn",
                    "৩x – ৬x বেশি ভিউ ও রিটেনশন সম্ভাবনা"
                ).ifBlank { "৩x – ৬x বেশি ভিউ ও রিটেনশন সম্ভাবনা" },
                whyMoreViewsBn = json.optString("whyMoreViewsBn", ""),
                videoConceptTitleBn = json.optString(
                    "videoConceptTitleBn",
                    report.suggestedTitles.firstOrNull().orEmpty().ifBlank { report.videoName }
                ),
                viralHook3SecBn = json.optString("viralHook3SecBn", ""),
                fullRemakeScriptBn = json.optString("fullRemakeScriptBn", ""),
                masterAiVideoPrompt = json.optString("masterAiVideoPrompt", ""),
                sceneByScenePrompts = json.optJSONArray("sceneByScenePrompts").toStringList(),
                thumbnailPrompt = json.optString("thumbnailPrompt", ""),
                bgmAndEditingTipsBn = json.optString("bgmAndEditingTipsBn", ""),
                upgradedTitles = json.optJSONArray("upgradedTitles").toStringList()
                    .ifEmpty { report.suggestedTitles },
                seoDescription = json.optString("seoDescription", report.seoDescription)
                    .ifBlank { report.seoDescription },
                tags = json.optJSONArray("tags").toStringList().ifEmpty { report.tags },
                voiceSummaryBn = json.optString("voiceSummaryBn", "")
            )
        }.onFailure { err ->
            Log.w(TAG, "Viral Remake AI fallback triggered: ${err.message}")
        }.getOrNull()

        if (parsed != null &&
            parsed.masterAiVideoPrompt.isNotBlank() &&
            parsed.fullRemakeScriptBn.isNotBlank()
        ) {
            return@withContext parsed
        }

        buildFallbackRemakePack(report, userGoalNote, targetScore)
    }

    private fun buildFallbackRemakePack(
        report: VideoCriticReport,
        userGoalNote: String,
        targetScore: Int
    ): VideoViralRemakePack {
        val ratio = if (report.isVerticalShorts) "9:16 vertical YouTube Shorts" else "16:9 widescreen cinematic YouTube video"
        val topicBase = userGoalNote.trim()
            .ifBlank { report.suggestedTitles.firstOrNull().orEmpty() }
            .ifBlank { report.videoName.substringBeforeLast('.') }
        val mainFix = report.improvementSteps.firstOrNull()
            ?: "প্রথম ৩ সেকেন্ডে শক্তিশালী ভিজ্যুয়াল হুক ও দ্রুত দৃশ্য পরিবর্তন"

        return VideoViralRemakePack(
            sourceVideoName = report.videoName,
            isVerticalShorts = report.isVerticalShorts,
            originalScore = report.overallScore,
            projectedViralScore = targetScore,
            estimatedViewBoostBn = "৩x – ৬x বেশি ভিউ ও ওয়াচ-টাইম সম্ভাবনা",
            whyMoreViewsBn = "আগের ভিডিওর দুর্বল ওপেনিং ও ধীর গতি ঠিক করে প্রথম ৩ সেকেন্ডেই কৌতূহল তৈরি করা হয়েছে এবং প্রতি ৩–৪ সেকেন্ডে সিনেমাটিক দৃশ্য বদলের নির্দেশ দেওয়া হয়েছে, ফলে দর্শক শেষ পর্যন্ত দেখবে ও শেয়ার করবে।",
            videoConceptTitleBn = "$topicBase — ভাইরাল আপগ্রেড ভার্সন",
            viralHook3SecBn = "এক সেকেন্ড থামুন! $topicBase-এর এই বিষয়টা ৯৯% মানুষ একদম ভুলভাবে জানে—শেষের চমকটা মিস করবেন না!",
            fullRemakeScriptBn = buildString {
                append("[0:00–0:03 হুক]: এক সেকেন্ড থামুন! $topicBase নিয়ে যে জিনিসটা সবাই এড়িয়ে যায়, আজ ৩৫ সেকেন্ডে সেটাই দেখুন!\n\n")
                append("[0:03–0:15 মূল বিষয়]: শুরুতেই দেখুন আসল ঘটনাটা কীভাবে ঘটে। আগের মতো সাধারণভাবে নয়—এখানে প্রতিটি মুহূর্তে রয়েছে দারুণ ভিজ্যুয়াল চমক। ($mainFix)\n\n")
                append("[0:15–0:30 আসল টুইস্ট]: আর ঠিক এই জায়গাতেই ঘটে সবচেয়ে বড় পরিবর্তন—যা দেখলে দর্শক চোখ ফেরাতে পারবে না!\n\n")
                append("[0:30–0:42 শেষ ও সাবস্ক্রাইব CTA]: আপনার মতামত কমেন্টে লিখে জানান, আর পরের দারুণ ভিডিও মিস না করতে এখনই সাবস্ক্রাইব করে রাখুন!")
            },
            masterAiVideoPrompt = "Ultra-engaging viral $ratio about '$topicBase', dramatic cinematic lighting, crisp 4K photorealistic textures, high visual contrast, energetic push-in opening hook shot within first 2 seconds, dynamic camera motion with smooth transitions every 3 seconds, vibrant color grading, expressive focal subject centered in safe zone with clean space for bold Bengali captions, high-retention social media documentary aesthetic, 60fps fluid motion",
            sceneByScenePrompts = listOf(
                "Scene 1 (0:00-0:03 Hook): Dramatic close-up push-in shot introducing '$topicBase', bold cinematic rim lighting, intense curiosity mood, high contrast, $ratio, 4K ultra sharp, eye-catching instant movement",
                "Scene 2 (0:03-0:15 Build-up): Dynamic medium tracking shot showcasing the core action of '$topicBase', crisp depth of field, glowing atmospheric details, smooth energetic camera pan, $ratio",
                "Scene 3 (0:15-0:30 Climax Reveal): Epic wide-to-close dramatic reveal moment for '$topicBase', bright light transition, vivid colors, cinematic depth, high visual impact, $ratio, 4K",
                "Scene 4 (0:30-End Payoff & CTA): Clean visually stunning finale frame for '$topicBase', warm inspiring lighting, centered subject with clean upper/lower safe zone for subscribe callout, smooth loopable motion, $ratio"
            ),
            thumbnailPrompt = "Ultra high-CTR YouTube thumbnail for '$topicBase', vivid dramatic lighting with glowing cyan and crimson contrast, shocked expressive focal subject, crisp 4K photorealism, clean empty space on one side for 2-3 bold Bengali words, no clutter",
            bgmAndEditingTipsBn = "• প্রথম ৩ সেকেন্ডে Whoosh + Riser সাউন্ড ইফেক্ট দিন।\n• হালকা সাসপেন্স বা আপবিট BGM (ভলিউম ১২–১৫%) রাখুন যেন ভয়েস পরিষ্কার শোনা যায়।\n• বড় হলুদ-সাদা বোল্ড বাংলা সাবটাইটেল স্ক্রিনের মাঝামাঝি রাখুন (নিচের ২০% Shorts বাটন থেকে উপরে)।\n• প্রতি ২.৫–৪ সেকেন্ডে জুম-ইন বা দৃশ্য পরিবর্তন করুন।",
            upgradedTitles = report.suggestedTitles.ifEmpty {
                listOf(
                    "$topicBase — যা দেখলে চমকে যাবেন! 😱",
                    "এই একটি পরিবর্তনেই ভিউ বাড়বে বহুগুণ | $topicBase",
                    "$topicBase সম্পূর্ণ নতুন ভাইরাল ভার্সন (বাংলা)"
                )
            },
            seoDescription = report.seoDescription.ifBlank {
                "$topicBase নিয়ে সম্পূর্ণ নতুন ভাইরাল ভার্সন। ভিডিওটি শেষ পর্যন্ত দেখুন, লাইক দিন এবং নতুন আপডেটের জন্য সাবস্ক্রাইব করুন।"
            },
            tags = report.tags.ifEmpty {
                listOf(topicBase, "bangla viral", "youtube shorts bangla", "trending bangla", "ai video")
            },
            voiceSummaryBn = "স্যার, আপনার ভিডিওর ভুলগুলো ঠিক করে স্কোর ${report.overallScore} থেকে প্রায় $targetScore পার্সেন্টে তোলার জন্য সম্পূর্ণ নতুন ভাইরাল স্ক্রিপ্ট এবং AI ভিডিও প্রম্পট সাজিয়ে দিয়েছি। এখনই কপি করে নতুন ভিডিও বানিয়ে নিতে পারবেন!"
        )
    }

    suspend fun generateChannelBrandingKit(
        niche: String,
        settings: AssistantSettings? = null
    ): ChannelBrandingKit = withContext(Dispatchers.IO) {
        val cleanNiche = niche.trim().ifBlank { "বাংলা AI গল্প, রহস্য ও অজানা ফ্যাক্টস" }
        val prompt = """
            You are JARVIS, an expert YouTube Channel Brand Architect for Bengali creators.
            User wants to launch & grow a high-CTR YouTube channel in this niche: "$cleanNiche"
            
            Return ONLY valid JSON with these exact keys:
            {
              "channelNames": ["Catchy Brand Name 1", "Catchy Brand Name 2", "Catchy Brand Name 3"],
              "handles": ["@HandleOneBD", "@HandleTwoAI", "@HandleThreeOfficial"],
              "aboutSeoBn": "Compelling SEO-rich Bengali YouTube Channel About/Description paragraph with upload schedule and subscribe CTA",
              "channelKeywords": ["keyword1", "keyword2", "keyword3", "keyword4", "keyword5", "keyword6", "keyword7", "keyword8"],
              "logoPrompt": "Detailed English AI image prompt for a clean, iconic, high-contrast YouTube channel profile logo",
              "bannerPrompt": "Detailed English AI image prompt for a sleek 2560x1440 YouTube channel banner art",
              "firstThreeVideoIdeas": [
                "First viral video idea in Bengali",
                "Second viral video idea in Bengali",
                "Third viral video idea in Bengali"
              ],
              "creationStepsBn": [
                "ধাপ ১: YouTube অ্যাপ খুলে ডান কোণায় প্রোফাইল আইকনে ট্যাপ করে 'Create a channel' বেছে নিন।",
                "ধাপ ২: উপরে Jarvis-এর দেওয়া নাম ও @Handle বসিয়ে দিন (Hands-Free Pilot চালু থাকলে Jarvis বসাতে সাহায্য করবে)।",
                "ধাপ ৩: About সেকশনে Jarvis-এর তৈরি SEO ডিসক্রিপশন ও চ্যানেল কিওয়ার্ড পেস্ট করে Create Channel চাপুন।"
              ],
              "voiceSummaryBn": "Warm 2-sentence Bengali spoken summary addressing user as স্যার"
            }
        """.trimIndent()

        val parsed = runCatching {
            val raw = aiEngine.runCreatorStudioJsonPrompt(
                prompt = prompt,
                settings = settings,
                temperature = 0.65f
            )
            val json = extractJsonObject(raw)
            ChannelBrandingKit(
                niche = cleanNiche,
                channelNames = json.optJSONArray("channelNames").toStringList(),
                handles = json.optJSONArray("handles").toStringList(),
                aboutSeoBn = json.optString("aboutSeoBn", ""),
                channelKeywords = json.optJSONArray("channelKeywords").toStringList(),
                logoPrompt = json.optString("logoPrompt", ""),
                bannerPrompt = json.optString("bannerPrompt", ""),
                firstThreeVideoIdeas = json.optJSONArray("firstThreeVideoIdeas").toStringList(),
                creationStepsBn = json.optJSONArray("creationStepsBn").toStringList(),
                voiceSummaryBn = json.optString("voiceSummaryBn", "")
            )
        }.onFailure { err ->
            Log.w(TAG, "Channel kit fallback triggered: ${err.message}")
        }.getOrNull()

        if (parsed != null && parsed.channelNames.isNotEmpty()) {
            return@withContext parsed
        }

        ChannelBrandingKit(
            niche = cleanNiche,
            channelNames = listOf("Bangla Viral Pulse", "AI Golpo Studio", "NextGen Bangla Facts"),
            handles = listOf("@BanglaViralPulse", "@AIGolpoStudio", "@NextGenBangla"),
            aboutSeoBn = "স্বাগতম! এখানে প্রতিদিন পাবেন $cleanNiche নিয়ে সেরা, তথ্যবহুল এবং চমকপ্রদ ভিডিও ও শর্টস। প্রতিদিন সন্ধ্যা ৭টায় নতুন ভিডিও দেখতে এখনই সাবস্ক্রাইব করুন!",
            channelKeywords = listOf(cleanNiche, "bangla viral shorts", "ai video bangla", "bangla facts", "youtube bangla"),
            logoPrompt = "Minimalist bold neon cyan and red emblem icon representing $cleanNiche, dark futuristic studio background, ultra sharp vector logo, centered composition, no small text",
            bannerPrompt = "Sleek cinematic dark holographic YouTube channel banner 2560x1440 for $cleanNiche, glowing cyan and crimson light streaks, clean center safe zone, 4k",
            firstThreeVideoIdeas = listOf(
                "$cleanNiche — ৩টি অজানা রহস্য যা ৯৯% মানুষ জানে না!",
                "মাত্র ৬০ সেকেন্ডে জানুন $cleanNiche-এর সবচেয়ে বড় চমক",
                "ভবিষ্যতের দুনিয়ায় $cleanNiche কেমন হবে? (AI ভিজ্যুয়াল গল্প)"
            ),
            creationStepsBn = listOf(
                "ধাপ ১: নিচের 'YouTube চ্যানেল পেজ খুলুন' বাটনে চাপ দিন।",
                "ধাপ ২: আপনার পছন্দের নাম ও @Handle কপি করে বসান (অথবা Hands-Free Pilot দিয়ে অটো-ফিল করুন)।",
                "ধাপ ৩: SEO About ডিসক্রিপশন বসিয়ে শেষ 'Create Channel' বাটনে কনফার্ম করুন।"
            ),
            voiceSummaryBn = "স্যার, আপনার নতুন ইউটিউব চ্যানেলের জন্য ইউনিক নাম, হ্যান্ডেল, SEO ডিসক্রিপশন এবং লোগো প্রম্পট সব তৈরি করে দিয়েছি।"
        )
    }

    /**
     * Computes algorithm-friendly South-Asian / Bengali peak publish slots so the creator
     * always schedules videos for maximum first-hour CTR & watch velocity (never blind instant Public!).
     */
    fun recommendBestPeakSlots(format: StudioVideoFormat): List<PeakPublishSlot> {
        val now = Calendar.getInstance()
        val slots = mutableListOf<PeakPublishSlot>()

        fun makeSlot(
            id: String,
            dayOffset: Int,
            hour24: Int,
            minute: Int,
            titlePrefix: String,
            reason: String,
            recommended: Boolean = false
        ) {
            val cal = Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, dayOffset)
                set(Calendar.HOUR_OF_DAY, hour24)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }
            if (cal.timeInMillis > now.timeInMillis + 15 * 60_000L) {
                val timeStr = SimpleDateFormat("h:mm a", Locale.US).format(Date(cal.timeInMillis))
                slots.add(
                    PeakPublishSlot(
                        id = id,
                        labelBn = "$titlePrefix $timeStr",
                        reasonBn = reason,
                        triggerAtMillis = cal.timeInMillis,
                        isRecommended = recommended
                    )
                )
            }
        }

        if (format == StudioVideoFormat.SHORTS) {
            makeSlot("today_noon", 0, 12, 0, "আজ দুপুর", "Shorts লাঞ্চ-ব্রেক পিক ভিউ টাইম", recommended = true)
            makeSlot("today_eve", 0, 19, 0, "আজ সন্ধ্যা", "বাংলা অডিয়েন্স সুপার প্রাইম টাইম", recommended = true)
            makeSlot("today_night", 0, 21, 0, "আজ রাত", "রাতের ফ্রি-টাইম Shorts বুস্ট আওয়ার")
            makeSlot("tmrw_morn", 1, 11, 30, "আগামীকাল সকাল", "সকালের হাই-এনগেজমেন্ট Shorts স্লট")
            makeSlot("tmrw_eve", 1, 19, 0, "আগামীকাল সন্ধ্যা", "সেরা প্রাইম-টাইম (HD প্রসেসিং সম্পূর্ণ হবে)", recommended = true)
        } else {
            makeSlot("today_eve", 0, 19, 0, "আজ সন্ধ্যা", "সেরা প্রাইম-টাইম (সর্বাধিক দর্শক অনলাইন)", recommended = true)
            makeSlot("today_night", 0, 20, 30, "আজ রাত", "লং ভিডিও ওয়াচ-টাইম পিক আওয়ার")
            makeSlot("tmrw_eve", 1, 19, 0, "আগামীকাল সন্ধ্যা", "আগে Unlisted/Schedule রেখে সর্বোচ্চ CTR", recommended = true)
            makeSlot("tmrw_night", 1, 20, 30, "আগামীকাল রাত", "রাতের হাই-রিটেনশন স্লট")
        }

        // Always mark only the first viable slot as top recommended
        return slots.take(4).mapIndexed { idx, slot ->
            slot.copy(isRecommended = idx == 0)
        }
    }

    private fun buildRadarQuery(profile: YouTubeChannelProfile): String {
        val base = profile.niche.trim().ifBlank { "bangla viral trending" }
        return when (profile.format) {
            StudioVideoFormat.SHORTS -> "$base viral shorts"
            StudioVideoFormat.LONG -> "$base trending video"
            StudioVideoFormat.BOTH -> "$base viral trending"
        }
    }

    private fun buildFallbackBlueprint(
        topic: String,
        format: StudioVideoFormat,
        peakSlot: PeakPublishSlot
    ): ViralBlueprintPayload {
        return ViralBlueprintPayload(
            topicTitle = "$topic — ভাইরাল রহস্য ও অজানা সত্য!",
            format = format,
            whyViralBn = "এই টপিকে দর্শকদের কৌতূহল অনেক বেশি—শুরুতে চমকপ্রদ প্রশ্ন রাখলে ওয়াচ-টাইম ও সাবস্ক্রাইবার দ্রুত বাড়ে।",
            hook3SecBn = "এক সেকেন্ড থামুন! $topic সম্পর্কে এই সত্যটা জানলে আপনি সত্যিই অবাক হয়ে যাবেন!",
            fullScriptBn = "হুক (০–৩ সেকেন্ড): এক সেকেন্ড থামুন! $topic সম্পর্কে ৯৯% মানুষ একটা বড় বিষয় জানে না।\n\nমূল অংশ (৪–৩৫ সেকেন্ড): আজ আমরা দেখব কীভাবে এটি কাজ করে এবং কোন গোপন কৌশলটি সবাইকে চমকে দিচ্ছে। প্রথম পয়েন্ট হলো...\n\nশেষ অংশ ও CTA (৩৬–৪৫ সেকেন্ড): এর দ্বিতীয় পার্ট দেখতে চাইলে এখনই সাবস্ক্রাইব করে কমেন্টে 'পার্ট ২' লিখুন!",
            aiVideoPrompts = listOf(
                "Cinematic ultra-detailed 4k opening shot illustrating '$topic', dramatic neon cyan and warm golden rim lighting, smooth push-in camera motion, high contrast, viral documentary style",
                "Dynamic close-up visual storytelling scene for '$topic', crisp depth of field, realistic textures, subtle floating particles, fast energetic camera pan",
                "Mind-blowing reveal moment for '$topic', wide cinematic lens, dramatic shadows turning into bright glowing reveal, epic atmosphere, 60fps fluid motion",
                "High-energy outro frame with clean futuristic holographic glow representing '$topic', subtle space in center for subscribe text overlay"
            ),
            thumbnailPrompt = "Ultra high-CTR YouTube thumbnail for '$topic', shocked expressive foreground subject, glowing dramatic background contrast, bold red and cyan lighting, clean negative space on left for 2 Bengali words, 4k photorealistic",
            titles = listOf(
                "$topic — যা ৯৯% মানুষ জানে না! 😱",
                "এই একটি বিষয় বদলে দেবে সবকিছু | $topic",
                "$topic সম্পূর্ণ বাংলা বিশ্লেষণ (Viral Guide)"
            ),
            seoDescription = "$topic নিয়ে আজকের বিশেষ ভিডিও। পুরো ভিডিওটি শেষ পর্যন্ত দেখুন এবং নতুন নতুন ভাইরাল আপডেট পেতে চ্যানেলটি সাবস্ক্রাইব করে বেল আইকন চালু রাখুন।\n\n#Shorts #BanglaViral #TrendingBangla #AIVideo",
            tags = listOf(topic, "bangla viral", "bangla shorts", "trending bangla", "ai video bangla", "youtube growth bangla"),
            hashtags = listOf("#Shorts", "#BanglaViral", "#TrendingBangla", "#AIVideo", "#YouTubeBangla"),
            bestTimeLabelBn = "${peakSlot.labelBn} (${peakSlot.reasonBn})",
            voiceSummaryBn = "স্যার, $topic-এর ওপর সম্পূর্ণ A-to-Z AI ভিডিও প্রম্পট, বাংলা স্ক্রিপ্ট, টাইটেল, ডিসক্রিপশন ও ট্যাগ তৈরি করে দিয়েছি।"
        )
    }

    private fun extractJsonObject(raw: String): JSONObject {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        val start = cleaned.indexOf('{')
        val end = cleaned.lastIndexOf('}')
        val slice = if (start >= 0 && end > start) cleaned.substring(start, end + 1) else cleaned
        return JSONObject(slice)
    }

    private fun formatSeconds(sec: Int): String {
        val m = sec / 60
        val s = sec % 60
        return String.format(Locale.US, "%d:%02d", m, s)
    }
}
