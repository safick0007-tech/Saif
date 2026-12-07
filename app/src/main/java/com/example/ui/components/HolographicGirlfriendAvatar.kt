package com.example.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import com.example.R
import com.example.core.mood.DetectedMood
import com.example.core.voice.VisemeShape
import com.example.viewmodel.ReactorState
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/**
 * Process-scoped cache that converts the Iron Man Girl portrait into a clean, borderless
 * floating 3D holographic bust bitmap:
 * - Flood-fills only the outer low-saturation studio background from the image edges so her face,
 *   warm skin tones, amber eyes, flowing dark hair, crimson-gold armor, and glowing cyan chest
 *   Arc Reactor remain 100% crisp and untouched.
 * - Feathers silhouette boundaries with a delicate cyan-gold holographic Fresnel rim glow and
 *   smoothly fades the bottom waist edge into the HUD emitter ring.
 */
private object HoloGirlfriendBitmapCache {
    @Volatile
    private var cachedBitmap: ImageBitmap? = null

    fun getCached(): ImageBitmap? = cachedBitmap

    suspend fun loadAsync(context: Context): ImageBitmap? {
        cachedBitmap?.let { return it }
        val appCtx = context.applicationContext ?: context
        return withContext(Dispatchers.Default) {
            getOrLoad(appCtx)
        }
    }

    fun getOrLoad(context: Context): ImageBitmap? {
        cachedBitmap?.let { return it }
        return synchronized(this) {
            cachedBitmap?.let { return it }
            val loaded = decodeAndHologramKey(context)
            cachedBitmap = loaded
            loaded
        }
    }

