package com.example.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.min
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.core.media.DolbyCinemaIntroSoundEngine
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.exp
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private data class IntroEmberSpec(
    val angleRad: Float,
    val speedFactor: Float,
    val sizeDp: Float,
    val delaySec: Float,
    val colorIndex: Int,
    val streakFactor: Float
)

private val CinemaBlack = Color(0xFF020308)
private val ArcCyan = Color(0xFF38E8FF)
private val ArcWhiteCyan = Color(0xFFD8FBFF)
private val IronGold = Color(0xFFFFD166)
private val IronCrimson = Color(0xFFFF2A3C)

/**
 * Full-screen 7.0-second slow-motion theatrical Iron Man launch intro overlay with 360-degree
 * spreading volumetric lighting rays, triple slow-motion chromatic shockwaves, anamorphic eye
 * lens flares, drifting golden-cyan embers, plasma lightning, and synchronized Dolby 3D audio.
 */
@Composable
fun IronManCinemaIntroOverlay(
    onFinished: () -> Unit,
    modifier: Modifier = Modifier
) {
    val soundEngine = remember { DolbyCinemaIntroSoundEngine() }
    var elapsedSec by remember { mutableFloatStateOf(0f) }
    var hasCompleted by remember { mutableStateOf(false) }

    // Precompute deterministic 3D light embers drifting outward in silky slow-motion
    val embers = remember {
        List(72) { idx ->
            val goldenAngle = 2.3999632f * idx
            val jitter = sin(idx * 17.3f) * 0.18f
            IntroEmberSpec(
                angleRad = goldenAngle + jitter,
                speedFactor = 0.42f + ((idx * 37) % 100) / 100f * 0.96f,
                sizeDp = 1.6f + ((idx * 19) % 100) / 100f * 3.4f,
                delaySec = ((idx * 13) % 100) / 100f * 0.65f,
                colorIndex = idx % 3,
                streakFactor = 1.6f + ((idx * 29) % 100) / 100f * 3.4f
            )
        }
    }

    fun finishOnce() {
        if (!hasCompleted) {
            hasCompleted = true
            soundEngine.stop()
            onFinished()
        }
    }

    DisposableEffect(Unit) {
        soundEngine.playIntro()
        onDispose {
            soundEngine.stop()
        }
    }

    LaunchedEffect(Unit) {
        val totalDuration = DolbyCinemaIntroSoundEngine.INTRO_DURATION_SEC
        var startNanos = -1L
        while (!hasCompleted) {
            val frameSec = withFrameNanos { frameNanos ->
                if (startNanos < 0L) startNanos = frameNanos
                ((frameNanos - startNanos) / 1_000_000_000.0).toFloat()
            }
            elapsedSec = frameSec.coerceAtMost(totalDuration)
            if (frameSec >= totalDuration) {
                finishOnce()
                break
            }
        }
    }

    val t = elapsedSec
    val impactTime = DolbyCinemaIntroSoundEngine.IMPACT_TIME_SEC
    val secondWaveTime = DolbyCinemaIntroSoundEngine.SECOND_WAVE_SEC
    val thirdWaveTime = DolbyCinemaIntroSoundEngine.THIRD_WAVE_SEC
    val totalDuration = DolbyCinemaIntroSoundEngine.INTRO_DURATION_SEC
    val pulse = DolbyCinemaIntroSoundEngine.computeEnergyAtSec(t)

    // Silky 1.05-second slow-motion dissolve at the end of the 7-second showcase
    val exitDuration = 1.05f
    val exitProgress = ((t - (totalDuration - exitDuration)) / exitDuration).coerceIn(0f, 1f)
    val overlayAlpha = 1f - exitProgress * exitProgress

    // Weighty slow-motion theatrical dolly-in reveal + impact kick + heroic drift
    val preReveal = (t / 1.75f).coerceIn(0f, 1f)
    val preRevealEased = 1f - (1f - preReveal).pow(3)
    val postImpactDt = (t - impactTime).coerceAtLeast(0f)
    val impactKick = if (t >= impactTime) {
        0.085f * exp(-postImpactDt * 1.85f) + 0.085f * min(1f, postImpactDt / 4.2f)
    } else {
        0f
    }
    val emblemScale = (0.68f + 0.30f * preRevealEased + impactKick + exitProgress * 0.14f)
    val emblemAlpha = ((t - 0.18f) / 1.25f).coerceIn(0f, 1f)

    // Graceful slow-motion title lockup reveal after the 1.95s lighting blast blooms
    val titleP = ((t - (impactTime + 0.32f)) / 1.15f).coerceIn(0f, 1f)
    val titleEased = 1f - (1f - titleP).pow(2.4f)
    val titleAlpha = titleEased * overlayAlpha
    val titleRiseDp = ((1f - titleEased) * 22f).dp

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .alpha(overlayAlpha)
            .background(CinemaBlack)
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                onClick = { finishOnce() }
            )
            .testTag("iron_man_cinema_intro_overlay")
    ) {
        val emblemSize = min(maxWidth, maxHeight) * 0.56f
        val emblemTopOffset = ((maxHeight * 0.45f) - (emblemSize * 0.5f)).coerceAtLeast(0.dp)

        // LAYER 1: Full-screen slow-motion volumetric light rays, triple shockwaves, HUD rings & drifting embers
        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer { compositingStrategy = CompositingStrategy.Offscreen }
        ) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.45f
            val center = Offset(cx, cy)
            val maxRadius = hypot(size.width, size.height) * 0.78f
            val baseEmblemRadius = min(size.width, size.height) * 0.26f

            // 1A. Deep ambient theater glow wash spreading smoothly across the viewport
            val bgBloom = (0.14f + pulse.shimmerEnergy * 0.50f + pulse.bassImpact * 0.34f).coerceIn(0f, 1f)
            drawCircle(
                brush = Brush.radialGradient(
                    colorStops = arrayOf(
                        0.0f to ArcCyan.copy(alpha = 0.44f * bgBloom),
                        0.28f to IronGold.copy(alpha = 0.25f * bgBloom),
                        0.58f to IronCrimson.copy(alpha = 0.17f * bgBloom),
                        1.0f to Color.Transparent
                    ),
                    center = center,
                    radius = maxRadius * (0.65f + 0.50f * bgBloom)
                ),
                radius = maxRadius * 1.18f,
                center = center,
                blendMode = BlendMode.Screen
            )

            // 1B. Pre-impact slow-motion 360° swirling spatial light wisps (visualizes the orbiting Dolby 3D whoosh!)
            if (t < impactTime + 0.45f) {
                val orbitP = (t / impactTime).coerceIn(0f, 1f)
                val orbitFade = if (t > impactTime) exp(-(t - impactTime) * 5.2f) else sin(orbitP * PI.toFloat())
                val orbitAngleDeg = -180f + orbitP * 380f
                val orbitR = baseEmblemRadius * (1.92f - 0.94f * orbitP)
                for (arm in 0 until 3) {
                    val deg = orbitAngleDeg + arm * 120f
                    val rad = Math.toRadians(deg.toDouble()).toFloat()
                    val orbPos = Offset(cx + cos(rad) * orbitR, cy + sin(rad) * orbitR)
                    val orbColor = when (arm) {
                        0 -> ArcCyan
                        1 -> IronGold
                        else -> IronCrimson
                    }
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                orbColor.copy(alpha = 0.80f * orbitFade),
                                orbColor.copy(alpha = 0.20f * orbitFade),
                                Color.Transparent
                            ),
                            center = orbPos,
                            radius = baseEmblemRadius * 0.58f
                        ),
                        radius = baseEmblemRadius * 0.58f,
                        center = orbPos,
                        blendMode = BlendMode.Screen
                    )
                }
            }

            // 1C. 360° SLOW-MOTION VOLUMETRIC CINEMA GOD-RAYS SPREADING IN ALL DIRECTIONS
            val raySpread = if (t < impactTime) {
                (t / impactTime).pow(2.6f) * 0.36f
            } else {
                (0.36f + (1f - exp(-postImpactDt * 2.15f)) * 0.88f).coerceAtMost(1.24f)
            }
            val rayIntensity = if (t < impactTime) {
                (t / impactTime).pow(2) * 0.36f
            } else {
                (0.96f * exp(-postImpactDt * 0.20f) + 0.24f * pulse.bassImpact).coerceIn(0f, 1f)
            }

            if (rayIntensity > 0.01f) {
                drawVolumetricGodRays(
                    center = center,
                    maxRadius = maxRadius * raySpread,
                    timeSec = t,
                    intensity = rayIntensity,
                    bassBoost = pulse.bassImpact
                )
            }

            // 1D. Slow-gliding precision HUD rings & Dolby 3D spatial soundwave arcs
            drawMarkLviiHudRings(
                center = center,
                baseRadius = baseEmblemRadius,
                timeSec = t,
                bassImpact = pulse.bassImpact,
                surroundPan = pulse.surroundPan,
                alphaFactor = (preRevealEased * (0.55f + 0.45f * pulse.shimmerEnergy)).coerceIn(0f, 1f)
            )

            // 1E. Triple slow-motion expanding chromatic shockwave light rings (1.95s, 3.25s, 4.55s)
            if (t >= impactTime) {
                drawShockwaveRing(
                    center = center,
                    dt = postImpactDt,
                    durationSec = 2.65f,
                    maxRadius = maxRadius * 1.20f,
                    primaryColor = ArcCyan,
                    secondaryColor = IronGold,
                    baseStrokePx = 15.dp.toPx()
                )
            }
            if (t >= secondWaveTime) {
                drawShockwaveRing(
                    center = center,
                    dt = t - secondWaveTime,
                    durationSec = 2.40f,
                    maxRadius = maxRadius * 1.12f,
                    primaryColor = IronGold,
                    secondaryColor = IronCrimson,
                    baseStrokePx = 10.dp.toPx()
                )
            }
            if (t >= thirdWaveTime) {
                drawShockwaveRing(
                    center = center,
                    dt = t - thirdWaveTime,
                    durationSec = 2.15f,
                    maxRadius = maxRadius * 1.04f,
                    primaryColor = ArcWhiteCyan,
                    secondaryColor = ArcCyan,
                    baseStrokePx = 7.dp.toPx()
                )
            }

            // 1F. Dreamy slow-motion outward-drifting 3D glowing embers & sparks (4.6s flight)
            if (t >= impactTime - 0.12f) {
                val burstDt = (t - (impactTime - 0.12f)).coerceAtLeast(0f)
                val emberFlightSec = 4.65f
                embers.forEach { e ->
                    val localT = burstDt - e.delaySec
                    if (localT > 0f && localT < emberFlightSec) {
                        val p = (localT / emberFlightSec).coerceIn(0f, 1f)
                        val dist = baseEmblemRadius * 0.45f + maxRadius * e.speedFactor * (1f - (1f - p).pow(2.15f))
                        val alpha = (sin(min(1f, p * 4.0f) * PI.toFloat() * 0.5f) * (1f - p).pow(1.35f)).coerceIn(0f, 1f)
                        val dx = cos(e.angleRad)
                        val dy = sin(e.angleRad)
                        val head = Offset(cx + dx * dist, cy + dy * dist)
                        val streakLen = e.sizeDp.dp.toPx() * e.streakFactor * (1.25f - 0.55f * p)
                        val tail = Offset(head.x - dx * streakLen, head.y - dy * streakLen)
                        val emberColor = when (e.colorIndex) {
                            0 -> ArcCyan
                            1 -> IronGold
                            else -> IronCrimson
                        }
                        drawLine(
                            brush = Brush.linearGradient(
                                colors = listOf(Color.Transparent, emberColor.copy(alpha = alpha * 0.92f)),
                                start = tail,
                                end = head
                            ),
                            start = tail,
                            end = head,
                            strokeWidth = e.sizeDp.dp.toPx() * (0.72f + 0.48f * pulse.bassImpact),
                            cap = StrokeCap.Round,
                            blendMode = BlendMode.Screen
                        )
                        drawCircle(
                            color = ArcWhiteCyan.copy(alpha = alpha * 0.86f),
                            radius = e.sizeDp.dp.toPx() * 0.50f,
                            center = head,
                            blendMode = BlendMode.Screen
                        )
                    }
                }
            }
        }

        // LAYER 2: Hero Iron Man Metallic Armored Helmet Emblem (seamless radial alpha mask + slow-mo dolly)
        Box(
            modifier = Modifier.fillMaxSize(),
            contentAlignment = Alignment.TopCenter
        ) {
            Box(
                modifier = Modifier
                    .padding(top = emblemTopOffset)
                    .size(emblemSize)
                    .graphicsLayer {
                        scaleX = emblemScale
                        scaleY = emblemScale
                        alpha = emblemAlpha
                        compositingStrategy = CompositingStrategy.Offscreen
                    },
                contentAlignment = Alignment.Center
            ) {
                // Soft back-rim aura hugging the helmet silhouette
                Canvas(modifier = Modifier.fillMaxSize()) {
                    val r = size.minDimension * 0.52f
                    val auraAlpha = (0.38f + pulse.bassImpact * 0.54f).coerceIn(0f, 0.96f)
                    drawCircle(
                        brush = Brush.radialGradient(
                            colorStops = arrayOf(
                                0.0f to ArcCyan.copy(alpha = 0.70f * auraAlpha),
                                0.48f to IronGold.copy(alpha = 0.44f * auraAlpha),
                                0.78f to IronCrimson.copy(alpha = 0.28f * auraAlpha),
                                1.0f to Color.Transparent
                            ),
                            center = center,
                            radius = r
                        ),
                        radius = r,
                        center = center,
                        blendMode = BlendMode.Screen
                    )
                }

                // Generated Iron Man Helmet Emblem with radial alpha feathering so the metallic armor stays
                // 100% solid & rich while the pure-black outer margin dissolves seamlessly into the light rays
                Image(
                    painter = painterResource(id = R.drawable.img_mark_lvii_intro_emblem_1797085171097),
                    contentDescription = stringResource(id = R.string.cd_iron_man_intro_logo),
                    contentScale = ContentScale.Fit,
                    modifier = Modifier
                        .fillMaxSize()
                        .graphicsLayer {
                            compositingStrategy = CompositingStrategy.Offscreen
                            alpha = 0.99f
                        }
                        .drawWithContent {
                            drawContent()
                            drawRect(
                                brush = Brush.radialGradient(
                                    colorStops = arrayOf(
                                        0.0f to Color.Black,
                                        0.68f to Color.Black,
                                        0.86f to Color.Black.copy(alpha = 0.55f),
                                        0.98f to Color.Transparent
                                    ),
                                    center = center,
                                    radius = size.minDimension * 0.50f
                                ),
                                blendMode = BlendMode.DstIn
                            )
                        }
                )

                // LAYER 2B: Slow liquid-gold studio spotlight sheen + intense cyan visor eye flares
                Canvas(
                    modifier = Modifier
                        .fillMaxSize()
                        .clip(CircleShape)
                ) {
                    // Slow majestic diagonal studio reflection gliding across the titanium armor (1.0s -> 4.6s)
                    val sheenP = ((t - 1.00f) / 3.45f).coerceIn(-0.3f, 1.4f)
                    if (sheenP in -0.2f..1.3f) {
                        val xPos = size.width * sheenP
                        val sheenAlpha = (0.54f * (1f - abs(sheenP - 0.5f))).coerceIn(0f, 0.56f)
                        drawRect(
                            brush = Brush.linearGradient(
                                colors = listOf(
                                    Color.Transparent,
                                    IronGold.copy(alpha = sheenAlpha * 0.65f),
                                    Color.White.copy(alpha = sheenAlpha),
                                    ArcCyan.copy(alpha = sheenAlpha * 0.55f),
                                    Color.Transparent
                                ),
                                start = Offset(xPos - size.width * 0.30f, 0f),
                                end = Offset(xPos + size.width * 0.30f, size.height)
                            ),
                            blendMode = BlendMode.Screen
                        )
                    }

                    // Intense laser-cyan eye slit ignition flares (left & right visor eyes)
                    val eyePower = when {
                        t < 1.25f -> 0f
                        t < impactTime -> ((t - 1.25f) / (impactTime - 1.25f)).pow(2)
                        else -> (0.60f + 0.40f * pulse.bassImpact + 0.14f * pulse.shimmerEnergy).coerceIn(0f, 1f)
                    }
                    if (eyePower > 0.02f) {
                        val eyeY = size.height * 0.485f
                        val leftEye = Offset(size.width * 0.395f, eyeY)
                        val rightEye = Offset(size.width * 0.605f, eyeY)
                        val flareRadius = size.minDimension * (0.14f + 0.11f * eyePower)
                        listOf(leftEye, rightEye).forEach { eye ->
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(
                                        Color.White.copy(alpha = 0.94f * eyePower),
                                        ArcCyan.copy(alpha = 0.70f * eyePower),
                                        Color.Transparent
                                    ),
                                    center = eye,
                                    radius = flareRadius
                                ),
                                radius = flareRadius,
                                center = eye,
                                blendMode = BlendMode.Screen
                            )
                        }
                    }
                }
            }
        }

        // LAYER 3: Foreground Anamorphic Cinema Lens Flare, Slow-Mo Plasma Lightning & Impact Flash
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val eyeLineY = size.height * 0.45f - (min(size.width, size.height) * 0.012f)
            val baseRadius = min(size.width, size.height) * 0.28f

            // 3A. Slow-motion branching electric plasma arcs radiating outward around the helmet
            if (t in 1.45f..5.25f) {
                val arcIntensity = if (t < impactTime) {
                    ((t - 1.45f) / (impactTime - 1.45f)).coerceIn(0f, 1f) * 0.75f
                } else {
                    exp(-(t - impactTime) * 0.78f)
                }
                drawPlasmaLightningArcs(
                    center = Offset(cx, size.height * 0.45f),
                    innerRadius = baseRadius * 0.85f,
                    outerRadius = hypot(size.width, size.height) * 0.58f,
                    timeSec = t,
                    intensity = arcIntensity
                )
            }

            // 3B. Wide Cinema Anamorphic Horizontal Lens Flare across the Iron Man eyes
            val flarePower = when {
                t < 1.38f -> 0f
                t < impactTime -> ((t - 1.38f) / (impactTime - 1.38f)).pow(2) * 0.68f
                else -> (exp(-postImpactDt * 0.72f) * 0.98f + 0.24f * pulse.shimmerEnergy).coerceIn(0f, 1f)
            }
            if (flarePower > 0.02f) {
                val streakHalfW = size.width * (0.28f + 0.68f * flarePower)
                val streakHalfH = (4.dp.toPx() + 26.dp.toPx() * flarePower)
                drawOval(
                    brush = Brush.radialGradient(
                        colorStops = arrayOf(
                            0.0f to Color.White.copy(alpha = 0.88f * flarePower),
                            0.25f to ArcCyan.copy(alpha = 0.64f * flarePower),
                            0.62f to IronGold.copy(alpha = 0.26f * flarePower),
                            1.0f to Color.Transparent
                        ),
                        center = Offset(cx, eyeLineY),
                        radius = streakHalfW
                    ),
                    topLeft = Offset(cx - streakHalfW, eyeLineY - streakHalfH),
                    size = Size(streakHalfW * 2f, streakHalfH * 2f),
                    blendMode = BlendMode.Screen
                )
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            ArcCyan.copy(alpha = 0.70f * flarePower),
                            Color.White.copy(alpha = 0.96f * flarePower),
                            ArcCyan.copy(alpha = 0.70f * flarePower),
                            Color.Transparent
                        ),
                        startX = cx - streakHalfW,
                        endX = cx + streakHalfW
                    ),
                    start = Offset(cx - streakHalfW, eyeLineY),
                    end = Offset(cx + streakHalfW, eyeLineY),
                    strokeWidth = (1.5f + 2.8f * flarePower).dp.toPx(),
                    cap = StrokeCap.Round,
                    blendMode = BlendMode.Screen
                )
            }

            // 3C. Slow-blooming cinema flash right at the t = 1.95s Dolby 3D Boom!
            if (t >= impactTime && postImpactDt < 0.85f) {
                val flashAlpha = (exp(-postImpactDt * 5.8f) * 0.56f).coerceIn(0f, 0.56f)
                drawRect(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            ArcWhiteCyan.copy(alpha = flashAlpha),
                            IronGold.copy(alpha = flashAlpha * 0.52f),
                            Color.Transparent
                        ),
                        center = Offset(cx, size.height * 0.45f),
                        radius = hypot(size.width, size.height) * 0.72f
                    ),
                    blendMode = BlendMode.Screen
                )
            }
        }

        // LAYER 4: Theatrical Title Lockup + Dolby 3D Spatial Audio Badge + Safe-Area Skip Button
        Column(
            modifier = Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding()
                .padding(horizontal = 24.dp, vertical = 20.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Bottom
        ) {
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier
                    .padding(bottom = 24.dp + titleRiseDp)
                    .alpha(titleAlpha)
            ) {
                Text(
                    text = stringResource(id = R.string.intro_title_jarvis),
                    style = MaterialTheme.typography.headlineMedium.copy(
                        fontWeight = FontWeight.ExtraBold,
                        letterSpacing = 9.sp,
                        fontSize = 26.sp
                    ),
                    color = Color.White,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(6.dp))
                Text(
                    text = stringResource(id = R.string.intro_subtitle_mark_lvii),
                    style = MaterialTheme.typography.labelMedium.copy(
                        fontWeight = FontWeight.SemiBold,
                        letterSpacing = 4.sp
                    ),
                    color = IronGold,
                    textAlign = TextAlign.Center
                )
                Spacer(modifier = Modifier.height(14.dp))
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(ArcCyan.copy(alpha = 0.10f + 0.08f * pulse.bassImpact))
                        .border(
                            width = 1.dp,
                            brush = Brush.horizontalGradient(
                                listOf(
                                    ArcCyan.copy(alpha = 0.55f),
                                    IronGold.copy(alpha = 0.65f),
                                    ArcCyan.copy(alpha = 0.55f)
                                )
                            ),
                            shape = RoundedCornerShape(50)
                        )
                        .padding(horizontal = 14.dp, vertical = 6.dp)
                ) {
                    Icon(
                        imageVector = Icons.Filled.GraphicEq,
                        contentDescription = stringResource(id = R.string.cd_dolby_3d_audio),
                        tint = ArcCyan,
                        modifier = Modifier.size(16.dp)
                    )
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = stringResource(id = R.string.intro_dolby_3d_badge),
                        style = MaterialTheme.typography.labelSmall.copy(
                            fontWeight = FontWeight.Bold,
                            letterSpacing = 2.4.sp,
                            fontSize = 10.sp
                        ),
                        color = ArcWhiteCyan
                    )
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Box(
                contentAlignment = Alignment.Center,
                modifier = Modifier
                    .minimumInteractiveComponentSize()
                    .clip(RoundedCornerShape(50))
                    .background(Color.White.copy(alpha = 0.08f))
                    .border(
                        width = 1.dp,
                        color = Color.White.copy(alpha = 0.20f),
                        shape = RoundedCornerShape(50)
                    )
                    .clickable(onClick = { finishOnce() })
                    .padding(horizontal = 18.dp, vertical = 8.dp)
                    .testTag("cinema_intro_skip_button")
            ) {
                Text(
                    text = stringResource(id = R.string.intro_skip_button),
                    style = MaterialTheme.typography.labelSmall.copy(
                        letterSpacing = 2.sp,
                        fontWeight = FontWeight.Medium
                    ),
                    color = Color.White.copy(alpha = 0.72f)
                )
            }
        }
    }
}

