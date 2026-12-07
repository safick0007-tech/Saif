package com.example.ui.components

import android.graphics.Paint
import android.graphics.Typeface
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.core.mood.DetectedMood
import com.example.ui.theme.JarvisThemeModel
import com.example.ui.theme.JarvisThemePalette
import com.example.ui.theme.LocalJarvisPalette
import com.example.viewmodel.ReactorState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.roundToInt
import kotlin.math.sin

@Composable
fun ArcReactorCanvas(
    reactorState: ReactorState,
    audioLevel: Float,
    detectedMood: DetectedMood = DetectedMood.STANDBY,
    isUserSpeaking: Boolean = false,
    voiceEnergy: Float = audioLevel,
    isJarvisSpeaking: Boolean = false,
    speakingEnergy: Float = audioLevel,
    modifier: Modifier = Modifier
) {
    val palette = LocalJarvisPalette.current
    val model = palette.model
    val context = LocalContext.current
    val cd = stringResource(R.string.cd_arc_reactor)
    val customReactorBitmap by produceState(
        initialValue = ThemeArtworkCache.getCachedReactor(model),
        key1 = model,
        key2 = context
    ) {
        value = ThemeArtworkCache.getCachedReactor(model)
            ?: ThemeArtworkCache.loadReactorAsync(context, model)
    }
    val transition = rememberInfiniteTransition(label = "arc_reactor")

    val slowRotation by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 26000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "outer_rot"
    )

    val innerRotation by transition.animateFloat(
        initialValue = 360f,
        targetValue = 0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 9000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "inner_rot"
    )

    val breathPulse by transition.animateFloat(
        initialValue = 0.94f,
        targetValue = 1.05f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "breath_pulse"
    )

    val wavePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "wave_phase"
    )

    val matrixFall by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "matrix_fall"
    )

    val smoothLevel by animateFloatAsState(
        targetValue = when (reactorState) {
            ReactorState.LISTENING -> (0.35f + audioLevel * 0.65f).coerceIn(0.32f, 1f)
            ReactorState.SPEAKING -> (0.40f + audioLevel * 0.60f).coerceIn(0.35f, 1f)
            ReactorState.THINKING -> 0.78f
            ReactorState.WAKE_STANDBY -> 0.28f
            ReactorState.IDLE -> 0.22f
        },
        animationSpec = spring(stiffness = 280f, dampingRatio = 0.7f),
        label = "smooth_audio"
    )

    val happyWarmth by animateFloatAsState(
        targetValue = if (detectedMood == DetectedMood.HAPPY) 1f else 0f,
        animationSpec = tween(durationMillis = 900, easing = FastOutSlowInEasing),
        label = "happy_warmth"
    )

    // Smooth 12-color prism lighting intensity strictly inside the Arc Reactor center core when user talks
    val prismIntensity by animateFloatAsState(
        targetValue = if (isUserSpeaking) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (isUserSpeaking) 240 else 560,
            easing = FastOutSlowInEasing
        ),
        label = "center_prism_intensity"
    )

    val prismColorPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 12f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "center_prism_color_phase"
    )

    val prismSpinDeg by transition.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "center_prism_spin"
    )

    val smoothVoiceEnergy by animateFloatAsState(
        targetValue = if (isUserSpeaking) voiceEnergy.coerceIn(0.24f, 1f) else 0f,
        animationSpec = spring(stiffness = 320f, dampingRatio = 0.72f),
        label = "center_prism_voice_energy"
    )

    // Smooth outer-perimeter lighting & periodic lightning flashes around the Iron Man logo when JARVIS speaks
    val speakRimIntensity by animateFloatAsState(
        targetValue = if (isJarvisSpeaking) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (isJarvisSpeaking) 220 else 480,
            easing = FastOutSlowInEasing
        ),
        label = "jarvis_speak_rim_intensity"
    )

    val smoothSpeakingEnergy by animateFloatAsState(
        targetValue = if (isJarvisSpeaking) speakingEnergy.coerceIn(0.28f, 1f) else 0f,
        animationSpec = spring(stiffness = 300f, dampingRatio = 0.70f),
        label = "jarvis_speak_energy"
    )

    val lightningClock by transition.animateFloat(
        initialValue = 0f,
        targetValue = 10f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 10_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "jarvis_perimeter_lightning_clock"
    )

    val coreTint = when {
        reactorState == ReactorState.WAKE_STANDBY -> palette.statusActive
        happyWarmth > 0.05f -> lerp(palette.primary, palette.accentBright, happyWarmth * 0.40f)
        else -> palette.primary
    }

    val matrixPaint = remember {
        Paint(Paint.ANTI_ALIAS_FLAG).apply {
            typeface = Typeface.MONOSPACE
            textAlign = Paint.Align.CENTER
        }
    }

    Box(
        modifier = modifier.semantics { contentDescription = cd }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width / 2f
            val cy = size.height / 2f
            val center = Offset(cx, cy)
            val maxR = size.minDimension / 2f

            // 1. Deep Atmospheric Radial Bloom
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        coreTint.copy(alpha = 0.28f + smoothLevel * 0.15f + happyWarmth * 0.12f),
                        lerp(palette.primary, palette.accentBright, 0.35f + happyWarmth * 0.45f)
                            .copy(alpha = 0.09f + happyWarmth * 0.08f),
                        Color.Transparent
                    ),
                    center = center,
                    radius = maxR
                ),
                radius = maxR,
                center = center
            )

            // 1A. Exact 100% Original Uploaded Theme Arc Reactor Renderer (Aero Glow, FRIDAY Rose,
            // Nova Violet, Aurora Pearl, Stealth Shadow) with live animations & voice lighting
            if (ThemeArtworkCache.hasCustomArtwork(model)) {
                val exactReactor = customReactorBitmap
                if (exactReactor != null) {
                    val pulseScale = (0.985f + (smoothLevel - 0.22f) * 0.032f + (breathPulse - 1f) * 0.016f)
                        .coerceIn(0.96f, 1.03f)
                    val drawDiameter = (maxR * 2f * pulseScale).roundToInt().coerceAtLeast(1)
                    val halfDraw = drawDiameter / 2
                    val dstOffset = IntOffset(
                        (cx - halfDraw).roundToInt(),
                        (cy - halfDraw).roundToInt()
                    )

                    drawImage(
                        image = exactReactor,
                        srcOffset = IntOffset.Zero,
                        srcSize = IntSize(exactReactor.width, exactReactor.height),
                        dstOffset = dstOffset,
                        dstSize = IntSize(drawDiameter, drawDiameter),
                        filterQuality = FilterQuality.High
                    )

                    // Subtle animated light sheen orbiting the outer ring without altering original design
                    val glintRadius = maxR * 0.77f * pulseScale
                    rotate(degrees = slowRotation, pivot = center) {
                        drawArc(
                            brush = Brush.sweepGradient(
                                0.00f to Color.Transparent,
                                0.08f to palette.primaryBright.copy(alpha = 0.20f + smoothLevel * 0.16f),
                                0.16f to Color.White.copy(alpha = 0.26f + smoothLevel * 0.18f),
                                0.24f to Color.Transparent,
                                0.56f to Color.Transparent,
                                0.64f to palette.accentBright.copy(alpha = 0.16f + smoothLevel * 0.14f),
                                0.72f to Color.Transparent,
                                1.00f to Color.Transparent,
                                center = center
                            ),
                            startAngle = 0f,
                            sweepAngle = 360f,
                            useCenter = false,
                            topLeft = Offset(cx - glintRadius, cy - glintRadius),
                            size = Size(glintRadius * 2f, glintRadius * 2f),
                            style = Stroke(width = 2.0.dp.toPx(), cap = StrokeCap.Round)
                        )
                    }

                    // Subtle breathing inner core glow synced to voice level
                    val liveCoreR = maxR * 0.30f * pulseScale
                    drawCircle(
                        brush = Brush.radialGradient(
                            colors = listOf(
                                Color.White.copy(alpha = (0.09f + smoothLevel * 0.17f) * breathPulse.coerceIn(0.9f, 1.05f)),
                                palette.primaryBright.copy(alpha = 0.07f + smoothLevel * 0.13f),
                                Color.Transparent
                            ),
                            center = center,
                            radius = liveCoreR
                        ),
                        radius = liveCoreR,
                        center = center
                    )

                    // 12-Color Prismatic Holographic Voice Core strictly inside center when user talks
                    if (prismIntensity > 0.01f) {
                        drawTwelveColorVoiceCore(
                            center = center,
                            innerCollarR = maxR * 0.31f,
                            intensity = prismIntensity,
                            voiceEnergy = smoothVoiceEnergy,
                            colorPhase = prismColorPhase,
                            spinDeg = prismSpinDeg,
                            wavePhase = wavePhase
                        )
                    }

                    // Outer Perimeter Lighting + Periodic Electric Lightning Flashes when JARVIS speaks
                    if (speakRimIntensity > 0.01f) {
                        drawJarvisSpeakingPerimeterLightning(
                            center = center,
                            maxR = maxR,
                            intensity = speakRimIntensity,
                            speakingEnergy = smoothSpeakingEnergy,
                            spinDeg = prismSpinDeg,
                            lightningClock = lightningClock,
                            wavePhase = wavePhase,
                            palette = palette
                        )
                    }
                }
                return@Canvas
            }

            // 1B. Model-Specific Outer Atmosphere (Matrix Rain / Aero Wave Filaments / Ice Shards)
            when (model) {
                JarvisThemeModel.STEALTH_SHADOW -> drawStealthMatrixRings(
                    cx = cx,
                    cy = cy,
                    maxR = maxR,
                    matrixFall = matrixFall,
                    palette = palette,
                    paint = matrixPaint
                )
                JarvisThemeModel.AERO_GLOW -> drawAeroHorizontalWaveFilaments(
                    cx = cx,
                    cy = cy,
                    maxR = maxR,
                    wavePhase = wavePhase,
                    smoothLevel = smoothLevel,
                    palette = palette
                )
                JarvisThemeModel.AURORA_PEARL -> drawAuroraCrystalShards(
                    cx = cx,
                    cy = cy,
                    maxR = maxR,
                    slowRotation = slowRotation,
                    wavePhase = wavePhase,
                    palette = palette
                )
                else -> Unit
            }

            // 2. Swirling Dual-Tone Stardust / Ember / Bubble Particle Cloud around outer perimeter
            if (model == JarvisThemeModel.AERO_GLOW) {
                drawAeroOrbitingBubbles(
                    cx = cx,
                    cy = cy,
                    maxR = maxR,
                    slowRotation = slowRotation,
                    wavePhase = wavePhase,
                    palette = palette
                )
            } else {
                val dustCount = if (model == JarvisThemeModel.NOVA_VIOLET || model == JarvisThemeModel.FRIDAY_ROSE) 98 else 86
                for (i in 0 until dustCount) {
                    val seedA = (i * 137.508f) % 360f
                    val drift = slowRotation * if (i % 2 == 0) 0.32f else -0.24f
                    val rad = (seedA + drift) * (PI / 180.0)
                    val band = 0.855f + ((i * 29) % 100) / 100f * 0.14f
                    val px = cx + (cos(rad) * maxR * band).toFloat()
                    val py = cy + (sin(rad) * maxR * band).toFloat()
                    val isAccentSpark = (seedA in 310f..360f || seedA in 0f..50f || seedA in 115f..185f) && (i % 2 == 0)
                    val dotColor = if (isAccentSpark) palette.accentBright else palette.primaryBright
                    val alpha = (0.24f + 0.58f * abs(sin(wavePhase + i * 0.5f))).coerceIn(0.16f, 0.92f)
                    val radiusPx = when {
                        i % 13 == 0 -> 2.3.dp.toPx()
                        i % 5 == 0 -> 1.4.dp.toPx()
                        else -> 0.85.dp.toPx()
                    }
                    if (i % 13 == 0) {
                        drawCircle(
                            brush = Brush.radialGradient(
                                colors = listOf(dotColor.copy(alpha = alpha * 0.72f), Color.Transparent),
                                center = Offset(px, py),
                                radius = radiusPx * 3.4f
                            ),
                            radius = radiusPx * 3.4f,
                            center = Offset(px, py)
                        )
                    }
                    drawCircle(
                        color = dotColor.copy(alpha = alpha),
                        radius = radiusPx,
                        center = Offset(px, py)
                    )
                }
            }

            // 3. Outer Delicate Hairline Rings + 120 Graduated Ruler Tick Marks
            val outerEdgeR = maxR * 0.865f
            val tickOuterR = maxR * 0.845f
            val tickInnerR = maxR * 0.800f

            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        palette.accentBright.copy(alpha = 0.75f),
                        palette.primary.copy(alpha = 0.48f),
                        palette.accent.copy(alpha = 0.70f),
                        palette.primary.copy(alpha = 0.42f),
                        palette.accentBright.copy(alpha = 0.75f)
                    ),
                    center = center
                ),
                radius = outerEdgeR,
                center = center,
                style = Stroke(width = 1.2.dp.toPx())
            )
            drawCircle(
                color = palette.primary.copy(alpha = 0.28f),
                radius = tickInnerR - 2.dp.toPx(),
                center = center,
                style = Stroke(width = 0.8.dp.toPx())
            )

            rotate(degrees = slowRotation * 0.35f, pivot = center) {
                val tickCount = 120
                for (i in 0 until tickCount) {
                    val deg = i * (360f / tickCount)
                    val rad = deg * (PI / 180.0)
                    val isAccentArc = (deg in 300f..360f) || (deg in 0f..55f) || (deg in 115f..175f)
                    val isMajor = i % 6 == 0
                    val inner = if (isMajor) tickInnerR - 2.dp.toPx() else tickInnerR
                    val start = Offset(cx + (cos(rad) * inner).toFloat(), cy + (sin(rad) * inner).toFloat())
                    val end = Offset(cx + (cos(rad) * tickOuterR).toFloat(), cy + (sin(rad) * tickOuterR).toFloat())
                    val color = if (isAccentArc) {
                        palette.accentBright.copy(alpha = if (isMajor) 0.85f else 0.48f)
                    } else {
                        palette.primaryBright.copy(alpha = if (isMajor) 0.74f else 0.36f)
                    }
                    drawLine(
                        color = color,
                        start = start,
                        end = end,
                        strokeWidth = if (isMajor) 1.35.dp.toPx() else 0.75.dp.toPx()
                    )
                }
            }

            // 4. Glowing Dual-Tone Audio-Reactive Spectrum Waveform Halo (Inward Spikes)
            val haloRingR = maxR * 0.725f
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        palette.primary.copy(alpha = 0.45f),
                        palette.accentBright.copy(alpha = 0.48f),
                        palette.primary.copy(alpha = 0.45f),
                        palette.accentBright.copy(alpha = 0.50f),
                        palette.primary.copy(alpha = 0.45f)
                    ),
                    center = center
                ),
                radius = haloRingR,
                center = center,
                style = Stroke(width = 7.dp.toPx())
            )

            val waveBars = 144
            for (i in 0 until waveBars) {
                val deg = i * (360f / waveBars)
                val rad = deg * (PI / 180.0)
                val envelope = (
                    0.42f +
                        0.32f * abs(sin(rad * 3.0 + wavePhase * 1.4f)).toFloat() +
                        0.26f * abs(cos(rad * 7.0 - wavePhase * 1.9f)).toFloat()
                    ).coerceIn(0.15f, 1.0f)
                val spikeDepth = maxR * (0.04f + 0.105f * smoothLevel * envelope)

                val accentWeight = (
                    maxOf(
                        0f,
                        cos((deg - 315f) * PI / 180.0).toFloat(),
                        cos((deg - 135f) * PI / 180.0).toFloat()
                    )
                    ).coerceIn(0f, 1f)
                val barColor = lerp(palette.primaryBright, palette.accentBright, accentWeight * accentWeight)

                val pOuter = Offset(
                    cx + (cos(rad) * haloRingR).toFloat(),
                    cy + (sin(rad) * haloRingR).toFloat()
                )
                val pInner = Offset(
                    cx + (cos(rad) * (haloRingR - spikeDepth)).toFloat(),
                    cy + (sin(rad) * (haloRingR - spikeDepth)).toFloat()
                )
                drawLine(
                    color = barColor.copy(alpha = 0.74f),
                    start = pOuter,
                    end = pInner,
                    strokeWidth = 1.4.dp.toPx(),
                    cap = StrokeCap.Round
                )
            }

            // Razor-bright glowing perimeter filament of the waveform ring
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        palette.primaryBright,
                        palette.plasmaCell,
                        palette.accentBright,
                        palette.chassisSpec,
                        palette.primaryBright,
                        palette.plasmaCell,
                        palette.accentBright,
                        palette.primaryBright
                    ),
                    center = center
                ),
                radius = haloRingR,
                center = center,
                style = Stroke(width = 2.6.dp.toPx())
            )

            // Twin Specular Flare Accents at ~1:30 and ~7:30 o'clock
            listOf(-42.0, 138.0).forEach { flareDeg ->
                val fRad = flareDeg * (PI / 180.0)
                val fx = cx + (cos(fRad) * haloRingR).toFloat()
                val fy = cy + (sin(fRad) * haloRingR).toFloat()
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(
                            palette.chassisSpec.copy(alpha = 0.88f),
                            palette.accentBright.copy(alpha = 0.45f),
                            Color.Transparent
                        ),
                        center = Offset(fx, fy),
                        radius = maxR * 0.14f
                    ),
                    radius = maxR * 0.14f,
                    center = Offset(fx, fy)
                )
            }

            // 5. Heavy 3D Beveled Metallic Reactor Chassis Ring
            val chassisOuterR = maxR * 0.545f

            // Model 7 (Aero Glow): Sculpted Metallic Silver Turbine-Blade Outer Flange
            if (model == JarvisThemeModel.AERO_GLOW) {
                drawAeroSilverTurbineFlange(
                    cx = cx,
                    cy = cy,
                    chassisOuterR = chassisOuterR,
                    rotationDeg = slowRotation * 0.5f
                )
            }

            // Dark outer shadow groove
            drawCircle(
                color = palette.bgDeep,
                radius = chassisOuterR + 4.dp.toPx(),
                center = center,
                style = Stroke(width = 5.dp.toPx())
            )
            // Metallic brushed outer bevel
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        palette.chassisDark,
                        palette.chassisMid,
                        palette.chassisLight,
                        palette.chassisMid,
                        palette.chassisDark,
                        palette.chassisMid,
                        palette.chassisSpec,
                        palette.chassisDark
                    ),
                    center = center
                ),
                radius = chassisOuterR,
                center = center,
                style = Stroke(width = 8.5.dp.toPx())
            )
            // Thin dark recessed lip inside bevel
            drawCircle(
                color = palette.panelDark,
                radius = chassisOuterR - 5.dp.toPx(),
                center = center,
                style = Stroke(width = 2.2.dp.toPx())
            )

            // 6. 10 Glowing Plasma Cells Separated by 10 Trapezoidal Metallic Coils
            val cellMidR = maxR * 0.420f
            val cellOuterR = maxR * 0.495f
            val cellInnerR = maxR * 0.340f
            val cellStroke = cellOuterR - cellInnerR
            val cellTopLeft = Offset(cx - cellMidR, cy - cellMidR)
            val cellArcSize = Size(cellMidR * 2f, cellMidR * 2f)

            val coilRotation = when {
                reactorState == ReactorState.THINKING -> innerRotation * 1.4f
                model == JarvisThemeModel.AERO_GLOW -> slowRotation * 0.25f
                else -> 0f
            }
            rotate(degrees = coilRotation, pivot = center) {
                drawCircle(
                    color = palette.bgMid,
                    radius = cellOuterR + 1.dp.toPx(),
                    center = center
                )

                val segments = 10
                val step = 360f / segments
                for (i in 0 until segments) {
                    val centerDeg = i * step + 18f
                    // Aero Glow alternates Sapphire Blue and Neon Pink plasma cells; Nova Violet alternates Violet & Cyan
                    val cellGlowColor = when (model) {
                        JarvisThemeModel.AERO_GLOW -> if (i % 2 == 0) Color(0xFF007FFF) else Color(0xFFFF40C8)
                        JarvisThemeModel.NOVA_VIOLET -> if (i % 2 == 0) palette.primary else palette.accent
                        else -> coreTint
                    }
                    val cellBodyColor = when (model) {
                        JarvisThemeModel.AERO_GLOW -> if (i % 2 == 0) Color(0xFF8CD6FF) else Color(0xFFFFB2EA)
                        JarvisThemeModel.NOVA_VIOLET -> if (i % 2 == 0) palette.plasmaCell else Color(0xFFA8FFFF)
                        else -> palette.plasmaCell
                    }

                    drawArc(
                        color = cellGlowColor.copy(alpha = 0.56f + 0.34f * smoothLevel),
                        startAngle = centerDeg - 13f,
                        sweepAngle = 26f,
                        useCenter = false,
                        topLeft = cellTopLeft,
                        size = cellArcSize,
                        style = Stroke(width = cellStroke + 4.dp.toPx(), cap = StrokeCap.Butt)
                    )
                    drawArc(
                        color = cellBodyColor,
                        startAngle = centerDeg - 10.5f,
                        sweepAngle = 21f,
                        useCenter = false,
                        topLeft = cellTopLeft,
                        size = cellArcSize,
                        style = Stroke(width = cellStroke - 2.dp.toPx(), cap = StrokeCap.Butt)
                    )
                    drawArc(
                        color = Color.White.copy(alpha = 0.88f),
                        startAngle = centerDeg - 7.5f,
                        sweepAngle = 15f,
                        useCenter = false,
                        topLeft = cellTopLeft,
                        size = cellArcSize,
                        style = Stroke(width = cellStroke * 0.45f, cap = StrokeCap.Butt)
                    )
                }

                // 10 Sculpted Trapezoidal Metallic Coils
                for (i in 0 until segments) {
                    val deg = i * step - 90f
                    val halfOuter = 6.4f
                    val halfInner = 7.4f
                    val a1 = (deg - halfOuter) * (PI / 180.0)
                    val a2 = (deg + halfOuter) * (PI / 180.0)
                    val a3 = (deg + halfInner) * (PI / 180.0)
                    val a4 = (deg - halfInner) * (PI / 180.0)

                    val coilPath = Path().apply {
                        moveTo(cx + (cos(a1) * (cellOuterR + 3.dp.toPx())).toFloat(), cy + (sin(a1) * (cellOuterR + 3.dp.toPx())).toFloat())
                        lineTo(cx + (cos(a2) * (cellOuterR + 3.dp.toPx())).toFloat(), cy + (sin(a2) * (cellOuterR + 3.dp.toPx())).toFloat())
                        lineTo(cx + (cos(a3) * (cellInnerR - 2.dp.toPx())).toFloat(), cy + (sin(a3) * (cellInnerR - 2.dp.toPx())).toFloat())
                        lineTo(cx + (cos(a4) * (cellInnerR - 2.dp.toPx())).toFloat(), cy + (sin(a4) * (cellInnerR - 2.dp.toPx())).toFloat())
                        close()
                    }
                    drawPath(
                        path = coilPath,
                        brush = Brush.linearGradient(
                            colors = listOf(palette.coilDark, palette.coilBright, palette.coilMid, palette.coilDark),
                            start = Offset(cx + (cos(a1) * cellOuterR).toFloat(), cy + (sin(a1) * cellOuterR).toFloat()),
                            end = Offset(cx + (cos(a3) * cellInnerR).toFloat(), cy + (sin(a3) * cellInnerR).toFloat())
                        )
                    )
                    drawPath(
                        path = coilPath,
                        color = palette.bgDeep,
                        style = Stroke(width = 1.2.dp.toPx())
                    )
                    val midRad = deg * (PI / 180.0)
                    drawLine(
                        color = palette.chassisSpec.copy(alpha = 0.72f),
                        start = Offset(cx + (cos(midRad) * (cellOuterR + 1.dp.toPx())).toFloat(), cy + (sin(midRad) * (cellOuterR + 1.dp.toPx())).toFloat()),
                        end = Offset(cx + (cos(midRad) * cellInnerR).toFloat(), cy + (sin(midRad) * cellInnerR).toFloat()),
                        strokeWidth = 1.4.dp.toPx()
                    )
                }
            }

            // 7. Recessed Metallic Inner Collar Ring + Rivet Bolts
            val innerCollarR = maxR * 0.315f
            drawCircle(
                color = palette.panelDark,
                radius = innerCollarR + 4.dp.toPx(),
                center = center
            )
            drawCircle(
                brush = Brush.sweepGradient(
                    colors = listOf(
                        palette.chassisDark,
                        palette.chassisLight,
                        palette.chassisDark,
                        palette.chassisMid,
                        palette.chassisDark
                    ),
                    center = center
                ),
                radius = innerCollarR + 2.dp.toPx(),
                center = center,
                style = Stroke(width = 4.dp.toPx())
            )
            val boltAngles = if (model == JarvisThemeModel.FRIDAY_ROSE || model == JarvisThemeModel.AURORA_PEARL) {
                listOf(-90.0, 30.0, 150.0)
            } else {
                listOf(0.0, 90.0, 180.0, 270.0)
            }
            boltAngles.forEach { boltDeg ->
                val bRad = boltDeg * (PI / 180.0)
                val bx = cx + (cos(bRad) * (innerCollarR + 2.dp.toPx())).toFloat()
                val by = cy + (sin(bRad) * (innerCollarR + 2.dp.toPx())).toFloat()
                drawCircle(color = palette.bgDeep, radius = 2.6.dp.toPx(), center = Offset(bx, by))
                drawCircle(color = palette.primaryBright.copy(alpha = 0.88f), radius = 1.3.dp.toPx(), center = Offset(bx, by))
            }

            // 8. Model-Specific Ultra-Luminous Energy Core Architecture
            when (model) {
                JarvisThemeModel.CRIMSON_ARMOR -> drawCrimsonTriangularCore(
                    center = center,
                    innerCollarR = innerCollarR,
                    breathPulse = breathPulse,
                    smoothLevel = smoothLevel,
                    innerRotation = innerRotation,
                    palette = palette
                )
                JarvisThemeModel.STEALTH_SHADOW -> drawStealthTacticalCore(
                    center = center,
                    innerCollarR = innerCollarR,
                    breathPulse = breathPulse,
                    smoothLevel = smoothLevel,
                    innerRotation = innerRotation,
                    palette = palette
                )
                JarvisThemeModel.FRIDAY_ROSE -> drawFridayCrystalStarCore(
                    center = center,
                    innerCollarR = innerCollarR,
                    breathPulse = breathPulse,
                    smoothLevel = smoothLevel,
                    palette = palette
                )
                JarvisThemeModel.NOVA_VIOLET -> drawNovaGalaxyCore(
                    center = center,
                    innerCollarR = innerCollarR,
                    breathPulse = breathPulse,
                    smoothLevel = smoothLevel,
                    innerRotation = innerRotation,
                    palette = palette
                )
                JarvisThemeModel.AURORA_PEARL -> drawAuroraDiamondCore(
                    center = center,
                    innerCollarR = innerCollarR,
                    breathPulse = breathPulse,
                    smoothLevel = smoothLevel,
                    innerRotation = innerRotation,
                    palette = palette
                )
                JarvisThemeModel.AERO_GLOW -> drawAeroIridescentCore(
                    center = center,
                    innerCollarR = innerCollarR,
                    breathPulse = breathPulse,
                    smoothLevel = smoothLevel,
                    innerRotation = innerRotation,
                    palette = palette
                )
                JarvisThemeModel.CLASSIC_JARVIS -> drawClassicCircularCore(
                    center = center,
                    innerCollarR = innerCollarR,
                    maxR = maxR,
                    breathPulse = breathPulse,
                    smoothLevel = smoothLevel,
                    innerRotation = innerRotation,
                    coreTint = coreTint,
                    palette = palette
                )
            }

            // 8B. 12-Color Prismatic Holographic Voice Core strictly inside the Arc Reactor center when user speaks
            if (prismIntensity > 0.01f) {
                drawTwelveColorVoiceCore(
                    center = center,
                    innerCollarR = innerCollarR,
                    intensity = prismIntensity,
                    voiceEnergy = smoothVoiceEnergy,
                    colorPhase = prismColorPhase,
                    spinDeg = prismSpinDeg,
                    wavePhase = wavePhase
                )
            }

            // 9. Outer Perimeter Lighting + Periodic Electric Lightning Flashes around the Iron Man logo when JARVIS speaks
            if (speakRimIntensity > 0.01f) {
                drawJarvisSpeakingPerimeterLightning(
                    center = center,
                    maxR = maxR,
                    intensity = speakRimIntensity,
                    speakingEnergy = smoothSpeakingEnergy,
                    spinDeg = prismSpinDeg,
                    lightningClock = lightningClock,
                    wavePhase = wavePhase,
                    palette = palette
                )
            }
        }
    }
}