    private fun decodeAndHologramKey(context: Context): ImageBitmap? {
        return try {
            val targetW = 520
            val boundsOpts = BitmapFactory.Options().apply {
                inJustDecodeBounds = true
            }
            BitmapFactory.decodeResource(
                context.resources,
                R.drawable.img_holo_girlfriend_iron_girl,
                boundsOpts
            )
            var sampleSize = 1
            while ((boundsOpts.outWidth / (sampleSize * 2)) >= targetW) {
                sampleSize *= 2
            }

            val opts = BitmapFactory.Options().apply {
                inPreferredConfig = Bitmap.Config.ARGB_8888
                inSampleSize = sampleSize
            }
            val raw = BitmapFactory.decodeResource(
                context.resources,
                R.drawable.img_holo_girlfriend_iron_girl,
                opts
            ) ?: return null

            // Scale cleanly to portrait 520x840 for razor-sharp rendering with low RAM footprint
            val targetH = ((raw.height.toFloat() / raw.width.toFloat()) * targetW)
                .roundToInt()
                .coerceIn(640, 900)
            val scaled = if (raw.width > targetW || raw.height > targetH) {
                Bitmap.createScaledBitmap(raw, targetW, targetH, true).also {
                    if (it !== raw) raw.recycle()
                }
            } else {
                raw
            }

            val w = scaled.width
            val h = scaled.height
            val pixels = IntArray(w * h)
            scaled.getPixels(pixels, 0, w, 0, 0, w, h)

            // 1. BFS edge flood-fill to mark outer studio-backdrop pixels (light grey/beige/warm cream)
            val isBg = BooleanArray(w * h)
            val queue = IntArray(w * h)
            var head = 0
            var tail = 0

            fun isOuterBackdropColor(argb: Int): Boolean {
                val r = (argb shr 16) and 0xFF
                val g = (argb shr 8) and 0xFF
                val b = argb and 0xFF
                val maxC = max(r, max(g, b))
                val minC = min(r, min(g, b))
                val luma = (r * 299 + g * 587 + b * 114) / 1000
                val chroma = maxC - minC
                // Light/medium-light neutral-warm studio backdrop (avoids crimson armor & dark hair)
                return (luma >= 122 && chroma <= 68) || (luma >= 168 && chroma <= 86)
            }

            fun enqueueIfBg(x: Int, y: Int) {
                val idx = y * w + x
                if (!isBg[idx] && isOuterBackdropColor(pixels[idx])) {
                    isBg[idx] = true
                    queue[tail++] = idx
                }
            }

            for (x in 0 until w) {
                enqueueIfBg(x, 0)
                enqueueIfBg(x, 1)
                enqueueIfBg(x, 2)
            }
            for (y in 0 until (h * 0.80f).roundToInt().coerceAtMost(h)) {
                enqueueIfBg(0, y)
                enqueueIfBg(1, y)
                enqueueIfBg(w - 1, y)
                enqueueIfBg(w - 2, y)
            }

            while (head < tail) {
                val idx = queue[head++]
                val x = idx % w
                val y = idx / w
                if (x > 0) enqueueIfBg(x - 1, y)
                if (x + 1 < w) enqueueIfBg(x + 1, y)
                if (y > 0) enqueueIfBg(x, y - 1)
                if (y + 1 < h) enqueueIfBg(x, y + 1)
            }

            // 1b. Cleanly remove trapped bright studio-backdrop pockets inside outer hair loops
            //     (strictly outside her face, eyes, lips, neck & chest Arc Reactor!)
            for (y in 0 until (h * 0.56f).roundToInt().coerceAtMost(h)) {
                val yNorm = y.toFloat() / h.toFloat()
                val row = y * w
                for (x in 0 until w) {
                    val idx = row + x
                    if (isBg[idx]) continue
                    val xNorm = x.toFloat() / w.toFloat()
                    // Keep face & neck safe zone strictly protected
                    val inFaceOrChestSafeZone = (xNorm in 0.27f..0.70f && yNorm in 0.11f..0.56f)
                    if (inFaceOrChestSafeZone) continue

                    val c = pixels[idx]
                    val r = (c shr 16) and 0xFF
                    val g = (c shr 8) and 0xFF
                    val b = c and 0xFF
                    val maxC = max(r, max(g, b))
                    val minC = min(r, min(g, b))
                    val luma = (r * 299 + g * 587 + b * 114) / 1000
                    val chroma = maxC - minC
                    if (luma >= 158 && chroma <= 52) {
                        isBg[idx] = true
                    }
                }
            }

            // 2. Compute smooth 8-pixel distance field from transparent background for silky feathering
            val maxDist = 8
            val edgeDist = ByteArray(w * h) { (maxDist + 1).toByte() }
            for (i in 0 until w * h) {
                if (isBg[i]) edgeDist[i] = 0
            }
            for (step in 1..maxDist) {
                val prev = (step - 1).toByte()
                val cur = step.toByte()
                for (y in 1 until h - 1) {
                    val row = y * w
                    for (x in 1 until w - 1) {
                        val idx = row + x
                        if (edgeDist[idx] > cur) {
                            if (edgeDist[idx - 1] == prev || edgeDist[idx + 1] == prev ||
                                edgeDist[idx - w] == prev || edgeDist[idx + w] == prev
                            ) {
                                edgeDist[idx] = cur
                            }
                        }
                    }
                }
            }

            fun smoothstep(t: Float): Float {
                val x = t.coerceIn(0f, 1f)
                return x * x * (3f - 2f * x)
            }

            // 3. Apply clean alpha keying, fringe decontamination, and seamless organic edge fade
            for (y in 0 until h) {
                val yNorm = y.toFloat() / h.toFloat()
                // Silky bottom melt into dark HUD (zero flat cut line above Live Soul button)
                val bottomFade = when {
                    yNorm >= 0.96f -> 0f
                    yNorm > 0.74f -> smoothstep((0.96f - yNorm) / 0.22f)
                    else -> 1f
                }
                // Soft top crown blend under Arc Reactor
                val topFade = if (yNorm < 0.055f) smoothstep(yNorm / 0.055f) else 1f
                val row = y * w

                for (x in 0 until w) {
                    val idx = row + x
                    if (isBg[idx] || bottomFade <= 0.001f) {
                        pixels[idx] = 0
                        continue
                    }

                    val xNorm = x.toFloat() / w.toFloat()
                    // Smooth organic left & right feathering so shoulders & hair never hit a hard box edge
                    val leftMargin = if (yNorm > 0.50f) 0.14f else 0.09f
                    val rightMargin = if (yNorm > 0.50f) 0.14f else 0.10f
                    val sideFade = when {
                        xNorm < leftMargin -> smoothstep(xNorm / leftMargin)
                        xNorm > (1f - rightMargin) -> smoothstep((1f - xNorm) / rightMargin)
                        else -> 1f
                    }

                    // Gentle elliptical corner fade so lower-left & lower-right armor corners melt smoothly
                    val cornerFade = if (yNorm > 0.58f) {
                        val dx = (xNorm - 0.5f) / 0.50f
                        val dy = (yNorm - 0.58f) / 0.40f
                        val r2 = dx * dx + dy * dy
                        if (r2 > 0.72f) smoothstep((1.16f - r2) / 0.44f) else 1f
                    } else 1f

                    val c = pixels[idx]
                    var r = (c shr 16) and 0xFF
                    var g = (c shr 8) and 0xFF
                    var b = c and 0xFF

                    val dist = edgeDist[idx].toInt()
                    val edgeAlpha = if (dist <= maxDist) {
                        // Drop outermost 1px grey halo completely, feather 2..8px smoothly
                        if (dist <= 1) 0f else smoothstep((dist - 1f) / (maxDist - 1f))
                    } else {
                        1.0f
                    }

                    // Decontaminate residual bright-grey background fringe on outer hair/shoulder pixels
                    if (dist in 2..5) {
                        val luma = (r * 299 + g * 587 + b * 114) / 1000
                        val chroma = max(r, max(g, b)) - min(r, min(g, b))
                        if (luma > 130 && chroma < 60) {
                            val darken = 0.55f + (dist - 2) * 0.11f
                            r = (r * darken).roundToInt().coerceIn(0, 255)
                            g = (g * darken).roundToInt().coerceIn(0, 255)
                            b = (b * darken).roundToInt().coerceIn(0, 255)
                        }
                    }

                    val finalAlpha = (255f * edgeAlpha * bottomFade * topFade * sideFade * cornerFade)
                        .roundToInt()
                        .coerceIn(0, 255)
                    pixels[idx] = if (finalAlpha <= 2) {
                        0
                    } else {
                        (finalAlpha shl 24) or (r shl 16) or (g shl 8) or b
                    }
                }
            }

            val out = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
            out.setPixels(pixels, 0, w, 0, 0, w, h)
            if (scaled !== out) scaled.recycle()
            out.asImageBitmap()
        } catch (_: Exception) {
            null
        }
    }
}