private fun DrawScope.drawVolumetricGodRays(
    center: Offset,
    maxRadius: Float,
    timeSec: Float,
    intensity: Float,
    bassBoost: Float
) {
    val rayCount = 24
    // Silky slow-motion rotation (6.5 deg/sec) for majestic IMAX cinema feel
    val baseRotation = timeSec * 6.5f
    for (i in 0 until rayCount) {
        val stepDeg = 360f / rayCount
        val angleDeg = baseRotation + i * stepDeg + sin(timeSec * 1.15f + i) * 3.0f
        val shimmer = 0.55f + 0.45f * sin(timeSec * 2.8f + i * 1.9f)
        val rayColor = when (i % 4) {
            0 -> ArcCyan
            1 -> IronGold
            2 -> ArcWhiteCyan
            else -> IronCrimson
        }
        val halfSpreadRad = Math.toRadians((3.4 + (i % 3) * 1.9 + bassBoost * 2.4)).toFloat()
        val angleRad = Math.toRadians(angleDeg.toDouble()).toFloat()
        val rayLen = maxRadius * (0.72f + 0.34f * shimmer + 0.14f * bassBoost)

        val p1 = Offset(
            center.x + cos(angleRad - halfSpreadRad) * rayLen,
            center.y + sin(angleRad - halfSpreadRad) * rayLen
        )
        val p2 = Offset(
            center.x + cos(angleRad + halfSpreadRad) * rayLen,
            center.y + sin(angleRad + halfSpreadRad) * rayLen
        )
        val rayPath = Path().apply {
            moveTo(center.x, center.y)
            lineTo(p1.x, p1.y)
            lineTo(p2.x, p2.y)
            close()
        }
        val rayAlpha = (intensity * shimmer * (if (i % 2 == 0) 0.35f else 0.23f)).coerceIn(0f, 0.54f)
        drawPath(
            path = rayPath,
            brush = Brush.radialGradient(
                colorStops = arrayOf(
                    0.0f to rayColor.copy(alpha = rayAlpha * 1.25f),
                    0.35f to rayColor.copy(alpha = rayAlpha * 0.70f),
                    0.75f to rayColor.copy(alpha = rayAlpha * 0.20f),
                    1.0f to Color.Transparent
                ),
                center = center,
                radius = rayLen
            ),
            blendMode = BlendMode.Screen
        )
    }
}

