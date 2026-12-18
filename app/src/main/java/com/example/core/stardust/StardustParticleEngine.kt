package com.example.core.stardust

import android.graphics.Bitmap
import android.graphics.Color as AndroidColor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Single glowing starlight dot inside the Iron Man center-stage 3D Particle Hologram.
 * Coordinates [x], [y], [z] are normalized to [-1f..1f] around the Arc Reactor + Face center.
 */
data class StardustPoint(
    val x: Float,
    val y: Float,
    val z: Float,
    val colorArgb: Int,
    val radiusScale: Float,
    val twinklePhase: Float,
    val twinkleSpeed: Float,
    val edgeWeight: Float
)

data class StardustHologramState(
    val isActive: Boolean = false,
    val isMaterializing: Boolean = false,
    val title: String = "",
    val subjectPrompt: String = "",
    val spokenDetails: String = "",
    val autoSpin: Boolean = false,
    val isGlobeSphere: Boolean = false,
    val points: List<StardustPoint> = emptyList(),
    val generationToken: Long = 0L,
    val errorMessage: String? = null
)

sealed interface StardustCommand {
    data class Project(val subjectPrompt: String, val isGlobeHint: Boolean = false) : StardustCommand
    data object Dismiss : StardustCommand
}

/**
 * Advanced 3D Stardust Point-Cloud Engine that lives directly on the HUD Arc Reactor + Holographic Face
 * stage (completely independent of Holo-Canvas).
 *
 * - Converts ANY real AI/photographic bitmap (animals, birds, fish, humans, plants, vehicles, objects)
 *   into a crisp ~2,200-dot 3D depth-layered starlight silhouette with Sobel edge highlighting &
 *   automatic background removal.
 * - Includes instant 0.01s procedural 3D point clouds for iconic cosmic shapes (Earth globe with
 *   stylized continents & orbit ring, Saturn, Heart, Atom, DNA Helix, Star) so responses feel magical
 *   even before network imagery finishes or when offline.
 */
object StardustParticleEngine {

    private const val DEFAULT_POINT_COUNT = 2_200
    private const val SAMPLE_GRID_DIM = 160

