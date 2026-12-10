package com.example.ui.components

import android.graphics.Paint
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import com.example.core.mood.DetectedMood
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * 8 conversation-reactive visual effects anchored directly to the Holographic Iron Man Girl's
 * triangular chest Arc Reactor logo:
 * 1. NORMAL_SPECTRUM  — Free/Normal moment: smooth continuous 10-color neon spectrum cycle.
 * 2. LOVE_HEARTS      — Romantic/Love talk: floating 🥰😍😘💕💞❤️ + glowing ruby-pink heart pulses.
 * 3. FIRE_BLAZE       — Angry/Playful quarrel/অভিমান: blazing fireballs, rising flames & fiery flashes.
 * 4. SWEET_BLOOM      — Sweet/Cute/Soft talk: luminous pastel flower petals & golden starlight bloom.
 * 5. SOOTHING_AURORA  — Sad/Tired/Comforting care: calming moonlight-aqua & lavender aurora waves.
 * 6. COSMIC_LIGHTNING — Study/Focus/Exams/Questions: crackling cyan-gold electric lightning arcs.
 * 7. STARLIGHT_GALAXY — Music/Poetry/Night/Dreams: swirling cosmic stardust, moon sparkles & sound rings.
 * 8. CONFETTI_SPARKLE — Jokes/Laughter/Teasing: bouncing rainbow bubbles & golden confetti sparks.
 */
enum class GirlfriendReactorEffect(val labelBn: String) {
    NORMAL_SPECTRUM("১০ রঙের স্পেকট্রাম"),
    LOVE_HEARTS("ভালোবাসার হার্টস"),
    FIRE_BLAZE("রাগের অগ্নিশিখা"),
    SWEET_BLOOM("মিষ্টি ফুল ও তারার আভা"),
    SOOTHING_AURORA("শান্ত অরোরা"),
    COSMIC_LIGHTNING("ফোকাস লাইটনিং"),
    STARLIGHT_GALAXY("তারার গ্যালাক্সি"),
    CONFETTI_SPARKLE("হাসি ও আনন্দ")
}

/**
 * Bilingual (Bengali, Banglish & English) conversation emotion & topic detector that maps
 * live spoken/typed messages and mood cues into the right chest Arc Reactor effect.
 */
object GirlfriendEmotionClassifier {

    private val angryCues = listOf(
        "রাগ", "রেগে", "ঝগড়া", "ঝগড়া", "বকা", "বকছ", "বিরক্ত", "কথা বলব না", "কথা বলবো না",
        "যাও তো", "আড়ি", "আড়ি", "অভিমান", "ভুলে গেছ", "পাত্তা", "রোজ লেট", "দেরি করেছ",
        "মারব", "খবর আছে", "ফাজলামো", "অসভ্য", "রাগী", "ছাড়ো তো", "ছাড়ো তো", "হুহ",
        "rag", "rege", "jhogra", "oviman", "obhiman", "angry", "mad at", "furious", "annoyed",
        "fight", "quarrel", "scold", "shut up", "hate you", "irritated", "don't talk",
        "😡", "🤬", "😤", "🔥", "😠"
    )

    private val loveCues = listOf(
        "ভালোবাসি", "ভালবাসি", "ভালোবাসা", "ভালবাসা", "ভালোবাস", "ভালবাস", "জানু", "জান পাখি",
        "সোনা", "ময়না", "ময়না", "কলিজা", "প্রাণ", "মিস করছি", "মিস করি", "মিস ইউ",
        "জড়িয়ে", "জড়িয়ে", "চুমু", "কিস", "হৃদয়", "হৃদয়", "বউ", "বিয়ে", "বিয়ে",
        "প্রেম", "প্রেমিকা", "গার্লফ্রেন্ড", "তুমি আমার", "তোমাকে ছাড়া", "তোমাকে ছাড়া", "ভালোবেসে",
        "valobasi", "bhalobashi", "valobasha", "bhalobasha", "love you", "i love", "my love",
        "luv", "janu", "shona", "kolija", "miss you", "kiss", "hug", "romance", "romantic",
        "darling", "heart", "baby", "babe", "sweetheart", "wife", "marry", "soulmate",
        "❤️", "🥰", "😍", "😘", "💕", "💞", "💖", "💗", "💓", "💘", "💋", "❤"
    )

    private val sweetCues = listOf(
        "মিষ্টি", "কিউট", "সুন্দরী", "সুন্দর", "মায়াবী", "মায়াবী", "লক্ষ্মী", "লক্ষী", "আদর",
        "সোনামণি", "সোনামনি", "খুব ভালো", "দারুণ", "অসাধারণ", "হাসি", "খুশি", "ভালো লাগছে",
        "ধন্যবাদ", "থ্যাংক", "গুড মর্নিং", "সুপ্রভাত", "খেয়েছ", "খেয়েছ", "কেমন আছ", "লজ্জা",
        "misti", "mishti", "cute", "pretty", "beautiful", "sweet", "adorable", "ador",
        "lovely", "gorgeous", "good morning", "thank", "awesome", "wonderful", "smile", "blush",
        "🌸", "✨", "😊", "☺️", "🥺", "🌷", "💐"
    )