private fun DrawScope.drawMarkLviiHudRings(
    center: Offset,
    baseRadius: Float,
    timeSec: Float,
    bassImpact: Float,
    surroundPan: Float,
    alphaFactor: Float
) {
    if (alphaFactor <= 0.01f) return
    val outerR = baseRadius * (1.22f + 0.08f * bassImpact)
    val midR = baseRadius * (1.06f + 0.05f * bassImpact)

    // Slow-motion outer segmented golden tactical ring
    rotate(degrees = timeSec * 12f, pivot = center) {
        for (seg in 0 until 6) {
            drawArc(
                color = IronGold.copy(alpha = 0.44f * alphaFactor),
                startAngle = seg * 60f + 8f,
                sweepAngle = 38f,
                useCenter = false,
                topLeft = Offset(center.x - outerR, center.y - outerR),
                size = Size(outerR * 2f, outerR * 2f),
                style = Stroke(width = 2.dp.toPx(), cap = StrokeCap.Round),
                blendMode = BlendMode.Screen
            )
        }
    }

    // Slow counter-rotating Arc-Cyan core ring
    rotate(degrees = -timeSec * 19f, pivot = center) {
        for (seg in 0 until 4) {
            drawArc(
                color = ArcCyan.copy(alpha = (0.48f + 0.35f * bassImpact) * alphaFactor),
                startAngle = seg * 90f + 12f,
                sweepAngle = 56f,
                useCenter = false,
                topLeft = Offset(center.x - midR, center.y - midR),
                size = Size(midR * 2f, midR * 2f),
                style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round),
                blendMode = BlendMode.Screen
            )
        }
    }

    // Left & Right Dolby 3D Spatial Surround acoustic arcs pulsing with stereo pan & bass
    val leftGain = ((1f - surroundPan) * 0.5f).coerceIn(0.25f, 1f)
    val rightGain = ((1f + surroundPan) * 0.5f).coerceIn(0.25f, 1f)
    for (wave in 1..3) {
        val waveR = outerR + (wave * 18.dp.toPx()) + bassImpact * 15.dp.toPx() * wave
        val waveAlpha = ((0.40f / wave) * (0.45f + 0.55f * bassImpact) * alphaFactor).coerceIn(0f, 0.56f)
        drawArc(
            color = ArcCyan.copy(alpha = waveAlpha * leftGain),
            startAngle = 142f,
            sweepAngle = 76f,
            useCenter = false,
            topLeft = Offset(center.x - waveR, center.y - waveR),
            size = Size(waveR * 2f, waveR * 2f),
            style = Stroke(width = (2.4f / wave).dp.toPx(), cap = StrokeCap.Round),
            blendMode = BlendMode.Screen
        )
        drawArc(
            color = IronGold.copy(alpha = waveAlpha * rightGain),
            startAngle = -38f,
            sweepAngle = 76f,
            useCenter = false,
            topLeft = Offset(center.x - waveR, center.y - waveR),
            size = Size(waveR * 2f, waveR * 2f),
            style = Stroke(width = (2.4f / wave).dp.toPx(), cap = StrokeCap.Round),
            blendMode = BlendMode.Screen
        )
    }
}