private val TWELVE_CORE_PRISM_COLORS = listOf(
    Color(0xFF00F0FF), // 1. Electric Arc Cyan
    Color(0xFF2979FF), // 2. Hyper Plasma Blue
    Color(0xFF651FFF), // 3. Quantum Indigo
    Color(0xFFAA00FF), // 4. Neon Ultraviolet
    Color(0xFFFF00CC), // 5. Hologram Magenta
    Color(0xFFFF1744), // 6. Crimson Nova
    Color(0xFFFF5722), // 7. Solar Vermilion
    Color(0xFFFFAB00), // 8. Stark Amber Gold
    Color(0xFFFFEE00), // 9. Arc Sunburst Yellow
    Color(0xFF76FF03), // 10. Bio-Lime Neon
    Color(0xFF00E676), // 11. Emerald Plasma
    Color(0xFF1DE9B6)  // 12. Prism Turquoise
)

/**
 * Renders a vibrant 12-color rotating holographic plasma spectrum strictly inside the center core
 * (`innerCollarR`) of the Iron Man Arc Reactor whenever the user speaks.
 */
private fun DrawScope.drawTwelveColorVoiceCore(
    center: Offset,
    innerCollarR: Float,
    intensity: Float,
    voiceEnergy: Float,
    colorPhase: Float,
    spinDeg: Float,
    wavePhase: Float
) {
    val count = TWELVE_CORE_PRISM_COLORS.size
    val idxA = colorPhase.toInt().mod(count)
    val idxB = (idxA + 1) % count
    val idxC = (idxA + 4) % count
    val idxD = (idxA + 8) % count
    val frac = colorPhase - colorPhase.toInt()

    val primaryCycle = lerp(TWELVE_CORE_PRISM_COLORS[idxA], TWELVE_CORE_PRISM_COLORS[idxB], frac)
    val secondaryCycle = lerp(TWELVE_CORE_PRISM_COLORS[idxC], TWELVE_CORE_PRISM_COLORS[(idxC + 1) % count], frac)
    val tertiaryCycle = lerp(TWELVE_CORE_PRISM_COLORS[idxD], TWELVE_CORE_PRISM_COLORS[(idxD + 1) % count], frac)

    val coreR = innerCollarR * (0.94f + voiceEnergy * 0.04f)
    val sweepColors = TWELVE_CORE_PRISM_COLORS + TWELVE_CORE_PRISM_COLORS.first()

    // 1. Deep multi-color radial plasma bloom strictly inside innerCollarR
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.92f * intensity),
                primaryCycle.copy(alpha = (0.88f * intensity).coerceIn(0f, 1f)),
                secondaryCycle.copy(alpha = (0.76f * intensity).coerceIn(0f, 1f)),
                tertiaryCycle.copy(alpha = (0.48f * intensity).coerceIn(0f, 1f)),
                Color.Transparent
            ),
            center = center,
            radius = coreR
        ),
        radius = coreR,
        center = center
    )

    // 2. Swirling 12-color prismatic energy ring orbiting inside the core
    rotate(degrees = spinDeg, pivot = center) {
        val outerRingR = innerCollarR * 0.80f
        drawCircle(
            brush = Brush.sweepGradient(
                colors = sweepColors.map { it.copy(alpha = (0.90f * intensity).coerceIn(0f, 1f)) },
                center = center
            ),
            radius = outerRingR,
            center = center,
            style = Stroke(width = (4.2f + voiceEnergy * 3.0f).dp.toPx())
        )

        // 12 individual prismatic color-arcs pulsing dynamically with voice
        val arcR = innerCollarR * 0.62f
        val arcBox = Offset(center.x - arcR, center.y - arcR)
        val arcSize = Size(arcR * 2f, arcR * 2f)
        for (i in 0 until count) {
            val pulse = 0.55f + 0.45f * abs(sin(wavePhase * 1.5f + i * 0.65f))
            val color = TWELVE_CORE_PRISM_COLORS[i]
            drawArc(
                color = color.copy(alpha = (intensity * (0.65f + 0.35f * pulse)).coerceIn(0f, 1f)),
                startAngle = i * 30f + 3f,
                sweepAngle = 22f,
                useCenter = false,
                topLeft = arcBox,
                size = arcSize,
                style = Stroke(
                    width = (2.8f + voiceEnergy * 2.6f * pulse).dp.toPx(),
                    cap = StrokeCap.Round
                )
            )
        }
    }

    // 3. Counter-rotating inner 12-color holographic starburst petals inside core
    rotate(degrees = -spinDeg * 1.4f, pivot = center) {
        val innerR = innerCollarR * 0.24f
        for (i in 0 until count) {
            val rad = (i * 30.0) * (PI / 180.0)
            val pulse = 0.48f + 0.52f * abs(cos(wavePhase * 1.8f + i * 0.9f))
            val tipR = innerCollarR * (0.44f + voiceEnergy * 0.30f * pulse)
            drawLine(
                color = TWELVE_CORE_PRISM_COLORS[i].copy(alpha = (0.85f * intensity).coerceIn(0f, 1f)),
                start = Offset(
                    center.x + (cos(rad) * innerR).toFloat(),
                    center.y + (sin(rad) * innerR).toFloat()
                ),
                end = Offset(
                    center.x + (cos(rad) * tipR).toFloat(),
                    center.y + (sin(rad) * tipR).toFloat()
                ),
                strokeWidth = (1.6f + voiceEnergy * 1.2f).dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }

    // 4. Breathing luminous prismatic center heart (cycles smoothly across all 12 colors)
    val heartR = innerCollarR * (0.34f + voiceEnergy * 0.12f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White.copy(alpha = 0.95f * intensity),
                primaryCycle.copy(alpha = 0.85f * intensity),
                secondaryCycle.copy(alpha = 0.45f * intensity),
                Color.Transparent
            ),
            center = center,
            radius = heartR * 1.35f
        ),
        radius = heartR * 1.35f,
        center = center
    )
    drawCircle(
        color = Color.White.copy(alpha = 0.92f * intensity),
        radius = heartR * 0.45f,
        center = center
    )
}