    private val soothingCues = listOf(
        "মন খারাপ", "কষ্ট", "দুঃখ", "কান্না", "কাঁদ", "ক্লান্ত", "টেনশন", "চিন্তা", "ভয়", "ভয়",
        "একা", "অসুস্থ", "জ্বর", "মাথা ব্যথা", "ঘুম আসছে", "মন ভালো নেই", "চাপ লাগছে",
        "mon kharap", "kosto", "dukho", "sad", "tired", "exhausted", "lonely", "stressed",
        "worried", "cry", "crying", "depressed", "hurt", "sick", "headache", "anxious",
        "😢", "😭", "😔", "💔", "🫂"
    )

    private val studyFocusCues = listOf(
        "পড়াশোনা", "পড়াশোনা", "পড়া", "পড়া", "পরীক্ষা", "অংক", "অঙ্ক", "বিজ্ঞান", "ইংরেজি",
        "ইতিহাস", "সূত্র", "প্রশ্ন", "উত্তর", "কাজ", "অফিস", "কোডিং", "প্রোগ্রাম", "হোমওয়ার্ক",
        "হোমওয়ার্ক", "সিলেবাস", "পড়তে", "পড়তে",
        "study", "exam", "homework", "math", "science", "physics", "chemistry", "coding",
        "project", "work", "focus", "learn", "formula", "book", "test",
        "📚", "⚡", "💡"
    )

    private val starlightCues = listOf(
        "গান", "সঙ্গীত", "কবিতা", "গল্প", "স্বপ্ন", "রাত", "চাঁদ", "তারা", "আকাশ", "গুড নাইট",
        "শুভ রাত্রি", "ঘুমাও", "বৃষ্টি", "জ্যোৎস্না", "ভোর",
        "song", "music", "sing", "poem", "poetry", "story", "dream", "night", "moon", "stars",
        "good night", "rain", "galaxy", "sky", "sleep",
        "🌙", "⭐", "🎵", "🎶"
    )

    private val funnyCues = listOf(
        "হাসালে", "মজা", "জোকস", "কৌতুক", "হাহা", "হিহি", "পাগল", "পাগলী", "দুষ্টু", "ফানি",
        "জন্মদিন", "পার্টি", "অভিনন্দন",
        "haha", "hehe", "lol", "lmao", "funny", "joke", "laugh", "hilarious", "party",
        "celebrate", "birthday", "congrats", "tease",
        "😂", "🤣", "😜", "🎉", "🥳"
    )

    fun detectFromText(rawText: String): GirlfriendReactorEffect? {
        val text = rawText.trim()
        if (text.isBlank()) return null
        val lower = text.lowercase()
        return when {
            angryCues.any { lower.contains(it) } -> GirlfriendReactorEffect.FIRE_BLAZE
            loveCues.any { lower.contains(it) } -> GirlfriendReactorEffect.LOVE_HEARTS
            sweetCues.any { lower.contains(it) } -> GirlfriendReactorEffect.SWEET_BLOOM
            soothingCues.any { lower.contains(it) } -> GirlfriendReactorEffect.SOOTHING_AURORA
            studyFocusCues.any { lower.contains(it) } -> GirlfriendReactorEffect.COSMIC_LIGHTNING
            starlightCues.any { lower.contains(it) } -> GirlfriendReactorEffect.STARLIGHT_GALAXY
            funnyCues.any { lower.contains(it) } -> GirlfriendReactorEffect.CONFETTI_SPARKLE
            else -> null
        }
    }

    fun detectFromMood(mood: DetectedMood): GirlfriendReactorEffect? = when (mood) {
        DetectedMood.CRYING, DetectedMood.SAD_TIRED -> GirlfriendReactorEffect.SOOTHING_AURORA
        DetectedMood.HAPPY -> GirlfriendReactorEffect.SWEET_BLOOM
        DetectedMood.SERIOUS -> GirlfriendReactorEffect.STARLIGHT_GALAXY
        else -> null
    }
}

/**
 * 10 vibrant neon spectrum colors for Normal / Free moments.
 */
private val TEN_SPECTRUM_COLORS = listOf(
    Color(0xFF00E5FF), // 1. Electric Cyan
    Color(0xFFFFD54F), // 2. Royal Gold
    Color(0xFFFF5C93), // 3. Rose Pink
    Color(0xFFB388FF), // 4. Neon Violet
    Color(0xFF00E676), // 5. Emerald Mint
    Color(0xFFFF7043), // 6. Sunset Orange
    Color(0xFF2979FF), // 7. Sapphire Blue
    Color(0xFFF50057), // 8. Magenta Pulse
    Color(0xFF18FFFF), // 9. Pearl Aqua
    Color(0xFFFF1744)  // 10. Ruby Crimson
)