private fun DrawScope.drawShockwaveRing(
    center: Offset,
    dt: Float,
    durationSec: Float,
    maxRadius: Float,
    primaryColor: Color,
    secondaryColor: Color,
    baseStrokePx: Float
) {
    val p = (dt / durationSec).coerceIn(0f, 1f)
    if (p <= 0f || p >= 1f) return
    val eased = 1f - (1f - p).pow(2.6f)
    val radius = maxRadius * eased
    val alpha = (1f - p).pow(1.55f)
    val strokeW = max(1.5f, baseStrokePx * (1f - p * 0.70f))

    drawCircle(
        color = secondaryColor.copy(alpha = alpha * 0.45f),
        radius = radius * 1.03f,
        center = center,
        style = Stroke(width = strokeW * 2.2f),
        blendMode = BlendMode.Screen
    )
    drawCircle(
        color = primaryColor.copy(alpha = alpha * 0.88f),
        radius = radius,
        center = center,
        style = Stroke(width = strokeW),
        blendMode = BlendMode.Screen
    )
    drawCircle(
        color = ArcWhiteCyan.copy(alpha = alpha * 0.72f),
        radius = (radius - strokeW * 0.45f).coerceAtLeast(1f),
        center = center,
        style = Stroke(width = strokeW * 0.35f),
        blendMode = BlendMode.Screen
    )
}