/**
 * Deterministic pseudo-random helper in [-1f, 1f] for crisp organic lightning bolt geometry.
 */
private fun lightningNoise(seed: Int): Float {
    var x = seed * 374761393 + 668265263
    x = (x xor (x ushr 13)) * 1274126177
    x = x xor (x ushr 16)
    return ((x and 0xFFFF) / 32767.5f) - 1f
}

/**
 * Renders vibrant outer-perimeter holographic lighting and periodic high-voltage electric
 * lightning flashes ("বিদ্যুৎ চমকানোর মতন ঝলক") strictly around the outer sides/rim of the
 * Iron Man Arc Reactor logo whenever JARVIS speaks (never obscuring the center core).
 */
private fun DrawScope.drawJarvisSpeakingPerimeterLightning(
    center: Offset,
    maxR: Float,
    intensity: Float,
    speakingEnergy: Float,
    spinDeg: Float,
    lightningClock: Float,
    wavePhase: Float,
    palette: JarvisThemePalette
) {
    val rimR = maxR * 0.885f
    val electricCyan = Color(0xFF00F0FF)
    val electricIce = Color(0xFFA8FAFF)
    val starkGold = palette.accentBright

    // Compute periodic double-flicker lightning strike envelope (~every 1.35s)
    val primaryPeriod = 1.35f
    val primaryCycle = (lightningClock / primaryPeriod).toInt()
    val primaryLocal = (lightningClock % primaryPeriod) / primaryPeriod
    val primaryFlash = when {
        primaryLocal < 0.055f -> (primaryLocal / 0.055f)
        primaryLocal < 0.095f -> 1f - ((primaryLocal - 0.055f) / 0.04f) * 0.72f
        primaryLocal < 0.150f -> 0.28f + ((primaryLocal - 0.095f) / 0.055f) * 0.68f
        primaryLocal < 0.235f -> 0.96f * (1f - ((primaryLocal - 0.150f) / 0.085f))
        else -> 0f
    }.coerceIn(0f, 1f)

    // Secondary staggered micro-spark burst when voice energy is lively
    val shiftedClock = (lightningClock + 0.68f) % 10f
    val secondaryPeriod = 1.65f
    val secondaryCycle = (shiftedClock / secondaryPeriod).toInt() + 100
    val secondaryLocal = (shiftedClock % secondaryPeriod) / secondaryPeriod
    val secondaryFlash = if (speakingEnergy > 0.34f) {
        when {
            secondaryLocal < 0.045f -> secondaryLocal / 0.045f
            secondaryLocal < 0.135f -> 1f - ((secondaryLocal - 0.045f) / 0.09f)
            else -> 0f
        }.coerceIn(0f, 1f) * 0.82f
    } else {
        0f
    }

    val combinedFlash = maxOf(primaryFlash, secondaryFlash)

    // 1. Luminous Electric Rim Aura strictly hugging the outer circumference of the Arc Reactor logo
    val glowWidth = (10f + speakingEnergy * 6f + combinedFlash * 5f).dp.toPx()
    drawCircle(
        brush = Brush.sweepGradient(
            colors = listOf(
                electricCyan.copy(alpha = (0.34f + speakingEnergy * 0.22f + combinedFlash * 0.24f) * intensity),
                starkGold.copy(alpha = (0.28f + speakingEnergy * 0.20f) * intensity),
                palette.primaryBright.copy(alpha = (0.36f + speakingEnergy * 0.22f + combinedFlash * 0.24f) * intensity),
                electricIce.copy(alpha = (0.30f + combinedFlash * 0.30f) * intensity),
                electricCyan.copy(alpha = (0.34f + speakingEnergy * 0.22f + combinedFlash * 0.24f) * intensity)
            ),
            center = center
        ),
        radius = rimR,
        center = center,
        style = Stroke(width = glowWidth)
    )

    // 2. Smoothly Orbiting High-Voltage Plasma Energy Arcs along the outer sides of the logo
    val arcBox = Offset(center.x - rimR, center.y - rimR)
    val arcSize = Size(rimR * 2f, rimR * 2f)
    val pulseSweep = 46f + speakingEnergy * 34f
    for (k in 0 until 3) {
        val startAngle = (spinDeg * 1.15f + k * 120f) % 360f
        val arcAccent = if (k % 2 == 0) electricCyan else starkGold
        // Soft plasma bloom
        drawArc(
            color = arcAccent.copy(alpha = (0.36f + speakingEnergy * 0.25f) * intensity),
            startAngle = startAngle,
            sweepAngle = pulseSweep,
            useCenter = false,
            topLeft = arcBox,
            size = arcSize,
            style = Stroke(width = (6.0f + speakingEnergy * 2.5f).dp.toPx(), cap = StrokeCap.Round)
        )
        // Razor-crisp bright filament core
        drawArc(
            color = electricIce.copy(alpha = (0.82f + combinedFlash * 0.18f) * intensity),
            startAngle = startAngle + 5f,
            sweepAngle = (pulseSweep - 10f).coerceAtLeast(18f),
            useCenter = false,
            topLeft = arcBox,
            size = arcSize,
            style = Stroke(width = (2.1f + speakingEnergy * 1.1f).dp.toPx(), cap = StrokeCap.Round)
        )
    }

    // Counter-rotating fine electric current highlight around the rim
    val counterR = maxR * 0.925f
    val counterBox = Offset(center.x - counterR, center.y - counterR)
    val counterSize = Size(counterR * 2f, counterR * 2f)
    for (k in 0 until 2) {
        val startAngle = ((-spinDeg * 1.6f) + k * 180f) % 360f
        drawArc(
            color = palette.primaryBright.copy(alpha = (0.58f + 0.24f * abs(sin(wavePhase + k))) * intensity),
            startAngle = startAngle,
            sweepAngle = 38f + speakingEnergy * 22f,
            useCenter = false,
            topLeft = counterBox,
            size = counterSize,
            style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round)
        )
    }

    // 3. Periodic Jagged Electric Lightning Flashes ("মাঝে মাঝে বিদ্যুৎ চমকানোর মতন ঝলক") around the outer rim
    if (primaryFlash > 0.04f) {
        // Brief bright electric flash rim surge
        drawCircle(
            color = electricIce.copy(alpha = (0.45f * primaryFlash * intensity).coerceIn(0f, 0.7f)),
            radius = rimR,
            center = center,
            style = Stroke(width = 2.6.dp.toPx())
        )
        // 2-3 crisp jagged lightning bolts crackling along different sides of the outer logo rim
        val boltCount = if (speakingEnergy > 0.52f) 3 else 2
        for (b in 0 until boltCount) {
            val seedBase = primaryCycle * 97 + b * 31
            val startDeg = ((lightningNoise(seedBase) + 1f) * 180f + b * 125f) % 360f
            val spanDeg = 42f + (lightningNoise(seedBase + 7) + 1f) * 16f
            drawPerimeterLightningBolt(
                center = center,
                baseR = maxR * 0.905f,
                jitterR = maxR * 0.068f,
                startDeg = startDeg,
                spanDeg = spanDeg,
                seed = seedBase + (primaryLocal * 24f).toInt(),
                flashAlpha = primaryFlash * intensity,
                coronaColor = electricCyan,
                edgeColor = electricIce
            )
        }
    }

    if (secondaryFlash > 0.05f) {
        val seedBase = secondaryCycle * 73 + 19
        val startDeg = ((lightningNoise(seedBase) + 1f) * 180f) % 360f
        drawPerimeterLightningBolt(
            center = center,
            baseR = maxR * 0.915f,
            jitterR = maxR * 0.060f,
            startDeg = startDeg,
            spanDeg = 36f + (lightningNoise(seedBase + 5) + 1f) * 12f,
            seed = seedBase + (secondaryLocal * 20f).toInt(),
            flashAlpha = secondaryFlash * intensity,
            coronaColor = starkGold,
            edgeColor = electricIce
        )
    }
}