/**
 * Computes the current live primary & secondary glow colors for her chest Arc Reactor
 * based on the active `GirlfriendReactorEffect` and continuous `spectrumPhase` (0..1).
 */
internal fun resolveReactorEffectColors(
    effect: GirlfriendReactorEffect,
    spectrumPhase: Float
): Pair<Color, Color> {
    return when (effect) {
        GirlfriendReactorEffect.NORMAL_SPECTRUM -> {
            val count = TEN_SPECTRUM_COLORS.size
            val scaled = ((spectrumPhase % 1f) + 1f) % 1f * count
            val idx0 = scaled.toInt() % count
            val idx1 = (idx0 + 1) % count
            val idx2 = (idx0 + 2) % count
            val frac = scaled - scaled.toInt()
            val primary = lerp(TEN_SPECTRUM_COLORS[idx0], TEN_SPECTRUM_COLORS[idx1], frac)
            val secondary = lerp(TEN_SPECTRUM_COLORS[idx1], TEN_SPECTRUM_COLORS[idx2], frac)
            primary to secondary
        }
        GirlfriendReactorEffect.LOVE_HEARTS -> Color(0xFFFF2A7F) to Color(0xFFFF9EC4)
        GirlfriendReactorEffect.FIRE_BLAZE -> Color(0xFFFF3D00) to Color(0xFFFFD600)
        GirlfriendReactorEffect.SWEET_BLOOM -> Color(0xFFFFB6D9) to Color(0xFFFFE082)
        GirlfriendReactorEffect.SOOTHING_AURORA -> Color(0xFF4FC3F7) to Color(0xFFB388FF)
        GirlfriendReactorEffect.COSMIC_LIGHTNING -> Color(0xFF00F0FF) to Color(0xFFFFEA00)
        GirlfriendReactorEffect.STARLIGHT_GALAXY -> Color(0xFF7C4DFF) to Color(0xFFFFD740)
        GirlfriendReactorEffect.CONFETTI_SPARKLE -> Color(0xFFFF4081) to Color(0xFF00E5FF)
    }
}

/**
 * Draws the complete conversation-reactive Chest Arc Reactor effect anchored directly at
 * her triangular chest core (`reactorCenter`). Zero rectangular bounds; purely organic radial,
 * vector, and luminous emoji particle effects!
 */
internal fun DrawScope.drawGirlfriendChestReactorEffect(
    effect: GirlfriendReactorEffect,
    reactorCenter: Offset,
    drawW: Float,
    drawH: Float,
    spectrumPhase: Float,
    particlePhase: Float,
    windPhase: Float,
    smoothMouth: Float,
    isSpeaking: Boolean
) {
    val (primary, secondary) = resolveReactorEffectColors(effect, spectrumPhase)
    val pulseBoost = if (isSpeaking) smoothMouth * 0.55f else sin(windPhase * 1.4f) * 0.14f
    val coreRadius = drawW * (0.155f + pulseBoost * 0.068f)

    // 1. Triangular chest Arc Reactor core tint (precisely shaped to match her chest reactor)
    val triR = drawW * 0.088f
    val triPath = Path().apply {
        moveTo(reactorCenter.x - triR * 0.92f, reactorCenter.y - triR * 0.58f)
        lineTo(reactorCenter.x + triR * 0.92f, reactorCenter.y - triR * 0.58f)
        lineTo(reactorCenter.x, reactorCenter.y + triR * 1.05f)
        close()
    }
    drawPath(
        path = triPath,
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = (0.72f + pulseBoost * 0.25f).coerceIn(0f, 0.96f)),
                primary.copy(alpha = (0.82f + pulseBoost * 0.16f).coerceIn(0f, 0.96f)),
                secondary.copy(alpha = 0.45f)
            ),
            center = reactorCenter,
            radius = triR * 1.35f
        ),
        blendMode = BlendMode.Screen
    )
    drawPath(
        path = triPath,
        color = primary.copy(alpha = 0.85f),
        style = Stroke(width = (drawW * 0.011f).coerceAtLeast(1.8f), join = StrokeJoin.Round)
    )

    // 2. Soft radiant chest halo matching the active mode color
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = (0.45f + pulseBoost * 0.30f).coerceIn(0f, 0.88f)),
                primary.copy(alpha = (0.58f + pulseBoost * 0.26f).coerceIn(0f, 0.92f)),
                secondary.copy(alpha = 0.24f),
                Color.Transparent
            ),
            center = reactorCenter,
            radius = coreRadius * 1.38f
        ),
        radius = coreRadius * 1.38f,
        center = reactorCenter,
        blendMode = BlendMode.Screen
    )

    // 3. Mode-specific animated signatures radiating from the chest Arc Reactor
    when (effect) {
        GirlfriendReactorEffect.NORMAL_SPECTRUM -> drawNormalTenColorSpectrumFx(
            center = reactorCenter,
            drawW = drawW,
            primary = primary,
            secondary = secondary,
            spectrumPhase = spectrumPhase,
            windPhase = windPhase,
            particlePhase = particlePhase
        )
        GirlfriendReactorEffect.LOVE_HEARTS -> drawLoveHeartsFx(
            center = reactorCenter,
            drawW = drawW,
            drawH = drawH,
            particlePhase = particlePhase,
            windPhase = windPhase,
            pulseBoost = pulseBoost
        )
        GirlfriendReactorEffect.FIRE_BLAZE -> drawAngryFireBlazeFx(
            center = reactorCenter,
            drawW = drawW,
            drawH = drawH,
            particlePhase = particlePhase,
            windPhase = windPhase,
            pulseBoost = pulseBoost
        )
        GirlfriendReactorEffect.SWEET_BLOOM -> drawSweetBloomFx(
            center = reactorCenter,
            drawW = drawW,
            drawH = drawH,
            particlePhase = particlePhase,
            windPhase = windPhase
        )
        GirlfriendReactorEffect.SOOTHING_AURORA -> drawSoothingAuroraFx(
            center = reactorCenter,
            drawW = drawW,
            drawH = drawH,
            particlePhase = particlePhase,
            windPhase = windPhase
        )
        GirlfriendReactorEffect.COSMIC_LIGHTNING -> drawCosmicLightningFx(
            center = reactorCenter,
            drawW = drawW,
            windPhase = windPhase,
            particlePhase = particlePhase
        )
        GirlfriendReactorEffect.STARLIGHT_GALAXY -> drawStarlightGalaxyFx(
            center = reactorCenter,
            drawW = drawW,
            drawH = drawH,
            particlePhase = particlePhase,
            windPhase = windPhase
        )
        GirlfriendReactorEffect.CONFETTI_SPARKLE -> drawConfettiSparkleFx(
            center = reactorCenter,
            drawW = drawW,
            drawH = drawH,
            particlePhase = particlePhase,
            windPhase = windPhase
        )
    }
}