    fun detectCommand(
        rawPrompt: String,
        isStardustActive: Boolean,
        isHoloCanvasOpen: Boolean
    ): StardustCommand? {
        val text = rawPrompt.trim()
        if (text.length < 3) return null
        val lower = text.lowercase()

        // Explicit Holo-Canvas / AR Camera / YouTube / Formula / Storyboard commands belong strictly to Holo-Canvas
        val explicitCanvasTokens = listOf(
            "হোলো ক্যানভাস", "হলো ক্যানভাস", "ভালো ক্যানভাস", "হ্যালো ক্যানভাস", "ক্যানভাসে", "ক্যানভাস",
            "holo canvas", "holo-canvas", "holocanvas",
            "ক্যামেরা", "camera", "ফর্মুলা", "formula", "ইউটিউব", "youtube",
            "স্টোরিবোর্ড", "storyboard", "অ্যানিমেশন বানাও"
        )
        if (explicitCanvasTokens.any { lower.contains(it) }) return null
        if (isHoloCanvasOpen) return null

        // Dismiss / reset active Stardust Hologram back into twinkling stars
        if (isStardustActive) {
            val dismissPhrases = listOf(
                "হলোগ্রাম বন্ধ", "বিন্দু ছবি বন্ধ", "তারা ছবি বন্ধ", "ছবি বন্ধ", "ছবি সরাও", "হলোগ্রাম সরাও",
                "আগের মতো করো", "আগের মত করো", "স্বাভাবিক করো", "বন্ধ করো", "মুছে দাও", "হটাও", "সরিয়ে দাও",
                "close hologram", "hide hologram", "clear hologram", "reset particles", "dismiss hologram",
                "stop hologram", "back to reactor", "back to normal"
            )
            if (dismissPhrases.any { lower.contains(it) }) {
                return StardustCommand.Dismiss
            }
        }

        // Explicit dot/star/stardust hologram keywords always win
        val hasStardustWords = listOf(
            "বিন্দু দিয়ে", "বিন্দু দিয়ে", "বিন্দুর", "তারা দিয়ে", "তারা দিয়ে", "তারার", "পার্টিকেল",
            "ডট দিয়ে", "ডট দিয়ে", "লোগোর ওপর", "লোগোর উপর", "লোগোর ওখানে", "লোগোর জায়গায়",
            "লোগোতে", "মাঝখানে দেখাও", "হলোগ্রাম", "হলোগ্রাফি", "হলোগ্রাফিক", "প্রতিচ্ছবি",
            "with dots", "with stars", "starlight", "stardust", "particle", "hologram", "holographic"
        ).any { lower.contains(it) }

        val hasVisualNoun = listOf(
            "ছবি", "ফটো", "পিকচার", "চিত্র", "নকশা", "মডেল", "আকৃতি", "রূপ", "গ্লোব",
            "image", "photo", "picture", "model", "globe", "draw"
        ).any { lower.contains(it) }

        val hasCreateOrShowVerb = listOf(
            "তৈরি", "বানাও", "বানা", "দেখাও", "আঁকো", "আঁক", "সাজাও", "দাও", "প্রজেক্ট",
            "create", "make", "show", "generate", "project", "build", "render", "form", "draw", "display"
        ).any { lower.contains(it) }

        // Do not hijack plain app/settings/screenshot requests
        val nonVisualBlockers = listOf(
            "স্ক্রিনশট", "screenshot", "সেভ করা ফটো", "গ্যালারি", "gallery", "ফটো পাঠা", "send photo",
            "ফটো সিডিউল", "schedule photo", "র‍্যাম", "রাম ক্লিয়ার", "নোটিফিকেশন", "ভলিউম", "হোয়াটসঅ্যাপ",
            "whatsapp", "ফেসবুক", "facebook", "ভিডিও", "video", "গান", "song", "সেলফি", "selfie",
            "স্ক্যান", "scan", "পাসওয়ার্ড", "কল করো", "মেসেজ"
        )
        if (!hasStardustWords && nonVisualBlockers.any { lower.contains(it) }) return null

        val isGlobeExplicit = listOf(
            "পৃথিবী", "পৃথিবীর", "ধরিত্রী", "বিশ্বগ্লোব", "গ্লোব", "earth", "planet earth", "world globe"
        ).any { lower.contains(it) }

        val shouldTrigger = hasStardustWords ||
            (hasVisualNoun && hasCreateOrShowVerb) ||
            (isGlobeExplicit && (hasVisualNoun || hasCreateOrShowVerb))

        if (!shouldTrigger) return null

        // Never falsely trigger on super-generic sentences without any visual object
        val cleanedSubject = extractCleanSubject(text)
        if (cleanedSubject.length < 2) return null

        return StardustCommand.Project(
            subjectPrompt = cleanedSubject,
            isGlobeHint = isGlobeExplicit
        )
    }

    private fun extractCleanSubject(raw: String): String {
        var s = raw.trim()
        val removals = listOf(
            "হে জার্ভিস", "হ্যালো জার্ভিস", "ওকে জার্ভিস", "জার্ভিস", "hey jarvis", "jarvis",
            "অসংখ্য বিন্দু দিয়ে", "অসংখ্য বিন্দু দিয়ে", "ছোট ছোট তারা দিয়ে", "ছোট ছোট তারা দিয়ে",
            "বিন্দু বিন্দু তারা দিয়ে", "বিন্দু বিন্দু তারা দিয়ে", "বিন্দু বিন্দু",
            "বিন্দু দিয়ে", "বিন্দু দিয়ে", "তারা দিয়ে", "তারা দিয়ে", "তারার মতো", "তারার মত",
            "ডট দিয়ে", "ডট দিয়ে", "পার্টিকেল দিয়ে", "পার্টিকেল দিয়ে",
            "হলোগ্রাফির ছবি", "হলোগ্রাফিক ছবি", "হলোগ্রামের ছবি", "হলোগ্রাম", "হলোগ্রাফি", "হলোগ্রাফিক",
            "তৈরি করে দাও", "তৈরি করো", "তৈরি কর", "তৈরি করে", "বানিয়ে দাও", "বানিয়ে দাও",
            "বানাও", "দেখাও", "এঁকে দাও", "আঁকো", "করে দাও", "সাজিয়ে দাও", "সাজিয়ে দাও",
            "একটা", "একটি", "আমাকে", "আমার", "ওখানে", "লোগোর ওপর", "লোগোর উপর",
            "ছবি", "ফটো", "পিকচার", "চিত্র",
            "made of stars", "made of dots", "with stars", "with dots", "particle hologram",
            "hologram of", "holographic", "hologram", "create a", "create an", "create",
            "make a", "make an", "make", "show me a", "show me an", "show me", "show a", "show",
            "generate a", "generate an", "generate", "draw a", "draw an", "draw", "please", "image of",
            "picture of", "photo of"
        )
        for (token in removals) {
            s = s.replace(token, " ", ignoreCase = true)
        }
        return s.replace(Regex("\\s+"), " ").trim(' ', ',', '.', '।', '?', '!', ':', '-')
            .ifBlank { raw.trim() }
    }