/**
 * Draws a single realistic jagged electric lightning bolt with forked micro-branches and bright
 * discharge node bursts tightly hugging the outer perimeter of the Arc Reactor logo.
 */
private fun DrawScope.drawPerimeterLightningBolt(
    center: Offset,
    baseR: Float,
    jitterR: Float,
    startDeg: Float,
    spanDeg: Float,
    seed: Int,
    flashAlpha: Float,
    coronaColor: Color,
    edgeColor: Color
) {
    val alpha = flashAlpha.coerceIn(0f, 1f)
    if (alpha <= 0.02f) return

    val segments = 10
    val boltPath = Path()
    val points = ArrayList<Offset>(segments + 1)

    for (s in 0..segments) {
        val t = s / segments.toFloat()
        val deg = startDeg + spanDeg * t
        val rad = deg * (PI / 180.0)
        // Pin start and end anchors near the logo rim, jagged spikes in the middle
        val endTaper = sin(t * PI).toFloat()
        val rOffset = lightningNoise(seed + s * 13) * jitterR * (0.25f + 0.75f * endTaper)
        val r = (baseR + rOffset).coerceIn(baseR - jitterR * 0.85f, baseR + jitterR * 1.15f)
        val pt = Offset(
            center.x + (cos(rad) * r).toFloat(),
            center.y + (sin(rad) * r).toFloat()
        )
        points.add(pt)
        if (s == 0) boltPath.moveTo(pt.x, pt.y) else boltPath.lineTo(pt.x, pt.y)
    }

    // 3-layer high-voltage lightning discharge (wide electric corona -> bright cyan plasma -> white-hot core)
    drawPath(
        path = boltPath,
        color = coronaColor.copy(alpha = 0.42f * alpha),
        style = Stroke(width = 6.2.dp.toPx(), cap = StrokeCap.Round)
    )
    drawPath(
        path = boltPath,
        color = edgeColor.copy(alpha = 0.86f * alpha),
        style = Stroke(width = 2.6.dp.toPx(), cap = StrokeCap.Round)
    )
    drawPath(
        path = boltPath,
        color = Color.White.copy(alpha = 0.98f * alpha),
        style = Stroke(width = 1.25.dp.toPx(), cap = StrokeCap.Round)
    )

    // Forked micro-lightning branch shooting out from middle of bolt
    val forkIdx = 4 + (abs(seed) % 3)
    if (forkIdx in 2 until points.size - 2) {
        val origin = points[forkIdx]
        val forkDeg = startDeg + spanDeg * (forkIdx / segments.toFloat()) + lightningNoise(seed + 41) * 14f
        val forkRad = forkDeg * (PI / 180.0)
        val midPt = Offset(
            origin.x + (cos(forkRad) * jitterR * 0.65f).toFloat(),
            origin.y + (sin(forkRad) * jitterR * 0.65f).toFloat()
        )
        val tipRad = (forkDeg + lightningNoise(seed + 53) * 22f) * (PI / 180.0)
        val tipPt = Offset(
            midPt.x + (cos(tipRad) * jitterR * 0.55f).toFloat(),
            midPt.y + (sin(tipRad) * jitterR * 0.55f).toFloat()
        )
        val forkPath = Path().apply {
            moveTo(origin.x, origin.y)
            lineTo(midPt.x, midPt.y)
            lineTo(tipPt.x, tipPt.y)
        }
        drawPath(
            path = forkPath,
            color = coronaColor.copy(alpha = 0.45f * alpha),
            style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
        )
        drawPath(
            path = forkPath,
            color = Color.White.copy(alpha = 0.92f * alpha),
            style = Stroke(width = 1.0.dp.toPx(), cap = StrokeCap.Round)
        )
    }

    // Crisp electric spark flash bursts at the bolt anchor points
    val firstPt = points.first()
    val lastPt = points.last()
    val sparkR = 11.dp.toPx() * (0.7f + 0.5f * alpha)
    listOf(firstPt, lastPt).forEach { pt ->
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.95f * alpha),
                    edgeColor.copy(alpha = 0.65f * alpha),
                    coronaColor.copy(alpha = 0.28f * alpha),
                    Color.Transparent
                ),
                center = pt,
                radius = sparkR
            ),
            radius = sparkR,
            center = pt
        )
    }
}

