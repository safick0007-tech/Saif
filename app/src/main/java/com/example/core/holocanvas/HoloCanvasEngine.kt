package com.example.core.holocanvas

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.ColorMatrix
import android.graphics.ColorMatrixColorFilter
import android.graphics.LinearGradient
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.RectF
import android.graphics.Shader
import android.util.Base64
import android.util.Log
import com.example.core.ai.DirectGeminiRestClient
import com.example.core.ai.FirebaseSafeGuard
import com.example.core.ai.GroqChatClient
import com.example.data.AssistantSettings
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.util.concurrent.TimeUnit
import kotlin.random.Random

private const val HOLO_TAG = "HoloCanvasEngine"
private const val GEMINI_API_BASE = "https://generativelanguage.googleapis.com/v1beta/models"
private const val POLLINATIONS_V2_IMAGE_BASE = "https://gen.pollinations.ai/image"
private const val POLLINATIONS_LEGACY_IMAGE_BASE = "https://image.pollinations.ai/prompt"

/**
 * Powers Mark-LVII's Interactive Holographic Projection Screen ("Holo-Canvas"):
 * 1. Auto-detects Bengali & English visual, formula, storyboard, and voice-edit requests.
 * 2. Generates Animated Formula & Study Whiteboards in 1–2s via Groq `llama-3.1-8b-instant` (or Gemini fallback).
 * 3. Multi-engine reliable image generator:
 *    Gemini 2.5 Flash Image -> Imagen 4 Fast -> Pollinations v2 (Flux & Turbo) -> Classic Pollinations fallback.
 */
class HoloCanvasEngine {

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(30, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .writeTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            .build()
    }

    private val groqClient by lazy { GroqChatClient(httpClient) }
    private val geminiRestClient by lazy { DirectGeminiRestClient(httpClient) }