    /**
     * Checks if the user asked for an iconic instant 3D cosmic/geometric model that can be
     * rendered immediately (0.01s, even offline) in breathtaking true 3D volume.
     */
    fun buildInstantProceduralModel(subjectPrompt: String): Triple<List<StardustPoint>, Boolean, Boolean>? {
        val lower = subjectPrompt.lowercase()
        return when {
            listOf("পৃথিবী", "পৃথিবীর", "ধরিত্রী", "গ্লোব", "earth", "globe", "world", "planet earth")
                .any { lower.contains(it) } &&
                !lower.contains("মানচিত্র") && !lower.contains("flag") -> {
                Triple(generateEarthGlobePoints(DEFAULT_POINT_COUNT), true, true)
            }

            listOf("শনি", "saturn", "ringed planet").any { lower.contains(it) } -> {
                Triple(generateSaturnPoints(DEFAULT_POINT_COUNT), true, true)
            }

            listOf("হৃদয়", "হৃদয়", "ভালোবাসা", "হার্ট", "heart", "love heart").any { lower.contains(it) } -> {
                Triple(generateHeartPoints(DEFAULT_POINT_COUNT), true, false)
            }

            listOf("পরমাণু", "অ্যাটম", "atom", "molecule").any { lower.contains(it) } -> {
                Triple(generateAtomPoints(DEFAULT_POINT_COUNT), true, false)
            }

            listOf("ডিএনএ", "dna", "helix").any { lower.contains(it) } -> {
                Triple(generateDnaHelixPoints(DEFAULT_POINT_COUNT), true, false)
            }

            else -> null
        }
    }