private fun DrawScope.drawClassicCircularCore(
    center: Offset,
    innerCollarR: Float,
    maxR: Float,
    breathPulse: Float,
    smoothLevel: Float,
    innerRotation: Float,
    coreTint: Color,
    palette: JarvisThemePalette
) {
    val coreRingR = maxR * 0.235f
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White,
                palette.plasmaCore,
                coreTint.copy(alpha = 0.85f),
                palette.primaryDim.copy(alpha = 0.35f),
                Color.Transparent
            ),
            center = center,
            radius = innerCollarR * breathPulse
        ),
        radius = innerCollarR * breathPulse,
        center = center
    )
    rotate(degrees = innerRotation, pivot = center) {
        val cBox = Offset(center.x - coreRingR, center.y - coreRingR)
        val cSize = Size(coreRingR * 2f, coreRingR * 2f)
        for (k in 0 until 4) {
            drawArc(
                color = palette.primaryBright.copy(alpha = 0.92f),
                startAngle = k * 90f + 8f,
                sweepAngle = 74f,
                useCenter = false,
                topLeft = cBox,
                size = cSize,
                style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }
    val centerCoreR = maxR * 0.165f * breathPulse * (1f + smoothLevel * 0.08f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White,
                palette.plasmaCore,
                palette.primaryBright.copy(alpha = 0.78f),
                Color.Transparent
            ),
            center = center,
            radius = centerCoreR * 1.35f
        ),
        radius = centerCoreR * 1.35f,
        center = center
    )
    drawCircle(color = Color.White, radius = centerCoreR * 0.64f, center = center)
}