/**
 * Mode 1: Free / Normal Moment — 10-color smooth cycling holographic spectrum prism around her chest core.
 */
private fun DrawScope.drawNormalTenColorSpectrumFx(
    center: Offset,
    drawW: Float,
    primary: Color,
    secondary: Color,
    spectrumPhase: Float,
    windPhase: Float,
    particlePhase: Float
) {
    // Expanding translucent spectrum pulse wave
    val waveT = (particlePhase * 1.5f) % 1f
    val waveRadius = drawW * (0.09f + waveT * 0.23f)
    val waveAlpha = (1f - waveT) * 0.55f
    drawCircle(
        color = primary.copy(alpha = waveAlpha),
        radius = waveRadius,
        center = center,
        style = Stroke(width = (drawW * 0.011f).coerceAtLeast(1.6f))
    )

    // 10 orbiting spectrum light gems representing the 10-color reactor cycle
    val orbitR = drawW * 0.145f
    for (i in 0 until 10) {
        val angle = windPhase * 0.85f + (i * (2f * PI.toFloat() / 10f))
        val gemPos = Offset(
            center.x + cos(angle) * orbitR,
            center.y + sin(angle) * orbitR * 0.82f
        )
        val gemColor = TEN_SPECTRUM_COLORS[i]
        val isHighlighted = ((spectrumPhase * 10f).toInt() % 10) == i
        val dotR = drawW * (if (isHighlighted) 0.022f else 0.012f)
        drawCircle(
            color = gemColor.copy(alpha = if (isHighlighted) 0.92f else 0.45f),
            radius = dotR,
            center = gemPos,
            blendMode = BlendMode.Screen
        )
    }

    // Subtle secondary counter-orbit shimmer ring
    drawCircle(
        brush = Brush.sweepGradient(
            colors = listOf(primary.copy(alpha = 0.7f), secondary.copy(alpha = 0.5f), Color.Transparent, primary.copy(alpha = 0.7f)),
            center = center
        ),
        radius = drawW * 0.118f,
        center = center,
        style = Stroke(width = (drawW * 0.008f).coerceAtLeast(1.4f))
    )
}

/**
 * Mode 2: Love / Romantic Talk — Floating 🥰😍😘💕💞❤️ & glowing pink-ruby hearts rising out of her chest!
 */