/**
 * Full-bust animated 3D Holographic Iron Man Girl Avatar for Girlfriend Mode:
 * - Renders the exact crimson-gold Iron Man Girl portrait as a seamless borderless floating hologram
 *   with zero rectangular shadow box or cutout edges.
 * - Real-time talking lips, mouth cavity, pearl teeth shimmer & chin animation synced to TTS / Live Soul visemes.
 * - Natural eye-blinking & warm amber-gold gaze sparkle.
 * - Flowing windswept dark-chestnut & golden holographic hair physics ("মাথার চুল গুলো উড়বে").
 * - Voice-reactive glowing cyan triangular chest Arc Reactor + floating stardust particles.
 */
@Composable
fun HolographicGirlfriendAvatar(
    reactorState: ReactorState,
    visemeLevel: Float,
    visemeShape: VisemeShape,
    detectedMood: DetectedMood = DetectedMood.STANDBY,
    reactorEffect: GirlfriendReactorEffect = GirlfriendReactorEffect.NORMAL_SPECTRUM,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val holoBitmapState by produceState(
        initialValue = HoloGirlfriendBitmapCache.getCached(),
        key1 = context
    ) {
        if (value == null) {
            value = HoloGirlfriendBitmapCache.loadAsync(context)
        }
    }
    val holoBitmap = holoBitmapState

    val transition = rememberInfiniteTransition(label = "holo_girlfriend_avatar")

    // Graceful 3D holographic head-and-torso parallax sway
    val yawDegrees by transition.animateFloat(
        initialValue = -5.4f,
        targetValue = 5.4f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 6400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "gf_yaw"
    )

    // Soft floating levitation breath
    val floatOffset by transition.animateFloat(
        initialValue = -2.8f,
        targetValue = 2.8f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3400, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "gf_float"
    )

    // Subtle chest breathing scale
    val breathScale by transition.animateFloat(
        initialValue = 0.994f,
        targetValue = 1.014f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "gf_breath"
    )

    // Multi-harmonic wind phase for continuously blowing hair strands ("মাথার চুল গুলো উড়বে")
    val windPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "gf_hair_wind"
    )

    // Secondary slower breeze wave for organic billowing hair motion
    val slowBreeze by transition.animateFloat(
        initialValue = 0f,
        targetValue = (2 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4700, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "gf_slow_breeze"
    )

    // Natural eye-blink cycle
    val blinkCycle by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 4300, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "gf_blink"
    )

    // Floating holographic stardust upward phase
    val particlePhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "gf_particles"
    )

    // Smooth continuous 10-color spectrum phase for Free / Normal chest Arc Reactor mode
    val spectrumPhase by transition.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 12000, easing = LinearEasing),
            repeatMode = RepeatMode.Restart
        ),
        label = "gf_10color_spectrum"
    )

    val isSpeaking = reactorState == ReactorState.SPEAKING
    val isListening = reactorState == ReactorState.LISTENING
    val smoothMouth by animateFloatAsState(
        targetValue = if (isSpeaking) visemeLevel.coerceIn(0.14f, 1f) else 0f,
        animationSpec = spring(stiffness = 480f, dampingRatio = 0.62f),
        label = "gf_mouth_open"
    )

    // Subtle expressive head nod when speaking
    val talkPitchDeg = if (isSpeaking) {
        sin(windPhase * 2.5f) * (1.8f + smoothMouth * 2.2f)
    } else {
        sin(slowBreeze) * 0.9f
    }

    // Smooth eyelid closure factor (0 = open, 1 = fully closed blink)
    val blinkClosure = when {
        blinkCycle in 0.92f..0.945f -> ((blinkCycle - 0.92f) / 0.025f).coerceIn(0f, 1f)
        blinkCycle in 0.945f..0.975f -> (1f - (blinkCycle - 0.945f) / 0.03f).coerceIn(0f, 1f)
        else -> 0f
    }

    Box(
        modifier = modifier
            .semantics { contentDescription = "Holographic Iron Man Girlfriend Avatar" }
            .graphicsLayer {
                rotationY = yawDegrees
                rotationX = talkPitchDeg
                scaleX = breathScale
                scaleY = breathScale
                translationY = floatOffset * density
                cameraDistance = 15f * density
            }
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            // Preserve the exact 882:1423 portrait ratio centered inside the stage
            val portraitAspect = 0.62f
            val availH = size.height * 0.97f
            val drawH = min(availH, size.width / portraitAspect)
            val drawW = drawH * portraitAspect
            val left = (size.width - drawW) * 0.5f
            val top = (size.height - drawH) * 0.44f

            fun px(nx: Float, ny: Float) = Offset(left + drawW * nx, top + drawH * ny)

            val (effectPrimary, effectSecondary) = resolveReactorEffectColors(reactorEffect, spectrumPhase)
            val holoCyan = effectPrimary
            val holoRose = if (reactorEffect == GirlfriendReactorEffect.FIRE_BLAZE) Color(0xFFFF6D00) else Color(0xFFFF6E9C)
            val holoGold = effectSecondary

            // 1. Subtle radial-only back-aura behind her bust synced to active chest effect (zero rectangular edges)
            val auraCenter = px(0.50f, 0.46f)
            val auraIntensity = if (isSpeaking) 0.22f + smoothMouth * 0.14f else if (isListening) 0.20f else 0.14f
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(
                        effectPrimary.copy(alpha = auraIntensity),
                        effectSecondary.copy(alpha = auraIntensity * 0.42f),
                        Color.Transparent
                    ),
                    center = auraCenter,
                    radius = drawH * 0.52f
                ),
                radius = drawH * 0.52f,
                center = auraCenter
            )

            // 2. Back-layer animated windswept flowing hair ribbons (behind shoulders & crown)
            drawFlowingGirlfriendHair(
                left = left,
                top = top,
                drawW = drawW,
                drawH = drawH,
                windPhase = windPhase,
                slowBreeze = slowBreeze,
                speakingBoost = smoothMouth,
                backLayer = true
            )

            // 3. Draw the seamlessly keyed Holographic Iron Man Girl portrait (pure transparent surroundings)
            if (holoBitmap != null) {
                drawImage(
                    image = holoBitmap,
                    dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                    dstSize = IntSize(drawW.roundToInt().coerceAtLeast(1), drawH.roundToInt().coerceAtLeast(1)),
                    alpha = 1.0f,
                    filterQuality = FilterQuality.High
                )
            }

            // 4. Front-layer wind-blown silky hair wisps & glowing golden hair sparks ("মাথার চুল গুলো উড়বে")
            drawFlowingGirlfriendHair(
                left = left,
                top = top,
                drawW = drawW,
                drawH = drawH,
                windPhase = windPhase,
                slowBreeze = slowBreeze,
                speakingBoost = smoothMouth,
                backLayer = false
            )

            // 5. Living Eyes: natural blinking eyelids + warm amber-gold gaze shimmer
            drawLivingGirlfriendEyes(
                left = left,
                top = top,
                drawW = drawW,
                drawH = drawH,
                blinkClosure = blinkClosure,
                isSpeaking = isSpeaking,
                isListening = isListening,
                shimmerPhase = slowBreeze
            )

            // 6. Soft warm cheek blush & smile glow when speaking or happy
            val blushAlpha = when {
                detectedMood == DetectedMood.HAPPY -> 0.18f
                isSpeaking -> 0.10f + smoothMouth * 0.08f
                else -> 0.05f
            }
            val leftCheek = px(0.355f, 0.304f)
            val rightCheek = px(0.612f, 0.304f)
            val cheekRadius = drawW * 0.082f
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(holoRose.copy(alpha = blushAlpha), Color.Transparent),
                    center = leftCheek,
                    radius = cheekRadius
                ),
                radius = cheekRadius,
                center = leftCheek
            )
            drawCircle(
                brush = Brush.radialGradient(
                    listOf(holoRose.copy(alpha = blushAlpha), Color.Transparent),
                    center = rightCheek,
                    radius = cheekRadius
                ),
                radius = cheekRadius,
                center = rightCheek
            )

            // 7. Real-time Talking Lips, Mouth Cavity, Teeth Shimmer & Jaw Micro-Motion
            drawTalkingGirlfriendLips(
                left = left,
                top = top,
                drawW = drawW,
                drawH = drawH,
                mouthOpen = smoothMouth,
                visemeShape = visemeShape,
                isSpeaking = isSpeaking,
                isHappy = detectedMood == DetectedMood.HAPPY,
                windPhase = windPhase
            )

            // 8. Conversation-Reactive Triangular Chest Arc Reactor at (0.605, 0.668):
            //    10-color free spectrum, love hearts (🥰😍😘💕💞❤️), angry fireballs (🔥),
            //    sweet petals & starlight (🌸✨), soothing aurora, focus lightning, galaxy & confetti!
            val reactorCenter = px(0.605f, 0.668f)
            drawGirlfriendChestReactorEffect(
                effect = reactorEffect,
                reactorCenter = reactorCenter,
                drawW = drawW,
                drawH = drawH,
                spectrumPhase = spectrumPhase,
                particlePhase = particlePhase,
                windPhase = windPhase,
                smoothMouth = smoothMouth,
                isSpeaking = isSpeaking
            )

            // 9. Rising Holographic Stardust & Voice Spark Particles floating organically around her
            for (i in 0 until 12) {
                val seed = i * 0.6180339f
                val t = (particlePhase + seed) % 1f
                val pxNorm = 0.12f + ((i * 37) % 76) / 100f + sin(windPhase + i) * 0.03f
                val pyNorm = 0.88f - t * 0.78f
                val pAlpha = sin(t * PI).toFloat().coerceIn(0f, 1f) * (if (isSpeaking) 0.68f else 0.38f)
                val pColor = when (i % 3) {
                    0 -> holoCyan
                    1 -> holoGold
                    else -> holoRose
                }
                val pPos = px(pxNorm, pyNorm)
                drawCircle(
                    color = pColor.copy(alpha = pAlpha),
                    radius = (1.4f + (i % 3) * 0.75f) * (if (isSpeaking) 1.2f else 1f),
                    center = pPos
                )
            }
        }
    }
}