    /**
     * Converts ANY bitmap (animal, bird, fish, human, plant, monument, vehicle, object) into a
     * luminous 3D relief Stardust Point Cloud (~2,200 sparkling dots).
     */
    suspend fun sampleBitmapToStardustPoints(
        bitmap: Bitmap,
        targetCount: Int = DEFAULT_POINT_COUNT,
        isGlobeSphere: Boolean = false
    ): List<StardustPoint> = withContext(Dispatchers.Default) {
        val w = SAMPLE_GRID_DIM
        val h = SAMPLE_GRID_DIM
        val scaled = if (bitmap.width == w && bitmap.height == h) {
            bitmap
        } else {
            Bitmap.createScaledBitmap(bitmap, w, h, true)
        }
        val pixels = IntArray(w * h)
        scaled.getPixels(pixels, 0, w, 0, 0, w, h)
        if (scaled !== bitmap) {
            scaled.recycle()
        }

        // Estimate background color from outer border pixels (for crisp silhouette cutout!)
        var br = 0L; var bg = 0L; var bb = 0L; var bCount = 0L
        for (x in 0 until w step 2) {
            val top = pixels[x]
            val bot = pixels[(h - 1) * w + x]
            if (AndroidColor.alpha(top) > 120) {
                br += AndroidColor.red(top); bg += AndroidColor.green(top); bb += AndroidColor.blue(top); bCount++
            }
            if (AndroidColor.alpha(bot) > 120) {
                br += AndroidColor.red(bot); bg += AndroidColor.green(bot); bb += AndroidColor.blue(bot); bCount++
            }
        }
        for (y in 0 until h step 2) {
            val left = pixels[y * w]
            val right = pixels[y * w + (w - 1)]
            if (AndroidColor.alpha(left) > 120) {
                br += AndroidColor.red(left); bg += AndroidColor.green(left); bb += AndroidColor.blue(left); bCount++
            }
            if (AndroidColor.alpha(right) > 120) {
                br += AndroidColor.red(right); bg += AndroidColor.green(right); bb += AndroidColor.blue(right); bCount++
            }
        }
        val avgBr = if (bCount > 0) (br / bCount).toInt() else 0
        val avgBg = if (bCount > 0) (bg / bCount).toInt() else 0
        val avgBb = if (bCount > 0) (bb / bCount).toInt() else 0
        val bgLuma = 0.299f * avgBr + 0.587f * avgBg + 0.114f * avgBb

        val luma = FloatArray(w * h)
        val alphaArr = FloatArray(w * h)
        for (i in 0 until w * h) {
            val p = pixels[i]
            val a = AndroidColor.alpha(p) / 255f
            alphaArr[i] = a
            luma[i] = (0.299f * AndroidColor.red(p) + 0.587f * AndroidColor.green(p) + 0.114f * AndroidColor.blue(p)) / 255f
        }

        // Compute Sobel edge magnitude + subject foreground weight
        val weight = FloatArray(w * h)
        val edge = FloatArray(w * h)
        var maxWeight = 0.001f

        for (y in 1 until h - 1) {
            for (x in 1 until w - 1) {
                val idx = y * w + x
                val a = alphaArr[idx]
                if (a < 0.18f) continue

                val p = pixels[idx]
                val r = AndroidColor.red(p)
                val g = AndroidColor.green(p)
                val b = AndroidColor.blue(p)

                val gx = -luma[(y - 1) * w + (x - 1)] + luma[(y - 1) * w + (x + 1)] -
                    2f * luma[y * w + (x - 1)] + 2f * luma[y * w + (x + 1)] -
                    luma[(y + 1) * w + (x - 1)] + luma[(y + 1) * w + (x + 1)]
                val gy = -luma[(y - 1) * w + (x - 1)] - 2f * luma[(y - 1) * w + x] - luma[(y - 1) * w + (x + 1)] +
                    luma[(y + 1) * w + (x - 1)] + 2f * luma[(y + 1) * w + x] + luma[(y + 1) * w + (x + 1)]
                val edgeMag = sqrt(gx * gx + gy * gy).coerceIn(0f, 1.5f)
                edge[idx] = edgeMag

                val colorDistBg = (abs(r - avgBr) + abs(g - avgBg) + abs(b - avgBb)) / (255f * 3f)
                val sat = run {
                    val mx = max(r, max(g, b))
                    val mn = min(r, min(g, b))
                    if (mx == 0) 0f else (mx - mn).toFloat() / mx
                }

                // Suppress flat border backgrounds cleanly so silhouette shines as pure floating stars!
                val nx = (x.toFloat() / w) * 2f - 1f
                val ny = (y.toFloat() / h) * 2f - 1f
                val rad = sqrt(nx * nx + ny * ny)
                val bgCut = when {
                    bgLuma < 0.16f && luma[idx] < 0.08f && edgeMag < 0.10f -> 0.05f
                    colorDistBg < 0.075f && edgeMag < 0.12f && rad > 0.42f -> 0.08f
                    else -> 1f
                }

                val centerBias = (1.18f - rad * 0.42f).coerceIn(0.32f, 1.15f)
                val rawScore = (edgeMag * 2.85f + colorDistBg * 1.15f + luma[idx] * 0.55f + sat * 0.45f) *
                    bgCut * centerBias * a
                weight[idx] = rawScore
                if (rawScore > maxWeight) maxWeight = rawScore
            }
        }

        // Stratified cell sampling guarantees crisp coverage with zero clumps or holes
        val rng = Random(bitmap.hashCode().toLong() xor 0x5A3E7CL)
        val candidates = ArrayList<Pair<Int, Float>>(targetCount * 2)
        val cellStep = 2
        for (y in 2 until h - 2 step cellStep) {
            for (x in 2 until w - 2 step cellStep) {
                var bestIdx = y * w + x
                var bestW = -1f
                for (dy in 0 until cellStep) {
                    for (dx in 0 until cellStep) {
                        val cIdx = (y + dy) * w + (x + dx)
                        if (weight[cIdx] > bestW) {
                            bestW = weight[cIdx]
                            bestIdx = cIdx
                        }
                    }
                }
                val normW = bestW / maxWeight
                if (normW > 0.08f) {
                    candidates.add(bestIdx to (normW * (0.72f + rng.nextFloat() * 0.56f)))
                }
            }
        }

        candidates.sortByDescending { it.second }
        val chosen = candidates.take(targetCount)

        // Build luminous 3D point cloud from top weighted candidates
        val points = ArrayList<StardustPoint>(chosen.size + 120)
        for ((idx, score) in chosen) {
            val px = idx % w
            val py = idx / w
            val jitterX = (rng.nextFloat() - 0.5f) * 0.012f
            val jitterY = (rng.nextFloat() - 0.5f) * 0.012f
            val nx = ((px.toFloat() / w) * 2f - 1f) * 0.90f + jitterX
            val ny = ((py.toFloat() / h) * 2f - 1f) * 0.90f + jitterY

            val radSq = (nx * nx + ny * ny).coerceIn(0f, 1.0f)
            val relief = luma[idx]
            val eNorm = (edge[idx] / 0.85f).coerceIn(0f, 1f)

            val nz = if (isGlobeSphere && radSq < 0.96f) {
                val hemisphere = sqrt(1f - radSq.coerceAtMost(0.95f)) * 0.88f
                val frontOrBack = if (rng.nextFloat() < 0.25f) -0.65f else 1f
                (hemisphere * frontOrBack + (rng.nextFloat() - 0.5f) * 0.04f).coerceIn(-0.9f, 0.9f)
            } else {
                // Smooth sculpted 3D relief so dragging left/right reveals true depth!
                val dome = (1f - radSq).coerceAtLeast(0f) * 0.34f
                val depth = dome + (relief - 0.35f) * 0.26f + (rng.nextFloat() - 0.5f) * 0.08f
                depth.coerceIn(-0.55f, 0.55f)
            }

            // Blend sampled hue gently with luminous holographic cyan/gold starlight
            val p = pixels[idx]
            val origR = AndroidColor.red(p)
            val origG = AndroidColor.green(p)
            val origB = AndroidColor.blue(p)
            val useGoldHighlight = eNorm > 0.62f && rng.nextFloat() < 0.38f
            val tintR = if (useGoldHighlight) 255 else 110
            val tintG = if (useGoldHighlight) 226 else 245
            val tintB = if (useGoldHighlight) 138 else 255
            val tintMix = if (eNorm > 0.55f) 0.42f else 0.24f
            val finalR = (origR * (1f - tintMix) + tintR * tintMix + 28f).toInt().coerceIn(40, 255)
            val finalG = (origG * (1f - tintMix) + tintG * tintMix + 28f).toInt().coerceIn(60, 255)
            val finalB = (origB * (1f - tintMix) + tintB * tintMix + 28f).toInt().coerceIn(70, 255)

            val radiusScale = (0.72f + eNorm * 0.72f + relief * 0.28f + rng.nextFloat() * 0.22f)
                .coerceIn(0.65f, 1.85f)

            points.add(
                StardustPoint(
                    x = nx,
                    y = ny,
                    z = nz,
                    colorArgb = AndroidColor.argb(255, finalR, finalG, finalB),
                    radiusScale = radiusScale,
                    twinklePhase = rng.nextFloat() * (2f * PI.toFloat()),
                    twinkleSpeed = 1.6f + rng.nextFloat() * 2.8f,
                    edgeWeight = eNorm
                )
            )
        }

        // Add subtle orbiting ambient star-dust halo around the subject
        val haloCount = 110
        for (i in 0 until haloCount) {
            val ang = (i.toFloat() / haloCount) * 2f * PI.toFloat() + rng.nextFloat() * 0.14f
            val dist = 0.88f + rng.nextFloat() * 0.28f
            val isGold = i % 3 == 0
            points.add(
                StardustPoint(
                    x = cos(ang) * dist,
                    y = sin(ang) * dist * 0.90f,
                    z = (rng.nextFloat() - 0.5f) * 0.55f,
                    colorArgb = if (isGold) AndroidColor.argb(255, 255, 224, 130) else AndroidColor.argb(255, 118, 240, 255),
                    radiusScale = 0.45f + rng.nextFloat() * 0.55f,
                    twinklePhase = rng.nextFloat() * (2f * PI.toFloat()),
                    twinkleSpeed = 2.0f + rng.nextFloat() * 3.0f,
                    edgeWeight = 0.2f
                )
            )
        }

        // Deterministic angle sort produces mesmerizing swirling assembly
        points.sortBy { atan2(it.y.toDouble(), it.x.toDouble()) }
        points
    }