private fun DrawScope.drawLoveHeartsFx(
    center: Offset,
    drawW: Float,
    drawH: Float,
    particlePhase: Float,
    windPhase: Float,
    pulseBoost: Float
) {
    val heartPink = Color(0xFFFF2E7E)
    val softRose = Color(0xFFFFA8CC)

    // Dual expanding pink heartbeat shockwaves
    for (ring in 0 until 2) {
        val t = (particlePhase * 1.4f + ring * 0.5f) % 1f
        val r = drawW * (0.08f + t * 0.30f)
        drawCircle(
            color = heartPink.copy(alpha = (1f - t) * 0.65f),
            radius = r,
            center = center,
            style = Stroke(width = (drawW * 0.014f * (1f - t * 0.5f)).coerceAtLeast(1.5f))
        )
    }

    // Luminous vector mini-hearts bursting gently around the Arc Reactor
    for (i in 0 until 6) {
        val t = (particlePhase * 1.3f + i / 6f) % 1f
        val spread = (i - 2.5f) * drawW * 0.095f + sin(windPhase * 1.5f + i) * drawW * 0.03f
        val hx = center.x + spread * (0.35f + t * 0.85f)
        val hy = center.y - t * drawH * 0.34f
        val alpha = (sin(t * PI).toFloat()).coerceIn(0f, 1f) * 0.88f
        val hSize = drawW * (0.032f + (i % 3) * 0.008f) * (0.65f + 0.5f * sin(t * PI).toFloat())
        drawVectorHeart(
            center = Offset(hx, hy),
            size = hSize,
            color = if (i % 2 == 0) heartPink.copy(alpha = alpha) else softRose.copy(alpha = alpha)
        )
    }

    // Crisp floating Love Emojis (❤️ 💕 💞 🥰 😍 😘) rising directly out of her chest Arc Reactor!
    val loveEmojis = listOf("❤️", "💕", "🥰", "😍", "😘", "💞", "💖", "❤️")
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textAlign = Paint.Align.CENTER
    }
    loveEmojis.forEachIndexed { idx, emoji ->
        val t = (particlePhase + idx * 0.125f) % 1f
        val sway = sin(t * 2f * PI.toFloat() + idx * 1.1f) * drawW * 0.075f
        val fanX = ((idx % 5) - 2) * drawW * 0.085f * t
        val ex = center.x + fanX + sway
        val ey = center.y - drawH * 0.02f - t * drawH * 0.44f
        val alpha = (sin(t * PI).toFloat()).coerceIn(0f, 1f)
        val scale = 0.65f + 0.55f * sin(t * PI).toFloat() + pulseBoost * 0.12f
        textPaint.textSize = (drawW * 0.088f * scale).coerceIn(18f, 54f)
        textPaint.alpha = (alpha * 255f).toInt().coerceIn(0, 255)
        drawContext.canvas.nativeCanvas.drawText(emoji, ex, ey, textPaint)
    }
}

/**
 * Mode 3: Angry / Quarrel / Oviman — Blazing fireballs, rising flames, fiery flashes (আগুনের গোলা ঝলকানি)!
 */