    companion object {
        private const val PRIMARY_GEMINI_IMAGE_MODEL = "gemini-2.5-flash-image"
        private const val SECONDARY_IMAGEN_MODEL = "imagen-4.0-fast-generate-001"

        fun isWakePhrase(rawText: String): Boolean {
            val lower = rawText.trim().lowercase()
            if (lower.isBlank()) return false
            val wakePhrases = listOf(
                "hey jarvis", "hay jarvis", "hello jarvis", "hi jarvis", "ok jarvis",
                "jarvis", "jarvish", "jarbis", "jarpis", "jarves", "jarvez", "charvis", "zarvis",
                "হে জার্ভিস", "হে জারভিস", "হে জারবিস", "হে জারপিস", "হে জার্জিস", "হে সার্ভিস",
                "হে যার বীজ", "হে যার বিজ", "হে যারভিস", "হেই জার্ভিস", "হেই জারভিস", "হেই জারবিস",
                "হ্যালো জার্ভিস", "হ্যালো জারভিস", "হ্যালো জারবিস", "হ্যালো জার্জিস",
                "হাই জার্ভিস", "হাই জারভিস", "ওহে জার্ভিস", "ওহে জারভিস",
                "জার্ভিস", "জারভিস", "জারবিস", "জারপিস", "জার্জিস", "জার্ভিশ", "জারভিশ",
                "যার বীজ", "যার বিজ", "যারভিস", "জার্বেস", "জারভেস", "জার্ভেস"
            )
            return wakePhrases.any { lower.contains(it) }
        }

        fun stripWakePhrase(rawText: String): String {
            return rawText
                .replace(
                    Regex(
                        "(?i)\\b((?:hey|hay|hi|hello|ok|okay)\\s+)?(?:jarvis|jarvish|jarbis|jarpis|jarves|jarvez|charvis|zarvis)\\b|" +
                            "(?:হে|হেই|হ্যালো|হাই|ওহে|ওই)?\\s*(?:জার্ভিস|জারভিস|জারবিস|জারপিস|জার্জিস|জার্ভিশ|জারভিশ|জার্বেস|জারভেস|জার্ভেস|যার\\s*বীজ|যার\\s*বিজ|যারভিস|সার্ভিস)"
                    ),
                    ""
                )
                .replace(Regex("\\s+"), " ")
                .trim(' ', ',', '.', '!', '?', '।', ':', '-')
        }

        fun isCloseHologramCommand(rawText: String): Boolean {
            val lower = rawText.trim().lowercase()
            val closeCues = listOf(
                "বন্ধ করো", "বন্ধ কর", "হলোগ্রাম বন্ধ", "হলোগ্রাম সরাও", "ক্যানভাস বন্ধ",
                "হলো ক্যানভা বন্ধ", "ভালো ক্যানভা বন্ধ", "ক্যামেরা বন্ধ",
                "close hologram", "close holo", "hide hologram", "exit hologram", "dismiss hologram",
                "close canvas", "close projection", "turn off hologram", "close camera", "turn off camera"
            )
            return closeCues.any { lower.contains(it) }
        }

        fun isClearMediaCommand(rawText: String): Boolean {
            val lower = rawText.trim().lowercase()
            val clearCues = listOf(
                "ফটো মুছে", "ফটোটা মুছে", "ছবি মুছে", "ছবিটা মুছে",
                "ফটো রিমুভ", "ফটোটা রিমুভ", "ছবি রিমুভ", "ছবিটা রিমুভ",
                "ফটো ডিলিট", "ফটোটা ডিলিট", "ছবি ডিলিট", "ছবিটা ডিলিট",
                "ফটো সরাও", "ফটোটা সরাও", "ছবি সরাও", "ছবিটা সরাও",
                "অ্যানিমেশন মুছে", "অনিমেশন মুছে", "অ্যানিমেশন রিমুভ", "অ্যানিমেশন ডিলিট",
                "ভিডিও মুছে", "ভিডিওটা মুছে", "ভিডিও সরাও", "ইউটিউব বন্ধ",
                "মুছে ফেল", "মুছে দাও", "ক্লিয়ার কর", "ক্লিয়ার কর", "রিমুভ কর",
                "delete photo", "delete image", "delete picture", "remove photo", "remove image",
                "remove picture", "clear photo", "clear image", "clear canvas", "clear hologram",
                "erase photo", "erase image", "stop youtube", "close youtube"
            )
            return clearCues.any { lower.contains(it) }
        }

        private fun extractYouTubeQueryForCanvas(evalText: String): String {
            // If user pasted a direct YouTube link, keep it intact
            val urlMatch = Regex("(https?://\\S*(?:youtube\\.com|youtu\\.be)\\S*)", RegexOption.IGNORE_CASE)
                .find(evalText)?.groupValues?.getOrNull(1)
            if (!urlMatch.isNullOrBlank()) return urlMatch.trim()

            return evalText
                // Strip Holo-Canvas wrappers (Bangla & English, including common ASR spellings)
                .replace(
                    Regex(
                        "(?i)(?:inside\\s+|in\\s+|on\\s+)?(?:the\\s+)?(?:holo[-\\s]?canvas|hello\\s+canvas|canvas)|" +
                            "(?:হলো|হোলো|ভালো|হ্যালো|হল)\\s*ক্যানভাস(?:ের|ে|টা|টার|টি)?(?:\\s*(?:ভিতরে|ভেতরে|মধ্যে|তে|এ))?|" +
                            "ক্যানভাস(?:ের|ে|টা|টার)?(?:\\s*(?:ভিতরে|ভেতরে|মধ্যে|তে|এ))?|" +
                            "(?:হলো|হোলো|ভালো|হ্যালো)\\s*ক্যানভা(?:র|য়|য়|তে|য়)?(?:\\s*(?:ভিতরে|ভেতরে|মধ্যে))?"
                    ),
                    " "
                )
                // Strip YouTube mentions
                .replace(
                    Regex("(?i)\\b(?:on\\s+|in\\s+|from\\s+)?(?:youtube|yt)\\b|ইউটিউব(?:ের|ে|এ|টা|থেকে)?"),
                    " "
                )
                // Strip leading/trailing action verbs
                .replace(
                    Regex("(?i)^(?:please\\s+)?(?:open|launch|play|watch|search|show|start)\\s+"),
                    " "
                )
                .replace(
                    Regex("(?:^|\\s+)(?:প্লে\\s*করো|প্লে\\s*কর|পেলে\\s*করো|পেলে\\s*কর|চালাও|চালু\\s*করো|চালু\\s*কর|খোলো|খুলো|ওপেন\\s*করো|ওপেন\\s*কর|দেখাও|শোনাও|সার্চ\\s*করো|বাজাও)(?:\\s+|$)"),
                    " "
                )
                .replace(Regex("(?:^|\\s+)(?:এর\\s+ভিতরে|ভিতরে|ভেতরে|মধ্যে|থেকে|দিয়ে|দিয়ে|করে)(?:\\s+|$)"), " ")
                .replace(Regex("\\s+"), " ")
                .trim(' ', ',', '.', '?', '!', '।', ':', '-')
        }

        /**
         * High-priority voice/text interceptor checked BEFORE `CommandRouter.route` so natural Bengali/English
         * commands like "হে জার্ভিস এই জিনিসটার নাম কি?", "হলো ক্যানভা অন করে ক্যামেরা ডিটেক্ট কর",
         * "ক্যামেরাটা অন করো", "ফ্রন্ট ক্যামেরা দিয়ে ডিটেক্ট কর", or "ওটাকে ডিটেক্ট কর" open Mark-LVII's own
         * Holo-Canvas AR Vision Camera instead of launching the external system camera app.
         */
        fun detectDirectCameraOrHoloCommand(
            rawPrompt: String,
            isCanvasOpen: Boolean,
            isArCameraEnabled: Boolean,
            currentFacing: HoloCameraFacing
        ): HoloIntent? {
            val text = rawPrompt.trim()
            if (text.length < 2) return null

            if (isCanvasOpen && isClearMediaCommand(text)) {
                return HoloIntent.ClearMedia
            }

            if (isCanvasOpen && isCloseHologramCommand(text)) {
                return HoloIntent.CloseCanvas
            }

            val hadWake = isWakePhrase(text)
            val cleaned = if (hadWake) stripWakePhrase(text) else text
            val evalText = cleaned.ifBlank { text }
            val lower = evalText.lowercase()

            val mentionsHoloCanvas = listOf(
                "হলো ক্যানভা", "হলো ক্যানভাস", "ভালো ক্যানভা", "ভালো ক্যানভাস", "হ্যালো ক্যানভা",
                "হোলো ক্যানভা", "হোলো ক্যানভাস", "হল ক্যানভাস", "হল ক্যানভা", "ক্যানভা", "ক্যানভাস",
                "holo canvas", "holo-canvas", "holocanvas", "hello canvas"
            ).any { lower.contains(it) }

            val mentionsYouTube = listOf(
                "ইউটিউব", "youtube", "youtu.be"
            ).any { lower.contains(it) }

            val mentionsVideoOrSongPlayback = listOf(
                "গান", "ভিডিও", "মিউজিক", "প্লে", "পেলে", "চালাও", "বাজাও", "শোনাও",
                "song", "video", "music", "play", "watch"
            ).any { lower.contains(it) }

            // 0) Embedded Holo-Canvas YouTube Player (YouTube ONLY — never intercepts direct external "ইউটিউব খোলো" when canvas is closed!)
            // Triggers if:
            //   - User explicitly mentions Holo-Canvas + YouTube (even when Holo-Canvas is closed), OR
            //   - User explicitly mentions Holo-Canvas + song/video play (even when closed), OR
            //   - Holo-Canvas is ALREADY open and user mentions YouTube or pastes a YouTube link.
            val wantsYouTubeInCanvas = (mentionsHoloCanvas && (mentionsYouTube || mentionsVideoOrSongPlayback)) ||
                (isCanvasOpen && mentionsYouTube)
            if (wantsYouTubeInCanvas) {
                val ytQuery = extractYouTubeQueryForCanvas(evalText)
                return HoloIntent.PlayYouTubeInCanvas(query = ytQuery)
            }

            val mentionsFrontCamera = listOf(
                "ফ্রন্ট ক্যামেরা", "সামনের ক্যামেরা", "সেলফি ক্যামেরা", "সামনে ক্যামেরা",
                "front camera", "selfie camera", "front cam"
            ).any { lower.contains(it) }

            val mentionsBackCamera = listOf(
                "ব্যাক ক্যামেরা", "পিছনের ক্যামেরা", "পেছনের ক্যামেরা", "পিছনে ক্যামেরা", "পেছনে ক্যামেরা",
                "back camera", "rear camera", "back cam", "rear cam"
            ).any { lower.contains(it) }

            val mentionsAnyCamera = mentionsFrontCamera || mentionsBackCamera || listOf(
                "ক্যামেরা", "camera", "ar cam", "এআর ক্যামেরা"
            ).any { lower.contains(it) }

            val mentionsFlipCamera = listOf(
                "ক্যামেরা ঘোরা", "ক্যামেরা পাল্টা", "ক্যামেরা চেঞ্জ", "ক্যামেরা সুইচ",
                "flip camera", "switch camera", "rotate camera", "change camera"
            ).any { lower.contains(it) }

            val hasDeleteAsrTypo = lower.contains("ডিলিট কর") || lower.contains("ডিলিট করে")
            val mentionsDetectVerb = listOf(
                "ডিটেক্ট", "স্ক্যান", "শনাক্ত", "চিহ্নিত", "চেক কর", "দেখে বল", "দেখে বলো",
                "detect", "scan", "identify", "recognize", "analyse", "analyze", "inspect"
            ).any { lower.contains(it) } ||
                (hasDeleteAsrTypo && (mentionsAnyCamera || isArCameraEnabled || lower.contains("ওটা") || lower.contains("এটা") || lower.contains("জিনিস")))

            val mentionsObjectQuestion = listOf(
                "এই জিনিসটার নাম কি", "এই জিনিসটার নাম কী", "এই জিনিসটা কি", "এই জিনিসটা কী",
                "জিনিসটার নাম কি", "জিনিসটার নাম কী", "এটার নাম কি", "এটার নাম কী",
                "ওটার নাম কি", "ওটার নাম কী", "এটা কি জিনিস", "এটা কী জিনিস",
                "ওটা কি জিনিস", "ওটা কী জিনিস", "আমার হাতে কি", "আমার হাতে কী",
                "সামনে কি আছে", "সামনে কী আছে", "সামনের জিনিসটা", "এটা কি", "এটা কী",
                "ওটা কি", "ওটা কী", "কি জিনিস এটা", "কী জিনিস এটা",
                "what is this", "what's this", "whats this", "what is that", "what is in front",
                "what am i holding", "name of this object", "tell me about this object",
                "tell me what this is"
            ).any { lower.contains(it) }

            val mentionsOpenOrOn = listOf(
                "অন কর", "অন করে", "চালু কর", "চালু করে", "খোল", "খুলে", "ওপেন",
                "open", "start", "turn on", "enable", "launch", "activate", "show"
            ).any { lower.contains(it) }

            val requestedFacing: HoloCameraFacing? = when {
                mentionsFrontCamera -> HoloCameraFacing.FRONT
                mentionsBackCamera -> HoloCameraFacing.BACK
                else -> null
            }

            // A) Pure flip/switch camera command when AR camera is already active (or explicit front/back switch)
            if (isArCameraEnabled && (mentionsFlipCamera || ((mentionsFrontCamera || mentionsBackCamera) && !mentionsDetectVerb && !mentionsObjectQuestion))) {
                val nextFacing = requestedFacing ?: if (currentFacing == HoloCameraFacing.BACK) {
                    HoloCameraFacing.FRONT
                } else {
                    HoloCameraFacing.BACK
                }
                return HoloIntent.SwitchCameraFacing(nextFacing)
            }

            // B) Direct live object detection ("এই জিনিসটার নাম কি?", "ওটাকে ডিটেক্ট কর", "হলো ক্যানভা অন করে ক্যামেরা ডিটেক্ট কর")
            if (mentionsDetectVerb && (mentionsAnyCamera || mentionsHoloCanvas || mentionsObjectQuestion || isArCameraEnabled || isCanvasOpen || lower.contains("ওটা") || lower.contains("এটা") || lower.contains("সামনে") || lower.contains("হাতে"))) {
                return if (isArCameraEnabled && (requestedFacing == null || requestedFacing == currentFacing)) {
                    HoloIntent.DetectCameraNow(evalText)
                } else {
                    HoloIntent.OpenCameraAndDetect(
                        facing = requestedFacing ?: currentFacing,
                        autoDetect = true,
                        userQuestion = evalText
                    )
                }
            }

            if (mentionsObjectQuestion) {
                return if (isArCameraEnabled && (requestedFacing == null || requestedFacing == currentFacing)) {
                    HoloIntent.DetectCameraNow(evalText)
                } else {
                    HoloIntent.OpenCameraAndDetect(
                        facing = requestedFacing ?: HoloCameraFacing.BACK,
                        autoDetect = true,
                        userQuestion = evalText
                    )
                }
            }

            // C) Camera open command ("ক্যামেরাটা অন করো", "ক্যামেরাটা খোলো", "ফ্রন্ট ক্যামেরা অন করো", "হলো ক্যানভা ক্যামেরা অন করো")
            if (mentionsAnyCamera && (mentionsOpenOrOn || mentionsFrontCamera || mentionsBackCamera || mentionsHoloCanvas)) {
                return HoloIntent.OpenCameraAndDetect(
                    facing = requestedFacing ?: HoloCameraFacing.BACK,
                    autoDetect = false,
                    userQuestion = evalText
                )
            }

            // D) Explicit "হলো ক্যানভা অন করো / খোলো" without an image subject -> open Holo-Canvas armed!
            if (mentionsHoloCanvas && mentionsOpenOrOn && evalText.length <= 42) {
                return HoloIntent.WakeAndReady(evalText)
            }

            // E) Universal Photo / Image / Hologram creation request ("হে জার্ভিস ... ফটো তৈরি করে দাও", "মানুষের ফটো বানাও", "পাখির ছবি তৈরি কর")
            // Explicitly excludes sending/scheduling existing photos (e.g. "ছবি পাঠাও", "photo schedule") so Photo Scheduler stays intact!
            val isPhotoSendOrSchedule = listOf(
                "পাঠাও", "পাঠিয়ে", "পাঠিয়ে", "সেন্ড", "শিডিউল", "হোয়াটসঅ্যাপ", "হোয়াটসঅ্যাপ",
                "মেসেজ", "গ্যালারি", "send ", "schedule", "whatsapp", "email", "gallery"
            ).any { lower.contains(it) }

            val mentionsPhotoNoun = listOf(
                "ফটো", "ছবি", "পিকচার", "পিক ", "ইমেজ", "হলোগ্রাম", "মূর্তি", "মুর্তি", "দৃশ্য",
                "অ্যানিমেশন", "অনিমেশন", "এনিমেশন",
                "photo", "picture", "image", "pic of", "portrait", "hologram", "statue",
                "drawing", "sketch", "wallpaper", "animation", "animetion", "animasion", "animated"
            ).any { lower.contains(it) }

            val mentionsCreateOrShowVerb = listOf(
                "তৈরি", "বানা", "বানিয়ে", "বানিয়ে", "দেখাও", "দেখান", "আঁক", "এঁকে", "প্রজেক্ট", "জেনারেট",
                "দাও", "করো", "কর", "create", "make", "generate", "draw", "render", "show", "project", "visualize", "paint", "animate"
            ).any { lower.contains(it) }

            val isNonVisualSystemQuery = listOf(
                "সময়", "সময়", "তারিখ", "ব্যাটারি", "আবহাওয়া", "আবহাওয়া", "খবর", "নিউজ",
                "অ্যাপ", "রিমাইন্ডার", "নোটিফিকেশন", "কল কর", "ফোন কর", "গান চালা", "ভিডিও চালা",
                "ফ্ল্যাশলাইট", "টর্চ", "ভলিউম", "ওয়াইফাই", "ব্লুটুথ", "অ্যালার্ম"
            ).any { lower.contains(it) }

            if (!isPhotoSendOrSchedule && !isNonVisualSystemQuery && mentionsPhotoNoun && mentionsCreateOrShowVerb) {
                val hasMotionCue = listOf(
                    "অ্যানিমেশন", "অনিমেশন", "এনিমেশন", "এনিমেটেড", "অ্যানিমেটেড", "চলন্ত",
                    "animation", "animetion", "animasion", "animated", "animate", "storyboard",
                    "ছুটছে", "দৌড়াচ্ছে", "দৌড়াচ্ছে", "জল খাচ্ছে", "পানি খাচ্ছে", "খাচ্ছে",
                    "উড়ছে", "উড়ছে", "হাঁটছে", "সাঁতার কাটছে", "লাফাচ্ছে", "যুদ্ধ করছে",
                    "running", "chasing", "drinking", "flying", "swimming", "walking", "jumping", "fighting"
                ).any { lower.contains(it) }
                val style = when {
                    lower.contains("মূর্তি") || lower.contains("মুর্তি") || lower.contains("statue") -> HoloStyle.STATUE_3D
                    lower.contains("blueprint") || lower.contains("ব্লুপ্রিন্ট") -> HoloStyle.BLUEPRINT
                    lower.contains("হলোগ্রাম") || lower.contains("hologram") -> HoloStyle.BLUE_HOLOGRAM
                    lower.contains("4k") || lower.contains("realistic") || lower.contains("বাস্তব") ||
                        lower.contains("ফটো") || lower.contains("ছবি") || lower.contains("photo") || lower.contains("picture") -> HoloStyle.REALISTIC_4K
                    else -> null
                }
                return if (hasMotionCue) {
                    HoloIntent.MotionStoryboard(evalText, style)
                } else {
                    HoloIntent.SingleProjection(evalText, style)
                }
            }

            return null
        }

        /**
         * Classifies whether a user's spoken or typed prompt should automatically open, update, or close Holo-Canvas.
         */
        fun detectHoloIntent(
            rawPrompt: String,
            isCanvasOpen: Boolean,
            hasExistingVisual: Boolean,
            isArCameraEnabled: Boolean = false,
            currentFacing: HoloCameraFacing = HoloCameraFacing.BACK
        ): HoloIntent? {
            val text = rawPrompt.trim()
            if (text.length < 2) return null

            // First check direct Holo-Canvas / AR Camera / Object Detection voice commands
            detectDirectCameraOrHoloCommand(
                rawPrompt = text,
                isCanvasOpen = isCanvasOpen,
                isArCameraEnabled = isArCameraEnabled,
                currentFacing = currentFacing
            )?.let { return it }

            // Check if the utterance starts with or contains a wake phrase ("Hey Jarvis" / "হে জার্ভিস")
            val hadWakePhrase = isWakePhrase(text)
            val cleanedText = if (hadWakePhrase) stripWakePhrase(text) else text
            val evalText = cleanedText.ifBlank { text }
            val evalLower = evalText.lowercase()

            // Pure wake phrase ("Hey Jarvis" / "হে জার্ভিস") -> immediately morph center stage into armed Holo-Canvas!
            if (hadWakePhrase && cleanedText.length < 3) {
                return HoloIntent.WakeAndReady(text)
            }

            // 1. Follow-up visual edit when Holo-Canvas is ALREADY open with a generated image/storyboard
            // Only treat as an EDIT if the user explicitly asks to modify/add to the current image (NOT a fresh new photo!)
            if (isCanvasOpen && hasExistingVisual) {
                val explicitEditCues = listOf(
                    "পাশে", "যোগ কর", "বসিয়ে দাও", "বসিয়ে দাও", "লাগিয়ে দাও", "লাগিয়ে দাও",
                    "বদলে দাও", "পরিবর্তন", "পেছনে", "ব্যাকগ্রাউন্ড", "রং কর", "রঙ কর", "এডিট",
                    "add ", "put ", "beside", "next to", "change ", "replace ", "make it ",
                    "in the background", "turn it into", "edit "
                )
                val isNewPhotoRequest = listOf(
                    "ফটো", "ছবি", "পিকচার", "ইমেজ", "তৈরি কর", "তৈরি করে", "বানাও", "বানিয়ে", "বানিয়ে",
                    "photo", "picture", "image", "generate", "create a", "create an", "draw "
                ).any { evalLower.contains(it) }
                val formulaExclusion = evalLower.contains("সূত্র") || evalLower.contains("formula") || evalLower.contains("equation")
                if (!formulaExclusion && !isNewPhotoRequest && explicitEditCues.any { evalLower.contains(it) }) {
                    return HoloIntent.EditCurrentProjection(evalText)
                }
            }

            // 2. Formula / Math / Study Whiteboard trigger (Bangla + English) — instant, zero image API call!
            val hasMathExpr = Regex("""[a-zA-Z]\s*\^\s*\d|\([a-zA-Z0-9\s+\-]+\)\s*\^|a²|b²|x²|√|π|sin\(|cos\(|tan\(|log\(""").containsMatchIn(evalText)
            val formulaKeywords = listOf(
                "সূত্র", "ফর্মুলা", "সমীকরণ", "উপপাদ্য", "অংক", "অঙ্ক", "বীজগণিত", "জ্যামিতি",
                "ত্রিকোণমিতি", "বোর্ডে দেখাও", "হোয়াইটবোর্ড", "হোয়াইটবোর্ড", "পড়াশোনা", "পড়াশোনা",
                "formula", "equation", "theorem", "whiteboard", "study board", "derive ",
                "proof of", "pythagoras", "quadratic", "algebra", "calculus", "trigonometry",
                "newton's law", "ohm's law", "e=mc", "a+b", "a^2", "b^2"
            )
            val showVerb = listOf(
                "দেখাও", "বোঝাও", "লিখে দেখাও", "বোর্ডে", "ব্যাখ্যা", "প্রজেক্ট",
                "show", "explain", "display", "write", "solve", "project", "teach"
            ).any { evalLower.contains(it) }

            if ((hasMathExpr && (showVerb || formulaKeywords.any { evalLower.contains(it) })) ||
                formulaKeywords.any { evalLower.contains(it) && (showVerb || evalText.length <= 65) }
            ) {
                return HoloIntent.FormulaBoard(evalText)
            }

            // 3. Universal A-to-Z Visual Projection / Photo / Creature / Human / Bird / Object / Storyboard trigger
            val isPhotoSendOrSchedule = listOf(
                "পাঠাও", "পাঠিয়ে", "পাঠিয়ে", "সেন্ড", "শিডিউল", "হোয়াটসঅ্যাপ", "হোয়াটসঅ্যাপ",
                "মেসেজ", "গ্যালারি", "send ", "schedule", "whatsapp", "email", "gallery"
            ).any { evalLower.contains(it) }
            if (isPhotoSendOrSchedule) return null

            val isNonVisualSystemQuery = listOf(
                "সময়", "সময়", "তারিখ", "ব্যাটারি", "আবহাওয়া", "আবহাওয়া", "খবর", "নিউজ",
                "অ্যাপ", "রিমাইন্ডার", "নোটিফিকেশন", "মেসেজ", "কল কর", "ফোন কর", "গান", "ভিডিও",
                "ফ্ল্যাশলাইট", "টর্চ", "ভলিউম", "ওয়াইফাই", "ব্লুটুথ", "অ্যালার্ম", "কবিতা", "জোকস"
            ).any { evalLower.contains(it) }

            val explicitVisualTrigger = listOf(
                "ফটো", "ছবি", "পিকচার", "ইমেজ", "মূর্তি", "মুর্তি", "হলোগ্রাম", "হলোগ্রাফিক",
                "অ্যানিমেশন", "অনিমেশন", "এনিমেশন", "এনিমেটেড", "অ্যানিমেটেড", "চলন্ত",
                "প্রজেক্ট কর", "প্রজেকশন", "আঁকো", "আঁক ", "এঁকে দেখাও", "দৃশ্য দেখাও",
                "ব্লুপ্রিন্ট", "মডেল দেখাও", "৩ডি", "3d ", "জঙ্গলের প্রাণী", "বনের পশু", "বন্যপ্রাণী",
                "তৈরি করে দাও", "তৈরি করো", "তৈরি কর", "বানিয়ে দাও", "বানিয়ে দাও", "বানাও",
                "hologram", "holographic", "holo-canvas", "holo canvas", "project a ", "project an ",
                "statue", "sculpture", "blueprint", "photo", "picture", "portrait", "image of",
                "generate image", "generate a ", "create an image", "create a photo", "make a photo",
                "make a picture", "draw ", "show me a ", "show me an ", "show a ", "show an ",
                "visualize ", "render ", "storyboard", "animation", "animetion", "animasion",
                "animated", "animate", "forest animals", "wildlife"
            ).any { evalLower.contains(it) }

            val motionActionCues = listOf(
                "অ্যানিমেশন", "অনিমেশন", "এনিমেশন", "এনিমেটেড", "অ্যানিমেটেড", "চলন্ত",
                "animation", "animetion", "animasion", "animated", "animate",
                "ছুটছে", "দৌড়াচ্ছে", "দৌড়াচ্ছে", "জল খাচ্ছে", "পানি খাচ্ছে", "খাচ্ছে",
                "উড়ছে", "উড়ছে", "হাঁটছে", "সাঁতার কাটছে", "লাফাচ্ছে", "যুদ্ধ করছে", "হাঁকছে",
                "running", "chasing", "drinking", "flying", "swimming", "walking", "jumping",
                "fighting", "hunting", "dancing", "riding", "moving", "flowing", "sprinting",
                "storyboard", "story of", "scene where"
            )
            val hasMotionCue = motionActionCues.any { evalLower.contains(it) }

            // Universal "দেখাও / বানাও / তৈরি করে দাও" for ANY animal, bird, human, plant, or object in the world!
            val universalBengaliShow = !isNonVisualSystemQuery &&
                (evalLower.contains("দেখাও") || evalLower.contains("দেখান") ||
                    evalLower.contains("তৈরি কর") || evalLower.contains("বানাও") ||
                    evalLower.contains("বানিয়ে দাও") || evalLower.contains("বানিয়ে দাও")) &&
                evalText.length >= 5

            val vividBengaliStory = hasMotionCue && !isNonVisualSystemQuery && evalText.length >= 8

            if (isNonVisualSystemQuery || (!explicitVisualTrigger && !universalBengaliShow && !vividBengaliStory)) {
                return null
            }

            val preferredStyle = when {
                evalLower.contains("মূর্তি") || evalLower.contains("মুর্তি") || evalLower.contains("statue") || evalLower.contains("sculpture") ->
                    HoloStyle.STATUE_3D
                evalLower.contains("blueprint") || evalLower.contains("ব্লুপ্রিন্ট") || evalLower.contains("schematic") ->
                    HoloStyle.BLUEPRINT
                evalLower.contains("হলোগ্রাম") || evalLower.contains("hologram") ->
                    HoloStyle.BLUE_HOLOGRAM
                evalLower.contains("4k") || evalLower.contains("realistic") || evalLower.contains("বাস্তব") ||
                    evalLower.contains("ফটো") || evalLower.contains("ছবি") || evalLower.contains("photo") ||
                    evalLower.contains("picture") || evalLower.contains("মানুষ") ->
                    HoloStyle.REALISTIC_4K
                else -> null
            }

            return if (hasMotionCue) {
                HoloIntent.MotionStoryboard(evalText, preferredStyle)
            } else {
                HoloIntent.SingleProjection(evalText, preferredStyle)
            }
        }
    }

