package com.example.ui.components

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.core.stardust.StardustHologramState
import com.example.core.stardust.StardustPoint
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.min
import kotlin.math.sin
import kotlin.random.Random

private data class AmbientScatterAnchor(
    val baseAngle: Float,
    val baseRadius: Float,
    val zBias: Float,
    val sizeDp: Float,
    val isGold: Boolean,
    val twinklePhase: Float,
    val twinkleSpeed: Float
)

/**
 * 60fps 3D Stardust Particle Hologram rendered DIRECTLY on top of the Iron Man Arc Reactor +
 * Holographic Face center stage (never inside Holo-Canvas).
 *
 * - Idle: gently twinkling golden & cyan stardust ring orbiting the Arc Reactor & Face.
 * - Materializing: swirling 3D magnetic starlight vortex.
 * - Active: ~2,200 twinkling stars fly along curved 3D arcs to form the requested Earth, animal,
 *   bird, fish, object, or portrait — with 3D perspective depth, drag-to-rotate 360°, voice-reactive
 *   shimmer pulse, and a delicate holographic laser scanline.
 */
@Composable
fun StardustHologramOverlay(
    state: StardustHologramState,
    isJarvisSpeaking: Boolean,
    speakingEnergy: Float,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier
) {
    // Smooth 0f (ambient starfield) <-> 1f (assembled 3D hologram) morph progress
    val hasShape = state.isActive && state.points.isNotEmpty()
    val morphProgress by animateFloatAsState(
        targetValue = if (hasShape) 1f else 0f,
        animationSpec = tween(
            durationMillis = if (hasShape) 1_150 else 850,
            easing = FastOutSlowInEasing
        ),
        label = "stardust_morph"
    )

    // Keep last non-empty points while scattering back outward so exit animation stays gorgeous!
    val cachedPoints = remember(state.generationToken, state.points.size) {
        state.points
    }
    val activeRenderPoints = if (state.points.isNotEmpty()) state.points else cachedPoints

    var dragYaw by remember(state.generationToken) { mutableFloatStateOf(0f) }
    var dragPitch by remember(state.generationToken) { mutableFloatStateOf(0f) }

    val transition = rememberInfiniteTransition(label = "stardust_loop")
    val phaseTime by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 8_500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "stardust_time"
    )
    val spinAngle by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 16_000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "stardust_spin"
    )
    val scanlineY by transition.animateFloat(
        initialValue = -0.95f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2_800, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "stardust_scanline"
    )

    // Pre-computed scatter coordinates around the Iron Man Arc Reactor & Face
    val ambientAnchors = remember {
        val rng = Random(2026_19L)
        List(78) { idx ->
            AmbientScatterAnchor(
                baseAngle = rng.nextFloat() * 2f * PI.toFloat(),
                baseRadius = 0.56f + rng.nextFloat() * 0.58f,
                zBias = (rng.nextFloat() - 0.5f) * 0.55f,
                sizeDp = 1.0f + rng.nextFloat() * 1.9f,
                isGold = idx % 2 == 0,
                twinklePhase = rng.nextFloat() * 2f * PI.toFloat(),
                twinkleSpeed = 1.8f + rng.nextFloat() * 2.8f
            )
        }
    }

    // Scatter start position mapped deterministically per point index so vortex morph flows smoothly
    val scatterSeeds = remember(activeRenderPoints.size, state.generationToken) {
        val rng = Random(state.generationToken xor 0x33F91L)
        FloatArray(activeRenderPoints.size * 3) { i ->
            when (i % 3) {
                0 -> rng.nextFloat() * 2f * PI.toFloat() // angle
                1 -> 0.80f + rng.nextFloat() * 0.58f     // outer scatter radius
                else -> (rng.nextFloat() - 0.5f) * 0.9f  // z scatter
            }
        }
    }

    val gestureModifier = if (state.isActive) {
        Modifier.pointerInput(state.generationToken) {
            detectDragGestures { change, dragAmount ->
                change.consume()
                dragYaw += dragAmount.x * 0.011f
                dragPitch = (dragPitch + dragAmount.y * 0.009f).coerceIn(-1.05f, 1.05f)
            }
        }
    } else {
        Modifier
    }

    Box(modifier = modifier.then(gestureModifier)) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val cx = size.width * 0.5f
            val cy = size.height * 0.48f
            val stageRadius = min(size.width, size.height) * 0.47f
            val densityScale = density

            val voiceBoost = if (isJarvisSpeaking) speakingEnergy.coerceIn(0f, 1f) * 0.14f else 0f

            // 1. Subtle ambient twinkling stardust around the Arc Reactor & Face when idle
            val ambientAlphaFactor = (1f - morphProgress * 0.72f).coerceIn(0.22f, 1f)
            for (star in ambientAnchors) {
                val tw = 0.40f + 0.60f * (0.5f + 0.5f * sin(phaseTime * star.twinkleSpeed + star.twinklePhase))
                val angle = star.baseAngle + phaseTime * (if (star.isGold) 0.08f else -0.06f)
                val sx = cx + cos(angle) * stageRadius * star.baseRadius * 1.12f
                val sy = cy + sin(angle) * stageRadius * star.baseRadius * 0.98f
                val baseColor = if (star.isGold) Color(0xFFFFE082) else Color(0xFF7CF4FF)
                val radPx = star.sizeDp * densityScale * (0.85f + tw * 0.38f)

                drawCircle(
                    color = baseColor.copy(alpha = (0.14f * tw * ambientAlphaFactor)),
                    radius = radPx * 2.5f,
                    center = Offset(sx, sy)
                )
                drawCircle(
                    color = baseColor.copy(alpha = (0.68f * tw * ambientAlphaFactor)),
                    radius = radPx,
                    center = Offset(sx, sy)
                )
            }

            // 2. Swirling magnetic vortex while generating/loading the next stardust hologram
            if (state.isMaterializing && activeRenderPoints.isEmpty()) {
                val vortexCount = 260
                for (i in 0 until vortexCount) {
                    val u = i.toFloat() / vortexCount
                    val spiralAngle = u * 18f + spinAngle * 3.5f
                    val dist = (0.18f + u * 0.90f) * stageRadius * (0.94f + 0.08f * sin(phaseTime * 4f + u * 8f))
                    val px = cx + cos(spiralAngle) * dist
                    val py = cy + sin(spiralAngle) * dist * 0.90f
                    val tw = 0.45f + 0.55f * sin(phaseTime * 4f + i * 0.37f)
                    val col = if (i % 3 == 0) Color(0xFFFFE082) else Color(0xFF4FF3FF)
                    val rPx = (1.1f + tw * 1.4f) * densityScale
                    drawCircle(color = col.copy(alpha = 0.22f * tw), radius = rPx * 2.4f, center = Offset(px, py))
                    drawCircle(color = Color.White.copy(alpha = 0.85f * tw), radius = rPx * 0.65f, center = Offset(px, py))
                }
                return@Canvas
            }

            // 3. Full 3D Stardust Point-Cloud Morphing Projection
            if (activeRenderPoints.isEmpty() || morphProgress <= 0.01f) return@Canvas

            val easedMorph = morphProgress
            val swirlAmount = (1f - easedMorph) * 2.35f
            val yaw = if (state.autoSpin) {
                spinAngle + dragYaw
            } else {
                sin(phaseTime * 0.65f) * 0.28f + dragYaw
            }
            val pitch = dragPitch + sin(phaseTime * 0.45f) * 0.05f
            val cosY = cos(yaw); val sinY = sin(yaw)
            val cosP = cos(pitch); val sinP = sin(pitch)
            val fov = 2.75f
            val breathScale = 1f + voiceBoost * 0.55f + sin(phaseTime * 1.3f) * 0.018f
            val scanBand = 0.14f

            // Subtle central holographic glow behind the assembled stardust figure
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        Color(0xFF1AE6FF).copy(alpha = 0.11f * easedMorph),
                        Color(0xFFFFD166).copy(alpha = 0.04f * easedMorph),
                        Color.Transparent
                    ),
                    center = Offset(cx, cy),
                    radius = stageRadius * 1.05f
                ),
                radius = stageRadius * 1.05f,
                center = Offset(cx, cy)
            )

            // Horizontal delicate laser scanline across the forming starfield
            if (easedMorph > 0.35f) {
                val scanPxY = cy + scanlineY * stageRadius * 0.86f
                drawLine(
                    brush = Brush.horizontalGradient(
                        colors = listOf(
                            Color.Transparent,
                            Color(0xFF5CF6FF).copy(alpha = 0.22f * easedMorph),
                            Color(0xFFFFE082).copy(alpha = 0.30f * easedMorph),
                            Color(0xFF5CF6FF).copy(alpha = 0.22f * easedMorph),
                            Color.Transparent
                        )
                    ),
                    start = Offset(cx - stageRadius * 0.92f, scanPxY),
                    end = Offset(cx + stageRadius * 0.92f, scanPxY),
                    strokeWidth = 1.6f * densityScale
                )
            }

            val ptCount = activeRenderPoints.size
            for (i in 0 until ptCount) {
                val pt: StardustPoint = activeRenderPoints[i]
                val sIdx = i * 3
                val sAng = scatterSeeds.getOrElse(sIdx) { 0f } + swirlAmount
                val sRad = scatterSeeds.getOrElse(sIdx + 1) { 1f }
                val sZ = scatterSeeds.getOrElse(sIdx + 2) { 0f }

                // Outer scattered star coordinates around the Iron Man logo & face
                val startX = cos(sAng) * sRad
                val startY = sin(sAng) * sRad * 0.92f

                // Interpolate smoothly along magnetic swirl path to target (x, y, z)
                val ix = startX + (pt.x - startX) * easedMorph
                val iy = startY + (pt.y - startY) * easedMorph
                val iz = sZ + (pt.z - sZ) * easedMorph

                // Rotate in 3D space (yaw around Y, pitch around X)
                val rx = ix * cosY + iz * sinY
                val rz1 = -ix * sinY + iz * cosY
                val ry = iy * cosP - rz1 * sinP
                val rz = iy * sinP + rz1 * cosP

                val persp = (fov / (fov - rz)).coerceIn(0.55f, 1.85f)
                val screenX = cx + rx * stageRadius * persp * breathScale
                val screenY = cy + ry * stageRadius * persp * breathScale

                val depthFade = ((rz + 1.15f) / 2.2f).coerceIn(0.26f, 1f)
                val twinkle = 0.56f + 0.44f * sin(phaseTime * pt.twinkleSpeed + pt.twinklePhase)
                val scanProximity = (1f - (kotlin.math.abs(ry - scanlineY) / scanBand)).coerceIn(0f, 1f)

                val baseColor = Color(pt.colorArgb)
                val radiusPx = (pt.radiusScale * densityScale * persp * (0.86f + twinkle * 0.30f + scanProximity * 0.42f + voiceBoost * 1.4f))
                    .coerceIn(0.8f, 4.6f * densityScale)

                val alphaMain = (depthFade * (0.58f + twinkle * 0.36f + scanProximity * 0.25f) * (0.35f + easedMorph * 0.65f))
                    .coerceIn(0.08f, 0.98f)

                // Soft glowing outer star halo for bright edge / front points
                if (pt.edgeWeight > 0.45f || scanProximity > 0.35f || i % 3 == 0) {
                    drawCircle(
                        color = baseColor.copy(alpha = alphaMain * 0.22f),
                        radius = radiusPx * 2.35f,
                        center = Offset(screenX, screenY)
                    )
                }

                // Crisp luminous star body
                drawCircle(
                    color = baseColor.copy(alpha = alphaMain),
                    radius = radiusPx,
                    center = Offset(screenX, screenY)
                )

                // Incandescent white starlight core for close/edge twinkling stars
                if (depthFade > 0.55f && (pt.edgeWeight > 0.52f || twinkle > 0.80f)) {
                    drawCircle(
                        color = Color.White.copy(alpha = (alphaMain * 0.82f).coerceIn(0f, 0.95f)),
                        radius = radiusPx * 0.42f,
                        center = Offset(screenX, screenY)
                    )
                }
            }
        }

        // Minimal sleek translucent HUD chip at top edge of the stage (title + 48dp dismiss control)
        AnimatedVisibility(
            visible = state.isActive && (state.title.isNotBlank() || state.isMaterializing),
            enter = fadeIn(tween(260)),
            exit = fadeOut(tween(220)),
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 6.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier
                    .clip(RoundedCornerShape(24.dp))
                    .background(Color(0xA603121E))
                    .border(
                        width = 1.dp,
                        color = Color(0x884FF3FF),
                        shape = RoundedCornerShape(24.dp)
                    )
                    .padding(start = 12.dp, end = 2.dp, top = 0.dp, bottom = 0.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.AutoAwesome,
                    contentDescription = null,
                    tint = Color(0xFFFFE082),
                    modifier = Modifier.size(14.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (state.isMaterializing && state.points.isEmpty()) {
                        "তারা সাজানো হচ্ছে..."
                    } else {
                        state.title.ifBlank { "হলোগ্রাম" }
                    },
                    color = Color(0xFFE6FCFF),
                    fontSize = 11.5.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Spacer(Modifier.width(4.dp))
                IconButton(
                    onClick = onDismiss,
                    modifier = Modifier.testTag("dismiss_stardust_hologram_button")
                ) {
                    Icon(
                        imageVector = Icons.Default.Close,
                        contentDescription = "হলোগ্রাম বন্ধ করুন",
                        tint = Color(0xFF8BEFFF),
                        modifier = Modifier.size(18.dp)
                    )
                }
            }
        }
    }
}