private fun DrawScope.drawAngryFireBlazeFx(
    center: Offset,
    drawW: Float,
    drawH: Float,
    particlePhase: Float,
    windPhase: Float,
    pulseBoost: Float
) {
    val fireYellow = Color(0xFFFFEE58)
    val fireOrange = Color(0xFFFF6D00)
    val fireRed = Color(0xFFD50000)

    // 1. Intense fiery flash starburst (ঝলকানি) flickering at her chest core
    val flashFlicker = 0.68f + 0.32f * sin(windPhase * 5.2f)
    val rayCount = 10
    for (rIdx in 0 until rayCount) {
        val angle = (rIdx * (2f * PI.toFloat() / rayCount)) + sin(windPhase * 2.4f + rIdx) * 0.14f
        val len = drawW * (0.14f + (rIdx % 2) * 0.09f + pulseBoost * 0.07f) * flashFlicker
        val tip = Offset(center.x + cos(angle) * len, center.y + sin(angle) * len)
        drawLine(
            brush = Brush.linearGradient(
                listOf(fireYellow.copy(alpha = 0.92f), fireOrange.copy(alpha = 0.72f), Color.Transparent),
                start = center,
                end = tip
            ),
            start = center,
            end = tip,
            strokeWidth = (drawW * 0.016f).coerceAtLeast(2.2f),
            cap = StrokeCap.Round,
            blendMode = BlendMode.Screen
        )
    }

    // 2. Flickering layered Bézier flame tongues licking upward from her chest core
    for (f in 0 until 5) {
        val flicker = sin(windPhase * 4.5f + f * 1.4f) * drawW * 0.025f
        val offsetX = (f - 2) * drawW * 0.042f
        val flameH = drawH * (0.11f + (2 - kotlin.math.abs(f - 2)) * 0.032f) * (0.85f + 0.25f * sin(windPhase * 3.8f + f))
        val baseW = drawW * 0.042f
        val flamePath = Path().apply {
            moveTo(center.x + offsetX - baseW, center.y + drawH * 0.02f)
            quadraticTo(
                center.x + offsetX - baseW * 0.6f + flicker,
                center.y - flameH * 0.55f,
                center.x + offsetX + flicker * 1.4f,
                center.y - flameH
            )
            quadraticTo(
                center.x + offsetX + baseW * 0.6f + flicker,
                center.y - flameH * 0.55f,
                center.x + offsetX + baseW,
                center.y + drawH * 0.02f
            )
            close()
        }
        drawPath(
            path = flamePath,
            brush = Brush.verticalGradient(
                colors = listOf(fireYellow.copy(alpha = 0.85f), fireOrange.copy(alpha = 0.78f), fireRed.copy(alpha = 0.45f)),
                startY = center.y - flameH,
                endY = center.y + drawH * 0.02f
            ),
            blendMode = BlendMode.Screen
        )
    }

    // 3. Blazing Fireballs (আগুনের গোলা) launching outward & upward with fiery tails
    for (b in 0 until 7) {
        val t = (particlePhase * 1.65f + b / 7f) % 1f
        val launchAngle = (-PI.toFloat() * 0.88f) + (b / 6f) * (PI.toFloat() * 0.76f)
        val dist = t * drawW * 0.56f
        val bx = center.x + cos(launchAngle) * dist
        val by = center.y + sin(launchAngle) * dist * 1.15f
        val tailX = center.x + cos(launchAngle) * (dist * 0.68f)
        val tailY = center.y + sin(launchAngle) * (dist * 0.68f) * 1.15f
        val alpha = (sin(t * PI).toFloat()).coerceIn(0f, 1f)
        val ballR = drawW * (0.036f + (b % 3) * 0.011f) * (1.1f - t * 0.45f)

        // Comet streak
        drawLine(
            brush = Brush.linearGradient(
                listOf(Color.Transparent, fireRed.copy(alpha = alpha * 0.75f), fireOrange.copy(alpha = alpha * 0.9f)),
                start = Offset(tailX, tailY),
                end = Offset(bx, by)
            ),
            start = Offset(tailX, tailY),
            end = Offset(bx, by),
            strokeWidth = ballR * 0.85f,
            cap = StrokeCap.Round,
            blendMode = BlendMode.Screen
        )
        // Molten glowing fireball sphere
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = alpha * 0.95f),
                    fireYellow.copy(alpha = alpha * 0.92f),
                    fireOrange.copy(alpha = alpha * 0.82f),
                    fireRed.copy(alpha = alpha * 0.45f),
                    Color.Transparent
                ),
                center = Offset(bx, by),
                radius = ballR * 1.7f
            ),
            radius = ballR * 1.7f,
            center = Offset(bx, by),
            blendMode = BlendMode.Screen
        )
    }

    // 4. Crisp fire emojis mixed subtly in the blast for vivid expressiveness
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    for (e in 0 until 4) {
        val t = (particlePhase * 1.45f + e * 0.25f) % 1f
        val ex = center.x + (e - 1.5f) * drawW * 0.16f * t + sin(windPhase * 3f + e) * drawW * 0.025f
        val ey = center.y - t * drawH * 0.34f
        val alpha = (sin(t * PI).toFloat()).coerceIn(0f, 1f)
        textPaint.textSize = (drawW * 0.078f * (0.75f + 0.4f * alpha)).coerceIn(16f, 44f)
        textPaint.alpha = (alpha * 240f).toInt().coerceIn(0, 255)
        drawContext.canvas.nativeCanvas.drawText("🔥", ex, ey, textPaint)
    }
}

/**
 * Mode 4: Sweet / Cute / Soft Talk — Magical pastel cherry-blossom petals, golden starlight & shimmer!
 */
private fun DrawScope.drawSweetBloomFx(
    center: Offset,
    drawW: Float,
    drawH: Float,
    particlePhase: Float,
    windPhase: Float
) {
    val petalPink = Color(0xFFFFB7D5)
    val warmGold = Color(0xFFFFE57F)
    val cottonLavender = Color(0xFFE1BEE7)

    // Delicate cotton-candy golden halo
    val shimmerR = drawW * (0.16f + 0.03f * sin(windPhase * 2f))
    drawCircle(
        brush = Brush.sweepGradient(
            colors = listOf(petalPink.copy(alpha = 0.65f), warmGold.copy(alpha = 0.72f), cottonLavender.copy(alpha = 0.62f), petalPink.copy(alpha = 0.65f)),
            center = center
        ),
        radius = shimmerR,
        center = center,
        style = Stroke(width = (drawW * 0.010f).coerceAtLeast(1.6f))
    )

    // Floating 4-point golden twinkling starlight bursts
    for (s in 0 until 8) {
        val t = (particlePhase * 1.15f + s / 8f) % 1f
        val angle = s * 0.9f + windPhase * 0.55f
        val radius = drawW * (0.08f + t * 0.36f)
        val sx = center.x + cos(angle) * radius
        val sy = center.y + sin(angle) * radius * 0.75f - t * drawH * 0.18f
        val alpha = (sin(t * PI).toFloat()).coerceIn(0f, 1f) * 0.92f
        val starR = drawW * (0.024f + (s % 3) * 0.008f) * (0.6f + 0.5f * sin(windPhase * 3f + s))
        drawFourPointStar(
            center = Offset(sx, sy),
            radius = starR,
            color = if (s % 2 == 0) warmGold.copy(alpha = alpha) else petalPink.copy(alpha = alpha)
        )
    }

    // Drifting sweet blossom emojis (🌸 ✨ 🌷) rising gently from her chest
    val sweetIcons = listOf("🌸", "✨", "🌷", "✨", "🌸", "💫")
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    sweetIcons.forEachIndexed { idx, icon ->
        val t = (particlePhase + idx / sweetIcons.size.toFloat()) % 1f
        val sway = sin(t * 2f * PI.toFloat() + idx * 1.3f) * drawW * 0.11f
        val ix = center.x + sway + ((idx % 3) - 1) * drawW * 0.09f * t
        val iy = center.y - t * drawH * 0.38f
        val alpha = (sin(t * PI).toFloat()).coerceIn(0f, 1f)
        textPaint.textSize = (drawW * 0.078f * (0.7f + 0.4f * alpha)).coerceIn(16f, 44f)
        textPaint.alpha = (alpha * 245f).toInt().coerceIn(0, 255)
        drawContext.canvas.nativeCanvas.drawText(icon, ix, iy, textPaint)
    }
}