/**
 * Model 2: Crimson Armor — Fiery Red & Armored Gold Inverted Triangular Mark-VI Energy Core.
 */
private fun DrawScope.drawCrimsonTriangularCore(
    center: Offset,
    innerCollarR: Float,
    breathPulse: Float,
    smoothLevel: Float,
    innerRotation: Float,
    palette: JarvisThemePalette
) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White,
                palette.accentBright.copy(alpha = 0.9f),
                palette.primary.copy(alpha = 0.72f),
                Color.Transparent
            ),
            center = center,
            radius = innerCollarR * breathPulse
        ),
        radius = innerCollarR * breathPulse,
        center = center
    )

    // Inverted Iron Man triangle housing
    val triR = innerCollarR * 0.86f * (0.97f + smoothLevel * 0.06f)
    val outerTri = buildRoundedTrianglePath(center, triR, startDeg = 90.0)
    val innerTri = buildRoundedTrianglePath(center, triR * 0.64f, startDeg = 90.0)

    drawPath(
        path = outerTri,
        color = palette.primary.copy(alpha = 0.55f),
        style = Stroke(width = 6.dp.toPx())
    )
    drawPath(
        path = outerTri,
        brush = Brush.linearGradient(
            colors = listOf(palette.chassisLight, palette.accent, palette.chassisDark, palette.accentBright),
            start = Offset(center.x - triR, center.y - triR),
            end = Offset(center.x + triR, center.y + triR)
        ),
        style = Stroke(width = 3.2.dp.toPx())
    )
    drawPath(
        path = innerTri,
        brush = Brush.radialGradient(
            colors = listOf(Color.White, palette.accentBright, palette.primary),
            center = center,
            radius = triR * 0.85f
        )
    )
    drawPath(
        path = innerTri,
        color = Color.White.copy(alpha = 0.95f),
        style = Stroke(width = 1.6.dp.toPx())
    )

    rotate(degrees = innerRotation * 0.6f, pivot = center) {
        drawCircle(
            color = palette.accentBright.copy(alpha = 0.55f),
            radius = innerCollarR * 0.76f,
            center = center,
            style = Stroke(width = 1.2.dp.toPx())
        )
    }
    drawCircle(
        color = Color.White,
        radius = innerCollarR * 0.24f * breathPulse,
        center = center
    )
}

/**
 * Model 3: Stealth Shadow — Tactical Emerald Concentric Reticle Core + Falling Matrix Binary Rings.
 */
private fun DrawScope.drawStealthTacticalCore(
    center: Offset,
    innerCollarR: Float,
    breathPulse: Float,
    smoothLevel: Float,
    innerRotation: Float,
    palette: JarvisThemePalette
) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White,
                palette.primaryBright,
                palette.primary.copy(alpha = 0.78f),
                palette.bgDeep.copy(alpha = 0.45f),
                Color.Transparent
            ),
            center = center,
            radius = innerCollarR * breathPulse
        ),
        radius = innerCollarR * breathPulse,
        center = center
    )

    // Pulsing concentric emerald tactical rings
    listOf(0.84f, 0.64f, 0.45f).forEachIndexed { idx, factor ->
        val r = innerCollarR * factor * (if (idx == 0) 1f else breathPulse)
        drawCircle(
            color = palette.primary.copy(alpha = 0.85f - idx * 0.12f),
            radius = r,
            center = center,
            style = Stroke(width = if (idx == 1) 2.5.dp.toPx() else 1.4.dp.toPx())
        )
    }

    // Rotating stealth crosshair ticks
    rotate(degrees = innerRotation, pivot = center) {
        for (i in 0 until 8) {
            val rad = (i * 45.0) * (PI / 180.0)
            val r1 = innerCollarR * 0.50f
            val r2 = innerCollarR * (if (i % 2 == 0) 0.90f else 0.74f)
            drawLine(
                color = if (i % 2 == 0) palette.primaryBright else palette.accentBright,
                start = Offset(center.x + (cos(rad) * r1).toFloat(), center.y + (sin(rad) * r1).toFloat()),
                end = Offset(center.x + (cos(rad) * r2).toFloat(), center.y + (sin(rad) * r2).toFloat()),
                strokeWidth = 1.6.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
    }

    drawCircle(
        color = Color.White,
        radius = innerCollarR * (0.28f + smoothLevel * 0.06f) * breathPulse,
        center = center
    )
}

/**
 * Model 4: FRIDAY Rose — Luminous 3-Pointed Pink Crystal Star Core + Rose-Gold Tri-Collar Mounts.
 */
private fun DrawScope.drawFridayCrystalStarCore(
    center: Offset,
    innerCollarR: Float,
    breathPulse: Float,
    smoothLevel: Float,
    palette: JarvisThemePalette
) {
    // 3 Rose-Gold triangular mounting collars at -90, 30, 150 degrees (exact reference geometry!)
    listOf(-90.0, 30.0, 150.0).forEach { deg ->
        val rad = deg * (PI / 180.0)
        val aL = (deg - 20.0) * (PI / 180.0)
        val aR = (deg + 20.0) * (PI / 180.0)
        val rOut = innerCollarR * 0.96f
        val rIn = innerCollarR * 0.56f
        val mount = Path().apply {
            moveTo(center.x + (cos(rad) * rOut).toFloat(), center.y + (sin(rad) * rOut).toFloat())
            lineTo(center.x + (cos(aR) * rIn).toFloat(), center.y + (sin(aR) * rIn).toFloat())
            lineTo(center.x + (cos(aL) * rIn).toFloat(), center.y + (sin(aL) * rIn).toFloat())
            close()
        }
        drawPath(
            path = mount,
            brush = Brush.linearGradient(
                colors = listOf(palette.chassisLight, palette.chassisMid, palette.chassisDark),
                start = center,
                end = Offset(center.x + (cos(rad) * rOut).toFloat(), center.y + (sin(rad) * rOut).toFloat())
            )
        )
        drawPath(path = mount, color = palette.bgDeep, style = Stroke(width = 1.1.dp.toPx()))
    }

    // Soft pink radial crystal bloom
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White,
                Color(0xFFFFD4EE),
                palette.primary.copy(alpha = 0.85f),
                Color.Transparent
            ),
            center = center,
            radius = innerCollarR * 0.96f * breathPulse
        ),
        radius = innerCollarR * 0.96f * breathPulse,
        center = center
    )

    // 3-Pointed Faceted Pink Crystal Star (pointing ~10:30, ~1:30, and 6:00 o'clock matching reference!)
    val starScale = innerCollarR * (0.94f + smoothLevel * 0.06f) * breathPulse
    val outerAngles = listOf(-150.0, -30.0, 90.0)
    val starPath = Path()
    outerAngles.forEachIndexed { idx, deg ->
        val tipRad = deg * (PI / 180.0)
        val valleyRad = (deg + 60.0) * (PI / 180.0)
        val tipX = center.x + (cos(tipRad) * starScale).toFloat()
        val tipY = center.y + (sin(tipRad) * starScale).toFloat()
        val valX = center.x + (cos(valleyRad) * starScale * 0.34f).toFloat()
        val valY = center.y + (sin(valleyRad) * starScale * 0.34f).toFloat()
        if (idx == 0) starPath.moveTo(tipX, tipY) else starPath.lineTo(tipX, tipY)
        starPath.lineTo(valX, valY)
    }
    starPath.close()

    drawPath(
        path = starPath,
        brush = Brush.radialGradient(
            colors = listOf(Color.White, Color(0xFFFFC8EA), Color(0xFFFF4DA6), Color(0xFFFF007F).copy(alpha = 0.72f)),
            center = center,
            radius = starScale
        )
    )
    drawPath(
        path = starPath,
        color = Color(0xFFFFF0FA),
        style = Stroke(width = 1.6.dp.toPx())
    )

    // Crystal facet ribs from center to each of the 3 star tips
    outerAngles.forEach { deg ->
        val rad = deg * (PI / 180.0)
        drawLine(
            color = Color.White.copy(alpha = 0.9f),
            start = center,
            end = Offset(center.x + (cos(rad) * starScale * 0.92f).toFloat(), center.y + (sin(rad) * starScale * 0.92f).toFloat()),
            strokeWidth = 1.3.dp.toPx(),
            cap = StrokeCap.Round
        )
    }

    drawCircle(
        color = Color.White,
        radius = innerCollarR * 0.25f * breathPulse,
        center = center
    )
}