    /**
     * Universal A-to-Z Holo-Encyclopedia Generator:
     * Given ANY living creature, animal, bird, plant, object, machine, or non-living material
     * named in Bengali, Banglish, or English, returns structured A-to-Z details + natural spoken summary in ~1s.
     */
    suspend fun generateEntityDetails(
        subjectPrompt: String,
        settings: AssistantSettings,
        explicitGeminiKey: String = ""
    ): HoloEntityDetails = withContext(Dispatchers.IO) {
        val cleanedSubject = subjectPrompt.trim()
            .replace(
                Regex("(?i)\\b(animation|animetion|animated|video|motion|photo|picture|image|hologram|3d|4k|realistic|sketch|blueprint|statue)\\b"),
                ""
            )
            .replace(Regex("অ্যানিমেশন|অনিমেশন|ভিডিও|ফটো|ছবি|হলোগ্রাম|তৈরি\\s*কর[োে]?|বানাও|দেখাও"), "")
            .replace(Regex("\\s+"), " ")
            .trim()
            .ifBlank { subjectPrompt.trim() }

        val useEnglish = settings.languageMode == "EN" && subjectPrompt.none { it in '\u0980'..'\u09FF' }
        val langRule = if (useEnglish) {
            "Write ALL fields in crisp, clear English."
        } else {
            "Write ALL fields in concise, natural Bengali (বাংলা), addressing the user respectfully as 'স্যার' in spoken_summary."
        }

        val systemPrompt = """
            You are Mark-LVII (JARVIS) Holographic Encyclopedia Engine.
            Subject: "$cleanedSubject" (original query: "$subjectPrompt").
            $langRule
            Keep every field concise and factual so the complete JSON fits cleanly.
            Return ONLY a valid JSON object (no markdown fences, no commentary) with this exact schema:
            {
              "title": "Exact name of the subject (e.g. রয়্যাল বেঙ্গল টাইগার / স্মার্টফোন)",
              "category": "Short category tag (e.g. স্তন্যপায়ী প্রাণী • ইলেকট্রনিক যন্ত্র)",
              "short_description": "Crisp 1-2 sentence overview explaining what it is.",
              "features": [
                "Key feature 1",
                "Key feature 2",
                "Key feature 3"
              ],
              "uses_or_habitat": "Concise 1-2 sentences on its uses (কী কাজে ব্যবহৃত হয়) OR habitat, diet & role in nature.",
              "a_to_z_facts": [
                "Important fact 1",
                "Interesting unique fact 2"
              ],
              "spoken_summary": "Warm 2-3 sentence spoken explanation covering its name, main features, and uses/habitat with no markdown."
            }
        """.trimIndent()

        val groqKeys = settings.groqApiKeys.trim()
        val hasGroqKeys = GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()
        val directGeminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(
            explicitGeminiKey.ifBlank { settings.geminiApiKey.trim() }
        )
        val hasAnyKey = hasGroqKeys || directGeminiKey.isNotBlank()

        var rawJson: String? = null
        if (hasGroqKeys) {
            rawJson = runCatching {
                withTimeout(18_000L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        userPrompt = "Subject: $cleanedSubject",
                        temperature = 0.25f,
                        maxTokens = 1400
                    )
                }
            }.onFailure {
                Log.w(HOLO_TAG, "Groq encyclopedia attempt failed: ${it.message}")
            }.getOrNull()
        }

        if (!rawJson.isNullOrBlank()) {
            parseEntityDetailsJson(rawJson, cleanedSubject, fromLiveCamera = false)?.let {
                return@withContext it
            }
        }

        if (directGeminiKey.isNotBlank()) {
            for (model in listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-2.5-flash-lite")) {
                val geminiRaw = runCatching {
                    withTimeout(22_000L) {
                        geminiRestClient.generateContent(
                            apiKey = directGeminiKey,
                            model = model,
                            prompt = "$systemPrompt\n\nSubject: $cleanedSubject",
                            responseMimeType = "application/json",
                            temperature = 0.25f,
                            skipDebounce = true,
                            fastChatMode = false
                        ).text
                    }
                }.onFailure {
                    Log.w(HOLO_TAG, "Gemini encyclopedia ($model) failed: ${it.message}")
                }.getOrNull()

                if (!geminiRaw.isNullOrBlank()) {
                    parseEntityDetailsJson(geminiRaw, cleanedSubject, fromLiveCamera = false)?.let {
                        return@withContext it
                    }
                }
            }
        }

        // Lightweight plain-text retry when keys ARE active (zero JSON parsing failure risk)
        if (hasAnyKey) {
            val simplePrompt = if (useEnglish) {
                "Give a clear 3-sentence factual overview of \"$cleanedSubject\": what it is, its main features, and its uses or habitat."
            } else {
                "\"$cleanedSubject\" সম্পর্কে সহজ বাংলায় ৩টি বাক্যে তথ্য দিন: এটি কী, এর প্রধান বৈশিষ্ট্য এবং এর ব্যবহার বা বাসস্থান।"
            }
            val plainReply = if (hasGroqKeys) {
                runCatching {
                    withTimeout(14_000L) {
                        groqClient.generateChatReply(
                            rawApiKeys = groqKeys,
                            systemPrompt = "You are JARVIS. Reply directly in 3 concise factual sentences with no markdown.",
                            history = emptyList(),
                            userPrompt = simplePrompt,
                            temperature = 0.3f,
                            maxTokens = 700
                        )
                    }
                }.getOrNull()
            } else {
                null
            } ?: if (directGeminiKey.isNotBlank()) {
                runCatching {
                    withTimeout(16_000L) {
                        geminiRestClient.generateContent(
                            apiKey = directGeminiKey,
                            model = "gemini-2.5-flash",
                            prompt = simplePrompt,
                            temperature = 0.3f,
                            skipDebounce = true,
                            fastChatMode = false
                        ).text
                    }
                }.getOrNull()
            } else {
                null
            }

            val cleanPlain = plainReply?.trim().orEmpty()
            if (cleanPlain.length >= 20) {
                return@withContext HoloEntityDetails(
                    title = cleanedSubject.take(48),
                    category = if (useEnglish) "HOLO-ENCYCLOPEDIA" else "হলো এনসাইক্লোপিডিয়া",
                    shortDescription = cleanPlain,
                    features = if (useEnglish) {
                        listOf("Interactive 3D holographic projection", "Pinch to zoom and rotate in 3D")
                    } else {
                        listOf("ইন্টারঅ্যাক্টিভ ৩ডি হলোগ্রাফিক প্রজেকশন", "জুম ও ৩ডি রোটেট করে বিস্তারিত দেখা যাবে")
                    },
                    usesOrHabitat = "",
                    aToZFacts = emptyList(),
                    spokenSummary = cleanPlain,
                    fromLiveCamera = false
                )
            }
        }