/**
 * Mode 5: Sad / Tired / Comforting — Calming moonlight-aqua & lavender healing aurora ripples.
 */
private fun DrawScope.drawSoothingAuroraFx(
    center: Offset,
    drawW: Float,
    drawH: Float,
    particlePhase: Float,
    windPhase: Float
) {
    val moonBlue = Color(0xFF64B5F6)
    val calmLavender = Color(0xFFB388FF)
    val aquaMist = Color(0xFF80DEEA)

    // Slow gentle concentric healing aura waves
    for (w in 0 until 3) {
        val t = (particlePhase * 0.85f + w / 3f) % 1f
        val r = drawW * (0.08f + t * 0.34f)
        val alpha = (1f - t) * 0.52f
        drawCircle(
            color = (if (w % 2 == 0) moonBlue else calmLavender).copy(alpha = alpha),
            radius = r,
            center = center,
            style = Stroke(width = (drawW * 0.012f).coerceAtLeast(1.6f))
        )
    }

    // Floating serene moonlight orbs drifting softly upward
    for (i in 0 until 8) {
        val t = (particlePhase * 0.9f + i / 8f) % 1f
        val px = center.x + sin(windPhase + i * 0.9f) * drawW * 0.19f
        val py = center.y - t * drawH * 0.36f
        val alpha = (sin(t * PI).toFloat()).coerceIn(0f, 1f) * 0.72f
        drawCircle(
            brush = Brush.radialGradient(
                listOf(Color.White.copy(alpha = alpha), aquaMist.copy(alpha = alpha * 0.7f), Color.Transparent),
                center = Offset(px, py),
                radius = drawW * 0.032f
            ),
            radius = drawW * 0.032f,
            center = Offset(px, py),
            blendMode = BlendMode.Screen
        )
    }
}

/**
 * Mode 6: Study / Focus / Work — Crackling cyan-gold electric lightning bolts around her chest core!
 */
private fun DrawScope.drawCosmicLightningFx(
    center: Offset,
    drawW: Float,
    windPhase: Float,
    particlePhase: Float
) {
    val electricCyan = Color(0xFF00F0FF)
    val focusGold = Color(0xFFFFEA00)

    // 6 jagged animated lightning arcs snapping outward from the triangular reactor
    for (bolt in 0 until 6) {
        val baseAngle = bolt * (PI.toFloat() / 3f) + windPhase * 0.65f
        val maxLen = drawW * (0.24f + 0.08f * sin(windPhase * 5f + bolt * 2f))
        val path = Path().apply {
            moveTo(center.x, center.y)
            var prevX = center.x
            var prevY = center.y
            for (seg in 1..4) {
                val frac = seg / 4f
                val jitter = sin(windPhase * 9f + bolt * 3.1f + seg * 2.4f) * drawW * 0.038f
                val perpX = -sin(baseAngle) * jitter
                val perpY = cos(baseAngle) * jitter
                val nx = center.x + cos(baseAngle) * maxLen * frac + perpX
                val ny = center.y + sin(baseAngle) * maxLen * frac + perpY
                lineTo(nx, ny)
                prevX = nx
                prevY = ny
            }
        }
        val boltColor = if (bolt % 2 == 0) electricCyan else focusGold
        drawPath(
            path = path,
            color = boltColor.copy(alpha = 0.85f),
            style = Stroke(width = (drawW * 0.011f).coerceAtLeast(1.8f), cap = StrokeCap.Round, join = StrokeJoin.Miter),
            blendMode = BlendMode.Screen
        )
        drawPath(
            path = path,
            color = Color.White.copy(alpha = 0.72f),
            style = Stroke(width = (drawW * 0.005f).coerceAtLeast(1f), cap = StrokeCap.Round)
        )
    }

    // Crisp tactical pulsing ring
    val pulseT = (particlePhase * 2f) % 1f
    drawCircle(
        color = electricCyan.copy(alpha = (1f - pulseT) * 0.62f),
        radius = drawW * (0.10f + pulseT * 0.22f),
        center = center,
        style = Stroke(width = 1.8f)
    )
}

/**
 * Mode 7: Music / Poetry / Night / Dreams — Swirling cosmic galaxy stardust & twinkling stars!
 */