/**
 * Model 5: Nova Violet — Swirling Animated Cosmic Galaxy-Nebula Core with Spiral Arms & Starlight.
 */
private fun DrawScope.drawNovaGalaxyCore(
    center: Offset,
    innerCollarR: Float,
    breathPulse: Float,
    smoothLevel: Float,
    innerRotation: Float,
    palette: JarvisThemePalette
) {
    // Deep cosmic nebula backing
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White,
                Color(0xFFE9C9FF),
                palette.primary.copy(alpha = 0.88f),
                Color(0xFF1A0947),
                palette.bgDeep
            ),
            center = center,
            radius = innerCollarR
        ),
        radius = innerCollarR * 0.96f,
        center = center
    )

    // Swirling dual-tone logarithmic spiral galaxy arms
    rotate(degrees = -innerRotation * 1.15f, pivot = center) {
        for (arm in 0 until 3) {
            val baseAngle = arm * 120.0
            val spiralPath = Path()
            val steps = 28
            for (s in 0..steps) {
                val t = s / steps.toFloat()
                val r = innerCollarR * (0.10f + 0.78f * t)
                val theta = (baseAngle + t * 210.0) * (PI / 180.0)
                val px = center.x + (cos(theta) * r).toFloat()
                val py = center.y + (sin(theta) * r).toFloat()
                if (s == 0) spiralPath.moveTo(px, py) else spiralPath.lineTo(px, py)
            }
            val armColor = if (arm % 2 == 0) palette.accentBright else Color(0xFFE3A8FF)
            drawPath(
                path = spiralPath,
                color = armColor.copy(alpha = 0.48f + smoothLevel * 0.35f),
                style = Stroke(width = 3.2.dp.toPx(), cap = StrokeCap.Round)
            )
            drawPath(
                path = spiralPath,
                color = Color.White.copy(alpha = 0.65f),
                style = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round)
            )
        }

        // Twinkling micro-stars inside the galaxy core
        for (s in 0 until 18) {
            val deg = s * 73.0
            val r = innerCollarR * (0.24f + ((s * 19) % 62) / 100f)
            val rad = deg * (PI / 180.0)
            drawCircle(
                color = if (s % 3 == 0) palette.accentBright else Color.White,
                radius = if (s % 4 == 0) 1.6.dp.toPx() else 0.9.dp.toPx(),
                center = Offset(center.x + (cos(rad) * r).toFloat(), center.y + (sin(rad) * r).toFloat())
            )
        }
    }

    // Glowing cyan-violet starlight core
    val coreR = innerCollarR * 0.32f * breathPulse * (1f + smoothLevel * 0.1f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color.White, palette.accentBright.copy(alpha = 0.85f), Color.Transparent),
            center = center,
            radius = coreR * 1.45f
        ),
        radius = coreR * 1.45f,
        center = center
    )
    drawCircle(color = Color.White, radius = coreR * 0.65f, center = center)
}

/**
 * Model 6: Aurora Pearl — 3-Prong Frosted Silver Crystalline Collar + Faceted Diamond Core.
 */
private fun DrawScope.drawAuroraDiamondCore(
    center: Offset,
    innerCollarR: Float,
    breathPulse: Float,
    smoothLevel: Float,
    innerRotation: Float,
    palette: JarvisThemePalette
) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White,
                Color(0xFFE6FAFF),
                palette.primary.copy(alpha = 0.82f),
                palette.bgCenter.copy(alpha = 0.55f),
                Color.Transparent
            ),
            center = center,
            radius = innerCollarR * breathPulse
        ),
        radius = innerCollarR * breathPulse,
        center = center
    )

    // 3 Frosted Silver Crystalline Prongs gripping the diamond core
    listOf(-90.0, 30.0, 150.0).forEach { deg ->
        val rad = deg * (PI / 180.0)
        val aL = (deg - 16.0) * (PI / 180.0)
        val aR = (deg + 16.0) * (PI / 180.0)
        val prong = Path().apply {
            moveTo(center.x + (cos(aL) * innerCollarR * 0.95f).toFloat(), center.y + (sin(aL) * innerCollarR * 0.95f).toFloat())
            lineTo(center.x + (cos(aR) * innerCollarR * 0.95f).toFloat(), center.y + (sin(aR) * innerCollarR * 0.95f).toFloat())
            lineTo(center.x + (cos(rad) * innerCollarR * 0.42f).toFloat(), center.y + (sin(rad) * innerCollarR * 0.42f).toFloat())
            close()
        }
        drawPath(
            path = prong,
            brush = Brush.linearGradient(
                colors = listOf(Color.White, palette.chassisMid, palette.chassisDark),
                start = Offset(center.x + (cos(rad) * innerCollarR).toFloat(), center.y + (sin(rad) * innerCollarR).toFloat()),
                end = center
            )
        )
        drawPath(path = prong, color = palette.primaryBright.copy(alpha = 0.85f), style = Stroke(width = 1.dp.toPx()))
    }

    // Faceted 6-point rotating diamond crystal
    rotate(degrees = innerRotation * 0.35f, pivot = center) {
        val hexR = innerCollarR * 0.54f * breathPulse * (1f + smoothLevel * 0.06f)
        val hexPath = Path()
        for (i in 0 until 6) {
            val rad = (i * 60.0 - 90.0) * (PI / 180.0)
            val px = center.x + (cos(rad) * hexR).toFloat()
            val py = center.y + (sin(rad) * hexR).toFloat()
            if (i == 0) hexPath.moveTo(px, py) else hexPath.lineTo(px, py)
        }
        hexPath.close()
        drawPath(
            path = hexPath,
            brush = Brush.radialGradient(
                colors = listOf(Color.White, Color(0xFFD6FAFF), palette.primary.copy(alpha = 0.72f)),
                center = center,
                radius = hexR
            )
        )
        drawPath(path = hexPath, color = Color.White, style = Stroke(width = 1.6.dp.toPx()))
    }

    drawCircle(color = Color.White, radius = innerCollarR * 0.28f * breathPulse, center = center)
}

/**
 * Model 7: Aero Glow — Iridescent Sapphire & Rose-Pink Energy Core with Specular Rings.
 */
private fun DrawScope.drawAeroIridescentCore(
    center: Offset,
    innerCollarR: Float,
    breathPulse: Float,
    smoothLevel: Float,
    innerRotation: Float,
    palette: JarvisThemePalette
) {
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(
                Color.White,
                Color(0xFFFFDDF6),
                Color(0xFF38A5FF).copy(alpha = 0.85f),
                Color(0xFFFF4EC8).copy(alpha = 0.45f),
                Color.Transparent
            ),
            center = center,
            radius = innerCollarR * breathPulse
        ),
        radius = innerCollarR * breathPulse,
        center = center
    )

    rotate(degrees = innerRotation, pivot = center) {
        val r = innerCollarR * 0.72f
        val box = Offset(center.x - r, center.y - r)
        val sz = Size(r * 2f, r * 2f)
        for (k in 0 until 6) {
            drawArc(
                color = if (k % 2 == 0) Color(0xFF72D6FF) else Color(0xFFFF9CE8),
                startAngle = k * 60f + 8f,
                sweepAngle = 44f,
                useCenter = false,
                topLeft = box,
                size = sz,
                style = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            )
        }
    }

    val coreR = innerCollarR * 0.46f * breathPulse * (1f + smoothLevel * 0.08f)
    drawCircle(
        brush = Brush.radialGradient(
            colors = listOf(Color.White, Color(0xFFEAF7FF), palette.accentBright.copy(alpha = 0.72f), Color.Transparent),
            center = center,
            radius = coreR * 1.4f
        ),
        radius = coreR * 1.4f,
        center = center
    )
    drawCircle(color = Color.White, radius = coreR * 0.62f, center = center)
}