    /**
     * Stunning 3D rotating Earth Globe made strictly of twinkling ocean-cyan, emerald/gold landmass,
     * polar-white ice, and subtle golden orbital stardust ring.
     */
    fun generateEarthGlobePoints(count: Int = DEFAULT_POINT_COUNT): List<StardustPoint> {
        val rng = Random(42_2026L)
        val sphereCount = (count * 0.88f).toInt()
        val ringCount = count - sphereCount
        val points = ArrayList<StardustPoint>(count)
        val goldenAngle = PI * (3.0 - sqrt(5.0))
        val radius = 0.78f

        for (i in 0 until sphereCount) {
            val yUnit = 1f - (i.toFloat() / (sphereCount - 1).coerceAtLeast(1)) * 2f
            val ringRad = sqrt((1f - yUnit * yUnit).coerceAtLeast(0f))
            val theta = goldenAngle * i
            val xUnit = (cos(theta) * ringRad).toFloat()
            val zUnit = (sin(theta) * ringRad).toFloat()

            // Geographic latitude [-90..90] and longitude [-180..180]
            val lat = Math.toDegrees(kotlin.math.asin(yUnit.toDouble().coerceIn(-1.0, 1.0))).toFloat()
            val lon = Math.toDegrees(atan2(zUnit.toDouble(), xUnit.toDouble())).toFloat()

            val isPolar = abs(lat) > 71f
            val isLand = !isPolar && isStylizedEarthLand(lat, lon)

            // Skip ~38% of open ocean dots so bright continents & glowing coastlines pop dramatically in 3D!
            if (!isPolar && !isLand && rng.nextFloat() < 0.36f) {
                continue
            }

            val color = when {
                isPolar -> AndroidColor.argb(255, 224, 248, 255)
                isLand -> {
                    val goldenCity = rng.nextFloat() < 0.22f
                    if (goldenCity) {
                        AndroidColor.argb(255, 255, 222, 128) // glowing city lights!
                    } else {
                        AndroidColor.argb(255, 62, 242, 168) // emerald-cyan continents
                    }
                }
                else -> AndroidColor.argb(255, 36, 188, 255) // deep luminous ocean cyan
            }

            val rScale = when {
                isLand -> 0.95f + rng.nextFloat() * 0.65f
                isPolar -> 0.82f + rng.nextFloat() * 0.45f
                else -> 0.56f + rng.nextFloat() * 0.40f
            }

            points.add(
                StardustPoint(
                    x = xUnit * radius,
                    y = -yUnit * radius,
                    z = zUnit * radius,
                    colorArgb = color,
                    radiusScale = rScale,
                    twinklePhase = rng.nextFloat() * (2f * PI.toFloat()),
                    twinkleSpeed = 1.6f + rng.nextFloat() * 2.6f,
                    edgeWeight = if (isLand) 1f else 0.35f
                )
            )
        }

        // Delicate tilted golden satellite / orbital starlight ring around Earth
        val tiltRad = Math.toRadians(23.5)
        for (i in 0 until ringCount) {
            val a = (i.toFloat() / ringCount) * 2f * PI.toFloat()
            val rx = cos(a) * (0.98f + rng.nextFloat() * 0.08f)
            val rz = sin(a) * (0.98f + rng.nextFloat() * 0.08f)
            val ry = (rz * sin(tiltRad)).toFloat()
            val finalZ = (rz * cos(tiltRad)).toFloat()
            points.add(
                StardustPoint(
                    x = rx,
                    y = ry,
                    z = finalZ,
                    colorArgb = if (i % 4 == 0) AndroidColor.argb(255, 255, 224, 128) else AndroidColor.argb(255, 110, 240, 255),
                    radiusScale = 0.55f + rng.nextFloat() * 0.55f,
                    twinklePhase = rng.nextFloat() * (2f * PI.toFloat()),
                    twinkleSpeed = 2.2f + rng.nextFloat() * 2.6f,
                    edgeWeight = 0.5f
                )
            )
        }
        return points
    }