        HoloEntityDetails(
            title = cleanedSubject.take(48),
            category = if (useEnglish) "HOLO-ENCYCLOPEDIA" else "হলো এনসাইক্লোপিডিয়া",
            shortDescription = if (useEnglish) {
                "Holographic projection and reference profile for $cleanedSubject."
            } else {
                "স্যার, '$cleanedSubject' এর হলোগ্রাফিক প্রজেকশন তৈরি করা হয়েছে।"
            },
            features = if (useEnglish) {
                listOf("Interactive 3D holographic projection", "Pinch to zoom and rotate in 3D")
            } else {
                listOf("ইন্টারঅ্যাক্টিভ ৩ডি হলোগ্রাফিক প্রজেকশন", "জুম ও ৩ডি রোটেট করে বিস্তারিত দেখা যাবে")
            },
            usesOrHabitat = when {
                !hasAnyKey && useEnglish -> "Connect a Gemini or Groq API key in Control tab for full A-to-Z facts."
                !hasAnyKey -> "সম্পূর্ণ এ টু জেড তথ্য পেতে Control ট্যাবে Gemini বা Groq API Key সক্রিয় রাখুন।"
                useEnglish -> "Network was temporarily slow while loading A-to-Z details. Try again in a moment."
                else -> "নেটওয়ার্ক সাময়িকভাবে ধীর থাকায় বিস্তারিত এ টু জেড তথ্য লোড হয়নি — আবার চেষ্টা করলে সম্পূর্ণ তথ্য দেখাবে।"
            },
            aToZFacts = emptyList(),
            spokenSummary = if (useEnglish) {
                "Sir, I have projected $cleanedSubject onto the Holo-Canvas."
            } else {
                "স্যার, $cleanedSubject এর হলোগ্রাম আপনার সামনে প্রজেক্ট করা হয়েছে।"
            },
            fromLiveCamera = false
        )
    }

    /**
     * Live AR Camera Vision Detector:
     * Analyzes a real-time CameraX frame via Gemini Vision and returns complete A-to-Z identification
     * (exact object/animal/creature name, category, features, exact uses — "কী কাজে ব্যবহৃত হয়",
     * A-to-Z facts, and natural spoken Bengali/English explanation).
     */
    suspend fun analyzeCameraFrame(
        bitmap: Bitmap,
        userQuestion: String,
        settings: AssistantSettings,
        explicitGeminiKey: String = ""
    ): HoloEntityDetails = withContext(Dispatchers.IO) {
        val useEnglish = settings.languageMode == "EN" && userQuestion.none { it in '\u0980'..'\u09FF' }
        val directGeminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(
            explicitGeminiKey.ifBlank { settings.geminiApiKey.trim() }
        )
        if (directGeminiKey.isBlank()) {
            throw IllegalStateException(
                if (useEnglish) {
                    "Please save your Gemini API key in Control tab to enable live camera object detection."
                } else {
                    "লাইভ ক্যামেরা অবজেক্ট ডিটেকশনের জন্য Control ট্যাবে আপনার Gemini API Key সেভ করুন স্যার।"
                }
            )
        }

        val langRule = if (useEnglish) {
            "Write ALL fields in natural, clear English."
        } else {
            "Write ALL fields in crisp, natural Bengali (বাংলা), addressing the user respectfully as 'স্যার' in spoken_summary."
        }

        val questionHint = userQuestion.trim().ifBlank {
            if (useEnglish) "Identify the main object, creature, or thing in front of the camera and explain everything A to Z."
            else "ক্যামেরার সামনে থাকা মূল জিনিস বা প্রাণীর নাম কী, বৈশিষ্ট্য কী, কী কাজে ব্যবহৃত হয় এবং এ টু জেড সবকিছু বলো।"
        }

        val visionPrompt = """
            You are Mark-LVII (JARVIS) Live AR Vision Object Detector.
            Look carefully at the main subject in the center or foreground of this live camera frame.
            Identify ANY object, gadget, tool, everyday item, non-living material, plant, animal, bird, insect, food, or scene accurately.
            User request: "$questionHint"
            $langRule
            Return ONLY valid JSON (no markdown fences) with this exact schema:
            {
              "title": "Exact clear name of the detected object/creature/thing",
              "category": "Category label (e.g. ইলেকট্রনিক ডিভাইস • গৃহস্থালি বস্তু • প্রাণী • পাখি • উদ্ভিদ • জড় পদার্থ)",
              "short_description": "Clear 1-2 sentence identification of exactly what is seen in the camera frame.",
              "features": [
                "Visible feature / material / build / key trait 1",
                "Visible feature / capability 2",
                "Key characteristic 3",
                "Additional notable trait 4"
              ],
              "uses_or_habitat": "Clear explanation of EXACTLY what this thing is used for (কী কাজে ব্যবহৃত হয়) or how it works / where it lives.",
              "a_to_z_facts": [
                "Practical A-to-Z fact or how to use/care for it 1",
                "Scientific, historical, or technical fact 2",
                "Interesting extra detail 3"
              ],
              "spoken_summary": "Warm, direct 3-4 sentence spoken Bengali (or English if requested) answer starting with what the object is, its key features, what it is used for, and an interesting detail so JARVIS speaks it immediately."
            }
        """.trimIndent()

        val resp = withTimeout(18_000L) {
            geminiRestClient.generateContent(
                apiKey = directGeminiKey,
                model = "gemini-2.5-flash-lite",
                prompt = visionPrompt,
                bitmaps = listOf(bitmap),
                responseMimeType = "application/json",
                temperature = 0.35f,
                skipDebounce = true,
                fastChatMode = false
            )
        }

        parseEntityDetailsJson(resp.text, userQuestion, fromLiveCamera = true)
            ?: HoloEntityDetails(
                title = if (useEnglish) "Detected Subject" else "ডিটেক্ট করা বস্তু",
                category = "LIVE AR VISION",
                shortDescription = resp.text.trim().take(240),
                features = emptyList(),
                usesOrHabitat = "",
                aToZFacts = emptyList(),
                spokenSummary = resp.text.trim().take(360).ifBlank {
                    if (useEnglish) "Sir, I scanned the camera view."
                    else "স্যার, ক্যামেরার দৃশ্যটি স্ক্যান করা হয়েছে।"
                },
                fromLiveCamera = true
            )
    }

    private fun parseEntityDetailsJson(
        raw: String,
        fallbackTitle: String,
        fromLiveCamera: Boolean
    ): HoloEntityDetails? {
        val cleaned = raw.trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        if (cleaned.isBlank()) return null

        // 1. Primary: Strict JSON extraction
        val parsedStrict = try {
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start >= 0 && end > start) {
                val obj = JSONObject(cleaned.substring(start, end + 1))

                val title = obj.optString("title", "").trim().ifBlank { fallbackTitle.take(44) }
                val category = obj.optString("category", "").trim()
                    .ifBlank { if (fromLiveCamera) "LIVE AR SCAN" else "হলো এনসাইক্লোপিডিয়া" }
                val shortDesc = obj.optString("short_description", "").trim()
                    .ifBlank { obj.optString("description", "").trim() }

                fun extractStringList(key: String): List<String> {
                    val arr = obj.optJSONArray(key) ?: return emptyList()
                    return buildList {
                        for (i in 0 until arr.length()) {
                            val item = arr.optString(i, "").trim()
                            if (item.isNotBlank()) add(item)
                        }
                    }
                }

                val features = extractStringList("features")
                val usesOrHabitat = obj.optString("uses_or_habitat", "").trim()
                    .ifBlank { obj.optString("uses", "").trim() }
                val aToZFacts = extractStringList("a_to_z_facts")
                val spoken = obj.optString("spoken_summary", "").trim()
                    .ifBlank {
                        buildString {
                            append("স্যার, এটি হলো $title। ")
                            if (shortDesc.isNotBlank()) append("$shortDesc ")
                            if (usesOrHabitat.isNotBlank()) append(usesOrHabitat)
                        }.trim()
                    }

                if (shortDesc.isNotBlank() || usesOrHabitat.isNotBlank() || features.isNotEmpty()) {
                    HoloEntityDetails(
                        title = title,
                        category = category,
                        shortDescription = shortDesc,
                        features = features,
                        usesOrHabitat = usesOrHabitat,
                        aToZFacts = aToZFacts,
                        spokenSummary = spoken,
                        fromLiveCamera = fromLiveCamera
                    )
                } else null
            } else null
        } catch (e: Exception) {
            Log.w(HOLO_TAG, "Strict JSON parse failed, trying resilient field extractor: ${e.message}")
            null
        }
        if (parsedStrict != null) return parsedStrict

        // 2. Resilient fallback: Recover fields from partially truncated JSON so valid AI content is NEVER wasted!
        fun extractJsonStringField(key: String): String {
            val regex = Regex("\"$key\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
            return regex.find(cleaned)?.groupValues?.getOrNull(1)
                ?.replace("\\n", " ")
                ?.replace("\\\"", "\"")
                ?.trim()
                .orEmpty()
        }

        fun extractJsonArrayField(key: String): List<String> {
            val block = Regex("\"$key\"\\s*:\\s*\\[(.*?)(?:\\]|$)").find(cleaned)?.groupValues?.getOrNull(1)
                ?: return emptyList()
            return Regex("\"((?:\\\\.|[^\"\\\\])*)\"").findAll(block)
                .map { it.groupValues[1].replace("\\\"", "\"").trim() }
                .filter { it.length >= 2 }
                .toList()
        }

        val recoveredShort = extractJsonStringField("short_description").ifBlank { extractJsonStringField("description") }
        val recoveredUses = extractJsonStringField("uses_or_habitat").ifBlank { extractJsonStringField("uses") }
        val recoveredFeatures = extractJsonArrayField("features")
        val recoveredFacts = extractJsonArrayField("a_to_z_facts")

        if (recoveredShort.isNotBlank() || recoveredUses.isNotBlank() || recoveredFeatures.isNotEmpty()) {
            val recoveredTitle = extractJsonStringField("title").ifBlank { fallbackTitle.take(44) }
            val recoveredCategory = extractJsonStringField("category")
                .ifBlank { if (fromLiveCamera) "LIVE AR SCAN" else "হলো এনসাইক্লোপিডিয়া" }
            val recoveredSpoken = extractJsonStringField("spoken_summary").ifBlank {
                buildString {
                    append("স্যার, এটি হলো $recoveredTitle। ")
                    if (recoveredShort.isNotBlank()) append("$recoveredShort ")
                    if (recoveredUses.isNotBlank()) append(recoveredUses)
                }.trim()
            }
            return HoloEntityDetails(
                title = recoveredTitle,
                category = recoveredCategory,
                shortDescription = recoveredShort,
                features = recoveredFeatures,
                usesOrHabitat = recoveredUses,
                aToZFacts = recoveredFacts,
                spokenSummary = recoveredSpoken,
                fromLiveCamera = fromLiveCamera
            )
        }

        // 3. Plain-text fallback if model ignored JSON format and replied in natural prose
        if (!cleaned.startsWith("{") && cleaned.length >= 30) {
            return HoloEntityDetails(
                title = fallbackTitle.take(44),
                category = if (fromLiveCamera) "LIVE AR SCAN" else "হলো এনসাইক্লোপিডিয়া",
                shortDescription = cleaned.take(400),
                features = emptyList(),
                usesOrHabitat = "",
                aToZFacts = emptyList(),
                spokenSummary = cleaned.take(360),
                fromLiveCamera = fromLiveCamera
            )
        }

        return null
    }

    /**
     * Generates an animated glowing Formula & Study Whiteboard in 1–2s using Groq `llama-3.1-8b-instant`
     * (with instant Gemini fallback). Always produces crisp step-by-step display lines + natural Bengali explanation.
     */
    suspend fun generateFormulaBoard(
        userPrompt: String,
        settings: AssistantSettings
    ): HoloFormulaBoard = withContext(Dispatchers.IO) {
        val systemPrompt = """
            You are Mark-LVII (JARVIS) Holographic Study Whiteboard Engine.
            Return ONLY valid JSON (no markdown fences, no commentary) with this exact schema:
            {
              "title": "Short crisp title (e.g. a² + b² এর সূত্র)",
              "subtitle": "Topic category (e.g. বীজগণিত • Algebraic Identity)",
              "lines": [
                "Main Formula: a² + b² = (a + b)² − 2ab",
                "Alternate Form: a² + b² = (a − b)² + 2ab",
                "Derivation: (a + b)² = a² + 2ab + b²  ⇒  a² + b² = (a + b)² − 2ab",
                "Example: a = 3, b = 4 ⇒ 3² + 4² = 9 + 16 = 25"
              ],
              "explanation_bn": "Warm, clear 2–3 sentence explanation in natural Bengali (বাংলা) addressing the user respectfully as 'স্যার' so JARVIS can read it aloud while the whiteboard animates."
            }
            Rules:
            - Include 4 to 6 clean, visually clear lines using proper Unicode math symbols (², ³, √, ×, ÷, ±, ⇒, π, θ).
            - Keep each line concise so it looks sharp on a futuristic holographic whiteboard.
            - explanation_bn MUST be warm, easy-to-understand Bengali (বাংলা) without raw markdown symbols.
        """.trimIndent()

        val groqKeys = settings.groqApiKeys.trim()
        val directGeminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(settings.geminiApiKey.trim())

        var rawJson: String? = null
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            rawJson = runCatching {
                withTimeout(16_000L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        userPrompt = userPrompt,
                        temperature = 0.25f,
                        maxTokens = 1200
                    )
                }
            }.getOrNull()
        }

        if (rawJson.isNullOrBlank() && directGeminiKey.isNotBlank()) {
            for (model in listOf("gemini-2.5-flash", "gemini-2.0-flash", "gemini-2.5-flash-lite")) {
                rawJson = runCatching {
                    withTimeout(20_000L) {
                        geminiRestClient.generateContent(
                            apiKey = directGeminiKey,
                            model = model,
                            prompt = "$systemPrompt\n\nUser request: $userPrompt",
                            responseMimeType = "application/json",
                            temperature = 0.25f,
                            skipDebounce = true,
                            fastChatMode = false
                        ).text
                    }
                }.getOrNull()
                if (!rawJson.isNullOrBlank()) break
            }
        }

        if (!rawJson.isNullOrBlank()) {
            parseFormulaBoardJson(rawJson, userPrompt)?.let { return@withContext it }
        }

        // Instant mathematical fallback if network/keys are temporarily unavailable
        buildLocalFormulaFallback(userPrompt)
    }

    /**
     * Breaks a moving scene / story request (e.g. "একটা বাঘ জঙ্গলের দিকে ছুটছে আর নদীতে জল খাচ্ছে")
     * into 3 sequential English visual prompts + Bengali frame captions in ~1s.
     */
    suspend fun planStoryboardScenes(
        userPrompt: String,
        settings: AssistantSettings
    ): List<Pair<String, String>> = withContext(Dispatchers.IO) {
        val systemPrompt = """
            You are a literal visual storyboard director.
            Break the user's moving action/animation/story description into EXACTLY 3 sequential visual storyboard frames.
            STRICT RULES:
            - Depict ONLY the exact animal, dinosaur, bird, person, object, or scene requested by the user.
            - NEVER add Iron Man, superhero suits, robots, or unrelated sci-fi characters unless explicitly requested.
            - Keep the exact same subject, environment, and visual continuity across all 3 frames.
            Return ONLY a valid JSON object:
            {
              "frames": [
                { "prompt_en": "Detailed vivid English visual description of frame 1", "caption_bn": "সংক্ষিপ্ত বাংলা ক্যাপশন (৫-৮ শব্দ)" },
                { "prompt_en": "Detailed vivid English visual description of frame 2", "caption_bn": "সংক্ষিপ্ত বাংলা ক্যাপশন (৫-৮ শব্দ)" },
                { "prompt_en": "Detailed vivid English visual description of frame 3", "caption_bn": "সংক্ষিপ্ত বাংলা ক্যাপশন (৫-৮ শব্দ)" }
              ]
            }
        """.trimIndent()

        val groqKeys = settings.groqApiKeys.trim()
        val directGeminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(settings.geminiApiKey.trim())

        var rawJson: String? = null
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            rawJson = runCatching {
                withTimeout(8_000L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        userPrompt = userPrompt,
                        temperature = 0.35f
                    )
                }
            }.getOrNull()
        }

        if (rawJson.isNullOrBlank() && directGeminiKey.isNotBlank()) {
            for (model in listOf("gemini-2.5-flash", "gemini-2.0-flash")) {
                rawJson = runCatching {
                    withTimeout(12_000L) {
                        geminiRestClient.generateContent(
                            apiKey = directGeminiKey,
                            model = model,
                            prompt = "$systemPrompt\n\nScene request: $userPrompt",
                            responseMimeType = "application/json",
                            temperature = 0.35f,
                            skipDebounce = true,
                            fastChatMode = true
                        ).text
                    }
                }.getOrNull()
                if (!rawJson.isNullOrBlank()) break
            }
        }

        if (!rawJson.isNullOrBlank()) {
            val parsed = parseStoryboardPlan(rawJson)
            if (parsed.size >= 2) return@withContext parsed.take(3)
        }

        // Translate subject cleanly to English FIRST so fallback storyboard frames NEVER send raw Bengali or wrong subject!
        val enSubject = translateVisualPromptToEnglish(rawPrompt = userPrompt, settings = settings)
        listOf(
            "Opening wide cinematic shot of $enSubject in natural environment" to "দৃশ্য ১ • সূচনা",
            "Dynamic mid-action close-up shot of $enSubject moving vividly" to "দৃশ্য ২ • চলমান মুহূর্ত",
            "Dramatic final cinematic shot of $enSubject in golden lighting" to "দৃশ্য ৩ • সমাপ্তি"
        )
    }

    /**
     * Translates/refines a user prompt (often in Bengali) into a crisp, literal, 100%-accurate English image prompt
     * so the exact creature, animal, dinosaur, bird, human, or object requested is ALWAYS rendered faithfully.
     */
    suspend fun translateVisualPromptToEnglish(
        rawPrompt: String,
        editInstruction: String? = null,
        settings: AssistantSettings
    ): String = withContext(Dispatchers.IO) {
        val cleanedSubject = stripVisualCommandFillers(rawPrompt)
        val hasNonAscii = cleanedSubject.any { it.code > 127 } || (editInstruction?.any { it.code > 127 } == true)
        if (!hasNonAscii && editInstruction.isNullOrBlank()) {
            return@withContext cleanedSubject.ifBlank { rawPrompt.trim() }
        }

        val combined = if (!editInstruction.isNullOrBlank()) {
            "Original subject: $cleanedSubject\nUser edit to apply: $editInstruction\nWrite ONE short, literal, accurate English image prompt combining the original subject with the edit. Return ONLY the English prompt."
        } else {
            "Translate the EXACT subject from this Bengali/English request into ONE short, literal, vivid English image prompt.\n" +
                "STRICT RULES:\n" +
                "- Depict ONLY the exact animal, dinosaur, bird, person, object, or scene requested.\n" +
                "- NEVER substitute a different animal (e.g. dinosaur must be dinosaur, tiger must be Bengal tiger).\n" +
                "- NEVER add Iron Man, superhero armor, robots, or sci-fi characters unless explicitly requested.\n" +
                "- Strip Bengali request verbs like 'ফটো তৈরি করে দাও', 'ছবি বানাও', 'অ্যানিমেশন বানাও'.\n" +
                "- Return ONLY the English visual prompt sentence with no quotes or explanation.\n" +
                "Request: $cleanedSubject"
        }

        val groqKeys = settings.groqApiKeys.trim()
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            val fast = runCatching {
                withTimeout(8_000L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = "You are a literal Bengali-to-English visual prompt translator for an image generator. Output ONLY the exact English description of the requested subject (animal, dinosaur, bird, human, object, scene). Never invent unrelated characters or Iron Man.",
                        history = emptyList(),
                        userPrompt = combined,
                        temperature = 0.15f
                    )
                }
            }.getOrNull()?.trim()?.trim('"', '\'', ' ')
            if (!fast.isNullOrBlank() && fast.none { it in '\u0980'..'\u09FF' }) {
                return@withContext fast
            }
        }

        val directKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(settings.geminiApiKey.trim())
        if (directKey.isNotBlank()) {
            for (model in listOf("gemini-2.5-flash", "gemini-2.0-flash")) {
                val gem = runCatching {
                    withTimeout(10_000L) {
                        geminiRestClient.generateContent(
                            apiKey = directKey,
                            model = model,
                            prompt = combined,
                            temperature = 0.15f,
                            skipDebounce = true,
                            fastChatMode = true
                        ).text.trim().trim('"', '\'', ' ')
                    }
                }.getOrNull()
                if (!gem.isNullOrBlank() && gem.none { it in '\u0980'..'\u09FF' }) {
                    return@withContext gem
                }
            }
        }

        // Rich offline Bengali -> English visual subject dictionary fallback so Pollinations/Imagen ALWAYS gets the exact subject!
        val mergedRaw = if (!editInstruction.isNullOrBlank()) "$cleanedSubject $editInstruction" else cleanedSubject
        return@withContext translateBengaliVisualFallback(mergedRaw)
    }

    private fun stripVisualCommandFillers(raw: String): String {
        val noWake = stripWakePhrase(raw)
        return noWake
            .replace(
                Regex(
                    "(?:ফটোটা|ফটো|ছবিটা|ছবি|পিকচার|ইমেজ|অ্যানিমেশন|অনিমেশন|এনিমেশন|হলোগ্রাম)?\\s*(?:তৈরি\\s*করে\\s*দাও|তৈরি\\s*করো|তৈরি\\s*কর|তৈরি\\s*করতে|বানিয়ে\\s*দাও|বানিয়ে\\s*দাও|বানাও|দেখাও|দেখান|প্রজেক্ট\\s*করো|প্রজেক্ট\\s*কর|আঁকো|এঁকে\\s*দাও)"
                ),
                " "
            )
            .replace(Regex("^(?:একটা|একটি|আমাকে|আমার\\s*জন্য|প্লিজ)\\s+"), "")
            .replace(Regex("(?i)\\b(?:create|make|generate|draw|show me|show|render|animate)\\s+(?:a|an|the)?\\s*(?:photo|picture|image|animation|hologram)?\\s*(?:of)?\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim(' ', ',', '.', '।', '?', '!', ':', '-')
            .ifBlank { noWake.trim() }
    }

    private fun translateBengaliVisualFallback(raw: String): String {
        // Ordered longest/most-specific phrases first so e.g. "ডাইনোসর" or "জলহস্তী" matches cleanly before shorter stems
        val dict = linkedMapOf(
            // Prehistoric & Reptiles
            "টি-রেক্স" to "massive Tyrannosaurus rex dinosaur in prehistoric jungle",
            "টি রেক্স" to "massive Tyrannosaurus rex dinosaur in prehistoric jungle",
            "ডাইনোসরের" to "realistic majestic Tyrannosaurus rex dinosaur in prehistoric landscape",
            "ডাইনোসর" to "realistic majestic Tyrannosaurus rex dinosaur in prehistoric landscape",
            "কুমিরের" to "realistic crocodile beside a river",
            "কুমির" to "realistic crocodile beside a river",
            "অজগর" to "giant python snake in tropical forest",
            "কোবরা" to "king cobra snake",
            "সাপের" to "realistic wild snake",
            "সাপ" to "realistic wild snake",
            "কচ্ছপ" to "realistic green sea turtle",
            "ব্যাঙ" to "vibrant green tree frog",
            "গিরগিটি" to "colorful chameleon lizard",
            "টিকটিকি" to "gecko lizard",
            // Big Cats & Wild Mammals
            "রয়্যাল বেঙ্গল টাইগার" to "majestic Royal Bengal tiger with vivid orange and black stripes",
            "রয়্যাল বেঙ্গল টাইগার" to "majestic Royal Bengal tiger with vivid orange and black stripes",
            "বাঘের" to "majestic Royal Bengal tiger with orange and black stripes",
            "বাঘ" to "majestic Royal Bengal tiger with orange and black stripes",
            "চিতাবাঘ" to "sleek spotted leopard",
            "চিতা" to "fast spotted cheetah",
            "সিংহের" to "majestic African lion with full golden mane",
            "সিংহ" to "majestic African lion with full golden mane",
            "হাতির" to "giant majestic elephant with tusks",
            "হাতি" to "giant majestic elephant with tusks",
            "জিরাফ" to "tall spotted giraffe in savanna",
            "জেব্রা" to "black and white striped zebra",
            "গণ্ডার" to "armored rhinoceros in wild grassland",
            "গন্ডার" to "armored rhinoceros in wild grassland",
            "জলহস্তী" to "giant hippopotamus in river water",
            "ভাল্লুক" to "large brown grizzly bear",
            "ভালুক" to "large brown grizzly bear",
            "পান্ডা" to "cute giant black and white panda eating bamboo",
            "নেকড়ে" to "wild grey wolf",
            "নেকড়ে" to "wild grey wolf",
            "শিয়াল" to "clever orange wild fox",
            "শিয়াল" to "clever orange wild fox",
            "গরিলা" to "powerful silverback gorilla in jungle",
            "শিম্পাঞ্জি" to "chimpanzee in rainforest",
            "বানর" to "playful monkey on a tree branch",
            "ক্যাঙ্গারু" to "kangaroo in Australian outback",
            "উটপাখি" to "tall ostrich bird",
            "উট" to "desert camel on golden sand dunes",
            "হরিণ" to "graceful spotted deer in forest",
            "ঘোড়া" to "majestic running horse",
            "ঘোড়া" to "majestic running horse",
            "গাধা" to "cute grey donkey",
            "গরু" to "healthy domestic cow in green meadow",
            "মহিষ" to "water buffalo",
            "ছাগল" to "white goat on green hillside",
            "ভেড়া" to "fluffy white sheep in pasture",
            "ভেড়া" to "fluffy white sheep in pasture",
            "খরগোশ" to "fluffy cute white rabbit",
            "কাঠবিড়ালি" to "cute squirrel holding a nut",
            "কাঠবিড়ালি" to "cute squirrel holding a nut",
            "ইঁদুর" to "small cute mouse",
            "বাদুড়" to "flying bat at twilight",
            "বাদুড়" to "flying bat at twilight",
            "কুকুর" to "friendly golden retriever dog",
            "বিড়াল" to "cute fluffy cat",
            "বিড়াল" to "cute fluffy cat",
            // Aquatic & Marine Life
            "নীল তিমি" to "giant blue whale swimming in deep ocean",
            "তিমি" to "giant humpback whale in deep ocean",
            "ডলফিন" to "playful dolphin leaping out of blue ocean water",
            "হাঙর" to "great white shark swimming underwater",
            "হাঙ্গর" to "great white shark swimming underwater",
            "অক্টোপাস" to "colorful octopus underwater",
            "কাঁকড়া" to "red crab on sandy beach",
            "কাঁকড়া" to "red crab on sandy beach",
            "চিংড়ি" to "fresh prawn shrimp",
            "চিংড়ি" to "fresh prawn shrimp",
            "মাছরাঙা" to "vibrant blue kingfisher bird",
            "মাছ" to "colorful tropical fish swimming in clear water",
            // Birds & Insects
            "ঈগল" to "majestic golden eagle soaring in the sky",
            "ময়ূর" to "magnificent peacock displaying vibrant iridescent tail feathers",
            "ময়ূর" to "magnificent peacock displaying vibrant iridescent tail feathers",
            "টিয়া" to "bright green parrot bird",
            "টিয়া" to "bright green parrot bird",
            "কবুতর" to "graceful white pigeon dove",
            "প্যাঁচা" to "wise horned owl perched on branch",
            "পেঁচা" to "wise horned owl perched on branch",
            "পেঙ্গুইন" to "emperor penguin on Antarctic ice",
            "হাঁস" to "white swan duck swimming on calm pond",
            "মুরগি" to "colorful rooster chicken on farm",
            "কাক" to "black crow perched on branch",
            "চড়ুই" to "small cute sparrow bird",
            "চড়ুই" to "small cute sparrow bird",
            "বক" to "white egret heron wading in water",
            "দোয়েল" to "oriental magpie-robin bird",
            "দোয়েল" to "oriental magpie-robin bird",
            "পাখি" to "colorful wild bird perched on branch",
            "প্রজাপতি" to "vibrant colorful monarch butterfly on flower",
            "মৌমাছি" to "honeybee pollinating a yellow flower",
            "মাকড়সা" to "detailed orb-weaver spider on web",
            "মাকড়সা" to "detailed orb-weaver spider on web",
            "পিঁপড়ে" to "macro close-up of an ant",
            "পিঁপড়ে" to "macro close-up of an ant",
            "ফড়িং" to "iridescent dragonfly",
            "ফড়িং" to "iridescent dragonfly",
            // Mythical
            "ড্রাগন" to "majestic fire-breathing fantasy dragon with wings",
            "ইউনিকর্ন" to "magical white unicorn with glowing horn",
            "ফিনিক্স" to "blazing golden phoenix bird rising with fiery wings",
            // Humans & Professions
            "মহাকাশচারী" to "astronaut in detailed white spacesuit floating in space",
            "সৈনিক" to "brave soldier portrait",
            "ডাক্তার" to "friendly medical doctor in white coat",
            "শিশু" to "smiling cute young child portrait",
            "বাচ্চা" to "smiling cute young child portrait",
            "বৃদ্ধ" to "wise elderly person warm portrait",
            "মেয়ে" to "natural portrait of a smiling young woman",
            "মেয়ে" to "natural portrait of a smiling young woman",
            "ছেলে" to "natural portrait of a smiling young man",
            "মানুষ" to "realistic human portrait",
            // Nature & Cosmos
            "জলপ্রপাত" to "majestic cascading waterfall in lush forest",
            "জল খাচ্ছে" to "drinking clear water",
            "পানি খাচ্ছে" to "drinking clear water",
            "নদীতে" to "at a sparkling natural river",
            "নদী" to "sparkling natural river",
            "জঙ্গলের" to "lush green tropical jungle",
            "জঙ্গল" to "lush green tropical jungle",
            "বন" to "deep sunlit forest",
            "পাহাড়" to "majestic snow-capped mountains",
            "পাহাড়" to "majestic snow-capped mountains",
            "সমুদ্র" to "deep blue ocean waves at sunset",
            "আকাশে" to "in a dramatic blue sky",
            "আকাশ" to "dramatic starry night sky",
            "চাঁদ" to "glowing detailed full moon",
            "সূর্য" to "golden glowing sun",
            "গোলাপ" to "blooming red rose flower with morning dew",
            "পদ্ম" to "pink lotus flower blooming on pond",
            "ফুল" to "vibrant blooming garden flowers",
            "গাছ" to "lush ancient banyan tree",
            "মহাকাশ" to "deep outer space colorful galaxy nebula",
            "গ্রহ" to "detailed Saturn planet with rings in deep space",
            "পৃথিবী" to "planet Earth glowing blue from outer space",
            // Vehicles, Tech & Architecture
            "হেলিকপ্টার" to "modern helicopter flying in sky",
            "রকেট" to "space rocket launching with bright flames",
            "বিমান" to "commercial jet airplane flying above clouds",
            "জাহাজ" to "grand ship sailing on ocean",
            "ট্রেন" to "modern high-speed train",
            "বাস" to "modern city bus on road",
            "গাড়ি" to "sleek modern sports car",
            "গাড়ি" to "sleek modern sports car",
            "বাইক" to "modern sports motorcycle",
            "সাইকেল" to "modern mountain bicycle",
            "মোবাইল" to "sleek modern smartphone on dark desk",
            "ল্যাপটপ" to "modern sleek laptop computer",
            "কম্পিউটার" to "modern desktop computer setup",
            "ঘড়ি" to "luxury analog wristwatch macro shot",
            "ঘড়ি" to "luxury analog wristwatch macro shot",
            "রোবট" to "modern white humanoid AI robot",
            "আয়রন ম্যান" to "Iron Man red and gold armored suit",
            "আয়রন ম্যান" to "Iron Man red and gold armored suit",
            "তাজমহল" to "Taj Mahal white marble monument in golden sunset light",
            "মন্দির" to "ornate traditional Indian temple architecture",
            "মসজিদ" to "grand ornate mosque with domes at twilight",
            "বাড়ি" to "beautiful modern house with garden",
            "বাড়ি" to "beautiful modern house with garden",
            "ঘর" to "cozy countryside cottage",
            "ফুটবল" to "classic soccer football on green stadium grass",
            "ক্রিকেট" to "cricket bat and red leather ball on stadium pitch",
            "বই" to "open hardcover book on wooden table",
            "কলম" to "elegant fountain pen on notebook",
            "মূর্তি" to "intricate 3D marble sculpture statue",
            "মুর্তি" to "intricate 3D marble sculpture statue",
            // Colors & Motion
            "লাল" to "crimson red",
            "নীল" to "bright blue",
            "সবুজ" to "emerald green",
            "হলুদ" to "bright yellow",
            "সোনালী" to "shining golden",
            "সোনালি" to "shining golden",
            "কালো" to "jet black",
            "সাদা" to "pure white",
            "ছুটছে" to "running dynamically in motion",
            "দৌড়াচ্ছে" to "running fast in action",
            "দৌড়াচ্ছে" to "running fast in action",
            "উড়ছে" to "flying gracefully through the sky",
            "উড়ছে" to "flying gracefully through the sky",
            "সাঁতার কাটছে" to "swimming gracefully in water",
            "লাফাচ্ছে" to "leaping dynamically mid-air",
            "হাঁটছে" to "walking naturally"
        )
        val matched = mutableListOf<String>()
        var remaining = raw
        for ((bn, en) in dict) {
            if (remaining.contains(bn)) {
                matched.add(en)
                remaining = remaining.replace(bn, " ")
            }
        }
        val asciiWords = raw.replace(Regex("[^a-zA-Z0-9\\s,.-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
        return buildString {
            if (matched.isNotEmpty()) append(matched.distinct().joinToString(", "))
            if (asciiWords.length >= 2) {
                if (isNotEmpty()) append(", ")
                append(asciiWords)
            }
            // NEVER fall back to "futuristic sci-fi hologram" (which biases image models to draw Iron Man!)
            if (isEmpty()) append(raw.trim().ifBlank { "detailed natural wildlife photography" })
        }
    }

    /**
     * Multi-engine HTTP-402-proof guaranteed image generator for Holo-Canvas:
     * 1) Gemini Native Image Models (`gemini-2.5-flash-image`, `gemini-2.0-flash-exp-image-generation`, `gemini-2.0-flash-preview-image-generation`)
     * 2) Google Imagen Models (`imagen-4.0-fast-generate-001`, `imagen-3.0-generate-002`)
     * 3) Fast Pollinations Fallback with instant HTTP 402/403 short-circuit per host
     * 4) Free Open-Media High-Res Photography via Wikipedia REST + Wikimedia Commons API + HoloStyle GPU Shader
     * 5) Procedural On-Device Holographic 3D Synthesizer (100% zero-failure guarantee — never fails with HTTP 402)
     */
    suspend fun generateHologramBitmap(
        apiKey: String,
        englishScenePrompt: String,
        style: HoloStyle,
        referenceBitmapForEdit: Bitmap? = null,
        editInstructionEn: String? = null,
        maxDim: Int = 512
    ): Bitmap = withContext(Dispatchers.IO) {
        val safeMaxDim = maxDim.coerceIn(256, 512)
        val baseScene = if (referenceBitmapForEdit != null && !editInstructionEn.isNullOrBlank()) {
            editInstructionEn.trim()
        } else {
            englishScenePrompt.trim()
        }.ifBlank { "detailed natural photograph" }

        val styledPrompt = if (referenceBitmapForEdit != null && !editInstructionEn.isNullOrBlank()) {
            "Edit this image accurately: $baseScene. Keep the exact requested subject consistent and render in this style: ${style.promptDirective}. No watermark, no unrelated characters."
        } else {
            "Create a high-accuracy image strictly depicting: $baseScene. Visual style: ${style.promptDirective}. Depict ONLY $baseScene accurately, centered composition, no watermark, no text clutter."
        }

        // Tier 1 & Tier 2: Gemini Native Image + Imagen Predict with automatic multi-key rotation on HTTP 429 / 403
        val candidateGeminiKeys = com.example.core.ai.GeminiKeyRotator.acquireCandidateOrder(apiKey)
        if (candidateGeminiKeys.isNotEmpty()) {
            val geminiImageModels = listOf(
                PRIMARY_GEMINI_IMAGE_MODEL,
                "gemini-2.0-flash-exp-image-generation",
                "gemini-2.0-flash-preview-image-generation"
            )
            for (currentKey in candidateGeminiKeys) {
                var rotateToNextKey = false
                for (modelName in geminiImageModels) {
                    try {
                        val bmp = callGeminiGenerateImageModel(
                            apiKey = currentKey,
                            modelName = modelName,
                            prompt = styledPrompt,
                            referenceBitmap = referenceBitmapForEdit,
                            maxDim = safeMaxDim
                        )
                        if (bmp != null && !bmp.isRecycled) {
                            com.example.core.ai.GeminiKeyRotator.markKeySuccess(currentKey)
                            return@withContext bmp
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (httpErr: GeminiImageHttpException) {
                        Log.w(HOLO_TAG, "Gemini $modelName skipped (HTTP ${httpErr.httpCode}: ${httpErr.message})")
                        if (com.example.core.ai.GeminiKeyRotator.isRotatableHttpCode(httpErr.httpCode)) {
                            com.example.core.ai.GeminiKeyRotator.markKeyCooldown(
                                key = currentKey,
                                httpCode = httpErr.httpCode,
                                reason = httpErr.message.orEmpty()
                            )
                            rotateToNextKey = true
                            break
                        }
                    } catch (t: Throwable) {
                        Log.w(HOLO_TAG, "Gemini $modelName skipped (${t.message})")
                    }
                }
                if (rotateToNextKey) continue

                // Tier 2: Google Imagen Predict Ladder on the same active Gemini key
                val imagenModels = listOf(
                    SECONDARY_IMAGEN_MODEL,
                    "imagen-3.0-generate-002"
                )
                for (imagenModel in imagenModels) {
                    try {
                        val bmp = callImagenPredictModel(
                            apiKey = currentKey,
                            modelName = imagenModel,
                            prompt = styledPrompt,
                            maxDim = safeMaxDim
                        )
                        if (bmp != null && !bmp.isRecycled) {
                            com.example.core.ai.GeminiKeyRotator.markKeySuccess(currentKey)
                            return@withContext bmp
                        }
                    } catch (e: CancellationException) {
                        throw e
                    } catch (httpErr: GeminiImageHttpException) {
                        Log.w(HOLO_TAG, "Imagen $imagenModel skipped (HTTP ${httpErr.httpCode}: ${httpErr.message})")
                        if (com.example.core.ai.GeminiKeyRotator.isRotatableHttpCode(httpErr.httpCode)) {
                            com.example.core.ai.GeminiKeyRotator.markKeyCooldown(
                                key = currentKey,
                                httpCode = httpErr.httpCode,
                                reason = httpErr.message.orEmpty()
                            )
                            break
                        }
                    } catch (t: Throwable) {
                        Log.w(HOLO_TAG, "Imagen $imagenModel skipped (${t.message})")
                    }
                }
            }
        }

        // Tier 3: Free Pollinations Probing with fast HTTP 402/403 host short-circuit
        val cleanPrompt = "$baseScene, ${style.promptDirective}, accurate depiction, sharp focus, no watermark"
            .replace("\n", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(260)

        val encoded = URLEncoder.encode(cleanPrompt, "UTF-8").replace("+", "%20")
        val seedBase = Random.nextInt(10_000, 999_999)
        val pollinationsAttempts = listOf(
            "legacy" to "$POLLINATIONS_LEGACY_IMAGE_BASE/$encoded?width=$safeMaxDim&height=$safeMaxDim&nologo=true&seed=$seedBase",
            "legacy" to "$POLLINATIONS_LEGACY_IMAGE_BASE/$encoded?model=turbo&width=$safeMaxDim&height=$safeMaxDim&nologo=true&seed=${seedBase + 1}",
            "v2" to "$POLLINATIONS_V2_IMAGE_BASE/$encoded?model=flux&width=$safeMaxDim&height=$safeMaxDim&nologo=true&seed=${seedBase + 2}"
        )
        val blockedHosts = mutableSetOf<String>()
        for ((hostTag, url) in pollinationsAttempts) {
            if (hostTag in blockedHosts) continue
            try {
                val bmp = fetchImageBitmapFromUrl(url, maxDim = safeMaxDim)
                if (bmp != null && !bmp.isRecycled) return@withContext bmp
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                val msg = t.message.orEmpty()
                if (msg.contains("402") || msg.contains("403") || msg.contains("429")) {
                    blockedHosts.add(hostTag)
                }
                Log.w(HOLO_TAG, "Pollinations ($hostTag) skipped: $msg")
            }
        }

        // Tier 4: Real High-Res Open Media (Wikipedia REST + Wikimedia Commons — 100% Free, Never HTTP 402!)
        try {
            val wikiBmp = fetchOpenMediaSubjectBitmap(baseScene, maxDim = safeMaxDim)
            if (wikiBmp != null && !wikiBmp.isRecycled) {
                return@withContext applyHoloStyleFilter(wikiBmp, style)
            }
        } catch (e: CancellationException) {
            throw e
        } catch (t: Throwable) {
            Log.w(HOLO_TAG, "Open-media visual fallback skipped: ${t.message}")
        }

        // Tier 4b: If user was editing an existing bitmap, apply requested style directly to the reference bitmap
        if (referenceBitmapForEdit != null && !referenceBitmapForEdit.isRecycled) {
            runCatching {
                return@withContext applyHoloStyleFilter(referenceBitmapForEdit, style)
            }
        }

        // Tier 5: Guaranteed On-Device Procedural Holographic Projection (Zero HTTP 402 failure ever!)
        synthesizeProceduralHologramBitmap(
            subjectLabel = baseScene,
            style = style,
            sizePx = safeMaxDim
        )
    }

    /**
     * Synthesizes a 4-frame smooth kinetic animation sequence from a single hero bitmap so
     * Holo-Canvas animations ALWAYS run smoothly with cinematic pan, zoom, parallax & glowing
     * energy trails — even if external AI image APIs hit HTTP 402/429 limits!
     */
    fun synthesizeKineticAnimationFrames(
        heroBitmap: Bitmap,
        captions: List<String>,
        style: HoloStyle,
        targetSize: Int = 384
    ): List<Pair<Bitmap, String>> {
        if (heroBitmap.isRecycled) return emptyList()
        val outSize = targetSize.coerceIn(256, 448)
        val defaultCaptions = listOf(
            "দৃশ্য ১ • হলোগ্রাফিক সূচনা",
            "দৃশ্য ২ • ডায়নামিক অ্যাকশন মোশন",
            "দৃশ্য ৩ • ক্লোজ-আপ ফোকাস",
            "দৃশ্য ৪ • এনার্জি ফিনালে"
        )

        // 4 distinct camera keyframes: (zoom, panXFrac, panYFrac, tiltDeg, accentGlowAlpha)
        data class MotionKey(val zoom: Float, val panX: Float, val panY: Float, val tilt: Float, val glow: Float)
        val keys = listOf(
            MotionKey(1.04f, -0.06f, 0.02f, -1.6f, 0.14f),
            MotionKey(1.18f, 0.05f, -0.03f, 1.4f, 0.24f),
            MotionKey(1.30f, -0.03f, -0.04f, -0.9f, 0.30f),
            MotionKey(1.12f, 0.07f, 0.03f, 1.8f, 0.20f)
        )

        val accentColor = when (style) {
            HoloStyle.BLUE_HOLOGRAM -> Color.argb(255, 0, 229, 255)
            HoloStyle.BLUEPRINT -> Color.argb(255, 64, 196, 255)
            HoloStyle.STATUE_3D -> Color.argb(255, 255, 213, 102)
            HoloStyle.REALISTIC_4K -> Color.argb(255, 56, 232, 255)
        }

        val frames = mutableListOf<Pair<Bitmap, String>>()
        for (i in keys.indices) {
            val k = keys[i]
            val caption = captions.getOrNull(i)?.takeIf { it.isNotBlank() } ?: defaultCaptions[i]
            val frameBmp = Bitmap.createBitmap(outSize, outSize, Bitmap.Config.ARGB_8888)
            val canvas = Canvas(frameBmp)
            canvas.drawColor(Color.rgb(3, 11, 22))

            val srcW = heroBitmap.width.toFloat().coerceAtLeast(1f)
            val srcH = heroBitmap.height.toFloat().coerceAtLeast(1f)
            val baseScale = maxOf(outSize / srcW, outSize / srcH) * k.zoom
            val matrix = Matrix().apply {
                postTranslate(-srcW * 0.5f, -srcH * 0.5f)
                postScale(baseScale, baseScale)
                postRotate(k.tilt)
                postTranslate(
                    outSize * (0.5f + k.panX),
                    outSize * (0.5f + k.panY)
                )
            }
            val imgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
            canvas.drawBitmap(heroBitmap, matrix, imgPaint)

            // Dynamic cinematic light-sweep & holographic motion streaks per frame
            val sweepCenterX = outSize * (0.18f + i * 0.22f)
            val sweepCenterY = outSize * (0.28f + (i % 2) * 0.32f)
            val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                shader = RadialGradient(
                    sweepCenterX,
                    sweepCenterY,
                    outSize * 0.58f,
                    intArrayOf(
                        Color.argb((k.glow * 155).toInt().coerceIn(18, 90), Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor)),
                        Color.TRANSPARENT
                    ),
                    floatArrayOf(0f, 1f),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, 0f, outSize.toFloat(), outSize.toFloat(), glowPaint)

            // Subtle rising energy sparks so every storyboard step visibly sparkles in motion
            val sparkPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.argb(175, Color.red(accentColor), Color.green(accentColor), Color.blue(accentColor))
            }
            for (p in 0 until 8) {
                val sx = outSize * (((p * 37 + i * 19) % 86 + 7) / 100f)
                val sy = outSize * (((92 - (p * 13 + i * 17) % 76)) / 100f)
                val r = 1.6f + (p % 3) * 1.1f
                canvas.drawCircle(sx, sy, r, sparkPaint)
            }

            // Delicate bottom vignette for crisp caption legibility
            val vigPaint = Paint().apply {
                shader = LinearGradient(
                    0f, outSize * 0.72f, 0f, outSize.toFloat(),
                    Color.TRANSPARENT, Color.argb(145, 2, 10, 20),
                    Shader.TileMode.CLAMP
                )
            }
            canvas.drawRect(0f, outSize * 0.72f, outSize.toFloat(), outSize.toFloat(), vigPaint)

            frames.add(frameBmp to caption)
        }
        return frames
    }

    /**
     * Fetches a crisp, real high-resolution image for ANY animal, creature, landmark, planet, vehicle,
     * plant, or object from Wikipedia REST Summary / Search API & Wikimedia Commons (100% free, zero 402!).
     */
    private fun fetchOpenMediaSubjectBitmap(rawEnglishScene: String, maxDim: Int): Bitmap? {
        val searchCandidates = buildCanonicalSearchQueries(rawEnglishScene)
        val wikiUa = "MarkLVIIHoloCanvas/1.0 (https://github.com/android; educational-hud)"

        for (query in searchCandidates) {
            // 1. Direct Wikipedia REST Page Summary (fastest, returns iconic main subject photo!)
            val slug = URLEncoder.encode(query.replace(" ", "_"), "UTF-8")
            val summaryUrl = "https://en.wikipedia.org/api/rest_v1/page/summary/$slug"
            val summaryImgUrl = runCatching {
                val req = Request.Builder()
                    .url(summaryUrl)
                    .header("User-Agent", wikiUa)
                    .header("Accept", "application/json")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.code != 200) return@use null
                    val obj = JSONObject(resp.body?.string().orEmpty())
                    val thumb = obj.optJSONObject("thumbnail")?.optString("source", "").orEmpty()
                    val orig = obj.optJSONObject("originalimage")?.optString("source", "").orEmpty()
                    thumb.ifBlank { orig }.takeIf { it.startsWith("http") && !it.endsWith(".svg", ignoreCase = true) }
                }
            }.getOrNull()

            if (!summaryImgUrl.isNullOrBlank()) {
                val bmp = runCatching { fetchImageBitmapFromUrl(summaryImgUrl, maxDim = maxDim) }.getOrNull()
                if (bmp != null && !bmp.isRecycled) return bmp
            }

            // 2. Wikipedia Search PageImages (handles descriptive prompts like "Royal Bengal tiger running in jungle")
            val encQuery = URLEncoder.encode(query, "UTF-8")
            val searchUrl = "https://en.wikipedia.org/w/api.php?action=query&generator=search&gsrsearch=$encQuery&gsrlimit=5&prop=pageimages&piprop=thumbnail&pithumbsize=640&format=json"
            val wikiSearchUrls = runCatching {
                val req = Request.Builder()
                    .url(searchUrl)
                    .header("User-Agent", wikiUa)
                    .header("Accept", "application/json")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.code != 200) return@use emptyList<String>()
                    val pages = JSONObject(resp.body?.string().orEmpty())
                        .optJSONObject("query")
                        ?.optJSONObject("pages") ?: return@use emptyList<String>()
                    val found = mutableListOf<Pair<Int, String>>()
                    val keys = pages.keys()
                    while (keys.hasNext()) {
                        val page = pages.optJSONObject(keys.next()) ?: continue
                        val idx = page.optInt("index", 99)
                        val src = page.optJSONObject("thumbnail")?.optString("source", "").orEmpty()
                        if (src.startsWith("http") && !src.contains(".svg", ignoreCase = true)) {
                            found.add(idx to src)
                        }
                    }
                    found.sortedBy { it.first }.map { it.second }
                }
            }.getOrDefault(emptyList())

            for (imgUrl in wikiSearchUrls) {
                val bmp = runCatching { fetchImageBitmapFromUrl(imgUrl, maxDim = maxDim) }.getOrNull()
                if (bmp != null && !bmp.isRecycled) return bmp
            }

            // 3. Wikimedia Commons Direct Media Search (millions of crisp wildlife/science/art images)
            val commonsUrl = "https://commons.wikimedia.org/w/api.php?action=query&generator=search&gsrnamespace=6&gsrsearch=$encQuery&gsrlimit=6&prop=imageinfo&iiprop=url|mime&iiurlwidth=640&format=json"
            val commonsImgs = runCatching {
                val req = Request.Builder()
                    .url(commonsUrl)
                    .header("User-Agent", wikiUa)
                    .header("Accept", "application/json")
                    .get()
                    .build()
                httpClient.newCall(req).execute().use { resp ->
                    if (resp.code != 200) return@use emptyList<String>()
                    val pages = JSONObject(resp.body?.string().orEmpty())
                        .optJSONObject("query")
                        ?.optJSONObject("pages") ?: return@use emptyList<String>()
                    val found = mutableListOf<Pair<Int, String>>()
                    val keys = pages.keys()
                    while (keys.hasNext()) {
                        val page = pages.optJSONObject(keys.next()) ?: continue
                        val idx = page.optInt("index", 99)
                        val infoArr = page.optJSONArray("imageinfo") ?: continue
                        val info = infoArr.optJSONObject(0) ?: continue
                        val mime = info.optString("mime", "").lowercase()
                        if (mime == "image/jpeg" || mime == "image/png" || mime == "image/webp") {
                            val thumb = info.optString("thumburl", "").ifBlank { info.optString("url", "") }
                            if (thumb.startsWith("http")) found.add(idx to thumb)
                        }
                    }
                    found.sortedBy { it.first }.map { it.second }
                }
            }.getOrDefault(emptyList())

            for (imgUrl in commonsImgs) {
                val bmp = runCatching { fetchImageBitmapFromUrl(imgUrl, maxDim = maxDim) }.getOrNull()
                if (bmp != null && !bmp.isRecycled) return bmp
            }
        }
        return null
    }

    private fun buildCanonicalSearchQueries(rawEnglishScene: String): List<String> {
        val cleaned = rawEnglishScene
            .replace(
                Regex("(?i)\\b(opening|wide|cinematic|shot|dynamic|mid-action|close-up|dramatic|final|closing|realistic|majestic|vivid|beautiful|high-accuracy|detailed|natural|wildlife|photography|photo|picture|image|animation|animetion|animated|hologram|holographic|3d|4k|statue|blueprint|in|of|the|a|an|with|and|on|at|to|from|moving|running|walking|flying|swimming|jumping|drinking|golden|lighting|environment|stripes|orange|black|full|mane)\\b"),
                " "
            )
            .replace(Regex("[^a-zA-Z0-9\\s-]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

        val list = linkedSetOf<String>()
        val lower = rawEnglishScene.lowercase()
        // High-precision iconic aliases for instant Wikipedia exact hits
        when {
            lower.contains("bengal tiger") || lower.contains("tiger") -> {
                list.add("Bengal tiger")
                list.add("Tiger")
            }
            lower.contains("tyrannosaurus") || lower.contains("t-rex") || lower.contains("dinosaur") -> {
                list.add("Tyrannosaurus")
                list.add("Dinosaur")
            }
            lower.contains("lion") -> list.add("Lion")
            lower.contains("elephant") -> list.add("Asian elephant")
            lower.contains("peacock") -> list.add("Indian peafowl")
            lower.contains("iron man") -> list.add("Iron Man")
            lower.contains("taj mahal") -> list.add("Taj Mahal")
        }
        if (cleaned.isNotBlank()) {
            list.add(cleaned)
            val words = cleaned.split(" ").filter { it.length >= 3 }
            if (words.size >= 2) list.add(words.take(2).joinToString(" "))
            if (words.isNotEmpty()) list.add(words.first())
        }
        if (list.isEmpty()) list.add("Bengal tiger")
        return list.take(4)
    }

    /**
     * Applies crisp on-device HoloStyle visual shaders (`BLUE_HOLOGRAM`, `STATUE_3D`, `BLUEPRINT`, `REALISTIC_4K`)
     * so fetched real imagery matches the user's selected Holo-Canvas style seamlessly.
     */
    private fun applyHoloStyleFilter(source: Bitmap, style: HoloStyle): Bitmap {
        if (source.isRecycled) return source
        if (style == HoloStyle.REALISTIC_4K) return source

        val out = Bitmap.createBitmap(source.width, source.height, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(out)
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)

        when (style) {
            HoloStyle.BLUE_HOLOGRAM -> {
                val cm = ColorMatrix(
                    floatArrayOf(
                        0.15f, 0.20f, 0.10f, 0f, 0f,
                        0.25f, 0.72f, 0.40f, 0f, 18f,
                        0.30f, 0.55f, 0.98f, 0f, 45f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                paint.colorFilter = ColorMatrixColorFilter(cm)
                canvas.drawBitmap(source, 0f, 0f, paint)
                // Holographic scanlines
                val linePaint = Paint().apply {
                    color = Color.argb(42, 0, 229, 255)
                    strokeWidth = 1.2f
                }
                var y = 0f
                while (y < out.height) {
                    canvas.drawLine(0f, y, out.width.toFloat(), y, linePaint)
                    y += 5f
                }
            }
            HoloStyle.BLUEPRINT -> {
                val cm = ColorMatrix(
                    floatArrayOf(
                        0.12f, 0.16f, 0.12f, 0f, 8f,
                        0.22f, 0.45f, 0.35f, 0f, 36f,
                        0.35f, 0.55f, 0.85f, 0f, 88f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                paint.colorFilter = ColorMatrixColorFilter(cm)
                canvas.drawBitmap(source, 0f, 0f, paint)
                // Crisp CAD blueprint grid overlay
                val gridPaint = Paint().apply {
                    color = Color.argb(46, 128, 222, 255)
                    strokeWidth = 1f
                }
                val step = (out.width / 12f).coerceAtLeast(24f)
                var gx = step
                while (gx < out.width) {
                    canvas.drawLine(gx, 0f, gx, out.height.toFloat(), gridPaint)
                    gx += step
                }
                var gy = step
                while (gy < out.height) {
                    canvas.drawLine(0f, gy, out.width.toFloat(), gy, gridPaint)
                    gy += step
                }
            }
            HoloStyle.STATUE_3D -> {
                val cm = ColorMatrix().apply { setSaturation(0.22f) }
                val warmTint = ColorMatrix(
                    floatArrayOf(
                        1.14f, 0f, 0f, 0f, 14f,
                        0f, 1.04f, 0f, 0f, 8f,
                        0f, 0f, 0.88f, 0f, 0f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
                cm.postConcat(warmTint)
                paint.colorFilter = ColorMatrixColorFilter(cm)
                canvas.drawBitmap(source, 0f, 0f, paint)
            }
            HoloStyle.REALISTIC_4K -> canvas.drawBitmap(source, 0f, 0f, paint)
        }
        if (out !== source) {
            runCatching { source.recycle() }
        }
        return out
    }

    /**
     * Ultimate offline/fallback procedural Holographic 3D Projection synthesizer so Holo-Canvas
     * always displays a crisp glowing projection instead of an HTTP 402 red error wall.
     */
    private fun synthesizeProceduralHologramBitmap(
        subjectLabel: String,
        style: HoloStyle,
        sizePx: Int = 448
    ): Bitmap {
        val sz = sizePx.coerceIn(256, 512)
        val bmp = Bitmap.createBitmap(sz, sz, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(bmp)
        val cx = sz * 0.5f
        val cy = sz * 0.48f

        val bgPaint = Paint().apply {
            shader = RadialGradient(
                cx, cy, sz * 0.72f,
                intArrayOf(Color.rgb(9, 44, 72), Color.rgb(4, 16, 30), Color.rgb(1, 6, 14)),
                floatArrayOf(0f, 0.55f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, 0f, sz.toFloat(), sz.toFloat(), bgPaint)

        val primary = when (style) {
            HoloStyle.STATUE_3D -> Color.rgb(255, 206, 98)
            HoloStyle.BLUEPRINT -> Color.rgb(79, 195, 247)
            else -> Color.rgb(0, 229, 255)
        }

        // Holographic concentric orbital rings
        val ringPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.style = Paint.Style.STROKE
            color = Color.argb(175, Color.red(primary), Color.green(primary), Color.blue(primary))
            strokeWidth = 2.4f
        }
        canvas.drawCircle(cx, cy, sz * 0.34f, ringPaint)
        ringPaint.strokeWidth = 1.4f
        ringPaint.color = Color.argb(110, Color.red(primary), Color.green(primary), Color.blue(primary))
        canvas.drawCircle(cx, cy, sz * 0.25f, ringPaint)
        canvas.drawOval(RectF(cx - sz * 0.38f, cy - sz * 0.14f, cx + sz * 0.38f, cy + sz * 0.14f), ringPaint)
        canvas.drawOval(RectF(cx - sz * 0.14f, cy - sz * 0.38f, cx + sz * 0.14f, cy + sz * 0.38f), ringPaint)

        // Luminous core glow
        val corePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            shader = RadialGradient(
                cx, cy, sz * 0.22f,
                intArrayOf(Color.argb(180, 255, 255, 255), Color.argb(135, Color.red(primary), Color.green(primary), Color.blue(primary)), Color.TRANSPARENT),
                floatArrayOf(0f, 0.45f, 1f),
                Shader.TileMode.CLAMP
            )
        }
        canvas.drawCircle(cx, cy, sz * 0.22f, corePaint)

        // Crisp centered subject title
        val titlePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.WHITE
            textSize = sz * 0.062f
            textAlign = Paint.Align.CENTER
            isFakeBoldText = true
        }
        val cleanTitle = subjectLabel.trim().take(28).uppercase()
        canvas.drawText(cleanTitle, cx, cy + sz * 0.02f, titlePaint)

        val subPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = Color.argb(210, Color.red(primary), Color.green(primary), Color.blue(primary))
            textSize = sz * 0.036f
            textAlign = Paint.Align.CENTER
        }
        canvas.drawText("HOLO-PROJECTION ACTIVE • ${style.label.uppercase()}", cx, sz * 0.87f, subPaint)
        return bmp
    }

    private fun callGeminiGenerateImageModel(
        apiKey: String,
        modelName: String,
        prompt: String,
        referenceBitmap: Bitmap?,
        maxDim: Int = 512
    ): Bitmap? {
        val parts = JSONArray().apply {
            put(JSONObject().put("text", prompt))
            if (referenceBitmap != null && !referenceBitmap.isRecycled) {
                val jpeg = compressBitmapToJpeg(referenceBitmap)
                val b64 = Base64.encodeToString(jpeg, Base64.NO_WRAP)
                put(
                    JSONObject().put(
                        "inlineData",
                        JSONObject()
                            .put("mimeType", "image/jpeg")
                            .put("data", b64)
                    )
                )
            }
        }

        val payload = JSONObject().apply {
            put(
                "contents",
                JSONArray().put(
                    JSONObject()
                        .put("role", "user")
                        .put("parts", parts)
                )
            )
            put(
                "generationConfig",
                JSONObject().put(
                    "responseModalities",
                    JSONArray().put("IMAGE").put("TEXT")
                )
            )
        }.toString()

        val req = Request.Builder()
            .url("$GEMINI_API_BASE/$modelName:generateContent?key=$apiKey")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code != 200) {
                val msg = extractError(raw)
                throw GeminiImageHttpException(resp.code, "Gemini Image ($modelName) HTTP ${resp.code}: $msg")
            }

            val root = JSONObject(raw)
            val candidates = root.optJSONArray("candidates") ?: return null
            for (c in 0 until candidates.length()) {
                val partsArr = candidates.optJSONObject(c)
                    ?.optJSONObject("content")
                    ?.optJSONArray("parts") ?: continue
                for (p in 0 until partsArr.length()) {
                    val partObj = partsArr.optJSONObject(p) ?: continue
                    val inlineObj = partObj.optJSONObject("inlineData") ?: partObj.optJSONObject("inline_data") ?: continue
                    val b64 = inlineObj.optString("data", "")
                    if (b64.isNotBlank()) {
                        val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: continue
                        val decoded = decodeSampledSafeBitmap(bytes, maxDim = maxDim)
                        if (decoded != null && !decoded.isRecycled) return decoded
                    }
                }
            }
            return null
        }
    }

    private fun callImagenPredictModel(
        apiKey: String,
        modelName: String,
        prompt: String,
        maxDim: Int = 512
    ): Bitmap? {
        val payload = JSONObject().apply {
            put("instances", JSONArray().put(JSONObject().put("prompt", prompt)))
            put(
                "parameters",
                JSONObject()
                    .put("sampleCount", 1)
                    .put("aspectRatio", "1:1")
            )
        }.toString()

        val req = Request.Builder()
            .url("$GEMINI_API_BASE/$modelName:predict?key=$apiKey")
            .post(payload.toRequestBody("application/json; charset=utf-8".toMediaType()))
            .build()

        httpClient.newCall(req).execute().use { resp ->
            val raw = resp.body?.string().orEmpty()
            if (resp.code != 200) {
                throw GeminiImageHttpException(resp.code, "Imagen ($modelName) HTTP ${resp.code}: ${extractError(raw)}")
            }
            val preds = JSONObject(raw).optJSONArray("predictions") ?: return null
            for (i in 0 until preds.length()) {
                val pred = preds.optJSONObject(i) ?: continue
                val b64 = pred.optString("bytesBase64Encoded", "")
                if (b64.isNotBlank()) {
                    val bytes = runCatching { Base64.decode(b64, Base64.DEFAULT) }.getOrNull() ?: continue
                    val decoded = decodeSampledSafeBitmap(bytes, maxDim = maxDim)
                    if (decoded != null && !decoded.isRecycled) return decoded
                }
            }
            return null
        }
    }

    private fun fetchImageBitmapFromUrl(url: String, maxDim: Int = 512): Bitmap? {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "image/jpeg,image/png,image/webp,image/*;q=0.9")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36")
            .get()
            .build()

        httpClient.newCall(req).execute().use { resp ->
            if (resp.code != 200) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val contentType = resp.header("Content-Type").orEmpty().trim().lowercase()
            if (!contentType.startsWith("image/")) {
                throw IllegalStateException("Non-image response ($contentType)")
            }
            val contentLength = resp.body?.contentLength() ?: -1L
            if (contentLength > 8L * 1024L * 1024L) {
                throw IllegalStateException("Image payload too large")
            }
            val stream = resp.body?.byteStream() ?: return null
            val bytes = readBoundedBytes(stream, maxBytes = 8 * 1024 * 1024)
            if (bytes == null || bytes.size < 1024) {
                throw IllegalStateException("Invalid image payload size")
            }
            val bmp = decodeSampledSafeBitmap(bytes, maxDim = maxDim)
            if (bmp == null || bmp.isRecycled) {
                throw IllegalStateException("Corrupt image bytes")
            }
            return bmp
        }
    }

    private fun readBoundedBytes(input: java.io.InputStream, maxBytes: Int): ByteArray? {
        return try {
            val out = ByteArrayOutputStream()
            val buf = ByteArray(16 * 1024)
            var total = 0
            while (true) {
                val read = input.read(buf)
                if (read <= 0) break
                total += read
                if (total > maxBytes) return null
                out.write(buf, 0, read)
            }
            out.toByteArray()
        } catch (t: Throwable) {
            Log.w(HOLO_TAG, "Bounded stream read failed safely: ${t.message}")
            null
        }
    }

    /**
     * OOM-safe & GPU-safe two-pass bitmap decoder:
     * - Measures bounds first (`inJustDecodeBounds = true`)
     * - Computes `inSampleSize` so max dimension <= maxDim (384px for animation frames, 512px for single photos)
     * - Decodes using `Bitmap.Config.ARGB_8888` (universally safe across MIUI/Adreno/Mali HWUI/Skia layers;
     *   at 384x384 it uses only ~576 KB RAM!)
     * - Catches `Throwable` (including `OutOfMemoryError`) so Holo-Canvas can never crash the app
     */
    private fun decodeSampledSafeBitmap(bytes: ByteArray, maxDim: Int = 512): Bitmap? {
        return try {
            val boundsOpts = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, boundsOpts)
            val srcW = boundsOpts.outWidth
            val srcH = boundsOpts.outHeight
            if (srcW < 32 || srcH < 32) return null

            var sampleSize = 1
            while ((srcW / sampleSize) > maxDim || (srcH / sampleSize) > maxDim) {
                sampleSize *= 2
            }

            val decodeOpts = BitmapFactory.Options().apply {
                inJustDecodeBounds = false
                inSampleSize = sampleSize
                inPreferredConfig = Bitmap.Config.ARGB_8888
            }
            val decoded = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOpts)
                ?: return null
            if (decoded.isRecycled || decoded.width < 32 || decoded.height < 32) {
                runCatching { if (!decoded.isRecycled) decoded.recycle() }
                return null
            }

            if (decoded.width > maxDim || decoded.height > maxDim) {
                val ratio = maxDim.toFloat() / maxOf(decoded.width, decoded.height).toFloat()
                val targetW = (decoded.width * ratio).toInt().coerceAtLeast(32)
                val targetH = (decoded.height * ratio).toInt().coerceAtLeast(32)
                val scaled = Bitmap.createScaledBitmap(decoded, targetW, targetH, true)
                if (scaled !== decoded) {
                    runCatching { decoded.recycle() }
                }
                if (scaled.isRecycled) null else scaled
            } else {
                decoded
            }
        } catch (t: Throwable) {
            Log.e(HOLO_TAG, "Safe ARGB_8888 bitmap decode failed: ${t.message}", t)
            null
        }
    }

    private fun compressBitmapToJpeg(bitmap: Bitmap): ByteArray {
        if (bitmap.isRecycled) return ByteArray(0)
        val maxSide = 512
        val scaled = if (bitmap.width > maxSide || bitmap.height > maxSide) {
            val ratio = maxSide.toFloat() / maxOf(bitmap.width, bitmap.height).toFloat()
            Bitmap.createScaledBitmap(
                bitmap,
                (bitmap.width * ratio).toInt().coerceAtLeast(1),
                (bitmap.height * ratio).toInt().coerceAtLeast(1),
                true
            )
        } else bitmap
        val out = ByteArrayOutputStream()
        scaled.compress(Bitmap.CompressFormat.JPEG, 82, out)
        if (scaled !== bitmap) {
            runCatching { scaled.recycle() }
        }
        return out.toByteArray()
    }

    private fun parseFormulaBoardJson(raw: String, fallbackPrompt: String): HoloFormulaBoard? {
        return try {
            val cleaned = raw.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return null
            val obj = JSONObject(cleaned.substring(start, end + 1))
            val title = obj.optString("title", "").trim().ifBlank { fallbackPrompt.take(40) }
            val subtitle = obj.optString("subtitle", "").trim().ifBlank { "HOLOGRAPHIC STUDY BOARD" }
            val linesArr = obj.optJSONArray("lines")
            val lines = mutableListOf<String>()
            if (linesArr != null) {
                for (i in 0 until linesArr.length()) {
                    val l = linesArr.optString(i, "").trim()
                    if (l.isNotBlank()) lines.add(l)
                }
            }
            if (lines.isEmpty()) return null
            val explanation = obj.optString("explanation_bn", "").trim()
                .ifBlank { obj.optString("explanation", "").trim() }
                .ifBlank { "স্যার, হলোগ্রাফিক বোর্ডে সূত্রটি ধাপে ধাপে দেখানো হয়েছে।" }
            HoloFormulaBoard(
                title = title,
                subtitle = subtitle,
                lines = lines,
                explanationSpoken = explanation
            )
        } catch (e: Exception) {
            Log.w(HOLO_TAG, "Failed to parse formula board JSON: ${e.message}")
            null
        }
    }

    private fun parseStoryboardPlan(raw: String): List<Pair<String, String>> {
        return try {
            val cleaned = raw.trim()
                .removePrefix("```json")
                .removePrefix("```")
                .removeSuffix("```")
                .trim()
            val start = cleaned.indexOf('{')
            val end = cleaned.lastIndexOf('}')
            if (start < 0 || end <= start) return emptyList()
            val arr = JSONObject(cleaned.substring(start, end + 1)).optJSONArray("frames") ?: return emptyList()
            val result = mutableListOf<Pair<String, String>>()
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                val en = item.optString("prompt_en", "").trim()
                val bn = item.optString("caption_bn", "").trim().ifBlank { "দৃশ্য ${i + 1}" }
                if (en.isNotBlank()) result.add(en to bn)
            }
            result
        } catch (e: Exception) {
            Log.w(HOLO_TAG, "Failed to parse storyboard plan: ${e.message}")
            emptyList()
        }
    }

    private fun buildLocalFormulaFallback(prompt: String): HoloFormulaBoard {
        val lower = prompt.lowercase()
        return if (lower.contains("a^2") || lower.contains("a²") || lower.contains("b^2") || lower.contains("b²")) {
            HoloFormulaBoard(
                title = "a² + b² এর বীজগাণিতিক সূত্র",
                subtitle = "বীজগণিত • Algebraic Identity",
                lines = listOf(
                    "১) a² + b² = (a + b)² − 2ab",
                    "২) a² + b² = (a − b)² + 2ab",
                    "৩) a² + b² = ½ [ (a + b)² + (a − b)² ]",
                    "প্রমাণ: (a + b)² = a² + 2ab + b²  ⇒  a² + b² = (a + b)² − 2ab",
                    "উদাহরণ: a = 3, b = 4 ⇒ 3² + 4² = 9 + 16 = 25"
                ),
                explanationSpoken = "স্যার, এ স্কয়ার প্লাস বি স্কয়ার এর প্রধান দুটি সূত্র হলো এ প্লাস বি হোল স্কয়ার মাইনাস টু এ বি, এবং এ মাইনাস বি হোল স্কয়ার প্লাস টু এ বি। যেমন এ সমান তিন এবং বি সমান চার হলে ফলাফল হয় পঁচিশ।"
            )
        } else {
            HoloFormulaBoard(
                title = prompt.take(44),
                subtitle = "HOLO-CANVAS STUDY BOARD",
                lines = listOf(
                    "Topic: $prompt",
                    "Step 1: Identify given variables and constants",
                    "Step 2: Apply core mathematical / scientific relation",
                    "Step 3: Substitute known values and simplify cleanly"
                ),
                explanationSpoken = "স্যার, আপনার অনুরোধটি হলোগ্রাফিক স্টাডি বোর্ডে সাজানো হয়েছে। আরও বিস্তারিত জানতে আপনার Gemini বা Groq API Key সংযুক্ত রাখুন।"
            )
        }
    }

    /**
     * Resolves a YouTube song/video query or direct URL into a playable no-login Mobile YouTube watch URL
     * for instant playback inside Holo-Canvas (supports all official music videos without iframe Error 150/152).
     */
    suspend fun resolveYouTubeSession(rawQuery: String): HoloYouTubeSession = withContext(Dispatchers.IO) {
        val clean = rawQuery.trim()
        if (clean.isBlank()) {
            val trendingItems = HoloYouTubeFeedFetcher.fetchVideos("bangla trending songs music video", maxItems = 20)
            val first = trendingItems.firstOrNull()
            return@withContext HoloYouTubeSession(
                query = "ট্রেন্ডিং ভিডিও ও গান",
                videoId = first?.videoId,
                title = first?.title ?: "YouTube • ট্রেন্ডিং ও গান",
                watchUrl = first?.let { "https://www.youtube-nocookie.com/embed/${it.videoId}" }
                    ?: "https://m.youtube.com/results?search_query=bangla+trending+songs+videos",
                feedItems = trendingItems
            )
        }

        // 1. Direct YouTube URL support (watch?v=..., youtu.be/..., shorts/..., embed/...)
        val directId = Regex(
            "(?:youtube\\.com/watch\\?[^\\s]*v=|youtu\\.be/|youtube\\.com/shorts/|youtube\\.com/embed/)([a-zA-Z0-9_-]{11})",
            RegexOption.IGNORE_CASE
        ).find(clean)?.groupValues?.getOrNull(1)
        if (!directId.isNullOrBlank()) {
            val related = HoloYouTubeFeedFetcher.fetchVideos("bangla trending music video", maxItems = 14)
            return@withContext HoloYouTubeSession(
                query = clean,
                videoId = directId,
                title = "YouTube Video",
                watchUrl = "https://www.youtube-nocookie.com/embed/$directId",
                feedItems = listOf(
                    HoloYouTubeVideoItem(
                        videoId = directId,
                        title = "YouTube Video",
                        channelName = "Direct Video"
                    )
                ) + related.filterNot { it.videoId == directId }
            )
        }

        // 2. Direct @handle or explicit channel browse
        val lower = clean.lowercase()
        val isChannelBrowse = clean.startsWith("@") || listOf(
            "চ্যানেল", "channel", "টিভি", "tv", "news", "নিউজ"
        ).any { lower.contains(it) }

        val feedItems = if (isChannelBrowse) {
            HoloYouTubeFeedFetcher.fetchChannelVideos(clean, maxItems = 20)
        } else {
            HoloYouTubeFeedFetcher.fetchVideos(clean, maxItems = 20)
        }

        val top = feedItems.firstOrNull()
        val encoded = runCatching { URLEncoder.encode(clean, "UTF-8") }.getOrDefault(clean.replace(" ", "+"))
        HoloYouTubeSession(
            query = clean,
            videoId = top?.videoId,
            title = top?.title ?: clean,
            watchUrl = top?.let { "https://www.youtube-nocookie.com/embed/${it.videoId}" }
                ?: "https://m.youtube.com/results?search_query=$encoded",
            feedItems = feedItems
        )
    }

    private fun extractError(raw: String): String {
        return try {
            JSONObject(raw).optJSONObject("error")?.optString("message", "")?.takeIf { it.isNotBlank() }
                ?: raw.take(180)
        } catch (_: Exception) {
            raw.take(180)
        }
    }

    private class GeminiImageHttpException(val httpCode: Int, message: String) : IllegalStateException(message)
}