private fun DrawScope.drawStarlightGalaxyFx(
    center: Offset,
    drawW: Float,
    drawH: Float,
    particlePhase: Float,
    windPhase: Float
) {
    val nebulaViolet = Color(0xFF9C6BFF)
    val starGold = Color(0xFFFFDF6B)
    val stardustCyan = Color(0xFF40C4FF)

    // Swirling galaxy spiral arms of glowing stardust
    for (i in 0 until 14) {
        val t = (particlePhase + i / 14f) % 1f
        val spiralAngle = t * 4f * PI.toFloat() + windPhase + (i % 2) * PI.toFloat()
        val r = drawW * (0.06f + t * 0.34f)
        val gx = center.x + cos(spiralAngle) * r
        val gy = center.y + sin(spiralAngle) * r * 0.72f - t * drawH * 0.14f
        val alpha = (sin(t * PI).toFloat()).coerceIn(0f, 1f) * 0.9f
        val dotColor = when (i % 3) {
            0 -> starGold
            1 -> nebulaViolet
            else -> stardustCyan
        }
        drawFourPointStar(
            center = Offset(gx, gy),
            radius = drawW * (0.018f + (i % 3) * 0.007f),
            color = dotColor.copy(alpha = alpha)
        )
    }

    // Musical / dreamy floating moon & star icons
    val icons = listOf("✨", "⭐", "🌙", "🎵")
    val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { textAlign = Paint.Align.CENTER }
    icons.forEachIndexed { idx, icon ->
        val t = (particlePhase * 0.95f + idx * 0.25f) % 1f
        val ix = center.x + cos(windPhase + idx * 1.6f) * drawW * 0.22f * (0.4f + t * 0.7f)
        val iy = center.y - t * drawH * 0.36f
        val alpha = (sin(t * PI).toFloat()).coerceIn(0f, 1f)
        textPaint.textSize = (drawW * 0.075f).coerceIn(16f, 42f)
        textPaint.alpha = (alpha * 240f).toInt().coerceIn(0, 255)
        drawContext.canvas.nativeCanvas.drawText(icon, ix, iy, textPaint)
    }
}

/**
 * Mode 8: Funny / Laughter / Playful Teasing — Bouncing rainbow bubbles & sparkling confetti!
 */
private fun DrawScope.drawConfettiSparkleFx(
    center: Offset,
    drawW: Float,
    drawH: Float,
    particlePhase: Float,
    windPhase: Float
) {
    for (i in 0 until 12) {
        val t = (particlePhase * 1.4f + i / 12f) % 1f
        val angle = (-PI.toFloat() * 0.92f) + (i / 11f) * (PI.toFloat() * 0.84f)
        val dist = t * drawW * 0.52f
        val cx = center.x + cos(angle) * dist + sin(windPhase * 2f + i) * drawW * 0.03f
        val cy = center.y + sin(angle) * dist * 1.1f
        val alpha = (sin(t * PI).toFloat()).coerceIn(0f, 1f) * 0.92f
        val col = TEN_SPECTRUM_COLORS[i % TEN_SPECTRUM_COLORS.size]
        val r = drawW * (0.018f + (i % 3) * 0.008f)
        if (i % 2 == 0) {
            // Iridescent soap bubble
            drawCircle(
                color = col.copy(alpha = alpha * 0.35f),
                radius = r,
                center = Offset(cx, cy)
            )
            drawCircle(
                color = col.copy(alpha = alpha),
                radius = r,
                center = Offset(cx, cy),
                style = Stroke(width = 1.6f)
            )
        } else {
            // Golden/rainbow sparkle star
            drawFourPointStar(
                center = Offset(cx, cy),
                radius = r * 1.25f,
                color = col.copy(alpha = alpha)
            )
        }
    }
}

private fun DrawScope.drawVectorHeart(center: Offset, size: Float, color: Color) {
    val path = Path().apply {
        val x = center.x
        val y = center.y
        moveTo(x, y + size * 0.55f)
        cubicTo(x - size * 1.15f, y - size * 0.08f, x - size * 0.62f, y - size * 0.95f, x, y - size * 0.32f)
        cubicTo(x + size * 0.62f, y - size * 0.95f, x + size * 1.15f, y - size * 0.08f, x, y + size * 0.55f)
        close()
    }
    drawPath(path = path, color = color, blendMode = BlendMode.Screen)
}

private fun DrawScope.drawFourPointStar(center: Offset, radius: Float, color: Color) {
    val inner = radius * 0.28f
    val path = Path().apply {
        moveTo(center.x, center.y - radius)
        lineTo(center.x + inner, center.y - inner)
        lineTo(center.x + radius, center.y)
        lineTo(center.x + inner, center.y + inner)
        lineTo(center.x, center.y + radius)
        lineTo(center.x - inner, center.y + inner)
        lineTo(center.x - radius, center.y)
        lineTo(center.x - inner, center.y - inner)
        close()
    }
    drawPath(path = path, color = color, blendMode = BlendMode.Screen)
}