    private fun isStylizedEarthLand(lat: Float, lon: Float): Boolean {
        // North America
        if (lat in 15f..68f && lon in -132f..-62f) {
            if (lat < 26f && lon > -86f) return false
            return true
        }
        // Greenland
        if (lat in 60f..78f && lon in -55f..-18f) return true
        // South America
        if (lat in -52f..12f && lon in -79f..-36f) {
            val center = -58f + (lat + 15f) * 0.25f
            return abs(lon - center) < (19f - max(0f, -lat - 18f) * 0.42f)
        }
        // Europe
        if (lat in 37f..68f && lon in -10f..40f) return true
        // Africa
        if (lat in -34f..35f && lon in -16f..50f) {
            val width = if (lat > 5f) 32f else 18f - max(0f, -lat - 5f) * 0.35f
            return abs(lon - 18f) < width
        }
        // Asia + India / Bengal / Middle East / SE Asia
        if (lat in 8f..70f && lon in 38f..145f) {
            if (lat < 22f && lon in 52f..68f) return false // Arabian Sea
            if (lat < 21f && lon in 83f..98f) return false // Bay of Bengal
            return true
        }
        // Australia
        if (lat in -38f..-12f && lon in 114f..152f) return true
        // Japan / Indonesia hints
        if (lat in -6f..6f && lon in 102f..132f) return true
        return false
    }