private fun DrawScope.drawAeroSilverTurbineFlange(
    cx: Float,
    cy: Float,
    chassisOuterR: Float,
    rotationDeg: Float
) {
    val bladeCount = 12
    val outerBladeR = chassisOuterR + 10.5.dp.toPx()
    val innerBladeR = chassisOuterR + 2.dp.toPx()
    rotate(degrees = rotationDeg, pivot = Offset(cx, cy)) {
        for (i in 0 until bladeCount) {
            val baseDeg = i * (360f / bladeCount)
            val a1 = (baseDeg - 9.5) * (PI / 180.0)
            val a2 = (baseDeg + 6.5) * (PI / 180.0)
            val a3 = (baseDeg + 13.0) * (PI / 180.0)
            val a4 = (baseDeg - 5.0) * (PI / 180.0)
            val bladePath = Path().apply {
                moveTo(cx + (cos(a1) * innerBladeR).toFloat(), cy + (sin(a1) * innerBladeR).toFloat())
                lineTo(cx + (cos(a4) * outerBladeR).toFloat(), cy + (sin(a4) * outerBladeR).toFloat())
                lineTo(cx + (cos(a3) * outerBladeR).toFloat(), cy + (sin(a3) * outerBladeR).toFloat())
                lineTo(cx + (cos(a2) * innerBladeR).toFloat(), cy + (sin(a2) * innerBladeR).toFloat())
                close()
            }
            drawPath(
                path = bladePath,
                brush = Brush.linearGradient(
                    colors = listOf(Color(0xFF4C5978), Color(0xFFD6E2F5), Color.White, Color(0xFF6B7B9C)),
                    start = Offset(cx + (cos(a1) * innerBladeR).toFloat(), cy + (sin(a1) * innerBladeR).toFloat()),
                    end = Offset(cx + (cos(a3) * outerBladeR).toFloat(), cy + (sin(a3) * outerBladeR).toFloat())
                )
            )
            drawPath(
                path = bladePath,
                color = Color(0xFF0A102E),
                style = Stroke(width = 0.9.dp.toPx())
            )
        }
    }
}

private fun DrawScope.drawAeroHorizontalWaveFilaments(
    cx: Float,
    cy: Float,
    maxR: Float,
    wavePhase: Float,
    smoothLevel: Float,
    palette: JarvisThemePalette
) {
    val amp = maxR * (0.045f + smoothLevel * 0.035f)
    for (strand in 0 until 3) {
        val leftPath = Path()
        val rightPath = Path()
        val steps = 20
        val yOffset = (strand - 1) * 7.dp.toPx()
        for (s in 0..steps) {
            val t = s / steps.toFloat()
            val xOff = maxR * (0.68f + t * 0.42f)
            val yWave = sin(t * 5.2 + wavePhase + strand * 1.1).toFloat() * amp * (1f - t * 0.35f)
            val lx = cx - xOff
            val rx = cx + xOff
            val y = cy + yOffset + yWave
            if (s == 0) {
                leftPath.moveTo(lx, y)
                rightPath.moveTo(rx, y)
            } else {
                leftPath.lineTo(lx, y)
                rightPath.lineTo(rx, y)
            }
        }
        val color = if (strand == 1) palette.primaryBright else palette.accentBright
        drawPath(leftPath, color = color.copy(alpha = 0.45f), style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round))
        drawPath(rightPath, color = color.copy(alpha = 0.45f), style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round))
    }
}

private fun DrawScope.drawAeroOrbitingBubbles(
    cx: Float,
    cy: Float,
    maxR: Float,
    slowRotation: Float,
    wavePhase: Float,
    palette: JarvisThemePalette
) {
    val bubbleCount = 34
    for (i in 0 until bubbleCount) {
        val seedA = (i * 137.508f) % 360f
        val drift = slowRotation * if (i % 2 == 0) 0.38f else -0.26f
        val rad = (seedA + drift) * (PI / 180.0)
        val wobble = sin(wavePhase + i * 0.9f).toFloat() * 0.025f
        val band = 0.80f + ((i * 23) % 100) / 100f * 0.21f + wobble
        val bx = cx + (cos(rad) * maxR * band).toFloat()
        val by = cy + (sin(rad) * maxR * band).toFloat()
        val br = when {
            i % 7 == 0 -> 5.4.dp.toPx()
            i % 3 == 0 -> 3.6.dp.toPx()
            else -> 2.1.dp.toPx()
        }
        val tint = if (i % 2 == 0) Color(0xFF70CCFF) else Color(0xFFFFA8E6)
        drawCircle(
            brush = Brush.radialGradient(
                colors = listOf(
                    Color.White.copy(alpha = 0.14f),
                    tint.copy(alpha = 0.26f),
                    tint.copy(alpha = 0.62f)
                ),
                center = Offset(bx, by),
                radius = br
            ),
            radius = br,
            center = Offset(bx, by)
        )
        drawCircle(
            color = Color.White.copy(alpha = 0.72f),
            radius = br,
            center = Offset(bx, by),
            style = Stroke(width = 0.75.dp.toPx())
        )
        // Glossy specular highlight dot on upper-left of each bubble
        drawCircle(
            color = Color.White.copy(alpha = 0.92f),
            radius = br * 0.27f,
            center = Offset(bx - br * 0.32f, by - br * 0.32f)
        )
    }
}

private fun DrawScope.drawAuroraCrystalShards(
    cx: Float,
    cy: Float,
    maxR: Float,
    slowRotation: Float,
    wavePhase: Float,
    palette: JarvisThemePalette
) {
    val shardCount = 16
    for (i in 0 until shardCount) {
        val deg = (i * (360f / shardCount) + slowRotation * if (i % 2 == 0) 0.28f else -0.22f)
        val rad = deg * (PI / 180.0)
        val dist = maxR * (0.87f + (i % 3) * 0.045f)
        val sx = cx + (cos(rad) * dist).toFloat()
        val sy = cy + (sin(rad) * dist).toFloat()
        val shardLen = (if (i % 3 == 0) 7.5.dp else 4.8.dp).toPx()
        val shardW = shardLen * 0.42f
        val shimmer = (0.45f + 0.50f * abs(sin(wavePhase + i * 0.7f))).coerceIn(0.35f, 0.95f)
        val shard = Path().apply {
            moveTo(sx, sy - shardLen)
            lineTo(sx + shardW, sy)
            lineTo(sx, sy + shardLen)
            lineTo(sx - shardW, sy)
            close()
        }
        drawPath(
            path = shard,
            color = palette.primary.copy(alpha = shimmer * 0.48f)
        )
        drawPath(
            path = shard,
            color = Color.White.copy(alpha = shimmer),
            style = Stroke(width = 0.9.dp.toPx())
        )
    }
}

private fun DrawScope.drawStealthMatrixRings(
    cx: Float,
    cy: Float,
    maxR: Float,
    matrixFall: Float,
    palette: JarvisThemePalette,
    paint: Paint
) {
    val primaryArgb = palette.primary.toArgb()
    val brightArgb = palette.primaryBright.toArgb()
    paint.textSize = 8.5.dp.toPx()

    drawIntoCanvas { canvas ->
        val native = canvas.nativeCanvas
        val cols = 12
        for (c in 0 until cols) {
            val xNorm = (c + 0.5f) / cols.toFloat()
            val x = cx - maxR + xNorm * (maxR * 2f)
            val dx = abs(x - cx)
            // Keep center clear for the reactor core; render binary streams cleanly along outer ring flanks
            if (dx < maxR * 0.54f) continue
            val colSpeed = 1f + (c % 3) * 0.35f
            val baseOffset = ((matrixFall * colSpeed + c * 0.19f) % 1f)
            for (row in 0 until 7) {
                val yNorm = (baseOffset + row * 0.14f) % 1f
                val y = cy - maxR * 0.95f + yNorm * (maxR * 1.9f)
                val distFromCenter = kotlin.math.hypot((x - cx).toDouble(), (y - cy).toDouble()).toFloat()
                if (distFromCenter < maxR * 0.68f || distFromCenter > maxR * 1.02f) continue
                val bit = if ((c + row + (matrixFall * 10).toInt()) % 2 == 0) "1" else "0"
                val fade = (1f - abs(yNorm - 0.5f) * 1.85f).coerceIn(0.15f, 0.9f)
                paint.color = if (row == 0) brightArgb else primaryArgb
                paint.alpha = (fade * 155f).toInt().coerceIn(18, 175)
                native.drawText(bit, x, y, paint)
            }
        }
    }
}

private fun buildRoundedTrianglePath(center: Offset, radius: Float, startDeg: Double): Path {
    val path = Path()
    for (i in 0 until 3) {
        val rad = (startDeg + i * 120.0) * (PI / 180.0)
        val px = center.x + (cos(rad) * radius).toFloat()
        val py = center.y + (sin(rad) * radius).toFloat()
        if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
    }
    path.close()
    return path
}