/**
 * Draws multi-layered windswept dark-chestnut & golden-highlighted holographic hair ribbons
 * flowing organically from both sides of her crown and cascading hair locks.
 */
private fun DrawScope.drawFlowingGirlfriendHair(
    left: Float,
    top: Float,
    drawW: Float,
    drawH: Float,
    windPhase: Float,
    slowBreeze: Float,
    speakingBoost: Float,
    backLayer: Boolean
) {
    fun pt(nx: Float, ny: Float) = Offset(left + drawW * nx, top + drawH * ny)

    val ampBoost = 1f + speakingBoost * 0.45f
    val hairDark = Color(0xFF281816)
    val hairChestnut = Color(0xFF5D3424)
    val hairGoldGlow = Color(0xFFFFCA7A)
    val holoCyanEdge = Color(0xFF4BE8FF)

    // Right-side dramatic billowing hair streams (matches her windswept right-side locks)
    val rightAnchors = if (backLayer) {
        listOf(
            Triple(0.66f, 0.08f, 0.36f),
            Triple(0.72f, 0.14f, 0.43f),
            Triple(0.75f, 0.21f, 0.48f),
            Triple(0.76f, 0.28f, 0.54f),
            Triple(0.73f, 0.35f, 0.58f)
        )
    } else {
        listOf(
            Triple(0.69f, 0.11f, 0.31f),
            Triple(0.74f, 0.19f, 0.39f),
            Triple(0.76f, 0.27f, 0.46f),
            Triple(0.72f, 0.34f, 0.51f)
        )
    }

    rightAnchors.forEachIndexed { idx, (ax, ay, endY) ->
        val p = windPhase + idx * 0.68f
        val wave1 = sin(p) * 0.048f * ampBoost + cos(slowBreeze + idx) * 0.022f
        val wave2 = cos(p * 1.15f + 0.6f) * 0.068f * ampBoost
        val start = pt(ax, ay)
        val c1 = pt(ax + 0.14f + wave1, ay + (endY - ay) * 0.35f + wave1 * 0.4f)
        val c2 = pt(ax + 0.24f + wave2, ay + (endY - ay) * 0.72f - wave1 * 0.35f)
        val end = pt(ax + 0.28f + wave2 * 1.25f, endY + sin(p + 1.2f) * 0.032f)

        val path = Path().apply {
            moveTo(start.x, start.y)
            cubicTo(c1.x, c1.y, c2.x, c2.y, end.x, end.y)
        }
        val strokeBase = if (backLayer) (drawW * 0.034f) else (drawW * 0.014f)
        drawPath(
            path = path,
            brush = Brush.linearGradient(
                colors = if (backLayer) {
                    listOf(
                        hairDark.copy(alpha = 0.68f),
                        hairChestnut.copy(alpha = 0.52f),
                        hairGoldGlow.copy(alpha = 0.18f),
                        Color.Transparent
                    )
                } else {
                    listOf(
                        hairChestnut.copy(alpha = 0.38f),
                        hairGoldGlow.copy(alpha = 0.48f),
                        holoCyanEdge.copy(alpha = 0.34f),
                        Color.Transparent
                    )
                },
                start = start,
                end = end
            ),
            style = Stroke(width = strokeBase, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }

    // Left-side delicate floating hair locks (framing her left temple & cheek)
    val leftAnchors = if (backLayer) {
        listOf(
            Triple(0.27f, 0.12f, 0.38f),
            Triple(0.23f, 0.20f, 0.44f),
            Triple(0.21f, 0.28f, 0.49f)
        )
    } else {
        listOf(
            Triple(0.25f, 0.16f, 0.34f),
            Triple(0.22f, 0.25f, 0.42f)
        )
    }

    leftAnchors.forEachIndexed { idx, (ax, ay, endY) ->
        val p = windPhase * 0.92f + idx * 0.85f + 1.4f
        val wave1 = sin(p) * 0.038f * ampBoost
        val wave2 = cos(p * 1.1f) * 0.056f * ampBoost
        val start = pt(ax, ay)
        val c1 = pt(ax - 0.10f - wave1, ay + (endY - ay) * 0.38f)
        val c2 = pt(ax - 0.16f - wave2, ay + (endY - ay) * 0.72f + wave1 * 0.3f)
        val end = pt(ax - 0.19f - wave2 * 1.15f, endY + sin(p) * 0.026f)

        val path = Path().apply {
            moveTo(start.x, start.y)
            cubicTo(c1.x, c1.y, c2.x, c2.y, end.x, end.y)
        }
        val strokeBase = if (backLayer) (drawW * 0.028f) else (drawW * 0.012f)
        drawPath(
            path = path,
            brush = Brush.linearGradient(
                colors = if (backLayer) {
                    listOf(
                        hairDark.copy(alpha = 0.60f),
                        hairChestnut.copy(alpha = 0.44f),
                        Color.Transparent
                    )
                } else {
                    listOf(
                        hairGoldGlow.copy(alpha = 0.42f),
                        holoCyanEdge.copy(alpha = 0.28f),
                        Color.Transparent
                    )
                },
                start = start,
                end = end
            ),
            style = Stroke(width = strokeBase, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )
    }
}

/**
 * Natural eyelid blinking + warm amber-gold gaze sparkle precisely aligned to her eyes.
 */
private fun DrawScope.drawLivingGirlfriendEyes(
    left: Float,
    top: Float,
    drawW: Float,
    drawH: Float,
    blinkClosure: Float,
    isSpeaking: Boolean,
    isListening: Boolean,
    shimmerPhase: Float
) {
    val leftEye = Offset(left + drawW * 0.376f, top + drawH * 0.242f)
    val rightEye = Offset(left + drawW * 0.594f, top + drawH * 0.242f)
    val eyeRx = drawW * 0.056f
    val eyeRy = drawH * 0.019f

    // 1. Subtle warm eye-catchlight shimmer when eyes are open
    val openFactor = (1f - blinkClosure).coerceIn(0f, 1f)
    if (openFactor > 0.2f) {
        val sparkleAlpha = (if (isSpeaking || isListening) 0.42f else 0.24f) *
            openFactor * (0.85f + 0.15f * sin(shimmerPhase * 2f))
        val goldSpark = Color(0xFFFFE082)
        listOf(leftEye, rightEye).forEach { eye ->
            drawCircle(
                color = goldSpark.copy(alpha = sparkleAlpha),
                radius = drawW * 0.012f,
                center = Offset(eye.x - eyeRx * 0.18f, eye.y - eyeRy * 0.22f),
                blendMode = BlendMode.Screen
            )
        }
    }

    // 2. Smooth blinking upper eyelid sweep (skin-matched warm peach-brown + crisp dark lash curve)
    if (blinkClosure > 0.03f) {
        val skinLid = Color(0xFFC58F84)
        val lashDark = Color(0xFF231312)
        listOf(leftEye, rightEye).forEach { eye ->
            val lidHeight = eyeRy * 2.15f * blinkClosure
            drawRoundRect(
                color = skinLid.copy(alpha = (0.92f * blinkClosure).coerceIn(0f, 0.96f)),
                topLeft = Offset(eye.x - eyeRx * 1.05f, eye.y - eyeRy * 1.05f),
                size = Size(eyeRx * 2.1f, lidHeight),
                cornerRadius = CornerRadius(eyeRx * 0.65f, eyeRx * 0.65f)
            )
            // Curved lower lash edge moving downward with the blink
            val lashY = eye.y - eyeRy * 0.95f + lidHeight
            val lashPath = Path().apply {
                moveTo(eye.x - eyeRx * 1.02f, eye.y)
                quadraticTo(eye.x, lashY + eyeRy * 0.35f * blinkClosure, eye.x + eyeRx * 1.02f, eye.y)
            }
            drawPath(
                path = lashPath,
                color = lashDark.copy(alpha = (0.95f * blinkClosure).coerceIn(0f, 0.98f)),
                style = Stroke(width = (drawW * 0.0085f).coerceAtLeast(1.8f), cap = StrokeCap.Round)
            )
        }
    }
}

/**
 * Real-time talking lips & mouth animation calibrated precisely over her mouth at (0.486, 0.354):
 * - Smoothly blends skin-toned lip-perimeter contour so her lips open, round, widen & smile naturally.
 * - Renders velvety inner mouth cavity, upper teeth glint on AH/WIDE/EE visemes, glossy sculpted
 *   coral-rose lips, and subtle chin micro-drop synced to voice amplitude.
 */
private fun DrawScope.drawTalkingGirlfriendLips(
    left: Float,
    top: Float,
    drawW: Float,
    drawH: Float,
    mouthOpen: Float,
    visemeShape: VisemeShape,
    isSpeaking: Boolean,
    isHappy: Boolean,
    windPhase: Float
) {
    val cx = left + drawW * 0.486f
    val cy = top + drawH * 0.354f

    // Even at rest, give a faint warm affectionate smile gloss when happy
    val activeOpen = if (isSpeaking) mouthOpen.coerceIn(0.06f, 1f) else 0f
    if (activeOpen < 0.04f) {
        if (isHappy) {
            val smileW = drawW * 0.056f
            val glossPath = Path().apply {
                moveTo(cx - smileW, cy - drawH * 0.002f)
                quadraticTo(cx, cy + drawH * 0.008f, cx + smileW, cy - drawH * 0.002f)
            }
            drawPath(
                path = glossPath,
                color = Color(0xFFFFB2C1).copy(alpha = 0.28f),
                style = Stroke(width = drawW * 0.006f, cap = StrokeCap.Round)
            )
        }
        return
    }

    // Add tiny organic syllable micro-variation so sustained vowels look natural & alive
    val microJitter = 1f + sin(windPhase * 6.5f) * 0.08f
    val widthFactor = when (visemeShape) {
        VisemeShape.WIDE, VisemeShape.EE -> 1.14f
        VisemeShape.OH -> 0.72f
        VisemeShape.AH -> 0.98f
        VisemeShape.CLOSED -> 0.90f
    }
    val heightFactor = when (visemeShape) {
        VisemeShape.AH -> 1.32f
        VisemeShape.OH -> 1.14f
        VisemeShape.WIDE -> 0.84f
        VisemeShape.EE -> 0.56f
        VisemeShape.CLOSED -> 0.16f
    }

    val halfW = drawW * 0.056f * widthFactor
    val openHalfH = (drawH * 0.0175f * activeOpen * heightFactor * microJitter)
        .coerceIn(drawH * 0.0025f, drawH * 0.025f)
    val lipThickness = drawH * 0.0075f
    val jawDrop = openHalfH * 0.42f

    // 1. Soft skin-matched perimeter veil around lower lip/chin so original static lip line blends away
    val skinBlend = Color(0xFFC89186)
    drawOval(
        brush = Brush.radialGradient(
            colors = listOf(
                skinBlend.copy(alpha = (0.76f * activeOpen + 0.18f).coerceIn(0f, 0.88f)),
                skinBlend.copy(alpha = 0.35f),
                Color.Transparent
            ),
            center = Offset(cx, cy + jawDrop * 0.45f),
            radius = halfW * 1.48f
        ),
        topLeft = Offset(cx - halfW * 1.45f, cy - openHalfH - lipThickness * 1.3f),
        size = Size(halfW * 2.9f, openHalfH * 2.4f + lipThickness * 3.2f)
    )

    // 2. Inner mouth cavity (deep warm velvet rose-maroon)
    val cavityTop = cy - openHalfH * 0.55f
    val cavityBottom = cy + openHalfH * 1.15f + jawDrop * 0.35f
    val cavityPath = Path().apply {
        moveTo(cx - halfW * 0.88f, cy)
        cubicTo(
            cx - halfW * 0.42f, cavityTop,
            cx + halfW * 0.42f, cavityTop,
            cx + halfW * 0.88f, cy
        )
        cubicTo(
            cx + halfW * 0.48f, cavityBottom,
            cx - halfW * 0.48f, cavityBottom,
            cx - halfW * 0.88f, cy
        )
        close()
    }
    drawPath(
        path = cavityPath,
        brush = Brush.verticalGradient(
            colors = listOf(Color(0xFF2B0A10), Color(0xFF4A111B), Color(0xFF6E1E2B)),
            startY = cavityTop,
            endY = cavityBottom
        )
    )

    // 3. Soft natural upper teeth glint (visible during AH / WIDE / EE speech)
    if (openHalfH > drawH * 0.0052f && visemeShape != VisemeShape.OH) {
        val teethH = (openHalfH * 0.42f).coerceAtMost(drawH * 0.0065f)
        val teethW = halfW * 1.12f
        drawRoundRect(
            color = Color(0xFFFFF4EE).copy(alpha = (0.78f * activeOpen).coerceIn(0.2f, 0.82f)),
            topLeft = Offset(cx - teethW * 0.5f, cavityTop + openHalfH * 0.12f),
            size = Size(teethW, teethH),
            cornerRadius = CornerRadius(teethH * 0.45f, teethH * 0.45f)
        )
    }

    // 4. Sculpted Coral-Rose Upper Lip (Cupid's bow)
    val upperLipColor = Color(0xFFB55459)
    val lowerLipColor = Color(0xFFC9646A)
    val upperLipPath = Path().apply {
        moveTo(cx - halfW, cy + drawH * 0.001f)
        cubicTo(
            cx - halfW * 0.45f, cavityTop - lipThickness * 1.05f,
            cx - halfW * 0.14f, cavityTop - lipThickness * 0.95f,
            cx, cavityTop - lipThickness * 0.62f
        )
        cubicTo(
            cx + halfW * 0.14f, cavityTop - lipThickness * 0.95f,
            cx + halfW * 0.45f, cavityTop - lipThickness * 1.05f,
            cx + halfW, cy + drawH * 0.001f
        )
        cubicTo(
            cx + halfW * 0.42f, cavityTop + drawH * 0.0015f,
            cx - halfW * 0.42f, cavityTop + drawH * 0.0015f,
            cx - halfW, cy + drawH * 0.001f
        )
        close()
    }
    drawPath(path = upperLipPath, color = upperLipColor.copy(alpha = 0.92f))

    // 5. Sculpted Full Lower Lip + Specular Gloss Highlight
    val lowerLipPath = Path().apply {
        moveTo(cx - halfW * 0.96f, cy + drawH * 0.001f)
        cubicTo(
            cx - halfW * 0.44f, cavityBottom,
            cx + halfW * 0.44f, cavityBottom,
            cx + halfW * 0.96f, cy + drawH * 0.001f
        )
        cubicTo(
            cx + halfW * 0.50f, cavityBottom + lipThickness * 1.25f,
            cx - halfW * 0.50f, cavityBottom + lipThickness * 1.25f,
            cx - halfW * 0.96f, cy + drawH * 0.001f
        )
        close()
    }
    drawPath(path = lowerLipPath, color = lowerLipColor.copy(alpha = 0.92f))

    // Delicate glossy highlight dot on lower lip
    drawOval(
        color = Color(0xFFFFD8DF).copy(alpha = 0.45f * activeOpen),
        topLeft = Offset(cx - halfW * 0.28f, cavityBottom + lipThickness * 0.22f),
        size = Size(halfW * 0.56f, lipThickness * 0.46f)
    )
}