    private fun generateSaturnPoints(count: Int): List<StardustPoint> {
        val rng = Random(77_001L)
        val bodyCount = (count * 0.50f).toInt()
        val ringCount = count - bodyCount
        val points = ArrayList<StardustPoint>(count)
        val golden = PI * (3.0 - sqrt(5.0))
        val r = 0.48f

        for (i in 0 until bodyCount) {
            val y = 1f - (i.toFloat() / bodyCount) * 2f
            val rr = sqrt((1f - y * y).coerceAtLeast(0f))
            val th = golden * i
            val band = abs(sin(y * 12f))
            val col = if (band > 0.5f) AndroidColor.argb(255, 255, 212, 128) else AndroidColor.argb(255, 232, 168, 92)
            points.add(
                StardustPoint(
                    x = (cos(th) * rr * r).toFloat(),
                    y = y * r * 0.90f,
                    z = (sin(th) * rr * r).toFloat(),
                    colorArgb = col,
                    radiusScale = 0.8f + rng.nextFloat() * 0.55f,
                    twinklePhase = rng.nextFloat() * 6.28f,
                    twinkleSpeed = 1.8f + rng.nextFloat() * 2.4f,
                    edgeWeight = 0.7f
                )
            )
        }
        val tilt = Math.toRadians(22.0)
        for (i in 0 until ringCount) {
            val a = rng.nextFloat() * 2f * PI.toFloat()
            val d = 0.64f + rng.nextFloat() * 0.40f
            val px = cos(a) * d
            val pz = sin(a) * d
            val col = if (d in 0.80f..0.85f) AndroidColor.argb(255, 112, 238, 255)
            else AndroidColor.argb(255, 255, 232, 166)
            points.add(
                StardustPoint(
                    x = px,
                    y = (pz * sin(tilt)).toFloat(),
                    z = (pz * cos(tilt)).toFloat(),
                    colorArgb = col,
                    radiusScale = 0.62f + rng.nextFloat() * 0.55f,
                    twinklePhase = rng.nextFloat() * 6.28f,
                    twinkleSpeed = 2.0f + rng.nextFloat() * 2.5f,
                    edgeWeight = 0.8f
                )
            )
        }
        return points
    }

    private fun generateHeartPoints(count: Int): List<StardustPoint> {
        val rng = Random(143_2026L)
        val points = ArrayList<StardustPoint>(count)
        for (i in 0 until count) {
            val t = rng.nextFloat() * 2f * PI.toFloat()
            val fill = sqrt(rng.nextFloat()).coerceIn(0.18f, 1.0f)
            val hx = 16f * sin(t) * sin(t) * sin(t)
            val hy = 13f * cos(t) - 5f * cos(2f * t) - 2f * cos(3f * t) - cos(4f * t)
            val x = (hx / 18f) * fill * 0.86f
            val y = -(hy / 18f) * fill * 0.86f
            val z = (1f - fill * 0.65f) * (if (rng.nextBoolean()) 0.32f else -0.32f) * (0.5f + rng.nextFloat() * 0.5f)
            val col = if (fill > 0.88f) AndroidColor.argb(255, 255, 210, 230) else AndroidColor.argb(255, 255, 92, 148)
            points.add(
                StardustPoint(x, y, z, col, 0.72f + rng.nextFloat() * 0.68f, rng.nextFloat() * 6.28f, 2f + rng.nextFloat() * 2.5f, fill)
            )
        }
        return points
    }