private fun DrawScope.drawPlasmaLightningArcs(
    center: Offset,
    innerRadius: Float,
    outerRadius: Float,
    timeSec: Float,
    intensity: Float
) {
    if (intensity <= 0.02f) return
    val boltCount = 8
    // Deliberate slow-motion lightning step rate (11 Hz) for cinematic slow-mo feel
    val tick = (timeSec * 11f).toInt()
    for (b in 0 until boltCount) {
        val flicker = sin(timeSec * 14f + b * 2.7f)
        if (flicker < -0.25f) continue

        val baseAngle = (b * (2.0 * PI / boltCount) + sin(tick * 0.7 + b) * 0.35).toFloat()
        val segments = 7
        val boltLen = innerRadius + (outerRadius - innerRadius) * (0.45f + 0.55f * ((b * 29 + tick * 13) % 100) / 100f)
        val path = Path()
        var prevX = center.x + cos(baseAngle) * innerRadius * 0.75f
        var prevY = center.y + sin(baseAngle) * innerRadius * 0.75f
        path.moveTo(prevX, prevY)

        for (s in 1..segments) {
            val frac = s / segments.toFloat()
            val jitterAngle = sin((tick * 11 + b * 7 + s * 19).toDouble()).toFloat() * 0.16f * frac
            val curAngle = baseAngle + jitterAngle
            val curDist = innerRadius * 0.75f + (boltLen - innerRadius * 0.75f) * frac
            prevX = center.x + cos(curAngle) * curDist
            prevY = center.y + sin(curAngle) * curDist
            path.lineTo(prevX, prevY)
        }

        val boltColor = if (b % 3 == 0) IronGold else ArcCyan
        val alpha = (intensity * (0.55f + 0.45f * flicker)).coerceIn(0f, 0.92f)
        drawPath(
            path = path,
            color = boltColor.copy(alpha = alpha * 0.42f),
            style = Stroke(width = 5.5.dp.toPx(), cap = StrokeCap.Round),
            blendMode = BlendMode.Screen
        )
        drawPath(
            path = path,
            color = ArcWhiteCyan.copy(alpha = alpha * 0.88f),
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
            blendMode = BlendMode.Screen
        )
    }
}
