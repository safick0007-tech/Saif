package com.example.core.holocanvas

import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
                "hey jarvis", "hello jarvis", "hi jarvis", "jarvis",
                "হে জার্ভিস", "হে জারভিস", "হে জার্জিস", "হে সার্ভিস",
                "হ্যালো জার্ভিস", "হ্যালো জারভিস", "হ্যালো জার্জিস",
                "হাই জার্ভিস", "জার্ভিস", "জারভিস", "জার্জিস"
            )
            return wakePhrases.any { lower.contains(it) }
        }

        fun stripWakePhrase(rawText: String): String {
            return rawText
                .replace(
                    Regex(
                        "(?i)\\b(hey\\s+jarvis|hello\\s+jarvis|hi\\s+jarvis|jarvis)\\b|হে\\s*জার্ভিস|হে\\s*জারভিস|হে\\s*জার্জিস|হে\\s*সার্ভিস|হ্যালো\\s*জার্ভিস|হ্যালো\\s*জারভিস|হ্যালো\\s*জার্জিস|হাই\\s*জার্ভিস|জার্ভিস|জারভিস|জার্জিস"
                    ),
                    ""
                )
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

            if (isCanvasOpen && isCloseHologramCommand(text)) {
                return HoloIntent.CloseCanvas
            }

            val hadWake = isWakePhrase(text)
            val cleaned = if (hadWake) stripWakePhrase(text) else text
            val evalText = cleaned.ifBlank { text }
            val lower = evalText.lowercase()

            val mentionsHoloCanvas = listOf(
                "হলো ক্যানভা", "হলো ক্যানভাস", "ভালো ক্যানভা", "ভালো ক্যানভাস", "হ্যালো ক্যানভা",
                "হোলো ক্যানভা", "হোলো ক্যানভাস", "ক্যানভা", "ক্যানভাস",
                "holo canvas", "holo-canvas", "holocanvas", "hello canvas"
            ).any { lower.contains(it) }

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
                "photo", "picture", "image", "pic of", "portrait", "hologram", "statue", "drawing", "sketch", "wallpaper"
            ).any { lower.contains(it) }

            val mentionsCreateOrShowVerb = listOf(
                "তৈরি", "বানা", "বানিয়ে", "বানিয়ে", "দেখাও", "দেখান", "আঁক", "এঁকে", "প্রজেক্ট", "জেনারেট",
                "দাও", "করো", "কর", "create", "make", "generate", "draw", "render", "show", "project", "visualize", "paint"
            ).any { lower.contains(it) }

            val isNonVisualSystemQuery = listOf(
                "সময়", "সময়", "তারিখ", "ব্যাটারি", "আবহাওয়া", "আবহাওয়া", "খবর", "নিউজ",
                "অ্যাপ", "রিমাইন্ডার", "নোটিফিকেশন", "কল কর", "ফোন কর", "গান চালা", "ভিডিও চালা",
                "ফ্ল্যাশলাইট", "টর্চ", "ভলিউম", "ওয়াইফাই", "ব্লুটুথ", "অ্যালার্ম"
            ).any { lower.contains(it) }

            if (!isPhotoSendOrSchedule && !isNonVisualSystemQuery && mentionsPhotoNoun && mentionsCreateOrShowVerb) {
                val hasMotionCue = listOf(
                    "ছুটছে", "দৌড়াচ্ছে", "দৌড়াচ্ছে", "জল খাচ্ছে", "পানি খাচ্ছে", "খাচ্ছে",
                    "উড়ছে", "উড়ছে", "হাঁটছে", "সাঁতার কাটছে", "লাফাচ্ছে", "যুদ্ধ করছে",
                    "running", "chasing", "drinking", "flying", "swimming", "walking", "jumping", "fighting"
                ).any { lower.contains(it) }
                val style = when {
                    lower.contains("মূর্তি") || lower.contains("মুর্তি") || lower.contains("statue") -> HoloStyle.STATUE_3D
                    lower.contains("blueprint") || lower.contains("ব্লুপ্রিন্ট") -> HoloStyle.BLUEPRINT
                    lower.contains("4k") || lower.contains("realistic") || lower.contains("বাস্তব") -> HoloStyle.REALISTIC_4K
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
                "প্রজেক্ট কর", "প্রজেকশন", "আঁকো", "আঁক ", "এঁকে দেখাও", "দৃশ্য দেখাও",
                "ব্লুপ্রিন্ট", "মডেল দেখাও", "৩ডি", "3d ", "জঙ্গলের প্রাণী", "বনের পশু", "বন্যপ্রাণী",
                "তৈরি করে দাও", "তৈরি করো", "তৈরি কর", "বানিয়ে দাও", "বানিয়ে দাও", "বানাও",
                "hologram", "holographic", "holo-canvas", "holo canvas", "project a ", "project an ",
                "statue", "sculpture", "blueprint", "photo", "picture", "portrait", "image of",
                "generate image", "generate a ", "create an image", "create a photo", "make a photo",
                "make a picture", "draw ", "show me a ", "show me an ", "show a ", "show an ",
                "visualize ", "render ", "storyboard", "animation of", "forest animals", "wildlife"
            ).any { evalLower.contains(it) }

            val motionActionCues = listOf(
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
                evalLower.contains("4k") || evalLower.contains("realistic") || evalLower.contains("বাস্তব") ||
                    evalLower.contains("ফটো") || evalLower.contains("photo") || evalLower.contains("মানুষ") ->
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
        val useEnglish = settings.languageMode == "EN" && subjectPrompt.none { it in '\u0980'..'\u09FF' }
        val langRule = if (useEnglish) {
            "Write ALL fields in crisp, clear English."
        } else {
            "Write ALL fields in natural, clear Bengali (বাংলা), addressing the user respectfully as 'স্যার' in spoken_summary."
        }

        val systemPrompt = """
            You are Mark-LVII (JARVIS) Universal A-to-Z Holographic Encyclopedia Engine.
            The user named an animal, bird, creature, plant, object, machine, place, or non-living thing: "$subjectPrompt".
            $langRule
            Return ONLY a valid JSON object (no markdown fences, no commentary) with this exact schema:
            {
              "title": "Exact name of the creature, bird, object, or thing (e.g. রয়্যাল বেঙ্গল টাইগার / স্মার্টফোন)",
              "category": "Category tag (e.g. স্তন্যপায়ী প্রাণী • পাখি • ইলেকট্রনিক যন্ত্র • জড় পদার্থ • উদ্ভিদ)",
              "short_description": "Crisp 1-2 sentence overview explaining what it is.",
              "features": [
                "Key feature or characteristic 1",
                "Key feature or characteristic 2",
                "Key feature or characteristic 3",
                "Key feature or characteristic 4"
              ],
              "uses_or_habitat": "Detailed explanation of what it is used for (কী কাজে ব্যবহৃত হয়) OR its natural habitat, diet & role in nature.",
              "a_to_z_facts": [
                "Important A-to-Z fact or science/history detail 1",
                "Important A-to-Z fact or care/working principle 2",
                "Interesting unique fact 3"
              ],
              "spoken_summary": "Warm, complete 3-4 sentence spoken explanation covering its exact name, key features, uses or habitat, and a cool fact so JARVIS can read it aloud cleanly without markdown symbols."
            }
        """.trimIndent()

        val groqKeys = settings.groqApiKeys.trim()
        val directGeminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(
            explicitGeminiKey.ifBlank { settings.geminiApiKey.trim() }
        )

        var rawJson: String? = null
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            rawJson = runCatching {
                withTimeout(4_200L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        userPrompt = subjectPrompt,
                        temperature = 0.3f
                    )
                }
            }.getOrNull()
        }

        if (rawJson.isNullOrBlank() && directGeminiKey.isNotBlank()) {
            rawJson = runCatching {
                withTimeout(12_000L) {
                    geminiRestClient.generateContent(
                        apiKey = directGeminiKey,
                        model = "gemini-2.5-flash-lite",
                        prompt = "$systemPrompt\n\nSubject: $subjectPrompt",
                        responseMimeType = "application/json",
                        temperature = 0.3f,
                        skipDebounce = true,
                        fastChatMode = true
                    ).text
                }
            }.getOrNull()
        }

        if (!rawJson.isNullOrBlank()) {
            parseEntityDetailsJson(rawJson, subjectPrompt, fromLiveCamera = false)?.let {
                return@withContext it
            }
        }

        HoloEntityDetails(
            title = subjectPrompt.trim().take(48),
            category = if (useEnglish) "HOLO-ENCYCLOPEDIA" else "হলো এনসাইক্লোপিডিয়া",
            shortDescription = if (useEnglish) {
                "Holographic projection and reference profile for $subjectPrompt."
            } else {
                "স্যার, '$subjectPrompt' এর হলোগ্রাফিক প্রজেকশন তৈরি করা হয়েছে।"
            },
            features = if (useEnglish) {
                listOf("Interactive 3D holographic projection", "Pinch to zoom and rotate in 3D")
            } else {
                listOf("ইন্টারঅ্যাক্টিভ ৩ডি হলোগ্রাফিক প্রজেকশন", "জুম ও ৩ডি রোটেট করে বিস্তারিত দেখা যাবে")
            },
            usesOrHabitat = if (useEnglish) {
                "Connect a Gemini or Groq API key in Control tab for full A-to-Z facts."
            } else {
                "সম্পূর্ণ এ টু জেড তথ্য পেতে Control ট্যাবে Gemini বা Groq API Key সক্রিয় রাখুন।"
            },
            aToZFacts = emptyList(),
            spokenSummary = if (useEnglish) {
                "Sir, I have projected $subjectPrompt onto the Holo-Canvas."
            } else {
                "স্যার, $subjectPrompt এর হলোগ্রাম আপনার সামনে প্রজেক্ট করা হয়েছে।"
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

            val title = obj.optString("title", "").trim().ifBlank { fallbackTitle.take(44) }
            val category = obj.optString("category", "").trim()
                .ifBlank { if (fromLiveCamera) "LIVE AR SCAN" else "HOLO-ENCYCLOPEDIA" }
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
        } catch (e: Exception) {
            Log.w(HOLO_TAG, "Failed to parse entity details JSON: ${e.message}")
            null
        }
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
                withTimeout(5_500L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        userPrompt = userPrompt,
                        temperature = 0.25f
                    )
                }
            }.getOrNull()
        }

        if (rawJson.isNullOrBlank() && directGeminiKey.isNotBlank()) {
            rawJson = runCatching {
                withTimeout(15_000L) {
                    geminiRestClient.generateContent(
                        apiKey = directGeminiKey,
                        model = "gemini-2.5-flash-lite",
                        prompt = "$systemPrompt\n\nUser request: $userPrompt",
                        responseMimeType = "application/json",
                        temperature = 0.25f,
                        skipDebounce = true
                    ).text
                }
            }.getOrNull()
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
            You are a cinematic holographic storyboard director.
            Break the user's moving action/story description into EXACTLY 3 sequential visual storyboard frames.
            Return ONLY a valid JSON object:
            {
              "frames": [
                { "prompt_en": "Detailed vivid English visual description of frame 1", "caption_bn": "সংক্ষিপ্ত বাংলা ক্যাপশন (৫-৮ শব্দ)" },
                { "prompt_en": "Detailed vivid English visual description of frame 2", "caption_bn": "সংক্ষিপ্ত বাংলা ক্যাপশন (৫-৮ শব্দ)" },
                { "prompt_en": "Detailed vivid English visual description of frame 3", "caption_bn": "সংক্ষিপ্ত বাংলা ক্যাপশন (৫-৮ শব্দ)" }
              ]
            }
            Keep the exact same subject, environment, and visual continuity across all 3 frames.
        """.trimIndent()

        val groqKeys = settings.groqApiKeys.trim()
        val directGeminiKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(settings.geminiApiKey.trim())

        var rawJson: String? = null
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            rawJson = runCatching {
                withTimeout(5_000L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = systemPrompt,
                        history = emptyList(),
                        userPrompt = userPrompt,
                        temperature = 0.45f
                    )
                }
            }.getOrNull()
        }

        if (rawJson.isNullOrBlank() && directGeminiKey.isNotBlank()) {
            rawJson = runCatching {
                withTimeout(12_000L) {
                    geminiRestClient.generateContent(
                        apiKey = directGeminiKey,
                        model = "gemini-2.5-flash-lite",
                        prompt = "$systemPrompt\n\nScene request: $userPrompt",
                        responseMimeType = "application/json",
                        temperature = 0.45f,
                        skipDebounce = true
                    ).text
                }
            }.getOrNull()
        }

        if (!rawJson.isNullOrBlank()) {
            val parsed = parseStoryboardPlan(rawJson)
            if (parsed.size >= 2) return@withContext parsed.take(3)
        }

        // Clean 3-beat fallback translated directly via prompt context
        listOf(
            "Opening wide cinematic shot of: $userPrompt" to "দৃশ্য ১ • সূচনা",
            "Mid-action dynamic tracking shot of: $userPrompt" to "দৃশ্য ২ • চলমান মুহূর্ত",
            "Peaceful closing shot completing the action of: $userPrompt" to "দৃশ্য ৩ • সমাপ্তি"
        )
    }

    /**
     * Translates/refines a user prompt (often in Bengali) into a crisp English image prompt in ~1s
     * so Gemini Image Generation produces razor-sharp results for any Bengali voice request.
     */
    suspend fun translateVisualPromptToEnglish(
        rawPrompt: String,
        editInstruction: String? = null,
        settings: AssistantSettings
    ): String = withContext(Dispatchers.IO) {
        val hasNonAscii = rawPrompt.any { it.code > 127 } || (editInstruction?.any { it.code > 127 } == true)
        if (!hasNonAscii && editInstruction.isNullOrBlank()) {
            return@withContext rawPrompt.trim()
        }

        val combined = if (!editInstruction.isNullOrBlank()) {
            "Original scene: $rawPrompt\nUser edit to apply: $editInstruction\nWrite ONE crisp, vivid English image prompt that combines the original scene with the requested edit."
        } else {
            "Convert this visual request into ONE crisp, vivid English image generation prompt (subject, pose, details, lighting). Return ONLY the English prompt sentence:\n$rawPrompt"
        }

        val groqKeys = settings.groqApiKeys.trim()
        if (GroqChatClient.parseApiKeys(groqKeys).isNotEmpty()) {
            val fast = runCatching {
                withTimeout(4_000L) {
                    groqClient.generateChatReply(
                        rawApiKeys = groqKeys,
                        systemPrompt = "You translate Bengali/English visual requests into a single concise, vivid English image-generation prompt. Output ONLY the English prompt text.",
                        history = emptyList(),
                        userPrompt = combined,
                        temperature = 0.35f
                    )
                }
            }.getOrNull()?.trim()
            if (!fast.isNullOrBlank()) return@withContext fast
        }

        val directKey = FirebaseSafeGuard.resolveDirectGeminiApiKey(settings.geminiApiKey.trim())
        if (directKey.isNotBlank()) {
            val gem = runCatching {
                withTimeout(7_000L) {
                    geminiRestClient.generateContent(
                        apiKey = directKey,
                        model = "gemini-2.5-flash-lite",
                        prompt = combined,
                        temperature = 0.35f,
                        skipDebounce = true,
                        fastChatMode = true
                    ).text.trim()
                }
            }.getOrNull()
            if (!gem.isNullOrBlank()) return@withContext gem.trim('"', '\'', ' ')
        }

        // Local Bengali -> English visual keyword translator fallback so Pollinations/Imagen ALWAYS gets English
        val mergedRaw = if (!editInstruction.isNullOrBlank()) "$rawPrompt $editInstruction" else rawPrompt
        return@withContext translateBengaliVisualFallback(mergedRaw)
    }

    private fun translateBengaliVisualFallback(raw: String): String {
        val dict = linkedMapOf(
            "বাঘের" to "royal bengal tiger",
            "বাঘ" to "royal bengal tiger",
            "সিংহ" to "majestic lion",
            "হাতি" to "giant elephant",
            "হরিণ" to "graceful deer",
            "ঘোড়া" to "running horse",
            "ঘোড়া" to "running horse",
            "ড্রাগন" to "glowing mythical dragon",
            "পাখি" to "colorful bird",
            "মাছ" to "tropical fish",
            "কুকুর" to "cute dog",
            "বিড়াল" to "cute cat",
            "বিড়াল" to "cute cat",
            "নদীতে" to "at a sparkling river",
            "নদী" to "sparkling river",
            "জলপ্রপাত" to "glowing waterfall",
            "জল খাচ্ছে" to "drinking clear water",
            "পানি খাচ্ছে" to "drinking clear water",
            "জঙ্গলের" to "lush green forest",
            "জঙ্গল" to "lush green forest",
            "বন" to "deep enchanted forest",
            "পাহাড়" to "majestic mountains",
            "পাহাড়" to "majestic mountains",
            "সমুদ্র" to "blue ocean waves",
            "আকাশে" to "in a dramatic sky",
            "আকাশ" to "dramatic starry sky",
            "চাঁদ" to "glowing full moon",
            "সূর্য" to "golden sunset sun",
            "ফুল" to "vibrant blooming flowers",
            "গাছ" to "lush tree",
            "গাড়ি" to "futuristic sports car",
            "গাড়ি" to "futuristic sports car",
            "বাইক" to "futuristic motorcycle",
            "রকেট" to "space rocket launching",
            "বিমান" to "sleek jet airplane",
            "জাহাজ" to "grand sailing ship",
            "রোবট" to "futuristic humanoid robot",
            "আয়রন ম্যান" to "Iron Man futuristic armored suit",
            "আয়রন ম্যান" to "Iron Man futuristic armored suit",
            "মহাকাশ" to "deep outer space nebula",
            "গ্রহ" to "glowing planet in space",
            "পৃথিবী" to "planet Earth glowing from space",
            "মূর্তি" to "intricate 3D sculpture statue",
            "মুর্তি" to "intricate 3D sculpture statue",
            "তাজমহল" to "Taj Mahal white marble palace",
            "মন্দির" to "ancient ornate temple",
            "বাড়ি" to "modern luxury house",
            "বাড়ি" to "modern luxury house",
            "ঘর" to "cozy glowing cottage",
            "মানুষ" to "heroic human portrait",
            "মেয়ে" to "graceful portrait of a young woman",
            "মেয়ে" to "graceful portrait of a young woman",
            "ছেলে" to "portrait of a young man",
            "লাল" to "crimson red",
            "নীল" to "electric blue",
            "সবুজ" to "emerald green",
            "সোনালী" to "shining golden",
            "সোনালি" to "shining golden",
            "কালো" to "sleek matte black",
            "সাদা" to "pure luminous white",
            "ছুটছে" to "running dynamically",
            "দৌড়াচ্ছে" to "running fast",
            "দৌড়াচ্ছে" to "running fast",
            "উড়ছে" to "flying through the air",
            "উড়ছে" to "flying through the air"
        )
        val matched = mutableListOf<String>()
        for ((bn, en) in dict) {
            if (raw.contains(bn)) matched.add(en)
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
            if (isEmpty()) append("futuristic glowing holographic sci-fi artwork")
        }
    }

    /**
     * Multi-engine guaranteed image generator for Holo-Canvas:
     * 1) Gemini 2.5 Flash Image (`gemini-2.5-flash-image:generateContent`)
     * 2) Gemini Imagen 4 Fast (`imagen-4.0-fast-generate-001:predict`)
     * 3) Pollinations.ai v2 Unified Gateway (`gen.pollinations.ai/image/...`) with `flux` then `turbo`
     * 4) Classic Pollinations endpoint (`image.pollinations.ai/prompt/...`) with `flux` then `turbo`
     */
    suspend fun generateHologramBitmap(
        apiKey: String,
        englishScenePrompt: String,
        style: HoloStyle,
        referenceBitmapForEdit: Bitmap? = null,
        editInstructionEn: String? = null
    ): Bitmap = withContext(Dispatchers.IO) {
        val cleanKey = apiKey.replace("\\s+".toRegex(), "")
        val baseScene = if (referenceBitmapForEdit != null && !editInstructionEn.isNullOrBlank()) {
            editInstructionEn.trim()
        } else {
            englishScenePrompt.trim()
        }.ifBlank { "futuristic glowing hologram artwork" }

        val styledPrompt = if (referenceBitmapForEdit != null && !editInstructionEn.isNullOrBlank()) {
            "Edit this holographic projection image: $baseScene. Keep the main subject consistent and render in this style: ${style.promptDirective}."
        } else {
            "$baseScene. Visual style: ${style.promptDirective}. No watermark, no text clutter, centered composition."
        }

        // Step 1: Try Gemini 2.5 Flash Image if Gemini API key is saved
        if (cleanKey.isNotBlank()) {
            try {
                val bmp = callGeminiGenerateImageModel(
                    apiKey = cleanKey,
                    modelName = PRIMARY_GEMINI_IMAGE_MODEL,
                    prompt = styledPrompt,
                    referenceBitmap = referenceBitmapForEdit
                )
                if (bmp != null && !bmp.isRecycled) return@withContext bmp
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(HOLO_TAG, "Gemini $PRIMARY_GEMINI_IMAGE_MODEL skipped (${t.message})")
            }

            // Step 2: Try Imagen 4 Fast (`:predict`) on the same Gemini key
            try {
                val bmp = callImagenPredictModel(
                    apiKey = cleanKey,
                    modelName = SECONDARY_IMAGEN_MODEL,
                    prompt = styledPrompt
                )
                if (bmp != null && !bmp.isRecycled) return@withContext bmp
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                Log.w(HOLO_TAG, "Imagen $SECONDARY_IMAGEN_MODEL skipped (${t.message})")
            }
        }

        // Step 3 & 4: Free Guaranteed Fallbacks via Pollinations at lightweight 512x512 resolution (prevents OOM)
        val cleanPrompt = "$baseScene, ${style.promptDirective}, ultra detailed, centered"
            .replace("\n", " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .take(320)

        val encoded = URLEncoder.encode(cleanPrompt, "UTF-8").replace("+", "%20")
        val seedBase = Random.nextInt(10_000, 999_999)
        val fallbackUrls = listOf(
            "$POLLINATIONS_V2_IMAGE_BASE/$encoded?model=flux&width=512&height=512&nologo=true&seed=$seedBase",
            "$POLLINATIONS_V2_IMAGE_BASE/$encoded?model=turbo&width=512&height=512&nologo=true&seed=${seedBase + 1}",
            "$POLLINATIONS_LEGACY_IMAGE_BASE/$encoded?width=512&height=512&nologo=true&seed=${seedBase + 2}",
            "$POLLINATIONS_LEGACY_IMAGE_BASE/$encoded?model=turbo&width=512&height=512&nologo=true&seed=${seedBase + 3}"
        )

        var lastError: String? = null
        for ((idx, url) in fallbackUrls.withIndex()) {
            try {
                val bmp = fetchImageBitmapFromUrl(url)
                if (bmp != null && !bmp.isRecycled) return@withContext bmp
            } catch (e: CancellationException) {
                throw e
            } catch (t: Throwable) {
                lastError = t.localizedMessage ?: t.javaClass.simpleName
                Log.w(HOLO_TAG, "Image fallback #${idx + 1} failed: ${t.message}")
            }
        }

        throw IllegalStateException(
            "ছবি তৈরি করা যায়নি (${lastError ?: "ইন্টারনেট সংযোগ পরীক্ষা করুন"})। আবার চেষ্টা করুন।"
        )
    }

    private fun callGeminiGenerateImageModel(
        apiKey: String,
        modelName: String,
        prompt: String,
        referenceBitmap: Bitmap?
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
                throw IllegalStateException("Gemini Image ($modelName) HTTP ${resp.code}: $msg")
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
                        val bytes = Base64.decode(b64, Base64.DEFAULT)
                        val decoded = decodeSampledRgb565Bitmap(bytes, maxDim = 512)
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
        prompt: String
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
                throw IllegalStateException("Imagen ($modelName) HTTP ${resp.code}: ${extractError(raw)}")
            }
            val preds = JSONObject(raw).optJSONArray("predictions") ?: return null
            for (i in 0 until preds.length()) {
                val pred = preds.optJSONObject(i) ?: continue
                val b64 = pred.optString("bytesBase64Encoded", "")
                if (b64.isNotBlank()) {
                    val bytes = Base64.decode(b64, Base64.DEFAULT)
                    val decoded = decodeSampledRgb565Bitmap(bytes, maxDim = 512)
                    if (decoded != null && !decoded.isRecycled) return decoded
                }
            }
            return null
        }
    }

    private fun fetchImageBitmapFromUrl(url: String): Bitmap? {
        val req = Request.Builder()
            .url(url)
            .header("Accept", "image/jpeg,image/png,image/webp,image/*;q=0.9")
            .header("User-Agent", "Mozilla/5.0 (Linux; Android 14; Mobile) AppleWebKit/537.36 Chrome/126.0.0.0 Mobile Safari/537.36")
            .get()
            .build()

        httpClient.newCall(req).execute().use { resp ->
            // Strictly verify HTTP 200 before reading or decoding image bytes
            if (resp.code != 200) {
                throw IllegalStateException("HTTP ${resp.code}")
            }
            val contentType = resp.header("Content-Type").orEmpty().trim().lowercase()
            if (!contentType.startsWith("image/")) {
                throw IllegalStateException("Non-image response ($contentType)")
            }
            val contentLength = resp.body?.contentLength() ?: -1L
            if (contentLength > 12L * 1024L * 1024L) {
                throw IllegalStateException("Image payload too large")
            }
            val bytes = resp.body?.bytes() ?: return null
            if (bytes.size < 1024 || bytes.size > 12 * 1024 * 1024) {
                throw IllegalStateException("Invalid image payload size")
            }
            val bmp = decodeSampledRgb565Bitmap(bytes, maxDim = 512)
            if (bmp == null || bmp.isRecycled) {
                throw IllegalStateException("Corrupt image bytes")
            }
            return bmp
        }
    }

    /**
     * OOM-safe two-pass bitmap decoder:
     * - Measures bounds first (`inJustDecodeBounds = true`)
     * - Computes `inSampleSize` so max dimension <= 512px
     * - Decodes using `Bitmap.Config.RGB_565` (half RAM vs ARGB_8888)
     * - Catches `Throwable` (including `OutOfMemoryError`) so Holo-Canvas can never crash the app
     */
    private fun decodeSampledRgb565Bitmap(bytes: ByteArray, maxDim: Int = 512): Bitmap? {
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
                inPreferredConfig = Bitmap.Config.RGB_565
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
            Log.e(HOLO_TAG, "Safe RGB_565 bitmap decode failed: ${t.message}", t)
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

    private fun extractError(raw: String): String {
        return try {
            JSONObject(raw).optJSONObject("error")?.optString("message", "")?.takeIf { it.isNotBlank() }
                ?: raw.take(180)
        } catch (_: Exception) {
            raw.take(180)
        }
    }
}