    private fun generateAtomPoints(count: Int): List<StardustPoint> {
        val rng = Random(99_314L)
        val points = ArrayList<StardustPoint>(count)
        val nucCount = (count * 0.22f).toInt()
        for (i in 0 until nucCount) {
            val a = rng.nextFloat() * 6.28f
            val p = (rng.nextFloat() - 0.5f) * 3.14f
            val rr = 0.14f + rng.nextFloat() * 0.10f
            points.add(
                StardustPoint(
                    x = cos(a) * cos(p) * rr,
                    y = sin(p) * rr,
                    z = sin(a) * cos(p) * rr,
                    colorArgb = if (i % 2 == 0) AndroidColor.argb(255, 255, 216, 108) else AndroidColor.argb(255, 255, 130, 88),
                    radiusScale = 1.05f + rng.nextFloat() * 0.55f,
                    twinklePhase = rng.nextFloat() * 6.28f,
                    twinkleSpeed = 2.6f,
                    edgeWeight = 1f
                )
            )
        }
        val orbitAngles = listOf(0.0, Math.PI / 3.0, -Math.PI / 3.0)
        val perOrbit = (count - nucCount) / orbitAngles.size
        orbitAngles.forEachIndexed { idx, tilt ->
            for (i in 0 until perOrbit) {
                val t = (i.toFloat() / perOrbit) * 2f * PI.toFloat()
                val ox = cos(t) * 0.88f
                val oy = sin(t) * 0.30f
                val px = (ox * cos(tilt) - oy * sin(tilt)).toFloat()
                val py = (ox * sin(tilt) + oy * cos(tilt)).toFloat()
                val pz = (sin(t) * 0.28f * if (idx % 2 == 0) 1f else -1f)
                points.add(
                    StardustPoint(
                        px, py, pz,
                        if (i % 18 == 0) AndroidColor.argb(255, 255, 232, 138) else AndroidColor.argb(255, 76, 240, 255),
                        if (i % 18 == 0) 1.5f else 0.72f + rng.nextFloat() * 0.4f,
                        rng.nextFloat() * 6.28f,
                        2.0f + rng.nextFloat() * 2.5f,
                        0.85f
                    )
                )
            }
        }
        return points
    }

    private fun generateDnaHelixPoints(count: Int): List<StardustPoint> {
        val rng = Random(2026_51L)
        val points = ArrayList<StardustPoint>(count)
        for (i in 0 until count) {
            val u = i.toFloat() / count
            val y = (u - 0.5f) * 1.72f
            val angle = u * 4f * PI.toFloat()
            val mod = i % 5
            if (mod == 0 || mod == 1) {
                val s = if (mod == 0) 1f else -1f
                points.add(
                    StardustPoint(
                        cos(angle) * 0.46f * s,
                        y,
                        sin(angle) * 0.46f * s,
                        if (mod == 0) AndroidColor.argb(255, 84, 242, 255) else AndroidColor.argb(255, 255, 214, 108),
                        1.05f + rng.nextFloat() * 0.45f,
                        rng.nextFloat() * 6.28f,
                        2.2f + rng.nextFloat() * 2f,
                        1f
                    )
                )
            } else {
                val rung = (rng.nextFloat() - 0.5f) * 2f
                points.add(
                    StardustPoint(
                        cos(angle) * 0.44f * rung,
                        y,
                        sin(angle) * 0.44f * rung,
                        AndroidColor.argb(255, 165, 232, 255),
                        0.68f + rng.nextFloat() * 0.35f,
                        rng.nextFloat() * 6.28f,
                        2.0f + rng.nextFloat() * 2f,
                        0.55f
                    )
                )
            }
        }
        return points
    }
}
